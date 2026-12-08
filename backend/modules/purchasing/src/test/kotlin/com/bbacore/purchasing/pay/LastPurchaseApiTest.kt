package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * T-PRICE stage 1 (BR-INV-028): the last net purchase on the price list (UC-INV-023 as revised) and as a margin's cost source
 * (UC-INV-024 as revised), answered by `purchasing`'s `inventory.api.LastPurchases`.
 */
class LastPurchaseApiTest : AbstractApiTest() {
    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    private fun pricer(c: PayCompany) = signedIn(c.tenant, "product.read", "stock_cost.read", "sale_price.update")

    private fun item(
        c: PayCompany,
        product: UUID,
    ) = pricer(c)
        .get("/api/v1/sale-prices", "branchId" to c.b1.toString(), "q" to codeOf(c, product))
        .andExpect(status().isOk)

    private fun codeOf(
        c: PayCompany,
        product: UUID,
    ): String = c.query("SELECT code FROM product WHERE id = ?", product).single()["code"] as String

    @Test
    fun `TC-INV-023-08 the last net purchase beside the average cost, a voided invoice left out, its invoice for supplier_invoice read`() {
        val c = company()
        val product = c.product()
        // 1 120 with IVA credited is a base of 1 000; 2 240 is 2 000; the voided 3 360 is not a purchase.
        c.recorded(c.body(listOf(c.inventory(product, 1000, 1120)), date = c.today().minusDays(3)))
        val later = c.recorded(c.body(listOf(c.inventory(product, 1000, 2240)), date = c.today().minusDays(1)))
        c.voided(c.recorded(c.body(listOf(c.inventory(product, 1000, 3360)), date = c.today())))
        val number: String = c.reader.get("$INVOICES/$later").read("$.number")
        val answer = item(c, product)
        assertEquals(1500, answer.read<Int>("$.items[0].averageCost"), "the average of the two live purchases")
        assertEquals(2000, answer.read<Int>("$.items[0].lastPurchase.unitCost"))
        assertEquals(c.today().minusDays(1).toString(), answer.read<String>("$.items[0].lastPurchase.date"))
        // The invoice's number and the supplier's name are purchasing's data: shown only with UC-INV-015's `supplier_invoice.read`.
        assertNull(answer.read<Any?>("$.items[0].lastPurchase.invoiceNumber"))
        assertNull(answer.read<Any?>("$.items[0].lastPurchase.supplierName"))
        val buyer =
            signedIn(c.tenant, "product.read", "stock_cost.read", "supplier_invoice.read")
                .get("/api/v1/sale-prices", "branchId" to c.b1.toString(), "q" to codeOf(c, product))
                .andExpect(status().isOk)
        assertEquals(2000, buyer.read<Int>("$.items[0].lastPurchase.unitCost"))
        assertEquals(number, buyer.read<String>("$.items[0].lastPurchase.invoiceNumber"))
        val supplier = c.query("SELECT legal_name FROM supplier WHERE id = ?", c.supplier).single()
        assertEquals(supplier["legal_name"], buyer.read<String>("$.items[0].lastPurchase.supplierName"))
        // The list price is 100 (89 net): (89 − 2 000) × 10 000 / 89 = −214 719.1, far below the last purchase.
        assertEquals(-214_719, answer.read<Int>("$.items[0].lastPurchaseMarginBp"))
        // Without `stock_cost.read` the purchase is not shown; a product never bought has none.
        val reader = signedIn(c.tenant, "product.read").get("/api/v1/sale-prices", "branchId" to c.b1.toString())
        assertNull(reader.read<Any?>("$.items[0].lastPurchase"))
        val never = c.product()
        assertNull(item(c, never).read<Any?>("$.items[0].lastPurchase"))
    }

    @Test
    fun `TC-INV-024-08 a branch price from a margin on the last net purchase`() {
        val c = company()
        val product = c.product()
        c.recorded(c.body(listOf(c.inventory(product, 1000, 1120)), date = c.today().minusDays(3)))
        c.recorded(c.body(listOf(c.inventory(product, 1000, 2240)), date = c.today().minusDays(1)))
        val path = "/api/v1/products/$product/branch-prices/${c.b1}"
        // ceil(2 000 × 11 200 / 8 000) = 2 800; its associate price 2 660 is 2 375 net, above the average of 1 500.
        val saved =
            pricer(c)
                .put(path, """{"method":"MARGIN","marginBp":2000,"costSource":"LAST_PURCHASE","reason":"Margen sobre compra"}""", "\"0\"")
                .andExpect(status().isOk)
        assertEquals(2800, saved.read<Int>("$.unitPrice"))
        val row = pricer(c).get("/api/v1/price-changes", "productId" to product.toString(), "branchId" to c.b1.toString())
        assertEquals("LAST_PURCHASE", row.read<String>("$.items[0].costSource"))
        assertEquals(2000, row.read<Int>("$.items[0].costBasis"))
        assertEquals(1500, row.read<Int>("$.items[0].averageCost"))
        // A product never bought has no last purchase to take a margin on.
        val never = c.product()
        pricer(c)
            .put(
                "/api/v1/products/$never/branch-prices/${c.b1}",
                """{"method":"MARGIN","marginBp":2000,"costSource":"LAST_PURCHASE","reason":"Margen sobre compra"}""",
                "\"0\"",
            ).expectError(422, "INV_MARGIN_COST_MISSING")
            .andExpect(jsonPath("$.params.costSource").value("LAST_PURCHASE"))
    }
}
