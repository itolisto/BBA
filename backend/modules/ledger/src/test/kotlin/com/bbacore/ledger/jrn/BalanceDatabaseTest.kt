package com.bbacore.ledger.jrn

import com.bbacore.auth.api.TenantDirectory
import com.bbacore.platform.api.tenant.TenantSteps
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

/**
 * The stored balances per account and period (db/COUNTERS.md, C-001) and the count of lines kept beside them (C-002): kept by the
 * database as lines are written, equal to the lines at all times, writable by nobody else, and never a cause of deadlock between
 * postings that share accounts.
 */
class BalanceDatabaseTest : JournalApiTest() {
    @Autowired private lateinit var jdbc: JdbcClient

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var balanceCheck: BalanceCheck

    @Autowired private lateinit var tenants: TenantDirectory

    @Autowired private lateinit var dataSource: DataSource

    private fun World.balance(account: UUID): Pair<Long, Long> =
        rows("SELECT coalesce(sum(debit), 0) AS d, coalesce(sum(credit), 0) AS c FROM account_period_balance WHERE account_id = ?", account)
            .single()
            .let { (it["d"] as Number).toLong() to (it["c"] as Number).toLong() }

    private fun World.lines(account: UUID): Long =
        (rows("SELECT coalesce(sum(line_count), 0) AS n FROM account_period_balance WHERE account_id = ?", account).single()["n"] as Number)
            .toLong()

    private fun drift(tenant: UUID): Int =
        tenantTransaction.execute(
            tenant,
        ) { jdbc.sql("SELECT count(*) FROM account_period_balance_drift()").query(Int::class.java).single() }

    @Test
    fun `a posting adds to the balances of its accounts and period, a void adds the reversal`() {
        val w = World()
        val first = w.posted("2026-03-10", total = 12500)
        w.posted("2026-03-20", total = 500)
        w.posted("2026-04-02", total = 100)

        assertEquals(13100L to 0L, w.balance(w.suppliers))
        assertEquals(0L to 13100L, w.balance(w.cash))
        assertEquals(3L, w.lines(w.cash))
        // One row per account and period.
        val march =
            w.rows(
                "SELECT debit, credit FROM account_period_balance WHERE account_id = ? AND period_id = ?",
                w.suppliers,
                w.periods.getValue(3),
            )
        assertEquals(listOf(13000L), march.map { (it["debit"] as Number).toLong() })
        assertEquals(0, drift(w.tenant))

        w.void(first).andExpect(status().isOk)

        // The original stays and its reversal is added: both sides grow (BR-FIN-001), the net is what remains.
        assertEquals(13100L to 12500L, w.balance(w.suppliers))
        assertEquals(12500L to 13100L, w.balance(w.cash))
        assertEquals(4L, w.lines(w.cash), "the reversal's line counts too")
        assertEquals(0, drift(w.tenant))
    }

    @Test
    fun `a line used twice in one entry counts once per line, and tenants keep apart`() {
        val a = World()
        val b = World()
        a
            .post(
                entry("2026-03-10", null, line(a.suppliers, 100, 0), line(a.suppliers, 50, 0), line(a.cash, 0, 150)),
            ).andExpect(status().isCreated)
        b.posted(total = 7)

        assertEquals(150L to 0L, a.balance(a.suppliers))
        assertEquals(7L to 0L, b.balance(b.suppliers))
        assertEquals(2L, a.lines(a.suppliers))
        assertEquals(1L, b.lines(b.suppliers))
        assertEquals(0, drift(a.tenant))
        assertEquals(0, drift(b.tenant))
    }

    @Test
    fun `nobody writes a balance directly, and the drift check sees a row that no longer matches its lines`() {
        val w = World()
        w.posted(total = 300)

        for (sql in listOf(
            "UPDATE account_period_balance SET debit = debit + 1",
            "UPDATE account_period_balance SET line_count = line_count + 1",
            "DELETE FROM account_period_balance",
            "INSERT INTO account_period_balance (tenant_id, period_id, account_id, debit) VALUES ('${w.tenant}', '${w.periods.getValue(
                5,
            )}', '${w.cash}', 9)",
        )) {
            val refused = runCatching { tenantTransaction.execute(w.tenant) { jdbc.sql(sql).update() } }.exceptionOrNull()
            assertTrue(generateSequence<Throwable>(refused) { it.cause }.any { it.message?.contains("permission denied") == true }, sql)
        }
        assertEquals(0, drift(w.tenant))

        assertEquals(BalanceCheckStatus.OK, balanceCheck.runFor(w.tenant).status)
        // The owner can still damage it by hand; the check reports it, it does not repair it.
        w.owner("UPDATE account_period_balance SET debit = debit + 1 WHERE account_id = '${w.suppliers}'")
        assertEquals(1, drift(w.tenant))
        assertEquals(1, balanceCheck.runFor(w.tenant).differences)
        assertEquals(1, drift(w.tenant), "still there after the check")
        // A count of lines that no longer matches is reported the same way.
        w.owner("UPDATE account_period_balance SET debit = debit - 1, line_count = line_count + 1 WHERE account_id = '${w.suppliers}'")
        assertEquals(1, drift(w.tenant))
        w.owner("UPDATE account_period_balance SET line_count = line_count - 1 WHERE account_id = '${w.suppliers}'")
        assertEquals(0, drift(w.tenant))
        val truncate = runCatching { w.owner("TRUNCATE account_period_balance") }.exceptionOrNull()
        assertTrue(truncate?.message?.contains("never truncated") == true, truncate?.message)
    }

    @Test
    fun `postings that use the same accounts in opposite order do not deadlock`() {
        val w = World()
        val forward = entry("2026-03-10", null, line(w.suppliers, 10, 0), line(w.cash, 0, 10))
        val backward = entry("2026-03-10", null, line(w.cash, 10, 0), line(w.suppliers, 0, 10))
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(TWENTY)
        val statuses =
            try {
                val results =
                    (1..ROUNDS).map { n ->
                        val browser = client().also { it.signIn(w.person.email) }
                        pool.submit<Int> {
                            start.await()
                            w
                                .post(if (n % 2 == 0) forward else backward, client = browser)
                                .andReturn()
                                .response.status
                        }
                    }
                start.countDown()
                results.map { it.get(120, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }

        assertEquals(List(ROUNDS) { 201 }, statuses)
        // Each account is debited by half of the entries and credited by the other half.
        assertEquals((ROUNDS * 5L) to (ROUNDS * 5L), w.balance(w.cash))
        assertEquals(ROUNDS.toLong(), w.lines(w.cash))
        assertEquals(0, drift(w.tenant))
        assertTrue(TestTenants.query(w.tenant, "SELECT 1 FROM account_period_balance").size == 2)
    }

    /** The company's stored runs, oldest first, read as the owner with the tenant bound. */
    private fun storedRuns(tenant: UUID): List<Map<String, Any?>> =
        TestTenants.query(tenant, "SELECT id, ran_at, status, rows_checked, differences FROM balance_check_run ORDER BY ran_at, id")

    /** The message of the first refusal in [error]'s causes that contains [text], or null. */
    private fun refusal(
        error: Throwable?,
        text: String,
    ): String? = generateSequence(error) { it.cause }.mapNotNull { it.message }.firstOrNull { it.contains(text) }

    /**
     * The real tenant transaction, except that the first block it runs is preceded, inside that very transaction, by a statement
     * time-out lowered to 50 ms and a statement that sleeps a second: the check's transaction fails by a statement time-out, every
     * time, and the transactions after it run as usual.
     */
    private class TimingOut(
        private val real: TenantTransaction,
        private val jdbc: JdbcClient,
    ) : TenantTransaction {
        private var armed = true

        override fun <T> execute(
            tenantId: UUID,
            block: () -> T,
        ): T =
            real.execute(tenantId) {
                if (armed) {
                    armed = false
                    jdbc.sql("SET LOCAL statement_timeout = '50ms'").update()
                    jdbc.sql("SELECT pg_sleep(1)").query().listOfRows()
                }
                block()
            }

        override fun <T> executeAcross(block: (TenantSteps) -> T): T = real.executeAcross(block)
    }

    @Test
    fun `TC-REP-006-03 the weekly check stored, the ledger's half - a row per run, its three results, the clock's time, append-only`() {
        val w = World()
        w.posted("2026-03-10", total = 300)
        w.posted("2026-04-02", total = 100)
        val other = World()
        other.posted(total = 7)
        assertEquals(emptyList<Map<String, Any?>>(), storedRuns(w.tenant), "no run yet")
        val balanceRows = (w.rows("SELECT count(*) AS n FROM account_period_balance").single()["n"] as Number).toLong()
        assertEquals(4L, balanceRows, "two accounts in two periods")

        // 1. OK, at the clock's time, never the database's.
        val first = Instant.parse("2026-11-22T09:47:00Z")
        clock.setTo(first)
        val ok = balanceCheck.runFor(w.tenant)
        assertEquals(BalanceCheckStatus.OK, ok.status)
        assertEquals(balanceRows, ok.rowsChecked)
        assertEquals(0, ok.differences)

        // 2. DIFFERENCES: a stored balance forged as the owner role; reported, never repaired.
        w.owner(
            "UPDATE account_period_balance SET debit = debit + 1 WHERE account_id = '${w.suppliers}' AND period_id = '${w.periods.getValue(
                3,
            )}'",
        )
        clock.setTo(first.plusSeconds(7 * 86_400L))
        val differing = balanceCheck.runFor(w.tenant)
        assertEquals(BalanceCheckStatus.DIFFERENCES, differing.status)
        assertEquals(balanceRows, differing.rowsChecked)
        assertEquals(1, differing.differences)
        assertEquals(1, drift(w.tenant), "the check does not repair")
        w.owner(
            "UPDATE account_period_balance SET debit = debit - 1 WHERE account_id = '${w.suppliers}' AND period_id = '${w.periods.getValue(
                3,
            )}'",
        )

        // 3. FAILED: the check's transaction ends by a statement time-out; a second transaction stores the run, figures null.
        clock.setTo(first.plusSeconds(14 * 86_400L))
        val failed = BalanceCheck(jdbc, dataSource, tenants, TimingOut(tenantTransaction, jdbc), clock).runFor(w.tenant)
        assertEquals(BalanceCheckStatus.FAILED, failed.status)
        assertNull(failed.rowsChecked)
        assertNull(failed.differences)

        // 4. OK again: the history keeps every run, one new row each.
        clock.setTo(first.plusSeconds(21 * 86_400L))
        val again = balanceCheck.runFor(w.tenant)
        assertEquals(BalanceCheckStatus.OK, again.status)
        val runs = storedRuns(w.tenant)
        assertEquals(listOf("OK", "DIFFERENCES", "FAILED", "OK"), runs.map { it["status"] })
        assertEquals(listOf(ok.id, differing.id, failed.id), runs.take(3).map { it["id"] })
        val stored = runs.map { (it["ran_at"] as java.sql.Timestamp).toInstant() }
        assertEquals(listOf(ok, differing, failed, again).map { it.ranAt.truncatedTo(ChronoUnit.MICROS) }, stored)
        stored.forEachIndexed { week, at ->
            val set = first.plusSeconds(week * 7 * 86_400L)
            assertTrue(!at.isBefore(set) && at.isBefore(set.plusSeconds(5)), "ran_at is the application's clock: $at, set to $set")
        }
        assertEquals(listOf(balanceRows, balanceRows, null, balanceRows), runs.map { (it["rows_checked"] as Number?)?.toLong() })
        assertEquals(listOf(0, 1, null, 0), runs.map { (it["differences"] as Number?)?.toInt() })
        assertEquals(emptyList<Map<String, Any?>>(), storedRuns(other.tenant), "a run is its company's only")

        // The application role may not rewrite or remove a run (no grant).
        for (sql in listOf(
            "UPDATE balance_check_run SET status = 'OK', rows_checked = 0, differences = 0",
            "DELETE FROM balance_check_run",
            "TRUNCATE balance_check_run",
        )) {
            val refused = runCatching { tenantTransaction.execute(w.tenant) { jdbc.sql(sql).update() } }.exceptionOrNull()
            assertTrue(refusal(refused, "permission denied") != null, "$sql: ${refused?.message}")
        }
        // Nor may the owner role: the append-only triggers.
        assertTrue(
            TestTenants
                .ownerAttempt(w.tenant, "UPDATE balance_check_run SET differences = 0 WHERE status = 'DIFFERENCES'")
                ?.contains("never updated") == true,
        )
        assertTrue(TestTenants.ownerAttempt(w.tenant, "DELETE FROM balance_check_run")?.contains("never deleted") == true)
        assertTrue(TestTenants.ownerAttempt(w.tenant, "TRUNCATE balance_check_run")?.contains("never truncated") == true)
        assertEquals(4, storedRuns(w.tenant).size)

        // The status agrees with the figures, for the application role too.
        for ((status, rows, differences) in listOf(
            Triple("OK", 4L, 1),
            Triple("OK", 4L, null),
            Triple("OK", null, 0),
            Triple("DIFFERENCES", 4L, 0),
            Triple("DIFFERENCES", null, 1),
            Triple("FAILED", 4L, null),
            Triple("FAILED", null, 0),
            Triple("REPAIRED", 4L, 0),
        )) {
            val refused =
                runCatching {
                    tenantTransaction.execute(w.tenant) {
                        jdbc
                            .sql(
                                "INSERT INTO balance_check_run (tenant_id, ran_at, status, rows_checked, differences) " +
                                    "VALUES (:tenant, :at, :status, :rows, :differences)",
                            ).param("tenant", w.tenant)
                            .param("at", java.sql.Timestamp.from(first))
                            .param("status", status)
                            .param("rows", rows)
                            .param("differences", differences)
                            .update()
                    }
                }.exceptionOrNull()
            assertTrue(refusal(refused, "balance_check_run_") != null, "$status $rows $differences: ${refused?.message}")
        }
        // Tenancy: a run of another company is neither written nor seen (RLS, USING and WITH CHECK).
        val foreign =
            runCatching {
                tenantTransaction.execute(other.tenant) {
                    jdbc
                        .sql(
                            "INSERT INTO balance_check_run (tenant_id, ran_at, status, rows_checked, differences) " +
                                "VALUES (:t, :at, 'OK', 0, 0)",
                        ).param("t", w.tenant)
                        .param("at", java.sql.Timestamp.from(first))
                        .update()
                }
            }.exceptionOrNull()
        assertTrue(refusal(foreign, "row-level security") != null, foreign?.message)
        val seen =
            tenantTransaction.execute(other.tenant) {
                jdbc
                    .sql(
                        "SELECT count(*) FROM balance_check_run WHERE tenant_id = :t",
                    ).param("t", w.tenant)
                    .query(Long::class.java)
                    .single()
            }
        assertEquals(0L, seen)
        assertEquals(4, storedRuns(w.tenant).size)

        // The job walks the companies with a user: one with none gets no run (BalanceCheck.run over TenantDirectory).
        val empty = TestTenants.create()
        assertFalse(empty in tenants.tenantsWithUsers())
        assertTrue(w.tenant in tenants.tenantsWithUsers())
    }

    @Test
    fun `the weekly pass runs on one instance at a time, writing nothing while another holds its lock`() {
        val w = World()
        w.posted(total = 50)
        PostgresTestContainer.ownerConnection().use { other ->
            other.prepareStatement("SELECT pg_advisory_lock(?)").use {
                it.setLong(1, BalanceCheck.LOCK_KEY)
                it.execute()
            }
            val skipped = balanceCheck.run()
            assertFalse(skipped.ran)
            assertEquals(emptyList<BalanceCheckRun>(), skipped.runs)
            assertEquals(emptyList<Map<String, Any?>>(), storedRuns(w.tenant), "no row while another instance runs the pass")
            // Released by name, as Housekeeping's test does: the server frees a closed connection's lock a moment later.
            other.prepareStatement("SELECT pg_advisory_unlock(?)").use {
                it.setLong(1, BalanceCheck.LOCK_KEY)
                it.execute()
            }
        }
    }

    @Test
    fun `the weekly summary says every balance matches only when every company returned OK`() {
        val at = Instant.parse("2026-11-29T09:47:00Z")
        val (a, b, c) = List(3) { UUID.randomUUID() }

        fun run(
            tenant: UUID,
            status: BalanceCheckStatus,
            differences: Int?,
        ) = BalanceCheckRun(UUID.randomUUID(), tenant, at, status, differences?.let { 10L }, differences)
        val ok = BalanceCheckSummary(true, listOf(run(a, BalanceCheckStatus.OK, 0), run(b, BalanceCheckStatus.OK, 0)))
        assertTrue(ok.allMatch)
        assertEquals("Balance check: every stored balance matches its lines (2 companies OK)", ok.line())

        val failed = BalanceCheckSummary(true, listOf(run(a, BalanceCheckStatus.OK, 0), run(b, BalanceCheckStatus.FAILED, null)))
        assertFalse(failed.allMatch, "a FAILED run is not a match")
        assertEquals("Balance check: 1 OK, 0 with differences {}, 1 failed [$b], 0 not stored []", failed.line())

        val dropped = BalanceCheckSummary(true, listOf(run(a, BalanceCheckStatus.OK, 0)), dropped = listOf(c))
        assertFalse(dropped.allMatch, "a company whose run could not be stored is not a match")
        assertEquals("Balance check: 1 OK, 0 with differences {}, 0 failed [], 1 not stored [$c]", dropped.line())

        val mixed =
            BalanceCheckSummary(
                true,
                listOf(
                    run(a, BalanceCheckStatus.DIFFERENCES, 3),
                    run(b, BalanceCheckStatus.FAILED, null),
                    run(c, BalanceCheckStatus.OK, 0),
                ),
            )
        assertEquals("Balance check: 1 OK, 1 with differences {$a=3}, 1 failed [$b], 0 not stored []", mixed.line())
        assertFalse(BalanceCheckSummary(ran = false).allMatch, "a skipped pass matched nothing")
    }

    private companion object {
        const val ROUNDS = 40
    }
}
