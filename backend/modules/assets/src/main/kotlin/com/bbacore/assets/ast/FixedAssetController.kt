package com.bbacore.assets.ast

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.request.Patched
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
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.YearMonth
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-AST-002, UC-AST-003, UC-AST-005: the register of fixed assets. */
@RestController
@Tag(name = "AST")
internal class FixedAssetController(
    private val assets: FixedAssetService,
) {
    // UC-AST-002: offset paging with a total; filters q, status (repeatable), classId, branchId, costCenterId, invoiceId; sortable by code,
    // acquisitionDate and location (branch code, cost centre code, code), by code by default.
    private val listSpec =
        ListSpec(
            sortable = setOf("code", "acquisitionDate", "location"),
            defaultSort = listOf(SortKey("code")),
            filters = setOf(Q, STATUS, CLASS_ID, BRANCH_ID, COST_CENTER_ID, INVOICE_ID),
        )

    @RequiresPermission(AstPermissions.FIXED_ASSET_READ)
    @GetMapping("/api/v1/fixed-assets")
    @Operation(operationId = "listFixedAssets", summary = "UC-AST-002: List assets: the master and the location view")
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Code, previous code, description, serial or custodian",
        schema = Schema(type = "string", maxLength = 50),
    )
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(type = "string", allowableValues = ["PENDIENTE", "ACTIVO", "ANULADO", "BAJA", "VENDIDO"])),
    )
    @Parameter(name = CLASS_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = COST_CENTER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = INVOICE_ID,
        `in` = ParameterIn.QUERY,
        description = "The assets of one supplier invoice (BR-AST-005)",
        schema = Schema(type = "string", format = "uuid"),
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
        description = "`code`, `acquisitionDate`, `location`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<FixedAssetSummary> {
        val list = listSpec.parse(request.parameterMap)
        val statuses = list.filter(STATUS).map { if (it in STATUSES) it else throw invalid(STATUS) }.toSet()
        return assets.list(
            list,
            FixedAssetFilter(
                text = text(list),
                statuses = statuses,
                classId = id(list, CLASS_ID),
                branchId = id(list, BRANCH_ID),
                costCenterId = id(list, COST_CENTER_ID),
                invoiceId = id(list, INVOICE_ID),
            ),
        )
    }

    @RequiresPermission(AstPermissions.FIXED_ASSET_READ)
    @GetMapping("/api/v1/fixed-assets/{id}")
    @Operation(
        operationId = "getFixedAsset",
        summary = "UC-AST-003: View an asset",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The asset",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = FixedAssetResponse::class))],
            ),
        ],
    )
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<FixedAssetResponse> {
        val asset = assets.get(uuid(id), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(asset.version)).body(asset)
    }

    @RequiresPermission(AstPermissions.FIXED_ASSET_UPDATE)
    @PatchMapping("/api/v1/fixed-assets/{id}")
    @Operation(
        operationId = "updateFixedAsset",
        summary = "UC-AST-005: Change an asset, or void a mistaken opening asset",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The asset",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = FixedAssetResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = FixedAssetPatchRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<FixedAssetResponse> {
        val assetId = uuid(id)
        val change = read(body)
        val version = IfMatch.parse(ifMatch)
        val updated = assets.update(assetId, version, change, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(updated.version)).body(updated)
    }

    @RequiresPermission(AstPermissions.FIXED_ASSET_UPDATE)
    @PostMapping("/api/v1/fixed-assets/{id}/complete")
    @Operation(
        operationId = "completeFixedAsset",
        summary = "UC-AST-004: Complete a pending asset",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The asset, now ACTIVO",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = FixedAssetResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = FixedAssetCompleteRequest::class))])
    fun complete(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<FixedAssetResponse> {
        val assetId = uuid(id)
        val completion = completion(body)
        val version = IfMatch.parse(ifMatch)
        val completed = assets.complete(assetId, version, completion, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(completed.version)).body(completed)
    }

    /** UC-AST-004 E2: every fault of the body in one answer. */
    private fun completion(body: JsonNode?): FixedAssetCompletion {
        val fields = JsonBody.of(body, CLASS_ID, BRANCH_ID, COST_CENTER_ID, BUSINESS_LINE_ID, START_MONTH, DESCRIPTION)
        val classId = fields.uuid(CLASS_ID)
        val branchId = fields.uuid(BRANCH_ID)
        val costCenterId = fields.uuid(COST_CENTER_ID)
        val businessLineId = fields.optionalUuid(BUSINESS_LINE_ID)
        val startMonth =
            fields
                .string(START_MONTH, required = true, maxLength = 7, pattern = AssetChecks.MONTH_FORMAT)
                ?.let(YearMonth::parse)
        val description = fields.patchString(DESCRIPTION, nullable = false, maxLength = 200, trim = true, singleLine = true)?.value
        fields.validate()
        return FixedAssetCompletion(
            classId = checkNotNull(classId),
            branchId = checkNotNull(branchId),
            costCenterId = checkNotNull(costCenterId),
            businessLineId = businessLineId,
            startMonth = checkNotNull(startMonth),
            description = description,
        )
    }

    /** UC-AST-005 E2: the fields of a change, or `status` `ANULADO` with `reason` and nothing else. */
    private fun read(body: JsonNode?): FixedAssetChange {
        val fields = JsonBody.of(body, *ACCEPTED)
        val extra = mutableListOf<FieldError>()
        val description = fields.patchString(DESCRIPTION, nullable = false, maxLength = 200, trim = true, singleLine = true)?.value
        val serial = fields.patchString(SERIAL, nullable = true, maxLength = 60, trim = true, singleLine = true)
        val custodian = fields.patchString(CUSTODIAN, nullable = true, maxLength = 100, trim = true, singleLine = true)
        val previousCode = fields.patchString(PREVIOUS_CODE, nullable = true, maxLength = 40, trim = true, singleLine = true)
        val reference = fields.patchString(REFERENCE, nullable = true, maxLength = 100, trim = true, singleLine = true)
        val classId = if (fields.has(CLASS_ID)) fields.uuid(CLASS_ID) else null
        val rateBp = if (fields.has(RATE_BP)) fields.integer(RATE_BP, 1, MAX_RATE)?.toInt() else null
        val businessLineId = fields.patchUuid(BUSINESS_LINE_ID)
        val startMonth =
            if (fields.has(START_MONTH)) {
                fields.string(START_MONTH, required = true, maxLength = 7, pattern = AssetChecks.MONTH_FORMAT)?.let(YearMonth::parse)
            } else {
                null
            }
        val acquisitionDate = if (fields.has(ACQUISITION_DATE)) fields.date(ACQUISITION_DATE) else null
        val cost = if (fields.has(COST)) fields.integer(COST, 1, MAX_AMOUNT) else null
        val openingAccumulated = if (fields.has(OPENING_ACCUMULATED)) fields.integer(OPENING_ACCUMULATED, 0, MAX_AMOUNT) else null
        val depreciatedThrough =
            fields
                .patchString(DEPRECIATED_THROUGH, nullable = true, maxLength = 7, pattern = AssetChecks.MONTH_FORMAT)
                ?.let { Patched(it.value?.let(YearMonth::parse)) }
        val status = if (fields.has(STATUS)) fields.string(STATUS, required = true, maxLength = 20) else null
        val voiding = fields.has(STATUS)
        if (status != null && status != ANULADO) extra += FieldError(STATUS, FieldErrorCode.NOT_ALLOWED_VALUE)
        val reason =
            if (voiding) {
                fields.string(REASON, required = true, maxLength = 500, trim = true)
            } else {
                null.also { if (fields.has(REASON)) extra += FieldError(REASON, FieldErrorCode.NOT_ALLOWED_VALUE) }
            }
        if (voiding && ACCEPTED.any { it != STATUS && it != REASON && fields.has(it) }) {
            extra += FieldError(STATUS, FieldErrorCode.NOT_ALLOWED_VALUE)
        }
        try {
            fields.validate()
        } catch (e: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = e.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra.distinct())
        return FixedAssetChange(
            description = description,
            serial = serial,
            custodian = custodian,
            previousCode = previousCode,
            reference = reference,
            classId = classId,
            rateBp = rateBp,
            businessLineId = businessLineId,
            startMonth = startMonth,
            acquisitionDate = acquisitionDate,
            cost = cost,
            openingAccumulated = openingAccumulated,
            depreciatedThrough = depreciatedThrough,
            voidReason = reason,
        )
    }

    private fun text(list: ListRequest): String? {
        val values = list.filter(Q)
        if (values.size > 1) throw invalid(Q)
        return values.singleOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.also {
            if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
        }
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

    /** A path id that is not a UUID is an asset that does not exist. */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val Q = "q"
        const val STATUS = "status"
        const val CLASS_ID = "classId"
        const val BRANCH_ID = "branchId"
        const val COST_CENTER_ID = "costCenterId"
        const val INVOICE_ID = "invoiceId"
        const val DESCRIPTION = "description"
        const val SERIAL = "serial"
        const val CUSTODIAN = "custodian"
        const val PREVIOUS_CODE = "previousCode"
        const val REFERENCE = "reference"
        const val RATE_BP = "rateBp"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val START_MONTH = "startMonth"
        const val ACQUISITION_DATE = "acquisitionDate"
        const val COST = "cost"
        const val OPENING_ACCUMULATED = "openingAccumulated"
        const val DEPRECIATED_THROUGH = "depreciatedThrough"
        const val REASON = "reason"
        const val ANULADO = "ANULADO"
        const val MAX_Q = 50
        const val MAX_RATE = 10_000L

        /** Q 1 000 000 000 000.00: the database's bound on an asset's cost (`fixed_asset_cost_ck`). */
        const val MAX_AMOUNT = 100_000_000_000_000L
        val STATUSES = setOf("PENDIENTE", "ACTIVO", ANULADO, "BAJA", "VENDIDO")
        val ACCEPTED =
            arrayOf(
                DESCRIPTION,
                SERIAL,
                CUSTODIAN,
                PREVIOUS_CODE,
                REFERENCE,
                CLASS_ID,
                RATE_BP,
                BUSINESS_LINE_ID,
                START_MONTH,
                ACQUISITION_DATE,
                COST,
                OPENING_ACCUMULATED,
                DEPRECIATED_THROUGH,
                STATUS,
                REASON,
            )
    }
}
