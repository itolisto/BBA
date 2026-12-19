package com.bbacore.kernel

/**
 * The text search that ignores case and the Spanish accents (V338's `norm18`; BR-JRN-024). The database has no accent-folding
 * collation or `unaccent` extension, so the column is folded in SQL with `translate(lower(...))` and the search text with [fold],
 * which map the same seven letters.
 */
object TextFold {
    private const val ACCENTED = "áéíóúüñ"
    private const val PLAIN = "aeiouun"

    /** [text] in lower case without the Spanish accents. */
    fun fold(text: String): String =
        text
            .lowercase()
            .map { c -> ACCENTED.indexOf(c).let { if (it >= 0) PLAIN[it] else c } }
            .joinToString("")

    /** The SQL that folds [column] the way [fold] folds a text. */
    fun sql(column: String): String = "translate(lower($column), '$ACCENTED', '$PLAIN')"

    /** The `LIKE ... ESCAPE '\'` pattern that finds [text], folded, anywhere in a folded column: `%` and `_` stay text. */
    fun contains(text: String): String =
        "%" +
            fold(text)
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_") + "%"
}
