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

    private fun jdbcLine(
        tenant: UUID,
        sql: String,
    ): UUID =
        tenantTransaction.execute(tenant) {
            jdbc
                .sql(sql)
                .param("tenant", tenant)
                .query(UUID::class.java)
                .single()
        }

    private fun ms(plan: String): Double = Regex("Execution Time: ([0-9.]+) ms").find(plan)!!.groupValues[1].toDouble()

    @Test
    fun `the book items, the figures, the suggestions, the lines and the void guard use their indexes at a busy account`() {
        val tenant = TestTenants.create()
        val accounts = LedgerSeed.chart(tenant)
        LedgerSeed.openYear(tenant, 2026)
        val bankLedger = accounts.getValue("111020101")
        val skewLedger = accounts.getValue("111020102")
        val skewBank = UUID.randomUUID()
        val skewStatement = UUID.randomUUID()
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
                    "bank_movement",
                    "card_settlement",
                    "bank_statement_line_claim",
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
                // Slice 12e stage 1b (db-reviewer 2026-12-07, warning 1): one entry in twenty voided, its reversal three days later
                // (one in forty on its own date), so account_book_lines' branch for the pairs dated apart is planned and run.
                s.execute(
                    """
                    INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency, total,
                      line_count, reference, reversal_of, created_at, created_by, updated_at, updated_by, posting_seq)
                    SELECT md5('r' || e.id)::uuid, e.tenant_id, 'RV-2026-' || right(e.number, 6), 'RV', 'REVERSAL', d.day, p.id,
                           'Reversión de ' || e.number, 'POSTED', 'GTQ', e.total, 2, e.number, e.id, now(), gen_random_uuid(), now(),
                           gen_random_uuid(), nextval('journal_entry_posting_seq')
                    FROM journal_entry e
                    CROSS JOIN LATERAL (SELECT e.entry_date + CASE WHEN right(e.number, 6)::int % 40 = 0 THEN 0 ELSE 3 END AS day) d
                    JOIN accounting_period p ON p.tenant_id = e.tenant_id AND p.year = 2026 AND p.month = extract(month FROM d.day)::int
                    WHERE e.tenant_id = '$tenant' AND right(e.number, 6)::int % 20 = 0
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, entry_date, period_id, entry_number,
                      posting_seq)
                    SELECT r.tenant_id, r.id, l.line_no, l.account_id, l.credit, l.debit, r.entry_date, r.period_id, r.number, r.posting_seq
                    FROM journal_entry r JOIN journal_entry_line l ON l.tenant_id = r.tenant_id AND l.entry_id = r.reversal_of
                    WHERE r.tenant_id = '$tenant' AND r.origin = 'REVERSAL'
                    """.trimIndent(),
                )
                s.execute(
                    "UPDATE journal_entry e SET status = 'VOIDED', reversed_by = r.id, void_reason = 'x', version = 2, " +
                        "counterpart_date = r.entry_date FROM journal_entry r " +
                        "WHERE e.tenant_id = '$tenant' AND r.tenant_id = e.tenant_id AND r.reversal_of = e.id",
                )
                s.execute(
                    "UPDATE journal_entry r SET counterpart_date = o.entry_date FROM journal_entry o " +
                        "WHERE r.tenant_id = '$tenant' AND o.tenant_id = r.tenant_id AND o.id = r.reversal_of",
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
                // The fix round of 10a: 20 000 card settlements (UC-TRE-016's list; its indexes owed from stage 2) and 20 000 bank
                // movements recorded from a line (BR-TRE-016), on the earlier statements' lines and on entries of their own.
                s.execute(
                    """
                    WITH l AS (SELECT id, line_date, amount, row_number() OVER (ORDER BY id) AS n FROM bank_statement_line
                                WHERE tenant_id = '$tenant' AND statement_id <> '$statement'),
                         e AS (SELECT id, row_number() OVER (ORDER BY id) AS n FROM journal_entry WHERE tenant_id = '$tenant')
                    INSERT INTO card_settlement (id, tenant_id, bank_account_id, settlement_date, processor, processor_reference, gross,
                      fee, net, concept, statement_line_id, receivable_account_id, entry_id, status, void_reason, voided_at, voided_by)
                    SELECT gen_random_uuid(), '$tenant', '$bank', l.line_date, CASE WHEN l.n % 2 = 0 THEN 'VisaNet' ELSE 'Credomatic' END,
                           'LIQ-' || l.n, l.amount, 0, l.amount, 'Liquidación', l.id, '$other', e.id,
                           CASE WHEN l.n % 10 = 0 THEN 'ANULADA' ELSE 'REGISTRADA' END, CASE WHEN l.n % 10 = 0 THEN 'x' END,
                           CASE WHEN l.n % 10 = 0 THEN now() END, CASE WHEN l.n % 10 = 0 THEN gen_random_uuid() END
                    FROM l JOIN e ON e.n = l.n WHERE l.n <= $SETTLEMENTS
                    """.trimIndent(),
                )
                s.execute(
                    """
                    WITH l AS (SELECT id, line_date, amount, row_number() OVER (ORDER BY id) AS n FROM bank_statement_line
                                WHERE tenant_id = '$tenant' AND statement_id <> '$statement'),
                         e AS (SELECT id, row_number() OVER (ORDER BY id) AS n FROM journal_entry WHERE tenant_id = '$tenant')
                    INSERT INTO bank_movement (id, tenant_id, kind, bank_account_id, counterpart_account_id, movement_date, amount,
                      bank_reference, concept, entry_id, statement_line_id)
                    SELECT gen_random_uuid(), '$tenant', 'DEPOSITO', '$bank', '$other', l.line_date, l.amount, 'D-' || l.n, 'Depósito',
                           e.id, l.id
                    FROM l JOIN e ON e.n = l.n WHERE l.n > $SETTLEMENTS AND l.n <= ${SETTLEMENTS * 2}
                    """.trimIndent(),
                )
                // 10a-2 (BR-TRE-016, one claim per line): the claims of those 40 000 documents, as the migration's backfill writes
                // them; a voided settlement's claim released.
                s.execute(
                    """
                    INSERT INTO bank_statement_line_claim (id, tenant_id, statement_line_id, document_type, document_id, entry_id, status,
                      released_at, released_by)
                    SELECT gen_random_uuid(), tenant_id, statement_line_id, 'CARD_SETTLEMENT', id, entry_id,
                           CASE status WHEN 'REGISTRADA' THEN 'ACTIVA' ELSE 'LIBERADA' END, voided_at, voided_by
                    FROM card_settlement WHERE tenant_id = '$tenant'
                    UNION ALL
                    SELECT gen_random_uuid(), tenant_id, statement_line_id, 'BANK_MOVEMENT', id, entry_id, 'ACTIVA', NULL, NULL
                    FROM bank_movement WHERE tenant_id = '$tenant' AND statement_line_id IS NOT NULL
                    """.trimIndent(),
                )
                // MEDIUM-1's skew: a second bank account whose November holds 3 000 lines of 777.00 and 3 000 book items of it.
                s.execute(
                    "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, " +
                        "has_movements) VALUES ('$skewBank', '$tenant', 'BAC', 'BAC Credomatic', 'MONETARIA', '2', '$skewLedger', true)",
                )
                s.execute(
                    "INSERT INTO bank_statement (id, tenant_id, bank_account_id, year, month, is_first, opening_balance) " +
                        "VALUES ('$skewStatement', '$tenant', '$skewBank', 2026, 11, true, 0)",
                )
                s.execute(
                    """
                    INSERT INTO bank_statement_line (id, tenant_id, statement_id, bank_account_id, kind, batch_no, position, line_date, amount,
                      dedupe_key, source, reference)
                    SELECT gen_random_uuid(), '$tenant', '$skewStatement', '$skewBank', 'MOVIMIENTO', 1, n, DATE '2026-11-10', 77700,
                           '2026-11-10|77700|N' || n || '|1', 'CSV', 'N' || n
                    FROM generate_series(1, $LINES) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency, total,
                      line_count, created_at, created_by, updated_at, updated_by, posting_seq)
                    SELECT md5('skew' || n)::uuid, '$tenant', 'DI-2026-' || lpad((100000 + n)::text, 6, '0'), 'DI', 'MANUAL', DATE '2026-11-10', p.id,
                           'Planilla ' || n, 'POSTED', 'GTQ', 77700, 2, now(), gen_random_uuid(), now(), gen_random_uuid(),
                           nextval('journal_entry_posting_seq')
                    FROM generate_series(1, $LINES) AS n
                    JOIN accounting_period p ON p.tenant_id = '$tenant' AND p.year = 2026 AND p.month = 11
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, entry_date, period_id, entry_number,
                      posting_seq)
                    SELECT e.tenant_id, e.id, l.n, CASE WHEN l.n = 1 THEN '$skewLedger'::uuid ELSE '$other'::uuid END,
                           CASE WHEN l.n = 1 THEN 77700 ELSE 0 END, CASE WHEN l.n = 1 THEN 0 ELSE 77700 END, e.entry_date, e.period_id,
                           e.number, e.posting_seq
                    FROM journal_entry e CROSS JOIN generate_series(1, 2) AS l(n) WHERE e.tenant_id = '$tenant' AND e.concept LIKE 'Planilla %'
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
                    "bank_movement",
                    "card_settlement",
                    "bank_statement_line_claim",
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
        // The fix round of 10a (security review LOW-1): the close's book balance and outstanding items in one statement.
        val figures =
            plan(
                tenant,
                "UC-TRE-013, the book balance and the outstanding items in one statement (bookFigures)",
                "SELECT x.entry_id FROM (SELECT b.entry_id, b.line_no, sum(b.debit - b.credit) OVER () AS book_balance, " +
                    "${StatementReads.UNMATCHED} AS outstanding, b.entry_date, b.posting_seq, row_number() OVER () AS n " +
                    "FROM account_book_lines(:ledger, :through) b) x WHERE x.outstanding OR x.n = 1 " +
                    "ORDER BY x.entry_date, x.posting_seq, x.line_no",
                report,
                ledger,
                through,
            )
        // Security review MEDIUM-1: the suggestions bounded and ranked in the database: the service's own text, at the account
        // above (distinct amounts) and at a second one whose November holds 3 000 lines and 3 000 items of one amount.
        val candidates = StatementQueryService.candidatesSql("l.id")
        val bounded =
            plan(
                tenant,
                "UC-TRE-022, the candidates bounded and ranked (distinct amounts)",
                candidates,
                report,
                ledger,
                through,
                "bank" to bank,
                "ordinal" to 24_322,
                "perSide" to StatementQueryService.PER_SIDE,
                "perAmount" to StatementQueryService.PER_AMOUNT,
                "limit" to StatementQueryService.MAX_PAIRS + 1,
            )
        val skewed =
            plan(
                tenant,
                "UC-TRE-022, the candidates bounded and ranked (3 000 lines and 3 000 items of one amount)",
                candidates,
                report,
                "ledger" to skewLedger,
                through,
                "bank" to skewBank,
                "ordinal" to 24_322,
                "perSide" to StatementQueryService.PER_SIDE,
                "perAmount" to StatementQueryService.PER_AMOUNT,
                "limit" to StatementQueryService.MAX_PAIRS + 1,
            )
        // UC-TRE-016 (owed from stage 2): the default page, a bank account's, by gross, a deep page.
        val settlementColumns = "id, settlement_date, gross, status"
        val settlements =
            plan(
                tenant,
                "UC-TRE-016, the default page (-date)",
                "SELECT $settlementColumns FROM card_settlement WHERE tenant_id = :tenant ORDER BY settlement_date DESC, id DESC LIMIT 51",
                report,
            )
        val byAccount =
            plan(
                tenant,
                "UC-TRE-016, one bank account's in a date range",
                "SELECT $settlementColumns FROM card_settlement WHERE tenant_id = :tenant AND bank_account_id = :bank " +
                    "AND settlement_date " +
                    ">= '2026-01-01' AND settlement_date <= '2026-03-31' ORDER BY settlement_date DESC, id DESC LIMIT 51",
                report,
                "bank" to bank,
            )
        val byGross =
            plan(
                tenant,
                "UC-TRE-016, by gross",
                "SELECT $settlementColumns FROM card_settlement WHERE tenant_id = :tenant ORDER BY gross DESC, id DESC LIMIT 51",
                report,
            )
        val settlementsDeep =
            plan(
                tenant,
                "UC-TRE-016, the deepest page allowed (offset 9 950)",
                "SELECT $settlementColumns FROM card_settlement WHERE tenant_id = :tenant ORDER BY settlement_date DESC, id DESC " +
                    "LIMIT 51 OFFSET 9950",
                report,
            )
        // UC-TRE-012 E9, UC-TRE-015 E8 and UC-POS-010 E11 (BR-TRE-016, 10a-2): the live claim of a line (LineClaims.live, read under
        // the line's lock by every posting from a line).
        val postedLine =
            jdbcLine(tenant, "SELECT statement_line_id FROM bank_movement WHERE tenant_id = :tenant ORDER BY id LIMIT 1")
        val posted =
            plan(
                tenant,
                "UC-TRE-012, UC-TRE-015 and UC-POS-010, the live claim of a line",
                "SELECT document_type, document_id FROM bank_statement_line_claim " +
                    "WHERE tenant_id = :tenant AND statement_line_id = :line " +
                    "AND status = 'ACTIVA'",
                report,
                "line" to postedLine,
            )
        // A void's release (LineClaims.release, the claim's row locked) and every agreement's read of its document's claim.
        val claimedDocument =
            jdbcLine(tenant, "SELECT id FROM card_settlement WHERE tenant_id = :tenant AND status = 'REGISTRADA' ORDER BY id LIMIT 1")
        val released =
            plan(
                tenant,
                "UC-TRE-008, UC-TRE-018 and UC-POS-011, a document's live claim locked for its release",
                "SELECT id FROM bank_statement_line_claim WHERE tenant_id = :tenant AND document_type = 'CARD_SETTLEMENT' " +
                    "AND document_id = :document AND status = 'ACTIVA' FOR UPDATE",
                report,
                "document" to claimedDocument,
            )
        val agreement =
            plan(
                tenant,
                "The agreements (bank_movement_agrees, card_settlement_entry_agrees, cash_deposit_correction_agrees): a document's claim",
                "SELECT statement_line_id, entry_id, status FROM bank_statement_line_claim WHERE tenant_id = :tenant " +
                    "AND document_type = 'CARD_SETTLEMENT' AND document_id = :document",
                report,
                "document" to claimedDocument,
            )
        val peek =
            plan(
                tenant,
                "StatementPostings.lines: a line with its statement's month, read before any lock (UC-POS-010 A1)",
                "SELECT l.id, l.statement_id, s.year, s.month, l.bank_account_id, l.line_date, l.amount, l.reference " +
                    "FROM bank_statement_line l JOIN bank_statement s ON s.tenant_id = l.tenant_id AND s.id = l.statement_id " +
                    "WHERE l.tenant_id = :tenant AND l.id = ANY(ARRAY[:line]::uuid[]) ORDER BY l.id",
                report,
                "line" to postedLine,
            )
        File("build").mkdirs()
        File("build/reconciliation-plans.txt").writeText(report.toString())
        // 10a-2: the claim's lookups by line and by document are index probes.
        assertTrue(posted.contains("bank_statement_line_claim_line_uq") && ms(posted) < LOOKUP_MS, posted)
        for (p in listOf(released, agreement)) assertTrue(p.contains("bank_statement_line_claim_document_uq") && ms(p) < LOOKUP_MS, p)
        assertTrue(Regex("Index Scan using bank_statement_line_(pkey|tenant_id_uq)").containsMatchIn(peek) && ms(peek) < LOOKUP_MS, peek)

        // account_book_lines is inlined: no Function Scan, the account's book index serves it.
        for (p in listOf(page, deep, amount, totals, suggestions)) assertTrue(!p.contains("Function Scan"), p)
        // A page reads the account's lines in order; an aggregate over half the tenant's lines may read them whole (hash joins).
        // The deep page (offset 10 000 of about 31 000 lines) is a near-tie: through the index about 32 ms, through hash joins and a
        // top-N sort about 54 ms, and 514 more lines left by another class of the module tip it (measured 2026-12-09, three whole-module
        // runs). Either plan is allowed there, held to the budget, to no JIT and to no Function Scan below; the first page and the
        // page by amount keep to the index.
        for (p in listOf(page, amount)) assertTrue(p.contains("journal_entry_line_account_book_idx"), p)
        // Slice 12e stage 1b: a pair dated apart is told by the entry's own counterpart_date, so the book items keep their plan and
        // cost class and no plan of them pays for JIT (db-reviewer 2026-12-07, blocker 1).
        for (p in listOf(page, deep, totals)) assertTrue(!p.contains("JIT:"), p)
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
        // A close reads every book line of the account once (it did twice before); here 30 000 of 50 000 are outstanding, far more
        // than a real month, and a close is a monthly write, so its budget is the write's, not a screen's.
        assertTrue(!figures.contains("Function Scan") && ms(figures) < CLOSE_MS, figures)
        // The account above carries 6 600 pending lines from 22 earlier months besides November's 3 000, a backlog no real account
        // keeps, and reads its whole book history for their amounts: measured 26 to 63 ms across runs (fix round of 10a), so the
        // suggestions, one button on the statement's page, get a budget of their own.
        assertTrue(!bounded.contains("Function Scan") && ms(bounded) < SUGGEST_MS, bounded)
        assertTrue(!skewed.contains("Function Scan") && ms(skewed) < BUDGET_MS, skewed)
        assertTrue(settlements.contains("card_settlement_date_idx") && ms(settlements) < LOOKUP_MS, settlements)
        // One bank account holds every settlement here, so its filter selects nothing and the date's index may serve it as well.
        assertTrue(byAccount.contains("card_settlement_") && ms(byAccount) < LOOKUP_MS, byAccount)
        assertTrue(byGross.contains("card_settlement_gross_idx") && ms(byGross) < LOOKUP_MS, byGross)
        assertTrue(ms(settlementsDeep) < BUDGET_MS, settlementsDeep)
    }

    private companion object {
        const val ENTRIES = 50_000
        const val LINES = 3_000
        const val SETTLEMENTS = 20_000
        const val CLOSE_MS = 200.0
        const val SUGGEST_MS = 120.0
        const val BUDGET_MS = 60.0
        const val LOOKUP_MS = 5.0
    }
}
