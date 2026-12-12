package com.bbacore.treasury.api

import java.util.UUID

/**
 * One of the company's bank accounts as other modules see it (UC-TRE): its name, bank and number, its currency (`GTQ`), the
 * ledger account it books on, whether it is active, and whether it has movements (BR-TRE-002: its ledger account is then its own
 * for good).
 */
data class BankAccountRef(
    val id: UUID,
    val name: String,
    val bankName: String,
    val accountNumber: String,
    val currency: String,
    val ledgerAccountId: UUID,
    val active: Boolean,
    val hasMovements: Boolean,
    /** A code of `org.api.BankInstitutions` (BR-PAY-042, slice 14b-5); null until set. */
    val bankCode: String? = null,
)

/**
 * The bank accounts of the request's tenant, for the modules that pay from them (`purchasing`: the supplier payments, UC-PAY-008,
 * UC-PAY-009; `sales`: a cash sale received on one, UC-SAL-003). It joins the caller's transaction; `treasury` writes its own table.
 */
interface BankAccounts {
    /**
     * The bank accounts among [ids]; an id that is not a bank account of the tenant is missing from the answer. With [forShare] the
     * rows are locked shared, in id order, until the end of the caller's transaction, so a change of the account waits (a
     * payment's preparation reads its bank account so).
     */
    fun find(
        ids: Collection<UUID>,
        forShare: Boolean = false,
    ): Map<UUID, BankAccountRef>

    /**
     * The active bank accounts of the tenant in [currency], by name then id: the accounts a cash session's deposit may name
     * (caller `sales`, UC-POS-002 `depositAccounts` and UC-POS-004; increment 7d). A company holds a handful.
     */
    fun active(currency: String): List<BankAccountRef>

    /**
     * BR-TRE-008: a supplier payment posted from the bank account [id], or a cash sale received on it (caller `sales`, UC-SAL-003),
     * a receipt into it or a cash session's deposit into it (UC-SAL-009, UC-POS-004), counts as one of its movements. Locks the row
     * `FOR NO KEY UPDATE` and, only when the account is active and still names [ledgerAccountId], sets `has_movements` (when not
     * set yet; [actor] recorded as who changed it). Answers the account as it stands after (null when it is not a bank account of
     * the tenant); the caller compares `active` and `ledgerAccountId` and refuses when either does not hold, nothing written. One
     * call, never a read and then a write: two first postings on one account would each hold a shared lock and wait for the
     * other's update.
     */
    fun markUsed(
        id: UUID,
        ledgerAccountId: UUID,
        actor: UUID,
    ): BankAccountRef?
}
