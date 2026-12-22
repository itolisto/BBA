package com.bbacore.association.aso

import com.bbacore.audit.api.NamedPerson
import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** One row of a month's lot: what the preview showed and the issue froze (BR-ASO-024). */
internal data class AssociationLotRowResponse(
    val loanId: UUID,
    val loanNumber: String,
    val loanVersion: Long,
    @field:Schema(description = "The member's employer code")
    val memberCode: String,
    val memberName: String,
    val product: String,
    val instalment: Int,
    val dueOn: LocalDate,
    @field:Schema(description = "The plan's instalment, cents")
    val planned: Long,
    @field:Schema(description = "What the lot asks: the planned amount, or the authorised exception's amount, cents")
    val expected: Long,
    val exceptionId: UUID?,
    @field:Schema(description = "The loan's balance, cents")
    val opening: Long,
    @field:Schema(description = "The interest of the instalment in the live plan, cents")
    val interest: Long,
    val arrears: Long,
    @field:Schema(description = "`ARREARS`, `EXCEPTION_AUTHORISED`")
    val warnings: List<String>,
)

/** A loan the month's lot sets aside, with why. */
internal data class AssociationLotSkippedResponse(
    val loanId: UUID,
    val loanNumber: String,
    val memberName: String,
    @field:Schema(allowableValues = ["EARLIER_MONTH", "IN_OPEN_LOT", "MEMBER_NOT_ACTIVE"])
    val reason: String,
    val dueOn: LocalDate,
)

internal data class AssociationLotOpenResponse(
    val id: UUID,
    val number: String,
    val status: String,
)

internal data class AssociationLotPendingExceptionResponse(
    val id: UUID,
    val number: String,
    val loanId: UUID,
    val loanNumber: String,
    val amount: Long,
)

/** UC-ASO-060: what the issue would freeze now. */
internal data class AssociationLotPreviewResponse(
    val month: String,
    val rows: List<AssociationLotRowResponse>,
    val skipped: List<AssociationLotSkippedResponse>,
    val pendingExceptions: List<AssociationLotPendingExceptionResponse>,
    val openLot: AssociationLotOpenResponse?,
    val rowCount: Int,
    val expectedTotal: Long,
    val canIssue: Boolean,
)

/** One loan of the issue's body: what the preview showed. */
internal data class AssociationLotIssueLoan(
    val loanId: UUID,
    val version: Long,
    val instalment: Int,
    val expected: Long,
)

internal data class AssociationLotIssueRequest(
    @field:Schema(description = "`YYYY-MM`, from 2000-01 to 2100-12")
    val month: String,
    @field:Schema(description = "1 to 2 000 entries of what the preview showed")
    val loans: List<AssociationLotIssueLoan>,
)

internal data class AssociationLotSendRequest(
    @field:Schema(description = "1 to 80 characters, one line: the reference under which HR received the file")
    val reference: String,
)

internal data class AssociationLotApplyRequest(
    @field:Schema(description = "The payroll entry's total in cents, retyped; must equal the last return's")
    val confirmTotal: Long,
)

internal data class AssociationLotCancelRequest(
    @field:Schema(description = "5 to 300 characters, one line")
    val reason: String,
)

internal data class AssociationLotRejectCancelRequest(
    @field:Schema(description = "1 to 300 characters, one line")
    val reason: String,
)

internal data class AssociationLotUploadRequest(
    @field:Schema(description = "`application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`")
    val contentType: String,
    @field:Schema(description = "Bytes, at most 12 000 000")
    val size: Long,
)

internal data class AssociationLotUploadLink(
    val url: String,
    val headers: Map<String, String>,
)

internal data class AssociationLotUploadResponse(
    val uploadId: UUID,
    val expiresAt: Instant,
    val retorno: AssociationLotUploadLink,
)

internal data class AssociationLotReturnRequest(
    val uploadId: UUID,
    @field:Schema(description = "1 to 80 characters, one line")
    val payrollEntryReference: String,
    @field:Schema(description = "`YYYY-MM-DD`: not after today, not before the lot's month")
    val payrollEntryDate: LocalDate,
    @field:Schema(description = "Cents, 0 or more")
    val payrollEntryTotal: Long,
)

/** `cell` is `I12`, or null for a whole-file code. */
internal data class AssociationLotReturnError(
    val cell: String?,
    val code: String,
)

internal data class AssociationLotReturnResponse(
    val id: UUID,
    val lotId: UUID,
    val sha256: String,
    val payrollEntryReference: String,
    val payrollEntryDate: LocalDate,
    val payrollEntryTotal: Long,
    val actualTotal: Long?,
    val errorCount: Int,
    @field:Schema(description = "The first 50")
    val errors: List<AssociationLotReturnError>,
    val clean: Boolean,
    @field:Schema(description = "The lot's last return in time: the one an apply uses")
    val last: Boolean,
    val createdAt: Instant,
    val createdBy: UUID,
)

internal data class AssociationLotCancelStepResponse(
    val kind: String,
    @field:Schema(description = "Who took the step, named (BR-AUD-005)")
    val actor: NamedPerson,
    val occurredAt: Instant,
)

internal data class AssociationLotCancelResponse(
    val roundId: UUID,
    val reason: String,
    val requestedBy: UUID,
    val requestedAt: Instant,
    val status: String,
    val steps: List<AssociationLotCancelStepResponse>,
    val cancelledBy: UUID?,
    val cancelledAt: Instant?,
)

internal data class AssociationLotPaymentResponse(
    val id: UUID,
    val number: String,
    val loanId: UUID,
    val loanNumber: String,
    val amount: Long,
    val interest: Long,
    val capital: Long,
    val reason: String?,
    val status: String,
)

internal data class AssociationLotEventResponse(
    val action: String,
    val at: Instant,
    @field:Schema(description = "Who did it, named (BR-AUD-005)")
    val actor: NamedPerson,
    val flagged: Boolean,
    val detail: Map<String, Any?>,
)

/** A lot as a list shows it (UC-ASO-062). */
internal data class AssociationLotSummaryResponse(
    val id: UUID,
    val number: String,
    val month: String,
    @field:Schema(allowableValues = ["EMITIDO", "ENVIADO", "APLICADO", "ANULADO"])
    val status: String,
    val rowCount: Int,
    val expectedTotal: Long,
    val sentReference: String?,
    val sentAt: Instant?,
    @field:Schema(description = "A cancellation request waits for a decision")
    val cancelPending: Boolean,
    val appliedAt: Instant?,
    val createdAt: Instant,
    val createdBy: UUID,
    val version: Long,
)

internal data class AssociationLotListResponse(
    val items: List<AssociationLotSummaryResponse>,
    val page: PageInfo,
)

/** A lot whole (UC-ASO-075). */
internal data class AssociationLotResponse(
    val id: UUID,
    val number: String,
    val month: String,
    val status: String,
    val rowCount: Int,
    val expectedTotal: Long,
    val sentReference: String?,
    val sentAt: Instant?,
    val cancelPending: Boolean,
    val appliedAt: Instant?,
    val createdAt: Instant,
    val createdBy: UUID,
    val version: Long,
    val rows: List<AssociationLotRowResponse>,
    val returns: List<AssociationLotReturnResponse>,
    val cancel: AssociationLotCancelResponse?,
    val appliedReturnId: UUID?,
    val appliedBy: UUID?,
    val payments: List<AssociationLotPaymentResponse>,
    val history: List<AssociationLotEventResponse>,
)

internal data class AssociationLotFileResponse(
    val url: String,
    val expiresAt: Instant,
    val fileName: String,
)
