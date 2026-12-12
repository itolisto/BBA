package com.bbacore.sales.api

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Where a sale stands with the FEL certifier, among the three states the queue lists (BR-INT-011, BR-SAL-010). */
enum class FelQueueState {
    /** `PENDIENTE`: issued, the certifier has not answered; its `CERTIFY` outbox row is open. */
    PENDIENTE,

    /** `ANULACION_PENDIENTE`: a void asked, the certifier has not answered; its `CANCEL` outbox row is open. */
    ANULACION_PENDIENTE,

    /** `RECHAZADO`: the certifier rejected the sale, which the system voided; listed while its sale date is within [FelQueue.REJECTED_DAYS] days (BR-SAL-013, as "Por atender"). */
    RECHAZADO,
}

/** The queue's three figures (UC-INT-015). */
data class FelQueueCounts(
    val pending: Int,
    val cancellationPending: Int,
    val rejected: Int,
)

/**
 * A sale in the queue (UC-INT-016). [attempts], [lastError] and [nextAttemptAt] are those of the sale's outbox row of the action
 * (`CERTIFY`, or `CANCEL` for a sale in cancellation); [nextAttemptAt] is null for a rejected sale, whose row is done. [since] is when it
 * entered the state: the issue, the void's request or the rejection.
 */
data class FelQueueItem(
    val saleId: UUID,
    val number: String,
    val saleDate: LocalDate,
    val state: FelQueueState,
    val receiverName: String,
    val total: Long,
    val attempts: Int?,
    val lastError: String?,
    val nextAttemptAt: Instant?,
    val rejectCode: String?,
    val since: Instant,
)

/** The columns [FelQueue.page] sorts by (then the sale's number and id). */
enum class FelQueueSort { DATE, ATTEMPTS }

/**
 * The sales waiting for the FEL certifier or rejected by it (slice 23c, UC-INT-015 and UC-INT-016; `UseCase-INT.md`): one home for
 * the queue's counts and list, read from `sale` and its `sale_fel_outbox`, never a copy of their SQL. A plain read in the caller's
 * transaction; no permission check: the caller shows it only to a holder of `sale.read` (BR-INT-011).
 */
interface FelQueue {
    /** The sales in each state; the rejected are those whose sale date is on or after today less [REJECTED_DAYS] days. */
    fun counts(): FelQueueCounts

    /**
     * One page plus one row of the queue, of [state] or of the three when null, ordered by [sort] and then the number and id, all in
     * the same direction. [limit] and [offset] as the caller's page.
     */
    fun page(
        state: FelQueueState?,
        sort: FelQueueSort,
        descending: Boolean,
        limit: Int,
        offset: Int,
    ): List<FelQueueItem>

    companion object {
        /** The days a rejection stays listed (c-135 b, the 23c list's decision 2). */
        const val REJECTED_DAYS = 30L
    }
}
