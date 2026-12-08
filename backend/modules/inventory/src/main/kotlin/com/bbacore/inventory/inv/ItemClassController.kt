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
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** UC-INV-012..014: the item catalogue (BR-INV-014) and the accounts its nodes name (BR-INV-015). */
@RestController
@Tag(name = "INV")
internal class ItemClassController(
    private val classes: ItemClassService,
    private val idempotency: Idempotency,
) {
    // UC-INV-012: offset paging, filters q, level (repeatable), parentId, active; sortable by path and name.
    private val listSpec =
        ListSpec(sortable = setOf("path", "name"), defaultSort = listOf(SortKey("path")), filters = setOf(Q, LEVEL, PARENT_ID, ACTIVE))

    @RequiresPermission(InvPermissions.PRODUCT_READ)
    @GetMapping("/api/v1/item-classes")
    @Operation(operationId = "listItemClasses", summary = "UC-INV-012: List the item catalogue")
    @Parameter(name = Q, `in` = ParameterIn.QUERY, description = "Code or name", schema = Schema(type = "string", maxLength = 50))
    @Parameter(
        name = LEVEL,
        `in` = ParameterIn.QUERY,
        description = "Repeatable: 1 class, 2 family, 3 subfamily",
        array = ArraySchema(schema = Schema(type = "integer", minimum = "1", maximum = "3")),
    )
    @Parameter(
        name = PARENT_ID,
        `in` = ParameterIn.QUERY,
        description = "The children of this node",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(name = ACTIVE, `in` = ParameterIn.QUERY, schema = Schema(type = "boolean"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`path`, `name`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<ItemClassResponse> {
        val list = listSpec.parse(request.parameterMap)
        val levels =
            list.filter(LEVEL).map { value -> value.toIntOrNull()?.takeIf { it in 1..3 } ?: throw invalid(LEVEL) }.toSet()
        val parent =
            list.filter(PARENT_ID).let { values ->
                when {
                    values.isEmpty() -> null
                    values.size == 1 -> JsonBody.parseUuid(values[0]) ?: throw invalid(PARENT_ID)
                    else -> throw invalid(PARENT_ID)
                }
            }
        val active =
            list.filter(ACTIVE).let { values ->
                when {
                    values.isEmpty() -> null
                    values.size == 1 && values[0] in setOf("true", "false") -> values[0] == "true"
                    else -> throw invalid(ACTIVE)
                }
            }
        return classes.list(list, ItemClassFilter(text(list.filter(Q)), levels, parent, active))
    }

    @RequiresPermission(InvPermissions.ITEM_CLASS_CREATE)
    @PostMapping("/api/v1/item-classes")
    @Operation(
        operationId = "createItemClass",
        summary = "UC-INV-013: Create a class, family or subfamily",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new node",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = ItemClassResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ItemClassRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val values = read(body, create = true)
        return idempotency
            .run(key, "POST", "/api/v1/item-classes", body, session.userId) {
                val created = classes.create(values, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "/api/v1/item-classes/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(InvPermissions.ITEM_CLASS_UPDATE)
    @PatchMapping("/api/v1/item-classes/{id}")
    @Operation(operationId = "updateItemClass", summary = "UC-INV-014: Change a catalogue node")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ItemClassRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = IF_MATCH_TEXT, required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<ItemClassResponse> {
        val nodeId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        val updated = classes.update(nodeId, version, read(body, create = false), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(updated.version)).body(updated)
    }

    /**
     * The node's fields from [body] (UC-INV-013 E2, UC-INV-014 E3). A create reads `code`, `name`, `parentId` and the accounts; a
     * change `name`, `active` and the accounts, and `code`, `parentId`, `level` and `path` are unknown fields (BR-INV-014).
     */
    private fun read(
        body: JsonNode?,
        create: Boolean,
    ): ItemClassValues {
        val accepted =
            if (create) {
                arrayOf(CODE, NAME, PARENT_ID, INVENTORY_ACCOUNT, SALES_ACCOUNT, COST_ACCOUNT, BUSINESS_LINE, BRANCH_SALES_ACCOUNTS)
            } else {
                arrayOf(NAME, ACTIVE, INVENTORY_ACCOUNT, SALES_ACCOUNT, COST_ACCOUNT, BUSINESS_LINE, BRANCH_SALES_ACCOUNTS)
            }
        val fields = JsonBody.of(body, *accepted)
        val duplicates = mutableListOf<FieldError>()
        val code = if (create) fields.string(CODE, required = true, maxLength = MAX_CODE, pattern = CODE_FORMAT) else null
        val name =
            if (create) {
                fields.string(NAME, required = true, maxLength = MAX_NAME, trim = true, singleLine = true)
            } else {
                fields.patchString(NAME, nullable = false, maxLength = MAX_NAME, trim = true, singleLine = true)?.value
            }
        val parentId = if (create) fields.optionalUuid(PARENT_ID) else null
        val active = if (create) null else fields.patchBoolean(ACTIVE)

        fun patch(field: String): Patch<UUID>? =
            if (create) {
                fields.optionalUuid(field)?.let { Patch(it) }
            } else {
                fields.patchUuid(field)?.let { Patch(it.value) }
            }
        val values =
            ItemClassValues(
                code = code,
                name = name,
                parentId = parentId,
                inventoryAccountId = patch(INVENTORY_ACCOUNT),
                salesAccountId = patch(SALES_ACCOUNT),
                costAccountId = patch(COST_ACCOUNT),
                businessLineId = patch(BUSINESS_LINE),
                active = active,
                branchSales = branchSales(fields, duplicates),
            )
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + duplicates)
        }
        if (duplicates.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = duplicates)
        return values
    }

    private fun text(values: List<String>): String? {
        if (values.size > 1) throw invalid(Q)
        return values.singleOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.also {
            if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
        }
    }

    /**
     * T-PRICE stage 4 (R-21 b): `branchSalesAccounts`, the whole set, or null when absent. A branch named twice is `NOT_UNIQUE` on
     * its second `branchId`; each item's fields are named `branchSalesAccounts[i].branchId` and `.salesAccountId`.
     */
    private fun branchSales(
        fields: JsonBody,
        duplicates: MutableList<FieldError>,
    ): List<BranchSalesValue>? {
        if (!fields.has(BRANCH_SALES_ACCOUNTS)) return null
        val list = fields.objects(BRANCH_SALES_ACCOUNTS, MAX_BRANCH_ACCOUNTS, BRANCH_ID, SALES_ACCOUNT) ?: return emptyList()
        val seen = mutableSetOf<UUID>()
        return list.mapIndexedNotNull { index, item ->
            val branch = item.uuid(BRANCH_ID)
            val account = item.uuid(SALES_ACCOUNT)
            if (branch != null && !seen.add(branch)) {
                duplicates += FieldError("$BRANCH_SALES_ACCOUNTS[$index].$BRANCH_ID", FieldErrorCode.NOT_UNIQUE)
            }
            if (branch != null && account != null) BranchSalesValue("$BRANCH_SALES_ACCOUNTS[$index]", branch, account) else null
        }
    }

    /** A path id that is not a UUID is a node that does not exist. */
    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val Q = "q"
        const val LEVEL = "level"
        const val PARENT_ID = "parentId"
        const val ACTIVE = "active"
        const val CODE = "code"
        const val NAME = "name"
        const val INVENTORY_ACCOUNT = "inventoryAccountId"
        const val SALES_ACCOUNT = "salesAccountId"
        const val COST_ACCOUNT = "costAccountId"
        const val BUSINESS_LINE = "businessLineId"
        const val BRANCH_SALES_ACCOUNTS = "branchSalesAccounts"
        const val BRANCH_ID = "branchId"

        /** More than a company's branches (tens, ADR-0015). */
        const val MAX_BRANCH_ACCOUNTS = 200
        const val MAX_Q = 50
        const val MAX_CODE = 6
        const val MAX_NAME = 100
        const val IF_MATCH_TEXT = "The version the client read, quoted: `\"3\"`"
        val CODE_FORMAT = Regex("^[A-Z0-9]+$")
    }
}
