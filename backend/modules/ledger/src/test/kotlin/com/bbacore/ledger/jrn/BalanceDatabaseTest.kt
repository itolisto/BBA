package com.bbacore.ledger.jrn

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The stored balances per account and period (db/COUNTERS.md, C-001) and the count of lines kept beside them (C-002): kept by the
 * database as lines are written, equal to the lines at all times, writable by nobody else, and never a cause of deadlock between
 * postings that share accounts.
 */
class BalanceDatabaseTest : JournalApiTest() {
    @Autowired private lateinit var jdbc: JdbcClient

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var balanceCheck: BalanceCheck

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

        assertTrue(w.tenant !in balanceCheck.run())
        // The owner can still damage it by hand; the check reports it, it does not repair it.
        w.owner("UPDATE account_period_balance SET debit = debit + 1 WHERE account_id = '${w.suppliers}'")
        assertEquals(1, drift(w.tenant))
        assertEquals(1, balanceCheck.run()[w.tenant])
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

    private companion object {
        const val ROUNDS = 40
    }
}
