package com.bbacore.partners.cli

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-CLI-013, UC-CLI-014 (BR-CLI-015): the clean-up of the customers from before the segments. Balances: `SaleCustomerApiTest`. */
class CustomerCleanupApiTest : CustomerTestBase() {
    private val proposal = "$path/cleanup-proposal"
    private val cleanup = "$path/cleanup"

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun body(
        ids: List<String>,
        reason: String = "Clientes sin movimiento desde el padrón",
    ) = """{"customerIds":[${ids.joinToString { "\"$it\"" }}],"reason":"$reason"}"""

    @Test
    fun `TC-CLI-013-01 the proposal`() {
        val c = Company()
        val first = c.anterior()
        val second = c.anterior()
        val stopped = c.anterior().also { c.stop(it, "INACTIVO").andExpect(status().isOk) }
        val institutional = c.active()
        val answer = c.manager.get(proposal).andExpect(status().isOk)
        val ids = answer.read<List<String>>("$.items[*].id")
        assertEquals(listOf(first, second), ids)
        assertEquals(2, answer.read<Int>("$.page.total"))
        assertTrue(stopped !in ids && institutional !in ids && c.finalConsumer !in ids)
        val codes = answer.read<List<String>>("$.items[*].code")
        assertEquals(codes.sorted(), codes)
        // No module holds receivables in this module's tests: nothing is held, and no balance is shown.
        assertTrue(answer.read<List<Any?>>("$.items[*].holdReason").all { it == null })
        assertTrue(answer.read<List<Any?>>("$.items[*].balance").all { it == null })
    }

    @Test
    fun `TC-CLI-013-03 sort and permission`() {
        val c = Company()

        fun named(name: String) =
            c.anterior().also {
                assertNull(owner(c.tenant, "UPDATE customer SET legal_name = '$name', version = version + 1 WHERE id = '$it'"))
            }
        val b = named("B Ejemplo")
        val a = named("A Ejemplo")
        assertEquals(listOf(a, b), c.manager.get(proposal, "sort" to "legalName").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(b, a), c.manager.get(proposal, "sort" to "-legalName").read<List<String>>("$.items[*].id"))
        c.manager.get(proposal, "sort" to "nit").expectError(400, "SORT_FIELD_INVALID")
        c.manager.get(proposal, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        c.reviewer
            .get(proposal)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(BLOCK))
    }

    @Test
    fun `TC-CLI-014-02 stopped`() {
        val c = Company()
        val first = c.anterior()
        val second = c.anterior()
        val versions = listOf(first, second).associateWith { c.version(it).toInt() }
        val answer = c.manager.post(cleanup, body(listOf(second, first)), key()).andExpect(status().isOk)
        assertEquals(2, answer.read<Int>("$.stopped"))
        listOf(first, second).forEach { id ->
            c.manager
                .get("$path/$id")
                .andExpect(jsonPath("$.status").value("INACTIVO"))
                .andExpect(jsonPath("$.stopReason").value("Clientes sin movimiento desde el padrón"))
                .andExpect(jsonPath("$.version").value(versions.getValue(id) + 1))
        }
        val stops = auditEvents(c.tenant, "customer.stop")
        assertEquals(2, stops.size)
        assertTrue(stops.all { it.after!!.contains("\"cleanup\": true") && it.severity == "WARNING" })
        val confirmed = auditEvents(c.tenant, "customer.cleanup").single()
        assertTrue(confirmed.after!!.contains("\"count\": 2"))
        assertEquals(0, c.manager.get(proposal).read<Int>("$.page.total"))
        // UC-CLI-009 brings one back at once (BR-CLI-008), still ANTERIOR, so it is proposed again.
        c.manager.post("$path/$first/reactivate", null, ifMatch(c.version(first))).andExpect(status().isOk)
        assertEquals(listOf(first), c.manager.get(proposal).read<List<String>>("$.items[*].id"))
    }

    @Test
    fun `TC-CLI-014-03 refused all or none, by status`() {
        val c = Company()
        val free = c.anterior()
        val institutional = c.active()
        val stopped = c.anterior().also { c.stop(it, "BLOQUEADO").andExpect(status().isOk) }
        val answer =
            c.manager
                .post(cleanup, body(listOf(free, institutional, stopped, c.finalConsumer)), key())
                .expectError(409, "CLI_CLEANUP_REFUSED")
        val refused = answer.read<List<Map<String, String>>>("$.params.customers")
        assertEquals(setOf("STATUS"), refused.map { it["reason"] }.toSet())
        assertEquals(3, refused.size)
        val codes = refused.map { it.getValue("code") }
        assertEquals(codes.sorted(), codes)
        c.manager.get("$path/$free").andExpect(jsonPath("$.status").value("ACTIVO"))
        assertTrue(auditEvents(c.tenant, "customer.cleanup").isEmpty())
    }

    @Test
    fun `TC-CLI-014-04 body`() {
        val c = Company()
        val one = c.anterior()

        fun errors(json: String) =
            c.manager
                .post(cleanup, json, key())
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors()
        assertEquals(setOf("customerIds" to "TOO_SHORT"), errors(body(emptyList())))
        assertEquals(setOf("customerIds" to "TOO_LONG"), errors(body(List(501) { UUID.randomUUID().toString() })))
        assertEquals(setOf("customerIds[1]" to "NOT_UNIQUE"), errors(body(listOf(one, one))))
        assertEquals(setOf("customerIds[0]" to "INVALID_FORMAT"), errors(body(listOf("x"))))
        assertEquals(setOf("customerIds[1]" to "REFERENCE_NOT_FOUND"), errors(body(listOf(one, UUID.randomUUID().toString()))))
        assertEquals(setOf("reason" to "TOO_SHORT"), errors(body(listOf(one), "Baja")))
        assertEquals(setOf("reason" to "TOO_LONG"), errors(body(listOf(one), "x".repeat(201))))
        assertEquals(setOf("reason" to "INVALID_FORMAT"), errors(body(listOf(one), "Dos\\nlíneas")))
        assertEquals(
            setOf("customerIds" to "REQUIRED", "reason" to "REQUIRED"),
            errors("{}"),
        )
        // Another company's customer is not found either (ADR-0004).
        val other = Company().anterior()
        assertEquals(setOf("customerIds[0]" to "REFERENCE_NOT_FOUND"), errors(body(listOf(other))))
        c.manager.get("$path/$one").andExpect(jsonPath("$.status").value("ACTIVO"))
    }

    @Test
    fun `TC-CLI-014-05 key and permission`() {
        val c = Company()
        val one = c.anterior()
        val sent = key()
        val first =
            c.manager
                .post(cleanup, body(listOf(one)), sent)
                .andExpect(status().isOk)
                .body()
        assertEquals(
            first,
            c.manager
                .post(cleanup, body(listOf(one)), sent)
                .andExpect(status().isOk)
                .body(),
        )
        assertEquals(1, auditEvents(c.tenant, "customer.cleanup").size)
        c.manager.post(cleanup, body(listOf(one)), emptyMap()).expectError(400, "VALIDATION_FAILED")
        c.reviewer.post(cleanup, body(listOf(one)), key()).expectError(403, "AUTH_FORBIDDEN")
        assertNull(c.query("SELECT 1 AS x FROM customer WHERE id = ? AND status = 'ACTIVO'", UUID.fromString(one)).singleOrNull())
    }
}
