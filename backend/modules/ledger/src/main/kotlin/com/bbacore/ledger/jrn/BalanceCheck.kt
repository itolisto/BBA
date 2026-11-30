package com.bbacore.ledger.jrn

import com.bbacore.auth.api.TenantDirectory
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantTransaction
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Instant
import java.util.UUID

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
 * The weekly reconciliation of the stored balances (db/COUNTERS.md, C-001 and C-002): for every company, the balance rows that differ
 * from the sum of their lines. It reports and never repairs: a difference means a write path skipped the trigger, which is a defect to
 * find. Since slice 11a-2 each company's run is stored in `balance_check_run` (UseCase-JRN.md, "The weekly balance check"), which the
 * control centre shows (UC-REP-006, BR-REP-010).
 */
@Component
internal class BalanceCheck(
    private val jdbc: JdbcClient,
    private val tenants: TenantDirectory,
    private val tenantTransaction: TenantTransaction,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(BalanceCheck::class.java)

    @Scheduled(cron = "0 47 3 * * SUN", zone = "America/Guatemala")
    fun weekly() {
        val runs = run()
        val drift = runs.filter { it.status == BalanceCheckStatus.DIFFERENCES }.associate { it.tenant to checkNotNull(it.differences) }
        if (drift.isEmpty()) {
            log.info(
                "Balance check: every stored balance matches its lines",
            )
        } else {
            log.error("Balance check: stored balances differ from their lines in {}", drift)
        }
    }

    /**
     * Every company `TenantDirectory.tenantsWithUsers()` lists, one after the other, each run stored ([runFor]). A company whose run
     * could not even be stored as `FAILED` is logged and left out of the answer; the others still run.
     */
    fun run(): List<BalanceCheckRun> =
        tenants.tenantsWithUsers().mapNotNull { tenant ->
            try {
                runFor(tenant)
            } catch (e: RuntimeException) {
                log.error("Balance check: the run of tenant {} could not be stored", tenant, e)
                null
            }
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
}
