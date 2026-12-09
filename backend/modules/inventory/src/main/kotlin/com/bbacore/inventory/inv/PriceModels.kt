package com.bbacore.inventory.inv

import com.bbacore.inventory.api.CostSource
import com.bbacore.inventory.api.DiscountSegment
import com.bbacore.inventory.api.PriceSource
import com.bbacore.inventory.api.SegmentRates
import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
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

/** How a price was set (BR-INV-025 as revised, 4-K c): typed, or computed from a margin on a cost (BR-INV-040). */
internal enum class PriceMethod {
    TYPED,
    MARGIN,
}

/** A price computed from a margin (BR-INV-040): the margin, the cost's source and the cost it was taken on. */
internal data class MarginBasis(
    val marginBp: Int,
    val costSource: CostSource,
    val costBasis: Long,
)

@Schema(description = "The body of UC-INV-024")
internal data class BranchPriceRequest(
    @field:Schema(
        description = "`TYPED` (default) or `MARGIN`: the server computes the price from `marginBp` on the `costSource` (BR-INV-040)",
    )
    val method: PriceMethod?,
    @field:Schema(
        description = "Cents, IVA included, 1 or more; null removes the branch's price. Required with `TYPED`, refused with `MARGIN`",
        nullable = true,
    )
    val unitPrice: Long?,
    @field:Schema(description = "Basis points, 0 to 9 999; with `MARGIN` only") val marginBp: Int?,
    @field:Schema(description = "`AVERAGE` (the branch's average cost) or `LAST_PURCHASE`; with `MARGIN` only") val costSource: CostSource?,
    @field:Schema(description = "5 to 200 characters", minLength = 5, maxLength = 200) val reason: String,
    @field:Schema(description = "Save a price whose store-segment price falls below the average cost (BR-INV-026); default false")
    val confirmBelowCost: Boolean?,
)

@Schema(description = "The body of UC-INV-025")
internal data class PriceTiersRequest(
    @field:Schema(description = "`TYPED` (default) or `MARGIN`: the base price (the tier from 0) computed from `marginBp` (BR-INV-040)")
    val method: PriceMethod?,
    @field:Schema(
        description =
            "The new tiers: one from 0, distinct quantities, at most 10 (BR-INV-006). Required with `TYPED`; refused with `MARGIN`, " +
                "which replaces the tier from 0 and keeps the others",
    )
    val priceTiers: List<PriceTier>?,
    @field:Schema(description = "Basis points, 0 to 9 999; with `MARGIN` only") val marginBp: Int?,
    @field:Schema(
        description =
            "`AVERAGE` (the average over the branches the base price applies to with stock) or `LAST_PURCHASE`; with `MARGIN` only",
    )
    val costSource: CostSource?,
    @field:Schema(description = "5 to 200 characters", minLength = 5, maxLength = 200) val reason: String,
    @field:Schema(description = "Save tiers whose store-segment price falls below a branch's average cost (BR-INV-026); default false")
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
    @field:Schema(description = "Cents: round half up(listPrice × (10 000 − rate) / 10 000) at the store rate (BR-INV-026, 4-L a)")
    val storePrice: Long,
    @field:Schema(description = "Cents per unit at the branch; null without stock there, for a service, or without `stock_cost.read`")
    val averageCost: Long?,
    @field:Schema(
        description = "Basis points: (net − cost) ÷ net, net of IVA; null without a cost, without a price or without `stock_cost.read`",
    )
    val publicMarginBp: Long?,
    @field:Schema(description = "Basis points, as `publicMarginBp` for the store-segment price") val storeMarginBp: Long?,
    @field:Schema(description = "The last net purchase (BR-INV-028), any branch; null without one or without `stock_cost.read`")
    val lastPurchase: LastPurchaseRef?,
    @field:Schema(description = "Basis points: the public margin on the last net purchase; null as `publicMarginBp` or without one")
    val lastPurchaseMarginBp: Long?,
    @field:Schema(description = "`RED`, `YELLOW` or `GREEN` for `publicMarginBp` (BR-INV-027); null whenever that margin is")
    val light: MarginLight?,
    @field:Schema(description = "The light rule that applies to the product; null without `stock_cost.read`")
    val lightRule: EffectiveLightRule?,
)

@Schema(description = "A product's last net purchase (BR-INV-028)")
internal data class LastPurchaseRef(
    @field:Schema(description = "Cents per base unit: the line's base (without IVA when it is credited) per unit") val unitCost: Long,
    val date: LocalDate,
    @field:Schema(description = "The invoice's internal number; null without `supplier_invoice.read` (UC-INV-015's code)")
    val invoiceNumber: String?,
    @field:Schema(description = "The supplier's name on the invoice; null without `supplier_invoice.read`") val supplierName: String?,
)

@Schema(description = "UC-INV-023: a branch's price list")
internal data class SalePriceListResponse(
    val branch: BranchRef,
    @field:Schema(description = "The store rate in basis points: the higher of the SOCIO's and the EMPLEADO's (BR-INV-026, BR-SAL-024)")
    val storeDiscountBp: Int,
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
    @field:Schema(description = "`TYPED` or `MARGIN` (a row from before slice T-PRICE reads `TYPED`)") val method: PriceMethod,
    @field:Schema(description = "Basis points, for `MARGIN`; null otherwise or without `stock_cost.read`") val marginBp: Int?,
    @field:Schema(description = "`AVERAGE` or `LAST_PURCHASE`, for `MARGIN`; null otherwise") val costSource: CostSource?,
    @field:Schema(description = "Cents per unit the margin was taken on, for `MARGIN`; null otherwise or without `stock_cost.read`")
    val costBasis: Long?,
    @field:Schema(description = "The batch the row was published in, `MP-YYYY-NNNNNN` (BR-INV-040); null for a single change")
    val batchNumber: String?,
    val changedBy: PersonRef,
    val changedAt: Instant,
)

@Schema(description = "UC-INV-027: the pricing settings, one discount rate per segment (BR-SAL-024)")
internal data class PriceSettingsResponse(
    @field:Schema(description = "SOCIO, basis points, 0 to 5 000; 500 until changed") val socioBp: Int,
    @field:Schema(description = "EMPLEADO, basis points, 0 to 5 000; 0 until changed") val empleadoBp: Int,
    @field:Schema(description = "INSTITUCIONAL, basis points, 0 to 5 000; 0 until changed") val institucionalBp: Int,
    @field:Schema(description = "0 until the first change; any segment's change raises it") val version: Long,
    val updatedAt: Instant?,
    val updatedBy: UUID?,
    @field:Schema(description = "The latest changes of the rates, newest first (at most 50)") val changes: List<PriceSettingChangeResponse>,
) {
    fun rates() = SegmentRates(socioBp, empleadoBp, institucionalBp)
}

@Schema(description = "One change of a segment's rate (UC-INV-027)")
internal data class PriceSettingChangeResponse(
    val id: UUID,
    val segment: DiscountSegment,
    val beforeBp: Int,
    val afterBp: Int,
    val reason: String,
    val changedBy: PersonRef,
    val changedAt: Instant,
)

@Schema(description = "The body of UC-INV-028: one segment's rate")
internal data class PriceSettingsRequest(
    @field:Schema(description = "`SOCIO`, `EMPLEADO` or `INSTITUCIONAL`", allowableValues = ["SOCIO", "EMPLEADO", "INSTITUCIONAL"])
    val segment: String,
    @field:Schema(description = "Basis points, 0 to 5 000", minimum = "0", maximum = "5000") val rateBp: Int,
    @field:Schema(description = "5 to 200 characters", minLength = 5, maxLength = 200) val reason: String,
)
