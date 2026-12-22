package com.bbacore.ledger.per

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.audit.api.NamedPerson
import com.bbacore.audit.api.namedPerson
import com.bbacore.audit.api.namedPersonOrNull
import com.bbacore.ledger.api.CheckSeverity
import com.bbacore.ledger.api.CloseCheck
import com.bbacore.ledger.api.PeriodCloseChecks
import com.bbacore.ledger.api.PeriodRef
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A period's pending reopening request, as UC-PER-001 shows it (slice 13a). */
internal data class PendingReopen(
    val id: UUID,
    val reason: String,
    val requestedBy: UUID,
    @field:Schema(description = "Who asked for the reopening, named (BR-AUD-005); `requestedBy` is the same user's id")
    val requester: NamedPerson,
    val requestedAt: Instant,
    @field:Schema(description = "The request's version, the If-Match of its approval or rejection (UC-PER-005, UC-PER-009)")
    val version: Long,
)

/** How many of an open period's close checks fail now (UC-PER-001, slice 13a); the counts are UC-PER-006's, gated there. */
internal data class CheckSummary(
    @field:Schema(description = "Blocking checks that fail: a close is refused") val blocking: Int,
    @field:Schema(description = "Warnings that fail: a close needs confirmation") val warnings: Int,
)

/** One accounting period as the API returns it (UC-PER-001..005). */
internal data class PeriodResponse(
    val id: UUID,
    val year: Int,
    val month: Int,
    val startsOn: LocalDate,
    val endsOn: LocalDate,
    @field:Schema(allowableValues = ["FUTURE", "OPEN", "CLOSED"])
    val status: String,
    @field:Schema(description = "The entries whose period this is, posted or voided, reversals included")
    val entryCount: Long,
    val closedAt: Instant?,
    @field:Schema(description = "Who closed it, named (BR-AUD-005); null for the system's forced close (`forced`)")
    val closedBy: NamedPerson?,
    @field:Schema(description = "Closed by the system with blocking checks failing (slice 13b's forced close)")
    val closedWithPending: Boolean,
    @field:Schema(description = "Closed by the system (slice 13b)")
    val forced: Boolean,
    @field:Schema(description = "Until when an approved reopening keeps the month open (BR-PER-009); null otherwise")
    val reopenUntil: Instant?,
    val pendingReopen: PendingReopen?,
    @field:Schema(description = "For an OPEN period only; null otherwise")
    val checks: CheckSummary?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

/** One line of UC-PER-006. */
internal data class PeriodCheckItem(
    val code: String,
    @field:Schema(allowableValues = ["BLOCKING", "WARNING"])
    val severity: String,
    val holder: String,
    val passed: Boolean,
    @field:Schema(description = "Null when the session lacks `readCode` (BR-REP-008)")
    val count: Long?,
    val readCode: String,
    @field:Schema(
        description =
            "Since slice 14e: the oldest failing item's age in days at the month's end, for a check that has one; " +
                "null otherwise or without `readCode`",
    )
    val oldestDays: Long?,
)

/** UC-PER-006's answer. */
internal data class PeriodChecksResponse(
    val periodId: UUID,
    val year: Int,
    val month: Int,
    @field:Schema(allowableValues = ["FUTURE", "OPEN", "CLOSED"])
    val status: String,
    val items: List<PeriodCheckItem>,
)

/**
 * Every module's close checks of one period (BR-PER-008), in UC-PER-006's order: blocking first, then warnings, each by holder and
 * code. Joins the caller's transaction.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class PeriodChecks(
    private val checks: List<PeriodCloseChecks>,
) {
    fun of(
        period: PeriodRef,
        lock: Boolean,
    ): List<CloseCheck> =
        checks.flatMap { it.checks(period, lock) }.sortedWith(compareBy({ it.severity.ordinal }, { it.holder }, { it.code }))
}

/** UC-PER-001..003 and UC-PER-006. Each method is one transaction, bound to the session's tenant. */
@Service
internal class PeriodService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val checks: PeriodChecks,
    private val actors: ActorDirectory,
) {
    /**
     * UC-PER-001: the periods of [year] by month; a year not opened is an empty list. Each open month carries the summary of its
     * checks, asked with `lock = false` (at most three open months in a year).
     */
    @Transactional(readOnly = true)
    fun list(year: Int): ListResponse<PeriodResponse> = ListResponse.ofAll(ofYear(year).map { withChecks(it) })

    /**
     * UC-PER-002: the twelve months; since slice 13a those after the current month (America/Guatemala) are `FUTURE` (BR-PER-006).
     * The unique index decides when two requests open the same year at once.
     */
    @Transactional
    fun openYear(
        year: Int,
        session: CurrentSession,
    ): ListResponse<PeriodResponse> {
        if (ofYear(year).isNotEmpty()) throw ApiException(PerErrorCode.PER_YEAR_EXISTS, mapOf("year" to year)) // E3
        val now = clock.instant().toSqlTimestamp()
        try {
            jdbc
                .sql(
                    "INSERT INTO accounting_period (tenant_id, year, month, status, created_at, created_by, updated_at, updated_by) " +
                        "SELECT :tenant, :year, month, CASE WHEN make_date(:year, month, 1) > :current THEN 'FUTURE' ELSE 'OPEN' END, " +
                        ":now, :user, :now, :user FROM generate_series(1, 12) AS month",
                ).param("tenant", TenantContext.require())
                .param("year", year)
                .param("current", BusinessDate.today(clock).withDayOfMonth(1))
                .param("now", now)
                .param("user", session.userId)
                .update()
        } catch (_: DuplicateKeyException) {
            throw ApiException(PerErrorCode.PER_YEAR_EXISTS, mapOf("year" to year))
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "fiscal_year.open",
                entityType = "fiscal_year",
                entityId = null,
                after = mapOf("year" to year),
            ),
        )
        return ListResponse.ofAll(ofYear(year).map { withChecks(it) })
    }

    /**
     * UC-PER-003. The row is locked first, which waits for any posting in flight into it (they hold it shared). Holding the row,
     * every [PeriodCloseChecks] is asked with `lock = true` (BR-PER-008): the first failing blocking check refuses the close (E7),
     * and a failing warning refuses it unless [confirmWarnings] (E8); either rolls it back.
     */
    @Transactional
    fun close(
        id: UUID,
        expectedVersion: Long,
        confirmWarnings: Boolean,
        session: CurrentSession,
    ): PeriodResponse {
        val locked = lock(id)
        if (locked.version != expectedVersion) throw versionConflict(locked.version) // E4
        if (locked.status == FUTURE) throw ApiException(PerErrorCode.PER_PERIOD_FUTURE) // E9
        if (locked.status == CLOSED) throw ApiException(PerErrorCode.PER_ALREADY_CLOSED) // E3
        // The time is read after the lock: every entry that got in committed before it.
        val now = clock.instant()
        jdbc
            .sql(
                "UPDATE accounting_period SET status = 'CLOSED', closed_at = :now, closed_by = :user, reopen_until = NULL, " +
                    "reopen_request_id = NULL, updated_at = :now, updated_by = :user, version = version + 1 " +
                    "WHERE id = :id AND tenant_id = :tenant AND version = :version",
            ).param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .param("id", id)
            .param("tenant", TenantContext.require())
            .param("version", locked.version)
            .update()
        val failing = checks.of(PeriodRef(id, locked.year, locked.month), lock = true).filterNot { it.passed }
        failing.firstOrNull { it.severity == CheckSeverity.BLOCKING }?.let {
            // E7
            throw ApiException(
                PerErrorCode.PER_DOCUMENTS_PENDING,
                mapOf("check" to it.code, "holder" to it.holder, "count" to it.count),
            )
        }
        val warnings = failing.filter { it.severity == CheckSeverity.WARNING }
        if (warnings.isNotEmpty() && !confirmWarnings) { // E8
            val first = warnings.first()
            throw ApiException(
                PerErrorCode.PER_CLOSE_WARNINGS,
                mapOf("check" to first.code, "holder" to first.holder, "count" to first.count, "warnings" to warnings.size),
            )
        }
        val period = find(id)
        // Closing is a CRITICAL event (BR-AUD-002); the year and month name the period in the audit log (UC-AUD-001's summary).
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "period.close",
                entityType = "accounting_period",
                entityId = period.id,
                before = mapOf("status" to locked.status),
                after =
                    mapOf(
                        "status" to CLOSED,
                        "year" to period.year,
                        "month" to period.month,
                        "forced" to false,
                        "warnings" to warnings.map { it.code },
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return period
    }

    /** UC-PER-006: the period's checks, read without locks; a count the session may not read is null (BR-REP-008). */
    @Transactional(readOnly = true)
    fun checks(
        id: UUID,
        session: CurrentSession,
    ): PeriodChecksResponse {
        val period = find(id)
        val items =
            checks.of(PeriodRef(period.id, period.year, period.month), lock = false).map {
                PeriodCheckItem(
                    code = it.code,
                    severity = it.severity.name,
                    holder = it.holder,
                    passed = it.passed,
                    count = it.count.takeIf { _ -> it.readCode in session.permissions },
                    readCode = it.readCode,
                    oldestDays = it.oldestDays.takeIf { _ -> it.readCode in session.permissions },
                )
            }
        return PeriodChecksResponse(period.id, period.year, period.month, period.status, items)
    }

    internal class Locked(
        val status: String,
        val version: Long,
        val year: Int,
        val month: Int,
    )

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    private fun withChecks(period: PeriodResponse): PeriodResponse {
        if (period.status != OPEN) return period
        val failing = checks.of(PeriodRef(period.id, period.year, period.month), lock = false).filterNot { it.passed }
        return period.copy(
            checks =
                CheckSummary(
                    blocking = failing.count { it.severity == CheckSeverity.BLOCKING },
                    warnings = failing.count { it.severity == CheckSeverity.WARNING },
                ),
        )
    }

    /** `FOR NO KEY UPDATE` conflicts with the posting's `FOR SHARE`, so it waits for a posting in flight and then runs. */
    private fun lock(id: UUID): Locked = lockPeriod(jdbc, id)

    private fun find(id: UUID): PeriodResponse = named(listOf(findPeriod(jdbc, id))).single()

    private fun ofYear(year: Int): List<PeriodResponse> =
        named(
            jdbc
                .sql("$PERIOD_SELECT WHERE p.tenant_id = :tenant AND p.year = :year ORDER BY p.month, p.id")
                .param("tenant", TenantContext.require())
                .param("year", year)
                .query { row, _ -> row.toPeriod() }
                .list(),
        )

    /** The periods with the names of who closed them and who asked to reopen them, from the company's user directory (BR-AUD-005). */
    private fun named(periods: List<PeriodResponse>): List<PeriodResponse> {
        val ids = periods.flatMap { listOfNotNull(it.closedBy?.id, it.pendingReopen?.requester?.id) }.toSet()
        if (ids.isEmpty()) return periods
        val names = actors.namesOf(ids)
        return periods.map { period ->
            period.copy(
                closedBy = namedPersonOrNull(period.closedBy?.id, names),
                pendingReopen = period.pendingReopen?.let { it.copy(requester = namedPerson(it.requester.id, names)) },
            )
        }
    }

    internal companion object {
        const val FUTURE = "FUTURE"
        const val OPEN = "OPEN"
        const val CLOSED = "CLOSED"
    }
}

/** The period [id] locked `FOR NO KEY UPDATE` (the close's and the reopening's lock); 404 when it is not the tenant's. */
internal fun lockPeriod(
    jdbc: JdbcClient,
    id: UUID,
): PeriodService.Locked =
    jdbc
        .sql(
            "SELECT status, version, year, month FROM accounting_period WHERE id = :id AND tenant_id = :tenant FOR NO KEY UPDATE",
        ).param("id", id)
        .param("tenant", TenantContext.require())
        .query { row, _ -> PeriodService.Locked(row.getString("status"), row.getLong("version"), row.getInt("year"), row.getInt("month")) }
        .optional()
        .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }

/** The period [id] as the API returns it, without its checks; 404 when it is not the tenant's. */
internal fun findPeriod(
    jdbc: JdbcClient,
    id: UUID,
): PeriodResponse =
    jdbc
        .sql("$PERIOD_SELECT WHERE p.id = :id AND p.tenant_id = :tenant")
        .param("id", id)
        .param("tenant", TenantContext.require())
        .query { row, _ -> row.toPeriod() }
        .optional()
        .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }

/**
 * The number of entries is a plain count over `journal_entry_period_idx`, an index-only scan (UC-PER-001, "Counts": p95 3.4 ms for
 * a year of 10 000 entries a month); the pending request through `period_reopen_request_pending_uq`. The alias `p` is what the
 * callers' conditions name.
 */
private const val PERIOD_SELECT =
    "SELECT p.id, p.year, p.month, p.starts_on, p.ends_on, p.status, p.closed_at, p.closed_by, p.closed_with_pending, p.forced, " +
        "p.reopen_until, p.version, p.created_at, p.created_by, p.updated_at, p.updated_by, " +
        "(SELECT count(*) FROM journal_entry e WHERE e.tenant_id = p.tenant_id AND e.period_id = p.id) AS entry_count, " +
        "r.id AS request_id, r.reason AS request_reason, r.requested_by, r.requested_at, r.version AS request_version " +
        "FROM accounting_period p LEFT JOIN period_reopen_request r " +
        "ON r.tenant_id = p.tenant_id AND r.period_id = p.id AND r.status = 'PENDIENTE'"

private fun ResultSet.toPeriod() =
    PeriodResponse(
        id = getObject("id", UUID::class.java),
        year = getInt("year"),
        month = getInt("month"),
        startsOn = getObject("starts_on", LocalDate::class.java),
        endsOn = getObject("ends_on", LocalDate::class.java),
        status = getString("status"),
        entryCount = getLong("entry_count"),
        closedAt = instantOrNull("closed_at"),
        closedBy = getObject("closed_by", UUID::class.java)?.let { NamedPerson(it, null) },
        closedWithPending = getBoolean("closed_with_pending"),
        forced = getBoolean("forced"),
        reopenUntil = instantOrNull("reopen_until"),
        pendingReopen =
            getObject("request_id", UUID::class.java)?.let {
                PendingReopen(
                    id = it,
                    reason = getString("request_reason"),
                    requestedBy = getObject("requested_by", UUID::class.java),
                    requester = NamedPerson(getObject("requested_by", UUID::class.java), null),
                    requestedAt = instant("requested_at"),
                    version = getLong("request_version"),
                )
            },
        checks = null,
        version = getLong("version"),
        createdAt = instant("created_at"),
        createdBy = getObject("created_by", UUID::class.java),
        updatedAt = instant("updated_at"),
        updatedBy = getObject("updated_by", UUID::class.java),
    )
