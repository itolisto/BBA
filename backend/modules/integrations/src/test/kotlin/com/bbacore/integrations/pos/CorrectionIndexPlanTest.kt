package com.bbacore.integrations.pos

import com.bbacore.integrations.sal.Codes
import com.bbacore.integrations.sal.SaleTestBase
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import java.io.File
import java.util.UUID

/**
 * The plans of the deposit corrections' queries (UC-POS-010, UC-POS-011, increment 10a-2; db/CLAUDE.md, "Indexes") at a year of a
 * busy till: 4 000 sessions, 12 000 deposits (three a session) and 6 000 corrections (one on every other deposit), loaded in bulk
 * with the user triggers off, then analysed. Run as the application role, tenant bound, parallel workers off. Written to
 * `build/correction-plans.txt` for the use case's evidence; the index each query needs is asserted. A volume test (`-PvolumeTests`).
 */
@Tag("volume")
class CorrectionIndexPlanTest : SaleTestBase() {
    @Autowired private lateinit var jdbc: JdbcClient

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private fun plan(
        tenant: UUID,
        title: String,
        sql: String,
        report: StringBuilder,
        vararg parameters: Pair<String, Any?>,
    ): String {
        val text =
            tenantTransaction.execute(tenant) {
                jdbc.sql("SET LOCAL max_parallel_workers_per_gather = 0").update()
                var warm = jdbc.sql("EXPLAIN (ANALYZE) $sql").param("tenant", tenant)
                parameters.forEach { (name, value) -> warm = warm.param(name, value) }
                warm.query(String::class.java).list()
                var statement = jdbc.sql("EXPLAIN (ANALYZE, BUFFERS) $sql").param("tenant", tenant)
                parameters.forEach { (name, value) -> statement = statement.param(name, value) }
                statement.query(String::class.java).list().joinToString("\n")
            }
        val time = Regex("Execution Time: ([0-9.]+) ms").find(text)?.groupValues?.get(1)
        report.append("-- $title: $time ms\n-- $sql\n").append(text.lines().joinToString("\n") { "--   $it" }).append("\n\n")
        return text
    }

    private fun ms(plan: String): Double = Regex("Execution Time: ([0-9.]+) ms").find(plan)!!.groupValues[1].toDouble()

    @Test
    fun `a deposit's corrections, its credited figure and its void's check use their index at a year of a busy till`() {
        val c = company()
        val t = c.tenant
        val bankLedger = c.account(Codes.BANK)
        val cash = c.account(Codes.CASH)
        val difference = c.account(PosDesk.DIFFERENCE)
        val cashier = UUID.randomUUID()
        val tables = listOf("journal_entry", "cash_session", "cash_deposit", "cash_deposit_correction")
        TestTenants.asOwner(t) { connection ->
            connection.createStatement().use { s ->
                tables.forEach { s.execute("ALTER TABLE $it DISABLE TRIGGER USER") }
                s.execute(
                    """
                    INSERT INTO cash_session (id, tenant_id, number, branch_id, cashier_id, opening_date, opened_at, opening_float, created_by,
                      updated_by)
                    SELECT md5('cs' || n)::uuid, '$t', 'CAJ-2026-' || lpad(n::text, 6, '0'), '${c.b1}', md5('ca' || n)::uuid,
                           make_date(2026, 1, 1) + (n % 330), now(), 0, md5('ca' || n)::uuid, md5('ca' || n)::uuid
                    FROM generate_series(1, $SESSIONS) AS n
                    """.trimIndent(),
                )
                // Entry n of a deposit (IN) and of a correction (EG), each its document's.
                s.execute(
                    """
                    INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency, total,
                      line_count, created_at, created_by, updated_at, updated_by, posting_seq, document_type, document_id, document_purpose, document_date)
                    SELECT md5('de' || n)::uuid, '$t', 'IN-2026-' || lpad(n::text, 6, '0'), 'IN', 'SALES', make_date(2026, 1, 1) + (n % 330),
                           p.id, 'Depósito', 'POSTED', 'GTQ', 100000, 2, now(), '$cashier', now(), '$cashier', nextval('journal_entry_posting_seq'),
                           'CASH_DEPOSIT', md5('d' || n)::uuid, 'MAIN', make_date(2026, 1, 1) + (n % 330)
                    FROM generate_series(1, $DEPOSITS) AS n
                    JOIN accounting_period p ON p.tenant_id = '$t' AND p.year = 2026
                     AND p.month = extract(month FROM make_date(2026, 1, 1) + (n % 330))::int
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO cash_deposit (id, tenant_id, cash_session_id, bank_account_id, debit_account_id, credit_account_id, deposit_date,
                      amount, slip_reference, entry_id, created_by, updated_by)
                    SELECT md5('d' || n)::uuid, '$t', md5('cs' || (1 + (n - 1) / 3))::uuid, '${c.bank}', '$bankLedger', '$cash',
                           make_date(2026, 1, 1) + (n % 330), 100000, 'BOL-' || n, md5('de' || n)::uuid, '$cashier', '$cashier'
                    FROM generate_series(1, $DEPOSITS) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency, total,
                      line_count, created_at, created_by, updated_at, updated_by, posting_seq, document_type, document_id, document_purpose, document_date)
                    SELECT md5('ce' || n)::uuid, '$t', 'EG-2026-' || lpad(n::text, 6, '0'), 'EG', 'SALES', make_date(2026, 1, 1) + (n % 330),
                           p.id, 'Corrección', 'POSTED', 'GTQ', 1000, 2, now(), '$cashier', now(), '$cashier', nextval('journal_entry_posting_seq'),
                           'CASH_DEPOSIT_CORRECTION', md5('c' || n)::uuid, 'MAIN', make_date(2026, 1, 1) + (n % 330)
                    FROM generate_series(2, $DEPOSITS, 2) AS n
                    JOIN accounting_period p ON p.tenant_id = '$t' AND p.year = 2026
                     AND p.month = extract(month FROM make_date(2026, 1, 1) + (n % 330))::int
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO cash_deposit_correction (id, tenant_id, cash_deposit_id, cash_session_id, kind, amount, debit_account_id,
                      credit_account_id, correction_date, reason, entry_id, created_by, updated_by, status, void_reason, voided_at, voided_by)
                    SELECT md5('c' || n)::uuid, '$t', md5('d' || n)::uuid, md5('cs' || (1 + (n - 1) / 3))::uuid, 'FALTANTE', 1000,
                           '$difference', '$bankLedger', make_date(2026, 1, 1) + (n % 330), 'Faltante', md5('ce' || n)::uuid, gen_random_uuid(),
                           gen_random_uuid(), CASE WHEN n % 10 = 0 THEN 'ANULADA' ELSE 'REGISTRADA' END, CASE WHEN n % 10 = 0 THEN 'x' END,
                           CASE WHEN n % 10 = 0 THEN now() END, CASE WHEN n % 10 = 0 THEN gen_random_uuid() END
                    FROM generate_series(2, $DEPOSITS, 2) AS n
                    """.trimIndent(),
                )
                tables.forEach {
                    s.execute("ALTER TABLE $it ENABLE TRIGGER USER")
                    s.execute("ANALYZE $it")
                }
            }
        }
        val report = StringBuilder()
        val deposit = "deposit" to md5Uuid(t, "d2")
        val deposits =
            "deposits" to
                org.springframework.jdbc.support
                    .SqlArrayValue("uuid", md5Uuid(t, "d1"), md5Uuid(t, "d2"), md5Uuid(t, "d3"))
        val page =
            plan(
                t,
                "UC-POS-002, a session's deposits' corrections, newest first (CashSessionService.corrections)",
                "SELECT id, cash_deposit_id, kind, amount, correction_date, reason, status, target_bank_account_id, statement_line_id, " +
                    "entry_id, void_reason, voided_at, voided_by, version, created_at, created_by FROM cash_deposit_correction " +
                    "WHERE tenant_id = :tenant AND cash_deposit_id = ANY(:deposits) ORDER BY cash_deposit_id, created_at DESC, id DESC",
                report,
                deposits,
            )
        val live =
            plan(
                t,
                "UC-POS-006 E11 and the deposit's guard: a deposit's live corrections",
                "SELECT count(*) FROM cash_deposit_correction WHERE tenant_id = :tenant AND cash_deposit_id = :deposit AND status = 'REGISTRADA'",
                report,
                deposit,
            )
        val credited =
            plan(
                t,
                "UC-POS-010 E8, UC-POS-011 E7 and the correction's guard: cash_deposit_credited",
                "SELECT * FROM cash_deposit_credited(:tenant, :deposit)",
                report,
                deposit,
            )
        val inline =
            plan(
                t,
                "cash_deposit_credited's own statement",
                "SELECT d.amount - coalesce(sum(c.amount) FILTER (WHERE c.kind IN ('OTRA_CUENTA', 'FALTANTE')), 0) " +
                    "+ coalesce(sum(c.amount) FILTER (WHERE c.kind = 'SOBRANTE'), 0), " +
                    "coalesce(sum(c.amount) FILTER (WHERE c.kind = 'SOBRANTE'), 0) " +
                    "FROM cash_deposit d LEFT JOIN cash_deposit_correction c ON c.tenant_id = d.tenant_id AND c.cash_deposit_id = d.id " +
                    "AND c.status = 'REGISTRADA' WHERE d.tenant_id = :tenant AND d.id = :deposit GROUP BY d.amount",
                report,
                deposit,
            )
        val details =
            plan(
                t,
                "UC-TRE-021 and UC-TRE-022 (BookItemDetails): a page's corrections with their deposits' slips",
                "SELECT c.id, d.slip_reference AS a, NULL::text AS b FROM cash_deposit_correction c JOIN cash_deposit d " +
                    "ON d.tenant_id = c.tenant_id AND d.id = c.cash_deposit_id WHERE c.tenant_id = :tenant AND c.id = ANY(:ids) ORDER BY c.id",
                report,
                "ids" to
                    org.springframework.jdbc.support
                        .SqlArrayValue("uuid", *(2..100 step 2).map { md5Uuid(t, "c$it") }.toTypedArray()),
            )
        File("build").mkdirs()
        File("build/correction-plans.txt").writeText(report.toString())
        assertTrue(page.contains("cash_deposit_correction_deposit_idx") && ms(page) < LOOKUP_MS, page)
        assertTrue(live.contains("cash_deposit_correction_deposit_idx") && ms(live) < LOOKUP_MS, live)
        assertTrue(ms(credited) < LOOKUP_MS, credited)
        assertTrue(inline.contains("cash_deposit_correction_deposit_idx") && ms(inline) < LOOKUP_MS, inline)
        assertTrue(details.contains("cash_deposit_correction_") && ms(details) < LOOKUP_MS, details)
    }

    /** The id the bulk load gave `md5(seed)`. */
    private fun md5Uuid(
        tenant: UUID,
        seed: String,
    ): UUID =
        tenantTransaction.execute(tenant) {
            jdbc
                .sql("SELECT md5(:seed)::uuid")
                .param("seed", seed)
                .query(UUID::class.java)
                .single()
        }

    private companion object {
        const val SESSIONS = 4_000
        const val DEPOSITS = 12_000
        const val LOOKUP_MS = 5.0
    }
}
