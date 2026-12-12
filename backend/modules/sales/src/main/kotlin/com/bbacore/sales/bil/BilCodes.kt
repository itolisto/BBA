package com.bbacore.sales.bil

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: PERMISSIONS.md, "BIL" (batch billing, UC-BIL-001..013). `billing.emit` gates UC-BIL-010 (slice 21b). */
internal enum class BilPermission(
    override val code: String,
) : PermissionCode {
    EMIT(BilPermissions.EMIT),
    PREPARE(BilPermissions.PREPARE),
    READ(BilPermissions.READ),
    REVIEW(BilPermissions.REVIEW),
}

internal object BilPermissions {
    const val EMIT = "billing.emit"
    const val PREPARE = "billing.prepare"
    const val READ = "billing.read"
    const val REVIEW = "billing.review"
}

@Component
internal class BilPermissionCatalog : PermissionCatalog {
    override val permissions = BilPermission.entries
}

/** Registry: ERROR_CODES.md, "BIL": the codes slices 21a and 21b raise. */
internal enum class BilErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-BIL-008, BR-BIL-013: the contract has a live pre-invoice of the period; `params.bill` (its id). */
    BIL_BILL_EXISTS(409),

    /** BR-BIL-005, BR-BIL-008: the contract cannot be billed for the period; `params.reason`, `params.contract`. */
    BIL_CONTRACT_NOT_BILLABLE(422),

    /** BR-BIL-007: the extra service is billed or cancelled already; `params.status`. */
    BIL_EXTRA_BILLED(409),

    /** BR-BIL-009: a line's billable hours above its bound; `params.line`, `params.max` (thousandths). */
    BIL_HOURS_ABOVE_VERIFIED(422),

    /** BR-BIL-008, BR-PRL-023: a day of the period is not `VALIDADO` in payroll; `params.from`, `params.to`. */
    BIL_HOURS_NOT_VALIDATED(409),

    /** BR-BIL-010 (slice 21b): a line's rate in force is not the pre-invoice's any more; `params.line` (1-based), `params.rate` (cents). */
    BIL_RATE_CHANGED(409),

    /** BR-BIL-009, BR-APR-002: the reviewer generated or changed the pre-invoice. */
    BIL_REVIEWER_IS_AUTHOR(403),

    /** BR-BIL-004: not allowed in the pre-invoice's status; `params.status`. */
    BIL_STATUS_INVALID(409),
    ;

    override val code: String get() = name
}
