package com.bbacore.tax.api

import java.time.LocalDate

/**
 * BR-TAX-026 (Draft, provisional on N-9): the taxes a company pays to SAT besides the ISR it withholds from its suppliers, each with
 * the system role whose account its payment debits (ADR-0012: a dated list in code, newest last, no table yet; slice 14h). First
 * caller `purchasing` (UC-PAY-020, UC-PAY-026). `tax` does not know the ledger, so a role is its name (`ledger`'s `SystemRole`).
 */
interface TaxPaymentTypes {
    /** The types in force on [date], in the order the list shows them; empty before the first one on record (2026-01-01). */
    fun on(date: LocalDate): List<TaxPaymentType>

    /** Every type on record, whatever its date: a list filter's codes, and the roles the database's check must know. */
    fun all(): List<TaxPaymentType>

    /** The type [code] if it is in force on [date], else null. */
    fun find(
        code: String,
        date: LocalDate,
    ): TaxPaymentType? = on(date).firstOrNull { it.code == code }
}

/** A tax paid to SAT: its [code] (`IVA`, `ISR_PAGAR`...), the system [role] its payment debits, and the day it takes effect. */
data class TaxPaymentType(
    val code: String,
    val role: String,
    val from: LocalDate,
)
