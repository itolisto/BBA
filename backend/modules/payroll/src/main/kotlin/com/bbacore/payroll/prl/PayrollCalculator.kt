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

/** The legal parameters and company settings one computation reads (BR-PRL-038, BR-PRL-025); the provisions' fractions are fixed (BR-PRL-029). */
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
    /**
     * T-PRL P3 (BR-PRL-043, BR-PRL-044..046), set only for a run that closes the month: the commission, the extra bonus and the
     * productivity incentive of the month (cents, already prorated by the ÷ 30 split of a change of the 16th), whether the incentive
     * is in the contribution base (the opt-in adds the incentive bonus only; the productivity incentive is always in it, BR-PRL-044),
     * the loan's instalment already capped at its balance and the association fee.
     */
    val commission: Long = 0,
    val extraBonus: Long = 0,
    val productivity: Long = 0,
    val optIn: Boolean = false,
    val loanInstalment: Long = 0,
    val fee: Long = 0,
    /**
     * HR-2 (BR-PRL-073, provisional on Open conflict #48), a `SALARIO_FIJO` file only: the backed salary adjustment of the period's IGSS
     * suspensions and of its approved `AUSENCIA_SIN_GOCE` documents that carry one, each prorated to the days inside the period (already
     * summed, in cents). It is deducted inside the `AUSENCIA` line, in place of the salary ÷ 30 × days of the documents it replaces.
     */
    val absenceAdjustmentCents: Long = 0,
    /**
     * T-PRL-RUN RUN-4 (BR-PRL-061): the ISR the operator typed for the month, which the run withholds instead of the rule's figure (0 allowed);
     * null: the rule's. It binds only a run that closes the month.
     */
    val isrOverride: Long? = null,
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
    /** BR-PRL-061: the ISR the rule gives, whatever the line holds (the operator's amount replaces it), kept as the entry's `estimated`. */
    val ruleIsr: Long = 0,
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

    /** The earning of a fortnight advance's run (BR-PRL-021). */
    const val ANTICIPO = "ANTICIPO"

    /** The advance a month's settlement nets: a positive deduction (BR-PRL-021, BR-PRL-026). */
    const val ANTICIPO_APLICADO = "ANTICIPO_APLICADO"

    /** T-PRL P3 (BR-PRL-043): the standing commission, an earning of the run that closes the month. */
    const val COMISION = "COMISION"

    /** T-PRL P3 (BR-PRL-043): the extra salary bonus, an earning. */
    const val BONO_EXTRA = "BONO_EXTRA"

    /** T-PRL P3 (BR-PRL-043): the productivity incentive, an earning outside the ISR income. */
    const val INCENTIVO_PRODUCTIVIDAD = "INCENTIVO_PRODUCTIVIDAD"

    /** T-PRL P3 (BR-PRL-046): the instalment of the employee's loan, a positive deduction. */
    const val PRESTAMO_ABONO = "PRESTAMO_ABONO"

    /** T-PRL P3 (BR-PRL-046): the association fee, a positive deduction. */
    const val CUOTA_ASOCIACION = "CUOTA_ASOCIACION"

    /**
     * T-PRL P4 (BR-PRL-036, BR-PRL-050): what a 20h run nets of the employee's `PAGADA` applications, a negative earning of -A beside the
     * payment line S, so that gross and net are S - A.
     */
    const val APLICACION_NETEADA = "APLICACION_NETEADA"

    /** T-PRL-RUN RUN-4 (BR-PRL-058): a court-ordered withholding, a positive deduction taken after the advance. */
    const val RETENCION_JUDICIAL = "RETENCION_JUDICIAL"

    /** BR-PRL-059: a salary advance recovered whole in the settlement (T-TRE's, never the fortnight advance of [ANTICIPO_APLICADO]). */
    const val ANTICIPO_EXTRAORDINARIO = "ANTICIPO_EXTRAORDINARIO"

    /** BR-PRL-060 (V338 L35213): the association fee's `TASA` mode, 3 % in basis points. */
    const val FEE_RATE_BP = 300L

    /** BR-PRL-060: the fee of the `TASA` mode, [FEE_RATE_BP] of [base] (the month's salary after absences), rounded half up. */
    fun rateFee(base: Long): Long = PayrollMath.mulDiv(maxOf(0, base), FEE_RATE_BP, BP)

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

    /**
     * The earnings that are always in the base of the worker's IGSS and the employer's IGSS, INTECAP and IRTRA (BR-PRL-027, BR-PRL-044,
     * V3-C9): salary, absences, relief, overtime, double pay, vacation, commission, extra bonus and productivity incentive. The one list:
     * the calculator and the IGSS report (UC-PRL-034) both read it.
     */
    val CONTRIBUTION_CONCEPTS =
        listOf(
            SALARIO,
            AUSENCIA,
            RELEVO_ORDINARIO,
            HORAS_EXTRA,
            HORAS_DOBLES,
            VACACION,
            COMISION,
            BONO_EXTRA,
            INCENTIVO_PRODUCTIVIDAD,
        )

    /**
     * The contribution base: the [core] (the sum of the lines of [CONTRIBUTION_CONCEPTS]) plus the incentive bonus (BR-PRL-045, the Q250)
     * only for a file that opts in. The calculator and the IGSS report both take it from here.
     */
    fun contributionBase(
        core: Long,
        incentiveBonus: Long,
        optIn: Boolean,
    ): Long = core + if (optIn) incentiveBonus else 0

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
        val absence = minOf(PayrollMath.mulDiv(salary, absenceDays, MONTH_DAYS * THOUSAND) + facts.absenceAdjustmentCents, basePay)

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
        add(COMISION, facts.commission)
        add(BONO_EXTRA, facts.extraBonus)
        add(INCENTIVO_PRODUCTIVIDAD, facts.productivity)

        // One base serves the worker's IGSS, the employer's IGSS, INTECAP and IRTRA (BR-PRL-027): salary, relief, overtime, double
        // and vacation pay, less absences, and the commission, the extra bonus and the productivity incentive whoever the employee is
        // (BR-PRL-044, V3-C9); the incentive bonus (the Q250) joins it only with the employee's opt-in (BR-PRL-045). The wage of
        // BR-PRL-029 is the same without the productivity incentive; the ordinary pay is that wage less the overtime and the double pay.
        val ordinaryPay = basePay - absence + relief + facts.commission + facts.extraBonus
        val wage = ordinaryPay + extra + double
        val base = contributionBase(lines.filter { it.concept in CONTRIBUTION_CONCEPTS }.sumOf { it.amount }, bonus, facts.optIn)
        val igss = PayrollMath.mulDiv(base, parameters.igssLaboralBp, BP)
        add(IGSS_LABORAL, igss)
        val ruleIsr =
            if (period.closesMonth && parameters.isr != null) {
                minOf(isrOf(period, facts, parameters, parameters.isr), maxOf(0, wage + bonus + facts.productivity - igss))
            } else {
                0
            }
        add(ISR, if (period.closesMonth) facts.isrOverride ?: ruleIsr else 0)
        add(IGSS_PATRONAL, PayrollMath.mulDiv(base, parameters.igssPatronalBp, BP))
        add(INTECAP, PayrollMath.mulDiv(base, parameters.intecapBp, BP))
        add(IRTRA, PayrollMath.mulDiv(base, parameters.irtraBp, BP))
        add(PRESTAMO_ABONO, facts.loanInstalment)
        add(CUOTA_ASOCIACION, facts.fee)
        provisions(ordinaryPay, wage).forEach { (concept, amount) -> add(concept, amount) }
        return EmployeeResult(lines, ruleIsr)
    }

    /**
     * BR-PRL-029 (T-PRL P2, R-45, V270's fractions; provisional on a-71): each provision is rounded half up once, to the cent, from its
     * exact value. Aguinaldo and Bono 14 are the [ordinary] pay over 12, vacation the [wage] over 24, severance the wage over 12 plus the
     * ordinary pay over 72, that is (6 x wage + ordinary) over 72 in one division. The ordinary pay is `SALARIO` + `AUSENCIA` +
     * `RELEVO_ORDINARIO` + `VACACION`, the wage that plus `HORAS_EXTRA` + `HORAS_DOBLES`. A salary of Q5,000.00 gives 41 667, 41 667,
     * 48 611 and 20 833 cents (aguinaldo, Bono 14, severance, vacation).
     */
    fun provisions(
        ordinary: Long,
        wage: Long,
    ): List<Pair<String, Long>> =
        listOf(
            PROVISION_AGUINALDO to PayrollMath.mulDiv(ordinary, 1, 12),
            PROVISION_BONO14 to PayrollMath.mulDiv(ordinary, 1, 12),
            PROVISION_SEVERANCE to PayrollMath.mulDiv(6 * wage + ordinary, 1, 72),
            PROVISION_VACATION to PayrollMath.mulDiv(wage, 1, 24),
        )

    /**
     * BR-PRL-054 (RUN-2): the advance a rule sets for a file of the cut, in cents: the cut's rate or the file's own (basis points of the
     * monthly salary in force on the 15th, rounded half up to the cent), a fixed amount, or none.
     */
    fun advance(
        monthlySalary: Long,
        rule: AdvanceRule,
        generalRateBp: Int,
    ): Long =
        when (rule.mode) {
            AdvanceMode.GENERAL -> PayrollMath.mulDiv(monthlySalary, generalRateBp.toLong(), BP)
            AdvanceMode.PORCENTAJE -> PayrollMath.mulDiv(monthlySalary, checkNotNull(rule.rateBp).toLong(), BP)
            AdvanceMode.MONTO -> checkNotNull(rule.amount)
            AdvanceMode.OMITIR -> 0
        }

    /**
     * BR-PRL-054: what the employee has earned in the month up to [upTo] (the 15th, or the month's end): the salary for the days in service
     * on the labour month of 30 days (a whole span is the whole 15 or 30 days), floored to the cent, less the absence losses of the approved
     * documents ([absenceMilliDays], thousandths of a day, at salary / 30 each), never below 0.
     */
    fun earnedTo(
        monthlySalary: Long,
        hireDate: LocalDate,
        terminationDate: LocalDate?,
        monthStart: LocalDate,
        upTo: LocalDate,
        absenceMilliDays: Long,
    ): Long {
        val from = maxOf(monthStart, hireDate)
        val to = minOf(upTo, terminationDate ?: upTo)
        if (to < from) return 0
        val full = if (upTo.dayOfMonth == upTo.lengthOfMonth()) MONTH_DAYS else upTo.dayOfMonth.toLong()
        val days = if (from == monthStart && to == upTo) full else minOf(to.toEpochDay() - from.toEpochDay() + 1, full)
        val base = monthlySalary * days / MONTH_DAYS
        val loss = minOf(monthlySalary * absenceMilliDays / (MONTH_DAYS * THOUSAND), base)
        return base - loss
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
     * less what was withheld so far, spread over the months left, never below 0. The incentive bonus is outside the income; the
     * commission, the extra bonus and the productivity incentive are in it.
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
        // BR-PRL-028 (T-PRL P3, RUN-5): the commission, the extra bonus and the productivity incentive of the month are income of it
        // and of the months left (V338 L35242, provisional on a-72); the incentive bonus is not (open on conflict #62). The IGSS
        // projected is on the base of BR-PRL-044 and BR-PRL-045: the incentive bonus joins it only with the opt-in.
        val monthly = salary + facts.commission + facts.extraBonus + facts.productivity
        val income = ytd.taxablePriorMonths + monthly * monthsLeft + excess
        val optInPart = if (facts.optIn) parameters.bonusMonthly else 0
        val igss = ytd.igssPriorMonths + PayrollMath.mulDiv(monthly + optInPart, parameters.igssLaboralBp, BP) * monthsLeft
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
