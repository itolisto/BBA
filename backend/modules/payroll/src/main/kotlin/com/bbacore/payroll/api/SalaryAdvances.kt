package com.bbacore.payroll.api

import java.time.LocalDate
import java.util.UUID

/** What payroll chooses for a salary advance in a run (BR-PAY-054): deduct all of it, or defer it with a reason. */
enum class SalaryAdvanceDecision {
    DESCONTAR,
    DIFERIR,
}

/** One decision of a run: [reason] (3 to 160 characters, one line) is required exactly for `DIFERIR`. */
data class SalaryAdvanceChoice(
    val advanceId: UUID,
    val decision: SalaryAdvanceDecision,
    val reason: String?,
)

/** Why [SalaryAdvances.decide] does not take an advance. Payroll maps it to its own `PRL_` code; no `PAY_` code crosses. */
enum class SalaryAdvanceRefusalReason {
    /** The advance is not `PAGADO`, is not a salary advance, or is of an employee outside the run. */
    NOT_OPEN,

    /** Its payment is a transfer with no bank reference yet (a cheque is confirmed from the start). */
    NOT_CONFIRMED,

    /** Its discount date is after the month's end. */
    NOT_DUE,

    /** Another live run already counts it (a `DESCONTAR` decision `VIGENTE` or `LIQUIDADA`). */
    CLAIMED,
}

/** An advance [SalaryAdvances.decide] left out, and why; the advances not listed were taken. */
data class SalaryAdvanceRefusal(
    val advanceId: UUID,
    val reason: SalaryAdvanceRefusalReason,
)

/**
 * A salary advance as payroll sees it for one run: the advance, its payment, and payroll's side. Money is integer cents.
 * [accountId] is the account the payment debited, stored with the advance: the settlement credits that account as stored, never
 * the system role read again (so it clears even if the role moves). [branchId] is the advance's branch; the dimensions of the credit
 * line are payroll's call (RUN-4). [decision] and [reason] are the one this run holds, null with none; [claimedByRunNumber] is the
 * number of another live run that counts the advance.
 */
data class OpenSalaryAdvance(
    val advanceId: UUID,
    val number: String,
    val employeeId: UUID,
    val amount: Long,
    val advanceDate: LocalDate,
    val discountDate: LocalDate,
    val accountId: UUID,
    val branchId: UUID,
    val paymentId: UUID,
    val paymentNumber: String,
    val method: String,
    val reference: String?,
    val confirmed: Boolean,
    val entryNumber: String?,
    val decision: SalaryAdvanceDecision?,
    val reason: String?,
    val claimedByRunNumber: String?,
)

/**
 * The extraordinary salary advances payroll recovers (V338:Q16, BR-PAY-054). **Declared by `payroll`, implemented by `purchasing`**
 * (the `AttendanceHolds` way, the edge `purchasing -> payroll`): a salary advance is a `purchasing` advance of kind `SUELDO`, paid by
 * an employee payment, and payroll decides on it at the run that closes the month and settles it with the entry that pays the net.
 * With no implementation wired, payroll sees no advances: its callers take an `ObjectProvider<SalaryAdvances>` and treat an absent
 * bean as an empty list (its own tests wire a `StubSalaryAdvances`). Every call runs in the caller's transaction, after its period
 * and run (and, at payment, its employees), and locks the advances `FOR NO KEY UPDATE` in id order, then their decisions; payroll
 * never locks a run after an advance. `employeeIds` are always the `partners` employees' ids (`employee.id`), as in
 * [SalaryAdvanceWindow]. Built by T-TRE stage 2; this file is the seam stage 1 fixes.
 */
interface SalaryAdvances {
    /**
     * The `PAGADO` salary advances of [employeeIds] not yet settled, with [runId]'s own decision on each and the run that already
     * counts it. It also returns the advances not yet confirmed or due (`confirmed`, `discountDate`), so payroll can show them; `decide`
     * refuses them. A read: no lock. In the order of the advance's number.
     */
    fun open(
        employeeIds: Collection<UUID>,
        runId: UUID,
    ): List<OpenSalaryAdvance>

    /**
     * Writes the decisions of the draft run [runId] ([runNumber], whose month ends on [monthEnd]) and replaces its whole set: an
     * advance left out of [decisions] loses its live row in that run. Re-checks under the advances' locks and returns the refusals
     * (the advances not taken); an empty list means every decision stands. Audits `salary_advance.decide` as [actor].
     */
    fun decide(
        runId: UUID,
        runNumber: String,
        monthEnd: LocalDate,
        decisions: List<SalaryAdvanceChoice>,
        actor: UUID,
    ): List<SalaryAdvanceRefusal>

    /** The run [runId] is discarded or voided: its decisions are released and the advances are offered to the next month. */
    fun release(
        runId: UUID,
        actor: UUID,
    )

    /**
     * A held case of the approved run [runId] withdrew the Alta of [employeeIds] (`RETIRAR_ALTA`, RUN-4): their live decisions in that
     * run are released in the caller's transaction, so the advances stay `PAGADO` and are offered to the next month. Locks like `settle`.
     */
    fun releaseEmployees(
        runId: UUID,
        employeeIds: Collection<UUID>,
        actor: UUID,
    )

    /**
     * The payment that pays the net of run [runId] (or a complementary lot's, for the held employees) was posted as [entryId]: the
     * `DESCONTAR` decisions of [employeeIds] become settled by it, their advances `LIQUIDADO`, and the run's deferrals of those
     * employees are released (BR-PAY-054).
     */
    fun settle(
        runId: UUID,
        employeeIds: Collection<UUID>,
        entryId: UUID,
        actor: UUID,
    )

    /** The void of the payment whose entry is [entryId]: the advances it settled are reopened. */
    fun unsettle(
        entryId: UUID,
        actor: UUID,
    )
}
