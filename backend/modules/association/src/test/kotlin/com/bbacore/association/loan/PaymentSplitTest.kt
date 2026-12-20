package com.bbacore.association.loan

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.LocalDate
import java.util.Random

/** BR-ASO-023: the split of a payment, on synthetic figures. Interest first and oldest first, then capital, extra payments pay no interest. */
class PaymentSplitTest {
    private val day = LocalDate.of(2027, 1, 30)

    private fun owed(
        n: Int,
        interest: Long,
        capital: Long,
    ) = Owed(n, day.plusMonths(n.toLong()), interest, capital)

    private val start = Standing(balance = 1_200_000, interestDue = 0, arrears = 0, taken = 0)

    @Test
    fun `an instalment in full leaves nothing owed`() {
        val r = PaymentSplit.apply(false, 112_000, start, emptyList(), owed(1, 12_000, 100_000))
        assertEquals(12_000, r.interest)
        assertEquals(100_000, r.capital)
        assertEquals(listOf(SplitLine(1, 12_000, 100_000)), r.lines)
        assertTrue(r.carryAfter.isEmpty())
        assertEquals(Standing(1_100_000, 0, 0, 1), r.after)
    }

    @Test
    fun `less than the interest leaves interest and all the capital owed`() {
        val r = PaymentSplit.apply(false, 10_000, start, emptyList(), owed(1, 12_000, 100_000))
        assertEquals(10_000, r.interest)
        assertEquals(0, r.capital)
        assertEquals(listOf(owed(1, 2_000, 100_000)), r.carryAfter)
        assertEquals(Standing(1_200_000, 2_000, 102_000, 1), r.after)
    }

    @Test
    fun `a recovery pays the oldest interest first, then the oldest capital`() {
        val owedBefore = listOf(owed(1, 2_000, 100_000), owed(2, 0, 30_000))
        val before = Standing(1_200_000, 2_000, 132_000, 2)
        val r = PaymentSplit.apply(false, 52_000, before, owedBefore, null)
        assertEquals(listOf(SplitLine(1, 2_000, 50_000)), r.lines)
        assertEquals(listOf(owed(1, 0, 50_000), owed(2, 0, 30_000)), r.carryAfter)
        assertEquals(Standing(1_150_000, 0, 80_000, 2), r.after)
    }

    @Test
    fun `an extra payment pays owed capital first and the rest reduces the plan with no interest`() {
        val owedBefore = listOf(owed(1, 0, 20_000))
        val before = Standing(1_180_000, 0, 20_000, 1)
        val r = PaymentSplit.apply(true, 120_000, before, owedBefore, null)
        assertEquals(0, r.interest)
        assertEquals(120_000, r.capital)
        assertEquals(listOf(SplitLine(1, 0, 20_000), SplitLine(null, 0, 100_000)), r.lines)
        assertEquals(Standing(1_060_000, 0, 0, 1), r.after)
    }

    @Test
    fun `a payment above what is owed is a caller's bug`() {
        assertThrows<IllegalArgumentException> { PaymentSplit.apply(false, 5, start, emptyList(), owed(1, 1, 1)) }
        assertThrows<IllegalArgumentException> { PaymentSplit.apply(false, -1, start, emptyList(), owed(1, 1, 1)) }
    }

    @Test
    fun `a lot's zero deduction is a payment of zero that takes its instalment`() {
        val taking = owed(1, 12_000, 100_000)
        val r = PaymentSplit.apply(false, 0, start, emptyList(), taking)
        assertEquals(0, r.interest)
        assertEquals(0, r.capital)
        assertEquals(emptyList<SplitLine>(), r.lines)
        assertEquals(1, r.after.taken)
        assertEquals(1_200_000, r.after.balance)
        assertEquals(112_000, r.after.arrears)
        assertEquals(12_000, r.after.interestDue)
    }

    @Test
    fun `the lines add up to the amount and the balance moves by the capital, on random splits`() {
        val random = Random(20261220)
        repeat(500) {
            val owedBefore = (1..random.nextInt(4)).map { owed(it, random.nextInt(5_000).toLong(), random.nextInt(50_000).toLong()) }
            val taking = owed(owedBefore.size + 1, random.nextInt(5_000).toLong() + 1, random.nextInt(50_000).toLong() + 1)
            val total = owedBefore.sumOf { it.interest + it.capital } + taking.interest + taking.capital
            val amount = 1 + random.nextInt(total.toInt()).toLong()
            val r = PaymentSplit.apply(false, amount, start, owedBefore, taking)
            assertEquals(amount, r.lines.sumOf { it.interest + it.capital })
            assertEquals(amount, r.interest + r.capital)
            assertEquals(start.balance - r.capital, r.after.balance)
            assertEquals(total - amount, r.after.arrears)
        }
    }
}
