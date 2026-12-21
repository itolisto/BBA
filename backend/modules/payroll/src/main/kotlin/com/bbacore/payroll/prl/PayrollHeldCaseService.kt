package com.bbacore.payroll.prl

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.RoundRole
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.segregationOfDuties
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.partners.api.Employees
import com.bbacore.payroll.api.SalaryAdvances
import com.bbacore.payroll.prl.hr.MovementViews
import com.bbacore.payroll.prl.hr.PersonnelMovements
import com.bbacore.payroll.prl.hr.RegisteredMovement
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** One held case as the services read it. */
internal class CaseRow(
    val id: UUID,
    val runId: UUID,
    val fileId: UUID,
    val code: String,
    val stage: CaseStage,
    val note: String,
    val markedBy: UUID,
    val markedAt: Instant,
    val removed: Boolean,
    val roundId: UUID?,
    val sentBy: UUID?,
    val sentAt: Instant?,
    val outcome: CaseOutcome?,
    val answerNote: String?,
    val answeredBy: UUID?,
    val answeredAt: Instant?,
    val askNote: String?,
    val releasedBy: UUID?,
    val releasedAt: Instant?,
    val finalNet: Long?,
    val version: Long,
)

/**
 * The held cases' rows, for the run's service and the case service alike (BR-PRL-052): reads and the plain moves, no rule beyond the
 * database's guard. It joins the caller's transaction.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class PayrollHeldCaseStore(
    private val jdbc: JdbcClient,
    private val clock: Clock,
) {
    fun byId(
        id: UUID,
        lock: Boolean,
    ): CaseRow? =
        jdbc
            .sql("$SELECT WHERE c.tenant_id = :tenant AND c.id = :id" + if (lock) " FOR NO KEY UPDATE OF c" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> caseOf(rs) }
            .optional()
            .orElse(null)

    /** The run's cases not taken back, by employee code. */
    fun liveOf(runId: UUID): List<CaseRow> =
        jdbc
            .sql("$SELECT WHERE c.tenant_id = :tenant AND c.run_id = :run AND c.removed_by IS NULL ORDER BY f.employee_code, c.id")
            .param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ -> caseOf(rs) }
            .list()

    /** The cases of the run that are not yet released (a lot's payment and the run's payment wait for them). */
    fun openCount(runId: UUID): Int = liveOf(runId).count { it.stage != CaseStage.RESUELTA }

    /** UC-PRL-022: every mark of the run goes to the accountant with the approval. Answers the employees held. */
    fun sendMarked(
        runId: UUID,
        actor: UUID,
    ): List<UUID> {
        val marked = liveOf(runId).filter { it.stage == CaseStage.MARCADA }
        val now = clock.instant().toSqlTimestamp()
        marked.forEach { case ->
            val updated =
                jdbc
                    .sql(
                        "UPDATE payroll_held_case SET stage = 'CONTABILIDAD', sent_by = :user, sent_at = :now, updated_at = :now, " +
                            "updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id AND stage = 'MARCADA'",
                    ).param("user", actor)
                    .param("now", now)
                    .param("tenant", TenantContext.require())
                    .param("id", case.id)
                    .update()
            check(updated == 1) { "the run is locked, so its marks are the ones read" }
        }
        return marked.map { it.fileId }
    }

    /** A return from `EN_REVISION` or `VALIDADA` takes back every mark not yet sent. */
    fun removeMarked(
        runId: UUID,
        actor: UUID,
    ) {
        val now = clock.instant().toSqlTimestamp()
        liveOf(runId).filter { it.stage == CaseStage.MARCADA }.forEach { case ->
            jdbc
                .sql(
                    "UPDATE payroll_held_case SET removed_by = :user, removed_at = :now, updated_at = :now, updated_by = :user, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id",
                ).param("user", actor)
                .param("now", now)
                .param("tenant", TenantContext.require())
                .param("id", case.id)
                .update()
        }
    }

    internal fun caseOf(rs: java.sql.ResultSet) =
        CaseRow(
            id = rs.getObject("id", UUID::class.java),
            runId = rs.getObject("run_id", UUID::class.java),
            fileId = rs.getObject("payroll_employee_id", UUID::class.java),
            code = rs.getString("employee_code"),
            stage = CaseStage.valueOf(rs.getString("stage")),
            note = rs.getString("note"),
            markedBy = rs.getObject("marked_by", UUID::class.java),
            markedAt = checkNotNull(rs.instantOrNull("marked_at")),
            removed = rs.getObject("removed_by", UUID::class.java) != null,
            roundId = rs.getObject("round_id", UUID::class.java),
            sentBy = rs.getObject("sent_by", UUID::class.java),
            sentAt = rs.instantOrNull("sent_at"),
            outcome = rs.getString("outcome")?.let(CaseOutcome::valueOf),
            answerNote = rs.getString("answer_note"),
            answeredBy = rs.getObject("answered_by", UUID::class.java),
            answeredAt = rs.instantOrNull("answered_at"),
            askNote = rs.getString("ask_note"),
            releasedBy = rs.getObject("released_by", UUID::class.java),
            releasedAt = rs.instantOrNull("released_at"),
            finalNet = rs.getLong("final_net").takeUnless { rs.wasNull() },
            version = rs.getLong("version"),
        )

    companion object {
        const val SELECT =
            "SELECT c.id, c.run_id, c.payroll_employee_id, f.employee_code, c.stage, c.note, c.marked_by, c.marked_at, c.removed_by, " +
                "c.round_id, c.sent_by, c.sent_at, c.outcome, c.answer_note, c.answered_by, c.answered_at, c.ask_note, c.released_by, " +
                "c.released_at, c.final_net, c.version FROM payroll_held_case c " +
                "JOIN payroll_employee f ON f.tenant_id = c.tenant_id AND f.id = c.payroll_employee_id"
    }
}

/**
 * UC-PRL-075..080 (BR-PRL-052, BR-PRL-053): Gerencia holds an employee out of a run under review, the accountant answers with an
 * outcome whose lines are computed and stored, Gerencia releases or asks again. Lock order: the period, the run, the case, its round.
 * The case's own round is `PAYROLL_HELD_CASE` of one step (ADR-0017 amendment 23). The database proves each move again.
 */
@Service
internal class PayrollHeldCaseService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val actors: ActorDirectory,
    private val runs: PayrollRunService,
    private val lots: PayrollLotService,
    private val store: PayrollHeldCaseStore,
    private val approvals: Approvals,
    private val computation: PayrollRunComputation,
    private val movements: PersonnelMovements,
    private val employees: Employees,
    private val salaryAdvances: ObjectProvider<SalaryAdvances>,
) {
    // ---- UC-PRL-075 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun mark(
        runId: UUID,
        expectedVersion: Long,
        request: HeldCaseMarkRequest,
        session: CurrentSession,
    ): HeldCaseResponse {
        val (run, _) = runs.lockRun(runId)
        if (run.status != RunStatus.VALIDADA) throw runs.statusInvalid(run) // E2
        runs.versionCheck(run, expectedVersion)
        requireMayApprove(run, session.userId) // E3
        val recipient = lots.recipients(run.id).firstOrNull { it.fileId == request.employeeId }
        if (recipient == null) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError("employeeId", FieldErrorCode.REFERENCE_NOT_FOUND)),
            )
        }
        store.liveOf(run.id).firstOrNull { it.fileId == recipient.fileId }?.let {
            throw ApiException(PrlErrorCode.PRL_CASE_STATUS_INVALID, mapOf("stage" to it.stage.name))
        }
        val id = UuidV7.generate(clock.instant())
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO payroll_held_case (id, tenant_id, run_id, payroll_employee_id, stage, note, marked_by, " +
                    "marked_at, created_at, " +
                    "updated_at, updated_by, version) VALUES (:id, :tenant, :run, :file, 'MARCADA', :note, :user, :now, :now, :now, :user, 1)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("run", run.id)
            .param("file", recipient.fileId)
            .param("note", request.note)
            .param("user", session.userId)
            .param("now", now)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_held_case.mark",
                entityType = ENTITY,
                entityId = id,
                after = mapOf("run" to run.number, "employee" to recipient.code, "note" to request.note),
            ),
        )
        return get(id)
    }

    /** The marker's bars (UC-PRL-075 E3, UC-PRL-076): the approval's own: none of the run's submitter, makers or reviewer, nor its validator. */
    private fun requireMayApprove(
        run: PayrollRunService.Run,
        user: UUID,
    ) {
        if (user == run.validatedBy) throw ApiException(PrlErrorCode.PRL_APPROVER_IS_VALIDATOR)
        if (user == run.submittedBy) throw segregationOfDuties(StepKind.APPROVE, RoundRole.SUBMITTER)
        if (user in lots.makersOf(run.id)) throw segregationOfDuties(StepKind.APPROVE, RoundRole.EDITOR)
        if (user == run.reviewedBy) throw segregationOfDuties(StepKind.APPROVE, RoundRole.VALIDATOR)
    }

    // ---- UC-PRL-076 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun remove(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): HeldCaseResponse {
        val located = store.byId(id, lock = false)?.takeUnless { it.removed } ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val (run, _) = runs.lockRun(located.runId)
        val case = checkNotNull(store.byId(id, lock = true))
        if (case.removed ||
            case.stage != CaseStage.MARCADA
        ) {
            throw ApiException(PrlErrorCode.PRL_CASE_STATUS_INVALID, mapOf("stage" to case.stage.name))
        }
        if (run.status != RunStatus.VALIDADA) throw runs.statusInvalid(run)
        versionCheck(case, expectedVersion)
        requireMayApprove(run, session.userId)
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "UPDATE payroll_held_case SET removed_by = :user, removed_at = :now, updated_at = :now, updated_by = :user, " +
                    "version = version + 1 WHERE tenant_id = :tenant AND id = :id",
            ).param("user", session.userId)
            .param("now", now)
            .param("tenant", TenantContext.require())
            .param("id", id)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_held_case.unmark",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("run" to run.number, "employee" to case.code, "stage" to case.stage.name),
            ),
        )
        return get(id)
    }

    // ---- UC-PRL-077 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun answer(
        id: UUID,
        expectedVersion: Long,
        request: HeldCaseAnswerRequest,
        session: CurrentSession,
    ): HeldCaseResponse {
        val (run, period, case) = lockCase(id)
        if (case.stage !=
            CaseStage.CONTABILIDAD
        ) {
            throw ApiException(PrlErrorCode.PRL_CASE_STATUS_INVALID, mapOf("stage" to case.stage.name))
        }
        if (run.status != RunStatus.APROBADA) throw runs.statusInvalid(run)
        versionCheck(case, expectedVersion)
        val makers = lots.makersOf(run.id)
        if (session.userId ==
            case.sentBy
        ) {
            throw ApiException(PrlErrorCode.PRL_MAKER_NOT_INDEPENDENT, mapOf("role" to "ANSWERER", "source" to "SENDER"))
        }
        makers[session.userId]?.let {
            throw ApiException(
                PrlErrorCode.PRL_MAKER_NOT_INDEPENDENT,
                mapOf("role" to "ANSWERER", "source" to it),
            )
        }
        val lines = outcomeLines(run, period, case, request.outcome)
        val net = netOf(lines)
        jdbc
            .sql("DELETE FROM payroll_held_case_line WHERE tenant_id = :tenant AND held_case_id = :case")
            .param("tenant", TenantContext.require())
            .param("case", id)
            .update()
        insertLines(id, lines)
        val round = approvals.submit(Subject(SubjectType.PAYROLL_HELD_CASE, id), session.userId)
        // The run's makers, its reviewer and the one who held the case are noted as editors: the engine bars them from the release.
        (makers.keys + setOfNotNull(run.reviewedBy, case.markedBy) - session.userId).forEach { approvals.recordEdit(round.id, it) }
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "UPDATE payroll_held_case SET stage = 'GERENCIA', round_id = :round, outcome = :outcome, answer_note = :note, " +
                    "answered_by = :user, answered_at = :now, updated_at = :now, updated_by = :user, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND id = :id",
            ).param("round", round.id)
            .param("outcome", request.outcome.name)
            .param("note", request.note)
            .param("user", session.userId)
            .param("now", now)
            .param("tenant", TenantContext.require())
            .param("id", id)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_held_case.answer",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("run" to run.number, "employee" to case.code, "stage" to case.stage.name),
                after = mapOf("outcome" to request.outcome.name, "note" to request.note, "net" to net, "lines" to lines.size),
            ),
        )
        return get(id)
    }

    // ---- UC-PRL-078 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun release(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): HeldCaseResponse {
        val (run, period, case) = lockCase(id)
        if (case.stage != CaseStage.GERENCIA) throw ApiException(PrlErrorCode.PRL_CASE_STATUS_INVALID, mapOf("stage" to case.stage.name))
        if (run.status != RunStatus.APROBADA) throw runs.statusInvalid(run)
        versionCheck(case, expectedVersion)
        requireMayDecide(run, case, session.userId, "RELEASER")
        lots.lockLotsOf(run.id) // the lock order of PayrollLotService.lockLotsOf: the run's lots before the employee's row
        val outcome = checkNotNull(case.outcome)
        // (1) the outcome's lines again, compared with those stored at the answer.
        val stored = storedLines(id)
        val fresh = outcomeLines(run, period, case, outcome)
        if (signature(stored) != signature(fresh)) throw ApiException(PrlErrorCode.PRL_CASE_CHANGED, mapOf("employee" to case.code))
        // The snapshot is what pays: an employee whose method or bank details moved since the submission is refused, as at the approval.
        if (netOf(fresh) > 0 && recipientMoved(run, case)) {
            throw ApiException(PrlErrorCode.PRL_RECIPIENT_CHANGED, mapOf("employees" to listOf(case.code)))
        }
        // (2) the engine's APPROVE closes the round.
        approvals.approve(checkNotNull(case.roundId), session.userId)
        // (3) the outcome's effect: the movement of the fortnight, or the previous salary.
        val movement = movementOf(run, case.fileId, outcome)
        when (outcome) {
            CaseOutcome.RETIRAR_ALTA, CaseOutcome.RETIRAR_BAJA ->
                movement?.let { movements.withdrawForCase(it.id, case.answerNote.orEmpty(), session.userId) }
            CaseOutcome.CONFIRMAR ->
                movement?.let {
                    movements.authoriseForCase(it.id, run.id, session.userId, MovementViews.EMPLOYEE_VERIFY in session.permissions)
                }
            CaseOutcome.SUELDO_ANTERIOR -> writeCaseSalary(case, period, session)
        }
        // (4) the case is RESUELTA with its final net.
        val finalNet = netOf(stored)
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "UPDATE payroll_held_case SET stage = 'RESUELTA', released_by = :user, released_at = :now, final_net = :net, " +
                    "updated_at = :now, updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id",
            ).param("user", session.userId)
            .param("now", now)
            .param("net", finalNet)
            .param("tenant", TenantContext.require())
            .param("id", id)
            .update()
        // RUN-4 (BR-PRL-059): an Alta withdrawn leaves nothing to recover the employee's salary advance with: its decision is released, the
        // advance stays PAGADO and open for the next month. The case is RESUELTA first (the decision guard reads it).
        if (outcome == CaseOutcome.RETIRAR_ALTA) {
            val partner =
                jdbc
                    .sql("SELECT employee_id FROM payroll_employee WHERE tenant_id = :tenant AND id = :id")
                    .param("tenant", TenantContext.require())
                    .param("id", case.fileId)
                    .query(UUID::class.java)
                    .single()
            salaryAdvances.getIfAvailable()?.releaseEmployees(run.id, listOf(partner), session.userId)
        }
        // (5), (6) the employee joins the open lot, or a complementary one; a lot of total 0 is paid at once.
        var lotId: UUID? = null
        if (stored.isNotEmpty()) lotId = place(run, case, finalNet, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_held_case.release",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("run" to run.number, "employee" to case.code, "stage" to case.stage.name),
                after = mapOf("outcome" to outcome.name, "finalNet" to finalNet, "lot" to lotId?.toString()),
            ),
        )
        runs.settleIfDone(run.id, session)
        return get(id)
    }

    /** The release's and the question's bars: the engine bars the round's submitter and editors; the makers get their own code (BR-PRL-053). */
    private fun requireMayDecide(
        run: PayrollRunService.Run,
        case: CaseRow,
        user: UUID,
        role: String,
    ) {
        lots
            .makersOf(
                run.id,
            )[user]
            ?.let { throw ApiException(PrlErrorCode.PRL_MAKER_NOT_INDEPENDENT, mapOf("role" to role, "source" to it)) }
        if (user == run.reviewedBy || user == case.markedBy) throw segregationOfDuties(StepKind.APPROVE, RoundRole.EDITOR)
        if (user == case.answeredBy) throw segregationOfDuties(StepKind.APPROVE, RoundRole.SUBMITTER)
    }

    private fun recipientMoved(
        run: PayrollRunService.Run,
        case: CaseRow,
    ): Boolean {
        val snapshot = lots.recipients(run.id).firstOrNull { it.fileId == case.fileId } ?: return true
        val net = lots.netsOf(run.id).firstOrNull { it.fileId == case.fileId } ?: return true
        val partner = employees.lockAll(listOf(net.partnerId))[net.partnerId]
        if (snapshot.method == PaymentMethod.CHEQUE) return false
        return partner?.bankVerified != true ||
            partner.bankName != snapshot.bankName ||
            partner.bankAccountType != snapshot.accountType ||
            partner.bankAccountNumber != snapshot.accountNumber
    }

    /** The previous salary of a `SUELDO_ANTERIOR` case, written for the record (BR-PRL-020); no reader of the file's salary sees it. */
    private fun writeCaseSalary(
        case: CaseRow,
        period: PayrollPeriodService.Stored,
        session: CurrentSession,
    ) {
        val change = periodChange(case.fileId, period) ?: throw ApiException(PrlErrorCode.PRL_CASE_CHANGED, mapOf("employee" to case.code))
        val now = clock.instant()
        jdbc
            .sql(
                "INSERT INTO payroll_salary (id, tenant_id, payroll_employee_id, valid_from, monthly_salary, kind, reason, held_case_id, " +
                    "created_at, created_by) VALUES (:id, :tenant, :file, :from, :salary, 'CASO', :reason, :case, :now, :user)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", TenantContext.require())
            .param("file", case.fileId)
            .param("from", change.validFrom)
            .param("salary", change.previous)
            .param("reason", "Caso retenido: sueldo anterior")
            .param("case", case.id)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
    }

    /** Puts the released case's employee in a lot (BR-PRL-051); answers the lot's id. */
    private fun place(
        run: PayrollRunService.Run,
        case: CaseRow,
        finalNet: Long,
        session: CurrentSession,
    ): UUID {
        val snapshot = checkNotNull(lots.recipients(run.id).firstOrNull { it.fileId == case.fileId }) { "a held employee is a recipient" }
        val line =
            PayrollLotService.Instruction(
                case.fileId,
                case.code,
                snapshot.method,
                snapshot.bankName,
                snapshot.accountType,
                snapshot.accountNumber,
                finalNet,
            )
        val spec = PayrollLotService.Spec(line, "CASE", case.id)
        val all = lots.lotsOf(run.id)
        val open = all.firstOrNull { it.status == LotStatus.POR_PAGAR }
        if (open != null) {
            jdbc
                .sql(
                    "UPDATE payroll_lot SET amount = amount + :net, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND status = 'POR_PAGAR'",
                ).param("net", finalNet)
                .param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", open.id)
                .update()
            jdbc
                .sql(
                    "INSERT INTO payroll_lot_line (tenant_id, lot_id, payroll_employee_id, source, held_case_id, method, bank_name, " +
                        "account_type, account_number, net, created_at, created_by) VALUES (:tenant, :lot, :file, 'CASE', " +
                        ":case, :method, " +
                        ":bank, :type, :account, :net, :now, :user)",
                ).param("tenant", TenantContext.require())
                .param("lot", open.id)
                .param("file", line.fileId)
                .param("case", case.id)
                .param("method", line.method.name)
                .param("bank", line.bankName)
                .param("type", line.accountType)
                .param("account", line.accountNumber)
                .param("net", finalNet)
                .param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .update()
            return open.id
        }
        val lot = lots.createLot(run, all.size, listOf(spec), session.userId)
        if (lot.amount == 0L) lots.postZeroLot(run, lot, session.userId)
        return lot.id
    }

    // ---- UC-PRL-079 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun ask(
        id: UUID,
        expectedVersion: Long,
        request: HeldCaseAskRequest,
        session: CurrentSession,
    ): HeldCaseResponse {
        val (run, _, case) = lockCase(id)
        if (case.stage != CaseStage.GERENCIA) throw ApiException(PrlErrorCode.PRL_CASE_STATUS_INVALID, mapOf("stage" to case.stage.name))
        if (run.status != RunStatus.APROBADA) throw runs.statusInvalid(run)
        versionCheck(case, expectedVersion)
        requireMayDecide(run, case, session.userId, "RELEASER")
        approvals.reject(checkNotNull(case.roundId), session.userId, request.note)
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "UPDATE payroll_held_case SET stage = 'CONTABILIDAD', ask_note = :note, asked_by = :user, asked_at = " +
                    ":now, outcome = NULL, " +
                    "answer_note = NULL, answered_by = NULL, answered_at = NULL, updated_at = :now, updated_by = :user, " +
                    "version = version + 1 " +
                    "WHERE tenant_id = :tenant AND id = :id",
            ).param("note", request.note)
            .param("user", session.userId)
            .param("now", now)
            .param("tenant", TenantContext.require())
            .param("id", id)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_held_case.ask",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("run" to run.number, "employee" to case.code, "outcome" to case.outcome?.name, "answer" to case.answerNote),
                after = mapOf("stage" to CaseStage.CONTABILIDAD.name, "askNote" to request.note),
            ),
        )
        return get(id)
    }

    // ---- the outcome's lines -------------------------------------------------------------------------------------------------

    private class Change(
        val validFrom: LocalDate,
        val previous: Long,
    )

    /** The last salary change effective in the period and the salary in force before it (null when none: the hire is not a change). */
    private fun periodChange(
        fileId: UUID,
        period: PayrollPeriodService.Stored,
    ): Change? {
        val from =
            jdbc
                .sql(
                    "SELECT valid_from FROM payroll_salary WHERE tenant_id = :tenant AND payroll_employee_id = :file AND kind <> 'CASO' " +
                        "AND valid_from BETWEEN :start AND :end ORDER BY valid_from DESC LIMIT 1",
                ).param("tenant", TenantContext.require())
                .param("file", fileId)
                .param("start", period.startDate)
                .param("end", period.endDate)
                .query(LocalDate::class.java)
                .optional()
                .orElse(null) ?: return null
        val previous =
            jdbc
                .sql(
                    "SELECT monthly_salary FROM payroll_salary WHERE tenant_id = :tenant AND payroll_employee_id = :file " +
                        "AND kind <> 'CASO' " +
                        "AND valid_from < :from ORDER BY valid_from DESC LIMIT 1",
                ).param("tenant", TenantContext.require())
                .param("file", fileId)
                .param("from", from)
                .query(Long::class.java)
                .optional()
                .orElse(null) ?: return null
        return Change(from, previous)
    }

    /**
     * The lines an outcome gives the employee (BR-PRL-052): `CONFIRMAR` and `RETIRAR_BAJA` the run's own, `RETIRAR_ALTA` none,
     * `SUELDO_ANTERIOR` the run's computation of the one employee at the salary before the period's change. An outcome that does not
     * apply answers `PRL_CASE_OUTCOME_INVALID`: a `RETIRAR_*` one when the fortnight registers no movement of its kind for the employee, `SUELDO_ANTERIOR` when no salary change took effect in the period.
     */
    private fun outcomeLines(
        run: PayrollRunService.Run,
        period: PayrollPeriodService.Stored,
        case: CaseRow,
        outcome: CaseOutcome,
    ): List<RunLineRow> =
        when (outcome) {
            CaseOutcome.CONFIRMAR -> runLinesOf(run.id, case.fileId)
            CaseOutcome.RETIRAR_ALTA, CaseOutcome.RETIRAR_BAJA -> {
                if (movementOf(run, case.fileId, outcome) == null) {
                    throw ApiException(PrlErrorCode.PRL_CASE_OUTCOME_INVALID, mapOf("outcome" to outcome.name, "reason" to "NO_MOVEMENT"))
                }
                val own = runLinesOf(run.id, case.fileId)
                // RUN-4 (BR-PRL-059): the release of a RETIRAR_ALTA frees the employee's salary advances (`releaseOf`).
                if (outcome == CaseOutcome.RETIRAR_ALTA) emptyList() else own
            }
            CaseOutcome.SUELDO_ANTERIOR -> {
                val change =
                    periodChange(case.fileId, period)
                        ?: throw ApiException(
                            PrlErrorCode.PRL_CASE_OUTCOME_INVALID,
                            mapOf(
                                "outcome" to outcome.name,
                                "reason" to "NO_SALARY_CHANGE",
                            ),
                        )
                computation.ordinary(period, run.frequency, run.id, run.advanceRunId, case.fileId, change.previous).lines
            }
        }

    /**
     * The fortnight's registered movement the outcome acts on (BR-PRL-071): `RETIRAR_ALTA` an Alta, `RETIRAR_BAJA` a Baja,
     * `CONFIRMAR` whichever the employee has (an IGSS suspension too); null when there is none, or for `SUELDO_ANTERIOR`.
     */
    private fun movementOf(
        run: PayrollRunService.Run,
        fileId: UUID,
        outcome: CaseOutcome,
    ): RegisteredMovement? {
        val kind =
            when (outcome) {
                CaseOutcome.RETIRAR_ALTA -> "ALTA"
                CaseOutcome.RETIRAR_BAJA -> "BAJA"
                CaseOutcome.CONFIRMAR -> null
                CaseOutcome.SUELDO_ANTERIOR -> return null
            }
        return movements
            .registered(run.periodId, run.frequency)
            .firstOrNull { it.payrollEmployeeId == fileId && (kind == null || it.kind == kind) }
    }

    private fun runLinesOf(
        runId: UUID,
        fileId: UUID,
    ): List<RunLineRow> =
        jdbc
            .sql(
                "SELECT concept, quantity, amount, branch_id, cost_centre_id, business_line_id, project_id, " +
                    "adjust_reason, salary_changed, salary_advance_id, salary_advance_number, salary_advance_account_id " +
                    "FROM payroll_run_line WHERE tenant_id = :tenant AND run_id = :run AND payroll_employee_id = :file ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .param("file", fileId)
            .query { rs, _ -> lineOf(rs, fileId) }
            .list()

    private fun storedLines(caseId: UUID): List<RunLineRow> =
        jdbc
            .sql(
                "SELECT payroll_employee_id, concept, quantity, amount, branch_id, cost_centre_id, business_line_id, project_id, " +
                    "adjust_reason, salary_changed, salary_advance_id, salary_advance_number, salary_advance_account_id " +
                    "FROM payroll_held_case_line WHERE tenant_id = :tenant AND held_case_id = :case ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("case", caseId)
            .query { rs, _ -> lineOf(rs, rs.getObject("payroll_employee_id", UUID::class.java)) }
            .list()

    private fun lineOf(
        rs: java.sql.ResultSet,
        fileId: UUID,
    ) = RunLineRow(
        fileId = fileId,
        concept = rs.getString("concept"),
        quantity = rs.getLong("quantity").takeUnless { rs.wasNull() },
        amount = rs.getLong("amount"),
        branchId = checkNotNull(rs.getObject("branch_id", UUID::class.java)),
        costCentreId = rs.getObject("cost_centre_id", UUID::class.java),
        businessLineId = rs.getObject("business_line_id", UUID::class.java),
        projectId = rs.getObject("project_id", UUID::class.java),
        adjustReason = rs.getString("adjust_reason"),
        salaryChanged = rs.getBoolean("salary_changed"),
        salaryAdvanceId = rs.getObject("salary_advance_id", UUID::class.java),
        salaryAdvanceNumber = rs.getString("salary_advance_number"),
        salaryAdvanceAccountId = rs.getObject("salary_advance_account_id", UUID::class.java),
    )

    private fun insertLines(
        caseId: UUID,
        lines: List<RunLineRow>,
    ) {
        lines.forEachIndexed { index, line ->
            jdbc
                .sql(
                    "INSERT INTO payroll_held_case_line (tenant_id, held_case_id, line_no, payroll_employee_id, concept, " +
                        "quantity, amount, " +
                        "branch_id, cost_centre_id, business_line_id, project_id, adjust_reason, salary_changed, salary_advance_id, " +
                        "salary_advance_number, salary_advance_account_id) VALUES " +
                        "(:tenant, :case, :no, " +
                        ":file, :concept, :quantity, :amount, :branch, :cc, :bl, :project, :reason, :changed, :advance, " +
                        ":advanceNumber, :advanceAccount)",
                ).param("tenant", TenantContext.require())
                .param("case", caseId)
                .param("no", index + 1)
                .param("file", line.fileId)
                .param("concept", line.concept)
                .param("quantity", line.quantity)
                .param("amount", line.amount)
                .param("branch", line.branchId)
                .param("cc", line.costCentreId)
                .param("bl", line.businessLineId)
                .param("project", line.projectId)
                .param("reason", line.adjustReason)
                .param("changed", line.salaryChanged)
                .param("advance", line.salaryAdvanceId)
                .param("advanceNumber", line.salaryAdvanceNumber)
                .param("advanceAccount", line.salaryAdvanceAccountId)
                .update()
        }
    }

    private fun netOf(lines: List<RunLineRow>): Long =
        lines.filter { it.concept in Computation.GROSS }.sumOf { it.amount } -
            lines.filter { it.concept in Computation.DEDUCTIONS }.sumOf { it.amount }

    /** The lines compared as a set: concept, quantity, amount and dimensions, in a fixed order. */
    private fun signature(lines: List<RunLineRow>): List<String> =
        lines
            .map {
                listOf(
                    it.concept,
                    it.quantity,
                    it.amount,
                    it.branchId,
                    it.costCentreId,
                    it.businessLineId,
                    it.projectId,
                    it.salaryAdvanceId,
                ).joinToString("|")
            }.sorted()

    // ---- shared -------------------------------------------------------------------------------------------------------------

    private fun versionCheck(
        case: CaseRow,
        expected: Long,
    ) {
        if (case.version != expected) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to case.version))
    }

    private data class Locked(
        val run: PayrollRunService.Run,
        val period: PayrollPeriodService.Stored,
        val case: CaseRow,
    )

    /** The period, the run, then the case (the lock order of UC-PRL-077..079); 404 for a case that is not the company's or was taken back. */
    private fun lockCase(id: UUID): Locked {
        val located = store.byId(id, lock = false)?.takeUnless { it.removed } ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val (run, period) = runs.lockRun(located.runId)
        val case = store.byId(id, lock = true) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        return Locked(run, period, case)
    }

    // ---- reading ------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun get(id: UUID): HeldCaseResponse {
        val rows = readMany("c.tenant_id = :tenant AND c.id = :id", mapOf("tenant" to TenantContext.require(), "id" to id), "c.id", 1, 0)
        return rows.firstOrNull() ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
    }

    /** UC-PRL-080: the cases not taken back, by default newest mark first. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        session: CurrentSession,
    ): HeldCaseListResponse {
        val codes = listOf(PrlPermissions.READ, PrlPermissions.REVIEW, PrlPermissions.APPROVE)
        if (codes.none { it in session.permissions }) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PrlPermissions.READ))
        }
        val conditions = mutableListOf("c.tenant_id = :tenant", "c.removed_by IS NULL")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        request.filter(STAGE).takeIf { it.isNotEmpty() }?.let {
            conditions += "c.stage = ANY(:stage)"
            params["stage"] = SqlArrayValue("text", *it.toTypedArray())
        }
        request.filter(RUN_ID).singleOrNull()?.let {
            conditions += "c.run_id = :runId"
            params["runId"] = UUID.fromString(it)
        }
        request.filter(EMPLOYEE_ID).singleOrNull()?.let {
            conditions += "c.payroll_employee_id = :employeeId"
            params["employeeId"] = UUID.fromString(it)
        }
        val where = conditions.joinToString(" AND ")
        val order = (request.sort.map { orderOf(it) } + listOf("c.id")).joinToString()
        val total =
            jdbc
                .sql("SELECT count(*) FROM payroll_held_case c WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val rows = readMany(where, params, order, request.size + 1, request.offset)
        return HeldCaseListResponse(
            items = rows.take(request.size),
            page = PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    private fun orderOf(key: SortKey): String {
        val column =
            when (key.field) {
                "markedAt" -> "c.marked_at"
                "stage" -> "c.stage"
                "employeeCode" -> "f.employee_code"
                else -> error("whitelisted by the list's spec")
            }
        return if (key.descending) "$column DESC" else column
    }

    private fun readMany(
        where: String,
        params: Map<String, Any?>,
        order: String,
        limit: Int,
        offset: Int,
    ): List<HeldCaseResponse> {
        class Row(
            val case: CaseRow,
            val runNumber: String,
            val runKind: RunKind,
            val runStatus: RunStatus,
            val periodMonth: String,
            val periodKind: PayrollPeriodKind,
            val partnerId: UUID,
            val proposed: Long?,
            val lotId: UUID?,
            val lotNumber: String?,
        )
        val rows =
            jdbc
                .sql(
                    "SELECT c.id, c.run_id, c.payroll_employee_id, f.employee_code, f.employee_id AS partner_id, c.stage, c.note, " +
                        "c.marked_by, c.marked_at, c.removed_by, c.round_id, c.sent_by, c.sent_at, c.outcome, c.answer_note, " +
                        "c.answered_by, " +
                        "c.answered_at, c.ask_note, c.released_by, c.released_at, c.final_net, c.version, r.number AS run_number, " +
                        "r.kind AS run_kind, r.status AS run_status, p.period_month, p.kind AS period_kind, " +
                        "(SELECT sum(CASE WHEN l.concept = ANY(:gross) THEN l.amount WHEN l.concept = ANY(:deductions) THEN " +
                        "-l.amount ELSE 0 END) " +
                        "FROM payroll_held_case_line l WHERE l.tenant_id = c.tenant_id AND l.held_case_id = c.id) AS proposed, " +
                        "t.id AS lot_id, t.number AS lot_number FROM payroll_held_case c " +
                        "JOIN payroll_employee f ON f.tenant_id = c.tenant_id AND f.id = c.payroll_employee_id " +
                        "JOIN payroll_run r ON r.tenant_id = c.tenant_id AND r.id = c.run_id " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "LEFT JOIN payroll_lot_line x ON x.tenant_id = c.tenant_id AND x.held_case_id = c.id " +
                        "LEFT JOIN payroll_lot t ON t.tenant_id = x.tenant_id AND t.id = x.lot_id " +
                        "WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params)
                .param("gross", SqlArrayValue("text", *Computation.GROSS.toTypedArray()))
                .param("deductions", SqlArrayValue("text", *Computation.DEDUCTIONS.toTypedArray()))
                .param("limit", limit)
                .param("offset", offset)
                .query { rs, _ ->
                    Row(
                        store.caseOf(rs),
                        rs.getString("run_number"),
                        RunKind.valueOf(rs.getString("run_kind")),
                        RunStatus.valueOf(rs.getString("run_status")),
                        java.time.YearMonth
                            .from(rs.getObject("period_month", LocalDate::class.java))
                            .toString(),
                        PayrollPeriodKind.valueOf(rs.getString("period_kind")),
                        rs.getObject("partner_id", UUID::class.java),
                        rs.getLong("proposed").takeUnless { rs.wasNull() },
                        rs.getObject("lot_id", UUID::class.java),
                        rs.getString("lot_number"),
                    )
                }.list()
        if (rows.isEmpty()) return emptyList()
        val partners = employees.byIds(rows.map { it.partnerId })
        val names = actors.namesOf(rows.flatMap { listOfNotNull(it.case.markedBy, it.case.answeredBy, it.case.releasedBy) }.toSet())
        return rows.map { row ->
            val c = row.case
            HeldCaseResponse(
                id = c.id,
                runId = c.runId,
                runNumber = row.runNumber,
                runKind = row.runKind,
                runStatus = row.runStatus,
                periodMonth = row.periodMonth,
                periodKind = row.periodKind,
                employeeId = c.fileId,
                employeeCode = c.code,
                employeeName = partners[row.partnerId]?.name,
                stage = c.stage,
                note = c.note,
                markedBy = c.markedBy,
                markedByName = names[c.markedBy],
                markedAt = c.markedAt,
                sentAt = c.sentAt,
                outcome = c.outcome,
                answerNote = c.answerNote,
                answeredBy = c.answeredBy,
                answeredByName = c.answeredBy?.let(names::get),
                answeredAt = c.answeredAt,
                askNote = c.askNote,
                releasedBy = c.releasedBy,
                releasedByName = c.releasedBy?.let(names::get),
                releasedAt = c.releasedAt,
                finalNet = c.finalNet,
                proposedNet = row.proposed,
                lotId = row.lotId,
                lotNumber = row.lotNumber,
                version = c.version,
            )
        }
    }

    companion object {
        const val ENTITY = "payroll_held_case"
        const val STAGE = "stage"
        const val RUN_ID = "runId"
        const val EMPLOYEE_ID = "employeeId"
    }
}
