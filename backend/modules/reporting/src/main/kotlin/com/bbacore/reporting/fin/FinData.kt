package com.bbacore.reporting.fin

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

internal data class AccountInfo(
    val id: UUID,
    val code: String,
    val name: String,
    val family: String,
    val level: Int,
    /** `ACTIVE` or `INACTIVE` (BR-COA-009): read only by [FinData.accountsByCode] and [FinData.account], the lookups that name a row. */
    val status: String = "ACTIVE",
) {
    /** Assets, liabilities and equity carry their balance across years; income, costs and expenses open each year at zero (BR-FIN-007). */
    val carriesAcrossYears: Boolean get() = family in BALANCE_SHEET_FAMILIES

    private companion object {
        val BALANCE_SHEET_FAMILIES = setOf("ASSET", "LIABILITY", "EQUITY")
    }
}

/** Debits and credits, in cents. */
internal data class Sides(
    val debit: Long = 0,
    val credit: Long = 0,
) {
    /** Debit less credit: positive is a debtor balance. */
    val net: Long get() = debit - credit

    operator fun plus(other: Sides) = Sides(debit + other.debit, credit + other.credit)
}

/** What one posting account holds around a range of months of one year. */
internal class PostingBalance(
    val account: AccountInfo,
    /** Everything in the years before the range's year. */
    val priorYears: Sides,
    /** The range's year, the months before the range. */
    val yearBefore: Sides,
    /** The months of the range. */
    val range: Sides,
    /**
     * The same three parts for the lines of a year-end closing entry (BR-JRN-020, `journal_entry_line.closing`), which the three
     * above leave out: they keep meaning the year's operations, so the income statement and every result reader are unchanged by a
     * closing (BR-FIN-015). The balance sheet, the equity statement, the opening and closing balances of the trial balance and the
     * general ledger read [withClosing].
     */
    val priorClosing: Sides = Sides(),
    val yearBeforeClosing: Sides = Sides(),
    val rangeClosing: Sides = Sides(),
) {
    /** The balance the account brings into the range (BR-FIN-007). */
    val opening: Sides get() = if (account.carriesAcrossYears) priorYears + yearBefore else yearBefore

    /**
     * The operations only, the closing lines dropped (BR-FIN-015 revised, slice F1-2): what every reader of a dimension filter uses.
     * A closing entry zeroes each result account by dimension but puts the net on the year result account in a line with no
     * dimension, which a filter never matches, so counting the closing under a filter would lose the closed years' result; the
     * years before open by computation instead (BR-FIN-007).
     */
    fun operationsOnly(): PostingBalance = PostingBalance(account, priorYears, yearBefore, range)

    /** These parts with the closing lines counted in, and none apart. */
    fun withClosing(): PostingBalance =
        PostingBalance(account, priorYears + priorClosing, yearBefore + yearBeforeClosing, range + rangeClosing)

    /**
     * The parts before the range with the closing lines counted in, the range itself the operations, its closing lines kept apart in
     * [rangeClosing]: what the equity statement and the trial balance's opening, movement and closing entry read.
     */
    fun withClosingBefore(): PostingBalance =
        PostingBalance(account, priorYears + priorClosing, yearBefore + yearBeforeClosing, range, rangeClosing = rangeClosing)
}

/**
 * The reads of the reports. This module owns no table: it reads the ledger's with its own SQL, in the read-only transaction of the
 * request, bound to the session's tenant (RLS) and naming the tenant in every condition (`backend/CLAUDE.md`, "Writing an endpoint").
 */
@Repository
internal class FinData(
    private val jdbc: JdbcClient,
) {
    /** Every account of the tenant by its code: the names of the rows a report rolls up to. */
    fun accountsByCode(): Map<String, AccountInfo> =
        jdbc
            .sql("SELECT id, code, name, family, level, status FROM account WHERE tenant_id = :tenant ORDER BY code")
            .param("tenant", TenantContext.require())
            .query { row, _ -> row.toAccount().copy(status = row.getString("status")) }
            .list()
            .associateBy { it.code }

    /** Every posting account of the tenant, in any status, by code: what `accounts=ALL` adds to the books (UC-FIN-001, UC-FIN-010). */
    fun postingAccounts(): List<AccountInfo> =
        jdbc
            .sql("SELECT id, code, name, family, level, status FROM account WHERE tenant_id = :tenant AND role = 'POSTING' ORDER BY code")
            .param("tenant", TenantContext.require())
            .query { row, _ -> row.toAccount().copy(status = row.getString("status")) }
            .list()

    fun account(id: UUID): AccountInfo? =
        jdbc
            .sql("SELECT id, code, name, family, level, status FROM account WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { row, _ -> row.toAccount().copy(status = row.getString("status")) }
            .optional()
            .orElse(null)

    /**
     * The stored balances (db/COUNTERS.md, C-001) of every posting account that has any, split into the years before [year], the
     * months of [year] before [fromMonth], and the months [fromMonth] to [toMonth]. One read serves the trial balance and the three
     * statements: a few hundred rows per year of the tenant.
     */
    fun balances(
        year: Int,
        fromMonth: Int,
        toMonth: Int,
    ): List<PostingBalance> =
        jdbc
            .sql(
                """
                SELECT a.id, a.code, a.name, a.family, a.level,
                  coalesce(sum(b.debit) FILTER (WHERE p.year < :year), 0) AS prior_debit,
                  coalesce(sum(b.credit) FILTER (WHERE p.year < :year), 0) AS prior_credit,
                  coalesce(sum(b.debit) FILTER (WHERE p.year = :year AND p.month < :from), 0) AS before_debit,
                  coalesce(sum(b.credit) FILTER (WHERE p.year = :year AND p.month < :from), 0) AS before_credit,
                  coalesce(sum(b.debit) FILTER (WHERE p.year = :year AND p.month >= :from), 0) AS range_debit,
                  coalesce(sum(b.credit) FILTER (WHERE p.year = :year AND p.month >= :from), 0) AS range_credit,
                  coalesce(sum(b.closing_debit) FILTER (WHERE p.year < :year), 0) AS prior_closing_debit,
                  coalesce(sum(b.closing_credit) FILTER (WHERE p.year < :year), 0) AS prior_closing_credit,
                  coalesce(sum(b.closing_debit) FILTER (WHERE p.year = :year AND p.month < :from), 0) AS before_closing_debit,
                  coalesce(sum(b.closing_credit) FILTER (WHERE p.year = :year AND p.month < :from), 0) AS before_closing_credit,
                  coalesce(sum(b.closing_debit) FILTER (WHERE p.year = :year AND p.month >= :from), 0) AS range_closing_debit,
                  coalesce(sum(b.closing_credit) FILTER (WHERE p.year = :year AND p.month >= :from), 0) AS range_closing_credit
                FROM account_period_balance b
                JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id
                JOIN account a ON a.tenant_id = b.tenant_id AND a.id = b.account_id
                WHERE b.tenant_id = :tenant AND (p.year < :year OR (p.year = :year AND p.month <= :to))
                GROUP BY a.id, a.code, a.name, a.family, a.level
                ORDER BY a.code
                """.trimIndent(),
            ).param("tenant", TenantContext.require())
            .param("year", year)
            .param("from", fromMonth)
            .param("to", toMonth)
            .query { row, _ ->
                row.toBalance()
            }.list()

    /**
     * BR-FIN-016: the ids of [filter] are values of this company's dimensions (another company's id answers 404, ADR-0004). An
     * inactive value is accepted: a book keeps the history of a value that was closed since.
     */
    fun requireExists(filter: DimensionFilter) {
        listOf(
            "region" to filter.regionId,
            "branch" to filter.branchId,
            "cost_center" to filter.costCenterId,
            "business_line" to filter.businessLineId,
        ).forEach { (table, id) ->
            if (id == null) return@forEach
            val found =
                jdbc
                    .sql("SELECT EXISTS (SELECT 1 FROM $table WHERE tenant_id = :tenant AND id = :id)")
                    .param("tenant", TenantContext.require())
                    .param("id", id)
                    .query(Boolean::class.java)
                    .single()
            if (!found) throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        }
    }

    /**
     * [balances] over the months [fromMonth] to [toMonth] of [year] for the lines [filter] keeps (BR-FIN-016): with a filter the
     * journal lines are read (no stored balance exists per dimension), the same three parts. An empty filter is [balances].
     */
    fun balances(
        year: Int,
        fromMonth: Int,
        toMonth: Int,
        filter: DimensionFilter,
    ): List<PostingBalance> {
        if (filter.isEmpty) return balances(year, fromMonth, toMonth)
        val first = YearMonth.of(year, fromMonth).atDay(1)
        return filteredBalances(first, YearMonth.of(year, toMonth).atEndOfMonth(), filter)
    }

    /** [balancesBetween] for the lines [filter] keeps (BR-FIN-016); an empty filter is [balancesBetween]. */
    fun balancesBetween(
        from: LocalDate,
        to: LocalDate,
        filter: DimensionFilter,
    ): List<PostingBalance> {
        require(from.year == to.year && !from.isAfter(to)) { "dates of one fiscal year, in order" }
        if (filter.isEmpty) return balancesBetween(from, to)
        return filteredBalances(from, to, filter)
    }

    /** [FILTERED_BALANCES_SQL] split at the year's first day, [from] and [to]. */
    private fun filteredBalances(
        from: LocalDate,
        to: LocalDate,
        filter: DimensionFilter,
    ): List<PostingBalance> =
        filter
            .bind(
                jdbc
                    .sql(FILTERED_BALANCES_SQL.replace(FILTER_MARK, filter.conditions()))
                    .param("tenant", TenantContext.require())
                    .param("yearStart", LocalDate.of(from.year, 1, 1))
                    .param("from", from)
                    .param("to", to),
            ).query { row, _ ->
                row.toBalance()
            }.list()

    /**
     * Each month's stored balances (C-001) of [year] from [fromMonth] to [toMonth], by month, in one statement ([MONTHS_OF_YEAR_SQL]):
     * every posting account with a stored balance in that month, its [PostingBalance.range] the month's debits and credits and its
     * earlier parts zero. A month is what [balances] gives over that month alone for the income statement's accounts, whose year
     * opens at zero (BR-FIN-007), without reading the years before (slice 18d, the db-reviewer's W1): the budget against the actual
     * (UC-REP-016) and the monthly results (UC-REP-007) cut each month with `StatementService.income`, which reads only the range. A
     * month with no stored balance is absent from the map.
     */
    fun monthsOfYear(
        year: Int,
        fromMonth: Int,
        toMonth: Int,
    ): Map<Int, List<PostingBalance>> =
        jdbc
            .sql(MONTHS_OF_YEAR_SQL)
            .param("tenant", TenantContext.require())
            .param("year", year)
            .param("from", fromMonth)
            .param("to", toMonth)
            .query { row, _ ->
                row.getInt("month") to
                    PostingBalance(row.toAccount(), Sides(), Sides(), Sides(row.getLong("debit"), row.getLong("credit")))
            }.list()
            .groupBy({ it.first }, { it.second })

    /**
     * The balances at the end of the day [asOf] (slice 11a-2: the dashboards' key figures, UC-REP-003 and UC-REP-005; UseCase-REP.md,
     * "Entities"), split as [balances] splits them for the range January to [asOf]: [PostingBalance.priorYears] the years before
     * [asOf]'s, [PostingBalance.range] January 1 to [asOf]. The stored balances (C-001) of the whole months before [asOf]'s month,
     * plus, unless [asOf] is the last day of its month (then that month's stored balance), the lines of [asOf]'s month dated on or
     * before it, posted and voided alike (BR-FIN-001). The lines are read only for the accounts with a stored balance in that
     * month (every line updates one), one range of dates per account through `journal_entry_line_account_book_idx`
     * ([MONTH_LINES_SQL]). So the statements at a month's end and these figures are the same sums.
     */
    fun balancesAt(asOf: LocalDate): List<PostingBalance> {
        val month = YearMonth.from(asOf)
        if (asOf == month.atEndOfMonth()) return balances(asOf.year, 1, asOf.monthValue)
        val whole = balances(asOf.year, 1, asOf.monthValue - 1).associateBy { it.account.id }
        val lines = monthLines(asOf).associateBy { it.account.id }
        return (whole.keys + lines.keys)
            .map { id ->
                val stored = whole[id]
                val line = lines[id]
                PostingBalance(
                    account = stored?.account ?: checkNotNull(line).account,
                    priorYears = stored?.priorYears ?: Sides(),
                    yearBefore = stored?.yearBefore ?: Sides(),
                    range = (stored?.range ?: Sides()) + (line?.range ?: Sides()),
                    priorClosing = stored?.priorClosing ?: Sides(),
                    yearBeforeClosing = stored?.yearBeforeClosing ?: Sides(),
                    rangeClosing = (stored?.rangeClosing ?: Sides()) + (line?.rangeClosing ?: Sides()),
                )
            }.sortedBy { it.account.code }
    }

    /**
     * The lines of [asOf]'s month dated from its first day to [asOf], by account ([MONTH_LINES_SQL]), as [PostingBalance]s whose
     * [PostingBalance.range] is those lines and whose earlier parts are zero: the part of [balancesAt] after the whole months, and
     * the cut month of the monthly results (UC-REP-007).
     */
    fun monthLines(asOf: LocalDate): List<PostingBalance> =
        jdbc
            .sql(MONTH_LINES_SQL)
            .param("tenant", TenantContext.require())
            .param("year", asOf.year)
            .param("month", asOf.monthValue)
            .param("first", YearMonth.from(asOf).atDay(1))
            .param("asOf", asOf)
            .query { row, _ ->
                PostingBalance(
                    row.toAccount(),
                    Sides(),
                    Sides(),
                    Sides(row.getLong("debit"), row.getLong("credit")),
                    rangeClosing = Sides(row.getLong("closing_debit"), row.getLong("closing_credit")),
                )
            }.list()

    /**
     * Slice 18a: every posting account with a stored balance up to [to]'s month, split as [balances] splits them, around any two
     * dates of one fiscal year ([from] ≤ [to], the caller checks): [PostingBalance.priorYears] the years before, [PostingBalance.yearBefore]
     * the year up to the day before [from], [PostingBalance.range] [from] to [to]. The whole months come from the stored balances
     * (C-001); a month cut by [from] or [to] (at most two) from its lines, one range of `journal_entry_line_account_book_idx` per
     * account with a stored balance in that month ([CUT_MONTH_LINES_SQL]), the lines before [from] going to the opening. From a first
     * day to a last day it reads no line and equals [balances]. The trial balance (UC-FIN-001) and the general ledger of many accounts
     * (UC-FIN-010) read it; the year reset comes only from [PostingBalance.opening].
     */
    fun balancesBetween(
        from: LocalDate,
        to: LocalDate,
    ): List<PostingBalance> {
        require(from.year == to.year && !from.isAfter(to)) { "dates of one fiscal year, in order" }
        val fromMonth = YearMonth.from(from)
        val toMonth = YearMonth.from(to)
        val wholeFrom = if (from.dayOfMonth == 1) fromMonth.monthValue else fromMonth.monthValue + 1
        val wholeTo = if (to == toMonth.atEndOfMonth()) toMonth.monthValue else toMonth.monthValue - 1
        val stored =
            jdbc
                .sql(BALANCES_BETWEEN_SQL)
                .param("tenant", TenantContext.require())
                .param("year", from.year)
                .param("from", fromMonth.monthValue)
                .param("to", toMonth.monthValue)
                .param("wholeFrom", wholeFrom)
                .param("wholeTo", wholeTo)
                .query { row, _ ->
                    row.toBalance()
                }.list()
        val cut = listOfNotNull(fromMonth.takeIf { wholeFrom != it.monthValue }, toMonth.takeIf { wholeTo != it.monthValue }).distinct()
        if (cut.isEmpty()) return stored
        val parts = stored.associateBy { it.account.id }.toMutableMap()
        for (month in cut) {
            jdbc
                .sql(CUT_MONTH_LINES_SQL)
                .param("tenant", TenantContext.require())
                .param("year", month.year)
                .param("month", month.monthValue)
                .param("first", month.atDay(1))
                .param("last", minOf(month.atEndOfMonth(), to))
                .param("from", from)
                .query { row, _ ->
                    PostingBalance(
                        account = row.toAccount(),
                        priorYears = Sides(),
                        yearBefore = Sides(row.getLong("before_debit"), row.getLong("before_credit")),
                        range = Sides(row.getLong("range_debit"), row.getLong("range_credit")),
                        yearBeforeClosing = Sides(row.getLong("before_closing_debit"), row.getLong("before_closing_credit")),
                        rangeClosing = Sides(row.getLong("range_closing_debit"), row.getLong("range_closing_credit")),
                    )
                }.list()
                .forEach { lines ->
                    val known = parts[lines.account.id]
                    parts[lines.account.id] =
                        if (known == null) {
                            lines
                        } else {
                            PostingBalance(
                                known.account,
                                known.priorYears,
                                known.yearBefore + lines.yearBefore,
                                known.range + lines.range,
                                known.priorClosing,
                                known.yearBeforeClosing + lines.yearBeforeClosing,
                                known.rangeClosing + lines.rangeClosing,
                            )
                        }
                }
        }
        return parts.values.sortedBy { it.account.code }
    }

    /**
     * Whether any journal line, in any state, was posted in the periods from [from] (null: the first) to [to], read from the stored
     * line counts (C-002), never from the amounts: an entry and its void net to zero and are still data (BR-FIN-010).
     */
    fun hasLines(
        from: YearMonth?,
        to: YearMonth,
    ): Boolean =
        jdbc
            .sql(HAS_LINES_SQL)
            .param("tenant", TenantContext.require())
            .param("fromYear", from?.year ?: 1)
            .param("fromMonth", from?.monthValue ?: 1)
            .param("toYear", to.year)
            .param("toMonth", to.monthValue)
            .query(Boolean::class.java)
            .single()

    /** A row of the three-part balance statements ([balances], [balancesBetween], the filtered read): the parts and the closing lines'. */
    private fun ResultSet.toBalance() =
        PostingBalance(
            account = toAccount(),
            priorYears = Sides(getLong("prior_debit"), getLong("prior_credit")),
            yearBefore = Sides(getLong("before_debit"), getLong("before_credit")),
            range = Sides(getLong("range_debit"), getLong("range_credit")),
            priorClosing = Sides(getLong("prior_closing_debit"), getLong("prior_closing_credit")),
            yearBeforeClosing = Sides(getLong("before_closing_debit"), getLong("before_closing_credit")),
            rangeClosing = Sides(getLong("range_closing_debit"), getLong("range_closing_credit")),
        )

    private fun ResultSet.toAccount() =
        AccountInfo(getObject("id", UUID::class.java), getString("code"), getString("name"), getString("family"), getInt("level"))

    internal companion object {
        /**
         * The lines of a month (`:year`, `:month`) dated `:first` to `:asOf`, by account: the accounts with a stored balance in that
         * month's period, each with one range of its lines (`journal_entry_line_account_book_idx`).
         */
        const val MONTH_LINES_SQL =
            "SELECT a.id, a.code, a.name, a.family, a.level, s.debit, s.credit, s.closing_debit, s.closing_credit " +
                "FROM account_period_balance b " +
                "JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id " +
                "JOIN account a ON a.tenant_id = b.tenant_id AND a.id = b.account_id " +
                "CROSS JOIN LATERAL (SELECT coalesce(sum(l.debit) FILTER (WHERE NOT l.closing), 0)::bigint AS debit, " +
                "coalesce(sum(l.credit) FILTER (WHERE NOT l.closing), 0)::bigint AS credit, " +
                "coalesce(sum(l.debit) FILTER (WHERE l.closing), 0)::bigint AS closing_debit, " +
                "coalesce(sum(l.credit) FILTER (WHERE l.closing), 0)::bigint AS closing_credit " +
                "FROM journal_entry_line l WHERE l.tenant_id = b.tenant_id AND l.account_id = b.account_id " +
                "AND l.entry_date BETWEEN :first AND :asOf) s " +
                "WHERE b.tenant_id = :tenant AND p.year = :year AND p.month = :month " +
                "ORDER BY a.code"

        /**
         * [monthsOfYear]: the year's periods of the months through `accounting_period`'s unique `(tenant_id, year, month)`, each one's
         * stored balances through `account_period_balance`'s primary key `(tenant_id, period_id, account_id)` (one row per account and
         * period, so no sum is needed), the account by its primary key. Ordered by month, then code, then id (unique).
         */
        const val MONTHS_OF_YEAR_SQL =
            "SELECT p.month, a.id, a.code, a.name, a.family, a.level, b.debit, b.credit " +
                "FROM accounting_period p " +
                "JOIN account_period_balance b ON b.tenant_id = p.tenant_id AND b.period_id = p.id " +
                "JOIN account a ON a.tenant_id = b.tenant_id AND a.id = b.account_id " +
                "WHERE p.tenant_id = :tenant AND p.year = :year AND p.month BETWEEN :from AND :to " +
                "ORDER BY p.month, a.code, a.id"

        /** The stored part of [balancesBetween]: the years before, the year's months before `:from`, its whole months of the range. */
        const val BALANCES_BETWEEN_SQL =
            """
            SELECT a.id, a.code, a.name, a.family, a.level,
              coalesce(sum(b.debit) FILTER (WHERE p.year < :year), 0) AS prior_debit,
              coalesce(sum(b.credit) FILTER (WHERE p.year < :year), 0) AS prior_credit,
              coalesce(sum(b.debit) FILTER (WHERE p.year = :year AND p.month < :from), 0) AS before_debit,
              coalesce(sum(b.credit) FILTER (WHERE p.year = :year AND p.month < :from), 0) AS before_credit,
              coalesce(sum(b.debit) FILTER (WHERE p.year = :year AND p.month BETWEEN :wholeFrom AND :wholeTo), 0) AS range_debit,
              coalesce(sum(b.credit) FILTER (WHERE p.year = :year AND p.month BETWEEN :wholeFrom AND :wholeTo), 0) AS range_credit,
              coalesce(sum(b.closing_debit) FILTER (WHERE p.year < :year), 0) AS prior_closing_debit,
              coalesce(sum(b.closing_credit) FILTER (WHERE p.year < :year), 0) AS prior_closing_credit,
              coalesce(sum(b.closing_debit) FILTER (WHERE p.year = :year AND p.month < :from), 0) AS before_closing_debit,
              coalesce(sum(b.closing_credit) FILTER (WHERE p.year = :year AND p.month < :from), 0) AS before_closing_credit,
              coalesce(sum(b.closing_debit) FILTER (WHERE p.year = :year AND p.month BETWEEN :wholeFrom AND :wholeTo), 0)
                AS range_closing_debit,
              coalesce(sum(b.closing_credit) FILTER (WHERE p.year = :year AND p.month BETWEEN :wholeFrom AND :wholeTo), 0)
                AS range_closing_credit
            FROM account_period_balance b
            JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id
            JOIN account a ON a.tenant_id = b.tenant_id AND a.id = b.account_id
            WHERE b.tenant_id = :tenant AND (p.year < :year OR (p.year = :year AND p.month <= :to))
            GROUP BY a.id, a.code, a.name, a.family, a.level
            ORDER BY a.code
            """

        private const val FILTER_MARK = "/*filter*/"

        /**
         * The lines the filter keeps, by account, split into the years before (`:yearStart`), the year's days before `:from` and the
         * days `:from` to `:to` (BR-FIN-016, slice 18g): `journal_entry_line`'s dimension indexes lead with `tenant_id`.
         */
        const val FILTERED_BALANCES_SQL =
            """
            SELECT a.id, a.code, a.name, a.family, a.level,
              coalesce(sum(l.debit) FILTER (WHERE l.entry_date < :yearStart AND NOT l.closing), 0)::bigint AS prior_debit,
              coalesce(sum(l.credit) FILTER (WHERE l.entry_date < :yearStart AND NOT l.closing), 0)::bigint AS prior_credit,
              coalesce(sum(l.debit) FILTER (WHERE l.entry_date >= :yearStart AND l.entry_date < :from AND NOT l.closing), 0)::bigint
                AS before_debit,
              coalesce(sum(l.credit) FILTER (WHERE l.entry_date >= :yearStart AND l.entry_date < :from AND NOT l.closing), 0)::bigint
                AS before_credit,
              coalesce(sum(l.debit) FILTER (WHERE l.entry_date >= :from AND NOT l.closing), 0)::bigint AS range_debit,
              coalesce(sum(l.credit) FILTER (WHERE l.entry_date >= :from AND NOT l.closing), 0)::bigint AS range_credit,
              coalesce(sum(l.debit) FILTER (WHERE l.entry_date < :yearStart AND l.closing), 0)::bigint AS prior_closing_debit,
              coalesce(sum(l.credit) FILTER (WHERE l.entry_date < :yearStart AND l.closing), 0)::bigint AS prior_closing_credit,
              coalesce(sum(l.debit) FILTER (WHERE l.entry_date >= :yearStart AND l.entry_date < :from AND l.closing), 0)::bigint
                AS before_closing_debit,
              coalesce(sum(l.credit) FILTER (WHERE l.entry_date >= :yearStart AND l.entry_date < :from AND l.closing), 0)::bigint
                AS before_closing_credit,
              coalesce(sum(l.debit) FILTER (WHERE l.entry_date >= :from AND l.closing), 0)::bigint AS range_closing_debit,
              coalesce(sum(l.credit) FILTER (WHERE l.entry_date >= :from AND l.closing), 0)::bigint AS range_closing_credit
            FROM journal_entry_line l
            JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id
            WHERE l.tenant_id = :tenant AND l.entry_date <= :to /*filter*/
            GROUP BY a.id, a.code, a.name, a.family, a.level
            ORDER BY a.code
            """

        /** [hasLines]: any period from `(:fromYear, :fromMonth)` to `(:toYear, :toMonth)` with a line counted (C-002). */
        const val HAS_LINES_SQL =
            "SELECT EXISTS (SELECT 1 FROM account_period_balance b " +
                "JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id " +
                "WHERE b.tenant_id = :tenant AND b.line_count > 0 " +
                "AND (p.year, p.month) >= (:fromYear, :fromMonth) AND (p.year, p.month) <= (:toYear, :toMonth))"

        /**
         * [MONTH_LINES_SQL] widened to a window (slice 18a, [balancesBetween]): the lines of a month (`:year`, `:month`) dated `:first`
         * to `:last`, by account, split by `FILTER` into those before `:from` and those from it.
         */
        const val CUT_MONTH_LINES_SQL =
            "SELECT a.id, a.code, a.name, a.family, a.level, s.before_debit, s.before_credit, s.range_debit, s.range_credit, " +
                "s.before_closing_debit, s.before_closing_credit, s.range_closing_debit, s.range_closing_credit " +
                "FROM account_period_balance b " +
                "JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id " +
                "JOIN account a ON a.tenant_id = b.tenant_id AND a.id = b.account_id " +
                "CROSS JOIN LATERAL (SELECT " +
                "coalesce(sum(l.debit) FILTER (WHERE l.entry_date < :from AND NOT l.closing), 0)::bigint AS before_debit, " +
                "coalesce(sum(l.credit) FILTER (WHERE l.entry_date < :from AND NOT l.closing), 0)::bigint AS before_credit, " +
                "coalesce(sum(l.debit) FILTER (WHERE l.entry_date >= :from AND NOT l.closing), 0)::bigint AS range_debit, " +
                "coalesce(sum(l.credit) FILTER (WHERE l.entry_date >= :from AND NOT l.closing), 0)::bigint AS range_credit, " +
                "coalesce(sum(l.debit) FILTER (WHERE l.entry_date < :from AND l.closing), 0)::bigint AS before_closing_debit, " +
                "coalesce(sum(l.credit) FILTER (WHERE l.entry_date < :from AND l.closing), 0)::bigint AS before_closing_credit, " +
                "coalesce(sum(l.debit) FILTER (WHERE l.entry_date >= :from AND l.closing), 0)::bigint AS range_closing_debit, " +
                "coalesce(sum(l.credit) FILTER (WHERE l.entry_date >= :from AND l.closing), 0)::bigint AS range_closing_credit " +
                "FROM journal_entry_line l WHERE l.tenant_id = b.tenant_id AND l.account_id = b.account_id " +
                "AND l.entry_date BETWEEN :first AND :last) s " +
                "WHERE b.tenant_id = :tenant AND p.year = :year AND p.month = :month " +
                "ORDER BY a.code"
    }
}
