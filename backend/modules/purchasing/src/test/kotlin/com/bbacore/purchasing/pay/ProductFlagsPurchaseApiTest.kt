package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Slice 12a-2 stage 2 (BR-INV-017): an order's and an invoice's inventory lines name only a product available for purchase,
 * checked at validation and, for an invoice, again under the products' lock (UC-PUR-003 E6, UC-PUR-004 E7, UC-PAY-003 E19).
 */
class ProductFlagsPurchaseApiTest : AbstractApiTest() {
    private val orders = "/api/v1/purchase-orders"

    private fun company() = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })

    private fun PayCompany.notForPurchase(product: UUID) =
        owner("UPDATE product SET purchasable = false, version = version + 1 WHERE id = '$product'")

    private fun ResultActions.refusal(): Map<String, Any?> = expectError(422, "INV_PRODUCT_NOT_FOR_PURCHASE").read("$.params")

    @Test
    fun `TC-PUR-003-09 a product not for purchase`() {
        val c = company()
        val off = c.product()
        c.notForPurchase(off)
        val refused = c.po.create(c.po.body(listOf(c.po.inventory(c.p1), c.po.inventory(off))))
        val params = refused.refusal()
        assertEquals(2, params["lineNo"])
        assertEquals(c.query("SELECT code FROM product WHERE id = ?", off).single()["code"], params["product"])
        assertEquals(0L, c.appCount("SELECT count(*) FROM purchase_order"), "nothing saved")
        c.po.create(c.po.body(listOf(c.po.inventory(c.p1)))).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PUR-004-08 a product not for purchase on a change`() {
        val c = company()
        val good = c.product()
        val stored = c.po.body(listOf(c.po.inventory(good), c.po.expense(5_000)))
        val id =
            c.po
                .create(stored)
                .andExpect(status().isCreated)
                .read<String>("$.id")
        c.notForPurchase(good)
        assertEquals(
            1,
            c.po.buyer
                .put("$orders/$id", c.po.body(listOf(c.po.inventory(good), c.po.expense(6_000))), "\"1\"") // A1 skips an unchanged body
                .refusal()["lineNo"],
        )
        c.po.buyer
            .put("$orders/$id", c.po.body(listOf(c.po.expense(5_000))), "\"1\"")
            .andExpect(status().isOk)
    }

    @Test
    fun `TC-PAY-003-38 a product not for purchase`() {
        val c = company()
        val ordered = c.product()
        val order = c.approvedOrder(listOf(c.po.inventory(ordered)))
        c.notForPurchase(ordered)
        // An order approved before the flag was turned off is no exception (user, 2026-12-03).
        val billed = c.record(c.body(listOf(c.inventory(ordered, orderLine = 1)), order = order)).refusal()
        assertEquals(1, billed["lineNo"])
        val other = c.product()
        c.notForPurchase(other)
        assertEquals(2, c.record(c.body(listOf(c.inventory(c.p1), c.inventory(other)))).refusal()["lineNo"])

        // Turned off between the invoice's read and its lock: refused under `fixInventory`'s lock, without a line.
        val good = c.product()
        c.accountant.hashCode() // signed in before the race
        val raced =
            whileOwnerHolds(c.tenant, "UPDATE product SET purchasable = false, version = version + 1 WHERE id = '$good'") {
                c.record(c.body(listOf(c.inventory(good))))
            }.refusal()
        assertFalse("lineNo" in raced, raced.toString())
        assertEquals(0L, c.appCount("SELECT count(*) FROM supplier_invoice"), "nothing saved by a refusal")

        c.owner("UPDATE product SET purchasable = true, version = version + 1 WHERE id = '$ordered'")
        c.record(c.body(listOf(c.inventory(ordered, orderLine = 1)), order = order)).andExpect(status().isCreated)
    }

    /**
     * [request] issued while an owner transaction of [tenant] holds [sql] on a product, uncommitted: the request starts once the
     * statement holds the product, the statement commits once the request waits for a lock (`pg_locks`), and the answer comes back.
     */
    private fun whileOwnerHolds(
        tenant: UUID,
        sql: String,
        request: () -> ResultActions,
    ): ResultActions {
        val pool = Executors.newSingleThreadExecutor()
        try {
            PostgresTestContainer.ownerConnection().use { connection ->
                connection.autoCommit = false
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                    it.setString(1, tenant.toString())
                    it.execute()
                }
                connection.createStatement().use { it.execute(sql) }

                fun waiting(): Int =
                    connection.createStatement().use { st ->
                        st.executeQuery("SELECT count(*) FROM pg_locks WHERE NOT granted").use { rs ->
                            rs.next()
                            rs.getInt(1)
                        }
                    }
                val before = waiting()
                val future = pool.submit<ResultActions> { request() }
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4)
                while (waiting() <= before) {
                    check(System.nanoTime() < deadline) { "the request never waited for the product" }
                    Thread.sleep(10)
                }
                connection.commit()
                return future.get(60, TimeUnit.SECONDS)
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
