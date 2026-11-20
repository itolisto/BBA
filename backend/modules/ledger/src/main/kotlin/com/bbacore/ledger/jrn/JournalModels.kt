package com.bbacore.ledger.jrn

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
)

/** One entry in the register, without its lines (UC-JRN-002). */
internal data class EntrySummaryResponse(
    val id: UUID,
    val number: String,
    @field:Schema(allowableValues = ["DI", "AJ"])
    val type: String,
    @field:Schema(allowableValues = ["MANUAL", "REVERSAL"])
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
    @field:Schema(allowableValues = ["DI", "AJ"])
    val type: String,
    @field:Schema(allowableValues = ["MANUAL", "REVERSAL"])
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
)
