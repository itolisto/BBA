package com.bbacore.payroll.prl.settlement

import java.math.BigInteger
import java.time.LocalDate
import java.time.Year
import java.time.temporal.ChronoUnit

/** The decision on severance of a finiquito (BR-PRL-082): `SI` computes it, `NO` owes none, `PENDIENTE` leaves it undetermined. */
internal enum class SeveranceDecision {
    SI,
    NO,
    PENDIENTE,
}

/** The four concepts of a finiquito's table, in the order they print. */
internal enum class SettlementConcept {
    AGUINALDO,
    BONO14,
    VACACION,
    INDEMNIZACION,
}

/** Why a draft cannot be computed (`PRL_SETTLEMENT_INVALID`, `params.reason`). */
internal enum class SettlementReason {
    APPLIED_EXCEEDS_EARNED,
    VACATION_NEGATIVE,
    MONTHS_INVALID,
    BASE_MISSING,

    /** Never a refusal of a save (UC-PRL-036 answers `VALIDATION_FAILED` first): a stored draft whose hire date moved past its last day. */
    LAST_DAY_BEFORE_HIRE,
}

/**
 * The typed figures of a finiquito (UC-PRL-036): cents, days in thousandths, [averageMonths] in whole months. The bounds below are the
 * database's checks; with them every intermediate value of [SettlementComputation] fits a `Long` many times over (and the arithmetic
 * is `BigInteger` anyway).
 */
internal data class SettlementFigures(
    val lastDay: LocalDate,
    val decision: SeveranceDecision,
    val aguinaldoBase: Long,
    val aguinaldoPaid: Long,
    val bono14Base: Long,
    val bono14Paid: Long,
    val vacationCarryDays: Long,
    val vacationAnnualDays: Long,
    val vacationUsedDays: Long,
    val vacationBase: Long,
    val severanceBase: Long,
    val averageMonths: Int,
    val aguinaldoInAverage: Long,
    val bono14InAverage: Long,
    val severancePaidOutside: Long,
)

/**
 * One line of the table (concept, base or period, earned, paid, pending), all the web prints. [days] over [cycleDays] is the fraction
 * the line earned: the cycle's days for aguinaldo and Bono 14, the anniversary year's for vacation and for the severance's current year.
 */
internal data class SettlementLine(
    val concept: SettlementConcept,
    val base: Long?,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val days: Long,
    val cycleDays: Long,
    val years: Int?,
    val quantity: Long?,
    val earned: Long,
    val paid: Long,
    val pending: Long,
)

internal data class SettlementResult(
    val lines: List<SettlementLine>,
    val severanceCashPaid: Long,
    val severancePaidOutside: Long,
    val total: Long,
    val subtotal: Boolean,
    val needsReview: Boolean,
)

internal sealed interface SettlementOutcome {
    data class Computed(
        val result: SettlementResult,
    ) : SettlementOutcome

    data class Refused(
        val reason: SettlementReason,
        val concept: SettlementConcept? = null,
    ) : SettlementOutcome
}

/**
 * BR-PRL-082: the finiquito's computation, pure and exact. No floating point: every amount is an integer, every fraction a numerator and
 * a denominator kept until its one rounding, half up, to the cent (or the thousandth of a day). The day counts are the build's choices
 * (provisional, the labour reviewer): the aguinaldo and Bono 14 cycle and the vacation's anniversary year are those that hold the last
 * day, counting the days from the cycle's start (or the hire) through the last day; the years of service are counted to the day after.
 * V338's own estimate is ASTRA338 L38951-38985.
 */
internal object SettlementComputation {
    /** The bounds of the figures (the database's checks and UC-PRL-036's ranges). */
    const val MAX_CENTS = 100_000_000L
    const val MAX_PAID_OUTSIDE = 1_000_000_000L
    const val MIN_ANNUAL_DAYS = 15_000L
    const val MAX_ANNUAL_DAYS = 365_000L
    const val MAX_DAYS = 1_000_000L
    const val MAX_MONTHS = 6

    /** [hire] is the file's hire date (on or before the last day); [severancePaidInCash] the sum of its `PAGADA` severance applications. */
    fun compute(
        hire: LocalDate,
        figures: SettlementFigures,
        severancePaidInCash: Long,
    ): SettlementOutcome {
        if (figures.lastDay.isBefore(hire)) return SettlementOutcome.Refused(SettlementReason.LAST_DAY_BEFORE_HIRE)
        val dayAfter = figures.lastDay.plusDays(1)

        val aguinaldo =
            cycleLine(SettlementConcept.AGUINALDO, DECEMBER, hire, figures.lastDay, figures.aguinaldoBase, figures.aguinaldoPaid)
        if (aguinaldo.pending < 0) return SettlementOutcome.Refused(SettlementReason.APPLIED_EXCEEDS_EARNED, SettlementConcept.AGUINALDO)
        val bono14 = cycleLine(SettlementConcept.BONO14, JULY, hire, figures.lastDay, figures.bono14Base, figures.bono14Paid)
        if (bono14.pending < 0) return SettlementOutcome.Refused(SettlementReason.APPLIED_EXCEEDS_EARNED, SettlementConcept.BONO14)

        val vacation = vacationLine(hire, figures, dayAfter) ?: return SettlementOutcome.Refused(SettlementReason.VACATION_NEGATIVE)

        val service = Service.of(hire, dayAfter)
        val severance =
            when (figures.decision) {
                SeveranceDecision.SI -> {
                    if (!monthsValid(hire, figures.averageMonths, dayAfter, service)) {
                        return SettlementOutcome.Refused(SettlementReason.MONTHS_INVALID)
                    }
                    if (figures.severanceBase <= 0) return SettlementOutcome.Refused(SettlementReason.BASE_MISSING)
                    severanceEarned(figures, service)
                }
                SeveranceDecision.NO, SeveranceDecision.PENDIENTE -> null
            }

        val paid = severancePaidInCash + figures.severancePaidOutside
        val earned = severance?.second ?: 0L
        // PENDIENTE: nothing is determined, so nothing is netted (the paid severance still shows, and the total is a subtotal).
        val pending = if (figures.decision == SeveranceDecision.PENDIENTE) 0L else earned - paid
        val severanceLine =
            SettlementLine(
                concept = SettlementConcept.INDEMNIZACION,
                base = severance?.first,
                periodStart = hire,
                periodEnd = figures.lastDay,
                days = service.days,
                cycleDays = service.yearDays,
                years = service.years,
                quantity = null,
                earned = earned,
                paid = paid,
                pending = pending,
            )
        val lines = listOf(aguinaldo, bono14, vacation, severanceLine)
        return SettlementOutcome.Computed(
            SettlementResult(
                lines = lines,
                severanceCashPaid = severancePaidInCash,
                severancePaidOutside = figures.severancePaidOutside,
                total = lines.sumOf { it.pending },
                subtotal = figures.decision == SeveranceDecision.PENDIENTE,
                needsReview = pending < 0,
            ),
        )
    }

    // ---- aguinaldo and Bono 14 -----------------------------------------------------------------------------------------------

    /** The cycle of [month] (the 1st) that holds [lastDay]: from the later of its start and [hire], through the last day. */
    private fun cycleLine(
        concept: SettlementConcept,
        month: Int,
        hire: LocalDate,
        lastDay: LocalDate,
        base: Long,
        paid: Long,
    ): SettlementLine {
        val thisYear = LocalDate.of(lastDay.year, month, 1)
        val start = if (thisYear.isAfter(lastDay)) thisYear.minusYears(1) else thisYear
        val from = if (hire.isAfter(start)) hire else start
        val days = ChronoUnit.DAYS.between(from, lastDay) + 1
        val cycleDays = ChronoUnit.DAYS.between(start, start.plusYears(1))
        val earned = roundHalfUp(big(base) * big(days), big(cycleDays))
        return SettlementLine(concept, base, from, lastDay, days, cycleDays, null, null, earned, paid, earned - paid)
    }

    // ---- vacation ------------------------------------------------------------------------------------------------------------

    /**
     * The pending days (thousandths) = carried + annual x (days since the anniversary through the last day / the anniversary year's
     * days) - used, null when exactly below 0; valued at the vacation base / 30 per day from the exact fraction, not from the days
     * already rounded to thousandths.
     */
    private fun vacationLine(
        hire: LocalDate,
        figures: SettlementFigures,
        dayAfter: LocalDate,
    ): SettlementLine? {
        val lastDay = figures.lastDay
        val year = if (anniversary(hire, lastDay.year).isAfter(lastDay)) lastDay.year - 1 else lastDay.year
        val from = anniversary(hire, year)
        val to = anniversary(hire, year + 1)
        val days = ChronoUnit.DAYS.between(from, dayAfter)
        val yearDays = ChronoUnit.DAYS.between(from, to)
        // Thousandths of days x yearDays: carried and used scaled to the year's days, the annual days by the days elapsed.
        val scaled =
            (big(figures.vacationCarryDays) - big(figures.vacationUsedDays)) * big(yearDays) + big(figures.vacationAnnualDays) * big(days)
        if (scaled.signum() < 0) return null
        val quantity = roundHalfUp(scaled, big(yearDays))
        val value = roundHalfUp(big(figures.vacationBase) * scaled, big(DAY_THOUSANDTHS * DAYS_A_MONTH) * big(yearDays))
        return SettlementLine(
            SettlementConcept.VACACION,
            figures.vacationBase,
            from,
            lastDay,
            days,
            yearDays,
            null,
            quantity,
            value,
            0,
            value,
        )
    }

    // ---- severance -----------------------------------------------------------------------------------------------------------

    /** The years of service counted to [dayAfter]: whole years, then the days since the last anniversary over that anniversary year's. */
    private class Service(
        val years: Int,
        val days: Long,
        val yearDays: Long,
    ) {
        companion object {
            fun of(
                hire: LocalDate,
                dayAfter: LocalDate,
            ): Service {
                var years = dayAfter.year - hire.year
                if (anniversary(hire, dayAfter.year).isAfter(dayAfter)) years--
                val current = anniversary(hire, hire.year + years)
                val next = anniversary(hire, hire.year + years + 1)
                return Service(years, ChronoUnit.DAYS.between(current, dayAfter), ChronoUnit.DAYS.between(current, next))
            }
        }
    }

    /**
     * With `SI` the months are 6 once six months from the hire have run (the same day, or the month's last), and otherwise at most 12
     * times the years of service plus a tenth of a month (V338's tolerance, L38975): in integers, `10 x months x yearDays <= 120 x
     * (years x yearDays + days) + yearDays`.
     */
    private fun monthsValid(
        hire: LocalDate,
        months: Int,
        dayAfter: LocalDate,
        service: Service,
    ): Boolean {
        if (months < 1 || months > MAX_MONTHS) return false
        if (!dayAfter.isBefore(hire.plusMonths(MAX_MONTHS.toLong()))) return months == MAX_MONTHS
        val served = big(service.years.toLong()) * big(service.yearDays) + big(service.days)
        return big(10L * months) * big(service.yearDays) <= big(120) * served + big(service.yearDays)
    }

    /**
     * The monthly base `(severance base x months + aguinaldo and Bono 14 in the average) / months` (rounded half up for display) and the
     * severance: that base times the years of service with the year's fraction, one rounding of the exact fraction.
     */
    private fun severanceEarned(
        figures: SettlementFigures,
        service: Service,
    ): Pair<Long, Long> {
        val months = big(figures.averageMonths.toLong())
        val sum = big(figures.severanceBase) * months + big(figures.aguinaldoInAverage) + big(figures.bono14InAverage)
        val monthly = roundHalfUp(sum, months)
        val served = big(service.years.toLong()) * big(service.yearDays) + big(service.days)
        val earned = roundHalfUp(sum * served, months * big(service.yearDays))
        return monthly to earned
    }

    // ---- exact arithmetic ----------------------------------------------------------------------------------------------------

    /** The hire anniversary in [year]; a 29 February hire falls back to 28 February in a common year (V338 L38957). */
    private fun anniversary(
        hire: LocalDate,
        year: Int,
    ): LocalDate =
        if (hire.monthValue == 2 && hire.dayOfMonth == 29 && !Year.isLeap(year.toLong())) {
            LocalDate.of(year, 2, 28)
        } else {
            hire.withYear(year)
        }

    /** [numerator] / [denominator] rounded half up, both positive or the numerator 0. */
    private fun roundHalfUp(
        numerator: BigInteger,
        denominator: BigInteger,
    ): Long = (numerator.shiftLeft(1) + denominator).divide(denominator.shiftLeft(1)).longValueExact()

    private fun big(value: Long): BigInteger = BigInteger.valueOf(value)

    private const val DECEMBER = 12
    private const val JULY = 7
    private const val DAYS_A_MONTH = 30L
    private const val DAY_THOUSANDTHS = 1000L
}
