package com.bbacore.partners.api

import java.util.UUID

/**
 * The two accounts of a supplier that stand in for a system role's account at posting (BR-PAY-012), with the body field that names
 * each and the role each stands beside (BR-SUP-010).
 */
enum class SupplierAccount(
    val field: String,
    val role: String,
) {
    PAYABLES("payablesAccountId", "SUPPLIERS"),
    VAT_CREDIT("vatCreditAccountId", "VAT_CREDIT"),
}

/**
 * BR-SUP-010, in one place for the supplier's save (UC-SUP-003, UC-SUP-004) and the invoice's posting (UC-PAY-003, caller
 * `purchasing`). It joins the caller's transaction and reads under the request's tenant.
 */
interface SupplierAccounts {
    /**
     * Whether [accountId] may be a supplier's own [account]: a posting account that is the account [SupplierAccount.role] names or
     * has the same parent, that no other system role names, and that is not a bank account's ledger account, active or not. False
     * when the role names no account (there is nothing to be beside) or the account is not the tenant's. Whether it is active is
     * the caller's to check.
     */
    fun allowed(
        account: SupplierAccount,
        accountId: UUID,
    ): Boolean
}
