package com.bbacore.reporting.rep

import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.api.PayablesTotal
import com.bbacore.reporting.fin.AccountInfo
import com.bbacore.reporting.fin.PostingBalance
import com.bbacore.reporting.fin.RepPermissions
import com.bbacore.reporting.fin.StatementService
import com.bbacore.sales.api.ReceivablesTotal
import com.bbacore.treasury.api.CashAccounts
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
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

// ---- who sees what (BR-REP-008, BR-REP-009) ------------------------------------------------------------------------

/** The codes of the modules below whose data the dashboards show (PERMISSIONS.md); each module declares its own. */
internal object RepCodes {
    const val BANK_READ = "bank.read"
    const val SALE_READ = "sale.read"
    const val SALE_CREATE = "sale.create"
    const val SALE_VOID = "sale.void"
    const val CUSTOMER_REFUND_READ = "customer_refund.read"
    const val CUSTOMER_REFUND_APPROVE = "customer_refund.approve"
    const val SUPPLIER_INVOICE_READ = "supplier_invoice.read"
    const val SUPPLIER_INVOICE_APPROVE = "supplier_invoice.approve"
    const val PAYMENT_READ = "payment.read"
    const val PAYMENT_APPROVE = "payment.approve"
    const val IMPORT_FILE_READ = "import_file.read"
    const val IMPORT_FILE_APPROVE = "import_file.approve"
    const val SUPPLIER_REGULARISATION_APPROVE = "supplier_regularisation.approve"
    const val EXPENSE_REPORT_APPROVE = "expense_report.approve"
    const val STOCK_READ = "stock.read"
    const val STOCK_COST_READ = "stock_cost.read"
    const val PERIOD_READ = "period.read"
    const val PERIOD_CLOSE = "period.close"
    const val PERIOD_REOPEN = "period.reopen"
    const val CASH_READ = "cash.read"
    const val CASH_OPERATE = "cash.operate"
    const val BILLING_READ = "billing.read"
    const val BILLING_REVIEW = "billing.review"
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
    const val PAYROLL_READ = "payroll.read"
    const val PAYROLL_VALIDATE = "payroll.validate"
    const val PAYROLL_APPROVE = "payroll.approve"
    const val PAYROLL_PAY = "payroll.pay"
    const val PAYROLL_REVIEW = "payroll.review"
    const val PAYROLL_CHANGE_APPROVE = "payroll_change.approve"
    const val ASSOCIATION_CREDIT_APPROVE = "association_credit.approve"
    const val ASSOCIATION_CREDIT_APPROVE_UNLIMITED = "association_credit.approve_unlimited"
    const val ASSOCIATION_RELEASE_SIGN_PRESIDENCY = "association_release.sign_presidency"
    const val ASSOCIATION_RELEASE_SIGN_VICE_PRESIDENCY = "association_release.sign_vice_presidency"
    const val ASSOCIATION_RELEASE_SIGN_TREASURY = "association_release.sign_treasury"
    const val ASSOCIATION_DISBURSEMENT_CREATE = "association_disbursement.create"
    const val ASSOCIATION_DISBURSEMENT_READ = "association_disbursement.read"
    const val ASSOCIATION_LOT_CREATE = "association_lot.create"
    const val ASSOCIATION_LOT_READ = "association_lot.read"
    const val ASSOCIATION_LOT_APPROVE = "association_lot.approve"
    const val ASSOCIATION_EXCEPTION_APPROVE = "association_exception.approve"
    const val ASSOCIATION_EXCEPTION_APPROVE_UNLIMITED = "association_exception.approve_unlimited"
    const val ASSOCIATION_LOAN_READ = "association_loan.read"
    const val STOCK_ADJUSTMENT_READ = "stock_adjustment.read"
    const val STOCK_ADJUSTMENT_APPROVE = "stock_adjustment.approve"
    const val JOURNAL_READ = "journal.read"
    const val AUDIT_READ = "audit.read"
    const val RECEIPT_READ = "receipt.read"
    const val ADVANCE_READ = "advance.read"
    const val CASH_FLOW_PLAN_READ = "cash_flow_plan.read"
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

    /** Slice 14a (BR-PAY-027): the payments to SAT another holder of `payment.approve` decides. */
    SAT_PAYMENT_APPROVAL(setOf(RepCodes.PAYMENT_APPROVE, RepCodes.PAYMENT_READ)),

    /** V344 (BR-SAL-051): the refunds to customers another holder of `customer_refund.approve` decides. */
    CUSTOMER_REFUND_APPROVAL(setOf(RepCodes.CUSTOMER_REFUND_APPROVE, RepCodes.CUSTOMER_REFUND_READ)),

    /** Slice 16e (BR-PUR-019): the import files whose close another holder of `import_file.approve` than its requester decides. */
    IMPORT_CLOSE_APPROVAL(setOf(RepCodes.IMPORT_FILE_APPROVE, RepCodes.IMPORT_FILE_READ)),

    /** Slice 14d-2 (BR-PAY-051): the regularisation notes another holder of `supplier_regularisation.approve` decides. */
    SUPPLIER_REGULARISATION_APPROVAL(setOf(RepCodes.SUPPLIER_REGULARISATION_APPROVE, RepCodes.SUPPLIER_INVOICE_READ)),

    /** Slice 14c-2 (BR-PAY-047): the expense reports another holder of `expense_report.approve` decides (UC-REP-004 "Liquidaciones por aprobar"). */
    EXPENSE_REPORT_APPROVAL(setOf(RepCodes.EXPENSE_REPORT_APPROVE, RepCodes.ADVANCE_READ)),

    /** Slice 18c (BR-REP-016): the budget versions in approval another holder of `budget.approve` decides. */
    BUDGET_APPROVAL(setOf(RepPermissions.BUDGET_APPROVE, RepPermissions.BUDGET_READ)),

    /** V270, T-BUD B2 (BR-REP-031): the budget segments in approval another holder of `budget.approve`, none of their editors, decides. */
    BUDGET_SEGMENT_APPROVAL(setOf(RepPermissions.BUDGET_APPROVE, RepPermissions.BUDGET_READ)),
    STOCK_TRANSFER_APPROVAL(setOf(RepCodes.STOCK_TRANSFER_APPROVE, RepCodes.STOCK_TRANSFER_READ)),

    /** Slice 19b (BR-AST-016): the assets' movements another holder of `fixed_asset.move` decides. */
    FIXED_ASSET_MOVEMENT_APPROVAL(setOf(RepCodes.FIXED_ASSET_MOVE, RepCodes.FIXED_ASSET_READ)),

    /** Slice 17-adj (user, 2026-12-08): the stock adjustments another holder of `stock_adjustment.approve` decides. */
    STOCK_ADJUSTMENT_APPROVAL(setOf(RepCodes.STOCK_ADJUSTMENT_APPROVE, RepCodes.STOCK_ADJUSTMENT_READ)),

    /** Slice 20d (BR-PRL-023): the periods whose novedades another holder of `payroll.validate` than their contributors validates. */
    PAYROLL_NOVELTIES_TO_VALIDATE(setOf(RepCodes.PAYROLL_VALIDATE, RepCodes.PAYROLL_READ)),

    /** T-PRL P1 (UC-PRL-048): the submitted payroll runs another holder of `payroll.review` than their preparer reviews. */
    PAYROLL_RUN_REVIEW(setOf(RepCodes.PAYROLL_REVIEW, RepCodes.PAYROLL_READ)),

    /** Slice 20d (BR-PRL-030): the payroll runs another holder of `payroll.approve` than their preparer and validator decides. */
    PAYROLL_RUN_APPROVAL(setOf(RepCodes.PAYROLL_APPROVE, RepCodes.PAYROLL_READ)),

    /** T-PRL P3 (BR-PRL-042, BR-PRL-047): the pay changes and the staff documents another holder of `payroll_change.approve` decides. */
    PAYROLL_CHANGE_APPROVAL(setOf(RepCodes.PAYROLL_CHANGE_APPROVE, RepCodes.PAYROLL_READ)),

    /**
     * T-PRL-RUN RUN-1 (UC-PRL-026, BR-PRL-040): the payment lots to pay, for a holder of `payroll.pay` who is none of the run's people.
     * `payroll.pay` alone opens it (the payer sees the batches she pays, UC-PRL-050; the demo's treasurer holds no `payroll.read`).
     */
    PAYROLL_LOT_TO_PAY(setOf(RepCodes.PAYROLL_PAY)),

    /** T-PRL-RUN RUN-1 (BR-PRL-052, BR-PRL-053): the held cases the accountant answers and Gerencia releases. */
    PAYROLL_HELD_CASE(setOf(RepCodes.PAYROLL_READ), anyOf = setOf(RepCodes.PAYROLL_REVIEW, RepCodes.PAYROLL_APPROVE)),

    /**
     * T-ASOC S5 (BR-ASO-016, BR-ASO-017): the credits another holder of a credit code decides by the Gerencia's route. The credit list
     * (UC-ASO-055) is open to the holders of these codes alone, so they open the line.
     */
    ASOC_CREDIT_APPROVAL(
        emptySet(),
        anyOf = setOf(RepCodes.ASSOCIATION_CREDIT_APPROVE, RepCodes.ASSOCIATION_CREDIT_APPROVE_UNLIMITED),
    ),

    /** T-ASOC S5 (BR-ASO-020): the releases awaiting a signature of a seat the person holds (UC-ASO-055's list opens with the seat codes). */
    ASOC_RELEASE_SIGNATURE(
        emptySet(),
        anyOf =
            setOf(
                RepCodes.ASSOCIATION_RELEASE_SIGN_PRESIDENCY,
                RepCodes.ASSOCIATION_RELEASE_SIGN_VICE_PRESIDENCY,
                RepCodes.ASSOCIATION_RELEASE_SIGN_TREASURY,
            ),
    ),

    /** T-ASOC S5 (UC-ASO-052, UC-ASO-053): the disbursement orders Treasury records, with the code that lists them. */
    ASOC_DISBURSEMENT_TO_RECORD(setOf(RepCodes.ASSOCIATION_DISBURSEMENT_CREATE, RepCodes.ASSOCIATION_DISBURSEMENT_READ)),

    /** T-ASOC S5 (UC-ASO-066): the lots of discounts for HR whose clean return waits to be applied. */
    ASOC_LOT_TO_APPLY(setOf(RepCodes.ASSOCIATION_LOT_CREATE, RepCodes.ASSOCIATION_LOT_READ)),

    /** T-ASOC S5 (UC-ASO-068, BR-ASO-027): the cancellations another holder of `association_lot.approve` than their requester decides. */
    ASOC_LOT_CANCEL_APPROVAL(setOf(RepCodes.ASSOCIATION_LOT_APPROVE, RepCodes.ASSOCIATION_LOT_READ)),

    /** T-ASOC S5 (UC-ASO-072, UC-ASO-073): the instalment exceptions another holder of an exception code decides, with the queue's code. */
    ASOC_EXCEPTION_APPROVAL(
        setOf(RepCodes.ASSOCIATION_LOAN_READ),
        anyOf = setOf(RepCodes.ASSOCIATION_EXCEPTION_APPROVE, RepCodes.ASSOCIATION_EXCEPTION_APPROVE_UNLIMITED),
    ),
    CASH_CLOSE_REVIEW(setOf(RepCodes.CASH_READ, RepCodes.CASH_OPERATE)),

    /** Slice 21a (BR-BIL-009): the pre-invoices in draft that another person than their generator and correctors reviews. */
    BILLING_TO_REVIEW(setOf(RepCodes.BILLING_REVIEW, RepCodes.BILLING_READ)),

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
    ROUNDS_SAT_PAYMENT(setOf(RepCodes.PAYMENT_READ)),

    /** V344: the refunds to customers waiting for their approval. */
    ROUNDS_CUSTOMER_REFUND(setOf(RepCodes.CUSTOMER_REFUND_READ)),
    ROUNDS_SUPPLIER_REGULARISATION(setOf(RepCodes.SUPPLIER_INVOICE_READ)),
    ROUNDS_EXPENSE_REPORT(setOf(RepCodes.ADVANCE_READ)),
    ROUNDS_STOCK_TRANSFER(setOf(RepCodes.STOCK_TRANSFER_READ)),

    /** Slice 18c: the budget versions in approval. */
    ROUNDS_BUDGET(setOf(RepPermissions.BUDGET_READ)),

    /** V270, T-BUD B2: the budget segments in approval. */
    ROUNDS_BUDGET_SEGMENT(setOf(RepPermissions.BUDGET_READ)),

    /**
     * Slice 18d: the budget beside the actual, the board's `budget` (UC-REP-005) and each month's `budget` (UC-REP-007), whose
     * endpoints already need `report.read` (BR-REP-008).
     */
    BUDGET_FIGURES(setOf(RepPermissions.BUDGET_READ, RepPermissions.REPORT_READ)),

    /** Slice 17-adj: the stock adjustments in approval. */
    ROUNDS_STOCK_ADJUSTMENT(setOf(RepCodes.STOCK_ADJUSTMENT_READ)),

    /** Slice 20d: the payroll runs in approval. */
    ROUNDS_PAYROLL(setOf(RepCodes.PAYROLL_READ)),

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

@Schema(description = "UC-REP-009 \"Liquidez\": UC-FIN-005's groups 11, 113 and 21 at the range's end")
internal data class LiquidityTile(
    @field:Schema(description = "Cents, group 11, debit less credit") val currentAssets: Long,
    @field:Schema(description = "Cents, group 113, debit less credit") val inventories: Long,
    @field:Schema(description = "Cents, group 21, credit less debit") val currentLiabilities: Long,
    val currentRatio: Figure,
    val quickRatio: Figure,
)

/**
 * The ledger's liquidity and cash over a read of the balances ([BoardFigures] makes it, `FinData.balancesBetween`), cut by the very
 * sections the statements use (`StatementService.sheet`), so they are UC-FIN-005's to the cent. In the caller's transaction.
 */
@Component
internal class KeyFigures(
    private val statements: StatementService,
    private val cashAccounts: CashAccounts,
) {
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

    /**
     * "Caja y bancos" (F-1 b, the 18b list's decision 1, 2026-12-08; provisional for the accountant, 11a-2-A(4)): every posting
     * account under group 111, active or not, petty cash included (`treasury.api.CashAccounts`, slice 18e), at the end of [balances]' range, debit less
     * credit; `accounts` is how many such accounts the chart has. Until slice 18b the account the role `CASH` names and every bank
     * account's ledger account.
     */
    fun cashAndBanks(balances: List<PostingBalance>): CashAndBanksTile {
        val ids = cashAccounts.all().map { it.id }.toSet()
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
        "UC-REP-003: \"Inicio ejecutivo\" over a board's range (BR-REP-024). A part the session may not read is null, never 0 " +
            "(BR-REP-008); a figure whose denominator is 0 or below is { value: null, level: null } (\"—\")",
)
internal data class DashboardResponse(
    val year: Int,
    val month: Int?,
    val from: LocalDate,
    @field:Schema(description = "The range's end, cut at today") val to: LocalDate,
    @field:Schema(description = "True while BR-FIN-004 and BR-REP-006 are Draft") val preliminary: Boolean,
    @field:Schema(
        description =
            "True when the range ends before today and a part the session reads at today is null at its end (the payables " +
                "without payment.read): the screen says some figures are shown at today only",
    )
    val todayOnly: Boolean,
    @field:Schema(description = "report.read: UC-FIN-004's sections over the range, with the three margins") val results: BoardResults?,
    @field:Schema(description = "sale.read") val receivables: BalanceTile?,
    @field:Schema(description = "supplier_invoice.read; before today also payment.read") val payables: BalanceTile?,
    @field:Schema(description = "report.read: the table by business line (BR-REP-023)") val byLine: ByLineTable?,
)

/**
 * UC-REP-003 (BR-REP-006..008, BR-REP-024): each part the session may read over the board's range, in one snapshot; the others are
 * not computed. [today] is read once per request, by the controller, and passed to every gate and every figure that depends on it,
 * so they agree at midnight.
 */
@Service
internal class DashboardService(
    private val figures: BoardFigures,
    private val matrix: BusinessLineMatrixService,
    private val receivables: ReceivablesTotal,
    private val payables: PayablesTotal,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun dashboard(
        range: BoardRange,
        today: LocalDate,
        session: CurrentSession,
    ): DashboardResponse {
        val atToday = range.to == today
        val around = if (session.may(Part.RESULTS)) figures.around(range) else null
        return DashboardResponse(
            year = range.year,
            month = range.month,
            from = range.from,
            to = range.to,
            preliminary = PRELIMINARY,
            todayOnly = !atToday && session.may(Part.PAYABLES) && !session.may(Part.PAYABLES_AGING),
            results = around?.let(figures::results),
            receivables =
                if (session.may(Part.RECEIVABLES)) {
                    receivables.at(range.to, today).let { BalanceTile(it.amount, FigureSource.valueOf(it.source.name)) }
                } else {
                    null
                },
            payables =
                if (session.may(if (atToday) Part.PAYABLES else Part.PAYABLES_AGING)) {
                    payables.at(range.to, today).let { BalanceTile(it.amount, FigureSource.valueOf(it.source.name)) }
                } else {
                    null
                },
            byLine = if (session.may(Part.BY_LINE)) matrix.byLine(range) else null,
        )
    }

    internal companion object {
        /** BR-FIN-004 and BR-REP-006 are Draft. */
        const val PRELIMINARY = true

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
    @Operation(operationId = "getDashboard", summary = "UC-REP-003: \"Inicio ejecutivo\"")
    @Parameter(name = RepQuery.YEAR, `in` = ParameterIn.QUERY, description = BOARD_YEAR_DOC, schema = Schema(type = "integer"))
    @Parameter(name = RepQuery.MONTH, `in` = ParameterIn.QUERY, description = BOARD_MONTH_DOC, schema = Schema(type = "integer"))
    fun dashboard(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): DashboardResponse {
        val today = BusinessDate.today(clock)
        return dashboards.dashboard(RepQuery(request, RepQuery.YEAR, RepQuery.MONTH).boardRange(today), today, session)
    }
}
