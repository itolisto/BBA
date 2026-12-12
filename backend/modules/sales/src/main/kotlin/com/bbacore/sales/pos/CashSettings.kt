package com.bbacore.sales.pos

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.CheckSeverity
import com.bbacore.ledger.api.CloseCheck
import com.bbacore.ledger.api.PeriodCloseChecks
import com.bbacore.ledger.api.PeriodRef
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-POS-008, UC-POS-009 (fix round of 7d, BR-POS-007): the company's cash-difference limit, one `cash_setting` row created by its
 * first change; no row means [DEFAULT_LIMIT] and version 0 (the precedent of a system role never set, UC-COA-006). Plain SQL with a
 * lock and a conditional update, as the other guarded rows; the database keeps the row's invariants (`cash_setting_guard`).
 */
@Service
internal class CashSettingsService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val response: CashSettingsResponse,
    )

    /** UC-POS-008: for a holder of cash.read, cash.operate or cash.configure (E1). */
    @Transactional(readOnly = true)
    fun get(session: CurrentSession): CashSettingsResponse {
        if (READERS.none { it in session.permissions }) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PosPermissions.CASH_READ))
        }
        return row(lock = null)?.response ?: DEFAULT
    }

    /** UC-POS-009 step 4. */
    @Transactional
    fun set(
        expectedVersion: Long,
        limit: Long,
        session: CurrentSession,
    ): CashSettingsResponse {
        val current = row(lock = "FOR UPDATE")
        val version = current?.response?.version ?: 0
        if (version != expectedVersion) throw versionConflict(version) // E2
        val before = current?.response?.differenceLimit ?: DEFAULT_LIMIT
        if (before == limit) return current?.response ?: DEFAULT // A1
        val now = clock.instant().toSqlTimestamp()
        val id = current?.id ?: UuidV7.generate(clock.instant())
        if (current == null) {
            // Two first changes at once: the second waits on the unique tenant key, inserts nothing and answers the real version.
            val inserted =
                jdbc
                    .sql(
                        "INSERT INTO cash_setting (id, tenant_id, difference_limit, created_at, created_by, updated_at, updated_by) " +
                            "VALUES (:id, :tenant, :limit, :now, :user, :now, :user) ON CONFLICT (tenant_id) DO NOTHING",
                    ).param("id", id)
                    .param("tenant", TenantContext.require())
                    .param("limit", limit)
                    .param("now", now)
                    .param("user", session.userId)
                    .update()
            if (inserted == 0) throw versionConflict(row(lock = null)?.response?.version ?: 0)
        } else {
            val updated =
                jdbc
                    .sql(
                        "UPDATE cash_setting SET difference_limit = :limit, updated_at = :now, updated_by = :user, version = version + 1 " +
                            "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                    ).param("limit", limit)
                    .param("now", now)
                    .param("user", session.userId)
                    .param("tenant", TenantContext.require())
                    .param("id", id)
                    .param("version", version)
                    .update()
            check(updated == 1) { "the row was locked, so the conditional update must find it" }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_setting.update",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("differenceLimit" to before),
                after = mapOf("differenceLimit" to limit),
            ),
        )
        return checkNotNull(row(lock = null)).response
    }

    /**
     * BR-POS-007, in a close's transaction after the session's lock: the limit now, the company's row shared until the commit (a
     * change waits for the close, and the session's guard reads the same value), the default without a row.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun limitShared(): Long = row(lock = "FOR SHARE")?.response?.differenceLimit ?: DEFAULT_LIMIT

    private fun row(lock: String?): Row? =
        jdbc
            .sql(
                "SELECT id, difference_limit, version, updated_at, updated_by FROM cash_setting WHERE tenant_id = :tenant" +
                    (lock?.let { " $it" } ?: ""),
            ).param("tenant", TenantContext.require())
            .query { rs, _ ->
                Row(
                    rs.getObject("id", UUID::class.java),
                    CashSettingsResponse(
                        differenceLimit = rs.getLong("difference_limit"),
                        version = rs.getLong("version"),
                        updatedAt = rs.instantOrNull("updated_at"),
                        updatedBy = rs.getObject("updated_by", UUID::class.java),
                    ),
                )
            }.optional()
            .orElse(null)

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    companion object {
        const val ENTITY = "cash_setting"

        /** Q100.00: the user's default, 2026-11-26 (BR-POS-007). The session's guard holds the same number. */
        const val DEFAULT_LIMIT = 10_000L
        const val MAX_LIMIT = 100_000_000_000L
        val DEFAULT = CashSettingsResponse(DEFAULT_LIMIT, 0, null, null)
        val READERS = listOf(PosPermissions.CASH_READ, PosPermissions.CASH_OPERATE, PosPermissions.CASH_CONFIGURE)
    }
}

@RestController
@Tag(name = "POS")
internal class CashSettingsController(
    private val settings: CashSettingsService,
) {
    @AuthenticatedOnly
    @GetMapping(PATH)
    @Operation(
        operationId = "getCashSettings",
        summary = "UC-POS-008: See the cash settings (the difference above which a close waits for review)",
    )
    fun get(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CashSettingsResponse> {
        // E2: one resource, no parameters.
        request.parameterMap.keys
            .minOrNull()
            ?.let { throw ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to it)) }
        val found = settings.get(session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(found.version)).body(found)
    }

    @RequiresPermission(PosPermissions.CASH_CONFIGURE)
    @PutMapping(PATH)
    @Operation(operationId = "setCashSettings", summary = "UC-POS-009: Change the cash settings")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CashSettingsRequest::class))])
    fun set(
        @Parameter(description = "The settings' version as UC-POS-008 gave it, quoted; `\"0\"` when never set", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CashSettingsResponse> {
        // E3: every fault of the body in one answer.
        val fields = JsonBody.of(body, DIFFERENCE_LIMIT)
        val limit = fields.integer(DIFFERENCE_LIMIT, 0, CashSettingsService.MAX_LIMIT)
        fields.validate()
        val version = IfMatch.parse(ifMatch) // E2
        val saved = settings.set(version, checkNotNull(limit), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(saved.version)).body(saved)
    }

    private companion object {
        const val PATH = "/api/v1/cash-settings"
        const val DIFFERENCE_LIMIT = "differenceLimit"
    }
}

/**
 * BR-PER-008 checks 1 and 3 (UC-PER-003 E7). `POS_CLOSES_IN_REVIEW` (BR-PER-005, BR-POS-007, fix round of 7d): the cash sessions
 * whose close waits for review, by the close date, hold the period of that date: the review's confirmation posts on it. Counted
 * through `cash_session_review_idx`; with `lock` the close holds the period's row and a close to review holds it shared
 * (`Postings.checkPeriod`), so one waits for the other. `POS_SESSIONS_OPEN` (slice 13a): the sessions opened in the month still
 * `ABIERTA`, through `cash_session_opening_date_idx`; an opening takes no period lock and is read as committed.
 * `POS_DEPOSITS_IN_TRANSIT` (slice 14e, BR-PER-008, a warning): the deposits still `EN_TRANSITO` now dated on or before the month's
 * last day, with the oldest's age in days at that day, through `cash_deposit_status_date_idx`; a deposit confirmed since, even in a
 * later month, no longer warns (its confirmation's entry carries the transit account's balance from there).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class CashSessionPeriodChecks(
    private val jdbc: JdbcClient,
) : PeriodCloseChecks {
    override fun checks(
        period: PeriodRef,
        lock: Boolean,
    ): List<CloseCheck> {
        val counts =
            jdbc
                .sql(
                    "SELECT (SELECT count(*) FROM cash_session WHERE tenant_id = :tenant AND status = 'EN_REVISION' " +
                        "AND close_date BETWEEN :first AND :last) AS in_review, " +
                        "(SELECT count(*) FROM cash_session WHERE tenant_id = :tenant AND status = 'ABIERTA' " +
                        "AND opening_date BETWEEN :first AND :last) AS still_open, " +
                        "(SELECT count(*) FROM cash_deposit WHERE tenant_id = :tenant AND status = 'EN_TRANSITO' " +
                        "AND deposit_date <= :last) AS in_transit, " +
                        "(SELECT min(deposit_date) FROM cash_deposit WHERE tenant_id = :tenant AND status = 'EN_TRANSITO' " +
                        "AND deposit_date <= :last) AS oldest",
                ).param("tenant", TenantContext.require())
                .param("first", period.startsOn)
                .param("last", period.endsOn)
                .query { rs, _ ->
                    Counts(
                        inReview = rs.getLong("in_review"),
                        stillOpen = rs.getLong("still_open"),
                        inTransit = rs.getLong("in_transit"),
                        oldest = rs.getObject("oldest", LocalDate::class.java),
                    )
                }.single()
        val oldestDays = counts.oldest?.let { maxOf(0, ChronoUnit.DAYS.between(it, period.endsOn)) }
        return listOf(
            CloseCheck("POS_CLOSES_IN_REVIEW", CheckSeverity.BLOCKING, counts.inReview, HOLDER, PosPermissions.CASH_READ),
            CloseCheck("POS_SESSIONS_OPEN", CheckSeverity.BLOCKING, counts.stillOpen, HOLDER, PosPermissions.CASH_READ),
            CloseCheck(
                "POS_DEPOSITS_IN_TRANSIT",
                CheckSeverity.WARNING,
                counts.inTransit,
                DEPOSIT_HOLDER,
                PosPermissions.CASH_READ,
                oldestDays,
            ),
        )
    }

    private class Counts(
        val inReview: Long,
        val stillOpen: Long,
        val inTransit: Long,
        val oldest: LocalDate?,
    )

    private companion object {
        const val HOLDER = "CASH_SESSION"
        const val DEPOSIT_HOLDER = "CASH_DEPOSIT"
    }
}
