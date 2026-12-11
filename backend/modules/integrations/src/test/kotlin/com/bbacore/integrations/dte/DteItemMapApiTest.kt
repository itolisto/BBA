package com.bbacore.integrations.dte

import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.fieldErrors
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal const val ITEM_MAP = "/api/v1/dte-item-map"
internal const val PRODUCT_READ = "product.read"

/** A product of the company written as the owner, with the price tier every product needs (BR-INV-006). */
internal fun DteCompany.product(
    kind: String = "PRODUCTO",
    purchasable: Boolean = true,
    active: Boolean = true,
    code: String = unique("P"),
): UUID {
    val id = UUID.randomUUID()
    owner(
        "INSERT INTO product (id, tenant_id, code, name, kind, purchasable, active) VALUES ('$id', '$tenant', '$code', 'Artículo $code', " +
            "'$kind', $purchasable, $active)",
        "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES ('$tenant', '$id', 0, 1)",
    )
    return id
}

/** UC-INT-012's body. */
internal fun mapBody(
    nit: String,
    product: UUID,
    description: String = "Aceite vegetal 1 lt.",
    unit: String = "caja",
    factor: String = "12",
    kind: String = "B",
    extra: String = "",
): String =
    """{"issuerNit":"$nit","description":"$description","unit":"$unit","kind":"$kind","productId":"$product","factor":$factor""" +
        (if (extra.isEmpty()) "" else ",$extra") + "}"

internal fun TestClient.saveMap(
    body: String,
    version: String? = "\"0\"",
): ResultActions = put(ITEM_MAP, body, version)

/** UC-INT-011 resolved through the map (stage 4), UC-INT-012..014 and the map's guard (BR-INT-010). */
class DteItemMapApiTest : DteTestBase() {
    private fun mapper(c: DteCompany): TestClient = signedIn(c.tenant, READ, CREATE, PRODUCT_READ)

    private fun mapCount(c: DteCompany): Int = (c.query("SELECT count(*) AS n FROM dte_item_map").single()["n"] as Number).toInt()

    @Test
    fun `TC-INT-011-01 a row's lines with their answers (BR-INT-010)`() {
        val c = company()
        val nit = c.nitOf(c.supplier())
        val m = mapper(c)
        val oil = c.product()
        val sugar = c.product()
        val rice = c.product()
        val flour = c.product()
        val diaper = c.product()
        m.saveMap(mapBody(nit, oil)).andExpect(status().isOk)
        m.saveMap(mapBody(nit, sugar, description = "AZUCAR 1 LB", unit = "UNI", factor = "7")).andExpect(status().isOk)
        m.saveMap(mapBody(nit, rice, description = "ARROZ", unit = "UNI", factor = "1")).andExpect(status().isOk)
        m.saveMap(mapBody(nit, flour, description = "HARINA", unit = "UNI", factor = "100000")).andExpect(status().isOk)
        m.saveMap(mapBody(nit, diaper, description = "PANAL ETAPA 2", unit = "PAQ", factor = "1")).andExpect(status().isOk)
        // The rice's item is no longer for purchase: its equivalence stays and is not used (A1).
        c.owner("UPDATE product SET purchasable = false, version = version + 1 WHERE id = '$rice'")
        val lines =
            listOf(
                xmlLine(57_600, description = "ACEITE VEGETAL 1 LT", unit = "CAJA", quantity = 2_000),
                xmlLine(1_000, description = "AZUCAR 1 LB", unit = "UNI"),
                xmlLine(500, description = "ARROZ", unit = "UNI"),
                xmlLine(700, description = "FRIJOL", unit = "UNI"),
                xmlLine(5_600, kind = "S", description = "FLETE"),
                xmlLine(1_000, description = "HARINA", unit = "UNI", quantity = 100_000_000),
                xmlLine(1_000, description = "pañal, Etapa-2", unit = "Paq."),
            )
        val batch = c.imported(xmlFile(listOf(xmlRow(c.row(nit, total = 67_400, vat = 0), lines))))
        val answer = m.get("$BATCHES/$batch/rows/${c.rowId(batch, 1)}/lines").andExpect(status().isOk)
        assertEquals((1..7).toList(), answer.read<List<Int>>("$.items[*].lineNo"))
        assertNull(answer.read<Any?>("$.items[0].issue"))
        assertEquals(oil.toString(), answer.read<String>("$.items[0].resolved.productId"))
        assertEquals(24_000, answer.read<Number>("$.items[0].resolved.baseQuantity").toInt())
        assertEquals(2_400, answer.read<Number>("$.items[0].resolved.unitPrice").toInt())
        assertEquals(12, answer.read<Number>("$.items[0].map.factor").toInt())
        assertEquals("PRICE_NOT_EXACT", answer.read<String>("$.items[1].issue.code"))
        assertEquals("PRODUCT_NOT_AVAILABLE", answer.read<String>("$.items[2].issue.code"))
        assertEquals("NOT_PURCHASABLE", answer.read<String>("$.items[2].issue.params.reason"))
        assertEquals(rice.toString(), answer.read<String>("$.items[2].map.product.id"))
        assertEquals("NO_MAP", answer.read<String>("$.items[3].issue.code"))
        assertNull(answer.read<Any?>("$.items[3].map"))
        assertEquals("SERVICE_LINE", answer.read<String>("$.items[4].issue.code"))
        assertEquals("QUANTITY_OUT_OF_RANGE", answer.read<String>("$.items[5].issue.code"))
        assertNull(answer.read<Any?>("$.items[6].issue"))
        assertEquals(diaper.toString(), answer.read<String>("$.items[6].resolved.productId"))
        assertEquals(1_000, answer.read<Number>("$.items[6].resolved.baseQuantity").toInt())
        assertEquals(1_000, answer.read<Number>("$.items[6].resolved.unitPrice").toInt())
    }

    /** Slice 17-rest stage 5 (BR-TAX-030): a line's IDP is outside its price, which the form's inventory line takes. */
    @Test
    fun `TC-INT-011-04 a goods line's price leaves its IDP out`() {
        val c = company()
        val nit = c.nitOf(c.supplier())
        val m = mapper(c)
        val diesel = c.product()
        val gas = c.product()
        val oil = c.product()
        m.saveMap(mapBody(nit, diesel, description = "DIESEL", unit = "GAL", factor = "1")).andExpect(status().isOk)
        m.saveMap(mapBody(nit, gas, description = "GASOLINA", unit = "GAL", factor = "1")).andExpect(status().isOk)
        m.saveMap(mapBody(nit, oil, description = "ACEITE", unit = "UNI", factor = "1")).andExpect(status().isOk)
        val lines =
            listOf(
                // Ten gallons of Q450.00 with Q47.00 of IDP: Q40.30 a gallon.
                xmlLine(45_000, description = "DIESEL", unit = "GAL", quantity = 10_000, idp = 4_700),
                // Three gallons of Q10.01 with Q0.01 of IDP: Q10.00 does not split in three.
                xmlLine(1_001, description = "GASOLINA", unit = "GAL", quantity = 3_000, idp = 1),
                // A line whose IDP is its whole total leaves no price.
                xmlLine(500, description = "ACEITE", unit = "UNI", idp = 500),
            )
        val batch = c.imported(xmlFile(listOf(xmlRow(c.row(nit, total = 46_501, vat = 0, idp = 5_201), lines))))
        val answer = m.get("$BATCHES/$batch/rows/${c.rowId(batch, 1)}/lines").andExpect(status().isOk)
        assertEquals(4_700, answer.read<Number>("$.items[0].idp").toInt())
        assertEquals(diesel.toString(), answer.read<String>("$.items[0].resolved.productId"))
        assertEquals(10_000, answer.read<Number>("$.items[0].resolved.baseQuantity").toInt())
        assertEquals(4_030, answer.read<Number>("$.items[0].resolved.unitPrice").toInt())
        assertEquals("PRICE_NOT_EXACT", answer.read<String>("$.items[1].issue.code"))
        assertEquals("PRICE_NOT_EXACT", answer.read<String>("$.items[2].issue.code"))
        assertNull(answer.read<Any?>("$.items[2].resolved"))
    }

    @Test
    fun `TC-INT-012-01 save and replace (BR-INT-010)`() {
        val c = company()
        val m = mapper(c)
        val p1 = c.product()
        val p2 = c.product()
        val first = m.saveMap(mapBody("1234567-k", p1)).andExpect(status().isOk)
        first.andExpect { assertEquals("\"1\"", it.response.getHeader("ETag")) }
        assertEquals(1, first.read<Int>("$.version"))
        assertEquals("1234567K", first.read<String>("$.issuerNit"))
        assertEquals("ACEITE VEGETAL 1 LT", first.read<String>("$.descriptionKey"))
        assertEquals("CAJA", first.read<String>("$.unitKey"))
        assertEquals(p1.toString(), first.read<String>("$.product.id"))
        assertNull(first.read<Any?>("$.product.unavailable"))
        val second =
            m
                .saveMap(mapBody("1234567K", p2, description = "ACEITE VEGETAL 1 LT", unit = "CAJA", factor = "24"), "\"1\"")
                .andExpect(status().isOk)
        assertEquals(2, second.read<Int>("$.version"))
        assertEquals(first.read<String>("$.id"), second.read<String>("$.id"))
        assertEquals(24, second.read<Int>("$.factor"))
        // A1: nothing changes, no write, no event.
        m
            .saveMap(mapBody("1234567K", p2, description = "ACEITE VEGETAL 1 LT", unit = "CAJA", factor = "24"), "\"2\"")
            .andExpect(status().isOk)
            .also { assertEquals(2, it.read<Int>("$.version")) }
        val stored = c.query("SELECT issuer_nit, description_key, unit_key, product_id, factor, version FROM dte_item_map").single()
        assertEquals("1234567K", stored["issuer_nit"])
        assertEquals("ACEITE VEGETAL 1 LT", stored["description_key"])
        assertEquals("CAJA", stored["unit_key"])
        assertEquals(p2, stored["product_id"])
        assertEquals(2L, (stored["version"] as Number).toLong())
        val events = auditEvents(c.tenant, "dte_item_map.save")
        assertEquals(2, events.size)
        assertNull(events[0].before)
        val before = checkNotNull(events[1].before)
        assertTrue(before.contains("\"factor\": 12"), before)
        val code = c.query("SELECT code FROM product WHERE id = ?", p1).single()["code"] as String
        assertTrue(before.contains("\"product\": \"$code\""), before)
        assertTrue(checkNotNull(events[1].after).contains("\"factor\": 24"))
    }

    @Test
    fun `TC-INT-012-02 the body's checks (E2)`() {
        val c = company()
        val other = company()
        val m = mapper(c)
        val p = c.product()

        fun refused(
            body: String,
            field: String,
            code: String,
        ) {
            val answer = m.saveMap(body).expectError(400, "VALIDATION_FAILED")
            assertTrue(field to code in answer.fieldErrors(), "$field $code in ${answer.fieldErrors()}")
        }
        refused(mapBody("1234567K", p, kind = "S"), "kind", "NOT_ALLOWED_VALUE")
        refused(mapBody("1234567K", p, factor = "0"), "factor", "OUT_OF_RANGE")
        refused(mapBody("1234567K", p, factor = "100001"), "factor", "OUT_OF_RANGE")
        refused(mapBody("1234567K", p, factor = "1.5"), "factor", "INVALID_FORMAT")
        refused(mapBody("1234567K", p, description = "...--- ,"), "description", "REQUIRED")
        refused(mapBody("1234567K", p, unit = "A".repeat(41)), "unit", "TOO_LONG")
        refused(mapBody("abc", p), "issuerNit", "INVALID_FORMAT")
        refused(mapBody("1234567K", p, extra = "\"notes\":\"x\""), "notes", "UNKNOWN_FIELD")
        refused(mapBody("1234567K", other.product()), "productId", "REFERENCE_NOT_FOUND")
        assertEquals(0, mapCount(c))
    }

    @Test
    fun `TC-INT-012-03 the item must be a good for purchase (E4)`() {
        val c = company()
        val m = mapper(c)
        mapOf(
            c.product(active = false, purchasable = false) to "INACTIVE",
            c.product(kind = "SERVICIO") to "NOT_A_GOOD",
            c.product(purchasable = false) to "NOT_PURCHASABLE",
        ).forEach { (product, reason) ->
            m.saveMap(mapBody("1234567K", product)).expectError(422, "INT_MAP_PRODUCT_NOT_ALLOWED").also {
                assertEquals(reason, it.read<String>("$.params.reason"))
                assertEquals(product.toString(), it.read<String>("$.params.productId"))
            }
        }
        assertEquals(0, mapCount(c))
    }

    @Test
    fun `TC-INT-012-04 versions and two first saves`() {
        val c = company()
        val m = mapper(c)
        val p = c.product()
        m.saveMap(mapBody("1234567K", p)).andExpect(status().isOk)
        m.saveMap(mapBody("1234567K", p, factor = "6"), "\"1\"").andExpect(status().isOk)
        m.saveMap(mapBody("1234567K", p, factor = "3"), "\"1\"").expectError(412, "VERSION_CONFLICT").also {
            assertEquals(2, it.read<Int>("$.params.current"))
        }
        m.saveMap(mapBody("1234567K", p, factor = "3"), null).expectError(428, "VERSION_REQUIRED")
        // A new key's first save already made by another person: "0" is stale.
        m.saveMap(mapBody("1234567K", p, factor = "3"), "\"0\"").expectError(412, "VERSION_CONFLICT")

        // Two first saves of a new key at once: one 200 and one 412 with the real version; one row.
        val other = mapper(c)
        val body = mapBody("1234567K", p, description = "AZUCAR", unit = "")
        val pool = Executors.newFixedThreadPool(2)
        val answers =
            try {
                pool
                    .invokeAll(listOf(m, other).map { client -> Callable { client.saveMap(body).andReturn().response } })
                    .map { it.get(60, TimeUnit.SECONDS) }
            } finally {
                pool.shutdown()
            }
        assertEquals(listOf(200, 412), answers.map { it.status }.sorted())
        assertTrue(answers.single { it.status == 412 }.contentAsString.contains("\"current\":1"))
        assertEquals(1, c.query("SELECT id FROM dte_item_map WHERE description_key = 'AZUCAR' AND unit_key = ''").size)
    }

    @Test
    fun `TC-INT-012-05 permissions and tenants`() {
        val a = company()
        val b = company()
        val pa = a.product()
        val pb = b.product()
        a.auditor.saveMap(mapBody("1234567K", pa)).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals(CREATE, it.read<String>("$.params.permission"))
        }
        signedIn(a.tenant, READ, CREATE).saveMap(mapBody("1234567K", pa)).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals(PRODUCT_READ, it.read<String>("$.params.permission"))
        }
        mapper(a).saveMap(mapBody("1234567K", pa)).andExpect(status().isOk)
        mapper(b).saveMap(mapBody("1234567K", pb, factor = "5")).andExpect(status().isOk).also {
            assertEquals(1, it.read<Int>("$.version"))
        }
        val kept = a.query("SELECT product_id, factor, version FROM dte_item_map").single()
        assertEquals(pa, kept["product_id"])
        assertEquals(12, (kept["factor"] as Number).toInt())
        assertEquals(1L, (kept["version"] as Number).toLong())
    }

    @Test
    fun `TC-INT-012-07 the database keeps the map (BR-INT-010)`() {
        val c = company()
        val p = c.product()
        val id = mapper(c).saveMap(mapBody("1234567K", p)).andExpect(status().isOk).read<String>("$.id")

        fun refused(
            reason: String,
            vararg sql: String,
        ) = assertNotNull(c.ownerAttempt(*sql), reason)
        val user = UUID.randomUUID()
        refused(
            "inserted at version 1",
            "INSERT INTO dte_item_map (id, tenant_id, issuer_nit, description_key, unit_key, kind, product_id, factor, created_by, " +
                "updated_by, version) VALUES ('${UUID.randomUUID()}', '${c.tenant}', '1234567K', 'OTRA', '', 'B', '$p', 1, '$user', " +
                "'$user', 2)",
        )
        refused("the key never changes", "UPDATE dte_item_map SET description_key = 'OTRA', version = version + 1 WHERE id = '$id'")
        refused("the version goes up by one", "UPDATE dte_item_map SET factor = 2, version = version + 2 WHERE id = '$id'")
        refused("the version must change", "UPDATE dte_item_map SET factor = 2 WHERE id = '$id'")
        refused("the factor's range", "UPDATE dte_item_map SET factor = 0, version = version + 1 WHERE id = '$id'")
        refused("the factor's top", "UPDATE dte_item_map SET factor = 100001, version = version + 1 WHERE id = '$id'")
        refused(
            "the product of another tenant",
            "UPDATE dte_item_map SET product_id = '${company().product()}', version = version + 1 WHERE id = '$id'",
        )

        fun inserted(
            description: String,
            unit: String = "",
            kind: String = "B",
        ) = "INSERT INTO dte_item_map (id, tenant_id, issuer_nit, description_key, unit_key, kind, product_id, factor, created_by, " +
            "updated_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', '1234567K', '$description', '$unit', '$kind', '$p', 1, '$user', " +
            "'$user')"
        refused("a lower-case key", inserted("aceite"))
        refused("a doubled space", inserted("ACEITE  VEGETAL"))
        refused("a surrounding space", inserted(" ACEITE"))
        refused("an empty description key", inserted(""))
        refused("a unit key over 40", inserted("ACEITE", unit = "U".repeat(41)))
        refused("a service line's kind", inserted("ACEITE", kind = "S"))
        refused("never truncated", "TRUNCATE dte_item_map")
        assertNull(c.ownerAttempt(inserted("ACEITE")), "a well-formed key is accepted")
        assertNull(c.ownerAttempt("UPDATE dte_item_map SET factor = 2, version = version + 1 WHERE id = '$id'"))
    }

    @Test
    fun `TC-INT-013-01 the list, its filters and order`() {
        val c = company()
        val m = mapper(c)
        val p1 = c.product()
        val p2 = c.product()
        val a = m.saveMap(mapBody("1234567K", p1, description = "UNO")).andExpect(status().isOk).read<String>("$.id")
        val b = m.saveMap(mapBody("7654321", p2, description = "AZÚCAR MORENA")).andExpect(status().isOk).read<String>("$.id")
        val d = m.saveMap(mapBody("7654321", p1, description = "TRES")).andExpect(status().isOk).read<String>("$.id")
        // b and d saved in the same instant: the tie goes by id, descending as the main key.
        c.owner(
            "UPDATE dte_item_map SET updated_at = '2026-01-02T00:00:00Z', version = version + 1 WHERE id IN ('$b', '$d')",
            "UPDATE dte_item_map SET updated_at = '2026-01-01T00:00:00Z', version = version + 1 WHERE id = '$a'",
            "UPDATE product SET active = false, version = version + 1 WHERE id = '$p2'",
        )

        fun ids(vararg query: Pair<String, String>) = m.get(ITEM_MAP, *query).andExpect(status().isOk).read<List<String>>("$.items[*].id")
        val tied = listOf(b, d).sortedDescending()
        assertEquals(tied + a, ids())
        assertEquals(tied, ids("nit" to "765-4321"))
        assertEquals(listOf(a, d).sortedBy { it != a }.toSet(), ids("productId" to p1.toString()).toSet())
        assertEquals(listOf(b), ids("q" to "azucar"))
        assertEquals(listOf(a) + tied.sorted(), ids("sort" to "issuerNit"))
        assertEquals(listOf(tied[1]), ids("size" to "1", "page" to "2"))
        val inactive = m.get(ITEM_MAP, "q" to "azucar").read<Map<String, Any?>>("$.items[0].product")
        assertEquals(false, inactive["active"])
        assertEquals("INACTIVE", inactive["unavailable"])
    }

    @Test
    fun `TC-INT-013-02 invalid parameters, permissions and tenants`() {
        val a = company()
        val b = company()
        val m = mapper(a)
        m.saveMap(mapBody("1234567K", a.product())).andExpect(status().isOk)
        m.get(ITEM_MAP, "nit" to "abc").expectError(400, "QUERY_PARAM_INVALID")
        m.get(ITEM_MAP, "q" to "  ").expectError(400, "QUERY_PARAM_INVALID")
        m.get(ITEM_MAP, "q" to "...").expectError(400, "QUERY_PARAM_INVALID")
        m.get(ITEM_MAP, "productId" to "x").expectError(400, "QUERY_PARAM_INVALID")
        m.get(ITEM_MAP, "sort" to "factor").expectError(400, "SORT_FIELD_INVALID")
        m.get(ITEM_MAP, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        m.get(ITEM_MAP, "foo" to "1").expectError(400, "QUERY_PARAM_INVALID")
        a.treasurer.get(ITEM_MAP).expectError(403, "AUTH_FORBIDDEN")
        signedIn(a.tenant, READ).get(ITEM_MAP).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals(PRODUCT_READ, it.read<String>("$.params.permission"))
        }
        assertEquals(emptyList<Any>(), mapper(b).get(ITEM_MAP).andExpect(status().isOk).read<List<Any>>("$.items"))
    }

    @Test
    fun `TC-INT-014-01 remove`() {
        val c = company()
        val m = mapper(c)
        val nit = c.nitOf(c.supplier())
        val p = c.product()
        m.saveMap(mapBody(nit, p, description = "ACEITE", unit = "UNI", factor = "1")).andExpect(status().isOk)
        val id = m.saveMap(mapBody(nit, p, description = "ACEITE", unit = "UNI", factor = "2"), "\"1\"").read<String>("$.id")
        val batch = c.imported(xmlFile(listOf(xmlRow(c.row(nit, total = 1_000, vat = 0), listOf(xmlLine(1_000, description = "Aceite"))))))
        val path = "$BATCHES/$batch/rows/${c.rowId(batch, 1)}/lines"
        assertNull(m.get(path).read<Any?>("$.items[0].issue"))
        m.delete("$ITEM_MAP/$id", "\"2\"").andExpect(status().isNoContent)
        m.delete("$ITEM_MAP/$id", "\"2\"").expectError(404, "RESOURCE_NOT_FOUND")
        val event = auditEvents(c.tenant, "dte_item_map.remove").single()
        assertEquals(id, event.entityId.toString())
        val before = checkNotNull(event.before)
        assertTrue(before.contains("\"description\": \"ACEITE\""), before)
        assertTrue(before.contains("\"factor\": 2"), before)
        assertEquals("NO_MAP", m.get(path).read<String>("$.items[0].issue.code"))
    }

    @Test
    fun `TC-INT-014-02 versions, permissions and tenants`() {
        val a = company()
        val b = company()
        val id = mapper(a).saveMap(mapBody("1234567K", a.product())).andExpect(status().isOk).read<String>("$.id")
        val m = mapper(a)
        m.delete("$ITEM_MAP/$id", "\"2\"").expectError(412, "VERSION_CONFLICT").also {
            assertEquals(1, it.read<Int>("$.params.current"))
        }
        m.delete("$ITEM_MAP/$id").expectError(428, "VERSION_REQUIRED")
        a.auditor.delete("$ITEM_MAP/$id", "\"1\"").expectError(403, "AUTH_FORBIDDEN")
        mapper(b).delete("$ITEM_MAP/$id", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        m.delete("$ITEM_MAP/not-a-uuid", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(1, mapCount(a))
        assertFalse(auditEvents(a.tenant, "dte_item_map.remove").isNotEmpty())
    }
}
