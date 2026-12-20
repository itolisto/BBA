package com.bbacore.payroll.prl

import com.bbacore.payroll.api.SalaryAdvanceCheck
import com.bbacore.payroll.api.SalaryAdvanceIneligibility
import com.bbacore.payroll.api.SalaryAdvanceWindow
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.UUID

/**
 * `payroll.api.SalaryAdvanceWindow` (T-TRE stage 1, V338:Q16, BR-PAY-053): read-only SQL over `payroll_employee`, `payroll_period`,
 * `payroll_run` and `payroll_personnel_movement`, no lock, in the caller's transaction. An employee is eligible on a date when, in this
 * order of reasons, they have a labour file (`NO_FILE`), it is `ACTIVO` (`FILE_NOT_ACTIVE`), they were hired on or before the date
 * (`HIRED_AFTER`), the run that closes the date's month is not yet in process (`MONTH_IN_PROCESS`), and the file has no personnel
 * movement waiting for its run (`PENDING_MOVEMENT`).
 *
 * **The run that closes the month** is the file's own: an `ORDINARIA` run of the file's frequency on the month's `Q2` period for a
 * `QUINCENAL` file, on its `MES` period for a `MENSUAL` or `MENSUAL_ANTICIPO` one (a fortnight's `ANTICIPO`, the benefit runs and a
 * complementary run never close it). It is **in process** once its status is anything but `BORRADOR`, `DESCARTADA` or `ANULADA`,
 * written as the complement so a status a later slice adds counts as in process. No period or no run yet: eligible.
 *
 * **A movement is pending** while it is `REGISTRADA` (BR-PRL-071), whatever its effective date: a draft takes no effect, and an
 * authorised or withdrawn movement is settled. An Alta has no file id until it is activated, so it never matches.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcSalaryAdvanceWindow(
    private val jdbc: JdbcClient,
) : SalaryAdvanceWindow {
    private class Facts(
        val employeeId: UUID,
        val fileId: UUID,
        val active: Boolean,
        val hireDate: LocalDate,
        val monthInProcess: Boolean,
    )

    override fun check(
        employeeId: UUID,
        date: LocalDate,
    ): SalaryAdvanceCheck {
        val monthStart = date.withDayOfMonth(1)
        val monthEnd = date.with(TemporalAdjusters.lastDayOfMonth())
        val facts = facts(date, employeeId).singleOrNull()
        if (facts == null) return SalaryAdvanceCheck(false, SalaryAdvanceIneligibility.NO_FILE, null, monthStart, monthEnd)
        val reason = reasonOf(facts, date, pendingMovementFiles(listOf(facts.fileId)))
        return SalaryAdvanceCheck(reason == null, reason, facts.hireDate, monthStart, monthEnd)
    }

    override fun eligible(date: LocalDate): List<UUID> {
        val all = facts(date, null)
        val pending = pendingMovementFiles(all.map { it.fileId })
        return all.filter { reasonOf(it, date, pending) == null }.map { it.employeeId }
    }

    private fun reasonOf(
        facts: Facts,
        date: LocalDate,
        pending: Set<UUID>,
    ): SalaryAdvanceIneligibility? =
        when {
            !facts.active -> SalaryAdvanceIneligibility.FILE_NOT_ACTIVE
            facts.hireDate.isAfter(date) -> SalaryAdvanceIneligibility.HIRED_AFTER
            facts.monthInProcess -> SalaryAdvanceIneligibility.MONTH_IN_PROCESS
            facts.fileId in pending -> SalaryAdvanceIneligibility.PENDING_MOVEMENT
            else -> null
        }

    /**
     * The labour files among [fileIds] with a `REGISTRADA` personnel movement: one set-based read of the tenant's registered movements
     * (a fortnight's few, by `payroll_movement_live_uq`), intersected with [fileIds] so no list of ids travels as parameters.
     */
    private fun pendingMovementFiles(fileIds: Collection<UUID>): Set<UUID> {
        if (fileIds.isEmpty()) return emptySet()
        val registered =
            jdbc
                .sql(
                    "SELECT DISTINCT payroll_employee_id FROM payroll_personnel_movement " +
                        "WHERE tenant_id = :tenant AND status = 'REGISTRADA' AND payroll_employee_id IS NOT NULL",
                ).param("tenant", TenantContext.require())
                .query(UUID::class.java)
                .list()
        return registered.filterNotNull().toSet().intersect(fileIds.toSet())
    }

    /** The files of one employee, or of all, in the order of their codes, with whether the date's closing run is in process. */
    private fun facts(
        date: LocalDate,
        employeeId: UUID?,
    ): List<Facts> =
        jdbc
            .sql(
                "SELECT pe.employee_id, pe.id, pe.status, pe.hire_date, EXISTS (" +
                    "SELECT 1 FROM payroll_run r JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                    "WHERE r.tenant_id = pe.tenant_id AND r.kind = 'ORDINARIA' AND r.frequency = pe.frequency " +
                    "AND p.period_month = :monthStart AND p.kind = CASE pe.frequency WHEN 'QUINCENAL' THEN 'Q2' ELSE 'MES' END " +
                    "AND r.status NOT IN ('BORRADOR', 'DESCARTADA', 'ANULADA')) " +
                    "FROM payroll_employee pe WHERE pe.tenant_id = :tenant" +
                    (if (employeeId != null) " AND pe.employee_id = :employee" else "") +
                    " ORDER BY pe.employee_code",
            ).param("tenant", TenantContext.require())
            .param("monthStart", date.withDayOfMonth(1))
            .let { if (employeeId != null) it.param("employee", employeeId) else it }
            .query { rs, _ ->
                Facts(
                    employeeId = rs.getObject(1, UUID::class.java),
                    fileId = rs.getObject(2, UUID::class.java),
                    active = rs.getString(3) == "ACTIVO",
                    hireDate = rs.getObject(4, LocalDate::class.java),
                    monthInProcess = rs.getBoolean(5),
                )
            }.list()
}
