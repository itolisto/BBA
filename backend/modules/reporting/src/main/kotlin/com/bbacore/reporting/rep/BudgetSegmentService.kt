package com.bbacore.reporting.rep

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.reporting.fin.RepPermissions
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.util.UUID

/**
 * UC-REP-032..039: the budget's segments (BR-REP-030..032). A segment is a set of cells of one year that a line manager or a preparer
 * saves, one person after another, and a holder of `budget.approve` who is none of its editors approves whole: the cells replace
 * theirs in a copy of the version in force, which becomes the new version in force (BR-REP-030). Plain SQL with a lock and a
 * conditional update for every write; the database keeps the same transitions (migration `rep_budget_segment`).
 *
 * Lock order: the segment `FOR NO KEY UPDATE` (with its `If-Match`), then its round (the engine's), then the year's advisory lock
 * ([BudgetService.lockYear]), the version in force `FOR NO KEY UPDATE` and the year's periods `FOR SHARE` (as UC-REP-015).
 */
@Service
internal class BudgetSegmentService(
    private val jdbc: JdbcClient,
    private val approvals: Approvals,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val budgets: BudgetService,
    private val floor: BudgetFloor,
    private val clock: Clock,
) {
    // ---- reads (UC-REP-032, UC-REP-033) --------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        year: Int,
        status: SegmentStatus?,
        session: CurrentSession,
    ): BudgetSegmentListResponse {
        val tenant = TenantContext.require()
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS, " +
                        "(SELECT count(*) FROM budget_segment_line l WHERE l.tenant_id = g.tenant_id AND l.segment_id = g.id) " +
                        "AS line_count FROM budget_segment g WHERE g.tenant_id = :tenant AND g.fiscal_year = :year" +
                        (if (status != null) " AND g.status = :status" else "") +
                        " ORDER BY g.number DESC, g.id DESC",
                ).param("tenant", tenant)
                .param("year", year)
                .let { if (status != null) it.param("status", status.name) else it }
                .query { rs, _ -> row(rs) to rs.getInt("line_count") }
                .list()
        // Without `budget.read` only what is theirs; a manager who sees a segment only for a line they manage counts the cells of
        // their lines alone, as the segment's page shows them (UC-REP-032, UC-REP-033).
        val visible =
            rows.filter { (segment, _) -> seen(segment, session) }.map { (segment, count) ->
                val only = scope(segment, session)
                segment to if (only == null) count else lines(segment.id).count { it.businessLine?.id in only }
            }
        val names = actors.namesOf(visible.map { it.first.createdBy }.toSet())
        return BudgetSegmentListResponse(
            year,
            visible.map { (segment, count) ->
                BudgetSegmentItem(
                    id = segment.id,
                    year = segment.year,
                    number = segment.number,
                    kind = segment.kind,
                    status = segment.status,
                    scope = segment.scope,
                    createdBy = BudgetPersonRef(segment.createdBy, names[segment.createdBy]),
                    createdAt = segment.createdAt,
                    lineCount = count,
                    version = segment.version,
                )
            },
        )
    }

    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): BudgetSegmentResponse {
        // A segment the caller may not see is not found (as another company's), so its existence is not told.
        val row = find(id, lock = false)?.takeIf { seen(it, session) } ?: throw notFound()
        return detail(row, session)
    }

    // ---- UC-REP-034 ----------------------------------------------------------------------------------------------------------------

    @Transactional
    fun create(
        year: Int,
        kind: SegmentKind,
        scope: String,
        session: CurrentSession,
    ): BudgetSegmentResponse {
        mayPrepare(session)
        budgets.checkYear(year) // E3
        val tenant = TenantContext.require()
        budgets.lockYear(year)
        val inForce = inForce(year)
        val number =
            jdbc
                .sql("SELECT coalesce(max(number), 0) + 1 FROM budget_segment WHERE tenant_id = :tenant AND fiscal_year = :year")
                .param("tenant", tenant)
                .param("year", year)
                .query(Int::class.java)
                .single()
        // BR-REP-030: an adjustment starts from the amounts in force, so the year needs a version in force.
        if (kind == SegmentKind.AJUSTE && inForce == null) {
            throw ApiException(RepErrorCode.REP_BUDGET_NO_VERSION_IN_FORCE, mapOf("year" to year))
        }
        val now = clock.instant()
        val id = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO budget_segment (id, tenant_id, fiscal_year, number, kind, scope, based_on_id, created_at, created_by, " +
                    "updated_at, updated_by) VALUES (:id, :tenant, :year, :number, :kind, :scope, :basedOn, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", tenant)
            .param("year", year)
            .param("number", number)
            .param("kind", kind.name)
            .param("scope", scope)
            .param("basedOn", inForce?.id)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        addEditor(id, session.userId)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "budget_segment.create",
                entityType = ENTITY,
                entityId = id,
                after = mapOf("year" to year, "number" to number, "kind" to kind.name, "scope" to scope, "basedOn" to inForce?.number),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)), session)
    }

    // ---- UC-REP-035 ----------------------------------------------------------------------------------------------------------------

    @Transactional
    fun replaceLines(
        id: UUID,
        expectedVersion: Long,
        body: BudgetLinesBody,
        session: CurrentSession,
    ): BudgetSegmentResponse {
        val lines = body.lines
        mayPrepare(session)
        val row = lock(id, expectedVersion, session)
        if (row.status != SegmentStatus.BORRADOR) throw statusInvalid(row) // E2
        budgets.checkYear(row.year) // E3
        val tenant = TenantContext.require()
        budgets.lockYear(row.year)
        val sent =
            lines.map { line ->
                val amounts = line.months?.let { BudgetAmounts(it) } ?: BudgetAmounts.equalParts(checkNotNull(line.annual))
                if (line.annual != null && line.months != null && amounts.annual != line.annual) {
                    throw ApiException(
                        RepErrorCode.REP_BUDGET_MONTHS_MISMATCH,
                        mapOf("accountId" to line.accountId.toString(), "annual" to line.annual, "sum" to amounts.annual),
                    )
                }
                line.cell to amounts
            }
        val stored = lines(id).associateBy { it.cell }
        // BR-REP-030: a manager edits only the business lines assigned to them; a cell a save drops is theirs too.
        val managed = managedLines(session.userId)
        (
            sent.map { it.first } +
                stored.keys.filter { cell ->
                    sent.none { it.first == cell }
                }
        ).forEach { cell -> mayEdit(cell, managed, session) }
        budgets.checkNewCells(lines.filter { it.cell !in stored }, lines) // E4
        // BR-REP-030: no two open segments of the year share a cell.
        val taken = openCells(row.year, id)
        sent.forEach { (cell, _) ->
            taken[cell]?.let { other ->
                throw ApiException(RepErrorCode.REP_BUDGET_SEGMENT_OVERLAP, cellParams(cell) + mapOf("segmentId" to other.toString()))
            }
        }
        val inForce = inForce(row.year)
        val force = inForce?.let { budgets.lines(it.id) }.orEmpty().associateBy { it.cell }
        if (row.kind == SegmentKind.INICIAL) {
            sent.firstOrNull { it.first in force }?.let {
                throw ApiException(
                    RepErrorCode.REP_BUDGET_SEGMENT_CELL_IN_FORCE,
                    cellParams(it.first),
                )
            }
        }
        inForce?.let { budgets.checkClosedMonths(row.year, it.id, sent, keepOthers = true) } // E7 (BR-REP-018 binds segments)
        jdbc
            .sql("DELETE FROM budget_segment_line WHERE tenant_id = :tenant AND segment_id = :id")
            .param("tenant", tenant)
            .param("id", id)
            .update()
        sent.forEach { (cell, amounts) ->
            val before = force[cell]?.amounts ?: BudgetAmounts.ZERO
            jdbc
                .sql(
                    "INSERT INTO budget_segment_line (tenant_id, segment_id, account_id, cost_center_id, business_line_id, " +
                        "${BEFORE.joinToString(", ")}, $MONTH_COLUMNS) VALUES (:tenant, :id, :account, :costCenter, :businessLine, " +
                        "${BEFORE.joinToString(", ") { ":$it" }}, ${MONTHS.joinToString(", ") { ":$it" }})",
                ).params(BEFORE.mapIndexed { i, column -> column to before.months[i] }.toMap())
                .params(MONTHS.mapIndexed { i, column -> column to amounts.months[i] }.toMap())
                .param("tenant", tenant)
                .param("id", id)
                .param("account", cell.accountId)
                .param("costCenter", cell.costCenterId)
                .param("businessLine", cell.businessLineId)
                .update()
        }
        addEditor(id, session.userId)
        val updated =
            jdbc
                .sql(
                    "UPDATE budget_segment SET updated_at = :now, updated_by = :user, version = version + 1, " +
                        "simulation = CASE WHEN :setSimulation THEN CAST(:simulation AS jsonb) ELSE simulation END " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'BORRADOR'",
                ).param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("setSimulation", body.simulation != null)
                .param("simulation", body.simulation?.value?.toString())
                .param("tenant", tenant)
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the segment is locked and its version checked" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "budget_segment.update",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf<String, Any?>("year" to row.year, "number" to row.number, "lineCount" to sent.size) +
                        listOfNotNull(body.simulation?.let { "simulation" to if (it.value == null) "CLEARED" else "SET" }),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)), session)
    }

    // ---- UC-REP-036 ----------------------------------------------------------------------------------------------------------------

    @Transactional
    fun submit(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): BudgetSegmentResponse {
        mayPrepare(session)
        val row = lock(id, expectedVersion, session)
        if (row.status != SegmentStatus.BORRADOR) throw statusInvalid(row) // E2
        val editors = editors(id)
        if (session.userId !in editors) throw ApiException(RepErrorCode.REP_BUDGET_NOT_EDITOR) // E1
        budgets.checkYear(row.year) // E3
        if (lines(id).isEmpty()) throw ApiException(RepErrorCode.REP_BUDGET_EMPTY) // E4
        val round = approvals.submit(Subject(SubjectType.BUDGET_SEGMENT, id), session.userId)
        // BR-REP-031: every other editor is noted, so the engine bars them from approving or rejecting this round.
        editors.filter { it != session.userId }.forEach { approvals.recordEdit(round.id, it) }
        val updated =
            jdbc
                .sql(
                    "UPDATE budget_segment SET status = 'EN_APROBACION', current_round_id = :round, updated_at = :now, " +
                        "updated_by = :user, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'BORRADOR'",
                ).param("round", round.id)
                .param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the segment is locked and its version checked" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "budget_segment.submit",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("year" to row.year, "number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "year" to row.year,
                        "number" to row.number,
                        "status" to SegmentStatus.EN_APROBACION.name,
                        "round" to round.number,
                    ),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)), session)
    }

    // ---- UC-REP-037 ----------------------------------------------------------------------------------------------------------------

    /**
     * UC-REP-037: another person, none of the editors, approves the segment (the engine bars the submitter and every noted editor,
     * BR-APR-002); its cells replace theirs in a copy of the version in force, which becomes the version in force and replaces the
     * old one (BR-REP-030). Refused when a cell is not what the segment saw (`REP_BUDGET_BASE_CHANGED`), when a closed month would
     * change (BR-REP-018) or when an open month would go under its floor (BR-REP-032).
     */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): BudgetSegmentResponse {
        val row = lock(id, expectedVersion, session)
        if (row.status != SegmentStatus.EN_APROBACION) throw statusInvalid(row) // E2
        budgets.checkYear(row.year) // E3
        approvals.approve(checkNotNull(row.currentRoundId), session.userId) // E1
        val tenant = TenantContext.require()
        budgets.lockYear(row.year)
        val inForce =
            jdbc
                .sql(
                    "SELECT id, number, version FROM budget_version WHERE tenant_id = :tenant AND fiscal_year = :year " +
                        "AND status = 'APROBADA' FOR NO KEY UPDATE",
                ).param("tenant", tenant)
                .param("year", row.year)
                .query { rs, _ -> Triple(rs.getObject("id", UUID::class.java), rs.getInt("number"), rs.getLong("version")) }
                .optional()
                .orElse(null)
        val segment = lines(id)
        val force = inForce?.let { budgets.lines(it.first) }.orEmpty().associateBy { it.cell }
        segment.forEach { line ->
            val kept = force[line.cell]
            if (row.kind == SegmentKind.INICIAL && kept != null) {
                throw ApiException(RepErrorCode.REP_BUDGET_SEGMENT_CELL_IN_FORCE, cellParams(line.cell)) // E5
            }
            if ((kept?.amounts ?: BudgetAmounts.ZERO).months != line.before.months) {
                throw ApiException(RepErrorCode.REP_BUDGET_BASE_CHANGED, cellParams(line.cell)) // E5
            }
        }
        val sent = segment.map { it.cell to it.amounts }
        // BR-REP-018 with the year's periods held FOR SHARE, as UC-REP-015: no month closes between this check and the commit.
        inForce?.let { budgets.checkClosedMonths(row.year, it.first, sent, lockPeriods = true, keepOthers = true) } // E6
        floor.check( // E7
            row.year,
            segment.map { FloorCell(it.cell, it.account.family, it.account.creditSide, it.before, it.amounts, force.containsKey(it.cell)) },
        )
        val merged = (force.keys + segment.map { it.cell }).size
        if (merged >
            BudgetLineParser.MAX_LINES
        ) {
            throw ApiException(RepErrorCode.REP_BUDGET_TOO_MANY_LINES, mapOf("max" to BudgetLineParser.MAX_LINES)) // E8
        }
        val now = clock.instant()
        val versionId = UuidV7.generate(now)
        val number =
            jdbc
                .sql("SELECT coalesce(max(number), 0) + 1 FROM budget_version WHERE tenant_id = :tenant AND fiscal_year = :year")
                .param("tenant", tenant)
                .param("year", row.year)
                .query(Int::class.java)
                .single()
        val reason = "Segmento ${row.number}: ${row.scope}".take(MAX_REASON).trimEnd()
        jdbc
            .sql(
                "INSERT INTO budget_version (id, tenant_id, fiscal_year, number, based_on_id, reason, segment_id, goal, created_at, " +
                    "created_by, updated_at, updated_by) VALUES (:id, :tenant, :year, :number, :basedOn, :reason, :segment, " +
                    // BR-REP-037: the version a segment makes keeps the goal in force (the version it replaces, locked above).
                    "(SELECT g.goal FROM budget_version g WHERE g.tenant_id = :tenant AND g.id = :basedOn), " +
                    ":now, :user, :now, :user)",
            ).param("id", versionId)
            .param("tenant", tenant)
            .param("year", row.year)
            .param("number", number)
            .param("basedOn", inForce?.first)
            .param("reason", reason)
            .param("segment", id)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        inForce?.let {
            jdbc
                .sql(
                    "INSERT INTO budget_line (tenant_id, version_id, account_id, cost_center_id, business_line_id, $MONTH_COLUMNS) " +
                        "SELECT tenant_id, :id, account_id, cost_center_id, business_line_id, $MONTH_COLUMNS FROM budget_line " +
                        "WHERE tenant_id = :tenant AND version_id = :from ORDER BY id",
                ).param("id", versionId)
                .param("tenant", tenant)
                .param("from", it.first)
                .update()
        }
        val carried = force.mapValues { it.value.id }
        segment.forEach { line ->
            val existing = carried[line.cell]
            if (existing != null) {
                jdbc
                    .sql(
                        "UPDATE budget_line SET ${MONTHS.joinToString(
                            ", ",
                        ) { "$it = :$it" }} WHERE tenant_id = :tenant AND version_id = :v AND ${cellMatch(line.cell)}",
                    ).params(MONTHS.mapIndexed { i, column -> column to line.amounts.months[i] }.toMap())
                    .param("tenant", tenant)
                    .param("v", versionId)
                    .params(cellValues(line.cell))
                    .update()
            } else {
                jdbc
                    .sql(
                        "INSERT INTO budget_line (tenant_id, version_id, account_id, cost_center_id, business_line_id, $MONTH_COLUMNS) " +
                            "VALUES (:tenant, :v, :account, :costCenter, :businessLine, ${MONTHS.joinToString(", ") { ":$it" }})",
                    ).params(MONTHS.mapIndexed { i, column -> column to line.amounts.months[i] }.toMap())
                    .param("tenant", tenant)
                    .param("v", versionId)
                    .param("account", line.cell.accountId)
                    .param("costCenter", line.cell.costCenterId)
                    .param("businessLine", line.cell.businessLineId)
                    .update()
            }
        }
        // budget_version_in_force_uq is not deferrable: the version in force goes REEMPLAZADA before the new one APROBADA.
        inForce?.let { (oldId, _, oldVersion) ->
            val superseded =
                jdbc
                    .sql(
                        "UPDATE budget_version SET status = 'REEMPLAZADA', superseded_at = :now, updated_at = :now, updated_by = :user, " +
                            "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'APROBADA'",
                    ).param("now", now.toSqlTimestamp())
                    .param("user", session.userId)
                    .param("tenant", tenant)
                    .param("id", oldId)
                    .param("version", oldVersion)
                    .update()
            check(superseded == 1) { "the version in force is locked" }
        }
        val approved =
            jdbc
                .sql(
                    "UPDATE budget_version SET status = 'APROBADA', current_round_id = :round, updated_at = :now, updated_by = :user, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = 1 AND status = 'BORRADOR'",
                ).param("round", row.currentRoundId)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", tenant)
                .param("id", versionId)
                .update()
        check(approved == 1) { "the version was inserted in this transaction" }
        val done =
            jdbc
                .sql(
                    "UPDATE budget_segment SET status = 'APROBADA', merged_version_id = :merged, updated_at = :now, updated_by = :user, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'EN_APROBACION'",
                ).param("merged", versionId)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", tenant)
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(done == 1) { "the segment is locked and its version checked" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "budget_segment.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("year" to row.year, "number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "year" to row.year,
                        "number" to row.number,
                        "status" to SegmentStatus.APROBADA.name,
                        "version" to number,
                        "replaced" to inForce?.second,
                        "lineCount" to segment.size,
                    ),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)), session)
    }

    // ---- UC-REP-038 ----------------------------------------------------------------------------------------------------------------

    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): BudgetSegmentResponse {
        val row = lock(id, expectedVersion, session)
        if (row.status != SegmentStatus.EN_APROBACION) throw statusInvalid(row) // E2
        approvals.reject(checkNotNull(row.currentRoundId), session.userId, reason) // E1
        val updated =
            jdbc
                .sql(
                    "UPDATE budget_segment SET status = 'BORRADOR', updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'EN_APROBACION'",
                ).param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the segment is locked and its version checked" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "budget_segment.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("year" to row.year, "number" to row.number, "status" to row.status.name),
                after = mapOf("year" to row.year, "number" to row.number, "status" to SegmentStatus.BORRADOR.name, REASON to reason),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)), session)
    }

    // ---- UC-REP-039 ----------------------------------------------------------------------------------------------------------------

    @Transactional
    fun discard(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): BudgetSegmentResponse {
        val row = lock(id, expectedVersion, session)
        if (row.status != SegmentStatus.BORRADOR) throw statusInvalid(row) // E2
        if (row.createdBy != session.userId && RepPermissions.BUDGET_APPROVE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to RepPermissions.BUDGET_APPROVE)) // E1
        }
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE budget_segment SET status = 'DESCARTADA', discarded_by = :user, discarded_at = :now, updated_at = :now, " +
                        "updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'BORRADOR'",
                ).param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the segment is locked and its version checked" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "budget_segment.discard",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("year" to row.year, "number" to row.number, "status" to row.status.name),
                after = mapOf("year" to row.year, "number" to row.number, "status" to SegmentStatus.DESCARTADA.name),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)), session)
    }

    // ---- shared --------------------------------------------------------------------------------------------------------------------

    private fun lock(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): BudgetSegmentRow {
        // Before the version is compared: whoever may not see the segment learns nothing of it, a stale `If-Match` included.
        val row = find(id, lock = true)?.takeIf { seen(it, session) } ?: throw notFound()
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        return row
    }

    private fun find(
        id: UUID,
        lock: Boolean,
    ): BudgetSegmentRow? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM budget_segment g WHERE g.tenant_id = :tenant AND g.id = :id" + if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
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

    /** A holder of `budget_segment.prepare` or `budget.prepare`; the permission named in the refusal is the first. */
    private fun mayPrepare(session: CurrentSession) {
        if (RepPermissions.BUDGET_SEGMENT_PREPARE !in session.permissions && RepPermissions.BUDGET_PREPARE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to RepPermissions.BUDGET_SEGMENT_PREPARE))
        }
    }

    /** BR-REP-030: a holder of `budget.prepare` edits any cell; a line manager only cells of a business line assigned to them. */
    private fun mayEdit(
        cell: BudgetCell,
        managed: Set<UUID>,
        session: CurrentSession,
    ) {
        if (RepPermissions.BUDGET_PREPARE in session.permissions) return
        if (cell.businessLineId == null || cell.businessLineId !in managed) {
            throw ApiException(
                RepErrorCode.REP_BUDGET_LINE_NOT_MANAGED,
                listOfNotNull(cell.businessLineId?.let { "businessLineId" to it.toString() }).toMap(),
            )
        }
    }

    /** The business lines [user] manages (`budget_line_manager`). */
    fun managedLines(user: UUID): Set<UUID> =
        jdbc
            .sql("SELECT business_line_id FROM budget_line_manager WHERE tenant_id = :tenant AND user_id = :user")
            .param("tenant", TenantContext.require())
            .param("user", user)
            .query { rs, _ -> rs.getObject(1, UUID::class.java) }
            .list()
            .toSet()

    /**
     * Whether [session] may see the segment: a holder of `budget.read` (or of `budget.approve`, who decides it), or, without them,
     * [mine]. A refusal answers `404`, never `403` (the pattern of another company's id).
     */
    private fun seen(
        row: BudgetSegmentRow,
        session: CurrentSession,
    ): Boolean =
        RepPermissions.BUDGET_READ in session.permissions || RepPermissions.BUDGET_APPROVE in session.permissions || mine(row, session)

    /**
     * The business lines whose cells [session] sees in the segment, or `null` for all of them: whoever reads, approves or prepares
     * whole budgets, and whoever created or saved the segment, sees every cell; a line manager who sees it only because it names a
     * line they manage sees the cells of the lines they manage (BR-REP-030), and the cell count is counted the same.
     */
    private fun scope(
        row: BudgetSegmentRow,
        session: CurrentSession,
    ): Set<UUID>? {
        val whole =
            RepPermissions.BUDGET_READ in session.permissions ||
                RepPermissions.BUDGET_APPROVE in session.permissions ||
                RepPermissions.BUDGET_PREPARE in session.permissions ||
                row.createdBy == session.userId ||
                session.userId in editors(row.id)
        return if (whole) null else managedLines(session.userId)
    }

    /** A segment a user without `budget.read` may see: theirs (created or saved) or one that touches a line they manage. */
    private fun mine(
        row: BudgetSegmentRow,
        session: CurrentSession,
    ): Boolean {
        if (row.createdBy == session.userId || session.userId in editors(row.id)) return true
        val managed = managedLines(session.userId)
        return managed.isNotEmpty() && lines(row.id).any { it.businessLine?.id in managed }
    }

    private fun editors(segmentId: UUID): List<UUID> =
        jdbc
            .sql("SELECT user_id FROM budget_segment_editor WHERE tenant_id = :tenant AND segment_id = :id ORDER BY created_at, user_id")
            .param("tenant", TenantContext.require())
            .param("id", segmentId)
            .query { rs, _ -> rs.getObject(1, UUID::class.java) }
            .list()

    private fun addEditor(
        segmentId: UUID,
        user: UUID,
    ) {
        if (user in editors(segmentId)) return
        jdbc
            .sql("INSERT INTO budget_segment_editor (tenant_id, segment_id, user_id, created_at) VALUES (:tenant, :id, :user, :now)")
            .param("tenant", TenantContext.require())
            .param("id", segmentId)
            .param("user", user)
            .param("now", clock.instant().toSqlTimestamp())
            .update()
    }

    /** The cells named by the year's other open segments (BORRADOR or EN_APROBACION), each with its segment. */
    private fun openCells(
        year: Int,
        except: UUID,
    ): Map<BudgetCell, UUID> =
        jdbc
            .sql(
                "SELECT l.segment_id, l.account_id, l.cost_center_id, l.business_line_id FROM budget_segment_line l " +
                    "JOIN budget_segment g ON g.tenant_id = l.tenant_id AND g.id = l.segment_id " +
                    "WHERE g.tenant_id = :tenant AND g.fiscal_year = :year AND g.status IN ('BORRADOR', 'EN_APROBACION') " +
                    "AND g.id <> :except " +
                    "ORDER BY g.number, l.id",
            ).param("tenant", TenantContext.require())
            .param("year", year)
            .param("except", except)
            .query { rs, _ ->
                BudgetCell(
                    rs.getObject("account_id", UUID::class.java),
                    rs.getObject("cost_center_id", UUID::class.java),
                    rs.getObject("business_line_id", UUID::class.java),
                ) to rs.getObject("segment_id", UUID::class.java)
            }.list()
            .toMap()

    /** The segment's cells, in the order of a version's lines (sections, account code, dimension codes, "Sin asignar" last). */
    fun lines(segmentId: UUID): List<BudgetSegmentLineRow> =
        jdbc
            .sql(
                "SELECT l.id, a.id AS account_id, a.code, a.name, a.status, a.budgetable, " +
                    "cc.id AS cc_id, cc.code AS cc_code, cc.name AS cc_name, bl.id AS bl_id, bl.code AS bl_code, bl.name AS bl_name, " +
                    "${BEFORE.joinToString(", ") { "l.$it" }}, ${MONTHS.joinToString(", ") { "l.$it" }} " +
                    "FROM budget_segment_line l JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id " +
                    "LEFT JOIN cost_center cc ON cc.tenant_id = l.tenant_id AND cc.id = l.cost_center_id " +
                    "LEFT JOIN business_line bl ON bl.tenant_id = l.tenant_id AND bl.id = l.business_line_id " +
                    "WHERE l.tenant_id = :tenant AND l.segment_id = :id ORDER BY l.id",
            ).param("tenant", TenantContext.require())
            .param("id", segmentId)
            .query { rs, _ ->
                val code = rs.getString("code")
                BudgetSegmentLineRow(
                    id = rs.getObject("id", UUID::class.java),
                    account =
                        BudgetLineAccount(
                            id = rs.getObject("account_id", UUID::class.java),
                            code = code,
                            name = rs.getString("name"),
                            status = rs.getString("status"),
                            budgetable = rs.getBoolean("budgetable"),
                            section = BudgetSection.ofOrNull(code),
                            family = budgetFamily(code),
                            creditSide = budgetCreditSide(code),
                        ),
                    costCenter = dimension(rs, "cc"),
                    businessLine = dimension(rs, "bl"),
                    before = BudgetAmounts(BEFORE.map { rs.getLong(it) }),
                    amounts = BudgetAmounts(MONTHS.map { rs.getLong(it) }),
                )
            }.list()
            .sortedWith(
                compareBy<BudgetSegmentLineRow>(
                    { it.account.section?.ordinal ?: BudgetSection.entries.size },
                    { it.account.code },
                    { it.costCenter == null },
                    { it.costCenter?.code },
                    { it.businessLine == null },
                    { it.businessLine?.code },
                    { it.id },
                ),
            )

    private fun detail(
        row: BudgetSegmentRow,
        session: CurrentSession,
    ): BudgetSegmentResponse {
        val only = scope(row, session)
        val tenant = TenantContext.require()
        val editorIds = editors(row.id)
        val people = actors.namesOf((editorIds + row.createdBy).toSet())

        fun ref(id: UUID?): BudgetVersionRef? =
            id?.let {
                jdbc
                    .sql("SELECT number FROM budget_version WHERE tenant_id = :tenant AND id = :id")
                    .param("tenant", tenant)
                    .param("id", it)
                    .query(Int::class.java)
                    .single()
                    .let { number -> BudgetVersionRef(it, number) }
            }
        return BudgetSegmentResponse(
            id = row.id,
            year = row.year,
            number = row.number,
            kind = row.kind,
            status = row.status,
            scope = row.scope,
            basedOn = ref(row.basedOnId),
            mergedVersion = ref(row.mergedVersionId),
            createdBy = BudgetPersonRef(row.createdBy, people[row.createdBy]),
            createdAt = row.createdAt,
            editors = editorIds.map { BudgetPersonRef(it, people[it]) },
            closedMonths = if (row.year < BusinessDate.today(clock).year) emptyList() else budgets.closedMonths(row.year),
            lines =
                lines(row.id).filter { only == null || it.businessLine?.id in only }.map {
                    BudgetSegmentLineResponse(
                        it.id,
                        it.account,
                        it.costCenter,
                        it.businessLine,
                        BudgetLineAmounts(it.before.annual, it.before.months),
                        BudgetLineAmounts(it.amounts.annual, it.amounts.months),
                    )
                },
            rounds = rounds(row),
            // The parameters of a simulation carry cells and amounts of the whole segment: a reader narrowed to the lines they manage
            // (UC-REP-033, BR-REP-031) gets none.
            simulation =
                if (only != null) {
                    null
                } else {
                    jdbc
                        .sql("SELECT simulation::text FROM budget_segment WHERE tenant_id = :tenant AND id = :id")
                        .param("tenant", tenant)
                        .param("id", row.id)
                        .query { rs, _ -> rs.getString(1) }
                        .list()
                        .single()
                        ?.let { budgets.parseJson(it) }
                },
            version = row.version,
        )
    }

    private fun rounds(row: BudgetSegmentRow): List<BudgetRoundResponse> {
        if (row.currentRoundId == null) return emptyList()
        return approvals.history(Subject(SubjectType.BUDGET_SEGMENT, row.id)).map { round ->
            val submit = round.steps.firstOrNull { it.kind == StepKind.SUBMIT }
            val close = round.steps.lastOrNull { it.kind == StepKind.APPROVE || it.kind == StepKind.REJECT }
            BudgetRoundResponse(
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

    private fun statusInvalid(row: BudgetSegmentRow) =
        ApiException(
            RepErrorCode.REP_BUDGET_STATUS_INVALID,
            mapOf(
                "status" to row.status.name,
            ),
        )

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun cellParams(cell: BudgetCell): Map<String, Any?> =
        mapOf("accountId" to cell.accountId.toString()) +
            listOfNotNull(
                cell.costCenterId?.let { "costCenterId" to it.toString() },
                cell.businessLineId?.let { "businessLineId" to it.toString() },
            )

    /** A cell's match on a version's line: "Sin asignar" (null) equals "Sin asignar". */
    private fun cellMatch(
        @Suppress("UNUSED_PARAMETER") cell: BudgetCell,
    ) = "account_id = :account AND cost_center_id IS NOT DISTINCT FROM :costCenter AND business_line_id IS NOT DISTINCT FROM :businessLine"

    private fun cellValues(cell: BudgetCell): Map<String, Any?> =
        mapOf("account" to cell.accountId, "costCenter" to cell.costCenterId, "businessLine" to cell.businessLineId)

    private fun dimension(
        rs: ResultSet,
        prefix: String,
    ): BudgetDimensionRef? =
        rs.getObject("${prefix}_id", UUID::class.java)?.let {
            BudgetDimensionRef(it, rs.getString("${prefix}_code"), rs.getString("${prefix}_name"))
        }

    private fun row(rs: ResultSet) =
        BudgetSegmentRow(
            id = rs.getObject("id", UUID::class.java),
            year = rs.getInt("fiscal_year"),
            number = rs.getInt("number"),
            kind = SegmentKind.valueOf(rs.getString("kind")),
            status = SegmentStatus.valueOf(rs.getString("status")),
            scope = rs.getString("scope"),
            basedOnId = rs.getObject("based_on_id", UUID::class.java),
            currentRoundId = rs.getObject("current_round_id", UUID::class.java),
            mergedVersionId = rs.getObject("merged_version_id", UUID::class.java),
            createdBy = rs.getObject("created_by", UUID::class.java),
            createdAt = rs.instant("created_at"),
            version = rs.getLong("version"),
        )

    private companion object {
        const val ENTITY = "budget_segment"
        const val REASON = "reason"
        const val MAX_REASON = 200
        val MONTHS = BudgetService.MONTHS
        val MONTH_COLUMNS = BudgetService.MONTH_COLUMNS
        val BEFORE = (1..BudgetAmounts.MONTHS).map { "before_m%02d".format(it) }
        const val COLUMNS =
            "g.id, g.fiscal_year, g.number, g.kind, g.status, g.scope, g.based_on_id, g.current_round_id, g.merged_version_id, " +
                "g.created_by, g.created_at, g.version"
    }
}

/**
 * UC-REP-031: who manages which business line (BR-REP-030). Per company, not per year; a change is audited line by line. The
 * database holds the foreign keys; whether a user holds `budget_segment.prepare` is the profile's, never checked here.
 */
@Service
internal class BudgetLineManagerService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val actors: ActorDirectory,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun list(): BudgetLineManagersResponse {
        val tenant = TenantContext.require()
        val lines =
            jdbc
                .sql("SELECT id, code, name FROM business_line WHERE tenant_id = :tenant ORDER BY code, id")
                .param("tenant", tenant)
                .query { rs, _ -> BudgetDimensionRef(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name")) }
                .list()
        val managers =
            jdbc
                .sql("SELECT business_line_id, user_id FROM budget_line_manager WHERE tenant_id = :tenant ORDER BY created_at, id")
                .param("tenant", tenant)
                .query { rs, _ -> rs.getObject("business_line_id", UUID::class.java) to rs.getObject("user_id", UUID::class.java) }
                .list()
        val names = actors.namesOf(managers.map { it.second }.toSet())
        return BudgetLineManagersResponse(
            lines.map { line ->
                BudgetLineManagerResponse(
                    line,
                    managers.filter { it.first == line.id }.map { BudgetPersonRef(it.second, names[it.second]) },
                )
            },
        )
    }

    /** Sets [userIds] as the whole set of managers of [businessLineId]: the ones new are assigned, the ones missing removed. */
    @Transactional
    fun replace(
        businessLineId: UUID,
        userIds: List<UUID>,
        session: CurrentSession,
    ): BudgetLineManagerResponse {
        val tenant = TenantContext.require()
        val line =
            jdbc
                .sql("SELECT id, code, name, active FROM business_line WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE")
                .param("tenant", tenant)
                .param("id", businessLineId)
                .query { rs, _ ->
                    BudgetDimensionRef(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name")) to
                        rs.getBoolean("active")
                }.optional()
                .orElse(null)
        if (line == null || !line.second) {
            throw ApiException(
                RepErrorCode.REP_BUDGET_MANAGER_INVALID,
                mapOf(
                    "field" to "businessLineId",
                    "reason" to if (line == null) "NOT_FOUND" else "INACTIVE",
                ),
            )
        }
        val wanted = userIds.toSet()
        if (wanted.isNotEmpty()) {
            val active =
                jdbc
                    .sql("SELECT id FROM app_user WHERE tenant_id = :tenant AND id IN (:ids) AND active ORDER BY id")
                    .param("tenant", tenant)
                    .param("ids", wanted)
                    .query { rs, _ -> rs.getObject(1, UUID::class.java) }
                    .list()
                    .toSet()
            (wanted - active).firstOrNull()?.let {
                throw ApiException(
                    RepErrorCode.REP_BUDGET_MANAGER_INVALID,
                    mapOf(
                        "field" to "userIds",
                        "reason" to "NOT_FOUND",
                        "userId" to it.toString(),
                    ),
                )
            }
        }
        val current =
            jdbc
                .sql("SELECT user_id FROM budget_line_manager WHERE tenant_id = :tenant AND business_line_id = :line ORDER BY id")
                .param("tenant", tenant)
                .param("line", businessLineId)
                .query { rs, _ -> rs.getObject(1, UUID::class.java) }
                .list()
                .toSet()
        (wanted - current).sorted().forEach { user ->
            jdbc
                .sql(
                    "INSERT INTO budget_line_manager (id, tenant_id, business_line_id, user_id, created_by, created_at) " +
                        "VALUES (:id, :tenant, :line, :user, :by, :now)",
                ).param("id", UuidV7.generate(clock.instant()))
                .param("tenant", tenant)
                .param("line", businessLineId)
                .param("user", user)
                .param("by", session.userId)
                .param("now", clock.instant().toSqlTimestamp())
                .update()
            audit.write(
                AuditEvent(
                    actor = AuditActor.User(session.userId),
                    action = "budget_line_manager.assign",
                    entityType = "budget_line_manager",
                    entityId = businessLineId,
                    after = mapOf("businessLine" to line.first.code, "userId" to user.toString()),
                ),
            )
        }
        (current - wanted).sorted().forEach { user ->
            jdbc
                .sql("DELETE FROM budget_line_manager WHERE tenant_id = :tenant AND business_line_id = :line AND user_id = :user")
                .param("tenant", tenant)
                .param("line", businessLineId)
                .param("user", user)
                .update()
            audit.write(
                AuditEvent(
                    actor = AuditActor.User(session.userId),
                    action = "budget_line_manager.remove",
                    entityType = "budget_line_manager",
                    entityId = businessLineId,
                    before = mapOf("businessLine" to line.first.code, "userId" to user.toString()),
                ),
            )
        }
        val names = actors.namesOf(wanted)
        return BudgetLineManagerResponse(line.first, wanted.sorted().map { BudgetPersonRef(it, names[it]) })
    }
}
