package com.bbacore.tax.api

import java.time.LocalDate

/**
 * One dated legal value (ADR-0012 as amended 2026-12-11; BR-PRL-038). [value] is in [unit]: `CENTS`, `BP` (basis points) or
 * `THOUSANDTHS`. [review] is `PENDIENTE` until the reviewer signs the row, then `FIRMADO` with [reviewedBy] and [reviewedOn]; a
 * pending row is still used and flagged. [validTo] null: open-ended.
 */
data class LegalParameter(
    val key: String,
    val validFrom: LocalDate,
    val validTo: LocalDate?,
    val value: Long,
    val unit: String,
    val ruleId: String,
    val citation: String,
    val review: String,
    val reviewedBy: String?,
    val reviewedOn: LocalDate?,
) {
    val pending: Boolean get() = review == PENDIENTE

    companion object {
        const val PENDIENTE = "PENDIENTE"
    }
}

/**
 * The legal parameters every company shares (`legal_parameter`, no tenant). It joins the caller's transaction when there is one.
 * A key with no row in force on a date answers null: the caller refuses, nothing is guessed (BR-PRL-038).
 */
interface LegalParameters {
    /** The row of [key] in force on [date]: the latest start on or before it, not ended before it. */
    fun find(
        key: String,
        date: LocalDate,
    ): LegalParameter?

    /** Every row in force on [date], by key. */
    fun inForce(date: LocalDate): List<LegalParameter>

    companion object {
        /** The keys payroll reads (the 20-21 list, "Legal parameters"): UC-PRL-002 lists the ones with no row in force. */
        val PAYROLL_KEYS: List<String> =
            listOf(
                "AGUINALDO_BONO14_EXENTO_PCT",
                "BONIFICACION_INCENTIVO_MES",
                "IGSS_LABORAL_BP",
                "IGSS_PATRONAL_BP",
                "INTECAP_BP",
                "IRTRA_BP",
                "ISR_ASALARIADO_CUOTA_FIJA2",
                "ISR_ASALARIADO_DEDUCCION_UNICA",
                "ISR_ASALARIADO_TASA1_BP",
                "ISR_ASALARIADO_TASA2_BP",
                "ISR_ASALARIADO_TRAMO1_LIMITE",
                "JORNADA_MAX_DIA_MILESIMAS",
                "RECARGO_DOBLE_BP",
                "RECARGO_EXTRA_BP",
                "SALARIO_MINIMO_CE1_AGRICOLA",
                "SALARIO_MINIMO_CE1_EXPORTADORA",
                "SALARIO_MINIMO_CE1_NO_AGRICOLA",
                "SALARIO_MINIMO_CE2_AGRICOLA",
                "SALARIO_MINIMO_CE2_EXPORTADORA",
                "SALARIO_MINIMO_CE2_NO_AGRICOLA",
            )

        /** The minimum wage's key of a work centre (`CE1`, `CE2`) and an activity (`NO_AGRICOLA`, `AGRICOLA`, `EXPORTADORA`). */
        fun minimumWageKey(
            workCentre: String,
            activity: String,
        ): String = "SALARIO_MINIMO_${workCentre}_$activity"
    }
}
