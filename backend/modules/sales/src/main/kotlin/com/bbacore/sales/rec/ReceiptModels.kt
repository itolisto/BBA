package com.bbacore.sales.rec

import com.bbacore.platform.api.list.PageInfo
import com.bbacore.sales.sal.FelStatus
import com.bbacore.sales.sal.SaleNoteStatus
import com.bbacore.sales.sal.SaleStatus
import com.bbacore.treasury.api.VoucherKind
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * BR-SAL-020: a receipt posts at once and is voided, never deleted. BR-SAL-022 (10a-2): a cheque receipt the bank returned is DEVUELTO
 * while its return is live, and CONTABILIZADO again once the return is voided.
 */
internal enum class ReceiptStatus { CONTABILIZADO, ANULADO, DEVUELTO }

/** BR-SAL-018: where the money was received: cash into the CASH role's account, or a bank form into one of the company's accounts. */
internal enum class ReceiptForm {
    EFECTIVO,
    TRANSFERENCIA,
    DEPOSITO,
    CHEQUE,
    ;

    val bank: Boolean get() = this != EFECTIVO
}

/**
 * BR-TRE-018 (slice 14b): the kind of voucher a receipt's reference is unique within on its bank account; null for cash and for a
 * customer's cheque, whose number is its drawer bank's (two customers' cheques may share one).
 */
internal fun voucherKindOf(form: ReceiptForm): VoucherKind? =
    when (form) {
        ReceiptForm.TRANSFERENCIA -> VoucherKind.TRANSFERENCIA
        ReceiptForm.DEPOSITO -> VoucherKind.DEPOSITO
        ReceiptForm.EFECTIVO, ReceiptForm.CHEQUE -> null
    }

/** UC-SAL-007 filters. */
internal class ReceiptFilter(
    val customerId: UUID?,
    val statuses: List<ReceiptStatus>,
    val forms: List<ReceiptForm>,
    val bankAccountId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
    /** UC-SAL-007 A2 (BR-SAL-053): true the posted cheques not confirmed, false every other receipt; null both. */
    val awaitingConfirmation: Boolean? = null,
)

/** One application of UC-SAL-009's body, numbered by its place. */
internal class ApplicationCommand(
    /** The credit sale collected, or null when the application collects a cargo ([customerNoteId]): exactly one of the two. */
    val saleId: UUID?,
    /** Cents applied to the document's balance, the IVA withheld included (BR-SAL-017 as revised, slice 14f). */
    val amount: Long,
    /** Slice 14f (BR-SAL-035): the IVA the customer withheld from this sale, with its certificate; null when none (never on a cargo). */
    val vatWithheld: VatWithholdingCommand? = null,
    /** Slice 15c (BR-SAL-017 as revised): the cargo collected, a customer note of kind CARGO that is posted. */
    val customerNoteId: UUID? = null,
    /** Slice 15d stage 5 (BR-SAL-041): the debit note collected, an NDV authorised and certified. */
    val saleNoteId: UUID? = null,
)

/** Slice 14f (BR-SAL-035): the IVA a withholding agent withheld from one sale, with its certificate. */
internal class VatWithholdingCommand(
    val amount: Long,
    val certificateNumber: String,
    val certificateDate: LocalDate,
)

/** UC-SAL-009's body, parsed. */
internal class ReceiptCommand(
    val customerId: UUID,
    val receiptDate: LocalDate,
    val form: ReceiptForm,
    val bankAccountId: UUID?,
    val reference: String?,
    val amount: Long,
    val notes: String?,
    val applications: List<ApplicationCommand>,
    /** 7d (BR-POS-004): the branch where an EFECTIVO receipt's cash is received, whose open session of the recorder counts it. */
    val branchId: UUID? = null,
)

internal data class ReceiptCustomerRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String,
    val status: String,
)

internal data class ReceiptBankAccountRef(
    val id: UUID,
    val name: String,
    val bankName: String,
    val accountNumber: String,
    val active: Boolean,
) {
    companion object {
        /**
         * Stands for a bank form's account in an answer to a session without `bank.read` (the user's decision 2026-11-25, as the sale's
         * `receivedIn.bankAccount`, TC-SAL-008-05): [WithheldBankAccount] leaves the key out, so it is never written.
         */
        val WITHHELD = ReceiptBankAccountRef(UUID(0, 0), "", "", "", false)
    }
}

/** The JSON filter of `bankAccount`: leaves out [ReceiptBankAccountRef.WITHHELD] and keeps the `null` of a cash receipt. */
internal class WithheldBankAccount {
    override fun equals(other: Any?): Boolean = other === ReceiptBankAccountRef.WITHHELD

    override fun hashCode(): Int = 0
}

internal data class ReceiptAccountRef(
    val id: UUID,
    val code: String,
    val name: String,
)

internal data class ReceiptBranchRef(
    val id: UUID,
    val code: String,
    val name: String,
)

@Schema(description = "The cash session that counts an EFECTIVO receipt (BR-POS-004, 7d)")
internal data class ReceiptCashSessionRef(
    val id: UUID,
    @field:Schema(description = "CAJ-YYYY-NNNNNN") val number: String,
    val branch: ReceiptBranchRef,
)

internal data class ReceiptEntryRef(
    val id: UUID,
    val number: String,
    @field:Schema(allowableValues = ["POSTED", "VOIDED"])
    val status: String,
)

internal data class ReceiptReversalRef(
    val id: UUID,
    val number: String,
)

internal data class ReceiptPerson(
    val id: UUID,
    @field:Schema(description = "Null when the user no longer exists in the company")
    val name: String?,
)

@Schema(description = "The sale an application collects, with its balance now (UC-SAL-008)")
internal data class ReceiptSaleRef(
    val id: UUID,
    val number: String,
    val dteSeries: String?,
    val dteNumber: String?,
    val saleDate: LocalDate,
    val dueDate: LocalDate,
    @field:Schema(description = "Cents") val total: Long,
    @field:Schema(description = "Cents: its total less what its posted receipts collected, now (BR-SAL-017)") val balance: Long,
    val status: SaleStatus,
    val felStatus: FelStatus,
)

@Schema(description = "Slice 15c (BR-SAL-017 as revised): the cargo an application collects, with its balance now")
internal data class ReceiptNoteRef(
    val id: UUID,
    val number: String,
    val noteDate: LocalDate,
    val dueDate: LocalDate,
    @field:Schema(description = "Cents") val amount: Long,
    @field:Schema(description = "Cents: its amount less what its posted receipts and abonos collected, now") val balance: Long,
    val status: CustomerNoteStatus,
)

@Schema(description = "Slice 15d stage 5 (BR-SAL-041): the debit note an application collects, with its balance now")
internal data class ReceiptDebitNoteRef(
    val id: UUID,
    val number: String,
    val noteDate: LocalDate,
    val dueDate: LocalDate,
    @field:Schema(description = "Cents") val total: Long,
    @field:Schema(description = "Cents: its total less what its posted receipts collected, now") val balance: Long,
    val status: SaleNoteStatus,
)

@Schema(description = "The part of a receipt applied to one debit note (slice 15d stage 5); numbered with the sales' lines")
internal data class ReceiptDebitApplicationView(
    val lineNo: Int,
    val note: ReceiptDebitNoteRef,
    @field:Schema(description = "Cents applied to the debit note's balance") val amount: Long,
)

@Schema(description = "The part of a receipt applied to one cargo (slice 15c); numbered with the sales' lines")
internal data class ReceiptNoteApplicationView(
    val lineNo: Int,
    val note: ReceiptNoteRef,
    @field:Schema(description = "Cents applied to the cargo's balance") val amount: Long,
)

@Schema(description = "The part of a receipt applied to one sale")
internal data class ReceiptApplicationView(
    val lineNo: Int,
    val sale: ReceiptSaleRef,
    @field:Schema(description = "Cents applied to the sale's balance, the IVA withheld included") val amount: Long,
    @field:Schema(description = "Slice 14f (BR-SAL-035): the IVA the customer withheld from this sale, or null")
    val vatWithheld: VatWithholdingView? = null,
)

@Schema(description = "Slice 14f (BR-SAL-035): the IVA a withholding agent withheld from one sale, with its certificate")
internal data class VatWithholdingView(
    @field:Schema(description = "Cents") val amount: Long,
    val certificateNumber: String,
    val certificateDate: LocalDate,
)

/** UC-SAL-007..010: the receipt's shape. `applications` only on a single receipt (UC-SAL-008 and the writes). */
internal data class ReceiptResponse(
    val id: UUID,
    val number: String,
    val status: ReceiptStatus,
    val customer: ReceiptCustomerRef,
    val receiptDate: LocalDate,
    val currency: String,
    val form: ReceiptForm,
    @field:Schema(
        description =
            "The bank account of a bank form, named only for a holder of bank.read and absent otherwise (the form stays); null for EFECTIVO",
    )
    @field:JsonInclude(JsonInclude.Include.CUSTOM, valueFilter = WithheldBankAccount::class)
    val bankAccount: ReceiptBankAccountRef?,
    @field:Schema(
        description =
            "The account the entry debits, read at recording: the CASH role's, or the bank account's ledger account. A bank form's is " +
                "named only for a holder of bank.read and absent otherwise, as bankAccount (security review M1, 2026-11-25)",
    )
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val debitAccount: ReceiptAccountRef?,
    val reference: String?,
    @field:Schema(description = "Cents: the money received (the entry's line 1)") val amount: Long,
    @field:Schema(
        description = "Slice 14f (BR-SAL-035), cents: the IVA its applications withhold (line 2, Dr VAT_WITHHELD_RECEIVED); 0 when none",
    )
    val vatWithheld: Long,
    val applicationCount: Int,
    val notes: String?,
    val entry: ReceiptEntryRef,
    val reversal: ReceiptReversalRef?,
    @field:Schema(
        description =
            "BR-SAL-053: treasury's confirmation of a CHEQUE receipt's funds, or null; kept as history once DEVUELTO or ANULADO",
    )
    val chequeConfirmation: ChequeConfirmationView? = null,
    @field:Schema(description = "7d: the session that counts an EFECTIVO receipt recorded since, else null")
    val cashSession: ReceiptCashSessionRef?,
    val recordedBy: ReceiptPerson,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: ReceiptPerson?,
    @field:Schema(description = "UC-SAL-008 and the writes only: the applications to sales in order; null in the list")
    val applications: List<ReceiptApplicationView>? = null,
    @field:Schema(description = "Slice 15c, UC-SAL-008 and the writes only: the applications to cargos in order; null in the list")
    val noteApplications: List<ReceiptNoteApplicationView>? = null,
    @field:Schema(
        description = "Slice 15d stage 5, UC-SAL-008 and the writes only: the applications to debit notes in order; null in the list",
    )
    val debitApplications: List<ReceiptDebitApplicationView>? = null,
    @field:Schema(description = "10a-2: the live return of a DEVUELTO receipt (UC-SAL-011), else null")
    @field:JsonProperty("return")
    val liveReturn: ReceiptReturnView? = null,
    @field:Schema(description = "10a-2, UC-SAL-008 and the writes only: every return of the receipt, newest first; null in the list")
    val returns: List<ReceiptReturnView>? = null,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

/** BR-SAL-022 (10a-2): a return is registered at once and voided by another person, never deleted. */
internal enum class ReceiptReturnStatus { REGISTRADA, ANULADA }

@Schema(description = "The statement a return was recorded from, with its month (UC-SAL-011 A1); named only for bank.read")
internal data class ReceiptReturnLineRef(
    val statementId: UUID,
    val year: Int,
    val month: Int,
) {
    companion object {
        /** A return's line in an answer to a session without `bank.read` (TC-SAL-011-16): [WithheldStatementLine] leaves it out. */
        val WITHHELD = ReceiptReturnLineRef(UUID(0, 0), 0, 0)
    }
}

/** The JSON filter of `statementLine`: leaves out [ReceiptReturnLineRef.WITHHELD] and keeps the `null` of a return without a line. */
internal class WithheldStatementLine {
    override fun equals(other: Any?): Boolean = other === ReceiptReturnLineRef.WITHHELD

    override fun hashCode(): Int = 0
}

@Schema(description = "The live match of the return's bank line and the month of the statement it was made in")
internal data class ReceiptReturnReconciliationRef(
    val year: Int,
    val month: Int,
    @field:Schema(allowableValues = ["ABIERTO", "CERRADO"]) val statementStatus: String,
)

@Schema(description = "A returned cheque's record (UC-SAL-011, UC-SAL-012; BR-SAL-022)")
internal data class ReceiptReturnView(
    val id: UUID,
    @field:Schema(description = "The day it was recorded, or a day of its statement line's window") val returnDate: LocalDate,
    val reason: String,
    val status: ReceiptReturnStatus,
    @field:Schema(description = "The return's entry EG") val entry: ReceiptEntryRef,
    @field:Schema(description = "Its reversal once the return is voided, else null") val reversal: ReceiptReversalRef?,
    @field:Schema(
        description =
            "The statement line it was recorded from: named only for a holder of bank.read and absent otherwise; null when recorded " +
                "without one",
    )
    @field:JsonInclude(JsonInclude.Include.CUSTOM, valueFilter = WithheldStatementLine::class)
    val statementLine: ReceiptReturnLineRef?,
    @field:Schema(description = "The live match of its entry's bank line, else null")
    val reconciliation: ReceiptReturnReconciliationRef?,
    val recordedBy: ReceiptPerson,
    val createdAt: Instant,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: ReceiptPerson?,
)

/** The body of UC-SAL-011, for the OpenAPI document (the endpoint reads it field by field). */
internal data class ReturnReceiptRequest(
    @field:Schema(maxLength = 500) val reason: String,
    @field:Schema(description = "UC-SAL-011 A1: the bank's debit line of the receipt's account (bank.read and bank.reconcile)")
    val statementLineId: UUID?,
    @field:Schema(description = "With statementLineId only: a day of its window (default its first day)") val date: LocalDate?,
)

/** UC-SAL-011's body, parsed. */
internal class ReturnCommand(
    val reason: String,
    val statementLineId: UUID?,
    val date: LocalDate?,
)

/** The body of UC-SAL-012, for the OpenAPI document. */
internal data class VoidReceiptReturnRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

/** The body of UC-SAL-009, for the OpenAPI document (the endpoint reads it field by field). */
internal data class ReceiptRequest(
    val customerId: UUID,
    val receiptDate: LocalDate,
    val form: ReceiptForm,
    @field:Schema(description = "Required for TRANSFERENCIA, DEPOSITO and CHEQUE; refused for EFECTIVO") val bankAccountId: UUID?,
    @field:Schema(description = "7d: required for EFECTIVO, refused for a bank form: the branch whose open cash session counts it")
    val branchId: UUID?,
    @field:Schema(
        maxLength = 40,
        description = "Letters, digits, dashes, slashes and spaces; required for a bank form, optional for EFECTIVO",
    )
    val reference: String?,
    @field:Schema(
        description = "Cents: the money received; with the IVA withheld (slice 14f) it equals the sum of the applications",
    ) val amount: Long,
    @field:Schema(allowableValues = ["GTQ"]) val currency: String?,
    @field:Schema(maxLength = 500) val notes: String?,
    val applications: List<ApplicationRequest>,
)

internal data class ApplicationRequest(
    @field:Schema(description = "The credit sale collected; exactly one of `saleId`, `customerNoteId` and `saleNoteId`") val saleId: UUID?,
    @field:Schema(description = "Slice 15c (BR-SAL-017 as revised): the posted cargo collected instead of a sale")
    val customerNoteId: UUID? = null,
    @field:Schema(description = "Slice 15d stage 5 (BR-SAL-041): the authorised, certified debit note collected instead of a sale")
    val saleNoteId: UUID? = null,
    @field:Schema(description = "Cents, up to the document's balance, the IVA withheld included") val amount: Long,
    @field:Schema(description = "Slice 14f (BR-SAL-035): only for a withholding agent's sale, at most one live per sale")
    val vatWithheld: VatWithholdingRequest?,
)

internal data class VatWithholdingRequest(
    @field:Schema(description = "Cents: 1 up to the sale's IVA and the application's amount") val amount: Long,
    @field:Schema(maxLength = 30, description = "The withholding certificate's number") val certificateNumber: String,
    @field:Schema(description = "The certificate's date: from the sale's date to the receipt's date, never after today")
    val certificateDate: LocalDate,
)

internal data class VoidReceiptRequest(
    val reason: String,
)

// ---- UC-SAL-006 -------------------------------------------------------------------------------------------------------------------

internal data class ReceivablesCustomerRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    val nit: String,
    val status: String,
)

@Schema(description = "A customer's open credit sales at `asOf`, by days past each due date (cents; BR-SAL-021)")
internal data class ReceivablesItem(
    val customer: ReceivablesCustomerRef,
    @field:Schema(description = "The open sales counted") val saleCount: Long,
    val total: Long,
    @field:Schema(description = "Not yet due (0 days or less)") val current: Long,
    val due1To30: Long,
    val due31To60: Long,
    val due61To90: Long,
    val due91To120: Long,
    val dueOver120: Long,
)

@Schema(description = "The same sums over every row, not only the page")
internal data class ReceivablesAmounts(
    val saleCount: Long,
    val total: Long,
    val current: Long,
    val due1To30: Long,
    val due31To60: Long,
    val due61To90: Long,
    val due91To120: Long,
    val dueOver120: Long,
)

internal data class ReceivablesResponse(
    val asOf: LocalDate,
    val items: List<ReceivablesItem>,
    val totals: ReceivablesAmounts,
    val page: PageInfo,
)
