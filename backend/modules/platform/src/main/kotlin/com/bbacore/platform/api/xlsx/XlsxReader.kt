package com.bbacore.platform.api.xlsx

import java.io.BufferedInputStream
import java.io.InputStream
import java.math.BigDecimal
import java.math.RoundingMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDate
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import javax.xml.XMLConstants
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamException
import javax.xml.stream.XMLStreamReader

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

    /** A formula cell, only when [XlsxLimits.flagSpecial]: its cached value is not read. */
    data object Formula : XlsxCellValue

    /** A cell holding an error such as `#DIV/0!`, only when [XlsxLimits.flagSpecial]. */
    data object ErrorCell : XlsxCellValue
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

        /** A ZIP with more entries than [XlsxLimits.maxEntries]. */
        TOO_MANY_ENTRIES,

        /** A part, or the whole, that declares to inflate to more than [XlsxLimits.maxRatio] times its compressed size (a ZIP bomb). */
        BAD_RATIO,

        /** An encrypted part (traditional, strong or the whole file). */
        ENCRYPTED,

        /** A part stored with a method other than stored or deflate. */
        METHOD,

        /** The file, or what its parts inflate to, passes the limit. */
        TOO_LARGE,

        TOO_MANY_ROWS,
        TOO_MANY_COLUMNS,
        TOO_MANY_CELLS,

        /** A part with more XML elements than [XlsxLimits.maxElements] (empty rows and cells included), or nested too deep. */
        TOO_MANY_ELEMENTS,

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
 * browser leaves to the upload form: the file's size and the cell count. [maxElements] caps the start elements of each XML part (every
 * element counts, an empty `<row/>` or `<c/>` included; a full 10 000 by 200 sheet is a few million at most, a real one with 500 000 cells
 * about 1 000 000) and is read as the part streams, so a document within the inflated budget but made of nothing is refused where it is
 * read, not after its whole tree is built. [valuesOnly] (the association collections return of T-ASOC S5: values only, no formulas or errors)
 * refuses a formula cell and an error cell; with it off, a formula cell reads its cached value and an error as its text, as `readXlsx`.
 */
data class XlsxLimits(
    val maxInputBytes: Long = 32L * 1024 * 1024,
    val maxInflatedBytes: Long = 64L * 1024 * 1024,
    /** The most entries the ZIP's central directory may list (a real workbook has a dozen or two). */
    val maxEntries: Int = 1_000,
    /** The most a part (and the whole) may declare to inflate to, in times its compressed size, once past [RATIO_FLOOR] bytes. */
    val maxRatio: Int = 100,
    val maxRows: Int = 10_000,
    val maxColumns: Int = 200,
    val maxCells: Int = 500_000,
    val maxElements: Int = 2_000_000,
    val valuesOnly: Boolean = true,
    /**
     * With [valuesOnly] off, a formula cell and an error cell read as [XlsxCellValue.Formula] and [XlsxCellValue.ErrorCell] instead of
     * their cached value, so a caller that lists the errors cell by cell (the association's return, UC-ASO-065) can name them.
     */
    val flagSpecial: Boolean = false,
) {
    companion object {
        val DEFAULT = XlsxLimits()

        /** A part declared under this many bytes is never refused for its ratio (a small part may compress well). */
        const val RATIO_FLOOR: Long = 1L shl 20
    }
}

/**
 * Reads the cell values of an XLSX workbook's first sheet (or the one named), with the JDK alone: a Kotlin port of the contract of
 * `readXlsx` (`web/projects/ui/src/lib/xlsx.ts`, user decision 2 of 2026-12-10), for the server to read a stored file (T-ASOC S5).
 *
 * The ZIP's central directory is read by hand (ZIP64, encryption and methods other than stored and deflate are refused), each part
 * is inflated chunk by chunk against one shared budget (a ZIP bomb lies about its size) as a StAX parser reads it, with no document
 * type and no entity (no external access): memory is the rows kept, never the document, and the row, column, cell and element
 * counts are enforced as the sheet streams. A number cell is kept as text and converted with [BigDecimal]; a date cell
 * (a date number format, built in or custom) becomes a [XlsxCellValue.Date] from its Excel serial in the 1900 or 1904 system.
 *
 * Differences from `readXlsx`, all on the side of refusing: a row (empty ones included), column, cell or element count past the limit is refused where the browser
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
        val entries = zipEntries(bytes, limits)
        // A workbook is an OPC package: both its content types and its workbook part. A plain ZIP, or a docx or a pptx, has not both.
        if ("[Content_Types].xml" !in entries || "xl/workbook.xml" !in entries) throw XlsxRefused(XlsxRefused.Reason.NOT_XLSX)
        val budget = Budget(limits.maxInflatedBytes)
        val factory = inputFactory()

        fun open(name: String): XmlEvents? = entries[name]?.let { XmlEvents(factory, partStream(bytes, it, budget), limits.maxElements) }

        val workbook = open("xl/workbook.xml")!!.use { readWorkbook(it, sheetName) }
        val sheet = workbook.sheet ?: throw XlsxRefused(XlsxRefused.Reason.NO_SHEET)
        val target =
            if (workbook.relationId.isEmpty()) {
                null
            } else {
                open("xl/_rels/workbook.xml.rels")?.use { readTarget(it, workbook.relationId) }
            }
        val sheetPath = if (!target.isNullOrEmpty()) resolvePart("xl/workbook.xml", target) else "xl/worksheets/sheet1.xml"
        if (sheetPath !in entries) throw XlsxRefused(XlsxRefused.Reason.NO_SHEET)
        // The sheet is read last: its cells need the shared strings and the date styles, which are small next to it.
        val shared = open("xl/sharedStrings.xml")?.use { readSharedStrings(it) } ?: emptyList()
        val dates = open("xl/styles.xml")?.use { readDateStyles(it) } ?: emptySet()
        val rows = open(sheetPath)!!.use { readRows(it, shared, dates, workbook.date1904, limits) }
        return XlsxWorkbook(rows, sheet.ifEmpty { null })
    }

    /** True when [bytes] start like a legacy Excel file (a compound document), which is not read. */
    fun isXls(bytes: ByteArray): Boolean = bytes.size >= XLS_SIGNATURE.size && XLS_SIGNATURE.indices.all { bytes[it] == XLS_SIGNATURE[it] }

    // ---- the parts, read as they stream ------------------------------------------------------------------------------------------

    /** What `xl/workbook.xml` says: the chosen sheet's name (null when there is none) and its relationship id, and the date system. */
    private class WorkbookInfo(
        val sheet: String?,
        val relationId: String,
        val date1904: Boolean,
    )

    private fun readWorkbook(
        xml: XmlEvents,
        sheetName: String?,
    ): WorkbookInfo {
        var date1904 = false
        var seenPr = false
        var sheet: String? = null
        var relationId = ""
        while (true) {
            if (xml.next() == XMLStreamConstants.END_DOCUMENT) break
            if (!xml.started) continue
            when (xml.reader.localName) {
                "workbookPr" ->
                    if (!seenPr) {
                        seenPr = true
                        date1904 = xml.attribute("date1904") in setOf("1", "true")
                    }
                "sheet" ->
                    if (sheet == null && (sheetName == null || xml.attribute("name") == sheetName)) {
                        sheet = xml.attribute("name") ?: ""
                        relationId = xml.relationId()
                    }
            }
        }
        return WorkbookInfo(sheet, relationId, date1904)
    }

    /** The `Target` of the relationship with id [relationId] (the first one), or null. */
    private fun readTarget(
        xml: XmlEvents,
        relationId: String,
    ): String? {
        var target: String? = null
        var found = false
        while (true) {
            if (xml.next() == XMLStreamConstants.END_DOCUMENT) break
            if (!xml.started || found || xml.reader.localName != "Relationship") continue
            if (xml.attribute("Id") == relationId) {
                found = true
                target = xml.attribute("Target")
            }
        }
        return target
    }

    /** The shared strings, one per `si` child of the root: its runs' text in order, the phonetic runs (`rPh`) left out. */
    private fun readSharedStrings(xml: XmlEvents): List<String> {
        val strings = ArrayList<String>()
        var item: StringBuilder? = null
        var itemDepth = 0
        var textDepth = 0
        while (true) {
            val event = xml.next()
            if (event == XMLStreamConstants.END_DOCUMENT) break
            when (event) {
                XMLStreamConstants.START_ELEMENT -> {
                    val name = xml.reader.localName
                    if (item == null) {
                        if (xml.depth == 2 && name == "si") {
                            item = StringBuilder()
                            itemDepth = xml.depth
                        }
                    } else if (textDepth == 0 && name == "t" && xml.parentName() != "rPh") {
                        textDepth = xml.depth
                    }
                }
                XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE ->
                    if (textDepth > 0) item?.append(xml.reader.text)
                XMLStreamConstants.END_ELEMENT -> {
                    if (xml.depth == textDepth) textDepth = 0
                    if (item != null && xml.depth == itemDepth) {
                        strings.add(item.toString())
                        item = null
                        itemDepth = 0
                    }
                }
            }
        }
        return strings
    }

    /** The styles' indexes (`s` of a cell) whose number format is a date's. */
    private fun readDateStyles(xml: XmlEvents): Set<Int> {
        val custom = HashMap<Int, String>()
        val formatIds = ArrayList<Int>()
        var seenXfs = false
        var xfsDepth = 0
        while (true) {
            val event = xml.next()
            if (event == XMLStreamConstants.END_DOCUMENT) break
            if (event == XMLStreamConstants.START_ELEMENT) {
                when (xml.reader.localName) {
                    "numFmt" -> custom[xml.attribute("numFmtId")?.toIntOrNull() ?: 0] = xml.attribute("formatCode") ?: ""
                    "cellXfs" ->
                        if (!seenXfs) {
                            seenXfs = true
                            xfsDepth = xml.depth
                        }
                    "xf" -> if (xfsDepth > 0 && xml.depth == xfsDepth + 1) formatIds.add(xml.attribute("numFmtId")?.toIntOrNull() ?: 0)
                }
            } else if (event == XMLStreamConstants.END_ELEMENT && xml.depth == xfsDepth) {
                xfsDepth = 0
            }
        }
        val dates = HashSet<Int>()
        formatIds.forEachIndexed { index, id ->
            val code = custom[id]
            if (if (code != null) isDateFormat(code) else id in BUILT_IN_DATES) dates.add(index)
        }
        return dates
    }

    // ---- the sheet -------------------------------------------------------------------------------------------------------------

    /**
     * Reads `row` elements and their `c` children as the sheet streams. Memory is the rows kept, never the document: every row element
     * counts against `maxRows`, every `c` against `maxCells`, every element against `maxElements`, and the part stops at the first
     * one over, with its reason. A row with no cell is not kept (as `readXlsx`).
     */
    private fun readRows(
        xml: XmlEvents,
        shared: List<String>,
        dates: Set<Int>,
        date1904: Boolean,
        limits: XlsxLimits,
    ): List<List<XlsxCellValue>> {
        val reader = xml.reader
        val rows = ArrayList<List<XlsxCellValue>>()
        var rowElements = 0
        var cellCount = 0
        var rowDepth = 0
        var rowNumber = 0
        var cells: ArrayList<XlsxCellValue>? = null
        var cellDepth = 0
        var column = 0
        var type = ""
        var style = 0
        var hasFormula = false
        var value: StringBuilder? = null
        var valueDepth = 0
        var inline: StringBuilder? = null
        var inlineDepth = 0
        var textDepth = 0
        while (true) {
            val event = xml.next()
            if (event == XMLStreamConstants.END_DOCUMENT) break
            when (event) {
                XMLStreamConstants.START_ELEMENT -> {
                    val name = reader.localName
                    val depth = xml.depth
                    if (rowDepth == 0) {
                        if (name == "row") {
                            if (++rowElements > limits.maxRows) throw XlsxRefused(XlsxRefused.Reason.TOO_MANY_ROWS)
                            val number = if (xml.hasAttribute("r")) xml.attribute("r")?.toIntOrNull() else rows.size + 1
                            if (number == null || number < 1) throw XlsxRefused(XlsxRefused.Reason.MALFORMED)
                            rowDepth = depth
                            rowNumber = number
                            cells = null
                        }
                    } else if (cellDepth == 0) {
                        if (depth == rowDepth + 1 && name == "c") {
                            var current = cells
                            if (current == null) {
                                if (rowNumber > limits.maxRows) throw XlsxRefused(XlsxRefused.Reason.TOO_MANY_ROWS)
                                while (rows.size < rowNumber - 1) rows.add(emptyList())
                                current = ArrayList()
                                cells = current
                            }
                            if (++cellCount > limits.maxCells) throw XlsxRefused(XlsxRefused.Reason.TOO_MANY_CELLS)
                            column = if (xml.hasAttribute("r")) columnOf(xml.attribute("r") ?: "") else current.size
                            if (column < 0) throw XlsxRefused(XlsxRefused.Reason.MALFORMED)
                            if (column >= limits.maxColumns) throw XlsxRefused(XlsxRefused.Reason.TOO_MANY_COLUMNS)
                            while (current.size < column) current.add(XlsxCellValue.Empty)
                            type = (xml.attribute("t") ?: "").ifEmpty { "n" }
                            style = xml.attribute("s")?.toIntOrNull() ?: 0
                            hasFormula = false
                            value = null
                            inline = null
                            cellDepth = depth
                        }
                    } else if (depth == cellDepth + 1) {
                        when (name) {
                            "f" -> hasFormula = true
                            "v" ->
                                if (value == null) {
                                    value = StringBuilder()
                                    valueDepth = depth
                                }
                            "is" ->
                                if (inline == null) {
                                    inline = StringBuilder()
                                    inlineDepth = depth
                                }
                        }
                    } else if (inlineDepth > 0 && textDepth == 0 && name == "t" && xml.parentName() != "rPh") {
                        textDepth = depth
                    }
                }
                XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE -> {
                    if (valueDepth > 0) {
                        value?.append(reader.text)
                    } else if (textDepth > 0) {
                        inline?.append(reader.text)
                    }
                }
                XMLStreamConstants.END_ELEMENT -> {
                    val depth = xml.depth
                    if (depth == valueDepth) valueDepth = 0
                    if (depth == textDepth) textDepth = 0
                    if (depth == inlineDepth) inlineDepth = 0
                    if (cellDepth != 0 && depth == cellDepth) {
                        if (limits.valuesOnly && hasFormula) throw XlsxRefused(XlsxRefused.Reason.FORMULA)
                        val cell =
                            if (limits.flagSpecial && hasFormula) {
                                XlsxCellValue.Formula
                            } else if (limits.flagSpecial && type == "e") {
                                XlsxCellValue.ErrorCell
                            } else {
                                cellValue(
                                    type,
                                    value?.toString() ?: "",
                                    inline?.toString(),
                                    style,
                                    shared,
                                    dates,
                                    date1904,
                                    limits.valuesOnly,
                                )
                            }
                        val current = cells!!
                        if (column < current.size) current[column] = cell else current.add(cell)
                        cellDepth = 0
                        value = null
                        inline = null
                    } else if (rowDepth != 0 && depth == rowDepth) {
                        cells?.let { if (rowNumber <= rows.size) rows[rowNumber - 1] = it else rows.add(it) }
                        rowDepth = 0
                        cells = null
                    }
                }
            }
        }
        return rows
    }

    private fun cellValue(
        type: String,
        value: String,
        inline: String?,
        style: Int,
        shared: List<String>,
        dates: Set<Int>,
        date1904: Boolean,
        valuesOnly: Boolean,
    ): XlsxCellValue =
        when (type) {
            "s" -> XlsxCellValue.Text(value.trim().toIntOrNull()?.let { shared.getOrNull(it) } ?: "")
            "inlineStr" -> XlsxCellValue.Text(inline ?: "")
            "str" -> XlsxCellValue.Text(value)
            "e" -> if (valuesOnly) throw XlsxRefused(XlsxRefused.Reason.ERROR_CELL) else XlsxCellValue.Text(value)
            "b" -> XlsxCellValue.Bool(value == "1")
            else -> {
                if (value == "") {
                    XlsxCellValue.Empty
                } else {
                    val date = if (style in dates) serialToDate(value, date1904) else null
                    if (date !=
                        null
                    ) {
                        XlsxCellValue.Date(date)
                    } else {
                        plainDecimal(value)?.let { XlsxCellValue.Number(it) }
                            ?: XlsxCellValue.Text(value)
                    }
                }
            }
        }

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

    private fun zipEntries(
        bytes: ByteArray,
        limits: XlsxLimits,
    ): Map<String, ZipPart> {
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
        if (count > limits.maxEntries) throw XlsxRefused(XlsxRefused.Reason.TOO_MANY_ENTRIES)
        val entries = HashMap<String, ZipPart>()
        var declared = 0L
        var packed = 0L
        var cursor = directory.toInt()
        repeat(count) {
            if (cursor + 46 > bytes.size || u32(cursor) != CENTRAL) throw XlsxRefused(XlsxRefused.Reason.NOT_XLSX)
            val nameLength = u16(cursor + 28)
            val extraLength = u16(cursor + 30)
            val commentLength = u16(cursor + 32)
            if (cursor + 46 + nameLength > bytes.size) throw XlsxRefused(XlsxRefused.Reason.NOT_XLSX)
            val name = String(bytes, cursor + 46, nameLength, Charsets.UTF_8)
            val part = ZipPart(name, u16(cursor + 10), u16(cursor + 8), u32(cursor + 20), u32(cursor + 24), u32(cursor + 42))
            entries[name] = part
            // A size of 0xffffffff is the ZIP64 marker, refused when the part is opened.
            if (part.size == ZIP32_MAX || part.compressedSize == ZIP32_MAX) {
                cursor += 46 + nameLength + extraLength + commentLength
                return@repeat
            }
            if (part.size > XlsxLimits.RATIO_FLOOR && part.size > part.compressedSize * limits.maxRatio) {
                throw XlsxRefused(XlsxRefused.Reason.BAD_RATIO)
            }
            declared += part.size
            packed += part.compressedSize
            cursor += 46 + nameLength + extraLength + commentLength
        }
        if (declared > XlsxLimits.RATIO_FLOOR && declared > packed * limits.maxRatio) throw XlsxRefused(XlsxRefused.Reason.BAD_RATIO)
        return entries
    }

    /**
     * The inflated bytes of one part as a stream; [budget] holds what the workbook may still inflate to and is lowered as the part is
     * read, so the part is never held whole.
     */
    private fun partStream(
        bytes: ByteArray,
        part: ZipPart,
        budget: Budget,
    ): PartStream {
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
        return when (part.method) {
            0 -> PartStream(bytes, start.toInt(), part.compressedSize.toInt(), false, budget)
            8 -> PartStream(bytes, start.toInt(), part.compressedSize.toInt(), true, budget)
            else -> throw XlsxRefused(XlsxRefused.Reason.METHOD)
        }
    }

    /**
     * One part's bytes, stored or inflated chunk by chunk as the parser asks, each chunk taken from the shared budget: past it the
     * read stops with `TOO_LARGE` whatever the part declared (a ZIP bomb lies about its size), a damaged stream with `NOT_XLSX`. A refusal
     * is kept in [refusal] so that a parser which wraps what a stream throws cannot turn it into `MALFORMED`.
     */
    private class PartStream(
        private val bytes: ByteArray,
        start: Int,
        length: Int,
        deflated: Boolean,
        private val budget: Budget,
    ) : InputStream() {
        private val inflater = if (deflated) Inflater(true).also { it.setInput(bytes, start, length) } else null
        private var position = start
        private val end = start + length

        var refusal: XlsxRefused? = null
            private set

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 0xff
        }

        override fun read(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            if (len == 0) return 0
            try {
                return if (inflater == null) copy(b, off, len) else inflate(inflater, b, off, len)
            } catch (e: XlsxRefused) {
                refusal = e
                throw e
            }
        }

        private fun copy(
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            val n = minOf(len, end - position)
            if (n <= 0) return -1
            System.arraycopy(bytes, position, b, off, n)
            position += n
            return charge(n)
        }

        private fun inflate(
            inflater: Inflater,
            b: ByteArray,
            off: Int,
            len: Int,
        ): Int {
            while (true) {
                val read =
                    try {
                        inflater.inflate(b, off, len)
                    } catch (_: DataFormatException) {
                        throw XlsxRefused(XlsxRefused.Reason.NOT_XLSX)
                    }
                if (read > 0) return charge(read)
                if (inflater.finished()) return -1
                if (inflater.needsInput() || inflater.needsDictionary()) throw XlsxRefused(XlsxRefused.Reason.NOT_XLSX)
            }
        }

        private fun charge(n: Int): Int {
            budget.left -= n
            if (budget.left < 0) throw XlsxRefused(XlsxRefused.Reason.TOO_LARGE)
            return n
        }

        override fun close() {
            inflater?.end()
        }
    }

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

    /**
     * The StAX factory: no document type, no external entity, no external access (the JDK's StAX has no secure-processing property; DTDs are off and entities are replaced by the five predefined ones only). A part is read event by event
     * from its stream, so memory is the current element and the rows kept, whatever the part is made of.
     */
    private fun inputFactory(): XMLInputFactory {
        val factory = XMLInputFactory.newFactory()
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, false)
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
        factory.setProperty(XMLInputFactory.IS_REPLACING_ENTITY_REFERENCES, true)
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, true)
        factory.setProperty(XMLInputFactory.IS_COALESCING, false)
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "")
        factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "")
        return factory
    }

    /**
     * The events of one XML part, with the refusals that belong to the reading: a document type or an entity declaration is `DOCTYPE`
     * (sniffed in the first bytes, and by the parser's own DTD event), text that does not parse is `MALFORMED`, the budget and a damaged
     * stream are the stream's, and the part's start elements are counted against [maxElements] (`TOO_MANY_ELEMENTS`, also past
     * [MAX_DEPTH] levels deep) as each one is read. [depth] is that of the current element (a start's own, an end's own).
     */
    private class XmlEvents(
        factory: XMLInputFactory,
        private val stream: PartStream,
        private val maxElements: Int,
    ) : AutoCloseable {
        val reader: XMLStreamReader
        var depth = 0
            private set
        var started = false
            private set
        private var elements = 0
        private var closing = false
        private val names = ArrayList<String>()

        init {
            try {
                val buffered = BufferedInputStream(stream, SNIFF * 2)
                buffered.mark(SNIFF)
                val head = buffered.readNBytes(SNIFF)
                buffered.reset()
                if (DOCTYPE.containsMatchIn(String(head, Charsets.ISO_8859_1))) throw XlsxRefused(XlsxRefused.Reason.DOCTYPE)
                reader = factory.createXMLStreamReader(buffered)
            } catch (e: XMLStreamException) {
                stream.close()
                throw stream.refusal ?: XlsxRefused(XlsxRefused.Reason.MALFORMED)
            } catch (e: XlsxRefused) {
                stream.close()
                throw e
            }
        }

        /** The next event's type (`END_DOCUMENT` last). */
        fun next(): Int {
            if (closing) {
                names.removeAt(names.size - 1)
                depth--
                closing = false
            }
            try {
                if (!reader.hasNext()) return XMLStreamConstants.END_DOCUMENT
                val event = reader.next()
                started = event == XMLStreamConstants.START_ELEMENT
                when (event) {
                    XMLStreamConstants.DTD -> throw XlsxRefused(XlsxRefused.Reason.DOCTYPE)
                    XMLStreamConstants.START_ELEMENT -> {
                        if (++elements > maxElements) throw XlsxRefused(XlsxRefused.Reason.TOO_MANY_ELEMENTS)
                        if (++depth > MAX_DEPTH) throw XlsxRefused(XlsxRefused.Reason.TOO_MANY_ELEMENTS)
                        names.add(reader.localName)
                    }
                    XMLStreamConstants.END_ELEMENT -> closing = true
                }
                return event
            } catch (e: XMLStreamException) {
                throw stream.refusal ?: XlsxRefused(XlsxRefused.Reason.MALFORMED)
            }
        }

        /** The local name of the current start element's parent. */
        fun parentName(): String = if (names.size >= 2) names[names.size - 2] else ""

        /** The current start element's attribute with no prefix, null when it has none. */
        fun attribute(name: String): String? {
            for (i in 0 until reader.attributeCount) {
                if (reader.getAttributePrefix(i).isNullOrEmpty() &&
                    reader.getAttributeLocalName(i) == name
                ) {
                    return reader.getAttributeValue(i)
                }
            }
            return null
        }

        fun hasAttribute(name: String): Boolean = attribute(name) != null

        /** The relationship id of a `sheet` (`r:id`): in the relationships namespace, else any `r:` prefix; empty when it has none. */
        fun relationId(): String {
            for (i in 0 until reader.attributeCount) {
                if (reader.getAttributeLocalName(i) == "id" &&
                    (reader.getAttributeNamespace(i) == REL_NS || reader.getAttributePrefix(i) == "r")
                ) {
                    return reader.getAttributeValue(i)
                }
            }
            return ""
        }

        override fun close() {
            try {
                reader.close()
            } catch (_: XMLStreamException) {
                // nothing left to release
            }
            stream.close()
        }
    }

    // ---- constants -------------------------------------------------------------------------------------------------------------

    private const val REL_NS = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private const val PLACES = 9

    /** How many bytes at the head of a part are looked at for a document type, and how deep the elements may nest. */
    private const val SNIFF = 4096
    private const val MAX_DEPTH = 64
    private const val EOCD = 0x06054b50L
    private const val CENTRAL = 0x02014b50L
    private const val LOCAL = 0x04034b50L
    private const val ZIP32_MAX = 0xffffffffL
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
