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

    /** UC-INT-011 (slice 17-rest): a row's lines with their items also need inventory's code, checked by the service. */
    const val PRODUCT_READ = "product.read"

    /** Recording a row (UC-INT-004, UC-INT-005) also needs it, checked by the service and again by `purchasing.api.SupplierInvoices`. */
    const val SUPPLIER_INVOICE_POST = "supplier_invoice.post"
}

@Component
internal class IntPermissionCatalog : PermissionCatalog {
    override val permissions = IntPermission.entries
}

/** Registry: ERROR_CODES.md, "INT". */
internal enum class IntErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /**
     * BR-INT-005: one invoice of a bulk record was refused by purchasing or the ledger; `params.row` (position), `rowId`, `reason`
     * (the refusing code), `reasonParams` (its params, and its `fieldErrors` when it is `VALIDATION_FAILED`). UC-INT-005 E5.
     */
    INT_BULK_ROW_REFUSED(422),

    /**
     * BR-INT-009: a row of an XML import whose lines differ from its total by more than one cent; `params.row` (position, from 1),
     * `expected` (the row's total), `actual` (the lines' sum). UC-INT-002 E6 (slice 17-rest).
     */
    INT_DTE_LINES_MISMATCH(422),

    /**
     * BR-INT-010, BR-INV-017: the equivalence's item is not an active good for purchase; `params.productId`, `reason` (`INACTIVE`,
     * `NOT_A_GOOD`, `NOT_PURCHASABLE`). UC-INT-012 E4 (slice 17-rest).
     */
    INT_MAP_PRODUCT_NOT_ALLOWED(422),

    /** BR-INT-005: the invoice is not the row's DTE; `params.field`, `params.expected` (the row's value). UC-INT-004 E4. */
    INT_ROW_MISMATCH(422),

    /** BR-INT-004, BR-INT-005: a row of a bulk record is not `LISTA` with `bulkReady` now; `row`, `rowId`, `status`, `issues`. */
    INT_ROW_NOT_READY(409),

    /** BR-INT-004, BR-INT-005: the row's state now does not allow the action; `params.status`, `params.issues` (codes). */
    INT_ROW_STATUS_INVALID(409),
    ;

    override val code: String get() = name
}
