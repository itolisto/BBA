package com.bbacore.inventory.inv

import com.bbacore.ledger.api.AccountHolds
import com.bbacore.ledger.api.AccountRef
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** The three kinds of account a node or a product names (BR-INV-015) with the family and the system role of each. */
internal enum class ItemAccountKind(
    val field: String,
    val family: String,
    val role: String,
    /** The column of `item_class` and `product` that holds it. */
    val column: String,
) {
    INVENTORY("inventoryAccountId", "ASSET", "INVENTORY", "inventory_account_id"),
    SALES("salesAccountId", "INCOME", "SALES", "sales_account_id"),
    COST("costAccountId", "COST", "COST_OF_SALES", "cost_account_id"),
}

/** The accounts and the business line a node or a product names, to be checked. */
internal class ItemAccountNames(
    val accounts: Map<ItemAccountKind, UUID> = emptyMap(),
    val businessLineId: UUID? = null,
    /** T-PRICE stage 4 (R-21 b): a node's sales accounts for branches, each with the field that names it. */
    val branchSales: List<Pair<String, UUID>> = emptyList(),
) {
    /** Every account named: its kind, the field that names it and its id. */
    val named: List<Triple<ItemAccountKind, String, UUID>>
        get() =
            accounts.map { (kind, id) -> Triple(kind, kind.field, id) } +
                branchSales.map { (field, id) -> Triple(ItemAccountKind.SALES, field, id) }
}

/**
 * BR-INV-015: what an account (or a business line) named by a catalogue node or a product has to be. It checks what the module
 * can see: the chart (`ledger.api.Accounts`), the system roles (`SystemAccounts`) and the holds of the upper modules
 * (`AccountHolds`, answered by `treasury` for the bank accounts), the way `partners` checks a supplier's own accounts. The
 * accounts are locked shared until the end of the caller's transaction, so a change of their status waits. The database's own
 * guards on these accounts are `V20261202120000__inv_item_controlled_accounts` (slice 12a, stage 3).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class ItemAccountRules(
    private val accounts: Accounts,
    private val systemAccounts: SystemAccounts,
    private val holds: List<AccountHolds>,
    private val dimensions: Dimensions,
) {
    /**
     * Refuses what BR-INV-015 does not allow: an unknown or inactive account or business line answers `VALIDATION_FAILED` with the
     * generic field codes (every one in one answer); an account the rule does not allow answers `INV_ITEM_ACCOUNT_NOT_ALLOWED` with
     * the field and the reason.
     */
    fun check(names: ItemAccountNames) {
        val errors = mutableListOf<FieldError>()
        val ids = names.named.map { it.third }.toSet()
        // The accounts shared first, then read again: a statement that waited for the lock reads the roles and groups of its own
        // snapshot, so it would miss a role named by the transaction it waited for (a role's change holds the account FOR NO KEY
        // UPDATE), and the database guard would then refuse with a 500 (db-reviewer 2026-12-02; TC-INV-013-10).
        if (ids.isNotEmpty()) accounts.find(ids, forShare = true)
        val found = if (ids.isEmpty()) emptyMap() else accounts.find(ids)
        names.named.forEach { (_, field, id) ->
            val account = found[id]
            when {
                account == null -> errors += FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND)
                account.status != ACTIVE -> errors += FieldError(field, FieldErrorCode.REFERENCE_INACTIVE)
            }
        }
        names.businessLineId?.let { id ->
            val line = dimensions.find(DimensionKind.BUSINESS_LINE, setOf(id), forShare = true)[id]
            when {
                line == null -> errors += FieldError(BUSINESS_LINE, FieldErrorCode.REFERENCE_NOT_FOUND)
                !line.active -> errors += FieldError(BUSINESS_LINE, FieldErrorCode.REFERENCE_INACTIVE)
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)

        val held = if (found.isEmpty()) emptySet() else holds.flatMapTo(mutableSetOf()) { it.heldAmong(HOLD_ROLE, found.keys) }
        val subledgerParents = subledgerParents()
        names.named.forEach { (kind, field, id) ->
            val account = checkNotNull(found[id])
            val reason = reason(kind, account, id in held, subledgerParents)
            if (reason != null) {
                throw ApiException(
                    InvErrorCode.INV_ITEM_ACCOUNT_NOT_ALLOWED,
                    mapOf("field" to field, "reason" to reason),
                )
            }
        }
    }

    private fun reason(
        kind: ItemAccountKind,
        account: AccountRef,
        heldByBank: Boolean,
        subledgerParents: Set<UUID>,
    ): String? =
        when {
            account.role != POSTING -> "NOT_POSTING"
            account.family != kind.family -> "NATURE"
            (account.systemRoles - kind.role).isNotEmpty() -> "OTHER_ROLE"
            heldByBank -> "BANK_ACCOUNT"
            account.parentId != null && account.parentId in subledgerParents -> "SUBLEDGER_GROUP"
            else -> null
        }

    /** The parents of the accounts the roles RECEIVABLES and SUPPLIERS name: their groups belong to the documents of other modules. */
    private fun subledgerParents(): Set<UUID> {
        val roleAccounts = listOfNotNull(systemAccounts.accountFor("RECEIVABLES"), systemAccounts.accountFor("SUPPLIERS")).toSet()
        if (roleAccounts.isEmpty()) return emptySet()
        return accounts
            .find(roleAccounts)
            .values
            .mapNotNull { it.parentId }
            .toSet()
    }

    private companion object {
        const val ACTIVE = "ACTIVE"
        const val POSTING = "POSTING"
        const val BUSINESS_LINE = "businessLineId"

        /** The role `treasury` is asked about: any role but `BANK` is refused a bank account's ledger account (BR-TRE-007). */
        const val HOLD_ROLE = "CASH"
    }
}
