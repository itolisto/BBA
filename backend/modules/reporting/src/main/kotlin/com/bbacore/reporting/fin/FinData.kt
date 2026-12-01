package com.bbacore.reporting.fin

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
) {
    /** The balance the account brings into the range (BR-FIN-007). */
    val opening: Sides get() = if (account.carriesAcrossYears) priorYears + yearBefore else yearBefore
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
            .sql("SELECT id, code, name, family, level FROM account WHERE tenant_id = :tenant ORDER BY code")
            .param("tenant", TenantContext.require())
            .query { row, _ -> row.toAccount() }
            .list()
            .associateBy { it.code }

    fun account(id: UUID): AccountInfo? =
        jdbc
            .sql("SELECT id, code, name, family, level FROM account WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { row, _ -> row.toAccount() }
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
                  coalesce(sum(b.credit) FILTER (WHERE p.year = :year AND p.month >= :from), 0) AS range_credit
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
                PostingBalance(
                    account = row.toAccount(),
                    priorYears = Sides(row.getLong("prior_debit"), row.getLong("prior_credit")),
                    yearBefore = Sides(row.getLong("before_debit"), row.getLong("before_credit")),
                    range = Sides(row.getLong("range_debit"), row.getLong("range_credit")),
                )
            }.list()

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
            .query { row, _ -> PostingBalance(row.toAccount(), Sides(), Sides(), Sides(row.getLong("debit"), row.getLong("credit"))) }
            .list()

    private fun ResultSet.toAccount() =
        AccountInfo(getObject("id", UUID::class.java), getString("code"), getString("name"), getString("family"), getInt("level"))

    internal companion object {
        /**
         * The lines of a month (`:year`, `:month`) dated `:first` to `:asOf`, by account: the accounts with a stored balance in that
         * month's period, each with one range of its lines (`journal_entry_line_account_book_idx`).
         */
        const val MONTH_LINES_SQL =
            "SELECT a.id, a.code, a.name, a.family, a.level, s.debit, s.credit " +
                "FROM account_period_balance b " +
                "JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id " +
                "JOIN account a ON a.tenant_id = b.tenant_id AND a.id = b.account_id " +
                "CROSS JOIN LATERAL (SELECT coalesce(sum(l.debit), 0)::bigint AS debit, coalesce(sum(l.credit), 0)::bigint AS credit " +
                "FROM journal_entry_line l WHERE l.tenant_id = b.tenant_id AND l.account_id = b.account_id " +
                "AND l.entry_date BETWEEN :first AND :asOf) s " +
                "WHERE b.tenant_id = :tenant AND p.year = :year AND p.month = :month " +
                "ORDER BY a.code"
    }
}
