package com.bbacore.inventory.inv

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val IMPORT = "product.import"
private const val IMPORTS = "/api/v1/product-imports"
private const val CLASSES = "/api/v1/item-classes"

/**
 * UC-INV-035 and UC-INV-036: the item import (slice 12g, BR-INV-033), and UC-INV-005's review note (A6). Every row here is
 * synthetic, the shape of the client's file; no real item is used.
 */
class ProductImportApiTest : AbstractApiTest() {
    /** A company with a class AB holding a family BEB "Bebidas", and a person who may import and do everything else. */
    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val admin: TestClient = signedIn(tenant, *ALL, IMPORT, CLASS_CREATE, "item_class.update")
        val ab: String = node("AB", "Abarrotes")
        val beb: String = node("BEB", "Bebidas", ab)

        fun node(
            code: String,
            name: String,
            parent: String? = null,
        ): String =
            admin
                .post(CLASSES, """{"code":"$code","name":"$name"${parent?.let { ""","parentId":"$it"""" } ?: ""}}""", key())
                .andExpect(status().isCreated)
                .read("$.id")

        fun product(
            code: String,
            barcode: String? = null,
        ): String =
            admin
                .post(
                    "/api/v1/products",
                    """{"origin":"LOCAL","code":"$code","name":"Producto $code"${barcode?.let { ""","barcode":"$it"""" } ?: ""}}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")

        fun check(
            rows: List<String>,
            by: TestClient = admin,
        ) = by.post("$IMPORTS/check", body(rows))

        fun import(
            rows: List<String>,
            by: TestClient = admin,
            headers: Map<String, String> = key(),
        ) = by.post(IMPORTS, body(rows), headers)

        fun rows(
            sql: String,
            vararg parameters: Any?,
        ): List<Map<String, Any?>> = TestTenants.query(tenant, sql, *parameters)

        fun count(sql: String): Long = (rows(sql).single().values.single() as Number).toLong()
    }

    private fun body(rows: List<String>) = """{"rows":[${rows.joinToString(",")}]}"""

    /** One row of the file's shape; [extra] adds or replaces fields, `null` leaves a field out. */
    private fun row(
        code: String,
        classCode: String = "AB",
        family: Pair<String, String> = "BEB" to "Bebidas",
        subfamily: Pair<String, String> = "AGU" to "Aguas",
        barcode: String? = null,
        unit: String? = "unidad",
        note: String? = null,
        extra: String = "",
    ): String =
        buildString {
            append("{\"code\":\"$code\",\"name\":\"Artículo $code\"")
            if (barcode != null) append(",\"barcode\":\"$barcode\"")
            if (unit != null) append(",\"unit\":\"$unit\"")
            if (note != null) append(",\"reviewNote\":\"$note\"")
            append(",\"classCode\":\"$classCode\",\"familyCode\":\"${family.first}\",\"familyName\":\"${family.second}\"")
            append(",\"subfamilyCode\":\"${subfamily.first}\",\"subfamilyName\":\"${subfamily.second}\"")
            append(extra)
            append("}")
        }

    @Test
    fun `TC-INV-035-01 each row's outcome, nothing written`() {
        val c = Company()
        c.product("T-OLD")
        c.product("T-BAR", barcode = "7400000000999")
        val old = c.node("OLD", "Antigua", c.beb)
        c.admin.patch("$CLASSES/$old", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        val before = c.count("SELECT count(*) FROM product")
        c
            .check(
                listOf(
                    row("T-1"),
                    row("T-OLD"),
                    row("T-2", classCode = "ZZ"),
                    row("T-3", family = "BEB" to "Otras bebidas"),
                    row("T-4", barcode = "7400000000999"),
                    row("T-5", subfamily = "OLD" to "Antigua"),
                    row("T-6", family = "SNK" to "Snacks", subfamily = "PAP" to "Papas"),
                ),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.rows[0].outcome").value("NEW"))
            .andExpect(jsonPath("$.rows[1].outcome").value("EXISTS"))
            .andExpect(jsonPath("$.rows[1].code").value("T-OLD"))
            .andExpect(jsonPath("$.rows[2].outcome").value("REFUSED"))
            .andExpect(jsonPath("$.rows[2].problems[0].field").value("classCode"))
            .andExpect(jsonPath("$.rows[2].problems[0].code").value("INV_IMPORT_CLASS_UNKNOWN"))
            .andExpect(jsonPath("$.rows[2].problems[0].params.classCode").value("ZZ"))
            .andExpect(jsonPath("$.rows[3].problems[0].field").value("familyName"))
            .andExpect(jsonPath("$.rows[3].problems[0].code").value("INV_IMPORT_NODE_NAME_MISMATCH"))
            .andExpect(jsonPath("$.rows[3].problems[0].params.path").value("AB/BEB"))
            .andExpect(jsonPath("$.rows[4].problems[0].code").value("INV_IMPORT_BARCODE_TAKEN"))
            .andExpect(jsonPath("$.rows[4].problems[0].params.product").value("T-BAR"))
            .andExpect(jsonPath("$.rows[5].problems[0].field").value("subfamilyCode"))
            .andExpect(jsonPath("$.rows[5].problems[0].code").value("REFERENCE_INACTIVE"))
            .andExpect(jsonPath("$.rows[6].outcome").value("NEW"))
            .andExpect(jsonPath("$.counts.new").value(2))
            .andExpect(jsonPath("$.counts.exists").value(1))
            .andExpect(jsonPath("$.counts.refused").value(4))
            // Each node once, families first, then by path; nothing has an id.
            .andExpect(jsonPath("$.newNodes.length()").value(3))
            .andExpect(jsonPath("$.newNodes[0].path").value("AB/SNK"))
            .andExpect(jsonPath("$.newNodes[0].level").value(2))
            .andExpect(jsonPath("$.newNodes[1].path").value("AB/BEB/AGU"))
            .andExpect(jsonPath("$.newNodes[2].path").value("AB/SNK/PAP"))
            .andExpect(jsonPath("$.newNodes[2].id").doesNotExist())
        assertEquals(before, c.count("SELECT count(*) FROM product"))
        assertEquals(0, c.count("SELECT count(*) FROM item_class WHERE path IN ('AB/SNK', 'AB/BEB/AGU')"))
        assertTrue(auditEvents(c.tenant, "product_import.chunk").isEmpty())
    }

    @Test
    fun `TC-INV-035-02 faults, no permission, another company's class`() {
        val c = Company()
        val b = Company()
        b.node("QQ", "Otra clase")
        val answer = c.check(listOf(row("T-1", unit = null))).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("rows[0].unit"), answer.fieldNames())
        assertEquals(listOf("REQUIRED"), answer.fieldCodes())
        signedIn(c.tenant, *ALL)
            .post("$IMPORTS/check", body(listOf(row("T-1"))))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(IMPORT))
        c
            .check(listOf(row("T-1", classCode = "QQ")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.rows[0].problems[0].code").value("INV_IMPORT_CLASS_UNKNOWN"))
    }

    @Test
    fun `TC-INV-036-01 import a chunk`() {
        val c = Company()
        val existing = c.product("T-OLD")
        val answer =
            c
                .import(
                    listOf(
                        row(
                            "T-1",
                            family = "SNK" to "Snacks",
                            subfamily = "PAP" to "Papas",
                            note = "Unidad incompleta",
                            barcode = "7400000000017",
                        ),
                        row("T-2"),
                        row("T-OLD"),
                    ),
                ).andExpect(status().isOk)
                .andExpect(jsonPath("$.created.length()").value(2))
                .andExpect(jsonPath("$.created[0].row").value(1))
                .andExpect(jsonPath("$.created[0].code").value("T-1"))
                .andExpect(jsonPath("$.created[1].row").value(2))
                .andExpect(jsonPath("$.skipped[0].row").value(3))
                .andExpect(jsonPath("$.skipped[0].code").value("T-OLD"))
                .andExpect(jsonPath("$.newNodes.length()").value(3))
                .andExpect(jsonPath("$.newNodes[0].path").value("AB/SNK"))
                .andExpect(jsonPath("$.newNodes[1].path").value("AB/BEB/AGU"))
                .andExpect(jsonPath("$.newNodes[2].path").value("AB/SNK/PAP"))
        val first = answer.read<String>("$.created[0].id")
        val pap = answer.read<String>("$.newNodes[2].id")
        c.admin
            .get("/api/v1/products/$first")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.kind").value("PRODUCTO"))
            .andExpect(jsonPath("$.name").value("Artículo T-1"))
            .andExpect(jsonPath("$.barcode").value("7400000000017"))
            .andExpect(jsonPath("$.unit").value("unidad"))
            .andExpect(jsonPath("$.minimum").value(0))
            .andExpect(jsonPath("$.active").value(true))
            .andExpect(jsonPath("$.purchasable").value(true))
            .andExpect(jsonPath("$.sellable").value(false))
            .andExpect(jsonPath("$.consumable").value(false))
            .andExpect(jsonPath("$.purchasePresentation").value("UNIDAD"))
            .andExpect(jsonPath("$.unitsPerPresentation").value(1))
            .andExpect(jsonPath("$.origin").doesNotExist())
            .andExpect(jsonPath("$.itemClass.id").value(pap))
            .andExpect(jsonPath("$.itemClass.path").value("AB/SNK/PAP"))
            .andExpect(jsonPath("$.priceTiers.length()").value(1))
            .andExpect(jsonPath("$.priceTiers[0].unitPrice").value(0))
            .andExpect(jsonPath("$.reviewNote").value("Unidad incompleta"))
            .andExpect(jsonPath("$.version").value(1))
        // The creation's history row, with no reason (BR-INV-025); no own account, no stock.
        val history =
            c.rows(
                "SELECT reason, before_prices::text AS b, after_prices::text AS a FROM product_price_change WHERE product_id = ?",
                UUID.fromString(first),
            )
        assertEquals(1, history.size)
        assertNull(history.single()["reason"])
        assertEquals("[]", history.single()["b"])
        val own =
            c
                .rows(
                    "SELECT inventory_account_id, sales_account_id, cost_account_id, business_line_id FROM product WHERE id = ?",
                    UUID.fromString(first),
                ).single()
        assertTrue(own.values.all { it == null })
        assertEquals(0, c.count("SELECT count(*) FROM stock_movement"))
        // The existing product is unchanged; the nodes exist once, active.
        c.admin
            .get("/api/v1/products/$existing")
            .andExpect(jsonPath("$.version").value(1))
            .andExpect(jsonPath("$.name").value("Producto T-OLD"))
        assertEquals(3, c.count("SELECT count(*) FROM item_class WHERE path IN ('AB/SNK', 'AB/BEB/AGU', 'AB/SNK/PAP') AND active"))
        val event = auditEvents(c.tenant, "product_import.chunk").single()
        assertEquals("product_import", event.entityType)
        assertNull(event.entityId)
        assertEquals("INFO", event.severity)
        assertTrue(event.after!!.contains("\"T-1\"") && event.after!!.contains("\"AB/SNK/PAP\""), event.after)
    }

    @Test
    fun `TC-INV-036-02 every field error in one answer`() {
        val c = Company()

        fun refused(
            body: String,
            vararg expected: Pair<String, String>,
        ) {
            val answer = c.admin.post(IMPORTS, body, key()).expectError(400, "VALIDATION_FAILED")
            assertEquals(expected.toSet(), answer.fieldNames().zip(answer.fieldCodes()).toSet())
        }
        refused(body(emptyList()), "rows" to "OUT_OF_RANGE")
        refused(body(List(500) { row("T-$it") }), "rows" to "OUT_OF_RANGE")
        refused(
            body(
                listOf(
                    row("T-1", unit = null),
                    row("ab"),
                    row("T-3", family = "BEBIDAS" to "Bebidas"),
                    row("T-1", barcode = "740"),
                    row("T-5", barcode = "740", extra = ",\"price\":100"),
                    row("T-6", note = "dos\\nlíneas"),
                ),
            ),
            "rows[0].unit" to "REQUIRED",
            "rows[1].code" to "INVALID_FORMAT",
            "rows[2].familyCode" to "TOO_LONG",
            "rows[3].code" to "NOT_UNIQUE",
            "rows[4].barcode" to "NOT_UNIQUE",
            "rows[4].price" to "UNKNOWN_FIELD",
            "rows[5].reviewNote" to "INVALID_FORMAT",
        )
        assertEquals(0, c.count("SELECT count(*) FROM product"))
    }

    @Test
    fun `TC-INV-036-03 a refusal leaves nothing written`() {
        val c = Company()
        c.product("T-BAR", barcode = "7400000000999")
        val old = c.node("OLD", "Antigua", c.beb)
        c.admin.patch("$CLASSES/$old", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        val good = row("T-1", family = "SNK" to "Snacks", subfamily = "PAP" to "Papas")
        c
            .import(listOf(good, row("T-2", classCode = "ZZ")))
            .expectError(422, "INV_IMPORT_CLASS_UNKNOWN")
            .andExpect(jsonPath("$.params.row").value(2))
            .andExpect(jsonPath("$.params.classCode").value("ZZ"))
        c
            .import(listOf(good, row("T-2", family = "BEB" to "Otras")))
            .expectError(409, "INV_IMPORT_NODE_NAME_MISMATCH")
            .andExpect(jsonPath("$.params.row").value(2))
            .andExpect(jsonPath("$.params.path").value("AB/BEB"))
        // The same new family named twice otherwise within the chunk.
        c
            .import(listOf(good, row("T-2", family = "SNK" to "Botanas", subfamily = "PAP" to "Papas")))
            .expectError(409, "INV_IMPORT_NODE_NAME_MISMATCH")
            .andExpect(jsonPath("$.params.path").value("AB/SNK"))
        c
            .import(listOf(good, row("T-2", barcode = "7400000000999")))
            .expectError(409, "INV_IMPORT_BARCODE_TAKEN")
            .andExpect(jsonPath("$.params.row").value(2))
            .andExpect(jsonPath("$.params.product").value("T-BAR"))
        val inactive = c.import(listOf(good, row("T-2", subfamily = "OLD" to "Antigua"))).expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("rows[1].subfamilyCode"), inactive.fieldNames())
        assertEquals(listOf("REFERENCE_INACTIVE"), inactive.fieldCodes())
        assertEquals(0, c.count("SELECT count(*) FROM product WHERE code IN ('T-1', 'T-2')"))
        assertEquals(0, c.count("SELECT count(*) FROM item_class WHERE path LIKE 'AB/SNK%'"))
        assertTrue(auditEvents(c.tenant, "product_import.chunk").isEmpty())
    }

    @Test
    fun `TC-INV-036-04 idempotency, no permission, another company`() {
        val a = Company()
        val b = Company()
        val headers = key()
        val first = a.import(listOf(row("T-1")), headers = headers).andExpect(status().isOk).body()
        val again = a.import(listOf(row("T-1")), headers = headers).andExpect(status().isOk).body()
        assertEquals(first, again)
        a.import(listOf(row("T-2")), headers = headers).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(1, auditEvents(a.tenant, "product_import.chunk").size)
        signedIn(a.tenant, *ALL)
            .post(IMPORTS, body(listOf(row("T-3"))), key())
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(IMPORT))
        // Company B imports the code A holds: its own product, A's untouched.
        b.import(listOf(row("T-1"))).andExpect(status().isOk).andExpect(jsonPath("$.created.length()").value(1))
        assertEquals(1, a.count("SELECT count(*) FROM product WHERE code = 'T-1'"))
        assertEquals(1, b.count("SELECT count(*) FROM product WHERE code = 'T-1'"))
    }

    @Test
    fun `TC-INV-036-05 499 rows in one chunk`() {
        val c = Company()
        val rows = List(499) { row("T-%03d".format(it), barcode = "74%011d".format(it), subfamily = "S${it % 5}" to "Sub ${it % 5}") }
        c
            .import(rows)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.created.length()").value(499))
            .andExpect(jsonPath("$.newNodes.length()").value(5))
        assertEquals(499, c.count("SELECT count(*) FROM product"))
        assertEquals(499, c.count("SELECT count(*) FROM product_price_change"))
        assertEquals(499, c.count("SELECT count(*) FROM product_price_tier"))
    }

    @Test
    fun `TC-INV-036-06 two imports at once serialise`() {
        val c = Company()
        val other = signedIn(c.tenant, IMPORT)
        val chunks =
            listOf(
                listOf(row("T-1", family = "SNK" to "Snacks", subfamily = "PAP" to "Papas"), row("T-SHARED")),
                listOf(row("T-2", family = "SNK" to "Snacks", subfamily = "PAP" to "Papas"), row("T-SHARED")),
            )
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val answers =
                listOf(c.admin, other)
                    .zip(chunks)
                    .map { (by, chunk) ->
                        pool.submit<Int> {
                            start.await()
                            c
                                .import(chunk, by = by)
                                .andReturn()
                                .response.status
                        }
                    }.also { start.countDown() }
                    .map { it.get(60, TimeUnit.SECONDS) }
            assertEquals(listOf(200, 200), answers)
        } finally {
            pool.shutdownNow()
        }
        assertEquals(1, c.count("SELECT count(*) FROM item_class WHERE path = 'AB/SNK'"))
        assertEquals(3, c.count("SELECT count(*) FROM product WHERE code IN ('T-1', 'T-2', 'T-SHARED')"))
        val skipped = auditEvents(c.tenant, "product_import.chunk").map { it.after!! }
        assertEquals(1, skipped.count { it.contains("\"skipped\": [\"T-SHARED\"]") }, skipped.toString())
    }

    @Test
    fun `TC-INV-005-29 the review note rewritten and cleared`() {
        val c = Company()
        val id = c.import(listOf(row("T-1", note = "Longitud no estándar"))).andExpect(status().isOk).read<String>("$.created[0].id")
        c.admin
            .patch("/api/v1/products/$id", """{"reviewNote":"Unidad revisada"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.reviewNote").value("Unidad revisada"))
        c.admin
            .patch("/api/v1/products/$id", """{"reviewNote":null}""", "\"2\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.reviewNote").doesNotExist())
        c.admin
            .patch("/api/v1/products/$id", """{"reviewNote":"${"x".repeat(501)}"}""", "\"3\"")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_LONG"))
        c.admin
            .patch("/api/v1/products/$id", """{"reviewNote":"dos\nlíneas"}""", "\"3\"")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        val events = auditEvents(c.tenant, "product.update")
        assertEquals(2, events.size)
        assertTrue(events[0].before!!.contains("Longitud no estándar") && events[0].after!!.contains("Unidad revisada"), events[0].after)
        assertTrue(events[1].after!!.contains("\"reviewNote\": null"), events[1].after)
    }
}
