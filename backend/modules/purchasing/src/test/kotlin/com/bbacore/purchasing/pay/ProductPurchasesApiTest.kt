package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-INV-015 (slice 12a-2 stage 3): a product's purchase history, served by `purchasing`. */
class ProductPurchasesApiTest : AbstractApiTest() {
    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    private fun path(product: Any) = "/api/v1/products/$product/purchases"

    /** A company where [product] is on four invoices: A (earlier, two lines of it), B and C (one date), D voided. */
    private class History(
        val c: PayCompany,
        val product: UUID,
        val a: String,
        val b: String,
        val cc: String,
    )

    private fun history(): History {
        val c = company()
        val product = c.product()
        val earlier = c.today().minusDays(2)
        val later = c.today().minusDays(1)
        val a = c.recorded(c.body(listOf(c.inventory(product, 3000, 1120), c.inventory(product, 1000, 1001)), date = earlier))
        val b = c.recorded(c.body(listOf(c.inventory(product)), date = later))
        val cc = c.recorded(c.body(listOf(c.inventory(product)), date = later))
        c.voided(c.recorded(c.body(listOf(c.inventory(product)), date = later)))
        return History(c, product, a, b, cc)
    }

    private fun number(
        c: PayCompany,
        invoice: String,
    ): String = c.reader.get("$INVOICES/$invoice").read("$.number")

    @Test
    fun `TC-INV-015-02 default order, voided left out`() {
        val h = history()
        val reader = signedIn(h.c.tenant, INV_READ, "product.read")
        val answer = reader.get(path(h.product)).andExpect(status().isOk)
        val ids: List<String> = answer.read("$.items[*].invoice.id")
        assertEquals(listOf(h.cc, h.b, h.a, h.a), ids)
        assertEquals(listOf(1, 1, 1, 2), answer.read<List<Int>>("$.items[*].lineNo"))
        assertEquals(4, answer.read<Int>("$.page.total"))
        assertEquals(number(h.c, h.cc), answer.read<String>("$.items[0].invoice.number"))
        val bases: List<Number> = answer.read("$.items[*].base")
        val quantities: List<Number> = answer.read("$.items[*].quantity")
        val costs: List<Number> = answer.read("$.items[*].unitCost")
        bases.indices.forEach {
            val base = bases[it].toLong()
            val quantity = quantities[it].toLong()
            assertEquals((base * 2000 + quantity) / (quantity * 2), costs[it].toLong(), "half away from zero")
        }
        val supplier = h.c.query("SELECT nit, legal_name FROM supplier WHERE id = ?", h.c.supplier).single()
        assertEquals(supplier["nit"], answer.read<String>("$.items[0].supplier.nit"))
        assertEquals(supplier["legal_name"], answer.read<String>("$.items[0].supplier.name"))
        assertEquals("0101", answer.read<String>("$.items[0].branch.code"))
    }

    @Test
    fun `TC-INV-015-03 paging and sort`() {
        val h = history()
        val reader = signedIn(h.c.tenant, INV_READ, "product.read")
        val second = reader.get("${path(h.product)}?size=2&page=2").andExpect(status().isOk)
        assertEquals(listOf(h.a, h.a), second.read<List<String>>("$.items[*].invoice.id"))
        assertEquals(false, second.read<Boolean>("$.page.hasNext"))
        val ascending = reader.get("${path(h.product)}?sort=invoiceDate").andExpect(status().isOk)
        assertEquals(listOf(h.a, h.a, h.b, h.cc), ascending.read<List<String>>("$.items[*].invoice.id"))
        reader.get("${path(h.product)}?sort=quantity").expectError(400, "SORT_FIELD_INVALID")
        reader.get("${path(h.product)}?size=201").expectError(400, "PAGE_SIZE_INVALID")
        reader.get("${path(h.product)}?foo=1").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-INV-015-04 permissions`() {
        val c = company()
        val product = c.product()
        assertEquals(
            INV_READ,
            signedIn(c.tenant, "product.read").get(path(product)).expectError(403, "AUTH_FORBIDDEN").read<String>("$.params.permission"),
        )
        assertEquals(
            "product.read",
            signedIn(c.tenant, INV_READ).get(path(product)).expectError(403, "AUTH_FORBIDDEN").read<String>("$.params.permission"),
        )
    }

    @Test
    fun `TC-INV-015-05 not found and tenant isolation`() {
        val h = history()
        val other = company()
        val stranger = signedIn(other.tenant, INV_READ, "product.read")
        stranger.get(path(h.product)).expectError(404, "RESOURCE_NOT_FOUND")
        stranger.get(path(UUID.randomUUID())).expectError(404, "RESOURCE_NOT_FOUND")
        stranger.get(path("abc")).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-INV-015-06 a service and a product never bought`() {
        val c = company()
        val reader = signedIn(c.tenant, INV_READ, "product.read")
        val service = c.product("SERVICIO")
        val opened = c.product().also { c.opening(it) }
        listOf(service, opened).forEach {
            val answer = reader.get(path(it)).andExpect(status().isOk)
            assertEquals(0, answer.read<List<Any>>("$.items").size)
            assertEquals(0, answer.read<Int>("$.page.total"))
        }
    }
}
