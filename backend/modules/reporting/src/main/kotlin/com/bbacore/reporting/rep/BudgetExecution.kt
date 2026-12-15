package com.bbacore.reporting.rep

import com.bbacore.approval.api.Approvals
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.reporting.fin.FinData
import com.bbacore.reporting.fin.IncomeSection
import com.bbacore.reporting.fin.RepPermissions
import com.bbacore.reporting.fin.StatementService
import io.swagger.v3.oas.annotations.Hidden
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.util.UUID

// Slice 18d: the budget against the actual (UC-REP-016, BR-REP-020), and the budget beside the board's and the monthly results'
// actual (UC-REP-005 `budget`, UC-REP-007 `budget`, BR-REP-021).

/** One of a year's approved versions (BR-REP-017). */
internal data class ApprovedVersion(
    val id: UUID,
    val number: Int,
    val roundId: UUID?,
)

/** A year's version in force and its original, the latter only when it is another version (BR-REP-017). */
internal data class ApprovedVersions(
    val inForce: ApprovedVersion?,
    val original: ApprovedVersion?,
)

/** A posting account of families 4, 5 and 6 that UC-REP-016's `accountId` may name. */
internal data class ResultAccount(
    val id: UUID,
    val code: String,
    val name: String,
    val status: String,
)

/**
 * The budget's reads that slice 18d shares between UC-REP-016, the board and the monthly results, each in its caller's read-only
 * snapshot: the year's approved versions ([APPROVED_VERSIONS_SQL]), a version's lines (`BudgetService.lines`, 18c's read) and a
 * result account ([RESULT_ACCOUNT_SQL]).
 */
@Component
internal class BudgetReads(
    private val jdbc: JdbcClient,
    private val budgets: BudgetService,
    private val approvals: Approvals,
) {
    fun approved(year: Int): ApprovedVersions {
        val rows =
            jdbc
                .sql(APPROVED_VERSIONS_SQL)
                .param("tenant", TenantContext.require())
                .param("year", year)
                .query { rs, _ ->
                    ApprovedVersion(
                        rs.getObject("id", UUID::class.java),
                        rs.getInt("number"),
                        rs.getObject("current_round_id", UUID::class.java),
                    ) to rs.getString("status")
                }.list()
        val inForce = rows.firstOrNull { it.second == BudgetStatus.APROBADA.name }?.first
        // The rows come by number, so the first is the lowest ever approved (BR-REP-017).
        return ApprovedVersions(inForce, rows.firstOrNull()?.first?.takeIf { it.id != inForce?.id })
    }

    /**
     * The version's cells of the result families 4 to 6, the ones the board's tile, the monthly results and the execution report
     * read (V270: a version also holds families 1 to 3, which none of them reads yet).
     */
    fun lines(version: ApprovedVersion): List<BudgetLineRow> = budgets.lines(version.id).filter { it.account.section != null }

    /** When [version]'s round closed: its approval. */
    fun approvedAt(version: ApprovedVersion): Instant? = version.roundId?.let { approvals.summaries(listOf(it))[it]?.closedAt }

    fun resultAccount(id: UUID): ResultAccount? =
        jdbc
            .sql(RESULT_ACCOUNT_SQL)
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query {
                rs,
                _,
                ->
                ResultAccount(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name"), rs.getString("status"))
            }.optional()
            .orElse(null)

    internal companion object {
        /** `budget_version_year_number_uq (tenant_id, fiscal_year, number)`: a year's few versions, the approved ones by number. */
        const val APPROVED_VERSIONS_SQL =
            "SELECT id, number, status, current_round_id FROM budget_version WHERE tenant_id = :tenant AND fiscal_year = :year " +
                "AND status IN ('APROBADA', 'REEMPLAZADA') ORDER BY number"

        /** `account`'s primary key: a posting account of families 4, 5 and 6 (BR-REP-014's accounts), else none. */
        const val RESULT_ACCOUNT_SQL =
            "SELECT id, code, name, status FROM account WHERE tenant_id = :tenant AND id = :id AND role = 'POSTING' " +
                "AND family IN ('INCOME', 'COST', 'EXPENSE')"
    }
}

/**
 * One line per account: the cells of an account summed month by month (the report below is by account until V270's views by cell,
 * UC-REP-016); the dimensions are dropped.
 */
internal fun List<BudgetLineRow>.byAccount(): Map<UUID, BudgetLineRow> =
    groupBy { it.account.id }.mapValues { (_, cells) ->
        val first = cells.first()
        BudgetLineRow(
            first.id,
            first.account,
            null,
            null,
            BudgetAmounts(List(BudgetAmounts.MONTHS) { m -> cells.sumOf { it.amounts.months[m] } }),
        )
    }

/** A budget line's section of the income statement (BR-FIN-004), by the statement's own classifier. */
internal val BudgetLineRow.income: IncomeSection get() = checkNotNull(IncomeSection.of(account.code)) { "line on ${account.code}" }

/** [month]'s amount (1..12) of the line in the credit direction: a debit-side line (a cost, an expense, a contra account) negative. */
internal fun BudgetLineRow.credit(month: Int): Long = amounts.months[month - 1].let { if (income.creditSide) it else -it }

/** BR-REP-021: the budgeted net sales of [months], the lines of family 41 less those of its contra accounts. */
internal fun List<BudgetLineRow>.netSales(months: IntRange): Long =
    filter { BudgetSection.of(it.income) == BudgetSection.NET_SALES }.sumOf { line -> months.sumOf { line.credit(it) } }

/** BR-REP-021: the budgeted result of [month], `RESULT_BEFORE_TAX` of the lines (income less costs and expenses). */
internal fun List<BudgetLineRow>.result(month: Int): Long = sumOf { it.credit(month) }

// ---- UC-REP-016 ---------------------------------------------------------------------------------------------------------------

@Schema(description = "UC-REP-016: one figure of the budget against the actual, in cents in its row's direction (BR-REP-020)")
internal data class BudgetExecutionFigure(
    @field:Schema(description = "The original version's amount; null when the version in force is the original or there is none")
    val original: Long?,
    @field:Schema(description = "The version in force's amount; 0 without one") val budget: Long,
    @field:Schema(description = "The books' movement, from the stored balances") val actual: Long,
    @field:Schema(description = "actual - budget") val variation: Long,
    @field:Schema(description = "variation in basis points of |budget|, half away from zero; null when budget is 0")
    val variationBp: Long?,
    @field:Schema(description = "Null on a \"Sin presupuesto\" row and while the year has no approved version") val favourable: Boolean?,
)

@Schema(description = "UC-REP-016: a month's figure")
internal data class BudgetExecutionMonth(
    @field:Schema(description = "YYYY-MM") val month: String,
    val original: Long?,
    val budget: Long,
    val actual: Long,
    val variation: Long,
    val variationBp: Long?,
    val favourable: Boolean?,
)

@Schema(description = "UC-REP-016: a row's account")
internal data class BudgetExecutionAccount(
    val id: UUID,
    val code: String,
    val name: String,
    @field:Schema(description = "ACTIVE or INACTIVE") val status: String,
    @field:Schema(
        description =
            "The account's own direction (BR-FIN-004): true on the credit side, false on the debit side (a contra account, a cost, " +
                "an expense, a financial expense); its figures are in this direction",
    )
    val creditSide: Boolean,
)

@Schema(description = "UC-REP-016: an account's row, or \"Sin presupuesto\" when `account` is null")
internal data class BudgetExecutionRow(
    val account: BudgetExecutionAccount?,
    val months: List<BudgetExecutionMonth>,
    val range: BudgetExecutionFigure,
)

@Schema(description = "UC-REP-016: a section of BR-FIN-004 with its rows and its figures")
internal data class BudgetExecutionSection(
    @field:Schema(allowableValues = ["NET_SALES", "COST_OF_SALES", "OPERATING_EXPENSES", "OTHER_INCOME", "FINANCIAL_ITEMS"])
    val key: String,
    val rows: List<BudgetExecutionRow>,
    val months: List<BudgetExecutionMonth>,
    val range: BudgetExecutionFigure,
)

@Schema(description = "UC-REP-016: RESULT_BEFORE_TAX month by month and over the range")
internal data class BudgetExecutionResult(
    val months: List<BudgetExecutionMonth>,
    val range: BudgetExecutionFigure,
)

@Schema(description = "UC-REP-016: the year's version in force")
internal data class BudgetExecutionVersion(
    val id: UUID,
    val number: Int,
    @field:Schema(description = "Its round's closing time") val approvedAt: Instant?,
)

@Schema(description = "UC-REP-016: the budget against the actual of a range of months of one fiscal year")
internal data class BudgetExecutionResponse(
    val year: Int,
    val fromMonth: Int,
    val toMonth: Int,
    @field:Schema(description = "True while BR-FIN-004 is Draft") val preliminary: Boolean,
    @field:Schema(description = "Null without an approved version (A1)") val version: BudgetExecutionVersion?,
    @field:Schema(description = "Null when it is the version in force or there is none") val original: BudgetVersionRef?,
    val sections: List<BudgetExecutionSection>,
    @field:Schema(description = "Null with `accountId` (A2)") val result: BudgetExecutionResult?,
)

/** Original, budget and actual of one month in one direction; [original] null when there is no separate original. */
private data class Amounts(
    val original: Long?,
    val budget: Long,
    val actual: Long,
) {
    operator fun plus(other: Amounts) =
        Amounts(original?.let { a -> other.original?.let { a + it } }, budget + other.budget, actual + other.actual)

    operator fun unaryMinus() = Amounts(original?.let { -it }, -budget, -actual)
}

/**
 * UC-REP-016 (BR-REP-020). The actual is each month's stored balances (`FinData.monthsOfYear`, one read of the range's months), each
 * posting account of families 4 to 6 put in its section and direction by [IncomeSection], the classifier of `StatementService.income`;
 * the budget lines go through the same classifier, so the section totals and the result are the income statement's. One snapshot.
 */
@Service
internal class BudgetExecutionService(
    private val data: FinData,
    private val reads: BudgetReads,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun execution(
        year: Int,
        fromMonth: Int,
        toMonth: Int,
        accountId: UUID?,
    ): BudgetExecutionResponse {
        val only = accountId?.let { reads.resultAccount(it) ?: throw RepQuery.invalid(BudgetExecutionQuery.ACCOUNT_ID) }
        val versions = reads.approved(year)
        val judged = versions.inForce != null
        val inForce = versions.inForce?.let { v -> reads.lines(v).byAccount() }.orEmpty()
        val original = versions.original?.let { v -> reads.lines(v).byAccount() }
        val months = (fromMonth..toMonth).toList()
        // Each result account's actual per month, in its own direction (BR-REP-020), and its section.
        val actual = mutableMapOf<UUID, MutableMap<Int, Long>>()
        val sectionOf = mutableMapOf<UUID, IncomeSection>()
        // The range's months in one read of the year's stored balances (FinData.monthsOfYear), not one read per month (W1).
        val stored = data.monthsOfYear(year, fromMonth, toMonth)
        for (m in months) {
            stored[m].orEmpty().forEach { b ->
                val section = IncomeSection.of(b.account.code) ?: return@forEach
                if (b.account.carriesAcrossYears) return@forEach
                sectionOf[b.account.id] = section
                actual.getOrPut(b.account.id) { mutableMapOf() }[m] = section.ownDirection(b.range)
            }
        }
        val budgeted = (inForce.values + original?.values.orEmpty()).associateBy { it.account.id }
        budgeted.values.forEach { sectionOf[it.account.id] = it.income }
        only?.let { sectionOf[it.id] = checkNotNull(IncomeSection.of(it.code)) }

        fun amounts(
            id: UUID,
            m: Int,
        ) = Amounts(
            original = original?.let { it[id]?.amounts?.months?.get(m - 1) ?: 0 },
            budget = inForce[id]?.amounts?.months?.get(m - 1) ?: 0,
            actual = actual[id]?.get(m) ?: 0,
        )

        val rows: Map<BudgetSection, List<Pair<BudgetExecutionAccount?, Map<Int, Amounts>>>> =
            BudgetSection.entries.associateWith { section ->
                if (only != null) {
                    if (BudgetSection.of(checkNotNull(IncomeSection.of(only.code))) != section) return@associateWith emptyList()
                    val account =
                        BudgetExecutionAccount(
                            only.id,
                            only.code,
                            only.name,
                            only.status,
                            checkNotNull(IncomeSection.of(only.code)).creditSide,
                        )
                    return@associateWith listOf(account to months.associateWith { amounts(only.id, it) })
                }
                val lines =
                    budgeted.values
                        .filter { BudgetSection.of(it.income) == section }
                        .sortedBy { it.account.code }
                        .map { line ->
                            val a = line.account
                            BudgetExecutionAccount(a.id, a.code, a.name, a.status, line.income.creditSide) to
                                months.associateWith { amounts(a.id, it) }
                        }
                // "Sin presupuesto": the section's accounts with a line in neither version, in the section's direction.
                val unbudgeted =
                    months.associateWith { m ->
                        val sum =
                            actual.entries
                                .filter { (id, _) -> id !in budgeted && BudgetSection.of(sectionOf.getValue(id)) == section }
                                .sumOf { (id, byMonth) -> toSection(sectionOf.getValue(id), section, byMonth[m] ?: 0) }
                        Amounts(original?.let { 0L }, 0, sum)
                    }
                lines + (null to unbudgeted)
            }

        // Each section's figures per month, in the section's direction: a row of the other direction subtracted (BR-FIN-004).
        val totals: Map<BudgetSection, Map<Int, Amounts>> =
            rows.filterValues { it.isNotEmpty() }.mapValues { (section, sectionRows) ->
                months.associateWith { m ->
                    sectionRows
                        .map { (account, byMonth) ->
                            val amounts = byMonth.getValue(m)
                            if (account == null) amounts else toSection(sectionOf.getValue(account.id), section, amounts)
                        }.reduce(Amounts::plus)
                }
            }
        val sections =
            totals.map { (section, byMonth) ->
                BudgetExecutionSection(
                    key = section.name,
                    rows =
                        rows.getValue(section).map { (account, amounts) ->
                            val credit = account?.let { sectionOf.getValue(it.id).creditSide } ?: section.creditSide
                            val judge = judged && account != null
                            BudgetExecutionRow(account, monthFigures(year, amounts, credit, judge), rangeFigure(amounts, credit, judge))
                        },
                    months = monthFigures(year, byMonth, section.creditSide, judged),
                    range = rangeFigure(byMonth, section.creditSide, judged),
                )
            }
        // RESULT_BEFORE_TAX: the credit sections less the debit ones; only the whole report adds up to the income statement (A2).
        val result =
            if (only != null) {
                null
            } else {
                val byMonth =
                    months.associateWith { m ->
                        totals
                            .map { (section, amounts) ->
                                amounts.getValue(m).let { if (section.creditSide) it else -it }
                            }.reduce(Amounts::plus)
                    }
                BudgetExecutionResult(monthFigures(year, byMonth, true, judged), rangeFigure(byMonth, true, judged))
            }
        return BudgetExecutionResponse(
            year = year,
            fromMonth = fromMonth,
            toMonth = toMonth,
            preliminary = DashboardService.PRELIMINARY,
            version = versions.inForce?.let { BudgetExecutionVersion(it.id, it.number, reads.approvedAt(it)) },
            original = versions.original?.let { BudgetVersionRef(it.id, it.number) },
            sections = sections,
            result = result,
        )
    }

    private fun monthFigures(
        year: Int,
        byMonth: Map<Int, Amounts>,
        creditSide: Boolean,
        judged: Boolean,
    ): List<BudgetExecutionMonth> =
        byMonth.entries.sortedBy { it.key }.map { (m, a) ->
            val f = figure(a, creditSide, judged)
            BudgetExecutionMonth(YearMonth.of(year, m).toString(), f.original, f.budget, f.actual, f.variation, f.variationBp, f.favourable)
        }

    private fun rangeFigure(
        byMonth: Map<Int, Amounts>,
        creditSide: Boolean,
        judged: Boolean,
    ) = figure(byMonth.values.reduce(Amounts::plus), creditSide, judged)

    private companion object {
        /** [amount] of an account of [account]'s direction, in [section]'s direction: subtracted when the two differ. */
        fun toSection(
            account: IncomeSection,
            section: BudgetSection,
            amount: Long,
        ): Long = if (account.creditSide == section.creditSide) amount else -amount

        fun toSection(
            account: IncomeSection,
            section: BudgetSection,
            amounts: Amounts,
        ): Amounts = if (account.creditSide == section.creditSide) amounts else -amounts

        /** BR-REP-020: the variation, its basis points (BR-FIN-010's rounding) and whether it is favourable. */
        fun figure(
            a: Amounts,
            creditSide: Boolean,
            judged: Boolean,
        ): BudgetExecutionFigure {
            val variation = a.actual - a.budget
            return BudgetExecutionFigure(
                original = a.original,
                budget = a.budget,
                actual = a.actual,
                variation = variation,
                variationBp = StatementService.basisPoints(variation, a.budget),
                favourable =
                    if (!judged) {
                        null
                    } else if (creditSide) {
                        a.actual >= a.budget
                    } else {
                        a.actual <= a.budget
                    },
            )
        }
    }
}

/** UC-REP-016's parameters (E2). */
internal class BudgetExecutionQuery(
    request: HttpServletRequest,
    clock: Clock,
) {
    val year: Int
    val fromMonth: Int
    val toMonth: Int
    val accountId: UUID?

    init {
        val query = RepQuery(request, RepQuery.YEAR, FROM_MONTH, TO_MONTH, ACCOUNT_ID)
        val today = BusinessDate.today(clock)
        year = query.one(RepQuery.YEAR)?.let { integer(it, RepQuery.YEAR) } ?: today.year
        if (year < RepQuery.FIRST_DASHBOARD_DATE.year ||
            year > today.year + BudgetService.YEARS_AFTER
        ) {
            throw RepQuery.invalid(RepQuery.YEAR)
        }
        fromMonth = query.one(FROM_MONTH)?.let { month(it, FROM_MONTH) } ?: 1
        toMonth = query.one(TO_MONTH)?.let { month(it, TO_MONTH) } ?: if (year == today.year) today.monthValue else MONTHS
        if (fromMonth > toMonth) throw RepQuery.invalid(FROM_MONTH)
        accountId =
            query.one(ACCOUNT_ID)?.let {
                runCatching { UUID.fromString(it) }.getOrNull()?.takeIf { id -> id.toString() == it.lowercase() }
                    ?: throw RepQuery.invalid(ACCOUNT_ID)
            }
    }

    private fun integer(
        text: String,
        name: String,
    ): Int = text.takeIf { INTEGER.matches(it) }?.toIntOrNull() ?: throw RepQuery.invalid(name)

    private fun month(
        text: String,
        name: String,
    ): Int = integer(text, name).takeIf { it in 1..MONTHS } ?: throw RepQuery.invalid(name)

    companion object {
        const val FROM_MONTH = "fromMonth"
        const val TO_MONTH = "toMonth"
        const val ACCOUNT_ID = "accountId"
        private const val MONTHS = 12
        private val INTEGER = Regex("^[0-9]{1,4}$")
    }
}

/**
 * UC-REP-016 A3 as a file: per row and month in the screen's order, then each section's total and the result per month, audited
 * as `report.export`. No cap: a few hundred accounts by twelve months.
 */
@Service
internal class BudgetExecutionExport(
    private val execution: BudgetExecutionService,
    private val audit: AuditWriter,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun csv(
        query: BudgetExecutionQuery,
        session: CurrentSession,
    ): Csv {
        val report = execution.execution(query.year, query.fromMonth, query.toMonth, query.accountId)
        val csv = Csv().row("Sección", "Código", "Cuenta", "Mes", "Original", "Presupuesto", "Real", "Variación", "Var. %")

        fun line(
            section: String,
            code: String,
            name: String,
            m: BudgetExecutionMonth,
        ) {
            csv.row(
                section,
                code,
                name,
                m.month,
                m.original?.let(Csv::money),
                Csv.money(m.budget),
                Csv.money(m.actual),
                Csv.money(m.variation),
                m.variationBp?.let(Csv::money),
            )
        }
        report.sections.forEach { section ->
            val label = BudgetSection.valueOf(section.key).label
            section.rows.forEach { row -> row.months.forEach { line(label, row.account?.code ?: "", row.account?.name ?: UNBUDGETED, it) } }
            if (query.accountId == null) section.months.forEach { line(label, "", "Total ${label.lowercase()}", it) }
        }
        report.result?.months?.forEach { line("", "", "Resultado", it) }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after =
                    mapOf(
                        "report" to "budget-execution",
                        "format" to "csv",
                        "year" to report.year,
                        "fromMonth" to report.fromMonth,
                        "toMonth" to report.toMonth,
                    ),
            ),
        )
        return csv
    }

    private companion object {
        const val UNBUDGETED = "Sin presupuesto"
    }
}

/** UC-REP-016: `budget.read` (the annotation) and `report.read`, checked before the parameters (E1, then E2). */
@RestController
@Tag(name = "REP")
internal class BudgetExecutionController(
    private val execution: BudgetExecutionService,
    private val exports: BudgetExecutionExport,
    private val clock: Clock,
) {
    @RequiresPermission(RepPermissions.BUDGET_READ)
    @GetMapping(PATH, produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(
        operationId = "getBudgetExecution",
        summary = "UC-REP-016: Budget against actual (\"Presupuesto y ejecución\")",
        description = "Needs report.read besides budget.read (403 AUTH_FORBIDDEN otherwise)",
    )
    @Parameter(
        name = RepQuery.YEAR,
        `in` = ParameterIn.QUERY,
        description = "From 2026 to the next fiscal year; default the current one",
        schema = Schema(type = "integer"),
    )
    @Parameter(
        name = BudgetExecutionQuery.FROM_MONTH,
        `in` = ParameterIn.QUERY,
        description = "1..12; default 1",
        schema = Schema(type = "integer"),
    )
    @Parameter(
        name = BudgetExecutionQuery.TO_MONTH,
        `in` = ParameterIn.QUERY,
        description = "1..12, not before fromMonth; default the current month for the current year, else 12",
        schema = Schema(type = "integer"),
    )
    @Parameter(
        name = BudgetExecutionQuery.ACCOUNT_ID,
        `in` = ParameterIn.QUERY,
        description = "A posting account of families 4 to 6: its row alone (A2)",
        schema = Schema(type = "string", format = "uuid"),
    )
    fun execution(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): BudgetExecutionResponse {
        val query = query(request, session)
        return execution.execution(query.year, query.fromMonth, query.toMonth, query.accountId)
    }

    @Hidden
    @RequiresPermission(RepPermissions.BUDGET_READ)
    @GetMapping(PATH, produces = [Csv.MEDIA_TYPE_VALUE])
    fun executionCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val query = query(request, session)
        return exports
            .csv(query, session)
            .toResponse("presupuesto-y-ejecucion-${query.year}-%02d-%02d.csv".format(query.fromMonth, query.toMonth))
    }

    private fun query(
        request: HttpServletRequest,
        session: CurrentSession,
    ): BudgetExecutionQuery {
        if (RepPermissions.REPORT_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to RepPermissions.REPORT_READ))
        }
        return BudgetExecutionQuery(request, clock)
    }

    private companion object {
        const val PATH = "/api/v1/reports/budget-execution"
    }
}
