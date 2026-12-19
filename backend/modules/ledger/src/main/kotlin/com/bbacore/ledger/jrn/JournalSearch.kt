package com.bbacore.ledger.jrn

import java.time.DateTimeException
import java.time.LocalDate

/** The words of the register's search (UC-JRN-002 A1, BR-JRN-024): how the text splits and what a token reads as. */
internal object JournalSearch {
    /** More tokens than this are refused (`QUERY_PARAM_INVALID` on `q`): each is a condition on every entry of the range. */
    const val MAX_TOKENS = 8

    /** The most partners or users one token may name; a broader token is matched on the other fields only. */
    const val SET_LIMIT = 500

    private val QUETZAL = Regex("(?i)(?<![\\p{L}\\p{N}])q\\s*(?=\\d)")
    private val THOUSANDS = Regex("(?<=\\d),(?=\\d{3}(?!\\d))")
    private val AMOUNT = Regex("^(\\d{1,12})(?:\\.(\\d{1,2}))?$")
    private val DATE = Regex("^(\\d{2})/(\\d{2})/(\\d{4})$")

    /** The tokens of [text]: a `Q` before digits and the commas of thousands are dropped, the rest splits on spaces. */
    fun tokens(text: String): List<String> =
        text
            .replace(QUETZAL, "")
            .replace(THOUSANDS, "")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }

    /** The cents that [token] reads as (`1250`, `1250.5`, `1250.00`), or null. */
    fun amount(token: String): Long? =
        AMOUNT.matchEntire(token)?.let { match ->
            val whole = match.groupValues[1].toLong()
            val cents =
                match.groupValues[2]
                    .padEnd(2, '0')
                    .ifEmpty { "00" }
                    .toLong()
            whole * 100 + cents
        }

    /** The date that [token] reads as (`DD/MM/YYYY`), or null. */
    fun date(token: String): LocalDate? =
        DATE.matchEntire(token)?.let { match ->
            try {
                LocalDate.of(match.groupValues[3].toInt(), match.groupValues[2].toInt(), match.groupValues[1].toInt())
            } catch (_: DateTimeException) {
                null
            }
        }
}
