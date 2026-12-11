package com.bbacore.ledger.api

import java.util.UUID

/**
 * The account each system role names (BR-COA-007, UC-COA-006), for the modules that post by role (ADR-0016; first caller
 * `purchasing`, the supplier invoices: `INVENTORY`, `VAT_CREDIT`, `SUPPLIERS`). It joins the caller's transaction and reads under
 * the request's tenant. The account is not checked here: the posting checks it (an inactive one answers `JRN_ACCOUNT_INACTIVE`).
 */
interface SystemAccounts {
    /** The account [role] names (`CASH`, `BANK`, `RECEIVABLES`, `VAT_CREDIT`, `INVENTORY`, `SUPPLIERS`...), or null when none. */
    fun accountFor(role: String): UUID?

    /**
     * [accountFor] with the role's row held `FOR SHARE` until the caller's transaction ends (slice 14c-1 part b): for a caller whose
     * own guard checks, at its write, that the account is still the one the role names (an advance's first payment, `advance_guard`),
     * so a change of the role (UC-COA-007, which locks the account and then the role's row) waits for it instead of making that
     * guard refuse. Null when the role names no account.
     */
    fun accountForShare(role: String): UUID?
}
