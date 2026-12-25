package com.bbacore.sales.sal

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/**
 * Registry: PERMISSIONS.md, "SAL". [SalPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes.
 * `sale.review` and `sale.approve` are declared and gate nothing: a sale needs no approval (the user's decision, 2026-11-24). The
 * `receipt.*` codes gate the receipts of `sales.rec` (UC-SAL-007..010, increment 7b-2; `receipt.return`, a returned cheque, UC-SAL-011,
 * increment 10a-2); one enum for the module, as the registry tests read it.
 */
internal enum class SalPermission(
    override val code: String,
) : PermissionCode {
    CUSTOMER_REFUND_APPROVE(SalPermissions.CUSTOMER_REFUND_APPROVE),
    CUSTOMER_REFUND_PREPARE(SalPermissions.CUSTOMER_REFUND_PREPARE),
    CUSTOMER_REFUND_READ(SalPermissions.CUSTOMER_REFUND_READ),
    CUSTOMER_REFUND_VOID(SalPermissions.CUSTOMER_REFUND_VOID),
    RECEIPT_CONFIRM_CHEQUE(SalPermissions.RECEIPT_CONFIRM_CHEQUE),
    RECEIPT_CREATE(SalPermissions.RECEIPT_CREATE),
    RECEIPT_READ(SalPermissions.RECEIPT_READ),
    RECEIPT_RETURN(SalPermissions.RECEIPT_RETURN),
    RECEIPT_VOID(SalPermissions.RECEIPT_VOID),
    CUSTOMER_NOTE_CREATE(SalPermissions.CUSTOMER_NOTE_CREATE),
    CUSTOMER_NOTE_APPROVE(SalPermissions.CUSTOMER_NOTE_APPROVE),
    SALE_NOTE_CREATE(SalPermissions.SALE_NOTE_CREATE),
    SALE_NOTE_AUTHORIZE(SalPermissions.SALE_NOTE_AUTHORIZE),
    PRICE_OVERRIDE_APPROVE(SalPermissions.PRICE_OVERRIDE_APPROVE),
    PRICE_OVERRIDE_READ(SalPermissions.PRICE_OVERRIDE_READ),
    SALE_APPROVE(SalPermissions.SALE_APPROVE),
    SALE_CREATE(SalPermissions.SALE_CREATE),
    SALE_READ(SalPermissions.SALE_READ),
    SALE_REVIEW(SalPermissions.SALE_REVIEW),
    SALE_VOID(SalPermissions.SALE_VOID),
    SALE_VOID_TILL(SalPermissions.SALE_VOID_TILL),
    STORE_CREDIT_PREPARE(SalPermissions.STORE_CREDIT_PREPARE),
    STORE_CREDIT_POST(SalPermissions.STORE_CREDIT_POST),
}

internal object SalPermissions {
    /** V344 T-REF (BR-SAL-051): who sees the refunds to customers and what is owed, prepares and withdraws one, approves or rejects, voids. */
    const val CUSTOMER_REFUND_READ = "customer_refund.read"
    const val CUSTOMER_REFUND_PREPARE = "customer_refund.prepare"
    const val CUSTOMER_REFUND_APPROVE = "customer_refund.approve"
    const val CUSTOMER_REFUND_VOID = "customer_refund.void"

    /** V344:Q3f (BR-SAL-053): who confirms by hand that the bank released a cheque's funds, and removes the confirmation. */
    const val RECEIPT_CONFIRM_CHEQUE = "receipt.confirm_cheque"
    const val RECEIPT_CREATE = "receipt.create"
    const val RECEIPT_READ = "receipt.read"
    const val RECEIPT_RETURN = "receipt.return"
    const val RECEIPT_VOID = "receipt.void"

    /** Slice 15c (BR-SAL-036): who requests, withdraws a customer regularisation note, and who approves, rejects and voids one. */
    const val CUSTOMER_NOTE_CREATE = "customer_note.create"
    const val CUSTOMER_NOTE_APPROVE = "customer_note.approve"

    /** Slice 15d (BR-SAL-002): who requests and withdraws a fiscal credit or debit note, and who authorises or rejects one. */
    const val SALE_NOTE_CREATE = "sale_note.create"
    const val SALE_NOTE_AUTHORIZE = "sale_note.authorize"
    const val SALE_APPROVE = "sale.approve"

    /** V270 T-AR: declared by `partners` (`CliPermission.STORE_CREDIT_READ`), the lower module, and used here for the plans. */
    const val STORE_CREDIT_READ = "store_credit.read"

    /** Slice A2 (BR-SAL-047, BR-SAL-048): who emits the month's batch, loads RR.HH.'s return and reconciles a held invoice, and who applies it. */
    const val STORE_CREDIT_PREPARE = "store_credit.prepare"
    const val STORE_CREDIT_POST = "store_credit.post"
    const val SALE_CREATE = "sale.create"
    const val SALE_READ = "sale.read"
    const val SALE_REVIEW = "sale.review"
    const val SALE_VOID = "sale.void"

    /** V344:R-74a: the store supervisor's void of a cash sale to the consumer final whose cash session is open (UC-SAL-004). */
    const val SALE_VOID_TILL = "sale.void_till"

    /** Slice 12d (BR-SAL-023): who may co-sign a price off the list or a manual discount (UC-AUTH-015), and see them (UC-SAL-013). */
    const val PRICE_OVERRIDE_APPROVE = "price_override.approve"
    const val PRICE_OVERRIDE_READ = "price_override.read"

    /**
     * Treasury's code (PERMISSIONS.md, "TRE"): a cash sale received on a bank account needs it (UC-SAL-003 E17, 2026-11-25), and so
     * does a receipt into one (UC-SAL-009 E4).
     */
    const val BANK_READ = "bank.read"

    /** Inventory's code (PERMISSIONS.md, "INV"): a line's cost is shown only with it (UC-SAL-002). */
    const val STOCK_COST_READ = "stock_cost.read"

    /** The ledger's code (PERMISSIONS.md, "JRN"): a note's entry is shown before it posts only with it (V344:N-108a). */
    const val JOURNAL_READ = "journal.read"
}

@Component
internal class SalPermissionCatalog : PermissionCatalog {
    override val permissions = SalPermission.entries
}

/**
 * Registry: ERROR_CODES.md, "SAL": the sale invoices' (UC-SAL-001..005, `sales.sal`) and the receipts' (UC-SAL-006..010, and their
 * returned cheques, UC-SAL-011..012, `sales.rec`).
 */
internal enum class SalErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /**
     * BR-SAL-034 (slice 14f): an application above the advance's open balance (UC-SAL-003 E29); `params.line` (1-based),
     * `params.advance` (its number), `params.available` (cents).
     */
    SAL_ADVANCE_ABOVE_BALANCE(422),

    /** BR-SAL-034 (slice 14f): an advance a live sale applies is not voided (UC-SAL-004 E19); `params.sales` (their numbers). */
    SAL_ADVANCE_APPLIED(409),

    /**
     * BR-SAL-033, BR-SAL-034 (slice 14f): the advance cannot be applied to this sale (UC-SAL-003 E30); `params.reason` `OTHER_CUSTOMER`,
     * `NOT_CERTIFIED`, `LATER_DATE` or `ADVANCE_SALE` (the sale is itself an advance), `params.line` and `params.advance` but for
     * `ADVANCE_SALE`.
     */
    SAL_ADVANCE_NOT_APPLICABLE(422),

    /** BR-INT-006: no FEL certifier is configured, so no sale is issued or voided. No `Retry-After`. */
    SAL_CERTIFIER_NOT_CONFIGURED(503),

    /**
     * BR-BIL-012 (slice 21b): the contract is not the `INSTITUCIONAL` customer's own contract in force on the sale's date, or a line names
     * a line of another contract, out of force or with no rate; `params.contract` (its reference), `params.line` (1-based, for a line).
     */
    SAL_CONTRACT_NOT_IN_FORCE(422),

    /** BR-SAL-004: the balance plus the sale's total is above the credit limit; `params.limit`, `balance`, `total` (cents). */
    SAL_CREDIT_LIMIT_EXCEEDED(422),

    /** BR-SAL-004: a credit sale to a customer without credit (the consumer final among them); `params.customer` (code). */
    SAL_CREDIT_NOT_ALLOWED(422),

    /** BR-CLI-012: an own account of the customer the posting would use is not allowed; `params.field`, `params.account` (code). */
    SAL_CUSTOMER_ACCOUNT_NOT_ALLOWED(422),

    /** BR-CLI-001: the customer is not ACTIVO; `params.customer` (code), `params.status`. */
    SAL_CUSTOMER_NOT_ACTIVE(422),

    /** BR-SAL-007: the customer's exemption ended before the sale's date; `params.validUntil` (ISO date). */
    SAL_EXEMPTION_EXPIRED(422),

    /** BR-SAL-001, BR-SAL-012: the certifier refused to cancel the DTE; `params.felCode`. */
    SAL_FEL_CANCEL_REFUSED(422),

    /**
     * BR-INT-013: with a real certifier configured, the company has no profile or the sale's branch no active establishment, so the
     * DTE cannot name its issuer; `params.missing` lists `ISSUER` and `ESTABLISHMENT`.
     */
    SAL_FEL_ISSUER_INCOMPLETE(409),

    /** BR-SAL-012: the sale is still pending certification and no DTE is known for it. */
    SAL_FEL_PENDING(409),

    /** BR-TAX-004: a sale to the consumer final at or above the limit; `params.limit`, `params.total` (cents). */
    SAL_FINAL_CONSUMER_LIMIT(422),

    /**
     * BR-POS-012 (slice 15b stage 3): a mixed sale's cash and card parts do not add up to the sale's total; `params.total`,
     * `params.cashAmount`, `params.cardAmount` (cents).
     */
    SAL_MIXED_SUM_MISMATCH(422),

    /**
     * BR-SAL-023, BR-AUTH-011 (slice 12d): a co-signature the sale names was used or expired, or was given for other values;
     * `params.reason` (`USED`, `EXPIRED`, `MISMATCH`) and `params.lineNo`, or `params.field` (`discount`).
     */
    SAL_COSIGNATURE_INVALID(422),

    /**
     * BR-SAL-023, BR-INV-024 (slice 12d): a line's list price moved since its co-signature; `params.lineNo`, `params.listPrice`
     * (cents, the price now). The page asks the supervisor again.
     */
    SAL_LIST_PRICE_CHANGED(409),

    /**
     * BR-SAL-023 (slice 12d): a line priced off its list price, or a manual discount, without a supervisor's co-signature;
     * `params.lineNo` and `params.listPrice` (cents), or `params.field` (`discount`).
     */
    SAL_PRICE_COSIGNATURE_REQUIRED(422),

    /**
     * BR-SAL-036 (slice 15c): the counter account of a customer note is not allowed (UC-SAL-029 E4); `params.reason`: `NOT_POSTING`,
     * `INACTIVE`, `SYSTEM_ROLE`, `BANK`, `SUBLEDGER`, `ITEM` or `REQUIRED_DIMENSION` (and `params.dimension` for the last).
     */
    SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED(422),

    /** BR-SAL-036: an abono's application is above its target's open balance (UC-SAL-029 E6, UC-SAL-030 E5); `params.line`, `document`, `balance`, `amount`. */
    SAL_CUSTOMER_NOTE_ABOVE_BALANCE(422),

    /**
     * BR-SAL-036: not allowed in the note's state (UC-SAL-030..033, and a receipt or an abono naming a cargo that is not posted,
     * UC-SAL-009 E19); `params.status`, and `params.line` and `params.note` for a target.
     */
    SAL_CUSTOMER_NOTE_STATUS_INVALID(409),

    /** BR-SAL-036: a posted receipt or abono applies to the cargo, so it is not voided (UC-SAL-033 E5); `params.collected`, `params.amount` (cents). */
    SAL_CUSTOMER_NOTE_APPLIED(409),

    /**
     * BR-SAL-037: a live customer note (the returned cheque's fee, pending or posted) names the bank movement or the receipt return, so it
     * is not voided until the note is withdrawn or voided (UC-TRE-008, UC-SAL-012); `params.note`, `params.status`.
     */
    SAL_CUSTOMER_NOTE_FEE_HELD(409),

    /** BR-CLI-007: a note to the consumer final could never be collected (UC-SAL-029 E3). */
    SAL_CUSTOMER_NOTE_FINAL_CONSUMER(422),

    /**
     * BR-SAL-037: the bank movement a fee is charged from is not usable (UC-SAL-029 A1 E8); `params.reason`: `OTHER_BANK`,
     * `NOT_DEBIT`, `VOIDED` or `TAKEN`.
     */
    SAL_FEE_MOVEMENT_INVALID(422),

    /** BR-SAL-009: a posted receipt applies to the sale (7b-2); `params.balance`, `params.total` (cents). */
    SAL_HAS_COLLECTIONS(409),

    /**
     * BR-SAL-043 (slice 15d): a live note, or a cancelled one that kept its returned goods in stock, stands on the sale, so it
     * cannot be voided; `params.notes` (the notes' numbers).
     */
    SAL_HAS_NOTES(409),

    /**
     * BR-SAL-048 (UC-SAL-004 E21): the sale has a line in a batch sent to RR.HH. and not yet applied, so it cannot be voided;
     * `params.month` (`YYYY-MM`, the batch's).
     */
    SAL_IN_STORE_CREDIT_BATCH(409),

    /** BR-SAL-017: an application is above the sale's open balance (UC-SAL-009); `params.line`, `sale`, `balance`, `amount`. */
    SAL_RECEIPT_ABOVE_BALANCE(422),

    /**
     * BR-SAL-020, BR-SAL-022: not allowed in the receipt's status (UC-SAL-010; 10a-2: a return of one not `CONTABILIZADO`, UC-SAL-011
     * E5, and a return's void of one not `DEVUELTO`, UC-SAL-012 E4); `params.status`.
     */
    SAL_RECEIPT_STATUS_INVALID(409),

    /** BR-SAL-017: the amount differs from the sum of the applications (UC-SAL-009); `params.amount`, `params.applied` (cents). */
    SAL_RECEIPT_UNAPPLIED(422),

    /** BR-SAL-018, BR-SAL-022: only a receipt received by cheque is returned by the bank (UC-SAL-011 E4); `params.form`. */
    SAL_RETURN_NOT_CHEQUE(422),

    /** BR-SAL-053: only a `CHEQUE` receipt's funds are confirmed (UC-SAL-068, UC-SAL-069); `params.form`. */
    SAL_RECEIPT_NOT_CHEQUE(422),

    /** BR-SAL-053: the cheque's funds are confirmed already (UC-SAL-068 E5). */
    SAL_CHEQUE_ALREADY_CONFIRMED(409),

    /** BR-SAL-053: there is no confirmation to remove (UC-SAL-069 E5). */
    SAL_CHEQUE_NOT_CONFIRMED(409),

    /** BR-SAL-031: a sale converts a quote for another customer (UC-SAL-003 E25); `params.customer` (the quote's customer code). */
    SAL_QUOTE_CUSTOMER_MISMATCH(422),

    /**
     * BR-SAL-030, BR-SAL-031: not allowed in the quote's state (UC-SAL-003 E24, UC-SAL-023 E4, UC-SAL-024 E3); `params.status` (the
     * state as read) and, when converted, `params.sale` (its live sale's number).
     */
    SAL_QUOTE_STATUS_INVALID(409),

    /** BR-SAL-011, BR-SAL-017: a sale a receipt names is not a live certified sale (UC-SAL-009); `params.line`, `sale`, `status`, `felStatus`. */
    SAL_SALE_NOT_COLLECTABLE(409),

    /** Retired 2026-12-15 (V270 slice A3, slice 20f's plan): kept so the code is never reused; nothing raises it. */
    @Deprecated("Retired: slice 20f was removed (V270 slice A3)")
    SAL_PAYROLL_PLAN_INVALID(422),

    /** Retired 2026-12-15 (V270 slice A3, slice 20f's deduction): kept so the code is never reused; nothing raises it. */
    @Deprecated("Retired: slice 20f was removed (V270 slice A3)")
    SAL_SALE_HAS_PAYROLL_DEDUCTION(409),

    /** BR-SAL-010: not allowed in the sale's state; `params.status`, `params.felStatus`. */
    SAL_STATUS_INVALID(409),

    /** BR-SAL-014, BR-SAL-015, BR-SAL-018, BR-COA-007: a system role the sale's or the receipt's posting needs names no account; `params.role`. */
    SAL_SYSTEM_ACCOUNT_MISSING(422),

    /**
     * BR-SAL-035 (slice 14f): a withholding above the IVA agents' rate in force times the sale's IVA (UC-SAL-009 E16); `params.line`,
     * `params.sale`, `params.vat` (cents), `params.rateBp`, `params.max` (cents).
     */
    SAL_VAT_WITHHOLDING_ABOVE_RATE(422),

    /** BR-SAL-035 (slice 14f): a receipt withholds IVA for a customer not marked a withholding agent (UC-SAL-009 E14). */
    SAL_VAT_WITHHOLDING_NOT_AGENT(422),

    /**
     * BR-SAL-035 (slice 14f): another live receipt already withholds the sale's IVA (UC-SAL-009 E15; UC-SAL-012 E12, a returned
     * cheque's withholding that would come back beside a newer one); `params.line`, `params.sale`, `params.receiptId`, `params.receipt`.
     */
    SAL_VAT_WITHHOLDING_TAKEN(409),

    /** BR-SAL-001: today is after the sale's cancellation deadline; `params.until` (ISO date). */
    SAL_VOID_WINDOW_CLOSED(422),

    /** BR-TAX-003, BR-SAL-002: the note's date is more than 60 days after its sale's (UC-SAL-036 E5); `params.deadline` (ISO date). */
    SAL_SALE_NOTE_WINDOW_CLOSED(409),

    /** BR-SAL-044: the note is above what the sale (or a line of it) still carries (UC-SAL-036 E6); `params.available` (cents), `params.line` for a line. */
    SAL_SALE_NOTE_ABOVE_SALE(422),

    /** BR-SAL-044: a total annulment is the sale's whole open total, lines left out (UC-SAL-036 E7); `params.open` (cents). */
    SAL_SALE_NOTE_ANNULMENT_TOTAL(422),

    /**
     * BR-SAL-002, BR-SAL-041: no note on this sale; `params.reason`: `ASSET_SALE`, `FINAL_CONSUMER`, `ADVANCE`, `REJECTED`,
     * `ANNULLED`, `NOT_CERTIFIED`, `FINAL_CONSUMER` (UC-SAL-036 E4, UC-SAL-037).
     */
    SAL_SALE_NOTE_NOT_ALLOWED(409),

    /** BR-SAL-040: the refund form is not allowed here; `params.reason`: `NOT_CREDIT`, `NOT_PAID`, `ABOVE_BALANCE`, `NOT_CASH_SALE`, `CASH_NEEDS_COSIGN`, `ABOVE_CASH`, `FORM_FIELDS`, `CASH_AT_THE_TILL` (UC-SAL-036 E8, UC-SAL-038 E6). */
    SAL_SALE_NOTE_REFUND_NOT_ALLOWED(422),

    /** BR-SAL-039: a returned quantity above what the line sold less the earlier notes' (UC-SAL-036 E9); `params.line`, `params.available` (thousandths). */
    SAL_SALE_NOTE_RETURN_ABOVE_SOLD(422),

    /** BR-SAL-002: not allowed in the note's state (UC-SAL-038..041); `params.status`. */
    SAL_SALE_NOTE_STATUS_INVALID(409),

    /**
     * BR-SAL-052 (T-REF stage 5): a live refund, pending or posted, stands on the sale, so its receipt or abono is not voided, its
     * cheque's confirmation not removed and its credit note not cancelled; `params.refunds` (the refunds' numbers).
     */
    SAL_HAS_REFUNDS(409),

    /** BR-SAL-051: not allowed in the refund's state (UC-SAL-064..067); `params.status`. */
    SAL_REFUND_STATUS_INVALID(409),

    /** BR-SAL-051: the amount is above what can be refunded on the sale (UC-SAL-063, UC-SAL-064); `params.available` (cents). */
    SAL_REFUND_ABOVE_PAYABLE(422),

    /** BR-SAL-051: a credit note of the sale waits for the certifier (UC-SAL-063, UC-SAL-064); `params.notes` (their numbers). */
    SAL_REFUND_NOTE_PENDING(409),

    /**
     * BR-SAL-053: the amount counts a cheque whose funds treasury has not confirmed (UC-SAL-063, UC-SAL-064); `params.receipts` (the
     * waiting receipts' numbers), `params.available` (cents).
     */
    SAL_REFUND_CHEQUE_UNCONFIRMED(409),

    /** Retired 2026-12-15 (V270 slice A3, the batch switch): kept so the code is never reused; nothing raises it. */
    @Deprecated("Retired: slice 20f was removed (V270 slice A3)")
    SAL_STORE_CREDIT_BATCH_OFF(409),

    /** BR-SAL-048 (UC-SAL-053 E2): an unapplied batch exists; `params.month` (`YYYY-MM`). */
    SAL_STORE_CREDIT_BATCH_PENDING(409),

    /** BR-SAL-048 (UC-SAL-053 E3): the month is not after the last batch's, or is after the current month; `params.last` (`YYYY-MM`, or absent). */
    SAL_STORE_CREDIT_MONTH_INVALID(422),

    /** BR-SAL-048 (UC-SAL-053 E4): nothing falls due in the month. */
    SAL_STORE_CREDIT_NOTHING_DUE(422),

    /** BR-SAL-048 (UC-SAL-055): a row of RR.HH.'s return is refused; `params.row` (1-based), `sap`, `group` (`AB`, `SO`) and `reason`. */
    SAL_STORE_CREDIT_RETURN_INVALID(422),

    /** BR-SAL-047, BR-SAL-048 (UC-SAL-055 E4): an invoice of the batch is held since it was sent; `params.sale` (its number). */
    SAL_STORE_CREDIT_INVOICE_CHANGED(409),

    /** BR-SAL-048 (UC-SAL-056 E4): the amount received is not the file's total; `params.file`, `params.received` (cents). */
    SAL_STORE_CREDIT_TOTAL_MISMATCH(422),

    /** BR-SAL-048 (UC-SAL-056 E5): the pay date is outside its bounds; `params.min`, `params.max`. */
    SAL_STORE_CREDIT_PAY_DATE_INVALID(422),

    /** BR-SAL-048, BR-APR-007 (UC-SAL-056 E3): whoever emitted the batch cannot apply its return, ADMIN included. */
    SAL_STORE_CREDIT_EMITTER_NOT_APPLY(403),

    /** BR-SAL-048 (UC-SAL-055 E3, UC-SAL-056 E2): not allowed in the batch's state; `params.status`. */
    SAL_STORE_CREDIT_STATUS_INVALID(409),

    /** BR-SAL-047 (UC-SAL-057 E3): the invoice is not held, or the body does not fit what holds it; `params.reason`. */
    SAL_STORE_CREDIT_HOLD_INVALID(422),
    ;

    override val code: String get() = name
}
