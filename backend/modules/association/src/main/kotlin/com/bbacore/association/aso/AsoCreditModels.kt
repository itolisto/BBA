package com.bbacore.association.aso

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.util.UUID

/** The body of UC-ASO-044: the signed request's reference and the analyst's conclusion. */
internal data class LoanReceiveRequest(
    @field:Schema(description = "1 to 40 characters, unique among the company's loans")
    val requestReference: String,
    @field:Schema(allowableValues = ["FAVORABLE", "DESFAVORABLE"])
    val analysisResult: String,
    @field:Schema(description = "1 to 1000 characters; never in the audit event nor the log")
    val analysisText: String,
)

/** The body of UC-ASO-045: the date confirmation and, both or neither, the pagaré's places. */
internal data class LoanApproveRequest(
    @field:Schema(description = "`YYYY-MM-DD`: the loan's planned disbursement date, confirmed")
    val disbursementDate: LocalDate,
    @field:Schema(description = "1 to 100 characters; with `paymentPlace`, or neither")
    val issuePlace: String?,
    @field:Schema(description = "1 to 100 characters; with `issuePlace`, or neither")
    val paymentPlace: String?,
)

/** The body of UC-ASO-046. */
internal data class LoanRejectRequest(
    @field:Schema(description = "1 to 500 characters; kept in the round's step only")
    val reason: String,
)

/** One credit waiting for a decision (UC-ASO-055), as the caller sees it. */
internal data class CreditApprovalItem(
    @field:Schema(allowableValues = ["CREDIT"], description = "Stages S5 and later add `RELEASE` and `EXCEPTION` rows")
    val kind: String,
    val loanId: UUID,
    val folio: String,
    val memberNumber: String,
    val memberName: String,
    @field:Schema(allowableValues = ["FINANCIAMIENTO", "EXTRAFINANCIAMIENTO", "BONO14", "AGUINALDO"])
    val product: String,
    @field:Schema(description = "Cents")
    val amount: Long,
    @field:Schema(allowableValues = ["GERENCIA", "JUNTA"], description = "From the limit in force now (BR-ASO-016)")
    val route: String,
    val analystId: UUID?,
    val analystName: String?,
    @field:Schema(description = "The day the signed request was received, in the company's time zone")
    val openedAt: LocalDate,
    @field:Schema(description = "The loan's version, for `If-Match`")
    val version: Long,
    @field:Schema(
        allowableValues = ["SUBMITTER", "EDITOR"],
        description = "Why the engine would refuse the caller (the analyst, the request's creator); null when it would not",
    )
    val barredAs: String?,
    @field:Schema(description = "True when the caller holds the route's permission and the engine does not bar them")
    val mayDecide: Boolean,
)

/** UC-ASO-055's answer. */
internal data class CreditApprovalListResponse(
    val items: List<CreditApprovalItem>,
    val page: PageInfo,
)
