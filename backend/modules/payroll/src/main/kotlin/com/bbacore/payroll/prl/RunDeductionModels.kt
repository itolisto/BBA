package com.bbacore.payroll.prl

import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.util.UUID

/** BR-PRL-060: how the month's association fee is set when the preparer overrides the standing one. */
internal enum class FeeMode { TASA, MONTO, NINGUNA }

/** BR-PRL-061: who sets the month's ISR of a file. */
internal enum class IsrMode { AUTOMATICO, OPERADOR }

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
    val savedBy: UUID?,
    val savedAt: Instant?,
    @field:Schema(description = "The run's version, which a following change sends as If-Match")
    val runVersion: Long,
)

/** UC-PRL-089's body: the month's ISR of one employee. */
internal data class RunIsrEntryRequest(
    val mode: IsrMode,
    @field:Schema(description = "Cents, 0 to 100 000 000; required with `OPERADOR`")
    val amount: Long? = null,
    @field:Schema(description = "3 to 160 characters; required with `OPERADOR`")
    val reference: String? = null,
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
)
