package com.bbacore.tax.rates

import com.bbacore.tax.api.LegalCalendar
import org.springframework.stereotype.Component
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth

/**
 * [LegalCalendar] with the holidays typed in code (Draft, unverified: Código de Trabajo art. 127 as the 14a list names it, the
 * afternoons of 24 and 31 December counted as business days). Holy Thursday and Good Friday are typed per year.
 */
@Component
internal class DatedLegalCalendar : LegalCalendar {
    override val typedYears: Set<Int> = HOLY_WEEK.keys

    override fun isBusinessDay(date: LocalDate): Boolean =
        date.dayOfWeek != DayOfWeek.SATURDAY && date.dayOfWeek != DayOfWeek.SUNDAY && !isHoliday(date)

    override fun businessDay(
        n: Int,
        month: YearMonth,
    ): LocalDate {
        require(n >= 1) { "the business day is counted from 1" }
        var counted = 0
        var day = month.atDay(1)
        while (day.month == month.month) {
            if (isBusinessDay(day) && ++counted == n) return day
            day = day.plusDays(1)
        }
        error("month $month has fewer than $n business days")
    }

    /** A holiday only in a typed year: the fixed days and Holy Week are typed together (an untyped year counts weekends only). */
    override fun isHoliday(date: LocalDate): Boolean {
        val holyWeek = HOLY_WEEK[date.year] ?: return false
        return (date.month to date.dayOfMonth) in FIXED || date in holyWeek
    }

    private companion object {
        // 15 August is PROVISIONAL (user, 2026-12-10): kept as the 14a list typed it, to be confirmed by the accountant with the other
        // legal dates (BR-TAX-025, a-62). It is a holiday only in the city of Guatemala, not national, so a due date on it may be a day late.
        val FIXED: Set<Pair<Month, Int>> =
            setOf(
                Month.JANUARY to 1,
                Month.MAY to 1,
                Month.JUNE to 30,
                Month.AUGUST to 15,
                Month.SEPTEMBER to 15,
                Month.OCTOBER to 20,
                Month.NOVEMBER to 1,
                Month.DECEMBER to 25,
            )

        /** Holy Thursday and Good Friday of each typed year (Easter: 2026-04-05, 2027-03-28, 2028-04-16). */
        val HOLY_WEEK: Map<Int, Set<LocalDate>> =
            mapOf(
                2026 to setOf(LocalDate.of(2026, 4, 2), LocalDate.of(2026, 4, 3)),
                2027 to setOf(LocalDate.of(2027, 3, 25), LocalDate.of(2027, 3, 26)),
                2028 to setOf(LocalDate.of(2028, 4, 13), LocalDate.of(2028, 4, 14)),
            )
    }
}
