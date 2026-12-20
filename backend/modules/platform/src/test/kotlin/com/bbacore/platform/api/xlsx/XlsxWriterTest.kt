package com.bbacore.platform.api.xlsx

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.security.MessageDigest

/**
 * The writer moved from `sales` (`StoreCreditXlsx`) into `platform.api.xlsx` as a pure move. The hash below was recorded by running
 * the old code on this same sheet before the move; the zip carries a fixed timestamp, so the bytes are deterministic.
 */
class XlsxWriterTest {
    private fun fixedSheet(): XlsxSheet {
        val sheet = XlsxSheet("PLANILLA <1> & \"x\"")
        sheet.widths[1] = 12
        sheet.widths[3] = 40
        sheet.set("C9", "Nombre & <apellido> \"citado\"\u0001 con tab\t y ñ á")
        sheet.set("A1", "Título")
        sheet.set("B2", 42)
        sheet.set("AA3", 7L)
        sheet.set("F4", MoneyCell(1234567))
        sheet.set("G4", MoneyCell(-5))
        sheet.set("H4", MoneyCell(0))
        sheet.set("I4", MoneyCell(100))
        sheet.set("J4", null)
        sheet.set("A10", "  espacios  ")
        return sheet
    }

    @Test
    fun `the same sheet gives the bytes the sales writer gave before the move`() {
        val bytes = XlsxWriter.write(fixedSheet())
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals(3942, bytes.size)
        assertEquals("a5c68443dc7d0a8e572335b667c451d3c8257285faef33f7108a3871947e50cf", hash)
    }

    @Test
    fun `writing twice gives the same bytes`() {
        assertArrayEquals(XlsxWriter.write(fixedSheet()), XlsxWriter.write(fixedSheet()))
    }

    @Test
    fun `money is exact cents and column letters round trip`() {
        assertEquals("12345.67", XlsxWriter.money(1_234_567))
        assertEquals("-0.05", XlsxWriter.money(-5))
        assertEquals("AA", XlsxSheet.letters(27))
    }
}
