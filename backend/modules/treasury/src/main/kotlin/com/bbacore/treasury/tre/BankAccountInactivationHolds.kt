package com.bbacore.treasury.tre

import com.bbacore.ledger.api.AccountInactivationHolds
import com.bbacore.ledger.api.InactivationHolder
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

/** BR-COA-009: the ledger account of a bank account, active or not, is not inactivated. */
@Component
internal class BankAccountInactivationHolds(
    private val jdbc: JdbcClient,
) : AccountInactivationHolds {
    override fun holder(accountId: UUID): InactivationHolder? =
        jdbc
            .sql("SELECT name FROM bank_account WHERE tenant_id = :tenant AND ledger_account_id = :id ORDER BY name, id LIMIT 1")
            .param("tenant", TenantContext.require())
            .param("id", accountId)
            .query(String::class.java)
            .optional()
            .map { InactivationHolder("BANK_ACCOUNT", it) }
            .orElse(null)
}
