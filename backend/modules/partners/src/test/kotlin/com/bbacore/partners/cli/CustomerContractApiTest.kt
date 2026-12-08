package com.bbacore.partners.cli

import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-CLI-015 (BR-CLI-016): an institutional customer's contracts, and UC-CLI-002's answer with them. */
class CustomerContractApiTest : CustomerTestBase() {
    /** A business line of the company, as the owner role; its id. */
    private fun Company.businessLine(
        code: String,
        active: Boolean = true,
    ): String =
        TestTenants
            .asOwner(tenant) { connection ->
                connection
                    .prepareStatement("INSERT INTO business_line (tenant_id, code, name, active) VALUES (?, ?, ?, ?) RETURNING id")
                    .use {
                        it.setObject(1, tenant)
                        it.setString(2, code)
                        it.setString(3, "Línea $code")
                        it.setBoolean(4, active)
                        it.executeQuery().use { rows -> rows.next().let { rows.getObject(1, UUID::class.java) } }
                    }
            }.toString()

    private fun Company.replace(
        id: String,
        contracts: String,
        by: com.bbacore.testsupport.TestClient = assistant,
        version: String = version(id),
    ) = by.put("$path/$id/contracts", """{"contracts":[$contracts]}""", "\"$version\"")

    private fun contract(
        reference: String,
        unit: String = "Unidad 1",
        line: String? = null,
        from: String? = null,
        to: String? = null,
    ) = """{"reference":"$reference","unit":"$unit","businessLineId":${line?.let { "\"$it\"" }},""" +
        """"validFrom":${from?.let { "\"$it\"" }},"validTo":${to?.let { "\"$it\"" }}}"""

    @Test
    fun `TC-CLI-015-02 replaced by reference`() {
        val c = Company()
        val line = c.businessLine("07")
        val id = c.active()
        val status = c.assistant.get("$path/$id").read<String>("$.status")
        c
            .replace(id, contract("CT-A", "Placa P-001", line, "2026-01-01", "2026-12-31") + "," + contract("CT-B"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.contracts.length()").value(2))
            .andExpect(jsonPath("$.contracts[0].reference").value("CT-A"))
            .andExpect(jsonPath("$.contracts[0].businessLine.code").value("07"))
            .andExpect(jsonPath("$.contracts[0].validFrom").value("2026-01-01"))
        val before = c.assistant.get("$path/$id")
        val rowA = before.read<String>("$.contracts[0].id")
        val version = before.read<Int>("$.version")
        val after =
            c
                .replace(id, contract("ct-a", "Placa P-002", line) + "," + contract("CT-C"))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.version").value(version + 1))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.round.number").value(1))
        assertEquals(listOf("ct-a", "CT-C"), after.read<List<String>>("$.contracts[*].reference"))
        assertEquals(rowA, after.read<String>("$.contracts[0].id"))
        assertEquals("Placa P-002", after.read<String>("$.contracts[0].unit"))
        assertEquals(2, after.read<Int>("$.contracts[0].version"))
        assertEquals(1, after.read<Int>("$.contracts[1].version"))
        val events = auditEvents(c.tenant, "customer.contracts")
        assertEquals(2, events.size)
        assertTrue(events.last().before!!.contains("CT-B") && !events.last().after!!.contains("CT-B"))
        // A1: an empty set removes them all; the page always answers the set.
        c.replace(id, "").andExpect(status().isOk).andExpect(jsonPath("$.contracts.length()").value(0))
        c.assistant.get("$path/$id").andExpect(jsonPath("$.contracts.length()").value(0))
        // The list never carries them.
        c.assistant.get(path).andExpect(jsonPath("$.items[0].contracts").doesNotExist())
    }

    @Test
    fun `TC-CLI-015-03 body`() {
        val c = Company()
        val id = c.active()
        val inactive = c.businessLine("05", active = false)
        val active = c.businessLine("06")
        assertEquals(
            setOf(
                "contracts[1].reference" to "NOT_UNIQUE",
                "contracts[2].reference" to "TOO_LONG",
                "contracts[3].unit" to "REQUIRED",
                "contracts[4].validTo" to "OUT_OF_RANGE",
                "contracts[5].validFrom" to "INVALID_FORMAT",
                "contracts[5].businessLineId" to "INVALID_FORMAT",
            ),
            c
                .replace(
                    id,
                    listOf(
                        contract("CT-1"),
                        contract("ct-1"),
                        contract("x".repeat(41)),
                        """{"reference":"CT-3"}""",
                        contract("CT-4", from = "2026-05-01", to = "2026-04-30"),
                        """{"reference":"CT-5","unit":"U","validFrom":"01/05/2026","businessLineId":"x"}""",
                    ).joinToString(","),
                ).expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            setOf("contracts[0].businessLineId" to "REFERENCE_NOT_FOUND", "contracts[1].businessLineId" to "REFERENCE_INACTIVE"),
            c
                .replace(id, contract("CT-1", line = UUID.randomUUID().toString()) + "," + contract("CT-2", line = inactive))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            setOf("contracts" to "REQUIRED"),
            c.assistant
                .put("$path/$id/contracts", "{}", "\"${c.version(id)}\"")
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            setOf("contracts" to "TOO_LONG"),
            c.replace(id, List(101) { contract("CT-$it") }.joinToString(",")).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            0,
            c.assistant
                .get("$path/$id")
                .read<List<Any>>("$.contracts")
                .size,
        )
        // A kept contract whose business line was deactivated since is not refused (only a new or changed line is checked).
        c.replace(id, contract("CT-1", line = active)).andExpect(status().isOk)
        assertTrue(owner(c.tenant, "UPDATE business_line SET active = false, version = version + 1 WHERE id = '$active'") == null)
        c
            .replace(id, contract("CT-1", "Otra unidad", active))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.contracts[0].businessLine.active").value(false))
        c
            .replace(id, contract("CT-2", line = active))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_INACTIVE"))
    }

    @Test
    fun `TC-CLI-015-04 segment, status, version, permission`() {
        val c = Company()
        val associate = c.active(""""segment":"SOCIO","customerType":"PERSONA","employeeCode":"${nextCode()}"""")
        c
            .replace(associate, contract("CT-1"))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("contracts"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
            .andExpect(jsonPath("$.fieldErrors[0].params.segment").value("SOCIO"))
        val id = c.active()
        c.replace(id, contract("CT-1"), version = "0").expectError(412, "VERSION_CONFLICT")
        c.assistant.put("$path/$id/contracts", """{"contracts":[]}""").expectError(428, "VERSION_REQUIRED")
        c.reviewer.put("$path/$id/contracts", """{"contracts":[]}""", "\"${c.version(id)}\"").expectError(403, "AUTH_FORBIDDEN")
        c.replace(UUID.randomUUID().toString(), "", version = "1").expectError(404, "RESOURCE_NOT_FOUND")
        // E5: under review it may change; stopped it may not.
        val pending = c.request()
        c.replace(pending, contract("CT-1")).andExpect(status().isOk)
        c.stop(id, "INACTIVO").andExpect(status().isOk)
        c.replace(id, contract("CT-1")).expectError(409, "CLI_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("INACTIVO"))
    }

    @Test
    fun `TC-CLI-015-05 the database keeps the contracts`() {
        val c = Company()
        val institutional = c.active()
        val associate = c.active(""""segment":"SOCIO","customerType":"PERSONA","employeeCode":"${nextCode()}"""")

        fun insert(
            customer: String,
            reference: String,
            from: String? = null,
            to: String? = null,
        ) = owner(
            c.tenant,
            "INSERT INTO customer_contract (id, tenant_id, customer_id, reference, unit, valid_from, valid_to) VALUES " +
                "(uuidv7(), '${c.tenant}', '$customer', '$reference', 'U', ${from?.let { "'$it'" } ?: "NULL"}, " +
                "${to?.let { "'$it'" } ?: "NULL"})",
        )
        assertEquals(CHECK, insert(associate, "CT-1"))
        assertEquals(null, insert(institutional, "CT-1"))
        assertEquals("23505", insert(institutional, "ct-1"))
        assertEquals(CHECK, insert(institutional, "CT-2", "2026-05-01", "2026-04-30"))
        assertEquals(CHECK, insert(institutional, " CT-3"))
        // The application role cannot move a contract to another customer.
        val moved =
            asApp(c.tenant, "UPDATE customer_contract SET customer_id = '$associate' WHERE customer_id = '$institutional'")
        assertNotNull(moved.exceptionOrNull())
        // Nor can the owner, and every change raises the version by one.
        assertEquals(
            CHECK,
            owner(
                c.tenant,
                "UPDATE customer_contract SET customer_id = '$associate', version = version + 1 WHERE customer_id = '$institutional'",
            ),
        )
        assertEquals(CHECK, owner(c.tenant, "UPDATE customer_contract SET unit = 'V' WHERE customer_id = '$institutional'"))
        assertEquals(
            null,
            owner(c.tenant, "UPDATE customer_contract SET unit = 'V', version = version + 1 WHERE customer_id = '$institutional'"),
        )
        // A customer that leaves INSTITUCIONAL keeps its contracts, read only.
        assertEquals(
            null,
            owner(c.tenant, "UPDATE customer SET segment = 'PUBLICO', version = version + 1 WHERE id = '$institutional'"),
        )
        assertEquals(
            1,
            c.assistant
                .get("$path/$institutional")
                .read<List<Any>>("$.contracts")
                .size,
        )
        assertEquals(CHECK, owner(c.tenant, "DELETE FROM customer_contract WHERE customer_id = '$institutional'"))
        assertEquals(
            CHECK,
            owner(c.tenant, "UPDATE customer_contract SET unit = 'W', version = version + 1 WHERE customer_id = '$institutional'"),
        )
        // RLS: another company sees none of them.
        assertEquals(0, asApp(Company().tenant, "SELECT id FROM customer_contract").getOrThrow().size)
    }
}
