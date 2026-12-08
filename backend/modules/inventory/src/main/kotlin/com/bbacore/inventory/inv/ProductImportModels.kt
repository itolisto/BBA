package com.bbacore.inventory.inv

import io.swagger.v3.oas.annotations.media.Schema
import java.util.UUID

/** One row of a chunk of the item import (UC-INV-035, UC-INV-036; BR-INV-033), its texts trimmed by the controller. */
internal data class ImportRow(
    val code: String,
    val barcode: String?,
    val name: String,
    val unit: String,
    val reviewNote: String?,
    val classCode: String,
    val familyCode: String,
    val familyName: String,
    val subfamilyCode: String,
    val subfamilyName: String,
) {
    val familyPath: String get() = "$classCode/$familyCode"
    val subfamilyPath: String get() = "$classCode/$familyCode/$subfamilyCode"
}

@Schema(description = "The body of UC-INV-035 and UC-INV-036: 1 to 499 rows of the item master")
internal data class ProductImportRequest(
    @field:Schema(minLength = 1, maxLength = 499) val rows: List<ProductImportRowRequest>,
)

@Schema(description = "A good of the item master; the price, the cost, the stock, the kind and the load status are never sent")
internal data class ProductImportRowRequest(
    @field:Schema(description = "The product's code, kept (BR-INV-018 generates none)", pattern = "^[A-Z0-9][A-Z0-9._-]*$", maxLength = 30)
    val code: String,
    @field:Schema(pattern = "^[0-9A-Za-z-]+$", maxLength = 50) val barcode: String?,
    @field:Schema(maxLength = 200) val name: String,
    @field:Schema(description = "Required", maxLength = 20) val unit: String,
    @field:Schema(description = "The file's reason to look at the row (\"REVISAR\")", maxLength = 500) val reviewNote: String?,
    @field:Schema(description = "An existing class", pattern = "^[A-Z0-9]{1,6}$") val classCode: String,
    @field:Schema(pattern = "^[A-Z0-9]{1,6}$") val familyCode: String,
    @field:Schema(maxLength = 100) val familyName: String,
    @field:Schema(pattern = "^[A-Z0-9]{1,6}$") val subfamilyCode: String,
    @field:Schema(maxLength = 100) val subfamilyName: String,
)

/** UC-INV-035: a row's outcome. */
internal enum class ImportOutcome { NEW, EXISTS, REFUSED }

@Schema(description = "Why a row would be refused (UC-INV-035)")
internal data class ImportProblem(
    @field:Schema(description = "The row's field: `classCode`, `familyCode`, `familyName`, `subfamilyCode`, `subfamilyName`, `barcode`")
    val field: String,
    @field:Schema(
        description = "`INV_IMPORT_CLASS_UNKNOWN`, `INV_IMPORT_NODE_NAME_MISMATCH`, `INV_IMPORT_BARCODE_TAKEN` or `REFERENCE_INACTIVE`",
    )
    val code: String,
    @field:Schema(description = "`path` for a node named otherwise, `product` for a taken barcode") val params: Map<String, Any?>,
)

internal data class ImportRowResult(
    @field:Schema(description = "1-based in the chunk") val row: Int,
    val code: String,
    val outcome: ImportOutcome,
    val problems: List<ImportProblem>,
)

internal data class ImportCounts(
    val new: Int,
    val exists: Int,
    val refused: Int,
)

@Schema(description = "A family or subfamily the chunk creates")
internal data class ImportNode(
    @field:Schema(description = "Null in a check (UC-INV-035): nothing is written") val id: UUID?,
    val path: String,
    @field:Schema(description = "2 family, 3 subfamily") val level: Int,
    val name: String,
)

@Schema(description = "UC-INV-035: what the chunk would do; nothing is written")
internal data class ProductImportCheckResponse(
    @field:Schema(description = "In request order") val rows: List<ImportRowResult>,
    val counts: ImportCounts,
    @field:Schema(description = "Each node once, families first, by path") val newNodes: List<ImportNode>,
)

internal data class ImportedProduct(
    val row: Int,
    val id: UUID,
    val code: String,
)

internal data class SkippedRow(
    val row: Int,
    val code: String,
)

@Schema(description = "UC-INV-036: what the chunk did")
internal data class ProductImportResponse(
    @field:Schema(description = "In row order") val created: List<ImportedProduct>,
    @field:Schema(description = "The rows whose code already existed, never changed") val skipped: List<SkippedRow>,
    @field:Schema(description = "Families first, by path") val newNodes: List<ImportNode>,
)
