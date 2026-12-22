package com.bbacore.payroll.prl

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.payroll.api.OpenSalaryAdvance
import com.bbacore.payroll.api.SalaryAdvanceChoice
import com.bbacore.payroll.api.SalaryAdvances
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.beans.factory.ObjectProvider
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
    private val salaryAdvances: ObjectProvider<SalaryAdvances>,
) {
    private class File(
        val id: UUID,
        /** The `partners` employee's id, which T-TRE's seam knows the person by. */
        val partnerId: UUID,
        val code: String,
    )

    private class Stored(
        val id: UUID,
        val deduction: RunDeductionRequest,
        val isr: RunIsrEntryRequest?,
        val estimated: Long?,
        val savedBy: UUID,
        val savedAt: Instant,
        val version: Long,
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
        val live = storedDeduction(run.id, file.id)
        rowCheck(live, request.expectedRowVersion) // E3
        // E5: the instalment of a month may be anything from 0 to the loan's balance now (BR-PRL-060), not only the standing range.
        val balance = activeLoanBalance(file.id)
        if (request.loanAmount != null && request.loanAmount > balance) {
            throw ApiException(PrlErrorCode.PRL_LOAN_OVERRIDE_INVALID, mapOf("balance" to balance))
        }
        val before = live?.deduction ?: RunDeductionRequest()
        val row = request.copy(advances = null, expectedRowVersion = 0)
        // BR-PRL-059: with advances sent, T-TRE's decisions are replaced through the seam first (inside this transaction: a refusal rolls it back).
        val advancesChanged = request.advances?.let { decide(run, file, it, session) } ?: false
        if (row != before || advancesChanged) {
            val now = clock.instant()
            if (live == null) {
                jdbc
                    .sql(
                        "INSERT INTO payroll_run_deduction (id, tenant_id, run_id, payroll_employee_id, judicial_amount, court_order, " +
                            "loan_amount, loan_reference, fee_mode, fee_amount," +
                            " fee_reference, saved_by, saved_at, created_at, created_by, " +
                            "updated_at, updated_by) VALUES (:id, :tenant, :run, :file, :judicial, :order, :loan, :loanRef, :feeMode, " +
                            ":fee, :feeRef, :user, :now, :now, :user, :now, :user)",
                    ).param("id", UuidV7.generate(now))
                    .param("tenant", TenantContext.require())
                    .param("run", run.id)
                    .param("file", file.id)
                    .params(values(row))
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
                        .params(values(row))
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
                    after =
                        auditOf(row, file.code) +
                            if (advancesChanged) {
                                mapOf(
                                    "advances" to decisionsOf(run, file).map { "${it.number}:${it.decision}" },
                                )
                            } else {
                                emptyMap()
                            },
                ),
            )
            recordMaker(run, "DEDUCTION", session.userId)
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
            decisionsOf(run, file),
            saved?.savedBy,
            saved?.savedAt,
            run.version,
            saved?.version ?: 0,
        )
    }

    // ---- the salary advances (BR-PRL-059) -------------------------------------------------------------------------------------

    /** The `partners` ids of the run's employees (a labour file with a line in it): what `open` and `decide` are given. */
    private fun partnersOf(runId: UUID): List<UUID> =
        jdbc
            .sql(
                "SELECT DISTINCT f.employee_id FROM payroll_run_line l JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND " +
                    "f.id = l.payroll_employee_id WHERE l.tenant_id = :tenant AND l.run_id = :run ORDER BY f.employee_id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query(UUID::class.java)
            .list()
            .filterNotNull()

    /**
     * BR-PRL-053: whoever saves a deduction, a loan or fee override, a decision on a salary advance or the operator's ISR is a maker of the run,
     * so that person can neither approve it nor release a held case of it; the submission reads these rows into the run's makers.
     */
    private fun recordMaker(
        run: PayrollRunService.Run,
        source: String,
        user: UUID,
    ) {
        jdbc
            .sql(
                "INSERT INTO payroll_run_maker (tenant_id, run_id, user_id, source," +
                    " created_at) VALUES (:tenant, :run, :user, :source, :now) " +
                    "ON CONFLICT DO NOTHING",
            ).param("tenant", TenantContext.require())
            .param("run", run.id)
            .param("user", user)
            .param("source", source)
            .param("now", clock.instant().toSqlTimestamp())
            .update()
    }

    private fun decisionsOf(
        run: PayrollRunService.Run,
        file: File,
    ): List<AdvanceDecisionResponse> =
        salaryAdvances
            .getIfAvailable()
            ?.open(listOf(file.partnerId), run.id)
            ?.filter { it.employeeId == file.partnerId && it.decision != null }
            ?.sortedBy { it.number }
            ?.map { AdvanceDecisionResponse(it.advanceId, it.number, checkNotNull(it.decision), it.reason) }
            .orEmpty()

    /**
     * UC-PRL-088 step 5: replaces this employee's decisions, and only this employee's, in T-TRE's set of the run. The run is locked already, so
     * the set read by `open` is the one `decide` replaces whole; an advance `open` does not list for the employee is refused (`NOT_OPEN`), and so
     * is whatever T-TRE refuses. Answers whether the employee's decisions changed (nothing is sent when they did not).
     */
    private fun decide(
        run: PayrollRunService.Run,
        file: File,
        wanted: List<AdvanceDecisionRequest>,
        session: CurrentSession,
    ): Boolean {
        val seam = salaryAdvances.getIfAvailable()
        val current = seam?.open(partnersOf(run.id), run.id).orEmpty()
        val mine = current.filter { it.employeeId == file.partnerId }
        val unknown = wanted.filter { w -> mine.none { it.advanceId == w.advanceId } }
        if (unknown.isNotEmpty()) refused(unknown.map { it.advanceId }, "NOT_OPEN")
        val held = mine.filter { it.decision != null }.associate { it.advanceId to (it.decision to it.reason) }
        val asked = wanted.associate { it.advanceId to (it.decision to it.reason) }
        if (held == asked) return false
        val kept =
            current.filter { it.employeeId != file.partnerId && it.decision != null }.map {
                SalaryAdvanceChoice(it.advanceId, checkNotNull(it.decision), it.reason)
            }
        val refusals =
            checkNotNull(seam).decide(
                run.id,
                run.number,
                run.periodMonth.atEndOfMonth(),
                kept + wanted.map { SalaryAdvanceChoice(it.advanceId, it.decision, it.reason) },
                session.userId,
            )
        if (refusals.isNotEmpty()) refused(refusals.map { it.advanceId }, refusals.first().reason.name)
        return true
    }

    private fun refused(
        advances: List<UUID>,
        reason: String,
    ): Nothing = throw ApiException(PrlErrorCode.PRL_SALARY_ADVANCE_REFUSED, mapOf("advances" to advances, "reason" to reason))

    /** UC-PRL-090: the salary advances due for the settlement's employees, with this run's decision (a read, no lock). */
    @Transactional(readOnly = true)
    fun openAdvances(runId: UUID): RunSalaryAdvancesResponse {
        val run = runs.read(runId, false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (run.kind != RunKind.ORDINARIA || run.periodKind == PayrollPeriodKind.Q1) return RunSalaryAdvancesResponse(emptyList())
        val files =
            jdbc
                .sql(
                    "SELECT DISTINCT f.id, f.employee_id, f.employee_code FROM payroll_run_line l JOIN payroll_employee f ON " +
                        "f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id WHERE l.tenant_id = :tenant AND l.run_id = :run " +
                        "ORDER BY f.employee_code, f.id",
                ).param("tenant", TenantContext.require())
                .param("run", run.id)
                .query { rs, _ ->
                    Triple(
                        rs.getObject("id", UUID::class.java),
                        rs.getObject("employee_id", UUID::class.java),
                        rs.getString("employee_code"),
                    )
                }.list()
        val monthEnd = run.periodMonth.atEndOfMonth()
        val open =
            salaryAdvances
                .getIfAvailable()
                ?.open(files.map { it.second }, run.id)
                ?.filter { it.confirmed && !it.discountDate.isAfter(monthEnd) }
                ?.groupBy { it.employeeId }
                .orEmpty()
        return RunSalaryAdvancesResponse(
            files.map { (fileId, partnerId, code) ->
                RunSalaryAdvanceEmployee(fileId, code, open[partnerId].orEmpty().sortedBy { it.number }.map { advanceOf(it) })
            },
        )
    }

    private fun advanceOf(open: OpenSalaryAdvance) =
        RunSalaryAdvanceResponse(
            open.advanceId,
            open.number,
            open.amount,
            open.discountDate,
            open.accountId,
            open.paymentNumber,
            open.decision,
            open.reason,
            open.claimedByRunNumber,
        )

    // ---- UC-PRL-127 ---------------------------------------------------------------------------------------------------------

    /**
     * What the settlement has stored, whole, so a screen starts from it and a save never replaces what the person did not see. A read with no
     * lock; the seam is asked once for the decisions of every employee that has a deductions row.
     */
    @Transactional(readOnly = true)
    fun readDeductions(runId: UUID): RunDeductionsResponse {
        val run = runs.read(runId, false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (run.kind != RunKind.ORDINARIA || run.periodKind == PayrollPeriodKind.Q1) {
            return RunDeductionsResponse(run.version, emptyList(), emptyList())
        }
        val rows =
            jdbc
                .sql(
                    "SELECT d.id, d.payroll_employee_id, f.employee_id AS partner_id, d.judicial_amount, d.court_order, " +
                        "d.loan_amount, d.loan_reference, d.fee_mode, d.fee_amount, d.fee_reference, d.saved_by, d.saved_at, " +
                        "d.version " +
                        "FROM payroll_run_deduction d " +
                        "JOIN payroll_employee f ON f.tenant_id = d.tenant_id AND f.id = d.payroll_employee_id " +
                        "WHERE d.tenant_id = :tenant AND d.run_id = :run ORDER BY f.employee_code, f.id",
                ).param("tenant", TenantContext.require())
                .param("run", run.id)
                .query { rs, _ ->
                    Triple(
                        rs.getObject("payroll_employee_id", UUID::class.java),
                        rs.getObject("partner_id", UUID::class.java),
                        deductionOf(rs),
                    )
                }.list()
        val decisions =
            salaryAdvances
                .getIfAvailable()
                ?.takeIf { rows.isNotEmpty() }
                ?.open(rows.map { it.second }.distinct(), run.id)
                ?.filter { it.decision != null }
                ?.groupBy { it.employeeId }
                .orEmpty()
        val isrEntries =
            jdbc
                .sql(
                    "SELECT i.id, i.payroll_employee_id, i.mode, i.amount, i.reference, i.estimated, i.saved_by, i.saved_at, " +
                        "i.version FROM " +
                        "payroll_run_isr_entry i JOIN payroll_employee f ON f.tenant_id = i.tenant_id AND f.id = i.payroll_employee_id " +
                        "WHERE i.tenant_id = :tenant AND i.run_id = :run ORDER BY f.employee_code, f.id",
                ).param("tenant", TenantContext.require())
                .param("run", run.id)
                .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to isrOf(rs) }
                .list()
        return RunDeductionsResponse(
            run.version,
            rows.map { (fileId, partnerId, stored) ->
                val row = stored.deduction
                RunDeductionResponse(
                    fileId,
                    row.judicialAmount,
                    row.courtOrder,
                    row.loanAmount,
                    row.loanReference,
                    row.feeMode,
                    row.feeAmount,
                    row.feeReference,
                    decisions[partnerId]
                        .orEmpty()
                        .sortedBy { it.number }
                        .map { AdvanceDecisionResponse(it.advanceId, it.number, checkNotNull(it.decision), it.reason) },
                    stored.savedBy,
                    stored.savedAt,
                    run.version,
                    stored.version,
                )
            },
            isrEntries.map { (fileId, stored) ->
                val entry = checkNotNull(stored.isr)
                RunIsrEntryResponse(
                    fileId,
                    entry.mode,
                    entry.amount,
                    entry.reference,
                    stored.estimated,
                    stored.savedBy,
                    stored.savedAt,
                    run.version,
                    stored.version,
                )
            },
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
        val live = storedIsr(run.id, file.id)
        rowCheck(live, request.expectedRowVersion) // E3
        // BR-PRL-061: AUTOMATICO is the rule's: it clears the entry (kept as a tombstone, with no amount).
        val wanted =
            if (request.mode == IsrMode.OPERADOR) request.copy(expectedRowVersion = 0) else RunIsrEntryRequest(IsrMode.AUTOMATICO)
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
            recordMaker(run, "ISR", session.userId)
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
            saved?.version ?: 0,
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

    /**
     * E3: another person's save of the same row is not the run's change, so the run's version does not catch it: the save names the version of
     * the employee's row the person saw, 0 for none. The run is held, so the row read here is the one written.
     */
    private fun rowCheck(
        row: Stored?,
        expected: Long,
    ) {
        val current = row?.version ?: 0
        if (current != expected) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))
    }

    /** E3: the labour file must have a line in the run. */
    private fun fileOf(
        run: PayrollRunService.Run,
        fileId: UUID,
    ): File =
        jdbc
            .sql(
                "SELECT f.id, f.employee_id, f.employee_code FROM payroll_employee f" +
                    " WHERE f.tenant_id = :tenant AND f.id = :id AND EXISTS " +
                    "(SELECT 1 FROM payroll_run_line l WHERE l.tenant_id = f.tenant_id AND l.run_id = :run AND l.payroll_employee_id = f.id)",
            ).param("tenant", TenantContext.require())
            .param("id", fileId)
            .param("run", run.id)
            .query { rs, _ ->
                File(rs.getObject("id", UUID::class.java), rs.getObject("employee_id", UUID::class.java), rs.getString("employee_code"))
            }.optional()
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
                    "saved_at, version FROM payroll_run_deduction WHERE tenant_id = :tenant AND run_id = :run AND payroll_employee_id = :file",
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
                "SELECT id, mode, amount, reference, estimated, saved_by, saved_at, version FROM payroll_run_isr_entry " +
                    "WHERE tenant_id = :tenant " +
                    "AND run_id = :run AND payroll_employee_id = :file",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .param("file", fileId)
            .query { rs, _ -> isrOf(rs) }
            .optional()
            .orElse(null)

    private fun isrOf(rs: ResultSet): Stored =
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
            rs.getLong("version"),
        )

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
            rs.getLong("version"),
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
