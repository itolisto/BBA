package com.bbacore.purchasing.api

import java.time.LocalDate

/** Where a [PayablesAt] comes from: the stored balances (at today) or UC-PAY-005's aging (before today). */
enum class PayablesSource { STORED, AGING }

/** What the company owes its suppliers at a date, in cents, and where the figure comes from. */
data class PayablesAt(
    val amount: Long,
    val source: PayablesSource,
)

/**
 * What the company owes its suppliers at a date (slice 11a-2; UC-REP-003's "Cuentas por pagar", `UseCase-REP.md`, "Entities"). One
 * home for UC-PAY-005's total: the caller does not copy its statement. In the caller's transaction (one snapshot with its other
 * figures); no permission check: the caller shows it only to whoever may read it (BR-REP-008).
 */
interface PayablesTotal {
    /**
     * At [today] (the caller's today in Guatemala, read once per request so its gate and this figure agree at midnight), the sum of
     * the stored balances (C-004, `supplier_balance`); before [today], UC-PAY-005's total at [asOf] (BR-PAY-007), by that use case's
     * own statement. The two agree at today (TC-PAY-010-07). [asOf] is never after [today].
     */
    fun at(
        asOf: LocalDate,
        today: LocalDate,
    ): PayablesAt
}
