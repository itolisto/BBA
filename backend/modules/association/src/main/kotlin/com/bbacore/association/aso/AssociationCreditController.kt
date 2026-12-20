package com.bbacore.association.aso

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-ASO-044 (the reception and its analysis), UC-ASO-045 (the approval), UC-ASO-046 (the rejection) and UC-ASO-055 (the credits a
 * caller may decide and the releases to sign). The two decisions and the list are `@AuthenticatedOnly`: the route's permission depends
 * on the loan's amount against the limit in force, so the service decides it, after the controller has refused a caller holding neither
 * credit code (the list: none of the five deciding codes).
 */
@RestController
@RequestMapping("/api/v1/association")
@Tag(name = "ASO")
internal class AssociationCreditController(
    private val credits: AssociationCreditService,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("openedAt", "folio", "amount"),
            defaultSort = listOf(SortKey("openedAt", false)),
            filters = setOf(KIND, MAY_DECIDE),
        )

    @RequiresPermission(AsoPermissions.LOAN_ANALYZE)
    @PostMapping("/loans/{id}/receive")
    @Operation(operationId = "receiveAssociationLoanRequest", summary = "UC-ASO-044: Receive the signed request and record the analysis")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = LoanReceiveRequest::class))])
    fun receive(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationLoanResponse> {
        val loanId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, "requestReference", "analysisResult", "analysisText")
        val extra = mutableListOf<FieldError>()
        val reference = fields.string("requestReference", required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true)
        val result = fields.string("analysisResult", required = true, maxLength = MAX_CODE)
        if (result != null &&
            result !in RESULTS
        ) {
            extra += FieldError("analysisResult", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to RESULTS))
        }
        val text = fields.string("analysisText", required = true, maxLength = MAX_ANALYSIS, trim = true)
        AsoHttp.refuse(fields, extra)
        return answer(credits.receive(loanId, version, checkNotNull(reference), checkNotNull(result), checkNotNull(text), session))
    }

    @AuthenticatedOnly
    @PostMapping("/loans/{id}/approve")
    @Operation(operationId = "approveAssociationLoanCredit", summary = "UC-ASO-045: Approve the credit")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = LoanApproveRequest::class))])
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationLoanResponse> {
        credits.requireDecider(session)
        val loanId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, "disbursementDate", "issuePlace", "paymentPlace")
        val extra = mutableListOf<FieldError>()
        val date = fields.date("disbursementDate")
        // A place sent as an empty text is an error, not an absent one; one place alone is refused, so both or neither.
        val issue = place(fields, body, "issuePlace")
        val payment = place(fields, body, "paymentPlace")
        if (issue != null && payment == null && !given(body, "paymentPlace")) extra += FieldError("paymentPlace", FieldErrorCode.REQUIRED)
        if (payment != null && issue == null && !given(body, "issuePlace")) extra += FieldError("issuePlace", FieldErrorCode.REQUIRED)
        AsoHttp.refuse(fields, extra)
        val places = if (issue != null && payment != null) issue to payment else null
        return answer(credits.approve(loanId, version, checkNotNull(date), places, session))
    }

    @AuthenticatedOnly
    @PostMapping("/loans/{id}/reject")
    @Operation(operationId = "rejectAssociationLoanCredit", summary = "UC-ASO-046: Reject the credit")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = LoanRejectRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationLoanResponse> {
        credits.requireDecider(session)
        val loanId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, "reason")
        val reason = fields.string("reason", required = true, maxLength = MAX_REASON, trim = true)
        AsoHttp.refuse(fields, emptyList())
        return answer(credits.reject(loanId, version, checkNotNull(reason), session))
    }

    @AuthenticatedOnly
    @GetMapping("/approvals")
    @Operation(
        operationId = "listAssociationCreditApprovals",
        summary = "UC-ASO-055: \"Autorizaciones de crédito\": the credits the caller may decide and the releases to sign",
    )
    @Parameter(name = KIND, `in` = ParameterIn.QUERY, schema = Schema(type = "string", allowableValues = ["CREDIT", "RELEASE"]))
    @Parameter(name = MAY_DECIDE, `in` = ParameterIn.QUERY, schema = Schema(type = "boolean"))
    @Parameter(
        name = "page",
        `in` = ParameterIn.QUERY,
        description = "1-based",
        schema = Schema(type = "integer", minimum = "1", defaultValue = "1"),
    )
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`openedAt`, `folio`, `amount`, with `-` for descending; default `openedAt`, then the loan's id",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): CreditApprovalListResponse {
        credits.requireViewer(session)
        val list = listSpec.parse(request.parameterMap)
        val kinds = list.filter(KIND)
        if (kinds.size > 1 || kinds.any { it !in KINDS }) throw AsoHttp.invalid(KIND)
        val flags = list.filter(MAY_DECIDE)
        if (flags.size > 1 || flags.any { it != "true" && it != "false" }) throw AsoHttp.invalid(MAY_DECIDE)
        return credits.openCredits(list, kinds.singleOrNull(), flags.singleOrNull()?.toBoolean(), session)
    }

    /** A place: 1 to 100 characters when sent (an empty one is `REQUIRED`), null when absent or `null`. */
    private fun place(
        fields: JsonBody,
        body: JsonNode?,
        name: String,
    ): String? = fields.string(name, required = given(body, name), maxLength = MAX_PLACE, trim = true, singleLine = true)

    private fun given(
        body: JsonNode?,
        name: String,
    ): Boolean = body != null && body.has(name) && !body.get(name).isNull

    private fun answer(loan: AssociationLoanResponse): ResponseEntity<AssociationLoanResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(loan.version)).body(loan)

    private companion object {
        const val KIND = "kind"
        val KINDS = setOf("CREDIT", "RELEASE")
        const val MAY_DECIDE = "mayDecide"
        const val MAX_REFERENCE = 40
        const val MAX_ANALYSIS = 1000
        const val MAX_REASON = 500
        const val MAX_PLACE = 100
        const val MAX_CODE = 40
        val RESULTS = listOf("FAVORABLE", "DESFAVORABLE")
    }
}
