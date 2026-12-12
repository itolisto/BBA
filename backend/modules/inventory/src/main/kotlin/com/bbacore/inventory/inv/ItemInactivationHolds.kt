package com.bbacore.inventory.inv

import com.bbacore.ledger.api.AccountInactivationHolds
import com.bbacore.ledger.api.InactivationHolder
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * BR-COA-009: an account a product, a catalogue node or a node's sales account for a branch names, active or not, is not
 * inactivated. Each probe is one of the partial indexes of the account columns (BR-INV-015).
 */
@Component
internal class ItemInactivationHolds(
    private val jdbc: JdbcClient,
) : AccountInactivationHolds {
    override fun holder(accountId: UUID): InactivationHolder? {
        val columns = ItemAccountKind.entries.map { it.column }
        val product = lookup("product", columns, "ITEM", accountId)
        if (product != null) return product
        val node = lookup("item_class", columns, "ITEM_CLASS", accountId)
        if (node != null) return node
        return jdbc
            .sql(
                "SELECT c.code FROM item_class_branch_account b JOIN item_class c ON c.tenant_id = b.tenant_id AND c.id = b.node_id " +
                    "WHERE b.tenant_id = :tenant AND b.sales_account_id = :id ORDER BY c.code, c.id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("id", accountId)
            .query(String::class.java)
            .optional()
            .map { InactivationHolder("ITEM_CLASS", it) }
            .orElse(null)
    }

    private fun lookup(
        table: String,
        columns: List<String>,
        kind: String,
        accountId: UUID,
    ): InactivationHolder? =
        jdbc
            .sql(
                "SELECT code FROM $table WHERE tenant_id = :tenant AND (" + columns.joinToString(" OR ") { "$it = :id" } +
                    ") ORDER BY code, id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("id", accountId)
            .query(String::class.java)
            .optional()
            .map { InactivationHolder(kind, it) }
            .orElse(null)
}
