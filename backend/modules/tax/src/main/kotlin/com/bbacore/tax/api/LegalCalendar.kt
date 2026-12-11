package com.bbacore.tax.api

import java.time.LocalDate
import java.time.YearMonth

/**
 * The business days of Guatemala for the legal deadlines (BR-TAX-025; payroll's holidays will read it too, BR-PRL-008): Monday to
 * Friday less a dated list of holidays kept in code. **Unverified data (Draft):** the holidays of Código de Trabajo art. 127 as the
 * 14a list names them, typed for 2026 to 2028 ([typedYears]); for a year not typed only weekends are non-business days.
 */
interface LegalCalendar {
    /** The years whose holidays are typed; any other year counts weekends only. */
    val typedYears: Set<Int>

    /** True when [date] is a Monday to Friday that is not a typed holiday. */
    fun isBusinessDay(date: LocalDate): Boolean

    /** True when [date] is a typed holiday, whatever its weekday (payroll's attendance rows, BR-PRL-022, slice 20c). */
    fun isHoliday(date: LocalDate): Boolean

    /** The [n]th business day of [month], counting from 1 (the tenth for BR-TAX-025). */
    fun businessDay(
        n: Int,
        month: YearMonth,
    ): LocalDate
}
