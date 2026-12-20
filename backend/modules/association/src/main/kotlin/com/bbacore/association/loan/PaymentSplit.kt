package com.bbacore.association.loan

import java.time.LocalDate

/** An instalment's unpaid part: what is still owed of an instalment that was taken (BR-ASO-023). */
internal data class Owed(
    val instalment: Int,
    val dueOn: LocalDate,
    val interest: Long,
    val capital: Long,
)

/** One line of a payment's split: [instalment] is null for the part of an extra payment that reduces the plan. */
internal data class SplitLine(
    val instalment: Int?,
    val interest: Long,
    val capital: Long,
)

/** A loan's standing: the balance (owed capital inside it), the interest due, the arrears and the instalments taken. */
internal data class Standing(
    val balance: Long,
    val interestDue: Long,
    val arrears: Long,
    val taken: Int,
)

/** What a payment does: what was paid, its lines, what is still owed after it and the standing after it. */
internal data class SplitResult(
    val interest: Long,
    val capital: Long,
    val lines: List<SplitLine>,
    val carryAfter: List<Owed>,
    val after: Standing,
)

/**
 * BR-ASO-023: the split of a payment and the standing after it, computed once here (the database re-proves it per instalment). Interest
 * first, oldest instalment first, then capital, oldest first; what goes unpaid stays owed (the arrears) with no penalty. An extra capital
 * payment pays no interest: owed capital oldest first, then the rest reduces the plan (a line with no instalment). Integer cents only.
 */
internal object PaymentSplit {
    /**
     * [before] is the loan's standing, [owedBefore] the instalments owed after its last live payment and [taking] the instalment this
     * payment takes (a `CUOTA` or a lot's row; null for a recovery or an extra payment). [amount] must be at most what the kind may take;
     * the caller has checked it.
     */
    fun apply(
        extra: Boolean,
        amount: Long,
        before: Standing,
        owedBefore: List<Owed>,
        taking: Owed?,
    ): SplitResult {
        require(amount >= 0) { "a lot's zero deduction is a payment of zero (BR-ASO-026); never a negative one" }
        val owed = (owedBefore + listOfNotNull(taking)).sortedBy { it.instalment }
        val interestPaid = LongArray(owed.size)
        val capitalPaid = LongArray(owed.size)
        var left = amount
        var plan = 0L
        if (!extra) {
            for (i in owed.indices) {
                val pay = minOf(left, owed[i].interest)
                interestPaid[i] = pay
                left -= pay
            }
        }
        for (i in owed.indices) {
            val pay = minOf(left, owed[i].capital)
            capitalPaid[i] = pay
            left -= pay
        }
        if (extra) {
            plan = left
            left = 0
        }
        require(left == 0L) { "the payment is at most what is owed" }
        val lines = ArrayList<SplitLine>()
        val carry = ArrayList<Owed>()
        for (i in owed.indices) {
            if (interestPaid[i] + capitalPaid[i] > 0) lines += SplitLine(owed[i].instalment, interestPaid[i], capitalPaid[i])
            val interest = owed[i].interest - interestPaid[i]
            val capital = owed[i].capital - capitalPaid[i]
            if (interest + capital > 0) carry += Owed(owed[i].instalment, owed[i].dueOn, interest, capital)
        }
        if (plan > 0) lines += SplitLine(null, 0, plan)
        val interestTotal = interestPaid.sum()
        val capitalTotal = capitalPaid.sum() + plan
        val interestDue = carry.sumOf { it.interest }
        val after =
            Standing(
                balance = before.balance - capitalTotal,
                interestDue = interestDue,
                arrears = carry.sumOf { it.interest + it.capital },
                taken = before.taken + if (taking != null) 1 else 0,
            )
        return SplitResult(interestTotal, capitalTotal, lines, carry, after)
    }
}
