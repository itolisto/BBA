package com.bbacore.payroll.prl

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** BR-PRL-051: a payment lot's states; a zero lot is `PAGADO` at its creation, a dropped one `ANULADO`. */
internal enum class LotStatus { POR_PAGAR, PAGADO, ANULADO }

/** BR-PRL-052: a held case's stages; `RESUELTA` once released. */
internal enum class CaseStage { MARCADA, CONTABILIDAD, GERENCIA, RESUELTA }

/** BR-PRL-052: what the accountant answers on a held case. */
internal enum class CaseOutcome { CONFIRMAR, RETIRAR_ALTA, RETIRAR_BAJA, SUELDO_ANTERIOR }

/** A lot of a run in the run's response (UC-PRL-019): the page of the lot itself is UC-PRL-074. */
internal data class RunLotResponse(
    val id: UUID,
    val number: String,
    val sequence: Int,
    val status: LotStatus,
    @field:Schema(description = "Cents: the sum of the lot's lines")
    val amount: Long,
    val employeeCount: Int,
    val bankAccountId: UUID?,
)

/** A held case in the run's response (UC-PRL-019). */
internal data class RunCaseResponse(
    val id: UUID,
    val employeeId: UUID,
    val employeeCode: String,
    val stage: CaseStage,
    val note: String,
)

/** One person a lot pays (UC-PRL-074): the snapshot's method and account, the account number masked to its last four digits. */
internal data class LotLineResponse(
    @field:Schema(description = "The labour file's id")
    val employeeId: UUID,
    val employeeCode: String,
    val name: String?,
    @field:Schema(description = "`RUN`: the employee's lines of the run; `CASE`: the lines of the released held case")
    val source: String,
    val heldCaseId: UUID?,
    val method: PaymentMethod,
    val bankName: String?,
    val accountType: String?,
    @field:Schema(description = "Only the last four digits, the rest as asterisks")
    val accountNumberMasked: String?,
    @field:Schema(description = "Cents")
    val net: Long,
)

/** The live payment of a lot (UC-PRL-074). */
internal data class LotPaymentResponse(
    val id: UUID,
    val paymentDate: LocalDate,
    val transferReference: String?,
    val entryNumber: String?,
    @field:Schema(description = "The payment's entry, to open it (PAY-05)")
    val entryId: UUID? = null,
    @field:Schema(description = "The lot's PROV entry (the four provisions); null when the lot has none")
    val provisionEntryNumber: String?,
    @field:Schema(description = "The lot's PROV entry, to open it; null when the lot has none (PAY-05)")
    val provisionEntryId: UUID? = null,
)

/** UC-PRL-074: a payment lot with its lines. */
internal data class PayrollLotResponse(
    val id: UUID,
    val number: String,
    val sequence: Int,
    val status: LotStatus,
    val amount: Long,
    val bankAccountId: UUID?,
    val bankAccountName: String?,
    val runId: UUID,
    val runNumber: String,
    val runKind: RunKind,
    val periodMonth: String,
    val periodKind: PayrollPeriodKind,
    val createdBy: UUID,
    val createdByName: String?,
    val createdAt: Instant,
    val payment: LotPaymentResponse?,
    val lines: List<LotLineResponse>,
    val version: Long,
)

/** UC-PRL-075's body. */
internal data class HeldCaseMarkRequest(
    @field:Schema(description = "The labour file's id")
    val employeeId: UUID,
    val note: String,
)

/** UC-PRL-077's body. */
internal data class HeldCaseAnswerRequest(
    val outcome: CaseOutcome,
    val note: String,
)

/** UC-PRL-079's body. */
internal data class HeldCaseAskRequest(
    val note: String,
)

/** UC-PRL-075..080: a held case. */
internal data class HeldCaseResponse(
    val id: UUID,
    val runId: UUID,
    val runNumber: String,
    val runKind: RunKind,
    val runStatus: RunStatus,
    val periodMonth: String,
    val periodKind: PayrollPeriodKind,
    val employeeId: UUID,
    val employeeCode: String,
    val employeeName: String?,
    val stage: CaseStage,
    val note: String,
    val markedBy: UUID,
    val markedByName: String?,
    val markedAt: Instant,
    val sentAt: Instant?,
    val outcome: CaseOutcome?,
    val answerNote: String?,
    val answeredBy: UUID?,
    val answeredByName: String?,
    val answeredAt: Instant?,
    val askNote: String?,
    val releasedBy: UUID?,
    val releasedByName: String?,
    val releasedAt: Instant?,
    @field:Schema(description = "Cents: the employee's net once the case is released; null before")
    val finalNet: Long?,
    @field:Schema(description = "The net the stored outcome lines give, while the case waits for its release; null before the answer")
    val proposedNet: Long?,
    val lotId: UUID?,
    val lotNumber: String?,
    val version: Long,
)

internal data class HeldCaseListResponse(
    val items: List<HeldCaseResponse>,
    val page: PageInfo,
)
