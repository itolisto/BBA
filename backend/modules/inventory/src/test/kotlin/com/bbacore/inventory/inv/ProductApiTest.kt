package com.bbacore.inventory.inv

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** UC-INV-001..006: products, their kardex and the stock page (BR-INV-001..010). The book is tested in `reporting`. */
class ProductApiTest : AbstractApiTest() {
    private val path = "/api/v1/products"

    private fun company() = InventoryCompany { tenant, permissions -> signedIn(tenant, *permissions) }

    private val today get() = LocalDate.now(clock.withZone(ZoneId.of("America/Guatemala")))

    // ---- UC-INV-001 -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-001-02 filters and paging`() {
        val c = company()
        val water = c.product(""""category":"Bebidas","barcode":"7501","minimum":20000""", code = "AGUA-1")
        c.product(""""category":"Granos"""", code = "ARROZ-1")
        val service = c.product(""""kind":"SERVICIO","category":"Servicios"""", code = "SV-1")
        c.opening(water, c.b1, 18, 240) // low at b1: 18 000 <= 20 000
        c.opening(water, c.b2, 60, 240)

        val all = c.admin.get(path).andExpect(status().isOk)
        assertEquals(listOf("AGUA-1", "ARROZ-1", "SV-1"), all.read<List<String>>("$.items[*].code"))
        assertEquals(3, all.read<Int>("$.page.total"))
        assertEquals(78000, all.read<Int>("$.items[0].quantity"))
        assertEquals(1, all.read<Int>("$.items[0].lowBranches"))
        assertNull(all.read<Any?>("$.items[2].quantity"), "a service holds no stock")

        assertEquals(listOf("AGUA-1"), c.admin.get(path, "q" to "bébidas").read<List<String>>("$.items[*].code"))
        assertEquals(listOf("AGUA-1"), c.admin.get(path, "q" to "7501").read<List<String>>("$.items[*].code"))
        assertEquals(listOf("SV-1"), c.admin.get(path, "kind" to "SERVICIO").read<List<String>>("$.items[*].code"))
        assertEquals(listOf("AGUA-1"), c.admin.get(path, "low" to "true").read<List<String>>("$.items[*].code"))
        c.admin.patch("$path/$service", """{"active":false}""", "\"${c.version(service)}\"").andExpect(status().isOk)
        assertEquals(listOf("SV-1"), c.admin.get(path, "active" to "false").read<List<String>>("$.items[*].code"))
        val page = c.admin.get(path, "size" to "2", "page" to "2").andExpect(status().isOk)
        assertEquals(listOf("SV-1"), page.read<List<String>>("$.items[*].code"))
        assertEquals(false, page.read<Boolean>("$.page.hasNext"))
    }

    @Test
    fun `TC-INV-001-03 cost hidden without stock_cost read`() {
        val c = company()
        val p = c.product(""""priceTiers":[{"fromQuantity":0,"unitPrice":450}]""")
        c.opening(p, c.b1, 10, 240)
        val reader = signedIn(c.tenant, PRODUCT_READ, STOCK_READ)
        val plain = reader.get(path).andExpect(status().isOk)
        assertNull(plain.read<Any?>("$.items[0].averageCost"))
        assertNull(plain.read<Any?>("$.items[0].value"))
        assertEquals(450, plain.read<Int>("$.items[0].basePrice"))
        assertEquals(10000, plain.read<Int>("$.items[0].quantity"))
        val costed = c.admin.get(path).andExpect(status().isOk)
        assertEquals(240, costed.read<Int>("$.items[0].averageCost"))
        assertEquals(2400, costed.read<Int>("$.items[0].value"))
    }

    @Test
    fun `TC-INV-001-04 default sort, name sort and invalid parameters`() {
        val c = company()
        c.product(""""category":"x"""", code = "A-1")
        c.admin.patch("$path/${c.product(code = "B-1")}", """{"name":"Alfa"}""", "\"1\"").andExpect(status().isOk)
        assertEquals(listOf("A-1", "B-1"), c.admin.get(path).read<List<String>>("$.items[*].code"))
        assertEquals(listOf("B-1", "A-1"), c.admin.get(path, "sort" to "name").read<List<String>>("$.items[*].code"))
        assertEquals(listOf("B-1", "A-1"), c.admin.get(path, "sort" to "-code").read<List<String>>("$.items[*].code"))
        c.admin.get(path, "sort" to "price").expectError(400, "SORT_FIELD_INVALID")
        c.admin.get(path, "kind" to "OTRO").expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get(path, "low" to "false").expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get(path, "foo" to "1").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-INV-001-05 tenant isolation, TC-INV-001-06 no permission`() {
        val a = company()
        val b = company()
        a.product(code = "A-ONLY")
        b.product(code = "B-ONLY")
        val list = b.admin.get(path).andExpect(status().isOk)
        assertEquals(listOf("B-ONLY"), list.read<List<String>>("$.items[*].code"))
        assertEquals(1, list.read<Int>("$.page.total"))
        signedIn(a.tenant, STOCK_READ).get(path).expectError(403, "AUTH_FORBIDDEN")
    }

    // ---- UC-INV-002 -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-002-02 stock per branch and the low flag`() {
        val c = company()
        val p = c.product(""""minimum":20000,"priceTiers":[{"fromQuantity":24000,"unitPrice":400},{"fromQuantity":0,"unitPrice":450}]""")
        val never = c.product()
        c.opening(p, c.b1, 60, 100)
        c.opening(p, c.b2, 18, 100)
        c.opening(never, c.b1, 1, 100)
        val page =
            c.admin
                .get("$path/$p")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"1\""))
        assertEquals(listOf(0, 24000), page.read<List<Int>>("$.priceTiers[*].fromQuantity"))
        assertEquals(listOf("0101", "0102"), page.read<List<String>>("$.stock[*].branch.code"))
        assertEquals(listOf(false, true), page.read<List<Boolean>>("$.stock[*].low"))
        assertEquals(listOf(100, 100), page.read<List<Int>>("$.stock[*].averageCost"))
        assertFalse(c.admin.get("$path/$never").read<Boolean>("$.stock[0].low"), "a minimum of 0 is never low")
    }

    @Test
    fun `TC-INV-002-03 not found and tenant isolation`() {
        val a = company()
        val b = company()
        val p = a.product()
        b.admin.get("$path/$p").expectError(404, "RESOURCE_NOT_FOUND")
        a.admin.get("$path/not-a-uuid").expectError(404, "RESOURCE_NOT_FOUND")
        a.admin.get("$path/${UUID.randomUUID()}").expectError(404, "RESOURCE_NOT_FOUND")
    }

    // ---- UC-INV-003 -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-003-01 kardex newest first with a cursor`() {
        val c = company()
        val p = c.product()
        (1..5).forEach { c.opening(p, c.b1, it.toLong(), 100, LocalDate.of(2026, 1, it)) }
        c.opening(p, c.b2, 9, 100)
        val first = c.admin.get("$path/$p/movements", "branchId" to c.b1.toString(), "size" to "2").andExpect(status().isOk)
        assertEquals(listOf(5, 4), first.read<List<Int>>("$.items[*].sequence"))
        assertEquals(listOf(15000, 10000), first.read<List<Int>>("$.items[*].balanceQuantity"))
        val second =
            c.admin.get("$path/$p/movements", "branchId" to c.b1.toString(), "size" to "2", "cursor" to first.read("$.page.nextCursor"))
        assertEquals(listOf(3, 2), second.read<List<Int>>("$.items[*].sequence"))
        val third =
            c.admin.get("$path/$p/movements", "branchId" to c.b1.toString(), "size" to "2", "cursor" to second.read("$.page.nextCursor"))
        assertEquals(listOf(1), third.read<List<Int>>("$.items[*].sequence"))
        assertEquals(false, third.read<Boolean>("$.page.hasNext"))
    }

    @Test
    fun `TC-INV-003-02 cost columns gated`() {
        val c = company()
        val p = c.product()
        c.opening(p, c.b1, 4, 250)
        val reader = signedIn(c.tenant, STOCK_READ)
        val plain = reader.get("$path/$p/movements", "branchId" to c.b1.toString()).andExpect(status().isOk)
        listOf("unitCost", "valueIn", "valueOut", "balanceValue").forEach { assertNull(plain.read<Any?>("$.items[0].$it"), it) }
        val costed = c.admin.get("$path/$p/movements", "branchId" to c.b1.toString())
        assertEquals(250, costed.read<Int>("$.items[0].unitCost"))
        assertEquals(1000, costed.read<Int>("$.items[0].balanceValue"))
    }

    @Test
    fun `TC-INV-003-03 branch required, bad cursor, unknown sort`() {
        val c = company()
        val p = c.product()
        c.admin.get("$path/$p/movements").expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get("$path/$p/movements", "branchId" to "x").expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get("$path/$p/movements", "branchId" to c.b1.toString(), "cursor" to "garbage").expectError(400, "CURSOR_INVALID")
        c.admin.get("$path/$p/movements", "branchId" to c.b1.toString(), "sort" to "sequence").expectError(400, "QUERY_PARAM_INVALID")
        assertEquals(
            0,
            c.admin
                .get("$path/$p/movements", "branchId" to UUID.randomUUID().toString())
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-INV-003-04 tenant isolation and no permission`() {
        val a = company()
        val b = company()
        val p = a.product()
        a.opening(p, a.b1, 1, 1)
        b.admin.get("$path/$p/movements", "branchId" to a.b1.toString()).expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(a.tenant, PRODUCT_READ).get("$path/$p/movements", "branchId" to a.b1.toString()).expectError(403, "AUTH_FORBIDDEN")
    }

    // ---- UC-INV-004 -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-004-02 created with defaults, audit`() {
        val c = company()
        val created =
            c.admin
                .post(path, """{"origin":"LOCAL","code":"AB-001","name":"Agua pura 600 ml"}""", key())
                .andExpect(status().isCreated)
                .andExpect(header().exists("Location"))
                .andExpect(header().string("ETag", "\"1\""))
        assertEquals("PRODUCTO", created.read<String>("$.kind"))
        assertEquals("unidad", created.read<String>("$.unit"))
        assertEquals(0, created.read<Int>("$.minimum"))
        assertEquals(true, created.read<Boolean>("$.active"))
        assertEquals(listOf(0), created.read<List<Int>>("$.priceTiers[*].fromQuantity"))
        assertEquals(0, created.read<Int>("$.basePrice"))
        val events = auditEvents(c.tenant, "product.create")
        assertEquals(1, events.size)
        assertTrue(events.single().after!!.contains("AB-001"))
    }

    @Test
    fun `TC-INV-004-03 validation`() {
        val c = company()
        c.product(""""barcode":"123"""", code = "TAKEN")
        val bad =
            c.admin
                .post(path, """{"origin":"LOCAL","code":"ab 1","name":"","priceTiers":[{"fromQuantity":5,"unitPrice":1}]}""", key())
                .expectError(400, "VALIDATION_FAILED")
        assertTrue(bad.fieldNames().containsAll(listOf("code", "name", "priceTiers")), bad.body())
        val dup =
            c.admin
                .post(
                    path,
                    """{"origin":"LOCAL","code":"TAKEN","name":"x","barcode":"123"}""",
                    key(),
                ).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("NOT_UNIQUE", "NOT_UNIQUE"), dup.fieldCodes())
        c.admin
            .post(
                path,
                """{"origin":"LOCAL","code":"T2","name":"x","priceTiers":[{"fromQuantity":0,"unitPrice":1},{"fromQuantity":0,"unitPrice":2}]}""",
                key(),
            ).expectError(400, "VALIDATION_FAILED")
        val service =
            c.admin
                .post(
                    path,
                    """{"origin":"LOCAL","code":"S1","name":"x","kind":"SERVICIO","minimum":1000}""",
                    key(),
                ).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("minimum"), service.fieldNames())
        c.admin.post(path, """{"origin":"LOCAL","code":"K1","name":"x","kind":"OTRO"}""", key()).expectError(400, "VALIDATION_FAILED")
        c.admin.post(path, """{"origin":"LOCAL","code":"U1","name":"x","color":"rojo"}""", key()).expectError(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-INV-004-04 idempotent replay, TC-INV-004-05 no permission`() {
        val c = company()
        val k = key()
        val first = c.admin.post(path, """{"origin":"LOCAL","code":"R-1","name":"Uno"}""", k).andExpect(status().isCreated)
        val again = c.admin.post(path, """{"origin":"LOCAL","code":"R-1","name":"Uno"}""", k).andExpect(status().isCreated)
        assertEquals(first.read<String>("$.id"), again.read<String>("$.id"))
        assertEquals(1, c.admin.get(path).read<Int>("$.page.total"))
        c.admin.post(path, """{"origin":"LOCAL","code":"R-1","name":"Uno"}""").expectError(400, "VALIDATION_FAILED")
        signedIn(
            c.tenant,
            PRODUCT_READ,
        ).post(path, """{"origin":"LOCAL","code":"R-2","name":"Dos"}""", key()).expectError(403, "AUTH_FORBIDDEN")
    }

    // ---- UC-INV-005 -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-005-02 change the minimum and the category, audit, the tiers refused here (revision 12d)`() {
        val c = company()
        val p = c.product()
        val changed =
            c.admin
                .patch("$path/$p", """{"minimum":5000,"category":"Granos"}""", "\"1\"")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals(5000, changed.read<Int>("$.minimum"))
        val cleared = c.admin.patch("$path/$p", """{"category":null}""", "\"2\"").andExpect(status().isOk)
        assertNull(cleared.read<Any?>("$.category"))
        val event = auditEvents(c.tenant, "product.update").first()
        assertTrue(event.after!!.contains("category") && event.before!!.contains("minimum"), event.after)
        // UC-INV-005 as revised by slice 12d: the tiers change only through UC-INV-025.
        val refused =
            c.admin
                .patch("$path/$p", """{"priceTiers":[{"fromQuantity":0,"unitPrice":900}]}""", "\"3\"")
                .expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("UNKNOWN_FIELD"), refused.fieldCodes())
    }

    @Test
    fun `TC-INV-005-03 code refused, kind and name required, TC-INV-005-05 nothing changes`() {
        val c = company()
        val p = c.product()
        // Revision 12a (stage 2b): the kind is no longer an unknown field; the code still is.
        val refused =
            c.admin.patch("$path/$p", """{"code":"OTRO","kind":null,"name":null}""", "\"1\"").expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("REQUIRED", "REQUIRED", "UNKNOWN_FIELD"), refused.fieldCodes().sorted())
        val other = c.admin.patch("$path/$p", """{"kind":"OTRO"}""", "\"1\"").expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("NOT_ALLOWED_VALUE"), other.fieldCodes())
        assertEquals("PRODUCTO", c.admin.get("$path/$p").read<String>("$.kind"))
        val same = c.admin.patch("$path/$p", """{"name":"Producto P-1"}""", "\"1\"").andExpect(status().isOk)
        assertEquals(1, same.read<Int>("$.version"))
        assertEquals(0, auditEvents(c.tenant, "product.update").size)
    }

    @Test
    fun `TC-INV-005-04 stale and missing If-Match`() {
        val c = company()
        val p = c.product()
        c.admin.patch("$path/$p", """{"name":"Nuevo"}""", "\"7\"").expectError(412, "VERSION_CONFLICT")
        c.admin.patch("$path/$p", """{"name":"Nuevo"}""").expectError(428, "VERSION_REQUIRED")
    }

    @Test
    fun `TC-INV-005-06 deactivate and the product still lists`() {
        val c = company()
        val p = c.product()
        c.opening(p, c.b1, 3, 100)
        c.admin.patch("$path/$p", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        assertEquals(listOf(false), c.admin.get(path).read<List<Boolean>>("$.items[*].active"))
        assertEquals(3000, c.admin.get("$path/$p").read<Int>("$.stock[0].quantity"))
        val transfer =
            c.admin
                .post(
                    "/api/v1/stock-transfers",
                    """{"originBranchId":"${c.b1}","destinationBranchId":"${c.b2}","lines":[{"productId":"$p","quantity":1000}]}""",
                    key(),
                ).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("REFERENCE_INACTIVE"), transfer.fieldCodes())
        company().admin.patch("$path/$p", """{"active":true}""", "\"2\"").expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(c.tenant, PRODUCT_READ).patch("$path/$p", """{"active":true}""", "\"2\"").expectError(403, "AUTH_FORBIDDEN")
    }

    // ---- UC-INV-006 -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-INV-006-02 matrix, totals and totalValue`() {
        val c = company()
        val p1 = c.product(code = "A")
        val p2 = c.product(code = "B")
        c.product(""""kind":"SERVICIO"""", code = "S")
        c.opening(p1, c.b1, 10, 100)
        c.opening(p1, c.b3, 5, 100)
        c.opening(p2, c.b2, 2, 300)
        TestDimensions.setActive(c.tenant, "branch", c.b3, false)
        val stock = c.admin.get("/api/v1/stock").andExpect(status().isOk)
        assertEquals(listOf("0101", "0102", "0103"), stock.read<List<String>>("$.branches[*].code"), "the inactive branch holds stock")
        assertEquals(listOf("A", "B"), stock.read<List<String>>("$.items[*].product.code"), "no service")
        assertEquals(listOf(10000, 0, 5000), stock.read<List<Int>>("$.items[0].cells[*].quantity"))
        assertEquals(15000, stock.read<Int>("$.items[0].quantity"))
        assertEquals(2100, stock.read<Int>("$.totalValue"))
        val one = c.admin.get("/api/v1/stock", "branchId" to c.b1.toString()).andExpect(status().isOk)
        assertEquals(listOf("0101"), one.read<List<String>>("$.branches[*].code"))
        assertEquals(1000, one.read<Int>("$.totalValue"))
        c.admin.get("/api/v1/stock", "sort" to "code").expectError(400, "QUERY_PARAM_INVALID")
        c.admin.get("/api/v1/stock", "foo" to "1").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-INV-006-03 low per branch, not on the total`() {
        val c = company()
        val p = c.product(""""minimum":20000""")
        c.opening(p, c.b1, 18, 1)
        c.opening(p, c.b2, 60, 1)
        val stock = c.admin.get("/api/v1/stock", "low" to "true").andExpect(status().isOk)
        assertEquals(listOf(true, false, false), stock.read<List<Boolean>>("$.items[0].cells[*].low"))
        assertEquals(78000, stock.read<Int>("$.items[0].quantity"))
    }

    @Test
    fun `TC-INV-006-07 withStock keeps the products holding stock, at the branch asked for or at any`() {
        val c = company()
        val held = c.product("", code = "HELD")
        c.product("", code = "EMPTY")
        val other = c.product("", code = "OTHER")
        c.opening(held, c.b1, 4, 1)
        c.opening(other, c.b2, 9, 1)
        val all = c.admin.get("/api/v1/stock", "withStock" to "true").andExpect(status().isOk)
        assertEquals(listOf("HELD", "OTHER"), all.read<List<String>>("$.items[*].product.code"))
        assertEquals(2, all.read<Int>("$.page.total"))
        val atFirst = c.admin.get("/api/v1/stock", "withStock" to "true", "branchId" to c.b1.toString()).andExpect(status().isOk)
        assertEquals(listOf("HELD"), atFirst.read<List<String>>("$.items[*].product.code"))
        assertEquals(
            3,
            c.admin
                .get("/api/v1/stock")
                .andExpect(status().isOk)
                .read<Int>("$.page.total"),
            "without it the empty one stays",
        )
        c.admin.get("/api/v1/stock", "withStock" to "no").andExpect(status().isBadRequest)
    }

    @Test
    fun `TC-INV-006-06 the low list leaves out an inactive product, the whole list keeps it`() {
        val c = company()
        val active = c.product(""""minimum":20000""", code = "LOW-ACTIVE")
        val inactive = c.product(""""minimum":20000""", code = "LOW-INACTIVE")
        c.opening(active, c.b1, 18, 1)
        c.opening(inactive, c.b1, 18, 1)
        c.admin.patch("$path/$inactive", """{"active":false}""", "\"${c.version(inactive)}\"").andExpect(status().isOk)
        val low = c.admin.get("/api/v1/stock", "low" to "true").andExpect(status().isOk)
        assertEquals(listOf("LOW-ACTIVE"), low.read<List<String>>("$.items[*].product.code"), "BR-INV-004 as revised, user 2026-12-08")
        val all = c.admin.get("/api/v1/stock").andExpect(status().isOk)
        assertEquals(listOf("LOW-ACTIVE", "LOW-INACTIVE"), all.read<List<String>>("$.items[*].product.code"))
    }

    @Test
    fun `TC-INV-006-04 value hidden without stock_cost read, TC-INV-006-05 tenant isolation`() {
        val a = company()
        val b = company()
        val p = a.product(code = "A-ONLY")
        a.opening(p, a.b1, 1, 100)
        val reader = signedIn(a.tenant, STOCK_READ).get("/api/v1/stock").andExpect(status().isOk)
        assertNull(reader.read<Any?>("$.totalValue"))
        assertNull(reader.read<Any?>("$.items[0].value"))
        assertEquals(1000, reader.read<Int>("$.items[0].quantity"))
        val other = b.admin.get("/api/v1/stock").andExpect(status().isOk)
        assertEquals(0, other.read<List<Any>>("$.items").size)
        assertEquals(0, other.read<Int>("$.totalValue"))
    }
}
