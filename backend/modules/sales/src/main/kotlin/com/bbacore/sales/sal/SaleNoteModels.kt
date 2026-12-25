package com.bbacore.sales.sal

import com.bbacore.approval.api.Barred
import com.bbacore.platform.api.error.FieldError
import com.fasterxml.jackson.annotation.JsonInclude
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** `sale_note.status` (BR-SAL-002). */
internal enum class SaleNoteStatus { PENDIENTE, AUTORIZADA, RECHAZADA, RETIRADA, ANULADA }

/** `sale_note.type`: the credit note (DTE NCRE) and, from stage 5, the debit note (DTE NDEB). */
internal enum class SaleNoteType { NCV, NDV }

/** `sale_note.reason_kind` (V231 L11772); a debit note's are `ERROR` and `AJUSTE` (a price or a quantity understated, stage 5). */
internal enum class SaleNoteReason { DEVOLUCION, DESCUENTO, ERROR, ANULACION, AJUSTE }

/** `sale_note.refund_form` (BR-SAL-040): where a credit note's money goes; `NINGUNO` is a debit note's, which refunds nothing. */
internal enum class SaleNoteRefund { SALDO, EFECTIVO, BANCO, NINGUNO }

/** `sale_note.goods_outcome` (V344 N-103, BR-SAL-039): the warehouse received the units, or they never left. */
internal enum class SaleNoteGoodsOutcome { RECIBIDA, NO_SALIO }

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
    /** BR-SAL-039: what happened to the units the note takes back, and the warehouse's receipt. */
    val goodsOutcome: SaleNoteGoodsOutcome? = null,
    val goodsReference: String? = null,
)

/** UC-SAL-037: a debit note's request, lines each a sale line and the amount it charges, IVA included. */
internal data class SaleDebitCommand(
    val saleId: UUID,
    val reasonKind: SaleNoteReason,
    val reason: String,
    val noteDate: LocalDate,
    val lines: List<SaleNoteLineCommand>,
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

@Schema(description = "A line of the entry a note would post, in the order it would be posted")
internal data class SaleNoteEntryLine(
    val accountId: UUID,
    val accountCode: String,
    val accountName: String,
    @field:Schema(description = "Cents") val debit: Long,
    @field:Schema(description = "Cents") val credit: Long,
)

@Schema(description = "Why the note's entry could not be posted now: the code the authorisation would answer")
internal data class SaleNoteRefusal(
    val code: String,
    val params: Map<String, Any?>,
    val fieldErrors: List<FieldError>,
)

@Schema(
    description =
        "V344 N-108: what a note would post, before it posts (UC-SAL-035, UC-SAL-070). The figures are as of this moment. A figure " +
            "that does not apply, or that the session may not see, is absent, never zero.",
)
@JsonInclude(JsonInclude.Include.NON_NULL)
internal data class SaleNotePostingResponse(
    @field:Schema(description = "Cents") val base: Long,
    @field:Schema(description = "Cents") val vat: Long,
    @field:Schema(description = "Cents, IVA included") val total: Long,
    @field:Schema(
        description =
            "Cents: what lowers the sale's balance (BR-SAL-050); 0 on a cash or bank refund; absent on a debit note and when the " +
                "refusal came before the split",
    )
    val balanceLowered: Long?,
    @field:Schema(description = "Cents: what becomes owed back to the customer (BR-SAL-050); absent as balanceLowered")
    val refundOwed: Long?,
    @field:Schema(description = "The session may not see the accounts (`journal.read`): `entry` is absent")
    val entryHidden: Boolean,
    @field:Schema(
        description =
            "Goods come back and the session may not see their cost's entry (`journal.read` and `stock_cost.read`): `costEntry` is absent",
    )
    val costEntryHidden: Boolean,
    @field:Schema(description = "The MAIN entry; absent when hidden or refused") val entry: List<SaleNoteEntryLine>?,
    @field:Schema(description = "The COST entry, empty when no goods of any value come back; absent when hidden or refused")
    val costEntry: List<SaleNoteEntryLine>?,
    val refusal: SaleNoteRefusal?,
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
    @field:Schema(
        description =
            "Cents: of an authorised credit note's total, what became owed back to the customer instead of lowering the sale's balance " +
                "(BR-SAL-050); 0 before the authorisation and on a debit note",
    )
    val refundPayableAmount: Long,
    @field:Schema(description = "A debit note's due date (BR-SAL-041): its date plus its customer's credit days; null on a credit note")
    val dueDate: LocalDate?,
    @field:Schema(description = "EFECTIVO: the cash session that counts the refund (BR-SAL-040, BR-POS-001)") val cashSessionId: UUID?,
    @field:Schema(description = "BANCO: the bank account the refund leaves from") val bankAccountId: UUID?,
    @field:Schema(description = "BANCO: the bank's reference of the refund") val reference: String?,
    @field:Schema(
        description =
            "A credit note that takes units back: what happened to them (BR-SAL-039); null otherwise, and on a note from before " +
                "it was asked",
    )
    val goodsOutcome: SaleNoteGoodsOutcome?,
    @field:Schema(description = "The warehouse's receipt for those units; null when none was named")
    val goodsReference: String?,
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
    @field:Schema(
        description = "BR-APR-008: why segregation of duties keeps the session from authorising this pending note; null when it does not",
    )
    val barred: Barred?,
    @field:Schema(description = "V344 N-108: on `GET` of a pending note only, what it would post if authorised now; else absent")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val posting: SaleNotePostingResponse? = null,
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
    @field:Schema(
        implementation = SaleNoteGoodsOutcome::class,
        description = "Required when the note takes units back, refused otherwise (BR-SAL-039)",
    )
    val goodsOutcome: String? = null,
    @field:Schema(
        description =
            "The warehouse's receipt for the units taken back, trimmed: required with `RECIBIDA` except on an `EFECTIVO` " +
                "refund, optional with `NO_SALIO`, refused when none come back",
        minLength = 3,
        maxLength = 80,
    )
    val goodsReference: String? = null,
    val lines: List<SaleNoteLineRequest>?,
)

@Schema(description = "UC-SAL-070: a credit note's request without the co-signature, to see what it would post")
internal data class SaleNotePreviewRequest(
    val saleId: UUID,
    @field:Schema(implementation = SaleNoteReason::class) val reasonKind: String,
    @field:Schema(maxLength = 500) val reason: String,
    @field:Schema(type = "string", format = "date") val noteDate: LocalDate,
    @field:Schema(implementation = SaleNoteRefund::class) val refundForm: String,
    @field:Schema(description = "BANCO: the bank account the refund leaves from") val bankAccountId: UUID? = null,
    @field:Schema(description = "BANCO: the bank's reference, 1 to 30 characters", maxLength = 30) val reference: String? = null,
    @field:Schema(
        implementation = SaleNoteGoodsOutcome::class,
        description = "Required when the note takes units back, refused otherwise (BR-SAL-039)",
    )
    val goodsOutcome: String? = null,
    @field:Schema(
        description =
            "The warehouse's receipt for the units taken back, trimmed: required with `RECIBIDA` except on an `EFECTIVO` " +
                "refund, optional with `NO_SALIO`, refused when none come back",
        minLength = 3,
        maxLength = 80,
    )
    val goodsReference: String? = null,
    val lines: List<SaleNoteLineRequest>?,
)

@Schema(description = "UC-SAL-037: a debit note's request: the sale, why (`ERROR` or `AJUSTE`), when and the lines it charges (1 to 50)")
internal data class SaleDebitNoteRequest(
    val saleId: UUID,
    @field:Schema(allowableValues = ["ERROR", "AJUSTE"]) val reasonKind: String,
    @field:Schema(maxLength = 500) val reason: String,
    @field:Schema(type = "string", format = "date") val noteDate: LocalDate,
    val lines: List<SaleDebitLineRequest>,
)

@Schema(description = "A sale line and the amount charged on it, IVA included, in cents")
internal data class SaleDebitLineRequest(
    val saleLineNo: Int,
    val amount: Long,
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
