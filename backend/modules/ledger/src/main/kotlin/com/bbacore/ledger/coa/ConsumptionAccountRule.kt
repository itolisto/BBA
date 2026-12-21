package com.bbacore.ledger.coa

import com.bbacore.ledger.api.AccountHolds
import com.bbacore.ledger.api.AccountRef
import com.bbacore.ledger.api.ConsumptionAccounts
import com.bbacore.ledger.api.ControlledAccounts
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * BR-INV-032's test (UC-COA-010, UC-INV-032 E5): the one implementation of [ConsumptionAccounts]. An empty [holds] or [controlled] means
 * the module that answers it is not in the application, so its accounts are not refused: the whole application must hold both
 * (`ConsumptionAccountsWiringTest` in `app`).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class ConsumptionAccountRule(
    private val holds: List<AccountHolds>,
    private val controlled: List<ControlledAccounts>,
) : ConsumptionAccounts {
    override fun refusals(accounts: Collection<AccountRef>): Map<UUID, String> {
        // The two questions of the upper modules, asked once for the accounts that passed the cheap tests.
        val candidates = accounts.filter { staticRefusal(it) == null }.map { it.id }
        val banks = if (candidates.isEmpty()) emptySet() else holds.flatMapTo(mutableSetOf()) { it.heldAmong(HOLD_ROLE, candidates) }
        val items = if (candidates.isEmpty()) emptySet() else controlled.flatMapTo(mutableSetOf()) { it.controlledAmong(candidates) }
        return buildMap {
            accounts.forEach { account ->
                val reason =
                    staticRefusal(account)
                        ?: when {
                            account.id in banks -> "BANK_ACCOUNT"
                            account.id in items -> "ITEM_ACCOUNT"
                            else -> null
                        }
                if (reason != null) put(account.id, reason)
            }
        }
    }

    private fun staticRefusal(account: AccountRef): String? =
        when {
            account.role != POSTING -> "NOT_POSTING"
            account.status != ACTIVE -> "INACTIVE"
            account.family != EXPENSE -> "NOT_EXPENSE"
            account.systemRoles.isNotEmpty() -> "SYSTEM_ROLE"
            account.subledgerGroup -> "SUBLEDGER_GROUP"
            else -> null
        }

    private companion object {
        /** The role an account is asked of `AccountHolds` with: one outside the subledger roles (as purchasing's expense lines). */
        const val HOLD_ROLE = "CASH"
        const val POSTING = "POSTING"
        const val ACTIVE = "ACTIVE"
        const val EXPENSE = "EXPENSE"
    }
}
