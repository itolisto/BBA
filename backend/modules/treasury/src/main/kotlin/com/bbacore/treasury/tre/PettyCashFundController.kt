package com.bbacore.treasury.tre

import com.bbacore.kernel.SortKey
import com.bbacore.ledger.api.AccountHolds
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
import com.bbacore.platform.api.tenant.TenantContext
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
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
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

/** UC-TRE-032..035: the petty-cash funds (BR-TRE-019, slice 14c-3). */
@RestController
@RequestMapping("/api/v1/petty-cash-funds")
@Tag(name = "TRE")
internal class PettyCashFundController(
    private val funds: PettyCashFundService,
    private val idempotency: Idempotency,
) {
    // UC-TRE-032: offset paging, default `name` (then the id).
    private val listSpec =
        ListSpec(
            sortable = setOf("name", "amount"),
            defaultSort = listOf(SortKey("name")),
            filters = setOf(STATUS, CUSTODIAN),
        )

    @RequiresPermission(PettyCashPermissions.READ)
    @GetMapping
    @Operation(operationId = "listPettyCashFunds", summary = "UC-TRE-032: List the petty-cash funds with their ledger balance")
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, schema = Schema(implementation = PettyCashFundStatus::class))
    @Parameter(name = CUSTODIAN, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`name`, `amount`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<PettyCashFundResponse> {
        val list = listSpec.parse(request.parameterMap)
        val status =
            list.filter(STATUS).let { values ->
                if (values.size > 1) throw invalid(STATUS)
                values.firstOrNull()?.let { v -> PettyCashFundStatus.entries.firstOrNull { it.name == v } ?: throw invalid(STATUS) }
            }
        val custodian =
            list.filter(CUSTODIAN).let { values ->
                if (values.size > 1) throw invalid(CUSTODIAN)
                values.firstOrNull()?.let { JsonBody.parseUuid(it) ?: throw invalid(CUSTODIAN) }
            }
        return funds.list(list, status, custodian)
    }

    @RequiresPermission(PettyCashPermissions.READ)
    @GetMapping("/{id}")
    @Operation(operationId = "getPettyCashFund", summary = "UC-TRE-033: See a petty-cash fund")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<PettyCashFundResponse> = answer(funds.get(uuid(id)))

    @RequiresPermission(PettyCashPermissions.CONFIGURE)
    @PostMapping
    @Operation(
        operationId = "createPettyCashFund",
        summary = "UC-TRE-034: Create a petty-cash fund",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The new fund",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = PettyCashFundResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PettyCashFundRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val values = read(body, create = true)
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val created = funds.create(values, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(PettyCashPermissions.CONFIGURE)
    @PatchMapping("/{id}")
    @Operation(operationId = "updatePettyCashFund", summary = "UC-TRE-035: Change a petty-cash fund or close it")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = PettyCashFundRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"3\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<PettyCashFundResponse> {
        val fundId = uuid(id)
        val version = IfMatch.parse(ifMatch)
        return answer(funds.update(fundId, version, read(body, create = false), session))
    }

    /** UC-TRE-034 E2, UC-TRE-035 E2: on a create every field but `status` is required; on a change the account and branch are unknown. */
    private fun read(
        body: JsonNode?,
        create: Boolean,
    ): PettyCashFundValues {
        val accepted =
            if (create) {
                arrayOf(NAME, ACCOUNT_ID, BRANCH_ID, CUSTODIAN_USER_ID, AMOUNT)
            } else {
                arrayOf(NAME, CUSTODIAN_USER_ID, AMOUNT, STATUS_FIELD)
            }
        val fields = JsonBody.of(body, *accepted)
        val extra = mutableListOf<FieldError>()
        val name =
            if (create) {
                fields.string(NAME, required = true, maxLength = MAX_NAME, trim = true, singleLine = true)
            } else {
                fields.patchString(NAME, nullable = false, maxLength = MAX_NAME, trim = true, singleLine = true)?.value
            }
        val account = if (create) fields.uuid(ACCOUNT_ID) else null
        val branch = if (create) fields.uuid(BRANCH_ID) else null
        val custodian = if (create || fields.has(CUSTODIAN_USER_ID)) fields.uuid(CUSTODIAN_USER_ID) else null
        val amount = if (create || fields.has(AMOUNT)) fields.integer(AMOUNT, 1, MAX_AMOUNT) else null
        val status =
            if (!create && fields.has(STATUS_FIELD)) {
                fields.string(STATUS_FIELD, required = true, maxLength = 20)?.let { value ->
                    if (value != PettyCashFundStatus.CERRADO.name) {
                        extra +=
                            FieldError(
                                STATUS_FIELD,
                                FieldErrorCode.NOT_ALLOWED_VALUE,
                                mapOf(
                                    "allowed" to listOf(PettyCashFundStatus.CERRADO.name),
                                ),
                            )
                        null
                    } else {
                        PettyCashFundStatus.CERRADO
                    }
                }
            } else {
                null
            }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return PettyCashFundValues(name, account, branch, custodian, amount, status)
    }

    private fun answer(fund: PettyCashFundResponse): ResponseEntity<PettyCashFundResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(fund.version)).body(fund)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/petty-cash-funds"
        const val STATUS = "status"
        const val STATUS_FIELD = "status"
        const val CUSTODIAN = "custodian"
        const val NAME = "name"
        const val ACCOUNT_ID = "accountId"
        const val BRANCH_ID = "branchId"
        const val CUSTODIAN_USER_ID = "custodianUserId"
        const val AMOUNT = "amount"
        const val MAX_NAME = 120
        const val MAX_AMOUNT = 1_000_000_000_000L
    }
}

/**
 * BR-TRE-005 as widened, BR-TRE-007: a petty-cash fund holds its cash account, so no system role names it (UC-COA-007 E6), whatever
 * the role. The ledger asks before a role names an account; the database refuses a role's account too (`system_account_fund_guard`).
 */
@Component
internal class PettyCashFundHoldsAccounts(
    private val jdbc: JdbcClient,
) : AccountHolds {
    override fun holder(
        role: String,
        accountId: UUID,
    ): String? = if (heldAmong(role, listOf(accountId)).isNotEmpty()) "PETTY_CASH_FUND" else null

    override fun heldAmong(
        role: String,
        accountIds: Collection<UUID>,
    ): Set<UUID> {
        if (accountIds.isEmpty()) return emptySet()
        return jdbc
            .sql("SELECT account_id FROM petty_cash_fund WHERE tenant_id = :tenant AND account_id IN (:ids) ORDER BY account_id")
            .param("tenant", TenantContext.require())
            .param("ids", accountIds.toSet())
            .query { rs, _ -> rs.getObject("account_id", UUID::class.java) }
            .list()
            .toSet()
    }
}
