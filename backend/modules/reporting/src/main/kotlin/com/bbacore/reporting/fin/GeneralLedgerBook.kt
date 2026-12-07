package com.bbacore.reporting.fin

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.list.Cursor
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

// ---- answers (UseCase-FIN.md, UC-FIN-010) -------------------------------------------------------------------------

internal data class LedgerBookAccount(
    val id: UUID,
    val code: String,
    val name: String,
    /** `ACTIVE` or `INACTIVE`: an inactive account keeps its block (BR-FIN-011). */
    val status: String,
)

/** One account's block of the general ledger of many accounts. */
internal data class LedgerBlock(
    val account: LedgerBookAccount,
    /** True when the block goes on from the page before; its [opening] is then the balance carried ("saldo trasladado"). */
    val continued: Boolean,
    val opening: Long,
    val lines: List<LedgerLine>,
    /** The account's totals of the whole range and its closing balance; null while the block goes on in the next page. */
    val totals: LedgerTotals?,
)

internal data class GeneralLedgerBookResponse(
    val from: LocalDate,
    val to: LocalDate,
    val accountFrom: String?,
    val accountTo: String?,
    val items: List<LedgerBlock>,
    val page: PageInfo,
)

/**
 * UC-FIN-010: the general ledger of every posting account, or of a range of codes, through any dates of one fiscal year (BR-FIN-011).
 * Each page takes the accounts by code from its cursor and sizes itself by the stored line counts of the range's months (C-002, an
 * upper bound of an account's lines in the range), then reads the page's lines in one statement, one range of
 * `journal_entry_line_account_book_idx` per account, so no sort spans the year. UC-FIN-003 stays the ledger of one account.
 */
@Service
internal class GeneralLedgerBookService(
    private val jdbc: JdbcClient,
    private val data: FinData,
    @Value("\${bba.reports.csv-max-lines:50000}") private val csvMaxLines: Int,
) {
    /** One page of [size] lines at most after [cursor] (the controller checks the dates, the codes and the size). */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun page(
        from: LocalDate,
        to: LocalDate,
        accountFrom: String?,
        accountTo: String?,
        cursor: String?,
        size: Int,
    ): GeneralLedgerBookResponse {
        val accounts = accountsOf(from, to, accountFrom, accountTo)
        val scope = "general-ledger-book|$from|$to|${accountFrom ?: "-"}|${accountTo ?: "-"}"
        val after = cursor?.let { decode(it, scope) }
        val start =
            when {
                after == null -> 0
                after.finished -> accounts.indexOfFirst { it.account.code > after.code }.let { if (it < 0) accounts.size else it }
                else -> accounts.indexOfFirst { it.account.code == after.code }.takeIf { it >= 0 } ?: throw Cursor.invalid()
            }
        val counts = lineCounts(from, to)
        // The page's accounts: the first always, the others while their stored line counts fit what is left of [size].
        val picked = mutableListOf<Pick>()
        var left = size
        for (index in start until accounts.size) {
            val balance = accounts[index]
            val estimate = maxOf(1L, counts[balance.account.id] ?: 0L)
            if (picked.isNotEmpty() && estimate > left) break
            val key = if (index == start && after != null && !after.finished) after else null
            picked += Pick(balance, limit = left, key = key)
            left -= minOf(estimate, left.toLong()).toInt()
            if (left == 0) break
        }
        val lines = linesOf(picked, from, to)
        val statuses = statusesOf(picked.map { it.balance.account.id })
        val blocks = mutableListOf<LedgerBlock>()
        var cutKey: Key? = null
        for (pick in picked) {
            val fetched = lines[pick.balance.account.id].orEmpty()
            val cut = fetched.size > pick.limit
            val shown = if (cut) fetched.take(pick.limit) else fetched
            val block = block(pick, shown, cut, statuses)
            blocks += block
            if (cut) {
                cutKey = block.lines.last().let { Key(pick.balance.account.code, false, it.date, it.number, it.lineNo, it.balance) }
                break
            }
        }
        val last = picked.lastOrNull()
        val more = cutKey != null || (last != null && start + picked.size < accounts.size)
        val next =
            when {
                !more -> null
                cutKey != null -> encode(scope, cutKey)
                else -> encode(scope, Key(last!!.balance.account.code, true, null, null, null, null))
            }
        return GeneralLedgerBookResponse(from, to, accountFrom, accountTo, blocks, PageInfo(size, more, next))
    }

    /** Every block of the range whole, for the CSV, refusing more lines than the export allows (E2). */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun all(
        from: LocalDate,
        to: LocalDate,
        accountFrom: String?,
        accountTo: String?,
    ): List<LedgerBlock> {
        val accounts = accountsOf(from, to, accountFrom, accountTo)
        refuseOver(accounts.map { it.account.id }, from, to)
        val picked = accounts.map { Pick(it, limit = Int.MAX_VALUE - 1, key = null) }
        val lines = linesOf(picked, from, to)
        val statuses = statusesOf(picked.map { it.balance.account.id })
        return picked.map { block(it, lines[it.balance.account.id].orEmpty(), cut = false, statuses = statuses) }
    }

    /**
     * The posting accounts of the codes with an opening other than zero or a line in the range, by code (BR-FIN-011): a line has
     * exactly one side above zero, so an account with lines has movements.
     */
    private fun accountsOf(
        from: LocalDate,
        to: LocalDate,
        accountFrom: String?,
        accountTo: String?,
    ): List<PostingBalance> =
        data
            .balancesBetween(from, to)
            .filter { inCodes(it.account.code, accountFrom, accountTo) }
            .filter { it.opening.net != 0L || it.range.debit != 0L || it.range.credit != 0L }
            .sortedBy { it.account.code }

    private fun block(
        pick: Pick,
        lines: List<LedgerLine>,
        cut: Boolean,
        statuses: Map<UUID, String>,
    ): LedgerBlock {
        val balance = pick.balance
        val opening = balance.opening.net
        var running = pick.key?.balance ?: opening
        val shown =
            lines.map {
                running += it.debit - it.credit
                it.copy(balance = running)
            }
        val account = balance.account
        return LedgerBlock(
            account = LedgerBookAccount(account.id, account.code, account.name, statuses.getValue(account.id)),
            continued = pick.key != null,
            opening = pick.key?.balance ?: opening,
            lines = shown,
            totals = if (cut) null else LedgerTotals(balance.range.debit, balance.range.credit, opening + balance.range.net),
        )
    }

    /** Each account's stored line count of the range's months (C-002): an upper bound of its lines in the range. */
    private fun lineCounts(
        from: LocalDate,
        to: LocalDate,
    ): Map<UUID, Long> =
        jdbc
            .sql(LINE_COUNTS_SQL)
            .param("tenant", TenantContext.require())
            .param("year", from.year)
            .param("fromMonth", from.monthValue)
            .param("toMonth", to.monthValue)
            .query { row, _ -> row.getObject("account_id", UUID::class.java) to row.getLong("lines") }
            .list()
            .toMap()

    /** The lines of the picked accounts, each from its key and at most its limit plus one, in one statement ([LINES_SQL]). */
    private fun linesOf(
        picked: List<Pick>,
        from: LocalDate,
        to: LocalDate,
    ): Map<UUID, List<LedgerLine>> {
        if (picked.isEmpty()) return emptyMap()
        // An account read from its start begins after (the day before `from`, 0, 0): every line of the range is after it.
        val keys = picked.map { pick -> pick.key?.let { it to postingOrder(it.date!!, it.number!!) } }
        return jdbc
            .sql(LINES_SQL)
            .param("tenant", TenantContext.require())
            .param("from", from)
            .param("to", to)
            .param("accounts", SqlArrayValue("uuid", *picked.map { it.balance.account.id }.toTypedArray()))
            .param("limits", SqlArrayValue("int4", *picked.map { it.limit + 1 }.toTypedArray()))
            .param(
                "afterDates",
                SqlArrayValue("text", *keys.map { (it?.first?.date ?: from.minusDays(1)).toString() }.toTypedArray()),
            ).param("afterSeqs", SqlArrayValue("int8", *keys.map { it?.second ?: 0L }.toTypedArray()))
            .param("afterLines", SqlArrayValue("int4", *keys.map { it?.first?.lineNo ?: 0 }.toTypedArray()))
            .query { row, _ ->
                row.getObject("account_id", UUID::class.java) to
                    LedgerLine(
                        entryId = row.getObject("entry_id", UUID::class.java),
                        number = row.getString("entry_number"),
                        date = row.getObject("entry_date", LocalDate::class.java),
                        lineNo = row.getInt("line_no"),
                        description = row.getString("description"),
                        debit = row.getLong("debit"),
                        credit = row.getLong("credit"),
                        balance = 0,
                    )
            }.list()
            .groupBy({ it.first }, { it.second })
    }

    private fun statusesOf(ids: List<UUID>): Map<UUID, String> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT id, status FROM account WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { row, _ -> row.getObject("id", UUID::class.java) to row.getString("status") }
            .list()
            .toMap()
    }

    /** The posting order of the entry a cursor names, or `CURSOR_INVALID` when the tenant has none (as UC-FIN-003's cursor). */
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

    private fun refuseOver(
        accounts: List<UUID>,
        from: LocalDate,
        to: LocalDate,
    ) {
        if (accounts.isEmpty()) return
        val lines =
            jdbc
                .sql(COUNT_SQL)
                .param("tenant", TenantContext.require())
                .param("accounts", SqlArrayValue("uuid", *accounts.toTypedArray()))
                .param("from", from)
                .param("to", to)
                .param("limit", csvMaxLines + 1)
                .query(Long::class.java)
                .single()
        if (lines > csvMaxLines) throw ApiException(FinErrorCode.FIN_EXPORT_TOO_LARGE, mapOf("max" to csvMaxLines))
    }

    private class Pick(
        val balance: PostingBalance,
        /** The most lines this account may show on the page; one more is read to know whether it goes on. */
        val limit: Int,
        /** Where a continued account goes on: its last line shown and the balance after it. */
        val key: Key?,
    )

    /** The cursor: the last block's code, whether it finished, and for an unfinished one its last line and the balance after it. */
    private class Key(
        val code: String,
        val finished: Boolean,
        val date: LocalDate?,
        val number: String?,
        val lineNo: Int?,
        val balance: Long?,
    )

    private fun encode(
        scope: String,
        key: Key,
    ): String =
        Cursor.encode(
            scope,
            key.code,
            if (key.finished) FINISHED else GOES_ON,
            key.date?.toString() ?: NONE,
            key.number ?: NONE,
            key.lineNo?.toString() ?: NONE,
            key.balance?.toString() ?: NONE,
        )

    private fun decode(
        cursor: String,
        scope: String,
    ): Key {
        val (code, state, date, number, line, balance) = Cursor.decode(cursor, scope, KEY_PARTS)
        if (!CODE.matches(code)) throw Cursor.invalid()
        return when (state) {
            FINISHED -> Key(code, true, null, null, null, null)
            GOES_ON ->
                Key(
                    code,
                    false,
                    runCatching { LocalDate.parse(date) }.getOrElse { throw Cursor.invalid() },
                    number.takeIf { it != NONE } ?: throw Cursor.invalid(),
                    line.toIntOrNull() ?: throw Cursor.invalid(),
                    balance.toLongOrNull() ?: throw Cursor.invalid(),
                )
            else -> throw Cursor.invalid()
        }
    }

    private operator fun <T> List<T>.component6(): T = this[5]

    companion object {
        /** In the range of codes (BR-FIN-011): from [accountFrom], up to [accountTo] or under it when it is a grouping code. */
        fun inCodes(
            code: String,
            accountFrom: String?,
            accountTo: String?,
        ): Boolean = (accountFrom == null || code >= accountFrom) && (accountTo == null || code <= accountTo || code.startsWith(accountTo))

        private const val KEY_PARTS = 6
        private const val FINISHED = "1"
        private const val GOES_ON = "0"
        private const val NONE = "-"
        private val CODE = Regex("^[0-9]{1,9}$")

        /**
         * The CSV's lines counted only as far as the export's limit plus one (no order needed: any rows over the limit give the same
         * verdict).
         */
        const val COUNT_SQL =
            "SELECT count(*) FROM (SELECT 1 FROM journal_entry_line WHERE tenant_id = :tenant AND account_id = ANY(:accounts) " +
                "AND entry_date BETWEEN :from AND :to LIMIT :limit) AS counted"

        /** The stored line counts of the range's months by account (C-002, `account_period_balance`'s primary key). */
        const val LINE_COUNTS_SQL =
            "SELECT b.account_id, sum(b.line_count)::bigint AS lines FROM account_period_balance b " +
                "JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id " +
                "WHERE b.tenant_id = :tenant AND p.year = :year AND p.month BETWEEN :fromMonth AND :toMonth " +
                "GROUP BY b.account_id ORDER BY b.account_id"

        /**
         * The page's lines: for each account (in the page's order), its lines of the range after its key, at most its limit, by one
         * range of `journal_entry_line_account_book_idx` (`LATERAL ... LIMIT`), which holds the whole order.
         */
        const val LINES_SQL =
            "SELECT k.account_id, x.entry_id, x.entry_number, x.entry_date, x.line_no, x.description, x.debit, x.credit " +
                "FROM unnest(:accounts, :limits, CAST(:afterDates AS date[]), :afterSeqs, :afterLines) WITH ORDINALITY " +
                "AS k(account_id, lim, after_date, after_seq, after_line, ord) " +
                "CROSS JOIN LATERAL (SELECT l.entry_id, l.entry_number, l.entry_date, l.posting_seq, l.line_no, " +
                "coalesce(l.description, e.concept) AS description, l.debit, l.credit " +
                "FROM journal_entry_line l JOIN journal_entry e ON e.tenant_id = l.tenant_id AND e.id = l.entry_id " +
                "WHERE l.tenant_id = :tenant AND l.account_id = k.account_id AND l.entry_date BETWEEN :from AND :to " +
                "AND (l.entry_date, l.posting_seq, l.line_no) > (k.after_date, k.after_seq, k.after_line) " +
                "ORDER BY l.entry_date, l.posting_seq, l.line_no LIMIT k.lim) x " +
                "ORDER BY k.ord, x.entry_date, x.posting_seq, x.line_no"
    }
}
