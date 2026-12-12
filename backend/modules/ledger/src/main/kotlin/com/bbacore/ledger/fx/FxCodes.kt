package com.bbacore.ledger.fx

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/**
 * Registry: ERROR_CODES.md, "INT". The exchange rates' use cases are INT's (UC-INT-009, UC-INT-010) and `ledger` serves them, as it
 * owns the table (slice 16a), so `ledger` declares their code under the use cases' prefix.
 */
internal enum class FxErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-INT-003: the company already has a rate of that currency and date; `params` name the stored one. */
    INT_RATE_EXISTS(409),

    /** BR-INT-014: a document converted at the rate, so it is not voided; `params.document` names its kind. */
    INT_RATE_IN_USE(409),

    /** BR-INT-014: the rate was already voided. */
    INT_RATE_VOIDED(409),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "INT". [FxPermissions] holds the same code as a constant, which is what `@RequiresPermission` takes. */
internal enum class FxPermission(
    override val code: String,
) : PermissionCode {
    EXCHANGE_RATE_CREATE(FxPermissions.EXCHANGE_RATE_CREATE),
}

internal object FxPermissions {
    const val EXCHANGE_RATE_CREATE = "exchange_rate.create"
}

@Component
internal class FxPermissionCatalog : PermissionCatalog {
    override val permissions = FxPermission.entries
}
