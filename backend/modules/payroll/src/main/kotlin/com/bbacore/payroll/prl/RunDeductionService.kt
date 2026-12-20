package com.bbacore.payroll.prl

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * UC-PRL-088 (stage 1, without the salary advances) and UC-PRL-089 (T-PRL-RUN RUN-4; BR-PRL-058, BR-PRL-060, BR-PRL-061): what the preparer
 * records, for one employee of the month's closing run, beside the computation: the judicial amount, the loan's and the fee's overrides, and
 * the operator's ISR.
 *
 * Lock order (UC-PRL-017's, `PayrollRunService.lockRun`): the period `FOR NO KEY UPDATE`, a settlement's month advance `FOR SHARE`, the run,
 * then the row. A row nothing is set on is kept as a tombstone of defaults, so that a change made after the computation always leaves a
 * `saved_at` the run's checks compare ([RunDeductionChecks]); a first save of the defaults, or one that changes nothing, writes nothing.
 */
@Service
internal class RunDeductionService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val runs: PayrollRunService,
) {
    private class File(
        val id: UUID,
        val code: String,
    )

    private class Stored(
        val id: UUID,
        val deduction: RunDeductionRequest,
        val isr: RunIsrEntryRequest?,
        val estimated: Long?,
        val savedBy: UUID,
        val savedAt: Instant,
    )

    // ---- UC-PRL-088 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun saveDeductions(
        runId: UUID,
        fileId: UUID,
        expectedVersion: Long,
        request: RunDeductionRequest,
        session: CurrentSession,
    ): RunDeductionResponse {
        val run = lockDraft(runId, expectedVersion)
        val file = fileOf(run, fileId)
        // E5: the instalment of a month may be anything from 0 to the loan's balance now (BR-PRL-060), not only the standing range.
        val balance = activeLoanBalance(file.id)
        if (request.loanAmount != null && request.loanAmount > balance) {
            throw ApiException(PrlErrorCode.PRL_LOAN_OVERRIDE_INVALID, mapOf("balance" to balance))
        }
        val live = storedDeduction(run.id, file.id)
        val before = live?.deduction ?: RunDeductionRequest()
        if (request != before) {
            val now = clock.instant()
            if (live == null) {
                jdbc
                    .sql(
                        "INSERT INTO payroll_run_deduction (id, tenant_id, run_id, payroll_employee_id, judicial_amount, court_order, " +
                            "loan_amount, loan_reference, fee_mode, fee_amount, fee_reference, saved_by, saved_at, created_at, created_by, " +
                            "updated_at, updated_by) VALUES (:id, :tenant, :run, :file, :judicial, :order, :loan, :loanRef, :feeMode, " +
                            ":fee, :feeRef, :user, :now, :now, :user, :now, :user)",
                    ).param("id", UuidV7.generate(now))
                    .param("tenant", TenantContext.require())
                    .param("run", run.id)
                    .param("file", file.id)
                    .params(values(request))
                    .param("user", session.userId)
                    .param("now", now.toSqlTimestamp())
                    .update()
            } else {
                val updated =
                    jdbc
                        .sql(
                            "UPDATE payroll_run_deduction SET judicial_amount = :judicial, court_order = :order, loan_amount = :loan, " +
                                "loan_reference = :loanRef, fee_mode = :feeMode, fee_amount = :fee, fee_reference = :feeRef, " +
                                "saved_by = :user, saved_at = :now, updated_at = :now, updated_by = :user, version = version + 1 " +
                                "WHERE tenant_id = :tenant AND id = :id",
                        ).param("id", live.id)
                        .param("tenant", TenantContext.require())
                        .params(values(request))
                        .param("user", session.userId)
                        .param("now", now.toSqlTimestamp())
                        .update()
                check(updated == 1) { "the run is locked, so the row is the one read" }
            }
            audit.write(
                AuditEvent(
                    actor = AuditActor.User(session.userId),
                    action = "payroll_run.deductions",
                    entityType = ENTITY,
                    entityId = run.id,
                    before = auditOf(before, file.code),
                    after = auditOf(request, file.code),
                ),
            )
        }
        val saved = storedDeduction(run.id, file.id)
        return RunDeductionResponse(
            file.id,
            request.judicialAmount,
            request.courtOrder,
            request.loanAmount,
            request.loanReference,
            request.feeMode,
            request.feeAmount,
            request.feeReference,
            saved?.savedBy,
            saved?.savedAt,
            run.version,
        )
    }

    // ---- UC-PRL-089 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun saveIsr(
        runId: UUID,
        fileId: UUID,
        expectedVersion: Long,
        request: RunIsrEntryRequest,
        session: CurrentSession,
    ): RunIsrEntryResponse {
        val run = lockDraft(runId, expectedVersion)
        val file = fileOf(run, fileId)
        // BR-PRL-061: AUTOMATICO is the rule's: it clears the entry (kept as a tombstone, with no amount).
        val wanted = if (request.mode == IsrMode.OPERADOR) request else RunIsrEntryRequest(IsrMode.AUTOMATICO)
        val live = storedIsr(run.id, file.id)
        val before = live?.isr ?: RunIsrEntryRequest(IsrMode.AUTOMATICO)
        if (wanted != before) {
            val now = clock.instant()
            if (live == null) {
                jdbc
                    .sql(
                        "INSERT INTO payroll_run_isr_entry (id, tenant_id, run_id, payroll_employee_id, mode, amount, reference, " +
                            "saved_by, saved_at, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :run, :file, " +
                            ":mode, :amount, :reference, :user, :now, :now, :user, :now, :user)",
                    ).param("id", UuidV7.generate(now))
                    .param("tenant", TenantContext.require())
                    .param("run", run.id)
                    .param("file", file.id)
                    .params(isrValues(wanted))
                    .param("user", session.userId)
                    .param("now", now.toSqlTimestamp())
                    .update()
            } else {
                val updated =
                    jdbc
                        .sql(
                            "UPDATE payroll_run_isr_entry SET mode = :mode, amount = :amount, reference = :reference, saved_by = :user, " +
                                "saved_at = :now, updated_at = :now, updated_by = :user, version = version + 1 " +
                                "WHERE tenant_id = :tenant AND id = :id",
                        ).param("id", live.id)
                        .param("tenant", TenantContext.require())
                        .params(isrValues(wanted))
                        .param("user", session.userId)
                        .param("now", now.toSqlTimestamp())
                        .update()
                check(updated == 1) { "the run is locked, so the row is the one read" }
            }
            audit.write(
                AuditEvent(
                    actor = AuditActor.User(session.userId),
                    action = "payroll_run.isr_entry",
                    entityType = ENTITY,
                    entityId = run.id,
                    before = mapOf("employee" to file.code, "mode" to before.mode.name, "amount" to before.amount),
                    after = mapOf("employee" to file.code, "mode" to wanted.mode.name, "amount" to wanted.amount),
                ),
            )
        }
        val saved = storedIsr(run.id, file.id)
        return RunIsrEntryResponse(
            file.id,
            wanted.mode,
            wanted.amount,
            wanted.reference,
            saved?.estimated,
            saved?.savedBy,
            saved?.savedAt,
            run.version,
        )
    }

    // ---- reads --------------------------------------------------------------------------------------------------------------

    /** The run, held (UC-PRL-017's lock order), when it is a draft settlement at [expectedVersion] (E2, E3). */
    private fun lockDraft(
        runId: UUID,
        expectedVersion: Long,
    ): PayrollRunService.Run {
        val (run, _) = runs.lockRun(runId)
        if (run.status != RunStatus.BORRADOR || run.kind != RunKind.ORDINARIA || run.periodKind == PayrollPeriodKind.Q1) {
            throw runs.statusInvalid(run)
        }
        runs.versionCheck(run, expectedVersion)
        return run
    }

    /** E3: the labour file must have a line in the run. */
    private fun fileOf(
        run: PayrollRunService.Run,
        fileId: UUID,
    ): File =
        jdbc
            .sql(
                "SELECT f.id, f.employee_code FROM payroll_employee f WHERE f.tenant_id = :tenant AND f.id = :id AND EXISTS " +
                    "(SELECT 1 FROM payroll_run_line l WHERE l.tenant_id = f.tenant_id AND l.run_id = :run AND l.payroll_employee_id = f.id)",
            ).param("tenant", TenantContext.require())
            .param("id", fileId)
            .param("run", run.id)
            .query { rs, _ -> File(rs.getObject("id", UUID::class.java), rs.getString("employee_code")) }
            .optional()
            .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }

    private fun activeLoanBalance(fileId: UUID): Long =
        jdbc
            .sql(
                "SELECT coalesce(sum(balance), 0) FROM payroll_loan WHERE tenant_id = :tenant AND payroll_employee_id = :file " +
                    "AND status = 'ACTIVO'",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .query(Long::class.java)
            .single()

    private fun storedDeduction(
        runId: UUID,
        fileId: UUID,
    ): Stored? =
        jdbc
            .sql(
                "SELECT id, judicial_amount, court_order, loan_amount, loan_reference, fee_mode, fee_amount, fee_reference, saved_by, " +
                    "saved_at FROM payroll_run_deduction WHERE tenant_id = :tenant AND run_id = :run AND payroll_employee_id = :file",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .param("file", fileId)
            .query { rs, _ -> deductionOf(rs) }
            .optional()
            .orElse(null)

    private fun storedIsr(
        runId: UUID,
        fileId: UUID,
    ): Stored? =
        jdbc
            .sql(
                "SELECT id, mode, amount, reference, estimated, saved_by, saved_at FROM payroll_run_isr_entry WHERE tenant_id = :tenant " +
                    "AND run_id = :run AND payroll_employee_id = :file",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .param("file", fileId)
            .query { rs, _ ->
                Stored(
                    rs.getObject("id", UUID::class.java),
                    RunDeductionRequest(),
                    RunIsrEntryRequest(
                        IsrMode.valueOf(rs.getString("mode")),
                        rs.getLong("amount").takeUnless { rs.wasNull() },
                        rs.getString("reference"),
                    ),
                    rs.getLong("estimated").takeUnless { rs.wasNull() },
                    rs.getObject("saved_by", UUID::class.java),
                    rs.instant("saved_at"),
                )
            }.optional()
            .orElse(null)

    private fun deductionOf(rs: ResultSet): Stored =
        Stored(
            rs.getObject("id", UUID::class.java),
            RunDeductionRequest(
                rs.getLong("judicial_amount"),
                rs.getString("court_order"),
                rs.getLong("loan_amount").takeUnless { rs.wasNull() },
                rs.getString("loan_reference"),
                rs.getString("fee_mode")?.let(FeeMode::valueOf),
                rs.getLong("fee_amount").takeUnless { rs.wasNull() },
                rs.getString("fee_reference"),
            ),
            null,
            null,
            rs.getObject("saved_by", UUID::class.java),
            rs.instant("saved_at"),
        )

    private fun values(request: RunDeductionRequest): Map<String, Any?> =
        mapOf(
            "judicial" to request.judicialAmount,
            "order" to request.courtOrder,
            "loan" to request.loanAmount,
            "loanRef" to request.loanReference,
            "feeMode" to request.feeMode?.name,
            "fee" to request.feeAmount,
            "feeRef" to request.feeReference,
        )

    private fun isrValues(request: RunIsrEntryRequest): Map<String, Any?> =
        mapOf("mode" to request.mode.name, "amount" to request.amount, "reference" to request.reference)

    private fun auditOf(
        request: RunDeductionRequest,
        code: String,
    ): Map<String, Any?> =
        mapOf(
            "employee" to code,
            "judicialAmount" to request.judicialAmount,
            "loanAmount" to request.loanAmount,
            "feeMode" to request.feeMode?.name,
            "feeAmount" to request.feeAmount,
        )

    private companion object {
        const val ENTITY = "payroll_run"
    }
}
