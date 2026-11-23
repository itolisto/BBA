package com.bbacore.partners.sup

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "SUP". */
internal enum class SupErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-SUP-002: the supplier has a payables balance, so it is not deactivated or blocked; `params.balance` (cents). */
    SUP_HAS_BALANCE(409),

    /** BR-SUP-006: the supplier lacks what validation needs; `params.missing` lists it. */
    SUP_NOT_QUALIFIED(422),

    /** BR-SUP-003: the action is not allowed in the supplier's status. */
    SUP_STATUS_INVALID(409),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "SUP". [SupPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class SupPermission(
    override val code: String,
) : PermissionCode {
    SUPPLIER_APPROVE(SupPermissions.SUPPLIER_APPROVE),
    SUPPLIER_BLOCK(SupPermissions.SUPPLIER_BLOCK),
    SUPPLIER_CREATE(SupPermissions.SUPPLIER_CREATE),
    SUPPLIER_READ(SupPermissions.SUPPLIER_READ),
    SUPPLIER_REVIEW(SupPermissions.SUPPLIER_REVIEW),
    SUPPLIER_UPDATE(SupPermissions.SUPPLIER_UPDATE),
}

internal object SupPermissions {
    const val SUPPLIER_APPROVE = "supplier.approve"
    const val SUPPLIER_BLOCK = "supplier.block"
    const val SUPPLIER_CREATE = "supplier.create"
    const val SUPPLIER_READ = "supplier.read"
    const val SUPPLIER_REVIEW = "supplier.review"
    const val SUPPLIER_UPDATE = "supplier.update"
}

@Component
internal class SupPermissionCatalog : PermissionCatalog {
    override val permissions = SupPermission.entries
}
