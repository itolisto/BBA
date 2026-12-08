package com.bbacore.inventory.inv

import com.bbacore.inventory.api.ItemAccounts
import com.bbacore.inventory.api.ItemPostingAccounts
import com.bbacore.inventory.api.productNotForPurchase
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * BR-INV-015 for the postings (slice 12b): the order of `ItemAccountResolver` (the product's own, else its nearest node's, else the
 * role's), read in one statement for a document's products; since T-PRICE stage 4 a node's sales account for the branch comes before
 * its own (`item_class_branch_account`, read by its primary key). The fix writes the same order through the database's
 * `product_effective_inventory_account` (migration `inv_product_inventory_fixed`), which the movement trigger uses too.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcItemAccounts(
    private val jdbc: JdbcClient,
    private val systemAccounts: SystemAccounts,
    private val dimensions: Dimensions,
) : ItemAccounts {
    override fun posting(
        ids: Collection<UUID>,
        branchId: UUID?,
    ): Map<UUID, ItemPostingAccounts> {
        if (ids.isEmpty()) return emptyMap()
        val roles = ItemAccountKind.entries.associateWith { systemAccounts.accountFor(it.role) }
        val found =
            jdbc
                .sql(
                    "SELECT p.id, p.code, p.kind, p.inventory_account_id AS own_inventory, " +
                        "COALESCE(p.inventory_account_id, c.inventory_account_id, c1.inventory_account_id, c2.inventory_account_id) " +
                        "AS inventory, " +
                        "COALESCE(p.sales_account_id, cb.sales_account_id, c.sales_account_id, " +
                        "c1b.sales_account_id, c1.sales_account_id, " +
                        "c2b.sales_account_id, c2.sales_account_id) AS sales, " +
                        "CASE WHEN p.sales_account_id IS NOT NULL THEN 'ITEM' WHEN cb.sales_account_id IS NOT NULL THEN 'NODE_BRANCH' " +
                        "WHEN c.sales_account_id IS NOT NULL THEN 'NODE' WHEN c1b.sales_account_id IS NOT NULL THEN 'NODE_BRANCH' " +
                        "WHEN c1.sales_account_id IS NOT NULL THEN 'NODE' WHEN c2b.sales_account_id IS NOT NULL THEN 'NODE_BRANCH' " +
                        "WHEN c2.sales_account_id IS NOT NULL THEN 'NODE' ELSE 'ROLE' END AS sales_source, " +
                        "COALESCE(p.cost_account_id, c.cost_account_id, c1.cost_account_id, c2.cost_account_id) AS cost, " +
                        "COALESCE(p.business_line_id, c.business_line_id, c1.business_line_id, c2.business_line_id) AS line " +
                        "FROM product p " +
                        "LEFT JOIN item_class c ON c.tenant_id = p.tenant_id AND c.id = p.class_id " +
                        "LEFT JOIN item_class c1 ON c1.tenant_id = c.tenant_id AND c1.id = c.parent_id " +
                        "LEFT JOIN item_class c2 ON c2.tenant_id = c1.tenant_id AND c2.id = c1.parent_id " +
                        // R-21 b: each node's account for the branch (none without a branch: `= NULL` matches no row).
                        "LEFT JOIN item_class_branch_account cb ON cb.tenant_id = c.tenant_id AND cb.node_id = c.id " +
                        "AND cb.branch_id = :branch " +
                        "LEFT JOIN item_class_branch_account c1b ON c1b.tenant_id = c1.tenant_id AND c1b.node_id = c1.id " +
                        "AND c1b.branch_id = :branch " +
                        "LEFT JOIN item_class_branch_account c2b ON c2b.tenant_id = c2.tenant_id AND c2b.node_id = c2.id " +
                        "AND c2b.branch_id = :branch " +
                        "WHERE p.tenant_id = :tenant AND p.id = ANY(:ids) ORDER BY p.id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
                .param("branch", branchId)
                .query { rs, _ ->
                    val goods = rs.getString("kind") == ProductKind.PRODUCTO.name
                    val own = rs.getObject("own_inventory", UUID::class.java)
                    ItemPostingAccounts(
                        productId = rs.getObject("id", UUID::class.java),
                        code = rs.getString("code"),
                        kind = rs.getString("kind"),
                        // BR-INV-015: a service holds no stock, so no inventory or cost account applies to it, not even a role's.
                        inventoryAccountId =
                            if (goods) rs.getObject("inventory", UUID::class.java) ?: roles[ItemAccountKind.INVENTORY] else null,
                        salesAccountId = rs.getObject("sales", UUID::class.java) ?: roles[ItemAccountKind.SALES],
                        salesAccountSource = rs.getString("sales_source"),
                        costAccountId = if (goods) rs.getObject("cost", UUID::class.java) ?: roles[ItemAccountKind.COST] else null,
                        businessLineId = rs.getObject("line", UUID::class.java),
                        fixed = goods && own != null,
                    )
                }.list()
        // BR-DIM-002: only an active default is carried; an item whose business line was deactivated posts the document's, as the
        // entry screen proposes only active defaults, so a deactivation never blocks the item's purchases and sales.
        val lines = found.mapNotNull { it.businessLineId }.toSet()
        val active =
            if (lines.isEmpty()) {
                emptySet()
            } else {
                dimensions
                    .find(
                        DimensionKind.BUSINESS_LINE,
                        lines,
                    ).filterValues { it.active }
                    .keys
            }
        return found
            .map { if (it.businessLineId == null || it.businessLineId in active) it else it.copy(businessLineId = null) }
            .associateBy { it.productId }
    }

    override fun fixInventory(ids: Collection<UUID>): Map<UUID, ItemPostingAccounts> {
        if (ids.isEmpty()) return emptyMap()
        val tenant = TenantContext.require()
        val array = SqlArrayValue("uuid", *ids.distinct().toTypedArray())
        jdbc
            .sql("SELECT code, kind, purchasable FROM product WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR NO KEY UPDATE")
            .param("tenant", tenant)
            .param("ids", array)
            .query { rs, _ -> Triple(rs.getString("code"), rs.getString("kind"), rs.getBoolean("purchasable")) }
            .list()
            .also { rows ->
                rows.firstOrNull { it.second != ProductKind.PRODUCTO.name }?.let {
                    throw ApiException(InvErrorCode.INV_PRODUCT_KIND_CHANGED, mapOf("product" to it.first))
                }
                // BR-INV-017 (slice 12a-2): a product turned off for purchase since the invoice read it is refused under the lock.
                rows.firstOrNull { !it.third }?.let { throw productNotForPurchase(it.first) }
            }
        fix(tenant, array)
        return posting(ids, null)
    }

    /**
     * The fix of [fixInventory] for products its caller has already locked `FOR NO KEY UPDATE` in id order and checked (each the
     * company's, active and a `PRODUCTO`): an opening load's (UC-INV-021, slice 12f) and an approved adjustment's (UC-INV-033, slice
     * 17-adj). Neither is a purchase, so `purchasable` (BR-INV-017) is not asked (UC-INV-021 A2); not in the `api`: no other module
     * records either.
     */
    fun fixLocked(ids: Collection<UUID>): Map<UUID, ItemPostingAccounts> {
        if (ids.isEmpty()) return emptyMap()
        fix(TenantContext.require(), SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
        return posting(ids, null)
    }

    /** Writes, for those of the locked products that have none fixed, the account their stock will be posted to (BR-INV-015). */
    private fun fix(
        tenant: UUID,
        array: SqlArrayValue,
    ) {
        // Under the lock: no movement of these products can be inserted meanwhile, so the account written is the one they post to.
        jdbc
            .sql(
                "UPDATE product SET inventory_account_id = product_effective_inventory_account(tenant_id, id), version = version + 1 " +
                    "WHERE tenant_id = :tenant AND id = ANY(:ids) AND inventory_account_id IS NULL " +
                    "AND product_effective_inventory_account(tenant_id, id) IS NOT NULL",
            ).param("tenant", tenant)
            .param("ids", array)
            .update()
    }
}
