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
}
