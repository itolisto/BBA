package com.bbacore.payroll.prl

import com.bbacore.approval.api.Approvals
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.payroll.prl.hr.PersonnelControl
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/**
 * UC-PRL-081..083 (T-PRL-RUN RUN-2; BR-PRL-054, BR-PRL-055): the preparer sets a cut's advance, the operator seals its load, and the preparer
 * recalls a submitted advance to edit it. Every operation takes the lock order of the run first (the period, the run); the recall then
 * its round.
 */
@Service
internal class PayrollAdvanceService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val runs: PayrollRunService,
    private val computation: PayrollRunComputation,
    private val cut: PayrollAdvanceCut,
    private val approvals: Approvals,
    private val heldCases: PayrollHeldCaseStore,
    private val control: PersonnelControl,
) {
    // ---- UC-PRL-081 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun setRules(
        id: UUID,
        expectedVersion: Long,
        request: AdvanceRulesRequest,
        session: CurrentSession,
    ): PayrollRunResponse {
        val (run, period) = runs.lockRun(id)
        // As in `create` and `recompute`: the roster is read with the period held `FOR NO KEY UPDATE` (`lockRun`), so a movement written
        // alongside is either in the roster the lines and the run's fingerprint are computed on, or comes after (BR-PRL-076).
        val computedAt = clock.instant().toSqlTimestamp() // read with the period held: RUN-3's `PRL_RUN_ENTRIES_CHANGED` compares with it
        requireDraftAdvance(run) // E4
        runs.versionCheck(run, expectedVersion)
        // As a recomputation: only the preparer changes the draft (the guard checks it too, BR-PRL-021).
        if (session.userId !=
            run.preparedBy
        ) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PrlPermissions.PREPARE))
        }
        if (request.generalRateBp !in 0..MAX_BP) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(GENERAL_RATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 0, "max" to MAX_BP))),
            )
        }
        // Saving the cut computes the lines anew, so it is gated as a recomputation is: the control confirmed (BR-PRL-076).
        control.requireConfirmed(period.id, PayFrequency.MENSUAL_ANTICIPO)
        val rules = rulesOf(request)
        val eligible = computation.advanceLines(period, run.id, AdvanceCut(request.generalRateBp, rules)).associateBy { it.fileId }
        rules.keys.firstOrNull { it !in eligible }?.let {
            throw ApiException(
                PrlErrorCode.PRL_ADVANCE_RULE_INVALID,
                mapOf(
                    "employee" to it.toString(),
                ),
            )
        }
        // BR-PRL-055: each account chosen is checked now (the pair is required at the submission only).
        request.advanceAccountId?.let { cut.checkAdvanceAccount(it) }
        request.bankAccountId?.let { cut.checkBank(it, request.advanceAccountId) } // E3
        val computed = computation.advance(period, run.id, AdvanceCut(request.generalRateBp, rules)) // E2: the ceiling
        // The run's own update goes first: it clears the load's seal, and the rules of a sealed load are refused by the database.
        runs.update(
            run,
            "general_rate_bp = :rate, advance_account_id = :account, bank_account_id = :bank, excess_confirmed = :excess, " +
                "zero_confirmed = :zero, month_confirmed = :month, load_confirmed_by = NULL, load_confirmed_at = NULL, " +
                "load_stamp = NULL, " +
                "gross = :gross, deductions = :deductions, net = :net, employer_cost = :employer, provisions = :provisions, " +
                "employee_count = :employees, line_count = :lines, pending_keys = :pending, roster_fingerprint = :roster, computed_at = :computedAt",
            runs.figures(computed) +
                mapOf(
                    "roster" to computed.rosterFingerprint, // the lines are computed anew on this roster (BR-PRL-076)
                    "computedAt" to computedAt,
                    "rate" to request.generalRateBp,
                    "account" to request.advanceAccountId,
                    "bank" to request.bankAccountId,
                    "excess" to request.excessConfirmed,
                    "zero" to request.zeroConfirmed,
                    "month" to request.monthConfirmed,
                    "pending" to SqlArrayValue("text", *computed.pendingKeys.toTypedArray()),
                ),
            session,
        )
        jdbc
            .sql("DELETE FROM payroll_advance_rule WHERE tenant_id = :tenant AND run_id = :run")
            .param("tenant", TenantContext.require())
            .param("run", id)
            .update()
        val now = clock.instant().toSqlTimestamp()
        rules.forEach { (file, rule) ->
            jdbc
                .sql(
                    "INSERT INTO payroll_advance_rule (tenant_id, run_id, payroll_employee_id, mode, rate_bp, amount, note, created_at, " +
                        "created_by) VALUES (:tenant, :run, :file, :mode, :rate, :amount, :note, :now, :user)",
                ).param("tenant", TenantContext.require())
                .param("run", id)
                .param("file", file)
                .param("mode", rule.mode.name)
                .param("rate", rule.rateBp)
                .param("amount", rule.amount)
                .param("note", rule.note)
                .param("now", now)
                .param("user", session.userId)
                .update()
        }
        replaceLines(run, computed)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_run.advance_rules",
                entityType = PayrollRunService.ENTITY,
                entityId = id,
                before = mapOf("number" to run.number, "net" to run.net, "generalRateBp" to run.generalRateBp),
                after =
                    mapOf(
                        "number" to run.number,
                        "net" to computed.net,
                        "generalRateBp" to request.generalRateBp,
                        "rules" to rules.size,
                        "lines" to computed.lines.size,
                    ),
            ),
        )
        return runs.get(id, session)
    }

    /** UC-PRL-081 E2: the rules as the body gave them, each checked on its own (BR-PRL-054). */
    private fun rulesOf(request: AdvanceRulesRequest): Map<UUID, AdvanceRule> {
        val rules = linkedMapOf<UUID, AdvanceRule>()
        request.rules.forEach { item ->
            val bad = ApiException(PrlErrorCode.PRL_ADVANCE_RULE_INVALID, mapOf("employee" to item.employeeId.toString()))
            val note = item.note?.trim()
            val valid =
                when (item.mode) {
                    AdvanceMode.GENERAL -> item.rateBp == null && item.amount == null && note == null
                    AdvanceMode.PORCENTAJE -> item.rateBp in 0..MAX_BP && item.amount == null && note == null
                    AdvanceMode.MONTO -> item.rateBp == null && item.amount in 1..MAX_AMOUNT && note == null
                    AdvanceMode.OMITIR ->
                        item.rateBp == null &&
                            item.amount == null &&
                            note != null &&
                            note.length in NOTE_MIN..NOTE_MAX &&
                            note.none { it.isISOControl() }
                }
            if (!valid || rules.put(item.employeeId, AdvanceRule(item.mode, item.rateBp, item.amount, note)) != null) throw bad
        }
        return rules
    }

    // ---- UC-PRL-082 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun confirmLoad(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): PayrollRunResponse {
        val (run, period) = runs.lockRun(id)
        requireDraftAdvance(run) // E2
        runs.versionCheck(run, expectedVersion)
        val lines = cut.lines(run, period)
        // E3: the lines the run holds are the ones the rules, the salaries and the documents give now; else it is recomputed first.
        if (!cut.isCurrent(run, lines)) throw ApiException(PrlErrorCode.PRL_ADVANCE_LOAD_UNCONFIRMED, mapOf("stale" to true))
        lines.filter { it.overCeiling }.map { it.code }.takeIf { it.isNotEmpty() }?.let {
            throw ApiException(PrlErrorCode.PRL_ADVANCE_OVER_CEILING, mapOf("employees" to it.take(MAX_LISTED)))
        }
        val now = clock.instant()
        runs.update(
            run,
            "load_confirmed_by = :user, load_confirmed_at = :at, load_stamp = :stamp",
            mapOf("user" to session.userId, "at" to now.toSqlTimestamp(), "stamp" to cut.stamp(run, lines)),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_run.load_confirm",
                entityType = PayrollRunService.ENTITY,
                entityId = id,
                after = mapOf("number" to run.number, "net" to run.net, "employees" to run.employeeCount),
            ),
        )
        return runs.get(id, session)
    }

    // ---- UC-PRL-083 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun recall(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): PayrollRunResponse {
        val (run, _) = runs.lockRun(id)
        if (run.kind != RunKind.ANTICIPO ||
            (run.status != RunStatus.EN_REVISION && run.status != RunStatus.VALIDADA)
        ) {
            throw runs.statusInvalid(run) // E2
        }
        runs.versionCheck(run, expectedVersion)
        if (session.userId != run.preparedBy) throw ApiException(PrlErrorCode.PRL_RECALL_NOT_PREPARER) // E3
        approvals.withdraw(checkNotNull(run.roundId), session.userId)
        // BR-PRL-052: the marks not yet sent are taken back with the recall, as with a return.
        heldCases.removeMarked(run.id, session.userId)
        runs.update(
            run,
            "status = 'BORRADOR', reviewed_by = NULL, reviewed_at = NULL, load_confirmed_by = NULL, load_confirmed_at = NULL, load_stamp = NULL",
            emptyMap(),
            session,
        )
        // The history is kept once the run is a draft again (its guard): the cut and the lines are unchanged by the recall.
        val revision = keepRevision(run, session.userId)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_run.recall",
                entityType = PayrollRunService.ENTITY,
                entityId = id,
                before = mapOf("number" to run.number, "status" to run.status.name),
                after = mapOf("number" to run.number, "status" to RunStatus.BORRADOR.name, "revision" to revision),
            ),
        )
        return runs.get(id, session)
    }

    /** The recall's history (BR-PRL-054): the cut, the lines and the rules as they stood when the preparer took the run back. */
    private fun keepRevision(
        run: PayrollRunService.Run,
        actor: UUID,
    ): Int {
        val next =
            jdbc
                .sql("SELECT count(*) + 1 FROM payroll_run_revision WHERE tenant_id = :tenant AND run_id = :run")
                .param("tenant", TenantContext.require())
                .param("run", run.id)
                .query(Int::class.java)
                .single()
        jdbc
            .sql(
                "INSERT INTO payroll_run_revision (tenant_id, run_id, revision, prepared_by, reviewed_by, snapshot, " +
                    "recalled_by, recalled_at, round_id) " +
                    "SELECT r.tenant_id, r.id, :revision, r.prepared_by, :reviewer, jsonb_build_object('generalRateBp', " +
                    "r.general_rate_bp, " +
                    "'advanceAccountId', r.advance_account_id, 'bankAccountId', r.bank_account_id, 'excessConfirmed', " +
                    "r.excess_confirmed, " +
                    "'zeroConfirmed', r.zero_confirmed, 'monthConfirmed', r.month_confirmed, 'net', r.net, " +
                    "'lines', (SELECT coalesce(jsonb_agg(jsonb_build_object('employee', l.payroll_employee_id, 'amount', l.amount) " +
                    "ORDER BY l.payroll_employee_id), '[]'::jsonb) FROM payroll_run_line l WHERE l.tenant_id = r.tenant_id AND " +
                    "l.run_id = r.id), " +
                    "'rules', (SELECT coalesce(jsonb_agg(jsonb_build_object('employee', a.payroll_employee_id, 'mode', a.mode, " +
                    "'rateBp', a.rate_bp, 'amount', a.amount, 'note', a.note) ORDER BY a.payroll_employee_id), '[]'::jsonb) " +
                    "FROM payroll_advance_rule a WHERE a.tenant_id = r.tenant_id AND a.run_id = r.id)), :actor, :now, r.round_id " +
                    "FROM payroll_run r WHERE r.tenant_id = :tenant AND r.id = :run",
            ).param("revision", next)
            .param("reviewer", run.reviewedBy)
            .param("actor", actor)
            .param("now", clock.instant().toSqlTimestamp())
            .param("tenant", TenantContext.require())
            .param("run", run.id)
            .update()
        return next
    }

    // ---- shared -------------------------------------------------------------------------------------------------------------

    private fun requireDraftAdvance(run: PayrollRunService.Run) {
        if (run.kind != RunKind.ANTICIPO || run.status != RunStatus.BORRADOR) throw runs.statusInvalid(run)
    }

    private fun replaceLines(
        run: PayrollRunService.Run,
        computed: Computation,
    ) {
        jdbc
            .sql("DELETE FROM payroll_run_line WHERE tenant_id = :tenant AND run_id = :run")
            .param("tenant", TenantContext.require())
            .param("run", run.id)
            .update()
        if (computed.lines.isNotEmpty()) runs.insertLines(run.id, computed.lines)
    }

    private companion object {
        const val GENERAL_RATE = "generalRateBp"
        const val MAX_BP = 10_000
        const val MAX_AMOUNT = 1_000_000_000_000L
        const val NOTE_MIN = 3
        const val NOTE_MAX = 160
        const val MAX_LISTED = 100
    }
}
