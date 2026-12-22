package com.bbacore.reporting.rep

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.barredFor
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
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.reporting.fin.RepPermissions
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** A `budget_version` row as the service reads it. */
internal data class BudgetVersionRow(
    val id: UUID,
    val year: Int,
    val number: Int,
    val status: BudgetStatus,
    val basedOnId: UUID?,
    val reason: String?,
    val currentRoundId: UUID?,
    val createdBy: UUID,
    val createdAt: Instant,
    val version: Long,
)

/** A `budget_line` row, a cell of its version, with its account and dimension values. */
internal data class BudgetLineRow(
    val id: UUID,
    val account: BudgetLineAccount,
    val costCenter: BudgetDimensionRef?,
    val businessLine: BudgetDimensionRef?,
    val amounts: BudgetAmounts,
) {
    val cell: BudgetCell get() = BudgetCell(account.id, costCenter?.id, businessLine?.id)
}

/**
 * UC-REP-010..015, UC-REP-023 and UC-REP-024: the budget's versions and their lines (BR-REP-014..018). Plain SQL with a lock and a
 * conditional update for every write, as the other guarded records (backend/CLAUDE.md, "Persistence"); the database keeps the same
 * rules (migration `rep_budget_version`). The submission, the approval and the rejection take the version through [lock] the same
 * way: the version `FOR NO KEY UPDATE` with its `If-Match`, then its round (the engine's, `Approvals.approve` and `reject`), then (an
 * approval) [lockYear] and the year's version in force. Their round is the engine's subject `BUDGET` (ADR-0017, amendment 7).
 *
 * Lock order: a creation takes the year's transaction-level advisory lock, then the version in force `FOR SHARE`; a change takes the
 * version `FOR NO KEY UPDATE`, then writes its lines (whose guard takes the same row lock).
 */
@Service
internal class BudgetService(
    private val jdbc: JdbcClient,
    private val approvals: Approvals,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val dimensions: Dimensions,
    private val floor: BudgetFloor,
    private val clock: Clock,
    private val mapper: JsonMapper,
) {
    // ---- UC-REP-010 ---------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        year: Int,
        accountId: UUID?,
        sort: List<SortKey>,
        session: CurrentSession,
    ): BudgetVersionListResponse {
        val tenant = TenantContext.require()
        val direction = if (sort.first().descending) "DESC" else "ASC"
        // budget_version_year_number_uq: the year's versions by number (unique in the year, so no tie).
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS, b.number AS based_on_number, " +
                        "(SELECT count(*) FROM budget_line l WHERE l.tenant_id = v.tenant_id AND l.version_id = v.id) AS line_count " +
                        "FROM budget_version v LEFT JOIN budget_version b ON b.tenant_id = v.tenant_id AND b.id = v.based_on_id " +
                        "WHERE v.tenant_id = :tenant AND v.fiscal_year = :year ORDER BY v.number $direction",
                ).param("tenant", tenant)
                .param("year", year)
                .query { rs, _ -> Triple(row(rs), rs.getObject("based_on_number") as Int?, rs.getInt("line_count")) }
                .list()
        val names = actors.namesOf(rows.map { it.first.createdBy }.toSet())
        val inForce = rows.map { it.first }.firstOrNull { it.status == BudgetStatus.APROBADA }
        val original = original(rows.map { it.first })
        val approvedAt = inForce?.currentRoundId?.let { approvals.summaries(listOf(it))[it]?.closedAt }

        // BR-APR-008 (UX-19): a version waiting for an approval the session may give, from which segregation bars it (BR-APR-002).
        val open =
            approvals.openAmong(
                rows.map { it.first }.filter { it.status == BudgetStatus.EN_APROBACION }.mapNotNull { it.currentRoundId },
                session.userId,
            )
        val mayApprove = RepPermissions.BUDGET_APPROVE in session.permissions
        val account =
            accountId?.let { id ->
                val cells = inForce?.let { cellsOf(it.id, id) }.orEmpty()
                BudgetAccountAmounts(
                    id = id,
                    inForce =
                        inForce?.let {
                            BudgetAccountInForce(
                                versionNumber = it.number,
                                annual = cells.sumOf { c -> c.annual },
                                months = List(BudgetAmounts.MONTHS) { m -> cells.sumOf { c -> c.months[m] } },
                                cells = cells,
                            )
                        },
                    original =
                        original?.takeIf { it.id != inForce?.id }?.let {
                            // BR-REP-017: per cell, each in the first approved version that carried it.
                            BudgetAccountOriginal(
                                it.number,
                                originalLines(year)
                                    .filter { l ->
                                        l.account.id == id
                                    }.sumOf { l -> l.amounts.annual },
                            )
                        },
                )
            }
        return BudgetVersionListResponse(
            year = year,
            inForce = inForce?.let { BudgetInForceRef(it.id, it.number, approvedAt) },
            original = original?.takeIf { it.id != inForce?.id }?.let { BudgetVersionRef(it.id, it.number) },
            items =
                rows.map { (row, basedOnNumber, lineCount) ->
                    BudgetVersionItem(
                        id = row.id,
                        number = row.number,
                        status = row.status,
                        basedOn = row.basedOnId?.let { BudgetVersionRef(it, checkNotNull(basedOnNumber)) },
                        reason = row.reason,
                        createdBy = BudgetPersonRef(row.createdBy, names[row.createdBy]),
                        createdAt = row.createdAt,
                        lineCount = lineCount,
                        barred = open.barredFor(row.currentRoundId) { mayApprove },
                        version = row.version,
                    )
                },
            account = account,
        )
    }

    // ---- UC-REP-011 ---------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun get(id: UUID): BudgetVersionResponse = detail(find(id, lock = false) ?: throw notFound())

    /** UC-REP-011 A1: the version's lines as a CSV, audited as `report.export` in the transaction that read them. */
    @Transactional
    fun csv(
        id: UUID,
        session: CurrentSession,
    ): Pair<BudgetVersionResponse, Csv> {
        val version = detail(find(id, lock = false) ?: throw notFound())
        val withOriginal = version.original != null
        val csv =
            Csv().row(
                *(
                    listOf(
                        "Sección",
                        "Código",
                        "Cuenta",
                        "Centro de costo",
                        "Línea de negocio",
                        "Anual",
                    ) + MONTH_NAMES + if (withOriginal) listOf("Original anual") else emptyList()
                ).toTypedArray(),
            )
        version.lines.forEach { line ->
            csv.row(
                *(
                    listOf(
                        line.account.section?.label ?: FAMILY_LABELS.getValue(line.account.family),
                        line.account.code,
                        line.account.name,
                        line.costCenter?.code ?: "",
                        line.businessLine?.code ?: "",
                        Csv.money(line.annual),
                    ) +
                        line.months.map { Csv.money(it) } +
                        if (withOriginal) listOf(Csv.money(line.original?.annual ?: 0)) else emptyList()
                ).toTypedArray(),
            )
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after =
                    mapOf(
                        "report" to "budget-version",
                        "format" to "csv",
                        "versionId" to id.toString(),
                        "year" to version.year,
                        "number" to version.number,
                    ),
            ),
        )
        return version to csv
    }

    // ---- UC-REP-012 ---------------------------------------------------------------------------------------------------------------

    @Transactional
    fun create(
        year: Int,
        reason: String?,
        session: CurrentSession,
    ): BudgetVersionResponse {
        checkYear(year) // E3
        val tenant = TenantContext.require()
        lockYear(year)
        // The version in force, shared until the copy is in (budget_version_in_force_uq).
        val inForce =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM budget_version v WHERE v.tenant_id = :tenant AND v.fiscal_year = :year " +
                        "AND v.status = 'APROBADA' FOR SHARE",
                ).param("tenant", tenant)
                .param("year", year)
                .query { rs, _ -> row(rs) }
                .optional()
                .orElse(null)
        if (inForce != null && reason == null) {
            // E4: a modification says why (BR-REP-015).
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(REASON, FieldErrorCode.REQUIRED)))
        }
        openVersion(year)?.let { throw ApiException(RepErrorCode.REP_BUDGET_VERSION_OPEN, mapOf("versionId" to it.toString())) }
        val number =
            jdbc
                .sql("SELECT coalesce(max(number), 0) + 1 FROM budget_version WHERE tenant_id = :tenant AND fiscal_year = :year")
                .param("tenant", tenant)
                .param("year", year)
                .query(Int::class.java)
                .single()
        val now = clock.instant()
        val id = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO budget_version (id, tenant_id, fiscal_year, number, based_on_id, reason, goal, created_at, created_by, " +
                    "updated_at, updated_by) VALUES (:id, :tenant, :year, :number, :basedOn, :reason, " +
                    // BR-REP-037: a modification starts with the goal in force (the version copied, held FOR SHARE above).
                    "(SELECT g.goal FROM budget_version g WHERE g.tenant_id = :tenant AND g.id = :basedOn), " +
                    ":now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", tenant)
            .param("year", year)
            .param("number", number)
            .param("basedOn", inForce?.id)
            .param("reason", reason)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        val copied =
            inForce?.let {
                jdbc
                    .sql(
                        "INSERT INTO budget_line (tenant_id, version_id, account_id, cost_center_id, business_line_id, $MONTH_COLUMNS) " +
                            "SELECT tenant_id, :id, account_id, cost_center_id, business_line_id, $MONTH_COLUMNS FROM budget_line " +
                            "WHERE tenant_id = :tenant AND version_id = :from ORDER BY id",
                    ).param("id", id)
                    .param("tenant", tenant)
                    .param("from", it.id)
                    .update()
            } ?: 0
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "budget_version.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "year" to year,
                        "number" to number,
                        "basedOn" to inForce?.number,
                        "reason" to reason,
                        "lineCount" to copied,
                    ),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)))
    }

    // ---- UC-REP-013 ---------------------------------------------------------------------------------------------------------------

    @Transactional
    fun replaceLines(
        id: UUID,
        expectedVersion: Long,
        body: BudgetLinesBody,
        session: CurrentSession,
    ): BudgetVersionResponse {
        val lines = body.lines
        val row = lock(id, expectedVersion)
        if (row.status != BudgetStatus.BORRADOR) throw statusInvalid(row) // E2
        if (row.createdBy != session.userId) throw ApiException(RepErrorCode.REP_BUDGET_NOT_DRAFT_CREATOR) // E1
        checkYear(row.year) // E3
        // A1: a line sent with its annual amount only gets twelve parts (BR-REP-014); E5: both sent, they agree.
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
        checkNewCells(lines.filter { it.cell !in stored }, lines) // E4, E9
        row.basedOnId?.let { checkClosedMonths(row.year, it, sent) } // E7
        val tenant = TenantContext.require()
        val sentCells = sent.map { it.first }.toSet()
        val removed = stored.filterKeys { it !in sentCells }.values
        val added = sent.filter { it.first !in stored }
        val changed = sent.filter { (cell, amounts) -> stored[cell]?.let { it.amounts != amounts } == true }
        if (removed.isNotEmpty()) {
            jdbc
                .sql("DELETE FROM budget_line WHERE tenant_id = :tenant AND version_id = :id AND id IN (:lines)")
                .param("tenant", tenant)
                .param("id", id)
                .param("lines", removed.map { it.id })
                .update()
        }
        changed.forEach { (cell, amounts) ->
            jdbc
                .sql(
                    "UPDATE budget_line SET ${MONTHS.joinToString(", ") { "$it = :$it" }} " +
                        "WHERE tenant_id = :tenant AND version_id = :id AND id = :line",
                ).params(monthParams(amounts))
                .param("tenant", tenant)
                .param("id", id)
                .param("line", checkNotNull(stored[cell]).id)
                .update()
        }
        added.forEach { (cell, amounts) ->
            jdbc
                .sql(
                    "INSERT INTO budget_line (tenant_id, version_id, account_id, cost_center_id, business_line_id, $MONTH_COLUMNS) " +
                        "VALUES (:tenant, :id, :account, :costCenter, :businessLine, ${MONTHS.joinToString(", ") { ":$it" }})",
                ).params(monthParams(amounts))
                .param("tenant", tenant)
                .param("id", id)
                .param("account", cell.accountId)
                .param("costCenter", cell.costCenterId)
                .param("businessLine", cell.businessLineId)
                .update()
        }
        // BR-REP-037, BR-REP-035: a goal or a simulation the body sent is set or cleared; one it did not send stays.
        val goalBefore = goalOf(id)
        val updated =
            jdbc
                .sql(
                    "UPDATE budget_version SET updated_at = :now, updated_by = :user, version = version + 1, " +
                        "goal = CASE WHEN :setGoal THEN CAST(:goal AS bigint) ELSE goal END, " +
                        "simulation = CASE WHEN :setSimulation THEN CAST(:simulation AS jsonb) ELSE simulation END " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'BORRADOR'",
                ).param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("setGoal", body.goal != null)
                .param("goal", body.goal?.value)
                .param("setSimulation", body.simulation != null)
                .param("simulation", body.simulation?.value?.toString())
                .param("tenant", tenant)
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the version is locked and its version checked" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "budget_version.update",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf<String, Any?>(
                        "year" to row.year,
                        "number" to row.number,
                        "added" to added.size,
                        "changed" to changed.size,
                        "removed" to removed.size,
                        "lineCount" to sent.size,
                    ) +
                        listOfNotNull(
                            body.goal?.let { "goal" to mapOf("from" to goalBefore, "to" to it.value) },
                            body.simulation?.let { "simulation" to if (it.value == null) "CLEARED" else "SET" },
                        ),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)))
    }

    // ---- UC-REP-023 ---------------------------------------------------------------------------------------------------------------

    @Transactional
    fun discard(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): BudgetVersionResponse {
        val prepares = RepPermissions.BUDGET_PREPARE in session.permissions
        val approves = RepPermissions.BUDGET_APPROVE in session.permissions
        // E1: holding neither code (the endpoint is @AuthenticatedOnly; UseCase-REP.md, UC-REP-023 E1).
        if (!prepares && !approves) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to RepPermissions.BUDGET_PREPARE))
        }
        val row = lock(id, expectedVersion)
        if (row.status != BudgetStatus.BORRADOR) throw statusInvalid(row) // E2
        if (!(prepares && row.createdBy == session.userId) && !approves) {
            throw ApiException(RepErrorCode.REP_BUDGET_NOT_DRAFT_CREATOR) // E1
        }
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE budget_version SET status = 'DESCARTADA', discarded_by = :user, discarded_at = :now, updated_at = :now, " +
                        "updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'BORRADOR'",
                ).param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the version is locked and its version checked" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "budget_version.discard",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("year" to row.year, "number" to row.number, "status" to row.status.name),
                after = mapOf("year" to row.year, "number" to row.number, "status" to BudgetStatus.DESCARTADA.name),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)))
    }

    // ---- UC-REP-014 ---------------------------------------------------------------------------------------------------------------

    /** UC-REP-014: the draft's creator opens its round (one step, ADR-0017 amendment 7); its lines then freeze (BR-REP-015). */
    @Transactional
    fun submit(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): BudgetVersionResponse {
        val row = lock(id, expectedVersion)
        if (row.status != BudgetStatus.BORRADOR) throw statusInvalid(row) // E2
        if (row.createdBy != session.userId) throw ApiException(RepErrorCode.REP_BUDGET_NOT_DRAFT_CREATOR) // E1
        checkYear(row.year) // E3
        val stored = lines(id)
        if (stored.isEmpty()) throw ApiException(RepErrorCode.REP_BUDGET_EMPTY) // E5
        row.basedOnId?.let { basedOn -> checkClosedMonths(row.year, basedOn, stored.map { it.cell to it.amounts }) } // E4
        val round = approvals.submit(Subject(SubjectType.BUDGET, id), session.userId)
        val updated =
            jdbc
                .sql(
                    "UPDATE budget_version SET status = 'EN_APROBACION', current_round_id = :round, updated_at = :now, " +
                        "updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'BORRADOR'",
                ).param("round", round.id)
                .param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the version is locked and its version checked" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "budget_version.submit",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("year" to row.year, "number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "year" to row.year,
                        "number" to row.number,
                        "status" to BudgetStatus.EN_APROBACION.name,
                        "round" to round.number,
                    ),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)))
    }

    // ---- UC-REP-015 ---------------------------------------------------------------------------------------------------------------

    /**
     * UC-REP-015: another person approves the version (the engine refuses its submitter, BR-APR-002); the year's version in force, if
     * any, goes `REEMPLAZADA` first, since `budget_version_in_force_uq` is not deferrable and the deferred
     * `budget_version_superseded_tg` checks the newer one at commit. Locks: the version, then its round (inside
     * `Approvals.approve`), then the year ([lockYear]) and the version in force.
     */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): BudgetVersionResponse {
        val row = lock(id, expectedVersion)
        if (row.status != BudgetStatus.EN_APROBACION) throw statusInvalid(row) // E2
        checkYear(row.year) // E3
        row.basedOnId?.let { basedOn -> checkClosedMonths(row.year, basedOn, lines(id).map { it.cell to it.amounts }) } // E4
        approvals.approve(checkNotNull(row.currentRoundId), session.userId) // E1
        lockYear(row.year)
        // BR-REP-018 again with the year's periods held FOR SHARE (db-reviewer, stage 4 W1): a close committed since the check above
        // is seen here, and one not yet started waits for this approval, so no month closes between the check and the commit.
        row.basedOnId?.let { basedOn ->
            checkClosedMonths(row.year, basedOn, lines(id).map { it.cell to it.amounts }, lockPeriods = true)
        } // E4
        val tenant = TenantContext.require()
        // At most one row: budget_version_in_force_uq (tenant_id, fiscal_year) WHERE status = 'APROBADA'.
        val replaced =
            jdbc
                .sql(
                    "SELECT id, number, version FROM budget_version WHERE tenant_id = :tenant AND fiscal_year = :year " +
                        "AND status = 'APROBADA' FOR NO KEY UPDATE",
                ).param("tenant", tenant)
                .param("year", row.year)
                .query { rs, _ -> Triple(rs.getObject("id", UUID::class.java), rs.getInt("number"), rs.getLong("version")) }
                .optional()
                .orElse(null)
        // BR-REP-015 (rev.): a segment approved since the draft was copied changed the version in force, so the draft's base is stale.
        if (replaced?.first != row.basedOnId) {
            throw ApiException(RepErrorCode.REP_BUDGET_BASE_CHANGED, mapOf("year" to row.year))
        }
        floorOfVersion(row, id)
        val now = clock.instant().toSqlTimestamp()
        replaced?.let { (oldId, _, oldVersion) ->
            val superseded =
                jdbc
                    .sql(
                        "UPDATE budget_version SET status = 'REEMPLAZADA', superseded_at = :now, updated_at = :now, updated_by = :user, " +
                            "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'APROBADA'",
                    ).param("now", now)
                    .param("user", session.userId)
                    .param("tenant", tenant)
                    .param("id", oldId)
                    .param("version", oldVersion)
                    .update()
            check(superseded == 1) { "the version in force is locked" }
        }
        setStatus(row, expectedVersion, BudgetStatus.APROBADA, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "budget_version.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("year" to row.year, "number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "year" to row.year,
                        "number" to row.number,
                        "status" to BudgetStatus.APROBADA.name,
                        "replaced" to replaced?.second,
                    ),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)))
    }

    /** BR-REP-032 for a whole version: every cell of [id] against the version it copied, which is the one in force. */
    private fun floorOfVersion(
        row: BudgetVersionRow,
        id: UUID,
    ) {
        val new = lines(id)
        val old =
            row.basedOnId
                ?.let { lines(it) }
                .orEmpty()
                .associateBy { it.cell }
        val seen = new.map { it.cell }.toSet()
        val changes =
            new.map { line ->
                val before = old[line.cell]
                FloorCell(
                    line.cell,
                    line.account.family,
                    line.account.creditSide,
                    before?.amounts ?: BudgetAmounts.ZERO,
                    line.amounts,
                    before != null,
                )
            } +
                old.values.filter { it.cell !in seen }.map {
                    FloorCell(it.cell, it.account.family, it.account.creditSide, it.amounts, BudgetAmounts.ZERO, true)
                }
        floor.check(row.year, changes)
    }

    // ---- UC-REP-024 ---------------------------------------------------------------------------------------------------------------

    /** UC-REP-024: another person sends the version back to its creator with [reason]; no year check (a past year's goes back too). */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): BudgetVersionResponse {
        val row = lock(id, expectedVersion)
        if (row.status != BudgetStatus.EN_APROBACION) throw statusInvalid(row) // E2
        approvals.reject(checkNotNull(row.currentRoundId), session.userId, reason) // E1
        setStatus(row, expectedVersion, BudgetStatus.BORRADOR, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "budget_version.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("year" to row.year, "number" to row.number, "status" to row.status.name),
                after = mapOf("year" to row.year, "number" to row.number, "status" to BudgetStatus.BORRADOR.name, REASON to reason),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)))
    }

    /** A version in approval to [status], under its lock and its client's version (the guard checks its round). */
    private fun setStatus(
        row: BudgetVersionRow,
        expectedVersion: Long,
        status: BudgetStatus,
        session: CurrentSession,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE budget_version SET status = :status, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'EN_APROBACION'",
                ).param("status", status.name)
                .param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", row.id)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the version is locked and its version checked" }
    }

    // ---- shared with the decisions (UC-REP-014, UC-REP-015, UC-REP-024) -----------------------------------------------------------

    /**
     * The version [id] locked `FOR NO KEY UPDATE` and checked against the client's [expectedVersion]: `404` for no version of the
     * company, `412` with the current version otherwise. The first lock every change of a version takes.
     */
    fun lock(
        id: UUID,
        expectedVersion: Long,
    ): BudgetVersionRow {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        return row
    }

    /**
     * The year's transaction-level advisory lock. A creation takes it before reading the year, so two creations are serialised and
     * the second sees the first's draft (E2 with its id). The approval (UC-REP-015) takes it after the version and its round and
     * before the version in force: between the old version replaced and the new one approved, a creation reading the year would
     * find no version in force and no open one (db-reviewer 2026-12-08).
     */
    fun lockYear(year: Int) {
        jdbc
            .sql(
                "SELECT pg_advisory_xact_lock(hashtextextended('reporting.budget-year:' || CAST(:tenant AS text) || ':' || :year, 0))",
            ).param("tenant", TenantContext.require())
            .param("year", year.toString())
            .query { _, _ -> 1 }
            .single()
    }

    /** BR-REP-015 (V270 R-31): a fiscal year from the current one (`America/Guatemala`) minus 3 to plus 5, else E3 with `min`, `max`. */
    fun checkYear(year: Int) {
        val current = BusinessDate.today(clock).year
        if (year !in current - YEARS_BEFORE..current + YEARS_AFTER) {
            throw ApiException(
                RepErrorCode.REP_BUDGET_YEAR_INVALID,
                mapOf("year" to year, "min" to current - YEARS_BEFORE, "max" to current + YEARS_AFTER),
            )
        }
    }

    /**
     * BR-REP-018: in a modification of [basedOn] for the current year or a later one, every month of [year] whose period is closed
     * keeps, for every cell, the amount [basedOn] has (0 for a cell it does not carry): first the [sent] lines in their order, then the
     * cells [basedOn] carries that [sent] leaves out, by account code; each by month. A year before the current one loads freely
     * (V270 R-30 × R-31). `REP_BUDGET_PAST_MONTH_CHANGED` with the first difference.
     */
    fun checkClosedMonths(
        year: Int,
        basedOn: UUID,
        sent: List<Pair<BudgetCell, BudgetAmounts>>,
        lockPeriods: Boolean = false,
        keepOthers: Boolean = false,
    ) {
        if (year < BusinessDate.today(clock).year) return
        val closed = closedMonths(year, lockPeriods)
        if (closed.isEmpty()) return
        val inForce = lines(basedOn)
        val byCell = inForce.associate { it.cell to it.amounts }
        val sentCells = sent.map { it.first }.toSet()
        val compared =
            sent.map { (cell, amounts) -> Triple(cell, amounts, byCell[cell] ?: BudgetAmounts.ZERO) } +
                // A segment keeps every cell it does not name (BR-REP-030); a whole version drops the ones it leaves out.
                if (keepOthers) {
                    emptyList()
                } else {
                    inForce.filter { it.cell !in sentCells }.map {
                        Triple(
                            it.cell,
                            BudgetAmounts.ZERO,
                            it.amounts,
                        )
                    }
                }
        compared.forEach { (cell, amounts, kept) ->
            closed.firstOrNull { month -> amounts.months[month - 1] != kept.months[month - 1] }?.let { month ->
                throw ApiException(
                    RepErrorCode.REP_BUDGET_PAST_MONTH_CHANGED,
                    mapOf("accountId" to cell.accountId.toString(), "month" to month) +
                        listOfNotNull(
                            cell.costCenterId?.let { "costCenterId" to it.toString() },
                            cell.businessLineId?.let { "businessLineId" to it.toString() },
                        ),
                )
            }
        }
    }

    /**
     * The version's lines (cells) with their accounts and dimension values, in the account's section order of BR-FIN-004 (the
     * families 1 to 3 after the five sections, by family), then its code, then the cost centre's and the business line's codes,
     * "Sin asignar" last.
     */
    fun lines(versionId: UUID): List<BudgetLineRow> = lineRows("l.version_id = :id", mapOf("id" to versionId))

    /** The lines that satisfy [condition] (over `budget_line l`, with the tenant already named), read as [lines] reads them. */
    private fun lineRows(
        condition: String,
        binds: Map<String, Any>,
    ): List<BudgetLineRow> =
        jdbc
            .sql(
                "SELECT l.id, a.id AS account_id, a.code, a.name, a.status, a.budgetable, " +
                    "cc.id AS cc_id, cc.code AS cc_code, cc.name AS cc_name, bl.id AS bl_id, bl.code AS bl_code, bl.name AS bl_name, " +
                    "${MONTHS.joinToString(", ") { "l.$it" }} " +
                    "FROM budget_line l JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id " +
                    "LEFT JOIN cost_center cc ON cc.tenant_id = l.tenant_id AND cc.id = l.cost_center_id " +
                    "LEFT JOIN business_line bl ON bl.tenant_id = l.tenant_id AND bl.id = l.business_line_id " +
                    "WHERE l.tenant_id = :tenant AND $condition",
            ).param("tenant", TenantContext.require())
            .params(binds)
            .query { rs, _ ->
                val code = rs.getString("code")
                BudgetLineRow(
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
                    amounts = amounts(rs),
                )
            }.list()
            .sortedWith(LINE_ORDER)

    /**
     * BR-REP-017 (V270, T-BUD B2): the year's original per cell, in the order of [lines]: each cell with its amounts in the first
     * approved version of the year (the lowest number ever `APROBADA`, in force or replaced) that carried it, so a later segment
     * never moves an earlier cell's original and a cell a segment adds starts its own. A year with no approved version has none.
     */
    fun originalLines(year: Int): List<BudgetLineRow> =
        lineRows(
            "l.id IN (SELECT DISTINCT ON (o.account_id, o.cost_center_id, o.business_line_id) o.id " +
                "FROM budget_line o JOIN budget_version v ON v.tenant_id = o.tenant_id AND v.id = o.version_id " +
                "WHERE o.tenant_id = :tenant AND v.fiscal_year = :year AND v.status IN ('APROBADA', 'REEMPLAZADA') " +
                "ORDER BY o.account_id, o.cost_center_id, o.business_line_id, v.number)",
            mapOf("year" to year),
        )

    /** The response of UC-REP-011 for [row] (read in the caller's transaction). */
    fun detail(row: BudgetVersionRow): BudgetVersionResponse {
        val tenant = TenantContext.require()
        val lines = lines(row.id)
        val (goal, simulation) = goalAndSimulation(row.id)
        val original =
            jdbc
                .sql(
                    "SELECT id, number FROM budget_version WHERE tenant_id = :tenant AND fiscal_year = :year " +
                        "AND status IN ('APROBADA', 'REEMPLAZADA') ORDER BY number LIMIT 1",
                ).param("tenant", tenant)
                .param("year", row.year)
                .query { rs, _ -> BudgetVersionRef(rs.getObject("id", UUID::class.java), rs.getInt("number")) }
                .optional()
                .orElse(null)
                ?.takeIf { it.id != row.id }
        val originalLines = original?.let { originalLines(row.year).associate { l -> l.cell to l.amounts } }
        val basedOnNumber =
            row.basedOnId?.let {
                jdbc
                    .sql("SELECT number FROM budget_version WHERE tenant_id = :tenant AND id = :id")
                    .param("tenant", tenant)
                    .param("id", it)
                    .query(Int::class.java)
                    .single()
            }
        val approvedAt =
            row.currentRoundId
                ?.takeIf { row.status == BudgetStatus.APROBADA || row.status == BudgetStatus.REEMPLAZADA }
                ?.let { approvals.summaries(listOf(it))[it]?.closedAt }
        return BudgetVersionResponse(
            id = row.id,
            year = row.year,
            number = row.number,
            status = row.status,
            basedOn = row.basedOnId?.let { BudgetVersionRef(it, checkNotNull(basedOnNumber)) },
            reason = row.reason,
            createdBy = BudgetPersonRef(row.createdBy, actors.namesOf(listOf(row.createdBy))[row.createdBy]),
            createdAt = row.createdAt,
            approvedAt = approvedAt,
            original = original,
            // BR-REP-018 (V270 R-30 × R-31): a year before the current one loads freely, so no month is held.
            closedMonths = if (row.year < BusinessDate.today(clock).year) emptyList() else closedMonths(row.year),
            lines =
                lines.map { line ->
                    BudgetLineResponse(
                        id = line.id,
                        account = line.account,
                        costCenter = line.costCenter,
                        businessLine = line.businessLine,
                        annual = line.amounts.annual,
                        months = line.amounts.months,
                        original =
                            originalLines?.let {
                                val amounts = it[line.cell] ?: BudgetAmounts.ZERO
                                BudgetLineAmounts(amounts.annual, amounts.months)
                            },
                    )
                },
            rounds = rounds(row),
            goal = goal,
            simulation = simulation,
            version = row.version,
        )
    }

    fun find(
        id: UUID,
        lock: Boolean,
    ): BudgetVersionRow? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM budget_version v WHERE v.tenant_id = :tenant AND v.id = :id" +
                    if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    fun statusInvalid(row: BudgetVersionRow) = ApiException(RepErrorCode.REP_BUDGET_STATUS_INVALID, mapOf("status" to row.status.name))

    // ---- private ------------------------------------------------------------------------------------------------------------------

    /**
     * The version's rounds, newest first (`Approvals.history` of its `BUDGET` subject): who submitted each, and the step that closed
     * it, an approval or a rejection with its reason. A version never submitted has none.
     */
    private fun rounds(row: BudgetVersionRow): List<BudgetRoundResponse> {
        if (row.currentRoundId == null) return emptyList()
        return approvals.history(Subject(SubjectType.BUDGET, row.id)).map { round ->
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

    /** The year's draft or version in approval (`budget_version_open_uq`). */
    private fun openVersion(year: Int): UUID? =
        jdbc
            .sql(
                "SELECT id FROM budget_version WHERE tenant_id = :tenant AND fiscal_year = :year " +
                    "AND status IN ('BORRADOR', 'EN_APROBACION')",
            ).param("tenant", TenantContext.require())
            .param("year", year)
            .query(UUID::class.java)
            .optional()
            .orElse(null)

    /**
     * The months of [year] whose period is closed (`accounting_period_tenant_month_uq`). With [lock], every period of the year is read
     * `FOR SHARE`, the open ones too, so a close of any of them waits for the caller's commit (UC-REP-015, BR-REP-018).
     */
    fun closedMonths(
        year: Int,
        lock: Boolean = false,
    ): List<Int> =
        jdbc
            .sql(
                "SELECT month, status FROM accounting_period WHERE tenant_id = :tenant AND year = :year ORDER BY month" +
                    if (lock) " FOR SHARE" else "",
            ).param("tenant", TenantContext.require())
            .param("year", year)
            .query { rs, _ -> rs.getInt("month") to rs.getString("status") }
            .list()
            .filter { it.second == "CLOSED" }
            .map { it.first }

    /** One account's cells in a version (`budget_line_cell_uq` starts with the tenant, version and account), by dimension codes. */
    private fun cellsOf(
        versionId: UUID,
        accountId: UUID,
    ): List<BudgetCellInForce> =
        lines(versionId)
            .filter { it.account.id == accountId }
            .map { BudgetCellInForce(it.costCenter, it.businessLine, it.amounts.annual, it.amounts.months) }

    /**
     * E4 and E9: each new line's account (BR-REP-014, BR-COA-004): an account of the company (`400 REFERENCE_NOT_FOUND` on
     * `lines[n].accountId`), a posting account (`NOT_POSTING`), budgetable (`NOT_BUDGETABLE`) and active (`INACTIVE`) of any family
     * (`REP_BUDGET_ACCOUNT_NOT_BUDGETABLE` for the first such line in the body's order); then its cost centre and business line, each
     * a value of the company (`NOT_FOUND`) that is active (`INACTIVE`): `REP_BUDGET_DIMENSION_INVALID` with the field. The dimension
     * values are read `FOR SHARE` so a deactivation in flight waits for this save.
     */
    fun checkNewCells(
        news: List<BudgetLineCommand>,
        all: List<BudgetLineCommand>,
    ) {
        if (news.isEmpty()) return
        val ids = news.map { it.accountId }.toSet()
        val accounts =
            jdbc
                .sql(
                    "SELECT id, role, status, budgetable FROM account WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id",
                ).param("tenant", TenantContext.require())
                .param("ids", ids)
                .query { rs, _ ->
                    rs.getObject("id", UUID::class.java) to
                        listOf(rs.getString("role"), rs.getString("status"), rs.getBoolean("budgetable").toString())
                }.list()
                .toMap()
        val missing =
            all.withIndex().filter { (_, line) -> line.accountId in ids && line.accountId !in accounts }.map { (index, _) ->
                FieldError("lines[$index].accountId", FieldErrorCode.REFERENCE_NOT_FOUND)
            }
        if (missing.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = missing)
        news.forEach { line ->
            val (role, status, budgetable) = accounts.getValue(line.accountId)
            val reason =
                when {
                    role != "POSTING" -> "NOT_POSTING"
                    budgetable != "true" -> "NOT_BUDGETABLE"
                    status != "ACTIVE" -> "INACTIVE"
                    else -> null
                }
            reason?.let {
                throw ApiException(
                    RepErrorCode.REP_BUDGET_ACCOUNT_NOT_BUDGETABLE,
                    mapOf("accountId" to line.accountId.toString(), "reason" to it),
                )
            }
        }
        val found =
            dimensions.findAll(
                mapOf(
                    DimensionKind.COST_CENTER to news.mapNotNull { it.cell.costCenterId }.toSet(),
                    DimensionKind.BUSINESS_LINE to news.mapNotNull { it.cell.businessLineId }.toSet(),
                ),
                forShare = true,
            )
        news.forEach { line ->
            listOf(
                Triple("costCenterId", line.cell.costCenterId, DimensionKind.COST_CENTER),
                Triple("businessLineId", line.cell.businessLineId, DimensionKind.BUSINESS_LINE),
            ).forEach { (field, id, kind) ->
                if (id == null) return@forEach
                val value = found[kind]?.get(id)
                val reason =
                    if (value == null) {
                        "NOT_FOUND"
                    } else if (!value.active) {
                        "INACTIVE"
                    } else {
                        null
                    }
                reason?.let {
                    throw ApiException(RepErrorCode.REP_BUDGET_DIMENSION_INVALID, mapOf("field" to field, "reason" to it))
                }
            }
        }
    }

    private fun monthParams(amounts: BudgetAmounts): Map<String, Any?> =
        MONTHS.mapIndexed { index, column -> column to amounts.months[index] }.toMap()

    private fun amounts(rs: ResultSet) = BudgetAmounts(MONTHS.map { rs.getLong(it) })

    private fun dimension(
        rs: ResultSet,
        prefix: String,
    ): BudgetDimensionRef? =
        rs.getObject("${prefix}_id", UUID::class.java)?.let {
            BudgetDimensionRef(it, rs.getString("${prefix}_code"), rs.getString("${prefix}_name"))
        }

    private fun row(rs: ResultSet) =
        BudgetVersionRow(
            id = rs.getObject("id", UUID::class.java),
            year = rs.getInt("fiscal_year"),
            number = rs.getInt("number"),
            status = BudgetStatus.valueOf(rs.getString("status")),
            basedOnId = rs.getObject("based_on_id", UUID::class.java),
            reason = rs.getString("reason"),
            currentRoundId = rs.getObject("current_round_id", UUID::class.java),
            createdBy = rs.getObject("created_by", UUID::class.java),
            createdAt = rs.instant("created_at"),
            version = rs.getLong("version"),
        )

    /** The year's original: the lowest number ever approved (BR-REP-017), among [rows] of one year. */
    private fun original(rows: List<BudgetVersionRow>): BudgetVersionRow? =
        rows.filter { it.status == BudgetStatus.APROBADA || it.status == BudgetStatus.REEMPLAZADA }.minByOrNull { it.number }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    /** The goal of the version [id] (BR-REP-037), null when it has none. */
    fun goalOf(id: UUID): Long? =
        jdbc
            .sql("SELECT goal FROM budget_version WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> rs.getLong("goal").takeUnless { rs.wasNull() } }
            .list()
            .single()

    /** The goal and the simulation of the version [id]: the two columns the list's rows do not carry. */
    private fun goalAndSimulation(id: UUID): Pair<Long?, JsonNode?> =
        jdbc
            .sql("SELECT goal, simulation::text AS simulation FROM budget_version WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> rs.getLong("goal").takeUnless { rs.wasNull() } to parseJson(rs.getString("simulation")) }
            .list()
            .single()

    /** A stored simulation as JSON, null when none. */
    fun parseJson(text: String?): JsonNode? = text?.let { mapper.readTree(it) }

    internal companion object {
        /** The order of a version's lines (BR-FIN-004's sections, then code, cost centre and business line, "Sin asignar" last). */
        private val LINE_ORDER =
            compareBy<BudgetLineRow>(
                { it.account.section?.ordinal ?: BudgetSection.entries.size },
                { it.account.code },
                { it.costCenter == null },
                { it.costCenter?.code },
                { it.businessLine == null },
                { it.businessLine?.code },
                { it.id },
            )

        const val ENTITY = "budget_version"
        const val REASON = "reason"
        val MONTHS = (1..BudgetAmounts.MONTHS).map { "m%02d".format(it) }
        val MONTH_COLUMNS = MONTHS.joinToString(", ")
        val MONTH_NAMES = listOf("Ene", "Feb", "Mar", "Abr", "May", "Jun", "Jul", "Ago", "Sep", "Oct", "Nov", "Dic")
        const val YEARS_BEFORE = 3
        const val YEARS_AFTER = 5

        /** The CSV's "Sección" of an account of families 1 to 3. */
        val FAMILY_LABELS = mapOf("ASSET" to "Activo", "LIABILITY" to "Pasivo", "EQUITY" to "Capital")
        const val COLUMNS =
            "v.id, v.fiscal_year, v.number, v.status, v.based_on_id, v.reason, v.current_round_id, v.created_by, v.created_at, v.version"
    }
}
