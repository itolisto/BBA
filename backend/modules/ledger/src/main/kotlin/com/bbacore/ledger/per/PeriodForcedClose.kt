package com.bbacore.ledger.per

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.ledger.api.CheckSeverity
import com.bbacore.ledger.api.PeriodRef
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** Why the system closes a month (BR-PER-007), as its audit event names it. */
internal enum class ForcedReason {
    /** An open month two or more back from the current one. */
    TWO_BACK,

    /** A reopened month past its limit (BR-PER-009), wherever it is. */
    REOPEN_EXPIRED,

    /** December past the company's date of the next year (BR-PER-006, provisional a-60). */
    DECEMBER_LIMIT,
}

/**
 * BR-PER-007 (UC-PER-003 A3, slice 13b): the system closes, by force and without waiting for any check, an `OPEN` month that is due:
 * - a reopened month (BR-PER-009) once its `reopen_until` has passed, wherever it is (the reopening's limit wins over the rest);
 * - else a December two or more back once today (America/Guatemala) is after the company's December date of the next year
 *   (`period_setting`, default 31 March; 29 February read as the 28th in a common year);
 * - else any month two or more back.
 * The previous and the current month are never closed by it unless reopened and expired. Each month is closed in its own transaction
 * ([closeIfDue]): its row locked `FOR NO KEY UPDATE` (a posting in flight holds it shared, so it commits first, and a person's close
 * locks it the same way), its due-ness read again under the lock, every module's checks asked with `lock = true` (BR-PER-008), and
 * the month marked `forced`, with `closed_with_pending` when a blocking check fails and `pending_snapshot` the failing checks as they
 * counted (code, severity, holder, count, read code). The audit event `period.close` (CRITICAL) is the system actor's. Times are the
 * application's clock, never SQL `now()`.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class PeriodForcedClose(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val checks: PeriodChecks,
    private val json: JsonMapper,
) {
    /** The ids of the company's `OPEN` months that may be due, oldest first; read without locks ([closeIfDue] decides). */
    fun candidates(): List<UUID> {
        val today = BusinessDate.today(clock)
        return jdbc
            .sql(
                "SELECT id FROM accounting_period WHERE tenant_id = :tenant AND status = 'OPEN' " +
                    "AND (starts_on < :previous OR reopen_until <= :now) ORDER BY year, month, id",
            ).param("tenant", TenantContext.require())
            .param("previous", YearMonth.from(today).minusMonths(1).atDay(1))
            .param("now", clock.instant().toSqlTimestamp())
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .list()
    }

    /** Closes the month [id] when it is still `OPEN` and due under its lock; the month closed, or null. */
    fun closeIfDue(id: UUID): YearMonth? {
        val row =
            jdbc
                .sql(
                    "SELECT year, month, status, reopen_until FROM accounting_period WHERE id = :id AND tenant_id = :tenant " +
                        "FOR NO KEY UPDATE",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .query { rs, _ -> Locked(rs.getInt("year"), rs.getInt("month"), rs.getString("status"), rs.instantOrNull("reopen_until")) }
                .optional()
                .orElse(null) ?: return null
        if (row.status != PeriodService.OPEN) return null
        // The time is read after the lock, as a person's close reads it: every entry that got in committed before it.
        val now = clock.instant()
        val reason = reason(row, BusinessDate.today(clock), now) ?: return null
        val failing = checks.of(PeriodRef(id, row.year, row.month), lock = true).filterNot { it.passed }
        val pending = failing.any { it.severity == CheckSeverity.BLOCKING }
        val snapshot =
            failing.map {
                mapOf(
                    "code" to it.code,
                    "severity" to it.severity.name,
                    "holder" to it.holder,
                    "count" to it.count,
                    "readCode" to it.readCode,
                )
            }
        jdbc
            .sql(
                "UPDATE accounting_period SET status = 'CLOSED', closed_at = :now, closed_by = NULL, forced = true, " +
                    "closed_with_pending = :pending, pending_snapshot = CAST(:snapshot AS jsonb), reopen_until = NULL, " +
                    "reopen_request_id = NULL, updated_at = :now, updated_by = NULL, version = version + 1 " +
                    "WHERE id = :id AND tenant_id = :tenant AND status = 'OPEN'",
            ).param("now", now.toSqlTimestamp())
            .param("pending", pending)
            .param("snapshot", json.writeValueAsString(snapshot))
            .param("id", id)
            .param("tenant", TenantContext.require())
            .update()
            .also { check(it == 1) { "the month was locked OPEN, so the conditional update must find it" } }
        audit.write(
            AuditEvent(
                actor = AuditActor.System,
                action = "period.close",
                entityType = "accounting_period",
                entityId = id,
                before = mapOf("status" to PeriodService.OPEN, "reopenUntil" to row.reopenUntil?.toString()),
                after =
                    mapOf(
                        "status" to PeriodService.CLOSED,
                        "year" to row.year,
                        "month" to row.month,
                        "forced" to true,
                        "reason" to reason.name,
                        "closedWithPending" to pending,
                        "pending" to snapshot,
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return YearMonth.of(row.year, row.month)
    }

    /** Why [row] is due on [today] at [now], or null when it is not. */
    private fun reason(
        row: Locked,
        today: LocalDate,
        now: Instant,
    ): ForcedReason? {
        row.reopenUntil?.let { return ForcedReason.REOPEN_EXPIRED.takeIf { _ -> !it.isAfter(now) } }
        val month = YearMonth.of(row.year, row.month)
        if (month >= YearMonth.from(today).minusMonths(1)) return null
        if (row.month == DECEMBER) return ForcedReason.DECEMBER_LIMIT.takeIf { today.isAfter(decemberUntil(row.year)) }
        return ForcedReason.TWO_BACK
    }

    /** The day the system closes [month] when it is still open and not reopened: the 1st two months on, December after its date. */
    fun closesOn(month: YearMonth): LocalDate {
        val twoOn = month.plusMonths(2).atDay(1)
        if (month.monthValue != DECEMBER) return twoOn
        return maxOf(twoOn, decemberUntil(month.year).plusDays(1))
    }

    /** The day of the year after [year] until which its December stays open (`period_setting`, else 31 March). */
    fun decemberUntil(year: Int): LocalDate {
        val (month, day) =
            jdbc
                .sql("SELECT december_until_month, december_until_day FROM period_setting WHERE tenant_id = :tenant")
                .param("tenant", TenantContext.require())
                .query { rs, _ -> rs.getInt(1) to rs.getInt(2) }
                .optional()
                .orElse(DEFAULT_DECEMBER_MONTH to DEFAULT_DECEMBER_DAY)
        val limit = YearMonth.of(year + 1, month)
        return limit.atDay(minOf(day, limit.lengthOfMonth()))
    }

    private class Locked(
        val year: Int,
        val month: Int,
        val status: String,
        val reopenUntil: Instant?,
    )

    private companion object {
        const val DECEMBER = 12
        const val DEFAULT_DECEMBER_MONTH = 3
        const val DEFAULT_DECEMBER_DAY = 31
    }
}
