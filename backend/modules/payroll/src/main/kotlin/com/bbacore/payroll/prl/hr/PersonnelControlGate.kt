package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.PayFrequency
import com.bbacore.payroll.prl.PrlErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import org.springframework.stereotype.Component
import java.util.UUID

/** What the gate answers when it refuses: the reason and the kinds it concerns. */
internal class Refusal(
    val reason: ControlRefusal,
    val kinds: List<MovementKind>,
)

/**
 * A fortnight's control as it stands now (BR-PRL-075, BR-PRL-076): the control row, the kinds' movements and their fingerprints, the
 * answers, the drafts and pending changes, the roster. Standing and refusals are computed here from those facts and never stored.
 */
internal class ControlSnapshot(
    val period: PersonnelControlPeriod,
    val frequency: PayFrequency,
    val control: ControlRow?,
    val movements: List<ListedMovement>,
    val answers: List<DeclarationRow>,
    val drafts: Map<MovementKind, Int>,
    val pending: List<ControlPendingChange>,
    val roster: PersonnelRoster,
) {
    /** The fingerprint of each kind's movements as they are now. */
    val seen: Map<MovementKind, String> =
        MovementKind.entries.associateWith { ControlFingerprints.ofKind(it, period.id, frequency, movements) }

    /** The latest answer of each kind (the list is newest first). */
    val latest: Map<MovementKind, DeclarationRow> = answers.groupBy { it.kind }.mapValues { (_, rows) -> rows.first() }

    fun standing(kind: MovementKind): DeclarationStanding {
        val answer = latest[kind] ?: return DeclarationStanding.NONE
        return if (answer.fingerprint == seen[kind]) DeclarationStanding.CURRENT else DeclarationStanding.STALE
    }

    fun draftKinds(): List<MovementKind> = MovementKind.entries.filter { (drafts[it] ?: 0) > 0 }

    /** The first reason the control cannot be confirmed, or null when the three answers are current and nothing is pending. */
    fun notReady(): Refusal? {
        val missing = MovementKind.entries.filter { standing(it) == DeclarationStanding.NONE }
        if (missing.isNotEmpty()) return Refusal(ControlRefusal.DECLARATION_MISSING, missing)
        val stale = MovementKind.entries.filter { standing(it) == DeclarationStanding.STALE }
        if (stale.isNotEmpty()) return Refusal(ControlRefusal.DECLARATION_STALE, stale)
        if (draftKinds().isNotEmpty() || pending.isNotEmpty()) return Refusal(ControlRefusal.HR_PENDING, draftKinds())
        return null
    }

    /** The gate, in BR-PRL-076's order: not ready, then never confirmed, then a roster that is no longer the confirmed one. */
    fun refusal(): Refusal? {
        notReady()?.let { return it }
        val confirmed = control?.rosterFingerprint ?: return Refusal(ControlRefusal.NOT_CONFIRMED, emptyList())
        if (confirmed != roster.fingerprint) return Refusal(ControlRefusal.ROSTER_CHANGED, emptyList())
        return null
    }
}

/** Reads a [ControlSnapshot] with its parts. */
@Component
internal class PersonnelControlReader(
    private val store: PersonnelControlStore,
    private val rosters: PersonnelRosterReader,
) {
    fun snapshot(
        period: PersonnelControlPeriod,
        frequency: PayFrequency,
        control: ControlRow?,
    ): ControlSnapshot {
        val movements = store.movements(period.id, frequency)
        val roster = rosters.read(period, frequency, movements)
        return ControlSnapshot(
            period,
            frequency,
            control,
            movements,
            control?.let { store.declarations(it.id) }.orEmpty(),
            store.drafts(frequency),
            store.pendingChanges(roster.included.map { it.payrollEmployeeId }),
            roster,
        )
    }

    fun snapshot(
        periodId: UUID,
        frequency: PayFrequency,
    ): ControlSnapshot {
        val period = store.period(periodId) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        return snapshot(period, frequency, store.control(periodId, frequency, lock = false))
    }
}

/**
 * HR-2's implementation of [PersonnelControl] (BR-PRL-075, BR-PRL-076): the roster, the gate and the makers of the fortnight. It
 * replaces HR-1's `MovementPersonnelControl`, keeping its makers (the recorders of the movements that take effect) and adding the
 * control's declarants, source `DECLARATION`. The gate exempts no run kind: the caller decides which runs are gated (stage 2).
 */
@Component
internal class PersonnelControlGate(
    private val reader: PersonnelControlReader,
    private val store: PersonnelControlStore,
    private val movements: MovementStore,
) : PersonnelControl {
    override fun roster(
        periodId: UUID,
        frequency: PayFrequency,
    ): PersonnelRoster = reader.snapshot(periodId, frequency).roster

    override fun requireConfirmed(
        periodId: UUID,
        frequency: PayFrequency,
    ) {
        val refusal = reader.snapshot(periodId, frequency).refusal() ?: return
        throw notConfirmed(refusal)
    }

    override fun makers(
        periodId: UUID,
        frequency: PayFrequency,
    ): List<PersonnelMaker> =
        movements.recorders(periodId, frequency).map { PersonnelMaker(it, "MOVEMENT") } +
            store.makers(periodId, frequency).map { PersonnelMaker(it, "DECLARATION") }

    companion object {
        fun notConfirmed(refusal: Refusal) =
            ApiException(
                PrlErrorCode.PRL_PERSONNEL_NOT_CONFIRMED,
                mapOf("reason" to refusal.reason.name, "kinds" to refusal.kinds.map { it.name }),
            )
    }
}
