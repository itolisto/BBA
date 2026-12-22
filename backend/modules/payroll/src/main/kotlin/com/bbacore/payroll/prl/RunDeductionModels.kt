package com.bbacore.payroll.prl

import com.bbacore.payroll.api.SalaryAdvanceDecision
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-PRL-060: how the month's association fee is set when the preparer overrides the standing one. */
internal enum class FeeMode { TASA, MONTO, NINGUNA }

/** BR-PRL-061: who sets the month's ISR of a file. */
internal enum class IsrMode { AUTOMATICO, OPERADOR }

/** UC-PRL-088 (BR-PRL-059): the decision on one of the employee's salary advances, T-TRE's: discount it whole or defer it with a reason. */
internal data class AdvanceDecisionRequest(
    @field:Schema(type = "string", format = "uuid")
    val advanceId: UUID,
    val decision: SalaryAdvanceDecision,
    @field:Schema(description = "3 to 160 characters, one line; required with `DIFERIR` and only then")
    val reason: String? = null,
)

/** UC-PRL-088's body: one employee's deductions in the settlement. Nothing set at all is the default (the standing loan and fee). */
internal data class RunDeductionRequest(
    @field:Schema(description = "Cents, 0 to 100 000 000; above 0 needs the court order")
    val judicialAmount: Long = 0,
    @field:Schema(description = "3 to 120 characters; with a judicial amount above 0 and only then")
    val courtOrder: String? = null,
    @field:Schema(description = "Cents, 0 up to the loan's balance now; null: the standing instalment")
    val loanAmount: Long? = null,
    @field:Schema(description = "3 to 120 characters; with the loan amount and only then")
    val loanReference: String? = null,
    @field:Schema(description = "Null: the standing fee")
    val feeMode: FeeMode? = null,
    @field:Schema(description = "Cents, 0 to 100 000 000; with `MONTO` and only then")
    val feeAmount: Long? = null,
    @field:Schema(description = "3 to 120 characters; with a fee mode and only then")
    val feeReference: String? = null,
    @field:Schema(
        description =
            "The employee's whole set of decisions on salary advances: absent leaves" +
                " the run's decisions as they are, a list replaces this " +
                "employee's (an empty one clears them). Each advance must be one UC-PRL-090 lists for the employee",
    )
    val advances: List<AdvanceDecisionRequest>? = null,
    @field:Schema(
        requiredMode = Schema.RequiredMode.REQUIRED,
        description =
            "The `rowVersion` of the employee's stored deductions the person saw, 0 when there was none: any other stored version answers `412`",
    )
    val expectedRowVersion: Long = 0,
)

/** UC-PRL-088: the employee's deductions as stored, with the run's version (a row of defaults when none is stored). */
internal data class RunDeductionResponse(
    val employeeId: UUID,
    val judicialAmount: Long,
    val courtOrder: String?,
    val loanAmount: Long?,
    val loanReference: String?,
    val feeMode: FeeMode?,
    val feeAmount: Long?,
    val feeReference: String?,
    @field:Schema(description = "The employee's decisions on salary advances in this run, by advance number")
    val advances: List<AdvanceDecisionResponse>,
    val savedBy: UUID?,
    val savedAt: Instant?,
    @field:Schema(description = "The run's version, which a following change sends as If-Match")
    val runVersion: Long,
    @field:Schema(description = "The row's own version, which a following save sends as `expectedRowVersion`; 0 when nothing is stored")
    val rowVersion: Long,
)

/**
 * UC-PRL-127: what a settlement's employees have stored, whole: the deductions row of each employee that has one (with the decisions the seam
 * holds for it) and the ISR entry of each that has one, with the run's version. An employee with neither is absent.
 */
internal data class RunDeductionsResponse(
    @field:Schema(description = "The run's version, which a following change sends as If-Match")
    val runVersion: Long,
    @field:Schema(description = "The stored deductions rows (UC-PRL-088), by employee code")
    val deductions: List<RunDeductionResponse>,
    @field:Schema(description = "The stored ISR entries (UC-PRL-089), by employee code")
    val isrEntries: List<RunIsrEntryResponse>,
)

/** One decision of the employee's, as the seam holds it. */
internal data class AdvanceDecisionResponse(
    val advanceId: UUID,
    val number: String,
    val decision: SalaryAdvanceDecision,
    val reason: String?,
)

/** UC-PRL-090: a salary advance open for the settlement, with this run's decision on it and the live run that already counts it. */
internal data class RunSalaryAdvanceResponse(
    val advanceId: UUID,
    val number: String,
    val amount: Long,
    val discountDate: LocalDate,
    @field:Schema(description = "The account the advance's payment debited: the settlement credits it as stored")
    val accountId: UUID,
    val paymentNumber: String,
    val decision: SalaryAdvanceDecision?,
    val reason: String?,
    val claimedByRunNumber: String?,
)

/** UC-PRL-090: an employee of the settlement and the salary advances due for it. */
internal data class RunSalaryAdvanceEmployee(
    @field:Schema(description = "The labour file's id")
    val employeeId: UUID,
    val code: String,
    val advances: List<RunSalaryAdvanceResponse>,
)

internal data class RunSalaryAdvancesResponse(
    val items: List<RunSalaryAdvanceEmployee>,
)

/** UC-PRL-089's body: the month's ISR of one employee. */
internal data class RunIsrEntryRequest(
    val mode: IsrMode,
    @field:Schema(description = "Cents, 0 to 100 000 000; required with `OPERADOR`")
    val amount: Long? = null,
    @field:Schema(description = "3 to 160 characters; required with `OPERADOR`")
    val reference: String? = null,
    @field:Schema(
        requiredMode = Schema.RequiredMode.REQUIRED,
        description =
            "The `rowVersion` of the employee's stored ISR entry the person saw, 0 when there was none: any other stored version answers `412`",
    )
    val expectedRowVersion: Long = 0,
)

/** UC-PRL-089: the employee's ISR entry as stored, with the rule's figure of the last computation. */
internal data class RunIsrEntryResponse(
    val employeeId: UUID,
    val mode: IsrMode,
    val amount: Long?,
    val reference: String?,
    @field:Schema(description = "The rule's ISR at the last computation of the run with this entry; null before it")
    val estimated: Long?,
    val savedBy: UUID?,
    val savedAt: Instant?,
    val runVersion: Long,
    @field:Schema(description = "The row's own version, which a following save sends as `expectedRowVersion`; 0 when nothing is stored")
    val rowVersion: Long,
)
