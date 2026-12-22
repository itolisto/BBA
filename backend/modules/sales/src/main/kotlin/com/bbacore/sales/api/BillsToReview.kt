package com.bbacore.sales.api

import java.time.LocalDate
import java.util.UUID

/** The pre-invoices waiting for a review: those one person may review ([count]) and every one ([waiting]). */
data class BillsToReviewCount(
    val count: Long,
    val waiting: Long,
) {
    /** UC-REP-004's `oldest`: the business date the oldest counted draft was generated on; no part of the count's identity. */
    var oldest: LocalDate? = null
        private set

    fun since(oldest: LocalDate?): BillsToReviewCount = also { it.oldest = oldest }
}

/**
 * The pre-invoices `BORRADOR` (UC-BIL-013's list filtered `status=BORRADOR`) and, among them, those [userId] neither generated nor
 * changed (BR-BIL-009): "Por atender"'s line `BILLING_TO_REVIEW` (UC-REP-004 as revised with slice 21). A plain read with no lock, in
 * the caller's transaction (its read-only snapshot); no permission check: the caller shows it only to a holder of `billing.review`
 * and `billing.read` (BR-REP-008).
 */
interface BillsToReview {
    fun count(userId: UUID): BillsToReviewCount
}
