package com.bbacore.association.aso

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath

/**
 * UC-ASO-067 (ask to cancel a lot), 068 (approve) and 076 (reject) (T-ASOC S5 stage B; BR-ASO-027, BR-APR-002, BR-APR-007). The requester
 * neither approves nor rejects, the administrator included: the service refuses it (`APR_SEGREGATION_OF_DUTIES`) and the database does too
 * (UC-ASO-067-10 and 076-10 in `AssociationCollectionsDatabaseTest`).
 */
internal class AssociationLotCancelApiTest : AssociationLotApiBase() {
    private val cancel = AsoPermissions.LOT_CANCEL
    private val approve = AsoPermissions.LOT_APPROVE

    private fun Org.cancelBody(reason: String) = """{"reason":"$reason"}"""

    private fun Org.post(
        id: String,
        path: String,
        body: String,
        by: Person,
        version: Long? = lotVersion(id),
    ) = by.client.post("$lots/$id/$path", body, version?.let { etag(it) } ?: emptyMap())

    // ---- UC-ASO-067 -------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-067-01 a request`() {
        val org = Org()
        val id = org.sent(monthOf(org.live()))
        val version = org.lotVersion(id)
        val answer = org.requestCancel(id, reason = "Mes emitido por error").ok()
        assertEquals("ENVIADO", answer.read<String>("$.status"))
        assertEquals(true, answer.read<Boolean>("$.cancelPending"))
        assertEquals("Mes emitido por error", answer.read<String>("$.cancel.reason"))
        assertEquals(org.canceller.id, answer.read<String>("$.cancel.requestedBy"))
        assertEquals("OPEN", answer.read<String>("$.cancel.status"))
        assertEquals(
            listOf("SUBMIT"),
            answer.read<List<String>>("$.cancel.steps[*].kind"),
            "UX-6: the steps name their actor",
        )
        assertEquals(org.canceller.id, answer.read<String>("$.cancel.steps[0].actor.id"))
        assertNotNull(answer.read<String?>("$.cancel.steps[0].actor.name"))
        assertNotNull(answer.read<String?>("$.history[0].actor.name"))
        assertEquals(version + 1, answer.read<Int>("$.version").toLong())
        val round = org.query("SELECT cancel_round_id FROM association_lot WHERE id = ?::uuid", id).single()["cancel_round_id"]
        assertEquals(
            1L,
            org.count("SELECT count(*) FROM approval_round WHERE id = '$round' AND subject_type = 'ASOC_LOT_CANCEL' AND status = 'OPEN'"),
        )
        val audit = auditEvents(org.tenant, "association_lot.cancel_request").single()
        assertEquals("WARNING", audit.severity)
        assertFalse((audit.after ?: "").contains("Mes emitido por error"))
        val log = org.logs("association_lot.cancel_request").single()
        assertEquals(true, log["flag"])
        assertFalse((log["detail"] as String).contains("Mes emitido por error"))
    }

    @Test
    fun `TC-ASO-067-02 a lot not yet sent`() {
        val org = Org()
        val id = org.issued(monthOf(org.live()))
        val answer = org.requestCancel(id).ok()
        assertEquals("EMITIDO", answer.read<String>("$.status"))
        assertEquals(true, answer.read<Boolean>("$.cancelPending"))
        assertNull(answer.read<Any?>("$.sentReference"))
    }

    @Test
    fun `TC-ASO-067-03 a waiting request blocks the lot`() {
        val org = Org()
        val loan = org.live()
        val month = monthOf(loan)
        val sent = org.sent(month)
        val (_, total) = org.returned(sent)
        org.requestCancel(sent).ok()
        val blocked = jsonPath("$.params.reason").value("CANCEL_PENDING")
        org.send(sent).code(409, "ASO_LOT_STATUS_INVALID").andExpect(blocked)
        org.ask(sent).code(409, "ASO_LOT_STATUS_INVALID").andExpect(blocked)
        org
            .confirm(
                sent,
                org.confirmBody(
                    java.util.UUID
                        .randomUUID()
                        .toString(),
                    total,
                ),
            ).code(409, "ASO_LOT_STATUS_INVALID")
            .andExpect(blocked)
        org.apply(sent, total).code(409, "ASO_LOT_STATUS_INVALID").andExpect(blocked)
        assertEquals(0L, org.count("SELECT count(*) FROM association_loan_payment WHERE kind = 'LOTE'"))
    }

    @Test
    fun `TC-ASO-067-04 not cancellable`() {
        val org = Org()
        val states = org.states()
        for (lot in listOf(states.applied, states.cancelled)) {
            org.requestCancel(lot).code(409, "ASO_LOT_STATUS_INVALID").andExpect(jsonPath("$.params.action").value("CANCEL_REQUEST"))
        }
        org
            .requestCancel(states.waiting)
            .code(409, "ASO_LOT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.action").value("CANCEL_REQUEST"))
            .andExpect(jsonPath("$.params.reason").value("CANCEL_PENDING"))
        // The two with a request waiting (the EMITIDO one has none): the engine holds exactly two rounds, the waiting lot's and the cancelled's.
        assertEquals(2L, org.count("SELECT count(*) FROM approval_round WHERE subject_type = 'ASOC_LOT_CANCEL'"))
    }

    @Test
    fun `TC-ASO-067-05 body and version`() {
        val org = Org()
        val id = org.sent(monthOf(org.live()))
        org.post(id, "cancel", org.cancelBody("Mes emitido por error"), org.canceller, version = null).code(428, "VERSION_REQUIRED")
        org.post(id, "cancel", org.cancelBody("Mes emitido por error"), org.canceller, version = 99).code(412, "VERSION_CONFLICT")
        fieldCode(org.post(id, "cancel", "{}", org.canceller), "reason", "REQUIRED")
        fieldCode(org.post(id, "cancel", org.cancelBody("Mal"), org.canceller), "reason", "TOO_SHORT")
        fieldCode(org.post(id, "cancel", org.cancelBody("x".repeat(301)), org.canceller), "reason", "TOO_LONG")
        fieldCode(org.post(id, "cancel", """{"reason":"uno\ndos tres"}""", org.canceller), "reason", "INVALID_FORMAT")
        fieldCode(org.post(id, "cancel", """{"reason":"Mes emitido por error","foo":1}""", org.canceller), "foo", "UNKNOWN_FIELD")
        assertEquals(0L, org.count("SELECT count(*) FROM approval_round WHERE subject_type = 'ASOC_LOT_CANCEL'"))
        assertFalse(org.lot(id).ok().read<Boolean>("$.cancelPending"))
    }

    @Test
    fun `TC-ASO-067-06 permission, gate and tenant`() {
        val org = Org()
        val id = org.sent(monthOf(org.live()))
        forbidden(org.requestCancel(id, by = org.lotReader), cancel)
        forbidden(org.requestCancel(id, by = org.approver), cancel)
        Org(enabled = false).let { it.requestCancel(id, version = 1).code(409, "ASO_NOT_ENABLED") }
        Org().let { it.requestCancel(id, version = 1).code(404, "RESOURCE_NOT_FOUND") }
        assertFalse(org.lot(id).ok().read<Boolean>("$.cancelPending"))
    }

    // ---- UC-ASO-068 -------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-068-01 the approval`() {
        val org = Org()
        val loans = listOf(org.live(), org.live())
        val month = monthOf(loans[0])
        val id = org.sent(month)
        org.requestCancel(id).ok()
        val version = org.lotVersion(id)
        val answer = org.approveCancel(id).ok()
        assertEquals("ANULADO", answer.read<String>("$.status"))
        assertEquals(org.approver.id, answer.read<String>("$.cancel.cancelledBy"))
        assertEquals("APPROVED", answer.read<String>("$.cancel.status"))
        assertEquals(version + 1, answer.read<Int>("$.version").toLong())
        val audit = auditEvents(org.tenant, "association_lot.cancel_approve").single()
        assertEquals("WARNING", audit.severity)
        assertEquals(true, org.logs("association_lot.cancel_approve").single()["flag"])
        val preview = org.preview(month).ok()
        assertEquals(2, preview.read<Int>("$.rowCount"))
        assertEquals(true, preview.read<Boolean>("$.canIssue"))
        org.issued(month)
    }

    @Test
    fun `TC-ASO-068-02 the requester is barred, the administrator included`() {
        val org = Org()
        val id = org.sent(monthOf(org.live()))
        org.requestCancel(id, by = org.adminLot).ok()
        org
            .approveCancel(id, by = org.adminLot)
            .code(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.step").value("APPROVE"))
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        assertEquals("ENVIADO", org.lotStatus(id))
        assertTrue(org.lot(id).ok().read<Boolean>("$.cancelPending"))
        org.approveCancel(id).ok()
        assertEquals("ANULADO", org.lotStatus(id))
    }

    @Test
    fun `TC-ASO-068-03 no request waiting`() {
        val org = Org()
        val states = org.states()
        for (lot in listOf(states.issued, states.applied, states.cancelled)) {
            org
                .approveCancel(lot)
                .code(409, "ASO_LOT_STATUS_INVALID")
                .andExpect(jsonPath("$.params.action").value("CANCEL_DECIDE"))
                .andExpect(jsonPath("$.params.reason").value("NO_REQUEST"))
        }
        assertEquals("EMITIDO", org.lotStatus(states.issued))
    }

    @Test
    fun `TC-ASO-068-04 version and body`() {
        val org = Org()
        val id = org.sent(monthOf(org.live()))
        org.requestCancel(id).ok()
        org.post(id, "cancel/approve", "{}", org.approver, version = null).code(428, "VERSION_REQUIRED")
        org.post(id, "cancel/approve", "{}", org.approver, version = 99).code(412, "VERSION_CONFLICT")
        fieldCode(org.post(id, "cancel/approve", """{"foo":1}""", org.approver), "foo", "UNKNOWN_FIELD")
        assertEquals("ENVIADO", org.lotStatus(id))
    }

    @Test
    fun `TC-ASO-068-05 permission, gate and tenant`() {
        val org = Org()
        val id = org.sent(monthOf(org.live()))
        org.requestCancel(id).ok()
        forbidden(org.approveCancel(id, by = org.canceller), approve)
        Org(enabled = false).let { it.approveCancel(id, version = 1).code(409, "ASO_NOT_ENABLED") }
        Org().let { it.approveCancel(id, version = 1).code(404, "RESOURCE_NOT_FOUND") }
        assertEquals("ENVIADO", org.lotStatus(id))
    }

    // ---- UC-ASO-076 -------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ASO-076-01 the rejection leaves the lot as it was`() {
        val org = Org()
        val loan = org.live()
        val id = org.sent(monthOf(loan))
        val (returnId, total) = org.returned(id)
        val before =
            org
                .query(
                    "SELECT rows::text AS rows, sent_reference, status, file_id FROM association_lot WHERE id = ?::uuid",
                    id,
                ).single()
        org.requestCancel(id).ok()
        val version = org.lotVersion(id)
        val answer = org.rejectCancel(id, reason = "Se mantiene el lote").ok()
        assertEquals("ENVIADO", answer.read<String>("$.status"))
        assertEquals(false, answer.read<Boolean>("$.cancelPending"))
        assertEquals(version + 1, answer.read<Int>("$.version").toLong())
        assertEquals(
            before,
            org.query("SELECT rows::text AS rows, sent_reference, status, file_id FROM association_lot WHERE id = ?::uuid", id).single(),
        )
        assertEquals(1L, org.count("SELECT count(*) FROM association_lot_return WHERE id = '$returnId'"))
        val audit = auditEvents(org.tenant, "association_lot.cancel_reject").single()
        assertEquals("WARNING", audit.severity)
        assertEquals(true, org.logs("association_lot.cancel_reject").single()["flag"])
        // The lot goes on: it is applied, and a new request would have been possible before.
        org.requestCancel(id).ok()
        org.rejectCancel(id).ok()
        org.apply(id, total).ok()
    }

    @Test
    fun `TC-ASO-076-02 the requester is barred, the administrator included`() {
        val org = Org()
        val id = org.sent(monthOf(org.live()))
        org.requestCancel(id, by = org.adminLot).ok()
        org
            .rejectCancel(id, by = org.adminLot)
            .code(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.step").value("REJECT"))
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        assertTrue(org.lot(id).ok().read<Boolean>("$.cancelPending"))
        org.rejectCancel(id).ok()
        assertFalse(org.lot(id).ok().read<Boolean>("$.cancelPending"))
    }

    @Test
    fun `TC-ASO-076-03 no request waiting`() {
        val org = Org()
        val id = org.sent(monthOf(org.live()))
        org
            .rejectCancel(id)
            .code(409, "ASO_LOT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.action").value("CANCEL_DECIDE"))
            .andExpect(jsonPath("$.params.reason").value("NO_REQUEST"))
    }

    @Test
    fun `TC-ASO-076-04 body and version`() {
        val org = Org()
        val id = org.sent(monthOf(org.live()))
        org.requestCancel(id).ok()
        org.post(id, "cancel/reject", """{"reason":"Se mantiene"}""", org.approver, version = null).code(428, "VERSION_REQUIRED")
        org.post(id, "cancel/reject", """{"reason":"Se mantiene"}""", org.approver, version = 99).code(412, "VERSION_CONFLICT")
        fieldCode(org.post(id, "cancel/reject", "{}", org.approver), "reason", "REQUIRED")
        fieldCode(org.post(id, "cancel/reject", """{"reason":"${"x".repeat(301)}"}""", org.approver), "reason", "TOO_LONG")
        fieldCode(org.post(id, "cancel/reject", """{"reason":"Se mantiene","foo":1}""", org.approver), "foo", "UNKNOWN_FIELD")
        assertTrue(org.lot(id).ok().read<Boolean>("$.cancelPending"))
    }

    @Test
    fun `TC-ASO-076-05 permission, gate and tenant`() {
        val org = Org()
        val id = org.sent(monthOf(org.live()))
        org.requestCancel(id).ok()
        forbidden(org.rejectCancel(id, by = org.canceller), approve)
        Org(enabled = false).let { it.rejectCancel(id, version = 1).code(409, "ASO_NOT_ENABLED") }
        Org().let { it.rejectCancel(id, version = 1).code(404, "RESOURCE_NOT_FOUND") }
        assertTrue(org.lot(id).ok().read<Boolean>("$.cancelPending"))
    }
}
