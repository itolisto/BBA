package com.bbacore.sales.rec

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
import com.bbacore.sales.sal.SalPermissions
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
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-SAL-027..033: the customer regularisation notes (BR-SAL-036, BR-SAL-037), a cargo or an abono with no DTE and no IVA. */
@RestController
@Tag(name = "SAL")
internal class CustomerNoteController(
    private val notes: CustomerNoteService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-SAL-027: offset paging, default `-noteDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("noteDate", "number", "amount"),
            defaultSort = listOf(SortKey("noteDate", descending = true)),
            filters = setOf(STATUS, KIND, CUSTOMER_ID, FROM, TO, Q),
        )

    @RequiresPermission(SalPermissions.RECEIPT_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listCustomerNotes", summary = "UC-SAL-027: List the customer notes")
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = CustomerNoteStatus::class)))
    @Parameter(name = KIND, `in` = ParameterIn.QUERY, schema = Schema(implementation = CustomerNoteKind::class))
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Note date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = TO, `in` = ParameterIn.QUERY, description = "Note date, inclusive", schema = Schema(type = "string", format = "date"))
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the NRC number, any case",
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
    ): ListResponse<CustomerNoteResponse> {
        val list = listSpec.parse(request.parameterMap)
        val statuses =
            list.filter(STATUS).map { value -> CustomerNoteStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val kind = single(list, KIND)?.let { value -> CustomerNoteKind.entries.firstOrNull { it.name == value } ?: throw invalid(KIND) }
        val customer = single(list, CUSTOMER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(CUSTOMER_ID) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        return notes.list(list, CustomerNoteFilter(statuses, kind, customer, from, to, q), session)
    }

    @RequiresPermission(SalPermissions.RECEIPT_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getCustomerNote", summary = "UC-SAL-028: See a customer note")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerNoteResponse> = answer(notes.get(uuid(id), session))

    @RequiresPermission(SalPermissions.CUSTOMER_NOTE_CREATE)
    @PostMapping(PATH)
    @Operation(
        operationId = "requestCustomerNote",
        summary = "UC-SAL-029: Request a customer note (a cargo, an abono, or a returned cheque's fee) for another person to approve",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The requested note",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = CustomerNoteResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CustomerNoteRequest::class))])
    fun request(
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

    @RequiresPermission(SalPermissions.CUSTOMER_NOTE_APPROVE)
    @PostMapping("$PATH/{id}/approve")
    @Operation(operationId = "approveCustomerNote", summary = "UC-SAL-030: Approve a customer note, which posts its entry")
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerNoteResponse> {
        val noteId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(notes.approve(noteId, version, session))
    }

    @RequiresPermission(SalPermissions.CUSTOMER_NOTE_APPROVE)
    @PostMapping("$PATH/{id}/reject")
    @Operation(operationId = "rejectCustomerNote", summary = "UC-SAL-031: Reject a pending customer note with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = NoteReasonRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerNoteResponse> {
        val noteId = uuid(id)
        val reason = reason(body)
        val version = IfMatch.parse(ifMatch)
        return answer(notes.reject(noteId, version, reason, session))
    }

    @RequiresPermission(SalPermissions.CUSTOMER_NOTE_CREATE)
    @PostMapping("$PATH/{id}/withdraw")
    @Operation(operationId = "withdrawCustomerNote", summary = "UC-SAL-032: Withdraw one's own pending customer note")
    fun withdraw(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerNoteResponse> {
        val noteId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(notes.withdraw(noteId, version, session))
    }

    @RequiresPermission(SalPermissions.CUSTOMER_NOTE_APPROVE)
    @PostMapping("$PATH/{id}/void")
    @Operation(operationId = "voidCustomerNote", summary = "UC-SAL-033: Void a posted customer note, which reverses its entry")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = NoteReasonRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerNoteResponse> {
        val noteId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val reason = reason(body)
        return answer(notes.void(noteId, version, reason, session))
    }

    /** UC-SAL-031 E2, UC-SAL-033 E2: a reason of 1 to 500 characters, nothing else. */
    private fun reason(body: JsonNode?): String {
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        fields.validate()
        return checkNotNull(reason)
    }

    /**
     * UC-SAL-029 E2: every fault of the body in one answer. A fee (A1, BR-SAL-037) names its returned cheque and its movement and takes
     * the customer, the amount and the counter account from them, so those three are refused as unknown fields there; a cargo has no
     * applications, an abono has 1 to 50.
     */
    private fun parse(body: JsonNode?): CustomerNoteCommand {
        val extra = mutableListOf<FieldError>()
        val fee = body?.get(RECEIPT_RETURN_ID)?.isNull == false || body?.get(BANK_MOVEMENT_ID)?.isNull == false
        val common =
            arrayOf(KIND, NOTE_DATE, BRANCH_ID, COST_CENTER_ID, BUSINESS_LINE_ID, PROJECT_ID, REASON, RECEIPT_RETURN_ID, BANK_MOVEMENT_ID)
        val fields =
            if (fee) {
                JsonBody.of(body, *common)
            } else {
                JsonBody.of(body, *common, CUSTOMER_ID, AMOUNT, COUNTER_ACCOUNT_ID, APPLICATIONS)
            }
        val today = BusinessDate.today(clock)
        val kindNode = body?.get(KIND)?.takeUnless { it.isNull }
        val kind =
            when {
                kindNode == null && fee -> CustomerNoteKind.CARGO
                kindNode != null && kindNode.isString -> CustomerNoteKind.entries.firstOrNull { it.name == kindNode.stringValue() }
                else -> null
            }
        if (kind == null) {
            extra += FieldError(KIND, if (kindNode == null) FieldErrorCode.REQUIRED else FieldErrorCode.NOT_ALLOWED_VALUE)
        } else if (fee && kind != CustomerNoteKind.CARGO) {
            extra += FieldError(KIND, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(CustomerNoteKind.CARGO.name)))
        }
        val noteDate =
            fields.date(NOTE_DATE)?.also {
                if (it.isAfter(today)) extra += FieldError(NOTE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                if (it.isBefore(MIN_DATE)) extra += FieldError(NOTE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_DATE.toString()))
            }
        val branch = fields.uuid(BRANCH_ID)
        val costCenter = fields.optionalUuid(COST_CENTER_ID)
        val businessLine = fields.optionalUuid(BUSINESS_LINE_ID)
        val project = fields.optionalUuid(PROJECT_ID)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        val returnId = fields.optionalUuid(RECEIPT_RETURN_ID)
        val movementId = fields.optionalUuid(BANK_MOVEMENT_ID)
        if (fee && (returnId == null || movementId == null)) {
            extra += FieldError(if (returnId == null) RECEIPT_RETURN_ID else BANK_MOVEMENT_ID, FieldErrorCode.REQUIRED)
        }
        val customer = if (fee) null else fields.uuid(CUSTOMER_ID)
        val amount = if (fee) null else fields.integer(AMOUNT, 1, MAX_AMOUNT)
        val counter = if (fee) null else fields.uuid(COUNTER_ACCOUNT_ID)
        val applications = if (fee) emptyList() else parseApplications(body, fields, kind, extra)
        // BR-SAL-036: an abono applies its whole amount, never leaving a credit.
        if (kind == CustomerNoteKind.ABONO && amount != null && applications.isNotEmpty() && applications.sumOf { it.amount } != amount) {
            extra += FieldError(AMOUNT, FieldErrorCode.OUT_OF_RANGE, mapOf("applied" to applications.sumOf { it.amount }))
        }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return CustomerNoteCommand(
            customerId = customer,
            kind = checkNotNull(kind),
            noteDate = checkNotNull(noteDate),
            branchId = checkNotNull(branch),
            amount = amount,
            counterAccountId = counter,
            costCenterId = costCenter,
            businessLineId = businessLine,
            projectId = project,
            reason = checkNotNull(reason),
            receiptReturnId = returnId,
            bankMovementId = movementId,
            applications = applications,
        )
    }

    /** A cargo sends none; an abono 1 to 50, each a sale or a cargo once, the amounts adding up to the note's amount (E5). */
    private fun parseApplications(
        body: JsonNode?,
        fields: JsonBody,
        kind: CustomerNoteKind?,
        extra: MutableList<FieldError>,
    ): List<NoteApplicationCommand> {
        val raw = body?.get(APPLICATIONS)?.takeUnless { it.isNull }
        if (kind == CustomerNoteKind.CARGO) {
            if (raw != null && !(raw.isArray && raw.size() == 0)) extra += FieldError(APPLICATIONS, FieldErrorCode.NOT_ALLOWED_VALUE)
            return emptyList()
        }
        if (raw != null && raw.isArray && raw.size() > MAX_APPLICATIONS) {
            extra += FieldError(APPLICATIONS, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_APPLICATIONS))
            return emptyList()
        }
        val items = fields.objects(APPLICATIONS, MAX_APPLICATIONS, SALE_ID, CUSTOMER_NOTE_ID, AMOUNT) ?: return emptyList()
        if (items.isEmpty()) extra += FieldError(APPLICATIONS, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_APPLICATIONS))
        val seen = mutableSetOf<UUID>()
        val parsed =
            items.mapIndexed { index, application ->
                val sale = application.optionalUuid(SALE_ID)
                val note = application.optionalUuid(CUSTOMER_NOTE_ID)
                val applied = application.integer(AMOUNT, 1, MAX_AMOUNT)
                val target = sale ?: note
                when {
                    sale == null && note == null -> extra += FieldError("$APPLICATIONS[$index].$SALE_ID", FieldErrorCode.REQUIRED)
                    sale != null && note != null ->
                        extra +=
                            FieldError("$APPLICATIONS[$index].$CUSTOMER_NOTE_ID", FieldErrorCode.NOT_ALLOWED_VALUE)
                    !seen.add(checkNotNull(target)) ->
                        extra +=
                            FieldError(
                                "$APPLICATIONS[$index].${if (sale != null) SALE_ID else CUSTOMER_NOTE_ID}",
                                FieldErrorCode.NOT_UNIQUE,
                            )
                }
                if ((sale == null) != (note == null) && applied != null) NoteApplicationCommand(sale, note, applied) else null
            }
        return parsed.filterNotNull().also { all ->
            // The amount is the sum of the lines (an abono never leaves a credit, BR-SAL-036): checked against `amount` by the service's
            // agreement with the database; the controller only bounds the sum.
            if (all.sumOf { it.amount } >
                MAX_AMOUNT
            ) {
                extra += FieldError(APPLICATIONS, FieldErrorCode.OUT_OF_RANGE, mapOf("maxTotal" to MAX_AMOUNT))
            }
        }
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

    private fun answer(note: CustomerNoteResponse): ResponseEntity<CustomerNoteResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(note.version)).body(note)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        val MIN_DATE: LocalDate = LocalDate.of(2026, 1, 1)
        const val PATH = "/api/v1/customer-notes"
        const val STATUS = "status"
        const val KIND = "kind"
        const val CUSTOMER_ID = "customerId"
        const val FROM = "from"
        const val TO = "to"
        const val Q = "q"
        const val NOTE_DATE = "noteDate"
        const val BRANCH_ID = "branchId"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val PROJECT_ID = "projectId"
        const val REASON = "reason"
        const val AMOUNT = "amount"
        const val COUNTER_ACCOUNT_ID = "counterAccountId"
        const val RECEIPT_RETURN_ID = "receiptReturnId"
        const val BANK_MOVEMENT_ID = "bankMovementId"
        const val APPLICATIONS = "applications"
        const val SALE_ID = "saleId"
        const val CUSTOMER_NOTE_ID = "customerNoteId"
        const val MAX_Q = 50
        const val MAX_REASON = 500
        const val MAX_APPLICATIONS = 50
        const val MAX_AMOUNT = 1_000_000_000_000L
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
