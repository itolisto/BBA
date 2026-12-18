package com.bbacore.purchasing.api

import java.util.UUID

/** The documents a budget reservation may name (BR-REP-033, ADR-0029). */
enum class BudgetDocumentType {
    SUPPLIER_INVOICE,
    EXPENSE_REPORT,
    PETTY_CASH_VOUCHER,
    PURCHASE_ORDER,
}

/** A document a reservation names. */
data class BudgetDocumentRef(
    val type: BudgetDocumentType,
    val id: UUID,
)

/**
 * Where a document stands as a budget settles by it (BR-REP-033). [NOT_POSTED]: the document exists and its entry does not (a draft,
 * a waiting or rejected invoice, a report awaiting its approval, a voucher still open or in its replenishment, a purchase order,
 * which never posts); [POSTED]: its entry stands; [VOIDED]: it was posted and then voided.
 */
enum class BudgetDocumentState { NOT_POSTED, POSTED, VOIDED }

/**
 * A document as [BudgetDocuments.states] answers it: its [number] (a voucher's: its number in its fund, 1, 2, 3...) and its [state].
 * [fullyInvoiced] is for a purchase order only: it is `FACTURADA` (its quantities all billed), which settles its reservation whatever
 * the invoices' amounts (BR-REP-033); false for every other document.
 */
data class BudgetDocument(
    val ref: BudgetDocumentRef,
    val number: String,
    val state: BudgetDocumentState,
    val fullyInvoiced: Boolean = false,
)

/**
 * What the posted, not voided invoices billing one purchase order have debited to one cell of the budget (account, cost centre,
 * business line; the two dimensions null when the line carries none): [base] in cents, IVA credited out (the base of each invoice
 * line, as its entry's debit line carries it).
 */
data class InvoicedBase(
    val accountId: UUID,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val base: Long,
)

/**
 * What the budget needs to know of `purchasing`'s documents (T-BUD B3, ADR-0029): `reporting` keeps the reservations and settles
 * them on read by the document's state, and never reads `purchasing`'s tables. Implemented by `purchasing`; it joins the caller's
 * transaction and locks nothing (a read).
 */
interface BudgetDocuments {
    /**
     * The documents among [refs], read in one pass per type; a document that is not the tenant's is missing from the answer (the
     * same for a missing and a foreign one). A voucher is [BudgetDocumentState.POSTED] while the report that copies it is posted
     * and not voided; when the report is voided or rejected the voucher is open again, so [BudgetDocumentState.NOT_POSTED].
     */
    fun states(refs: Collection<BudgetDocumentRef>): Map<BudgetDocumentRef, BudgetDocument>

    /**
     * For each of [orderIds], the base its posted, not voided invoices debited, per cell, in cell order (account code is not known
     * here: by account id, then cost centre, then business line); an order none bills, or that is not the tenant's, has an empty
     * list. The reservation of an order counts its amount less this, never below 0 (BR-REP-033).
     */
    fun invoicedBase(orderIds: Collection<UUID>): Map<UUID, List<InvoicedBase>>
}
