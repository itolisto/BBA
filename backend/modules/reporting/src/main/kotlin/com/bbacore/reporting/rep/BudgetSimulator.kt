package com.bbacore.reporting.rep

import java.math.BigInteger
import java.util.UUID
import kotlin.math.abs

// The budget's simulation, V270 T-BUD B4 (UC-REP-045, BR-REP-035): a pure function of rows and parameters, in integers.

/** BR-REP-035: the general adjustment's kind: a percentage in basis points, or a fixed amount in cents per month and account. */
internal enum class SimAdjustmentKind { PERCENT, FIXED }

/** BR-REP-035: `MONTHLY` keeps the base's months; `EVEN` spreads each row's annual amount in twelve equal parts. */
internal enum class SimSpread { MONTHLY, EVEN }

/** BR-REP-035: an exception's kind: a percentage of the base, a fixed amount, or a price times units. */
internal enum class SimExceptionKind { PERCENT, FIXED, PRICE }

/** One row of the base: a cell with its twelve months in cents. */
internal data class SimRow(
    val cell: BudgetCell,
    val months: List<Long>,
)

/** The general adjustment over [months] (distinct, 1 to 12): [value] in basis points for `PERCENT`, in cents for `FIXED`. */
internal data class SimAdjustment(
    val kind: SimAdjustmentKind,
    val value: Long,
    val months: Set<Int>,
)

/** A group rate: a percentage in basis points for a set of cells. */
internal data class SimGroup(
    val cells: List<BudgetCell>,
    val rate: Long,
)

/**
 * A per-account exception over [months] of its own. [cells] names the rows it covers (each of [accountId]); null is every row of the
 * account. `PERCENT` and `FIXED` carry [value]; `PRICE` carries [price] (cents per unit) and [units] (thousandths).
 */
internal data class SimException(
    val accountId: UUID,
    val cells: List<BudgetCell>?,
    val kind: SimExceptionKind,
    val value: Long?,
    val price: Long?,
    val units: Long?,
    val months: Set<Int>,
)

/** A final amount for one cell and month (1 to 12). */
internal data class SimOverride(
    val cell: BudgetCell,
    val month: Int,
    val amount: Long,
)

/** Everything a simulation takes. */
internal data class SimInput(
    val rows: List<SimRow>,
    val adjustment: SimAdjustment,
    val spread: SimSpread,
    val groups: List<SimGroup>,
    val exceptions: List<SimException>,
    val overrides: List<SimOverride>,
)

/**
 * A simulation that breaks a limit of BR-REP-035: [reason] is `GROUP_OVERLAP`, `EXCEPTION_OVERLAP`, `OVERRIDE_DUPLICATE`,
 * `EVEN_NEEDS_YEAR`, `RATE_RANGE`, `AMOUNT_RANGE` or `EMPTY`; [index] the position in `groups`, `exceptions` or `overrides` where it
 * applies, [cell] and [month] where they apply.
 */
internal class SimulationRefused(
    val reason: String,
    val index: Int? = null,
    val cell: BudgetCell? = null,
    val month: Int? = null,
) : RuntimeException(reason)

/**
 * BR-REP-035, UC-REP-045: the twelve months of every row after the even spread, the general adjustment, the group rates, the
 * exceptions and the final overrides, in this order, in integer cents and basis points, rounded half away from zero (V270's
 * `projected` L30244, `simulate` L30305-30324). Groups and exceptions compute from the base and replace the general result of their
 * cells; they do not compound. Nothing here reads a table or the clock.
 */
internal object BudgetSimulator {
    const val MIN_RATE = -10_000L
    const val MAX_RATE = 100_000L
    const val MAX_AMOUNT = BudgetAmounts.MAX_MONTH
    const val MAX_GROUPS = 20
    const val MAX_EXCEPTIONS = 2_000

    private const val BASIS = 10_000L
    private const val MONTHS = BudgetAmounts.MONTHS
    private val ALL_MONTHS = (1..MONTHS).toSet()
    private val THOUSAND = BigInteger.valueOf(1_000)
    private val HALF_THOUSAND = BigInteger.valueOf(500)

    /** The cents left by a split go, among equal remainders, to the cell first in this order: cost centre, business line, none last. */
    private val TIE_ORDER =
        compareBy<BudgetCell>(
            { it.costCenterId == null },
            { it.costCenterId?.toString() },
            { it.businessLineId == null },
            { it.businessLineId?.toString() },
        )

    /** The result's months for each row of [input], in its order; [SimulationRefused] when a limit is broken. */
    fun simulate(input: SimInput): List<BudgetAmounts> {
        validate(input)
        val rows = input.rows
        val even = input.spread == SimSpread.EVEN
        val position = rows.withIndex().associate { (i, row) -> row.cell to i }
        // The base: the rows as sent, or, with the even spread, each one's annual amount in twelve equal parts.
        val annual = rows.map { row -> row.months.sum() }
        val base = rows.mapIndexed { i, row -> (if (even) BudgetAmounts.equalParts(annual[i]).months else row.months).toLongArray() }
        val result = base.map { it.copyOf() }
        val adjustment = input.adjustment

        when (adjustment.kind) {
            SimAdjustmentKind.PERCENT ->
                rows.indices.forEach { i -> percent(annual[i], base[i], adjustment.value, adjustment.months, even, result[i]) }
            SimAdjustmentKind.FIXED ->
                rows.indices.groupBy { rows[it].cell.accountId }.values.forEach { members ->
                    val ordered = members.sortedWith(compareBy<Int, BudgetCell>(TIE_ORDER) { rows[it].cell })
                    adjustment.months.forEach { month ->
                        val shares = split(adjustment.value, ordered) { base[it][month - 1] }
                        ordered.forEachIndexed { k, i -> result[i][month - 1] = base[i][month - 1] + shares[k] }
                    }
                }
        }

        input.groups.forEach { group ->
            group.cells.forEach { cell ->
                val i = checkNotNull(position[cell]) { "a group names a cell that is none of the rows" }
                percent(annual[i], base[i], group.rate, adjustment.months, even, result[i])
            }
        }

        input.exceptions.forEach { exception ->
            val members = membersOf(exception, rows, position).sortedWith(compareBy<Int, BudgetCell>(TIE_ORDER) { rows[it].cell })
            when (exception.kind) {
                SimExceptionKind.PERCENT ->
                    members.forEach { i ->
                        percent(annual[i], base[i], checkNotNull(exception.value), exception.months, even, result[i])
                    }
                SimExceptionKind.FIXED ->
                    exception.months.forEach { month ->
                        val shares = split(checkNotNull(exception.value), members) { base[it][month - 1] }
                        members.forEachIndexed { k, i -> result[i][month - 1] = base[i][month - 1] + shares[k] }
                    }
                SimExceptionKind.PRICE -> {
                    val target = priceTimesUnits(checkNotNull(exception.price), checkNotNull(exception.units))
                    exception.months.forEach { month ->
                        // The difference from the members' base total, split as a fixed amount: the members then add up to the target.
                        val difference = target - members.sumOf { base[it][month - 1] }
                        val shares = split(difference, members) { base[it][month - 1] }
                        members.forEachIndexed { k, i -> result[i][month - 1] = base[i][month - 1] + shares[k] }
                    }
                }
            }
        }

        input.overrides.forEach { override ->
            val i = checkNotNull(position[override.cell]) { "an override names a cell that is none of the rows" }
            result[i][override.month - 1] = override.amount
        }

        rows.indices.forEach { i ->
            result[i].forEachIndexed { m, amount ->
                if (abs(amount) > MAX_AMOUNT) throw SimulationRefused("AMOUNT_RANGE", cell = rows[i].cell, month = m + 1)
            }
        }
        return result.map { BudgetAmounts(it.toList()) }
    }

    /**
     * BR-REP-035, UC-REP-045 Step 4: the first failure, in this order: nothing to simulate, the even spread over less than the year, a
     * rate out of range, an amount out of range, a cell in two groups, a cell and month in two exceptions, two overrides for one cell
     * and month.
     */
    private fun validate(input: SimInput) {
        val rows = input.rows
        val position = rows.withIndex().associate { (i, row) -> row.cell to i }
        if (rows.isEmpty()) throw SimulationRefused("EMPTY")
        input.groups.forEachIndexed { index, group -> if (group.cells.isEmpty()) throw SimulationRefused("EMPTY", index) }
        input.exceptions.forEachIndexed { index, exception ->
            if (membersOf(exception, rows, position).isEmpty()) throw SimulationRefused("EMPTY", index)
        }
        if (input.spread == SimSpread.EVEN && input.adjustment.months != ALL_MONTHS) throw SimulationRefused("EVEN_NEEDS_YEAR")

        if (input.adjustment.kind == SimAdjustmentKind.PERCENT && input.adjustment.value !in MIN_RATE..MAX_RATE) {
            throw SimulationRefused("RATE_RANGE")
        }
        input.groups.forEachIndexed { index, group -> if (group.rate !in MIN_RATE..MAX_RATE) throw SimulationRefused("RATE_RANGE", index) }
        input.exceptions.forEachIndexed { index, exception ->
            if (exception.kind == SimExceptionKind.PERCENT && checkNotNull(exception.value) !in MIN_RATE..MAX_RATE) {
                throw SimulationRefused("RATE_RANGE", index)
            }
        }

        if (input.adjustment.kind == SimAdjustmentKind.FIXED && abs(input.adjustment.value) > MAX_AMOUNT) {
            throw SimulationRefused("AMOUNT_RANGE")
        }
        input.exceptions.forEachIndexed { index, exception ->
            when (exception.kind) {
                SimExceptionKind.PERCENT -> Unit
                SimExceptionKind.FIXED ->
                    if (abs(checkNotNull(exception.value)) > MAX_AMOUNT) throw SimulationRefused("AMOUNT_RANGE", index)
                SimExceptionKind.PRICE -> {
                    val price = checkNotNull(exception.price)
                    val units = checkNotNull(exception.units)
                    if (price < 0 || price > MAX_AMOUNT || units < 0) throw SimulationRefused("AMOUNT_RANGE", index)
                    if (BigInteger
                            .valueOf(price)
                            .multiply(BigInteger.valueOf(units))
                            .add(HALF_THOUSAND)
                            .divide(THOUSAND) >
                        BigInteger.valueOf(MAX_AMOUNT)
                    ) {
                        throw SimulationRefused("AMOUNT_RANGE", index)
                    }
                }
            }
        }
        input.overrides.forEachIndexed { index, override ->
            if (abs(override.amount) > MAX_AMOUNT) throw SimulationRefused("AMOUNT_RANGE", index, override.cell, override.month)
        }

        val grouped = mutableSetOf<BudgetCell>()
        input.groups.forEachIndexed { index, group ->
            group.cells.forEach { cell -> if (!grouped.add(cell)) throw SimulationRefused("GROUP_OVERLAP", index, cell) }
        }

        val excepted = mutableSetOf<Pair<BudgetCell, Int>>()
        input.exceptions.forEachIndexed { index, exception ->
            membersOf(exception, rows, position).forEach { i ->
                exception.months.sorted().forEach { month ->
                    if (!excepted.add(rows[i].cell to month)) throw SimulationRefused("EXCEPTION_OVERLAP", index, rows[i].cell, month)
                }
            }
        }

        val overridden = mutableSetOf<Pair<BudgetCell, Int>>()
        input.overrides.forEachIndexed { index, override ->
            if (!overridden.add(override.cell to override.month)) {
                throw SimulationRefused("OVERRIDE_DUPLICATE", index, override.cell, override.month)
            }
        }
    }

    /** The positions of the rows an exception covers: the named cells that are rows, or every row of its account. */
    private fun membersOf(
        exception: SimException,
        rows: List<SimRow>,
        position: Map<BudgetCell, Int>,
    ): List<Int> =
        exception.cells?.mapNotNull { position[it] }?.distinct()
            ?: rows.indices.filter { rows[it].cell.accountId == exception.accountId }

    /**
     * Over [months], [into] takes [base] plus [rate] basis points. With the even spread and all twelve months the percentage is applied
     * to the [annual] amount and the result spread in twelve equal parts, December the rest (BR-REP-014); otherwise each month is
     * rounded alone. The other months of [into] are left as they were.
     */
    private fun percent(
        annual: Long,
        base: LongArray,
        rate: Long,
        months: Set<Int>,
        even: Boolean,
        into: LongArray,
    ) {
        if (even && months == ALL_MONTHS) {
            BudgetAmounts.equalParts(applyRate(annual, rate)).months.forEachIndexed { m, amount -> into[m] = amount }
        } else {
            months.forEach { month -> into[month - 1] = applyRate(base[month - 1], rate) }
        }
    }

    /** [amount] times (10 000 + [rate]) ÷ 10 000, rounded half away from zero. */
    private fun applyRate(
        amount: Long,
        rate: Long,
    ): Long = divideHalfAway(amount * (BASIS + rate), BASIS)

    /** [numerator] ÷ [denominator] (positive) rounded half away from zero. */
    internal fun divideHalfAway(
        numerator: Long,
        denominator: Long,
    ): Long {
        require(denominator > 0)
        val quotient = numerator / denominator
        val remainder = numerator % denominator
        return if (abs(remainder) * 2 >= denominator) quotient + (if (numerator < 0) -1 else 1) else quotient
    }

    /** `price × units ÷ 1 000` rounded half away from zero (both are never negative here), units in thousandths. */
    private fun priceTimesUnits(
        price: Long,
        units: Long,
    ): Long =
        BigInteger
            .valueOf(price)
            .multiply(BigInteger.valueOf(units))
            .add(HALF_THOUSAND)
            .divide(THOUSAND)
            .toLong()

    /**
     * [amount] split among [members] (positions in tie order) by the weights `|n|` of [weight], each getting
     * `floor(|amount| × weight ÷ total)` and the cents left going one each to the largest remainders, a tie to the member first in
     * the order; every weight 0 splits equally (V270 L30317-30324). The sign of [amount] applies to the shares; the answer is in
     * [members]' order and always adds up to [amount].
     */
    private fun split(
        amount: Long,
        members: List<Int>,
        weight: (Int) -> Long,
    ): LongArray {
        val magnitude = BigInteger.valueOf(abs(amount))
        var weights = members.map { abs(weight(it)) }
        if (weights.sum() == 0L) weights = members.map { 1L }
        val total = BigInteger.valueOf(weights.sum())
        val parts = weights.map { magnitude.multiply(BigInteger.valueOf(it)).divideAndRemainder(total) }
        val shares = LongArray(members.size) { parts[it][0].toLong() }
        val left = (abs(amount) - shares.sum()).toInt()
        parts.indices
            .sortedWith(compareByDescending<Int> { parts[it][1] }.thenBy { it })
            .take(left)
            .forEach { shares[it] += 1 }
        val sign = if (amount < 0) -1L else 1L
        return LongArray(shares.size) { shares[it] * sign }
    }
}
