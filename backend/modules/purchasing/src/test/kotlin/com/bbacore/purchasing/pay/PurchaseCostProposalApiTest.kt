package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-PUR-032 (BR-PUR-023): an order line's proposed price from the item's last net purchase, answered by `purchasing`. */
class PurchaseCostProposalApiTest : AbstractApiTest() {
    private val path = "/api/v1/purchase-orders/cost-proposals"

    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    private fun buyer(c: PayCompany) = signedIn(c.tenant, "purchase_order.create", "supplier_invoice.read")

    private fun PayCompany.ask(
        supplier: UUID,
        vararg products: UUID,
        who: com.bbacore.testsupport.TestClient = buyer(this),
        date: String? = null,
    ): ResultActions =
        who.get(
            path,
            *(
                listOf("supplierId" to supplier.toString()) + products.map { "productId" to it.toString() } +
                    listOfNotNull(date?.let { "date" to it })
            ).toTypedArray(),
        )

    @Test
    fun `TC-PUR-032-01 the last net purchase, with IVA for a GENERAL supplier only`() {
        val c = company()
        val product = c.product()
        // 1 120 with IVA credited is a base of 1 000; 2 240 is 2 000: the last one counts, per base unit.
        c.recorded(c.body(listOf(c.inventory(product, 1000, 1120)), date = c.today().minusDays(3)))
        c.recorded(c.body(listOf(c.inventory(product, 1000, 2240)), date = c.today().minusDays(1)))

        val general = c.ask(c.supplier, product).andExpect(status().isOk)
        assertEquals(2000, general.read<Int>("$.items[0].lastNetCost"))
        assertEquals(c.today().minusDays(1).toString(), general.read<String>("$.items[0].lastPurchaseDate"))
        assertEquals(2240, general.read<Int>("$.items[0].proposedPrice"), "2 000 plus 12 % IVA")
        assertTrue(general.read<Boolean>("$.items[0].vatAdded"))
        assertEquals("UNIDAD", general.read<String>("$.items[0].presentation"))

        for (regime in listOf("PEQUENO", "EXENTO")) {
            val other = c.ask(c.supplier(vatRegime = regime), product).andExpect(status().isOk)
            assertEquals(2000, other.read<Int>("$.items[0].proposedPrice"), regime)
            assertFalse(other.read<Boolean>("$.items[0].vatAdded"), regime)
        }
    }

    @Test
    fun `TC-PUR-032-02 a presentation of 12 multiplies the cost per unit`() {
        val c = company()
        val product = c.product()
        c.recorded(c.body(listOf(c.inventory(product, 1000, 1120)), date = c.today().minusDays(1)))
        c.owner(
            "UPDATE product SET purchase_presentation = 'DOCENA', units_per_presentation = 12, version = version + 1 WHERE id = '$product'",
        )
        val answer = c.ask(c.supplier, product).andExpect(status().isOk)
        assertEquals("DOCENA", answer.read<String>("$.items[0].presentation"))
        assertEquals(12, answer.read<Int>("$.items[0].factor"))
        assertEquals(1000, answer.read<Int>("$.items[0].lastNetCost"), "per base unit")
        assertEquals(13_440, answer.read<Int>("$.items[0].proposedPrice"), "12 units of 1 000 plus 12 % IVA")
    }

    @Test
    fun `TC-PUR-032-03 an item never bought has no proposal`() {
        val c = company()
        val bought = c.product()
        val never = c.product()
        c.recorded(c.body(listOf(c.inventory(bought, 1000, 1120)), date = c.today().minusDays(1)))
        val answer = c.ask(c.supplier, bought, never).andExpect(status().isOk)
        assertEquals(listOf(bought.toString(), never.toString()), answer.read<List<String>>("$.items[*].productId"))
        assertNull(answer.read<Any?>("$.items[1].proposedPrice"))
        assertNull(answer.read<Any?>("$.items[1].lastNetCost"))
        assertNull(answer.read<Any?>("$.items[1].lastPurchaseDate"))
    }

    @Test
    fun `TC-PUR-032-04 another company's product or supplier, and a service, are not found`() {
        val c = company()
        val other = company()
        c.ask(c.supplier, other.product()).expectError(404, "RESOURCE_NOT_FOUND")
        c.ask(other.supplier, c.product()).expectError(404, "RESOURCE_NOT_FOUND")
        c.ask(c.supplier, c.product("SERVICIO")).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PUR-032-05 without supplier_invoice read or purchase_order create it is refused`() {
        val c = company()
        val product = c.product()
        c.recorded(c.body(listOf(c.inventory(product, 1000, 1120)), date = c.today().minusDays(1)))
        c.ask(c.supplier, product, who = signedIn(c.tenant, "purchase_order.create")).expectError(403, "AUTH_FORBIDDEN")
        c.ask(c.supplier, product, who = signedIn(c.tenant, "supplier_invoice.read")).expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-PUR-032-06 invalid parameters`() {
        val c = company()
        val product = c.product()
        val who = buyer(c)
        who.get(path, "productId" to product.toString()).expectError(400, "QUERY_PARAM_INVALID")
        who.get(path, "supplierId" to c.supplier.toString()).expectError(400, "QUERY_PARAM_INVALID")
        who.get(path, "supplierId" to "no", "productId" to product.toString()).expectError(400, "QUERY_PARAM_INVALID")
        who.get(path, "supplierId" to c.supplier.toString(), "productId" to "no").expectError(400, "QUERY_PARAM_INVALID")
        c.ask(c.supplier, product, date = "2026-13-45").expectError(400, "QUERY_PARAM_INVALID")
        who
            .get(
                path,
                "supplierId" to c.supplier.toString(),
                "productId" to product.toString(),
                "x" to "1",
            ).expectError(400, "QUERY_PARAM_INVALID")
        val many = (1..51).map { UUID.randomUUID() }.toTypedArray()
        c.ask(c.supplier, *many).expectError(400, "QUERY_PARAM_INVALID")
    }
}
