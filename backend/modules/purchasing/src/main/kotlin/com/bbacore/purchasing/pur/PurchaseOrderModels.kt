package com.bbacore.purchasing.pur

import com.bbacore.approval.api.Barred
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import io.swagger.v3.oas.annotations.media.Schema
import java.math.BigInteger
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-PUR-002 (glossary). FACTURADA_PARCIAL and FACTURADA are set by the supplier invoices (BR-PUR-004, UC-PAY-003, UC-PAY-004). */
internal enum class OrderStatus {
    BORRADOR,
    PENDIENTE_REVISION,
    PENDIENTE_AUTORIZACION,
    APROBADA,
    RECHAZADA,
    CANCELADA,
    FACTURADA_PARCIAL,
    FACTURADA,
}

/** What a line buys (BR-PUR-006). */
internal enum class LineKind {
    INVENTARIO,
    ACTIVO_FIJO,
    GASTO,

    /** Slice 16b (BR-PUR-016): a line of an import, its rubro the merchandise or one of its costs; an invoice's line only. */
    IMPORTACION,
    ;

    companion object {
        /** The kinds a purchase order's line may have: an import line is the supplier invoice's alone. */
        val ORDERABLE: List<LineKind> = listOf(INVENTARIO, ACTIVO_FIJO, GASTO)
    }
}

/** Thousandths in one unit. */
private const val ASSET_UNIT = 1000L

/** BR-AST-007: an `ACTIVO_FIJO` line holds at most 100 units (one pending asset per unit, BR-AST-005). */
private const val MAX_ASSET_UNITS = 100L

/**
 * BR-AST-007 (slice 19a stage 2): the fault of an `ACTIVO_FIJO` line's [quantity] (thousandths) on [path], or null: whole units
 * (`NOT_ALLOWED_VALUE` with `step` 1000), 1 to 100 of them (`OUT_OF_RANGE` with `min` 1000 and `max` 100000). The supplier invoice's
 * parser and the purchase order's draft and revision share it, so an approved order never fails at invoicing.
 */
internal fun assetUnitsError(
    path: String,
    quantity: Long,
): FieldError? =
    when {
        quantity % ASSET_UNIT != 0L -> FieldError(path, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("step" to ASSET_UNIT))
        quantity > MAX_ASSET_UNITS * ASSET_UNIT ->
            FieldError(path, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to ASSET_UNIT, "max" to MAX_ASSET_UNITS * ASSET_UNIT))
        else -> null
    }

@Schema(description = "The order's supplier")
internal data class OrderSupplierRef(
    val id: UUID,
    val code: String,
    val legalName: String,
    @field:Schema(description = "Null for a supplier from abroad (BR-SUP-022)") val nit: String?,
    @field:Schema(description = "BR-SUP-003; only `ACTIVO` can be used (BR-PUR-007)") val status: String,
)

@Schema(description = "A branch or cost centre the order names")
internal data class OrderDimensionRef(
    val id: UUID,
    val code: String,
    val name: String,
    val active: Boolean,
)

@Schema(description = "A person, with their name when known")
internal data class OrderPerson(
    val id: UUID,
    val name: String?,
)

@Schema(description = "The order's current approval round; null for a draft")
internal data class OrderRoundSummary(
    val number: Int,
    @field:Schema(allowableValues = ["OPEN", "APPROVED", "REJECTED", "SUPERSEDED", "WITHDRAWN"]) val status: String,
    @field:Schema(
        description = "1 for a level-1 or level-2 order, 2 for level 3 (ADR-0017, amendment 5); a round opened before keeps its count",
    ) val stepCount: Int,
    val submittedBy: UUID?,
    val validatedBy: UUID?,
    val closedBy: UUID?,
    val rejectionReason: String?,
)

@Schema(description = "A line's product")
internal data class OrderProductRef(
    val id: UUID,
    val code: String,
    val name: String,
    val unit: String,
    val active: Boolean,
)

@Schema(description = "A line of the order (UC-PUR-002)")
internal data class OrderLineView(
    val lineNo: Int,
    val kind: LineKind,
    val product: OrderProductRef?,
    val description: String?,
    @field:Schema(description = "`UNIDAD`, `DOCENA`, `CAJA` or `PAQUETE`, copied from the item's card at save (BR-PUR-008)")
    val presentation: String,
    @field:Schema(description = "Base units in one presentation, copied with it (BR-INV-016)") val factor: Int,
    @field:Schema(description = "Thousandths of the presentation") val quantity: Long,
    @field:Schema(description = "Thousandths of the base unit: quantity x factor") val baseQuantity: Long,
    @field:Schema(description = "Cents per presentation, IVA included") val unitPrice: Long,
    @field:Schema(description = "Cents: quantity x unit price / 1000, rounded half up") val amount: Long,
    @field:Schema(description = "Thousandths of the base unit billed by the posted supplier invoices (BR-PUR-004)") val invoicedQuantity:
        Long,
    @field:Schema(description = "Thousandths of the base unit the waiting supplier invoices hold (BR-PAY-021); 0 when none")
    val heldQuantity: Long,
    @field:Schema(description = "Thousandths of the base unit the authorisations let posted invoices bill above the quantity (BR-PUR-004)")
    val authorizedExcess: Long,
    @field:Schema(
        description = "The `GASTO` or `ACTIVO_FIJO` line's account (BR-PUR-026); null on an `INVENTARIO` line and before B3",
    )
    val account: CellAccountRef?,
    @field:Schema(description = "The account and dimensions the line posts, or will post, to (BR-PUR-027)") val cell: BudgetCellView,
)

@Schema(description = "A supplier invoice that bills the order (UC-PUR-002)")
internal data class OrderInvoiceView(
    val id: UUID,
    @field:Schema(description = "`CMP-YYYY-NNNNNN`") val number: String,
    val invoiceDate: LocalDate,
    val dteSeries: String,
    val dteNumber: String,
    @field:Schema(description = "Cents") val total: Long,
    @field:Schema(allowableValues = ["CONTABILIZADA", "ANULADA", "PENDIENTE_AUTORIZACION", "DIFERENCIA_RECHAZADA", "DESCARTADA"])
    val status: String,
)

@Schema(description = "A line of an order open for invoicing, with what is still pending (UC-PUR-010)")
internal data class OpenOrderLineView(
    val lineNo: Int,
    val kind: LineKind,
    val product: OrderProductRef?,
    val description: String?,
    @field:Schema(description = "The order line's presentation (BR-PUR-008)") val presentation: String,
    @field:Schema(description = "Base units in one presentation") val factor: Int,
    @field:Schema(description = "Thousandths of the base unit") val quantity: Long,
    @field:Schema(description = "Thousandths of the base unit billed by the posted supplier invoices") val invoicedQuantity: Long,
    @field:Schema(description = "Thousandths of the base unit the waiting supplier invoices hold (BR-PAY-021)") val heldQuantity: Long,
    @field:Schema(
        description = "Thousandths of the base unit: quantity and authorised excess less invoiced and held, above 0 (BR-PUR-009)",
    )
    val pendingQuantity: Long,
    @field:Schema(description = "Cents per presentation, IVA included") val unitPrice: Long,
    @field:Schema(description = "Cents: pending quantity x unit price / (1000 x factor), rounded half up") val pendingAmount: Long,
    @field:Schema(
        description = "The line's account, proposed to the invoice (BR-PUR-026); null on an `INVENTARIO` line and before B3",
    )
    val account: CellAccountRef?,
    @field:Schema(description = "The account and dimensions the line will post to (BR-PUR-027)") val cell: BudgetCellView,
)

@Schema(description = "An order of the supplier open for invoicing (UC-PUR-010)")
internal data class OpenOrderView(
    val id: UUID,
    val number: String,
    val orderDate: LocalDate,
    @field:Schema(allowableValues = ["APROBADA", "FACTURADA_PARCIAL"]) val status: OrderStatus,
    val branch: OrderDimensionRef,
    @field:Schema(description = "The order's business line, proposed to the invoice (BR-PUR-026); null when it names none")
    val businessLine: OrderDimensionRef?,
    @field:Schema(description = "Cents") val total: Long,
    @field:Schema(description = "Cents: the sum of the lines' pending amounts") val pendingAmount: Long,
    val lines: List<OpenOrderLineView>,
)

@Schema(description = "A step of an approval round")
internal data class OrderStepView(
    @field:Schema(allowableValues = ["SUBMIT", "EDIT", "VALIDATE", "APPROVE", "REJECT", "WITHDRAW"]) val kind: String,
    val actor: OrderPerson,
    val occurredAt: Instant,
    val reason: String?,
)

@Schema(description = "An approval round with its steps (UC-PUR-002)")
internal data class OrderRoundView(
    val number: Int,
    @field:Schema(allowableValues = ["OPEN", "APPROVED", "REJECTED", "SUPERSEDED", "WITHDRAWN"]) val status: String,
    val stepCount: Int,
    val openedAt: Instant,
    val closedAt: Instant?,
    val steps: List<OrderStepView>,
)

@Schema(description = "A purchase order (UC-PUR-001..009). `lines` and `rounds` only in the answers about one order")
internal data class PurchaseOrderResponse(
    val id: UUID,
    @field:Schema(description = "`OC-YYYY-NNNNNN`") val number: String,
    val status: OrderStatus,
    val orderDate: LocalDate,
    val requiredDate: LocalDate,
    val supplier: OrderSupplierRef,
    val branch: OrderDimensionRef,
    val costCenter: OrderDimensionRef?,
    @field:Schema(description = "The order's business line, optional (BR-PUR-026); null on an order saved before B3 or without one")
    val businessLine: OrderDimensionRef?,
    val quoteReference: String?,
    val notes: String?,
    @field:Schema(allowableValues = ["GTQ"]) val currency: String,
    @field:Schema(description = "Cents, IVA included: the sum of the lines' amounts") val total: Long,
    val lineCount: Int,
    @field:Schema(description = "BR-PUR-001: 1 up to Q5,000.00, 2 up to Q25,000.00, 3 above") val approvalLevel: Int,
    @field:Schema(description = "Who created the draft: only they may change, submit or cancel it") val creator: OrderPerson,
    val round: OrderRoundSummary?,
    val cancelReason: String?,
    val cancelledAt: Instant?,
    val cancelledBy: OrderPerson?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
    @field:Schema(description = "The number of the approved revision its content is (BR-PUR-010); 0, the original") val revisionNo: Int = 0,
    @field:Schema(description = "The number of its pending revision (BR-PUR-010), or null") val pendingRevision: Int? = null,
    @field:Schema(
        description =
            "BR-APR-008: while it waits for a decision the session holds the permission for, the role that bars the session from " +
                "giving it (BR-APR-002); null otherwise",
    )
    val barred: Barred? = null,
    val lines: List<OrderLineView>? = null,
    @field:Schema(description = "The supplier invoices that bill it, voided ones included, newest first") val invoices:
        List<OrderInvoiceView>? = null,
    @field:Schema(description = "Newest first; `[]` for a draft") val rounds: List<OrderRoundView>? = null,
    @field:Schema(description = "Its revisions (UC-PUR-011..015), newest first, each kept with its round") val revisions:
        List<OrderRevisionView>? = null,
)

/** BR-PUR-010: a revision's status. */
internal enum class RevisionStatus { PENDIENTE_REVISION, PENDIENTE_AUTORIZACION, APROBADA, RECHAZADA, RETIRADA }

@Schema(description = "A line of a revision as proposed: an order line kept, changed, or new")
internal data class OrderRevisionLineView(
    val lineNo: Int,
    val kind: LineKind,
    val product: OrderProductRef?,
    val description: String?,
    val presentation: String,
    val factor: Int,
    @field:Schema(description = "Thousandths of the presentation") val quantity: Long,
    @field:Schema(description = "Thousandths of the base unit") val baseQuantity: Long,
    @field:Schema(description = "Cents per presentation, IVA included") val unitPrice: Long,
    val amount: Long,
    @field:Schema(description = "The order's line at the proposal, null for a new line: its base quantity") val baseQuantityBefore: Long?,
    @field:Schema(description = "The order's line at the proposal, null for a new line: its price") val unitPriceBefore: Long?,
    @field:Schema(
        description = "The account the line names (BR-PUR-026); null on an `INVENTARIO` line and on a line of an order saved before B3",
    )
    val account: CellAccountRef?,
    @field:Schema(description = "The account and dimensions the line posts, or will post, to (BR-PUR-027)") val cell: BudgetCellView,
)

@Schema(description = "A revision of the order (UC-PUR-011..015)")
internal data class OrderRevisionView(
    val number: Int,
    val status: RevisionStatus,
    val reason: String,
    @field:Schema(description = "The invoice whose rejected difference prompted it") val invoice: OrderInvoiceRef,
    val quoteReference: String?,
    @field:Schema(description = "Cents, IVA included: the revised total") val total: Long,
    @field:Schema(description = "BR-PUR-001 by the revised total") val approvalLevel: Int,
    val creator: OrderPerson,
    val createdAt: Instant,
    @field:Schema(description = "Its own version: the `If-Match` of its actions") val version: Long,
    val round: OrderRoundSummary?,
    val rounds: List<OrderRoundView>,
    val lines: List<OrderRevisionLineView>,
)

@Schema(description = "An invoice a revision names")
internal data class OrderInvoiceRef(
    val id: UUID,
    val number: String,
)

@Schema(description = "A line of a revision's body: an existing line (`lineNo`, `quantity`, `unitPrice`) or a new one (no `lineNo`)")
internal data class PurchaseOrderRevisionLineRequest(
    @field:Schema(description = "The order line changed; absent for a new line") val lineNo: Int?,
    @field:Schema(description = "A new line's kind") val kind: LineKind?,
    @field:Schema(description = "A new INVENTARIO line's item") val productId: UUID?,
    @field:Schema(maxLength = 200, description = "A new ACTIVO_FIJO or GASTO line's description") val description: String?,
    @field:Schema(description = "Thousandths of the line's presentation (an existing line keeps its own)") val quantity: Long,
    @field:Schema(description = "Cents per presentation, IVA included") val unitPrice: Long,
    @field:Schema(description = "A new INVENTARIO line in the base unit; default false") val inBaseUnit: Boolean?,
    @field:Schema(description = "A new `GASTO` or `ACTIVO_FIJO` line's account, required (BR-PUR-026); refused on an `INVENTARIO` line")
    val accountId: UUID?,
)

@Schema(description = "The body of UC-PUR-011; lines not listed are kept as they are")
internal data class PurchaseOrderRevisionRequest(
    @field:Schema(description = "An invoice of the order whose difference was rejected (DIFERENCIA_RECHAZADA)") val invoiceId: UUID,
    @field:Schema(maxLength = 500) val reason: String,
    @field:Schema(maxLength = 60, description = "Absent: the order's own; required above Q5,000.00 (BR-PUR-003)") val quoteReference:
        String?,
    @field:Schema(minLength = 1, maxLength = 50) val lines: List<PurchaseOrderRevisionLineRequest>,
)

/** A valid line of UC-PUR-011's body: quantities in the line's presentation. */
internal sealed interface RevisionLineInput {
    data class Existing(
        val lineNo: Int,
        val quantity: Long,
        val unitPrice: Long,
    ) : RevisionLineInput

    data class Added(
        val kind: LineKind,
        val productId: UUID?,
        val description: String?,
        val quantity: Long,
        val unitPrice: Long,
        val inBaseUnit: Boolean,
        val accountId: UUID? = null,
    ) : RevisionLineInput
}

/** A valid body of UC-PUR-011; [quoteGiven]: the body names `quoteReference` (null clears it). */
internal data class RevisionCommand(
    val invoiceId: UUID,
    val reason: String,
    val quoteReference: String?,
    val quoteGiven: Boolean,
    val lines: List<RevisionLineInput>,
)

@Schema(description = "A line of the draft's body")
internal data class PurchaseOrderLineRequest(
    val kind: LineKind,
    @field:Schema(description = "Required for `INVENTARIO`, refused otherwise") val productId: UUID?,
    @field:Schema(maxLength = 200, description = "Required for `ACTIVO_FIJO` and `GASTO`") val description: String?,
    @field:Schema(
        description =
            "Thousandths of the line's presentation (the item card's, BR-PUR-008), 1 to 1 000 000 000; the base quantity it gives " +
                "(quantity x factor) is at most 1 000 000 000 too",
    )
    val quantity: Long,
    @field:Schema(description = "Cents per presentation, IVA included, 1 to 1 000 000 000 000") val unitPrice: Long,
    @field:Schema(
        description = "An INVENTARIO line in the base unit (`UNIDAD`, factor 1) instead of the card's presentation; default false",
    )
    val inBaseUnit: Boolean?,
    @field:Schema(
        description = "Required for `GASTO` and `ACTIVO_FIJO`, refused for `INVENTARIO` (BR-PUR-026): an account the invoice would accept",
    )
    val accountId: UUID?,
)

@Schema(description = "The draft's body (UC-PUR-003, UC-PUR-004)")
internal data class PurchaseOrderRequest(
    @field:Schema(description = "Not after today in Guatemala") val orderDate: LocalDate,
    @field:Schema(description = "Not before orderDate") val requiredDate: LocalDate,
    val supplierId: UUID,
    val branchId: UUID,
    val costCenterId: UUID?,
    @field:Schema(description = "An active business line, optional (BR-PUR-026)") val businessLineId: UUID?,
    @field:Schema(maxLength = 60) val quoteReference: String?,
    @field:Schema(maxLength = 500) val notes: String?,
    @field:Schema(allowableValues = ["GTQ"]) val currency: String?,
    @field:Schema(minLength = 1, maxLength = 50) val lines: List<PurchaseOrderLineRequest>,
)

@Schema(description = "The body of UC-PUR-008 and UC-PUR-009")
internal data class PurchaseOrderReasonRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

/** A valid line of the draft's body: [quantity] in presentations (BR-PUR-008). */
internal data class DraftLine(
    val kind: LineKind,
    val productId: UUID?,
    val description: String?,
    val quantity: Long,
    val unitPrice: Long,
    val inBaseUnit: Boolean = false,
    val accountId: UUID? = null,
) {
    val amount: Long get() = amountOf(quantity, unitPrice)
}

/** BR-PUR-008: a line's presentation and factor, copied from the item's card (BR-INV-016) or the base unit. */
internal data class Pack(
    val presentation: String,
    val factor: Int,
) {
    companion object {
        val UNIT = Pack(BASE_PRESENTATION, 1)
    }
}

internal const val BASE_PRESENTATION = "UNIDAD"

/**
 * BR-PUR-008: [base] thousandths of the base unit at [unitPrice] cents per presentation of [factor] base units, IVA included:
 * base x price / (1000 x factor), rounded half up once, exactly.
 */
internal fun amountOfBase(
    base: Long,
    unitPrice: Long,
    factor: Int,
): Long {
    val divisor = THOUSAND * BigInteger.valueOf(factor.toLong())
    val exact = (BigInteger.valueOf(base) * BigInteger.valueOf(unitPrice) * BigInteger.TWO + divisor) / (divisor * BigInteger.TWO)
    return if (exact.bitLength() < Long.SIZE_BITS) exact.toLong() else Long.MAX_VALUE
}

/** A valid draft's body (UC-PUR-003, UC-PUR-004). */
internal data class DraftCommand(
    val orderDate: LocalDate,
    val requiredDate: LocalDate,
    val supplierId: UUID,
    val branchId: UUID,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val quoteReference: String?,
    val notes: String?,
    val lines: List<DraftLine>,
) {
    val total: Long get() = lines.sumOf { it.amount }
}

/** The filters of UC-PUR-001, already checked by the controller. */
internal class OrderFilter(
    val statuses: List<OrderStatus>,
    val supplierId: UUID?,
    val branchId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
    val awaiting: OrderAwaiting? = null,
    /** UC-PUR-001 `revision=PENDIENTE`: the orders with a pending revision (BR-PUR-010). */
    val revisionPending: Boolean = false,
)

/**
 * BR-PUR-006: quantity (thousandths) x unit price (cents) / 1000, rounded half up, exactly. The product reaches 1e21, past a Long,
 * so it is computed as a BigInteger; a result past a Long is answered as [Long.MAX_VALUE] (over the line's limit anyway).
 */
internal fun amountOf(
    quantity: Long,
    unitPrice: Long,
): Long {
    val exact = (BigInteger.valueOf(quantity) * BigInteger.valueOf(unitPrice) + HALF) / THOUSAND
    return if (exact.bitLength() < Long.SIZE_BITS) exact.toLong() else Long.MAX_VALUE
}

/** BR-PUR-001: Q5,000.00 and Q25,000.00, IVA included. */
internal fun approvalLevelOf(total: Long): Int =
    when {
        total <= LEVEL_1_LIMIT -> 1
        total <= LEVEL_2_LIMIT -> 2
        else -> 3
    }

internal const val LEVEL_1_LIMIT = 500_000L
internal const val LEVEL_2_LIMIT = 2_500_000L

/** BR-PUR-001: the level whose authorisation also needs `purchase_order.approve_unlimited`. */
internal const val UNLIMITED_LEVEL = 3

/** Which step an open order waits for (UseCase-PUR.md, "Who takes the next step"); the `awaiting` filter of UC-PUR-001. */
internal enum class OrderAwaiting { REVIEW, AUTHORIZATION }

/**
 * R3's decision table (BR-PUR-001 as revised 2026-12-07; ADR-0017, amendment 5), keyed on the round's own step count, never on the
 * level alone, so a round opened before R3 keeps the steps it opened with:
 * - `PENDIENTE_REVISION`, two steps (level 3, or a level-2 round opened before R3): the review validates it ([OrderAwaiting.REVIEW]);
 * - `PENDIENTE_REVISION`, one step, level 1: the review or the authorisation approves it ([OrderAwaiting.REVIEW], the reviewer's tray);
 * - `PENDIENTE_REVISION`, one step, level 2: only the authorisation approves it ([OrderAwaiting.AUTHORIZATION]);
 * - `PENDIENTE_AUTORIZACION` (two steps, validated): the authorisation, with `approve_unlimited` at level 3.
 */
internal fun awaitingOf(
    status: OrderStatus,
    stepCount: Int,
    level: Int,
): OrderAwaiting? =
    when (status) {
        OrderStatus.PENDIENTE_REVISION ->
            if (stepCount == 2 || level == 1) OrderAwaiting.REVIEW else OrderAwaiting.AUTHORIZATION
        OrderStatus.PENDIENTE_AUTORIZACION -> OrderAwaiting.AUTHORIZATION
        else -> null
    }

private val HALF = BigInteger.valueOf(500)
private val THOUSAND = BigInteger.valueOf(1000)
