package com.bbacore.ledger.coa

import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcSystemAccounts(
    private val jdbc: JdbcClient,
) : SystemAccounts {
    override fun accountFor(role: String): UUID? =
        jdbc
            .sql("SELECT account_id FROM system_account WHERE tenant_id = :tenant AND role = :role")
            .param("tenant", TenantContext.require())
            .param("role", role)
            .query { rs, _ -> rs.getObject("account_id", UUID::class.java) }
            .optional()
            .orElse(null)
}
