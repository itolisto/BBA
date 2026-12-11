package com.bbacore.treasury.api

import com.bbacore.ledger.api.DocumentRef
import java.util.UUID

/** What a document's own module says of it beside its entry, for a book item of the bank reconciliation (UC-TRE-021, UC-TRE-022). */
data class BookItemDetail(
    /** The cheque, transfer or deposit slip number the document holds, or null. */
    val bankReference: String?,
    /** The name of the supplier or customer the document names, or null. */
    val party: String?,
    /** The bank's lot of an ACH or electronic supplier payment, once given (since slice 14b, UC-PAY-025), or null. */
    val lot: String? = null,
)

/**
 * Implemented by an upper module that owns documents whose entries reach a bank account's ledger account (`purchasing`: the
 * supplier payments; `sales`: the sales, the receipts, the cash deposits and, since 10a-2, their corrections and the cheques'
 * returns), asked by the reconciliation for a page of book items (UC-TRE-021) and for the suggestions (UC-TRE-022). It joins the caller's transaction and reads under the request's tenant, without
 * a lock. A document type no implementation answers shows its entry's reference only.
 */
interface BookItemDetails {
    /** The details of the documents among [documents] this module owns; the others are left out of the answer. */
    fun details(documents: Collection<DocumentRef>): Map<DocumentRef, BookItemDetail>
}

/**
 * Implemented by an upper module whose documents form a chain wider than one entry (`sales`: a cash deposit and its corrections, a
 * receipt and its cheque's returns; since slice 14c-1 part c `purchasing`: the supplier payment that paid an advance and the advance's
 * refunds, the payment answered once a refund names it), asked by a match of book items alone (UC-TRE-011 A5, BR-TRE-011 as revised with the user's
 * decision of 2026-11-27) to learn whether all its items belong to one chain, and by the book items' page (UC-TRE-021) for the chain
 * each item belongs to. It joins the caller's transaction and reads under the request's tenant, without a lock (the chain of a
 * posted document never changes: a correction names its deposit and a return its receipt for good). A document no implementation
 * answers (treasury's bank movements and card settlements, a supplier payment no refund names, a sale, a manual entry) has no chain
 * beyond its own entry.
 */
interface BookItemChains {
    /**
     * For each document among [documents] this module owns that belongs to a chain, the chain's head document: a deposit for itself
     * and each of its corrections, a receipt for itself and each of its returns. The others are left out of the answer.
     */
    fun chains(documents: Collection<DocumentRef>): Map<DocumentRef, DocumentRef>
}

/**
 * Implemented by an upper module whose documents may still wait for an outside party to settle what their entries become (first:
 * `sales`, a sale pending certification or with its cancellation pending, ADR-0018). Asked by the close of a month's reconciliation
 * (UC-TRE-013 E8, BR-TRE-012) after it holds the matched entries `FOR SHARE`; it joins the caller's transaction and reads without a
 * lock of its own.
 */
interface ReconciliationHolds {
    /** The holder code the close answers in `params.holder` (`SALE`). */
    val holder: String

    /** The entries among [entryIds] whose document still waits; empty when none. */
    fun pending(entryIds: Collection<UUID>): Set<UUID>
}

/** The live match of an entry's bank line and the state of the statement it was made in (BR-POS-002 as revised, 10a). */
data class EntryReconciliation(
    val entryId: UUID,
    val matchId: UUID,
    val statementId: UUID,
    val year: Int,
    val month: Int,
    /** `ABIERTO` or `CERRADO`. */
    val statementStatus: String,
)

/**
 * The reconciliation state of entries as other modules see it (first caller: `sales`, a cash deposit's state on its session's page,
 * BR-POS-002). It joins the caller's transaction and reads under the request's tenant.
 */
interface BankReconciliations {
    /** For each entry of [entryIds] with a line in a live match, that match; an entry with none is missing from the answer. */
    fun matches(entryIds: Collection<UUID>): Map<UUID, EntryReconciliation>
}
