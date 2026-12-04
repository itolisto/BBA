package com.bbacore.inventory.api

import java.util.UUID

/**
 * The accounts and the business line the posting of one item's line uses (BR-INV-015, ADR-0016 amendment 3, slice 12b).
 * [inventoryAccountId] is the account fixed on the product, else the one its stock would be posted to now; [salesAccountId] and
 * [costAccountId] are the item's own, else its nearest node's, else the system role's; [businessLineId] the item's own, else its
 * nearest node's (no role names one), null when that one is inactive (BR-DIM-002: the line then carries the document's). An
 * account no level and no role names is null; a `SERVICIO` has no inventory and no cost
 * account. [fixed] tells whether [inventoryAccountId] is written on the product.
 */
data class ItemPostingAccounts(
    val productId: UUID,
    val code: String,
    val kind: String,
    val inventoryAccountId: UUID?,
    val salesAccountId: UUID?,
    val costAccountId: UUID?,
    val businessLineId: UUID?,
    val fixed: Boolean,
)

/**
 * The accounts a module posts an item's lines to (BR-PAY-012, BR-SAL-014, BR-SAL-015), from the resolver inventory owns: the
 * posting modules never resolve the order themselves. It joins the caller's transaction. Callers `purchasing` (the inventory lines
 * of a supplier invoice) and `sales` (a sale's lines and its cost entry).
 */
interface ItemAccounts {
    /**
     * The accounts of the products among [ids], read without a lock (the sales and cost accounts and the business line follow the
     * item at each posting); a product that is not the tenant's is missing from the answer. A caller that posts to the inventory
     * account holds the product's lock first (`StockEntries.saleOut`), so the account read is the one the movement fixed.
     */
    fun posting(ids: Collection<UUID>): Map<UUID, ItemPostingAccounts>

    /**
     * A purchase's products, before its entry posts: locks them `FOR NO KEY UPDATE` in id order until the end of the caller's
     * transaction, checks each is still a `PRODUCTO` and, since slice 12a-2, still for purchase (BR-INV-017: else
     * `INV_PRODUCT_NOT_FOR_PURCHASE` with `params.product`), else `INV_PRODUCT_KIND_CHANGED` with `params.product`, the first in id
     * order), writes the account its stock will be posted to into each one that has none fixed (BR-INV-015), and answers
     * [posting] for them: the ledger and the product then name the same account.
     */
    fun fixInventory(ids: Collection<UUID>): Map<UUID, ItemPostingAccounts>
}
