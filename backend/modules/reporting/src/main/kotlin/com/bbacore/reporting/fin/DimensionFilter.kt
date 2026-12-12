package com.bbacore.reporting.fin

import org.springframework.jdbc.core.simple.JdbcClient
import java.sql.ResultSet
import java.util.UUID

/** The dimension value of a ledger line read from a LEFT JOIN: null when the line carries none (BR-FIN-016). */
internal fun ResultSet.ledgerDimension(
    code: String,
    name: String,
): LedgerDimension? = getString(code)?.let { LedgerDimension(it, getString(name)) }

/**
 * A book or statement by dimension (BR-FIN-016, slice 18g): the journal lines of one region, branch, cost centre and business line,
 * each optional and all of them together. A region keeps the lines of its branches (BR-ORG-001); a line with no value never matches a
 * filter. An empty filter is the unfiltered report, read from the stored balances as before.
 */
internal data class DimensionFilter(
    val regionId: UUID? = null,
    val branchId: UUID? = null,
    val costCenterId: UUID? = null,
    val businessLineId: UUID? = null,
) {
    val isEmpty: Boolean get() = regionId == null && branchId == null && costCenterId == null && businessLineId == null

    /**
     * The conditions of the filter on the journal line [line], each an `AND` with fixed text and bound ids (never a client value
     * in the SQL). A region goes through the line's branch.
     */
    fun conditions(line: String = "l"): String =
        buildString {
            if (regionId != null) {
                append(
                    " AND $line.branch_id IN (SELECT fb.id FROM branch fb WHERE fb.tenant_id = :tenant AND fb.region_id = :filterRegion)",
                )
            }
            if (branchId != null) append(" AND $line.branch_id = :filterBranch")
            if (costCenterId != null) append(" AND $line.cost_center_id = :filterCostCenter")
            if (businessLineId != null) append(" AND $line.business_line_id = :filterBusinessLine")
        }

    /** Binds the ids [conditions] names. */
    fun bind(statement: JdbcClient.StatementSpec): JdbcClient.StatementSpec {
        var bound = statement
        if (regionId != null) bound = bound.param("filterRegion", regionId)
        if (branchId != null) bound = bound.param("filterBranch", branchId)
        if (costCenterId != null) bound = bound.param("filterCostCenter", costCenterId)
        if (businessLineId != null) bound = bound.param("filterBusinessLine", businessLineId)
        return bound
    }

    /** The filter as the parts of a cursor's scope, so a cursor is bound to the filter it was made with. */
    fun scope(): String = "${regionId ?: "-"}|${branchId ?: "-"}|${costCenterId ?: "-"}|${businessLineId ?: "-"}"

    companion object {
        val NONE = DimensionFilter()
    }
}
