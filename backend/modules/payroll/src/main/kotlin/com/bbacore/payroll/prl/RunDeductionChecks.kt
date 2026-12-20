package com.bbacore.payroll.prl

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import java.time.Clock
import java.util.UUID

/**
 * UC-PRL-021 E12 and E13, UC-PRL-022 E13 and E14, UC-PRL-017 (T-PRL-RUN RUN-4; BR-PRL-058, BR-PRL-060, BR-PRL-061): what the run's own steps do
 * with the settlement's deductions and ISR entries: the checks that the figures are not stale and that every operator-set file has its entry,
 * and the write of the rule's ISR beside the typed one. It depends on no run service, so [PayrollRunService] can use it.
 */
@Service
internal class RunDeductionChecks(
    private val jdbc: JdbcClient,
    private val clock: Clock,
) {
    /** A deduction or an ISR entry belongs to the ordinary run that closes the month: a `Q2` or a `MES` period. */
    private fun settlement(run: PayrollRunService.Run): Boolean = run.kind == RunKind.ORDINARIA && run.periodKind != PayrollPeriodKind.Q1

    /**
     * UC-PRL-021 E12, UC-PRL-022 E13: a deduction or an ISR entry saved after the run was computed (its `saved_at` is later than the run's
     * `computed_at`; a tombstone keeps its mark, so a change back to the defaults counts too) leaves the figures stale: `PRL_DEDUCTION_CHANGED`.
     * UC-PRL-021 E13, UC-PRL-022 E14: a file whose ISR method is `OPERADOR` with no entry of the operator in the run: `PRL_ISR_ENTRY_MISSING`.
     */
    fun requireCurrent(run: PayrollRunService.Run) {
        if (!settlement(run)) return
        val changed =
            jdbc
                .sql(
                    "SELECT f.employee_code FROM payroll_employee f WHERE f.tenant_id = :tenant AND (" +
                        "EXISTS (SELECT 1 FROM payroll_run_deduction d WHERE d.tenant_id = f.tenant_id AND d.run_id = :run " +
                        "AND d.payroll_employee_id = f.id AND d.saved_at > :computedAt) OR " +
                        "EXISTS (SELECT 1 FROM payroll_run_isr_entry e WHERE e.tenant_id = f.tenant_id AND e.run_id = :run " +
                        "AND e.payroll_employee_id = f.id AND e.saved_at > :computedAt)) ORDER BY f.employee_code LIMIT :limit",
                ).param("tenant", TenantContext.require())
                .param("run", run.id)
                .param("computedAt", run.computedAt.toSqlTimestamp())
                .param("limit", MAX_LISTED)
                .query(String::class.java)
                .list()
        if (changed.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_DEDUCTION_CHANGED, mapOf("employees" to changed))
        val missing =
            jdbc
                .sql(
                    "SELECT f.employee_code FROM payroll_employee f WHERE f.tenant_id = :tenant AND f.isr_method = 'OPERADOR' " +
                        "AND EXISTS (SELECT 1 FROM payroll_run_line l WHERE l.tenant_id = f.tenant_id AND l.run_id = :run " +
                        "AND l.payroll_employee_id = f.id) AND NOT EXISTS (SELECT 1 FROM payroll_run_isr_entry e WHERE " +
                        "e.tenant_id = f.tenant_id AND e.run_id = :run AND e.payroll_employee_id = f.id AND e.mode = 'OPERADOR') " +
                        "ORDER BY f.employee_code LIMIT :limit",
                ).param("tenant", TenantContext.require())
                .param("run", run.id)
                .param("limit", MAX_LISTED)
                .query(String::class.java)
                .list()
        if (missing.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_ISR_ENTRY_MISSING, mapOf("employees" to missing))
    }

    /**
     * BR-PRL-061: after a recomputation, each operator entry keeps the rule's figure of that computation as its `estimated`. It moves nothing
     * else (not `saved_at`, so the run stays current).
     */
    fun writeEstimates(
        runId: UUID,
        estimates: Map<UUID, Long>,
        session: CurrentSession,
    ) {
        val now = clock.instant().toSqlTimestamp()
        for ((fileId, estimated) in estimates.toSortedMap()) {
            jdbc
                .sql(
                    "UPDATE payroll_run_isr_entry SET estimated = :estimated, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND run_id = :run AND payroll_employee_id = :file AND mode = 'OPERADOR' " +
                        "AND estimated IS DISTINCT FROM :estimated",
                ).param("estimated", estimated)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("run", runId)
                .param("file", fileId)
                .update()
        }
    }

    private companion object {
        const val MAX_LISTED = 100
    }
}
