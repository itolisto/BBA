package com.bbacore.partners.sup

import com.bbacore.ledger.api.AccountHolds
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.partners.api.SupplierAccount
import com.bbacore.partners.api.SupplierAccounts
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * BR-SUP-010 over `ledger.api`: the role's account and the candidate read through `Accounts` (their parents), the other roles from
 * the candidate's `systemRoles`, the bank accounts from `AccountHolds`. The holders are asked with the role `CASH`, as the invoice's
 * line account is (UseCase-PAY.md, "Implementation Status"): a role outside the three subledger roles, so they answer for the
 * account itself (a bank account's ledger account), not for the accounts beside one.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcSupplierAccounts(
    private val accounts: Accounts,
    private val systemAccounts: SystemAccounts,
    private val holds: List<AccountHolds>,
) : SupplierAccounts {
    override fun allowed(
        account: SupplierAccount,
        accountId: UUID,
    ): Boolean {
        val roleAccountId = systemAccounts.accountFor(account.role) ?: return false
        val found = accounts.find(setOf(accountId, roleAccountId))
        val candidate = found[accountId] ?: return false
        val beside = accountId == roleAccountId || (candidate.parentId != null && candidate.parentId == found[roleAccountId]?.parentId)
        return candidate.role == POSTING &&
            beside &&
            (candidate.systemRoles - account.role).isEmpty() &&
            holds.none { it.holder(HOLD_ROLE, accountId) != null }
    }

    private companion object {
        const val POSTING = "POSTING"
        const val HOLD_ROLE = "CASH"
    }
}
