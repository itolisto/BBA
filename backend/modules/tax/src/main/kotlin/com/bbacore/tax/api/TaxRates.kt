package com.bbacore.tax.api

import java.time.LocalDate

/**
 * The tax rates in force on a date (BR-TAX-001; the legal parameters of ADR-0012). The first caller is `purchasing`: the IVA of a
 * supplier invoice on its invoice date (BR-PAY-008).
 */
interface TaxRates {
    /** The IVA rate in force on [date], in basis points (1 200 is 12 %), or null before the first rate on record. */
    fun vatRateBp(date: LocalDate): Int?
}
