package com.bbacore.purchasing.pay

import com.bbacore.approval.api.Barred
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * BR-PAY-027 (glossary): a prepared payment to SAT waits PENDIENTE_APROBACION; approved it is CONTABILIZADO, rejected RECHAZADO
 * (terminal), and a posted one voided ANULADO (terminal). The same four states as a supplier payment's.
 */
internal enum class SatPaymentStatus { PENDIENTE_APROBACION, CONTABILIZADO, RECHAZADO, ANULADO }

/**
 * What a payment to SAT pays: a month's ISR withholdings (slice 14a, BR-PAY-027) or, since slice 14h, one other tax for one month
 * (BR-PAY-030, BR-TAX-026) or, since slice 16f, one DUCA's payable (BR-PUR-017).
 */
internal enum class SatPaymentKind { ISR_RETENCIONES, IMPUESTO, DUCA }

/** What a line of a payment to SAT pays (BR-PAY-030): a withholding, or the one line of a payment of another tax or of a DUCA. */
internal enum class SatPaymentLineKind { RETENCION, IMPUESTO, DUCA }

/** How a payment to SAT is made (c-83 b): BancaSAT only. */
internal enum class SatPaymentMethod { BANCASAT, }

@Schema(description = "The withholding a line of a payment to SAT pays (UC-PAY-019)")
internal data class SatLineWithholding(
    val id: UUID,
    val supplier: WithholdingSupplierRef,
    val invoice: WithholdingInvoiceRef,
    @field:Schema(description = "Cents: the invoice's base, without IVA") val base: Long,
    val withholdingDate: LocalDate,
    @field:Schema(
        description = "The supplier payment that withheld it, `PAG-YYYY-NNNNNN`; null for an invoice's (BR-PAY-046, slice 14c-1)",
    )
    val paymentNumber: String?,
    @field:Schema(description = "The supplier payment that withheld it, to open it; null for an invoice's (TREASURY-12, PAG link)")
    val paymentId: UUID? = null,
    val certificateNumber: String?,
)

@Schema(description = "A line of a payment to SAT: one withholding, or the one line of a payment of another tax (UC-PAY-019)")
internal data class SatPaymentLineView(
    val lineNo: Int,
    val lineKind: SatPaymentLineKind,
    @field:Schema(description = "Cents: the withholding's amount, or the tax's") val amount: Long,
    @field:Schema(description = "A `RETENCION` line's withholding; null for an `IMPUESTO` line") val withholding: SatLineWithholding?,
    @field:Schema(description = "The account an `IMPUESTO` line debits, fixed at the preparation (BR-PAY-030); null for a `RETENCION` line")
    val account: InvoiceAccountRef?,
    @field:Schema(description = "A `DUCA` line's DUCA (BR-PUR-017); null for the other kinds") val duca: SatLineDuca? = null,
)

@Schema(description = "The DUCA a line of a payment to SAT pays (UC-PAY-019, since slice 16f)")
internal data class SatLineDuca(
    val id: UUID,
    val ducaNumber: String,
    val ducaDate: LocalDate,
    @field:Schema(description = "The import file's number, `IMP-YYYY-NNNNNN`") val fileNumber: String,
    val fileId: UUID,
)

@Schema(description = "A payment to SAT (UC-PAY-018..024). `lines` only in the answers about one payment")
internal data class SatPaymentResponse(
    val id: UUID,
    @field:Schema(description = "`PSA-YYYY-NNNNNN`") val number: String,
    val kind: SatPaymentKind,
    @field:Schema(description = "An `IMPUESTO` payment's tax type (BR-TAX-026: `IVA`, `ISR_PAGAR`...); null for the withholdings")
    val taxType: String?,
    val status: SatPaymentStatus,
    @field:Schema(description = "The first day of the month of the withholdings, or of the tax, it pays") val periodMonth: LocalDate,
    val bankAccount: PaymentBankAccountRef,
    @field:Schema(description = "The account the entry credits, read at preparation (BR-PAY-018)") val bankLedgerAccount: InvoiceAccountRef,
    val method: SatPaymentMethod,
    @field:Schema(description = "BancaSAT's reference; null until given (BR-PAY-029)") val reference: String?,
    val referenceSetAt: Instant?,
    val referenceSetBy: InvoicePerson?,
    val paymentDate: LocalDate,
    @field:Schema(allowableValues = ["GTQ"]) val currency: String,
    @field:Schema(description = "Cents: the sum of the withholdings, or the tax's amount; the bank is credited this amount") val total:
        Long,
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
    val lines: List<SatPaymentLineView>? = null,
)

@Schema(
    description =
        "The body of UC-PAY-020. `ISR_RETENCIONES` takes `total` and `count`; `IMPUESTO` takes `taxType`, `amount` and `accountId` " +
            "instead (A1); a field of the other kind is `UNKNOWN_FIELD`",
)
internal data class SatPaymentRequest(
    @field:Schema(description = "`ISR_RETENCIONES` when absent") val kind: SatPaymentKind?,
    @field:Schema(
        pattern = "^\\d{4}-(0[1-9]|1[0-2])$",
        description =
            "The month whose pending withholdings are paid, or the tax's month (not after the payment's), `YYYY-MM`; " +
                "a `DUCA` payment takes none: it is the month of the DUCA's date",
    )
    val month: String?,
    val bankAccountId: UUID,
    @field:Schema(description = "Not after today in Guatemala, not before 2026-01-01 nor the latest withholding's date")
    val paymentDate: LocalDate,
    @field:Schema(description = "`ISR_RETENCIONES`: cents, the total the page showed; another total is refused (BR-PAY-027)")
    val total: Long?,
    @field:Schema(description = "`ISR_RETENCIONES`: the count of withholdings the page showed") val count: Int?,
    @field:Schema(description = "`IMPUESTO`: a tax type in force on the payment date (UC-PAY-026)") val taxType: String?,
    @field:Schema(description = "`IMPUESTO`: cents, 1 to 1 000 000 000 000") val amount: Long?,
    @field:Schema(description = "`IMPUESTO`: the account to debit, one a tax role names (UC-PAY-026); the type's own when absent")
    val accountId: UUID?,
    @field:Schema(allowableValues = ["BANCASAT"]) val method: SatPaymentMethod?,
    @field:Schema(maxLength = 40, pattern = "^[A-Za-z0-9/ -]+$", description = "BancaSAT's reference; optional here (BR-PAY-029)")
    val reference: String?,
    @field:Schema(maxLength = 500) val notes: String?,
    @field:Schema(description = "`DUCA`: the live DUCA of an import file whose payable is paid (BR-PUR-017); its amount is the payment's")
    val ducaId: UUID? = null,
)

@Schema(description = "A live DUCA no payment to SAT holds, which a payment of kind `DUCA` may pay (UC-PAY-070, BR-PUR-017)")
internal data class SatPayableDuca(
    val id: UUID,
    val ducaNumber: String,
    val ducaDate: LocalDate,
    @field:Schema(description = "Cents of quetzales: the DAI plus the IVA, what the payment pays") val total: Long,
    val fileId: UUID,
    @field:Schema(description = "`IMP-YYYY-NNNNNN`") val fileNumber: String,
    @field:Schema(description = "The account the payment debits, the DUCA's own payable") val account: InvoiceAccountRef,
)

@Schema(description = "The body of UC-PAY-024")
internal data class SatReferenceRequest(
    @field:Schema(maxLength = 40, pattern = "^[A-Za-z0-9/ -]+$") val reference: String,
)

/** A valid body of UC-PAY-020: [total] and [count] for `ISR_RETENCIONES`, [taxType], [total] (the amount) and [accountId] for `IMPUESTO`. */
internal class SatPaymentCommand(
    val kind: SatPaymentKind,
    val month: LocalDate,
    val bankAccountId: UUID,
    val paymentDate: LocalDate,
    val total: Long,
    val count: Int,
    val reference: String?,
    val notes: String?,
    val taxType: String? = null,
    val accountId: UUID? = null,
    /** `DUCA` (slice 16f): the DUCA whose payable is paid; [total] is read from it, not sent. */
    val ducaId: UUID? = null,
)

/** The filters of UC-PAY-018, already checked by the controller. */
internal class SatPaymentFilter(
    val statuses: List<SatPaymentStatus>,
    val kind: SatPaymentKind?,
    val month: LocalDate?,
    val bankAccountId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
    val taxType: String? = null,
)

@Schema(description = "A kind of payment to SAT, or a tax type, with the account its payment debits on the date (UC-PAY-026)")
internal data class SatPaymentTypeView(
    val kind: SatPaymentKind,
    @field:Schema(description = "The tax type of an `IMPUESTO` item (BR-TAX-026); null for `ISR_RETENCIONES`") val taxType: String?,
    @field:Schema(description = "The system role whose account the payment debits (BR-COA-007)") val role: String,
    @field:Schema(description = "The account the role names now; null when it names none") val account: InvoiceAccountRef?,
)
