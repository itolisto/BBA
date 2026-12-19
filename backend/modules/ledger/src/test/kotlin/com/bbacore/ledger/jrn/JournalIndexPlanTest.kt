package com.bbacore.ledger.jrn

import com.bbacore.ledger.LedgerFixtures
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
 * The plans the journal's queries get at three years of a busy tenant (db/CLAUDE.md, "Indexes"; review of 2026-11-18): 360 000
 * entries and 720 000 lines, 1% voided with their reversals, accounts used often, sometimes and rarely, next to 20 small tenants.
 * Parallel workers are off, as under load. The plans are asserted, so an index that stops serving its query fails here; they and
 * their times are written to `build/index-plans.txt` for the migrations' evidence. Run as the application role, tenant bound.
 * A volume test: it runs with `-PvolumeTests`, which `scripts/verify.sh --full` passes.
 */
@Tag("volume")
class JournalIndexPlanTest : AbstractApiTest() {
    @Autowired private lateinit var jdbc: JdbcClient

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var journal: JournalService

    private fun load(tenant: UUID): LedgerSeed.VolumeAccounts = LedgerSeed.volume(tenant, YEARS, PER_YEAR, COMMON)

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
                // Measured warm: the statement runs once first, so the time is not that of the first read of pages the bulk
                // load left unread or dirty (a 5 ms budget measured 8.7 ms cold in a full run, 2026-11-20).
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

    /**
     * Names a supplier on every 20th manual entry, one of 100 in turn, as a manual entry's partner is stored (slice 12e), with the
     * user triggers off as the bulk load has them (the partner is frozen once posted); answers one of the 100.
     */
    private fun namePartners(tenant: UUID): UUID {
        TestTenants.asOwner(tenant) { connection ->
            connection.autoCommit = false
            connection.createStatement().use { statement ->
                statement.execute("ALTER TABLE journal_entry DISABLE TRIGGER USER")
                statement.execute(
                    "UPDATE journal_entry SET partner_kind = 'SUPPLIER', partner_id = md5('partner' || ((posting_seq / 20) % 100))::uuid " +
                        "WHERE tenant_id = '$tenant' AND origin = 'MANUAL' AND posting_seq % 20 = 0",
                )
                statement.execute("ALTER TABLE journal_entry ENABLE TRIGGER USER")
            }
            connection.commit()
            // The update leaves the touched pages not all-visible; vacuumed as the load leaves the table, so the counts that read
            // the entries' indexes alone (UC-PER-001's per period) are measured as before, not on a visibility map the test spoiled.
            connection.autoCommit = true
            connection.createStatement().use { it.execute("VACUUM (ANALYZE) journal_entry") }
            connection.autoCommit = false // asOwner commits when the block ends
        }
        return TestTenants.query(tenant, "SELECT md5('partner' || 40)::uuid AS id").single()["id"] as UUID
    }

    private fun executionMs(plan: String): Double = Regex("Execution Time: ([0-9.]+) ms").find(plan)!!.groupValues[1].toDouble()

    /**
     * The 95th percentile of [RUNS] runs of [sql] itself, warm. For an aggregate over many rows: `EXPLAIN ANALYZE` times every
     * row through every node, which for 120 000 rows costs more than the count (entries of each period: 11.6 to 13.1 ms under
     * `EXPLAIN ANALYZE`, a p95 of 3.4 ms run as is, 2026-11-20).
     */
    private fun p95Ms(
        tenant: UUID,
        title: String,
        sql: String,
        report: StringBuilder,
        vararg parameters: Pair<String, Any?>,
    ): Double {
        val times =
            tenantTransaction
                .execute(tenant) {
                    jdbc.sql("SET LOCAL max_parallel_workers_per_gather = 0").update()
                    (0..RUNS).map {
                        var statement = jdbc.sql(sql).param("tenant", tenant)
                        parameters.forEach { (name, value) -> statement = statement.param(name, value) }
                        val start = System.nanoTime()
                        statement.query { _, _ -> 0 }.list()
                        (System.nanoTime() - start) / NANOS_PER_MS
                    }
                }.drop(1)
                .sorted()
        val p95 = times[(times.size * P95).toInt() - 1]
        report.append("-- $title: p95 ${"%.2f".format(p95)} ms of $RUNS runs (median ${"%.2f".format(times[times.size / 2])} ms)\n\n")
        return p95
    }

    @Test
    fun `the register, its filters, the lookups and the purge use their indexes at three years of a busy tenant`() {
        val busy = TestTenants.create()
        val accounts = load(busy)
        repeat(SMALL_TENANTS) { LedgerFixtures.openYear(TestTenants.create(), YEARS.last()) }
        val report = StringBuilder()
        val select = "SELECT e.id, e.number, e.entry_date FROM journal_entry e WHERE e.tenant_id = :tenant"
        val range = "AND e.entry_date BETWEEN '2024-01-01' AND '2026-12-31'"
        val byDate = "ORDER BY e.entry_date DESC, e.number DESC LIMIT 51"

        fun byAccount(account: UUID) =
            "$select $range AND EXISTS (SELECT 1 FROM journal_entry_line l WHERE l.tenant_id = e.tenant_id AND l.entry_id = e.id " +
                "AND l.account_id = '$account' AND l.entry_date BETWEEN '2024-01-01' AND '2026-12-31') $byDate"

        val register = plan(busy, "Register, three years, first page", "$select $range $byDate", report)
        val deep = plan(busy, "Register, deepest page allowed (rows 9 801 to 10 000)", "$select $range $byDate OFFSET 9800", report)
        val voided = plan(busy, "Register, voided only", "$select $range AND e.status = 'VOIDED' $byDate", report)
        val reversals = plan(busy, "Register, reversals only", "$select $range AND e.type = 'RV' $byDate", report)
        // TC-JRN-002-17 (slice 12e, BR-JRN-017): one partner of 100, each named on 1 manual entry in 2 000.
        val partner = namePartners(busy)
        val byPartner =
            plan(
                busy,
                "Register by a partner (1 entry in 2 000)",
                "$select $range AND e.partner_kind = 'SUPPLIER' AND e.partner_id = '$partner' $byDate",
                report,
            )
        val byNumber = plan(busy, "Register by number descending", "$select $range ORDER BY e.number DESC LIMIT 51", report)
        val search =
            plan(
                busy,
                "Register, text search over one year (a rare term: the whole year is read)",
                "$select AND e.entry_date BETWEEN '2026-01-01' AND '2026-12-31' " +
                    "AND (e.number ILIKE :q ESCAPE '\\' OR e.concept ILIKE :q ESCAPE '\\') $byDate",
                report,
                "q" to "%no-such-text%",
            )
        // TC-JRN-002-22 (V338, BR-JRN-024): the wide search over one year, the conditions built by the service itself.

        fun wide(
            title: String,
            text: String,
        ): String {
            val parameters = linkedMapOf<String, Any?>()
            val condition = tenantTransaction.execute(busy) { journal.searchCondition(text, emptySet(), parameters) }
            return plan(
                busy,
                title,
                "$select AND e.entry_date BETWEEN '2026-01-01' AND '2026-12-31' AND $condition $byDate",
                report,
                *parameters.map { (name, value) -> name to value }.toTypedArray(),
            )
        }
        val wideRare = wide("Register, wide search over one year, one rare token", "no-such-text")
        // The worst case: eight tokens that each name accounts the lines use, so every entry is tested against all eight.
        val frequentName = TestTenants.query(busy, "SELECT name FROM account WHERE id = ?", accounts.frequent).single()["name"] as String
        val wideWorst =
            wide(
                "Register, wide search over one year, 8 tokens naming the account on every entry",
                "$frequentName ".repeat(8 / frequentName.split(' ').size),
            )
        val frequent = plan(busy, "Register by an account on every entry", byAccount(accounts.frequent), report)
        val sometimes = plan(busy, "Register by an account on 1 entry in $COMMON", byAccount(accounts.sometimes), report)
        val rare = plan(busy, "Register by an account on 1 entry in 1 000", byAccount(accounts.rare), report)
        val lookup =
            plan(
                busy,
                "Accounts of a 500-line entry, locked shared",
                "SELECT id, code FROM account WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR SHARE",
                report,
                "ids" to
                    org.springframework.jdbc.support
                        .SqlArrayValue("uuid", *accounts.posting.toTypedArray()),
            )
        val purge =
            plan(
                busy,
                "Idempotency purge, one batch",
                "SELECT tenant_id, user_id, key FROM idempotency_key WHERE tenant_id = :tenant AND created_at < now() ORDER BY created_at LIMIT 1000",
                report,
            )
        // UC-PER-001: the entries of each period of the year, a plain count (UseCase-PER.md, "Counts").
        val perPeriodSql =
            "SELECT p.id, p.month, (SELECT count(*) FROM journal_entry e WHERE e.tenant_id = p.tenant_id AND e.period_id = p.id) " +
                "AS entry_count FROM accounting_period p WHERE p.tenant_id = :tenant AND p.year = 2026 ORDER BY p.month"
        val perPeriod = plan(busy, "Entries of each period of one year (10 000 a month)", perPeriodSql, report)
        val perPeriodP95 = p95Ms(busy, "Entries of each period of one year, the statement itself", perPeriodSql, report)
        // UC-COA-002: the lines of each account of one page of the chart, from the stored balances (UseCase-COA.md, "Counts").
        val pageIds =
            "ids" to
                org.springframework.jdbc.support
                    .SqlArrayValue("uuid", *accounts.posting.take(PAGE).toTypedArray())
        val perAccountSql =
            "SELECT b.account_id, sum(b.line_count) AS line_count FROM account_period_balance b " +
                "WHERE b.tenant_id = :tenant AND b.account_id = ANY(:ids) GROUP BY b.account_id ORDER BY b.account_id"
        val perAccount = plan(busy, "Lines of each account of a page of 200, from the stored balances", perAccountSql, report, pageIds)
        val perAccountP95 = p95Ms(busy, "Lines of each account of a page of 200, the statement itself", perAccountSql, report, pageIds)
        // The same figures counted from the lines, which is what the stored count of V20261120120000 replaces: recorded, not asserted.
        val countedSql =
            "SELECT l.account_id, count(*) AS line_count FROM journal_entry_line l " +
                "WHERE l.tenant_id = :tenant AND l.account_id = ANY(:ids) GROUP BY l.account_id ORDER BY l.account_id"
        plan(busy, "Lines of each account of a page of 200, counted from the lines", countedSql, report, pageIds)
        p95Ms(busy, "Lines of each account of a page of 200, counted from the lines, the statement itself", countedSql, report, pageIds)
        File("build").mkdirs()
        File("build/index-plans.txt").writeText(report.toString())

        assertTrue(register.contains("journal_entry_register_idx") && !register.contains("Seq Scan"), register)
        assertTrue(deep.contains("journal_entry_register_idx") && executionMs(deep) < BUDGET_MS, deep)
        assertTrue(voided.contains("journal_entry_voided_idx"), voided)
        assertTrue(reversals.contains("journal_entry_reversal_idx"), reversals)
        assertTrue(byPartner.contains("journal_entry_partner_idx") && executionMs(byPartner) < BUDGET_MS, byPartner)
        assertTrue(byNumber.contains("journal_entry_tenant_number_uq") && !byNumber.contains("Sort Key"), byNumber)
        // No index serves it (ILIKE is not leakproof, see the migration); the range bound keeps it to one year of one tenant.
        assertTrue(executionMs(search) < SEARCH_BUDGET_MS, search)
        assertTrue(executionMs(wideRare) < SEARCH_BUDGET_MS, wideRare)
        assertTrue(executionMs(wideWorst) < SEARCH_BUDGET_MS, wideWorst)
        for (filter in listOf(frequent, sometimes, rare)) {
            assertTrue(!filter.contains("Seq Scan on journal_entry"), filter)
            assertTrue(executionMs(filter) < BUDGET_MS, filter)
        }
        assertTrue(rare.contains("journal_entry_line_account_book_idx"), rare)
        // 251 accounts of 364 in the tenant: a sequential read of the tenant's accounts is as good as an index here.
        assertTrue(executionMs(lookup) < LOOKUP_BUDGET_MS, lookup)
        assertTrue(purge.contains("idempotency_key_created_idx") || purge.contains("idempotency_key_pkey"), purge)
        // db/CLAUDE.md, "Counters", rule 3: an aggregate above 20% of the budget is stored instead.
        assertTrue(perPeriod.contains("journal_entry_period_idx") && !perPeriod.contains("Seq Scan on journal_entry"), perPeriod)
        assertTrue(perPeriodP95 < COUNT_BUDGET_MS, "p95 $perPeriodP95 ms\n$perPeriod")
        assertTrue(perAccountP95 < COUNT_BUDGET_MS, "p95 $perAccountP95 ms\n$perAccount")
    }

    private companion object {
        val YEARS = listOf(2024, 2025, 2026)
        const val PER_YEAR = 120_000
        const val COMMON = 50
        const val SMALL_TENANTS = 20

        /** The latency budget of a list (db/CLAUDE.md, "Counters"). */
        const val BUDGET_MS = 60.0
        const val LOOKUP_BUDGET_MS = 5.0

        /** 20% of [BUDGET_MS]: above it a count is stored (db/CLAUDE.md, "Counters", rule 3). */
        const val COUNT_BUDGET_MS = 12.0
        const val PAGE = 200
        const val RUNS = 40
        const val P95 = 0.95
        const val NANOS_PER_MS = 1_000_000.0

        /** A search reads a whole year when the term is rare: accepted up to this, recorded in the migration. */
        const val SEARCH_BUDGET_MS = 150.0
    }
}
