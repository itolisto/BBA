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

@Schema(
    description = "A year's card of the board (\"Comparativo por ejercicio\"): UC-FIN-004's figures over the board's window of that year",
)
internal data class BoardYear(
    val year: Int,
    @field:Schema(description = "January 1, or the first day of the month chosen") val from: LocalDate,
    @field:Schema(description = "The window's last day: a past year's whole, the current year's cut at today") val to: LocalDate,
    @field:Schema(description = "Cents, NET_SALES") val netSales: Long,
    @field:Schema(description = "Cents, OPERATING_RESULT") val operatingResult: Long,
    @field:Schema(description = "Operating result x 10 000 / net sales; `level` always null (BR-REP-007)") val operatingMarginBp: Figure,
)

@Schema(
    description =
        "UC-REP-005 (slice 18d, BR-REP-021): the tile \"Presupuesto de ventas netas\", net sales against net sales, over the board's " +
            "range: the year's budget for the whole year, the month's alone for a month chosen (V231 `board` L28904)",
)
internal data class BoardBudget(
    @field:Schema(description = "The version in force's number; null without an approved version (A3)") val versionNumber: Int?,
    @field:Schema(description = "Cents, the year's budgeted net sales, or the month's alone with a month chosen") val annual: Long?,
    @field:Schema(description = "Cents, January to the range's last month, that month whole; the month's alone with a month chosen")
    val toDate: Long?,
    @field:Schema(description = "Cents, results.netSales: the range's net sales") val actual: Long,
    @field:Schema(description = "Cents, actual - toDate") val variation: Long?,
    @field:Schema(description = "actual / annual in basis points, half away from zero; null when annual <= 0") val executionBp: Long?,
    @field:Schema(description = "Cents, the original version's annual (the month's, with one chosen); null when it is the one in force")
    val original: Long?,
)

@Schema(description = "UC-REP-005: \"Junta directiva\" over a board's range (BR-REP-024)")
internal data class BoardResponse(
    val year: Int,
    val month: Int?,
    val from: LocalDate,
    @field:Schema(description = "The range's end, cut at today") val to: LocalDate,
    @field:Schema(description = "True while BR-FIN-004 and BR-REP-006 are Draft") val preliminary: Boolean,
    @field:Schema(description = "UC-FIN-004's sections over the range, with the three margins; the operating margin has no level")
    val results: BoardResults,
    @field:Schema(description = "Slice 18d: null without budget.read (BR-REP-008)") val budget: BoardBudget?,
    @field:Schema(description = "The table by business line (BR-REP-023)") val byLine: ByLineTable,
    @field:Schema(description = "The opened years from 2026 to `year`, at most the last five, oldest first, each over the same window")
    val years: List<BoardYear>,
    @field:Schema(description = "UC-REP-002's answer for kind=regions over the range's whole months: net sales per region")
    val regions: ResultsByDimensionResponse,
)

/**
 * UC-REP-005 (BR-REP-005..007, BR-REP-024): the range's results and table by business line as UC-REP-008 reads them, the year
 * cards (each opened year's window: a past year's whole, the current year's cut at today; the month chosen of each), UC-REP-002's
 * regions over the range's whole months and, for `budget.read`, the budget against the net sales. One snapshot.
 */
@Service
internal class BoardService(
    private val figures: BoardFigures,
    private val matrix: BusinessLineMatrixService,
    private val regions: ResultsByDimensionService,
    private val budgets: BudgetReads,
    private val data: FinData,
    private val jdbc: JdbcClient,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun board(
        range: BoardRange,
        today: LocalDate,
        withBudget: Boolean,
    ): BoardResponse {
        val accounts = data.accountsByCode()
        val around = figures.around(range, accounts)
        val results = figures.results(around)
        val years =
            openedYears(range.year).map { y ->
                if (y == range.year) {
                    year(y, range, results)
                } else {
                    val window = BoardRange.of(y, range.month, today)
                    year(y, window, figures.results(figures.around(window, accounts)))
                }
            }
        val firstMonth = range.month ?: 1
        val lastMonth = range.month ?: range.to.monthValue
        return BoardResponse(
            year = range.year,
            month = range.month,
            from = range.from,
            to = range.to,
            preliminary = DashboardService.PRELIMINARY,
            results = results,
            budget = if (withBudget) budget(range, results.netSales) else null,
            byLine = matrix.byLine(range),
            years = years,
            regions = regions.results(DimensionKind.REGIONS, YearMonth.of(range.year, firstMonth), YearMonth.of(range.year, lastMonth)),
        )
    }

    private fun year(
        year: Int,
        window: BoardRange,
        results: BoardResults,
    ) = BoardYear(
        year = year,
        from = window.from,
        to = window.to,
        netSales = results.netSales,
        operatingResult = results.operatingResult,
        operatingMarginBp = results.operatingMarginBp,
    )

    /**
     * BR-REP-021: the budgeted net sales of the range's year against [actual], the range's net sales; read in the board's snapshot.
     * For the whole year, `annual` is the year's and `toDate` runs January to the range's last month whole; with a month chosen both
     * are that month's alone, so each side covers the same months (V231's card sums that month's rows, L28904; user, 2026-12-09).
     */
    private fun budget(
        range: BoardRange,
        actual: Long,
    ): BoardBudget {
        val versions = budgets.approved(range.year)
        val inForce = versions.inForce ?: return BoardBudget(null, null, null, actual, null, null, null)
        val lines = budgets.lines(inForce)
        val annualMonths = range.month?.let { it..it } ?: 1..MONTHS
        val toDateMonths = range.month?.let { it..it } ?: 1..range.to.monthValue
        val annual = lines.netSales(annualMonths)
        val toDate = lines.netSales(toDateMonths)
        return BoardBudget(
            versionNumber = inForce.number,
            annual = annual,
            toDate = toDate,
            actual = actual,
            variation = actual - toDate,
            executionBp = Threshold.basisPoints(actual, annual),
            original = versions.original?.let { budgets.originalLines(range.year).netSales(annualMonths) },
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
    @Operation(operationId = "getBoard", summary = "UC-REP-005: Board view (\"Junta directiva\")")
    @Parameter(name = RepQuery.YEAR, `in` = ParameterIn.QUERY, description = BOARD_YEAR_DOC, schema = Schema(type = "integer"))
    @Parameter(name = RepQuery.MONTH, `in` = ParameterIn.QUERY, description = BOARD_MONTH_DOC, schema = Schema(type = "integer"))
    fun board(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): BoardResponse {
        val today = BusinessDate.today(clock)
        val range = RepQuery(request, RepQuery.YEAR, RepQuery.MONTH).boardRange(today)
        return board.board(range, today, session.may(Part.BUDGET_FIGURES))
    }
}
