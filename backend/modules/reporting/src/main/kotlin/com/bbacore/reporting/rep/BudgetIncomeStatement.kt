package com.bbacore.reporting.rep

import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.reporting.fin.CellScope
import com.bbacore.reporting.fin.DimensionActuals
import com.bbacore.reporting.fin.DimensionFilter
import com.bbacore.reporting.fin.IncomeSection
import com.bbacore.reporting.fin.RepPermissions
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.math.BigInteger
import java.time.Clock
import java.util.UUID

// V270 (T-BUD B4): the budgeted income statement and the annual goal (UC-REP-046, BR-REP-037).

@Schema(description = "UC-REP-046: the version the statement shows")
internal data class BudgetStatementVersion(
    val id: UUID,
    val number: Int,
    val status: BudgetStatus,
)

@Schema(description = "UC-REP-046: one account's figures in a section, in the section's natural sign")
internal data class BudgetStatementRow(
    val accountId: UUID,
    @field:Schema(description = "Cents, the year's actual") val real: Long,
    @field:Schema(description = "Cents; null when the version shown is the original or the year has none") val original: Long?,
    @field:Schema(description = "Cents; null when the year has no version") val budget: Long?,
    @field:Schema(description = "Real less budget; null without a budget") val variation: Long?,
)

@Schema(description = "UC-REP-046: one section of BR-FIN-004's income statement in four figures")
internal data class BudgetStatementSection(
    @field:Schema(description = "The key of UC-FIN-004: GROSS_SALES, SALES_DISCOUNTS, NET_SALES, ..., RESULT_BEFORE_TAX") val key: String,
    @field:Schema(description = "Cents, the year's actual (to date for a year in progress)") val real: Long,
    @field:Schema(description = "Cents; null when the version shown is the original or the year has none") val original: Long?,
    @field:Schema(description = "Cents; null when the year has no version") val budget: Long?,
    @field:Schema(description = "Real less budget; null without a budget") val variation: Long?,
    @field:Schema(description = "The account sections' accounts with any figure, by code; empty for a computed section")
    val rows: List<BudgetStatementRow>,
)

@Schema(description = "UC-REP-046: the annual goal against the projected result before tax (BR-REP-037)")
internal data class BudgetGoalBlock(
    @field:Schema(description = "Cents, as saved") val goal: Long,
    @field:Schema(description = "Cents, the version shown's RESULT_BEFORE_TAX budget") val projected: Long,
    @field:Schema(description = "Projected less goal: positive a surplus, negative a shortfall") val difference: Long,
    @field:Schema(description = "Gross profit over net sales of the budget in basis points; null when net sales are 0 or below")
    val grossMarginBp: Long?,
    @field:Schema(description = "Cents of extra sales for a shortfall, at the projected margin (0 < margin <= 100 %); else null")
    val extraSales: Long?,
)

@Schema(description = "UC-REP-046: the budgeted income statement of a year")
internal data class BudgetIncomeStatementResponse(
    val year: Int,
    val preliminary: Boolean,
    @field:Schema(description = "The version shown; null when the year has none") val version: BudgetStatementVersion?,
    @field:Schema(description = "The number of the year's original when another version is shown, else null") val originalNumber: Int?,
    val sections: List<BudgetStatementSection>,
    @field:Schema(description = "Null without a goal, without a version, or under a cost centre or business line filter")
    val goal: BudgetGoalBlock?,
)

/**
 * UC-REP-046 (BR-REP-037): BR-FIN-004's sections of the income statement for a year, in four figures: the Real (`DimensionActuals`,
 * the one aggregate of the actual, BR-FIN-018), the Original (the year's first approved version per cell, BR-REP-017), the budget (the
 * version in force, or the one asked for, which may be a draft) and Real less budget, with the annual goal against the projected
 * result. The classifier is [IncomeSection], the income statement's own; the balance-sheet cells are no part of it. All of it is read
 * in one read-only snapshot.
 */
@Service
internal class BudgetIncomeStatementService(
    private val actuals: DimensionActuals,
    private val reads: BudgetReads,
    private val budgets: BudgetService,
    private val jdbc: JdbcClient,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun statement(
        year: Int,
        versionId: UUID?,
        costCenter: BaseDimension,
        businessLine: BaseDimension,
    ): BudgetIncomeStatementResponse {
        // E3: a version, cost centre or business line that is not the company's is not found, the same in every case.
        val chosen =
            versionId?.let {
                val row = budgets.find(it, lock = false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
                // E2: a version of another year.
                if (row.year != year) throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to VERSION_ID))
                row
            }
        costCenter.id?.let { if (!reads.dimensionExists("cost_center", it)) throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
        businessLine.id?.let { if (!reads.dimensionExists("business_line", it)) throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }

        val approved = reads.approved(year)
        // BR-REP-017: the year's first approved version; it is the original unless it is the one shown.
        val first = approved.original ?: approved.inForce
        val shown: BudgetStatementVersion? =
            chosen?.let { BudgetStatementVersion(it.id, it.number, it.status) }
                ?: approved.inForce?.let { BudgetStatementVersion(it.id, it.number, BudgetStatus.APROBADA) }
        val originalShown = shown != null && first != null && first.id != shown.id

        val codes = HashMap<UUID, String>()
        val budget = HashMap<UUID, Long>()
        val original = HashMap<UUID, Long>()
        val real = HashMap<UUID, Long>()

        fun pour(
            lines: List<BudgetLineRow>,
            into: MutableMap<UUID, Long>,
        ) {
            lines.filter { it.account.section != null && accepts(it.cell, costCenter, businessLine) }.forEach { line ->
                codes[line.account.id] = line.account.code
                into.merge(line.account.id, line.amounts.annual) { a, b -> a + b }
            }
        }
        if (shown != null) pour(budgets.lines(shown.id), budget)
        if (originalShown) pour(reads.originalLines(year), original)

        val books =
            actuals.cells(
                year,
                1,
                MONTHS,
                RESULT_FAMILIES,
                DimensionFilter(costCenterId = costCenter.id, businessLineId = businessLine.id),
                CellScope(costCenterNone = costCenter.none, businessLineNone = businessLine.none),
            )
        val unknown = books.map { it.accountId }.filter { it !in codes }.toSet()
        val booked = codesOf(unknown)
        books.forEach { c ->
            val code = codes[c.accountId] ?: booked[c.accountId] ?: return@forEach
            val section = IncomeSection.of(code) ?: return@forEach
            codes[c.accountId] = code
            real.merge(c.accountId, if (section.creditSide) c.credit - c.debit else c.debit - c.credit) { a, b -> a + b }
        }

        // The budget's account ids by code: a cell of the books not in a version still has its code from the books' own read.
        val realFigures = keyed(totals(real, codes))
        val originalFigures = if (originalShown) keyed(totals(original, codes)) else null
        val budgetFigures = if (shown != null) keyed(totals(budget, codes)) else null
        val ordered = (real.keys + original.keys + budget.keys).sortedWith(compareBy<UUID>({ codes.getValue(it) }, { it.toString() }))

        val sections =
            KEYS.map { key ->
                val own = IncomeSection.entries.firstOrNull { it.name == key }
                val rows =
                    if (own == null) {
                        emptyList()
                    } else {
                        ordered
                            .filter { IncomeSection.of(codes.getValue(it)) == own }
                            .filter { (real[it] ?: 0L) != 0L || (original[it] ?: 0L) != 0L || (budget[it] ?: 0L) != 0L }
                            .map { id ->
                                BudgetStatementRow(
                                    id,
                                    real[id] ?: 0L,
                                    if (originalShown) original[id] ?: 0L else null,
                                    if (shown != null) budget[id] ?: 0L else null,
                                    if (shown != null) (real[id] ?: 0L) - (budget[id] ?: 0L) else null,
                                )
                            }
                    }
                val realValue = realFigures.getValue(key)
                BudgetStatementSection(
                    key = key,
                    real = realValue,
                    original = originalFigures?.getValue(key),
                    budget = budgetFigures?.getValue(key),
                    variation = budgetFigures?.let { realValue - it.getValue(key) },
                    rows = rows,
                )
            }
        val unfiltered = costCenter == BaseDimension.ANY && businessLine == BaseDimension.ANY
        val goal = if (shown != null && unfiltered) budgets.goalOf(shown.id) else null
        return BudgetIncomeStatementResponse(
            year = year,
            preliminary = true,
            version = shown,
            originalNumber = if (originalShown) checkNotNull(first).number else null,
            sections = sections,
            goal = if (goal != null) goalBlock(goal, checkNotNull(budgetFigures)) else null,
        )
    }

    /** BR-REP-037: the goal against the version shown's result before tax, and the extra sales a shortfall needs at its margin. */
    private fun goalBlock(
        goal: Long,
        budget: Map<String, Long>,
    ): BudgetGoalBlock {
        val projected = budget.getValue(RESULT_BEFORE_TAX)
        val netSales = budget.getValue(NET_SALES)
        val grossProfit = budget.getValue(GROSS_PROFIT)
        val difference = projected - goal
        val margin =
            if (netSales > 0) {
                BigInteger.valueOf(grossProfit).multiply(BP).let { product ->
                    val (quotient, remainder) = product.divideAndRemainder(BigInteger.valueOf(netSales))
                    // Half away from zero.
                    val up = remainder.abs().shiftLeft(1) >= BigInteger.valueOf(netSales)
                    quotient.add(if (up) BigInteger.valueOf(product.signum().toLong()) else BigInteger.ZERO).toLong()
                }
            } else {
                null
            }
        // 0 < margin <= 100 %: the shortfall divided by the margin is shortfall x net sales / gross profit, rounded up, in exact integers.
        val extra =
            if (difference < 0 && grossProfit > 0 && grossProfit <= netSales) {
                val dividend = BigInteger.valueOf(-difference).multiply(BigInteger.valueOf(netSales))
                val divisor = BigInteger.valueOf(grossProfit)
                dividend
                    .add(divisor)
                    .subtract(BigInteger.ONE)
                    .divide(divisor)
                    .takeIf { it.bitLength() < Long.SIZE_BITS }
                    ?.toLong()
            } else {
                null
            }
        return BudgetGoalBlock(goal, projected, difference, margin, extra)
    }

    /** The sections' amounts: the accounts' [amounts] (in their own direction) cut by [IncomeSection], the income statement's own. */
    private fun totals(
        amounts: Map<UUID, Long>,
        codes: Map<UUID, String>,
    ): Map<IncomeSection, Long> =
        IncomeSection.entries.associateWith { section ->
            amounts.filterKeys { IncomeSection.of(codes.getValue(it)) == section }.values.sum()
        }

    /** BR-FIN-004: every section by key, the computed ones (net sales, gross profit, operating result, result before tax) included. */
    private fun keyed(sections: Map<IncomeSection, Long>): Map<String, Long> {
        fun of(section: IncomeSection) = sections.getValue(section)
        val netSales = of(IncomeSection.GROSS_SALES) - of(IncomeSection.SALES_DISCOUNTS)
        val grossProfit = netSales - of(IncomeSection.COST_OF_SALES)
        val operatingResult = grossProfit - of(IncomeSection.OPERATING_EXPENSES)
        val result =
            operatingResult + of(IncomeSection.OTHER_INCOME) + of(IncomeSection.FINANCIAL_INCOME) - of(IncomeSection.FINANCIAL_EXPENSES)
        return mapOf(
            IncomeSection.GROSS_SALES.name to of(IncomeSection.GROSS_SALES),
            IncomeSection.SALES_DISCOUNTS.name to of(IncomeSection.SALES_DISCOUNTS),
            NET_SALES to netSales,
            IncomeSection.COST_OF_SALES.name to of(IncomeSection.COST_OF_SALES),
            GROSS_PROFIT to grossProfit,
            IncomeSection.OPERATING_EXPENSES.name to of(IncomeSection.OPERATING_EXPENSES),
            OPERATING_RESULT to operatingResult,
            IncomeSection.OTHER_INCOME.name to of(IncomeSection.OTHER_INCOME),
            IncomeSection.FINANCIAL_INCOME.name to of(IncomeSection.FINANCIAL_INCOME),
            IncomeSection.FINANCIAL_EXPENSES.name to of(IncomeSection.FINANCIAL_EXPENSES),
            RESULT_BEFORE_TAX to result,
        )
    }

    /** A budget cell under the dimension filters: a value keeps its own cells, `none` keeps the cells "Sin asignar". */
    private fun accepts(
        cell: BudgetCell,
        costCenter: BaseDimension,
        businessLine: BaseDimension,
    ): Boolean = accepts(cell.costCenterId, costCenter) && accepts(cell.businessLineId, businessLine)

    private fun accepts(
        id: UUID?,
        filter: BaseDimension,
    ): Boolean =
        when {
            filter.none -> id == null
            filter.id != null -> id == filter.id
            else -> true
        }

    private fun codesOf(ids: Set<UUID>): Map<UUID, String> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT id, code FROM account WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.sorted().toTypedArray()))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("code") }
            .list()
            .toMap()
    }

    private companion object {
        const val MONTHS = 12
        const val VERSION_ID = "versionId"
        const val NET_SALES = "NET_SALES"
        const val GROSS_PROFIT = "GROSS_PROFIT"
        const val OPERATING_RESULT = "OPERATING_RESULT"
        const val RESULT_BEFORE_TAX = "RESULT_BEFORE_TAX"
        val BP: BigInteger = BigInteger.valueOf(10_000)
        val RESULT_FAMILIES = setOf("INCOME", "COST", "EXPENSE")

        /** The sections in the order of UC-FIN-004. */
        val KEYS =
            listOf(
                "GROSS_SALES",
                "SALES_DISCOUNTS",
                NET_SALES,
                "COST_OF_SALES",
                GROSS_PROFIT,
                "OPERATING_EXPENSES",
                OPERATING_RESULT,
                "OTHER_INCOME",
                "FINANCIAL_INCOME",
                "FINANCIAL_EXPENSES",
                RESULT_BEFORE_TAX,
            )
    }
}

/** UC-REP-046: `budget.read` (the annotation) and `report.read`, checked before the parameters (E1, then E2). */
@RestController
@Tag(name = "REP")
internal class BudgetIncomeStatementController(
    private val statements: BudgetIncomeStatementService,
    private val clock: Clock,
) {
    @RequiresPermission(RepPermissions.BUDGET_READ)
    @GetMapping(PATH, produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(
        operationId = "getBudgetIncomeStatement",
        summary = "UC-REP-046: The budgeted income statement of a year and the annual goal",
        description = "Needs report.read besides budget.read (403 AUTH_FORBIDDEN otherwise)",
    )
    @Parameter(
        name = RepQuery.YEAR,
        `in` = ParameterIn.QUERY,
        description = "From three years before the current one to five after; required",
        required = true,
        schema = Schema(type = "integer"),
    )
    @Parameter(
        name = VERSION_ID,
        `in` = ParameterIn.QUERY,
        description = "A version of the year, a draft too; default the version in force",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = COST_CENTER_ID,
        `in` = ParameterIn.QUERY,
        description = "A cost centre, or `none` for the cells \"Sin asignar\"",
        schema = Schema(type = "string"),
    )
    @Parameter(
        name = BUSINESS_LINE_ID,
        `in` = ParameterIn.QUERY,
        description = "A business line, or `none` for the cells \"Sin asignar\"",
        schema = Schema(type = "string"),
    )
    fun statement(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): BudgetIncomeStatementResponse {
        if (RepPermissions.REPORT_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to RepPermissions.REPORT_READ)) // E1
        }
        val query = RepQuery(request, RepQuery.YEAR, VERSION_ID, COST_CENTER_ID, BUSINESS_LINE_ID) // E2
        val today = BusinessDate.today(clock).year
        val allowed = today - BudgetService.YEARS_BEFORE..today + BudgetService.YEARS_AFTER
        val year =
            query
                .one(RepQuery.YEAR)
                ?.takeIf { YEAR_FORMAT.matches(it) }
                ?.toInt()
                ?.takeIf { it in allowed }
                ?: throw RepQuery.invalid(RepQuery.YEAR)
        val versionId = query.one(VERSION_ID)?.let { JsonBody.parseUuid(it) ?: throw RepQuery.invalid(VERSION_ID) }
        return statements.statement(
            year,
            versionId,
            dimension(query.one(COST_CENTER_ID), COST_CENTER_ID),
            dimension(query.one(BUSINESS_LINE_ID), BUSINESS_LINE_ID),
        )
    }

    private fun dimension(
        text: String?,
        name: String,
    ): BaseDimension =
        when {
            text == null -> BaseDimension.ANY
            text == NONE -> BaseDimension(null, true)
            else -> BaseDimension(JsonBody.parseUuid(text) ?: throw RepQuery.invalid(name), false)
        }

    private companion object {
        const val PATH = "/api/v1/reports/budget-income-statement"
        const val VERSION_ID = "versionId"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val NONE = "none"
        val YEAR_FORMAT = Regex("^[0-9]{1,4}$")
    }
}
