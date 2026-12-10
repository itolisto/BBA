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
}
