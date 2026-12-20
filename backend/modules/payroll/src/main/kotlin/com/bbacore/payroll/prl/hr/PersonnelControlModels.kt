package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.PayFrequency
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** UC-PRL-109: a declaration's standing: never made, made on the kind's movements as they are now, or made on movements that have changed since. */
internal enum class DeclarationStanding { NONE, CURRENT, STALE }

/** BR-PRL-076: why the gate refuses (the order is the order the reasons are checked in). */
internal enum class ControlRefusal { DECLARATION_MISSING, DECLARATION_STALE, HR_PENDING, NOT_CONFIRMED, ROSTER_CHANGED }

/** UC-PRL-109: a movement of the control's period and frequency that takes effect (`REGISTRADA` or `AUTORIZADA`). */
internal data class ControlMovement(
    val id: UUID,
    val number: String,
    val kind: MovementKind,
    val status: MovementStatus,
    val employeeId: UUID,
    val employeeCode: String,
    val effectiveFrom: LocalDate,
    @field:Schema(description = "A suspension's last day")
    val effectiveTo: LocalDate?,
)

/** UC-PRL-109: the latest answer of one kind. */
internal data class ControlDeclaration(
    val kind: MovementKind,
    val standing: DeclarationStanding,
    @field:Schema(description = "The latest answer, `true` for \"Sí\"; null when never declared")
    val answer: Boolean?,
    val declaredBy: UUID?,
    val declaredAt: Instant?,
    @field:Schema(description = "The fingerprint of the kind's movements that the answer saw")
    val declaredFingerprint: String?,
    @field:Schema(description = "The movements the answer declared")
    val movementIds: List<UUID>,
    @field:Schema(description = "The fingerprint of the kind's movements as they are now: what `seen` of UC-PRL-110 must carry")
    val seen: String,
    @field:Schema(description = "Movement drafts of the kind that would stop a \"No\" and the confirmation")
    val drafts: Int,
)

/** UC-PRL-109: one answer ever given, newest first. */
internal data class ControlDeclarationRecord(
    val id: UUID,
    val kind: MovementKind,
    val answer: Boolean,
    val declaredBy: UUID,
    val declaredAt: Instant,
    val fingerprint: String,
    val movementIds: List<UUID>,
)

/** UC-PRL-109: a `PENDIENTE` file change of an included file, which stops the confirmation. */
internal data class ControlPendingChange(
    val id: UUID,
    val number: String,
    val employeeId: UUID,
    val employeeCode: String,
    val scope: String,
)

/** UC-PRL-109: a file the roster includes. */
internal data class ControlRosterIncluded(
    val employeeId: UUID,
    val employeeCode: String,
    @field:Schema(description = "`TURNOS` (a guard) or `SALARIO_FIJO`")
    val scheme: String,
    @field:Schema(description = "A registered or authorised Baja's date, or the file's own: the person is leaving; null when not")
    val projectedTerminationDate: LocalDate?,
    @field:Schema(
        description =
            "The last day the run pays: the earlier of the Baja and the day before a suspension in force on the cut-off begins; " +
                "null when the whole period is paid. Not a termination",
    )
    val payEndDate: LocalDate?,
    @field:Schema(description = "Cents deducted for a suspension or an adjusted absence; 0 until the run reads the roster (stage 2)")
    val absenceAdjustmentCents: Long,
)

/** UC-PRL-109: a file the roster leaves out. */
internal data class ControlRosterExcluded(
    val employeeId: UUID,
    val employeeCode: String,
    @field:Schema(description = "`ALTA_POSTERIOR` or `SUSPENSION_VIGENTE`")
    val reason: String,
)

internal data class ControlRoster(
    val included: List<ControlRosterIncluded>,
    val excluded: List<ControlRosterExcluded>,
)

/** UC-PRL-109: the confirmation, and whether the roster is still the one it confirmed. */
internal data class ControlConfirmation(
    val confirmedBy: UUID,
    val confirmedAt: Instant,
    val rosterFingerprint: String,
    val current: Boolean,
)

/** UC-PRL-109: what the run's steps would answer now: `reason` null when the gate is open. */
internal data class ControlGate(
    val reason: ControlRefusal?,
    val kinds: List<MovementKind>,
)

/** UC-PRL-109, UC-PRL-110, UC-PRL-111: a fortnight's control as it stands now. */
internal data class PersonnelControlResponse(
    val periodId: UUID,
    val frequency: PayFrequency,
    @field:Schema(description = "The control's window (BR-PRL-075): first day")
    val windowFrom: LocalDate,
    val windowTo: LocalDate,
    @field:Schema(description = "The cut-off date: the period's end")
    val cutoff: LocalDate,
    @field:Schema(description = "The three kinds, in the order `ALTA`, `BAJA`, `SUSPENSION`")
    val declarations: List<ControlDeclaration>,
    @field:Schema(description = "Every answer given, newest first")
    val history: List<ControlDeclarationRecord>,
    @field:Schema(description = "The movements of the control that take effect, by kind then date")
    val movements: List<ControlMovement>,
    val pendingChanges: List<ControlPendingChange>,
    val roster: ControlRoster,
    @field:Schema(description = "What the confirmation (UC-PRL-111) must carry as `seen`")
    val rosterFingerprint: String,
    val confirmation: ControlConfirmation?,
    @field:Schema(description = "The three answers are current and nothing is pending: the roster may be confirmed")
    val ready: Boolean,
    val gate: ControlGate,
)

/** UC-PRL-110's body. */
internal data class DeclarationRequest(
    @field:Schema(description = "The control's frequency")
    val frequency: PayFrequency?,
    @field:Schema(description = "`true` for \"Sí\" (the fortnight has movements of the kind), `false` for \"No\"")
    val answer: Boolean?,
    @field:Schema(description = "The kind's `seen` fingerprint as the client read it (UC-PRL-109)")
    val seen: String?,
)

/** UC-PRL-111's body. */
internal data class ConfirmRequest(
    @field:Schema(description = "The control's frequency")
    val frequency: PayFrequency?,
    @field:Schema(description = "The roster fingerprint as the client read it (UC-PRL-109)")
    val seen: String?,
)
