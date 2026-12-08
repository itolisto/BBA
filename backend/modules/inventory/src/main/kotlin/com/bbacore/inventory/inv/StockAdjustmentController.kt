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
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-INV-030..034: the stock adjustments (slice 17-adj). */
@RestController
@RequestMapping("/api/v1/stock-adjustments")
@Tag(name = "INV")
internal class StockAdjustmentController(
    private val adjustments: StockAdjustmentService,
    private val idempotency: Idempotency,
) {
    // UC-INV-030: offset paging, filters q, status and reason (repeatable), direction, branchId, from and to (the request's date).
    private val listSpec =
        ListSpec(
            sortable = setOf("number", "requestedOn"),
            defaultSort = listOf(SortKey("number", descending = true)),
            filters = setOf(Q, STATUS, REASON, DIRECTION, BRANCH_ID, FROM, TO),
        )

    @RequiresPermission(InvPermissions.STOCK_ADJUSTMENT_READ)
    @GetMapping
    @Operation(operationId = "listStockAdjustments", summary = "UC-INV-030: List stock adjustments")
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Number, count reference, or a line's product code or name",
        schema = Schema(type = "string", maxLength = 50),
    )
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(implementation = StockAdjustmentStatus::class)),
    )
    @Parameter(
        name = REASON,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(implementation = AdjustmentReason::class)),
    )
    @Parameter(
        name = DIRECTION,
        `in` = ParameterIn.QUERY,
        description = "The reasons with entry lines, or with exit lines (an exchange either way)",
        schema = Schema(implementation = AdjustmentDirection::class),
    )
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, description = "Requested from", schema = Schema(type = "string", format = "date"))
    @Parameter(name = TO, `in` = ParameterIn.QUERY, description = "Requested to", schema = Schema(type = "string", format = "date"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`number`, `requestedOn`, with `-` for descending; default `-number`",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<StockAdjustmentSummary> {
        val list = listSpec.parse(request.parameterMap)
        val text =
            single(list.filter(Q), Q)?.trim()?.takeIf { it.isNotEmpty() }?.also {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
            }
        val statuses =
            list.filter(STATUS).map { value -> StockAdjustmentStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val reasons =
            list.filter(REASON).map { value ->
                AdjustmentReason.entries.firstOrNull { it.name == value } ?: throw invalid(REASON)
            }
        val direction =
            single(list.filter(DIRECTION), DIRECTION)?.let { value ->
                AdjustmentDirection.entries.firstOrNull { it.name == value } ?: throw invalid(DIRECTION)
            }
        val branch = single(list.filter(BRANCH_ID), BRANCH_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BRANCH_ID) }
        val from = single(list.filter(FROM), FROM)?.let { date(it) ?: throw invalid(FROM) }
        val to = single(list.filter(TO), TO)?.let { date(it) ?: throw invalid(TO) }
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        return adjustments.list(
            list,
            StockAdjustmentFilter(text, statuses.toSet(), reasons.toSet(), direction, branch, from, to),
            session,
        )
    }

    @RequiresPermission(InvPermissions.STOCK_ADJUSTMENT_READ)
    @GetMapping("/{id}")
    @Operation(operationId = "getStockAdjustment", summary = "UC-INV-031: See a stock adjustment")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<StockAdjustmentResponse> = answer(adjustments.get(uuid(id), session))

    @RequiresPermission(InvPermissions.STOCK_ADJUSTMENT_CREATE)
    @PostMapping
    @Operation(
        operationId = "createStockAdjustment",
        summary = "UC-INV-032: Request a stock adjustment",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The adjustment, pending its approval",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = StockAdjustmentResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = StockAdjustmentRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        return idempotency
            .run(key, "POST", "/api/v1/stock-adjustments", body, session.userId) {
                val created = adjustments.create(command, session)
                Created(
                    201,
                    mapOf(
                        HttpHeaders.LOCATION to "/api/v1/stock-adjustments/${created.id}",
                        HttpHeaders.ETAG to IfMatch.etag(created.version),
                    ),
                    created,
                )
            }.toResponseEntity()
    }

    /** UC-INV-032 E2: every fault of the body in one answer (BR-INV-030). */
    private fun parse(body: JsonNode?): StockAdjustmentCommand {
        val fields =
            JsonBody.of(body, BRANCH_ID, COST_CENTER_ID, REASON, SUPPLIER_ID, COUNT_REFERENCE, CONSUMPTION_ACCOUNT_ID, NOTES, LINES)
        val extra = mutableListOf<FieldError>()
        val branch = fields.uuid(BRANCH_ID)
        val costCenter = fields.optionalUuid(COST_CENTER_ID)
        val reasonText = fields.string(REASON, required = true, maxLength = MAX_ENUM)
        val reason =
            reasonText?.let { text ->
                AdjustmentReason.entries.firstOrNull { it.name == text }
                    ?: null.also { extra += FieldError(REASON, FieldErrorCode.INVALID_FORMAT) }
            }
        // Each extra: required for the reasons that take it, refused for the others (NOT_ALLOWED_VALUE).
        val supplier =
            when {
                reason?.takesSupplier == true -> fields.uuid(SUPPLIER_ID)
                else -> fields.optionalUuid(SUPPLIER_ID)?.also { if (reason != null) extra += notAllowed(SUPPLIER_ID) }
            }
        val countReference =
            fields
                .string(
                    COUNT_REFERENCE,
                    required = reason?.takesCountReference == true,
                    maxLength = MAX_COUNT_REFERENCE,
                    trim = true,
                    singleLine = true,
                )?.also { if (reason != null && !reason.takesCountReference) extra += notAllowed(COUNT_REFERENCE) }
        val account =
            when {
                reason?.takesConsumptionAccount == true -> fields.uuid(CONSUMPTION_ACCOUNT_ID)
                else ->
                    fields.optionalUuid(CONSUMPTION_ACCOUNT_ID)?.also {
                        if (reason !=
                            null
                        ) {
                            extra += notAllowed(CONSUMPTION_ACCOUNT_ID)
                        }
                    }
            }
        val notes = fields.string(NOTES, required = false, maxLength = MAX_NOTES, trim = true, singleLine = true)

        // 1 to 100 lines: an empty list and one of more than 100 are both OUT_OF_RANGE on `lines`.
        val raw = body?.get(LINES)
        val lines =
            if (raw != null && raw.isArray && raw.size() > MAX_LINES) {
                extra += linesOutOfRange()
                null
            } else {
                fields.objects(LINES, MAX_LINES, PRODUCT_ID, DIRECTION, QUANTITY, VALUE)?.also {
                    if (it.isEmpty()) {
                        extra +=
                            linesOutOfRange()
                    }
                }
            }
        val seen = mutableSetOf<UUID>()
        val parsed =
            lines?.mapIndexed { index, line ->
                val at = "$LINES[$index]"
                val product = line.uuid(PRODUCT_ID)
                val sentDirection =
                    line
                        .string(DIRECTION, required = reason == AdjustmentReason.CAMBIO_PROVEEDOR, maxLength = MAX_ENUM)
                        ?.let { text ->
                            AdjustmentDirection.entries.firstOrNull { it.name == text }
                                ?: null.also { extra += FieldError("$at.$DIRECTION", FieldErrorCode.INVALID_FORMAT) }
                        }
                // A direction other than the reason's (an exchange takes either).
                if (sentDirection != null && reason?.direction != null && sentDirection != reason.direction) {
                    extra += notAllowed("$at.$DIRECTION")
                }
                val direction = reason?.direction ?: sentDirection
                val quantity = line.integer(QUANTITY, 1, MAX_QUANTITY)
                val rawValue = raw?.get(index)?.get(VALUE)
                val value = if (rawValue == null || rawValue.isNull) null else line.integer(VALUE, 1, MAX_VALUE)
                // A value only on an entry: an exit takes the average at the approval (BR-INV-031).
                if (value != null && direction == AdjustmentDirection.SALIDA) extra += notAllowed("$at.$VALUE")
                // BR-INV-030: a product appears once in an adjustment; the second occurrence is named.
                if (product != null && !seen.add(product)) extra += FieldError("$at.$PRODUCT_ID", FieldErrorCode.NOT_UNIQUE)
                if (product != null &&
                    direction != null &&
                    quantity != null
                ) {
                    AdjustmentLineCommand(product, direction, quantity, value)
                } else {
                    null
                }
            }
        // An exchange has at least one entry and one exit.
        if (reason == AdjustmentReason.CAMBIO_PROVEEDOR &&
            parsed != null &&
            parsed.isNotEmpty() &&
            parsed.all { it != null } &&
            parsed.map { it!!.direction }.toSet().size < 2
        ) {
            extra += notAllowed(LINES)
        }
        if (parsed != null && parsed.sumOf { it?.value ?: 0L } > MAX_VALUE) {
            // The entries' total, as an entry line's amount, stays within the largest amount a line may carry.
            extra += FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to MAX_VALUE))
        }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return StockAdjustmentCommand(
            branchId = checkNotNull(branch),
            costCenterId = costCenter,
            reason = checkNotNull(reason),
            supplierId = supplier,
            countReference = countReference,
            consumptionAccountId = account,
            notes = notes,
            lines = checkNotNull(parsed).map { checkNotNull(it) },
        )
    }

    @RequiresPermission(InvPermissions.STOCK_ADJUSTMENT_APPROVE)
    @PostMapping("/{id}/approve")
    @Operation(operationId = "approveStockAdjustment", summary = "UC-INV-033: Approve a stock adjustment")
    @OpenApiBody(required = false, content = [Content(schema = Schema(implementation = StockAdjustmentApproveRequest::class))])
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<StockAdjustmentResponse> {
        val adjustmentId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val values =
            if (body == null || body.isNull) {
                emptyList()
            } else {
                val fields = JsonBody.of(body, LINES)
                val lines =
                    fields.objects(LINES, MAX_LINES, LINE_NO, VALUE)?.mapNotNull { line ->
                        val no = line.integer(LINE_NO, 1, MAX_LINES.toLong())
                        val value = line.integer(VALUE, 1, MAX_VALUE)
                        if (no != null && value != null) StockAdjustmentValueRequest(no.toInt(), value) else null
                    }
                fields.validate()
                checkNotNull(lines)
            }
        return answer(adjustments.approve(adjustmentId, version, values, session))
    }

    @RequiresPermission(InvPermissions.STOCK_ADJUSTMENT_APPROVE)
    @PostMapping("/{id}/reject")
    @Operation(operationId = "rejectStockAdjustment", summary = "UC-INV-034: Reject a stock adjustment")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = StockAdjustmentRejectRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<StockAdjustmentResponse> {
        val adjustmentId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true)
        fields.validate() // E2
        return answer(adjustments.reject(adjustmentId, version, checkNotNull(reason), session))
    }

    private fun answer(adjustment: StockAdjustmentResponse): ResponseEntity<StockAdjustmentResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(adjustment.version)).body(adjustment)

    private fun linesOutOfRange() = FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_LINES))

    private fun notAllowed(field: String) = FieldError(field, FieldErrorCode.NOT_ALLOWED_VALUE)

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
        const val Q = "q"
        const val STATUS = "status"
        const val REASON = "reason"
        const val DIRECTION = "direction"
        const val BRANCH_ID = "branchId"
        const val FROM = "from"
        const val TO = "to"
        const val COST_CENTER_ID = "costCenterId"
        const val SUPPLIER_ID = "supplierId"
        const val COUNT_REFERENCE = "countReference"
        const val CONSUMPTION_ACCOUNT_ID = "consumptionAccountId"
        const val NOTES = "notes"
        const val LINES = "lines"
        const val LINE_NO = "lineNo"
        const val PRODUCT_ID = "productId"
        const val QUANTITY = "quantity"
        const val VALUE = "value"
        const val MAX_Q = 50
        const val MAX_ENUM = 30
        const val MAX_COUNT_REFERENCE = 60
        const val MAX_NOTES = 500
        const val MAX_REASON = 500
        const val MAX_LINES = 100
        const val MAX_QUANTITY = 999_999_999_999L
        const val MAX_VALUE = 99_999_999_999_999L
        const val IF_MATCH_TEXT = "The version the client read, quoted: `\"1\"`"
        val DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
