package com.bbacore.inventory.inv

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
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
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-INV-008..011: transfers between branches. */
@RestController
@RequestMapping("/api/v1/stock-transfers")
@Tag(name = "INV")
internal class TransferController(
    private val transfers: TransferService,
    private val idempotency: Idempotency,
) {
    // UC-INV-008: offset paging, filters q and status (repeatable), sortable by number (default, descending) and requestedOn.
    private val listSpec =
        ListSpec(
            sortable = setOf("number", "requestedOn"),
            defaultSort = listOf(SortKey("number", descending = true)),
            filters = setOf(Q, STATUS),
        )

    @RequiresPermission(InvPermissions.STOCK_TRANSFER_READ)
    @GetMapping
    @Operation(operationId = "listStockTransfers", summary = "UC-INV-008: List stock transfers")
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Number, product code or name",
        schema = Schema(type = "string", maxLength = 50),
    )
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(implementation = TransferStatus::class)),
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
        description = "`number`, `requestedOn`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<TransferResponse> {
        val list = listSpec.parse(request.parameterMap)
        val q = list.filter(Q)
        if (q.size > 1) throw invalid(Q)
        val text =
            q.singleOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.also {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
            }
        val statuses = list.filter(STATUS).map { value -> TransferStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        return transfers.list(list, TransferFilter(text, statuses.toSet()), session)
    }

    @RequiresPermission(InvPermissions.STOCK_TRANSFER_CREATE)
    @PostMapping
    @Operation(
        operationId = "createStockTransfer",
        summary = "UC-INV-009: Request a stock transfer",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new transfer, waiting for authorisation",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = TransferResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = TransferRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val request = parse(body)
        return idempotency
            .run(key, "POST", "/api/v1/stock-transfers", body, session.userId) {
                val created = transfers.create(request, session)
                Created(
                    201,
                    mapOf(
                        HttpHeaders.LOCATION to "/api/v1/stock-transfers/${created.id}",
                        HttpHeaders.ETAG to IfMatch.etag(created.version),
                    ),
                    created,
                )
            }.toResponseEntity()
    }

    /** UC-INV-009 E2: every fault of the body in one answer (BR-INV-043): 1 to 100 lines, a product once. */
    private fun parse(body: JsonNode?): TransferRequest {
        val fields = JsonBody.of(body, ORIGIN, DESTINATION, LINES)
        val extra = mutableListOf<FieldError>()
        val origin = fields.uuid(ORIGIN)
        val destination = fields.uuid(DESTINATION)
        val raw = body?.get(LINES)
        val lines =
            if (raw != null && raw.isArray && raw.size() > MAX_LINES) {
                extra += linesOutOfRange()
                null
            } else {
                fields.objects(LINES, MAX_LINES, PRODUCT, QUANTITY)?.also { if (it.isEmpty()) extra += linesOutOfRange() }
            }
        val seen = mutableSetOf<UUID>()
        val parsed =
            lines?.mapIndexed { index, line ->
                val product = line.uuid(PRODUCT)
                val quantity = line.integer(QUANTITY, 1, MAX_QUANTITY)
                if (product != null && !seen.add(product)) extra += FieldError("$LINES[$index].$PRODUCT", FieldErrorCode.NOT_UNIQUE)
                if (product != null && quantity != null) TransferLineRequest(product, quantity) else null
            }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return TransferRequest(checkNotNull(origin), checkNotNull(destination), checkNotNull(parsed).map { checkNotNull(it) })
    }

    private fun linesOutOfRange() = FieldError(LINES, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to MAX_LINES))

    @RequiresPermission(InvPermissions.STOCK_TRANSFER_READ)
    @GetMapping("/{id}")
    @Operation(
        operationId = "getStockTransfer",
        summary = "UC-INV-044: Get a stock transfer with its lines",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The transfer, its lines and its round",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = TransferDetailResponse::class))],
            ),
        ],
    )
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<TransferDetailResponse> {
        request.parameterMap.keys
            .sorted()
            .firstOrNull()
            ?.let { throw invalid(it) }
        val transfer = transfers.get(uuid(id), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(transfer.version)).body(transfer)
    }

    @RequiresPermission(InvPermissions.STOCK_TRANSFER_APPROVE)
    @PostMapping("/{id}/approve")
    @Operation(operationId = "approveStockTransfer", summary = "UC-INV-010: Authorise a stock transfer")
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<TransferResponse> {
        val transferId = uuid(id)
        return answer(transfers.approve(transferId, IfMatch.parse(ifMatch), session))
    }

    @RequiresPermission(InvPermissions.STOCK_TRANSFER_APPROVE)
    @PostMapping("/{id}/reject")
    @Operation(operationId = "rejectStockTransfer", summary = "UC-INV-011: Reject a stock transfer")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = TransferRejectRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<TransferResponse> {
        val transferId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        fields.validate() // E2
        return answer(transfers.reject(transferId, version, checkNotNull(reason), session))
    }

    private fun answer(transfer: TransferResponse): ResponseEntity<TransferResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(transfer.version)).body(transfer)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val Q = "q"
        const val STATUS = "status"
        const val ORIGIN = "originBranchId"
        const val DESTINATION = "destinationBranchId"
        const val PRODUCT = "productId"
        const val LINES = "lines"
        const val MAX_LINES = 100
        const val QUANTITY = "quantity"
        const val REASON = "reason"
        const val MAX_Q = 50
        const val MAX_REASON = 500
        const val MAX_QUANTITY = 999_999_999_999L
        const val IF_MATCH_TEXT = "The version the client read, quoted: `\"3\"`"
    }
}
