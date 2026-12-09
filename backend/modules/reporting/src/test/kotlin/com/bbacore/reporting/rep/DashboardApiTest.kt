package com.bbacore.reporting.rep

import com.bbacore.integrations.api.SimulatedCertifier
import com.bbacore.reporting.rep.Dash.Companion.CAPITAL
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
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * UC-REP-003, "Inicio ejecutivo" over the board's period (BR-REP-024, BR-REP-006..008, slice 18b stage 3), against the reports and
 * lists it repeats: UC-FIN-004 over the year to today and over a month, a hand sum at a mid-month date, the agings (UC-SAL-006,
 * UC-PAY-005) through `ReceivablesTotal` and `PayablesTotal`. The liquidity, the cash and the stock's value left Inicio for the
 * boards (UC-REP-008, UC-REP-009). The clock is fixed in every test (a mid-month date by default).
 */
class DashboardApiTest : AbstractApiTest() {
    @Autowired private lateinit var certifier: SimulatedCertifier

    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    @BeforeEach
    @AfterEach
    fun resetCertifier() {
        certifier.reset()
    }

    private fun today(): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    private fun company() = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)

    private fun TestClient.dashboard(vararg query: Pair<String, String>): String = get(PATH, *query).json()

    private fun cents(
        json: String,
        path: String,
    ): Long = (JsonPath.read<Any>(json, path) as Number).toLong()

    private fun section(
        json: String,
        key: String,
    ): Long = (JsonPath.read<List<Number>>(json, "$.sections[?(@.key=='$key')].amount").single()).toLong()

    private fun bp(
        numerator: Long,
        denominator: Long,
    ): Long = BigDecimal(numerator).multiply(BigDecimal(10_000)).divide(BigDecimal(denominator), 0, RoundingMode.HALF_UP).toLong()

    @Test
    fun `TC-REP-003-02 the results equal the income statement over the year to today and over a month, cut at today`() {
        clock.setTo(Instant.parse("2026-11-25T18:00:00Z"))
        val c = company()
        // Last year (not in this year's results), then this year's sales, discount, cost, expense, financial expense, other income.
        c.post("2025-06-10", CASH, SALES, 100_000)
        c.post("2026-03-05", CASH, SALES, 500_000)
        c.post("2026-03-06", DISCOUNT, CASH, 20_000)
        c.post("2026-03-07", COST, CASH, 200_000)
        c.post("2026-04-05", SALARIES, SUPPLIERS, 80_000)
        c.post("2026-04-06", CASH, OTHER_INCOME, 30_000)
        c.post("2026-05-05", FINANCIAL, CASH, 10_000)
        c.void(c.post("2026-09-05", SALARIES, CASH, 5_000))
        // This month: a sale on the 10th and a cost on the 20th, both before the 25th.
        c.post("2026-11-10", CASH, SALES, 7_000)
        c.post("2026-11-20", COST, CASH, 3_000)
        val reader = c.client("report.read")

        val year = reader.dashboard()
        assertEquals(2026, JsonPath.read<Int>(year, "$.year"))
        assertNull(JsonPath.read<Any?>(year, "$.month"))
        assertEquals("2026-01-01", JsonPath.read(year, "$.from"))
        assertEquals("2026-11-25", JsonPath.read(year, "$.to"))
        val statement = reader.get("/api/v1/reports/income-statement", "from" to "2026-01", "to" to "2026-11").json()
        assertEquals(section(statement, "NET_SALES"), cents(year, "$.results.netSales"))
        assertEquals(section(statement, "COST_OF_SALES"), cents(year, "$.results.costOfSales"))
        assertEquals(section(statement, "OPERATING_EXPENSES"), cents(year, "$.results.operatingExpenses"))
        assertEquals(section(statement, "OPERATING_RESULT"), cents(year, "$.results.operatingResult"))
        assertEquals(cents(statement, "$.result"), cents(year, "$.results.result"))
        assertEquals(487_000L, cents(year, "$.results.netSales"))
        assertEquals(224_000L, cents(year, "$.results.result"), "the voided expense counts and is undone (BR-FIN-001)")
        assertEquals(bp(487_000 - 203_000, 487_000), cents(year, "$.results.grossMarginBp.value"))
        assertEquals(bp(224_000, 487_000), cents(year, "$.results.netMarginBp.value"))
        assertEquals(cents(year, "$.results.netSales"), cents(year, "$.byLine.total.netSales"), "the table by business line adds up")

        // A month chosen: its own results (BR-REP-024), the same as the income statement of that month.
        val march = reader.dashboard("year" to "2026", "month" to "3")
        val statementMarch = reader.get("/api/v1/reports/income-statement", "from" to "2026-03", "to" to "2026-03").json()
        assertEquals("2026-03-01", JsonPath.read(march, "$.from"))
        assertEquals("2026-03-31", JsonPath.read(march, "$.to"))
        assertEquals(480_000L, cents(march, "$.results.netSales"))
        assertEquals(section(statementMarch, "NET_SALES"), cents(march, "$.results.netSales"))
        assertEquals(cents(statementMarch, "$.result"), cents(march, "$.results.result"))
        assertEquals(bp(480_000 - 200_000, 480_000), cents(march, "$.results.grossMarginBp.value"))

        // The current month is cut at today; at the 15th the cost of the 20th is not in (a mid-month hand sum).
        clock.setTo(Instant.parse("2026-11-15T18:00:00Z"))
        val mid = reader.dashboard()
        assertEquals("2026-11-15", JsonPath.read(mid, "$.to"))
        assertEquals(487_000L, cents(mid, "$.results.netSales"))
        assertEquals(200_000L, cents(mid, "$.results.costOfSales"))
        assertEquals(227_000L, cents(mid, "$.results.result"))
        assertEquals("GOOD", JsonPath.read(mid, "$.results.grossMarginBp.level"))
        val november = reader.dashboard("year" to "2026", "month" to "11")
        assertEquals(7_000L, cents(november, "$.results.netSales"))
        assertEquals(7_000L, cents(november, "$.results.result"), "the cost of the 20th is after today")
    }

    @Test
    fun `TC-REP-003-03 the year's results do not carry last year and a year not yet reached is refused`() {
        val c = company()
        c.post("2025-06-10", CASH, SALES, 100_000)
        c.post("2026-02-05", CASH, CAPITAL, 1_000_000)
        val reader = c.client("report.read")
        val body = reader.dashboard()
        assertEquals(0L, cents(body, "$.results.netSales"), "2025's sale is in no 2026 result")
        reader
            .get(PATH, "year" to "2027")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.params.param").value("year"))
    }

    @Test
    fun `TC-REP-003-04 basis points, empty figures and their levels`() {
        // Net sales of 3 cents with a gross profit of 2: 6 666.67 rounds half away from zero to 6 667; integers on the wire.
        val small = company()
        small.post("2026-03-01", CASH, SALES, 3)
        small.post("2026-03-02", COST, CASH, 1)
        val s =
            small
                .client("report.read")
                .get(PATH)
                .andExpect(jsonPath("$.results.grossMarginBp.value").isNumber)
                .json()
        assertEquals(6_667L, cents(s, "$.results.grossMarginBp.value"))
        assertTrue(Regex("\"grossMarginBp\":\\{\"value\":6667,").containsMatchIn(s), s)
        // Net returns above sales: net sales below 0, both margins empty.
        val returns = company()
        returns.post("2026-03-01", CASH, SALES, 1_000)
        returns.post("2026-03-02", DISCOUNT, CASH, 5_000)
        val r = returns.client("report.read").dashboard()
        assertEquals(-4_000L, cents(r, "$.results.netSales"))
        assertEquals(mapOf("value" to null, "level" to null), JsonPath.read<Map<String, Any?>>(r, "$.results.grossMarginBp"))
        assertEquals(mapOf("value" to null, "level" to null), JsonPath.read<Map<String, Any?>>(r, "$.results.netMarginBp"))
    }

    @Test
    fun `TC-REP-003-05 each part only for its reader, hidden as null and never as zero`() {
        val c = company()
        val parts = listOf("results", "receivables", "payables", "byLine")

        fun shown(vararg codes: String): List<String> {
            val body = c.client(*codes).dashboard()
            parts.forEach { assertTrue(JsonPath.parse(body).read<Map<String, Any?>>("$").containsKey(it), "$it is always present") }
            return parts.filter { JsonPath.read<Any?>(body, "$.$it") != null }
        }
        assertEquals(listOf("receivables"), shown(*Profiles.VENTAS_AUX))
        assertEquals(listOf("payables"), shown(*Profiles.COMPRAS_AUX), "stock.read without stock_cost.read")
        assertEquals(listOf("payables"), shown(*Profiles.LOG_GER), "the stock's value left Inicio")
        assertEquals(parts, shown(*Profiles.TESORERIA))
        assertEquals(parts, shown(*Profiles.FIN_GER))
        assertEquals(emptyList<String>(), shown("stock.read"))
        assertEquals(emptyList<String>(), shown())
    }

    @Test
    fun `TC-REP-003-07 receivables and payables at today and at the end of an earlier month`() {
        // Early in November, so that the documents of the last days of October are a couple of days old, as the sale and the invoice allow.
        clock.setTo(Instant.parse("2026-11-03T18:00:00Z"))
        val c = company()
        val d = LocalDate.parse("2026-10-31")
        val earlier = LocalDate.parse("2026-10-30")
        val later = LocalDate.parse("2026-11-02")
        val first = c.sale(56_000, date = earlier)
        val second = c.sale(33_600, date = earlier)
        // A receipt dated before D and voided today, after D: the aging at D still subtracts it (BR-SAL-021).
        c.voidReceipt(c.receipt(first, 10_000, date = earlier))
        // Recorded on its date, by a recorder signed in then, as it happened that day.
        val back = clock.instant()
        clock.setTo(Instant.parse("2026-10-30T18:00:00Z"))
        try {
            c.invoice(22_400, date = earlier, by = c.client("supplier_invoice.read", "supplier_invoice.post", "supplier.read"))
        } finally {
            clock.setTo(back)
        }
        c.receipt(second, 20_000, date = later)
        c.invoice(11_200, date = later)
        val finance = c.client(*Profiles.FIN_GER)
        val lists = c.client("sale.read", "receipt.read", "customer.read", "supplier_invoice.read", "payment.read", "supplier.read")

        val now = finance.dashboard()
        val receivablesToday = lists.get("/api/v1/receivables").json()
        val payablesToday = lists.get("/api/v1/payables").json()
        assertEquals(cents(receivablesToday, "$.totals.total"), cents(now, "$.receivables.amount"))
        assertEquals(cents(payablesToday, "$.totals.total"), cents(now, "$.payables.amount"))
        assertEquals(69_600L, cents(now, "$.receivables.amount"))
        assertEquals(33_600L, cents(now, "$.payables.amount"))
        assertEquals("STORED", JsonPath.read(now, "$.receivables.source"))
        assertEquals("STORED", JsonPath.read(now, "$.payables.source"))

        val before = finance.dashboard("year" to "2026", "month" to "10")
        assertEquals("$d", JsonPath.read(before, "$.to"))
        assertEquals(
            cents(lists.get("/api/v1/receivables", "asOf" to "$d").json(), "$.totals.total"),
            cents(before, "$.receivables.amount"),
        )
        assertEquals(cents(lists.get("/api/v1/payables", "asOf" to "$d").json(), "$.totals.total"), cents(before, "$.payables.amount"))
        assertEquals(79_600L, cents(before, "$.receivables.amount"), "the later receipt not subtracted, the later void not undone")
        assertEquals(22_400L, cents(before, "$.payables.amount"), "the later invoice not added")
        assertEquals("AGING", JsonPath.read(before, "$.receivables.source"))
        assertEquals("AGING", JsonPath.read(before, "$.payables.source"))

        val logistics = c.client(*Profiles.LOG_GER)
        assertEquals(33_600L, cents(logistics.dashboard(), "$.payables.amount"))
        assertNull(
            JsonPath.read<Any?>(logistics.dashboard("year" to "2026", "month" to "10"), "$.payables"),
            "the aging's total needs payment.read",
        )
    }

    @Test
    fun `TC-REP-003-09 a year not opened`() {
        clock.setTo(Instant.parse("2026-03-10T18:00:00Z"))
        val tenant = TestTenants.create()
        val reader = signedIn(tenant, *Profiles.FIN_GER)
        val body = reader.dashboard()
        listOf("netSales", "costOfSales", "operatingExpenses", "result").forEach { assertEquals(0L, cents(body, "$.results.$it"), it) }
        listOf("results.grossMarginBp", "results.netMarginBp").forEach {
            assertEquals(mapOf("value" to null, "level" to null), JsonPath.read<Map<String, Any?>>(body, "$.$it"), it)
        }
        assertEquals(0L, cents(body, "$.receivables.amount"))
        assertEquals(0L, cents(body, "$.payables.amount"))
        assertEquals(0L, cents(body, "$.byLine.total.netSales"))

        // A company with 2026's books and 2027 not opened: the year's results start at 0 (UC-FIN-004, UC-FIN-001 A1).
        clock.setTo(Instant.parse("2027-03-10T18:00:00Z"))
        val carried = company()
        carried.post("2026-06-01", CASH, SUPPLIERS, 50_000)
        carried.post("2026-07-01", CASH, SALES, 30_000)
        val now = carried.client(*Profiles.FIN_GER).dashboard()
        listOf("netSales", "result").forEach { assertEquals(0L, cents(now, "$.results.$it"), it) }
    }

    @Test
    fun `TC-REP-003-10 invalid parameters`() {
        val c = company()
        val reader = c.client("report.read")
        val invalid =
            listOf(
                "year" to "2025",
                "year" to "2027",
                "year" to "x",
                "year" to "",
                "month" to "0",
                "month" to "13",
                "month" to "x",
                "month" to "12",
                "asOf" to "2026-11-10",
                "sort" to "amount",
            )
        for ((name, value) in invalid) {
            reader
                .get(PATH, name to value)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value(name))
        }
        client().get(PATH).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"))
        assertEquals("2026-11-17", JsonPath.read(reader.dashboard(), "$.to"))
        assertEquals(true, JsonPath.read(reader.dashboard(), "$.preliminary"))
    }

    @Test
    fun `TC-REP-003-11 tenant isolation`() {
        val a = company()
        val b = company()
        listOf(a, b).forEachIndexed { i, c ->
            c.sale(11_200L * (i + 1), date = today())
            c.post("2026-03-01", CASH, SALES, 100_000L * (i + 1))
            c.invoice(11_200L * (i + 1))
        }
        val reader = b.client(*Profiles.FIN_GER)
        val body = reader.dashboard()
        assertEquals(220_000L, cents(body, "$.results.netSales"), "B's entry and B's credit sale (base 200.00)")
        assertEquals(220_000L, cents(body, "$.byLine.total.netSales"))
        assertEquals(22_400L, cents(body, "$.payables.amount"))
        assertEquals(22_400L, cents(body, "$.receivables.amount"))
    }

    private companion object {
        const val PATH = "/api/v1/reports/dashboard"
    }
}
