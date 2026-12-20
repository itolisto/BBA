package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.PayFrequency
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/** A file the fortnight's roster includes: its projected termination (a registered Baja) and the absence adjustment of HR-2's rule in cents. */
internal data class RosterEntry(
    val payrollEmployeeId: UUID,
    val projectedTerminationDate: LocalDate?,
    val absenceAdjustmentCents: Long,
)

/** A file the roster leaves out, with the reason's code. */
internal data class RosterExclusion(
    val payrollEmployeeId: UUID,
    val reason: String,
)

/** The fortnight's roster (HR-2): who a run pays and who it leaves out. */
internal data class PersonnelRoster(
    val included: List<RosterEntry>,
    val excluded: List<RosterExclusion>,
)

/** One recorder of an input of a fortnight (a movement's or a declaration's): [source] is `MOVEMENT` or `DECLARATION`. */
internal data class PersonnelMaker(
    val userId: UUID,
    val source: String,
)

/**
 * HR-2's "Control de personal" gate (HR-2; `docs/decisions/lists/v338/T-PRL-HR.md`, HR-2 "Design"; RECONCILE.md, contract 1),
 * used by the run's services. Declared by PRL-0 with a no-op implementation; HR-1 answers the makers from the movements ([MovementPersonnelControl]); HR-2 owns the rest.
 */
internal interface PersonnelControl {
    /** The roster of the fortnight. Not called until HR-2 merges: the placeholder refuses rather than answer an empty roster. */
    fun roster(
        periodId: UUID,
        frequency: PayFrequency,
    ): PersonnelRoster

    /** The gate: the fortnight's control is confirmed. The placeholder passes. */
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

/**
 * The control until HR-2 replaces it (HR-2 extends this class: its roster and its declarations): the gate passes, the roster is
 * HR-2's, and the makers are the recorders of the fortnight's movements (HR-1, BR-PRL-053): a movement that takes effect
 * (`REGISTRADA` or `AUTORIZADA`; a withdrawn one takes none) makes its recorder a maker of the run, so the bars of the round and of the
 * held cases reach him.
 */
@Component
internal class MovementPersonnelControl(
    private val store: MovementStore,
) : PersonnelControl {
    override fun roster(
        periodId: UUID,
        frequency: PayFrequency,
    ): PersonnelRoster = throw UnsupportedOperationException("PersonnelControl.roster is HR-2's: no roster exists before it merges")

    override fun requireConfirmed(
        periodId: UUID,
        frequency: PayFrequency,
    ) = Unit

    override fun makers(
        periodId: UUID,
        frequency: PayFrequency,
    ): List<PersonnelMaker> = store.recorders(periodId, frequency).map { PersonnelMaker(it, "MOVEMENT") }
}
