package com.bbacore.association.aso

import com.bbacore.kernel.ErrorCode
import com.bbacore.kernel.PermissionCode
import com.bbacore.platform.api.security.PermissionCatalog
import org.springframework.stereotype.Component

/** Registry: ERROR_CODES.md, "ASO". */
internal enum class AsoErrorCode(
    override val httpStatus: Int,
) : ErrorCode {
    /** BR-ASO-004: the member has no bank details to verify; none to disburse by transfer. */
    ASO_BANK_MISSING(422),

    /** BR-ASO-004: the member's bank details are verified already. */
    ASO_BANK_ALREADY_VERIFIED(409),

    /** BR-ASO-004, BR-APR-002: whoever last set the bank details does not verify them; `params.reason` `setBy`. */
    ASO_BANK_VERIFIER_NOT_INDEPENDENT(422),

    /** BR-ASO-003: the employer's code or the legacy code is another member's; `params.field`. */
    ASO_EMPLOYER_CODE_DUPLICATE(409),

    /** BR-ASO-014: the loan's amount is under one cent for each instalment; `params.amount`, `params.instalments`. */
    ASO_AMOUNT_BELOW_TERM(422),

    /** BR-ASO-012: a loan quote is saved with a free rate or a band that has no rate; only a simulation may. Raised by the quote's save and change (UC-ASO-040, UC-ASO-041). */
    ASO_RATE_NOT_FORMALISABLE(422),

    /** BR-ASO-014: an instalment (a given fee or an override) pays less than its interest; `params.instalment`, `params.interest` (cents). */
    ASO_INSTALMENT_BELOW_INTEREST(422),

    /** BR-ASO-014: an instalment would settle the loan before its term; `params.instalment`. */
    ASO_PLAN_SETTLES_EARLY(422),

    /** BR-ASO-011: a single payment is disbursed outside its season; `params.product`, `params.month` (1-12). */
    ASO_SEASON_INVALID(422),

    /** BR-ASO-011: the term is outside the product's range; `params.product`, `params.min`, `params.max` (months). */
    ASO_TERM_OUT_OF_RANGE(422),

    /** BR-ASO-012: a vehicle loan has no documented note. */
    ASO_VEHICLE_NOTE_REQUIRED(422),

    /** BR-ASO-007: the employer's contribution is over 300 bps of the month's salary; `params.max` (cents). */
    ASO_EMPLOYER_OVER_LIMIT(422),

    /** BR-ASO-005: a limit of the payroll instruction is broken; `params.limit` `ORDINARY_MIN`, `EXTRA_CAP`, `TOTAL_OVER_SALARY` or `OTHER_LABEL`. */
    ASO_INSTRUCTION_LIMITS(422),

    /** BR-ASO-005: the instruction's month is before the member's last one; `params.last`. */
    ASO_INSTRUCTION_MONTH_BACKWARDS(422),

    /** BR-ASO-007: the month has a live payroll record of the member already; `params.month`. */
    ASO_PAYROLL_SAVING_DUPLICATE(409),

    /** BR-ASO-003: the status and the dates of the member do not agree, or a record dates before the affiliation; `params.rule`. */
    ASO_MEMBER_DATES_INVALID(422),

    /** BR-ASO-003, BR-ASO-005: the member is not `ACTIVO`; `params.status`. */
    ASO_MEMBER_NOT_ACTIVE(422),

    /** BR-ASO-001: the company has no association settings, so it is not an association. */
    ASO_NOT_ENABLED(409),

    /** BR-ASO-009: the year has no `RENDIMIENTO_AHORRO` agreement and the request gave no scenario rate (`params.year`); BR-ASO-012: a loan's tariff band has no rate at the disbursement date (`params.band`). */
    ASO_RATE_UNDEFINED(422),

    /** BR-ASO-010: an agreement of the band has this act reference and date already. */
    ASO_RATE_AGREEMENT_DUPLICATE(409),

    /** BR-ASO-010: a later agreement of the band exists; `params.effectiveOn`. */
    ASO_RATE_LATER_AGREEMENT(409),

    /** BR-ASO-010: the rate is the one in force; `params.rateBps`. */
    ASO_RATE_UNCHANGED(422),

    /** BR-ASO-008: the record (or the void) would take a running balance below zero; `params.kind` `ORDINARY` or `EXTRAORDINARY`, `params.date` the first date. */
    ASO_SAVING_BELOW_ZERO(422),

    /** BR-ASO-007: the payroll record differs from what is expected and gives no reason; `params.differences`. */
    ASO_SAVING_DIFFERENCE_REASON(422),

    /** UC-ASO-025: the record is posted to the ledger or already void, so it is not voided here; `params.reason` `POSTED` or `VOIDED`. */
    ASO_SAVING_POSTED(409),

    /** BR-ASO-015, BR-ASO-017: the planned disbursement date is before today (at the reception, or at the approval); `params.date`, `params.today`. Raised by S4 stage 1c-B. */
    ASO_DATE_PASSED(422),

    /** BR-ASO-015: the loan's status does not allow the action; `params.status`, `params.action` (`UPDATE`, `DISCARD`, `PROMISSORY_ISSUE`, `DOCUMENT`, ...), `params.kind` with a document. */
    ASO_LOAN_STATUS_INVALID(409),

    /** BR-ASO-017: the member's identity is not what it was at the reception. Raised by S4 stage 1c-B (UC-ASO-045). */
    ASO_MEMBER_CHANGED(409),

    /** BR-ASO-018: the loan's pagaré is issued already; `params.number` (`PG-YYYY-NNNNNN`). */
    ASO_PROMISSORY_ALREADY_ISSUED(409),

    /** BR-ASO-015: another loan of the company holds the request reference. Raised by S4 stage 1c-B (UC-ASO-044). */
    ASO_REQUEST_REFERENCE_DUPLICATE(409),

    /** BR-ASO-015, BR-ASO-017: the terms are no longer the ones quoted; `params.reason` `RATE` or `DATE`. Raised by S4 stage 1c-B (UC-ASO-044, UC-ASO-045). */
    ASO_TERMS_CHANGED(409),

    /** BR-ASO-019: the contract's signed reference is the loan's own request reference or another loan's; `params.reason` `REQUEST` or `LOAN`, `params.folio` with `LOAN`. UC-ASO-049. */
    ASO_CONTRACT_REFERENCE_DUPLICATE(409),

    /** BR-ASO-019: the loan holds its signed pagaré already (it is filed once). UC-ASO-049, UC-ASO-059. */
    ASO_PROMISSORY_ALREADY_FILED(409),

    /** BR-ASO-019: the signed pagaré's SHA-256 is another live loan's; `params.folio`. UC-ASO-049. */
    ASO_PROMISSORY_DUPLICATE(409),

    /** BR-ASO-020: the stored signed pagaré's SHA-256 is no longer the one filed. UC-ASO-050. */
    ASO_PROMISSORY_HASH_MISMATCH(409),

    /** BR-ASO-020: the seat signed this release already; `params.seat`. UC-ASO-050. */
    ASO_SEAT_ALREADY_SIGNED(409),

    /** BR-ASO-020: the caller holds several seat codes and named none; `params.seats`. UC-ASO-050. */
    ASO_SEAT_AMBIGUOUS(422),

    /** BR-ASO-019: the signing date is before the pagaré's issue, after the planned disbursement or after today; `params.reason`, `params.min` or `params.max`. UC-ASO-049. */
    ASO_SIGNING_DATE_INVALID(422),

    /** BR-ASO-021: the amount or the date sent is not the order's, or the planned date is after today; `params.field` `AMOUNT` or `DATE`, `params.reason` `FUTURE` with `DATE`. UC-ASO-053. */
    ASO_DISBURSEMENT_MISMATCH(422),

    /** BR-ASO-021, BR-APR-007: the recorder signed the loan's release; `params.seat`. UC-ASO-053. */
    ASO_DISBURSER_NOT_INDEPENDENT(422),

    /** BR-ASO-004, BR-ASO-021: the member's bank details are not verified, so a transfer cannot pay the loan. UC-ASO-053. */
    ASO_BANK_NOT_VERIFIED(422),

    /** BR-ASO-021, BR-ASO-020: the member's bank details are no longer the ones frozen at the release; a transfer is refused. UC-ASO-053. */
    ASO_PAYEE_CHANGED(409),

    /** BR-PAY-042, BR-ASO-021: the member's bank and the paying account's do not fit the method; `params.method`, `params.reason` `UNKNOWN`, `SAME` or `DIFFERENT`. UC-ASO-053. */
    ASO_DESTINATION_BANK(422),

    /** BR-ASO-021: a payment is applied to the loan, so its disbursement is not voided. UC-ASO-054. */
    ASO_DISBURSEMENT_HAS_PAYMENTS(409),

    /** BR-ASO-028, BR-APR-002, BR-APR-007: whoever requested an exception neither decides nor revokes it, the administrator included; `params.action` `DECIDE` or `REVOKE`. UC-ASO-072, UC-ASO-077. */
    ASO_EXCEPTION_DECIDER_NOT_INDEPENDENT(422),

    /** BR-ASO-022, BR-ASO-028: the loan's next instalment has an exception `PENDIENTE` or `AUTORIZADA`; `params.exceptionId`, `params.number`, `params.status`. UC-ASO-069, UC-ASO-071. */
    ASO_EXCEPTION_OPEN(409),

    /** BR-ASO-028: another exception of the company holds the reference (case, accents and repeated spaces ignored); `params.number`. UC-ASO-071. */
    ASO_EXCEPTION_REFERENCE_DUPLICATE(409),

    /** BR-ASO-028: the exception's status does not allow the action; `params.status`, `params.action` `DECIDE` or `REVOKE`. UC-ASO-072, UC-ASO-077. */
    ASO_EXCEPTION_STATUS_INVALID(409),

    /** BR-ASO-022, BR-ASO-023: an extra capital payment of the whole balance while interest is due; `params.interestDue` (cents). UC-ASO-069. */
    ASO_INTEREST_DUE_FIRST(422),

    /** BR-ASO-022, BR-ASO-024, BR-ASO-028: an open lot (`EMITIDO` or `ENVIADO`) holds the loan; `params.lotId`, `params.number`. UC-ASO-054, 069, 070, 071, 072, 077. */
    ASO_LOAN_IN_OPEN_LOT(409),

    /** BR-ASO-025, BR-ASO-026: the file's SHA-256 is another lot's applied return; `params.lot`. UC-ASO-065, UC-ASO-066. */
    ASO_LOT_FILE_ALREADY_APPLIED(409),

    /** BR-ASO-024, BR-ASO-026: the loans are not the ones previewed, or not as the lot froze them; `params.count`, `params.loanIds`. UC-ASO-061, UC-ASO-066. */
    ASO_LOT_LOANS_CHANGED(409),

    /** BR-ASO-024, BR-ASO-025: the lot's sending is not recorded; `params.status`. UC-ASO-065, 066, 074. */
    ASO_LOT_NOT_SENT(409),

    /** BR-ASO-024: the month has a lot `EMITIDO` or `ENVIADO`; `params.lotId`, `params.number`, `params.status`. UC-ASO-061. */
    ASO_LOT_OPEN_FOR_MONTH(409),

    /** BR-ASO-024, BR-ASO-028: an exception due in the month is still `PENDIENTE`; `params.count`, `params.exceptionIds`. UC-ASO-061. */
    ASO_LOT_PENDING_EXCEPTIONS(409),

    /** BR-ASO-025: HR's return has errors or cannot be read; `params.returnId`, `params.cells`, `params.count`. UC-ASO-065, UC-ASO-066. */
    ASO_LOT_RETURN_INVALID(422),

    /** BR-ASO-024..027: the lot's status does not allow the action; `params.status`, `params.action`, `params.reason`. UC-ASO-064..068, 074, 076. */
    ASO_LOT_STATUS_INVALID(409),

    /** BR-ASO-025, BR-ASO-026: the rows' deducted amounts do not add up to the payroll entry's total; `params.expected`, `params.actual` (cents). UC-ASO-065, UC-ASO-066. */
    ASO_LOT_TOTAL_MISMATCH(422),

    /** BR-ASO-022, BR-ASO-025: the payment's date is before the loan's last movement; `params.lastOn`, `params.paidOn`. UC-ASO-065, 066, 069. */
    ASO_PAYMENT_DATE_BACKWARDS(422),

    /** BR-ASO-022: an instalment payment below the planned amount gives no reason; `params.planned` (cents). UC-ASO-069. */
    ASO_PAYMENT_DIFFERENCE_REASON(422),

    /** BR-ASO-022: the kind does not apply (no instalment left to take, no arrears); `params.kind`, `params.reason` `NO_INSTALMENT` or `NO_ARREARS`. UC-ASO-069. */
    ASO_PAYMENT_KIND_INVALID(422),

    /** BR-ASO-022: the payment is over the planned instalment, the arrears or the balance; `params.max` (cents). UC-ASO-069. */
    ASO_PAYMENT_OVER_PLANNED(422),

    /** BR-ASO-022, BR-ASO-025: the reference is a live payment's of the loan or its disbursement's; `params.number`. UC-ASO-065, 066, 069. */
    ASO_PAYMENT_REFERENCE_DUPLICATE(409),

    /** BR-ASO-022, BR-ASO-023: the payment is not voided; `params.reason` `ALREADY_VOIDED`, `FROM_LOT`, `POSTED`, `NOT_LAST` or `LOAN_PAID`. UC-ASO-070. */
    ASO_PAYMENT_VOID_REFUSED(409),

    /** BR-ASO-029: the movement is posted already (a second click, another person's posting); `params.entry` is its entry's number. UC-ASO-081. */
    ASO_ALREADY_POSTED(409),

    /** BR-ASO-029: the movement is not posted, so there is no posting to void. UC-ASO-082. */
    ASO_NOT_POSTED(409),

    /** BR-ASO-029: the movement is not posted on its own; `params.reason` `FROM_LOT` (a lot's payment posts with its lot), `NOT_LIVE` (voided, or a lot not applied) or `NO_AMOUNT` (every part is zero). UC-ASO-081. */
    ASO_NOT_POSTABLE(409),

    /** BR-ASO-029: the parts of the movement do not add up to its total; `params.expected`, `params.actual` (cents). UC-ASO-081. */
    ASO_POSTING_PARTS_MISMATCH(422),
    ;

    override val code: String get() = name
}

/** Registry: PERMISSIONS.md, "ASO". [AsoPermissions] holds the same codes as constants, which is what `@RequiresPermission` takes. */
internal enum class AsoPermission(
    override val code: String,
) : PermissionCode {
    CREDIT_APPROVE(AsoPermissions.CREDIT_APPROVE),
    CREDIT_APPROVE_UNLIMITED(AsoPermissions.CREDIT_APPROVE_UNLIMITED),
    DISBURSEMENT_CREATE(AsoPermissions.DISBURSEMENT_CREATE),
    DISBURSEMENT_READ(AsoPermissions.DISBURSEMENT_READ),
    DISBURSEMENT_VOID(AsoPermissions.DISBURSEMENT_VOID),
    ENTRY_POST(AsoPermissions.ENTRY_POST),
    ENTRY_READ(AsoPermissions.ENTRY_READ),
    ENTRY_VOID(AsoPermissions.ENTRY_VOID),
    EXCEPTION_APPROVE(AsoPermissions.EXCEPTION_APPROVE),
    EXCEPTION_APPROVE_UNLIMITED(AsoPermissions.EXCEPTION_APPROVE_UNLIMITED),
    EXCEPTION_CREATE(AsoPermissions.EXCEPTION_CREATE),
    LOAN_ANALYZE(AsoPermissions.LOAN_ANALYZE),
    LOAN_CREATE(AsoPermissions.LOAN_CREATE),
    LOAN_READ(AsoPermissions.LOAN_READ),
    LOT_APPROVE(AsoPermissions.LOT_APPROVE),
    LOT_CANCEL(AsoPermissions.LOT_CANCEL),
    LOT_CREATE(AsoPermissions.LOT_CREATE),
    LOT_READ(AsoPermissions.LOT_READ),
    MEMBER_BANK_READ(AsoPermissions.MEMBER_BANK_READ),
    MEMBER_CREATE(AsoPermissions.MEMBER_CREATE),
    MEMBER_READ(AsoPermissions.MEMBER_READ),
    MEMBER_UPDATE(AsoPermissions.MEMBER_UPDATE),
    MEMBER_VERIFY(AsoPermissions.MEMBER_VERIFY),
    PAYMENT_CREATE(AsoPermissions.PAYMENT_CREATE),
    PAYMENT_VOID(AsoPermissions.PAYMENT_VOID),
    POLICY_UPDATE(AsoPermissions.POLICY_UPDATE),
    REPORT_READ(AsoPermissions.REPORT_READ),
    RELEASE_SIGN_PRESIDENCY(AsoPermissions.RELEASE_SIGN_PRESIDENCY),
    RELEASE_SIGN_TREASURY(AsoPermissions.RELEASE_SIGN_TREASURY),
    RELEASE_SIGN_VICE_PRESIDENCY(AsoPermissions.RELEASE_SIGN_VICE_PRESIDENCY),
    SAVING_CREATE(AsoPermissions.SAVING_CREATE),
    SAVING_VOID(AsoPermissions.SAVING_VOID),
    SETTINGS_UPDATE(AsoPermissions.SETTINGS_UPDATE),
}

internal object AsoPermissions {
    const val CREDIT_APPROVE = "association_credit.approve"
    const val CREDIT_APPROVE_UNLIMITED = "association_credit.approve_unlimited"
    const val DISBURSEMENT_CREATE = "association_disbursement.create"
    const val DISBURSEMENT_READ = "association_disbursement.read"
    const val DISBURSEMENT_VOID = "association_disbursement.void"
    const val ENTRY_POST = "association_entry.post"
    const val ENTRY_READ = "association_entry.read"
    const val ENTRY_VOID = "association_entry.void"
    const val EXCEPTION_APPROVE = "association_exception.approve"
    const val EXCEPTION_APPROVE_UNLIMITED = "association_exception.approve_unlimited"
    const val EXCEPTION_CREATE = "association_exception.create"
    const val LOAN_ANALYZE = "association_loan.analyze"
    const val LOAN_CREATE = "association_loan.create"
    const val LOAN_READ = "association_loan.read"
    const val LOT_APPROVE = "association_lot.approve"
    const val LOT_CANCEL = "association_lot.cancel"
    const val LOT_CREATE = "association_lot.create"
    const val LOT_READ = "association_lot.read"
    const val MEMBER_BANK_READ = "association_member.bank_read"
    const val MEMBER_CREATE = "association_member.create"
    const val MEMBER_READ = "association_member.read"
    const val MEMBER_UPDATE = "association_member.update"
    const val MEMBER_VERIFY = "association_member.verify"
    const val PAYMENT_CREATE = "association_payment.create"
    const val PAYMENT_VOID = "association_payment.void"
    const val POLICY_UPDATE = "association_policy.update"
    const val REPORT_READ = "association_report.read"
    const val RELEASE_SIGN_PRESIDENCY = "association_release.sign_presidency"
    const val RELEASE_SIGN_TREASURY = "association_release.sign_treasury"
    const val RELEASE_SIGN_VICE_PRESIDENCY = "association_release.sign_vice_presidency"
    const val SAVING_CREATE = "association_saving.create"
    const val SAVING_VOID = "association_saving.void"
    const val SETTINGS_UPDATE = "association_settings.update"

    /** BR-ASO-033: the seats of the authorisation matrix, each the code its officers hold. */
    val SEATS =
        listOf(
            "PRESIDENCIA" to RELEASE_SIGN_PRESIDENCY,
            "VICEPRESIDENCIA" to RELEASE_SIGN_VICE_PRESIDENCY,
            "TESORERIA" to RELEASE_SIGN_TREASURY,
            "GERENCIA" to CREDIT_APPROVE,
            "JUNTA" to CREDIT_APPROVE_UNLIMITED,
        )
}

@Component
internal class AsoPermissionCatalog : PermissionCatalog {
    override val permissions = AsoPermission.entries
}
