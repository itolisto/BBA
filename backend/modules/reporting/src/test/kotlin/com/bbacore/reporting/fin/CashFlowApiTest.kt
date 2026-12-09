package com.bbacore.reporting.fin

import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-FIN-011 and UC-FIN-012 (slice 18e): the cash-flow statement and the movements behind a figure. The cash accounts are the chart's
 * three kinds of group 111: a till (`111010101`), a petty-cash fund (`111010201`) and a bank (`111020101`).
 */
class CashFlowApiTest : ReportApiTest() {
    private val till = "111010101"
    private val fund = "111010201"
    private val bank = "111020101"
    private val taxWithheld = "211020101"
    private val asset = "121010102"

    private fun company() = World("report.read", "journal.post", "journal.void", "journal.read", "cash_flow_map.update")

    private fun World.rubro(
        code: String,
        name: String = "Rubro $code",
        activity: String = "OPERACION",
    ): String =
        client
            .post(
                "/api/v1/cash-flow-rubros",
                """{"code":"$code","name":"$name","activity":"$activity"}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            ).andExpect(status().isCreated)
            .andReturn()
            .response.contentAsString
            .let { JsonPath.read<String>(it, "$.id") }

    /** Maps [account] to [rubroId]; [version] is the row's current version in quotes, `"0"` for none. Answers the new ETag. */
    private fun World.map(
        account: String,
        rubroId: String,
        version: String = "\"0\"",
    ): String =
        client
            .put("/api/v1/cash-flow-map/${id(account)}", """{"rubroId":"$rubroId"}""", version)
            .andExpect(status().isOk)
            .andReturn()
            .response
            .getHeader("ETag")!!

    /** A manual entry of [lines] (account code, debit, credit) on [date]; [type] `AP` makes it an opening entry. */
    private fun World.entry(
        date: String,
        vararg lines: Triple<String, Long, Long>,
        type: String? = null,
    ): UUID {
        val kind = type?.let { """"type":"$it",""" } ?: ""
        val rows =
            lines.joinToString(
                ",",
            ) { (code, debit, credit) -> """{"accountId":"${id(code)}","description":null,"debit":$debit,"credit":$credit}""" }
        val body = """{$kind"date":"$date","concept":"Asiento de flujo","reference":null,"lines":[$rows]}"""
        val answer =
            client
                .post("/api/v1/journal-entries", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                .andExpect(status().isCreated)
                .andReturn()
                .response.contentAsString
        return UUID.fromString(JsonPath.read<String>(answer, "$.id"))
    }

    private fun d(
        code: String,
        amount: Long,
    ) = Triple(code, amount, 0L)

    private fun c(
        code: String,
        amount: Long,
    ) = Triple(code, 0L, amount)

    private fun World.statement(
        year: Int = 2026,
        from: Int = 1,
        to: Int = 12,
    ): String = json("cash-flow", "year" to "$year", "fromMonth" to "$from", "toMonth" to "$to")

    private fun month(
        json: String,
        month: Int,
    ): String = JsonPath.parse(JsonPath.read<List<Map<String, Any?>>>(json, "$.months[?(@.month==$month)]").single()).jsonString()

    private fun activity(
        monthJson: String,
        activity: String,
    ): Map<String, Any?> = JsonPath.read<List<Map<String, Any?>>>(monthJson, "$.activities[?(@.activity=='$activity')]").single()

    private fun first(
        json: String,
        path: String,
    ): Long = JsonPath.read<List<Number>>(json, path)[0].toLong()

    private fun trialCash(
        w: World,
        to: String,
    ): Long {
        val body = w.json("trial-balance", "from" to "2026-01-01", "to" to to, "level" to "6")
        val rows = JsonPath.read<List<Map<String, Any?>>>(body, "$.rows[?(@.code =~ /^111.{6}$/)]")
        return rows.sumOf { (it["closingDebit"] as Number).toLong() - (it["closingCredit"] as Number).toLong() }
    }

    // ---- UC-FIN-011 -----------------------------------------------------------------------------------------------------

    @Test
    fun `TC-FIN-011-02 the closing of each month is the cash accounts' balance of the trial balance`() {
        val w = company()
        // The opening carried from the year before, a petty-cash fund and a bank account counted with the till.
        w.entry("2025-12-10", d(till, 1_000_000), c(CAPITAL, 1_000_000))
        w.entry("2026-01-05", d(fund, 50_000), c(SALES, 50_000))
        w.entry("2026-02-10", d(SUPPLIERS, 30_000), c(bank, 30_000))
        w.entry("2026-03-03", d(till, 200_000), c(SALES, 200_000))
        val body = w.statement(to = 3)

        assertEquals(1_000_000L, amount(body, "$.months[0].opening"))
        assertEquals(listOf(1_050_000L, 1_020_000L, 1_220_000L), (1..3).map { amount(body, "$.months[${it - 1}].closing") })
        assertEquals(listOf(50_000L, -30_000L, 200_000L), (1..3).map { amount(body, "$.months[${it - 1}].netChange") })
        assertEquals(listOf(true, true, true), read<List<Boolean>>(body, "$.months[*].balanced"))
        assertEquals(true, read<Boolean>(body, "$.preliminary"))
        assertEquals("DIRECT", read<String>(body, "$.method"))
        assertEquals(1_000_000L, amount(body, "$.totals.opening"))
        assertEquals(1_220_000L, amount(body, "$.totals.closing"))
        assertEquals(220_000L, amount(body, "$.totals.netChange"))
        assertTrue(read<List<String>>(body, "$.cashAccounts[*].code").containsAll(listOf(till, fund, bank)))

        assertEquals(1_220_000L, trialCash(w, "2026-03-31"))
        assertEquals(1_020_000L, trialCash(w, "2026-02-28"))
        assertEquals(amount(body, "$.months[1].closing"), trialCash(w, "2026-02-28"))
    }

    @Test
    fun `TC-FIN-011-03 an opening entry and its later reversal are shown apart`() {
        val w = company()
        val opening = w.entry("2026-02-10", d(till, 500_000), c(CAPITAL, 500_000), type = "AP")
        w.void(opening, reversalDate = "2026-03-05")
        val rubro = w.rubro("CAPITAL", "Aportes", "FINANCIAMIENTO")
        w.map(CAPITAL, rubro)
        val body = w.statement(from = 2, to = 3)

        val february = month(body, 2)
        val march = month(body, 3)
        assertEquals(500_000L, amount(february, "$.openingEntries.inflow"))
        assertEquals(0L, amount(february, "$.openingEntries.outflow"))
        assertEquals(500_000L, amount(march, "$.openingEntries.outflow"))
        // The mapped account does not make an opening a financing: neither month has a rubro figure.
        listOf(february, march).forEach { m ->
            CashFlowActivityNames.forEach { assertEquals(0L, amount(JsonPath.parse(activity(m, it)).jsonString(), "$.net")) }
            assertEquals(0L, amount(m, "$.unclassified.net"))
        }
        assertEquals(0L, amount(body, "$.totals.openingEntries.net"))
        assertEquals(0L, amount(body, "$.totals.closing"))
        assertEquals(listOf(true, true), read<List<Boolean>>(body, "$.months[*].balanced"))
    }

    @Test
    fun `TC-FIN-011-04 transfers between cash accounts, entries without cash and a cash netting zero are left out`() {
        val w = company()
        w.entry("2026-03-10", d(fund, 100_000), c(bank, 100_000))
        w.entry("2026-03-11", d(SALARIES, 80_000), c(SUPPLIERS, 80_000))
        w.entry("2026-03-12", d(till, 100_000), c(bank, 100_000), d(SALARIES, 30_000), c(SUPPLIERS, 30_000))
        w.entry("2026-03-13", d(till, 200_000), c(SALES, 200_000))
        val body = w.statement(from = 3, to = 3)

        assertEquals(200_000L, amount(body, "$.months[0].netChange"))
        assertEquals(200_000L, amount(body, "$.months[0].unclassified.inflow"))
        assertEquals(0L, amount(body, "$.months[0].unclassified.outflow"))
        assertEquals(200_000L, amount(body, "$.months[0].closing"))
        assertTrue(read<Boolean>(body, "$.months[0].balanced"))
        // The figure's entries confirm it: one entry behind "Sin clasificar".
        val lines = w.json("cash-flow/lines", "year" to "2026", "month" to "3", "bucket" to "SIN_CLASIFICAR")
        assertEquals(1, read<List<Any>>(lines, "$.items").size)
    }

    @Test
    fun `TC-FIN-011-05 a company with no map and an account the map leaves out are unclassified`() {
        val w = company()
        w.entry("2026-03-05", d(till, 100_000), c(SALES, 100_000))
        w.entry("2026-03-06", d(SUPPLIERS, 30_000), c(till, 30_000))
        val none = w.statement(from = 3, to = 3)
        assertEquals(100_000L, amount(none, "$.months[0].unclassified.inflow"))
        assertEquals(30_000L, amount(none, "$.months[0].unclassified.outflow"))
        assertEquals(70_000L, amount(none, "$.months[0].netChange"))

        w.map(SALES, w.rubro("COBROS", "Cobros previstos"))
        val partly = w.statement(from = 3, to = 3)
        val operating = activity(month(partly, 3), "OPERACION")
        assertEquals(100_000L, (operating["inflow"] as Number).toLong())
        assertEquals(1, read<List<Any>>(JsonPath.parse(operating).jsonString(), "$.rubros").size)
        assertEquals(0L, amount(partly, "$.months[0].unclassified.inflow"))
        assertEquals(30_000L, amount(partly, "$.months[0].unclassified.outflow"))
        assertEquals(70_000L, amount(partly, "$.months[0].netChange"))
        assertEquals(70_000L, amount(partly, "$.totals.netChange"))
    }

    @Test
    fun `TC-FIN-011-06 each counterpart line counts gross`() {
        val w = company()
        val suppliers = w.rubro("PROVEEDORES", "Proveedores / compras")
        val taxes = w.rubro("IMPUESTOS", "Impuestos")
        w.map(SUPPLIERS, suppliers)
        w.map(taxWithheld, taxes)
        // A payment of 1,000.00 to a supplier with 100.00 withheld: 900.00 leave the till.
        w.entry("2026-03-05", d(SUPPLIERS, 100_000), c(till, 90_000), c(taxWithheld, 10_000))
        val body = w.statement(from = 3, to = 3)

        val operating = JsonPath.parse(activity(month(body, 3), "OPERACION")).jsonString()
        assertEquals(10_000L, amount(operating, "$.inflow"))
        assertEquals(100_000L, amount(operating, "$.outflow"))
        assertEquals(-90_000L, amount(operating, "$.net"))
        assertEquals(100_000L, first(operating, "$.rubros[?(@.code=='PROVEEDORES')].outflow"))
        assertEquals(10_000L, first(operating, "$.rubros[?(@.code=='IMPUESTOS')].inflow"))
        assertEquals(-90_000L, amount(body, "$.months[0].netChange"))
        assertTrue(read<Boolean>(body, "$.months[0].balanced"))
    }

    @Test
    fun `TC-FIN-011-07 a change of the map restates the same statement`() {
        val w = company()
        w.entry("2026-03-05", d(till, 400_000), c(asset, 400_000))
        val operating = w.rubro("OTROS", "Otros cobros")
        val investing = w.rubro("VENTA_ACTIVOS", "Venta de activos", "INVERSION")
        val version = w.map(asset, operating)
        val before = w.statement(from = 3, to = 3)
        assertEquals(400_000L, amount(activity(month(before, 3), "OPERACION").let { JsonPath.parse(it).jsonString() }, "$.net"))

        w.map(asset, investing, version)
        val after = w.statement(from = 3, to = 3)
        assertEquals(0L, amount(activity(month(after, 3), "OPERACION").let { JsonPath.parse(it).jsonString() }, "$.net"))
        assertEquals(400_000L, amount(activity(month(after, 3), "INVERSION").let { JsonPath.parse(it).jsonString() }, "$.net"))
        assertEquals(amount(before, "$.totals.netChange"), amount(after, "$.totals.netChange"))
    }

    @Test
    fun `TC-FIN-011-08 an entry counts in the month of its own date`() {
        val w = company()
        w.entry("2026-03-31", d(till, 100_000), c(SALES, 100_000))
        w.entry("2026-04-01", d(till, 40_000), c(SALES, 40_000))
        val body = w.statement(from = 3, to = 4)

        assertEquals(100_000L, amount(body, "$.months[0].netChange"))
        assertEquals(40_000L, amount(body, "$.months[1].netChange"))
        assertEquals(100_000L, amount(body, "$.months[1].opening"))
        assertEquals(140_000L, amount(body, "$.months[1].closing"))
        assertEquals(listOf(true, true), read<List<Boolean>>(body, "$.months[*].balanced"))
    }

    @Test
    fun `TC-FIN-011-09 invalid parameters, permission and tenant`() {
        val w = company()
        w.entry("2026-03-05", d(till, 100_000), c(SALES, 100_000))
        val other = company()
        other.entry("2026-03-05", d(till, 9_000_000), c(SALES, 9_000_000))

        fun invalid(vararg query: Pair<String, String>) =
            w.get("cash-flow", *query).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))

        invalid("toMonth" to "13").andExpect(jsonPath("$.params.param").value("toMonth"))
        invalid("fromMonth" to "0")
        invalid("fromMonth" to "5", "toMonth" to "3").andExpect(jsonPath("$.params.param").value("fromMonth"))
        invalid("year" to "1999")
        invalid("year" to "twenty")
        invalid("year" to "2026", "year" to "2025")
        invalid("month" to "3").andExpect(jsonPath("$.params.param").value("month"))

        val reader = client().also { it.signIn(TestUsers.createUser(w.tenant, "journal.read").email) }
        reader.get("/api/v1/reports/cash-flow", "year" to "2026").andExpect(status().isForbidden)

        val mine = w.statement(from = 3, to = 3)
        assertEquals(100_000L, amount(mine, "$.months[0].netChange"))
        assertEquals(1, read<List<Any>>(mine, "$.cashAccounts[?(@.code=='$till')]").size)
    }

    @Test
    fun `TC-FIN-011-10 the CSV and its export event`() {
        val w = company()
        w.map(SALES, w.rubro("COBROS", "Cobros previstos"))
        w.entry("2026-03-05", d(till, 100_000), c(SALES, 100_000))
        val csv = w.csv("cash-flow", "year" to "2026", "fromMonth" to "3", "toMonth" to "3").trim().split("\r\n")

        assertEquals("\"Estado de flujo de efectivo (método directo) · PRELIMINAR\"", csv[0])
        assertEquals("\"Mes\",\"Línea\",\"Actividad\",\"Rubro\",\"Entradas\",\"Salidas\",\"Neto\"", csv[1])
        assertTrue(
            csv.any { it.startsWith("\"2026-03\",\"Rubro\",\"Operación\",\"Cobros previstos\",1000.00,0.00,1000.00") },
            csv.toString(),
        )
        assertTrue(csv.any { it.startsWith("\"2026-03\",\"Saldo final\"") && it.endsWith("1000.00") }, csv.toString())
        assertEquals(1, w.exports().size)
        assertTrue(w.exports().single().contains("cash-flow"))
    }

    // ---- UC-FIN-012 -----------------------------------------------------------------------------------------------------

    private fun World.lines(vararg query: Pair<String, String>): String = json("cash-flow/lines", *query)

    @Test
    fun `TC-FIN-012-01 the entries behind a figure and its totals`() {
        val w = company()
        val collections = w.rubro("COBROS", "Cobros previstos")
        val payments = w.rubro("PAGOS", "Pagos a proveedores")
        w.map(SALES, collections)
        w.map(SUPPLIERS, payments)
        w.entry("2026-03-05", d(till, 100_000), c(SALES, 100_000))
        w.entry("2026-03-06", d(bank, 50_000), c(SALES, 50_000))
        w.entry("2026-03-07", d(SUPPLIERS, 30_000), c(till, 30_000))
        val statement = w.statement(from = 3, to = 3)
        val figure = JsonPath.parse(activity(month(statement, 3), "OPERACION")).jsonString()

        val inflow = w.lines("year" to "2026", "month" to "3", "bucket" to "OPERACION", "rubroId" to collections, "direction" to "IN")
        assertEquals(2L, amount(inflow, "$.totals.entries"))
        assertEquals(150_000L, amount(inflow, "$.totals.inflow"))
        assertEquals(0L, amount(inflow, "$.totals.outflow"))
        assertEquals(150_000L, amount(inflow, "$.totals.net"))
        assertEquals(first(figure, "$.rubros[?(@.code=='COBROS')].inflow"), amount(inflow, "$.totals.inflow"))
        assertEquals(listOf(true, true), read<List<Boolean>>(inflow, "$.items[*].counterparts[0].inBucket"))
        assertEquals(listOf(100_000L, 50_000L), (0..1).map { amount(inflow, "$.items[$it].amount") })
        assertEquals("COBROS", read<String>(inflow, "$.items[0].counterparts[0].rubro.code"))

        val outflow = w.lines("year" to "2026", "month" to "3", "bucket" to "OPERACION", "direction" to "OUT")
        assertEquals(1L, amount(outflow, "$.totals.entries"))
        assertEquals(30_000L, amount(outflow, "$.totals.outflow"))
        assertEquals(first(figure, "$.rubros[?(@.code=='PAGOS')].outflow"), amount(outflow, "$.totals.outflow"))
        assertEquals(-30_000L, amount(outflow, "$.items[0].cashAmount"))

        // The whole activity: its figure to the cent.
        val all = w.lines("year" to "2026", "month" to "3", "bucket" to "OPERACION")
        assertEquals(amount(figure, "$.inflow"), amount(all, "$.totals.inflow"))
        assertEquals(amount(figure, "$.outflow"), amount(all, "$.totals.outflow"))
        assertEquals(amount(figure, "$.net"), amount(all, "$.totals.net"))
        assertEquals(0, read<List<Any>>(w.lines("year" to "2026", "month" to "3", "bucket" to "INVERSION"), "$.items").size)
    }

    @Test
    fun `TC-FIN-012-02 the opening bucket lists the entry and its reversal each in its month`() {
        val w = company()
        val opening = w.entry("2026-02-10", d(till, 500_000), c(CAPITAL, 500_000), type = "AP")
        w.void(opening, reversalDate = "2026-03-05")
        w.entry("2026-02-12", d(till, 70_000), c(SALES, 70_000))

        val february = w.lines("year" to "2026", "month" to "2", "bucket" to "SALDOS_APERTURA")
        val march = w.lines("year" to "2026", "month" to "3", "bucket" to "SALDOS_APERTURA")
        assertEquals(listOf("AP"), read<List<String>>(february, "$.items[*].type"))
        assertEquals(listOf("RV"), read<List<String>>(march, "$.items[*].type"))
        assertEquals(500_000L, amount(february, "$.totals.inflow"))
        assertEquals(500_000L, amount(march, "$.totals.outflow"))
        assertEquals(opening.toString(), read<String>(february, "$.items[0].entryId"))
    }

    @Test
    fun `TC-FIN-012-03 the cash with no rubro, its unmapped line marked`() {
        val w = company()
        w.map(SALES, w.rubro("COBROS", "Cobros previstos"))
        w.entry("2026-03-05", d(till, 100_000), c(SALES, 100_000))
        w.entry("2026-03-06", d(SUPPLIERS, 30_000), c(till, 30_000))

        val body = w.lines("year" to "2026", "month" to "3", "bucket" to "SIN_CLASIFICAR")
        assertEquals(1, read<List<Any>>(body, "$.items").size)
        assertEquals(SUPPLIERS, read<String>(body, "$.items[0].counterparts[0].code"))
        assertTrue(read<Boolean>(body, "$.items[0].counterparts[0].inBucket"))
        assertEquals(null, read<Any?>(body, "$.items[0].counterparts[0].rubro"))
        val statement = w.statement(from = 3, to = 3)
        assertEquals(amount(statement, "$.months[0].unclassified.outflow"), amount(body, "$.totals.outflow"))
        assertEquals(amount(statement, "$.months[0].unclassified.inflow"), amount(body, "$.totals.inflow"))
    }

    @Test
    fun `TC-FIN-012-04 pages in date and posting order, a cursor of another query refused`() {
        val w = company()
        val posted =
            listOf("2026-03-02", "2026-03-02", "2026-03-04", "2026-03-04", "2026-03-09").map {
                w.entry(it, d(till, 10_000), c(SALES, 10_000)).toString()
            }
        val query = arrayOf("year" to "2026", "month" to "3", "bucket" to "SIN_CLASIFICAR")

        val seen = mutableListOf<String>()
        var cursor: String? = null
        var pages = 0
        do {
            val args =
                query.toMutableList().apply {
                    add("size" to "2")
                    cursor?.let { add("cursor" to it) }
                }
            val body = w.lines(*args.toTypedArray())
            seen += read<List<String>>(body, "$.items[*].entryId")
            assertEquals(5L, amount(body, "$.totals.entries"))
            cursor = if (read<Boolean>(body, "$.page.hasNext")) read<String>(body, "$.page.nextCursor") else null
            pages++
        } while (cursor != null)

        assertEquals(posted, seen)
        assertEquals(3, pages)

        val first = w.lines(*query, "size" to "2")
        val foreign = read<String>(first, "$.page.nextCursor")
        w
            .get("cash-flow/lines", "year" to "2026", "month" to "3", "bucket" to "OPERACION", "size" to "2", "cursor" to foreign)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("CURSOR_INVALID"))
        w
            .get("cash-flow/lines", *query, "cursor" to "no-es-un-cursor")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("CURSOR_INVALID"))
    }

    @Test
    fun `TC-FIN-012-05 invalid parameters`() {
        val w = company()
        val base = arrayOf("year" to "2026", "month" to "3", "bucket" to "OPERACION")

        fun invalid(
            param: String,
            vararg query: Pair<String, String>,
        ) = w
            .get("cash-flow/lines", *query)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
            .andExpect(jsonPath("$.params.param").value(param))

        invalid("bucket", "year" to "2026", "month" to "3", "bucket" to "OTRO")
        invalid("bucket", "year" to "2026", "month" to "3")
        invalid("year", "month" to "3", "bucket" to "OPERACION")
        invalid("month", "year" to "2026", "month" to "0", "bucket" to "OPERACION")
        invalid("rubroId", "year" to "2026", "month" to "3", "bucket" to "SIN_CLASIFICAR", "rubroId" to UUID.randomUUID().toString())
        invalid("rubroId", "year" to "2026", "month" to "3", "bucket" to "SALDOS_APERTURA", "rubroId" to UUID.randomUUID().toString())
        invalid("rubroId", *base, "rubroId" to "no-uuid")
        invalid("direction", *base, "direction" to "X")
        invalid("sort", *base, "sort" to "date")
        invalid("month", "year" to "2026", "month" to "3", "month" to "4", "bucket" to "OPERACION")
        w
            .get("cash-flow/lines", *base, "size" to "500")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("PAGE_SIZE_INVALID"))
        // A rubro that does not exist is a figure with nothing behind it, not an error.
        assertEquals(0, read<List<Any>>(w.lines(*base, "rubroId" to UUID.randomUUID().toString()), "$.items").size)
    }

    @Test
    fun `TC-FIN-012-07 permission and tenant`() {
        val w = company()
        w.entry("2026-03-05", d(till, 100_000), c(SALES, 100_000))
        val other = company()
        other.entry("2026-03-05", d(till, 9_000_000), c(SALES, 9_000_000))
        other.entry("2026-03-06", d(till, 8_000_000), c(SALES, 8_000_000))

        val reader = client().also { it.signIn(TestUsers.createUser(w.tenant, "journal.read").email) }
        reader
            .get("/api/v1/reports/cash-flow/lines", "year" to "2026", "month" to "3", "bucket" to "SIN_CLASIFICAR")
            .andExpect(status().isForbidden)

        val mine = w.lines("year" to "2026", "month" to "3", "bucket" to "SIN_CLASIFICAR")
        assertEquals(1, read<List<Any>>(mine, "$.items").size)
        assertEquals(100_000L, amount(mine, "$.totals.inflow"))
        assertFalse(mine.contains(other.tenant.toString()))
    }

    private companion object {
        val CashFlowActivityNames = listOf("OPERACION", "INVERSION", "FINANCIAMIENTO")
    }
}
