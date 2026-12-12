package com.bbacore.tax.rates

import com.bbacore.tax.api.LegalCalendar
import com.bbacore.tax.api.WithholdingParameters
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.YearMonth

/**
 * [WithholdingParameters] as a dated list in code, newest last, as [DatedSalesParameters] (ADR-0012: no table until the legal
 * parameters have a store). The scale is the user's c-48 a (2026-12-07), provisional until the accountant signs it.
 */
@Component
internal class DatedWithholdingParameters(
    private val calendar: LegalCalendar,
) : WithholdingParameters {
    override fun isrSuggested(
        base: Long,
        date: LocalDate,
    ): Long {
        val scale = ISR_SCALES.lastOrNull { !date.isBefore(it.from) } ?: return 0L
        if (base <= 0L || base < scale.minimumBase) return 0L
        val low = minOf(base, scale.bandLimit)
        val high = maxOf(0L, base - scale.bandLimit)
        // Cents: base x basis points / 10 000, half up, on the two parts together (at most Q500 billion, which fits a Long).
        val numerator = low * scale.lowBp + high * scale.highBp
        return (numerator + HALF_BASIS) / BASIS
    }

    override fun isrDueDate(withholdingDate: LocalDate): LocalDate =
        calendar.businessDay(ISR_DUE_BUSINESS_DAY, YearMonth.from(withholdingDate).plusMonths(1))

    override fun vatWithholdingSuggested(
        total: Long,
        vat: Long,
        date: LocalDate,
    ): Long {
        val row = VAT_WITHHOLDINGS.lastOrNull { !date.isBefore(it.from) } ?: return 0L
        if (vat <= 0L || total < row.minimumTotal) return 0L
        return (vat * row.rateBp + HALF_BASIS) / BASIS
    }

    override fun vatWithholdingRateBp(date: LocalDate): Long = VAT_WITHHOLDINGS.lastOrNull { !date.isBefore(it.from) }?.rateBp ?: 0L

    /** One row of the IVA agents' suggestion in force from [from]: [rateBp] of the IVA from a sale's total of [minimumTotal]. */
    private data class VatWithholding(
        val from: LocalDate,
        val minimumTotal: Long,
        val rateBp: Long,
    )

    /** One row of the scale in force from [from]: nothing below [minimumBase]; [lowBp] up to [bandLimit], [highBp] above it. */
    private data class IsrScale(
        val from: LocalDate,
        val minimumBase: Long,
        val bandLimit: Long,
        val lowBp: Long,
        val highBp: Long,
    )

    private companion object {
        const val BASIS = 10_000L
        const val HALF_BASIS = 5_000L

        /** BR-TAX-025: the tenth business day. Draft, provisional on a-62. */
        const val ISR_DUE_BUSINESS_DAY = 10

        /**
         * BR-TAX-011, a-39 a (provisional): 15 % of the IVA from a total of Q2,500.00 (V231's `vatCandidates122`), from 2026-01-01. The
         * rate is also the ceiling of a receipt's withholding (BR-SAL-035), written in the database's `sale_receipts_hold`
         * (`V20261212005400`): a new row here restates that function in the same change.
         */
        val VAT_WITHHOLDINGS: List<VatWithholding> = listOf(VatWithholding(LocalDate.of(2026, 1, 1), 250_000L, 1_500L))

        /** BR-TAX-009, c-48 a (provisional): Q2,500.00 minimum, 5 % up to Q30,000.00, 7 % above, from 2026-01-01. */
        val ISR_SCALES: List<IsrScale> = listOf(IsrScale(LocalDate.of(2026, 1, 1), 250_000L, 3_000_000L, 500L, 700L))
    }
}
