package com.bbacore.partners.cli

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * UC-CLI-029, UC-CLI-030 and UC-CLI-033 (V270 build, track T-AR slice A1; ADR-0017 amendment 21): a version submitted, approved or sent
 * back through its one-step round. The creator submits, another holder of `store_credit_matrix.approve` decides (BR-APR-002).
 */
class StoreCreditMatrixRoundApiTest : StoreCreditMatrixTestBase() {
    private fun Company.emptyDraft(who: Person): String {
        val id = draft(who)
        owner("DELETE FROM store_credit_matrix_range WHERE matrix_id = '$id'")
        return id
    }

    // ---- UC-CLI-029 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-CLI-029-02 submit opens a round of one step and freezes the ranges`() {
        val c = Company()
        val u = c.person(*preparer)
        val id = c.draft(u)
        val answer = c.act(u, id, "submit").ok()
        assertEquals("EN_APROBACION", answer.read<String>("$.status"))
        assertEquals(1, answer.read<Int>("$.rounds.length()"))
        assertEquals("OPEN", answer.read<String>("$.rounds[0].status"))
        assertEquals(1, answer.read<Int>("$.rounds[0].stepCount"))
        assertEquals(u.id.toString(), answer.read<String>("$.rounds[0].submittedBy"))
        assertEquals(1, c.events("store_credit_matrix.submit").size)
        c
            .put(
                u,
                id,
                ranges(Triple(100, 4, 2)),
            ).andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("CLI_MATRIX_STATUS_INVALID"))
    }

    @Test
    fun `TC-CLI-029-03 refusals of the submission`() {
        val c = Company()
        val u = c.person(*preparer)
        val v = c.person(*preparer)
        val empty = c.emptyDraft(u)
        c.act(v, empty, "submit").andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("CLI_MATRIX_NOT_DRAFT_CREATOR"))
        c
            .act(
                u,
                empty,
                "submit",
            ).andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("CLI_MATRIX_RANGES_INVALID"))
            .andExpect(jsonPath("$.params.row").value(0))
            .andExpect(jsonPath("$.params.reason").value("EMPTY"))
        assertNotNull(c.attempt("UPDATE store_credit_matrix SET status = 'EN_APROBACION', version = version + 1 WHERE id = '$empty'"))
        c.put(u, empty, ranges(Triple(100, 4, 2))).ok()
        c.submitted(u, empty)
        c
            .act(u, empty, "submit")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("CLI_MATRIX_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("EN_APROBACION"))
    }

    @Test
    fun `TC-CLI-029-04 resubmission after a rejection opens a second round`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val id = c.submitted(u, c.draft(u))
        c.act(a, id, "reject", "{\"reason\":\"Revisar los rangos\"}").ok()
        c.put(u, id, ranges(Triple(100, 4, 2))).ok()
        val again = c.act(u, id, "submit").ok()
        assertEquals(2, again.read<Int>("$.rounds.length()"))
        val rounds = again.read<List<Map<String, Any?>>>("$.rounds").associateBy { (it["number"] as Number).toInt() }
        assertEquals("REJECTED", rounds.getValue(1)["status"])
        assertEquals("Revisar los rangos", rounds.getValue(1)["reason"])
        assertEquals("OPEN", rounds.getValue(2)["status"])
    }

    @Test
    fun `TC-CLI-029-05 concurrency, permission and tenant`() {
        val c = Company()
        val u = c.person(*preparer)
        val id = c.draft(u)
        c.act(u, id, "submit", version = 99).andExpect(status().isPreconditionFailed)
        c.act(u, id, "submit", version = null).andExpect(status().isPreconditionRequired)
        c.act(c.person(*approver), id, "submit").andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
        Company()
            .person(*preparer)
            .client
            .post("$path/$id/submit", null, mapOf("If-Match" to "\"1\""))
            .andExpect(status().isNotFound)
    }

    // ---- UC-CLI-030 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-CLI-030-02 the submitter never decides, ADMIN included (BR-APR-002)`() {
        val c = Company()
        val u = c.person(*preparer, "store_credit_matrix.approve")
        val id = c.submitted(u, c.draft(u))
        c
            .act(u, id, "approve")
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("APR_SEGREGATION_OF_DUTIES"))
            .andExpect(jsonPath("$.params.step").value("APPROVE"))
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        assertEquals("EN_APROBACION", c.status(id))
    }

    @Test
    fun `TC-CLI-030-03 the first approval and a replacement`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val first = c.submitted(u, c.draft(u))
        val approved = c.act(a, first, "approve").ok()
        assertEquals("APROBADA", approved.read<String>("$.status"))
        assertTrue(approved.read<Boolean>("$.inForce"))
        assertEquals("APPROVED", approved.read<String>("$.rounds[0].status"))
        assertEquals(1, approved.read<Int>("$.rounds[0].stepCount"))

        val second = c.draft(u)
        c.put(u, second, ranges(Triple(70_000, 5, 3))).ok()
        c.submitted(u, second)
        val replaced = c.act(a, second, "approve").ok()
        assertEquals("APROBADA", replaced.read<String>("$.status"))
        assertEquals("REEMPLAZADA", c.status(first))
        assertNotNull(c.row(first, "superseded_at")["superseded_at"])
        assertEquals(second, a.client.get(path).read<String>("$.inForce.id"))
        val event = c.events("store_credit_matrix.approve").last()
        assertTrue(event.after!!.contains("\"replaced\": 1"), event.after)
        assertEquals(a.id, event.actorId)
    }

    @Test
    fun `TC-CLI-030-04 approval refused out of a version in approval`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val draft = c.draft(u)
        c
            .act(a, draft, "approve")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("CLI_MATRIX_STATUS_INVALID"))
            .andExpect(jsonPath("$.params.status").value("BORRADOR"))
        c.act(u, draft, "discard").ok()
        c.act(a, draft, "approve").andExpect(status().isConflict).andExpect(jsonPath("$.params.status").value("DESCARTADA"))
        val approved = c.inForce(u, a)
        c.act(a, approved, "approve").andExpect(status().isConflict).andExpect(jsonPath("$.params.status").value("APROBADA"))
    }

    @Test
    fun `TC-CLI-030-05 concurrency, permission and tenant`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val id = c.submitted(u, c.draft(u))
        c.act(a, id, "approve", version = 99).andExpect(status().isPreconditionFailed)
        c.act(a, id, "approve", version = null).andExpect(status().isPreconditionRequired)
        c.act(c.person(*preparer), id, "approve").andExpect(status().isForbidden).andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
        Company()
            .person(*approver)
            .client
            .post("$path/$id/approve", null, mapOf("If-Match" to "\"2\""))
            .andExpect(status().isNotFound)
    }

    // ---- UC-CLI-033 ---------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-CLI-033-01 reject, and the creator resubmits`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val id = c.submitted(u, c.draft(u))
        c.act(a, id, "reject", "{}").andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        c
            .act(
                a,
                id,
                "reject",
                "{\"reason\":\"abc\"}",
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
        val rejected = c.act(a, id, "reject", "{\"reason\":\"Revisar los rangos\"}").ok()
        assertEquals("BORRADOR", rejected.read<String>("$.status"))
        assertEquals("REJECTED", rejected.read<String>("$.rounds[0].status"))
        assertEquals("Revisar los rangos", rejected.read<String>("$.rounds[0].reason"))
        val event = c.events("store_credit_matrix.reject").single()
        assertTrue(event.after!!.contains("Revisar los rangos"), event.after)
        c.put(u, id, ranges(Triple(100, 4, 2))).ok()
        val again = c.act(u, id, "submit").ok()
        assertEquals("OPEN", again.read<List<Map<String, Any?>>>("$.rounds").single { it["number"] == 2 }["status"])
        assertNull(rejected.read<Any?>("$.discardedAt"))
    }

    @Test
    fun `TC-CLI-033-02 refusals of the rejection`() {
        val c = Company()
        val u = c.person(*preparer, "store_credit_matrix.approve")
        val a = c.person(*approver)
        val id = c.submitted(u, c.draft(u))
        val reason = "{\"reason\":\"Revisar los rangos\"}"
        c
            .act(
                u,
                id,
                "reject",
                reason,
            ).andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("APR_SEGREGATION_OF_DUTIES"))
            .andExpect(jsonPath("$.params.step").value("REJECT"))
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        c
            .act(
                c.person(*preparer),
                id,
                "reject",
                reason,
            ).andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
        c.act(a, id, "reject", reason, version = 99).andExpect(status().isPreconditionFailed)
        c.act(a, id, "reject", reason, version = null).andExpect(status().isPreconditionRequired)
        Company()
            .person(*approver)
            .client
            .post("$path/$id/reject", reason, mapOf("If-Match" to "\"2\""))
            .andExpect(status().isNotFound)
        c.act(a, id, "reject", reason).ok()
        // Back in draft: a draft is not rejected.
        c.act(a, id, "reject", reason).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("CLI_MATRIX_STATUS_INVALID"))
    }
}
