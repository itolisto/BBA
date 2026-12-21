package com.bbacore.payroll.prl.operator

import com.bbacore.payroll.prl.hr.PersonnelAnnexBuilder
import com.bbacore.platform.api.tenant.TenantTransaction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-PRL-092 and UC-PRL-093 (T-PRL-RUN RUN-5, read-only half; BR-PRL-062): the operator report of a draft run and its reading. The fortnight is
 * the second of November 2026 (`Q2`), the clock is 1 December 2026, every person is invented. TC-PRL-092-09..12 and TC-PRL-093-05 belong to the
 * submission's gate (built after RUN-4), TC-PRL-092-14 and TC-PRL-093-08 are the web's. TC-PRL-093-04 is covered by its administrators' half (the guard's
 * tuples that do not net are `PaymentControlApiTest`'s TC-PRL-019-31, the same rows). TC-PRL-019-33 and its tenant half are here too.
 */
class OperatorReportApiTest : OperatorApiTestBase() {
    private val hex = Regex("[0-9a-f]{64}")
    private val reports = "/api/v1/payroll/operator-reports"

    @Autowired
    private lateinit var tenantTx: TenantTransaction

    @Autowired
    private lateinit var annexBuilder: PersonnelAnnexBuilder

    private fun annexFingerprint(
        c: Company,
        run: String,
    ): String = tenantTx.execute(c.tenant) { annexBuilder.build(UUID.fromString(run)) }.fingerprint

    /** A fortnight of two files and an early-suspended third one (out of the pay), the run prepared and every card saved. */
    private fun ready(c: Company): Triple<String, String, String> {
        val f1 = c.file("R-1")
        val f2 = c.file("R-2")
        val out = c.file("R-3")
        val period = c.fortnight()
        c.suspend(out, period, "2026-11-10", "2026-12-05")
        val run = c.prepare(period)
        c.saveAllCards(run)
        return Triple(run, f1, f2)
    }

    // ---- UC-PRL-092 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-092-01 a first report`() {
        val c = Company()
        val (run) = ready(c)
        val version = c.version(run)
        val made = c.generate(run).andExpect(status().isCreated)
        assertEquals(c.one("SELECT number FROM payroll_run WHERE id = '$run'") + "-OP1", made.read<String>("$.number"))
        assertEquals(1, made.read<Int>("$.revision"))
        assertTrue(made.read<String>("$.stamp").matches(hex))
        assertNull(made.read<Any?>("$.checkedBy"))
        assertEquals(c.one("SELECT generated_by FROM payroll_operator_report WHERE run_id = '$run'"), made.read<String>("$.generatedBy.id"))
        assertEquals(true, made.read<Boolean>("$.current"))
        assertEquals(1, auditEvents(c.tenant, "payroll_operator_report.generate").size)
        assertEquals(version, c.version(run))
        assertEquals(null, made.andReturn().response.getHeader("ETag"))
    }

    @Test
    fun `TC-PRL-092-02 the same report is returned`() {
        val c = Company()
        val (run) = ready(c)
        val first = c.generate(run).andExpect(status().isCreated)
        val again = c.generate(run).andExpect(status().isOk)
        assertEquals(first.read<String>("$.id"), again.read<String>("$.id"))
        assertEquals(first.read<String>("$.number"), again.read<String>("$.number"))
        assertEquals(1, c.count("SELECT count(*) FROM payroll_operator_report"))
        assertEquals(1, auditEvents(c.tenant, "payroll_operator_report.generate").size)
        // a card saved again moves no figure and no stamp of the report: the cards are checked on their own
        val file = c.one("SELECT payroll_employee_id FROM payroll_run_line WHERE run_id = '$run' LIMIT 1")!!
        c.saveCard(run, file, c.hr2).andExpect(status().isOk)
        c.generate(run).andExpect(status().isOk)
        assertEquals(1, c.count("SELECT count(*) FROM payroll_operator_report"))
    }

    @Test
    fun `TC-PRL-092-03 the stamp is exact`() {
        val c = Company()
        val (run) = ready(c)
        val out = c.one("SELECT id FROM payroll_employee WHERE employee_code = 'R-3'")!!
        val made = c.generate(run).andExpect(status().isCreated)
        val expected = reportStamp(c, run, "ORDINARIA", listOf(out to "SUSPENSION_VIGENTE"), annexFingerprint(c, run))
        assertEquals(expected, made.read<String>("$.stamp"))
        assertEquals(expected, c.one("SELECT stamp FROM payroll_operator_report WHERE run_id = '$run'"))
        // another exclusion, another annex fingerprint, another line: another stamp
        assertNotEquals(expected, reportStamp(c, run, "ORDINARIA", emptyList(), annexFingerprint(c, run)))
        assertNotEquals(expected, reportStamp(c, run, "ORDINARIA", listOf(out to "SUSPENSION_VIGENTE"), "b".repeat(64)))
        assertNotEquals(expected, reportStamp(c, run, "ANTICIPO", listOf(out to "SUSPENSION_VIGENTE"), annexFingerprint(c, run)))
    }

    @Test
    fun `TC-PRL-092-04 a change makes the next revision`() {
        val c = Company()
        val (run, f1) = ready(c)
        val period = c.one("SELECT period_id FROM payroll_run WHERE id = '$run'")!!
        val first = c.generate(run).andExpect(status().isCreated)
        c.entry(period, f1, 30_000).andExpect(status().isCreated)
        c.recompute(run)
        c.saveAllCards(run)
        val second = c.generate(run).andExpect(status().isCreated)
        assertEquals(c.one("SELECT number FROM payroll_run WHERE id = '$run'") + "-OP2", second.read<String>("$.number"))
        assertEquals(1, c.count("SELECT count(*) FROM payroll_operator_report WHERE revision = 1"))
        c.reader.get("$reports/${first.read<String>("$.id")}").andExpect(jsonPath("$.current").value(false))
        c.reader.get("$reports/${second.read<String>("$.id")}").andExpect(jsonPath("$.current").value(true))
        // another preparer asking for the same figures gets a revision of their own
        val third = c.generate(run, c.hr2).andExpect(status().isCreated)
        assertTrue(third.read<String>("$.number").endsWith("-OP3"))
        assertNotEquals(second.read<String>("$.generatedBy.id"), third.read<String>("$.generatedBy.id"))
    }

    @Test
    fun `TC-PRL-092-05 each refusal before the report`() {
        // (a) a card unsaved
        val a = Company()
        a.file("R-1")
        a.file("R-2")
        val runA = a.prepare(a.fortnight())
        val saved = a.one("SELECT payroll_employee_id FROM payroll_run_line WHERE run_id = '$runA' ORDER BY payroll_employee_id LIMIT 1")!!
        a.saveCard(runA, saved).andExpect(status().isCreated)
        val missing = a.one("SELECT employee_code FROM payroll_employee WHERE id <> '$saved'")!!
        a
            .generate(runA)
            .expectError(409, "PRL_CARDS_UNSAVED")
            .andExpect(jsonPath("$.params.employees[0]").value(missing))
        assertEquals(0, a.count("SELECT count(*) FROM payroll_operator_report"))
        // (b) the personnel control no longer holds: a movement recorded after its confirmation
        val b = Company()
        val fb = b.file("R-1")
        val periodB = b.fortnight()
        val runB = b.prepare(periodB)
        b.saveAllCards(runB)
        b.suspend(fb, periodB, "2026-11-25", "2026-12-05")
        b.generate(runB).expectError(409, "PRL_PERSONNEL_NOT_CONFIRMED")
        assertEquals(0, b.count("SELECT count(*) FROM payroll_operator_report"))
        // (c) an entry saved after the computation
        val d = Company()
        val fd = d.file("R-1")
        val periodD = d.fortnight()
        val runD = d.prepare(periodD)
        d.saveAllCards(runD)
        d.entry(periodD, fd, 30_000).andExpect(status().isCreated)
        d.generate(runD).expectError(409, "PRL_RUN_ENTRIES_CHANGED").andExpect(jsonPath("$.params.employees[0]").value("R-1"))
        assertEquals(0, d.count("SELECT count(*) FROM payroll_operator_report"))
        // (d) an advance whose load another user confirmed
        val e = Company()
        e.file("AD-1", frequency = "MENSUAL_ANTICIPO")
        val month = e.open("Q1", "2026-11")
        val advance = e.advance(month)
        e.generate(advance).expectError(409, "PRL_ADVANCE_LOAD_UNCONFIRMED")
        e.sealLoad(advance, e.hr2).andExpect(status().isOk)
        e.generate(advance).expectError(409, "PRL_ADVANCE_LOAD_UNCONFIRMED")
        assertEquals(0, e.count("SELECT count(*) FROM payroll_operator_report"))
    }

    @Test
    fun `TC-PRL-092-06 the run has left its draft, a kind with no report`() {
        val c = Company()
        val (run, f1) = ready(c)
        val period = c.one("SELECT period_id FROM payroll_run WHERE id = '$run'")!!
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
        c.generate(complementary).expectError(404, "RESOURCE_NOT_FOUND")
        c.generate(UUID.randomUUID().toString(), headers = c.ifMatch(run) + key()).expectError(404, "RESOURCE_NOT_FOUND")
        c.submit(run).andExpect(status().isOk)
        c.generate(run).expectError(409, "PRL_RUN_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("EN_REVISION"))
        assertEquals(1, c.count("SELECT count(*) FROM payroll_operator_report")) // the submission's own, none for the refused call
    }

    @Test
    fun `TC-PRL-092-07 version, key, permission, tenant`() {
        val c = Company()
        val other = Company()
        val (run) = ready(c)
        val otherRun = other.prepare(other.also { it.file("R-1") }.fortnight())
        val old = c.ifMatch(run)
        c.recompute(run)
        c.generate(run, headers = old + key()).expectError(412, "VERSION_CONFLICT")
        c.generate(run, headers = key()).expectError(428, "VERSION_REQUIRED")
        c.generate(run, headers = c.ifMatch(run)).expectError(400, "VALIDATION_FAILED")
        c.generate(run, c.reader).expectError(403, "AUTH_FORBIDDEN")
        c.hr.post("$runs/$otherRun/operator-reports", null, c.ifMatch(run) + key()).expectError(404, "RESOURCE_NOT_FOUND")
        // a key reused for another request
        c.saveAllCards(run)
        val reused = key()
        c.generate(run, headers = c.ifMatch(run) + reused).andExpect(status().isCreated)
        c.hr.post("$runs/$otherRun/operator-reports", null, c.ifMatch(run) + reused).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(1, c.count("SELECT count(*) FROM payroll_operator_report"))
        assertEquals(0, other.count("SELECT count(*) FROM payroll_operator_report"))
    }

    @Test
    fun `TC-PRL-092-08 an advance has a report and no cards`() {
        val c = Company()
        c.file("AD-1", frequency = "MENSUAL_ANTICIPO")
        val month = c.open("Q1", "2026-11")
        val advance = c.advance(month)
        c.sealLoad(advance).andExpect(status().isOk)
        val made = c.generate(advance).andExpect(status().isCreated)
        assertTrue(made.read<String>("$.number").endsWith("-OP1"))
        assertEquals(0, c.count("SELECT count(*) FROM payroll_run_card"))
        c.saveCard(advance, c.one("SELECT id FROM payroll_employee WHERE employee_code = 'AD-1'")!!).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PRL-092-13 the database proves the report`() {
        val c = Company()
        val (run, f1) = ready(c)
        val period = c.one("SELECT period_id FROM payroll_run WHERE id = '$run'")!!
        val sql = "payroll_operator_report"
        val hexA = "a".repeat(64)
        val insert = { target: String, revision: Int, number: String, extra: String ->
            val checkedColumns = if (extra.isEmpty()) "" else ", checked_by, checked_at"
            "INSERT INTO $sql (id, tenant_id, run_id, revision, number, stamp, generated_by, generated_at$checkedColumns) " +
                "SELECT '${UUID.randomUUID()}', tenant_id, id, $revision, '$number', '$hexA', prepared_by, now()$extra " +
                "FROM payroll_run WHERE id = '$target'"
        }
        val number = c.one("SELECT number FROM payroll_run WHERE id = '$run'")!!
        // a number that is not the run's, a revision that skips, a stamp of the wrong shape, one already checked
        assertTrue(c.refusedWith(insert(run, 1, "$number-OP9", "")).contains("the number is"))
        assertTrue(c.refusedWith(insert(run, 2, "$number-OP2", "")).contains("one more than"))
        assertTrue(c.refusedWith(insert(run, 1, "NOT-A-NUMBER", "")).contains("the number is"))
        assertTrue(c.refusedWith(insert(run, 1, "$number-OP1", ", prepared_by, now()")).contains("not checked yet"))
        assertTrue(c.refusedWith(insert(run, 1, "$number-OP1", ", NULL, now()")).contains("payroll_operator_report_checked_ck"))
        c.owner(insert(run, 1, "$number-OP1", ""))
        assertEquals(1, c.count("SELECT count(*) FROM $sql"))
        // two with one revision
        assertTrue(c.refusedWith(insert(run, 1, "$number-OP1", "")).contains("one more than"))
        // a complementary run has none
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
        assertTrue(c.refusedWith(insert(complementary, 1, "NOM-2026-900001-OP1", "")).contains("only an ordinary run or an advance"))
        // the checked columns are set once, and only on a run that has left its draft; nothing else changes
        val check = "UPDATE $sql SET checked_by = generated_by, checked_at = now() WHERE run_id = '$run'"
        assertTrue(c.refusedWith(check).contains("once the run has left its draft"))
        assertTrue(c.refusedWith("UPDATE $sql SET stamp = '${"b".repeat(64)}' WHERE run_id = '$run'").contains("kept as it was generated"))
        assertTrue(c.refusedWith("DELETE FROM $sql WHERE run_id = '$run'").isNotEmpty())
        assertTrue(c.refusedWith("TRUNCATE $sql").isNotEmpty())
        // a report is checked by its own generator (the gate's OTHER_AUTHOR rule): another user's check is refused
        assertTrue(
            c
                .refusedWith("UPDATE $sql SET checked_by = '${UUID.randomUUID()}', checked_at = now() WHERE run_id = '$run'")
                .contains("checked by the user who generated it"),
        )
        c.submit(run).andExpect(status().isOk)
        // the submission generated the next revision (the owner's was not the stamp) and checked it: once, as the submitter
        assertTrue(c.refusedWith(insert(run, 3, "$number-OP3", "")).contains("only while the run is a draft"))
        assertTrue(c.refusedWith(check).contains("set once"))
        assertEquals(1, c.count("SELECT count(*) FROM $sql WHERE checked_by IS NOT NULL"))
        assertEquals("$number-OP2", c.one("SELECT number FROM $sql WHERE checked_by IS NOT NULL"))
        // RLS: another company sees none of it
        val other = Company()
        assertEquals(0, other.count("SELECT count(*) FROM $sql"))
    }

    // ---- UC-PRL-093 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-093-01 the report of a draft`() {
        val c = Company()
        val (run, f1, f2) = ready(c)
        val out = c.one("SELECT id FROM payroll_employee WHERE employee_code = 'R-3'")!!
        val id = c.generate(run).andExpect(status().isCreated).read<String>("$.id")
        val read = c.reader.get("$reports/$id").andExpect(status().isOk)
        val live = c.hr.get("$runs/$run").andExpect(status().isOk)
        listOf("gross", "deductions", "net", "employerCost", "provisions", "employeeCount", "kind", "status", "frequency").forEach {
            assertEquals(live.read<Any?>("$.$it"), read.read<Any?>("$.run.$it"), it)
        }
        assertEquals(live.read<Any?>("$.periodId"), read.read<Any?>("$.run.periodId"))
        assertEquals(live.read<Any?>("$.number"), read.read<Any?>("$.runNumber"))
        assertEquals(listOf("R-1", "R-2"), read.read<List<String>>("$.employees[*].code"))
        assertEquals(live.read<Any?>("$.employees[0].net"), read.read<Any?>("$.employees[0].net"))
        assertEquals(listOf(f1, f2), read.read<List<String>>("$.employees[*].employeeId"))
        assertEquals(listOf(true, true), read.read<List<Boolean>>("$.employees[*].card.current"))
        assertEquals(listOf(out), read.read<List<String>>("$.excluded[*].employeeId"))
        assertEquals("SUSPENSION_VIGENTE", read.read<String>("$.excluded[0].reason"))
        assertEquals("ROSTER", read.read<String>("$.excludedSource"))
        assertEquals(true, read.read<Boolean>("$.current"))
        assertNull(read.read<Any?>("$.annexFingerprint"))
    }

    @Test
    fun `TC-PRL-093-02 current follows the figures`() {
        val c = Company()
        val (run, f1, f2) = ready(c)
        val period = c.one("SELECT period_id FROM payroll_run WHERE id = '$run'")!!
        val id = c.generate(run).andExpect(status().isCreated).read<String>("$.id")
        c.entry(period, f1, 30_000).andExpect(status().isCreated)
        c.recompute(run)
        val read = c.reader.get("$reports/$id").andExpect(status().isOk)
        assertEquals(false, read.read<Boolean>("$.current"))
        assertEquals(listOf(false, true), read.read<List<Boolean>>("$.employees[*].card.current"))
        assertEquals(listOf(f1, f2), read.read<List<String>>("$.employees[*].employeeId"))
        c.saveAllCards(run)
        val next = c.generate(run).andExpect(status().isCreated).read<String>("$.id")
        c.reader.get("$reports/$next").andExpect(jsonPath("$.current").value(true))
    }

    @Test
    fun `TC-PRL-093-03 after the submission`() {
        val c = Company()
        val (run) = ready(c)
        val out = c.one("SELECT id FROM payroll_employee WHERE employee_code = 'R-3'")!!
        val id = c.generate(run).andExpect(status().isCreated).read<String>("$.id")
        c.submit(run).andExpect(status().isOk)
        val read = c.reader.get("$reports/$id").andExpect(status().isOk)
        assertNull(read.read<Any?>("$.current"))
        assertEquals(read.read<String>("$.generatedBy.id"), read.read<String>("$.checkedBy.id"))
        assertNotEquals(null, read.read<Any?>("$.checkedAt"))
        assertEquals("ANNEX", read.read<String>("$.excludedSource"))
        assertEquals(listOf(out), read.read<List<String>>("$.excluded[*].employeeId"))
        assertEquals("SUSPENSION_VIGENTE", read.read<String>("$.excluded[0].reason"))
        val fingerprint =
            c.reader
                .get("$runs/$run/personnel-annex")
                .andExpect(status().isOk)
                .read<String>("$.fingerprint")
        assertEquals(fingerprint, read.read<String>("$.annexFingerprint"))
        assertEquals("EN_REVISION", read.read<String>("$.run.status"))
        assertNull(read.read<Any?>("$.employees[0].card.current"))
    }

    @Test
    fun `TC-PRL-093-06 an advance`() {
        val c = Company()
        c.file("AD-1", frequency = "MENSUAL_ANTICIPO")
        val month = c.open("Q1", "2026-11")
        val advance = c.advance(month)
        c.sealLoad(advance).andExpect(status().isOk)
        val id = c.generate(advance).andExpect(status().isCreated).read<String>("$.id")
        val read = c.reader.get("$reports/$id").andExpect(status().isOk)
        assertEquals("ANTICIPO", read.read<String>("$.run.kind"))
        assertEquals(listOf("AD-1"), read.read<List<String>>("$.employees[*].code"))
        assertNull(read.read<Any?>("$.employees[0].card"))
        assertEquals(true, read.read<Boolean>("$.current"))
        assertEquals(emptyList<Any>(), read.read<List<Any>>("$.dimensionBalance"))
        assertEquals(true, read.read<Boolean>("$.dimensionBalanced"))
        val live = c.hr.get("$runs/$advance").andExpect(status().isOk)
        assertNull(live.read<Any?>("$.employees[0].card"))
        assertEquals(id, live.read<String>("$.operatorReport.id"))
    }

    @Test
    fun `TC-PRL-093-04 the readout in the report is the run's own`() {
        val c = Company()
        val (run) = ready(c)
        val id = c.generate(run).andExpect(status().isCreated).read<String>("$.id")
        val read = c.reader.get("$reports/$id").andExpect(status().isOk)
        val live = c.hr.get("$runs/$run").andExpect(status().isOk)
        val rows = read.read<List<Map<String, Any?>>>("$.dimensionBalance")
        assertTrue(rows.isNotEmpty())
        assertEquals(live.read<Any?>("$.dimensionBalance"), read.read<Any?>("$.dimensionBalance"))
        assertEquals(live.read<Any?>("$.dimensionBalanced"), read.read<Any?>("$.dimensionBalanced"))
        assertEquals(rows.all { it["balanced"] == true }, read.read<Boolean>("$.dimensionBalanced"))
        assertEquals("NOM", rows.first()["document"]) // the NOM rows come before the PROV rows
    }

    @Test
    fun `TC-PRL-019-33 the cards and the report on the run`() {
        val c = Company()
        val f1 = c.file("R-1")
        val f2 = c.file("R-2")
        val other = Company()
        val period = c.fortnight()
        val run = c.prepare(period)
        val bare = c.hr.get("$runs/$run").andExpect(status().isOk)
        assertNull(bare.read<Any?>("$.operatorReport"))
        assertEquals(listOf(null, null), bare.read<List<Any?>>("$.employees[*].card"))
        c.saveCard(run, f1).andExpect(status().isCreated)
        val one = c.hr.get("$runs/$run").andExpect(status().isOk)
        assertEquals(true, one.read<Boolean>("$.employees[0].card.current"))
        assertNull(one.read<Any?>("$.employees[1].card"))
        assertEquals(c.one("SELECT saved_by FROM payroll_run_card WHERE run_id = '$run'"), one.read<String>("$.employees[0].card.savedBy"))
        assertNotNull(one.read<String>("$.employees[0].card.savedAt"))
        c.saveCard(run, f2).andExpect(status().isCreated)
        val id = c.generate(run).andExpect(status().isCreated).read<String>("$.id")
        val made = c.hr.get("$runs/$run").andExpect(status().isOk)
        assertEquals(id, made.read<String>("$.operatorReport.id"))
        assertEquals(1, made.read<Int>("$.operatorReport.revision"))
        assertEquals(c.one("SELECT number FROM payroll_run WHERE id = '$run'") + "-OP1", made.read<String>("$.operatorReport.number"))
        assertEquals(true, made.read<Boolean>("$.operatorReport.current"))
        assertNull(made.read<Any?>("$.operatorReport.checkedBy"))
        assertEquals(
            c.one("SELECT generated_by FROM payroll_operator_report WHERE run_id = '$run'"),
            made.read<String>("$.operatorReport.generatedBy"),
        )
        c.entry(period, f1, 30_000).andExpect(status().isCreated)
        c.recompute(run)
        val stale = c.hr.get("$runs/$run").andExpect(status().isOk)
        assertEquals(listOf(false, true), stale.read<List<Boolean>>("$.employees[*].card.current"))
        assertEquals(false, stale.read<Boolean>("$.operatorReport.current"))
        other.hr.get("$runs/$run").expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PRL-093-07 another company, no permission, unknown id`() {
        val c = Company()
        val other = Company()
        val (run) = ready(c)
        val id = c.generate(run).andExpect(status().isCreated).read<String>("$.id")
        other.reader.get("$reports/$id").expectError(404, "RESOURCE_NOT_FOUND")
        c.reader.get("$reports/${UUID.randomUUID()}").expectError(404, "RESOURCE_NOT_FOUND")
        c.reader.get("$reports/not-a-uuid").expectError(404, "RESOURCE_NOT_FOUND")
        c.validator.get("$reports/$id").andExpect(status().isOk) // holds payroll.read
        c.signedInWithout
            .get(
                "$reports/$id",
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll.read"))
    }
}
