package com.bbacore.integrations.sal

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
 * TC-INV-005-16 (slice 12a stage 2b): a product named by a sale line, a service included, keeps its kind (BR-INV-010); the API asks
 * `sales` through `inventory.api.ProductHistory`, and the database refuses the same change for the owner
 * (`V20261202100100__sal_product_kind_history`). TC-SAL-003-30 (UC-SAL-003 E19): a service whose kind changes while a sale of it
 * is being issued. Here, beside the simulated certifier, as every sale test.
 */
class ProductKindSaleApiTest : SaleTestBase() {
    @Test
    fun `TC-INV-005-16 sale lines are history`() {
        val c = company()
        val editor = signedIn(c.tenant, "product.read", "product.update")
        val sold = c.product("SERVICIO")
        c.issued(c.body(listOf(c.line(sold))))
        val unsold = c.product("SERVICIO")

        val refused =
            editor
                .patch("/api/v1/products/$sold", """{"kind":"PRODUCTO"}""", "\"1\"")
                .expectError(409, "INV_PRODUCT_HAS_HISTORY")
        assertEquals(listOf("SALE"), refused.read<List<String>>("$.params.history"))
        editor.patch("/api/v1/products/$unsold", """{"kind":"PRODUCTO"}""", "\"1\"").andExpect(status().isOk)

        // A service moves no stock, so this is the sales trigger refusing it for the owner.
        val message = c.ownerError("UPDATE product SET kind = 'PRODUCTO', version = version + 1 WHERE id = '$sold'")
        assertNotNull(message)
        assertTrue(message!!.contains("sale lines"), message)
        assertNull(c.ownerError("UPDATE product SET kind = 'SERVICIO', version = version + 1 WHERE id = '$unsold'"))
    }

    @Test
    fun `TC-SAL-003-30 a service that becomes a good while the sale is issued`() {
        val c = company()
        val service = c.product("SERVICIO")
        c.accountant.hashCode() // signed in before the race
        val answer = whileKindChanges(c.tenant, service, "PRODUCTO") { c.issue(c.body(listOf(c.line(service)))) }
        answer.expectError(409, "INV_PRODUCT_KIND_CHANGED")
        assertTrue(answer.read<String>("$.params.product").startsWith("P-"), answer.body())
        assertEquals(0L, c.saleCount(), "nothing saved")
        // Issued again, the sale reads the new kind: a good without stock is refused for its stock, not for its kind.
        c.issue(c.body(listOf(c.line(service)))).expectError(422, "INV_INSUFFICIENT_STOCK")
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
