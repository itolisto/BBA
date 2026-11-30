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
     * [PurchaseOrderPending.review]: the orders `PENDIENTE_REVISION` (a level-1 order's single step, or a level-2 or level-3 order's
     * validation, UC-PUR-006), those [actor] did not submit counted. [PurchaseOrderPending.authorization]: the orders
     * `PENDIENTE_AUTORIZACION` (UC-PUR-007), those [actor] neither submitted nor reviewed counted, and a level-3 one only when
     * [mayApproveUnlimited] (`purchase_order.approve_unlimited`). `waiting` holds every order at the step.
     */
    fun pending(
        actor: UUID,
        mayApproveUnlimited: Boolean,
    ): PurchaseOrderPending
}
