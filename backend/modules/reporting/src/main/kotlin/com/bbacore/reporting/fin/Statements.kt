package com.bbacore.reporting.fin

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.YearMonth
import java.util.UUID

// ---- answers (UseCase-FIN.md) -------------------------------------------------------------------------------------

internal data class TrialBalanceRow(
    val accountId: UUID,
    val code: String,
    val name: String,
    val family: String,
    val level: Int,
    val openingDebit: Long,
    val openingCredit: Long,
    val debit: Long,
    val credit: Long,
    val closingDebit: Long,
    val closingCredit: Long,
)

internal data class OpeningClosing(
    val openingDebit: Long,
    val openingCredit: Long,
    val closingDebit: Long,
    val closingCredit: Long,
)

internal data class TrialBalanceTotals(
    val openingDebit: Long,
    val openingCredit: Long,
    val debit: Long,
    val credit: Long,
    val closingDebit: Long,
    val closingCredit: Long,
)

internal data class TrialBalanceChecks(
    val opening: Boolean,
    val period: Boolean,
    val closing: Boolean,
)

internal data class TrialBalanceResponse(
    val from: String,
    val to: String,
    val level: Int,
    val rows: List<TrialBalanceRow>,
    /** The net result of the years before, as one row of the opening and the closing (BR-FIN-007). */
    val priorYearsResult: OpeningClosing,
    val totals: TrialBalanceTotals,
    val balanced: TrialBalanceChecks,
)

/** A detail row of a statement: an account at the statement's level with its amount in the section's natural sign. */
internal data class StatementRow(
    val code: String,
    val name: String,
    val amount: Long,
)

internal data class StatementSection(
    val key: String,
    val amount: Long,
    val rows: List<StatementRow>,
)

internal data class IncomeStatementResponse(
    val from: String,
    val to: String,
    val preliminary: Boolean,
    val sections: List<StatementSection>,
    val result: Long,
)

internal data class BalanceSheetResponse(
    val asOf: String,
    /** The level of the detail rows (1 to 6), as in the trial balance. */
    val level: Int,
    val preliminary: Boolean,
    val groups: List<StatementSection>,
    val yearResult: Long,
    val priorYearsResult: Long,
    val totalAssets: Long,
    val totalLiabilitiesAndEquity: Long,
    val difference: Long,
    val balanced: Boolean,
)

internal data class EquityChangesResponse(
    val from: String,
    val to: String,
    val preliminary: Boolean,
    val openingEquity: Long,
    val movements: List<StatementRow>,
    val periodResult: Long,
    val closingEquity: Long,
)

/**
 * UC-FIN-001 and UC-FIN-004..006: everything answered from the stored balances per account and period. Ranges are whole months of
 * one fiscal year; a year opens by computation (BR-FIN-007). The statements are preliminary until the accountant reviews BR-FIN-004..006.
 */
@Service
internal class StatementService(
    private val data: FinData,
) {
    /** UC-FIN-001. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun trialBalance(
        from: YearMonth,
        to: YearMonth,
        level: Int,
    ): TrialBalanceResponse {
        val accounts = data.accountsByCode()
        val balances = data.balances(from.year, from.monthValue, to.monthValue)
        val rows =
            balances
                .groupBy { rollUp(it.account.code, level) }
                .mapNotNull { (code, group) ->
                    // The row's account: the ancestor at the level, or the posting account itself when it is above the level.
                    val account = accounts[code] ?: group.first().account
                    val opening = group.fold(Sides()) { sum, balance -> sum + balance.opening }.net
                    val movement = group.fold(Sides()) { sum, balance -> sum + balance.range }
                    val closing = opening + movement.net
                    if (opening == 0L && movement.debit == 0L && movement.credit == 0L) {
                        null
                    } else {
                        TrialBalanceRow(
                            accountId = account.id,
                            code = account.code,
                            name = account.name,
                            family = account.family,
                            level = account.level,
                            openingDebit = debtor(opening),
                            openingCredit = creditor(opening),
                            debit = movement.debit,
                            credit = movement.credit,
                            closingDebit = debtor(closing),
                            closingCredit = creditor(closing),
                        )
                    }
                }.sortedBy { it.code }
        // Earlier years' result, credit less debit of income, costs and expenses: a creditor balance when it was a profit.
        val prior = -priorYearsResult(balances)
        val priorRow = OpeningClosing(debtor(prior), creditor(prior), debtor(prior), creditor(prior))
        val totals =
            TrialBalanceTotals(
                openingDebit = rows.sumOf { it.openingDebit } + priorRow.openingDebit,
                openingCredit = rows.sumOf { it.openingCredit } + priorRow.openingCredit,
                debit = rows.sumOf { it.debit },
                credit = rows.sumOf { it.credit },
                closingDebit = rows.sumOf { it.closingDebit } + priorRow.closingDebit,
                closingCredit = rows.sumOf { it.closingCredit } + priorRow.closingCredit,
            )
        return TrialBalanceResponse(
            from = from.toString(),
            to = to.toString(),
            level = level,
            rows = rows,
            priorYearsResult = priorRow,
            totals = totals,
            balanced =
                TrialBalanceChecks(
                    opening = totals.openingDebit == totals.openingCredit,
                    period = totals.debit == totals.credit,
                    closing = totals.closingDebit == totals.closingCredit,
                ),
        )
    }

    /** UC-FIN-004. The sections are cut so that the result is always income less costs and expenses of the range. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun incomeStatement(
        from: YearMonth,
        to: YearMonth,
    ): IncomeStatementResponse {
        val accounts = data.accountsByCode()
        return income(data.balances(from.year, from.monthValue, to.monthValue), accounts, from.toString(), to.toString())
    }

    /**
     * UC-FIN-004's sections over the [PostingBalance.range] of [all] (its income, cost and expense accounts only): the one cut of
     * BR-FIN-004, shared by the income statement and the dashboards' key figures (UC-REP-003, UC-REP-005).
     */
    fun income(
        all: List<PostingBalance>,
        accounts: Map<String, AccountInfo>,
        from: String,
        to: String,
    ): IncomeStatementResponse {
        val balances = all.filter { !it.account.carriesAcrossYears }

        fun section(
            key: String,
            creditSide: Boolean,
            belongs: (String) -> Boolean,
        ): StatementSection =
            section(
                key,
                balances.filter {
                    belongs(it.account.code)
                },
                accounts,
                INCOME_DETAIL_LEVEL,
            ) { if (creditSide) -it.range.net else it.range.net }

        fun under(vararg prefixes: String): (String) -> Boolean = { code -> prefixes.any(code::startsWith) }

        val grossSales = section("GROSS_SALES", true) { it.startsWith("41") && !under(*SALES_DISCOUNTS)(it) }
        val discounts = section("SALES_DISCOUNTS", false, under(*SALES_DISCOUNTS))
        val costOfSales = section("COST_OF_SALES", false) { it.startsWith("5") }
        val operating = section("OPERATING_EXPENSES", false) { it.startsWith("6") && !under(FINANCIAL_EXPENSES, FINANCIAL_INCOME)(it) }
        val otherIncome = section("OTHER_INCOME", true) { it.startsWith("4") && !it.startsWith("41") }
        val financialIncome = section("FINANCIAL_INCOME", true, under(FINANCIAL_INCOME))
        val financialExpenses = section("FINANCIAL_EXPENSES", false, under(FINANCIAL_EXPENSES))
        val netSales = grossSales.amount - discounts.amount
        val grossProfit = netSales - costOfSales.amount
        val operatingResult = grossProfit - operating.amount
        val result = operatingResult + otherIncome.amount + financialIncome.amount - financialExpenses.amount
        return IncomeStatementResponse(
            from = from,
            to = to,
            preliminary = true,
            sections =
                listOf(
                    grossSales,
                    discounts,
                    computed("NET_SALES", netSales),
                    costOfSales,
                    computed("GROSS_PROFIT", grossProfit),
                    operating,
                    computed("OPERATING_RESULT", operatingResult),
                    otherIncome,
                    financialIncome,
                    financialExpenses,
                    computed("RESULT_BEFORE_TAX", result),
                ),
            result = result,
        )
    }

    /** UC-FIN-005: as of the end of [asOf]. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun balanceSheet(
        asOf: YearMonth,
        level: Int = DEFAULT_LEVEL,
    ): BalanceSheetResponse {
        val accounts = data.accountsByCode()
        return sheet(data.balances(asOf.year, 1, asOf.monthValue), accounts, asOf.toString(), level)
    }

    /**
     * UC-FIN-005's groups at the end of the [PostingBalance.range] of [balances] (the range running from January of its year): the
     * one cut of BR-FIN-005, shared by the balance sheet and the dashboards' liquidity (UC-REP-003, UC-REP-005).
     */
    fun sheet(
        balances: List<PostingBalance>,
        accounts: Map<String, AccountInfo>,
        asOf: String,
        level: Int,
    ): BalanceSheetResponse {
        val carried = balances.filter { it.account.carriesAcrossYears }

        fun group(
            key: String,
            creditSide: Boolean,
            belongs: (PostingBalance) -> Boolean,
        ) = section(key, carried.filter(belongs), accounts, level) {
            val net = (it.priorYears + it.yearBefore + it.range).net
            if (creditSide) -net else net
        }
        val currentAssets = group("CURRENT_ASSETS", false) { it.account.code.startsWith("11") }
        val nonCurrentAssets = group("NON_CURRENT_ASSETS", false) { it.account.family == "ASSET" && !it.account.code.startsWith("11") }
        val currentLiabilities = group("CURRENT_LIABILITIES", true) { it.account.code.startsWith("21") }
        val nonCurrentLiabilities =
            group("NON_CURRENT_LIABILITIES", true) {
                it.account.family == "LIABILITY" &&
                    !it.account.code.startsWith("21")
            }
        val equity = group("EQUITY", true) { it.account.family == "EQUITY" }
        val yearResult = balances.filter { !it.account.carriesAcrossYears }.sumOf { -(it.yearBefore + it.range).net }
        val priorResult = priorYearsResult(balances)
        val assets = currentAssets.amount + nonCurrentAssets.amount
        val other = currentLiabilities.amount + nonCurrentLiabilities.amount + equity.amount + yearResult + priorResult
        return BalanceSheetResponse(
            asOf = asOf,
            level = level,
            preliminary = true,
            groups = listOf(currentAssets, nonCurrentAssets, currentLiabilities, nonCurrentLiabilities, equity),
            yearResult = yearResult,
            priorYearsResult = priorResult,
            totalAssets = assets,
            totalLiabilitiesAndEquity = other,
            difference = assets - other,
            balanced = assets == other,
        )
    }

    /** UC-FIN-006. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun equityChanges(
        from: YearMonth,
        to: YearMonth,
    ): EquityChangesResponse {
        val accounts = data.accountsByCode()
        val balances = data.balances(from.year, from.monthValue, to.monthValue)
        val equity = balances.filter { it.account.family == "EQUITY" }
        val results = balances.filter { !it.account.carriesAcrossYears }
        val opening = equity.sumOf { -it.opening.net } + priorYearsResult(balances) + results.sumOf { -it.yearBefore.net }
        val movements = section("MOVEMENTS", equity, accounts, EQUITY_DETAIL_LEVEL) { -it.range.net }
        val periodResult = results.sumOf { -it.range.net }
        return EquityChangesResponse(
            from = from.toString(),
            to = to.toString(),
            preliminary = true,
            openingEquity = opening,
            movements = movements.rows,
            periodResult = periodResult,
            closingEquity = opening + movements.amount + periodResult,
        )
    }

    /** Income less costs and expenses of every year before the one reported: positive is a profit (BR-FIN-007). */
    private fun priorYearsResult(balances: List<PostingBalance>): Long =
        balances.filter { !it.account.carriesAcrossYears }.sumOf { -it.priorYears.net }

    private fun section(
        key: String,
        members: List<PostingBalance>,
        accounts: Map<String, AccountInfo>,
        detailLevel: Int,
        amount: (PostingBalance) -> Long,
    ): StatementSection {
        val rows =
            members
                .groupBy { rollUp(it.account.code, detailLevel) }
                .map { (code, group) -> StatementRow(code, accounts[code]?.name ?: group.first().account.name, group.sumOf(amount)) }
                .filter { it.amount != 0L }
                .sortedBy { it.code }
        return StatementSection(key, members.sumOf(amount), rows)
    }

    private fun computed(
        key: String,
        amount: Long,
    ) = StatementSection(key, amount, emptyList())

    private fun debtor(net: Long): Long = if (net > 0) net else 0

    private fun creditor(net: Long): Long = if (net < 0) -net else 0

    internal companion object {
        /** The length of a code at each level of the V41 chart (BR-COA-001): levels 1 to 6. */
        private val CODE_LENGTHS = listOf(1, 2, 3, 5, 7, 9)
        const val MAX_LEVEL = 6
        const val DEFAULT_LEVEL = 4
        private const val INCOME_DETAIL_LEVEL = 5
        private const val EQUITY_DETAIL_LEVEL = 3

        /**
         * BR-FIN-004: the discount accounts inside family 41, and the financial accounts inside family 6. The result by dimension
         * (UC-REP-002, `reporting.rep`) cuts its columns with the same two financial prefixes, so its totals stay this statement's.
         */
        private val SALES_DISCOUNTS = arrayOf("4110105", "4110205")
        internal const val FINANCIAL_EXPENSES = "6130101"
        internal const val FINANCIAL_INCOME = "6130102"

        /** The code of the ancestor at [level], or the code itself when the account is at or above that level. */
        fun rollUp(
            code: String,
            level: Int,
        ): String = code.take(CODE_LENGTHS[level - 1])
    }
}
