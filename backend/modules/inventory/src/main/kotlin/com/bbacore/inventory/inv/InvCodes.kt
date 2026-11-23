package com.bbacore.inventory.inv

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "INV". */
internal enum class InvErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-INV-002: the origin holds less than the transfer moves; `params`: product, branch, available, requested. */
    INV_INSUFFICIENT_STOCK(422),

    /** BR-INV-009: a movement would be dated before the last one of its product and branch; `params.product`, `params.lastDate`. */
    INV_MOVEMENT_BEFORE_LAST(409),

    /** BR-INV-005: the transfer is no longer pending; `params.status`. */
    INV_TRANSFER_STATUS_INVALID(409),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "INV". [InvPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class InvPermission(
    override val code: String,
) : PermissionCode {
    PRODUCT_CREATE(InvPermissions.PRODUCT_CREATE),
    PRODUCT_READ(InvPermissions.PRODUCT_READ),
    PRODUCT_UPDATE(InvPermissions.PRODUCT_UPDATE),
    STOCK_COST_READ(InvPermissions.STOCK_COST_READ),
    STOCK_READ(InvPermissions.STOCK_READ),
    STOCK_TRANSFER_APPROVE(InvPermissions.STOCK_TRANSFER_APPROVE),
    STOCK_TRANSFER_CREATE(InvPermissions.STOCK_TRANSFER_CREATE),
    STOCK_TRANSFER_READ(InvPermissions.STOCK_TRANSFER_READ),
}

internal object InvPermissions {
    const val PRODUCT_CREATE = "product.create"
    const val PRODUCT_READ = "product.read"
    const val PRODUCT_UPDATE = "product.update"
    const val STOCK_COST_READ = "stock_cost.read"
    const val STOCK_READ = "stock.read"
    const val STOCK_TRANSFER_APPROVE = "stock_transfer.approve"
    const val STOCK_TRANSFER_CREATE = "stock_transfer.create"
    const val STOCK_TRANSFER_READ = "stock_transfer.read"
}

@Component
internal class InvPermissionCatalog : PermissionCatalog {
    override val permissions = InvPermission.entries
}
