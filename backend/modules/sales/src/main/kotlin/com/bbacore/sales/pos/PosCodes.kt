package com.bbacore.sales.pos

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/**
 * Registry: PERMISSIONS.md, "POS" (UC-POS-001..006, increment 7d). [PosPermissions] holds the same codes as constants, which is
 * what `@RequiresPermission` takes. `cash.read` reads every session; `cash.operate` opens, deposits from and closes one's own and
 * reads them, and with `cash.read` voids another person's deposit (UseCase-POS.md, "Who sees a session").
 */
internal enum class PosPermission(
    override val code: String,
) : PermissionCode {
    CASH_OPERATE(PosPermissions.CASH_OPERATE),
    CASH_READ(PosPermissions.CASH_READ),
}

internal object PosPermissions {
    const val CASH_OPERATE = "cash.operate"
    const val CASH_READ = "cash.read"
}

@Component
internal class PosPermissionCatalog : PermissionCatalog {
    override val permissions = PosPermission.entries
}

/** Registry: ERROR_CODES.md, "POS": the cash sessions' (UC-POS-001..006) and the session gate of UC-SAL-003 and UC-SAL-009. */
internal enum class PosErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-POS-002: a deposit above the session's expected cash now; `params.expected`, `params.amount` (cents). */
    POS_DEPOSIT_ABOVE_EXPECTED(422),

    /** BR-POS-002: the deposit is already voided; `params.status`. */
    POS_DEPOSIT_STATUS_INVALID(409),

    /** BR-POS-006: the expected cash the close sent is not the session's now; `params.expected` (cents). */
    POS_EXPECTED_CHANGED(409),

    /** BR-POS-006, BR-SAL-011: a sale the session counts is still pending certification; `params.count`. */
    POS_SALES_PENDING_CERTIFICATION(409),

    /** BR-POS-001: the person already has an open session at the branch; `params.session` (its number), `params.sessionId`. */
    POS_SESSION_ALREADY_OPEN(409),

    /** BR-POS-001, BR-POS-002: the session is closed; `params.status`. */
    POS_SESSION_NOT_OPEN(409),

    /** BR-POS-001: only the session's cashier deposits from it or closes it; `params.cashier` (name). */
    POS_SESSION_NOT_OWN(403),

    /** BR-POS-004: a cash sale in Caja or by card, or a cash receipt, needs its author's open session at the branch; `params.branch`. */
    POS_SESSION_REQUIRED(409),
    ;

    override val code: String get() = name
}
