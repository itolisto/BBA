package com.bbacore.reporting.fin

import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * One cell of the actual by dimension (BR-FIN-018): an account's journal lines of one month for one cost centre and one business
 * line, in cents. A line with no cost centre or no business line is the cell whose id is null; the web shows it "Sin asignar"
 * (BR-DIM-002). [debit] and [credit] are the operations, [closingDebit] and [closingCredit] the lines of a year-end closing entry and
 * of its void (BR-JRN-020), which every reader of operations leaves out (BR-FIN-015) and the caller adds or ignores as its figure needs.
 * The account's direction (debit less credit, or credit less debit) is the caller's (BR-REP-014).
 */
internal data class DimensionCell(
    val accountId: UUID,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val month: Int,
    val debit: Long,
    val credit: Long,
    val closingDebit: Long,
    val closingCredit: Long,
)

/**
 * What the budget's reader asks of the cells beyond the families and [DimensionFilter] (BR-FIN-016: a filter never selects the cell
 * with no value): one account, and "Sin asignar" of the cost centre or of the business line (BR-DIM-002). All of it is in the SQL,
 * so a request for one account reads the account's lines and not the year's.
 */
internal data class CellScope(
    val accountId: UUID? = null,
    val costCenterNone: Boolean = false,
    val businessLineNone: Boolean = false,
    val accountIds: Set<UUID>? = null,
) {
    fun conditions(line: String = "l"): String =
        buildString {
            if (accountId != null) append(" AND $line.account_id = :scopeAccount")
            if (accountIds != null) append(" AND $line.account_id = ANY(:scopeAccounts)")
            if (costCenterNone) append(" AND $line.cost_center_id IS NULL")
            if (businessLineNone) append(" AND $line.business_line_id IS NULL")
        }

    fun bind(statement: JdbcClient.StatementSpec): JdbcClient.StatementSpec =
        statement
            .let { if (accountId != null) it.param("scopeAccount", accountId) else it }
            .let { if (accountIds != null) it.param("scopeAccounts", SqlArrayValue("uuid", *accountIds.sorted().toTypedArray())) else it }

    companion object {
        val ALL = CellScope()
    }
}

/**
 * The actual by dimension (BR-FIN-018, ADR-0029): the journal lines of one fiscal year grouped by account, cost centre, business line
 * and month, posted and voided entries alike (BR-FIN-001). No balance is stored per dimension: the sums are the ones the balance
 * trigger and `account_period_balance_drift` make per account and period (`V20261212075100__jrn_year_close.sql`), so for every account
 * and month the cells add up to the stored `debit`, `credit`, `closing_debit` and `closing_credit`.
 *
 * It is the one reader of this shape: the budget's available figure and its execution report read it (T-BUD, slices B1 and B2). The
 * books' and statements' dimension filters (BR-FIN-016) read the same source, the journal lines, through [FinData], because they take
 * a region, a branch and any dates; they do not read this class.
 */
@Component
internal class DimensionActuals(
    private val jdbc: JdbcClient,
) {
    /**
     * The cells of [year] from month [fromMonth] to [toMonth] (1 to 12, in order), ordered by month, account, cost centre and business
     * line (a null value first, so the order is total). [families] keeps only the accounts of those families (`ASSET`, `LIABILITY`,
     * `EQUITY`, `INCOME`, `COST`, `EXPENSE`); null keeps every account. [filter] keeps the lines of one region, branch, cost centre or
     * business line (BR-FIN-016): it never selects the cell with no value of its dimension, so a caller that needs "Sin asignar" reads
     * the grid and picks it, or asks for it in [scope] with the one account. An account with no line in a month has no cell.
     *
     * The statement reads the year's period ids first and aggregates the lines by `period_id = ANY(...)` before it joins anything, so
     * the year is a filter on the line itself and not a hash join with `accounting_period` over every line of the tenant. Without the
     * parked `journal_entry_line_result_idx` that filter is still a sequential scan of the table (`UseCase-REP.md`, "Re-measured").
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun cells(
        year: Int,
        fromMonth: Int,
        toMonth: Int,
        families: Set<String>? = null,
        filter: DimensionFilter = DimensionFilter.NONE,
        scope: CellScope = CellScope.ALL,
    ): List<DimensionCell> {
        require(fromMonth in 1..MONTHS && toMonth in fromMonth..MONTHS) { "months of one year, in order" }
        val tenant = TenantContext.require()
        val periods =
            jdbc
                .sql(PERIODS_SQL)
                .param("tenant", tenant)
                .param("year", year)
                .param("from", fromMonth)
                .param("to", toMonth)
                .query { row, _ -> row.getObject("id", UUID::class.java) }
                .list()
        if (periods.isEmpty()) return emptyList()
        val familyCondition = if (families == null) "" else FAMILY_CONDITION
        var statement =
            jdbc
                .sql(CELLS_SQL.replace(FILTER_MARK, "$familyCondition${filter.conditions()}${scope.conditions()}"))
                .param("tenant", tenant)
                .param("periods", SqlArrayValue("uuid", *periods.toTypedArray()))
        if (families != null) statement = statement.param("families", SqlArrayValue("text", *families.sorted().toTypedArray()))
        statement = scope.bind(statement)
        // The grouping of a year (about 240 000 lines, 34 000 groups) spills a sort to disk at the default 4 MB and hashes in memory at
        // 16 MB (recorded in UseCase-REP.md, "Volume plan"); it is set for the statement and put back to the default after it, so a
        // caller that had set its own `work_mem` in the same transaction would lose it (none does).
        jdbc.sql("SET LOCAL work_mem = '$WORK_MEM'").update()
        val rows =
            filter
                .bind(statement)
                .query { row, _ ->
                    DimensionCell(
                        accountId = row.getObject("account_id", UUID::class.java),
                        costCenterId = row.getObject("cost_center_id", UUID::class.java),
                        businessLineId = row.getObject("business_line_id", UUID::class.java),
                        month = row.getInt("month"),
                        debit = row.getLong("debit"),
                        credit = row.getLong("credit"),
                        closingDebit = row.getLong("closing_debit"),
                        closingCredit = row.getLong("closing_credit"),
                    )
                }.list()
        jdbc.sql("SET LOCAL work_mem = DEFAULT").update()
        return rows
    }

    internal companion object {
        private const val MONTHS = 12
        private const val WORK_MEM = "16MB"
        private const val FILTER_MARK = "/*filter*/"

        /** The periods of the year inside the months asked: at most twelve rows through `accounting_period_tenant_month_uq`. */
        const val PERIODS_SQL =
            """
            SELECT p.id, p.month FROM accounting_period p
            WHERE p.tenant_id = :tenant AND p.year = :year AND p.month BETWEEN :from AND :to
            ORDER BY p.month
            """

        /** The families, by a semi-join of the accounts so the lines of the others are dropped before the grouping. */
        private const val FAMILY_CONDITION =
            " AND l.account_id IN (SELECT a.id FROM account a WHERE a.tenant_id = :tenant AND a.family = ANY(:families))"

        /**
         * One statement over `journal_entry_line` for the period ids of [PERIODS_SQL] (`:periods`): the lines are grouped by period,
         * account, cost centre and business line first, and the month is joined to the groups. The line's period is the one the
         * balance trigger counts it in, so the cells equal `account_period_balance`. The group keys are unique, so the order is total.
         */
        const val CELLS_SQL =
            """
            SELECT g.account_id, g.cost_center_id, g.business_line_id, p.month, g.debit, g.credit, g.closing_debit, g.closing_credit
            FROM (
              SELECT l.period_id, l.account_id, l.cost_center_id, l.business_line_id,
                coalesce(sum(l.debit) FILTER (WHERE NOT l.closing), 0)::bigint AS debit,
                coalesce(sum(l.credit) FILTER (WHERE NOT l.closing), 0)::bigint AS credit,
                coalesce(sum(l.debit) FILTER (WHERE l.closing), 0)::bigint AS closing_debit,
                coalesce(sum(l.credit) FILTER (WHERE l.closing), 0)::bigint AS closing_credit
              FROM journal_entry_line l
              WHERE l.tenant_id = :tenant AND l.period_id = ANY(:periods) /*filter*/
              GROUP BY l.period_id, l.account_id, l.cost_center_id, l.business_line_id
            ) g
            JOIN accounting_period p ON p.tenant_id = :tenant AND p.id = g.period_id
            ORDER BY p.month, g.account_id, g.cost_center_id NULLS FIRST, g.business_line_id NULLS FIRST
            """
    }
}
