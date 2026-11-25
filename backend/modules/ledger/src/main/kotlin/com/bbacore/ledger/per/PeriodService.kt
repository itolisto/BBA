package com.bbacore.ledger.per

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.ledger.api.PeriodHolds
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** One accounting period as the API returns it (UC-PER-001..004). */
internal data class PeriodResponse(
    val id: UUID,
    val year: Int,
    val month: Int,
    val startsOn: LocalDate,
    val endsOn: LocalDate,
    @field:Schema(allowableValues = ["OPEN", "CLOSED"])
    val status: String,
    @field:Schema(description = "The entries whose period this is, posted or voided, reversals included")
    val entryCount: Long,
    val closedAt: Instant?,
    val closedBy: UUID?,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

/** UC-PER-001..004. Each method is one transaction, bound to the session's tenant. */
@Service
internal class PeriodService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val holds: List<PeriodHolds>,
) {
    /** UC-PER-001: the periods of [year] by month; a year not opened is an empty list. */
    @Transactional(readOnly = true)
    fun list(year: Int): ListResponse<PeriodResponse> = ListResponse.ofAll(ofYear(year))

    /** UC-PER-002: the twelve months, all open. The unique index decides when two requests open the same year at once. */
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
                    "INSERT INTO accounting_period (tenant_id, year, month, created_at, created_by, updated_at, updated_by) " +
                        "SELECT :tenant, :year, month, :now, :user, :now, :user FROM generate_series(1, 12) AS month",
                ).param("tenant", TenantContext.require())
                .param("year", year)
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
        return ListResponse.ofAll(ofYear(year))
    }

    /**
     * UC-PER-003. The row is locked first, which waits for any posting in flight into it (they hold it shared). E7 (BR-PER-005,
     * increment 7b-1): holding the row, each [PeriodHolds] is asked for the documents of the month still waiting for an outside
     * party; any answer above 0 refuses the close and rolls it back.
     */
    @Transactional
    fun close(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): PeriodResponse {
        val locked = lock(id)
        if (locked.version != expectedVersion) throw versionConflict(locked.version) // E4
        if (locked.status == CLOSED) throw ApiException(PerErrorCode.PER_ALREADY_CLOSED) // E3
        // The time is read after the lock: every entry that got in committed before it.
        change(id, locked.version, CLOSED, clock.instant(), session)
        val period = find(id)
        holds.forEach { hold ->
            val count = hold.pending(period.year, period.month)
            if (count > 0) throw ApiException(PerErrorCode.PER_DOCUMENTS_PENDING, mapOf("holder" to hold.holder, "count" to count)) // E7
        }
        audit(session, "period.close", period, locked.status, CLOSED, null)
        return period
    }

    /** UC-PER-004. */
    @Transactional
    fun reopen(
        id: UUID,
        expectedVersion: Long,
        motive: String,
        session: CurrentSession,
    ): PeriodResponse {
        val locked = lock(id)
        if (locked.version != expectedVersion) throw versionConflict(locked.version)
        if (locked.status == OPEN) throw ApiException(PerErrorCode.PER_ALREADY_OPEN)
        change(id, locked.version, OPEN, null, session)
        val period = find(id)
        audit(session, "period.reopen", period, locked.status, OPEN, motive)
        return period
    }

    private class Locked(
        val status: String,
        val version: Long,
    )

    /** `FOR NO KEY UPDATE` conflicts with the posting's `FOR SHARE`, so it waits for a posting in flight and then runs. */
    private fun lock(id: UUID): Locked =
        jdbc
            .sql("SELECT status, version FROM accounting_period WHERE id = :id AND tenant_id = :tenant FOR NO KEY UPDATE")
            .param("id", id)
            .param("tenant", TenantContext.require())
            .query { row, _ -> Locked(row.getString("status"), row.getLong("version")) }
            .optional()
            .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }

    private fun change(
        id: UUID,
        version: Long,
        status: String,
        closedAt: Instant?,
        session: CurrentSession,
    ) {
        jdbc
            .sql(
                "UPDATE accounting_period SET status = :status, closed_at = :closedAt, closed_by = :closedBy, " +
                    "updated_at = :now, updated_by = :user, version = version + 1 " +
                    "WHERE id = :id AND tenant_id = :tenant AND version = :version",
            ).param("status", status)
            .param("closedAt", closedAt?.toSqlTimestamp())
            .param("closedBy", if (closedAt == null) null else session.userId)
            .param("now", clock.instant().toSqlTimestamp())
            .param("user", session.userId)
            .param("id", id)
            .param("tenant", TenantContext.require())
            .param("version", version)
            .update()
    }

    private fun audit(
        session: CurrentSession,
        action: String,
        period: PeriodResponse,
        from: String,
        to: String,
        motive: String?,
    ) {
        // Closing and reopening are CRITICAL events (BR-AUD-002).
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = action,
                entityType = "accounting_period",
                entityId = period.id,
                before = mapOf("status" to from),
                // The year and month name the period in the audit log (UC-AUD-001's summary).
                after =
                    listOfNotNull(
                        "status" to to,
                        "year" to period.year,
                        "month" to period.month,
                        motive?.let { "motive" to it },
                    ).toMap(),
                severity = AuditSeverity.CRITICAL,
            ),
        )
    }

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    private fun find(id: UUID): PeriodResponse =
        jdbc
            .sql("$SELECT WHERE p.id = :id AND p.tenant_id = :tenant")
            .param("id", id)
            .param("tenant", TenantContext.require())
            .query { row, _ -> row.toPeriod() }
            .single()

    private fun ofYear(year: Int): List<PeriodResponse> =
        jdbc
            .sql("$SELECT WHERE p.tenant_id = :tenant AND p.year = :year ORDER BY p.month, p.id")
            .param("tenant", TenantContext.require())
            .param("year", year)
            .query { row, _ -> row.toPeriod() }
            .list()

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
            closedBy = getObject("closed_by", UUID::class.java),
            version = getLong("version"),
            createdAt = instant("created_at"),
            createdBy = getObject("created_by", UUID::class.java),
            updatedAt = instant("updated_at"),
            updatedBy = getObject("updated_by", UUID::class.java),
        )

    private companion object {
        const val OPEN = "OPEN"
        const val CLOSED = "CLOSED"

        /**
         * The number of entries is a plain count over `journal_entry_period_idx`, an index-only scan (UC-PER-001, "Counts": p95
         * 3.4 ms for a year of 10 000 entries a month). The alias `p` is what the conditions of [find] and [ofYear] name.
         */
        const val SELECT =
            "SELECT p.id, p.year, p.month, p.starts_on, p.ends_on, p.status, p.closed_at, p.closed_by, p.version, p.created_at, " +
                "p.created_by, p.updated_at, p.updated_by, " +
                "(SELECT count(*) FROM journal_entry e WHERE e.tenant_id = p.tenant_id AND e.period_id = p.id) AS entry_count " +
                "FROM accounting_period p"
    }
}
