package com.bbacore.ledger.jrn

import com.bbacore.org.api.DimensionRef
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The account of a line as the API shows it. */
internal data class EntryAccountResponse(
    val id: UUID,
    val code: String,
    val name: String,
)

internal data class EntryLineResponse(
    val lineNo: Int,
    val account: EntryAccountResponse,
    val description: String?,
    val debit: Long,
    val credit: Long,
    /** The line's dimension values (BR-JRN-013), as they are now; null when the line carries none of that kind. */
    val branch: DimensionRef?,
    val costCenter: DimensionRef?,
    val businessLine: DimensionRef?,
    val project: DimensionRef?,
)

/** The document a module posted the entry for (ADR-0016); null on a manual entry and on a reversal. */
internal data class EntryDocumentResponse(
    @field:Schema(
        allowableValues = [
            "BANK_MOVEMENT", "CARD_SETTLEMENT", "SUPPLIER_INVOICE", "SUPPLIER_PAYMENT", "SALE", "RECEIPT", "CASH_DEPOSIT", "CASH_SESSION",
            "CASH_DEPOSIT_CORRECTION", "RECEIPT_RETURN",
        ],
    )
    val type: String,
    val id: UUID,
    @field:Schema(allowableValues = ["MAIN", "COST"])
    val purpose: String,
)

/** One entry in the register, without its lines (UC-JRN-002). */
internal data class EntrySummaryResponse(
    val id: UUID,
    val number: String,
    @field:Schema(allowableValues = ["DI", "AJ", "IN", "EG", "TB", "CO", "VE"])
    val type: String,
    @field:Schema(allowableValues = ["MANUAL", "REVERSAL", "TREASURY", "PURCHASING", "SALES"])
    val origin: String,
    val date: LocalDate,
    val periodId: UUID,
    val concept: String?,
    @field:Schema(allowableValues = ["POSTED", "VOIDED"])
    val status: String,
    val currency: String,
    val total: Long,
    val lineCount: Int,
    val reference: String?,
    val reversalOf: UUID?,
    val reversedBy: UUID?,
    val voidReason: String?,
    val document: EntryDocumentResponse?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
) {
    fun withLines(lines: List<EntryLineResponse>) =
        EntryResponse(
            id,
            number,
            type,
            origin,
            date,
            periodId,
            concept,
            status,
            currency,
            total,
            lineCount,
            reference,
            reversalOf,
            reversedBy,
            voidReason,
            document,
            lines,
            version,
            createdAt,
            createdBy,
            updatedAt,
            updatedBy,
        )
}

/** One entry with its lines (UC-JRN-001, 003, 004). */
internal data class EntryResponse(
    val id: UUID,
    val number: String,
    @field:Schema(allowableValues = ["DI", "AJ", "IN", "EG", "TB", "CO", "VE"])
    val type: String,
    @field:Schema(allowableValues = ["MANUAL", "REVERSAL", "TREASURY", "PURCHASING", "SALES"])
    val origin: String,
    val date: LocalDate,
    val periodId: UUID,
    val concept: String?,
    @field:Schema(allowableValues = ["POSTED", "VOIDED"])
    val status: String,
    val currency: String,
    val total: Long,
    val lineCount: Int,
    val reference: String?,
    val reversalOf: UUID?,
    val reversedBy: UUID?,
    val voidReason: String?,
    val document: EntryDocumentResponse?,
    val lines: List<EntryLineResponse>,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

/** The body of `POST /journal-entries`, for the OpenAPI document. */
internal data class PostEntryRequest(
    val date: LocalDate,
    val concept: String?,
    @field:Schema(
        description = "The number of the document behind the entry (an invoice, a receipt), at most 30 characters",
        maxLength = 30,
    )
    val reference: String?,
    val lines: List<PostEntryLineRequest>,
)

internal data class PostEntryLineRequest(
    val accountId: UUID,
    val description: String?,
    /** Cents, 0 to 1 000 000 000 000. */
    val debit: Long,
    /** Cents, 0 to 1 000 000 000 000. */
    val credit: Long,
    @field:Schema(description = "An active branch, or null")
    val branchId: UUID?,
    @field:Schema(description = "An active cost centre; required when the account requires one")
    val costCenterId: UUID?,
    @field:Schema(description = "An active business line; required when the account requires one")
    val businessLineId: UUID?,
    @field:Schema(description = "An active project; required when the account requires one")
    val projectId: UUID?,
)

/** The body of `POST /journal-entries/{id}/void`, for the OpenAPI document. */
internal data class VoidEntryRequest(
    val reason: String,
)

/** What a valid body of a posting holds. */
internal data class PostEntryCommand(
    val date: LocalDate,
    val concept: String?,
    val reference: String?,
    val lines: List<LineCommand>,
)

internal data class LineCommand(
    val accountId: UUID,
    val description: String?,
    val debit: Long,
    val credit: Long,
    val branchId: UUID? = null,
    val costCenterId: UUID? = null,
    val businessLineId: UUID? = null,
    val projectId: UUID? = null,
) {
    /** The value of [kind] the line names, or null. */
    fun dimension(kind: com.bbacore.org.api.DimensionKind): UUID? =
        when (kind) {
            com.bbacore.org.api.DimensionKind.BRANCH -> branchId
            com.bbacore.org.api.DimensionKind.COST_CENTER -> costCenterId
            com.bbacore.org.api.DimensionKind.BUSINESS_LINE -> businessLineId
            com.bbacore.org.api.DimensionKind.PROJECT -> projectId
            com.bbacore.org.api.DimensionKind.REGION -> null
        }
}
