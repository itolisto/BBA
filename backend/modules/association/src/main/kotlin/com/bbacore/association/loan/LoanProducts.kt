package com.bbacore.association.loan

import java.time.LocalDate
import java.time.MonthDay

/**
 * BR-ASO-011: the four loan products. A code enum, not data: it changes only with a release. [min] and [max] are the term in months
 * of an instalment product (null for a single payment); [seasonMonths] and [defaultMaturity] belong to a single payment's disbursement
 * (V338 L40634, L40845, L41170-41174, L42438).
 */
internal enum class LoanProduct(
    val min: Int?,
    val max: Int?,
    val seasonMonths: List<Int>?,
    private val maturityMonthDay: MonthDay?,
) {
    FINANCIAMIENTO(13, 60, null, null),
    EXTRAFINANCIAMIENTO(1, 12, null, null),
    BONO14(null, null, listOf(1, 2, 3, 4, 5, 6, 12), MonthDay.of(7, 14)),
    AGUINALDO(null, null, listOf(7, 8, 9, 10, 11), MonthDay.of(12, 15)),
    ;

    val singlePayment: Boolean get() = min == null

    /** The methods the product takes: the four instalment ones, or the single payment. */
    val methods: List<LoanMethod> get() = if (singlePayment) listOf(LoanMethod.UNICO) else INSTALMENT_METHODS

    /** The day bases of a single payment, the default (365) first; null for an instalment product. */
    val dayBases: List<Int>? get() = if (singlePayment) listOf(365, 360) else null

    /** The default maturity as month and day; null for an instalment product. */
    val defaultMaturity: MonthDay? get() = maturityMonthDay

    /** Whether a disbursement in [month] (1-12) is in the season of a single payment; always true for an instalment product. */
    fun inSeason(month: Int): Boolean = seasonMonths?.contains(month) ?: true

    /**
     * The default maturity of a single payment disbursed on [disbursedOn]: the next occurrence of the product's day after the
     * disbursement (a Bono 14 disbursed in December matures on 14 July of the next year; an Aguinaldo on 15 December of the same).
     */
    fun maturityFor(disbursedOn: LocalDate): LocalDate {
        val monthDay = checkNotNull(maturityMonthDay) { "$this is repaid in instalments" }
        val sameYear = monthDay.atYear(disbursedOn.year)
        return if (sameYear.isAfter(disbursedOn)) sameYear else monthDay.atYear(disbursedOn.year + 1)
    }

    companion object {
        val INSTALMENT_METHODS = listOf(LoanMethod.ANTICIPADA, LoanMethod.VENCIDA, LoanMethod.CAPITAL_UNIFORME, LoanMethod.PLAN_VARIABLE)
    }
}

/** BR-ASO-012: the rate bands of a loan's amount, and the vehicle band. */
internal object LoanBands {
    const val UP_TO_100K = "HASTA_100K"
    const val MIDDLE = "TRAMO_100K_101K"
    const val OVER_101K = "MAYOR_101K"
    const val VEHICLE = "VEHICULO"

    /** Q100,000.00 in cents, the top of the first band. */
    private const val FIRST_LIMIT = 10_000_000L

    /** Q101,000.00 in cents, the top of the middle band. */
    private const val SECOND_LIMIT = 10_100_000L

    /** The band the [amount] (cents) falls in: up to Q100,000.00, up to Q101,000.00, above. */
    fun of(amount: Long): String =
        when {
            amount <= FIRST_LIMIT -> UP_TO_100K
            amount <= SECOND_LIMIT -> MIDDLE
            else -> OVER_101K
        }
}
