package com.bbacore.assets.ast

import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** An open month with the assets still waiting for its depreciation (UC-AST-008). */
internal data class WaitingMonth(
    val year: Int,
    val month: Int,
    val assets: Int,
)

/**
 * The one definition of "an asset waiting for month M" (BR-AST-009, BR-AST-010): an `ACTIVO` asset whose first month is at or before
 * M, with no live depreciation of M and a quota above zero (round half-up of cost × rate ÷ 12, capped at what remains: BR-AST-002).
 * A quota of zero (an asset of a few cents, or one fully depreciated) never waits, since the database refuses a line of zero. UC-AST-007
 * generates from it, UC-AST-008 counts it, and stage 5's close check (BR-AST-010, slice 13a's `PeriodCloseChecks`) asks it too.
 * Pending assets never wait (decision 6 of the 19 list). The SQL reads the asset as `a` and the month's first day from [monthStart],
 * an SQL expression (a bound parameter or a column).
 */
@Component
internal class DepreciationQueue(
    private val jdbc: JdbcClient,
) {
    /** How many assets wait for [month]. */
    fun count(month: YearMonth): Int =
        jdbc
            .sql("SELECT count(*) FROM fixed_asset a WHERE ${waiting(MONTH_START)}")
            .param("tenant", TenantContext.require())
            .param("monthStart", month.atDay(1))
            .query(Int::class.java)
            .single()

    /**
     * The open months at or before [through] where assets wait, oldest first (BR-AST-009: earlier waiting months first). A month whose
     * period is closed never waits (the 19 list's decision 7: its quota is lost) and one with no period is not open. The periods are
     * the ledger's `accounting_period`, read (a lower module's table, as the book reads `account`). A `FUTURE` month the calendar has
     * reached ([today], America/Guatemala) counts as open (slice 13b): it opens at its first posting or period check, or at night
     * (BR-PER-006), so its row may still say `FUTURE`.
     */
    fun waitingMonths(
        through: YearMonth,
        today: LocalDate,
    ): List<WaitingMonth> =
        jdbc
            .sql(
                "SELECT p.year, p.month, (SELECT count(*) FROM fixed_asset a WHERE ${waiting("p.starts_on")}) AS assets " +
                    "FROM accounting_period p WHERE p.tenant_id = :tenant AND p.starts_on <= :through " +
                    "AND (p.status = 'OPEN' OR (p.status = 'FUTURE' AND p.starts_on <= :today)) " +
                    "ORDER BY p.year, p.month",
            ).param("tenant", TenantContext.require())
            .param("through", through.atDay(1))
            .param("today", today)
            .query { rs, _ -> WaitingMonth(rs.getInt("year"), rs.getInt("month"), rs.getInt("assets")) }
            .list()
            .filter { it.assets > 0 }

    /**
     * BR-AST-018 (slice 19b, provisional): the first open month at or before [through] for which the asset [assetId] waits, as
     * (year, month), or null. An asset leaves (a write-off, a sale) only when none does. A `FUTURE` month (slice 13a) counts as open:
     * the current month may not be opened yet, and the leaving entry's own posting would open it undepreciated.
     */
    fun firstWaiting(
        assetId: UUID,
        through: YearMonth,
    ): Pair<Int, Int>? =
        jdbc
            .sql(
                "SELECT p.year, p.month FROM accounting_period p JOIN fixed_asset a ON a.tenant_id = p.tenant_id AND a.id = :asset " +
                    "WHERE p.tenant_id = :tenant AND p.status IN ('OPEN', 'FUTURE') AND p.starts_on <= :through " +
                    "AND ${waiting("p.starts_on")} ORDER BY p.year, p.month LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("asset", assetId)
            .param("through", through.atDay(1))
            .query { rs, _ -> rs.getInt("year") to rs.getInt("month") }
            .optional()
            .orElse(null)

    /**
     * BR-AST-019: the latest month, as (year, month), of a live run that skipped the asset [assetId] (`BAJA` or `VENDIDO`) and would
     * depreciate it once it is `ACTIVO` again: the run's month starts after the asset's disposal date and its period is `OPEN` (a month
     * closed since lost the asset's quota, as BR-AST-018 says of any closed month, so it holds nothing), the month is at or after the
     * asset's first month, the asset has no live line in it and its quota is above 0 (a fully depreciated asset is skipped for nothing).
     * Read under the depreciation's advisory lock and the asset's lock, with the asset's own status left out of the condition: it is the
     * status the void is about to change.
     */
    fun skippedRun(assetId: UUID): Pair<Int, Int>? =
        jdbc
            .sql(
                "SELECT r.year, r.month FROM depreciation_run r JOIN fixed_asset a ON a.tenant_id = r.tenant_id AND a.id = :asset " +
                    "JOIN accounting_period p ON p.tenant_id = r.tenant_id AND p.year = r.year AND p.month = r.month " +
                    "AND p.status = 'OPEN' " +
                    "WHERE r.tenant_id = :tenant AND r.status = 'CONTABILIZADA' AND make_date(r.year, r.month, 1) > a.disposed_on " +
                    "AND $FIRST_MONTH <= make_date(r.year, r.month, 1) " +
                    "AND NOT EXISTS (SELECT 1 FROM depreciation_line w WHERE w.tenant_id = a.tenant_id AND w.asset_id = a.id AND w.live " +
                    "AND w.year = r.year AND w.month = r.month) AND $QUOTA > 0 " +
                    "ORDER BY r.year DESC, r.month DESC, r.id DESC LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("asset", assetId)
            .query { rs, _ -> rs.getInt("year") to rs.getInt("month") }
            .optional()
            .orElse(null)

    companion object {
        /** The month an asset first depreciates: the month after the opening amount's, else its start month (BR-AST-008). */
        const val FIRST_MONTH = "coalesce((a.depreciated_through + interval '1 month')::date, a.start_month)"

        /** What its live depreciation adds to the opening amount. */
        const val LIVE =
            "coalesce((SELECT sum(l.amount) FROM depreciation_line l WHERE l.tenant_id = a.tenant_id AND l.asset_id = a.id AND l.live), 0)"

        /** BR-AST-002: the month's quota, capped at what remains (the database's `depreciation_line_guard` computes the same). */
        const val QUOTA = "least((a.cost * a.rate_bp + 60000) / 120000, a.cost - a.opening_accumulated - $LIVE)"

        /** A month's first day bound as `:monthStart`. */
        const val MONTH_START = "CAST(:monthStart AS date)"

        /** The condition, the tenant bound as `:tenant`. */
        fun waiting(monthStart: String): String =
            "a.tenant_id = :tenant AND a.status = 'ACTIVO' AND $FIRST_MONTH <= $monthStart " +
                "AND NOT EXISTS (SELECT 1 FROM depreciation_line w WHERE w.tenant_id = a.tenant_id AND w.asset_id = a.id AND w.live " +
                "AND w.year = extract(year FROM $monthStart)::int AND w.month = extract(month FROM $monthStart)::int) " +
                "AND $QUOTA > 0"
    }
}
