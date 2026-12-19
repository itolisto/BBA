package com.bbacore.reporting.rep

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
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
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** BR-REP-023's rows an account's lines fall in; the sums (net sales, cost of sales, the results) are computed from them. */
internal enum class MatrixRow {
    GOODS_SALES,
    SERVICES_SALES,
    RETURNS_AND_DISCOUNTS,

    /** Family 41 outside 41101 and 41102: in net sales, in neither goods nor services (the V41 chart has none; BR-REP-023). */
    OTHER_SALES,
    PRODUCT_COST,
    SERVICE_COST,
    OTHER_COSTS,
    OPERATING_EXPENSES,
    ;

    /** Whether the row's amount is credit less debit (income) rather than debit less credit. */
    val creditSide: Boolean get() = this in setOf(GOODS_SALES, SERVICES_SALES, OTHER_SALES)

    companion object {
        /**
         * BR-REP-023's row of an account of families 4 to 6 by its code, with the income statement's prefixes; null for what lies
         * below the operating result (other income, family 4 outside 41, and the financial accounts of family 6).
         */
        fun of(code: String): MatrixRow? = ChartClassification.section(code)?.let(::ofSection) ?: byCode(code)

        /**
         * The row of an account that names its own section (an own chart, V338:Q14): its sales are other sales (it has no goods or
         * services split), its cost of sales other costs, its operating expenses themselves; the rest lies below the operating result.
         */
        private fun ofSection(section: IncomeSection): MatrixRow? =
            when (section) {
                IncomeSection.GROSS_SALES -> OTHER_SALES
                IncomeSection.SALES_DISCOUNTS -> RETURNS_AND_DISCOUNTS
                IncomeSection.COST_OF_SALES -> OTHER_COSTS
                IncomeSection.OPERATING_EXPENSES -> OPERATING_EXPENSES
                IncomeSection.OTHER_INCOME, IncomeSection.FINANCIAL_INCOME, IncomeSection.FINANCIAL_EXPENSES -> null
            }

        private fun byCode(code: String): MatrixRow? =
            when {
                StatementService.SALES_DISCOUNTS.any(code::startsWith) -> RETURNS_AND_DISCOUNTS
                code.startsWith(GOODS) -> GOODS_SALES
                code.startsWith(SERVICES) -> SERVICES_SALES
                code.startsWith(SALES) -> OTHER_SALES
                code.startsWith("4") -> null
                code.startsWith(PRODUCTS_COST) -> PRODUCT_COST
                code.startsWith(SERVICES_COST) -> SERVICE_COST
                code.startsWith("5") -> OTHER_COSTS
                code.startsWith(StatementService.FINANCIAL_EXPENSES) || code.startsWith(StatementService.FINANCIAL_INCOME) -> null
                code.startsWith("6") -> OPERATING_EXPENSES
                else -> null
            }

        private const val SALES = "41"
        private const val GOODS = "41101"
        private const val SERVICES = "41102"
        private const val PRODUCTS_COST = "51101"
        private const val SERVICES_COST = "51102"
    }
}

@Schema(description = "A business line (`business_line`)")
internal data class BusinessLineRef(
    val id: UUID,
    val code: String,
    val name: String,
    val active: Boolean,
)

@Schema(description = "BR-REP-023's 13 rows of one column, in cents; the margin and the share in basis points, null when empty")
internal data class MatrixFigures(
    @field:Schema(description = "(1) 41101 less 4110105, credit less debit") val goodsSales: Long,
    @field:Schema(description = "(2) 41102 less 4110205") val servicesSales: Long,
    @field:Schema(description = "(3) 4110105 and 4110205, debit less credit") val returnsAndDiscounts: Long,
    @field:Schema(description = "(4) NET_SALES") val netSales: Long,
    @field:Schema(description = "(5) 51101, debit less credit") val productCost: Long,
    @field:Schema(description = "(6) 51102") val serviceCost: Long,
    @field:Schema(description = "(7) family 5 outside 51101 and 51102") val otherCosts: Long,
    @field:Schema(description = "(8) COST_OF_SALES") val costOfSales: Long,
    @field:Schema(description = "(9) GROSS_PROFIT") val grossProfit: Long,
    @field:Schema(description = "(10) OPERATING_EXPENSES") val operatingExpenses: Long,
    @field:Schema(description = "(11) OPERATING_RESULT") val operatingResult: Long,
    @field:Schema(description = "(12) operating result x 10 000 / net sales, half away from zero; null when net sales are 0 or below")
    val operatingMarginBp: Long?,
    @field:Schema(description = "(13) the column's net sales x 10 000 / the company's; null when the company's are 0 or below")
    val salesShareBp: Long?,
)

@Schema(description = "One column of the matrix: a business line, or \"Sin línea asignada\" when `line` is null")
internal data class MatrixColumn(
    val line: BusinessLineRef?,
    val figures: MatrixFigures,
)

@Schema(description = "An account with movement in the range: its BR-REP-023 row and its amount per column, in the row's sign")
internal data class MatrixAccount(
    val code: String,
    val name: String,
    val row: MatrixRow,
    @field:Schema(description = "Cents, one per column in `columns`' order") val amounts: List<Long>,
    @field:Schema(description = "Cents, the amounts' sum") val total: Long,
)

@Schema(description = "UC-REP-018: the business-line matrix of a board's range")
internal data class BusinessLineMatrixResponse(
    val year: Int,
    val month: Int?,
    val from: LocalDate,
    @field:Schema(description = "The range's end, cut at today") val to: LocalDate,
    @field:Schema(description = "True while BR-FIN-004 and BR-REP-023 are Draft") val preliminary: Boolean,
    @field:Schema(description = "The active lines and the inactive ones with lines in the range by code, then \"Sin línea asignada\"")
    val columns: List<MatrixColumn>,
    @field:Schema(description = "The company's figures: UC-FIN-004's sections for the range") val total: MatrixFigures,
    @field:Schema(description = "With `accounts=true`, each account with movement by code; null otherwise") val accounts:
        List<MatrixAccount>?,
)

@Schema(description = "One line of the table by business line (BR-REP-023's rows 4, 8, 10, 11 and 12)")
internal data class ByLineRow(
    @field:Schema(description = "Null: \"Sin línea asignada\"") val line: BusinessLineRef?,
    @field:Schema(description = "Cents") val netSales: Long,
    @field:Schema(description = "Cents") val costOfSales: Long,
    @field:Schema(description = "Cents") val operatingExpenses: Long,
    @field:Schema(description = "Cents") val operatingResult: Long,
    @field:Schema(description = "Basis points, null when net sales are 0 or below") val operatingMarginBp: Long?,
)

@Schema(description = "The table by business line of the boards: UC-REP-018's matrix cut to five columns, with the company's total")
internal data class ByLineTable(
    val rows: List<ByLineRow>,
    val total: ByLineRow,
)

/**
 * UC-REP-018 (BR-REP-023): the journal lines of a board's range on families 4 to 6, posted and voided alike (BR-FIN-001), summed in
 * SQL by the line's business line and its account ([LINES_SQL], UC-REP-002's read grouped by business line), then put in their rows
 * by the account's code with the income statement's prefixes. The table by business line of the four boards is this matrix cut to
 * five columns ([byLine]), so the two never differ.
 */
@Service
internal class BusinessLineMatrixService(
    private val jdbc: JdbcClient,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun matrix(
        range: BoardRange,
        withAccounts: Boolean,
    ): BusinessLineMatrixResponse {
        val lines = lines(range)
        val sums = lines.groupBy { it.line }.mapValues { (_, accounts) -> Rows.of(accounts) }
        val columns: List<BusinessLineRef?> = businessLines().filter { it.active || sums.containsKey(it.id) } + null
        val company = sums.values.fold(Rows()) { a, b -> a + b }
        val companySales = company.netSales
        return BusinessLineMatrixResponse(
            year = range.year,
            month = range.month,
            from = range.from,
            to = range.to,
            preliminary = DashboardService.PRELIMINARY,
            columns = columns.map { MatrixColumn(it, (sums[it?.id] ?: Rows()).figures(companySales)) },
            total = company.figures(companySales),
            accounts = if (withAccounts) accounts(lines, columns.map { it?.id }) else null,
        )
    }

    /** The table by business line (`byLine`) of UC-REP-003, UC-REP-005, UC-REP-008 and UC-REP-009, in the caller's transaction. */
    fun byLine(range: BoardRange): ByLineTable {
        val matrix = matrix(range, withAccounts = false)
        return ByLineTable(matrix.columns.map { row(it.line, it.figures) }, row(null, matrix.total))
    }

    private fun row(
        line: BusinessLineRef?,
        f: MatrixFigures,
    ) = ByLineRow(line, f.netSales, f.costOfSales, f.operatingExpenses, f.operatingResult, f.operatingMarginBp)

    private class AccountLines(
        val line: UUID?,
        val code: String,
        val name: String,
        val row: MatrixRow,
        val amount: Long,
    )

    private fun lines(range: BoardRange): List<AccountLines> =
        jdbc
            .sql(LINES_SQL)
            .param("tenant", TenantContext.require())
            .param("first", range.from)
            .param("last", range.to)
            .query { rs, _ ->
                val code = rs.getString("code")
                val row = MatrixRow.of(code) ?: return@query null
                val debit = rs.getLong("debit")
                val credit = rs.getLong("credit")
                AccountLines(
                    line = rs.getObject("line_id", UUID::class.java),
                    code = code,
                    name = rs.getString("name"),
                    row = row,
                    amount = if (row.creditSide) credit - debit else debit - credit,
                )
            }.list()
            .filterNotNull()

    private fun accounts(
        lines: List<AccountLines>,
        columns: List<UUID?>,
    ): List<MatrixAccount> =
        lines
            .groupBy { it.code }
            .toSortedMap()
            .map { (code, byLine) ->
                val amount = byLine.groupBy { it.line }.mapValues { (_, l) -> l.sumOf { it.amount } }
                val amounts = columns.map { amount[it] ?: 0L }
                MatrixAccount(code, byLine.first().name, byLine.first().row, amounts, amounts.sum())
            }

    private fun businessLines(): List<BusinessLineRef> =
        jdbc
            .sql(BUSINESS_LINES_SQL)
            .param("tenant", TenantContext.require())
            .query { rs, _ ->
                BusinessLineRef(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name"), rs.getBoolean("active"))
            }.list()

    /** One column's sums by BR-REP-023's row, in cents. */
    private data class Rows(
        val goods: Long = 0,
        val services: Long = 0,
        val returns: Long = 0,
        val otherSales: Long = 0,
        val productCost: Long = 0,
        val serviceCost: Long = 0,
        val otherCosts: Long = 0,
        val operating: Long = 0,
    ) {
        val netSales: Long get() = goods + services + otherSales - returns

        operator fun plus(o: Rows) =
            Rows(
                goods + o.goods,
                services + o.services,
                returns + o.returns,
                otherSales + o.otherSales,
                productCost + o.productCost,
                serviceCost + o.serviceCost,
                otherCosts + o.otherCosts,
                operating + o.operating,
            )

        fun figures(companySales: Long): MatrixFigures {
            val cost = productCost + serviceCost + otherCosts
            val gross = netSales - cost
            val result = gross - operating
            return MatrixFigures(
                goodsSales = goods,
                servicesSales = services,
                returnsAndDiscounts = returns,
                netSales = netSales,
                productCost = productCost,
                serviceCost = serviceCost,
                otherCosts = otherCosts,
                costOfSales = cost,
                grossProfit = gross,
                operatingExpenses = operating,
                operatingResult = result,
                operatingMarginBp = Threshold.basisPoints(result, netSales),
                salesShareBp = Threshold.basisPoints(netSales, companySales),
            )
        }

        companion object {
            fun of(lines: List<AccountLines>): Rows =
                lines.fold(Rows()) { sum, l ->
                    sum +
                        when (l.row) {
                            MatrixRow.GOODS_SALES -> Rows(goods = l.amount)
                            MatrixRow.SERVICES_SALES -> Rows(services = l.amount)
                            MatrixRow.RETURNS_AND_DISCOUNTS -> Rows(returns = l.amount)
                            MatrixRow.OTHER_SALES -> Rows(otherSales = l.amount)
                            MatrixRow.PRODUCT_COST -> Rows(productCost = l.amount)
                            MatrixRow.SERVICE_COST -> Rows(serviceCost = l.amount)
                            MatrixRow.OTHER_COSTS -> Rows(otherCosts = l.amount)
                            MatrixRow.OPERATING_EXPENSES -> Rows(operating = l.amount)
                        }
                }
        }
    }

    internal companion object {
        /**
         * UC-REP-002's statement ([ResultsByDimensionService.linesSql]) grouped by the business line and the account: the lines of
         * `:first` to `:last` on accounts of families 4 to 6. No index leads with the date: a month is read account by account through
         * `journal_entry_line_account_book_idx`, a year by a scan of the tenant's lines, as UC-REP-002's year read (55-71 ms at three
         * years of a busy tenant, accepted by the user 2026-11-30; `ReportPlanTest`).
         */
        const val LINES_SQL =
            "SELECT l.business_line_id AS line_id, a.code, a.name, sum(l.debit)::bigint AS debit, sum(l.credit)::bigint AS credit " +
                "FROM journal_entry_line l JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id " +
                "WHERE l.tenant_id = :tenant AND l.entry_date BETWEEN :first AND :last AND NOT l.closing " +
                "AND a.family IN ('INCOME', 'COST', 'EXPENSE') " +
                "GROUP BY l.business_line_id, a.code, a.name ORDER BY a.code, l.business_line_id NULLS LAST"

        /** `business_line`'s `(tenant_id, code)`: tens of rows. */
        const val BUSINESS_LINES_SQL = "SELECT id, code, name, active FROM business_line WHERE tenant_id = :tenant ORDER BY code, id"
    }
}

/** UC-REP-018 A2 as a file: the 13 rows and, with the accounts, one row per account; audited as `report.export`. No cap. */
@Service
internal class BusinessLineMatrixExport(
    private val matrices: BusinessLineMatrixService,
    private val audit: AuditWriter,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun matrix(
        range: BoardRange,
        withAccounts: Boolean,
        session: CurrentSession,
    ): Csv {
        val m = matrices.matrix(range, withAccounts)
        val all = m.columns.map { it.figures } + m.total
        val csv =
            Csv().row(
                "Concepto",
                *m.columns
                    .map {
                        it.line?.let { l ->
                            "${l.code} ${l.name}"
                        } ?: UNASSIGNED
                    }.toTypedArray(),
                "Total",
            )
        ROWS.forEach { (label, figure) ->
            csv.row(label, *all.map { f -> figure(f)?.let(Csv::money) }.toTypedArray())
        }
        m.accounts?.forEach { a ->
            csv.row("${a.code} ${a.name}", *(a.amounts + a.total).map(Csv::money).toTypedArray())
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after =
                    mapOf(
                        "report" to "business-line-matrix",
                        "format" to "csv",
                        "year" to range.year,
                        "month" to range.month,
                        "accounts" to withAccounts,
                    ),
            ),
        )
        return csv
    }

    private companion object {
        const val UNASSIGNED = "Sin línea asignada"

        /** The 13 rows' labels (V231 L28835-28840); the margin and the share in basis points, written as a percentage with two places. */
        val ROWS: List<Pair<String, (MatrixFigures) -> Long?>> =
            listOf(
                "Ventas de bienes" to { f -> f.goodsSales },
                "Ventas de servicios y arrendamientos" to { f -> f.servicesSales },
                "Devoluciones y descuentos" to { f -> f.returnsAndDiscounts },
                "Ventas netas" to { f -> f.netSales },
                "Costo de los productos" to { f -> f.productCost },
                "Costo de los servicios" to { f -> f.serviceCost },
                "Otros costos" to { f -> f.otherCosts },
                "Costo de ventas" to { f -> f.costOfSales },
                "Utilidad bruta" to { f -> f.grossProfit },
                "Gastos operativos" to { f -> f.operatingExpenses },
                "Resultado operativo" to { f -> f.operatingResult },
                "Margen operativo" to { f -> f.operatingMarginBp },
                "Participación en ventas" to { f -> f.salesShareBp },
            )
    }
}

/** UC-REP-018. */
@RestController
@Tag(name = "REP")
internal class BusinessLineMatrixController(
    private val matrices: BusinessLineMatrixService,
    private val exports: BusinessLineMatrixExport,
    private val clock: Clock,
) {
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping(PATH, produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getBusinessLineMatrix", summary = "UC-REP-018: Business-line matrix (\"Rentabilidad por línea de negocio\")")
    @Parameter(name = RepQuery.YEAR, `in` = ParameterIn.QUERY, description = BOARD_YEAR_DOC, schema = Schema(type = "integer"))
    @Parameter(name = RepQuery.MONTH, `in` = ParameterIn.QUERY, description = BOARD_MONTH_DOC, schema = Schema(type = "integer"))
    @Parameter(
        name = ACCOUNTS,
        `in` = ParameterIn.QUERY,
        description = "true adds the accounts with movement; default false",
        schema = Schema(type = "boolean"),
    )
    fun matrix(request: HttpServletRequest): BusinessLineMatrixResponse {
        val (range, withAccounts) = parse(request)
        return matrices.matrix(range, withAccounts)
    }

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping(PATH, produces = [Csv.MEDIA_TYPE_VALUE])
    fun matrixCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val (range, withAccounts) = parse(request)
        val name = "rentabilidad-por-linea-${range.year}" + (range.month?.let { "-%02d".format(it) } ?: "") + ".csv"
        return exports.matrix(range, withAccounts, session).toResponse(name)
    }

    private fun parse(request: HttpServletRequest): Pair<BoardRange, Boolean> {
        val query = RepQuery(request, RepQuery.YEAR, RepQuery.MONTH, ACCOUNTS)
        val range = query.boardRange(BusinessDate.today(clock))
        val accounts =
            when (query.one(ACCOUNTS)) {
                null, "false" -> false
                "true" -> true
                else -> throw RepQuery.invalid(ACCOUNTS)
            }
        return range to accounts
    }

    private companion object {
        const val PATH = "/api/v1/reports/business-line-matrix"
        const val ACCOUNTS = "accounts"
    }
}
