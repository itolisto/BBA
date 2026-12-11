package com.bbacore.sales.pos

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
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
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

@RestController
@Tag(name = "POS")
internal class CashSessionController(
    private val service: CashSessionService,
    private val idempotency: Idempotency,
) {
    // UC-POS-001: offset paging, default `-openedAt` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("openedAt", "number"),
            defaultSort = listOf(SortKey("openedAt", descending = true)),
            filters = setOf(BRANCH_ID, CASHIER_ID, STATUS, FROM, TO, MINE, DEPOSIT_ID, CORRECTION_ID, TERMINAL_ID, SHORTAGE_BEARER),
        )

    // ---- UC-POS-001, UC-POS-002 -----------------------------------------------------------------------------------------------

    @AuthenticatedOnly
    @GetMapping(PATH)
    @Operation(
        operationId = "listCashSessions",
        summary = "UC-POS-001: List cash sessions (every session with cash.read, one's own with cash.operate)",
    )
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = CASHIER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = CashSessionStatus::class)))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Opening date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Opening date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(name = MINE, `in` = ParameterIn.QUERY, description = "`true`: the caller's own sessions", schema = Schema(type = "boolean"))
    @Parameter(
        name = DEPOSIT_ID,
        `in` = ParameterIn.QUERY,
        description = "The session that holds this deposit (the journal entry of a deposit links to it)",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = CORRECTION_ID,
        `in` = ParameterIn.QUERY,
        description = "The session that holds this deposit correction (the journal entry of a correction links to it)",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = TERMINAL_ID,
        `in` = ParameterIn.QUERY,
        description = "The sessions opened on this terminal (slice 15b)",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = SHORTAGE_BEARER,
        `in` = ParameterIn.QUERY,
        description = "The CERRADA sessions whose shortage this party bears (slice 15b stage 4, BR-POS-013)",
        schema = Schema(implementation = ShortageBearer::class),
    )
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`openedAt`, `number`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): CashSessionListResponse {
        val list = listSpec.parse(request.parameterMap)
        val branch = single(list, BRANCH_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BRANCH_ID) }
        val cashier = single(list, CASHIER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(CASHIER_ID) }
        val statuses =
            list.filter(STATUS).map { value -> CashSessionStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val mine =
            when (single(list, MINE)) {
                null, "false" -> false
                "true" -> true
                else -> throw invalid(MINE)
            }
        val deposit = single(list, DEPOSIT_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(DEPOSIT_ID) }
        val correction = single(list, CORRECTION_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(CORRECTION_ID) }
        val terminal = single(list, TERMINAL_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(TERMINAL_ID) }
        val bearer =
            single(list, SHORTAGE_BEARER)?.let { value ->
                ShortageBearer.entries.firstOrNull { it.name == value } ?: throw invalid(SHORTAGE_BEARER)
            }
        return service.list(
            list,
            CashSessionFilter(branch, cashier, statuses, from, to, mine, deposit, correction, terminal, bearer),
            session,
        )
    }

    @AuthenticatedOnly
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getCashSession", summary = "UC-POS-002: See a cash session with its documents, deposits and close")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CashSessionResponse> {
        val sessionId = JsonBody.parseUuid(id)
        // E1 before E2: without either code the answer is 403 whether or not the id exists.
        if (PosPermissions.CASH_READ !in session.permissions && PosPermissions.CASH_OPERATE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PosPermissions.CASH_READ))
        }
        val found = service.get(sessionId ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(found.version)).body(found)
    }

    // ---- UC-POS-003 -------------------------------------------------------------------------------------------------------------

    @RequiresPermission(PosPermissions.CASH_OPERATE)
    @PostMapping(PATH)
    @Operation(
        operationId = "openCashSession",
        summary = "UC-POS-003: Open a cash session at a branch with its float",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The session, open",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = CashSessionResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = OpenCashSessionRequest::class))])
    fun open(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        // E2: every fault of the body in one answer; a missing float is 0.
        val fields = JsonBody.of(body, BRANCH_ID, OPENING_FLOAT, TERMINAL_ID)
        val branch = fields.uuid(BRANCH_ID)
        val float = if (body?.get(OPENING_FLOAT)?.takeUnless { it.isNull } == null) 0L else fields.integer(OPENING_FLOAT, 0, MAX_FLOAT)
        val terminal = fields.uuid(TERMINAL_ID)
        fields.validate()
        val command = OpenCommand(checkNotNull(branch), checkNotNull(float), checkNotNull(terminal))
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val created = service.open(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    // ---- UC-POS-004 -------------------------------------------------------------------------------------------------------------

    @RequiresPermission(PosPermissions.CASH_OPERATE)
    @PostMapping("$PATH/{id}/deposits")
    @Operation(
        operationId = "depositCash",
        summary = "UC-POS-004: Deposit cash from one's open session into a bank account, which posts its entry",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The session with the new deposit",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = CashSessionResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CashDepositRequest::class))])
    fun deposit(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val sessionId = uuid(id)
        // E2: every fault of the body in one answer.
        val fields = JsonBody.of(body, BANK_ACCOUNT_ID, AMOUNT, SLIP_REFERENCE)
        val bank = fields.uuid(BANK_ACCOUNT_ID)
        val amount = fields.integer(AMOUNT, 1, MAX_AMOUNT)
        val slip =
            fields.string(SLIP_REFERENCE, required = true, maxLength = MAX_SLIP, trim = true, singleLine = true, pattern = SLIP_FORMAT)
        fields.validate()
        val command = DepositCommand(checkNotNull(bank), checkNotNull(amount), checkNotNull(slip))
        return idempotency
            .run(key, "POST", "$PATH/$sessionId/deposits", body, session.userId) {
                val updated = service.deposit(sessionId, command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/$sessionId", HttpHeaders.ETAG to IfMatch.etag(updated.version)),
                    updated,
                )
            }.toResponseEntity()
    }

    // ---- UC-POS-005 -------------------------------------------------------------------------------------------------------------

    @RequiresPermission(PosPermissions.CASH_OPERATE)
    @PostMapping("$PATH/{id}/close")
    @Operation(
        operationId = "closeCashSession",
        summary = "UC-POS-005: Close one's cash session with the cash counted; a difference posts its entry",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The session, closed",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = CashSessionResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CloseCashSessionRequest::class))])
    fun close(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val sessionId = uuid(id)
        // E2: every fault of the body in one answer (the notes a difference needs are checked under the lock).
        val fields = JsonBody.of(body, COUNTED_CASH, EXPECTED_CASH, NOTES, COST_CENTER_ID, BUSINESS_LINE_ID, PROJECT_ID)
        val counted = fields.integer(COUNTED_CASH, 0, MAX_COUNTED)
        val expected = fields.integer(EXPECTED_CASH, -MAX_EXPECTED, MAX_EXPECTED)
        val notes = fields.string(NOTES, required = false, maxLength = MAX_NOTES, trim = true)
        val costCenter = fields.optionalUuid(COST_CENTER_ID)
        val businessLine = fields.optionalUuid(BUSINESS_LINE_ID)
        val project = fields.optionalUuid(PROJECT_ID)
        fields.validate()
        val version = IfMatch.parse(ifMatch) // E8
        val command = CloseCommand(checkNotNull(counted), checkNotNull(expected), notes, costCenter, businessLine, project)
        return idempotency
            .run(key, "POST", "$PATH/$sessionId/close", body, session.userId) {
                val closed = service.close(sessionId, version, command, session)
                Created(200, mapOf(HttpHeaders.ETAG to IfMatch.etag(closed.version)), closed)
            }.toResponseEntity()
    }

    // ---- UC-POS-007 -------------------------------------------------------------------------------------------------------------

    @RequiresPermission(PosPermissions.CASH_OPERATE)
    @PostMapping("$PATH/{id}/review")
    @Operation(
        operationId = "reviewCashClose",
        summary = "UC-POS-007: Review a close above the limit: confirm posts its difference, reject reopens the session (cash.read too)",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The session, closed or open again",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = CashSessionResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = ReviewCashCloseRequest::class))])
    fun review(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"2\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val sessionId = uuid(id)
        // E8: every fault of the body in one answer.
        val fields = JsonBody.of(body, DECISION, REASON, BEARER)
        val decisionText = fields.string(DECISION, required = true, maxLength = MAX_DECISION)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        val bearerText = fields.string(BEARER, required = false, maxLength = MAX_DECISION)
        val decision = decisionText?.let { text -> ReviewDecision.entries.firstOrNull { it.name == text } }
        val bearer = bearerText?.let { text -> ShortageBearer.entries.firstOrNull { it.name == text } }
        val extra =
            buildList {
                if (decisionText != null && decision == null) {
                    add(
                        FieldError(DECISION, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to ReviewDecision.entries.map { it.name })),
                    )
                }
                // BR-POS-013: a bearer of the two values, and never with a rejection (the shortage's sign is the service's, E8).
                if (bearerText != null && (bearer == null || decision == ReviewDecision.REJECT)) {
                    val allowed = if (decision == ReviewDecision.REJECT) emptyList() else ShortageBearer.entries.map { it.name }
                    add(FieldError(BEARER, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to allowed)))
                }
            }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        val version = IfMatch.parse(ifMatch) // E5
        val command = ReviewCommand(checkNotNull(decision), checkNotNull(reason), bearer)
        return idempotency
            .run(key, "POST", "$PATH/$sessionId/review", body, session.userId) {
                val reviewed = service.review(sessionId, version, command, session)
                Created(200, mapOf(HttpHeaders.ETAG to IfMatch.etag(reviewed.version)), reviewed)
            }.toResponseEntity()
    }

    // ---- UC-POS-006 -------------------------------------------------------------------------------------------------------------

    @RequiresPermission(PosPermissions.CASH_OPERATE)
    @PostMapping("$PATH/{id}/deposits/{depositId}/void")
    @Operation(
        operationId = "voidCashDeposit",
        summary = "UC-POS-006: Void a deposit of an open session, which reverses its entry (cash.read too for another's session)",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = VoidCashDepositRequest::class))])
    fun voidDeposit(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable depositId: String,
        @Parameter(description = "The deposit's version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CashSessionResponse> {
        val sessionId = uuid(id)
        val deposit = uuid(depositId)
        val version = IfMatch.parse(ifMatch) // E7
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true)
        fields.validate() // E3
        val answer = service.voidDeposit(sessionId, deposit, version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(answer.version)).body(answer)
    }

    private fun single(
        list: ListRequest,
        name: String,
    ): String? =
        list.filter(name).let {
            if (it.size > 1) throw invalid(name)
            it.firstOrNull()
        }

    private fun date(
        list: ListRequest,
        name: String,
    ): LocalDate? =
        single(list, name)?.let {
            if (!DATE_FORMAT.matches(it)) throw invalid(name)
            runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(name)
        }

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/cash-sessions"
        const val BRANCH_ID = "branchId"
        const val CASHIER_ID = "cashierId"
        const val STATUS = "status"
        const val FROM = "from"
        const val TO = "to"
        const val MINE = "mine"
        const val TERMINAL_ID = "terminalId"
        const val SHORTAGE_BEARER = "shortageBearer"
        const val BEARER = "bearer"
        const val OPENING_FLOAT = "openingFloat"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val AMOUNT = "amount"
        const val SLIP_REFERENCE = "slipReference"
        const val COUNTED_CASH = "countedCash"
        const val EXPECTED_CASH = "expectedCash"
        const val NOTES = "notes"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val PROJECT_ID = "projectId"
        const val REASON = "reason"
        const val DECISION = "decision"
        const val DEPOSIT_ID = "depositId"
        const val CORRECTION_ID = "correctionId"
        const val MAX_FLOAT = 100_000_000L
        const val MAX_AMOUNT = 1_000_000_000_000L
        const val MAX_COUNTED = 100_000_000_000L

        /** The expected cash may be below 0 (BR-POS-005); bounded only so that no number is too large to read. */
        const val MAX_EXPECTED = 1_000_000_000_000_000L
        const val MAX_SLIP = 30
        const val MAX_NOTES = 500
        const val MAX_REASON = 500
        const val MAX_DECISION = 20
        val SLIP_FORMAT = Regex("^[A-Za-z0-9/ -]{1,30}$")
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
