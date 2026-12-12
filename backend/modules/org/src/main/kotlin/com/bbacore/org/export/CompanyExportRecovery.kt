package com.bbacore.org.export

import com.bbacore.auth.api.TenantDirectory
import com.bbacore.platform.api.jobs.Jobs
import com.bbacore.platform.api.tenant.TenantTransaction
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * ADR-0026: re-runs the jobs a crash left (a `QUEUED` job nobody took, a `RUNNING` one whose lease ran out) and expires the exports
 * past their seven days (BR-ORG-005), for every company, at start-up and every five minutes (the scheduler's thread only hands the jobs to the workers). Off with `bba.jobs.recovery.enabled: false`
 * (the tests', which call [runFor] on their own company). A company that fails is logged and the pass goes on.
 */
@Component
internal class CompanyExportRecovery(
    private val tenants: TenantDirectory,
    private val jobs: Jobs,
    private val exports: CompanyExportService,
    private val tenantTransaction: TenantTransaction,
    @param:Value("\${bba.jobs.recovery.enabled:true}") private val enabled: Boolean,
) {
    private val log = LoggerFactory.getLogger(CompanyExportRecovery::class.java)

    @EventListener(ApplicationReadyEvent::class)
    fun atStartUp() {
        // A failure is logged and never stops the start (as the period passes do).
        if (enabled) runCatching { run() }.onFailure { log.error("Job recovery at start-up failed", it) }
    }

    @Scheduled(fixedDelayString = "\${bba.jobs.recovery.interval:PT5M}", initialDelayString = "\${bba.jobs.recovery.interval:PT5M}")
    fun every() {
        if (enabled) runCatching { run() }.onFailure { log.error("Job recovery failed", it) }
    }

    private fun run() {
        for (tenant in tenants.tenantsWithUsers()) {
            try {
                jobs.runPendingAsync(tenant)
                tenantTransaction.execute(tenant) { exports.expireDue() }
            } catch (failure: RuntimeException) {
                log.error("Job recovery: company {} could not be swept", tenant, failure)
            }
        }
    }

    /** One company's pass in the calling thread, for the tests: the jobs left run here, then the expiry. */
    fun runFor(tenant: java.util.UUID) {
        jobs.runPending(tenant)
        tenantTransaction.execute(tenant) { exports.expireDue() }
    }
}
