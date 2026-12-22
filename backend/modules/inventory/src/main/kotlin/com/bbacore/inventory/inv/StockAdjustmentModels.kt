package com.bbacore.inventory.inv

import com.bbacore.approval.api.Barred
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-INV-030: requested, then approved (the stock moves and the entry posts) or rejected; never changed after, never voided. */
internal enum class StockAdjustmentStatus { PENDIENTE, APLICADO, RECHAZADO }

/** A line brings stock in or takes it out (BR-INV-030). */
internal enum class AdjustmentDirection { ENTRADA, SALIDA }

/**
 * BR-INV-030: the reasons of an adjustment, each with the direction of its lines ([direction] null: an exchange takes both, at least
 * one of each) and the extra it names: a supplier, a count's reference, or the consumption account (BR-INV-032).
 */
internal enum class AdjustmentReason(
    val direction: AdjustmentDirection?,
) {
    REGALIA_PROVEEDOR(AdjustmentDirection.ENTRADA),
    SOBRANTE_CONTEO(AdjustmentDirection.ENTRADA),
    PRODUCTO_VENCIDO(AdjustmentDirection.SALIDA),
    PRODUCTO_DANADO(AdjustmentDirection.SALIDA),
    FALTANTE_CONTEO(AdjustmentDirection.SALIDA),
    CAMBIO_PROVEEDOR(null),
    CONSUMO_INTERNO(AdjustmentDirection.SALIDA),
    ;

    val takesSupplier: Boolean get() = this == REGALIA_PROVEEDOR || this == CAMBIO_PROVEEDOR
    val takesCountReference: Boolean get() = this == SOBRANTE_CONTEO || this == FALTANTE_CONTEO
    val takesConsumptionAccount: Boolean get() = this == CONSUMO_INTERNO

    /** Whether its lines may go [way] (UC-INV-030's `direction` filter keeps an exchange either way). */
    fun allows(way: AdjustmentDirection): Boolean = direction == null || direction == way
}

@Schema(description = "A reference by code and name (a cost centre, a supplier, an account)")
internal data class AdjustmentRef(
    val id: UUID,
    val code: String,
    val name: String,
)

@Schema(description = "An entry by its number")
internal data class AdjustmentEntryRef(
    val id: UUID,
    val number: String,
)

@Schema(description = "A product as an adjustment's line names it")
internal data class AdjustmentProduct(
    val id: UUID,
    val code: String,
    val name: String,
    val unit: String,
    @field:Schema(description = "Available for internal consumption (BR-INV-017)") val consumable: Boolean,
)

@Schema(description = "One step of the adjustment's approval round")
internal data class AdjustmentRoundStep(
    @field:Schema(allowableValues = ["SUBMIT", "APPROVE", "REJECT"]) val kind: String,
    val by: PersonRef,
    val at: Instant,
    val reason: String?,
)

@Schema(description = "The adjustment's approval round (ADR-0017 amendment 8)")
internal data class AdjustmentRound(
    val number: Int,
    @field:Schema(allowableValues = ["OPEN", "APPROVED", "REJECTED"]) val status: String,
    val steps: List<AdjustmentRoundStep>,
)

@Schema(description = "A stock adjustment as the list shows it (UC-INV-030)")
internal data class StockAdjustmentSummary(
    val id: UUID,
    val number: String,
    val requestedOn: LocalDate,
    val branch: BranchRef,
    val costCenter: AdjustmentRef?,
    val reason: AdjustmentReason,
    @field:Schema(description = "Null without `supplier.read`") val supplier: AdjustmentRef?,
    val countReference: String?,
    val lineCount: Int,
    val status: StockAdjustmentStatus,
    @field:Schema(description = "Cents; null while pending and for a caller who may not see values") val valueIn: Long?,
    @field:Schema(description = "Cents; null while pending and for a caller who may not see values") val valueOut: Long?,
    val requestedBy: PersonRef,
    val decidedBy: PersonRef?,
    val decidedAt: Instant?,
    val appliedOn: LocalDate?,
    val rejectionReason: String?,
    @field:Schema(description = "Null unless applied with a value, and without `journal.read`") val entry: AdjustmentEntryRef?,
    @field:Schema(description = "BR-APR-008: why segregation of duties keeps the session from deciding this row; null when it does not")
    val barred: Barred?,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

@Schema(description = "One line of a stock adjustment")
internal data class StockAdjustmentLineResponse(
    val lineNo: Int,
    val product: AdjustmentProduct,
    val direction: AdjustmentDirection,
    @field:Schema(description = "Thousandths") val quantity: Long,
    @field:Schema(
        description =
            "Cents: an entry's as requested or set at the approval, an exit's set at the approval; null when not set or not " +
                "visible",
    )
    val value: Long?,
    @field:Schema(description = "Thousandths at the branch now; null once decided") val available: Long?,
    @field:Schema(description = "Cents per unit at the branch now, round half up; null once decided or not visible") val averageCost: Long?,
    @field:Schema(
        description = "An exit's value at the average now, in cents; null for an entry, above the stock, once decided or not visible",
    )
    val estimatedValue: Long?,
)

@Schema(description = "A stock adjustment (UC-INV-031..034)")
internal data class StockAdjustmentResponse(
    val id: UUID,
    val number: String,
    val requestedOn: LocalDate,
    val branch: BranchRef,
    val costCenter: AdjustmentRef?,
    val reason: AdjustmentReason,
    @field:Schema(description = "Null without `supplier.read`") val supplier: AdjustmentRef?,
    val countReference: String?,
    val consumptionAccount: AdjustmentRef?,
    val notes: String?,
    val lineCount: Int,
    val status: StockAdjustmentStatus,
    @field:Schema(description = "Cents; null while pending and for a caller who may not see values") val valueIn: Long?,
    @field:Schema(description = "Cents; null while pending and for a caller who may not see values") val valueOut: Long?,
    val requestedBy: PersonRef,
    val decidedBy: PersonRef?,
    val decidedAt: Instant?,
    val appliedOn: LocalDate?,
    val rejectionReason: String?,
    @field:Schema(description = "Null unless applied with a value, and without `journal.read`") val entry: AdjustmentEntryRef?,
    @field:Schema(description = "Whether the caller sees the values, so a hidden value is told from one not set") val canSeeValues: Boolean,
    val round: AdjustmentRound,
    @field:Schema(description = "BR-APR-008: why segregation of duties keeps the session from deciding this row; null when it does not")
    val barred: Barred?,
    val lines: List<StockAdjustmentLineResponse>,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

@Schema(description = "One line of the body of UC-INV-032")
internal data class StockAdjustmentLineRequest(
    val productId: UUID,
    @field:Schema(description = "Only for `CAMBIO_PROVEEDOR`; otherwise the reason's", nullable = true)
    val direction: AdjustmentDirection?,
    @field:Schema(description = "Thousandths, at least 1") val quantity: Long,
    @field:Schema(description = "Cents, at least 1; an entry only, optional (the approver sets a missing one)", nullable = true)
    val value: Long?,
)

@Schema(description = "The body of UC-INV-032")
internal data class StockAdjustmentRequest(
    val branchId: UUID,
    @field:Schema(nullable = true) val costCenterId: UUID?,
    val reason: AdjustmentReason,
    @field:Schema(description = "For `REGALIA_PROVEEDOR` and `CAMBIO_PROVEEDOR` only", nullable = true) val supplierId: UUID?,
    @field:Schema(description = "For `SOBRANTE_CONTEO` and `FALTANTE_CONTEO` only", maxLength = 60, nullable = true)
    val countReference: String?,
    @field:Schema(description = "For `CONSUMO_INTERNO` only (BR-INV-032)", nullable = true) val consumptionAccountId: UUID?,
    @field:Schema(maxLength = 500, nullable = true) val notes: String?,
    @field:Schema(minLength = 1, maxLength = 100) val lines: List<StockAdjustmentLineRequest>,
)

@Schema(description = "A value the approver sets for an entry line that has none")
internal data class StockAdjustmentValueRequest(
    val lineNo: Int,
    @field:Schema(description = "Cents, at least 1") val value: Long,
)

@Schema(description = "The optional body of UC-INV-033")
internal data class StockAdjustmentApproveRequest(
    val lines: List<StockAdjustmentValueRequest>?,
)

@Schema(description = "The body of UC-INV-034")
internal data class StockAdjustmentRejectRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

/** UC-INV-030 filters. */
internal class StockAdjustmentFilter(
    val text: String?,
    val statuses: Set<StockAdjustmentStatus>,
    val reasons: Set<AdjustmentReason>,
    val direction: AdjustmentDirection?,
    val branchId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
)

/** UC-INV-032, as the controller parsed it: each line's direction resolved (the reason's, or the one sent for an exchange). */
internal class StockAdjustmentCommand(
    val branchId: UUID,
    val costCenterId: UUID?,
    val reason: AdjustmentReason,
    val supplierId: UUID?,
    val countReference: String?,
    val consumptionAccountId: UUID?,
    val notes: String?,
    val lines: List<AdjustmentLineCommand>,
)

internal class AdjustmentLineCommand(
    val productId: UUID,
    val direction: AdjustmentDirection,
    val quantity: Long,
    val value: Long?,
)
