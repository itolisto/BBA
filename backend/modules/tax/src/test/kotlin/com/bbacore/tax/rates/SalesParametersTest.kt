package com.bbacore.tax.rates

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Slice 15d stage 1: a-12 (BR-SAL-001, BR-SAL-043), the cancellation deadline is the last day of the sale's own month. Pure unit tests. */
class SalesParametersTest {
    private val parameters = DatedSalesParameters()

    @Test
    fun `a-12 the deadline is the last day of the sale's month, a leap February included`() {
        assertEquals(LocalDate.of(2026, 6, 30), parameters.dteCancellationDeadline(LocalDate.of(2026, 6, 1)))
        assertEquals(LocalDate.of(2026, 6, 30), parameters.dteCancellationDeadline(LocalDate.of(2026, 6, 30)))
        assertEquals(LocalDate.of(2026, 12, 31), parameters.dteCancellationDeadline(LocalDate.of(2026, 12, 15)))
        assertEquals(LocalDate.of(2028, 2, 29), parameters.dteCancellationDeadline(LocalDate.of(2028, 2, 10)))
    }
}
