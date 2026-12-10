package com.bbacore.partners.api

import java.util.UUID

/**
 * The two accounts of a supplier that stand in for a system role's account at posting (BR-PAY-012), with the body field that names
 * each and the role whose account it may be (BR-SUP-010: the payables account the role's or one beside it, the IVA credit account the
 * role's itself).
 */
enum class SupplierAccount(
    val field: String,
    val role: String,
) {
    PAYABLES("payablesAccountId", "SUPPLIERS"),
    VAT_CREDIT("vatCreditAccountId", "VAT_CREDIT"),

    /** Since slice T-SUP: an `EXTERIOR` supplier's payables account, the role's account itself (BR-SUP-010, BR-SUP-022). */
    PAYABLES_FOREIGN("payablesAccountId", "SUPPLIERS_FOREIGN"),

    /** Since slice 14a: a supplier's own ISR withheld account is the role's account itself (BR-SUP-010, BR-PAY-026). */
    ISR_WITHHELD("isrWithheldAccountId", "ISR_WITHHELD"),
}

/**
 * BR-SUP-010, in one place for the supplier's save (UC-SUP-003, UC-SUP-004) and the invoice's posting (UC-PAY-003, caller
 * `purchasing`). It joins the caller's transaction and reads under the request's tenant.
 */
interface SupplierAccounts {
    /**
     * Whether [accountId] may be a supplier's own [account]: a posting account that is the account [SupplierAccount.role] names or,
     * for a LOCAL supplier's payables account only, has the same parent (the own IVA credit account is the role's account itself,
     * since 2026-11-24, and so is an EXTERIOR supplier's payables account, since slice T-SUP);
     * that no other system role names; and that is not a bank account's ledger account, active or not. False when the role names
     * no account or the account is not the tenant's. Whether it is active is the caller's to check.
     */
    fun allowed(
        account: SupplierAccount,
        accountId: UUID,
    ): Boolean

    /**
     * Those of [accountIds] [allowed] answers true for, in a fixed number of statements whatever their count (since 10b: the
     * analysis of received DTEs checks every supplier's own accounts at once, `purchasing.api.ReceivedDteChecks`).
     */
    fun allowedAmong(
        account: SupplierAccount,
        accountIds: Collection<UUID>,
    ): Set<UUID>
}
