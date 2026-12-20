package com.bbacore.payroll.prl

import java.text.Normalizer

/**
 * BR-PRL-079: the note that returns a request for correction or closes it "No autorizada" says why. Refused when, trimmed, it is
 * shorter than 3 characters or is only one of the stock phrases below, with case, accents and final punctuation ignored.
 */
internal object DecisionNotes {
    const val MAX = 300
    private const val MIN = 3

    private val STOCK =
        setOf(
            "no",
            "no procede",
            "no autorizado",
            "no autorizada",
            "no autorizado/a",
            "rechazado",
            "rechazada",
            "rechazado/a",
            "devuelto",
            "devuelta",
            "devuelto/a",
            "denegado",
            "denegada",
            "denegado/a",
            "se nego",
            "sin motivo",
            "no aplica",
            "ninguno",
            "ninguna",
            "ninguno/a",
            "n/a",
            "pendiente",
            "sin observacion",
        )

    fun isValid(note: String): Boolean {
        val trimmed = note.trim()
        return trimmed.length >= MIN && normalised(trimmed) !in STOCK
    }

    private fun normalised(text: String): String =
        Normalizer
            .normalize(text.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trimEnd('.', ',', ';', ':', '!', '?', ' ')
}
