package com.bbacore.assets.ast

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

/** UC-AST-011..015: an asset's movements (slice 19b). */
@RestController
@Tag(name = "AST")
internal class AssetMovementController(
    private val movements: AssetMovementService,
    private val reader: AssetMovementReader,
    private val idempotency: Idempotency,
) {
    // UC-AST-012: offset paging with a total; filters kind and status (repeatable), assetId, branchId (origin or destination), from and
    // to (the request's business date); sortable by requestedAt and code, the newest request first by default.
    private val listSpec =
        ListSpec(
            sortable = setOf(REQUESTED_AT, CODE),
            defaultSort = listOf(SortKey(REQUESTED_AT, descending = true)),
            filters = setOf(KIND, STATUS, ASSET_ID, BRANCH_ID, FROM, TO),
        )

    @RequiresPermission(AstPermissions.FIXED_ASSET_MOVE)
    @PostMapping(PATH)
    @Operation(
        operationId = "requestFixedAssetMovement",
        summary = "UC-AST-011: Request an asset's movement",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The movement, PENDIENTE",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = FixedAssetMovementResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = FixedAssetMovementRequest::class))])
    fun request(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val input = read(body)
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val movement = movements.request(input, session)
                Created(CREATED, mapOf(HttpHeaders.ETAG to IfMatch.etag(movement.version)), movement)
            }.toResponseEntity()
    }

    @RequiresPermission(AstPermissions.FIXED_ASSET_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listFixedAssetMovements", summary = "UC-AST-012: List movements: the tray and the history")
    @Parameter(
        name = KIND,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(type = "string", allowableValues = ["TRASLADO", "BAJA", "VENTA"])),
    )
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array =
            ArraySchema(
                schema =
                    Schema(
                        type = "string",
                        allowableValues = ["PENDIENTE", "APROBADO", "RECHAZADO", "ANULADO", "APLICADO", "CANCELADO"],
                    ),
            ),
    )
    @Parameter(name = ASSET_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = BRANCH_ID,
        `in` = ParameterIn.QUERY,
        description = "The origin's or the destination's branch",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Requested on or after (business date)",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Requested on or before (business date)",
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
        description = "`requestedAt`, `code`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<FixedAssetMovementResponse> {
        val list = listSpec.parse(request.parameterMap)
        val kinds = list.filter(KIND).map { if (it in KINDS) it else throw invalid(KIND) }.toSet()
        val statuses = list.filter(STATUS).map { if (it in STATUSES) it else throw invalid(STATUS) }.toSet()
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && to.isBefore(from)) throw invalid(TO)
        return reader.list(
            list,
            MovementFilter(kinds, statuses, id(list, ASSET_ID), id(list, BRANCH_ID), from, to),
            session,
        )
    }

    @RequiresPermission(AstPermissions.FIXED_ASSET_MOVE)
    @PostMapping("$PATH/{id}/approve")
    @Operation(
        operationId = "approveFixedAssetMovement",
        summary = "UC-AST-013: Approve an asset's movement",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The movement, APROBADO",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = FixedAssetMovementResponse::class))],
            ),
        ],
    )
    fun approve(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<FixedAssetMovementResponse> {
        val movementId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val approved = movements.approve(movementId, version, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(approved.version)).body(approved)
    }

    @RequiresPermission(AstPermissions.FIXED_ASSET_MOVE)
    @PostMapping("$PATH/{id}/reject")
    @Operation(
        operationId = "rejectFixedAssetMovement",
        summary = "UC-AST-014: Reject an asset's movement",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The movement, RECHAZADO",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = FixedAssetMovementResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = FixedAssetMovementRejectRequest::class))])
    fun reject(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<FixedAssetMovementResponse> {
        val movementId = uuid(id)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = 500, trim = true)
        fields.validate()
        val version = IfMatch.parse(ifMatch)
        val rejected = movements.reject(movementId, version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(rejected.version)).body(rejected)
    }

    @RequiresPermission(AstPermissions.FIXED_ASSET_MOVE)
    @PostMapping("$PATH/{id}/cancel")
    @Operation(
        operationId = "cancelFixedAssetMovement",
        summary = "UC-AST-016: Cancel an approved sale authorisation nobody used",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The movement, CANCELADO; its asset free again",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = FixedAssetMovementResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = FixedAssetMovementCancelRequest::class))])
    fun cancel(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<FixedAssetMovementResponse> {
        val movementId = uuid(id)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = 500, trim = true)
        fields.validate()
        val version = IfMatch.parse(ifMatch)
        val cancelled = movements.cancel(movementId, version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(cancelled.version)).body(cancelled)
    }

    @RequiresPermission(AstPermissions.FIXED_ASSET_MOVE)
    @PostMapping("$PATH/{id}/void")
    @Operation(
        operationId = "voidFixedAssetMovement",
        summary = "UC-AST-015: Void an approved write-off",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The movement, ANULADO; its asset ACTIVO again",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = FixedAssetMovementResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = FixedAssetMovementVoidRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<FixedAssetMovementResponse> {
        val movementId = uuid(id)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = 500, trim = true)
        fields.validate()
        val version = IfMatch.parse(ifMatch)
        val voided = movements.void(movementId, version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(voided.version)).body(voided)
    }

    /**
     * UC-AST-011 E2: every fault of the body in one answer. A transfer takes its destination, a write-off its cause, its day and its
     * evidence reference, a sale authorisation (slice 19c) its lowest unit price; a field of another kind is `UNKNOWN_FIELD`.
     */
    private fun read(body: JsonNode?): MovementInput {
        val fields =
            JsonBody.of(
                body,
                ASSET_ID,
                KIND,
                REASON,
                TO_BRANCH_ID,
                TO_COST_CENTER_ID,
                TO_CUSTODIAN,
                CAUSE,
                OCCURRED_ON,
                EVIDENCE_REFERENCE,
                PRICE,
            )
        val extra = mutableListOf<FieldError>()
        val assetId = fields.uuid(ASSET_ID)
        val kind = fields.string(KIND, required = true, maxLength = 20)
        if (kind != null && kind !in KINDS) extra += FieldError(KIND, FieldErrorCode.NOT_ALLOWED_VALUE)
        val reason = fields.string(REASON, required = true, maxLength = 500, trim = true)
        val transfer = kind == TRASLADO
        val writeOff = kind == BAJA
        val sale = kind == VENTA
        val foreign =
            when {
                transfer -> WRITE_OFF_FIELDS + PRICE
                writeOff -> TRANSFER_FIELDS + PRICE
                sale -> TRANSFER_FIELDS + WRITE_OFF_FIELDS
                else -> emptyList()
            }
        foreign.filter(fields::has).forEach { extra += FieldError(it, FieldErrorCode.UNKNOWN_FIELD) }
        val toBranchId = if (transfer) fields.uuid(TO_BRANCH_ID) else null
        val toCostCenterId = if (transfer) fields.uuid(TO_COST_CENTER_ID) else null
        val toCustodian =
            if (transfer) fields.string(TO_CUSTODIAN, required = false, maxLength = 100, trim = true, singleLine = true) else null
        val cause = if (writeOff) fields.string(CAUSE, required = true, maxLength = 20) else null
        if (cause != null && cause !in CAUSES) extra += FieldError(CAUSE, FieldErrorCode.NOT_ALLOWED_VALUE)
        val occurredOn = if (writeOff) fields.date(OCCURRED_ON) else null
        // BR-AST-015: a theft or a loss names its evidence (a police report, a record).
        val evidence =
            if (writeOff) {
                fields.string(EVIDENCE_REFERENCE, required = cause in EVIDENCE_CAUSES, maxLength = 100, trim = true, singleLine = true)
            } else {
                null
            }
        // BR-AST-017: the lowest unit price the sale may ask, cents, IVA included.
        val price = if (sale) fields.integer(PRICE, 1, MAX_PRICE) else null
        try {
            fields.validate()
        } catch (e: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = e.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return MovementInput(
            assetId = checkNotNull(assetId),
            kind = checkNotNull(kind),
            reason = checkNotNull(reason),
            toBranchId = toBranchId,
            toCostCenterId = toCostCenterId,
            toCustodian = toCustodian,
            cause = cause,
            occurredOn = occurredOn,
            evidenceReference = evidence,
            price = price,
        )
    }

    private fun id(
        list: ListRequest,
        name: String,
    ): UUID? {
        val values = list.filter(name)
        return when {
            values.isEmpty() -> null
            values.size == 1 -> JsonBody.parseUuid(values[0]) ?: throw invalid(name)
            else -> throw invalid(name)
        }
    }

    private fun date(
        list: ListRequest,
        name: String,
    ): LocalDate? {
        val values = list.filter(name)
        return when {
            values.isEmpty() -> null
            values.size == 1 -> runCatching { LocalDate.parse(values[0]) }.getOrNull() ?: throw invalid(name)
            else -> throw invalid(name)
        }
    }

    /** A path id that is not a UUID is a movement that does not exist. */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    companion object {
        const val PATH = "/api/v1/fixed-asset-movements"
        const val CREATED = 201
        const val REQUESTED_AT = "requestedAt"
        const val CODE = "code"
        const val KIND = "kind"
        const val STATUS = "status"
        const val ASSET_ID = "assetId"
        const val BRANCH_ID = "branchId"
        const val FROM = "from"
        const val TO = "to"
        const val REASON = "reason"
        const val TO_BRANCH_ID = "toBranchId"
        const val TO_COST_CENTER_ID = "toCostCenterId"
        const val TO_CUSTODIAN = "toCustodian"
        const val CAUSE = "cause"
        const val OCCURRED_ON = "occurredOn"
        const val EVIDENCE_REFERENCE = "evidenceReference"
        const val PRICE = "price"
        const val MAX_PRICE = 1_000_000_000_000L
        const val TRASLADO = "TRASLADO"
        const val BAJA = "BAJA"
        const val VENTA = "VENTA"
        val KINDS = setOf(TRASLADO, BAJA, VENTA)
        val STATUSES = setOf("PENDIENTE", "APROBADO", "RECHAZADO", "ANULADO", "APLICADO", "CANCELADO")
        val CAUSES = setOf("ROBO", "EXTRAVIO", "INSERVIBLE", "OTRO")
        val EVIDENCE_CAUSES = setOf("ROBO", "EXTRAVIO")
        val TRANSFER_FIELDS = listOf(TO_BRANCH_ID, TO_COST_CENTER_ID, TO_CUSTODIAN)
        val WRITE_OFF_FIELDS = listOf(CAUSE, OCCURRED_ON, EVIDENCE_REFERENCE)
    }
}
