package com.bbacore.partners.sup

import com.bbacore.partners.api.SupplierRef
import com.bbacore.partners.api.Suppliers
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcSuppliers(
    private val jdbc: JdbcClient,
) : Suppliers {
    override fun find(
        ids: Collection<UUID>,
        forShare: Boolean,
    ): Map<UUID, SupplierRef> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, code, legal_name, nit, status FROM supplier WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id" +
                    if (forShare) " FOR SHARE" else "",
            ).param("tenant", TenantContext.require())
            .param("ids", ids.toSet())
            .query { rs, _ ->
                SupplierRef(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("code"),
                    rs.getString("legal_name"),
                    rs.getString("nit"),
                    rs.getString("status"),
                )
            }.list()
            .associateBy { it.id }
    }
}
