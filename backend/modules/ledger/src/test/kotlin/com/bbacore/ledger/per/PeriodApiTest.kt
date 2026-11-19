package com.bbacore.ledger.per

import com.bbacore.ledger.LedgerApiTest
import com.bbacore.ledger.LedgerFixtures
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-PER-001..004. */
class PeriodApiTest : LedgerApiTest() {
    private val read = "period.read"
    private val open = "period.open"
    private val close = "period.close"
    private val reopen = "period.reopen"

    private fun rows(tenant: UUID) =
        TestTenants.query(tenant, "SELECT year, month, status, version, closed_by FROM accounting_period ORDER BY year, month")

    // ---- UC-PER-001 ----------------------------------------------------------------------------------------------

    @Test
    fun `TC-PER-001-02 body and order`() {
        val tenant = TestTenants.create()
        LedgerFixtures.openYear(tenant, 2026)

        signedIn(tenant, read)
            .get("/api/v1/periods", "year" to "2026")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items.length()").value(12))
            .andExpect(jsonPath("$.items[0].month").value(1))
            .andExpect(jsonPath("$.items[11].month").value(12))
            .andExpect(jsonPath("$.items[1].startsOn").value("2026-02-01"))
            .andExpect(jsonPath("$.items[1].endsOn").value("2026-02-28"))
            .andExpect(jsonPath("$.items[0].status").value("OPEN"))
            .andExpect(jsonPath("$.page.hasNext").value(false))
    }

    @Test
    fun `TC-PER-001-03 year not opened`() {
        signedIn(TestTenants.create(), read)
            .get("/api/v1/periods", "year" to "2030")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items.length()").value(0))
            .andExpect(jsonPath("$.page.hasNext").value(false))
    }

    @Test
    fun `TC-PER-001-04 default year is the one of Guatemala`() {
        val tenant = TestTenants.create()
        LedgerFixtures.openYear(tenant, 2026)
        LedgerFixtures.openYear(tenant, 2027)

        // 2026-12-31 23:00 in Guatemala is 2027-01-01 05:00 UTC: still 2026 in the books.
        clock.setTo(Instant.parse("2027-01-01T05:00:00Z"))
        signedIn(tenant, read).get("/api/v1/periods").andExpect(jsonPath("$.items[0].year").value(2026))
        // One minute after local midnight it is 2027.
        clock.setTo(Instant.parse("2027-01-01T06:01:00Z"))
        signedIn(tenant, read).get("/api/v1/periods").andExpect(jsonPath("$.items[0].year").value(2027))
    }

    @Test
    fun `TC-PER-001-05 invalid parameters`() {
        val client = signedIn(TestTenants.create(), read)

        client
            .get(
                "/api/v1/periods",
                "year" to "abc",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("year"))
        client
            .get(
                "/api/v1/periods",
                "sort" to "month",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("sort"))
        client
            .get(
                "/api/v1/periods",
                "size" to "5",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("size"))
    }

    @Test
    fun `TC-PER-001-06 no permission`() {
        signedIn(TestTenants.create(), open)
            .get("/api/v1/periods")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(read))
    }

    @Test
    fun `TC-PER-001-07 tenant isolation`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        val idsOfA = LedgerFixtures.openYear(a, 2026).values.map { it.toString() }
        LedgerFixtures.openYear(b, 2026)

        val body = signedIn(b, read).get("/api/v1/periods", "year" to "2026").andExpect(jsonPath("$.items.length()").value(12)).body()

        idsOfA.forEach { assertTrue(!body.contains(it)) }
    }

    // ---- UC-PER-002 ----------------------------------------------------------------------------------------------

    private fun openYear(
        client: com.bbacore.testsupport.TestClient,
        body: String,
        headers: Map<String, String> = key(),
    ) = client.post("/api/v1/fiscal-years", body, headers)

    @Test
    fun `TC-PER-002-02 twelve open periods, TC-PER-002-03 audit event`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, open)
        val caller: String = client.get("/api/v1/me").read("$.user.id")

        openYear(client, """{"year":2026}""")
            .andExpect(status().isCreated)
            .andExpect(header().string("Location", "/api/v1/periods?year=2026"))
            .andExpect(jsonPath("$.items.length()").value(12))
            .andExpect(jsonPath("$.items[0].month").value(1))
            .andExpect(jsonPath("$.items[11].month").value(12))
            .andExpect(jsonPath("$.items[5].status").value("OPEN"))
            .andExpect(jsonPath("$.items[5].version").value(1))

        assertEquals(12, rows(tenant).size)
        val events = auditEvents(tenant, "fiscal_year.open")
        assertEquals(1, events.size)
        assertEquals(UUID.fromString(caller), events.single().actorId)
        assertTrue(events.single().after!!.contains("2026"))
    }

    @Test
    fun `TC-PER-002-04 year already open`() {
        val tenant = TestTenants.create()
        LedgerFixtures.openYear(tenant, 2026)

        openYear(signedIn(tenant, open), """{"year":2026}""")
            .expectError(409, "PER_YEAR_EXISTS")
            .andExpect(jsonPath("$.params.year").value(2026))

        assertEquals(12, rows(tenant).size)
    }

    @Test
    fun `TC-PER-002-05 two requests at once`() {
        val tenant = TestTenants.create()
        val person =
            com.bbacore.testsupport.TestUsers
                .createUser(tenant, open)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val statuses =
            try {
                val results =
                    (1..2).map {
                        val client = client().also { c -> c.signIn(person.email) }
                        pool.submit<Int> {
                            start.await()
                            openYear(client, """{"year":2026}""").andReturn().response.status
                        }
                    }
                start.countDown()
                results.map { it.get(30, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }

        assertEquals(listOf(201, 409), statuses.sorted())
        assertEquals(12, rows(tenant).size)
    }

    @Test
    fun `TC-PER-002-06 year out of range`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, open)
        clock.setTo(Instant.parse("2026-11-17T12:00:00Z"))

        listOf(1999, 2028).forEach { year ->
            openYear(client, """{"year":$year}""")
                .expectError(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("year"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"))
                .andExpect(jsonPath("$.fieldErrors[0].params.min").value(2000))
                .andExpect(jsonPath("$.fieldErrors[0].params.max").value(2027))
        }
        assertEquals(0, rows(tenant).size)
    }

    @Test
    fun `TC-PER-002-07 invalid body`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, open)

        mapOf(
            "{}" to "REQUIRED",
            """{"year":"2026"}""" to "INVALID_FORMAT",
            """{"year":2026.5}""" to "INVALID_FORMAT",
            """{"year":2026,"extra":1}""" to "UNKNOWN_FIELD",
        ).forEach { (body, code) ->
            openYear(client, body).expectError(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].code").value(code))
        }
        assertEquals(0, rows(tenant).size)
    }

    @Test
    fun `TC-PER-002-08 replayed key, TC-PER-002-09 missing or reused key`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, open)
        val headers = key()

        val first = openYear(client, """{"year":2026}""", headers).andExpect(status().isCreated).body()
        val again = openYear(client, """{"year":2026}""", headers).andExpect(status().isCreated).body()
        assertEquals(first, again)
        assertEquals(12, rows(tenant).size)
        assertEquals(1, auditEvents(tenant, "fiscal_year.open").size)

        openYear(client, """{"year":2025}""", headers).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        openYear(client, """{"year":2025}""", emptyMap()).expectError(400, "VALIDATION_FAILED")
        assertEquals(12, rows(tenant).size)
    }

    @Test
    fun `TC-PER-002-10 no permission, TC-PER-002-11 missing XSRF header`() {
        val tenant = TestTenants.create()

        openYear(signedIn(tenant, read), """{"year":2026}""")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(open))
        val noXsrf = signedIn(tenant, open).also { it.sendXsrfHeader = false }
        openYear(noXsrf, """{"year":2026}""").expectError(403, "CSRF_TOKEN_INVALID")
        assertEquals(0, rows(tenant).size)
    }

    @Test
    fun `TC-PER-002-12 tenant isolation`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        LedgerFixtures.openYear(a, 2026)

        openYear(signedIn(b, open), """{"year":2026}""").andExpect(status().isCreated)

        assertEquals(12, rows(a).size)
        assertEquals(12, rows(b).size)
    }

    // ---- UC-PER-003 ----------------------------------------------------------------------------------------------

    private fun periodsOf(tenant: UUID) = LedgerFixtures.openYear(tenant, 2026)

    private fun act(
        client: com.bbacore.testsupport.TestClient,
        id: Any,
        action: String,
        ifMatch: String? = null,
        body: String? = null,
    ) = client.post("/api/v1/periods/$id/$action", body, ifMatch?.let { mapOf("If-Match" to it) } ?: emptyMap())

    @Test
    fun `TC-PER-003-02 close, TC-PER-003-03 audit event`() {
        val tenant = TestTenants.create()
        val march = periodsOf(tenant).getValue(3)
        val client = signedIn(tenant, close)
        val caller: String = client.get("/api/v1/me").read("$.user.id")

        act(client, march, "close", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.status").value("CLOSED"))
            .andExpect(jsonPath("$.closedBy").value(caller))
            .andExpect(jsonPath("$.closedAt").isNotEmpty)

        val events = auditEvents(tenant, "period.close")
        assertEquals(1, events.size)
        assertEquals(march, events.single().entityId)
        assertEquals("CRITICAL", events.single().severity)
        assertTrue(!events.single().after!!.contains("severity"))
    }

    @Test
    fun `TC-PER-003-04 already closed, TC-PER-003-05 stale version, TC-PER-003-06 missing If-Match`() {
        val tenant = TestTenants.create()
        val march = periodsOf(tenant).getValue(3)
        val client = signedIn(tenant, close)
        act(client, march, "close", "\"1\"").andExpect(status().isOk)

        act(client, march, "close", "\"2\"").expectError(409, "PER_ALREADY_CLOSED")
        act(client, march, "close", "\"1\"").expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(2))
        act(client, march, "close").expectError(428, "VERSION_REQUIRED")
        assertEquals(1, auditEvents(tenant, "period.close").size)
        assertEquals(2L, rows(tenant).first { it["month"] == 3 }["version"])
    }

    @Test
    fun `TC-PER-003-09 unknown id, TC-PER-003-10 no permission, TC-PER-003-11 missing XSRF, TC-PER-003-12 tenant isolation`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        val marchOfA = periodsOf(a).getValue(3)
        val client = signedIn(b, close)

        val unknown = act(client, UUID.randomUUID(), "close", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND").body()
        assertEquals(
            unknown.replace(Regex("\"traceId\":\"[^\"]*\""), ""),
            act(client, "abc", "close", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND").body().replace(Regex("\"traceId\":\"[^\"]*\""), ""),
        )
        act(client, marchOfA, "close", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        act(
            signedIn(a, read),
            marchOfA,
            "close",
            "\"1\"",
        ).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value(close))
        act(signedIn(a, close).also { it.sendXsrfHeader = false }, marchOfA, "close", "\"1\"").expectError(403, "CSRF_TOKEN_INVALID")
        assertEquals("OPEN", rows(a).first { it["month"] == 3 }["status"])
    }

    // ---- UC-PER-004 ----------------------------------------------------------------------------------------------

    @Test
    fun `TC-PER-004-02 reopen, TC-PER-004-03 audit event with the motive`() {
        val tenant = TestTenants.create()
        val march = periodsOf(tenant).getValue(3)
        LedgerFixtures.closePeriod(tenant, march)
        val client = signedIn(tenant, reopen)
        val caller: String = client.get("/api/v1/me").read("$.user.id")

        act(client, march, "reopen", "\"2\"", """{"motive":"  Ajuste autorizado  "}""")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"3\""))
            .andExpect(jsonPath("$.status").value("OPEN"))
            .andExpect(jsonPath("$.closedAt").value(null as Any?))
            .andExpect(jsonPath("$.closedBy").value(null as Any?))

        val event = auditEvents(tenant, "period.reopen").single()
        assertEquals(UUID.fromString(caller), event.actorId)
        assertTrue(event.after!!.contains("Ajuste autorizado"))
        assertEquals("CRITICAL", event.severity)
    }

    @Test
    fun `TC-PER-004-05 motive required`() {
        val tenant = TestTenants.create()
        val march = periodsOf(tenant).getValue(3)
        LedgerFixtures.closePeriod(tenant, march)
        val client = signedIn(tenant, reopen)

        mapOf(
            "{}" to "REQUIRED",
            """{"motive":null}""" to "REQUIRED",
            """{"motive":"   "}""" to "REQUIRED",
            """{"motive":"${"x".repeat(501)}"}""" to "TOO_LONG",
            """{"motive":"ok","extra":1}""" to "UNKNOWN_FIELD",
        ).forEach { (body, code) ->
            act(
                client,
                march,
                "reopen",
                "\"2\"",
                body,
            ).expectError(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].code").value(code))
        }
        assertEquals("CLOSED", rows(tenant).first { it["month"] == 3 }["status"])
        assertEquals(0, auditEvents(tenant, "period.reopen").size)
    }

    // Also TC-PER-004-07 (stale version), TC-PER-004-08 (missing If-Match), TC-PER-004-10 (no permission) and
    // TC-PER-004-12 (tenant isolation).
    @Test
    fun `TC-PER-004-06 already open`() {
        val a = TestTenants.create()
        val march = periodsOf(a).getValue(3)
        val client = signedIn(a, reopen)
        val motive = """{"motive":"x"}"""

        act(client, march, "reopen", "\"1\"", motive).expectError(409, "PER_ALREADY_OPEN")
        LedgerFixtures.closePeriod(a, march)
        act(client, march, "reopen", "\"1\"", motive).expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(2))
        act(client, march, "reopen", null, motive).expectError(428, "VERSION_REQUIRED")
        act(
            signedIn(a, close),
            march,
            "reopen",
            "\"2\"",
            motive,
        ).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value(reopen))
        act(signedIn(TestTenants.create(), reopen), march, "reopen", "\"2\"", motive).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals("CLOSED", rows(a).first { it["month"] == 3 }["status"])
    }

    @Test
    fun `TC-PER-004-09 unknown id and TC-PER-004-11 missing XSRF header`() {
        val tenant = TestTenants.create()
        val march = periodsOf(tenant).getValue(3)
        LedgerFixtures.closePeriod(tenant, march)
        val client = signedIn(tenant, reopen)
        val motive = """{"motive":"x"}"""

        val unknown = act(client, UUID.randomUUID(), "reopen", "\"1\"", motive).expectError(404, "RESOURCE_NOT_FOUND").body()
        val trace = Regex("\"traceId\":\"[^\"]*\"")
        assertEquals(
            unknown.replace(trace, ""),
            act(client, "abc", "reopen", "\"1\"", motive).expectError(404, "RESOURCE_NOT_FOUND").body().replace(trace, ""),
        )
        act(
            signedIn(tenant, reopen).also { it.sendXsrfHeader = false },
            march,
            "reopen",
            "\"2\"",
            motive,
        ).expectError(403, "CSRF_TOKEN_INVALID")
        assertEquals("CLOSED", rows(tenant).first { it["month"] == 3 }["status"])
    }
}
