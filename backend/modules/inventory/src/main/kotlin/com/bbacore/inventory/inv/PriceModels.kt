package com.bbacore.inventory.inv

import com.bbacore.inventory.api.PriceSource
import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

@Schema(description = "A product's price at one branch (BR-INV-024, slice 12d)")
internal data class BranchPrice(
    val branch: BranchRef,
    @field:Schema(description = "Cents, IVA included") val unitPrice: Long,
    @field:Schema(description = "The row's version, for the `If-Match` of UC-INV-024") val version: Long,
    val updatedAt: Instant,
    val updatedBy: UUID,
)

@Schema(description = "UC-INV-024's answer: the price at the branch after the change")
internal data class BranchPriceResponse(
    val productId: UUID,
    val branch: BranchRef,
    @field:Schema(description = "Cents, IVA included; null when the branch has no price of its own (the tiers apply there)")
    val unitPrice: Long?,
    @field:Schema(description = "The row's version; 0 when there is none") val version: Long,
    @field:Schema(
        description =
            "Saved below the average cost (BR-INV-026); false when nothing was saved; null without `stock_cost.read` " +
                "(a service's price, the one a user without it may set)",
    )
    val belowCost: Boolean?,
)

@Schema(description = "The body of UC-INV-024")
internal data class BranchPriceRequest(
    @field:Schema(description = "Cents, IVA included, 1 or more; null removes the branch's price", nullable = true)
    val unitPrice: Long?,
    @field:Schema(description = "5 to 200 characters", minLength = 5, maxLength = 200) val reason: String,
    @field:Schema(description = "Save a price whose associate price falls below the average cost (BR-INV-026); default false")
    val confirmBelowCost: Boolean?,
)

@Schema(description = "The body of UC-INV-025")
internal data class PriceTiersRequest(
    @field:Schema(description = "The new tiers: one from 0, distinct quantities, at most 10 (BR-INV-006)")
    val priceTiers: List<PriceTier>,
    @field:Schema(description = "5 to 200 characters", minLength = 5, maxLength = 200) val reason: String,
    @field:Schema(description = "Save tiers whose associate price falls below a branch's average cost (BR-INV-026); default false")
    val confirmBelowCost: Boolean?,
)

@Schema(description = "A product in a branch's price list")
internal data class PricedProduct(
    val id: UUID,
    val code: String,
    val name: String,
    val kind: ProductKind,
    val unit: String,
)

@Schema(description = "One product of a branch's price list (UC-INV-023)")
internal data class SalePriceItem(
    val product: PricedProduct,
    @field:Schema(description = "Cents, IVA included: the branch's price, else the tier from 0; 0 is \"Sin precio\"") val listPrice: Long,
    @field:Schema(description = "`BRANCH` or `TIER` (BR-INV-024)") val source: PriceSource,
    @field:Schema(description = "True when the product has tiers above the base; they apply where the branch has no price") val tiered:
        Boolean,
    @field:Schema(
        description = "The branch price's version for UC-INV-024's `If-Match`; 0 when the branch has none",
    ) val branchPriceVersion: Long,
    @field:Schema(description = "Cents: round half up(listPrice × (10 000 − rate) / 10 000) (BR-SAL-024)") val associatePrice: Long,
    @field:Schema(description = "Cents per unit at the branch; null without stock there, for a service, or without `stock_cost.read`")
    val averageCost: Long?,
    @field:Schema(
        description = "Basis points: (net − cost) ÷ net, net of IVA; null without a cost, without a price or without `stock_cost.read`",
    )
    val publicMarginBp: Long?,
    @field:Schema(description = "Basis points, as `publicMarginBp` for the associate price") val associateMarginBp: Long?,
)

@Schema(description = "UC-INV-023: a branch's price list")
internal data class SalePriceListResponse(
    val branch: BranchRef,
    @field:Schema(description = "The associate rate in basis points (BR-SAL-024)") val associateDiscountBp: Int,
    @field:Schema(description = "The IVA rate in force today, basis points; null before the first rate (no margins then)") val vatRateBp:
        Int?,
    val items: List<SalePriceItem>,
    val page: PageInfo,
)

@Schema(description = "One row of the price history (UC-INV-026, BR-INV-025)")
internal data class PriceChangeResponse(
    val id: UUID,
    val product: PricedProduct,
    @field:Schema(description = "The branch whose price changed; null for the base and tier prices") val branch: BranchRef?,
    @field:Schema(description = "The prices before; empty when there were none") val before: List<PriceTier>,
    @field:Schema(description = "The prices after; empty when the branch's price was removed") val after: List<PriceTier>,
    @field:Schema(description = "Null only on the row a product's creation wrote") val reason: String?,
    @field:Schema(description = "Saved below the average cost (BR-INV-026); null without `stock_cost.read`") val belowCost: Boolean?,
    @field:Schema(description = "Cents per unit at the branch then; null without stock, on a base change, or without `stock_cost.read`")
    val averageCost: Long?,
    val changedBy: PersonRef,
    val changedAt: Instant,
)

@Schema(description = "UC-INV-027: the pricing settings")
internal data class PriceSettingsResponse(
    @field:Schema(description = "Basis points, 0 to 5 000; 500 until changed (BR-SAL-024)") val associateDiscountBp: Int,
    @field:Schema(description = "0 until the first change") val version: Long,
    val updatedAt: Instant?,
    val updatedBy: UUID?,
)

@Schema(description = "The body of UC-INV-028")
internal data class PriceSettingsRequest(
    @field:Schema(description = "Basis points, 0 to 5 000", minimum = "0", maximum = "5000") val associateDiscountBp: Int,
)
