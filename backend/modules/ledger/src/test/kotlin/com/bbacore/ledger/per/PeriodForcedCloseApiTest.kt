package com.bbacore.ledger.per

import com.bbacore.auth.api.TenantDirectory
import com.bbacore.ledger.LedgerFixtures
import com.bbacore.ledger.jrn.JournalApiTest
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestMail
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.YearMonth
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

/**
 * UC-PER-003 A3 (BR-PER-007, slice 13b): the forced close of the nightly pass, run on the test's own company ([PeriodOpening.runFor]:
 * the schedule is off in tests, and a pass over every company would close the other tests' months); and UC-PER-003 A4 (BR-PER-010):
 * the warning emails. The months of 2026 are all open at the start (the fixture's year).
 */
class PeriodForcedCloseApiTest : JournalApiTest() {
    @Autowired private lateinit var opening: PeriodOpening

    @Autowired private lateinit var warnings: PeriodWarnings

    @Autowired private lateinit var dataSource: DataSource

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var opener: PeriodOpener

    @Autowired private lateinit var forcedClose: PeriodForcedClose

    private fun World.state(
        month: Int,
        year: Int = 2026,
    ) = rows(
        "SELECT status, forced, closed_with_pending, pending_snapshot::text AS snapshot, closed_by, reopen_until, version " +
            "FROM accounting_period WHERE year = ? AND month = ?",
        year,
        month,
    ).single()

    private fun World.statuses(year: Int = 2026) =
        rows("SELECT month, status FROM accounting_period WHERE year = ? ORDER BY month", year).associate {
            (it["month"] as Number).toInt() to it["status"]
        }

    /** 00:30 in Guatemala on [day]. */
    private fun nightOf(day: String) = clock.setTo(Instant.parse("${day}T06:30:00Z"))

    @Test
    fun `TC-PER-003-18 the months two back close by force, once`() {
        nightOf("2026-12-01")
        val w = World()

        val pass = opening.runFor(w.tenant)

        assertEquals((1..10).map { YearMonth.of(2026, it) }, pass.closed)
        assertEquals((1..10).associateWith { "CLOSED" } + mapOf(11 to "OPEN", 12 to "OPEN"), w.statuses())
        val october = w.state(10)
        assertEquals(true, october["forced"])
        assertEquals(false, october["closed_with_pending"])
        assertEquals("[]", october["snapshot"])
        assertNull(october["closed_by"])
        val events = auditEvents(w.tenant, "period.close")
        assertEquals(10, events.size)
        assertTrue(events.all { it.actorId == null && it.severity == "CRITICAL" && it.after!!.contains("TWO_BACK") }, events.toString())
        // A second pass, and the next night, find nothing.
        assertEquals(emptyList<YearMonth>(), opening.runFor(w.tenant).closed)
        nightOf("2026-12-02")
        assertEquals(emptyList<YearMonth>(), opening.runFor(w.tenant).closed)
        assertEquals(10, auditEvents(w.tenant, "period.close").size)
    }

    @Test
    fun `TC-PER-003-19 a failing check closes it with what was pending`() {
        nightOf("2026-12-01")
        val w = World()
        LedgerFixtures.balanceCheckRun(w.tenant, differences = 3)

        opening.runFor(w.tenant)

        val october = w.state(10)
        assertEquals(true, october["forced"])
        assertEquals(true, october["closed_with_pending"])
        val snapshot = october["snapshot"] as String
        assertTrue(
            snapshot.contains("\"code\": \"JRN_BALANCE_DIFFERENCES\"") &&
                snapshot.contains("\"count\": 3") &&
                snapshot.contains("\"readCode\": \"report.read\"") &&
                snapshot.contains("\"severity\": \"BLOCKING\""),
            snapshot,
        )
        assertTrue(auditEvents(w.tenant, "period.close").last().after!!.contains("JRN_BALANCE_DIFFERENCES"))
        // The list shows the marks (UC-PER-001).
        w
            .other("period.read")
            .get("/api/v1/periods", "year" to "2026")
            .andExpect(status().isOk)
            .andExpect(
                org.springframework.test.web.servlet.result.MockMvcResultMatchers
                    .jsonPath("$.items[9].closedWithPending")
                    .value(true),
            ).andExpect(
                org.springframework.test.web.servlet.result.MockMvcResultMatchers
                    .jsonPath("$.items[9].forced")
                    .value(true),
            )
    }

    @Test
    fun `TC-PER-003-20 a reopened month stays open until its limit, then closes by force`() {
        nightOf("2026-12-01")
        val w = World()
        opening.runFor(w.tenant)
        // March reopened on 08/12 at 10:00: open until the start of 15/12 in Guatemala (BR-PER-009).
        clock.setTo(Instant.parse("2026-12-08T16:00:00Z"))
        val requester = w.other("period.reopen", "period.read")
        val approver = w.other("period.reopen", "period.read")
        val request: String =
            requester
                .post("/api/v1/periods/${w.periods.getValue(3)}/reopen-requests", """{"reason":"Ajuste"}""", key())
                .andExpect(status().isCreated)
                .read("$.id")
        approver.post("/api/v1/period-reopen-requests/$request/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        assertEquals("OPEN", w.state(3)["status"])

        nightOf("2026-12-09")
        assertEquals(emptyList<YearMonth>(), opening.runFor(w.tenant).closed, "within its 7 days")
        clock.setTo(Instant.parse("2026-12-15T05:59:59Z"))
        assertEquals(emptyList<YearMonth>(), opening.runFor(w.tenant).closed, "a second before its limit")
        clock.setTo(Instant.parse("2026-12-15T06:00:00Z"))
        assertEquals(listOf(YearMonth.of(2026, 3)), opening.runFor(w.tenant).closed)
        val march = w.state(3)
        assertEquals(listOf("CLOSED", true, null), listOf(march["status"], march["forced"], march["reopen_until"]))
        assertTrue(auditEvents(w.tenant, "period.close").last().after!!.contains("REOPEN_EXPIRED"))
    }

    @Test
    fun `TC-PER-003-21 December stays open until its date of the next year`() {
        val w = World()
        LedgerFixtures.openYear(w.tenant, 2027)
        // 1 March 2027: January 2027 is two back and closes; December 2026 waits for 31 March (the default, a-60).
        nightOf("2027-03-01")
        val first = opening.runFor(w.tenant).closed
        assertEquals((1..11).map { YearMonth.of(2026, it) } + YearMonth.of(2027, 1), first)
        assertEquals("OPEN", w.state(12)["status"])
        nightOf("2027-03-31")
        assertEquals(emptyList<YearMonth>(), opening.runFor(w.tenant).closed, "its last day")
        nightOf("2027-04-01")
        assertEquals(listOf(YearMonth.of(2026, 12), YearMonth.of(2027, 2)), opening.runFor(w.tenant).closed)
        assertTrue(auditEvents(w.tenant, "period.close").any { it.after!!.contains("DECEMBER_LIMIT") })

        // A company whose date is 29 February: read as the 28th in 2027, so December closes on 1 March.
        val other = World()
        LedgerFixtures.openYear(other.tenant, 2027)
        other.owner(
            "INSERT INTO period_setting (id, tenant_id, december_until_month, december_until_day, created_by) " +
                "VALUES (gen_random_uuid(), '${other.tenant}', 2, 29, gen_random_uuid())",
        )
        nightOf("2027-02-28")
        assertEquals("OPEN", other.state(12)["status"].also { opening.runFor(other.tenant) })
        nightOf("2027-03-01")
        assertTrue(YearMonth.of(2026, 12) in opening.runFor(other.tenant).closed)
    }

    @Test
    fun `TC-PER-003-22 a person's close and a posting at the same moment`() {
        repeat(RACES) {
            nightOf("2026-12-01")
            val w = World()
            val closer = w.other("period.close")
            val start = CountDownLatch(1)
            val pool = Executors.newFixedThreadPool(3)
            val answers =
                try {
                    val close =
                        pool.submit<Int> {
                            start.await()
                            closer
                                .post("/api/v1/periods/${w.periods.getValue(10)}/close", null, mapOf("If-Match" to "\"1\""))
                                .andReturn()
                                .response.status
                        }
                    val post =
                        pool.submit<Int> {
                            start.await()
                            w
                                .post(w.body(date = "2026-10-15"))
                                .andReturn()
                                .response.status
                        }
                    val pass = pool.submit<List<YearMonth>> { start.await().let { opening.runFor(w.tenant).closed } }
                    start.countDown()
                    Triple(close.get(30, TimeUnit.SECONDS), post.get(30, TimeUnit.SECONDS), pass.get(30, TimeUnit.SECONDS))
                } finally {
                    pool.shutdownNow()
                }
            // The person's close wins or meets the month closed (or its version moved by a posting's period... never a 500).
            assertTrue(answers.first in setOf(200, 409, 412), answers.toString())
            assertTrue(answers.second in setOf(201, 409), answers.toString())
            assertEquals("CLOSED", w.state(10)["status"])
            assertEquals(1, auditEvents(w.tenant, "period.close").count { e -> e.entityId == w.periods.getValue(10) }, answers.toString())
            assertEquals(answers.first != 200, w.state(10)["forced"], answers.toString())
        }
    }

    @Test
    fun `TC-PER-003-23 the database keeps the reopening's limit and the forced marks`() {
        nightOf("2026-12-01")
        val w = World()
        opening.runFor(w.tenant)
        val asApp = { sql: String -> appFailure(w.tenant, sql) }
        val march = w.periods.getValue(3)
        val november = w.periods.getValue(11)
        assertTrue(
            asApp("UPDATE accounting_period SET closed_at = now(), version = version + 1 WHERE id = '$march'").contains("stays closed"),
            "a closed month is not written",
        )
        assertTrue(
            asApp("UPDATE accounting_period SET forced = true, version = version + 1 WHERE id = '$november'").contains("marks"),
            "the forced mark without a close",
        )
        assertTrue(
            asApp(
                "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = gen_random_uuid(), " +
                    "pending_snapshot = '[]', version = version + 1 WHERE id = '$november'",
            ).contains("only a forced close"),
            "a person's close keeps nothing pending",
        )
        assertTrue(
            asApp(
                "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), forced = true, pending_snapshot = '[]', " +
                    "updated_by = gen_random_uuid(), version = version + 1 WHERE id = '$november'",
            ).contains("the system's"),
            "a forced close names no person",
        )
        assertTrue(
            asApp(
                "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), forced = true, version = version + 1 " +
                    "WHERE id = '$november'",
            ).contains("the system's"),
            "a forced close keeps what it found",
        )
        // No insert carries a close or a reopening (the guard on updates does not see inserts).
        listOf(
            "status, closed_at, forced, pending_snapshot) VALUES ('${w.tenant}', 2030, 1, 'CLOSED', now(), true, '[]')",
            "status, reopen_until) VALUES ('${w.tenant}', 2030, 1, 'OPEN', now())",
        ).forEach { values ->
            assertTrue(
                asApp("INSERT INTO accounting_period (tenant_id, year, month, $values").contains("a new period is open or future"),
                values,
            )
        }
        // A reopening's limit is not moved while the month stays open.
        clock.setTo(Instant.parse("2026-12-08T16:00:00Z"))
        val request: String =
            w
                .other("period.reopen")
                .post("/api/v1/periods/$march/reopen-requests", """{"reason":"Ajuste"}""", key())
                .read("$.id")
        w.other("period.reopen").post("/api/v1/period-reopen-requests/$request/approve", null, mapOf("If-Match" to "\"1\""))
        assertEquals("OPEN", w.state(3)["status"])
        assertTrue(
            asApp(
                "UPDATE accounting_period SET reopen_until = reopen_until + interval '30 days', version = version + 1 WHERE id = '$march'",
            ).contains("limit"),
            "the limit moved",
        )
    }

    @Test
    fun `TC-PER-003-24 the pass at start-up catches a missed night up`() {
        // The listener is wired to the application's start (it is off in tests: bba.periods.jobs.enabled).
        val listener = PeriodOpening::class.java.getMethod("atStartUp").getAnnotation(EventListener::class.java)
        assertEquals(listOf(ApplicationReadyEvent::class), listener.value.toList() + listener.classes.toList())
        // Enabled, over this company only: a night missed (no pass on 1 December) is done at the next start, on the 3rd.
        val w = World()
        val only =
            PeriodOpening(
                dataSource,
                object : TenantDirectory {
                    override fun tenantsWithUsers() = listOf(w.tenant)
                },
                tenantTransaction,
                opener,
                forcedClose,
                true,
            )
        clock.setTo(Instant.parse("2026-12-03T15:00:00Z"))
        only.atStartUp()
        assertEquals((1..10).associateWith { "CLOSED" } + mapOf(11 to "OPEN", 12 to "OPEN"), w.statuses())
    }

    @Test
    fun `TC-PER-003-25 the warnings on the 20th and the last day, once each`() {
        val w = World()
        val closers = (1..2).map { TestUsers.createUser(w.tenant, "period.close", "period.read") }
        val reader = TestUsers.createUser(w.tenant, "period.read")
        val company = TestTenants.query(w.tenant, "SELECT name FROM tenant").single()["name"] as String

        clock.setTo(Instant.parse("2026-12-19T14:00:00Z"))
        assertNull(warnings.runFor(w.tenant), "not before the 20th")
        clock.setTo(Instant.parse("2026-12-20T14:00:00Z"))
        assertEquals(CloseWarning.DAY_20, warnings.runFor(w.tenant))
        assertNull(warnings.runFor(w.tenant), "once")
        closers.forEach { person ->
            val mail = TestMail.to(person.email).single()
            assertEquals("ledger/period-close-due", mail.template)
            assertEquals(w.tenant, mail.tenantId)
            assertEquals("$company: el período de noviembre de 2026 sigue abierto", mail.subject)
            assertTrue(mail.text!!.contains("el 01/01/2027"), mail.text)
        }
        assertEquals(emptyList<Any>(), TestMail.to(reader.email), "only the holders of period.close")
        clock.setTo(Instant.parse("2026-12-21T14:00:00Z"))
        assertNull(warnings.runFor(w.tenant), "not between")
        clock.setTo(Instant.parse("2026-12-31T14:00:00Z"))
        assertEquals(CloseWarning.LAST_DAY, warnings.runFor(w.tenant))
        assertEquals("ledger/period-close-last-day", TestMail.to(closers[0].email).last().template)
        assertEquals(
            listOf("DAY_20 2", "LAST_DAY 2"),
            w.rows("SELECT kind, recipients FROM period_close_warning ORDER BY kind").map { "${it["kind"]} ${it["recipients"]}" },
        )

        // A company whose previous month is closed gets none.
        val closed = World()
        LedgerFixtures.closePeriod(closed.tenant, closed.periods.getValue(11))
        TestUsers.createUser(closed.tenant, "period.close")
        assertNull(warnings.runFor(closed.tenant))

        // Reopened on 18/12 at 10:00: the email names its limit's day (BR-PER-009), not the 1st of January.
        clock.setTo(Instant.parse("2026-12-18T16:00:00Z"))
        val reopened = World()
        LedgerFixtures.closePeriod(reopened.tenant, reopened.periods.getValue(11))
        val holder = TestUsers.createUser(reopened.tenant, "period.close")
        val request: String =
            reopened
                .other("period.reopen")
                .post("/api/v1/periods/${reopened.periods.getValue(11)}/reopen-requests", """{"reason":"Ajuste"}""", key())
                .read("$.id")
        reopened
            .other("period.reopen")
            .post("/api/v1/period-reopen-requests/$request/approve", null, mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        clock.setTo(Instant.parse("2026-12-20T14:00:00Z"))
        assertEquals(CloseWarning.DAY_20, warnings.runFor(reopened.tenant))
        assertTrue(
            TestMail
                .to(holder.email)
                .single()
                .text!!
                .contains("el 25/12/2026"),
        )
    }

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

    private companion object {
        const val RACES = 4
    }
}
