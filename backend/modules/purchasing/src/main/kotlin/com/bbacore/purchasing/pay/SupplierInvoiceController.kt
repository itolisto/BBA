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
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.pur.LineKind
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
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

@RestController
@Tag(name = "PAY")
internal class SupplierInvoiceController(
    private val invoices: SupplierInvoiceService,
    private val payables: PayablesService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-PAY-001: offset paging, default `-invoiceDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("invoiceDate", "number", "total", "dueDate"),
            defaultSort = listOf(SortKey("invoiceDate", descending = true)),
            filters = setOf(SUPPLIER_ID, STATUS, FROM, TO, PURCHASE_ORDER_ID, Q, OPEN),
        )

    // UC-PAY-005: offset paging, default `-total` (then the supplier's code and id).
    private val payablesSpec =
        ListSpec(
            sortable = setOf("total", "name"),
            defaultSort = listOf(SortKey("total", descending = true)),
            filters = setOf(AS_OF, SUPPLIER_ID),
        )

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listSupplierInvoices", summary = "UC-PAY-001: List supplier invoices")
    @Parameter(name = SUPPLIER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = InvoiceStatus::class)))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Invoice date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Invoice date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = PURCHASE_ORDER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the CMP number or of the DTE number, any case",
        schema = Schema(type = "string", maxLength = MAX_Q),
    )
    @Parameter(name = OPEN, `in` = ParameterIn.QUERY, description = "With a balance above 0, or not", schema = Schema(type = "boolean"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`invoiceDate`, `number`, `total`, `dueDate`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<SupplierInvoiceResponse> {
        val list = listSpec.parse(request.parameterMap)
        val supplier = single(list, SUPPLIER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(SUPPLIER_ID) }
        val statuses =
            list.filter(STATUS).map { value -> InvoiceStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val order = single(list, PURCHASE_ORDER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(PURCHASE_ORDER_ID) }
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        val open =
            single(list, OPEN)?.let {
                when (it) {
                    "true" -> true
                    "false" -> false
                    else -> throw invalid(OPEN)
                }
            }
        return invoices.list(list, InvoiceFilter(supplier, statuses, from, to, order, q, open))
    }

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getSupplierInvoice", summary = "UC-PAY-002: See a supplier invoice")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierInvoiceResponse> = answer(invoices.get(uuid(id), session.permissions))

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_POST)
    @PostMapping(PATH)
    @Operation(
        operationId = "recordSupplierInvoice",
        summary = "UC-PAY-003: Record a supplier invoice, which posts its entry and brings its stock in",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The recorded invoice, with its lines",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = SupplierInvoiceResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = SupplierInvoiceRequest::class))])
    fun record(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val created = invoices.record(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_VOID)
    @PostMapping("$PATH/{id}/void")
    @Operation(operationId = "voidSupplierInvoice", summary = "UC-PAY-004: Void a supplier invoice, which reverses its entry and its stock")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = VoidSupplierInvoiceRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierInvoiceResponse> {
        val invoiceId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        fields.validate()
        return answer(invoices.void(invoiceId, version, checkNotNull(reason), session))
    }

    @RequiresPermission(PayPermissions.PAYMENT_READ)
    @GetMapping("/api/v1/payables")
    @Operation(operationId = "listPayables", summary = "UC-PAY-005: See the payables aged by supplier")
    @Parameter(
        name = AS_OF,
        `in` = ParameterIn.QUERY,
        description = "Default today in Guatemala; not after it",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = SUPPLIER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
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
    fun payables(request: HttpServletRequest): PayablesResponse {
        val list = payablesSpec.parse(request.parameterMap)
        val today = BusinessDate.today(clock)
        val asOf = date(list, AS_OF)?.also { if (it.isAfter(today)) throw invalid(AS_OF) } ?: today
        val supplier = single(list, SUPPLIER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(SUPPLIER_ID) }
        return payables.aging(list, asOf, supplier)
    }

    /** UC-PAY-003 E2: every fault of the body in one answer (BR-PAY-009). */
    private fun parse(body: JsonNode?): InvoiceCommand {
        val fields =
            JsonBody.of(
                body,
                SUPPLIER_ID,
                DTE_SERIES,
                DTE_NUMBER,
                DTE_AUTHORIZATION,
                INVOICE_DATE,
                BRANCH_ID,
                COST_CENTER_ID,
                BUSINESS_LINE_ID,
                PROJECT_ID,
                PURCHASE_ORDER_ID,
                VAT_CREDIT,
                CURRENCY,
                NOTES,
                LINES,
            )
        val extra = mutableListOf<FieldError>()
        val today = BusinessDate.today(clock)
        val supplier = fields.uuid(SUPPLIER_ID)
        val series = fields.string(DTE_SERIES, required = true, maxLength = MAX_DTE, trim = true, singleLine = true, pattern = DTE)
        val number = fields.string(DTE_NUMBER, required = true, maxLength = MAX_DTE, trim = true, singleLine = true, pattern = DTE)
        val authorization = fields.optionalUuid(DTE_AUTHORIZATION)
        val invoiceDate =
            fields.date(INVOICE_DATE)?.also {
                if (it.isAfter(today)) extra += FieldError(INVOICE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                // BR-PAY-009: no IVA rate on record before it (tax.api.TaxRates).
                if (it.isBefore(MIN_INVOICE_DATE)) {
                    extra += FieldError(INVOICE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_INVOICE_DATE.toString()))
                }
            }
        val branch = fields.uuid(BRANCH_ID)
        val costCenter = fields.optionalUuid(COST_CENTER_ID)
        val businessLine = fields.optionalUuid(BUSINESS_LINE_ID)
        val project = fields.optionalUuid(PROJECT_ID)
        val order = fields.optionalUuid(PURCHASE_ORDER_ID)
        val vatCredit =
            body?.get(VAT_CREDIT).let {
                when {
                    it == null || it.isNull -> null.also { extra += FieldError(VAT_CREDIT, FieldErrorCode.REQUIRED) }
                    !it.isBoolean ->
                        null.also {
                            extra +=
                                FieldError(VAT_CREDIT, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "boolean"))
                        }
                    else -> it.booleanValue()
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
        val billing = body?.get(PURCHASE_ORDER_ID)?.let { !it.isNull } ?: false
        val lineFields =
            if (billing) {
                arrayOf(KIND, ORDER_LINE_NO, PRODUCT_ID, DESCRIPTION, ACCOUNT_ID, QUANTITY, UNIT_PRICE)
            } else {
                arrayOf(KIND, PRODUCT_ID, DESCRIPTION, ACCOUNT_ID, QUANTITY, UNIT_PRICE)
            }
        val lines =
            if (raw != null && raw.isArray && raw.size() > MAX_LINES) {
                extra += linesOutOfRange()
                null
            } else {
                fields.objects(LINES, MAX_LINES, *lineFields)?.also { if (it.isEmpty()) extra += linesOutOfRange() }
            }
        val parsed =
            lines?.mapIndexed { index, line ->
                val path = "$LINES[$index]"
                val sent = raw?.get(index)
                val kind =
                    line.string(KIND, required = true, maxLength = MAX_KIND)?.let { value ->
                        LineKind.entries.firstOrNull { it.name == value }
                            ?: null.also {
                                extra +=
                                    FieldError(
                                        "$path.$KIND",
                                        FieldErrorCode.NOT_ALLOWED_VALUE,
                                        mapOf(
                                            "allowed" to LineKind.entries.map { k -> k.name },
                                        ),
                                    )
                            }
                    }
                val orderLineNo = if (billing) line.integer(ORDER_LINE_NO, 1, MAX_LINES.toLong())?.toInt() else null

                fun refused(field: String) {
                    val value = sent?.get(field)
                    if (value != null && !value.isNull) extra += FieldError("$path.$field", FieldErrorCode.NOT_ALLOWED_VALUE)
                }
                val inventory = kind == LineKind.INVENTARIO
                val product =
                    when {
                        kind == null -> line.optionalUuid(PRODUCT_ID)
                        inventory -> line.uuid(PRODUCT_ID)
                        else -> null.also { refused(PRODUCT_ID) }
                    }
                val account =
                    when {
                        kind == null -> line.optionalUuid(ACCOUNT_ID)
                        inventory -> null.also { refused(ACCOUNT_ID) }
                        else -> line.uuid(ACCOUNT_ID)
                    }
                val description =
                    line.string(
                        DESCRIPTION,
                        required = kind != null && !inventory,
                        maxLength = MAX_DESCRIPTION,
                        trim = true,
                        singleLine = true,
                    )
                val quantity = line.integer(QUANTITY, 1, MAX_QUANTITY)
                val unitPrice = line.integer(UNIT_PRICE, 1, MAX_UNIT_PRICE)
                if (quantity != null && unitPrice != null && invoiceAmountOf(quantity, unitPrice) !in 1..MAX_AMOUNT) {
                    extra += FieldError(path, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_AMOUNT))
                }
                kind?.let { k -> InvoiceLineCommand(k, orderLineNo, product, description, account, quantity ?: 0, unitPrice ?: 0) }
            }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return InvoiceCommand(
            supplierId = checkNotNull(supplier),
            dteSeries = checkNotNull(series),
            dteNumber = checkNotNull(number),
            dteAuthorization = authorization,
            invoiceDate = checkNotNull(invoiceDate),
            branchId = checkNotNull(branch),
            costCenterId = costCenter,
            businessLineId = businessLine,
            projectId = project,
            purchaseOrderId = order,
            vatCredit = checkNotNull(vatCredit),
            notes = notes,
            lines = checkNotNull(parsed).map { checkNotNull(it) },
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

    private fun answer(invoice: SupplierInvoiceResponse): ResponseEntity<SupplierInvoiceResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(invoice.version)).body(invoice)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        /** BR-PAY-009: the first date with an IVA rate on record (`tax.api.TaxRates`). */
        val MIN_INVOICE_DATE: LocalDate = LocalDate.of(2026, 1, 1)
        const val PATH = "/api/v1/supplier-invoices"
        const val SUPPLIER_ID = "supplierId"
        const val STATUS = "status"
        const val FROM = "from"
        const val TO = "to"
        const val PURCHASE_ORDER_ID = "purchaseOrderId"
        const val Q = "q"
        const val OPEN = "open"
        const val AS_OF = "asOf"
        const val DTE_SERIES = "dteSeries"
        const val DTE_NUMBER = "dteNumber"
        const val DTE_AUTHORIZATION = "dteAuthorization"
        const val INVOICE_DATE = "invoiceDate"
        const val BRANCH_ID = "branchId"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val PROJECT_ID = "projectId"
        const val VAT_CREDIT = "vatCredit"
        const val CURRENCY = "currency"
        const val NOTES = "notes"
        const val LINES = "lines"
        const val KIND = "kind"
        const val ORDER_LINE_NO = "orderLineNo"
        const val PRODUCT_ID = "productId"
        const val DESCRIPTION = "description"
        const val ACCOUNT_ID = "accountId"
        const val QUANTITY = "quantity"
        const val UNIT_PRICE = "unitPrice"
        const val REASON = "reason"
        const val CURRENCY_GTQ = "GTQ"
        const val MAX_Q = 50
        const val MAX_DTE = 20
        const val MAX_NOTES = 500
        const val MAX_REASON = 500
        const val MAX_DESCRIPTION = 200
        const val MAX_KIND = 30
        const val MAX_LINES = 50
        const val MAX_QUANTITY = 1_000_000_000L
        const val MAX_UNIT_PRICE = 1_000_000_000_000L
        const val MAX_AMOUNT = 1_000_000_000_000L
        val DTE = Regex("^[A-Za-z0-9-]+$")
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
