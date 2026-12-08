package com.bbacore.ledger.per

import com.bbacore.auth.api.TenantDirectory
import com.bbacore.auth.api.UserGrants
import com.bbacore.platform.api.email.EmailMessage
import com.bbacore.platform.api.email.OutgoingEmail
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.platform.api.time.BusinessDate
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.UUID

/** The two warnings of BR-PER-010, as `period_close_warning.kind` stores them. */
internal enum class CloseWarning(
    val template: String,
) {
    /** The 20th of the month. */
    DAY_20("ledger/period-close-due"),

    /** The month's last day. */
    LAST_DAY("ledger/period-close-last-day"),
}

/**
 * BR-PER-010 (UC-PER-003 A4, slice 13b): on the 20th and on the last day of a month (America/Guatemala), while the previous month is
 * still `OPEN` (UC-REP-004's `PERIOD_CLOSE_DUE` condition), every active holder of `period.close` gets an email naming the company,
 * the month and the day the system will close it (UC-PER-003 A3). Sent once per company, month and day: the row of
 * `period_close_warning` is inserted with `ON CONFLICT DO NOTHING` in the transaction that queues the emails, so a second pass, a
 * second instance or a restart queues nothing more. On any other day nothing is sent, and a day missed is not sent later.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class PeriodWarner(
    private val jdbc: JdbcClient,
    private val clock: Clock,
    private val grants: UserGrants,
    private val outgoing: OutgoingEmail,
    private val forcedClose: PeriodForcedClose,
) {
    /** The warning due today for the bound company, queued once; which one, or null when none was due or it was already sent. */
    fun warn(): CloseWarning? {
        val today = BusinessDate.today(clock)
        val kind =
            when (today.dayOfMonth) {
                today.lengthOfMonth() -> CloseWarning.LAST_DAY
                WARNING_DAY -> CloseWarning.DAY_20
                else -> return null
            }
        val previous = YearMonth.from(today).minusMonths(1)
        val tenant = TenantContext.require()
        val (period, reopenUntil) =
            jdbc
                .sql(
                    "SELECT id, reopen_until FROM accounting_period WHERE tenant_id = :tenant AND year = :year AND month = :month " +
                        "AND status = 'OPEN'",
                ).param("tenant", tenant)
                .param("year", previous.year)
                .param("month", previous.monthValue)
                .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.instantOrNull("reopen_until") }
                .optional()
                .orElse(null) ?: return null
        val holders = grants.holders(PerPermissions.PERIOD_CLOSE)
        val inserted =
            jdbc
                .sql(
                    "INSERT INTO period_close_warning (tenant_id, period_id, kind, sent_on, recipients) " +
                        "VALUES (:tenant, :period, :kind, :today, :recipients) ON CONFLICT DO NOTHING",
                ).param("tenant", tenant)
                .param("period", period)
                .param("kind", kind.name)
                .param("today", today)
                .param("recipients", holders.size)
                .update()
        if (inserted == 0) return null
        val company =
            jdbc
                .sql("SELECT name FROM tenant WHERE id = :tenant")
                .param("tenant", tenant)
                .query(String::class.java)
                .single()
        val month = "${previous.month.getDisplayName(TextStyle.FULL_STANDALONE, SPANISH)} de ${previous.year}"
        // A month open by a reopening closes at its limit (BR-PER-009), the first pass from that day on.
        val closeOn = (reopenUntil?.atZone(BusinessDate.ZONE)?.toLocalDate() ?: forcedClose.closesOn(previous)).format(DAY)
        holders.forEach {
            outgoing.queue(
                EmailMessage(
                    recipient = it.email,
                    template = kind.template,
                    values = mapOf("name" to it.name, "company" to company, "month" to month, "closeOn" to closeOn),
                    tenantId = tenant,
                ),
            )
        }
        return kind
    }

    private companion object {
        const val WARNING_DAY = 20
        val SPANISH: Locale = Locale.forLanguageTag("es-GT")
        val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    }
}

/**
 * The warnings' schedule (UC-PER-003 A4): at 08:00 America/Guatemala for every company with users, each in its own transaction; also
 * once at start-up when it is 08:00 or later (a morning the application was down). Off with `bba.periods.jobs.enabled: false`.
 * Two passes at once are harmless: the warning's row decides which one queues the emails.
 */
@Component
internal class PeriodWarnings(
    private val tenants: TenantDirectory,
    private val tenantTransaction: TenantTransaction,
    private val warner: PeriodWarner,
    private val clock: Clock,
    @param:Value("\${bba.periods.jobs.enabled:true}") private val enabled: Boolean,
) {
    private val log = LoggerFactory.getLogger(PeriodWarnings::class.java)

    @Scheduled(cron = "0 0 8 * * *", zone = "America/Guatemala")
    fun morning() {
        if (enabled) safely("morning")
    }

    /** A morning the application was down: once ready at 08:00 or later. A failure is logged and never stops the start. */
    @EventListener(ApplicationReadyEvent::class)
    fun atStartUp() {
        if (enabled &&
            !clock
                .instant()
                .atZone(BusinessDate.ZONE)
                .toLocalTime()
                .isBefore(SEND_AT)
        ) {
            safely("start-up")
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private fun safely(trigger: String) {
        try {
            run()
        } catch (e: Exception) {
            log.error("Period warnings ({}) failed", trigger, e)
        }
    }

    /** Every company's warning due today; the companies warned with the warning each got. A company that fails is logged. */
    fun run(): Map<UUID, CloseWarning> {
        val warned = mutableMapOf<UUID, CloseWarning>()
        for (tenant in tenants.tenantsWithUsers()) {
            try {
                runFor(tenant)?.let { warned[tenant] = it }
            } catch (e: RuntimeException) {
                log.error("Period warnings: tenant {} could not be warned", tenant, e)
            }
        }
        if (warned.isNotEmpty()) log.info("Period warnings sent: {}", warned)
        return warned
    }

    /** [tenant]'s warning due today, in its own transaction. */
    fun runFor(tenant: UUID): CloseWarning? = tenantTransaction.execute(tenant) { warner.warn() }

    private companion object {
        val SEND_AT: LocalTime = LocalTime.of(8, 0)
    }
}
