package com.bbacore.purchasing

import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.api.AssetInvoice
import com.bbacore.purchasing.api.FixedAssetIntake
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Instant
import java.util.UUID

/**
 * `purchasing`'s tests run without `assets` (the module above), so they wire this stub of `purchasing.api.FixedAssetIntake` (the 19
 * list's design): an asset line's account is accepted when it is an active class's asset account, read from `fixed_asset_class` as the
 * real implementation does, and no asset is created or voided; each `created` call is recorded in [CREATED] (by invoice id), so a test
 * proves which posting path asks for an invoice's assets. The assets module's own tests run the real one (UC-AST-004).
 */
@Component
internal class StubFixedAssetIntake(
    private val jdbc: JdbcClient,
) : FixedAssetIntake {
    override fun assetAccountsAmong(accountIds: Collection<UUID>): Set<UUID> =
        jdbc
            .sql(
                "SELECT asset_account_id FROM fixed_asset_class WHERE tenant_id = :tenant AND active " +
                    "AND asset_account_id IN (:ids) ORDER BY asset_account_id",
            ).param("tenant", TenantContext.require())
            .param("ids", accountIds.toList())
            .query { rs, _ -> rs.getObject(1, UUID::class.java) }
            .list()
            .toSet()

    override fun created(
        invoice: AssetInvoice,
        actor: UUID,
    ) {
        CREATED.computeIfAbsent(invoice.id) { java.util.concurrent.CopyOnWriteArrayList() }.add(invoice)
    }

    override fun checkVoid(invoiceId: UUID) = Unit

    override fun voided(
        invoiceId: UUID,
        reason: String,
        actor: UUID,
        at: Instant,
    ) = Unit

    companion object {
        /** Every [created] call, by invoice id (the tests' tenants are their own, so ids never collide). */
        val CREATED: MutableMap<UUID, MutableList<AssetInvoice>> = java.util.concurrent.ConcurrentHashMap()
    }
}
