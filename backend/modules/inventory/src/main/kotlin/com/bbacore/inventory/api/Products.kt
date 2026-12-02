package com.bbacore.inventory.api

import java.util.UUID

/** One product as other modules see it (UC-INV). [kind] is `PRODUCTO` or `SERVICIO` (BR-INV-003). */
data class ProductRef(
    val id: UUID,
    val code: String,
    val name: String,
    val unit: String,
    val kind: String,
    val active: Boolean,
)

/**
 * The products of the request's tenant, for the modules that store references to them (`purchasing`: the lines of a purchase
 * order, BR-PUR-006). It joins the caller's transaction.
 */
interface Products {
    /**
     * The products among [ids]; an id that is not a product of the tenant is missing from the answer. With [forShare] the rows are
     * locked shared, in id order, until the end of the caller's transaction, so a change of a product (its inactivation) waits.
     */
    fun find(
        ids: Collection<UUID>,
        forShare: Boolean = false,
    ): Map<UUID, ProductRef>

    /**
     * BR-INV-010: the products among [ids], which the caller read as `SERVICIO`, locked `FOR SHARE` in id order until the end of
     * the caller's transaction, so their kind cannot change while the caller records them (caller `sales`, the service lines of a
     * sale, UC-SAL-003; a good is locked by `StockEntries.saleOut` instead, never shared first). Refused with
     * `INV_PRODUCT_KIND_CHANGED` (`params.product`, the first in id order) when one is no longer a `SERVICIO` under the lock.
     */
    fun shareServices(ids: Collection<UUID>)

    /**
     * BR-INV-006: the unit price (cents) of the tier each of [quantities] reaches, the last tier whose `fromQuantity` is at or below
     * it (every product has the tier from 0), in the order of [quantities]; null for a product that is not the tenant's. Caller
     * `sales` (UC-SAL-003: the default price and `list_price`).
     */
    fun tierPrices(quantities: List<Pair<UUID, Long>>): List<Long?>
}
