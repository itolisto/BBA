package com.bbacore.ledger.fx

import com.bbacore.auth.api.TenantDirectory
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.platform.api.time.BusinessDate
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.Clock
import java.util.UUID
import javax.sql.DataSource

/** What one run did: the rate it fetched (null when none could be had or it was refused) and the companies that stored it. */
internal data class BanguatPass(
    val rate: BanguatRate?,
    val stored: List<UUID>,
)

/**
 * UC-INT-010 A2 (slice 16e, BR-INT-015, ADR-0027): the day's reference rate of the US dollar fetched from Banguat and stored as
 * `BANGUAT` for every company. One platform-level pass, one outbound call: the rate is the same for every company, so it is fetched
 * once per run and written per company in the company's own transaction, skipping a company that already holds a live rate of that
 * date (a typed `MANUAL` one stays). The system is the author (audited as the system actor, `created_by` null), so any person may void
 * a fetched rate (BR-INT-014). Runs at 07:00 and 15:00 America/Guatemala (Banguat publishes in the morning; the second run covers a
 * morning it did not answer) and once at start-up. A fetch that fails writes nothing and the next run tries again. Off unless
 * `bba.fx.banguat.enabled` is true (the local and e2e stacks keep it off); without the client bean nothing is fetched.
 */
@Component
internal class BanguatRateJob(
    private val dataSource: DataSource,
    private val rates: ObjectProvider<BanguatRates>,
    private val tenants: TenantDirectory,
    private val tenantTransaction: TenantTransaction,
    private val service: ExchangeRateService,
    private val clock: Clock,
    @param:Value("\${bba.fx.banguat.enabled:false}") private val enabled: Boolean,
) {
    private val log = LoggerFactory.getLogger(BanguatRateJob::class.java)

    @Scheduled(cron = "0 0 7,15 * * *", zone = "America/Guatemala")
    fun scheduled() {
        if (enabled) pass("scheduled")
    }

    /** A morning the application was down: once ready, the day's rate. A failure is logged and never stops the start. */
    @EventListener(ApplicationReadyEvent::class)
    fun atStartUp() {
        if (enabled) pass("start-up")
    }

    @Suppress("TooGenericExceptionCaught")
    private fun pass(trigger: String) {
        try {
            val result = run()
            when {
                result == null -> log.info("Banguat rate ({}) skipped: another instance is running it", trigger)
                result.rate == null -> log.info("Banguat rate ({}): no usable rate this time", trigger)
                else -> log.info("Banguat rate ({}): {} stored in {} companies", trigger, result.rate, result.stored.size)
            }
        } catch (e: Exception) {
            log.error("Banguat rate ({}) failed", trigger, e)
        }
    }

    /** One run over every company with users; null when another instance holds the pass's lock. A company that fails is logged. */
    fun run(): BanguatPass? {
        dataSource.connection.use { lock ->
            val acquired =
                lock.prepareStatement("SELECT pg_try_advisory_lock(?)").use { statement ->
                    statement.setLong(1, LOCK_KEY)
                    statement.executeQuery().use { it.next() && it.getBoolean(1) }
                }
            if (!acquired) return null
            try {
                val client = rates.ifAvailable ?: return BanguatPass(null, emptyList())
                val fetched = client.today()?.takeIf(::acceptable) ?: return BanguatPass(null, emptyList())
                val stored = mutableListOf<UUID>()
                for (tenant in tenants.tenantsWithUsers()) {
                    try {
                        if (tenantTransaction.execute(tenant) { service.recordFetched(fetched) }) stored += tenant
                    } catch (e: RuntimeException) {
                        log.error("Banguat rate: tenant {} could not store it", tenant, e)
                    }
                }
                return BanguatPass(fetched, stored)
            } finally {
                lock.prepareStatement("SELECT pg_advisory_unlock(?)").use { statement ->
                    statement.setLong(1, LOCK_KEY)
                    statement.execute()
                }
            }
        }
    }

    /**
     * BR-INT-015: a reply is stored only when it reads as a rate: above 0 and below 1 000 with at most 6 places (the table's own
     * limits), dated today in Guatemala or up to 7 days before it (what a document may use), never later.
     */
    private fun acceptable(fetched: BanguatRate): Boolean {
        val today = BusinessDate.today(clock)
        return fetched.rate > BigDecimal.ZERO &&
            fetched.rate < MAX_RATE &&
            fetched.rate.stripTrailingZeros().scale() <= ExchangeRateService.SCALE &&
            !fetched.date.isAfter(today) &&
            !fetched.date.isBefore(today.minusDays(WINDOW_DAYS))
    }

    internal companion object {
        /** The pass's advisory lock; the others are 0x4242_0001..0003. */
        const val LOCK_KEY = 0x4242_0E16L
        private val MAX_RATE = BigDecimal(1000)
        private const val WINDOW_DAYS = 7L
    }
}
