package com.bbacore.audit

import com.bbacore.audit.AuditFixture.Event
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** UC-AUD-001 and UC-AUD-002: reading the audit log. */
class AuditLogApiTest : AbstractApiTest() {
    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(andReturn().response.contentAsString, path)

    /** A company, an auditor signed in, and the auditor's user id. */
    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val auditorPerson = TestUsers.createPerson()
        val auditorId: UUID =
            TestUsers.addUser(
                auditorPerson,
                tenant,
                TestUsers.createProfile(tenant, "AUD_${UUID.randomUUID().toString().take(6).uppercase()}", "audit.read"),
                name = "Auditora",
            )
        val client: TestClient = client().also { it.signIn(auditorPerson.email).andExpect(status().isOk) }

        /** The events of the fixture only, leaving out the auditor's own sign-in. */
        fun ids(vararg query: Pair<String, String>): List<String> =
            client
                .get("/api/v1/audit-events", *query, "action" to "account.update")
                .andExpect(status().isOk)
                .read("$.items[*].id")
    }

    private val base: Instant = Instant.parse("2026-06-15T18:00:00Z")

    @Test
    fun `TC-AUD-001-02 default order and a tie`() {
        val c = Company()
        val user = TestUsers.addUser(TestUsers.createPerson(), c.tenant, name = "María Pérez")
        val older = Event(occurredAt = base.minusSeconds(60), actorId = user)
        val tieA = Event(occurredAt = base, actorId = user)
        val tieB = Event(occurredAt = base)
        AuditFixture.write(c.tenant, older, tieA, tieB)

        val answer = c.client.get("/api/v1/audit-events", "action" to "account.update").andExpect(status().isOk)

        val tie = listOf(tieA.id, tieB.id).map(UUID::toString).sortedDescending()
        assertEquals(tie + older.id.toString(), answer.read<List<String>>("$.items[*].id"))
        val names: List<String?> = answer.read("$.items[*].actor.name")
        assertEquals(setOf("María Pérez", null), names.toSet())
        answer.andExpect(jsonPath("$.items[?(@.id == '${tieB.id}')].actor.type").value("SYSTEM"))
    }

    @Test
    fun `TC-AUD-001-03 pages by cursor`() {
        val c = Company()
        val events = (1..120).map { Event(occurredAt = base.plusSeconds(it.toLong())) }
        AuditFixture.write(c.tenant, *events.toTypedArray())

        val seen = mutableListOf<String>()
        var cursor: String? = null
        val sizes = mutableListOf<Int>()
        do {
            val query = listOf("action" to "account.update", "size" to "50") + (cursor?.let { listOf("cursor" to it) } ?: emptyList())
            val page = c.client.get("/api/v1/audit-events", *query.toTypedArray()).andExpect(status().isOk)
            val ids: List<String> = page.read("$.items[*].id")
            sizes += ids.size
            seen += ids
            cursor = if (page.read<Boolean>("$.page.hasNext")) page.read<String>("$.page.nextCursor") else null
        } while (cursor != null)

        assertEquals(listOf(50, 50, 20), sizes)
        assertEquals(events.reversed().map { it.id.toString() }, seen)
        val first: String = c.client.get("/api/v1/audit-events", "action" to "account.update", "size" to "50").read("$.page.nextCursor")
        c.client
            .get(
                "/api/v1/audit-events",
                "action" to "auth.sign_in",
                "size" to "50",
                "cursor" to first,
            ).expectError(400, "CURSOR_INVALID")
    }

    @Test
    fun `TC-AUD-001-04 filters`() {
        val c = Company()
        val ana = TestUsers.addUser(TestUsers.createPerson(), c.tenant, name = "Ana")
        val luis = TestUsers.addUser(TestUsers.createPerson(), c.tenant, name = "Luis")
        val record = UUID.randomUUID()
        val gt = ZoneId.of("America/Guatemala")
        // 23:30 in Guatemala on 14 June is already 15 June in UTC.
        val lateOn14 =
            LocalDate
                .of(2026, 6, 14)
                .atTime(23, 30)
                .atZone(gt)
                .toInstant()
        val earlyOn15 =
            LocalDate
                .of(2026, 6, 15)
                .atTime(0, 30)
                .atZone(gt)
                .toInstant()
        val events =
            AuditFixture.write(
                c.tenant,
                Event(occurredAt = lateOn14, actorId = ana, severity = "INFO"),
                Event(occurredAt = earlyOn15, actorId = luis, severity = "WARNING", entityId = record),
                Event(occurredAt = earlyOn15.plusSeconds(60), actorId = ana, severity = "CRITICAL", entityId = record),
                Event(
                    occurredAt = earlyOn15.plusSeconds(120),
                    actorId = null,
                    severity = "INFO",
                    action = "period.close",
                    entityType = "accounting_period",
                ),
            )

        fun id(i: Int) = events[i].id.toString()

        assertEquals(listOf(id(2), id(1)), c.ids("severity" to "WARNING", "severity" to "CRITICAL"))
        assertEquals(listOf(id(2)), c.ids("severity" to "CRITICAL"))
        assertEquals(listOf(id(2), id(0)), c.ids("actorId" to ana.toString()))
        assertEquals(listOf(id(2), id(1)), c.ids("entityType" to "account", "entityId" to record.toString()))
        assertEquals(listOf(id(0)), c.ids("dateFrom" to "2026-06-14", "dateTo" to "2026-06-14"))
        assertEquals(listOf(id(1)), c.ids("dateFrom" to "2026-06-15", "actorId" to luis.toString(), "severity" to "WARNING"))
        val closing: List<String> = c.client.get("/api/v1/audit-events", "action" to "period.close").read("$.items[*].id")
        assertEquals(listOf(id(3)), closing)
    }

    @Test
    fun `TC-AUD-001-05 bad parameters`() {
        val c = Company()

        fun refused(
            vararg query: Pair<String, String>,
            code: String = "QUERY_PARAM_INVALID",
        ) = c.client.get("/api/v1/audit-events", *query).expectError(400, code)

        refused("severity" to "ALERTA").andExpect(jsonPath("$.params.param").value("severity"))
        refused("dateFrom" to "2026-06-15", "dateTo" to "2026-06-14").andExpect(jsonPath("$.params.param").value("dateTo"))
        refused("dateFrom" to "2025-01-01", "dateTo" to "2026-02-05")
        refused("entityId" to UUID.randomUUID().toString()).andExpect(jsonPath("$.params.param").value("entityId"))
        refused("sort" to "action", code = "SORT_FIELD_INVALID").andExpect(jsonPath("$.params.allowed[0]").value("occurredAt"))
        refused("size" to "500", code = "PAGE_SIZE_INVALID")
        refused("usuario" to "x").andExpect(jsonPath("$.params.param").value("usuario"))
        refused("action" to "period.close,period.reopen").andExpect(jsonPath("$.params.param").value("action"))
        refused(*(1..21).map { "action" to "accion.numero_$it" }.toTypedArray()).andExpect(jsonPath("$.params.param").value("action"))
    }

    @Test
    fun `TC-AUD-001-06 tenant isolation`() {
        val a = Company()
        val b = Company()
        val ofA = AuditFixture.write(a.tenant, Event(occurredAt = base))
        AuditFixture.write(b.tenant, Event(occurredAt = base.plusSeconds(5), actorId = b.auditorId))

        assertEquals(ofA.map { it.id.toString() }, a.ids())
        assertEquals(emptyList<String>(), a.ids("actorId" to b.auditorId.toString()))
    }

    @Test
    fun `TC-AUD-001-07 oldest first`() {
        val c = Company()
        val events = (1..5).map { Event(occurredAt = base.plusSeconds(it.toLong())) }
        AuditFixture.write(c.tenant, *events.toTypedArray())

        assertEquals(events.map { it.id.toString() }, c.ids("sort" to "occurredAt"))
        val page = c.client.get("/api/v1/audit-events", "action" to "account.update", "sort" to "occurredAt", "size" to "2")
        val cursor: String = page.read("$.page.nextCursor")
        val second: List<String> =
            c.client
                .get(
                    "/api/v1/audit-events",
                    "action" to "account.update",
                    "sort" to "occurredAt",
                    "size" to "2",
                    "cursor" to cursor,
                ).read("$.items[*].id")
        assertEquals(events.subList(2, 4).map { it.id.toString() }, second)
    }

    @Test
    fun `TC-AUD-001-08 no permission`() {
        val c = Company()
        val other = TestUsers.createUser(c.tenant, "account.read")
        client()
            .also { it.signIn(other.email).andExpect(status().isOk) }
            .get("/api/v1/audit-events")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("audit.read"))
    }

    @Test
    fun `TC-AUD-001-09 the summary holds only named keys`() {
        val c = Company()
        AuditFixture.write(
            c.tenant,
            Event(occurredAt = base, after = """{"code":"111010103","name":"Caja","budgetable":true,"lines":[1,2]}"""),
        )

        val summary: Map<String, Any?> = c.client.get("/api/v1/audit-events", "action" to "account.update").read("$.items[0].summary")
        assertEquals(mapOf("code" to "111010103", "name" to "Caja"), summary)
    }

    @Test
    fun `TC-AUD-002-02 read an event`() {
        val c = Company()
        val user = TestUsers.addUser(TestUsers.createPerson(), c.tenant, name = "María Pérez")
        val event =
            AuditFixture
                .write(
                    c.tenant,
                    Event(
                        occurredAt = base,
                        actorId = user,
                        action = "user.update",
                        entityType = "app_user",
                        before = """{"profileId":"a"}""",
                        after = """{"profileId":"b"}""",
                        ip = "203.0.113.7",
                        userAgent = "Mozilla/5.0",
                        traceId = "6a1f0c2b9e7d4f10",
                    ),
                ).single()

        c.client
            .get("/api/v1/audit-events/${event.id}")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.action").value("user.update"))
            .andExpect(jsonPath("$.severity").value("INFO"))
            .andExpect(jsonPath("$.actor.name").value("María Pérez"))
            .andExpect(jsonPath("$.before.profileId").value("a"))
            .andExpect(jsonPath("$.after.profileId").value("b"))
            .andExpect(jsonPath("$.ip").value("203.0.113.7"))
            .andExpect(jsonPath("$.userAgent").value("Mozilla/5.0"))
            .andExpect(jsonPath("$.traceId").value("6a1f0c2b9e7d4f10"))
            .andExpect(jsonPath("$.occurredAt").value("2026-06-15T18:00:00Z"))
    }

    @Test
    fun `TC-AUD-002-03 tenant isolation, no permission`() {
        val a = Company()
        val b = Company()
        val ofB = AuditFixture.write(b.tenant, Event(occurredAt = base)).single()

        val foreign =
            a.client
                .get("/api/v1/audit-events/${ofB.id}")
                .expectError(404, "RESOURCE_NOT_FOUND")
                .read<Map<String, Any?>>("$")
        val random =
            a.client
                .get(
                    "/api/v1/audit-events/${UUID.randomUUID()}",
                ).expectError(404, "RESOURCE_NOT_FOUND")
                .read<Map<String, Any?>>("$")
        assertEquals(foreign - "traceId", random - "traceId")
        val other = TestUsers.createUser(a.tenant, "account.read")
        client()
            .also {
                it
                    .signIn(
                        other.email,
                    ).andExpect(status().isOk)
            }.get("/api/v1/audit-events/${ofB.id}")
            .expectError(403, "AUTH_FORBIDDEN")
    }
}
