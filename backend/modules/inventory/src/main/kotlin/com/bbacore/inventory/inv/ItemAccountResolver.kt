package com.bbacore.inventory.inv

import com.bbacore.ledger.api.AccountRef
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** The three accounts and the business line one level names: a product, or a node of the catalogue. */
internal data class AccountNames(
    val inventory: UUID?,
    val sales: UUID?,
    val cost: UUID?,
    val businessLine: UUID?,
) {
    fun accountIds(): List<UUID> = listOfNotNull(inventory, sales, cost)

    fun account(kind: ItemAccountKind): UUID? =
        when (kind) {
            ItemAccountKind.INVENTORY -> inventory
            ItemAccountKind.SALES -> sales
            ItemAccountKind.COST -> cost
        }

    companion object {
        val NONE = AccountNames(null, null, null, null)
    }
}

/** One step of the resolution order and the `source` the answer names when the value comes from it. */
internal class Level(
    val source: String,
    val names: AccountNames,
)

/** The names of the accounts and business lines a set of levels holds, and the system roles' accounts, read once. */
internal class NamedAccounts(
    private val accounts: Map<UUID, AccountRef>,
    private val lines: Map<UUID, DimensionRef>,
    private val roles: Map<ItemAccountKind, UUID?>,
) {
    fun account(id: UUID?): NamedRef? = id?.let { accounts[it] }?.let { NamedRef(it.id, it.code, it.name) }

    fun line(id: UUID?): NamedRef? = id?.let { lines[it] }?.let { NamedRef(it.id, it.code, it.name) }

    /**
     * BR-INV-015: the first level of [levels] that names a value gives it, with that level's source; an account no level names is
     * the system role's (`ROLE`); a business line has no role.
     */
    fun effective(levels: List<Level>): EffectiveAccounts {
        fun account(kind: ItemAccountKind): EffectiveRef? {
            val (id, source) =
                levels.firstNotNullOfOrNull { level -> level.names.account(kind)?.let { it to level.source } }
                    ?: roles[kind]?.let { it to ROLE }
                    ?: return null
            return accounts[id]?.let { EffectiveRef(it.id, it.code, it.name, source) }
        }
        val line =
            levels.firstNotNullOfOrNull { level -> level.names.businessLine?.let { it to level.source } }?.let { (id, source) ->
                lines[id]?.let { EffectiveRef(it.id, it.code, it.name, source) }
            }
        return EffectiveAccounts(
            inventoryAccount = account(ItemAccountKind.INVENTORY),
            salesAccount = account(ItemAccountKind.SALES),
            costAccount = account(ItemAccountKind.COST),
            businessLine = line,
        )
    }

    private companion object {
        const val ROLE = "ROLE"
    }
}

/**
 * The one place that resolves an item's accounts (BR-INV-015, ADR-0016 amendment 3): the item's own, else its nearest node's, else
 * the system role's. The catalogue (UC-INV-012..014) and the products (UC-INV-002) read through it; the postings of slice 12b will.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class ItemAccountResolver(
    private val accounts: Accounts,
    private val systemAccounts: SystemAccounts,
    private val dimensions: Dimensions,
) {
    /** The names of every account and business line [levels] hold, and the roles' accounts: one read of each kind. */
    fun named(levels: Collection<AccountNames>): NamedAccounts {
        val roles = ItemAccountKind.entries.associateWith { systemAccounts.accountFor(it.role) }
        val accountIds = (levels.flatMap { it.accountIds() } + roles.values.filterNotNull()).toSet()
        val lineIds = levels.mapNotNull { it.businessLine }.toSet()
        return NamedAccounts(
            accounts = if (accountIds.isEmpty()) emptyMap() else accounts.find(accountIds),
            lines = if (lineIds.isEmpty()) emptyMap() else dimensions.find(DimensionKind.BUSINESS_LINE, lineIds),
            roles = roles,
        )
    }
}
