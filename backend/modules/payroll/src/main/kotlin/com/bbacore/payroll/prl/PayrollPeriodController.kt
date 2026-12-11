package com.bbacore.payroll.prl

import com.bbacore.kernel.SortKey
import com.bbacore.payroll.api.AttendanceKind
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
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-PRL-047, UC-PRL-010..016: the pay periods, their attendance and novedades, and their validation (BR-PRL-021..023). */
@RestController
@RequestMapping(PayrollPeriodController.PATH)
@Tag(name = "PRL")
internal class PayrollPeriodController(
    private val periods: PayrollPeriodService,
    private val attendance: AttendanceService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("startDate"),
            defaultSort = listOf(SortKey("startDate", descending = true)),
            filters = setOf(PayrollPeriodService.MONTH, PayrollPeriodService.KIND, PayrollPeriodService.STATUS),
        )

    // ---- UC-PRL-047 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.ATTENDANCE)
    @PostMapping
    @Operation(
        operationId = "openPayrollPeriod",
        summary = "UC-PRL-047: Open a pay period",
        responses = [
            ApiResponse(
                responseCode = "201",
                // One success response for the generated web client: a period that existed answers 200 with the same body and no
                // Location (UC-PRL-047 A1).
                description = "The new period, ABIERTO; `200` with the period as it is, and no `Location`, when it existed",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = PayrollPeriodResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PayrollPeriodRequest::class))])
    fun open(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, KIND, MONTH)
        val extra = mutableListOf<FieldError>()
        val kind = choice(fields, KIND, PayrollPeriodKind.entries.map { it.name }, extra)?.let(PayrollPeriodKind::valueOf)
        val month = month(fields, extra)
        refuse(fields, extra) // E2
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val (period, created) = periods.open(checkNotNull(kind), checkNotNull(month), session)
                val headers = mutableMapOf(HttpHeaders.ETAG to IfMatch.etag(period.version))
                if (created) headers[HttpHeaders.LOCATION] = "$PATH/${period.id}"
                Created(if (created) 201 else 200, headers, period)
            }.toResponseEntity()
    }

    // ---- UC-PRL-010 ---------------------------------------------------------------------------------------------------------

    @AuthenticatedOnly
    @GetMapping
    @Operation(
        operationId = "listPayrollPeriods",
        summary = "UC-PRL-010: List pay periods with their novelty state (payroll.read, payroll.validate or payroll.attendance)",
    )
    @Parameter(name = PayrollPeriodService.MONTH, `in` = ParameterIn.QUERY, description = "`YYYY-MM`", schema = Schema(type = "string"))
    @Parameter(
        name = PayrollPeriodService.KIND,
        `in` = ParameterIn.QUERY,
        array = ArraySchema(schema = Schema(implementation = PayrollPeriodKind::class)),
    )
    @Parameter(
        name = PayrollPeriodService.STATUS,
        `in` = ParameterIn.QUERY,
        array = ArraySchema(schema = Schema(implementation = NoveltyStatus::class)),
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
        description = "`startDate`, `-` for descending; default `-startDate`, then kind",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): PayrollPeriodListResponse {
        periods.mayRead(session, PrlPermissions.READ, PrlPermissions.VALIDATE, PrlPermissions.ATTENDANCE) // E1 before E2
        val parsed = listSpec.parse(request.parameterMap)
        parsed.filter(PayrollPeriodService.MONTH).let { values ->
            if (values.size > 1 || values.any { !MONTH_FORMAT.matches(it) || runCatching { YearMonth.parse(it) }.isFailure }) {
                throw invalid(PayrollPeriodService.MONTH)
            }
        }
        if (parsed.filter(PayrollPeriodService.KIND).any {
                it !in PayrollPeriodKind.entries.map(PayrollPeriodKind::name)
            }
        ) {
            throw invalid(PayrollPeriodService.KIND)
        }
        if (parsed.filter(PayrollPeriodService.STATUS).any { it !in NoveltyStatus.entries.map(NoveltyStatus::name) }) {
            throw invalid(PayrollPeriodService.STATUS)
        }
        return periods.list(parsed, session)
    }

    // ---- UC-PRL-011 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.ATTENDANCE)
    @PostMapping("/{id}/attendance")
    @Operation(
        operationId = "importPayrollAttendance",
        summary = "UC-PRL-011: Import an attendance file for a period",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The import; the period's new version in `periodVersion`",
                content = [Content(schema = Schema(implementation = AttendanceImportResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AttendanceImportRequest::class))])
    fun importAttendance(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val periodId = uuid(id)
        val fields = JsonBody.of(body, FILE_NAME, FILE_SHA256, ROWS)
        val extra = mutableListOf<FieldError>()
        val fileName = fields.string(FILE_NAME, required = true, maxLength = MAX_TEXT, trim = true, singleLine = true)
        val sha = fields.string(FILE_SHA256, required = true, maxLength = SHA_LENGTH, pattern = SHA256)
        val items = fields.objects(ROWS, MAX_ROWS, *ROW_FIELDS)
        if (items != null && items.isEmpty()) extra += FieldError(ROWS, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_ROWS))
        val rows = items.orEmpty().mapIndexed { index, row -> importRow(row, "$ROWS[$index].", extra) }
        refuse(fields, extra) // E2
        return idempotency
            .run(key, "POST", "$PATH/$periodId/attendance", body, session.userId) {
                val created = attendance.import(periodId, checkNotNull(fileName), checkNotNull(sha), rows.map { checkNotNull(it) }, session)
                Created(201, mapOf(HttpHeaders.ETAG to IfMatch.etag(created.periodVersion)), created)
            }.toResponseEntity()
    }

    private fun importRow(
        row: JsonBody,
        prefix: String,
        extra: MutableList<FieldError>,
    ): ImportRow? {
        val employee = row.string(EMPLOYEE_CODE, required = true, maxLength = MAX_CODE, trim = true, singleLine = true)
        val customer = row.string(CUSTOMER_CODE, required = true, maxLength = MAX_CODE, trim = true, singleLine = true)
        val reference = row.string(CONTRACT_REFERENCE, required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true)
        val post = row.integer(POST_NUMBER, 1, MAX_POST)
        val date = row.date(DATE)
        val start = time(row, START, prefix, extra)
        val end = time(row, END, prefix, extra)
        // The range is E4's (HOURS_OUT_OF_RANGE), so any whole number of a sane size is read here.
        val hours = row.integer(HOURS, -MAX_READ, MAX_READ)
        val kind = choiceIn(row, KIND, AttendanceKind.entries.map { it.name }, prefix, extra)?.let(AttendanceKind::valueOf)
        val status = choiceIn(row, STATUS, AttendanceStatus.entries.map { it.name }, prefix, extra)?.let(AttendanceStatus::valueOf)
        val rest = row.patchBoolean(REST_DAY) ?: false
        if (employee == null ||
            customer == null ||
            reference == null ||
            post == null ||
            date == null ||
            hours == null ||
            kind == null ||
            status == null
        ) {
            return null
        }
        return ImportRow(employee, customer, reference, post.toInt(), date, start, end, hours, kind, status, rest)
    }

    // ---- UC-PRL-012 ---------------------------------------------------------------------------------------------------------

    @AuthenticatedOnly
    @GetMapping("/{id}/attendance")
    @Operation(
        operationId = "getPayrollAttendance",
        summary = "UC-PRL-012: See a period's attendance and novedades (payroll.attendance or payroll.validate)",
    )
    fun readAttendance(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A labour file's id", schema = Schema(type = "string", format = "uuid"))
        @RequestParam(name = EMPLOYEE_ID, required = false) employeeId: String?,
        @Parameter(schema = Schema(type = "string", format = "uuid"))
        @RequestParam(name = CONTRACT_LINE_ID, required = false) contractLineId: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollPeriodAttendanceResponse> {
        periods.mayRead(session, PrlPermissions.ATTENDANCE, PrlPermissions.VALIDATE) // E1 before E2
        val periodId = uuid(id)
        val file = employeeId?.let { JsonBody.parseUuid(it) ?: throw invalid(EMPLOYEE_ID) }
        val line = contractLineId?.let { JsonBody.parseUuid(it) ?: throw invalid(CONTRACT_LINE_ID) }
        val read = attendance.read(periodId, file, line, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(read.period.version)).body(read)
    }

    // ---- UC-PRL-013 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.ATTENDANCE)
    @PatchMapping("/{id}/attendance/{rowId}")
    @Operation(operationId = "correctPayrollAttendanceRow", summary = "UC-PRL-013: Correct an attendance row")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AttendanceRowPatch::class))])
    fun correct(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable rowId: String,
        @Parameter(description = "The row's version as the client read it, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AttendanceRowItem> {
        val periodId = uuid(id)
        val row = uuid(rowId)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, HOURS, STATUS, KIND, START, END, REST_DAY, REASON)
        val extra = mutableListOf<FieldError>()
        val hours = if (fields.has(HOURS)) fields.integer(HOURS, -MAX_READ, MAX_READ) else null
        val status =
            if (fields.has(
                    STATUS,
                )
            ) {
                choice(fields, STATUS, AttendanceStatus.entries.map { it.name }, extra)?.let(AttendanceStatus::valueOf)
            } else {
                null
            }
        val kind =
            if (fields.has(
                    KIND,
                )
            ) {
                choice(fields, KIND, AttendanceKind.entries.map { it.name }, extra)?.let(AttendanceKind::valueOf)
            } else {
                null
            }
        val start = fields.patchString(START, nullable = true, maxLength = TIME_LENGTH, pattern = HHMM)
        val end = fields.patchString(END, nullable = true, maxLength = TIME_LENGTH, pattern = HHMM)
        val rest = fields.patchBoolean(REST_DAY)
        val reason = fields.string(REASON, required = true, maxLength = MAX_TEXT, trim = true, singleLine = true)
        refuse(fields, extra) // E2
        val changes =
            RowChanges(
                hours = hours,
                status = status,
                kind = kind,
                start = start?.value?.let(::parseTime),
                clearStart = start != null && start.value == null,
                end = end?.value?.let(::parseTime),
                clearEnd = end != null && end.value == null,
                restDay = rest,
                reason = checkNotNull(reason),
            )
        val saved = attendance.correct(periodId, row, version, changes, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }

    // ---- UC-PRL-014 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.ATTENDANCE)
    @PutMapping("/{id}/novelties/{employeeId}")
    @Operation(operationId = "replacePayrollNovelties", summary = "UC-PRL-014: Record an employee's novedades of a period")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = NoveltiesRequest::class))])
    fun replaceNovelties(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The labour file's id", schema = Schema(type = "string", format = "uuid"))
        @PathVariable employeeId: String,
        @Parameter(description = PERIOD_IF_MATCH, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<NoveltiesResponse> {
        val periodId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, ITEMS)
        val extra = mutableListOf<FieldError>()
        // A labour file's id that is not a UUID is no file of the company (E2).
        val file = JsonBody.parseUuid(employeeId)
        if (file == null) extra += FieldError(AttendanceService.EMPLOYEE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
        val items =
            fields.objects(ITEMS, NoveltyKind.entries.size, KIND, QUANTITY, REASON).orEmpty().mapIndexedNotNull { index, item ->
                val kind = choiceIn(item, KIND, NoveltyKind.entries.map { it.name }, "$ITEMS[$index].", extra)?.let(NoveltyKind::valueOf)
                val quantity = item.integer(QUANTITY, 0, MAX_QUANTITY)
                val reason = item.string(REASON, required = false, maxLength = MAX_TEXT, trim = true, singleLine = true)
                if (kind == null || quantity == null) null else index to NoveltyItem(kind, quantity, reason)
            }
        items.groupBy { it.second.kind }.values.filter { it.size > 1 }.flatMap { it.drop(1) }.forEach { (index, _) ->
            extra += FieldError("$ITEMS[$index].$KIND", FieldErrorCode.NOT_UNIQUE)
        }
        refuse(fields, extra) // E2
        val saved = attendance.replaceNovelties(periodId, checkNotNull(file), version, items.map { it.second }, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.periodVersion)).body(saved)
    }

    // ---- UC-PRL-015 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.VALIDATE)
    @PostMapping("/{id}/validate")
    @Operation(operationId = "validatePayrollPeriod", summary = "UC-PRL-015: Validate a period's novedades")
    fun validate(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = PERIOD_IF_MATCH, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollPeriodResponse> {
        val periodId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(periods.validate(periodId, version, session))
    }

    // ---- UC-PRL-016 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.VALIDATE)
    @PostMapping("/{id}/reopen")
    @Operation(operationId = "reopenPayrollPeriod", summary = "UC-PRL-016: Reopen a validated period with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PayrollReopenRequest::class))])
    fun reopen(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = PERIOD_IF_MATCH, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayrollPeriodResponse> {
        val periodId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_TEXT, trim = true, singleLine = true)
        fields.validate() // E2
        return answer(periods.reopen(periodId, version, checkNotNull(reason), session))
    }

    // ---- reading ------------------------------------------------------------------------------------------------------------

    /** UC-PRL-047 E2: `YYYY-MM` (`INVALID_FORMAT`), from 2000-01 to December of next year in Guatemala (`OUT_OF_RANGE`). */
    private fun month(
        fields: JsonBody,
        extra: MutableList<FieldError>,
    ): YearMonth? {
        val text = fields.string(MONTH, required = true, maxLength = MONTH_LENGTH) ?: return null
        val month = text.takeIf { MONTH_FORMAT.matches(it) }?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
        if (month == null) {
            extra += FieldError(MONTH, FieldErrorCode.INVALID_FORMAT)
            return null
        }
        val last = YearMonth.of(LocalDate.now(clock.withZone(GUATEMALA)).year + 1, DECEMBER)
        if (month < FIRST_MONTH || month > last) {
            extra += FieldError(MONTH, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to FIRST_MONTH.toString(), "max" to last.toString()))
            return null
        }
        return month
    }

    private fun time(
        row: JsonBody,
        field: String,
        prefix: String,
        extra: MutableList<FieldError>,
    ): LocalTime? {
        if (!row.has(field)) return null
        val text = row.patchString(field, nullable = true, maxLength = TIME_LENGTH)?.value ?: return null
        val parsed = text.takeIf { HHMM.matches(it) }?.let(::parseTime)
        if (parsed == null) extra += FieldError("$prefix$field", FieldErrorCode.INVALID_FORMAT)
        return parsed
    }

    private fun parseTime(text: String): LocalTime = LocalTime.parse(text)

    private fun choice(
        fields: JsonBody,
        field: String,
        allowed: List<String>,
        extra: MutableList<FieldError>,
    ): String? = choiceIn(fields, field, allowed, "", extra)

    private fun choiceIn(
        fields: JsonBody,
        field: String,
        allowed: List<String>,
        prefix: String,
        extra: MutableList<FieldError>,
    ): String? {
        val text = fields.string(field, required = true, maxLength = MAX_CHOICE) ?: return null
        if (text in allowed) return text
        extra += FieldError("$prefix$field", FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to allowed))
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

    private fun answer(period: PayrollPeriodResponse): ResponseEntity<PayrollPeriodResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(period.version)).body(period)

    /** A path id that is not a UUID names nothing of the company. */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    companion object {
        const val PATH = "/api/v1/payroll/periods"
        private const val KIND = "kind"
        private const val MONTH = "month"
        private const val STATUS = "status"
        private const val FILE_NAME = "fileName"
        private const val FILE_SHA256 = "fileSha256"
        private const val ROWS = "rows"
        private const val EMPLOYEE_CODE = "employeeCode"
        private const val CUSTOMER_CODE = "customerCode"
        private const val CONTRACT_REFERENCE = "contractReference"
        private const val POST_NUMBER = "postNumber"
        private const val DATE = "date"
        private const val START = "start"
        private const val END = "end"
        private const val HOURS = "hours"
        private const val REST_DAY = "restDay"
        private const val REASON = "reason"
        private const val ITEMS = "items"
        private const val QUANTITY = "quantity"
        private const val EMPLOYEE_ID = "employeeId"
        private const val CONTRACT_LINE_ID = "contractLineId"
        private val ROW_FIELDS =
            arrayOf(EMPLOYEE_CODE, CUSTOMER_CODE, CONTRACT_REFERENCE, POST_NUMBER, DATE, START, END, HOURS, KIND, STATUS, REST_DAY)

        // A row at its fields' maximums is about 355 bytes: 2 500 stay under the platform's 1 MB body limit (UC-PRL-011).
        private const val MAX_ROWS = 2_500
        private const val MAX_TEXT = 200
        private const val MAX_CODE = 20
        private const val MAX_REFERENCE = 40
        private const val MAX_CHOICE = 20
        private const val MAX_POST = 9_999L
        private const val MAX_READ = 1_000_000_000L
        private const val MAX_QUANTITY = 744_000L
        private const val SHA_LENGTH = 64
        private const val TIME_LENGTH = 5
        private const val MONTH_LENGTH = 7
        private const val DECEMBER = 12
        private const val PERIOD_IF_MATCH = "The period's version as the client read it, quoted: `\"3\"`"
        private val FIRST_MONTH = YearMonth.of(2000, 1)
        private val GUATEMALA = ZoneId.of("America/Guatemala")
        private val SHA256 = Regex("^[0-9a-f]{64}$")
        private val MONTH_FORMAT = Regex("^[0-9]{4}-[0-9]{2}$")
        private val HHMM = Regex("^([01][0-9]|2[0-3]):[0-5][0-9]$")
    }
}
