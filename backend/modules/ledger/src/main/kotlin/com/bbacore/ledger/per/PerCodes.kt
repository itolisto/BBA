package com.bbacore.ledger.per

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "PER". */
internal enum class PerErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-PER-002: the period is already closed. */
    PER_ALREADY_CLOSED(409),

    /** BR-PER-003: the period is already open. */
    PER_ALREADY_OPEN(409),

    /**
     * BR-PER-008 (slice 13a; BR-PER-005 from increment 7b-1): a blocking close check of `ledger.api.PeriodCloseChecks` fails; params
     * `check` (the first failing one), `holder`, `count` (UC-PER-003 E7).
     */
    PER_DOCUMENTS_PENDING(409),

    /** BR-PER-008: a warning fails and the close was not confirmed; params `check`, `holder`, `count`, `warnings` (UC-PER-003 E8). */
    PER_CLOSE_WARNINGS(409),

    /** BR-PER-006: the period is a month the calendar has not reached (UC-PER-003 E9, UC-PER-004 E4). */
    PER_PERIOD_FUTURE(409),

    /** BR-PER-009: the month already has a pending reopening request; params `requestId` (UC-PER-004 E5). */
    PER_REOPEN_PENDING(409),

    /** BR-PER-009: the reopening request was decided already; params `status` (UC-PER-005 E4). */
    PER_REOPEN_NOT_PENDING(409),

    /** BR-PER-004: the fiscal year has been opened already. */
    PER_YEAR_EXISTS(409),

    /** BR-JRN-020 (slice 22): the year already has a pending or posted closing; params `closeId`, `status` (UC-PER-010 E3). */
    PER_YEAR_CLOSE_EXISTS(409),

    /** BR-JRN-020: the closing is not in the state the act needs; params `status` (UC-PER-011, UC-PER-012, UC-JRN-006). */
    PER_YEAR_CLOSE_STATUS_INVALID(409),

    /** BR-JRN-020: the year's result lines changed between the request and the approval (the fingerprint differs). */
    PER_YEAR_CLOSE_CHANGED(409),

    /** BR-JRN-020: the year has no result line to close (UC-PER-010 E5). */
    PER_YEAR_CLOSE_NOTHING(422),

    /** BR-JRN-022: December of the year is closed: it is reopened first by request (BR-PER-009); params `year`. */
    PER_DECEMBER_CLOSED(409),

    /** BR-JRN-020: the year has not ended; params `year`. */
    PER_YEAR_NOT_ENDED(409),

    /** BR-JRN-020: a blocking close check of December fails; params `failed`, the failing codes. */
    PER_YEAR_CLOSE_CHECKS_FAILED(409),

    /** BR-COA-007: the role `YEAR_RESULT` names no account; params `role`. */
    PER_SYSTEM_ACCOUNT_MISSING(422),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "PER". [PerPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class PerPermission(
    override val code: String,
) : PermissionCode {
    PERIOD_READ(PerPermissions.PERIOD_READ),
    PERIOD_OPEN(PerPermissions.PERIOD_OPEN),
    PERIOD_CLOSE(PerPermissions.PERIOD_CLOSE),
    PERIOD_REOPEN(PerPermissions.PERIOD_REOPEN),
    YEAR_CLOSE_POST(PerPermissions.YEAR_CLOSE_POST),
}

internal object PerPermissions {
    const val PERIOD_READ = "period.read"
    const val PERIOD_OPEN = "period.open"
    const val PERIOD_CLOSE = "period.close"
    const val PERIOD_REOPEN = "period.reopen"
    const val YEAR_CLOSE_POST = "year_close.post"
}

@Component
internal class PerPermissionCatalog : PermissionCatalog {
    override val permissions = PerPermission.entries
}
