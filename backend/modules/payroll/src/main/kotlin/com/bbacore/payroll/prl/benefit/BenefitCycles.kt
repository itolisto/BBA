package com.bbacore.payroll.prl.benefit

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * BR-PRL-048, BR-PRL-049: the cycles of the benefit accounts. The aguinaldo's starts on 1 December, Bono 14's on 1 July, the vacation's
 * on the hire anniversary and severance's is the hire date (one cycle that never closes). A leap-day hire has no fixed anniversary:
 * `LocalDate.plusYears` answers 28 February in a common year.
 */
internal object BenefitCycles {
    /** The first day of the cycle of [benefit] that holds [on]. */
    fun start(
        benefit: BenefitKind,
        on: LocalDate,
        hire: LocalDate,
    ): LocalDate =
        when (benefit) {
            BenefitKind.AGUINALDO -> lastOn(DECEMBER, on)
            BenefitKind.BONO14 -> lastOn(JULY, on)
            BenefitKind.INDEMNIZACION -> hire
            BenefitKind.VACACION -> anniversary(hire, on)
        }

    /** The last day of the cycle that starts on [start]; null for severance's one cycle. */
    fun end(
        benefit: BenefitKind,
        start: LocalDate,
        hire: LocalDate,
    ): LocalDate? =
        when (benefit) {
            BenefitKind.AGUINALDO, BenefitKind.BONO14 -> start.plusYears(1).minusDays(1)
            BenefitKind.INDEMNIZACION -> null
            BenefitKind.VACACION -> nextAnniversary(hire, start).minusDays(1)
        }

    /** The last hire anniversary on or before [on] (the hire date itself before the first one). */
    fun anniversary(
        hire: LocalDate,
        on: LocalDate,
    ): LocalDate {
        if (on < hire) return hire
        var years = ChronoUnit.YEARS.between(hire, on)
        while (!hire.plusYears(years + 1).isAfter(on)) years++
        while (years > 0 && hire.plusYears(years).isAfter(on)) years--
        return hire.plusYears(years)
    }

    /** The first hire anniversary after [start], an anniversary itself. */
    fun nextAnniversary(
        hire: LocalDate,
        start: LocalDate,
    ): LocalDate {
        var years = 0L
        while (hire.plusYears(years) < start) years++
        return hire.plusYears(years + 1)
    }

    /** BR-PRL-049: the full months elapsed between [start] and [on]; a month is full on the same day of the next month, or its last day. */
    fun fullMonths(
        start: LocalDate,
        on: LocalDate,
    ): Int {
        if (on < start) return 0
        var months = ChronoUnit.MONTHS.between(start, on).toInt()
        if (!start.plusMonths(months + 1L).isAfter(on)) months++
        return months
    }

    /**
     * BR-PRL-049: 1.25 days (1 250 thousandths) for each full month of the cycle, 12 months at most (15 000). **A cycle with an approved
     * opening** (user, 2026-12-18) accrues only the full months elapsed after the opening's date [openedOn] (the months the cycle had
     * run by then are inside the opening's days), and its cycle total, [openingDays] plus the accrual, stays within 15 000.
     */
    fun earnedDays(
        start: LocalDate,
        on: LocalDate,
        openedOn: LocalDate? = null,
        openingDays: Long = 0L,
    ): Long {
        val months = minOf(fullMonths(start, on), MONTHS_A_CYCLE)
        if (openedOn == null) return months * DAYS_A_MONTH
        val after = maxOf(months - minOf(fullMonths(start, openedOn), MONTHS_A_CYCLE), 0)
        return minOf(after * DAYS_A_MONTH, maxOf(MONTHS_A_CYCLE * DAYS_A_MONTH - openingDays, 0L))
    }

    private fun lastOn(
        month: Int,
        on: LocalDate,
    ): LocalDate {
        val candidate = LocalDate.of(on.year, month, 1)
        return if (candidate.isAfter(on)) candidate.minusYears(1) else candidate
    }

    private const val DECEMBER = 12
    private const val JULY = 7
    private const val MONTHS_A_CYCLE = 12
    private const val DAYS_A_MONTH = 1_250L
}
