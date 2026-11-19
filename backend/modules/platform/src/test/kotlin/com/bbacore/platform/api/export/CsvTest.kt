package com.bbacore.platform.api.export

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The CSV writer: quoting, exact amounts, and no cell a spreadsheet would run as a formula. */
class CsvTest {
    private fun line(vararg cells: Any?): String =
        String(
            Csv()
                .row(*cells)
                .toBytes()
                .drop(3)
                .toByteArray(),
            Charsets.UTF_8,
        ).trimEnd('\r', '\n')

    @Test
    fun `a cell that could start a formula gets an apostrophe`() {
        for (text in listOf("=1+1", "+1", "-1", "@SUM(A1)", "  =1+1", "\t=1+1", "\tcmd", "\r=1", "\n=1", "  =HYPERLINK(\"x\")")) {
            val written = line(text)
            assertEquals("\"'", written.take(2), text)
        }
        for (text in listOf("Compra = venta", "a-b", "100", "Señor @ casa", "", "  texto")) {
            assertEquals("\"" + text + "\"", line(text), text)
        }
    }

    @Test
    fun `quotes are doubled, null is empty, numbers are bare`() {
        assertEquals("\"dijo \"\"sí\"\", y se fue\",,7,\"línea\nnueva\"", line("dijo \"sí\", y se fue", null, 7, "línea\nnueva"))
    }

    @Test
    fun `amounts are exact decimal text from cents and are never prefixed`() {
        assertEquals(
            "0.00,0.05,-0.05,1234.56,-1234.50,92233720368547758.07",
            line(Csv.money(0), Csv.money(5), Csv.money(-5), Csv.money(123_456), Csv.money(-123_450), Csv.money(Long.MAX_VALUE)),
        )
    }

    @Test
    fun `the file starts with a byte order mark and ends its rows with CRLF`() {
        val bytes = Csv().row("a").row("b").toBytes()
        assertEquals(listOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()), bytes.take(3))
        assertEquals("\"a\"\r\n\"b\"\r\n", String(bytes.drop(3).toByteArray(), Charsets.UTF_8))
    }
}
