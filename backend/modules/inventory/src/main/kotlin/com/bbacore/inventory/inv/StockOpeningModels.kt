package com.bbacore.inventory.inv

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-INV-021, BR-INV-022: a load posts when it is saved and is only ever voided whole. */
internal enum class StockOpeningStatus { CONTABILIZADA, ANULADA }

/** Where a load's lines came from (UC-INV-021): typed, or read by the browser from a CSV. The audit's only. */
internal enum class StockOpeningSource { MANUAL, CSV }

@Schema(description = "An account of the chart, by code and name")
internal data class OpeningAccountRef(
    val id: UUID,
    val code: String,
    val name: String,
)

@Schema(description = "A dimension value, by code and name")
internal data class OpeningDimensionRef(
    val id: UUID,
    val code: String,
    val name: String,
)

@Schema(description = "A product as a load's line names it")
internal data class OpeningProduct(
    val id: UUID,
    val code: String,
    val name: String,
    val unit: String,
)

@Schema(description = "One line of an opening load")
internal data class StockOpeningLineResponse(
    val lineNo: Int,
    val product: OpeningProduct,
    @field:Schema(description = "Thousandths") val quantity: Long,
    @field:Schema(description = "Cents, the line's total value without IVA; what posts") val value: Long,
    @field:Schema(description = "Cents per unit, round half up; for display only") val unitCost: Long,
)

@Schema(description = "A document's entry, with its reversal once voided")
internal data class OpeningEntryRef(
    val id: UUID,
    val number: String,
    @field:Schema(description = "`POSTED` or `VOIDED`") val status: String,
    val reversalId: UUID?,
    val reversalNumber: String?,
)

@Schema(description = "An opening load as the list shows it (UC-INV-019)")
internal data class StockOpeningSummary(
    val id: UUID,
    val number: String,
    val branch: BranchRef,
    val cutDate: LocalDate,
    val counterAccount: OpeningAccountRef,
    val costCenter: OpeningDimensionRef?,
    val lineCount: Int,
    @field:Schema(description = "Cents") val total: Long,
    val status: StockOpeningStatus,
    val source: StockOpeningSource,
    val createdAt: Instant,
    val createdBy: PersonRef?,
)

@Schema(description = "An opening load (UC-INV-020..022)")
internal data class StockOpeningResponse(
    val id: UUID,
    val version: Long,
    val number: String,
    val branch: BranchRef,
    val cutDate: LocalDate,
    val counterAccount: OpeningAccountRef,
    val costCenter: OpeningDimensionRef?,
    val lineCount: Int,
    @field:Schema(description = "Cents") val total: Long,
    val status: StockOpeningStatus,
    val source: StockOpeningSource,
    val lines: List<StockOpeningLineResponse>,
    val entry: OpeningEntryRef?,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: PersonRef?,
    val createdAt: Instant,
    val createdBy: PersonRef?,
)

@Schema(description = "One line of the body of UC-INV-021")
internal data class StockOpeningLineRequest(
    val productId: UUID,
    @field:Schema(description = "Thousandths, at least 1") val quantity: Long,
    @field:Schema(description = "Cents, at least 1: the line's total value without IVA") val value: Long,
)

@Schema(description = "The body of UC-INV-021")
internal data class StockOpeningRequest(
    val branchId: UUID,
    @field:Schema(description = "Not after today (Guatemala)") val cutDate: LocalDate,
    @field:Schema(description = "An active posting account of the equity family, named by no system role") val counterAccountId: UUID,
    @field:Schema(nullable = true) val costCenterId: UUID?,
    @field:Schema(description = "Default `MANUAL`") val source: StockOpeningSource?,
    @field:Schema(minLength = 1, maxLength = 499) val lines: List<StockOpeningLineRequest>,
)

@Schema(description = "The body of UC-INV-022")
internal data class StockOpeningVoidRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

/** UC-INV-019 filters. */
internal class StockOpeningFilter(
    val branchId: UUID?,
    val statuses: Set<StockOpeningStatus>,
    val from: LocalDate?,
    val to: LocalDate?,
)

/** UC-INV-021, as the controller parsed it. */
internal class StockOpeningCommand(
    val branchId: UUID,
    val cutDate: LocalDate,
    val counterAccountId: UUID,
    val costCenterId: UUID?,
    val source: StockOpeningSource,
    val lines: List<StockOpeningLineRequest>,
)
