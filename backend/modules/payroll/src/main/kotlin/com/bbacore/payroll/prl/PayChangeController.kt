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

/**
 * UC-PRL-051..055, UC-PRL-120..122: the pay changes, their decision, return and correction and the loans they create (BR-PRL-042, BR-PRL-043, BR-PRL-046). A change's route
 * takes the file's id; its decision and the lists take the change's.
 */
@RestController
@RequestMapping(PayChangeController.PATH)
@Tag(name = "PRL")
internal class PayChangeController(
    private val changes: PayChangeService,
    private val loans: PayLoanService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("createdAt", "effectiveFrom", "resolvedAt", "employeeCode"),
            defaultSort = listOf(SortKey("createdAt", descending = true)),
            filters = setOf(STATUS, KIND, EMPLOYEE_ID, FROM, TO),
        )
    private val loanSpec =
        ListSpec(
            sortable = setOf("createdAt", "balance", "employeeCode"),
            defaultSort = listOf(SortKey("createdAt", descending = true)),
            filters = setOf(STATUS, EMPLOYEE_ID),
        )

    // ---- UC-PRL-051 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PostMapping("/employees/{id}/pay-changes")
    @Operation(
        operationId = "proposePayChange",
        summary = "UC-PRL-051: Propose a pay change",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The change, PENDIENTE with its round (BORRADOR with none when `draft` is true)",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = PayChangeResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PayChangeRequest::class))])
    fun propose(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fileId = uuid(id)
        val input = readProposal(body, null)
        return idempotency
            .run(key, "POST", "$PATH/employees/$fileId/pay-changes", body, session.userId) {
                val created = changes.propose(fileId, input, session)
                Created(201, mapOf(HttpHeaders.ETAG to IfMatch.etag(created.version)), created)
            }.toResponseEntity()
    }

    // ---- UC-PRL-052 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/pay-changes")
    @Operation(operationId = "listPayChanges", summary = "UC-PRL-052: List pay changes")
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = PayChangeStatus::class)))
    @Parameter(name = KIND, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = PayChangeKind::class)))
    @Parameter(name = EMPLOYEE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Effective on or after",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Effective on or before",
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
        description = "`createdAt`, `effectiveFrom`, `resolvedAt` or `employeeCode`, `-` for descending; default `-createdAt`",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): PayChangeListResponse {
        val parsed = listSpec.parse(request.parameterMap)
        val statuses = parsed.filter(STATUS)
        val kinds = parsed.filter(KIND)
        allowed(statuses, PayChangeStatus.entries.map { it.name }, STATUS)
        allowed(kinds, PayChangeKind.entries.map { it.name }, KIND)
        return changes.list(
            parsed,
            PayChangeService.PayChangeFilter(
                statuses,
                kinds,
                optionalUuid(parsed.filter(EMPLOYEE_ID), EMPLOYEE_ID),
                date(parsed.filter(FROM), FROM),
                date(parsed.filter(TO), TO),
            ),
        )
    }

    // ---- UC-PRL-053, UC-PRL-054 ---------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.CHANGE_APPROVE)
    @PostMapping("/pay-changes/{id}/approve")
    @Operation(
        operationId = "approvePayChange",
        summary = "UC-PRL-053: Approve a pay change (a salary is typed back)",
        responses = [
            ApiResponse(
                responseCode = "200",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = PayChangeResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = false, content = [Content(schema = Schema(implementation = PayChangeApproval::class))])
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayChangeResponse> {
        val changeId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(changes.approve(changeId, version, body, session))
    }

    @RequiresPermission(PrlPermissions.CHANGE_APPROVE)
    @PostMapping("/pay-changes/{id}/reject")
    @Operation(
        operationId = "rejectPayChange",
        summary = "UC-PRL-054: Close a pay change unauthorised (\"No autorizada\"), with a note",
        responses = [
            ApiResponse(
                responseCode = "200",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = PayChangeResponse::class))],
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
    ): ResponseEntity<PayChangeResponse> {
        val changeId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = DecisionNotes.MAX, trim = true, singleLine = true)
        fields.validate()
        if (!DecisionNotes.isValid(checkNotNull(reason))) throw ApiException(PrlErrorCode.PRL_DECISION_NOTE_INVALID)
        return answer(changes.decide(changeId, version, PayChangeStatus.RECHAZADO, reason, session))
    }

    // ---- UC-PRL-120 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.CHANGE_APPROVE)
    @PostMapping("/pay-changes/{id}/return")
    @Operation(
        operationId = "returnPayChange",
        summary = "UC-PRL-120: Return a pay change for correction, with a note",
        responses = [
            ApiResponse(
                responseCode = "200",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = PayChangeResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = NoteRequest::class))])
    fun returnChange(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayChangeResponse> {
        val changeId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, NOTE)
        val note = fields.string(NOTE, required = true, maxLength = DecisionNotes.MAX, trim = true, singleLine = true)
        fields.validate()
        if (!DecisionNotes.isValid(checkNotNull(note))) throw ApiException(PrlErrorCode.PRL_DECISION_NOTE_INVALID)
        return answer(changes.decide(changeId, version, PayChangeStatus.DEVUELTA, note, session))
    }

    // ---- UC-PRL-121, UC-PRL-122 ---------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PutMapping("/pay-changes/{id}")
    @Operation(
        operationId = "updatePayChange",
        summary = "UC-PRL-121: Change a pay change: complete a draft or correct a returned one, and send it",
        responses = [
            ApiResponse(
                responseCode = "200",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = PayChangeResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PayChangeUpdateRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayChangeResponse> {
        val changeId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val input = readProposal(body, changes.kindOf(changeId))
        return answer(changes.update(changeId, version, input, session))
    }

    @RequiresPermission(PrlPermissions.EMPLOYEE)
    @PostMapping("/pay-changes/{id}/discard")
    @Operation(
        operationId = "discardPayChange",
        summary = "UC-PRL-122: Discard a draft pay change",
        responses = [
            ApiResponse(
                responseCode = "200",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = PayChangeResponse::class))],
            ),
        ],
    )
    fun discard(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PayChangeResponse> {
        val changeId = uuid(id)
        return answer(changes.discard(changeId, IfMatch.parse(ifMatch), session))
    }

    // ---- UC-PRL-055 ---------------------------------------------------------------------------------------------------------

    @RequiresPermission(PrlPermissions.READ)
    @GetMapping("/loans")
    @Operation(operationId = "listPayrollLoans", summary = "UC-PRL-055: Loans and their deductions")
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = LoanStatus::class)))
    @Parameter(name = EMPLOYEE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`createdAt`, `balance` or `employeeCode`, `-` for descending; default `-createdAt`",
        schema = Schema(type = "string"),
    )
    fun listLoans(request: HttpServletRequest): LoanListResponse {
        val parsed = loanSpec.parse(request.parameterMap)
        val statuses = parsed.filter(STATUS)
        allowed(statuses, LoanStatus.entries.map { it.name }, STATUS)
        return loans.list(parsed, statuses, optionalUuid(parsed.filter(EMPLOYEE_ID), EMPLOYEE_ID))
    }

    // ---- reading ------------------------------------------------------------------------------------------------------------

    /**
     * UC-PRL-051 E2: the fields of the kind, each required where the kind needs it; a field the kind does not take is `UNKNOWN_FIELD`.
     */
    private fun readProposal(
        body: JsonNode?,
        fixed: PayChangeKind?,
    ): PayChangeInput {
        val fields = JsonBody.of(body, KIND, AMOUNT, PRINCIPAL, OPT_IN, EFFECTIVE_FROM, SUPPORT, AGREEMENT, INDICATOR, DRAFT)
        val node = checkNotNull(body)
        val extra = mutableListOf<FieldError>()
        val kindText = fields.string(KIND, required = fixed == null, maxLength = MAX_CHOICE)
        val kind =
            if (fixed != null &&
                kindText == null
            ) {
                fixed
            } else {
                kindText?.let { text -> PayChangeKind.entries.firstOrNull { it.name == text } }
            }
        if (kindText != null && kind == null) {
            extra += FieldError(KIND, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to PayChangeKind.entries.map { it.name }))
        }
        if (fixed != null && kind != null && kind != fixed) {
            extra += FieldError(KIND, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(fixed.name)))
        }
        var draft = false
        node.get(DRAFT)?.takeUnless { it.isNull }?.let { value ->
            if (value.isBoolean) {
                draft = value.booleanValue()
            } else {
                extra +=
                    FieldError(DRAFT, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "boolean"))
            }
        }
        val date = fields.date(EFFECTIVE_FROM)
        val support = fields.string(SUPPORT, required = true, maxLength = MAX_SUPPORT, trim = true, singleLine = true, minLength = MIN_TEXT)
        var amount: Long? = null
        var principal: Long? = null
        var optIn: Boolean? = null
        var agreement: String? = null
        var indicator: String? = null
        if (kind != null) {
            val takes = takes(kind)
            listOf(AMOUNT, PRINCIPAL, OPT_IN, AGREEMENT, INDICATOR).filter { node.has(it) && it !in takes }.forEach {
                extra += FieldError(it, FieldErrorCode.UNKNOWN_FIELD)
            }
            if (AMOUNT in takes) {
                amount = fields.integer(AMOUNT, if (kind == PayChangeKind.SUELDO) 1 else 0, MAX_AMOUNT)
            }
            if (PRINCIPAL in takes) principal = fields.integer(PRINCIPAL, 1, MAX_AMOUNT)
            if (OPT_IN in takes) {
                val value = node.get(OPT_IN)
                when {
                    value == null || value.isNull -> extra += FieldError(OPT_IN, FieldErrorCode.REQUIRED)
                    !value.isBoolean -> extra += FieldError(OPT_IN, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "boolean"))
                    else -> optIn = value.booleanValue()
                }
            }
            if (AGREEMENT in takes) {
                agreement =
                    fields.string(AGREEMENT, required = true, maxLength = MAX_SUPPORT, trim = true, singleLine = true, minLength = MIN_TEXT)
                indicator =
                    fields.string(INDICATOR, required = true, maxLength = MAX_SUPPORT, trim = true, singleLine = true, minLength = MIN_TEXT)
            }
        }
        val errors =
            try {
                fields.validate()
                extra
            } catch (refused: ApiException) {
                refused.fieldErrors + extra
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return PayChangeInput(
            kind = checkNotNull(kind),
            amount = if (kind == PayChangeKind.COTIZACION_INCENTIVO) 0 else checkNotNull(amount),
            principal = principal,
            optIn = optIn,
            effectiveFrom = checkNotNull(date),
            support = checkNotNull(support),
            agreement = agreement,
            indicator = indicator,
            draft = draft,
        )
    }

    private fun takes(kind: PayChangeKind): Set<String> =
        when (kind) {
            PayChangeKind.SUELDO, PayChangeKind.COMISION, PayChangeKind.BONO_EXTRA, PayChangeKind.CUOTA_ASOCIACION -> setOf(AMOUNT)
            PayChangeKind.INCENTIVO_PRODUCTIVIDAD -> setOf(AMOUNT, AGREEMENT, INDICATOR)
            PayChangeKind.COTIZACION_INCENTIVO -> setOf(OPT_IN)
            PayChangeKind.PRESTAMO -> setOf(AMOUNT, PRINCIPAL)
        }

    private fun answer(change: PayChangeResponse): ResponseEntity<PayChangeResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(change.version)).body(change)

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
        const val PATH = "/api/v1/payroll"
        private const val STATUS = "status"
        private const val KIND = "kind"
        private const val EMPLOYEE_ID = "employeeId"
        private const val FROM = "effectiveFromFrom"
        private const val TO = "effectiveFromTo"
        private const val AMOUNT = "amount"
        private const val PRINCIPAL = "principal"
        private const val OPT_IN = "optIn"
        private const val EFFECTIVE_FROM = "effectiveFrom"
        private const val SUPPORT = "support"
        private const val AGREEMENT = "agreement"
        private const val INDICATOR = "indicator"
        private const val REASON = "reason"
        private const val NOTE = "note"
        private const val DRAFT = "draft"
        private const val MAX_CHOICE = 30
        private const val MAX_SUPPORT = 160
        private const val MIN_TEXT = 3
        private const val MAX_AMOUNT = 100_000_000L
        private const val IF_MATCH_TEXT = "The change's version as the client read it, quoted: `\"1\"`"
        private val ISO_DATE = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
