package com.bbacore.purchasing.pay

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/**
 * Registry: PERMISSIONS.md, "PAY". [PayPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes:
 * the payables aging and the supplier payments (UC-PAY-005..011). The supplier invoices' codes are under "PUR" (`PurPermission`).
 */
internal enum class PayPermission(
    override val code: String,
) : PermissionCode {
    ADVANCE_CANCEL(PayPermissions.ADVANCE_CANCEL),
    ADVANCE_CREATE(PayPermissions.ADVANCE_CREATE),
    ADVANCE_READ(PayPermissions.ADVANCE_READ),
    ADVANCE_REFUND_CREATE(PayPermissions.ADVANCE_REFUND_CREATE),
    ADVANCE_REFUND_VOID(PayPermissions.ADVANCE_REFUND_VOID),
    ISR_WITHHOLDING_UPDATE(PayPermissions.ISR_WITHHOLDING_UPDATE),
    PAYMENT_APPROVE(PayPermissions.PAYMENT_APPROVE),
    PAYMENT_PREPARE(PayPermissions.PAYMENT_PREPARE),
    PAYMENT_READ(PayPermissions.PAYMENT_READ),
    PAYMENT_REFERENCE_UPDATE(PayPermissions.PAYMENT_REFERENCE_UPDATE),
    PAYMENT_SETTING_UPDATE(PayPermissions.PAYMENT_SETTING_UPDATE),
    PAYMENT_VOID(PayPermissions.PAYMENT_VOID),
    EXPENSE_REPORT_APPROVE(PayPermissions.EXPENSE_REPORT_APPROVE),
    EXPENSE_REPORT_CREATE(PayPermissions.EXPENSE_REPORT_CREATE),
    EXPENSE_REPORT_VOID(PayPermissions.EXPENSE_REPORT_VOID),
    PETTY_CASH_OPERATE(PayPermissions.PETTY_CASH_OPERATE),
    SUPPLIER_REGULARISATION_APPROVE(PayPermissions.SUPPLIER_REGULARISATION_APPROVE),
    SUPPLIER_REGULARISATION_REQUEST(PayPermissions.SUPPLIER_REGULARISATION_REQUEST),
    SUPPLIER_REGULARISATION_VOID(PayPermissions.SUPPLIER_REGULARISATION_VOID),
}

internal object PayPermissions {
    const val ADVANCE_CANCEL = "advance.cancel"
    const val ADVANCE_CREATE = "advance.create"
    const val ADVANCE_READ = "advance.read"
    const val ADVANCE_REFUND_CREATE = "advance_refund.create"
    const val ADVANCE_REFUND_VOID = "advance_refund.void"
    const val ISR_WITHHOLDING_UPDATE = "isr_withholding.update"
    const val PAYMENT_APPROVE = "payment.approve"
    const val PAYMENT_PREPARE = "payment.prepare"
    const val PAYMENT_READ = "payment.read"
    const val PAYMENT_REFERENCE_UPDATE = "payment_reference.update"
    const val PAYMENT_SETTING_UPDATE = "payment_setting.update"
    const val PAYMENT_VOID = "payment.void"
    const val EXPENSE_REPORT_APPROVE = "expense_report.approve"
    const val EXPENSE_REPORT_CREATE = "expense_report.create"
    const val EXPENSE_REPORT_VOID = "expense_report.void"
    const val PETTY_CASH_OPERATE = "petty_cash.operate"

    /** Declared by `treasury` (UC-TRE-032, UC-TRE-033), which `purchasing` may use: the vouchers' list asks it too (UC-PAY-049). */
    const val PETTY_CASH_READ = "petty_cash.read"
    const val SUPPLIER_REGULARISATION_APPROVE = "supplier_regularisation.approve"
    const val SUPPLIER_REGULARISATION_REQUEST = "supplier_regularisation.request"
    const val SUPPLIER_REGULARISATION_VOID = "supplier_regularisation.void"
}

@Component
internal class PayPermissionCatalog : PermissionCatalog {
    override val permissions = PayPermission.entries
}

/** Registry: ERROR_CODES.md, "PAY": the supplier invoices' and payables' (UC-PAY-001..005) and the supplier payments' (UC-PAY-006..011). */
internal enum class PayErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /**
     * BR-PAY-013: a payment's amount is above the invoice's balance less its other pending payments; `params.line` (1-based),
     * `invoice` (number), `balance`, `pending`, `amount` (cents).
     */
    PAY_AMOUNT_ABOVE_BALANCE(422),

    /**
     * BR-PAY-043 (slice 14b-5): an adjustment line's account cannot take it; `params.line` (the adjustment's 1-based position in
     * `adjustments`) and `params.reason`: `NOT_POSTING`, `INACTIVE`, `SYSTEM_ROLE` (a system role, a subledger group or an item's
     * account), `HELD` (a bank account's, a bank movement's other side or an item's), `GROUP` (a group the payment settings exclude).
     * UC-PAY-008 E17, UC-PAY-009 E17.
     */
    PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED(422),

    /**
     * BR-PAY-045 (slice 14c-1): the supplier has an open advance and the invoice neither applies one nor says it is independent of
     * them (`independentOfAdvance`, N-13 a); `params.advances` (the open advances' numbers) (UC-PAY-003 E24).
     */
    PAY_ADVANCE_CONFIRMATION_REQUIRED(422),

    /**
     * BR-PAY-045: the advance is held. A payment pending approval already pays it, so another payment cannot name it and it cannot be
     * cancelled (UC-PAY-008 E16, UC-PAY-009 E14, UC-PAY-040 E4; `params.document`, that payment's number); or (stages b and c) an
     * invoice applies it or a refund returns part of it, so the payment that paid it is not voided; or (BR-PAY-054) a run of payroll
     * counts a salary advance (`params.document`, the run's number). `params.advance`.
     */
    PAY_ADVANCE_IN_USE(409),

    /**
     * BR-PAY-045, BR-PAY-032: the advance cannot go on this document; `params.reason`: `SUPPLIER` (another supplier's), `BRANCH`
     * (another branch's), `KIND` (an import's or an employee's on an invoice), `ORDER` (an order's advance on an invoice of another
     * order); `params.advance` (number).
     */
    PAY_ADVANCE_NOT_ALLOWED(422),
    PAY_EMPLOYEE_NOT_ACTIVE(422),

    /** BR-PAY-045: the action is not allowed in the advance's status; `params.status`, `params.advance` (number). */
    PAY_ADVANCE_STATUS_INVALID(409),

    /** BR-PAY-018: the bank account's ledger account changed since the payment was prepared. */
    PAY_BANK_ACCOUNT_CHANGED(409),

    /** BR-PAY-006: the payment's bank account was deactivated since it was prepared. */
    PAY_BANK_ACCOUNT_INACTIVE(422),

    /** BR-PAY-018, BR-PAY-043: the bank amount (the total less the ISR plus the advances and the adjustment debits less the credits) is not above 0. */
    PAY_BANK_AMOUNT_NOT_POSITIVE(422),

    /** BR-PAY-015: an electronic payment for a supplier whose bank details are not verified; `params.method`. */
    PAY_BANK_NOT_VERIFIED(422),

    /**
     * BR-PAY-016: another payment of the bank account that is not rejected has the cheque number; `params.payment` (number), absent
     * when two preparations raced and the index refused the second.
     */
    PAY_CHEQUE_DUPLICATE(409),

    /**
     * BR-PAY-042 (slice 14b-5): the payee's bank and the paying account's do not fit the method; `params.method` (`ACH` or
     * `ELECTRONICO`) and `params.reason`: `UNKNOWN` (either bank has no code), `SAME` (an ACH to the paying account's own bank),
     * `DIFFERENT` (an electronic payment to another bank). UC-PAY-008 E18, UC-PAY-009 E18.
     */
    PAY_DESTINATION_BANK(422),

    /** BR-PAY-003: the balance plus the invoice's total is above the credit limit; `params.limit`, `balance`, `total` (cents). */
    PAY_CREDIT_LIMIT_EXCEEDED(422),

    /**
     * BR-PAY-002 (widened 2026-11-28): a live invoice of the company, of any supplier, carries the DTE authorisation;
     * `params.invoice` (its number), absent when two records raced and `supplier_invoice_dte_authorization_uq` refused the second.
     */
    PAY_DUPLICATE_AUTHORIZATION(409),

    /**
     * BR-PAY-022 (slice 12c): the differences of the waiting invoice with its order are not those its round was opened on, so the
     * decision is refused; nothing is saved.
     */
    PAY_DIFFERENCES_CHANGED(409),

    /**
     * BR-PUR-010 (slice 12c stage 4): the invoice bills an order with a pending revision, which takes no new invoice nor a
     * comparison until it is decided; `params.revision`.
     */
    PAY_ORDER_UNDER_REVISION(409),

    /** BR-PAY-023: a rejected invoice that names no order is not compared again (it is discarded and recorded anew); UC-PAY-014. */
    PAY_INVOICE_WITHOUT_ORDER(422),

    /** BR-PAY-002: a live invoice of the supplier has the DTE series and number; `params.invoice` (its number). */
    PAY_DUPLICATE_INVOICE(409),

    /** BR-SUP-022: the supplier is `EXTERIOR`, whose invoices wait for slice 16; UC-PAY-003 E21. */
    PAY_FOREIGN_SUPPLIER_NOT_AVAILABLE(422),

    /** BR-PUR-022, BR-INT-003 (slice 16b): no rate of the invoice's date or the 7 days before it; `params.date`; UC-PAY-003 E27. */
    PAY_RATE_MISSING(422),

    /**
     * BR-PAY-026 (c-91 b): a payment line on an invoice whose ISR suggestion is above 0 does not pay the invoice whole, or another
     * pending or posted payment names the invoice; `params.line` (1-based), `invoice` (number), `total`, `isr` (cents).
     */
    PAY_ISR_FULL_PAYMENT_REQUIRED(422),

    /**
     * BR-PAY-028: a withholding of the payment is `EN_PAGO_SAT` or `PAGADA_SAT`, named by a payment to SAT that is pending or
     * posted; `params.satPayment` (its number), `params.status`.
     */
    PAY_ISR_WITHHELD_PAID(409),

    /** BR-PAY-011: a posted payment applies to the invoice; `params.balance`, `params.total`. */
    PAY_INVOICE_PAID(409),

    /**
     * BR-PAY-050, BR-PAY-049 (slice 14d-1): the invoice a debit or credit note cites is not one it may; `params.reason`: `SUPPLIER`
     * (another supplier's or none), `STATUS` (not posted), `DATE` (dated after the note), `LINES` (a debit note has expense lines only),
     * `ORDER` (a debit note has no purchase order), `BRANCH` (a credit note keeps its invoice's branch).
     */
    PAY_CITED_INVOICE_INVALID(422),

    /** BR-PAY-049: a credit note returns more of an invoice line than it holds, with the live notes before it; `params`: line, available. */
    PAY_RETURN_ABOVE_LINE(422),

    /** BR-PAY-049, BR-PAY-050: the invoice has a live credit note or debit note, so it is not voided; `params.note`. */
    PAY_CREDIT_NOTE_IN_USE(409),

    /** BR-PAY-049: the credit note is not `CONTABILIZADA`; `params.status`. */
    PAY_CREDIT_NOTE_STATUS_INVALID(409),

    /**
     * BR-PAY-052 (slice 14d-2): a note's debit balance or payable is held by a payment pending approval or posted, so the note is not
     * voided (a regularisation note's, UC-PAY-059 E4, or a credit note's, UC-PAY-053 E5); `params.note` (its number), `params.payment`
     * (that payment's number).
     */
    PAY_NOTE_HELD(409),

    /**
     * BR-PAY-052: an offset or an `ABONO` application is above what its source still holds, less what the source's other payments
     * hold; `params.line`, `source` (the note's number), `open`, `amount` (cents). UC-PAY-008 E20, UC-PAY-009 E19.
     */
    PAY_OFFSET_ABOVE_OPEN(422),

    /** BR-PAY-052: an offset or an `ABONO` application needs a line of the payment that applies an invoice (V231 offsetEligible125). */
    PAY_OFFSET_REQUIRES_INVOICE(422),

    /** BR-PAY-047: the expense report is not in a status the action allows; `params.status`. UC-PAY-044, 045, 046. */
    PAY_REPORT_STATUS_INVALID(409),

    /** BR-PAY-047: the advance already has a pending or posted report; `params.report` (its number). UC-PAY-043. */
    PAY_REPORT_ADVANCE_HAS_REPORT(409),

    /** BR-PAY-047: the receipts of a report are above what the advance still holds; `params.available` (cents). UC-PAY-043, UC-PAY-044. */
    PAY_REPORT_ABOVE_BALANCE(422),

    /** BR-PAY-047: the advance would keep a balance after the report; it is refunded or applied first; `params.balance` (cents). UC-PAY-044. */
    PAY_REPORT_BALANCE_OPEN(409),

    /** BR-PAY-047: the regularisation note is not in a status the action allows; `params.status`. UC-PAY-055, 056, 059, 008. */
    PAY_REGULARISATION_STATUS_INVALID(409),

    /** BR-PAY-011: a payment pending approval applies to the invoice; `params.payment` (number). */
    PAY_INVOICE_PAYMENT_PENDING(409),

    /** BR-PAY-011, BR-PAY-006: the action is not allowed in the invoice's status; `params.status`, and for a payment `params.invoice`. */
    PAY_INVOICE_STATUS_INVALID(409),

    /** BR-PUR-005: the order is neither APROBADA nor FACTURADA_PARCIAL; `params.status`. */
    PAY_ORDER_NOT_OPEN(409),

    /** BR-PAY-020: the supplier's bank details (the payee) changed since the payment was prepared. */
    PAY_PAYEE_CHANGED(409),

    /** BR-PAY-017, BR-PAY-019: the action is not allowed in the supplier payment's status; `params.status`. */
    PAY_PAYMENT_STATUS_INVALID(409),

    /**
     * BR-PAY-029: the bank reference of a payment to SAT, or of an ACH or electronic supplier payment, is frozen, its entry having
     * been matched in a bank reconciliation (UC-PAY-024 E5, UC-PAY-025 E5); or (BR-PAY-054, UC-PAY-072 E5) a salary advance's payment
     * whose advance payroll counts in a run (`params.reason` `PAYROLL`, `params.document` the run's number).
     */
    PAY_REFERENCE_FROZEN(409),

    /**
     * BR-PAY-029: only an ACH or ELECTRONICO supplier payment's reference is completed after posting; a cheque's number and a
     * transfer's reference never change (UC-PAY-025 E7); `params.method`.
     */
    PAY_REFERENCE_METHOD(422),

    /** BR-PAY-031 (slice 14c-1): a refund above the advance's open balance; `params.available` (cents). */
    PAY_REFUND_ABOVE_BALANCE(422),

    /** BR-PAY-031: the action is not allowed in the refund's status; `params.status`. */
    PAY_REFUND_STATUS_INVALID(409),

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

    /** BR-PAY-026: a payment that withholds ISR needs the supplier's "perfil fiscal verificado"; `params.supplier` (code). */
    PAY_SUPPLIER_FISCAL_NOT_VERIFIED(422),

    /** BR-PAY-001: the supplier is not ACTIVO; `params.supplier` (code), `params.status`. */
    PAY_SUPPLIER_NOT_ACTIVE(422),

    /** BR-PAY-012, BR-COA-007: a system role the posting needs names no account; `params.role`. */
    PAY_SYSTEM_ACCOUNT_MISSING(422),

    /** BR-PAY-027: nothing is pending to pay to SAT for the month; `params.month` (`YYYY-MM`) (UC-PAY-020 E4). */
    PAY_SAT_NOTHING_PENDING(422),

    /** BR-PAY-027: a live payment to SAT of the company has the reference; `params.payment` (its number), absent when two raced. */
    PAY_SAT_REFERENCE_DUPLICATE(409),

    /** BR-PAY-027, BR-PAY-029: the action is not allowed in the payment to SAT's status; `params.status`. */
    PAY_SAT_PAYMENT_STATUS_INVALID(409),

    /** BR-TAX-026: the tax type is not one in force on the payment date; `params.taxType`, `params.date` (UC-PAY-020 E10). */
    PAY_SAT_TAX_TYPE_UNKNOWN(422),

    /** BR-PAY-030: the account is not one a tax role of BR-TAX-026 names; `params.accountId` (UC-PAY-020 E12). */
    PAY_SAT_ACCOUNT_NOT_ALLOWED(422),

    /**
     * BR-PAY-027: the month's pending withholdings are not the total and the count the page showed; `params.total` (cents) and
     * `params.count` are the current ones (UC-PAY-020 E5).
     */
    PAY_SAT_TOTAL_CHANGED(409),

    /**
     * BR-PAY-041: a NOFEL invoice's support is not one it may cite; `params.reason`: `SUPPLIER` (another supplier's), `STATUS` (not
     * confirmed, released, or cited by another invoice), `OWNER` (uploaded by another person) (UC-PAY-003 E23); on a review, `STATUS`
     * (the invoice voided or discarded) or `REVIEWED` (reviewed already) (UC-PAY-037 E4).
     */
    PAY_SUPPORT_NOT_ALLOWED(422),

    /** BR-PAY-041: a NOFEL invoice without its `supportFileId` (UC-PAY-003 E22). */
    PAY_SUPPORT_REQUIRED(422),

    /** BR-PAY-041, BR-APR-002: the recorder marks its own invoice's support reviewed (UC-PAY-037 E5). */
    PAY_SUPPORT_REVIEW_BY_RECORDER(409),

    /** BR-PAY-008: IVA credit for a supplier not GENERAL_12; `params.vatRegime`; or on an FPEQ or NOFEL document, `params.dteType`. */
    PAY_VAT_CREDIT_NOT_ALLOWED(422),

    /** BR-PAY-005: the withholding is `ANULADA`, which takes no certificate; `params.status`. */
    PAY_WITHHOLDING_STATUS_INVALID(409),

    /** BR-PAY-010 as narrowed by slice 14a: the supplier's ISR profile is not one the withholding covers; `params.mode`, `params.regime`. */
    PAY_WITHHOLDING_NOT_AVAILABLE(422),

    /** BR-PAY-048: only the fund's custodian records or discards its vouchers (403); `params.fund`. UC-PAY-065 E3, UC-PAY-066 E3. */
    PAY_FUND_NOT_CUSTODIAN(403),

    /** BR-TRE-019, BR-PAY-048: the fund is not `ACTIVO`; `params.status`. UC-PAY-065, UC-PAY-043, UC-PAY-008. */
    PAY_FUND_NOT_ACTIVE(409),
    PAY_FUND_CUSTODIAN_APPROVAL(422),

    /**
     * BR-PAY-053 (T-TRE stage 2): the employee may not receive an extraordinary salary advance on the date; `params.reason` is the
     * window's (`NO_FILE`, `FILE_NOT_ACTIVE`, `HIRED_AFTER`, `MONTH_IN_PROCESS`, `PENDING_MOVEMENT`). UC-PAY-071, UC-PAY-062.
     */
    PAY_SALARY_ADVANCE_NOT_ELIGIBLE(422),

    /** BR-PAY-053: the employee paid, through the user linked to them, prepares or approves their own salary advance. UC-PAY-071, UC-PAY-062. */
    PAY_SALARY_ADVANCE_OWN(422),

    /** BR-PAY-048: the payment's employee is not the fund's custodian (no active employee is linked to that user); `params.fund`. UC-PAY-008 E22. */
    PAY_FUND_PAYEE(422),

    /** BR-PAY-048: the fund's open vouchers would exceed its amount; `params.available`, `params.amount` (cents). UC-PAY-065 E5. */
    PAY_FUND_OVER_AMOUNT(422),

    /** BR-PAY-048: a restoring line above what the fund lacks (its amount less its ledger balance); `params.available` (cents). UC-PAY-008 E23. */
    PAY_FUND_RESTORE_ABOVE(422),

    /** BR-PAY-047, BR-PAY-048: a petty-cash report's total is above the fund's ledger balance; `params.available`, `params.total` (cents). UC-PAY-044 E7. */
    PAY_FUND_BALANCE_BELOW(422),

    /** BR-PAY-048: the voucher is not in a status the action allows (discard an open one only); `params.status`. UC-PAY-066 E4. */
    PAY_VOUCHER_STATUS_INVALID(409),

    /** BR-PAY-048: a voucher a petty-cash report names is not an open voucher of its fund; `params.voucher`. UC-PAY-043 E11. */
    PAY_VOUCHER_NOT_OPEN(422),
    ;

    override val code: String get() = name
}
