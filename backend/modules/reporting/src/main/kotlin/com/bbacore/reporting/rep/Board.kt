package com.bbacore.reporting.rep

import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.reporting.fin.FinData
import com.bbacore.reporting.fin.RepPermissions
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth

@Schema(description = "A year's card of the board: UC-FIN-004's figures from `from` to `to`")
internal data class BoardYear(
    val year: Int,
    val from: LocalDate,
    @field:Schema(description = "December 31, or today for the current year") val to: LocalDate,
    @field:Schema(description = "Cents, NET_SALES") val netSales: Long,
    @field:Schema(description = "Cents, OTHER_INCOME") val otherIncome: Long,
    @field:Schema(description = "Cents, RESULT_BEFORE_TAX") val result: Long,
    val netMarginBp: Figure,
)

@Schema(description = "UC-REP-003's results and liquidity at the board's date")
internal data class BoardKpis(
    val results: ResultsTile,
    val liquidity: LiquidityTile,
)

@Schema(description = "UC-REP-005 (slice 18d, BR-REP-021): the tile \"Presupuesto de ventas netas\", net sales against net sales")
internal data class BoardBudget(
    @field:Schema(description = "The version in force's number; null without an approved version (A3)") val versionNumber: Int?,
    @field:Schema(description = "Cents, the year's budgeted net sales") val annual: Long?,
    @field:Schema(description = "Cents, January to `asOf`'s month, that month whole") val toDate: Long?,
    @field:Schema(description = "Cents, kpis.results.netSales: the year card's net sales") val actual: Long,
    @field:Schema(description = "Cents, actual - toDate") val variation: Long?,
    @field:Schema(description = "actual / annual in basis points, half away from zero; null when annual <= 0") val executionBp: Long?,
    @field:Schema(description = "Cents, the original version's annual; null when it is the version in force") val original: Long?,
)

@Schema(description = "UC-REP-005: the board view of a year")
internal data class BoardResponse(
    val year: Int,
    @field:Schema(description = "The date of `kpis` and of the current year's card: December 31, or today") val asOf: LocalDate,
    @field:Schema(description = "True while BR-FIN-004 and BR-REP-006 are Draft") val preliminary: Boolean,
    @field:Schema(description = "The opened years from 2026 to `year`, at most the last five, oldest first") val years: List<BoardYear>,
    @field:Schema(description = "UC-REP-002's answer for kind=regions over the year's whole months")
    val regions: ResultsByDimensionResponse,
    val kpis: BoardKpis,
    @field:Schema(description = "Slice 18d: null without budget.read (BR-REP-008)") val budget: BoardBudget?,
)

/**
 * UC-REP-005 (BR-REP-006, BR-REP-007, BR-REP-005): the year cards (a past year from the stored balances over January to December,
 * as UC-FIN-004; the current year to today, as UC-REP-003), UC-REP-002's regions over the year's whole months, and UC-REP-003's key
 * figures at the year's end or today. One snapshot.
 */
@Service
internal class BoardService(
    private val figures: KeyFigures,
    private val data: FinData,
    private val regions: ResultsByDimensionService,
    private val budgets: BudgetReads,
    private val jdbc: JdbcClient,
    private val clock: Clock,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun board(
        year: Int,
        withBudget: Boolean,
    ): BoardResponse {
        val today = BusinessDate.today(clock)
        val current = year == today.year
        val asOf = if (current) today else LocalDate.of(year, MONTHS, LAST_DAY)
        val at = figures.at(asOf)
        val kpis = figures.results(at)
        val years =
            openedYears(year).map { y ->
                val (results, to) =
                    if (y == today.year) {
                        // The current year's card is kpis' cut when Y is the current year; never reached otherwise (Y <= today).
                        kpis to today
                    } else {
                        figures.results(data.balances(y, 1, MONTHS), at.accounts, LocalDate.of(y, 1, 1)) to
                            LocalDate.of(y, MONTHS, LAST_DAY)
                    }
                BoardYear(
                    year = y,
                    from = LocalDate.of(y, 1, 1),
                    to = to,
                    netSales = results.tile.netSales,
                    otherIncome = results.otherIncome,
                    result = results.tile.result,
                    netMarginBp = results.tile.netMarginBp,
                )
            }
        val lastMonth = if (current) YearMonth.from(today) else YearMonth.of(year, MONTHS)
        return BoardResponse(
            year = year,
            asOf = asOf,
            preliminary = DashboardService.PRELIMINARY,
            years = years,
            regions = regions.results(DimensionKind.REGIONS, YearMonth.of(year, 1), lastMonth),
            kpis = BoardKpis(kpis.tile, figures.liquidity(at)),
            budget = if (withBudget) budget(year, asOf.monthValue, kpis.tile.netSales) else null,
        )
    }

    /** BR-REP-021: Y's budgeted net sales against [actual], the year card's, to [month] whole; read in the board's snapshot. */
    private fun budget(
        year: Int,
        month: Int,
        actual: Long,
    ): BoardBudget {
        val versions = budgets.approved(year)
        val inForce = versions.inForce ?: return BoardBudget(null, null, null, actual, null, null, null)
        val lines = budgets.lines(inForce)
        val annual = lines.netSales(1..MONTHS)
        val toDate = lines.netSales(1..month)
        return BoardBudget(
            versionNumber = inForce.number,
            annual = annual,
            toDate = toDate,
            actual = actual,
            variation = actual - toDate,
            executionBp = Threshold.basisPoints(actual, annual),
            original = versions.original?.let { budgets.lines(it).netSales(1..MONTHS) },
        )
    }

    /** The years the company has opened (it has periods, UC-PER-002) from 2026 to [year], the last [SHOWN_YEARS]. */
    private fun openedYears(year: Int): List<Int> =
        jdbc
            .sql(OPENED_YEARS_SQL)
            .param("tenant", TenantContext.require())
            .param("first", RepQuery.FIRST_DASHBOARD_DATE.year)
            .param("year", year)
            .query { rs, _ -> rs.getInt(1) }
            .list()
            .takeLast(SHOWN_YEARS)

    internal companion object {
        private const val MONTHS = 12
        private const val LAST_DAY = 31
        private const val SHOWN_YEARS = 5

        /** `accounting_period`'s unique `(tenant_id, year, month)`: twelve rows a year. */
        const val OPENED_YEARS_SQL =
            "SELECT DISTINCT year FROM accounting_period WHERE tenant_id = :tenant AND year BETWEEN :first AND :year ORDER BY year"
    }
}

/** UC-REP-005. */
@RestController
@Tag(name = "REP")
internal class BoardController(
    private val board: BoardService,
    private val clock: Clock,
) {
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/api/v1/reports/board", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getBoard", summary = "UC-REP-005: Board view of a year (\"Junta directiva\")")
    @Parameter(
        name = RepQuery.YEAR,
        `in` = ParameterIn.QUERY,
        description = "From 2026 to the current year; default the current year",
        schema = Schema(type = "integer"),
    )
    fun board(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): BoardResponse = board.board(RepQuery(request, RepQuery.YEAR).boardYear(clock), session.may(Part.BUDGET_FIGURES))
}
