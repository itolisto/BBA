package com.bbacore.ledger.jrn

import com.bbacore.org.api.DimensionKind
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.TestPropertySource
import java.io.File
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * What posting and voiding cost, measured through the service's own SQL (ADR-0015, "Cost, measured before it is accepted"): the
 * p95 of a 2-line and a 500-line entry at 1, 8 and 32 concurrent posters in one busy tenant (one year of 120 000 entries loaded
 * first, so the indexes have their depth; every loaded line carries a branch, a business line and a cost centre, six in ten on
 * one of them), the p95 of their voids, and the WAL written per entry. Each phase runs twice: lines with no dimension (the
 * posting of before ADR-0015, on today's schema) and lines carrying all four, six in ten on the busy cost centre. Postings of
 * one tenant queue on its number counter, so the p95 at 32 posters is mostly the wait behind the others: a cost added inside
 * the posting shows there multiplied. Then TC-DIM-001-09: the bounded count of lines per value at that volume. The report goes
 * to `build/posting-cost.txt`; its figures go into the migration `jrn_line_dimensions` and UseCase-JRN.md. A volume test: it
 * runs with `-PvolumeTests`.
 */
@Tag("volume")
@TestPropertySource(properties = ["spring.datasource.hikari.maximum-pool-size=40"])
class JournalPostingCostTest : AbstractApiTest() {
    @Autowired private lateinit var journal: JournalService

    @Autowired private lateinit var usage: LedgerDimensionUsage

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var jdbc: JdbcClient

    private class Run(
        val millis: List<Double>,
        val ids: List<UUID>,
    )

    @Test
    fun `posting and voiding at 1, 8 and 32 posters in a busy tenant, TC-DIM-001-09 bounded usage at volume`() {
        // POSTING_COST_INDEX=1: measure the posting with the budget reader's parked index (T-BUD, ADR-0029, point 4; never a migration).
        val withIndex = System.getenv("POSTING_COST_INDEX") == "1"
        try {
            measure(withIndex)
        } finally {
            if (withIndex) {
                PostgresTestContainer.ownerConnection().use { c ->
                    c.createStatement().use { st -> st.execute("DROP INDEX IF EXISTS journal_entry_line_result_idx") }
                }
            }
        }
    }

    private fun measure(withIndex: Boolean) {
        val tenant = TestTenants.create()
        val region = TestDimensions.region(tenant, "01")
        val branch = TestDimensions.branch(tenant, region, "0101")
        val costCenters = (1..COST_CENTERS).map { TestDimensions.costCenter(tenant, "%02d".format(it)) }
        val unused = (1..UNUSED).map { TestDimensions.costCenter(tenant, "%02d".format(COST_CENTERS + it)) }
        val businessLine = TestDimensions.businessLine(tenant, "05")
        val project = TestDimensions.project(tenant, "001")
        val accounts =
            LedgerSeed.volume(
                tenant,
                listOf(VOLUME_YEAR),
                PER_YEAR,
                COMMON,
                LedgerSeed.VolumeDimensions(branch, costCenters, businessLine),
            )
        LedgerSeed.openYear(tenant, POSTING_YEAR)
        if (withIndex) {
            PostgresTestContainer.ownerConnection().use { connection ->
                connection.createStatement().use { st ->
                    st.execute(
                        "CREATE INDEX journal_entry_line_result_idx ON journal_entry_line " +
                            "(tenant_id, period_id, account_id, cost_center_id, business_line_id) INCLUDE (debit, credit, closing)",
                    )
                    st.execute("ANALYZE journal_entry_line")
                }
            }
        }
        val session = CurrentSession(tenant, UUID.randomUUID(), UUID.randomUUID(), setOf("journal.post", "journal.void"))
        // Whoever posted a manual entry cannot void it (BR-APR-007, since 2026-11-25): the voids are another person's.
        val voider = CurrentSession(tenant, UUID.randomUUID(), UUID.randomUUID(), setOf("journal.void"))
        val report =
            StringBuilder(
                "-- Posting cost, ${LocalDate.now()}: one tenant with $PER_YEAR entries of $VOLUME_YEAR loaded" +
                    (if (withIndex) ", with journal_entry_line_result_idx" else "") + "\n",
            )

        fun command(
            lines: Int,
            dimensions: Boolean,
        ): PostEntryCommand {
            fun line(
                n: Int,
                account: UUID,
                debit: Long,
                credit: Long,
            ) = if (dimensions) {
                LineCommand(
                    account,
                    "Línea $n",
                    debit,
                    credit,
                    branchId = branch,
                    costCenterId = if (n % 10 < 6) costCenters.first() else costCenters[1 + n % (COST_CENTERS - 1)],
                    businessLineId = businessLine,
                    projectId = project,
                )
            } else {
                LineCommand(account, "Línea $n", debit, credit)
            }
            val debits = (1 until lines).map { n -> line(n, accounts.posting[1 + n % COMMON], AMOUNT, 0) }
            return PostEntryCommand(
                LocalDate.of(POSTING_YEAR, 6, 15),
                "Medición",
                null,
                debits + line(0, accounts.frequent, 0, AMOUNT * (lines - 1)),
            )
        }

        fun post(
            lines: Int,
            dimensions: Boolean,
        ): UUID = tenantTransaction.execute(tenant) { journal.post(command(lines, dimensions), session).id }

        fun voidEntry(id: UUID) = tenantTransaction.execute(tenant) { journal.void(id, 1, "Medición", voider) }

        fun run(
            posters: Int,
            each: Int,
            work: (Int) -> UUID?,
        ): Run {
            val times = ConcurrentLinkedQueue<Double>()
            val ids = ConcurrentLinkedQueue<UUID>()
            val start = CountDownLatch(1)
            val pool = Executors.newFixedThreadPool(posters)
            repeat(posters) { poster ->
                pool.submit {
                    start.await()
                    repeat(each) { n ->
                        val begin = System.nanoTime()
                        work(poster * each + n)?.let { ids.add(it) }
                        times.add((System.nanoTime() - begin) / NANOS_PER_MS)
                    }
                }
            }
            start.countDown()
            pool.shutdown()
            check(pool.awaitTermination(30, TimeUnit.MINUTES)) { "the run did not finish" }
            assertEquals(posters * each, times.size, "every posting of the run went through")
            return Run(times.sorted(), ids.toList())
        }

        fun p95(values: List<Double>) = values[(values.size * P95).toInt() - 1]

        fun line(
            title: String,
            run: Run,
        ) {
            report.append(
                "-- $title: p95 ${"%.1f".format(p95(run.millis))} ms, median ${"%.1f".format(run.millis[run.millis.size / 2])} ms, " +
                    "${run.millis.size} runs\n",
            )
        }

        fun walBytes(): Long =
            PostgresTestContainer.ownerConnection().use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT pg_wal_lsn_diff(pg_current_wal_lsn(), '0/0')::bigint").use {
                        it.next()
                        it.getLong(1)
                    }
                }
            }

        repeat(WARM_UP) { post(2, dimensions = it % 2 == 0) }

        for (dimensions in listOf(false, true)) {
            report.append(if (dimensions) "\n-- Lines carrying the four dimensions\n" else "\n-- Lines with no dimension\n")
            val posted = mutableMapOf<Int, MutableList<UUID>>(2 to mutableListOf(), 500 to mutableListOf())
            for ((lines, plan) in listOf(2 to listOf(1 to 200, 8 to 40, 32 to 15), 500 to listOf(1 to 20, 8 to 4, 32 to 2))) {
                for ((posters, each) in plan) {
                    val result = run(posters, each) { post(lines, dimensions) }
                    posted.getValue(lines).addAll(result.ids)
                    line("Post $lines lines, $posters poster(s)", result)
                }
            }
            for ((lines, plan) in listOf(2 to listOf(1 to 100, 8 to 20), 500 to listOf(1 to 10, 8 to 2))) {
                val queue = ConcurrentLinkedQueue(posted.getValue(lines))
                for ((posters, each) in plan) {
                    line("Void $lines lines, $posters voider(s)", run(posters, each) { voidEntry(queue.remove()).let { null } })
                }
            }
            // WAL per entry: serial postings, nothing else of this test running; the median of ten batches.
            for ((lines, count) in listOf(2 to 20, 500 to 2)) {
                val batches =
                    (1..WAL_BATCHES)
                        .map {
                            val before = walBytes()
                            repeat(count) { post(lines, dimensions) }
                            (walBytes() - before) / count
                        }.sorted()
                report.append("-- WAL per $lines-line entry: median ${batches[batches.size / 2]} bytes of $WAL_BATCHES batches of $count\n")
            }
        }

        // TC-DIM-001-09: a page of the cost centres, the busy one (six lines in ten), the others, and unused ones.
        val page = costCenters + unused
        val counts = tenantTransaction.execute(tenant) { usage.lineCounts(DimensionKind.COST_CENTER, page) }
        assertEquals(1001, counts[costCenters.first()], "the busy value is counted to the bound")
        assertEquals(0, counts[unused.first()] ?: 0)
        val times =
            (0..LIST_RUNS)
                .map {
                    tenantTransaction.execute(tenant) {
                        jdbc.sql("SET LOCAL max_parallel_workers_per_gather = 0").update()
                        val begin = System.nanoTime()
                        usage.lineCounts(DimensionKind.COST_CENTER, page)
                        (System.nanoTime() - begin) / NANOS_PER_MS
                    }
                }.drop(1)
                .sorted()
        val plan =
            tenantTransaction.execute(tenant) {
                jdbc
                    .sql(
                        "EXPLAIN (ANALYZE, BUFFERS) SELECT count(*) FROM (SELECT 1 FROM journal_entry_line l WHERE l.tenant_id = :tenant " +
                            "AND l.cost_center_id = :id LIMIT 1001) s",
                    ).param("tenant", tenant)
                    .param("id", unused.first())
                    .query(String::class.java)
                    .list()
                    .joinToString("\n") { "--   $it" }
            }
        // The busy value under the count's own setting (LedgerDimensionUsage: no sequential scan): read through its index, so a
        // value on most lines that sits late in the heap is not found by scanning every line before it.
        val busyPlan =
            tenantTransaction.execute(tenant) {
                jdbc.sql("SET LOCAL enable_seqscan = off").update()
                jdbc
                    .sql(
                        "EXPLAIN SELECT count(*) FROM (SELECT 1 FROM journal_entry_line l WHERE l.tenant_id = :tenant " +
                            "AND l.cost_center_id = :id LIMIT 1001) s",
                    ).param("tenant", tenant)
                    .param("id", costCenters.first())
                    .query(String::class.java)
                    .list()
                    .joinToString("\n")
            }
        assertTrue(busyPlan.contains("journal_entry_line_cost_center_idx"), busyPlan)
        report.append(
            "\n-- TC-DIM-001-09 bounded count of lines for a page of ${page.size} cost centres (one on 60% of lines, $UNUSED unused): " +
                "p95 ${"%.2f".format(p95(times))} ms, median ${"%.2f".format(times[times.size / 2])} ms of $LIST_RUNS runs\n" +
                "-- An unused value:\n$plan\n",
        )
        assertTrue(p95(times) < COUNT_BUDGET_MS, "the bounded count stays within 20% of the list budget (db/CLAUDE.md, rule 3)")

        File(if (withIndex) "build/posting-cost-with-index.txt" else "build/posting-cost.txt").writeText(report.toString())
        println(report)
    }

    private companion object {
        const val VOLUME_YEAR = 2026
        const val POSTING_YEAR = 2027
        const val PER_YEAR = 120_000
        const val COMMON = 50
        const val COST_CENTERS = 6
        const val UNUSED = 19
        const val AMOUNT = 1_000L
        const val WARM_UP = 20
        const val WAL_BATCHES = 10
        const val LIST_RUNS = 40
        const val P95 = 0.95
        const val NANOS_PER_MS = 1_000_000.0

        /** 20% of the 60 ms list budget (db/CLAUDE.md, "Counters", rule 3). */
        const val COUNT_BUDGET_MS = 12.0
    }
}
