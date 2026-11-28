package com.bbacore.ledger.api

import java.util.UUID

/**
 * An upper module that holds accounts of the chart in a way a system role must not reach (BR-TRE-007; first: `treasury`, whose
 * bank accounts hold their ledger accounts). The ledger asks every implementation before a system role names an account
 * (UC-COA-007 E6). It joins the caller's transaction and reads under the request's tenant.
 */
interface AccountHolds {
    /**
     * Who holds [accountId] against the system role [role] (`CASH`, `BANK`, `RECEIVABLES`...): a holder code such as
     * `BANK_ACCOUNT`, or null when the role may name it.
     */
    fun holder(
        role: String,
        accountId: UUID,
    ): String?

    /**
     * Those of [accountIds] the implementation holds against [role], as [holder] answers each, for a caller that checks many accounts
     * at once (since 10b: the analysis of received DTEs, `purchasing.api.ReceivedDteChecks`). The default asks [holder] per account;
     * an implementation answers in one statement.
     */
    fun heldAmong(
        role: String,
        accountIds: Collection<UUID>,
    ): Set<UUID> = accountIds.filterTo(mutableSetOf()) { holder(role, it) != null }
}
