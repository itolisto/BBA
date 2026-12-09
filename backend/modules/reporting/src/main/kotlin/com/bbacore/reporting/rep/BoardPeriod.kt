package com.bbacore.reporting.rep

import com.bbacore.reporting.fin.AccountInfo
import com.bbacore.reporting.fin.FinData
import com.bbacore.reporting.fin.PostingBalance
import com.bbacore.reporting.fin.StatementService
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.YearMonth

/**
 * BR-REP-024, the boards' period (slice 18b): a fiscal [year] from 2026 and, optionally, one [month] of it. The results run from
 * [from] to [to]: January 1 to December 31, or the month, cut at today; every balance is taken at [to].
 */
internal data class BoardRange(
    val year: Int,
    val month: Int?,
    val from: LocalDate,
    val to: LocalDate,
) {
    companion object {
        /** The range of [year] and [month] cut at [today]; the caller has checked that it starts on or before [today]. */
        fun of(
            year: Int,
            month: Int?,
            today: LocalDate,
        ): BoardRange {
            val from = if (month == null) LocalDate.of(year, 1, 1) else YearMonth.of(year, month).atDay(1)
            val end = if (month == null) LocalDate.of(year, MONTHS, LAST_DAY) else YearMonth.of(year, month).atEndOfMonth()
            require(!from.isAfter(today)) { "a board's range starts on or before today ($from > $today)" }
            return BoardRange(year, month, from, minOf(end, today))
        }

        private const val MONTHS = 12
        private const val LAST_DAY = 31
    }
}

private val BOARD_INTEGER = Regex("^[0-9]{1,4}$")

/**
 * BR-REP-024 E1 of UC-REP-003, UC-REP-005, UC-REP-008, UC-REP-009 and UC-REP-018: `year`, an integer from 2026 to the current year
 * (the current one when absent), and `month`, an integer from 1 to 12 whose month starts on or before [today] (the whole year when
 * absent); `QUERY_PARAM_INVALID` naming the parameter otherwise.
 */
internal fun RepQuery.boardRange(today: LocalDate): BoardRange {
    val year =
        one(RepQuery.YEAR)?.let { text ->
            text.takeIf { BOARD_INTEGER.matches(it) }?.toIntOrNull() ?: throw RepQuery.invalid(RepQuery.YEAR)
        } ?: today.year
    if (year < RepQuery.FIRST_DASHBOARD_DATE.year || year > today.year) throw RepQuery.invalid(RepQuery.YEAR)
    val month =
        one(RepQuery.MONTH)?.let { text ->
            text
                .takeIf { BOARD_INTEGER.matches(it) }
                ?.toIntOrNull()
                ?.takeIf { it in 1..MONTHS_IN_YEAR }
                ?: throw RepQuery.invalid(RepQuery.MONTH)
        }
    if (month != null && YearMonth.of(year, month).atDay(1).isAfter(today)) throw RepQuery.invalid(RepQuery.MONTH)
    return BoardRange.of(year, month, today)
}

private const val MONTHS_IN_YEAR = 12

/** The OpenAPI descriptions of the boards' two parameters (BR-REP-024). */
internal const val BOARD_YEAR_DOC = "A fiscal year from 2026 to the current one; default the current year"
internal const val BOARD_MONTH_DOC = "1 to 12, a month starting on or before today; default the whole year"

@Schema(
    description =
        "The range's results (BR-REP-006 as revised 2026-12-08): UC-FIN-004's sections over the board's range, with the three margins; " +
            "the operating margin carries no level (BR-REP-007)",
)
internal data class BoardResults(
    @field:Schema(description = "Cents, NET_SALES") val netSales: Long,
    @field:Schema(description = "Cents, COST_OF_SALES") val costOfSales: Long,
    @field:Schema(description = "Cents, GROSS_PROFIT") val grossProfit: Long,
    @field:Schema(description = "Cents, OPERATING_EXPENSES") val operatingExpenses: Long,
    @field:Schema(description = "Cents, OPERATING_RESULT") val operatingResult: Long,
    @field:Schema(description = "Cents, RESULT_BEFORE_TAX") val result: Long,
    val grossMarginBp: Figure,
    @field:Schema(description = "Operating result x 10 000 / net sales; `level` always null (BR-REP-007)") val operatingMarginBp: Figure,
    val netMarginBp: Figure,
)

@Schema(description = "UC-REP-009 \"Situación financiera al corte\": UC-FIN-005's totals at the range's end")
internal data class PositionTile(
    @field:Schema(description = "Cents, total assets") val assets: Long,
    @field:Schema(description = "Cents, current and non-current liabilities") val liabilities: Long,
    @field:Schema(description = "Cents, the equity groups plus the year's and the earlier years' results") val equity: Long,
)

/**
 * The ledger's figures over a board's range (BR-REP-024): one read of the balances around it (`FinData.balancesBetween`, the stored
 * balances and at most the lines of the month today cuts), cut by the statements' own code (`StatementService.income`, `.sheet`). In
 * the caller's transaction; each board reads it once.
 */
@Component
internal class BoardFigures(
    private val data: FinData,
    private val statements: StatementService,
    private val figures: KeyFigures,
) {
    class Around(
        val range: BoardRange,
        val balances: List<PostingBalance>,
        val accounts: Map<String, AccountInfo>,
    )

    /** [accounts] is the chart by code; a board that reads several ranges (the year cards) reads it once and passes it. */
    fun around(
        range: BoardRange,
        accounts: Map<String, AccountInfo> = data.accountsByCode(),
    ): Around = Around(range, data.balancesBetween(range.from, range.to), accounts)

    fun results(around: Around): BoardResults {
        val income = statements.income(around.balances, around.accounts, around.range.from.toString(), around.range.to.toString())
        val section = income.sections.associate { it.key to it.amount }
        val netSales = section.getValue("NET_SALES")
        val costOfSales = section.getValue("COST_OF_SALES")
        val operatingResult = section.getValue("OPERATING_RESULT")
        return BoardResults(
            netSales = netSales,
            costOfSales = costOfSales,
            grossProfit = section.getValue("GROSS_PROFIT"),
            operatingExpenses = section.getValue("OPERATING_EXPENSES"),
            operatingResult = operatingResult,
            result = income.result,
            grossMarginBp = Threshold.GROSS_MARGIN.figure(netSales - costOfSales, netSales),
            operatingMarginBp = Figure(Threshold.basisPoints(operatingResult, netSales), null),
            netMarginBp = Threshold.NET_MARGIN.figure(income.result, netSales),
        )
    }

    fun liquidity(around: Around): LiquidityTile = figures.liquidity(around.balances, around.accounts, around.range.to)

    fun cashAndBanks(around: Around): CashAndBanksTile = figures.cashAndBanks(around.balances)

    fun position(around: Around): PositionTile {
        val sheet = statements.sheet(around.balances, around.accounts, around.range.to.toString(), StatementService.DEFAULT_LEVEL)
        val group = sheet.groups.associate { it.key to it.amount }
        return PositionTile(
            assets = sheet.totalAssets,
            liabilities = group.getValue("CURRENT_LIABILITIES") + group.getValue("NON_CURRENT_LIABILITIES"),
            equity = group.getValue("EQUITY") + sheet.yearResult + sheet.priorYearsResult,
        )
    }
}
