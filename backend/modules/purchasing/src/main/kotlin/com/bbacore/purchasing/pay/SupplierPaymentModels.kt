package com.bbacore.purchasing.pay

import com.bbacore.approval.api.Barred
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * BR-PAY-017, BR-PAY-019 (glossary): a prepared payment waits PENDIENTE_APROBACION; approved it is CONTABILIZADO, rejected
 * RECHAZADO (terminal), and a posted one voided ANULADO (terminal).
 */
internal enum class PaymentStatus { PENDIENTE_APROBACION, CONTABILIZADO, RECHAZADO, ANULADO }

/** BR-PAY-006: how a supplier payment is made; the last three are electronic (BR-PAY-015). */
internal enum class PaymentMethod(
    val electronic: Boolean,
) {
    CHEQUE(false),
    TRANSFERENCIA(true),
    ACH(true),
    ELECTRONICO(true),
}

@Schema(description = "The bank account a payment is made from")
internal data class PaymentBankAccountRef(
    val id: UUID,
    val name: String,
    val bankName: String,
    val accountNumber: String,
    val active: Boolean,
    @field:Schema(description = "A code of the list of banks (BR-PAY-042); null until set") val bankCode: String? = null,
)

@Schema(description = "The payment's approval round (ADR-0017); `stepCount` is 1")
internal data class PaymentRoundRef(
    val number: Int,
    @field:Schema(allowableValues = ["OPEN", "APPROVED", "REJECTED", "SUPERSEDED"]) val status: String,
    val stepCount: Int,
    @field:Schema(description = "Who prepared it (the round's submitter)") val submittedBy: UUID?,
    @field:Schema(description = "Who approved or rejected it; null while pending") val closedBy: UUID?,
    val rejectionReason: String?,
)

@Schema(description = "An invoice a payment pays, as it stands now")
internal data class PaymentInvoiceRef(
    val id: UUID,
    @field:Schema(description = "`CMP-YYYY-NNNNNN`") val number: String,
    val dteSeries: String,
    val dteNumber: String,
    val invoiceDate: LocalDate,
    val dueDate: LocalDate,
    @field:Schema(description = "Cents") val total: Long,
    @field:Schema(description = "Cents: the total less its posted payments now (BR-PAY-013); 0 once voided") val balance: Long,
    val status: InvoiceStatus,
)

@Schema(description = "The ISR withholding a posted payment's line created (BR-PAY-005); null until the payment posts")
internal data class PaymentLineWithholding(
    val id: UUID,
    @field:Schema(allowableValues = ["PENDIENTE_SAT", "EN_PAGO_SAT", "PAGADA_SAT", "ANULADA"]) val status: String,
    val dueDate: LocalDate,
)

@Schema(description = "The advance an `ANTICIPO` line pays whole (BR-PAY-045, slice 14c-1)")
internal data class PaymentAdvanceRef(
    val id: UUID,
    @field:Schema(description = "`ANT-YYYY-NNNNNN`, or `AEM-YYYY-NNNNNN` for an employee's advance (BR-NUM-004)") val number: String,
    val kind: AdvanceKind,
    val advanceDate: LocalDate,
    @field:Schema(description = "Cents") val amount: Long,
    val status: AdvanceStatus,
    val purpose: String,
)

@Schema(description = "The note a `REGULARIZACION` or `COMPENSACION` line names (BR-PAY-051, BR-PAY-052, slice 14d-2)")
internal data class PaymentNoteRef(
    val id: UUID,
    @field:Schema(allowableValues = ["REGULARISATION", "CREDIT_NOTE"]) val type: String,
    @field:Schema(description = "`REG-YYYY-NNNNNN` or `NCC-YYYY-NNNNNN`") val number: String,
    val noteDate: LocalDate,
    @field:Schema(description = "Cents: a regularisation note's amount, a credit note's debit balance") val amount: Long,
)

@Schema(description = "An adjustment line of a payment (BR-PAY-043, slice 14b-5)")
internal data class PaymentAdjustmentView(
    val account: InvoiceAccountRef,
    val side: AdjustmentSide,
    @field:Schema(minLength = 5, maxLength = 200) val description: String,
    val branchId: UUID?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
)

@Schema(
    description =
        "A line of a payment: the part applied to one invoice, an advance paid whole (since slice 14c-1) or an adjustment " +
            "(since slice 14b-5) (UC-PAY-007)",
)
internal data class PaymentLineView(
    val lineNo: Int,
    @field:Schema(
        description =
            "`APLICACION` pays an invoice, `ANTICIPO` an advance whole (since slice 14c-1), `REGULARIZACION` an ABONO note and " +
                "`COMPENSACION` offsets a debit balance (since slice 14d-2)",
    ) val kind: PaymentLineKind,
    @field:Schema(description = "Null on an `ANTICIPO` line") val invoice: PaymentInvoiceRef?,
    @field:Schema(description = "Null on an `APLICACION` line") val advance: PaymentAdvanceRef?,
    @field:Schema(description = "Set exactly on an `AJUSTE` line") val adjustment: PaymentAdjustmentView? = null,
    @field:Schema(description = "Set exactly on a `REGULARIZACION` or `COMPENSACION` line (since slice 14d-2)")
    val note: PaymentNoteRef? = null,
    @field:Schema(description = "Cents: the gross applied to the invoice") val amount: Long,
    @field:Schema(description = "Cents: BR-TAX-009 on the invoice's base at the payment date, as stored at preparation (BR-PAY-026)")
    val isrSuggested: Long,
    @field:Schema(description = "Cents: the ISR withheld on this line, from 0 up to the suggestion") val isrAmount: Long,
    @field:Schema(description = "1 to 500 characters; null when the amount is the suggestion") val isrReason: String?,
    @field:Schema(description = "True when the withheld amount differs from the suggestion") val isrAdjusted: Boolean,
    val withholding: PaymentLineWithholding?,
)

@Schema(
    description =
        "The supplier's bank details as they are now (UC-PAY-007): answered only while the payment is pending, and only to a " +
            "session holding `payment.prepare` or `payment.approve`; never in a replayed answer of UC-PAY-008",
)
internal data class PaymentPayee(
    @field:Schema(description = "The supplier's beneficiary, or its legal name when it has none") val beneficiary: String,
    val bankName: String?,
    @field:Schema(description = "A code of the list of banks (BR-PAY-042); null until set") val bankCode: String? = null,
    @field:Schema(allowableValues = ["MONETARIA", "AHORRO"]) val bankAccountType: String,
    val bankAccountNumber: String?,
    @field:Schema(description = "BR-PAY-015") val bankVerified: Boolean,
    val paymentMethod: PaymentMethod,
)

@Schema(description = "A supplier payment (UC-PAY-006..011). `lines` and `payee` only in the answers about one payment")
internal data class SupplierPaymentResponse(
    val id: UUID,
    @field:Schema(description = "`PAG-YYYY-NNNNNN`") val number: String,
    val status: PaymentStatus,
    val supplier: InvoiceSupplierRef,
    val bankAccount: PaymentBankAccountRef,
    @field:Schema(description = "The account the entry credits, read at preparation (BR-PAY-018)") val bankLedgerAccount: InvoiceAccountRef,
    val method: PaymentMethod,
    @field:Schema(
        description =
            "The cheque number or the bank's reference; null for an ACH or ELECTRONICO payment until it is completed (BR-PAY-029)",
    )
    val reference: String?,
    @field:Schema(description = "The bank's lot of an ACH or ELECTRONICO payment, given with a late reference (UC-PAY-025)")
    val bankLot: String?,
    @field:Schema(description = "When the reference was completed or changed after posting (UC-PAY-025)") val referenceSetAt: Instant?,
    val referenceSetBy: InvoicePerson?,
    val paymentDate: LocalDate,
    @field:Schema(allowableValues = ["GTQ"]) val currency: String,
    @field:Schema(description = "Cents: the gross applied to the invoices (the supplier's balance falls by it)") val total: Long,
    @field:Schema(description = "Cents: the ISR withheld, the sum of the lines' (BR-PAY-026)") val isrTotal: Long,
    @field:Schema(description = "Cents: what the bank is credited, the total less the ISR plus the advances paid (BR-PAY-018, BR-PAY-045)")
    val bankAmount: Long,
    val lineCount: Int,
    val notes: String?,
    val round: PaymentRoundRef,
    val preparedBy: InvoicePerson,
    val decidedBy: InvoicePerson?,
    val decidedAt: Instant?,
    @field:Schema(description = "BR-APR-008: why segregation of duties keeps the session from deciding this payment; null when it does not")
    val barred: Barred?,
    val entry: InvoiceEntryRef?,
    val reversal: InvoiceReversalRef?,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: InvoicePerson?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
    val lines: List<PaymentLineView>? = null,
    val payee: PaymentPayee? = null,
)

@Schema(description = "A line of the preparation's body")
internal data class SupplierPaymentLineRequest(
    @field:Schema(
        description =
            "Absent means `APLICACION`; `ANTICIPO` pays an advance whole (BR-PAY-045, slice 14c-1); `REGULARIZACION` pays an `ABONO` " +
                "regularisation note (BR-PAY-051, slice 14d-2)",
    ) val kind: PaymentLineKind?,
    @field:Schema(description = "Required on an `APLICACION` line, refused on an `ANTICIPO` line") val invoiceId: UUID?,
    @field:Schema(description = "Required on an `ANTICIPO` line: a `PENDIENTE_PAGO` advance of the supplier") val advanceId: UUID?,
    @field:Schema(description = "Required on a `REGULARIZACION` line: a posted `ABONO` note of the supplier with an open amount")
    val regularisationId: UUID? = null,
    @field:Schema(description = "Cents, 1 to 1 000 000 000 000; an `ANTICIPO` line's is the advance's whole amount") val amount: Long,
    @field:Schema(
        description =
            "Cents: the ISR withheld on this line, 0 up to the suggestion (BR-PAY-026); absent means the suggestion at the payment date",
    ) val isrAmount: Long? = null,
    @field:Schema(maxLength = 500, description = "Required when the amount differs from the suggestion, or the invoice's mode is MANUAL")
    val isrReason: String? = null,
)

@Schema(description = "An adjustment line of the preparation's body (BR-PAY-043)")
internal data class SupplierPaymentAdjustmentRequest(
    val accountId: UUID,
    val side: AdjustmentSide,
    @field:Schema(minLength = 5, maxLength = 200) val description: String,
    @field:Schema(description = "Cents, 1 to 1 000 000 000 000") val amount: Long,
    val branchId: UUID? = null,
    val costCenterId: UUID? = null,
    val businessLineId: UUID? = null,
    val projectId: UUID? = null,
)

@Schema(description = "An offset of the preparation's body (BR-PAY-052): one of the two ids, a debit balance the payment spends")
internal data class SupplierPaymentOffsetRequest(
    @field:Schema(description = "A posted `CARGO` regularisation note of the supplier") val regularisationId: UUID? = null,
    @field:Schema(description = "A posted credit note of the supplier whose debit balance is open") val creditNoteId: UUID? = null,
    @field:Schema(description = "Cents, 1 up to what the source still holds open") val amount: Long,
)

@Schema(description = "The body of UC-PAY-008")
internal data class SupplierPaymentRequest(
    val supplierId: UUID,
    val bankAccountId: UUID,
    val method: PaymentMethod,
    @field:Schema(
        maxLength = 40,
        pattern = "^[A-Za-z0-9/ -]+$",
        description =
            "The bank's reference; for CHEQUE the cheque number, 1 to 20 digits (BR-PAY-016); optional for ACH and ELECTRONICO, " +
                "completed after posting (BR-PAY-029)",
    ) val reference: String?,
    @field:Schema(description = "Not after today in Guatemala, not before 2026-01-01 nor its latest invoice's date") val paymentDate:
        LocalDate,
    @field:Schema(allowableValues = ["GTQ"]) val currency: String?,
    @field:Schema(maxLength = 500) val notes: String?,
    @field:Schema(
        minLength = 1,
        maxLength = 50,
        description = "Invoices and advances; with `adjustments` at most 80 lines (the table holds 100)",
    ) val lines: List<SupplierPaymentLineRequest>,
    @field:Schema(
        maxLength = 30,
        description = "BR-PAY-043: at most 30 adjustment lines, the preparer's, which the approver sees",
    ) val adjustments: List<SupplierPaymentAdjustmentRequest>? = null,
    @field:Schema(
        maxLength = 20,
        description =
            "BR-PAY-052: at most 20 offsets of debit balances, which need a line applying an invoice and lower what the bank pays",
    ) val offsets: List<SupplierPaymentOffsetRequest>? = null,
)

@Schema(description = "The body of UC-PAY-025")
internal data class SupplierPaymentReferenceRequest(
    @field:Schema(maxLength = 40, pattern = "^[A-Za-z0-9/ -]+$") val reference: String,
    @field:Schema(maxLength = 40, pattern = "^[A-Za-z0-9/ -]+$", description = "The bank's lot; null or absent clears it")
    val lot: String?,
)

@Schema(description = "The body of UC-PAY-010 and UC-PAY-011")
internal data class PaymentReasonRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

/** A valid line of the preparation's body. */
internal data class PaymentLineCommand(
    /** Null on an `ANTICIPO` line. */
    val invoiceId: UUID?,
    val amount: Long,
    /** Null: the suggestion (BR-PAY-026). */
    val isrAmount: Long? = null,
    val isrReason: String? = null,
    val kind: PaymentLineKind = PaymentLineKind.APLICACION,
    /** Set exactly on an `ANTICIPO` line. */
    val advanceId: UUID? = null,
    /** Set exactly on a `REGULARIZACION` line (since slice 14d-2). */
    val regularisationId: UUID? = null,
)

/** A valid offset of the preparation's body (BR-PAY-052): exactly one of the two sources. */
internal data class PaymentOffsetCommand(
    val regularisationId: UUID?,
    val creditNoteId: UUID?,
    val amount: Long,
)

/** A valid adjustment of the preparation's body (BR-PAY-043). */
internal data class PaymentAdjustmentCommand(
    val accountId: UUID,
    val side: AdjustmentSide,
    val description: String,
    val amount: Long,
    val branchId: UUID? = null,
    val costCenterId: UUID? = null,
    val businessLineId: UUID? = null,
    val projectId: UUID? = null,
)

/** A valid body of UC-PAY-008. */
internal class PaymentCommand(
    val supplierId: UUID,
    val bankAccountId: UUID,
    val method: PaymentMethod,
    /** Null only for ACH and ELECTRONICO (BR-PAY-029). */
    val reference: String?,
    val paymentDate: LocalDate,
    val notes: String?,
    val lines: List<PaymentLineCommand>,
    val adjustments: List<PaymentAdjustmentCommand> = emptyList(),
    val offsets: List<PaymentOffsetCommand> = emptyList(),
)

/** The filters of UC-PAY-006, already checked by the controller. */
internal class PaymentFilter(
    val supplierId: UUID?,
    val statuses: List<PaymentStatus>,
    val bankAccountId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
)

@Schema(description = "A payment applied to an invoice (UC-PAY-002)")
internal data class InvoicePaymentView(
    val id: UUID,
    @field:Schema(description = "`PAG-YYYY-NNNNNN`") val number: String,
    val status: PaymentStatus,
    val paymentDate: LocalDate,
    val method: PaymentMethod,
    val reference: String?,
    @field:Schema(description = "Cents: the part of the payment applied to this invoice") val amount: Long,
)
