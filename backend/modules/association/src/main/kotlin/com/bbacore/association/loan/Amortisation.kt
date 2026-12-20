package com.bbacore.association.loan

import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth

/** BR-ASO-013: how a loan is repaid. */
internal enum class LoanMethod {
    /** A level instalment; the first one at disbursement, with no interest. */
    ANTICIPADA,

    /** A level instalment; the first one a month after disbursement. */
    VENCIDA,

    /** half-up(P / n) of capital plus the period's interest. */
    CAPITAL_UNIFORME,

    /** A given instalment, each one overridable. */
    PLAN_VARIABLE,

    /** One payment at maturity, with simple interest on days over the day base. */
    UNICO,
}

/**
 * What a plan is computed from. Money is integer cents and the rate is basis points a year (a year rate of 14.50 % is 1450).
 * [instalments] is the term in instalments (1 for [LoanMethod.UNICO]); [fee] is the instalment of a [LoanMethod.PLAN_VARIABLE];
 * [overrides] replaces the payment of any instalment but the last, by number from 1; [maturity] and [dayBase] are for
 * [LoanMethod.UNICO].
 */
internal data class PlanSpec(
    val principal: Long,
    val rateBps: Int,
    val disbursedOn: LocalDate,
    val method: LoanMethod,
    val instalments: Int = 1,
    val fee: Long? = null,
    val overrides: Map<Int, Long> = emptyMap(),
    val maturity: LocalDate? = null,
    val dayBase: Int = 365,
)

/** One line of a plan: [opening] plus [interest] less [payment] leaves [closing]; [payment] is [interest] plus [capital]. */
internal data class Instalment(
    val number: Int,
    val dueOn: LocalDate,
    val opening: Long,
    val interest: Long,
    val capital: Long,
    val payment: Long,
    val closing: Long,
)

/** A plan the rules of BR-ASO-014 (or the spec's shape) refuse. `params` carry the instalment and the interest where there is one. */
internal class PlanRefused(
    val reason: Reason,
    val params: Map<String, Any> = emptyMap(),
) : RuntimeException(reason.name + params) {
    enum class Reason {
        /** The amount is under one cent for each instalment. */
        AMOUNT_BELOW_TERM,

        /** An instalment does not cover its interest (`number`, `interest`). */
        INSTALMENT_BELOW_INTEREST,

        /** An instalment would settle the loan before its term (`number`). */
        PLAN_SETTLES_EARLY,

        /** The spec is malformed: a term, a maturity, a day base, a fee or an override outside what the method takes. */
        SPEC_INVALID,
    }
}

/**
 * BR-ASO-013, BR-ASO-014 and ADR-0030 "Loan math": the exact amortisation. Rational arithmetic on [BigInteger], rounded half-up
 * to the cent once per figure; the last instalment is the balance plus its interest, so it absorbs what rounding left. No floating
 * point, no clock, no database.
 *
 * With `a` the rate in basis points and `b = 120 000` (twelve months of 10 000), the monthly rate is r = a / b and:
 * - the interest of a period is half-up(balance × a / b);
 * - the level instalment is P·r / (1 − (1 + r)^−n) = P·a·(a+b)^n / (b·((a+b)^n − b^n)), and, anticipated, that divided by (1 + r),
 *   which is P·a·(a+b)^(n−1) / ((a+b)^n − b^n); at a rate of zero it is P / n;
 * - a single payment's interest is half-up(P × a × days / (base × 10 000)).
 */
internal object Amortisation {
    private const val BASIS = 120_000L
    private const val YEAR_BASIS = 10_000L
    private val ALLOWED_BASES = setOf(360, 365)

    fun plan(spec: PlanSpec): List<Instalment> {
        validate(spec)
        return if (spec.method == LoanMethod.UNICO) single(spec) else periodic(spec)
    }

    private fun validate(spec: PlanSpec) {
        fun invalid(): Nothing = throw PlanRefused(PlanRefused.Reason.SPEC_INVALID)
        if (spec.principal <= 0 || spec.rateBps < 0) invalid()
        if (spec.method == LoanMethod.UNICO) {
            val maturity = spec.maturity ?: invalid()
            if (spec.instalments != 1 || !maturity.isAfter(spec.disbursedOn) || spec.dayBase !in ALLOWED_BASES) invalid()
            if (spec.fee != null || spec.overrides.isNotEmpty()) invalid()
            return
        }
        if (spec.instalments < 1 || spec.maturity != null) invalid()
        if (spec.method == LoanMethod.PLAN_VARIABLE) {
            if ((spec.fee ?: 0) <= 0) invalid()
        } else if (spec.fee != null) {
            invalid()
        }
        if (spec.overrides.any { (number, payment) -> number !in 1 until spec.instalments || payment <= 0 }) invalid()
        // V338 L40836: the amount must reach one cent for each instalment.
        if (spec.principal < spec.instalments) throw PlanRefused(PlanRefused.Reason.AMOUNT_BELOW_TERM)
    }

    private fun single(spec: PlanSpec): List<Instalment> {
        val maturity = checkNotNull(spec.maturity)
        val days = maturity.toEpochDay() - spec.disbursedOn.toEpochDay()
        val interest =
            halfUp(
                BigInteger.valueOf(spec.principal) * BigInteger.valueOf(spec.rateBps.toLong()) * BigInteger.valueOf(days),
                BigInteger.valueOf(spec.dayBase.toLong()) * BigInteger.valueOf(YEAR_BASIS),
            )
        return listOf(Instalment(1, maturity, spec.principal, interest, spec.principal, spec.principal + interest, 0))
    }

    private fun periodic(spec: PlanSpec): List<Instalment> {
        val anticipated = spec.method == LoanMethod.ANTICIPADA
        val n = spec.instalments
        val level = if (spec.method == LoanMethod.ANTICIPADA || spec.method == LoanMethod.VENCIDA) levelInstalment(spec) else 0L
        val equalCapital = halfUp(BigInteger.valueOf(spec.principal), BigInteger.valueOf(n.toLong()))
        val rows = ArrayList<Instalment>(n)
        var balance = spec.principal
        for (number in 1..n) {
            val interest =
                if (anticipated && number == 1) {
                    0L
                } else {
                    halfUp(BigInteger.valueOf(balance) * BigInteger.valueOf(spec.rateBps.toLong()), BigInteger.valueOf(BASIS))
                }
            val payment =
                when {
                    number == n -> balance + interest
                    number in spec.overrides -> spec.overrides.getValue(number)
                    spec.method == LoanMethod.CAPITAL_UNIFORME -> equalCapital + interest
                    spec.method == LoanMethod.PLAN_VARIABLE -> checkNotNull(spec.fee)
                    else -> level
                }
            if (number < n) {
                if (payment < interest || payment <= 0) {
                    throw PlanRefused(
                        PlanRefused.Reason.INSTALMENT_BELOW_INTEREST,
                        mapOf("number" to number, "interest" to interest),
                    )
                }
                if (payment >= balance + interest) throw PlanRefused(PlanRefused.Reason.PLAN_SETTLES_EARLY, mapOf("number" to number))
            }
            val capital = payment - interest
            val dueOn = dueDate(spec.disbursedOn, if (anticipated) number - 1 else number)
            rows += Instalment(number, dueOn, balance, interest, capital, payment, balance - capital)
            balance -= capital
        }
        return rows
    }

    /** The level instalment, rounded half-up once (the rate in [PlanSpec.rateBps]; see the class comment for the closed form). */
    private fun levelInstalment(spec: PlanSpec): Long {
        val principal = BigInteger.valueOf(spec.principal)
        val n = spec.instalments
        if (spec.rateBps == 0) return halfUp(principal, BigInteger.valueOf(n.toLong()))
        val a = BigInteger.valueOf(spec.rateBps.toLong())
        val b = BigInteger.valueOf(BASIS)
        val growth = a + b
        val powerN = growth.pow(n)
        val denominator = powerN - b.pow(n)
        return if (spec.method == LoanMethod.ANTICIPADA) {
            halfUp(principal * a * growth.pow(n - 1), denominator)
        } else {
            halfUp(principal * a * powerN, b * denominator)
        }
    }

    /**
     * The date of instalment k: the disbursement day, k months on, never chained from the previous date. A start on the last day of
     * its month stays on month-ends (V338 L40829); otherwise a day the month lacks becomes the month's last.
     */
    fun dueDate(
        disbursedOn: LocalDate,
        months: Int,
    ): LocalDate {
        val start = YearMonth.from(disbursedOn)
        val target = start.plusMonths(months.toLong())
        val day =
            if (disbursedOn.dayOfMonth == start.lengthOfMonth()) {
                target.lengthOfMonth()
            } else {
                minOf(disbursedOn.dayOfMonth, target.lengthOfMonth())
            }
        return target.atDay(day)
    }

    /**
     * BR-ASO-023: the plan after an extra capital payment shortened it. [original] is the loan's stored plan (never changed), [from] the
     * number of the first instalment not yet taken and [opening] the capital not yet due then (the balance less the owed capital). Each
     * row keeps the original's number and date, takes the interest of its period half-up on its opening balance (a single payment's is
     * simple interest over the days, an anticipated plan's first instalment has none), keeps the instalment (the level or given payment;
     * the equal capital plus the interest for [LoanMethod.CAPITAL_UNIFORME] unless the instalment was overridden) but never more than the
     * balance and its interest, and the last row, or the one that runs the balance out, closes at zero. The database's guard
     * (`association_plan_revision_guard`) re-proves every row with its own formulas.
     */
    fun remaining(
        spec: PlanSpec,
        original: List<Instalment>,
        from: Int,
        opening: Long,
    ): List<Instalment> {
        require(opening > 0 && from in 1..original.size)
        val last = original.size
        val rows = ArrayList<Instalment>()
        var balance = opening
        for (number in from..last) {
            val source = original[number - 1]
            val interest =
                when {
                    spec.method == LoanMethod.UNICO -> {
                        val maturity = checkNotNull(spec.maturity)
                        val days = maturity.toEpochDay() - spec.disbursedOn.toEpochDay()
                        halfUp(
                            BigInteger.valueOf(balance) * BigInteger.valueOf(spec.rateBps.toLong()) * BigInteger.valueOf(days),
                            BigInteger.valueOf(spec.dayBase.toLong()) * BigInteger.valueOf(YEAR_BASIS),
                        )
                    }
                    spec.method == LoanMethod.ANTICIPADA && number == 1 -> 0L
                    else -> halfUp(BigInteger.valueOf(balance) * BigInteger.valueOf(spec.rateBps.toLong()), BigInteger.valueOf(BASIS))
                }
            val payment =
                if (spec.method == LoanMethod.UNICO || number == last) {
                    balance + interest
                } else {
                    val target =
                        if (spec.method == LoanMethod.CAPITAL_UNIFORME &&
                            number !in spec.overrides
                        ) {
                            source.capital + interest
                        } else {
                            source.payment
                        }
                    minOf(balance + interest, target)
                }
            val capital = payment - interest
            rows += Instalment(number, source.dueOn, balance, interest, capital, payment, balance - capital)
            balance -= capital
            if (balance == 0L) break
        }
        check(balance == 0L) { "the revised plan runs the balance out at the last instalment" }
        return rows
    }

    /** `numerator / denominator` rounded half-up, both positive: floor((2n + d) / 2d). */
    internal fun halfUp(
        numerator: BigInteger,
        denominator: BigInteger,
    ): Long {
        val two = BigInteger.TWO
        return ((numerator * two + denominator) / (denominator * two)).longValueExact()
    }
}
