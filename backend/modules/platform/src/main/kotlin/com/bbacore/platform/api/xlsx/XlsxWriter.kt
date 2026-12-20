package com.bbacore.platform.api.xlsx

import java.io.ByteArrayOutputStream
import java.util.TreeMap
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A money cell: cents, written as a decimal number of quetzales with two places, never through a float. */
data class MoneyCell(
    val cents: Long,
)

/**
 * One worksheet, written cell by cell and kept in row and column order. Texts are inline strings (never a formula); numbers are
 * integers or [MoneyCell]s.
 */
class XlsxSheet(
    val name: String,
) {
    private val rows = TreeMap<Int, TreeMap<Int, Any>>()
    val widths = TreeMap<Int, Int>()

    /** Sets [reference] (`B9`) to a text, an integer, a [MoneyCell] or nothing. */
    fun set(
        reference: String,
        value: Any?,
    ): XlsxSheet {
        if (value == null) return this
        val letters = reference.takeWhile { it.isLetter() }
        val row = reference.drop(letters.length).toInt()
        rows.getOrPut(row) { TreeMap() }[column(letters)] = value
        return this
    }

    fun cells(): Map<Int, Map<Int, Any>> = rows

    private fun column(letters: String): Int = letters.fold(0) { acc, c -> acc * 26 + (c.uppercaseChar() - 'A' + 1) }

    companion object {
        fun letters(column: Int): String {
            var n = column
            val out = StringBuilder()
            while (n > 0) {
                val r = (n - 1) % 26
                out.insert(0, 'A' + r)
                n = (n - 1) / 26
            }
            return out.toString()
        }
    }
}

/**
 * A single-sheet .xlsx written with the JDK's `java.util.zip` and no dependency (ADR-0013). Moved from `sales` (UC-SAL-054's batch
 * file and the store-credit ledger) into `platform.api.xlsx` unchanged: the same sheet gives the same bytes.
 */
object XlsxWriter {
    const val MEDIA_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"

    fun write(sheet: XlsxSheet): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            // A fixed timestamp: the same lines give the same bytes (the file is rebuilt from the batch's immutable lines).
            entry(zip, "[Content_Types].xml", CONTENT_TYPES)
            entry(zip, "_rels/.rels", ROOT_RELS)
            entry(zip, "xl/workbook.xml", workbook(sheet.name))
            entry(zip, "xl/_rels/workbook.xml.rels", WORKBOOK_RELS)
            entry(zip, "xl/styles.xml", STYLES)
            entry(zip, "xl/worksheets/sheet1.xml", worksheet(sheet))
        }
        return bytes.toByteArray()
    }

    private fun entry(
        zip: ZipOutputStream,
        name: String,
        text: String,
    ) {
        val data = text.toByteArray(Charsets.UTF_8)
        val crc = CRC32().also { it.update(data) }
        val item = ZipEntry(name)
        item.method = ZipEntry.STORED
        item.size = data.size.toLong()
        item.compressedSize = data.size.toLong()
        item.crc = crc.value
        item.time = FIXED_TIME
        zip.putNextEntry(item)
        zip.write(data)
        zip.closeEntry()
    }

    private fun workbook(name: String): String =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="${escape(
            name,
        )}" sheetId="1" r:id="rId1"/></sheets></workbook>"""

    private fun worksheet(sheet: XlsxSheet): String {
        val text = StringBuilder()
        text.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""").append('\n')
        text.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
        if (sheet.widths.isNotEmpty()) {
            text.append("<cols>")
            sheet.widths.forEach { (column, width) -> text.append("""<col min="$column" max="$column" width="$width" customWidth="1"/>""") }
            text.append("</cols>")
        }
        text.append("<sheetData>")
        for ((row, cells) in sheet.cells()) {
            text.append("""<row r="$row">""")
            for ((column, value) in cells) {
                val reference = XlsxSheet.letters(column) + row
                when (value) {
                    is MoneyCell -> text.append("""<c r="$reference" s="1"><v>${money(value.cents)}</v></c>""")
                    is Number -> text.append("""<c r="$reference"><v>$value</v></c>""")
                    else ->
                        text
                            .append("""<c r="$reference" t="inlineStr"><is><t xml:space="preserve">""")
                            .append(escape(value.toString()))
                            .append("</t></is></c>")
                }
            }
            text.append("</row>")
        }
        text.append("</sheetData></worksheet>")
        return text.toString()
    }

    /** Cents as `12345.67`, exact. */
    fun money(cents: Long): String {
        val sign = if (cents < 0) "-" else ""
        val abs = Math.abs(cents)
        return "$sign${abs / 100}.${(abs % 100).toString().padStart(2, '0')}"
    }

    private fun escape(text: String): String =
        buildString {
            for (ch in text) {
                when {
                    ch == '&' -> append("&amp;")
                    ch == '<' -> append("&lt;")
                    ch == '>' -> append("&gt;")
                    ch == '"' -> append("&quot;")
                    ch < ' ' && ch != '\t' && ch != '\n' && ch != '\r' -> append(' ')
                    else -> append(ch)
                }
            }
        }

    private const val FIXED_TIME = 1_767_225_600_000L // 2026-01-01T00:00:00Z

    private const val CONTENT_TYPES =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/></Types>"""

    private const val ROOT_RELS =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>"""

    private const val WORKBOOK_RELS =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/></Relationships>"""

    /** Style 0 general, style 1 the two-decimal amount (`#,##0.00`, built-in id 4). */
    private const val STYLES =
        """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts><fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/><xf numFmtId="4" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/></cellXfs></styleSheet>"""
}
