package com.bbacore.sales.pos

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.numbering.api.NumberSequences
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
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.sal.SalErrorCode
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
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** BR-POS-014: a repayment's state. */
internal enum class RepaymentStatus { REGISTRADO, ANULADO }

@Schema(description = "The session a repayment is counted in (UC-POS-018)")
internal data class CashRepaymentSession(
    val id: UUID,
    @field:Schema(description = "CAJ-YYYY-NNNNNN") val number: String,
    val branch: CashDimensionRef,
)

@Schema(description = "A cashier's shortage repayment (UC-POS-017..019, BR-POS-014)")
internal data class CashShortageRepaymentResponse(
    val id: UUID,
    @field:Schema(description = "RF-YYYY-NNNNNN") val number: String,
    val status: RepaymentStatus,
    @field:Schema(description = "The debtor: the cashier whose borne shortages it repays") val cashier: CashPerson,
    val session: CashRepaymentSession,
    @field:Schema(description = "The business date (Guatemala) of the record") val repaymentDate: LocalDate,
    @field:Schema(description = "Cents") val amount: Long,
    val reason: String?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    val entry: CashEntryRef,
    val reversal: CashReversalRef?,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: CashPerson?,
    @field:Schema(description = "The If-Match of UC-POS-019") val version: Long,
    val createdAt: Instant,
    @field:Schema(description = "Who recorded it") val createdBy: CashPerson,
)

@Schema(description = "What a cashier owes for the shortages put on them (UC-POS-020, BR-POS-014)")
internal data class CashShortageBalanceResponse(
    val cashier: CashPerson,
    @field:Schema(
        description =
            "The closed sessions whose shortage the cashier bears, and since slice 14e the live deposit confirmations whose " +
                "shortage the cashier bears",
    )
    val shortageCount: Long,
    @field:Schema(description = "Cents: those shortages") val shortages: Long,
    @field:Schema(description = "Cents: the cashier's live repayments") val repayments: Long,
    @field:Schema(description = "Cents: shortages less repayments, what the cashier owes now") val balance: Long,
)

@Schema(description = "What each cashier owes (UC-POS-020), not paginated")
internal data class CashShortageBalancesResponse(
    val items: List<CashShortageBalanceResponse>,
)

/** The body of UC-POS-017. */
internal data class RecordShortageRepaymentRequest(
    @field:Schema(description = "The debtor: a cashier who bears shortages, never the caller") val cashierId: UUID,
    @field:Schema(description = "The caller's own ABIERTA session that counts the cash") val sessionId: UUID,
    @field:Schema(description = "Cents, 1 to what the cashier owes") val amount: Long,
    @field:Schema(description = "Up to 500 characters") val reason: String?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
)

/** The body of UC-POS-019. */
internal data class VoidShortageRepaymentRequest(
    @field:Schema(description = "1 to 500 characters") val reason: String,
)

/** UC-POS-017's body, parsed. */
internal class RepaymentCommand(
    val cashierId: UUID,
    val sessionId: UUID,
    val amount: Long,
    val reason: String?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
)

/** UC-POS-018's filters. */
internal class RepaymentFilter(
    val cashierId: UUID?,
    val sessionId: UUID?,
    val statuses: List<RepaymentStatus>,
    val from: LocalDate?,
    val to: LocalDate?,
)

/**
 * UC-POS-017..020 (slice 15b stage 5, D5; BR-POS-014): what a cashier owes for the shortages put on them (BR-POS-013) and the
 * cashier's repayment, cash handed over at the till into the recorder's own open session, posted at once through
 * `ledger.api.Postings` (ADR-0016). Plain SQL with a lock and a conditional update, as the other guarded documents of `sales.pos`;
 * the database keeps the same rules (migration `pos_cash_shortage_repayment`).
 *
 * Lock order (UseCase-POS.md, "Lock order"): a repayment takes the recorder's session `FOR SHARE`, the debtor's transaction-level
 * advisory lock (what the cashier owes read after it), the `RF` counter, then `Postings.post` and the insert; its void reads the
 * repayment, takes its session `FOR SHARE`, the repayment `FOR NO KEY UPDATE`, then `Postings.voidFor` and the update.
 */
@Service
internal class CashShortageRepaymentService(
    private val jdbc: JdbcClient,
    private val numbers: NumberSequences,
    private val systemAccounts: SystemAccounts,
    private val dimensions: Dimensions,
    private val postings: Postings,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val status: RepaymentStatus,
        val debtorId: UUID,
        val sessionId: UUID,
        val sessionNumber: String,
        val branchId: UUID,
        val repaymentDate: LocalDate,
        val amount: Long,
        val reason: String?,
        val costCenterId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
        val entryId: UUID,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
    )

    /** UC-POS-017 steps 3 to 8, in the transaction of the idempotent request. */
    @Transactional
    fun record(
        command: RepaymentCommand,
        session: CurrentSession,
    ): CashShortageRepaymentResponse {
        requireReader(session) // E1: cash.read with the endpoint's cash.operate
        val user = session.userId
        if (command.cashierId == user) throw sameDebtor() // E4
        // E2: the cashier a user of the company (a name in the directory).
        if (actors.namesOf(setOf(command.cashierId))[command.cashierId] == null) {
            throw field(CASHIER_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
        }
        // Step 4 (E3, E6): the recorder's own ABIERTA session, FOR SHARE.
        val held =
            jdbc
                .sql(
                    "SELECT id, number, status, cashier_id, branch_id FROM cash_session WHERE tenant_id = :tenant AND id = :id FOR SHARE",
                ).param("tenant", TenantContext.require())
                .param("id", command.sessionId)
                .query { rs, _ ->
                    HeldSession(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("number"),
                        rs.getString("status"),
                        rs.getObject("cashier_id", UUID::class.java),
                        rs.getObject("branch_id", UUID::class.java),
                    )
                }.optional()
                .orElse(null) ?: throw field(SESSION_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
        if (held.cashierId != user || held.status != CashSessionStatus.ABIERTA.name) {
            val branch = dimensions.find(DimensionKind.BRANCH, listOf(held.branchId))[held.branchId]
            throw ApiException(PosErrorCode.POS_SESSION_REQUIRED, mapOf("branch" to branch?.code))
        }
        checkDimensions(command) // E3: values of the company (their state is the ledger's answer, E8)

        // Step 5 (E5): what the cashier owes, under the cashier's lock, read in a statement of its own.
        jdbc
            .sql(
                "SELECT pg_advisory_xact_lock(hashtextextended('sales.shortage-repayment:' || CAST(:tenant AS text) || ':' || " +
                    "CAST(:cashier AS text), 0))",
            ).param("tenant", TenantContext.require())
            .param("cashier", command.cashierId)
            .query { _, _ -> 1 }
            .single()
        val owed = owed(command.cashierId)
        if (command.amount > owed) {
            throw ApiException(PosErrorCode.POS_REPAYMENT_ABOVE_OWED, mapOf("owed" to owed, "amount" to command.amount))
        }

        // Step 6 (E7): the two roles' accounts.
        val cash =
            systemAccounts.accountFor(ROLE_CASH)
                ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_CASH))
        val receivable =
            systemAccounts.accountFor(ROLE_RECEIVABLE)
                ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_RECEIVABLE))

        // Step 7: the number, the entry (E8: the ledger's refusals), the row, the audit event.
        val now = clock.instant()
        val today = BusinessDate.today(clock)
        val id = UuidV7.generate(now)
        val number = numbers.next(SERIES, today.year)
        val cashierName = actors.namesOf(setOf(command.cashierId))[command.cashierId]

        fun line(
            account: UUID,
            isDebit: Boolean,
        ) = PostingLine(
            accountId = account,
            debit = if (isDebit) command.amount else 0,
            credit = if (isDebit) 0 else command.amount,
            description = "Reintegro de faltante $number",
            branchId = held.branchId,
            costCenterId = command.costCenterId,
            businessLineId = command.businessLineId,
            projectId = command.projectId,
        )
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.CASH_SHORTAGE_REPAYMENT, id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = today,
                    concept = "Reintegro de faltante $number · ${cashierName.orEmpty()}".trimEnd(' ', '·').take(MAX_CONCEPT),
                    reference = number,
                    lines = listOf(line(cash, isDebit = true), line(receivable, isDebit = false)),
                    actor = user,
                ),
            )
        jdbc
            .sql(
                "INSERT INTO cash_shortage_repayment (id, tenant_id, number, debtor_id, cash_session_id, repayment_date, amount, reason, " +
                    "cost_center_id, business_line_id, project_id, debit_account_id, credit_account_id, entry_id, created_at, " +
                    "created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, :debtor, :session, :date, :amount, :reason, " +
                    ":costCenter, :businessLine, :project, :debit, :credit, :entry, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("number", number)
            .param("debtor", command.cashierId)
            .param("session", held.id)
            .param("date", today)
            .param("amount", command.amount)
            .param("reason", command.reason)
            .param("costCenter", command.costCenterId)
            .param("businessLine", command.businessLineId)
            .param("project", command.projectId)
            .param("debit", cash)
            .param("credit", receivable)
            .param("entry", entry.id)
            .param("now", now.toSqlTimestamp())
            .param("user", user)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(user),
                action = "cash_shortage_repayment.record",
                entityType = ENTITY,
                entityId = id,
                after =
                    linkedMapOf(
                        "number" to number,
                        "cashier" to command.cashierId.toString(),
                        "session" to held.number,
                        "amount" to command.amount,
                        "owedBefore" to owed,
                        "reason" to command.reason,
                        "entry" to entry.number,
                    ),
                // BR-AUD-002: money a person owes, as a deposit correction's shortage.
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return responses(listOf(checkNotNull(find(id))), session).single()
    }

    /** UC-POS-019 step 4. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): CashShortageRepaymentResponse {
        requireReader(session) // E1
        val seen = find(id) ?: throw notFound() // E2
        // The session FOR SHARE first (a count waits for the void, and the void for a count), then the repayment.
        jdbc
            .sql("SELECT id FROM cash_session WHERE tenant_id = :tenant AND id = :id FOR SHARE")
            .param("tenant", TenantContext.require())
            .param("id", seen.sessionId)
            .query(UUID::class.java)
            .optional()
        jdbc
            .sql("SELECT id FROM cash_shortage_repayment WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(UUID::class.java)
            .optional()
        val row = checkNotNull(find(id))
        refuseVoidByAuthor(DocumentType.CASH_SHORTAGE_REPAYMENT, row.createdBy, session.userId) // E3, BR-APR-007
        if (row.debtorId == session.userId) throw sameDebtor() // E3, BR-POS-014
        if (row.status != RepaymentStatus.REGISTRADO) {
            throw ApiException(PosErrorCode.POS_REPAYMENT_STATUS_INVALID, mapOf("status" to row.status.name)) // E4
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E5
        val voided = postings.voidFor(DocumentRef(DocumentType.CASH_SHORTAGE_REPAYMENT, id), reason, session.userId) // E6
        check(voided.size == 1) { "a registered repayment has exactly one live entry (the database checks it at commit)" }
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE cash_shortage_repayment SET status = 'ANULADO', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'REGISTRADO'",
                ).param("reason", reason)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the repayment was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_shortage_repayment.void",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to RepaymentStatus.REGISTRADO.name, "entry" to voided.single().number),
                after =
                    linkedMapOf(
                        "number" to row.number,
                        "status" to RepaymentStatus.ANULADO.name,
                        "cashier" to row.debtorId.toString(),
                        "amount" to row.amount,
                        "reason" to reason,
                        "reversal" to voided.single().reversalNumber,
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return responses(listOf(checkNotNull(find(id))), session).single()
    }

    /** UC-POS-018: every repayment for cash.read; with cash.operate alone those the caller owes or recorded (A1). */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: RepaymentFilter,
        session: CurrentSession,
    ): ListResponse<CashShortageRepaymentResponse> {
        val all = PosPermissions.CASH_READ in session.permissions
        if (!all && PosPermissions.CASH_OPERATE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PosPermissions.CASH_READ))
        }
        val conditions = mutableListOf("r.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (!all) {
            conditions += "(r.debtor_id = :me OR r.created_by = :me)"
            params["me"] = session.userId
        }
        filter.cashierId?.let {
            conditions += "r.debtor_id = :cashier"
            params["cashier"] = it
        }
        filter.sessionId?.let {
            conditions += "r.cash_session_id = :session"
            params["session"] = it
        }
        filter.statuses.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "r.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *it.map { s -> s.name }.toTypedArray())
        }
        filter.from?.let {
            conditions += "r.repayment_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "r.repayment_date <= :to"
            params["to"] = it
        }
        val direction = if (request.sort.first().descending) " DESC" else " ASC"
        val order =
            request.sort.joinToString(", ") { key ->
                val d = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "repaymentDate" -> "r.repayment_date$d"
                    "number" -> "r.number$d"
                    "amount" -> "r.amount$d"
                    else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                }
            } + ", r.id$direction"
        val rows =
            jdbc
                .sql("$SELECT WHERE ${conditions.joinToString(" AND ")} ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size), session), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /**
     * UC-POS-020: per cashier who ever bore a shortage, the shortages, the live repayments and the balance; for cash.read every
     * cashier, with cash.operate alone the caller's own row (A1). Not paginated: one row per such cashier, sorted here by the
     * whitelist with the cashier's id last.
     */
    @Transactional(readOnly = true)
    fun balances(
        sort: List<SortKey>,
        cashierId: UUID?,
        owing: Boolean,
        session: CurrentSession,
    ): CashShortageBalancesResponse {
        val all = PosPermissions.CASH_READ in session.permissions
        if (!all && PosPermissions.CASH_OPERATE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PosPermissions.CASH_READ))
        }
        val only = if (all) cashierId else session.userId.takeIf { cashierId == null || cashierId == it }
        if (!all && cashierId != null && only == null) return CashShortageBalancesResponse(emptyList())
        // Since slice 14e a live deposit confirmation's shortage borne by the cashier counts as one more (BR-POS-014 as revised),
        // as cash_shortage_owed counts it for the repayment's bound.
        val one = if (only != null) " AND cashier_id = :cashier" else ""
        val rows =
            jdbc
                .sql(
                    "SELECT b.cashier_id, b.n, b.total, coalesce(p.total, 0) AS paid FROM " +
                        "(SELECT cashier_id, count(*) AS n, sum(owed) AS total FROM (" +
                        "SELECT cashier_id, -difference AS owed FROM cash_session " +
                        "WHERE tenant_id = :tenant AND shortage_bearer = 'CASHIER'$one UNION ALL " +
                        "SELECT cashier_id, -difference FROM cash_deposit_confirmation " +
                        "WHERE tenant_id = :tenant AND shortage_bearer = 'CASHIER' AND status = 'REGISTRADA'$one" +
                        ") s GROUP BY cashier_id) b LEFT JOIN " +
                        "(SELECT debtor_id, sum(amount) AS total FROM cash_shortage_repayment " +
                        "WHERE tenant_id = :tenant AND status = 'REGISTRADO'" +
                        (if (only != null) " AND debtor_id = :cashier" else "") +
                        " GROUP BY debtor_id) p ON p.debtor_id = b.cashier_id " +
                        "ORDER BY b.cashier_id",
                ).param("tenant", TenantContext.require())
                .apply { if (only != null) param("cashier", only) }
                .query { rs, _ ->
                    val total = rs.getLong("total")
                    val paid = rs.getLong("paid")
                    Balance(rs.getObject("cashier_id", UUID::class.java), rs.getLong("n"), total, paid, total - paid)
                }.list()
                .filter { !owing || it.balance > 0 }
        val names = actors.namesOf(rows.map { it.cashierId }.toSet())
        val comparators =
            sort.map { key ->
                val base: Comparator<Balance> =
                    when (key.field) {
                        "balance" -> compareBy { it.balance }
                        "cashierName" -> compareBy(String.CASE_INSENSITIVE_ORDER) { names[it.cashierId].orEmpty() }
                        else -> error("not a sortable field: ${key.field}")
                    }
                if (key.descending) base.reversed() else base
            }
        val order = comparators.reduce { a, b -> a.then(b) }.then(compareBy { it.cashierId })
        return CashShortageBalancesResponse(
            rows.sortedWith(order).map {
                CashShortageBalanceResponse(
                    CashPerson(it.cashierId, names[it.cashierId]),
                    it.count,
                    it.shortages,
                    it.repayments,
                    it.balance,
                )
            },
        )
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    private class HeldSession(
        val id: UUID,
        val number: String,
        val status: String,
        val cashierId: UUID,
        val branchId: UUID,
    )

    private class Balance(
        val cashierId: UUID,
        val count: Long,
        val shortages: Long,
        val repayments: Long,
        val balance: Long,
    )

    private fun requireReader(session: CurrentSession) {
        if (PosPermissions.CASH_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PosPermissions.CASH_READ))
        }
    }

    private fun owed(cashier: UUID): Long =
        jdbc
            .sql("SELECT cash_shortage_owed(:tenant, :cashier)")
            .param("tenant", TenantContext.require())
            .param("cashier", cashier)
            .query(Long::class.java)
            .single()

    private fun find(id: UUID): Row? =
        jdbc
            .sql("$SELECT WHERE r.tenant_id = :tenant AND r.id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun responses(
        rows: List<Row>,
        session: CurrentSession,
    ): List<CashShortageRepaymentResponse> {
        if (rows.isEmpty()) return emptyList()
        val branches = dimensions.find(DimensionKind.BRANCH, rows.map { it.branchId }.distinct())
        val people = actors.namesOf(rows.flatMap { listOfNotNull(it.debtorId, it.createdBy, it.voidedBy) }.toSet())
        val states = postings.states(rows.map { it.entryId })
        return rows.map { r ->
            val branch = branches.getValue(r.branchId)
            val state = states.getValue(r.entryId)
            CashShortageRepaymentResponse(
                id = r.id,
                number = r.number,
                status = r.status,
                cashier = CashPerson(r.debtorId, people[r.debtorId]),
                session =
                    CashRepaymentSession(
                        r.sessionId,
                        r.sessionNumber,
                        CashDimensionRef(branch.id, branch.code, branch.name, branch.active),
                    ),
                repaymentDate = r.repaymentDate,
                amount = r.amount,
                reason = r.reason,
                costCenterId = r.costCenterId,
                businessLineId = r.businessLineId,
                projectId = r.projectId,
                entry = CashEntryRef(state.id, state.number, state.status),
                reversal = state.reversalId?.let { CashReversalRef(it, checkNotNull(state.reversalNumber)) },
                voidReason = r.voidReason,
                voidedAt = r.voidedAt,
                voidedBy = r.voidedBy?.let { CashPerson(it, people[it]) },
                version = r.version,
                createdAt = r.createdAt,
                createdBy = CashPerson(r.createdBy, people[r.createdBy]),
            )
        }
    }

    private fun row(rs: ResultSet) =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            status = RepaymentStatus.valueOf(rs.getString("status")),
            debtorId = rs.getObject("debtor_id", UUID::class.java),
            sessionId = rs.getObject("cash_session_id", UUID::class.java),
            sessionNumber = rs.getString("session_number"),
            branchId = rs.getObject("branch_id", UUID::class.java),
            repaymentDate = rs.getObject("repayment_date", LocalDate::class.java),
            amount = rs.getLong("amount"),
            reason = rs.getString("reason"),
            costCenterId = rs.getObject("cost_center_id", UUID::class.java),
            businessLineId = rs.getObject("business_line_id", UUID::class.java),
            projectId = rs.getObject("project_id", UUID::class.java),
            entryId = rs.getObject("entry_id", UUID::class.java),
            voidReason = rs.getString("void_reason"),
            voidedAt = rs.instantOrNull("voided_at"),
            voidedBy = rs.getObject("voided_by", UUID::class.java),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
        )

    /** The dimension values the body names are of the company (E3, `REFERENCE_NOT_FOUND`); their state is the posting's (E8). */
    private fun checkDimensions(command: RepaymentCommand) {
        val wanted =
            listOfNotNull(
                command.costCenterId?.let { DimensionKind.COST_CENTER to it },
                command.businessLineId?.let { DimensionKind.BUSINESS_LINE to it },
                command.projectId?.let { DimensionKind.PROJECT to it },
            )
        if (wanted.isEmpty()) return
        val found = dimensions.findAll(wanted.associate { (kind, value) -> kind to listOf(value) })
        val errors =
            wanted.mapNotNull { (kind, value) ->
                if (found[kind]?.get(value) ==
                    null
                ) {
                    FieldError(CashSessionService.DIMENSION_FIELD.getValue(kind), FieldErrorCode.REFERENCE_NOT_FOUND)
                } else {
                    null
                }
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    private fun sameDebtor() = ApiException(PosErrorCode.POS_REPAYMENT_SAME_PERSON, mapOf("role" to ROLE_DEBTOR))

    private fun field(
        name: String,
        code: FieldErrorCode,
    ) = ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(name, code)))

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val ENTITY = "cash_shortage_repayment"
        const val SERIES = "RF"
        const val ENTRY_TYPE = "IN"
        const val ROLE_CASH = "CASH"
        const val ROLE_RECEIVABLE = "CASH_SHORTAGE_RECEIVABLE"
        const val ROLE_DEBTOR = "DEBTOR"
        const val CASHIER_ID = "cashierId"
        const val SESSION_ID = "sessionId"
        private const val MAX_CONCEPT = 200
        private const val SELECT =
            "SELECT r.id, r.number, r.status, r.debtor_id, r.cash_session_id, s.number AS session_number, s.branch_id, r.repayment_date, " +
                "r.amount, r.reason, r.cost_center_id, r.business_line_id, r.project_id, r.entry_id, r.void_reason, r.voided_at, " +
                "r.voided_by, r.version, r.created_at, r.created_by FROM cash_shortage_repayment r " +
                "JOIN cash_session s ON s.tenant_id = r.tenant_id AND s.id = r.cash_session_id"
    }
}

@RestController
@Tag(name = "POS")
internal class CashShortageRepaymentController(
    private val service: CashShortageRepaymentService,
    private val idempotency: Idempotency,
) {
    // UC-POS-018: offset paging, default `repaymentDate` descending, then `number` descending (then id).
    private val listSpec =
        ListSpec(
            sortable = setOf("repaymentDate", "number", "amount"),
            defaultSort = listOf(SortKey("repaymentDate", descending = true), SortKey("number", descending = true)),
            filters = setOf(CASHIER_ID, SESSION_ID, STATUS, FROM, TO),
        )

    // UC-POS-020: not paginated, default `balance` descending, then the cashier's name (then the id).
    private val balanceSpec =
        ListSpec(
            sortable = setOf("balance", "cashierName"),
            defaultSort = listOf(SortKey("balance", descending = true), SortKey("cashierName")),
            filters = setOf(CASHIER_ID, OWING),
            paged = false,
        )

    @RequiresPermission(PosPermissions.CASH_OPERATE)
    @PostMapping(PATH)
    @Operation(
        operationId = "recordCashShortageRepayment",
        summary =
            "UC-POS-017: Record a cashier's shortage repayment, cash into the recorder's open session, which posts its entry " +
                "(cash.read too, never the debtor)",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The repayment, registered",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = CashShortageRepaymentResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = RecordShortageRepaymentRequest::class))])
    fun record(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        // E3: every fault of the body in one answer.
        val fields = JsonBody.of(body, CASHIER_ID, SESSION_ID, AMOUNT, REASON, COST_CENTER_ID, BUSINESS_LINE_ID, PROJECT_ID)
        val cashier = fields.uuid(CASHIER_ID)
        val sessionId = fields.uuid(SESSION_ID)
        val amount = fields.integer(AMOUNT, 1, MAX_AMOUNT)
        val reason = fields.string(REASON, required = false, maxLength = MAX_REASON, trim = true, singleLine = true)
        val costCenter = fields.optionalUuid(COST_CENTER_ID)
        val businessLine = fields.optionalUuid(BUSINESS_LINE_ID)
        val project = fields.optionalUuid(PROJECT_ID)
        fields.validate()
        val command =
            RepaymentCommand(
                checkNotNull(cashier),
                checkNotNull(sessionId),
                checkNotNull(amount),
                reason,
                costCenter,
                businessLine,
                project,
            )
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val created = service.record(command, session)
                Created(201, mapOf(HttpHeaders.ETAG to IfMatch.etag(created.version)), created)
            }.toResponseEntity()
    }

    @AuthenticatedOnly
    @GetMapping(PATH)
    @Operation(
        operationId = "listCashShortageRepayments",
        summary = "UC-POS-018: List the cashiers' shortage repayments (cash.read; cash.operate alone, those one owes or recorded)",
    )
    @Parameter(name = CASHIER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = SESSION_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        array = ArraySchema(schema = Schema(implementation = RepaymentStatus::class)),
    )
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = TO, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`repaymentDate`, `number`, `amount`, with `-` for descending; default `-repaymentDate,-number`",
        schema = Schema(type = "string"),
    )
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<CashShortageRepaymentResponse> {
        val list = listSpec.parse(request.parameterMap)
        val cashier = single(list, CASHIER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(CASHIER_ID) }
        val sessionId = single(list, SESSION_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(SESSION_ID) }
        val statuses =
            list.filter(STATUS).map { value -> RepaymentStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        return service.list(list, RepaymentFilter(cashier, sessionId, statuses, from, to), session)
    }

    @RequiresPermission(PosPermissions.CASH_OPERATE)
    @PostMapping("$PATH/{id}/void")
    @Operation(
        operationId = "voidCashShortageRepayment",
        summary = "UC-POS-019: Void a shortage repayment, which reverses its entry (cash.read too; neither its author nor its debtor)",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = VoidShortageRepaymentRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The repayment's version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CashShortageRepaymentResponse> {
        val repayment = JsonBody.parseUuid(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true)
        fields.validate() // E7
        val version = IfMatch.parse(ifMatch) // E5
        val answer = service.void(repayment, version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(answer.version)).body(answer)
    }

    @AuthenticatedOnly
    @GetMapping(BALANCES)
    @Operation(
        operationId = "listCashShortageBalances",
        summary = "UC-POS-020: What each cashier owes for the shortages put on them (cash.read; cash.operate alone, one's own)",
    )
    @Parameter(name = CASHIER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(
        name = OWING,
        `in` = ParameterIn.QUERY,
        description = "`true` (the default): only the cashiers who owe something now; `false`: every cashier who bore a shortage",
        schema = Schema(type = "boolean", defaultValue = "true"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`balance`, `cashierName`, with `-` for descending; default `-balance,cashierName`",
        schema = Schema(type = "string"),
    )
    fun balances(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): CashShortageBalancesResponse {
        val list = balanceSpec.parse(request.parameterMap)
        val cashier = single(list, CASHIER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(CASHIER_ID) }
        val owing =
            when (single(list, OWING)) {
                null, "true" -> true
                "false" -> false
                else -> throw invalid(OWING)
            }
        return service.balances(list.sort, cashier, owing, session)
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
    ): LocalDate? = single(list, name)?.let { runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(name) }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/cash-shortage-repayments"
        const val BALANCES = "/api/v1/cash-shortages"
        const val CASHIER_ID = "cashierId"
        const val SESSION_ID = "sessionId"
        const val STATUS = "status"
        const val FROM = "from"
        const val TO = "to"
        const val OWING = "owing"
        const val AMOUNT = "amount"
        const val REASON = "reason"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val PROJECT_ID = "projectId"
        const val MAX_REASON = 500
        const val MAX_AMOUNT = 1_000_000_000_000L
    }
}
