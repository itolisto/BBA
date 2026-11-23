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
}
