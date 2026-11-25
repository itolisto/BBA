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
     * BR-SAL-001: the last day on which the DTE of a sale dated [saleDate] may be cancelled through the certifier, standing for the
     * due date of the sale month's IVA return. **A placeholder, not law (Draft):** the last day of the month after the sale's
     * month, until the accountant verifies it (`docs/domain/guatemala.md`, "Pending").
     */
    fun dteCancellationDeadline(saleDate: LocalDate): LocalDate

    /**
     * BR-SAL-008: how many days before today ([date]) a sale may be dated and still be certified. **A placeholder, not law
     * (Draft):** 5 days, until the certifier and the accountant verify it (ADR-0018).
     */
    fun dteEmissionBackDays(date: LocalDate): Int
}
