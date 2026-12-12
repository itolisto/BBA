package com.bbacore.treasury.api

import java.time.LocalDate
import java.util.UUID

/** The direction of a planned commitment (BR-TRE-021). */
enum class CashFlowDirection { ENTRADA, SALIDA }

/**
 * The documents the cash-flow planning names (slice 14g): an open item whose expected date moves (`SALE`, `SUPPLIER_INVOICE`,
 * BR-TRE-022) and the real document that fulfils a commitment (any of them, BR-TRE-021).
 */
enum class CashFlowDocumentType {
    SALE,
    RECEIPT,
    SUPPLIER_INVOICE,
    SUPPLIER_PAYMENT,
    SAT_PAYMENT,
    ADVANCE_REFUND,
    BANK_MOVEMENT,
    ;

    /** Whether an expected date may move for it (UC-TRE-040). */
    val openItem: Boolean get() = this == SALE || this == SUPPLIER_INVOICE
}

/** An open item of the projection as its owner sees it at today: its number, its due date and the balance left (0 when closed). */
data class CashFlowOpenItem(
    val number: String,
    val dueDate: LocalDate,
    val open: Long,
)

/**
 * Implemented by an upper module that owns documents the cash-flow planning names (`sales`: the sales and receipts; `purchasing`:
 * the supplier invoices, supplier payments, payments to SAT and advance refunds), the `PeriodCloseChecks` pattern. Each answers
 * only the [types] it declares; `treasury` answers its bank movements itself.
 */
interface CashFlowOpenItems {
    val types: Set<CashFlowDocumentType>

    /**
     * UC-TRE-040: the open item [id] of [type] (`SALE` or `SUPPLIER_INVOICE`), locked `FOR SHARE` in the caller's transaction, so a
     * receipt or a payment that would close it waits; null when it is unknown, another company's, or no item of the projection (a
     * cash sale, a rejected one, an invoice not posted). `open` is its balance at today (BR-SAL-021, BR-PAY-007), 0 once closed.
     */
    fun open(
        type: CashFlowDocumentType,
        id: UUID,
    ): CashFlowOpenItem?

    /** UC-TRE-039: the number of the live document [id] of [type] (posted, not voided, not rejected nor waiting), null otherwise. */
    fun live(
        type: CashFlowDocumentType,
        id: UUID,
    ): String?
}

/** A planned commitment as the projection reads it (BR-TRE-021, BR-TRE-024). */
data class PlannedCommitment(
    val id: UUID,
    val direction: CashFlowDirection,
    val rubroId: UUID,
    val description: String,
    val counterparty: String?,
    val amount: Long,
    val expectedDate: LocalDate,
)

/** An open item's moved date (BR-TRE-022). */
data class MovedDate(
    val documentType: CashFlowDocumentType,
    val documentId: UUID,
    val expectedDate: LocalDate,
    val reason: String,
    val version: Long,
)

/** What treasury's planning gives `reporting`'s projection (UC-REP-027), read in the caller's transaction, no lock. */
interface CashFlowPlans {
    /** The planned commitments expected on or before [to] (the overdue ones included), by expected date then id. */
    fun planned(to: LocalDate): List<PlannedCommitment>

    /** Every moved date of the company, by document type then id. A closed document's row is the caller's to ignore. */
    fun movedDates(): List<MovedDate>

    /** The company's minimum reserve in cents, null when none is set (BR-TRE-023). */
    fun minimumReserve(): Long?
}
