package com.bbacore.association.aso

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** The body of UC-ASO-053 as the OpenAPI document shows it. */
internal data class DisbursementRequest(
    val loanId: UUID,
    @field:Schema(allowableValues = ["CHEQUE", "ACH", "ELECTRONICO"])
    val method: String,
    val bankAccountId: UUID,
    @field:Schema(description = "A cheque's 1 to 20 digits; a transfer's 3 to 40 characters (BR-PAY-016)")
    val reference: String,
    @field:Schema(description = "Cents: the order's approved amount")
    val amount: Long,
    @field:Schema(description = "`YYYY-MM-DD`: the order's planned date")
    val disbursedOn: LocalDate,
    @field:Schema(description = "Another active posting account of the company than the product's `LOAN_*` default")
    val receivableAccountId: UUID?,
)

/** The body of UC-ASO-054. */
internal data class DisbursementVoidRequest(
    @field:Schema(description = "1 to 200 characters; kept in the disbursement's row and its entry's void only")
    val reason: String,
)

/** UC-ASO-053, UC-ASO-054: a disbursement. The account number is never in it. */
internal data class DisbursementResponse(
    val id: UUID,
    @field:Schema(description = "`DS-YYYY-NNNNNN`")
    val number: String,
    val loanId: UUID,
    @field:Schema(description = "`SD-YYYY-NNNNNN`")
    val orderNumber: String,
    @field:Schema(description = "`PR-YYYY-NNNNNN`")
    val loanNumber: String,
    val memberId: UUID,
    val memberNumber: String,
    val memberName: String,
    @field:Schema(allowableValues = ["CHEQUE", "ACH", "ELECTRONICO"])
    val method: String,
    val bankAccountId: UUID,
    val reference: String,
    val disbursedOn: LocalDate,
    @field:Schema(description = "Cents")
    val amount: Long,
    val receivableAccountId: UUID,
    val entryId: UUID,
    @field:Schema(allowableValues = ["REGISTRADO", "ANULADO"])
    val status: String,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: UUID?,
    val createdBy: UUID,
    val createdAt: Instant,
    val version: Long,
    @field:Schema(description = "The loan's status after the change: `VIGENTE` after a disbursement, `AUTORIZADO` after its void")
    val loanStatus: String,
    val loanVersion: Long,
)

/**
 * The payee of an order as it stands now (UC-ASO-052, UC-ASO-056): the member's bank details. [accountNumber] is whole for a holder of
 * `association_member.bank_read` and masked (`****` and at most its last four characters) for the others (BR-ASO-004).
 */
internal data class OrderPayee(
    val bankName: String,
    val accountType: String,
    val accountNumber: String,
    @field:Schema(description = "The member's bank verification as it stands now")
    val verified: Boolean,
    @field:Schema(description = "True when the current bank details are no longer the ones frozen at the release: a transfer is refused")
    val changedSinceOrder: Boolean,
)

/** One row of UC-ASO-052: an order waiting. The order's fingerprint is never in it. */
internal data class DisbursementOrder(
    val loanId: UUID,
    @field:Schema(description = "`SD-YYYY-NNNNNN`")
    val orderNumber: String,
    @field:Schema(description = "`PR-YYYY-NNNNNN`")
    val loanNumber: String,
    @field:Schema(description = "`SC-YYYY-NNNNNN`")
    val folio: String,
    val memberId: UUID,
    val memberNumber: String,
    val memberName: String,
    @field:Schema(description = "The member is `ACTIVO` now")
    val memberActive: Boolean,
    @field:Schema(allowableValues = ["FINANCIAMIENTO", "EXTRAFINANCIAMIENTO", "BONO14", "AGUINALDO"])
    val product: String,
    @field:Schema(description = "Cents: the approved amount")
    val amount: Long,
    @field:Schema(description = "The planned date")
    val disbursedOn: LocalDate,
    @field:Schema(description = "The release's second signature's time")
    val releasedAt: Instant,
    @field:Schema(description = "Null when the member has no bank details: only a cheque can pay the order")
    val payee: OrderPayee?,
    @field:Schema(description = "The loan's version")
    val version: Long,
)

/** UC-ASO-052's answer: the page of orders and its total. */
internal data class DisbursementOrderListResponse(
    val items: List<DisbursementOrder>,
    val page: PageInfo,
)

/** The live disbursement of a `VIGENTE` loan in UC-ASO-056. */
internal data class OrderDisbursement(
    val number: String,
    @field:Schema(allowableValues = ["CHEQUE", "ACH", "ELECTRONICO"])
    val method: String,
    val disbursedOn: LocalDate,
    @field:Schema(allowableValues = ["REGISTRADO"])
    val status: String,
)

/** UC-ASO-056: the data of a disbursement order's printable document, never its wording or a PDF (ADR-0024). */
internal data class DisbursementDocumentResponse(
    val loanId: UUID,
    val folio: String,
    @field:Schema(allowableValues = ["AUTORIZADO", "VIGENTE"])
    val status: String,
    val orderNumber: String,
    val loanNumber: String,
    val contractNumber: String?,
    val releasedAt: Instant,
    @field:Schema(description = "The company's name as the books hold it")
    val association: String,
    val member: MemberNameRef,
    val product: String,
    val amount: Long,
    val rateBps: Int,
    val termMonths: Int?,
    @field:Schema(description = "The planned date")
    val disbursedOn: LocalDate,
    val purpose: String,
    @field:Schema(
        description = "What the order allows now: `CHEQUE` always; `ACH`, `ELECTRONICO` while the details are verified and unchanged",
    )
    val methods: List<String>,
    val payee: OrderPayee?,
    val signatures: List<ReleaseSignatureResponse>,
    @field:Schema(description = "Lowercase hexadecimal SHA-256 of the canonical approved terms; the one of UC-ASO-048's documents")
    val termsHash: String,
    @field:Schema(description = "Null while the order waits; the live disbursement once the loan is `VIGENTE`")
    val disbursement: OrderDisbursement?,
    @field:Schema(allowableValues = ["TEST_MODEL_PENDING_LEGAL_REVIEW"])
    val notice: String,
)
