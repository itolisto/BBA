package com.bbacore.tax.rates

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

/** Slice 14a stage 1 and 14f: BR-TAX-009, BR-TAX-011 (the IVA agents' suggestion, provisional) (the c-48 a scale, provisional) and BR-TAX-025 (the due date, provisional on a-62). Pure unit tests. */
class WithholdingParametersTest {
    private val calendar = DatedLegalCalendar()
    private val parameters = DatedWithholdingParameters(calendar)
    private val day = LocalDate.of(2026, 6, 15)

    @Test
    fun `BR-TAX-009 nothing is withheld below a base of Q2,500`() {
        assertEquals(0L, parameters.isrSuggested(249_999L, day))
        assertEquals(0L, parameters.isrSuggested(1L, day))
        assertEquals(0L, parameters.isrSuggested(0L, day))
        assertEquals(0L, parameters.isrSuggested(-5L, day))
    }

    @Test
    fun `BR-TAX-009 a base of exactly Q2,500 is withheld at 5 percent`() {
        assertEquals(12_500L, parameters.isrSuggested(250_000L, day))
    }

    @Test
    fun `BR-TAX-009 5 percent up to Q30,000 and 7 percent of the part above`() {
        assertEquals(150_000L, parameters.isrSuggested(3_000_000L, day))
        // Q30,000.01: 5 % of Q30,000.00 plus 7 % of one cent (0.07 cents, rounds to 0).
        assertEquals(150_000L, parameters.isrSuggested(3_000_001L, day))
        // Q40,000.00: Q1,500.00 plus 7 % of Q10,000.00 = Q700.00.
        assertEquals(220_000L, parameters.isrSuggested(4_000_000L, day))
    }

    @Test
    fun `BR-TAX-009 the result rounds half up to the cent`() {
        // 5 % of 250,010 cents is 12,500.5: half up gives 12,501.
        assertEquals(12_501L, parameters.isrSuggested(250_010L, day))
        // 5 % of 250,009 cents is 12,500.45: down.
        assertEquals(12_500L, parameters.isrSuggested(250_009L, day))
        // 7 % of 1 cent above the limit adds 0.07; with 8 cents it adds 0.56, which carries the half: 150,000 + 0.56 -> 150,001.
        assertEquals(150_001L, parameters.isrSuggested(3_000_008L, day))
    }

    @Test
    fun `BR-TAX-009 no scale is on record before 2026-01-01`() {
        assertEquals(0L, parameters.isrSuggested(1_000_000L, LocalDate.of(2025, 12, 31)))
        assertEquals(50_000L, parameters.isrSuggested(1_000_000L, LocalDate.of(2026, 1, 1)))
    }

    @Test
    fun `BR-TAX-009 the largest invoice the database allows does not overflow`() {
        // Q500,000,000,000.00 (5e13 cents): Q1,500.00 plus 7 % of the rest.
        assertEquals(3_499_999_940_000L, parameters.isrSuggested(50_000_000_000_000L, day))
    }

    @Test
    fun `BR-TAX-011 an agent's IVA withholding is suggested at 15 percent of the IVA from a total of Q2,500`() {
        // Q2,500.00 with Q267.86 of IVA: 15 % is 4,017.9 cents, half up 4,018.
        assertEquals(4_018L, parameters.vatWithholdingSuggested(250_000L, 26_786L, day))
        assertEquals(0L, parameters.vatWithholdingSuggested(249_999L, 26_785L, day), "below the threshold")
        assertEquals(0L, parameters.vatWithholdingSuggested(300_000L, 0L, day), "an exempt sale")
        assertEquals(0L, parameters.vatWithholdingSuggested(300_000L, 32_143L, LocalDate.of(2025, 12, 31)), "before the first row")
        assertEquals(1_500L, parameters.vatWithholdingRateBp(day))
        assertEquals(0L, parameters.vatWithholdingRateBp(LocalDate.of(2025, 12, 31)))
    }

    @Test
    fun `BR-TAX-025 the tenth business day of the next month`() {
        // Withholdings of May 2026 fall due in June: business days 1..5 and 8..12, so the tenth is Friday 12 June.
        assertEquals(LocalDate.of(2026, 6, 12), parameters.isrDueDate(LocalDate.of(2026, 5, 20)))
    }

    @Test
    fun `BR-TAX-025 the due date skips Holy Week and the fixed holidays of a typed year`() {
        // April 2026: Holy Thursday 2 and Good Friday 3 are not business days; April 1, 6..10 and 13..16 make the tenth.
        assertEquals(LocalDate.of(2026, 4, 16), parameters.isrDueDate(LocalDate.of(2026, 3, 31)))
        assertEquals(LocalDate.of(2026, 4, 16), calendar.businessDay(10, YearMonth.of(2026, 4)))
    }

    @Test
    fun `BR-TAX-025 december withholdings fall due in January 2027, after 1 January`() {
        // January 2027: Friday 1 January is a holiday; business days 4..8, 11..15, so the tenth is Friday 15 January.
        assertEquals(LocalDate.of(2027, 1, 15), parameters.isrDueDate(LocalDate.of(2026, 12, 10)))
    }

    @Test
    fun `BR-TAX-025 a year with no holiday list counts weekends only`() {
        assertFalse(2030 in calendar.typedYears)
        assertTrue(calendar.isBusinessDay(LocalDate.of(2030, 1, 1)))
        assertFalse(calendar.isBusinessDay(LocalDate.of(2030, 1, 5)))
        assertTrue(2026 in calendar.typedYears && 2027 in calendar.typedYears)
        assertFalse(calendar.isBusinessDay(LocalDate.of(2027, 1, 1)))
    }
}
