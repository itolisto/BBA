package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * TC-INV-005-15 (slice 12a stage 2b): a product named by a purchase order line or a supplier invoice line keeps its kind
 * (BR-INV-010); the API asks `purchasing` through `inventory.api.ProductHistory`, and the database refuses the same change for the
 * owner (`V20261202100000__pur_product_kind_history`). TC-PAY-003-34 (UC-PAY-003 E18): a good whose kind changes while an invoice
 * of it is being recorded.
 */
class ProductKindPurchaseApiTest : AbstractApiTest() {
    @Test
    fun `TC-INV-005-15 purchase lines are history`() {
        val c = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })
        val editor = signedIn(c.tenant, "product.read", "product.update")
        val ordered = c.product()
        c.po
            .create(c.po.body(listOf(c.po.inventory(ordered))))
            .andExpect(status().isCreated)
        val invoiced = c.product()
        c.recorded(c.body(listOf(c.inventory(invoiced))))
        val free = c.product()

        // The invoice fixed its product's inventory account (slice 12b), which raised its version.
        fun version(product: Any) = editor.get("/api/v1/products/$product").read<Number>("$.version")

        fun history(product: Any) =
            editor
                .patch("/api/v1/products/$product", """{"kind":"SERVICIO"}""", "\"${version(product)}\"")
                .expectError(409, "INV_PRODUCT_HAS_HISTORY")
                .read<List<String>>("$.params.history")
        assertEquals(listOf("PURCHASE_ORDER"), history(ordered))
        assertEquals(listOf("STOCK_MOVEMENT", "SUPPLIER_INVOICE"), history(invoiced))
        editor.patch("/api/v1/products/$free", """{"kind":"SERVICIO"}""", "\"1\"").andExpect(status().isOk)

        // The database refuses it for the owner too: the order line's product has no stock history, so this is purchasing's trigger.
        val message = c.ownerError("UPDATE product SET kind = 'SERVICIO', version = version + 1 WHERE id = '$ordered'")
        assertNotNull(message)
        assertTrue(message!!.contains("purchase lines"), message)
        assertNull(c.ownerError("UPDATE product SET kind = 'PRODUCTO', version = version + 1 WHERE id = '$free'"))
    }

    @Test
    fun `TC-PAY-003-34 a good that becomes a service while the invoice is recorded`() {
        val c = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) })
        val goods = c.product()
        c.accountant.hashCode() // signed in before the race
        val answer = whileKindChanges(c.tenant, goods, "SERVICIO") { c.record(c.body(listOf(c.inventory(goods)))) }
        answer.expectError(409, "INV_PRODUCT_KIND_CHANGED")
        assertTrue(answer.read<String>("$.params.product").startsWith("P-"), answer.andReturn().response.contentAsString)
        assertEquals(0L, c.appCount("SELECT count(*) FROM supplier_invoice"), "nothing saved")
        // Recorded again, the invoice reads the new kind and refuses the line (E3).
        c.record(c.body(listOf(c.inventory(goods)))).expectError(400, "VALIDATION_FAILED")
    }

    /**
     * [request] issued while an owner transaction of [tenant] holds a change of [product]'s kind to [kind], uncommitted (a product
     * without history, UC-INV-005 A3): the request starts once the change holds the product, the change commits once the request
     * waits for a lock (`pg_locks`), and the request's answer comes back.
     */
    private fun whileKindChanges(
        tenant: UUID,
        product: UUID,
        kind: String,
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
                connection.createStatement().use {
                    it.execute("UPDATE product SET kind = '$kind', version = version + 1 WHERE id = '$product'")
                }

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
