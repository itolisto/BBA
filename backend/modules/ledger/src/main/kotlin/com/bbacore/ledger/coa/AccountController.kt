package com.bbacore.ledger.coa

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** One account as the API returns it (UC-COA-002, 003, 004). */
internal data class AccountResponse(
    val id: UUID,
    val code: String,
    val name: String,
    /** Null only for the six one-digit roots. */
    val parentId: UUID?,
    /** 1 to 6, from the code length 1, 2, 3, 5, 7, 9 (BR-COA-001). */
    val level: Int,
    val family: AccountFamily,
    val role: AccountRole,
    val status: AccountStatus,
    val currency: String,
    val budgetable: Boolean,
    val requireCostCenter: Boolean,
    val requireBusinessLine: Boolean,
    val requireProject: Boolean,
    @field:Schema(description = "The official catalogue's note on the account, in words; null for most accounts")
    val sourceNote: String?,
    @field:Schema(
        description = "The journal lines on this account, posted or voided, reversals included, in every period; 0 for a grouping account",
    )
    val lineCount: Long,
    val version: Long,
    val createdAt: Instant,
    /** Null for accounts loaded with the tenant's chart. */
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
) {
    companion object {
        fun of(
            account: Account,
            lineCount: Long,
        ) = AccountResponse(
            id = account.id,
            code = account.code,
            name = account.name,
            parentId = account.parentId,
            level = account.level,
            family = account.family,
            role = account.role,
            status = account.status,
            currency = account.currency,
            budgetable = account.budgetable,
            requireCostCenter = account.requireCostCenter,
            requireBusinessLine = account.requireBusinessLine,
            requireProject = account.requireProject,
            sourceNote = account.sourceNote,
            lineCount = lineCount,
            version = account.version,
            createdAt = account.createdAt,
            createdBy = account.createdBy,
            updatedAt = account.updatedAt,
            updatedBy = account.updatedBy,
        )
    }
}

/** One drawer of the chart with its counts (UC-COA-001). */
internal data class AccountFamilyResponse(
    val family: AccountFamily,
    val digit: String,
    val accountCount: Int,
    val postingAccountCount: Int,
)

/** The body of `PATCH /accounts/{id}`, for the OpenAPI document: a merge patch, send only what changes. */
internal data class AccountPatchRequest(
    val budgetable: Boolean?,
    val requireCostCenter: Boolean?,
    val requireBusinessLine: Boolean?,
    val requireProject: Boolean?,
)

@RestController
@RequestMapping("/api/v1")
@Tag(name = "COA")
internal class AccountController(
    private val accounts: AccountService,
) {
    // UC-COA-001: six fixed items, so no paging; sortable by `digit` only.
    private val familiesSpec = ListSpec(sortable = setOf("digit"), defaultSort = listOf(SortKey("digit")), paged = false)

    // UC-COA-002: offset paging, filter `family` (repeatable), sortable by `code` only.
    private val accountsSpec = ListSpec(sortable = setOf("code"), defaultSort = listOf(SortKey("code")), filters = setOf(FAMILY))

    @RequiresPermission(CoaPermissions.ACCOUNT_READ)
    @GetMapping("/account-families")
    @Operation(operationId = "listAccountFamilies", summary = "UC-COA-001: List account families with their counts")
    @Parameter(name = "sort", `in` = ParameterIn.QUERY, description = "`digit` or `-digit`", schema = Schema(type = "string"))
    fun families(request: HttpServletRequest): ListResponse<AccountFamilyResponse> =
        accounts.families(familiesSpec.parse(request.parameterMap))

    @RequiresPermission(CoaPermissions.ACCOUNT_READ)
    @GetMapping("/accounts")
    @Operation(operationId = "listAccounts", summary = "UC-COA-002: List the accounts of a family")
    @Parameter(
        name = FAMILY,
        `in` = ParameterIn.QUERY,
        description = "Repeatable. Omitted means the whole chart.",
        array = ArraySchema(schema = Schema(implementation = AccountFamily::class)),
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
    fun list(request: HttpServletRequest): ListResponse<AccountResponse> {
        val list = accountsSpec.parse(request.parameterMap)
        val families =
            list.filter(FAMILY).map { value ->
                AccountFamily.entries.firstOrNull { it.name == value }
                    ?: throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to FAMILY))
            }
        return accounts.list(list, families)
    }

    @RequiresPermission(CoaPermissions.ACCOUNT_READ)
    @GetMapping("/accounts/{id}")
    @Operation(operationId = "getAccount", summary = "UC-COA-003: Get one account")
    fun get(
        @PathVariable id: UUID,
    ): ResponseEntity<AccountResponse> = withEtag(accounts.get(id))

    @RequiresPermission(CoaPermissions.ACCOUNT_UPDATE)
    @PatchMapping("/accounts/{id}")
    @Operation(operationId = "updateAccount", summary = "UC-COA-004: Update an account's control settings")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AccountPatchRequest::class))])
    fun update(
        @PathVariable id: UUID,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AccountResponse> {
        val expectedVersion = IfMatch.parse(ifMatch) // E3
        val fields = JsonBody.of(body, "budgetable", "requireCostCenter", "requireBusinessLine", "requireProject")
        val patch =
            AccountSettingsPatch(
                budgetable = fields.patchBoolean("budgetable"),
                requireCostCenter = fields.patchBoolean("requireCostCenter"),
                requireBusinessLine = fields.patchBoolean("requireBusinessLine"),
                requireProject = fields.patchBoolean("requireProject"),
            )
        fields.validate() // E4
        return withEtag(accounts.updateSettings(id, expectedVersion, patch, session))
    }

    private fun withEtag(account: AccountResponse): ResponseEntity<AccountResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(account.version)).body(account)

    private companion object {
        const val FAMILY = "family"
    }
}
