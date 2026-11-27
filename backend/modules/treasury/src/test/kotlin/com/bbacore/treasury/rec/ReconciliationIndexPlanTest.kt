package com.bbacore.treasury.rec

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import java.io.File
import java.util.UUID

/**
 * The plans of the reconciliation's queries (db/CLAUDE.md, "Indexes"; db-reviewer 2026-11-26, W4) at a busy bank account: 50 000
 * entries in 2026 with a line on the bank's ledger account each (and one on another account), 40 % of them matched, and November's
 * statement with 3 000 lines. Loaded in bulk with the user triggers off, then analysed. Run as the application role, tenant bound,
 * parallel workers off. Written to `build/reconciliation-plans.txt` for the migration's evidence; the index each query needs is
 * asserted. A volume test: it runs with `-PvolumeTests`.
 */
@Tag("volume")
class ReconciliationIndexPlanTest : AbstractApiTest() {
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
    fun `the book items, the figures, the suggestions, the lines and the void guard use their indexes at a busy account`() {
        val tenant = TestTenants.create()
        val accounts = LedgerSeed.chart(tenant)
        LedgerSeed.openYear(tenant, 2026)
        val bankLedger = accounts.getValue("111020101")
        val other = accounts.getValue("311010101")
        val bank = UUID.randomUUID()
        val statement = UUID.randomUUID()
        TestTenants.asOwner(tenant) { connection ->
            connection.createStatement().use { s ->
                listOf(
                    "journal_entry",
                    "journal_entry_line",
                    "bank_account",
                    "bank_statement",
                    "bank_statement_line",
                    "bank_match",
                    "bank_match_item",
                ).forEach { s.execute("ALTER TABLE $it DISABLE TRIGGER USER") }
                s.execute(
                    "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, " +
                        "ledger_account_id, has_movements) " +
                        "VALUES ('$bank', '$tenant', 'BI', 'Banco Industrial', 'MONETARIA', '1', '$bankLedger', true)",
                )
                // Entry n: dated over 2026, a debit of the bank on even n and a credit on odd n.
                s.execute(
                    """
                    INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency, total,
                      line_count, created_at, created_by, updated_at, updated_by, posting_seq)
                    SELECT md5('$tenant' || n)::uuid, '$tenant', 'DI-2026-' || lpad(n::text, 6, '0'), 'DI', 'MANUAL',
                           make_date(2026, 1, 1) + (n % 334), p.id, 'Concepto ' || n, 'POSTED', 'GTQ', 1000 + n, 2, now(),
                           gen_random_uuid(), now(), gen_random_uuid(), nextval('journal_entry_posting_seq')
                    FROM generate_series(1, $ENTRIES) AS n
                    JOIN accounting_period p ON p.tenant_id = '$tenant' AND p.year = 2026
                     AND p.month = extract(month FROM make_date(2026, 1, 1) + (n % 334))::int
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, entry_date, period_id, entry_number,
                      posting_seq)
                    SELECT e.tenant_id, e.id, l.n, CASE WHEN l.n = 1 THEN '$bankLedger'::uuid ELSE '$other'::uuid END,
                           CASE WHEN (l.n = 1) = (right(e.number, 6)::int % 2 = 0) THEN e.total ELSE 0 END,
                           CASE WHEN (l.n = 1) = (right(e.number, 6)::int % 2 = 0) THEN 0 ELSE e.total END,
                           e.entry_date, e.period_id, e.number, e.posting_seq
                    FROM journal_entry e CROSS JOIN generate_series(1, 2) AS l(n) WHERE e.tenant_id = '$tenant'
                    """.trimIndent(),
                )
                s.execute(
                    "INSERT INTO bank_statement (id, tenant_id, bank_account_id, year, month, is_first, opening_balance) " +
                        "VALUES ('$statement', '$tenant', '$bank', 2026, 11, true, 0)",
                )
                // 22 earlier statements (January 2025 to October 2026) of 3 000 lines each, one in ten still pending (carried).
                s.execute(
                    """
                    INSERT INTO bank_statement (id, tenant_id, bank_account_id, year, month, is_first, status, closing_balance, book_balance,
                      outstanding_book_debits, outstanding_book_credits, outstanding_bank_credits, outstanding_bank_debits, close_count, closed_at,
                      closed_by)
                    SELECT md5('s' || k)::uuid, '$tenant', '$bank', 2025 + (k - 1) / 12, 1 + (k - 1) % 12, false, 'CERRADO', 0, 0, 0, 0, 0, 0, 1,
                           now(), gen_random_uuid()
                    FROM generate_series(1, 22) AS k
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO bank_statement_line (id, tenant_id, statement_id, bank_account_id, kind, batch_no, position, line_date, amount,
                      dedupe_key, source, reference, status, discard_reason, discarded_at, discarded_by)
                    SELECT gen_random_uuid(), '$tenant', md5('s' || k)::uuid, '$bank', 'MOVIMIENTO', 1, n,
                           make_date(2025 + (k - 1) / 12, 1 + (k - 1) % 12, 1) + (n % 28), 500 + n,
                           to_char(make_date(2025 + (k - 1) / 12, 1 + (k - 1) % 12, 1) + (n % 28), 'YYYY-MM-DD') || '|' || (500 + n) || '||' || k,
                           'CSV', 'S' || n, CASE WHEN n % 10 = 0 THEN 'PENDIENTE' ELSE 'DESCARTADA' END,
                           CASE WHEN n % 10 = 0 THEN NULL ELSE 'x' END, CASE WHEN n % 10 = 0 THEN NULL ELSE now() END,
                           CASE WHEN n % 10 = 0 THEN NULL ELSE gen_random_uuid() END
                    FROM generate_series(1, 22) AS k CROSS JOIN generate_series(1, $LINES) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO bank_statement_line (id, tenant_id, statement_id, bank_account_id, kind, batch_no, position, line_date, amount,
                      dedupe_key, source, reference)
                    SELECT gen_random_uuid(), '$tenant', '$statement', '$bank', 'MOVIMIENTO', 1, n, make_date(2026, 11, 1) + (n % 30),
                           CASE WHEN n % 2 = 0 THEN 1000 + n ELSE -(1000 + n) END,
                           to_char(make_date(2026, 11, 1) + (n % 30), 'YYYY-MM-DD') || '|' || (CASE WHEN n % 2 = 0 THEN 1000 + n ELSE -(1000 + n) END) || '||1',
                           'CSV', 'R' || n
                    FROM generate_series(1, $LINES) AS n
                    """.trimIndent(),
                )
                // 40 % of the book items matched (one match each, in this statement).
                s.execute(
                    """
                    WITH chosen AS (
                      SELECT e.id AS entry_id, md5('m' || e.id)::uuid AS match_id, l.debit - l.credit AS amount, l.entry_date
                      FROM journal_entry e JOIN journal_entry_line l ON l.tenant_id = e.tenant_id AND l.entry_id = e.id AND l.line_no = 1
                      WHERE e.tenant_id = '$tenant' AND right(e.number, 6)::int % 5 < 2)
                    INSERT INTO bank_match (id, tenant_id, statement_id, total, line_count, item_count)
                    SELECT match_id, '$tenant', '$statement', amount, 1, 1 FROM chosen
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO bank_match_item (id, tenant_id, match_id, entry_id, line_no, amount, entry_date)
                    SELECT gen_random_uuid(), '$tenant', md5('m' || e.id)::uuid, e.id, 1, l.debit - l.credit, l.entry_date
                    FROM journal_entry e JOIN journal_entry_line l ON l.tenant_id = e.tenant_id AND l.entry_id = e.id AND l.line_no = 1
                    WHERE e.tenant_id = '$tenant' AND right(e.number, 6)::int % 5 < 2
                    """.trimIndent(),
                )
                listOf(
                    "journal_entry",
                    "journal_entry_line",
                    "bank_account",
                    "bank_statement",
                    "bank_statement_line",
                    "bank_match",
                    "bank_match_item",
                ).forEach {
                    s.execute("ALTER TABLE $it ENABLE TRIGGER USER")
                    s.execute("ANALYZE $it")
                }
            }
        }
        val report = StringBuilder()
        val ledger = "ledger" to bankLedger
        val through = "through" to java.time.LocalDate.of(2026, 11, 30)
        val book =
            "SELECT b.entry_id, b.line_no, b.entry_date, b.debit, b.credit, b.entry_number FROM account_book_lines(:ledger, :through) b " +
                "WHERE ${StatementReads.UNMATCHED}"
        val page =
            plan(
                tenant,
                "UC-TRE-021, the first page of unmatched book items",
                "$book ORDER BY b.entry_date, b.posting_seq, b.line_no LIMIT 51",
                report,
                ledger,
                through,
            )
        val deep =
            plan(
                tenant,
                "UC-TRE-021, a deep page (offset 10 000)",
                "$book ORDER BY b.entry_date, b.posting_seq, b.line_no LIMIT 51 OFFSET 10000",
                report,
                ledger,
                through,
            )
        val amount =
            plan(
                tenant,
                "UC-TRE-021, by amount",
                "$book AND b.debit - b.credit = 1500 ORDER BY b.entry_date, b.posting_seq, b.line_no LIMIT 51",
                report,
                ledger,
                through,
            )
        val totals =
            plan(
                tenant,
                "UC-TRE-019, the outstanding book totals",
                "SELECT coalesce(sum(b.debit), 0), coalesce(sum(b.credit), 0) FROM account_book_lines(:ledger, :through) b " +
                    "WHERE ${StatementReads.UNMATCHED}",
                report,
                ledger,
                through,
            )
        val balance =
            plan(
                tenant,
                "AccountLines.balance at the month end",
                "SELECT coalesce(sum(debit), 0) - coalesce(sum(credit), 0) FROM journal_entry_line WHERE tenant_id = :tenant " +
                    "AND account_id = :ledger " +
                    "AND entry_date <= :through",
                report,
                ledger,
                through,
            )
        val suggestions =
            plan(
                tenant,
                "UC-TRE-022, the candidate pairs",
                "SELECT l.id, b.entry_id, b.line_no FROM bank_statement_line l JOIN bank_statement s ON s.tenant_id = " +
                    "l.tenant_id AND s.id = l.statement_id " +
                    "JOIN account_book_lines(:ledger, :through) b ON b.debit - b.credit = l.amount AND b.entry_date BETWEEN " +
                    "l.line_date - 45 AND l.line_date + 5 " +
                    "WHERE l.tenant_id = :tenant AND l.bank_account_id = :bank AND l.status = 'PENDIENTE' AND s.year * 12 + " +
                    "s.month - 1 <= 24322 " +
                    "AND ${StatementReads.UNMATCHED} ORDER BY l.id, b.entry_id, b.line_no",
                report,
                ledger,
                through,
                "bank" to bank,
            )
        val lines =
            plan(
                tenant,
                "UC-TRE-020, the statement's lines in the bank's order",
                "SELECT l.id FROM bank_statement_line l WHERE l.tenant_id = :tenant AND l.statement_id = :statement AND " +
                    "l.status = ANY('{PENDIENTE,CONCILIADA}') " +
                    "ORDER BY (l.statement_id = :statement), l.line_date, l.batch_no, l.position, l.id LIMIT 51",
                report,
                "statement" to statement,
            )
        val counts =
            plan(
                tenant,
                "UC-TRE-019, the counts by status",
                "SELECT count(*) FILTER (WHERE status <> 'DESCARTADA'), count(*) FILTER (WHERE status = 'PENDIENTE') FROM " +
                    "bank_statement_line " +
                    "WHERE tenant_id = :tenant AND statement_id = :statement",
                report,
                "statement" to statement,
            )
        val guard =
            plan(
                tenant,
                "The void guard and the void hold: an entry's live match in a closed statement",
                "SELECT 1 FROM bank_match_item i JOIN bank_match m ON m.tenant_id = i.tenant_id AND m.id = i.match_id " +
                    "JOIN bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id " +
                    "WHERE i.tenant_id = :tenant AND i.entry_id = md5(:seed)::uuid AND i.active AND s.status = 'CERRADO'",
                report,
                "seed" to "$tenant" + "5",
            )
        val carried =
            plan(
                tenant,
                "UC-TRE-020 carried=true, the account's pending lines of earlier statements first",
                "SELECT l.id FROM bank_statement_line l WHERE l.tenant_id = :tenant " +
                    "AND (l.statement_id = :statement OR (l.bank_account_id = :bank " +
                    "AND l.status = 'PENDIENTE' AND EXISTS (SELECT 1 FROM bank_statement s " +
                    "WHERE s.tenant_id = l.tenant_id AND s.id = l.statement_id " +
                    "AND s.year * 12 + s.month - 1 < 24322))) AND l.status = ANY('{PENDIENTE,CONCILIADA}') " +
                    "ORDER BY (l.statement_id = :statement), l.line_date, l.batch_no, l.position, l.id LIMIT 51",
                report,
                "statement" to statement,
                "bank" to bank,
            )
        val keys =
            org.springframework.jdbc.support.SqlArrayValue(
                "text",
                *(1..LINES).map { "2026-11-${"%02d".format(1 + it % 30)}|${1000 + it}||1" }.toTypedArray(),
            )
        val dedupe =
            plan(
                tenant,
                "UC-TRE-009, the duplicates of a request of 3 000 lines",
                "SELECT dedupe_key FROM bank_statement_line WHERE tenant_id = :tenant AND bank_account_id = :bank " +
                    "AND dedupe_key = ANY(:keys) " +
                    "AND status <> 'DESCARTADA' ORDER BY dedupe_key",
                report,
                "bank" to bank,
                "keys" to keys,
            )
        val pendingTotals =
            plan(
                tenant,
                "UC-TRE-013 and bank_statement_close_verify, the pending lines up to the statement",
                "SELECT coalesce(sum(l.amount) FILTER (WHERE l.amount > 0), 0), coalesce(-sum(l.amount) FILTER (WHERE l.amount < 0), 0) " +
                    "FROM bank_statement_line l JOIN bank_statement ls ON ls.tenant_id = l.tenant_id AND ls.id = l.statement_id " +
                    "WHERE l.tenant_id = :tenant AND l.bank_account_id = :bank AND l.status = 'PENDIENTE' " +
                    "AND (ls.year, ls.month) <= (2026, 11)",
                report,
                "bank" to bank,
            )
        val statements =
            plan(
                tenant,
                "UC-TRE-010, the default page and its count",
                "SELECT s.id, (SELECT count(*) FROM bank_statement c WHERE c.tenant_id = s.tenant_id) FROM bank_statement s " +
                    "JOIN bank_account b ON b.tenant_id = s.tenant_id AND b.id = s.bank_account_id WHERE s.tenant_id = :tenant " +
                    "AND s.status = ANY('{ABIERTO,CERRADO}') ORDER BY s.year DESC, s.month DESC, b.name, s.id LIMIT 51",
                report,
            )
        File("build").mkdirs()
        File("build/reconciliation-plans.txt").writeText(report.toString())

        // account_book_lines is inlined: no Function Scan, the account's book index serves it.
        for (p in listOf(page, deep, amount, totals, suggestions)) assertTrue(!p.contains("Function Scan"), p)
        // A page reads the account's lines in order; an aggregate over half the tenant's lines may read them whole (hash joins).
        for (p in listOf(page, deep, amount)) assertTrue(p.contains("journal_entry_line_account_book_idx"), p)
        assertTrue(page.contains("bank_match_item_line_") && ms(page) < BUDGET_MS, page)
        assertTrue(ms(deep) < BUDGET_MS && ms(totals) < BUDGET_MS && ms(suggestions) < BUDGET_MS, "$deep\n$totals\n$suggestions")
        assertTrue(ms(balance) < BUDGET_MS, balance)
        assertTrue(lines.contains("bank_statement_line") && ms(lines) < BUDGET_MS, lines)
        assertTrue(ms(counts) < BUDGET_MS, counts)
        assertTrue(
            (guard.contains("bank_match_item_line_uq") || guard.contains("bank_match_item_line_idx")) && ms(guard) < LOOKUP_MS,
            guard,
        )
        assertTrue(lines.contains("bank_statement_line_order_idx") || lines.contains("bank_statement_line_statement_idx"), lines)
        assertTrue(carried.contains("bank_statement_line_") && ms(carried) < BUDGET_MS, carried)
        assertTrue(dedupe.contains("bank_statement_line_dedupe_uq") && ms(dedupe) < BUDGET_MS, dedupe)
        assertTrue(ms(pendingTotals) < BUDGET_MS && ms(statements) < BUDGET_MS, "$pendingTotals\n$statements")
    }

    private companion object {
        const val ENTRIES = 50_000
        const val LINES = 3_000
        const val BUDGET_MS = 60.0
        const val LOOKUP_MS = 5.0
    }
}
