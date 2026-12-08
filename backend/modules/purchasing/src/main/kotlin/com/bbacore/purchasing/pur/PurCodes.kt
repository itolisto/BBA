package com.bbacore.purchasing.pur

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/**
 * Registry: PERMISSIONS.md, "PUR". [PurPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes.
 * The `supplier_invoice.*` codes are the supplier invoices' (UC-PAY-001..004, `purchasing.pay`) and UC-PUR-010's;
 * `supplier_invoice.approve` authorises a waiting invoice's differences (UC-PAY-012, UC-PAY-013, since slice 12c);
 * `supplier_invoice.review` is checked by no endpoint (PERMISSIONS.md).
 */
internal enum class PurPermission(
    override val code: String,
) : PermissionCode {
    PURCHASE_ORDER_APPROVE(PurPermissions.PURCHASE_ORDER_APPROVE),
    PURCHASE_ORDER_APPROVE_UNLIMITED(PurPermissions.PURCHASE_ORDER_APPROVE_UNLIMITED),
    PURCHASE_ORDER_CANCEL(PurPermissions.PURCHASE_ORDER_CANCEL),
    PURCHASE_ORDER_CREATE(PurPermissions.PURCHASE_ORDER_CREATE),
    PURCHASE_ORDER_READ(PurPermissions.PURCHASE_ORDER_READ),
    PURCHASE_ORDER_REVIEW(PurPermissions.PURCHASE_ORDER_REVIEW),
    SUPPLIER_INVOICE_APPROVE(PurPermissions.SUPPLIER_INVOICE_APPROVE),
    SUPPLIER_INVOICE_POST(PurPermissions.SUPPLIER_INVOICE_POST),
    SUPPLIER_INVOICE_READ(PurPermissions.SUPPLIER_INVOICE_READ),
    SUPPLIER_INVOICE_REVIEW("supplier_invoice.review"),
    SUPPLIER_INVOICE_VOID(PurPermissions.SUPPLIER_INVOICE_VOID),
}

internal object PurPermissions {
    const val PURCHASE_ORDER_APPROVE = "purchase_order.approve"
    const val PURCHASE_ORDER_APPROVE_UNLIMITED = "purchase_order.approve_unlimited"
    const val PURCHASE_ORDER_CANCEL = "purchase_order.cancel"
    const val PURCHASE_ORDER_CREATE = "purchase_order.create"
    const val PURCHASE_ORDER_READ = "purchase_order.read"
    const val PURCHASE_ORDER_REVIEW = "purchase_order.review"
    const val SUPPLIER_INVOICE_APPROVE = "supplier_invoice.approve"
    const val SUPPLIER_INVOICE_POST = "supplier_invoice.post"
    const val SUPPLIER_INVOICE_READ = "supplier_invoice.read"
    const val SUPPLIER_INVOICE_VOID = "supplier_invoice.void"
}

@Component
internal class PurPermissionCatalog : PermissionCatalog {
    override val permissions = PurPermission.entries
}

/** Registry: ERROR_CODES.md, "PUR". */
internal enum class PurErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-PUR-002: only the creator of a draft changes, submits or cancels it. */
    PUR_NOT_DRAFT_CREATOR(403),

    /** BR-PUR-002: the action is not allowed in the order's status; `params.status`. */
    PUR_ORDER_STATUS_INVALID(409),

    /** BR-PUR-003: above the threshold with no quote reference; `params.threshold`, `params.total`. */
    PUR_QUOTE_REFERENCE_REQUIRED(422),

    /** BR-PUR-006: the branch, cost centre or a product became inactive since the draft was saved; `params.fields`. */
    PUR_REFERENCE_INACTIVE(422),

    /** BR-PUR-007: the order's supplier is not ACTIVO; `params.supplier` (code), `params.status`. */
    PUR_SUPPLIER_NOT_ACTIVE(422),

    /** BR-PUR-002 as revised (slice 12c): a supplier invoice billing the order waits for its authorisation; `params.invoice`. */
    PUR_ORDER_HAS_WAITING_INVOICE(409),

    /** BR-PUR-010: the invoice named is not one of the order's in DIFERENCIA_RECHAZADA. */
    PUR_REVISION_NOT_ALLOWED(422),

    /** BR-PUR-010: a revision of the order is pending; `params.revision`. */
    PUR_REVISION_PENDING(409),

    /** BR-PUR-010: a changed line's quantity is below what its posted invoices bill; `params.line`, `params.posted` (base thousandths). */
    PUR_REVISION_BELOW_BILLED(422),

    /** BR-PUR-010: the action is not allowed in the revision's status; `params.status`. */
    PUR_REVISION_STATUS_INVALID(409),
    ;

    override val code: String get() = name
}
