package com.bbacore.payroll.prl.hr

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.partners.api.Employees
import com.bbacore.payroll.prl.FileStatus
import com.bbacore.payroll.prl.LabourFileService
import com.bbacore.payroll.prl.PayFrequency
import com.bbacore.payroll.prl.PayrollSettingsService
import com.bbacore.payroll.prl.PrlErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.RequestSessions
import org.springframework.stereotype.Component
import java.time.Clock
import java.util.UUID

/**
 * UC-PRL-022 (V338 HR-1 stage 3; BR-PRL-071, BR-PRL-072, BR-PRL-074): what a run's approval, and a held case's outcome, do to the
 * movements of the fortnight. Every call runs inside the caller's transaction, which already holds the period and the run. The lock
 * order is the files in id order, then the movements in id order (re-read `FOR UPDATE`, each still `REGISTRADA`), then the
 * employee partner of a hire (the bank's verification), then the settings row (`backend/CLAUDE.md`, "Lock orders"). A movement turns
 * `AUTORIZADA` before its file moves, because the file's guard looks for it; an authorisation is never undone by the run's later
 * return or void (the database never changes an `AUTORIZADA` row).
 */
@Component
internal class MovementAuthorisation(
    private val store: MovementStore,
    private val views: MovementViews,
    private val files: LabourFileService,
    private val settings: PayrollSettingsService,
    private val employees: Employees,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** The approval of run [runId]: every registered movement of the fortnight but those of the files in [heldEmployeeIds]. */
    fun authoriseWithRun(
        runId: UUID,
        periodId: UUID,
        frequency: PayFrequency,
        approver: UUID,
        heldEmployeeIds: Collection<UUID>,
    ) {
        val run = requireLive(runId)
        // The database authorises only an ordinary run's or an advance's: the other kinds (complementary, benefits) own no fortnight.
        if (run.kind !in AUTHORISING_KINDS || run.periodId != periodId || run.frequency != frequency) return
        val seen = store.registered(periodId, frequency).filter { it.employeeId !in heldEmployeeIds }
        authorise(runId, seen.map { it.id to checkNotNull(it.employeeId) }, approver)
    }

    /** A held case's `CONFIRMAR`: the one movement [movementId] is authorised with the run [runId]. */
    fun authoriseForCase(
        movementId: UUID,
        runId: UUID,
        actor: UUID,
    ) {
        val run = requireLive(runId)
        val seen = store.find(movementId, lock = false) ?: throw MovementChecks.notFound()
        if (run.kind !in AUTHORISING_KINDS || seen.periodId != run.periodId || seen.frequency != run.frequency) {
            throw ApiException(PrlErrorCode.PRL_RUN_STATUS_INVALID, mapOf("status" to run.status))
        }
        authorise(runId, listOf(seen.id to checkNotNull(seen.employeeId)), actor)
    }

    /** A held case's `RETIRAR_ALTA` or `RETIRAR_BAJA`: the movement is withdrawn with the case's note; an Alta's file turns `ALTA_RETIRADA`. */
    fun withdrawForCase(
        movementId: UUID,
        reason: String,
        actor: UUID,
    ) {
        val seen = store.find(movementId, lock = false) ?: throw MovementChecks.notFound()
        val fileId = checkNotNull(seen.employeeId)
        // The order of every writer: the file (an Alta's only: a Baja's is not touched), then the movement.
        val file = if (seen.kind == MovementKind.ALTA) files.lockedRow(fileId) else null
        val row = store.find(movementId, lock = true) ?: throw MovementChecks.notFound()
        if (row.status != MovementStatus.REGISTRADA) {
            throw ApiException(PrlErrorCode.PRL_MOVEMENT_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        val text = withdrawReason(reason)
        store.update(
            row,
            mapOf(
                "status" to MovementStatus.RETIRADA.name,
                "withdrawn_by" to actor,
                "withdrawn_at" to clock.instant().toSqlTimestamp(),
                "withdraw_reason" to text,
            ),
            actor,
        )
        if (file != null) {
            files.endOpenPostOfWithdrawnHire(file.id, actor)
            files.changeStatus(file, FileStatus.ALTA_RETIRADA, actor)
        }
        val after = checkNotNull(store.find(movementId, lock = false))
        write("payroll_movement.withdraw", after, row, actor, mapOf("reason" to text, "case" to true))
    }

    // ---- the one authorisation ----------------------------------------------------------------------------------------------

    private fun authorise(
        runId: UUID,
        targets: List<Pair<UUID, UUID>>,
        approver: UUID,
    ) {
        if (targets.isEmpty()) return
        // The files first, in id order; the movements next, in id order, each re-read under its lock.
        val locked =
            targets
                .map { it.second }
                .distinct()
                .sorted()
                .associateWith { files.lockedRow(it) }
        val rows =
            targets
                .map { it.first }
                .sorted()
                .mapNotNull { store.find(it, lock = true) }
                .filter { it.status == MovementStatus.REGISTRADA }
        val permissions =
            RequestSessions
                .current()
                ?.takeIf { it.userId == approver }
                ?.permissions
                .orEmpty()
        val mayVerify = MovementViews.EMPLOYEE_VERIFY in permissions
        val employerNumber = mutableListOf<String>()
        for (row in rows) {
            val file = checkNotNull(locked[row.employeeId]) { "an authorised movement's file is the company's" }
            store.update(
                row,
                mapOf(
                    "status" to MovementStatus.AUTORIZADA.name,
                    "run_id" to runId,
                    "authorised_by" to approver,
                    "authorised_at" to clock.instant().toSqlTimestamp(),
                ),
                approver,
            )
            var verified: Boolean? = null
            when (row.kind) {
                MovementKind.ALTA -> {
                    check(file.status == FileStatus.ALTA_REGISTRADA) { "a registered Alta's file is ALTA_REGISTRADA" }
                    files.activate(file, approver)
                    row.employerIgssNumber?.let { employerNumber += it }
                    verified = employees.verifyBank(file.employeeId, approver, mayVerify)
                }
                MovementKind.BAJA -> {
                    check(file.status == FileStatus.ACTIVO) { "a registered Baja's file is ACTIVO" }
                    val date = checkNotNull(row.effectiveFrom)
                    val floor = files.terminationFloor(file.id)
                    if (floor != null && date < floor) {
                        throw ApiException(
                            PrlErrorCode.PRL_MOVEMENT_DATE_INVALID,
                            mapOf("min" to floor.toString(), "movement" to row.number),
                        )
                    }
                    files.endByBaja(file, date, row.reason ?: "Documento ${row.reference}", approver)
                }
                MovementKind.SUSPENSION -> Unit
            }
            val after = checkNotNull(store.find(row.id, lock = false))
            write(
                "payroll_movement.authorise",
                after,
                row,
                approver,
                mapOf("runId" to runId.toString()) + (verified?.let { mapOf("bankVerified" to it) } ?: emptyMap()),
            )
        }
        // The settings row is the last lock: the first authorised Alta fixes the employer's IGSS number while the company holds none.
        employerNumber.firstOrNull()?.let { number ->
            if (settings.employerIgssLocked() == null) settings.setEmployerIgss(number, approver)
        }
    }

    private fun requireLive(runId: UUID): RunFacts {
        val run = store.runFacts(runId) ?: throw MovementChecks.notFound()
        // The database checks the round, not whether the run stands: a run that was voided or never left review authorises nothing.
        if (run.status !in LIVE) throw ApiException(PrlErrorCode.PRL_RUN_STATUS_INVALID, mapOf("status" to run.status))
        return run
    }

    private fun withdrawReason(reason: String): String {
        val text =
            reason
                .map { if (it.code < SPACE || it.code in DELETE..LAST_CONTROL) ' ' else it }
                .joinToString("")
                .trim()
                .take(MAX_REASON)
                .trim()
        return text.takeIf { it.length >= MIN_REASON } ?: DEFAULT_REASON
    }

    private fun write(
        action: String,
        row: MovementRow,
        before: MovementRow,
        actor: UUID,
        extra: Map<String, Any?>,
    ) {
        audit.write(
            AuditEvent(
                actor = AuditActor.User(actor),
                action = action,
                entityType = HireService.ENTITY,
                entityId = row.id,
                before = mapOf("number" to before.number, "status" to before.status.name, "revision" to before.revision),
                after =
                    mapOf(
                        "number" to row.number,
                        "kind" to row.kind.name,
                        "status" to row.status.name,
                        "revision" to row.revision,
                        "effectiveFrom" to row.effectiveFrom?.toString(),
                        "values" to views.auditValues(row),
                    ) + extra,
            ),
        )
    }

    private companion object {
        val AUTHORISING_KINDS = setOf("ORDINARIA", "ANTICIPO")
        val LIVE = setOf("APROBADA", "CERRADA", "PAGADA")
        const val SPACE = 0x20
        const val DELETE = 0x7f
        const val LAST_CONTROL = 0x9f
        const val MIN_REASON = 3
        const val MAX_REASON = 300
        const val DEFAULT_REASON = "Retirado por el caso de la corrida"
    }
}
