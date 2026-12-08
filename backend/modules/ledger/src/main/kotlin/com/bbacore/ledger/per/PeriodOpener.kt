package com.bbacore.ledger.per

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.auth.api.TenantDirectory
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.platform.api.time.BusinessDate
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import javax.sql.DataSource

/**
 * BR-PER-006 (slice 13a): a `FUTURE` month opens once the calendar (America/Guatemala, [BusinessDate]) reaches its first day. The
 * opening is one conditional `UPDATE ... WHERE status = 'FUTURE' AND starts_on <= today`, run before anyone takes the period's
 * shared lock and never an upgrade of it: two first postings of a month each run it, one opens the month, the other changes nothing,
 * and both then take `FOR SHARE` (UC-JRN-001 A-open, TC-JRN-001-50). Each month it opens writes `period.open` (CRITICAL) as the
 * system actor. Only an existing row opens: a year never opened stays missing.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class PeriodOpener(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** Opens [year]-[month] if it is `FUTURE` and has started; nothing when it has not, or is not `FUTURE`. */
    fun openIfStarted(
        year: Int,
        month: Int,
    ) {
        val today = BusinessDate.today(clock)
        if (LocalDate.of(year, month, 1).isAfter(today)) return
        open("AND year = :year AND month = :month", mapOf("year" to year, "month" to month), today)
    }

    /** Every `FUTURE` month of the company that has started (the nightly pass); how many it opened. */
    fun openStarted(): Int = open("", emptyMap(), BusinessDate.today(clock))

    private fun open(
        condition: String,
        params: Map<String, Any>,
        today: LocalDate,
    ): Int {
        val opened =
            jdbc
                .sql(
                    "UPDATE accounting_period SET status = 'OPEN', updated_at = :now, updated_by = NULL, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND status = 'FUTURE' AND starts_on <= :today $condition " +
                        "RETURNING id, year, month",
                ).param("now", clock.instant().toSqlTimestamp())
                .param("tenant", TenantContext.require())
                .param("today", today)
                .params(params)
                .query { rs, _ -> Triple(rs.getObject("id", UUID::class.java), rs.getInt("year"), rs.getInt("month")) }
                .list()
                .sortedWith(compareBy({ it.second }, { it.third }))
        opened.forEach { (id, y, m) ->
            audit.write(
                AuditEvent(
                    actor = AuditActor.System,
                    action = "period.open",
                    entityType = "accounting_period",
                    entityId = id,
                    before = mapOf("status" to "FUTURE"),
                    after = mapOf("status" to "OPEN", "year" to y, "month" to m),
                    severity = AuditSeverity.CRITICAL,
                ),
            )
        }
        return opened.size
    }
}

/**
 * The nightly opening (UseCase-PER.md, "The nightly opening"; the 13 list's Decision 4): at 00:30 America/Guatemala, for every
 * company with users, in its own transaction, the `FUTURE` months that have started open ([PeriodOpener.openStarted]). One pass at a
 * time across instances, as `BalanceCheck`: a session-level advisory lock on its own connection ([LOCK_KEY]). Idempotent: a second
 * run, or a posting that opened the month first, finds nothing. Slice 13b adds the forced close to the same pass.
 */
@Component
internal class PeriodOpening(
    private val dataSource: DataSource,
    private val tenants: TenantDirectory,
    private val tenantTransaction: TenantTransaction,
    private val opener: PeriodOpener,
) {
    private val log = LoggerFactory.getLogger(PeriodOpening::class.java)

    @Scheduled(cron = "0 30 0 * * *", zone = "America/Guatemala")
    fun nightly() {
        val opened = run()
        when {
            opened == null -> log.info("Period opening skipped: another instance is running it")
            opened.isEmpty() -> log.debug("Period opening: no month to open")
            else -> log.info("Period opening: months opened by company {}", opened)
        }
    }

    /**
     * Every company `TenantDirectory.tenantsWithUsers()` lists, each in its own transaction; the months opened by company (those that
     * opened any), or null when another instance holds the pass's lock. A company that fails is logged and the others still run.
     */
    fun run(): Map<UUID, Int>? {
        dataSource.connection.use { lock ->
            val acquired =
                lock.prepareStatement("SELECT pg_try_advisory_lock(?)").use { statement ->
                    statement.setLong(1, LOCK_KEY)
                    statement.executeQuery().use { it.next() && it.getBoolean(1) }
                }
            if (!acquired) return null
            try {
                val opened = mutableMapOf<UUID, Int>()
                for (tenant in tenants.tenantsWithUsers()) {
                    try {
                        val count = tenantTransaction.execute(tenant) { opener.openStarted() }
                        if (count > 0) opened[tenant] = count
                    } catch (e: RuntimeException) {
                        log.error("Period opening: the months of tenant {} could not be opened", tenant, e)
                    }
                }
                return opened
            } finally {
                lock.prepareStatement("SELECT pg_advisory_unlock(?)").use { statement ->
                    statement.setLong(1, LOCK_KEY)
                    statement.execute()
                }
            }
        }
    }

    internal companion object {
        /** The pass's advisory lock: Housekeeping's is `0x4242_0001`, the balance check's `0x4242_0002`. */
        const val LOCK_KEY = 0x4242_0003L
    }
}
