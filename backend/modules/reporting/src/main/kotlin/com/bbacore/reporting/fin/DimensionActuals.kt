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
 * The actual by dimension (BR-FIN-018, ADR-0029): the journal lines of one fiscal year grouped by account, cost centre, business line
 * and month, posted and voided entries alike (BR-FIN-001). No balance is stored per dimension: the sums are the ones the balance
 * trigger and `account_period_balance_drift` make per account and period (`V20261212075100__jrn_year_close.sql`), so for every account
 * and month the cells add up to the stored `debit`, `credit`, `closing_debit` and `closing_credit`.
 *
 * It is the one reader of this shape: the budget's available figure and its execution report read it (T-BUD, slice B1). The books'
 * and statements' dimension filters (BR-FIN-016) read the same source, the journal lines, through [FinData], because they take a
 * region, a branch and any dates; they do not read this class.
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
     * the grid and picks it. An account with no line in a month has no cell.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun cells(
        year: Int,
        fromMonth: Int,
        toMonth: Int,
        families: Set<String>? = null,
        filter: DimensionFilter = DimensionFilter.NONE,
    ): List<DimensionCell> {
        require(fromMonth in 1..MONTHS && toMonth in fromMonth..MONTHS) { "months of one year, in order" }
        val familyCondition = if (families == null) "" else " AND a.family = ANY(:families)"
        var statement =
            jdbc
                .sql(CELLS_SQL.replace(FILTER_MARK, "$familyCondition${filter.conditions()}"))
                .param("tenant", TenantContext.require())
                .param("year", year)
                .param("from", fromMonth)
                .param("to", toMonth)
        if (families != null) statement = statement.param("families", SqlArrayValue("text", *families.sorted().toTypedArray()))
        return filter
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
    }

    internal companion object {
        private const val MONTHS = 12
        private const val FILTER_MARK = "/*filter*/"

        /**
         * One statement over `journal_entry_line`, its period for the year and month and its account for the family. The line's
         * period is the one the balance trigger counts it in, so the cells equal `account_period_balance`. The group keys are unique,
         * so the order is total.
         */
        const val CELLS_SQL =
            """
            SELECT l.account_id, l.cost_center_id, l.business_line_id, p.month,
              coalesce(sum(l.debit) FILTER (WHERE NOT l.closing), 0)::bigint AS debit,
              coalesce(sum(l.credit) FILTER (WHERE NOT l.closing), 0)::bigint AS credit,
              coalesce(sum(l.debit) FILTER (WHERE l.closing), 0)::bigint AS closing_debit,
              coalesce(sum(l.credit) FILTER (WHERE l.closing), 0)::bigint AS closing_credit
            FROM journal_entry_line l
            JOIN accounting_period p ON p.tenant_id = l.tenant_id AND p.id = l.period_id
            JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id
            WHERE l.tenant_id = :tenant AND p.year = :year AND p.month BETWEEN :from AND :to /*filter*/
            GROUP BY l.account_id, l.cost_center_id, l.business_line_id, p.month
            ORDER BY p.month, l.account_id, l.cost_center_id NULLS FIRST, l.business_line_id NULLS FIRST
            """
    }
}
