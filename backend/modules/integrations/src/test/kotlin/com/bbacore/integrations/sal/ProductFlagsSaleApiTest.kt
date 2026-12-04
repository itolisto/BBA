package com.bbacore.integrations.sal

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
 * Slice 12a-2 stage 2 (BR-INV-017): a sale's lines name only a product available for sale, checked at validation and again under
 * the lock the sale takes on it (UC-SAL-003 E20); a void returns its stock whatever the flag. Here, beside the simulated certifier.
 */
class ProductFlagsSaleApiTest : SaleTestBase() {
    private fun SalesCompany.notForSale(product: UUID) =
        owner("UPDATE product SET sellable = false, version = version + 1 WHERE id = '$product'")

    private fun ResultActions.refusal(): Map<String, Any?> = expectError(422, "INV_PRODUCT_NOT_FOR_SALE").read("$.params")

    @Test
    fun `TC-SAL-003-33 a product not for sale`() {
        val c = company()
        val off = c.product("PRODUCTO", 5_000).also { c.opening(it, quantity = 10_000, value = 26_000) }
        c.notForSale(off)
        assertEquals(2, c.issue(c.body(listOf(c.line(c.goods), c.line(off)))).refusal()["lineNo"])
        val service = c.product("SERVICIO", 10_000)
        c.notForSale(service)
        assertEquals(1, c.issue(c.body(listOf(c.line(service)))).refusal()["lineNo"])
        assertEquals(1, c.issue(c.cash(listOf(c.line(off)))).refusal()["lineNo"], "at the counter too")
        assertEquals(0L, c.saleCount(), "nothing saved")

        // Turned off between the sale's read and its lock: a good refused under `saleOut`'s lock, a service under `shareServices`',
        // without a line; no number is kept, no stock leaves.
        c.accountant.hashCode() // signed in before the race
        val stock = c.stockOf(c.goods)
        val good =
            whileOwnerHolds(c.tenant, "UPDATE product SET sellable = false, version = version + 1 WHERE id = '${c.goods}'") {
                c.issue(c.body(listOf(c.line(c.goods))))
            }.refusal()
        assertFalse("lineNo" in good, good.toString())
        val other = c.product("SERVICIO", 10_000)
        val serviced =
            whileOwnerHolds(c.tenant, "UPDATE product SET sellable = false, version = version + 1 WHERE id = '$other'") {
                c.issue(c.body(listOf(c.line(other))))
            }.refusal()
        assertFalse("lineNo" in serviced, serviced.toString())
        assertEquals(0L, c.saleCount(), "nothing saved")
        assertEquals(stock, c.stockOf(c.goods), "no stock left")
    }

    @Test
    fun `TC-SAL-004-13 a void returns the stock of a product no longer for sale`() {
        val c = company()
        val before = c.stockOf(c.goods)
        val sale = c.issued(c.body(listOf(c.line(c.goods))))
        c.notForSale(c.goods)
        c.void(sale).andExpect(status().isOk)
        assertEquals(before, c.stockOf(c.goods), "the stock came back")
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
