package com.bbacore.payroll.prl.hr

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.payroll.prl.DecisionNotes
import com.bbacore.payroll.prl.FileField
import com.bbacore.payroll.prl.FileStatus
import com.bbacore.payroll.prl.LabourFileService
import com.bbacore.payroll.prl.PayFrequency
import com.bbacore.payroll.prl.PrlErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PRL-101, UC-PRL-104 (the Baja), UC-PRL-105, UC-PRL-106, UC-PRL-107 (V338 HR-1 stage 1; a suspension's own are `SuspensionService`'s): a termination is recorded in the open
 * fortnight, corrected, withdrawn or discarded; movements are listed and seen (BR-PRL-071, BR-PRL-074, BR-PRL-078). It is also the
 * `PersonnelMovements` seam that the payroll run reads (`registered`); the run's authorisation of a movement, and a held case's
 * withdrawal or confirmation of one, are [MovementAuthorisation]'s (HR-1 stage 3).
 */
@Service
internal class MovementService(
    private val store: MovementStore,
    private val views: MovementViews,
    private val files: LabourFileService,
    private val hire: HireService,
    private val suspensions: SuspensionService,
    private val authorisation: MovementAuthorisation,
    private val window: MovementWindow,
    private val numbers: NumberSequences,
    private val audit: AuditWriter,
    private val clock: Clock,
) : PersonnelMovements {
    // ---- UC-PRL-101 ---------------------------------------------------------------------------------------------------------

    private class BajaInput(
        val draft: Boolean,
        val employeeId: UUID?,
        val date: LocalDate?,
        val reference: String?,
        val reason: String?,
        val typed: Map<String, Any?>,
    )

    @Transactional
    fun recordBaja(
        body: JsonNode?,
        session: CurrentSession,
    ): MovementRow {
        val input = readBaja(body, withEmployee = true)
        val employeeId = checkNotNull(input.employeeId)
        val file =
            files.rowOf(employeeId) ?: throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(EMPLOYEE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
            )
        requireActive(file.status)
        val id = UuidV7.generate(clock.instant())
        val extra: Map<String, Any?>
        if (input.draft) {
            checkNoLive(employeeId)
            extra = mapOf("status" to MovementStatus.BORRADOR.name, "payroll_employee_id" to employeeId, "draft_data" to input.typed)
        } else {
            val frequency = PayFrequency.valueOf(file.values[FileField.FREQUENCY] as String)
            val date = checkNotNull(input.date)
            val fortnight = window.resolve(date, frequency, file.hireDate)
            val locked = checkNotNull(files.lockedRow(employeeId))
            requireActive(locked.status)
            requireNotBeforeFloor(employeeId, date, fortnight.end)
            checkNoLive(employeeId)
            extra =
                mapOf(
                    "status" to MovementStatus.REGISTRADA.name,
                    "period_id" to fortnight.periodId,
                    "frequency" to frequency.name,
                    "payroll_employee_id" to employeeId,
                    "effective_from" to date,
                    "reference" to input.reference,
                    "reason" to input.reason,
                )
        }
        val now = clock.instant().toSqlTimestamp()
        try {
            store.insert(
                mapOf(
                    "id" to id,
                    "tenant_id" to TenantContext.require(),
                    "number" to numbers.next(HireService.SERIES, LocalDate.now(clock.withZone(LabourFileService.GUATEMALA)).year),
                    "kind" to MovementKind.BAJA.name,
                    "revision" to 1,
                    "recorded_by" to session.userId,
                    "created_at" to now,
                    "created_by" to session.userId,
                    "updated_at" to now,
                    "updated_by" to session.userId,
                ) + extra,
            )
        } catch (duplicate: DuplicateKeyException) {
            if (duplicate.mostSpecificCause.message?.contains("payroll_movement_live_uq") == true) throw pending(employeeId)
            throw duplicate
        }
        val row = checkNotNull(store.find(id, lock = false))
        write("payroll_movement.create", row, null, session, mapOf("draft" to input.draft))
        return row
    }

    // ---- UC-PRL-104 (a Baja) ------------------------------------------------------------------------------------------------

    private fun updateBaja(
        seen: MovementRow,
        expected: Long,
        body: JsonNode?,
        session: CurrentSession,
    ): MovementRow {
        val input = readBaja(body, withEmployee = false)
        if (input.draft) {
            if (seen.status != MovementStatus.BORRADOR) throw draftRefused()
            val row = lockedAgain(seen, expected)
            store.update(row, mapOf("draft_data" to input.typed), session.userId)
            return reread(row, "payroll_movement.update", session, emptyMap())
        }
        val fileId = checkNotNull(seen.employeeId)
        val file = checkNotNull(files.rowOf(fileId))
        val frequency = PayFrequency.valueOf(file.values[FileField.FREQUENCY] as String)
        if (seen.status == MovementStatus.REGISTRADA) window.requireOpen(checkNotNull(seen.periodId), checkNotNull(seen.frequency))
        requireActive(file.status)
        val date = checkNotNull(input.date)
        val fortnight = window.resolve(date, frequency, file.hireDate)
        requireActive(checkNotNull(files.lockedRow(fileId)).status)
        requireNotBeforeFloor(fileId, date, fortnight.end)
        val row = lockedAgain(seen, expected)
        val values =
            mapOf(
                "period_id" to fortnight.periodId,
                "frequency" to frequency.name,
                "effective_from" to date,
                "reference" to input.reference,
                "reason" to input.reason,
            )
        if (row.status == MovementStatus.BORRADOR) {
            store.update(row, values + mapOf("status" to MovementStatus.REGISTRADA.name, "draft_data" to null), session.userId)
        } else {
            store.keepRevision(
                row,
                mapOf(
                    "status" to row.status.name,
                    "periodId" to row.periodId?.toString(),
                    "frequency" to row.frequency?.name,
                    "effectiveFrom" to row.effectiveFrom?.toString(),
                    "values" to views.auditValues(row),
                ),
                session.userId,
            )
            store.update(row, values + mapOf("revision" to row.revision + 1), session.userId)
        }
        return reread(row, "payroll_movement.update", session, mapOf("values" to views.auditValues(row)))
    }

    private fun readBaja(
        body: JsonNode?,
        withEmployee: Boolean,
    ): BajaInput {
        val accepted = listOfNotNull(EMPLOYEE_ID.takeIf { withEmployee }, DRAFT, TERMINATION_DATE, REFERENCE, REASON)
        val fields = JsonBody.of(body, *accepted.toTypedArray())
        val node = checkNotNull(body)
        val extra = mutableListOf<FieldError>()
        val draftNode = node.get(DRAFT)
        val draft =
            when {
                draftNode == null || draftNode.isNull -> false
                draftNode.isBoolean -> draftNode.booleanValue()
                else -> false.also { extra += FieldError(DRAFT, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "boolean")) }
            }
        val employeeId = if (withEmployee) fields.uuid(EMPLOYEE_ID) else null
        var date: LocalDate? = null
        var reference: String? = null
        var reason: String? = null
        val typed = linkedMapOf<String, Any?>()
        if (draft) {
            for (name in listOf(TERMINATION_DATE, REFERENCE, REASON)) {
                val value = node.get(name)
                when {
                    value == null || value.isNull -> Unit
                    !value.isString -> extra += FieldError(name, FieldErrorCode.INVALID_FORMAT)
                    JsonBody.hasControlCharacter(value.stringValue()) -> extra += FieldError(name, FieldErrorCode.INVALID_FORMAT)
                    value.stringValue().length > MAX_DRAFT_TEXT ->
                        extra +=
                            FieldError(name, FieldErrorCode.TOO_LONG, mapOf("max" to MAX_DRAFT_TEXT))
                    else -> typed[name] = value.stringValue()
                }
            }
        } else {
            date = fields.date(TERMINATION_DATE)
            reference =
                fields.string(
                    REFERENCE,
                    required = true,
                    maxLength = MAX_REFERENCE,
                    trim = true,
                    singleLine = true,
                    minLength = MIN_REFERENCE,
                )
            reason = fields.string(REASON, required = false, maxLength = MAX_REASON, trim = true, singleLine = true)
        }
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return BajaInput(draft, employeeId, date, reference, reason, typed)
    }

    // ---- UC-PRL-105 ---------------------------------------------------------------------------------------------------------

    /** A draft is discarded (no body), a registered movement withdrawn with its reason (BR-PRL-071, BR-PRL-079). */
    @Transactional
    fun withdraw(
        id: UUID,
        expected: Long,
        body: JsonNode?,
        session: CurrentSession,
    ): MovementResponse = answer(withdrawRow(id, expected, body, session), session)

    private fun withdrawRow(
        id: UUID,
        expected: Long,
        body: JsonNode?,
        session: CurrentSession,
    ): MovementRow {
        val seen = store.find(id, lock = false) ?: throw MovementChecks.notFound()
        MovementChecks.recorder(seen, session)
        MovementChecks.editable(seen)
        MovementChecks.version(seen, expected)
        if (seen.status == MovementStatus.BORRADOR) {
            if (body != null && !body.isNull) JsonBody.of(body).validate()
            val row = lockedAgain(seen, expected)
            store.update(row, mapOf("status" to MovementStatus.DESCARTADA.name), session.userId)
            return reread(row, "payroll_movement.discard", session, emptyMap())
        }
        if (body == null || body.isNull) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(REASON, FieldErrorCode.REQUIRED)))
        }
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = DecisionNotes.MAX, trim = true, singleLine = true)
        fields.validate()
        if (!DecisionNotes.isValid(checkNotNull(reason))) throw ApiException(PrlErrorCode.PRL_DECISION_NOTE_INVALID)
        window.requireOpen(checkNotNull(seen.periodId), checkNotNull(seen.frequency))
        val fileId = checkNotNull(seen.employeeId)
        // An Alta's file is locked before the movement (the order of UC-PRL-100); a Baja's file is not touched.
        val file = if (seen.kind == MovementKind.ALTA) files.lockedRow(fileId) else null
        val row = lockedAgain(seen, expected)
        store.update(
            row,
            mapOf(
                "status" to MovementStatus.RETIRADA.name,
                "withdrawn_by" to session.userId,
                "withdrawn_at" to clock.instant().toSqlTimestamp(),
                "withdraw_reason" to reason,
            ),
            session.userId,
        )
        file?.let {
            files.endOpenPostOfWithdrawnHire(it.id, session.userId)
            files.changeStatus(it, FileStatus.ALTA_RETIRADA, session)
        }
        return reread(row, "payroll_movement.withdraw", session, mapOf("reason" to reason))
    }

    // ---- UC-PRL-104 (the dispatch) ------------------------------------------------------------------------------------------

    /** The `PUT`: an Alta goes to [HireService], a suspension to [SuspensionService], a Baja is corrected here. */
    @Transactional
    fun update(
        id: UUID,
        expected: Long,
        body: JsonNode?,
        session: CurrentSession,
    ): MovementResponse = answer(updateRow(id, expected, body, session), session)

    private fun updateRow(
        id: UUID,
        expected: Long,
        body: JsonNode?,
        session: CurrentSession,
    ): MovementRow {
        val seen = store.find(id, lock = false) ?: throw MovementChecks.notFound()
        return when (seen.kind) {
            MovementKind.ALTA -> hire.update(id, expected, body, session)
            MovementKind.BAJA -> {
                MovementChecks.recorder(seen, session)
                MovementChecks.editable(seen)
                MovementChecks.version(seen, expected)
                updateBaja(seen, expected, body, session)
            }
            MovementKind.SUSPENSION -> {
                MovementChecks.recorder(seen, session)
                MovementChecks.editable(seen)
                MovementChecks.version(seen, expected)
                suspensions.update(seen, expected, body, session)
            }
        }
    }

    // ---- UC-PRL-106, UC-PRL-107 ---------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: MovementFilter,
    ): MovementListResponse {
        val (rows, total) = store.list(request, filter)
        val page = rows.take(request.size)
        return MovementListResponse(
            items = page.map { views.item(it) },
            page = PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): MovementResponse {
        val row = store.find(id, lock = false) ?: throw MovementChecks.notFound()
        return views.response(row, session, withRevisions = true)
    }

    /** The answer of a write: the movement as the caller may see it, without its revisions. */
    fun answer(
        row: MovementRow,
        session: CurrentSession,
    ): MovementResponse = views.response(row, session, withRevisions = false)

    // ---- the PersonnelMovements seam ----------------------------------------------------------------------------------------

    override fun registered(
        periodId: UUID,
        frequency: PayFrequency,
    ): List<RegisteredMovement> =
        store.registered(periodId, frequency).map {
            RegisteredMovement(it.id, it.kind.name, it.employeeId, it.recordedBy)
        }

    override fun changedSince(
        periodId: UUID,
        frequency: PayFrequency,
        since: Instant,
    ): List<String> = store.changedSince(periodId, frequency, since)

    /** UC-PRL-022: the run's approval authorises the fortnight's movements but those of the held files ([MovementAuthorisation]). */
    override fun authoriseWithRun(
        runId: UUID,
        periodId: UUID,
        frequency: PayFrequency,
        approver: UUID,
        heldEmployeeIds: Collection<UUID>,
        mayVerify: Boolean,
    ) = authorisation.authoriseWithRun(runId, periodId, frequency, approver, heldEmployeeIds, mayVerify)

    /** UC-PRL-022: a held case's `RETIRAR_*` withdraws the movement. */
    override fun withdrawForCase(
        movementId: UUID,
        reason: String,
        actor: UUID,
    ) = authorisation.withdrawForCase(movementId, reason, actor)

    /** UC-PRL-022: a held case's `CONFIRMAR` authorises the movement with its run. */
    override fun authoriseForCase(
        movementId: UUID,
        runId: UUID,
        actor: UUID,
        mayVerify: Boolean,
    ) = authorisation.authoriseForCase(movementId, runId, actor, mayVerify)

    // ---- shared -------------------------------------------------------------------------------------------------------------

    /**
     * BR-PRL-019, BR-PRL-022: a Baja's date is not before the file's latest salary or post (the file's guard refuses the termination
     * otherwise, at the run's approval): `PRL_MOVEMENT_DATE_INVALID` (422) with `min` and `max` (the fortnight's last day).
     */
    private fun requireNotBeforeFloor(
        fileId: UUID,
        date: LocalDate,
        max: LocalDate,
    ) {
        val floor = files.terminationFloor(fileId) ?: return
        if (date < floor) {
            throw ApiException(PrlErrorCode.PRL_MOVEMENT_DATE_INVALID, mapOf("min" to floor.toString(), "max" to max.toString()))
        }
    }

    private fun requireActive(status: FileStatus) {
        if (status != FileStatus.ACTIVO) throw ApiException(PrlErrorCode.PRL_EMPLOYEE_NOT_ACTIVE, mapOf("status" to status.name))
    }

    private fun checkNoLive(employeeId: UUID) {
        store.liveOf(employeeId)?.let { throw pending(employeeId, it) }
    }

    private fun pending(
        employeeId: UUID,
        movement: UUID? = null,
    ): ApiException =
        ApiException(PrlErrorCode.PRL_MOVEMENT_PENDING, mapOf("movement" to (movement ?: store.liveOf(employeeId))?.toString()))

    private fun draftRefused() =
        ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(DRAFT, FieldErrorCode.NOT_ALLOWED_VALUE)))

    private fun lockedAgain(
        seen: MovementRow,
        expected: Long,
    ): MovementRow {
        val row = store.find(seen.id, lock = true) ?: throw MovementChecks.notFound()
        MovementChecks.editable(row)
        MovementChecks.version(row, expected)
        return row
    }

    private fun reread(
        before: MovementRow,
        action: String,
        session: CurrentSession,
        extra: Map<String, Any?>,
    ): MovementRow {
        val row = checkNotNull(store.find(before.id, lock = false))
        write(action, row, before, session, extra)
        return row
    }

    private fun write(
        action: String,
        row: MovementRow,
        before: MovementRow?,
        session: CurrentSession,
        extra: Map<String, Any?>,
    ) {
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = action,
                entityType = HireService.ENTITY,
                entityId = row.id,
                before = before?.let { mapOf("number" to it.number, "status" to it.status.name, "revision" to it.revision) },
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

    companion object {
        private const val EMPLOYEE_ID = "employeeId"
        private const val DRAFT = "draft"
        private const val TERMINATION_DATE = "terminationDate"
        private const val REFERENCE = "reference"
        private const val REASON = "reason"
        private const val MIN_REFERENCE = 3
        private const val MAX_REFERENCE = 100
        private const val MAX_REASON = 200
        private const val MAX_DRAFT_TEXT = 500
    }
}
