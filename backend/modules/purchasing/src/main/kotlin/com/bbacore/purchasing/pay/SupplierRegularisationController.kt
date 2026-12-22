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
import com.bbacore.purchasing.pur.PurPermissions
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

/** UC-PAY-054..059: a supplier's regularisation notes (BR-PAY-051, BR-PAY-052, slice 14d-2). */
@RestController
@Tag(name = "PAY")
internal class SupplierRegularisationController(
    private val notes: SupplierRegularisationService,
    private val idempotency: Idempotency,
) {
    // UC-PAY-057: offset paging, default `-noteDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("noteDate", "number", "amount"),
            defaultSort = listOf(SortKey("noteDate", descending = true)),
            filters = setOf(SUPPLIER_ID, KIND, STATUS, FROM, TO, OFFSETTABLE, Q),
        )

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listSupplierRegularisations", summary = "UC-PAY-057: List the suppliers' regularisation notes")
    @Parameter(name = SUPPLIER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = KIND, `in` = ParameterIn.QUERY, schema = Schema(implementation = RegularisationKind::class))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = RegularisationStatus::class)))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Note date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = TO, `in` = ParameterIn.QUERY, description = "Note date, inclusive", schema = Schema(type = "string", format = "date"))
    @Parameter(
        name = OFFSETTABLE,
        `in` = ParameterIn.QUERY,
        description = "`true`: only posted notes with an amount still open for a payment to name",
        schema = Schema(type = "boolean"),
    )
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the REG number or of the reason, any case",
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
        description = "`noteDate`, `number`, `amount`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<SupplierRegularisationResponse> {
        val list = listSpec.parse(request.parameterMap)
        val supplier = single(list, SUPPLIER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(SUPPLIER_ID) }
        val kind = single(list, KIND)?.let { value -> RegularisationKind.entries.firstOrNull { it.name == value } ?: throw invalid(KIND) }
        val statuses =
            list.filter(STATUS).map { value ->
                RegularisationStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS)
            }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val offsettable =
            single(list, OFFSETTABLE)?.let {
                when (it) {
                    "true" -> true
                    "false" -> false
                    else -> throw invalid(OFFSETTABLE)
                }
            } ?: false
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        return notes.list(list, RegularisationFilter(supplier, kind, statuses, from, to, offsettable, q), session)
    }

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getSupplierRegularisation", summary = "UC-PAY-058: See a supplier's regularisation note with its entry")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierRegularisationResponse> = answer(notes.get(uuid(id), session))

    @RequiresPermission(PayPermissions.SUPPLIER_REGULARISATION_REQUEST)
    @PostMapping(PATH)
    @Operation(
        operationId = "createSupplierRegularisation",
        summary = "UC-PAY-054: Request a supplier's regularisation note, a CARGO or an ABONO, for another person to approve",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The note, pending approval",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = SupplierRegularisationResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SupplierRegularisationRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        val answer =
            idempotency.run(key, "POST", PATH, body, session.userId) {
                val created = notes.request(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }
        return answer.toResponseEntity()
    }

    @RequiresPermission(PayPermissions.SUPPLIER_REGULARISATION_APPROVE)
    @PostMapping("$PATH/{id}/approve")
    @Operation(operationId = "approveSupplierRegularisation", summary = "UC-PAY-055: Approve a regularisation note, which posts its entry")
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierRegularisationResponse> {
        val noteId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(notes.approve(noteId, version, session))
    }

    @RequiresPermission(PayPermissions.SUPPLIER_REGULARISATION_APPROVE)
    @PostMapping("$PATH/{id}/reject")
    @Operation(operationId = "rejectSupplierRegularisation", summary = "UC-PAY-056: Reject a regularisation note")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SupplierRegularisationReasonRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierRegularisationResponse> {
        val noteId = uuid(id)
        val reason = reason(body)
        val version = IfMatch.parse(ifMatch)
        return answer(notes.reject(noteId, version, reason, session))
    }

    @RequiresPermission(PayPermissions.SUPPLIER_REGULARISATION_VOID)
    @PostMapping("$PATH/{id}/void")
    @Operation(
        operationId = "voidSupplierRegularisation",
        summary = "UC-PAY-059: Void a posted regularisation note, not one the caller requested",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SupplierRegularisationReasonRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierRegularisationResponse> {
        val noteId = uuid(id)
        val reason = reason(body)
        val version = IfMatch.parse(ifMatch)
        return answer(notes.void(noteId, version, reason, session))
    }

    private fun reason(body: JsonNode?): String {
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_TEXT, trim = true)
        fields.validate()
        return checkNotNull(reason)
    }

    /** UC-PAY-054 E2: every fault of the body in one answer. */
    private fun parse(body: JsonNode?): RegularisationCommand {
        val fields =
            JsonBody.of(
                body,
                SUPPLIER_ID,
                KIND,
                NOTE_DATE,
                BRANCH_ID,
                ACCOUNT_ID,
                COST_CENTER_ID,
                BUSINESS_LINE_ID,
                PROJECT_ID,
                AMOUNT,
                REASON,
            )
        val extra = mutableListOf<FieldError>()
        val supplier = fields.uuid(SUPPLIER_ID)
        val kind =
            fields.string(KIND, required = true, maxLength = MAX_KIND)?.let { value ->
                RegularisationKind.entries.firstOrNull { it.name == value }
                    ?: null.also {
                        extra +=
                            FieldError(
                                KIND,
                                FieldErrorCode.NOT_ALLOWED_VALUE,
                                mapOf("allowed" to RegularisationKind.entries.map { k -> k.name }),
                            )
                    }
            }
        val date = fields.date(NOTE_DATE)
        val branch = fields.uuid(BRANCH_ID)
        val account = fields.uuid(ACCOUNT_ID)
        val costCenter = fields.optionalUuid(COST_CENTER_ID)
        val businessLine = fields.optionalUuid(BUSINESS_LINE_ID)
        val project = fields.optionalUuid(PROJECT_ID)
        val amount = fields.integer(AMOUNT, 1, MAX_AMOUNT)
        val reason = fields.string(REASON, required = true, maxLength = MAX_TEXT, trim = true, singleLine = true)
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return RegularisationCommand(
            supplierId = checkNotNull(supplier),
            kind = checkNotNull(kind),
            noteDate = checkNotNull(date),
            branchId = checkNotNull(branch),
            accountId = checkNotNull(account),
            costCenterId = costCenter,
            businessLineId = businessLine,
            projectId = project,
            amount = checkNotNull(amount),
            reason = checkNotNull(reason),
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

    private fun answer(note: SupplierRegularisationResponse): ResponseEntity<SupplierRegularisationResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(note.version)).body(note)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/supplier-regularisations"
        const val SUPPLIER_ID = "supplierId"
        const val KIND = "kind"
        const val STATUS = "status"
        const val FROM = "from"
        const val TO = "to"
        const val OFFSETTABLE = "offsettable"
        const val Q = "q"
        const val NOTE_DATE = "noteDate"
        const val BRANCH_ID = "branchId"
        const val ACCOUNT_ID = "accountId"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val PROJECT_ID = "projectId"
        const val AMOUNT = "amount"
        const val REASON = "reason"
        const val MAX_Q = 50
        const val MAX_TEXT = 500
        const val MAX_KIND = 20
        const val MAX_AMOUNT = 1_000_000_000_000L
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
