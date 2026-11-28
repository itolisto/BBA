package com.bbacore.integrations.dte

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/**
 * Registry: PERMISSIONS.md, "INT". [IntPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes.
 * The prototype's `sat.*` codes stay registered and declared, checked by no endpoint (PERMISSIONS.md, "INT"): the registry test
 * compares a heading as a whole once its module declares a code of it, as `supplier_invoice.review` in `purchasing`.
 */
internal enum class IntPermission(
    override val code: String,
) : PermissionCode {
    DTE_IMPORT_CREATE(IntPermissions.DTE_IMPORT_CREATE),
    DTE_IMPORT_READ(IntPermissions.DTE_IMPORT_READ),
    SAT_APPROVE("sat.approve"),
    SAT_IMPORT("sat.import"),
    SAT_POST("sat.post"),
    SAT_READ("sat.read"),
    SAT_REVIEW("sat.review"),
}

internal object IntPermissions {
    const val DTE_IMPORT_CREATE = "dte_import.create"
    const val DTE_IMPORT_READ = "dte_import.read"

    /** The codes UC-INT-003 assumes of every holder of `dte_import.read` (PERMISSIONS.md, "INT"); a field is omitted without one. */
    const val SUPPLIER_READ = "supplier.read"
    const val SUPPLIER_INVOICE_READ = "supplier_invoice.read"
    const val PURCHASE_ORDER_READ = "purchase_order.read"
}

@Component
internal class IntPermissionCatalog : PermissionCatalog {
    override val permissions = IntPermission.entries
}

/** Registry: ERROR_CODES.md, "INT" (the codes stage 2 raises stay under "INT (planned)" until it is built). */
internal enum class IntErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-INT-004, BR-INT-005: the row's state now does not allow the action; `params.status`, `params.issues` (codes). */
    INT_ROW_STATUS_INVALID(409),
    ;

    override val code: String get() = name
}
