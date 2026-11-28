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
                "SELECT a.id, a.code, a.name, a.role, a.status, a.family, a.parent_id, ARRAY(SELECT s.role FROM system_account s " +
                    "WHERE s.tenant_id = a.tenant_id AND s.account_id = a.id ORDER BY s.role) AS system_roles, " +
                    "EXISTS (SELECT 1 FROM system_account s JOIN account r ON r.tenant_id = s.tenant_id AND r.id = s.account_id " +
                    "WHERE s.tenant_id = a.tenant_id AND s.role IN ('RECEIVABLES', 'SUPPLIERS', 'INVENTORY') " +
                    "AND r.parent_id = a.parent_id) AS subledger_group, a.require_cost_center, a.require_business_line, " +
                    "a.require_project " +
                    "FROM account a WHERE a.tenant_id = :tenant AND a.id IN (:ids) ORDER BY a.id" +
                    if (forShare) " FOR SHARE OF a" else "",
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
                    (rs.getArray("system_roles").array as Array<*>).map { it as String }.toSet(),
                    rs.getBoolean("subledger_group"),
                    rs.getObject("parent_id", UUID::class.java),
                    buildSet {
                        if (rs.getBoolean("require_cost_center")) add("COST_CENTER")
                        if (rs.getBoolean("require_business_line")) add("BUSINESS_LINE")
                        if (rs.getBoolean("require_project")) add("PROJECT")
                    },
                )
            }.list()
            .associateBy { it.id }
    }
}
