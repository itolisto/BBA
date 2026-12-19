package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.PayFrequency
import org.springframework.stereotype.Component
import java.util.UUID

/** A personnel movement registered for a fortnight (an Alta, a Baja or an IGSS suspension), as the run's annex and makers bar read it. */
internal data class RegisteredMovement(
    val id: UUID,
    val kind: String,
    val payrollEmployeeId: UUID?,
    val recordedBy: UUID,
)

/**
 * HR-1's movements, authorised with the payroll run (V338:Q6; `docs/decisions/lists/v338/T-PRL-HR.md`, HR-1 "Design"; RECONCILE.md,
 * contract 1). Declared by PRL-0 with a no-op implementation ([NoPersonnelMovements]) so that T-PRL-RUN codes against the signatures
 * before HR-1 merges; HR-1 replaces the implementation and no caller changes. Every call runs inside the caller's transaction.
 * Users are `UUID`s of the session (the approvals' own convention).
 */
internal interface PersonnelMovements {
    /** The run's `APPROVE` step authorises every registered movement of the fortnight, but the files in [heldEmployeeIds] (held cases). */
    fun authoriseWithRun(
        runId: UUID,
        periodId: UUID,
        frequency: PayFrequency,
        approver: UUID,
        heldEmployeeIds: Collection<UUID>,
    )

    /** A held case's outcome `RETIRAR_*`: the movement is withdrawn with its [reason]. */
    fun withdrawForCase(
        movementId: UUID,
        reason: String,
        actor: UUID,
    )

    /** A held case's outcome `CONFIRMAR`: the movement is authorised with the run [runId]. */
    fun authoriseForCase(
        movementId: UUID,
        runId: UUID,
        actor: UUID,
    )

    /** The movements registered for the fortnight, for the run's annex and the makers bar. */
    fun registered(
        periodId: UUID,
        frequency: PayFrequency,
    ): List<RegisteredMovement>
}

/** PRL-0's placeholder: authorises and withdraws nothing, and answers no registered movement. HR-1 replaces it. */
@Component
internal class NoPersonnelMovements : PersonnelMovements {
    override fun authoriseWithRun(
        runId: UUID,
        periodId: UUID,
        frequency: PayFrequency,
        approver: UUID,
        heldEmployeeIds: Collection<UUID>,
    ) = Unit

    override fun withdrawForCase(
        movementId: UUID,
        reason: String,
        actor: UUID,
    ) = Unit

    override fun authoriseForCase(
        movementId: UUID,
        runId: UUID,
        actor: UUID,
    ) = Unit

    override fun registered(
        periodId: UUID,
        frequency: PayFrequency,
    ): List<RegisteredMovement> = emptyList()
}
