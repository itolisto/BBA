package com.bbacore.purchasing.pay

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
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
    private val parser: SupplierInvoiceParser,
    private val payables: PayablesService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-PAY-001: offset paging, default `-invoiceDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("invoiceDate", "number", "total", "dueDate"),
            defaultSort = listOf(SortKey("invoiceDate", descending = true)),
            filters = setOf(SUPPLIER_ID, STATUS, FROM, TO, PURCHASE_ORDER_ID, Q, OPEN, SUPPORT_PENDING, ISR_DATE),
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
    @Parameter(
        name = SUPPORT_PENDING,
        `in` = ParameterIn.QUERY,
        description = "`true`: the live NOFEL invoices whose support waits for its review (BR-PAY-041); `false`: the others",
        schema = Schema(type = "boolean"),
    )
    @Parameter(
        name = ISR_DATE,
        `in` = ParameterIn.QUERY,
        description = "The date `isr.suggested` is read at (BR-TAX-009); default today in Guatemala",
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
        description = "`invoiceDate`, `number`, `total`, `dueDate`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<SupplierInvoiceResponse> {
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
        val supportPending =
            single(list, SUPPORT_PENDING)?.let {
                when (it) {
                    "true" -> true
                    "false" -> false
                    else -> throw invalid(SUPPORT_PENDING)
                }
            }
        return invoices.list(
            list,
            InvoiceFilter(supplier, statuses, from, to, order, q, open, supportPending, date(list, ISR_DATE)),
            session,
        )
    }

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getSupplierInvoice", summary = "UC-PAY-002: See a supplier invoice")
    @Parameter(
        name = ISR_DATE,
        `in` = ParameterIn.QUERY,
        description = "The date `isr.suggested` is read at (BR-TAX-009); default today in Guatemala",
        schema = Schema(type = "string", format = "date"),
    )
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
        @Parameter(hidden = true) request: HttpServletRequest,
    ): ResponseEntity<SupplierInvoiceResponse> {
        val isrDate =
            request.getParameter(ISR_DATE)?.let {
                if (!DATE_FORMAT.matches(it)) throw invalid(ISR_DATE)
                runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(ISR_DATE)
            }
        return answer(invoices.get(uuid(id), session, isrDate))
    }

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_POST)
    @PostMapping(PATH)
    @Operation(
        operationId = "recordSupplierInvoice",
        summary = "UC-PAY-003: Record a supplier invoice, which posts its entry and brings its stock in, or waits when it differs",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The recorded invoice, with its lines: CONTABILIZADA, or PENDIENTE_AUTORIZACION with its differences",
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
        val command = parser.parse(body)
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                // The same service method as purchasing.api.SupplierInvoices.record (UC-INT-004), then the invoice's answer.
                val created = invoices.get(invoices.record(command, session).id, session)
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

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_APPROVE)
    @PostMapping("$PATH/{id}/authorize")
    @Operation(
        operationId = "authorizeSupplierInvoice",
        summary = "UC-PAY-012: Authorise a waiting supplier invoice's differences, which posts it and brings its stock in",
    )
    fun authorize(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierInvoiceResponse> {
        val invoiceId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(invoices.authorize(invoiceId, version, session))
    }

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_POST)
    @PostMapping("$PATH/{id}/compare")
    @Operation(
        operationId = "compareSupplierInvoice",
        summary = "UC-PAY-014: Compare a rejected supplier invoice with its order again: it posts, or waits in a new round",
    )
    fun compare(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<SupplierInvoiceResponse> {
        val invoiceId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(invoices.compareAgain(invoiceId, version, session))
    }

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_APPROVE)
    @PostMapping("$PATH/{id}/reject-difference")
    @Operation(
        operationId = "rejectSupplierInvoiceDifference",
        summary = "UC-PAY-013: Reject a waiting supplier invoice's differences; it waits for its order's revision",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = InvoiceReasonRequest::class))])
    fun rejectDifference(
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
        return answer(invoices.rejectDifference(invoiceId, version, checkNotNull(reason), session))
    }

    @RequiresPermission(PurPermissions.SUPPLIER_INVOICE_POST)
    @PostMapping("$PATH/{id}/discard")
    @Operation(
        operationId = "discardSupplierInvoice",
        summary = "UC-PAY-015: Discard a waiting supplier invoice; it keeps its number, frees its DTE and posts nothing",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = InvoiceReasonRequest::class))])
    fun discard(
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
        return answer(invoices.discard(invoiceId, version, checkNotNull(reason), session))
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
        const val PATH = "/api/v1/supplier-invoices"
        const val SUPPLIER_ID = "supplierId"
        const val STATUS = "status"
        const val FROM = "from"
        const val TO = "to"
        const val PURCHASE_ORDER_ID = "purchaseOrderId"
        const val Q = "q"
        const val OPEN = "open"
        const val ISR_DATE = "isrDate"
        const val SUPPORT_PENDING = "supportPending"
        const val AS_OF = "asOf"
        const val REASON = "reason"
        const val MAX_Q = 50
        const val MAX_REASON = 500
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
