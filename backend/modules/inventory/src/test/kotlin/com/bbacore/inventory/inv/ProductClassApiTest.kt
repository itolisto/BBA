package com.bbacore.inventory.inv

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/** UC-INV-001, 002, 004 and 005 as revised by slice 12a (stage 2a): a product's class, accounts and business line (BR-INV-014, 015). */
class ProductClassApiTest : AbstractApiTest() {
    private val products = "/api/v1/products"
    private val classes = "/api/v1/item-classes"

    /** A company with the official chart, the system roles of an item's accounts, a business line and a full user. */
    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val chart: Map<String, UUID> = LedgerSeed.chart(tenant)
        val line = TestDimensions.businessLine(tenant, "01")
        private val region = TestDimensions.region(tenant, "01")
        val branch = TestDimensions.branch(tenant, region, "0101")
        val admin =
            signedIn(tenant, PRODUCT_READ, PRODUCT_CREATE, PRODUCT_UPDATE, STOCK_READ, CLASS_CREATE, CLASS_UPDATE, ACCOUNT_UPDATE)
        private var codes = 0

        init {
            listOf(
                "INVENTORY" to "113010201",
                "SALES" to "411010101",
                "COST_OF_SALES" to "511010101",
                "RECEIVABLES" to "112010102",
                "SUPPLIERS" to "211010101",
            ).forEach { (role, code) ->
                TestTenants.asOwner(tenant) { connection ->
                    connection.prepareStatement("INSERT INTO system_account (tenant_id, role, account_id) VALUES (?, ?, ?)").use {
                        it.setObject(1, tenant)
                        it.setString(2, role)
                        it.setObject(3, chart.getValue(code))
                        it.executeUpdate()
                    }
                }
            }
        }

        fun account(code: String): UUID = chart.getValue(code)

        fun node(
            code: String,
            parent: String? = null,
            extra: String = "",
        ): String {
            val body =
                buildString {
                    append("{\"code\":\"$code\",\"name\":\"Nodo $code\"")
                    if (parent != null) append(",\"parentId\":\"$parent\"")
                    if (extra.isNotEmpty()) append(",$extra")
                    append("}")
                }
            return admin.post(classes, body, key()).andExpect(status().isCreated).read("$.id")
        }

        fun product(
            fields: String = "",
            code: String = "P-${++codes}",
            by: TestClient = admin,
        ): String =
            by
                .post(
                    products,
                    """{"origin":"LOCAL","code":"$code","name":"Producto $code"${if (fields.isEmpty()) "" else ",$fields"}}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")

        fun opening(product: String) =
            TestTenants.asOwner(tenant) { connection ->
                connection
                    .prepareStatement(
                        "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in) " +
                            "VALUES (?, ?, ?, ?, 'APERTURA', 1000, 100)",
                    ).use {
                        it.setObject(1, tenant)
                        it.setObject(2, UUID.fromString(product))
                        it.setObject(3, branch)
                        it.setObject(4, LocalDate.of(2026, 1, 2))
                        it.executeUpdate()
                    }
            }
    }

    @Test
    fun `TC-INV-001-07 the class filter takes the node and the nodes under it`() {
        val c = Company()
        val other = Company()
        val klass = c.node("AB")
        val family = c.node("BEB", klass)
        val sub = c.node("GAS", family)
        val elsewhere = c.node("SO")
        c.product(""""classId":"$klass"""", code = "A-CLASS")
        c.product(""""classId":"$sub"""", code = "A-SUB")
        c.product(""""classId":"$elsewhere"""", code = "B-SO")
        c.product(code = "C-NONE")
        assertEquals(listOf("A-CLASS", "A-SUB"), c.admin.get(products, "classId" to klass).read<List<String>>("$.items[*].code"))
        assertEquals(listOf("A-SUB"), c.admin.get(products, "classId" to family).read<List<String>>("$.items[*].code"))
        assertEquals("AB/BEB/GAS", c.admin.get(products, "classId" to sub).read<String>("$.items[0].itemClass.path"))
        // Another company's node lists nothing; a malformed id is refused.
        assertEquals(0, c.admin.get(products, "classId" to other.node("ZZ")).read<Int>("$.page.total"))
        c.admin.get(products, "classId" to "x").expectError(400, "QUERY_PARAM_INVALID")
        assertNull(c.admin.get(products, "q" to "C-NONE").read<Any?>("$.items[0].itemClass"))
    }

    @Test
    fun `TC-INV-002-04 the class and the effective accounts with their source`() {
        val c = Company()
        val klass = c.node("AB", extra = """"inventoryAccountId":"${c.account("113010101")}","businessLineId":"${c.line}"""")
        val family = c.node("BEB", klass)
        val id = c.product(""""classId":"$family","salesAccountId":"${c.account("411010101")}"""")
        val product = c.admin.get("$products/$id").andExpect(status().isOk)
        assertEquals("AB/BEB", product.read<String>("$.itemClass.path"))
        assertEquals("411010101", product.read<String>("$.salesAccount.code"))
        assertNull(product.read<Any?>("$.inventoryAccount"))
        assertEquals("PRODUCT", product.read<String>("$.effective.salesAccount.source"))
        assertEquals("113010101", product.read<String>("$.effective.inventoryAccount.code"))
        assertEquals("NODE", product.read<String>("$.effective.inventoryAccount.source"))
        assertEquals("ROLE", product.read<String>("$.effective.costAccount.source"))
        assertEquals("NODE", product.read<String>("$.effective.businessLine.source"))
        // A service has no inventory or cost account, not even the role's (BR-INV-015).
        val service = c.product(""""kind":"SERVICIO","classId":"$family"""")
        val asService = c.admin.get("$products/$service").andExpect(status().isOk)
        assertNull(asService.read<Any?>("$.effective.inventoryAccount"))
        assertNull(asService.read<Any?>("$.effective.costAccount"))
        assertEquals("ROLE", asService.read<String>("$.effective.salesAccount.source"))
        // The list carries the class, not the accounts.
        val list = c.admin.get(products, "q" to "P-1").andExpect(status().isOk)
        assertEquals("BEB", list.read<String>("$.items[0].itemClass.code"))
        assertNull(list.read<Any?>("$.items[0].effective"))
    }

    @Test
    fun `TC-INV-004-06 created with a class and accounts, audit`() {
        val c = Company()
        val klass = c.node("AB")
        val id =
            c.product(
                """"classId":"$klass","inventoryAccountId":"${c.account("113010201")}","costAccountId":"${c.account("511010101")}",""" +
                    """"businessLineId":"${c.line}"""",
            )
        val product = c.admin.get("$products/$id").andExpect(status().isOk)
        assertEquals("AB", product.read<String>("$.itemClass.code"))
        assertEquals("PRODUCT", product.read<String>("$.effective.inventoryAccount.source"))
        assertEquals("PRODUCT", product.read<String>("$.effective.businessLine.source"))
        val after = auditEvents(c.tenant, "product.create").single().after!!
        assertTrue(after.contains("classId") && after.contains("inventoryAccountId") && after.contains("businessLineId"), after)
    }

    @Test
    fun `TC-INV-004-07 a class that is unknown, another company's or inactive`() {
        val c = Company()
        val other = Company()
        val closed = c.node("OLD")
        c.admin.patch("$classes/$closed", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        val post = { classId: Any ->
            c.admin.post(
                products,
                """{"origin":"LOCAL","code":"X-${UUID.randomUUID().toString().take(4).uppercase()}","name":"x","classId":"$classId"}""",
                key(),
            )
        }
        assertEquals(listOf("REFERENCE_NOT_FOUND"), post(UUID.randomUUID()).fieldCodes())
        assertEquals(listOf("REFERENCE_NOT_FOUND"), post(other.node("ZZ")).fieldCodes())
        assertEquals(listOf("REFERENCE_INACTIVE"), post(closed).fieldCodes())
        assertEquals(listOf("classId"), post(closed).fieldNames())
    }

    @Test
    fun `TC-INV-004-08 accounts not allowed, and a service's inventory or cost account`() {
        val c = Company()
        c.admin
            .post(products, """{"origin":"LOCAL","code":"X1","name":"x","inventoryAccountId":"${c.account("411010101")}"}""", key())
            .expectError(422, "INV_ITEM_ACCOUNT_NOT_ALLOWED")
            .andExpect(jsonPath("$.params.reason").value("NATURE"))
        // 112010101 sits beside the receivables role's account: an asset, so only the group refuses it as inventory.
        c.admin
            .post(products, """{"origin":"LOCAL","code":"X2","name":"x","inventoryAccountId":"${c.account("112010101")}"}""", key())
            .expectError(422, "INV_ITEM_ACCOUNT_NOT_ALLOWED")
            .andExpect(jsonPath("$.params.reason").value("SUBLEDGER_GROUP"))
        val service =
            c.admin
                .post(
                    products,
                    """{"origin":"LOCAL","code":"S1","name":"Servicio","kind":"SERVICIO","inventoryAccountId":"${c.account("113010201")}",
                        |"costAccountId":"${c.account("511010101")}"}
                    """.trimMargin(),
                    key(),
                ).expectError(400, "VALIDATION_FAILED")
        assertEquals(setOf("inventoryAccountId", "costAccountId"), service.fieldNames().toSet())
        // A service may name its sales account.
        c.product(""""kind":"SERVICIO","salesAccountId":"${c.account("411010101")}"""", code = "S2")
    }

    @Test
    fun `TC-INV-004-09 naming accounts needs item_account update`() {
        val c = Company()
        val clerk = signedIn(c.tenant, PRODUCT_READ, PRODUCT_CREATE)
        clerk
            .post(products, """{"origin":"LOCAL","code":"X1","name":"x","salesAccountId":"${c.account("411010101")}"}""", key())
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("item_account.update"))
        assertEquals(0, c.admin.get(products).read<Int>("$.page.total"))
        // Without accounts the clerk creates the product, with a class too.
        c.product(""""classId":"${c.node("AB")}"""", by = clerk)
    }

    @Test
    fun `TC-INV-005-08 the class changes at any time, a new choice must be active`() {
        val c = Company()
        val ab = c.node("AB", extra = """"salesAccountId":"${c.account("411010101")}"""")
        val so = c.node("SO", extra = """"salesAccountId":"${c.account("411010201")}"""")
        val id = c.product(""""classId":"$ab"""")
        c.opening(id) // a product with stock (its inventory account fixed by it, version 2)
        val moved = c.admin.patch("$products/$id", """{"classId":"$so"}""", "\"2\"").andExpect(status().isOk)
        assertEquals("SO", moved.read<String>("$.itemClass.code"))
        assertEquals("411010201", moved.read<String>("$.effective.salesAccount.code"))
        // A product keeps a class deactivated after it chose it; choosing an inactive one is refused.
        c.admin.patch("$classes/$so", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        c.admin.patch("$products/$id", """{"name":"Sigue en SO"}""", "\"3\"").andExpect(status().isOk)
        c.admin.patch("$classes/$ab", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        assertEquals(listOf("REFERENCE_INACTIVE"), c.admin.patch("$products/$id", """{"classId":"$ab"}""", "\"4\"").fieldCodes())
        // null takes it out of the catalogue.
        assertNull(
            c.admin
                .patch("$products/$id", """{"classId":null}""", "\"4\"")
                .andExpect(status().isOk)
                .read<Any?>("$.itemClass"),
        )
        assertTrue(auditEvents(c.tenant, "product.update").first().after!!.contains("classId"))
    }

    @Test
    fun `TC-INV-005-09 the first movement fixes the inventory account, which then does not change`() {
        val c = Company()
        val klass = c.node("AB", extra = """"inventoryAccountId":"${c.account("113020101")}"""")
        val id = c.product(""""classId":"$klass"""")
        val before = c.admin.get("$products/$id").andExpect(status().isOk)
        assertEquals(false, before.read<Boolean>("$.inventoryAccountFixed"))
        assertNull(before.read<Any?>("$.inventoryAccount"))
        // Before any movement the account may still be named and cleared.
        c.admin.patch("$products/$id", """{"inventoryAccountId":"${c.account("113020401")}"}""", "\"1\"").andExpect(status().isOk)
        c.admin.patch("$products/$id", """{"inventoryAccountId":null}""", "\"2\"").andExpect(status().isOk)

        c.opening(id) // the first movement fixes the class's account on the product
        val fixed = c.admin.get("$products/$id").andExpect(status().isOk)
        assertEquals(true, fixed.read<Boolean>("$.inventoryAccountFixed"))
        assertEquals("113020101", fixed.read<String>("$.inventoryAccount.code"))
        assertEquals("PRODUCT", fixed.read<String>("$.effective.inventoryAccount.source"))
        val version = fixed.read<Number>("$.version").toString()
        assertEquals("4", version) // the fix bumps the version
        listOf(""""inventoryAccountId":"${c.account("113020401")}"""", """"inventoryAccountId":null""").forEach { change ->
            val refused = c.admin.patch("$products/$id", "{$change}", "\"$version\"").expectError(409, "INV_INVENTORY_ACCOUNT_FIXED")
            assertEquals(c.account("113020101").toString(), refused.read<String>("$.params.accountId"))
        }
        // The same account is not a change; the other accounts still change.
        c.admin
            .patch(
                "$products/$id",
                """{"inventoryAccountId":"${c.account("113020101")}","costAccountId":"${c.account("511010201")}"}""",
                "\"$version\"",
            ).andExpect(status().isOk)
        // The class's account changes: the product keeps its own.
        c.admin.patch("$classes/$klass", """{"inventoryAccountId":"${c.account("113020401")}"}""", "\"1\"").andExpect(status().isOk)
        assertEquals("113020101", c.admin.get("$products/$id").read<String>("$.effective.inventoryAccount.code"))

        // The database refuses it to the owner too; a product without movements still takes one.
        fun owner(sql: String) = TestTenants.asOwner(c.tenant) { it.prepareStatement(sql).use { s -> s.executeUpdate() } }
        refused("23514", "fixed by its stock movements") {
            owner("UPDATE product SET inventory_account_id = '${c.account("113020401")}', version = version + 1 WHERE id = '$id'")
        }
        val other = c.product()
        owner("UPDATE product SET inventory_account_id = '${c.account("113020401")}', version = version + 1 WHERE id = '$other'")
        // A movement of a product with nothing named fixes the role's account.
        val bare = c.product()
        c.opening(bare)
        assertEquals("113010201", c.admin.get("$products/$bare").read<String>("$.inventoryAccount.code"))
        // The account a product already posts to is fixed even when it sits beside the suppliers' account (the role names it there):
        // the fix records where the stock goes, it names nothing new (BR-INV-015; db-reviewer 2026-12-03, W2).
        owner("UPDATE system_account SET account_id = '${c.account("211010102")}', version = version + 1 WHERE role = 'INVENTORY'")
        val beside = c.product()
        c.opening(beside)
        assertEquals("211010102", c.admin.get("$products/$beside").read<String>("$.inventoryAccount.code"))
        // Naming it on another product is still refused.
        refused("23514", "controlled account") {
            owner("UPDATE product SET inventory_account_id = '${c.account("211010102")}', version = version + 1 WHERE id = '$other'")
        }
        // A service has none, and its list row carries no flag.
        assertNull(
            c.admin
                .get(products)
                .read<List<Any?>>("$.items[*].inventoryAccountFixed")
                .firstOrNull(),
        )
    }

    @Test
    fun `TC-INV-005-10 accounts not allowed on a change, and a service's`() {
        val c = Company()
        val goods = c.product()
        c.admin
            .patch("$products/$goods", """{"costAccountId":"${c.account("411010101")}"}""", "\"1\"")
            .expectError(422, "INV_ITEM_ACCOUNT_NOT_ALLOWED")
        c.admin
            .patch("$products/$goods", """{"businessLineId":"${UUID.randomUUID()}"}""", "\"1\"")
            .expectError(400, "VALIDATION_FAILED")
        val set = c.admin.patch("$products/$goods", """{"costAccountId":"${c.account("511010101")}"}""", "\"1\"").andExpect(status().isOk)
        assertEquals("PRODUCT", set.read<String>("$.effective.costAccount.source"))
        val cleared = c.admin.patch("$products/$goods", """{"costAccountId":null}""", "\"2\"").andExpect(status().isOk)
        assertEquals("ROLE", cleared.read<String>("$.effective.costAccount.source"))
        val service = c.product(""""kind":"SERVICIO"""")
        assertEquals(
            listOf("NOT_ALLOWED_VALUE"),
            c.admin.patch("$products/$service", """{"inventoryAccountId":"${c.account("113010201")}"}""", "\"1\"").fieldCodes(),
        )
    }

    @Test
    fun `TC-INV-005-11 without item_account update only the other fields change`() {
        val c = Company()
        val id = c.product()
        val editor = signedIn(c.tenant, PRODUCT_READ, PRODUCT_UPDATE)
        editor
            .patch("$products/$id", """{"salesAccountId":"${c.account("411010101")}"}""", "\"1\"")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("item_account.update"))
        editor.patch("$products/$id", """{"name":"Otro nombre","classId":"${c.node("AB")}"}""", "\"1\"").andExpect(status().isOk)
        // Repeating the stored value is no change, so it needs no permission.
        editor.patch("$products/$id", """{"salesAccountId":null}""", "\"2\"").andExpect(status().isOk)
    }

    @Test
    fun `the database refuses an inactive class and a service's inventory or cost account, even to the owner`() {
        val c = Company()
        val closed = c.node("OLD")
        val open = c.node("NEW")
        c.admin.patch("$classes/$closed", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        val goods = c.product(""""classId":"$open"""")
        val service = c.product(""""kind":"SERVICIO"""")

        fun owner(sql: String) = TestTenants.asOwner(c.tenant) { it.prepareStatement(sql).use { s -> s.executeUpdate() } }
        refused("23514", "not an active node") {
            owner(
                "INSERT INTO product (tenant_id, code, name, kind, class_id) VALUES ('${c.tenant}', 'DB-1', 'x', 'PRODUCTO', '$closed')",
            )
        }
        refused("23514", "not an active node") {
            owner("UPDATE product SET class_id = '$closed', version = version + 1 WHERE id = '$goods'")
        }
        refused("23514", "product_service_accounts_ck") {
            owner("UPDATE product SET inventory_account_id = '${c.account("113010201")}', version = version + 1 WHERE id = '$service'")
        }
        // A product keeps a class deactivated after it chose it: a change of anything else passes the guard.
        c.admin.patch("$classes/$open", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        owner("UPDATE product SET name = 'Sigue', version = version + 1 WHERE id = '$goods'")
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
        const val CLASS_CREATE = "item_class.create"
        const val CLASS_UPDATE = "item_class.update"
        const val ACCOUNT_UPDATE = "item_account.update"
    }
}
