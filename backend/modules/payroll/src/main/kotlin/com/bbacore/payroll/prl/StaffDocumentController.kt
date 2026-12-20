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
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-PRL-056..059: the staff documents (BR-PRL-047). */
@RestController
@RequestMapping(PayChangeController.PATH)
@Tag(name = "PRL")
internal class StaffDocumentController(
    private val documents: StaffDocumentService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("dateFrom", "createdAt", "resolvedAt", "employeeCode"),
            defaultSort = listOf(SortKey("dateFrom", descending = true)),
            filters = setOf(STATUS, KIND, EMPLOYEE_ID, FROM, TO),
        )

    // ---- UC-PRL-056 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PostMapping("/employees/{id}/staff-documents")
    @Operation(
        operationId = "recordStaffDocument",
        summary = "UC-PRL-056: Record a staff document",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The document, PENDIENTE",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = StaffDocumentResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = StaffDocumentRequest::class))])
    fun record(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fileId = uuid(id)
        val input = readRecording(body)
        return idempotency
            .run(key, "POST", "${PayChangeController.PATH}/employees/$fileId/staff-documents", body, session.userId) {
                val created = documents.record(fileId, input, session)
                Created(201, mapOf(HttpHeaders.ETAG to IfMatch.etag(created.version)), created)
            }.toResponseEntity()
    }

    // ---- UC-PRL-057 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/staff-documents")
    @Operation(operationId = "listStaffDocuments", summary = "UC-PRL-057: List staff documents")
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = DocumentStatus::class)))
    @Parameter(name = KIND, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = DocumentKind::class)))
    @Parameter(name = EMPLOYEE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Overlapping this range: from",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Overlapping this range: to",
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
        description = "`dateFrom`, `createdAt`, `resolvedAt` or `employeeCode`, `-` for descending; default `-dateFrom`",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): StaffDocumentListResponse {
        val parsed = listSpec.parse(request.parameterMap)
        val statuses = parsed.filter(STATUS)
        val kinds = parsed.filter(KIND)
        allowed(statuses, DocumentStatus.entries.map { it.name }, STATUS)
        allowed(kinds, DocumentKind.entries.map { it.name }, KIND)
        return documents.list(
            parsed,
            StaffDocumentService.Filter(
                statuses,
                kinds,
                optionalUuid(parsed.filter(EMPLOYEE_ID), EMPLOYEE_ID),
                date(parsed.filter(FROM), FROM),
                date(parsed.filter(TO), TO),
            ),
        )
    }

    // ---- UC-PRL-058, UC-PRL-059 ---------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.CHANGE_APPROVE)
    @PostMapping("/staff-documents/{id}/approve")
    @Operation(
        operationId = "approveStaffDocument",
        summary = "UC-PRL-058: Approve a staff document",
        responses = [
            ApiResponse(
                responseCode = "200",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = StaffDocumentResponse::class))],
            ),
        ],
    )
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<StaffDocumentResponse> {
        val docId = uuid(id)
        return answer(documents.approve(docId, IfMatch.parse(ifMatch), session))
    }

    @RequiresPermission(PrlPermissions.CHANGE_APPROVE)
    @PostMapping("/staff-documents/{id}/reject")
    @Operation(
        operationId = "rejectStaffDocument",
        summary = "UC-PRL-059: Return a staff document for correction, with a note",
        responses = [
            ApiResponse(
                responseCode = "200",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = StaffDocumentResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ReasonRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<StaffDocumentResponse> {
        val docId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = DecisionNotes.MAX, trim = true, singleLine = true)
        fields.validate()
        if (!DecisionNotes.isValid(checkNotNull(reason))) throw ApiException(PrlErrorCode.PRL_DECISION_NOTE_INVALID)
        return answer(documents.returnForCorrection(docId, version, reason, session))
    }

    // ---- UC-PRL-123 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PutMapping("/staff-documents/{id}")
    @Operation(
        operationId = "updateStaffDocument",
        summary = "UC-PRL-123: Correct a returned staff document and send it again",
        responses = [
            ApiResponse(
                responseCode = "200",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = StaffDocumentResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = StaffDocumentUpdateRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<StaffDocumentResponse> {
        val docId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val input = readSpan(body, documents.kindOf(docId), withKind = false)
        return answer(documents.correct(docId, version, input, session))
    }

    // ---- reading ------------------------------------------------------------------------------------------------------------

    /** UC-PRL-056 E2: `days` is not accepted (`UNKNOWN_FIELD`); the span is checked here, the file's hire date and the overlap by the service. */
    private fun readRecording(body: JsonNode?): StaffDocumentInput = readSpan(body, null, withKind = true)

    /**
     * UC-PRL-056 and UC-PRL-123: with [withKind] the kind is read (a `SUSPENSION` is refused: V338 registers it with the run, BR-PRL-047);
     * without it the document's own [fixed] kind rules and `salaryAdjustment` is read for an `AUSENCIA_SIN_GOCE`.
     */
    private fun readSpan(
        body: JsonNode?,
        fixed: DocumentKind?,
        withKind: Boolean,
    ): StaffDocumentInput {
        val fields =
            if (withKind) {
                JsonBody.of(
                    body,
                    KIND,
                    DATE_FROM,
                    DATE_TO,
                    REFERENCE,
                )
            } else {
                JsonBody.of(body, DATE_FROM, DATE_TO, REFERENCE, SALARY_ADJUSTMENT)
            }
        val extra = mutableListOf<FieldError>()
        val kindText = if (withKind) fields.string(KIND, required = true, maxLength = MAX_CHOICE) else null
        val kind = if (withKind) kindText?.let { text -> DocumentKind.entries.firstOrNull { it.name == text } } else fixed
        if (kindText != null && (kind == null || kind == DocumentKind.SUSPENSION)) {
            extra +=
                FieldError(
                    KIND,
                    FieldErrorCode.NOT_ALLOWED_VALUE,
                    mapOf("allowed" to DocumentKind.entries.filter { it != DocumentKind.SUSPENSION }.map { it.name }),
                )
        }
        val from = fields.date(DATE_FROM)
        val to =
            if (kind == DocumentKind.CONTRATO &&
                (body!!.get(DATE_TO) == null || body.get(DATE_TO).isNull)
            ) {
                null
            } else {
                fields.date(DATE_TO)
            }
        val reference =
            fields.string(REFERENCE, required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true, minLength = MIN_REFERENCE)
        if (from != null && to != null) {
            if (to < from || to.toEpochDay() - from.toEpochDay() + 1 > MAX_SPAN_DAYS) {
                extra += FieldError(DATE_TO, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to from.toString()))
            }
        }
        val given = !withKind && body?.get(SALARY_ADJUSTMENT)?.isNull == false
        val adjustment = if (given && kind == DocumentKind.AUSENCIA_SIN_GOCE) fields.integer(SALARY_ADJUSTMENT, 0, MAX_ADJUSTMENT) else null
        if (given && kind != DocumentKind.AUSENCIA_SIN_GOCE) extra += FieldError(SALARY_ADJUSTMENT, FieldErrorCode.UNKNOWN_FIELD)
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return StaffDocumentInput(checkNotNull(kind), checkNotNull(from), to, checkNotNull(reference), adjustment)
    }

    private fun answer(document: StaffDocumentResponse): ResponseEntity<StaffDocumentResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(document.version)).body(document)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun allowed(
        values: List<String>,
        allowed: List<String>,
        param: String,
    ) {
        if (values.any { it !in allowed }) throw invalid(param)
    }

    private fun optionalUuid(
        values: List<String>,
        param: String,
    ): UUID? {
        if (values.size > 1) throw invalid(param)
        return values.singleOrNull()?.let { JsonBody.parseUuid(it) ?: throw invalid(param) }
    }

    private fun date(
        values: List<String>,
        param: String,
    ): LocalDate? {
        if (values.size > 1) throw invalid(param)
        return values.singleOrNull()?.let { text ->
            if (!ISO_DATE.matches(text)) throw invalid(param)
            runCatching { LocalDate.parse(text) }.getOrNull() ?: throw invalid(param)
        }
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    companion object {
        private const val STATUS = "status"
        private const val KIND = "kind"
        private const val EMPLOYEE_ID = "employeeId"
        private const val FROM = "from"
        private const val TO = "to"
        private const val DATE_FROM = "dateFrom"
        private const val DATE_TO = "dateTo"
        private const val REFERENCE = "reference"
        private const val REASON = "reason"
        private const val MAX_CHOICE = 30
        private const val MAX_REFERENCE = 60
        private const val MIN_REFERENCE = 3
        private const val SALARY_ADJUSTMENT = "salaryAdjustment"
        private const val MAX_ADJUSTMENT = 100_000_000L
        private const val MAX_SPAN_DAYS = 366L
        private const val IF_MATCH_TEXT = "The document's version as the client read it, quoted: `\"1\"`"
        private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
