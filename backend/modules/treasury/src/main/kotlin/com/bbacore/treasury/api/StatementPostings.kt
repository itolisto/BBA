package com.bbacore.treasury.api

import com.bbacore.ledger.api.BookLineRef
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.platform.api.error.ApiException
import com.bbacore.treasury.tre.TreErrorCode
import java.time.LocalDate
import java.util.UUID

/** A bank statement line as a document recorded from it reads it before any lock (its bank account, to lock that first). */
data class StatementLineInfo(
    val id: UUID,
    /** The statement the line was imported into, with its month. */
    val statementId: UUID,
    val year: Int,
    val month: Int,
    val bankAccountId: UUID,
    val date: LocalDate,
    /** Cents, signed: above zero the bank credited the account. */
    val amount: Long,
    val reference: String?,
)

/** A statement line held by [StatementPostings.lockLine], with the statement it is matched in and its date window (BR-TRE-015). */
data class HeldStatementLine(
    val id: UUID,
    /** The statement the line is matched in: its own, or for a line carried from a closed month the account's next open one. */
    val statementId: UUID,
    val year: Int,
    val month: Int,
    val bankAccountId: UUID,
    val date: LocalDate,
    val amount: Long,
    val reference: String?,
    /** The later of the line's date and the month's first day (BR-TRE-015). */
    val windowStart: LocalDate,
    /**
     * The earlier of the month's last day and today, the business date of treasury's clock (BR-TRE-015); before [windowStart] when
     * the line is dated after today (an empty window).
     */
    val windowEnd: LocalDate,
)

/**
 * A document of another module recorded from a bank statement line and matched with it in its own transaction (increment 10a-2,
 * `UseCase-TRE.md`, "What 10a-2 asks of treasury"; first caller `sales`, a cash deposit's correction, UC-POS-010 A1, and its void,
 * UC-POS-011; since stage 2 a cheque's return, UC-SAL-011 A1, and its void, UC-SAL-012). Treasury's own postings from a line (UC-TRE-012,
 * UC-TRE-015) take the same claim. It joins the caller's transaction.
 *
 * BR-TRE-016: a line feeds one live posting of any kind; the claim is treasury's row (`bank_statement_line_claim`), written only
 * here; the caller's database check proves its document holds it (a sales-owned trigger on the claim table).
 *
 * Lock order (treasury's, "Lock order of 10a"): the caller has locked its own rows and the bank accounts it names, in id order;
 * [lockLine] takes the line's bank account `FOR SHARE`, the statement's previous `FOR SHARE`, the statement `FOR NO KEY UPDATE`, the
 * line `FOR UPDATE` and the entries of the held items `FOR SHARE` in id order; the caller then posts; [claimAndMatch] inserts the
 * match and the claim. A void calls [release], which locks the claim row only, never the line.
 */
interface StatementPostings {
    /** The lines among [ids] of the request's tenant, read without a lock; an unknown id is missing from the answer. */
    fun lines(ids: Collection<UUID>): Map<UUID, StatementLineInfo>

    /**
     * The line [lineId] locked for a posting from it, refused with treasury's codes: `RESOURCE_NOT_FOUND` when it is no line of the
     * tenant (the caller answers its own field error first), `TRE_STATEMENT_STATUS_INVALID` and `TRE_STATEMENT_PREVIOUS_OPEN` (the
     * statement takes no match), `TRE_LINE_STATUS_INVALID` with `MATCHED`, `DISCARDED`, `OPENING` or `POSTED` (with `documentType`
     * and `documentId` of the live claim), and for each of [holdItems] (book items already posted that the match will hold)
     * `TRE_MATCH_ITEM_INVALID` as UC-TRE-011 E5 says.
     */
    fun lockLine(
        lineId: UUID,
        holdItems: Collection<BookLineRef> = emptyList(),
    ): HeldStatementLine

    /**
     * After the caller posted [document]'s entry [entryId]: the match of the held line with [items] (the held ones and the new
     * entry's line), the line `CONCILIADA`, the statement's version one higher, `bank_match.create` by [actor], and the line's claim
     * for [document] (BR-TRE-016). Answers the match's id. The sums must agree (`TRE_MATCH_UNBALANCED`).
     */
    fun claimAndMatch(
        lineId: UUID,
        document: DocumentRef,
        entryId: UUID,
        items: List<BookLineRef>,
        actor: UUID,
    ): UUID

    /** At [document]'s void: its live claim released by [actor]; false when it holds none. The match stays (UC-TRE-011 A2). */
    fun release(
        document: DocumentRef,
        actor: UUID,
    ): Boolean
}

/** UC-POS-010 E11, UC-TRE-012 E3: the line's amount does not fit the posting the caller records; treasury's code. */
fun lineAmountMismatch(
    lineAmount: Long,
    amount: Long,
    kind: String,
): ApiException = ApiException(TreErrorCode.TRE_LINE_AMOUNT_MISMATCH, mapOf("lineAmount" to lineAmount, "amount" to amount, "kind" to kind))

/** UC-POS-010 E11: the line's bank account is not the one the caller's document needs (`OTHER_ACCOUNT`); treasury's code. */
fun lineOtherAccount(lineId: UUID): ApiException =
    ApiException(TreErrorCode.TRE_LINE_STATUS_INVALID, mapOf("lineId" to lineId.toString(), "reason" to "OTHER_ACCOUNT"))
