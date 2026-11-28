package com.bbacore.partners.sup

import com.bbacore.partners.api.SupplierAccount
import com.bbacore.partners.api.SupplierAccounts
import com.bbacore.partners.common.RoleSiblingAccounts
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** BR-SUP-010 over the check the customers share (BR-CLI-012): [RoleSiblingAccounts] with the account's role. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcSupplierAccounts(
    private val siblings: RoleSiblingAccounts,
) : SupplierAccounts {
    override fun allowed(
        account: SupplierAccount,
        accountId: UUID,
    ): Boolean = siblings.allowed(account.role, accountId)

    override fun allowedAmong(
        account: SupplierAccount,
        accountIds: Collection<UUID>,
    ): Set<UUID> = siblings.allowedAmong(account.role, accountIds)
}
