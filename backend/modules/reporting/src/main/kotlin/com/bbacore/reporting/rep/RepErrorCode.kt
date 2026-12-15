package com.bbacore.reporting.rep

import com.bbacore.kernel.ErrorCode

/** Registry: ERROR_CODES.md, "REP". The budget's codes (slice 18c, UC-REP-010..015). */
internal enum class RepErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** A new line names an account the budget may not carry (BR-REP-014; `accountId`, `reason`). */
    REP_BUDGET_ACCOUNT_NOT_BUDGETABLE(422),

    /** Two lines of a set name the same cell, account × cost centre × business line (BR-REP-014; `accountId`, `costCenterId`, `businessLineId`). */
    REP_BUDGET_CELL_DUPLICATE(422),

    /** A new line's cost centre or business line is of no value of the company or inactive (BR-REP-014; `field`, `reason`). */
    REP_BUDGET_DIMENSION_INVALID(422),

    /** A draft with no line is submitted (BR-REP-015). */
    REP_BUDGET_EMPTY(422),

    /** A line's months do not add up to its annual amount (BR-REP-014; `accountId`, `annual`, `sum`). */
    REP_BUDGET_MONTHS_MISMATCH(422),

    /** A version would hold more than 2 000 cells (BR-REP-014; `max`). */
    REP_BUDGET_TOO_MANY_LINES(422),

    /** Only the draft's creator changes or submits it (BR-REP-016). */
    REP_BUDGET_NOT_DRAFT_CREATOR(403),

    /** A modification changes a closed month's amount in force (BR-REP-018; `accountId`, `month`). */
    REP_BUDGET_PAST_MONTH_CHANGED(422),

    /** The version's status does not allow the action (BR-REP-015; `status`). */
    REP_BUDGET_STATUS_INVALID(409),

    /** The year already has a version in the works (BR-REP-015; `versionId`). */
    REP_BUDGET_VERSION_OPEN(409),

    /** A year outside the current fiscal year -3 to +5 (BR-REP-015; `year`, `min`, `max`). */
    REP_BUDGET_YEAR_INVALID(422),
    ;

    override val code: String get() = name
}
