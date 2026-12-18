package com.bbacore.reporting.rep

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.reporting.fin.DimensionActuals
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Clock

/** One cell an approval changes: [before] is what the version in force carries (zeros for a cell it does not), [after] what it will. */
internal data class FloorCell(
    val cell: BudgetCell,
    val family: String,
    val creditSide: Boolean,
    val before: BudgetAmounts,
    val after: BudgetAmounts,
    val carried: Boolean,
)

/**
 * BR-REP-032 (V270 R-30, ADR-0029): at the approval of a segment or of a whole version, an open month of the current or a later
 * year that the approval lowers or newly sets may not go below what its cell has spent and committed (Real + Comprometido) at that
 * moment. Only the cells on the debit side have a floor (BR-REP-028 gives states to no other); a month whose period is closed is
 * BR-REP-018's, and a year before the current one loads freely. A posting after the approval may undercut the floor: the cell then
 * shows "Sobregirado". Comprometido is what the reservations count now ([BudgetCommitments], BR-REP-033), read once per check.
 */
@Component
internal class BudgetFloor(
    private val jdbc: JdbcClient,
    private val actuals: DimensionActuals,
    private val commitments: BudgetCommitments,
    private val clock: Clock,
) {
    /** `REP_BUDGET_BELOW_FLOOR` for the first [changes] month under its floor, in the cells' order then by month. */
    fun check(
        year: Int,
        changes: List<FloorCell>,
    ) {
        if (year < BusinessDate.today(clock).year) return
        val candidates = changes.filter { !it.creditSide && it.after.months != it.before.months }
        if (candidates.isEmpty()) return
        val closed = closedMonths(year)
        val spent = actuals.cells(year, 1, BudgetAmounts.MONTHS, candidates.map { it.family }.toSet())
        val real = HashMap<Pair<BudgetCell, Int>, Long>()
        spent.forEach { c ->
            val key = BudgetCell(c.accountId, c.costCenterId, c.businessLineId) to c.month
            real[key] = (real[key] ?: 0L) + (c.debit - c.credit)
        }
        val committed =
            commitments
                .committed(year, 1, BudgetAmounts.MONTHS, null, null)
                .associate { (it.cell to it.month) to it.amount }
        candidates.forEach { change ->
            for (month in 1..BudgetAmounts.MONTHS) {
                if (month in closed) continue
                val after = change.after.months[month - 1]
                val before = change.before.months[month - 1]
                if (after == before) continue
                // "Lowers or newly sets": a month the cell already carried at a lower amount is raised, not held.
                if (after > before && change.carried) continue
                val floor = (real[change.cell to month] ?: 0L) + (committed[change.cell to month] ?: 0L)
                if (after < floor) {
                    throw ApiException(
                        RepErrorCode.REP_BUDGET_BELOW_FLOOR,
                        mapOf(
                            "accountId" to change.cell.accountId.toString(),
                            "month" to month,
                            "amount" to after,
                            "floor" to floor,
                        ) +
                            listOfNotNull(
                                change.cell.costCenterId?.let { "costCenterId" to it.toString() },
                                change.cell.businessLineId?.let { "businessLineId" to it.toString() },
                            ),
                    )
                }
            }
        }
    }

    private fun closedMonths(year: Int): Set<Int> =
        jdbc
            .sql("SELECT month FROM accounting_period WHERE tenant_id = :tenant AND year = :year AND status = 'CLOSED' ORDER BY month")
            .param("tenant", TenantContext.require())
            .param("year", year)
            .query { rs, _ -> rs.getInt(1) }
            .list()
            .toSet()
}
