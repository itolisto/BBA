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
 * tenant-bound transaction per company) and attempts each company's due rows with the backoff of [SaleFelOutbox]: up to [BATCH]
 * per run, oldest first, skipping those another holds, each claimed on its own right before its attempt so its claim is fresh when
 * the certifier is called (security review 2026-11-25, M1; [SaleFel] fences each call on that claim too). A failure in one company
 * leaves the others to run; a row is never given up, and one older than 24 h raises an ops alert. Once a day it purges the rows
 * done 90 days ago, in each company's transaction (`auth`'s purge cannot reach a `sales` table). Several instances may run it: the claim decides. With no certifier configured it does nothing.
 */
@Component
internal class SaleFelWorker(
    private val fel: SaleFel,
    private val recorder: SaleFelRecorder,
    private val noteFel: SaleNoteFel,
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

    /**
     * One company's due rows, one claim at a time; each failure stays on its row. A row is attempted at most once a run (one whose
     * attempt was skipped by the fence, its claim run out, is due again at once). A claim that fails ends this company's run.
     */
    override fun runFor(tenant: UUID): Int {
        val seen = mutableListOf<UUID>()
        try {
            while (seen.size < BATCH) {
                val claim = tenantTransaction.execute(tenant) { recorder.claimNext(seen) } ?: break
                seen += claim.id
                try {
                    fel.process(tenant, claim)
                } catch (failure: RuntimeException) {
                    log.error("FEL worker: sale {} failed ({})", claim.saleId, failure.javaClass.simpleName)
                }
            }
        } catch (failure: RuntimeException) {
            log.error("FEL worker: company {}'s rows could not be claimed ({})", tenant, failure.javaClass.simpleName)
        }
        // Slice 15d: the fiscal notes waiting for the certifier (each note is its own queue).
        val notes =
            try {
                noteFel.runDue(tenant)
            } catch (failure: RuntimeException) {
                log.error("FEL worker: company {}'s notes could not be attempted ({})", tenant, failure.javaClass.simpleName)
                0
            }
        return seen.size + notes
    }

    /** The rows done 90 days ago, in every company. */
    override fun purge(): Int =
        tenants.tenantsWithUsers().sumOf { tenant ->
            try {
                tenantTransaction.execute(tenant) { recorder.purge() }
            } catch (failure: RuntimeException) {
                log.error("FEL worker: company {}'s done rows could not be purged ({})", tenant, failure.javaClass.simpleName)
                0
            }
        }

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
