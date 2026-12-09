package com.bbacore.inventory.inv

import com.bbacore.inventory.api.CostSource
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

/** One product's line of a batch as asked (UC-INV-042), or its typed price in a preview (UC-INV-041). */
internal data class BatchLineAsk(
    val productId: UUID,
    val version: Long?,
    val unitPrice: Long?,
    val ask: MarginAsk?,
)

/** UC-INV-041's selection: [productIds], or a catalogue [nodeId] and a search [q]. */
internal data class BatchSelection(
    val productIds: List<UUID>?,
    val nodeId: UUID?,
    val q: String?,
)

@Schema(description = "A typed price of a preview's line (UC-INV-041)")
internal data class BatchPrice(
    val productId: UUID,
    @field:Schema(description = "Cents, IVA included, 1 to 99 999 999 999") val unitPrice: Long,
)

@Schema(description = "The body of UC-INV-041")
internal data class PriceBatchPreviewRequest(
    @field:Schema(description = "The branch whose prices the batch sets; null or absent for the base list", nullable = true)
    val branchId: UUID?,
    @field:Schema(description = "`TYPED` or `MARGIN` (BR-INV-040), for every line") val method: PriceMethod,
    @field:Schema(description = "Basis points, 0 to 9 999; with `MARGIN` only") val marginBp: Int?,
    @field:Schema(description = "`AVERAGE` or `LAST_PURCHASE`; with `MARGIN` only") val costSource: CostSource?,
    @field:Schema(description = "The products, 1 to 500; not with `nodeId` or `q`") val productIds: List<UUID>?,
    @field:Schema(description = "A class, family or subfamily: its products and those of the nodes under it") val nodeId: UUID?,
    @field:Schema(description = "Code, name or barcode, up to 50 characters", maxLength = 50) val q: String?,
    @field:Schema(description = "With `TYPED`: the prices typed so far, up to 500; a line without one is proposed at its current price")
    val prices: List<BatchPrice>?,
)

@Schema(description = "One line of a batch's preview (UC-INV-041)")
internal data class PriceBatchPreviewLine(
    val product: PricedProduct,
    @field:Schema(description = "What UC-INV-042 checks: the branch price's version (0 when none), or the product's for the base list")
    val version: Long,
    @field:Schema(description = "Cents, IVA included: the list's price now (the branch's own, else the base; the base for the base list)")
    val currentPrice: Long,
    @field:Schema(description = "Cents, IVA included; null when the line has a problem") val proposedPrice: Long?,
    @field:Schema(description = "With `MARGIN`: the cost the margin is taken on, cents per unit") val costBasis: Long?,
    @field:Schema(
        description = "Cents per unit: the branch's average cost, or for the base list the average where it applies; null without stock",
    )
    val averageCost: Long?,
    val lastPurchase: LastPurchaseRef?,
    @field:Schema(description = "Cents: the proposed price net of IVA (BR-SAL-005)") val netPrice: Long?,
    @field:Schema(description = "Cents per unit: the net less the average cost; null without a cost") val gain: Long?,
    @field:Schema(description = "Basis points: (net − average cost) ÷ net; null without a cost") val marginBp: Long?,
    @field:Schema(description = "`RED`, `YELLOW` or `GREEN` for `marginBp` (BR-INV-027)") val light: MarginLight?,
    @field:Schema(description = "The store-segment price net of IVA falls below the average cost (BR-INV-026)") val belowCost: Boolean,
    @field:Schema(
        description =
            "Why the line has no proposed price: `RESOURCE_NOT_FOUND`, `INV_PRODUCT_NOT_FOR_SALE`, `INV_MARGIN_COST_MISSING`, " +
                "`VALIDATION_FAILED` (the margin's price above the highest price); null when it has one",
    )
    val problem: String?,
)

@Schema(description = "UC-INV-041's answer")
internal data class PriceBatchPreviewResponse(
    @field:Schema(description = "The branch; null for the base list") val branch: BranchRef?,
    @field:Schema(description = "The IVA rate in force today, basis points") val vatRateBp: Int?,
    val method: PriceMethod,
    val marginBp: Int?,
    val costSource: CostSource?,
    @field:Schema(description = "In product code order") val lines: List<PriceBatchPreviewLine>,
    val lineCount: Int,
    val belowCostCount: Int,
    val problemCount: Int,
)

@Schema(description = "One line of UC-INV-042's body")
internal data class PriceBatchLineRequest(
    val productId: UUID,
    @field:Schema(description = "As UC-INV-041 answered it: the branch price's (0 when none), or the product's for the base list")
    val version: Long,
    @field:Schema(description = "`TYPED` (default) or `MARGIN`") val method: PriceMethod?,
    @field:Schema(description = "Cents, IVA included, 1 to 99 999 999 999; with `TYPED` only") val unitPrice: Long?,
    @field:Schema(description = "Basis points, 0 to 9 999; with `MARGIN` only") val marginBp: Int?,
    @field:Schema(description = "`AVERAGE` or `LAST_PURCHASE`; with `MARGIN` only") val costSource: CostSource?,
)

@Schema(description = "The body of UC-INV-042")
internal data class PriceBatchRequest(
    @field:Schema(description = "The branch whose prices the batch sets; null or absent for the base list", nullable = true)
    val branchId: UUID?,
    @field:Schema(description = "5 to 200 characters, one line; the reason of every line", minLength = 5, maxLength = 200)
    val reason: String,
    @field:Schema(description = "Publish the lines whose store-segment price falls below the average cost (BR-INV-026); default false")
    val confirmBelowCost: Boolean?,
    @field:Schema(description = "1 to 500, one per product") val lines: List<PriceBatchLineRequest>,
)

@Schema(description = "One line of a published batch")
internal data class PriceBatchLine(
    val product: PricedProduct,
    @field:Schema(description = "Cents: the list's price before (the branch's own, else none; the base for the base list)")
    val before: Long?,
    @field:Schema(description = "Cents: the price set") val after: Long,
    @field:Schema(description = "The new version: the branch price's, or the product's for the base list") val version: Long,
    val method: PriceMethod,
    val belowCost: Boolean,
)

@Schema(description = "UC-INV-042's answer: the batch as published")
internal data class PriceBatchResponse(
    val id: UUID,
    @field:Schema(description = "`MP-YYYY-NNNNNN` (BR-NUM-002)") val number: String,
    @field:Schema(description = "The branch; null for the base list") val branch: BranchRef?,
    val reason: String,
    val lineCount: Int,
    val belowCostCount: Int,
    @field:Schema(description = "In the order sent") val lines: List<PriceBatchLine>,
    val createdBy: PersonRef,
    val createdAt: Instant,
)
