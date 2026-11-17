package com.bbacore.ledger.coa

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "COA". */
internal enum class CoaErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-COA-004: control settings sent for a grouping account. */
    COA_ACCOUNT_NOT_POSTING(422),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "COA". [CoaPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class CoaPermission(
    override val code: String,
) : PermissionCode {
    ACCOUNT_READ(CoaPermissions.ACCOUNT_READ),
    ACCOUNT_UPDATE(CoaPermissions.ACCOUNT_UPDATE),
}

internal object CoaPermissions {
    const val ACCOUNT_READ = "account.read"
    const val ACCOUNT_UPDATE = "account.update"
}

@Component
internal class CoaPermissionCatalog : PermissionCatalog {
    override val permissions = CoaPermission.entries
}
