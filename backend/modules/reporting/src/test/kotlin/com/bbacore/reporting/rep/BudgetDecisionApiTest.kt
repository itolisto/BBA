package com.bbacore.reporting.rep

import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-REP-014 (submit), UC-REP-015 (approve) and UC-REP-024 (reject) through the API, the engine's subject `BUDGET` (ADR-0017,
 * amendment 7); with them UC-REP-004's line `BUDGET_APPROVAL` and UC-REP-006's open `BUDGET` rounds (slice 18c).
 */
class BudgetDecisionApiTest : BudgetApiBase() {
    private val preparer = arrayOf("budget.read", "budget.prepare")
    private val approver = arrayOf("budget.read", "budget.approve")

    private fun TestClient.decide(
        id: UUID,
        action: String,
        version: Long?,
        body: String? = null,
    ): ResultActions = post("$PATH/$id/$action", body, version?.let { mapOf("If-Match" to etag(it)) } ?: emptyMap())

    private fun Company.submitted(
        who: Person,
        id: UUID,
    ): ResultActions = who.client.decide(id, "submit", version(id))

    private fun Company.approved(
        who: Person,
        id: UUID,
    ): ResultActions = who.client.decide(id, "approve", version(id))

    private fun Company.rejected(
        who: Person,
        id: UUID,
        reason: String? = "Revisar los gastos de personal",
    ): ResultActions = who.client.decide(id, "reject", version(id), reason?.let { "{\"reason\":\"$it\"}" } ?: "{}")

    private fun Company.status(id: UUID): String = row(id, "status")["status"] as String

    /** A line of [code] whose twelve months are 1 000 each but [month], which carries [amount] (the last month gives the rest). */
    private fun Company.changed(
        code: String,
        month: Int,
        amount: Long,
    ): String {
        val months = MutableList(12) { 1_000L }
        months[month - 1] = amount
        months[11] -= amount - 1_000
        return line(code, 12_000, months)
    }

    private fun Company.putLines(
        who: Person,
        id: UUID,
        vararg lines: String,
    ) = who.client.put(linesPath(id), lines.joinToString(prefix = "{\"lines\":[", postfix = "]}"), etag(version(id))).ok()

    // ---- UC-REP-014 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-REP-014-01 submit`() {
        val c = Company()
        val u = c.person(*preparer)
        val id = c.draft(u, SALES to 12_000)

        val answer = c.submitted(u, id).ok()
        assertEquals("EN_APROBACION", answer.read<String>("$.status"))
        assertEquals("\"${c.version(id)}\"", answer.andReturn().response.getHeader("ETag"))
        assertEquals(listOf(1), answer.read<List<Int>>("$.rounds[*].number"))
        assertEquals("OPEN", answer.read<String>("$.rounds[0].status"))
        assertEquals(1, answer.read<Int>("$.rounds[0].stepCount"))
        assertEquals(u.id.toString(), answer.read<String>("$.rounds[0].submittedBy"))
        assertNull(answer.read<Any?>("$.rounds[0].closedBy"))
        assertEquals(answer.read<String>("$.rounds[0].id"), c.row(id, "current_round_id")["current_round_id"].toString())
        val event = auditEvents(c.tenant, "budget_version.submit").single()
        assertTrue(event.after!!.contains("\"round\": 1"), event.after)
        u.client
            .put(linesPath(id), "{\"lines\":[${c.line(SALES, 1_200)}]}", etag(c.version(id)))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_STATUS_INVALID"))
    }

    @Test
    fun `TC-REP-014-02 refusals`() {
        val c = Company()
        val u = c.person(*preparer)
        val v = c.person(*preparer)
        val empty = c.draft(u)
        c
            .submitted(v, empty)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_NOT_DRAFT_CREATOR"))
        c
            .submitted(u, empty)
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_EMPTY"))
        c
            .submitted(u, c.pastDraft(u))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_YEAR_INVALID"))
            .andExpect(jsonPath("$.params.year").value(2022))
        val next = c.draft(u, SALES to 1_200, year = YEAR + 1)
        c.submitted(u, next).ok()
        c
            .submitted(u, next)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("EN_APROBACION"))
        // Without budget.prepare (BR-APR-005).
        c
            .submitted(c.person("budget.read", "budget.approve"), empty)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value("budget.prepare"))
    }

    @Test
    fun `TC-REP-014-03 a month closed after the save (BR-REP-018)`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val v1 = c.draft(u, SALARIES to 12_000)
        c.submitted(u, v1).ok()
        c.approved(a, v1).ok()
        val v2 = c.create(u, reason = "Cambio de marzo")
        c.putLines(u, v2, c.changed(SALARIES, 3, 2_000))
        c.closeMonth(3)
        c
            .submitted(u, v2)
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_PAST_MONTH_CHANGED"))
            .andExpect(jsonPath("$.params.accountId").value(c.account(SALARIES).toString()))
            .andExpect(jsonPath("$.params.month").value(3))
        assertEquals("BORRADOR", c.status(v2))
    }

    @Test
    fun `TC-REP-014-04 and TC-REP-024-01 reject and resubmit`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val id = c.draft(u, SALES to 12_000)
        c.submitted(u, id).ok()

        c
            .rejected(a, id, reason = null)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.fieldErrors[0].field").value("reason"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        c
            .rejected(a, id, reason = "Mal")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_SHORT"))
        c
            .rejected(a, id, reason = "x".repeat(501))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_LONG"))
        val rejected = c.rejected(a, id, reason = "Falta el costo").ok()
        assertEquals("BORRADOR", rejected.read<String>("$.status"))
        assertEquals("REJECTED", rejected.read<String>("$.rounds[0].status"))
        assertEquals("Falta el costo", rejected.read<String>("$.rounds[0].reason"))
        assertEquals(a.id.toString(), rejected.read<String>("$.rounds[0].closedBy"))
        assertNotNull(rejected.read<String?>("$.rounds[0].closedAt"))
        assertTrue(auditEvents(c.tenant, "budget_version.reject").single().after!!.contains("Falta el costo"))

        // TC-REP-014-04: the creator corrects it and submits it again in a new round.
        c.save(u, id, SALES to 12_000, COST to 6_000)
        val again = c.submitted(u, id).ok()
        assertEquals(listOf(2, 1), again.read<List<Int>>("$.rounds[*].number"))
        assertEquals(listOf("OPEN", "REJECTED"), again.read<List<String>>("$.rounds[*].status"))
    }

    @Test
    fun `TC-REP-014-05 concurrency and tenant`() {
        val c = Company()
        val u = c.person(*preparer)
        val id = c.draft(u, SALES to 12_000)
        u.client
            .decide(id, "submit", c.version(id) - 1)
            .andExpect(status().isPreconditionFailed)
            .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
        u.client
            .decide(id, "submit", null)
            .andExpect(status().isPreconditionRequired)
            .andExpect(jsonPath("$.code").value("VERSION_REQUIRED"))
        val other = Company()
        val o = other.person(*preparer)
        o.client
            .decide(id, "submit", c.version(id))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
        assertEquals("BORRADOR", c.status(id))
    }

    /** BR-APR-008: the year's list marks the version the session submitted, and the server still refuses it (UC-REP-010). */
    @Test
    fun `TC-REP-010-06 barred marks the version the session submitted and still refuses it`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare", "budget.approve")
        val id = c.draft(u, SALES to 12_000)
        val role = { who: Person ->
            who.client
                .get(PATH, "year" to YEAR.toString())
                .ok()
                .read<List<String?>>("$.items[?(@.id == '$id')].barred.role")
                .singleOrNull()
        }
        assertNull(role(u), "a draft waits for no decision")
        c.submitted(u, id).ok()

        assertEquals("SUBMITTER", role(u))
        assertNull(role(c.person(*approver)), "another approver may decide it")
        assertNull(role(c.person("budget.read", "budget.prepare")), "no approving code: the permission's reason, not this field's")
        c.approved(u, id).andExpect(status().isUnprocessableContent).andExpect(jsonPath("$.code").value("APR_SEGREGATION_OF_DUTIES"))
        c.rejected(u, id).andExpect(status().isUnprocessableContent).andExpect(jsonPath("$.code").value("APR_SEGREGATION_OF_DUTIES"))
        c.approved(c.person(*approver), id).ok()
        assertNull(role(u), "an approved version waits for nothing")
    }

    // ---- UC-REP-015 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-REP-015-02 and TC-REP-024-02 the submitter neither approves nor rejects (BR-APR-002)`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare", "budget.approve")
        val id = c.draft(u, SALES to 12_000)
        c.submitted(u, id).ok()
        c
            .approved(u, id)
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("APR_SEGREGATION_OF_DUTIES"))
            .andExpect(jsonPath("$.params.step").value("APPROVE"))
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        c
            .rejected(u, id)
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("APR_SEGREGATION_OF_DUTIES"))
            .andExpect(jsonPath("$.params.step").value("REJECT"))
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        assertEquals("EN_APROBACION", c.status(id))
        // TC-REP-024-02: a draft is not rejected; a user without budget.approve neither; stale; another company's.
        val a = c.person(*approver)
        val draft = c.draft(u, SALES to 1_200, year = YEAR + 1)
        c
            .rejected(a, draft)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("BORRADOR"))
        c
            .rejected(c.person(*preparer), id)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value("budget.approve"))
        a.client
            .decide(id, "reject", c.version(id) - 1, "{\"reason\":\"Revisar el total\"}")
            .andExpect(status().isPreconditionFailed)
        Company()
            .person(*approver)
            .client
            .decide(id, "reject", c.version(id), "{\"reason\":\"Revisar el total\"}")
            .andExpect(status().isNotFound)
        assertEquals("EN_APROBACION", c.status(id))
    }

    @Test
    fun `TC-REP-015-03 the first approval and a replacement`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val v1 = c.draft(u, SALES to 12_000)
        c.submitted(u, v1).ok()

        val first = c.approved(a, v1).ok()
        assertEquals("APROBADA", first.read<String>("$.status"))
        assertNotNull(first.read<String?>("$.approvedAt"))
        assertEquals("APPROVED", first.read<String>("$.rounds[0].status"))
        assertEquals(1, first.read<Int>("$.rounds[0].stepCount"))
        assertEquals(a.id.toString(), first.read<String>("$.rounds[0].closedBy"))
        assertTrue(auditEvents(c.tenant, "budget_version.approve").single().after!!.contains("\"replaced\": null"))

        val v2 = c.create(u, reason = "Ajuste de ventas")
        c.save(u, v2, SALES to 24_000)
        c.submitted(u, v2).ok()
        val second = c.approved(a, v2).ok()
        assertEquals("APROBADA", second.read<String>("$.status"))
        assertEquals("REEMPLAZADA", c.status(v1))
        assertNotNull(c.row(v1, "superseded_at")["superseded_at"])
        assertTrue(auditEvents(c.tenant, "budget_version.approve").last().after!!.contains("\"replaced\": 1"))
        val list = u.client.get(PATH, "year" to "$YEAR").ok()
        assertEquals(v2.toString(), list.read<String>("$.inForce.id"))
        assertEquals(v1.toString(), list.read<String>("$.original.id"))
    }

    @Test
    fun `TC-REP-015-04 refusals, then the two in approval rejected`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val draft = c.draft(u, SALES to 12_000)
        c
            .approved(a, draft)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("BORRADOR"))
        c.submitted(u, draft).ok()
        c.approved(a, draft).ok()

        // A version of the past year in approval (written as the owner: the application creates only 2023 to 2031).
        val past = c.pastDraft(u)
        c.owner(
            "INSERT INTO budget_line (tenant_id, version_id, account_id, ${(1..12).joinToString { "m%02d".format(it) }}) " +
                "VALUES ('${c.tenant}', '$past', '${c.account(SALES)}', ${List(12) { 100 }.joinToString()})",
        )
        c.submit(past)
        c
            .approved(a, past)
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_YEAR_INVALID"))
            .andExpect(jsonPath("$.params.year").value(2022))

        // A modification whose February closed after its submission.
        val v2 = c.create(u, reason = "Cambio de febrero")
        c.putLines(u, v2, c.changed(SALES, 2, 500))
        c.submitted(u, v2).ok()
        c.closeMonth(2)
        c
            .approved(a, v2)
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_PAST_MONTH_CHANGED"))
            .andExpect(jsonPath("$.params.month").value(2))
        assertEquals("EN_APROBACION", c.status(v2))
        assertEquals("APROBADA", c.status(draft), "the version in force untouched")

        // No year check on a rejection: both go back to their creator.
        c.rejected(a, past).ok()
        c.rejected(a, v2).ok()
        assertEquals("BORRADOR", c.status(past))
        assertEquals("BORRADOR", c.status(v2))
    }

    @Test
    fun `TC-REP-015-05 concurrency, permission and tenant`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val id = c.draft(u, SALES to 12_000)
        c.submitted(u, id).ok()
        a.client
            .decide(id, "approve", c.version(id) - 1)
            .andExpect(status().isPreconditionFailed)
            .andExpect(jsonPath("$.code").value("VERSION_CONFLICT"))
        a.client
            .decide(id, "approve", null)
            .andExpect(status().isPreconditionRequired)
            .andExpect(jsonPath("$.code").value("VERSION_REQUIRED"))
        c
            .approved(c.person(*preparer), id)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value("budget.approve"))
        Company()
            .person(*approver)
            .client
            .decide(id, "approve", c.version(id))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
        assertEquals("EN_APROBACION", c.status(id))
    }

    /**
     * The engine's `BUDGET` breaks as the owner role (ADR-0017, amendment 7), and a version's status tied to its round. The
     * transitions TC-REP-013-07 already breaks (`APROBADA` with its round open, `BORRADOR` with it not rejected, `REEMPLAZADA` with no
     * newer version in force, a round another user submitted) are not repeated; the API's transitions above pass the same guards.
     */
    @Test
    fun `TC-REP-015-06 the status tied to the round, and the engine's BUDGET breaks`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val v1 = c.draft(u, SALES to 12_000)
        val v2 = c.draft(u, SALES to 1_200, year = YEAR + 1)
        val round = c.submit(v1)
        val twoSteps =
            c.attempt(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, step_count) " +
                    "VALUES ('${UUID.randomUUID()}', '${c.tenant}', 'BUDGET', '$v2', 1, now(), 2)",
            )
        assertTrue(twoSteps!!.contains("approval_round_step_count_ck"), twoSteps)
        val validate =
            c.attempt(
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('${c.tenant}', '$round', 'VALIDATE', '${a.id}', now())",
            )
        assertTrue(validate!!.contains("has no validation"), validate)
        val withdraw =
            c.attempt(
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('${c.tenant}', '$round', 'WITHDRAW', '${u.id}', now())",
            )
        assertTrue(withdraw!!.contains("is not withdrawn"), withdraw)

        // EN_APROBACION naming no round, another version's round, or a round no longer open.
        val noRound = c.attempt("UPDATE budget_version SET status = 'EN_APROBACION', version = version + 1 WHERE id = '$v2'")
        assertTrue(noRound!!.contains("in a new open BUDGET round of its own"), noRound)
        val othersRound =
            c.attempt(
                "UPDATE budget_version SET status = 'EN_APROBACION', current_round_id = '$round', version = version + 1 WHERE id = '$v2'",
            )
        assertTrue(othersRound!!.contains("in a new open BUDGET round of its own"), othersRound)
        val closed = UUID.randomUUID()
        val notOpen =
            c.attempt(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                    "VALUES ('$closed', '${c.tenant}', 'BUDGET', '$v2', 1, now())",
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('${c.tenant}', '$closed', 'SUBMIT', '${u.id}', now())",
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at, reason) " +
                    "VALUES ('${c.tenant}', '$closed', 'REJECT', '${a.id}', now(), 'Rechazada antes')",
                "UPDATE budget_version SET status = 'EN_APROBACION', current_round_id = '$closed', version = version + 1 WHERE id = '$v2'",
            )
        assertTrue(notOpen!!.contains("in a new open BUDGET round of its own"), notOpen)

        // The API's transitions pass: v1's approval through the engine, then a replacement.
        c.approved(a, v1).ok()
        assertEquals("APROBADA", c.status(v1))
    }

    // ---- UC-REP-004 and UC-REP-006 ------------------------------------------------------------------------------------------------

    private fun TestClient.budgetLine(): Pair<Long, Long?>? =
        get("/api/v1/reports/pending")
            .ok()
            .read<List<Map<String, Any?>>>("$.lines")
            .singleOrNull { it["kind"] == "BUDGET_APPROVAL" }
            ?.let { (it["count"] as Number).toLong() to (it["waiting"] as Number?)?.toLong() }

    @Test
    fun `TC-REP-004-15 budget versions to approve (BR-REP-016, BR-APR-002)`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare", "budget.approve")
        val a = c.person(*approver)
        val reader = c.person("budget.read")
        val id = c.draft(u, SALES to 12_000)
        c.submitted(u, id).ok()
        // Another company's version in approval is not counted.
        val other = Company()
        val o = other.person(*preparer)
        other.submitted(o, other.draft(o, SALES to 1_200)).ok()

        assertEquals(0L to 1L, u.client.budgetLine(), "the submitter does not decide")
        assertEquals(1L to 1L, a.client.budgetLine())
        assertNull(reader.client.budgetLine(), "budget.read alone shows no line")
        c
            .approved(u, id)
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        c.approved(a, id).ok()
        assertEquals(0L to 0L, a.client.budgetLine())
    }

    @Test
    fun `TC-REP-006-08 the budget's open rounds`() {
        val c = Company()
        val u = c.person(*preparer)
        val id = c.draft(u, SALES to 12_000)
        c.submitted(u, id).ok()
        val openedAt =
            (
                c.row(id, "(SELECT opened_at FROM approval_round r WHERE r.id = current_round_id) AS at")["at"] as java.sql.Timestamp
            ).toInstant()

        val withRead =
            c
                .person("report.read", "budget.read")
                .client
                .get("/api/v1/reports/controls")
                .ok()
        val rounds = withRead.read<List<Map<String, Any?>>>("$.approvalRounds")
        val budget = rounds.single { it["subject"] == "BUDGET" }
        assertEquals(1, budget["open"])
        assertEquals(openedAt.toString(), budget["oldestOpenedAt"])
        val without =
            c
                .person("report.read")
                .client
                .get("/api/v1/reports/controls")
                .ok()
        assertTrue(without.read<List<String>>("$.approvalRounds[*].subject").none { it == "BUDGET" })
    }
}
