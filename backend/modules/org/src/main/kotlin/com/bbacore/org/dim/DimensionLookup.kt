package com.bbacore.org.dim

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** One active value as a form's picker needs it (UC-DIM-005): no `active`, version, region, department, owner or timestamps. */
internal data class DimensionLookupResponse(
    val id: UUID,
    val code: String,
    val name: String,
)

/** UC-DIM-005: `dimension.lookup` or `dimension.read` opens it; the service decides, so the endpoint is open to any session (E1). */
@RestController
@RequestMapping("/api/v1/dimension-lookup")
@Tag(name = "DIM")
internal class DimensionLookupController(
    private val lookup: DimensionLookupService,
) {
    private val spec = ListSpec(sortable = setOf("code"), defaultSort = listOf(SortKey("code")), filters = setOf(ID, Q))

    @AuthenticatedOnly
    @GetMapping("/{kind}")
    @Operation(
        operationId = "lookupDimensionValues",
        summary = "UC-DIM-005: Look up the active values of one kind for a form's pickers (dimension.lookup or dimension.read)",
    )
    @Parameter(
        name = KIND,
        `in` = ParameterIn.PATH,
        required = true,
        schema = Schema(type = "string", allowableValues = ["branches", "cost-centers", "business-lines", "projects"]),
    )
    @Parameter(
        name = ID,
        `in` = ParameterIn.QUERY,
        description = "Repeatable (OR), at most 100: the values a document names",
        array = ArraySchema(schema = Schema(type = "string", format = "uuid")),
    )
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the code or the name, ignoring case and accents",
        schema = Schema(type = "string", maxLength = 50),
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
    @Parameter(name = "sort", `in` = ParameterIn.QUERY, description = "`code` or `-code`", schema = Schema(type = "string"))
    fun lookup(
        @Parameter(hidden = true) @PathVariable kind: String,
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<DimensionLookupResponse> {
        lookup.checkPermission(session) // E1
        // E3: regions, agencies and anything else are a path that does not exist.
        val kindSpec = KindSpec.ofPath(kind)?.takeIf { it != KindSpec.REGIONS } ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val list = spec.parse(request.parameterMap) // E2
        val ids = list.filter(ID).map { JsonBody.parseUuid(it) ?: throw invalid(ID) }
        if (ids.size > MAX_IDS) throw invalid(ID)
        val texts = list.filter(Q)
        if (texts.size > 1) throw invalid(Q)
        val text =
            texts.singleOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.also {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
            }
        return lookup.lookup(kindSpec, list, ids.distinct(), text)
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val KIND = "kind"
        const val ID = "id"
        const val Q = "q"
        const val MAX_IDS = 100
        const val MAX_Q = 50
    }
}

/** UC-DIM-005. One transaction bound to the session's tenant; the table comes from [KindSpec], never from the client. */
@Service
internal class DimensionLookupService(
    private val jdbc: JdbcClient,
) {
    /** E1: the session holds `dimension.lookup` or `dimension.read`, else `403` naming the lookup code. */
    fun checkPermission(session: CurrentSession) {
        if (DimPermissions.DIMENSION_READ !in session.permissions && DimPermissions.DIMENSION_LOOKUP !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to DimPermissions.DIMENSION_LOOKUP))
        }
    }

    @Transactional(readOnly = true)
    fun lookup(
        spec: KindSpec,
        request: ListRequest,
        ids: List<UUID>,
        text: String?,
    ): ListResponse<DimensionLookupResponse> {
        val where = StringBuilder("tenant_id = :tenant AND active")
        if (ids.isNotEmpty()) where.append(" AND id = ANY(:ids)")
        text?.let {
            where.append(" AND (code LIKE :contains ESCAPE '\\' OR ${DimensionService.folded("name")} LIKE :contains ESCAPE '\\')")
        }
        val direction = if (request.sort.single().descending) "DESC" else "ASC"
        var statement =
            jdbc
                .sql(
                    "SELECT id, code, name FROM ${spec.table} WHERE $where ORDER BY code $direction, id ASC LIMIT :limit OFFSET :offset",
                ).param("tenant", TenantContext.require())
                .param("limit", request.size + 1)
                .param("offset", request.offset)
        if (ids.isNotEmpty()) statement = statement.param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
        text?.let { statement = statement.param("contains", "%${DimensionService.escapeLike(DimensionService.fold(it))}%") }
        val fetched =
            statement
                .query {
                    rs,
                    _,
                    ->
                    DimensionLookupResponse(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name"))
                }.list()
        return ListResponse.ofFetched(fetched, request.size)
    }
}
