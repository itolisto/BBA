package com.bbacore.inventory.inv

import com.bbacore.inventory.api.ProductHistory
import com.bbacore.inventory.api.ProductHistorySource
import com.bbacore.inventory.api.Products
import com.bbacore.inventory.api.StockDocument
import com.bbacore.inventory.api.StockDocumentType
import com.bbacore.inventory.api.StockEntries
import com.bbacore.inventory.api.StockEntryLine
import com.bbacore.inventory.api.StockExitLine
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * UC-INV-005 as revised by slice 12a (stage 2b): a product's kind changes only while it has no history (BR-INV-010), and the writers
 * that read a kind check it again under their lock (`INV_PRODUCT_KIND_CHANGED`). The purchase and sale lines are tested in their
 * modules (TC-INV-005-15, TC-INV-005-16): this module's tests stand in for them with a test [ProductHistory].
 */
@Import(ProductKindApiTest.Histories::class)
class ProductKindApiTest : AbstractApiTest() {
    private val path = "/api/v1/products"

    /** What `purchasing` and `sales` answer in the application, for the products put here. */
    class UpperLines {
        val products: MutableSet<UUID> = ConcurrentHashMap.newKeySet()
    }

    @TestConfiguration
    class Histories {
        @Bean
        fun upperLines() = UpperLines()

        @Bean
        fun upperHistory(lines: UpperLines) =
            object : ProductHistory {
                override fun sources(productId: UUID): Set<ProductHistorySource> =
                    if (productId in lines.products) setOf(ProductHistorySource.SALE, ProductHistorySource.PURCHASE_ORDER) else emptySet()
            }
    }

    @Autowired private lateinit var upper: UpperLines

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var stock: StockEntries

    @Autowired private lateinit var productRefs: Products

    private fun company() = InventoryCompany { tenant, permissions -> signedIn(tenant, *permissions) }

    @Test
    fun `TC-INV-005-07 the kind changes only without history`() {
        val c = company()
        val goods = c.product()
        val service = c.product(""""kind":"SERVICIO"""")
        val moved = c.product()
        c.opening(moved, c.b1, 3, 100)
        val transferred = c.product()
        c.opening(transferred, c.b1, 3, 100)
        c.admin
            .post(
                "/api/v1/stock-transfers",
                """{"originBranchId":"${c.b1}","destinationBranchId":"${c.b2}","lines":[{"productId":"$transferred","quantity":1000}]}""",
                key(),
            ).andExpect(status().isCreated)
        val elsewhere = c.product()
        upper.products += UUID.fromString(elsewhere)

        val changed = c.admin.patch("$path/$goods", """{"kind":"SERVICIO"}""", "\"1\"").andExpect(status().isOk)
        assertEquals("SERVICIO", changed.read<String>("$.kind"))
        assertEquals(2, changed.read<Int>("$.version"))
        c.admin.patch("$path/$service", """{"kind":"PRODUCTO"}""", "\"1\"").andExpect(status().isOk)
        val event = auditEvents(c.tenant, "product.update").first { it.entityId == UUID.fromString(goods) }
        assertTrue(event.before!!.contains("PRODUCTO") && event.after!!.contains("SERVICIO"), event.after)

        fun history(id: String) =
            c.admin
                .patch("$path/$id", """{"kind":"SERVICIO"}""", "\"1\"")
                .expectError(409, "INV_PRODUCT_HAS_HISTORY")
                .read<List<String>>("$.params.history")
        assertEquals(listOf("STOCK_MOVEMENT"), history(moved))
        assertEquals(listOf("STOCK_MOVEMENT", "STOCK_TRANSFER"), history(transferred))
        assertEquals(listOf("PURCHASE_ORDER", "SALE"), history(elsewhere), "the upper modules' sources, in the fixed order")
        listOf(moved, transferred, elsewhere).forEach { assertEquals("PRODUCTO", c.admin.get("$path/$it").read<String>("$.kind")) }
        // The stored kind again is no change, so no history is asked.
        c.admin
            .patch("$path/$moved", """{"kind":"PRODUCTO"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.version").value(1))

        // The database refuses the same change to the owner; a product without history changes.
        fun owner(sql: String) = TestTenants.asOwner(c.tenant) { it.prepareStatement(sql).use { s -> s.executeUpdate() } }
        refused("23514", "stock history") { owner("UPDATE product SET kind = 'SERVICIO', version = version + 1 WHERE id = '$moved'") }
        refused("23514", "stock history") {
            owner("UPDATE product SET kind = 'SERVICIO', version = version + 1 WHERE id = '$transferred'")
        }
        owner("UPDATE product SET kind = 'PRODUCTO', version = version + 1 WHERE id = '$goods'")
        refused("23514", "never change") { owner("UPDATE product SET code = 'OTRO', version = version + 1 WHERE id = '$goods'") }
    }

    @Test
    fun `TC-INV-002-05 the product's history, for who may change its kind`() {
        val c = company()
        val clean = c.product()
        val moved = c.product(code = "HIST-1")
        c.opening(moved, c.b1, 3, 100)
        val elsewhere = c.product()
        upper.products += UUID.fromString(elsewhere)

        c.admin.get("$path/$clean").andExpect(jsonPath("$.history").isEmpty)
        assertEquals(listOf("STOCK_MOVEMENT"), c.admin.get("$path/$moved").read<List<String>>("$.history"))
        assertEquals(listOf("PURCHASE_ORDER", "SALE"), c.admin.get("$path/$elsewhere").read<List<String>>("$.history"))
        // Not for a reader without product.update, nor in the list.
        assertNull(signedIn(c.tenant, "product.read").get("$path/$moved").read<Any?>("$.history"))
        assertNull(c.admin.get("$path?q=HIST-1").read<Any?>("$.items[0].history"))
    }

    @Test
    fun `TC-INV-005-13 a change to SERVICIO clears nothing itself`() {
        val c = company()
        val chart = LedgerSeed.chart(c.tenant)
        val admin = signedIn(c.tenant, PRODUCT_READ, PRODUCT_CREATE, PRODUCT_UPDATE, ITEM_ACCOUNT_UPDATE)
        val withMinimum = c.product(""""minimum":5000""")
        val withAccounts =
            c.product(
                """"inventoryAccountId":"${chart.getValue("113010201")}","costAccountId":"${chart.getValue("511010101")}"""",
                by = admin,
            )

        val minimum = admin.patch("$path/$withMinimum", """{"kind":"SERVICIO"}""", "\"1\"").expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("minimum"), minimum.fieldNames())
        assertEquals(listOf("NOT_ALLOWED_VALUE"), minimum.fieldCodes())
        val accounts = admin.patch("$path/$withAccounts", """{"kind":"SERVICIO"}""", "\"1\"").expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("costAccountId", "inventoryAccountId"), accounts.fieldNames().sorted())
        val clearing = """{"kind":"SERVICIO","inventoryAccountId":null,"costAccountId":null}"""
        c.admin
            .patch("$path/$withAccounts", clearing, "\"1\"")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("item_account.update"))
        val service = admin.patch("$path/$withAccounts", clearing, "\"1\"").andExpect(status().isOk)
        assertEquals("SERVICIO", service.read<String>("$.kind"))
        assertEquals(null, service.read<Any?>("$.effective.inventoryAccount"))
        assertEquals(null, service.read<Any?>("$.effective.costAccount"))
        admin.patch("$path/$withMinimum", """{"kind":"SERVICIO","minimum":0}""", "\"1\"").andExpect(status().isOk)
    }

    @Test
    fun `TC-INV-005-14 writers check the kind under their lock`() {
        val c = company()
        val service = UUID.fromString(c.product(""""kind":"SERVICIO"""", code = "SRV-1"))
        val goods = UUID.fromString(c.product(code = "GDS-1"))
        val actor = UUID.randomUUID()
        val date = LocalDate.of(2026, 1, 5)

        fun changed(block: () -> Unit): Map<String, Any?> {
            val failure = runCatching { tenantTransaction.execute(c.tenant, block) }.exceptionOrNull()
            assertTrue(failure is ApiException, "expected INV_PRODUCT_KIND_CHANGED, got $failure")
            failure as ApiException
            assertEquals("INV_PRODUCT_KIND_CHANGED", failure.errorCode.code)
            return failure.params
        }
        val invoice = StockDocument(StockDocumentType.SUPPLIER_INVOICE, UUID.randomUUID(), "CMP-TEST")
        assertEquals(
            mapOf("product" to "SRV-1"),
            changed { stock.purchaseIn(invoice, c.b1, date, listOf(StockEntryLine(service, 1000, 100)), actor) },
        )
        val sale = StockDocument(StockDocumentType.SALE, UUID.randomUUID(), "VTA-TEST")
        assertEquals(mapOf("product" to "SRV-1"), changed { stock.saleOut(sale, c.b1, date, listOf(StockExitLine(service, 1000)), actor) })
        assertEquals(mapOf("product" to "GDS-1"), changed { productRefs.shareServices(listOf(service, goods)) })
        tenantTransaction.execute(c.tenant) { productRefs.shareServices(listOf(service)) }
        TestTenants.asOwner(c.tenant) { connection ->
            connection.prepareStatement("SELECT count(*) FROM stock_movement WHERE tenant_id = ?").use {
                it.setObject(1, c.tenant)
                it.executeQuery().use { rs ->
                    rs.next()
                    assertEquals(0, rs.getInt(1), "no movement written")
                }
            }
        }
    }

    /** [block] fails with the database's [state] and a message containing [text]: not any failure. */
    private fun refused(
        state: String,
        text: String,
        block: () -> Unit,
    ) {
        val failure = runCatching(block).exceptionOrNull()
        val refusal = generateSequence(failure) { it.cause }.filterIsInstance<java.sql.SQLException>().firstOrNull()
        assertTrue(refusal != null, "the database should have refused it, but got $failure")
        assertEquals(state, refusal!!.sqlState, refusal.message)
        assertTrue(refusal.message!!.contains(text), "expected '$text' in: ${refusal.message}")
    }

    private companion object {
        const val ITEM_ACCOUNT_UPDATE = "item_account.update"
    }
}
