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

/** UC-SAL-060..067: the refunds to customers of what is owed on their credit sales (BR-SAL-051). */
@RestController
@Tag(name = "SAL")
internal class CustomerRefundController(
    private val refunds: CustomerRefundService,
    private val idempotency: Idempotency,
) {
    // UC-SAL-060: offset paging, default `-refundDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("refundDate", "number", "amount"),
            defaultSort = listOf(SortKey("refundDate", descending = true)),
            filters = setOf(STATUS, CUSTOMER_ID, SALE_ID, FROM, TO, Q),
        )

    // UC-SAL-062: offset paging, default `saleDate` (the oldest first, then number and id).
    private val payableSpec =
        ListSpec(
            sortable = setOf("saleDate", "number", "owed"),
            defaultSort = listOf(SortKey("saleDate", descending = false)),
            filters = setOf(CUSTOMER_ID, SALE_ID, Q),
        )

    @RequiresPermission(SalPermissions.CUSTOMER_REFUND_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listCustomerRefunds", summary = "UC-SAL-060: List the refunds to customers")
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = CustomerRefundStatus::class)))
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = SALE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Refund date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Refund date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the RCL number or of the reference, any case",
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
        description = "`refundDate`, `number`, `amount`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<CustomerRefundResponse> {
        val list = listSpec.parse(request.parameterMap)
        val statuses =
            list.filter(STATUS).map { value -> CustomerRefundStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        return refunds.list(
            list,
            CustomerRefundFilter(statuses, id(list, CUSTOMER_ID), id(list, SALE_ID), from, to, text(list)),
            session,
        )
    }

    @RequiresPermission(SalPermissions.CUSTOMER_REFUND_READ)
    @GetMapping(PAYABLES)
    @Operation(
        operationId = "listCustomerRefundPayables",
        summary = "UC-SAL-062: List the credit sales on which something is owed to the customer",
    )
    @Parameter(name = CUSTOMER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = SALE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the sale's number, any case",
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
        description = "`saleDate`, `number`, `owed`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun payables(request: HttpServletRequest): ListResponse<RefundPayableResponse> {
        val list = payableSpec.parse(request.parameterMap)
        return refunds.payables(list, RefundPayableFilter(id(list, CUSTOMER_ID), id(list, SALE_ID), text(list)))
    }

    @RequiresPermission(SalPermissions.CUSTOMER_REFUND_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getCustomerRefund", summary = "UC-SAL-061: See a refund to a customer")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerRefundResponse> = answer(refunds.get(uuid(id), session))

    @RequiresPermission(SalPermissions.CUSTOMER_REFUND_PREPARE)
    @PostMapping(PATH)
    @Operation(
        operationId = "prepareCustomerRefund",
        summary = "UC-SAL-063: Prepare a refund to a customer for another person to approve",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The prepared refund",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = CustomerRefundResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CustomerRefundRequest::class))])
    fun prepare(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        val answer =
            idempotency.run(key, "POST", PATH, body, session.userId) {
                val created = refunds.prepare(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }
        return answer.toResponseEntity()
    }

    @RequiresPermission(SalPermissions.CUSTOMER_REFUND_APPROVE)
    @PostMapping("$PATH/{id}/approve")
    @Operation(operationId = "approveCustomerRefund", summary = "UC-SAL-064: Approve a refund to a customer, which posts its entry")
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerRefundResponse> {
        val refundId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(refunds.approve(refundId, version, session))
    }

    @RequiresPermission(SalPermissions.CUSTOMER_REFUND_APPROVE)
    @PostMapping("$PATH/{id}/reject")
    @Operation(operationId = "rejectCustomerRefund", summary = "UC-SAL-065: Reject a pending refund with a reason")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = RefundReasonRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerRefundResponse> {
        val refundId = uuid(id)
        val reason = reason(body)
        val version = IfMatch.parse(ifMatch)
        return answer(refunds.reject(refundId, version, reason, session))
    }

    @RequiresPermission(SalPermissions.CUSTOMER_REFUND_PREPARE)
    @PostMapping("$PATH/{id}/withdraw")
    @Operation(operationId = "withdrawCustomerRefund", summary = "UC-SAL-066: Withdraw one's own pending refund")
    fun withdraw(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerRefundResponse> {
        val refundId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(refunds.withdraw(refundId, version, session))
    }

    @RequiresPermission(SalPermissions.CUSTOMER_REFUND_VOID)
    @PostMapping("$PATH/{id}/void")
    @Operation(operationId = "voidCustomerRefund", summary = "UC-SAL-067: Void a posted refund, which reverses its entry")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = RefundReasonRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CustomerRefundResponse> {
        val refundId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val reason = reason(body)
        return answer(refunds.void(refundId, version, reason, session))
    }

    /** UC-SAL-065 E2, UC-SAL-067 E2: a reason of 1 to 500 characters, nothing else. */
    private fun reason(body: JsonNode?): String {
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        fields.validate()
        return checkNotNull(reason)
    }

    /** UC-SAL-063 E2: every fault of the body in one answer. A cheque's number is digits; a transfer's reference as a receipt's. */
    private fun parse(body: JsonNode?): CustomerRefundCommand {
        val extra = mutableListOf<FieldError>()
        val fields = JsonBody.of(body, SALE_ID, AMOUNT, REFUND_DATE, METHOD, BANK_ACCOUNT_ID, REFERENCE)
        val sale = fields.uuid(SALE_ID)
        val amount = fields.integer(AMOUNT, 1, MAX_AMOUNT)
        val date =
            fields.date(REFUND_DATE)?.also {
                if (it.isBefore(MIN_DATE)) {
                    extra +=
                        FieldError(REFUND_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to MIN_DATE.toString()))
                }
            }
        val methodNode = body?.get(METHOD)?.takeUnless { it.isNull }
        val method =
            methodNode?.takeIf { it.isString }?.let { node ->
                CustomerRefundMethod.entries.firstOrNull {
                    it.name ==
                        node.stringValue()
                }
            }
        if (method == null) {
            extra += FieldError(METHOD, if (methodNode == null) FieldErrorCode.REQUIRED else FieldErrorCode.NOT_ALLOWED_VALUE)
        }
        val bank = fields.uuid(BANK_ACCOUNT_ID)
        val reference = fields.string(REFERENCE, required = true, maxLength = MAX_REFERENCE, trim = true)
        val format = if (method == CustomerRefundMethod.CHEQUE) CHEQUE_FORMAT else REFERENCE_FORMAT
        if (method != null && !reference.isNullOrEmpty() && !format.matches(reference)) {
            extra += FieldError(REFERENCE, FieldErrorCode.INVALID_FORMAT)
        }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return CustomerRefundCommand(
            saleId = checkNotNull(sale),
            amount = checkNotNull(amount),
            refundDate = checkNotNull(date),
            method = checkNotNull(method),
            bankAccountId = checkNotNull(bank),
            reference = checkNotNull(reference),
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

    private fun id(
        list: ListRequest,
        name: String,
    ): UUID? = single(list, name)?.let { JsonBody.parseUuid(it) ?: throw invalid(name) }

    private fun text(list: ListRequest): String? =
        single(list, Q)?.let {
            if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
            it.trim().ifEmpty { null }
        }

    private fun date(
        list: ListRequest,
        name: String,
    ): LocalDate? =
        single(list, name)?.let {
            if (!DATE_FORMAT.matches(it)) throw invalid(name)
            runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(name)
        }

    private fun answer(refund: CustomerRefundResponse): ResponseEntity<CustomerRefundResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(refund.version)).body(refund)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        val MIN_DATE: LocalDate = LocalDate.of(2026, 1, 1)
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        val CHEQUE_FORMAT = Regex("^[0-9]{1,20}$")
        val REFERENCE_FORMAT = Regex("^[A-Za-z0-9/ -]+$")
        const val PATH = "/api/v1/customer-refunds"
        const val PAYABLES = "/api/v1/customer-refund-payables"
        const val STATUS = "status"
        const val CUSTOMER_ID = "customerId"
        const val SALE_ID = "saleId"
        const val FROM = "from"
        const val TO = "to"
        const val Q = "q"
        const val AMOUNT = "amount"
        const val REFUND_DATE = "refundDate"
        const val METHOD = "method"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val REFERENCE = "reference"
        const val REASON = "reason"
        const val MAX_Q = 50
        const val MAX_REASON = 500
        const val MAX_REFERENCE = 40
        const val MAX_AMOUNT = 1_000_000_000_000L
    }
}
