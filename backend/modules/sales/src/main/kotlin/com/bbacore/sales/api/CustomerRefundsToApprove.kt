package com.bbacore.sales.api

import com.bbacore.approval.api.PendingCount
import java.util.UUID

/**
 * The refunds to customers `PENDIENTE` (UC-SAL-060's list filtered so) and, among them, those segregation lets [userId] approve: not
 * prepared by them, and counting no cheque they confirmed, at the preparation or now (BR-SAL-053, V344:Q3h), by the rule the list marks
 * `barred` with (BR-APR-008). "Por atender"'s line `CUSTOMER_REFUND_APPROVAL` (UC-REP-004). A plain read with no lock, in the caller's
 * transaction; no permission check: the caller shows it only to a holder of `customer_refund.approve` and `customer_refund.read`
 * (BR-REP-008).
 */
interface CustomerRefundsToApprove {
    fun toApprove(userId: UUID): PendingCount
}
