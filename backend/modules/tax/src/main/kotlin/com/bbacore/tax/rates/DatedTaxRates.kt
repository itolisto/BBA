package com.bbacore.tax.rates

import com.bbacore.tax.api.TaxRates
import org.springframework.stereotype.Component
import java.time.LocalDate

/**
 * BR-TAX-001: the IVA rates as a dated list in code, newest last, until the legal parameters of ADR-0012 have their own store
 * (answer c-14 pending: a list here fits either answer). The only row is the 12 % the SAT states (verified 2026-11-09); no
 * earlier start date can be cited, so the list starts on 2026-01-01 and a date before it has no rate (BR-PAY-009).
 */
@Component
internal class DatedTaxRates : TaxRates {
    override fun vatRateBp(date: LocalDate): Int? = VAT.lastOrNull { !date.isBefore(it.first) }?.second

    private companion object {
        val VAT: List<Pair<LocalDate, Int>> = listOf(LocalDate.of(2026, 1, 1) to 1200)
    }
}
