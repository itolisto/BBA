package com.bbacore.purchasing.pay

import com.bbacore.inventory.api.Products
import com.bbacore.purchasing.api.PurchasableProduct
import com.bbacore.purchasing.api.PurchasableProducts
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** [PurchasableProducts] through `inventory.api.Products.find` (one statement, shared-locked on request). */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class InventoryPurchasableProducts(
    private val products: Products,
) : PurchasableProducts {
    override fun find(
        ids: Collection<UUID>,
        forShare: Boolean,
    ): Map<UUID, PurchasableProduct> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            products.find(ids, forShare).mapValues { (_, product) ->
                PurchasableProduct(
                    id = product.id,
                    code = product.code,
                    name = product.name,
                    unit = product.unit,
                    active = product.active,
                    good = product.kind == GOOD,
                    purchasable = product.purchasable,
                )
            }
        }

    private companion object {
        const val GOOD = "PRODUCTO"
    }
}
