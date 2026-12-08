package com.bbacore.inventory.api

import java.time.LocalDate
import java.util.UUID

/** The cost a margin is taken on (BR-INV-040): the branch's average (BR-INV-001), or the last net purchase (BR-INV-028). */
enum class CostSource {
    AVERAGE,
    LAST_PURCHASE,
}

/**
 * A product's last net purchase (BR-INV-028): the latest live supplier-invoice inventory line naming it, from any branch, by
 * invoice date, then number, then line number. [unitCost] is the line's base (the value its stock entered at, BR-INV-011) per base
 * unit, cents, half away from zero. [invoiceNumber] and [supplierName] are purchasing's data: null unless the asker holds
 * `supplier_invoice.read`, the code of a product's purchase history (UC-INV-015; security review of T-PRICE stage 1).
 */
data class LastPurchase(
    val productId: UUID,
    val unitCost: Long,
    val date: LocalDate,
    val invoiceNumber: String?,
    val supplierName: String?,
)

/**
 * Implemented by `purchasing`, whose supplier invoice lines hold the purchases (the pattern of [ProductHistory]); asked by the price
 * list (UC-INV-023) once per page of products, and by a margin priced on the last purchase (UC-INV-024, UC-INV-025, the batches).
 * It joins the caller's transaction and locks nothing. Never the import landed cost (slice 16), never a typed reference cost.
 */
interface LastPurchases {
    /**
     * The last net purchase of each product among [productIds] that has one; one statement. [permissions] are the asker's: the
     * implementation decides what it reveals (the invoice's number and the supplier's name for `supplier_invoice.read` only), as
     * `partners.api.SupplierHolds` does; a caller that needs only the cost passes none.
     */
    fun of(
        productIds: Collection<UUID>,
        permissions: Set<String>,
    ): Map<UUID, LastPurchase>
}

/** BR-INV-040: the price a margin gives on a cost, the one formula every module uses (the batches, the margins per family). */
object MarginPricing {
    const val BP = 10_000L
    const val MAX_MARGIN_BP = 9_999

    /**
     * ceil(cost × (10 000 + IVA) / (10 000 − margin)) cents, IVA included, for a margin of 0 to 9 999 bp on a cost in cents per
     * unit: the price whose net (BR-SAL-005's split) leaves that margin over the cost, rounded up to the cent (V231 `targetPrice`).
     */
    fun priceFor(
        cost: Long,
        marginBp: Int,
        vatBp: Int,
    ): Long {
        require(marginBp in 0..MAX_MARGIN_BP) { "a margin is 0 to 9 999 basis points" }
        require(cost >= 0 && vatBp >= 0)
        val numerator = cost * (BP + vatBp)
        val denominator = BP - marginBp
        return (numerator + denominator - 1) / denominator
    }
}
