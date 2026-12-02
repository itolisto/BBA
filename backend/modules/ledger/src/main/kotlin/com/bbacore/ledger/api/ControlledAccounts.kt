package com.bbacore.ledger.api

import java.util.UUID

/**
 * An upper module whose own records control accounts of the chart beyond the system roles (BR-INV-015; first: `inventory`, the
 * inventory, sales and cost accounts a catalogue node or a product names). Distinct from [AccountHolds], whose generic callers ask
 * with one placeholder role: here the two questions BR-INV-015 asks are separate. It joins the caller's transaction and reads under
 * the request's tenant, without locks (the stance of BR-TRE-007's guards: a role, a bank account or a line written at the same
 * moment as a node or a product names the account can both pass, and the next change of either is checked).
 */
interface ControlledAccounts {
    /**
     * UC-COA-007 E6: who holds [accountId] against the system role [role] naming it, a holder code such as `ITEM_ACCOUNT`, or null.
     * The exact account only: a node or a product names it under a kind whose role is not [role].
     */
    fun holderAgainstRole(
        role: String,
        accountId: UUID,
    ): String?

    /**
     * Those of [accountIds] no ordinary posting may take (BR-TRE-005, BR-TRE-007 and BR-PAY-009 as widened by BR-INV-015: a bank
     * account's ledger account, a bank movement's other side, an asset or expense line of a supplier invoice). In one statement.
     */
    fun controlledAmong(accountIds: Collection<UUID>): Set<UUID>
}
