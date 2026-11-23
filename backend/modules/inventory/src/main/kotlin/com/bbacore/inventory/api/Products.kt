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
}
