package com.bbacore.inventory.inv

import com.bbacore.ledger.api.AccountHolds
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** UC-INV-012..014: the item catalogue (BR-INV-014) and the accounts its nodes name (BR-INV-015). */
@Import(ItemClassApiTest.Holds::class)
class ItemClassApiTest : AbstractApiTest() {
    private val path = "/api/v1/item-classes"

    /** What `treasury` answers in the application: the accounts a bank account holds. The module's tests have no treasury. */
    class BankHolds {
        val accounts: MutableSet<UUID> = ConcurrentHashMap.newKeySet()
    }

    @TestConfiguration
    class Holds {
        @Bean
        fun bankHolds() = BankHolds()

        @Bean
        fun bankHolder(bank: BankHolds) =
            object : AccountHolds {
                override fun holder(
                    role: String,
                    accountId: UUID,
                ): String? = if (accountId in bank.accounts) "BANK_ACCOUNT" else null
            }
    }

    @org.springframework.beans.factory.annotation.Autowired
    private lateinit var bank: BankHolds

    /** A company with the official chart, a few system roles, two business lines and a catalogue user. */
    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val chart: Map<String, UUID> = LedgerSeed.chart(tenant)
        val lineA = TestDimensions.businessLine(tenant, "01")
        val lineB = TestDimensions.businessLine(tenant, "02")
        val admin = signedIn(tenant, PRODUCT_READ, ITEM_CLASS_CREATE, ITEM_CLASS_UPDATE, ITEM_ACCOUNT_UPDATE)

        init {
            role("INVENTORY", "113010201")
            role("SALES", "411010101")
            role("COST_OF_SALES", "511010101")
            role("RECEIVABLES", "112010102")
            role("SUPPLIERS", "211010101")
            role("CASH", "111010101")
        }

        fun role(
            role: String,
            code: String,
        ) = TestTenants.asOwner(tenant) { connection ->
            connection.prepareStatement("INSERT INTO system_account (tenant_id, role, account_id) VALUES (?, ?, ?)").use {
                it.setObject(1, tenant)
                it.setString(2, role)
                it.setObject(3, chart.getValue(code))
                it.executeUpdate()
            }
        }

        fun account(code: String): UUID = chart.getValue(code)

        /** A node created through UC-INV-013; its id. */
        fun node(
            code: String,
            name: String = "Nodo $code",
            parent: String? = null,
            extra: String = "",
            by: TestClient = admin,
        ): String {
            val body =
                buildString {
                    append("{\"code\":\"$code\",\"name\":\"$name\"")
                    if (parent != null) append(",\"parentId\":\"$parent\"")
                    if (extra.isNotEmpty()) append(",$extra")
                    append("}")
                }
            return by.post(path, body, key()).andExpect(status().isCreated).read("$.id")
        }
    }

    // ---- UC-INV-012 -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-012-02 shape and effective accounts`() {
        val c = Company()
        val klass = c.node("AB", "Abarrotes", extra = """"inventoryAccountId":"${c.account("113010201")}","businessLineId":"${c.lineA}"""")
        val family = c.node("BEB", "Bebidas", parent = klass)
        val sub = c.node("GAS", "Gaseosas", parent = family, extra = """"salesAccountId":"${c.account("411010101")}"""")
        c.admin.patch("$path/$sub", """{"name":"Gaseosas y más"}""", "\"1\"").andExpect(status().isOk)

        val all = c.admin.get(path).andExpect(status().isOk)
        assertEquals(listOf("AB", "AB/BEB", "AB/BEB/GAS"), all.read<List<String>>("$.items[*].path"))
        assertEquals(listOf(1, 2, 3), all.read<List<Int>>("$.items[*].level"))
        assertEquals(listOf(1, 1, 0), all.read<List<Int>>("$.items[*].childCount"))
        // The family names nothing: its effective inventory account is the class's, the sales account the role's.
        assertNull(all.read<Any?>("$.items[1].inventoryAccount"))
        assertEquals("113010201", all.read<String>("$.items[1].effective.inventoryAccount.code"))
        assertEquals("ANCESTOR", all.read<String>("$.items[1].effective.inventoryAccount.source"))
        assertEquals("ROLE", all.read<String>("$.items[1].effective.salesAccount.source"))
        assertEquals("NODE", all.read<String>("$.items[0].effective.inventoryAccount.source"))
        // The subfamily's own sales account, and the business line two levels up.
        assertEquals("NODE", all.read<String>("$.items[2].effective.salesAccount.source"))
        assertEquals("ANCESTOR", all.read<String>("$.items[2].effective.businessLine.source"))
        assertEquals(0, all.read<Int>("$.items[2].productCount"))
        assertEquals(3, all.read<Int>("$.page.total"))
    }

    @Test
    fun `TC-INV-012-03 default order and a tie`() {
        val c = Company()
        c.node("ZZ", "Mismo nombre")
        c.node("AA", "Mismo nombre")
        assertEquals(listOf("AA", "ZZ"), c.admin.get(path).read<List<String>>("$.items[*].path"))
        // Sorted by name the two tie, and the id breaks it: the order is stable between calls.
        val first = c.admin.get(path, "sort" to "name").read<List<String>>("$.items[*].id")
        assertEquals(first, c.admin.get(path, "sort" to "name").read<List<String>>("$.items[*].id"))
        assertEquals(listOf("ZZ", "AA"), c.admin.get(path, "sort" to "-path").read<List<String>>("$.items[*].path"))
    }

    @Test
    fun `TC-INV-012-04 invalid sort field and parameters`() {
        val c = Company()
        c.admin.get(path, "sort" to "color").expectError(400, "SORT_FIELD_INVALID")
        c.admin.get(path, "level" to "4").expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get(path, "parentId" to "x").expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get(path, "active" to "maybe").expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get(path, "foo" to "1").expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get(path, "size" to "500").expectError(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-INV-012-05 filters`() {
        val c = Company()
        val klass = c.node("AB", "Abarrotes")
        val family = c.node("BEB", "Bebidas", parent = klass)
        c.node("GAS", "Gaseosas", parent = family)
        c.node("SO", "Souvenirs")
        c.admin.patch("$path/${c.node("OLD", "Antigua")}", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        assertEquals(listOf("AB/BEB"), c.admin.get(path, "level" to "2").read<List<String>>("$.items[*].path"))
        assertEquals(listOf("AB/BEB"), c.admin.get(path, "parentId" to klass).read<List<String>>("$.items[*].path"))
        assertEquals(listOf("OLD"), c.admin.get(path, "active" to "false").read<List<String>>("$.items[*].path"))
        assertEquals(listOf("AB/BEB"), c.admin.get(path, "q" to "BEB").read<List<String>>("$.items[*].path"))
        c.node("CA", "Cafés")
        assertEquals(listOf("CA"), c.admin.get(path, "q" to "cafes").read<List<String>>("$.items[*].path"))
        assertEquals(listOf("CA"), c.admin.get(path, "q" to "CAFÉS").read<List<String>>("$.items[*].path"))
    }

    @Test
    fun `TC-INV-012-06 no permission and tenant isolation`() {
        val a = Company()
        val b = Company()
        val own = a.node("AB")
        b.node("ZZ")
        signedIn(a.tenant, STOCK_READ).get(path).expectError(403, "AUTH_FORBIDDEN")
        // Another company's nodes are never listed, and its id as a filter lists nothing.
        assertEquals(listOf("ZZ"), b.admin.get(path).read<List<String>>("$.items[*].path"))
        assertEquals(0, b.admin.get(path, "parentId" to own).read<Int>("$.page.total"))
    }

    // ---- UC-INV-013 -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-013-02 created, audit`() {
        val c = Company()
        val klass = c.node("AB", "Abarrotes")
        val created =
            c.admin
                .post(path, """{"code":"BEB","name":"Bebidas","parentId":"$klass"}""", key())
                .andExpect(status().isCreated)
                .andExpect(header().exists("Location"))
                .andExpect(header().string("ETag", "\"1\""))
        assertEquals(2, created.read<Int>("$.level"))
        assertEquals("AB/BEB", created.read<String>("$.path"))
        assertEquals(true, created.read<Boolean>("$.active"))
        assertEquals(1, c.admin.get(path, "parentId" to klass).read<Int>("$.page.total"))
        val events = auditEvents(c.tenant, "item_class.create")
        assertEquals(2, events.size)
        assertTrue(events.last().after!!.contains("BEB"))
    }

    @Test
    fun `TC-INV-013-03 validation`() {
        val c = Company()
        val bad = c.admin.post(path, """{"code":"be b","name":"","level":2,"extra":1}""", key()).expectError(400, "VALIDATION_FAILED")
        val codes = bad.fieldCodes()
        assertTrue("INVALID_FORMAT" in codes && "REQUIRED" in codes && "UNKNOWN_FIELD" in codes, codes.toString())
        c.admin.post(path, """{"code":"ABCDEFG","name":"Largo"}""", key()).expectError(400, "VALIDATION_FAILED")
        c.admin.post(path, """{"code":"AB","name":"x","parentId":"no"}""", key()).expectError(400, "VALIDATION_FAILED")
        assertEquals(0, c.admin.get(path).read<Int>("$.page.total"))
    }

    @Test
    fun `TC-INV-013-04 code among siblings`() {
        val c = Company()
        val ab = c.node("AB")
        val so = c.node("SO")
        c.node("BEB", parent = ab)
        c.admin.post(path, """{"code":"BEB","name":"Otra","parentId":"$ab"}""", key()).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("NOT_UNIQUE"), c.admin.post(path, """{"code":"AB","name":"Otra"}""", key()).fieldCodes())
        // The same code under another parent is a different node.
        c.admin.post(path, """{"code":"BEB","name":"Bebidas de souvenirs","parentId":"$so"}""", key()).andExpect(status().isCreated)
    }

    @Test
    fun `TC-INV-013-05 parent not usable`() {
        val c = Company()
        val other = Company()
        val ab = c.node("AB")
        val fam = c.node("BEB", parent = ab)
        val sub = c.node("GAS", parent = fam)
        val foreign = other.node("ZZ")
        c.admin.patch("$path/$sub", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        c.admin.patch("$path/$fam", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        assertEquals(listOf("REFERENCE_INACTIVE"), c.admin.post(path, """{"code":"X1","name":"x","parentId":"$fam"}""", key()).fieldCodes())
        val live = c.node("SO")
        val liveFam = c.node("ROP", parent = live)
        val liveSub = c.node("GOR", parent = liveFam)
        assertEquals(
            listOf("NOT_ALLOWED_VALUE"),
            c.admin.post(path, """{"code":"X2","name":"x","parentId":"$liveSub"}""", key()).fieldCodes(),
        )
        assertEquals(
            listOf("REFERENCE_NOT_FOUND"),
            c.admin.post(path, """{"code":"X3","name":"x","parentId":"$foreign"}""", key()).fieldCodes(),
        )
        assertEquals(
            listOf("REFERENCE_NOT_FOUND"),
            c.admin.post(path, """{"code":"X4","name":"x","parentId":"${UUID.randomUUID()}"}""", key()).fieldCodes(),
        )
    }

    @Test
    fun `TC-INV-013-06 accounts`() {
        val c = Company()
        val post = { body: String -> c.admin.post(path, """{"code":"AB","name":"x",$body}""", key()) }

        fun reason(
            field: String,
            account: String,
        ) = post(
            "\"$field\":\"${c.account(account)}\"",
        ).expectError(422, "INV_ITEM_ACCOUNT_NOT_ALLOWED").andReturn().response.contentAsString
        // A grouping account, the wrong family, another role's account, the group of the receivables account.
        assertTrue(reason("inventoryAccountId", "113").contains("NOT_POSTING"))
        assertTrue(reason("inventoryAccountId", "411010101").contains("NATURE"))
        assertTrue(reason("salesAccountId", "111010101").contains("NATURE"))
        assertTrue(reason("inventoryAccountId", "211010101").contains("NATURE"))
        assertTrue(reason("salesAccountId", "113010201").contains("NATURE"))
        assertTrue(reason("costAccountId", "411010101").contains("NATURE"))
        // A role's account of another kind: the VAT credit account is an asset the inventory role does not name.
        c.role("VAT_CREDIT", "112020101")
        assertTrue(reason("inventoryAccountId", "112020101").contains("OTHER_ROLE"))
        // The group of the receivables account (112010101 sits beside 112010102) belongs to the sales documents.
        assertTrue(reason("inventoryAccountId", "112010101").contains("SUBLEDGER_GROUP"))
        // A bank account's ledger account (held by the module that owns the bank accounts).
        bank.accounts += c.account("113010101")
        assertTrue(reason("inventoryAccountId", "113010101").contains("BANK_ACCOUNT"))
        bank.accounts.clear()
        // Unknown, inactive and another company's ids answer the generic field codes.
        assertEquals(listOf("REFERENCE_NOT_FOUND"), post("\"salesAccountId\":\"${UUID.randomUUID()}\"").fieldCodes())
        assertEquals(listOf("REFERENCE_NOT_FOUND"), post("\"businessLineId\":\"${UUID.randomUUID()}\"").fieldCodes())
        assertEquals(listOf("REFERENCE_NOT_FOUND"), post("\"salesAccountId\":\"${Company().account("411010101")}\"").fieldCodes())
        val closed = TestDimensions.businessLine(c.tenant, "09", active = false)
        assertEquals(listOf("REFERENCE_INACTIVE"), post("\"businessLineId\":\"$closed\"").fieldCodes())
        TestTenants.asOwner(c.tenant) { connection ->
            connection.prepareStatement("UPDATE account SET status = 'INACTIVE' WHERE id = ?").use {
                it.setObject(1, c.account("113020101"))
                it.executeUpdate()
            }
        }
        assertEquals(listOf("REFERENCE_INACTIVE"), post("\"inventoryAccountId\":\"${c.account("113020101")}\"").fieldCodes())
        // A valid set of its own kind, the role's account of the kind allowed.
        c.admin
            .post(
                path,
                """{"code":"AB","name":"x","inventoryAccountId":"${c.account("113010201")}","salesAccountId":"${c.account("411010101")}",
                    |"costAccountId":"${c.account("511010101")}","businessLineId":"${c.lineA}"}
                """.trimMargin(),
                key(),
            ).andExpect(status().isCreated)
    }

    @Test
    fun `TC-INV-013-07 permissions`() {
        val c = Company()
        val manager = signedIn(c.tenant, PRODUCT_READ, ITEM_CLASS_CREATE)
        manager
            .post(path, """{"code":"AB","name":"x","salesAccountId":"${c.account("411010101")}"}""", key())
            .expectError(
                403,
                "AUTH_FORBIDDEN",
            ).andExpect(
                org.springframework.test.web.servlet.result.MockMvcResultMatchers
                    .jsonPath(
                        "$.params.permission",
                    ).value("item_account.update"),
            )
        assertEquals(0, c.admin.get(path).read<Int>("$.page.total"))
        manager.post(path, """{"code":"AB","name":"x"}""", key()).andExpect(status().isCreated)
        signedIn(c.tenant, PRODUCT_READ).post(path, """{"code":"CD","name":"x"}""", key()).expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-INV-013-08 idempotent replay`() {
        val c = Company()
        val headers = key()
        val body = """{"code":"AB","name":"x"}"""
        val first =
            c.admin
                .post(path, body, headers)
                .andExpect(status().isCreated)
                .read<String>("$.id")
        assertEquals(
            first,
            c.admin
                .post(path, body, headers)
                .andExpect(status().isCreated)
                .read<String>("$.id"),
        )
        c.admin.post(path, """{"code":"AB","name":"y"}""", headers).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(1, c.admin.get(path).read<Int>("$.page.total"))
    }

    // ---- UC-INV-014 -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-014-02 change, audit`() {
        val c = Company()
        val klass = c.node("AB", "Abarrotes")
        val changed =
            c.admin
                .patch("$path/$klass", """{"name":"Abarrotes y más","salesAccountId":"${c.account("411010101")}"}""", "\"1\"")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals("Abarrotes y más", changed.read<String>("$.name"))
        assertEquals("411010101", changed.read<String>("$.salesAccount.code"))
        val event = auditEvents(c.tenant, "item_class.update").single()
        assertTrue(event.after!!.contains("Abarrotes y más") && event.after!!.contains("salesAccountId"))
        assertTrue(event.before!!.contains("Abarrotes"))
    }

    @Test
    fun `TC-INV-014-03 code, parent and level refused`() {
        val c = Company()
        val klass = c.node("AB")
        val bad = c.admin.patch("$path/$klass", """{"code":"X","parentId":null,"level":1,"path":"X","name":null}""", "\"1\"")
        val codes = bad.expectError(400, "VALIDATION_FAILED").fieldCodes()
        assertEquals(4, codes.count { it == "UNKNOWN_FIELD" })
        assertEquals(1, codes.count { it == "REQUIRED" })
        assertEquals("AB", c.admin.get(path).read<String>("$.items[0].code"))
    }

    @Test
    fun `TC-INV-014-04 stale and missing If-Match`() {
        val c = Company()
        val klass = c.node("AB")
        c.admin.patch("$path/$klass", """{"name":"Uno"}""", "\"1\"").andExpect(status().isOk)
        c.admin.patch("$path/$klass", """{"name":"Dos"}""", "\"1\"").expectError(412, "VERSION_CONFLICT").andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers
                .jsonPath("$.params.current")
                .value(2),
        )
        c.admin.patch("$path/$klass", """{"name":"Dos"}""").expectError(428, "VERSION_REQUIRED")
        assertEquals(1, auditEvents(c.tenant, "item_class.update").size)
    }

    @Test
    fun `TC-INV-014-05 children and parent`() {
        val c = Company()
        val klass = c.node("AB")
        val family = c.node("BEB", parent = klass)
        c.admin
            .patch("$path/$klass", """{"active":false}""", "\"1\"")
            .expectError(409, "INV_CLASS_HAS_ACTIVE_CHILDREN")
            .andExpect(
                org.springframework.test.web.servlet.result.MockMvcResultMatchers
                    .jsonPath("$.params.count")
                    .value(1),
            )
        c.admin.patch("$path/$family", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        c.admin.patch("$path/$klass", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        c.admin.patch("$path/$family", """{"active":true}""", "\"2\"").expectError(409, "INV_CLASS_PARENT_INACTIVE")
        c.admin.patch("$path/$klass", """{"active":true}""", "\"2\"").andExpect(status().isOk)
        c.admin.patch("$path/$family", """{"active":true}""", "\"2\"").andExpect(status().isOk)
    }

    @Test
    fun `TC-INV-014-06 a node with products may be deactivated`() {
        val c = Company()
        val klass = c.node("AB")
        val product = InventoryFixtureProduct.insert(c.tenant, klass)
        c.admin.patch("$path/$klass", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        val node = c.admin.get(path, "active" to "false").andExpect(status().isOk)
        assertEquals(1, node.read<Int>("$.items[0].productCount"))
        val kept = TestTenants.query(c.tenant, "SELECT class_id FROM product WHERE id = ?", UUID.fromString(product)).single()["class_id"]
        assertEquals(UUID.fromString(klass), kept)
    }

    @Test
    fun `TC-INV-014-07 accounts`() {
        val c = Company()
        val klass = c.node("AB")
        c.admin
            .patch("$path/$klass", """{"inventoryAccountId":"${c.account("411010101")}"}""", "\"1\"")
            .expectError(422, "INV_ITEM_ACCOUNT_NOT_ALLOWED")
        c.admin.patch("$path/$klass", """{"salesAccountId":"${UUID.randomUUID()}"}""", "\"1\"").expectError(400, "VALIDATION_FAILED")
        val set = c.admin.patch("$path/$klass", """{"costAccountId":"${c.account("511010101")}"}""", "\"1\"").andExpect(status().isOk)
        assertEquals("NODE", set.read<String>("$.effective.costAccount.source"))
        // null clears the account: the effective one falls back to the role's.
        val cleared = c.admin.patch("$path/$klass", """{"costAccountId":null}""", "\"2\"").andExpect(status().isOk)
        assertNull(cleared.read<Any?>("$.costAccount"))
        assertEquals("ROLE", cleared.read<String>("$.effective.costAccount.source"))
    }

    @Test
    fun `TC-INV-014-08 permissions`() {
        val c = Company()
        val klass = c.node("AB")
        val editor = signedIn(c.tenant, PRODUCT_READ, ITEM_CLASS_UPDATE)
        editor
            .patch("$path/$klass", """{"salesAccountId":"${c.account("411010101")}"}""", "\"1\"")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(
                org.springframework.test.web.servlet.result.MockMvcResultMatchers
                    .jsonPath(
                        "$.params.permission",
                    ).value("item_account.update"),
            )
        assertNull(c.admin.get(path).read<Any?>("$.items[0].salesAccount"))
        editor.patch("$path/$klass", """{"name":"Solo nombre"}""", "\"1\"").andExpect(status().isOk)
        signedIn(c.tenant, PRODUCT_READ).patch("$path/$klass", """{"name":"x"}""", "\"2\"").expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-INV-014-09 the effective accounts follow the change`() {
        val c = Company()
        val klass = c.node("AB")
        val family = c.node("BEB", parent = klass)
        assertEquals("ROLE", c.admin.get(path, "level" to "2").read<String>("$.items[0].effective.inventoryAccount.source"))
        c.admin.patch("$path/$klass", """{"inventoryAccountId":"${c.account("113010101")}"}""", "\"1\"").andExpect(status().isOk)
        val after = c.admin.get(path, "parentId" to klass).andExpect(status().isOk)
        assertEquals("113010101", after.read<String>("$.items[0].effective.inventoryAccount.code"))
        assertEquals("ANCESTOR", after.read<String>("$.items[0].effective.inventoryAccount.source"))
        assertEquals(family, after.read<String>("$.items[0].id"))

        // Slice 12b: an item of the family with a movement keeps the account its stock was fixed on; one without follows the class.
        fun owner(sql: String) = TestTenants.asOwner(c.tenant) { it.prepareStatement(sql).use { s -> s.executeUpdate() } }
        val region = TestDimensions.region(c.tenant, "01")
        val branch = TestDimensions.branch(c.tenant, region, "0101")
        val (moved, still) = UUID.randomUUID() to UUID.randomUUID()
        listOf(moved to "M-1", still to "M-2").forEach { (id, code) ->
            TestTenants.asOwner(c.tenant) { connection ->
                connection.createStatement().use { statement ->
                    statement.executeUpdate(
                        "INSERT INTO product (id, tenant_id, code, name, kind, class_id) VALUES ('$id', '${c.tenant}', '$code', 'x', " +
                            "'PRODUCTO', '$family')",
                    )
                    statement.executeUpdate(
                        "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('${c.tenant}', '$id', 0, 100)",
                    )
                }
            }
        }
        owner(
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in) VALUES " +
                "('${c.tenant}', '$moved', '$branch', '2026-01-02', 'APERTURA', 1000, 100)",
        )
        c.admin.patch("$path/$klass", """{"inventoryAccountId":"${c.account("113020101")}"}""", "\"2\"").andExpect(status().isOk)

        fun inventory(id: UUID) =
            c.admin.get("/api/v1/products/$id").andExpect(status().isOk).let {
                it.read<String>("$.effective.inventoryAccount.code") to it.read<String>("$.effective.inventoryAccount.source")
            }
        assertEquals("113010101" to "PRODUCT", inventory(moved))
        assertEquals("113020101" to "NODE", inventory(still))
    }

    @Test
    fun `TC-INV-014-10 not found, nothing changes`() {
        val c = Company()
        val other = Company()
        val klass = c.node("AB")
        val foreign = other.node("ZZ")
        c.admin.patch("$path/$foreign", """{"name":"x"}""", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        c.admin.patch("$path/not-a-uuid", """{"name":"x"}""", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        val same = c.admin.patch("$path/$klass", "{}", "\"1\"").andExpect(status().isOk)
        assertEquals(1, same.read<Int>("$.version"))
        assertEquals(0, auditEvents(c.tenant, "item_class.update").size)
    }

    // ---- the database ---------------------------------------------------------------------------------------------------------

    @Test
    fun `the database refuses what BR-INV-014 refuses, even to the owner`() {
        val c = Company()
        val klass = c.node("AB")
        val family = c.node("BEB", parent = klass)
        val sub = c.node("GAS", parent = family)
        val closedFamily = c.node("OLD", parent = klass)
        c.admin.patch("$path/$closedFamily", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        val closedClass = c.node("ZZ")
        val child = c.node("YY", parent = closedClass)
        c.admin.patch("$path/$child", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        c.admin.patch("$path/$closedClass", """{"active":false}""", "\"1\"").andExpect(status().isOk)

        fun owner(sql: String) = TestTenants.asOwner(c.tenant) { it.prepareStatement(sql).use { s -> s.executeUpdate() } }
        val check = "23514" // check_violation, raised by the guards
        refused(check, "never change") { owner("UPDATE item_class SET code = 'XX', version = version + 1 WHERE id = '$klass'") }
        refused(check, "never change") { owner("UPDATE item_class SET parent_id = NULL, version = version + 1 WHERE id = '$family'") }
        refused(check, "never change") { owner("UPDATE item_class SET path = 'Q', version = version + 1 WHERE id = '$klass'") }
        refused(check, "active child nodes") { owner("UPDATE item_class SET active = false, version = version + 1 WHERE id = '$klass'") }
        refused(check, "version goes up by one") { owner("UPDATE item_class SET name = 'x' WHERE id = '$klass'") }
        // A child cannot be reactivated under an inactive parent; nothing is inserted under an inactive parent or a subfamily.
        refused(check, "parent is inactive") { owner("UPDATE item_class SET active = true, version = version + 1 WHERE id = '$child'") }
        refused(check, "parent is inactive") {
            owner("INSERT INTO item_class (tenant_id, code, name, parent_id) VALUES ('${c.tenant}', 'N1', 'x', '$closedFamily')")
        }
        refused(check, "no child nodes") {
            owner("INSERT INTO item_class (tenant_id, code, name, parent_id) VALUES ('${c.tenant}', 'N2', 'x', '$sub')")
        }
        refused(check, "starts active") {
            owner("INSERT INTO item_class (tenant_id, code, name, active) VALUES ('${c.tenant}', 'N3', 'x', false)")
        }
        // The path is unique per tenant: a code is used once among the children of a parent, owner or not.
        refused("23505", "item_class_path_uq") {
            owner("INSERT INTO item_class (tenant_id, code, name, parent_id) VALUES ('${c.tenant}', 'BEB', 'x', '$klass')")
        }
        // Nothing is deleted. A TRUNCATE is stopped earlier still, by the foreign keys that point at the table (feature_not_supported).
        refused("P0001", "never deleted") { owner("DELETE FROM item_class WHERE id = '$sub'") }
        refused("0A000", "foreign key") { owner("TRUNCATE item_class") }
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
        const val ITEM_CLASS_CREATE = "item_class.create"
        const val ITEM_CLASS_UPDATE = "item_class.update"
        const val ITEM_ACCOUNT_UPDATE = "item_account.update"
    }
}

/** A product row on a node, written as the owner: the product API takes `class_id` with UC-INV-004 and UC-INV-005 (stage 2). */
internal object InventoryFixtureProduct {
    fun insert(
        tenant: UUID,
        classId: String,
    ): String {
        val id = UUID.randomUUID()
        TestTenants.asOwner(tenant) { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO product (id, tenant_id, code, name, kind, class_id) VALUES (?, ?, 'P-1', 'Producto', 'PRODUCTO', ?)",
                ).use {
                    it.setObject(1, id)
                    it.setObject(2, tenant)
                    it.setObject(3, UUID.fromString(classId))
                    it.executeUpdate()
                }
            // Every product has the tier from zero (BR-INV-006), checked at commit.
            connection
                .prepareStatement("INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES (?, ?, 0, 0)")
                .use {
                    it.setObject(1, tenant)
                    it.setObject(2, id)
                    it.executeUpdate()
                }
        }
        return id.toString()
    }
}
