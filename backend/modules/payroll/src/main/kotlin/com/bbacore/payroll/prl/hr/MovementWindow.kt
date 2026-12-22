package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.PayFrequency
import com.bbacore.payroll.prl.PrlErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/** The open fortnight a movement is recorded in: its period and dates. */
internal data class Fortnight(
    val periodId: UUID,
    val start: LocalDate,
    val end: LocalDate,
)

/**
 * BR-PRL-071: the open fortnight a personnel movement's date falls in (V338 HR-1; HR-2's attendance control reads it the same way). A
 * period is open for a pay frequency while it has no live run of that frequency, or one still in `BORRADOR`; the periods that frequency
 * runs on are `Q1` and `Q2` for `QUINCENAL`, the month for `MENSUAL`, and `Q1` (the advance) and the month for `MENSUAL_ANTICIPO`.
 * Every call runs inside the caller's transaction; the period that takes the movement is locked `FOR SHARE` before its run is read, so
 * a run cannot be started from under the movement (the run takes the period `FOR NO KEY UPDATE`).
 */
@Component
internal class MovementWindow(
    private val jdbc: JdbcClient,
) {
    private class Candidate(
        val id: UUID,
        val start: LocalDate,
        val end: LocalDate,
        val open: Boolean,
    )

    /**
     * The open period of [frequency] that contains [date] (the earliest by start when two do), locked `FOR SHARE`. [notBefore] is a
     * date the movement may not precede (a Baja's hire date). `PRL_MOVEMENT_DATE_INVALID` (422) when the date is before [notBefore] or no
     * open period contains it, with `min` and `max` the earliest start and the latest end of the open periods; `PRL_MOVEMENT_PERIOD_CLOSED`
     * (409) with `reason` `RUN_PAST_DRAFT` when a period contains the date but its run has left `BORRADOR`, `NO_PERIOD` when no period of
     * the frequency is open at all. A suspension (UC-PRL-103) passes its last day as [until]: the periods that overlap `date..until` are the
     * candidates, so it may start before the fortnight and run on into later months (BR-PRL-073).
     */
    fun resolve(
        date: LocalDate,
        frequency: PayFrequency,
        notBefore: LocalDate? = null,
        until: LocalDate = date,
    ): Fortnight {
        val containing = candidates(frequency, date, until)
        // The periods are locked first, in id order, then their runs read.
        containing.map { it.id }.sorted().forEach { lock(it) }
        val fresh = candidates(frequency, date, until)
        if (notBefore != null && date < notBefore) throw dateInvalid(notBefore, openRange(frequency)?.second ?: notBefore)
        fresh.filter { it.open }.minWithOrNull(compareBy({ it.start }, { it.end }))?.let { return Fortnight(it.id, it.start, it.end) }
        if (fresh.isNotEmpty()) throw closed(RUN_PAST_DRAFT, frequency)
        val range = openRange(frequency) ?: throw closed(NO_PERIOD, frequency)
        throw dateInvalid(range.first, range.second)
    }

    /**
     * UC-PRL-104, UC-PRL-105: the period [periodId] of a registered movement locked `FOR SHARE`; `PRL_MOVEMENT_PERIOD_CLOSED` with
     * `RUN_PAST_DRAFT` when its run of [frequency] has left `BORRADOR`.
     */
    fun requireOpen(
        periodId: UUID,
        frequency: PayFrequency,
    ) {
        lock(periodId)
        val status =
            jdbc
                .sql(
                    "SELECT status FROM payroll_run WHERE tenant_id = :tenant AND period_id = :period AND frequency = :frequency " +
                        "AND kind IN ('ORDINARIA', 'ANTICIPO') AND status NOT IN ('ANULADA', 'DESCARTADA')",
                ).param("tenant", TenantContext.require())
                .param("period", periodId)
                .param("frequency", frequency.name)
                .query(String::class.java)
                .optional()
                .orElse(null)
        if (status != null && status != BORRADOR) {
            throw closed(RUN_PAST_DRAFT, frequency)
        }
    }

    /** `PRL_MOVEMENT_PERIOD_CLOSED`: the reason and the pay frequency whose periods were looked at (the message names it). */
    private fun closed(
        reason: String,
        frequency: PayFrequency,
    ) = ApiException(PrlErrorCode.PRL_MOVEMENT_PERIOD_CLOSED, mapOf("reason" to reason, "frequency" to frequency.name))

    private fun lock(periodId: UUID) {
        jdbc
            .sql("SELECT id FROM payroll_period WHERE tenant_id = :tenant AND id = :id FOR SHARE")
            .param("tenant", TenantContext.require())
            .param("id", periodId)
            .query(UUID::class.java)
            .optional()
    }

    /** The earliest start and the latest end of the open periods of [frequency], or null when none is open. */
    private fun openRange(frequency: PayFrequency): Pair<LocalDate, LocalDate>? {
        val open = candidates(frequency, null, null).filter { it.open }
        if (open.isEmpty()) return null
        return open.minOf { it.start } to open.maxOf { it.end }
    }

    /** The periods [frequency] runs on, those overlapping [date]..[until] when given, each with whether it is open. */
    private fun candidates(
        frequency: PayFrequency,
        date: LocalDate?,
        until: LocalDate?,
    ): List<Candidate> =
        jdbc
            .sql(
                "SELECT p.id, p.start_date, p.end_date, " +
                    "NOT EXISTS (SELECT 1 FROM payroll_run r WHERE r.tenant_id = p.tenant_id AND r.period_id = p.id " +
                    "AND r.frequency = :frequency AND r.kind IN ('ORDINARIA', 'ANTICIPO') " +
                    "AND r.status NOT IN ('ANULADA', 'DESCARTADA', 'BORRADOR')) AS open " +
                    "FROM payroll_period p WHERE p.tenant_id = :tenant AND p.kind = ANY(:kinds) " +
                    "AND (CAST(:date AS date) IS NULL OR (CAST(:until AS date) >= p.start_date AND CAST(:date AS date) <= p.end_date)) " +
                    "ORDER BY p.start_date, p.end_date, p.id",
            ).param("tenant", TenantContext.require())
            .param("frequency", frequency.name)
            .param("kinds", SqlArrayValue("text", *kindsOf(frequency).toTypedArray()))
            .param("date", date)
            .param("until", until)
            .query { rs, _ ->
                Candidate(
                    rs.getObject("id", UUID::class.java),
                    rs.getObject("start_date", LocalDate::class.java),
                    rs.getObject("end_date", LocalDate::class.java),
                    rs.getBoolean("open"),
                )
            }.list()

    private fun kindsOf(frequency: PayFrequency): List<String> =
        when (frequency) {
            PayFrequency.QUINCENAL -> listOf("Q1", "Q2")
            PayFrequency.MENSUAL -> listOf("MES")
            PayFrequency.MENSUAL_ANTICIPO -> listOf("Q1", "MES")
        }

    private fun dateInvalid(
        min: LocalDate,
        max: LocalDate,
    ) = ApiException(PrlErrorCode.PRL_MOVEMENT_DATE_INVALID, mapOf("min" to min.toString(), "max" to max.toString()))

    companion object {
        const val RUN_PAST_DRAFT = "RUN_PAST_DRAFT"
        const val NO_PERIOD = "NO_PERIOD"
        private const val BORRADOR = "BORRADOR"
    }
}
