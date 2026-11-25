package com.bbacore.sales.sal

import com.bbacore.auth.api.TenantDirectory
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.api.FelOutboxJob
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** What one run of the worker did. */
internal data class SaleFelRun(
    val attempted: Int,
    val purged: Int,
)

/**
 * The certification worker (ADR-0018). It reaches every company as the nightly purge does (`auth.api.TenantDirectory`, then one
 * tenant-bound transaction per company), claims each company's due rows (at most [BATCH], oldest first, skipping those another
 * holds) and attempts each one with the backoff of [SaleFelOutbox]; a row is never given up, and one older than 24 h raises an ops
 * alert. Once a day it purges the rows done 90 days ago, in each company's transaction (`auth`'s purge cannot reach a `sales`
 * table). Several instances may run it: the claim decides. With no certifier configured it does nothing.
 */
@Component
internal class SaleFelWorker(
    private val fel: SaleFel,
    private val recorder: SaleFelRecorder,
    private val tenants: TenantDirectory,
    private val tenantTransaction: TenantTransaction,
    private val clock: Clock,
) : FelOutboxJob {
    private val log = LoggerFactory.getLogger(SaleFelWorker::class.java)

    @Volatile
    private var purgedOn: LocalDate? = null

    fun run(): SaleFelRun {
        if (!fel.configured()) return SaleFelRun(0, 0)
        var attempted = 0
        for (tenant in tenants.tenantsWithUsers()) {
            attempted += runFor(tenant)
        }
        val today = BusinessDate.today(clock)
        val purged = if (purgedOn != today) purge().also { purgedOn = today } else 0
        return SaleFelRun(attempted, purged)
    }

    /** One company's due rows; each failure stays on its row. */
    override fun runFor(tenant: UUID): Int {
        val claims = tenantTransaction.execute(tenant) { recorder.claimDue(BATCH) }
        claims.forEach { claim ->
            try {
                fel.process(tenant, claim)
            } catch (failure: RuntimeException) {
                log.error("FEL worker: sale {} failed ({})", claim.saleId, failure.javaClass.simpleName)
            }
        }
        return claims.size
    }

    /** The rows done 90 days ago, in every company. */
    override fun purge(): Int = tenants.tenantsWithUsers().sumOf { tenant -> tenantTransaction.execute(tenant) { recorder.purge() } }

    private companion object {
        const val BATCH = 50
    }
}

/** Runs the worker every minute (`bba.fel.worker.*`). Off in tests, which call [SaleFelWorker.run] themselves. */
@Component
@ConditionalOnProperty(prefix = "bba.fel.worker", name = ["enabled"], havingValue = "true", matchIfMissing = true)
internal class SaleFelWorkerSchedule(
    private val worker: SaleFelWorker,
) {
    @Scheduled(fixedDelayString = "\${bba.fel.worker.interval:PT1M}", initialDelayString = "\${bba.fel.worker.interval:PT1M}")
    fun run() {
        worker.run()
    }
}
