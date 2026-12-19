package com.bbacore.integrations.sal

import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * A workbook of the store-credit endpoints (UC-SAL-054, UC-SAL-059) read back: the entries of the zip in order, the sheet's name and its
 * cells. The entries are stored, never compressed, so the JDK's `ZipInputStream` is all it takes.
 */
internal class StoreCreditWorkbook(
    bytes: ByteArray,
) {
    /** One cell: [text] for an inline string, [number] (as written) for a number; [style] is the cell's `s` attribute. */
    data class Cell(
        val text: String?,
        val number: String?,
        val style: String?,
    )

    val entries: List<String>
    private val files: Map<String, String>

    init {
        val found = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                found[entry.name] = String(zip.readAllBytes(), Charsets.UTF_8)
            }
        }
        files = found
        entries = found.keys.toList()
    }

    /** The sheet's XML as written. */
    val sheetXml: String get() = files.getValue("xl/worksheets/sheet1.xml")

    val sheetName: String
        get() = NAME.find(files.getValue("xl/workbook.xml"))!!.groupValues[1]

    /** Every cell by its reference (`B9`). */
    val cells: Map<String, Cell> by lazy {
        CELL
            .findAll(sheetXml)
            .associate { m ->
                val inline = INLINE.find(m.groupValues[4])
                val value = VALUE.find(m.groupValues[4])
                m.groupValues[1] to
                    Cell(
                        text = inline?.groupValues?.get(1)?.let(::unescape),
                        number = if (m.groupValues[3].isEmpty()) value?.groupValues?.get(1) else null,
                        style = m.groupValues[2].ifEmpty { null },
                    )
            }
    }

    fun text(reference: String): String? = cells[reference]?.text

    fun number(reference: String): String? = cells[reference]?.number

    /** The row numbers that hold a cell, in order. */
    fun rows(): List<Int> =
        cells.keys
            .map { it.dropWhile { ch -> ch.isLetter() }.toInt() }
            .distinct()
            .sorted()

    /** No cell of the sheet is a formula. */
    fun hasFormula(): Boolean = Regex("<f[ >/]").containsMatchIn(sheetXml)

    private fun unescape(text: String) =
        text
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&amp;", "&")

    private companion object {
        val NAME = Regex("""<sheet name="([^"]*)"""")
        val CELL = Regex("""<c r="([A-Z]+[0-9]+)"(?: s="([0-9]+)")?(?: t="(inlineStr)")?>(.*?)</c>""")
        val INLINE = Regex("""<is><t xml:space="preserve">(.*?)</t></is>""", RegexOption.DOT_MATCHES_ALL)
        val VALUE = Regex("""<v>(.*?)</v>""")
    }
}
