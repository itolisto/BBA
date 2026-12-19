package com.bbacore.association.aso

import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-ASO-011, UC-ASO-012: the rates table. */
@RestController
@RequestMapping("/api/v1/association/rates")
@Tag(name = "ASO")
internal class AssociationRateController(
    private val rates: AssociationRateService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    @RequiresPermission(AsoPermissions.MEMBER_READ)
    @GetMapping
    @Operation(operationId = "getAssociationRates", summary = "UC-ASO-011: The rates table at a date")
    @Parameter(
        name = "date",
        `in` = ParameterIn.QUERY,
        description = "`YYYY-MM-DD`; today by default",
        schema = Schema(type = "string", format = "date"),
    )
    fun get(
        @RequestParam(name = "date", required = false) date: String?,
    ): RatesResponse {
        val parsed =
            if (date == null) clock.today() else runCatching { LocalDate.parse(date) }.getOrNull() ?: throw AsoHttp.invalid("date")
        return rates.rates(parsed)
    }

    @RequiresPermission(AsoPermissions.POLICY_UPDATE)
    @PostMapping
    @Operation(
        operationId = "createAssociationRate",
        summary = "UC-ASO-012: Record a Board rate agreement",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The agreement",
                content = [Content(schema = Schema(implementation = RateAgreementResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = RateRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, "band", "rateBps", "effectiveOn", "actReference", "reason")
        val band = fields.string("band", required = true, maxLength = MAX_CODE)
        val rate = fields.integer("rateBps", 1, MAX_BPS)
        val on = fields.date("effectiveOn")
        val act = fields.string("actReference", required = true, maxLength = MAX_ACT, trim = true, singleLine = true)
        val reason = fields.string("reason", required = true, maxLength = MAX_REASON, trim = true)
        AsoHttp.refuse(fields, emptyList())
        val request = RateRequest(checkNotNull(band), checkNotNull(rate).toInt(), checkNotNull(on), checkNotNull(act), checkNotNull(reason))
        return idempotency
            .run(key, "POST", "/api/v1/association/rates", body, session.userId) {
                Created(201, emptyMap(), rates.record(request, session))
            }.toResponseEntity()
    }

    private companion object {
        const val MAX_CODE = 40
        const val MAX_ACT = 100
        const val MAX_REASON = 500
        const val MAX_BPS = 10_000L
    }
}
