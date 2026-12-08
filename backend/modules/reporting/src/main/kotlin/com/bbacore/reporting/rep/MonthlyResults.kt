package com.bbacore.reporting.rep

import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.reporting.fin.AccountInfo
import com.bbacore.reporting.fin.FinData
import com.bbacore.reporting.fin.PostingBalance
import com.bbacore.reporting.fin.RepPermissions
import com.bbacore.reporting.fin.StatementService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth

@Schema(description = "UC-REP-007 (slice 18d, BR-REP-021): the budget in force's net sales and result, in cents")
internal data class MonthlyBudget(
    @field:Schema(description = "Cents, the lines of family 41 less its contra accounts") val netSales: Long,
    @field:Schema(description = "Cents, RESULT_BEFORE_TAX of the lines, signed") val result: Long,
)

@Schema(description = "UC-REP-007: one month of the income statement's sections (BR-FIN-004), in cents")
internal data class MonthlyResult(
    @field:Schema(description = "YYYY-MM") val month: String,
    @field:Schema(description = "The month's first day") val from: LocalDate,
    @field:Schema(description = "The month's last day, or `asOf` for `asOf`'s month") val to: LocalDate,
    @field:Schema(description = "Cents, NET_SALES: family 41 less the discounts, credit less debit") val netSales: Long,
    @field:Schema(description = "Cents, COST_OF_SALES, debit less credit") val costOfSales: Long,
    @field:Schema(description = "Cents, GROSS_PROFIT (since slice 18b)") val grossProfit: Long,
    @field:Schema(description = "Cents, OPERATING_EXPENSES, debit less credit") val operatingExpenses: Long,
    @field:Schema(description = "Cents, OPERATING_RESULT (since slice 18b)") val operatingResult: Long,
    @field:Schema(description = "Cents, OTHER_INCOME, credit less debit") val otherIncome: Long,
    @field:Schema(description = "Cents, FINANCIAL_INCOME less FINANCIAL_EXPENSES, signed") val financial: Long,
    @field:Schema(description = "Cents, RESULT_BEFORE_TAX, signed") val result: Long,
    @field:Schema(description = "Slice 18d: the month whole; null without budget.read or an approved version (A3)")
    val budget: MonthlyBudget?,
)

@Schema(description = "UC-REP-007: the months' sums, the income statement of January 1 to `asOf`")
internal data class MonthlyTotals(
    val from: LocalDate,
    val to: LocalDate,
    @field:Schema(description = "Cents") val netSales: Long,
    @field:Schema(description = "Cents") val costOfSales: Long,
    @field:Schema(description = "Cents") val grossProfit: Long,
    @field:Schema(description = "Cents") val operatingExpenses: Long,
    @field:Schema(description = "Cents") val operatingResult: Long,
    @field:Schema(description = "Cents") val otherIncome: Long,
    @field:Schema(description = "Cents") val financial: Long,
    @field:Schema(description = "Cents") val result: Long,
    @field:Schema(description = "Slice 18d: the months' sums; null as each month's") val budget: MonthlyBudget?,
)

@Schema(description = "UC-REP-007: the results month by month, January of `asOf`'s year to `asOf`")
internal data class MonthlyResultsResponse(
    val asOf: LocalDate,
    val year: Int,
    @field:Schema(description = "True while BR-FIN-004 is Draft") val preliminary: Boolean,
    @field:Schema(description = "January to `asOf`'s month, in calendar order; the last one cut at `asOf`") val months: List<MonthlyResult>,
    val totals: MonthlyTotals,
)

/**
 * UC-REP-007 (BR-REP-011): each month of `asOf`'s year to `asOf`, cut by the income statement's own code (`StatementService.income`)
 * over that month alone: a whole month's stored balances (`FinData.balances` over the month, as UC-FIN-004 reads them), and for
 * `asOf`'s month cut before its end its lines up to `asOf` (`FinData.monthLines`, the read UC-REP-003's `balancesAt` adds). Every
 * section is a sum over the accounts' range, so the months add up to UC-FIN-004 over January to a month's end and to UC-REP-003's
 * `results` at `asOf`. One snapshot.
 */
@Service
internal class MonthlyResultsService(
    private val data: FinData,
    private val statements: StatementService,
    private val budgets: BudgetReads,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun monthlyResults(
        asOf: LocalDate,
        today: LocalDate,
        withBudget: Boolean,
    ): MonthlyResultsResponse {
        // RepQuery.asOf already refuses a date after today; a caller that skips it gets the same 400, not a generic 500.
        if (asOf.isAfter(today)) throw RepQuery.invalid(RepQuery.AS_OF)
        val accounts = data.accountsByCode()
        val last = YearMonth.from(asOf)
        // BR-REP-021: the version in force's lines, read in the same snapshot; none without budget.read or an approved version.
        val lines = if (withBudget) budgets.approved(asOf.year).inForce?.let { budgets.lines(it) } else null
        // The whole months' stored balances in one read (FinData.monthsOfYear, slice 18d W1); a month cut by asOf from its lines.
        val stored = data.monthsOfYear(asOf.year, 1, last.monthValue)
        val months =
            (1..last.monthValue).map { m ->
                val month = YearMonth.of(asOf.year, m)
                val cut = month == last && asOf != month.atEndOfMonth()
                val balances = if (cut) data.monthLines(asOf) else stored[m].orEmpty()
                month(month, if (month == last) asOf else month.atEndOfMonth(), balances, accounts)
                    .copy(budget = lines?.let { MonthlyBudget(it.netSales(m..m), it.result(m)) })
            }
        return MonthlyResultsResponse(
            asOf = asOf,
            year = asOf.year,
            preliminary = DashboardService.PRELIMINARY,
            months = months,
            totals =
                MonthlyTotals(
                    from = LocalDate.of(asOf.year, 1, 1),
                    to = asOf,
                    netSales = months.sumOf { it.netSales },
                    costOfSales = months.sumOf { it.costOfSales },
                    grossProfit = months.sumOf { it.grossProfit },
                    operatingExpenses = months.sumOf { it.operatingExpenses },
                    operatingResult = months.sumOf { it.operatingResult },
                    otherIncome = months.sumOf { it.otherIncome },
                    financial = months.sumOf { it.financial },
                    result = months.sumOf { it.result },
                    budget =
                        lines?.let {
                            MonthlyBudget(
                                months.sumOf { m ->
                                    checkNotNull(m.budget).netSales
                                },
                                months.sumOf { m -> checkNotNull(m.budget).result },
                            )
                        },
                ),
        )
    }

    private fun month(
        month: YearMonth,
        to: LocalDate,
        balances: List<PostingBalance>,
        accounts: Map<String, AccountInfo>,
    ): MonthlyResult {
        val income = statements.income(balances, accounts, month.toString(), month.toString())
        val section = income.sections.associate { it.key to it.amount }
        return MonthlyResult(
            month = month.toString(),
            from = month.atDay(1),
            to = to,
            netSales = section.getValue("NET_SALES"),
            costOfSales = section.getValue("COST_OF_SALES"),
            grossProfit = section.getValue("GROSS_PROFIT"),
            operatingExpenses = section.getValue("OPERATING_EXPENSES"),
            operatingResult = section.getValue("OPERATING_RESULT"),
            otherIncome = section.getValue("OTHER_INCOME"),
            financial = section.getValue("FINANCIAL_INCOME") - section.getValue("FINANCIAL_EXPENSES"),
            result = income.result,
            budget = null,
        )
    }
}

/** UC-REP-007. */
@RestController
@Tag(name = "REP")
internal class MonthlyResultsController(
    private val monthly: MonthlyResultsService,
    private val clock: Clock,
) {
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/api/v1/reports/monthly-results", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getMonthlyResults", summary = "UC-REP-007: Results month by month (\"Resultados mensuales\")")
    @Parameter(
        name = RepQuery.AS_OF,
        `in` = ParameterIn.QUERY,
        description = "YYYY-MM-DD, from 2026-01-01 to today; default today in America/Guatemala",
        schema = Schema(type = "string", format = "date"),
    )
    fun monthlyResults(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): MonthlyResultsResponse {
        val today = BusinessDate.today(clock)
        return monthly.monthlyResults(RepQuery(request, RepQuery.AS_OF).asOf(today), today, session.may(Part.BUDGET_FIGURES))
    }
}
