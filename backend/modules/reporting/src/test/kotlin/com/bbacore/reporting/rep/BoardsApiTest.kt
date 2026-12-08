package com.bbacore.reporting.rep

import com.bbacore.integrations.api.SimulatedCertifier
import com.bbacore.integrations.api.SimulatedMode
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
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * UC-REP-008 "Panel de control" and UC-REP-009 "Gerencia" (slice 18b; BR-REP-012, BR-REP-013, BR-REP-024, BR-REP-006..008), against
 * the reports they repeat: UC-FIN-004 and UC-FIN-005, UC-REP-007's months, UC-REP-018's matrix and UC-REP-003's sources. The clock
 * is at 2026-11-17 in Guatemala.
 */
class BoardsApiTest : AbstractApiTest() {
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

    private fun cents(
        json: String,
        path: String,
    ): Long = (JsonPath.read<Any>(json, path) as Number).toLong()

    private fun TestClient.panel(vararg query: Pair<String, String>): String = get(PANEL, *query).json()

    private fun TestClient.management(vararg query: Pair<String, String>): String = get(MANAGEMENT, *query).json()

    private fun section(
        statement: String,
        key: String,
    ): Long = JsonPath.read<List<Number>>(statement, "$.sections[?(@.key=='$key')].amount").single().toLong()

    /** Sales, a discount, costs, expenses, a financial item and other income in 2025 and 2026, all by journal entry. */
    private fun Dash.books() {
        post("2025-06-10", CASH, SALES, 100_000)
        post("2025-07-10", SALARIES, CASH, 40_000)
        post("2026-02-05", CASH, CAPITAL, 1_000_000)
        post("2026-03-05", CASH, SALES, 500_000)
        post("2026-03-06", DISCOUNT, CASH, 20_000)
        post("2026-03-07", COST, CASH, 200_000)
        post("2026-04-05", SALARIES, SUPPLIERS, 80_000)
        post("2026-04-06", CASH, OTHER_INCOME, 30_000)
        post("2026-05-05", FINANCIAL, CASH, 10_000)
        post("2026-10-05", CASH, SALES, 60_000)
        post("2026-10-06", COST, CASH, 25_000)
        post("2026-11-10", CASH, SALES, 40_000)
    }

    // ---- UC-REP-008 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-REP-008-02 the Panel's figures equal their sources`() {
        val c = company()
        c.books()
        c.sale(56_000)
        val reader = c.client(*Profiles.FIN_GER)

        val year = reader.panel()
        assertEquals("2026-01-01", JsonPath.read(year, "$.from"))
        assertEquals("2026-11-17", JsonPath.read(year, "$.to"))
        assertNull(JsonPath.read<Any?>(year, "$.month"))
        val statement = reader.get("/api/v1/reports/income-statement", "from" to "2026-01", "to" to "2026-11").json()
        assertEquals(section(statement, "NET_SALES"), cents(year, "$.netSales"))
        assertEquals(section(statement, "NET_SALES"), cents(year, "$.byLine.total.netSales"))
        assertEquals(section(statement, "COST_OF_SALES"), cents(year, "$.byLine.total.costOfSales"))
        assertEquals(section(statement, "OPERATING_EXPENSES"), cents(year, "$.byLine.total.operatingExpenses"))
        assertEquals(section(statement, "OPERATING_RESULT"), cents(year, "$.byLine.total.operatingResult"))

        val monthly = reader.get("/api/v1/reports/monthly-results").json()
        assertEquals(JsonPath.read<List<String>>(monthly, "$.months[*].month"), JsonPath.read<List<String>>(year, "$.months[*].month"))
        for (field in listOf("netSales", "grossProfit", "operatingResult")) {
            assertEquals(
                JsonPath.read<List<Number>>(monthly, "$.months[*].$field").map { it.toLong() },
                JsonPath.read<List<Number>>(year, "$.months[*].$field").map { it.toLong() },
                field,
            )
        }

        val home = reader.get("/api/v1/reports/dashboard").json()
        assertEquals(cents(home, "$.receivables.amount"), cents(year, "$.receivables.amount"))
        assertEquals(cents(home, "$.inventory.amount"), cents(year, "$.inventory.amount"))
        assertEquals("STORED", JsonPath.read(year, "$.receivables.source"))

        val october = reader.panel("month" to "10")
        assertEquals("2026-10-01", JsonPath.read(october, "$.from"))
        assertEquals("2026-10-31", JsonPath.read(october, "$.to"))
        assertEquals(listOf("2026-10"), JsonPath.read<List<String>>(october, "$.months[*].month"))
        assertEquals(60_000L, cents(october, "$.netSales"))
        assertEquals(35_000L, cents(october, "$.months[0].grossProfit"))
        val oct = reader.get("/api/v1/reports/dashboard", "asOf" to "2026-10-31").json()
        assertEquals(cents(oct, "$.receivables.amount"), cents(october, "$.receivables.amount"))
        assertEquals("AGING", JsonPath.read(october, "$.receivables.source"))
    }

    @Test
    fun `TC-REP-008-03 cash and banks are every posting account under 111`() {
        val c = company()
        c.bankAccount("111020101")
        c.post("2026-03-01", CASH, CAPITAL, 100_000)
        c.post("2026-03-02", "111020101", CAPITAL, 200_000)
        c.post("2026-03-03", "111020104", CAPITAL, 300_000)
        c.post("2026-03-04", "111010205", CAPITAL, 9_000)
        c.post("2026-11-10", "111020115", CAPITAL, 1_000)
        val reader = c.client("report.read", "bank.read")
        val posting =
            (
                c
                    .query(
                        "SELECT count(*) AS n FROM account WHERE tenant_id = ? AND code LIKE '111%' AND role = 'POSTING'",
                        c.tenant,
                    ).single()["n"] as Number
            ).toInt()

        val now = reader.panel()
        assertEquals(610_000L, cents(now, "$.cashAndBanks.amount"), "petty cash and an account with no bank account included")
        assertEquals(posting, JsonPath.read<Int>(now, "$.cashAndBanks.accounts"))
        assertEquals(609_000L, cents(reader.panel("month" to "10"), "$.cashAndBanks.amount"), "at the range's end")
        assertEquals(609_000L, cents(reader.management("month" to "10"), "$.cashAndBanks.amount"), "Gerencia reads the same set")
    }

    @Test
    fun `TC-REP-008-04 the four counts`() {
        val c = company()
        val reader = c.client("report.read", "journal.read", "sale.read", "stock.read", "audit.read")

        fun control(
            month: String,
            field: String,
        ): Long = cents(reader.panel("month" to month), "$.control.$field")

        // The entries: every entry dated in the range, a void's reversal included; one dated the month before is not.
        val before = control("11", "entries")
        val voided = c.post("2026-11-03", SALARIES, CASH, 1_000)
        c.post("2026-11-04", SALARIES, CASH, 2_000)
        c.post("2026-11-05", SALARIES, CASH, 3_000)
        c.post("2026-10-30", SALARIES, CASH, 4_000)
        c.void(voided)
        assertEquals(before + 4, control("11", "entries"))

        // The invoices: sales EMITIDA dated in the range; a voided one and one rejected by the certifier (voided by the system) not.
        val invoicesBefore = control("11", "invoices")
        c.sale(11_200)
        c.sale(22_400)
        c.voidSale(c.sale(33_600)).andExpect(status().isOk)
        certifier.mode = SimulatedMode.REJECT
        c.sale(44_800)
        certifier.mode = SimulatedMode.SUCCEED
        assertEquals(invoicesBefore + 2, control("11", "invoices"))

        // The stock alerts, at today: the total across branches against the minimum, only products with a stock record.
        val atMinimum = c.product(minimum = 5_000)
        c.opening(atMinimum, 3_000, 30_000, LocalDate.parse("2026-11-02"))
        c.opening(atMinimum, 2_000, 20_000, LocalDate.parse("2026-11-02"), branch = c.branch2)
        val above = c.product(minimum = 5_000)
        c.opening(above, 4_000, 40_000, LocalDate.parse("2026-11-02"))
        c.opening(above, 3_000, 30_000, LocalDate.parse("2026-11-02"), branch = c.branch2)
        c.product(minimum = 1_000) // no stock record: not counted (decision 2 of the 18b list)
        // Under its minimum but inactive: not counted (BR-INV-004, user 2026-12-08).
        c.product(minimum = 5_000).also {
            c.opening(it, 1_000, 10_000, LocalDate.parse("2026-11-02"))
            c.deactivate(it)
        }
        assertEquals(1L, control("11", "stockAlerts"))
        assertEquals(1L, control("03", "stockAlerts"), "at today whatever the range")

        // The critical events of October in Guatemala (UTC-6): the bounds are Guatemala's days, not UTC's.
        fun event(
            at: String,
            severity: String,
        ) = c.owner(
            "INSERT INTO audit_event (tenant_id, occurred_at, actor_type, action, entity_type, severity) " +
                "VALUES ('${c.tenant}', '$at', 'SYSTEM', 'test.event', 'test', '$severity')",
        )
        val criticalBefore = control("10", "criticalEvents")
        event("2026-10-01T05:30:00Z", "CRITICAL") // September 30 in Guatemala, October 1 in UTC
        event("2026-10-01T06:30:00Z", "CRITICAL") // October 1 in Guatemala
        event("2026-10-15T12:00:00Z", "WARNING")
        assertEquals(criticalBefore + 1, control("10", "criticalEvents"))
    }

    @Test
    fun `TC-REP-008-05 each count and each part by its code`() {
        val c = company()

        fun parts(vararg codes: String): Map<String, Boolean> {
            val body = c.client("report.read", *codes).panel()
            return listOf(
                "receivables",
                "inventory",
                "cashAndBanks",
                "byLine",
                "control.entries",
                "control.invoices",
                "control.stockAlerts",
                "control.criticalEvents",
            ).associateWith { JsonPath.read<Any?>(body, "$.$it") != null }
        }
        val none = parts()
        assertEquals(
            mapOf(
                "receivables" to false,
                "inventory" to false,
                "cashAndBanks" to false,
                "byLine" to true,
                "control.entries" to false,
                "control.invoices" to false,
                "control.stockAlerts" to false,
                "control.criticalEvents" to false,
            ),
            none,
            "report.read alone: every count null, never 0",
        )
        assertEquals(none + mapOf("control.entries" to true), parts("journal.read"))
        assertEquals(none + mapOf("control.invoices" to true, "receivables" to true), parts("sale.read"))
        assertEquals(none + mapOf("control.stockAlerts" to true), parts("stock.read"))
        assertEquals(none + mapOf("control.criticalEvents" to true), parts("audit.read"))
        assertEquals(none + mapOf("cashAndBanks" to true), parts("bank.read"))
        assertEquals(none + mapOf("control.stockAlerts" to true, "inventory" to true), parts("stock.read", "stock_cost.read"))
    }

    @Test
    fun `TC-REP-008-06 invalid parameters`() {
        val c = company()
        val reader = c.client("report.read")
        listOf(
            arrayOf("year" to "2025") to "year",
            arrayOf("year" to "2027") to "year",
            arrayOf("year" to "x") to "year",
            arrayOf("month" to "13") to "month",
            arrayOf("month" to "0") to "month",
            arrayOf("month" to "x") to "month",
            arrayOf("month" to "12") to "month",
            arrayOf("sort" to "year") to "sort",
            arrayOf("asOf" to "2026-11-01") to "asOf",
        ).forEach { (query, param) ->
            reader
                .get(PANEL, *query)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value(param))
            reader
                .get(MANAGEMENT, *query)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.params.param").value(param))
        }
        val whole = reader.panel("year" to "2026", "month" to "11")
        assertEquals("2026-11-01", JsonPath.read(whole, "$.from"))
        assertEquals("2026-11-17", JsonPath.read(whole, "$.to"), "the current month cut at today")
    }

    @Test
    fun `TC-REP-008-07 permission and tenant isolation`() {
        val a = company()
        val b = company()
        a.post("2026-03-05", CASH, SALES, 999_900)
        a.post("2026-03-06", "111010205", CAPITAL, 7_700)
        b.post("2026-03-05", CASH, SALES, 12_300)
        val reader = b.client("report.read", "bank.read", "journal.read")
        val panel = reader.panel()
        assertEquals(12_300L, cents(panel, "$.netSales"))
        assertEquals(12_300L, cents(panel, "$.cashAndBanks.amount"))
        assertEquals(12_300L, cents(reader.management(), "$.results.netSales"))
        for (path in listOf(PANEL, MANAGEMENT)) {
            b
                .client("sale.read", "journal.read")
                .get(path)
                .andExpect(status().isForbidden)
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
                .andExpect(jsonPath("$.params.permission").value("report.read"))
        }
    }

    // ---- UC-REP-009 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-REP-009-02 the position equals the balance sheet`() {
        val c = company()
        c.books()
        val reader = c.client(*Profiles.FIN_GER)
        val october = reader.management("month" to "10")
        val sheet = reader.get("/api/v1/reports/balance-sheet", "asOf" to "2026-10").json()
        assertEquals(cents(sheet, "$.totalAssets"), cents(october, "$.position.assets"))
        assertEquals(
            cents(sheet, "$.totalLiabilitiesAndEquity"),
            cents(october, "$.position.liabilities") + cents(october, "$.position.equity"),
        )
        assertEquals(80_000L, cents(october, "$.position.liabilities"))
        // Equity: the capital, last year's result (600.00) and this year's to October.
        val yearResult = cents(sheet, "$.yearResult")
        assertEquals(1_000_000L + 60_000L + yearResult, cents(october, "$.position.equity"))
    }

    @Test
    fun `TC-REP-009-03 the results, their levels and the liquidity`() {
        val c = company()
        c.books()
        val reader = c.client(*Profiles.FIN_GER)
        val october = reader.management("month" to "10")
        val statement = reader.get("/api/v1/reports/income-statement", "from" to "2026-10", "to" to "2026-10").json()
        assertEquals(section(statement, "NET_SALES"), cents(october, "$.results.netSales"))
        assertEquals(section(statement, "GROSS_PROFIT"), cents(october, "$.results.grossProfit"))
        assertEquals(section(statement, "OPERATING_RESULT"), cents(october, "$.results.operatingResult"))
        assertEquals(cents(statement, "$.result"), cents(october, "$.results.result"))
        // 60 000 of sales, 25 000 of cost: gross 35 000 (5 833 bp), operating 35 000, no level for the operating margin.
        assertEquals(5_833L, cents(october, "$.results.grossMarginBp.value"))
        assertEquals("GOOD", JsonPath.read(october, "$.results.grossMarginBp.level"))
        assertEquals(5_833L, cents(october, "$.results.operatingMarginBp.value"))
        assertNull(JsonPath.read<Any?>(october, "$.results.operatingMarginBp.level"))

        val home = reader.get("/api/v1/reports/dashboard", "asOf" to "2026-10-31").json()
        for (field in listOf("currentAssets", "inventories", "currentLiabilities", "currentRatio.value", "quickRatio.value")) {
            assertEquals(cents(home, "$.liquidity.$field"), cents(october, "$.liquidity.$field"), field)
        }
        assertEquals(
            JsonPath.read<String>(home, "$.liquidity.currentRatio.level"),
            JsonPath.read(october, "$.liquidity.currentRatio.level"),
        )

        // A month with no sales: every margin empty.
        val june = reader.management("month" to "6")
        assertNull(JsonPath.read<Any?>(june, "$.results.grossMarginBp.value"))
        assertNull(JsonPath.read<Any?>(june, "$.results.operatingMarginBp.value"))
    }

    @Test
    fun `TC-REP-009-04 who reads each part`() {
        val c = company()
        c.books()
        val all = c.client(*Profiles.FIN_GER).management()
        for (part in listOf("liquidity", "cashAndBanks", "results", "byLine", "position", "receivables", "payables")) {
            assertNotNull(JsonPath.read<Any?>(all, "$.$part"), "FIN_GER: $part")
        }
        assertFalse(JsonPath.read<Boolean>(all, "$.todayOnly"))
        val only = c.client("report.read").management()
        for (part in listOf("cashAndBanks", "receivables", "payables")) {
            assertNull(JsonPath.read<Any?>(only, "$.$part"), "report.read alone: $part null, never 0")
        }
        val withoutPaymentRead = c.client("report.read", "supplier_invoice.read")
        assertNotNull(JsonPath.read<Any?>(withoutPaymentRead.management(), "$.payables"))
        val lastMonth = withoutPaymentRead.management("month" to "10")
        assertNull(JsonPath.read<Any?>(lastMonth, "$.payables"))
        assertTrue(JsonPath.read<Boolean>(lastMonth, "$.todayOnly"))
        val withPaymentRead = c.client("report.read", "supplier_invoice.read", "payment.read").management("month" to "10")
        assertFalse(JsonPath.read<Boolean>(withPaymentRead, "$.todayOnly"))
        assertNotNull(JsonPath.read<Any?>(withPaymentRead, "$.payables"))
    }

    @Test
    fun `TC-REP-009-06 the payables count the suppliers from abroad`() {
        // Slice T-SUP: an EXTERIOR supplier's payables sit on its own account (SUPPLIERS_FOREIGN), but the figure is the module's
        // (F-2 a), every supplier's stored balance whatever its origin. Its invoice cannot be recorded yet
        // (PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE), so its balance row is written as the owner, as the invoice's trigger would write it.
        val c = company()
        c.invoice(11_200)
        val foreign = UUID.randomUUID()
        val round = UUID.randomUUID()
        val k = c.nextCode()
        c.owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '${c.tenant}', 'SUPPLIER', '$foreign', 1, '${clock.instant()}')",
            c.step(round, "SUBMIT"),
            "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, origin, country, foreign_tax_id, " +
                "isr_regime, vat_regime, isr_withholding_mode, usual_purchase_type, currency, payment_method, bank_account_type, " +
                "credit_days, debit_account_id, bank_name, bank_account_number, bank_verified, fiscal_verified, legal_docs_reviewed, " +
                "due_diligence_done, conflict_of_interest_reviewed, created_by, updated_by) VALUES ('$foreign', '${c.tenant}', " +
                "'PRV-2026-${"%06d".format(k)}', 'PENDIENTE_VALIDACION', '$round', 'Proveedor $k, Inc.', NULL, 'EXTERIOR', 'US', " +
                "'EXT$k', 'UTILIDADES', 'NO_APLICA', 'NO_APLICA', 'INVENTARIO', 'GTQ', 'CHEQUE', 'MONETARIA', 30, " +
                "'${c.id(Dash.EXPENSE)}', 'Banco', '000-1-$k', true, true, true, true, true, '${UUID.randomUUID()}', " +
                "'${UUID.randomUUID()}')",
            "INSERT INTO supplier_balance (tenant_id, supplier_id, balance) VALUES ('${c.tenant}', '$foreign', 50000)",
        )
        val reader = c.client("report.read", "supplier_invoice.read")
        val board = reader.management()
        assertEquals(61_200L, cents(board, "$.payables.amount"), "the local invoice and the supplier from abroad")
        assertEquals("STORED", JsonPath.read(board, "$.payables.source"))
        assertEquals(61_200L, cents(reader.get("/api/v1/reports/dashboard").json(), "$.payables.amount"), "Inicio reads the same")
    }

    @Test
    fun `TC-REP-009-05 permission, parameters and tenant isolation`() {
        val a = company()
        val b = company()
        a.post("2026-03-06", "111010205", CAPITAL, 7_700)
        b.post("2026-03-06", CASH, CAPITAL, 5_500)
        val reader = b.client("report.read")
        assertEquals(5_500L, cents(reader.management(), "$.position.assets"))
        reader.get(MANAGEMENT, "month" to "13").andExpect(status().isBadRequest).andExpect(jsonPath("$.params.param").value("month"))
        b.client("bank.read").get(MANAGEMENT).andExpect(status().isForbidden)
    }

    private companion object {
        const val PANEL = "/api/v1/reports/panel"
        const val MANAGEMENT = "/api/v1/reports/management"
    }
}
