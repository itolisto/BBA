package com.bbacore.integrations.sal

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import java.io.File
import java.time.LocalDate
import java.util.UUID

/**
 * The plans of the returned cheques' queries (UC-SAL-006, UC-SAL-007, UC-SAL-008, UC-SAL-011, UC-SAL-012, increment 10a-2;
 * db/CLAUDE.md, "Indexes") at a year of a busy company: 6 000 certified credit sales of 40 customers, each collected by a cheque
 * receipt of one application, and 600 returns (one receipt in ten returned; one return in three of those voided, its receipt
 * posted again), loaded in bulk with the user triggers off, then analysed. Run as the application role, tenant bound, parallel
 * workers off. Written to `build/receipt-return-plans.txt` for the use case's evidence; the index each lookup needs is asserted. A
 * volume test (`-PvolumeTests`).
 */
@Tag("volume")
class ReceiptReturnIndexPlanTest : SaleTestBase() {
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
    fun `a receipt's returns, the live one of a page and the aging's returns clause use their index at a year of a busy company`() {
        val c = company()
        val t = c.tenant
        val customers = (1..CUSTOMERS).map { c.customer() }
        val customerArray = customers.joinToString(",", "ARRAY[", "]::uuid[]") { "'$it'" }
        val receivables = c.account(Codes.RECEIVABLES)
        val bankLedger = c.account(Codes.BANK)
        val user = UUID.randomUUID()
        val tables = listOf("journal_entry", "sale", "receipt", "receipt_application", "receipt_return")
        TestTenants.asOwner(t) { connection ->
            connection.createStatement().use { s ->
                tables.forEach { s.execute("ALTER TABLE $it DISABLE TRIGGER USER") }
                // Entry n of a sale (VE), of its receipt (IN) and, for one receipt in ten, of its return (EG).
                for ((prefix, type, document, from, step) in listOf(
                    Entries("ve", "VE", "SALE", 1, 1),
                    Entries("in", "IN", "RECEIPT", 1, 1),
                    Entries("eg", "EG", "RECEIPT_RETURN", 10, 10),
                )) {
                    s.execute(
                        """
                        INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency, total,
                          line_count, created_at, created_by, updated_at, updated_by, posting_seq, document_type, document_id, document_purpose, document_date)
                        SELECT md5('rr$prefix' || n)::uuid, '$t', '$type-2026-' || lpad(n::text, 6, '0'), '$type', 'SALES',
                               make_date(2026, 1, 1) + (n % 320), p.id, 'Carga', 'POSTED', 'GTQ', 100000, 2, now(), '$user', now(), '$user',
                               nextval('journal_entry_posting_seq'), '$document', md5('rr${prefix.first()}d' || n)::uuid, 'MAIN',
                               make_date(2026, 1, 1) + (n % 320)
                        FROM generate_series($from, $SALES, $step) AS n
                        JOIN accounting_period p ON p.tenant_id = '$t' AND p.year = 2026
                         AND p.month = extract(month FROM make_date(2026, 1, 1) + (n % 320))::int
                        """.trimIndent(),
                    )
                }
                s.execute(
                    """
                    INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, receiver_id_kind, receiver_name, sale_date, due_date, stock_date, branch_id,
                      condition, debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, total, base_total, vat_total, goods_base,
                      services_base, line_count, status, fel_status, fel_uuid, fel_series, fel_number, fel_certified_at, book_date, entry_id, created_by,
                      updated_by)
                    SELECT md5('rrvd' || n)::uuid, '$t', 'VTA-2026-' || lpad(n::text, 6, '0'), ($customerArray)[1 + n % $CUSTOMERS], '1234567', 'NIT',
                           'Cliente', make_date(2026, 1, 1) + (n % 320), make_date(2026, 1, 1) + (n % 320) + 30,
                           make_date(2026, 1, 1) + (n % 320), '${c.b1}', 'CREDITO', '$receivables', false, 1200, 100000, 0, 100000, 89286,
                           10714, 0, 89286, 1, 'EMITIDA', 'CERTIFICADO', md5('rrfel' || n)::uuid, 'SIM', 'N' || n, now(), make_date(2026, 1, 1) + (n % 320), md5('rrve' || n)::uuid,
                           '$user', '$user'
                    FROM generate_series(1, $SALES) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO receipt (id, tenant_id, number, customer_id, receipt_date, form, bank_account_id, debit_account_id, reference,
                      amount, application_count, entry_id, status, created_by, updated_by)
                    SELECT md5('rrid' || n)::uuid, '$t', 'REC-2026-' || lpad(n::text, 6, '0'), ($customerArray)[1 + n % $CUSTOMERS],
                           make_date(2026, 1, 1) + (n % 320), 'CHEQUE', '${c.bank}', '$bankLedger', 'CHQ-' || n, 100000, 1, md5('rrin' || n)::uuid,
                           CASE WHEN n % 10 = 0 AND n % 30 <> 0 THEN 'DEVUELTO' ELSE 'CONTABILIZADO' END, '$user', '$user'
                    FROM generate_series(1, $SALES) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO receipt_application (tenant_id, receipt_id, line_no, sale_id, amount)
                    SELECT '$t', md5('rrid' || n)::uuid, 1, md5('rrvd' || n)::uuid, 100000 FROM generate_series(1, $SALES) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO receipt_return (id, tenant_id, receipt_id, return_date, amount, credit_account_id, reason, entry_id, status,
                      void_reason, voided_at, voided_by, created_by, updated_by)
                    SELECT md5('rred' || n)::uuid, '$t', md5('rrid' || n)::uuid, make_date(2026, 1, 1) + (n % 320) + 3, 100000, '$bankLedger',
                           'Devuelto', md5('rreg' || n)::uuid, CASE WHEN n % 30 = 0 THEN 'ANULADA' ELSE 'REGISTRADA' END,
                           CASE WHEN n % 30 = 0 THEN 'Error' END, CASE WHEN n % 30 = 0 THEN now() END,
                           CASE WHEN n % 30 = 0 THEN gen_random_uuid() END, '$user', '$user'
                    FROM generate_series(10, $SALES, 10) AS n
                    """.trimIndent(),
                )
                tables.forEach {
                    s.execute("ALTER TABLE $it ENABLE TRIGGER USER")
                    s.execute("ANALYZE $it")
                }
            }
        }
        val report = StringBuilder()
        val page = SqlArrayValue("uuid", *(1..50).map { md5(t, "id${it * 10}") }.toTypedArray())
        val returned = md5(t, "id20")
        val liveOnes =
            plan(
                t,
                "UC-SAL-007 and the receipt's shape: the live returns of a page of receipts (ReceiptReturnReads.of, liveOnly)",
                "SELECT id, receipt_id, return_date, reason, statement_line_id, status, entry_id, void_reason, voided_at, voided_by, " +
                    "created_at, created_by FROM receipt_return WHERE tenant_id = :tenant AND receipt_id = ANY(:ids) " +
                    "AND status = 'REGISTRADA' ORDER BY receipt_id, created_at DESC, id DESC",
                report,
                "ids" to page,
            )
        val all =
            plan(
                t,
                "UC-SAL-008: a receipt's returns, newest first (ReceiptReturnReads.of)",
                "SELECT id, receipt_id, return_date, reason, statement_line_id, status, entry_id, void_reason, voided_at, voided_by, " +
                    "created_at, created_by FROM receipt_return WHERE tenant_id = :tenant AND receipt_id = ANY(:ids) " +
                    "ORDER BY receipt_id, created_at DESC, id DESC",
                report,
                "ids" to SqlArrayValue("uuid", returned),
            )
        val locked =
            plan(
                t,
                "UC-SAL-012 step 4: the live return locked (ReceiptReturnService.lockLiveReturn)",
                "SELECT id, statement_line_id, entry_id, created_by, version FROM receipt_return " +
                    "WHERE tenant_id = :tenant AND receipt_id = :receipt AND status = 'REGISTRADA' FOR NO KEY UPDATE",
                report,
                "receipt" to returned,
            )
        val state =
            plan(
                t,
                "receipt_guard and receipt_return_state_agrees: a receipt's live return",
                "SELECT 1 FROM receipt_return t WHERE t.tenant_id = :tenant AND t.receipt_id = :receipt AND t.status = 'REGISTRADA'",
                report,
                "receipt" to returned,
            )
        val details =
            plan(
                t,
                "UC-TRE-021 and UC-TRE-022 (BookItemDetails): a page's returns with their receipts' cheque and customer",
                "SELECT t.id, r.reference AS a, r.customer_id::text AS b FROM receipt_return t JOIN receipt r " +
                    "ON r.tenant_id = t.tenant_id AND r.id = t.receipt_id WHERE t.tenant_id = :tenant AND t.id = ANY(:ids) ORDER BY t.id",
                report,
                "ids" to SqlArrayValue("uuid", *(1..50).map { md5(t, "ed${it * 10}") }.toTypedArray()),
            )
        // UC-SAL-006: the aging's aggregate as ReceivablesService builds it (its totals), with the returns' clause of 10a-2.
        val saleTotal =
            "CASE WHEN s.status = 'EMITIDA' OR (s.voided_at AT TIME ZONE 'America/Guatemala')::date > :asOf THEN s.total ELSE 0 END"
        val aggregate =
            "WITH paid AS (" +
                "SELECT x.sale_id, sum(x.amount) AS amount FROM receipt_application x " +
                "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                "WHERE x.tenant_id = :tenant AND r.receipt_date <= :asOf " +
                "AND (r.status IN ('CONTABILIZADO', 'DEVUELTO') " +
                "OR (r.status = 'ANULADO' AND (r.voided_at AT TIME ZONE 'America/Guatemala')::date > :asOf)) " +
                "AND NOT EXISTS (SELECT 1 FROM receipt_return t WHERE t.tenant_id = r.tenant_id AND t.receipt_id = r.id " +
                "AND t.return_date <= :asOf " +
                "AND (t.status = 'REGISTRADA' OR (t.voided_at AT TIME ZONE 'America/Guatemala')::date > :asOf)) " +
                "GROUP BY x.sale_id" +
                "), open AS (" +
                "SELECT s.customer_id, $saleTotal - coalesce(pd.amount, 0) AS balance, :asOf - s.due_date AS days FROM sale s " +
                "LEFT JOIN paid pd ON pd.sale_id = s.id " +
                "WHERE s.tenant_id = :tenant AND s.condition = 'CREDITO' AND s.sale_date <= :asOf AND s.fel_status <> 'RECHAZADO' " +
                "AND $saleTotal - coalesce(pd.amount, 0) > 0 " +
                "), agg AS (" +
                "SELECT customer_id, count(*) AS sale_count, sum(balance) AS total " +
                "FROM open GROUP BY customer_id HAVING sum(balance) > 0" +
                ") "
        val aging =
            plan(
                t,
                "UC-SAL-006 at a past date: the totals over every customer, the returns' clause probing each receipt's returns",
                "$aggregate SELECT count(*), coalesce(sum(total), 0) FROM agg",
                report,
                "asOf" to LocalDate.of(2026, 9, 30),
            )
        val agingToday =
            plan(
                t,
                "UC-SAL-006 at today",
                "$aggregate SELECT count(*), coalesce(sum(total), 0) FROM agg",
                report,
                "asOf" to LocalDate.of(2026, 11, 26),
            )
        // One customer's (the aging's customer filter, A2): the same aggregate with both filters, through sale_customer_idx.
        val customer = customers[7]
        val oneCustomer =
            plan(
                t,
                "UC-SAL-006 A2 at a past date: one customer",
                aggregate
                    .replace(
                        "WHERE x.tenant_id = :tenant AND r.receipt_date <= :asOf ",
                        "WHERE x.tenant_id = :tenant AND r.receipt_date <= :asOf AND r.customer_id = :customer ",
                    ).replace(
                        "AND $saleTotal - coalesce(pd.amount, 0) > 0 ",
                        "AND $saleTotal - coalesce(pd.amount, 0) > 0 AND s.customer_id = :customer ",
                    ) +
                    "SELECT count(*), coalesce(sum(total), 0) FROM agg",
                report,
                "asOf" to LocalDate.of(2026, 9, 30),
                "customer" to customer,
            )
        File("build").mkdirs()
        File("build/receipt-return-plans.txt").writeText(report.toString())
        assertTrue(liveOnes.contains("receipt_return_") && ms(liveOnes) < LOOKUP_MS, liveOnes)
        assertTrue(all.contains("receipt_return_receipt_idx") && ms(all) < LOOKUP_MS, all)
        assertTrue(locked.contains("receipt_return_live_key") && ms(locked) < LOOKUP_MS, locked)
        assertTrue(state.contains("receipt_return_live_key") && ms(state) < LOOKUP_MS, state)
        // A lookup by id may take the primary key or (tenant_id, id): a near-tie the planner settles either way (2026-12-09).
        assertTrue(
            (details.contains("receipt_return_pkey") || details.contains("receipt_return_tenant_id_uq")) && ms(details) < LOOKUP_MS,
            details,
        )
        assertTrue(ms(aging) < AGING_MS, aging)
        assertTrue(ms(agingToday) < AGING_MS, agingToday)
        assertTrue(oneCustomer.contains("sale_customer_idx") && ms(oneCustomer) < LOOKUP_MS, oneCustomer)
    }

    private data class Entries(
        val prefix: String,
        val type: String,
        val document: String,
        val from: Int,
        val step: Int,
    )

    /** The id the bulk load gave `md5("rr" || seed)`. */
    private fun md5(
        tenant: UUID,
        seed: String,
    ): UUID =
        tenantTransaction.execute(tenant) {
            jdbc
                .sql("SELECT md5(:seed)::uuid")
                // The bulk load salts every id with "rr", so no id equals one of AccountStatementPlanTest's.
                .param("seed", "rr$seed")
                .query(UUID::class.java)
                .single()
        }

    private companion object {
        const val CUSTOMERS = 40
        const val SALES = 6_000
        const val LOOKUP_MS = 5.0

        /** Rule 3 of db/CLAUDE.md, "Counters": 20% of the 60 ms budget per aggregate. */
        const val AGING_MS = 12.0
    }
}
