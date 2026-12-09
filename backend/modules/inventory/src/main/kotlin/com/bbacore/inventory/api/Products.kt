package com.bbacore.inventory.api

import com.bbacore.inventory.inv.InvErrorCode
import com.bbacore.platform.api.error.ApiException
import java.util.UUID

/**
 * One product as other modules see it (UC-INV). [kind] is `PRODUCTO` or `SERVICIO` (BR-INV-003); [purchasable] and [sellable]
 * are its use flags (BR-INV-017, slice 12a-2): a purchase line names only a product for purchase, a sale line one for sale.
 * [purchasePresentation] (`UNIDAD`, `DOCENA`, `CAJA`, `PAQUETE`) and [unitsPerPresentation] (1 to 100 000) are its purchase
 * presentation (BR-INV-016, slice 12c), which a purchase line copies when it is saved (BR-PUR-008).
 */
data class ProductRef(
    val id: UUID,
    val code: String,
    val name: String,
    val unit: String,
    val kind: String,
    val active: Boolean,
    val purchasable: Boolean = true,
    val sellable: Boolean = true,
    val purchasePresentation: String = "UNIDAD",
    val unitsPerPresentation: Int = 1,
)

/**
 * BR-INV-017: the refusal of a purchase line (an order's or an invoice's) whose product [code] is not available for purchase,
 * `INV_PRODUCT_NOT_FOR_PURCHASE` with `params.product` and, when the caller knows it, `params.lineNo`. Raised by `purchasing`
 * at validation; `ItemAccounts.fixInventory` raises it under the lock without a line.
 */
fun productNotForPurchase(
    code: String,
    lineNo: Int? = null,
): ApiException =
    ApiException(
        InvErrorCode.INV_PRODUCT_NOT_FOR_PURCHASE,
        listOfNotNull(
            "product" to code,
            lineNo?.let {
                "lineNo" to it
            },
        ).toMap(),
    )

/**
 * BR-INV-017: the refusal of a sale line whose product [code] is not available for sale, `INV_PRODUCT_NOT_FOR_SALE`, as
 * [productNotForPurchase]; `Products.shareServices` and `StockEntries.saleOut` raise it under the lock without a line.
 */
fun productNotForSale(
    code: String,
    lineNo: Int? = null,
): ApiException =
    ApiException(
        InvErrorCode.INV_PRODUCT_NOT_FOR_SALE,
        listOfNotNull(
            "product" to code,
            lineNo?.let {
                "lineNo" to it
            },
        ).toMap(),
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
     * `INV_PRODUCT_KIND_CHANGED` (`params.product`, the first in id order) when one is no longer a `SERVICIO` under the lock, and
     * since slice 12a-2 with `INV_PRODUCT_NOT_FOR_SALE` when one is no longer for sale (BR-INV-017).
     */
    fun shareServices(ids: Collection<UUID>)

    /**
     * BR-INV-024 (slice 12d, replacing `tierPrices`): the list price (cents, IVA included) of each of [quantities] at [branchId]:
     * the product's branch price when one is set there, else the tier the quantity reaches (the last whose `fromQuantity` is at or
     * below it; every product has the tier from 0, BR-INV-006), in the order of [quantities]; null for a product that is not the
     * tenant's. With them the company's rate of each segment (BR-SAL-024). Read without locks. Caller `sales` (UC-SAL-003: the default
     * price and `list_price`).
     */
    fun salePrices(
        branchId: UUID,
        quantities: List<Pair<UUID, Long>>,
    ): SalePrices
}

/** Where a list price comes from (BR-INV-024). */
enum class PriceSource { BRANCH, TIER }

/** One line's list price. */
data class SalePrice(
    val unitPrice: Long,
    val source: PriceSource,
)

/** [Products.salePrices]' answer: [lines] in the order asked, and the company's rate of each segment (BR-SAL-024). */
data class SalePrices(
    val lines: List<SalePrice?>,
    val rates: SegmentRates,
)

/** The customer segments that carry a discount rate (BR-SAL-024, T-PRICE stage 5); PUBLICO and ANTERIOR have none. */
enum class DiscountSegment { SOCIO, EMPLEADO, INSTITUCIONAL }

/** The company's discount rate of each segment, in basis points, 0 to 5 000 (UC-INV-027). */
data class SegmentRates(
    val socioBp: Int,
    val empleadoBp: Int,
    val institucionalBp: Int,
) {
    fun of(segment: DiscountSegment): Int =
        when (segment) {
            DiscountSegment.SOCIO -> socioBp
            DiscountSegment.EMPLEADO -> empleadoBp
            DiscountSegment.INSTITUCIONAL -> institucionalBp
        }

    /** BR-INV-026 (4-L a): the highest rate a store customer takes on its own, the SOCIO's or the EMPLEADO's. */
    fun store(): Int = maxOf(socioBp, empleadoBp)
}
