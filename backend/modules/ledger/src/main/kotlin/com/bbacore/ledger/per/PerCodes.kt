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
     * BR-PER-005: a document dated in the period waits for an outside party (a sale pending certification or cancellation,
     * increment 7b-1), asked of `ledger.api.PeriodHolds`; params `holder`, `count`. Designed with 7b-1, raised once the close
     * asks the holders (UC-PER-003 E7).
     */
    PER_DOCUMENTS_PENDING(409),

    /** BR-PER-004: the fiscal year has been opened already. */
    PER_YEAR_EXISTS(409),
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
}

internal object PerPermissions {
    const val PERIOD_READ = "period.read"
    const val PERIOD_OPEN = "period.open"
    const val PERIOD_CLOSE = "period.close"
    const val PERIOD_REOPEN = "period.reopen"
}

@Component
internal class PerPermissionCatalog : PermissionCatalog {
    override val permissions = PerPermission.entries
}
