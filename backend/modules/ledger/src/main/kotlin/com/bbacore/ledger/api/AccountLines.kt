package com.bbacore.ledger.api

import java.time.LocalDate
import java.util.UUID

/** A journal line named by its entry and its number (1-based) in the entry. */
data class BookLineRef(
    val entryId: UUID,
    val lineNo: Int,
)

/**
 * One journal line with what its entry says of it: what the bank reconciliation shows of a book item (UC-TRE-011, UC-TRE-021).
 * [entryStatus] is `POSTED` or `VOIDED`; [origin] `MANUAL`, `REVERSAL`, `TREASURY`, `PURCHASING`, `SALES`, `ASSETS`, `INVENTORY`, `PAYROLL`;
 * [documentType] and [documentId] the document a module posted the entry for (ADR-0016), null for a manual entry or a reversal.
 */
data class BookLine(
    val entryId: UUID,
    val lineNo: Int,
    val accountId: UUID,
    val date: LocalDate,
    /** The entry's place in the books' order within its date (UC-FIN-002). */
    val postingSeq: Long,
    val debit: Long,
    val credit: Long,
    val description: String?,
    val entryNumber: String,
    val entryStatus: String,
    val origin: String,
    val type: String,
    val documentType: String?,
    val documentId: UUID?,
    val reference: String?,
    val concept: String?,
    /** A voided entry's reversal, or a reversal's original (ADR-0021); null for any other entry. */
    val counterpartEntryId: UUID? = null,
    /** The date of [counterpartEntryId]. */
    val counterpartDate: LocalDate? = null,
) {
    /**
     * Whether the line is a book item of its account (BR-TRE-011 as revised, user decision 2026-12-07, conflict #13): a posted entry
     * that is not a reversal; a voided entry whose reversal is dated after it; a reversal dated after its original. A voided entry
     * and its reversal of one date cancel out on that date and are neither.
     */
    val bookItem: Boolean
        get() =
            when {
                origin == ORIGIN_REVERSAL -> counterpartDate != null && counterpartDate < date
                entryStatus == STATUS_VOIDED -> counterpartDate != null && counterpartDate > date
                else -> true
            }

    private companion object {
        const val ORIGIN_REVERSAL = "REVERSAL"
        const val STATUS_VOIDED = "VOIDED"
    }
}

/**
 * The lines of one account of the chart as the bank reconciliation reads them (UseCase-TRE.md, "What 10a asks of the ledger"). It
 * joins the caller's transaction and reads under the request's tenant. Besides these calls, the ledger publishes the database
 * function `account_book_lines(p_account, p_through)` (migrations `jrn_reconciliation` and, since slice 12e, `jrn_later_reversal_book_lines`):
 * security invoker, bound to the request's tenant, the book items of the account dated up to `p_through` ([BookLine.bookItem]: the
 * lines of `POSTED` entries that are not reversals, and of a voided entry and its reversal when the reversal is dated after it), with
 * the fields of [BookLine], its status and its counterpart; the one way an upper module's SQL reads the ledger's lines, so it can
 * anti-join its own tables.
 */
interface AccountLines {
    /**
     * The debits less the credits of every line of [accountId] dated up to [through] (every date when null), as the trial balance
     * counts them: a voided entry and its reversal both stay in, each on its own date, so they cancel out from the reversal's date
     * on (a manual entry's reversal may be later, ADR-0021). It equals the sum of the book items of `account_book_lines`.
     */
    fun balance(
        accountId: UUID,
        through: LocalDate?,
    ): Long

    /**
     * The lines named, their entries locked `FOR SHARE` in id order until the end of the caller's transaction, so a void of one of
     * them (which locks its entry `FOR NO KEY UPDATE`) waits, and one that committed first is read as `VOIDED`. A line that is not
     * of the tenant is missing from the answer.
     */
    fun lock(lines: Collection<BookLineRef>): Map<BookLineRef, BookLine>

    /** The lines named, read without a lock (a page's items); a line that is not of the tenant is missing from the answer. */
    fun find(lines: Collection<BookLineRef>): Map<BookLineRef, BookLine>
}
