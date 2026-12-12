package com.bbacore.ledger.api

import java.util.UUID

/** Who holds an account against its inactivation: a [kind] (`ITEM`, `ITEM_CLASS`, `BANK_ACCOUNT`, `SUPPLIER`, `CUSTOMER`, `ASSET_CLASS`) and the holder's [code]. */
data class InactivationHolder(
    val kind: String,
    val code: String?,
)

/**
 * An upper module whose own records name accounts of the chart and so keep them from being inactivated (BR-COA-009, slice T1-inact:
 * `treasury`'s bank accounts, `inventory`'s items and catalogue nodes, `partners`' suppliers and customers, `assets`' classes).
 * Asked by the ledger inside the inactivation, after it has locked the account `FOR NO KEY UPDATE`. It joins the caller's
 * transaction and reads under the request's tenant. Distinct from [AccountHolds], which answers whether a system role may name
 * an account: a supplier's own payables account may legitimately be the `SUPPLIERS` role's (BR-SUP-010).
 */
interface AccountInactivationHolds {
    /** The first record of this implementation that names [accountId], or null. */
    fun holder(accountId: UUID): InactivationHolder?
}
