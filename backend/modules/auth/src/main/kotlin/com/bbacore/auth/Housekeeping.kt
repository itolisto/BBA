package com.bbacore.auth

import com.bbacore.auth.api.TenantDirectory
import com.bbacore.platform.api.email.OutgoingEmail
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantTransaction
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Instant
import javax.sql.DataSource

/** What one run removed, or that it did not run because another instance was running it. */
internal data class HousekeepingReport(
    val ran: Boolean,
    val sessions: Int = 0,
    val idempotencyKeys: Int = 0,
    val signInLocks: Int = 0,
    val emails: Int = 0,
    val links: Int = 0,
    val files: Int = 0,
)

/**
 * Deletes what has outlived its use (user decision 2026-11-18): sessions with their refresh tokens 90 days after they ended,
 * stored idempotency responses after 24 hours, sign-in lock rows 1 day after their last failure or lock, sent or
 * given-up emails 30 days after they were queued (ADR-0014), invitation and reset links 30 days after they expired, and the
 * stored files no owner needs: released ones, and uploads never confirmed once they expired (ADR-0019). Nightly, in batches,
 * on one instance at a time (a PostgreSQL advisory lock held for the whole run). The cut-offs come from the injected clock.
 *
 * The deletions are housekeeping, not business changes, so they write no audit event; the run logs its counts.
 */
@Component
internal class Housekeeping(
    private val jdbc: JdbcClient,
    private val dataSource: DataSource,
    private val tenantTransaction: TenantTransaction,
    private val idempotency: Idempotency,
    private val outgoingEmail: OutgoingEmail,
    private val files: FileStorage,
    private val people: PersonDirectory,
    private val tenants: TenantDirectory,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(Housekeeping::class.java)

    @Scheduled(cron = "0 17 3 * * *", zone = "America/Guatemala")
    fun nightly() {
        val report = run()
        if (report.ran) log.info("Housekeeping removed {}", report) else log.info("Housekeeping skipped: another instance is running it")
    }

    fun run(): HousekeepingReport {
        // A session-level advisory lock on its own connection, held for the whole run and released at the end.
        dataSource.connection.use { lock ->
            val acquired =
                lock.prepareStatement("SELECT pg_try_advisory_lock(?)").use { statement ->
                    statement.setLong(1, LOCK_KEY)
                    statement.executeQuery().use { it.next() && it.getBoolean(1) }
                }
            if (!acquired) return HousekeepingReport(ran = false)
            try {
                return purge(clock.instant())
            } finally {
                lock.prepareStatement("SELECT pg_advisory_unlock(?)").use { statement ->
                    statement.setLong(1, LOCK_KEY)
                    statement.execute()
                }
            }
        }
    }

    private fun purge(now: Instant): HousekeepingReport {
        var sessions = 0
        var keys = 0
        var stored = 0
        for (tenant in tenants.tenantsWithUsers()) {
            sessions += batches { tenantTransaction.execute(tenant) { purgeSessions(now.minus(AuthPolicy.SESSION_RETENTION)) } }
            keys += batches { tenantTransaction.execute(tenant) { idempotency.purge(now.minus(Idempotency.RETENTION), BATCH) } }
            // The store is outside the database: a company whose files cannot be purged tonight does not stop the others.
            stored +=
                try {
                    batches(FILE_BATCH) { files.purge(tenant, now, FILE_BATCH) }
                } catch (failure: RuntimeException) {
                    log.warn("Housekeeping could not purge the stored files of a company: {}", failure.javaClass.simpleName)
                    0
                }
        }
        val locks =
            batches {
                jdbc
                    .sql("SELECT auth_purge_throttle(:before, :limit)")
                    .param("before", now.minus(AuthPolicy.THROTTLE_RETENTION).toSqlTimestamp())
                    .param("limit", BATCH)
                    .query(Int::class.java)
                    .single()
            }
        val emails = batches { outgoingEmail.purge(now.minus(OutgoingEmail.RETENTION), BATCH) }
        val links = batches { people.purgeLinks(now.minus(AuthPolicy.LINK_RETENTION), BATCH) }
        return HousekeepingReport(
            ran = true,
            sessions = sessions,
            idempotencyKeys = keys,
            signInLocks = locks,
            emails = emails,
            links = links,
            files = stored,
        )
    }

    private fun purgeSessions(before: Instant): Int =
        jdbc
            .sql("SELECT auth_purge_sessions(:before, :limit)")
            .param("before", before.toSqlTimestamp())
            .param("limit", BATCH)
            .query(Int::class.java)
            .single()

    /** Calls [batch] while it deletes a full batch; each call is its own short transaction. */
    private fun batches(
        size: Int = BATCH,
        batch: () -> Int,
    ): Int {
        var total = 0
        do {
            val deleted = batch()
            total += deleted
        } while (deleted == size)
        return total
    }

    internal companion object {
        const val BATCH = 1000

        /** Smaller: each file is a call to the store (made outside any transaction, ADR-0019). */
        const val FILE_BATCH = 100

        /** The advisory lock of the housekeeping run; any 64-bit constant no other code uses. */
        const val LOCK_KEY = 0x4242_0001L
    }
}
