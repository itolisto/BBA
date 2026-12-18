package com.bbacore.payroll.prl

import com.bbacore.payroll.prl.benefit.BenefitCycles
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/**
 * BR-PRL-049 (T-PRL P4, R-47; provisional on open conflict #40): vacation days accrue as they are earned, in thousandths of a day.
 * In each vacation cycle, which starts on the hire anniversary, an employee accrues 1.25 days for each full month elapsed, up to 15
 * days (12 months). BR-PRL-011's 15 days a year is the figure a cycle reaches at its end.
 */
internal object VacationAccrual {
    /** An approved vacation opening: its days (thousandths) and the day it was recorded. */
    class Opening(
        val days: Long,
        val recordedOn: LocalDate,
    )

    /**
     * The days accrued over every cycle of the file hired on [hire], up to [until]. A cycle with an approved opening in [openings] (by
     * the cycle's start, the hire anniversary) accrues only after the opening's date (user, 2026-12-18; `BenefitCycles.earnedDays`).
     */
    fun accrued(
        hire: LocalDate,
        until: LocalDate,
        openings: Map<LocalDate, Opening> = emptyMap(),
    ): Long {
        var total = 0L
        var cycle = 0L
        while (hire.plusYears(cycle) <= until) {
            val start = hire.plusYears(cycle)
            val opening = openings[start]
            total += BenefitCycles.earnedDays(start, until, opening?.recordedOn, opening?.days ?: 0L)
            cycle++
        }
        return total
    }
}

/**
 * The reads behind the vacation days of a labour file (UC-PRL-005's block, UC-PRL-014's limit): the approved openings' days and the
 * days taken. Joins the caller's transaction.
 */
@Component
internal class VacationDays(
    private val jdbc: JdbcClient,
) {
    /** The days (thousandths) of the file's `APROBADO` vacation openings of the cycles that start on or before [until]. */
    fun openingDays(
        fileId: UUID,
        until: LocalDate,
    ): Long =
        jdbc
            .sql(
                "SELECT coalesce(sum(days), 0)::bigint FROM payroll_benefit_opening WHERE tenant_id = :tenant " +
                    "AND payroll_employee_id = :file AND benefit = 'VACACION' AND status = 'APROBADO' AND cycle_start <= :until",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("until", until)
            .query(Long::class.java)
            .single()

    /**
     * The days taken (thousandths): the `VACACION` lines of the file's closed runs plus the `VACACION_DIAS` novedades that no closed run
     * holds yet, those of the period [exceptPeriod] left out (a request replaces them).
     */
    fun taken(
        fileId: UUID,
        exceptPeriod: UUID?,
    ): Long =
        jdbc
            .sql(
                "SELECT ((SELECT coalesce(sum(l.quantity), 0) FROM payroll_run_line l " +
                    "JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                    "WHERE l.tenant_id = :tenant AND l.payroll_employee_id = :file AND l.concept = 'VACACION' " +
                    "AND r.status IN ('CERRADA', 'PAGADA')) + " +
                    "(SELECT coalesce(sum(n.quantity), 0) FROM payroll_novelty n " +
                    "WHERE n.tenant_id = :tenant AND n.payroll_employee_id = :file AND n.kind = 'VACACION_DIAS' " +
                    "AND n.period_id IS DISTINCT FROM CAST(:except AS uuid) AND NOT EXISTS (" +
                    "SELECT 1 FROM payroll_run r2 JOIN payroll_run_line l2 ON l2.tenant_id = r2.tenant_id AND l2.run_id = r2.id " +
                    "WHERE r2.tenant_id = n.tenant_id AND r2.period_id = n.period_id AND r2.status IN ('CERRADA', 'PAGADA') " +
                    "AND l2.payroll_employee_id = n.payroll_employee_id)))::bigint",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("except", exceptPeriod)
            .query(Long::class.java)
            .single()

    /**
     * The days the file has earned to [until] (BR-PRL-049): the approved openings' days plus the accrual of its vacation cycles, which
     * counts only after an opening's date in the cycle it opens. A file ended earlier accrues to its end.
     */
    fun earned(
        fileId: UUID,
        hire: LocalDate,
        until: LocalDate,
    ): Long = VacationAccrual.accrued(hire, until, openings(fileId, hire, until)) + openingDays(fileId, until)

    /** The file's `APROBADO` vacation openings of the cycles that start on or before [until], by the cycle's hire anniversary. */
    private fun openings(
        fileId: UUID,
        hire: LocalDate,
        until: LocalDate,
    ): Map<LocalDate, VacationAccrual.Opening> =
        jdbc
            .sql(
                "SELECT cycle_start, days, (created_at AT TIME ZONE 'America/Guatemala')::date AS recorded_on " +
                    "FROM payroll_benefit_opening WHERE tenant_id = :tenant AND payroll_employee_id = :file " +
                    "AND benefit = 'VACACION' AND status = 'APROBADO' AND cycle_start <= :until",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("until", until)
            .query { rs, _ ->
                BenefitCycles.anniversary(hire, rs.getObject("cycle_start", LocalDate::class.java)) to
                    VacationAccrual.Opening(rs.getLong("days"), rs.getObject("recorded_on", LocalDate::class.java))
            }.list()
            .toMap()

    /** What the file may still take at [until] (a file ended earlier accrues to its end): the accrual and the openings, less the days taken. */
    fun available(
        fileId: UUID,
        hire: LocalDate,
        termination: LocalDate?,
        until: LocalDate,
        exceptPeriod: UUID?,
    ): Long {
        val to = termination?.let { minOf(it, until) } ?: until
        return earned(fileId, hire, to) - taken(fileId, exceptPeriod)
    }
}
