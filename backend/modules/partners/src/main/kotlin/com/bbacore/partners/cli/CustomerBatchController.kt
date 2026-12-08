package com.bbacore.partners.cli

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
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
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-CLI-010..012 and UC-CLI-016..018: the associates' roster batch (BR-CLI-014), one use case per operation. */
@RestController
@RequestMapping("/api/v1/customer-batches")
@Tag(name = "CLI")
internal class CustomerBatchController(
    private val batches: CustomerBatchService,
    private val reader: CustomerBodyReader,
    private val idempotency: Idempotency,
) {
    // UC-CLI-011: offset paging, sortable by createdAt only (default descending, then the id); no filter.
    private val listSpec = ListSpec(sortable = setOf(CREATED_AT), defaultSort = listOf(SortKey(CREATED_AT, descending = true)))

    @RequiresPermission(CliPermissions.CUSTOMER_READ)
    @GetMapping
    @Operation(operationId = "listCustomerBatches", summary = "UC-CLI-011: List the roster batches")
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`createdAt`, with `-` for descending (the default)",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<CustomerBatchResponse> = batches.list(listSpec.parse(request.parameterMap))

    @RequiresPermission(CliPermissions.CUSTOMER_READ)
    @GetMapping("/{id}")
    @Operation(
        operationId = "getCustomerBatch",
        summary = "UC-CLI-016: See a roster batch and its members",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The batch with its members; the ETag is its read token",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = CustomerBatchResponse::class))],
            ),
        ],
    )
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<CustomerBatchResponse> {
        val (batch, token) = batches.get(uuid(id))
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(token)).body(batch)
    }

    @RequiresPermission(CliPermissions.CUSTOMER_CREATE)
    @PostMapping
    @Operation(
        operationId = "createCustomerBatch",
        summary = "UC-CLI-010: Load a roster batch",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The batch, its members waiting for review",
                headers = [Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = CustomerBatchResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CustomerBatchRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val (label, rows) = read(body)
        return idempotency
            .run(key, "POST", "/api/v1/customer-batches", body, session.userId) {
                val created = batches.create(label, rows, session)
                Created(201, mapOf(HttpHeaders.LOCATION to "/api/v1/customer-batches/${created.id}"), created)
            }.toResponseEntity()
    }

    @RequiresPermission(CliPermissions.CUSTOMER_REVIEW)
    @PostMapping("/{id}/validate")
    @Operation(operationId = "validateCustomerBatch", summary = "UC-CLI-012: Validate a roster batch")
    fun validate(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = TOKEN_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BatchDecisionResponse> = answer(batches.decide(uuid(id), BatchStep.VALIDATION, null, IfMatch.parse(ifMatch), session))

    @RequiresPermission(CliPermissions.CUSTOMER_APPROVE)
    @PostMapping("/{id}/approve")
    @Operation(operationId = "approveCustomerBatch", summary = "UC-CLI-017: Approve a roster batch")
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = TOKEN_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BatchDecisionResponse> = answer(batches.decide(uuid(id), BatchStep.APPROVAL, null, IfMatch.parse(ifMatch), session))

    // UC-CLI-018: the permission depends on the step the body names, so the service checks it.
    @AuthenticatedOnly
    @PostMapping("/{id}/reject")
    @Operation(operationId = "rejectCustomerBatch", summary = "UC-CLI-018: Reject a roster batch at a step")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BatchRejectRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = TOKEN_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BatchDecisionResponse> {
        val batchId = uuid(id)
        val token = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, STEP, REASON)
        val stepText = fields.string(STEP, required = true, maxLength = MAX_STEP)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        val step = BatchStep.entries.firstOrNull { it.name == stepText }
        val extra =
            if (stepText != null && step == null) {
                listOf(FieldError(STEP, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to BatchStep.entries.map { it.name })))
            } else {
                emptyList()
            }
        reader.refuse(fields, extra) // E6
        return answer(batches.decide(batchId, checkNotNull(step), checkNotNull(reason), token, session))
    }

    /** UC-CLI-010 E2: the label and the rows, each read as UC-CLI-003's body restricted to the row's fields. */
    private fun read(body: JsonNode?): Pair<String, List<CustomerValues>> {
        val fields = JsonBody.of(body, SOURCE_LABEL, ROWS)
        val label = fields.string(SOURCE_LABEL, required = true, maxLength = MAX_LABEL, trim = true, singleLine = true)
        val extra = mutableListOf<FieldError>()
        val rowBodies = fields.objects(ROWS, CustomerBatchService.MAX_ROWS, *ROW_FIELDS.map { it.json }.toTypedArray())
        val rowNodes =
            body
                ?.get(ROWS)
                ?.takeIf { it.isArray }
                ?.toList()
                .orEmpty()
        if (rowBodies != null && rowNodes.isEmpty()) extra += FieldError(ROWS, FieldErrorCode.TOO_SHORT, mapOf("min" to 1))
        val rows =
            if (rowBodies == null || rowBodies.size != rowNodes.size) {
                emptyList()
            } else {
                rowBodies.mapIndexed { index, row ->
                    val prefix = CustomerBatchService.rowPrefix(index)
                    val read = reader.fields(row, rowNodes[index], create = true, ROW_FIELDS, extra, prefix).toMutableMap()
                    read[CustomerField.SEGMENT] = SOCIO
                    read[CustomerField.CUSTOMER_TYPE] = PERSON
                    // BR-CLI-014: credit on only with a limit or days; the service then refuses one without the other (BR-CLI-003).
                    read[CustomerField.CREDIT_ENABLED] =
                        ((read[CustomerField.CREDIT_LIMIT] as Long?) ?: 0L) > 0 ||
                        ((read[CustomerField.CREDIT_DAYS] as Long?) ?: 0L) > 0
                    read
                }
            }
        reader.refuse(fields, extra)
        return checkNotNull(label) to rows
    }

    private fun answer(result: Pair<BatchDecisionResponse, Long>): ResponseEntity<BatchDecisionResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(result.second)).body(result.first)

    /** A path id that is not a UUID is a batch that does not exist (UC-CLI-016 E2). */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val CREATED_AT = "createdAt"
        const val SOURCE_LABEL = "sourceLabel"
        const val ROWS = "rows"
        const val STEP = "step"
        const val REASON = "reason"
        const val SOCIO = "SOCIO"
        const val PERSON = "PERSONA"
        const val MAX_LABEL = 120
        const val MAX_REASON = 500
        const val MAX_STEP = 20
        const val TOKEN_TEXT = "The batch's read token (UC-CLI-016's ETag), quoted"

        /** BR-CLI-014: a row's fields; the segment, the type and the credit switch are the batch's own. */
        val ROW_FIELDS =
            listOf(
                CustomerField.EMPLOYEE_CODE,
                CustomerField.LEGAL_NAME,
                CustomerField.ID_KIND,
                CustomerField.NIT,
                CustomerField.FISCAL_VERIFIED,
                CustomerField.CREDIT_LIMIT,
                CustomerField.CREDIT_DAYS,
                CustomerField.EMAIL,
                CustomerField.PHONE,
            )
    }
}
