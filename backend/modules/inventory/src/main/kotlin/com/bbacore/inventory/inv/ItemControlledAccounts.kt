package com.bbacore.inventory.inv

import com.bbacore.ledger.api.ControlledAccounts
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * BR-INV-015 (slice 12a stage 3): the accounts a catalogue node or a product names, active or not, are controlled. Against a system
 * role (UC-COA-007 E6), the account itself under another kind than the role's; against an ordinary posting (UC-TRE-003/004 E3,
 * UC-TRE-007 E4, UC-PAY-003 E3, UC-INT-003's expense check), the account itself under any kind and the group (same parent) of one
 * named as inventory. Each probe can use the partial indexes of the account columns (`item_class_*_account_idx`,
 * `product_*_account_idx`) and `account_parent_idx` (a small `item_class` is scanned instead). Since T-PRICE stage 4 a node's sales
 * account per branch is one too (`item_class_branch_account`, probed by `item_class_branch_account_account_idx`). The database keeps the role and bank directions too
 * (`V20261202120000__inv_item_controlled_accounts`).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class ItemControlledAccounts(
    private val jdbc: JdbcClient,
) : ControlledAccounts {
    override fun holderAgainstRole(
        role: String,
        accountId: UUID,
    ): String? {
        val held =
            jdbc
                .sql(
                    "SELECT " +
                        ItemAccountKind.entries.joinToString(" OR ") { kind ->
                            "(:role <> '${kind.role}' AND (${named("item_class", kind.column, ":account")} OR " +
                                "${named("product", kind.column, ":account")}" + branchNamed(kind, ":account") + "))"
                        },
                ).param("tenant", TenantContext.require())
                .param("role", role)
                .param("account", accountId)
                .query(Boolean::class.java)
                .single()
        return if (held) HOLDER else null
    }

    override fun controlledAmong(accountIds: Collection<UUID>): Set<UUID> {
        if (accountIds.isEmpty()) return emptySet()
        val named =
            ItemAccountKind.entries.flatMap { kind ->
                listOf(named("item_class", kind.column, "a.id"), named("product", kind.column, "a.id"))
            } + named(BRANCH_TABLE, ItemAccountKind.SALES.column, "a.id")
        // The group of an inventory account: a sibling (the account itself included) a node or a product names as inventory.
        val group =
            "(a.parent_id IS NOT NULL AND EXISTS (SELECT 1 FROM account s WHERE s.tenant_id = a.tenant_id AND s.parent_id = a.parent_id " +
                "AND (${named("item_class", ItemAccountKind.INVENTORY.column, "s.id")} OR " +
                "${named("product", ItemAccountKind.INVENTORY.column, "s.id")})))"
        return jdbc
            .sql(
                "SELECT a.id FROM account a WHERE a.tenant_id = :tenant AND a.id = ANY(:ids) AND (" +
                    (named + group).joinToString(" OR ") + ") ORDER BY a.id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *accountIds.distinct().toTypedArray()))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .list()
            .toSet()
    }

    /** R-21 b: for the sales kind, also a node's sales account for a branch. */
    private fun branchNamed(
        kind: ItemAccountKind,
        account: String,
    ) = if (kind == ItemAccountKind.SALES) " OR " + named(BRANCH_TABLE, kind.column, account) else ""

    /** Whether a row of [table] names [account] in [column]: one probe of that column's partial index. */
    private fun named(
        table: String,
        column: String,
        account: String,
    ) = "EXISTS (SELECT 1 FROM $table x WHERE x.tenant_id = :tenant AND x.$column = $account)"

    private companion object {
        const val HOLDER = "ITEM_ACCOUNT"
        const val BRANCH_TABLE = "item_class_branch_account"
    }
}
