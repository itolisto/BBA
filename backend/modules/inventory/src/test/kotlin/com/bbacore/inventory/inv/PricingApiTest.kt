package com.bbacore.inventory.inv

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.ZoneId
import java.util.UUID

/** UC-INV-023..028 (slice 12d): prices per branch, base and tier prices, the price history and the associate rate. */
class PricingApiTest : AbstractApiTest() {
    private val list = "/api/v1/sale-prices"
    private val history = "/api/v1/price-changes"
    private val settings = "/api/v1/price-settings"

    private fun company() = InventoryCompany { tenant, permissions -> signedIn(tenant, *permissions) }

    private fun branchPrice(
        product: String,
        branch: UUID,
    ) = "/api/v1/products/$product/branch-prices/$branch"

    private fun tiers(product: String) = "/api/v1/products/$product/price-tiers"

    private fun base(price: Long) = """"priceTiers":[{"fromQuantity":0,"unitPrice":$price}]"""

    // ---- UC-INV-023 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-023-01 the list at a branch, its source, associate price and margins`() {
        val c = company()
        val a = c.product(base(1120), code = "A-1")
        val b = c.product(""""priceTiers":[{"fromQuantity":0,"unitPrice":2000},{"fromQuantity":10000,"unitPrice":1800}]""", code = "B-1")
        c.product(""""kind":"SERVICIO",${base(5000)}""", code = "S-1")
        c.opening(a, c.b1, 10, 800)
        c.admin
            .put(branchPrice(b, c.b1), """{"unitPrice":2240,"reason":"Precio de la zona"}""", "\"0\"")
            .andExpect(status().isOk)
        val page = c.admin.get(list, "branchId" to c.b1.toString()).andExpect(status().isOk)
        assertEquals(listOf("A-1", "B-1", "S-1"), page.read<List<String>>("$.items[*].product.code"))
        assertEquals(500, page.read<Int>("$.storeDiscountBp"))
        assertEquals(1200, page.read<Int>("$.vatRateBp"))
        // A-1: 1 120 with IVA is 1 000 net; cost 800 gives 20 %; the associate price 1 064 is 950 net, (950 − 800) / 950 = 15.79 %.
        assertEquals(1120, page.read<Int>("$.items[0].listPrice"))
        assertEquals("TIER", page.read<String>("$.items[0].source"))
        assertEquals(1064, page.read<Int>("$.items[0].storePrice"))
        assertEquals(800, page.read<Int>("$.items[0].averageCost"))
        assertEquals(2000, page.read<Int>("$.items[0].publicMarginBp"))
        assertEquals(1579, page.read<Int>("$.items[0].storeMarginBp"))
        assertEquals(0, page.read<Int>("$.items[0].branchPriceVersion"))
        // B-1: the branch's own price replaces its tiers there.
        assertEquals(2240, page.read<Int>("$.items[1].listPrice"))
        assertEquals("BRANCH", page.read<String>("$.items[1].source"))
        assertEquals(true, page.read<Boolean>("$.items[1].tiered"))
        assertEquals(1, page.read<Int>("$.items[1].branchPriceVersion"))
        assertNull(page.read<Any?>("$.items[1].averageCost"))
        assertNull(page.read<Any?>("$.items[2].averageCost"))
        // At another branch, B-1 is at its tier again.
        val other = c.admin.get(list, "branchId" to c.b2.toString())
        assertEquals(listOf(2000), other.read<List<Int>>("$.items[?(@.product.code == 'B-1')].listPrice"))
        assertEquals("TIER", other.read<List<String>>("$.items[?(@.product.code == 'B-1')].source").single())
        assertEquals(
            listOf("S-1"),
            c.admin.get(list, "branchId" to c.b1.toString(), "q" to "s-1").read<List<String>>("$.items[*].product.code"),
        )
    }

    @Test
    fun `TC-INV-023-02 without stock_cost read, no cost and no margins, inactive and unsellable products left out`() {
        val c = company()
        val a = c.product(base(1120), code = "A-1")
        val gone = c.product(base(500), code = "Z-1")
        c.opening(a, c.b1, 10, 800)
        c.admin.patch("/api/v1/products/$gone", """{"active":false}""", "\"${c.version(gone)}\"").andExpect(status().isOk)
        val reader = signedIn(c.tenant, PRODUCT_READ)
        val page = reader.get(list, "branchId" to c.b1.toString()).andExpect(status().isOk)
        assertEquals(listOf("A-1"), page.read<List<String>>("$.items[*].product.code"))
        assertNull(page.read<Any?>("$.items[0].averageCost"))
        assertNull(page.read<Any?>("$.items[0].publicMarginBp"))
        assertNull(page.read<Any?>("$.items[0].storeMarginBp"))
        assertEquals(1064, page.read<Int>("$.items[0].storePrice"))
    }

    @Test
    fun `TC-INV-023-03 sort by name with a tie, paging, bad sort, branch required, unknown branch, permission`() {
        val c = company()
        val same = { code: String ->
            c.admin
                .post("/api/v1/products", """{"origin":"LOCAL","code":"$code","name":"Igual"}""", key())
                .andExpect(status().isCreated)
                .read<String>("$.id")
        }
        val x = same("X-1")
        val y = same("Y-1")
        c.product(code = "A-9")
        val byName = c.admin.get(list, "branchId" to c.b1.toString(), "sort" to "name").read<List<String>>("$.items[*].product.id")
        assertEquals(listOf(x, y).sorted(), byName.take(2))
        val first = c.admin.get(list, "branchId" to c.b1.toString(), "size" to "2")
        assertEquals(listOf("A-9", "X-1"), first.read<List<String>>("$.items[*].product.code"))
        assertEquals(true, first.read<Boolean>("$.page.hasNext"))
        val second = c.admin.get(list, "branchId" to c.b1.toString(), "size" to "2", "page" to "2")
        assertEquals(listOf("Y-1"), second.read<List<String>>("$.items[*].product.code"))
        c.admin.get(list, "branchId" to c.b1.toString(), "sort" to "price").expectError(400, "SORT_FIELD_INVALID")
        c.admin.get(list).expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get(list, "branchId" to "nope").expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get(list, "branchId" to UUID.randomUUID().toString()).expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(c.tenant, STOCK_READ).get(list, "branchId" to c.b1.toString()).expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-INV-023-04 another company's branch and products are not seen`() {
        val a = company()
        val b = company()
        a.product(base(100), code = "A-1")
        a.admin.get(list, "branchId" to b.b1.toString()).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(emptyList<String>(), b.admin.get(list, "branchId" to b.b1.toString()).read<List<String>>("$.items[*].product.code"))
    }

    // ---- UC-INV-024 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-024-01 set, change and remove a branch's price, with history, audit and the product page`() {
        val c = company()
        val p = c.product(base(1000))
        val set =
            c.admin
                .put(branchPrice(p, c.b1), """{"unitPrice":1100,"reason":"Precio de la zona"}""", "\"0\"")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"1\""))
        assertEquals(1100, set.read<Int>("$.unitPrice"))
        assertEquals(false, set.read<Boolean>("$.belowCost"))
        c.admin
            .put(branchPrice(p, c.b1), """{"unitPrice":1150,"reason":"Ajuste de mercado"}""", "\"1\"")
            .andExpect(header().string("ETag", "\"2\""))
        val page = c.admin.get("/api/v1/products/$p").andExpect(status().isOk)
        assertEquals(listOf("0101"), page.read<List<String>>("$.branchPrices[*].branch.code"))
        assertEquals(1150, page.read<Int>("$.branchPrices[0].unitPrice"))
        assertEquals(1000, page.read<Int>("$.basePrice"))
        val removed =
            c.admin
                .put(branchPrice(p, c.b1), """{"unitPrice":null,"reason":"Vuelve a la lista"}""", "\"2\"")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"0\""))
        assertNull(removed.read<Any?>("$.unitPrice"))
        assertEquals(
            0,
            c.admin
                .get("/api/v1/products/$p")
                .read<List<Any>>("$.branchPrices")
                .size,
        )
        val rows = c.admin.get(history, "productId" to p, "branchId" to c.b1.toString())
        assertEquals(listOf("Vuelve a la lista", "Ajuste de mercado", "Precio de la zona"), rows.read<List<String>>("$.items[*].reason"))
        assertEquals(listOf(1150), rows.read<List<Int>>("$.items[0].before[*].unitPrice"))
        assertEquals(emptyList<Int>(), rows.read<List<Int>>("$.items[0].after[*].unitPrice"))
        val event = auditEvents(c.tenant, "product.branch_price_update").first()
        assertTrue(event.after!!.contains("Precio de la zona") && event.after!!.contains("0101"), event.after)
    }

    @Test
    fun `TC-INV-024-02 below the average cost, refused until confirmed, a good's price only with stock_cost read`() {
        val c = company()
        val p = c.product(base(2000))
        c.opening(p, c.b1, 10, 1000)
        // 1 120: the associate price 1 064 is 950 net, below the cost of 1 000 (the public 1 000 net is not).
        val refused =
            c.admin
                .put(branchPrice(p, c.b1), """{"unitPrice":1120,"reason":"Liquidación"}""", "\"0\"")
                .expectError(409, "INV_PRICE_BELOW_COST")
        assertEquals("0101", refused.read<String>("$.params.branches[0].branch"))
        assertEquals(1000, refused.read<Int>("$.params.branches[0].averageCost"))
        assertEquals(950, refused.read<Int>("$.params.branches[0].netPrice"))
        val saved =
            c.admin
                .put(branchPrice(p, c.b1), """{"unitPrice":1120,"reason":"Liquidación","confirmBelowCost":true}""", "\"0\"")
                .andExpect(status().isOk)
        assertEquals(true, saved.read<Boolean>("$.belowCost"))
        val row = c.admin.get(history, "productId" to p, "branchId" to c.b1.toString())
        assertEquals(true, row.read<Boolean>("$.items[0].belowCost"))
        assertEquals(1000, row.read<Int>("$.items[0].averageCost"))
        // A good's price needs `stock_cost.read` as well (E6, user decision 2026-12-07): it is checked against the cost.
        val pricer = signedIn(c.tenant, PRODUCT_READ, SALE_PRICE_UPDATE)
        pricer
            .put(branchPrice(p, c.b1), """{"unitPrice":1110,"reason":"Liquidación"}""", "\"1\"")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("stock_cost.read"))
        // The mark stays hidden from a reader without it.
        val reader = signedIn(c.tenant, PRODUCT_READ).get(history, "productId" to p)
        assertNull(reader.read<Any?>("$.items[0].averageCost"))
        assertNull(reader.read<Any?>("$.items[0].belowCost"))
        // A service's price takes `sale_price.update` alone; a service is never checked (BR-INV-026), nor a branch without stock.
        val s = c.product(""""kind":"SERVICIO",${base(100)}""")
        val service = pricer.put(branchPrice(s, c.b1), """{"unitPrice":1,"reason":"Promoción"}""", "\"0\"").andExpect(status().isOk)
        assertNull(service.read<Any?>("$.belowCost"))
        c.admin.put(branchPrice(p, c.b2), """{"unitPrice":1,"reason":"Promoción"}""", "\"0\"").andExpect(status().isOk)
    }

    @Test
    fun `TC-INV-024-03 stale version, body faults, inactive branch, unknown ids, permission`() {
        val c = company()
        val p = c.product(base(1000))
        c.admin.put(branchPrice(p, c.b1), """{"unitPrice":1100,"reason":"Precio"}""", "\"0\"").andExpect(status().isOk)
        val stale =
            c.admin
                .put(
                    branchPrice(p, c.b1),
                    """{"unitPrice":1200,"reason":"Precio"}""",
                    "\"0\"",
                ).expectError(412, "VERSION_CONFLICT")
        assertEquals(1, stale.read<Int>("$.params.current"))
        c.admin.put(branchPrice(p, c.b1), """{"unitPrice":1200,"reason":"Precio"}""").expectError(428, "VERSION_REQUIRED")
        val faults =
            c.admin
                .put(branchPrice(p, c.b2), """{"unitPrice":0,"reason":"no","other":1}""", "\"0\"")
                .expectError(400, "VALIDATION_FAILED")
        assertEquals(setOf("unitPrice", "reason", "other"), faults.fieldNames().toSet())
        val missing = c.admin.put(branchPrice(p, c.b2), """{"reason":"Precio"}""", "\"0\"").expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("REQUIRED"), missing.fieldCodes())
        TestDimensions.setActive(c.tenant, "branch", c.b2, false)
        val inactive =
            c.admin
                .put(branchPrice(p, c.b2), """{"unitPrice":1100,"reason":"Precio"}""", "\"0\"")
                .expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("REFERENCE_INACTIVE"), inactive.fieldCodes())
        c.admin
            .put(
                branchPrice(p, UUID.randomUUID()),
                """{"unitPrice":1100,"reason":"Precio"}""",
                "\"0\"",
            ).expectError(404, "RESOURCE_NOT_FOUND")
        c.admin
            .put(branchPrice(UUID.randomUUID().toString(), c.b1), """{"unitPrice":1100,"reason":"Precio"}""", "\"0\"")
            .expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(c.tenant, PRODUCT_READ, PRODUCT_UPDATE)
            .put(branchPrice(p, c.b1), """{"unitPrice":1300,"reason":"Precio"}""", "\"1\"")
            .expectError(403, "AUTH_FORBIDDEN")
        val other = company()
        other.admin
            .put(
                branchPrice(p, other.b1),
                """{"unitPrice":1300,"reason":"Precio"}""",
                "\"0\"",
            ).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-INV-024-04 the same price changes nothing, no history row`() {
        val c = company()
        val p = c.product(base(1000))
        c.admin.put(branchPrice(p, c.b1), """{"unitPrice":1100,"reason":"Precio"}""", "\"0\"").andExpect(status().isOk)
        c.admin
            .put(branchPrice(p, c.b1), """{"unitPrice":1100,"reason":"Otra vez"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
        c.admin.put(branchPrice(p, c.b2), """{"unitPrice":null,"reason":"Nada que quitar"}""", "\"0\"").andExpect(status().isOk)
        assertEquals(
            1,
            c.admin
                .get(history, "productId" to p, "branchId" to c.b1.toString())
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(
            0,
            c.admin
                .get(history, "productId" to p, "branchId" to c.b2.toString())
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(1, auditEvents(c.tenant, "product.branch_price_update").size)
    }

    // ---- UC-INV-025 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-025-01 change the tiers, the product's version moves, history and audit`() {
        val c = company()
        val p = c.product(base(1000))
        val changed =
            c.admin
                .put(
                    tiers(p),
                    """{"priceTiers":[{"fromQuantity":12000,"unitPrice":900},{"fromQuantity":0,"unitPrice":1050}],"reason":"Lista de enero"}""",
                    "\"1\"",
                ).andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals(1050, changed.read<Int>("$.basePrice"))
        assertEquals(listOf(0, 12000), changed.read<List<Int>>("$.priceTiers[*].fromQuantity"))
        val rows = c.admin.get(history, "productId" to p, "branchId" to "BASE")
        assertEquals(listOf("Lista de enero", null), rows.read<List<String?>>("$.items[*].reason"))
        assertEquals(listOf(1050, 900), rows.read<List<Int>>("$.items[0].after[*].unitPrice"))
        assertEquals(listOf(1000), rows.read<List<Int>>("$.items[0].before[*].unitPrice"))
        assertNull(rows.read<Any?>("$.items[0].branch"))
        val event = auditEvents(c.tenant, "product.price_tiers_update").single()
        assertTrue(event.after!!.contains("Lista de enero"), event.after)
        // The same tiers again change nothing (A1).
        c.admin
            .put(
                tiers(p),
                """{"priceTiers":[{"fromQuantity":0,"unitPrice":1050},{"fromQuantity":12000,"unitPrice":900}],"reason":"Igual"}""",
                "\"2\"",
            ).andExpect(header().string("ETag", "\"2\""))
        assertEquals(1, auditEvents(c.tenant, "product.price_tiers_update").size)
    }

    @Test
    fun `TC-INV-025-02 checked at each branch with stock and no price of its own, against the lowest tier`() {
        val c = company()
        val p = c.product(base(2000))
        c.opening(p, c.b1, 10, 1000)
        c.opening(p, c.b2, 10, 1000)
        c.admin.put(branchPrice(p, c.b2), """{"unitPrice":3000,"reason":"Precio propio"}""", "\"0\"").andExpect(status().isOk)
        val body = """{"priceTiers":[{"fromQuantity":0,"unitPrice":2000},{"fromQuantity":5000,"unitPrice":1120}],"reason":"Mayoreo"}"""
        val refused = c.admin.put(tiers(p), body, "\"1\"").expectError(409, "INV_PRICE_BELOW_COST")
        assertEquals(listOf("0101"), refused.read<List<String>>("$.params.branches[*].branch"))
        assertEquals(1120, refused.read<Int>("$.params.branches[0].unitPrice"))
        c.admin
            .put(tiers(p), body.replace("\"Mayoreo\"", "\"Mayoreo\",\"confirmBelowCost\":true"), "\"1\"")
            .andExpect(status().isOk)
        assertEquals(true, c.admin.get(history, "productId" to p, "branchId" to "BASE").read<Boolean>("$.items[0].belowCost"))
        assertTrue(auditEvents(c.tenant, "product.price_tiers_update").single().after!!.contains("0101"))
        // A good's tiers need `stock_cost.read` as well (E4, user decision 2026-12-07); a service's take `sale_price.update` alone.
        val pricer = signedIn(c.tenant, PRODUCT_READ, SALE_PRICE_UPDATE)
        pricer
            .put(tiers(p), body.replace("1120", "1110"), "\"2\"")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("stock_cost.read"))
        val s = c.product(""""kind":"SERVICIO",${base(100)}""")
        pricer
            .put(tiers(s), """{"priceTiers":[{"fromQuantity":0,"unitPrice":90}],"reason":"Promoción"}""", "\"1\"")
            .andExpect(status().isOk)
    }

    @Test
    fun `TC-INV-025-03 faults, stale version, permission, and PATCH no longer takes tiers`() {
        val c = company()
        val p = c.product(base(1000))
        val noBase =
            c.admin
                .put(tiers(p), """{"priceTiers":[{"fromQuantity":5000,"unitPrice":900}],"reason":"Lista"}""", "\"1\"")
                .expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("NOT_ALLOWED_VALUE"), noBase.fieldCodes())
        val noReason = c.admin.put(tiers(p), """{${base(900)}}""", "\"1\"").expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("reason"), noReason.fieldNames())
        c.admin.put(tiers(p), """{${base(900)},"reason":"Lista"}""", "\"7\"").expectError(412, "VERSION_CONFLICT")
        signedIn(
            c.tenant,
            PRODUCT_READ,
            PRODUCT_UPDATE,
        ).put(tiers(p), """{${base(900)},"reason":"Lista"}""", "\"1\"").expectError(403, "AUTH_FORBIDDEN")
        c.admin
            .put(
                tiers(UUID.randomUUID().toString()),
                """{${base(900)},"reason":"Lista"}""",
                "\"1\"",
            ).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-INV-025-04 the database refuses a price change without its history row, and keeps the history`() {
        val c = company()
        val p = UUID.fromString(c.product(base(1000)))
        val user = TestTenants.query(c.tenant, "SELECT created_by FROM product WHERE id = ?", p).single()["created_by"]
        val change = { branch: String, after: String, reason: String ->
            "INSERT INTO product_price_change (id, tenant_id, product_id, branch_id, before_prices, after_prices, reason, below_cost, " +
                "changed_by, changed_at) VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$p', $branch, '[]', '$after', $reason, false, " +
                "'$user', now())"
        }
        // The application role: the tiers replaced with no history row, or with one whose prices are not the tiers that stay
        // (the tier from 0 stays, so only the history guard can refuse).
        val replace =
            arrayOf(
                "DELETE FROM product_price_tier WHERE product_id = '$p'",
                "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('${c.tenant}', '$p', 0, 5)",
            )
        assertGuard { asApp(c.tenant, *replace) }
        assertGuard { asApp(c.tenant, change("NULL", """[{"fromQuantity":0,"unitPrice":6}]""", "'Lista nueva'"), *replace) }
        asApp(c.tenant, change("NULL", """[{"fromQuantity":0,"unitPrice":5}]""", "'Lista nueva'"), *replace)
        // A branch price, whoever writes, with no history row or one that disagrees; then one that agrees.
        val insert =
            "INSERT INTO product_branch_price (tenant_id, product_id, branch_id, unit_price, created_by, updated_by) " +
                "VALUES ('${c.tenant}', '$p', '${c.b1}', 5, '$user', '$user')"
        assertGuard { TestTenants.asOwner(c.tenant) { it.createStatement().use { st -> st.execute(insert) } } }
        assertGuard {
            TestTenants.asOwner(c.tenant) {
                it.createStatement().use { st ->
                    st.execute(change("'${c.b1}'", """[{"fromQuantity":0,"unitPrice":6}]""", "'Precio de zona'"))
                    st.execute(insert)
                }
            }
        }
        asApp(c.tenant, change("'${c.b1}'", """[{"fromQuantity":0,"unitPrice":5}]""", "'Precio de zona'"), insert)
        // No reason: only at a product's creation.
        assertNotNull(TestTenants.ownerAttempt(c.tenant, change("NULL", """[{"fromQuantity":0,"unitPrice":1000}]""", "NULL")))
        // The history is never changed or deleted.
        assertNotNull(TestTenants.ownerAttempt(c.tenant, "UPDATE product_price_change SET reason = 'cambiado' WHERE product_id = '$p'"))
        assertNotNull(TestTenants.ownerAttempt(c.tenant, "DELETE FROM product_price_change WHERE product_id = '$p'"))
        assertEquals(
            5L,
            TestTenants.query(c.tenant, "SELECT unit_price FROM product_price_tier WHERE product_id = ?", p).single()["unit_price"].long(),
        )
        // The owner's seeds and fixtures: a product, its tiers and its opening stock in one transaction (the movement raises the
        // product's version when it fixes the inventory account).
        val seeded = UUID.randomUUID()
        TestTenants.asOwner(c.tenant) {
            it.createStatement().use { st ->
                st.execute(
                    "INSERT INTO product (id, tenant_id, code, name, kind) VALUES ('$seeded', '${c.tenant}', 'SEED-1', 'Sembrado', 'PRODUCTO')",
                )
                st.execute(
                    "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('${c.tenant}', '$seeded', 0, 50)",
                )
                st.execute(
                    "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in) " +
                        "VALUES ('${c.tenant}', '$seeded', '${c.b1}', '2026-01-02', 'APERTURA', 1000, 40)",
                )
            }
        }
        assertEquals(1, TestTenants.query(c.tenant, "SELECT 1 FROM product_price_tier WHERE product_id = ?", seeded).size)
    }

    /** [block] is refused at commit by the history guard itself (BR-INV-025), not by another check. */
    private fun assertGuard(block: () -> Unit) {
        val refused = assertThrows<Exception> { block() }
        assertTrue(generateSequence<Throwable>(refused) { it.cause }.any { "BR-INV-025" in (it.message ?: "") }, refused.message)
    }

    /** [sql] in one transaction as the application role with [tenant] bound, committed: the deferred checks run. */
    private fun asApp(
        tenant: UUID,
        vararg sql: String,
    ) {
        PostgresTestContainer.appConnection().use { connection ->
            connection.autoCommit = false
            connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, tenant.toString())
                it.execute()
            }
            try {
                connection.createStatement().use { st -> sql.forEach { st.execute(it) } }
                connection.commit()
            } catch (failure: Exception) {
                connection.rollback()
                throw failure
            }
        }
    }

    // ---- UC-INV-004 E10 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-004-16 naming the first prices needs sale_price update, left out the product starts at 0`() {
        val c = company()
        val maker = signedIn(c.tenant, PRODUCT_READ, PRODUCT_CREATE)
        val refused =
            maker
                .post("/api/v1/products", """{"origin":"LOCAL","code":"N-1","name":"Nuevo",${base(100)}}""", key())
                .expectError(403, "AUTH_FORBIDDEN")
        assertEquals("sale_price.update", refused.read<String>("$.params.permission"))
        val id = c.product(code = "N-2", by = maker)
        assertEquals(0, c.admin.get("/api/v1/products/$id").read<Int>("$.basePrice"))
        // The creation wrote the first history row, with no reason.
        val row = c.admin.get(history, "productId" to id)
        assertNull(row.read<Any?>("$.items[0].reason"))
        assertEquals(emptyList<Int>(), row.read<List<Int>>("$.items[0].before[*].unitPrice"))
    }

    // ---- UC-INV-026 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-026-01 newest first, by product, branch and dates, names of who changed`() {
        val c = company()
        val p = c.product(base(1000), code = "H-1")
        val q = c.product(base(500), code = "H-2")
        c.admin.put(branchPrice(p, c.b1), """{"unitPrice":1100,"reason":"Primero"}""", "\"0\"").andExpect(status().isOk)
        c.admin.put(branchPrice(q, c.b1), """{"unitPrice":600,"reason":"Segundo"}""", "\"0\"").andExpect(status().isOk)
        val all = c.admin.get(history).andExpect(status().isOk)
        assertEquals(listOf("Segundo", "Primero", null, null), all.read<List<String?>>("$.items[*].reason"))
        assertNotNull(all.read<String>("$.items[0].changedBy.name"))
        val branchOnly = c.admin.get(history, "branchId" to c.b1.toString())
        assertEquals(listOf("H-2", "H-1"), branchOnly.read<List<String>>("$.items[*].product.code"))
        assertEquals(listOf("0101", "0101"), branchOnly.read<List<String>>("$.items[*].branch.code"))
        val today = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()
        assertEquals(
            4,
            c.admin
                .get(history, "from" to today.toString(), "to" to today.toString())
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(
            0,
            c.admin
                .get(history, "from" to today.plusDays(1).toString())
                .read<List<Any>>("$.items")
                .size,
        )
        val oldest = c.admin.get(history, "sort" to "changedAt", "size" to "1")
        assertEquals(listOf("H-1"), oldest.read<List<String>>("$.items[*].product.code"))
        assertEquals(true, oldest.read<Boolean>("$.page.hasNext"))
    }

    @Test
    fun `TC-INV-026-02 bad filters and sort, permission, another company's rows`() {
        val c = company()
        c.product(base(1000))
        c.admin.get(history, "branchId" to "otra").expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get(history, "productId" to "x").expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get(history, "from" to "2026-13-01").expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get(history, "from" to "2026-12-02", "to" to "2026-12-01").expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get(history, "sort" to "reason").expectError(400, "SORT_FIELD_INVALID")
        signedIn(c.tenant, STOCK_READ).get(history).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(
            0,
            company()
                .admin
                .get(history)
                .read<List<Any>>("$.items")
                .size,
        )
    }

    // ---- UC-INV-027, UC-INV-028 -------------------------------------------------------------------------------------------------

    private fun change(
        segment: String,
        rate: Int,
        reason: String = "Acuerdo de la gerencia",
    ) = """{"segment":"$segment","rateBp":$rate,"reason":"$reason"}"""

    @Test
    fun `TC-INV-027-01 the default rates, TC-INV-028-01 a segment changed with its version, history and audit, the list follows`() {
        val c = company()
        val p = c.product(base(1000))
        val first =
            c.admin
                .get(settings)
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"0\""))
        assertEquals(500, first.read<Int>("$.socioBp"))
        assertEquals(0, first.read<Int>("$.empleadoBp"))
        assertEquals(0, first.read<Int>("$.institucionalBp"))
        assertEquals(emptyList<Any>(), first.read<List<Any>>("$.changes"))
        c.admin
            .patch(settings, change("SOCIO", 1000), "\"0\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
        c.admin
            .patch(settings, change("SOCIO", 750), "\"1\"")
            .andExpect(header().string("ETag", "\"2\""))
        val saved = c.admin.get(settings)
        assertEquals(750, saved.read<Int>("$.socioBp"))
        // The list shows the store price at the higher of SOCIO's and EMPLEADO's rates (BR-INV-026, 4-L a).
        val row = c.admin.get(list, "branchId" to c.b1.toString()).read<List<Int>>("$.items[?(@.product.id == '$p')].storePrice")
        assertEquals(listOf(925), row)
        c.admin.patch(settings, change("EMPLEADO", 1200), "\"2\"").andExpect(header().string("ETag", "\"3\""))
        assertEquals(
            listOf(880),
            c.admin.get(list, "branchId" to c.b1.toString()).read<List<Int>>("$.items[?(@.product.id == '$p')].storePrice"),
        )
        assertEquals(1200, c.admin.get(list, "branchId" to c.b1.toString()).read<Int>("$.storeDiscountBp"))
        // The history: newest first, each with its segment, rates, reason and author.
        val history = c.admin.get(settings)
        assertEquals(listOf("EMPLEADO", "SOCIO", "SOCIO"), history.read<List<String>>("$.changes[*].segment"))
        assertEquals(listOf(0, 1000, 500), history.read<List<Int>>("$.changes[*].beforeBp"))
        assertEquals(listOf(1200, 750, 1000), history.read<List<Int>>("$.changes[*].afterBp"))
        assertEquals("Acuerdo de la gerencia", history.read<String>("$.changes[0].reason"))
        assertEquals(3, auditEvents(c.tenant, "price_setting.update").size)
        // The same rate changes nothing (A1): no version, no history row.
        c.admin.patch(settings, change("SOCIO", 750), "\"3\"").andExpect(header().string("ETag", "\"3\""))
        assertEquals(3, auditEvents(c.tenant, "price_setting.update").size)
        assertEquals(
            3,
            c.admin
                .get(settings)
                .read<List<Any>>("$.changes")
                .size,
        )
    }

    @Test
    fun `TC-INV-028-02 out of range, a missing reason or segment, stale version, permission, another company untouched`() {
        val c = company()
        val range = c.admin.patch(settings, change("SOCIO", 5001), "\"0\"").expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("rateBp"), range.fieldNames())
        val bad = c.admin.patch(settings, change("PUBLICO", 100, "no"), "\"0\"").expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("reason", "segment"), bad.fieldNames().sorted())
        c.admin.patch(settings, """{"segment":"SOCIO","rateBp":100}""", "\"0\"").expectError(400, "VALIDATION_FAILED")
        c.admin.patch(settings, change("SOCIO", 300), "\"3\"").expectError(412, "VERSION_CONFLICT")
        signedIn(
            c.tenant,
            PRODUCT_READ,
            PRODUCT_UPDATE,
        ).patch(settings, change("SOCIO", 300), "\"0\"").expectError(403, "AUTH_FORBIDDEN")
        c.admin.patch(settings, change("INSTITUCIONAL", 0), "\"0\"").andExpect(header().string("ETag", "\"0\"")) // already 0: A1
        c.admin.patch(settings, change("SOCIO", 0), "\"0\"").andExpect(status().isOk)
        assertEquals(500, company().admin.get(settings).read<Int>("$.socioBp"))
        assertEquals(0, c.admin.get(settings).read<Int>("$.socioBp"))
        assertEquals(
            1,
            c.admin
                .get(settings)
                .read<List<Any>>("$.changes")
                .size,
        )
    }

    @Test
    fun `TC-INV-028-03 the database proves each change has its history row and never edits one`() {
        val c = company()
        c.admin.patch(settings, change("EMPLEADO", 800), "\"0\"").andExpect(status().isOk)
        // The application role: a rate changed with no history row of the transaction is refused at commit.
        val unrecorded =
            assertThrows<Exception> {
                asApp(
                    c.tenant,
                    "UPDATE price_setting SET institucional_bp = 300, updated_by = gen_random_uuid(), version = version + 1 " +
                        "WHERE tenant_id = '${c.tenant}'",
                )
            }
        assertTrue(generateSequence<Throwable>(unrecorded) { it.cause }.any { "without its history row" in (it.message ?: "") })
        // A history row of another change does not serve: it must record this very change.
        val wrongRow =
            assertThrows<Exception> {
                asApp(
                    c.tenant,
                    "INSERT INTO price_setting_change (id, tenant_id, segment, before_bp, after_bp, reason, changed_by, changed_at) " +
                        "VALUES (gen_random_uuid(), '${c.tenant}', 'INSTITUCIONAL', 0, 400, 'Otra cifra', gen_random_uuid(), now())",
                    "UPDATE price_setting SET institucional_bp = 300, updated_by = gen_random_uuid(), version = version + 1 " +
                        "WHERE tenant_id = '${c.tenant}'",
                )
            }
        assertTrue(generateSequence<Throwable>(wrongRow) { it.cause }.any { "without its history row" in (it.message ?: "") })
        asApp(
            c.tenant,
            "INSERT INTO price_setting_change (id, tenant_id, segment, before_bp, after_bp, reason, changed_by, changed_at) " +
                "VALUES (gen_random_uuid(), '${c.tenant}', 'INSTITUCIONAL', 0, 300, 'La cifra exacta', gen_random_uuid(), now())",
            "UPDATE price_setting SET institucional_bp = 300, updated_by = gen_random_uuid(), version = version + 1 " +
                "WHERE tenant_id = '${c.tenant}'",
        )
        assertEquals(300, c.admin.get(settings).read<Int>("$.institucionalBp"))
        // A history row is never changed or deleted, the owner included.
        assertTrue(TestTenants.ownerAttempt(c.tenant, "UPDATE price_setting_change SET reason = 'otra razon'")!!.contains("never changed"))
        assertTrue(TestTenants.ownerAttempt(c.tenant, "DELETE FROM price_setting_change")!!.contains("never changed"))
    }
}
