package com.bbacore.ledger.per

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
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
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.util.UUID

/** A reopening request as UC-PER-004, UC-PER-005 and UC-PER-009 answer it. */
internal data class ReopenRequestResponse(
    val id: UUID,
    val periodId: UUID,
    val year: Int,
    val month: Int,
    @field:Schema(allowableValues = ["PENDIENTE", "APROBADA", "RECHAZADA"])
    val status: String,
    val reason: String,
    val requestedBy: UUID,
    val requestedAt: Instant,
    val decidedBy: UUID?,
    val decidedAt: Instant?,
    val rejectReason: String?,
    @field:Schema(description = "An approval's limit: the start of the 8th day counting the approval's, America/Guatemala")
    val reopenUntil: Instant?,
    val version: Long,
)

/**
 * UC-PER-004 and UC-PER-005 (BR-PER-009, slice 13a): a closed month is reopened by a request with a reason, which another holder of
 * `period.reopen` approves or rejects through a one-step `PERIOD_REOPEN` round (the engine bars the requester, BR-APR-002). Every
 * method locks the period `FOR NO KEY UPDATE` first, as the close does, then the request.
 */
@Service
internal class PeriodReopenService(
    private val jdbc: JdbcClient,
    private val approvals: Approvals,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** UC-PER-004. */
    @Transactional
    fun request(
        periodId: UUID,
        reason: String,
        session: CurrentSession,
    ): ReopenRequestResponse {
        val period = lockPeriod(jdbc, periodId) // E3
        if (period.status == PeriodService.OPEN) throw ApiException(PerErrorCode.PER_ALREADY_OPEN) // E4
        if (period.status == PeriodService.FUTURE) throw ApiException(PerErrorCode.PER_PERIOD_FUTURE) // E4
        pendingOf(periodId)?.let { throw pending(it) } // E5
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val round = approvals.submit(Subject(SubjectType.PERIOD_REOPEN, id), session.userId)
        try {
            jdbc
                .sql(
                    "INSERT INTO period_reopen_request (id, tenant_id, period_id, reason, requested_by, requested_at, round_id, " +
                        "period_version, created_at, created_by, updated_at, updated_by) " +
                        "VALUES (:id, :tenant, :period, :reason, :user, :now, :round, :periodVersion, :now, :user, :now, :user)",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("period", periodId)
                .param("reason", reason)
                .param("user", session.userId)
                .param("now", now.toSqlTimestamp())
                .param("round", round.id)
                .param("periodVersion", period.version)
                .update()
        } catch (_: DuplicateKeyException) {
            // The period's lock orders two requests, so this is a backstop: period_reopen_request_pending_uq.
            throw pending(checkNotNull(pendingOf(periodId)))
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "period.reopen_request",
                entityType = "accounting_period",
                entityId = periodId,
                after = mapOf("requestId" to id, "year" to period.year, "month" to period.month, "reason" to reason),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return find(id)
    }

    /**
     * UC-PER-005: the round approved by the engine (which refuses the requester, E3), the request `APROBADA`, and the period `OPEN`
     * until the start of the 8th day counting today, America/Guatemala.
     */
    @Transactional
    fun approve(
        requestId: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): ReopenRequestResponse {
        val (request, period) = lockBoth(requestId, expectedVersion)
        if (period.status != PeriodService.CLOSED) throw ApiException(PerErrorCode.PER_ALREADY_OPEN)
        approvals.approve(request.roundId, session.userId) // E3
        val now = clock.instant()
        val until =
            BusinessDate
                .today(clock)
                .plusDays(REOPEN_DAYS)
                .atStartOfDay(BusinessDate.ZONE)
                .toInstant()
        decide(requestId, "APROBADA", session, now, rejectReason = null, until = until)
        jdbc
            .sql(
                "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, closed_with_pending = false, " +
                    "forced = false, pending_snapshot = NULL, reopen_until = :until, reopen_request_id = :request, " +
                    "updated_at = :now, updated_by = :user, version = version + 1 WHERE id = :id AND tenant_id = :tenant",
            ).param("until", until.toSqlTimestamp())
            .param("request", requestId)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .param("id", request.periodId)
            .param("tenant", TenantContext.require())
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "period.reopen",
                entityType = "accounting_period",
                entityId = request.periodId,
                before = mapOf("status" to PeriodService.CLOSED),
                after =
                    mapOf(
                        "status" to PeriodService.OPEN,
                        "year" to period.year,
                        "month" to period.month,
                        "reason" to request.reason,
                        "requestedBy" to request.requestedBy,
                        "requestId" to requestId,
                        "reopenUntil" to until.toString(),
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return find(requestId)
    }

    /** UC-PER-009: the round rejected with [reason], the request `RECHAZADA`; the period unchanged. */
    @Transactional
    fun reject(
        requestId: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): ReopenRequestResponse {
        val (request, period) = lockBoth(requestId, expectedVersion)
        approvals.reject(request.roundId, session.userId, reason) // E3
        decide(requestId, "RECHAZADA", session, clock.instant(), rejectReason = reason, until = null)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "period.reopen_reject",
                entityType = "accounting_period",
                entityId = request.periodId,
                after =
                    mapOf(
                        "year" to period.year,
                        "month" to period.month,
                        "requestId" to requestId,
                        "requestedBy" to request.requestedBy,
                        "reason" to reason,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return find(requestId)
    }

    private class LockedRequest(
        val periodId: UUID,
        val status: String,
        val reason: String,
        val requestedBy: UUID,
        val roundId: UUID,
        val version: Long,
    )

    /** The request's period `FOR NO KEY UPDATE`, then the request `FOR UPDATE`; E2 (404), E5 (412), E4 (not pending). */
    private fun lockBoth(
        requestId: UUID,
        expectedVersion: Long,
    ): Pair<LockedRequest, PeriodService.Locked> {
        val periodId =
            jdbc
                .sql("SELECT period_id FROM period_reopen_request WHERE id = :id AND tenant_id = :tenant")
                .param("id", requestId)
                .param("tenant", TenantContext.require())
                .query(UUID::class.java)
                .optional()
                .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
        val period = lockPeriod(jdbc, periodId)
        val request =
            jdbc
                .sql(
                    "SELECT period_id, status, reason, requested_by, round_id, version FROM period_reopen_request " +
                        "WHERE id = :id AND tenant_id = :tenant FOR UPDATE",
                ).param("id", requestId)
                .param("tenant", TenantContext.require())
                .query { rs, _ ->
                    LockedRequest(
                        periodId = rs.getObject("period_id", UUID::class.java),
                        status = rs.getString("status"),
                        reason = rs.getString("reason"),
                        requestedBy = rs.getObject("requested_by", UUID::class.java),
                        roundId = rs.getObject("round_id", UUID::class.java),
                        version = rs.getLong("version"),
                    )
                }.single()
        if (request.version != expectedVersion) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to request.version))
        }
        if (request.status != PENDIENTE) throw ApiException(PerErrorCode.PER_REOPEN_NOT_PENDING, mapOf("status" to request.status))
        return request to period
    }

    @Suppress("LongParameterList")
    private fun decide(
        id: UUID,
        status: String,
        session: CurrentSession,
        now: Instant,
        rejectReason: String?,
        until: Instant?,
    ) {
        jdbc
            .sql(
                "UPDATE period_reopen_request SET status = :status, decided_by = :user, decided_at = :now, " +
                    "reject_reason = :rejectReason, reopen_until = :until, updated_at = :now, updated_by = :user, " +
                    "version = version + 1 WHERE id = :id AND tenant_id = :tenant",
            ).param("status", status)
            .param("user", session.userId)
            .param("now", now.toSqlTimestamp())
            .param("rejectReason", rejectReason)
            .param("until", until?.toSqlTimestamp())
            .param("id", id)
            .param("tenant", TenantContext.require())
            .update()
    }

    private fun pendingOf(periodId: UUID): UUID? =
        jdbc
            .sql("SELECT id FROM period_reopen_request WHERE tenant_id = :tenant AND period_id = :period AND status = 'PENDIENTE'")
            .param("tenant", TenantContext.require())
            .param("period", periodId)
            .query(UUID::class.java)
            .optional()
            .orElse(null)

    private fun pending(requestId: UUID) = ApiException(PerErrorCode.PER_REOPEN_PENDING, mapOf("requestId" to requestId))

    private fun find(id: UUID): ReopenRequestResponse =
        jdbc
            .sql(
                "SELECT r.id, r.period_id, p.year, p.month, r.status, r.reason, r.requested_by, r.requested_at, r.decided_by, " +
                    "r.decided_at, r.reject_reason, r.reopen_until, r.version FROM period_reopen_request r " +
                    "JOIN accounting_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                    "WHERE r.id = :id AND r.tenant_id = :tenant",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .query { rs, _ -> rs.toRequest() }
            .single()

    private fun ResultSet.toRequest() =
        ReopenRequestResponse(
            id = getObject("id", UUID::class.java),
            periodId = getObject("period_id", UUID::class.java),
            year = getInt("year"),
            month = getInt("month"),
            status = getString("status"),
            reason = getString("reason"),
            requestedBy = getObject("requested_by", UUID::class.java),
            requestedAt = instant("requested_at"),
            decidedBy = getObject("decided_by", UUID::class.java),
            decidedAt = instantOrNull("decided_at"),
            rejectReason = getString("reject_reason"),
            reopenUntil = instantOrNull("reopen_until"),
            version = getLong("version"),
        )

    private companion object {
        const val PENDIENTE = "PENDIENTE"

        /** BR-PER-009: open until the end of the 7th day counting the approval's: the limit is the start of the 8th. */
        const val REOPEN_DAYS = 7L
    }
}

/**
 * UC-APR-001: a period's reopening (BR-PER-009, slice 13a, the 13 list's Decision 1, BR-APR-001 revised): a holder of
 * `period.reopen` requests it, another holder approves or rejects it in one step; the requester is barred from both.
 */
@Component
internal class PeriodReopenApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.PERIOD_REOPEN,
                module = "ledger",
                submitPermissions = listOf(PerPermissions.PERIOD_REOPEN),
                tiers = listOf(PlanTier(upTo = null, steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(PerPermissions.PERIOD_REOPEN))))),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-PER-009"),
            ),
        )
}
