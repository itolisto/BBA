package com.bbacore.association.aso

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
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.JsonNodeFactory
import java.time.Clock
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * The HR lots (BR-ASO-024 to BR-ASO-028): UC-ASO-060 (preview), 061 (issue), 062 (list), 063 (the file's link), 064 (send), 065 and 074
 * (the return's confirm and ask), 066 (apply), 067, 068 and 076 (cancel: request, approve, reject), 075 (a lot).
 */
@RestController
@RequestMapping("/api/v1/association/deduction-lots")
@Tag(name = "ASO")
internal class AssociationLotController(
    private val lots: AssociationLotService,
    private val returns: AssociationLotReturnService,
    private val applies: AssociationLotApplyService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("month", "number", "status", "rowCount", "expectedTotal", "createdAt"),
            defaultSort = listOf(SortKey("month", true), SortKey("number", true)),
            filters = setOf(MONTH, STATUS),
        )

    @RequiresPermission(AsoPermissions.LOT_READ)
    @GetMapping("/preview")
    @Operation(operationId = "previewAssociationLot", summary = "UC-ASO-060: The month's lot as it would be issued now")
    fun preview(
        request: HttpServletRequest,
        @Parameter(description = "`YYYY-MM`, from 2000-01 to 2100-12", required = true)
        @RequestParam(name = MONTH, required = false) month: String?,
    ): AssociationLotPreviewResponse {
        request.parameterMap.keys
            .sorted()
            .firstOrNull { it != MONTH }
            ?.let { throw AsoHttp.invalid(it) }
        val errors = mutableListOf<FieldError>()
        val checked = month(month, errors, required = true)
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return lots.preview(checkNotNull(checked))
    }

    @RequiresPermission(AsoPermissions.LOT_CREATE)
    @PostMapping
    @Operation(
        operationId = "createAssociationLot",
        summary = "UC-ASO-061: Issue the month's lot of discounts for HR: the rows are frozen and the XLSX built",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The lot, numbered `RH-YYYY-NNNNNN`, `EMITIDO`; its `ETag` is the `If-Match` of its next move",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = AssociationLotResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AssociationLotIssueRequest::class))])
    fun issue(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, MONTH, LOANS)
        val extra = mutableListOf<FieldError>()
        val month = month(fields.string(MONTH, required = true, maxLength = MONTH_LENGTH), extra, required = false)
        val items = fields.objects(LOANS, MAX_LOANS, LOAN_ID, VERSION, INSTALMENT, EXPECTED)
        if (items != null && items.isEmpty()) extra += FieldError(LOANS, FieldErrorCode.TOO_SHORT, mapOf("min" to 1))
        val loans =
            items?.mapIndexedNotNull { index, item ->
                val id = item.uuid(LOAN_ID)
                val version = item.integer(VERSION, min = 1, max = Long.MAX_VALUE)
                val instalment = item.integer(INSTALMENT, min = 1, max = MAX_INSTALMENT)
                val expected = item.integer(EXPECTED, min = 0, max = MAX_AMOUNT)
                if (id == null || version == null || instalment == null || expected == null) {
                    null
                } else {
                    AssociationLotIssueLoan(id, version, instalment.toInt(), expected)
                }
            } ?: emptyList()
        loans.groupBy { it.loanId }.filter { it.value.size > 1 }.keys.forEach { dup ->
            extra += FieldError("$LOANS[${loans.indexOfLast { it.loanId == dup }}].$LOAN_ID", FieldErrorCode.NOT_UNIQUE)
        }
        AsoHttp.refuse(fields, extra)
        val command = AssociationLotIssueRequest(checkNotNull(month), loans)
        return idempotency
            .run(key, "POST", BASE, body, session.userId) {
                val lot = lots.issue(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$BASE/${lot.id}", HttpHeaders.ETAG to IfMatch.etag(lot.version)),
                    lot,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(AsoPermissions.LOT_READ)
    @GetMapping
    @Operation(operationId = "listAssociationLots", summary = "UC-ASO-062: The HR lots, newest month first")
    @Parameter(name = MONTH, `in` = ParameterIn.QUERY, description = "`YYYY-MM`", schema = Schema(type = "string"))
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(allowableValues = ["EMITIDO", "ENVIADO", "APLICADO", "ANULADO"])),
    )
    @Parameter(
        name = "page",
        `in` = ParameterIn.QUERY,
        description = "1-based",
        schema = Schema(type = "integer", minimum = "1", defaultValue = "1"),
    )
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description =
            "`month`, `number`, `status`, `rowCount`, `expectedTotal`, `createdAt`, with " +
                "`-` for descending; default `-month,-number`, then the id",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): AssociationLotListResponse {
        val list = listSpec.parse(request.parameterMap)
        val months = list.filter(MONTH)
        if (months.size > 1) throw AsoHttp.invalid(MONTH)
        val month =
            months.singleOrNull()?.also {
                if (!MONTH_FORMAT.matches(it) ||
                    it.take(4).toInt() !in YEARS
                ) {
                    throw AsoHttp.invalid(MONTH)
                }
            }
        val statuses = list.filter(STATUS)
        if (statuses.any { it !in STATUSES }) throw AsoHttp.invalid(STATUS)
        return lots.list(list, LotFilter(month, statuses.distinct()))
    }

    @RequiresPermission(AsoPermissions.LOT_READ)
    @GetMapping("/{id}")
    @Operation(operationId = "getAssociationLot", summary = "UC-ASO-075: One HR lot: its rows, returns, cancellation, payments and history")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<AssociationLotResponse> = etag(lots.get(AsoHttp.uuid(id)))

    @RequiresPermission(AsoPermissions.LOT_READ)
    @GetMapping("/{id}/file")
    @Operation(operationId = "getAssociationLotFile", summary = "UC-ASO-063: A fresh link to the lot's XLSX")
    fun file(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): AssociationLotFileResponse = lots.file(AsoHttp.uuid(id))

    @RequiresPermission(AsoPermissions.LOT_CREATE)
    @PostMapping("/{id}/send")
    @Operation(operationId = "sendAssociationLot", summary = "UC-ASO-064: Record that the lot's file was sent to HR")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AssociationLotSendRequest::class))])
    fun send(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationLotResponse> {
        val lotId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REFERENCE)
        val reference = fields.string(REFERENCE, required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true)
        AsoHttp.refuse(fields, emptyList())
        return etag(lots.send(lotId, version, checkNotNull(reference), session))
    }

    @RequiresPermission(AsoPermissions.LOT_CREATE)
    @PostMapping("/{id}/returns/upload")
    @Operation(operationId = "askAssociationLotReturnUpload", summary = "UC-ASO-074: Ask to upload HR's return")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AssociationLotUploadRequest::class))])
    fun askUpload(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationLotUploadResponse> {
        val lotId = AsoHttp.uuid(id)
        val fields = JsonBody.of(body, CONTENT_TYPE, SIZE)
        val type = fields.string(CONTENT_TYPE, required = true, maxLength = MAX_CONTENT_TYPE, singleLine = true)
        val size = fields.integer(SIZE, min = 1, max = Long.MAX_VALUE)
        AsoHttp.refuse(fields, emptyList())
        return ResponseEntity.status(HttpStatus.CREATED).body(returns.askUpload(lotId, checkNotNull(type), checkNotNull(size), session))
    }

    @RequiresPermission(AsoPermissions.LOT_CREATE)
    @PostMapping("/{id}/returns")
    @Operation(operationId = "confirmAssociationLotReturn", summary = "UC-ASO-065: Confirm HR's return: the file is read, kept and checked")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AssociationLotReturnRequest::class))])
    fun confirmReturn(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val lotId = AsoHttp.uuid(id)
        val fields = JsonBody.of(body, UPLOAD_ID, ENTRY_REFERENCE, ENTRY_DATE, ENTRY_TOTAL)
        val upload = fields.uuid(UPLOAD_ID)
        val reference = fields.string(ENTRY_REFERENCE, required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true)
        val date = fields.date(ENTRY_DATE)
        val total = fields.integer(ENTRY_TOTAL, min = 0, max = MAX_AMOUNT)
        val extra = mutableListOf<FieldError>()
        if (date != null && date.isAfter(clock.today())) extra += FieldError(ENTRY_DATE, FieldErrorCode.OUT_OF_RANGE)
        AsoHttp.refuse(fields, extra)
        val command = AssociationLotReturnRequest(checkNotNull(upload), checkNotNull(reference), checkNotNull(date), checkNotNull(total))
        return idempotency
            .run(key, "POST", "$BASE/$lotId/returns", body, session.userId) {
                val answer = returns.confirm(lotId, command, session)
                Created(201, mapOf(HttpHeaders.LOCATION to "$BASE/$lotId"), answer)
            }.toResponseEntity()
    }

    @RequiresPermission(AsoPermissions.LOT_CREATE)
    @PostMapping("/{id}/apply")
    @Operation(operationId = "applyAssociationLot", summary = "UC-ASO-066: Apply the lot's last clean return: one payment per loan")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AssociationLotApplyRequest::class))])
    fun apply(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val lotId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, CONFIRM_TOTAL)
        val total = fields.integer(CONFIRM_TOTAL, min = 0, max = MAX_AMOUNT)
        AsoHttp.refuse(fields, emptyList())
        return idempotency
            .run(key, "POST", "$BASE/$lotId/apply", body, session.userId) {
                val lot = applies.apply(lotId, version, checkNotNull(total), session)
                Created(200, mapOf(HttpHeaders.ETAG to IfMatch.etag(lot.version)), lot)
            }.toResponseEntity()
    }

    @RequiresPermission(AsoPermissions.LOT_CANCEL)
    @PostMapping("/{id}/cancel")
    @Operation(operationId = "requestAssociationLotCancel", summary = "UC-ASO-067: Ask to cancel a lot that is not applied")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AssociationLotCancelRequest::class))])
    fun requestCancel(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationLotResponse> {
        val lotId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason =
            fields.string(
                REASON,
                required = true,
                maxLength = MAX_REASON,
                trim = true,
                singleLine = true,
                minLength = MIN_CANCEL_REASON,
            )
        AsoHttp.refuse(fields, emptyList())
        return etag(lots.requestCancel(lotId, version, checkNotNull(reason), session))
    }

    @RequiresPermission(AsoPermissions.LOT_APPROVE)
    @PostMapping("/{id}/cancel/approve")
    @Operation(
        operationId = "approveAssociationLotCancel",
        summary = "UC-ASO-068: Approve a lot's cancellation (another person than the requester)",
    )
    fun approveCancel(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationLotResponse> {
        val lotId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        // The body is empty: no body is an empty one; a field is refused.
        AsoHttp.refuse(JsonBody.of(body ?: JsonNodeFactory.instance.objectNode()), emptyList())
        return etag(lots.approveCancel(lotId, version, session))
    }

    @RequiresPermission(AsoPermissions.LOT_APPROVE)
    @PostMapping("/{id}/cancel/reject")
    @Operation(
        operationId = "rejectAssociationLotCancel",
        summary = "UC-ASO-076: Reject a lot's cancellation (another person than the requester)",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AssociationLotRejectCancelRequest::class))])
    fun rejectCancel(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AssociationLotResponse> {
        val lotId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true)
        AsoHttp.refuse(fields, emptyList())
        return etag(lots.rejectCancel(lotId, version, checkNotNull(reason), session))
    }

    private fun etag(lot: AssociationLotResponse): ResponseEntity<AssociationLotResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(lot.version)).body(lot)

    /** A month `YYYY-MM` from 2000-01 to 2100-12: a malformed text is `INVALID_FORMAT`, a year outside the range `OUT_OF_RANGE`. */
    private fun month(
        text: String?,
        errors: MutableList<FieldError>,
        required: Boolean,
    ): String? {
        val value = text?.trim()
        if (value.isNullOrEmpty()) return null.also { if (required) errors += FieldError(MONTH, FieldErrorCode.REQUIRED) }
        if (!MONTH_FORMAT.matches(value)) return null.also { errors += FieldError(MONTH, FieldErrorCode.INVALID_FORMAT) }
        if (value.take(4).toInt() !in YEARS) return null.also { errors += FieldError(MONTH, FieldErrorCode.OUT_OF_RANGE) }
        return value
    }

    private companion object {
        const val BASE = "/api/v1/association/deduction-lots"
        const val MONTH = "month"
        const val STATUS = "status"
        const val LOANS = "loans"
        const val LOAN_ID = "loanId"
        const val VERSION = "version"
        const val INSTALMENT = "instalment"
        const val EXPECTED = "expected"
        const val REFERENCE = "reference"
        const val REASON = "reason"
        const val CONTENT_TYPE = "contentType"
        const val SIZE = "size"
        const val UPLOAD_ID = "uploadId"
        const val ENTRY_REFERENCE = "payrollEntryReference"
        const val ENTRY_DATE = "payrollEntryDate"
        const val ENTRY_TOTAL = "payrollEntryTotal"
        const val CONFIRM_TOTAL = "confirmTotal"
        const val MONTH_LENGTH = 20
        const val MAX_LOANS = 2_000
        const val MAX_INSTALMENT = 1_000L
        const val MAX_AMOUNT = 1_000_000_000_000L
        const val MAX_REFERENCE = 80
        const val MAX_REASON = 300
        const val MIN_CANCEL_REASON = 5
        const val MAX_CONTENT_TYPE = 120
        val MONTH_FORMAT = Regex("[0-9]{4}-(0[1-9]|1[0-2])")
        val YEARS = 2000..2100
        val STATUSES = listOf("EMITIDO", "ENVIADO", "APLICADO", "ANULADO")
    }
}
