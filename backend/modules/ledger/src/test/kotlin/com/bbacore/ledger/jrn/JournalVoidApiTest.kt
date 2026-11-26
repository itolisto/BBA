package com.bbacore.ledger.jrn

import com.bbacore.ledger.LedgerFixtures
import com.bbacore.testsupport.TestClient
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

/** UC-JRN-004: Void a journal entry. */
class JournalVoidApiTest : JournalApiTest() {
    private fun World.reversalOf(id: UUID) =
        rows("SELECT id FROM journal_entry WHERE reversal_of = ?", id).singleOrNull()?.get("id") as UUID?

    @Test
    fun `TC-JRN-004-02 void, TC-JRN-004-03 the reversal, TC-JRN-004-04 the pair nets to zero, TC-JRN-004-05 audit events`() {
        val w = World()
        val id = w.posted(total = 12500)
        val caller: String = w.voider.get("/api/v1/me").read("$.user.id")

        w
            .void(id)
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.status").value("VOIDED"))
            .andExpect(jsonPath("$.voidReason").value("Cuenta equivocada"))
            .andExpect(jsonPath("$.reversedBy").isNotEmpty)

        val reversal = checkNotNull(w.reversalOf(id))
        w.client
            .get("/api/v1/journal-entries/$reversal")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.type").value("AJ"))
            .andExpect(jsonPath("$.origin").value("REVERSAL"))
            .andExpect(jsonPath("$.number").value("AJ-2026-000001"))
            .andExpect(jsonPath("$.reversalOf").value(id.toString()))
            .andExpect(jsonPath("$.reference").value("DI-2026-000001"))
            .andExpect(jsonPath("$.concept").value(null as Any?))
            .andExpect(jsonPath("$.date").value("2026-03-10"))
            .andExpect(jsonPath("$.lines[0].account.code").value("211010101"))
            .andExpect(jsonPath("$.lines[0].debit").value(0))
            .andExpect(jsonPath("$.lines[0].credit").value(12500))
            .andExpect(jsonPath("$.lines[1].debit").value(12500))
        val net = w.rows("SELECT account_id, sum(debit) - sum(credit) AS net FROM journal_entry_line GROUP BY account_id")
        assertTrue(net.all { (it["net"] as Number).toLong() == 0L })
        val voided = auditEvents(w.tenant, "journal_entry.void").single()
        assertEquals(id, voided.entityId)
        assertTrue(voided.after!!.contains("Cuenta equivocada") && voided.after!!.contains("AJ-2026-000001"))
        assertEquals(UUID.fromString(caller), voided.actorId)
        assertEquals(reversal, auditEvents(w.tenant, "journal_entry.post").first { it.entityId == reversal }.entityId)
    }

    @Test
    fun `TC-JRN-004-06 a closed period refuses and takes no number, TC-JRN-004-07 reopen then void`() {
        val w = World()
        val id = w.posted()
        LedgerFixtures.closePeriod(w.tenant, w.periods.getValue(3))

        w.void(id).expectError(409, "JRN_PERIOD_CLOSED").andExpect(jsonPath("$.params.month").value(3))
        assertEquals(listOf("POSTED"), w.entries().map { it["status"] })
        assertEquals(1, w.counters().size, "only the DI counter exists")

        val reopener = w.other("period.reopen")
        reopener
            .post(
                "/api/v1/periods/${w.periods.getValue(3)}/reopen",
                """{"motive":"Ajuste"}""",
                mapOf("If-Match" to "\"2\""),
            ).andExpect(status().isOk)
        w.void(id).andExpect(status().isOk)
        assertEquals("2026-03-10", w.rows("SELECT entry_date::text AS d FROM journal_entry WHERE reversal_of = ?", id).single()["d"])
    }

    @Test
    fun `TC-JRN-004-08 already voided, TC-JRN-004-10 a reversal cannot be voided`() {
        val w = World()
        val id = w.posted()
        w.void(id).andExpect(status().isOk)
        val reversal = checkNotNull(w.reversalOf(id))

        w.void(id, "\"2\"").expectError(409, "JRN_ENTRY_NOT_POSTED")
        w.void(reversal, "\"1\"").expectError(422, "JRN_ENTRY_IS_REVERSAL")
        assertEquals(2, w.entries().size)
    }

    @Test
    fun `TC-JRN-004-09 two voids at the same moment`() {
        val w = World()
        val id = w.posted()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val statuses =
            try {
                val results =
                    (1..2).map {
                        val browser = client().also { c -> c.signIn(w.voidPerson.email) }
                        pool.submit<Int> {
                            start.await()
                            w
                                .void(id, client = browser)
                                .andReturn()
                                .response.status
                        }
                    }
                start.countDown()
                results.map { it.get(30, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }

        assertEquals(1, statuses.count { it == 200 }, statuses.toString())
        assertTrue(statuses.all { it == 200 || it == 409 || it == 412 }, statuses.toString())
        assertEquals(1, w.rows("SELECT 1 FROM journal_entry WHERE reversal_of = ?", id).size)
    }

    @Test
    fun `TC-JRN-004-11 reason required`() {
        val w = World()
        val id = w.posted()

        mapOf(
            "{}" to "REQUIRED",
            """{"reason":null}""" to "REQUIRED",
            """{"reason":"   "}""" to "REQUIRED",
            """{"reason":"${"x".repeat(501)}"}""" to "TOO_LONG",
            """{"reason":"ok","extra":1}""" to "UNKNOWN_FIELD",
        ).forEach { (body, code) ->
            w.void(id, body = body).expectError(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].code").value(code))
        }
        assertEquals(listOf("POSTED"), w.entries().map { it["status"] })
    }

    @Test
    fun `TC-JRN-004-12 stale version, TC-JRN-004-13 missing If-Match`() {
        val w = World()
        val id = w.posted()

        w.void(id, "\"5\"").expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(1))
        w.void(id, null).expectError(428, "VERSION_REQUIRED")
        assertEquals(listOf("POSTED"), w.entries().map { it["status"] })
    }

    @Test
    fun `TC-JRN-004-15 unknown id, TC-JRN-004-16 no permission, TC-JRN-004-17 missing XSRF, TC-JRN-004-18 tenant isolation`() {
        val a = World()
        val b = World()
        val id = a.posted()

        val unknown = a.void(UUID.randomUUID()).expectError(404, "RESOURCE_NOT_FOUND").body()
        val trace = Regex("\"traceId\":\"[^\"]*\"")
        assertEquals(
            unknown.replace(trace, ""),
            a
                .void("abc")
                .expectError(404, "RESOURCE_NOT_FOUND")
                .body()
                .replace(trace, ""),
        )
        a
            .void(
                id,
                client = a.other("journal.post"),
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("journal.void"))
        a.void(id, client = a.other("journal.void").also { it.sendXsrfHeader = false }).expectError(403, "CSRF_TOKEN_INVALID")
        b.void(id).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(listOf("POSTED"), a.entries().map { it["status"] })
    }

    // ---- the period lock: a close and a posting or a void at the same moment ------------------------------------

    private fun close(
        client: TestClient,
        period: UUID,
        version: String = "\"1\"",
    ) = client.post("/api/v1/periods/$period/close", null, mapOf("If-Match" to version))

    @Test
    fun `TC-PER-003-07 a close waits for a posting in flight`() {
        val w = World()
        val march = w.periods.getValue(3)
        val closer = w.other("period.close")
        val pool = Executors.newSingleThreadExecutor()
        com.bbacore.testsupport.PostgresTestContainer
            .ownerConnection()
            .use { holding ->
                holding.autoCommit = false
                holding.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                    it.setString(1, w.tenant.toString())
                    it.execute()
                }
                // What a posting in flight holds: the period, shared.
                holding.createStatement().executeQuery("SELECT 1 FROM accounting_period WHERE id = '$march' FOR SHARE").close()
                try {
                    val closing = pool.submit<String> { close(closer, march).andExpect(status().isOk).body() }
                    Thread.sleep(HOLD_MILLIS)
                    assertTrue(!closing.isDone, "the close is waiting for the posting")
                    val released = clock.instant() // the application's clock, which these tests have set to a fixed day
                    holding.commit()
                    // The close stamps its time after the lock: no posting can have committed after `closedAt`.
                    val closedAt =
                        Instant.parse(
                            com.jayway.jsonpath.JsonPath
                                .read<String>(closing.get(30, TimeUnit.SECONDS), "$.closedAt"),
                        )
                    assertTrue(
                        !closedAt.isBefore(released.minusMillis(CLOCK_SLACK_MILLIS)),
                        "closedAt $closedAt is before the release $released",
                    )
                } finally {
                    pool.shutdownNow()
                }
            }

        w.post().expectError(409, "JRN_PERIOD_CLOSED")
    }

    @Test
    fun `TC-PER-003-08 a close and twenty postings at the same moment`() {
        val w = World()
        val march = w.periods.getValue(3)
        val closer = w.other("period.close")
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(TWENTY + 1)
        val closeStatus: Int
        val postings: List<Pair<Int, String>>
        try {
            val browsers = (1..TWENTY).map { client().also { c -> c.signIn(w.person.email) } }
            val closing =
                pool.submit<Int> {
                    start.await()
                    close(closer, march).andReturn().response.status
                }
            val posts =
                browsers.map { browser ->
                    pool.submit<Pair<Int, String>> {
                        start.await()
                        val answer = w.post(client = browser).andReturn().response
                        answer.status to answer.contentAsString
                    }
                }
            start.countDown()
            closeStatus = closing.get(60, TimeUnit.SECONDS)
            postings = posts.map { it.get(60, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }

        assertEquals(200, closeStatus)
        assertTrue(
            postings.all { (code, body) ->
                code == 201 || (code == 409 && body.contains("JRN_PERIOD_CLOSED"))
            },
            postings.map { it.first }.toString(),
        )
        val created = postings.count { it.first == 201 }
        // Every entry that got a number is in the books, and was there before the period closed.
        assertEquals(created, w.entries().size)
        assertEquals(
            0,
            w
                .rows("SELECT 1 FROM journal_entry e JOIN accounting_period p ON p.id = e.period_id WHERE e.created_at > p.closed_at")
                .size,
        )
        assertEquals("CLOSED", w.rows("SELECT status FROM accounting_period WHERE id = ?", march).single()["status"])
    }

    @Test
    fun `TC-JRN-004-14 a void and a close at the same moment`() {
        val w = World()
        val id = w.posted()
        val march = w.periods.getValue(3)
        val closer = w.other("period.close")
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val statuses =
            try {
                val closing =
                    pool.submit<Int> {
                        start.await()
                        close(closer, march).andReturn().response.status
                    }
                val voiding =
                    pool.submit<Int> {
                        start.await()
                        w
                            .void(id)
                            .andReturn()
                            .response.status
                    }
                start.countDown()
                closing.get(60, TimeUnit.SECONDS) to voiding.get(60, TimeUnit.SECONDS)
            } finally {
                pool.shutdownNow()
            }

        assertEquals(200, statuses.first)
        assertTrue(statuses.second == 200 || statuses.second == 409, statuses.toString())
        val reversals =
            w.rows(
                "SELECT e.created_at, p.closed_at FROM journal_entry e JOIN accounting_period p ON p.id = e.period_id WHERE e.origin = 'REVERSAL'",
            )
        assertEquals(if (statuses.second == 200) 1 else 0, reversals.size)
        assertTrue(TestTenants.query(w.tenant, "SELECT 1 FROM accounting_period WHERE status = 'CLOSED'").isNotEmpty())
        // Never a reversal in a period closed before it was posted.
        assertTrue(reversals.all { !(it["created_at"] as java.sql.Timestamp).after(it["closed_at"] as java.sql.Timestamp) })
    }

    // ---- BR-APR-007: whoever posted a manual entry cannot void it ---------------------------------------------------

    @Test
    fun `TC-JRN-004-23 whoever posted the entry cannot void it, another person can`() {
        val w = World("journal.post", "journal.read", "journal.void")
        val id = w.posted()

        w
            .void(id, client = w.client)
            .expectError(422, "JRN_VOID_BY_AUTHOR")
            .andExpect(jsonPath("$.params.document").value("JOURNAL_ENTRY"))
        assertEquals(listOf("POSTED" to 1L), w.entries().map { it["status"] to (it["version"] as Number).toLong() })
        assertTrue(w.rows("SELECT 1 FROM number_sequence WHERE type = 'AJ'").isEmpty(), "no AJ number taken")
        assertTrue(auditEvents(w.tenant, "journal_entry.void").isEmpty())

        w.void(id).andExpect(status().isOk).andExpect(jsonPath("$.status").value("VOIDED"))
    }

    @Test
    fun `TC-JRN-004-24 the database refuses the void of a manual entry by whoever posted it`() {
        val w = World()
        val id = w.posted()
        val entry = w.rows("SELECT number, created_by FROM journal_entry WHERE id = ?", id).single()
        val reversal = UUID.randomUUID()

        // A void as the application writes it, as the owner role: the AJ number, the mirrored reversal, then the original marked
        // VOIDED naming its voider in updated_by; rolled back, so the commit-time checks never run.
        fun void(voider: String) =
            TestTenants.ownerAttempt(
                w.tenant,
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('${w.tenant}', 'AJ', 2026, 1) " +
                    "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, reversal_of, created_at, created_by, updated_at, updated_by) " +
                    "SELECT '$reversal', tenant_id, 'AJ-2026-000001', 'AJ', 'REVERSAL', entry_date, period_id, 'POSTED', 'GTQ', " +
                    "total, line_count, number, id, now(), $voider, now(), $voider FROM journal_entry WHERE id = '$id'",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, description, debit, credit) " +
                    "SELECT tenant_id, '$reversal', line_no, account_id, description, credit, debit FROM journal_entry_line " +
                    "WHERE entry_id = '$id'",
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', updated_at = now(), " +
                    "updated_by = $voider, version = version + 1 WHERE id = '$id'",
            )

        val refused = void("'${entry["created_by"]}'::uuid")
        assertTrue(refused?.contains("whoever posted a manual entry cannot void it (BR-APR-007)") == true, refused)
        assertEquals(null, void("gen_random_uuid()"), "another person's identical void passes the guard")
        assertEquals(listOf("POSTED"), w.entries().map { it["status"] })
    }

    private companion object {
        const val HOLD_MILLIS = 1000L
        const val CLOCK_SLACK_MILLIS = 50L
    }
}
