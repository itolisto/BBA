package com.bbacore.reporting.rep

import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.reporting.fin.RepPermissions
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
import java.time.Clock
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-REP-031..039: the budget's segments and their line managers (BR-REP-030..032). A segment is read by a holder of `budget.read` or
 * `budget_segment.prepare` (the latter only the segments of their own lines), prepared by a holder of `budget_segment.prepare` or
 * `budget.prepare`, and approved or rejected by a holder of `budget.approve` who is none of its editors.
 */
@RestController
@Tag(name = "REP")
internal class BudgetSegmentController(
    private val segments: BudgetSegmentService,
    private val managers: BudgetLineManagerService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // ---- UC-REP-031 ----------------------------------------------------------------------------------------------------------------

    @RequiresPermission(RepPermissions.BUDGET_READ)
    @GetMapping(MANAGERS)
    @Operation(operationId = "listBudgetLineManagers", summary = "UC-REP-047: The business lines and their budget managers")
    fun listManagers(): BudgetLineManagersResponse = managers.list()

    @RequiresPermission(RepPermissions.BUDGET_CONFIGURE)
    @PutMapping(MANAGERS)
    @Operation(operationId = "setBudgetLineManagers", summary = "UC-REP-031: Assign and remove the managers of a business line")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BudgetLineManagersRequest::class))])
    fun setManagers(
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): BudgetLineManagerResponse {
        val fields = JsonBody.of(body, BUSINESS_LINE_ID, USER_IDS)
        val line = fields.uuid(BUSINESS_LINE_ID)
        val raw = body?.get(USER_IDS)
        val errors = mutableListOf<FieldError>()
        val users = mutableListOf<UUID>()
        if (raw == null || raw.isNull) {
            errors += FieldError(USER_IDS, FieldErrorCode.REQUIRED)
        } else if (!raw.isArray) {
            errors += FieldError(USER_IDS, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "array"))
        } else if (raw.size() > MAX_MANAGERS) {
            errors += FieldError(USER_IDS, FieldErrorCode.TOO_LONG, mapOf("max" to MAX_MANAGERS))
        } else {
            raw.forEachIndexed { index, item ->
                val parsed = if (item.isString) JsonBody.parseUuid(item.stringValue()) else null
                if (parsed ==
                    null
                ) {
                    errors += FieldError("$USER_IDS[$index]", FieldErrorCode.INVALID_FORMAT, mapOf("format" to "uuid"))
                } else {
                    users +=
                        parsed
                }
            }
        }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + errors)
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return managers.replace(checkNotNull(line), users, session)
    }

    // ---- UC-REP-032, UC-REP-033 ----------------------------------------------------------------------------------------------------

    @AuthenticatedOnly
    @GetMapping(PATH)
    @Operation(operationId = "listBudgetSegments", summary = "UC-REP-032: A year's budget segments, by status")
    @Parameter(
        name = YEAR,
        `in` = ParameterIn.QUERY,
        description = "The fiscal year; the current one when absent",
        schema = Schema(type = "integer"),
    )
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "BORRADOR, EN_APROBACION, APROBADA or DESCARTADA",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): BudgetSegmentListResponse {
        mayRead(session)
        val unknown = request.parameterMap.keys - setOf(YEAR, STATUS)
        if (unknown.isNotEmpty()) throw invalid(unknown.sorted().first())
        val year =
            single(request, YEAR)?.let { text -> text.takeIf { YEAR_FORMAT.matches(it) }?.toInt() ?: throw invalid(YEAR) }
                ?: BusinessDate.today(clock).year
        val status = single(request, STATUS)?.let { text -> SegmentStatus.entries.firstOrNull { it.name == text } ?: throw invalid(STATUS) }
        return segments.list(year, status, session)
    }

    @AuthenticatedOnly
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getBudgetSegment", summary = "UC-REP-033: See a budget segment")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BudgetSegmentResponse> {
        mayRead(session)
        return answer(segments.get(uuid(id), session))
    }

    // ---- UC-REP-034, UC-REP-035 ----------------------------------------------------------------------------------------------------

    @AuthenticatedOnly
    @PostMapping(PATH)
    @Operation(
        operationId = "createBudgetSegment",
        summary = "UC-REP-034: Create a budget segment (initial, or an increase or decrease)",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The segment created",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = BudgetSegmentResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CreateBudgetSegmentRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        mayPrepare(session)
        val fields = JsonBody.of(body, YEAR, KIND, SCOPE)
        val year = fields.integer(YEAR, MIN_YEAR, MAX_YEAR)
        val kind = fields.string(KIND, required = true, maxLength = MAX_KIND, pattern = KIND_FORMAT)
        val scope = fields.string(SCOPE, required = true, maxLength = MAX_SCOPE, trim = true, singleLine = true)
        fields.validate()
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val created =
                    segments.create(
                        checkNotNull(year).toInt(),
                        SegmentKind.valueOf(checkNotNull(kind)),
                        checkNotNull(scope),
                        session,
                    )
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @AuthenticatedOnly
    @PutMapping("$PATH/{id}/lines")
    @Operation(operationId = "replaceBudgetSegmentLines", summary = "UC-REP-035: Change a segment's cells")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BudgetLinesRequest::class))])
    fun replaceLines(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BudgetSegmentResponse> {
        mayPrepare(session)
        val segmentId = uuid(id)
        val sent = BudgetLineParser.parseBody(body, withGoal = false)
        val version = IfMatch.parse(ifMatch)
        return answer(segments.replaceLines(segmentId, version, sent, session))
    }

    // ---- UC-REP-036..039 -----------------------------------------------------------------------------------------------------------

    @AuthenticatedOnly
    @PostMapping("$PATH/{id}/submit")
    @Operation(operationId = "submitBudgetSegment", summary = "UC-REP-036: Send a budget segment for approval (one of its editors)")
    fun submit(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BudgetSegmentResponse> {
        mayPrepare(session)
        val segmentId = uuid(id)
        return answer(segments.submit(segmentId, IfMatch.parse(ifMatch), session))
    }

    @RequiresPermission(RepPermissions.BUDGET_APPROVE)
    @PostMapping("$PATH/{id}/approve")
    @Operation(
        operationId = "approveBudgetSegment",
        summary = "UC-REP-037: Approve a budget segment, merged into a new version in force (never by its editors)",
    )
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BudgetSegmentResponse> {
        val segmentId = uuid(id)
        return answer(segments.approve(segmentId, IfMatch.parse(ifMatch), session))
    }

    @RequiresPermission(RepPermissions.BUDGET_APPROVE)
    @PostMapping("$PATH/{id}/reject")
    @Operation(operationId = "rejectBudgetSegment", summary = "UC-REP-038: Return a budget segment to its editors with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BudgetRejectRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BudgetSegmentResponse> {
        val segmentId = uuid(id)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REJECT_REASON, trim = true, minLength = MIN_REASON)
        fields.validate()
        return answer(segments.reject(segmentId, IfMatch.parse(ifMatch), checkNotNull(reason), session))
    }

    @AuthenticatedOnly
    @PostMapping("$PATH/{id}/discard")
    @Operation(
        operationId = "discardBudgetSegment",
        summary = "UC-REP-039: Discard a budget segment draft (its creator, or a holder of budget.approve)",
    )
    fun discard(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BudgetSegmentResponse> {
        val segmentId = uuid(id)
        return answer(segments.discard(segmentId, IfMatch.parse(ifMatch), session))
    }

    // ---- shared --------------------------------------------------------------------------------------------------------------------

    private fun mayRead(session: CurrentSession) {
        if (RepPermissions.BUDGET_READ !in session.permissions && RepPermissions.BUDGET_SEGMENT_PREPARE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to RepPermissions.BUDGET_READ))
        }
    }

    private fun mayPrepare(session: CurrentSession) {
        if (RepPermissions.BUDGET_SEGMENT_PREPARE !in session.permissions && RepPermissions.BUDGET_PREPARE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to RepPermissions.BUDGET_SEGMENT_PREPARE))
        }
    }

    private fun single(
        request: HttpServletRequest,
        name: String,
    ): String? {
        val values = request.parameterMap[name] ?: return null
        if (values.size > 1) throw invalid(name)
        return values.first().also { if (JsonBody.hasControlCharacter(it)) throw invalid(name) }
    }

    private fun answer(segment: BudgetSegmentResponse): ResponseEntity<BudgetSegmentResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(segment.version)).body(segment)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/budget-segments"
        const val MANAGERS = "/api/v1/budget-line-managers"
        const val IF_MATCH_TEXT = "The version the client read, quoted: `\"1\"`"
        const val YEAR = "year"
        const val STATUS = "status"
        const val KIND = "kind"
        const val SCOPE = "scope"
        const val REASON = "reason"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val USER_IDS = "userIds"
        const val MIN_YEAR = 1L
        const val MAX_YEAR = 9999L
        const val MAX_KIND = 10
        const val MAX_SCOPE = 300
        const val MIN_REASON = 5
        const val MAX_REJECT_REASON = 500
        const val MAX_MANAGERS = 200
        val YEAR_FORMAT = Regex("^[0-9]{4}$")
        val KIND_FORMAT = Regex("^(INICIAL|AJUSTE)$")
    }
}
