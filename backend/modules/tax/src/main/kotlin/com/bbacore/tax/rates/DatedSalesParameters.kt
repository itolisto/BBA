package com.bbacore.tax.rates

import com.bbacore.tax.api.SalesParameters
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/**
 * The parameters of [SalesParameters] as dated lists in code, newest last, as the IVA rates are ([DatedTaxRates]). Each value
 * keeps its status: the consumer-final limit is verified law; the cancellation deadline and the emission tolerance are Draft
 * placeholders (ADR-0018, `docs/domain/guatemala.md`, "Pending").
 */
@Component
internal class DatedSalesParameters : SalesParameters {
    override fun finalConsumerLimit(date: LocalDate): Long? = FINAL_CONSUMER_LIMIT.lastOrNull { !date.isBefore(it.first) }?.second

    override fun dteCancellationDeadline(saleDate: LocalDate): LocalDate =
        saleDate.plusMonths(CANCELLATION_MONTHS).with(TemporalAdjusters.lastDayOfMonth())

    override fun dteEmissionBackDays(date: LocalDate): Int = EMISSION_BACK_DAYS.lastOrNull { !date.isBefore(it.first) }?.second ?: 0

    private companion object {
        /** BR-TAX-004: Q2,500.00, VERIFIED (Reglamento IVA art. 30 num. 9; FEL validation 11). */
        val FINAL_CONSUMER_LIMIT: List<Pair<LocalDate, Long>> = listOf(LocalDate.of(2026, 1, 1) to 250_000L)

        /** BR-SAL-001: the month after the sale's month, to its last day. Draft, not law. */
        const val CANCELLATION_MONTHS = 1L

        /** BR-SAL-008: 5 days. Draft, not law. */
        val EMISSION_BACK_DAYS: List<Pair<LocalDate, Int>> = listOf(LocalDate.of(2026, 1, 1) to 5)
    }
}
