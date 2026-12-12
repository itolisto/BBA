package com.bbacore.sales.bil

import com.bbacore.kernel.SortKey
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
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-BIL-001..009, UC-BIL-011..013 (slice 21a): batch billing's extra services, batches and pre-invoices, and the coverage. Read under
 * `billing.read`; written under `billing.prepare`, reviewed under `billing.review` (PERMISSIONS.md, "BIL").
 */
@RestController
@Tag(name = "BIL")
internal class BillingController(
    private val extras: ExtraServices,
    private val billing: BillingService,
    private val emission: BillingEmission,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-BIL-002: default `-workDate`, then the id.
    private val extraSpec =
        ListSpec(
            sortable = setOf("workDate", "reference"),
            defaultSort = listOf(SortKey("workDate", descending = true)),
            filters = setOf(FROM, TO, STATUS, CONTRACT_ID, CUSTOMER_ID),
        )

    // UC-BIL-005: default `-periodEnd` (then the number, descending, and the id).
    private val batchSpec =
        ListSpec(
            sortable = setOf("number", "periodEnd"),
            defaultSort = listOf(SortKey("periodEnd", descending = true)),
            filters = setOf(FROM, TO),
        )

    // UC-BIL-013: default `-periodEnd`, then the contract's reference and the id.
    private val billSpec =
        ListSpec(
            sortable = setOf("periodEnd", "total", "invoiceDate"),
            defaultSort = listOf(SortKey("periodEnd", descending = true)),
            filters = setOf(BATCH_ID, STATUS, CUSTOMER_ID, CONTRACT_ID, FROM, TO),
        )

    // ---- extra services -------------------------------------------------------------------------------------------------------------

    @RequiresPermission(BilPermissions.READ)
    @GetMapping(EXTRAS)
    @Operation(operationId = "listBillingExtras", summary = "UC-BIL-002: List extra services")
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Work date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = TO, `in` = ParameterIn.QUERY, description = "Work date, inclusive", schema = Schema(type = "string", format = "date"))
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Several allowed",
        array = ArraySchema(schema = Schema(implementation = ExtraStatus::class)),
    )
    @Parameter(name = CONTRACT_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`workDate`, `reference`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun listExtras(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<ExtraServiceResponse> {
        val list = extraSpec.parse(request.parameterMap)
        val today = BusinessDate.today(clock)
        val (from, to) = range(list, YearMonth.from(today).atDay(1), YearMonth.from(today).atEndOfMonth(), monthly = true)
        val statuses = list.filter(STATUS).map { value -> ExtraStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        return extras.list(list, ExtraFilter(from, to, statuses, uuidParam(list, CONTRACT_ID), uuidParam(list, CUSTOMER_ID)))
    }

    @RequiresPermission(BilPermissions.PREPARE)
    @PostMapping(EXTRAS)
    @Operation(
        operationId = "recordBillingExtra",
        summary = "UC-BIL-001: Record an extra service",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The extra service recorded",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = ExtraServiceResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ExtraServiceRequest::class))])
    fun recordExtra(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parseExtra(body)
        return idempotency
            .run(key, "POST", EXTRAS, body, session.userId) {
                val created = extras.record(command, session)
                Created(201, mapOf(HttpHeaders.ETAG to IfMatch.etag(created.version)), created)
            }.toResponseEntity()
    }

    @RequiresPermission(BilPermissions.PREPARE)
    @PostMapping("$EXTRAS/{id}/cancel")
    @Operation(operationId = "cancelBillingExtra", summary = "UC-BIL-003: Cancel a pending extra service, with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BillingReasonRequest::class))])
    fun cancelExtra(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ExtraServiceResponse> {
        val extraId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val reason = reason(body)
        return extras.cancel(extraId, version, reason, session).let { answer(it, it.version) }
    }

    // ---- batches --------------------------------------------------------------------------------------------------------------------

    @RequiresPermission(BilPermissions.PREPARE)
    @PostMapping(BATCHES)
    @Operation(
        operationId = "generateBillingBatch",
        summary = "UC-BIL-004: Generate a period's pre-invoices in one batch",
        responses = [
            ApiResponse(
                responseCode = "201",
                // One success response for the generated client (web/scripts/generate-api.mjs); A3's `200` has the same body.
                description =
                    "The batch and its pre-invoices; `200` with the same body, `batch` null and every contract in `skipped`, " +
                        "when nothing is billed (A3)",
                content = [Content(schema = Schema(implementation = GenerateResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = GenerateRequest::class))])
    fun generate(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parseGenerate(body)
        return idempotency
            .run(key, "POST", BATCHES, body, session.userId) {
                val generated = billing.generate(command, session)
                Created(if (generated.created) 201 else 200, emptyMap(), generated.body)
            }.toResponseEntity()
    }

    @RequiresPermission(BilPermissions.READ)
    @GetMapping(BATCHES)
    @Operation(operationId = "listBillingBatches", summary = "UC-BIL-005: List batches with their pre-invoices by status")
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Period end, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Period end, inclusive",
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
        description = "`number`, `periodEnd`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun listBatches(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<BatchResponse> {
        val list = batchSpec.parse(request.parameterMap)
        val year = BusinessDate.today(clock).year
        val (from, to) = range(list, LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31), monthly = false)
        return billing.batches(list, from, to)
    }

    // ---- pre-invoices ---------------------------------------------------------------------------------------------------------------

    @RequiresPermission(BilPermissions.READ)
    @GetMapping(BILLS)
    @Operation(operationId = "listBillingBills", summary = "UC-BIL-013: List pre-invoices")
    @Parameter(name = BATCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Several allowed",
        array = ArraySchema(schema = Schema(implementation = BillStatus::class)),
    )
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = CONTRACT_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Period end, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Period end, inclusive",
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
        description = "`periodEnd`, `total`, `invoiceDate`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun listBills(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<BillResponse> {
        val list = billSpec.parse(request.parameterMap)
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= MAX_DAYS)) throw invalid(FROM)
        val statuses = list.filter(STATUS).map { value -> BillStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        return billing.bills(
            list,
            BillFilter(uuidParam(list, BATCH_ID), statuses, uuidParam(list, CUSTOMER_ID), uuidParam(list, CONTRACT_ID), from, to),
            session,
        )
    }

    @RequiresPermission(BilPermissions.READ)
    @GetMapping("$BILLS/{id}")
    @Operation(operationId = "getBillingBill", summary = "UC-BIL-006: See a pre-invoice with its lines, extras and what moved since")
    fun getBill(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BillResponse> = billing.get(uuid(id), session).let { answer(it, it.version) }

    @RequiresPermission(BilPermissions.PREPARE)
    @PatchMapping("$BILLS/{id}")
    @Operation(operationId = "correctBillingBill", summary = "UC-BIL-007: Correct a pre-invoice's billable hours, date or description")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BillPatchRequest::class))])
    fun correct(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BillResponse> {
        val billId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return billing.correct(billId, version, parsePatch(body), session).let { answer(it, it.version) }
    }

    @RequiresPermission(BilPermissions.PREPARE)
    @PostMapping("$BILLS/{id}/rebuild")
    @Operation(operationId = "rebuildBillingBill", summary = "UC-BIL-008: Rebuild a pre-invoice from the current hours, rates and extras")
    fun rebuild(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BillResponse> {
        val billId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return billing.rebuild(billId, version, session).let { answer(it, it.version) }
    }

    @RequiresPermission(BilPermissions.REVIEW)
    @PostMapping("$BILLS/review")
    @Operation(operationId = "reviewBillingBills", summary = "UC-BIL-009: Review pre-invoices, each on its own")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ReviewRequest::class))])
    fun review(
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ReviewResponse = billing.review(parseReview(body), session)

    @RequiresPermission(BilPermissions.EMIT)
    @PostMapping("$BILLS/emit")
    @Operation(
        operationId = "emitBillingBills",
        summary = "UC-BIL-010: Emit reviewed pre-invoices as credit sales, each on its own transaction",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ReviewRequest::class))])
    fun emit(
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): EmitResponse = emission.emit(parseReview(body), session)

    @RequiresPermission(BilPermissions.PREPARE)
    @PostMapping("$BILLS/{id}/discard")
    @Operation(operationId = "discardBillingBill", summary = "UC-BIL-011: Discard a pre-invoice, with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BillingReasonRequest::class))])
    fun discard(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BillResponse> {
        val billId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val reason = reason(body)
        return billing.discard(billId, version, reason, session).let { answer(it, it.version) }
    }

    // ---- coverage -------------------------------------------------------------------------------------------------------------------

    @RequiresPermission(BilPermissions.READ)
    @GetMapping(COVERAGE)
    @Operation(operationId = "getBillingCoverage", summary = "UC-BIL-012: See the coverage by contract and post over a range of one month")
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = TO, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    fun coverage(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): CoverageResponse {
        val parameters = request.parameterMap
        parameters.keys
            .sorted()
            .firstOrNull { it !in setOf(FROM, TO, CUSTOMER_ID) }
            ?.let { throw invalid(it) }

        fun single(name: String): String? =
            parameters[name]?.let {
                if (it.size != 1) throw invalid(name)
                it[0]
            }

        fun dateOf(name: String): LocalDate? =
            single(name)?.let {
                if (!DATE_FORMAT.matches(it)) throw invalid(name)
                runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(name)
            }
        val today = BusinessDate.today(clock)
        val sentFrom = dateOf(FROM)
        val sentTo = dateOf(TO)
        // A.1: the current month up to today; one end alone takes the other within its month.
        val from = sentFrom ?: (sentTo ?: today).withDayOfMonth(1)
        val to = sentTo ?: if (sentFrom != null) YearMonth.from(sentFrom).atEndOfMonth() else today
        if (from.isBefore(MIN_DATE)) throw invalid(FROM)
        if (from.isAfter(to) || YearMonth.from(from) != YearMonth.from(to)) throw invalid(if (sentFrom != null) FROM else TO)
        val customer = single(CUSTOMER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(CUSTOMER_ID) }
        return billing.coverage(from, to, customer)
    }

    // ---- parsing --------------------------------------------------------------------------------------------------------------------

    private fun parseExtra(body: JsonNode?): ExtraCommand {
        val fields = JsonBody.of(body, CONTRACT_LINE_ID, WORK_DATE, HOURS, REFERENCE)
        val extra = mutableListOf<FieldError>()
        val line = fields.uuid(CONTRACT_LINE_ID)
        val today = BusinessDate.today(clock)
        val day =
            fields.date(WORK_DATE)?.let {
                when {
                    it.isBefore(MIN_DATE) ->
                        null.also { _ ->
                            extra +=
                                FieldError(WORK_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_DATE.toString()))
                        }
                    it.isAfter(today) ->
                        null.also { _ ->
                            extra +=
                                FieldError(WORK_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                        }
                    else -> it
                }
            }
        val hours = fields.integer(HOURS, 1, MAX_EXTRA_HOURS)
        val reference = fields.string(REFERENCE, required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true)
        finish(fields, extra)
        return ExtraCommand(checkNotNull(line), checkNotNull(day), checkNotNull(hours), checkNotNull(reference))
    }

    private fun parseGenerate(body: JsonNode?): GenerateCommand {
        val fields = JsonBody.of(body, MONTH, HALF, CONTRACT_IDS)
        val extra = mutableListOf<FieldError>()
        val monthText = fields.string(MONTH, required = true, maxLength = 7, pattern = MONTH_FORMAT)
        val month =
            monthText?.let {
                runCatching { YearMonth.parse(it) }.getOrNull()
                    ?: null.also { _ -> extra += FieldError(MONTH, FieldErrorCode.INVALID_FORMAT) }
            }
        val halfNode = body?.get(HALF)
        val half =
            when {
                halfNode == null || halfNode.isNull -> null
                halfNode.isString && halfNode.stringValue() in setOf("Q1", "Q2") -> Half.valueOf(halfNode.stringValue())
                else ->
                    null.also {
                        extra +=
                            FieldError(HALF, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf("Q1", "Q2", null)))
                    }
            }
        val halfValid = extra.none { it.field == HALF }
        val period = if (month != null && halfValid) BillingPeriod.of(month, half) else null
        if (period != null) {
            val today = BusinessDate.today(clock)
            // The period must have ended in Guatemala (BR-BIL-008), and start on or after the first one billed.
            if (period.start.isBefore(MIN_DATE) || !period.end.isBefore(today)) {
                extra += FieldError(MONTH, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to "2026-01"))
            }
        }
        val idsNode = body?.get(CONTRACT_IDS)
        val ids =
            when {
                idsNode == null || idsNode.isNull -> null
                !idsNode.isArray ->
                    null.also {
                        extra +=
                            FieldError(
                                CONTRACT_IDS,
                                FieldErrorCode.INVALID_FORMAT,
                                mapOf("format" to "array"),
                            )
                    }
                idsNode.size() > MAX_CONTRACTS ->
                    null.also {
                        extra +=
                            FieldError(CONTRACT_IDS, FieldErrorCode.TOO_LONG, mapOf("max" to MAX_CONTRACTS))
                    }
                idsNode.isEmpty -> null.also { extra += FieldError(CONTRACT_IDS, FieldErrorCode.TOO_SHORT, mapOf("min" to 1)) }
                else -> {
                    val seen = mutableSetOf<UUID>()
                    idsNode.mapIndexed { index, item ->
                        val parsed = if (item.isString) JsonBody.parseUuid(item.stringValue()) else null
                        when {
                            parsed == null ->
                                null.also {
                                    extra +=
                                        FieldError("$CONTRACT_IDS[$index]", FieldErrorCode.INVALID_FORMAT, mapOf("format" to "uuid"))
                                }
                            !seen.add(parsed) -> null.also { extra += FieldError("$CONTRACT_IDS[$index]", FieldErrorCode.NOT_UNIQUE) }
                            else -> parsed
                        }
                    }
                }
            }
        finish(fields, extra)
        return GenerateCommand(checkNotNull(period), ids?.map { checkNotNull(it) })
    }

    private fun parsePatch(body: JsonNode?): BillPatch {
        val fields = JsonBody.of(body, INVOICE_DATE, DESCRIPTION, LINES)
        val extra = mutableListOf<FieldError>()
        val invoiceDate = if (fields.has(INVOICE_DATE)) fields.date(INVOICE_DATE) else null
        val description =
            fields
                .patchString(
                    DESCRIPTION,
                    nullable = false,
                    maxLength = MAX_DESCRIPTION,
                    trim = true,
                    singleLine = true,
                )?.value
        val lines =
            if (fields.has(LINES)) {
                val seen = mutableSetOf<Int>()
                fields.objects(LINES, MAX_LINES, LINE_NO, BILLABLE_HOURS, REASON)?.mapIndexed { index, line ->
                    val no = line.integer(LINE_NO, 1, Int.MAX_VALUE.toLong())?.toInt()
                    if (no != null && !seen.add(no)) extra += FieldError("$LINES[$index].$LINE_NO", FieldErrorCode.NOT_UNIQUE)
                    val billable = line.integer(BILLABLE_HOURS, 0, MAX_BILLABLE)
                    val reason =
                        line.string(
                            REASON,
                            required = true,
                            maxLength = MAX_REASON,
                            trim = true,
                            singleLine = true,
                            minLength = MIN_REASON,
                        )
                    if (no != null && billable != null && reason != null) BillLinePatch(no, billable, reason) else null
                }
            } else {
                null
            }
        val empty =
            !fields.has(INVOICE_DATE) &&
                !fields.has(DESCRIPTION) &&
                (!fields.has(LINES) || body?.get(LINES)?.let { it.isArray && it.isEmpty } == true)
        if (empty) extra += FieldError(LINES, FieldErrorCode.REQUIRED)
        finish(fields, extra)
        return BillPatch(invoiceDate, description, lines?.map { checkNotNull(it) })
    }

    private fun parseReview(body: JsonNode?): List<BillVersionRef> {
        val fields = JsonBody.of(body, BILLS_FIELD)
        val extra = mutableListOf<FieldError>()
        val seen = mutableSetOf<UUID>()
        val items =
            fields
                .objects(BILLS_FIELD, MAX_REVIEW, ID, VERSION)
                ?.also {
                    if (it.isEmpty()) extra += FieldError(BILLS_FIELD, FieldErrorCode.TOO_SHORT, mapOf("min" to 1))
                }?.mapIndexed { index, item ->
                    val id = item.uuid(ID)
                    if (id != null && !seen.add(id)) extra += FieldError("$BILLS_FIELD[$index].$ID", FieldErrorCode.NOT_UNIQUE)
                    val version = item.integer(VERSION, 1, Long.MAX_VALUE)
                    if (id != null && version != null) BillVersionRef(id, version) else null
                }
        finish(fields, extra)
        return checkNotNull(items).map { checkNotNull(it) }
    }

    private fun reason(body: JsonNode?): String {
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true, minLength = MIN_REASON)
        fields.validate()
        return checkNotNull(reason)
    }

    private fun finish(
        fields: JsonBody,
        extra: List<FieldError>,
    ) {
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
    }

    /**
     * `from` and `to`, at most 366 days apart; without both, [defaultFrom] to [defaultTo]; with one alone, the other is that end's
     * month ([monthly]) or year.
     */
    private fun range(
        list: ListRequest,
        defaultFrom: LocalDate,
        defaultTo: LocalDate,
        monthly: Boolean,
    ): Pair<LocalDate, LocalDate> {
        val sentFrom = date(list, FROM)
        val sentTo = date(list, TO)
        val from =
            sentFrom ?: sentTo?.let { if (monthly) it.withDayOfMonth(1) else it.withDayOfYear(1) } ?: defaultFrom
        val to =
            sentTo ?: sentFrom?.let { if (monthly) YearMonth.from(it).atEndOfMonth() else LocalDate.of(it.year, 12, 31) } ?: defaultTo
        if (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= MAX_DAYS) throw invalid(FROM)
        return from to to
    }

    private fun single(
        list: ListRequest,
        name: String,
    ): String? =
        list.filter(name).let {
            if (it.size > 1) throw invalid(name)
            it.firstOrNull()
        }

    private fun date(
        list: ListRequest,
        name: String,
    ): LocalDate? =
        single(list, name)?.let {
            if (!DATE_FORMAT.matches(it)) throw invalid(name)
            runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(name)
        }

    private fun uuidParam(
        list: ListRequest,
        name: String,
    ): UUID? = single(list, name)?.let { JsonBody.parseUuid(it) ?: throw invalid(name) }

    private fun <T : Any> answer(
        body: T,
        version: Long,
    ): ResponseEntity<T> = ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(version)).body(body)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val BASE = "/api/v1/billing"
        const val EXTRAS = "$BASE/extra-services"
        const val BATCHES = "$BASE/batches"
        const val BILLS = "$BASE/bills"
        const val COVERAGE = "$BASE/coverage"
        const val IF_MATCH_TEXT = "The version the client read, quoted: `\"1\"`"
        const val FROM = "from"
        const val TO = "to"
        const val STATUS = "status"
        const val CONTRACT_ID = "contractId"
        const val CUSTOMER_ID = "customerId"
        const val BATCH_ID = "batchId"
        const val CONTRACT_LINE_ID = "contractLineId"
        const val WORK_DATE = "workDate"
        const val HOURS = "hours"
        const val REFERENCE = "reference"
        const val MONTH = "month"
        const val HALF = "half"
        const val CONTRACT_IDS = "contractIds"
        const val INVOICE_DATE = "invoiceDate"
        const val DESCRIPTION = "description"
        const val LINES = "lines"
        const val LINE_NO = "lineNo"
        const val BILLABLE_HOURS = "billableHours"
        const val REASON = "reason"
        const val BILLS_FIELD = "bills"
        const val ID = "id"
        const val VERSION = "version"

        /** BR-BIL-007, BR-BIL-008: nothing is billed before the first IVA rate on record. */
        val MIN_DATE: LocalDate = LocalDate.of(2026, 1, 1)
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        val MONTH_FORMAT = Regex("^\\d{4}-\\d{2}$")
        const val MAX_DAYS = 366L
        const val MAX_EXTRA_HOURS = 24_000L
        const val MAX_REFERENCE = 60
        const val MAX_CONTRACTS = 200
        const val MAX_DESCRIPTION = 200
        const val MAX_LINES = 200
        const val MAX_BILLABLE = 1_000_000_000L
        const val MIN_REASON = 5
        const val MAX_REASON = 200
        const val MAX_REVIEW = 100
    }
}
