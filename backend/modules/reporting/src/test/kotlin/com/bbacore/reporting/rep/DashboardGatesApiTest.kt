package com.bbacore.reporting.rep

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * BR-REP-008 and BR-REP-009 as a matrix over the one gate every tile, line and section goes through (`mayRead`): a user holding one
 * code sees exactly that code's tiles, lines and sections, and a user holding a pair sees exactly the parts that need the pair. The
 * expectations are written here by hand from the use cases' tables ("The tiles", "The lines", the control centre's sections), never
 * derived from the gate's own table, so a broken gate turns this red. Part of TC-REP-003-05, TC-REP-004-07 and TC-REP-006-04, whose
 * seeded profiles it widens to every code.
 */
class DashboardGatesApiTest : AbstractApiTest() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    private fun today(): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    private val tiles = listOf("results", "liquidity", "cashAndBanks", "receivables", "payables", "inventory")
    private val sections = listOf("periods", "balanceCheck", "sales", "cashReviews", "bankStatements", "dteBatches")

    private fun TestClient.tiles(vararg query: Pair<String, String>): List<String> {
        val body = get("/api/v1/reports/dashboard", *query).json()
        return tiles.filter { JsonPath.read<Any?>(body, "$.$it") != null }
    }

    private fun TestClient.lines(): List<String> = JsonPath.read(get("/api/v1/reports/pending").json(), "$.lines[*].kind")

    private fun TestClient.sections(): Pair<List<String>, List<String>> {
        val body = get("/api/v1/reports/controls").json()
        return sections.filter { JsonPath.read<Any?>(body, "$.$it") != null } to JsonPath.read(body, "$.approvalRounds[*].subject")
    }

    @Test
    fun `one code shows exactly its own tiles, lines and sections`() {
        val c = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)
        // A run of the weekly check, so `balanceCheck` is present whenever it may be read (null is also "never ran").
        c.owner(
            "INSERT INTO balance_check_run (tenant_id, ran_at, status, rows_checked, differences) " +
                "VALUES ('${c.tenant}', '${clock.instant()}', 'OK', 0, 0)",
        )
        val tilesOf =
            mapOf(
                "report.read" to listOf("results", "liquidity"),
                "sale.read" to listOf("receivables"),
                "supplier_invoice.read" to listOf("payables"),
            )
        val sectionsOf =
            mapOf(
                "period.read" to listOf("periods"),
                "sale.read" to listOf("sales"),
                "cash.read" to listOf("cashReviews"),
                "bank.read" to listOf("bankStatements"),
            )
        val subjectsOf =
            mapOf(
                "supplier.read" to "SUPPLIER",
                "customer.read" to "CUSTOMER",
                "purchase_order.read" to "PURCHASE_ORDER",
                "payment.read" to "PAYMENT",
                "stock_transfer.read" to "STOCK_TRANSFER",
                "budget.read" to "BUDGET",
                "stock_adjustment.read" to "STOCK_ADJUSTMENT",
            )
        for (code in CODES) {
            val one = c.client(code)
            assertEquals(tilesOf[code].orEmpty(), one.tiles(), "$code: tiles")
            assertEquals(emptyList<String>(), one.lines(), "$code: every line needs two codes or more")
            val withReport = c.client(*setOf("report.read", code).toTypedArray())
            assertEquals(
                listOf("balanceCheck").let { base -> sections.filter { it in base || it in sectionsOf[code].orEmpty() } } to
                    listOfNotNull(subjectsOf[code]),
                withReport.sections(),
                "report.read + $code: sections",
            )
        }
    }

    @Test
    fun `a pair of codes shows exactly the parts that need the pair`() {
        val c = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)
        val earlier = "${today().minusDays(10)}"
        assertEquals(listOf("inventory"), c.client("stock.read", "stock_cost.read").tiles())
        assertEquals(listOf("results", "liquidity", "cashAndBanks"), c.client("bank.read", "report.read").tiles())
        assertEquals(listOf("payables"), c.client("supplier_invoice.read", "payment.read").tiles("asOf" to earlier))
        assertEquals(
            emptyList<String>(),
            c.client("supplier_invoice.read").tiles("asOf" to earlier),
            "the aging's total needs payment.read",
        )
        assertEquals(emptyList<String>(), c.client("payment.read").tiles("asOf" to earlier))
        val lines =
            listOf(
                listOf("supplier.review", "supplier.read") to listOf("SUPPLIER_VALIDATION"),
                listOf("supplier.approve", "supplier.read") to listOf("SUPPLIER_APPROVAL"),
                listOf("customer.review", "customer.read") to listOf("CUSTOMER_VALIDATION"),
                listOf("customer.approve", "customer.read") to listOf("CUSTOMER_APPROVAL"),
                listOf("purchase_order.review", "purchase_order.read") to listOf("PURCHASE_ORDER_REVIEW", "PURCHASE_ORDER_REVISION"),
                listOf(
                    "purchase_order.approve",
                    "purchase_order.read",
                ) to listOf("PURCHASE_ORDER_AUTHORIZATION", "PURCHASE_ORDER_REVISION"),
                listOf("purchase_order.review", "purchase_order.approve") to emptyList(),
                listOf("supplier_invoice.approve", "supplier_invoice.read") to listOf("SUPPLIER_INVOICE_AUTHORIZATION"),
                listOf("supplier_invoice.approve") to emptyList(),
                listOf("payment.approve", "payment.read") to listOf("PAYMENT_APPROVAL"),
                listOf("stock_transfer.approve", "stock_transfer.read") to listOf("STOCK_TRANSFER_APPROVAL"),
                listOf("stock_adjustment.approve", "stock_adjustment.read") to listOf("STOCK_ADJUSTMENT_APPROVAL"),
                listOf("stock_adjustment.approve") to emptyList(),
                listOf("cash.read", "cash.operate") to listOf("CASH_CLOSE_REVIEW"),
                listOf("sale.create", "sale.read") to listOf("SALE_FEL_PENDING", "SALE_FEL_REJECTED"),
                listOf("sale.void", "sale.read") to listOf("SALE_VOID_PENDING"),
                listOf("dte_import.create", "dte_import.read", "supplier_invoice.read") to listOf("DTE_ALERTS"),
                listOf("dte_import.create", "dte_import.read") to emptyList(),
                listOf("stock.read", "purchase_order.create") to listOf("LOW_STOCK"),
                listOf("stock.read", "stock_transfer.create") to listOf("LOW_STOCK"),
                listOf("purchase_order.create", "stock_transfer.create") to emptyList(),
            )
        lines.forEach { (codes, expected) -> assertEquals(expected, c.client(*codes.toTypedArray()).lines(), "$codes") }
        assertEquals(
            listOf("dteBatches") to emptyList<String>(),
            c.client("report.read", "dte_import.read", "supplier_invoice.read").sections().let { (s, r) ->
                s.filter { it != "balanceCheck" } to
                    r
            },
        )
    }

    /**
     * The user's decisions of 2026-11-30 (security review of slice 11a-2, L1), so that nothing reaches a code that its source screen
     * does not show: the stock's value before today needs `report.read` too (the inventory book's code); "Caja y bancos" needs
     * `report.read` as well as `bank.read` (the bank accounts screen shows no balance without it); the periods' holds are the control
     * centre's, so `report.read`. And `todayOnly` says when a tile shown at today is hidden at the earlier date.
     */
    @Test
    fun `the decisions of 2026-11-30 - stock at a date, cash and banks and the holds each need report-read`() {
        val c = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)
        val earlier = "${today().minusDays(10)}"

        // The stock's value: today with stock.read and stock_cost.read; before today also report.read.
        assertEquals(listOf("inventory"), c.client("stock.read", "stock_cost.read").tiles())
        assertEquals(emptyList<String>(), c.client("stock.read", "stock_cost.read").tiles("asOf" to earlier), "the book's total")
        assertEquals(
            listOf("results", "liquidity", "inventory"),
            c.client("stock.read", "stock_cost.read", "report.read").tiles("asOf" to earlier),
        )
        assertEquals(listOf("results", "liquidity"), c.client("stock.read", "report.read").tiles("asOf" to earlier), "no stock_cost.read")

        // todayOnly: true only before today, for a session that reads a tile at today that the earlier date hides.
        fun todayOnly(
            vararg codes: String,
            asOf: String? = earlier,
        ): Boolean {
            val query = asOf?.let { arrayOf("asOf" to it) } ?: emptyArray()
            return JsonPath.read(c.client(*codes).get("/api/v1/reports/dashboard", *query).json(), "$.todayOnly")
        }
        assertTrue(todayOnly("stock.read", "stock_cost.read"), "the stock's value hidden before today")
        assertFalse(todayOnly("stock.read", "stock_cost.read", asOf = null), "at today nothing is hidden")
        assertFalse(todayOnly("stock.read", "stock_cost.read", "report.read"), "with report.read the value is shown")
        assertTrue(todayOnly("supplier_invoice.read"), "the payables hidden before today without payment.read")
        assertFalse(todayOnly("supplier_invoice.read", "payment.read"))
        assertFalse(todayOnly("sale.read"), "the receivables at any date")
        assertFalse(todayOnly(), "no tile at all")

        // "Caja y bancos": only with bank.read and report.read; since slice 18b every posting account under 111 (F-1 b).
        c.bankAccount("111020102")
        c.post("2026-03-01", Dash.CASH, Dash.CAPITAL, 100_000)
        c.post("2026-03-02", "111020102", Dash.CAPITAL, 30_000)
        val posting =
            (
                c
                    .query("SELECT count(*) AS n FROM account WHERE code LIKE '111%' AND role = 'POSTING'")
                    .single()["n"] as Number
            ).toInt()

        fun cash(vararg codes: String): Pair<Long, Int> {
            val body = c.client(*codes).get("/api/v1/reports/dashboard").json()
            return (JsonPath.read<Number>(body, "$.cashAndBanks.amount")).toLong() to JsonPath.read(body, "$.cashAndBanks.accounts")
        }
        assertEquals(emptyList<String>(), c.client("bank.read").tiles(), "bank.read alone: no cash tile")
        assertEquals(130_000L to posting, cash("bank.read", "report.read"), "every posting account under 111")
        assertEquals(listOf("results", "liquidity"), c.client("report.read").tiles(), "report.read alone: no cash tile")

        // The holds: on the control centre only, under report.read; period.read alone is refused there, and the periods list (its
        // own screen, UC-PER-001) carries no holds.
        c
            .client("period.read")
            .get("/api/v1/reports/controls")
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value("report.read"))
        val periods = c.client("period.read").get("/api/v1/periods", "year" to "2026").json()
        assertEquals(12, JsonPath.read<List<Any>>(periods, "$.items").size)
        assertFalse(JsonPath.read<Map<String, Any?>>(periods, "$.items[0]").containsKey("holds"), "the periods list has no holds")
        val controls = c.client("period.read", "report.read").get("/api/v1/reports/controls").json()
        assertEquals(12, JsonPath.read<List<Any>>(controls, "$.periods[*].holds").size, "the control centre's periods carry them")
        assertNull(JsonPath.read<Any?>(c.client("report.read").get("/api/v1/reports/controls").json(), "$.periods"))
    }

    /**
     * Slice 18d (BR-REP-008 as revised): the board's `budget` and each month's `budget` of the monthly results show only to a holder
     * of `budget.read`, beside the `report.read` both endpoints need; every other code alone with `report.read` gets `null`, and a
     * year with an approved version is set up so `null` can only mean the gate.
     */
    @Test
    fun `slice 18d - the budget beside the actual needs budget-read`() {
        val c = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)
        BudgetSeed.approved(c.tenant, 2026, mapOf(c.id(Dash.SALES) to BudgetSeed.flat(1_000)))
        for (code in CODES + listOf("budget.read", "budget.prepare", "budget.approve")) {
            val client = c.client(*setOf("report.read", code).toTypedArray())
            val shown = code == "budget.read"
            val board = client.get("/api/v1/reports/board").json()
            assertEquals(shown, JsonPath.read<Any?>(board, "$.budget") != null, "report.read + $code: the board's budget")
            val monthly = client.get("/api/v1/reports/monthly-results").json()
            assertEquals(shown, JsonPath.read<Any?>(monthly, "$.months[0].budget") != null, "report.read + $code: a month's budget")
            assertEquals(shown, JsonPath.read<Any?>(monthly, "$.totals.budget") != null, "report.read + $code: the totals' budget")
        }
        listOf("/api/v1/reports/board", "/api/v1/reports/monthly-results").forEach {
            c
                .client("budget.read")
                .get(it)
                .andExpect(status().isForbidden)
                .andExpect(jsonPath("$.params.permission").value("report.read"))
        }
    }

    /**
     * Slice 18b: the boards (UC-REP-008, UC-REP-009), each behind `report.read`, as the same matrix: `report.read` with one more code
     * shows exactly that code's parts (BR-REP-008, BR-REP-012), and a part the pair does not name is `null`, never 0.
     */
    @Test
    fun `the boards - report-read and one code show exactly that code's parts`() {
        val c = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)
        val panelParts =
            listOf(
                "receivables",
                "inventory",
                "cashAndBanks",
                "byLine",
                "control.entries",
                "control.invoices",
                "control.stockAlerts",
                "control.criticalEvents",
            )
        val managementParts = listOf("liquidity", "cashAndBanks", "results", "byLine", "position", "receivables", "payables")
        val panelOf =
            mapOf(
                "sale.read" to listOf("receivables", "control.invoices"),
                "bank.read" to listOf("cashAndBanks"),
                "stock.read" to listOf("control.stockAlerts"),
                "journal.read" to listOf("control.entries"),
                "audit.read" to listOf("control.criticalEvents"),
            )
        val managementOf =
            mapOf(
                "sale.read" to listOf("receivables"),
                "bank.read" to listOf("cashAndBanks"),
                "supplier_invoice.read" to listOf("payables"),
            )

        fun shown(
            path: String,
            parts: List<String>,
            codes: Set<String>,
        ): List<String> {
            val body = c.client(*codes.toTypedArray()).get(path).json()
            return parts.filter { JsonPath.read<Any?>(body, "$.$it") != null }
        }
        for (code in CODES + BOARD_CODES) {
            val codes = setOf("report.read", code)
            assertEquals(
                panelParts.filter { it == "byLine" || it in panelOf[code].orEmpty() },
                shown("/api/v1/reports/panel", panelParts, codes),
                "panel, report.read + $code",
            )
            assertEquals(
                managementParts.filter { it in listOf("liquidity", "results", "byLine", "position") || it in managementOf[code].orEmpty() },
                shown("/api/v1/reports/management", managementParts, codes),
                "management, report.read + $code",
            )
        }
        assertEquals(
            listOf("inventory", "byLine", "control.stockAlerts"),
            shown("/api/v1/reports/panel", panelParts, setOf("report.read", "stock.read", "stock_cost.read")),
            "the stock's value needs both stock codes",
        )
        for (code in BOARD_CODES) {
            assertEquals(emptyList<String>(), c.client(code).tiles(), "$code: no tile of Inicio")
        }
    }

    private companion object {
        /** The codes only the boards of slice 18b name: the Panel's entries and critical events (BR-REP-012). */
        val BOARD_CODES = listOf("journal.read", "audit.read")

        /** Every code a tile, line or section of UC-REP-003, UC-REP-004 or UC-REP-006 names. */
        val CODES =
            listOf(
                "report.read",
                "bank.read",
                "sale.read",
                "sale.create",
                "sale.void",
                "supplier_invoice.read",
                "payment.read",
                "payment.approve",
                "stock.read",
                "stock_cost.read",
                "period.read",
                "cash.read",
                "cash.operate",
                "dte_import.read",
                "dte_import.create",
                "supplier.read",
                "supplier.review",
                "supplier.approve",
                "customer.read",
                "customer.review",
                "customer.approve",
                "purchase_order.read",
                "purchase_order.create",
                "purchase_order.review",
                "purchase_order.approve",
                "purchase_order.approve_unlimited",
                "stock_transfer.read",
                "stock_transfer.create",
                "stock_transfer.approve",
                "stock_adjustment.read",
                "stock_adjustment.approve",
            )
    }
}
