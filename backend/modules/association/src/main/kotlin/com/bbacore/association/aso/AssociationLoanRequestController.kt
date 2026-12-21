package com.bbacore.association.aso

import com.bbacore.association.loan.LoanProduct
import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.xlsx.XlsxWriter
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-ASO-040, 041, 042, 043, 047, 048, 057 and 058: a loan request's quote side and its reads. */
@RestController
@RequestMapping("/api/v1/association/loans")
@Tag(name = "ASO")
internal class AssociationLoanRequestController(
    private val requests: AssociationLoanRequestService,
    private val reads: AssociationLoanReadService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("folio", "status", "product", "amount", "disbursedOn", "memberName", "createdAt"),
            defaultSort = listOf(SortKey("folio", true)),
            filters = setOf(MEMBER_ID, STATUS, PRODUCT),
        )

    @RequiresPermission(AsoPermissions.LOAN_CREATE)
    @PostMapping
    @Operation(
        operationId = "createAssociationLoanQuote",
        summary = "UC-ASO-040: Save a quote for an active member",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The quote, numbered `SC-YYYY-NNNNNN`",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = AssociationLoanResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = LoanQuoteRequest::class))])
    fun quote(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val (values, extra) =
            LoanBodies.read(body, listOf("memberId", "purpose")) { fields, _ ->
                fields.uuid("memberId") to
                    fields.string("purpose", required = true, maxLength = MAX_PURPOSE, trim = true, singleLine = true)
            }
        val memberId = checkNotNull(extra.first)
        val purpose = checkNotNull(extra.second)
        return idempotency
            .run(key, "POST", BASE, body, session.userId) {
                val loan = requests.quote(memberId, values, purpose, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$BASE/${loan.id}", HttpHeaders.ETAG to IfMatch.etag(loan.version)),
                    loan,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(AsoPermissions.LOAN_CREATE)
    @PatchMapping("/{id}")
    @Operation(operationId = "updateAssociationLoanQuote", summary = "UC-ASO-041: Change a quote")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = LoanQuotePatchRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationLoanResponse> {
        val loanId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        // The patch's shape (a field the quote does not take, `memberId` among them; an empty patch); its terms are read merged with the stored ones.
        val fields = JsonBody.of(body, *(LoanBodies.TERM_FIELDS + "purpose").toTypedArray())
        val extra = mutableListOf<FieldError>()
        if (checkNotNull(body).isEmpty) extra += FieldError("body", FieldErrorCode.REQUIRED)
        AsoHttp.refuse(fields, extra)
        return answer(requests.update(loanId, version, checkNotNull(body), session))
    }

    @RequiresPermission(AsoPermissions.LOAN_CREATE)
    @PostMapping("/{id}/discard")
    @Operation(operationId = "discardAssociationLoanQuote", summary = "UC-ASO-058: Discard a quote")
    fun discard(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationLoanResponse> = answer(requests.discard(AsoHttp.uuid(id), IfMatch.parse(ifMatch), session))

    @RequiresPermission(AsoPermissions.LOAN_CREATE)
    @PostMapping("/{id}/promissory-note")
    @Operation(operationId = "issueAssociationLoanPromissoryNote", summary = "UC-ASO-047: Issue the pagaré")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PromissoryRequest::class))])
    fun issuePromissory(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationLoanResponse> {
        val loanId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, "issuePlace", "paymentPlace")
        val issue = fields.string("issuePlace", required = true, maxLength = MAX_PLACE, trim = true, singleLine = true)
        val payment = fields.string("paymentPlace", required = true, maxLength = MAX_PLACE, trim = true, singleLine = true)
        AsoHttp.refuse(fields, emptyList())
        return answer(requests.issuePromissory(loanId, version, checkNotNull(issue), checkNotNull(payment), session))
    }

    @RequiresPermission(AsoPermissions.LOAN_READ)
    @GetMapping
    @Operation(operationId = "listAssociationLoans", summary = "UC-ASO-042: \"Solicitudes y cobros\": list loans")
    @Parameter(name = MEMBER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(allowableValues = ["COTIZACION", "EN_APROBACION", "APROBADO", "RECHAZADO", "DESCARTADO"])),
    )
    @Parameter(
        name = PRODUCT,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(allowableValues = ["FINANCIAMIENTO", "EXTRAFINANCIAMIENTO", "BONO14", "AGUINALDO"])),
    )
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
        description =
            "`folio`, `status`, `product`, `amount`, `disbursedOn`, `memberName`, `createdAt`, with `-` for descending; " +
                "default `-folio`",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): AssociationLoanListResponse {
        val list = listSpec.parse(request.parameterMap)
        val members = list.filter(MEMBER_ID)
        if (members.size > 1) throw AsoHttp.invalid(MEMBER_ID)
        val member = members.singleOrNull()?.let { JsonBody.parseUuid(it) ?: throw AsoHttp.invalid(MEMBER_ID) }
        val statuses = list.filter(STATUS).also { if (it.any { value -> value !in LOAN_STATUSES }) throw AsoHttp.invalid(STATUS) }
        val products =
            list.filter(PRODUCT).also {
                if (it.any { value ->
                        LoanProduct.entries.none { p -> p.name == value }
                    }
                ) {
                    throw AsoHttp.invalid(PRODUCT)
                }
            }
        return reads.list(list, LoanFilter(member, statuses.distinct(), products.distinct()))
    }

    @RequiresPermission(AsoPermissions.LOAN_READ)
    @GetMapping("/{id}")
    @Operation(operationId = "getAssociationLoan", summary = "UC-ASO-043: Get a loan: terms, the plan, history")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        request: HttpServletRequest,
    ): ResponseEntity<AssociationLoanResponse> {
        noQuery(request)
        return answer(reads.get(AsoHttp.uuid(id)))
    }

    @RequiresPermission(AsoPermissions.LOAN_READ)
    @GetMapping("/{id}/documents/{kind}")
    @Operation(
        operationId = "getAssociationLoanDocument",
        summary = "UC-ASO-048: The data of a loan's printable document (the request, the contract or the pagaré)",
    )
    fun document(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(schema = Schema(allowableValues = ["SOLICITUD", "CONTRATO", "PAGARE"])) @PathVariable kind: String,
        request: HttpServletRequest,
    ): LoanDocumentResponse {
        noQuery(request)
        if (kind !in KINDS) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError("kind", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to KINDS))),
            )
        }
        return reads.document(AsoHttp.uuid(id), kind)
    }

    @RequiresPermission(AsoPermissions.LOAN_READ)
    @GetMapping("/{id}/plan")
    @Operation(
        operationId = "exportAssociationLoanPlan",
        summary = "UC-ASO-057: Export a loan's plan as XLSX (no PDF on the server)",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The plan as a workbook, sheet PLAN",
                content = [Content(mediaType = XlsxWriter.MEDIA_TYPE, schema = Schema(type = "string", format = "binary"))],
            ),
        ],
    )
    @Parameter(name = FORMAT, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "string", allowableValues = ["xlsx"]))
    fun plan(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val parameters = request.parameterMap
        parameters.keys
            .filter { it != FORMAT }
            .minOrNull()
            ?.let { throw AsoHttp.invalid(it) }
        if (parameters[FORMAT]?.singleOrNull() != XLSX) throw AsoHttp.invalid(FORMAT)
        val file = reads.planFile(AsoHttp.uuid(id), session)
        return ResponseEntity
            .ok()
            .contentType(MediaType.parseMediaType(XlsxWriter.MEDIA_TYPE))
            .header(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition
                    .attachment()
                    .filename(file.name)
                    .build()
                    .toString(),
            ).body(file.bytes)
    }

    private fun answer(loan: AssociationLoanResponse): ResponseEntity<AssociationLoanResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(loan.version)).body(loan)

    private fun noQuery(request: HttpServletRequest) {
        request.parameterMap.keys
            .minOrNull()
            ?.let { throw AsoHttp.invalid(it) }
    }

    private companion object {
        const val BASE = "/api/v1/association/loans"
        const val MEMBER_ID = "memberId"
        const val STATUS = "status"
        const val PRODUCT = "product"
        const val FORMAT = "format"
        const val XLSX = "xlsx"
        const val MAX_PURPOSE = 200
        const val MAX_PLACE = 100
        val KINDS = listOf("SOLICITUD", "CONTRATO", "PAGARE")
    }
}
