package com.bbacore.inventory.inv

import com.bbacore.inventory.api.MarginPricing
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * T-PRICE stage 1: a price set by a margin on a cost (UC-INV-024, UC-INV-025 as revised, BR-INV-040), the margin lights
 * (UC-INV-023 as revised, UC-INV-029, UC-INV-040, BR-INV-027). The last net purchase as a cost source needs `purchasing`, so its
 * cases are in `purchasing`'s `LastPurchaseApiTest`.
 */
class MarginPricingApiTest : AbstractApiTest() {
    private val list = "/api/v1/sale-prices"
    private val history = "/api/v1/price-changes"
    private val rules = "/api/v1/margin-light-rules"

    private fun company() = InventoryCompany { tenant, permissions -> signedIn(tenant, *permissions) }

    private fun branchPrice(
        product: String,
        branch: UUID,
    ) = "/api/v1/products/$product/branch-prices/$branch"

    private fun base(price: Long) = """"priceTiers":[{"fromQuantity":0,"unitPrice":$price}]"""

    private fun nodes(c: InventoryCompany) = signedIn(c.tenant, PRODUCT_READ, "item_class.create")

    private fun node(
        c: InventoryCompany,
        code: String,
        parent: String? = null,
    ): String =
        nodes(c)
            .post(
                "/api/v1/item-classes",
                """{"code":"$code","name":"Nodo $code"${parent?.let { ""","parentId":"$it"""" } ?: ""}}""",
                key(),
            ).andExpect(status().isCreated)
            .read("$.id")

    @Test
    fun `TC-INV-040-00 the margin formula`() {
        // ceil(800 × 11 200 / 7 500) = ceil(1 194.67) = 1 195; a margin of 0 is the cost with IVA; a whole result is not raised.
        assertEquals(1195, MarginPricing.priceFor(800, 2500, 1200))
        assertEquals(896, MarginPricing.priceFor(800, 0, 1200))
        assertEquals(1120, MarginPricing.priceFor(800, 2000, 1200))
        // The highest margin: 1 × 11 200 / 1.
        assertEquals(11_200, MarginPricing.priceFor(1, 9999, 1200))
    }

    // ---- UC-INV-024, UC-INV-025 by margin -----------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-024-06 a branch price from a margin on the average cost, with its method in the history`() {
        val c = company()
        val p = c.product(base(2000))
        c.opening(p, c.b1, 10, 800)
        val saved =
            c.admin
                .put(
                    branchPrice(p, c.b1),
                    """{"method":"MARGIN","marginBp":2500,"costSource":"AVERAGE","reason":"Margen de la zona"}""",
                    "\"0\"",
                ).andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"1\""))
        assertEquals(1195, saved.read<Int>("$.unitPrice"))
        val row = c.admin.get(history, "productId" to p, "branchId" to c.b1.toString())
        assertEquals("MARGIN", row.read<String>("$.items[0].method"))
        assertEquals(2500, row.read<Int>("$.items[0].marginBp"))
        assertEquals("AVERAGE", row.read<String>("$.items[0].costSource"))
        assertEquals(800, row.read<Int>("$.items[0].costBasis"))
        assertEquals(listOf(1195), row.read<List<Int>>("$.items[0].after[*].unitPrice"))
        // The base row a creation wrote reads as typed; a reader without costs sees the method and the source, not the margin.
        val all = c.admin.get(history, "productId" to p)
        assertEquals(listOf("MARGIN", "TYPED"), all.read<List<String>>("$.items[*].method"))
        val reader = signedIn(c.tenant, PRODUCT_READ).get(history, "productId" to p)
        assertNull(reader.read<Any?>("$.items[0].marginBp"))
        assertNull(reader.read<Any?>("$.items[0].costBasis"))
        assertEquals("AVERAGE", reader.read<String>("$.items[0].costSource"))
        val event = auditEvents(c.tenant, "product.branch_price_update").first()
        assertTrue(event.after!!.contains("MARGIN") && event.after!!.contains("2500"), event.after)
        // A margin of 0 on 800 is 896, whose associate price (851, 760 net) falls below the cost: the usual check (BR-INV-026).
        c.admin
            .put(branchPrice(p, c.b1), """{"method":"MARGIN","marginBp":0,"costSource":"AVERAGE","reason":"Al costo"}""", "\"1\"")
            .expectError(409, "INV_PRICE_BELOW_COST")
            .andExpect(jsonPath("$.params.branches[0].unitPrice").value(896))
    }

    @Test
    fun `TC-INV-024-07 a margin's faults`() {
        val c = company()
        val p = c.product(base(2000))
        val service = c.product(""""kind":"SERVICIO",${base(5000)}""")
        val margin = """"method":"MARGIN","marginBp":2000,"costSource":"AVERAGE","reason":"Margen de la zona""""
        // No stock at the branch: no average cost to take the margin on.
        c.admin
            .put(branchPrice(p, c.b1), "{$margin}", "\"0\"")
            .expectError(422, "INV_MARGIN_COST_MISSING")
            .andExpect(jsonPath("$.params.productId").value(p))
            .andExpect(jsonPath("$.params.costSource").value("AVERAGE"))
        c.admin.put(branchPrice(service, c.b1), "{$margin}", "\"0\"").expectError(422, "INV_MARGIN_COST_MISSING")
        val faults =
            c.admin
                .put(
                    branchPrice(p, c.b1),
                    """{"method":"MARGIN","unitPrice":100,"marginBp":10000,"reason":"Margen de la zona"}""",
                    "\"0\"",
                ).expectError(400, "VALIDATION_FAILED")
        assertEquals(setOf("unitPrice", "marginBp", "costSource"), faults.fieldNames().toSet())
        assertEquals(
            setOf("NOT_ALLOWED_VALUE", "OUT_OF_RANGE", "REQUIRED"),
            faults.fieldCodes().toSet(),
        )
        val typed =
            c.admin
                .put(branchPrice(p, c.b1), """{"unitPrice":100,"marginBp":2000,"reason":"Margen de la zona"}""", "\"0\"")
                .expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("marginBp"), typed.fieldNames())
        c.admin
            .put(branchPrice(p, c.b1), """{"method":"OTRO","unitPrice":100,"reason":"Margen de la zona"}""", "\"0\"")
            .expectError(400, "VALIDATION_FAILED")
        // A margin is taken on a cost, so even a service's needs `stock_cost.read`.
        signedIn(c.tenant, PRODUCT_READ, SALE_PRICE_UPDATE)
            .put(branchPrice(service, c.b1), "{$margin}", "\"0\"")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("stock_cost.read"))
    }

    @Test
    fun `TC-INV-025-06 the base price from a margin keeps the tiers above it`() {
        val c = company()
        val p = c.product(""""priceTiers":[{"fromQuantity":0,"unitPrice":2000},{"fromQuantity":10000,"unitPrice":1800}]""")
        c.opening(p, c.b1, 10, 800)
        c.opening(p, c.b2, 10, 5000)
        // The second branch has a price of its own: the base does not apply there, nor does its cost.
        c.admin.put(branchPrice(p, c.b2), """{"unitPrice":9000,"reason":"Precio de la zona"}""", "\"0\"").andExpect(status().isOk)
        val saved =
            c.admin
                .put(
                    "/api/v1/products/$p/price-tiers",
                    """{"method":"MARGIN","marginBp":2000,"costSource":"AVERAGE","reason":"Lista por margen"}""",
                    "\"${c.version(p)}\"",
                ).andExpect(status().isOk)
        assertEquals(listOf(1120, 1800), saved.read<List<Int>>("$.priceTiers[*].unitPrice"))
        val row = c.admin.get(history, "productId" to p, "branchId" to "BASE")
        assertEquals("MARGIN", row.read<String>("$.items[0].method"))
        assertEquals(800, row.read<Int>("$.items[0].costBasis"))
        c.admin
            .put(
                "/api/v1/products/$p/price-tiers",
                """{"method":"MARGIN","priceTiers":[],"marginBp":2000,"costSource":"AVERAGE","reason":"Lista por margen"}""",
                "\"${c.version(p)}\"",
            ).expectError(400, "VALIDATION_FAILED")
    }

    // ---- UC-INV-023: the light ---------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-023-07 the light of each good from its nearest rule`() {
        val c = company()
        val klass = node(c, "AB")
        val family = node(c, "BEB", klass)
        val other = node(c, "SO")
        // 1 120 on a cost of 800: 20 % public margin. 1 000 on 800: 10.71 %. 2 000 on 800: 55.2 %.
        val green = c.product(""""classId":"$family",${base(2000)}""", code = "A-1")
        val yellow = c.product(""""classId":"$family",${base(1120)}""", code = "A-2")
        val red = c.product(""""classId":"$other",${base(1000)}""", code = "A-3")
        val unstocked = c.product(base(1000), code = "A-4")
        c.product(""""kind":"SERVICIO",${base(5000)}""", code = "S-1")
        listOf(green, yellow, red).forEach { c.opening(it, c.b1, 10, 800) }
        c.admin.put("$rules/$klass", """{"startBp":1500,"endBp":2500,"reason":"Abarrotes"}""", "\"0\"").andExpect(status().isOk)
        val page = c.admin.get(list, "branchId" to c.b1.toString()).andExpect(status().isOk)
        assertEquals(listOf("GREEN", "YELLOW", "RED"), page.read<List<String>>("$.items[0:3].light"))
        assertEquals(listOf("NODE", "NODE", "DEFAULT"), page.read<List<String>>("$.items[0:3].lightRule.source"))
        assertEquals(klass, page.read<String>("$.items[1].lightRule.nodeId"))
        assertEquals(1500, page.read<Int>("$.items[1].lightRule.startBp"))
        assertNull(page.read<Any?>("$.items[3].light"), "no stock, no light")
        assertNull(page.read<Any?>("$.items[4].light"), "a service has none")
        assertNull(page.read<Any?>("$.items[4].lightRule"))
        // The root's rule replaces the default for a node without one; without `stock_cost.read` no light at all.
        c.admin.put("$rules/root", """{"startBp":500,"endBp":1000,"reason":"Regla general"}""", "\"0\"").andExpect(status().isOk)
        val after = c.admin.get(list, "branchId" to c.b1.toString())
        assertEquals("GREEN", after.read<String>("$.items[2].light"))
        assertEquals("ROOT", after.read<String>("$.items[2].lightRule.source"))
        val reader = signedIn(c.tenant, PRODUCT_READ).get(list, "branchId" to c.b1.toString())
        assertNull(reader.read<Any?>("$.items[0].light"))
        assertNull(reader.read<Any?>("$.items[0].lightRule"))
        assertNull(reader.read<Any?>("$.items[0].lastPurchase"))
    }

    // ---- UC-INV-029, UC-INV-040 --------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-029-01 the rules, each node's effective rule and the history`() {
        val c = company()
        val klass = node(c, "AB")
        val family = node(c, "BEB", klass)
        val empty = c.admin.get(rules).andExpect(status().isOk)
        assertNull(empty.read<Any?>("$.root"))
        assertEquals("DEFAULT", empty.read<String>("$.rootEffective.source"))
        assertEquals(2000, empty.read<Int>("$.rootEffective.startBp"))
        assertEquals(3000, empty.read<Int>("$.rootEffective.endBp"))
        assertEquals(listOf("AB", "AB/BEB"), empty.read<List<String>>("$.nodes[*].node.path"))
        c.admin.put("$rules/$klass", """{"startBp":1500,"endBp":2500,"reason":"Abarrotes"}""", "\"0\"").andExpect(status().isOk)
        val after = c.admin.get(rules)
        assertEquals(1500, after.read<Int>("$.nodes[0].rule.startBp"))
        assertEquals(1, after.read<Int>("$.nodes[0].rule.version"))
        assertNull(after.read<Any?>("$.nodes[1].rule"))
        assertEquals("NODE", after.read<String>("$.nodes[1].effective.source"))
        assertEquals(klass, after.read<String>("$.nodes[1].effective.nodeId"))
        assertEquals("Abarrotes", after.read<String>("$.history[0].reason"))
        assertEquals("AB", after.read<String>("$.history[0].node.code"))
        assertNull(after.read<Any?>("$.history[0].before"))
        assertEquals(2500, after.read<Int>("$.history[0].after.endBp"))
        assertTrue(after.read<String?>("$.history[0].changedBy.name") != null)
        assertEquals(family, after.read<String>("$.nodes[1].node.id"))
    }

    @Test
    fun `TC-INV-040-01 set and change the root's and a node's rule, with history and audit`() {
        val c = company()
        val klass = node(c, "AB")
        c.admin
            .put("$rules/root", """{"startBp":1000,"endBp":2000,"reason":"Regla general"}""", "\"0\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
        c.admin
            .put("$rules/root", """{"startBp":1200,"endBp":2000,"reason":"Regla general nueva"}""", "\"1\"")
            .andExpect(header().string("ETag", "\"2\""))
        // The same thresholds again change nothing (A1): the same version, no history row.
        c.admin
            .put("$rules/root", """{"startBp":1200,"endBp":2000,"reason":"Otra vez lo mismo"}""", "\"2\"")
            .andExpect(header().string("ETag", "\"2\""))
        val set = c.admin.put("$rules/$klass", """{"startBp":1500,"endBp":2500,"reason":"Abarrotes"}""", "\"0\"")
        assertEquals(klass, set.read<String>("$.nodeId"))
        assertEquals(1, set.read<Int>("$.version"))
        val answer = c.admin.get(rules)
        assertEquals(1200, answer.read<Int>("$.root.startBp"))
        assertEquals(2, answer.read<Int>("$.root.version"))
        assertEquals(listOf("Abarrotes", "Regla general nueva", "Regla general"), answer.read<List<String>>("$.history[*].reason"))
        assertEquals(1000, answer.read<Int>("$.history[1].before.startBp"))
        assertNull(answer.read<Any?>("$.history[2].before"))
        val events = auditEvents(c.tenant, "margin_light_rule.update")
        assertEquals(3, events.size)
        assertEquals("margin_light_rule", events[0].entityType)
        assertEquals(c.tenant, events[0].entityId, "the root's rule is the company's")
    }

    @Test
    fun `TC-INV-043-01 clear a node's rule, and clear again`() {
        val c = company()
        val klass = node(c, "AB")
        c.admin.put("$rules/root", """{"startBp":1000,"endBp":2000,"reason":"Regla general"}""", "\"0\"").andExpect(status().isOk)
        c.admin.put("$rules/$klass", """{"startBp":1500,"endBp":2500,"reason":"Abarrotes"}""", "\"0\"").andExpect(status().isOk)
        c.admin.deleteWith("$rules/$klass", """{"reason":"Usar regla superior"}""", ifMatch(1)).andExpect(status().isNoContent)
        // Clearing what is not there changes nothing (A1).
        c.admin.deleteWith("$rules/$klass", """{"reason":"Usar regla superior"}""", ifMatch(0)).andExpect(status().isNoContent)
        val answer = c.admin.get(rules)
        assertNull(answer.read<Any?>("$.nodes[0].rule"))
        assertEquals("ROOT", answer.read<String>("$.nodes[0].effective.source"))
        assertEquals(listOf("Usar regla superior", "Abarrotes", "Regla general"), answer.read<List<String>>("$.history[*].reason"))
        assertNull(answer.read<Any?>("$.history[0].after"))
        assertEquals(1500, answer.read<Int>("$.history[0].before.startBp"))
        val cleared = auditEvents(c.tenant, "margin_light_rule.clear")
        assertEquals(1, cleared.size)
        assertEquals(UUID.fromString(klass), cleared[0].entityId)
    }

    @Test
    fun `TC-INV-043-02 faults`() {
        val c = company()
        val klass = node(c, "AB")
        c.admin.put("$rules/$klass", """{"startBp":100,"endBp":200,"reason":"Abarrotes"}""", "\"0\"").andExpect(status().isOk)
        c.admin.deleteWith("$rules/$klass", """{"reason":"Abc"}""", ifMatch(1)).expectError(400, "VALIDATION_FAILED")
        c.admin.deleteWith("$rules/$klass", """{"reason":"Usar regla superior"}""", ifMatch(5)).expectError(412, "VERSION_CONFLICT")
        signedIn(c.tenant, PRODUCT_READ, STOCK_COST_READ)
            .deleteWith("$rules/$klass", """{"reason":"Usar regla superior"}""", ifMatch(1))
            .expectError(403, "AUTH_FORBIDDEN")
        c.admin
            .deleteWith("$rules/${UUID.randomUUID()}", """{"reason":"Usar regla superior"}""", ifMatch(1))
            .expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(1, c.admin.get(rules).read<Int>("$.nodes[0].rule.version"))
    }

    @Test
    fun `TC-INV-040-02 faults`() {
        val c = company()
        val klass = node(c, "AB")
        val bad =
            c.admin.put("$rules/$klass", """{"startBp":3000,"endBp":3000,"reason":"Abc"}""", "\"0\"").expectError(400, "VALIDATION_FAILED")
        assertEquals(setOf("endBp", "reason"), bad.fieldNames().toSet())
        c.admin.put("$rules/$klass", """{"startBp":-1,"endBp":10000,"reason":"Abarrotes"}""", "\"0\"").expectError(400, "VALIDATION_FAILED")
        c.admin
            .put(
                "$rules/$klass",
                """{"startBp":100,"endBp":200,"reason":"Abarrotes","x":1}""",
                "\"0\"",
            ).expectError(400, "VALIDATION_FAILED")
        c.admin.put("$rules/$klass", """{"startBp":100,"endBp":200,"reason":"Abarrotes"}""").expectError(428, "VERSION_REQUIRED")
        c.admin.put("$rules/$klass", """{"startBp":100,"endBp":200,"reason":"Abarrotes"}""", "\"0\"").andExpect(status().isOk)
        c.admin
            .put("$rules/$klass", """{"startBp":100,"endBp":300,"reason":"Abarrotes"}""", "\"0\"")
            .expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(1))
        c.admin
            .put("$rules/${UUID.randomUUID()}", """{"startBp":100,"endBp":200,"reason":"Abarrotes"}""", "\"0\"")
            .expectError(404, "RESOURCE_NOT_FOUND")
        c.admin.put("$rules/abc", """{"startBp":100,"endBp":200,"reason":"Abarrotes"}""", "\"0\"").expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(c.tenant, PRODUCT_READ, STOCK_COST_READ)
            .put("$rules/root", """{"startBp":100,"endBp":200,"reason":"Abarrotes"}""", "\"0\"")
            .expectError(403, "AUTH_FORBIDDEN")
        signedIn(c.tenant, PRODUCT_READ, SALE_PRICE_UPDATE).get(rules).expectError(403, "AUTH_FORBIDDEN")
        c.admin.get(rules, "x" to "1").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-INV-040-03 another company's nodes and rules are not seen`() {
        val a = company()
        val b = company()
        val klass = node(a, "AB")
        a.admin.put("$rules/root", """{"startBp":100,"endBp":200,"reason":"Regla general"}""", "\"0\"").andExpect(status().isOk)
        b.admin.put("$rules/$klass", """{"startBp":100,"endBp":200,"reason":"Abarrotes"}""", "\"0\"").expectError(404, "RESOURCE_NOT_FOUND")
        val seen = b.admin.get(rules)
        assertNull(seen.read<Any?>("$.root"))
        assertEquals(0, seen.read<List<Any>>("$.nodes").size)
        assertEquals(0, seen.read<List<Any>>("$.history").size)
    }

    @Test
    fun `TC-INV-040-04 the history is append-only and a rule's bands are checked by the database`() {
        val c = company()
        c.admin.put("$rules/root", """{"startBp":100,"endBp":200,"reason":"Regla general"}""", "\"0\"").andExpect(status().isOk)
        listOf(
            "UPDATE margin_light_rule_change SET reason = 'Otra razón'",
            "DELETE FROM margin_light_rule_change",
            "UPDATE margin_light_rule SET start_bp = 300",
            "UPDATE margin_light_rule SET version = version + 2",
        ).forEach { sql ->
            assertThrows<Exception>(sql) {
                TestTenants.asOwner(c.tenant) { connection -> connection.prepareStatement(sql).use { it.executeUpdate() } }
            }
        }
        // As the application: a rule changed, cleared or set with no history row of its own, or with one that does not match,
        // is refused at commit; with its matching row it passes.
        val user = UUID.randomUUID()
        val now = "'2026-12-08T12:00:00Z'"

        fun change(
            before: String,
            after: String,
        ) = "INSERT INTO margin_light_rule_change (id, tenant_id, node_id, before_start_bp, before_end_bp, after_start_bp, " +
            "after_end_bp, reason, changed_by, changed_at) VALUES ('${UUID.randomUUID()}', '${c.tenant}', NULL, $before, $after, " +
            "'Cambio directo', '$user', $now)"
        val raise = "UPDATE margin_light_rule SET start_bp = 150, version = version + 1, updated_by = '$user'"
        assertHistoryGuard { asApp(c.tenant, raise) }
        assertHistoryGuard { asApp(c.tenant, change("100, 200", "160, 200"), raise) }
        asApp(c.tenant, change("100, 200", "150, 200"), raise)
        assertHistoryGuard { asApp(c.tenant, "DELETE FROM margin_light_rule") }
        asApp(c.tenant, change("150, 200", "NULL, NULL"), "DELETE FROM margin_light_rule")
        val insert =
            "INSERT INTO margin_light_rule (id, tenant_id, node_id, start_bp, end_bp, created_by, updated_by) VALUES " +
                "('${UUID.randomUUID()}', '${c.tenant}', NULL, 100, 200, '$user', '$user')"
        assertHistoryGuard { asApp(c.tenant, insert) }
    }

    @Test
    fun `TC-INV-024-09 the method's shape is checked by the database`() {
        val c = company()
        val p = c.product(base(2000))

        fun row(columns: String) =
            "INSERT INTO product_price_change (id, tenant_id, product_id, branch_id, before_prices, after_prices, reason, below_cost, " +
                "changed_by, changed_at, method, margin_bp, cost_source, cost_basis) VALUES ('${UUID.randomUUID()}', '${c.tenant}', " +
                "'$p', '${c.b1}', '[]', '[]', 'Cambio directo', false, '${UUID.randomUUID()}', now(), $columns)"
        listOf(
            "'MARGIN', NULL, NULL, NULL",
            "'MARGIN', 500, NULL, 100",
            "'MARGIN', 500, 'AVERAGE', 0",
            "'MARGIN', 10000, 'AVERAGE', 100",
            "'TYPED', 500, NULL, NULL",
            "NULL, NULL, 'AVERAGE', NULL",
            "'OTRO', NULL, NULL, NULL",
        ).forEach { columns ->
            val refused = assertThrows<Exception>(columns) { asApp(c.tenant, row(columns)) }
            assertTrue(
                generateSequence<Throwable>(refused) { it.cause }.any { "product_price_change_method" in (it.message ?: "") },
                refused.message,
            )
        }
    }

    /** [block] is refused at commit by the light rules' history guard (BR-INV-027), not by another check. */
    private fun assertHistoryGuard(block: () -> Unit) {
        val refused = assertThrows<Exception> { block() }
        assertTrue(generateSequence<Throwable>(refused) { it.cause }.any { "BR-INV-027" in (it.message ?: "") }, refused.message)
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
}
