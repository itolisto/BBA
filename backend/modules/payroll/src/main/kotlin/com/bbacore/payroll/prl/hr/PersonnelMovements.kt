package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.PayFrequency
import java.time.Instant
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
 * contract 1). Declared by PRL-0 so that T-PRL-RUN codes against the signatures before HR-1 merges; [MovementService] implements it:
 * [registered] answers the fortnight's `REGISTRADA` movements, and since HR-1 stage 3 the three methods that authorise or withdraw a
 * movement are [MovementAuthorisation]'s (UC-PRL-022). Every call runs inside the caller's transaction.
 * Users are `UUID`s of the session (the approvals' own convention).
 */
internal interface PersonnelMovements {
    /**
     * The run's `APPROVE` step authorises every registered movement of the fortnight, but the files in [heldEmployeeIds] (held cases).
     * [mayVerify] is the approver's right to verify an employee's bank details (`employee.verify`, BR-SUP-023), carried explicitly by the
     * caller from the approver's session: an Alta's bank details are verified only when it is true and the bars of BR-SUP-023 allow it.
     */
    fun authoriseWithRun(
        runId: UUID,
        periodId: UUID,
        frequency: PayFrequency,
        approver: UUID,
        heldEmployeeIds: Collection<UUID>,
        mayVerify: Boolean,
    )

    /** A held case's outcome `RETIRAR_*`: the movement is withdrawn with its [reason]. */
    fun withdrawForCase(
        movementId: UUID,
        reason: String,
        actor: UUID,
    )

    /** A held case's outcome `CONFIRMAR`: the movement is authorised with the run [runId]; [mayVerify] is the actor's `employee.verify`, as above. */
    fun authoriseForCase(
        movementId: UUID,
        runId: UUID,
        actor: UUID,
        mayVerify: Boolean,
    )

    /**
     * The numbers of the fortnight's movements recorded, corrected or withdrawn after [since] (a run's last computation), oldest first:
     * `REGISTRADA` or `RETIRADA` ones whose last change is later than [since], and the ones corrected out of the fortnight (to another
     * fortnight or frequency) after it, found by their kept revisions. A draft takes no effect and an authorised movement was
     * settled by a run's approval, so neither counts. Stopgap behind `PRL_RUN_MOVEMENTS_CHANGED`, retired by HR-2's "Control de personal".
     */
    fun changedSince(
        periodId: UUID,
        frequency: PayFrequency,
        since: Instant,
    ): List<String>

    /** The movements registered for the fortnight, for the run's annex and the makers bar. */
    fun registered(
        periodId: UUID,
        frequency: PayFrequency,
    ): List<RegisteredMovement>
}
