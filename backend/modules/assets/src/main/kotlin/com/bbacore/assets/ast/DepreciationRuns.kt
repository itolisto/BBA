package com.bbacore.assets.ast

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
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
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
import java.time.YearMonth
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

@Schema(description = "A run's entry (ADR-0016): its number and state, and its reversal once voided")
internal data class DepreciationEntryRef(
    val id: UUID,
    val number: String,
    @field:Schema(allowableValues = ["POSTED", "VOIDED"]) val status: String,
    val reversalNumber: String?,
)

@Schema(description = "The earliest month in which an asset of a run has a live depreciation after the run's own (UC-AST-009 E5)")
internal data class BlockingMonth(
    val year: Int,
    val month: Int,
)

@Schema(description = "A month's depreciation run (UC-AST-007..009)")
internal data class DepreciationRunResponse(
    val id: UUID,
    val year: Int,
    val month: Int,
    @field:Schema(allowableValues = ["CONTABILIZADA", "ANULADA"]) val status: String,
    @field:Schema(description = "How many assets it depreciated") val assetCount: Int,
    @field:Schema(description = "Cents: the entry's total") val total: Long,
    val entry: DepreciationEntryRef,
    val createdAt: Instant,
    val createdBy: UUID,
    val createdByName: String?,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: UUID?,
    val voidedByName: String?,
    @field:Schema(
        description =
            "Whether the session's void would not be refused (UC-AST-009): false for a voided run, for the session's own run " +
                "(E4, BR-APR-007), while an asset of the run is written off or sold (E8) and while a later month blocks it (E5)",
    )
    val voidable: Boolean,
    @field:Schema(description = "Why `voidable` is false when a later month blocks the void (E5), the earliest one; else null")
    val blockingMonth: BlockingMonth?,
    @field:Schema(
        description =
            "Why `voidable` is false when an asset of the run is written off or sold (E8): the first such asset's code; else null",
    )
    val disposedAsset: String? = null,
    val version: Long,
)

@Schema(description = "UC-AST-008: the runs, and the open months still waiting with how many assets each")
internal data class DepreciationRunList(
    val items: List<DepreciationRunResponse>,
    val page: PageInfo,
    @field:Schema(description = "The open months up to the current one where assets wait, oldest first (BR-AST-009, BR-AST-010)")
    val waiting: List<WaitingMonth>,
)

@Schema(description = "The body of UC-AST-007")
internal data class DepreciationRunRequest(
    @field:Schema(minimum = "2000", maximum = "2999") val year: Int,
    @field:Schema(minimum = "1", maximum = "12") val month: Int,
)

@Schema(description = "The body of UC-AST-009")
internal data class DepreciationRunVoidRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

/**
 * UC-AST-007 (generate), UC-AST-008 (list), UC-AST-009 (void): a month's depreciation as one run and one entry `DEP` (BR-AST-009,
 * BR-AST-011; ADR-0016). Every write takes the company's depreciation lock first (a transaction-level advisory lock, as the card
 * settlements' "Lock order of 10a"), so a generation and a void of the company run one at a time and each reads what the other
 * committed. Lock order: that lock, the run (a void), the assets `FOR NO KEY UPDATE` in id order, then the ledger (`Postings.post`
 * or `Postings.voidFor`: the accounts and dimension values shared, the period shared, the counter). The database proves the rest
 * (migration `ast_depreciation`): each line's quota, its month and accounts, and the run's agreement with its entry.
 */
@Service
internal class DepreciationRunService(
    private val jdbc: JdbcClient,
    private val queue: DepreciationQueue,
    private val postings: Postings,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** UC-AST-007. */
    @Transactional
    fun generate(
        month: YearMonth,
        session: CurrentSession,
    ): DepreciationRunResponse {
        val current = YearMonth.from(BusinessDate.today(clock))
        if (month.isAfter(current)) { // E2: not after the current month
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(MONTH, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to current.toString()))),
            )
        }
        lock()
        postings.checkPeriod(month.atEndOfMonth()) // E3: JRN_PERIOD_MISSING, JRN_PERIOD_CLOSED
        queue.waitingMonths(month.minusMonths(1), BusinessDate.today(clock)).firstOrNull()?.let {
            // E4
            throw ApiException(AstErrorCode.AST_EARLIER_MONTH_WAITING, mapOf("year" to it.year, "month" to it.month))
        }
        val tenant = TenantContext.require()
        // The assets waiting for the month, chosen and locked by one statement, so an asset changed or voided meanwhile is read as it
        // is after its change commits.
        val waiting =
            jdbc
                .sql(
                    "SELECT a.id, a.code, k.expense_account_id, k.accumulated_account_id, a.branch_id, a.cost_center_id, " +
                        "a.business_line_id, ${DepreciationQueue.QUOTA} AS quota FROM fixed_asset a " +
                        "JOIN fixed_asset_class k ON k.tenant_id = a.tenant_id AND k.id = a.class_id " +
                        "WHERE ${DepreciationQueue.waiting(
                            DepreciationQueue.MONTH_START,
                        )} ORDER BY a.id FOR NO KEY UPDATE OF a",
                ).param("tenant", tenant)
                .param("monthStart", month.atDay(1))
                .query { rs, _ -> waitingAsset(rs) }
                .list()
        if (waiting.isEmpty()) throw ApiException(AstErrorCode.AST_NOTHING_TO_DEPRECIATE) // E5

        val now = clock.instant()
        val id = UuidV7.generate(now)
        val total = waiting.sumOf { it.quota }
        val entry =
            postings.post( // E6: the ledger's refusals (an inactive account or dimension value, a dimension required, too many lines)
                PostingCommand(
                    document = DocumentRef(DocumentType.DEPRECIATION_RUN, id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = month.atEndOfMonth(),
                    concept = "Depreciación de activos fijos %02d/%d".format(month.monthValue, month.year),
                    reference = month.toString(),
                    lines = lines(waiting),
                    actor = session.userId,
                ),
            )
        val at = now.toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO depreciation_run (id, tenant_id, year, month, entry_id, asset_count, total, created_at, created_by, " +
                    "updated_at, updated_by) VALUES (:id, :tenant, :year, :month, :entry, :count, :total, :at, :user, :at, :user)",
            ).param("id", id)
            .param("tenant", tenant)
            .param("year", month.year)
            .param("month", month.monthValue)
            .param("entry", entry.id)
            .param("count", waiting.size)
            .param("total", total)
            .param("at", at)
            .param("user", session.userId)
            .update()
        waiting.forEach { a ->
            jdbc
                .sql(
                    "INSERT INTO depreciation_line (tenant_id, run_id, asset_id, year, month, amount, expense_account_id, " +
                        "accumulated_account_id, branch_id, cost_center_id, business_line_id, created_at, created_by) VALUES (:tenant, " +
                        ":run, :asset, :year, :month, :amount, :expense, :accumulated, :branch, :costCenter, :businessLine, :at, :user)",
                ).param("tenant", tenant)
                .param("run", id)
                .param("asset", a.id)
                .param("year", month.year)
                .param("month", month.monthValue)
                .param("amount", a.quota)
                .param("expense", a.expenseAccountId)
                .param("accumulated", a.accumulatedAccountId)
                .param("branch", a.branchId)
                .param("costCenter", a.costCenterId)
                .param("businessLine", a.businessLineId)
                .param("at", at)
                .param("user", session.userId)
                .update()
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "depreciation_run.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "year" to month.year,
                        "month" to month.monthValue,
                        "assets" to waiting.size,
                        "total" to total,
                        "entry" to entry.number,
                    ),
            ),
        )
        return checkNotNull(find(id, session.userId))
    }

    /** UC-AST-009. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): DepreciationRunResponse {
        lock()
        val tenant = TenantContext.require()
        val run =
            jdbc
                .sql(
                    "SELECT year, month, status, created_by, version FROM depreciation_run WHERE tenant_id = :tenant AND id = :id " +
                        "FOR NO KEY UPDATE",
                ).param("tenant", tenant)
                .param("id", id)
                .query { rs, _ ->
                    LockedRun(
                        rs.getInt("year"),
                        rs.getInt("month"),
                        rs.getString("status"),
                        rs.getObject("created_by", UUID::class.java),
                        rs.getLong("version"),
                    )
                }.optional()
                .orElse(null) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) // E2
        if (run.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to run.version))
        if (run.status != CONTABILIZADA) throw ApiException(AstErrorCode.AST_RUN_STATUS_INVALID, mapOf("status" to run.status)) // E3
        refuseVoidByAuthor(DocumentType.DEPRECIATION_RUN, run.createdBy, session.userId) // E4 (BR-APR-007)
        // Its assets locked in id order; none has a live depreciation of a later month (E5, BR-AST-011).
        jdbc
            .sql(
                "SELECT a.id FROM fixed_asset a WHERE a.tenant_id = :tenant AND a.id IN (SELECT l.asset_id FROM depreciation_line l " +
                    "WHERE l.tenant_id = :tenant AND l.run_id = :run) ORDER BY a.id FOR NO KEY UPDATE",
            ).param("tenant", tenant)
            .param("run", id)
            .query(UUID::class.java)
            .list()
        // E8 (slice 19b, BR-AST-011 as revised): none of its assets is written off, nor (slice 19c) sold; the write-off or the sale is
        // voided first (UC-AST-015, UC-SAL-004).
        jdbc
            .sql(
                "SELECT a.code FROM fixed_asset a WHERE a.tenant_id = :tenant AND a.status IN ('BAJA', 'VENDIDO') " +
                    "AND a.id IN (SELECT l.asset_id FROM depreciation_line l WHERE l.tenant_id = :tenant AND l.run_id = :run) ORDER BY a.code LIMIT 1",
            ).param("tenant", tenant)
            .param("run", id)
            .query(String::class.java)
            .optional()
            .ifPresent { throw ApiException(AstErrorCode.AST_ASSET_DISPOSED, mapOf("code" to it)) }
        jdbc
            .sql(
                "SELECT l.year, l.month FROM depreciation_line l JOIN depreciation_line m ON m.tenant_id = l.tenant_id " +
                    "AND m.asset_id = l.asset_id AND m.run_id = :run WHERE l.tenant_id = :tenant AND l.live " +
                    "AND (l.year, l.month) > (m.year, m.month) ORDER BY l.year, l.month LIMIT 1",
            ).param("tenant", tenant)
            .param("run", id)
            .query { rs, _ -> rs.getInt("year") to rs.getInt("month") }
            .optional()
            .ifPresent { (year, month) -> throw ApiException(AstErrorCode.AST_RUN_NOT_LATEST, mapOf("year" to year, "month" to month)) }
        // E6: the ledger reverses the entry on its date while its month is open, else today in the current month (BR-JRN-019, slice
        // 13b: the closed month's assets then wait for no month, its quota lost as the 19 list's decision 7 says); a closed current
        // month refuses it (JRN_PERIOD_CLOSED), as a reconciled entry does.
        val voided = postings.voidFor(DocumentRef(DocumentType.DEPRECIATION_RUN, id), reason, session.userId)
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "UPDATE depreciation_run SET status = 'ANULADA', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                    "updated_at = :now, updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id",
            ).param("reason", reason)
            .param("now", now)
            .param("user", session.userId)
            .param("tenant", tenant)
            .param("id", id)
            .update()
        jdbc
            .sql("UPDATE depreciation_line SET live = false WHERE tenant_id = :tenant AND run_id = :run")
            .param("tenant", tenant)
            .param("run", id)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "depreciation_run.void",
                entityType = ENTITY,
                entityId = id,
                severity = AuditSeverity.WARNING,
                before = mapOf("year" to run.year, "month" to run.month, "status" to CONTABILIZADA),
                after =
                    mapOf(
                        "year" to run.year,
                        "month" to run.month,
                        "status" to ANULADA,
                        "reason" to reason,
                        "reversal" to voided.firstOrNull()?.reversalNumber,
                    ),
            ),
        )
        return checkNotNull(find(id, session.userId))
    }

    /** UC-AST-008: newest month first, then newest run; filters year and status; with the months waiting up to today's. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        year: Int?,
        statuses: Set<String>,
        viewer: UUID,
    ): DepreciationRunList {
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        year?.let {
            conditions += "year = :year"
            params["year"] = it
        }
        if (statuses.isNotEmpty()) {
            conditions += "status IN (:statuses)"
            params["statuses"] = statuses.toList()
        }
        val descending = request.sort.firstOrNull()?.descending ?: true
        val order = if (descending) "year DESC, month DESC, id DESC" else "year, month, id"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM depreciation_run WHERE ${conditions.joinToString(
                        " AND ",
                    )} ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        val page = rows.take(request.size)
        return DepreciationRunList(
            items = responses(page, viewer),
            page = PageInfo(size = request.size, hasNext = rows.size > request.size),
            waiting = BusinessDate.today(clock).let { queue.waitingMonths(YearMonth.from(it), it) },
        )
    }

    fun find(
        id: UUID,
        viewer: UUID,
    ): DepreciationRunResponse? =
        jdbc
            .sql("SELECT $COLUMNS FROM depreciation_run WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)
            ?.let { responses(listOf(it), viewer).single() }

    private fun responses(
        rows: List<RunRow>,
        viewer: UUID,
    ): List<DepreciationRunResponse> {
        val entries = postings.states(rows.map { it.entryId })
        val names = actors.namesOf(rows.flatMap { listOfNotNull(it.createdBy, it.voidedBy) }.distinct())
        val live = rows.filter { it.status == CONTABILIZADA }.map { it.id }
        val blocking = blockingMonths(live)
        val disposed = disposedAssets(live)
        return rows.map { r ->
            val e = entries.getValue(r.entryId)
            DepreciationRunResponse(
                id = r.id,
                year = r.year,
                month = r.month,
                status = r.status,
                assetCount = r.assetCount,
                total = r.total,
                entry = DepreciationEntryRef(e.id, e.number, e.status, e.reversalNumber),
                createdAt = r.createdAt,
                createdBy = r.createdBy,
                createdByName = names[r.createdBy],
                voidReason = r.voidReason,
                voidedAt = r.voidedAt,
                voidedBy = r.voidedBy,
                voidedByName = r.voidedBy?.let(names::get),
                voidable = r.status == CONTABILIZADA && r.createdBy != viewer && r.id !in blocking && r.id !in disposed,
                blockingMonth = blocking[r.id],
                disposedAsset = disposed[r.id],
                version = r.version,
            )
        }
    }

    /**
     * UC-AST-008 (ASSETS-01): for each of [runIds], the earliest month in which one of its assets has a live depreciation after the
     * run's own, which is the month `void` names when it refuses (E5, [AstErrorCode.AST_RUN_NOT_LATEST]); a run nothing blocks is
     * missing. By
     * `depreciation_line_pk` (the run's lines) and `depreciation_line_live_uq` (each asset's live months): a page of runs and their
     * assets, no more.
     */
    private fun blockingMonths(runIds: List<UUID>): Map<UUID, BlockingMonth> {
        if (runIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT m.run_id, min(l.year * 100 + l.month) AS earliest FROM depreciation_line m " +
                    "JOIN depreciation_line l ON l.tenant_id = m.tenant_id AND l.asset_id = m.asset_id AND l.live " +
                    "AND (l.year, l.month) > (m.year, m.month) WHERE m.tenant_id = :tenant AND m.run_id IN (:runs) GROUP BY m.run_id",
            ).param("tenant", TenantContext.require())
            .param("runs", runIds)
            .query { rs, _ ->
                val earliest = rs.getInt("earliest")
                rs.getObject("run_id", UUID::class.java) to BlockingMonth(earliest / 100, earliest % 100)
            }.list()
            .toMap()
    }

    /**
     * UC-AST-008: for each of [runIds], the code of the first asset (by code) of the run that is written off or sold, which is what
     * `void` refuses (E8, [AstErrorCode.AST_ASSET_DISPOSED]); a run with none is missing.
     */
    private fun disposedAssets(runIds: List<UUID>): Map<UUID, String> {
        if (runIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT l.run_id, min(a.code) AS code FROM depreciation_line l " +
                    "JOIN fixed_asset a ON a.tenant_id = l.tenant_id AND a.id = l.asset_id AND a.status IN ('BAJA', 'VENDIDO') " +
                    "WHERE l.tenant_id = :tenant AND l.run_id IN (:runs) GROUP BY l.run_id",
            ).param("tenant", TenantContext.require())
            .param("runs", runIds)
            .query { rs, _ -> rs.getObject("run_id", UUID::class.java) to rs.getString("code") }
            .list()
            .toMap()
    }

    /** The company's depreciation, one writer at a time, until the end of the transaction. */
    private fun lock() = lockDepreciation(jdbc)

    /** BR-AST-009: one debit per expense account and one credit per accumulated account, per branch, cost centre and business line. */
    private fun lines(waiting: List<WaitingAsset>): List<PostingLine> {
        fun key(
            account: UUID,
            a: WaitingAsset,
        ) = listOf(account, a.branchId, a.costCenterId, a.businessLineId)
        val order = compareBy<List<UUID?>>({ it[0].toString() }, { it[1].toString() }, { it[2].toString() }, { it[3]?.toString() ?: "" })
        val debits = waiting.groupBy { key(it.expenseAccountId, it) }.toSortedMap(order)
        val credits = waiting.groupBy { key(it.accumulatedAccountId, it) }.toSortedMap(order)

        fun line(
            k: List<UUID?>,
            amount: Long,
            debit: Boolean,
        ) = PostingLine(
            accountId = checkNotNull(k[0]),
            debit = if (debit) amount else 0,
            credit = if (debit) 0 else amount,
            branchId = k[1],
            costCenterId = k[2],
            businessLineId = k[3],
        )
        return debits.map { (k, v) -> line(k, v.sumOf { it.quota }, true) } +
            credits.map { (k, v) -> line(k, v.sumOf { it.quota }, false) }
    }

    private fun waitingAsset(rs: ResultSet) =
        WaitingAsset(
            id = rs.getObject("id", UUID::class.java),
            expenseAccountId = rs.getObject("expense_account_id", UUID::class.java),
            accumulatedAccountId = rs.getObject("accumulated_account_id", UUID::class.java),
            branchId = rs.getObject("branch_id", UUID::class.java),
            costCenterId = rs.getObject("cost_center_id", UUID::class.java),
            businessLineId = rs.getObject("business_line_id", UUID::class.java),
            quota = rs.getLong("quota"),
        )

    private fun row(rs: ResultSet) =
        RunRow(
            id = rs.getObject("id", UUID::class.java),
            year = rs.getInt("year"),
            month = rs.getInt("month"),
            status = rs.getString("status"),
            assetCount = rs.getInt("asset_count"),
            total = rs.getLong("total"),
            entryId = rs.getObject("entry_id", UUID::class.java),
            createdAt = rs.getTimestamp("created_at").toInstant(),
            createdBy = rs.getObject("created_by", UUID::class.java),
            voidReason = rs.getString("void_reason"),
            voidedAt = rs.getTimestamp("voided_at")?.toInstant(),
            voidedBy = rs.getObject("voided_by", UUID::class.java),
            version = rs.getLong("version"),
        )

    private class WaitingAsset(
        val id: UUID,
        val expenseAccountId: UUID,
        val accumulatedAccountId: UUID,
        val branchId: UUID,
        val costCenterId: UUID,
        val businessLineId: UUID?,
        val quota: Long,
    )

    private class LockedRun(
        val year: Int,
        val month: Int,
        val status: String,
        val createdBy: UUID,
        val version: Long,
    )

    private class RunRow(
        val id: UUID,
        val year: Int,
        val month: Int,
        val status: String,
        val assetCount: Int,
        val total: Long,
        val entryId: UUID,
        val createdAt: Instant,
        val createdBy: UUID,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        val version: Long,
    )

    companion object {
        const val ENTITY = "depreciation_run"
        const val ENTRY_TYPE = "DEP"
        const val CONTABILIZADA = "CONTABILIZADA"
        const val ANULADA = "ANULADA"
        const val MONTH = "month"
        const val COLUMNS =
            "id, year, month, status, asset_count, total, entry_id, created_at, created_by, void_reason, voided_at, voided_by, version"
    }
}

/** UC-AST-007..009. */
@RestController
@Tag(name = "AST")
internal class DepreciationRunController(
    private val runs: DepreciationRunService,
    private val idempotency: Idempotency,
) {
    // UC-AST-008: offset paging without a total; filters year, status (repeatable); sortable by month (year and month, then the run),
    // the newest first by default.
    private val listSpec =
        ListSpec(
            sortable = setOf(MONTH),
            defaultSort = listOf(SortKey(MONTH, descending = true)),
            filters = setOf(YEAR, STATUS),
        )

    @RequiresPermission(AstPermissions.DEPRECIATION_POST)
    @PostMapping(PATH)
    @Operation(
        operationId = "generateDepreciation",
        summary = "UC-AST-007: Generate a month's depreciation",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The run with its entry",
                content = [Content(schema = Schema(implementation = DepreciationRunResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = DepreciationRunRequest::class))])
    fun generate(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val fields = JsonBody.of(body, YEAR, MONTH)
        val year = fields.integer(YEAR, 2000, 2999)
        val month = fields.integer(MONTH, 1, 12)
        fields.validate()
        val target = YearMonth.of(checkNotNull(year).toInt(), checkNotNull(month).toInt())
        return idempotency
            .run(key, "POST", PATH, body, session.userId) {
                val run = runs.generate(target, session)
                Created(201, mapOf(HttpHeaders.ETAG to IfMatch.etag(run.version)), run)
            }.toResponseEntity()
    }

    @RequiresPermission(AstPermissions.FIXED_ASSET_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listDepreciationRuns", summary = "UC-AST-008: List runs, and the open months still waiting")
    @Parameter(name = YEAR, `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "2000", maximum = "2999"))
    @Parameter(
        name = STATUS,
        `in` = ParameterIn.QUERY,
        description = "Repeatable",
        array = ArraySchema(schema = Schema(type = "string", allowableValues = ["CONTABILIZADA", "ANULADA"])),
    )
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(name = "sort", `in` = ParameterIn.QUERY, description = "`month` or `-month`", schema = Schema(type = "string"))
    fun list(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): DepreciationRunList {
        val list = listSpec.parse(request.parameterMap)
        val year =
            list.filter(YEAR).singleOrNull()?.let { it.toIntOrNull()?.takeIf { y -> y in 2000..2999 } ?: throw invalid(YEAR) }
                ?: if (list.filter(YEAR).isEmpty()) null else throw invalid(YEAR)
        val statuses = list.filter(STATUS).map { if (it in STATUSES) it else throw invalid(STATUS) }.toSet()
        return runs.list(list, year, statuses, session.userId)
    }

    @RequiresPermission(AstPermissions.DEPRECIATION_VOID)
    @PostMapping("$PATH/{id}/void")
    @Operation(
        operationId = "voidDepreciationRun",
        summary = "UC-AST-009: Void a depreciation run",
        responses = [
            ApiResponse(
                responseCode = "200",
                description = "The run, now ANULADA",
                headers = [Header(name = HttpHeaders.ETAG, schema = Schema(type = "string"))],
                content = [Content(schema = Schema(implementation = DepreciationRunResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = DepreciationRunVoidRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<DepreciationRunResponse> {
        val runId = JsonBody.parseUuid(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = 500, trim = true, singleLine = true)
        fields.validate()
        val version = IfMatch.parse(ifMatch)
        val voided = runs.void(runId, version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(voided.version)).body(voided)
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    companion object {
        const val PATH = "/api/v1/depreciation-runs"
        const val YEAR = "year"
        const val MONTH = "month"
        const val STATUS = "status"
        const val REASON = "reason"
        val STATUSES = setOf("CONTABILIZADA", "ANULADA")
    }
}

/**
 * The company's depreciation, one writer at a time, until the end of the transaction: a run's generation and void, and a write-off's
 * approval (slice 19b, BR-AST-018), which reads the asset's depreciation. Taken before any asset's lock.
 */
internal fun lockDepreciation(jdbc: JdbcClient) {
    jdbc
        .sql("SELECT pg_advisory_xact_lock(hashtextextended('assets.depreciation:' || CAST(:tenant AS text), 0))")
        .param("tenant", TenantContext.require())
        .query { _, _ -> 1 }
        .single()
}
