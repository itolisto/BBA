package com.bbacore.sales.sal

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
import com.bbacore.platform.api.tenant.TenantContext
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

/**
 * UC-SAL-034..041: the sale's fiscal credit notes (BR-SAL-002, BR-SAL-038, BR-SAL-043, BR-SAL-044). After an authorisation or a
 * cancellation's request commits, the certifier is asked once ([SaleNoteFel]); an answer that does not come leaves the note
 * pending for the worker (ADR-0018).
 */
@RestController
@Tag(name = "SAL")
internal class SaleNoteController(
    private val notes: SaleNoteService,
    private val fel: SaleNoteFel,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-SAL-034: offset paging, default `-noteDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("noteDate", "number", "total"),
            defaultSort = listOf(SortKey("noteDate", descending = true)),
            filters = setOf(TYPE, STATUS, SALE_ID, CUSTOMER_ID, BRANCH_ID, FROM, TO, Q),
        )

    @RequiresPermission(SalPermissions.SALE_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listSaleNotes", summary = "UC-SAL-034: List the sales' fiscal notes")
    @Parameter(name = TYPE, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = SaleNoteType::class)))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = SaleNoteStatus::class)))
    @Parameter(name = SALE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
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
        description = "Part of the note's number, any case",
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
        description = "`noteDate`, `number`, `total`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<SaleNoteResponse> {
        val list = listSpec.parse(request.parameterMap)
        val types = list.filter(TYPE).map { value -> SaleNoteType.entries.firstOrNull { it.name == value } ?: throw invalid(TYPE) }
        val statuses = list.filter(STATUS).map { value -> SaleNoteStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val sale = single(list, SALE_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(SALE_ID) }
        val customer = single(list, CUSTOMER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(CUSTOMER_ID) }
        val branch = single(list, BRANCH_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BRANCH_ID) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        return notes.list(list, SaleNoteFilter(types, statuses, sale, customer, branch, from, to, q), session)
    }

    @RequiresPermission(SalPermissions.SALE_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getSaleNote", summary = "UC-SAL-035: See a sale's fiscal note")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SaleNoteResponse> = answer(notes.view(uuid(id), session))

    @RequiresPermission(SalPermissions.SALE_NOTE_CREATE)
    @PostMapping("$PATH/credit")
    @Operation(
        operationId = "requestSaleCreditNote",
        summary = "UC-SAL-036: Request a credit note on a sale (partial by line, or a total annulment) for another person to authorise",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The requested note",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = SaleNoteResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SaleNoteRequest::class))])
    fun requestCredit(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body, coSigned = true)
        val answer =
            idempotency.run(key, "POST", "$PATH/credit", body, session.userId) {
                val created = notes.requestCredit(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }
        return answer.toResponseEntity()
    }

    @RequiresPermission(SalPermissions.SALE_NOTE_CREATE)
    @PostMapping("$PATH/credit/preview")
    @Operation(
        operationId = "previewSaleCreditNote",
        summary = "UC-SAL-070: See what a credit note would post, before it is requested; nothing is written",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SaleNotePreviewRequest::class))])
    fun previewCredit(
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): SaleNotePostingResponse = notes.previewCredit(parse(body, coSigned = false), session)

    @RequiresPermission(SalPermissions.SALE_NOTE_CREATE)
    @PostMapping("$PATH/debit")
    @Operation(
        operationId = "requestSaleDebitNote",
        summary = "UC-SAL-037: Request a debit note on a sale (a price or quantity understated) for another person to authorise",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The requested note",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = SaleNoteResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SaleDebitNoteRequest::class))])
    fun requestDebit(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parseDebit(body)
        val answer =
            idempotency.run(key, "POST", "$PATH/debit", body, session.userId) {
                val created = notes.requestDebit(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }
        return answer.toResponseEntity()
    }

    @RequiresPermission(SalPermissions.SALE_NOTE_AUTHORIZE)
    @PostMapping("$PATH/{id}/authorize")
    @Operation(operationId = "authorizeSaleNote", summary = "UC-SAL-038: Authorise a pending note, which posts it and queues its DTE")
    fun authorize(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SaleNoteResponse> {
        val noteId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        notes.authorize(noteId, version, session)
        fel.attempt(TenantContext.require(), noteId) // step 8: after the commit, once; the worker retries
        return answer(notes.get(noteId, session))
    }

    @RequiresPermission(SalPermissions.SALE_NOTE_AUTHORIZE)
    @PostMapping("$PATH/{id}/reject")
    @Operation(operationId = "rejectSaleNote", summary = "UC-SAL-039: Reject a pending note with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SaleNoteReasonRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SaleNoteResponse> {
        val noteId = uuid(id)
        val reason = reason(body)
        val version = IfMatch.parse(ifMatch)
        return answer(notes.reject(noteId, version, reason, session))
    }

    @RequiresPermission(SalPermissions.SALE_NOTE_CREATE)
    @PostMapping("$PATH/{id}/withdraw")
    @Operation(operationId = "withdrawSaleNote", summary = "UC-SAL-040: Withdraw one's own pending note")
    fun withdraw(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SaleNoteResponse> {
        val noteId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(notes.withdraw(noteId, version, session))
    }

    @RequiresPermission(SalPermissions.SALE_VOID)
    @PostMapping("$PATH/{id}/void")
    @Operation(
        operationId = "voidSaleNote",
        summary = "UC-SAL-041: Cancel an authorised note within its month: the certifier is asked, its entry reversed",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SaleNoteReasonRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SaleNoteResponse> {
        val noteId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val reason = reason(body)
        notes.requestVoid(noteId, version, reason, session)
        fel.attempt(TenantContext.require(), noteId) // step 5: once after the commit; the worker retries
        return answer(notes.get(noteId, session))
    }

    /** UC-SAL-039 E2, UC-SAL-041 E2: a reason of 1 to 500 characters, nothing else. */
    private fun reason(body: JsonNode?): String {
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        fields.validate()
        return checkNotNull(reason)
    }

    /**
     * UC-SAL-036 E1: every fault of the body in one answer. A total annulment sends no lines; any other note sends 1 to 50. The
     * preview's body (UC-SAL-070) is the same without the co-signature ([coSigned] false), which it refuses as an unknown field.
     */
    private fun parse(
        body: JsonNode?,
        coSigned: Boolean,
    ): SaleNoteCommand {
        val extra = mutableListOf<FieldError>()
        val names =
            listOf(SALE_ID, REASON_KIND, REASON, NOTE_DATE, REFUND_FORM, BANK_ACCOUNT_ID, REFERENCE, GOODS_OUTCOME, GOODS_REFERENCE, LINES)
        val fields = JsonBody.of(body, *(if (coSigned) names + CO_SIGNATURE_ID else names).toTypedArray())
        val today = BusinessDate.today(clock)
        val saleId = fields.uuid(SALE_ID)
        val reasonKind = enumOf<SaleNoteReason>(fields.string(REASON_KIND, required = true, maxLength = MAX_ENUM), REASON_KIND, extra)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        val noteDate =
            fields.date(NOTE_DATE)?.also {
                if (it.isAfter(today)) extra += FieldError(NOTE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
            }
        // Stage 5: `AJUSTE` and `NINGUNO` are a debit note's (UC-SAL-037), never a credit note's.
        if (reasonKind == SaleNoteReason.AJUSTE) extra += FieldError(REASON_KIND, FieldErrorCode.NOT_ALLOWED_VALUE)
        val refund = enumOf<SaleNoteRefund>(fields.string(REFUND_FORM, required = true, maxLength = MAX_ENUM), REFUND_FORM, extra)
        if (refund == SaleNoteRefund.NINGUNO) extra += FieldError(REFUND_FORM, FieldErrorCode.NOT_ALLOWED_VALUE)
        val bankAccountId = fields.optionalUuid(BANK_ACCOUNT_ID)
        val reference = fields.string(REFERENCE, required = false, maxLength = MAX_REFERENCE, trim = true)
        val coSignatureId = if (coSigned) fields.optionalUuid(CO_SIGNATURE_ID) else null
        val goodsOutcome =
            enumOf<SaleNoteGoodsOutcome>(fields.string(GOODS_OUTCOME, required = false, maxLength = MAX_ENUM), GOODS_OUTCOME, extra)
        val goodsReference = goodsReference(fields, extra)
        val annulment = reasonKind == SaleNoteReason.ANULACION
        val lines = parseLines(body, fields, annulment, extra)
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return SaleNoteCommand(
            saleId = checkNotNull(saleId),
            reasonKind = checkNotNull(reasonKind),
            reason = checkNotNull(reason),
            noteDate = checkNotNull(noteDate),
            refundForm = checkNotNull(refund),
            lines = lines,
            bankAccountId = bankAccountId,
            reference = reference,
            coSignatureId = coSignatureId,
            goodsOutcome = goodsOutcome,
            goodsReference = goodsReference,
        )
    }

    /**
     * BR-SAL-039: the warehouse's receipt, one trimmed line of 3 to 80 characters; blank is absent. The database counts characters,
     * not UTF-16 units, so the minimum is checked in characters too.
     */
    private fun goodsReference(
        fields: JsonBody,
        extra: MutableList<FieldError>,
    ): String? {
        val text =
            fields.string(
                GOODS_REFERENCE,
                required = false,
                maxLength = MAX_GOODS_REFERENCE,
                trim = true,
                singleLine = true,
                minLength = MIN_GOODS_REFERENCE,
            )
        if (text != null && text.codePointCount(0, text.length) < MIN_GOODS_REFERENCE) {
            extra += FieldError(GOODS_REFERENCE, FieldErrorCode.TOO_SHORT, mapOf("min" to MIN_GOODS_REFERENCE))
        }
        return text
    }

    /** UC-SAL-037 E1: every fault of the body in one answer; a debit note has 1 to 50 lines, each with an amount, no goods. */
    private fun parseDebit(body: JsonNode?): SaleDebitCommand {
        val extra = mutableListOf<FieldError>()
        val fields = JsonBody.of(body, SALE_ID, REASON_KIND, REASON, NOTE_DATE, LINES)
        val today = BusinessDate.today(clock)
        val saleId = fields.uuid(SALE_ID)
        val reasonKind = enumOf<SaleNoteReason>(fields.string(REASON_KIND, required = true, maxLength = MAX_ENUM), REASON_KIND, extra)
        if (reasonKind != null && reasonKind !in DEBIT_REASONS) extra += FieldError(REASON_KIND, FieldErrorCode.NOT_ALLOWED_VALUE)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        val noteDate =
            fields.date(NOTE_DATE)?.also {
                if (it.isAfter(today)) extra += FieldError(NOTE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
            }
        val items = fields.objects(LINES, MAX_LINES, SALE_LINE_NO, AMOUNT)
        if (items != null && items.isEmpty()) extra += FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_LINES))
        val seen = mutableSetOf<Int>()
        val lines =
            items.orEmpty().mapIndexedNotNull { index, line ->
                val lineNo = line.integer(SALE_LINE_NO, 1, MAX_LINE_NO)?.toInt()
                val amount = line.integer(AMOUNT, 1, MAX_AMOUNT)
                if (lineNo != null && !seen.add(lineNo)) extra += FieldError("$LINES[$index].$SALE_LINE_NO", FieldErrorCode.NOT_UNIQUE)
                if (lineNo != null && amount != null) SaleNoteLineCommand(lineNo, amount, 0) else null
            }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return SaleDebitCommand(
            saleId = checkNotNull(saleId),
            reasonKind = checkNotNull(reasonKind),
            reason = checkNotNull(reason),
            noteDate = checkNotNull(noteDate),
            lines = lines,
        )
    }

    private fun parseLines(
        body: JsonNode?,
        fields: JsonBody,
        annulment: Boolean,
        extra: MutableList<FieldError>,
    ): List<SaleNoteLineCommand> {
        val raw = body?.get(LINES)?.takeUnless { it.isNull }
        if (annulment) {
            // A2: the whole open total takes no lines; `lines` may be absent or empty.
            if (raw != null && !(raw.isArray && raw.size() == 0)) extra += FieldError(LINES, FieldErrorCode.NOT_ALLOWED_VALUE)
            return emptyList()
        }
        val items = fields.objects(LINES, MAX_LINES, SALE_LINE_NO, AMOUNT, QUANTITY_RETURNED) ?: return emptyList()
        if (items.isEmpty()) extra += FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_LINES))
        val seen = mutableSetOf<Int>()
        return items.mapIndexedNotNull { index, line ->
            val lineNo = line.integer(SALE_LINE_NO, 1, MAX_LINE_NO)?.toInt()
            // Stage 3: a goods line under a return names its quantity and the server derives the credit; any other line names its amount.
            val quantity = if (line.has(QUANTITY_RETURNED)) line.integer(QUANTITY_RETURNED, 0, MAX_QUANTITY) else 0
            val amount = if (line.has(AMOUNT) || (quantity ?: 0) == 0L) line.integer(AMOUNT, 1, MAX_AMOUNT) else null
            if (lineNo != null && !seen.add(lineNo)) extra += FieldError("$LINES[$index].$SALE_LINE_NO", FieldErrorCode.NOT_UNIQUE)
            if (lineNo != null && (amount != null || (quantity ?: 0) > 0)) SaleNoteLineCommand(lineNo, amount, quantity ?: 0) else null
        }
    }

    private inline fun <reified E : Enum<E>> enumOf(
        text: String?,
        field: String,
        extra: MutableList<FieldError>,
    ): E? {
        if (text == null) return null
        return enumValues<E>().firstOrNull { it.name == text } ?: null.also { extra += FieldError(field, FieldErrorCode.NOT_ALLOWED_VALUE) }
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

    private fun answer(note: SaleNoteResponse): ResponseEntity<SaleNoteResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(note.version)).body(note)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/sale-notes"
        const val TYPE = "type"
        const val STATUS = "status"
        const val SALE_ID = "saleId"
        const val CUSTOMER_ID = "customerId"
        const val BRANCH_ID = "branchId"
        const val FROM = "from"
        const val TO = "to"
        const val Q = "q"
        const val REASON_KIND = "reasonKind"
        const val REASON = "reason"
        const val NOTE_DATE = "noteDate"
        const val REFUND_FORM = "refundForm"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val REFERENCE = "reference"
        const val CO_SIGNATURE_ID = "coSignatureId"
        const val MAX_REFERENCE = 30
        const val GOODS_OUTCOME = SaleNoteService.GOODS_OUTCOME
        const val GOODS_REFERENCE = SaleNoteService.GOODS_REFERENCE
        const val MIN_GOODS_REFERENCE = 3
        const val MAX_GOODS_REFERENCE = 80
        const val LINES = "lines"
        const val SALE_LINE_NO = "saleLineNo"
        const val AMOUNT = "amount"
        const val QUANTITY_RETURNED = "quantityReturned"
        const val MAX_Q = 50
        const val MAX_REASON = 500
        const val MAX_ENUM = 20
        const val MAX_LINES = 50
        const val MAX_LINE_NO = 32_767L
        const val MAX_AMOUNT = 1_000_000_000_000L
        const val MAX_QUANTITY = 1_000_000_000_000L
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")

        /** UC-SAL-037: the reasons of a debit note. */
        val DEBIT_REASONS = setOf(SaleNoteReason.ERROR, SaleNoteReason.AJUSTE)
    }
}
