package com.bbacore.inventory.inv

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
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.time.BusinessDate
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
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-INV-019..022: the opening loads of stock (slice 12f). */
@RestController
@RequestMapping("/api/v1/stock-openings")
@Tag(name = "INV")
internal class StockOpeningController(
    private val openings: StockOpeningService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-INV-019: offset paging, filters branchId, status (repeatable), from and to (the cut date); newest cut date first.
    private val listSpec =
        ListSpec(
            sortable = setOf("cutDate", "number"),
            defaultSort = listOf(SortKey("cutDate", descending = true), SortKey("number", descending = true)),
            filters = setOf(BRANCH_ID, STATUS, FROM, TO),
        )

    @RequiresPermission(InvPermissions.STOCK_COST_READ)
    @GetMapping
    @Operation(operationId = "listStockOpenings", summary = "UC-INV-019: List the opening loads")
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(implementation = StockOpeningStatus::class)),
    )
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, description = "Cut date from", schema = Schema(type = "string", format = "date"))
    @Parameter(name = TO, `in` = ParameterIn.QUERY, description = "Cut date to", schema = Schema(type = "string", format = "date"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`cutDate`, `number`, with `-` for descending; default `-cutDate,-number`",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<StockOpeningSummary> {
        val list = listSpec.parse(request.parameterMap)
        val branch = single(list.filter(BRANCH_ID), BRANCH_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BRANCH_ID) }
        val statuses =
            list.filter(STATUS).map { value -> StockOpeningStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val from = single(list.filter(FROM), FROM)?.let { date(it) ?: throw invalid(FROM) }
        val to = single(list.filter(TO), TO)?.let { date(it) ?: throw invalid(TO) }
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        return openings.list(list, StockOpeningFilter(branch, statuses.toSet(), from, to))
    }

    @RequiresPermission(InvPermissions.STOCK_COST_READ)
    @GetMapping("/{id}")
    @Operation(operationId = "getStockOpening", summary = "UC-INV-020: See an opening load")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<StockOpeningResponse> = answer(openings.get(uuid(id)))

    @RequiresPermission(InvPermissions.STOCK_OPENING_CREATE)
    @PostMapping
    @Operation(
        operationId = "createStockOpening",
        summary = "UC-INV-021: Record an opening load",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The load, posted",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = StockOpeningResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = StockOpeningRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        return idempotency
            .run(key, "POST", "/api/v1/stock-openings", body, session.userId) {
                val created = openings.create(command, session)
                Created(
                    201,
                    mapOf(
                        HttpHeaders.LOCATION to "/api/v1/stock-openings/${created.id}",
                        HttpHeaders.ETAG to IfMatch.etag(created.version),
                    ),
                    created,
                )
            }.toResponseEntity()
    }

    /** UC-INV-021 E2: every fault of the body in one answer. */
    private fun parse(body: JsonNode?): StockOpeningCommand {
        val fields = JsonBody.of(body, BRANCH_ID, CUT_DATE, COUNTER_ACCOUNT_ID, COST_CENTER_ID, SOURCE, LINES)
        val extra = mutableListOf<FieldError>()
        val today = BusinessDate.today(clock)
        val branch = fields.uuid(BRANCH_ID)
        val cutDate =
            fields.date(CUT_DATE)?.also {
                if (it.isAfter(today)) extra += FieldError(CUT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
            }
        val account = fields.uuid(COUNTER_ACCOUNT_ID)
        val costCenter = fields.optionalUuid(COST_CENTER_ID)
        val sourceText = fields.string(SOURCE, required = false, maxLength = MAX_SOURCE)
        val source =
            if (sourceText == null) {
                StockOpeningSource.MANUAL
            } else {
                StockOpeningSource.entries.firstOrNull { it.name == sourceText }
                    ?: null.also {
                        extra +=
                            FieldError(
                                SOURCE,
                                FieldErrorCode.NOT_ALLOWED_VALUE,
                                mapOf("allowed" to StockOpeningSource.entries.map { it.name }),
                            )
                    }
            }
        // 1 to 499 lines: an empty list and one of more than 499 are both OUT_OF_RANGE on `lines` (BR-JRN-010: 499 plus the credit).
        val raw = body?.get(LINES)
        val lines =
            if (raw != null && raw.isArray && raw.size() > MAX_LINES) {
                extra += linesOutOfRange()
                null
            } else {
                fields.objects(LINES, MAX_LINES, PRODUCT_ID, QUANTITY, VALUE)?.also { if (it.isEmpty()) extra += linesOutOfRange() }
            }
        val seen = mutableSetOf<UUID>()
        val parsed =
            lines?.mapIndexed { index, line ->
                val product = line.uuid(PRODUCT_ID)
                val quantity = line.integer(QUANTITY, 1, MAX_QUANTITY)
                val value = line.integer(VALUE, 1, MAX_VALUE)
                // BR-INV-021: a product appears once in a load; the second occurrence is named.
                if (product != null && !seen.add(product)) extra += FieldError("$LINES[$index].$PRODUCT_ID", FieldErrorCode.NOT_UNIQUE)
                if (product != null && quantity != null && value != null) StockOpeningLineRequest(product, quantity, value) else null
            }
        if (parsed != null && parsed.all { it != null } && parsed.sumOf { it!!.value } > MAX_VALUE) {
            // The load's total, as the entry's, stays within the largest amount a line may carry.
            extra += FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to MAX_VALUE))
        }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return StockOpeningCommand(
            branchId = checkNotNull(branch),
            cutDate = checkNotNull(cutDate),
            counterAccountId = checkNotNull(account),
            costCenterId = costCenter,
            source = checkNotNull(source),
            lines = checkNotNull(parsed).map { checkNotNull(it) },
        )
    }

    @RequiresPermission(InvPermissions.STOCK_OPENING_VOID)
    @PostMapping("/{id}/void")
    @Operation(operationId = "voidStockOpening", summary = "UC-INV-022: Void an opening load")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = StockOpeningVoidRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<StockOpeningResponse> {
        val openingId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true)
        fields.validate() // E6
        return answer(openings.void(openingId, version, checkNotNull(reason), session))
    }

    private fun answer(opening: StockOpeningResponse): ResponseEntity<StockOpeningResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(opening.version)).body(opening)

    private fun linesOutOfRange() = FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_LINES))

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun single(
        values: List<String>,
        param: String,
    ): String? {
        if (values.size > 1) throw invalid(param)
        return values.singleOrNull()
    }

    private fun date(text: String): LocalDate? = if (DATE.matches(text)) runCatching { LocalDate.parse(text) }.getOrNull() else null

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val BRANCH_ID = "branchId"
        const val STATUS = "status"
        const val FROM = "from"
        const val TO = "to"
        const val CUT_DATE = "cutDate"
        const val COUNTER_ACCOUNT_ID = "counterAccountId"
        const val COST_CENTER_ID = "costCenterId"
        const val SOURCE = "source"
        const val LINES = "lines"
        const val PRODUCT_ID = "productId"
        const val QUANTITY = "quantity"
        const val VALUE = "value"
        const val REASON = "reason"
        const val MAX_REASON = 500
        const val MAX_SOURCE = 10
        const val MAX_LINES = 499
        const val MAX_QUANTITY = 999_999_999_999L
        const val MAX_VALUE = 99_999_999_999_999L
        val DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
