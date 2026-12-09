package com.bbacore.reporting.rep

import com.bbacore.reporting.rep.Dash.Companion.CASH
import com.bbacore.reporting.rep.Dash.Companion.COST
import com.bbacore.reporting.rep.Dash.Companion.DISCOUNT
import com.bbacore.reporting.rep.Dash.Companion.FINANCIAL
import com.bbacore.reporting.rep.Dash.Companion.OTHER_INCOME
import com.bbacore.reporting.rep.Dash.Companion.SALARIES
import com.bbacore.reporting.rep.Dash.Companion.SALES
import com.bbacore.reporting.rep.Dash.Companion.SUPPLIERS
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * UC-REP-007, the results month by month (BR-REP-011), against the reports its figures repeat: UC-FIN-004 for each month alone and
 * for January to a month's end, and UC-REP-003's `results` at the same date. The entries are manual ones on the result accounts,
 * posted and voided through the ledger's API. The clock is fixed in every test (a mid-month date by default).
 */
class MonthlyResultsApiTest : AbstractApiTest() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    private fun today(): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    private fun company() = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)

    private fun TestClient.monthly(vararg query: Pair<String, String>): String = get(PATH, *query).json()

    private fun cents(
        json: String,
        path: String,
    ): Long = (JsonPath.read<Any>(json, path) as Number).toLong()

    private fun section(
        json: String,
        key: String,
    ): Long = (JsonPath.read<List<Number>>(json, "$.sections[?(@.key=='$key')].amount").single()).toLong()

    /** UC-FIN-004's figures under the names of UC-REP-007's fields. */
    private fun TestClient.statement(
        from: String,
        to: String,
    ): Map<String, Long> {
        val s = get("/api/v1/reports/income-statement", "from" to from, "to" to to).json()
        return mapOf(
            "netSales" to section(s, "NET_SALES"),
            "costOfSales" to section(s, "COST_OF_SALES"),
            "operatingExpenses" to section(s, "OPERATING_EXPENSES"),
            "otherIncome" to section(s, "OTHER_INCOME"),
            "financial" to section(s, "FINANCIAL_INCOME") - section(s, "FINANCIAL_EXPENSES"),
            "result" to cents(s, "$.result"),
        )
    }

    private fun figures(
        json: String,
        path: String,
    ): Map<String, Long> = FIELDS.associateWith { cents(json, "$path.$it") }

    private fun months(json: String): List<String> = JsonPath.read(json, "$.months[*].month")

    @Test
    fun `TC-REP-007-01 the months add up to the income statement`() {
        val c = company()
        c.post("2025-06-10", CASH, SALES, 100_000)
        c.post("2026-01-05", CASH, SALES, 500_000)
        c.post("2026-01-06", DISCOUNT, CASH, 20_000)
        c.post("2026-01-07", COST, CASH, 200_000)
        c.post("2026-02-05", SALARIES, SUPPLIERS, 80_000)
        c.post("2026-02-06", FINANCIAL, CASH, 10_000)
        c.post("2026-02-07", CASH, FINANCIAL_INCOME, 4_000)
        c.post("2026-04-06", CASH, OTHER_INCOME, 30_000)
        c.post("2026-04-08", CASH, SALES, 70_000)
        val reader = c.client("report.read")

        val body = reader.monthly("asOf" to "2026-04-30")
        assertEquals(listOf("2026-01", "2026-02", "2026-03", "2026-04"), months(body))
        assertEquals(FIELDS.associateWith { 0L }, figures(body, "$.months[2]"), "nothing in March")
        val year = reader.statement("2026-01", "2026-04")
        assertEquals(year, figures(body, "$.totals"), "the totals are UC-FIN-004 for January to April")
        FIELDS.forEach { field ->
            assertEquals(year.getValue(field), (0..3).sumOf { cents(body, "$.months[$it].$field") }, "the months' sum of $field")
        }
        (1..4).forEach { m ->
            val month = "2026-%02d".format(m)
            assertEquals(reader.statement(month, month), figures(body, "$.months[${m - 1}]"), "$month alone")
            val f = figures(body, "$.months[${m - 1}]")
            assertEquals(
                f.getValue("netSales") - f.getValue("costOfSales") - f.getValue("operatingExpenses") + f.getValue("otherIncome") +
                    f.getValue("financial"),
                f.getValue("result"),
                "$month: the parts add up to the result",
            )
        }
        assertEquals(480_000L, cents(body, "$.months[0].netSales"), "the discount less, last year's sale not in it (BR-FIN-007)")
        assertEquals(-6_000L, cents(body, "$.months[1].financial"))
        assertEquals(30_000L, cents(body, "$.months[3].otherIncome"))
        assertEquals(550_000L, cents(body, "$.totals.netSales"))
        assertEquals("2026-01-01", JsonPath.read(body, "$.totals.from"))
        assertEquals("2026-04-30", JsonPath.read(body, "$.totals.to"))
        assertEquals(listOf("2026-01-01", "2026-02-01", "2026-03-01", "2026-04-01"), JsonPath.read<List<String>>(body, "$.months[*].from"))
        assertEquals(listOf("2026-01-31", "2026-02-28", "2026-03-31", "2026-04-30"), JsonPath.read<List<String>>(body, "$.months[*].to"))
        assertEquals(2026, JsonPath.read<Int>(body, "$.year"))
        assertEquals(true, JsonPath.read(body, "$.preliminary"))
    }

    @Test
    fun `TC-REP-007-02 the months add up to the home page's year`() {
        clock.setTo(Instant.parse("2026-11-25T18:00:00Z"))
        val c = company()
        c.post("2025-06-10", CASH, SALES, 100_000)
        c.post("2026-01-05", CASH, SALES, 500_000)
        c.post("2026-01-06", DISCOUNT, CASH, 20_000)
        c.post("2026-03-07", COST, CASH, 200_000)
        c.post("2026-04-05", SALARIES, SUPPLIERS, 80_000)
        c.post("2026-05-06", CASH, OTHER_INCOME, 30_000)
        c.post("2026-06-05", FINANCIAL, CASH, 10_000)
        c.post("2026-11-03", CASH, SALES, 7_000)
        c.post("2026-11-20", COST, CASH, 3_000)
        val reader = c.client("report.read")

        // Inicio's range is the year to today (BR-REP-024): the months to today add up to it.
        val body = reader.monthly("asOf" to "2026-11-25")
        val home = reader.get("/api/v1/reports/dashboard").json()
        listOf("netSales", "costOfSales", "operatingExpenses", "result").forEach {
            assertEquals(cents(home, "$.results.$it"), cents(body, "$.totals.$it"), it)
        }
        assertEquals(487_000L, cents(body, "$.totals.netSales"), "the 3rd's sale in")
        assertEquals(203_000L, cents(body, "$.totals.costOfSales"), "the 20th's cost in at the 25th")
        assertEquals("2026-01-01", JsonPath.read(body, "$.totals.from"))
        assertEquals(JsonPath.read<String>(home, "$.from"), JsonPath.read(body, "$.totals.from"))
        assertEquals(11, months(body).size)
    }

    @Test
    fun `TC-REP-007-03 the last month cut at the date`() {
        clock.setTo(Instant.parse("2026-03-20T18:00:00Z"))
        val c = company()
        c.post("2026-02-10", CASH, SALES, 1_000)
        c.post("2026-03-10", CASH, SALES, 10_000)
        c.post("2026-03-15", CASH, SALES, 20_000)
        c.post("2026-03-16", CASH, SALES, 40_000)
        val reader = c.client("report.read")

        val at15 = reader.monthly("asOf" to "2026-03-15")
        assertEquals(listOf("2026-01", "2026-02", "2026-03"), months(at15))
        assertEquals("2026-03-15", JsonPath.read(at15, "$.months[2].to"))
        assertEquals(30_000L, cents(at15, "$.months[2].netSales"), "the 10th's and the 15th's, not the 16th's")
        assertEquals("2026-03-15", JsonPath.read(at15, "$.asOf"))
        assertEquals("2026-03-15", JsonPath.read(at15, "$.totals.to"))

        val now = reader.monthly()
        assertEquals("2026-03-20", JsonPath.read(now, "$.asOf"))
        assertEquals("2026-03-20", JsonPath.read(now, "$.months[2].to"))
        assertEquals(70_000L, cents(now, "$.months[2].netSales"), "the 16th's counted at today")

        val february = reader.monthly("asOf" to "2026-02-28")
        assertEquals(listOf("2026-01", "2026-02"), months(february))
        assertEquals("2026-02-28", JsonPath.read(february, "$.months[1].to"))
        assertEquals(1_000L, cents(february, "$.months[1].netSales"))
        assertEquals(1_000L, cents(february, "$.totals.netSales"))
    }

    @Test
    fun `TC-REP-007-04 a month below zero`() {
        val c = company()
        c.post("2026-01-05", CASH, SALES, 100_000)
        c.post("2026-02-03", CASH, SALES, 1_000)
        c.post("2026-02-04", DISCOUNT, CASH, 5_000)
        c.post("2026-02-05", SALARIES, CASH, 30_000)
        val reader = c.client("report.read")

        val body = reader.get(PATH, "asOf" to "2026-02-28").andExpect(jsonPath("$.months[1].netSales").isNumber).json()
        assertEquals(-4_000L, cents(body, "$.months[1].netSales"))
        assertEquals(-34_000L, cents(body, "$.months[1].result"))
        assertTrue(cents(body, "$.months[1].result") < 0)
        assertEquals(reader.statement("2026-01", "2026-02"), figures(body, "$.totals"))
        assertEquals(reader.statement("2026-02", "2026-02"), figures(body, "$.months[1]"))
        assertTrue(Regex("\"netSales\":-4000,").containsMatchIn(body), body)
        assertTrue(Regex("\"result\":-34000[,}]").containsMatchIn(body), body)
        assertTrue(!Regex("\\d\\.\\d").containsMatchIn(body), "integers on the wire: $body")
    }

    @Test
    fun `TC-REP-007-05 a void and its reversal`() {
        // Voided in February, the reversal on the entry's own date (UC-JRN-004); read at February's last day, so both months are
        // whole and come from their stored balances (C-001), not from a month's lines.
        clock.setTo(Instant.parse("2026-02-28T18:00:00Z"))
        val c = company()
        val voided = c.post("2026-01-20", SALARIES, CASH, 50_000)
        c.post("2026-02-10", SALARIES, CASH, 12_000)
        c.void(voided)
        val reader = c.client("report.read")

        val body = reader.monthly("asOf" to "2026-02-28")
        assertEquals(listOf("2026-01", "2026-02"), months(body))
        assertEquals("2026-02-28", JsonPath.read(body, "$.months[1].to"))
        assertEquals(0L, cents(body, "$.months[0].operatingExpenses"), "the voided entry and its reversal net to zero in January")
        assertEquals(reader.statement("2026-01", "2026-01"), figures(body, "$.months[0]"))
        assertEquals(12_000L, cents(body, "$.months[1].operatingExpenses"), "February holds only its own expense")
        assertEquals(reader.statement("2026-02", "2026-02"), figures(body, "$.months[1]"))
        assertEquals(reader.statement("2026-01", "2026-02"), figures(body, "$.totals"))
        assertEquals(-12_000L, cents(body, "$.totals.result"))
    }

    @Test
    fun `TC-REP-007-06 a year not opened`() {
        clock.setTo(Instant.parse("2026-03-10T18:00:00Z"))
        val empty = signedIn(TestTenants.create(), "report.read").monthly()
        assertEquals(listOf("2026-01", "2026-02", "2026-03"), months(empty))
        (0..2).forEach { assertEquals(FIELDS.associateWith { 0L }, figures(empty, "$.months[$it]")) }
        assertEquals(FIELDS.associateWith { 0L }, figures(empty, "$.totals"))

        // A company with 2026's books and 2027 not opened: every month of 2027 at zero, 2026's figures in none.
        clock.setTo(Instant.parse("2027-03-10T18:00:00Z"))
        val carried = company()
        carried.post("2026-01-10", CASH, SALES, 30_000)
        carried.post("2026-03-05", SALARIES, CASH, 10_000)
        carried.post("2026-06-01", CASH, SUPPLIERS, 50_000)
        val body = carried.client("report.read").monthly()
        assertEquals(2027, JsonPath.read<Int>(body, "$.year"))
        assertEquals(listOf("2027-01", "2027-02", "2027-03"), months(body))
        (0..2).forEach { assertEquals(FIELDS.associateWith { 0L }, figures(body, "$.months[$it]")) }
        assertEquals(FIELDS.associateWith { 0L }, figures(body, "$.totals"))
        assertEquals("2027-03-10", JsonPath.read(body, "$.totals.to"))
    }

    @Test
    fun `TC-REP-007-07 invalid parameters`() {
        val reader = company().client("report.read")
        val cases =
            listOf(
                ("asOf" to "2026-11-18") to "asOf",
                ("asOf" to "2025-12-31") to "asOf",
                ("asOf" to "2026-13-01") to "asOf",
                ("asOf" to "x") to "asOf",
                ("year" to "2026") to "year",
                ("sort" to "month") to "sort",
            )
        for ((query, param) in cases) {
            reader
                .get(PATH, query)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value(param))
        }
    }

    @Test
    fun `TC-REP-007-08 permission and session`() {
        val c = company()
        val holders = mapOf("ADMIN" to Profiles.ADMIN, "CONTADOR" to Profiles.CONTADOR, "TESORERIA" to Profiles.TESORERIA)
        val more = mapOf("FIN_GER" to Profiles.FIN_GER, "AUDITOR" to Profiles.AUDITOR)
        (holders + more).forEach { (profile, codes) ->
            assertEquals(
                200,
                c
                    .client(*codes)
                    .get(PATH)
                    .andReturn()
                    .response.status,
                profile,
            )
        }
        val others =
            mapOf(
                "VENTAS_AUX" to Profiles.VENTAS_AUX,
                "VENTAS_REV" to VENTAS_REV,
                "COM_GER" to COM_GER,
                "CAJERO" to Profiles.CAJERO,
                "COMPRAS_AUX" to Profiles.COMPRAS_AUX,
                "COMPRAS_REV" to Profiles.COMPRAS_REV,
                "LOG_GER" to Profiles.LOG_GER,
                "no permission" to emptyArray(),
            )
        others.forEach { (profile, codes) ->
            val response =
                c
                    .client(*codes)
                    .get(PATH)
                    .andReturn()
                    .response
            assertEquals(403, response.status, profile)
            assertEquals("AUTH_FORBIDDEN", JsonPath.read(response.contentAsString, "$.code"), profile)
            assertEquals("report.read", JsonPath.read(response.contentAsString, "$.params.permission"), profile)
        }
        // Exactly the holders of the home page's results tile (TC-REP-003-05).
        (holders + more + others).forEach { (profile, codes) ->
            val tile = JsonPath.read<Any?>(c.client(*codes).get("/api/v1/reports/dashboard").json(), "$.results") != null
            assertEquals(profile in holders || profile in more, tile, profile)
        }
        client().get(PATH).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"))
    }

    @Test
    fun `TC-REP-007-09 tenant isolation`() {
        val a = company()
        val b = company()
        a.post("2026-01-05", CASH, SALES, 700_000)
        a.post("2026-02-05", SALARIES, CASH, 90_000)
        a.post("2026-11-05", COST, CASH, 50_000)
        b.post("2026-01-06", CASH, SALES, 200_000)
        b.post("2026-02-06", SALARIES, CASH, 30_000)
        b.post("2026-11-06", COST, CASH, 10_000)
        val reader = b.client("report.read")
        val body = reader.monthly()
        assertEquals(200_000L, cents(body, "$.months[0].netSales"))
        assertEquals(30_000L, cents(body, "$.months[1].operatingExpenses"))
        assertEquals(10_000L, cents(body, "$.months[10].costOfSales"))
        assertEquals(160_000L, cents(body, "$.totals.result"))
        (2..9).forEach { assertEquals(FIELDS.associateWith { 0L }, figures(body, "$.months[$it]"), "month ${it + 1}") }
        assertEquals(reader.statement("2026-10", "2026-10"), figures(body, "$.months[9]"))
    }

    private companion object {
        const val PATH = "/api/v1/reports/monthly-results"
        val FIELDS = listOf("netSales", "costOfSales", "operatingExpenses", "otherIncome", "financial", "result")

        /** Financial income, under 6130102 (BR-FIN-004). */
        const val FINANCIAL_INCOME = "613010201"

        /** The two seeded sales profiles `Profiles` does not list (PERMISSIONS.md, "Seeded profiles"), every code. */
        val VENTAS_REV = arrayOf("customer.read", "customer.review", "sale.read", "sale.review")
        val COM_GER = arrayOf("customer.read", "customer.approve", "customer.block", "sale.read", "sale.approve")
    }
}
