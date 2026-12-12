package com.bbacore.purchasing.imp

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * BR-PUR-015: the import file's state. `ABIERTO` takes documents; `CIERRE_SOLICITADO` and `CERRADO` are slice 16d's (the close and
 * its approval); `CANCELADO` is a file cancelled while nothing was attached.
 */
internal enum class ImportFileStatus { ABIERTO, CIERRE_SOLICITADO, CERRADO, CANCELADO }

/** BR-PUR-017: a DUCA is posted when recorded and annulled by a void. */
internal enum class DucaStatus { CONTABILIZADA, ANULADA }

/**
 * BR-PUR-016: the rubros of an import file, a dated list in code (no user-added rubros): the merchandise and the seven costs, each
 * capitalised, IVA never (a-51 a). The names are those of `supplier_invoice_line.rubro`.
 */
internal enum class ImportRubro(
    val cost: Boolean,
) {
    MERCADERIA(false),
    FLETE_INTERNACIONAL(true),
    SEGURO(true),
    DAI(true),
    AGENTE_ADUANERO(true),
    TRANSPORTE_LOCAL(true),
    IMPUESTOS_NO_RECUPERABLES(true),
    OTROS_COSTOS(true),
    ;

    companion object {
        val COSTS: List<ImportRubro> = entries.filter { it.cost }
    }
}

// ---- commands ---------------------------------------------------------------------------------------------------------------------

internal data class ImportLineCommand(
    val productId: UUID,
    val quantity: Long,
    val amountUsd: Long,
)

internal data class ImportFileCommand(
    val supplierId: UUID,
    val branchId: UUID,
    val fileDate: LocalDate,
    val eta: LocalDate?,
    val shipmentRef: String?,
    val lines: List<ImportLineCommand>,
)

/** A change of an open file (UC-PUR-023): a field absent is left as it is; [lines], when sent, replaces every line. */
internal data class ImportFilePatch(
    val etaGiven: Boolean,
    val eta: LocalDate?,
    val shipmentGiven: Boolean,
    val shipmentRef: String?,
    val rubrosReviewed: List<ImportRubro>?,
    val lines: List<ImportLineCommand>?,
)

internal data class DucaCommand(
    val ducaNumber: String,
    val ducaDate: LocalDate,
    val dai: Long,
    val iva: Long,
)

internal data class ImportFileFilter(
    val supplierId: UUID?,
    val statuses: List<ImportFileStatus>,
    val branchId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
)

// ---- responses --------------------------------------------------------------------------------------------------------------------

@Schema(description = "One line of an import file (UC-PUR-021): a product of the shipment, its quantity and its value in US dollars")
internal data class ImportFileLineResponse(
    val lineNo: Int,
    val productId: UUID,
    val productCode: String,
    val productName: String,
    @field:Schema(description = "Thousandths of the product's unit") val quantity: Long,
    @field:Schema(description = "US dollar cents") val amountUsd: Long,
    @field:Schema(
        description = "Cents of quetzales: the line's base at the file's rate, written at the close (slice 16d); null before",
    ) val baseGtq: Long?,
    @field:Schema(description = "Cents: the costs allocated to the line at the close; null before") val allocated: Long?,
    @field:Schema(description = "Cents: the landed total the stock enters at; null before the close") val landedTotal: Long?,
)

@Schema(description = "The file's DUCA (UC-PUR-024, BR-PUR-017)")
internal data class DucaResponse(
    val id: UUID,
    val ducaNumber: String,
    val ducaDate: LocalDate,
    @field:Schema(description = "Quetzales per dollar, the stored rate of that date (at most 6 decimals), a decimal string") val rate:
        String,
    val rateDate: LocalDate,
    @field:Schema(description = "Cents of quetzales") val dai: Long,
    @field:Schema(description = "Cents of quetzales") val iva: Long,
    val status: DucaStatus,
    val entryId: UUID,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: UUID?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    @field:Schema(description = "The payment to SAT of this DUCA that is pending or posted (UC-PAY-020 A2); null when none holds it")
    val payment: DucaPaymentRef? = null,
)

@Schema(description = "The payment to SAT that holds a DUCA (BR-PUR-017, since slice 16f)")
internal data class DucaPaymentRef(
    val id: UUID,
    @field:Schema(description = "`PSA-YYYY-NNNNNN`") val number: String,
    @field:Schema(allowableValues = ["PENDIENTE_APROBACION", "CONTABILIZADO"]) val status: String,
)

@Schema(description = "An advance attached to the file (UC-PUR-021, BR-PUR-021)")
internal data class ImportAdvanceResponse(
    val advanceId: UUID,
    @field:Schema(description = "`ANT-YYYY-NNNNNN`") val number: String,
    @field:Schema(description = "Cents of quetzales: the advance's amount") val amount: Long,
    @field:Schema(description = "Cents: what it still holds, the advance's open balance") val balance: Long,
    @field:Schema(description = "Cents: what the file's live invoices applied of it (BR-PAY-032, slice 16f-a)") val applied: Long,
    val attachedAt: Instant,
    val detachedAt: Instant?,
    val detachedReason: String?,
)

@Schema(description = "A supplier invoice of the file (UC-PAY-003 as revised), with the lines of each rubro")
internal data class ImportDocumentResponse(
    val invoiceId: UUID,
    @field:Schema(description = "`CMP-YYYY-NNNNNN`") val number: String,
    val status: String,
    val invoiceDate: LocalDate,
    @field:Schema(description = "Cents of quetzales: the invoice's total") val total: Long,
    @field:Schema(description = "Cents of quetzales: the part of it an attached import advance paid (BR-PAY-032, slice 16f-a)")
    val advanceApplied: Long,
)

@Schema(description = "A rubro of the file with what its live documents bill (UC-PUR-021, BR-PUR-016)")
internal data class ImportRubroResponse(
    val rubro: ImportRubro,
    @field:Schema(
        description = "Ticked reviewed with no document (the close control, slice 16d); always false for the merchandise",
    ) val reviewed: Boolean,
    @field:Schema(description = "How many live invoices of the file bill it") val documents: Int,
    @field:Schema(description = "US dollar cents the live invoices bill under it") val amountUsd: Long,
    @field:Schema(description = "Cents of quetzales: their amounts, each converted once at recording (a-49 a)") val amountGtq: Long,
)

@Schema(description = "A row of the list of import files (UC-PUR-020)")
internal data class ImportFileSummary(
    val id: UUID,
    @field:Schema(description = "`IMP-YYYY-NNNNNN`") val number: String,
    val supplierId: UUID,
    val supplierCode: String,
    val supplierName: String,
    val branchId: UUID,
    val branchCode: String,
    val fileDate: LocalDate,
    val eta: LocalDate?,
    val shipmentRef: String?,
    @field:Schema(description = "Quetzales per dollar, fixed by the DUCA, a decimal string; null until then") val rate: String?,
    val status: ImportFileStatus,
    @field:Schema(description = "The sum of the lines' amounts, US dollar cents") val totalUsd: Long,
    val lineCount: Int,
    val documentCount: Int,
    val version: Long,
)

@Schema(description = "An import file (UC-PUR-020, UC-PUR-021)")
internal data class ImportFileResponse(
    val id: UUID,
    @field:Schema(description = "`IMP-YYYY-NNNNNN`") val number: String,
    val supplierId: UUID,
    val supplierCode: String,
    val supplierName: String,
    val branchId: UUID,
    val branchCode: String,
    val fileDate: LocalDate,
    val eta: LocalDate?,
    val shipmentRef: String?,
    @field:Schema(allowableValues = ["USD"]) val currency: String,
    @field:Schema(
        description = "Quetzales per dollar, fixed by the DUCA (a-48 c), a decimal string; null until a DUCA is recorded",
    ) val rate: String?,
    val status: ImportFileStatus,
    val closedOn: LocalDate?,
    @field:Schema(description = "The sum of the lines' amounts, US dollar cents") val totalUsd: Long,
    val lineCount: Int,
    @field:Schema(description = "How many live invoices of the file") val documentCount: Int,
    val cancelReason: String?,
    val cancelledAt: Instant?,
    val cancelledBy: UUID?,
    @field:Schema(description = "Who requested the close while it waits or after it closed (UC-PUR-027); null before") val closeRequestedBy:
        UUID?,
    val closeRequestedAt: Instant?,
    @field:Schema(description = "The close's entry once closed (UC-PUR-028)") val closeEntryId: UUID?,
    @field:Schema(description = "The control panel (UC-PUR-021, BR-PUR-018) of a file not yet closed or cancelled; null otherwise")
    val control: ImportControlResponse?,
    val lines: List<ImportFileLineResponse>,
    val rubros: List<ImportRubroResponse>,
    @field:Schema(description = "The live DUCA, null when none") val duca: DucaResponse?,
    @field:Schema(description = "Every DUCA of the file, newest first, the annulled ones too") val ducas: List<DucaResponse>,
    val advances: List<ImportAdvanceResponse>,
    val documents: List<ImportDocumentResponse>,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

// ---- request bodies (the OpenAPI contract of the controller's parsing) -------------------------------------------------------------

@Schema(description = "A line of the file")
internal data class ImportFileLineRequest(
    val productId: UUID,
    @field:Schema(description = "Thousandths of the unit, 1 to 1 000 000 000 000") val quantity: Long,
    @field:Schema(description = "US dollar cents, 1 to 1 000 000 000 000") val amountUsd: Long,
)

@Schema(description = "UC-PUR-022: a new file of a supplier from abroad")
internal data class ImportFileRequest(
    val supplierId: UUID,
    val branchId: UUID,
    val fileDate: LocalDate,
    val eta: LocalDate?,
    @field:Schema(description = "Bill of lading, container or tracking reference, 1 to 80 characters") val shipmentRef: String?,
    @field:Schema(description = "1 to 500 lines, one per product") val lines: List<ImportFileLineRequest>,
)

@Schema(description = "UC-PUR-023: a change of an open file; a field absent stays; `lines`, when sent, replaces every line")
internal data class ImportFilePatchRequest(
    val eta: LocalDate?,
    val shipmentRef: String?,
    @field:Schema(description = "The cost rubros ticked reviewed with no document (the close control, slice 16d)") val rubrosReviewed:
        List<ImportRubro>?,
    val lines: List<ImportFileLineRequest>?,
)

@Schema(description = "UC-PUR-023: the cancellation of a file with nothing attached")
internal data class ImportFileCancelRequest(
    @field:Schema(description = "1 to 500 characters") val reason: String,
)

@Schema(description = "UC-PUR-024: the DUCA of the file; the quetzal amounts are as the customs declaration states them")
internal data class DucaRequest(
    @field:Schema(description = "1 to 40 characters") val ducaNumber: String,
    @field:Schema(description = "The rate is the stored one of that date or of the 7 days before") val ducaDate: LocalDate,
    @field:Schema(description = "Cents of quetzales, 0 to 1 000 000 000 000") val dai: Long,
    @field:Schema(description = "Cents of quetzales, 0 to 1 000 000 000 000; DAI and IVA together above 0") val iva: Long,
)

@Schema(description = "UC-PUR-025: the void of a DUCA, with its reason")
internal data class DucaVoidRequest(
    @field:Schema(description = "1 to 500 characters") val reason: String,
)

@Schema(description = "UC-PUR-026: attach an import advance of the file's supplier")
internal data class ImportAdvanceAttachRequest(
    val advanceId: UUID,
)

@Schema(description = "UC-PUR-026: detach an advance's leftover from the file, with a reason")
internal data class ImportAdvanceDetachRequest(
    @field:Schema(description = "1 to 500 characters") val reason: String,
)

@Schema(description = "One check of the control panel (BR-PUR-018)")
internal data class ImportCheckResponse(
    val code: ImportCheck,
    val passed: Boolean,
    @field:Schema(description = "What fails: document or advance numbers, product codes, rubros, `NO_COST` or `DATE`; empty when it passes")
    val detail: List<String>,
)

@Schema(description = "A line's allocation of the costs (BR-PUR-020): the preview before the close, what the stock entered at after it")
internal data class ImportAllocationResponse(
    val lineNo: Int,
    val productId: UUID,
    @field:Schema(description = "Cents of quetzales: the line's merchandise as the live invoices booked it") val baseGtq: Long,
    @field:Schema(description = "Cents: the costs the line takes") val allocated: Long,
    @field:Schema(description = "Cents: base plus allocated") val landedTotal: Long,
)

@Schema(
    description = "The control panel of a file (BR-PUR-018): the checks, their allocation, and whether the close may be requested",
)
internal data class ImportControlResponse(
    val checks: List<ImportCheckResponse>,
    val allocation: List<ImportAllocationResponse>,
    @field:Schema(description = "Cents of quetzales: the merchandise") val merchandiseGtq: Long,
    @field:Schema(description = "Cents of quetzales: the costs to spread, the DAI included") val costsGtq: Long,
    @field:Schema(description = "The date the close would carry if decided today") val closeDate: LocalDate,
    @field:Schema(description = "Every check passes") val canClose: Boolean,
    @field:Schema(description = "Cents of quetzales: what the file's live invoices applied of its attached advances (slice 16f-a)")
    val advancesApplied: Long,
)

@Schema(description = "UC-PUR-029: the rejection of a requested close, with its reason")
internal data class ImportCloseRejectRequest(
    @field:Schema(description = "1 to 500 characters") val reason: String,
)
