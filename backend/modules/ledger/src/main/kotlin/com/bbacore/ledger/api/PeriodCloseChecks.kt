package com.bbacore.ledger.api

import java.time.LocalDate
import java.util.UUID

/** The period a close check is asked about: its id, year and month, and its first and last day. */
data class PeriodRef(
    val id: UUID,
    val year: Int,
    val month: Int,
) {
    val startsOn: LocalDate get() = LocalDate.of(year, month, 1)
    val endsOn: LocalDate get() = startsOn.plusMonths(1).minusDays(1)
}

/** A blocking check refuses a person's close; a warning needs the person's confirmation (BR-PER-008). */
enum class CheckSeverity { BLOCKING, WARNING }

/**
 * One check of a period's close (BR-PER-008, UseCase-PER.md, "The close checks"): its stable [code] (prefixed by the owner's
 * use-case prefix, `PUR_INVOICES_WAITING`), its [severity], how many items fail it ([count], 0 when it passes), the module's
 * [holder] code (`PER_DOCUMENTS_PENDING`'s `params.holder`) and the permission that reads the list it links to ([readCode]). Since
 * slice 14e a check whose items age may give the oldest's age in days at the month's end ([oldestDays]; `POS_DEPOSITS_IN_TRANSIT`),
 * null for the others and when it passes.
 */
data class CloseCheck(
    val code: String,
    val severity: CheckSeverity,
    val count: Long,
    val holder: String,
    val readCode: String,
    val oldestDays: Long? = null,
) {
    val passed: Boolean get() = count == 0L
}

/**
 * An upper module that checks something before a period closes (BR-PER-008, slice 13a; replaces `PeriodHolds`, BR-PER-005).
 * Implementers: `sales` (sales waiting for the certifier, cash closes in review, open cash sessions), `treasury` (the month's bank
 * reconciliations), `purchasing` (invoices waiting for authorisation) and the ledger's own balance check; later `assets` (the
 * month's depreciation) and the deposits in transit (a warning).
 *
 * The close calls it with [lock] true while it holds the period's row `FOR NO KEY UPDATE` (UC-PER-003), so a document that posts in
 * the period, which holds the row shared, is counted or waits; each module locks or reads what else it needs. UC-PER-006, the
 * periods' summary (UC-PER-001) and the control centre (UC-REP-006) call it with [lock] false: a read, nothing locked. It joins the
 * caller's transaction and reads under the request's tenant. Each implementation answers every one of its checks, `count` 0 when
 * it passes, so a period's checks always list the same lines.
 */
interface PeriodCloseChecks {
    fun checks(
        period: PeriodRef,
        lock: Boolean,
    ): List<CloseCheck>
}
