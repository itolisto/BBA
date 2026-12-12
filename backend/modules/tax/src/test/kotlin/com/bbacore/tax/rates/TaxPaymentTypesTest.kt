package com.bbacore.tax.rates

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** Slice 14h: BR-TAX-026, the tax payment types and their roles (provisional on N-9). Pure unit tests. */
class TaxPaymentTypesTest {
    private val types = DatedTaxPaymentTypes()

    @Test
    fun `BR-TAX-026 the seven types in order, each with its role`() {
        val list = types.on(LocalDate.of(2026, 12, 11))
        assertEquals(
            listOf(
                "IVA" to "VAT_DEBIT",
                "ISR_PAGAR" to "ISR_PAYABLE",
                "ISR_ANUAL" to "ISR_ANNUAL_PAYABLE",
                "ISR_TRIMESTRAL" to "ISR_PREPAYMENT",
                "ISO" to "ISO_PAYABLE",
                "IVA_FACTURAS_ESPECIALES" to "VAT_SPECIAL_WITHHELD",
                "ISR_ASALARIADOS" to "ISR_SALARIES_WITHHELD",
            ),
            list.map { it.code to it.role },
        )
    }

    @Test
    fun `BR-TAX-026 none before 2026, none before 2026 or an unknown code, and ISR on salaries is a type since slice 20g`() {
        assertEquals(emptyList<Any>(), types.on(LocalDate.of(2025, 12, 31)))
        assertEquals("ISO", types.find("ISO", LocalDate.of(2026, 1, 1))?.code)
        assertNull(types.find("ISO", LocalDate.of(2025, 12, 31)))
        assertEquals("ISR_SALARIES_WITHHELD", types.find("ISR_ASALARIADOS", LocalDate.of(2026, 6, 1))?.role)
        assertNull(types.find("ISR_ASALARIADOS", LocalDate.of(2025, 12, 31)))
        assertNull(types.find("ISR_EMPLEADOS", LocalDate.of(2026, 6, 1)))
        assertNull(types.find("iva", LocalDate.of(2026, 6, 1)))
        assertEquals(types.on(LocalDate.of(2026, 12, 11)), types.all(), "every type on record is in force today")
    }
}
