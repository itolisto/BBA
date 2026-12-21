package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.PayFrequency
import com.bbacore.payroll.prl.RunKind
import com.bbacore.payroll.prl.RunStatus
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

/** UC-PRL-126: where a record of the annex comes from: a registered or authorised movement, or a file "En expediente" (V338 L35633). */
internal enum class PersonnelAnnexOrigin { MOVEMENT, FILE }

/** UC-PRL-126: the control's latest answer of a kind (UC-PRL-109); `answer` null when never declared. */
internal data class PersonnelAnnexDeclaration(
    val kind: MovementKind,
    @field:Schema(description = "`true` for \"Sí\", `false` for \"No\", null when the kind was never declared")
    val answer: Boolean?,
    val by: UUID?,
    val at: Instant?,
)

/** UC-PRL-126: one record of the annex, a movement of the fortnight's control or a file "En expediente". */
internal data class PersonnelAnnexRecord(
    val origin: PersonnelAnnexOrigin,
    val kind: MovementKind,
    @field:Schema(description = "The movement; null for a `FILE` record")
    val movementId: UUID?,
    @field:Schema(description = "`MOV-YYYY-NNNNNN`; null for a `FILE` record")
    val number: String?,
    val employeeId: UUID,
    @field:Schema(description = "The labour file's code, `EXP-YYYY-NNNNNN` (a code typed by hand is free text)")
    val code: String,
    val givenNames: String?,
    val surnames: String?,
    @field:Schema(description = "The employee partner's name, shown when the file has no given names or surnames")
    val name: String?,
    @field:Schema(type = "string", format = "date", description = "The movement's first day, or the file's hire or termination date")
    val from: String,
    @field:Schema(type = "string", format = "date", description = "A suspension's last day; null otherwise")
    val to: String?,
    val position: String,
    @field:Schema(description = "Monthly cents in force on the period's end; null when none")
    val salary: Long?,
    @field:Schema(description = "Cents of the `BONO_EXTRA` concept in force on the period's end, 0 when none")
    val extraBonus: Long,
    val overtimeAllowed: Boolean,
    val productivityAllowed: Boolean,
    @field:Schema(description = "A suspension's backed adjustment in cents; null otherwise")
    val adjustment: Long?,
    @field:Schema(description = "The movement's recorder; null for a `FILE` record")
    val recordedBy: UUID?,
    @field:Schema(description = "The movement's revision; null for a `FILE` record")
    val revision: Int?,
    @field:Schema(description = "`true` when the roster leaves the file out of the pay (BR-PRL-075)")
    val outOfPay: Boolean,
    @field:Schema(description = "`ALTA_POSTERIOR`, `SUSPENSION_VIGENTE` or null")
    val outReason: String?,
)

/** UC-PRL-126: an approved pay change dated in the period (a loan is not one). */
internal data class PersonnelAnnexPayChange(
    val id: UUID,
    val employeeId: UUID,
    val code: String,
    val givenNames: String?,
    val surnames: String?,
    @field:Schema(
        description = "`SUELDO`, `COMISION`, `BONO_EXTRA`, `INCENTIVO_PRODUCTIVIDAD`, `COTIZACION_INCENTIVO` or `CUOTA_ASOCIACION`",
    )
    val kind: String,
    @field:Schema(description = "The value the proposer saw (`previous_amount`), cents; null when none")
    val before: Long?,
    @field:Schema(description = "The amount, cents")
    val after: Long,
    @field:Schema(description = "`COTIZACION_INCENTIVO` only")
    val optIn: Boolean?,
    @field:Schema(type = "string", format = "date", description = "The date applied")
    val from: String,
    val proposedBy: UUID,
    @field:Schema(description = "The decider")
    val approvedBy: UUID?,
    @field:Schema(description = "The change's support text")
    val reason: String,
)

/**
 * UC-PRL-126, the whole of what is frozen (and nothing else): the run's period, the control's three declarations, the records and the
 * pay changes. It holds no bank account, no CUI, no IGSS number and no proof. The fingerprint is a pure function of it ([PersonnelAnnexLines]).
 */
internal data class PersonnelAnnexBody(
    val periodId: UUID,
    @field:Schema(type = "string", format = "date")
    val periodStart: String,
    @field:Schema(type = "string", format = "date")
    val periodEnd: String,
    val frequency: PayFrequency,
    val runKind: RunKind,
    @field:Schema(description = "One per kind, in the order `ALTA`, `BAJA`, `SUSPENSION`")
    val declarations: List<PersonnelAnnexDeclaration>,
    @field:Schema(description = "By kind, code, origin and id")
    val records: List<PersonnelAnnexRecord>,
    @field:Schema(description = "By id")
    val payChanges: List<PersonnelAnnexPayChange>,
)

/** UC-PRL-126: the run's own signers, read live (null until reviewed or approved). */
internal data class PersonnelAnnexSigners(
    val preparedBy: UUID,
    val reviewedBy: UUID?,
    val approvedBy: UUID?,
)

/** UC-PRL-126's answer: the stored row of the run's latest submission, the run's status and the names. */
internal data class PersonnelAnnexResponse(
    val runId: UUID,
    val runNumber: String,
    val runStatus: RunStatus,
    @field:Schema(description = "1, 2, ... per run; also the `ETag`")
    val submission: Int,
    @field:Schema(description = "The run's number, `-R` and the submission")
    val folio: String,
    @field:Schema(description = "SHA-256 of the annex's canonical lines (UC-PRL-126), lower-case hex")
    val fingerprint: String,
    val frozenBy: UUID,
    val frozenAt: Instant,
    val annex: PersonnelAnnexBody,
    val signers: PersonnelAnnexSigners,
    @field:Schema(description = "Every user id of the response and the name the directory knows (null when it has none)")
    val actors: Map<UUID, String?>,
)
