package com.bbacore.payroll.prl

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

/** BR-PRL-054 (T-PRL-RUN RUN-2): how a cut's advance of one labour file is set. */
internal enum class AdvanceMode { GENERAL, PORCENTAJE, MONTO, OMITIR }

/** One file's rule of a cut (`payroll_advance_rule`); the file with none takes `GENERAL`. */
internal data class AdvanceRule(
    val mode: AdvanceMode,
    val rateBp: Int? = null,
    val amount: Long? = null,
    val note: String? = null,
)

/** A cut's rules: the general rate (basis points of the monthly salary) and each file's own rule (BR-PRL-054). */
internal class AdvanceCut(
    val generalRateBp: Int,
    val rules: Map<UUID, AdvanceRule>,
)

/**
 * One labour file of a cut: its effective rule, the advance it comes to, what it has earned to the 15th (the cut) and to the month's end
 * (the ceiling), and the facts the stamp of the load rests on (BR-PRL-054).
 */
internal class AdvanceLine(
    val fileId: UUID,
    val code: String,
    val salary: Long,
    val rule: AdvanceRule,
    val amount: Long,
    val earnedTo15: Long,
    val ceiling: Long,
    val branchId: UUID,
    val costCentreId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    val salaryChanged: Boolean,
) {
    val overCeiling: Boolean get() = amount > ceiling
    val excess: Boolean get() = amount > earnedTo15
}

/** UC-PRL-081's body for one file; [mode] defaults to the general rate when the file is not listed. */
internal data class AdvanceRuleRequest(
    @field:Schema(description = "The labour file's id")
    val employeeId: UUID,
    val mode: AdvanceMode,
    @field:Schema(description = "`PORCENTAJE` only: basis points of the monthly salary, 0 to 10 000")
    val rateBp: Int? = null,
    @field:Schema(description = "`MONTO` only: cents, above 0")
    val amount: Long? = null,
    @field:Schema(description = "`OMITIR` only, required: why the file takes none, 3 to 160 characters")
    val note: String? = null,
)

/** UC-PRL-081's body: the whole cut as the preparer sets it (a replacement, not a patch). */
internal data class AdvanceRulesRequest(
    @field:Schema(description = "The general rate of the cut, basis points of the monthly salary, 0 to 10 000 (default 5 000)")
    val generalRateBp: Int,
    @field:Schema(description = "The files that depart from the general rate; a file not listed takes it")
    val rules: List<AdvanceRuleRequest>,
    @field:Schema(description = "The asset account the advance debits (BR-PRL-055); null while not chosen")
    val advanceAccountId: UUID?,
    @field:Schema(description = "The bank the advance is paid from; null while not chosen")
    val bankAccountId: UUID?,
    @field:Schema(description = "An amount above what is earned to the 15th is confirmed")
    val excessConfirmed: Boolean,
    @field:Schema(description = "A cut that pays nothing is confirmed")
    val zeroConfirmed: Boolean,
    @field:Schema(description = "The month's periodicity and earned salary are confirmed")
    val monthConfirmed: Boolean,
)

/** One file of the cut as the page shows it (UC-PRL-019). */
internal data class AdvanceLineResponse(
    @field:Schema(description = "The labour file's id")
    val employeeId: UUID,
    val employeeCode: String,
    val name: String?,
    @field:Schema(description = "The monthly salary in force on the 15th, cents")
    val salary: Long,
    val mode: AdvanceMode,
    val rateBp: Int?,
    val amountSet: Long?,
    val note: String?,
    @field:Schema(description = "The advance this file gets, cents; 0 when omitted")
    val amount: Long,
    @field:Schema(description = "What the file has earned to the 15th, cents")
    val earnedTo15: Long,
    @field:Schema(description = "What the file earns to the month's end, cents: the ceiling of the advance")
    val ceiling: Long,
)

/** The cut of an `ANTICIPO` run (BR-PRL-054, BR-PRL-055): its rate, rules, account and bank, confirmations and the seal of its load. */
internal data class AdvanceCutResponse(
    val generalRateBp: Int,
    val advanceAccountId: UUID?,
    val advanceAccountCode: String?,
    val advanceAccountName: String?,
    @field:Schema(description = "The cut's bank account; its name needs no `bank.read` to show")
    val bankAccountId: UUID?,
    val bankAccountName: String?,
    val excessConfirmed: Boolean,
    val zeroConfirmed: Boolean,
    val monthConfirmed: Boolean,
    val loadConfirmedBy: UUID?,
    val loadConfirmedByName: String?,
    val loadConfirmedAt: Instant?,
    @field:Schema(description = "The seal still holds: the rules, salaries, dimensions and ceilings are those it was given on")
    val loadCurrent: Boolean,
    @field:Schema(description = "How many times the preparer recalled the run")
    val revisions: Int,
    val employees: List<AdvanceLineResponse>,
)
