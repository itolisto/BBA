package com.bbacore.tax.rates

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** BR-SAL-001 (V344:R-76, R-76b): a sale is voided until the end of the following month, the consumer final's of its own. Pure. */
class SalesParametersTest {
    private val parameters = DatedSalesParameters()

    private fun deadline(
        saleDate: String,
        finalConsumer: Boolean = false,
    ): String = parameters.dteCancellationDeadline(LocalDate.parse(saleDate), finalConsumer).toString()

    @Test
    fun `TC-SAL-004-17 the deadline is the end of the following month, a new year and a leap February included`() {
        assertEquals("2026-07-31", deadline("2026-06-01"))
        assertEquals("2026-07-31", deadline("2026-06-30"))
        assertEquals("2027-01-31", deadline("2026-12-15"))
        assertEquals("2028-02-29", deadline("2028-01-31"))
    }

    @Test
    fun `TC-SAL-004-17 the consumer final's deadline is the end of the sale's own month`() {
        assertEquals("2026-06-30", deadline("2026-06-01", finalConsumer = true))
        assertEquals("2026-06-30", deadline("2026-06-30", finalConsumer = true))
        assertEquals("2026-12-31", deadline("2026-12-15", finalConsumer = true))
        assertEquals("2028-02-29", deadline("2028-02-10", finalConsumer = true))
    }
}
