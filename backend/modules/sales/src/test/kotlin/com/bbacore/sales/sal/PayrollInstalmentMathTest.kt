package com.bbacore.sales.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

/** BR-PRL-034, BR-PRL-014 (slice 20f): the instalment arithmetic and the pay periods, with no Spring and no database. */
class PayrollInstalmentMathTest {
    @Test
    fun `TC-SAL-047-01 an instalment is the balance over the instalments left and the last takes the rest`() {
        assertEquals(20_000, PayrollInstalmentMath.nextAmount(100_000, 5, 0))
        assertEquals(25_000, PayrollInstalmentMath.nextAmount(100_000, 5, 1))
        assertEquals(33_333, PayrollInstalmentMath.nextAmount(100_000, 3, 0))
        assertEquals(100_000, PayrollInstalmentMath.nextAmount(100_000, 5, 4), "the last instalment takes what is left")
        assertEquals(100_000, PayrollInstalmentMath.nextAmount(100_000, 5, 7), "more taken than planned: the balance, nothing is stranded")
        assertEquals(1, PayrollInstalmentMath.nextAmount(3, 24, 0), "never rounds to zero while a balance is open")
        assertEquals(0, PayrollInstalmentMath.nextAmount(0, 5, 0))
        assertEquals(3, PayrollInstalmentMath.instalmentsLeft(5, 2))
        assertEquals(0, PayrollInstalmentMath.instalmentsLeft(5, 6))
    }

    @Test
    fun `TC-SAL-048-02 a pay period ends on the 15th or the last day`() {
        assertTrue(PayrollInstalmentMath.isPeriodEnd(LocalDate.of(2026, 12, 15)))
        assertTrue(PayrollInstalmentMath.isPeriodEnd(LocalDate.of(2026, 12, 31)))
        assertTrue(PayrollInstalmentMath.isPeriodEnd(LocalDate.of(2028, 2, 29)))
        assertFalse(PayrollInstalmentMath.isPeriodEnd(LocalDate.of(2027, 2, 27)))
        assertFalse(PayrollInstalmentMath.isPeriodEnd(LocalDate.of(2026, 12, 16)))
        assertEquals(listOf(LocalDate.of(2026, 2, 15), LocalDate.of(2026, 2, 28)), PayrollInstalmentMath.periodEnds(YearMonth.of(2026, 2)))
    }

    @Test
    fun `TC-SAL-047-02 the default plan starts at the first period that ends after the sale`() {
        assertEquals(LocalDate.of(2026, 12, 31), PayrollInstalmentMath.firstPeriodEndAfter(LocalDate.of(2026, 12, 20), false))
        assertEquals(LocalDate.of(2026, 12, 15), PayrollInstalmentMath.firstPeriodEndAfter(LocalDate.of(2026, 12, 1), false))
        assertEquals(LocalDate.of(2026, 12, 31), PayrollInstalmentMath.firstPeriodEndAfter(LocalDate.of(2026, 12, 15), false))
        assertEquals(LocalDate.of(2027, 1, 15), PayrollInstalmentMath.firstPeriodEndAfter(LocalDate.of(2026, 12, 31), false))
        assertEquals(LocalDate.of(2026, 12, 31), PayrollInstalmentMath.firstPeriodEndAfter(LocalDate.of(2026, 12, 3), true))
        assertEquals(LocalDate.of(2027, 1, 31), PayrollInstalmentMath.firstPeriodEndAfter(LocalDate.of(2026, 12, 31), true))
    }
}
