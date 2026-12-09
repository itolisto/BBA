package com.bbacore.assets.ast

import com.fasterxml.jackson.annotation.JsonProperty
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

@Schema(description = "An account or a dimension value an asset or a class names: its id, code and name")
internal data class AstRef(
    val id: UUID,
    val code: String,
    val name: String,
)

@Schema(description = "A fixed-asset class with its rate and its three accounts (UC-AST-001, BR-AST-001)")
internal data class FixedAssetClassResponse(
    val id: UUID,
    val code: String,
    val name: String,
    @field:Schema(description = "Annual rate in basis points: 3333 is 33.33 %") val rateBp: Int,
    val assetAccount: AstRef,
    val accumulatedAccount: AstRef,
    val expenseAccount: AstRef,
    val active: Boolean,
    @field:Schema(description = "The class's `ACTIVO` assets") val assetCount: Long,
    val version: Long,
)

@Schema(description = "An asset's class: its id, code, name and rate")
internal data class AssetClassRef(
    val id: UUID,
    val code: String,
    val name: String,
    @field:Schema(description = "Basis points") val rateBp: Int,
)

@Schema(description = "An asset as the lists show it (UC-AST-002)")
internal data class FixedAssetSummary(
    val id: UUID,
    @field:Schema(description = "`AF-YYYY-NNNNNN` (BR-NUM-002)") val code: String,
    val previousCode: String?,
    val description: String,
    val serial: String?,
    val custodian: String?,
    @field:Schema(allowableValues = ["CARGA_INICIAL", "FACTURA"]) val origin: String,
    @field:Schema(allowableValues = ["PENDIENTE", "ACTIVO", "ANULADO", "BAJA", "VENDIDO"]) val status: String,
    @field:JsonProperty("class") val assetClass: AssetClassRef,
    @field:Schema(description = "Null while the asset is `PENDIENTE` (BR-AST-006)") val branch: AstRef?,
    @field:Schema(description = "Null while the asset is `PENDIENTE` (BR-AST-006)") val costCenter: AstRef?,
    val businessLine: AstRef?,
    val acquisitionDate: LocalDate,
    @field:Schema(description = "Cents") val cost: Long,
    @field:Schema(description = "Cents: the opening amount and the live depreciation (BR-AST-012)") val accumulated: Long,
    @field:Schema(description = "Cents: cost less accumulated") val bookValue: Long,
    @field:Schema(description = "The asset's waiting movement, if any (BR-AST-016, slice 19b)") val pendingMovement: PendingMovementRef?,
    @field:Schema(
        description = "The date a `BAJA` or `VENDIDO` asset left (its write-off's or its sale's, BR-AST-015, BR-AST-017)",
    ) val disposedOn: LocalDate?,
    val version: Long,
)

@Schema(description = "The supplier invoice line an invoice asset comes from (UC-AST-003, BR-AST-005)")
internal data class AssetInvoiceRef(
    val id: UUID,
    @field:Schema(description = "`CMP-YYYY-NNNNNN`") val number: String,
    val lineNo: Int,
    val dteSeries: String,
    val dteNumber: String,
    val supplierName: String,
)

@Schema(description = "The body of UC-AST-004: a pending asset completed (BR-AST-006)")
internal data class FixedAssetCompleteRequest(
    @field:Schema(format = "uuid", description = "The class the invoice line's account set; any other is refused") val classId: UUID,
    @field:Schema(format = "uuid") val branchId: UUID,
    @field:Schema(format = "uuid") val costCenterId: UUID,
    @field:Schema(format = "uuid", nullable = true) val businessLineId: UUID?,
    @field:Schema(description = "`YYYY-MM`, not before the acquisition month") val startMonth: String,
    @field:Schema(maxLength = 200, description = "Absent: the invoice line's description stays") val description: String?,
)

@Schema(description = "One month of an asset's live depreciation with its run's entry (filled from slice 19a stage 4)")
internal data class DepreciationMonth(
    val year: Int,
    val month: Int,
    @field:Schema(description = "Cents") val amount: Long,
    val runId: UUID,
    val entryId: UUID,
    val entryNumber: String,
)

@Schema(description = "An asset in full (UC-AST-003; the answer of UC-AST-005)")
internal data class FixedAssetResponse(
    val id: UUID,
    val code: String,
    val previousCode: String?,
    val description: String,
    val serial: String?,
    val custodian: String?,
    @field:Schema(allowableValues = ["CARGA_INICIAL", "FACTURA"]) val origin: String,
    @field:Schema(description = "An opening asset's document of reference") val reference: String?,
    @field:Schema(description = "An invoice asset's supplier invoice and line (BR-AST-005); null for an opening asset")
    val invoice: AssetInvoiceRef?,
    @field:Schema(allowableValues = ["PENDIENTE", "ACTIVO", "ANULADO", "BAJA", "VENDIDO"]) val status: String,
    @field:JsonProperty("class") val assetClass: AssetClassRef,
    @field:Schema(description = "The asset's own annual rate in basis points, at most its class's (BR-AST-002)") val rateBp: Int,
    val assetAccount: AstRef,
    val accumulatedAccount: AstRef,
    val expenseAccount: AstRef,
    @field:Schema(description = "Null while the asset is `PENDIENTE`") val branch: AstRef?,
    @field:Schema(description = "Null while the asset is `PENDIENTE`") val costCenter: AstRef?,
    val businessLine: AstRef?,
    val acquisitionDate: LocalDate,
    @field:Schema(description = "`YYYY-MM`; null while the asset is `PENDIENTE`") val startMonth: String?,
    @field:Schema(description = "Cents") val cost: Long,
    @field:Schema(description = "Cents: the accumulated depreciation loaded with the asset") val openingAccumulated: Long,
    @field:Schema(description = "`YYYY-MM`: the last month the opening amount covers; null when it is 0") val depreciatedThrough: String?,
    @field:Schema(description = "`YYYY-MM`: the first month the system depreciates; null when fully depreciated") val firstMonth: String?,
    @field:Schema(description = "Cents") val accumulated: Long,
    @field:Schema(description = "Cents") val bookValue: Long,
    @field:Schema(description = "The asset's waiting movement, if any (BR-AST-016, slice 19b)") val pendingMovement: PendingMovementRef?,
    @field:Schema(
        description = "The date a `BAJA` or `VENDIDO` asset left (its write-off's or its sale's, BR-AST-015, BR-AST-017)",
    ) val disposedOn: LocalDate?,
    @field:Schema(description = "The live depreciation by month, oldest first; empty until slice 19a stage 4")
    val depreciation: List<DepreciationMonth>,
    @field:Schema(description = "The asset's movements, newest first (UC-AST-012's rows; slice 19b)")
    val movements: List<FixedAssetMovementResponse>,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: UUID?,
    val voidedByName: String?,
    val createdAt: Instant,
    val createdBy: UUID?,
    val createdByName: String?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
    val version: Long,
)

@Schema(description = "The body of UC-AST-005: a merge patch; or `status` `ANULADO` with `reason`")
internal data class FixedAssetPatchRequest(
    @field:Schema(maxLength = 200) val description: String?,
    @field:Schema(maxLength = 60, nullable = true) val serial: String?,
    @field:Schema(maxLength = 100, nullable = true) val custodian: String?,
    @field:Schema(maxLength = 40, nullable = true) val previousCode: String?,
    @field:Schema(maxLength = 100, nullable = true) val reference: String?,
    @field:Schema(format = "uuid") val classId: UUID?,
    @field:Schema(minimum = "1", maximum = "10000") val rateBp: Int?,
    @field:Schema(format = "uuid", nullable = true) val businessLineId: UUID?,
    @field:Schema(description = "`YYYY-MM`") val startMonth: String?,
    val acquisitionDate: LocalDate?,
    @field:Schema(description = "Cents") val cost: Long?,
    @field:Schema(description = "Cents") val openingAccumulated: Long?,
    @field:Schema(description = "`YYYY-MM`", nullable = true) val depreciatedThrough: String?,
    @field:Schema(allowableValues = ["ANULADO"]) val status: String?,
    @field:Schema(maxLength = 500, description = "With `status` only") val reason: String?,
)
