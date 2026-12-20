package com.bbacore.payroll.prl.settlement

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.util.Random

/** TC-PRL-036-11 and TC-PRL-036-12: BR-PRL-082's exact arithmetic, as plain tests of the pure object (no database). */
class SettlementComputationTest {
    private val hire = LocalDate.of(2020, 3, 15)

    @Suppress("LongParameterList")
    private fun figures(
        lastDay: LocalDate,
        decision: SeveranceDecision = SeveranceDecision.SI,
        aguinaldoBase: Long = 1_200_000,
        aguinaldoPaid: Long = 0,
        bono14Base: Long = 1_200_000,
        bono14Paid: Long = 0,
        carry: Long = 0,
        annual: Long = 15_000,
        used: Long = 0,
        vacationBase: Long = 360_000,
        severanceBase: Long = 300_000,
        months: Int = 6,
        aguinaldoInAverage: Long = 0,
        bono14InAverage: Long = 0,
        outside: Long = 0,
    ) = SettlementFigures(
        lastDay,
        decision,
        aguinaldoBase,
        aguinaldoPaid,
        bono14Base,
        bono14Paid,
        carry,
        annual,
        used,
        vacationBase,
        severanceBase,
        months,
        aguinaldoInAverage,
        bono14InAverage,
        outside,
    )

    private fun computed(
        hire: LocalDate,
        figures: SettlementFigures,
        cash: Long = 0,
    ): SettlementResult {
        val outcome = SettlementComputation.compute(hire, figures, cash)
        assertTrue(outcome is SettlementOutcome.Computed, "computed, got $outcome")
        return (outcome as SettlementOutcome.Computed).result
    }

    private fun refused(
        hire: LocalDate,
        figures: SettlementFigures,
    ): SettlementOutcome.Refused {
        val outcome = SettlementComputation.compute(hire, figures, 0)
        assertTrue(outcome is SettlementOutcome.Refused, "refused, got $outcome")
        return outcome as SettlementOutcome.Refused
    }

    private fun SettlementResult.line(concept: SettlementConcept) = lines.single { it.concept == concept }

    // ---- TC-PRL-036-11: properties -------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-036-11 the lines add up to the total and each pending is earned less paid`() {
        val random = Random(20261219)
        var computedCases = 0
        repeat(2_000) {
            val start = LocalDate.of(2000, 1, 1).plusDays(random.nextInt(9_000).toLong())
            val last = start.plusDays(random.nextInt(9_000).toLong())
            val decision = SeveranceDecision.entries[random.nextInt(3)]
            val base = random.nextInt(100_000_000).toLong()
            val f =
                figures(
                    lastDay = last,
                    decision = decision,
                    aguinaldoBase = base,
                    bono14Base = base,
                    carry = random.nextInt(1_000_000).toLong(),
                    annual = 15_000L + random.nextInt(350_000),
                    vacationBase = random.nextInt(100_000_000).toLong(),
                    severanceBase = 1L + random.nextInt(100_000_000),
                    months = if (last >= start.plusMonths(6)) 6 else 1,
                    aguinaldoInAverage = random.nextInt(100_000_000).toLong(),
                    bono14InAverage = random.nextInt(100_000_000).toLong(),
                    outside = random.nextInt(1_000_000).toLong(),
                )
            val outcome = SettlementComputation.compute(start, f, random.nextInt(1_000_000).toLong())
            if (outcome is SettlementOutcome.Computed) {
                computedCases++
                val result = outcome.result
                assertEquals(result.lines.sumOf { it.pending }, result.total)
                result.lines.filter { it.concept != SettlementConcept.INDEMNIZACION }.forEach {
                    assertEquals(it.earned - it.paid, it.pending)
                }
                assertEquals(result.subtotal, decision == SeveranceDecision.PENDIENTE)
                assertEquals(result.line(SettlementConcept.INDEMNIZACION).pending < 0, result.needsReview)
            }
        }
        assertTrue(computedCases > 200, "enough cases computed: $computedCases")
    }

    @Test
    fun `TC-PRL-036-11 a full cycle earns the whole base`() {
        // 30 November closes the aguinaldo's cycle (1 December to 30 November); 30 June closes Bono 14's.
        val november = computed(hire, figures(LocalDate.of(2026, 11, 30), aguinaldoBase = 1_234_567))
        assertEquals(1_234_567, november.line(SettlementConcept.AGUINALDO).earned)
        val june = computed(hire, figures(LocalDate.of(2026, 6, 30), bono14Base = 7_654_321))
        assertEquals(7_654_321, june.line(SettlementConcept.BONO14).earned)
    }

    @Test
    fun `TC-PRL-036-11 the earned amounts never fall as the last day grows within a cycle`() {
        var day = LocalDate.of(2025, 1, 1)
        var previous: SettlementResult? = null
        while (day < LocalDate.of(2027, 6, 1)) {
            val result = computed(hire, figures(day, aguinaldoBase = 999_999, bono14Base = 999_999, carry = 3_000, used = 2_000))
            previous?.let { before ->
                for (concept in listOf(SettlementConcept.AGUINALDO, SettlementConcept.BONO14, SettlementConcept.VACACION)) {
                    val now = result.line(concept)
                    val then = before.line(concept)
                    // The cycle (or the anniversary year) restarts when its first day moves; within one the earned amount only grows.
                    if (now.periodStart == then.periodStart) assertTrue(now.earned >= then.earned, "$concept on $day")
                }
                val now = result.line(SettlementConcept.INDEMNIZACION)
                val then = before.line(SettlementConcept.INDEMNIZACION)
                assertTrue(now.earned >= then.earned, "severance on $day")
            }
            previous = result
            day = day.plusDays(1)
        }
    }

    @Test
    fun `TC-PRL-036-11 the maximum figures overflow nothing`() {
        val f =
            figures(
                lastDay = LocalDate.of(2199, 12, 31),
                aguinaldoBase = SettlementComputation.MAX_CENTS,
                bono14Base = SettlementComputation.MAX_CENTS,
                carry = SettlementComputation.MAX_DAYS,
                annual = SettlementComputation.MAX_ANNUAL_DAYS,
                vacationBase = SettlementComputation.MAX_CENTS,
                severanceBase = SettlementComputation.MAX_CENTS,
                aguinaldoInAverage = SettlementComputation.MAX_CENTS,
                bono14InAverage = SettlementComputation.MAX_CENTS,
                outside = SettlementComputation.MAX_PAID_OUTSIDE,
            )
        val result = computed(LocalDate.of(2000, 1, 1), f, cash = SettlementComputation.MAX_PAID_OUTSIDE)
        assertEquals(result.lines.sumOf { it.pending }, result.total)
        assertTrue(result.line(SettlementConcept.INDEMNIZACION).earned > 0)
        assertTrue(result.line(SettlementConcept.VACACION).earned > 0)
        // 200 years of service on the largest base: the severance is far above the Q20 million paid, and the net is the difference.
        val severance = result.line(SettlementConcept.INDEMNIZACION)
        assertEquals(2 * SettlementComputation.MAX_PAID_OUTSIDE, severance.paid)
        assertEquals(severance.earned - severance.paid, severance.pending)
        assertFalse(result.needsReview)
    }

    @Test
    fun `TC-PRL-036-11 a half cent rounds up`() {
        // The cycle 1 December 2023 to 1 December 2024 has 366 days: 183 days is exactly half of it.
        val last = LocalDate.of(2023, 12, 1).plusDays(182)
        assertEquals(1, computed(hire, figures(last, aguinaldoBase = 1)).line(SettlementConcept.AGUINALDO).earned)
        assertEquals(2, computed(hire, figures(last, aguinaldoBase = 3)).line(SettlementConcept.AGUINALDO).earned)
        assertEquals(1, computed(hire, figures(last, aguinaldoBase = 2)).line(SettlementConcept.AGUINALDO).earned)
        assertEquals(0, computed(hire, figures(last, aguinaldoBase = 0)).line(SettlementConcept.AGUINALDO).earned)
    }

    // ---- TC-PRL-036-12: the day counts ---------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-036-12 the first day of a cycle earns one day`() {
        val result = computed(hire, figures(LocalDate.of(2026, 12, 1), aguinaldoBase = 36_500))
        val line = result.line(SettlementConcept.AGUINALDO)
        assertEquals(LocalDate.of(2026, 12, 1), line.periodStart)
        assertEquals(1, line.days)
        assertEquals(365, line.cycleDays)
        assertEquals(100, line.earned)
    }

    @Test
    fun `TC-PRL-036-12 a hire inside the cycle counts from the hire`() {
        val hired = LocalDate.of(2026, 6, 1)
        val result = computed(hired, figures(LocalDate.of(2026, 8, 31), months = 3, aguinaldoBase = 36_500, bono14Base = 36_500))
        val aguinaldo = result.line(SettlementConcept.AGUINALDO)
        assertEquals(hired, aguinaldo.periodStart)
        assertEquals(92, aguinaldo.days) // 30 + 31 + 31
        assertEquals(9_200, aguinaldo.earned)
        val bono = result.line(SettlementConcept.BONO14)
        assertEquals(LocalDate.of(2026, 7, 1), bono.periodStart)
        assertEquals(62, bono.days)
        assertEquals(6_200, bono.earned)
    }

    @Test
    fun `TC-PRL-036-12 on the eve of an anniversary vacation takes the whole year and service the whole years`() {
        val result = computed(hire, figures(LocalDate.of(2026, 3, 14), carry = 0, annual = 15_000, used = 5_000, vacationBase = 360_000))
        val vacation = result.line(SettlementConcept.VACACION)
        assertEquals(LocalDate.of(2025, 3, 15), vacation.periodStart)
        assertEquals(vacation.cycleDays, vacation.days)
        assertEquals(10_000, vacation.quantity)
        assertEquals(120_000, vacation.earned) // 10 days at 360 000 / 30
        val severance = result.line(SettlementConcept.INDEMNIZACION)
        assertEquals(6, severance.years)
        assertEquals(0, severance.days)
    }

    @Test
    fun `TC-PRL-036-12 a 29 February anniversary falls back to 28 February in a common year`() {
        val leapHire = LocalDate.of(2024, 2, 29)
        val atTwo = computed(leapHire, figures(LocalDate.of(2026, 2, 27), severanceBase = 600_000)).line(SettlementConcept.INDEMNIZACION)
        assertEquals(2, atTwo.years)
        assertEquals(0, atTwo.days)
        assertEquals(1_200_000, atTwo.earned)
        val atOne = computed(leapHire, figures(LocalDate.of(2026, 2, 26), severanceBase = 600_000)).line(SettlementConcept.INDEMNIZACION)
        assertEquals(1, atOne.years)
        assertEquals(364, atOne.days)
        assertEquals(365, atOne.cycleDays)
        assertEquals(1_198_356, atOne.earned) // 600 000 x 729 / 365 = 1 198 356.16
    }

    @Test
    fun `TC-PRL-036-12 the severance base includes the aguinaldo and Bono 14 of the average`() {
        // (300 000 x 6 + 600 000 + 300 000) / 6 = 450 000 a month, times 2 years and 0 days.
        val f = figures(LocalDate.of(2022, 3, 14), severanceBase = 300_000, aguinaldoInAverage = 600_000, bono14InAverage = 300_000)
        val line = computed(LocalDate.of(2020, 3, 15), f).line(SettlementConcept.INDEMNIZACION)
        assertEquals(450_000, line.base)
        assertEquals(900_000, line.earned)
    }

    @Test
    fun `TC-PRL-036-12 severance already paid is netted and a negative net is flagged`() {
        val last = LocalDate.of(2022, 3, 14)
        val start = LocalDate.of(2020, 3, 15)
        assertEquals(600_000, computed(start, figures(last)).line(SettlementConcept.INDEMNIZACION).earned)

        val netted = computed(start, figures(last, outside = 100_000), cash = 200_000)
        val line = netted.line(SettlementConcept.INDEMNIZACION)
        assertEquals(300_000, line.paid)
        assertEquals(300_000, line.pending)
        assertEquals(200_000, netted.severanceCashPaid)
        assertEquals(100_000, netted.severancePaidOutside)
        assertFalse(netted.needsReview)

        val over = computed(start, figures(last, outside = 100_000), cash = 700_000)
        assertEquals(-200_000, over.line(SettlementConcept.INDEMNIZACION).pending)
        assertTrue(over.needsReview)
        assertEquals(over.lines.sumOf { it.pending }, over.total)

        val none = computed(start, figures(last, SeveranceDecision.NO, outside = 100_000), cash = 50_000)
        val noLine = none.line(SettlementConcept.INDEMNIZACION)
        assertEquals(0, noLine.earned)
        assertEquals(150_000, noLine.paid)
        assertEquals(-150_000, noLine.pending)
        assertTrue(none.needsReview)
        assertFalse(none.subtotal)

        val pending = computed(start, figures(last, SeveranceDecision.PENDIENTE, outside = 100_000), cash = 50_000)
        val pendingLine = pending.line(SettlementConcept.INDEMNIZACION)
        assertEquals(150_000, pendingLine.paid)
        assertEquals(0, pendingLine.pending)
        assertTrue(pending.subtotal)
        assertFalse(pending.needsReview)
    }

    @Test
    fun `TC-PRL-036-12 each refusal and their order`() {
        val last = LocalDate.of(2026, 12, 15)
        val aguinaldo = refused(hire, figures(last, aguinaldoBase = 1_000_000, aguinaldoPaid = 1_000_000))
        assertEquals(SettlementReason.APPLIED_EXCEEDS_EARNED, aguinaldo.reason)
        assertEquals(SettlementConcept.AGUINALDO, aguinaldo.concept)
        assertEquals(SettlementConcept.BONO14, refused(hire, figures(last, bono14Base = 1_000_000, bono14Paid = 1_000_000)).concept)
        assertNull(refused(hire, figures(last, used = 99_000)).concept)
        assertEquals(SettlementReason.VACATION_NEGATIVE, refused(hire, figures(last, used = 99_000)).reason)
        assertEquals(SettlementReason.MONTHS_INVALID, refused(hire, figures(last, months = 5)).reason)
        assertEquals(SettlementReason.BASE_MISSING, refused(hire, figures(last, severanceBase = 0)).reason)
        // Paid exactly what the cycle earned is allowed.
        val earned = computed(hire, figures(last)).line(SettlementConcept.AGUINALDO).earned
        assertEquals(0, computed(hire, figures(last, aguinaldoPaid = earned)).line(SettlementConcept.AGUINALDO).pending)
        // The order: the aguinaldo before the vacation, the vacation before the months, the months before the base.
        val all = figures(last, aguinaldoPaid = 99_000_000, used = 99_000, months = 5, severanceBase = 0)
        assertEquals(SettlementReason.APPLIED_EXCEEDS_EARNED, refused(hire, all).reason)
        assertEquals(SettlementReason.VACATION_NEGATIVE, refused(hire, all.copy(aguinaldoPaid = 0)).reason)
        assertEquals(SettlementReason.MONTHS_INVALID, refused(hire, all.copy(aguinaldoPaid = 0, vacationUsedDays = 0)).reason)
        // NO and PENDIENTE need neither the months nor the base.
        assertNotNull(computed(hire, figures(last, SeveranceDecision.NO, months = 5, severanceBase = 0)))
        assertNotNull(computed(hire, figures(last, SeveranceDecision.PENDIENTE, months = 5, severanceBase = 0)))
    }

    @Test
    fun `TC-PRL-036-12 the months are limited by the time worked`() {
        val hired = LocalDate.of(2026, 6, 1)
        val ok = figures(LocalDate.of(2026, 8, 31), months = 3, severanceBase = 100_000) // 92 days: 3 months and a tenth at most
        assertNotNull(computed(hired, ok))
        assertEquals(SettlementReason.MONTHS_INVALID, refused(hired, ok.copy(averageMonths = 4)).reason)
        // Six months from the hire have run on 1 December: from then on only 6 is valid.
        assertEquals(SettlementReason.MONTHS_INVALID, refused(hired, figures(LocalDate.of(2026, 12, 1), months = 5)).reason)
        assertNotNull(computed(hired, figures(LocalDate.of(2026, 12, 1), months = 6)))
        // The day before, the time worked still limits it (182 days: 5 months and a tenth at most).
        assertNotNull(computed(hired, figures(LocalDate.of(2026, 11, 29), months = 5)))
    }
}
