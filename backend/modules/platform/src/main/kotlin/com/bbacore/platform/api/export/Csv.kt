package com.bbacore.platform.api.export

import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import java.nio.charset.StandardCharsets

/**
 * A CSV file for a person's spreadsheet (UseCase-FIN.md, "Common to every report"): UTF-8 with a byte order mark so Excel reads the
 * accents, comma-separated, CRLF line ends, every text cell quoted. A text cell that starts with `=`, `+`, `-` or `@` (also after
 * leading blanks), or with a tab or a line break, gets an apostrophe in front, so a spreadsheet never runs it as a formula. Amounts go through [money]: exact decimal text made from the
 * integer cents, never a float, and not prefixed (a negative amount starts with `-` and is a number).
 */
class Csv {
    private val text = StringBuilder()

    /** One row. A [Cell] is written as it is; anything else is text, neutralised and quoted; null is an empty cell. */
    fun row(vararg cells: Any?): Csv {
        text.append(cells.joinToString(",") { cell -> render(cell) }).append("\r\n")
        return this
    }

    private fun render(cell: Any?): String =
        when (cell) {
            null -> ""
            is Cell -> cell.text
            is Number -> cell.toString()
            else -> text(cell.toString())
        }

    fun toBytes(): ByteArray = BOM + text.toString().toByteArray(StandardCharsets.UTF_8)

    /** The file as a download named [fileName]. */
    fun toResponse(fileName: String): ResponseEntity<ByteArray> =
        ResponseEntity
            .ok()
            .contentType(MEDIA_TYPE)
            .header(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition
                    .attachment()
                    .filename(fileName)
                    .build()
                    .toString(),
            ).body(toBytes())

    /** A cell already in its final form (a number). */
    class Cell internal constructor(
        val text: String,
    )

    companion object {
        const val MEDIA_TYPE_VALUE = "text/csv"
        val MEDIA_TYPE: MediaType = MediaType("text", "csv", StandardCharsets.UTF_8)
        private val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        private const val FORMULA_STARTS = "=+-@"

        /**
         * One text cell in its final form: quoted, its quotes doubled, with an apostrophe in front when a spreadsheet could read it as a
         * formula ([startsFormula]). The one place that does it: the reports' CSV and the company's export both go through it.
         */
        fun text(value: String): String {
            val safe = if (startsFormula(value)) "'$value" else value
            return "\"" + safe.replace("\"", "\"\"") + "\""
        }

        /**
         * Whether a spreadsheet could read [value] as a formula: its first character after any leading blanks is one of
         * `= + - @`, or it starts with a tab, a carriage return or a line feed, which some programs strip before deciding.
         */
        internal fun startsFormula(value: String): Boolean {
            if (value.isEmpty()) return false
            if (value[0] == '\t' || value[0] == '\r' || value[0] == '\n') return true
            val first = value.firstOrNull { !it.isWhitespace() } ?: return false
            return first in FORMULA_STARTS
        }

        private const val CENTS = 100

        /** Integer cents as `1234.56` or `-0.05`: integer arithmetic only (ADR-0005). */
        fun money(cents: Long): Cell {
            val absolute = Math.abs(cents)
            val sign = if (cents < 0) "-" else ""
            return Cell("$sign${absolute / CENTS}.${(absolute % CENTS).toString().padStart(2, '0')}")
        }

        private const val THOUSANDTHS = 1000

        /** Integer thousandths as `12.500` or `-0.250`: integer arithmetic only (ADR-0005). */
        fun quantity(thousandths: Long): Cell {
            val absolute = Math.abs(thousandths)
            val sign = if (thousandths < 0) "-" else ""
            return Cell("$sign${absolute / THOUSANDTHS}.${(absolute % THOUSANDTHS).toString().padStart(3, '0')}")
        }
    }
}
