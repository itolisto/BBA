package com.bbacore.inventory.inv

import com.bbacore.inventory.api.ProductRef
import com.bbacore.inventory.api.Products
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcProducts(
    private val jdbc: JdbcClient,
) : Products {
    override fun find(
        ids: Collection<UUID>,
        forShare: Boolean,
    ): Map<UUID, ProductRef> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, code, name, unit, kind, active FROM product WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id" +
                    if (forShare) " FOR SHARE" else "",
            ).param("tenant", TenantContext.require())
            .param("ids", ids.toSet())
            .query { rs, _ ->
                ProductRef(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getString("unit"),
                    rs.getString("kind"),
                    rs.getBoolean("active"),
                )
            }.list()
            .associateBy { it.id }
    }
}
