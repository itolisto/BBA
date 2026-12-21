package com.bbacore.ledger.coa

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "COA". */
internal enum class CoaErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-TRE-007: a system role named an account an upper module holds (a bank account's ledger account, or one beside it). */
    COA_ACCOUNT_HELD(422),

    /** BR-COA-009: a balance-sheet account with a balance is inactivated; `params.balance` (cents, absolute), `params.side` (`DEBIT` or `CREDIT`). */
    COA_ACCOUNT_HAS_BALANCE(422),

    /** BR-COA-009: the account is already in the state asked for. */
    COA_ACCOUNT_STATUS_INVALID(409),

    /** BR-COA-009: a grouping account with an active sub-account is inactivated. */
    COA_GROUP_HAS_ACTIVE_CHILD(409),

    /** BR-COA-009: a system role, an item, a catalogue node, a bank account, a supplier, a customer or an asset class names the account; `params.holder`, `params.holderCode`. */
    COA_INACTIVATION_HELD(409),

    /** BR-COA-007: a system role named an inactive account. */
    COA_ACCOUNT_INACTIVE(422),

    /** BR-COA-004: control settings sent for a grouping account; BR-COA-007: a system role named one. */
    COA_ACCOUNT_NOT_POSTING(422),

    /** BR-COA-007 (fix round of 7d): a system role named an account another role names; `params.account`, `params.role`. */
    COA_ACCOUNT_ROLE_TAKEN(422),

    /** BR-COA-006: an account has the new code, or a code that begins with it. */
    COA_CODE_IN_USE(409),

    /** BR-COA-006: the new code is not the parent's followed by the digits of the next level. */
    COA_CODE_NOT_UNDER_PARENT(422),

    /** BR-DIM-002: a default cost centre, business line or project sent for an account is inactive. */
    COA_DEFAULT_DIMENSION_INACTIVE(422),

    /** BR-COA-006: a sub-account asked under an inactive account. */
    COA_PARENT_INACTIVE(422),

    /** BR-COA-006: a sub-account asked under a posting account. */
    COA_PARENT_NOT_GROUP(422),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "COA". [CoaPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class CoaPermission(
    override val code: String,
) : PermissionCode {
    ACCOUNT_CREATE(CoaPermissions.ACCOUNT_CREATE),
    ACCOUNT_LOOKUP(CoaPermissions.ACCOUNT_LOOKUP),
    ACCOUNT_READ(CoaPermissions.ACCOUNT_READ),
    ACCOUNT_UPDATE(CoaPermissions.ACCOUNT_UPDATE),
}

internal object CoaPermissions {
    const val ACCOUNT_CREATE = "account.create"
    const val ACCOUNT_LOOKUP = "account.lookup"
    const val ACCOUNT_READ = "account.read"
    const val ACCOUNT_UPDATE = "account.update"
}

@Component
internal class CoaPermissionCatalog : PermissionCatalog {
    override val permissions = CoaPermission.entries
}
