package com.bbacore.reporting.rep

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.reporting.fin.RepPermissions
import io.swagger.v3.oas.annotations.Hidden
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
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-REP-010..015, UC-REP-023 and UC-REP-024: the budget's versions (BR-REP-014..018). Read under `budget.read`, prepared and
 * submitted under `budget.prepare`, approved or rejected under `budget.approve`.
 */
@RestController
@Tag(name = "REP")
internal class BudgetController(
    private val budgets: BudgetService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-REP-010: not paged (a year's versions are few); default `-number`, the number unique in the year.
    private val listSpec =
        ListSpec(
            sortable = setOf(NUMBER),
            defaultSort = listOf(SortKey(NUMBER, descending = true)),
            filters = setOf(YEAR, ACCOUNT_ID),
            paged = false,
        )

    @RequiresPermission(RepPermissions.BUDGET_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listBudgetVersions", summary = "UC-REP-010: A year's budget versions, and the amount in force of one account")
    @Parameter(
        name = YEAR,
        `in` = ParameterIn.QUERY,
        description = "The fiscal year; the current one when absent",
        schema = Schema(type = "integer"),
    )
    @Parameter(
        name = ACCOUNT_ID,
        `in` = ParameterIn.QUERY,
        description = "One account's amount in force",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(name = "sort", `in` = ParameterIn.QUERY, description = "`number`, with `-` for descending", schema = Schema(type = "string"))
    fun list(request: HttpServletRequest): BudgetVersionListResponse {
        val list = listSpec.parse(request.parameterMap)
        val year =
            single(list.filter(YEAR), YEAR)?.let { text -> text.takeIf { YEAR_FORMAT.matches(it) }?.toInt() ?: throw invalid(YEAR) }
                ?: BusinessDate.today(clock).year
        val account = single(list.filter(ACCOUNT_ID), ACCOUNT_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(ACCOUNT_ID) }
        return budgets.list(year, account, list.sort)
    }

    @RequiresPermission(RepPermissions.BUDGET_READ)
    @GetMapping("$PATH/{id}", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getBudgetVersion", summary = "UC-REP-011: See a budget version")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<BudgetVersionResponse> = answer(budgets.get(uuid(id)))

    @Hidden
    @RequiresPermission(RepPermissions.BUDGET_READ)
    @GetMapping("$PATH/{id}", produces = [Csv.MEDIA_TYPE_VALUE])
    fun getCsv(
        @PathVariable id: String,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val (version, csv) = budgets.csv(uuid(id), session)
        return csv.toResponse("presupuesto-${version.year}-v${version.number}.csv")
    }

    @RequiresPermission(RepPermissions.BUDGET_PREPARE)
    @PostMapping(PATH)
    @Operation(
        operationId = "createBudgetVersion",
        summary = "UC-REP-012: Create a budget version",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The version created",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = BudgetVersionResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CreateBudgetVersionRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, YEAR, REASON)
        val year = fields.integer(YEAR, MIN_YEAR, MAX_YEAR)
        val reason = fields.string(REASON, required = false, maxLength = MAX_REASON, trim = true, singleLine = true, minLength = MIN_REASON)
        fields.validate()
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val created = budgets.create(checkNotNull(year).toInt(), reason, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(RepPermissions.BUDGET_PREPARE)
    @PutMapping("$PATH/{id}/lines")
    @Operation(operationId = "replaceBudgetLines", summary = "UC-REP-013: Change a draft's lines")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BudgetLinesRequest::class))])
    fun replaceLines(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BudgetVersionResponse> {
        val versionId = uuid(id)
        val lines = parseLines(body)
        val version = IfMatch.parse(ifMatch)
        return answer(budgets.replaceLines(versionId, version, lines, session))
    }

    @AuthenticatedOnly
    @PostMapping("$PATH/{id}/discard")
    @Operation(
        operationId = "discardBudgetVersion",
        summary = "UC-REP-023: Discard a budget draft (its creator with budget.prepare, or a holder of budget.approve)",
    )
    fun discard(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BudgetVersionResponse> {
        val versionId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(budgets.discard(versionId, version, session))
    }

    @RequiresPermission(RepPermissions.BUDGET_PREPARE)
    @PostMapping("$PATH/{id}/submit")
    @Operation(operationId = "submitBudgetVersion", summary = "UC-REP-014: Submit a budget draft for approval (its creator)")
    fun submit(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BudgetVersionResponse> {
        val versionId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(budgets.submit(versionId, version, session))
    }

    @RequiresPermission(RepPermissions.BUDGET_APPROVE)
    @PostMapping("$PATH/{id}/approve")
    @Operation(
        operationId = "approveBudgetVersion",
        summary = "UC-REP-015: Approve a budget version, which replaces the year's version in force (never by its submitter)",
    )
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BudgetVersionResponse> {
        val versionId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(budgets.approve(versionId, version, session))
    }

    @RequiresPermission(RepPermissions.BUDGET_APPROVE)
    @PostMapping("$PATH/{id}/reject")
    @Operation(
        operationId = "rejectBudgetVersion",
        summary = "UC-REP-024: Reject a budget version back to its creator with a reason (never by its submitter)",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BudgetRejectRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<BudgetVersionResponse> {
        val versionId = uuid(id)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REJECT_REASON, trim = true, minLength = MIN_REASON)
        fields.validate()
        val version = IfMatch.parse(ifMatch)
        return answer(budgets.reject(versionId, version, checkNotNull(reason), session))
    }

    // ---- parsing ------------------------------------------------------------------------------------------------------------------

    /**
     * UC-REP-013 E10, E6, E8: at most 2 000 lines (`REP_BUDGET_TOO_MANY_LINES`); each with an account, a cost centre and a business
     * line (the last two optional), and `annual` (an integer within ±12 × 30 000 000 000) or `months` (twelve integers within
     * ±30 000 000 000) or both (`OUT_OF_RANGE`, `INVALID_FORMAT`, `REQUIRED`); a cell twice is `REP_BUDGET_CELL_DUPLICATE`.
     */
    private fun parseLines(body: JsonNode?): List<BudgetLineCommand> {
        val raw = body?.get(LINES)
        if (raw != null && raw.isArray && raw.size() > MAX_LINES) {
            throw ApiException(RepErrorCode.REP_BUDGET_TOO_MANY_LINES, mapOf("max" to MAX_LINES))
        }
        val fields = JsonBody.of(body, LINES)
        val extra = mutableListOf<FieldError>()
        val items = fields.objects(LINES, MAX_LINES, ACCOUNT_ID, COST_CENTER_ID, BUSINESS_LINE_ID, ANNUAL, MONTHS)
        val parsed =
            items?.mapIndexed { index, line ->
                val path = "$LINES[$index]"
                val account = line.uuid(ACCOUNT_ID)
                val costCenter = line.optionalUuid(COST_CENTER_ID)
                val businessLine = line.optionalUuid(BUSINESS_LINE_ID)
                val node = raw?.get(index)
                val annual = annual(node?.get(ANNUAL), "$path.$ANNUAL", extra)
                val months = months(node?.get(MONTHS), "$path.$MONTHS", extra)
                if (annual == null && months == null && node?.get(ANNUAL).let { it == null || it.isNull }) {
                    extra += FieldError("$path.$MONTHS", FieldErrorCode.REQUIRED)
                }
                if (months == null && annual != null && annual != INVALID_AMOUNT) {
                    // The annual-only split: December takes the rest, so it must stay within the month's bound too.
                    val split = BudgetAmounts.equalParts(annual).months
                    if (split.any { it !in -BudgetAmounts.MAX_MONTH..BudgetAmounts.MAX_MONTH }) {
                        extra += FieldError("$path.$ANNUAL", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to -MAX_ANNUAL, "max" to MAX_ANNUAL))
                    }
                }
                if (account != null && annual != INVALID_AMOUNT && months != INVALID) {
                    BudgetLineCommand(BudgetCell(account, costCenter, businessLine), annual, months)
                } else {
                    null
                }
            }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        val commands = checkNotNull(parsed).map { checkNotNull(it) }
        val seen = mutableSetOf<BudgetCell>()
        commands.forEach { line ->
            if (!seen.add(line.cell)) {
                throw ApiException(
                    RepErrorCode.REP_BUDGET_CELL_DUPLICATE,
                    mapOf(
                        "accountId" to line.cell.accountId.toString(),
                        "costCenterId" to line.cell.costCenterId?.toString(),
                        "businessLineId" to line.cell.businessLineId?.toString(),
                    ),
                )
            }
        }
        return commands
    }

    /** Absent or `null`: null. Not an integer within ±[MAX_ANNUAL]: [INVALID_AMOUNT] with its field error. */
    private fun annual(
        value: JsonNode?,
        path: String,
        extra: MutableList<FieldError>,
    ): Long? {
        if (value == null || value.isNull) return null
        if (!value.isIntegralNumber || !value.canConvertToLong()) {
            extra += FieldError(path, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "integer"))
            return INVALID_AMOUNT
        }
        if (value.longValue() !in -MAX_ANNUAL..MAX_ANNUAL) {
            extra += FieldError(path, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to -MAX_ANNUAL, "max" to MAX_ANNUAL))
            return INVALID_AMOUNT
        }
        return value.longValue()
    }

    /** Absent or `null`: null. Not an array of twelve: [INVALID] with `INVALID_FORMAT`; a month not an integer within ±30 000 000 000. */
    private fun months(
        value: JsonNode?,
        path: String,
        extra: MutableList<FieldError>,
    ): List<Long>? {
        if (value == null || value.isNull) return null
        if (!value.isArray || value.size() != BudgetAmounts.MONTHS) {
            extra += FieldError(path, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "array", "size" to BudgetAmounts.MONTHS))
            return INVALID
        }
        var valid = true
        val months =
            value.mapIndexed { m, month ->
                when {
                    !month.isIntegralNumber || !month.canConvertToLong() -> {
                        extra += FieldError("$path[$m]", FieldErrorCode.INVALID_FORMAT, mapOf("format" to "integer"))
                        valid = false
                        0L
                    }
                    month.longValue() !in -BudgetAmounts.MAX_MONTH..BudgetAmounts.MAX_MONTH -> {
                        extra +=
                            FieldError(
                                "$path[$m]",
                                FieldErrorCode.OUT_OF_RANGE,
                                mapOf("min" to -BudgetAmounts.MAX_MONTH, "max" to BudgetAmounts.MAX_MONTH),
                            )
                        valid = false
                        0L
                    }
                    else -> month.longValue()
                }
            }
        return if (valid) months else INVALID
    }

    private fun single(
        values: List<String>,
        name: String,
    ): String? {
        if (values.size > 1) throw invalid(name)
        return values.firstOrNull()?.also { if (JsonBody.hasControlCharacter(it)) throw invalid(name) }
    }

    private fun answer(version: BudgetVersionResponse): ResponseEntity<BudgetVersionResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(version.version)).body(version)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/budget-versions"
        const val IF_MATCH_TEXT = "The version the client read, quoted: `\"1\"`"
        const val NUMBER = "number"
        const val YEAR = "year"
        const val ACCOUNT_ID = "accountId"
        const val REASON = "reason"
        const val LINES = "lines"
        const val ANNUAL = "annual"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val MONTHS = "months"
        const val MIN_YEAR = 1L
        const val MAX_YEAR = 9999L
        const val MIN_REASON = 5
        const val MAX_REASON = 200

        /** UC-REP-024 E3: a rejection's reason, 5 to 500 characters (the engine's bound, `Approvals.reject`). */
        const val MAX_REJECT_REASON = 500
        const val MAX_LINES = 2000

        /** A line sent with its annual amount only: twelve months of at most the month's bound. */
        const val MAX_ANNUAL = BudgetAmounts.MAX_MONTH * BudgetAmounts.MONTHS

        /** An annual amount refused (its error already collected). */
        const val INVALID_AMOUNT = Long.MIN_VALUE
        val YEAR_FORMAT = Regex("^[0-9]{4}$")

        /** A months array refused (its errors already collected). */
        val INVALID: List<Long> = emptyList()
    }
}
