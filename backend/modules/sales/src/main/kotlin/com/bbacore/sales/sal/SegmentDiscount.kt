package com.bbacore.sales.sal

import com.bbacore.inventory.api.DiscountSegment
import com.bbacore.inventory.api.SegmentRates

/** The discount a sale takes from its customer's segment (BR-SAL-024): the segment's name and its rate in force, basis points. */
internal data class SegmentDiscount(
    val segment: String,
    val rateBp: Int,
)

/**
 * BR-SAL-024 (T-PRICE stage 5): the discount of a customer's [segment] on a sale, or null when it takes none. The one place that
 * decides it, from what the server holds (never a flag the screen sends): the customer's segment, whether the sale is [counted]
 * in its issuer's cash session (a sale in Caja or by card, and a SOCIO's credit sale, BR-POS-004) and the company's [rates].
 *
 * - SOCIO and EMPLEADO: only on a sale counted in a cash session (c-65 c: the discount is at the till).
 * - INSTITUCIONAL: on any sale, counted or not (user decision, 2026-12-08).
 * - PUBLICO, ANTERIOR: never. A segment whose rate is 0 takes none either: the sale is then none or manual, as with no rate.
 */
internal fun segmentDiscountOf(
    segment: String,
    counted: Boolean,
    rates: SegmentRates,
): SegmentDiscount? {
    val which = DiscountSegment.entries.firstOrNull { it.name == segment } ?: return null
    if (which != DiscountSegment.INSTITUCIONAL && !counted) return null
    val rate = rates.of(which)
    return if (rate > 0) SegmentDiscount(segment, rate) else null
}
