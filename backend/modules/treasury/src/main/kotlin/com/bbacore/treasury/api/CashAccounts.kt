package com.bbacore.treasury.api

import java.util.UUID

/** A ledger account of the company's cash (slice 18e, F-1 b). */
data class CashAccount(
    val id: UUID,
    val code: String,
    val name: String,
)

/**
 * The company's cash, in one place (slice 18e, the user's round 7 F-1 b of 2026-12-08, provisional for the accountant's 11a-2-A(4)):
 * every posting account of the chart whose code is under group 111 ("CAJA Y BANCOS": the cash, the banks, the petty-cash funds and
 * the deposits in transit), whatever its status and whether or not a bank account names it. "Caja y bancos" of the home page and
 * the boards, the cash-flow statement (UC-FIN-011) and, later, Treasury's planning (slice 14g) all read it, so the cash cannot be
 * three different sets. If the accountant defines the cash otherwise, this is the one place to change.
 *
 * It is the same account predicate the trial balance's stored balances cover (posting accounts, any status), so a sum over these
 * accounts agrees with the trial balance to the cent. In the caller's transaction, for the tenant bound to it.
 */
interface CashAccounts {
    /** The accounts, by code. */
    fun all(): List<CashAccount>

    companion object {
        /**
         * The query, named so that the plan test of a caller that reads it at volume can measure it. `account_tenant_code_uq (tenant_id,
         * code)`: the tenant's chart, a few hundred rows, of which the posting accounts under 111; the prefix is one range of it.
         */
        const val SQL =
            "SELECT id, code, name FROM account WHERE tenant_id = :tenant AND code LIKE '111%' AND role = 'POSTING' ORDER BY code, id"
    }
}
