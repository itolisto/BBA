package com.bbacore.reporting.rep

import com.bbacore.integrations.api.SimulatedCertifier
import com.bbacore.reporting.rep.Dash.Companion.CAPITAL
import com.bbacore.reporting.rep.Dash.Companion.CASH
import com.bbacore.reporting.rep.Dash.Companion.COST
import com.bbacore.reporting.rep.Dash.Companion.DISCOUNT
import com.bbacore.reporting.rep.Dash.Companion.FINANCIAL
import com.bbacore.reporting.rep.Dash.Companion.INVENTORY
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
import org.junit.jupiter.api.Assertions.assertNotNull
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
 * UC-REP-003, the home page's key figures (BR-REP-006..008), against the reports and lists they repeat: UC-FIN-004 and UC-FIN-005 at
 * a month's end, a hand sum at a mid-month date, the agings (UC-SAL-006, UC-PAY-005) through `ReceivablesTotal` and `PayablesTotal`,
 * the stock list (UC-INV-006) and the inventory book (UC-INV-007). The clock is fixed in every test (a mid-month date by default).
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
    fun `TC-REP-003-02 the year's results equal the income statement, and a mid-month date adds the month's lines up to it`() {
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
        // This month: a sale on the 10th (counted at the 15th) and a cost on the 20th (not counted at the 15th).
        c.post("2026-11-10", CASH, SALES, 7_000)
        c.post("2026-11-20", COST, CASH, 3_000)
        val reader = c.client("report.read")

        val monthEnd = reader.dashboard("asOf" to "2026-10-31")
        val statement = reader.get("/api/v1/reports/income-statement", "from" to "2026-01", "to" to "2026-10").json()
        assertEquals(section(statement, "NET_SALES"), cents(monthEnd, "$.results.netSales"))
        assertEquals(section(statement, "COST_OF_SALES"), cents(monthEnd, "$.results.costOfSales"))
        assertEquals(section(statement, "OPERATING_EXPENSES"), cents(monthEnd, "$.results.operatingExpenses"))
        assertEquals(cents(statement, "$.result"), cents(monthEnd, "$.results.result"))
        assertEquals(480_000L, cents(monthEnd, "$.results.netSales"))
        assertEquals(220_000L, cents(monthEnd, "$.results.result"), "the voided expense counts and is undone (BR-FIN-001)")
        assertEquals("2026-01-01", JsonPath.read(monthEnd, "$.results.from"))
        assertEquals(bp(480_000 - 200_000, 480_000), cents(monthEnd, "$.results.grossMarginBp.value"))
        assertEquals(bp(220_000, 480_000), cents(monthEnd, "$.results.netMarginBp.value"))

        // The 15th by hand: October's end plus the sale of the 10th; the cost of the 20th left out.
        val mid = reader.dashboard("asOf" to "2026-11-15")
        assertEquals(487_000L, cents(mid, "$.results.netSales"))
        assertEquals(200_000L, cents(mid, "$.results.costOfSales"))
        assertEquals(227_000L, cents(mid, "$.results.result"))
        assertEquals(bp(487_000 - 200_000, 487_000), cents(mid, "$.results.grossMarginBp.value"))
        assertEquals("GOOD", JsonPath.read(mid, "$.results.grossMarginBp.level"))
        // At the month's end the cost of the 20th is in, as UC-FIN-004 for November says.
        val november = reader.get("/api/v1/reports/income-statement", "from" to "2026-01", "to" to "2026-11").json()
        assertEquals(cents(november, "$.result"), cents(reader.dashboard("asOf" to "2026-11-25"), "$.results.result"))
        assertEquals(224_000L, cents(november, "$.result"))
    }

    @Test
    fun `TC-REP-003-03 liquidity equals the balance sheet, last year carried and its result not in it`() {
        val c = company()
        c.post("2025-06-10", CASH, SALES, 100_000)
        c.post("2025-07-01", INVENTORY, SUPPLIERS, 30_000)
        c.post("2026-02-05", CASH, CAPITAL, 1_000_000)
        c.post("2026-06-01", INVENTORY, CASH, 10_000)
        c.post("2026-08-01", SALARIES, SUPPLIERS, 50_000)
        c.post("2026-11-05", CASH, SUPPLIERS, 1_000)
        val reader = c.client("report.read")

        val dash = reader.dashboard("asOf" to "2026-10-31")
        val sheet = reader.get("/api/v1/reports/balance-sheet", "asOf" to "2026-10", "level" to "3").json()
        val group = { key: String -> (JsonPath.read<List<Number>>(sheet, "$.groups[?(@.key=='$key')].amount").single()).toLong() }
        val row113 =
            (JsonPath.read<List<Number>>(sheet, "$.groups[?(@.key=='CURRENT_ASSETS')].rows[?(@.code=='113')].amount").single()).toLong()
        assertEquals(group("CURRENT_ASSETS"), cents(dash, "$.liquidity.currentAssets"))
        assertEquals(group("CURRENT_LIABILITIES"), cents(dash, "$.liquidity.currentLiabilities"))
        assertEquals(row113, cents(dash, "$.liquidity.inventories"))
        // Cash 1 000.00 of 2025 carried + 10 000.00 - 100.00, inventories 300.00 of 2025 + 100.00; owed 300.00 + 500.00; last year's
        // result in neither.
        assertEquals(1_130_000L, cents(dash, "$.liquidity.currentAssets"))
        assertEquals(40_000L, cents(dash, "$.liquidity.inventories"))
        assertEquals(80_000L, cents(dash, "$.liquidity.currentLiabilities"))
        assertEquals(bp(1_130_000, 80_000), cents(dash, "$.liquidity.currentRatio.value"))
        assertEquals(bp(1_090_000, 80_000), cents(dash, "$.liquidity.quickRatio.value"))
        // A mid-month date adds November's lines up to it.
        assertEquals(1_131_000L, cents(reader.dashboard(), "$.liquidity.currentAssets"))
        assertEquals(81_000L, cents(reader.dashboard(), "$.liquidity.currentLiabilities"))
    }

    @Test
    fun `TC-REP-003-04 basis points, empty figures and their levels`() {
        // A current ratio of exactly 1.20: GOOD.
        val exact = company()
        exact.post("2026-03-01", CASH, SUPPLIERS, 100_000)
        exact.post("2026-03-01", CASH, CAPITAL, 20_000)
        val a = exact.client("report.read").dashboard()
        assertEquals(12_000L, cents(a, "$.liquidity.currentRatio.value"))
        assertEquals("GOOD", JsonPath.read(a, "$.liquidity.currentRatio.level"))
        // 1.1999: WARNING.
        val below = company()
        below.post("2026-03-01", CASH, SUPPLIERS, 100_000)
        below.post("2026-03-01", CASH, CAPITAL, 19_990)
        val b = below.client("report.read").dashboard()
        assertEquals(11_999L, cents(b, "$.liquidity.currentRatio.value"))
        assertEquals("WARNING", JsonPath.read(b, "$.liquidity.currentRatio.level"))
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
        // Group 21 at 0: both ratios empty, the tile still present ("—", not hidden).
        assertEquals(mapOf("value" to null, "level" to null), JsonPath.read<Map<String, Any?>>(s, "$.liquidity.currentRatio"))
        assertEquals(mapOf("value" to null, "level" to null), JsonPath.read<Map<String, Any?>>(s, "$.liquidity.quickRatio"))
        assertNotNull(JsonPath.read<Map<String, Any?>>(s, "$.liquidity"))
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
    fun `TC-REP-003-05 each tile only for its reader, hidden as null and never as zero`() {
        val c = company()
        val tiles = listOf("results", "liquidity", "cashAndBanks", "receivables", "payables", "inventory")

        fun shown(vararg codes: String): List<String> {
            val body = c.client(*codes).dashboard()
            tiles.forEach { assertTrue(JsonPath.parse(body).read<Map<String, Any?>>("$").containsKey(it), "$it is always present") }
            return tiles.filter { JsonPath.read<Any?>(body, "$.$it") != null }
        }
        assertEquals(listOf("receivables"), shown(*Profiles.VENTAS_AUX))
        assertEquals(listOf("payables"), shown(*Profiles.COMPRAS_AUX), "stock.read without stock_cost.read")
        assertEquals(listOf("payables", "inventory"), shown(*Profiles.LOG_GER))
        assertEquals(listOf("results", "liquidity", "cashAndBanks", "receivables", "payables"), shown(*Profiles.TESORERIA))
        assertEquals(tiles, shown(*Profiles.FIN_GER))
        assertEquals(emptyList<String>(), shown("stock.read"))
        assertEquals(emptyList<String>(), shown())
    }

    @Test
    fun `TC-REP-003-06 cash and banks, every posting account under 111, only with bank-read and report-read`() {
        val c = company()
        c.bankAccount("111020101")
        c.bankAccount("111020102")
        c.bankAccount("111020101", active = false)
        c.post("2026-03-01", CASH, CAPITAL, 100_000)
        c.post("2026-03-02", "111020101", CAPITAL, 200_000)
        c.post("2026-03-03", "111020102", CAPITAL, 300_000)
        c.post("2026-11-10", "111020102", CAPITAL, 40_000)
        c.post("2026-03-04", "111010205", CAPITAL, 9_000)
        val posting = (c.query("SELECT count(*) AS n FROM account WHERE code LIKE '111%' AND role = 'POSTING'").single()["n"] as Number)
        val reader = c.client("bank.read", "report.read")
        val now = reader.dashboard()
        // Since slice 18b (F-1 b): every posting account under 111, the petty-cash account included, each once.
        assertEquals(649_000L, cents(now, "$.cashAndBanks.amount"), "the petty-cash account is in it")
        assertEquals(posting.toInt(), JsonPath.read<Int>(now, "$.cashAndBanks.accounts"))
        assertEquals(609_000L, cents(reader.dashboard("asOf" to "2026-11-09"), "$.cashAndBanks.amount"))

        // bank.read alone (user, 2026-11-30, L1: nothing widened): no tile, as the bank accounts screen shows it no balance.
        assertNull(JsonPath.read<Any?>(c.client("bank.read").dashboard(), "$.cashAndBanks"))
    }

    @Test
    fun `TC-REP-003-07 receivables and payables at today and at an earlier date`() {
        val c = company()
        val d = LocalDate.parse("2026-11-15")
        val earlier = LocalDate.parse("2026-11-13")
        val later = LocalDate.parse("2026-11-16")
        val first = c.sale(56_000, date = earlier)
        val second = c.sale(33_600, date = earlier)
        // A receipt dated before D and voided today, after D: the aging at D still subtracts it (BR-SAL-021).
        c.voidReceipt(c.receipt(first, 10_000, date = earlier))
        // Recorded on its date, by a recorder signed in then, as it happened that day.
        val back = clock.instant()
        clock.setTo(Instant.parse("2026-11-13T18:00:00Z"))
        try {
            c.invoice(22_400, date = earlier, by = c.client("supplier_invoice.read", "supplier_invoice.post", "supplier.read"))
        } finally {
            clock.setTo(back)
        }
        c.receipt(second, 20_000, date = later)
        c.invoice(11_200, date = later)
        val finance = c.client(*Profiles.FIN_GER)
        val logistics = c.client(*Profiles.LOG_GER)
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

        val before = finance.dashboard("asOf" to "$d")
        assertEquals(
            cents(lists.get("/api/v1/receivables", "asOf" to "$d").json(), "$.totals.total"),
            cents(before, "$.receivables.amount"),
        )
        assertEquals(cents(lists.get("/api/v1/payables", "asOf" to "$d").json(), "$.totals.total"), cents(before, "$.payables.amount"))
        assertEquals(79_600L, cents(before, "$.receivables.amount"), "the later receipt not subtracted, the later void not undone")
        assertEquals(22_400L, cents(before, "$.payables.amount"), "the later invoice not added")
        assertEquals("AGING", JsonPath.read(before, "$.receivables.source"))
        assertEquals("AGING", JsonPath.read(before, "$.payables.source"))

        assertEquals(33_600L, cents(logistics.dashboard(), "$.payables.amount"))
        assertNull(JsonPath.read<Any?>(logistics.dashboard("asOf" to "$d"), "$.payables"), "the aging's total needs payment.read")
    }

    @Test
    fun `TC-REP-003-08 the stock's value at today and at an earlier date`() {
        val c = company()
        val d = LocalDate.parse("2026-11-10")
        val a = c.product()
        val b = c.product()
        c.opening(a, 10_000, 100_000, LocalDate.parse("2026-11-02"))
        c.opening(b, 5_000, 60_000, LocalDate.parse("2026-11-05"), c.branch2)
        c.opening(a, 2_000, 30_000, LocalDate.parse("2026-11-12"))
        c.opening(b, 1_000, 15_000, LocalDate.parse("2026-11-14"))
        val reader = c.client("stock.read", "stock_cost.read", "product.read", "report.read")

        val now = reader.dashboard()
        val stock = reader.get("/api/v1/stock").json()
        assertEquals(cents(stock, "$.totalValue"), cents(now, "$.inventory.amount"))
        assertEquals(205_000L, cents(now, "$.inventory.amount"))
        val book = reader.get("/api/v1/inventory-book", "date" to "$d").json()
        assertEquals(cents(book, "$.totalValue"), cents(reader.dashboard("asOf" to "$d"), "$.inventory.amount"))
        assertEquals(160_000L, cents(reader.dashboard("asOf" to "$d"), "$.inventory.amount"))

        // The value before today is the inventory book's, so it needs report.read too (user, 2026-11-30); today's does not.
        val stock2 = c.client("stock.read", "stock_cost.read")
        assertEquals(205_000L, cents(stock2.dashboard(), "$.inventory.amount"))
        assertNull(JsonPath.read<Any?>(stock2.dashboard("asOf" to "$d"), "$.inventory"), "the inventory book's total needs report.read")
    }

    @Test
    fun `TC-REP-003-09 a year not opened`() {
        clock.setTo(Instant.parse("2026-03-10T18:00:00Z"))
        val tenant = TestTenants.create()
        val reader = signedIn(tenant, *Profiles.FIN_GER)
        val body = reader.dashboard()
        listOf("netSales", "costOfSales", "operatingExpenses", "result").forEach { assertEquals(0L, cents(body, "$.results.$it"), it) }
        listOf("currentAssets", "inventories", "currentLiabilities").forEach { assertEquals(0L, cents(body, "$.liquidity.$it"), it) }
        listOf("results.grossMarginBp", "results.netMarginBp", "liquidity.currentRatio", "liquidity.quickRatio").forEach {
            assertEquals(mapOf("value" to null, "level" to null), JsonPath.read<Map<String, Any?>>(body, "$.$it"), it)
        }
        assertEquals(0L, cents(body, "$.cashAndBanks.amount"))
        assertEquals(0L, cents(body, "$.receivables.amount"))
        assertEquals(0L, cents(body, "$.payables.amount"))
        assertEquals(0L, cents(body, "$.inventory.amount"))

        // A company with 2026's books and 2027 not opened: the result starts at 0, the balance-sheet groups and the cash carry 2026,
        // as the balance sheet does (UC-FIN-005, UC-FIN-001 A1).
        clock.setTo(Instant.parse("2027-03-10T18:00:00Z"))
        val carried = company()
        carried.post("2026-06-01", CASH, SUPPLIERS, 50_000)
        carried.post("2026-07-01", CASH, SALES, 30_000)
        val finance = carried.client(*Profiles.FIN_GER)
        val now = finance.dashboard()
        val sheet = finance.get("/api/v1/reports/balance-sheet", "asOf" to "2026-12", "level" to "3").json()
        val group = { key: String -> (JsonPath.read<List<Number>>(sheet, "$.groups[?(@.key=='$key')].amount").single()).toLong() }
        listOf("netSales", "result").forEach { assertEquals(0L, cents(now, "$.results.$it"), it) }
        assertEquals(group("CURRENT_ASSETS"), cents(now, "$.liquidity.currentAssets"))
        assertEquals(80_000L, cents(now, "$.liquidity.currentAssets"))
        assertEquals(group("CURRENT_LIABILITIES"), cents(now, "$.liquidity.currentLiabilities"))
        assertEquals(16_000L, cents(now, "$.liquidity.currentRatio.value"))
        assertEquals(80_000L, cents(now, "$.cashAndBanks.amount"))
    }

    @Test
    fun `TC-REP-003-10 invalid parameters`() {
        val c = company()
        val reader = c.client("report.read")
        for ((name, value) in listOf("asOf" to "2025-12-31", "asOf" to "2026-11-18", "asOf" to "2026-13-01", "asOf" to "x", "asOf" to "")) {
            reader
                .get(PATH, name to value)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value("asOf"))
        }
        reader
            .get(PATH, "sort" to "amount")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
            .andExpect(jsonPath("$.params.param").value("sort"))
        client().get(PATH).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"))
        assertEquals("2026-11-17", JsonPath.read(reader.dashboard(), "$.asOf"))
        assertEquals(true, JsonPath.read(reader.dashboard(), "$.preliminary"))
    }

    @Test
    fun `TC-REP-003-11 tenant isolation`() {
        val a = company()
        val b = company()
        listOf(a, b).forEachIndexed { i, c ->
            c.sale(11_200L * (i + 1), date = today())
            c.post("2026-03-01", CASH, SALES, 100_000L * (i + 1))
            c.bankAccount("111020102")
            c.post("2026-03-02", "111020102", CAPITAL, 10_000L * (i + 1))
            c.opening(c.product(), 1_000, 5_000L * (i + 1), LocalDate.parse("2026-11-02"))
            c.invoice(11_200L * (i + 1))
        }
        val reader = b.client(*Profiles.FIN_GER)
        val body = reader.dashboard()
        assertEquals(220_000L, cents(body, "$.results.netSales"), "B's entry and B's credit sale (base 200.00)")
        assertEquals(220_000L, cents(body, "$.cashAndBanks.amount"), "B's CASH account and bank account")
        val posting = (b.query("SELECT count(*) AS n FROM account WHERE code LIKE '111%' AND role = 'POSTING'").single()["n"] as Number)
        assertEquals(posting.toInt(), JsonPath.read<Int>(body, "$.cashAndBanks.accounts"), "B's chart's accounts under 111")
        assertEquals(10_000L, cents(body, "$.inventory.amount"))
        assertEquals(22_400L, cents(body, "$.payables.amount"))
        assertEquals(22_400L, cents(body, "$.receivables.amount"))
    }

    private companion object {
        const val PATH = "/api/v1/reports/dashboard"
    }
}
