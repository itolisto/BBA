package com.bbacore.inventory.inv

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.util.UUID

/** UC-INV-001, 002, 004 and 005 as revised by slice 12c stage 2: the purchase presentation of an item (BR-INV-016). */
class ProductPresentationApiTest : AbstractApiTest() {
    private val products = "/api/v1/products"

    private fun company() = InventoryCompany { tenant, permissions -> signedIn(tenant, *permissions) }

    @Test
    fun `TC-INV-004-17 the purchase presentation`() {
        val c = company()
        val box = c.product(""""purchasePresentation":"CAJA","unitsPerPresentation":24""", code = "B-1")
        val plain = c.product(code = "B-2")
        val read = c.admin.get("$products/$box").andExpect(status().isOk)
        assertEquals("CAJA", read.read<String>("$.purchasePresentation"))
        assertEquals(24, read.read<Int>("$.unitsPerPresentation"))
        val other = c.admin.get("$products/$plain")
        assertEquals(
            listOf("UNIDAD", "1"),
            listOf(other.read<String>("$.purchasePresentation"), other.read<Int>("$.unitsPerPresentation").toString()),
        )
        val listed = c.admin.get("$products?q=B-1").andExpect(status().isOk)
        assertEquals(listOf("CAJA"), listed.read<List<String>>("$.items[*].purchasePresentation"))

        fun refused(fields: String): Pair<List<String>, List<String>> {
            val answer =
                c.admin
                    .post(
                        products,
                        """{"origin":"LOCAL","code":"X-${UUID.randomUUID().toString().take(8).uppercase()}","name":"x",$fields}""",
                        key(),
                    ).expectError(400, "VALIDATION_FAILED")
            return answer.fieldNames() to answer.fieldCodes()
        }
        assertEquals(listOf("unitsPerPresentation") to listOf("REQUIRED"), refused(""""purchasePresentation":"CAJA""""))
        assertEquals(listOf("unitsPerPresentation") to listOf("NOT_ALLOWED_VALUE"), refused(""""unitsPerPresentation":12"""))
        assertEquals(
            listOf("purchasePresentation") to listOf("NOT_ALLOWED_VALUE"),
            refused(""""kind":"SERVICIO","purchasePresentation":"DOCENA","unitsPerPresentation":12"""),
        )
        assertEquals(listOf("purchasePresentation") to listOf("NOT_ALLOWED_VALUE"), refused(""""purchasePresentation":"PALET""""))
        assertEquals(
            listOf("unitsPerPresentation") to listOf("OUT_OF_RANGE"),
            refused(""""purchasePresentation":"CAJA","unitsPerPresentation":0"""),
        )
        assertEquals(
            listOf("unitsPerPresentation") to listOf("OUT_OF_RANGE"),
            refused(""""purchasePresentation":"CAJA","unitsPerPresentation":100001"""),
        )
        val after = auditEvents(c.tenant, "product.create").first().after!!
        assertTrue(after.contains("\"purchasePresentation\": \"CAJA\"") && after.contains("\"unitsPerPresentation\": 24"), after)

        // The database keeps the pair, as the owner role.
        fun ownerRefuses(sql: String) {
            val failure =
                runCatching { TestTenants.asOwner(c.tenant) { connection -> connection.createStatement().use { it.execute(sql) } } }
                    .exceptionOrNull()
            val sql = generateSequence(failure) { it.cause }.filterIsInstance<SQLException>().firstOrNull()
            assertEquals("23514", sql?.sqlState, "expected a check violation, got $failure")
        }
        ownerRefuses("UPDATE product SET units_per_presentation = 12 WHERE id = '$plain'")
        val service = c.product(""""kind":"SERVICIO"""", code = "S-1")
        ownerRefuses("UPDATE product SET purchase_presentation = 'CAJA', units_per_presentation = 6 WHERE id = '$service'")
    }

    @Test
    fun `TC-INV-005-27 the presentation changes`() {
        val c = company()
        val box = c.product(""""purchasePresentation":"CAJA","unitsPerPresentation":24""", code = "B-1")

        fun patch(
            id: String,
            body: String,
        ) = c.admin.patch("$products/$id", body, "\"${c.version(id)}\"")

        val pack = patch(box, """{"purchasePresentation":"PAQUETE","unitsPerPresentation":6}""").andExpect(status().isOk)
        assertEquals(
            listOf("PAQUETE", "6"),
            listOf(pack.read<String>("$.purchasePresentation"), pack.read<Int>("$.unitsPerPresentation").toString()),
        )
        val unit = patch(box, """{"purchasePresentation":"UNIDAD"}""").andExpect(status().isOk)
        assertEquals(
            listOf("UNIDAD", "1"),
            listOf(unit.read<String>("$.purchasePresentation"), unit.read<Int>("$.unitsPerPresentation").toString()),
        )
        val missing = patch(box, """{"purchasePresentation":"DOCENA"}""").expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("unitsPerPresentation") to listOf("REQUIRED"), missing.fieldNames() to missing.fieldCodes())
        val changes = auditEvents(c.tenant, "product.update")
        assertTrue(changes.first().before!!.contains("\"purchasePresentation\": \"CAJA\""), changes.first().before)

        // A5: a good with no history in a box becomes a service, back in UNIDAD/1.
        val other = c.product(""""purchasePresentation":"CAJA","unitsPerPresentation":12""", code = "B-2")
        val boxedService = patch(other, """{"kind":"SERVICIO","purchasePresentation":"CAJA"}""").expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("purchasePresentation") to listOf("NOT_ALLOWED_VALUE"), boxedService.fieldNames() to boxedService.fieldCodes())
        val service = patch(other, """{"kind":"SERVICIO"}""").andExpect(status().isOk)
        assertEquals(
            listOf("UNIDAD", "1"),
            listOf(service.read<String>("$.purchasePresentation"), service.read<Int>("$.unitsPerPresentation").toString()),
        )
    }
}
