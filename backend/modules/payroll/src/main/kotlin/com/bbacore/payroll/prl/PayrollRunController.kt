package com.bbacore.payroll.prl

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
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
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-PRL-017..025: the payroll runs (BR-PRL-030..032). */
@RestController
@RequestMapping(PayrollRunController.PATH)
@Tag(name = "PRL")
internal class PayrollRunController(
    private val runs: PayrollRunService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("number", "periodStart"),
            defaultSort = listOf(SortKey("number", descending = true)),
            filters = setOf(PayrollRunService.STATUS, PayrollRunService.KIND, PayrollRunService.PERIOD_ID, PayrollRunService.YEAR),
        )

    // ---- UC-PRL-017 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PREPARE)
    @PostMapping
    @Operation(
        operationId = "preparePayrollRun",
        summary = "UC-PRL-017: Prepare a payroll run",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The run in draft",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = PayrollRunResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PayrollRunRequest::class))])
    fun prepare(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, PERIOD_ID, KIND, FREQUENCY, ADJUSTMENTS, AGUINALDO_PART, EMPLOYEES)
        val extra = mutableListOf<FieldError>()
        val periodId = fields.uuid(PERIOD_ID)
        val kind = choice(fields, KIND, RunKind.entries.map { it.name }, extra)?.let(RunKind::valueOf)
        val frequency = choice(fields, FREQUENCY, PayFrequency.entries.map { it.name }, extra)?.let(PayFrequency::valueOf)
        var adjustments: List<RunAdjustmentRequest>? = null
        if (kind == RunKind.COMPLEMENTARIA) {
            val items = fields.objects(ADJUSTMENTS, MAX_ADJUSTMENTS, EMPLOYEE_ID, AMOUNT, REASON)
            if (items != null && items.isEmpty()) {
                extra += FieldError(ADJUSTMENTS, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_ADJUSTMENTS))
            }
            adjustments =
                items.orEmpty().mapIndexedNotNull { index, item ->
                    val employee = item.uuid(EMPLOYEE_ID)
                    val amount = item.integer(AMOUNT, 1, MAX_AMOUNT)
                    val reason = item.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true)
                    if (employee == null || amount == null || reason == null) null else RunAdjustmentRequest(employee, amount, reason)
                }
        } else if (fields.has(ADJUSTMENTS)) {
            extra += FieldError(ADJUSTMENTS, FieldErrorCode.NOT_ALLOWED_VALUE)
        }
        // BR-PRL-036: the aguinaldo's part (the whole by default) and, for a half, the employees chosen; nothing of either elsewhere.
        var part: AguinaldoPart? = null
        var employees: List<RunEmployeeChoice>? = null
        if (kind == RunKind.AGUINALDO) {
            if (fields.has(AGUINALDO_PART)) {
                part = choice(fields, AGUINALDO_PART, AguinaldoPart.entries.map { it.name }, extra)?.let(AguinaldoPart::valueOf)
            }
            val half = part == AguinaldoPart.FIRST_HALF || part == AguinaldoPart.SECOND_HALF
            if (half) {
                val items = fields.objects(EMPLOYEES, MAX_ADJUSTMENTS, EMPLOYEE_ID)
                if (items != null && items.isEmpty()) {
                    extra += FieldError(EMPLOYEES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_ADJUSTMENTS))
                }
                employees = items.orEmpty().mapNotNull { item -> item.uuid(EMPLOYEE_ID)?.let { RunEmployeeChoice(it) } }
            } else if (fields.has(EMPLOYEES)) {
                extra += FieldError(EMPLOYEES, FieldErrorCode.NOT_ALLOWED_VALUE)
            }
        } else {
            if (fields.has(AGUINALDO_PART)) extra += FieldError(AGUINALDO_PART, FieldErrorCode.NOT_ALLOWED_VALUE)
            if (fields.has(EMPLOYEES)) extra += FieldError(EMPLOYEES, FieldErrorCode.NOT_ALLOWED_VALUE)
        }
        refuse(fields, extra) // E2
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val created =
                    runs.create(
                        PayrollRunRequest(
                            checkNotNull(periodId),
                            checkNotNull(kind),
                            checkNotNull(frequency),
                            adjustments,
                            part,
                            employees,
                        ),
                        session,
                    )
                Created(
                    201,
                    mapOf(HttpHeaders.ETAG to IfMatch.etag(created.version), HttpHeaders.LOCATION to "$PATH/${created.id}"),
                    created,
                )
            }.toResponseEntity()
    }

    // ---- UC-PRL-018 ---------------------------------------------------------------------------------------------------------

    @AuthenticatedOnly
    @GetMapping
    @Operation(operationId = "listPayrollRuns", summary = "UC-PRL-018: List payroll runs (payroll.read)")
    @Parameter(
        name = PayrollRunService.STATUS,
        `in` = ParameterIn.QUERY,
        array = ArraySchema(schema = Schema(implementation = RunStatus::class)),
    )
    @Parameter(
        name = PayrollRunService.KIND,
        `in` = ParameterIn.QUERY,
        array = ArraySchema(schema = Schema(implementation = RunKind::class)),
    )
    @Parameter(name = PayrollRunService.PERIOD_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = PayrollRunService.YEAR, `in` = ParameterIn.QUERY, schema = Schema(type = "integer"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`number` or `periodStart`, `-` for descending; default `-number`, then id",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): PayrollRunListResponse {
        val parsed = listSpec.parse(request.parameterMap)
        if (parsed.filter(PayrollRunService.STATUS).any { it !in RunStatus.entries.map(RunStatus::name) }) {
            throw invalid(PayrollRunService.STATUS)
        }
        if (parsed.filter(PayrollRunService.KIND).any { it !in RunKind.entries.map(RunKind::name) }) throw invalid(PayrollRunService.KIND)
        parsed.filter(PayrollRunService.PERIOD_ID).let { values ->
            if (values.size > 1 || values.any { JsonBody.parseUuid(it) == null }) throw invalid(PayrollRunService.PERIOD_ID)
        }
        parsed.filter(PayrollRunService.YEAR).let { values ->
            if (values.size > 1 || values.any { !YEAR_FORMAT.matches(it) }) throw invalid(PayrollRunService.YEAR)
        }
        return runs.list(parsed, session)
    }

    // ---- UC-PRL-019 ---------------------------------------------------------------------------------------------------------

    @AuthenticatedOnly
    @GetMapping("/{id}")
    @Operation(operationId = "getPayrollRun", summary = "UC-PRL-019: See a payroll run (payroll.read)")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollRunResponse> = answer(runs.get(uuid(id), session))

    // ---- UC-PRL-020 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PREPARE)
    @PostMapping("/{id}/recompute")
    @Operation(operationId = "recomputePayrollRun", summary = "UC-PRL-020: Recompute a draft payroll run")
    fun recompute(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = RUN_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollRunResponse> = answer(runs.recompute(uuid(id), IfMatch.parse(ifMatch), session))

    // ---- UC-PRL-021 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PREPARE)
    @PostMapping("/{id}/submit")
    @Operation(operationId = "submitPayrollRun", summary = "UC-PRL-021: Submit a payroll run for review and approval")
    fun submit(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = RUN_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollRunResponse> = answer(runs.submit(uuid(id), IfMatch.parse(ifMatch), session))

    // ---- UC-PRL-048 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.REVIEW)
    @PostMapping("/{id}/review")
    @Operation(operationId = "reviewPayrollRun", summary = "UC-PRL-048: Review a submitted payroll run (the accountant's validation)")
    fun review(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = RUN_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollRunResponse> = answer(runs.review(uuid(id), IfMatch.parse(ifMatch), session))

    // ---- UC-PRL-022 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.APPROVE)
    @PostMapping("/{id}/approve")
    @Operation(operationId = "approvePayrollRun", summary = "UC-PRL-022: Approve a reviewed payroll run (Gerencia's final step)")
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = RUN_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollRunResponse> = answer(runs.approve(uuid(id), IfMatch.parse(ifMatch), session))

    // ---- UC-PRL-049 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.CLOSE)
    @PostMapping("/{id}/close")
    @Operation(
        operationId = "closePayrollRun",
        summary = "UC-PRL-049: Close an approved payroll run, posting its entry PL",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The run, now closed, with its entry",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = PayrollRunResponse::class))],
            ),
        ],
    )
    fun close(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = RUN_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val runId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return idempotency
            .run(key, "POST", "$PATH/$runId/close", null, session.userId) {
                val run = runs.close(runId, version, session)
                Created(200, mapOf(HttpHeaders.ETAG to IfMatch.etag(run.version)), run)
            }.toResponseEntity()
    }

    // ---- UC-PRL-023 ---------------------------------------------------------------------------------------------------------

    // E1: the permission depends on the run's status (`payroll.review` from EN_REVISION, `payroll.approve` from VALIDADA), so the
    // service checks it, as a supplier's rejection does.
    @AuthenticatedOnly
    @PostMapping("/{id}/reject")
    @Operation(operationId = "rejectPayrollRun", summary = "UC-PRL-023: Return a payroll run to draft with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PayrollRunReasonRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = RUN_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollRunResponse> {
        val runId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(runs.reject(runId, version, reason(body), session))
    }

    // ---- UC-PRL-024 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.PREPARE)
    @PostMapping("/{id}/discard")
    @Operation(operationId = "discardPayrollRun", summary = "UC-PRL-024: Discard a draft payroll run")
    fun discard(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = RUN_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollRunResponse> = answer(runs.discard(uuid(id), IfMatch.parse(ifMatch), session))

    // ---- UC-PRL-025 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.VOID)
    @PostMapping("/{id}/void")
    @Operation(operationId = "voidPayrollRun", summary = "UC-PRL-025: Void an approved or closed, unpaid payroll run")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PayrollRunReasonRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = RUN_IF_MATCH, required = true) @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch:
            String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollRunResponse> {
        val runId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(runs.void(runId, version, reason(body), session))
    }

    // ---- reading ------------------------------------------------------------------------------------------------------------

    private fun reason(body: JsonNode?): String {
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_VOID_REASON, trim = true, singleLine = true)
        fields.validate() // E2
        return checkNotNull(reason)
    }

    private fun choice(
        fields: JsonBody,
        field: String,
        allowed: List<String>,
        extra: MutableList<FieldError>,
    ): String? {
        val text = fields.string(field, required = true, maxLength = MAX_CHOICE) ?: return null
        if (text in allowed) return text
        extra += FieldError(field, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to allowed))
        return null
    }

    private fun refuse(
        fields: JsonBody,
        extra: List<FieldError>,
    ) {
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    private fun answer(run: PayrollRunResponse): ResponseEntity<PayrollRunResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(run.version)).body(run)

    /** A path id that is not a UUID names nothing of the company. */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    companion object {
        const val PATH = "/api/v1/payroll/runs"
        private const val PERIOD_ID = "periodId"
        private const val KIND = "kind"
        private const val FREQUENCY = "frequency"
        private const val ADJUSTMENTS = "adjustments"
        private const val AGUINALDO_PART = "aguinaldoPart"
        private const val EMPLOYEES = "employees"
        private const val EMPLOYEE_ID = "employeeId"
        private const val AMOUNT = "amount"
        private const val REASON = "reason"
        private const val MAX_ADJUSTMENTS = 500
        private const val MAX_AMOUNT = 100_000_000L
        private const val MAX_REASON = 200
        private const val MAX_VOID_REASON = 500
        private const val MAX_CHOICE = 20
        private const val RUN_IF_MATCH = "The run's version as the client read it, quoted: `\"3\"`"
        private val YEAR_FORMAT = Regex("^[0-9]{4}$")
    }
}
