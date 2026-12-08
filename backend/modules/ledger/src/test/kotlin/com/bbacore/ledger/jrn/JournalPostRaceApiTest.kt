package com.bbacore.ledger.jrn

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.util.AopTestUtils
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Postings that fail or wait in the middle: what the transaction, the counter and the period lock promise (UC-JRN-001 A3, E5). */
class JournalPostRaceApiTest : JournalApiTest() {
    @MockitoSpyBean
    @Autowired
    private lateinit var audit: AuditWriter

    @Test
    fun `TC-JRN-001-07 a failed posting leaves no gap`() {
        val w = World()
        // The audit insert fails once, after the number was taken and the entry written.
        Mockito
            .doThrow(
                IllegalStateException("audit store is down"),
            ).doCallRealMethod()
            .`when`(spy())
            .write(ArgumentMatchers.any(AuditEvent::class.java) ?: placeholder)

        w.post().expectError(500, "INTERNAL_ERROR")
        assertEquals(0, w.entries().size)
        assertEquals(0, w.rows("SELECT 1 FROM journal_entry_line").size)
        assertEquals(0, w.counters().size, "the counter rolled back with the rest")

        w.post().andExpect(status().isCreated).andExpect(jsonPath("$.number").value("DI-2026-000001"))
    }

    @Test
    fun `TC-JRN-001-22 the period closed between validation and posting`() {
        val w = World()
        val march = w.periods.getValue(3)
        val pool = Executors.newSingleThreadExecutor()
        PostgresTestContainer.ownerConnection().use { closing ->
            closing.autoCommit = false
            closing.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, w.tenant.toString())
                it.execute()
            }
            // A close in progress: the period is closed but not committed yet, and its row is locked.
            closing
                .prepareStatement(
                    "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = ?, version = version + 1 WHERE id = ?",
                ).use {
                    it.setObject(1, UUID.randomUUID())
                    it.setObject(2, march)
                    it.executeUpdate()
                }
            try {
                // Valid body, open period as far as anyone can see: the posting passes its checks and waits for the lock.
                val posting =
                    pool.submit<Pair<Int, String>> {
                        w
                            .post()
                            .andReturn()
                            .response
                            .let { it.status to it.contentAsString }
                    }
                Thread.sleep(HOLD_MILLIS)
                assertTrue(!posting.isDone, "the posting waits behind the close")
                closing.commit()
                val (code, body) = posting.get(30, TimeUnit.SECONDS)
                assertEquals(409, code)
                assertTrue(body.contains("JRN_PERIOD_CLOSED"), body)
            } finally {
                pool.shutdownNow()
            }
        }

        assertEquals(0, w.entries().size)
        assertEquals(0, w.counters().size, "no number was taken")
    }

    @Test
    fun `an account deactivated while a posting waits is refused`() {
        val w = World()
        val pool = Executors.newSingleThreadExecutor()
        PostgresTestContainer.ownerConnection().use { deactivating ->
            deactivating.autoCommit = false
            deactivating.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, w.tenant.toString())
                it.execute()
            }
            // A deactivation in progress: the account row is locked and not committed.
            deactivating.createStatement().executeUpdate("UPDATE account SET status = 'INACTIVE' WHERE code = '111010101'")
            try {
                val posting =
                    pool.submit<Pair<Int, String>> {
                        w
                            .post()
                            .andReturn()
                            .response
                            .let { it.status to it.contentAsString }
                    }
                Thread.sleep(HOLD_MILLIS)
                assertTrue(!posting.isDone, "the posting waits for the account")
                deactivating.commit()
                val (code, body) = posting.get(30, TimeUnit.SECONDS)
                assertEquals(422, code)
                assertTrue(body.contains("JRN_ACCOUNT_INACTIVE"), body)
            } finally {
                pool.shutdownNow()
            }
        }
        assertEquals(0, w.entries().size)
    }

    @Test
    fun `an entry of 500 lines posts and voids well inside the lock timeout`() {
        val w = World()
        val postingAccounts =
            w.accounts
                .filterKeys { it.length == 9 }
                .values
                .toList()
        val lines =
            (1..MAX_LINES).map { n ->
                if (n % 2 == 1) line(postingAccounts[n % postingAccounts.size], 100, 0, "Linea $n") else line(w.cash, 0, 100, "Linea $n")
            }
        val body = entry("2026-03-10", "Cinco cientas líneas", *lines.toTypedArray())

        val postStart = System.nanoTime()
        val id =
            UUID.fromString(
                w
                    .post(body)
                    .andExpect(status().isCreated)
                    .andExpect(jsonPath("$.lineCount").value(MAX_LINES))
                    .read("$.id"),
            )
        val postMillis = (System.nanoTime() - postStart) / NANOS_PER_MILLI
        val voidStart = System.nanoTime()
        w.void(id).andExpect(status().isOk)
        val voidMillis = (System.nanoTime() - voidStart) / NANOS_PER_MILLI

        println("500-line entry: post $postMillis ms, void $voidMillis ms")
        java.io.File("build").mkdirs()
        java.io.File("build/five-hundred-lines.txt").writeText("post $postMillis ms, void $voidMillis ms\n")
        // The counter row is held for the whole of it; the database's lock timeout is 5 seconds.
        assertTrue(postMillis < BUDGET_MILLIS && voidMillis < BUDGET_MILLIS, "post $postMillis ms, void $voidMillis ms")
        assertEquals(2, w.entries().size)
    }

    @Test
    fun `TC-PER-004-04 posting still refused while the request waits, TC-PER-005-04 posting after the approval`() {
        val w = World()
        val march = w.periods.getValue(3)
        com.bbacore.ledger.LedgerFixtures
            .closePeriod(w.tenant, march)
        w.post().expectError(409, "JRN_PERIOD_CLOSED")

        val request =
            w
                .other("period.reopen")
                .post("/api/v1/periods/$march/reopen-requests", """{"reason":"Ajuste"}""", key())
                .andExpect(status().isCreated)
                .read<String>("$.id")
        w.post().expectError(409, "JRN_PERIOD_CLOSED")
        w
            .other("period.reopen")
            .post("/api/v1/period-reopen-requests/$request/approve", null, mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)

        w.post().andExpect(status().isCreated)
    }

    @Test
    fun `TC-JRN-001-31 a lock held too long answers 503 and a retry works`() {
        val w = World()
        w.posted()
        PostgresTestContainer.ownerConnection().use { holding ->
            holding.autoCommit = false
            holding.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, w.tenant.toString())
                it.execute()
            }
            // Another posting holds the counter row of DI-2026 (taken and not yet committed).
            holding.createStatement().execute("UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'DI' AND year = 2026")

            w.post().expectError(503, "SERVICE_UNAVAILABLE")
            holding.rollback()
        }

        assertEquals(1, w.entries().size)
        w.post().andExpect(status().isCreated).andExpect(jsonPath("$.number").value("DI-2026-000002"))
    }

    // The bean is a transactional proxy around the spy; stubbing through the proxy would run its MANDATORY check, so stub the spy itself.
    private fun spy(): AuditWriter = AopTestUtils.getUltimateTargetObject(audit)

    // Kotlin does not accept the null a Mockito matcher returns; the matcher is registered by the call, the value is not used.
    private val placeholder = AuditEvent(AuditActor.System, "placeholder", "placeholder", null)

    private companion object {
        const val HOLD_MILLIS = 1000L
        const val MAX_LINES = 500
        const val NANOS_PER_MILLI = 1_000_000L
        const val BUDGET_MILLIS = 2500L
    }
}
