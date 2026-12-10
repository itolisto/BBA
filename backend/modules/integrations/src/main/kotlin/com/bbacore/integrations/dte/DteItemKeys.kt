package com.bbacore.integrations.dte

import java.text.Normalizer
import java.util.Locale

/**
 * BR-INT-010: the one normalisation of an equivalence's key, used by the save (UC-INT-012), the lookup of a row's lines
 * (UC-INT-011) and the list's search (UC-INT-013): accents removed (a letter's combining marks dropped, so `Ñ` is `N`), upper case,
 * every run of characters other than letters and digits one space, trimmed. "Aceite vegetal 1 lt." and "ACEITE VEGETAL 1 LT" are
 * one key.
 */
internal object DteItemKeys {
    const val DESCRIPTION_KEY_LENGTH = 200
    const val UNIT_KEY_LENGTH = 40
    const val GOOD = "B"

    private val marks = Regex("\\p{M}+")
    private val separators = Regex("[^\\p{L}\\p{N}]+")

    fun key(text: String): String =
        Normalizer
            .normalize(text, Normalizer.Form.NFD)
            .replace(marks, "")
            .uppercase(Locale.ROOT)
            .replace(separators, " ")
            .trim()

    /** A line's key under its issuer, or null when its description's key is empty or either key is too long to have been saved. */
    fun lineKey(
        description: String,
        unit: String,
    ): Pair<String, String>? {
        val descriptionKey = key(description)
        val unitKey = key(unit)
        return if (descriptionKey.isEmpty() || descriptionKey.length > DESCRIPTION_KEY_LENGTH || unitKey.length > UNIT_KEY_LENGTH) {
            null
        } else {
            descriptionKey to unitKey
        }
    }
}
