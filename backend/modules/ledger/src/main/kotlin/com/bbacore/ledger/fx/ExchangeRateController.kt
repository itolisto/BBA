package com.bbacore.ledger.fx

import com.bbacore.kernel.SortKey
import com.bbacore.ledger.api.ExchangeRates
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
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
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** The body of `POST /exchange-rates`, for the OpenAPI document. */
internal data class ExchangeRateCreateRequest(
    @field:Schema(description = "`USD`", allowableValues = ["USD"])
    val currency: String,
    @field:Schema(description = "The date the rate is Banguat's reference for: 2000-01-01 to today in Guatemala")
    val rateDate: LocalDate,
    @field:Schema(description = "Quetzales per unit, a decimal string of up to six places, above 0 and below 1000", example = "7.62635")
    val rate: String,
    val source: RateSource,
    @field:Schema(description = "1 to 500 characters, one line; required for `MANUAL`")
    val sourceNote: String?,
)

/** The body of `POST /exchange-rates/{id}/void` (UC-INT-018), for the OpenAPI document. */
internal data class ExchangeRateVoidRequest(
    @field:Schema(description = "3 to 500 characters")
    val reason: String,
)

/**
 * UC-INT-009, UC-INT-010, UC-INT-018 (slice 16a, BR-INT-003): the company's exchange rates. Tagged with the use cases' prefix, as every operation
 * is (the precedent of UC-INV-015, served by `purchasing`); `ledger` serves them because it owns the exchange-rate lookup.
 */
@RestController
@RequestMapping("/api/v1/exchange-rates")
@Tag(name = "INT")
internal class ExchangeRateController(
    private val service: ExchangeRateService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-INT-009: offset paging, default -rateDate (then the id).
    private val spec =
        ListSpec(
            sortable = setOf(ExchangeRateService.RATE_DATE),
            defaultSort = listOf(SortKey(ExchangeRateService.RATE_DATE, descending = true)),
            filters = setOf(CURRENCY, SOURCE, FROM, TO),
        )

    @AuthenticatedOnly
    @GetMapping
    @Operation(operationId = "listExchangeRates", summary = "UC-INT-009: List exchange rates")
    @Parameter(name = CURRENCY, `in` = ParameterIn.QUERY, schema = Schema(type = "string", allowableValues = ["USD"]))
    @Parameter(name = SOURCE, `in` = ParameterIn.QUERY, schema = Schema(implementation = RateSource::class))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "From this date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "To this date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`rateDate`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<ExchangeRateResponse> {
        val list = spec.parse(request.parameterMap)
        val currency = single(list, CURRENCY)?.also { if (it != ExchangeRates.USD) throw invalid(CURRENCY) }
        val source = single(list, SOURCE)?.let { text -> RateSource.entries.firstOrNull { it.name == text } ?: throw invalid(SOURCE) }
        val from = single(list, FROM)?.let { date(it) ?: throw invalid(FROM) }
        val to = single(list, TO)?.let { date(it) ?: throw invalid(TO) }
        if (from != null && to != null && from > to) throw invalid(FROM)
        return service.list(list, RateFilter(currency, source, from, to))
    }

    @RequiresPermission(FxPermissions.EXCHANGE_RATE_CREATE)
    @PostMapping
    @Operation(
        operationId = "createExchangeRate",
        summary = "UC-INT-010: Record a day's exchange rate, Banguat's or manual with its source",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The rate stored",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = ExchangeRateResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ExchangeRateCreateRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val values = read(body)
        return idempotency
            .run(key, "POST", "/api/v1/exchange-rates", body, session.userId) {
                val created = service.create(values, session)
                Created(
                    201,
                    mapOf(
                        HttpHeaders.LOCATION to "/api/v1/exchange-rates/${created.id}",
                        HttpHeaders.ETAG to IfMatch.etag(created.version),
                    ),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(FxPermissions.EXCHANGE_RATE_CREATE)
    @PostMapping("/{id}/void")
    @Operation(
        operationId = "voidExchangeRate",
        summary = "UC-INT-018: Void a stored exchange rate, by another person, so it can be typed again",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ExchangeRateVoidRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: java.util.UUID,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ExchangeRateResponse> {
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, minLength = 3, maxLength = MAX_NOTE, trim = true, singleLine = true)
        fields.validate()
        val voided = service.void(id, version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(voided.version)).body(voided)
    }

    /** UC-INT-010 E2: every field's error in one answer. */
    private fun read(body: JsonNode?): RateValues {
        val fields = JsonBody.of(body, CURRENCY, RATE_DATE, RATE, SOURCE, SOURCE_NOTE)
        val extra = mutableListOf<FieldError>()
        val currency =
            fields.string(CURRENCY, required = true, maxLength = 10)?.let { text ->
                text.takeIf { it == ExchangeRates.USD }
                    ?: null.also {
                        extra +=
                            FieldError(CURRENCY, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(ExchangeRates.USD)))
                    }
            }
        val today = BusinessDate.today(clock)
        val rateDate =
            fields.date(RATE_DATE)?.let { date ->
                date.takeIf { it in MIN_DATE..today }
                    ?: null.also {
                        extra +=
                            FieldError(
                                RATE_DATE,
                                FieldErrorCode.OUT_OF_RANGE,
                                mapOf("min" to MIN_DATE.toString(), "max" to today.toString()),
                            )
                    }
            }
        val rate =
            fields.string(RATE, required = true, maxLength = MAX_RATE_TEXT)?.let { text ->
                if (!RATE_FORMAT.matches(text)) {
                    null.also { extra += FieldError(RATE, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "decimal", "scale" to SCALE)) }
                } else {
                    BigDecimal(text).takeIf { it > BigDecimal.ZERO && it < MAX_RATE }
                        ?: null.also { extra += FieldError(RATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to "0", "max" to "1000")) }
                }
            }
        val source =
            fields.string(SOURCE, required = true, maxLength = 20)?.let { text ->
                RateSource.entries.firstOrNull { it.name == text }
                    ?: null.also {
                        extra +=
                            FieldError(SOURCE, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to RateSource.entries.map { it.name }))
                    }
            }
        val note = fields.string(SOURCE_NOTE, required = source == RateSource.MANUAL, maxLength = MAX_NOTE, trim = true, singleLine = true)
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return RateValues(checkNotNull(currency), checkNotNull(rateDate), checkNotNull(rate), checkNotNull(source), note)
    }

    private fun single(
        list: ListRequest,
        name: String,
    ): String? =
        list.filter(name).let {
            if (it.size > 1) throw invalid(name)
            it.firstOrNull()
        }

    private fun date(text: String): LocalDate? = if (DATE_FORMAT.matches(text)) runCatching { LocalDate.parse(text) }.getOrNull() else null

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val CURRENCY = "currency"
        const val SOURCE = "source"
        const val FROM = "from"
        const val TO = "to"
        const val RATE_DATE = "rateDate"
        const val REASON = "reason"
        const val RATE = "rate"
        const val SOURCE_NOTE = "sourceNote"
        const val MAX_NOTE = 500
        const val MAX_RATE_TEXT = 30
        const val SCALE = ExchangeRateService.SCALE
        val MIN_DATE: LocalDate = LocalDate.of(2000, 1, 1)
        val MAX_RATE = BigDecimal(1000)
        val RATE_FORMAT = Regex("[0-9]{1,20}(\\.[0-9]{1,6})?")
        val DATE_FORMAT = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
    }
}
