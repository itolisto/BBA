package com.bbacore.ledger.api

import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/**
 * The company's stored exchange rates (BR-INT-003, slice 16a): the one way another module reads a rate. Called in the caller's
 * transaction, bound to its company. First callers: slices 16b (a foreign supplier's invoice in USD) and 16c (the DUCA's date).
 */
interface ExchangeRates {
    /**
     * The rate of [currency] for a document dated [date]: the one stored for that date, or else the last one stored for one of the
     * [FALLBACK_DAYS] days before it (a non-business date, when Banguat publishes none); never a later one, never an older one. Null
     * when there is none: the caller refuses the document. The answer's [ExchangeRate.rateDate] is the date of the rate used.
     */
    fun on(
        date: LocalDate,
        currency: String = USD,
    ): ExchangeRate?

    /**
     * [on], the rate row locked `FOR SHARE`: the caller converts a document at it and keeps it live until its commit, so the void
     * of that rate (UC-INT-018) waits for the document or finds it (BR-INT-014). Takes the caller's transaction.
     */
    fun share(
        date: LocalDate,
        currency: String,
    ): ExchangeRate?

    companion object {
        const val USD = "USD"

        /** BR-INT-003: how far back a document's date may take a rate (Semana Santa's longest gap is 4 days). */
        const val FALLBACK_DAYS = 7L
    }
}

/** A stored rate: quetzales per unit of [currency], at most 6 places, as stored (ADR-0005); [source] `BANGUAT` or `MANUAL`. */
data class ExchangeRate(
    val id: UUID,
    val currency: String,
    val rateDate: LocalDate,
    val rate: BigDecimal,
    val source: String,
)

/**
 * What an upper module has converted at a rate (BR-INT-014, slice 16b): implemented by `purchasing` (the foreign supplier invoices
 * that cite the rate, and from slice 16c the import files). Asked by the void of a rate with the rate's row locked `FOR UPDATE`.
 */
interface ExchangeRateHolds {
    /** The kind of the first live document that converted at [rateId] (for example `SUPPLIER_INVOICE`), null when none. */
    fun usedBy(rateId: UUID): String?
}
