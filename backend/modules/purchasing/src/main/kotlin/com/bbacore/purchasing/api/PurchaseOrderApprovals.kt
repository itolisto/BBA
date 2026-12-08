package com.bbacore.purchasing.api

import com.bbacore.approval.api.PendingCount
import java.util.UUID

/** UC-REP-004's two purchase-order lines for one person: the orders at their review and at their authorisation. */
data class PurchaseOrderPending(
    val review: PendingCount,
    val authorization: PendingCount,
)

/**
 * The purchase orders waiting for one person's step (slice 11a-2, UC-REP-004, BR-REP-009). The approval engine's read of the open
 * rounds (`approval.api.Approvals.open`) decides segregation of duties (BR-APR-002, and the reviewer kept from the authorisation,
 * BR-PUR-002); this adds the bar the engine does not know, the order's level (BR-PUR-001). In the caller's transaction; no permission
 * check: the caller asks only for a holder of the line's codes.
 */
interface PurchaseOrderApprovals {
    /**
     * R3 (BR-PUR-001 as revised 2026-12-07), by the round's own step count. [PurchaseOrderPending.review]: the orders
     * `PENDIENTE_REVISION` the review takes (a level-1 order's single step, or a two-step round's validation, UC-PUR-006), those
     * [actor] did not submit counted. [PurchaseOrderPending.authorization]: the orders the authorisation takes (UC-PUR-007): a
     * level-2 order's single step, still `PENDIENTE_REVISION`, and the validated two-step rounds, `PENDIENTE_AUTORIZACION`; those
     * [actor] neither submitted nor reviewed counted, and a level-3 one only when [mayApproveUnlimited]
     * (`purchase_order.approve_unlimited`). `waiting` holds every order at the step. UC-PUR-001's `awaiting` filter lists the same
     * orders.
     */
    fun pending(
        actor: UUID,
        mayApproveUnlimited: Boolean,
    ): PurchaseOrderPending

    /**
     * The pending revisions of approved orders (UC-PUR-012, UC-PUR-013, BR-PUR-010; slice 12c) for UC-REP-004's
     * `PURCHASE_ORDER_REVISION`: `waiting` holds every pending revision (the order list's "Revisiones por aprobar", UC-PUR-001's
     * `revision=PENDIENTE`); `count` those whose next step [actor] may take now: the step by R3's table as the revision's own review and
     * authorisation apply it, [mayReview] (`purchase_order.review`) for the review, [mayApprove] (`purchase_order.approve`) for the
     * authorisation and [mayApproveUnlimited] too at level 3 (BR-PUR-001), and the engine's bar (BR-APR-002: the proposer, and the
     * reviewer at the authorisation, BR-PUR-002).
     */
    fun revisions(
        actor: UUID,
        mayReview: Boolean,
        mayApprove: Boolean,
        mayApproveUnlimited: Boolean,
    ): PendingCount
}
