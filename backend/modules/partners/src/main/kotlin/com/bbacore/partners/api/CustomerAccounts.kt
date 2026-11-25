package com.bbacore.partners.api

import java.util.UUID

/**
 * The three accounts of a customer that stand in for a system role's account at posting (BR-SAL-014), with the body field that
 * names each and the role whose account it may be (BR-CLI-012: the receivables and sales accounts the role's or one beside it,
 * the IVA debit account the role's itself).
 */
enum class CustomerAccount(
    val field: String,
    val role: String,
) {
    RECEIVABLES("receivablesAccountId", "RECEIVABLES"),
    SALES("salesAccountId", "SALES"),
    VAT_DEBIT("vatDebitAccountId", "VAT_DEBIT"),
}

/**
 * BR-CLI-012, in one place for the customer's save (UC-CLI-003, UC-CLI-004) and the sale's posting (UC-SAL-003 step 7, caller
 * `sales`). It joins the caller's transaction and reads under the request's tenant.
 */
interface CustomerAccounts {
    /**
     * Whether [accountId] may be a customer's own [account]: a posting account that is the account [CustomerAccount.role] names
     * or, for the receivables and sales accounts, has the same parent; that no other system role names; and that is not a bank
     * account's ledger account, active or not. False when the role names no account or the account is not the tenant's. Whether
     * it is active is the caller's to check.
     */
    fun allowed(
        account: CustomerAccount,
        accountId: UUID,
    ): Boolean
}
