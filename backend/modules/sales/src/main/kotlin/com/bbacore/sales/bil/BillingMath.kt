package com.bbacore.sales.bil

import com.bbacore.partners.api.ContractLineRef
import com.bbacore.sales.sal.SaleMoney
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.UUID

/** A quincena of a `QUINCENAL` contract (BR-PRL-021's halves): the 1st to the 15th, the 16th to the month's end. */
internal enum class Half { Q1, Q2 }

/** The billing frequencies of a contract (BR-BIL-005). */
internal object Frequency {
    const val QUINCENAL = "QUINCENAL"
    const val MENSUAL = "MENSUAL"
}

/** The kinds of a pre-invoice's line (BR-BIL-008). */
internal enum class BillLineKind { PUESTO, RENTA, ADICIONAL }

/**
 * A billing period (BR-BIL-008): a quincena for a `QUINCENAL` contract, the whole month for a `MENSUAL` one. Its end is the
 * invoice date (BR-BIL-003).
 */
internal data class BillingPeriod(
    val frequency: String,
    val start: LocalDate,
    val end: LocalDate,
) {
    val quincena: Boolean get() = frequency == Frequency.QUINCENAL

    /** "Servicios de seguridad {dd/MM/yyyy} al {dd/MM/yyyy} · {reference}" (UC-BIL-004 step 5), at most 200 characters. */
    fun description(reference: String): String = "Servicios de seguridad ${start.format(DMY)} al ${end.format(DMY)} · $reference".take(200)

    companion object {
        private val DMY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")

        /** [half] given: that quincena of a `QUINCENAL` contract; null: the whole month of a `MENSUAL` one. */
        fun of(
            month: YearMonth,
            half: Half?,
        ): BillingPeriod =
            when (half) {
                Half.Q1 -> BillingPeriod(Frequency.QUINCENAL, month.atDay(1), month.atDay(15))
                Half.Q2 -> BillingPeriod(Frequency.QUINCENAL, month.atDay(16), month.atEndOfMonth())
                null -> BillingPeriod(Frequency.MENSUAL, month.atDay(1), month.atEndOfMonth())
            }

        /** The period of a stored pre-invoice: a quincena unless it is the whole month. */
        fun stored(
            start: LocalDate,
            end: LocalDate,
        ): BillingPeriod {
            val month = YearMonth.from(start)
            val whole = start.dayOfMonth == 1 && end == month.atEndOfMonth()
            return BillingPeriod(if (whole) Frequency.MENSUAL else Frequency.QUINCENAL, start, end)
        }
    }
}

/** A post's verified hours of a period (thousandths): every `TURNO` and `RELEVO`, and the `RELEVO` among them (BR-BIL-001). */
internal data class PostHours(
    val verified: Long,
    val relief: Long,
)

/** One line computed (BR-BIL-008), as `billing_bill_line` stores it; hours in thousandths, money in cents. */
internal data class ComputedLine(
    val lineNo: Int,
    val contractLineId: UUID,
    val kind: BillLineKind,
    val contractedHours: Long?,
    val verifiedHours: Long?,
    val reliefHours: Long?,
    val extraHours: Long?,
    val billableHours: Long,
    val rate: Long,
    val amount: Long,
    val base: Long,
    val vat: Long,
)

/**
 * The arithmetic of batch billing (BR-BIL-001, BR-BIL-007, BR-BIL-008, BR-SAL-005), exact integers (ADR-0005), with no Spring and no
 * database: UC-BIL-004 and UC-BIL-008 compute their lines here, UC-BIL-007 its corrected figures, UC-BIL-012 its coverage.
 */
internal object BillingMath {
    /** round half up([numerator] / [denominator]) for a numerator of 0 or more. */
    fun halfUp(
        numerator: Long,
        denominator: Long,
    ): Long = Math.addExact(Math.multiplyExact(2L, numerator), denominator) / Math.multiplyExact(2L, denominator)

    /** A post's contracted hours of the period: its monthly hours, half of them (round half up) for a quincena (BR-BIL-001). */
    fun contracted(
        monthlyHours: Long,
        period: BillingPeriod,
    ): Long = if (period.quincena) halfUp(monthlyHours, 2) else monthlyHours

    /** BR-BIL-008: round half up(billable hours (thousandths) x rate (cents) / 1 000), the database's own check. */
    fun amount(
        billableHours: Long,
        rate: Long,
    ): Long = SaleMoney.amountOf(billableHours, rate).toLong()

    /** BR-SAL-005: the amount includes IVA; its base backed out at [rateBp], round half up; all base when [exempt]. */
    fun split(
        amount: Long,
        rateBp: Int,
        exempt: Boolean,
    ): Pair<Long, Long> {
        val base = if (exempt) amount else SaleMoney.baseOf(amount, rateBp)
        return base to amount - base
    }

    /** BR-BIL-007: an extras line bills the lesser of the extras and the verified hours beyond the contracted ones, never below 0. */
    fun extrasBound(
        extraHours: Long,
        verifiedHours: Long,
        contractedHours: Long,
    ): Long = minOf(extraHours, maxOf(0L, verifiedHours - contractedHours))

    /** Whether the line and its contract are in force on some day of the period (null dates open). */
    fun inForceOver(
        line: ContractLineRef,
        period: BillingPeriod,
    ): Boolean = overlaps(line.validFrom, line.validTo, period) && overlaps(line.contractValidFrom, line.contractValidTo, period)

    private fun overlaps(
        from: LocalDate?,
        to: LocalDate?,
        period: BillingPeriod,
    ): Boolean = (from == null || !from.isAfter(period.end)) && (to == null || !to.isBefore(period.start))

    /**
     * UC-BIL-004 step 5 for one contract: [lines] are its lines in force over the period, [rates] their rates in force at its end,
     * [hours] the posts' verified hours, [extras] the extras' hours of each post. A post's line bills min(verified, contracted); a
     * rental its quantity; a post with extras gets an `ADICIONAL` line when its bound is above 0 (else no line, its extras still billed
     * with the pre-invoice: the decision of 2026-12-11). Posts and rentals in their number order, then the extras lines.
     */
    fun lines(
        period: BillingPeriod,
        lines: List<ContractLineRef>,
        rates: Map<UUID, Long>,
        hours: Map<UUID, PostHours>,
        extras: Map<UUID, Long>,
        vatRateBp: Int,
        exempt: Boolean,
    ): List<ComputedLine> {
        val ordered = lines.sortedBy { it.number }
        val out = mutableListOf<ComputedLine>()

        fun add(
            line: ContractLineRef,
            kind: BillLineKind,
            contracted: Long?,
            post: PostHours?,
            extra: Long?,
            billable: Long,
        ) {
            val rate = rates.getValue(line.id)
            val amount = amount(billable, rate)
            val (base, vat) = split(amount, vatRateBp, exempt)
            out +=
                ComputedLine(
                    lineNo = out.size + 1,
                    contractLineId = line.id,
                    kind = kind,
                    contractedHours = contracted,
                    verifiedHours = post?.verified,
                    reliefHours = post?.relief,
                    extraHours = extra,
                    billableHours = billable,
                    rate = rate,
                    amount = amount,
                    base = base,
                    vat = vat,
                )
        }
        ordered.forEach { line ->
            if (line.kind == ContractLineRef.PUESTO) {
                val contracted = contracted(checkNotNull(line.monthlyHours), period)
                val post = hours[line.id] ?: PostHours(0, 0)
                add(line, BillLineKind.PUESTO, contracted, post, null, minOf(post.verified, contracted))
            } else {
                add(line, BillLineKind.RENTA, null, null, null, checkNotNull(line.quantity))
            }
        }
        ordered.filter { it.kind == ContractLineRef.PUESTO && (extras[it.id] ?: 0L) > 0L }.forEach { line ->
            val contracted = contracted(checkNotNull(line.monthlyHours), period)
            val post = hours[line.id] ?: PostHours(0, 0)
            val extra = extras.getValue(line.id)
            val billable = extrasBound(extra, post.verified, contracted)
            if (billable > 0) add(line, BillLineKind.ADICIONAL, contracted, post, extra, billable)
        }
        return out
    }

    /** UC-BIL-012: the monthly hours prorated by the range's days in its month, round half up. */
    fun prorated(
        monthlyHours: Long,
        days: Int,
        daysInMonth: Int,
    ): Long = halfUp(Math.multiplyExact(monthlyHours, days.toLong()), daysInMonth.toLong())

    /** UC-BIL-012: verified over contracted in basis points, round half up; null when nothing is contracted. */
    fun coverageBp(
        verified: Long,
        contracted: Long,
    ): Long? = if (contracted <= 0L) null else halfUp(Math.multiplyExact(verified, 10_000L), contracted)
}
