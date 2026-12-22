package com.bbacore.ledger.per

import com.bbacore.ledger.LedgerApiTest
import com.bbacore.ledger.LedgerFixtures
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-PER-004, UC-PER-005 and UC-PER-009 (slice 13a): a reopening requested by one holder of `period.reopen` and decided by another. */
class PeriodReopenApiTest : LedgerApiTest() {
    private val reopen = "period.reopen"
    private val read = "period.read"

    private inner class World {
        val tenant: UUID = TestTenants.create()
        val periods: Map<Int, UUID> = LedgerFixtures.openYear(tenant, 2026)
        val march: UUID get() = periods.getValue(3)
        val requesterPerson = TestUsers.createUser(tenant, reopen, read)
        val requester: TestClient = client().also { it.signIn(requesterPerson.email) }
        val approverPerson = TestUsers.createUser(tenant, reopen, read)
        val approver: TestClient = client().also { it.signIn(approverPerson.email) }

        val requesterId: String by lazy { requester.get("/api/v1/me").read("$.user.id") }
        val approverId: String by lazy { approver.get("/api/v1/me").read("$.user.id") }

        init {
            LedgerFixtures.closePeriod(tenant, march)
        }

        fun request(
            period: Any = march,
            body: String? = """{"reason":"Ajuste de octubre"}""",
            client: TestClient = requester,
            headers: Map<String, String> = key(),
        ) = client.post("/api/v1/periods/$period/reopen-requests", body, headers)

        fun requested(): String = request().andExpect(status().isCreated).read("$.id")

        fun decide(
            id: Any,
            action: String,
            version: String? = "\"1\"",
            body: String? = if (action == "reject") """{"reason":"Puede registrarse en el mes actual"}""" else null,
            client: TestClient = approver,
        ) = client.post("/api/v1/period-reopen-requests/$id/$action", body, version?.let { mapOf("If-Match" to it) } ?: emptyMap())

        fun period(month: Int = 3) =
            TestTenants
                .query(
                    tenant,
                    "SELECT status, version, closed_at, reopen_until, reopen_request_id FROM accounting_period WHERE year = 2026 AND month = ?",
                    month,
                ).single()

        fun requests() = TestTenants.query(tenant, "SELECT id, status, round_id FROM period_reopen_request ORDER BY created_at, id")

        fun rounds() = TestTenants.query(tenant, "SELECT status, step_count FROM approval_round WHERE subject_type = 'PERIOD_REOPEN'")
    }

    @BeforeEach
    fun guatemalaMorning() {
        // 08/12/2026 at 10:00 in Guatemala.
        clock.setTo(Instant.parse("2026-12-08T16:00:00Z"))
    }

    // ---- UC-PER-004 ------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PER-004-02 request, TC-PER-004-03 audit event with the reason`() {
        val w = World()

        val id: String =
            w
                .request(body = """{"reason":"  Ajuste de octubre  "}""")
                .andExpect(status().isCreated)
                .andExpect(header().string("Location", "/api/v1/periods?year=2026"))
                .andExpect(jsonPath("$.status").value("PENDIENTE"))
                .andExpect(jsonPath("$.reason").value("Ajuste de octubre"))
                .andExpect(jsonPath("$.year").value(2026))
                .andExpect(jsonPath("$.month").value(3))
                .andExpect(jsonPath("$.requestedBy").value(w.requesterId))
                .andExpect(jsonPath("$.version").value(1))
                .read("$.id")

        assertEquals("CLOSED", w.period()["status"])
        assertEquals(2L, w.period()["version"], "the period is unchanged")
        w.requester
            .get("/api/v1/periods", "year" to "2026")
            .andExpect(jsonPath("$.items[2].pendingReopen.id").value(id))
            .andExpect(jsonPath("$.items[2].pendingReopen.reason").value("Ajuste de octubre"))
            .andExpect(jsonPath("$.items[2].pendingReopen.version").value(1))
            .andExpect(jsonPath("$.items[2].pendingReopen.requester.id").value(w.requesterId))
            .andExpect(jsonPath("$.items[2].pendingReopen.requester.name").isNotEmpty)
        assertEquals(listOf("OPEN 1"), w.rounds().map { "${it["status"]} ${it["step_count"]}" })
        val event = auditEvents(w.tenant, "period.reopen_request").single()
        assertEquals(UUID.fromString(w.requesterId), event.actorId)
        assertEquals(w.march, event.entityId)
        assertTrue(event.after!!.contains("Ajuste de octubre") && event.after!!.contains(id))
        assertEquals("CRITICAL", event.severity)
    }

    @Test
    fun `TC-PER-004-05 reason required`() {
        val w = World()

        mapOf(
            "{}" to "REQUIRED",
            """{"reason":null}""" to "REQUIRED",
            """{"reason":"   "}""" to "REQUIRED",
            """{"reason":"${"x".repeat(501)}"}""" to "TOO_LONG",
            """{"reason":"ok","extra":1}""" to "UNKNOWN_FIELD",
        ).forEach { (body, code) ->
            w.request(body = body).expectError(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].code").value(code))
        }
        assertEquals(0, w.requests().size)
        assertEquals(0, auditEvents(w.tenant, "period.reopen_request").size)
    }

    @Test
    fun `TC-PER-004-06 not closed, TC-PER-004-07 one pending request`() {
        val w = World()
        w.request(period = w.periods.getValue(4)).expectError(409, "PER_ALREADY_OPEN")
        LedgerFixtures.setStatus(w.tenant, w.periods.getValue(12), "FUTURE")
        w.request(period = w.periods.getValue(12)).expectError(409, "PER_PERIOD_FUTURE")

        val first = w.requested()
        w.request().expectError(409, "PER_REOPEN_PENDING").andExpect(jsonPath("$.params.requestId").value(first))
        assertEquals(1, w.requests().size)
    }

    @Test
    fun `TC-PER-004-08 two requests at once`() {
        val w = World()
        val other = TestUsers.createUser(w.tenant, reopen)
        val clients = listOf(w.requester, client().also { it.signIn(other.email) })
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val statuses =
            try {
                val results =
                    clients.map { c ->
                        pool.submit<Int> {
                            start.await()
                            w
                                .request(client = c)
                                .andReturn()
                                .response.status
                        }
                    }
                start.countDown()
                results.map { it.get(30, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }

        assertEquals(listOf(201, 409), statuses.sorted())
        assertEquals(1, w.requests().size)
        assertEquals(1, w.rounds().size)
    }

    @Test
    fun `TC-PER-004-09 unknown id, TC-PER-004-10 no permission, TC-PER-004-11 XSRF key and replay, TC-PER-004-12 tenant isolation`() {
        val w = World()
        val trace = Regex("\"traceId\":\"[^\"]*\"")
        val unknown = w.request(period = UUID.randomUUID()).expectError(404, "RESOURCE_NOT_FOUND").body()
        assertEquals(
            unknown.replace(trace, ""),
            w
                .request(period = "abc")
                .expectError(404, "RESOURCE_NOT_FOUND")
                .body()
                .replace(trace, ""),
        )
        w
            .request(client = signedIn(w.tenant, "period.close"))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(reopen))
        w.request(client = signedIn(w.tenant, reopen).also { it.sendXsrfHeader = false }).expectError(403, "CSRF_TOKEN_INVALID")
        w.request(headers = emptyMap()).expectError(400, "VALIDATION_FAILED")
        w.request(client = signedIn(TestTenants.create(), reopen)).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(0, w.requests().size)

        val headers = key()
        val first = w.request(headers = headers).andExpect(status().isCreated).body()
        assertEquals(first, w.request(headers = headers).andExpect(status().isCreated).body())
        assertEquals(1, w.requests().size)
    }

    @Test
    fun `TC-PER-004-13 the database keeps the request`() {
        val w = World()
        val id = UUID.fromString(w.requested())
        val asApp = { sql: String -> appFailure(w.tenant, sql) }

        assertTrue(
            asApp(
                "INSERT INTO period_reopen_request (id, tenant_id, period_id, reason, requested_by, requested_at, round_id, " +
                    "period_version, created_by) SELECT gen_random_uuid(), tenant_id, period_id, 'Otra', requested_by, now(), round_id, " +
                    "period_version, requested_by FROM period_reopen_request WHERE id = '$id'",
            ).contains("period_reopen_request"),
            "a second pending request",
        )
        // A blank reason, past the guard (the triggers off, as a superuser, rolled back): the check holds on its own.
        val blank =
            PostgresTestContainer.superuserConnection(PostgresTestContainer.jdbcUrl).use { connection ->
                connection.autoCommit = false
                try {
                    connection.createStatement().use { st ->
                        st.execute("SET LOCAL session_replication_role = replica")
                        runCatching {
                            st.execute(
                                "INSERT INTO period_reopen_request (id, tenant_id, period_id, status, reason, requested_by, " +
                                    "requested_at, round_id, period_version, created_by) SELECT gen_random_uuid(), tenant_id, " +
                                    "period_id, 'PENDIENTE', '   ', requested_by, now(), gen_random_uuid(), period_version, " +
                                    "requested_by FROM period_reopen_request WHERE id = '$id'",
                            )
                        }.exceptionOrNull()?.message.orEmpty()
                    }
                } finally {
                    connection.rollback()
                }
            }
        assertTrue(blank.contains("period_reopen_request_reason_ck"), blank)
        assertTrue(
            asApp("UPDATE period_reopen_request SET reason = 'Otra', version = version + 1 WHERE id = '$id'").contains("permission denied"),
        )
        assertTrue(
            asApp(
                "INSERT INTO period_reopen_request (id, tenant_id, period_id, reason, requested_by, requested_at, round_id, " +
                    "period_version, created_by) SELECT gen_random_uuid(), r.tenant_id, p.id, 'Abierto', r.requested_by, now(), " +
                    "r.round_id, p.version, r.requested_by " +
                    "FROM period_reopen_request r JOIN accounting_period p ON p.tenant_id = r.tenant_id AND p.month = 4",
            ).contains("only a closed period"),
            "a request for an open period",
        )
    }

    // ---- UC-PER-005 ------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PER-005-02 approve, TC-PER-005-03 audit event`() {
        val w = World()
        val id = w.requested()

        w
            .decide(id, "approve")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.status").value("APROBADA"))
            .andExpect(jsonPath("$.decidedBy").value(w.approverId))
            .andExpect(jsonPath("$.reopenUntil").value("2026-12-15T06:00:00Z"))

        val period = w.period()
        assertEquals("OPEN", period["status"])
        assertEquals(null, period["closed_at"])
        assertEquals(UUID.fromString(id), period["reopen_request_id"])
        assertEquals(listOf("APPROVED 1"), w.rounds().map { "${it["status"]} ${it["step_count"]}" })
        w.requester
            .get("/api/v1/periods", "year" to "2026")
            .andExpect(jsonPath("$.items[2].status").value("OPEN"))
            .andExpect(jsonPath("$.items[2].reopenUntil").value("2026-12-15T06:00:00Z"))
            .andExpect(jsonPath("$.items[2].pendingReopen").value(null as Any?))
        val event = auditEvents(w.tenant, "period.reopen").single()
        assertEquals(UUID.fromString(w.approverId), event.actorId)
        assertTrue(event.after!!.contains("Ajuste de octubre") && event.after!!.contains(w.requesterId))
        assertTrue(event.after!!.contains("2026-12-15T06:00:00Z"))
        assertEquals("CRITICAL", event.severity)
    }

    @Test
    fun `TC-PER-005-05 the requester cannot approve`() {
        val w = World()
        val id = w.requested()

        w
            .decide(id, "approve", client = w.requester)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
            .andExpect(jsonPath("$.params.step").value("APPROVE"))
        assertEquals("PENDIENTE", w.requests().single()["status"])
        assertEquals("CLOSED", w.period()["status"])
    }

    @Test
    fun `TC-PER-005-06 not pending`() {
        val w = World()
        val id = w.requested()
        w.decide(id, "approve").andExpect(status().isOk)

        w
            .decide(id, "approve", version = "\"2\"")
            .expectError(409, "PER_REOPEN_NOT_PENDING")
            .andExpect(jsonPath("$.params.status").value("APROBADA"))
        assertEquals(1, auditEvents(w.tenant, "period.reopen").size)
    }

    @Test
    fun `TC-PER-005-07 stale version, missing If-Match`() {
        val w = World()
        val id = w.requested()

        w.decide(id, "approve", version = "\"0\"").expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(1))
        w.decide(id, "approve", version = null).expectError(428, "VERSION_REQUIRED")
        assertEquals("PENDIENTE", w.requests().single()["status"])
    }

    @Test
    fun `TC-PER-005-08 no permission, XSRF, unknown id, TC-PER-005-09 tenant isolation`() {
        val w = World()
        val id = w.requested()

        w
            .decide(id, "approve", client = signedIn(w.tenant, read))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(reopen))
        w
            .decide(
                id,
                "approve",
                client = signedIn(w.tenant, reopen).also { it.sendXsrfHeader = false },
            ).expectError(403, "CSRF_TOKEN_INVALID")
        w.decide(UUID.randomUUID(), "approve").expectError(404, "RESOURCE_NOT_FOUND")
        w.decide("abc", "approve").expectError(404, "RESOURCE_NOT_FOUND")
        w.decide(id, "approve", client = signedIn(TestTenants.create(), reopen)).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals("PENDIENTE", w.requests().single()["status"])
    }

    @Test
    fun `TC-PER-005-10 closed by hand before the limit`() {
        val w = World()
        w.decide(w.requested(), "approve").andExpect(status().isOk)
        val closer = signedIn(w.tenant, "period.close")

        closer
            .post("/api/v1/periods/${w.march}/close", null, mapOf("If-Match" to "\"3\""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.reopenUntil").value(null as Any?))
        assertEquals(null, w.period()["reopen_request_id"])
        // The approval answered the close before; it does not reopen the month again (accounting_period_guard).
        val reuse =
            appFailure(
                w.tenant,
                "UPDATE accounting_period p SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = p.version + 1, " +
                    "reopen_until = r.reopen_until, reopen_request_id = r.id FROM period_reopen_request r " +
                    "WHERE r.period_id = p.id AND p.id = '${w.march}'",
            )
        assertTrue(reuse.contains("approved request"), reuse)
    }

    @Test
    fun `TC-PER-005-11 the database keeps the reopening`() {
        val w = World()
        val id = w.requested()
        val asApp = { sql: String -> appFailure(w.tenant, sql) }

        assertTrue(
            asApp(
                "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 " +
                    "WHERE id = '${w.march}'",
            ).contains("approved request"),
            "open with no approved request",
        )
        assertTrue(
            asApp(
                "UPDATE period_reopen_request SET status = 'APROBADA', decided_by = gen_random_uuid(), decided_at = now(), " +
                    "reopen_until = now(), version = version + 1 WHERE id = '$id'",
            ).contains("its decision is its round"),
            "approved with its round still open",
        )
        assertTrue(
            asApp(
                "UPDATE period_reopen_request SET status = 'RECHAZADA', decided_by = requested_by, decided_at = now(), " +
                    "reject_reason = 'No', version = version + 1 WHERE id = '$id'",
            ).contains("its requester does not decide"),
            "decided by its requester",
        )
        assertEquals("CLOSED", w.period()["status"])
    }

    // ---- UC-PER-009 ------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PER-009-02 reject, TC-PER-009-03 audit event`() {
        val w = World()
        val id = w.requested()

        w
            .decide(id, "reject")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.status").value("RECHAZADA"))
            .andExpect(jsonPath("$.decidedBy").value(w.approverId))
            .andExpect(jsonPath("$.rejectReason").value("Puede registrarse en el mes actual"))
            .andExpect(jsonPath("$.reopenUntil").value(null as Any?))
        assertEquals("CLOSED", w.period()["status"])
        assertEquals(2L, w.period()["version"])
        assertEquals(listOf("REJECTED 1"), w.rounds().map { "${it["status"]} ${it["step_count"]}" })
        val event = auditEvents(w.tenant, "period.reopen_reject").single()
        assertEquals(UUID.fromString(w.approverId), event.actorId)
        assertTrue(event.after!!.contains("Puede registrarse en el mes actual"))
        assertEquals("WARNING", event.severity)
        assertEquals(0, auditEvents(w.tenant, "period.reopen").size)

        w.request().andExpect(status().isCreated)
        assertEquals(listOf("RECHAZADA", "PENDIENTE"), w.requests().map { it["status"] })
    }

    @Test
    fun `TC-PER-009-04 the requester cannot reject`() {
        val w = World()
        val id = w.requested()

        w
            .decide(id, "reject", client = w.requester)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
            .andExpect(jsonPath("$.params.step").value("REJECT"))
        assertEquals("PENDIENTE", w.requests().single()["status"])
    }

    @Test
    fun `TC-PER-009-05 not pending`() {
        val w = World()
        val id = w.requested()
        w.decide(id, "approve").andExpect(status().isOk)

        w
            .decide(id, "reject", version = "\"2\"")
            .expectError(409, "PER_REOPEN_NOT_PENDING")
            .andExpect(jsonPath("$.params.status").value("APROBADA"))
        assertEquals("OPEN", w.period()["status"])
    }

    @Test
    fun `TC-PER-009-06 no reason, stale version`() {
        val w = World()
        val id = w.requested()

        mapOf(
            "{}" to "REQUIRED",
            """{"reason":"   "}""" to "REQUIRED",
            """{"reason":"${"x".repeat(501)}"}""" to "TOO_LONG",
            """{"reason":"ok","extra":1}""" to "UNKNOWN_FIELD",
        ).forEach { (body, code) ->
            w
                .decide(
                    id,
                    "reject",
                    body = body,
                ).expectError(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors[0].code").value(code))
        }
        w.decide(id, "reject", version = "\"0\"").expectError(412, "VERSION_CONFLICT")
        assertEquals("PENDIENTE", w.requests().single()["status"])
    }

    @Test
    fun `TC-PER-009-07 no permission, XSRF, unknown id, tenant isolation`() {
        val w = World()
        val id = w.requested()

        w
            .decide(id, "reject", client = signedIn(w.tenant, read))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(reopen))
        w
            .decide(
                id,
                "reject",
                client = signedIn(w.tenant, reopen).also { it.sendXsrfHeader = false },
            ).expectError(403, "CSRF_TOKEN_INVALID")
        w.decide(UUID.randomUUID(), "reject").expectError(404, "RESOURCE_NOT_FOUND")
        w.decide(id, "reject", client = signedIn(TestTenants.create(), reopen)).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals("PENDIENTE", w.requests().single()["status"])
    }

    /** [sql] as the application role with [tenant] bound, rolled back: the message of its refusal, or "no failure". */
    private fun appFailure(
        tenant: UUID,
        sql: String,
    ): String =
        PostgresTestContainer.appConnection().use { connection ->
            connection.autoCommit = false
            try {
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use { statement ->
                    statement.setString(1, tenant.toString())
                    statement.execute()
                }
                runCatching { connection.createStatement().use { it.executeUpdate(sql) } }.exceptionOrNull()?.message ?: "no failure"
            } finally {
                connection.rollback()
            }
        }
}
