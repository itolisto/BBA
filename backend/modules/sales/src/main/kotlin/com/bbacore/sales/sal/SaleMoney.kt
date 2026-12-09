package com.bbacore.sales.sal

import java.math.BigDecimal
import java.math.RoundingMode

/** A line's figures (UseCase-SAL.md, "Money and quantities"), cents. */
internal class LineFigures(
    val amount: Long,
    val discount: Long,
    val base: Long,
    val vat: Long,
)

/** The arithmetic of a sale (BR-SAL-005, BR-SAL-006), in exact integers: cents and thousandths (ADR-0005). */
internal object SaleMoney {
    /** Step 1: quantity (thousandths) times the unit price (cents) over 1 000, rounded half up, exact (the database's column). */
    fun amountOf(
        quantity: Long,
        unitPrice: Long,
    ): BigDecimal = BigDecimal.valueOf(quantity).multiply(BigDecimal.valueOf(unitPrice)).divide(THOUSAND, 0, RoundingMode.HALF_UP)

    /**
     * BR-SAL-024 (T-PRICE stage 5; the associate's of slice 12d before it): the segment discount of a [subtotal] (cents) at
     * [rateBp], round half up(subtotal x rate / 10 000), exact; the database's `sale_discount_shape_ck` computes the same.
     */
    fun segmentDiscount(
        subtotal: Long,
        rateBp: Int,
    ): Long =
        BigDecimal
            .valueOf(subtotal)
            .multiply(BigDecimal.valueOf(rateBp.toLong()))
            .divide(TEN_THOUSAND, 0, RoundingMode.HALF_UP)
            .toLong()

    /**
     * Steps 2 to 4: the header [discount] shared among [amounts] in proportion, each share rounded half up, the difference to the
     * header discount on the line with the largest amount (the first of equals), no share above its line's amount (what does not fit
     * moves to the next largest line with room); then each line's net split at [rateBp], or no IVA when [exempt].
     */
    fun split(
        amounts: List<Long>,
        discount: Long,
        rateBp: Int,
        exempt: Boolean,
    ): List<LineFigures> {
        val subtotal = amounts.sum()
        require(discount in 0..subtotal) { "the discount is checked against the subtotal first" }
        val shares =
            amounts
                .map {
                    if (subtotal == 0L) {
                        0L
                    } else {
                        BigDecimal
                            .valueOf(discount)
                            .multiply(BigDecimal.valueOf(it))
                            .divide(BigDecimal.valueOf(subtotal), 0, RoundingMode.HALF_UP)
                            .toLong()
                    }
                }.toMutableList()
        // The largest amount first, the first of equals before the later ones.
        val order = amounts.indices.sortedWith(compareByDescending<Int> { amounts[it] }.thenBy { it })
        var rest = discount - shares.sum()
        for (index in order) {
            if (rest == 0L) break
            val room = if (rest > 0) amounts[index] - shares[index] else shares[index]
            val moved = minOf(room, kotlin.math.abs(rest))
            shares[index] += if (rest > 0) moved else -moved
            rest += if (rest > 0) -moved else moved
        }
        check(rest == 0L) { "a discount up to the subtotal always fits" }
        return amounts.indices.map { index ->
            val net = amounts[index] - shares[index]
            val base = if (exempt) net else baseOf(net, rateBp)
            LineFigures(amounts[index], shares[index], base, net - base)
        }
    }

    /** round half up(net × 10 000 / (10 000 + rate)), exact for a net up to 10^12 cents. */
    fun baseOf(
        net: Long,
        rateBp: Int,
    ): Long {
        val divisor = 10_000L + rateBp
        return (2 * net * 10_000L + divisor) / (2 * divisor)
    }

    private val THOUSAND = BigDecimal.valueOf(1000)
    private val TEN_THOUSAND = BigDecimal.valueOf(10_000)
}
