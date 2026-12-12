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
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-PAY-049, UC-PAY-065..067: the vouchers of a petty-cash fund (BR-PAY-048, slice 14c-3). */
@RestController
@Tag(name = "PAY")
internal class PettyCashVoucherController(
    private val vouchers: PettyCashVoucherService,
    private val idempotency: Idempotency,
) {
    // UC-PAY-049: offset paging, default `-voucherDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("voucherDate", "amount"),
            defaultSort = listOf(SortKey("voucherDate", descending = true)),
            filters = setOf(FUND_ID, STATUS, Q),
        )

    @RequiresPermission(PayPermissions.PETTY_CASH_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listPettyCashVouchers", summary = "UC-PAY-049: List the vouchers of the petty-cash funds")
    @Parameter(name = FUND_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        array = ArraySchema(schema = Schema(implementation = PettyCashVoucherStatus::class)),
    )
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the document reference or the description, any case",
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
        description = "`voucherDate`, `amount`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<PettyCashVoucherResponse> {
        val list = listSpec.parse(request.parameterMap)
        val fund = single(list, FUND_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(FUND_ID) }
        val statuses =
            list.filter(STATUS).map { value -> PettyCashVoucherStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        return vouchers.list(list, PettyCashVoucherFilter(fund, statuses, q))
    }

    @RequiresPermission(PayPermissions.PETTY_CASH_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getPettyCashVoucher", summary = "UC-PAY-067: See a petty-cash voucher")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<PettyCashVoucherResponse> = answer(vouchers.get(uuid(id)))

    @RequiresPermission(PayPermissions.PETTY_CASH_OPERATE)
    @PostMapping(PATH)
    @Operation(
        operationId = "createPettyCashVoucher",
        summary = "UC-PAY-065: Record a voucher of a petty-cash fund, by its custodian",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The voucher, open",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = PettyCashVoucherResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PettyCashVoucherRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        val answer =
            idempotency.run(key, "POST", PATH, body, session.userId) {
                val created = vouchers.record(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }
        return answer.toResponseEntity()
    }

    @RequiresPermission(PayPermissions.PETTY_CASH_OPERATE)
    @PostMapping("$PATH/{id}/discard")
    @Operation(
        operationId = "discardPettyCashVoucher",
        summary = "UC-PAY-066: Discard an open voucher of a petty-cash fund, by its custodian",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PettyCashVoucherDiscardRequest::class))])
    fun discard(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PettyCashVoucherResponse> {
        val voucherId = uuid(id)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_TEXT, trim = true)
        fields.validate()
        val version = IfMatch.parse(ifMatch)
        return answer(vouchers.discard(voucherId, version, checkNotNull(reason), session))
    }

    /** UC-PAY-065 E1: every fault of the body in one answer. */
    private fun parse(body: JsonNode?): PettyCashVoucherCommand {
        val fields =
            JsonBody.of(
                body,
                FUND_ID,
                VOUCHER_DATE,
                DESCRIPTION,
                DOCUMENT_KIND,
                DOCUMENT_REF,
                ISSUER_NIT,
                ISSUER_NAME,
                ACCOUNT_ID,
                BRANCH_ID,
                COST_CENTER_ID,
                BUSINESS_LINE_ID,
                PROJECT_ID,
                AMOUNT,
            )
        val fund = fields.uuid(FUND_ID)
        val date = fields.date(VOUCHER_DATE)
        val description = fields.string(DESCRIPTION, required = true, maxLength = MAX_DESCRIPTION, trim = true, singleLine = true)
        val kind =
            fields.string(DOCUMENT_KIND, required = true, maxLength = 20)?.let { value ->
                PettyCashDocumentKind.entries.firstOrNull { it.name == value }
                    ?: null.also {
                        throw ApiException(
                            GenericErrorCode.VALIDATION_FAILED,
                            fieldErrors =
                                listOf(
                                    com.bbacore.platform.api.error.FieldError(
                                        DOCUMENT_KIND,
                                        com.bbacore.platform.api.error.FieldErrorCode.NOT_ALLOWED_VALUE,
                                        mapOf("allowed" to PettyCashDocumentKind.entries.map { k -> k.name }),
                                    ),
                                ),
                        )
                    }
            }
        val ref = fields.string(DOCUMENT_REF, required = true, maxLength = MAX_DOCUMENT_REF, trim = true, singleLine = true)
        val nit = fields.string(ISSUER_NIT, required = false, maxLength = MAX_NIT, trim = true, singleLine = true)
        val issuer = fields.string(ISSUER_NAME, required = false, maxLength = MAX_ISSUER, trim = true, singleLine = true)
        val account = fields.uuid(ACCOUNT_ID)
        val branch = fields.uuid(BRANCH_ID)
        val costCenter = fields.optionalUuid(COST_CENTER_ID)
        val businessLine = fields.optionalUuid(BUSINESS_LINE_ID)
        val project = fields.optionalUuid(PROJECT_ID)
        val amount = fields.integer(AMOUNT, 1, MAX_AMOUNT)
        fields.validate()
        return PettyCashVoucherCommand(
            fundId = checkNotNull(fund),
            voucherDate = checkNotNull(date),
            description = checkNotNull(description),
            documentKind = checkNotNull(kind),
            documentRef = checkNotNull(ref),
            issuerNit = nit,
            issuerName = issuer,
            accountId = checkNotNull(account),
            branchId = checkNotNull(branch),
            costCenterId = costCenter,
            businessLineId = businessLine,
            projectId = project,
            amount = checkNotNull(amount),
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

    private fun answer(voucher: PettyCashVoucherResponse): ResponseEntity<PettyCashVoucherResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(voucher.version)).body(voucher)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/petty-cash-vouchers"
        const val FUND_ID = "fundId"
        const val STATUS = "status"
        const val Q = "q"
        const val VOUCHER_DATE = "voucherDate"
        const val DESCRIPTION = "description"
        const val DOCUMENT_KIND = "documentKind"
        const val DOCUMENT_REF = "documentRef"
        const val ISSUER_NIT = "issuerNit"
        const val ISSUER_NAME = "issuerName"
        const val ACCOUNT_ID = "accountId"
        const val BRANCH_ID = "branchId"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val PROJECT_ID = "projectId"
        const val AMOUNT = "amount"
        const val REASON = "reason"
        const val MAX_Q = 50
        const val MAX_TEXT = 500
        const val MAX_DESCRIPTION = 200
        const val MAX_DOCUMENT_REF = 60
        const val MAX_NIT = 20
        const val MAX_ISSUER = 120
        const val MAX_AMOUNT = 1_000_000_000_000L
    }
}
