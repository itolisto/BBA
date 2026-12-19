package com.bbacore.reporting.rep

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.reporting.fin.ChartClassification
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
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth
import java.util.UUID

/**
 * The kinds of dimension a result can be read by (UC-DIM-001's path tokens). Each names the dimension table its values come from and
 * the journal line's column that carries them; regions are read through the line's branch (BR-ORG-001). Table and column come from
 * here, never from the client.
 */
internal enum class DimensionKind(
    val token: String,
    val table: String,
    val column: String,
    /** The kind in the CSV's file name (UC-REP-002 A2: `resultado-por-<slug>-<from>-<to>.csv`). */
    val slug: String,
) {
    REGIONS("regions", "region", "branch_id", "regiones"),
    BRANCHES("branches", "branch", "branch_id", "sucursales"),
    COST_CENTERS("cost-centers", "cost_center", "cost_center_id", "centros-de-costo"),
    BUSINESS_LINES("business-lines", "business_line", "business_line_id", "lineas-de-negocio"),
    PROJECTS("projects", "project", "project_id", "proyectos"),
    ;

    companion object {
        fun byToken(token: String): DimensionKind? = entries.firstOrNull { it.token == token }
    }
}

@Schema(description = "A value of the kind chosen")
internal data class DimensionValueRef(
    val id: UUID,
    val code: String,
    val name: String,
    val active: Boolean,
)

@Schema(description = "One value's columns (UC-REP-002, BR-REP-005); `value` null is \"Sin asignar\"")
internal data class ResultByDimensionRow(
    val value: DimensionValueRef?,
    @field:Schema(description = "Cents: NET_SALES, family 41 less the discounts, credit less debit (since slice 18b)") val netSales: Long,
    @field:Schema(description = "Cents: NET_SALES + OTHER_INCOME, credit less debit") val income: Long,
    @field:Schema(description = "Cents: COST_OF_SALES, debit less credit") val cost: Long,
    @field:Schema(description = "Cents: OPERATING_EXPENSES, debit less credit") val expenses: Long,
    @field:Schema(description = "Cents: FINANCIAL_INCOME - FINANCIAL_EXPENSES") val financial: Long,
    @field:Schema(description = "Cents: income - cost - expenses + financial") val result: Long,
    @field:Schema(description = "income x 10 000 / the total income, rounded half up; null when the total income is 0")
    val incomeShareBp: Long?,
)

@Schema(description = "The sums of the rows: UC-FIN-004's for the same range")
internal data class ResultByDimensionTotals(
    @field:Schema(description = "Cents: UC-FIN-004's NET_SALES for the range") val netSales: Long,
    val income: Long,
    val cost: Long,
    val expenses: Long,
    val financial: Long,
    val result: Long,
)

@Schema(description = "UC-REP-002: the result by dimension of a range of months")
internal data class ResultsByDimensionResponse(
    @field:Schema(allowableValues = ["regions", "branches", "cost-centers", "business-lines", "projects"]) val kind: String,
    val from: String,
    val to: String,
    @field:Schema(description = "True while BR-FIN-004 is Draft, as the income statement") val preliminary: Boolean,
    val rows: List<ResultByDimensionRow>,
    val totals: ResultByDimensionTotals,
)

/**
 * UC-REP-002 (BR-REP-005, BR-FIN-004): the journal lines of the range on accounts of families 4, 5 and 6, posted and voided alike
 * (BR-FIN-001), summed in SQL by the line's value of the kind and its account, then cut into the income statement's sections by the
 * account's code with UC-FIN-004's prefixes. The stored balances carry no dimension (ADR-0015, P8), so the lines are read; the plan
 * is measured in `ReportPlanTest` (UseCase-REP.md, "Entities").
 */
@Service
internal class ResultsByDimensionService(
    private val jdbc: JdbcClient,
) {
    /** One snapshot for the values, the lines and the totals. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun results(
        kind: DimensionKind,
        from: YearMonth,
        to: YearMonth,
    ): ResultsByDimensionResponse {
        val tenant = TenantContext.require()
        // A1: a year with no periods moved nothing; its lines are not read.
        val opened =
            jdbc
                .sql("SELECT count(*) FROM accounting_period WHERE tenant_id = :tenant AND year = :year")
                .param("tenant", tenant)
                .param("year", from.year)
                .query(Long::class.java)
                .single() > 0
        val byLineValue = if (opened) lines(kind, from, to) else emptyMap()
        val sums =
            if (kind == DimensionKind.REGIONS) {
                val regionOf = branchRegions()
                byLineValue.entries
                    .groupBy({ it.key?.let(regionOf::getValue) }, { it.value })
                    .mapValues { (_, sections) -> sections.reduce(Sections::plus) }
            } else {
                byLineValue
            }
        val chosen =
            values(kind)
                .filter { it.active || sums.containsKey(it.id) }
                .map { it to (sums[it.id] ?: Sections()) } + (null to (sums[null] ?: Sections()))
        val totalIncome = chosen.sumOf { it.second.income }
        val rows =
            chosen.map { (value, s) ->
                ResultByDimensionRow(value, s.netSales, s.income, s.cost, s.expenses, s.financial, s.result, share(s.income, totalIncome))
            }
        return ResultsByDimensionResponse(
            kind = kind.token,
            from = from.toString(),
            to = to.toString(),
            preliminary = PRELIMINARY,
            rows = rows,
            totals =
                ResultByDimensionTotals(
                    netSales = rows.sumOf { it.netSales },
                    income = rows.sumOf { it.income },
                    cost = rows.sumOf { it.cost },
                    expenses = rows.sumOf { it.expenses },
                    financial = rows.sumOf { it.financial },
                    result = rows.sumOf { it.result },
                ),
        )
    }

    /** The range's lines by their value of [kind]'s column (null: none) and their account, cut into the sections. */
    private fun lines(
        kind: DimensionKind,
        from: YearMonth,
        to: YearMonth,
    ): Map<UUID?, Sections> {
        val sums = mutableMapOf<UUID?, Sections>()
        jdbc
            .sql(linesSql(kind))
            .param("tenant", TenantContext.require())
            .param("first", from.atDay(1))
            .param("last", to.atEndOfMonth())
            .query { rs, _ ->
                val value = rs.getObject("value_id", UUID::class.java)
                sums[value] = (sums[value] ?: Sections()) + Sections.of(rs.getString("code"), rs.getLong("debit"), rs.getLong("credit"))
            }.list()
        return sums
    }

    /** Every value of [kind], by code then id (BR-REP-005's order; a branch's code begins with its region's). */
    private fun values(kind: DimensionKind): List<DimensionValueRef> =
        jdbc
            .sql("SELECT id, code, name, active FROM ${kind.table} WHERE tenant_id = :tenant ORDER BY code, id")
            .param("tenant", TenantContext.require())
            .query { rs, _ ->
                DimensionValueRef(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name"), rs.getBoolean("active"))
            }.list()

    /** Each branch's region (BR-ORG-001): tens of rows. */
    private fun branchRegions(): Map<UUID, UUID> =
        jdbc
            .sql("SELECT id, region_id FROM branch WHERE tenant_id = :tenant ORDER BY id")
            .param("tenant", TenantContext.require())
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getObject("region_id", UUID::class.java) }
            .list()
            .toMap()

    /** The columns of BR-REP-005, in cents. */
    internal data class Sections(
        val netSales: Long = 0,
        val income: Long = 0,
        val cost: Long = 0,
        val expenses: Long = 0,
        val financial: Long = 0,
    ) {
        val result: Long get() = income - cost - expenses + financial

        operator fun plus(other: Sections) =
            Sections(
                netSales + other.netSales,
                income + other.income,
                cost + other.cost,
                expenses + other.expenses,
                financial + other.financial,
            )

        companion object {
            /**
             * One account's [debit] and [credit] in its section of UC-FIN-004: family 4 is NET_SALES (family 41, its discounts
             * included) plus OTHER_INCOME; family 5 COST_OF_SALES; family 6 OPERATING_EXPENSES but for the accounts under the two
             * financial prefixes, whose credit less debit is FINANCIAL_INCOME - FINANCIAL_EXPENSES.
             */
            fun of(
                code: String,
                debit: Long,
                credit: Long,
            ): Sections = ChartClassification.section(code)?.let { bySection(it, debit, credit) } ?: byCode(code, debit, credit)

            /** The sections of an account that names its own (an own chart, V338:Q14); the same cut as the income statement's. */
            private fun bySection(
                section: IncomeSection,
                debit: Long,
                credit: Long,
            ): Sections =
                when (section) {
                    IncomeSection.GROSS_SALES, IncomeSection.SALES_DISCOUNTS -> Sections(netSales = credit - debit, income = credit - debit)
                    IncomeSection.OTHER_INCOME -> Sections(income = credit - debit)
                    IncomeSection.COST_OF_SALES -> Sections(cost = debit - credit)
                    IncomeSection.FINANCIAL_INCOME, IncomeSection.FINANCIAL_EXPENSES -> Sections(financial = credit - debit)
                    IncomeSection.OPERATING_EXPENSES -> Sections(expenses = debit - credit)
                }

            private fun byCode(
                code: String,
                debit: Long,
                credit: Long,
            ): Sections =
                when {
                    code.startsWith(NET_SALES_FAMILY) -> Sections(netSales = credit - debit, income = credit - debit)
                    code.startsWith("4") -> Sections(income = credit - debit)
                    code.startsWith("5") -> Sections(cost = debit - credit)
                    code.startsWith(StatementService.FINANCIAL_EXPENSES) || code.startsWith(StatementService.FINANCIAL_INCOME) ->
                        Sections(financial = credit - debit)
                    code.startsWith("6") -> Sections(expenses = debit - credit)
                    else -> error("account $code is not of families 4 to 6")
                }
        }
    }

    internal companion object {
        /** BR-FIN-004's NET_SALES: family 41, its discounts included (credit less debit nets them out). */
        private const val NET_SALES_FAMILY = "41"

        /** BR-FIN-004 is Draft: preliminary, as the income statement. */
        const val PRELIMINARY = true
        private const val BASIS_POINTS = 10_000L

        /** [income] in basis points of [total], half up, exact (income x 10 000 can pass a Long's range); null when [total] is 0. */
        fun share(
            income: Long,
            total: Long,
        ): Long? =
            if (total == 0L) {
                null
            } else {
                BigDecimal
                    .valueOf(income)
                    .multiply(BigDecimal.valueOf(BASIS_POINTS))
                    .divide(BigDecimal.valueOf(total), 0, RoundingMode.HALF_UP)
                    .longValueExact()
            }

        /**
         * The lines of a range of whole months on accounts of families 4 to 6, summed by [kind]'s column (from the enum, never the client) and account.
         * An entry's date lies in its period (the entry's guard), so the dates of the range are its periods' lines exactly.
         */
        fun linesSql(kind: DimensionKind): String {
            val column = kind.column
            return "SELECT l.$column AS value_id, a.code, sum(l.debit)::bigint AS debit, sum(l.credit)::bigint AS credit " +
                "FROM journal_entry_line l JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id " +
                "WHERE l.tenant_id = :tenant AND l.entry_date BETWEEN :first AND :last AND NOT l.closing " +
                "AND a.family IN ('INCOME', 'COST', 'EXPENSE') " +
                "GROUP BY l.$column, a.code ORDER BY a.code, l.$column NULLS LAST"
        }
    }
}

/** UC-REP-002 A2 as a file: one row per value, "Sin asignar" and the totals, audited as `report.export`. No cap: tens of rows. */
@Service
internal class ResultsByDimensionExport(
    private val results: ResultsByDimensionService,
    private val audit: AuditWriter,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun results(
        kind: DimensionKind,
        from: YearMonth,
        to: YearMonth,
        session: CurrentSession,
    ): Csv {
        val report = results.results(kind, from, to)
        val csv = Csv().row("Código", "Nombre", "Ingresos", "% participación", "Costos", "Gastos", "Financieros", "Resultado")
        report.rows.forEach {
            csv.row(
                it.value?.code ?: "",
                it.value?.name ?: UNASSIGNED,
                Csv.money(it.income),
                it.incomeShareBp?.let(Csv::money),
                Csv.money(it.cost),
                Csv.money(it.expenses),
                Csv.money(it.financial),
                Csv.money(it.result),
            )
        }
        report.totals.let {
            csv.row(
                "",
                "Gran total",
                Csv.money(it.income),
                if (it.income != 0L) Csv.money(FULL_SHARE_BP) else null,
                Csv.money(it.cost),
                Csv.money(it.expenses),
                Csv.money(it.financial),
                Csv.money(it.result),
            )
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after =
                    mapOf(
                        "report" to "results-by-dimension",
                        "format" to "csv",
                        "kind" to kind.token,
                        "from" to from.toString(),
                        "to" to to.toString(),
                    ),
            ),
        )
        return csv
    }

    private companion object {
        const val UNASSIGNED = "Sin asignar"

        /** 100.00 %: basis points written as a percentage with two places are cents of a percent. */
        const val FULL_SHARE_BP = 10_000L
    }
}

/** UC-REP-002. */
@RestController
@Tag(name = "REP")
internal class ResultsByDimensionController(
    private val results: ResultsByDimensionService,
    private val exports: ResultsByDimensionExport,
) {
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping(PATH, produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getResultsByDimension", summary = "UC-REP-002: Result by dimension for a range of months")
    @Parameter(
        name = RepQuery.KIND,
        `in` = ParameterIn.QUERY,
        required = true,
        schema =
            Schema(
                type = "string",
                allowableValues = ["regions", "branches", "cost-centers", "business-lines", "projects"],
            ),
    )
    @Parameter(name = RepQuery.FROM, `in` = ParameterIn.QUERY, required = true, description = "YYYY-MM", schema = Schema(type = "string"))
    @Parameter(
        name = RepQuery.TO,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "YYYY-MM, same year as `from`",
        schema = Schema(type = "string"),
    )
    fun results(request: HttpServletRequest): ResultsByDimensionResponse {
        val query = RepQuery(request, RepQuery.KIND, RepQuery.FROM, RepQuery.TO)
        val kind = query.kind()
        val (from, to) = query.months()
        return results.results(kind, from, to)
    }

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping(PATH, produces = [Csv.MEDIA_TYPE_VALUE])
    fun resultsCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val query = RepQuery(request, RepQuery.KIND, RepQuery.FROM, RepQuery.TO)
        val kind = query.kind()
        val (from, to) = query.months()
        return exports.results(kind, from, to, session).toResponse("resultado-por-${kind.slug}-$from-$to.csv")
    }

    private companion object {
        const val PATH = "/api/v1/reports/results-by-dimension"
    }
}
