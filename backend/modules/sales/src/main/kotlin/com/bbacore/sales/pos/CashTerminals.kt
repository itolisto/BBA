package com.bbacore.sales.pos

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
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
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** BR-POS-010: a terminal's state. */
internal enum class CashTerminalStatus { ACTIVA, INACTIVA }

@Schema(description = "The session open on a terminal (UC-POS-012), named only for a holder of cash.read or cash.configure")
internal data class CashTerminalSession(
    val id: UUID,
    @field:Schema(description = "CAJ-YYYY-NNNNNN") val number: String,
    val cashier: CashPerson,
)

@Schema(description = "A cash terminal (UC-POS-012..014)")
internal data class CashTerminalResponse(
    val id: UUID,
    val branch: CashDimensionRef,
    @field:Schema(description = "1 to 20 of A-Z, 0-9 and dashes; unique per branch") val code: String,
    val name: String,
    val status: CashTerminalStatus,
    @field:Schema(description = "True while an ABIERTA session holds it (BR-POS-010)") val busy: Boolean,
    @field:Schema(description = "The ABIERTA session holding it, for a holder of cash.read or cash.configure; null otherwise")
    val openSession: CashTerminalSession?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

/** A session's terminal as UC-POS-001 and UC-POS-002 show it. */
internal data class CashTerminalRef(
    val id: UUID,
    val code: String,
    val name: String,
)

/** The body of UC-POS-013. */
internal data class CreateCashTerminalRequest(
    val branchId: UUID,
    @field:Schema(description = "1 to 20 of A-Z, 0-9 and dashes, unique per branch") val code: String,
    @field:Schema(description = "1 to 60 characters") val name: String,
)

/** The body of UC-POS-014, a merge patch. */
internal data class UpdateCashTerminalRequest(
    @field:Schema(description = "1 to 60 characters") val name: String?,
    val status: CashTerminalStatus?,
)

/** UC-POS-012's filters. */
internal class CashTerminalFilter(
    val branchId: UUID?,
    val free: Boolean?,
    val statuses: List<CashTerminalStatus>,
)

/**
 * UC-POS-012..014 (slice 15b, BR-POS-010): a branch's cash terminals. Plain SQL with a lock and a conditional update, as the
 * sessions; the database keeps the terminal's invariants (`cash_terminal_guard`, migration `pos_cash_terminal`). Lock order: a
 * creation takes the branch `FOR SHARE`; a change takes the terminal `FOR NO KEY UPDATE` and reads its sessions, which an opening
 * waits for on the same row (UseCase-POS.md, "Lock order").
 */
@Service
internal class CashTerminalService(
    private val jdbc: JdbcClient,
    private val dimensions: Dimensions,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** A terminal as stored, with the session that holds it now. */
    internal class Row(
        val id: UUID,
        val branchId: UUID,
        val code: String,
        val name: String,
        val status: CashTerminalStatus,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val updatedAt: Instant,
        val updatedBy: UUID?,
        val sessionId: UUID?,
        val sessionNumber: String?,
        val sessionCashier: UUID?,
    )

    /** UC-POS-012: for a holder of cash.configure, cash.read or cash.operate (E1). */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: CashTerminalFilter,
        session: CurrentSession,
    ): ListResponse<CashTerminalResponse> {
        if (READERS.none { it in session.permissions }) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PosPermissions.CASH_CONFIGURE))
        }
        val conditions = mutableListOf("t.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.branchId?.let {
            conditions += "t.branch_id = :branch"
            params["branch"] = it
        }
        filter.statuses.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "t.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *it.map { s -> s.name }.toTypedArray())
        }
        filter.free?.let { conditions += if (it) "s.id IS NULL" else "s.id IS NOT NULL" }
        val direction = if (request.sort.first().descending) " DESC" else " ASC"
        val order =
            request.sort.joinToString(", ") { key ->
                val d = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "code" -> "t.code$d"
                    "name" -> "t.name$d"
                    else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                }
            } + ", t.id$direction"
        val rows =
            jdbc
                .sql("$SELECT WHERE ${conditions.joinToString(" AND ")} ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size), session), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-POS-013 step 4, in the transaction of the idempotent request. */
    @Transactional
    fun create(
        branchId: UUID,
        code: String,
        name: String,
        session: CurrentSession,
    ): CashTerminalResponse {
        // E4: an active branch of the company, shared until the commit.
        val branch = dimensions.find(DimensionKind.BRANCH, listOf(branchId), forShare = true)[branchId]
        val branchError =
            when {
                branch == null -> FieldErrorCode.REFERENCE_NOT_FOUND
                !branch.active -> FieldErrorCode.REFERENCE_INACTIVE
                else -> null
            }
        if (branchError != null) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(BRANCH_ID, branchError)))
        }
        checkNotNull(branch)
        val now = clock.instant()
        val id = UuidV7.generate(now)
        // E5: the code taken at the branch; two creations at once wait on the unique key and the second inserts nothing.
        val inserted =
            jdbc
                .sql(
                    "INSERT INTO cash_terminal (id, tenant_id, branch_id, code, name, created_at, created_by, updated_at, updated_by) " +
                        "VALUES (:id, :tenant, :branch, :code, :name, :now, :user, :now, :user) " +
                        "ON CONFLICT (tenant_id, branch_id, code) DO NOTHING",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("branch", branchId)
                .param("code", code)
                .param("name", name)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .update()
        if (inserted == 0) throw ApiException(PosErrorCode.POS_TERMINAL_CODE_TAKEN, mapOf("code" to code, "branch" to branch.code))
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_terminal.create",
                entityType = ENTITY,
                entityId = id,
                after = mapOf("branch" to branch.code, "code" to code, "name" to name, "status" to CashTerminalStatus.ACTIVA.name),
            ),
        )
        return responses(listOf(checkNotNull(find(id, lock = false))), session).single()
    }

    /** UC-POS-014 step 4. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        name: String?,
        status: CashTerminalStatus?,
        session: CurrentSession,
    ): CashTerminalResponse {
        val row = find(id, lock = true) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) // E2
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E3
        val newName = name ?: row.name
        val newStatus = status ?: row.status
        if (newName == row.name && newStatus == row.status) return responses(listOf(row), session).single() // A1
        // E5: a terminal a session holds, open or waiting for review, stays active (read after the terminal's lock, which an opening
        // takes too; the guard checks the same).
        if (row.status == CashTerminalStatus.ACTIVA && newStatus == CashTerminalStatus.INACTIVA) {
            holder(id)?.let { throw ApiException(PosErrorCode.POS_TERMINAL_IN_USE, mapOf("session" to it.second, "sessionId" to it.first)) }
        }
        val now = clock.instant()
        val updated =
            jdbc
                .sql(
                    "UPDATE cash_terminal SET name = :name, status = :status, updated_at = :now, updated_by = :user, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("name", newName)
                .param("status", newStatus.name)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the terminal was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_terminal.update",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("code" to row.code, "name" to row.name, "status" to row.status.name),
                after = mapOf("code" to row.code, "name" to newName, "status" to newStatus.name),
            ),
        )
        return responses(listOf(checkNotNull(find(id, lock = false))), session).single()
    }

    /**
     * UC-POS-003 and UC-POS-007, in the caller's transaction: the terminal locked `FOR NO KEY UPDATE`, or null when the company has
     * none of that id.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun lock(id: UUID): Row? = find(id, lock = true)

    /** The terminals of [ids] as a session shows them (UC-POS-001, UC-POS-002). */
    fun refs(ids: Collection<UUID>): Map<UUID, CashTerminalRef> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT id, code, name FROM cash_terminal WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ -> CashTerminalRef(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name")) }
            .list()
            .associateBy { it.id }
    }

    /** The session open or waiting for review on the terminal [id] (its id and number), through cash_session_terminal_idx. */
    private fun holder(id: UUID): Pair<String, String>? =
        jdbc
            .sql(
                "SELECT id, number FROM cash_session WHERE tenant_id = :tenant AND terminal_id = :id " +
                    "AND status IN ('ABIERTA', 'EN_REVISION') ORDER BY opened_at, id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> rs.getObject("id", UUID::class.java).toString() to rs.getString("number") }
            .optional()
            .orElse(null)

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? {
        // The lock in a statement of its own, so the session holding the terminal is read after it, in a new statement that sees
        // what the lock waited for (a locking read with the join would re-check the terminal only, not a session inserted meanwhile).
        if (lock) {
            val found =
                jdbc
                    .sql("SELECT id FROM cash_terminal WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE")
                    .param("tenant", TenantContext.require())
                    .param("id", id)
                    .query { rs, _ -> rs.getObject("id", UUID::class.java) }
                    .optional()
            if (found.isEmpty) return null
        }
        return jdbc
            .sql("$SELECT WHERE t.tenant_id = :tenant AND t.id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)
    }

    private fun responses(
        rows: List<Row>,
        session: CurrentSession,
    ): List<CashTerminalResponse> {
        if (rows.isEmpty()) return emptyList()
        val branches = dimensions.find(DimensionKind.BRANCH, rows.map { it.branchId }.distinct())
        val named = NAMERS.any { it in session.permissions }
        val people = if (named) actors.namesOf(rows.mapNotNull { it.sessionCashier }.toSet()) else emptyMap()
        return rows.map { r ->
            val branch = branches.getValue(r.branchId)
            CashTerminalResponse(
                id = r.id,
                branch = CashDimensionRef(branch.id, branch.code, branch.name, branch.active),
                code = r.code,
                name = r.name,
                status = r.status,
                busy = r.sessionId != null,
                openSession =
                    if (named && r.sessionId != null) {
                        val cashier = checkNotNull(r.sessionCashier)
                        CashTerminalSession(r.sessionId, checkNotNull(r.sessionNumber), CashPerson(cashier, people[cashier]))
                    } else {
                        null
                    },
                version = r.version,
                createdAt = r.createdAt,
                createdBy = r.createdBy,
                updatedAt = r.updatedAt,
                updatedBy = r.updatedBy,
            )
        }
    }

    private fun row(rs: ResultSet) =
        Row(
            id = rs.getObject("id", UUID::class.java),
            branchId = rs.getObject("branch_id", UUID::class.java),
            code = rs.getString("code"),
            name = rs.getString("name"),
            status = CashTerminalStatus.valueOf(rs.getString("status")),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
            sessionId = rs.getObject("session_id", UUID::class.java),
            sessionNumber = rs.getString("session_number"),
            sessionCashier = rs.getObject("session_cashier", UUID::class.java),
        )

    companion object {
        const val ENTITY = "cash_terminal"
        const val BRANCH_ID = "branchId"
        val READERS = listOf(PosPermissions.CASH_CONFIGURE, PosPermissions.CASH_READ, PosPermissions.CASH_OPERATE)
        val NAMERS = listOf(PosPermissions.CASH_CONFIGURE, PosPermissions.CASH_READ)

        // The ABIERTA session of each terminal through cash_session_terminal_open_key (at most one).
        private const val SELECT =
            "SELECT t.id, t.branch_id, t.code, t.name, t.status, t.version, t.created_at, t.created_by, t.updated_at, t.updated_by, " +
                "s.id AS session_id, s.number AS session_number, s.cashier_id AS session_cashier FROM cash_terminal t " +
                "LEFT JOIN cash_session s ON s.tenant_id = t.tenant_id AND s.terminal_id = t.id AND s.status = 'ABIERTA'"
    }
}

@RestController
@Tag(name = "POS")
internal class CashTerminalController(
    private val service: CashTerminalService,
    private val idempotency: Idempotency,
) {
    // UC-POS-012: offset paging, default `code` (then id).
    private val listSpec =
        ListSpec(sortable = setOf("code", "name"), defaultSort = listOf(SortKey("code")), filters = setOf(BRANCH_ID, FREE, STATUS))

    @AuthenticatedOnly
    @GetMapping(PATH)
    @Operation(
        operationId = "listCashTerminals",
        summary = "UC-POS-012: List the cash terminals (cash.configure, cash.read or cash.operate)",
    )
    @Parameter(name = BRANCH_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = FREE,
        `in` = ParameterIn.QUERY,
        description = "`true`: no ABIERTA session holds it; `false`: one does",
        schema = Schema(type = "boolean"),
    )
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        array =
            io.swagger.v3.oas.annotations.media
                .ArraySchema(schema = Schema(implementation = CashTerminalStatus::class)),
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
        description = "`code`, `name`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<CashTerminalResponse> {
        val list = listSpec.parse(request.parameterMap)
        val branch = single(list, BRANCH_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BRANCH_ID) }
        val free =
            when (single(list, FREE)) {
                null -> null
                "true" -> true
                "false" -> false
                else -> throw invalid(FREE)
            }
        val statuses =
            list.filter(STATUS).map { value -> CashTerminalStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        return service.list(list, CashTerminalFilter(branch, free, statuses), session)
    }

    @RequiresPermission(PosPermissions.CASH_CONFIGURE)
    @PostMapping(PATH)
    @Operation(
        operationId = "createCashTerminal",
        summary = "UC-POS-013: Create a cash terminal at a branch",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The terminal, active",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = CashTerminalResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CreateCashTerminalRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        // E3: every fault of the body in one answer.
        val fields = JsonBody.of(body, BRANCH_ID, CODE, NAME)
        val branch = fields.uuid(BRANCH_ID)
        val code = fields.string(CODE, required = true, maxLength = MAX_CODE, trim = true, singleLine = true, pattern = CODE_PATTERN)
        val name = fields.string(NAME, required = true, maxLength = MAX_NAME, trim = true, singleLine = true)
        fields.validate()
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val created = service.create(checkNotNull(branch), checkNotNull(code), checkNotNull(name), session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(PosPermissions.CASH_CONFIGURE)
    @PatchMapping("$PATH/{id}")
    @Operation(operationId = "updateCashTerminal", summary = "UC-POS-014: Change a cash terminal's name or deactivate it")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = UpdateCashTerminalRequest::class))])
    fun update(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The terminal's version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CashTerminalResponse> {
        val terminal = JsonBody.parseUuid(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val version = IfMatch.parse(ifMatch) // E3
        // E4: code and branchId are not among the fields, so they are UNKNOWN_FIELD.
        val fields = JsonBody.of(body, NAME, STATUS)
        val name = fields.patchString(NAME, nullable = false, maxLength = MAX_NAME, trim = true, singleLine = true)
        val status = fields.patchString(STATUS, nullable = false, maxLength = MAX_STATUS, pattern = STATUS_PATTERN)
        fields.validate()
        val updated =
            service.update(terminal, version, name?.value, status?.value?.let { CashTerminalStatus.valueOf(it) }, session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(updated.version)).body(updated)
    }

    private fun single(
        list: ListRequest,
        name: String,
    ): String? =
        list.filter(name).let {
            if (it.size > 1) throw invalid(name)
            it.firstOrNull()
        }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/cash-terminals"
        const val BRANCH_ID = "branchId"
        const val FREE = "free"
        const val STATUS = "status"
        const val CODE = "code"
        const val NAME = "name"
        const val MAX_CODE = 20
        const val MAX_NAME = 60
        const val MAX_STATUS = 8
        val CODE_PATTERN = Regex("^[A-Z0-9-]{1,20}$")
        val STATUS_PATTERN = Regex("^(ACTIVA|INACTIVA)$")
    }
}
