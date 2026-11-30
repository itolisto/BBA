package com.bbacore.reporting.rep

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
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
                "bank.read" to listOf("cashAndBanks"),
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
                listOf("purchase_order.review", "purchase_order.read") to listOf("PURCHASE_ORDER_REVIEW"),
                listOf("purchase_order.approve", "purchase_order.read") to listOf("PURCHASE_ORDER_AUTHORIZATION"),
                listOf("payment.approve", "payment.read") to listOf("PAYMENT_APPROVAL"),
                listOf("stock_transfer.approve", "stock_transfer.read") to listOf("STOCK_TRANSFER_APPROVAL"),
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

    private companion object {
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
            )
    }
}
