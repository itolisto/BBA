package com.bbacore.partners.cli

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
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
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-CLI-013 and UC-CLI-014: the clean-up of the customers from before the segments (BR-CLI-015). */
@RestController
@RequestMapping("/api/v1/customers")
@Tag(name = "CLI")
internal class CustomerCleanupController(
    private val cleanup: CustomerCleanupService,
    private val reader: CustomerBodyReader,
    private val idempotency: Idempotency,
) {
    // UC-CLI-013: offset paging, sortable by `code` (default) and `legalName`, then the id; no filter.
    private val listSpec = ListSpec(sortable = setOf("code", "legalName"), defaultSort = listOf(SortKey("code")))

    @RequiresPermission(CliPermissions.CUSTOMER_BLOCK)
    @GetMapping("/cleanup-proposal")
    @Operation(operationId = "getCustomerCleanupProposal", summary = "UC-CLI-013: See the clean-up proposal")
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`code` (the default), `legalName`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun proposal(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<CleanupCandidate> = cleanup.proposal(listSpec.parse(request.parameterMap), session.permissions)

    @RequiresPermission(CliPermissions.CUSTOMER_BLOCK)
    @PostMapping("/cleanup")
    @Operation(
        operationId = "confirmCustomerCleanup",
        summary = "UC-CLI-014: Confirm a clean-up",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The customers stopped",
                content = [Content(schema = Schema(implementation = CleanupResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CleanupRequest::class))])
    fun confirm(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val (ids, reason) = read(body)
        return idempotency
            .run(key, "POST", "/api/v1/customers/cleanup", body, session.userId) {
                Created(200, emptyMap(), cleanup.confirm(ids, reason, session))
            }.toResponseEntity()
    }

    /** UC-CLI-014 E2: the ids (UUIDs, 1 to 500, each once) and the reason (5 to 200 characters, one line). */
    private fun read(body: JsonNode?): Pair<List<UUID>, String> {
        val fields = JsonBody.of(body, CustomerCleanupService.CUSTOMER_IDS, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true, minLength = MIN_REASON)
        val extra = mutableListOf<FieldError>()
        val field = CustomerCleanupService.CUSTOMER_IDS
        val node = body?.get(field)
        val ids = mutableListOf<UUID>()
        when {
            node == null || node.isNull -> extra += FieldError(field, FieldErrorCode.REQUIRED)
            !node.isArray -> extra += FieldError(field, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "array"))
            node.isEmpty -> extra += FieldError(field, FieldErrorCode.TOO_SHORT, mapOf("min" to 1))
            node.size() > CustomerCleanupService.MAX_IDS ->
                extra += FieldError(field, FieldErrorCode.TOO_LONG, mapOf("max" to CustomerCleanupService.MAX_IDS))
            else ->
                node.forEachIndexed { index, item ->
                    val id = if (item.isString) JsonBody.parseUuid(item.stringValue()) else null
                    when {
                        id == null -> extra += FieldError("$field[$index]", FieldErrorCode.INVALID_FORMAT, mapOf("format" to "uuid"))
                        id in ids -> extra += FieldError("$field[$index]", FieldErrorCode.NOT_UNIQUE)
                        else -> ids += id
                    }
                }
        }
        reader.refuse(fields, extra)
        return ids to checkNotNull(reason)
    }

    private companion object {
        const val REASON = "reason"
        const val MIN_REASON = 5
        const val MAX_REASON = 200
    }
}
