package com.bbacore.partners.cli

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.util.UUID

/**
 * UC-CLI-026..030: the store-credit matrix's versions and their ranges (BR-CLI-019, BR-CLI-020). Plain SQL with a lock and a
 * conditional update for every write, as the budget's versions (`reporting.rep.BudgetService`, the shape this copies); the database
 * keeps the same rules (migration `cli_store_credit_matrix`). A change, a submission and a decision take the version through [lock]:
 * the version `FOR NO KEY UPDATE` with its `If-Match`, then (a decision) its round, inside the engine, then the version in force. A
 * creation takes the tenant's transaction-level advisory lock ([lockMatrices]), then the version in force `FOR SHARE`. The round is
 * the engine's subject `STORE_CREDIT_MATRIX` (ADR-0017, the amendment of T-AR).
 */
@Service
internal class StoreCreditMatrixService(
    private val jdbc: JdbcClient,
    private val approvals: Approvals,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    // ---- UC-CLI-026 ---------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        statuses: Set<MatrixStatus>,
        sort: List<SortKey>,
    ): MatrixListResponse {
        val tenant = TenantContext.require()
        val all =
            jdbc
                .sql("SELECT $COLUMNS FROM store_credit_matrix v WHERE v.tenant_id = :tenant ORDER BY v.number DESC")
                .param("tenant", tenant)
                .query { rs, _ -> row(rs) }
                .list()
        val counts =
            jdbc
                .sql(
                    "SELECT matrix_id, count(*) AS n FROM store_credit_matrix_range WHERE tenant_id = :tenant GROUP BY matrix_id ORDER BY matrix_id",
                ).param("tenant", tenant)
                .query { rs, _ -> rs.getObject("matrix_id", UUID::class.java) to rs.getInt("n") }
                .list()
                .toMap()
        val numbers = all.associate { it.id to it.number }
        val names = actors.namesOf(all.flatMap { listOfNotNull(it.createdBy, it.discardedBy) }.distinct())
        val closed =
            approvals.summaries(all.filter { it.status.closedByRound() }.mapNotNull { it.currentRoundId }).mapValues { it.value.closedAt }
        val ascending = sort.firstOrNull()?.let { !it.descending } ?: false
        val shown = all.filter { statuses.isEmpty() || it.status in statuses }.let { if (ascending) it.reversed() else it }
        return MatrixListResponse(
            inForce =
                all.firstOrNull { it.status == MatrixStatus.APROBADA }?.let { forced ->
                    MatrixInForceRef(forced.id, forced.number, forced.currentRoundId?.let { closed[it] })
                },
            items =
                shown.map {
                    MatrixItem(
                        id = it.id,
                        number = it.number,
                        status = it.status,
                        basedOn = it.basedOnId?.let { based -> MatrixRef(based, checkNotNull(numbers[based])) },
                        createdBy = MatrixPersonRef(it.createdBy, names[it.createdBy]),
                        createdAt = it.createdAt,
                        approvedAt = it.currentRoundId?.takeIf { _ -> it.status.closedByRound() }?.let { round -> closed[round] },
                        supersededAt = it.supersededAt,
                        discardedBy = it.discardedBy?.let { who -> MatrixPersonRef(who, names[who]) },
                        discardedAt = it.discardedAt,
                        inForce = it.status == MatrixStatus.APROBADA,
                        rangeCount = counts[it.id] ?: 0,
                        version = it.version,
                    )
                },
        )
    }

    @Transactional(readOnly = true)
    fun get(id: UUID): MatrixResponse = detail(find(id, lock = false) ?: throw notFound())

    // ---- UC-CLI-027 ---------------------------------------------------------------------------------------------------------------

    /** A draft: a copy of the version in force, or V270's example (L28740) when none is in force. */
    @Transactional
    fun create(session: CurrentSession): MatrixResponse {
        val tenant = TenantContext.require()
        lockMatrices()
        // The version in force, shared until the copy is in (store_credit_matrix_in_force_uq).
        val inForce =
            jdbc
                .sql("SELECT $COLUMNS FROM store_credit_matrix v WHERE v.tenant_id = :tenant AND v.status = 'APROBADA' FOR SHARE")
                .param("tenant", tenant)
                .query { rs, _ -> row(rs) }
                .optional()
                .orElse(null)
        openMatrix()?.let { throw ApiException(CliErrorCode.CLI_MATRIX_OPEN, mapOf("matrixId" to it.toString())) } // E2
        val number =
            jdbc
                .sql("SELECT coalesce(max(number), 0) + 1 FROM store_credit_matrix WHERE tenant_id = :tenant")
                .param("tenant", tenant)
                .query(Int::class.java)
                .single()
        val now = clock.instant()
        val id = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO store_credit_matrix (id, tenant_id, number, based_on_id, created_at, created_by, updated_at, updated_by) " +
                    "VALUES (:id, :tenant, :number, :basedOn, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", tenant)
            .param("number", number)
            .param("basedOn", inForce?.id)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        val copied =
            if (inForce != null) {
                jdbc
                    .sql(
                        "INSERT INTO store_credit_matrix_range (tenant_id, matrix_id, row_no, ceiling, first_purchase, second_purchase) " +
                            "SELECT tenant_id, :id, row_no, ceiling, first_purchase, second_purchase FROM store_credit_matrix_range " +
                            "WHERE tenant_id = :tenant AND matrix_id = :from ORDER BY row_no",
                    ).param("id", id)
                    .param("tenant", tenant)
                    .param("from", inForce.id)
                    .update()
            } else {
                EXAMPLE.forEachIndexed { index, range -> insertRange(tenant, id, index + 1, range) }
                EXAMPLE.size
            }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "store_credit_matrix.create",
                entityType = ENTITY,
                entityId = id,
                after = mapOf("number" to number, "basedOn" to inForce?.number, "rangeCount" to copied),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)))
    }

    // ---- UC-CLI-028 ---------------------------------------------------------------------------------------------------------------

    /** The draft's whole set of ranges, replaced as sent (rows numbered by their order). */
    @Transactional
    fun replaceRanges(
        id: UUID,
        expectedVersion: Long,
        ranges: List<MatrixRangeCommand>,
        session: CurrentSession,
    ): MatrixResponse {
        val row = lock(id, expectedVersion)
        if (row.status != MatrixStatus.BORRADOR) throw statusInvalid(row) // E2
        if (row.createdBy != session.userId) throw ApiException(CliErrorCode.CLI_MATRIX_NOT_DRAFT_CREATOR) // E1
        validate(ranges) // E3
        val tenant = TenantContext.require()
        val old = rangesOf(id)
        jdbc
            .sql("DELETE FROM store_credit_matrix_range WHERE tenant_id = :tenant AND matrix_id = :id")
            .param("tenant", tenant)
            .param("id", id)
            .update()
        ranges.forEachIndexed { index, range ->
            insertRange(
                tenant,
                id,
                index + 1,
                StoreCreditRangeValue(range.ceiling, range.firstPurchase.toInt(), range.secondPurchase.toInt()),
            )
        }
        val updated =
            jdbc
                .sql(
                    "UPDATE store_credit_matrix SET updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'BORRADOR'",
                ).param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", tenant)
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the matrix is locked and its version checked" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "store_credit_matrix.update",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "rangeCount" to old.size),
                // By row position (UC-CLI-028): rows past the old count are added, past the new count removed, the others changed when
                // any of their three values differ.
                after =
                    mapOf(
                        "number" to row.number,
                        "rangeCount" to ranges.size,
                        "added" to maxOf(0, ranges.size - old.size),
                        "changed" to
                            ranges.zip(old).count { (new, was) ->
                                new.ceiling != was.ceiling ||
                                    new.firstPurchase.toInt() != was.first ||
                                    new.secondPurchase.toInt() != was.second
                            },
                        "removed" to maxOf(0, old.size - ranges.size),
                    ),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)))
    }

    /** UC-CLI-028 E3: at least a range, the ceilings 1 to 10^12 and strictly increasing, the instalments 1 to 120. */
    private fun validate(ranges: List<MatrixRangeCommand>) {
        if (ranges.isEmpty()) throw invalidRanges(0, "EMPTY")
        var previous = 0L
        ranges.forEachIndexed { index, range ->
            if (range.ceiling !in 1..MAX_CEILING || range.ceiling <= previous) throw invalidRanges(index + 1, "CEILING")
            if (range.firstPurchase !in 1..MAX_INSTALMENTS || range.secondPurchase !in 1..MAX_INSTALMENTS) {
                throw invalidRanges(index + 1, "INSTALMENTS")
            }
            previous = range.ceiling
        }
    }

    private fun invalidRanges(
        row: Int,
        reason: String,
    ) = ApiException(CliErrorCode.CLI_MATRIX_RANGES_INVALID, mapOf("row" to row, "reason" to reason))

    private fun insertRange(
        tenant: UUID,
        id: UUID,
        rowNo: Int,
        range: StoreCreditRangeValue,
    ) {
        jdbc
            .sql(
                "INSERT INTO store_credit_matrix_range (tenant_id, matrix_id, row_no, ceiling, first_purchase, second_purchase) " +
                    "VALUES (:tenant, :id, :row, :ceiling, :first, :second)",
            ).param("tenant", tenant)
            .param("id", id)
            .param("row", rowNo)
            .param("ceiling", range.ceiling)
            .param("first", range.first)
            .param("second", range.second)
            .update()
    }

    @Transactional
    fun discard(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): MatrixResponse {
        val prepares = CliPermissions.STORE_CREDIT_MATRIX_PREPARE in session.permissions
        val approves = CliPermissions.STORE_CREDIT_MATRIX_APPROVE in session.permissions
        // E1: holding neither code (the endpoint is @AuthenticatedOnly).
        if (!prepares && !approves) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to CliPermissions.STORE_CREDIT_MATRIX_PREPARE))
        }
        val row = lock(id, expectedVersion)
        if (row.status != MatrixStatus.BORRADOR) throw statusInvalid(row) // E2
        if (!(prepares && row.createdBy == session.userId) && !approves) throw ApiException(CliErrorCode.CLI_MATRIX_NOT_DRAFT_CREATOR)
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE store_credit_matrix SET status = 'DESCARTADA', discarded_by = :user, discarded_at = :now, updated_at = :now, " +
                        "updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'BORRADOR'",
                ).param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the matrix is locked and its version checked" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "store_credit_matrix.discard",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to MatrixStatus.DESCARTADA.name),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)))
    }

    // ---- UC-CLI-029 ---------------------------------------------------------------------------------------------------------------

    /** The draft's creator opens its round (one step); its ranges then freeze (BR-CLI-020). */
    @Transactional
    fun submit(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): MatrixResponse {
        val row = lock(id, expectedVersion)
        if (row.status != MatrixStatus.BORRADOR) throw statusInvalid(row) // E2
        if (row.createdBy != session.userId) throw ApiException(CliErrorCode.CLI_MATRIX_NOT_DRAFT_CREATOR) // E1
        if (rangeCount(id) == 0) throw invalidRanges(0, "EMPTY") // E3
        val round = approvals.submit(Subject(SubjectType.STORE_CREDIT_MATRIX, id), session.userId)
        val updated =
            jdbc
                .sql(
                    "UPDATE store_credit_matrix SET status = 'EN_APROBACION', current_round_id = :round, updated_at = :now, " +
                        "updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'BORRADOR'",
                ).param("round", round.id)
                .param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the matrix is locked and its version checked" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "store_credit_matrix.submit",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to MatrixStatus.EN_APROBACION.name, "round" to round.number),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)))
    }

    // ---- UC-CLI-030 ---------------------------------------------------------------------------------------------------------------

    /**
     * Another person approves the version (the engine refuses its submitter, BR-APR-002, ADMIN included); the version in force, if
     * any, goes `REEMPLAZADA` first, since `store_credit_matrix_in_force_uq` is not deferrable and the deferred
     * `store_credit_matrix_superseded_tg` checks the newer one at commit. Locks: the version, then its round (inside
     * `Approvals.approve`), then the tenant's lock ([lockMatrices]) and the version in force.
     */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): MatrixResponse {
        val row = lock(id, expectedVersion)
        if (row.status != MatrixStatus.EN_APROBACION) throw statusInvalid(row) // E2
        approvals.approve(checkNotNull(row.currentRoundId), session.userId) // E1
        lockMatrices()
        val tenant = TenantContext.require()
        // At most one row: store_credit_matrix_in_force_uq (tenant_id) WHERE status = 'APROBADA'.
        val replaced =
            jdbc
                .sql(
                    "SELECT id, number, version FROM store_credit_matrix WHERE tenant_id = :tenant AND status = 'APROBADA' FOR NO KEY UPDATE",
                ).param("tenant", tenant)
                .query { rs, _ -> Triple(rs.getObject("id", UUID::class.java), rs.getInt("number"), rs.getLong("version")) }
                .optional()
                .orElse(null)
        // The version in force is always the one this version copied, and the first version finds none (BR-CLI-020).
        check(replaced?.first == row.basedOnId) { "the version in force is not the one this version copied" }
        val now = clock.instant().toSqlTimestamp()
        replaced?.let { (oldId, _, oldVersion) ->
            val superseded =
                jdbc
                    .sql(
                        "UPDATE store_credit_matrix SET status = 'REEMPLAZADA', superseded_at = :now, updated_at = :now, " +
                            "updated_by = :user, " +
                            "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version " +
                            "AND status = 'APROBADA'",
                    ).param("now", now)
                    .param("user", session.userId)
                    .param("tenant", tenant)
                    .param("id", oldId)
                    .param("version", oldVersion)
                    .update()
            check(superseded == 1) { "the version in force is locked" }
        }
        val updated =
            jdbc
                .sql(
                    "UPDATE store_credit_matrix SET status = 'APROBADA', approved_at = :now, updated_at = :now, updated_by = :user, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'EN_APROBACION'",
                ).param("now", now)
                .param("user", session.userId)
                .param("tenant", tenant)
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the matrix is locked and its version checked" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "store_credit_matrix.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to MatrixStatus.APROBADA.name, "replaced" to replaced?.second),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)))
    }

    /** Another person sends the version back to its creator with [reason]. */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): MatrixResponse {
        val row = lock(id, expectedVersion)
        if (row.status != MatrixStatus.EN_APROBACION) throw statusInvalid(row) // E2
        approvals.reject(checkNotNull(row.currentRoundId), session.userId, reason) // E1
        val updated =
            jdbc
                .sql(
                    "UPDATE store_credit_matrix SET status = 'BORRADOR', updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'EN_APROBACION'",
                ).param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the matrix is locked and its version checked" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "store_credit_matrix.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to MatrixStatus.BORRADOR.name, "reason" to reason),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)))
    }

    // ---- shared -------------------------------------------------------------------------------------------------------------------

    /** The version [id] locked `FOR NO KEY UPDATE` and checked against the client's [expectedVersion]: `404`, or `412`. */
    private fun lock(
        id: UUID,
        expectedVersion: Long,
    ): MatrixRow {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        return row
    }

    /**
     * The tenant's transaction-level advisory lock. A creation takes it before reading the versions, so two creations are
     * serialised and the second sees the first's draft; an approval takes it after the version and its round and before the version
     * in force, so a creation never reads the tenant between the old version replaced and the new one approved.
     */
    private fun lockMatrices() {
        jdbc
            .sql("SELECT pg_advisory_xact_lock(hashtextextended('partners.store-credit-matrix:' || CAST(:tenant AS text), 0))")
            .param("tenant", TenantContext.require())
            .query { _, _ -> 1 }
            .single()
    }

    private fun find(
        id: UUID,
        lock: Boolean,
    ): MatrixRow? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM store_credit_matrix v WHERE v.tenant_id = :tenant AND v.id = :id" +
                    if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun openMatrix(): UUID? =
        jdbc
            .sql("SELECT id FROM store_credit_matrix WHERE tenant_id = :tenant AND status IN ('BORRADOR', 'EN_APROBACION')")
            .param("tenant", TenantContext.require())
            .query(UUID::class.java)
            .optional()
            .orElse(null)

    private fun rangesOf(id: UUID): List<StoreCreditRangeValue> =
        jdbc
            .sql(
                "SELECT ceiling, first_purchase, second_purchase FROM store_credit_matrix_range " +
                    "WHERE tenant_id = :tenant AND matrix_id = :id ORDER BY row_no",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> StoreCreditRangeValue(rs.getLong("ceiling"), rs.getInt("first_purchase"), rs.getInt("second_purchase")) }
            .list()

    private fun rangeCount(id: UUID): Int =
        jdbc
            .sql("SELECT count(*) FROM store_credit_matrix_range WHERE tenant_id = :tenant AND matrix_id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(Int::class.java)
            .single()

    private fun detail(row: MatrixRow): MatrixResponse {
        val tenant = TenantContext.require()
        val ranges =
            jdbc
                .sql(
                    "SELECT row_no, ceiling, first_purchase, second_purchase FROM store_credit_matrix_range " +
                        "WHERE tenant_id = :tenant AND matrix_id = :id ORDER BY row_no",
                ).param("tenant", tenant)
                .param("id", row.id)
                .query { rs, _ ->
                    MatrixRangeResponse(
                        rs.getInt("row_no"),
                        rs.getLong("ceiling"),
                        rs.getInt("first_purchase"),
                        rs.getInt("second_purchase"),
                    )
                }.list()
        val basedOn =
            row.basedOnId?.let { based ->
                jdbc
                    .sql("SELECT number FROM store_credit_matrix WHERE tenant_id = :tenant AND id = :id")
                    .param("tenant", tenant)
                    .param("id", based)
                    .query(Int::class.java)
                    .single()
                    .let { MatrixRef(based, it) }
            }
        val approvedAt =
            row.currentRoundId?.takeIf { row.status.closedByRound() }?.let { approvals.summaries(listOf(it))[it]?.closedAt }
        val people = listOfNotNull(row.createdBy, row.discardedBy).distinct()
        val names = actors.namesOf(people)
        return MatrixResponse(
            id = row.id,
            number = row.number,
            status = row.status,
            basedOn = basedOn,
            createdBy = MatrixPersonRef(row.createdBy, names[row.createdBy]),
            createdAt = row.createdAt,
            approvedAt = approvedAt,
            supersededAt = row.supersededAt,
            discardedBy = row.discardedBy?.let { MatrixPersonRef(it, names[it]) },
            discardedAt = row.discardedAt,
            inForce = row.status == MatrixStatus.APROBADA,
            ranges = ranges,
            rounds = rounds(row),
            version = row.version,
        )
    }

    /** The version's rounds, newest first: who submitted each, and the step that closed it with a rejection's reason. */
    private fun rounds(row: MatrixRow): List<MatrixRoundResponse> {
        if (row.currentRoundId == null) return emptyList()
        return approvals.history(Subject(SubjectType.STORE_CREDIT_MATRIX, row.id)).map { round ->
            val submit = round.steps.firstOrNull { it.kind == StepKind.SUBMIT }
            val close = round.steps.lastOrNull { it.kind == StepKind.APPROVE || it.kind == StepKind.REJECT }
            MatrixRoundResponse(
                id = round.id,
                number = round.number,
                status = round.status.name,
                stepCount = round.stepCount,
                submittedBy = submit?.actorId,
                closedBy = close?.actorId,
                closedAt = close?.occurredAt,
                reason = close?.reason,
            )
        }
    }

    private fun statusInvalid(row: MatrixRow) = ApiException(CliErrorCode.CLI_MATRIX_STATUS_INVALID, mapOf("status" to row.status.name))

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun MatrixStatus.closedByRound() = this == MatrixStatus.APROBADA || this == MatrixStatus.REEMPLAZADA

    private fun row(rs: ResultSet) =
        MatrixRow(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getInt("number"),
            status = MatrixStatus.valueOf(rs.getString("status")),
            basedOnId = rs.getObject("based_on_id", UUID::class.java),
            currentRoundId = rs.getObject("current_round_id", UUID::class.java),
            supersededAt = rs.getTimestamp("superseded_at")?.toInstant(),
            discardedBy = rs.getObject("discarded_by", UUID::class.java),
            discardedAt = rs.getTimestamp("discarded_at")?.toInstant(),
            createdBy = rs.getObject("created_by", UUID::class.java),
            createdAt = rs.instant("created_at"),
            version = rs.getLong("version"),
        )

    /** A range as written: the ceiling and the two instalment counts. */
    private data class StoreCreditRangeValue(
        val ceiling: Long,
        val first: Int,
        val second: Int,
    )

    private companion object {
        const val ENTITY = "store_credit_matrix"
        const val MAX_CEILING = 1_000_000_000_000L
        const val MAX_INSTALMENTS = 120L
        const val COLUMNS =
            "v.id, v.number, v.status, v.based_on_id, v.current_round_id, v.superseded_at, v.discarded_by, v.discarded_at, " +
                "v.created_by, v.created_at, v.version"

        /** V270's example matrix (L28740), read as cents: Q500, Q1,000, Q1,500 and Q2,000 (decision of the T-AR A1 docs). */
        val EXAMPLE =
            listOf(
                StoreCreditRangeValue(50_000, 4, 2),
                StoreCreditRangeValue(100_000, 6, 3),
                StoreCreditRangeValue(150_000, 6, 3),
                StoreCreditRangeValue(200_000, 6, 3),
            )
    }
}
