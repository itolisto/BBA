package com.bbacore.association.aso

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The body of UC-ASO-069 as the OpenAPI document shows it. */
internal data class AssociationPaymentRequest(
    @field:Schema(allowableValues = ["CUOTA", "RECUPERACION", "ABONO_CAPITAL"])
    val kind: String,
    @field:Schema(description = "Cents, at least 1")
    val amount: Long,
    @field:Schema(description = "`YYYY-MM-DD`: not before the loan's last movement, not after today")
    val paidOn: LocalDate,
    @field:Schema(description = "1 to 80 characters, one line: the receipt or deposit; unique among the loan's live payments")
    val reference: String,
    @field:Schema(description = "3 to 300 characters; only for a `CUOTA` below the planned amount")
    val reason: String?,
)

/** The body of UC-ASO-070. */
internal data class AssociationPaymentVoidRequest(
    @field:Schema(description = "1 to 200 characters, one line")
    val reason: String,
)

/** One line of a payment's split: [instalment] is null for the part of an extra payment that reduces the plan. */
internal data class AssociationPaymentLineResponse(
    val instalment: Int?,
    val interest: Long,
    val capital: Long,
)

/** The loan's standing before and after a payment (BR-ASO-023). */
internal data class AssociationPaymentStandingResponse(
    val balanceBefore: Long,
    val balanceAfter: Long,
    val interestDueBefore: Long,
    val interestDueAfter: Long,
    val arrearsBefore: Long,
    val arrearsAfter: Long,
)

/** The loan as a payment or its void left it. */
internal data class AssociationPaymentLoanResponse(
    @field:Schema(allowableValues = ["VIGENTE", "PAGADO"])
    val status: String,
    val balance: Long,
    val interestDue: Long,
    val arrears: Long,
    val paymentsApplied: Int,
    val instalmentsTaken: Int,
    @field:Schema(description = "The loan's version: the `ETag` of a payment's creation")
    val version: Long,
)

/** One instalment of the revised plan an extra payment wrote. */
internal data class AssociationRevisionInstalmentResponse(
    val number: Int,
    val dueOn: LocalDate,
    val opening: Long,
    val interest: Long,
    val capital: Long,
    val payment: Long,
    val closing: Long,
)

/** The instalments still to come after an extra payment shortened the plan; the original instalments are never changed. */
internal data class AssociationPaymentRevisionResponse(
    val instalments: List<AssociationRevisionInstalmentResponse>,
)

/** UC-ASO-069, UC-ASO-070: a payment. `entryId` is S6's and is not in it. */
internal data class AssociationPaymentResponse(
    val id: UUID,
    @field:Schema(description = "`CB-YYYY-NNNNNN`")
    val number: String,
    val loanId: UUID,
    @field:Schema(description = "`PR-YYYY-NNNNNN`")
    val loanNumber: String,
    @field:Schema(description = "1, 2, 3 ... per loan, voided payments included")
    val seq: Int,
    @field:Schema(allowableValues = ["CUOTA", "RECUPERACION", "ABONO_CAPITAL", "LOTE"])
    val kind: String,
    val lotId: UUID?,
    val exceptionId: UUID?,
    val paidOn: LocalDate,
    val reference: String,
    @field:Schema(description = "The instalment taken; null for a recovery and an extra payment")
    val instalment: Int?,
    @field:Schema(description = "Cents: the instalment's amount, the arrears of a recovery, 0 for an extra payment")
    val planned: Long,
    val requested: Long,
    val amount: Long,
    val interest: Long,
    val capital: Long,
    @field:Schema(
        description =
            "The operator's text of an instalment below the planned amount; null for a recovery, an extra payment and an exact instalment",
    )
    val reason: String?,
    val lines: List<AssociationPaymentLineResponse>,
    val standing: AssociationPaymentStandingResponse,
    @field:Schema(allowableValues = ["REGISTRADO", "ANULADO"])
    val status: String,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: UUID?,
    val createdAt: Instant,
    val createdBy: UUID,
    @field:Schema(description = "The payment's version: the `If-Match` of its void")
    val version: Long,
    val loan: AssociationPaymentLoanResponse,
    @field:Schema(description = "Only an extra payment that paid the plan down")
    val revision: AssociationPaymentRevisionResponse?,
)

/** The body of UC-ASO-071. */
internal data class AssociationExceptionRequest(
    @field:Schema(description = "Cents, 0 up to less than the planned instalment: 0 is a suspension")
    val amount: Long,
    @field:Schema(allowableValues = ["EMERGENCIA_FAMILIAR", "SUSPENSION_O_ACCIDENTE", "FALLECIMIENTO_FAMILIAR", "OTRA"])
    val reason: String,
    @field:Schema(description = "1 to 90 characters, one line: the member's written request; unique in the company")
    val reference: String,
)

/** The body of UC-ASO-072. */
internal data class AssociationExceptionDecisionRequest(
    @field:Schema(allowableValues = ["AUTORIZAR", "RECHAZAR"])
    val decision: String,
    @field:Schema(description = "1 to 120 characters, one line: the minute or note that decides it")
    val reference: String,
)

/** UC-ASO-071, UC-ASO-072, UC-ASO-073: an exception to a loan's next instalment. */
internal data class AssociationExceptionResponse(
    val id: UUID,
    @field:Schema(description = "`EX-YYYY-NNNNNN`")
    val number: String,
    val loanId: UUID,
    @field:Schema(description = "`PR-YYYY-NNNNNN`")
    val loanNumber: String,
    val memberName: String,
    val instalment: Int,
    val dueOn: LocalDate,
    @field:Schema(description = "Cents: the instalment's amount in the live plan when requested")
    val planned: Long,
    @field:Schema(description = "Cents: the amount asked, below `planned`; 0 is a suspension")
    val amount: Long,
    @field:Schema(allowableValues = ["EMERGENCIA_FAMILIAR", "SUSPENSION_O_ACCIDENTE", "FALLECIMIENTO_FAMILIAR", "OTRA"])
    val reason: String,
    val reference: String,
    @field:Schema(allowableValues = ["PENDIENTE", "AUTORIZADA", "RECHAZADA", "REVOCADA"])
    val status: String,
    @field:Schema(description = "Who decides it now, from the loan's amount and the limit in force; null once it is not pending")
    val route: String?,
    val decidedBy: UUID?,
    val decidedAt: Instant?,
    @field:Schema(allowableValues = ["APPROVE", "APPROVE_UNLIMITED"], description = "The permission the decider used")
    val decidedWith: String?,
    val decisionReference: String?,
    val revokedBy: UUID?,
    val revokedAt: Instant?,
    val revokeReason: String?,
    val createdAt: Instant,
    val createdBy: UUID,
    val version: Long,
)

/** UC-ASO-077's body. */
internal data class AssociationExceptionRevokeRequest(
    @field:Schema(description = "1 to 300 characters, one line")
    val reason: String,
)

/** UC-ASO-073's answer: the page of exceptions and its total. */
internal data class AssociationExceptionListResponse(
    val items: List<AssociationExceptionResponse>,
    val page: PageInfo,
)

/** UC-ASO-043: the loan's counters, which its live payments imply (BR-ASO-023). */
internal data class AssociationLoanStandingResponse(
    val balance: Long,
    val interestDue: Long,
    val arrears: Long,
    val paymentsApplied: Int,
    val instalmentsTaken: Int,
)

/** UC-ASO-043: one payment of the loan as its detail lists it, newest first, voided ones included. */
internal data class AssociationLoanPaymentRow(
    val id: UUID,
    @field:Schema(description = "`CB-YYYY-NNNNNN`")
    val number: String,
    @field:Schema(allowableValues = ["CUOTA", "RECUPERACION", "ABONO_CAPITAL", "LOTE"])
    val kind: String,
    val lotId: UUID?,
    val exceptionId: UUID?,
    val paidOn: LocalDate,
    val reference: String,
    val instalment: Int?,
    val planned: Long,
    val requested: Long,
    val amount: Long,
    val interest: Long,
    val capital: Long,
    val reason: String?,
    @field:Schema(allowableValues = ["REGISTRADO", "ANULADO"])
    val status: String,
    val voidedAt: Instant?,
    val voidedBy: UUID?,
    val createdBy: UUID,
    val createdAt: Instant,
    @field:Schema(description = "The payment's version: the `If-Match` of its void (UC-ASO-070)")
    val version: Long,
)

/** UC-ASO-078: one instalment of the live plan. */
internal data class AssociationRemainingInstalmentResponse(
    val number: Int,
    val dueOn: LocalDate,
    val opening: Long,
    val interest: Long,
    val capital: Long,
    val payment: Long,
    val closing: Long,
    @field:Schema(allowableValues = ["TAKEN", "OWED", "PENDING"], description = "`OWED` is taken with something unpaid")
    val status: String,
)

/** What is unpaid of one taken instalment (the arrears' parts). */
internal data class AssociationRemainingOwedResponse(
    val instalment: Int,
    val dueOn: LocalDate,
    val interest: Long,
    val capital: Long,
)

internal data class AssociationRemainingTotalsResponse(
    val interest: Long,
    val capital: Long,
    val payment: Long,
)

/** UC-ASO-078: the loan's live plan. */
internal data class AssociationRemainingPlanResponse(
    val loanId: UUID,
    @field:Schema(description = "`PR-YYYY-NNNNNN`")
    val loanNumber: String,
    @field:Schema(allowableValues = ["ORIGINAL", "REVISED"])
    val source: String,
    val revisedByPaymentId: UUID?,
    val standing: AssociationLoanStandingResponse,
    val instalments: List<AssociationRemainingInstalmentResponse>,
    val owed: List<AssociationRemainingOwedResponse>,
    val totals: AssociationRemainingTotalsResponse,
)
