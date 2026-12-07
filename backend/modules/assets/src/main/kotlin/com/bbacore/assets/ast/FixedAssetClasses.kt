package com.bbacore.assets.ast

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.sql.ResultSet
import java.util.UUID

/** A class as the asset writes read it (BR-AST-001, BR-AST-002, BR-AST-006). */
internal class AssetClass(
    val id: UUID,
    val code: String,
    val name: String,
    val rateBp: Int,
    val assetAccountId: UUID,
    val expenseAccountId: UUID,
    val active: Boolean,
)

/**
 * UC-AST-001: the classes (BR-AST-001), read-only. Plain SQL over `fixed_asset_class` (`V20261207230000__ast_fixed_asset.sql`); the
 * accounts' codes and names are read from the ledger's `account` in the same statement (a read of a lower module's table, as
 * treasury's bank accounts read it).
 */
@Service
internal class FixedAssetClassService(
    private val jdbc: JdbcClient,
) {
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        active: Boolean?,
    ): ListResponse<FixedAssetClassResponse> {
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "code" -> "k.code"
                        "name" -> "k.name"
                        else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", k.id" + if (request.sort.last().descending) " DESC" else " ASC"
        val items =
            jdbc
                .sql(
                    "SELECT k.id, k.code, k.name, k.rate_bp, k.active, k.version, " +
                        "aa.id AS aa_id, aa.code AS aa_code, aa.name AS aa_name, " +
                        "ac.id AS ac_id, ac.code AS ac_code, ac.name AS ac_name, " +
                        "ae.id AS ae_id, ae.code AS ae_code, ae.name AS ae_name, " +
                        "(SELECT count(*) FROM fixed_asset f WHERE f.tenant_id = k.tenant_id AND f.class_id = k.id " +
                        "AND f.status = 'ACTIVO') AS asset_count " +
                        "FROM fixed_asset_class k " +
                        "JOIN account aa ON aa.tenant_id = k.tenant_id AND aa.id = k.asset_account_id " +
                        "JOIN account ac ON ac.tenant_id = k.tenant_id AND ac.id = k.accumulated_account_id " +
                        "JOIN account ae ON ae.tenant_id = k.tenant_id AND ae.id = k.expense_account_id " +
                        "WHERE k.tenant_id = :tenant AND (CAST(:active AS boolean) IS NULL OR k.active = :active) ORDER BY $order",
                ).param("tenant", TenantContext.require())
                .param("active", active)
                .query { rs, _ -> response(rs) }
                .list()
        return ListResponse.ofAll(items)
    }

    /**
     * The classes among [ids]. Not locked: the application cannot change a class (no grant but `SELECT`; a change is a migration,
     * BR-AST-001), and `fixed_asset_guard` checks again at the write that the class is active and its asset account the asset's.
     */
    fun find(ids: Collection<UUID>): Map<UUID, AssetClass> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            read("k.id IN (:ids)", mapOf("ids" to ids.distinct())).associateBy { it.id }
        }

    /** The classes whose code is among [codes] (UC-AST-006), not locked for the same reason. */
    fun byCodes(codes: Collection<String>): Map<String, AssetClass> =
        if (codes.isEmpty()) {
            emptyMap()
        } else {
            read("k.code IN (:codes)", mapOf("codes" to codes.distinct())).associateBy { it.code }
        }

    private fun read(
        condition: String,
        params: Map<String, Any>,
    ): List<AssetClass> =
        jdbc
            .sql(
                "SELECT k.id, k.code, k.name, k.rate_bp, k.asset_account_id, k.expense_account_id, k.active FROM fixed_asset_class k " +
                    "WHERE k.tenant_id = :tenant AND $condition ORDER BY k.id",
            ).params(params + mapOf("tenant" to TenantContext.require()))
            .query { rs, _ ->
                AssetClass(
                    id = rs.getObject("id", UUID::class.java),
                    code = rs.getString("code"),
                    name = rs.getString("name"),
                    rateBp = rs.getInt("rate_bp"),
                    assetAccountId = rs.getObject("asset_account_id", UUID::class.java),
                    expenseAccountId = rs.getObject("expense_account_id", UUID::class.java),
                    active = rs.getBoolean("active"),
                )
            }.list()

    private fun response(rs: ResultSet): FixedAssetClassResponse {
        fun ref(prefix: String) =
            AstRef(rs.getObject("${prefix}_id", UUID::class.java), rs.getString("${prefix}_code"), rs.getString("${prefix}_name"))
        return FixedAssetClassResponse(
            id = rs.getObject("id", UUID::class.java),
            code = rs.getString("code"),
            name = rs.getString("name"),
            rateBp = rs.getInt("rate_bp"),
            assetAccount = ref("aa"),
            accumulatedAccount = ref("ac"),
            expenseAccount = ref("ae"),
            active = rs.getBoolean("active"),
            assetCount = rs.getLong("asset_count"),
            version = rs.getLong("version"),
        )
    }
}

/** UC-AST-001. */
@RestController
@Tag(name = "AST")
internal class FixedAssetClassController(
    private val classes: FixedAssetClassService,
) {
    // UC-AST-001: unpaged; filter active; sortable by code and name, by code by default.
    private val listSpec =
        ListSpec(sortable = setOf("code", "name"), defaultSort = listOf(SortKey("code")), filters = setOf(ACTIVE), paged = false)

    @RequiresPermission(AstPermissions.FIXED_ASSET_READ)
    @GetMapping("/api/v1/fixed-asset-classes")
    @Operation(operationId = "listFixedAssetClasses", summary = "UC-AST-001: List asset classes, rates and accounts")
    @Parameter(name = ACTIVE, `in` = ParameterIn.QUERY, schema = Schema(type = "boolean"))
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`code`, `name`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<FixedAssetClassResponse> {
        val list = listSpec.parse(request.parameterMap)
        val active =
            list.filter(ACTIVE).let { values ->
                when {
                    values.isEmpty() -> null
                    values.size == 1 && values[0] in setOf("true", "false") -> values[0] == "true"
                    else -> throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to ACTIVE))
                }
            }
        return classes.list(list, active)
    }

    private companion object {
        const val ACTIVE = "active"
    }
}
