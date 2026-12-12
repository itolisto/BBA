package com.bbacore.payroll.prl

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate

/**
 * TC-PRL-017-05 (BR-PRL-036, BR-TAX-020, BR-TAX-021): the hand-worked cases of the aguinaldo's and Bono 14's pure math. Every
 * person is a number; the salaries are invented.
 */
class PayrollBenefitsTest {
    private val november30 = LocalDate.of(2026, 11, 30)
    private val june30 = LocalDate.of(2026, 6, 30)
    private val salary = listOf(SalaryRow(LocalDate.of(2020, 1, 1), 400_228))

    @Test
    fun `TC-PRL-017-05 a benefit year is the 365 days ending the period's end, 366 across a 29 February`() {
        assertEquals(LocalDate.of(2025, 12, 1), PayrollBenefits.windowStart(november30))
        assertEquals(365, PayrollBenefits.windowDays(november30))
        assertEquals(LocalDate.of(2025, 7, 1), PayrollBenefits.windowStart(june30))
        assertEquals(365, PayrollBenefits.windowDays(june30))
        assertEquals(366, PayrollBenefits.windowDays(LocalDate.of(2028, 6, 30)))
        assertEquals(366, PayrollBenefits.windowDays(LocalDate.of(2028, 11, 30)))
    }

    @Test
    fun `TC-PRL-017-05 the aguinaldo of a whole year is the monthly salary, of a part year proportional to the days`() {
        // Employed before the year began: the salary whole.
        assertEquals(400_228, PayrollBenefits.aguinaldo(salary, november30, LocalDate.of(2020, 1, 1), null))
        // Hired on 1 February 2026: 28 + 31 + 30 + 31 + 30 + 31 + 31 + 30 + 31 + 30 = 303 days of 365: 400 228 x 303 / 365 = 332 244.07.
        assertEquals(303, PayrollBenefits.serviceDays(november30, LocalDate.of(2026, 2, 1), null))
        assertEquals(332_244, PayrollBenefits.aguinaldo(salary, november30, LocalDate.of(2026, 2, 1), null))
        // Left on 31 August 2026: from 1 December 2025 to 31 August 2026 is 274 days: 400 228 x 274 / 365 = 300 445.13.
        assertEquals(274, PayrollBenefits.serviceDays(november30, LocalDate.of(2020, 1, 1), LocalDate.of(2026, 8, 31)))
        assertEquals(300_445, PayrollBenefits.aguinaldo(salary, november30, LocalDate.of(2020, 1, 1), LocalDate.of(2026, 8, 31)))
        // Hired after the year ended, or left before it began: nothing.
        assertEquals(0, PayrollBenefits.aguinaldo(salary, november30, LocalDate.of(2026, 12, 1), null))
        assertEquals(0, PayrollBenefits.aguinaldo(salary, november30, LocalDate.of(2020, 1, 1), LocalDate.of(2025, 11, 30)))
    }

    @Test
    fun `TC-PRL-017-05 the aguinaldo takes the salary in force at the year's end`() {
        val raised = salary + SalaryRow(LocalDate.of(2026, 10, 1), 500_000)
        assertEquals(500_000, PayrollBenefits.aguinaldo(raised, november30, LocalDate.of(2020, 1, 1), null))
        // A raise after the year's end changes nothing of it.
        val later = salary + SalaryRow(LocalDate.of(2026, 12, 1), 900_000)
        assertEquals(400_228, PayrollBenefits.aguinaldo(later, november30, LocalDate.of(2020, 1, 1), null))
    }

    @Test
    fun `TC-PRL-017-05 Bono 14 is the average salary of the days served over the year`() {
        // A whole year at one salary pays it whole.
        assertEquals(400_228, PayrollBenefits.bono14(salary, june30, LocalDate.of(2020, 1, 1), null))
        // Hired on 1 February 2026: 28 + 31 + 30 + 31 + 30 = 150 days of 365: 400 228 x 150 / 365 = 164 477.26.
        assertEquals(164_477, PayrollBenefits.bono14(salary, june30, LocalDate.of(2026, 2, 1), null))
        // A raise on 1 January 2026 to 500 000: 184 days (1 July to 31 December) at 400 228 and 181 at 500 000, over 365.
        val raised = salary + SalaryRow(LocalDate.of(2026, 1, 1), 500_000)
        assertEquals(449_704, PayrollBenefits.bono14(raised, june30, LocalDate.of(2020, 1, 1), null))
        // Nothing before the first salary row, nothing after the termination.
        assertEquals(0, PayrollBenefits.bono14(salary, june30, LocalDate.of(2020, 1, 1), LocalDate.of(2025, 6, 30)))
    }

    @Test
    fun `TC-PRL-017-05 the parts pay what is left, the halves in two payments of one entitlement`() {
        val owed = 332_245L
        assertEquals(owed, PayrollBenefits.payment(AguinaldoPart.FULL, owed, 0))
        assertNull(PayrollBenefits.payment(AguinaldoPart.FULL, owed, 1))
        // The first half rounds half up and the second is the rest, so the two add up to the entitlement.
        assertEquals(166_123, PayrollBenefits.payment(AguinaldoPart.FIRST_HALF, owed, 0))
        assertEquals(166_122, PayrollBenefits.payment(AguinaldoPart.SECOND_HALF, owed, 166_123))
        assertNull(PayrollBenefits.payment(AguinaldoPart.FIRST_HALF, owed, 166_123))
        assertNull(PayrollBenefits.payment(AguinaldoPart.SECOND_HALF, owed, owed))
    }

    @Test
    fun `TC-PRL-017-05 the provision covers the payment up to its balance, the rest is the shortfall`() {
        assertEquals(0, PayrollBenefits.shortfall(100_000, 100_000))
        assertEquals(0, PayrollBenefits.shortfall(100_000, 250_000))
        assertEquals(40_000, PayrollBenefits.shortfall(100_000, 60_000))
        assertEquals(100_000, PayrollBenefits.shortfall(100_000, 0))
        // A negative balance (more drawn than accrued) covers nothing.
        assertEquals(100_000, PayrollBenefits.shortfall(100_000, -5_000))
    }
}
