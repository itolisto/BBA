package com.bbacore.association.aso

import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.JsonNodeFactory
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-ASO-059 (ask to upload the signed pagaré), UC-ASO-049 (file it), UC-ASO-050 (sign the release) and UC-ASO-051 (reject it). The two
 * signer endpoints are `@AuthenticatedOnly`: the access annotation takes one code and the caller needs any of three seat codes, so the
 * service decides which seat they sign as; the controller refuses a caller holding none before reading anything.
 */
@RestController
@RequestMapping("/api/v1/association/loans")
@Tag(name = "ASO")
internal class AssociationReleaseController(
    private val releases: AssociationReleaseService,
) {
    @RequiresPermission(AsoPermissions.LOAN_CREATE)
    @PostMapping("/{id}/promissory-note/upload")
    @Operation(
        operationId = "askAssociationLoanPromissoryUpload",
        summary = "UC-ASO-059: Ask to upload the signed pagaré",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The upload id and a presigned PUT for the part `pagare`",
                content = [Content(schema = Schema(implementation = PromissoryUploadResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PromissoryUploadRequest::class))])
    fun askUpload(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PromissoryUploadResponse> {
        val loanId = AsoHttp.uuid(id)
        val fields = JsonBody.of(body, CONTENT_TYPE, SIZE)
        val type = fields.string(CONTENT_TYPE, required = true, maxLength = MAX_CONTENT_TYPE, singleLine = true)
        val size = fields.integer(SIZE, min = 1, max = Long.MAX_VALUE)
        AsoHttp.refuse(fields, emptyList())
        return ResponseEntity.status(HttpStatus.CREATED).body(releases.askUpload(loanId, checkNotNull(type), checkNotNull(size), session))
    }

    @RequiresPermission(AsoPermissions.LOAN_CREATE)
    @PostMapping("/{id}/promissory-note/confirm")
    @Operation(operationId = "confirmAssociationLoanPromissoryNote", summary = "UC-ASO-049: File the signed pagaré; the release opens")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PromissoryConfirmRequest::class))])
    fun confirm(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationLoanResponse> {
        val loanId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, UPLOAD_ID, SIGNED_ON, REFERENCE)
        val upload = fields.uuid(UPLOAD_ID)
        val signedOn = fields.date(SIGNED_ON)
        val reference = fields.string(REFERENCE, required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true)
        AsoHttp.refuse(fields, emptyList())
        return answer(
            releases.confirm(loanId, version, checkNotNull(upload), checkNotNull(signedOn), checkNotNull(reference), session),
        )
    }

    @AuthenticatedOnly
    @PostMapping("/{id}/release/sign")
    @Operation(operationId = "signAssociationLoanRelease", summary = "UC-ASO-050: Sign the release for one's seat")
    @OpenApiBody(required = false, content = [Content(schema = Schema(implementation = ReleaseSignRequest::class))])
    fun sign(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationLoanResponse> {
        releases.requireSeatHolder(session)
        val loanId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        // The body is optional: no body is an empty one.
        val node = body ?: JsonNodeFactory.instance.objectNode()
        val fields = JsonBody.of(node, SEAT, ACT_REFERENCE)
        val extra = mutableListOf<FieldError>()
        // A field sent as an empty text is an error, not an absent one.
        val seat = fields.string(SEAT, required = given(node, SEAT), maxLength = MAX_CODE)
        if (seat != null && AssociationReleaseService.RELEASE_SEATS.none { it.first == seat }) {
            extra +=
                FieldError(
                    SEAT,
                    FieldErrorCode.NOT_ALLOWED_VALUE,
                    mapOf(
                        "allowed" to AssociationReleaseService.RELEASE_SEATS.map { it.first },
                    ),
                )
        }
        val act = fields.string(ACT_REFERENCE, required = given(node, ACT_REFERENCE), maxLength = MAX_ACT, trim = true, singleLine = true)
        AsoHttp.refuse(fields, extra)
        return answer(releases.sign(loanId, version, seat, act, session))
    }

    @AuthenticatedOnly
    @PostMapping("/{id}/release/reject")
    @Operation(operationId = "rejectAssociationLoanRelease", summary = "UC-ASO-051: Reject the release, with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ReleaseRejectRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationLoanResponse> {
        releases.requireSeatHolder(session)
        val loanId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        AsoHttp.refuse(fields, emptyList())
        return answer(releases.reject(loanId, version, checkNotNull(reason), session))
    }

    private fun given(
        body: JsonNode,
        name: String,
    ): Boolean = body.has(name) && !body.get(name).isNull

    private fun answer(loan: AssociationLoanResponse): ResponseEntity<AssociationLoanResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(loan.version)).body(loan)

    private companion object {
        const val CONTENT_TYPE = "contentType"
        const val SIZE = "size"
        const val UPLOAD_ID = "uploadId"
        const val SIGNED_ON = "signedOn"
        const val REFERENCE = "contractSignedReference"
        const val SEAT = "seat"
        const val ACT_REFERENCE = "actReference"
        const val REASON = "reason"
        const val MAX_CONTENT_TYPE = 100
        const val MAX_REFERENCE = 40
        const val MAX_CODE = 40
        const val MAX_ACT = 100
        const val MAX_REASON = 500
    }
}
