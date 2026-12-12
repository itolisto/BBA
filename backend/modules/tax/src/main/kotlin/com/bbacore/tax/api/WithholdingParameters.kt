package com.bbacore.tax.api

import java.time.LocalDate

/**
 * The dated parameters of the ISR a company withholds from its suppliers (ADR-0012: lists in code, newest last, no table yet;
 * slice 14a). First caller `purchasing` (UC-PAY-008, UC-PAY-009). Each value keeps its status: the scale is provisional (c-48 a,
 * the accountant has not signed it) and the due date rests on the accountant's unanswered a-62.
 */
interface WithholdingParameters {
    /**
     * BR-TAX-009: the ISR suggested on an invoice whose base (the amount without IVA, cents) is [base], at [date], per invoice: 0
     * below a base of Q2,500.00 (exactly Q2,500.00 is withheld), else 5 % of the base up to Q30,000.00 plus 7 % of the part above,
     * rounded half up to the cent. 0 before the first row on record (2026-01-01) and for a base of 0 or less.
     */
    fun isrSuggested(
        base: Long,
        date: LocalDate,
    ): Long

    /**
     * BR-TAX-025 (Draft, provisional on a-62): the day the ISR withheld on [withholdingDate] is due, the tenth business day of the
     * following month ([LegalCalendar.businessDay]). It only warns; nothing is blocked by it.
     */
    fun isrDueDate(withholdingDate: LocalDate): LocalDate

    /**
     * BR-TAX-011, BR-SAL-035 (slice 14f, provisional on a-39 a): the IVA a withholding agent is suggested to withhold from a sale of
     * [total] cents with [vat] cents of IVA, dated [date]: 15 % of the IVA, rounded half up to the cent, when the total is at least
     * Q2,500.00, else 0; 0 before the first row on record (2026-01-01). The suggestion is editable: the receipt takes any amount
     * from 1 cent to the sale's IVA. Also the 15 % a card settlement suggests on the IVA inside its gross (BR-TRE-014, c-50 a), through
     * [vatWithholdingRateBp].
     */
    fun vatWithholdingSuggested(
        total: Long,
        vat: Long,
        date: LocalDate,
    ): Long

    /** BR-TAX-011 (provisional on a-39 a): the rate of the IVA withheld by an agent in force at [date], in basis points; 0 before it. */
    fun vatWithholdingRateBp(date: LocalDate): Long
}
