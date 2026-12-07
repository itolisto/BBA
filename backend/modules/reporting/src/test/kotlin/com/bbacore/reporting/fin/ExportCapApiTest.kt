package com.bbacore.reporting.fin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath

/**
 * The size limits of the books with both lowered to four lines: a book's CSV (UC-FIN-002 E2, UC-FIN-003 E2) and the lines one page
 * of the journal book holds. Its own application context.
 */
@TestPropertySource(properties = ["bba.reports.csv-max-lines=4", "bba.reports.page-max-lines=4"])
class ExportCapApiTest : ReportApiTest() {
    private val march = arrayOf("from" to "2026-03-01", "to" to "2026-03-31")
    private val csv = mapOf("Accept" to "text/csv")

    @Test
    fun `TC-FIN-002-06 CSV too large`() {
        val w = World()
        w.post("2026-03-05", CASH, SALES, 1_000)
        w.post("2026-03-06", CASH, SALES, 1_000)

        // Four lines are allowed, the fifth and sixth are not.
        assertEquals(
            5,
            w
                .csv("journal-book", *march)
                .trim()
                .split("\r\n")
                .size,
        )
        w.post("2026-03-07", CASH, SALES, 1_000)
        w.client
            .getWith("/api/v1/reports/journal-book", csv, *march)
            .expectError(422, "FIN_EXPORT_TOO_LARGE")
            .andExpect(jsonPath("$.params.max").value(4))

        // Nothing was written for the refused download, and the screen still reads the range.
        assertEquals(1, w.exports().size)
        // (Two entries a page here: this context also lowers the lines a page holds.)
        val screen = w.json("journal-book", *march)
        assertEquals(2, read<List<Any>>(screen, "$.items").size)
        assertTrue(read<Boolean>(screen, "$.page.hasNext"))
    }

    @Test
    fun `TC-FIN-002-03 a page ends before the entry that would pass its lines`() {
        val w = World()
        val posted = (1..5).map { w.post("2026-03-0$it", CASH, SALES, 1_000).toString() }

        // Two lines an entry and four lines a page: pages of two entries though fifty were asked for.
        val seen = mutableListOf<String>()
        var cursor: String? = null
        do {
            val query = march.toMutableList()
            cursor?.let { query.add("cursor" to it) }
            val body = w.json("journal-book", *query.toTypedArray())
            val ids = read<List<String>>(body, "$.items[*].id")
            assertTrue(ids.size in 1..2, ids.toString())
            seen += ids
            cursor = if (read<Boolean>(body, "$.page.hasNext")) read<String>(body, "$.page.nextCursor") else null
        } while (cursor != null)

        assertEquals(posted, seen)
    }

    @Test
    fun `TC-FIN-003-07 the general ledger's CSV has the same limit`() {
        val w = World()
        repeat(5) { w.post("2026-03-1$it", CASH, SALES, 1_000) }
        val account = "accountId" to w.id(CASH).toString()

        w.client.getWith("/api/v1/reports/general-ledger", csv, account, *march).expectError(422, "FIN_EXPORT_TOO_LARGE")

        assertTrue(w.exports().isEmpty())
        // Another account of the same range, under the limit, downloads.
        w.csv("general-ledger", "accountId" to w.id(SUPPLIERS).toString(), *march)
    }

    @Test
    fun `TC-FIN-010-08 the general ledger book's CSV has the same limit`() {
        val w = World()
        repeat(3) { w.post("2026-03-1$it", CASH, SALES, 1_000) }

        // Six lines on two accounts: over the four allowed.
        w.client
            .getWith("/api/v1/reports/general-ledger-book", csv, *march)
            .expectError(422, "FIN_EXPORT_TOO_LARGE")
            .andExpect(jsonPath("$.params.max").value(4))

        assertTrue(w.exports().isEmpty())
        // A range of codes under the limit downloads.
        w.csv("general-ledger-book", *march, "accountTo" to "1")
        assertEquals(1, w.exports().size)
    }
}
