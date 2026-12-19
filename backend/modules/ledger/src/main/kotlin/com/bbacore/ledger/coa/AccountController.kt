package com.bbacore.ledger.coa

import com.bbacore.kernel.SortKey
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.platform.api.error.AccessErrorCode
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
    @field:Schema(description = "BR-COA-009: why the account was inactivated; null while active and for an account a seed inactivated")
    val statusReason: String?,
    val currency: String,
    @field:Schema(description = "OFFICIAL: an account of the official catalogue; COMPANY: one the company added (UC-COA-005)")
    val origin: AccountOrigin,
    val budgetable: Boolean,
    val requireCostCenter: Boolean,
    val requireBusinessLine: Boolean,
    val requireProject: Boolean,
    @field:Schema(description = "BR-DIM-002: the cost centre a new line on the account starts with, as it is now; null for none")
    val defaultCostCenter: DimensionRef?,
    @field:Schema(description = "BR-DIM-002: the business line a new line on the account starts with; null for none")
    val defaultBusinessLine: DimensionRef?,
    @field:Schema(description = "BR-DIM-002: the project a new line on the account starts with; null for none")
    val defaultProject: DimensionRef?,
    @field:Schema(
        description = "BR-COA-008: the kind of partner a manual entry's line on the account names; null for none",
        allowableValues = ["CUSTOMER", "SUPPLIER", "EMPLOYEE"],
    )
    val partnerKind: String?,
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
            defaults: Map<DimensionKind, Map<UUID, DimensionRef>>,
        ) = AccountResponse(
            id = account.id,
            code = account.code,
            name = account.name,
            parentId = account.parentId,
            level = account.level,
            family = account.family,
            role = account.role,
            status = account.status,
            statusReason = account.statusReason,
            currency = account.currency,
            origin = account.origin,
            budgetable = account.budgetable,
            requireCostCenter = account.requireCostCenter,
            requireBusinessLine = account.requireBusinessLine,
            requireProject = account.requireProject,
            defaultCostCenter = account.defaultCostCenterId?.let { defaults[DimensionKind.COST_CENTER]?.get(it) },
            defaultBusinessLine = account.defaultBusinessLineId?.let { defaults[DimensionKind.BUSINESS_LINE]?.get(it) },
            defaultProject = account.defaultProjectId?.let { defaults[DimensionKind.PROJECT]?.get(it) },
            partnerKind = account.partnerKind,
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

/** The body of `POST /accounts`, for the OpenAPI document (UC-COA-005). */
internal data class AccountCreateRequest(
    @field:Schema(description = "The grouping account the new one goes under")
    val parentId: UUID,
    @field:Schema(description = "The parent's code followed by the digits of the next level", pattern = "^[0-9]+$", maxLength = 9)
    val code: String,
    @field:Schema(maxLength = 200)
    val name: String,
    @field:Schema(description = "BR-COA-004, UC-COA-005 A4: only for a posting account; any of the six settings needs `account.update` too")
    val requireCostCenter: Boolean? = null,
    val requireBusinessLine: Boolean? = null,
    val requireProject: Boolean? = null,
    @field:Schema(description = "An active cost centre (BR-DIM-002)")
    val defaultCostCenterId: UUID? = null,
    @field:Schema(description = "An active business line (BR-DIM-002)")
    val defaultBusinessLineId: UUID? = null,
    @field:Schema(description = "An active project (BR-DIM-002)")
    val defaultProjectId: UUID? = null,
    @field:Schema(
        description = "GROUP or POSTING: named only in a company with its own chart (scheme OWN); an unknown field otherwise",
        allowableValues = ["GROUP", "POSTING"],
        nullable = true,
    )
    val role: String? = null,
)

/** The body of `POST /accounts/{id}/deactivate`, for the OpenAPI document (UC-COA-008). */
internal data class AccountDeactivateRequest(
    @field:Schema(description = "Why the account is inactivated", maxLength = 500)
    val reason: String,
)

/** The body of `PATCH /accounts/{id}`, for the OpenAPI document: a merge patch, send only what changes. */
internal data class AccountPatchRequest(
    val budgetable: Boolean?,
    val requireCostCenter: Boolean?,
    val requireBusinessLine: Boolean?,
    val requireProject: Boolean?,
    @field:Schema(description = "An active cost centre, or null for none")
    val defaultCostCenterId: UUID?,
    @field:Schema(description = "An active business line, or null for none")
    val defaultBusinessLineId: UUID?,
    @field:Schema(description = "An active project, or null for none")
    val defaultProjectId: UUID?,
    @field:Schema(
        description = "BR-COA-008: the kind of partner a manual entry's line on the account must name, or null for none",
        allowableValues = ["CUSTOMER", "SUPPLIER", "EMPLOYEE"],
    )
    val partnerKind: String?,
)

@RestController
@RequestMapping("/api/v1")
@Tag(name = "COA")
internal class AccountController(
    private val accounts: AccountService,
    private val idempotency: Idempotency,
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

    @RequiresPermission(CoaPermissions.ACCOUNT_CREATE)
    @PostMapping("/accounts")
    @Operation(
        operationId = "createAccount",
        summary = "UC-COA-005: Create a sub-account",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new account",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = AccountResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AccountCreateRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        // BR-COA-006: an `OWN` company's account names its role; a `V41` company's follows from the level and `role` is unknown there.
        val own = accounts.ownChart()
        val fields =
            if (own) {
                JsonBody.of(
                    body,
                    PARENT_ID,
                    CODE,
                    NAME,
                    ROLE,
                    *SETTINGS,
                )
            } else {
                JsonBody.of(body, PARENT_ID, CODE, NAME, *SETTINGS)
            }
        val parentId = fields.uuid(PARENT_ID)
        val role =
            if (own) {
                fields.string(ROLE, required = true, maxLength = ROLE_LENGTH, pattern = ROLES)?.let(AccountRole::valueOf)
            } else {
                null
            }
        val code = fields.string(CODE, required = true, maxLength = CODE_LENGTH, pattern = DIGITS)
        val name = fields.string(NAME, required = true, maxLength = NAME_LENGTH, trim = true, singleLine = true)
        // A4: a flag is true or false (a `null` is REQUIRED); a default is an id, or null for none.
        val settings =
            CreationSettings(
                requireCostCenter = fields.patchBoolean(REQUIRE_COST_CENTER) ?: false,
                requireBusinessLine = fields.patchBoolean(REQUIRE_BUSINESS_LINE) ?: false,
                requireProject = fields.patchBoolean(REQUIRE_PROJECT) ?: false,
                defaultCostCenterId = fields.optionalUuid(DEFAULT_COST_CENTER_ID),
                defaultBusinessLineId = fields.optionalUuid(DEFAULT_BUSINESS_LINE_ID),
                defaultProjectId = fields.optionalUuid(DEFAULT_PROJECT_ID),
            )
        fields.validate() // E5
        // E9: any of the six settings, whatever its value, is `account.update`'s (UC-COA-004); checked before the parent is read.
        val settingsSent = SETTINGS.any { fields.has(it) }
        if (settingsSent && CoaPermissions.ACCOUNT_UPDATE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to CoaPermissions.ACCOUNT_UPDATE))
        }
        return idempotency
            .run(key, "POST", "/api/v1/accounts", body, session.userId) {
                val created =
                    accounts.create(
                        CreateAccountCommand(checkNotNull(parentId), checkNotNull(code), checkNotNull(name), role, settings, settingsSent),
                        session,
                    )
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "/api/v1/accounts/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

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
        val fields =
            JsonBody.of(
                body,
                "budgetable",
                "requireCostCenter",
                "requireBusinessLine",
                "requireProject",
                "defaultCostCenterId",
                "defaultBusinessLineId",
                "defaultProjectId",
                PARTNER_KIND,
            )
        // BR-COA-008: one of the kinds, or null to clear it.
        val partnerKind = fields.patchString(PARTNER_KIND, nullable = true, maxLength = KIND_LENGTH)
        val badKind = partnerKind?.value != null && partnerKind.value !in PARTNER_KINDS
        val patch =
            AccountSettingsPatch(
                budgetable = fields.patchBoolean("budgetable"),
                requireCostCenter = fields.patchBoolean("requireCostCenter"),
                requireBusinessLine = fields.patchBoolean("requireBusinessLine"),
                requireProject = fields.patchBoolean("requireProject"),
                defaultCostCenterId = fields.patchUuid("defaultCostCenterId"),
                defaultBusinessLineId = fields.patchUuid("defaultBusinessLineId"),
                defaultProjectId = fields.patchUuid("defaultProjectId"),
                partnerKind = partnerKind,
            )
        val extra =
            if (badKind) {
                listOf(
                    FieldError(PARTNER_KIND, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to PARTNER_KINDS)),
                )
            } else {
                emptyList()
            }
        try {
            fields.validate() // E4
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return withEtag(accounts.updateSettings(id, expectedVersion, patch, session))
    }

    @RequiresPermission(CoaPermissions.ACCOUNT_UPDATE)
    @PostMapping("/accounts/{id}/deactivate")
    @Operation(operationId = "deactivateAccount", summary = "UC-COA-008: Inactivate an account")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AccountDeactivateRequest::class))])
    fun deactivate(
        @PathVariable id: UUID,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AccountResponse> {
        val expectedVersion = IfMatch.parse(ifMatch)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = REASON_LENGTH, trim = true, singleLine = true)
        fields.validate()
        return withEtag(accounts.deactivate(id, expectedVersion, checkNotNull(reason), session))
    }

    @RequiresPermission(CoaPermissions.ACCOUNT_UPDATE)
    @PostMapping("/accounts/{id}/reactivate")
    @Operation(operationId = "reactivateAccount", summary = "UC-COA-009: Reactivate an account")
    fun reactivate(
        @PathVariable id: UUID,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AccountResponse> = withEtag(accounts.reactivate(id, IfMatch.parse(ifMatch), session))

    private fun withEtag(account: AccountResponse): ResponseEntity<AccountResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(account.version)).body(account)

    private companion object {
        const val FAMILY = "family"
        const val PARENT_ID = "parentId"
        const val CODE = "code"
        const val NAME = "name"
        const val REQUIRE_COST_CENTER = "requireCostCenter"
        const val REQUIRE_BUSINESS_LINE = "requireBusinessLine"
        const val REQUIRE_PROJECT = "requireProject"
        const val DEFAULT_COST_CENTER_ID = "defaultCostCenterId"
        const val DEFAULT_BUSINESS_LINE_ID = "defaultBusinessLineId"
        const val DEFAULT_PROJECT_ID = "defaultProjectId"
        val SETTINGS =
            arrayOf(
                REQUIRE_COST_CENTER,
                REQUIRE_BUSINESS_LINE,
                REQUIRE_PROJECT,
                DEFAULT_COST_CENTER_ID,
                DEFAULT_BUSINESS_LINE_ID,
                DEFAULT_PROJECT_ID,
            )
        const val ROLE = "role"
        const val ROLE_LENGTH = 7
        val ROLES = Regex("GROUP|POSTING")
        const val CODE_LENGTH = 9
        const val NAME_LENGTH = 200
        const val REASON = "reason"
        const val REASON_LENGTH = 500
        const val PARTNER_KIND = "partnerKind"
        const val KIND_LENGTH = 20
        val PARTNER_KINDS = listOf("CUSTOMER", "SUPPLIER", "EMPLOYEE")
        val DIGITS = Regex("[0-9]+")
    }
}
