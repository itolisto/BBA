package com.bbacore.reporting.fin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-FIN-002 (journal book) and UC-FIN-003 (general ledger of an account): read from the journal's lines, paged by cursor. */
class BooksApiTest : ReportApiTest() {
    private val march = arrayOf("from" to "2026-03-01", "to" to "2026-03-31")

    // ---- UC-FIN-002 -------------------------------------------------------------------------------------------------

    @Test
    fun `TC-FIN-002-02 order and lines`() {
        val w = World()
        w.post("2026-03-20", CASH, SALES, 3_000)
        w.post("2026-03-05", CASH, SALES, 1_000)
        val voided = w.post("2026-03-05", COST, CASH, 2_000)
        w.post("2026-03-12", SALARIES, SUPPLIERS, 4_000)
        w.void(voided)

        val body = w.json("journal-book", *march)

        // Date ascending, then the order the entries were posted. The voided entry and its reversal are both there (BR-FIN-001):
        // the reversal carries the original's date and follows it, in posting order, not by its number (RV-, a series of its own).
        assertEquals(
            listOf("2026-03-05", "2026-03-05", "2026-03-05", "2026-03-12", "2026-03-20"),
            read<List<String>>(body, "$.items[*].date"),
        )
        assertEquals(
            listOf("DI-2026-000002", "DI-2026-000003", "RV-2026-000001", "DI-2026-000004", "DI-2026-000001"),
            read<List<String>>(body, "$.items[*].number"),
        )
        assertEquals(voided.toString(), read<String>(body, "$.items[2].reversalOf"))
        assertEquals(listOf("POSTED", "VOIDED", "POSTED", "POSTED", "POSTED"), read<List<String>>(body, "$.items[*].status"))
        assertEquals(listOf(1, 2), read<List<Int>>(body, "$.items[0].lines[*].lineNo"))
        assertEquals(listOf(CASH, SALES), read<List<String>>(body, "$.items[0].lines[*].accountCode"))
        assertEquals("Caja Tienda", read<String>(body, "$.items[0].lines[0].accountName"))
        assertEquals(1_000, amount(body, "$.items[0].lines[0].debit"))
        assertEquals(1_000, amount(body, "$.items[0].lines[1].credit"))
        assertEquals(12_000, amount(body, "$.totals.debit"))
        assertEquals(12_000, amount(body, "$.totals.credit"))
        assertFalse(read<Boolean>(body, "$.page.hasNext"))
        // Totals of a range cut inside a month, and of one that joins whole months with cut ones (stored balances plus the edges).
        assertEquals(7_000, amount(w.json("journal-book", "from" to "2026-03-06", "to" to "2026-03-25"), "$.totals.debit"))
        assertEquals(7_000, amount(w.json("journal-book", "from" to "2026-03-06", "to" to "2026-05-15"), "$.totals.credit"))
        assertEquals(9_000, amount(w.json("journal-book", "from" to "2026-02-10", "to" to "2026-03-12"), "$.totals.debit"))
        assertEquals(12_000, amount(w.json("journal-book", "from" to "2026-02-10", "to" to "2026-04-30"), "$.totals.debit"))
    }

    @Test
    fun `TC-FIN-002-03 pages by cursor`() {
        val w = World()
        val posted =
            listOf(
                "2026-03-09",
                "2026-03-02",
                "2026-03-09",
                "2026-03-15",
                "2026-03-02",
            ).map { w.post(it, CASH, SALES, 500).toString() }

        val seen = mutableListOf<String>()
        val sizes = mutableListOf<Int>()
        var cursor: String? = null
        do {
            val query = march.toMutableList().apply { add("size" to "2") }
            cursor?.let { query.add("cursor" to it) }
            val body = w.json("journal-book", *query.toTypedArray())
            val ids = read<List<String>>(body, "$.items[*].id")
            seen += ids
            sizes += ids.size
            // The totals are of the whole range on every page.
            assertEquals(2_500, amount(body, "$.totals.debit"))
            cursor = if (read<Boolean>(body, "$.page.hasNext")) read<String>(body, "$.page.nextCursor") else null
        } while (cursor != null)

        assertEquals(listOf(2, 2, 1), sizes)
        assertEquals(posted.toSet(), seen.toSet())
        assertEquals(seen.distinct(), seen)
        assertEquals(read<List<String>>(w.json("journal-book", *march), "$.items[*].id"), seen)
        // A cursor belongs to the range it was issued for.
        val first = read<String>(w.json("journal-book", *march, "size" to "2"), "$.page.nextCursor")
        w.get("journal-book", "from" to "2026-03-01", "to" to "2026-03-30", "cursor" to first).expectError(400, "CURSOR_INVALID")
    }

    @Test
    fun `TC-FIN-002-04 invalid parameters`() {
        val w = World()

        w
            .get(
                "journal-book",
                "to" to "2026-03-31",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("from"))
        w.get("journal-book", "from" to "2026-03-31", "to" to "2026-03-01").expectError(400, "QUERY_PARAM_INVALID")
        w.get("journal-book", "from" to "2026-03-1", "to" to "2026-03-31").expectError(400, "QUERY_PARAM_INVALID")
        // 2025-01-01 to 2026-01-02 is 367 days; to 2026-01-01 is 366 and is taken.
        w
            .get(
                "journal-book",
                "from" to "2025-01-01",
                "to" to "2026-01-02",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("to"))
        w.json("journal-book", "from" to "2025-01-01", "to" to "2026-01-01")
        w.get("journal-book", *march, "cursor" to "abc").expectError(400, "CURSOR_INVALID")
        w.get("journal-book", *march, "cursor" to "MjAyNi0wMy0wMQ").expectError(400, "CURSOR_INVALID")
        w.get("journal-book", *march, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        w.get("journal-book", *march, "sort" to "date").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-FIN-002-05 CSV`() {
        val w = World()
        w.post("2026-03-05", CASH, SALES, 123_456, concept = "=SUM(A1:A9)")
        w.post("2026-03-06", COST, CASH, 5, concept = "Compra \\\"especial\\\", con coma")

        val lines = w.csv("journal-book", *march).trim().split("\r\n")

        assertEquals(
            "\"Número\",\"Fecha\",\"Concepto\",\"Referencia\",\"Estado\",\"Línea\",\"Código\",\"Cuenta\",\"Descripción\",\"Debe\",\"Haber\"",
            lines[0],
        )
        assertEquals(5, lines.size)
        // A concept that starts like a formula is prefixed with an apostrophe; amounts are exact decimal text.
        assertTrue(
            lines[1].contains(",\"2026-03-05\",\"'=SUM(A1:A9)\",,\"Contabilizada\",1,\"$CASH\",\"Caja Tienda\",,1234.56,0.00"),
            lines[1],
        )
        assertTrue(lines[2].endsWith(",0.00,1234.56"), lines[2])
        // Quotes are doubled, and the comma stays inside its cell.
        assertTrue(lines[3].contains("\"Compra \"\"especial\"\", con coma\""), lines[3])
        assertTrue(lines[3].endsWith(",0.05,0.00"), lines[3])
        val export = w.exports().single()
        assertTrue(export.contains("journal-book") && export.contains("2026-03-01") && export.contains("2026-03-31"), export)
    }

    @Test
    fun `TC-FIN-002-02 JSON is the default representation and is not an export`() {
        val w = World()
        w.post("2026-03-05", CASH, SALES, 1_000)

        // No Accept header, a browser's wildcard, and JSON asked for by name all answer JSON; only text/csv is a download.
        for (accept in listOf(null, "*/*", "application/json", "application/json, text/plain, */*")) {
            val headers = accept?.let { mapOf("Accept" to it) } ?: emptyMap()
            val response =
                w.client
                    .getWith("/api/v1/reports/journal-book", headers, *march)
                    .andExpect(status().isOk)
                    .andReturn()
                    .response
            assertTrue(response.contentType.orEmpty().startsWith("application/json"), "$accept: ${response.contentType}")
            assertEquals(1, read<List<Any>>(response.contentAsString, "$.items").size)
        }
        assertTrue(w.exports().isEmpty())
    }

    @Test
    fun `TC-FIN-002-07 no permission, TC-FIN-002-08 tenant isolation`() {
        val a = World()
        val b = World()
        a.post("2026-03-05", CASH, SALES, 1_000)
        val own = b.post("2026-03-06", CASH, SALES, 2_000)

        World(
            "journal.read",
        ).get("journal-book", *march).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("report.read"))
        World(
            "journal.read",
        ).client.getWith("/api/v1/reports/journal-book", mapOf("Accept" to "text/csv"), *march).expectError(403, "AUTH_FORBIDDEN")
        val body = b.json("journal-book", *march)
        assertEquals(listOf(own.toString()), read<List<String>>(body, "$.items[*].id"))
        assertEquals(2_000, amount(body, "$.totals.debit"))
        assertFalse(b.csv("journal-book", *march).contains("10.00"))
    }

    @Test
    fun `TC-FIN-002-09 reference and reversal link`() {
        val w = World()
        val manual = w.post("2026-03-05", CASH, SALES, 1_000, reference = "FAC-4471")
        val voided = w.post("2026-03-06", COST, CASH, 500)
        w.void(voided)

        val body = w.json("journal-book", *march)
        assertEquals(listOf("FAC-4471"), read<List<String>>(body, "$.items[?(@.id=='$manual')].reference"))
        assertEquals(listOf(null), read<List<String?>>(body, "$.items[?(@.id=='$manual')].reversalOf"))
        // The reversal names its original by id, and by number in its reference; the voided entry links to nothing.
        val voidedNumber = read<List<String>>(body, "$.items[?(@.id=='$voided')].number").single()
        assertEquals(listOf(voided.toString()), read<List<String>>(body, "$.items[?(@.type=='RV')].reversalOf"))
        assertEquals(listOf(voidedNumber), read<List<String>>(body, "$.items[?(@.type=='RV')].reference"))
        assertEquals(listOf(null), read<List<String?>>(body, "$.items[?(@.id=='$voided')].reversalOf"))

        val lines = w.csv("journal-book", *march).trim().split("\r\n")
        assertTrue(lines[0].startsWith("\"Número\",\"Fecha\",\"Concepto\",\"Referencia\",\"Estado\""), lines[0])
        assertTrue(lines[1].contains(",\"Asiento de prueba\",\"FAC-4471\",\"Contabilizada\",1,"), lines[1])
    }

    // ---- UC-FIN-003 -------------------------------------------------------------------------------------------------

    private fun World.ledger(
        code: String,
        vararg query: Pair<String, String>,
    ): String = json("general-ledger", "accountId" to id(code).toString(), *query)

    @Test
    fun `TC-FIN-003-02 running balance, TC-FIN-003-03 opening in the middle of a month`() {
        val w = World()
        w.post("2026-03-05", CASH, SALES, 10_000)
        w.post("2026-03-20", COST, CASH, 4_000)
        w.post("2026-04-02", CASH, SALES, 1_500, concept = "Venta de abril")

        val body = w.ledger(CASH, "from" to "2026-03-01", "to" to "2026-04-30")

        assertEquals(CASH, read<String>(body, "$.account.code"))
        assertEquals(0, amount(body, "$.opening"))
        assertEquals(listOf("2026-03-05", "2026-03-20", "2026-04-02"), read<List<String>>(body, "$.items[*].date"))
        assertEquals(listOf(10_000, 6_000, 7_500), read<List<Number>>(body, "$.items[*].balance").map { it.toInt() })
        assertEquals(listOf(0, 4_000, 0), read<List<Number>>(body, "$.items[*].credit").map { it.toInt() })
        // A line with no description of its own shows its entry's concept.
        assertEquals("Venta de abril", read<String>(body, "$.items[2].description"))
        assertEquals(11_500, amount(body, "$.totals.debit"))
        assertEquals(4_000, amount(body, "$.totals.credit"))
        assertEquals(7_500, amount(body, "$.totals.closing"))

        // From 10 March: the entry of the 5th is in the opening, not in the lines. From April: both of March are.
        val mid = w.ledger(CASH, "from" to "2026-03-10", "to" to "2026-04-30")
        assertEquals(10_000, amount(mid, "$.opening"))
        assertEquals(listOf(6_000, 7_500), read<List<Number>>(mid, "$.items[*].balance").map { it.toInt() })
        assertEquals(7_500, amount(mid, "$.totals.closing"))
        assertEquals(6_000, amount(w.ledger(CASH, "from" to "2026-04-01", "to" to "2026-04-30"), "$.opening"))
        // Totals of a range that joins a cut month, a whole one and another cut one.
        val cut = w.ledger(CASH, "from" to "2026-03-06", "to" to "2026-04-01")
        assertEquals(listOf(0, 4_000, 6_000), listOf("debit", "credit", "closing").map { amount(cut, "$.totals.$it").toInt() })
        val wide = w.ledger(CASH, "from" to "2026-02-15", "to" to "2026-04-15")
        assertEquals(listOf(11_500, 4_000, 7_500), listOf("debit", "credit", "closing").map { amount(wide, "$.totals.$it").toInt() })
        // A creditor account runs negative.
        assertEquals(
            listOf(
                -10_000,
                -11_500,
            ),
            read<List<Number>>(w.ledger(SALES, "from" to "2026-03-01", "to" to "2026-04-30"), "$.items[*].balance").map {
                it.toInt()
            },
        )
    }

    @Test
    fun `TC-FIN-003-04 the year reset`() {
        val w = World()
        w.post("2025-06-10", SALARIES, CASH, 40_000)
        w.post("2025-05-10", CASH, CAPITAL, 100_000)
        w.post("2026-02-10", SALARIES, CASH, 5_000)

        // The expense account starts 2026 at zero; cash carries 2025.
        val salaries = w.ledger(SALARIES, "from" to "2026-01-01", "to" to "2026-12-31")
        assertEquals(0, amount(salaries, "$.opening"))
        assertEquals(5_000, amount(salaries, "$.totals.closing"))
        val cash = w.ledger(CASH, "from" to "2026-01-01", "to" to "2026-12-31")
        assertEquals(60_000, amount(cash, "$.opening"))
        assertEquals(55_000, amount(cash, "$.totals.closing"))
        // Inside 2025 the expense account keeps its own year's movements in the opening.
        assertEquals(40_000, amount(w.ledger(SALARIES, "from" to "2025-07-01", "to" to "2025-12-31"), "$.opening"))
        // In the middle of a month too: February's 50.00 is this year's, 2025's 400.00 is not.
        assertEquals(5_000, amount(w.ledger(SALARIES, "from" to "2026-02-15", "to" to "2026-12-31"), "$.opening"))
    }

    @Test
    fun `TC-FIN-003-05 pages keep the balance`() {
        val w = World()
        w.post("2026-02-10", CASH, CAPITAL, 9_000)
        listOf(100L, 200L, 300L, 400L, 500L).forEachIndexed {
            index,
            value,
            ->
            w.post("2026-03-%02d".format(10 - index), CASH, SALES, value)
        }

        val whole = w.ledger(CASH, *march)
        val balances = mutableListOf<Int>()
        val sizes = mutableListOf<Int>()
        var cursor: String? = null
        do {
            val query = march.toMutableList().apply { add("size" to "2") }
            cursor?.let { query.add("cursor" to it) }
            val body = w.ledger(CASH, *query.toTypedArray())
            val page = read<List<Number>>(body, "$.items[*].balance").map { it.toInt() }
            balances += page
            sizes += page.size
            assertEquals(9_000, amount(body, "$.opening"))
            assertEquals(10_500, amount(body, "$.totals.closing"))
            cursor = if (read<Boolean>(body, "$.page.hasNext")) read<String>(body, "$.page.nextCursor") else null
        } while (cursor != null)

        assertEquals(listOf(2, 2, 1), sizes)
        // Oldest first: 500 on the 6th, then 400, 300, 200, 100.
        assertEquals(listOf(9_500, 9_900, 10_200, 10_400, 10_500), balances)
        assertEquals(read<List<Number>>(whole, "$.items[*].balance").map { it.toInt() }, balances)
        // A cursor belongs to the account and range it was issued for: on another account it would carry the wrong balance.
        val first = read<String>(w.ledger(CASH, *march, "size" to "2"), "$.page.nextCursor")
        w.get("general-ledger", "accountId" to w.id(SALES).toString(), *march, "cursor" to first).expectError(400, "CURSOR_INVALID")
        w.get("journal-book", *march, "cursor" to first).expectError(400, "CURSOR_INVALID")
    }

    @Test
    fun `TC-FIN-002-10 TC-FIN-003-10 posting order inside a day, page by page`() {
        val w = World()
        val first = w.post("2026-03-05", CASH, SALES, 1_000)
        val voided = w.post("2026-03-05", COST, CASH, 2_000)
        val last = w.post("2026-03-05", CASH, SALES, 3_000)
        w.void(voided)

        // One entry a page: each later page starts after the posting order of the entry its cursor names.
        fun pages(
            report: String,
            path: String,
            vararg extra: Pair<String, String>,
        ): List<String> {
            val seen = mutableListOf<String>()
            var cursor: String? = null
            do {
                val query = (march.toList() + extra.toList() + ("size" to "1")).toMutableList()
                cursor?.let { query.add("cursor" to it) }
                val body = w.json(report, *query.toTypedArray())
                seen += read<List<String>>(body, path)
                cursor = if (read<Boolean>(body, "$.page.hasNext")) read<String>(body, "$.page.nextCursor") else null
            } while (cursor != null)
            return seen
        }

        // The reversal (posted last) follows every entry of its day, the one it reverses included.
        val reversal = read<List<String>>(w.json("journal-book", *march), "$.items[?(@.type=='RV')].id").single()
        assertEquals(listOf(first, voided, last).map { it.toString() } + reversal, pages("journal-book", "$.items[*].id"))
        assertEquals(
            listOf(first, voided, last).map { it.toString() } + reversal,
            pages("general-ledger", "$.items[*].entryId", "accountId" to w.id(CASH).toString()),
        )
        // A cursor that names an entry the company does not have is refused, never read as a place to start.
        val forged =
            com.bbacore.platform.api.list.Cursor
                .encode("journal-book|2026-03-01|2026-03-31", "2026-03-05", "DI-2026-999999")
        w.get("journal-book", *march, "cursor" to forged).expectError(400, "CURSOR_INVALID")
    }

    @Test
    fun `TC-FIN-003-06 unknown account and another tenant's`() {
        val a = World()
        val b = World()
        a.post("2026-03-05", CASH, SALES, 1_000)

        val unknown = b.get("general-ledger", "accountId" to UUID.randomUUID().toString(), *march).expectError(404, "RESOURCE_NOT_FOUND")
        val foreign = b.get("general-ledger", "accountId" to a.id(CASH).toString(), *march).expectError(404, "RESOURCE_NOT_FOUND")

        fun String.withoutTrace() = replace(Regex("\"traceId\":\"[^\"]*\""), "")
        assertEquals(
            unknown
                .andReturn()
                .response.contentAsString
                .withoutTrace(),
            foreign
                .andReturn()
                .response.contentAsString
                .withoutTrace(),
        )
        b.client
            .getWith("/api/v1/reports/general-ledger", mapOf("Accept" to "text/csv"), "accountId" to a.id(CASH).toString(), *march)
            .expectError(404, "RESOURCE_NOT_FOUND")
        assertTrue(b.exports().isEmpty())
        // A grouping account has no lines: an empty book, not an error (A1).
        val group = b.ledger("111", *march)
        assertEquals(0, amount(group, "$.opening"))
        assertTrue(read<List<Any>>(group, "$.items").isEmpty())
    }

    @Test
    fun `TC-FIN-003-07 invalid parameters`() {
        val w = World()
        val account = "accountId" to w.id(CASH).toString()

        w.get("general-ledger", *march).expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("accountId"))
        w
            .get(
                "general-ledger",
                "accountId" to "abc",
                *march,
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("accountId"))
        w.get("general-ledger", account, "from" to "2025-01-01", "to" to "2026-01-02").expectError(400, "QUERY_PARAM_INVALID")
        // One fiscal year per request: a balance running over a year end would carry income and expenses across it (BR-FIN-007).
        w
            .get("general-ledger", account, "from" to "2025-12-01", "to" to "2026-01-31")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("to"))
        w.json("general-ledger", account, "from" to "2026-01-01", "to" to "2026-12-31")
        // The journal book has no balance and may cross a year end.
        w.json("journal-book", "from" to "2025-12-01", "to" to "2026-01-31")
        w.get("general-ledger", account, *march, "cursor" to "abc").expectError(400, "CURSOR_INVALID")
        w.get("general-ledger", account, *march, "size" to "0").expectError(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-FIN-003-08 CSV, TC-FIN-003-09 no permission`() {
        val w = World()
        w.post("2026-02-10", CASH, CAPITAL, 9_000)
        w.post("2026-03-05", CASH, SALES, 10_000, concept = "Venta al contado")
        w.post("2026-03-20", COST, CASH, 4_000)

        val lines = w.csv("general-ledger", "accountId" to w.id(CASH).toString(), *march).trim().split("\r\n")

        assertEquals("\"Cuenta\",\"$CASH\",\"Caja Tienda\"", lines[0])
        assertEquals("\"Fecha\",\"Partida\",\"Descripción\",\"Sucursal\",\"Línea de negocio\",\"Debe\",\"Haber\",\"Saldo\"", lines[1])
        assertEquals("\"2026-03-01\",\"\",\"Saldo anterior\",\"\",\"\",0.00,0.00,90.00", lines[2])
        assertTrue(
            lines[3].startsWith("\"2026-03-05\",\"DI-2026-") &&
                lines[3].endsWith(",\"Venta al contado\",\"Sin asignar\",\"Sin asignar\",100.00,0.00,190.00"),
            lines[3],
        )
        assertTrue(lines[4].endsWith(",0.00,40.00,150.00"), lines[4])
        assertEquals("\"2026-03-31\",\"\",\"Totales\",\"\",\"\",100.00,40.00,150.00", lines[5])
        assertTrue(w.exports().single().contains(w.id(CASH).toString()))

        World("journal.read").get("general-ledger", "accountId" to w.id(CASH).toString(), *march).expectError(403, "AUTH_FORBIDDEN")
    }
}
