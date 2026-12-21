package com.bbacore.payroll.prl

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.util.UUID

/**
 * TC-PRL-017-01 (BR-PRL-024..029): the hand-worked cases of the pure calculator. The parameters are the 20-21 list's provisional
 * values (IGSS 4.83 % and 10.67 %, IRTRA and INTECAP 1 %, bonus Q250, overtime 150 %, double 200 %, 12 hours, a divisor of 240).
 * Every person is a number.
 */
class PayrollCalculatorTest {
    private val isr = IsrParameters(5_102_400, 30_000_000, 500, 1_500_000, 700)
    private val parameters =
        PayrollParameters(
            igssLaboralBp = 483,
            igssPatronalBp = 1067,
            irtraBp = 100,
            intecapBp = 100,
            bonusMonthly = 25_000,
            extraBp = 15_000,
            doubleBp = 20_000,
            maxDay = 12_000,
            hourDivisor = 240,
            isr = isr,
            exemptBp = 10_000,
        )
    private val q1 = PeriodFacts(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 15), monthly = false, closesMonth = false)
    private val june = PeriodFacts(LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 30), monthly = true, closesMonth = true)
    private val line = UUID.randomUUID()

    private fun facts(
        salary: Long,
        guard: Boolean = false,
        hire: LocalDate = LocalDate.of(2026, 1, 1),
        end: LocalDate? = null,
        attendance: List<AttendanceFact> = emptyList(),
        absence: Long = 0,
        vacation: Long = 0,
        extra: Long = 0,
        double: Long = 0,
        ytd: YearToDate = YearToDate(),
        adjustment: Long = 0,
    ) = EmployeeFacts(
        UUID.randomUUID(),
        "E-1",
        guard,
        salary,
        hire,
        end,
        attendance,
        absence,
        vacation,
        extra,
        double,
        ytd,
        absenceAdjustmentCents = adjustment,
    )

    private fun day(
        day: Int,
        hours: Long,
        relief: Boolean = false,
        present: Boolean = true,
        holiday: Boolean = false,
        rest: Boolean = false,
    ) = AttendanceFact(LocalDate.of(2026, 12, day), relief, present, hours, rest, holiday, line)

    @Test
    fun `TC-PRL-017-01 an administrator's quincena`() {
        val result = PayrollCalculator.ordinary(q1, facts(600_000), parameters)
        assertEquals(300_000, result.amount("SALARIO"))
        assertEquals(12_500, result.amount("BONIFICACION"))
        // The base is the salary alone: the bonus is outside it (BR-PRL-027).
        assertEquals(14_490, result.amount("IGSS_LABORAL"))
        assertEquals(32_010, result.amount("IGSS_PATRONAL"))
        assertEquals(3_000, result.amount("INTECAP"))
        assertEquals(3_000, result.amount("IRTRA"))
        // BR-PRL-029 (T-PRL P2): the exact fractions, over the pay of 300 000: 1/12, 1/12, 7/72 (29 166.67) and 1/24.
        assertEquals(25_000, result.amount("PROVISION_AGUINALDO"))
        assertEquals(25_000, result.amount("PROVISION_BONO14"))
        assertEquals(29_167, result.amount("PROVISION_SEVERANCE"))
        assertEquals(12_500, result.amount("PROVISION_VACATION"))
        // The first quincena withholds no ISR (BR-PRL-028).
        assertEquals(0, result.amount("ISR"))
    }

    @Test
    fun `TC-PRL-017-15 the provisions of a salary of Q5,000 at their exact fractions, each rounded half up once`() {
        val provisions = PayrollCalculator.provisions(ordinary = 500_000, wage = 500_000).toMap()
        assertEquals(41_667, provisions.getValue("PROVISION_AGUINALDO"))
        assertEquals(41_667, provisions.getValue("PROVISION_BONO14"))
        assertEquals(48_611, provisions.getValue("PROVISION_SEVERANCE"))
        assertEquals(20_833, provisions.getValue("PROVISION_VACATION"))
        // Overtime and double pay enter the wage (severance 1/12, vacation 1/24), never the ordinary pay (aguinaldo, Bono 14, 1/72).
        val extra = PayrollCalculator.provisions(ordinary = 500_000, wage = 600_000).toMap()
        assertEquals(41_667, extra.getValue("PROVISION_AGUINALDO"))
        assertEquals(56_944, extra.getValue("PROVISION_SEVERANCE")) // (6 x 600 000 + 500 000) / 72 = 56 944.4
        assertEquals(25_000, extra.getValue("PROVISION_VACATION"))
        // A fortnight advance (BR-PRL-054): the cut's rate of the salary in force, rounded half up to the cent.
        val general = AdvanceRule(AdvanceMode.GENERAL)
        assertEquals(250_000, PayrollCalculator.advance(500_000, general, 5_000))
        assertEquals(200_114, PayrollCalculator.advance(400_228, general, 5_000))
        assertEquals(250_001, PayrollCalculator.advance(500_001, general, 5_000)) // 250 000.5 rounds up
        assertEquals(100_000, PayrollCalculator.advance(500_000, AdvanceRule(AdvanceMode.PORCENTAJE, rateBp = 2_000), 5_000))
        assertEquals(123_456, PayrollCalculator.advance(500_000, AdvanceRule(AdvanceMode.MONTO, amount = 123_456), 5_000))
        assertEquals(0, PayrollCalculator.advance(500_000, AdvanceRule(AdvanceMode.OMITIR, note = "Sin anticipo"), 5_000))
    }

    @Test
    fun `TC-PRL-054-04 what the employee has earned to a day of the month, the documents' absences taken off`() {
        val start = LocalDate.of(2026, 11, 1)
        val fifteenth = LocalDate.of(2026, 11, 15)
        val end = LocalDate.of(2026, 11, 30)
        // A whole month in service: 15 of 30 days to the 15th, 30 to the end; the cent is floored.
        assertEquals(200_114, PayrollCalculator.earnedTo(400_228, LocalDate.of(2026, 2, 1), null, start, fifteenth, 0))
        assertEquals(200_114, PayrollCalculator.earnedTo(400_228, LocalDate.of(2026, 2, 1), null, start, fifteenth, 0))
        assertEquals(400_228, PayrollCalculator.earnedTo(400_228, LocalDate.of(2026, 2, 1), null, start, end, 0))
        // Hired on the 10th: 6 days to the 15th and 21 to the month's end.
        assertEquals(80_045, PayrollCalculator.earnedTo(400_228, LocalDate.of(2026, 11, 10), null, start, fifteenth, 0))
        assertEquals(280_159, PayrollCalculator.earnedTo(400_228, LocalDate.of(2026, 11, 10), null, start, end, 0))
        // Ended on the 20th: the 15 days to the 15th, 20 to the end.
        assertEquals(266_818, PayrollCalculator.earnedTo(400_228, LocalDate.of(2026, 2, 1), LocalDate.of(2026, 11, 20), start, end, 0))
        // Two days of unpaid absence (2 000 thousandths) at salary / 30 each come off.
        assertEquals(200_114 - 26_681, PayrollCalculator.earnedTo(400_228, LocalDate.of(2026, 2, 1), null, start, fifteenth, 2_000))
        // Never below 0; a file not yet hired earns nothing.
        assertEquals(0, PayrollCalculator.earnedTo(400_228, LocalDate.of(2026, 2, 1), null, start, fifteenth, 40_000))
        assertEquals(0, PayrollCalculator.earnedTo(400_228, LocalDate.of(2026, 11, 20), null, start, fifteenth, 0))
    }

    @Test
    fun `TC-PRL-017-01 absences are taken at a thirtieth of the salary and leave the contribution base`() {
        val result = PayrollCalculator.ordinary(q1, facts(600_000, absence = 2_000), parameters)
        assertEquals(-40_000, result.amount("AUSENCIA"))
        assertEquals(2_000, result.lines.single { it.concept == "AUSENCIA" }.quantity)
        // 300 000 - 40 000 = 260 000 at 4.83 %.
        assertEquals(12_558, result.amount("IGSS_LABORAL"))
    }

    @Test
    fun `TC-PRL-017-40 the backed adjustment is deducted inside the AUSENCIA line, capped at the base pay`() {
        // A salary of 600 000 (a quincena of 300 000): an adjustment alone, with no absence days.
        val alone = PayrollCalculator.ordinary(q1, facts(600_000, adjustment = 180_000), parameters)
        assertEquals(-180_000, alone.amount("AUSENCIA"))
        assertEquals(0, alone.lines.single { it.concept == "AUSENCIA" }.quantity)
        assertEquals(300_000, alone.amount("SALARIO"))
        // The IGSS base follows the line, as it does for any absence: (300 000 - 180 000) at 4.83 %.
        assertEquals(5_796, alone.amount("IGSS_LABORAL"))
        // With absence days (2 days at salary / 30 = 40 000), the two add up; the quantity stays the days.
        val both = PayrollCalculator.ordinary(q1, facts(600_000, absence = 2_000, adjustment = 180_000), parameters)
        assertEquals(-220_000, both.amount("AUSENCIA"))
        assertEquals(2_000, both.lines.single { it.concept == "AUSENCIA" }.quantity)
        // Above the base pay of the period the line is the base pay: nothing is deducted past what the period pays.
        val capped = PayrollCalculator.ordinary(q1, facts(600_000, absence = 2_000, adjustment = 900_000), parameters)
        assertEquals(-300_000, capped.amount("AUSENCIA"))
        // No adjustment: the line is the days alone, as before.
        assertEquals(-40_000, PayrollCalculator.ordinary(q1, facts(600_000, absence = 2_000), parameters).amount("AUSENCIA"))
    }

    @Test
    fun `TC-PRL-017-01 a guard's shifts past 12 hours, a relief, a holiday and an absence`() {
        val attendance =
            listOf(
                day(1, 14_000), // 2 hours past the 12: overtime at 150 %
                day(2, 12_000, relief = true, holiday = true), // every hour of a holiday at 200 %
                day(3, 6_000, relief = true), // a relief within the 12 hours, at the ordinary rate
                day(4, 0, present = false), // an absence: one day at a thirtieth
            )
        val result = PayrollCalculator.ordinary(q1, facts(480_000, guard = true, attendance = attendance), parameters)
        // Hourly rate: 480 000 / 240 = 2 000 cents.
        assertEquals(240_000, result.amount("SALARIO"))
        assertEquals(-16_000, result.amount("AUSENCIA"))
        assertEquals(12_000, result.amount("RELEVO_ORDINARIO"))
        assertEquals(6_000, result.amount("HORAS_EXTRA"))
        assertEquals(48_000, result.amount("HORAS_DOBLES"))
        // 240 000 - 16 000 + 12 000 + 6 000 + 48 000 = 290 000.
        assertEquals(14_007, result.amount("IGSS_LABORAL"))
        assertEquals(true, result.lines.filter { it.concept in setOf("SALARIO", "AUSENCIA", "HORAS_EXTRA") }.all { it.splittable })
    }

    @Test
    fun `TC-PRL-017-01 a relief on top of a shift of the same day is overtime past the 12 hours`() {
        val attendance = listOf(day(1, 12_000), day(1, 6_000, relief = true))
        val result = PayrollCalculator.ordinary(q1, facts(480_000, guard = true, attendance = attendance), parameters)
        assertEquals(0, result.amount("RELEVO_ORDINARIO"))
        // 6 hours at 150 % of Q20.
        assertEquals(18_000, result.amount("HORAS_EXTRA"))
    }

    @Test
    fun `TC-PRL-017-01 novedades add overtime and double hours and carve the vacation out of the salary`() {
        val result = PayrollCalculator.ordinary(q1, facts(480_000, extra = 2_000, double = 1_000, vacation = 3_000), parameters)
        assertEquals(6_000, result.amount("HORAS_EXTRA"))
        assertEquals(4_000, result.amount("HORAS_DOBLES"))
        // Three days of vacation at a thirtieth: 48 000, paid from the vacation provision, not as salary.
        assertEquals(48_000, result.amount("VACACION"))
        assertEquals(240_000 - 48_000, result.amount("SALARIO"))
        assertEquals(2_000, result.lines.single { it.concept == "HORAS_EXTRA" }.quantity)
    }

    @Test
    fun `TC-PRL-017-01 an employee hired within the period is paid from the hire`() {
        val result = PayrollCalculator.ordinary(q1, facts(600_000, hire = LocalDate.of(2026, 12, 6)), parameters)
        // 10 of the 15 days: 600 000 x 10 / 30.
        assertEquals(200_000, result.amount("SALARIO"))
        assertEquals(8_333, result.amount("BONIFICACION")) // 25 000 x 10 / 30 = 8 333.33
        val ended = PayrollCalculator.ordinary(q1, facts(600_000, end = LocalDate.of(2026, 12, 5)), parameters)
        assertEquals(100_000, ended.amount("SALARIO"))
        assertEquals(0, PayrollCalculator.paidDays(q1, facts(600_000, hire = LocalDate.of(2027, 1, 1))))
    }

    @Test
    fun `TC-PRL-017-01 the ISR of the month's last period is the projection of the year`() {
        // Q15 000 a month, nothing before: 7 months left (June included). Income 10 500 000 less the single deduction 5 102 400 and
        // the IGSS 7 x 72 450 = 507 150: 4 890 450 at 5 % = 244 522.5, rounded up to 244 523; a seventh of it is 34 931.86.
        val result = PayrollCalculator.ordinary(june, facts(1_500_000), parameters)
        assertEquals(34_932, result.amount("ISR"))
        assertEquals(1_500_000, result.amount("SALARIO"))
        // What was withheld before is taken off the tax, and an aguinaldo above its exemption adds to the income.
        val withheld = PayrollCalculator.ordinary(june, facts(1_500_000, ytd = YearToDate(isrWithheld = 244_523)), parameters)
        assertEquals(0, withheld.amount("ISR"))
        val above =
            PayrollCalculator.isrOf(june, facts(1_500_000, ytd = YearToDate(aguinaldoPaid = 1_700_000)), parameters, isr)
        // The excess over a month's salary, 200 000, raises the taxable income to 5 090 450: tax 254 522.5 -> 254 523, / 7 = 36 360.4.
        assertEquals(36_360, above)
        // BR-PRL-036: a Bono 14 above its exemption raises the next month-closing run's ISR the same way, each benefit against its own
        // exemption; one at the exemption raises nothing.
        val bono =
            PayrollCalculator.isrOf(june, facts(1_500_000, ytd = YearToDate(bono14Paid = 1_700_000)), parameters, isr)
        assertEquals(36_360, bono)
        val both =
            PayrollCalculator.isrOf(
                june,
                facts(1_500_000, ytd = YearToDate(aguinaldoPaid = 1_700_000, bono14Paid = 1_700_000)),
                parameters,
                isr,
            )
        // 400 000 of excess: taxable 5 290 450, tax 264 522.5 -> 264 523, / 7 = 37 789.
        assertEquals(37_789, both)
        val exempt =
            PayrollCalculator.isrOf(june, facts(1_500_000, ytd = YearToDate(bono14Paid = 1_500_000)), parameters, isr)
        assertEquals(34_932, exempt)
    }

    @Test
    fun `TC-PRL-025-01 amounts are split by the largest remainder and add up`() {
        val a = UUID.randomUUID()
        val b = UUID.randomUUID()
        val c = UUID.randomUUID()
        assertEquals(listOf(a to 34L, b to 33L, c to 33L), PayrollRunComputation.split(100, listOf(a to 1L, b to 1L, c to 1L)))
        assertEquals(listOf(a to -34L, b to -33L, c to -33L), PayrollRunComputation.split(-100, listOf(a to 1L, b to 1L, c to 1L)))
        assertEquals(listOf(a to 8L, b to 2L), PayrollRunComputation.split(10, listOf(a to 3L, b to 1L)))
        assertEquals(listOf(a to 5L), PayrollRunComputation.split(5, listOf(a to 9L)))
        assertNull(PayrollRunComputation.split(1, listOf(a to 1L, b to 1L)).firstOrNull { it.first == b })
    }

    @Test
    fun `BR-PRL-025 rounding is half up and once per concept`() {
        assertEquals(1, PayrollMath.mulDiv(1, 1, 2))
        assertEquals(0, PayrollMath.mulDiv(1, 1, 3))
        assertEquals(2, PayrollMath.mulDiv(5, 1, 3))
        assertEquals(Long.MAX_VALUE / 2, PayrollMath.mulDiv(Long.MAX_VALUE / 2, 1_000_000_000, 1_000_000_000))
    }

    @Test
    fun `TC-PRL-017-49 the productivity incentive is always in the contribution base, the incentive bonus only with the opt-in`() {
        val earner = facts(500_000).copy(commission = 150_000, extraBonus = 30_000, productivity = 20_000)
        // The base is Q5,000.00 + Q1,500.00 + Q300.00 + Q200.00 = Q7,000.00 whoever the employee is (V3-C9, BR-PRL-044).
        val plain = PayrollCalculator.ordinary(june, earner, parameters)
        assertEquals(33_810, plain.amount("IGSS_LABORAL"))
        assertEquals(74_690, plain.amount("IGSS_PATRONAL"))
        assertEquals(7_000, plain.amount("INTECAP"))
        assertEquals(7_000, plain.amount("IRTRA"))
        assertEquals(25_000, plain.amount("BONIFICACION"), "the incentive bonus is paid and stays out of the base")
        // The opt-in adds the incentive bonus alone: Q7,250.00, half up to the cent.
        val opted = PayrollCalculator.ordinary(june, earner.copy(optIn = true), parameters)
        assertEquals(35_018, opted.amount("IGSS_LABORAL"))
        assertEquals(77_358, opted.amount("IGSS_PATRONAL"))
        assertEquals(7_250, opted.amount("INTECAP"))
        assertEquals(7_250, opted.amount("IRTRA"))
        // Without the productivity incentive the base is Q6,800.00, as it was.
        assertEquals(32_844, PayrollCalculator.ordinary(june, earner.copy(productivity = 0), parameters).amount("IGSS_LABORAL"))
        // The provisions do not take it (BR-PRL-029): the wage is the same with and without it.
        assertEquals(
            PayrollCalculator.ordinary(june, earner.copy(productivity = 0), parameters).amount("PROVISION_VACATION"),
            plain.amount("PROVISION_VACATION"),
        )
    }

    @Test
    fun `TC-PRL-017-50 the productivity incentive is ISR income and its IGSS is deducted, the incentive bonus is no income`() {
        // June closes with 7 months left; the single deduction is Q51,024.00, the first band 5 % up to Q300,000.00.
        val none = PayrollCalculator.ordinary(june, facts(5_000_000), parameters)
        // Income 7 x 50,000.00 = 350,000.00; IGSS 7 x 2,415.00 = 16,905.00; taxable 282,071.00; tax 14,103.55; a month 2,014.79.
        assertEquals(201_479L, none.ruleIsr)
        val productive = PayrollCalculator.ordinary(june, facts(5_000_000).copy(productivity = 200_000), parameters)
        // Income 7 x 52,000.00 = 364,000.00; IGSS 7 x 2,511.60 = 17,581.20; taxable 295,394.80; tax 14,769.74; a month 2,109.96.
        assertEquals(210_996L, productive.ruleIsr, "V338 L35242: the productivity incentive is in the income, and its IGSS is deducted")
        // The Q250 joins the IGSS base with the opt-in and stays outside the income (R-42): only the deduction moves.
        val opted = PayrollCalculator.ordinary(june, facts(5_000_000).copy(optIn = true), parameters)
        // IGSS 7 x 2,427.08 = 16,989.56; taxable 281,986.44; tax 14,099.32; a month 2,014.19.
        assertEquals(201_419L, opted.ruleIsr)
    }

    @Test
    fun `TC-PRL-088-02 the fee's rate is 3 percent of the month's salary, half up`() {
        assertEquals(15_000, PayrollCalculator.rateFee(500_000))
        assertEquals(10_000, PayrollCalculator.rateFee(333_335)) // 10 000.05
        assertEquals(10_001, PayrollCalculator.rateFee(333_350)) // 10 000.5 rounds up
        assertEquals(0, PayrollCalculator.rateFee(-5), "a base below 0 owes no fee")
    }

    @Test
    fun `TC-PRL-089-01 the operator's ISR replaces the rule's, which is kept, and binds only a closing run`() {
        val rule = PayrollCalculator.ordinary(june, facts(5_000_000), parameters)
        assertEquals(true, rule.amount("ISR") > 12_000)
        assertEquals(rule.amount("ISR"), rule.ruleIsr)
        val typed = PayrollCalculator.ordinary(june, facts(5_000_000).copy(isrOverride = 12_000), parameters)
        assertEquals(12_000, typed.amount("ISR"))
        assertEquals(rule.ruleIsr, typed.ruleIsr, "the rule's figure is kept beside the typed one")
        // An ISR of 0 is no line.
        assertEquals(
            0,
            PayrollCalculator.ordinary(june, facts(5_000_000).copy(isrOverride = 0), parameters).lines.count {
                it.concept ==
                    "ISR"
            },
        )
        // A run that does not close the month withholds none, typed or not.
        assertEquals(0, PayrollCalculator.ordinary(q1, facts(5_000_000).copy(isrOverride = 12_000), parameters).amount("ISR"))
    }
}
