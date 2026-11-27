package com.bbacore.treasury.rec

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.AccountLines
import com.bbacore.ledger.api.BookLineRef
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.ReconciliationHolds
import com.bbacore.treasury.tre.TreErrorCode
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** UC-TRE-025's choice of lines. */
internal sealed interface DiscardTarget {
    class Lines(
        val ids: List<UUID>,
    ) : DiscardTarget

    class Batch(
        val batch: Int,
    ) : DiscardTarget

    object All : DiscardTarget
}

/**
 * UC-TRE-013 (the close), UC-TRE-024 (the reopening) and UC-TRE-025 (the discard), BR-TRE-009, BR-TRE-012. Lock order ("Entities",
 * "Lock order of 10a"; UC-TRE-013 "Lock order"): the bank account `FOR SHARE`, the statement `FOR NO KEY UPDATE`, its previous (or
 * for a reopening its later ones) `FOR SHARE`, the lines `FOR UPDATE` in id order, the matched entries `FOR SHARE` in id order
 * (`AccountLines.lock`), then the reads and the writes. A void locks its entry `FOR NO KEY UPDATE`, so a close and a void of a matched
 * entry meet on the entry's row and one waits for the other (UC-TRE-013 A1).
 */
@Service
internal class CloseService(
    private val jdbc: JdbcClient,
    private val reads: StatementReads,
    private val accountLines: AccountLines,
    private val holds: List<ReconciliationHolds>,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** UC-TRE-013. */
    @Transactional
    fun close(
        id: UUID,
        expectedVersion: Long,
        closingBalance: Long,
        session: CurrentSession,
    ): BankStatementResponse {
        val tenant = TenantContext.require()
        val (row, bank) = lockStatement(id, withPrevious = true)
        if (row.status != StatementStatus.ABIERTO) throw statusInvalid(row.status) // E3
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E9
        val previous = if (row.isFirst) null else checkNotNull(reads.previous(row, Lock.SHARE))
        if (previous != null && previous.status != StatementStatus.CERRADO) {
            throw ApiException(
                TreErrorCode.TRE_STATEMENT_PREVIOUS_OPEN,
                mapOf("statementId" to previous.id.toString(), "year" to previous.year, "month" to previous.month),
            ) // E4
        }
        // E5: the opening plus the movement lines is the bank's closing balance.
        val opening = if (row.isFirst) checkNotNull(row.openingBalance) else checkNotNull(previous?.closingBalance)
        val linesTotal =
            jdbc
                .sql(
                    "SELECT coalesce(sum(amount), 0) FROM bank_statement_line WHERE tenant_id = :tenant AND statement_id = :id " +
                        "AND kind = 'MOVIMIENTO' AND status <> 'DESCARTADA'",
                ).param("tenant", tenant)
                .param("id", row.id)
                .query(Long::class.java)
                .single()
        if (opening + linesTotal != closingBalance) {
            throw ApiException(
                TreErrorCode.TRE_RECONCILIATION_LINES_INCOMPLETE,
                mapOf("openingBalance" to opening, "linesTotal" to linesTotal, "closingBalance" to closingBalance),
            )
        }
        // E7: the entries of the statement's live matches, held FOR SHARE: a void that committed first is read VOIDED here, and a
        // void that comes after waits for this close and then meets TRE_ENTRY_RECONCILED.
        val refs =
            jdbc
                .sql(
                    "SELECT i.entry_id, i.line_no FROM bank_match_item i JOIN bank_match m ON m.tenant_id = i.tenant_id AND " +
                        "m.id = i.match_id " +
                        "WHERE m.tenant_id = :tenant AND m.statement_id = :id AND m.status = 'ACTIVA' ORDER BY i.entry_id, i.line_no",
                ).param("tenant", tenant)
                .param("id", row.id)
                .query { rs, _ -> BookLineRef(rs.getObject("entry_id", UUID::class.java), rs.getInt("line_no")) }
                .list()
        val matched = accountLines.lock(refs)
        val voided =
            matched.values
                .filter { it.entryStatus != BookRow.POSTED }
                .map { it.entryNumber }
                .distinct()
                .sorted()
        if (voided.isNotEmpty()) throw ApiException(TreErrorCode.TRE_RECONCILIATION_MATCH_VOIDED, mapOf("entries" to voided))
        // E8: a matched entry's document still waits for an outside party (sales: the FEL certifier).
        val entryIds = matched.values.map { it.entryId }.distinct()
        holds.forEach { hold ->
            val pending = hold.pending(entryIds)
            if (pending.isNotEmpty()) {
                val numbers =
                    matched.values
                        .filter { it.entryId in pending }
                        .map { it.entryNumber }
                        .distinct()
                        .sorted()
                throw ApiException(TreErrorCode.TRE_RECONCILIATION_DOCUMENT_PENDING, mapOf("holder" to hold.holder, "entries" to numbers))
            }
        }
        // E6: the book balance at the month end and the outstanding items, as they stand now.
        var figures = figures(row, bank)
        if (!figures.balances(closingBalance)) {
            // A posting on the account committed between the two reads (the close does not hold the account's postings): read once
            // more, so the equation compares one moment of the books (UC-TRE-013, "Description"; implementation note).
            figures = figures(row, bank)
        }
        if (!figures.balances(closingBalance)) {
            val outstandingBook = figures.bookDebits - figures.bookCredits
            val outstandingBank = figures.bankCredits - figures.bankDebits
            throw ApiException(
                TreErrorCode.TRE_RECONCILIATION_UNBALANCED,
                mapOf(
                    "bookBalance" to figures.bookBalance,
                    "outstandingBook" to outstandingBook,
                    "outstandingBank" to outstandingBank,
                    "closingBalance" to closingBalance,
                    "difference" to figures.bookBalance - outstandingBook + outstandingBank - closingBalance,
                ),
            )
        }
        // Step 5: the statement CERRADO with the figures, then its outstanding items with the close's number.
        val now = clock.instant()
        val closeNo = row.closeCount + 1
        val updated =
            jdbc
                .sql(
                    "UPDATE bank_statement SET status = 'CERRADO', closing_balance = :closing, book_balance = :book, " +
                        "outstanding_book_debits = :bookDebits, outstanding_book_credits = :bookCredits, " +
                        "outstanding_bank_credits = :bankCredits, " +
                        "outstanding_bank_debits = :bankDebits, close_count = :closeNo, closed_at = :now, closed_by = :user, " +
                        "updated_at = :now, " +
                        "updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'ABIERTO'",
                ).param("closing", closingBalance)
                .param("book", figures.bookBalance)
                .param("bookDebits", figures.bookDebits)
                .param("bookCredits", figures.bookCredits)
                .param("bankCredits", figures.bankCredits)
                .param("bankDebits", figures.bankDebits)
                .param("closeNo", closeNo)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", tenant)
                .param("id", row.id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the statement was locked, so the conditional update must find it" }
        insertOutstanding(row, closeNo, figures, now)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "bank_statement.close",
                entityType = StatementImportService.ENTITY,
                entityId = row.id,
                before = mapOf("status" to StatementStatus.ABIERTO.name),
                after =
                    linkedMapOf(
                        "status" to StatementStatus.CERRADO.name,
                        "bankAccount" to bank.name,
                        "year" to row.year,
                        "month" to row.month,
                        "closeNo" to closeNo,
                        "openingBalance" to opening,
                        "linesTotal" to linesTotal,
                        "closingBalance" to closingBalance,
                        "bookBalance" to figures.bookBalance,
                        "bookDebits" to figures.bookDebits,
                        "bookCredits" to figures.bookCredits,
                        "bankCredits" to figures.bankCredits,
                        "bankDebits" to figures.bankDebits,
                        "outstandingItems" to figures.book.size + figures.bank.size,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return reads.responses(listOf(checkNotNull(reads.statement(row.id, Lock.NONE)))).single()
    }

    /** UC-TRE-024. */
    @Transactional
    fun reopen(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): BankStatementResponse {
        val tenant = TenantContext.require()
        val (row, bank) = lockStatement(id)
        if (row.status != StatementStatus.CERRADO) throw statusInvalid(row.status) // E3
        if (row.closedBy == session.userId) throw ApiException(TreErrorCode.TRE_REOPEN_BY_CLOSER) // E4
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E6
        // E5: no later statement of the account closed or with a live match, the later ones held shared.
        val later = reads.statementsAfter(row, Lock.SHARE)
        val blocking =
            later.firstOrNull { statement ->
                statement.status == StatementStatus.CERRADO ||
                    jdbc
                        .sql("SELECT count(*) FROM bank_match WHERE tenant_id = :tenant AND statement_id = :id AND status = 'ACTIVA'")
                        .param("tenant", tenant)
                        .param("id", statement.id)
                        .query(Long::class.java)
                        .single() > 0
            }
        if (blocking != null) {
            throw ApiException(
                TreErrorCode.TRE_RECONCILIATION_NOT_LAST,
                mapOf("statementId" to blocking.id.toString(), "year" to blocking.year, "month" to blocking.month),
            )
        }
        val now = clock.instant()
        jdbc
            .sql(
                "INSERT INTO bank_statement_reopening (id, tenant_id, statement_id, close_no, reopened_at, reopened_by, reason) " +
                    "VALUES (:id, :tenant, :statement, :closeNo, :now, :user, :reason)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", tenant)
            .param("statement", row.id)
            .param("closeNo", row.closeCount)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .param("reason", reason)
            .update()
        val updated =
            jdbc
                .sql(
                    "UPDATE bank_statement SET status = 'ABIERTO', closing_balance = NULL, book_balance = NULL, " +
                        "outstanding_book_debits = NULL, " +
                        "outstanding_book_credits = NULL, outstanding_bank_credits = NULL, outstanding_bank_debits = NULL, " +
                        "updated_at = :now, " +
                        "updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'CERRADO'",
                ).param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", tenant)
                .param("id", row.id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the statement was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "bank_statement.reopen",
                entityType = StatementImportService.ENTITY,
                entityId = row.id,
                before =
                    linkedMapOf(
                        "status" to StatementStatus.CERRADO.name,
                        "closeNo" to row.closeCount,
                        "closingBalance" to row.closingBalance,
                        "bookBalance" to row.bookBalance,
                        "bookDebits" to row.bookDebits,
                        "bookCredits" to row.bookCredits,
                        "bankCredits" to row.bankCredits,
                        "bankDebits" to row.bankDebits,
                    ),
                after =
                    linkedMapOf(
                        "status" to StatementStatus.ABIERTO.name,
                        "bankAccount" to bank.name,
                        "year" to row.year,
                        "month" to row.month,
                        "reason" to reason,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return reads.responses(listOf(checkNotNull(reads.statement(row.id, Lock.NONE)))).single()
    }

    /** UC-TRE-025. */
    @Transactional
    fun discard(
        id: UUID,
        expectedVersion: Long,
        target: DiscardTarget,
        reason: String,
        session: CurrentSession,
    ): BankStatementResponse {
        val tenant = TenantContext.require()
        val (row, bank) = lockStatement(id)
        if (row.status != StatementStatus.ABIERTO) throw statusInvalid(row.status) // E3
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E5
        val chosen: List<LineRow> =
            when (target) {
                is DiscardTarget.Lines -> {
                    val lines = reads.lines(target.ids, Lock.UPDATE)
                    val unknown =
                        target.ids.mapIndexedNotNull { index, lineId ->
                            FieldError(
                                "lineIds[$index]",
                                FieldErrorCode.REFERENCE_NOT_FOUND,
                            ).takeIf { lines[lineId]?.statementId != row.id }
                        }
                    if (unknown.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = unknown)
                    target.ids.map { lines.getValue(it) }.onEach { line ->
                        val refused =
                            when {
                                line.status == StatementLineStatus.CONCILIADA -> "MATCHED"
                                line.status == StatementLineStatus.DESCARTADA -> "DISCARDED"
                                line.kind == StatementLineKind.SALDO_INICIAL -> "OPENING"
                                else -> null
                            }
                        if (refused != null) {
                            throw ApiException(
                                TreErrorCode.TRE_LINE_STATUS_INVALID,
                                mapOf(
                                    "lineId" to line.id.toString(),
                                    "reason" to refused,
                                ),
                            )
                        }
                    }
                }
                is DiscardTarget.Batch -> {
                    val batch = linesOf(row, "batch_no = :batch", mapOf("batch" to target.batch))
                    if (batch.isEmpty()) {
                        throw ApiException(
                            GenericErrorCode.VALIDATION_FAILED,
                            fieldErrors = listOf(FieldError(BATCH, FieldErrorCode.REFERENCE_NOT_FOUND)),
                        )
                    }
                    // E4: the batch's matched lines (and the opening line) stay as they are.
                    batch.filter { it.status == StatementLineStatus.PENDIENTE && it.kind == StatementLineKind.MOVIMIENTO }
                }
                DiscardTarget.All -> linesOf(row, "status = 'PENDIENTE' AND kind = 'MOVIMIENTO'", emptyMap())
            }
        // A1: after `all`, a statement left with no live movement line, no match and no later statement is discarded whole, its
        // opening line with it.
        var whole = false
        var opening: LineRow? = null
        if (target == DiscardTarget.All) {
            val chosenIds = chosen.map { it.id }.toSet()
            val left = linesOf(row, "status <> 'DESCARTADA'", emptyMap()).filterNot { it.id in chosenIds }
            val matches =
                jdbc
                    .sql("SELECT count(*) FROM bank_match WHERE tenant_id = :tenant AND statement_id = :id AND status = 'ACTIVA'")
                    .param("tenant", tenant)
                    .param("id", row.id)
                    .query(Long::class.java)
                    .single()
            val later = reads.statementsOf(row.bankAccountId, Lock.NONE).any { it.ordinal > row.ordinal }
            if (matches == 0L &&
                !later &&
                left.all { it.kind == StatementLineKind.SALDO_INICIAL && it.status == StatementLineStatus.PENDIENTE }
            ) {
                whole = true
                opening = left.singleOrNull()
            }
        }
        val discarded = chosen + listOfNotNull(opening)
        val now = clock.instant()
        if (discarded.isNotEmpty()) {
            val marked =
                jdbc
                    .sql(
                        "UPDATE bank_statement_line SET status = 'DESCARTADA', discard_reason = :reason, discarded_at = " +
                            ":now, discarded_by = :user " +
                            "WHERE tenant_id = :tenant AND id = ANY(:ids) AND status = 'PENDIENTE'",
                    ).param("reason", reason)
                    .param("now", now.toSqlTimestamp())
                    .param("user", session.userId)
                    .param("tenant", tenant)
                    .param("ids", SqlArrayValue("uuid", *discarded.map { it.id }.toTypedArray()))
                    .update()
            check(marked == discarded.size) { "the lines were locked pending, so the conditional update must find them" }
        }
        if (discarded.isNotEmpty() || whole) {
            val updated =
                jdbc
                    .sql(
                        "UPDATE bank_statement SET " +
                            (if (whole) "status = 'DESCARTADO', discarded_at = :now, discarded_by = :user, " else "") +
                            "updated_at = :now, updated_by = :user, version = version + 1 " +
                            "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'ABIERTO'",
                    ).param("now", now.toSqlTimestamp())
                    .param("user", session.userId)
                    .param("tenant", tenant)
                    .param("id", row.id)
                    .param("version", row.version)
                    .update()
            check(updated == 1) { "the statement was locked, so the conditional update must find it" }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "bank_statement.discard",
                entityType = StatementImportService.ENTITY,
                entityId = row.id,
                after =
                    linkedMapOf(
                        "bankAccount" to bank.name,
                        "year" to row.year,
                        "month" to row.month,
                        "lines" to discarded.size,
                        "total" to discarded.sumOf { it.amount },
                        "batch" to (target as? DiscardTarget.Batch)?.batch,
                        "all" to (target == DiscardTarget.All),
                        "statementDiscarded" to whole,
                        "reason" to reason,
                    ),
            ),
        )
        return reads.responses(listOf(checkNotNull(reads.statement(row.id, Lock.NONE)))).single()
    }

    // ---- shared -------------------------------------------------------------------------------------------------------------

    /** The figures a close freezes, read at one moment: the book balance, the outstanding items and their totals. */
    private class Figures(
        val bookBalance: Long,
        val book: List<BookRow>,
        val bank: List<LineRow>,
    ) {
        val bookDebits = book.filter { it.amount > 0 }.sumOf { it.amount }
        val bookCredits = book.filter { it.amount < 0 }.sumOf { -it.amount }
        val bankCredits = bank.filter { it.amount > 0 }.sumOf { it.amount }
        val bankDebits = bank.filter { it.amount < 0 }.sumOf { -it.amount }

        /** BR-TRE-012: the book balance less the outstanding book items plus the outstanding bank lines is the bank's balance. */
        fun balances(closingBalance: Long) = bookBalance - (bookDebits - bookCredits) + (bankCredits - bankDebits) == closingBalance
    }

    private fun figures(
        row: StatementRow,
        bank: StatementBank,
    ): Figures {
        val tenant = TenantContext.require()
        val book =
            jdbc
                .sql(
                    "SELECT b.entry_id, b.line_no, b.entry_date, b.posting_seq, b.debit, b.credit, b.description, b.entry_number, " +
                        "b.entry_type, b.origin, b.document_type, b.document_id, b.reference, b.concept " +
                        "FROM account_book_lines(:ledger, :through) b WHERE ${StatementReads.UNMATCHED} " +
                        "ORDER BY b.entry_date, b.posting_seq, b.line_no",
                ).param("tenant", tenant)
                .param("ledger", bank.ledgerAccountId)
                .param("through", row.monthEnd)
                .query { rs, _ -> reads.bookRow(rs) }
                .list()
        val lines =
            jdbc
                .sql(
                    "SELECT ${StatementReads.LINE_COLUMNS.split(", ").joinToString(", ") { "l.$it" }} FROM bank_statement_line l " +
                        "JOIN bank_statement s ON s.tenant_id = l.tenant_id AND s.id = l.statement_id " +
                        "WHERE l.tenant_id = :tenant AND l.bank_account_id = :bank AND l.status = 'PENDIENTE' " +
                        "AND s.year * 12 + s.month - 1 <= :ordinal ORDER BY l.line_date, l.batch_no, l.position, l.id",
                ).param("tenant", tenant)
                .param("bank", row.bankAccountId)
                .param("ordinal", row.ordinal)
                .query { rs, _ -> reads.lineRow(rs) }
                .list()
        return Figures(accountLines.balance(bank.ledgerAccountId, row.monthEnd), book, lines)
    }

    private fun insertOutstanding(
        row: StatementRow,
        closeNo: Int,
        figures: Figures,
        now: Instant,
    ) {
        val tenant = TenantContext.require()
        if (figures.book.isNotEmpty()) {
            jdbc
                .sql(
                    "INSERT INTO bank_statement_outstanding (id, tenant_id, statement_id, close_no, kind, entry_id, line_no, " +
                        "entry_number, " +
                        "entry_date, reference, concept, amount) SELECT w.id, :tenant, :statement, :closeNo, 'BOOK', " +
                        "w.entry_id, w.line_no, " +
                        "w.number, w.entry_date, w.reference, w.concept, w.amount FROM unnest(:ids, :entries, :lineNos, " +
                        ":numbers, :dates, " +
                        ":references, :concepts, :amounts) AS w(id, entry_id, line_no, number, entry_date, reference, concept, amount)",
                ).param("tenant", tenant)
                .param("statement", row.id)
                .param("closeNo", closeNo)
                .param("ids", SqlArrayValue("uuid", *figures.book.map { UuidV7.generate(now) }.toTypedArray()))
                .param("entries", SqlArrayValue("uuid", *figures.book.map { it.entryId }.toTypedArray()))
                .param("lineNos", SqlArrayValue("int4", *figures.book.map { it.lineNo }.toTypedArray()))
                .param("numbers", SqlArrayValue("text", *figures.book.map { it.entryNumber }.toTypedArray()))
                .param("dates", SqlArrayValue("date", *figures.book.map { java.sql.Date.valueOf(it.date) }.toTypedArray()))
                .param("references", SqlArrayValue("text", *nullable(figures.book.map { it.reference })))
                .param("concepts", SqlArrayValue("text", *nullable(figures.book.map { it.concept })))
                .param("amounts", SqlArrayValue("int8", *figures.book.map { it.amount }.toTypedArray()))
                .update()
        }
        if (figures.bank.isNotEmpty()) {
            jdbc
                .sql(
                    "INSERT INTO bank_statement_outstanding (id, tenant_id, statement_id, close_no, kind, statement_line_id, amount) " +
                        "SELECT w.id, :tenant, :statement, :closeNo, 'BANK', w.line_id, w.amount FROM unnest(:ids, :lines, :amounts) " +
                        "AS w(id, line_id, amount)",
                ).param("tenant", tenant)
                .param("statement", row.id)
                .param("closeNo", closeNo)
                .param("ids", SqlArrayValue("uuid", *figures.bank.map { UuidV7.generate(now) }.toTypedArray()))
                .param("lines", SqlArrayValue("uuid", *figures.bank.map { it.id }.toTypedArray()))
                .param("amounts", SqlArrayValue("int8", *figures.bank.map { it.amount }.toTypedArray()))
                .update()
        }
    }

    /** The statement's lines matching [condition], locked `FOR UPDATE` in id order. */
    private fun linesOf(
        row: StatementRow,
        condition: String,
        params: Map<String, Any?>,
    ): List<LineRow> =
        jdbc
            .sql(
                "SELECT ${StatementReads.LINE_COLUMNS} FROM bank_statement_line WHERE tenant_id = :tenant AND statement_id = :id " +
                    "AND $condition ORDER BY id FOR UPDATE",
            ).params(params + mapOf("tenant" to TenantContext.require(), "id" to row.id))
            .query { rs, _ -> reads.lineRow(rs) }
            .list()

    private fun lockStatement(
        id: UUID,
        withPrevious: Boolean = false,
    ): Pair<StatementRow, StatementBank> {
        val seen = reads.statement(id, Lock.NONE) ?: throw notFound()
        val bank = checkNotNull(reads.bank(seen.bankAccountId, Lock.SHARE))
        // The statements of one account in ascending month order (db-reviewer 2026-11-26, B3): the previous one first.
        if (withPrevious && !seen.isFirst) reads.previous(seen, Lock.SHARE)
        return checkNotNull(reads.statement(id, Lock.NO_KEY_UPDATE)) to bank
    }

    /** `SqlArrayValue` is declared for non-null elements, but a SQL array holds nulls: the driver takes the Java array as is. */
    @Suppress("UNCHECKED_CAST")
    private fun nullable(values: List<Any?>): Array<Any> = values.toTypedArray() as Array<Any>

    private fun statusInvalid(status: StatementStatus) =
        ApiException(
            TreErrorCode.TRE_STATEMENT_STATUS_INVALID,
            mapOf(
                "status" to status.name,
            ),
        )

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val BATCH = "batch"
    }
}
