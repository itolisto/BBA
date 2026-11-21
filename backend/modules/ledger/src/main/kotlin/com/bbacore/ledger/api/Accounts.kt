package com.bbacore.ledger.api

import java.util.UUID

/**
 * One account of the chart as other modules see it. [role] is `GROUP` or `POSTING`, [status] `ACTIVE` or `INACTIVE`, [family]
 * `ASSET`, `LIABILITY`, `EQUITY`, `INCOME`, `COST` or `EXPENSE` (BR-COA-005).
 */
data class AccountRef(
    val id: UUID,
    val code: String,
    val name: String,
    val role: String,
    val status: String,
    val family: String,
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
