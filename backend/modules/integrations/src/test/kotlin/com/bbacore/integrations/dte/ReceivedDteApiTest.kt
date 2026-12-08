package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** UC-INT-008 (slice T-SUP): the received DTEs of one NIT across batches, each analysed as UC-INT-003 does (BR-INT-004). */
class ReceivedDteApiTest : DteTestBase() {
    private fun DteCompany.received(
        nit: String,
        by: TestClient = accountant,
        vararg query: Pair<String, String>,
    ): ResultActions = by.get(RECEIVED, "nit" to nit, *query)

    private fun ResultActions.items(): List<Map<String, Any?>> = andExpect(status().isOk).read("$.items")

    @Test
    fun `TC-INT-008-01 the rows of one NIT across batches`() {
        val c = company()
        val a = c.supplier()
        val nit = c.nitOf(a)
        val other = c.nitOf(c.supplier())
        val today = c.today()
        val recorded = c.row(nit, series = "R1", number = "1", date = today.minusDays(5))
        val discarded = c.row(nit, series = "D1", number = "1", date = today.minusDays(3))
        val first = c.imported(c.file(listOf(recorded, discarded, c.row(other, date = today.minusDays(2))), name = "primero.csv"))
        c.link(c.rowId(first, 1), c.invoice(a, "R1", "1", date = today.minusDays(5)))
        c.discard(first, c.rowId(first, 2)).andExpect(status().isOk)
        val second =
            c.imported(
                c.file(listOf(discarded, c.row(nit, series = "L1", number = "1", date = today.minusDays(1))), name = "segundo.csv"),
            )

        val items = c.received("0${nit.dropLast(1)}-${nit.last()}").items()

        val again = c.rowId(second, 1).toString()
        val old = c.rowId(first, 2).toString()
        val expected =
            listOf(c.rowId(second, 2).toString()) + listOf(again, old).sortedDescending() + c.rowId(first, 1).toString()
        assertEquals(expected, items.map { it["id"] }, "newest first, the two of one day by id")
        assertEquals(listOf("LISTA"), items.take(1).map { it["status"] })
        val byId = items.associateBy { it["id"] }
        assertEquals("DESCARTADA", byId.getValue(old)["status"])
        assertEquals("LISTA", byId.getValue(again)["status"])
        byId.getValue(c.rowId(first, 1).toString()).let {
            assertEquals("REGISTRADA", it["status"])
            assertEquals("CMP", ((it["invoice"] as Map<*, *>)["number"] as String).take(3))
            assertEquals("primero.csv", (it["batch"] as Map<*, *>)["fileName"])
            assertEquals(first, (it["batch"] as Map<*, *>)["id"])
        }
        assertEquals("segundo.csv", (byId.getValue(again)["batch"] as Map<*, *>)["fileName"])
        assertEquals(setOf(nit), items.map { (it["issuer"] as Map<*, *>)["nit"] }.toSet())
    }

    @Test
    fun `TC-INT-008-02 the analysis is UC-INT-003's`() {
        val c = company()
        val s = c.supplier()
        val nit = c.nitOf(s)
        val batch = c.imported(c.file(listOf(c.row(nit))))
        val listed = { status: String? ->
            c.received(nit, c.accountant, *(status?.let { arrayOf("status" to it) } ?: emptyArray())).items()
        }
        assertEquals(listOf("LISTA"), listed(null).map { it["status"] })
        c.block(s)
        val after = listed(null).single()
        assertEquals("BLOQUEADA", after["status"])
        val inBatch = c.rows(batch).getValue(1)
        assertEquals(inBatch["status"], after["status"])
        assertEquals(inBatch["issues"], after["issues"])
        assertEquals(emptyList<Any>(), listed("LISTA"))
        assertEquals(1, listed("BLOQUEADA").size)
        c.received(nit, c.accountant, "status" to "OTRO").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-INT-008-03 the range`() {
        val c = company()
        val nit = c.nitOf(c.supplier())
        val old = LocalDate.of(2026, 1, 15)
        val recent = c.today().minusDays(30)
        c.imported(c.file(listOf(c.row(nit, date = old), c.row(nit, date = recent))))
        // Moved forward so the oldest row is over a year before today and the recent one within it.
        clock.advance(Duration.ofDays(maxOf(0L, 400L - ChronoUnit.DAYS.between(old, c.today()))))
        val reader = signedInAs(c, READ, *ASSUMED) // signed in after the move: the earlier sessions have expired
        assertEquals(listOf(recent.toString()), c.received(nit, reader).items().map { it["issueDate"] })
        val today = c.today()
        c
            .received(nit, reader, "from" to today.minusYears(2).toString(), "to" to today.toString())
            .expectError(400, "QUERY_PARAM_INVALID")
        c
            .received(nit, reader, "from" to today.toString(), "to" to today.minusDays(1).toString())
            .expectError(400, "QUERY_PARAM_INVALID")
        // 366 days, both ends included, is the widest range.
        assertEquals(
            listOf(recent.toString(), old.toString()),
            c.received(nit, reader, "from" to old.toString(), "to" to old.plusDays(365).toString()).items().map { it["issueDate"] },
        )
        c
            .received(nit, reader, "from" to old.toString(), "to" to old.plusDays(366).toString())
            .expectError(400, "QUERY_PARAM_INVALID")
        assertEquals(1, c.received(nit, reader, "from" to recent.toString(), "to" to recent.toString()).items().size)
        c.received(nit, reader, "from" to "2026-13-01").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-INT-008-04 parameters, permission, isolation, visibility`() {
        val c = company()
        val s = c.supplier()
        val nit = c.nitOf(s)
        val date = c.today().minusDays(2)
        val batch = c.imported(c.file(listOf(c.row(nit, series = "V1", number = "1", date = date))))
        c.link(c.rowId(batch, 1), c.invoice(s, "V1", "1", date = date))
        val b = company()
        b.imported(b.file(listOf(b.row(nit), b.row(nit))))

        c.accountant.get(RECEIVED).expectError(400, "QUERY_PARAM_INVALID")
        c.received("12A4", c.accountant).expectError(400, "QUERY_PARAM_INVALID")
        c.received(nit, c.accountant, "sort" to "issuer").expectError(400, "SORT_FIELD_INVALID")
        c.received(nit, c.accountant, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        c.received(nit, c.treasurer).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(1, c.received(nit).items().size)
        assertEquals(2, b.received(nit).items().size, "only the company's own rows")
        val reader = signedInAs(c, READ, "supplier.read")
        c.received(nit, reader).items().single().let {
            assertEquals("REGISTRADA", it["status"])
            assertNull(it["invoice"])
            assertNull(it["alert"])
        }
    }

    private fun signedInAs(
        c: DteCompany,
        vararg codes: String,
    ): TestClient = signedIn(c.tenant, *codes)

    private companion object {
        const val RECEIVED = "/api/v1/received-dtes"
    }
}
