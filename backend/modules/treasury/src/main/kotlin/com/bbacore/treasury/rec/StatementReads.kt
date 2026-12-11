package com.bbacore.treasury.rec

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.ledger.api.AccountLines
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BookItemChains
import com.bbacore.treasury.api.BookItemDetail
import com.bbacore.treasury.api.BookItemDetails
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** How a read locks the rows it reads ("Entities", "Lock order of 10a"). */
internal enum class Lock(
    val sql: String,
) {
    NONE(""),
    SHARE(" FOR SHARE"),
    NO_KEY_UPDATE(" FOR NO KEY UPDATE"),
    UPDATE(" FOR UPDATE"),
}

/** A `bank_statement` row. */
internal class StatementRow(
    val id: UUID,
    val bankAccountId: UUID,
    val year: Int,
    val month: Int,
    val status: StatementStatus,
    val isFirst: Boolean,
    val openingBalance: Long?,
    val closingBalance: Long?,
    val bookBalance: Long?,
    val bookDebits: Long?,
    val bookCredits: Long?,
    val bankCredits: Long?,
    val bankDebits: Long?,
    val closeCount: Int,
    val closedAt: Instant?,
    val closedBy: UUID?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
) {
    val monthStart: LocalDate get() = LocalDate.of(year, month, 1)
    val monthEnd: LocalDate get() = monthStart.plusMonths(1).minusDays(1)

    /** The month as one comparable number (`2026 * 12 + 10`). */
    val ordinal: Int get() = year * MONTHS + month - 1

    /**
     * BR-TRE-015 (the user's decisions of 2026-11-27): the dates a document recorded from a line dated [lineDate] and matched in this
     * statement may take (a bank movement, UC-TRE-012; a card settlement, UC-TRE-015; and through `StatementPostings.lockLine` a
     * deposit correction, UC-POS-010 A1, and a cheque's return, UC-SAL-011 A1), from the later of the line's date and this month's
     * first day to the earlier of this month's end and [today], the business date of the injected clock; the first is a movement's
     * default. Empty when [today] is before its start (a line dated later). The one window every path uses, so they cannot drift;
     * the database's checks keep the month only (a database `current_date` would not see the tests' clock).
     */
    fun lineDateWindow(
        lineDate: LocalDate,
        today: LocalDate,
    ): ClosedRange<LocalDate> = maxOf(lineDate, monthStart)..minOf(monthEnd, today)

    companion object {
        const val MONTHS = 12
    }
}

/** The bank account a statement belongs to, as the reconciliation reads it. */
internal class StatementBank(
    val id: UUID,
    val name: String,
    val bankName: String,
    val active: Boolean,
    val ledgerAccountId: UUID,
    val hasMovements: Boolean,
)

/** A `bank_statement_line` row. */
internal class LineRow(
    val id: UUID,
    val statementId: UUID,
    val bankAccountId: UUID,
    val kind: StatementLineKind,
    val batch: Int,
    val position: Int,
    val date: LocalDate,
    val description: String?,
    val reference: String?,
    val amount: Long,
    val balance: Long?,
    val status: StatementLineStatus,
    val matchId: UUID?,
    val discardReason: String?,
    val discardedAt: Instant?,
    val discardedBy: UUID?,
)

/** A book item as `account_book_lines` answers it (BR-TRE-011), before the documents' details. */
internal class BookRow(
    val entryId: UUID,
    val lineNo: Int,
    val date: LocalDate,
    val postingSeq: Long,
    val debit: Long,
    val credit: Long,
    val description: String?,
    val entryNumber: String,
    val type: String,
    val origin: String,
    val documentType: String?,
    val documentId: UUID?,
    val reference: String?,
    val concept: String?,
    val entryStatus: String = POSTED,
    val matchId: UUID? = null,
    /** A voided entry's reversal, or a reversal's original (BR-TRE-011 as revised: the pair is one chain). */
    val counterpartEntryId: UUID? = null,
) {
    val amount: Long get() = debit - credit

    companion object {
        const val POSTED = "POSTED"
    }
}

/**
 * The reads of the statements and their reconciliation (UC-TRE-009..013, UC-TRE-019..025), in the caller's transaction. The
 * statement's figures follow "The statement's shape": live while it is not `CERRADO` (the book balance through
 * `ledger.api.AccountLines.balance`, the outstanding book items over `account_book_lines` anti-joined with the live match items,
 * the outstanding bank lines over the account's pending lines up to the statement), frozen once `CERRADO`.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class StatementReads(
    private val jdbc: JdbcClient,
    private val accountLines: AccountLines,
    private val actors: ActorDirectory,
    private val details: List<BookItemDetails>,
    private val chains: List<BookItemChains>,
) {
    // ---- statements -----------------------------------------------------------------------------------------------------------

    fun statement(
        id: UUID,
        lock: Lock,
    ): StatementRow? =
        jdbc
            .sql("SELECT $STATEMENT_COLUMNS FROM bank_statement WHERE tenant_id = :tenant AND id = :id${lock.sql}")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> statementRow(rs) }
            .optional()
            .orElse(null)

    /** The live statement of [bankAccountId] for the month, locked as [lock]. */
    fun statementOf(
        bankAccountId: UUID,
        year: Int,
        month: Int,
        lock: Lock,
    ): StatementRow? =
        jdbc
            .sql(
                "SELECT $STATEMENT_COLUMNS FROM bank_statement WHERE tenant_id = :tenant AND bank_account_id = :bank AND year = :year " +
                    "AND month = :month AND status <> 'DESCARTADO'${lock.sql}",
            ).param("tenant", TenantContext.require())
            .param("bank", bankAccountId)
            .param("year", year)
            .param("month", month)
            .query { rs, _ -> statementRow(rs) }
            .optional()
            .orElse(null)

    /** The previous month's live statement of [row]'s bank account, or null for none. */
    fun previous(
        row: StatementRow,
        lock: Lock,
    ): StatementRow? {
        val before = row.monthStart.minusMonths(1)
        return statementOf(row.bankAccountId, before.year, before.monthValue, lock)
    }

    /** The live statements of [bankAccountId], in month order (a company holds twelve a year per account). */
    fun statementsOf(
        bankAccountId: UUID,
        lock: Lock,
    ): List<StatementRow> =
        jdbc
            .sql(
                "SELECT $STATEMENT_COLUMNS FROM bank_statement WHERE tenant_id = :tenant AND bank_account_id = :bank " +
                    "AND status <> 'DESCARTADO' ORDER BY year, month, id${lock.sql}",
            ).param("tenant", TenantContext.require())
            .param("bank", bankAccountId)
            .query { rs, _ -> statementRow(rs) }
            .list()

    /** The live statements of [row]'s bank account after its month, in month order (only these locked: ascending order, B3). */
    fun statementsAfter(
        row: StatementRow,
        lock: Lock,
    ): List<StatementRow> =
        jdbc
            .sql(
                "SELECT $STATEMENT_COLUMNS FROM bank_statement WHERE tenant_id = :tenant AND bank_account_id = :bank " +
                    "AND status <> 'DESCARTADO' AND (year, month) > (:year, :month) ORDER BY year, month, id${lock.sql}",
            ).param("tenant", TenantContext.require())
            .param("bank", row.bankAccountId)
            .param("year", row.year)
            .param("month", row.month)
            .query { rs, _ -> statementRow(rs) }
            .list()

    fun bank(
        id: UUID,
        lock: Lock,
    ): StatementBank? =
        jdbc
            .sql(
                "SELECT id, name, bank_name, active, ledger_account_id, has_movements FROM bank_account " +
                    "WHERE tenant_id = :tenant AND id = :id${lock.sql}",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> bankRow(rs) }
            .optional()
            .orElse(null)

    /** The bank accounts among [ids], in id order, locked as [lock]. */
    fun banks(
        ids: Collection<UUID>,
        lock: Lock,
    ): Map<UUID, StatementBank> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, name, bank_name, active, ledger_account_id, has_movements FROM bank_account " +
                    "WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id${lock.sql}",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ -> bankRow(rs) }
            .list()
            .associateBy { it.id }
    }

    // ---- the statement's shape ------------------------------------------------------------------------------------------------

    private class Counts(
        val live: Long,
        val pending: Long,
        val discarded: Long,
        val linesTotal: Long,
    )

    /** The statements' shapes, in the order of [rows], with what they name read once for all of them. */
    fun responses(rows: List<StatementRow>): List<BankStatementResponse> {
        if (rows.isEmpty()) return emptyList()
        val tenant = TenantContext.require()
        val ids = SqlArrayValue("uuid", *rows.map { it.id }.toTypedArray())
        val banks = banks(rows.map { it.bankAccountId }, Lock.NONE)
        val counts =
            jdbc
                .sql(
                    "SELECT statement_id, count(*) FILTER (WHERE status <> 'DESCARTADA') AS live, " +
                        "count(*) FILTER (WHERE status = 'PENDIENTE') AS pending, count(*) FILTER (WHERE status = " +
                        "'DESCARTADA') AS discarded, " +
                        "coalesce(sum(amount) FILTER (WHERE kind = 'MOVIMIENTO' AND status <> 'DESCARTADA'), 0) AS lines_total " +
                        "FROM bank_statement_line WHERE tenant_id = :tenant AND statement_id = ANY(:ids) GROUP BY statement_id ORDER BY statement_id",
                ).param("tenant", tenant)
                .param("ids", ids)
                .query { rs, _ ->
                    rs.getObject("statement_id", UUID::class.java) to
                        Counts(rs.getLong("live"), rs.getLong("pending"), rs.getLong("discarded"), rs.getLong("lines_total"))
                }.list()
                .toMap()
        // The running balance of each statement's last live movement line, by the bank's order.
        val last =
            jdbc
                .sql(
                    "SELECT DISTINCT ON (statement_id) statement_id, balance FROM bank_statement_line " +
                        "WHERE tenant_id = :tenant AND statement_id = ANY(:ids) AND kind = 'MOVIMIENTO' AND status <> 'DESCARTADA' " +
                        "ORDER BY statement_id, line_date DESC, batch_no DESC, position DESC, id DESC",
                ).param("tenant", tenant)
                .param("ids", ids)
                .query { rs, _ ->
                    rs.getObject("statement_id", UUID::class.java) to
                        rs.getObject("balance", java.lang.Long::class.java)?.toLong()
                }.list()
                .toMap()
        // Every live statement of the accounts named, to find each one's previous month (a handful per account and year).
        val siblings =
            jdbc
                .sql(
                    "SELECT $STATEMENT_COLUMNS FROM bank_statement WHERE tenant_id = :tenant AND bank_account_id = ANY(:banks) " +
                        "AND status <> 'DESCARTADO' ORDER BY bank_account_id, year, month",
                ).param("tenant", tenant)
                .param("banks", SqlArrayValue("uuid", *banks.keys.toTypedArray()))
                .query { rs, _ -> statementRow(rs) }
                .list()
                .associateBy { Triple(it.bankAccountId, it.year, it.month) }
        val reopenings =
            jdbc
                .sql(
                    "SELECT statement_id, reopened_at, reopened_by, reason FROM bank_statement_reopening " +
                        "WHERE tenant_id = :tenant AND statement_id = ANY(:ids) ORDER BY statement_id, close_no",
                ).param("tenant", tenant)
                .param("ids", ids)
                .query { rs, _ ->
                    rs.getObject("statement_id", UUID::class.java) to
                        Triple(
                            checkNotNull(rs.instantOrNull("reopened_at")),
                            rs.getObject("reopened_by", UUID::class.java),
                            rs.getString("reason"),
                        )
                }.list()
                .groupBy({ it.first }, { it.second })
        val people = actors.namesOf((rows.mapNotNull { it.closedBy } + reopenings.values.flatten().map { it.second }).toSet())
        return rows.map { row ->
            val bank = banks.getValue(row.bankAccountId)
            val before = row.monthStart.minusMonths(1)
            val previous = siblings[Triple(row.bankAccountId, before.year, before.monthValue)]
            val count = counts[row.id] ?: Counts(0, 0, 0, 0)
            val opening = if (row.isFirst) row.openingBalance else previous?.takeIf { it.status == StatementStatus.CERRADO }?.closingBalance
            val closed = row.status == StatementStatus.CERRADO
            val outstanding: OutstandingTotals
            val bookBalance: Long
            if (closed) {
                bookBalance = checkNotNull(row.bookBalance)
                outstanding =
                    OutstandingTotals(
                        checkNotNull(row.bookDebits),
                        checkNotNull(row.bookCredits),
                        checkNotNull(row.bankCredits),
                        checkNotNull(row.bankDebits),
                    )
            } else {
                bookBalance = accountLines.balance(bank.ledgerAccountId, row.monthEnd)
                outstanding = liveOutstanding(row, bank)
            }
            val lastBalance = if (closed) row.closingBalance else last[row.id]
            val difference =
                when {
                    closed -> 0L
                    lastBalance == null || opening == null -> null
                    else -> lastBalance - (opening + count.linesTotal)
                }
            BankStatementResponse(
                id = row.id,
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
                bankAccount = StatementBankAccountRef(bank.id, bank.name, bank.bankName, bank.active),
                year = row.year,
                month = row.month,
                status = row.status,
                openingBalance = opening,
                linesTotal = count.linesTotal,
                lineCount = count.live,
                unmatchedCount = count.pending,
                discardedCount = count.discarded,
                closingBalance = row.closingBalance,
                bookBalance = bookBalance,
                outstanding = outstanding,
                lastBalance = lastBalance,
                difference = difference,
                previous = previous?.let { StatementPreviousRef(it.id, it.year, it.month, it.status) },
                canMatch = row.status == StatementStatus.ABIERTO && (row.isFirst || previous?.status == StatementStatus.CERRADO),
                closedAt = row.closedAt,
                closedBy = row.closedBy,
                closedByName = row.closedBy?.let { people[it] },
                reopenings =
                    reopenings[row.id].orEmpty().map { (at, by, reason) -> StatementReopeningResponse(at, by, people[by], reason) },
            )
        }
    }

    /** The outstanding totals of a statement that is not closed, as they stand now (BR-TRE-012). */
    fun liveOutstanding(
        row: StatementRow,
        bank: StatementBank,
    ): OutstandingTotals {
        val book = outstandingBook(bank.ledgerAccountId, row.monthEnd)
        val (credits, debits) = outstandingBank(row)
        return OutstandingTotals(book.first, book.second, credits, debits)
    }

    /** The debits and the credits of the unmatched book items of the ledger account dated up to [through]. */
    fun outstandingBook(
        ledgerAccountId: UUID,
        through: LocalDate,
    ): Pair<Long, Long> =
        jdbc
            .sql(
                "SELECT coalesce(sum(b.debit), 0) AS debits, coalesce(sum(b.credit), 0) AS credits " +
                    "FROM account_book_lines(:ledger, :through) b WHERE $UNMATCHED",
            ).param("tenant", TenantContext.require())
            .param("ledger", ledgerAccountId)
            .param("through", through)
            .query { rs, _ -> rs.getLong("debits") to rs.getLong("credits") }
            .single()

    /** The credits and the debits (positive) of the bank account's pending lines of this and earlier statements. */
    fun outstandingBank(row: StatementRow): Pair<Long, Long> =
        jdbc
            .sql(
                "SELECT coalesce(sum(l.amount) FILTER (WHERE l.amount > 0), 0) AS credits, " +
                    "coalesce(-sum(l.amount) FILTER (WHERE l.amount < 0), 0) AS debits FROM bank_statement_line l " +
                    "JOIN bank_statement s ON s.tenant_id = l.tenant_id AND s.id = l.statement_id " +
                    "WHERE l.tenant_id = :tenant AND l.bank_account_id = :bank AND l.status = 'PENDIENTE' " +
                    "AND (s.year * 12 + s.month - 1) <= :ordinal",
            ).param("tenant", TenantContext.require())
            .param("bank", row.bankAccountId)
            .param("ordinal", row.ordinal)
            .query { rs, _ -> rs.getLong("credits") to rs.getLong("debits") }
            .single()

    /** The unmatched book items of the ledger account dated up to [through], in the books' order (a close freezes them). */
    fun outstandingBookItems(
        ledgerAccountId: UUID,
        through: LocalDate,
    ): List<BookRow> =
        jdbc
            .sql(
                "SELECT b.entry_id, b.line_no, b.entry_date, b.posting_seq, b.debit, b.credit, b.description, b.entry_number, " +
                    "b.entry_type, b.origin, b.document_type, b.document_id, b.reference, b.concept, b.entry_status, " +
                    "b.counterpart_entry_id " +
                    "FROM account_book_lines(:ledger, :through) b WHERE $UNMATCHED ORDER BY b.entry_date, b.posting_seq, b.line_no",
            ).param("tenant", TenantContext.require())
            .param("ledger", ledgerAccountId)
            .param("through", through)
            .query { rs, _ -> bookRow(rs) }
            .list()

    /**
     * UC-TRE-013 (security review LOW-1): the ledger account's book balance at [through] and its unmatched book items up to it, read
     * in ONE statement, so both are of one moment of the books (a posting committing meanwhile is in both or in neither; the close
     * does not hold the account's postings). The balance is the sum of `account_book_lines`, which equals the account's balance
     * (`AccountLines.balance`): the only lines it leaves out are a voided entry's and its reversal's when both have one date, so
     * they cancel out; a reversal dated after its entry (ADR-0021) is a book item, and so is that entry (BR-TRE-011 as revised, user
     * decision 2026-12-07, conflict #13). One row of the books always comes back (`n = 1`, matched or not), so the balance
     * is there with no outstanding item; with no book line at all the balance is 0.
     */
    fun bookFigures(
        ledgerAccountId: UUID,
        through: LocalDate,
    ): Pair<Long, List<BookRow>> {
        val read =
            jdbc
                .sql(
                    "SELECT x.* FROM (SELECT b.entry_id, b.line_no, b.entry_date, b.posting_seq, b.debit, b.credit, b.description, " +
                        "b.entry_number, b.entry_type, b.origin, b.document_type, b.document_id, b.reference, b.concept, b.entry_status, " +
                        "b.counterpart_entry_id, " +
                        "sum(b.debit - b.credit) OVER () AS book_balance, $UNMATCHED AS outstanding, row_number() OVER () AS n " +
                        "FROM account_book_lines(:ledger, :through) b) x WHERE x.outstanding OR x.n = 1 " +
                        "ORDER BY x.entry_date, x.posting_seq, x.line_no",
                ).param("tenant", TenantContext.require())
                .param("ledger", ledgerAccountId)
                .param("through", through)
                .query { rs, _ -> Triple(rs.getLong("book_balance"), rs.getBoolean("outstanding"), bookRow(rs)) }
                .list()
        return (read.firstOrNull()?.first ?: 0L) to read.filter { it.second }.map { it.third }
    }

    /** The bank account's pending lines of [row] and its earlier statements, in the bank's order (a close freezes them). */
    fun outstandingBankLines(row: StatementRow): List<LineRow> =
        jdbc
            .sql(
                "SELECT ${LINE_COLUMNS.split(", ").joinToString(", ") { "l.$it" }} FROM bank_statement_line l " +
                    "JOIN bank_statement s ON s.tenant_id = l.tenant_id AND s.id = l.statement_id " +
                    "WHERE l.tenant_id = :tenant AND l.bank_account_id = :bank AND l.status = 'PENDIENTE' " +
                    "AND s.year * 12 + s.month - 1 <= :ordinal ORDER BY l.line_date, l.batch_no, l.position, l.id",
            ).param("tenant", TenantContext.require())
            .param("bank", row.bankAccountId)
            .param("ordinal", row.ordinal)
            .query { rs, _ -> lineRow(rs) }
            .list()

    // ---- lines ----------------------------------------------------------------------------------------------------------------

    fun lineRow(rs: ResultSet): LineRow =
        LineRow(
            id = rs.getObject("id", UUID::class.java),
            statementId = rs.getObject("statement_id", UUID::class.java),
            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
            kind = StatementLineKind.valueOf(rs.getString("kind")),
            batch = rs.getInt("batch_no"),
            position = rs.getInt("position"),
            date = rs.getObject("line_date", LocalDate::class.java),
            description = rs.getString("description"),
            reference = rs.getString("reference"),
            amount = rs.getLong("amount"),
            balance = rs.getObject("balance", java.lang.Long::class.java)?.toLong(),
            status = StatementLineStatus.valueOf(rs.getString("status")),
            matchId = rs.getObject("match_id", UUID::class.java),
            discardReason = rs.getString("discard_reason"),
            discardedAt = rs.instantOrNull("discarded_at"),
            discardedBy = rs.getObject("discarded_by", UUID::class.java),
        )

    /** The lines among [ids] of the tenant, locked as [lock] in id order. */
    fun lines(
        ids: Collection<UUID>,
        lock: Lock,
    ): Map<UUID, LineRow> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT $LINE_COLUMNS FROM bank_statement_line WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id${lock.sql}")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ -> lineRow(rs) }
            .list()
            .associateBy { it.id }
    }

    /** The matches among [ids] with the statement each was made in, for the `match` of a line or an item. */
    fun matchRefs(ids: Collection<UUID>): Map<UUID, LineMatchRef> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT m.id, m.statement_id, s.year, s.month FROM bank_match m " +
                    "JOIN bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id " +
                    "WHERE m.tenant_id = :tenant AND m.id = ANY(:ids) ORDER BY m.id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ ->
                LineMatchRef(
                    rs.getObject("id", UUID::class.java),
                    rs.getObject("statement_id", UUID::class.java),
                    rs.getInt("year"),
                    rs.getInt("month"),
                )
            }.list()
            .associateBy { it.id }
    }

    fun lineResponses(rows: List<LineRow>): List<StatementLineResponse> {
        val matches = matchRefs(rows.mapNotNull { it.matchId })
        return rows.map { line ->
            StatementLineResponse(
                id = line.id,
                statementId = line.statementId,
                kind = line.kind,
                batch = line.batch,
                position = line.position,
                date = line.date,
                description = line.description,
                reference = line.reference,
                amount = line.amount,
                balance = line.balance,
                status = line.status,
                match = line.matchId?.let { matches[it] },
                discardReason = line.discardReason,
                discardedAt = line.discardedAt,
                discardedBy = line.discardedBy,
            )
        }
    }

    // ---- book items -----------------------------------------------------------------------------------------------------------

    fun bookRow(rs: ResultSet): BookRow =
        BookRow(
            entryId = rs.getObject("entry_id", UUID::class.java),
            lineNo = rs.getInt("line_no"),
            date = rs.getObject("entry_date", LocalDate::class.java),
            postingSeq = rs.getLong("posting_seq"),
            debit = rs.getLong("debit"),
            credit = rs.getLong("credit"),
            description = rs.getString("description"),
            entryNumber = rs.getString("entry_number"),
            type = rs.getString("entry_type"),
            origin = rs.getString("origin"),
            documentType = rs.getString("document_type"),
            documentId = rs.getObject("document_id", UUID::class.java),
            reference = rs.getString("reference"),
            concept = rs.getString("concept"),
            entryStatus = rs.getString("entry_status"),
            counterpartEntryId = rs.getObject("counterpart_entry_id", UUID::class.java),
        )

    /** What each document's module says of the documents of [rows] (`treasury.api.BookItemDetails`). */
    fun detailsOf(rows: List<BookRow>): Map<DocumentRef, BookItemDetail> {
        val documents =
            rows
                .mapNotNull { row ->
                    val type = row.documentType?.let { name -> DocumentType.entries.firstOrNull { it.name == name } }
                    if (type != null && row.documentId != null) DocumentRef(type, row.documentId) else null
                }.distinct()
        if (documents.isEmpty()) return emptyMap()
        return details.fold(emptyMap()) { found, module -> found + module.details(documents) }
    }

    /**
     * The head of the chain of each document among [documents] (`treasury.api.BookItemChains`, UC-TRE-011 A5); a document no module
     * answers is missing (its chain is its own entry).
     */
    fun chainsOf(documents: Collection<DocumentRef>): Map<DocumentRef, DocumentRef> {
        if (documents.isEmpty()) return emptyMap()
        return chains.fold(emptyMap()) { found, module -> found + module.chains(documents.distinct()) }
    }

    fun itemResponses(
        rows: List<BookRow>,
        found: Map<DocumentRef, BookItemDetail> = detailsOf(rows),
    ): List<BookItemResponse> {
        val matches = matchRefs(rows.mapNotNull { it.matchId })
        val heads = chainsOf(rows.mapNotNull { documentOf(it.documentType, it.documentId) })
        return rows.map { row ->
            val type = row.documentType?.let { name -> DocumentType.entries.firstOrNull { it.name == name } }
            val detail = if (type != null && row.documentId != null) found[DocumentRef(type, row.documentId)] else null
            val head = documentOf(row.documentType, row.documentId)?.let { heads[it] }
            BookItemResponse(
                entryId = row.entryId,
                lineNo = row.lineNo,
                entryNumber = row.entryNumber,
                date = row.date,
                type = row.type,
                origin = row.origin,
                document =
                    if (row.documentType != null &&
                        row.documentId != null
                    ) {
                        BookDocumentRef(row.documentType, row.documentId)
                    } else {
                        null
                    },
                chain = head?.let { BookDocumentRef(it.type.name, it.id) },
                reference = row.reference,
                bankReference = detail?.bankReference,
                lot = detail?.lot,
                party = detail?.party,
                concept = row.concept,
                description = row.description,
                amount = row.amount,
                entryStatus = row.entryStatus,
                counterpartEntryId = row.counterpartEntryId,
                match = row.matchId?.let { matches[it] },
            )
        }
    }

    // ---- matches --------------------------------------------------------------------------------------------------------------

    /** The match's shape, with its lines and items as they stand (an item's entry may have been voided since, UC-TRE-011 A2). */
    fun matchResponse(id: UUID): BankMatchResponse? {
        val tenant = TenantContext.require()
        val match =
            jdbc
                .sql(
                    "SELECT id, version, statement_id, status, total, created_at, created_by, removed_at, removed_by, remove_reason " +
                        "FROM bank_match WHERE tenant_id = :tenant AND id = :id",
                ).param("tenant", tenant)
                .param("id", id)
                .query { rs, _ ->
                    BankMatchResponse(
                        id = rs.getObject("id", UUID::class.java),
                        version = rs.getLong("version"),
                        statementId = rs.getObject("statement_id", UUID::class.java),
                        status = MatchStatus.valueOf(rs.getString("status")),
                        lines = emptyList(),
                        items = emptyList(),
                        total = rs.getLong("total"),
                        createdAt = checkNotNull(rs.instantOrNull("created_at")),
                        createdBy = rs.getObject("created_by", UUID::class.java),
                        removedAt = rs.instantOrNull("removed_at"),
                        removedBy = rs.getObject("removed_by", UUID::class.java),
                        removeReason = rs.getString("remove_reason"),
                    )
                }.optional()
                .orElse(null) ?: return null
        val items =
            jdbc
                .sql(
                    "SELECT entry_id, line_no, amount, entry_date FROM bank_match_item WHERE tenant_id = :tenant AND match_id = :id " +
                        "ORDER BY entry_date, entry_id, line_no",
                ).param("tenant", tenant)
                .param("id", id)
                .query { rs, _ ->
                    com.bbacore.ledger.api
                        .BookLineRef(rs.getObject("entry_id", UUID::class.java), rs.getInt("line_no")) to
                        (rs.getLong("amount") to rs.getObject("entry_date", LocalDate::class.java))
                }.list()
        val books = accountLines.find(items.map { it.first })
        // A live match's lines name it; a removed match's lines were released, so they are read from the audit of the removal
        // only. The shape lists the lines that name the match.
        val lines =
            jdbc
                .sql(
                    "SELECT id, statement_id, line_date, reference, amount FROM bank_statement_line " +
                        "WHERE tenant_id = :tenant AND match_id = :id ORDER BY line_date, batch_no, position, id",
                ).param("tenant", tenant)
                .param("id", id)
                .query { rs, _ ->
                    MatchLineRef(
                        rs.getObject("id", UUID::class.java),
                        rs.getObject("statement_id", UUID::class.java),
                        rs.getObject("line_date", LocalDate::class.java),
                        rs.getString("reference"),
                        rs.getLong("amount"),
                    )
                }.list()
        return match.copy(
            lines = lines,
            items =
                items.map { (ref, copy) ->
                    val book = books[ref]
                    MatchItemRef(
                        ref.entryId,
                        ref.lineNo,
                        book?.entryNumber.orEmpty(),
                        copy.second,
                        copy.first,
                        book?.entryStatus ?: BookRow.POSTED,
                    )
                },
        )
    }

    // ---- rows -----------------------------------------------------------------------------------------------------------------

    private fun statementRow(rs: ResultSet): StatementRow =
        StatementRow(
            id = rs.getObject("id", UUID::class.java),
            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
            year = rs.getInt("year"),
            month = rs.getInt("month"),
            status = StatementStatus.valueOf(rs.getString("status")),
            isFirst = rs.getBoolean("is_first"),
            openingBalance = rs.long("opening_balance"),
            closingBalance = rs.long("closing_balance"),
            bookBalance = rs.long("book_balance"),
            bookDebits = rs.long("outstanding_book_debits"),
            bookCredits = rs.long("outstanding_book_credits"),
            bankCredits = rs.long("outstanding_bank_credits"),
            bankDebits = rs.long("outstanding_bank_debits"),
            closeCount = rs.getInt("close_count"),
            closedAt = rs.instantOrNull("closed_at"),
            closedBy = rs.getObject("closed_by", UUID::class.java),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    private fun bankRow(rs: ResultSet) =
        StatementBank(
            id = rs.getObject("id", UUID::class.java),
            name = rs.getString("name"),
            bankName = rs.getString("bank_name"),
            active = rs.getBoolean("active"),
            ledgerAccountId = rs.getObject("ledger_account_id", UUID::class.java),
            hasMovements = rs.getBoolean("has_movements"),
        )

    private fun ResultSet.long(column: String): Long? = getObject(column, java.lang.Long::class.java)?.toLong()

    companion object {
        const val STATEMENT_COLUMNS =
            "id, bank_account_id, year, month, status, is_first, opening_balance, closing_balance, book_balance, " +
                "outstanding_book_debits, " +
                "outstanding_book_credits, outstanding_bank_credits, outstanding_bank_debits, close_count, closed_at, " +
                "closed_by, version, " +
                "created_at, created_by, updated_at, updated_by"
        const val LINE_COLUMNS =
            "id, statement_id, bank_account_id, kind, batch_no, position, line_date, description, reference, amount, balance, status, " +
                "match_id, discard_reason, discarded_at, discarded_by"

        /** The anti-join of a book item `b` (of `account_book_lines`) with the live match items, on `bank_match_item_line_uq`. */
        const val UNMATCHED =
            "NOT EXISTS (SELECT 1 FROM bank_match_item i WHERE i.tenant_id = :tenant AND i.entry_id = b.entry_id " +
                "AND i.line_no = b.line_no AND i.active)"

        /** The document an entry names, when its type is one the ledger knows. */
        fun documentOf(
            type: String?,
            id: UUID?,
        ): DocumentRef? {
            val known = type?.let { name -> DocumentType.entries.firstOrNull { it.name == name } } ?: return null
            return id?.let { DocumentRef(known, it) }
        }
    }
}
