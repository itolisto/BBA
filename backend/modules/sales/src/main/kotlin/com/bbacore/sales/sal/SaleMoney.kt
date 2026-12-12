package com.bbacore.sales.sal

import java.math.BigDecimal
import java.math.RoundingMode

/** A line's figures (UseCase-SAL.md, "Money and quantities"), cents. */
internal class LineFigures(
    val amount: Long,
    val discount: Long,
    val base: Long,
    val vat: Long,
    /** Slice 14f (BR-SAL-034): the line's share of the advances applied, IVA included, and of their base. */
    val advanceShare: Long = 0,
    val advanceBase: Long = 0,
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
        advance: Long = 0,
        advanceBase: Long = 0,
    ): List<LineFigures> {
        val subtotal = amounts.sum()
        require(discount in 0..subtotal) { "the discount is checked against the subtotal first" }
        val shares = allocate(amounts, discount)
        // Slice 14f (BR-SAL-034, BR-SAL-005 as widened): the advances applied shared among the lines' nets after the discount, by the
        // same rule, and their base among those shares; each line's net is its amount less both shares.
        val afterDiscount = amounts.indices.map { amounts[it] - shares[it] }
        require(advance in 0..afterDiscount.sum() && advanceBase in 0..advance) { "the advance is checked against the net first" }
        val advanceShares = allocate(afterDiscount, advance)
        val advanceBases = allocate(advanceShares, advanceBase)
        return amounts.indices.map { index ->
            val net = afterDiscount[index] - advanceShares[index]
            val base = if (exempt) net else baseOf(net, rateBp)
            LineFigures(amounts[index], shares[index], base, net - base, advanceShares[index], advanceBases[index])
        }
    }

    /**
     * BR-SAL-006's allocation: [total] shared among [weights] in proportion, each share rounded half up, the difference on the line
     * with the largest weight (the first of equals), no share above its weight (what does not fit moves to the next largest with
     * room).
     */
    fun allocate(
        weights: List<Long>,
        total: Long,
    ): List<Long> {
        val sum = weights.sum()
        require(total in 0..sum) { "a total up to the weights' sum always fits" }
        val shares =
            weights
                .map {
                    if (sum == 0L) {
                        0L
                    } else {
                        BigDecimal
                            .valueOf(total)
                            .multiply(BigDecimal.valueOf(it))
                            .divide(BigDecimal.valueOf(sum), 0, RoundingMode.HALF_UP)
                            .toLong()
                    }
                }.toMutableList()
        // The largest weight first, the first of equals before the later ones.
        val order = weights.indices.sortedWith(compareByDescending<Int> { weights[it] }.thenBy { it })
        var rest = total - shares.sum()
        for (index in order) {
            if (rest == 0L) break
            val room = if (rest > 0) weights[index] - shares[index] else shares[index]
            val moved = minOf(room, kotlin.math.abs(rest))
            shares[index] += if (rest > 0) moved else -moved
            rest += if (rest > 0) -moved else moved
        }
        check(rest == 0L) { "a total up to the weights' sum always fits" }
        return shares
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
