package com.bbacore.association.loan

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** BR-ASO-011, BR-ASO-012: the products as code and the amount bands. The endpoints are `AssociationLoanApiTest`'s. */
class LoanProductsTest {
    @Test
    fun `TC-ASO-032-01 unit - the four products in order with their terms, seasons, maturities and bases`() {
        assertEquals(
            listOf("FINANCIAMIENTO", "EXTRAFINANCIAMIENTO", "BONO14", "AGUINALDO"),
            LoanProduct.entries.map { it.name },
        )
        assertEquals(13..60, LoanProduct.FINANCIAMIENTO.min!!..LoanProduct.FINANCIAMIENTO.max!!)
        assertEquals(1..12, LoanProduct.EXTRAFINANCIAMIENTO.min!!..LoanProduct.EXTRAFINANCIAMIENTO.max!!)
        assertEquals(
            listOf(LoanMethod.ANTICIPADA, LoanMethod.VENCIDA, LoanMethod.CAPITAL_UNIFORME, LoanMethod.PLAN_VARIABLE),
            LoanProduct.FINANCIAMIENTO.methods,
        )
        assertEquals(LoanProduct.FINANCIAMIENTO.methods, LoanProduct.EXTRAFINANCIAMIENTO.methods)
        assertEquals(listOf(LoanMethod.UNICO), LoanProduct.BONO14.methods)
        assertEquals(listOf(LoanMethod.UNICO), LoanProduct.AGUINALDO.methods)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 12), LoanProduct.BONO14.seasonMonths)
        assertEquals(listOf(7, 8, 9, 10, 11), LoanProduct.AGUINALDO.seasonMonths)
        assertEquals(listOf(365, 360), LoanProduct.BONO14.dayBases)
        assertEquals(listOf(365, 360), LoanProduct.AGUINALDO.dayBases)
        assertNull(LoanProduct.FINANCIAMIENTO.seasonMonths)
        assertNull(LoanProduct.FINANCIAMIENTO.defaultMaturity)
        assertNull(LoanProduct.FINANCIAMIENTO.dayBases)
        assertTrue(LoanProduct.BONO14.singlePayment)
        assertFalse(LoanProduct.EXTRAFINANCIAMIENTO.singlePayment)
    }

    @Test
    fun `TC-ASO-030-14 unit - the default maturity is the next 14 July or 15 December and a season is closed`() {
        assertEquals(LocalDate.of(2027, 7, 14), LoanProduct.BONO14.maturityFor(LocalDate.of(2026, 12, 1)))
        assertEquals(LocalDate.of(2026, 7, 14), LoanProduct.BONO14.maturityFor(LocalDate.of(2026, 1, 31)))
        assertEquals(LocalDate.of(2026, 7, 14), LoanProduct.BONO14.maturityFor(LocalDate.of(2026, 6, 30)))
        assertEquals(LocalDate.of(2026, 12, 15), LoanProduct.AGUINALDO.maturityFor(LocalDate.of(2026, 7, 1)))
        assertEquals(LocalDate.of(2026, 12, 15), LoanProduct.AGUINALDO.maturityFor(LocalDate.of(2026, 11, 30)))
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 12), (1..12).filter { LoanProduct.BONO14.inSeason(it) })
        assertEquals((7..11).toList(), (1..12).filter { LoanProduct.AGUINALDO.inSeason(it) })
        assertTrue((1..12).all { LoanProduct.FINANCIAMIENTO.inSeason(it) })
    }

    @Test
    fun `TC-ASO-030-10 unit - the band follows the amount at its edges`() {
        assertEquals("HASTA_100K", LoanBands.of(1))
        assertEquals("HASTA_100K", LoanBands.of(10_000_000))
        assertEquals("TRAMO_100K_101K", LoanBands.of(10_000_001))
        assertEquals("TRAMO_100K_101K", LoanBands.of(10_100_000))
        assertEquals("MAYOR_101K", LoanBands.of(10_100_001))
    }
}
