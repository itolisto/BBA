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
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-PAY-018..024: the payments of a month's ISR withholdings to SAT (BR-PAY-027, BR-PAY-029). */
@RestController
@Tag(name = "PAY")
internal class SatPaymentController(
    private val payments: SatPaymentService,
    private val taxTypes: SatPaymentTypes,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-PAY-018: offset paging, default `-paymentDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("paymentDate", "number", "total"),
            defaultSort = listOf(SortKey("paymentDate", descending = true)),
            filters = setOf(STATUS, KIND, TAX_TYPE, MONTH, BANK_ACCOUNT_ID, FROM, TO, Q),
        )

    @RequiresPermission(PayPermissions.PAYMENT_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listSatPayments", summary = "UC-PAY-018: List the payments to SAT")
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = SatPaymentStatus::class)))
    @Parameter(name = KIND, `in` = ParameterIn.QUERY, schema = Schema(implementation = SatPaymentKind::class))
    @Parameter(
        name = TAX_TYPE,
        `in` = ParameterIn.QUERY,
        description = "An `IMPUESTO` payment's tax type (BR-TAX-026; since slice 14h)",
        schema = Schema(type = "string", maxLength = MAX_TAX_TYPE),
    )
    @Parameter(
        name = MONTH,
        `in` = ParameterIn.QUERY,
        description = "The withholdings' month, `YYYY-MM`",
        schema = Schema(type = "string", pattern = "^\\d{4}-\\d{2}$"),
    )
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
        description = "Part of the PSA number or of the reference, any case",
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
    ): ListResponse<SatPaymentResponse> {
        val list = listSpec.parse(request.parameterMap)
        val statuses =
            list.filter(STATUS).map { value -> SatPaymentStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val kind = single(list, KIND)?.let { value -> SatPaymentKind.entries.firstOrNull { it.name == value } ?: throw invalid(KIND) }
        val taxType = single(list, TAX_TYPE)?.also { if (it !in taxTypes.codes()) throw invalid(TAX_TYPE) }
        val month =
            single(list, MONTH)?.let {
                if (!MONTH_FORMAT.matches(it)) throw invalid(MONTH)
                runCatching { LocalDate.parse("$it-01") }.getOrNull() ?: throw invalid(MONTH)
            }
        val bank = single(list, BANK_ACCOUNT_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BANK_ACCOUNT_ID) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        return payments.list(list, SatPaymentFilter(statuses, kind, month, bank, from, to, q, taxType = taxType), session)
    }

    @RequiresPermission(PayPermissions.PAYMENT_READ)
    @GetMapping("/api/v1/sat-payment-ducas")
    @Operation(
        operationId = "listSatPayableDucas",
        summary = "UC-PAY-070: List the live DUCAs a payment to SAT of kind DUCA may still pay",
    )
    fun payableDucas(request: HttpServletRequest): ListResponse<SatPayableDuca> {
        // A fixed catalogue: no paging, filter or sort.
        request.parameterMap.keys
            .minOrNull()
            ?.let { throw invalid(it) }
        return payments.payableDucas()
    }

    @RequiresPermission(PayPermissions.PAYMENT_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getSatPayment", summary = "UC-PAY-019: See a payment to SAT")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SatPaymentResponse> = answer(payments.get(uuid(id), session))

    @RequiresPermission(PayPermissions.PAYMENT_PREPARE)
    @PostMapping(PATH)
    @Operation(
        operationId = "prepareSatPayment",
        summary = "UC-PAY-020: Prepare a payment to SAT, of a month's ISR withholdings or of another tax, for another person to approve",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The prepared payment, with its lines",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = SatPaymentResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SatPaymentRequest::class))])
    fun prepare(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        val answer =
            idempotency.run(key, "POST", PATH, body, session.userId) {
                val created = payments.prepare(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }
        return answer.toResponseEntity()
    }

    @RequiresPermission(PayPermissions.PAYMENT_APPROVE)
    @PostMapping("$PATH/{id}/approve")
    @Operation(operationId = "approveSatPayment", summary = "UC-PAY-021: Approve a payment to SAT, which posts its entry")
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SatPaymentResponse> {
        val paymentId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(payments.approve(paymentId, version, session))
    }

    @RequiresPermission(PayPermissions.PAYMENT_APPROVE)
    @PostMapping("$PATH/{id}/reject")
    @Operation(operationId = "rejectSatPayment", summary = "UC-PAY-022: Reject a payment to SAT, returning its withholdings to pending")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PaymentReasonRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SatPaymentResponse> {
        val paymentId = uuid(id)
        val reason = reason(body)
        val version = IfMatch.parse(ifMatch)
        return answer(payments.reject(paymentId, version, reason, session))
    }

    @RequiresPermission(PayPermissions.PAYMENT_VOID)
    @PostMapping("$PATH/{id}/void")
    @Operation(operationId = "voidSatPayment", summary = "UC-PAY-023: Void a payment to SAT, which reverses its entry")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PaymentReasonRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SatPaymentResponse> {
        val paymentId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val reason = reason(body)
        return answer(payments.void(paymentId, version, reason, session))
    }

    @RequiresPermission(PayPermissions.PAYMENT_REFERENCE_UPDATE)
    @PatchMapping("$PATH/{id}/bank-reference")
    @Operation(
        operationId = "updateSatPaymentBankReference",
        summary = "UC-PAY-024: Give or change the BancaSAT reference of a posted payment to SAT",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SatReferenceRequest::class))])
    fun reference(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SatPaymentResponse> {
        // E1 before the body: an invalid one answers 403 too. The annotation is the endpoint's own code; `payment.read` is the use
        // case's second precondition (the answer is the payment).
        if (PayPermissions.PAYMENT_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PayPermissions.PAYMENT_READ))
        }
        val paymentId = uuid(id)
        val fields = JsonBody.of(body, REFERENCE)
        val reference =
            fields.string(REFERENCE, required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true, pattern = REFERENCE_FORMAT)
        fields.validate()
        val version = IfMatch.parse(ifMatch)
        return answer(payments.setReference(paymentId, version, checkNotNull(reference), session))
    }

    /** UC-PAY-022 E2, UC-PAY-023 E2: a reason of 1 to 500 characters, nothing else. */
    private fun reason(body: JsonNode?): String {
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        fields.validate()
        return checkNotNull(reason)
    }

    /**
     * UC-PAY-020 E2: every fault of the body in one answer (BR-PAY-027). The kind (`ISR_RETENCIONES` when absent) decides the other
     * fields: `total` and `count` for the withholdings, `taxType`, `amount` and `accountId` for another tax (A1, BR-PAY-030); a field
     * of the other kind is `UNKNOWN_FIELD`.
     */
    private fun parse(body: JsonNode?): SatPaymentCommand {
        val extra = mutableListOf<FieldError>()
        val kindNode = body?.get(KIND)?.takeUnless { it.isNull }
        val kind =
            when {
                kindNode == null -> SatPaymentKind.ISR_RETENCIONES
                kindNode.isString -> SatPaymentKind.entries.firstOrNull { it.name == kindNode.stringValue() }
                else -> null
            }
        if (kind == null) {
            extra += FieldError(KIND, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to SatPaymentKind.entries.map { it.name }))
        }
        val tax = kind == SatPaymentKind.IMPUESTO
        val duca = kind == SatPaymentKind.DUCA
        val common = arrayOf(KIND, MONTH, BANK_ACCOUNT_ID, PAYMENT_DATE, METHOD, REFERENCE, NOTES)
        val fields =
            when (kind) {
                // Slice 16f, BR-PUR-017: a DUCA payment names its DUCA; its month and amount are the DUCA's own.
                SatPaymentKind.DUCA -> JsonBody.of(body, KIND, BANK_ACCOUNT_ID, PAYMENT_DATE, METHOD, REFERENCE, NOTES, DUCA_ID)
                SatPaymentKind.IMPUESTO -> JsonBody.of(body, *common, TAX_TYPE, AMOUNT, ACCOUNT_ID)
                SatPaymentKind.ISR_RETENCIONES -> JsonBody.of(body, *common, TOTAL, COUNT)
                // An unknown kind: every field of either kind is read, so the answer lists every other fault too.
                null -> JsonBody.of(body, *common, TOTAL, COUNT, TAX_TYPE, AMOUNT, ACCOUNT_ID, DUCA_ID)
            }
        val today = BusinessDate.today(clock)
        val month =
            if (duca) {
                null
            } else {
                fields
                    .string(
                        MONTH,
                        required = true,
                        maxLength = MAX_MONTH,
                        trim = true,
                        singleLine = true,
                        pattern = MONTH_BODY_FORMAT,
                    )?.let {
                        LocalDate.parse("$it-01").also { first ->
                            if (first.isBefore(MIN_PAYMENT_DATE.withDayOfMonth(1))) {
                                extra +=
                                    FieldError(
                                        MONTH,
                                        FieldErrorCode.OUT_OF_RANGE,
                                        mapOf(
                                            "min" to MIN_PAYMENT_DATE.toString().take(MONTH_TEXT),
                                        ),
                                    )
                            }
                        }
                    }
            }
        val bank = fields.uuid(BANK_ACCOUNT_ID)
        val paymentDate =
            fields.date(PAYMENT_DATE)?.also {
                if (it.isAfter(today)) extra += FieldError(PAYMENT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                if (it.isBefore(MIN_PAYMENT_DATE)) {
                    extra += FieldError(PAYMENT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_PAYMENT_DATE.toString()))
                }
            }
        // A1, BR-PAY-030: another tax's month is not after the payment's month.
        if (tax && month != null && paymentDate != null && month.isAfter(paymentDate.withDayOfMonth(1))) {
            extra += FieldError(MONTH, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to paymentDate.toString().take(MONTH_TEXT)))
        }
        val total =
            when {
                duca -> 0L // the DUCA's own, read by the service
                tax -> fields.integer(AMOUNT, 1, MAX_AMOUNT)
                else -> fields.integer(TOTAL, 1, MAX_AMOUNT)
            }
        val count = if (tax || duca) 1L else fields.integer(COUNT, 1, SatPaymentService.MAX_LINES.toLong())
        val ducaId = if (duca) fields.uuid(DUCA_ID) else null
        val taxType =
            if (tax) fields.string(TAX_TYPE, required = true, maxLength = MAX_TAX_TYPE, trim = true, singleLine = true) else null
        val account = if (tax) fields.optionalUuid(ACCOUNT_ID) else null
        body?.get(METHOD)?.takeUnless { it.isNull }?.let {
            if (!it.isString || it.stringValue() != SatPaymentMethod.BANCASAT.name) {
                extra +=
                    FieldError(METHOD, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to SatPaymentMethod.entries.map { m -> m.name }))
            }
        }
        val reference =
            if (body?.get(REFERENCE)?.isNull == false) {
                fields.string(
                    REFERENCE,
                    required = false,
                    maxLength = MAX_REFERENCE,
                    trim = true,
                    singleLine = true,
                    pattern = REFERENCE_FORMAT,
                )
            } else {
                null
            }
        val notes = fields.string(NOTES, required = false, maxLength = MAX_NOTES, trim = true)
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return SatPaymentCommand(
            kind = checkNotNull(kind),
            month = if (duca) checkNotNull(paymentDate).withDayOfMonth(1) else checkNotNull(month),
            bankAccountId = checkNotNull(bank),
            paymentDate = checkNotNull(paymentDate),
            total = checkNotNull(total),
            count = checkNotNull(count).toInt(),
            reference = reference,
            notes = notes,
            taxType = taxType,
            accountId = account,
            ducaId = ducaId,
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

    private fun answer(payment: SatPaymentResponse): ResponseEntity<SatPaymentResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(payment.version)).body(payment)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        /** BR-PAY-027: the first date of the company's payments, as the supplier payments'. */
        val MIN_PAYMENT_DATE: LocalDate = LocalDate.of(2026, 1, 1)
        const val PATH = "/api/v1/sat-payments"
        const val STATUS = "status"
        const val KIND = "kind"
        const val TAX_TYPE = "taxType"
        const val AMOUNT = "amount"
        const val ACCOUNT_ID = "accountId"
        const val DUCA_ID = "ducaId"
        const val MAX_TAX_TYPE = 40
        const val MONTH = "month"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val FROM = "from"
        const val TO = "to"
        const val Q = "q"
        const val PAYMENT_DATE = "paymentDate"
        const val TOTAL = "total"
        const val COUNT = "count"
        const val METHOD = "method"
        const val REFERENCE = "reference"
        const val NOTES = "notes"
        const val REASON = "reason"
        const val MAX_Q = 50
        const val MAX_MONTH = 7
        const val MONTH_TEXT = 7
        const val MAX_REFERENCE = 40
        const val MAX_NOTES = 500
        const val MAX_REASON = 500
        const val MAX_AMOUNT = 1_000_000_000_000L
        val MONTH_FORMAT = Regex("^\\d{4}-\\d{2}$")
        val MONTH_BODY_FORMAT = Regex("^\\d{4}-(0[1-9]|1[0-2])$")
        val REFERENCE_FORMAT = Regex("^[A-Za-z0-9/ -]+$")
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
