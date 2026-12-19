package com.bbacore.reporting.fin

import com.fasterxml.jackson.annotation.JsonInclude
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

// ---- answers (UseCase-FIN.md) -------------------------------------------------------------------------------------

internal data class TrialBalanceRow(
    val accountId: UUID,
    val code: String,
    val name: String,
    val family: String,
    val level: Int,
    /** `ACTIVE` or `INACTIVE` (BR-COA-009): the web tags an inactive account "Inactiva". */
    val accountStatus: String,
    val openingDebit: Long,
    val openingCredit: Long,
    val debit: Long,
    val credit: Long,
    /** The year-end closing entry's lines of the range, kept apart from the movement (BR-FIN-015, BR-JRN-020). */
    val closingEntryDebit: Long,
    val closingEntryCredit: Long,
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
    val closingEntryDebit: Long,
    val closingEntryCredit: Long,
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
    /** True when a dimension filter was applied (BR-FIN-016); absent from an unfiltered answer. */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val filtered: Boolean = false,
)

/**
 * A figure of a statement against its comparative column (BR-FIN-010): the comparative amount, the variation (current less
 * comparative) and the variation in basis points of the comparative's absolute value (null on a zero base). All three are null when
 * the compared period has no data.
 */
internal data class Compared(
    val amount: Long?,
    val variation: Long?,
    val variationBp: Long?,
)

/** A detail row of a statement: an account at the statement's level with its amount in the section's natural sign. */
internal data class StatementRow(
    val code: String,
    val name: String,
    val amount: Long,
    /** `ACTIVE` or `INACTIVE` (BR-COA-009): the status of the account the row's code names. */
    val accountStatus: String,
    /** Only when a comparative is asked (BR-FIN-010); absent from the answer otherwise. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val compare: Compared? = null,
)

/**
 * A named row inside an income statement's section (BR-FIN-017, provisional P9): `key` is a code the web labels, `amount` in the
 * section's direction. The groups of a section add up to it.
 */
internal data class StatementGroup(
    val key: String,
    val amount: Long,
    /** Only when a comparative is asked (BR-FIN-010); absent from the answer otherwise. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val compare: Compared? = null,
)

internal data class StatementSection(
    val key: String,
    val amount: Long,
    val rows: List<StatementRow>,
    /** Only when a comparative is asked (BR-FIN-010); absent from the answer otherwise. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val compare: Compared? = null,
    /** The named rows of BR-FIN-017: only the income statement's sales, cost and expense sections have them. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val groups: List<StatementGroup>? = null,
)

/** The comparative of an income statement (UC-FIN-004): its months, whether they hold any line, and its result compared. */
internal data class IncomeComparative(
    val from: String,
    val to: String,
    val hasData: Boolean,
    val result: Compared,
)

/** The comparative of a balance sheet (UC-FIN-005): its month, whether any line exists up to it, and its computed lines compared. */
internal data class SheetComparative(
    val asOf: String,
    val hasData: Boolean,
    val yearResult: Compared,
    val priorYearsResult: Compared,
    val totalAssets: Compared,
    val totalLiabilitiesAndEquity: Compared,
    val difference: Compared,
)

internal data class IncomeStatementResponse(
    val from: String,
    val to: String,
    val preliminary: Boolean,
    val sections: List<StatementSection>,
    val result: Long,
    /** Only when a comparative is asked (BR-FIN-010); absent from the answer otherwise. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val comparative: IncomeComparative? = null,
    /** True when a dimension filter was applied (BR-FIN-016); absent from an unfiltered answer. */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val filtered: Boolean = false,
    /**
     * BR-FIN-019: the posting accounts under 612 with a debit or a credit in the range, each its debit less credit, in code order;
     * they add up to the posting part of the "Gastos de operación (612)" named row. Filtered with the statement; no comparative.
     */
    val operatingExpenseAccounts: List<StatementRow> = emptyList(),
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
    /** Only when a comparative is asked (BR-FIN-010); absent from the answer otherwise. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val comparative: SheetComparative? = null,
    /** True when a dimension filter was applied (BR-FIN-016); absent from an unfiltered answer. */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val filtered: Boolean = false,
)

internal data class EquityChangesResponse(
    val from: String,
    val to: String,
    val preliminary: Boolean,
    val openingEquity: Long,
    val movements: List<StatementRow>,
    val periodResult: Long,
    val closingEquity: Long,
    /** True when a dimension filter was applied (BR-FIN-016); absent from an unfiltered answer. */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val filtered: Boolean = false,
)

/**
 * UC-FIN-001 and UC-FIN-004..006: everything answered from the stored balances per account and period. The statements' ranges are
 * whole months of one fiscal year, the trial balance's any dates of one (slice 18a, BR-FIN-003); a year opens by computation
 * (BR-FIN-007). The statements are preliminary until the accountant reviews BR-FIN-004..006. Since slice 18a the income statement and
 * the balance sheet may carry a comparative column (BR-FIN-010), each column read by its own call of [income] or [sheet].
 */
@Service
internal class StatementService(
    private val data: FinData,
) {
    /**
     * UC-FIN-001: any two dates of one fiscal year (the controller checks). Under a [filter] (BR-FIN-016) the lines it keeps: the
     * closing entry's lines are left out (BR-FIN-015), so the "Cierre" columns are empty and the earlier years' result row is
     * computed from the matching result lines.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun trialBalance(
        from: LocalDate,
        to: LocalDate,
        level: Int,
        filter: DimensionFilter = DimensionFilter.NONE,
        allAccounts: Boolean = false,
    ): TrialBalanceResponse {
        data.requireExists(filter)
        val accounts = data.accountsByCode()
        val balances = data.balancesBetween(from, to, filter).map { if (filter.isEmpty) it.withClosingBefore() else it.operationsOnly() }
        // `accounts=ALL` (BR-FIN-003): every posting account with no figure joins with zeros, so its row at the level shows.
        val idle =
            if (allAccounts) {
                val seen = balances.mapTo(HashSet()) { it.account.id }
                data.postingAccounts().filter { it.id !in seen }.map { PostingBalance(it, Sides(), Sides(), Sides()) }
            } else {
                emptyList()
            }
        val rows =
            (balances + idle)
                .groupBy { rollUp(it.account.code, level) }
                .mapNotNull { (code, group) ->
                    // The row's account: the ancestor at the level, or the posting account itself when it is above the level.
                    val account = accounts[code] ?: group.first().account
                    val opening = group.fold(Sides()) { sum, balance -> sum + balance.opening }.net
                    val movement = group.fold(Sides()) { sum, balance -> sum + balance.range }
                    val entry = group.fold(Sides()) { sum, balance -> sum + balance.rangeClosing }
                    val closing = opening + movement.net + entry.net
                    if (!allAccounts &&
                        opening == 0L &&
                        movement.debit == 0L &&
                        movement.credit == 0L &&
                        entry.debit == 0L &&
                        entry.credit == 0L
                    ) {
                        null
                    } else {
                        TrialBalanceRow(
                            accountId = account.id,
                            code = account.code,
                            name = account.name,
                            family = account.family,
                            level = account.level,
                            accountStatus = account.status,
                            openingDebit = debtor(opening),
                            openingCredit = creditor(opening),
                            debit = movement.debit,
                            credit = movement.credit,
                            closingEntryDebit = entry.debit,
                            closingEntryCredit = entry.credit,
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
                closingEntryDebit = rows.sumOf { it.closingEntryDebit },
                closingEntryCredit = rows.sumOf { it.closingEntryCredit },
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
            filtered = !filter.isEmpty,
        )
    }

    /**
     * UC-FIN-004. The sections are cut so that the result is always income less costs and expenses of the range. With [compare]
     * (`compareFrom`, `compareTo`, the controller checks them), the comparative column of BR-FIN-010, read in the same snapshot.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun incomeStatement(
        from: YearMonth,
        to: YearMonth,
        compare: Pair<YearMonth, YearMonth>? = null,
        filter: DimensionFilter = DimensionFilter.NONE,
    ): IncomeStatementResponse {
        data.requireExists(filter)
        val accounts = data.accountsByCode()
        val current =
            income(data.balances(from.year, from.monthValue, to.monthValue, filter), accounts, from.toString(), to.toString())
                .copy(filtered = !filter.isEmpty)
        if (compare == null) return current
        val (compareFrom, compareTo) = compare
        // With a filter the comparative is filtered alike (BR-FIN-016), and "has data" is the filtered lines' own.
        val hasData = data.hasLines(compareFrom, compareTo)
        val other =
            income(
                data.balances(compareFrom.year, compareFrom.monthValue, compareTo.monthValue, filter),
                accounts,
                compareFrom.toString(),
                compareTo.toString(),
            )
        return current.copy(
            sections = compared(current.sections, other.sections, hasData),
            comparative =
                IncomeComparative(
                    from = compareFrom.toString(),
                    to = compareTo.toString(),
                    hasData = hasData,
                    result = compared(current.result, other.result, hasData),
                ),
        )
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

        fun section(key: IncomeSection): StatementSection {
            val members = balances.filter { IncomeSection.of(it.account.code) == key }
            val built = section(key.name, members, accounts, INCOME_DETAIL_LEVEL) { key.ownDirection(it.range) }
            val named = NAMED_ROWS[key] ?: return built
            // BR-FIN-017: each named row takes the accounts under its prefix; "the rest" takes what no named row did and shows only
            // when it is not zero, so the rows add up to the section.
            val taken =
                named.prefixes.map { (name, prefix) ->
                    name to
                        members.filter { ChartClassification.section(it.account.code) == null && it.account.code.startsWith(prefix) }
                }
            val groups =
                taken.map { (name, part) -> StatementGroup(name, part.sumOf { key.ownDirection(it.range) }) } +
                    listOfNotNull(
                        named.rest
                            ?.let { name ->
                                StatementGroup(
                                    name,
                                    built.amount - taken.sumOf { (_, part) -> part.sumOf { key.ownDirection(it.range) } },
                                )
                            }?.takeIf { it.amount != 0L },
                    )
            return built.copy(groups = groups)
        }

        val grossSales = section(IncomeSection.GROSS_SALES)
        val discounts = section(IncomeSection.SALES_DISCOUNTS)
        val costOfSales = section(IncomeSection.COST_OF_SALES)
        val operating = section(IncomeSection.OPERATING_EXPENSES)
        val otherIncome = section(IncomeSection.OTHER_INCOME)
        val financialIncome = section(IncomeSection.FINANCIAL_INCOME)
        val financialExpenses = section(IncomeSection.FINANCIAL_EXPENSES)
        val netSales = grossSales.amount - discounts.amount
        val grossProfit = netSales - costOfSales.amount
        val operatingResult = grossProfit - operating.amount
        val result = operatingResult + otherIncome.amount + financialIncome.amount - financialExpenses.amount
        val operatingAccounts =
            balances
                .filter {
                    IncomeSection.of(it.account.code) == IncomeSection.OPERATING_EXPENSES &&
                        ChartClassification.section(it.account.code) == null &&
                        it.account.code.startsWith(OPERATING_612)
                }.filter { it.range.debit != 0L || it.range.credit != 0L }
                .sortedBy { it.account.code }
                .map {
                    StatementRow(
                        it.account.code,
                        it.account.name,
                        it.range.net,
                        accounts[it.account.code]?.status ?: it.account.status,
                    )
                }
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
            operatingExpenseAccounts = operatingAccounts,
        )
    }

    /**
     * UC-FIN-005: as of the end of [asOf]. With [compareAsOf] (before [asOf], the controller checks), the comparative column of
     * BR-FIN-010 at the end of that month, inside its own fiscal year, read in the same snapshot.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun balanceSheet(
        asOf: YearMonth,
        level: Int = DEFAULT_LEVEL,
        compareAsOf: YearMonth? = null,
        filter: DimensionFilter = DimensionFilter.NONE,
    ): BalanceSheetResponse {
        data.requireExists(filter)
        val accounts = data.accountsByCode()

        // Under a filter the closing lines are left out and the earlier years' result is computed (BR-FIN-015 revised).
        fun sheetAt(month: YearMonth) =
            sheetOf(
                data
                    .balances(
                        month.year,
                        1,
                        month.monthValue,
                        filter,
                    ).map { if (filter.isEmpty) it.withClosing() else it.operationsOnly() },
                accounts,
                month.toString(),
                level,
            ).copy(filtered = !filter.isEmpty)
        val current = sheetAt(asOf)
        if (compareAsOf == null) return current
        // "Has data" is the stored counts' upper bound, as the filtered income statement's comparative (slice 18g).
        val hasData = data.hasLines(null, compareAsOf)
        val other = sheetAt(compareAsOf)
        return current.copy(
            groups = compared(current.groups, other.groups, hasData),
            comparative =
                SheetComparative(
                    asOf = compareAsOf.toString(),
                    hasData = hasData,
                    yearResult = compared(current.yearResult, other.yearResult, hasData),
                    priorYearsResult = compared(current.priorYearsResult, other.priorYearsResult, hasData),
                    totalAssets = compared(current.totalAssets, other.totalAssets, hasData),
                    totalLiabilitiesAndEquity = compared(current.totalLiabilitiesAndEquity, other.totalLiabilitiesAndEquity, hasData),
                    difference = compared(current.difference, other.difference, hasData),
                ),
        )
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
    ): BalanceSheetResponse = sheetOf(balances.map { it.withClosing() }, accounts, asOf, level)

    /** [sheet] over balances that already count the year-end closing lines (BR-FIN-015). */
    private fun sheetOf(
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
        filter: DimensionFilter = DimensionFilter.NONE,
    ): EquityChangesResponse {
        data.requireExists(filter)
        val accounts = data.accountsByCode()
        val balances =
            data.balances(from.year, from.monthValue, to.monthValue, filter).map {
                if (filter.isEmpty) it.withClosingBefore() else it.operationsOnly()
            }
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
            filtered = !filter.isEmpty,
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
                .map { (code, group) ->
                    val named = accounts[code] ?: group.first().account
                    StatementRow(code, named.name, group.sumOf(amount), named.status)
                }.filter { it.amount != 0L }
                .sortedBy { it.code }
        return StatementSection(key, members.sumOf(amount), rows)
    }

    private fun computed(
        key: String,
        amount: Long,
    ) = StatementSection(key, amount, emptyList())

    /**
     * The current [sections] with their comparison against the [other] column's sections of the same keys (BR-FIN-010): each row
     * present in either column shows in both, by code.
     */
    private fun compared(
        sections: List<StatementSection>,
        other: List<StatementSection>,
        hasData: Boolean,
    ): List<StatementSection> =
        sections.map { section ->
            val against = other.single { it.key == section.key }
            val mine = section.rows.associateBy { it.code }
            val theirs = against.rows.associateBy { it.code }
            val rows =
                (mine.keys + theirs.keys).sorted().map { code ->
                    val row = mine[code]
                    val amount = row?.amount ?: 0
                    StatementRow(
                        code = code,
                        name = row?.name ?: theirs.getValue(code).name,
                        amount = amount,
                        accountStatus = (row ?: theirs.getValue(code)).accountStatus,
                        compare = compared(amount, theirs[code]?.amount ?: 0, hasData),
                    )
                }
            val groups =
                section.groups?.map { group ->
                    group.copy(
                        compare =
                            compared(
                                group.amount,
                                against.groups
                                    .orEmpty()
                                    .firstOrNull { it.key == group.key }
                                    ?.amount ?: 0,
                                hasData,
                            ),
                    )
                }
            section.copy(rows = rows, compare = compared(section.amount, against.amount, hasData), groups = groups)
        }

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
        internal val SALES_DISCOUNTS = listOf("4110105", "4110205")
        internal const val FINANCIAL_EXPENSES = "6130101"
        internal const val FINANCIAL_INCOME = "6130102"

        /** The prefix of the named row "Gastos de operación (612)" and of the breakdown under it (BR-FIN-017, BR-FIN-019). */
        private const val OPERATING_612 = "612"

        private val BASIS = BigInteger.valueOf(10_000)

        /** BR-FIN-017's named rows of one section: the prefixes each takes by key, and the key of "the rest" when the section has one. */
        private class NamedRows(
            val prefixes: List<Pair<String, String>>,
            val rest: String?,
        )

        /**
         * The income statement's named rows (provisional P9, V231's `finance` and `resultRows`): net sales' goods and services
         * (the returns and discounts are their own section), the costs of products and of services, and the operating expenses'
         * 612 apart from the other family-6 expenses (the financial accounts are sections of their own).
         */
        private val NAMED_ROWS =
            mapOf(
                IncomeSection.GROSS_SALES to NamedRows(listOf("GOODS_SALES" to "41101", "SERVICE_INCOME" to "41102"), "OTHER_SALES"),
                IncomeSection.COST_OF_SALES to NamedRows(listOf("PRODUCT_COSTS" to "51101", "SERVICE_COSTS" to "51102"), "OTHER_COSTS"),
                IncomeSection.OPERATING_EXPENSES to NamedRows(listOf("OPERATING_612" to OPERATING_612), "OTHER_EXPENSES"),
            )

        /** [amount] against [comparative] (BR-FIN-010); every figure null when the compared period has no data. */
        fun compared(
            amount: Long,
            comparative: Long,
            hasData: Boolean,
        ): Compared {
            if (!hasData) return Compared(null, null, null)
            val variation = amount - comparative
            return Compared(comparative, variation, basisPoints(variation, comparative))
        }

        /**
         * [variation] in basis points of the absolute value of [base], rounded half away from zero in integer arithmetic; null on a
         * zero base (BR-FIN-010).
         */
        fun basisPoints(
            variation: Long,
            base: Long,
        ): Long? {
            if (base == 0L) return null
            val scaled = BigInteger.valueOf(variation).multiply(BASIS)
            val divisor = BigInteger.valueOf(base).abs()
            val magnitude =
                scaled
                    .abs()
                    .shiftLeft(1)
                    .add(divisor)
                    .divide(divisor.shiftLeft(1))
            return (if (scaled.signum() < 0) magnitude.negate() else magnitude).toLong()
        }

        /** The code of the ancestor at [level], or the code itself when the account is at or above that level. */
        fun rollUp(
            code: String,
            level: Int,
        ): String = code.take(CODE_LENGTHS[level - 1])
    }
}

/**
 * BR-FIN-004's sections of the income statement, the one classifier of a result account (families 4, 5 and 6) by its code: the
 * income statement ([StatementService.income]) cuts its sections with it, and the budget (slice 18c's `BudgetSection`, slice 18d's
 * budget against the actual, BR-REP-020) puts each account and each budget line in a section and a direction with it, so the budget
 * and the books are cut alike. [creditSide]: the account's own direction is credit less debit (BR-REP-014).
 */
internal enum class IncomeSection(
    val creditSide: Boolean,
) {
    GROSS_SALES(true),
    SALES_DISCOUNTS(false),
    COST_OF_SALES(false),
    OPERATING_EXPENSES(false),
    OTHER_INCOME(true),
    FINANCIAL_INCOME(true),
    FINANCIAL_EXPENSES(false),
    ;

    /** [sides] in this section's direction: credit less debit on the credit side, debit less credit otherwise. */
    fun ownDirection(sides: Sides): Long = if (creditSide) -sides.net else sides.net

    companion object {
        /**
         * The section of the account [code], or null for an account outside families 4, 5 and 6 (BR-FIN-004): the section the account
         * names for itself when it has one (an own chart, V338:Q14, [ChartClassification]), else the one its code gives. No V41
         * account names one.
         */
        fun of(code: String): IncomeSection? = ChartClassification.section(code) ?: byCode(code)

        private fun byCode(code: String): IncomeSection? =
            when {
                code.startsWith("41") ->
                    if (StatementService.SALES_DISCOUNTS.any(code::startsWith)) SALES_DISCOUNTS else GROSS_SALES
                code.startsWith("4") -> OTHER_INCOME
                code.startsWith("5") -> COST_OF_SALES
                code.startsWith(StatementService.FINANCIAL_EXPENSES) -> FINANCIAL_EXPENSES
                code.startsWith(StatementService.FINANCIAL_INCOME) -> FINANCIAL_INCOME
                code.startsWith("6") -> OPERATING_EXPENSES
                else -> null
            }
    }
}
