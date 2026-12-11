package com.bbacore.inventory.api

import java.util.UUID

/** Where a product has history (BR-INV-010); the order is the one `params.history` of `INV_PRODUCT_HAS_HISTORY` lists them in. */
enum class ProductHistorySource {
    STOCK_MOVEMENT,
    STOCK_TRANSFER,

    /** A stock adjustment's line, whatever its state (slice 17-adj). */
    STOCK_ADJUSTMENT,
    PURCHASE_ORDER,
    SUPPLIER_INVOICE,
    SALE,

    /**
     * A service contract's line names the item (backlog B-008, closed with slice 21a): a line's item stays a `SERVICIO` (BR-BIL-005),
     * asked of `partners` through `partners.api.CustomerContracts.namesProduct` by inventory's own `ContractLineProductHistory`.
     */
    CONTRACT_LINE,
}

/**
 * Implemented by an upper module whose documents name products (`purchasing`: the purchase order and supplier invoice lines;
 * `sales`: the sale lines; since slice 21a inventory's own `ContractLineProductHistory`, `partners`' contract lines, as `partners`
 * sits below inventory and cannot implement this), asked by UC-INV-005 before a product's kind changes (BR-INV-010), with the product already locked
 * `FOR UPDATE` in the caller's transaction. Each module also guards the same change in the database (its trigger on `product`).
 */
interface ProductHistory {
    /** The sources of [productId]'s history this module holds; empty when it holds none. */
    fun sources(productId: UUID): Set<ProductHistorySource>
}
