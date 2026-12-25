package com.bbacore.sales.rec

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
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
import io.swagger.v3.oas.annotations.Hidden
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
import org.springframework.http.MediaType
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
 * UC-SAL-006..012: the receivables aged by customer, the customers' receipts and (10a-2) their returned cheques. The aging answers JSON by default and, asked with
 * `Accept: text/csv`, the same rows as a file (the CSV handler is left out of the OpenAPI document, as the books', ReportController).
 */
@RestController
@Tag(name = "SAL")
internal class ReceiptController(
    private val receipts: ReceiptService,
    private val returns: ReceiptReturnService,
    private val receivables: ReceivablesService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-SAL-007: offset paging, default `-receiptDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("receiptDate", "number", "amount"),
            defaultSort = listOf(SortKey("receiptDate", descending = true)),
            filters = setOf(CUSTOMER_ID, STATUS, FORM, BANK_ACCOUNT_ID, FROM, TO, Q, AWAITING_CONFIRMATION),
        )

    // UC-SAL-006: offset paging, default `-total` (then the customer's code and id).
    private val agingSpec =
        ListSpec(
            sortable = setOf("total", "name"),
            defaultSort = listOf(SortKey("total", descending = true)),
            filters = setOf(AS_OF, CUSTOMER_ID),
        )

    // ---- UC-SAL-006 -------------------------------------------------------------------------------------------------------------

    @RequiresPermission(SalPermissions.SALE_READ)
    @GetMapping(RECEIVABLES, produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "listReceivables", summary = "UC-SAL-006: See the receivables aged by customer")
    @Parameter(
        name = AS_OF,
        `in` = ParameterIn.QUERY,
        description = "Default today in Guatemala; not after it, not before 2026-01-01",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`total`, `name`, with `-` for descending; default `-total`",
        schema = Schema(type = "string"),
    )
    fun aging(request: HttpServletRequest): ReceivablesResponse {
        val list = agingSpec.parse(request.parameterMap)
        return receivables.aging(list, asOf(list), customer(list))
    }

    @Hidden
    @RequiresPermission(SalPermissions.SALE_READ)
    @GetMapping(RECEIVABLES, produces = [Csv.MEDIA_TYPE_VALUE])
    fun agingCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val list = agingSpec.parse(request.parameterMap)
        val asOf = asOf(list)
        return receivables.csv(list.sort, asOf, customer(list), session).toResponse("antiguedad-cuentas-por-cobrar-$asOf.csv")
    }

    // ---- UC-SAL-007, UC-SAL-008 ---------------------------------------------------------------------------------------------------

    @RequiresPermission(SalPermissions.RECEIPT_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listReceipts", summary = "UC-SAL-007: List receipts")
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = ReceiptStatus::class)))
    @Parameter(name = FORM, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = ReceiptForm::class)))
    @Parameter(
        name = BANK_ACCOUNT_ID,
        `in` = ParameterIn.QUERY,
        description = "Needs bank.read besides receipt.read (403 AUTH_FORBIDDEN otherwise)",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Receipt date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Receipt date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the REC number or of the reference, any case",
        schema = Schema(type = "string", maxLength = MAX_Q),
    )
    @Parameter(
        name = AWAITING_CONFIRMATION,
        `in` = ParameterIn.QUERY,
        description = "`true`: the posted cheques whose funds are not confirmed (BR-SAL-053); `false`: every other receipt",
        schema = Schema(type = "boolean"),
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
        description = "`receiptDate`, `number`, `amount`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<ReceiptResponse> {
        val list = listSpec.parse(request.parameterMap)
        val customer = single(list, CUSTOMER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(CUSTOMER_ID) }
        val statuses =
            list.filter(STATUS).map { value -> ReceiptStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val forms = list.filter(FORM).map { value -> ReceiptForm.entries.firstOrNull { it.name == value } ?: throw invalid(FORM) }
        val bank = single(list, BANK_ACCOUNT_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BANK_ACCOUNT_ID) }
        // E3 (security review M1): filtering by a bank account tells which receipts went into it, so it needs bank.read, as the
        // answer names the account only for it; refused as a bank form is refused at recording (UC-SAL-009 E4).
        if (bank != null && SalPermissions.BANK_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to SalPermissions.BANK_READ))
        }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        val awaiting =
            single(list, AWAITING_CONFIRMATION)?.let { it.toBooleanStrictOrNull() ?: throw invalid(AWAITING_CONFIRMATION) }
        return receipts.list(list, ReceiptFilter(customer, statuses, forms, bank, from, to, q, awaiting), session.permissions)
    }

    @RequiresPermission(SalPermissions.RECEIPT_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getReceipt", summary = "UC-SAL-008: See a receipt")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ReceiptResponse> = answer(receipts.get(uuid(id), session.permissions))

    // ---- UC-SAL-009 -------------------------------------------------------------------------------------------------------------

    @RequiresPermission(SalPermissions.RECEIPT_CREATE)
    @PostMapping(PATH)
    @Operation(
        operationId = "recordReceipt",
        summary = "UC-SAL-009: Record a receipt of a customer, applied to its certified credit sales, which posts its entry",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The receipt with its applications",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = ReceiptResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ReceiptRequest::class))])
    fun record(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val created = receipts.record(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    // ---- UC-SAL-010 -------------------------------------------------------------------------------------------------------------

    @RequiresPermission(SalPermissions.RECEIPT_VOID)
    @PostMapping("$PATH/{id}/void")
    @Operation(operationId = "voidReceipt", summary = "UC-SAL-010: Void a receipt, which reverses its entry and restores the balances")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = VoidReceiptRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ReceiptResponse> {
        val receiptId = uuid(id)
        val version = IfMatch.parse(ifMatch) // E7
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        fields.validate() // E5
        return answer(receipts.void(receiptId, version, checkNotNull(reason), session))
    }

    // ---- UC-SAL-011, UC-SAL-012 (increment 10a-2) -------------------------------------------------------------------------------

    @RequiresPermission(SalPermissions.RECEIPT_RETURN)
    @PostMapping("$PATH/{id}/return")
    @Operation(
        operationId = "returnReceipt",
        summary =
            "UC-SAL-011: Record a returned cheque on a cheque receipt, which posts the return's entry and reopens its sales " +
                "(bank.read and bank.reconcile too from a statement line)",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The receipt, DEVUELTO, with its return",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = ReceiptResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ReturnReceiptRequest::class))])
    fun returnCheque(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The receipt's version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val receiptId = uuid(id)
        val command = parseReturn(body) // E3
        val version = IfMatch.parse(ifMatch) // E6
        return idempotency
            .run(key, "POST", "$PATH/$receiptId/return", body, session.userId) {
                val returned = returns.record(receiptId, version, command, session)
                Created(200, mapOf(HttpHeaders.ETAG to IfMatch.etag(returned.version)), returned)
            }.toResponseEntity()
    }

    @RequiresPermission(SalPermissions.RECEIPT_VOID)
    @PostMapping("$PATH/{id}/return/void")
    @Operation(
        operationId = "voidReceiptReturn",
        summary = "UC-SAL-012: Void a returned cheque's record, which reverses its entry and applies the receipt again (never its author)",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = VoidReceiptReturnRequest::class))])
    fun voidReturn(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The receipt's version the client read, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ReceiptResponse> {
        val receiptId = uuid(id)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        fields.validate() // E3
        val version = IfMatch.parse(ifMatch) // E5
        return answer(returns.void(receiptId, version, checkNotNull(reason), session))
    }

    /** UC-SAL-011 E3: every fault of the body in one answer (BR-SAL-022). */
    private fun parseReturn(body: JsonNode?): ReturnCommand {
        val fields = JsonBody.of(body, REASON, STATEMENT_LINE_ID, DATE)
        val extra = mutableListOf<FieldError>()
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        val line = fields.optionalUuid(STATEMENT_LINE_ID)
        val fromLine = body?.get(STATEMENT_LINE_ID)?.isNull == false
        // The date: with a line only (a return is dated today otherwise).
        val dateSent = body?.get(DATE)?.isNull == false
        val date =
            when {
                dateSent && !fromLine -> null.also { extra += FieldError(DATE, FieldErrorCode.NOT_ALLOWED_VALUE) }
                dateSent -> fields.date(DATE)
                else -> null
            }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return ReturnCommand(checkNotNull(reason), line, date)
    }

    /** UC-SAL-009 step 3, E2: every fault of the body in one answer (BR-SAL-017, BR-SAL-018). */
    private fun parse(body: JsonNode?): ReceiptCommand {
        val fields =
            JsonBody.of(body, CUSTOMER_ID, RECEIPT_DATE, FORM, BANK_ACCOUNT_ID, BRANCH_ID, REFERENCE, AMOUNT, CURRENCY, NOTES, APPLICATIONS)
        val extra = mutableListOf<FieldError>()
        val today = BusinessDate.today(clock)
        val customer = fields.uuid(CUSTOMER_ID)
        val receiptDate =
            fields.date(RECEIPT_DATE)?.also {
                if (it.isAfter(today)) extra += FieldError(RECEIPT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                if (it.isBefore(MIN_RECEIPT_DATE)) {
                    extra += FieldError(RECEIPT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_RECEIPT_DATE.toString()))
                }
            }
        val form =
            fields.string(FORM, required = true, maxLength = MAX_CODE)?.let { value ->
                ReceiptForm.entries.firstOrNull { it.name == value }
                    ?: null.also {
                        extra +=
                            FieldError(FORM, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to ReceiptForm.entries.map { f -> f.name }))
                    }
            }
        val bank = fields.optionalUuid(BANK_ACCOUNT_ID)
        val sentBank = body?.get(BANK_ACCOUNT_ID)?.takeUnless { it.isNull } != null
        val reference =
            fields.string(
                REFERENCE,
                required = false,
                maxLength = MAX_REFERENCE,
                trim = true,
                singleLine = true,
                pattern = REFERENCE_FORMAT,
            )
        val sentReference = body?.get(REFERENCE)?.takeUnless { it.isNull } != null
        if (form != null && form.bank) {
            if (!sentBank) extra += FieldError(BANK_ACCOUNT_ID, FieldErrorCode.REQUIRED)
            if (!sentReference || (reference == null && body?.get(REFERENCE)?.let { it.isString && it.stringValue().isBlank() } == true)) {
                extra += FieldError(REFERENCE, FieldErrorCode.REQUIRED)
            }
        }
        if (form == ReceiptForm.EFECTIVO && sentBank) extra += FieldError(BANK_ACCOUNT_ID, FieldErrorCode.NOT_ALLOWED_VALUE)
        // 7d (BR-POS-004): an EFECTIVO receipt names the branch where the cash is received; a bank form names none.
        val branch = fields.optionalUuid(BRANCH_ID)
        val sentBranch = body?.get(BRANCH_ID)?.takeUnless { it.isNull } != null
        if (form == ReceiptForm.EFECTIVO && !sentBranch) extra += FieldError(BRANCH_ID, FieldErrorCode.REQUIRED)
        if (form != null && form.bank && sentBranch) extra += FieldError(BRANCH_ID, FieldErrorCode.NOT_ALLOWED_VALUE)
        val amount = fields.integer(AMOUNT, 1, MAX_AMOUNT)
        body?.get(CURRENCY)?.takeUnless { it.isNull }?.let {
            if (!it.isString || it.stringValue() != ReceiptService.CURRENCY) {
                extra += FieldError(CURRENCY, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(ReceiptService.CURRENCY)))
            }
        }
        val notes = fields.string(NOTES, required = false, maxLength = MAX_NOTES, trim = true)
        // 1 to 50 applications: an empty list and one of more than 50 are both OUT_OF_RANGE on `applications`.
        val raw = body?.get(APPLICATIONS)
        val applications =
            if (raw != null && raw.isArray && raw.size() > MAX_APPLICATIONS) {
                extra += applicationsOutOfRange()
                null
            } else {
                fields
                    .objects(
                        APPLICATIONS,
                        MAX_APPLICATIONS,
                        SALE_ID,
                        CUSTOMER_NOTE_ID,
                        SALE_NOTE_ID,
                        AMOUNT,
                        VAT_WITHHELD,
                    )?.also { if (it.isEmpty()) extra += applicationsOutOfRange() }
            }
        val seen = mutableSetOf<UUID>()
        val parsed =
            applications?.mapIndexed { index, application ->
                // Slice 15c (BR-SAL-017 as revised): the target is a sale or a cargo, exactly one of the two.
                val sale = application.optionalUuid(SALE_ID)
                val note = application.optionalUuid(CUSTOMER_NOTE_ID)
                val debit = application.optionalUuid(SALE_NOTE_ID)
                val applied = application.integer(AMOUNT, 1, MAX_AMOUNT)
                val target = sale ?: note ?: debit
                val named = listOfNotNull(sale, note, debit).size
                if (named == 0) extra += FieldError("$APPLICATIONS[$index].$SALE_ID", FieldErrorCode.REQUIRED)
                if (named > 1) {
                    extra += FieldError("$APPLICATIONS[$index].$CUSTOMER_NOTE_ID", FieldErrorCode.NOT_ALLOWED_VALUE)
                }
                if (target != null && !seen.add(target)) {
                    extra +=
                        FieldError(
                            "$APPLICATIONS[$index].${if (sale != null) {
                                SALE_ID
                            } else if (note != null) {
                                CUSTOMER_NOTE_ID
                            } else {
                                SALE_NOTE_ID
                            }}",
                            FieldErrorCode.NOT_UNIQUE,
                        )
                }
                // Slice 14f (BR-SAL-035): an optional withholding, 1 cent up to the application's amount, with its certificate
                // dated on or before the receipt and today (its sale's date is the service's check, under the sale's lock).
                val sentWithholding = raw?.get(index)?.get(VAT_WITHHELD)?.takeUnless { it.isNull } != null
                val withholding =
                    if (!sentWithholding) {
                        null
                    } else {
                        application.nested(VAT_WITHHELD, AMOUNT, CERTIFICATE_NUMBER, CERTIFICATE_DATE)?.let { w ->
                            val withheld = w.integer(AMOUNT, 1, MAX_AMOUNT)
                            val number =
                                w.string(
                                    CERTIFICATE_NUMBER,
                                    required = true,
                                    maxLength = MAX_CERTIFICATE,
                                    trim = true,
                                    singleLine = true,
                                )
                            val date = w.date(CERTIFICATE_DATE)
                            val at = "$APPLICATIONS[$index].$VAT_WITHHELD"
                            if (withheld != null && applied != null && withheld > applied) {
                                extra += FieldError("$at.$AMOUNT", FieldErrorCode.OUT_OF_RANGE, mapOf("max" to applied))
                            }
                            val latest = listOfNotNull(receiptDate, today).min()
                            if (date != null && date.isAfter(latest)) {
                                extra += FieldError("$at.$CERTIFICATE_DATE", FieldErrorCode.OUT_OF_RANGE, mapOf("max" to latest.toString()))
                            }
                            if (withheld != null && number != null && date != null) VatWithholdingCommand(withheld, number, date) else null
                        }
                    }
                // The IVA withheld is a sale's alone (BR-SAL-035).
                if ((note != null || debit != null) && sentWithholding) {
                    extra += FieldError("$APPLICATIONS[$index].$VAT_WITHHELD", FieldErrorCode.NOT_ALLOWED_VALUE)
                }
                if (named == 1 &&
                    applied != null &&
                    (!sentWithholding || withholding != null) &&
                    (sale != null || !sentWithholding)
                ) {
                    ApplicationCommand(sale, applied, withholding, note, debit)
                } else {
                    null
                }
            }
        // BR-JRN-012: the entry debits the amount on one line, and a journal line is at most 1 000 000 000 000 cents.
        if ((parsed?.filterNotNull()?.sumOf { it.amount } ?: 0) > MAX_AMOUNT) {
            extra += FieldError(APPLICATIONS, FieldErrorCode.OUT_OF_RANGE, mapOf("maxTotal" to MAX_AMOUNT))
        }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return ReceiptCommand(
            customerId = checkNotNull(customer),
            receiptDate = checkNotNull(receiptDate),
            form = checkNotNull(form),
            bankAccountId = if (checkNotNull(form).bank) checkNotNull(bank) else null,
            reference = reference,
            amount = checkNotNull(amount),
            notes = notes,
            applications = checkNotNull(parsed).map { checkNotNull(it) },
            branchId = if (form == ReceiptForm.EFECTIVO) checkNotNull(branch) else null,
        )
    }

    private fun applicationsOutOfRange() =
        FieldError(APPLICATIONS, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_APPLICATIONS))

    /** UC-SAL-006 E2: `asOf` a date, not after today (Guatemala) nor before 2026-01-01; today by default. */
    private fun asOf(list: ListRequest): LocalDate {
        val today = BusinessDate.today(clock)
        return date(list, AS_OF)?.also { if (it.isAfter(today) || it.isBefore(MIN_RECEIPT_DATE)) throw invalid(AS_OF) } ?: today
    }

    private fun customer(list: ListRequest): UUID? = single(list, CUSTOMER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(CUSTOMER_ID) }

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

    private fun answer(receipt: ReceiptResponse): ResponseEntity<ReceiptResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(receipt.version)).body(receipt)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        /** The first date of the company's receipts (the first IVA rate on record, as the sales). */
        val MIN_RECEIPT_DATE: LocalDate = LocalDate.of(2026, 1, 1)
        const val PATH = "/api/v1/receipts"
        const val RECEIVABLES = "/api/v1/receivables"
        const val AS_OF = "asOf"
        const val CUSTOMER_ID = "customerId"
        const val STATUS = "status"
        const val FORM = "form"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val BRANCH_ID = "branchId"
        const val FROM = "from"
        const val TO = "to"
        const val Q = "q"
        const val AWAITING_CONFIRMATION = "awaitingConfirmation"
        const val RECEIPT_DATE = "receiptDate"
        const val REFERENCE = "reference"
        const val AMOUNT = "amount"
        const val CURRENCY = "currency"
        const val NOTES = "notes"
        const val APPLICATIONS = "applications"
        const val VAT_WITHHELD = "vatWithheld"
        const val CERTIFICATE_NUMBER = "certificateNumber"
        const val CERTIFICATE_DATE = "certificateDate"
        const val MAX_CERTIFICATE = 30
        const val SALE_ID = "saleId"
        const val CUSTOMER_NOTE_ID = "customerNoteId"
        const val SALE_NOTE_ID = "saleNoteId"
        const val REASON = "reason"
        const val STATEMENT_LINE_ID = "statementLineId"
        const val DATE = "date"
        const val MAX_Q = 50
        const val MAX_CODE = 30
        const val MAX_REFERENCE = 40
        const val MAX_NOTES = 500
        const val MAX_REASON = 500
        const val MAX_APPLICATIONS = 50
        const val MAX_AMOUNT = 1_000_000_000_000L
        val REFERENCE_FORMAT = Regex("^[A-Za-z0-9/ -]+$")
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
