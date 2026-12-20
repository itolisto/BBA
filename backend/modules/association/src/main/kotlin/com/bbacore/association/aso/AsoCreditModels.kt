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

/** One credit or one release waiting for a decision (UC-ASO-055), as the caller sees it. */
internal data class CreditApprovalItem(
    @field:Schema(allowableValues = ["CREDIT", "RELEASE"], description = "Stage S5 adds `EXCEPTION` rows")
    val kind: String,
    val loanId: UUID,
    val folio: String,
    val memberNumber: String,
    val memberName: String,
    @field:Schema(allowableValues = ["FINANCIAMIENTO", "EXTRAFINANCIAMIENTO", "BONO14", "AGUINALDO"])
    val product: String,
    @field:Schema(description = "Cents")
    val amount: Long,
    @field:Schema(allowableValues = ["GERENCIA", "JUNTA"], description = "From the limit in force now (BR-ASO-016); null for a release")
    val route: String?,
    val analystId: UUID?,
    val analystName: String?,
    @field:Schema(
        description = "The day the signed request was received (a credit) or the signed pagaré was filed (a release)",
    )
    val openedAt: LocalDate,
    @field:Schema(description = "The loan's version, for `If-Match`")
    val version: Long,
    @field:Schema(
        allowableValues = ["SUBMITTER", "EDITOR", "VALIDATOR"],
        description =
            "Why the engine would refuse the caller at the next step (the analyst, the request's creator, the credit's people, " +
                "whoever filed the pagaré, or, on a release, its first signer asking for the second signature); null when it would not",
    )
    val barredAs: String?,
    @field:Schema(
        description =
            "A credit: true when the caller holds the route's permission and the engine does not bar them. " +
                "A release: true when the engine does not bar them and they hold a seat that has not signed",
    )
    val mayDecide: Boolean,
    @field:Schema(allowableValues = ["VALIDATE", "APPROVE"], description = "A release's next signature: first or second; null for a credit")
    val nextStep: String?,
    @field:Schema(description = "A release's seats already signed, in order; empty for a credit")
    val signedSeats: List<String>,
    @field:Schema(description = "A release: the seats the caller holds that have not signed; empty for a credit")
    val seats: List<String>,
)

/** UC-ASO-055's answer. */
internal data class CreditApprovalListResponse(
    val items: List<CreditApprovalItem>,
    val page: PageInfo,
)
