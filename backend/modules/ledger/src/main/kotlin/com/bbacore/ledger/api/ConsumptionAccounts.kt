package com.bbacore.ledger.api

import java.util.UUID

/**
 * BR-INV-032's test, the one copy: which accounts of the chart an internal-consumption adjustment (UC-INV-032) may take as its
 * consumption account. An account is allowed when it is an active posting account of family `EXPENSE` that passes a supplier invoice's
 * expense line's test (BR-PAY-009): no system role names it, it is not in the group of a subledger role's account, it is not a bank
 * account's ledger account ([AccountHolds]) and not an item's or a catalogue node's account ([ControlledAccounts]).
 *
 * `inventory` asks it to refuse a request (UC-INV-032 E5) and `ledger`'s account lookup (UC-COA-010, `purpose=CONSUMPTION`) asks it to
 * offer only what the request would accept, so the two never disagree. It joins the caller's transaction and reads under the request's
 * tenant, without locks.
 */
interface ConsumptionAccounts {
    /**
     * The reason each of [accounts] is refused, as the `reason` of `INV_CONSUMPTION_ACCOUNT_NOT_ALLOWED` (`NOT_POSTING`, `INACTIVE`,
     * `NOT_EXPENSE`, `SYSTEM_ROLE`, `SUBLEDGER_GROUP`, `BANK_ACCOUNT`, `ITEM_ACCOUNT`): the first failing one in that order. An allowed
     * account is missing from the answer. The held and controlled accounts are asked in one statement for the whole set.
     */
    fun refusals(accounts: Collection<AccountRef>): Map<UUID, String>

    /** [refusals] of one account: its reason, or null when allowed. */
    fun refusal(account: AccountRef): String? = refusals(listOf(account))[account.id]
}
