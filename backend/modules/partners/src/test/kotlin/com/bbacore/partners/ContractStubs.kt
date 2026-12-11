package com.bbacore.partners

import com.bbacore.kernel.PermissionCode
import com.bbacore.partners.api.ContractReferences
import com.bbacore.partners.api.ContractService
import com.bbacore.partners.api.ContractServices
import com.bbacore.platform.api.security.PermissionCatalog
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * `partners`' tests run without `inventory` (the module above), so they wire this stub of `partners.api.ContractServices`: the items
 * are read from `product` as the real implementation (`inventory`'s `InventoryContractServices`) reads them.
 */
@Component
internal class StubContractServices(
    private val jdbc: JdbcClient,
) : ContractServices {
    override fun share(ids: Collection<UUID>): Map<UUID, ContractService> = read(ids, " FOR SHARE")

    override fun find(ids: Collection<UUID>): Map<UUID, ContractService> = read(ids, "")

    private fun read(
        ids: Collection<UUID>,
        lock: String,
    ): Map<UUID, ContractService> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql("SELECT id, code, name, kind, active FROM product WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id$lock")
                .param("tenant", TenantContext.require())
                .param("ids", ids.toSet())
                .query { rs, _ ->
                    ContractService(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("code"),
                        rs.getString("name"),
                        rs.getString("kind"),
                        rs.getBoolean("active"),
                    )
                }.list()
                .associateBy { it.id }
        }
}

/**
 * `partners`' tests run without `payroll` and `sales`, which name contract lines; this stub of `partners.api.ContractReferences`
 * names the lines and contracts a test puts in [NAMED_LINES] and [NAMED_CONTRACTS], and answers [BILLED] for a line's last billed
 * period. The payroll module's own tests run the real one (`PostAssignments`).
 */
@Component
internal class StubContractReferences : ContractReferences {
    override fun namedLines(lineIds: Collection<UUID>): Set<UUID> = lineIds.filter { it in NAMED_LINES }.toSet()

    override fun namedContracts(contractIds: Collection<UUID>): Set<UUID> = contractIds.filter { it in NAMED_CONTRACTS }.toSet()

    override fun billedThrough(lineId: UUID): LocalDate? = BILLED[lineId]

    companion object {
        val NAMED_LINES: MutableSet<UUID> = ConcurrentHashMap.newKeySet()
        val NAMED_CONTRACTS: MutableSet<UUID> = ConcurrentHashMap.newKeySet()
        val BILLED: MutableMap<UUID, LocalDate> = ConcurrentHashMap()
    }
}

/** `sale_price.update` is `inventory`'s code; declared here so that UC-CLI-024's second check can be granted in these tests. */
@Component
internal class StubPricePermissions : PermissionCatalog {
    override val permissions: List<PermissionCode> =
        listOf(
            object : PermissionCode {
                override val code = "sale_price.update"
            },
        )
}
