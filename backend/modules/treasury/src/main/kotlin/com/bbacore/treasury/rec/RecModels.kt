package com.bbacore.treasury.rec

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.annotation.JsonProperty
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

// ---- states and kinds (glossary) ----------------------------------------------------------------------------------------------

internal enum class StatementStatus { ABIERTO, CERRADO, DESCARTADO }

internal enum class StatementLineKind { MOVIMIENTO, SALDO_INICIAL }

internal enum class StatementLineStatus { PENDIENTE, CONCILIADA, DESCARTADA }

internal enum class StatementSource { CSV, MANUAL }

internal enum class MatchStatus { ACTIVA, DESHECHA }

/**
 * Why a suggested pair was proposed (UC-TRE-022): `REFERENCE` equal references, `REFERENCE_PARTIAL` one ending with the other's
 * digits, `DATE` only the amount and the nearest date.
 */
internal enum class SuggestionReason { REFERENCE, REFERENCE_PARTIAL, DATE }

/** The date formats a CSV mapping names (UC-TRE-009, "API Endpoint"). */
internal val DATE_FORMATS = listOf("DD/MM/YYYY", "D/M/YYYY", "YYYY-MM-DD", "DD-MM-YYYY", "MM/DD/YYYY")

internal val DECIMAL_SEPARATORS = listOf(".", ",")

// ---- answers ----------------------------------------------------------------------------------------------------------------

@Schema(description = "A bank account as a statement shows it")
internal data class StatementBankAccountRef(
    val id: UUID,
    val name: String,
    val bankName: String,
    val active: Boolean,
)

@Schema(description = "The outstanding items in cents (BR-TRE-012): live while ABIERTO, frozen once CERRADO")
internal data class OutstandingTotals(
    @field:Schema(description = "Unmatched book debits on or before the month end (deposits in transit)") val bookDebits: Long,
    @field:Schema(description = "Unmatched book credits on or before the month end (cheques and payments not cleared)")
    val bookCredits: Long,
    @field:Schema(description = "Unmatched statement lines above zero up to this statement") val bankCredits: Long,
    @field:Schema(description = "Unmatched statement lines below zero up to this statement, as a positive amount") val bankDebits: Long,
)

@Schema(description = "The previous month's statement of the bank account")
internal data class StatementPreviousRef(
    val id: UUID,
    val year: Int,
    val month: Int,
    val status: StatementStatus,
)

@Schema(description = "A reopening of the statement (UC-TRE-024)")
internal data class StatementReopeningResponse(
    val at: Instant,
    val by: UUID,
    val byName: String?,
    val reason: String,
)

@Schema(description = "What an import wrote (UC-TRE-009)")
internal data class StatementImportResult(
    @field:Schema(description = "The batch written, null when every line was a duplicate") val batch: Int?,
    val imported: Int,
    @field:Schema(description = "The indexes (from 0) of the request's lines skipped as duplicates") val skipped: List<Int>,
)

@Schema(
    description = "A bank statement of one bank account and month (UC-TRE-009, UC-TRE-010, UC-TRE-013, UC-TRE-019, UC-TRE-024, UC-TRE-025)",
)
internal data class BankStatementResponse(
    val id: UUID,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
    val bankAccount: StatementBankAccountRef,
    val year: Int,
    val month: Int,
    val status: StatementStatus,
    @field:Schema(description = "Cents: the first statement's as given; another's, the previous one's closing balance once it is closed")
    val openingBalance: Long?,
    @field:Schema(description = "Cents: the live movement lines (not the opening line)") val linesTotal: Long,
    val lineCount: Long,
    val unmatchedCount: Long,
    val discardedCount: Long,
    @field:Schema(description = "Cents, typed at the close; null while ABIERTO") val closingBalance: Long?,
    @field:Schema(description = "Cents: the ledger account's balance at the month end, live while ABIERTO, frozen at the close")
    val bookBalance: Long,
    val outstanding: OutstandingTotals,
    @field:Schema(description = "Cents: the running balance of the month's last line, or the closing balance once closed") val lastBalance:
        Long?,
    @field:Schema(description = "Cents: lastBalance less the opening and the lines; 0 once closed") val difference: Long?,
    val previous: StatementPreviousRef?,
    @field:Schema(description = "ABIERTO and the previous CERRADO or none (BR-TRE-011)") val canMatch: Boolean,
    val closedAt: Instant?,
    val closedBy: UUID?,
    val closedByName: String?,
    val reopenings: List<StatementReopeningResponse>,
    @field:Schema(description = "Only in the answer of an import (UC-TRE-009)")
    @field:JsonInclude(JsonInclude.Include.NON_NULL)
    @field:JsonProperty("import")
    val importResult: StatementImportResult? = null,
)

@Schema(description = "The live match a line or a book item is in, and the statement it was made in")
internal data class LineMatchRef(
    val id: UUID,
    val statementId: UUID,
    val year: Int,
    val month: Int,
)

@Schema(description = "A line of a bank statement (UC-TRE-020)")
internal data class StatementLineResponse(
    val id: UUID,
    val statementId: UUID,
    val kind: StatementLineKind,
    val batch: Int,
    val position: Int,
    val date: LocalDate,
    val description: String?,
    val reference: String?,
    @field:Schema(description = "Signed cents: above zero brings money in") val amount: Long,
    @field:Schema(description = "Cents, the bank's running balance after the line") val balance: Long?,
    val status: StatementLineStatus,
    val match: LineMatchRef?,
    val discardReason: String?,
    val discardedAt: Instant?,
    val discardedBy: UUID?,
)

@Schema(description = "The document a book item's entry belongs to")
internal data class BookDocumentRef(
    val type: String,
    val id: UUID,
)

@Schema(description = "A book item of the bank account: a journal line on its ledger account (UC-TRE-021)")
internal data class BookItemResponse(
    val entryId: UUID,
    val lineNo: Int,
    val entryNumber: String,
    val date: LocalDate,
    val type: String,
    val origin: String,
    val document: BookDocumentRef?,
    @field:Schema(
        description =
            "The head of the document chain the item belongs to (a cash deposit for itself and its corrections, a receipt for itself " +
                "and its returns); null when the item's chain is its own entry. A match of book items alone is free within one chain " +
                "(UC-TRE-011 A5)",
    )
    val chain: BookDocumentRef?,
    val reference: String?,
    @field:Schema(description = "The cheque, transfer or slip number the document holds") val bankReference: String?,
    @field:Schema(description = "The bank's lot of an ACH or electronic supplier payment, once completed (UC-PAY-025)") val lot: String?,
    @field:Schema(description = "The supplier's or customer's name the document names") val party: String?,
    val concept: String?,
    val description: String?,
    @field:Schema(description = "Signed cents: debit less credit") val amount: Long,
    @field:Schema(allowableValues = ["POSTED", "VOIDED"]) val entryStatus: String,
    @field:Schema(
        description =
            "A voided entry's reversal, or a reversal's original; null for any other entry. A voided entry is a book item only when its " +
                "reversal is dated after it, and then so is the reversal; the entry and its own reversal alone are one chain " +
                "(BR-TRE-011, UC-TRE-011 A5)",
    )
    val counterpartEntryId: UUID?,
    val match: LineMatchRef?,
)

@Schema(description = "A line of a match")
internal data class MatchLineRef(
    val id: UUID,
    val statementId: UUID,
    val date: LocalDate,
    val reference: String?,
    val amount: Long,
)

@Schema(description = "A book item of a match")
internal data class MatchItemRef(
    val entryId: UUID,
    val lineNo: Int,
    val entryNumber: String,
    val date: LocalDate,
    val amount: Long,
    @field:Schema(allowableValues = ["POSTED", "VOIDED"]) val entryStatus: String,
)

@Schema(description = "A match of statement lines with book items (UC-TRE-011, UC-TRE-023)")
internal data class BankMatchResponse(
    val id: UUID,
    @field:Schema(description = "1 while live, 2 once removed") val version: Long,
    val statementId: UUID,
    val status: MatchStatus,
    val lines: List<MatchLineRef>,
    val items: List<MatchItemRef>,
    val total: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val removedAt: Instant?,
    val removedBy: UUID?,
    val removeReason: String?,
)

@Schema(description = "A proposed pair of a pending line and an unmatched book item (UC-TRE-022)")
internal data class SuggestionResponse(
    val line: StatementLineResponse,
    val item: BookItemResponse,
    val reason: SuggestionReason,
    @field:Schema(description = "The item's date less the line's, in days") val days: Long,
)

@Schema(description = "The pairs proposed for a statement (UC-TRE-022)")
internal data class SuggestionsResponse(
    val items: List<SuggestionResponse>,
    @field:Schema(
        description =
            "True when candidates were left out (an amount held by more than 20 lines or items, more than five per line or per item, " +
                "or the overall cap): the pairs shown are " +
                "still each the other's best among those weighed, and others may come once these are matched",
    )
    val truncated: Boolean = false,
)

@Schema(description = "A CSV column mapping (UC-TRE-009), columns numbered from 1")
internal data class StatementFormatResponse(
    val dateColumn: Int,
    val descriptionColumn: Int?,
    val referenceColumn: Int?,
    val amountColumn: Int?,
    val debitColumn: Int?,
    val creditColumn: Int?,
    val balanceColumn: Int?,
    @field:Schema(allowableValues = ["DD/MM/YYYY", "D/M/YYYY", "YYYY-MM-DD", "DD-MM-YYYY", "MM/DD/YYYY"]) val dateFormat: String,
    @field:Schema(allowableValues = [".", ","]) val decimalSeparator: String,
    val skipRows: Int?,
    val headerRow: Boolean?,
    val debitPositive: Boolean?,
)

// ---- request bodies (documentation only: the controllers read the body with JsonBody) ----------------------------------------

@Schema(description = "A line of UC-TRE-009")
internal data class ImportLineRequest(
    val date: LocalDate,
    @field:Schema(maxLength = 200) val description: String?,
    @field:Schema(maxLength = 40) val reference: String?,
    @field:Schema(description = "Signed cents, not 0, within ±1 000 000 000 000") val amount: Long,
    @field:Schema(description = "Cents, the bank's running balance") val balance: Long?,
)

@Schema(description = "The body of UC-TRE-009")
internal data class ImportStatementRequest(
    val year: Int,
    @field:Schema(minimum = "1", maximum = "12") val month: Int,
    val source: StatementSource,
    @field:Schema(description = "CSV only", maxLength = 200) val fileName: String?,
    @field:Schema(description = "CSV only, optional: 64 hexadecimal characters") val fileSha256: String?,
    @field:Schema(description = "CSV only") val format: StatementFormatResponse?,
    @field:Schema(description = "Cents: the account's first statement only") val openingBalance: Long?,
    val skipDuplicates: Boolean?,
    @field:Schema(description = "1 to 3 000 lines") val lines: List<ImportLineRequest>,
)

@Schema(description = "A book item named by a match: a journal line")
internal data class MatchItemRequest(
    val entryId: UUID,
    val lineNo: Int,
)

@Schema(description = "The body of UC-TRE-011")
internal data class CreateMatchRequest(
    @field:Schema(description = "1 to 200 statement lines") val lineIds: List<UUID>,
    @field:Schema(description = "1 to 200 book items") val items: List<MatchItemRequest>,
)

@Schema(description = "The body of UC-TRE-023, UC-TRE-024")
internal data class ReasonRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

@Schema(description = "The body of UC-TRE-013")
internal data class CloseStatementRequest(
    @field:Schema(description = "Cents, the bank's final balance") val closingBalance: Long,
)

@Schema(description = "The body of UC-TRE-025: exactly one of lineIds, batch and all")
internal data class DiscardLinesRequest(
    val lineIds: List<UUID>?,
    val batch: Int?,
    val all: Boolean?,
    @field:Schema(maxLength = 500) val reason: String,
)

@Schema(description = "The body of UC-TRE-012: UC-TRE-007's without bankAccountId and amount")
internal data class LineMovementRequest(
    val kind: String,
    @field:Schema(description = "The line's date by default; up to the statement's month end, not after today") val date: LocalDate?,
    @field:Schema(maxLength = 200) val concept: String,
    val counterpartAccountId: UUID?,
    val destinationBankAccountId: UUID?,
    @field:Schema(maxLength = 30, description = "The line's reference by default; required when it has none") val bankReference: String?,
    val branchId: UUID?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
)
