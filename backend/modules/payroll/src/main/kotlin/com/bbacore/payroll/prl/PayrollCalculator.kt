package com.bbacore.payroll.prl

import java.math.BigInteger
import java.time.LocalDate
import java.util.UUID

/**
 * What a run computes (BR-PRL-024..029, UC-PRL-017), as pure functions over the facts the service reads in set-based statements, so
 * every figure can be worked by hand in a unit test. Money is cents and quantities are thousandths (ADR-0005); each concept of each
 * employee is rounded half up to the cent once, from exact integer arithmetic (BR-PRL-025). Nothing here reads a clock or a table.
 */
internal object PayrollMath {
    /** `a * b / (c * d)` rounded half up, for non-negative [a], [b] and positive [c], [d]. */
    fun mulDiv(
        a: Long,
        b: Long,
        c: Long,
        d: Long = 1,
    ): Long {
        require(a >= 0 && b >= 0 && c > 0 && d > 0) { "mulDiv takes non-negative factors and positive divisors" }
        val numerator = BigInteger.valueOf(a).multiply(BigInteger.valueOf(b))
        val divisor = BigInteger.valueOf(c).multiply(BigInteger.valueOf(d))
        val (quotient, remainder) = numerator.divideAndRemainder(divisor)
        return quotient.add(if (remainder.shiftLeft(1) >= divisor) BigInteger.ONE else BigInteger.ZERO).longValueExact()
    }
}

/** The legal parameters and company settings one computation reads (BR-PRL-038, BR-PRL-025, BR-PRL-029). */
internal data class PayrollParameters(
    val igssLaboralBp: Long,
    val igssPatronalBp: Long,
    val irtraBp: Long,
    val intecapBp: Long,
    /** The incentive bonus of a whole month, cents. */
    val bonusMonthly: Long,
    /** 15 000 bp: overtime at one and a half times the hourly rate. */
    val extraBp: Long,
    /** 20 000 bp: holiday and rest-day hours at twice the hourly rate. */
    val doubleBp: Long,
    /** The day's ordinary limit in thousandths of an hour (12 000). */
    val maxDay: Long,
    val hourDivisor: Long,
    val aguinaldoBp: Long,
    val bono14Bp: Long,
    val severanceBp: Long,
    val vacationBp: Long,
    /** Null while the run is not one that closes a month, or the ISR rows are not needed. */
    val isr: IsrParameters?,
    /** The exemption of aguinaldo and Bono 14, in basis points of the monthly ordinary salary (10 000). */
    val exemptBp: Long,
)

internal data class IsrParameters(
    val singleDeduction: Long,
    val band1Limit: Long,
    val band1Bp: Long,
    val band2Fixed: Long,
    val band2Bp: Long,
)

/** One day of one guard's validated attendance. */
internal data class AttendanceFact(
    val date: LocalDate,
    val relief: Boolean,
    val present: Boolean,
    val hours: Long,
    val restDay: Boolean,
    val holiday: Boolean,
    val contractLineId: UUID,
)

/** The year to date of one employee from the approved runs of the earlier months (BR-PRL-028). */
internal data class YearToDate(
    /** Taxable pay of the months before this one. */
    val taxablePriorMonths: Long = 0,
    /** The worker's IGSS of the months before this one. */
    val igssPriorMonths: Long = 0,
    /** The ISR withheld by every approved run of the year so far. */
    val isrWithheld: Long = 0,
    val aguinaldoPaid: Long = 0,
    val bono14Paid: Long = 0,
)

internal data class EmployeeFacts(
    val fileId: UUID,
    val code: String,
    val guard: Boolean,
    val monthlySalary: Long,
    val hireDate: LocalDate,
    val terminationDate: LocalDate?,
    val attendance: List<AttendanceFact>,
    val absenceDays: Long,
    val vacationDays: Long,
    val extraHours: Long,
    val doubleHours: Long,
    val yearToDate: YearToDate,
)

internal data class PeriodFacts(
    val start: LocalDate,
    val end: LocalDate,
    /** `QUINCENAL` periods pay half a month; the month's one pays it whole. */
    val monthly: Boolean,
    /** The run closes its month (`Q2` or `MES`): the ISR is withheld in it (BR-PRL-028). */
    val closesMonth: Boolean,
)

/** One concept of one employee. [splittable]: a guard's salary-type pay, which the service splits by project (BR-PRL-031). */
internal data class ComputedLine(
    val concept: String,
    val quantity: Long?,
    val amount: Long,
    val splittable: Boolean = false,
)

internal data class EmployeeResult(
    val lines: List<ComputedLine>,
) {
    fun amount(concept: String): Long = lines.filter { it.concept == concept }.sumOf { it.amount }
}

internal object PayrollCalculator {
    const val SALARIO = "SALARIO"
    const val AUSENCIA = "AUSENCIA"
    const val RELEVO_ORDINARIO = "RELEVO_ORDINARIO"
    const val HORAS_EXTRA = "HORAS_EXTRA"
    const val HORAS_DOBLES = "HORAS_DOBLES"
    const val VACACION = "VACACION"
    const val BONIFICACION = "BONIFICACION"
    const val IGSS_LABORAL = "IGSS_LABORAL"
    const val ISR = "ISR"
    const val IGSS_PATRONAL = "IGSS_PATRONAL"
    const val INTECAP = "INTECAP"
    const val IRTRA = "IRTRA"
    const val PROVISION_AGUINALDO = "PROVISION_AGUINALDO"
    const val PROVISION_BONO14 = "PROVISION_BONO14"
    const val PROVISION_SEVERANCE = "PROVISION_SEVERANCE"
    const val PROVISION_VACATION = "PROVISION_VACATION"
    const val AGUINALDO_PAGO = "AGUINALDO_PAGO"
    const val BONO14_PAGO = "BONO14_PAGO"

    private const val MONTH_DAYS = 30L
    private const val QUINCENA_DAYS = 15L
    private const val THOUSAND = 1_000L
    private const val BP = 10_000L
    private const val MONTHS = 12

    /** The labour days a period pays in full (BR-PRL-021: half a month a quincena, 30 a month). */
    fun periodDays(period: PeriodFacts): Long = if (period.monthly) MONTH_DAYS else QUINCENA_DAYS

    /**
     * The days of [period] the employee is employed, capped at the period's labour days: the whole period when employed all of it
     * (so a February quincena is not short), else the calendar days between the hire and the termination (labour point, BR-PRL-026).
     */
    fun paidDays(
        period: PeriodFacts,
        facts: EmployeeFacts,
    ): Long {
        val full = periodDays(period)
        val from = maxOf(period.start, facts.hireDate)
        val to = facts.terminationDate?.let { minOf(period.end, it) } ?: period.end
        if (to < from) return 0
        if (from == period.start && to == period.end) return full
        val days = to.toEpochDay() - from.toEpochDay() + 1
        return minOf(days, full)
    }

    /** One ordinary period's concepts for one employee, in the order of BR-PRL-024..029; zero concepts are left out. */
    fun ordinary(
        period: PeriodFacts,
        facts: EmployeeFacts,
        parameters: PayrollParameters,
    ): EmployeeResult {
        val salary = facts.monthlySalary
        val days = paidDays(period, facts)
        val basePay = PayrollMath.mulDiv(salary, days, MONTH_DAYS)
        val bonus = PayrollMath.mulDiv(parameters.bonusMonthly, days, MONTH_DAYS)

        // Absences: a guard's `AUSENCIA` days (one per date) and the novedades' days, at salary / 30 each (BR-PRL-005, Confirmed).
        val attendanceAbsences =
            facts.attendance
                .filter { !it.relief && !it.present }
                .map { it.date }
                .distinct()
                .size * THOUSAND
        val absenceDays = attendanceAbsences + facts.absenceDays
        val absence = minOf(PayrollMath.mulDiv(salary, absenceDays, MONTH_DAYS * THOUSAND), basePay)

        // Vacation days taken are paid as salary but charged to the vacation provision: carved out of the base pay.
        val vacation = minOf(PayrollMath.mulDiv(salary, facts.vacationDays, MONTH_DAYS * THOUSAND), basePay - absence)

        val hours = hoursOf(facts, parameters)
        val relief = hourly(salary, hours.relief, BP, parameters)
        val extra = hourly(salary, hours.extra + facts.extraHours, parameters.extraBp, parameters)
        val double = hourly(salary, hours.double + facts.doubleHours, parameters.doubleBp, parameters)

        val lines = mutableListOf<ComputedLine>()

        fun add(
            concept: String,
            amount: Long,
            quantity: Long? = null,
            splittable: Boolean = false,
        ) {
            if (amount != 0L) lines += ComputedLine(concept, quantity, amount, splittable)
        }
        add(SALARIO, basePay - vacation, null, facts.guard)
        add(AUSENCIA, -absence, absenceDays, facts.guard)
        add(RELEVO_ORDINARIO, relief, hours.relief, facts.guard)
        add(HORAS_EXTRA, extra, hours.extra + facts.extraHours, facts.guard)
        add(HORAS_DOBLES, double, hours.double + facts.doubleHours, facts.guard)
        add(VACACION, vacation, facts.vacationDays)
        add(BONIFICACION, bonus)

        // One base serves the worker's IGSS, the employer's IGSS, INTECAP and IRTRA (BR-PRL-027): salary, relief, overtime, double
        // and vacation pay, less absences; the bonus is outside it.
        val base = basePay - absence + relief + extra + double
        val igss = PayrollMath.mulDiv(base, parameters.igssLaboralBp, BP)
        add(IGSS_LABORAL, igss)
        val isr =
            if (period.closesMonth && parameters.isr != null) {
                minOf(isrOf(period, facts, parameters, parameters.isr), maxOf(0, base + bonus - igss))
            } else {
                0
            }
        add(ISR, isr)
        add(IGSS_PATRONAL, PayrollMath.mulDiv(base, parameters.igssPatronalBp, BP))
        add(INTECAP, PayrollMath.mulDiv(base, parameters.intecapBp, BP))
        add(IRTRA, PayrollMath.mulDiv(base, parameters.irtraBp, BP))
        add(PROVISION_AGUINALDO, PayrollMath.mulDiv(base, parameters.aguinaldoBp, BP))
        add(PROVISION_BONO14, PayrollMath.mulDiv(base, parameters.bono14Bp, BP))
        add(PROVISION_SEVERANCE, PayrollMath.mulDiv(base, parameters.severanceBp, BP))
        add(PROVISION_VACATION, PayrollMath.mulDiv(base, parameters.vacationBp, BP))
        return EmployeeResult(lines)
    }

    private class Hours(
        val relief: Long,
        val extra: Long,
        val double: Long,
    )

    /**
     * A guard's attendance as hours (BR-PRL-024): per day, the day's own shifts first and then the reliefs; the day's first 12 hours
     * are the salary's (a shift) or the ordinary rate (a relief), the hours past 12 are overtime at 1.5, and every hour on a holiday
     * or a rest day is a double hour (BR-PRL-007, Confirmed b-03 b).
     */
    private fun hoursOf(
        facts: EmployeeFacts,
        parameters: PayrollParameters,
    ): Hours {
        var relief = 0L
        var extra = 0L
        var double = 0L
        facts.attendance
            .filter { it.present }
            .groupBy { it.date }
            .toSortedMap()
            .values
            .forEach { day ->
                var worked = 0L
                day.sortedBy { it.relief }.forEach { row ->
                    if (row.holiday || row.restDay) {
                        double += row.hours
                    } else {
                        val within = minOf(row.hours, maxOf(0, parameters.maxDay - worked))
                        if (row.relief) relief += within
                        extra += row.hours - within
                    }
                    worked += row.hours
                }
            }
        return Hours(relief, extra, double)
    }

    /** [hours] thousandths at [bp] of the hourly rate (salary / divisor), rounded half up once (BR-PRL-025). */
    private fun hourly(
        salary: Long,
        hours: Long,
        bp: Long,
        parameters: PayrollParameters,
    ): Long = if (hours == 0L) 0 else PayrollMath.mulDiv(salary * hours, bp, parameters.hourDivisor * THOUSAND * BP)

    /**
     * The ISR of salaries a run that closes a month withholds (BR-PRL-028, provisional on a-72 a): the taxable pay of the months
     * before this one, plus the monthly salary for each month left (this one included), plus what an aguinaldo or Bono 14 paid
     * exceeds its exemption, less the single deduction and the worker's IGSS paid and projected; the tax of BR-TAX-012's bands,
     * less what was withheld so far, spread over the months left, never below 0. The incentive bonus is outside the income.
     */
    fun isrOf(
        period: PeriodFacts,
        facts: EmployeeFacts,
        parameters: PayrollParameters,
        isr: IsrParameters,
    ): Long {
        val monthsLeft = (MONTHS - period.end.monthValue + 1).toLong()
        val salary = facts.monthlySalary
        val exempt = PayrollMath.mulDiv(salary, parameters.exemptBp, BP)
        val ytd = facts.yearToDate
        val excess = maxOf(0, ytd.aguinaldoPaid - exempt) + maxOf(0, ytd.bono14Paid - exempt)
        val income = ytd.taxablePriorMonths + salary * monthsLeft + excess
        val igss = ytd.igssPriorMonths + PayrollMath.mulDiv(salary, parameters.igssLaboralBp, BP) * monthsLeft
        val taxable = maxOf(0, income - isr.singleDeduction - igss)
        val tax =
            if (taxable <= isr.band1Limit) {
                PayrollMath.mulDiv(taxable, isr.band1Bp, BP)
            } else {
                isr.band2Fixed + PayrollMath.mulDiv(taxable - isr.band1Limit, isr.band2Bp, BP)
            }
        val pending = maxOf(0, tax - ytd.isrWithheld)
        return PayrollMath.mulDiv(pending, 1, monthsLeft)
    }
}
