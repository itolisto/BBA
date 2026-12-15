package com.bbacore.reporting.rep

import com.bbacore.purchasing.api.BudgetDocumentType
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

// The budget's reservations and the available-budget read, V270 T-BUD B3 (UC-REP-040..043; BR-REP-033, BR-REP-034, ADR-0029).

/** BR-REP-033: a reservation's states. `LIBERADA` is final. */
internal enum class ReservationStatus { PENDIENTE, LIBERADA }

/** A `budget_reservation` row as the service reads it. */
internal data class ReservationRow(
    val id: UUID,
    val year: Int,
    val month: Int,
    val cell: BudgetCell,
    val amount: Long,
    val reference: String,
    val documentType: BudgetDocumentType?,
    val documentId: UUID?,
    val status: ReservationStatus,
    val createdBy: UUID,
    val createdAt: Instant,
    val releasedBy: UUID?,
    val releasedAt: Instant?,
    val version: Long,
)

/** What a reservation counts as now (BR-REP-033), derived on read from its document: never stored. */
internal data class ReservationCount(
    val settled: Boolean,
    val counted: Long,
    val documentNumber: String?,
)

/** A reservation's amount that counts as Comprometido in one cell and month. */
internal data class CommittedAmount(
    val cell: BudgetCell,
    val month: Int,
    val amount: Long,
)

@Schema(description = "UC-REP-041: a reservation's cell, each part named")
internal data class ReservationCell(
    val account: BudgetExecutionAccount,
    @field:Schema(description = "Null is \"Sin asignar\"") val costCenter: BudgetDimensionRef?,
    @field:Schema(description = "Null is \"Sin asignar\"") val businessLine: BudgetDimensionRef?,
)

@Schema(description = "UC-REP-041: the document a reservation is for")
internal data class ReservationDocument(
    @field:Schema(description = "SUPPLIER_INVOICE, EXPENSE_REPORT, PETTY_CASH_VOUCHER or PURCHASE_ORDER") val type: String,
    val id: UUID,
    @field:Schema(description = "Its number; null when the document no longer exists (a draft deleted)") val number: String?,
)

@Schema(description = "UC-REP-041, UC-REP-042, UC-REP-043: a budget reservation")
internal data class BudgetReservationResponse(
    val id: UUID,
    val year: Int,
    val month: Int,
    val cell: ReservationCell,
    @field:Schema(description = "Cents") val amount: Long,
    val reference: String,
    val document: ReservationDocument?,
    @field:Schema(description = "PENDIENTE or LIBERADA") val status: String,
    @field:Schema(description = "Its document is posted and not voided, or its order is FACTURADA (BR-REP-033)") val settled: Boolean,
    @field:Schema(
        description = "Cents that count as Comprometido now: 0 when released or settled; an order's amount less its invoices' base",
    )
    val counted: Long,
    val createdBy: BudgetPersonRef,
    val createdAt: Instant,
    val releasedBy: BudgetPersonRef?,
    val releasedAt: Instant?,
    val version: Long,
)

@Schema(description = "UC-REP-042: the document a reservation names")
internal data class ReservationDocumentRequest(
    val type: BudgetDocumentType,
    val id: UUID,
)

@Schema(description = "UC-REP-042: the cell")
internal data class ReservationCellRequest(
    val accountId: UUID,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
)

@Schema(description = "UC-REP-042: reserve an amount on a cell")
internal data class CreateBudgetReservationRequest(
    @field:Schema(description = "From the current fiscal year -3 to +5, with a version in force", example = "2026") val year: Int,
    @field:Schema(description = "1 to 12", example = "12") val month: Int,
    val cell: ReservationCellRequest,
    @field:Schema(description = "Cents, 1 to 3 000 000 000 000", example = "150000") val amount: Long,
    @field:Schema(description = "1 to 80 characters, unique in the year without case", example = "OC-2026-000041") val reference: String,
    val document: ReservationDocumentRequest?,
)

/** UC-REP-040's warning (BR-REP-034). */
internal enum class AvailabilityWarning { OVERDRAWN, THRESHOLD }

@Schema(description = "UC-REP-040: the cell asked")
internal data class AvailabilityCell(
    val accountId: UUID,
    @field:Schema(description = "Null is \"Sin asignar\"") val costCenterId: UUID?,
    @field:Schema(description = "Null is \"Sin asignar\"") val businessLineId: UUID?,
)

@Schema(description = "UC-REP-040: one cell's figures in the month (BR-REP-028), and what an amount would do to them")
internal data class AvailabilityItem(
    val cell: AvailabilityCell,
    @field:Schema(description = "True when a cell of the version in force names the account; no figure at all when the year has no version")
    val accountBudgeted: Boolean,
    val authorized: Long?,
    val actual: Long?,
    @field:Schema(description = "The reservations that count, the document's own left out (BR-REP-033)") val committed: Long?,
    val available: Long?,
    val usedBp: Long?,
    @field:Schema(description = "BR-REP-028; null on the credit side") val state: BudgetState?,
    @field:Schema(description = "The amount asked, cents; null when none") val amount: Long?,
    @field:Schema(description = "What the amount adds: 0 when the document is posted, else the amount; null with no amount") val counted:
        Long?,
    val availableAfter: Long?,
    val usedAfterBp: Long?,
    val stateAfter: BudgetState?,
    @field:Schema(
        description = "OVERDRAWN when Disponible would go below zero, else THRESHOLD at or above the year's threshold (BR-REP-034)",
    )
    val warning: AvailabilityWarning?,
)

@Schema(description = "UC-REP-040: the available budget of 1 to 50 cells in a month")
internal data class BudgetAvailabilityResponse(
    val year: Int,
    val month: Int,
    @field:Schema(description = "Null when the year has no version in force") val versionNumber: Int?,
    val thresholdPercent: Int,
    val items: List<AvailabilityItem>,
)
