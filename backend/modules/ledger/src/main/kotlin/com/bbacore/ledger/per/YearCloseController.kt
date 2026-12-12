package com.bbacore.ledger.per

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.time.BusinessDate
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
import java.time.Clock
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** The body of `POST /year-closes`, for the OpenAPI document. */
internal data class RequestYearCloseRequest(
    val year: Int,
)

/** UC-JRN-005..007, UC-PER-010..012 and UC-JRN-006: a fiscal year's closing entry (BR-JRN-020, slice 22). */
@RestController
@RequestMapping("/api/v1/year-closes")
@Tag(name = "PER")
internal class YearCloseController(
    private val closes: YearCloseService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    @RequiresPermission(PerPermissions.PERIOD_READ)
    @GetMapping
    @Operation(
        operationId = "listYearCloses",
        summary = "UC-JRN-005: A year's closings and the preview of a new one",
        description = "Needs `period.read`; the preview of a new closing is answered only to a holder of `report.read` too.",
    )
    @Parameter(
        name = YEAR,
        `in` = ParameterIn.QUERY,
        description = "Defaults to the previous year in America/Guatemala",
        schema = Schema(type = "integer"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): YearCloseListResponse {
        request.parameterMap.keys.firstOrNull { it != YEAR }?.let {
            throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to it))
        }
        val year =
            request.getParameter(YEAR)?.let { text ->
                text.toIntOrNull()?.takeIf { it in MINIMUM_YEAR..MAXIMUM_YEAR }
                    ?: throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to YEAR))
            } ?: (BusinessDate.today(clock).year - 1)
        return closes.list(year, session)
    }

    @RequiresPermission(PerPermissions.PERIOD_READ)
    @GetMapping("/{id}")
    @Operation(
        operationId = "getYearClose",
        summary = "UC-JRN-007: A year's closing with its entries",
    )
    fun get(
        @PathVariable id: UUID,
    ): ResponseEntity<YearCloseResponse> = withEtag(closes.get(id))

    @RequiresPermission(PerPermissions.YEAR_CLOSE_POST)
    @PostMapping
    @Operation(
        operationId = "requestYearClose",
        summary = "UC-PER-010: Request the closing entry of a fiscal year",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The closing, PENDIENTE",
                headers = [Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = YearCloseResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = RequestYearCloseRequest::class))])
    fun request(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, YEAR)
        val year = fields.integer(YEAR, MINIMUM_YEAR, MAXIMUM_YEAR)?.toInt()
        fields.validate() // E1
        return idempotency
            .run(key, "POST", "/api/v1/year-closes", body, session.userId) {
                val created = closes.request(checkNotNull(year), session)
                Created(201, mapOf(HttpHeaders.LOCATION to "/api/v1/year-closes/${created.id}"), created)
            }.toResponseEntity()
    }

    @RequiresPermission(PerPermissions.YEAR_CLOSE_POST)
    @PostMapping("/{id}/approve")
    @Operation(operationId = "approveYearClose", summary = "UC-PER-011: Approve a year's closing, posting its entries")
    fun approve(
        @PathVariable id: UUID,
        @Parameter(description = "The closing's version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<YearCloseResponse> = withEtag(closes.approve(id, IfMatch.parse(ifMatch), session))

    @RequiresPermission(PerPermissions.YEAR_CLOSE_POST)
    @PostMapping("/{id}/reject")
    @Operation(operationId = "rejectYearClose", summary = "UC-PER-012: Reject a year's closing, with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ReasonRequest::class))])
    fun reject(
        @PathVariable id: UUID,
        @Parameter(description = "The closing's version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<YearCloseResponse> {
        val reason = reason(body) // E1
        return withEtag(closes.reject(id, IfMatch.parse(ifMatch), reason, session))
    }

    @RequiresPermission(PerPermissions.YEAR_CLOSE_POST)
    @PostMapping("/{id}/void")
    @Operation(operationId = "voidYearClose", summary = "UC-JRN-006: Void a year's closing, with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ReasonRequest::class))])
    fun void(
        @PathVariable id: UUID,
        @Parameter(description = "The closing's version the client read, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<YearCloseResponse> {
        val reason = reason(body) // E1
        return withEtag(closes.void(id, IfMatch.parse(ifMatch), reason, session))
    }

    private fun reason(body: JsonNode?): String {
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = REASON_LENGTH, trim = true)
        fields.validate()
        return checkNotNull(reason)
    }

    private fun withEtag(close: YearCloseResponse): ResponseEntity<YearCloseResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(close.version)).body(close)

    private companion object {
        const val YEAR = "year"
        const val REASON = "reason"
        const val REASON_LENGTH = 500
        const val MINIMUM_YEAR = 2000L
        const val MAXIMUM_YEAR = 2999L
    }
}
