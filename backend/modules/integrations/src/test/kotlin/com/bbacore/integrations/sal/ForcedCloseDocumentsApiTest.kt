package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.ledger.api.PeriodJob
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

/**
 * UC-PER-003 A3 (slice 13b): what a forced close leaves waiting is finished afterwards in the current month. A sale whose cancellation
 * the certifier has not confirmed (`ANULACION_PENDIENTE`, BR-PER-005) is reversed on the day the certifier confirms it (ADR-0023
 * amendment 2, Proposed; BR-JRN-019; UC-SAL-004 E7), and a cash close waiting for its review posts on the day it is confirmed
 * (BR-JRN-018; UC-POS-007). A sale still waiting for its certification and rejected afterwards is voided by the system on that
 * day too (ADR-0018, BR-JRN-019). All are recorded on 2026-10-20; the pass of 2026-12-01 closes October by force with them pending.
 */
class ForcedCloseDocumentsApiTest : SaleTestBase() {
    @Autowired private lateinit var periods: PeriodJob

    @Test
    fun `TC-PER-003-26 a cancellation, a certification and a cash review pending at a forced close finish in the current month`() {
        clock.setTo(Instant.parse("2026-10-20T18:00:00Z"))
        val c = company()
        val t = till(c)
        c.role("CASH_DIFFERENCE", com.bbacore.integrations.pos.PosDesk.DIFFERENCE)
        val sale = c.issued(c.body())
        mode(SimulatedMode.UNREACHABLE)
        c.void(sale).andExpect(status().isOk).also { assertEquals("ANULACION_PENDIENTE", it.read<String>("$.felStatus")) }
        val rejected = c.issued(c.body()) // still unreachable: pending certification
        mode(SimulatedMode.SUCCEED)
        val session = t.opened()
        t.sold(40_000)
        t.close(session, counted = 25_000, notes = "Faltante grande").andExpect(status().isOk).also {
            assertEquals("EN_REVISION", it.read("$.status"))
        }

        // 1 December: October is two back and closes by force, with what was pending.
        clock.setTo(Instant.parse("2026-12-01T15:00:00Z"))
        val december1 = LocalDate.of(2026, 12, 1)
        assertTrue(YearMonth.of(2026, 10) in periods.runFor(c.tenant).closed)
        val october =
            c
                .query(
                    "SELECT status, forced, closed_with_pending, pending_snapshot::text AS snapshot FROM accounting_period " +
                        "WHERE year = 2026 AND month = 10",
                ).single()
        assertEquals(listOf("CLOSED", true, true), listOf(october["status"], october["forced"], october["closed_with_pending"]))
        val snapshot = october["snapshot"] as String
        listOf("SAL_SALES_FEL_WAITING", "POS_CLOSES_IN_REVIEW").forEach { assertTrue(snapshot.contains(it), "$it in $snapshot") }

        // The certifier confirms the cancellation and rejects the pending sale: the entries of each keep October's date and are
        // reversed on December 1 (the rejected one voided by the system, ADR-0018).
        mode(SimulatedMode.REJECT)
        runWorkerFor(c)
        mode(SimulatedMode.SUCCEED)
        assertEquals(
            listOf("ANULADO", "RECHAZADO"),
            listOf(sale, rejected).map { c.query("SELECT fel_status FROM sale WHERE id = ?::uuid", it).single()["fel_status"] },
        )
        val entries = c.entries(sale) + c.entries(rejected)
        assertEquals(4, entries.size)
        entries.forEach { entry ->
            assertEquals("VOIDED", entry["status"])
            assertEquals(LocalDate.of(2026, 10, 20), (entry["entry_date"] as java.sql.Date).toLocalDate())
            val reversal = c.query("SELECT entry_date FROM journal_entry WHERE id = ?", entry["reversed_by"]).single()
            assertEquals(december1, (reversal["entry_date"] as java.sql.Date).toLocalDate())
        }

        // The review, by a treasurer signed in now: the close posts on December 1 and keeps its count's date as its document's.
        val reviewer = signedIn(c.tenant, "cash.read", "cash.operate", "bank.read", "sale.read")
        val version = c.query("SELECT version FROM cash_session WHERE id = ?::uuid", session).single()["version"].long()
        reviewer
            .post(
                "$CASH_SESSIONS/$session/review",
                """{"decision":"CONFIRM","reason":"Recontado","bearer":"COMPANY"}""",
                ifMatch(version) + key(),
            ).andExpect(status().isOk)
            .also { assertEquals("CERRADA", it.read("$.status")) }
        val close =
            c
                .query(
                    "SELECT entry_date, document_date, status FROM journal_entry WHERE document_id = ?::uuid AND document_type = 'CASH_SESSION'",
                    session,
                ).single()
        assertEquals(
            listOf(december1.toString(), "2026-10-20", "POSTED"),
            listOf(close["entry_date"].toString(), close["document_date"].toString(), close["status"]),
        )
    }
}
