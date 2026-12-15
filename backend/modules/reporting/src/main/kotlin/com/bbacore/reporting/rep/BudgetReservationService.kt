package com.bbacore.reporting.rep

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.api.BudgetDocumentRef
import com.bbacore.purchasing.api.BudgetDocumentType
import com.bbacore.purchasing.api.BudgetDocuments
import com.bbacore.reporting.fin.RepPermissions
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** UC-REP-041's filters, already parsed. */
internal data class ReservationFilter(
    val year: Int,
    val month: Int?,
    val status: ReservationStatus?,
    val documentType: BudgetDocumentType?,
    val documentId: UUID?,
)

/**
 * UC-REP-041..043: the budget's reservations (BR-REP-033). A reservation sets an amount aside on a debit-direction cell of a month of
 * a year with a version in force; it counts as Comprometido until it is released or settled by its document ([BudgetCommitments]).
 * Plain SQL with a lock and a conditional update; the database keeps the same transitions (migration `rep_budget_reservation`).
 *
 * Lock order: the reservation `FOR NO KEY UPDATE` (with its `If-Match`), then the year's advisory lock ([BudgetService.lockYear]); a
 * creation takes the year's lock first and reads the version in force.
 */
@Service
internal class BudgetReservationService(
    private val jdbc: JdbcClient,
    private val budgets: BudgetService,
    private val commitments: BudgetCommitments,
    private val documents: BudgetDocuments,
    private val dimensions: Dimensions,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    // ---- UC-REP-041 ----------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: ReservationFilter,
        session: CurrentSession,
    ): ListResponse<BudgetReservationResponse> {
        val direction = if (request.sort.first().descending) "DESC" else "ASC"
        val order =
            (request.sort.map { "${SORT_COLUMNS.getValue(it.field)} ${if (it.descending) "DESC" else "ASC"}" } + "r.id $direction")
                .joinToString(", ")
        // Without `budget.read` only what the caller created, in SQL so the page of size + 1 is of what they may see.
        val own = RepPermissions.BUDGET_READ !in session.permissions
        val rows =
            jdbc
                .sql(
                    "SELECT ${BudgetCommitments.COLUMNS} FROM budget_reservation r WHERE r.tenant_id = :tenant " +
                        "AND r.fiscal_year = :year" +
                        (if (filter.month != null) " AND r.month = :month" else "") +
                        (if (filter.status != null) " AND r.status = :status" else "") +
                        (if (filter.documentType != null) " AND r.document_type = :documentType" else "") +
                        (if (filter.documentId != null) " AND r.document_id = :documentId" else "") +
                        (if (own) " AND r.created_by = :user" else "") +
                        " ORDER BY $order LIMIT :limit OFFSET :offset",
                ).param("tenant", TenantContext.require())
                .param("year", filter.year)
                .param("limit", request.size + 1)
                .param("offset", request.offset)
                .let { if (filter.month != null) it.param("month", filter.month) else it }
                .let { if (filter.status != null) it.param("status", filter.status.name) else it }
                .let { if (filter.documentType != null) it.param("documentType", filter.documentType.name) else it }
                .let { if (filter.documentId != null) it.param("documentId", filter.documentId) else it }
                .let { if (own) it.param("user", session.userId) else it }
                .query { rs, _ -> BudgetCommitments.row(rs) }
                .list()
        val shown = rows.take(request.size)
        val items = respond(shown)
        return ListResponse(items, PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    // ---- UC-REP-042 ----------------------------------------------------------------------------------------------------------------

    @Transactional
    fun create(
        year: Int,
        month: Int,
        cell: BudgetCell,
        amount: Long,
        reference: String,
        document: BudgetDocumentRef?,
        session: CurrentSession,
    ): BudgetReservationResponse {
        budgets.checkYear(year) // E3
        val tenant = TenantContext.require()
        budgets.lockYear(year)
        val version = inForce(year) ?: throw ApiException(RepErrorCode.REP_BUDGET_NO_VERSION_IN_FORCE, mapOf("year" to year)) // E4
        checkCell(cell) // E5
        // E6: the same for a missing and another company's document.
        if (document != null &&
            documents.states(listOf(document))[document] == null
        ) {
            throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        }
        // E7: compared without case, under the year's lock; the unique index (tenant, year, lower(reference)) is the backstop.
        val taken =
            jdbc
                .sql(
                    "SELECT 1 FROM budget_reservation WHERE tenant_id = :tenant AND fiscal_year = :year AND lower(reference) = lower(:ref)",
                ).param("tenant", tenant)
                .param("year", year)
                .param("ref", reference)
                .query(Int::class.java)
                .optional()
                .isPresent
        if (taken) throw ApiException(RepErrorCode.REP_BUDGET_RESERVATION_REFERENCE_TAKEN, mapOf("reference" to reference))
        val now = clock.instant()
        val id = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO budget_reservation (id, tenant_id, fiscal_year, month, account_id, cost_center_id, business_line_id, " +
                    "amount, reference, document_type, document_id, created_at, created_by, updated_at, updated_by) VALUES " +
                    "(:id, :tenant, :year, :month, :account, :costCenter, :businessLine, :amount, :ref, :documentType, :documentId, " +
                    ":now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", tenant)
            .param("year", year)
            .param("month", month)
            .param("account", cell.accountId)
            .param("costCenter", cell.costCenterId)
            .param("businessLine", cell.businessLineId)
            .param("amount", amount)
            .param("ref", reference)
            .param("documentType", document?.type?.name)
            .param("documentId", document?.id)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "budget_reservation.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "year" to year,
                        "month" to month,
                        "accountId" to cell.accountId.toString(),
                        "costCenterId" to cell.costCenterId?.toString(),
                        "businessLineId" to cell.businessLineId?.toString(),
                        "amount" to amount,
                        "reference" to reference,
                        "documentType" to document?.type?.name,
                        "documentId" to document?.id?.toString(),
                        "version" to version.number,
                    ),
            ),
        )
        return respond(listOf(checkNotNull(find(id, lock = false)))).single()
    }

    // ---- UC-REP-043 ----------------------------------------------------------------------------------------------------------------

    @Transactional
    fun release(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): BudgetReservationResponse {
        val row = find(id, lock = true) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (row.createdBy != session.userId && RepPermissions.BUDGET_APPROVE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to RepPermissions.BUDGET_APPROVE)) // E1
        }
        if (row.status != ReservationStatus.PENDIENTE) {
            throw ApiException(RepErrorCode.REP_BUDGET_RESERVATION_NOT_OPEN, mapOf("status" to row.status.name)) // E2
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        budgets.lockYear(row.year)
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE budget_reservation SET status = 'LIBERADA', released_by = :user, released_at = :now, updated_at = :now, " +
                        "updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'PENDIENTE'",
                ).param("user", session.userId)
                .param("now", now)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the reservation is locked and its version checked" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "budget_reservation.release",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("year" to row.year, "month" to row.month, "amount" to row.amount, "status" to row.status.name),
                after =
                    mapOf(
                        "year" to row.year,
                        "month" to row.month,
                        "amount" to row.amount,
                        "status" to ReservationStatus.LIBERADA.name,
                    ),
            ),
        )
        return respond(listOf(checkNotNull(find(id, lock = false)))).single()
    }

    // ---- shared --------------------------------------------------------------------------------------------------------------------

    private fun find(
        id: UUID,
        lock: Boolean,
    ): ReservationRow? =
        jdbc
            .sql(
                "SELECT ${BudgetCommitments.COLUMNS} FROM budget_reservation r WHERE r.tenant_id = :tenant AND r.id = :id" +
                    if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> BudgetCommitments.row(rs) }
            .optional()
            .orElse(null)

    /** The year's version in force. */
    private fun inForce(year: Int): BudgetVersionRef? =
        jdbc
            .sql("SELECT id, number FROM budget_version WHERE tenant_id = :tenant AND fiscal_year = :year AND status = 'APROBADA'")
            .param("tenant", TenantContext.require())
            .param("year", year)
            .query { rs, _ -> BudgetVersionRef(rs.getObject("id", UUID::class.java), rs.getInt("number")) }
            .optional()
            .orElse(null)

    /**
     * E5 (BR-REP-033, BR-REP-014): an account of the company that is a posting account (`NOT_POSTING`), active (`INACTIVE`) and on the
     * debit side (`NOT_DEBIT_SIDE`); a cost centre and a business line of the company (`NOT_FOUND`) that are active (`INACTIVE`). A
     * missing and another company's value answer the same.
     */
    private fun checkCell(cell: BudgetCell) {
        fun invalid(
            field: String,
            reason: String,
        ): Nothing = throw ApiException(RepErrorCode.REP_BUDGET_RESERVATION_CELL_INVALID, mapOf("field" to field, "reason" to reason))
        val account =
            jdbc
                .sql("SELECT code, role, status FROM account WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", cell.accountId)
                .query { rs, _ -> Triple(rs.getString("code"), rs.getString("role"), rs.getString("status")) }
                .optional()
                .orElse(null) ?: invalid(ACCOUNT_ID, NOT_FOUND)
        val (code, role, status) = account
        when {
            role != "POSTING" -> invalid(ACCOUNT_ID, "NOT_POSTING")
            status != "ACTIVE" -> invalid(ACCOUNT_ID, "INACTIVE")
            code.first() !in '1'..'6' || budgetCreditSide(code) -> invalid(ACCOUNT_ID, "NOT_DEBIT_SIDE")
        }
        val found =
            dimensions.findAll(
                mapOf(
                    DimensionKind.COST_CENTER to setOfNotNull(cell.costCenterId),
                    DimensionKind.BUSINESS_LINE to setOfNotNull(cell.businessLineId),
                ),
                forShare = true,
            )
        listOf(
            Triple(COST_CENTER_ID, cell.costCenterId, DimensionKind.COST_CENTER),
            Triple(BUSINESS_LINE_ID, cell.businessLineId, DimensionKind.BUSINESS_LINE),
        ).forEach { (field, id, kind) ->
            if (id == null) return@forEach
            val value = found[kind]?.get(id) ?: invalid(field, NOT_FOUND)
            if (!value.active) invalid(field, "INACTIVE")
        }
    }

    /** The answer of each of [rows] (UC-REP-041's item): the names, the documents' numbers and what counts now. */
    private fun respond(rows: List<ReservationRow>): List<BudgetReservationResponse> {
        if (rows.isEmpty()) return emptyList()
        val counts = commitments.count(rows)
        val accounts = accountsOf(rows.map { it.cell.accountId }.toSet())
        val dims = dimensionsOf(rows.flatMap { listOfNotNull(it.cell.costCenterId, it.cell.businessLineId) }.toSet())
        val names = actors.namesOf(rows.flatMap { listOfNotNull(it.createdBy, it.releasedBy) }.toSet())
        return rows.map { r ->
            val count = counts.getValue(r.id)
            BudgetReservationResponse(
                id = r.id,
                year = r.year,
                month = r.month,
                cell =
                    ReservationCell(
                        account = accounts.getValue(r.cell.accountId),
                        costCenter = r.cell.costCenterId?.let(dims::get),
                        businessLine = r.cell.businessLineId?.let(dims::get),
                    ),
                amount = r.amount,
                reference = r.reference,
                document = r.documentType?.let { ReservationDocument(it.name, checkNotNull(r.documentId), count.documentNumber) },
                status = r.status.name,
                settled = count.settled,
                counted = count.counted,
                createdBy = BudgetPersonRef(r.createdBy, names[r.createdBy]),
                createdAt = r.createdAt,
                releasedBy = r.releasedBy?.let { BudgetPersonRef(it, names[it]) },
                releasedAt = r.releasedAt,
                version = r.version,
            )
        }
    }

    private fun accountsOf(ids: Set<UUID>): Map<UUID, BudgetExecutionAccount> =
        jdbc
            .sql("SELECT id, code, name, status FROM account WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.sorted().toTypedArray()))
            .query { rs, _ ->
                BudgetExecutionAccount(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getString("status"),
                )
            }.list()
            .associateBy { it.id }

    /** Cost centres and business lines by id: the two kinds hold distinct ids (uuidv7), so one map serves both. */
    private fun dimensionsOf(ids: Set<UUID>): Map<UUID, BudgetDimensionRef> {
        if (ids.isEmpty()) return emptyMap()
        return listOf("cost_center", "business_line")
            .flatMap { table ->
                jdbc
                    .sql("SELECT id, code, name FROM $table WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
                    .param("tenant", TenantContext.require())
                    .param("ids", SqlArrayValue("uuid", *ids.sorted().toTypedArray()))
                    .query { rs, _ ->
                        BudgetDimensionRef(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name"))
                    }.list()
            }.associateBy { it.id }
    }

    internal companion object {
        const val ENTITY = "budget_reservation"
        const val ACCOUNT_ID = "accountId"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val NOT_FOUND = "NOT_FOUND"

        /** UC-REP-041's sort whitelist: the field to its column. */
        val SORT_COLUMNS =
            mapOf(
                "createdAt" to "r.created_at",
                "month" to "r.month",
                "amount" to "r.amount",
                "reference" to "r.reference",
            )
    }
}
