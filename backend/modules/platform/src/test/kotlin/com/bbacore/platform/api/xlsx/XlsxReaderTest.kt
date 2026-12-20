package com.bbacore.platform.api.xlsx

import com.bbacore.platform.api.xlsx.XlsxCellValue.Bool
import com.bbacore.platform.api.xlsx.XlsxCellValue.Date
import com.bbacore.platform.api.xlsx.XlsxCellValue.Empty
import com.bbacore.platform.api.xlsx.XlsxCellValue.Text
import com.bbacore.platform.api.xlsx.XlsxRefused.Reason
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * The server's XLSX reader, on the cases of `web/projects/ui/src/lib/xlsx.spec.ts` (the browser reader whose contract it ports): each
 * test says which spec case it is. Workbooks are built here from synthetic parts with `java.util.zip`; no file holds real data.
 */
class XlsxReaderTest {
    private fun n(text: String) = XlsxCellValue.Number(BigDecimal(text))

    private fun date(text: String) = Date(LocalDate.parse(text))

    // ---- fixtures: the spec's `zip`, `workbook`, SHARED and STYLES ----------------------------------------------------------------

    private fun deflate(raw: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out, Deflater(Deflater.DEFAULT_COMPRESSION, true)).use { it.write(raw) }
        return out.toByteArray()
    }

    /**
     * A ZIP of [parts] (deflated unless [stored]); the CRC is left zero, which the reader does not check. The overrides write a header
     * the reader must refuse: [flags] on every entry, [method] instead of the real one, [declaredSize] as the uncompressed size, and
     * [eocdCount] as the entry count of the end record. `[Content_Types].xml` is added unless [contentTypes] is off (a workbook has it).
     */
    private fun zip(
        given: Map<String, String>,
        contentTypes: Boolean = true,
        stored: Boolean = false,
        flags: Int = 0,
        method: Int? = null,
        declaredSize: Long? = null,
        eocdCount: Int? = null,
    ): ByteArray {
        val parts = if (contentTypes && "[Content_Types].xml" !in given) mapOf("[Content_Types].xml" to "<Types/>") + given else given
        val out = ByteArrayOutputStream()
        val central = ByteArrayOutputStream()

        fun le(
            stream: ByteArrayOutputStream,
            size: Int,
            value: Long,
        ) {
            for (i in 0 until size) stream.write(((value shr (8 * i)) and 0xff).toInt())
        }
        for ((name, text) in parts) {
            val raw = text.toByteArray(Charsets.UTF_8)
            val data = if (stored) raw else deflate(raw)
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            val used = method ?: if (stored) 0 else 8
            val size = declaredSize ?: raw.size.toLong()
            val offset = out.size()
            le(out, 4, 0x04034b50)
            le(out, 2, 20)
            le(out, 2, flags.toLong())
            le(out, 2, used.toLong())
            le(out, 4, 0)
            le(out, 4, 0)
            le(out, 4, data.size.toLong())
            le(out, 4, size)
            le(out, 2, nameBytes.size.toLong())
            le(out, 2, 0)
            out.write(nameBytes)
            out.write(data)
            le(central, 4, 0x02014b50)
            le(central, 2, 20)
            le(central, 2, 20)
            le(central, 2, flags.toLong())
            le(central, 2, used.toLong())
            le(central, 4, 0)
            le(central, 4, 0)
            le(central, 4, data.size.toLong())
            le(central, 4, size)
            le(central, 2, nameBytes.size.toLong())
            le(central, 2, 0)
            le(central, 2, 0)
            le(central, 2, 0)
            le(central, 2, 0)
            le(central, 4, 0)
            le(central, 4, offset.toLong())
            central.write(nameBytes)
        }
        val directoryOffset = out.size()
        out.write(central.toByteArray())
        le(out, 4, 0x06054b50)
        le(out, 2, 0)
        le(out, 2, 0)
        le(out, 2, (eocdCount ?: parts.size).toLong())
        le(out, 2, (eocdCount ?: parts.size).toLong())
        le(out, 4, central.size().toLong())
        le(out, 4, directoryOffset.toLong())
        le(out, 2, 0)
        return out.toByteArray()
    }

    private val ns = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
    private val rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"

    private fun workbook(
        sheet: String,
        extra: Map<String, String> = emptyMap(),
        date1904: Boolean = false,
    ): Map<String, String> =
        mapOf(
            "xl/workbook.xml" to
                """<?xml version="1.0"?><workbook xmlns="$ns" xmlns:r="$rel"><workbookPr${if (date1904) " date1904=\"1\"" else ""}/><sheets><sheet name="DTE" sheetId="1" r:id="rId7"/></sheets></workbook>""",
            "xl/_rels/workbook.xml.rels" to
                """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId7" Type="x" Target="worksheets/hoja.xml"/></Relationships>""",
            "xl/worksheets/hoja.xml" to """<?xml version="1.0"?><worksheet xmlns="$ns"><sheetData>$sheet</sheetData></worksheet>""",
        ) + extra

    private val shared =
        """<?xml version="1.0"?><sst xmlns="$ns"><si><t>NIT emisor</t></si><si><r><t>Fecha </t></r><r><t>emisión</t></r><rPh><t>x</t></rPh></si><si><t>Ñandú, S.A.</t></si></sst>"""
    private val styles =
        """<?xml version="1.0"?><styleSheet xmlns="$ns"><numFmts><numFmt numFmtId="164" formatCode="dd/mm/yyyy"/><numFmt numFmtId="165" formatCode="#,##0.00"/></numFmts><cellXfs><xf numFmtId="0"/><xf numFmtId="164"/><xf numFmtId="165"/><xf numFmtId="14"/></cellXfs></styleSheet>"""

    private fun reasonOf(block: () -> Unit): Reason? =
        try {
            block()
            null
        } catch (e: XlsxRefused) {
            e.reason
        }

    private fun read(
        bytes: ByteArray,
        limits: XlsxLimits = XlsxLimits.DEFAULT,
        sheetName: String? = null,
    ) = XlsxReader.read(bytes, limits, sheetName)

    // ---- the spec's `describe('the XLSX reader ...')` ------------------------------------------------------------------------------

    /** Spec: "reads the first sheet: shared, inline and formula strings, numbers, dates, booleans and gaps". */
    @Test
    fun `reads the first sheet - shared, inline and formula strings, numbers, dates, booleans and gaps`() {
        val sheet =
            """<row r="1"><c r="A1" t="s"><v>0</v></c><c r="C1" t="s"><v>1</v></c></row>""" +
                """<row r="3"><c r="A3" t="inlineStr"><is><t>1234567-8</t></is></c><c r="B3" t="s"><v>2</v></c>""" +
                """<c r="C3" s="1"><v>46023</v></c>""" +
                """<c r="D3" s="2"><v>1120.5</v></c><c r="E3"><v>1.25E-4</v></c><c r="F3" t="b"><v>1</v></c>""" +
                """<c r="G3" t="str"><v>=x</v></c>""" +
                """<c r="H3" s="3"><v>46023.75</v></c><c r="I3"><v>0.1000000000004</v></c></row>"""
        val read = read(zip(workbook(sheet, mapOf("xl/sharedStrings.xml" to shared, "xl/styles.xml" to styles))))
        assertEquals(
            listOf(
                listOf(Text("NIT emisor"), Empty, Text("Fecha emisión")),
                emptyList(),
                listOf(
                    Text("1234567-8"),
                    Text("Ñandú, S.A."),
                    date("2026-01-01"),
                    n("1120.5"),
                    n("0.000125"),
                    Bool(true),
                    Text("=x"),
                    date("2026-01-01"),
                    n("0.1"),
                ),
            ),
            read.rows,
        )
        assertEquals("DTE", read.sheetName)
    }

    /**
     * Spec: "gives number cells the decimal separator the person chose, and leaves text cells as written". The separator is the
     * browser's display step (`sheetRows`); the server's part of it is that a number is a BigDecimal whatever the file's locale and
     * a text amount stays text.
     */
    @Test
    fun `a number is a decimal whatever the locale and a text amount stays text`() {
        val sheet =
            """<row r="1"><c r="A1"><v>1120.5</v></c><c r="B1" t="inlineStr"><is><t>1.120,50</t></is></c>""" +
                """<c r="C1"><v>1234</v></c></row>"""
        assertEquals(listOf(listOf(n("1120.5"), Text("1.120,50"), n("1234"))), read(zip(workbook(sheet))).rows)
    }

    /** Spec: "reads a stored (uncompressed) part, and the 1904 date system". */
    @Test
    fun `reads a stored part and the 1904 date system`() {
        val sheet = """<row r="1"><c r="A1" s="1"><v>0</v></c><c r="B1" s="1"><v>44561</v></c></row>"""
        val read = read(zip(workbook(sheet, mapOf("xl/styles.xml" to styles), date1904 = true), stored = true))
        assertEquals(listOf(listOf(date("1904-01-01"), date("2026-01-01"))), read.rows)
    }

    /** Spec: "refuses a legacy XLS, a file that is not a ZIP, and a workbook with no sheet". */
    @Test
    fun `refuses a legacy XLS, a file that is not a ZIP, and a workbook with no sheet`() {
        val xls = byteArrayOf(0xd0.toByte(), 0xcf.toByte(), 0x11, 0xe0.toByte(), 0xa1.toByte(), 0xb1.toByte(), 0x1a, 0xe1.toByte(), 0, 0, 0)
        assertTrue(XlsxReader.isXls(xls))
        assertEquals(Reason.LEGACY_XLS, reasonOf { read(xls) })
        assertEquals(Reason.NOT_XLSX, reasonOf { read("NIT;Total\n1;2".toByteArray()) })
        assertEquals(Reason.NO_SHEET, reasonOf { read(zip(mapOf("xl/workbook.xml" to """<workbook xmlns="$ns"><sheets/></workbook>"""))) })
        assertEquals(Reason.NOT_XLSX, reasonOf { read(zip(mapOf("docProps/app.xml" to "<x/>"))) })
    }

    /** Spec: "refuses a part with a document type or an entity, and an inflated size past its budget". */
    @Test
    fun `refuses a part with a document type or an entity, and an inflated size past its budget`() {
        val entity =
            workbook(
                """<row r="1"><c r="A1"><v>1</v></c></row>""",
                mapOf(
                    "xl/sharedStrings.xml" to
                        """<?xml version="1.0"?><!DOCTYPE sst [<!ENTITY a "aaaa">]><sst><si><t>&a;</t></si></sst>""",
                ),
            )
        assertEquals(Reason.DOCTYPE, reasonOf { read(zip(entity)) })
        val big = workbook("""<row r="1"><c r="A1" t="inlineStr"><is><t>${"a".repeat(64 * 1024)}</t></is></c></row>""")
        assertEquals(Reason.TOO_LARGE, reasonOf { read(zip(big), XlsxLimits(maxInflatedBytes = 32 * 1024)) })
        val cell = read(zip(big), XlsxLimits(maxInflatedBytes = 256 * 1024)).rows[0][0] as Text
        assertEquals(64 * 1024, cell.value.length)
    }

    /** Spec: "reads the sheet named by the caller, and refuses a workbook without it". */
    @Test
    fun `reads the sheet named by the caller, and refuses a workbook without it`() {
        val parts = workbook("""<row r="1"><c r="A1" t="inlineStr"><is><t>primera</t></is></c></row>""").toMutableMap()
        parts["xl/workbook.xml"] =
            """<?xml version="1.0"?><workbook xmlns="$ns" xmlns:r="$rel"><sheets><sheet name="DTE" sheetId="1" r:id="rId7"/><sheet name="PLANILLA" sheetId="2" r:id="rId8"/></sheets></workbook>"""
        parts["xl/_rels/workbook.xml.rels"] =
            """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId7" Type="x" Target="worksheets/hoja.xml"/><Relationship Id="rId8" Type="x" Target="worksheets/otra.xml"/></Relationships>"""
        parts["xl/worksheets/otra.xml"] =
            """<?xml version="1.0"?><worksheet xmlns="$ns"><sheetData><row r="9"><c r="B9" t="inlineStr"><is><t>Código SAP</t></is></c><c r="H9"><v>1500.5</v></c></row></sheetData></worksheet>"""
        val bytes = zip(parts)
        assertEquals(listOf<XlsxCellValue>(Text("primera")), read(bytes).rows[0])
        val named = read(bytes, sheetName = "PLANILLA")
        assertEquals(Text("Código SAP"), named.rows[8][1])
        assertEquals(n("1500.5"), named.rows[8][7])
        assertEquals(Reason.NO_SHEET, reasonOf { read(bytes, sheetName = "planilla") })
        assertEquals(Reason.NO_SHEET, reasonOf { read(bytes, sheetName = "CEDULA") })
    }

    /** Spec: "converts numbers to plain decimal text without a float" (here, to BigDecimal). */
    @Test
    fun `converts numbers to plain decimals without a float`() {
        fun plain(
            raw: String,
            places: Int = 9,
        ) = XlsxReader.plainDecimal(raw, places)?.toPlainString()
        assertEquals("112000", plain("112000"))
        assertEquals("1120.5", plain("1120.50"))
        assertEquals("-0.01", plain("-0.005", 2))
        assertEquals("0", plain("-0.004", 2))
        assertEquals("10", plain("9.999", 2))
        assertEquals("1500", plain("1.5E3"))
        assertEquals("12345678901234567891", plain("12345678901234567890.5", 0))
        assertNull(plain("abc"))
        // Beyond the spec: a value no double holds exactly, and one past a double's own digits.
        assertEquals("0.1", plain("0.1000000000004"))
        assertEquals("9007199254740993", plain("9007199254740993"))
    }

    /** Spec: "knows date formats, serials and column letters". */
    @Test
    fun `knows date formats, serials and column letters`() {
        assertTrue(XlsxReader.isDateFormat("dd/mm/yyyy"))
        assertTrue(XlsxReader.isDateFormat("[$-100A]d\" de \"mmmm\" de \"yyyy"))
        assertTrue(!XlsxReader.isDateFormat("#,##0.00"))
        assertTrue(!XlsxReader.isDateFormat("\"Q\"#,##0.00"))
        assertTrue(!XlsxReader.isDateFormat("[h]:mm:ss"))
        assertEquals(LocalDate.parse("1900-01-01"), XlsxReader.serialToDate("1", false))
        assertEquals(LocalDate.parse("1900-03-01"), XlsxReader.serialToDate("61", false))
        assertEquals(LocalDate.parse("2025-12-31"), XlsxReader.serialToDate("46022", false))
        assertNull(XlsxReader.serialToDate("0", false))
        assertEquals(0, XlsxReader.columnOf("A1"))
        assertEquals(25, XlsxReader.columnOf("Z9"))
        assertEquals(26, XlsxReader.columnOf("AA10"))
        assertEquals(-1, XlsxReader.columnOf("1"))
    }

    // ---- the spec's `describe('the XML parser ...')`, through the reader --------------------------------------------------------

    /** Spec: "parses a document and refuses a document type, an entity or text that is not XML". */
    @Test
    fun `refuses a document type, an entity or text that is not XML in any part`() {
        fun withShared(text: String) = zip(workbook("""<row r="1"><c r="A1"><v>1</v></c></row>""", mapOf("xl/sharedStrings.xml" to text)))
        assertEquals(Reason.DOCTYPE, reasonOf { read(withShared("<!DOCTYPE a><a/>")) })
        assertEquals(Reason.DOCTYPE, reasonOf { read(withShared("""<!ENTITY x "y"><a/>""")) })
        assertEquals(Reason.MALFORMED, reasonOf { read(withShared("<a><b></a>")) })
        assertEquals(Reason.MALFORMED, reasonOf { read(withShared("no es XML")) })
        // The external entity of an XXE attack is refused before anything is read.
        val xxe = """<?xml version="1.0"?><!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/hostname">]><sst><si><t>&e;</t></si></sst>"""
        assertEquals(Reason.DOCTYPE, reasonOf { read(withShared(xxe)) })
        assertEquals(Reason.MALFORMED, reasonOf { read(zip(mapOf("xl/workbook.xml" to "<workbook><sheets>"))) })
        assertEquals(listOf<XlsxCellValue>(n("1")), read(withShared("<sst><si><t>ok</t></si></sst>")).rows[0])
    }

    // ---- what the server adds: the refusals xlsx.ts folds into UNSUPPORTED, limits and values only --------------------------------

    private val oneCell = workbook("""<row r="1"><c r="A1"><v>1</v></c></row>""")

    @Test
    fun `refuses ZIP64, encryption and a method other than stored or deflate`() {
        assertEquals(Reason.ZIP64, reasonOf { read(zip(oneCell, eocdCount = 0xffff)) })
        assertEquals(Reason.ENCRYPTED, reasonOf { read(zip(oneCell, flags = 0x1)) })
        assertEquals(Reason.ENCRYPTED, reasonOf { read(zip(oneCell, flags = 0x40)) })
        assertEquals(Reason.METHOD, reasonOf { read(zip(oneCell, method = 99)) })
        assertEquals(Reason.ZIP64, reasonOf { read(zip(oneCell, declaredSize = 0xffffffffL)) })
    }

    @Test
    fun `a part that lies about its size is cut at the budget, and a damaged one is not a workbook`() {
        val big = workbook("""<row r="1"><c r="A1" t="inlineStr"><is><t>${"a".repeat(64 * 1024)}</t></is></c></row>""")
        assertEquals(Reason.TOO_LARGE, reasonOf { read(zip(big, declaredSize = 10), XlsxLimits(maxInflatedBytes = 32 * 1024)) })
        val truncated = zip(big).let { it.copyOf(it.size / 3) }
        assertEquals(Reason.NOT_XLSX, reasonOf { read(truncated) })
        val corrupt = zip(oneCell, method = 8, stored = true)
        assertEquals(Reason.NOT_XLSX, reasonOf { read(corrupt) })
        assertEquals(Reason.TOO_LARGE, reasonOf { read(zip(oneCell), XlsxLimits(maxInputBytes = 100)) })
    }

    private val docx =
        mapOf(
            "[Content_Types].xml" to "<Types/>",
            "word/document.xml" to """<document xmlns="http://schemas.openxmlformats.org/wordprocessingml/2006/main"/>""",
        )

    /** A ZIP that is no workbook: a plain one, a docx (types and a document part, no workbook), a workbook with no types part. */
    @Test
    fun `refuses a ZIP that is not a workbook - plain, docx, or without its content types`() {
        assertEquals(Reason.NOT_XLSX, reasonOf { read(zip(mapOf("notes.txt" to "hello"), contentTypes = false)) })
        assertEquals(Reason.NOT_XLSX, reasonOf { read(zip(docx)) })
        assertEquals(Reason.NOT_XLSX, reasonOf { read(zip(oneCell, contentTypes = false)) })
        assertEquals(listOf<XlsxCellValue>(n("1")), read(zip(oneCell)).rows[0])
    }

    @Test
    fun `refuses a ZIP with more entries than the limit`() {
        val many = oneCell + (1..1001).associate { "extra/$it.txt" to "x" }
        assertEquals(Reason.TOO_MANY_ENTRIES, reasonOf { read(zip(many)) })
        val within = oneCell + (1..20).associate { "extra/$it.txt" to "x" }
        assertEquals(listOf<XlsxCellValue>(n("1")), read(zip(within)).rows[0])
        assertEquals(Reason.TOO_MANY_ENTRIES, reasonOf { read(zip(within), XlsxLimits(maxEntries = 10)) })
    }

    /** A part (or the whole) that inflates to far more than it weighs is refused from its header, before it is read. */
    @Test
    fun `refuses a ZIP bomb by its compression ratio, a part or the whole`() {
        val bomb = workbook("""<row r="1"><c r="A1" t="inlineStr"><is><t>${"a".repeat(2 * 1024 * 1024)}</t></is></c></row>""")
        assertEquals(Reason.BAD_RATIO, reasonOf { read(zip(bomb)) })
        val parts = (1..4).associate { "extra/$it.xml" to "a".repeat(900 * 1024) }
        assertEquals(Reason.BAD_RATIO, reasonOf { read(zip(oneCell + parts)) })
        assertEquals(listOf<XlsxCellValue>(n("1")), read(zip(oneCell + parts), XlsxLimits(maxRatio = 100_000)).rows[0])
    }

    @Test
    fun `refuses rows, columns and cells past the limits instead of cutting them`() {
        val rows = workbook("""<row r="3"><c r="A3"><v>1</v></c></row>""")
        assertEquals(Reason.TOO_MANY_ROWS, reasonOf { read(zip(rows), XlsxLimits(maxRows = 2)) })
        assertEquals(1, read(zip(rows), XlsxLimits(maxRows = 3)).rows[2].size)
        val columns = workbook("""<row r="1"><c r="C1"><v>1</v></c></row>""")
        assertEquals(Reason.TOO_MANY_COLUMNS, reasonOf { read(zip(columns), XlsxLimits(maxColumns = 2)) })
        val farColumn = workbook("""<row r="1"><c r="XFD1"><v>1</v></c></row>""")
        assertEquals(Reason.TOO_MANY_COLUMNS, reasonOf { read(zip(farColumn)) })
        val cells = workbook("""<row r="1"><c r="A1"><v>1</v></c><c r="B1"><v>2</v></c><c r="C1"><v>3</v></c></row>""")
        assertEquals(Reason.TOO_MANY_CELLS, reasonOf { read(zip(cells), XlsxLimits(maxCells = 2)) })
        assertEquals(Reason.MALFORMED, reasonOf { read(zip(workbook("""<row r="0"><c r="A1"><v>1</v></c></row>"""))) })
        assertEquals(Reason.MALFORMED, reasonOf { read(zip(workbook("""<row r="1"><c r="1"><v>1</v></c></row>"""))) })
    }

    @Test
    fun `values only refuses a formula and an error, and switched off reads the cached value as xlsx ts does`() {
        val formula = workbook("""<row r="1"><c r="A1"><f>SUM(B1:B2)</f><v>3</v></c></row>""")
        assertEquals(Reason.FORMULA, reasonOf { read(zip(formula)) })
        assertEquals(listOf(listOf<XlsxCellValue>(n("3"))), read(zip(formula), XlsxLimits(valuesOnly = false)).rows)
        val error = workbook("""<row r="1"><c r="A1" t="e"><v>#DIV/0!</v></c></row>""")
        assertEquals(Reason.ERROR_CELL, reasonOf { read(zip(error)) })
        assertEquals(listOf(listOf<XlsxCellValue>(Text("#DIV/0!"))), read(zip(error), XlsxLimits(valuesOnly = false)).rows)
    }

    @Test
    fun `numbers beyond a double stay exact, odd texts stay text, and a date cell past the calendar is a number`() {
        val sheet =
            """<row r="1"><c r="A1"><v>12345678901234.5678</v></c><c r="B1"><v>NaN</v></c><c r="C1"><v>-0</v></c>""" +
                """<c r="D1" s="1"><v>99999999</v></c>""" +
                """<c r="E1" s="1"><v>abc</v></c><c r="F1"><v></v></c><c r="G1" t="s"><v>99</v></c></row>"""
        val row = read(zip(workbook(sheet, mapOf("xl/styles.xml" to styles)))).rows[0]
        assertEquals(n("12345678901234.5678"), row[0])
        assertEquals(Text("NaN"), row[1])
        assertEquals(n("0"), row[2])
        assertEquals(n("99999999"), row[3])
        assertEquals(Text("abc"), row[4])
        assertEquals(Empty, row[5])
        assertEquals(Text(""), row[6])
    }

    // ---- the writer's own sheet reads back ---------------------------------------------------------------------------------------

    @Test
    fun `a sheet written by XlsxWriter is read back to the same values`() {
        val sheet = XlsxSheet("Planilla")
        sheet.set("A1", "Código")
        sheet.set("B1", "Monto")
        sheet.set("A2", "Ñandú & <S.A.> \"x\"")
        sheet.set("B2", MoneyCell(1_234_567))
        sheet.set("A3", "  espacios  ")
        sheet.set("B3", MoneyCell(-5))
        sheet.set("B4", MoneyCell(0))
        sheet.set("A5", 42)
        sheet.set("C5", 7L)
        sheet.set("B6", MoneyCell(100))
        val read = read(XlsxWriter.write(sheet), sheetName = "Planilla")
        assertEquals("Planilla", read.sheetName)
        assertEquals(
            listOf(
                listOf(Text("Código"), Text("Monto")),
                listOf(Text("Ñandú & <S.A.> \"x\""), n("12345.67")),
                listOf(Text("  espacios  "), n("-0.05")),
                listOf(Empty, n("0")),
                listOf(n("42"), Empty, n("7")),
                listOf(Empty, n("1")),
            ),
            read.rows,
        )
        assertEquals(read.rows, read(XlsxWriter.write(sheet)).rows)
    }

    @Test
    fun `reading never changes the bytes it is given`() {
        val bytes = XlsxWriter.write(XlsxSheet("S").set("A1", "x"))
        val copy = bytes.copyOf()
        read(bytes)
        assertTrue(bytes.contentEquals(copy))
    }

    // ---- a document within the inflated budget but made of nothing: refused as it streams ---------------------------------------------

    /** The streaming tests' fixtures are a few KB of the same bytes: the ratio check is off, the stream's caps are what they test. */
    private val streaming = XlsxLimits(maxRatio = Int.MAX_VALUE)

    /**
     * A ZIP of [parts] plus one part, [bigName], of [head], [unit] written [times] times and [tail]: deflated as it is written, so
     * neither the part nor the ZIP's input is ever held whole (a few KB of compressed bytes stand for tens of MB of XML).
     */
    private fun streamedZip(
        parts: Map<String, String>,
        bigName: String,
        head: String,
        unit: String,
        times: Long,
        tail: String,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, text) in mapOf("[Content_Types].xml" to "<Types/>") + parts) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry(bigName))
            zip.write(head.toByteArray(Charsets.UTF_8))
            val chunk = unit.repeat(4096).toByteArray(Charsets.UTF_8)
            val whole = times / 4096
            for (i in 0 until whole) zip.write(chunk)
            zip.write(unit.repeat((times % 4096).toInt()).toByteArray(Charsets.UTF_8))
            zip.write(tail.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    private fun sheetOf(
        unit: String,
        times: Long,
        head: String = "",
        tail: String = "",
    ): ByteArray =
        streamedZip(
            workbook("").filterKeys { it != "xl/worksheets/hoja.xml" },
            "xl/worksheets/hoja.xml",
            """<?xml version="1.0"?><worksheet xmlns="$ns"><sheetData>$head""",
            unit,
            times,
            "$tail</sheetData></worksheet>",
        )

    /** Spec of the security review: millions of empty `row` elements are refused at `maxRows`, not built into a tree first. */
    @Test
    fun `a sheet of millions of empty rows is refused as it streams`() {
        val bytes = sheetOf("<row/>", 5_000_000)
        assertTrue(bytes.size < 100 * 1024, "the fixture is a few KB compressed, was ${bytes.size}")
        assertEquals(Reason.TOO_MANY_ROWS, reasonOf { read(bytes, streaming) })
        assertEquals(Reason.TOO_MANY_ROWS, reasonOf { read(sheetOf("""<row r="1"/>""", 20_000), streaming.copy(maxRows = 10_000)) })
    }

    @Test
    fun `a sheet of millions of empty cells is refused as it streams, by the cell count and then by the element count`() {
        val bytes = sheetOf("""<c r="A1"/>""", 4_000_000, head = """<row r="1">""", tail = "</row>")
        assertTrue(bytes.size < 100 * 1024, "the fixture is a few KB compressed, was ${bytes.size}")
        assertEquals(Reason.TOO_MANY_CELLS, reasonOf { read(bytes, streaming) })
        val counted = streaming.copy(maxRows = Int.MAX_VALUE, maxCells = Int.MAX_VALUE)
        assertEquals(Reason.TOO_MANY_ELEMENTS, reasonOf { read(bytes, counted) })
        assertEquals(Reason.TOO_MANY_ELEMENTS, reasonOf { read(sheetOf("<x/>", 3_000_000), streaming) })
        assertEquals(Reason.TOO_MANY_ELEMENTS, reasonOf { read(sheetOf("<x/>", 5_000), streaming.copy(maxElements = 1_000)) })
        // Right at the cap is read: the elements of this sheet are the worksheet, sheetData, the row and its cell.
        val tiny = workbook("""<row r="1"><c r="A1"><v>1</v></c></row>""")
        assertEquals(1, read(zip(tiny), XlsxLimits(maxElements = 5)).rows.size)
        assertEquals(Reason.TOO_MANY_ELEMENTS, reasonOf { read(zip(tiny), XlsxLimits(maxElements = 4)) })
    }

    @Test
    fun `a part nested too deep is refused`() {
        val deep =
            workbook(
                """<row r="1"><c r="A1"><v>1</v></c></row>""",
                mapOf(
                    "xl/sharedStrings.xml" to "<sst>" + "<a>".repeat(100) + "</a>".repeat(100) + "</sst>",
                ),
            )
        assertEquals(Reason.TOO_MANY_ELEMENTS, reasonOf { read(zip(deep)) })
    }

    @Test
    fun `a sharedStrings part of millions of empty items is refused as it streams`() {
        val bytes =
            streamedZip(
                workbook("""<row r="1"><c r="A1"><v>1</v></c></row>"""),
                "xl/sharedStrings.xml",
                """<?xml version="1.0"?><sst xmlns="$ns">""",
                "<si/>",
                3_000_000,
                "</sst>",
            )
        assertTrue(bytes.size < 100 * 1024, "the fixture is a few KB compressed, was ${bytes.size}")
        assertEquals(Reason.TOO_MANY_ELEMENTS, reasonOf { read(bytes, streaming) })
    }

    /**
     * Memory is bounded by the stream, not by the document: with every count limit off, 10 million `<row/>` (60 MB inflated, a tree of
     * well over a gigabyte) are read through on the default test heap, in seconds, and a part that lies about its size (it declares
     * little and inflates past the budget) is cut at the budget wherever the parser is.
     */
    @Test
    fun `a document within no count limit is read as a stream, and cut at the inflated budget`() {
        val off = streaming.copy(maxRows = Int.MAX_VALUE, maxColumns = Int.MAX_VALUE, maxCells = Int.MAX_VALUE, maxElements = Int.MAX_VALUE)
        val started = System.nanoTime()
        val read = read(sheetOf("<row/>", 10_000_000), off)
        val seconds = (System.nanoTime() - started) / 1_000_000_000.0
        assertTrue(read.rows.isEmpty(), "rows with no cell are not kept")
        assertTrue(seconds < 60, "the streamed read took $seconds s")
        val lying = sheetOf("<row/>", 12_000_000).also { patchSizes(it, declared = 100) }
        assertEquals(Reason.TOO_LARGE, reasonOf { read(lying, off) })
    }

    /** Sets the uncompressed size of every central directory entry of [zip] to [declared], in place. */
    private fun patchSizes(
        zip: ByteArray,
        declared: Int,
    ) {
        val buffer =
            java.nio.ByteBuffer
                .wrap(zip)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var at = 0
        while (at + 46 < zip.size) {
            if (buffer.getInt(at) == 0x02014b50) {
                buffer.putInt(at + 24, declared)
                at += 46 + (buffer.getShort(at + 28).toInt() and 0xffff) + (buffer.getShort(at + 30).toInt() and 0xffff)
            } else {
                at++
            }
        }
    }

    @Test
    fun `a document type past the first bytes of a part is still refused by the parser`() {
        val padding = "<!--" + "x".repeat(10_000) + "-->"
        val late = """<?xml version="1.0"?>$padding<!DOCTYPE sst [<!ENTITY a "aaaa">]><sst><si><t>&a;</t></si></sst>"""
        val parts = workbook("""<row r="1"><c r="A1"><v>1</v></c></row>""", mapOf("xl/sharedStrings.xml" to late))
        assertEquals(Reason.DOCTYPE, reasonOf { read(zip(parts)) })
    }
}
