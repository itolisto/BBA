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

/** The body of `POST /periods/{id}/reopen`, for the OpenAPI document. */
internal data class ReopenPeriodRequest(
    val motive: String,
)

@RestController
@RequestMapping("/api/v1")
@Tag(name = "PER")
internal class PeriodController(
    private val periods: PeriodService,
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
    fun close(
        @PathVariable id: UUID,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PeriodResponse> = withEtag(periods.close(id, IfMatch.parse(ifMatch), session))

    @RequiresPermission(PerPermissions.PERIOD_REOPEN)
    @PostMapping("/periods/{id}/reopen")
    @Operation(operationId = "reopenPeriod", summary = "UC-PER-004: Reopen a period, with a motive")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ReopenPeriodRequest::class))])
    fun reopen(
        @PathVariable id: UUID,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PeriodResponse> {
        val expectedVersion = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, MOTIVE)
        val motive = fields.string(MOTIVE, required = true, maxLength = MOTIVE_LENGTH, trim = true)
        fields.validate()
        return withEtag(periods.reopen(id, expectedVersion, motive.orEmpty(), session))
    }

    private fun withEtag(period: PeriodResponse): ResponseEntity<PeriodResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(period.version)).body(period)

    private companion object {
        const val YEAR = "year"
        const val MOTIVE = "motive"
        const val MOTIVE_LENGTH = 500
        const val MINIMUM_YEAR = 2000L
    }
}
