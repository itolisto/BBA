package com.bbacore.reporting.rep

import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.api.PayablesTotal
import com.bbacore.reporting.fin.AccountInfo
import com.bbacore.reporting.fin.FinData
import com.bbacore.reporting.fin.InventoryBookService
import com.bbacore.reporting.fin.PostingBalance
import com.bbacore.reporting.fin.RepPermissions
import com.bbacore.reporting.fin.StatementService
import com.bbacore.sales.api.ReceivablesTotal
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

// ---- who sees what (BR-REP-008, BR-REP-009) ------------------------------------------------------------------------

/** The codes of the modules below whose data the dashboards show (PERMISSIONS.md); each module declares its own. */
internal object RepCodes {
    const val BANK_READ = "bank.read"
    const val SALE_READ = "sale.read"
    const val SALE_CREATE = "sale.create"
    const val SALE_VOID = "sale.void"
    const val SUPPLIER_INVOICE_READ = "supplier_invoice.read"
    const val SUPPLIER_INVOICE_APPROVE = "supplier_invoice.approve"
    const val PAYMENT_READ = "payment.read"
    const val PAYMENT_APPROVE = "payment.approve"
    const val STOCK_READ = "stock.read"
    const val STOCK_COST_READ = "stock_cost.read"
    const val PERIOD_READ = "period.read"
    const val PERIOD_CLOSE = "period.close"
    const val PERIOD_REOPEN = "period.reopen"
    const val CASH_READ = "cash.read"
    const val CASH_OPERATE = "cash.operate"
    const val DTE_IMPORT_READ = "dte_import.read"
    const val DTE_IMPORT_CREATE = "dte_import.create"
    const val SUPPLIER_READ = "supplier.read"
    const val SUPPLIER_REVIEW = "supplier.review"
    const val SUPPLIER_APPROVE = "supplier.approve"
    const val CUSTOMER_READ = "customer.read"
    const val CUSTOMER_REVIEW = "customer.review"
    const val CUSTOMER_APPROVE = "customer.approve"
    const val PURCHASE_ORDER_READ = "purchase_order.read"
    const val PURCHASE_ORDER_CREATE = "purchase_order.create"
    const val PURCHASE_ORDER_REVIEW = "purchase_order.review"
    const val PURCHASE_ORDER_APPROVE = "purchase_order.approve"
    const val PURCHASE_ORDER_APPROVE_UNLIMITED = "purchase_order.approve_unlimited"
    const val STOCK_TRANSFER_READ = "stock_transfer.read"
    const val STOCK_TRANSFER_CREATE = "stock_transfer.create"
    const val STOCK_TRANSFER_APPROVE = "stock_transfer.approve"
    const val FIXED_ASSET_READ = "fixed_asset.read"
    const val FIXED_ASSET_MOVE = "fixed_asset.move"
    const val STOCK_ADJUSTMENT_READ = "stock_adjustment.read"
    const val STOCK_ADJUSTMENT_APPROVE = "stock_adjustment.approve"
    const val JOURNAL_READ = "journal.read"
    const val AUDIT_READ = "audit.read"
}

/**
 * Every tile of UC-REP-003, line of UC-REP-004 and section of UC-REP-006 with the codes that show it (BR-REP-008, BR-REP-009): all of
 * [all], and one of [anyOf] when it is not empty. [mayRead] is the one gate every part goes through; a part it refuses is not
 * computed at all. The tables are the use cases' ("The tiles", "The lines", the control centre's sections).
 */
internal enum class Part(
    val all: Set<String>,
    val anyOf: Set<String> = emptySet(),
) {
    // UC-REP-003, the tiles.
    RESULTS(setOf(RepPermissions.REPORT_READ)),
    LIQUIDITY(setOf(RepPermissions.REPORT_READ)),

    /**
     * "Caja y bancos" is ledger balances (since slice 18b every posting account under 111, F-1 b), which the bank accounts screen
     * shows only with `report.read`: so `bank.read` and `report.read` (user, 2026-11-30, L1: nothing widened; the coordinator's
     * reading).
     */
    CASH_AND_BANKS(setOf(RepCodes.BANK_READ, RepPermissions.REPORT_READ)),
    RECEIVABLES(setOf(RepCodes.SALE_READ)),
    PAYABLES(setOf(RepCodes.SUPPLIER_INVOICE_READ)),

    /** The payables before today are UC-PAY-005's total, which needs that use case's own code too. */
    PAYABLES_AGING(setOf(RepCodes.SUPPLIER_INVOICE_READ, RepCodes.PAYMENT_READ)),
    INVENTORY(setOf(RepCodes.STOCK_READ, RepCodes.STOCK_COST_READ)),

    /** The stock's value before today is UC-INV-007's total, the inventory book's, which needs `report.read` too (user, 2026-11-30). */
    INVENTORY_AT_DATE(setOf(RepCodes.STOCK_READ, RepCodes.STOCK_COST_READ, RepPermissions.REPORT_READ)),

    // UC-REP-004, the lines.
    SUPPLIER_VALIDATION(setOf(RepCodes.SUPPLIER_REVIEW, RepCodes.SUPPLIER_READ)),
    SUPPLIER_APPROVAL(setOf(RepCodes.SUPPLIER_APPROVE, RepCodes.SUPPLIER_READ)),
    CUSTOMER_VALIDATION(setOf(RepCodes.CUSTOMER_REVIEW, RepCodes.CUSTOMER_READ)),
    CUSTOMER_APPROVAL(setOf(RepCodes.CUSTOMER_APPROVE, RepCodes.CUSTOMER_READ)),
    PURCHASE_ORDER_REVIEW(setOf(RepCodes.PURCHASE_ORDER_REVIEW, RepCodes.PURCHASE_ORDER_READ)),
    PURCHASE_ORDER_AUTHORIZATION(setOf(RepCodes.PURCHASE_ORDER_APPROVE, RepCodes.PURCHASE_ORDER_READ)),

    /** Slice 12c: one line for a revision at either step, as its one list shows them (user, 2026-12-07). */
    PURCHASE_ORDER_REVISION(
        setOf(RepCodes.PURCHASE_ORDER_READ),
        anyOf = setOf(RepCodes.PURCHASE_ORDER_REVIEW, RepCodes.PURCHASE_ORDER_APPROVE),
    ),
    SUPPLIER_INVOICE_AUTHORIZATION(setOf(RepCodes.SUPPLIER_INVOICE_APPROVE, RepCodes.SUPPLIER_INVOICE_READ)),
    PAYMENT_APPROVAL(setOf(RepCodes.PAYMENT_APPROVE, RepCodes.PAYMENT_READ)),

    /** Slice 18c (BR-REP-016): the budget versions in approval another holder of `budget.approve` decides. */
    BUDGET_APPROVAL(setOf(RepPermissions.BUDGET_APPROVE, RepPermissions.BUDGET_READ)),
    STOCK_TRANSFER_APPROVAL(setOf(RepCodes.STOCK_TRANSFER_APPROVE, RepCodes.STOCK_TRANSFER_READ)),

    /** Slice 19b (BR-AST-016): the assets' movements another holder of `fixed_asset.move` decides. */
    FIXED_ASSET_MOVEMENT_APPROVAL(setOf(RepCodes.FIXED_ASSET_MOVE, RepCodes.FIXED_ASSET_READ)),

    /** Slice 17-adj (user, 2026-12-08): the stock adjustments another holder of `stock_adjustment.approve` decides. */
    STOCK_ADJUSTMENT_APPROVAL(setOf(RepCodes.STOCK_ADJUSTMENT_APPROVE, RepCodes.STOCK_ADJUSTMENT_READ)),
    CASH_CLOSE_REVIEW(setOf(RepCodes.CASH_READ, RepCodes.CASH_OPERATE)),

    /** Slice 13a (BR-PER-010, c-73 b): the previous month still open from the 20th. */
    PERIOD_CLOSE_DUE(setOf(RepCodes.PERIOD_CLOSE, RepCodes.PERIOD_READ)),

    /** Slice 13a (BR-PER-009): the reopening requests another holder of `period.reopen` decides. */
    PERIOD_REOPEN_APPROVAL(setOf(RepCodes.PERIOD_REOPEN, RepCodes.PERIOD_READ)),
    SALE_FEL_PENDING(setOf(RepCodes.SALE_CREATE, RepCodes.SALE_READ)),
    SALE_FEL_REJECTED(setOf(RepCodes.SALE_CREATE, RepCodes.SALE_READ)),
    SALE_VOID_PENDING(setOf(RepCodes.SALE_VOID, RepCodes.SALE_READ)),
    DTE_ALERTS(setOf(RepCodes.DTE_IMPORT_CREATE, RepCodes.DTE_IMPORT_READ, RepCodes.SUPPLIER_INVOICE_READ)),
    LOW_STOCK(setOf(RepCodes.STOCK_READ), anyOf = setOf(RepCodes.PURCHASE_ORDER_CREATE, RepCodes.STOCK_TRANSFER_CREATE)),

    // UC-REP-006, the sections (under report.read, which the endpoint requires).

    /** The periods with their holds: the holds reach `period.read` only with `report.read`, which the endpoint requires (user, 2026-11-30). */
    PERIODS(setOf(RepCodes.PERIOD_READ, RepPermissions.REPORT_READ)),
    BALANCE_CHECK(setOf(RepPermissions.REPORT_READ)),
    SALES(setOf(RepCodes.SALE_READ)),
    CASH_REVIEWS(setOf(RepCodes.CASH_READ)),
    BANK_STATEMENTS(setOf(RepCodes.BANK_READ)),
    DTE_BATCHES(setOf(RepCodes.DTE_IMPORT_READ, RepCodes.SUPPLIER_INVOICE_READ)),
    ROUNDS_SUPPLIER(setOf(RepCodes.SUPPLIER_READ)),
    ROUNDS_CUSTOMER(setOf(RepCodes.CUSTOMER_READ)),
    ROUNDS_PURCHASE_ORDER(setOf(RepCodes.PURCHASE_ORDER_READ)),
    ROUNDS_PAYMENT(setOf(RepCodes.PAYMENT_READ)),
    ROUNDS_STOCK_TRANSFER(setOf(RepCodes.STOCK_TRANSFER_READ)),

    /** Slice 18c: the budget versions in approval. */
    ROUNDS_BUDGET(setOf(RepPermissions.BUDGET_READ)),

    /**
     * Slice 18d: the budget beside the actual, the board's `budget` (UC-REP-005) and each month's `budget` (UC-REP-007), whose
     * endpoints already need `report.read` (BR-REP-008).
     */
    BUDGET_FIGURES(setOf(RepPermissions.BUDGET_READ, RepPermissions.REPORT_READ)),

    /** Slice 17-adj: the stock adjustments in approval. */
    ROUNDS_STOCK_ADJUSTMENT(setOf(RepCodes.STOCK_ADJUSTMENT_READ)),

    // Slice 18b, the boards (BR-REP-008 as revised 2026-12-08).

    /** The table by business line of the four boards (BR-REP-023). */
    BY_LINE(setOf(RepPermissions.REPORT_READ)),

    /** Gerencia's "Situación financiera al corte": the balance sheet's totals (BR-REP-013). */
    POSITION(setOf(RepPermissions.REPORT_READ)),

    // UC-REP-008 "Control operativo" (BR-REP-012, R-18 c): each count by the read code of what it counts.
    PANEL_ENTRIES(setOf(RepCodes.JOURNAL_READ)),
    PANEL_INVOICES(setOf(RepCodes.SALE_READ)),
    PANEL_STOCK_ALERTS(setOf(RepCodes.STOCK_READ)),
    PANEL_CRITICAL_EVENTS(setOf(RepCodes.AUDIT_READ)),
}

/** The one gate of BR-REP-008: whether [permissions] show [part]. */
internal fun mayRead(
    permissions: Set<String>,
    part: Part,
): Boolean = permissions.containsAll(part.all) && (part.anyOf.isEmpty() || part.anyOf.any { it in permissions })

internal fun CurrentSession.may(part: Part): Boolean = mayRead(permissions, part)

// ---- the key figures (BR-REP-006, BR-REP-007) ----------------------------------------------------------------------

/** BR-REP-007's levels, decided on the server. */
internal enum class FigureLevel { GOOD, WARNING, BAD }

@Schema(description = "A margin or ratio in basis points with its level; `value` and `level` null when the denominator is 0 or below")
internal data class Figure(
    @field:Schema(description = "Basis points (x 10 000), rounded half away from zero") val value: Long?,
    val level: FigureLevel?,
)

/** BR-REP-007: each figure's two thresholds in basis points, the same for every company until a company setting replaces them. */
internal enum class Threshold(
    val good: Long,
    val warning: Long,
) {
    CURRENT_RATIO(12_000, 9_000),
    QUICK_RATIO(8_500, 6_500),
    GROSS_MARGIN(2_000, 1_200),
    NET_MARGIN(1_000, 500),
    ;

    /** The figure of [numerator] over [denominator] at this threshold's levels; the level is decided on the rounded value. */
    fun figure(
        numerator: Long,
        denominator: Long,
    ): Figure {
        val value = basisPoints(numerator, denominator)
        val level =
            when {
                value == null -> null
                value >= good -> FigureLevel.GOOD
                value >= warning -> FigureLevel.WARNING
                else -> FigureLevel.BAD
            }
        return Figure(value, level)
    }

    companion object {
        private const val BASIS_POINTS = 10_000L

        /**
         * BR-REP-006: [numerator] x 10 000 / [denominator] in integers, rounded half away from zero (`HALF_UP` rounds a tie away from
         * zero on either sign); null when [denominator] is 0 or below.
         */
        fun basisPoints(
            numerator: Long,
            denominator: Long,
        ): Long? =
            if (denominator <= 0) {
                null
            } else {
                BigDecimal
                    .valueOf(numerator)
                    .multiply(BigDecimal.valueOf(BASIS_POINTS))
                    .divide(BigDecimal.valueOf(denominator), 0, RoundingMode.HALF_UP)
                    .longValueExact()
            }
    }
}

@Schema(description = "UC-REP-003 \"Resultado del año\": UC-FIN-004's sections from January 1 to the date")
internal data class ResultsTile(
    val from: LocalDate,
    @field:Schema(description = "Cents, NET_SALES") val netSales: Long,
    @field:Schema(description = "Cents, COST_OF_SALES") val costOfSales: Long,
    @field:Schema(description = "Cents, OPERATING_EXPENSES") val operatingExpenses: Long,
    @field:Schema(description = "Cents, RESULT_BEFORE_TAX, UC-FIN-004's `result`") val result: Long,
    val grossMarginBp: Figure,
    val netMarginBp: Figure,
)

@Schema(description = "UC-REP-003 \"Liquidez\": UC-FIN-005's groups 11, 113 and 21 at the date")
internal data class LiquidityTile(
    @field:Schema(description = "Cents, group 11, debit less credit") val currentAssets: Long,
    @field:Schema(description = "Cents, group 113, debit less credit") val inventories: Long,
    @field:Schema(description = "Cents, group 21, credit less debit") val currentLiabilities: Long,
    val currentRatio: Figure,
    val quickRatio: Figure,
)

/**
 * The ledger's figures at a date, one read of the stored balances and the date's month (`FinData.balancesAt`), cut by the very
 * sections the statements use (`StatementService.income`, `StatementService.sheet`): so they are UC-FIN-004's and UC-FIN-005's to the
 * cent at a month's end (TC-REP-003-02, TC-REP-003-03). In the caller's transaction.
 */
@Component
internal class KeyFigures(
    private val data: FinData,
    private val statements: StatementService,
    private val jdbc: JdbcClient,
) {
    /** Every account's balance at [asOf] (January 1 of its year to [asOf] for income, costs and expenses). */
    class At(
        val asOf: LocalDate,
        val balances: List<PostingBalance>,
        val accounts: Map<String, AccountInfo>,
    )

    /** The year's results with the other income the board's year cards show. */
    class Results(
        val tile: ResultsTile,
        val otherIncome: Long,
    )

    fun at(asOf: LocalDate): At = At(asOf, data.balancesAt(asOf), data.accountsByCode())

    fun results(at: At): Results = results(statements.income(at.balances, at.accounts, "", ""), LocalDate.of(at.asOf.year, 1, 1))

    /** UC-FIN-004 over the stored balances of [balances]' range, as the board's year card of a past year. */
    fun results(
        balances: List<PostingBalance>,
        accounts: Map<String, AccountInfo>,
        from: LocalDate,
    ): Results = results(statements.income(balances, accounts, "", ""), from)

    private fun results(
        income: com.bbacore.reporting.fin.IncomeStatementResponse,
        from: LocalDate,
    ): Results {
        val section = income.sections.associate { it.key to it.amount }
        val netSales = section.getValue("NET_SALES")
        val costOfSales = section.getValue("COST_OF_SALES")
        return Results(
            ResultsTile(
                from = from,
                netSales = netSales,
                costOfSales = costOfSales,
                operatingExpenses = section.getValue("OPERATING_EXPENSES"),
                result = income.result,
                grossMarginBp = Threshold.GROSS_MARGIN.figure(netSales - costOfSales, netSales),
                netMarginBp = Threshold.NET_MARGIN.figure(income.result, netSales),
            ),
            otherIncome = section.getValue("OTHER_INCOME"),
        )
    }

    fun liquidity(at: At): LiquidityTile = liquidity(at.balances, at.accounts, at.asOf)

    /** UC-FIN-005's groups 11, 113 and 21 at the end of [balances]' range, dated [asOf] (also the boards', slice 18b). */
    fun liquidity(
        balances: List<PostingBalance>,
        accounts: Map<String, AccountInfo>,
        asOf: LocalDate,
    ): LiquidityTile {
        val sheet = statements.sheet(balances, accounts, asOf.toString(), GROUP_LEVEL)
        val group = sheet.groups.associateBy { it.key }
        val current = group.getValue("CURRENT_ASSETS")
        val assets = current.amount
        val inventories = current.rows.firstOrNull { it.code == INVENTORIES }?.amount ?: 0
        val liabilities = group.getValue("CURRENT_LIABILITIES").amount
        return LiquidityTile(
            currentAssets = assets,
            inventories = inventories,
            currentLiabilities = liabilities,
            currentRatio = Threshold.CURRENT_RATIO.figure(assets, liabilities),
            quickRatio = Threshold.QUICK_RATIO.figure(assets - inventories, liabilities),
        )
    }

    fun cashAndBanks(at: At): CashAndBanksTile = cashAndBanks(at.balances)

    /**
     * "Caja y bancos" (F-1 b, the 18b list's decision 1, 2026-12-08; provisional for the accountant, 11a-2-A(4)): every posting
     * account under group 111, active or not, petty cash included ([CASH_ACCOUNTS_SQL]), at the end of [balances]' range, debit less
     * credit; `accounts` is how many such accounts the chart has. Until slice 18b the account the role `CASH` names and every bank
     * account's ledger account.
     */
    fun cashAndBanks(balances: List<PostingBalance>): CashAndBanksTile {
        val ids =
            jdbc
                .sql(CASH_ACCOUNTS_SQL)
                .param("tenant", TenantContext.require())
                .query { rs, _ -> rs.getObject(1, UUID::class.java) }
                .set()
        val amount =
            balances
                .filter { it.account.id in ids }
                .sumOf { (it.priorYears + it.yearBefore + it.range).net }
        return CashAndBanksTile(amount, ids.size)
    }

    internal companion object {
        /** The balance sheet's rows at level 3, where group 113 (Inventarios) is a row of CURRENT_ASSETS. */
        private const val GROUP_LEVEL = 3
        private const val INVENTORIES = "113"

        /** `account_tenant_code_uq (tenant_id, code)`: the tenant's chart, a few hundred rows, of which the posting accounts under 111. */
        const val CASH_ACCOUNTS_SQL =
            "SELECT id FROM account WHERE tenant_id = :tenant AND code LIKE '111%' AND role = 'POSTING' ORDER BY id"
    }
}

// ---- UC-REP-003 ---------------------------------------------------------------------------------------------------

@Schema(description = "UC-REP-003 \"Caja y bancos\"")
internal data class CashAndBanksTile(
    @field:Schema(description = "Cents, debit less credit") val amount: Long,
    @field:Schema(description = "How many ledger accounts it sums") val accounts: Int,
)

internal enum class FigureSource { STORED, AGING }

@Schema(description = "UC-REP-003 receivables or payables: the stored balances at today, the aging's total before")
internal data class BalanceTile(
    @field:Schema(description = "Cents") val amount: Long,
    val source: FigureSource,
)

@Schema(description = "UC-REP-003 \"Inventario valorizado\"")
internal data class InventoryTile(
    @field:Schema(description = "Cents") val amount: Long,
)

@Schema(
    description =
        "UC-REP-003: the home page's tiles at a date. A tile the session may not read is null (BR-REP-008); a figure inside a tile " +
            "whose denominator is 0 or below is { value: null, level: null } (\"—\")",
)
internal data class DashboardResponse(
    val asOf: LocalDate,
    @field:Schema(description = "True while BR-FIN-004 and BR-REP-006 are Draft") val preliminary: Boolean,
    val results: ResultsTile?,
    val liquidity: LiquidityTile?,
    val cashAndBanks: CashAndBanksTile?,
    val receivables: BalanceTile?,
    val payables: BalanceTile?,
    val inventory: InventoryTile?,
    @field:Schema(
        description =
            "True when `asOf` is before today and a tile the session reads at today is null at `asOf` (the payables without " +
                "payment.read, the stock's value without report.read): the screen says some figures are shown at today only",
    )
    val todayOnly: Boolean,
)

/**
 * UC-REP-003 (BR-REP-006..008): each tile the session may read, in one snapshot; the others are not computed. [today] is read once
 * per request, by the controller, and passed to every gate and every figure that depends on it, so they agree at midnight.
 */
@Service
internal class DashboardService(
    private val figures: KeyFigures,
    private val receivables: ReceivablesTotal,
    private val payables: PayablesTotal,
    private val inventoryBook: InventoryBookService,
    private val jdbc: JdbcClient,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun dashboard(
        asOf: LocalDate,
        today: LocalDate,
        session: CurrentSession,
    ): DashboardResponse {
        require(!asOf.isAfter(today)) { "the dashboard is not known after today ($asOf > $today)" }
        val atToday = asOf == today
        val ledger = setOf(Part.RESULTS, Part.LIQUIDITY, Part.CASH_AND_BANKS).any(session::may)
        val at = if (ledger) figures.at(asOf) else null
        return DashboardResponse(
            asOf = asOf,
            preliminary = PRELIMINARY,
            results = at?.takeIf { session.may(Part.RESULTS) }?.let { figures.results(it).tile },
            liquidity = at?.takeIf { session.may(Part.LIQUIDITY) }?.let(figures::liquidity),
            cashAndBanks = at?.takeIf { session.may(Part.CASH_AND_BANKS) }?.let(figures::cashAndBanks),
            receivables =
                if (session.may(Part.RECEIVABLES)) {
                    receivables.at(asOf, today).let { BalanceTile(it.amount, FigureSource.valueOf(it.source.name)) }
                } else {
                    null
                },
            payables =
                if (session.may(if (atToday) Part.PAYABLES else Part.PAYABLES_AGING)) {
                    payables.at(asOf, today).let { BalanceTile(it.amount, FigureSource.valueOf(it.source.name)) }
                } else {
                    null
                },
            inventory =
                if (session.may(if (atToday) Part.INVENTORY else Part.INVENTORY_AT_DATE)) {
                    InventoryTile(if (atToday) storedStockValue() else inventoryBook.totalValue(asOf))
                } else {
                    null
                },
            todayOnly = !atToday && TODAY_ONLY.any { (atTodayPart, beforePart) -> session.may(atTodayPart) && !session.may(beforePart) },
        )
    }

    /** At today, the stored balances of the stock (C-003): UC-INV-006's "Valor total del inventario" with no filter. */
    private fun storedStockValue(): Long =
        jdbc
            .sql(STOCK_VALUE_SQL)
            .param("tenant", TenantContext.require())
            .query(Long::class.java)
            .single()

    internal companion object {
        /** BR-FIN-004 and BR-REP-006 are Draft. */
        const val PRELIMINARY = true

        /** The tiles with a stricter gate before today: each one's part at today and its part before (BR-REP-008). */
        val TODAY_ONLY: List<Pair<Part, Part>> = listOf(Part.PAYABLES to Part.PAYABLES_AGING, Part.INVENTORY to Part.INVENTORY_AT_DATE)
        const val STOCK_VALUE_SQL = "SELECT coalesce(sum(value), 0)::bigint FROM stock_balance WHERE tenant_id = :tenant"
    }
}

/** UC-REP-003. */
@RestController
@Tag(name = "REP")
internal class DashboardController(
    private val dashboards: DashboardService,
    private val clock: Clock,
) {
    @AuthenticatedOnly
    @GetMapping("/api/v1/reports/dashboard", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getDashboard", summary = "UC-REP-003: Home page with the company's key figures")
    @Parameter(
        name = RepQuery.AS_OF,
        `in` = ParameterIn.QUERY,
        description = "YYYY-MM-DD, from 2026-01-01 to today; default today in America/Guatemala",
        schema = Schema(type = "string", format = "date"),
    )
    fun dashboard(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): DashboardResponse {
        val today = BusinessDate.today(clock)
        return dashboards.dashboard(RepQuery(request, RepQuery.AS_OF).asOf(today), today, session)
    }
}
