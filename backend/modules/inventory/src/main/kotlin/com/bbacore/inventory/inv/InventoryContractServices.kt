package com.bbacore.inventory.inv

import com.bbacore.partners.api.ContractService
import com.bbacore.partners.api.ContractServices
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.util.UUID

/**
 * `partners.api.ContractServices` (slice 20b, BR-BIL-005): the items a contract line names, read from `product` in the caller's
 * transaction; [share] holds them `FOR SHARE`, so a new line's item stays an active `SERVICIO` until the contract's change commits.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class InventoryContractServices(
    private val jdbc: JdbcClient,
) : ContractServices {
    override fun share(ids: Collection<UUID>): Map<UUID, ContractService> = read(ids, lock = true)

    override fun find(ids: Collection<UUID>): Map<UUID, ContractService> = read(ids, lock = false)

    private fun read(
        ids: Collection<UUID>,
        lock: Boolean,
    ): Map<UUID, ContractService> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, code, name, kind, active FROM product WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id" +
                    if (lock) " FOR SHARE" else "",
            ).param("tenant", TenantContext.require())
            .param("ids", ids.toSet())
            .query { rs, _ -> service(rs) }
            .list()
            .associateBy { it.id }
    }

    private fun service(rs: ResultSet) =
        ContractService(
            id = rs.getObject("id", UUID::class.java),
            code = rs.getString("code"),
            name = rs.getString("name"),
            kind = rs.getString("kind"),
            active = rs.getBoolean("active"),
        )
}
