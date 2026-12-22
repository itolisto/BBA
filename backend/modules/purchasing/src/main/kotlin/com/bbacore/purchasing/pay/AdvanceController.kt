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

/** UC-PAY-027..029, UC-PAY-040: the advances to suppliers and imports (BR-PAY-045, slice 14c-1). */
@RestController
@Tag(name = "PAY")
internal class AdvanceController(
    private val advances: AdvanceService,
    private val idempotency: Idempotency,
    private val clock: Clock,
) {
    // UC-PAY-027: offset paging, default `-advanceDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("advanceDate", "number", "amount"),
            defaultSort = listOf(SortKey("advanceDate", descending = true)),
            filters = setOf(SUPPLIER_ID, KIND, STATUS, BRANCH_ID, PURCHASE_ORDER_ID, OPEN, FROM, TO, Q),
        )

    @RequiresPermission(PayPermissions.ADVANCE_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listAdvances", summary = "UC-PAY-027: List the advances to suppliers and imports")
    @Parameter(name = SUPPLIER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = KIND, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = AdvanceKind::class)))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = AdvanceStatus::class)))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = PURCHASE_ORDER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = OPEN,
        `in` = ParameterIn.QUERY,
        description = "`true`: paid with an open balance (what an invoice may apply); `false`: the others",
        schema = Schema(type = "boolean"),
    )
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Advance date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Advance date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the ANT or AEM number or of the purpose, any case",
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
        description = "`advanceDate`, `number`, `amount`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<AdvanceResponse> {
        val list = listSpec.parse(request.parameterMap)
        val supplier = single(list, SUPPLIER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(SUPPLIER_ID) }
        val kinds = list.filter(KIND).map { value -> AdvanceKind.entries.firstOrNull { it.name == value } ?: throw invalid(KIND) }
        val statuses = list.filter(STATUS).map { value -> AdvanceStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val branch = single(list, BRANCH_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BRANCH_ID) }
        val order = single(list, PURCHASE_ORDER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(PURCHASE_ORDER_ID) }
        val open =
            single(list, OPEN)?.let {
                when (it) {
                    "true" -> true
                    "false" -> false
                    else -> throw invalid(OPEN)
                }
            }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        return advances.list(list, AdvanceFilter(supplier, kinds, statuses, branch, order, open, from, to, q))
    }

    @RequiresPermission(PayPermissions.ADVANCE_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getAdvance", summary = "UC-PAY-028: See an advance with its payments and open balance")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<AdvanceResponse> = answer(advances.get(uuid(id)))

    @RequiresPermission(PayPermissions.ADVANCE_CREATE)
    @PostMapping(PATH)
    @Operation(
        operationId = "createAdvance",
        summary = "UC-PAY-029: Record an advance to a supplier or an import, to be paid by a supplier payment",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The recorded advance, PENDIENTE_PAGO",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = AdvanceResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AdvanceRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        val answer =
            idempotency.run(key, "POST", PATH, body, session.userId) {
                val created = advances.create(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }
        return answer.toResponseEntity()
    }

    @RequiresPermission(PayPermissions.ADVANCE_CANCEL)
    @PostMapping("$PATH/{id}/cancel")
    @Operation(operationId = "cancelAdvance", summary = "UC-PAY-040: Cancel an advance not yet paid, with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AdvanceCancelRequest::class))])
    fun cancel(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AdvanceResponse> {
        val advanceId = uuid(id)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_TEXT, trim = true)
        fields.validate()
        val version = IfMatch.parse(ifMatch)
        return answer(advances.cancel(advanceId, version, checkNotNull(reason), session))
    }

    /**
     * UC-PAY-029 E2: every fault of the body in one answer. The kind is `PROVEEDOR` or `IMPORTACION` (an employee's advance is
     * 14c-2's); the currency GTQ (USD waits for slice 16b); an order only on a `PROVEEDOR` advance; the date not after today.
     */
    private fun parse(body: JsonNode?): AdvanceCommand {
        val fields = JsonBody.of(body, KIND, SUPPLIER_ID, BRANCH_ID, ADVANCE_DATE, CURRENCY, AMOUNT, PURPOSE, PURCHASE_ORDER_ID)
        val extra = mutableListOf<FieldError>()
        val today = BusinessDate.today(clock)
        val kind =
            fields.string(KIND, required = true, maxLength = MAX_KIND)?.let { value ->
                RECORDABLE.firstOrNull { it.name == value }
                    ?: null.also {
                        extra +=
                            FieldError(KIND, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to RECORDABLE.map { k -> k.name }))
                    }
            }
        val supplier = fields.uuid(SUPPLIER_ID)
        val branch = fields.uuid(BRANCH_ID)
        val date =
            fields.date(ADVANCE_DATE)?.also {
                if (it.isAfter(today)) extra += FieldError(ADVANCE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
                if (it.isBefore(MIN_DATE)) {
                    extra +=
                        FieldError(ADVANCE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_DATE.toString()))
                }
            }
        body?.get(CURRENCY)?.takeUnless { it.isNull }?.let {
            if (!it.isString || it.stringValue() != CURRENCY_GTQ) {
                extra += FieldError(CURRENCY, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(CURRENCY_GTQ)))
            }
        }
        val amount = fields.integer(AMOUNT, 1, MAX_AMOUNT)
        val purpose = fields.string(PURPOSE, required = true, maxLength = MAX_TEXT, trim = true, singleLine = true)
        val order = fields.optionalUuid(PURCHASE_ORDER_ID)
        if (order != null && kind != null && kind != AdvanceKind.PROVEEDOR) {
            extra += FieldError(PURCHASE_ORDER_ID, FieldErrorCode.NOT_ALLOWED_VALUE)
        }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return AdvanceCommand(
            kind = checkNotNull(kind),
            supplierId = checkNotNull(supplier),
            branchId = checkNotNull(branch),
            advanceDate = checkNotNull(date),
            amount = checkNotNull(amount),
            purpose = checkNotNull(purpose),
            purchaseOrderId = order,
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

    private fun answer(advance: AdvanceResponse): ResponseEntity<AdvanceResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(advance.version)).body(advance)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        /** BR-PAY-045: the first date of the company's advances, as the payments'. */
        val MIN_DATE: LocalDate = LocalDate.of(2026, 1, 1)

        /** What 14c-1 records; `EMPLEADO` is slice 14c-2's. */
        val RECORDABLE = listOf(AdvanceKind.PROVEEDOR, AdvanceKind.IMPORTACION)
        const val PATH = "/api/v1/advances"
        const val SUPPLIER_ID = "supplierId"
        const val KIND = "kind"
        const val STATUS = "status"
        const val BRANCH_ID = "branchId"
        const val PURCHASE_ORDER_ID = "purchaseOrderId"
        const val OPEN = "open"
        const val FROM = "from"
        const val TO = "to"
        const val Q = "q"
        const val ADVANCE_DATE = "advanceDate"
        const val CURRENCY = "currency"
        const val CURRENCY_GTQ = "GTQ"
        const val AMOUNT = "amount"
        const val PURPOSE = "purpose"
        const val REASON = "reason"
        const val MAX_Q = 50
        const val MAX_KIND = 20
        const val MAX_TEXT = 500
        const val MAX_AMOUNT = 1_000_000_000_000L
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
