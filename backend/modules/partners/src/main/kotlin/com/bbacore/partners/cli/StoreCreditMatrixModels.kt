package com.bbacore.partners.cli

import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

// The store-credit matrix, V270 build track T-AR slice A1 (UC-CLI-026..030; BR-CLI-019, BR-CLI-020).

/** BR-CLI-020: a version's states. */
internal enum class MatrixStatus { BORRADOR, EN_APROBACION, APROBADA, REEMPLAZADA, DESCARTADA }

@Schema(description = "A version named by its id and number")
internal data class MatrixRef(
    val id: UUID,
    val number: Int,
)

@Schema(description = "The version in force, with the time its round closed")
internal data class MatrixInForceRef(
    val id: UUID,
    val number: Int,
    val approvedAt: Instant?,
)

@Schema(description = "A user named by id")
internal data class MatrixPersonRef(
    val id: UUID,
    val name: String?,
)

@Schema(description = "UC-CLI-026: one version")
internal data class MatrixItem(
    val id: UUID,
    val number: Int,
    val status: MatrixStatus,
    val basedOn: MatrixRef?,
    val createdBy: MatrixPersonRef,
    val createdAt: Instant,
    @field:Schema(description = "Its round's closing time, for APROBADA and REEMPLAZADA") val approvedAt: Instant?,
    val supersededAt: Instant?,
    val discardedBy: MatrixPersonRef?,
    val discardedAt: Instant?,
    @field:Schema(description = "True for the version in force (APROBADA)") val inForce: Boolean,
    val rangeCount: Int,
    val version: Long,
)

@Schema(description = "UC-CLI-026: the versions, newest first")
internal data class MatrixListResponse(
    @field:Schema(description = "The version in force, null while none is approved") val inForce: MatrixInForceRef?,
    val items: List<MatrixItem>,
)

@Schema(description = "UC-CLI-026: one row of a version")
internal data class MatrixRangeResponse(
    val rowNo: Int,
    @field:Schema(description = "Cents: the Souvenirs amount up to which the row applies") val ceiling: Long,
    @field:Schema(description = "Monthly instalments of a first open purchase, 1 to 120") val firstPurchase: Int,
    @field:Schema(description = "Monthly instalments of a second open purchase, 1 to 120") val secondPurchase: Int,
)

@Schema(description = "UC-CLI-026: one approval round of the version")
internal data class MatrixRoundResponse(
    val id: UUID,
    val number: Int,
    @field:Schema(description = "OPEN, APPROVED, REJECTED") val status: String,
    val stepCount: Int,
    val submittedBy: UUID?,
    val closedBy: UUID?,
    val closedAt: Instant?,
    @field:Schema(description = "A rejection's reason") val reason: String?,
)

@Schema(description = "UC-CLI-026: a version of the matrix with its ranges and rounds")
internal data class MatrixResponse(
    val id: UUID,
    val number: Int,
    val status: MatrixStatus,
    val basedOn: MatrixRef?,
    val createdBy: MatrixPersonRef,
    val createdAt: Instant,
    @field:Schema(description = "Its round's closing time, for APROBADA and REEMPLAZADA") val approvedAt: Instant?,
    val supersededAt: Instant?,
    val discardedBy: MatrixPersonRef?,
    val discardedAt: Instant?,
    @field:Schema(description = "True for the version in force (APROBADA)") val inForce: Boolean,
    val ranges: List<MatrixRangeResponse>,
    val rounds: List<MatrixRoundResponse>,
    val version: Long,
)

@Schema(description = "UC-CLI-028: one row of the set")
internal data class MatrixRangeRequest(
    @field:Schema(description = "Cents, 1 to 1 000 000 000 000, above the previous row's") val ceiling: Long,
    @field:Schema(description = "1 to 120") val firstPurchase: Int,
    @field:Schema(description = "1 to 120") val secondPurchase: Int,
)

@Schema(description = "UC-CLI-028: a draft's whole set of ranges")
internal data class MatrixRangesRequest(
    @field:ArraySchema(arraySchema = Schema(description = "1 to 30 rows, numbered by their order"))
    val ranges: List<MatrixRangeRequest>,
)

@Schema(description = "UC-CLI-030: a rejection")
internal data class MatrixRejectRequest(
    @field:Schema(description = "Why, for the version's creator", minLength = 5, maxLength = 500) val reason: String,
)

/** A row of UC-CLI-028's body. */
internal data class MatrixRangeCommand(
    val ceiling: Long,
    val firstPurchase: Long,
    val secondPurchase: Long,
)

/** A `store_credit_matrix` row as the service reads it. */
internal data class MatrixRow(
    val id: UUID,
    val number: Int,
    val status: MatrixStatus,
    val basedOnId: UUID?,
    val currentRoundId: UUID?,
    val supersededAt: Instant?,
    val discardedBy: UUID?,
    val discardedAt: Instant?,
    val createdBy: UUID,
    val createdAt: Instant,
    val version: Long,
)
