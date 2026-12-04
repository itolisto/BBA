package com.bbacore.inventory.inv

import com.bbacore.inventory.api.ItemAccounts
import com.bbacore.inventory.api.Products
import com.bbacore.inventory.api.StockDocument
import com.bbacore.inventory.api.StockDocumentType
import com.bbacore.inventory.api.StockEntries
import com.bbacore.inventory.api.StockExitLine
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/** UC-INV-001, 004 and 005 as revised by slice 12a-2 stage 2: the use flags of an item (BR-INV-017). */
class ProductFlagsApiTest : AbstractApiTest() {
    private val products = "/api/v1/products"

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var stock: StockEntries

    @Autowired private lateinit var productRefs: Products

    @Autowired private lateinit var itemAccounts: ItemAccounts

    private fun company() = InventoryCompany { tenant, permissions -> signedIn(tenant, *permissions) }

    @Test
    fun `TC-INV-004-15 the flags' defaults and validation`() {
        val c = company()
        val good = c.admin.get("$products/${c.product(code = "G-1")}").andExpect(status().isOk)
        assertEquals(listOf(true, true, false), listOf("purchasable", "sellable", "consumable").map { good.read<Boolean>("$.$it") })
        val service = c.admin.get("$products/${c.product(""""kind":"SERVICIO"""", code = "S-1")}").andExpect(status().isOk)
        assertEquals(listOf(false, true, false), listOf("purchasable", "sellable", "consumable").map { service.read<Boolean>("$.$it") })
        listOf("purchasable", "consumable").forEachIndexed { index, flag ->
            val refused =
                c.admin
                    .post(products, """{"origin":"LOCAL","code":"S-X$index","name":"x","kind":"SERVICIO","$flag":true}""", key())
                    .expectError(400, "VALIDATION_FAILED")
            assertEquals(listOf(flag), refused.fieldNames())
            assertEquals(listOf("NOT_ALLOWED_VALUE"), refused.fieldCodes())
        }
        assertEquals(
            listOf("REQUIRED"),
            c.admin.post(products, """{"origin":"LOCAL","code":"N-1","name":"x","sellable":null}""", key()).fieldCodes(),
        )
        val off = c.product(""""sellable":false""", code = "G-2")
        assertEquals(false, c.admin.get("$products/$off").read<Boolean>("$.sellable"))
        val after = auditEvents(c.tenant, "product.create").last().after!!
        assertTrue(after.contains("\"sellable\": false"), after)
    }

    @Test
    fun `TC-INV-001-08 use and origin filters`() {
        val c = company()
        val both = c.product(""""origin":"IMPORTADO"""", code = "A-1")
        val noBuy = c.product(""""purchasable":false""", code = "A-2")
        val noSell = c.product(""""sellable":false""", code = "A-3")
        val service = c.product(""""kind":"SERVICIO"""", code = "A-4")
        // A product from before 12a-2, with no origin, as the owner writes it.
        val legacy = UUID.randomUUID().toString()
        TestTenants.asOwner(c.tenant) { connection ->
            connection.createStatement().use {
                it.execute(
                    "INSERT INTO product (id, tenant_id, code, name, kind) VALUES ('$legacy', '${c.tenant}', 'A-5', 'x', 'PRODUCTO')",
                )
                it.execute(
                    "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('${c.tenant}', '$legacy', 0, 1)",
                )
            }
        }

        fun ids(query: String): List<String> =
            c.admin
                .get("$products?$query")
                .andExpect(status().isOk)
                .read("$.items[*].id")
        assertEquals(listOf(both, noSell, legacy), ids("purchasable=true"))
        assertEquals(listOf(noSell), ids("sellable=false"))
        assertEquals(listOf(both, noBuy, noSell, service, legacy), ids("consumable=false"))
        assertEquals(listOf(both), ids("origin=IMPORTADO"))
        assertEquals(listOf(noBuy, noSell, service), ids("origin=LOCAL"))
        c.admin.get("$products?purchasable=maybe").expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get("$products?origin=OTRO").expectError(400, "QUERY_PARAM_INVALID")
        val item = c.admin.get("$products?q=A-2").andExpect(status().isOk)
        assertEquals(false, item.read<Boolean>("$.items[0].purchasable"))
        assertEquals("LOCAL", item.read<String>("$.items[0].origin"))
    }

    @Test
    fun `TC-INV-005-21 the flags follow the kind`() {
        val c = company()
        val id = c.product(""""consumable":true""", code = "K-1")
        val service = c.admin.patch("$products/$id", """{"kind":"SERVICIO"}""", "\"1\"").andExpect(status().isOk)
        assertEquals(listOf(false, false), listOf("purchasable", "consumable").map { service.read<Boolean>("$.$it") })
        val event = auditEvents(c.tenant, "product.update").last().after!!
        assertTrue(event.contains("\"purchasable\": false") && event.contains("\"consumable\": false"), event)
        val good = c.admin.patch("$products/$id", """{"kind":"PRODUCTO"}""", "\"2\"").andExpect(status().isOk)
        assertEquals(true, good.read<Boolean>("$.purchasable"))
        assertEquals(false, good.read<Boolean>("$.consumable"))
        val other = c.product(""""kind":"SERVICIO"""", code = "K-2")
        assertEquals(
            listOf("NOT_ALLOWED_VALUE"),
            c.admin
                .patch("$products/$other", """{"purchasable":true}""", "\"1\"")
                .expectError(400, "VALIDATION_FAILED")
                .fieldCodes(),
        )
        assertEquals(
            listOf("NOT_ALLOWED_VALUE"),
            c.admin
                .patch("$products/$id", """{"kind":"SERVICIO","consumable":true}""", "\"3\"")
                .expectError(400, "VALIDATION_FAILED")
                .fieldCodes(),
        )
        // The database: a service is never for purchase.
        val failure =
            runCatching {
                TestTenants.asOwner(c.tenant) { connection ->
                    connection.createStatement().use {
                        it.execute("UPDATE product SET purchasable = true, version = version + 1 WHERE id = '$other'")
                    }
                }
            }.exceptionOrNull()
        val refusal = generateSequence(failure) { it.cause }.filterIsInstance<java.sql.SQLException>().firstOrNull()
        assertTrue(refusal?.message?.contains("product_service_flags_ck") == true, "expected the check, got $failure")
    }

    @Test
    fun `TC-INV-005-24 writers check the flags under their lock`() {
        val c = company()
        val good = UUID.fromString(c.product(code = "GDS-1"))
        val service = UUID.fromString(c.product(""""kind":"SERVICIO"""", code = "SRV-1"))
        c.opening(good.toString(), c.b1, 3, 100)

        fun patch(
            id: UUID,
            body: String,
        ) {
            val version = c.admin.get("$products/$id").read<Int>("$.version")
            c.admin.patch("$products/$id", body, "\"$version\"").andExpect(status().isOk)
        }
        patch(good, """{"sellable":false,"purchasable":false}""")
        patch(service, """{"sellable":false}""")

        fun refused(block: () -> Unit): Pair<String, Map<String, Any?>> {
            val failure = runCatching { tenantTransaction.execute(c.tenant, block) }.exceptionOrNull()
            assertTrue(failure is ApiException, "expected a refusal, got $failure")
            failure as ApiException
            return failure.errorCode.code to failure.params
        }
        val sale = StockDocument(StockDocumentType.SALE, UUID.randomUUID(), "VTA-TEST")
        val date = LocalDate.of(2026, 1, 5)
        assertEquals(
            "INV_PRODUCT_NOT_FOR_SALE" to mapOf("product" to "GDS-1"),
            refused { stock.saleOut(sale, c.b1, date, listOf(StockExitLine(good, 1000)), UUID.randomUUID()) },
        )
        assertEquals("INV_PRODUCT_NOT_FOR_SALE" to mapOf("product" to "SRV-1"), refused { productRefs.shareServices(listOf(service)) })
        assertEquals("INV_PRODUCT_NOT_FOR_PURCHASE" to mapOf("product" to "GDS-1"), refused { itemAccounts.fixInventory(listOf(good)) })
        TestTenants.asOwner(c.tenant) { connection ->
            connection.prepareStatement("SELECT count(*) FROM stock_movement WHERE tenant_id = ? AND kind = 'VENTA'").use {
                it.setObject(1, c.tenant)
                it.executeQuery().use { rs ->
                    rs.next()
                    assertEquals(0, rs.getInt(1), "no movement written")
                }
            }
        }
    }

    @Test
    fun `TC-INV-005-22 the flag change waits for a document holding the product`() {
        val c = company()
        val good = c.product(code = "W-1")
        val pool =
            java.util.concurrent.Executors
                .newSingleThreadExecutor()
        try {
            com.bbacore.testsupport.PostgresTestContainer.ownerConnection().use { connection ->
                connection.autoCommit = false
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                    it.setString(1, c.tenant.toString())
                    it.execute()
                }
                connection.createStatement().use { it.execute("SELECT id FROM product WHERE id = '$good' FOR NO KEY UPDATE") }

                fun waiting(): Int =
                    connection.createStatement().use { st ->
                        st.executeQuery("SELECT count(*) FROM pg_locks WHERE NOT granted").use { rs ->
                            rs.next()
                            rs.getInt(1)
                        }
                    }
                val before = waiting()
                val change =
                    pool.submit<Int> {
                        c.admin
                            .patch(
                                "$products/$good",
                                """{"purchasable":false}""",
                                "\"1\"",
                            ).andReturn()
                            .response.status
                    }
                val deadline =
                    System.nanoTime() +
                        java.util.concurrent.TimeUnit.SECONDS
                            .toNanos(4)
                while (waiting() <= before) {
                    check(System.nanoTime() < deadline) { "the change never waited for the product" }
                    Thread.sleep(10)
                }
                assertTrue(!change.isDone, "the change waits while the document holds the product")
                connection.commit()
                assertEquals(200, change.get(60, java.util.concurrent.TimeUnit.SECONDS))
            }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(false, c.admin.get("$products/$good").read<Boolean>("$.purchasable"))
    }
}
