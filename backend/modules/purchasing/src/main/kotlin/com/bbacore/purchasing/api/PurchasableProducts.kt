package com.bbacore.purchasing.api

import java.util.UUID

/**
 * A product as a purchase sees it (BR-INV-017): [good] when it is a `PRODUCTO`, [purchasable] its use flag. [unavailable] is why
 * it cannot be bought now, the first that applies in this order: `INACTIVE`, `NOT_A_GOOD`, `NOT_PURCHASABLE`; null when it can.
 */
data class PurchasableProduct(
    val id: UUID,
    val code: String,
    val name: String,
    val unit: String,
    val active: Boolean,
    val good: Boolean,
    val purchasable: Boolean,
) {
    val unavailable: String?
        get() =
            when {
                !active -> INACTIVE
                !good -> NOT_A_GOOD
                !purchasable -> NOT_PURCHASABLE
                else -> null
            }

    companion object {
        const val INACTIVE = "INACTIVE"
        const val NOT_A_GOOD = "NOT_A_GOOD"
        const val NOT_PURCHASABLE = "NOT_PURCHASABLE"
    }
}

/**
 * The products of ids as a purchase sees them (slice 17-rest stage 4; caller `integrations`, the item map of received DTEs,
 * UC-INT-011..013, which may not depend on `inventory`): `purchasing` answers through `inventory.api.Products`, so whether a product
 * is a good for purchase has one home. In the caller's transaction, one statement; no permission check (the caller checks
 * `product.read`).
 */
interface PurchasableProducts {
    /**
     * The products among [ids]; an id that is not a product of the tenant is missing. With [forShare] the rows are locked shared in
     * id order until the end of the caller's transaction, so the product cannot become unavailable before the caller commits.
     */
    fun find(
        ids: Collection<UUID>,
        forShare: Boolean = false,
    ): Map<UUID, PurchasableProduct>
}
