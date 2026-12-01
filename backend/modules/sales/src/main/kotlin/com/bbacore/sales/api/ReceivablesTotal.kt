package com.bbacore.sales.api

import java.time.LocalDate

/** Where a [ReceivablesAt] comes from: the stored balances (at today) or UC-SAL-006's aging (before today). */
enum class ReceivablesSource { STORED, AGING }

/** What the customers owe the company at a date, in cents, and where the figure comes from. */
data class ReceivablesAt(
    val amount: Long,
    val source: ReceivablesSource,
)

/**
 * What the customers owe the company at a date (slice 11a-2; UC-REP-003's "Cuentas por cobrar", `UseCase-REP.md`, "Entities"). One
 * home for UC-SAL-006's total: the caller does not copy its statement. In the caller's transaction (one snapshot with its other
 * figures); no permission check: the caller shows it only to whoever may read it (BR-REP-008).
 */
interface ReceivablesTotal {
    /**
     * At [today] (the caller's today in Guatemala, read once per request so its other figures and this one agree at midnight), the sum
     * of the stored balances (C-005, `customer_balance`); before [today], UC-SAL-006's total at [asOf] (BR-SAL-021), by that use case's
     * own statement. The two agree at today (TC-SAL-009-19). [asOf] is never after [today].
     */
    fun at(
        asOf: LocalDate,
        today: LocalDate,
    ): ReceivablesAt
}
