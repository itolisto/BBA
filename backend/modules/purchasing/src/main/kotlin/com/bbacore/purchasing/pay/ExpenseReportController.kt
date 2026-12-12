package com.bbacore.purchasing.pay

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
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-PAY-041..046: the expense reports of employee advances (BR-PAY-047, slice 14c-2). */
@RestController
@Tag(name = "PAY")
internal class ExpenseReportController(
    private val reports: ExpenseReportService,
    private val idempotency: Idempotency,
) {
    // UC-PAY-041: offset paging, default `-reportDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("reportDate", "number", "total"),
            defaultSort = listOf(SortKey("reportDate", descending = true)),
            filters = setOf(ADVANCE_ID, FUND_ID, STATUS, FROM, TO, Q),
        )

    @RequiresPermission(PayPermissions.ADVANCE_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listExpenseReports", summary = "UC-PAY-041: List the expense reports of employee advances")
    @Parameter(name = ADVANCE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = FUND_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = ExpenseReportStatus::class)))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Report date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Report date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the GAS number, any case",
        schema = Schema(type = "string", maxLength = MAX_Q),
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
        description = "`reportDate`, `number`, `total`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<ExpenseReportResponse> {
        val list = listSpec.parse(request.parameterMap)
        val advance = single(list, ADVANCE_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(ADVANCE_ID) }
        val fund = single(list, FUND_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(FUND_ID) }
        val statuses =
            list.filter(STATUS).map { value -> ExpenseReportStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        return reports.list(list, ExpenseReportFilter(advance, fund, statuses, from, to, q))
    }

    @RequiresPermission(PayPermissions.ADVANCE_READ)
    @GetMapping("$PATH/{id}")
    @Operation(
        operationId = "getExpenseReport",
        summary = "UC-PAY-042: See an expense report with its receipts and what else settles its advance",
    )
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<ExpenseReportResponse> = answer(reports.get(uuid(id)))

    @RequiresPermission(PayPermissions.EXPENSE_REPORT_CREATE)
    @PostMapping(PATH)
    @Operation(
        operationId = "createExpenseReport",
        summary = "UC-PAY-043: Submit an expense report of an employee advance, for another person to approve",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The report, pending approval",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = ExpenseReportResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ExpenseReportRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        val answer =
            idempotency.run(key, "POST", PATH, body, session.userId) {
                val created = reports.submit(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }
        return answer.toResponseEntity()
    }

    @RequiresPermission(PayPermissions.EXPENSE_REPORT_APPROVE)
    @PostMapping("$PATH/{id}/approve")
    @Operation(
        operationId = "approveExpenseReport",
        summary = "UC-PAY-044: Approve an expense report, which posts its entry and settles its advance",
    )
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ExpenseReportResponse> {
        val reportId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(reports.approve(reportId, version, session))
    }

    @RequiresPermission(PayPermissions.EXPENSE_REPORT_APPROVE)
    @PostMapping("$PATH/{id}/reject")
    @Operation(operationId = "rejectExpenseReport", summary = "UC-PAY-045: Reject an expense report")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ExpenseReportReasonRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ExpenseReportResponse> {
        val reportId = uuid(id)
        val reason = reason(body)
        val version = IfMatch.parse(ifMatch)
        return answer(reports.reject(reportId, version, reason, session))
    }

    @RequiresPermission(PayPermissions.EXPENSE_REPORT_VOID)
    @PostMapping("$PATH/{id}/void")
    @Operation(
        operationId = "voidExpenseReport",
        summary = "UC-PAY-046: Void a posted expense report, not one the caller submitted; its advance is open again",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ExpenseReportReasonRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ExpenseReportResponse> {
        val reportId = uuid(id)
        val reason = reason(body)
        val version = IfMatch.parse(ifMatch)
        return answer(reports.void(reportId, version, reason, session))
    }

    private fun reason(body: JsonNode?): String {
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_TEXT, trim = true)
        fields.validate()
        return checkNotNull(reason)
    }

    /** UC-PAY-043 E2: every fault of the body in one answer. */
    private fun parse(body: JsonNode?): ExpenseReportCommand {
        val fields = JsonBody.of(body, ADVANCE_ID, FUND_ID, VOUCHER_IDS, REPORT_DATE, LINES)
        val extra = mutableListOf<FieldError>()
        val pettyCash = body?.get(FUND_ID)?.isNull == false
        if (pettyCash) return parsePettyCash(body, fields)
        val advance = fields.uuid(ADVANCE_ID)
        val date = fields.date(REPORT_DATE)
        // 0 to 100 receipts: a report with none settles an advance that invoices and refunds emptied.
        val raw = body?.get(LINES)
        val parsed =
            if (raw != null && raw.isArray && raw.size() > MAX_LINES) {
                extra += FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 0, "max" to MAX_LINES))
                null
            } else {
                fields
                    .objects(
                        LINES,
                        MAX_LINES,
                        DESCRIPTION,
                        DOCUMENT_REF,
                        DOCUMENT_DATE,
                        ISSUER_NAME,
                        ACCOUNT_ID,
                        BRANCH_ID,
                        COST_CENTER_ID,
                        BUSINESS_LINE_ID,
                        PROJECT_ID,
                        AMOUNT,
                    )?.map { line ->
                        RawLine(
                            description =
                                line.string(
                                    DESCRIPTION,
                                    required = true,
                                    maxLength = MAX_DESCRIPTION,
                                    trim = true,
                                    singleLine = true,
                                ),
                            documentRef =
                                line.string(
                                    DOCUMENT_REF,
                                    required = true,
                                    maxLength = MAX_DOCUMENT_REF,
                                    trim = true,
                                    singleLine = true,
                                ),
                            documentDate = line.date(DOCUMENT_DATE),
                            issuerName = line.string(ISSUER_NAME, required = false, maxLength = MAX_ISSUER, trim = true, singleLine = true),
                            accountId = line.uuid(ACCOUNT_ID),
                            branchId = line.uuid(BRANCH_ID),
                            costCenterId = line.optionalUuid(COST_CENTER_ID),
                            businessLineId = line.optionalUuid(BUSINESS_LINE_ID),
                            projectId = line.optionalUuid(PROJECT_ID),
                            amount = line.integer(AMOUNT, 1, MAX_AMOUNT),
                        )
                    }
            }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return ExpenseReportCommand(
            advanceId = checkNotNull(advance),
            reportDate = checkNotNull(date),
            lines = checkNotNull(parsed).map { it.toLine() },
        )
    }

    /** UC-PAY-043 (a petty-cash report): `fundId`, `voucherIds` and the date; no `advanceId` and no `lines`. */
    private fun parsePettyCash(
        body: JsonNode?,
        fields: JsonBody,
    ): ExpenseReportCommand {
        val extra = mutableListOf<FieldError>()
        val fund = fields.uuid(FUND_ID)
        val date = fields.date(REPORT_DATE)
        if (body?.get(ADVANCE_ID)?.isNull == false) extra += FieldError(ADVANCE_ID, FieldErrorCode.NOT_ALLOWED_VALUE)
        if (body?.get(LINES)?.isNull == false) extra += FieldError(LINES, FieldErrorCode.NOT_ALLOWED_VALUE)
        val raw = body?.get(VOUCHER_IDS)
        val ids = mutableListOf<UUID>()
        if (raw == null || raw.isNull) {
            extra += FieldError(VOUCHER_IDS, FieldErrorCode.REQUIRED)
        } else if (!raw.isArray || raw.size() !in 1..MAX_VOUCHERS) {
            extra += FieldError(VOUCHER_IDS, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_VOUCHERS))
        } else {
            raw.forEachIndexed { index, item ->
                val id = if (item.isString) JsonBody.parseUuid(item.asString()) else null
                if (id == null) {
                    extra += FieldError("$VOUCHER_IDS[$index]", FieldErrorCode.INVALID_FORMAT)
                } else if (id in ids) {
                    extra += FieldError("$VOUCHER_IDS[$index]", FieldErrorCode.NOT_UNIQUE)
                } else {
                    ids += id
                }
            }
        }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return ExpenseReportCommand(
            advanceId = null,
            reportDate = checkNotNull(date),
            lines = emptyList(),
            fundId = checkNotNull(fund),
            voucherIds = ids,
        )
    }

    /** A receipt as read, each field null when it was faulty (the faults are answered together before it is used). */
    private class RawLine(
        val description: String?,
        val documentRef: String?,
        val documentDate: LocalDate?,
        val issuerName: String?,
        val accountId: UUID?,
        val branchId: UUID?,
        val costCenterId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
        val amount: Long?,
    ) {
        fun toLine() =
            ExpenseReportCommand.Line(
                checkNotNull(description),
                checkNotNull(documentRef),
                checkNotNull(documentDate),
                issuerName,
                checkNotNull(accountId),
                checkNotNull(branchId),
                costCenterId,
                businessLineId,
                projectId,
                checkNotNull(amount),
            )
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

    private fun answer(report: ExpenseReportResponse): ResponseEntity<ExpenseReportResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(report.version)).body(report)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/expense-reports"
        const val ADVANCE_ID = "advanceId"
        const val FUND_ID = "fundId"
        const val VOUCHER_IDS = "voucherIds"
        const val MAX_VOUCHERS = 100
        const val STATUS = "status"
        const val FROM = "from"
        const val TO = "to"
        const val Q = "q"
        const val REPORT_DATE = "reportDate"
        const val LINES = "lines"
        const val DESCRIPTION = "description"
        const val DOCUMENT_REF = "documentRef"
        const val DOCUMENT_DATE = "documentDate"
        const val ISSUER_NAME = "issuerName"
        const val ACCOUNT_ID = "accountId"
        const val BRANCH_ID = "branchId"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val PROJECT_ID = "projectId"
        const val AMOUNT = "amount"
        const val REASON = "reason"
        const val MAX_Q = 50
        const val MAX_TEXT = 500
        const val MAX_LINES = 100
        const val MAX_DESCRIPTION = 200
        const val MAX_DOCUMENT_REF = 60
        const val MAX_ISSUER = 120
        const val MAX_AMOUNT = 1_000_000_000_000L
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
