package com.bbacore.payroll.prl.operator

import com.bbacore.payroll.prl.PrlPermissions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * UC-PRL-021 E15 to E17 (T-PRL-RUN RUN-5 gate; BR-PRL-062, BR-PRL-053): the submission of an `ORDINARIA` run or an `ANTICIPO` names the operator
 * report its submitter generated and checked, and a `Q2` or `MES` run needs every card saved and current first. TC-PRL-091-11..14, TC-PRL-092-09..12
 * and TC-PRL-093-05, with the maker cases the merge conditions add (TC-PRL-091-17, 092-15, 092-16). The fortnight is the second of November 2026,
 * every person is invented. An advance's submission is `PayrollAdvanceApiTest`'s: its shared `act` helper sends the report.
 */
class OperatorGateApiTest : OperatorApiTestBase() {
    /** A fortnight of three files, the run prepared. */
    private fun draft(c: Company): Triple<String, List<String>, String> {
        val files = listOf(c.file("G-1"), c.file("G-2"), c.file("G-3"))
        val period = c.fortnight()
        return Triple(c.prepare(period), files, period)
    }

    private fun body(
        report: String?,
        checked: Boolean? = true,
    ): String =
        listOfNotNull(report?.let { """"operatorReportId":"$it"""" }, checked?.let { """"checked":$it""" }).joinToString(",", "{", "}")

    // ---- UC-PRL-091 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-091-11 the submission refuses a run with unsaved cards`() {
        val c = Company()
        val (run, files) = draft(c)
        c.saveCard(run, files[0]).andExpect(status().isCreated)
        c.saveCard(run, files[1]).andExpect(status().isCreated)
        c.submit(run, body = null).expectError(409, "PRL_CARDS_UNSAVED").andExpect(jsonPath("$.params.employees[0]").value("G-3"))
        assertEquals("BORRADOR", c.one("SELECT status FROM payroll_run WHERE id = '$run'"))
        assertEquals(0, c.count("SELECT count(*) FROM payroll_operator_report"))
    }

    @Test
    fun `TC-PRL-091-12 the submission refuses a stale card`() {
        val c = Company()
        val (run, files, period) = draft(c)
        c.saveAllCards(run)
        val id = c.generate(run).andExpect(status().isCreated).read<String>("$.id")
        c.entry(period, files[0], 30_000).andExpect(status().isCreated)
        c.recompute(run)
        c
            .submit(run, body = body(id))
            .expectError(409, "PRL_CARDS_UNSAVED")
            .andExpect(jsonPath("$.params.employees[0]").value("G-1"))
            .andExpect(jsonPath("$.params.employees.length()").value(1))
        assertEquals(listOf(false, true, true), c.hr.get("$runs/$run").read<List<Boolean>>("$.employees[*].card.current"))
        assertEquals("BORRADOR", c.one("SELECT status FROM payroll_run WHERE id = '$run'"))
    }

    @Test
    fun `TC-PRL-091-13 a Q1 run needs no card`() {
        val c = Company()
        c.file("G-1")
        val q1 = c.open("Q1", "2026-11").also { c.validate(it) }
        val run = c.prepare(q1)
        c.submit(run).andExpect(status().isOk)
        assertEquals(0, c.count("SELECT count(*) FROM payroll_run_card"))
        assertEquals(1, c.count("SELECT count(*) FROM payroll_operator_report WHERE checked_by IS NOT NULL"))
    }

    @Test
    fun `TC-PRL-091-17 a card saved by A and saved again by B makes both makers, A is refused at the review`() {
        val c = Company()
        val (run, files) = draft(c)
        val saver = c.person(PrlPermissions.READ, PrlPermissions.PREPARE, PrlPermissions.REVIEW)
        c.saveCard(run, files[0], saver).andExpect(status().isCreated)
        c.saveCard(run, files[0], c.hr2).andExpect(status().isOk) // B takes the card over
        c.saveAllCards(run, c.hr2)
        val id = c.generate(run).andExpect(status().isCreated).read<String>("$.id")
        c.submit(run, body = body(id)).andExpect(status().isOk)
        assertEquals(setOf(c.userOf(saver), c.userOf(c.hr2)), c.cardMakers(run))
        // A, who holds the review permission, is barred as a maker though no card of theirs stands
        assertEquals(
            0,
            c.count("SELECT count(*) FROM payroll_run_card WHERE run_id = '$run' AND saved_by = '${c.userOf(saver)}'"),
        )
        saver
            .post(
                "$runs/$run/review",
                null,
                c.ifMatch(run),
            ).expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("EDITOR"))
        c.reviewer.post("$runs/$run/review", null, c.ifMatch(run)).andExpect(status().isOk)
    }

    // ---- UC-PRL-092 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-092-09 the submission names the report`() {
        val c = Company()
        val (run) = draft(c)
        c.saveAllCards(run)
        val made = c.generate(run).andExpect(status().isCreated)
        val id = made.read<String>("$.id")
        val response = c.submit(run, body = body(id)).andExpect(status().isOk)
        assertEquals("EN_REVISION", response.read<String>("$.status"))
        assertEquals(id, response.read<String>("$.operatorReport.id"))
        assertNotEquals(null, response.read<Any?>("$.operatorReport.checkedAt"))
        assertEquals(null, response.read<Any?>("$.operatorReport.current")) // past its draft
        val row =
            c
                .query(
                    "SELECT checked_by::text AS u, generated_by::text AS g, checked_at FROM payroll_operator_report WHERE id = ?::uuid",
                    id,
                ).single()
        assertEquals(row["g"], row["u"])
        assertTrue(row["checked_at"] != null)
        assertEquals(
            setOf(row["g"]),
            c
                .query("SELECT user_id::text AS u FROM payroll_run_maker WHERE run_id = ?::uuid AND source = 'OPERATOR_REPORT'", run)
                .map {
                    it["u"]
                }.toSet(),
        )
        assertEquals(setOf(c.userOf(c.hr)), c.cardMakers(run))
        val event =
            c
                .query(
                    "SELECT after ->> 'operatorReport' AS n FROM audit_event WHERE tenant_id = '${c.tenant}' " +
                        "AND action = 'payroll_run.submit' " +
                        "AND entity_id = ?::uuid",
                    run,
                ).single()
        assertEquals(made.read<String>("$.number"), event["n"])
    }

    @Test
    fun `TC-PRL-092-10 the submission without the check`() {
        val c = Company()
        val (run, files) = draft(c)
        c.saveAllCards(run)
        val id = c.generate(run).andExpect(status().isCreated).read<String>("$.id")

        fun refused(
            body: String?,
            reason: String,
        ) = c
            .submit(
                run,
                body = body,
            ).expectError(422, "PRL_OPERATOR_REPORT_NOT_CHECKED")
            .andExpect(jsonPath("$.params.reason").value(reason))
        refused(null, "NO_REPORT")
        refused(body(id, checked = false), "NOT_CONFIRMED")
        refused(body(id, checked = null), "NOT_CONFIRMED")
        refused(body(null), "NO_REPORT")
        // a report another preparer generated is not the submitter's check: hr2 generates the latest revision, hr names it
        val theirs = c.generate(run, c.hr2).andExpect(status().isCreated).read<String>("$.id")
        refused(body(theirs), "OTHER_AUTHOR")
        // a body that is not an object, or with a field of another type, is a malformed request
        c.submit(run, body = """{"operatorReportId":"not-a-uuid","checked":true}""").expectError(400, "VALIDATION_FAILED")
        c.submit(run, body = """{"checked":"yes"}""").expectError(400, "VALIDATION_FAILED")
        c.submit(run, body = """{"checked":true,"other":1}""").expectError(400, "VALIDATION_FAILED")
        assertEquals("BORRADOR", c.one("SELECT status FROM payroll_run WHERE id = '$run'"))
        assertEquals(0, c.count("SELECT count(*) FROM payroll_operator_report WHERE checked_by IS NOT NULL"))
        assertEquals(3, files.size)
    }

    @Test
    fun `TC-PRL-092-11 the submission with a stale report`() {
        val c = Company()
        val (run, files, period) = draft(c)
        c.saveAllCards(run)
        val first = c.generate(run).andExpect(status().isCreated).read<String>("$.id")

        fun stale(
            report: String,
            reason: String,
        ) = c
            .submit(
                run,
                body = body(report),
            ).expectError(409, "PRL_OPERATOR_REPORT_STALE")
            .andExpect(jsonPath("$.params.reason").value(reason))
        // (a) a change of a line, the cards saved again: the report's stamp moved
        c.entry(period, files[0], 30_000).andExpect(status().isCreated)
        c.recompute(run)
        c.saveAllCards(run)
        stale(first, "CHANGED")
        // (b) a second revision by another preparer supersedes it
        val mine = c.generate(run).andExpect(status().isCreated).read<String>("$.id")
        val theirs = c.generate(run, c.hr2).andExpect(status().isCreated).read<String>("$.id")
        stale(mine, "SUPERSEDED")
        // a report of another run, or one that does not exist, is superseded too
        stale(
            java.util.UUID
                .randomUUID()
                .toString(),
            "SUPERSEDED",
        )
        // (c) the run returned after its submission and sent again with the report it was checked with
        val again = c.generate(run).andExpect(status().isCreated).read<String>("$.id")
        assertNotEquals(theirs, again)
        c.submit(run, body = body(again)).andExpect(status().isOk)
        c.reviewer.post("$runs/$run/reject", """{"reason":"Revisar"}""", c.ifMatch(run)).andExpect(status().isOk)
        stale(again, "ALREADY_CHECKED")
        // a new generation clears it: the same figures, a new revision
        val next = c.generate(run).andExpect(status().isCreated)
        assertEquals(5, next.read<Int>("$.revision"))
        c.submit(run, body = body(next.read<String>("$.id"))).andExpect(status().isOk)
        assertEquals(2, c.count("SELECT count(*) FROM payroll_operator_report WHERE checked_by IS NOT NULL"))
    }

    @Test
    fun `TC-PRL-092-12 the order of the gate`() {
        val c = Company()
        val (run, files, period) = draft(c)
        c.saveAllCards(run)
        val id = c.generate(run).andExpect(status().isCreated).read<String>("$.id")
        c.entry(period, files[1], 30_000).andExpect(status().isCreated)
        c.recompute(run) // the card of G-2 and the report are stale
        c.submit(run, body = body(id)).expectError(409, "PRL_CARDS_UNSAVED").andExpect(jsonPath("$.params.employees[0]").value("G-2"))
    }

    @Test
    fun `TC-PRL-092-15 a card or a report after the submission is refused`() {
        val c = Company()
        val (run, files) = draft(c)
        c.submit(run).andExpect(status().isOk)
        c.saveCard(run, files[0], c.hr2).expectError(409, "PRL_RUN_STATUS_INVALID")
        c.generate(run, c.hr2).expectError(409, "PRL_RUN_STATUS_INVALID")
        assertEquals(setOf(c.userOf(c.hr)), c.cardMakers(run)) // the refused saver and generator joined nothing
    }

    @Test
    fun `TC-PRL-092-16 a run returned and sent again takes a new report, whose generator is a maker`() {
        val c = Company()
        val (run, _, period) = draft(c)
        c.submit(run).andExpect(status().isOk)
        val first = c.one("SELECT id FROM payroll_operator_report WHERE run_id = '$run'")!!
        c.reviewer.post("$runs/$run/reject", """{"reason":"Revisar"}""", c.ifMatch(run)).andExpect(status().isOk)
        // nothing changed: the first report keeps its check, so it is not accepted again; a new revision of the same figures is
        c
            .submit(
                run,
                body = body(first),
            ).expectError(409, "PRL_OPERATOR_REPORT_STALE")
            .andExpect(jsonPath("$.params.reason").value("ALREADY_CHECKED"))
        c.submit(run, c.hr2).andExpect(status().isOk) // another preparer sends it: their report, their cards
        assertEquals(2, c.count("SELECT count(*) FROM payroll_operator_report"))
        assertEquals(
            setOf(c.userOf(c.hr), c.userOf(c.hr2)),
            c
                .query("SELECT user_id::text AS u FROM payroll_run_maker WHERE run_id = ?::uuid AND source = 'OPERATOR_REPORT'", run)
                .map {
                    it["u"]
                }.toSet(),
        )
        c.reviewer.post("$runs/$run/reject", """{"reason":"Revisar"}""", c.ifMatch(run)).andExpect(status().isOk)
        // a change after the return: the cards and the report are stale until saved and generated again
        c.entry(period, c.one("SELECT id FROM payroll_employee WHERE employee_code = 'G-1'")!!, 30_000).andExpect(status().isCreated)
        c.recompute(run)
        c.submit(run, body = null).expectError(409, "PRL_CARDS_UNSAVED")
        c.saveAllCards(run)
        val stale = c.one("SELECT id FROM payroll_operator_report WHERE run_id = '$run' ORDER BY revision DESC LIMIT 1")!!
        c.submit(run, body = body(stale)).expectError(409, "PRL_OPERATOR_REPORT_STALE")
        c.submit(run).andExpect(status().isOk)
    }

    // ---- UC-PRL-093 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-093-05 the readout is not a refusal`() {
        val c = Company()
        val (run) = draft(c)
        val readout = c.hr.get("$runs/$run").andExpect(status().isOk)
        assertTrue(readout.read<List<Any>>("$.dimensionBalance").isNotEmpty())
        c.submit(run).andExpect(status().isOk) // whether or not every tuple nets, the submission is not refused for it
    }
}
