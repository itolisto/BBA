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

    // ---- V270 T-BUD B2: the segments (UC-REP-031..039; BR-REP-030..032) ----

    /** A cell is already in another open segment of the year (BR-REP-030; `segmentId`, `accountId`, `costCenterId`, `businessLineId`). */
    REP_BUDGET_SEGMENT_OVERLAP(409),

    /** An INICIAL segment names a cell the version in force already carries (BR-REP-030; `accountId`, `costCenterId`, `businessLineId`). */
    REP_BUDGET_SEGMENT_CELL_IN_FORCE(422),

    /** The user manages no business line for a cell, or the cell has none (BR-REP-030; `businessLineId`, absent for an empty line). */
    REP_BUDGET_LINE_NOT_MANAGED(403),

    /** A cell of the version in force is not what it was when the segment saved it (BR-REP-030; `accountId`, `costCenterId`, `businessLineId`). */
    REP_BUDGET_BASE_CHANGED(409),

    /** An approval lowers an open month below what the cell has spent and committed (BR-REP-032; cell, `month`, `amount`, `floor`). */
    REP_BUDGET_BELOW_FLOOR(422),

    /** The year has no version in force where the call needs one (BR-REP-030; `year`). */
    REP_BUDGET_NO_VERSION_IN_FORCE(409),

    /** The user is not an editor of the segment, so does not send it (BR-REP-031). */
    REP_BUDGET_NOT_EDITOR(403),

    /** A line manager names a user or a business line that does not exist or is inactive (BR-REP-030; `field`, `reason`). */
    REP_BUDGET_MANAGER_INVALID(422),

    /** The reference is already a reservation's of the company in that year (BR-REP-033; `reference`). */
    REP_BUDGET_RESERVATION_REFERENCE_TAKEN(409),

    /** Only a `PENDIENTE` reservation is released (BR-REP-033; `status`). */
    REP_BUDGET_RESERVATION_NOT_OPEN(409),

    /** A reservation names a cell it cannot be made on (BR-REP-033, BR-REP-014; `field`, `reason`). */
    REP_BUDGET_RESERVATION_CELL_INVALID(422),

    /** A simulation's parameters break its limits (BR-REP-035; `reason`, `index`, `accountId`, `costCenterId`, `businessLineId`, `month`). */
    REP_BUDGET_SIMULATION_INVALID(422),

    /** The base of last year's actual has more cells than a version may carry (BR-REP-036; `count`, `max`). */
    REP_BUDGET_BASE_TOO_LARGE(422),
    ;

    override val code: String get() = name
}
