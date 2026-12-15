package com.bbacore.partners.cli

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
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
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-CLI-026..030: the store-credit matrix's versions (BR-CLI-019, BR-CLI-020). Read under `store_credit.read`, prepared and
 * submitted under `store_credit_matrix.prepare`, approved or rejected under `store_credit_matrix.approve`.
 */
@RestController
@Tag(name = "CLI")
internal class StoreCreditMatrixController(
    private val matrices: StoreCreditMatrixService,
    private val idempotency: Idempotency,
) {
    // UC-CLI-026: not paged (the versions are few: one deliberate act each); default `-number`, the number unique per company.
    private val listSpec =
        ListSpec(
            sortable = setOf(NUMBER),
            defaultSort = listOf(SortKey(NUMBER, descending = true)),
            filters = setOf(STATUS),
            paged = false,
        )

    @RequiresPermission(CliPermissions.STORE_CREDIT_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listStoreCreditMatrices", summary = "UC-CLI-026: The store-credit matrix's versions")
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, description = "One status", schema = Schema(implementation = MatrixStatus::class))
    @Parameter(name = "sort", `in` = ParameterIn.QUERY, description = "`number`, with `-` for descending", schema = Schema(type = "string"))
    fun list(request: HttpServletRequest): MatrixListResponse {
        val list = listSpec.parse(request.parameterMap)
        val statuses = list.filter(STATUS).map { text -> MatrixStatus.entries.firstOrNull { it.name == text } ?: throw invalid(STATUS) }
        return matrices.list(statuses.toSet(), list.sort)
    }

    @RequiresPermission(CliPermissions.STORE_CREDIT_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getStoreCreditMatrix", summary = "UC-CLI-031: See a version of the store-credit matrix")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<MatrixResponse> = answer(matrices.get(uuid(id)))

    @RequiresPermission(CliPermissions.STORE_CREDIT_MATRIX_PREPARE)
    @PostMapping(PATH)
    @Operation(
        operationId = "createStoreCreditMatrix",
        summary = "UC-CLI-027: Create a draft of the store-credit matrix (a copy of the version in force, or V270's example)",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The draft created",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = MatrixResponse::class))],
            ),
        ],
    )
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        // No body is accepted; a body with fields is refused like any unknown field.
        if (body != null && !body.isNull) JsonBody.of(body).validate()
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val created = matrices.create(session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(CliPermissions.STORE_CREDIT_MATRIX_PREPARE)
    @PutMapping("$PATH/{id}/ranges")
    @Operation(operationId = "replaceStoreCreditMatrixRanges", summary = "UC-CLI-028: Change a draft's ranges")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = MatrixRangesRequest::class))])
    fun replaceRanges(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<MatrixResponse> {
        val matrixId = uuid(id)
        val ranges = parseRanges(body)
        val version = IfMatch.parse(ifMatch)
        return answer(matrices.replaceRanges(matrixId, version, ranges, session))
    }

    @AuthenticatedOnly
    @PostMapping("$PATH/{id}/discard")
    @Operation(
        operationId = "discardStoreCreditMatrix",
        summary = "UC-CLI-032: Discard a draft (its creator with store_credit_matrix.prepare, or a holder of store_credit_matrix.approve)",
    )
    fun discard(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<MatrixResponse> {
        val matrixId = uuid(id)
        return answer(matrices.discard(matrixId, IfMatch.parse(ifMatch), session))
    }

    @RequiresPermission(CliPermissions.STORE_CREDIT_MATRIX_PREPARE)
    @PostMapping("$PATH/{id}/submit")
    @Operation(operationId = "submitStoreCreditMatrix", summary = "UC-CLI-029: Submit a draft for approval (its creator)")
    fun submit(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<MatrixResponse> {
        val matrixId = uuid(id)
        return answer(matrices.submit(matrixId, IfMatch.parse(ifMatch), session))
    }

    @RequiresPermission(CliPermissions.STORE_CREDIT_MATRIX_APPROVE)
    @PostMapping("$PATH/{id}/approve")
    @Operation(
        operationId = "approveStoreCreditMatrix",
        summary = "UC-CLI-030: Approve a version, which replaces the one in force (never by its submitter)",
    )
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<MatrixResponse> {
        val matrixId = uuid(id)
        return answer(matrices.approve(matrixId, IfMatch.parse(ifMatch), session))
    }

    @RequiresPermission(CliPermissions.STORE_CREDIT_MATRIX_APPROVE)
    @PostMapping("$PATH/{id}/reject")
    @Operation(
        operationId = "rejectStoreCreditMatrix",
        summary = "UC-CLI-033: Reject a version back to its creator with a reason (never by its submitter)",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = MatrixRejectRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<MatrixResponse> {
        val matrixId = uuid(id)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REJECT_REASON, trim = true, minLength = MIN_REASON)
        fields.validate()
        return answer(matrices.reject(matrixId, IfMatch.parse(ifMatch), checkNotNull(reason), session))
    }

    // ---- parsing ------------------------------------------------------------------------------------------------------------------

    /** UC-CLI-028: at most 30 rows (`ranges` `TOO_LONG`), each with three whole numbers; their bounds are the service's E3. */
    private fun parseRanges(body: JsonNode?): List<MatrixRangeCommand> {
        val fields = JsonBody.of(body, RANGES)
        val items = fields.objects(RANGES, MAX_RANGES, CEILING, FIRST_PURCHASE, SECOND_PURCHASE)
        val parsed =
            items?.map { item ->
                val ceiling = item.integer(CEILING, Long.MIN_VALUE, Long.MAX_VALUE)
                val first = item.integer(FIRST_PURCHASE, Long.MIN_VALUE, Long.MAX_VALUE)
                val second = item.integer(SECOND_PURCHASE, Long.MIN_VALUE, Long.MAX_VALUE)
                if (ceiling != null && first != null && second != null) MatrixRangeCommand(ceiling, first, second) else null
            }
        fields.validate()
        return checkNotNull(parsed).map { checkNotNull(it) }
    }

    private fun answer(matrix: MatrixResponse): ResponseEntity<MatrixResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(matrix.version)).body(matrix)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/store-credit-matrices"
        const val IF_MATCH_TEXT = "The version the client read, quoted: `\"1\"`"
        const val NUMBER = "number"
        const val STATUS = "status"
        const val REASON = "reason"
        const val RANGES = "ranges"
        const val CEILING = "ceiling"
        const val FIRST_PURCHASE = "firstPurchase"
        const val SECOND_PURCHASE = "secondPurchase"
        const val MAX_RANGES = 30
        const val MIN_REASON = 5

        /** A rejection's reason, 5 to 500 characters (the engine's bound, `Approvals.reject`). */
        const val MAX_REJECT_REASON = 500
    }
}
