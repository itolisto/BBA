package com.bbacore.ledger.jrn

import com.bbacore.auth.api.TenantDirectory
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.CheckSeverity
import com.bbacore.ledger.api.CloseCheck
import com.bbacore.ledger.api.PeriodCloseChecks
import com.bbacore.ledger.api.PeriodRef
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.tenant.TenantTransaction
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID
import javax.sql.DataSource

/** The result of one run of the check for one company (`balance_check_run.status`). */
internal enum class BalanceCheckStatus { OK, DIFFERENCES, FAILED }

/** One run of the check for one company, as stored in `balance_check_run`; both figures null when it [BalanceCheckStatus.FAILED]. */
internal data class BalanceCheckRun(
    val id: UUID,
    val tenant: UUID,
    val ranAt: Instant,
    val status: BalanceCheckStatus,
    val rowsChecked: Long?,
    val differences: Int?,
)

/**
 * One pass of the check over the companies, or that it did not run because another instance held the lock ([ran] false). [runs] are
 * the stored runs; [dropped] the companies whose run could not even be stored as `FAILED`.
 */
internal data class BalanceCheckSummary(
    val ran: Boolean,
    val runs: List<BalanceCheckRun> = emptyList(),
    val dropped: List<UUID> = emptyList(),
) {
    private fun of(status: BalanceCheckStatus) = runs.filter { it.status == status }

    /** True only when the pass ran and every company it listed returned `OK`: nothing failed, nothing was dropped. */
    val allMatch: Boolean get() = ran && dropped.isEmpty() && runs.all { it.status == BalanceCheckStatus.OK }

    /** The line the job logs: the companies counted by result, with the tenants that differ (and by how many) or failed. */
    fun line(): String =
        if (allMatch) {
            "Balance check: every stored balance matches its lines (${runs.size} companies OK)"
        } else {
            "Balance check: ${of(BalanceCheckStatus.OK).size} OK, " +
                "${of(BalanceCheckStatus.DIFFERENCES).size} with differences ${of(BalanceCheckStatus.DIFFERENCES).associate {
                    it.tenant to it.differences
                }}, " +
                "${of(BalanceCheckStatus.FAILED).size} failed ${of(BalanceCheckStatus.FAILED).map { it.tenant }}, " +
                "${dropped.size} not stored $dropped"
        }
}

/**
 * The weekly reconciliation of the stored balances (db/COUNTERS.md, C-001 and C-002): for every company, the balance rows that differ
 * from the sum of their lines. It reports and never repairs: a difference means a write path skipped the trigger, which is a defect to
 * find. Since slice 11a-2 each company's run is stored in `balance_check_run` (UseCase-JRN.md, "The weekly balance check"), which the
 * control centre shows (UC-REP-006, BR-REP-010). One pass at a time across instances, as `Housekeeping`: a PostgreSQL advisory lock
 * held on its own connection for the whole pass, so two instances never both write a company's run of the same week (a second one
 * that starts after the first has finished still runs; the schedule is once a week).
 */
@Component
internal class BalanceCheck(
    private val jdbc: JdbcClient,
    private val dataSource: DataSource,
    private val tenants: TenantDirectory,
    private val tenantTransaction: TenantTransaction,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(BalanceCheck::class.java)

    @Scheduled(cron = "0 47 3 * * SUN", zone = "America/Guatemala")
    fun weekly() {
        val summary = run()
        when {
            !summary.ran -> log.info("Balance check skipped: another instance is running it")
            summary.allMatch -> log.info(summary.line())
            else -> log.error(summary.line())
        }
    }

    /**
     * Every company `TenantDirectory.tenantsWithUsers()` lists, one after the other, each run stored ([runFor]), under the pass's
     * advisory lock ([LOCK_KEY]); `ran` false, and nothing written, when another instance holds it. A company whose run could not even
     * be stored as `FAILED` is logged and counted in `dropped`; the others still run.
     */
    fun run(): BalanceCheckSummary {
        // A session-level advisory lock on its own connection, held for the whole pass and released at the end (as Housekeeping).
        dataSource.connection.use { lock ->
            val acquired =
                lock.prepareStatement("SELECT pg_try_advisory_lock(?)").use { statement ->
                    statement.setLong(1, LOCK_KEY)
                    statement.executeQuery().use { it.next() && it.getBoolean(1) }
                }
            if (!acquired) return BalanceCheckSummary(ran = false)
            try {
                return pass()
            } finally {
                lock.prepareStatement("SELECT pg_advisory_unlock(?)").use { statement ->
                    statement.setLong(1, LOCK_KEY)
                    statement.execute()
                }
            }
        }
    }

    private fun pass(): BalanceCheckSummary {
        val runs = mutableListOf<BalanceCheckRun>()
        val dropped = mutableListOf<UUID>()
        for (tenant in tenants.tenantsWithUsers()) {
            try {
                runs += runFor(tenant)
            } catch (e: RuntimeException) {
                log.error("Balance check: the run of tenant {} could not be stored", tenant, e)
                dropped += tenant
            }
        }
        return BalanceCheckSummary(ran = true, runs = runs, dropped = dropped)
    }

    /**
     * The check of one company, stored. In that company's own transaction: its `account_period_balance` rows and the rows
     * `account_period_balance_drift()` returns, counted by one statement (one snapshot), and the run inserted. When that transaction
     * fails (a statement time-out, an error), a second transaction of the same company inserts a `FAILED` run with the same `ran_at`,
     * the instant the check started by the application's clock. Throws only when that second insert fails too.
     */
    fun runFor(tenant: UUID): BalanceCheckRun {
        val ranAt = clock.instant()
        return try {
            tenantTransaction.execute(tenant) {
                val (rows, differences) =
                    jdbc
                        .sql(
                            "SELECT (SELECT count(*) FROM account_period_balance WHERE tenant_id = :tenant) AS rows_checked, " +
                                "(SELECT count(*) FROM account_period_balance_drift()) AS differences",
                        ).param("tenant", tenant)
                        .query { rs, _ -> rs.getLong("rows_checked") to rs.getLong("differences") }
                        .single()
                val status = if (differences == 0L) BalanceCheckStatus.OK else BalanceCheckStatus.DIFFERENCES
                insert(BalanceCheckRun(UuidV7.generate(ranAt), tenant, ranAt, status, rows, Math.toIntExact(differences)))
            }
        } catch (e: RuntimeException) {
            log.error("Balance check: the check of tenant {} failed", tenant, e)
            tenantTransaction.execute(tenant) {
                insert(BalanceCheckRun(UuidV7.generate(ranAt), tenant, ranAt, BalanceCheckStatus.FAILED, null, null))
            }
        }
    }

    private fun insert(run: BalanceCheckRun): BalanceCheckRun {
        jdbc
            .sql(
                "INSERT INTO balance_check_run (id, tenant_id, ran_at, status, rows_checked, differences) " +
                    "VALUES (:id, :tenant, :ranAt, :status, :rows, :differences)",
            ).param("id", run.id)
            .param("tenant", run.tenant)
            .param("ranAt", run.ranAt.toSqlTimestamp())
            .param("status", run.status.name)
            .param("rows", run.rowsChecked)
            .param("differences", run.differences)
            .update()
        return run
    }

    internal companion object {
        /** The advisory lock of the weekly check's pass; any 64-bit constant no other code uses (Housekeeping's is `0x4242_0001`). */
        const val LOCK_KEY = 0x4242_0002L
    }
}

/**
 * BR-PER-008 check 4, `JRN_BALANCE_DIFFERENCES` (slice 13a): the differences of the company's last completed run (`OK` or
 * `DIFFERENCES`) of the weekly check; 0 when none ever completed. A `FAILED` run leaves the last completed one in force (BR-REP-010).
 * A difference blocks every month until a later run finds none: it says a stored balance no longer matches its lines, and which
 * month it touches is what the person must find (UseCase-PER.md, "The close checks"). The run is written by the job, never under a
 * period lock, so it is read as committed with `lock` too; through `balance_check_run_latest_idx`.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class BalanceCheckPeriodChecks(
    private val jdbc: JdbcClient,
) : PeriodCloseChecks {
    override fun checks(
        period: PeriodRef,
        lock: Boolean,
    ): List<CloseCheck> {
        val differences =
            jdbc
                .sql(
                    "SELECT differences FROM balance_check_run WHERE tenant_id = :tenant AND status <> 'FAILED' " +
                        "ORDER BY ran_at DESC, id DESC LIMIT 1",
                ).param("tenant", TenantContext.require())
                .query(Long::class.java)
                .optional()
                .orElse(0L)
        return listOf(CloseCheck("JRN_BALANCE_DIFFERENCES", CheckSeverity.BLOCKING, differences, "BALANCE_CHECK", REPORT_READ))
    }

    private companion object {
        /** Declared by `reporting` (the weekly check's figures are the control centre's, UC-REP-006). */
        const val REPORT_READ = "report.read"
    }
}
