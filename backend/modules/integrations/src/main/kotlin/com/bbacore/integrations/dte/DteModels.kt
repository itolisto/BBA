package com.bbacore.integrations.dte

import com.bbacore.platform.api.list.ListResponse
import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The row's state of the analysis (BR-INT-004; UseCase-INT.md, "The row analysis"), in the order the first that applies wins. */
internal enum class DteRowState {
    DESCARTADA,
    REGISTRADA,
    ANULADA_SAT,
    DUPLICADA,
    EXCEPCION,
    BLOQUEADA,
    CON_OC,
    LISTA,
}

/** What was done with a row, as stored (`dte_import_row.status`); the screens show the analysis' [DteRowState]. */
internal enum class DteStoredStatus { PENDIENTE, REGISTRADA, DESCARTADA }

internal data class DtePerson(
    val id: UUID,
    @field:Schema(description = "Null when the user no longer exists in the company")
    val name: String?,
)

internal data class DteAnnulled(
    val position: Int,
    val rowId: UUID,
    val batchId: UUID,
)

/** A stored row an XML load gave its lines to (UC-INT-002 A4, slice 17-rest). */
internal data class DteAttached(
    val position: Int,
    val rowId: UUID,
    val batchId: UUID,
)

/** An XML's DTE stored with other data, nothing of it stored (UC-INT-002 A5): the fields that differ. */
internal data class DteConflict(
    val position: Int,
    val rowId: UUID,
    @field:ArraySchema(schema = Schema(allowableValues = ["issueDate", "total", "issuerNit"]))
    val fields: List<String>,
)

/**
 * UC-INT-002's `import`: the request's rows stored, the positions skipped, the earlier rows found annulled; since slice 17-rest the
 * stored rows an XML load gave lines to and the DTEs stored with other data (both among the skipped positions).
 */
internal data class DteImportResult(
    val imported: Int,
    val skipped: List<Int>,
    val annulled: List<DteAnnulled>,
    val attached: List<DteAttached> = emptyList(),
    val conflicts: List<DteConflict> = emptyList(),
)

/** UseCase-INT.md, "The batch's shape" (UC-INT-001, UC-INT-002, UC-INT-003). */
internal data class DteBatchResponse(
    val id: UUID,
    val version: Long,
    @field:Schema(allowableValues = ["CSV", "XLSX", "XML"])
    val source: String,
    val fileName: String,
    @field:Schema(description = "Null for an XML load")
    val fileSha256: String?,
    @field:Schema(description = "The lines the import stored, on its rows and on the stored rows it gave lines to (slice 17-rest)")
    val lineCount: Int,
    @field:Schema(description = "The stored rows of earlier batches it gave lines to (slice 17-rest)")
    val attachedCount: Int,
    val rowCount: Int,
    val skippedCount: Int,
    val omittedCount: Int,
    val annulledCount: Int,
    val dateFrom: LocalDate?,
    val dateTo: LocalDate?,
    val total: Long,
    val recordedCount: Int,
    val discardedCount: Int,
    val importedBy: DtePerson,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
    @field:Schema(description = "Only in the answer of an import (UC-INT-002)")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    @field:JsonProperty("import")
    val importResult: DteImportResult? = null,
    @field:Schema(description = "Only on the batch's page (UC-INT-003): a count per state of the whole batch, `bulkReady` and `alert`")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val counts: Map<String, Int>? = null,
    @field:Schema(description = "Only on the batch's page (UC-INT-003): its analysed rows, filtered, sorted and paged")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val rows: ListResponse<DteRowResponse>? = null,
    @field:Schema(description = "Only in the answer of a bulk record (UC-INT-005): each row recorded and its invoice, in row order")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    val recorded: List<DteRecordedView>? = null,
)

/** An invoice a bulk record made (UC-INT-005). */
internal data class DteRecordedInvoice(
    val id: UUID,
    val number: String,
)

/** A row a bulk record recorded, with its invoice (UC-INT-005's `recorded`). */
internal data class DteRecordedView(
    val rowId: UUID,
    val position: Int,
    val invoice: DteRecordedInvoice,
)

internal data class DteIssuer(
    val nit: String,
    val name: String,
)

/** A finding of the analysis: a code of a success payload (UseCase-INT.md, "Error Codes Used"), with machine params. */
internal data class DteIssue(
    val code: String,
    val params: Map<String, Any?> = emptyMap(),
)

internal data class DteSupplierView(
    val id: UUID,
    val code: String,
    val legalName: String,
    val status: String,
)

internal data class DteInvoiceView(
    val id: UUID,
    val number: String,
    @field:Schema(allowableValues = ["CONTABILIZADA", "ANULADA", "PENDIENTE_AUTORIZACION", "DIFERENCIA_RECHAZADA", "DESCARTADA"])
    val status: String,
)

internal data class DteOrderView(
    val id: UUID,
    val number: String,
    val pendingAmount: Long,
)

internal data class DteNamedView(
    val id: UUID,
    val code: String,
    val name: String,
)

/** What UC-INT-005 would record for a `LISTA` row (BR-INT-005). */
internal data class DteExpenseView(
    val account: DteNamedView,
    val costCenter: DteNamedView?,
    val vatCredit: Boolean,
    val base: Long,
    val vat: Long,
)

/** UseCase-INT.md, "The row's shape". */
internal data class DteRowResponse(
    val id: UUID,
    val version: Long,
    val position: Int,
    val issuer: DteIssuer,
    val dteType: String,
    val series: String,
    val number: String,
    val authorization: UUID?,
    val issueDate: LocalDate,
    @field:Schema(allowableValues = ["VIGENTE", "ANULADO"])
    val satStatus: String,
    val satStatusChangedAt: Instant?,
    val currency: String,
    val total: Long,
    val vat: Long?,
    val idp: Long?,
    @field:Schema(description = "Its XML's lines; 0 for a CSV or XLSX row (slice 17-rest)")
    val lineCount: Int,
    @field:Schema(description = "The receiver's NIT its XML named, or null (slice 17-rest)")
    val receiverNit: String?,
    val status: DteRowState,
    val bulkReady: Boolean,
    @field:Schema(
        description =
            "The codes for every reader; the params of a supplier's or the expense's issue only with `supplier.read`, " +
                "of `DUPLICATE_INVOICE` and `DUPLICATE_DIFFERS` only with `supplier_invoice.read`, " +
                "of `ORDER_MATCH` and `OPEN_ORDERS` only with `purchase_order.read`",
    )
    val issues: List<DteIssue>,
    @field:Schema(
        allowableValues = ["ANULADA_SAT_REGISTRADA", "DUPLICADA_DIFIERE"],
        description = "Null without `supplier_invoice.read`",
    )
    val alert: String?,
    @field:Schema(description = "Null without `supplier.read`")
    val supplier: DteSupplierView?,
    @field:Schema(description = "Null without `supplier_invoice.read`")
    val invoice: DteInvoiceView?,
    @field:Schema(description = "Empty without `purchase_order.read`")
    val orders: List<DteOrderView>,
    @field:Schema(description = "Null without `supplier.read`")
    val expense: DteExpenseView?,
    val recordedAt: Instant?,
    val recordedBy: DtePerson?,
    val discardReason: String?,
    val discardedAt: Instant?,
    val discardedBy: DtePerson?,
    @field:Schema(description = "UC-INT-008 only (the rows of one NIT across batches): the row's batch; null in UC-INT-003's batch")
    val batch: DteRowBatch? = null,
)

/** UC-INT-008: the batch a row came in. */
internal data class DteRowBatch(
    val id: UUID,
    val fileName: String,
    val importedAt: Instant,
)

// ---- request bodies, for the OpenAPI document (the controllers read the JSON with JsonBody) -----------------------------------

internal data class DteRowRequest(
    @field:Schema(description = "Normalised as BR-SUP-007", maxLength = 20)
    val issuerNit: String,
    @field:Schema(maxLength = 200)
    val issuerName: String,
    @field:Schema(description = "SAT's code, 2 to 10 letters", example = "FACT")
    val dteType: String,
    @field:Schema(maxLength = 20, pattern = "^[A-Za-z0-9-]{1,20}$")
    val series: String,
    @field:Schema(maxLength = 20, pattern = "^[A-Za-z0-9-]{1,20}$")
    val number: String,
    val authorization: UUID?,
    val issueDate: LocalDate,
    @field:Schema(allowableValues = ["VIGENTE", "ANULADO"])
    val satStatus: String,
    @field:Schema(description = "Default GTQ", example = "GTQ")
    val currency: String?,
    @field:Schema(minimum = "1", maximum = "1000000000000")
    val total: Long,
    val vat: Long?,
    val idp: Long?,
    @field:Schema(description = "An XML load only: the receiver's NIT, normalised as BR-SUP-007")
    val receiverNit: String?,
    @field:Schema(description = "An XML load only: 1 to 200 lines adding to the total within one cent")
    val lines: List<DteLineRequest>?,
)

/** A line of a DTE's XML (BR-INT-009). */
internal data class DteLineRequest(
    @field:Schema(maxLength = 500)
    val description: String,
    @field:Schema(maxLength = 40)
    val unit: String?,
    @field:Schema(allowableValues = ["B", "S"])
    val kind: String,
    @field:Schema(description = "Thousandths of the DTE's unit", minimum = "1", maximum = "999999999999")
    val quantity: Long,
    @field:Schema(description = "Cents, IVA included", minimum = "0", maximum = "1000000000000")
    val total: Long,
    val vat: Long?,
    val idp: Long?,
    val otherTax: Long?,
)

/** A file of an XML load, for the audit event (BR-INT-009). */
internal data class DteFileRequest(
    @field:Schema(maxLength = 200)
    val name: String,
    @field:Schema(pattern = "^[0-9a-fA-F]{64}$")
    val sha256: String,
)

internal data class ImportDteBatchRequest(
    @field:Schema(allowableValues = ["CSV", "XLSX", "XML"])
    val source: String,
    @field:Schema(maxLength = 200)
    val fileName: String,
    @field:Schema(pattern = "^[0-9a-fA-F]{64}$", description = "Not with XML")
    val fileSha256: String?,
    @field:Schema(description = "XML only: 1 to 200 files")
    val files: List<DteFileRequest>?,
    @field:Schema(minimum = "0", maximum = "1000000")
    val omittedRows: Int?,
    @field:Schema(description = "1 to 2 000 rows (200 for XML)")
    val rows: List<DteRowRequest>,
)

/** UC-INT-005's body. */
internal data class RecordDteRowsRequest(
    val branchId: UUID,
    @field:Schema(description = "1 to 50 distinct row ids of the batch")
    val rowIds: List<UUID>,
)

internal data class DiscardDteRowRequest(
    @field:Schema(maxLength = 500)
    val reason: String,
)

/** UC-INT-011: a row's lines with the map's answer for each (slice 17-rest). */
internal data class DteRowLinesResponse(
    val rowId: UUID,
    val version: Long,
    val issuerNit: String,
    val lineCount: Int,
    val items: List<DteLineView>,
)

/** UC-INT-011: one line of a row's XML. */
internal data class DteLineView(
    val lineNo: Int,
    val description: String,
    val unit: String,
    @field:Schema(allowableValues = ["B", "S"])
    val kind: String,
    @field:Schema(description = "Thousandths of the DTE's unit")
    val quantity: Long,
    val total: Long,
    val vat: Long,
    val idp: Long,
    val otherTax: Long,
    @field:Schema(description = "The equivalence its key finds (BR-INT-010), or null")
    val map: DteLineMap?,
    @field:Schema(description = "When the line resolves: its base quantity and price per base unit; else null")
    val resolved: DteLineResolved?,
    @field:Schema(description = "Why the line does not resolve; null when it does")
    val issue: DteIssue?,
)

internal data class DteMapProduct(
    val id: UUID,
    val code: String,
    val name: String,
    val unit: String,
)

internal data class DteLineMap(
    val id: UUID,
    val version: Long,
    val product: DteMapProduct,
    val factor: Long,
)

internal data class DteLineResolved(
    val productId: UUID,
    @field:Schema(description = "Thousandths of the base unit")
    val baseQuantity: Long,
    @field:Schema(description = "Cents per base unit, IVA included")
    val unitPrice: Long,
)
