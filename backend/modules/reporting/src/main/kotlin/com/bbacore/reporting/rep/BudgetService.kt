package com.bbacore.reporting.rep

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
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.reporting.fin.IncomeSection
import com.bbacore.reporting.fin.RepPermissions
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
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

/** A `budget_line` row with its account. */
internal data class BudgetLineRow(
    val account: BudgetLineAccount,
    val amounts: BudgetAmounts,
)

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
    private val clock: Clock,
) {
    // ---- UC-REP-010 ---------------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        year: Int,
        accountId: UUID?,
        sort: List<SortKey>,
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
        val account =
            accountId?.let { id ->
                val inForceLine = inForce?.let { lineOf(it.id, id) ?: BudgetAmounts.ZERO }
                BudgetAccountAmounts(
                    id = id,
                    inForce = inForce?.let { BudgetAccountInForce(it.number, checkNotNull(inForceLine).annual, inForceLine.months) },
                    original =
                        original?.takeIf { it.id != inForce?.id }?.let {
                            BudgetAccountOriginal(it.number, (lineOf(it.id, id) ?: BudgetAmounts.ZERO).annual)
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
                        "Anual",
                    ) + MONTH_NAMES + if (withOriginal) listOf("Original anual") else emptyList()
                ).toTypedArray(),
            )
        version.lines.forEach { line ->
            csv.row(
                *(
                    listOf(line.account.section.label, line.account.code, line.account.name, Csv.money(line.annual)) +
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
                "INSERT INTO budget_version (id, tenant_id, fiscal_year, number, based_on_id, reason, created_at, created_by, " +
                    "updated_at, updated_by) VALUES (:id, :tenant, :year, :number, :basedOn, :reason, :now, :user, :now, :user)",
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
                        "INSERT INTO budget_line (tenant_id, version_id, account_id, annual, $MONTH_COLUMNS) " +
                            "SELECT tenant_id, :id, account_id, annual, $MONTH_COLUMNS FROM budget_line " +
                            "WHERE tenant_id = :tenant AND version_id = :from ORDER BY account_id",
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
        lines: List<BudgetLineCommand>,
        session: CurrentSession,
    ): BudgetVersionResponse {
        val row = lock(id, expectedVersion)
        if (row.status != BudgetStatus.BORRADOR) throw statusInvalid(row) // E2
        if (row.createdBy != session.userId) throw ApiException(RepErrorCode.REP_BUDGET_NOT_DRAFT_CREATOR) // E1
        checkYear(row.year) // E3
        // A1: a line sent with its annual amount only gets twelve equal parts; E5: the months add up to the annual (BR-REP-014).
        val sent =
            lines.map { line ->
                val amounts = line.months?.let { BudgetAmounts(line.annual, it) } ?: BudgetAmounts.equalParts(line.annual)
                val sum = amounts.months.sum()
                if (sum != line.annual) {
                    throw ApiException(
                        RepErrorCode.REP_BUDGET_MONTHS_MISMATCH,
                        mapOf("accountId" to line.accountId.toString(), "annual" to line.annual, "sum" to sum),
                    )
                }
                line.accountId to amounts
            }
        val stored = lines(id).associate { it.account.id to it.amounts }
        checkNewAccounts(lines.filter { it.accountId !in stored }.map { it.accountId }, lines) // E4
        row.basedOnId?.let { checkClosedMonths(row.year, it, sent) } // E7
        val tenant = TenantContext.require()
        val sentIds = sent.map { it.first }.toSet()
        val removed = stored.keys - sentIds
        val added = sent.filter { it.first !in stored }
        val changed = sent.filter { (account, amounts) -> stored[account]?.let { it != amounts } == true }
        if (removed.isNotEmpty()) {
            jdbc
                .sql("DELETE FROM budget_line WHERE tenant_id = :tenant AND version_id = :id AND account_id IN (:accounts)")
                .param("tenant", tenant)
                .param("id", id)
                .param("accounts", removed)
                .update()
        }
        changed.forEach { (account, amounts) ->
            jdbc
                .sql(
                    "UPDATE budget_line SET annual = :annual, ${MONTHS.joinToString(", ") { "$it = :$it" }} " +
                        "WHERE tenant_id = :tenant AND version_id = :id AND account_id = :account",
                ).params(monthParams(amounts))
                .param("tenant", tenant)
                .param("id", id)
                .param("account", account)
                .update()
        }
        added.forEach { (account, amounts) ->
            jdbc
                .sql(
                    "INSERT INTO budget_line (tenant_id, version_id, account_id, annual, $MONTH_COLUMNS) " +
                        "VALUES (:tenant, :id, :account, :annual, ${MONTHS.joinToString(", ") { ":$it" }})",
                ).params(monthParams(amounts))
                .param("tenant", tenant)
                .param("id", id)
                .param("account", account)
                .update()
        }
        val updated =
            jdbc
                .sql(
                    "UPDATE budget_version SET updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'BORRADOR'",
                ).param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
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
                    mapOf(
                        "year" to row.year,
                        "number" to row.number,
                        "added" to added.size,
                        "changed" to changed.size,
                        "removed" to removed.size,
                        "lineCount" to sent.size,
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
        row.basedOnId?.let { basedOn -> checkClosedMonths(row.year, basedOn, stored.map { it.account.id to it.amounts }) } // E4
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
        row.basedOnId?.let { basedOn -> checkClosedMonths(row.year, basedOn, lines(id).map { it.account.id to it.amounts }) } // E4
        approvals.approve(checkNotNull(row.currentRoundId), session.userId) // E1
        lockYear(row.year)
        // BR-REP-018 again with the year's periods held FOR SHARE (db-reviewer, stage 4 W1): a close committed since the check above
        // is seen here, and one not yet started waits for this approval, so no month closes between the check and the commit.
        row.basedOnId?.let { basedOn ->
            checkClosedMonths(row.year, basedOn, lines(id).map { it.account.id to it.amounts }, lockPeriods = true)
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
        // The version in force is always the one this version copied, and a first version of a year finds none (BR-REP-015).
        check(replaced?.first == row.basedOnId) { "the version in force is not the one this version copied" }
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

    /** BR-REP-015: the current fiscal year or the next one (`America/Guatemala`), else E3. */
    fun checkYear(year: Int) {
        val current = BusinessDate.today(clock).year
        if (year != current && year != current + 1) throw ApiException(RepErrorCode.REP_BUDGET_YEAR_INVALID, mapOf("year" to year))
    }

    /**
     * BR-REP-018: in a modification of [basedOn], every month of [year] whose period is closed keeps, for every account, the amount
     * [basedOn] has (0 for an account it does not carry): first the [sent] lines in their order, then the accounts [basedOn] carries
     * that [sent] leaves out, by code; each by month. `REP_BUDGET_PAST_MONTH_CHANGED` with the first difference.
     */
    fun checkClosedMonths(
        year: Int,
        basedOn: UUID,
        sent: List<Pair<UUID, BudgetAmounts>>,
        lockPeriods: Boolean = false,
    ) {
        val closed = closedMonths(year, lockPeriods)
        if (closed.isEmpty()) return
        val inForce = lines(basedOn)
        val byAccount = inForce.associate { it.account.id to it.amounts }
        val sentIds = sent.map { it.first }.toSet()
        val compared =
            sent.map { (account, amounts) -> Triple(account, amounts, byAccount[account] ?: BudgetAmounts.ZERO) } +
                inForce.filter { it.account.id !in sentIds }.map { Triple(it.account.id, BudgetAmounts.ZERO, it.amounts) }
        compared.forEach { (account, amounts, kept) ->
            closed.firstOrNull { month -> amounts.months[month - 1] != kept.months[month - 1] }?.let { month ->
                throw ApiException(RepErrorCode.REP_BUDGET_PAST_MONTH_CHANGED, mapOf("accountId" to account.toString(), "month" to month))
            }
        }
    }

    /** The version's lines with their accounts, in the account's section order of BR-FIN-004, then its code. */
    fun lines(versionId: UUID): List<BudgetLineRow> =
        jdbc
            .sql(
                "SELECT a.id, a.code, a.name, a.status, a.budgetable, l.annual, ${MONTHS.joinToString(", ") { "l.$it" }} " +
                    "FROM budget_line l JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id " +
                    "WHERE l.tenant_id = :tenant AND l.version_id = :id ORDER BY a.code, a.id",
            ).param("tenant", TenantContext.require())
            .param("id", versionId)
            .query { rs, _ ->
                val code = rs.getString("code")
                BudgetLineRow(
                    BudgetLineAccount(
                        id = rs.getObject("id", UUID::class.java),
                        code = code,
                        name = rs.getString("name"),
                        status = rs.getString("status"),
                        budgetable = rs.getBoolean("budgetable"),
                        section = BudgetSection.of(code),
                        creditSide = checkNotNull(IncomeSection.of(code)) { "account $code is not of families 4 to 6" }.creditSide,
                    ),
                    amounts(rs),
                )
            }.list()
            .sortedWith(compareBy({ it.account.section.ordinal }, { it.account.code }))

    /** The response of UC-REP-011 for [row] (read in the caller's transaction). */
    fun detail(row: BudgetVersionRow): BudgetVersionResponse {
        val tenant = TenantContext.require()
        val lines = lines(row.id)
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
        val originalLines = original?.let { lines(it.id).associate { l -> l.account.id to l.amounts } }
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
            closedMonths = closedMonths(row.year),
            lines =
                lines.map { line ->
                    BudgetLineResponse(
                        account = line.account,
                        annual = line.amounts.annual,
                        months = line.amounts.months,
                        original =
                            originalLines?.let {
                                val amounts = it[line.account.id] ?: BudgetAmounts.ZERO
                                BudgetLineAmounts(amounts.annual, amounts.months)
                            },
                    )
                },
            rounds = rounds(row),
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
    private fun closedMonths(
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

    /** One account's line in a version, by the primary key; null when the version does not carry it. */
    private fun lineOf(
        versionId: UUID,
        accountId: UUID,
    ): BudgetAmounts? =
        jdbc
            .sql(
                "SELECT annual, $MONTH_COLUMNS FROM budget_line WHERE tenant_id = :tenant AND version_id = :version " +
                    "AND account_id = :account",
            ).param("tenant", TenantContext.require())
            .param("version", versionId)
            .param("account", accountId)
            .query { rs, _ -> amounts(rs) }
            .optional()
            .orElse(null)

    /**
     * E4: each new line's account (BR-REP-014, BR-COA-004): an account of the company (`400 REFERENCE_NOT_FOUND` on
     * `lines[n].accountId`), a posting account (`NOT_POSTING`) of families 4, 5 and 6 (`FAMILY`), budgetable (`NOT_BUDGETABLE`) and
     * active (`INACTIVE`); `REP_BUDGET_ACCOUNT_NOT_BUDGETABLE` for the first such line in the body's order.
     */
    private fun checkNewAccounts(
        ids: List<UUID>,
        all: List<BudgetLineCommand>,
    ) {
        if (ids.isEmpty()) return
        val accounts =
            jdbc
                .sql(
                    "SELECT id, role, status, family, budgetable FROM account WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id",
                ).param("tenant", TenantContext.require())
                .param("ids", ids.toSet())
                .query { rs, _ ->
                    rs.getObject("id", UUID::class.java) to
                        listOf(rs.getString("role"), rs.getString("status"), rs.getString("family"), rs.getBoolean("budgetable").toString())
                }.list()
                .toMap()
        val missing =
            all.withIndex().filter { (_, line) -> line.accountId in ids && line.accountId !in accounts }.map { (index, _) ->
                FieldError("lines[$index].accountId", FieldErrorCode.REFERENCE_NOT_FOUND)
            }
        if (missing.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = missing)
        all.filter { it.accountId in ids }.forEach { line ->
            val (role, status, family, budgetable) = accounts.getValue(line.accountId)
            val reason =
                when {
                    role != "POSTING" -> "NOT_POSTING"
                    family !in RESULT_FAMILIES -> "FAMILY"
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
    }

    private fun monthParams(amounts: BudgetAmounts): Map<String, Any?> =
        mapOf("annual" to amounts.annual) + MONTHS.mapIndexed { index, column -> column to amounts.months[index] }

    private fun amounts(rs: ResultSet) = BudgetAmounts(rs.getLong("annual"), MONTHS.map { rs.getLong(it) })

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

    internal companion object {
        const val ENTITY = "budget_version"
        const val REASON = "reason"
        val MONTHS = (1..BudgetAmounts.MONTHS).map { "m%02d".format(it) }
        val MONTH_COLUMNS = MONTHS.joinToString(", ")
        val MONTH_NAMES = listOf("Ene", "Feb", "Mar", "Abr", "May", "Jun", "Jul", "Ago", "Sep", "Oct", "Nov", "Dic")
        val RESULT_FAMILIES = setOf("INCOME", "COST", "EXPENSE")
        const val COLUMNS =
            "v.id, v.fiscal_year, v.number, v.status, v.based_on_id, v.reason, v.current_round_id, v.created_by, v.created_at, v.version"
    }
}
