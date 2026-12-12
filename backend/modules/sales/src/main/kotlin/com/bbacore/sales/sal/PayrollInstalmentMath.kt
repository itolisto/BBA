package com.bbacore.sales.sal

import java.time.LocalDate
import java.time.YearMonth

/**
 * BR-PRL-034 (slice 20f): the arithmetic of an associate's instalments, pure so that `due`, the list of UC-SAL-047 and the tests all
 * read the same figures. A pay period ends on the 15th or on the month's last day; a plan has 5 to 24 instalments (R-19 a).
 */
internal object PayrollInstalmentMath {
    const val MIN_INSTALMENTS = 5
    const val MAX_INSTALMENTS = 24

    /** The instalment of a sale with [balance] cents open, [instalments] in its plan and [taken] live deductions: the last takes the rest. */
    fun nextAmount(
        balance: Long,
        instalments: Int,
        taken: Int,
    ): Long {
        if (balance <= 0) return 0
        val left = (instalments - taken).coerceAtLeast(1)
        return if (left == 1) balance else (balance / left).coerceAtLeast(1)
    }

    /** The instalments still to deduct. */
    fun instalmentsLeft(
        instalments: Int,
        taken: Int,
    ): Int = (instalments - taken).coerceAtLeast(0)

    /** Whether [date] ends a pay period: the 15th or the month's last day. */
    fun isPeriodEnd(date: LocalDate): Boolean = date.dayOfMonth == 15 || date == YearMonth.from(date).atEndOfMonth()

    /** The two pay-period ends of [month]: the 15th and its last day. */
    fun periodEnds(month: YearMonth): List<LocalDate> = listOf(month.atDay(15), month.atEndOfMonth())

    /**
     * The first pay period that ends after [date] for an employee paid [monthly] or by the fortnight: the default start of a plan
     * (UC-SAL-003 A17). A sale on the 15th starts at the month's end, one on the last day at the next month's 15th (or end).
     */
    fun firstPeriodEndAfter(
        date: LocalDate,
        monthly: Boolean,
    ): LocalDate {
        val month = YearMonth.from(date)
        val candidates =
            (if (monthly) listOf(month.atEndOfMonth()) else periodEnds(month)) +
                (if (monthly) listOf(month.plusMonths(1).atEndOfMonth()) else periodEnds(month.plusMonths(1)))
        return candidates.first { it.isAfter(date) }
    }

    /** The first pay period end on or after [from] (fortnightly: both ends of a month; monthly: the last day). */
    fun firstPeriodEndOnOrAfter(
        from: LocalDate,
        monthly: Boolean,
    ): LocalDate = firstPeriodEndAfter(from.minusDays(1), monthly)
}
