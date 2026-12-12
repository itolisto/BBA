package com.bbacore.assets.ast

import com.bbacore.ledger.api.AccountInactivationHolds
import com.bbacore.ledger.api.InactivationHolder
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

/** BR-COA-009: an account an asset class names (its asset, accumulated depreciation or expense account), active or not, is not inactivated. */
@Component
internal class AssetClassInactivationHolds(
    private val jdbc: JdbcClient,
) : AccountInactivationHolds {
    override fun holder(accountId: UUID): InactivationHolder? =
        jdbc
            .sql(
                "SELECT code FROM fixed_asset_class WHERE tenant_id = :tenant AND " +
                    "(asset_account_id = :id OR accumulated_account_id = :id OR expense_account_id = :id) ORDER BY code LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("id", accountId)
            .query(String::class.java)
            .optional()
            .map { InactivationHolder("ASSET_CLASS", it) }
            .orElse(null)
}
