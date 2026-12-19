package com.bbacore.reporting.fin

import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath

/** UC-FIN-010: the general ledger of every account or a range of codes (slice 18a, BR-FIN-011). */
class GeneralLedgerBookApiTest : ReportApiTest() {
    private val year = arrayOf("from" to "2026-01-01", "to" to "2026-12-31")
    private val book = "general-ledger-book"

    private fun blocks(body: String): List<Map<String, Any?>> = read(body, "$.items")

    private fun codes(body: String): List<String> = read(body, "$.items[*].account.code")

    private fun block(
        body: String,
        code: String,
    ): Map<String, Any?> = blocks(body).single { (it["account"] as Map<*, *>)["code"] == code }

    @Suppress("UNCHECKED_CAST")
    private fun lines(block: Map<String, Any?>): List<Map<String, Any?>> = block["lines"] as List<Map<String, Any?>>

    private fun Map<String, Any?>.long(key: String): Long = (getValue(key) as Number).toLong()

    @Suppress("UNCHECKED_CAST")
    private fun totals(block: Map<String, Any?>): Map<String, Any?>? = block["totals"] as Map<String, Any?>?

    /** Every block's running balance follows its lines from its opening, and a finished block's last balance is its closing. */
    private fun assertRunning(body: String) {
        for (block in blocks(body)) {
            var balance = block.long("opening")
            for (line in lines(block)) {
                balance += line.long("debit") - line.long("credit")
                assertEquals(balance, line.long("balance"), block.toString())
            }
            totals(block)?.let { assertEquals(balance, it.long("closing"), block.toString()) }
        }
    }

    @Test
    fun `TC-FIN-010-02 blocks and order`() {
        val w = World()
        w.post("2025-06-10", CASH, CAPITAL, 50_000)
        w.post("2026-03-05", CASH, SALES, 1_000)
        val voided = w.post("2026-03-06", CASH, SALES, 2_000)
        w.post("2026-04-01", SALARIES, CASH, 500)
        w.void(voided)

        val body = w.json(book, *year)

        // Suppliers has nothing: left out. Capital has only its opening.
        assertEquals(listOf(CASH, CAPITAL, SALES, SALARIES), codes(body))
        assertRunning(body)
        val cash = block(body, CASH)
        assertEquals(50_000, cash.long("opening"))
        assertFalse(cash["continued"] as Boolean)
        // The voided entry and its reversal are both there (BR-FIN-001).
        assertEquals(4, lines(cash).size)
        assertEquals(listOf("2026-03-05", "2026-03-06"), lines(cash).take(2).map { it["date"] })
        assertEquals(
            listOf(3_000L, 2_500L, 50_500L),
            totals(cash)!!.let { listOf(it.long("debit"), it.long("credit"), it.long("closing")) },
        )
        val capital = block(body, CAPITAL)
        assertTrue(lines(capital).isEmpty())
        assertEquals(-50_000, capital.long("opening"))
        assertEquals(listOf(0L, 0L, -50_000L), totals(capital)!!.let { listOf(it.long("debit"), it.long("credit"), it.long("closing")) })
        assertEquals(-1_000, totals(block(body, SALES))!!.long("closing"))
        assertEquals("Caja Tienda", (cash["account"] as Map<*, *>)["name"])
        assertEquals("ACTIVE", (cash["account"] as Map<*, *>)["status"])
        assertEquals(w.id(CASH).toString(), (cash["account"] as Map<*, *>)["id"])
        assertNull(read<String?>(body, "$.accountFrom"))
        assertFalse(read<Boolean>(body, "$.page.hasNext"))
    }

    @Test
    fun `TC-FIN-010-03 a range of codes`() {
        val w = World()
        w.post("2026-03-05", CASH, SUPPLIERS, 1_000)
        w.post("2026-03-06", CUSTOMERS, BANK, 2_000)

        assertEquals(listOf(CASH, BANK, CUSTOMERS, SUPPLIERS), codes(w.json(book, *year)))
        val range = w.json(book, *year, "accountFrom" to "111", "accountTo" to "112")
        assertEquals(listOf(CASH, BANK, CUSTOMERS), codes(range))
        assertEquals("111", read<String>(range, "$.accountFrom"))
        assertEquals("112", read<String>(range, "$.accountTo"))
        assertEquals(listOf(SUPPLIERS), codes(w.json(book, *year, "accountFrom" to "112010102")))
        assertEquals(listOf(CASH, BANK), codes(w.json(book, *year, "accountTo" to "111")))
        assertEquals(listOf(BANK), codes(w.json(book, *year, "accountFrom" to BANK, "accountTo" to "111")))
        assertEquals(listOf(CASH), codes(w.json(book, *year, "accountFrom" to CASH, "accountTo" to CASH)))
    }

    @Test
    fun `TC-FIN-010-04 openings and the year reset`() {
        val w = World()
        w.post("2025-05-10", COST, CASH, 1_000)
        w.post("2026-03-05", COST, CASH, 300)
        w.post("2026-03-20", COST, CASH, 200)

        val whole = w.json(book, *year)
        assertEquals(0, block(whole, COST).long("opening"))
        assertEquals(-1_000, block(whole, CASH).long("opening"))
        assertEquals(2, lines(block(whole, COST)).size)

        val tenth = w.json(book, "from" to "2026-03-10", "to" to "2026-12-31")
        assertEquals(300, block(tenth, COST).long("opening"))
        assertEquals(-1_300, block(tenth, CASH).long("opening"))
        assertEquals(listOf("2026-03-20"), lines(block(tenth, COST)).map { it["date"] })
        assertEquals(500, totals(block(tenth, COST))!!.long("closing"))
        assertRunning(tenth)
    }

    @Test
    fun `TC-FIN-010-05 pages and the carried balance`() {
        val w = World()
        w.post("2025-06-10", SUPPLIERS, CAPITAL, 1_000)
        repeat(3) { w.post("2026-03-0${it + 1}", CASH, SALES, 100L * (it + 1)) }
        repeat(2) { w.post("2026-04-0${it + 1}", CASH, OTHER_INCOME, 1_000L * (it + 1)) }
        val whole = w.json(book, *year)

        val pages = mutableListOf<String>()
        var cursor: String? = null
        do {
            val query = year.toMutableList() + ("size" to "2")
            val body = w.json(book, *(cursor?.let { query + ("cursor" to it) } ?: query).toTypedArray())
            pages += body
            // A page holds at most two units: a line, or a block with only its opening.
            assertTrue(blocks(body).sumOf { maxOf(1, lines(it).size) } <= 2, body)
            assertTrue(blocks(body).isNotEmpty(), body)
            assertRunning(body)
            cursor = if (read<Boolean>(body, "$.page.hasNext")) read<String>(body, "$.page.nextCursor") else null
        } while (cursor != null)

        // Every line once, in order, and the blocks rejoin into the one-page answer.
        val joined =
            pages.flatMap { page ->
                blocks(page).flatMap { b -> lines(b).map { (b["account"] as Map<*, *>)["code"] to it["number"] } }
            }
        val expected = blocks(whole).flatMap { b -> lines(b).map { (b["account"] as Map<*, *>)["code"] to it["number"] } }
        assertEquals(expected, joined)
        for ((before, after) in pages.zipWithNext()) {
            val last = blocks(before).last()
            if (totals(last) == null) {
                val next = blocks(after).first()
                assertEquals((last["account"] as Map<*, *>)["code"], (next["account"] as Map<*, *>)["code"])
                assertTrue(next["continued"] as Boolean)
                assertEquals(lines(last).last().long("balance"), next.long("opening"))
            } else {
                assertFalse(blocks(after).first()["continued"] as Boolean)
            }
        }
        // The cash account's five lines run over three pages; its totals come once, on its last part.
        val cashParts = pages.flatMap { blocks(it) }.filter { (it["account"] as Map<*, *>)["code"] == CASH }
        assertEquals(3, cashParts.size)
        assertEquals(totals(block(whole, CASH)), totals(cashParts.last()))
        assertEquals(
            listOf(SUPPLIERS, CAPITAL),
            pages
                .flatMap {
                    blocks(it)
                }.filter { lines(it).isEmpty() }
                .map { (it["account"] as Map<*, *>)["code"] },
        )

        // A cursor is bound to its dates and codes.
        val first = read<String>(pages.first(), "$.page.nextCursor")
        w.get(book, "from" to "2026-01-02", "to" to "2026-12-31", "cursor" to first).expectError(400, "CURSOR_INVALID")
        w.get(book, *year, "accountFrom" to "1", "cursor" to first).expectError(400, "CURSOR_INVALID")
    }

    @Test
    fun `TC-FIN-010-06 an inactive account`() {
        val w = World()
        w.post("2026-03-05", CASH, OTHER_INCOME, 1_000)
        TestTenants.asOwner(w.tenant) { connection ->
            connection.prepareStatement("UPDATE account SET status = 'INACTIVE' WHERE code = ?").use {
                it.setString(1, OTHER_INCOME)
                it.executeUpdate()
            }
        }

        val body = w.json(book, *year)

        assertEquals("INACTIVE", (block(body, OTHER_INCOME)["account"] as Map<*, *>)["status"])
        assertEquals(1, lines(block(body, OTHER_INCOME)).size)
    }

    @Test
    fun `TC-FIN-010-07 invalid parameters`() {
        val w = World()

        for ((query, param) in listOf(
            listOf("to" to "2026-12-31") to "from",
            listOf("from" to "2026-12-01", "to" to "2026-01-31") to "from",
            listOf("from" to "2025-12-01", "to" to "2026-01-31") to "to",
            listOf("from" to "2026-02-30", "to" to "2026-03-31") to "from",
            listOf(*year, "accountFrom" to "abc") to "accountFrom",
            listOf(*year, "accountTo" to "1234567890") to "accountTo",
            listOf(*year, "accountTo" to "") to "accountTo",
            listOf(*year, "accountFrom" to "112", "accountTo" to "111") to "accountFrom",
            listOf(*year, "accountId" to w.id(CASH).toString()) to "accountId",
        )) {
            w
                .get(book, *query.toTypedArray())
                .expectError(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value(param))
        }
        w.get(book, *year, "size" to "201").expectError(400, "PAGE_SIZE_INVALID").andExpect(jsonPath("$.params.max").value(200))
        w.get(book, *year, "cursor" to "abc").expectError(400, "CURSOR_INVALID")
    }

    @Test
    fun `TC-FIN-010-08 CSV`() {
        val w = World()
        w.post("2025-06-10", CASH, CAPITAL, 50_000)
        w.post("2026-03-05", CASH, SALES, 1_000, concept = "Venta de mostrador")

        val csv = w.csv(book, *year, "accountTo" to "4")
        val rows = csv.trim().split("\r\n")

        assertEquals(
            listOf(
                "\"Código\",\"Cuenta\",\"Fecha\",\"Partida\",\"Descripción\",\"Sucursal\",\"Línea de negocio\",\"Debe\",\"Haber\",\"Saldo\"",
                "\"$CASH\",\"Caja Tienda\",\"2026-01-01\",\"\",\"Saldo anterior\",\"\",\"\",0.00,0.00,500.00",
            ),
            rows.take(2),
        )
        assertTrue(
            rows[2].startsWith("\"$CASH\",\"Caja Tienda\",\"2026-03-05\",\"") &&
                rows[2].endsWith("\"Venta de mostrador\",\"Sin asignar\",\"Sin asignar\",10.00,0.00,510.00"),
            csv,
        )
        assertEquals("\"$CASH\",\"Caja Tienda\",\"2026-12-31\",\"\",\"Totales\",\"\",\"\",10.00,0.00,510.00", rows[3])
        assertTrue(rows.any { it.startsWith("\"$CAPITAL\",") && it.contains("\"Saldo anterior\",\"\",\"\",0.00,0.00,-500.00") }, csv)
        assertTrue(rows.any { it.startsWith("\"$SALES\",") && it.contains("\"Totales\",\"\",\"\",0.00,10.00,-10.00") }, csv)
        assertEquals(9, rows.size)
        val export = w.exports().single()
        assertTrue(export.contains("general-ledger-book") && export.contains("accountTo") && export.contains("2026-12-31"), export)
    }

    @Test
    fun `TC-FIN-010-09 no permission, TC-FIN-010-10 tenant isolation`() {
        val a = World()
        val b = World()
        a.books()
        b.post("2026-03-10", CASH, SALES, 1_000)

        World(
            "journal.read",
        ).get(book, *year).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("report.read"))
        val body = b.json(book, *year)
        assertEquals(listOf(CASH, SALES), codes(body))
        assertEquals(listOf(b.id(CASH).toString(), b.id(SALES).toString()), read<List<String>>(body, "$.items[*].account.id"))
        assertEquals(1_000, totals(block(body, CASH))!!.long("closing"))
    }

    @Test
    fun `TC-FIN-010-11 nothing in the range`() {
        val w = World()
        val empty = w.json(book, *year)
        assertTrue(blocks(empty).isEmpty())
        assertFalse(read<Boolean>(empty, "$.page.hasNext"))

        w.post("2026-03-10", CASH, SALES, 1_000)
        val none = w.json(book, *year, "accountFrom" to "5", "accountTo" to "6")
        assertTrue(blocks(none).isEmpty())
        assertFalse(read<Boolean>(none, "$.page.hasNext"))
        assertTrue(blocks(w.json(book, "from" to "2026-01-01", "to" to "2026-02-28", "accountFrom" to "4")).isEmpty())
    }

    @Test
    fun `TC-FIN-010-13 accounts ALL lists the accounts with nothing`() {
        val w = World()
        w.post("2026-03-05", CASH, SALES, 1_000)
        w.post("2026-03-06", CASH, SALES, 500)
        val idle = "111010102"
        val inactive = "111010201"
        TestTenants.asOwner(w.tenant) { connection ->
            connection.prepareStatement("UPDATE account SET status = 'INACTIVE' WHERE code = ?").use {
                it.setString(1, inactive)
                it.executeUpdate()
            }
        }
        val range = arrayOf(*year, "accountFrom" to "11101", "accountTo" to "11101")

        val activity = w.json(book, *range)
        val all = w.json(book, *range, "accounts" to "ALL")
        assertEquals(listOf(CASH), codes(activity))
        val allCodes = codes(all)
        assertTrue(allCodes.size > 2 && allCodes.containsAll(listOf(CASH, idle, inactive)) && allCodes.sorted() == allCodes, all)
        val block = block(all, idle)
        assertEquals(true, block["idle"])
        assertEquals(0L, block.long("opening"))
        assertTrue(lines(block).isEmpty())
        assertEquals(listOf(0L, 0L, 0L), totals(block)!!.let { listOf(it.long("debit"), it.long("credit"), it.long("closing")) })
        assertEquals("INACTIVE", (block(all, inactive)["account"] as Map<*, *>)["status"])
        // A block with movement is not idle, and the flag is absent from it and from the default answer.
        assertFalse(block(all, CASH).containsKey("idle"))
        assertTrue(blocks(activity).none { it.containsKey("idle") })
        assertEquals(totals(block(activity, CASH)), totals(block(all, CASH)))

        // An idle block counts as one unit against `size`, and the cursor crosses it.
        val seen = mutableListOf<String>()
        var cursor: String? = null
        do {
            val query = range.toMutableList() + ("accounts" to "ALL") + ("size" to "3")
            val page = w.json(book, *(cursor?.let { query + ("cursor" to it) } ?: query).toTypedArray())
            assertTrue(blocks(page).sumOf { maxOf(1, lines(it).size) } <= 3, page)
            seen += codes(page)
            cursor = if (read<Boolean>(page, "$.page.hasNext")) read<String>(page, "$.page.nextCursor") else null
        } while (cursor != null)
        assertEquals(allCodes, seen)

        // The CSV has the row "Sin movimiento" for an idle account, and the event carries the parameter.
        val csv = w.csv(book, *range, "accounts" to "ALL")
        assertTrue(csv.contains("\"$idle\",\"") && csv.contains("\"Sin movimiento\",\"\",\"\",0.00,0.00,0.00"), csv)
        assertFalse(w.csv(book, *range).contains("Sin movimiento"))
        assertTrue(w.exports().any { it.contains("ALL") })

        w
            .get(
                book,
                *year,
                "accounts" to "ACTIVE",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("accounts"))
        w.get(book, *year, "accounts" to "ALL", "accounts" to "ALL").expectError(400, "QUERY_PARAM_INVALID")
    }

    private companion object {
        const val BANK = "111020101"
        const val CUSTOMERS = "112010101"
    }
}
