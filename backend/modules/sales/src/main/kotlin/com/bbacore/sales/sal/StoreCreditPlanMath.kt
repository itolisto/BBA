package com.bbacore.sales.sal

import java.time.YearMonth

/** One line of an associate's store-credit schedule (UC-SAL-047): [group] `AB` or `SO`, instalment [no] of [of], due in [month]. */
internal data class ScheduledLine(
    val group: String,
    val no: Int,
    val of: Int,
    val month: YearMonth,
    val amount: Long,
)

/** BR-SAL-046: the arithmetic of a plan (V270 `calendario`, L28766-28771). Pure. */
internal object StoreCreditPlanMath {
    /**
     * The schedule of a sale: Abarrotes due whole in [firstMonth] (never in instalments, decision B2); Souvenirs in [instalments]
     * monthly instalments from [firstMonth], each Souvenirs ÷ n rounded down and the remainder adding one cent to each of the first
     * instalments (L28768). Souvenirs with no [instalments] (pending) have no lines yet. A line of 0 is left out.
     */
    fun schedule(
        groceries: Long,
        souvenirs: Long,
        instalments: Int?,
        firstMonth: YearMonth,
    ): List<ScheduledLine> {
        val lines = mutableListOf<ScheduledLine>()
        if (groceries > 0) lines += ScheduledLine(AB, 1, 1, firstMonth, groceries)
        if (instalments != null && souvenirs > 0) {
            val base = souvenirs / instalments
            val remainder = (souvenirs % instalments).toInt()
            for (index in 0 until instalments) {
                val amount = base + if (index < remainder) 1 else 0
                if (amount > 0) lines += ScheduledLine(SO, index + 1, instalments, firstMonth.plusMonths(index.toLong()), amount)
            }
        }
        return lines
    }

    const val AB = "AB"
    const val SO = "SO"
}
