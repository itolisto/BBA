package com.bbacore.ledger.jrn

import com.bbacore.ledger.LedgerFixtures
import com.bbacore.ledger.per.PeriodOpening
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** BR-PER-006 (slice 13a): UC-JRN-001 E22 and A-open, and the nightly opening (UseCase-PER.md, "The nightly opening"). */
class PeriodOpeningApiTest : JournalApiTest() {
    @Autowired private lateinit var opening: PeriodOpening

    private fun World.december() = periods.getValue(12).also { LedgerFixtures.setStatus(tenant, it, "FUTURE") }

    private fun World.period(month: Int) =
        rows("SELECT status, version, updated_by FROM accounting_period WHERE year = 2026 AND month = ?", month).single()

    @Test
    fun `TC-JRN-001-48 a month not reached is refused`() {
        val w = World()
        w.december()

        w
            .post(w.body(date = "2026-12-10"))
            .expectError(409, "JRN_PERIOD_FUTURE")
            .andExpect(jsonPath("$.params.year").value(2026))
            .andExpect(jsonPath("$.params.month").value(12))
        assertEquals(emptyList<Map<String, Any?>>(), w.counters(), "no number taken")
        assertEquals("FUTURE", w.period(12)["status"])
    }

    @Test
    fun `TC-JRN-001-49 the month opens at its first posting`() {
        // The clock first: the session starts at it.
        clock.setTo(Instant.parse("2026-12-02T18:00:00Z"))
        val w = World()
        w.december()
        val before = w.period(12)["version"] as Long

        w.post(w.body(date = "2026-12-02")).andExpect(jsonPath("$.number").value("DI-2026-000001"))

        val after = w.period(12)
        assertEquals("OPEN", after["status"])
        assertEquals(before + 1, after["version"])
        assertNull(after["updated_by"])
        val event = auditEvents(w.tenant, "period.open").single()
        assertEquals(w.periods.getValue(12), event.entityId)
        assertNull(event.actorId)
        assertEquals("CRITICAL", event.severity)
    }

    @Test
    fun `TC-JRN-001-50 two first postings at once`() {
        val w = World()
        w.december()
        clock.setTo(Instant.parse("2026-12-02T18:00:00Z"))
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val statuses =
            try {
                val results =
                    (1..2).map {
                        val client = w.other("journal.post", "journal.read")
                        pool.submit<Int> {
                            start.await()
                            w
                                .post(w.body(date = "2026-12-02"), client = client)
                                .andReturn()
                                .response.status
                        }
                    }
                start.countDown()
                results.map { it.get(30, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }

        assertEquals(listOf(201, 201), statuses)
        assertEquals(1, auditEvents(w.tenant, "period.open").size)
        assertEquals("OPEN", w.period(12)["status"])
    }

    @Test
    fun `the nightly opening opens the started months once`() {
        val w = World("journal.read")
        w.december()

        // The pass of this company only: since slice 13b it also closes months by force, so a pass over every company would close
        // the other tests' (the pass over all of them, with its lock, is TC-PER-003-24's, on a directory of one company).
        assertEquals(0, opening.runFor(w.tenant).opened)
        assertEquals("FUTURE", w.period(12)["status"], "not before its first day")

        clock.setTo(Instant.parse("2026-12-01T06:30:00Z"))
        assertEquals(1, opening.runFor(w.tenant).opened)
        assertEquals("OPEN", w.period(12)["status"])
        assertEquals(0, opening.runFor(w.tenant).opened, "a second run finds nothing")
        assertEquals(1, auditEvents(w.tenant, "period.open").size)
    }
}
