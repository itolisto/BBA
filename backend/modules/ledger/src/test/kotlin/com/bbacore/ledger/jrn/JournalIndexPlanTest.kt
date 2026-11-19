package com.bbacore.ledger.jrn

import com.bbacore.ledger.LedgerFixtures
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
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

    private class Accounts(
        val frequent: UUID,
        val sometimes: UUID,
        val rare: UUID,
        val posting: List<UUID>,
    )

    private fun load(tenant: UUID): Accounts {
        val chart = LedgerFixtures.chart(tenant)
        YEARS.forEach { LedgerFixtures.openYear(tenant, it) }
        val posting = chart.filterKeys { it.length == 9 }.values.sorted()
        val accounts = Accounts(frequent = posting[0], sometimes = posting[1], rare = posting[COMMON + 1], posting = posting)
        val common = posting.take(COMMON).joinToString(",") { "'$it'" }
        TestTenants.asOwner(tenant) { connection ->
            connection.autoCommit = false
            connection.createStatement().use { statement ->
                // Bulk load with the user triggers off (they are tested elsewhere); the DDL is transactional.
                statement.execute("ALTER TABLE journal_entry DISABLE TRIGGER USER")
                statement.execute("ALTER TABLE journal_entry_line DISABLE TRIGGER USER")
                // Entry n of year y: every 100th is voided by entry n+1, its reversal (type AJ). Ids are derived from n.
                statement.execute(
                    """
                    INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency,
                      total, line_count, reference, reversal_of, reversed_by, void_reason, created_at, created_by, updated_at, updated_by)
                    SELECT md5('$tenant' || n)::uuid, '$tenant',
                           CASE WHEN n % 100 = 1 AND n > 1 THEN 'AJ' ELSE 'DI' END || '-' || y || '-' || lpad(n::text, 6, '0'),
                           CASE WHEN n % 100 = 1 AND n > 1 THEN 'AJ' ELSE 'DI' END,
                           CASE WHEN n % 100 = 1 AND n > 1 THEN 'REVERSAL' ELSE 'MANUAL' END,
                           make_date(y, 1, 1) + (n % 365), p.id,
                           CASE WHEN n % 100 = 1 AND n > 1 THEN NULL WHEN n % 500 = 0 THEN 'Compra de papelería ' || n ELSE 'Concepto ' || n END,
                           CASE WHEN n % 100 = 0 AND n < ${PER_YEAR * YEARS.size} THEN 'VOIDED' ELSE 'POSTED' END, 'GTQ', 1000, 2,
                           CASE WHEN n % 100 = 1 AND n > 1 THEN 'DI-' || (${YEARS.first()} + (n - 2) / $PER_YEAR) || '-' || lpad((n - 1)::text, 6, '0') END,
                           CASE WHEN n % 100 = 1 AND n > 1 THEN md5('$tenant' || (n - 1))::uuid END,
                           CASE WHEN n % 100 = 0 AND n < ${PER_YEAR * YEARS.size} THEN md5('$tenant' || (n + 1))::uuid END,
                           CASE WHEN n % 100 = 0 AND n < ${PER_YEAR * YEARS.size} THEN 'prueba' END,
                           now(), gen_random_uuid(), now(), gen_random_uuid()
                    FROM generate_series(1, ${PER_YEAR * YEARS.size}) AS n
                    CROSS JOIN LATERAL (SELECT ${YEARS.first()} + (n - 1) / $PER_YEAR AS y) AS year
                    JOIN accounting_period p ON p.tenant_id = '$tenant' AND p.year = y
                      AND p.month = extract(month FROM make_date(y, 1, 1) + (n % 365))::int
                    """.trimIndent(),
                )
                // Line 1 on a common account (one in $COMMON), every 1 000th on the rare one; line 2 on the frequent one.
                statement.execute(
                    """
                    WITH acc AS (SELECT array[$common]::uuid[] AS ids)
                    INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, entry_date, period_id)
                    SELECT e.tenant_id, e.id, l.n,
                           CASE WHEN l.n = 2 THEN '${accounts.frequent}'::uuid
                                WHEN right(e.number, 6)::int % 1000 = 0 THEN '${accounts.rare}'::uuid
                                ELSE acc.ids[1 + right(e.number, 6)::int % $COMMON] END,
                           CASE WHEN l.n = 1 THEN 1000 ELSE 0 END, CASE WHEN l.n = 1 THEN 0 ELSE 1000 END,
                           e.entry_date, e.period_id
                    FROM journal_entry e CROSS JOIN acc CROSS JOIN LATERAL generate_series(1, 2) AS l(n)
                    WHERE e.tenant_id = '$tenant'
                    """.trimIndent(),
                )
                statement.execute("ALTER TABLE journal_entry ENABLE TRIGGER USER")
                statement.execute("ALTER TABLE journal_entry_line ENABLE TRIGGER USER")
            }
            connection.commit()
        }
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.createStatement().use {
                it.execute("VACUUM ANALYZE journal_entry")
                it.execute("VACUUM ANALYZE journal_entry_line")
                it.execute("VACUUM ANALYZE account")
            }
        }
        return accounts
    }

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
                var statement = jdbc.sql("EXPLAIN (ANALYZE, BUFFERS) $sql").param("tenant", tenant)
                parameters.forEach { (name, value) -> statement = statement.param(name, value) }
                statement.query(String::class.java).list().joinToString("\n")
            }
        val time = Regex("Execution Time: ([0-9.]+) ms").find(text)?.groupValues?.get(1)
        report.append("-- $title: $time ms\n-- $sql\n").append(text.lines().joinToString("\n") { "--   $it" }).append("\n\n")
        return text
    }

    private fun executionMs(plan: String): Double = Regex("Execution Time: ([0-9.]+) ms").find(plan)!!.groupValues[1].toDouble()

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
        val reversals = plan(busy, "Register, reversals only", "$select $range AND e.type = 'AJ' $byDate", report)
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
        File("build").mkdirs()
        File("build/index-plans.txt").writeText(report.toString())

        assertTrue(register.contains("journal_entry_register_idx") && !register.contains("Seq Scan"), register)
        assertTrue(deep.contains("journal_entry_register_idx") && executionMs(deep) < BUDGET_MS, deep)
        assertTrue(voided.contains("journal_entry_voided_idx"), voided)
        assertTrue(reversals.contains("journal_entry_reversal_idx"), reversals)
        assertTrue(byNumber.contains("journal_entry_tenant_number_uq") && !byNumber.contains("Sort Key"), byNumber)
        // No index serves it (ILIKE is not leakproof, see the migration); the range bound keeps it to one year of one tenant.
        assertTrue(executionMs(search) < SEARCH_BUDGET_MS, search)
        for (filter in listOf(frequent, sometimes, rare)) {
            assertTrue(!filter.contains("Seq Scan on journal_entry"), filter)
            assertTrue(executionMs(filter) < BUDGET_MS, filter)
        }
        assertTrue(rare.contains("journal_entry_line_account_date_idx"), rare)
        // 251 accounts of 364 in the tenant: a sequential read of the tenant's accounts is as good as an index here.
        assertTrue(executionMs(lookup) < LOOKUP_BUDGET_MS, lookup)
        assertTrue(purge.contains("idempotency_key_created_idx") || purge.contains("idempotency_key_pkey"), purge)
    }

    private companion object {
        val YEARS = listOf(2024, 2025, 2026)
        const val PER_YEAR = 120_000
        const val COMMON = 50
        const val SMALL_TENANTS = 20

        /** The latency budget of a list (db/CLAUDE.md, "Counters"). */
        const val BUDGET_MS = 60.0
        const val LOOKUP_BUDGET_MS = 5.0

        /** A search reads a whole year when the term is rare: accepted up to this, recorded in the migration. */
        const val SEARCH_BUDGET_MS = 150.0
    }
}
