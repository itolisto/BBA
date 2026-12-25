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
            "CASH_DEPOSIT_CORRECTION", "RECEIPT_RETURN", "DEPRECIATION_RUN", "STOCK_OPENING", "FIXED_ASSET_MOVEMENT",
            "STOCK_ADJUSTMENT", "SAT_PAYMENT", "CASH_SHORTAGE_REPAYMENT", "ADVANCE_REFUND", "CASH_DEPOSIT_CONFIRMATION",
            "SUPPLIER_CREDIT_NOTE", "SUPPLIER_REGULARISATION", "EXPENSE_REPORT", "IMPORT_DUCA", "IMPORT_FILE", "PAYROLL_RUN",
            "PAYROLL_PAYMENT", "PAYROLL_CONTRIBUTION_PAYMENT", "PAYROLL_BENEFIT_PAYMENT", "YEAR_CLOSE", "CUSTOMER_NOTE",
            "SALE_NOTE", "ASSOCIATION_DISBURSEMENT", "ASSOCIATION_SAVING", "ASSOCIATION_PAYMENT", "ASSOCIATION_LOT",
            "CUSTOMER_REFUND_TRANSFER", "CUSTOMER_REFUND",
        ],
    )
    val type: String,
    val id: UUID,
    @field:Schema(allowableValues = ["MAIN", "COST"])
    val purpose: String,
    /**
     * The document's own date (slice 13b): the entry's date, or an earlier one when the document's month was closed at the
     * posting and the entry posted in the current month (BR-JRN-018).
     */
    val date: LocalDate,
)

/**
 * The partner a manual entry names, and its reversal copies (BR-JRN-017); null on every other entry. [code] and [name] are shown only
 * when the caller may read that kind of partner (`customer.read`, `supplier.read`); the kind and id always.
 */
internal data class EntryPartnerResponse(
    @field:Schema(allowableValues = ["CUSTOMER", "SUPPLIER", "EMPLOYEE"])
    val kind: String,
    val id: UUID,
    val code: String?,
    val name: String?,
)

/** One entry in the register, without its lines (UC-JRN-002). */
internal data class EntrySummaryResponse(
    val id: UUID,
    val number: String,
    @field:Schema(allowableValues = ["DI", "AJ", "AP", "RV", "IN", "EG", "TB", "CO", "VE", "DEP", "BAJ"])
    val type: String,
    @field:Schema(
        allowableValues = ["MANUAL", "REVERSAL", "TREASURY", "PURCHASING", "SALES", "ASSETS", "INVENTORY", "PAYROLL", "ASSOCIATION"],
    )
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
    val partner: EntryPartnerResponse?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
) {
    fun withLines(
        createdByName: String?,
        lines: List<EntryLineResponse>,
    ) = EntryResponse(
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
        partner,
        lines,
        version,
        createdAt,
        createdBy,
        createdByName,
        updatedAt,
        updatedBy,
    )
}

/** One entry with its lines (UC-JRN-001, 003, 004). */
internal data class EntryResponse(
    val id: UUID,
    val number: String,
    @field:Schema(allowableValues = ["DI", "AJ", "AP", "RV", "IN", "EG", "TB", "CO", "VE", "DEP", "BAJ"])
    val type: String,
    @field:Schema(
        allowableValues = ["MANUAL", "REVERSAL", "TREASURY", "PURCHASING", "SALES", "ASSETS", "INVENTORY", "PAYROLL", "ASSOCIATION"],
    )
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
    val partner: EntryPartnerResponse?,
    val lines: List<EntryLineResponse>,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    @field:Schema(description = "The recorder's current name; null when createdBy is null or names no user of the company (BR-JRN-023)")
    val createdByName: String?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

/** The body of `POST /journal-entries`, for the OpenAPI document. */
internal data class PostEntryRequest(
    @field:Schema(
        description = "The class of the manual entry: DI (diario, the default), AJ (ajuste) or AP (apertura)",
        allowableValues = ["DI", "AJ", "AP"],
    )
    val type: String?,
    val date: LocalDate,
    val concept: String?,
    @field:Schema(
        description = "The number of the document behind the entry (an invoice, a receipt), at most 30 characters",
        maxLength = 30,
    )
    val reference: String?,
    @field:Schema(description = "The one partner of the entry, copied to its lines; required when a line's account requires a partner")
    val partner: PostEntryPartnerRequest?,
    val lines: List<PostEntryLineRequest>,
)

internal data class PostEntryPartnerRequest(
    @field:Schema(allowableValues = ["CUSTOMER", "SUPPLIER", "EMPLOYEE"])
    val kind: String,
    @field:Schema(description = "A customer, supplier or employee of the company, whatever its status")
    val id: UUID,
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
    @field:Schema(
        description =
            "A manual entry's reversal date: on or after the entry's date, in an open period; the entry's date when absent. " +
                "Refused on an entry posted for a document",
    )
    val reversalDate: LocalDate?,
)

/** What a valid body of a posting holds. */
internal data class PostEntryCommand(
    val date: LocalDate,
    val concept: String?,
    val reference: String?,
    val lines: List<LineCommand>,
    val type: String = "DI",
    val partner: com.bbacore.ledger.api.PartnerRef? = null,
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
