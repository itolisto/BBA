package com.bbacore.ledger.coa

import com.bbacore.kernel.SortKey
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.ConsumptionAccounts
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.list.PageInfo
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
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** One account as a form's picker needs it (UC-COA-010): no version, balance, line count, parent, status or origin. */
internal data class AccountLookupResponse(
    val id: UUID,
    val code: String,
    val name: String,
    val family: AccountFamily,
    @field:Schema(description = "BR-COA-007: the system roles naming the account; zero or one element today")
    val systemRoles: List<String>,
    val requireCostCenter: Boolean,
    val requireBusinessLine: Boolean,
    val requireProject: Boolean,
    @field:Schema(description = "BR-DIM-002: the cost centre a new line on the account starts with, with its `active` flag; null for none")
    val defaultCostCenter: DimensionRef?,
    val defaultBusinessLine: DimensionRef?,
    val defaultProject: DimensionRef?,
)

/** The filters of UC-COA-010, already checked by the controller. */
internal data class AccountLookupFilter(
    val systemRoles: List<String>,
    val ids: List<UUID>,
    val consumption: Boolean,
    val families: List<AccountFamily>,
    val text: String?,
) {
    /** BR-AUTH-017: the question a holder of `account.lookup` alone must ask (E2). */
    val targeted: Boolean get() = systemRoles.isNotEmpty() || ids.isNotEmpty() || consumption
}

/** UC-COA-010: `account.lookup` or `account.read` opens it; the service decides, so the endpoint is open to any session (E1). */
@RestController
@RequestMapping("/api/v1")
@Tag(name = "COA")
internal class AccountLookupController(
    private val lookup: AccountLookupService,
) {
    private val spec =
        ListSpec(sortable = setOf("code"), defaultSort = listOf(SortKey("code")), filters = setOf(SYSTEM_ROLE, ID, PURPOSE, FAMILY, Q))

    @AuthenticatedOnly
    @GetMapping("/account-lookup")
    @Operation(
        operationId = "lookupAccounts",
        summary = "UC-COA-010: Look up active posting accounts for a form's pickers (account.lookup or account.read)",
    )
    @Parameter(
        name = SYSTEM_ROLE,
        `in` = ParameterIn.QUERY,
        description = "Repeatable (OR): the account that holds each system role (BR-COA-007)",
        array = ArraySchema(schema = Schema(type = "string")),
    )
    @Parameter(
        name = ID,
        `in` = ParameterIn.QUERY,
        description = "Repeatable (OR), at most 100: the accounts a document names",
        array = ArraySchema(schema = Schema(type = "string", format = "uuid")),
    )
    @Parameter(
        name = PURPOSE,
        `in` = ParameterIn.QUERY,
        description = "`CONSUMPTION`: the accounts BR-INV-032's test allows",
        schema = Schema(type = "string", allowableValues = ["CONSUMPTION"]),
    )
    @Parameter(
        name = FAMILY,
        `in` = ParameterIn.QUERY,
        description = "Repeatable. Only narrows a targeted question for a holder of `account.lookup` alone.",
        array = ArraySchema(schema = Schema(implementation = AccountFamily::class)),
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
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<AccountLookupResponse> {
        val readsChart = lookup.checkPermission(session) // E1, before anything is read or validated
        val list = spec.parse(request.parameterMap)
        val filter = filter(list)
        if (!readsChart && !filter.targeted) { // E2, after E3
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to CoaPermissions.ACCOUNT_READ))
        }
        return lookup.lookup(list, filter)
    }

    private fun filter(list: ListRequest): AccountLookupFilter {
        val roles =
            list.filter(SYSTEM_ROLE).map { value ->
                SystemRole.entries.firstOrNull { it.name == value }?.name ?: throw invalid(SYSTEM_ROLE)
            }
        val ids = list.filter(ID).map { JsonBody.parseUuid(it) ?: throw invalid(ID) }
        if (ids.size > MAX_IDS) throw invalid(ID)
        val purposes = list.filter(PURPOSE)
        if (purposes.size > 1 || purposes.any { it != CONSUMPTION }) throw invalid(PURPOSE)
        val families =
            list.filter(FAMILY).map { value -> AccountFamily.entries.firstOrNull { it.name == value } ?: throw invalid(FAMILY) }
        val texts = list.filter(Q)
        if (texts.size > 1) throw invalid(Q)
        val text =
            texts.singleOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.also {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
            }
        return AccountLookupFilter(roles.distinct(), ids.distinct(), purposes.isNotEmpty(), families.distinct(), text)
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val SYSTEM_ROLE = "systemRole"
        const val ID = "id"
        const val PURPOSE = "purpose"
        const val FAMILY = "family"
        const val Q = "q"
        const val CONSUMPTION = "CONSUMPTION"
        const val MAX_IDS = 100
        const val MAX_Q = 50
    }
}

/** UC-COA-010. One transaction bound to the session's tenant; plain SQL, one company's accounts (about 364 rows). */
@Service
internal class AccountLookupService(
    private val jdbc: JdbcClient,
    private val dimensions: Dimensions,
    private val accounts: Accounts,
    private val consumption: ConsumptionAccounts,
) {
    private class Row(
        val id: UUID,
        val code: String,
        val name: String,
        val family: AccountFamily,
        val systemRoles: List<String>,
        val requireCostCenter: Boolean,
        val requireBusinessLine: Boolean,
        val requireProject: Boolean,
        val defaultCostCenterId: UUID?,
        val defaultBusinessLineId: UUID?,
        val defaultProjectId: UUID?,
    )

    /**
     * E1: the session holds `account.lookup` or `account.read`, else `403` naming the lookup code. Answers whether it holds
     * `account.read`, which lifts the targeted-question check of E2.
     */
    fun checkPermission(session: CurrentSession): Boolean {
        val reads = CoaPermissions.ACCOUNT_READ in session.permissions
        if (!reads && CoaPermissions.ACCOUNT_LOOKUP !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to CoaPermissions.ACCOUNT_LOOKUP))
        }
        return reads
    }

    @Transactional(readOnly = true)
    fun lookup(
        request: ListRequest,
        filter: AccountLookupFilter,
    ): ListResponse<AccountLookupResponse> {
        val rows =
            if (filter.consumption) {
                // A3: the candidate set is read whole, BR-INV-032's test takes out what the request would refuse, then the page is cut,
                // so `hasNext` is right. Deliberate: one company's chart is a few hundred accounts, and a family filter here would repeat
                // part of the test (it has one home, `ConsumptionAccounts`).
                val candidates = fetch(request, filter, paged = false)
                val refused = consumption.refusals(accounts.find(candidates.map { it.id }).values)
                candidates.filter { it.id !in refused }.drop(request.offset).take(request.size + 1)
            } else {
                fetch(request, filter, paged = true)
            }
        val page = rows.take(request.size)
        val defaults =
            dimensions.findAll(
                mapOf(
                    DimensionKind.COST_CENTER to page.mapNotNull { it.defaultCostCenterId },
                    DimensionKind.BUSINESS_LINE to page.mapNotNull { it.defaultBusinessLineId },
                    DimensionKind.PROJECT to page.mapNotNull { it.defaultProjectId },
                ),
            )
        val items =
            page.map {
                AccountLookupResponse(
                    id = it.id,
                    code = it.code,
                    name = it.name,
                    family = it.family,
                    systemRoles = it.systemRoles,
                    requireCostCenter = it.requireCostCenter,
                    requireBusinessLine = it.requireBusinessLine,
                    requireProject = it.requireProject,
                    defaultCostCenter = it.defaultCostCenterId?.let { id -> defaults[DimensionKind.COST_CENTER]?.get(id) },
                    defaultBusinessLine = it.defaultBusinessLineId?.let { id -> defaults[DimensionKind.BUSINESS_LINE]?.get(id) },
                    defaultProject = it.defaultProjectId?.let { id -> defaults[DimensionKind.PROJECT]?.get(id) },
                )
            }
        return ListResponse(items, PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** Step 5 and 6: active posting accounts matching every filter, by code (as text) then id. */
    private fun fetch(
        request: ListRequest,
        filter: AccountLookupFilter,
        paged: Boolean,
    ): List<Row> {
        val where = StringBuilder("a.tenant_id = :tenant AND a.status = 'ACTIVE' AND a.role = 'POSTING'")
        if (filter.systemRoles.isNotEmpty()) {
            where.append(
                " AND EXISTS (SELECT 1 FROM system_account s WHERE s.tenant_id = a.tenant_id AND s.account_id = a.id " +
                    "AND s.role = ANY(:roles))",
            )
        }
        if (filter.ids.isNotEmpty()) where.append(" AND a.id = ANY(:ids)")
        if (filter.families.isNotEmpty()) where.append(" AND a.family = ANY(:families)")
        filter.text?.let {
            where.append(
                " AND (a.code LIKE :contains ESCAPE '\\' OR translate(lower(a.name), 'áéíóúü', 'aeiouu') LIKE :contains ESCAPE '\\')",
            )
        }
        val direction = if (request.sort.single().descending) "DESC" else "ASC"
        val limit = if (paged) " LIMIT :limit OFFSET :offset" else ""
        var statement =
            jdbc
                .sql(
                    "SELECT a.id, a.code, a.name, a.family, a.require_cost_center, a.require_business_line, a.require_project, " +
                        "a.default_cost_center_id, a.default_business_line_id, a.default_project_id, " +
                        "ARRAY(SELECT s.role FROM system_account s WHERE s.tenant_id = a.tenant_id AND s.account_id = a.id " +
                        "ORDER BY s.role) AS system_roles " +
                        "FROM account a WHERE $where ORDER BY a.code $direction, a.id ASC$limit",
                ).param("tenant", TenantContext.require())
        if (filter.systemRoles.isNotEmpty()) statement = statement.param("roles", SqlArrayValue("text", *filter.systemRoles.toTypedArray()))
        if (filter.ids.isNotEmpty()) statement = statement.param("ids", SqlArrayValue("uuid", *filter.ids.toTypedArray()))
        if (filter.families.isNotEmpty()) {
            statement = statement.param("families", SqlArrayValue("text", *filter.families.map { it.name }.toTypedArray()))
        }
        filter.text?.let { statement = statement.param("contains", "%${escapeLike(fold(it))}%") }
        if (paged) statement = statement.param("limit", request.size + 1).param("offset", request.offset)
        return statement
            .query { rs, _ ->
                Row(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("code"),
                    rs.getString("name"),
                    AccountFamily.valueOf(rs.getString("family")),
                    (rs.getArray("system_roles").array as Array<*>).map { it as String },
                    rs.getBoolean("require_cost_center"),
                    rs.getBoolean("require_business_line"),
                    rs.getBoolean("require_project"),
                    rs.getObject("default_cost_center_id", UUID::class.java),
                    rs.getObject("default_business_line_id", UUID::class.java),
                    rs.getObject("default_project_id", UUID::class.java),
                )
            }.list()
    }

    private fun fold(text: String): String =
        text
            .lowercase()
            .map {
                when (it) {
                    'á' -> 'a'
                    'é' -> 'e'
                    'í' -> 'i'
                    'ó' -> 'o'
                    'ú', 'ü' -> 'u'
                    else -> it
                }
            }.joinToString("")

    private fun escapeLike(text: String): String = text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
}
