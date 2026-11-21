package com.bbacore.ledger.coa

import com.bbacore.ledger.api.AccountRef
import com.bbacore.ledger.api.Accounts
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcAccounts(
    private val jdbc: JdbcClient,
) : Accounts {
    override fun find(
        ids: Collection<UUID>,
        forShare: Boolean,
    ): Map<UUID, AccountRef> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, code, name, role, status, family FROM account WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id" +
                    if (forShare) " FOR SHARE" else "",
            ).param("tenant", TenantContext.require())
            .param("ids", ids.toSet())
            .query { rs, _ ->
                AccountRef(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getString("role"),
                    rs.getString("status"),
                    rs.getString("family"),
                )
            }.list()
            .associateBy { it.id }
    }
}
