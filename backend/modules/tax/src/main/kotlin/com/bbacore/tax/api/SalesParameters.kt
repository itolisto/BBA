package com.bbacore.tax.api

import java.time.LocalDate

/**
 * The dated legal parameters of a sale invoice (ADR-0012, ADR-0018), each a list in code with its status until the legal parameters
 * have their own store. First caller `sales` (UC-SAL-002..004).
 */
interface SalesParameters {
    /**
     * BR-TAX-004 (verified law, AG 5-2013 art. 30 num. 9): a sale to the consumer final (`CF`) must total below this (cents) on
     * [date]; 250 000 from 2026-01-01. Null before the first value on record.
     */
    fun finalConsumerLimit(date: LocalDate): Long?

    /**
     * BR-SAL-001: the last day on which a sale dated [saleDate] may be voided, its DTE cancelled through the certifier: the last day
     * of the month following the sale's month, and for a sale to the consumer final ([finalConsumer]) the last day of the sale's own
     * month (V344:R-76, R-76b; conflicts #65, #68). **Not verified law (Draft):** the accountant confirms SAT's term
     * (`docs/domain/guatemala.md`, "Pending"). A sale note's deadline is another: the end of the note's own month (BR-SAL-043).
     */
    fun dteCancellationDeadline(
        saleDate: LocalDate,
        finalConsumer: Boolean,
    ): LocalDate

    /**
     * BR-SAL-008: how many days before today ([date]) a sale may be dated and still be certified. **A placeholder, not law
     * (Draft):** 5 days, until the certifier and the accountant verify it (ADR-0018).
     */
    fun dteEmissionBackDays(date: LocalDate): Int
}
