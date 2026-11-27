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
 * [entryStatus] is `POSTED` or `VOIDED`; [origin] `MANUAL`, `REVERSAL`, `TREASURY`, `PURCHASING`, `SALES`; [documentType] and
 * [documentId] the document a module posted the entry for (ADR-0016), null for a manual entry or a reversal.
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
)

/**
 * The lines of one account of the chart as the bank reconciliation reads them (UseCase-TRE.md, "What 10a asks of the ledger"). It
 * joins the caller's transaction and reads under the request's tenant. Besides these calls, the ledger publishes the database
 * function `account_book_lines(p_account, p_through)` (migration `jrn_reconciliation`): security invoker, bound to the request's
 * tenant, the lines of the account whose entry is `POSTED` and not a reversal, dated up to `p_through`, with the fields of
 * [BookLine] but the status; the one way an upper module's SQL reads the ledger's lines, so it can anti-join its own tables.
 */
interface AccountLines {
    /**
     * The debits less the credits of every line of [accountId] dated up to [through] (every date when null), as the trial balance
     * counts them: a voided entry and its reversal cancel out, so both stay in.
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
