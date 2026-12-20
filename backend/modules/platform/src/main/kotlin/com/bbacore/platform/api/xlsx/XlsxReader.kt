package com.bbacore.platform.api.xlsx

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.ErrorHandler
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.SAXParseException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.StringReader
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException

/** What a cell of a read sheet holds. A number is a [BigDecimal] read from the cell's text, never through a float. */
sealed interface XlsxCellValue {
    /** A shared, inline or formula-result string, as written (possibly empty). */
    data class Text(
        val value: String,
    ) : XlsxCellValue

    /**
     * A number cell: its plain decimal, rounded half up to nine places, with no trailing zeros and never a negative scale
     * (`1120.50` is `1120.5`, `1.5E3` is `1500`, `-0.004` read to two places is `0`). Compare it by `compareTo` or build the expected
     * value the same way.
     */
    data class Number(
        val value: BigDecimal,
    ) : XlsxCellValue

    /** A number cell whose style is a date format, as the calendar day (the time of day dropped). */
    data class Date(
        val value: LocalDate,
    ) : XlsxCellValue

    data class Bool(
        val value: Boolean,
    ) : XlsxCellValue

    /** No cell, or a cell with no value. */
    data object Empty : XlsxCellValue
}

/** The first sheet (or the one asked for) of a workbook: [rows] by row then column, a missing row or cell as [XlsxCellValue.Empty]. */
data class XlsxWorkbook(
    val rows: List<List<XlsxCellValue>>,
    val sheetName: String?,
)

/** Why a workbook was refused, and nothing else of it is ever returned. */
class XlsxRefused(
    val reason: Reason,
) : RuntimeException(reason.name) {
    enum class Reason {
        /** A legacy XLS (an OLE2 compound file). */
        LEGACY_XLS,

        /** Not a ZIP, a damaged ZIP, or a ZIP that is not a workbook (no `xl/workbook.xml`). */
        NOT_XLSX,

        /** A ZIP64 archive. */
        ZIP64,

        /** An encrypted part (traditional, strong or the whole file). */
        ENCRYPTED,

        /** A part stored with a method other than stored or deflate. */
        METHOD,

        /** The file, or what its parts inflate to, passes the limit. */
        TOO_LARGE,

        TOO_MANY_ROWS,
        TOO_MANY_COLUMNS,
        TOO_MANY_CELLS,

        /** The workbook has no sheet, or none of the name asked for. */
        NO_SHEET,

        /** A part with a document type or an entity declaration. */
        DOCTYPE,

        /** A part that is not well-formed XML, or a cell reference or row number that is not one. */
        MALFORMED,

        /** A formula cell (only when [XlsxLimits.valuesOnly]). */
        FORMULA,

        /** A cell holding an error such as `#DIV/0!` (only when [XlsxLimits.valuesOnly]). */
        ERROR_CELL,
    }
}

/**
 * What a read may cost. The defaults are `readXlsx`'s of `@bba/ui` (64 MiB inflated, 10 000 rows, 200 columns) plus two that the
 * browser leaves to the upload form: the file's size and the cell count. [valuesOnly] (the association collections return of T-ASOC S5: values only, no formulas or errors)
 * refuses a formula cell and an error cell; with it off, a formula cell reads its cached value and an error as its text, as `readXlsx`.
 */
data class XlsxLimits(
    val maxInputBytes: Long = 32L * 1024 * 1024,
    val maxInflatedBytes: Long = 64L * 1024 * 1024,
    val maxRows: Int = 10_000,
    val maxColumns: Int = 200,
    val maxCells: Int = 500_000,
    val valuesOnly: Boolean = true,
) {
    companion object {
        val DEFAULT = XlsxLimits()
    }
}

/**
 * Reads the cell values of an XLSX workbook's first sheet (or the one named), with the JDK alone: a Kotlin port of the contract of
 * `readXlsx` (`web/projects/ui/src/lib/xlsx.ts`, user decision 2 of 2026-12-10), for the server to read a stored file (T-ASOC S5).
 *
 * The ZIP's central directory is read by hand (ZIP64, encryption and methods other than stored and deflate are refused), each part
 * is inflated chunk by chunk against one shared budget (a ZIP bomb lies about its size), and its XML is parsed with no document type
 * and no entity (secure processing, no external access). A number cell is kept as text and converted with [BigDecimal]; a date cell
 * (a date number format, built in or custom) becomes a [XlsxCellValue.Date] from its Excel serial in the 1900 or 1904 system.
 *
 * Differences from `readXlsx`, all on the side of refusing: a row, column or cell count past the limit is refused where the browser
 * stops reading, and [XlsxLimits.valuesOnly] refuses formulas and errors. Pure function; the bytes are not kept.
 */
object XlsxReader {
    fun read(
        bytes: ByteArray,
        limits: XlsxLimits = XlsxLimits.DEFAULT,
        sheetName: String? = null,
    ): XlsxWorkbook {
        if (isXls(bytes)) throw XlsxRefused(XlsxRefused.Reason.LEGACY_XLS)
        if (bytes.size > limits.maxInputBytes) throw XlsxRefused(XlsxRefused.Reason.TOO_LARGE)
        val entries = zipEntries(bytes)
        val budget = Budget(limits.maxInflatedBytes)
        val workbookText = partText(bytes, entries, "xl/workbook.xml", budget) ?: throw XlsxRefused(XlsxRefused.Reason.NOT_XLSX)
        val workbook = parseXml(workbookText)
        val date1904 = firstNamed(workbook, "workbookPr")?.getAttribute("date1904") in setOf("1", "true")
        val sheet =
            if (sheetName == null) {
                firstNamed(workbook, "sheet")
            } else {
                allNamed(workbook, "sheet").firstOrNull { it.getAttribute("name") == sheetName }
            } ?: throw XlsxRefused(XlsxRefused.Reason.NO_SHEET)
        val relationId = sheet.getAttributeNS(REL_NS, "id").ifEmpty { sheet.getAttribute("r:id") }
        val relsText = partText(bytes, entries, "xl/_rels/workbook.xml.rels", budget)
        val target =
            relsText?.let { text ->
                allNamed(parseXml(text), "Relationship").firstOrNull { it.getAttribute("Id") == relationId }?.getAttribute("Target")
            }
        val sheetPath = if (!target.isNullOrEmpty()) resolvePart("xl/workbook.xml", target) else "xl/worksheets/sheet1.xml"
        val sheetText = partText(bytes, entries, sheetPath, budget) ?: throw XlsxRefused(XlsxRefused.Reason.NO_SHEET)
        val shared =
            partText(bytes, entries, "xl/sharedStrings.xml", budget)?.let { text ->
                childrenNamed(parseXml(text).documentElement, "si").map(::stringItemText)
            } ?: emptyList()
        val dates = dateStyles(partText(bytes, entries, "xl/styles.xml", budget)?.let(::parseXml))
        return XlsxWorkbook(readRows(parseXml(sheetText), shared, dates, date1904, limits), sheet.getAttribute("name").ifEmpty { null })
    }

    /** True when [bytes] start like a legacy Excel file (a compound document), which is not read. */
    fun isXls(bytes: ByteArray): Boolean = bytes.size >= XLS_SIGNATURE.size && XLS_SIGNATURE.indices.all { bytes[it] == XLS_SIGNATURE[it] }

    // ---- the sheet -------------------------------------------------------------------------------------------------------------

    private fun readRows(
        document: Document,
        shared: List<String>,
        dates: Set<Int>,
        date1904: Boolean,
        limits: XlsxLimits,
    ): List<List<XlsxCellValue>> {
        val rows = ArrayList<List<XlsxCellValue>>()
        var cellCount = 0
        for (row in allNamed(document, "row")) {
            val number = if (row.hasAttribute("r")) row.getAttribute("r").toIntOrNull() else rows.size + 1
            if (number == null || number < 1) throw XlsxRefused(XlsxRefused.Reason.MALFORMED)
            val cellElements = childrenNamed(row, "c")
            if (cellElements.isEmpty()) continue
            if (number > limits.maxRows) throw XlsxRefused(XlsxRefused.Reason.TOO_MANY_ROWS)
            while (rows.size < number - 1) rows.add(emptyList())
            val cells = ArrayList<XlsxCellValue>()
            for (cell in cellElements) {
                if (++cellCount > limits.maxCells) throw XlsxRefused(XlsxRefused.Reason.TOO_MANY_CELLS)
                val column = if (cell.hasAttribute("r")) columnOf(cell.getAttribute("r")) else cells.size
                if (column < 0) throw XlsxRefused(XlsxRefused.Reason.MALFORMED)
                if (column >= limits.maxColumns) throw XlsxRefused(XlsxRefused.Reason.TOO_MANY_COLUMNS)
                while (cells.size < column) cells.add(XlsxCellValue.Empty)
                val value = cellValue(cell, shared, dates, date1904, limits.valuesOnly)
                if (column < cells.size) cells[column] = value else cells.add(value)
            }
            if (number <= rows.size) rows[number - 1] = cells else rows.add(cells)
        }
        return rows
    }

    private fun cellValue(
        cell: Element,
        shared: List<String>,
        dates: Set<Int>,
        date1904: Boolean,
        valuesOnly: Boolean,
    ): XlsxCellValue {
        if (valuesOnly && childrenNamed(cell, "f").isNotEmpty()) throw XlsxRefused(XlsxRefused.Reason.FORMULA)
        val type = cell.getAttribute("t").ifEmpty { "n" }
        val value = childrenNamed(cell, "v").firstOrNull()?.textContent ?: ""
        return when (type) {
            "s" -> XlsxCellValue.Text(value.trim().toIntOrNull()?.let { shared.getOrNull(it) } ?: "")
            "inlineStr" -> XlsxCellValue.Text(childrenNamed(cell, "is").firstOrNull()?.let(::stringItemText) ?: "")
            "str" -> XlsxCellValue.Text(value)
            "e" -> if (valuesOnly) throw XlsxRefused(XlsxRefused.Reason.ERROR_CELL) else XlsxCellValue.Text(value)
            "b" -> XlsxCellValue.Bool(value == "1")
            else -> {
                if (value == "") return XlsxCellValue.Empty
                val style = cell.getAttribute("s").toIntOrNull() ?: 0
                if (style in dates) serialToDate(value, date1904)?.let { return XlsxCellValue.Date(it) }
                plainDecimal(value)?.let { XlsxCellValue.Number(it) } ?: XlsxCellValue.Text(value)
            }
        }
    }

    /** The text of a shared or inline string item: its runs' text in order, the phonetic runs (`rPh`) left out. */
    private fun stringItemText(item: Element): String =
        allNamed(item, "t")
            .filter { (it.parentNode as? Element)?.localName != "rPh" }
            .joinToString("") { it.textContent ?: "" }

    // ---- numbers, dates, columns -----------------------------------------------------------------------------------------------

    /**
     * The decimal of a number cell's text (`1120.5`, `-3`, `1.25E-4`) rounded half up to nine places, with no float; null when the text
     * is not a number (`NaN`, a leading `+`, `.5`), which the caller keeps as text.
     */
    internal fun plainDecimal(
        raw: String,
        places: Int = PLACES,
    ): BigDecimal? {
        val match = NUMBER.matchEntire(raw.trim()) ?: return null
        val exponent = match.groupValues[4]
        if (exponent.trimStart('+', '-').length > 3 || (exponent.isNotEmpty() && exponent.toInt() !in -400..400)) {
            throw XlsxRefused(XlsxRefused.Reason.MALFORMED)
        }
        var value = BigDecimal(raw.trim())
        if (value.scale() > places) value = value.setScale(places, RoundingMode.HALF_UP)
        if (value.signum() == 0) return BigDecimal.ZERO
        value = value.stripTrailingZeros()
        return if (value.scale() < 0) value.setScale(0) else value
    }

    /** The day of an Excel date serial (whole days; the time of day dropped), in the 1900 or the 1904 system; null when it is none. */
    internal fun serialToDate(
        raw: String,
        date1904: Boolean,
    ): LocalDate? {
        val serial =
            try {
                BigDecimal(raw.trim())
            } catch (_: NumberFormatException) {
                return null
            }
        if (serial < (if (date1904) BigDecimal.ZERO else BigDecimal.ONE) || serial > MAX_SERIAL) return null
        val days = serial.setScale(0, RoundingMode.FLOOR).toLong()
        // 1900 system: serial 1 is 1900-01-01 and Excel counts a 29 February 1900 that never was (serial 60), so from 61 on day 0 is 1899-12-30.
        val epoch =
            when {
                date1904 -> LocalDate.of(1904, 1, 1)
                days < 60 -> LocalDate.of(1899, 12, 31)
                else -> LocalDate.of(1899, 12, 30)
            }
        return epoch.plusDays(days)
    }

    /** The zero-based column of a cell reference (`B3` is 1); -1 when it has none. */
    internal fun columnOf(reference: String): Int {
        val letters = CELL_REFERENCE.matchEntire(reference.uppercase())?.groupValues?.get(1) ?: return -1
        if (letters.length > 4) return Int.MAX_VALUE
        return letters.fold(0) { acc, c -> acc * 26 + (c - 'A' + 1) } - 1
    }

    /** Whether a custom number format's code is a date's: a day, month or year outside quotes and brackets, and not a duration. */
    internal fun isDateFormat(code: String): Boolean {
        val bare = code.replace(QUOTED, "").replace(BRACKETED, "").replace(ESCAPED, "")
        return DATE_LETTER.containsMatchIn(bare) && !TIME_ONLY.matches(bare)
    }

    /** The styles' indexes (`s` of a cell) whose number format is a date's. */
    private fun dateStyles(styles: Document?): Set<Int> {
        if (styles == null) return emptySet()
        val custom = HashMap<Int, String>()
        for (format in allNamed(styles, "numFmt")) {
            custom[format.getAttribute("numFmtId").toIntOrNull() ?: 0] = format.getAttribute("formatCode")
        }
        val xfs = firstNamed(styles, "cellXfs") ?: return emptySet()
        val dates = HashSet<Int>()
        childrenNamed(xfs, "xf").forEachIndexed { index, xf ->
            val id = xf.getAttribute("numFmtId").toIntOrNull() ?: 0
            val code = custom[id]
            if (if (code != null) isDateFormat(code) else id in BUILT_IN_DATES) dates.add(index)
        }
        return dates
    }

    // ---- the ZIP ---------------------------------------------------------------------------------------------------------------

    private class Budget(
        var left: Long,
    )

    private class ZipPart(
        val name: String,
        val method: Int,
        val flags: Int,
        val compressedSize: Long,
        val size: Long,
        val offset: Long,
    )

    private fun zipEntries(bytes: ByteArray): Map<String, ZipPart> {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        fun u16(at: Int): Int =
            if (at < 0 ||
                at + 2 > bytes.size
            ) {
                throw XlsxRefused(XlsxRefused.Reason.NOT_XLSX)
            } else {
                buffer.getShort(at).toInt() and 0xffff
            }

        fun u32(at: Int): Long =
            if (at < 0 ||
                at + 4 > bytes.size
            ) {
                throw XlsxRefused(XlsxRefused.Reason.NOT_XLSX)
            } else {
                buffer.getInt(at).toLong() and 0xffffffffL
            }

        // The end of central directory record: 22 bytes plus a comment of at most 65 535.
        var end = -1
        var at = bytes.size - 22
        while (at >= maxOf(0, bytes.size - 22 - 0xffff)) {
            if (u32(at) == EOCD) {
                end = at
                break
            }
            at--
        }
        if (end < 0) throw XlsxRefused(XlsxRefused.Reason.NOT_XLSX)
        if (end >= 20 && u32(end - 20) == ZIP64_LOCATOR) throw XlsxRefused(XlsxRefused.Reason.ZIP64)
        val count = u16(end + 10)
        val directory = u32(end + 16)
        if (count == 0xffff || directory == 0xffffffffL) throw XlsxRefused(XlsxRefused.Reason.ZIP64)
        if (directory >= bytes.size) throw XlsxRefused(XlsxRefused.Reason.NOT_XLSX)
        val entries = HashMap<String, ZipPart>()
        var cursor = directory.toInt()
        repeat(count) {
            if (cursor + 46 > bytes.size || u32(cursor) != CENTRAL) throw XlsxRefused(XlsxRefused.Reason.NOT_XLSX)
            val nameLength = u16(cursor + 28)
            val extraLength = u16(cursor + 30)
            val commentLength = u16(cursor + 32)
            if (cursor + 46 + nameLength > bytes.size) throw XlsxRefused(XlsxRefused.Reason.NOT_XLSX)
            val name = String(bytes, cursor + 46, nameLength, Charsets.UTF_8)
            entries[name] = ZipPart(name, u16(cursor + 10), u16(cursor + 8), u32(cursor + 20), u32(cursor + 24), u32(cursor + 42))
            cursor += 46 + nameLength + extraLength + commentLength
        }
        return entries
    }

    /** The inflated bytes of one part; [budget] holds what the workbook may still inflate to and is lowered by this part. */
    private fun inflate(
        bytes: ByteArray,
        part: ZipPart,
        budget: Budget,
    ): ByteArray {
        // Bit 0: encrypted; bit 6: strong encryption.
        if (part.flags and 0x41 != 0) throw XlsxRefused(XlsxRefused.Reason.ENCRYPTED)
        if (part.compressedSize == 0xffffffffL ||
            part.size == 0xffffffffL ||
            part.offset == 0xffffffffL
        ) {
            throw XlsxRefused(XlsxRefused.Reason.ZIP64)
        }
        if (part.size > budget.left) throw XlsxRefused(XlsxRefused.Reason.TOO_LARGE)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val offset = part.offset
        if (offset + 30 > bytes.size ||
            (buffer.getInt(offset.toInt()).toLong() and 0xffffffffL) != LOCAL
        ) {
            throw XlsxRefused(XlsxRefused.Reason.NOT_XLSX)
        }
        val start =
            offset + 30 + (buffer.getShort(offset.toInt() + 26).toInt() and 0xffff) +
                (buffer.getShort(offset.toInt() + 28).toInt() and 0xffff)
        if (start + part.compressedSize > bytes.size) throw XlsxRefused(XlsxRefused.Reason.NOT_XLSX)
        val out: ByteArray
        when (part.method) {
            0 -> out = bytes.copyOfRange(start.toInt(), (start + part.compressedSize).toInt())
            8 -> out = deflated(bytes, start.toInt(), part.compressedSize.toInt(), budget)
            else -> throw XlsxRefused(XlsxRefused.Reason.METHOD)
        }
        if (out.size > budget.left) throw XlsxRefused(XlsxRefused.Reason.TOO_LARGE)
        budget.left -= out.size
        return out
    }

    /** Inflated chunk by chunk, stopping past the budget whatever the part declared. */
    private fun deflated(
        bytes: ByteArray,
        start: Int,
        length: Int,
        budget: Budget,
    ): ByteArray {
        val inflater = Inflater(true)
        try {
            inflater.setInput(bytes, start, length)
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            var total = 0L
            while (!inflater.finished()) {
                val read =
                    try {
                        inflater.inflate(chunk)
                    } catch (_: DataFormatException) {
                        throw XlsxRefused(XlsxRefused.Reason.NOT_XLSX)
                    }
                if (read == 0 && (inflater.needsInput() || inflater.needsDictionary())) throw XlsxRefused(XlsxRefused.Reason.NOT_XLSX)
                total += read
                if (total > budget.left) throw XlsxRefused(XlsxRefused.Reason.TOO_LARGE)
                out.write(chunk, 0, read)
            }
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }

    private fun partText(
        bytes: ByteArray,
        entries: Map<String, ZipPart>,
        name: String,
        budget: Budget,
    ): String? = entries[name]?.let { String(inflate(bytes, it, budget), Charsets.UTF_8) }

    /** A part's path resolved against the folder of the part that names it (`worksheets/sheet1.xml` from `xl/workbook.xml`). */
    private fun resolvePart(
        base: String,
        target: String,
    ): String {
        if (target.startsWith("/")) return target.drop(1)
        val parts = base.split('/').dropLast(1).toMutableList()
        for (segment in target.split('/')) {
            when (segment) {
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
                ".", "" -> Unit
                else -> parts.add(segment)
            }
        }
        return parts.joinToString("/")
    }

    // ---- XML -------------------------------------------------------------------------------------------------------------------

    /** The document of [text]: a document type or an entity declaration is refused (`DOCTYPE`), text that does not parse is `MALFORMED`. */
    private fun parseXml(text: String): Document {
        val clean = text.removePrefix("")
        if (DOCTYPE.containsMatchIn(clean)) throw XlsxRefused(XlsxRefused.Reason.DOCTYPE)
        try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            factory.isXIncludeAware = false
            factory.isExpandEntityReferences = false
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "")
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
            val builder = factory.newDocumentBuilder()
            builder.setErrorHandler(
                object : ErrorHandler {
                    override fun warning(exception: SAXParseException) = Unit

                    override fun error(exception: SAXParseException): Unit = throw exception

                    override fun fatalError(exception: SAXParseException): Unit = throw exception
                },
            )
            val document = builder.parse(InputSource(StringReader(clean)))
            if (document.documentElement == null) throw XlsxRefused(XlsxRefused.Reason.MALFORMED)
            return document
        } catch (_: SAXException) {
            throw XlsxRefused(XlsxRefused.Reason.MALFORMED)
        } catch (_: IOException) {
            throw XlsxRefused(XlsxRefused.Reason.MALFORMED)
        } catch (_: ParserConfigurationException) {
            throw XlsxRefused(XlsxRefused.Reason.MALFORMED)
        }
    }

    /** The element children of [parent] whose local name is [name] (any namespace prefix). */
    private fun childrenNamed(
        parent: Element,
        name: String,
    ): List<Element> {
        val out = ArrayList<Element>()
        var child: Node? = parent.firstChild
        while (child != null) {
            if (child is Element && child.localName == name) out.add(child)
            child = child.nextSibling
        }
        return out
    }

    /** Every element under [root] (itself excluded) whose local name is [name], in document order. */
    private fun allNamed(
        root: Node,
        name: String,
    ): List<Element> {
        val list = (root as? Document)?.getElementsByTagNameNS("*", name) ?: (root as Element).getElementsByTagNameNS("*", name)
        return (0 until list.length).map { list.item(it) as Element }
    }

    private fun firstNamed(
        root: Node,
        name: String,
    ): Element? = allNamed(root, name).firstOrNull()

    // ---- constants -------------------------------------------------------------------------------------------------------------

    private const val REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PLACES = 9
    private const val EOCD = 0x06054b50L
    private const val CENTRAL = 0x02014b50L
    private const val LOCAL = 0x04034b50L
    private const val ZIP64_LOCATOR = 0x07064b50L

    /** 9999-12-31 in the 1900 system: past it a serial is a plain number. */
    private val MAX_SERIAL = BigDecimal(2_958_466)

    private val XLS_SIGNATURE =
        byteArrayOf(0xd0.toByte(), 0xcf.toByte(), 0x11, 0xe0.toByte(), 0xa1.toByte(), 0xb1.toByte(), 0x1a, 0xe1.toByte())

    /** The built-in number formats that are dates (ECMA-376, 18.8.30). */
    private val BUILT_IN_DATES = setOf(14, 15, 16, 17, 18, 19, 20, 21, 22, 27, 30, 36, 45, 46, 47, 50, 57)

    private val NUMBER = Regex("""(-?)(\d+)(?:\.(\d+))?(?:[eE]([+-]?\d+))?""")
    private val CELL_REFERENCE = Regex("""([A-Z]+)\d*""")
    private val DOCTYPE = Regex("""<!\s*(DOCTYPE|ENTITY)""", RegexOption.IGNORE_CASE)
    private val QUOTED = Regex(""""[^"]*"""")
    private val BRACKETED = Regex("""\[[^\]]*]""")
    private val ESCAPED = Regex("""\\.""")
    private val DATE_LETTER = Regex("[dmy]", RegexOption.IGNORE_CASE)
    private val TIME_ONLY = Regex("""[hms:.\s0]*""", RegexOption.IGNORE_CASE)
}
