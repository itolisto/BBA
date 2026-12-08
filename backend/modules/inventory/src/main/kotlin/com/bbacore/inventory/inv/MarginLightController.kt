package com.bbacore.inventory.inv

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-INV-029, UC-INV-040 and UC-INV-043 (BR-INV-027): the margin-light rules of the company and of the catalogue's nodes. */
@RestController
@Tag(name = "INV")
internal class MarginLightController(
    private val lights: MarginLightService,
) {
    @RequiresPermission(InvPermissions.STOCK_COST_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listMarginLightRules", summary = "UC-INV-029: See the margin-light rules")
    fun list(request: HttpServletRequest): LightRulesResponse {
        request.parameterMap.keys
            .minOrNull()
            ?.let { throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to it)) }
        return lights.list()
    }

    @RequiresPermission(InvPermissions.SALE_PRICE_UPDATE)
    @PutMapping("$PATH/{id}")
    @Operation(operationId = "setMarginLightRule", summary = "UC-INV-040: Set a node's or the company's margin-light rule")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = LightRuleRequest::class))])
    fun set(
        @Parameter(description = "A catalogue node's id, or `root` for the company's rule", schema = Schema(type = "string"))
        @PathVariable id: String,
        @Parameter(description = "The rule's version, quoted; `\"0\"` when the node has none", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<LightRuleResponse> {
        val node = target(id)
        val fields = JsonBody.of(body, START, END, REASON)
        val start = fields.integer(START, 0, MAX_BP)
        val end = fields.integer(END, 0, MAX_BP)
        val reason = reason(fields)
        val extra =
            if (start != null && end != null && start >= end) listOf(FieldError(END, FieldErrorCode.NOT_ALLOWED_VALUE)) else emptyList()
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        val version = IfMatch.parse(ifMatch)
        val saved =
            lights.set(
                node,
                version,
                LightBands(checkNotNull(start).toInt(), checkNotNull(end).toInt()),
                checkNotNull(reason),
                session,
            )
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }

    @RequiresPermission(InvPermissions.SALE_PRICE_UPDATE)
    @DeleteMapping("$PATH/{id}")
    @Operation(
        operationId = "clearMarginLightRule",
        summary = "UC-INV-043: Clear a node's or the company's margin-light rule (\"Usar regla superior\")",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = LightRuleClearRequest::class))])
    fun clear(
        @Parameter(description = "A catalogue node's id, or `root` for the company's rule", schema = Schema(type = "string"))
        @PathVariable id: String,
        @Parameter(description = "The rule's version, quoted", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<Void> {
        val node = target(id)
        val fields = JsonBody.of(body, REASON)
        val reason = reason(fields)
        fields.validate()
        val version = IfMatch.parse(ifMatch)
        lights.clear(node, version, checkNotNull(reason), session)
        return ResponseEntity.noContent().build()
    }

    private fun reason(fields: JsonBody): String? =
        fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true, minLength = MIN_REASON)

    /** `root` is the company's rule (null); anything else must be a node's id, else `404`. */
    private fun target(id: String): UUID? =
        if (id == ROOT) null else JsonBody.parseUuid(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val PATH = "/api/v1/margin-light-rules"
        const val ROOT = "root"
        const val START = "startBp"
        const val END = "endBp"
        const val REASON = "reason"
        const val MAX_BP = 9_999L
        const val MIN_REASON = 5
        const val MAX_REASON = 200
    }
}
