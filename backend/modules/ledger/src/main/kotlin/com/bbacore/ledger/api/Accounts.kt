package com.bbacore.ledger.api

import java.util.UUID

/**
 * One account of the chart as other modules see it. [role] is `GROUP` or `POSTING`, [status] `ACTIVE` or `INACTIVE`, [family]
 * `ASSET`, `LIABILITY`, `EQUITY`, `INCOME`, `COST` or `EXPENSE` (BR-COA-005). [systemRoles] are the system roles that name it
 * (BR-COA-007: `CASH`, `BANK`, `RECEIVABLES`...), empty for most accounts. [subledgerGroup] is true when the account sits in the
 * group (same parent) of an account the role `RECEIVABLES`, `SUPPLIERS` or `INVENTORY` names: its movements belong to the
 * documents of the modules that keep those subledgers (BR-TRE-005). [parentId] is the account's parent (null for a family's top
 * account), so a caller can tell the accounts beside another (BR-SUP-010). [requiredDimensions] are the dimension kinds a line on
 * the account must carry (`COST_CENTER`, `BUSINESS_LINE`, `PROJECT`; BR-JRN-013), for a caller that checks a posting before it posts
 * (since 10b: `purchasing.api.ReceivedDteChecks`, BR-INT-005).
 */
data class AccountRef(
    val id: UUID,
    val code: String,
    val name: String,
    val role: String,
    val status: String,
    val family: String,
    val systemRoles: Set<String> = emptySet(),
    val subledgerGroup: Boolean = false,
    val parentId: UUID? = null,
    val requiredDimensions: Set<String> = emptySet(),
) {
    /** An account a document may name for its postings (BR-COA-002, BR-COA-003). */
    val usable: Boolean get() = role == "POSTING" && status == "ACTIVE"
}

/**
 * The accounts of the request's tenant, for the modules that store references to them (`partners`: a supplier's accounts). It
 * joins the caller's transaction.
 */
interface Accounts {
    /**
     * The accounts among [ids]; an id that is not an account of the tenant is missing from the answer. With [forShare] the rows
     * are locked shared, in id order, until the end of the caller's transaction, so a change of an account's status waits.
     */
    fun find(
        ids: Collection<UUID>,
        forShare: Boolean = false,
    ): Map<UUID, AccountRef>
}
