package com.bbacore.sales.sal

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** `sale_note.status` (BR-SAL-002). */
internal enum class SaleNoteStatus { PENDIENTE, AUTORIZADA, RECHAZADA, RETIRADA, ANULADA }

/** `sale_note.type`: the credit note (DTE NCRE) and, from stage 5, the debit note (DTE NDEB). */
internal enum class SaleNoteType { NCV, NDV }

/** `sale_note.reason_kind` (V231 L11772). */
internal enum class SaleNoteReason { DEVOLUCION, DESCUENTO, ERROR, ANULACION }

/** `sale_note.refund_form` (BR-SAL-040): stage 2 builds `SALDO`; `EFECTIVO` and `BANCO` follow in stage 4. */
internal enum class SaleNoteRefund { SALDO, EFECTIVO, BANCO }

/** One line of a credit note as the client sends it: a sale line and its credit, IVA included (cents), and the goods it returns. */
internal data class SaleNoteLineCommand(
    val saleLineNo: Int,
    val amount: Long?,
    val quantityReturned: Long,
)

/** UC-SAL-036: a credit note's request. [lines] is empty for a total annulment, which takes every line's rest. */
internal data class SaleNoteCommand(
    val saleId: UUID,
    val reasonKind: SaleNoteReason,
    val reason: String,
    val noteDate: LocalDate,
    val refundForm: SaleNoteRefund,
    val lines: List<SaleNoteLineCommand>,
    /** BANCO (BR-SAL-040): the bank account the refund leaves from, and the bank's reference. */
    val bankAccountId: UUID? = null,
    val reference: String? = null,
    /** EFECTIVO (BR-SAL-042): the supervisor's co-signature at the till, purpose `CREDIT_NOTE`. */
    val coSignatureId: UUID? = null,
)

/** UC-SAL-034 filters. */
internal data class SaleNoteFilter(
    val types: List<SaleNoteType>,
    val statuses: List<SaleNoteStatus>,
    val saleId: UUID?,
    val customerId: UUID?,
    val branchId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
)

@Schema(description = "A line of a note: the sale line it refers to, its credit (IVA included) and its split at the sale's rate")
internal data class SaleNoteLineResponse(
    val lineNo: Int,
    val saleLineNo: Int,
    @field:Schema(description = "Thousandths of the goods returned, 0 for a service or an amount-only credit") val quantityReturned: Long,
    @field:Schema(description = "Cents, IVA included") val amount: Long,
    @field:Schema(description = "Cents") val base: Long,
    @field:Schema(description = "Cents") val vat: Long,
)

@Schema(description = "The DTE of a note (ADR-0018), as a sale's: absent until the note is authorised")
internal data class SaleNoteFelResponse(
    val status: FelStatus?,
    val uuid: UUID?,
    val series: String?,
    val number: String?,
    val certifiedAt: Instant?,
    val bookDate: LocalDate?,
    val rejectCode: String?,
    val cancelRefusalCode: String?,
    val cancelledAt: Instant?,
)

@Schema(description = "UC-SAL-035: a sale's fiscal note with its lines, its DTE and its entry")
internal data class SaleNoteResponse(
    val id: UUID,
    val number: String,
    val type: SaleNoteType,
    val status: SaleNoteStatus,
    val saleId: UUID,
    val saleNumber: String,
    val customerId: UUID,
    val receiverNit: String,
    val receiverIdKind: String,
    val receiverName: String,
    val reasonKind: SaleNoteReason,
    val reason: String,
    @field:Schema(type = "string", format = "date") val noteDate: LocalDate,
    val branchId: UUID,
    @field:Schema(description = "Cents") val base: Long,
    @field:Schema(description = "Cents") val vat: Long,
    @field:Schema(description = "Cents") val total: Long,
    val refundForm: SaleNoteRefund,
    @field:Schema(description = "EFECTIVO: the cash session that counts the refund (BR-SAL-040, BR-POS-001)") val cashSessionId: UUID?,
    @field:Schema(description = "BANCO: the bank account the refund leaves from") val bankAccountId: UUID?,
    @field:Schema(description = "BANCO: the bank's reference of the refund") val reference: String?,
    val lines: List<SaleNoteLineResponse>,
    val fel: SaleNoteFelResponse,
    val authorisedBy: UUID?,
    val authorisedAt: Instant?,
    val rejectionReason: String?,
    val voidReason: String?,
    val voidRequestedBy: UUID?,
    val voidedAt: Instant?,
    val voidedBy: UUID?,
    val entryId: UUID?,
    val entryNumber: String?,
    @field:Schema(description = "The last day the note can be cancelled, the end of its own month (BR-SAL-043); null unless certified")
    val voidableUntil: LocalDate?,
    @field:Schema(
        description = "A cancelled note whose returned goods stayed in stock because they were sold since (BR-SAL-043): for review",
    )
    val stockKept: Boolean,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

@Schema(description = "A note's request: the sale, why, when, how it is refunded and the lines (none for a total annulment)")
internal data class SaleNoteRequest(
    val saleId: UUID,
    @field:Schema(implementation = SaleNoteReason::class) val reasonKind: String,
    @field:Schema(maxLength = 500) val reason: String,
    @field:Schema(type = "string", format = "date") val noteDate: LocalDate,
    @field:Schema(implementation = SaleNoteRefund::class) val refundForm: String,
    @field:Schema(description = "BANCO: the bank account the refund leaves from") val bankAccountId: UUID? = null,
    @field:Schema(description = "BANCO: the bank's reference, 1 to 30 characters", maxLength = 30) val reference: String? = null,
    @field:Schema(description = "EFECTIVO: the supervisor's co-signature (purpose CREDIT_NOTE, BR-SAL-042); the note is authorised at once")
    val coSignatureId: UUID? = null,
    val lines: List<SaleNoteLineRequest>?,
)

@Schema(description = "A sale line and its credit, IVA included, in cents; the goods it returns in thousandths (stage 3)")
internal data class SaleNoteLineRequest(
    val saleLineNo: Int,
    val amount: Long?,
    val quantityReturned: Long?,
)

@Schema(description = "A reason of 1 to 500 characters")
internal data class SaleNoteReasonRequest(
    @field:Schema(maxLength = 500) val reason: String,
)
