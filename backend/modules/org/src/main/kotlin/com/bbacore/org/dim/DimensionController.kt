package com.bbacore.org.dim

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
import com.bbacore.platform.api.request.Patched
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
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
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

@RestController
@RequestMapping("/api/v1/dimensions")
@Tag(name = "DIM")
internal class DimensionController(
    private val dimensions: DimensionService,
    private val idempotency: Idempotency,
) {
    // UC-DIM-001: offset paging, filters `active`, `q` and (branches) `regionId`, sortable by `code` and `name`.
    private val listSpec =
        ListSpec(sortable = setOf("code", "name"), defaultSort = listOf(SortKey("code")), filters = setOf(ACTIVE, Q, REGION_ID))

    @RequiresPermission(DimPermissions.DIMENSION_READ)
    @GetMapping("/{kind}")
    @Operation(operationId = "listDimensionValues", summary = "UC-DIM-001: List the values of one kind")
    @Parameter(
        name = KIND,
        `in` = ParameterIn.PATH,
        required = true,
        schema = Schema(type = "string", allowableValues = ["regions", "branches", "cost-centers", "business-lines", "projects"]),
    )
    @Parameter(name = ACTIVE, `in` = ParameterIn.QUERY, schema = Schema(type = "boolean"))
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "A code's beginning or a part of the name",
        schema = Schema(type = "string", maxLength = 50),
    )
    @Parameter(name = REGION_ID, `in` = ParameterIn.QUERY, description = "Branches only", schema = Schema(type = "string", format = "uuid"))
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
        description = "`code`, `name`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        @Parameter(hidden = true) @PathVariable kind: String,
        request: HttpServletRequest,
    ): ListResponse<DimensionValueResponse> {
        val spec = spec(kind) // E3
        val list = listSpec.parse(request.parameterMap)
        val active =
            single(list.filter(ACTIVE), ACTIVE)?.let {
                when (it) {
                    "true" -> true
                    "false" -> false
                    else -> throw invalid(ACTIVE)
                }
            }
        val text =
            single(list.filter(Q), Q)?.trim()?.takeIf { it.isNotEmpty() }?.also {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
            }
        val regionId =
            single(list.filter(REGION_ID), REGION_ID)?.let {
                if (spec != KindSpec.BRANCHES) throw invalid(REGION_ID)
                JsonBody.parseUuid(it) ?: throw invalid(REGION_ID)
            }
        return dimensions.list(spec, list, DimensionFilter(active, text, regionId))
    }

    @RequiresPermission(DimPermissions.DIMENSION_CREATE)
    @PostMapping("/{kind}")
    @Operation(
        operationId = "createDimensionValue",
        summary = "UC-DIM-002: Create a value",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new value",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = DimensionValueResponse::class))],
            ),
        ],
    )
    @Parameter(
        name = KIND,
        `in` = ParameterIn.PATH,
        required = true,
        schema = Schema(type = "string", allowableValues = ["regions", "branches", "cost-centers", "business-lines", "projects"]),
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = DimensionCreateRequest::class))])
    fun create(
        @Parameter(hidden = true) @PathVariable kind: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val spec = spec(kind)
        val branch = spec == KindSpec.BRANCHES
        val accepted =
            listOfNotNull(CODE, NAME, REGION_ID.takeIf { branch }, ESTABLISHMENT_ID.takeIf { branch }, spec.extra?.field)
        val fields = JsonBody.of(body, *accepted.toTypedArray())
        val code = fields.string(CODE, required = true, maxLength = CODE_LENGTH, trim = true, singleLine = true)
        val codeError = code != null && !spec.codePattern.matches(code)
        val name = fields.string(NAME, required = true, maxLength = NAME_LENGTH, trim = true, singleLine = true)
        val regionId = if (branch) fields.uuid(REGION_ID) else null
        val establishmentId = if (branch) fields.optionalUuid(ESTABLISHMENT_ID) else null
        val extra =
            spec.extra?.let {
                if (it == Extra.DEPARTMENT) {
                    fields.string(it.field, required = false, maxLength = it.maxLength, pattern = DEPARTMENT_PATTERN)
                } else {
                    fields.string(it.field, required = false, maxLength = it.maxLength, trim = true, singleLine = true)
                }
            }
        val departmentError = spec.extra == Extra.DEPARTMENT && extra != null && extra !in DEPARTMENTS
        try {
            fields.validate() // E4
        } catch (refused: ApiException) {
            throw withShapeErrors(refused, codeError, departmentError)
        }
        if (codeError || departmentError) throw withShapeErrors(null, codeError, departmentError) // E2
        return idempotency
            .run(key, "POST", "/api/v1/dimensions/${spec.path}", body, session.userId) {
                val created =
                    dimensions.create(
                        spec,
                        CreateDimensionCommand(checkNotNull(code), checkNotNull(name), regionId, extra, establishmentId),
                        session,
                    )
                Created(
                    201,
                    mapOf(
                        HttpHeaders.LOCATION to "/api/v1/dimensions/${spec.path}/${created.id}",
                        HttpHeaders.ETAG to IfMatch.etag(created.version),
                    ),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(DimPermissions.DIMENSION_UPDATE)
    @PatchMapping("/{kind}/{id}")
    @Operation(operationId = "updateDimensionValue", summary = "UC-DIM-003: Change a value")
    @Parameter(
        name = KIND,
        `in` = ParameterIn.PATH,
        required = true,
        schema = Schema(type = "string", allowableValues = ["regions", "branches", "cost-centers", "business-lines", "projects"]),
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = DimensionPatchRequest::class))])
    fun update(
        @Parameter(hidden = true) @PathVariable kind: String,
        @PathVariable id: UUID,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<DimensionValueResponse> {
        val spec = spec(kind)
        val expectedVersion = IfMatch.parse(ifMatch) // E6
        val branch = spec == KindSpec.BRANCHES
        // E3: code and regionId are not among the fields, so they are UNKNOWN_FIELD.
        val fields = JsonBody.of(body, *listOfNotNull(NAME, ACTIVE, spec.extra?.field, ESTABLISHMENT_ID.takeIf { branch }).toTypedArray())
        val name = fields.patchString(NAME, nullable = false, maxLength = NAME_LENGTH, trim = true, singleLine = true)
        val active = fields.patchBoolean(ACTIVE)
        val establishment = if (branch) fields.patchUuid(ESTABLISHMENT_ID) else null
        val extra: Patched<String>? =
            spec.extra?.let {
                if (it == Extra.DEPARTMENT) {
                    fields.patchString(it.field, nullable = true, maxLength = it.maxLength, pattern = DEPARTMENT_PATTERN)
                } else {
                    fields.patchString(it.field, nullable = true, maxLength = it.maxLength, trim = true, singleLine = true)
                }
            }
        val departmentError = spec.extra == Extra.DEPARTMENT && extra?.value != null && extra.value !in DEPARTMENTS
        try {
            fields.validate() // E4
        } catch (refused: ApiException) {
            throw withShapeErrors(refused, codeError = false, departmentError = departmentError)
        }
        if (departmentError) throw withShapeErrors(null, codeError = false, departmentError = true)
        val updated = dimensions.update(spec, id, expectedVersion, DimensionPatch(name?.value, active, extra, establishment), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(updated.version)).body(updated)
    }

    @RequiresPermission(DimPermissions.DIMENSION_DELETE)
    @DeleteMapping("/{kind}/{id}")
    @Operation(
        operationId = "deleteDimensionValue",
        summary = "UC-DIM-004: Delete a value nothing uses",
        responses = [ApiResponse(responseCode = "204", description = "Deleted")],
    )
    @Parameter(
        name = KIND,
        `in` = ParameterIn.PATH,
        required = true,
        schema = Schema(type = "string", allowableValues = ["regions", "branches", "cost-centers", "business-lines", "projects"]),
    )
    fun delete(
        @Parameter(hidden = true) @PathVariable kind: String,
        @PathVariable id: UUID,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<Void> {
        val spec = spec(kind)
        dimensions.delete(spec, id, IfMatch.parse(ifMatch), session)
        return ResponseEntity.noContent().build()
    }

    /** An unknown kind is a path that does not exist (UC-DIM-001 E3). */
    private fun spec(kind: String): KindSpec = KindSpec.ofPath(kind) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    /** The shape errors JsonBody cannot see (a code of the wrong length for the kind, an unknown department), added to its own. */
    private fun withShapeErrors(
        refused: ApiException?,
        codeError: Boolean,
        departmentError: Boolean,
    ): ApiException {
        val shape =
            listOfNotNull(
                FieldError(CODE, FieldErrorCode.INVALID_FORMAT).takeIf { codeError },
                FieldError(Extra.DEPARTMENT.field, FieldErrorCode.INVALID_FORMAT).takeIf { departmentError },
            )
        return ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = (refused?.fieldErrors ?: emptyList()) + shape)
    }

    private fun single(
        values: List<String>,
        name: String,
    ): String? = if (values.size > 1) throw invalid(name) else values.singleOrNull()

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val KIND = "kind"
        const val ACTIVE = "active"
        const val Q = "q"
        const val REGION_ID = "regionId"
        const val ESTABLISHMENT_ID = "establishmentId"
        const val CODE = "code"
        const val NAME = "name"

        /** Longer than any code, so a code of the wrong length is INVALID_FORMAT (E2) and not TOO_LONG. */
        const val CODE_LENGTH = 20
        const val NAME_LENGTH = 80
        const val MAX_Q = 50
        val DEPARTMENT_PATTERN = Regex("[A-Z]{3}")
    }
}
