package com.bbacore.treasury.flow

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.treasury.api.CashFlowActivity
import com.bbacore.treasury.tre.TrePermissions
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** The body of `POST /cash-flow-rubros`, for the OpenAPI document. */
internal data class CashFlowRubroCreateRequest(
    @field:Schema(description = "2 to 30 characters: A-Z, digits and underscore, starting with a letter; never changes")
    val code: String,
    @field:Schema(description = "1 to 80 characters, once per company whatever the case")
    val name: String,
    val activity: CashFlowActivity,
)

/** The body of `PATCH /cash-flow-rubros/{id}`, for the OpenAPI document: any of the three. */
internal data class CashFlowRubroPatchRequest(
    val name: String?,
    val activity: CashFlowActivity?,
    val active: Boolean?,
)

/** The body of `PUT /cash-flow-map/{accountId}`, for the OpenAPI document. */
internal data class CashFlowMapSetRequest(
    val rubroId: UUID,
)

/** UC-TRE-026..031: the rubros of cash flow and the map of accounts to them (slice 18e). */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "TRE")
internal class CashFlowMapController(
    private val service: CashFlowMapService,
    private val idempotency: Idempotency,
) {
    @RequiresPermission(TrePermissions.REPORT_READ)
    @GetMapping("/cash-flow-rubros")
    @Operation(operationId = "listCashFlowRubros", summary = "UC-TRE-026: List the cash-flow rubros")
    @Parameter(name = CashFlowMapService.ACTIVE, `in` = ParameterIn.QUERY, schema = Schema(type = "boolean"))
    fun list(request: HttpServletRequest): ListResponse<CashFlowRubroResponse> {
        // A fixed order and no paging: only `active` is a parameter (E1).
        request.parameterMap.keys
            .filter { it != CashFlowMapService.ACTIVE }
            .minOrNull()
            ?.let { throw invalid(it) }
        val active =
            request.parameterMap[CashFlowMapService.ACTIVE]?.let { values ->
                if (values.size == 1 &&
                    values[0] in setOf("true", "false")
                ) {
                    values[0] == "true"
                } else {
                    throw invalid(CashFlowMapService.ACTIVE)
                }
            }
        return service.list(active)
    }

    @RequiresPermission(TrePermissions.REPORT_READ)
    @GetMapping("/cash-flow-map")
    @Operation(operationId = "getCashFlowMap", summary = "UC-TRE-027: The account map of the cash-flow rubros")
    fun map(request: HttpServletRequest): ListResponse<CashFlowMapRow> {
        request.parameterMap.keys
            .minOrNull()
            ?.let { throw invalid(it) }
        return service.map()
    }

    @RequiresPermission(TrePermissions.CASH_FLOW_MAP_UPDATE)
    @PostMapping("/cash-flow-rubros")
    @Operation(
        operationId = "createCashFlowRubro",
        summary = "UC-TRE-028: Create a cash-flow rubro",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new rubro",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = CashFlowRubroResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CashFlowRubroCreateRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val values = read(body, create = true)
        return idempotency
            .run(key, "POST", "/api/v1/cash-flow-rubros", body, session.userId) {
                val created = service.create(values, session)
                Created(
                    201,
                    mapOf(
                        HttpHeaders.LOCATION to "/api/v1/cash-flow-rubros/${created.id}",
                        HttpHeaders.ETAG to IfMatch.etag(created.version),
                    ),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(TrePermissions.CASH_FLOW_MAP_UPDATE)
    @PatchMapping("/cash-flow-rubros/{id}")
    @Operation(operationId = "updateCashFlowRubro", summary = "UC-TRE-029: Change a cash-flow rubro")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CashFlowRubroPatchRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The rubro's version, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CashFlowRubroResponse> {
        val rubroId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val saved = service.update(rubroId, version, read(body, create = false), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }

    @RequiresPermission(TrePermissions.CASH_FLOW_MAP_UPDATE)
    @PutMapping("/cash-flow-map/{accountId}")
    @Operation(operationId = "setCashFlowMapAccount", summary = "UC-TRE-030: Set an account's cash-flow rubro")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CashFlowMapSetRequest::class))])
    fun set(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable accountId: String,
        @Parameter(
            description = "The account's own row's version, quoted; `\"0\"` for an account with no rubro of its own",
            required = true,
        )
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CashFlowMapRow> {
        val account = uuid(accountId)
        val version = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, CashFlowMapService.RUBRO_ID)
        val rubroId = fields.uuid(CashFlowMapService.RUBRO_ID)
        fields.validate()
        val saved = service.set(account, version, checkNotNull(rubroId), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.own?.version ?: 0)).body(saved)
    }

    @RequiresPermission(TrePermissions.CASH_FLOW_MAP_UPDATE)
    @DeleteMapping("/cash-flow-map/{accountId}")
    @Operation(operationId = "clearCashFlowMapAccount", summary = "UC-TRE-031: Clear an account's cash-flow rubro")
    fun clear(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable accountId: String,
        @Parameter(description = "The account's own row's version, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<Void> {
        val account = uuid(accountId)
        service.clear(account, IfMatch.parse(ifMatch), session)
        return ResponseEntity.noContent().build()
    }

    /** UC-TRE-028 E1, UC-TRE-029 E3: on a create `code`, `name` and `activity` are required; on a change `code` is an unknown field. */
    private fun read(
        body: JsonNode?,
        create: Boolean,
    ): RubroValues {
        val fields =
            JsonBody.of(
                body,
                *(if (create) arrayOf(CODE, NAME, ACTIVITY) else arrayOf(NAME, ACTIVITY, ACTIVE)),
            )
        val extra = mutableListOf<FieldError>()
        val code =
            if (create) {
                fields.string(
                    CODE,
                    required = true,
                    maxLength = 30,
                    trim = false,
                    singleLine = true,
                    pattern = CODE_FORMAT,
                )
            } else {
                null
            }
        val name =
            if (create) {
                fields.string(NAME, required = true, maxLength = 80, trim = true, singleLine = true)
            } else {
                fields.patchString(NAME, nullable = false, maxLength = 80, trim = true, singleLine = true)?.value
            }
        val activityText =
            if (create || fields.has(ACTIVITY)) fields.string(ACTIVITY, required = true, maxLength = 20) else null
        val activity =
            activityText?.let { text ->
                CashFlowActivity.entries.firstOrNull { it.name == text }
                    ?: null.also {
                        extra +=
                            FieldError(
                                ACTIVITY,
                                FieldErrorCode.NOT_ALLOWED_VALUE,
                                mapOf("allowed" to CashFlowActivity.entries.map { it.name }),
                            )
                    }
            }
        val active = if (create) null else fields.patchBoolean(ACTIVE)
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return RubroValues(code, name, activity, active)
    }

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val CODE = CashFlowMapService.CODE
        const val NAME = CashFlowMapService.NAME
        const val ACTIVITY = CashFlowMapService.ACTIVITY
        const val ACTIVE = CashFlowMapService.ACTIVE
        val CODE_FORMAT = Regex("[A-Z][A-Z0-9_]{1,29}")
    }
}
