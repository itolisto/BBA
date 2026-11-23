package com.bbacore.purchasing.pay

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/**
 * Registry: PERMISSIONS.md, "PAY". [PayPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes.
 * `payment.prepare` and `payment.approve` are the payments' (increment 6c-2): declared with the module, as the registry asks, and
 * checked by no endpoint yet. The supplier invoices' codes are under "PUR" (`PurPermission`).
 */
internal enum class PayPermission(
    override val code: String,
) : PermissionCode {
    PAYMENT_APPROVE("payment.approve"),
    PAYMENT_PREPARE("payment.prepare"),
    PAYMENT_READ(PayPermissions.PAYMENT_READ),
}

internal object PayPermissions {
    const val PAYMENT_READ = "payment.read"
}

@Component
internal class PayPermissionCatalog : PermissionCatalog {
    override val permissions = PayPermission.entries
}

/** Registry: ERROR_CODES.md, "PAY". */
internal enum class PayErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-PAY-003: the balance plus the invoice's total is above the credit limit; `params.limit`, `balance`, `total` (cents). */
    PAY_CREDIT_LIMIT_EXCEEDED(422),

    /** BR-PAY-002: a live invoice of the supplier has the DTE series and number; `params.invoice` (its number). */
    PAY_DUPLICATE_INVOICE(409),

    /** BR-PAY-011: the invoice has payments (reachable with increment 6c-2); `params.balance`, `params.total`. */
    PAY_INVOICE_PAID(409),

    /** BR-PAY-011: the action is not allowed in the invoice's status; `params.status`. */
    PAY_INVOICE_STATUS_INVALID(409),

    /** BR-PUR-005: the order is neither APROBADA nor FACTURADA_PARCIAL; `params.status`. */
    PAY_ORDER_NOT_OPEN(409),

    /** BR-PUR-004: a line bills more than its order line has pending; `params.line` (1-based), `params.pending` (thousandths). */
    PAY_QUANTITY_ABOVE_PENDING(422),

    /**
     * BR-PAY-011, BR-INV-012: another document moved the product since (a supplier invoice whose stock there is all taken out does
     * not count); `params.line` (1-based), `params.product` (code).
     */
    PAY_STOCK_MOVED(409),

    /**
     * BR-SUP-010: the supplier's own payables or IVA credit account is not beside its role's account; `params.field`
     * (`payablesAccountId`, `vatCreditAccountId`), `params.account` (code).
     */
    PAY_SUPPLIER_ACCOUNT_NOT_ALLOWED(422),

    /** BR-PAY-001: the supplier is not ACTIVO; `params.supplier` (code), `params.status`. */
    PAY_SUPPLIER_NOT_ACTIVE(422),

    /** BR-PAY-012, BR-COA-007: a system role the posting needs names no account; `params.role`. */
    PAY_SYSTEM_ACCOUNT_MISSING(422),

    /** BR-PAY-008: IVA credit for a supplier not GENERAL_12; `params.vatRegime`. */
    PAY_VAT_CREDIT_NOT_ALLOWED(422),

    /** BR-PAY-010: the supplier's ISR must be withheld; `params.mode`, `params.regime`. */
    PAY_WITHHOLDING_NOT_AVAILABLE(422),
    ;

    override val code: String get() = name
}
