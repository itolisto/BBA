package com.bbacore.tax.rates

import com.bbacore.tax.api.SalesParameters
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.YearMonth

/**
 * The parameters of [SalesParameters] as dated lists in code, newest last, as the IVA rates are ([DatedTaxRates]). Each value
 * keeps its status: the consumer-final limit is verified law; the cancellation deadline and the emission tolerance are Draft
 * placeholders (ADR-0018, `docs/domain/guatemala.md`, "Pending").
 */
@Component
internal class DatedSalesParameters : SalesParameters {
    override fun finalConsumerLimit(date: LocalDate): Long? = FINAL_CONSUMER_LIMIT.lastOrNull { !date.isBefore(it.first) }?.second

    /** BR-SAL-001 (V344:R-76, R-76b): the end of the following month; the consumer final's sale, of its own. Draft, to the accountant. */
    override fun dteCancellationDeadline(
        saleDate: LocalDate,
        finalConsumer: Boolean,
    ): LocalDate = YearMonth.from(saleDate).plusMonths(if (finalConsumer) 0 else 1).atEndOfMonth()

    override fun dteEmissionBackDays(date: LocalDate): Int = EMISSION_BACK_DAYS.lastOrNull { !date.isBefore(it.first) }?.second ?: 0

    private companion object {
        /** BR-TAX-004: Q2,500.00, VERIFIED (Reglamento IVA art. 30 num. 9; FEL validation 11). */
        val FINAL_CONSUMER_LIMIT: List<Pair<LocalDate, Long>> = listOf(LocalDate.of(2026, 1, 1) to 250_000L)

        /** BR-SAL-008: 5 days. Draft, not law. */
        val EMISSION_BACK_DAYS: List<Pair<LocalDate, Int>> = listOf(LocalDate.of(2026, 1, 1) to 5)
    }
}
