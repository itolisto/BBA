package com.bbacore.purchasing.pay

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.idempotency.IdempotentResponse
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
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
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

@RestController
@Tag(name = "PAY")
internal class SupplierPaymentController(
    private val payments: SupplierPaymentService,
    private val idempotency: Idempotency,
    private val json: JsonMapper,
    private val clock: Clock,
) {
    // UC-PAY-006: offset paging, default `-paymentDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("paymentDate", "number", "total"),
            defaultSort = listOf(SortKey("paymentDate", descending = true)),
            filters = setOf(SUPPLIER_ID, STATUS, BANK_ACCOUNT_ID, FROM, TO, Q),
        )

    @RequiresPermission(PayPermissions.PAYMENT_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listSupplierPayments", summary = "UC-PAY-006: List supplier payments")
    @Parameter(name = SUPPLIER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = PaymentStatus::class)))
    @Parameter(name = BANK_ACCOUNT_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Payment date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Payment date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the PAG number or of the reference, any case",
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
        description = "`paymentDate`, `number`, `total`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<SupplierPaymentResponse> {
        val list = listSpec.parse(request.parameterMap)
        val supplier = single(list, SUPPLIER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(SUPPLIER_ID) }
        val statuses =
            list.filter(STATUS).map { value -> PaymentStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val bank = single(list, BANK_ACCOUNT_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BANK_ACCOUNT_ID) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        return payments.list(list, PaymentFilter(supplier, statuses, bank, from, to, q), session)
    }

    @RequiresPermission(PayPermissions.PAYMENT_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getSupplierPayment", summary = "UC-PAY-007: See a supplier payment")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierPaymentResponse> = answer(payments.get(uuid(id), session))

    @RequiresPermission(PayPermissions.PAYMENT_PREPARE)
    @PostMapping(PATH)
    @Operation(
        operationId = "prepareSupplierPayment",
        summary = "UC-PAY-008: Prepare a supplier payment, which holds its invoices' amounts until it is approved or rejected",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The prepared payment, with its lines and payee",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = SupplierPaymentResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SupplierPaymentRequest::class))])
    fun prepare(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        // L3 (security review of 6c-2): the payee is not stored with the replayable answer, which outlives the payment's pending
        // state and the supplier's bank details; the first answer carries it, a replay answers `payee: null` (UC-PAY-008, A5).
        var payee: PaymentPayee? = null
        val answer =
            idempotency.run(key, "POST", PATH, body, session.userId) {
                val created = payments.prepare(command, session)
                payee = created.payee
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created.copy(payee = null),
                )
            }
        val fresh = payee ?: return answer.toResponseEntity()
        val withPayee = (answer.body as ObjectNode).deepCopy()
        withPayee.set(PAYEE, json.valueToTree<JsonNode>(fresh))
        return IdempotentResponse(answer.status, answer.headers, withPayee).toResponseEntity()
    }

    @RequiresPermission(PayPermissions.PAYMENT_APPROVE)
    @PostMapping("$PATH/{id}/approve")
    @Operation(operationId = "approveSupplierPayment", summary = "UC-PAY-009: Approve a supplier payment, which posts its entry")
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierPaymentResponse> {
        val paymentId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(payments.approve(paymentId, version, session))
    }

    @RequiresPermission(PayPermissions.PAYMENT_APPROVE)
    @PostMapping("$PATH/{id}/reject")
    @Operation(operationId = "rejectSupplierPayment", summary = "UC-PAY-011: Reject a supplier payment, freeing what it held")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PaymentReasonRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierPaymentResponse> {
        val paymentId = uuid(id)
        val reason = reason(body)
        val version = IfMatch.parse(ifMatch)
        return answer(payments.reject(paymentId, version, reason, session))
    }

    @RequiresPermission(PayPermissions.PAYMENT_VOID)
    @PostMapping("$PATH/{id}/void")
    @Operation(operationId = "voidSupplierPayment", summary = "UC-PAY-010: Void a supplier payment, which reverses its entry")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PaymentReasonRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierPaymentResponse> {
        val paymentId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val reason = reason(body)
        return answer(payments.void(paymentId, version, reason, session))
    }

    @RequiresPermission(PayPermissions.PAYMENT_REFERENCE_UPDATE)
    @PatchMapping("$PATH/{id}/bank-reference")
    @Operation(
        operationId = "updateSupplierPaymentBankReference",
        summary = "UC-PAY-025: Complete or change an ACH or electronic supplier payment's bank reference and lot after posting",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SupplierPaymentReferenceRequest::class))])
    fun reference(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierPaymentResponse> {
        // E1 before the body: `payment.read` is the use case's second precondition (the answer is the payment).
        if (PayPermissions.PAYMENT_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PayPermissions.PAYMENT_READ))
        }
        val paymentId = uuid(id)
        val fields = JsonBody.of(body, REFERENCE, LOT)
        val reference =
            fields.string(REFERENCE, required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true, pattern = REFERENCE_FORMAT)
        val lot =
            fields.string(
                LOT,
                required = false,
                maxLength = MAX_REFERENCE,
                trim = true,
                singleLine = true,
                pattern = REFERENCE_FORMAT,
            )
        fields.validate()
        val version = IfMatch.parse(ifMatch)
        return answer(payments.setReference(paymentId, version, checkNotNull(reference), lot, session))
    }

    /** UC-PAY-010 E5, UC-PAY-011 E2: a reason of 1 to 500 characters, nothing else. */
    private fun reason(body: JsonNode?): String {
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        fields.validate()
        return checkNotNull(reason)
    }

    /** UC-PAY-008 E2: every fault of the body in one answer (BR-PAY-006). */
    private fun parse(body: JsonNode?): PaymentCommand {
        val fields =
            JsonBody.of(
                body,
                SUPPLIER_ID,
                BANK_ACCOUNT_ID,
                METHOD,
                REFERENCE,
                PAYMENT_DATE,
                CURRENCY,
                NOTES,
                LINES,
                ADJUSTMENTS,
                OFFSETS,
            )
        val extra = mutableListOf<FieldError>()
        val today = BusinessDate.today(clock)
        val supplier = fields.uuid(SUPPLIER_ID)
        val bank = fields.uuid(BANK_ACCOUNT_ID)
        val method =
            fields.string(METHOD, required = true, maxLength = MAX_METHOD)?.let { value ->
                // BR-PAY-042 (slice 14b-5): TRANSFERENCIA stays on legacy rows only; a new payment is a cheque, an ACH or electronic.
                PaymentMethod.entries.firstOrNull { it.name == value && it != PaymentMethod.TRANSFERENCIA }
                    ?: null.also {
                        extra +=
                            FieldError(
                                METHOD,
                                FieldErrorCode.NOT_ALLOWED_VALUE,
                                mapOf(
                                    "allowed" to PaymentMethod.entries.filter { m -> m != PaymentMethod.TRANSFERENCIA }.map { m -> m.name },
                                ),
                            )
                    }
            }
        // BR-PAY-006, BR-PAY-029: required for CHEQUE and TRANSFERENCIA; an ACH or electronic payment's may follow its posting.
        val reference =
            fields.string(
                REFERENCE,
                required = method != PaymentMethod.ACH && method != PaymentMethod.ELECTRONICO,
                maxLength = MAX_REFERENCE,
                trim = true,
                singleLine = true,
                pattern = REFERENCE_FORMAT,
            )
        // BR-PAY-016: a cheque number is 1 to 20 digits (user decision 2026-11-24); the other methods keep the reference's format.
        if (method == PaymentMethod.CHEQUE && reference != null && !SupplierPaymentService.CHEQUE_NUMBER.matches(reference)) {
            extra += FieldError(REFERENCE, FieldErrorCode.INVALID_FORMAT, mapOf("format" to CHEQUE_NUMBER_FORMAT))
        }
        val paymentDate =
            fields.date(PAYMENT_DATE)?.also {
                if (it.isAfter(today)) extra += FieldError(PAYMENT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                if (it.isBefore(MIN_PAYMENT_DATE)) {
                    extra += FieldError(PAYMENT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_PAYMENT_DATE.toString()))
                }
            }
        body?.get(CURRENCY)?.takeUnless { it.isNull }?.let {
            if (!it.isString || it.stringValue() != CURRENCY_GTQ) {
                extra += FieldError(CURRENCY, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(CURRENCY_GTQ)))
            }
        }
        val notes = fields.string(NOTES, required = false, maxLength = MAX_NOTES, trim = true)
        // 1 to 50 lines: an empty list and one of more than 50 are both OUT_OF_RANGE on `lines`.
        val raw = body?.get(LINES)
        val lines =
            if (raw != null && raw.isArray && raw.size() > MAX_LINES) {
                extra += linesOutOfRange()
                null
            } else {
                fields.objects(LINES, MAX_LINES, KIND, INVOICE_ID, ADVANCE_ID, REGULARISATION_ID, AMOUNT, ISR_AMOUNT, ISR_REASON)?.also {
                    if (it.isEmpty()) {
                        extra +=
                            linesOutOfRange()
                    }
                }
            }
        val seen = mutableSetOf<UUID>()
        val parsed =
            lines?.mapIndexed { index, line ->
                // Since slice 14c-1 (BR-PAY-045): a line's kind, `APLICACION` when absent; an `ANTICIPO` line names an advance and
                // nothing of an invoice or of the ISR.
                val kind =
                    line.string(KIND, required = false, maxLength = MAX_METHOD)?.let { value ->
                        BODY_KINDS.firstOrNull { it.name == value }
                            ?: null.also {
                                extra +=
                                    FieldError(
                                        "$LINES[$index].$KIND",
                                        FieldErrorCode.NOT_ALLOWED_VALUE,
                                        mapOf("allowed" to BODY_KINDS.map { k -> k.name }),
                                    )
                            }
                    } ?: if (raw?.get(index)?.get(KIND)?.isNull == false) null else PaymentLineKind.APLICACION
                // A kind not known says nothing of which target the line names: its fault alone is answered.
                if (kind == null) return@mapIndexed null
                val advanceLine = kind == PaymentLineKind.ANTICIPO
                val noteLine = kind == PaymentLineKind.REGULARIZACION
                val node = raw?.get(index)
                // A line names one target: an invoice, an advance or (since slice 14d-2) an ABONO note; the others are refused, and
                // an advance or a note line withholds nothing.
                val refused =
                    when {
                        advanceLine -> listOf(INVOICE_ID, REGULARISATION_ID, ISR_AMOUNT, ISR_REASON)
                        noteLine -> listOf(INVOICE_ID, ADVANCE_ID, ISR_AMOUNT, ISR_REASON)
                        else -> listOf(ADVANCE_ID, REGULARISATION_ID)
                    }
                refused.filter { node?.get(it)?.isNull == false }.forEach {
                    extra += FieldError("$LINES[$index].$it", FieldErrorCode.NOT_ALLOWED_VALUE)
                }
                val invoice = if (advanceLine || noteLine) null else line.uuid(INVOICE_ID)
                val advance = if (advanceLine) line.uuid(ADVANCE_ID) else null
                val note = if (noteLine) line.uuid(REGULARISATION_ID) else null
                val amount = line.integer(AMOUNT, 1, MAX_AMOUNT)
                // BR-PAY-026: an absent or null amount is the suggestion; a given one is 0 up to the suggestion (checked by the service).
                val isr =
                    if (!advanceLine && !noteLine && node?.get(ISR_AMOUNT)?.isNull == false) {
                        line.integer(ISR_AMOUNT, 0, MAX_AMOUNT)
                    } else {
                        null
                    }
                val reason =
                    if (advanceLine || noteLine) null else line.string(ISR_REASON, required = false, maxLength = MAX_REASON, trim = true)
                if (invoice != null && !seen.add(invoice)) extra += FieldError("$LINES[$index].$INVOICE_ID", FieldErrorCode.NOT_UNIQUE)
                if (advance != null && !seen.add(advance)) extra += FieldError("$LINES[$index].$ADVANCE_ID", FieldErrorCode.NOT_UNIQUE)
                if (note != null && !seen.add(note)) extra += FieldError("$LINES[$index].$REGULARISATION_ID", FieldErrorCode.NOT_UNIQUE)
                when {
                    amount == null -> null
                    advanceLine -> advance?.let { PaymentLineCommand(null, amount, kind = kind, advanceId = it) }
                    noteLine -> note?.let { PaymentLineCommand(null, amount, kind = kind, regularisationId = it) }
                    else -> invoice?.let { PaymentLineCommand(it, amount, isr, reason) }
                }
            }
        // BR-PAY-043: at most 30 adjustment lines, each an account, a side, a description of 5 to 200 characters and an amount.
        val adjustmentNodes = body?.get(ADJUSTMENTS)
        val adjustments = mutableListOf<PaymentAdjustmentCommand>()
        if (adjustmentNodes != null && !adjustmentNodes.isNull) {
            if (!adjustmentNodes.isArray || adjustmentNodes.size() > MAX_ADJUSTMENTS) {
                extra += FieldError(ADJUSTMENTS, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 0, "max" to MAX_ADJUSTMENTS))
            } else {
                fields
                    .objects(
                        ADJUSTMENTS,
                        MAX_ADJUSTMENTS,
                        ACCOUNT_ID,
                        SIDE,
                        DESCRIPTION,
                        AMOUNT,
                        BRANCH_ID,
                        COST_CENTER_ID,
                        BUSINESS_LINE_ID,
                        PROJECT_ID,
                    )?.forEachIndexed { index, item ->
                        val side =
                            item.string(SIDE, required = true, maxLength = MAX_METHOD)?.let { value ->
                                AdjustmentSide.entries.firstOrNull { it.name == value }
                                    ?: null.also {
                                        extra +=
                                            FieldError(
                                                "$ADJUSTMENTS[$index].$SIDE",
                                                FieldErrorCode.NOT_ALLOWED_VALUE,
                                                mapOf("allowed" to AdjustmentSide.entries.map { it.name }),
                                            )
                                    }
                            }
                        val account = item.uuid(ACCOUNT_ID)
                        val description =
                            item.string(
                                DESCRIPTION,
                                required = true,
                                minLength = MIN_DESCRIPTION,
                                maxLength = MAX_DESCRIPTION,
                                trim = true,
                                singleLine = true,
                            )
                        val amount = item.integer(AMOUNT, 1, MAX_AMOUNT)
                        val branch = item.optionalUuid(BRANCH_ID)
                        val costCenter = item.optionalUuid(COST_CENTER_ID)
                        val businessLine = item.optionalUuid(BUSINESS_LINE_ID)
                        val project = item.optionalUuid(PROJECT_ID)
                        if (side != null && account != null && description != null && amount != null) {
                            adjustments +=
                                PaymentAdjustmentCommand(account, side, description, amount, branch, costCenter, businessLine, project)
                        }
                    }
            }
        }
        // BR-PAY-052: at most 20 offsets, each naming one source (a CARGO note or a credit note) and an amount.
        val offsetNodes = body?.get(OFFSETS)
        val offsets = mutableListOf<PaymentOffsetCommand>()
        if (offsetNodes != null && !offsetNodes.isNull) {
            if (!offsetNodes.isArray || offsetNodes.size() > MAX_OFFSETS) {
                extra += FieldError(OFFSETS, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 0, "max" to MAX_OFFSETS))
            } else {
                val sources = mutableSetOf<UUID>()
                fields.objects(OFFSETS, MAX_OFFSETS, REGULARISATION_ID, CREDIT_NOTE_ID, AMOUNT)?.forEachIndexed { index, item ->
                    val node = offsetNodes.get(index)
                    val regularisation = item.optionalUuid(REGULARISATION_ID)
                    val creditNote = item.optionalUuid(CREDIT_NOTE_ID)
                    val amount = item.integer(AMOUNT, 1, MAX_AMOUNT)
                    val named = listOf(REGULARISATION_ID, CREDIT_NOTE_ID).count { node?.get(it)?.isNull == false }
                    if (named != 1) extra += FieldError("$OFFSETS[$index].$REGULARISATION_ID", FieldErrorCode.REQUIRED)
                    val source = regularisation ?: creditNote
                    if (source != null && !sources.add(source)) {
                        extra +=
                            FieldError(
                                "$OFFSETS[$index].${if (regularisation != null) REGULARISATION_ID else CREDIT_NOTE_ID}",
                                FieldErrorCode.NOT_UNIQUE,
                            )
                    }
                    if (named == 1 && amount != null) offsets += PaymentOffsetCommand(regularisation, creditNote, amount)
                }
            }
        }
        // BR-JRN-012: the entry credits the bank with the total, and a journal line is at most 1 000 000 000 000 cents.
        if ((parsed?.filterNotNull()?.sumOf { it.amount } ?: 0) > MAX_AMOUNT) {
            extra += FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("maxTotal" to MAX_AMOUNT))
        }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return PaymentCommand(
            supplierId = checkNotNull(supplier),
            bankAccountId = checkNotNull(bank),
            method = checkNotNull(method),
            reference = reference,
            paymentDate = checkNotNull(paymentDate),
            notes = notes,
            lines = checkNotNull(parsed).map { checkNotNull(it) },
            adjustments = adjustments,
            offsets = offsets,
        )
    }

    private fun linesOutOfRange() = FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_LINES))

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

    private fun answer(payment: SupplierPaymentResponse): ResponseEntity<SupplierPaymentResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(payment.version)).body(payment)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        /** BR-PAY-006: the first date of the company's payments (the first IVA rate on record, as the invoices). */
        val MIN_PAYMENT_DATE: LocalDate = LocalDate.of(2026, 1, 1)
        const val PATH = "/api/v1/supplier-payments"
        const val SUPPLIER_ID = "supplierId"
        const val STATUS = "status"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val FROM = "from"
        const val TO = "to"
        const val Q = "q"
        const val METHOD = "method"
        const val REFERENCE = "reference"
        const val LOT = "lot"
        const val PAYMENT_DATE = "paymentDate"
        const val CURRENCY = "currency"
        const val NOTES = "notes"
        const val LINES = "lines"
        const val INVOICE_ID = "invoiceId"
        const val ADVANCE_ID = "advanceId"
        const val REGULARISATION_ID = "regularisationId"
        const val CREDIT_NOTE_ID = "creditNoteId"
        const val OFFSETS = "offsets"
        const val MAX_OFFSETS = 20

        /** The kinds a line of the body may have: an offset has its own list and an adjustment its own. */
        val BODY_KINDS = listOf(PaymentLineKind.APLICACION, PaymentLineKind.ANTICIPO, PaymentLineKind.REGULARIZACION)
        const val KIND = "kind"
        const val AMOUNT = "amount"
        const val ISR_AMOUNT = "isrAmount"
        const val ISR_REASON = "isrReason"
        const val REASON = "reason"
        const val PAYEE = "payee"
        const val CHEQUE_NUMBER_FORMAT = "chequeNumber"
        const val CURRENCY_GTQ = "GTQ"
        const val MAX_Q = 50
        const val MAX_METHOD = 30
        const val MAX_REFERENCE = 40
        const val MAX_NOTES = 500
        const val MAX_REASON = 500
        const val MAX_LINES = 50
        const val MAX_ADJUSTMENTS = 30
        const val MIN_DESCRIPTION = 5
        const val MAX_DESCRIPTION = 200
        const val ADJUSTMENTS = "adjustments"
        const val ACCOUNT_ID = "accountId"
        const val SIDE = "side"
        const val DESCRIPTION = "description"
        const val BRANCH_ID = "branchId"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val PROJECT_ID = "projectId"
        const val MAX_AMOUNT = 1_000_000_000_000L
        val REFERENCE_FORMAT = Regex("^[A-Za-z0-9/ -]+$")
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
