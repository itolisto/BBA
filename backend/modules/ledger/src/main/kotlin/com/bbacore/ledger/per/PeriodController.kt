package com.bbacore.ledger.per

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListResponse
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

/** The body of `POST /fiscal-years`, for the OpenAPI document. */
internal data class OpenFiscalYearRequest(
    val year: Int,
)

/** The optional body of `POST /periods/{id}/close` (slice 13a), for the OpenAPI document. */
internal data class ClosePeriodRequest(
    val confirmWarnings: Boolean?,
)

/** The body of `POST /periods/{id}/reopen-requests` and of a rejection, for the OpenAPI document. */
internal data class ReasonRequest(
    val reason: String,
)

@RestController
@RequestMapping("/api/v1")
@Tag(name = "PER")
internal class PeriodController(
    private val periods: PeriodService,
    private val reopenings: PeriodReopenService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    @RequiresPermission(PerPermissions.PERIOD_READ)
    @GetMapping("/periods")
    @Operation(operationId = "listPeriods", summary = "UC-PER-001: List the periods of a fiscal year")
    @Parameter(
        name = YEAR,
        `in` = ParameterIn.QUERY,
        description = "Defaults to the current year in America/Guatemala",
        schema = Schema(type = "integer"),
    )
    fun list(request: HttpServletRequest): ListResponse<PeriodResponse> {
        // Paging and sorting do not exist here: the list is the fixed set of one year, so any other parameter is an error.
        request.parameterMap.keys.firstOrNull { it != YEAR }?.let {
            throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to it))
        }
        val year =
            request.getParameter(YEAR)?.let { text ->
                text.toIntOrNull() ?: throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to YEAR))
            } ?: BusinessDate.today(clock).year
        return periods.list(year)
    }

    @RequiresPermission(PerPermissions.PERIOD_OPEN)
    @PostMapping("/fiscal-years")
    @Operation(
        operationId = "openFiscalYear",
        summary = "UC-PER-002: Open a fiscal year",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The twelve periods of the year, in the list shape of UC-PER-001",
                headers = [Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string"))],
                // The list's own schema, which `listPeriods` already publishes: a generic class cannot be named by `implementation`.
                content = [Content(schema = Schema(ref = "#/components/schemas/ListResponsePeriodResponse"))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = OpenFiscalYearRequest::class))])
    fun openYear(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, YEAR)
        val maximum = BusinessDate.today(clock).year + 1L
        val year = fields.integer(YEAR, MINIMUM_YEAR, maximum)?.toInt()
        fields.validate() // E2
        return idempotency
            .run(key, "POST", "/api/v1/fiscal-years", body, session.userId) {
                val opened = periods.openYear(checkNotNull(year), session)
                Created(201, mapOf(HttpHeaders.LOCATION to "/api/v1/periods?year=$year"), opened)
            }.toResponseEntity()
    }

    @RequiresPermission(PerPermissions.PERIOD_CLOSE)
    @PostMapping("/periods/{id}/close")
    @Operation(operationId = "closePeriod", summary = "UC-PER-003: Close a period")
    @OpenApiBody(required = false, content = [Content(schema = Schema(implementation = ClosePeriodRequest::class))])
    fun close(
        @PathVariable id: UUID,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PeriodResponse> {
        val expectedVersion = IfMatch.parse(ifMatch)
        val confirm =
            body?.let {
                val fields = JsonBody.of(it, CONFIRM_WARNINGS)
                fields.patchBoolean(CONFIRM_WARNINGS).also { fields.validate() } // E10
            } ?: false
        return withEtag(periods.close(id, expectedVersion, confirm, session))
    }

    @RequiresPermission(PerPermissions.PERIOD_READ)
    @GetMapping("/periods/{id}/checks")
    @Operation(operationId = "getPeriodChecks", summary = "UC-PER-006: The close checks of a period")
    fun checks(
        @PathVariable id: UUID,
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): PeriodChecksResponse {
        request.parameterMap.keys.firstOrNull()?.let {
            throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to it))
        } // E3
        return periods.checks(id, session)
    }

    @RequiresPermission(PerPermissions.PERIOD_REOPEN)
    @PostMapping("/periods/{id}/reopen-requests")
    @Operation(
        operationId = "requestPeriodReopen",
        summary = "UC-PER-004: Request the reopening of a period, with a reason",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The request, PENDIENTE",
                headers = [Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = ReopenRequestResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ReasonRequest::class))])
    fun requestReopen(
        @PathVariable id: UUID,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val reason = reason(body) // E2
        return idempotency
            .run(key, "POST", "/api/v1/periods/$id/reopen-requests", body, session.userId) {
                val created = reopenings.request(id, reason, session)
                Created(201, mapOf(HttpHeaders.LOCATION to "/api/v1/periods?year=${created.year}"), created)
            }.toResponseEntity()
    }

    @RequiresPermission(PerPermissions.PERIOD_REOPEN)
    @PostMapping("/period-reopen-requests/{id}/approve")
    @Operation(operationId = "approvePeriodReopen", summary = "UC-PER-005: Approve a reopening request")
    fun approveReopen(
        @PathVariable id: UUID,
        @Parameter(description = "The request's version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ReopenRequestResponse> {
        // No body, as every approval of the application (UC-INV-010, UC-SUP-006): one sent is not read.
        val expectedVersion = IfMatch.parse(ifMatch)
        return withEtag(reopenings.approve(id, expectedVersion, session))
    }

    @RequiresPermission(PerPermissions.PERIOD_REOPEN)
    @PostMapping("/period-reopen-requests/{id}/reject")
    @Operation(operationId = "rejectPeriodReopen", summary = "UC-PER-009: Reject a reopening request, with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ReasonRequest::class))])
    fun rejectReopen(
        @PathVariable id: UUID,
        @Parameter(description = "The request's version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ReopenRequestResponse> {
        val reason = reason(body) // E6
        val expectedVersion = IfMatch.parse(ifMatch)
        return withEtag(reopenings.reject(id, expectedVersion, reason, session))
    }

    private fun reason(body: JsonNode?): String {
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = REASON_LENGTH, trim = true)
        fields.validate()
        return checkNotNull(reason)
    }

    private fun withEtag(period: PeriodResponse): ResponseEntity<PeriodResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(period.version)).body(period)

    private fun withEtag(request: ReopenRequestResponse): ResponseEntity<ReopenRequestResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(request.version)).body(request)

    private companion object {
        const val YEAR = "year"
        const val REASON = "reason"
        const val REASON_LENGTH = 500
        const val CONFIRM_WARNINGS = "confirmWarnings"
        const val MINIMUM_YEAR = 2000L
    }
}
