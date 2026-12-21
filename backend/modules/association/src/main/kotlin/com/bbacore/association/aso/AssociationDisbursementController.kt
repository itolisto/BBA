package com.bbacore.association.aso

import com.bbacore.association.loan.LoanProduct
import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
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
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-ASO-052 (the orders waiting), UC-ASO-056 (an order's print data), UC-ASO-053 (record the disbursement) and UC-ASO-054 (void it)
 * (BR-ASO-021). Each route holds its own code; the account number is whole only for a holder of `association_member.bank_read`.
 */
@RestController
@RequestMapping("/api/v1/association")
@Tag(name = "ASO")
internal class AssociationDisbursementController(
    private val orders: AssociationDisbursementOrderService,
    private val disbursements: AssociationDisbursementService,
    private val idempotency: Idempotency,
) {
    private val listSpec =
        ListSpec(
            sortable = setOf("releasedAt", "orderNumber", "amount", "disbursedOn", "memberName"),
            defaultSort = listOf(SortKey("releasedAt", true)),
            filters = setOf(MEMBER_ID, PRODUCT),
        )

    @RequiresPermission(AsoPermissions.DISBURSEMENT_READ)
    @GetMapping("/disbursement-orders")
    @Operation(operationId = "listAssociationDisbursementOrders", summary = "UC-ASO-052: \"Desembolso de préstamos\": the orders waiting")
    @Parameter(name = MEMBER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = PRODUCT,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(allowableValues = ["FINANCIAMIENTO", "EXTRAFINANCIAMIENTO", "BONO14", "AGUINALDO"])),
    )
    @Parameter(
        name = "page",
        `in` = ParameterIn.QUERY,
        description = "1-based",
        schema = Schema(type = "integer", minimum = "1", defaultValue = "1"),
    )
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`releasedAt`, `orderNumber`, `amount`, `disbursedOn`, `memberName`, with `-` for descending; default `-releasedAt`",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): DisbursementOrderListResponse {
        val list = listSpec.parse(request.parameterMap)
        val members = list.filter(MEMBER_ID)
        if (members.size > 1) throw AsoHttp.invalid(MEMBER_ID)
        val member = members.singleOrNull()?.let { JsonBody.parseUuid(it) ?: throw AsoHttp.invalid(MEMBER_ID) }
        val products = list.filter(PRODUCT)
        if (products.any { value -> LoanProduct.entries.none { it.name == value } }) throw AsoHttp.invalid(PRODUCT)
        return orders.list(list, OrderFilter(member, products.distinct()), session)
    }

    @RequiresPermission(AsoPermissions.DISBURSEMENT_READ)
    @GetMapping("/disbursement-orders/{loanId}/document")
    @Operation(
        operationId = "getAssociationDisbursementOrderDocument",
        summary = "UC-ASO-056: The data of a disbursement order's printable document (JSON, never a PDF)",
    )
    fun document(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable loanId: String,
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): DisbursementDocumentResponse {
        request.parameterMap.keys
            .minOrNull()
            ?.let { throw AsoHttp.invalid(it) }
        return orders.document(AsoHttp.uuid(loanId), session)
    }

    @RequiresPermission(AsoPermissions.DISBURSEMENT_CREATE)
    @PostMapping("/disbursements")
    @Operation(
        operationId = "createAssociationDisbursement",
        summary = "UC-ASO-053: Record the disbursement of an authorised loan, post its EG; the loan goes VIGENTE",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The disbursement, numbered `DS-YYYY-NNNNNN`; its `ETag` is the `If-Match` of its void",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = DisbursementResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = DisbursementRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, LOAN_ID, METHOD, BANK_ACCOUNT_ID, REFERENCE, AMOUNT, DISBURSED_ON, RECEIVABLE_ACCOUNT_ID)
        val extra = mutableListOf<FieldError>()
        val loanId = fields.uuid(LOAN_ID)
        val method = fields.string(METHOD, required = true, maxLength = MAX_METHOD, trim = true, singleLine = true)
        if (method != null && method !in METHODS) {
            extra += FieldError(METHOD, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to METHODS))
        }
        val bankAccountId = fields.uuid(BANK_ACCOUNT_ID)
        val reference = fields.string(REFERENCE, required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true)
        if (reference != null && method in METHODS) extra += referenceErrors(method!!, reference)
        val amount = fields.integer(AMOUNT, min = 1, max = MAX_AMOUNT)
        val date = fields.date(DISBURSED_ON)
        val receivable = fields.optionalUuid(RECEIVABLE_ACCOUNT_ID)
        AsoHttp.refuse(fields, extra)
        val command =
            DisbursementCommand(
                checkNotNull(loanId),
                checkNotNull(method),
                checkNotNull(bankAccountId),
                checkNotNull(reference),
                checkNotNull(amount),
                checkNotNull(date),
                receivable,
            )
        return idempotency
            .run(key, "POST", "$BASE/disbursements", body, session.userId) {
                val disbursement = disbursements.create(command, session)
                Created(
                    201,
                    mapOf(
                        HttpHeaders.LOCATION to "$BASE/loans/${disbursement.loanId}",
                        HttpHeaders.ETAG to IfMatch.etag(disbursement.version),
                    ),
                    disbursement,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(AsoPermissions.DISBURSEMENT_VOID)
    @PostMapping("/disbursements/{id}/void")
    @Operation(
        operationId = "voidAssociationDisbursement",
        summary = "UC-ASO-054: Void a disbursement; its EG is reversed, the loan returns to AUTORIZADO",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = DisbursementVoidRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = AsoHttp.IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<DisbursementResponse> {
        val disbursementId = AsoHttp.uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true)
        AsoHttp.refuse(fields, emptyList())
        val voided = disbursements.void(disbursementId, version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(voided.version)).body(voided)
    }

    /** BR-PAY-016: a cheque's number is 1 to 20 digits; BR-ASO-021: a transfer's reference is 3 to 40 characters. */
    private fun referenceErrors(
        method: String,
        reference: String,
    ): List<FieldError> =
        if (method == CHEQUE) {
            when {
                reference.length > MAX_CHEQUE -> listOf(FieldError(REFERENCE, FieldErrorCode.TOO_LONG, mapOf("max" to MAX_CHEQUE)))
                !reference.all { it in '0'..'9' } -> listOf(FieldError(REFERENCE, FieldErrorCode.INVALID_FORMAT))
                else -> emptyList()
            }
        } else if (reference.length < MIN_TRANSFER) {
            listOf(FieldError(REFERENCE, FieldErrorCode.TOO_SHORT, mapOf("min" to MIN_TRANSFER)))
        } else {
            emptyList()
        }

    private companion object {
        const val BASE = "/api/v1/association"
        const val MEMBER_ID = "memberId"
        const val PRODUCT = "product"
        const val LOAN_ID = "loanId"
        const val METHOD = "method"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val REFERENCE = "reference"
        const val AMOUNT = "amount"
        const val DISBURSED_ON = "disbursedOn"
        const val RECEIVABLE_ACCOUNT_ID = "receivableAccountId"
        const val REASON = "reason"
        const val CHEQUE = "CHEQUE"
        val METHODS = listOf("CHEQUE", "ACH", "ELECTRONICO")
        const val MAX_METHOD = 20
        const val MAX_REFERENCE = 40
        const val MAX_CHEQUE = 20
        const val MIN_TRANSFER = 3
        const val MAX_REASON = 200
        const val MAX_AMOUNT = 1_000_000_000_000L
    }
}
