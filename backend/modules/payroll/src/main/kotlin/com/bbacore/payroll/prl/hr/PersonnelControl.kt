package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.PayFrequency
import java.time.LocalDate
import java.util.UUID

/** A closed span of days, both ends included. */
internal data class DateSpan(
    val from: LocalDate,
    val to: LocalDate,
)

/**
 * A file the fortnight's roster includes: its projected termination (a registered Baja; a person leaving), its pay end (the last day the run
 * pays: the earlier of the Baja's date and the day before a suspension in force on the cut-off begins, BR-PRL-075; null when the whole
 * period is paid; it is only the run's computation end, never a termination), the absence adjustment of BR-PRL-073 in cents
 * (a `SALARIO_FIJO` file only: the IGSS suspensions' and the adjusted `AUSENCIA_SIN_GOCE` documents' backed adjustment, each prorated to the
 * days inside the period), and, for a guard (`TURNOS`) only, the spans of his live IGSS suspensions that touch the period, whose days are
 * no day worked.
 */
internal data class RosterEntry(
    val payrollEmployeeId: UUID,
    val employeeCode: String,
    val scheme: String,
    val projectedTerminationDate: LocalDate?,
    val payEndDate: LocalDate?,
    val absenceAdjustmentCents: Long,
    val suspensionSpans: List<DateSpan> = emptyList(),
)

/** A file the roster leaves out, with the reason's code (`ALTA_POSTERIOR`, `SUSPENSION_VIGENTE`). */
internal data class RosterExclusion(
    val payrollEmployeeId: UUID,
    val employeeCode: String,
    val reason: String,
)

/** The fortnight's roster (BR-PRL-075): who a run pays and who it leaves out, with its fingerprint. */
internal data class PersonnelRoster(
    val included: List<RosterEntry>,
    val excluded: List<RosterExclusion>,
    val fingerprint: String,
)

/** One recorder of an input of a fortnight (a movement's or a declaration's): [source] is `MOVEMENT` or `DECLARATION`. */
internal data class PersonnelMaker(
    val userId: UUID,
    val source: String,
)

/**
 * HR-2's "Control de personal" gate (HR-2; `docs/decisions/lists/v338/T-PRL-HR.md`, HR-2 "Design"; RECONCILE.md, contract 1),
 * used by the run's services. Declared by PRL-0 with a no-op implementation; HR-2 implements it for real ([PersonnelControlGate]).
 */
internal interface PersonnelControl {
    /** The roster of the fortnight (BR-PRL-075). */
    fun roster(
        periodId: UUID,
        frequency: PayFrequency,
    ): PersonnelRoster

    /** The gate (BR-PRL-076): the fortnight's control is confirmed and its roster unchanged, or `PRL_PERSONNEL_NOT_CONFIRMED`. Exempts no run kind: the caller decides which are gated. */
    fun requireConfirmed(
        periodId: UUID,
        frequency: PayFrequency,
    )

    /** The movement recorders and declarants of the fortnight, barred from the run's round, by the run's makers bar. */
    fun makers(
        periodId: UUID,
        frequency: PayFrequency,
    ): List<PersonnelMaker>
}
