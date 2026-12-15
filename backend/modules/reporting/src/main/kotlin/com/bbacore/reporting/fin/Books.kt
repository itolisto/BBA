package com.bbacore.reporting.fin

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.Cursor
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.tenant.TenantContext
import com.fasterxml.jackson.annotation.JsonInclude
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

// ---- answers (UseCase-FIN.md) -------------------------------------------------------------------------------------

internal data class BookLine(
    val lineNo: Int,
    val accountCode: String,
    val accountName: String,
    val description: String?,
    val debit: Long,
    val credit: Long,
)

internal data class BookEntry(
    val id: UUID,
    val number: String,
    val type: String,
    val date: LocalDate,
    val concept: String?,
    val status: String,
    /** The document behind a manual entry; for a reversal, the number of the entry it reverses. */
    val reference: String?,
    /** The entry a reversal reverses; null for any other entry. */
    val reversalOf: UUID?,
    val total: Long,
    val lines: List<BookLine>,
)

internal data class DebitCredit(
    val debit: Long,
    val credit: Long,
)

internal data class JournalBookResponse(
    val items: List<BookEntry>,
    val page: PageInfo,
    val totals: DebitCredit,
    /**
     * True when a dimension filter was applied (BR-FIN-016); absent from an unfiltered answer. Then each entry lists only its matching
     * lines, its `total` stays the entry's own, and `totals` are the matching lines' debit and credit, which need not be equal.
     */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val filtered: Boolean = false,
)

internal data class LedgerAccount(
    val id: UUID,
    val code: String,
    val name: String,
    /** `ACTIVE` or `INACTIVE` (BR-COA-009): an inactive account keeps its ledger, tagged. */
    val accountStatus: String,
)

/** A dimension value a ledger line carries (BR-FIN-016): its code and name, as the dimension holds them. */
internal data class LedgerDimension(
    val code: String,
    val name: String,
)

internal data class LedgerLine(
    val entryId: UUID,
    val number: String,
    val date: LocalDate,
    val lineNo: Int,
    val description: String?,
    val debit: Long,
    val credit: Long,
    /** The account's balance after this line, debit less credit: negative is a creditor balance. */
    val balance: Long,
    /** The line's branch (BR-FIN-016); null when it carries none, shown "Sin asignar". */
    val branch: LedgerDimension? = null,
    /** The line's business line (BR-FIN-016); null when it carries none. */
    val businessLine: LedgerDimension? = null,
)

internal data class LedgerTotals(
    val debit: Long,
    val credit: Long,
    val closing: Long,
)

internal data class GeneralLedgerResponse(
    val account: LedgerAccount,
    val from: LocalDate,
    val to: LocalDate,
    val opening: Long,
    val items: List<LedgerLine>,
    val page: PageInfo,
    val totals: LedgerTotals,
    /** True when a dimension filter was applied (BR-FIN-016); absent from an unfiltered answer. */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val filtered: Boolean = false,
)

/** One line of a book with its entry, for the CSV of UC-FIN-002. */
internal class JournalCsvLine(
    val number: String,
    val date: LocalDate,
    val concept: String?,
    val reference: String?,
    val status: String,
    val line: BookLine,
)

/**
 * UC-FIN-002 and UC-FIN-003: the two books, read from the journal's lines with keyset paging (the journal is an unbounded table,
 * db/CLAUDE.md "Queries"). A range is at most 366 days, which the controller checks.
 */
@Service
internal class BookService(
    private val jdbc: JdbcClient,
    private val data: FinData,
    @Value("\${bba.reports.csv-max-lines:50000}") private val csvMaxLines: Int,
    @Value("\${bba.reports.page-max-lines:5000}") private val pageMaxLines: Int,
) {
    /**
     * UC-FIN-002: [size] entries after [cursor], each with its lines, and the totals of the whole range. Entries come by date and,
     * inside a day, in the order they were posted (`posting_seq`), so a reversal follows the entry it reverses. With a [filter]
     * (BR-FIN-016) the entries with a line it keeps, each showing only those lines, and the totals of those lines.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun journalBook(
        from: LocalDate,
        to: LocalDate,
        cursor: String?,
        size: Int,
        filter: DimensionFilter = DimensionFilter.NONE,
    ): JournalBookResponse {
        data.requireExists(filter)
        val scope = "journal-book|$from|$to|${filter.scope()}"
        // The cursor names its last entry by date and number; the posting order behind it is looked up, never shown.
        val after =
            cursor?.let { Cursor.decode(it, scope, 2) }?.let { (date, number) ->
                parseDate(date).let {
                    it to
                        postingOrder(it, number)
                }
            }
        val fetched = if (filter.isEmpty) entriesPage(from, to, after, size + 1) else filteredEntriesPage(from, to, after, size + 1, filter)
        // A page holds at most [size] entries and about [pageMaxLines] lines: it ends before the entry that would pass the lines
        // (one entry may have 500), and always holds at least one entry.
        var lineSum = 0
        val page =
            fetched
                .take(size)
                .withIndex()
                .takeWhile { (index, entry) ->
                    lineSum += entry.second
                    index == 0 || lineSum <= pageMaxLines
                }.map { it.value.first }
        val lines = linesOf(page.map { it.id }, filter)
        val total =
            if (filter.isEmpty) {
                rangeTotals(
                    null,
                    from,
                    to,
                ).let { DebitCredit(it.debit, it.debit) }
            } else {
                filteredTotals(from, to, filter)
            }
        val hasNext = fetched.size > page.size
        return JournalBookResponse(
            items = page.map { it.copy(lines = lines[it.id].orEmpty()) },
            page = PageInfo(size, hasNext, if (hasNext) page.last().let { Cursor.encode(scope, it.date.toString(), it.number) } else null),
            totals = total,
            filtered = !filter.isEmpty,
        )
    }

    /** The entries of the range after [after], with their line counts: the unfiltered page. */
    private fun entriesPage(
        from: LocalDate,
        to: LocalDate,
        after: Pair<LocalDate, Long>?,
        limit: Int,
    ): List<Pair<BookEntry, Int>> {
        val keyset = if (after == null) "" else "AND e.entry_date >= :afterDate AND (e.entry_date, e.posting_seq) > (:afterDate, :afterSeq)"
        var statement =
            jdbc
                .sql(
                    "SELECT e.id, e.number, e.type, e.entry_date, e.concept, e.status, e.reference, e.reversal_of, e.total, e.line_count " +
                        "FROM journal_entry e " +
                        "WHERE e.tenant_id = :tenant AND e.entry_date BETWEEN :from AND :to $keyset " +
                        "ORDER BY e.entry_date ASC, e.posting_seq ASC LIMIT :limit",
                ).param("tenant", TenantContext.require())
                .param("from", from)
                .param("to", to)
                .param("limit", limit)
        if (after != null) statement = statement.param("afterDate", after.first).param("afterSeq", after.second)
        return statement.query { row, _ -> row.toBookEntry() to row.getInt("line_count") }.list()
    }

    /**
     * The entries with a line [filter] keeps (BR-FIN-016): the matching lines by keyset on `(entry_date, posting_seq)`, which a line
     * carries from its entry, one row per entry, then those entries' own columns. Its line count is the entry's, an upper bound of the
     * matching lines the page will show.
     */
    private fun filteredEntriesPage(
        from: LocalDate,
        to: LocalDate,
        after: Pair<LocalDate, Long>?,
        limit: Int,
        filter: DimensionFilter,
    ): List<Pair<BookEntry, Int>> {
        val keyset = if (after == null) "" else "AND l.entry_date >= :afterDate AND (l.entry_date, l.posting_seq) > (:afterDate, :afterSeq)"
        var statement =
            filter.bind(
                jdbc
                    .sql(
                        "SELECT e.id, e.number, e.type, e.entry_date, e.concept, e.status, e.reference, e.reversal_of, e.total, " +
                            "e.line_count FROM (SELECT DISTINCT l.entry_id, l.entry_date, l.posting_seq FROM journal_entry_line l " +
                            "WHERE l.tenant_id = :tenant AND l.entry_date BETWEEN :from AND :to $keyset${filter.conditions()} " +
                            "ORDER BY l.entry_date ASC, l.posting_seq ASC, l.entry_id ASC LIMIT :limit) m " +
                            "JOIN journal_entry e ON e.tenant_id = :tenant AND e.id = m.entry_id " +
                            "ORDER BY e.entry_date ASC, e.posting_seq ASC",
                    ).param("tenant", TenantContext.require())
                    .param("from", from)
                    .param("to", to)
                    .param("limit", limit),
            )
        if (after != null) statement = statement.param("afterDate", after.first).param("afterSeq", after.second)
        return statement.query { row, _ -> row.toBookEntry() to row.getInt("line_count") }.list()
    }

    private fun java.sql.ResultSet.toBookEntry() =
        BookEntry(
            id = getObject("id", UUID::class.java),
            number = getString("number"),
            type = getString("type"),
            date = getObject("entry_date", LocalDate::class.java),
            concept = getString("concept"),
            status = getString("status"),
            reference = getString("reference"),
            reversalOf = getObject("reversal_of", UUID::class.java),
            total = getLong("total"),
            lines = emptyList(),
        )

    /** The debit and the credit of the lines [filter] keeps in the range: they need not be equal (BR-FIN-016). */
    private fun filteredTotals(
        from: LocalDate,
        to: LocalDate,
        filter: DimensionFilter,
    ): DebitCredit =
        filter
            .bind(
                jdbc
                    .sql(
                        "SELECT coalesce(sum(l.debit), 0)::bigint AS debit, coalesce(sum(l.credit), 0)::bigint AS credit " +
                            "FROM journal_entry_line l WHERE l.tenant_id = :tenant AND l.entry_date BETWEEN :from AND :to" +
                            filter.conditions(),
                    ).param("tenant", TenantContext.require())
                    .param("from", from)
                    .param("to", to),
            ).query { row, _ -> DebitCredit(row.getLong("debit"), row.getLong("credit")) }
            .single()

    /**
     * Every line of the range for the CSV of UC-FIN-002, or `FIN_EXPORT_TOO_LARGE` (E2). With a [filter] only the lines it keeps
     * (BR-FIN-016), counted against the limit.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun journalBookLines(
        from: LocalDate,
        to: LocalDate,
        filter: DimensionFilter = DimensionFilter.NONE,
    ): List<JournalCsvLine> {
        data.requireExists(filter)
        // Bounded: every entry has at least two lines, so reading past half the limit in entries already proves the range is over it.
        // The inner LIMIT has no order on purpose: under the limit it reads every row, over it any rows give the same verdict.
        // A filtered range counts its matching lines, one by one.
        val count =
            if (filter.isEmpty) {
                jdbc
                    .sql(
                        "SELECT coalesce(sum(line_count), 0) FROM (SELECT line_count FROM journal_entry " +
                            "WHERE tenant_id = :tenant AND entry_date BETWEEN :from AND :to LIMIT :limit) AS counted",
                    ).param("tenant", TenantContext.require())
                    .param("from", from)
                    .param("to", to)
                    .param("limit", csvMaxLines / 2 + 1)
                    .query(Long::class.java)
                    .single()
            } else {
                filter
                    .bind(
                        jdbc
                            .sql(
                                "SELECT count(*) FROM (SELECT 1 FROM journal_entry_line l WHERE l.tenant_id = :tenant " +
                                    "AND l.entry_date BETWEEN :from AND :to${filter.conditions()} LIMIT :limit) AS counted",
                            ).param("tenant", TenantContext.require())
                            .param("from", from)
                            .param("to", to)
                            .param("limit", csvMaxLines + 1),
                    ).query(Long::class.java)
                    .single()
            }
        refuseOver(count)
        return filter
            .bind(
                jdbc
                    .sql(
                        "SELECT e.number, e.entry_date, e.concept, e.reference, e.status, " +
                            "l.line_no, a.code, a.name, l.description, l.debit, l.credit " +
                            "FROM journal_entry e " +
                            "JOIN journal_entry_line l ON l.tenant_id = e.tenant_id AND l.entry_id = e.id " +
                            "JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id " +
                            "WHERE e.tenant_id = :tenant AND e.entry_date BETWEEN :from AND :to${filter.conditions()} " +
                            "ORDER BY e.entry_date ASC, e.posting_seq ASC, l.line_no ASC",
                    ).param("tenant", TenantContext.require())
                    .param("from", from)
                    .param("to", to),
            ).query { row, _ ->
                JournalCsvLine(
                    number = row.getString("number"),
                    date = row.getObject("entry_date", LocalDate::class.java),
                    concept = row.getString("concept"),
                    reference = row.getString("reference"),
                    status = row.getString("status"),
                    line =
                        BookLine(
                            row.getInt("line_no"),
                            row.getString("code"),
                            row.getString("name"),
                            row.getString("description"),
                            row.getLong("debit"),
                            row.getLong("credit"),
                        ),
                )
            }.list()
    }

    /**
     * UC-FIN-003: the opening of the account at [from], [size] of its lines after [cursor] with the balance after each, and the totals
     * of the range. [size] null reads the whole range, for the CSV, refusing more than the export allows.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun generalLedger(
        accountId: UUID,
        from: LocalDate,
        to: LocalDate,
        cursor: String?,
        size: Int?,
        filter: DimensionFilter = DimensionFilter.NONE,
    ): GeneralLedgerResponse {
        val account = data.account(accountId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) // E1
        data.requireExists(filter)
        if (size == null) refuseOver(lineCount(accountId, from, to, filter))
        // With a filter "Saldo anterior" and the totals are those of the matching lines (BR-FIN-016), read from the journal.
        val opening = if (filter.isEmpty) opening(account, from) else filteredOpening(account, from, filter)
        val totals = if (filter.isEmpty) rangeTotals(accountId, from, to) else journalTotals(accountId, from, to, filter)
        // The cursor carries the balance after its row, so a page never sums the lines before it; it is bound to the account, range
        // and filter.
        val scope = "general-ledger|$accountId|$from|$to|${filter.scope()}"
        val after =
            cursor?.let { Cursor.decode(it, scope, KEY_PARTS) }?.let { (date, number, line, balance) ->
                Key(parseDate(date), number, line.toIntOrNull() ?: throw Cursor.invalid(), balance.toLongOrNull() ?: throw Cursor.invalid())
            }
        // The whole order is on the line (its entry's posting order is copied onto it), so a later page is a range of one index.
        val keyset = if (after == null) "" else "AND (l.entry_date, l.posting_seq, l.line_no) > (:afterDate, :afterSeq, :afterLine)"
        var statement =
            filter.bind(
                jdbc
                    .sql(
                        "SELECT l.entry_id, l.entry_number, l.entry_date, l.line_no, coalesce(l.description, e.concept) AS description, " +
                            "l.debit, l.credit, br.code AS branch_code, br.name AS branch_name, " +
                            "bl.code AS line_code, bl.name AS line_name " +
                            "FROM journal_entry_line l JOIN journal_entry e ON e.tenant_id = l.tenant_id AND e.id = l.entry_id " +
                            "LEFT JOIN branch br ON br.tenant_id = l.tenant_id AND br.id = l.branch_id " +
                            "LEFT JOIN business_line bl ON bl.tenant_id = l.tenant_id AND bl.id = l.business_line_id " +
                            "WHERE l.tenant_id = :tenant AND l.account_id = :account AND l.entry_date BETWEEN :from AND :to " +
                            "$keyset${filter.conditions()} " +
                            "ORDER BY l.entry_date ASC, l.posting_seq ASC, l.line_no ASC" + if (size == null) "" else " LIMIT :limit",
                    ).param("tenant", TenantContext.require())
                    .param("account", accountId)
                    .param("from", from)
                    .param("to", to),
            )
        if (size != null) statement = statement.param("limit", size + 1)
        if (after != null) {
            statement =
                statement
                    .param("afterDate", after.date)
                    .param("afterSeq", postingOrder(after.date, after.number))
                    .param("afterLine", after.lineNo)
        }
        var balance = after?.balance ?: opening
        val fetched =
            statement
                .query { row, _ ->
                    LedgerLine(
                        entryId = row.getObject("entry_id", UUID::class.java),
                        number = row.getString("entry_number"),
                        date = row.getObject("entry_date", LocalDate::class.java),
                        lineNo = row.getInt("line_no"),
                        description = row.getString("description"),
                        debit = row.getLong("debit"),
                        credit = row.getLong("credit"),
                        balance = 0,
                        branch = row.ledgerDimension("branch_code", "branch_name"),
                        businessLine = row.ledgerDimension("line_code", "line_name"),
                    )
                }.list()
        val page = if (size == null) fetched else fetched.take(size)
        val items =
            page.map { line ->
                balance += line.debit - line.credit
                line.copy(balance = balance)
            }
        val hasNext = size != null && fetched.size > size
        return GeneralLedgerResponse(
            account = LedgerAccount(account.id, account.code, account.name, account.status),
            from = from,
            to = to,
            opening = opening,
            items = items,
            page =
                PageInfo(
                    size ?: items.size,
                    hasNext,
                    if (hasNext) {
                        items.last().let {
                            Cursor.encode(
                                scope,
                                it.date.toString(),
                                it.number,
                                it.lineNo.toString(),
                                it.balance.toString(),
                            )
                        }
                    } else {
                        null
                    },
                ),
            totals = LedgerTotals(totals.debit, totals.credit, opening + totals.debit - totals.credit),
            filtered = !filter.isEmpty,
        )
    }

    private class Key(
        val date: LocalDate,
        val number: String,
        val lineNo: Int,
        val balance: Long,
    )

    /**
     * The posting order of the entry a cursor names by [number] on [date], or `CURSOR_INVALID` when the tenant has no such entry
     * (a cursor is only decoded, not signed: one that names another entry starts the page there).
     */
    private fun postingOrder(
        date: LocalDate,
        number: String,
    ): Long =
        jdbc
            .sql("SELECT posting_seq FROM journal_entry WHERE tenant_id = :tenant AND number = :number AND entry_date = :date")
            .param("tenant", TenantContext.require())
            .param("number", number)
            .param("date", date)
            .query(Long::class.java)
            .optional()
            .orElseThrow { Cursor.invalid() }

    /**
     * The account's balance before [from] (BR-FIN-007): the stored balances of the periods before that month (for income, costs and
     * expenses only those of the same year), plus the account's lines of that month before the day.
     */
    private fun opening(
        account: AccountInfo,
        from: LocalDate,
    ): Long {
        val yearFilter = if (account.carriesAcrossYears) "p.year < :year OR " else ""
        val stored =
            jdbc
                .sql(
                    "SELECT coalesce(sum(b.debit + b.closing_debit - b.credit - b.closing_credit), 0) FROM account_period_balance b " +
                        "JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id " +
                        "WHERE b.tenant_id = :tenant AND b.account_id = :account AND ($yearFilter(p.year = :year AND p.month < :month))",
                ).param("tenant", TenantContext.require())
                .param("account", account.id)
                .param("year", from.year)
                .param("month", from.monthValue)
                .query(Long::class.java)
                .single()
        val monthStart = from.withDayOfMonth(1)
        if (monthStart == from) return stored
        val partial =
            jdbc
                .sql(
                    "SELECT coalesce(sum(debit - credit), 0) FROM journal_entry_line " +
                        "WHERE tenant_id = :tenant AND account_id = :account AND entry_date >= :start AND entry_date < :from",
                ).param("tenant", TenantContext.require())
                .param("account", account.id)
                .param("start", monthStart)
                .param("from", from)
                .query(Long::class.java)
                .single()
        return stored + partial
    }

    /**
     * Debits and credits of [from] to [to], of one account or (null) of every entry. The whole months inside the range come from the
     * stored balances (db/COUNTERS.md, C-001); only the days of a month cut by an end of the range are summed from the journal, so a
     * request reads at most two partial months whatever the range.
     */
    private fun rangeTotals(
        accountId: UUID?,
        from: LocalDate,
        to: LocalDate,
    ): DebitCredit {
        val wholeFrom = if (from.dayOfMonth == 1) from else from.withDayOfMonth(1).plusMonths(1)
        val wholeTo = if (to.dayOfMonth == to.lengthOfMonth()) to else to.withDayOfMonth(1).minusDays(1)
        if (wholeFrom.isAfter(wholeTo)) return journalTotals(accountId, from, to)
        var total = storedTotals(accountId, YearMonth.from(wholeFrom), YearMonth.from(wholeTo))
        if (from.isBefore(wholeFrom)) total += journalTotals(accountId, from, wholeFrom.minusDays(1))
        if (to.isAfter(wholeTo)) total += journalTotals(accountId, wholeTo.plusDays(1), to)
        return total
    }

    private operator fun DebitCredit.plus(other: DebitCredit) = DebitCredit(debit + other.debit, credit + other.credit)

    private fun storedTotals(
        accountId: UUID?,
        from: YearMonth,
        to: YearMonth,
    ): DebitCredit {
        var statement =
            jdbc
                .sql(
                    "SELECT coalesce(sum(b.debit + b.closing_debit), 0) AS debit, " +
                        "coalesce(sum(b.credit + b.closing_credit), 0) AS credit " +
                        "FROM account_period_balance b " +
                        "JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id " +
                        "WHERE b.tenant_id = :tenant " +
                        "AND (p.year, p.month) >= (:fromYear, :fromMonth) AND (p.year, p.month) <= (:toYear, :toMonth)" +
                        if (accountId == null) "" else " AND b.account_id = :account",
                ).param("tenant", TenantContext.require())
                .param("fromYear", from.year)
                .param("fromMonth", from.monthValue)
                .param("toYear", to.year)
                .param("toMonth", to.monthValue)
        if (accountId != null) statement = statement.param("account", accountId)
        return statement.query { row, _ -> DebitCredit(row.getLong("debit"), row.getLong("credit")) }.single()
    }

    /** Summed from the journal: an account's lines, or every entry's total (its debits, which equal its credits). */
    private fun journalTotals(
        accountId: UUID?,
        from: LocalDate,
        to: LocalDate,
        filter: DimensionFilter = DimensionFilter.NONE,
    ): DebitCredit {
        val sql =
            if (accountId == null) {
                "SELECT coalesce(sum(total), 0) AS debit, coalesce(sum(total), 0) AS credit FROM journal_entry " +
                    "WHERE tenant_id = :tenant AND entry_date BETWEEN :from AND :to"
            } else {
                "SELECT coalesce(sum(l.debit), 0) AS debit, coalesce(sum(l.credit), 0) AS credit FROM journal_entry_line l " +
                    "WHERE l.tenant_id = :tenant AND l.account_id = :account AND l.entry_date BETWEEN :from AND :to" +
                    filter.conditions()
            }
        var statement =
            filter.bind(
                jdbc
                    .sql(sql)
                    .param("tenant", TenantContext.require())
                    .param("from", from)
                    .param("to", to),
            )
        if (accountId != null) statement = statement.param("account", accountId)
        return statement.query { row, _ -> DebitCredit(row.getLong("debit"), row.getLong("credit")) }.single()
    }

    /**
     * The balance of [account] the day before [from] over the lines [filter] keeps (BR-FIN-016, "Saldo anterior" of a filtered book):
     * a balance-sheet account from its first line, an income, cost or expense account from the year's first day (BR-FIN-007).
     */
    private fun filteredOpening(
        account: AccountInfo,
        from: LocalDate,
        filter: DimensionFilter,
    ): Long {
        val start = if (account.carriesAcrossYears) LocalDate.of(1, 1, 1) else LocalDate.of(from.year, 1, 1)
        return filter
            .bind(
                jdbc
                    .sql(
                        "SELECT coalesce(sum(l.debit - l.credit), 0)::bigint FROM journal_entry_line l " +
                            "WHERE l.tenant_id = :tenant AND l.account_id = :account AND l.entry_date >= :start " +
                            "AND l.entry_date < :from${filter.conditions()}",
                    ).param("tenant", TenantContext.require())
                    .param("account", account.id)
                    .param("start", start)
                    .param("from", from),
            ).query(Long::class.java)
            .single()
    }

    private fun lineCount(
        accountId: UUID,
        from: LocalDate,
        to: LocalDate,
        filter: DimensionFilter = DimensionFilter.NONE,
    ): Long =
        filter
            .bind(
                jdbc
                    .sql(
                        // Counted only as far as the export's limit plus one (no order needed: any rows over the limit give the same
                        // verdict).
                        "SELECT count(*) FROM (SELECT 1 FROM journal_entry_line l " +
                            "WHERE l.tenant_id = :tenant AND l.account_id = :account AND l.entry_date BETWEEN :from AND :to" +
                            "${filter.conditions()} LIMIT :limit) AS counted",
                    ).param("tenant", TenantContext.require())
                    .param("account", accountId)
                    .param("from", from)
                    .param("to", to)
                    .param("limit", csvMaxLines + 1),
            ).query(Long::class.java)
            .single()

    /** The lines of [entries], only those [filter] keeps when it is not empty (BR-FIN-016). */
    private fun linesOf(
        entries: List<UUID>,
        filter: DimensionFilter,
    ): Map<UUID, List<BookLine>> {
        if (entries.isEmpty()) return emptyMap()
        return filter
            .bind(
                jdbc
                    .sql(
                        "SELECT l.entry_id, l.line_no, a.code, a.name, l.description, l.debit, l.credit FROM journal_entry_line l " +
                            "JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id " +
                            "WHERE l.tenant_id = :tenant AND l.entry_id = ANY(:entries)${filter.conditions()} " +
                            "ORDER BY l.entry_id, l.line_no",
                    ).param("tenant", TenantContext.require())
                    .param("entries", SqlArrayValue("uuid", *entries.toTypedArray())),
            ).query { row, _ ->
                row.getObject("entry_id", UUID::class.java) to
                    BookLine(
                        row.getInt("line_no"),
                        row.getString("code"),
                        row.getString("name"),
                        row.getString("description"),
                        row.getLong("debit"),
                        row.getLong("credit"),
                    )
            }.list()
            .groupBy({ it.first }, { it.second })
    }

    private fun refuseOver(lines: Long) {
        if (lines > csvMaxLines) throw ApiException(FinErrorCode.FIN_EXPORT_TOO_LARGE, mapOf("max" to csvMaxLines))
    }

    private fun parseDate(text: String): LocalDate = runCatching { LocalDate.parse(text) }.getOrElse { throw Cursor.invalid() }

    private companion object {
        const val KEY_PARTS = 4
    }
}
