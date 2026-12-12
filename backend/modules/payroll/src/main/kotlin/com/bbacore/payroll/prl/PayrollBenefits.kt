package com.bbacore.payroll.prl

import java.time.LocalDate

/**
 * BR-PRL-036: which part of an aguinaldo a run pays. `FULL` is the default, the whole of it in December for everyone not yet paid;
 * `FIRST_HALF` and `SECOND_HALF` are runs for the employees chosen (the 50 % December, 50 % January split of BR-TAX-020).
 */
internal enum class AguinaldoPart { FULL, FIRST_HALF, SECOND_HALF }

/** One row of an employee's salary history: [monthly] cents in force from [validFrom] until the next row. */
internal data class SalaryRow(
    val validFrom: LocalDate,
    val monthly: Long,
)

/**
 * What the aguinaldo and Bono 14 owe (BR-TAX-020, BR-TAX-021; provisional on the labour reviewer's flag, BR-PRL-036), as pure
 * functions over the facts the computation reads, so each figure can be worked by hand. A benefit year is the [windowDays] days
 * ending the day the run's period ends (1 December to 30 November for the aguinaldo, 1 July to 30 June for Bono 14); the service
 * days are the days of it the employee was employed. Money is cents, rounded half up once (BR-PRL-025).
 */
internal object PayrollBenefits {
    /** The first day of the benefit year that ends on [end]. */
    fun windowStart(end: LocalDate): LocalDate = end.minusYears(1).plusDays(1)

    /** The days of the benefit year that ends on [end]: 365, or 366 when it holds a 29 February. */
    fun windowDays(end: LocalDate): Long = end.toEpochDay() - windowStart(end).toEpochDay() + 1

    /** The days of the year ending [end] the employee was employed: from the hire to the termination, 0 when none. */
    fun serviceDays(
        end: LocalDate,
        hire: LocalDate,
        termination: LocalDate?,
    ): Long {
        val from = maxOf(windowStart(end), hire)
        val to = termination?.let { minOf(end, it) } ?: end
        return if (to < from) 0 else to.toEpochDay() - from.toEpochDay() + 1
    }

    /** The salary in force on [date]: the latest row not after it, or null when the history starts later. */
    fun salaryOn(
        history: List<SalaryRow>,
        date: LocalDate,
    ): Long? = history.filter { it.validFrom <= date }.maxByOrNull { it.validFrom }?.monthly

    /**
     * BR-TAX-020: 100 % of the ordinary monthly salary in force at the year's end, in proportion to the days served (a whole year
     * pays it whole).
     */
    fun aguinaldo(
        history: List<SalaryRow>,
        end: LocalDate,
        hire: LocalDate,
        termination: LocalDate?,
    ): Long {
        val days = serviceDays(end, hire, termination)
        val salary = salaryOn(history, end) ?: return 0
        return if (days == 0L) 0 else PayrollMath.mulDiv(salary, days, windowDays(end))
    }

    /**
     * BR-TAX-021: one month's pay on the average ordinary salary of the year, in proportion to the days served: the salary in
     * force on each day served, summed, over the year's days. A whole year at one salary pays that salary.
     */
    fun bono14(
        history: List<SalaryRow>,
        end: LocalDate,
        hire: LocalDate,
        termination: LocalDate?,
    ): Long {
        val from = maxOf(windowStart(end), hire)
        val to = termination?.let { minOf(end, it) } ?: end
        if (to < from) return 0
        val rows = history.sortedBy { it.validFrom }
        var total = 0L
        rows.forEachIndexed { index, row ->
            val segmentFrom = maxOf(row.validFrom, from)
            val segmentTo =
                rows
                    .getOrNull(index + 1)
                    ?.validFrom
                    ?.minusDays(1)
                    ?.let { minOf(it, to) } ?: to
            if (segmentTo >= segmentFrom) total += row.monthly * (segmentTo.toEpochDay() - segmentFrom.toEpochDay() + 1)
        }
        return if (total == 0L) 0 else PayrollMath.mulDiv(total, 1, windowDays(end))
    }

    /** What the run pays of an entitlement [owed], given what live runs of the year already paid: null when nothing is left. */
    fun payment(
        part: AguinaldoPart,
        owed: Long,
        paid: Long,
    ): Long? {
        val amount =
            when (part) {
                AguinaldoPart.FULL -> if (paid > 0) 0 else owed
                AguinaldoPart.FIRST_HALF -> if (paid > 0) 0 else PayrollMath.mulDiv(owed, 1, 2)
                AguinaldoPart.SECOND_HALF -> owed - paid
            }
        return amount.takeIf { it > 0 }
    }

    /** What the employee's provision does not cover of [payment]: the line the run books to the expense (BR-PRL-036). */
    fun shortfall(
        payment: Long,
        provisionBalance: Long,
    ): Long = maxOf(0, payment - maxOf(0, provisionBalance))
}
