package com.bbacore.payroll.prl.hr

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.payroll.prl.PayFrequency
import com.bbacore.payroll.prl.PrlErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import java.util.UUID

/**
 * UC-PRL-109, UC-PRL-110, UC-PRL-111 (V338 HR-2 stage 1; BR-PRL-075, BR-PRL-076): a fortnight's "Control de personal" is read, a kind's
 * movements are declared "Sí" or "No" on the fingerprint the client saw, and the roster is confirmed on the one it saw. The lock order is
 * the period `FOR SHARE` ([MovementWindow.requireOpen]), then the control `FOR UPDATE`, then the declaration's insert.
 */
@Service
internal class PersonnelControlService(
    private val store: PersonnelControlStore,
    private val reader: PersonnelControlReader,
    private val window: MovementWindow,
    private val audit: AuditWriter,
) {
    private class Declare(
        val frequency: PayFrequency,
        val answer: Boolean,
        val seen: String,
    )

    // ---- UC-PRL-109 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun get(
        periodId: UUID,
        frequency: PayFrequency,
    ): PersonnelControlResponse {
        val period = store.period(periodId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (!period.fits(frequency)) throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to FREQUENCY))
        return view(reader.snapshot(period, frequency, store.control(periodId, frequency, lock = false)))
    }

    // ---- UC-PRL-110 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun declare(
        periodId: UUID,
        kind: MovementKind,
        body: JsonNode?,
        session: CurrentSession,
    ): PersonnelControlResponse {
        val input = readDeclare(body)
        val period = store.period(periodId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        requireFits(period, input.frequency)
        window.requireOpen(periodId, input.frequency)
        store.ensure(periodId, input.frequency, session.userId)
        val control = checkNotNull(store.control(periodId, input.frequency, lock = true))
        val snapshot = reader.snapshot(period, input.frequency, control)
        if (input.seen != snapshot.seen.getValue(kind)) throw ApiException(PrlErrorCode.PRL_CONTROL_CHANGED, mapOf("kind" to kind.name))
        // The same answer, still current: nothing new to keep.
        if (snapshot.standing(kind) == DeclarationStanding.CURRENT &&
            snapshot.latest.getValue(kind).answer == input.answer
        ) {
            return view(snapshot)
        }
        val listed = snapshot.movements.filter { it.kind == kind }
        when {
            input.answer && listed.isEmpty() -> throw invalid("NONE_TO_DECLARE", kind)
            !input.answer && listed.isNotEmpty() -> throw invalid("MOVEMENTS_EXIST", kind)
            !input.answer && (snapshot.drafts[kind] ?: 0) > 0 -> throw invalid("DRAFTS_EXIST", kind)
        }
        val ids = if (input.answer) listed.map { it.id }.sorted() else emptyList()
        val id = store.insertDeclaration(control.id, kind, input.answer, snapshot.seen.getValue(kind), ids, session.userId)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_hr_declaration.create",
                entityType = DECLARATION_ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "controlId" to control.id,
                        "periodId" to periodId,
                        "frequency" to input.frequency.name,
                        "kind" to kind.name,
                        "answer" to input.answer,
                        "fingerprint" to snapshot.seen.getValue(kind),
                        "movements" to ids.size,
                    ),
            ),
        )
        return view(reader.snapshot(period, input.frequency, control))
    }

    // ---- UC-PRL-111 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun confirm(
        periodId: UUID,
        body: JsonNode?,
        session: CurrentSession,
    ): PersonnelControlResponse {
        val fields = JsonBody.of(body, FREQUENCY, SEEN)
        val errors = mutableListOf<FieldError>()
        val frequency = readFrequency(fields, errors)
        val seen = fields.string(SEEN, required = true, maxLength = HEX_LENGTH, minLength = HEX_LENGTH, pattern = HEX)
        refuse(fields, errors)
        val period = store.period(periodId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        requireFits(period, checkNotNull(frequency))
        window.requireOpen(periodId, frequency)
        val control = store.control(periodId, frequency, lock = true)
        val snapshot = reader.snapshot(period, frequency, control)
        if (seen != snapshot.roster.fingerprint) throw ApiException(PrlErrorCode.PRL_CONTROL_CHANGED)
        snapshot.notReady()?.let { throw PersonnelControlGate.notConfirmed(it) }
        val locked = checkNotNull(control)
        // Already confirmed on this very roster: nothing to do.
        if (locked.rosterFingerprint == snapshot.roster.fingerprint) return view(snapshot)
        store.confirm(locked, snapshot.roster.fingerprint, session.userId)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_hr_control.confirm",
                entityType = CONTROL_ENTITY,
                entityId = locked.id,
                before = mapOf("confirmed" to (locked.confirmedAt != null), "rosterFingerprint" to locked.rosterFingerprint),
                after =
                    mapOf(
                        "periodId" to periodId,
                        "frequency" to frequency.name,
                        "rosterFingerprint" to snapshot.roster.fingerprint,
                        "included" to snapshot.roster.included.size,
                        "excluded" to snapshot.roster.excluded.size,
                    ),
            ),
        )
        return view(reader.snapshot(period, frequency, store.control(periodId, frequency, lock = false)))
    }

    // ---- reading ------------------------------------------------------------------------------------------------------------

    private fun view(s: ControlSnapshot): PersonnelControlResponse {
        val refusal = s.refusal()
        return PersonnelControlResponse(
            periodId = s.period.id,
            frequency = s.frequency,
            windowFrom = s.period.windowStart(s.frequency),
            windowTo = s.period.end,
            cutoff = s.period.end,
            declarations =
                MovementKind.entries.map { kind ->
                    val answer = s.latest[kind]
                    ControlDeclaration(
                        kind,
                        s.standing(kind),
                        answer?.answer,
                        answer?.declaredBy,
                        answer?.declaredAt,
                        answer?.fingerprint,
                        answer?.movementIds.orEmpty(),
                        s.seen.getValue(kind),
                        s.drafts[kind] ?: 0,
                    )
                },
            history =
                s.answers.map {
                    ControlDeclarationRecord(it.id, it.kind, it.answer, it.declaredBy, it.declaredAt, it.fingerprint, it.movementIds)
                },
            movements =
                s.movements.map {
                    ControlMovement(it.id, it.number, it.kind, it.status, it.employeeId, it.employeeCode, it.effectiveFrom, it.effectiveTo)
                },
            pendingChanges = s.pending,
            roster =
                ControlRoster(
                    s.roster.included.map {
                        ControlRosterIncluded(
                            it.payrollEmployeeId,
                            it.employeeCode,
                            it.scheme,
                            it.projectedTerminationDate,
                            it.payEndDate,
                            it.absenceAdjustmentCents,
                        )
                    },
                    s.roster.excluded.map { ControlRosterExcluded(it.payrollEmployeeId, it.employeeCode, it.reason) },
                ),
            rosterFingerprint = s.roster.fingerprint,
            confirmation =
                s.control?.let { control ->
                    val by = control.confirmedBy
                    val at = control.confirmedAt
                    val fingerprint = control.rosterFingerprint
                    if (by == null || at == null || fingerprint == null) {
                        null
                    } else {
                        ControlConfirmation(by, at, fingerprint, fingerprint == s.roster.fingerprint)
                    }
                },
            ready = s.notReady() == null,
            gate = ControlGate(refusal?.reason, refusal?.kinds.orEmpty()),
        )
    }

    // ---- the bodies ---------------------------------------------------------------------------------------------------------

    private fun readDeclare(body: JsonNode?): Declare {
        val fields = JsonBody.of(body, FREQUENCY, ANSWER, SEEN)
        val errors = mutableListOf<FieldError>()
        val frequency = readFrequency(fields, errors)
        val node = checkNotNull(body).get(ANSWER)
        val answer =
            when {
                node == null || node.isNull -> null.also { errors += FieldError(ANSWER, FieldErrorCode.REQUIRED) }
                node.isBoolean -> node.booleanValue()
                else -> null.also { errors += FieldError(ANSWER, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "boolean")) }
            }
        val seen = fields.string(SEEN, required = true, maxLength = HEX_LENGTH, minLength = HEX_LENGTH, pattern = HEX)
        refuse(fields, errors)
        return Declare(checkNotNull(frequency), checkNotNull(answer), checkNotNull(seen))
    }

    private fun readFrequency(
        fields: JsonBody,
        errors: MutableList<FieldError>,
    ): PayFrequency? {
        val text = fields.string(FREQUENCY, required = true, maxLength = MAX_FREQUENCY, singleLine = true) ?: return null
        return PayFrequency.entries.firstOrNull { it.name == text }
            ?: null.also {
                errors += FieldError(FREQUENCY, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to PayFrequency.entries.map { it.name }))
            }
    }

    private fun refuse(
        fields: JsonBody,
        extra: List<FieldError>,
    ) {
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    /** A period of another kind than the frequency runs on is a refused value of the body's `frequency`. */
    private fun requireFits(
        period: PersonnelControlPeriod,
        frequency: PayFrequency,
    ) {
        if (!period.fits(frequency)) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(
                        FieldError(
                            FREQUENCY,
                            FieldErrorCode.NOT_ALLOWED_VALUE,
                            mapOf(
                                "allowed" to PayFrequency.entries.filter { period.fits(it) }.map { it.name },
                            ),
                        ),
                    ),
            )
        }
    }

    private fun invalid(
        reason: String,
        kind: MovementKind,
    ) = ApiException(PrlErrorCode.PRL_DECLARATION_INVALID, mapOf("reason" to reason, "kind" to kind.name))

    companion object {
        const val CONTROL_ENTITY = "payroll_hr_control"
        const val DECLARATION_ENTITY = "payroll_hr_declaration"
        const val FREQUENCY = "frequency"
        private const val ANSWER = "answer"
        private const val SEEN = "seen"
        private const val HEX_LENGTH = 64
        private const val MAX_FREQUENCY = 20
        private val HEX = Regex("^[0-9a-f]{64}$")
    }
}
