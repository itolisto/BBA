package com.bbacore.purchasing.pur

import com.bbacore.approval.api.PendingCount
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.purchasing.api.PurchaseOrderApprovals
import com.bbacore.purchasing.api.PurchaseOrderPending
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-PUR-006..009: review, authorisation, rejection and cancellation (BR-PUR-001, BR-PUR-002, BR-APR-002; ADR-0017). */
class PurchaseOrderApprovalApiTest : AbstractApiTest() {
    @Autowired private lateinit var purchaseOrderApprovals: PurchaseOrderApprovals

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private fun company() = PurchasingCompany(clock) { tenant, permissions -> signedIn(tenant, *permissions) }

    /** The purchase-order lines of UC-REP-004 for [person], with `approve_unlimited` when [unlimited] (slice 11a-2). */
    private fun PurchasingCompany.pendingFor(
        person: TestClient,
        unlimited: Boolean,
    ): PurchaseOrderPending = tenantTransaction.execute(tenant) { purchaseOrderApprovals.pending(idOf(person), unlimited) }

    /**
     * `purchasing.api.PurchaseOrderApprovals` (slice 11a-2, for UC-REP-004's purchase-order lines): what it counts for a person is what
     * the review and the authorisation accept from them; the submitter never counts (BR-APR-002), the reviewer does not count the
     * authorisation (BR-PUR-002), and a level-3 order counts only with `purchase_order.approve_unlimited` (BR-PUR-001).
     */
    @Test
    fun `the orders a person may review or authorise are the steps the endpoints accept from them`() {
        val c = company()
        val submitter = signedIn(c.tenant, READ, CREATE, REVIEW, APPROVE, UNLIMITED)
        val reviewer = signedIn(c.tenant, READ, REVIEW, APPROVE, UNLIMITED)
        val approver = c.manager
        val director = c.director
        val one = c.pending(10_000, submitter)
        val three = c.pending(2_500_001, submitter)
        company().pending(10_000)

        assertEquals(PurchaseOrderPending(PendingCount(2, 2), PendingCount(0, 0)), c.pendingFor(reviewer, unlimited = true))
        assertEquals(PurchaseOrderPending(PendingCount(0, 2), PendingCount(0, 0)), c.pendingFor(submitter, unlimited = true))
        assertEquals("SUBMITTER", c.review(one, submitter).expectError(422, "APR_SEGREGATION_OF_DUTIES").read<String>("$.params.role"))
        assertEquals("SUBMITTER", c.review(three, submitter).expectError(422, "APR_SEGREGATION_OF_DUTIES").read<String>("$.params.role"))
        c.review(three, reviewer).andExpect(status().isOk)

        assertEquals(PurchaseOrderPending(PendingCount(1, 1), PendingCount(0, 1)), c.pendingFor(reviewer, unlimited = true))
        assertEquals(PurchaseOrderPending(PendingCount(0, 1), PendingCount(0, 1)), c.pendingFor(submitter, unlimited = true))
        assertEquals(PendingCount(0, 1), c.pendingFor(approver, unlimited = false).authorization, "level 3 without the unlimited code")
        assertEquals(PendingCount(1, 1), c.pendingFor(director, unlimited = true).authorization)
        assertEquals("VALIDATOR", c.approve(three, reviewer).expectError(422, "APR_SEGREGATION_OF_DUTIES").read<String>("$.params.role"))
        assertEquals("SUBMITTER", c.approve(three, submitter).expectError(422, "APR_SEGREGATION_OF_DUTIES").read<String>("$.params.role"))
        assertEquals(UNLIMITED, c.approve(three, approver).expectError(403, "AUTH_FORBIDDEN").read<String>("$.params.permission"))
        c.approve(three, director).andExpect(status().isOk)

        // R3: a level-2 order is one step; it waits for the authorisation while still pending review, so the approver without the
        // unlimited code counts it and authorises it, and the review refuses it.
        val two = c.pending(500_001, submitter)
        assertEquals(PendingCount(1, 1), c.pendingFor(approver, unlimited = false).authorization)
        assertEquals(PurchaseOrderPending(PendingCount(1, 1), PendingCount(1, 1)), c.pendingFor(reviewer, unlimited = true))
        assertEquals(PendingCount(0, 1), c.pendingFor(submitter, unlimited = true).authorization)
        assertEquals(APPROVE, c.review(two, reviewer).expectError(403, "AUTH_FORBIDDEN").read<String>("$.params.permission"))
        c.approve(two, approver).andExpect(status().isOk)
        c.review(one, reviewer).andExpect(status().isOk)
        assertEquals(PurchaseOrderPending(PendingCount(0, 0), PendingCount(0, 0)), c.pendingFor(reviewer, unlimited = true))
        assertEquals(PurchaseOrderPending(PendingCount(0, 0), PendingCount(0, 0)), c.pendingFor(director, unlimited = true))
    }

    /**
     * BR-APR-008: the list marks an order the session holds the step's permission for and segregation bars it from, by the role of
     * BR-APR-002; the server still refuses. The reviewer of a two-step round is barred from its authorisation (VALIDATOR).
     */
    @Test
    fun `TC-PUR-001-10 barred marks what the session may not decide and the server still refuses`() {
        val c = company()
        val submitter = signedIn(c.tenant, READ, CREATE, REVIEW, APPROVE, UNLIMITED)
        val reviewer = signedIn(c.tenant, READ, REVIEW, APPROVE, UNLIMITED)
        val role = {
            by: TestClient,
            id: String,
            ->
            by.get(PATH).read<List<String?>>("$.items[?(@.id == '$id')].barred.role").singleOrNull()
        }

        val one = c.pending(10_000, submitter) // level 1: one step, the review (or the authorisation) approves it
        assertEquals("SUBMITTER", role(submitter, one))
        assertNull(role(reviewer, one))
        assertNull(role(c.reviewer, one), "it holds the review's code: it may decide it")
        assertNull(role(signedIn(c.tenant, READ), one), "no permission for the step: the permission's reason, not this field's")
        c.review(one, submitter).expectError(422, "APR_SEGREGATION_OF_DUTIES")

        val three = c.pending(2_500_001, submitter) // level 3: validated by the review, authorised by `approve_unlimited`
        c.review(three, reviewer).andExpect(status().isOk)
        assertEquals("SUBMITTER", role(submitter, three))
        assertEquals("VALIDATOR", role(reviewer, three), "the reviewer never authorises it (BR-PUR-002)")
        assertNull(role(c.manager, three), "the approver lacks `approve_unlimited`, so the mark is the permission's reason")
        assertNull(role(c.director, three))
        assertEquals("VALIDATOR", c.approve(three, reviewer).expectError(422, "APR_SEGREGATION_OF_DUTIES").read<String>("$.params.role"))
        assertEquals("SUBMITTER", c.approve(three, submitter).expectError(422, "APR_SEGREGATION_OF_DUTIES").read<String>("$.params.role"))
        // The answer of one order carries the same mark.
        assertEquals("VALIDATOR", reviewer.get("$PATH/$three").read<String>("$.barred.role"))
        c.approve(three, c.director).andExpect(status().isOk)
        assertNull(role(reviewer, three), "a decided order waits for nothing")
    }

    // ---- UC-PUR-006 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PUR-006-02 level 1, the review approves`() {
        val c = company()
        val id = c.pending(500_000)
        val reviewed = c.review(id).andExpect(status().isOk)
        assertEquals("APROBADA", reviewed.read<String>("$.status"))
        assertEquals(3, reviewed.read<Int>("$.version"))
        assertEquals("APPROVED", reviewed.read<String>("$.round.status"))
        assertEquals(c.idOf(c.reviewer).toString(), reviewed.read<String>("$.round.closedBy"))
        assertEquals("APPROVED", c.roundOf(id)["status"])
        assertEquals(listOf("SUBMIT", "APPROVE"), c.steps(id))
        val event = auditEvents(c.tenant, "purchase_order.review").single()
        assertTrue(checkNotNull(event.after).contains("\"approvalLevel\": 1") && event.after!!.contains("\"status\": \"APROBADA\""))
    }

    @Test
    fun `TC-PUR-006-03 level 3, the review validates`() {
        val c = company()
        listOf(2_500_001L).forEach { total ->
            val id = c.pending(total)
            val reviewed = c.review(id).andExpect(status().isOk)
            assertEquals("PENDIENTE_AUTORIZACION", reviewed.read<String>("$.status"))
            assertEquals(c.idOf(c.reviewer).toString(), reviewed.read<String>("$.round.validatedBy"))
            assertEquals("OPEN", c.roundOf(id)["status"])
            assertEquals(listOf("SUBMIT", "VALIDATE"), c.steps(id))
        }
        assertTrue(
            auditEvents(c.tenant, "purchase_order.review").all {
                checkNotNull(it.after).contains("\"status\": \"PENDIENTE_AUTORIZACION\"")
            },
        )
    }

    @Test
    fun `TC-PUR-006-04 submitter cannot review`() {
        val c = company()
        val byAdmin = c.pending(10_000, c.admin)
        val one = c.review(byAdmin, c.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals("SUBMITTER", one.read<String>("$.params.role"))
        assertEquals("APPROVE", one.read<String>("$.params.step"))
        val both = signedIn(c.tenant, READ, CREATE, REVIEW)
        val own = c.pending(2_500_001, both)
        val two = c.review(own, both).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals("SUBMITTER", two.read<String>("$.params.role"))
        assertEquals("VALIDATE", two.read<String>("$.params.step"))
        assertEquals(listOf("SUBMIT"), c.steps(byAdmin))
        assertEquals(listOf("SUBMIT"), c.steps(own))
        assertEquals("PENDIENTE_REVISION", c.status(own))
    }

    @Test
    fun `TC-PUR-006-05 wrong status, supplier not active`() {
        val c = company()
        val draft = c.draft()
        assertEquals("BORRADOR", c.review(draft).expectError(409, "PUR_ORDER_STATUS_INVALID").read<String>("$.params.status"))
        val authorising = c.reviewed()
        assertEquals(
            "PENDIENTE_AUTORIZACION",
            c.review(authorising).expectError(409, "PUR_ORDER_STATUS_INVALID").read<String>("$.params.status"),
        )
        val pending = c.pending()
        c.stopSupplier(c.supplier, "BLOQUEADO")
        assertEquals("BLOQUEADO", c.review(pending).expectError(422, "PUR_SUPPLIER_NOT_ACTIVE").read<String>("$.params.status"))
        assertEquals(listOf("SUBMIT"), c.steps(pending))
    }

    /** R3: a level-2 order's single step is the authorisation's; the review refuses it and changes nothing. */
    @Test
    fun `TC-PUR-006-07 level 2 is the authorisation's`() {
        val c = company()
        val id = c.pending(2_500_000)
        val both = signedIn(c.tenant, READ, REVIEW)
        listOf(c.reviewer, both).forEach { by ->
            assertEquals(APPROVE, c.review(id, by).expectError(403, "AUTH_FORBIDDEN").read<String>("$.params.permission"))
        }
        assertEquals(listOf("SUBMIT"), c.steps(id))
        assertEquals("PENDIENTE_REVISION", c.status(id))
        assertEquals(0, auditEvents(c.tenant, "purchase_order.review").size)
    }

    @Test
    fun `TC-PUR-006-06 stale version, not found, no permission`() {
        val a = company()
        val b = company()
        val id = a.pending()
        a.reviewer.post("$PATH/$id/review", null, ifMatch(0)).expectError(412, "VERSION_CONFLICT")
        a.reviewer.post("$PATH/$id/review").expectError(428, "VERSION_REQUIRED")
        b.reviewer.post("$PATH/$id/review", null, ifMatch(2)).expectError(404, "RESOURCE_NOT_FOUND")
        val refused = a.review(id, a.manager).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(REVIEW, refused.read<String>("$.params.permission"))
        assertEquals("PENDIENTE_REVISION", a.status(id))
    }

    // ---- UC-PUR-007 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PUR-007-03 authorised at level 2 in one step`() {
        val c = company()
        val id = c.pending(1_000_000)
        val approved = c.approve(id).andExpect(status().isOk)
        assertEquals("APROBADA", approved.read<String>("$.status"))
        assertEquals(3, approved.read<Int>("$.version"))
        assertEquals("APPROVED", approved.read<String>("$.rounds[0].status"))
        assertEquals(1, approved.read<Int>("$.rounds[0].stepCount"))
        assertNotNull(approved.read<String>("$.rounds[0].closedAt"))
        assertEquals(
            listOf(c.idOf(c.buyer), c.idOf(c.manager)).map { it.toString() },
            approved.read<List<String>>("$.rounds[0].steps[*].actor.id"),
        )
        assertEquals(listOf("SUBMIT", "APPROVE"), c.steps(id))
        val event = auditEvents(c.tenant, "purchase_order.approve").single()
        val after = checkNotNull(event.after)
        assertTrue(after.contains("\"total\": 1000000") && after.contains("\"approvalLevel\": 2") && after.contains("\"stepCount\": 1"))
        // A level-1 order is approved by the authorisation too, as the review's alternative (R3).
        val one = c.pending(10_000)
        assertEquals("APROBADA", c.approve(one).andExpect(status().isOk).read<String>("$.status"))
        assertEquals(listOf("SUBMIT", "APPROVE"), c.steps(one))
        val own = c.pending(10_000, c.admin)
        assertEquals("SUBMITTER", c.approve(own, c.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES").read<String>("$.params.role"))
    }

    @Test
    fun `TC-PUR-007-04 level-3 permission`() {
        val c = company()
        val id = c.reviewed(2_500_001)
        val refused = c.approve(id).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(UNLIMITED, refused.read<String>("$.params.permission"))
        assertEquals("OPEN", c.roundOf(id)["status"])
        assertEquals(listOf("SUBMIT", "VALIDATE"), c.steps(id))
        assertEquals("APROBADA", c.approve(id, c.director).andExpect(status().isOk).read<String>("$.status"))
    }

    @Test
    fun `TC-PUR-007-05 three people`() {
        val c = company()
        val a = signedIn(c.tenant, READ, CREATE, APPROVE, UNLIMITED)
        val b = signedIn(c.tenant, READ, REVIEW, APPROVE, UNLIMITED)
        val id = c.reviewed(2_500_001, submitter = a, by = b)
        assertEquals("SUBMITTER", c.approve(id, a).expectError(422, "APR_SEGREGATION_OF_DUTIES").read<String>("$.params.role"))
        val validator = c.approve(id, b).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals("VALIDATOR", validator.read<String>("$.params.role"))
        assertEquals("APPROVE", validator.read<String>("$.params.step"))
        val byAdmin = c.reviewed(2_500_001, submitter = c.admin)
        assertEquals("SUBMITTER", c.approve(byAdmin, c.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES").read<String>("$.params.role"))
        assertEquals("PENDIENTE_AUTORIZACION", c.status(id))
    }

    @Test
    fun `TC-PUR-007-06 wrong status, supplier not active`() {
        val c = company()
        // A two-step round is not authorised before its review.
        val pending = c.pending(2_500_001)
        assertEquals(
            "PENDIENTE_REVISION",
            c.approve(pending, c.director).expectError(409, "PUR_ORDER_STATUS_INVALID").read<String>("$.params.status"),
        )
        val approved = c.approved()
        assertEquals("APROBADA", c.approve(approved).expectError(409, "PUR_ORDER_STATUS_INVALID").read<String>("$.params.status"))
        val authorising = c.reviewed()
        c.stopSupplier(c.supplier, "INACTIVO")
        assertEquals(
            "INACTIVO",
            c.approve(authorising, c.director).expectError(422, "PUR_SUPPLIER_NOT_ACTIVE").read<String>("$.params.status"),
        )
        assertEquals("PENDIENTE_AUTORIZACION", c.status(authorising))
    }

    @Test
    fun `TC-PUR-007-07 stale version, not found, no permission`() {
        val a = company()
        val b = company()
        val id = a.reviewed()
        a.manager.post("$PATH/$id/approve", null, ifMatch(0)).expectError(412, "VERSION_CONFLICT")
        a.manager.post("$PATH/$id/approve").expectError(428, "VERSION_REQUIRED")
        b.manager.post("$PATH/$id/approve", null, ifMatch(3)).expectError(404, "RESOURCE_NOT_FOUND")
        val refused = a.approve(id, a.reviewer).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(APPROVE, refused.read<String>("$.params.permission"))
        assertEquals("PENDIENTE_AUTORIZACION", a.status(id))
    }

    @Test
    fun `TC-PUR-007-08 the database keeps the steps and the status`() {
        val c = company()
        val t = c.tenant
        val twoStep = c.pending(2_500_001)
        val oneStep = c.pending(10_000)
        val reviewed = c.reviewed(2_500_001)
        val approved = c.reviewed(2_500_001).also { c.approve(it, c.director).andExpect(status().isOk) }

        fun step(
            order: String,
            kind: String,
            actor: Any = UUID.randomUUID(),
        ) = "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
            "VALUES ('$t', '${c.roundOf(order)["id"]}', '$kind', '$actor', now())"
        assertEquals("23514", c.ownerState(step(twoStep, "APPROVE")), "a two-step round is approved after its validation")
        assertEquals("23514", c.ownerState(step(oneStep, "VALIDATE")), "a one-step round has no validation")
        assertEquals("23514", c.ownerState(step(reviewed, "APPROVE", c.idOf(c.reviewer))), "the validator cannot approve")
        assertEquals(
            "23514",
            c.ownerState("UPDATE purchase_order SET status = 'APROBADA', version = version + 1 WHERE id = '$twoStep'"),
            "APROBADA while the round is open",
        )
        // The round of a one-step order approved by its step, then the order set to RECHAZADA in the same transaction.
        assertEquals(
            "23514",
            c.ownerState(
                step(oneStep, "APPROVE"),
                "UPDATE purchase_order SET status = 'RECHAZADA', version = version + 1 WHERE id = '$oneStep'",
            ),
            "RECHAZADA while the round is approved",
        )
        assertEquals(
            "23514",
            c.ownerState("UPDATE purchase_order SET status = 'PENDIENTE_AUTORIZACION', version = version + 1 WHERE id = '$approved'"),
            "an approved order back to authorisation",
        )
        assertEquals(
            "23514",
            c.ownerState(
                "INSERT INTO approval_round (tenant_id, subject_type, subject_id, number, opened_at, step_count) " +
                    "VALUES ('$t', 'SUPPLIER', '${UUID.randomUUID()}', 1, now(), 1)",
            ),
            "a supplier round is never one-step",
        )
        assertEquals(
            "23514",
            c.ownerState("UPDATE approval_round SET step_count = 1 WHERE id = '${c.roundOf(twoStep)["id"]}'"),
            "a round's step count never changes",
        )
        val cancelled = c.draft().also { c.cancel(it, c.buyer).andExpect(status().isOk) }
        assertEquals(
            "23514",
            c.ownerState("UPDATE purchase_order SET cancel_reason = 'Otro motivo', version = version + 1 WHERE id = '$cancelled'"),
            "a cancellation is never rewritten",
        )
        assertEquals("PENDIENTE_REVISION", c.status(oneStep))
        assertEquals("OPEN", c.roundOf(oneStep)["status"])
        // The application cannot name a round's count at all (ADR-0017, amendment 2): no grant on the column.
        val denied =
            com.bbacore.testsupport.PostgresTestContainer.appConnection().use { connection ->
                connection.autoCommit = false
                try {
                    connection.createStatement().use { s ->
                        s.execute("SELECT set_config('app.tenant_id', '$t', true)")
                        runCatching {
                            s.execute(
                                "INSERT INTO approval_round (tenant_id, subject_type, subject_id, number, opened_at, step_count) " +
                                    "VALUES ('$t', 'PURCHASE_ORDER', '${c.draft()}', 1, now(), 2)",
                            )
                        }.exceptionOrNull()?.let { (it as java.sql.SQLException).sqlState }
                    }
                } finally {
                    connection.rollback()
                }
            }
        assertEquals("42501", denied)
    }

    // ---- UC-PUR-008 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PUR-008-02 rejected at review`() {
        val c = company()
        val id = c.pending()
        val rejected = c.reject(id, reason = "Precio fuera de mercado").andExpect(status().isOk)
        assertEquals("RECHAZADA", rejected.read<String>("$.status"))
        assertEquals("REJECTED", rejected.read<String>("$.round.status"))
        assertEquals("Precio fuera de mercado", rejected.read<String>("$.round.rejectionReason"))
        assertEquals("Precio fuera de mercado", rejected.read<String>("$.rounds[0].steps[1].reason"))
        assertEquals(listOf("SUBMIT", "REJECT"), c.steps(id))
        val event = auditEvents(c.tenant, "purchase_order.reject").single()
        assertEquals("WARNING", event.severity)
        val after = checkNotNull(event.after)
        assertTrue(after.contains("Precio fuera de mercado") && after.contains("\"fromStatus\": \"PENDIENTE_REVISION\""))
    }

    @Test
    fun `TC-PUR-008-03 rejected at authorisation, permission by level`() {
        val c = company()
        // R3: a level-2 order is rejected at its single step, which is the authorisation's.
        val level2 = c.pending(1_000_000)
        val level3 = c.reviewed(2_500_001)
        assertEquals(APPROVE, c.reject(level2, c.reviewer).expectError(403, "AUTH_FORBIDDEN").read<String>("$.params.permission"))
        c.reject(level2, c.manager).andExpect(status().isOk)
        val refused = c.reject(level3, c.manager).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(UNLIMITED, refused.read<String>("$.params.permission"))
        assertEquals("PENDIENTE_AUTORIZACION", c.status(level3))
        assertEquals("OPEN", c.roundOf(level3)["status"])
        assertEquals("RECHAZADA", c.reject(level3, c.director).andExpect(status().isOk).read<String>("$.status"))
    }

    @Test
    fun `TC-PUR-008-04 permission by status`() {
        val c = company()
        val pending = c.pending(2_500_001)
        val authorising = c.reviewed()
        listOf(pending, UUID.randomUUID().toString()).forEach { id ->
            val refused = c.reader.post("$PATH/$id/reject", """{"reason":"x"}""", ifMatch(2)).expectError(403, "AUTH_FORBIDDEN")
            assertEquals(REVIEW, refused.read<String>("$.params.permission"))
        }
        assertEquals(REVIEW, c.reject(pending, c.manager).expectError(403, "AUTH_FORBIDDEN").read<String>("$.params.permission"))
        val reviewer = signedIn(c.tenant, READ, REVIEW)
        assertEquals(APPROVE, c.reject(authorising, reviewer).expectError(403, "AUTH_FORBIDDEN").read<String>("$.params.permission"))
        assertEquals("PENDIENTE_REVISION", c.status(pending))
        assertEquals("PENDIENTE_AUTORIZACION", c.status(authorising))
        // R3: a level-1 order's single step is the review's or the authorisation's, so either code rejects it.
        val one = c.pending(10_000)
        assertEquals("RECHAZADA", c.reject(one, c.manager).andExpect(status().isOk).read<String>("$.status"))
    }

    @Test
    fun `TC-PUR-008-05 segregation`() {
        val c = company()
        val a = signedIn(c.tenant, READ, CREATE, REVIEW)
        val b = signedIn(c.tenant, READ, REVIEW, APPROVE, UNLIMITED)
        val first = c.pending(10_000, a)
        val own = c.reject(first, a).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals("REJECT", own.read<String>("$.params.step"))
        assertEquals("SUBMITTER", own.read<String>("$.params.role"))
        val second = c.reviewed(2_500_001, by = b)
        val validator = c.reject(second, b).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals("REJECT", validator.read<String>("$.params.step"))
        assertEquals("VALIDATOR", validator.read<String>("$.params.role"))
        assertEquals("OPEN", c.roundOf(first)["status"])
        assertEquals("OPEN", c.roundOf(second)["status"])
    }

    @Test
    fun `TC-PUR-008-06 reason, status, version, tenant`() {
        val a = company()
        val b = company()
        val id = a.pending()
        val path = "$PATH/$id/reject"
        assertEquals(
            listOf("reason" to "REQUIRED"),
            a.reviewer
                .post(path, "{}", ifMatch(2))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            listOf("reason" to "REQUIRED"),
            a.reviewer
                .post(path, """{"reason":"  "}""", ifMatch(2))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            listOf("reason" to "TOO_LONG"),
            a.reviewer
                .post(path, """{"reason":"${"x".repeat(501)}"}""", ifMatch(2))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        val approved = a.approved()
        assertEquals("APROBADA", a.reject(approved).expectError(409, "PUR_ORDER_STATUS_INVALID").read<String>("$.params.status"))
        assertEquals(
            2,
            a.reviewer
                .post(path, """{"reason":"x"}""", ifMatch(1))
                .expectError(412, "VERSION_CONFLICT")
                .read<Int>("$.params.current"),
        )
        a.reviewer.post(path, """{"reason":"x"}""").expectError(428, "VERSION_REQUIRED")
        val bOrder = b.pending()
        a.reviewer.post("$PATH/$bOrder/reject", """{"reason":"x"}""", ifMatch(2)).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals("PENDIENTE_REVISION", a.status(id))
    }

    // ---- UC-PUR-009 -------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PUR-009-02 cancel an approved order`() {
        val c = company()
        val id = c.approved()
        val last = c.lastNumber()
        val cancelled = c.cancel(id, reason = "El proveedor no puede entregar").andExpect(status().isOk)
        assertEquals("CANCELADA", cancelled.read<String>("$.status"))
        assertEquals("El proveedor no puede entregar", cancelled.read<String>("$.cancelReason"))
        assertNotNull(cancelled.read<String>("$.cancelledAt"))
        assertEquals(c.idOf(c.manager).toString(), cancelled.read<String>("$.cancelledBy.id"))
        assertNotNull(cancelled.read<String>("$.cancelledBy.name"))
        assertEquals("APPROVED", cancelled.read<String>("$.round.status"))
        val event = auditEvents(c.tenant, "purchase_order.cancel").single()
        assertEquals("WARNING", event.severity)
        assertTrue(checkNotNull(event.after).contains("\"fromStatus\": \"APROBADA\"") && event.after!!.contains("El proveedor"))
        assertEquals(last, c.lastNumber())
    }

    @Test
    fun `TC-PUR-009-03 own draft only`() {
        val c = company()
        val id = c.draft()
        c.cancel(id, c.buyer2).expectError(403, "PUR_NOT_DRAFT_CREATOR")
        c.cancel(id, c.admin).expectError(403, "PUR_NOT_DRAFT_CREATOR")
        assertEquals(0, auditEvents(c.tenant, "purchase_order.cancel").size)
        val cancelled = c.cancel(id, c.buyer, "Ya no se necesita").andExpect(status().isOk)
        assertEquals("CANCELADA", cancelled.read<String>("$.status"))
        assertNull(cancelled.read<Any?>("$.round"))
        assertEquals(0, c.rounds(id))
        val event = auditEvents(c.tenant, "purchase_order.cancel").single()
        assertEquals("WARNING", event.severity)
        assertTrue(checkNotNull(event.after).contains("\"fromStatus\": \"BORRADOR\"") && event.after!!.contains("Ya no se necesita"))
    }

    @Test
    fun `TC-PUR-009-04 permission by status`() {
        val c = company()
        val draft = c.draft()
        val approved = c.approved()
        val random = c.reader.post("$PATH/${UUID.randomUUID()}/cancel", """{"reason":"x"}""", ifMatch(1)).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(CANCEL, random.read<String>("$.params.permission"))
        assertEquals(CREATE, c.cancel(draft, c.reviewer).expectError(403, "AUTH_FORBIDDEN").read<String>("$.params.permission"))
        assertEquals(CANCEL, c.cancel(approved, c.buyer).expectError(403, "AUTH_FORBIDDEN").read<String>("$.params.permission"))
        assertEquals("BORRADOR", c.status(draft))
        assertEquals("APROBADA", c.status(approved))
    }

    @Test
    fun `TC-PUR-009-05 wrong status`() {
        val c = company()
        val pending = c.pending()
        val authorising = c.reviewed()
        val rejected = c.pending().also { c.reject(it).andExpect(status().isOk) }
        val cancelled = c.approved().also { c.cancel(it).andExpect(status().isOk) }
        mapOf(
            pending to "PENDIENTE_REVISION",
            authorising to "PENDIENTE_AUTORIZACION",
            rejected to "RECHAZADA",
            cancelled to "CANCELADA",
        ).forEach { (id, status) ->
            assertEquals(status, c.cancel(id, c.manager).expectError(409, "PUR_ORDER_STATUS_INVALID").read<String>("$.params.status"))
        }
    }

    @Test
    fun `TC-PUR-009-06 reason, version, tenant`() {
        val a = company()
        val b = company()
        val id = a.reviewed(2_500_001).also { a.approve(it, a.director).andExpect(status().isOk) }
        assertEquals(4L, a.version(id))
        val path = "$PATH/$id/cancel"
        assertEquals(
            listOf("reason" to "REQUIRED"),
            a.manager
                .post(path, "{}", ifMatch(4))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            listOf("reason" to "TOO_LONG"),
            a.manager
                .post(path, """{"reason":"${"x".repeat(501)}"}""", ifMatch(4))
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            4,
            a.manager
                .post(path, """{"reason":"x"}""", ifMatch(3))
                .expectError(412, "VERSION_CONFLICT")
                .read<Int>("$.params.current"),
        )
        a.manager.post(path, """{"reason":"x"}""").expectError(428, "VERSION_REQUIRED")
        val bOrder = b.approved()
        a.manager.post("$PATH/$bOrder/cancel", """{"reason":"x"}""", ifMatch(3)).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals("APROBADA", a.status(id))
    }
}
