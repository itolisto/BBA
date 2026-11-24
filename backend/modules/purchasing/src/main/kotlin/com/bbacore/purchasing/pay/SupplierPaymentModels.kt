package com.bbacore.purchasing.pay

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

@Schema(description = "A line of a payment: the part applied to one invoice (UC-PAY-007)")
internal data class PaymentLineView(
    val lineNo: Int,
    val invoice: PaymentInvoiceRef,
    @field:Schema(description = "Cents") val amount: Long,
)

@Schema(
    description =
        "The supplier's bank details as they are now (UC-PAY-007): answered only while the payment is pending, and only to a " +
            "session holding `payment.prepare` or `payment.approve`; never in a replayed answer of UC-PAY-008",
)
internal data class PaymentPayee(
    @field:Schema(description = "The supplier's beneficiary, or its legal name when it has none") val beneficiary: String,
    val bankName: String?,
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
    val reference: String,
    val paymentDate: LocalDate,
    @field:Schema(allowableValues = ["GTQ"]) val currency: String,
    @field:Schema(description = "Cents") val total: Long,
    val lineCount: Int,
    val notes: String?,
    val round: PaymentRoundRef,
    val preparedBy: InvoicePerson,
    val decidedBy: InvoicePerson?,
    val decidedAt: Instant?,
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
    val invoiceId: UUID,
    @field:Schema(description = "Cents, 1 to 1 000 000 000 000") val amount: Long,
)

@Schema(description = "The body of UC-PAY-008")
internal data class SupplierPaymentRequest(
    val supplierId: UUID,
    val bankAccountId: UUID,
    val method: PaymentMethod,
    @field:Schema(
        maxLength = 40,
        pattern = "^[A-Za-z0-9/ -]+$",
        description = "The bank's reference; for CHEQUE the cheque number, 1 to 20 digits (BR-PAY-016)",
    ) val reference: String,
    @field:Schema(description = "Not after today in Guatemala, not before 2026-01-01 nor its latest invoice's date") val paymentDate:
        LocalDate,
    @field:Schema(allowableValues = ["GTQ"]) val currency: String?,
    @field:Schema(maxLength = 500) val notes: String?,
    @field:Schema(minLength = 1, maxLength = 50) val lines: List<SupplierPaymentLineRequest>,
)

@Schema(description = "The body of UC-PAY-010 and UC-PAY-011")
internal data class PaymentReasonRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

/** A valid line of the preparation's body. */
internal data class PaymentLineCommand(
    val invoiceId: UUID,
    val amount: Long,
)

/** A valid body of UC-PAY-008. */
internal class PaymentCommand(
    val supplierId: UUID,
    val bankAccountId: UUID,
    val method: PaymentMethod,
    val reference: String,
    val paymentDate: LocalDate,
    val notes: String?,
    val lines: List<PaymentLineCommand>,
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
    val reference: String,
    @field:Schema(description = "Cents: the part of the payment applied to this invoice") val amount: Long,
)
