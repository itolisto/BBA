package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-SUP-001 and UC-SUP-002: the supplier's payables balance and the company's total on the supplier list and page, held by
 * `purchasing` (`partners.api.SupplierHolds`, C-004), shown only to who may read the supplier invoices. In this module because the
 * invoices that make a balance are `purchasing`'s and a test may not reach a module above its own.
 */
class SupplierBalanceApiTest : AbstractApiTest() {
    private val suppliers = "/api/v1/suppliers"

    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    /** A reader of the suppliers who may also read their invoices. */
    private fun PayCompany.buyer() = signedIn(tenant, "supplier.read", INV_READ)

    /** The `payablesBalance` of each item of the list, by supplier id (a JSON null kept as null). */
    private fun balancesIn(body: String): Map<UUID, Long?> {
        val items = JsonPath.read<List<Map<String, Any?>>>(body, "$.items")
        return items.associate { UUID.fromString(it["id"] as String) to (it["payablesBalance"] as Number?)?.toLong() }
    }

    @Test
    fun `TC-SUP-001-08 balances and the company total, after an invoice and after its void`() {
        val c = company()
        val other = c.supplier()
        val buyer = c.buyer()

        val before =
            buyer
                .get(suppliers)
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertEquals(mapOf(c.supplier to 0L, other to 0L), balancesIn(before), "visible, 0 before any invoice")
        assertEquals(0L, JsonPath.read<Number>(before, "$.payablesTotal").toLong())

        val first = c.recorded(c.body(listOf(c.expense(112_000))))
        c.recorded(c.body(listOf(c.expense(5_600)), supplier = other))
        val after =
            buyer
                .get(suppliers)
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertEquals(mapOf(c.supplier to 112_000L, other to 5_600L), balancesIn(after))
        assertEquals(117_600L, JsonPath.read<Number>(after, "$.payablesTotal").toLong())
        assertEquals(c.balance(), balancesIn(after)[c.supplier], "the stored C-004 figure")

        // The total is the company's, whatever the filters keep: a status no supplier has still answers the whole.
        val filtered =
            buyer
                .get(suppliers, "status" to "PENDIENTE_VALIDACION")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertTrue(balancesIn(filtered).isEmpty())
        assertEquals(117_600L, JsonPath.read<Number>(filtered, "$.payablesTotal").toLong())

        c.voided(first)
        val voided =
            buyer
                .get(suppliers)
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertEquals(mapOf(c.supplier to 0L, other to 5_600L), balancesIn(voided), "the void lowers the balance by its total")
        assertEquals(5_600L, JsonPath.read<Number>(voided, "$.payablesTotal").toLong())
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-SUP-001-09 no balance for a reader without supplier_invoice read`() {
        val c = company()
        c.recorded(c.body(listOf(c.expense(112_000))))
        val body =
            c.logistics
                .get(suppliers)
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        val balances = balancesIn(body)
        assertTrue(balances.isNotEmpty())
        assertTrue(balances.values.all { it == null }, "null, not 0: the reader is not told there is nothing")
        assertTrue(JsonPath.read<Map<String, Any?>>(body, "$").containsKey("payablesTotal"), "the field is there")
        assertNull(JsonPath.read<Any?>(body, "$.payablesTotal"))
        assertTrue(JsonPath.read<Map<String, Any?>>(body, "$.items[0]").containsKey("payablesBalance"), "the field is there")
    }

    @Test
    fun `TC-SUP-001-10 tenant isolation of the balances and the total`() {
        val a = company()
        val b = company()
        a.recorded(a.body(listOf(a.expense(112_000))))
        b.recorded(b.body(listOf(b.expense(5_600))))
        val body =
            b
                .buyer()
                .get(suppliers)
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        val balances = balancesIn(body)
        assertEquals(setOf(b.supplier), balances.keys, "only B's suppliers")
        assertEquals(5_600L, balances[b.supplier])
        assertEquals(5_600L, JsonPath.read<Number>(body, "$.payablesTotal").toLong(), "B's total, A's invoice not in it")
        b.buyer().get("$suppliers/${a.supplier}").andExpect(status().isNotFound)
    }

    @Test
    fun `TC-SUP-002-06 the supplier's balance on its page, and null without supplier_invoice read`() {
        val c = company()
        c.recorded(c.body(listOf(c.expense(112_000))))
        c.recorded(c.body(listOf(c.expense(11_200))))
        assertEquals(
            123_200L,
            c
                .buyer()
                .get("$suppliers/${c.supplier}")
                .andExpect(status().isOk)
                .read<Number>("$.payablesBalance")
                .toLong(),
        )
        val hidden =
            c.logistics
                .get("$suppliers/${c.supplier}")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertTrue(JsonPath.read<Map<String, Any?>>(hidden, "$").containsKey("payablesBalance"))
        assertNull(JsonPath.read<Any?>(hidden, "$.payablesBalance"))
        val fresh = c.supplier()
        assertEquals(
            0L,
            c
                .buyer()
                .get("$suppliers/$fresh")
                .read<Number>("$.payablesBalance")
                .toLong(),
            "no invoice yet: 0",
        )
    }
}
