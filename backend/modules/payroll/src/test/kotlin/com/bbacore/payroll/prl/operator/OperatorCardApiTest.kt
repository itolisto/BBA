package com.bbacore.payroll.prl.operator

import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-PRL-091 (T-PRL-RUN RUN-5, read-only half; BR-PRL-062, BR-PRL-053): an employee's card of a draft `ORDINARIA` run of a closing period.
 * The fortnight is the second of November 2026 (`Q2`), the clock is 1 December 2026, every person is invented. TC-PRL-091-11..13 belong to the
 * submission's gate, which is built after RUN-4 and is not tested here; TC-PRL-091-16 is the web's.
 */
class OperatorCardApiTest : OperatorApiTestBase() {
    private val hex = Regex("[0-9a-f]{64}")

    @Test
    fun `TC-PRL-091-01 a first card and its replacement`() {
        val c = Company()
        val f1 = c.file("C-1")
        c.file("C-2")
        val run = c.prepare(c.fortnight())
        val version = c.version(run)
        val first = c.saveCard(run, f1).andExpect(status().isCreated)
        assertEquals("C-1", first.read<String>("$.code"))
        assertEquals(true, first.read<Boolean>("$.current"))
        assertEquals(null, first.andReturn().response.getHeader("ETag"))
        val firstSaver = c.one("SELECT saved_by FROM payroll_run_card WHERE run_id = '$run'")
        val second = c.saveCard(run, f1, c.hr2).andExpect(status().isOk)
        assertEquals(first.read<String>("$.stamp"), second.read<String>("$.stamp"))
        assertEquals(1, c.count("SELECT count(*) FROM payroll_run_card WHERE run_id = '$run'"))
        val secondSaver = c.one("SELECT saved_by FROM payroll_run_card WHERE run_id = '$run'")
        assertNotEquals(firstSaver, secondSaver)
        assertEquals(secondSaver, second.read<String>("$.savedBy"))
        assertEquals(version, c.version(run))
        val events = auditEvents(c.tenant, "payroll_run_card.save")
        assertEquals(2, events.size)
        assertEquals(setOf(firstSaver, secondSaver), events.map { it.actorId.toString() }.toSet())
        events.forEach {
            assertEquals("payroll_run_card", it.entityType)
            assertTrue(it.after!!.contains(first.read<String>("$.stamp")))
            assertTrue(it.after!!.contains(f1))
        }
    }

    @Test
    fun `TC-PRL-091-02 the stamp is exact`() {
        val c = Company()
        val f1 = c.file("C-1")
        val f2 = c.file("C-2")
        val period = c.fortnight()
        c.entry(period, f2, 25_000).andExpect(status().isCreated)
        val run = c.prepare(period)
        val s1 = c.saveCard(run, f1).andExpect(status().isCreated).read<String>("$.stamp")
        val s2 = c.saveCard(run, f2).andExpect(status().isCreated).read<String>("$.stamp")
        assertTrue(s1.matches(hex))
        assertTrue(s2.matches(hex))
        assertNotEquals(s1, s2)
        assertEquals(cardStamp(c, run, f1), s1)
        assertEquals(cardStamp(c, run, f2), s2)
        assertEquals(cardStamp(c, run, f2), cardStamp(c, run, f2))
        assertEquals(s2, c.one("SELECT stamp FROM payroll_run_card WHERE payroll_employee_id = '$f2'"))
    }

    @Test
    fun `TC-PRL-091-03 a recomputation or an entry makes the card stale`() {
        val c = Company()
        val f1 = c.file("C-1")
        val f2 = c.file("C-2")
        val period = c.fortnight()
        val run = c.prepare(period)
        c.saveAllCards(run)
        val stored = c.one("SELECT stamp FROM payroll_run_card WHERE payroll_employee_id = '$f1'")
        // (a) an entry saved after the computation makes the run stale against it; the card of the file is stale after the recomputation
        c.entry(period, f1, 30_000).andExpect(status().isCreated)
        c.saveCard(run, f2).expectError(409, "PRL_RUN_ENTRIES_CHANGED")
        c.recompute(run)
        assertEquals(stored, c.one("SELECT stamp FROM payroll_run_card WHERE payroll_employee_id = '$f1'"))
        assertNotEquals(stored, cardStamp(c, run, f1))
        // (b) the other employee's lines did not change: its card is still the one a fresh stamp gives
        assertEquals(cardStamp(c, run, f2), c.one("SELECT stamp FROM payroll_run_card WHERE payroll_employee_id = '$f2'"))
        // saving the card again makes it current
        val saved = c.saveCard(run, f1).andExpect(status().isOk)
        assertEquals(true, saved.read<Boolean>("$.current"))
        assertEquals(cardStamp(c, run, f1), saved.read<String>("$.stamp"))
        assertNotEquals(stored, saved.read<String>("$.stamp"))
    }

    @Test
    fun `TC-PRL-091-04 stale or missing If-Match`() {
        val c = Company()
        val f1 = c.file("C-1")
        val run = c.prepare(c.fortnight())
        val old = c.ifMatch(run)
        c.recompute(run)
        c.saveCard(run, f1, headers = old).expectError(412, "VERSION_CONFLICT")
        c.saveCard(run, f1, headers = emptyMap()).expectError(428, "VERSION_REQUIRED")
        assertEquals(0, c.count("SELECT count(*) FROM payroll_run_card"))
    }

    @Test
    fun `TC-PRL-091-05 the body`() {
        val c = Company()
        val f1 = c.file("C-1")
        val run = c.prepare(c.fortnight())
        for (body in listOf("{}", """{"checked":false}""", null, """{"checked":"yes"}""")) {
            c
                .saveCard(run, f1, body = body)
                .expectError(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("checked"))
        }
        assertEquals(0, c.count("SELECT count(*) FROM payroll_run_card"))
    }

    @Test
    fun `TC-PRL-091-06 the run has left its draft`() {
        val c = Company()
        val f1 = c.file("C-1")
        val run = c.prepare(c.fortnight())
        c.saveCard(run, f1).andExpect(status().isCreated)
        val stamp = c.one("SELECT stamp FROM payroll_run_card WHERE run_id = '$run'")
        c.submit(run).andExpect(status().isOk)
        c.saveCard(run, f1).expectError(409, "PRL_RUN_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("EN_REVISION"))
        assertEquals(stamp, c.one("SELECT stamp FROM payroll_run_card WHERE run_id = '$run'"))
        assertEquals(1, c.count("SELECT count(*) FROM payroll_run_card"))
    }

    @Test
    fun `TC-PRL-091-07 no card exists for this`() {
        val c = Company()
        val f1 = c.file("C-1")
        c.file("C-2")
        // a Q1 run, a complementary run, an employee with no line in the run and an unknown employee
        val q1 = c.open("Q1", "2026-11").also { c.validate(it) }
        val q1Run = c.prepare(q1)
        c.saveCard(q1Run, f1).expectError(404, "RESOURCE_NOT_FOUND")
        val period = c.fortnight()
        val run = c.prepare(period)
        val complementary =
            c
                .hr
                .post(
                    runs,
                    """{"periodId":"$period","kind":"COMPLEMENTARIA","frequency":"QUINCENAL",""" +
                        """"adjustments":[{"employeeId":"$f1","amount":10000,"reason":"Ajuste demo"}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        c.saveCard(complementary, f1).expectError(404, "RESOURCE_NOT_FOUND")
        val outsider = c.file("C-3", frequency = "MENSUAL") // not in the fortnight's run
        c.saveCard(run, outsider).expectError(404, "RESOURCE_NOT_FOUND")
        c.saveCard(run, UUID.randomUUID().toString()).expectError(404, "RESOURCE_NOT_FOUND")
        c.saveCard(run, "not-a-uuid").expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(0, c.count("SELECT count(*) FROM payroll_run_card"))
    }

    @Test
    fun `TC-PRL-091-08 the run is stale against an entry`() {
        val c = Company()
        val f1 = c.file("C-1")
        c.file("C-2")
        val period = c.fortnight()
        val run = c.prepare(period)
        c.entry(period, f1, 30_000).andExpect(status().isCreated)
        c
            .saveCard(run, f1)
            .expectError(409, "PRL_RUN_ENTRIES_CHANGED")
            .andExpect(jsonPath("$.params.employees[0]").value("C-1"))
        assertEquals(0, c.count("SELECT count(*) FROM payroll_run_card"))
        c.recompute(run)
        c.saveCard(run, f1).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-091-09 tenant isolation and permission`() {
        val c = Company()
        val other = Company()
        val f1 = c.file("C-1")
        val run = c.prepare(c.fortnight())
        val otherFile = other.file("C-1")
        val otherRun = other.prepare(other.fortnight())
        // company B's run and employee, asked by company A's preparer
        c.hr.post("$runs/$otherRun/cards/$otherFile", """{"checked":true}""", c.ifMatch(run)).expectError(404, "RESOURCE_NOT_FOUND")
        c.hr.post("$runs/$run/cards/$otherFile", """{"checked":true}""", c.ifMatch(run)).expectError(404, "RESOURCE_NOT_FOUND")
        c.saveCard(run, f1, c.reader).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(0, c.count("SELECT count(*) FROM payroll_run_card"))
        assertEquals(0, other.count("SELECT count(*) FROM payroll_run_card"))
    }

    @Test
    fun `TC-PRL-091-10 a replayed Idempotency-Key`() {
        val c = Company()
        val f1 = c.file("C-1")
        c.file("C-2")
        val run = c.prepare(c.fortnight())
        val headers = c.ifMatch(run) + key()
        val first = c.saveCard(run, f1, headers = headers).andExpect(status().isCreated)
        val again = c.saveCard(run, f1, headers = headers).andExpect(status().isCreated)
        assertEquals(first.body(), again.body())
        assertEquals(1, auditEvents(c.tenant, "payroll_run_card.save").size)
        // the same key with another request (another employee of the run)
        val other = c.one("SELECT payroll_employee_id FROM payroll_run_line WHERE run_id = '$run' AND payroll_employee_id <> '$f1' LIMIT 1")
        c.saveCard(run, other!!, headers = headers).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(1, c.count("SELECT count(*) FROM payroll_run_card"))
        // without a key a repeat is a replacement
        c.saveCard(run, f1).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-091-14 a card saver becomes a maker of the run, a replaced saver too`() {
        val c = Company()
        val f1 = c.file("C-1")
        val f2 = c.file("C-2")
        val run = c.prepare(c.fortnight())
        // hr2 saves f1's card first and the operator replaces it: both are makers (BR-PRL-053), recorded at the save and never removed
        c.saveCard(run, f1, c.hr2).andExpect(status().isCreated)
        c.saveCard(run, f1, c.operator).andExpect(status().isOk)
        c.saveCard(run, f2, c.operator).andExpect(status().isCreated)
        val savers = c.query("SELECT DISTINCT saved_by::text AS u FROM payroll_run_card WHERE run_id = ?::uuid", run)
        assertEquals(1, savers.size) // only the operator's cards stand
        val before = c.query("SELECT user_id::text AS u FROM payroll_run_maker WHERE run_id = ?::uuid AND source = 'CARD'", run)
        assertEquals(2, before.size, "the savers are makers as soon as they save, while the run is a draft")
        val id = c.generate(run).andExpect(status().isCreated).read<String>("$.id")
        c.submit(run, body = """{"operatorReportId":"$id","checked":true}""").andExpect(status().isOk)
        val cardMakers = c.query("SELECT user_id::text AS u FROM payroll_run_maker WHERE run_id = ?::uuid AND source = 'CARD'", run)
        assertEquals(before.map { it["u"] }.toSet(), cardMakers.map { it["u"] }.toSet())
        val generator = c.one("SELECT generated_by FROM payroll_operator_report WHERE run_id = '$run'")
        assertEquals(
            listOf(generator),
            c
                .query(
                    "SELECT user_id::text AS u FROM payroll_run_maker WHERE run_id = ?::uuid AND source = 'OPERATOR_REPORT'",
                    run,
                ).map { it["u"] },
        )
        // the saver holds the review permission and is barred from reviewing the run it helped to prepare (BR-PRL-053)
        c.operator.post("$runs/$run/review", null, c.ifMatch(run)).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals("EN_REVISION", c.one("SELECT status FROM payroll_run WHERE id = '$run'"))
    }

    @Test
    fun `TC-PRL-091-18 a card replaced by a direct statement keeps both savers as makers`() {
        val c = Company()
        val f1 = c.file("C-1")
        val run = c.prepare(c.fortnight())
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        val makers = "SELECT count(*) FROM payroll_run_maker WHERE run_id = '$run' AND source = 'CARD'"
        // a card written without the application: the guard records its saver as a maker
        c.owner(
            "INSERT INTO payroll_run_card (id, tenant_id, run_id, payroll_employee_id, stamp, saved_by, saved_at) " +
                "SELECT '${UUID.randomUUID()}', tenant_id, id, '$f1', '${"a".repeat(64)}', '$first', now() " +
                "FROM payroll_run WHERE id = '$run'",
        )
        assertEquals(1, c.count("$makers AND user_id = '$first'"))
        // replaced by a direct UPDATE: the earlier saver stays a maker, and so does the new one
        c.owner("UPDATE payroll_run_card SET saved_by = '$second', saved_at = now() + interval '1 second' WHERE run_id = '$run'")
        assertEquals(second.toString(), c.one("SELECT saved_by FROM payroll_run_card WHERE run_id = '$run'"))
        assertEquals(1, c.count("$makers AND user_id = '$first'"))
        assertEquals(1, c.count("$makers AND user_id = '$second'"))
        assertEquals(2, c.count(makers))
    }

    @Test
    fun `TC-PRL-091-15 the database proves the card`() {
        val c = Company()
        val f1 = c.file("C-1")
        val f2 = c.file("C-2")
        val period = c.fortnight()
        val run = c.prepare(period)
        c.saveCard(run, f1).andExpect(status().isCreated)
        val sql = "payroll_run_card"
        val hex64 = "a".repeat(64)
        val insert = { target: String, file: String, stamp: String ->
            "INSERT INTO $sql (id, tenant_id, run_id, payroll_employee_id, stamp, saved_by, saved_at) SELECT '${UUID.randomUUID()}', " +
                "tenant_id, id, '$file', '$stamp', prepared_by, now() FROM payroll_run WHERE id = '$target'"
        }
        // one card per run and employee
        assertTrue(c.refusedWith(insert(run, f1, hex64)).contains("payroll_run_card_employee_uq"))
        // a stamp that is not 64 lowercase hex digits
        assertTrue(c.refusedWith(insert(run, f2, "A".repeat(64))).contains("payroll_run_card_stamp_ck"))
        assertTrue(c.refusedWith(insert(run, f2, "a".repeat(63))).contains("payroll_run_card_stamp_ck"))
        // an employee with no line in the run
        val outsider = c.file("C-3", frequency = "MENSUAL")
        assertTrue(c.refusedWith(insert(run, outsider, hex64)).contains("no line in the run"))
        // the card is never deleted, and never moved to another file
        assertTrue(c.refusedWith("DELETE FROM $sql WHERE run_id = '$run'").isNotEmpty())
        assertTrue(c.refusedWith("TRUNCATE $sql").isNotEmpty())
        assertTrue(c.refusedWith("UPDATE $sql SET payroll_employee_id = '$f2' WHERE run_id = '$run'").contains("never change"))
        // a run past its draft
        c.saveCard(run, f2).andExpect(status().isCreated)
        c.submit(run).andExpect(status().isOk)
        assertTrue(c.refusedWith("UPDATE $sql SET stamp = '$hex64' WHERE run_id = '$run'").contains("while the run is a draft"))
        assertTrue(c.refusedWith(insert(run, f2, hex64)).isNotEmpty())
        // an advance has none: a Q1 ordinary run neither
        val q1 = c.open("Q1", "2026-11").also { c.validate(it) }
        val q1Run = c.prepare(q1)
        assertTrue(c.refusedWith(insert(q1Run, f1, hex64)).contains("closing period"))
        assertEquals(2, c.count("SELECT count(*) FROM $sql"))
        assertEquals(0, c.count("SELECT count(*) FROM $sql WHERE stamp = '$hex64'"))
        // RLS: another company sees none of it
        val other = Company()
        assertEquals(
            0,
            TestTenants
                .query(other.tenant, "SELECT count(*) AS n FROM $sql")
                .single()["n"]
                .toString()
                .toInt(),
        )
    }
}
