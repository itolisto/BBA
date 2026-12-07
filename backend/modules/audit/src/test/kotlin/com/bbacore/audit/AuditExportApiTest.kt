package com.bbacore.audit

import com.bbacore.audit.AuditFixture.Event
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/** UC-AUD-003: the audit log as a CSV file (BR-AUD-004). */
class AuditExportApiTest : AbstractApiTest() {
    private val path = "/api/v1/audit-events/export"

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    /** The file's lines without the byte order mark, which is checked once. */
    private fun ResultActions.lines(): List<String> {
        val bytes = andReturn().response.contentAsByteArray
        assertEquals(listOf(0xEF, 0xBB, 0xBF), bytes.take(3).map { it.toInt() and 0xFF })
        return String(bytes, 3, bytes.size - 3, Charsets.UTF_8).split("\r\n").dropLast(1)
    }

    /** A company with an exporter signed in; [only] narrows the file to the fixture's events. */
    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val exporterPerson = TestUsers.createPerson()
        val exporterId: UUID =
            TestUsers.addUser(
                exporterPerson,
                tenant,
                TestUsers.createProfile(tenant, "EXP_${UUID.randomUUID().toString().take(6).uppercase()}", "audit.read", "audit.export"),
                name = "Auditora Exportadora",
            )
        val client: TestClient = client().also { it.signIn(exporterPerson.email).andExpect(status().isOk) }
        val only = "action" to "account.update"
    }

    private val june = arrayOf("dateFrom" to "2026-06-01", "dateTo" to "2026-06-30")

    @Test
    fun `TC-AUD-003-02 the file, TC-AUD-003-04 the export's event`() {
        val c = Company()
        val user = TestUsers.addUser(TestUsers.createPerson(), c.tenant, name = "María Pérez")
        val entity = UUID.randomUUID()
        AuditFixture.write(
            c.tenant,
            // 18:00 UTC is noon in Guatemala; 2026-07-01T03:00Z is still 30 June there.
            Event(
                occurredAt = Instant.parse("2026-06-15T18:00:00Z"),
                actorId = user,
                entityId = entity,
                severity = "WARNING",
                before = """{"name": "Caja", "code": "111"}""",
                after = """{"name": "=CMD()", "code": "111"}""",
                ip = "203.0.113.7",
                userAgent = "Mozilla/5.0",
                traceId = "6a1f0c2b",
            ),
            Event(occurredAt = Instant.parse("2026-07-01T03:00:00Z"), entityId = null),
            Event(occurredAt = Instant.parse("2026-07-01T06:00:00Z")),
        )

        val answer =
            c.client
                .get(path, *june, c.only)
                .andExpect(status().isOk)
                .andExpect(header().string("Content-Type", "text/csv;charset=UTF-8"))
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"bitacora-2026-06-01-2026-06-30.csv\""))
        val lines = answer.lines()
        assertEquals(
            "\"Fecha y hora (Guatemala)\",\"Usuario\",\"Acción\",\"Tipo de registro\",\"Id del registro\",\"Severidad\",\"Antes\"," +
                "\"Después\",\"Dirección IP\",\"Navegador\",\"Traza\"",
            lines[0],
        )
        // Newest first; the system as "Sistema"; the change as compact JSON; a formula in a value stays text (the cell is quoted).
        assertEquals(3, lines.size, lines.joinToString("\n"))
        assertEquals("\"2026-06-30 21:00:00\",\"Sistema\",\"account.update\",\"account\",,\"Información\",,,,,", lines[1])
        assertEquals(
            "\"2026-06-15 12:00:00\",\"María Pérez\",\"account.update\",\"account\",\"$entity\",\"Alerta\"," +
                "\"{\"\"code\"\":\"\"111\"\",\"\"name\"\":\"\"Caja\"\"}\",\"{\"\"code\"\":\"\"111\"\",\"\"name\"\":\"\"=CMD()\"\"}\"," +
                "\"203.0.113.7\",\"Mozilla/5.0\",\"6a1f0c2b\"",
            lines[2],
        )

        // The export is itself an event, WARNING, with the filters and the number of events (BR-AUD-004).
        val event = auditEvents(c.tenant, "audit.export").single()
        assertEquals("WARNING", event.severity)
        assertEquals("audit_log", event.entityType)
        assertEquals(c.exporterId, event.actorId)
        listOf("\"dateFrom\": \"2026-06-01\"", "\"dateTo\": \"2026-06-30\"", "\"action\": [\"account.update\"]", "\"events\": 2", "\"csv\"")
            .forEach { assertTrue(event.after!!.contains(it), event.after) }

        // Oldest first on request.
        val ascending =
            c.client
                .get(path, *june, c.only, "sort" to "occurredAt")
                .andExpect(status().isOk)
                .lines()
        assertTrue(ascending[1].startsWith("\"2026-06-15 12:00:00\""), ascending[1])
    }

    @Test
    fun `TC-AUD-003-03 filters and tenant isolation`() {
        val c = Company()
        val other = Company()
        val record = UUID.randomUUID()
        AuditFixture.write(
            c.tenant,
            Event(occurredAt = Instant.parse("2026-06-10T18:00:00Z"), severity = "CRITICAL", entityId = record),
            Event(occurredAt = Instant.parse("2026-06-11T18:00:00Z"), severity = "INFO"),
        )
        AuditFixture.write(other.tenant, Event(occurredAt = Instant.parse("2026-06-12T18:00:00Z")))

        assertEquals(
            2,
            c.client
                .get(path, *june, c.only)
                .andExpect(status().isOk)
                .lines()
                .size - 1,
        )
        assertEquals(
            1,
            c.client
                .get(path, *june, c.only, "severity" to "CRITICAL")
                .lines()
                .size - 1,
        )
        assertEquals(
            1,
            c.client
                .get(path, *june, "entityType" to "account", "entityId" to "$record")
                .lines()
                .size - 1,
        )
        // Another company's events never reach the file.
        val theirs = other.client.get(path, *june, other.only).lines()
        assertEquals(2, theirs.size)
        assertTrue(theirs[1].startsWith("\"2026-06-12 12:00:00\""), theirs[1])
    }

    @Test
    fun `TC-AUD-003-05 more events than one file holds`() {
        val c = Company()
        // 50 001 events in one statement, as the owner: one more than the bound (bba.audit.csv-max-events).
        TestTenants.asOwner(c.tenant) {
            it.createStatement().executeUpdate(
                "INSERT INTO audit_event (tenant_id, occurred_at, severity, actor_type, action, entity_type) " +
                    "SELECT '${c.tenant}', timestamptz '2026-06-02' + g * interval '1 second', 'INFO', 'SYSTEM', 'account.update', " +
                    "'account' FROM generate_series(1, 50001) g",
            )
        }
        c.client
            .get(path, *june, c.only)
            .expectError(422, "AUD_EXPORT_TOO_LARGE")
            .andExpect(jsonPath("$.params.max").value(50000))
        // Nothing left the system, so nothing is logged.
        assertTrue(auditEvents(c.tenant, "audit.export").isEmpty())
    }

    @Test
    fun `TC-AUD-003-06 bad parameters`() {
        val c = Company()
        for ((query, param) in listOf(
            arrayOf("dateTo" to "2026-06-30") to "dateFrom",
            arrayOf("dateFrom" to "2026-06-01") to "dateTo",
            arrayOf("dateFrom" to "2026-01-01", "dateTo" to "2027-01-02") to "dateTo",
            arrayOf(*june, "cursor" to "x") to "cursor",
            arrayOf(*june, "size" to "10") to "size",
            arrayOf(*june, "severity" to "ALERTA") to "severity",
        )) {
            c.client
                .get(path, *query)
                .expectError(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value(param))
        }
        c.client.get(path, *june, "sort" to "action").expectError(400, "SORT_FIELD_INVALID")
        assertTrue(auditEvents(c.tenant, "audit.export").isEmpty())
    }

    @Test
    fun `TC-AUD-003-07 no permission`() {
        val tenant = TestTenants.create()
        signedIn(tenant, "audit.read")
            .get(path, *june)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("audit.export"))
    }
}
