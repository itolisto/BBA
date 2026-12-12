package com.bbacore.ledger.per

import com.bbacore.ledger.LedgerApiTest
import com.bbacore.ledger.LedgerFixtures
import com.bbacore.ledger.api.CheckSeverity
import com.bbacore.ledger.api.CloseCheck
import com.bbacore.ledger.api.PeriodCloseChecks
import com.bbacore.ledger.api.PeriodRef
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.stereotype.Component
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * A check the tests set per period (the ledger's own tests have no upper module): a failing warning for the periods in [warnings],
 * and the calls it got, by period. Answers nothing for any other period, so it changes no other test.
 */
@Component
internal class TestPeriodChecks : PeriodCloseChecks {
    override fun checks(
        period: PeriodRef,
        lock: Boolean,
    ): List<CloseCheck> {
        calls.computeIfAbsent(period.id) { mutableListOf() }.add(Triple(period.year, period.month, lock))
        val count = warnings[period.id] ?: return emptyList()
        return listOf(CloseCheck("TST_WARNING", CheckSeverity.WARNING, count, "TEST", "period.read"))
    }

    companion object {
        val warnings = ConcurrentHashMap<UUID, Long>()
        val calls = ConcurrentHashMap<UUID, MutableList<Triple<Int, Int, Boolean>>>()
    }
}

/** UC-PER-006, and what slice 13a adds to UC-PER-001..003: the states, the checks and their summary. */
class PeriodChecksApiTest : LedgerApiTest() {
    private val read = "period.read"
    private val close = "period.close"

    private fun closeIt(
        tenant: UUID,
        id: UUID,
        version: Int,
        body: String? = null,
    ) = signedIn(tenant, close).post("/api/v1/periods/$id/close", body, mapOf("If-Match" to "\"$version\""))

    @Test
    fun `TC-PER-002-02 twelve FUTURE periods for the next year`() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
        val tenant = TestTenants.create()

        val items =
            signedIn(tenant, "period.open")
                .post("/api/v1/fiscal-years", """{"year":2027}""", key())
                .andExpect(status().isCreated)
                .read<List<Map<String, Any?>>>("$.items")
        assertEquals((1..12).toList(), items.map { it["month"] })
        assertEquals(List(12) { "FUTURE" }, items.map { it["status"] })
        assertEquals(List(12) { 1 }, items.map { it["version"] })
    }

    @Test
    fun `TC-PER-002-13 the current year opens up to the current month`() {
        clock.setTo(Instant.parse("2026-05-15T18:00:00Z"))
        val tenant = TestTenants.create()
        val client = signedIn(tenant, "period.open")

        val current =
            client
                .post(
                    "/api/v1/fiscal-years",
                    """{"year":2026}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<List<String>>("$.items[*].status")
        assertEquals(List(5) { "OPEN" } + List(7) { "FUTURE" }, current)
        val past =
            client
                .post(
                    "/api/v1/fiscal-years",
                    """{"year":2025}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<List<String>>("$.items[*].status")
        assertEquals(List(12) { "OPEN" }, past)
    }

    @Test
    fun `TC-PER-001-12 the states of 13a`() {
        val tenant = TestTenants.create()
        val periods = LedgerFixtures.openYear(tenant, 2026)
        LedgerFixtures.setStatus(tenant, periods.getValue(12), "FUTURE")
        LedgerFixtures.balanceCheckRun(tenant, differences = 1)
        LedgerFixtures.closePeriod(tenant, periods.getValue(3))
        LedgerFixtures.closePeriod(tenant, periods.getValue(4))
        val requester = signedIn(tenant, "period.reopen", read)
        val approver = signedIn(tenant, "period.reopen", read)
        val reopenPath = { month: Int -> "/api/v1/periods/${periods.getValue(month)}/reopen-requests" }
        val march =
            requester.post(reopenPath(3), """{"reason":"Ajuste"}""", key()).andExpect(status().isCreated).read<String>("$.id")
        val april = requester.post(reopenPath(4), """{"reason":"Otro"}""", key()).andExpect(status().isCreated).read<String>("$.id")
        approver
            .post("/api/v1/period-reopen-requests/$april/approve", null, mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)

        val items =
            signedIn(tenant, read)
                .get("/api/v1/periods", "year" to "2026")
                .andExpect(status().isOk)
                .read<List<Map<String, Any?>>>("$.items")

        assertEquals("FUTURE", items[11]["status"])
        assertEquals(null, items[11]["checks"])
        assertEquals(mapOf("blocking" to 1, "warnings" to 0), items[10]["checks"])
        @Suppress("UNCHECKED_CAST")
        val pending = items[2]["pendingReopen"] as Map<String, Any?>
        assertEquals(listOf(march, "Ajuste"), listOf(pending["id"], pending["reason"]))
        assertTrue(pending["requestedBy"] is String)
        assertEquals("OPEN", items[3]["status"])
        assertTrue(items[3]["reopenUntil"] is String)
        assertTrue(items.all { it["closedWithPending"] == false && it["forced"] == false })
        assertTrue(items.filterIndexed { i, _ -> i != 2 }.all { it["pendingReopen"] == null })
    }

    @Test
    fun `TC-PER-003-13 a blocking check refuses, TC-PER-006-03 the balance check's line`() {
        val tenant = TestTenants.create()
        val march = LedgerFixtures.openYear(tenant, 2026).getValue(3)
        LedgerFixtures.balanceCheckRun(tenant, differences = 0, ranAt = Instant.parse("2026-11-01T10:00:00Z"))
        LedgerFixtures.balanceCheckRun(tenant, differences = 2, ranAt = Instant.parse("2026-11-08T10:00:00Z"))

        closeIt(tenant, march, 1)
            .expectError(409, "PER_DOCUMENTS_PENDING")
            .andExpect(jsonPath("$.params.check").value("JRN_BALANCE_DIFFERENCES"))
            .andExpect(jsonPath("$.params.holder").value("BALANCE_CHECK"))
            .andExpect(jsonPath("$.params.count").value(2))
        val period = TestTenants.query(tenant, "SELECT status, version FROM accounting_period WHERE id = ?", march).single()
        assertEquals("OPEN", period["status"])
        assertEquals(1L, period["version"])
        assertEquals(0, auditEvents(tenant, "period.close").size)

        // `report.read` is reporting's code, not deployed in the ledger's tests: the count is null here (TC-PER-006-04), and shown
        // with it in reporting's TC-REP-006-07.
        signedIn(tenant, read)
            .get("/api/v1/periods/$march/checks")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[0].code").value("JRN_BALANCE_DIFFERENCES"))
            .andExpect(jsonPath("$.items[0].passed").value(false))

        // A failed run leaves the last completed one in force; a later run with none frees the close.
        TestTenants.asOwner(tenant) {
            it.createStatement().execute(
                "INSERT INTO balance_check_run (tenant_id, ran_at, status) VALUES ('$tenant', '2026-11-15T10:00:00Z', 'FAILED')",
            )
        }
        closeIt(tenant, march, 1).expectError(409, "PER_DOCUMENTS_PENDING")
        LedgerFixtures.balanceCheckRun(tenant, differences = 0, ranAt = Instant.parse("2026-11-16T10:00:00Z"))
        closeIt(tenant, march, 1).andExpect(status().isOk)
    }

    @Test
    fun `TC-PER-003-14 a warning needs confirmation, TC-PER-003-16 the checks run under the row's lock`() {
        val tenant = TestTenants.create()
        val march = LedgerFixtures.openYear(tenant, 2026).getValue(3)
        TestPeriodChecks.warnings[march] = 3

        closeIt(tenant, march, 1)
            .expectError(409, "PER_CLOSE_WARNINGS")
            .andExpect(jsonPath("$.params.check").value("TST_WARNING"))
            .andExpect(jsonPath("$.params.count").value(3))
            .andExpect(jsonPath("$.params.warnings").value(1))
        TestPeriodChecks.calls.remove(march)
        closeIt(tenant, march, 1, """{"confirmWarnings":true}""").andExpect(status().isOk).andExpect(jsonPath("$.status").value("CLOSED"))

        assertEquals(listOf(Triple(2026, 3, true)), TestPeriodChecks.calls[march], "asked once, with lock = true, for March 2026")
        assertTrue(auditEvents(tenant, "period.close").single().after!!.contains("TST_WARNING"))
        TestPeriodChecks.warnings.remove(march)
    }

    @Test
    fun `TC-PER-003-15 a future month and the body`() {
        val tenant = TestTenants.create()
        val periods = LedgerFixtures.openYear(tenant, 2026)
        LedgerFixtures.setStatus(tenant, periods.getValue(12), "FUTURE")

        closeIt(tenant, periods.getValue(12), 2).expectError(409, "PER_PERIOD_FUTURE")
        closeIt(tenant, periods.getValue(3), 1, """{"confirmWarnings":"yes"}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        closeIt(tenant, periods.getValue(3), 1, """{"x":1}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
    }

    @Test
    fun `TC-PER-006-02 every check answered, TC-PER-006-04 counts gated by the read code`() {
        val tenant = TestTenants.create()
        val march = LedgerFixtures.openYear(tenant, 2026).getValue(3)
        TestPeriodChecks.warnings[march] = 0

        val body =
            signedIn(tenant, read)
                .get("/api/v1/periods/$march/checks")
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.periodId").value(march.toString()))
                .andExpect(jsonPath("$.month").value(3))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.items.length()").value(3))
                .andReturn()
                .response.contentAsString
        val items = JsonPath.read<List<Map<String, Any?>>>(body, "$.items").associateBy { it["code"] as String }
        assertEquals(setOf("JRN_BALANCE_DIFFERENCES", "PER_YEAR_CLOSE_MISSING", "TST_WARNING"), items.keys)
        val balance = items.getValue("JRN_BALANCE_DIFFERENCES")
        assertEquals(
            listOf("BLOCKING", "BALANCE_CHECK", true, "report.read"),
            listOf("severity", "holder", "passed", "readCode").map {
                balance[it]
            },
        )
        // Slice 22 (BR-PER-012): the year's closing check answers on every month, and passes outside December.
        assertEquals(true, items.getValue("PER_YEAR_CLOSE_MISSING")["passed"])
        val warning = items.getValue("TST_WARNING")
        assertEquals(
            listOf("WARNING", true, 0),
            listOf("severity", "passed", "count").map {
                warning[it].let { v ->
                    if (v is Number) v.toInt() else v
                }
            },
        )

        // TC-PER-006-04: a user without the line's read code sees its state, not its count.
        LedgerFixtures.balanceCheckRun(tenant, differences = 4)
        val gated =
            signedIn(tenant, read)
                .get("/api/v1/periods/$march/checks")
                .andReturn()
                .response.contentAsString
        val balanceGated =
            JsonPath
                .read<List<Map<String, Any?>>>(gated, "$.items")
                .first { it["code"] == "JRN_BALANCE_DIFFERENCES" }
        assertEquals(false, balanceGated["passed"])
        assertEquals(null, balanceGated["count"])
        TestPeriodChecks.warnings.remove(march)
    }

    @Test
    fun `TC-PER-006-05 unknown id, parameters, no permission, TC-PER-006-06 tenant isolation`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        val marchOfA = LedgerFixtures.openYear(a, 2026).getValue(3)
        val marchOfB = LedgerFixtures.openYear(b, 2026).getValue(3)
        LedgerFixtures.balanceCheckRun(a, differences = 5)
        val client = signedIn(b, read)

        client.get("/api/v1/periods/${UUID.randomUUID()}/checks").expectError(404, "RESOURCE_NOT_FOUND")
        client
            .get("/api/v1/periods/$marchOfB/checks", "x" to "1")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("x"))
        signedIn(b, close).get("/api/v1/periods/$marchOfB/checks").expectError(403, "AUTH_FORBIDDEN")
        client.get("/api/v1/periods/$marchOfA/checks").expectError(404, "RESOURCE_NOT_FOUND")
        client.get("/api/v1/periods/$marchOfB/checks").andExpect(jsonPath("$.items[0].passed").value(true))
    }
}
