package com.bbacore.ledger.jrn

import com.bbacore.auth.api.TenantDirectory
import com.bbacore.platform.api.tenant.TenantTransaction
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * The weekly reconciliation of the stored balances (db/COUNTERS.md, C-001): for every tenant, the balance rows that differ from the
 * sum of their lines. It reports and never repairs: a difference means a write path skipped the trigger, which is a defect to find.
 */
@Component
internal class BalanceCheck(
    private val jdbc: JdbcClient,
    private val tenants: TenantDirectory,
    private val tenantTransaction: TenantTransaction,
) {
    private val log = LoggerFactory.getLogger(BalanceCheck::class.java)

    @Scheduled(cron = "0 47 3 * * SUN", zone = "America/Guatemala")
    fun weekly() {
        val drift = run()
        if (drift.isEmpty()) {
            log.info(
                "Balance check: every stored balance matches its lines",
            )
        } else {
            log.error("Balance check: stored balances differ from their lines in {}", drift)
        }
    }

    /** The number of differing rows by tenant; empty when all is well. */
    fun run(): Map<UUID, Int> =
        tenants
            .tenantsWithUsers()
            .associateWith { tenant ->
                tenantTransaction.execute(tenant) {
                    jdbc.sql("SELECT count(*) FROM account_period_balance_drift()").query(Int::class.java).single()
                }
            }.filterValues { it > 0 }
}
