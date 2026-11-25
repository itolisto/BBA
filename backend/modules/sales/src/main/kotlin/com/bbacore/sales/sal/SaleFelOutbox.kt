package com.bbacore.sales.sal

import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** What a sale's outbox row asks of the certifier (ADR-0018). */
internal enum class OutboxAction { CERTIFY, CANCEL }

/** How an attempt ended without settling its row (`sale_fel_outbox.last_error`): a code, never text. */
internal enum class OutboxError { UNREACHABLE, TIMEOUT, CERTIFIER_ERROR, RECORD_FAILED }

/**
 * One claimed row. [unknown] says the last attempt may have reached the certifier (it timed out, the certifier failed, the answer
 * could not be recorded, or an earlier claim expired with no outcome): the next attempt asks `find` before sending anything again.
 */
internal class OutboxClaim(
    /** The outbox row's own id. */
    val id: UUID,
    val saleId: UUID,
    val action: OutboxAction,
    val attempts: Int,
    val unknown: Boolean,
    val createdAt: Instant,
    /** The claim's own end, as stored: the fence of [SaleFelOutbox.release] and [SaleFelOutbox.unclaim]. */
    val claimedUntil: Instant,
)

/**
 * The certification outbox (`sale_fel_outbox`, ADR-0018), in the caller's transaction. The times are the application's clock. A
 * row is claimed by a conditional update (unclaimed, or its claim expired), so the request's own attempt and the worker never
 * both call the certifier for one row.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class SaleFelOutbox(
    private val jdbc: JdbcClient,
) {
    /** The open row of [saleId] for [action], inserted already claimed by the request that writes it (its first attempt). */
    fun openClaimed(
        saleId: UUID,
        action: OutboxAction,
        now: Instant,
    ) {
        jdbc
            .sql(
                "INSERT INTO sale_fel_outbox (id, tenant_id, sale_id, action, attempts, next_attempt_at, claimed_until, created_at) " +
                    "VALUES (:id, :tenant, :sale, :action, 1, :until, :until, :now)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", TenantContext.require())
            .param("sale", saleId)
            .param("action", action.name)
            .param("until", now.plus(CLAIM).toSqlTimestamp())
            .param("now", now.toSqlTimestamp())
            .update()
    }

    /** Claims the open row of [saleId] for [action] when nobody holds it; null when there is none or another holds it. */
    fun claim(
        saleId: UUID,
        action: OutboxAction,
        now: Instant,
    ): OutboxClaim? =
        jdbc
            .sql(
                "WITH row AS (SELECT id, claimed_until IS NOT NULL AS expired FROM sale_fel_outbox WHERE tenant_id = :tenant " +
                    "AND sale_id = :sale AND action = :action AND done_at IS NULL AND (claimed_until IS NULL OR claimed_until < :now) " +
                    "FOR UPDATE) " +
                    "UPDATE sale_fel_outbox o SET claimed_until = :until, attempts = o.attempts + 1 FROM row " +
                    "WHERE o.tenant_id = :tenant AND o.id = row.id " +
                    "RETURNING o.id, o.sale_id, o.action, o.attempts, o.last_error, row.expired, o.created_at, o.claimed_until",
            ).param("tenant", TenantContext.require())
            .param("sale", saleId)
            .param("action", action.name)
            .param("now", now.toSqlTimestamp())
            .param("until", now.plus(CLAIM).toSqlTimestamp())
            .query { rs, _ -> claimOf(rs) }
            .optional()
            .orElse(null)

    /**
     * The worker's claim (ADR-0018): the bound tenant's oldest due row, skipping those another holds and the rows of [seen] (those
     * this run already attempted), or null when none is due. One row per claim, each claimed right before its attempt (security
     * review 2026-11-25, M1): a batch claimed at once would reach its last rows after their claim had run out.
     */
    fun claimNext(
        now: Instant,
        seen: Collection<UUID>,
    ): OutboxClaim? =
        jdbc
            .sql(
                "WITH due AS (SELECT id, claimed_until IS NOT NULL AS expired FROM sale_fel_outbox WHERE tenant_id = :tenant " +
                    "AND done_at IS NULL AND next_attempt_at <= :now AND (claimed_until IS NULL OR claimed_until < :now) " +
                    "AND id <> ALL(:seen) ORDER BY next_attempt_at, id LIMIT 1 FOR UPDATE SKIP LOCKED) " +
                    "UPDATE sale_fel_outbox o SET claimed_until = :until, attempts = o.attempts + 1 FROM due " +
                    "WHERE o.tenant_id = :tenant AND o.id = due.id " +
                    "RETURNING o.id, o.sale_id, o.action, o.attempts, o.last_error, due.expired, o.created_at, o.claimed_until",
            ).param("tenant", TenantContext.require())
            .param("now", now.toSqlTimestamp())
            .param("until", now.plus(CLAIM).toSqlTimestamp())
            .param("seen", SqlArrayValue("uuid", *seen.toTypedArray()))
            .query { rs, _ -> claimOf(rs) }
            .optional()
            .orElse(null)

    /**
     * Whether the claim [mine] still holds [saleId]'s open row for [action] for one more certifier call after [now]: the fence
     * right before each call to the certifier (security review 2026-11-25, M1). A holder whose claim ran out, or will run out during
     * the call ([CALL]), or was taken by another since, calls nothing: another holder may already have asked `find` and sent the DTE.
     */
    fun holds(
        saleId: UUID,
        action: OutboxAction,
        mine: Instant,
        now: Instant,
    ): Boolean =
        jdbc
            .sql(
                "SELECT EXISTS (SELECT 1 FROM sale_fel_outbox WHERE tenant_id = :tenant AND sale_id = :sale AND action = :action " +
                    "AND done_at IS NULL AND claimed_until = :mine AND claimed_until > :callEnd)",
            ).param("tenant", TenantContext.require())
            .param("sale", saleId)
            .param("action", action.name)
            .param("mine", mine.toSqlTimestamp())
            .param("callEnd", now.plus(CALL).toSqlTimestamp())
            .query(Boolean::class.java)
            .single()

    /**
     * The claim the request inserted with the open row of [saleId] for [action] (its first attempt): its end, or null when the row
     * is gone, its claim has run out by [now], or another took it since (any later claim raises `attempts` past 1). So a request
     * that stalled past its claim never acts on a worker's claim, and never sends without the worker's `find` first.
     */
    fun held(
        saleId: UUID,
        action: OutboxAction,
        now: Instant,
    ): Instant? =
        jdbc
            .sql(
                "SELECT claimed_until FROM sale_fel_outbox WHERE tenant_id = :tenant AND sale_id = :sale AND action = :action " +
                    "AND done_at IS NULL AND attempts = 1 AND claimed_until > :now",
            ).param("tenant", TenantContext.require())
            .param("sale", saleId)
            .param("action", action.name)
            .param("now", now.toSqlTimestamp())
            .query { rs, _ -> rs.instantOrNull("claimed_until") }
            .optional()
            .orElse(null)

    /**
     * The attempt ended unsettled: the row is free again, due after its backoff, with [error]. Fenced by the claim [mine] (db-reviewer
     * 2026-11-25, W1): a holder whose claim expired and was taken by another changes nothing. False when it lost the claim.
     */
    fun release(
        saleId: UUID,
        action: OutboxAction,
        error: OutboxError,
        now: Instant,
        mine: Instant,
    ): Boolean =
        jdbc
            .sql(
                "UPDATE sale_fel_outbox SET claimed_until = NULL, last_error = :error, " +
                    "next_attempt_at = CAST(:now AS timestamptz) + make_interval(mins => " +
                    "(CASE attempts WHEN 1 THEN 1 WHEN 2 THEN 2 WHEN 3 THEN 5 WHEN 4 THEN 10 WHEN 5 THEN 30 ELSE 60 END)) " +
                    "WHERE tenant_id = :tenant AND sale_id = :sale AND action = :action AND done_at IS NULL AND claimed_until = :mine",
            ).param("error", error.name)
            .param("now", now.toSqlTimestamp())
            .param("tenant", TenantContext.require())
            .param("sale", saleId)
            .param("action", action.name)
            .param("mine", mine.toSqlTimestamp())
            .update() == 1

    /** The claim [mine] of [saleId]'s open row for [action] given back, its error and next attempt as they were; fenced as [release]. */
    fun unclaim(
        saleId: UUID,
        action: OutboxAction,
        mine: Instant,
    ): Boolean =
        jdbc
            .sql(
                "UPDATE sale_fel_outbox SET claimed_until = NULL WHERE tenant_id = :tenant AND sale_id = :sale AND action = :action " +
                    "AND done_at IS NULL AND claimed_until = :mine",
            ).param("tenant", TenantContext.require())
            .param("sale", saleId)
            .param("action", action.name)
            .param("mine", mine.toSqlTimestamp())
            .update() == 1

    /** The row is settled: its sale left the state that needed it (the outbox check compares them at commit). */
    fun done(
        saleId: UUID,
        action: OutboxAction,
        now: Instant,
    ) {
        jdbc
            .sql(
                "UPDATE sale_fel_outbox SET done_at = :now, claimed_until = NULL WHERE tenant_id = :tenant AND sale_id = :sale " +
                    "AND action = :action AND done_at IS NULL",
            ).param("now", now.toSqlTimestamp())
            .param("tenant", TenantContext.require())
            .param("sale", saleId)
            .param("action", action.name)
            .update()
    }

    /**
     * The worker's daily purge of the bound tenant: rows done before [before] (90 days before the application's now) and, the
     * guard's own bound, 90 days before the database's.
     */
    fun purge(before: Instant): Int =
        jdbc
            .sql(
                "DELETE FROM sale_fel_outbox WHERE tenant_id = :tenant AND done_at < :before AND done_at <= now() - interval '90 days'",
            ).param("tenant", TenantContext.require())
            .param("before", before.toSqlTimestamp())
            .update()

    private fun claimOf(rs: java.sql.ResultSet): OutboxClaim {
        val error = rs.getString("last_error")?.let { OutboxError.valueOf(it) }
        return OutboxClaim(
            id = rs.getObject("id", UUID::class.java),
            saleId = rs.getObject("sale_id", UUID::class.java),
            action = OutboxAction.valueOf(rs.getString("action")),
            attempts = rs.getInt("attempts"),
            unknown = rs.getBoolean("expired") || (error != null && error != OutboxError.UNREACHABLE),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            claimedUntil = checkNotNull(rs.instantOrNull("claimed_until")),
        )
    }

    companion object {
        /** How long a claim holds a row: a certifier's call (10 s) with room to record its answer. */
        val CLAIM: Duration = Duration.ofSeconds(60)

        /**
         * The room a claim must still have at the fence (db-reviewer 2026-11-25): a certifier's call gives up in 10 s
         * (`FelCertifier`), with margin, so the claim cannot run out while the call is in flight.
         */
        val CALL: Duration = Duration.ofSeconds(15)

        /** The backoff of ADR-0018 after the n-th attempt: 1, 2, 5, 10, 30 minutes, then hourly. */
        fun backoff(attempts: Int): Duration =
            Duration.ofMinutes(
                when (attempts) {
                    1 -> 1L
                    2 -> 2L
                    3 -> 5L
                    4 -> 10L
                    5 -> 30L
                    else -> 60L
                },
            )
    }
}
