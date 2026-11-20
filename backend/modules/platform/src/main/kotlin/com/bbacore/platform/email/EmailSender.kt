package com.bbacore.platform.email

import com.bbacore.platform.api.persistence.toSqlTimestamp
import jakarta.mail.internet.InternetAddress
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.MimeMessageHelper
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** One claimed message, with its text (ADR-0014). */
internal data class ClaimedEmail(
    val id: UUID,
    val recipient: String,
    val subject: String,
    val text: String,
    val html: String?,
    val attempts: Int,
)

/** How a message leaves: SMTP in every environment (SES in production, the local catcher in development), a double in tests. */
internal fun interface MailTransport {
    fun send(email: ClaimedEmail)
}

/** SMTP through Spring's mail sender (`spring.mail.*`). */
@Component
internal class SmtpMailTransport(
    private val mailSender: ObjectProvider<JavaMailSender>,
    private val properties: MailProperties,
) : MailTransport {
    override fun send(email: ClaimedEmail) {
        val sender = mailSender.getIfAvailable() ?: error("no mail server configured (spring.mail.host)")
        val message = sender.createMimeMessage()
        MimeMessageHelper(message, email.html != null, Charsets.UTF_8.name()).apply {
            setFrom(InternetAddress(properties.from, true))
            setTo(InternetAddress(email.recipient, true))
            setSubject(email.subject)
            if (email.html != null) setText(email.text, email.html) else setText(email.text)
        }
        sender.send(message)
    }
}

/**
 * Delivers what the outbox holds (ADR-0014). Each run claims a batch (the claim commits at once, so no transaction is open
 * while a mail server answers), sends each message, and marks it sent, or due again later with a growing wait, or failed
 * after [MAX_ATTEMPTS]. Several instances may run it at once: the claim skips what another holds.
 */
@Component
internal class EmailSender(
    private val jdbc: JdbcClient,
    private val properties: MailProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(EmailSender::class.java)

    /**
     * Sends what is due through [transport]; returns how many were sent. A message whose claim runs out before its turn is
     * left alone: another sender may already hold it, and it is due again then.
     */
    fun sendDue(transport: MailTransport): Int {
        val claimedAt = clock.instant()
        val deadline = claimedAt.plus(properties.sender.lease).minus(LEASE_MARGIN)
        var sent = 0
        for (email in claim(claimedAt)) {
            if (clock.instant().isAfter(deadline)) break
            try {
                transport.send(email)
            } catch (failure: Exception) {
                markSafely(email) { failed(email, failure) }
                continue
            }
            markSafely(email) {
                if (markSent(email)) {
                    sent++
                } else {
                    log.warn("email {} was sent after its claim was lost; another sender may send it again", email.id)
                }
            }
        }
        return sent
    }

    private fun claim(now: Instant): List<ClaimedEmail> =
        jdbc
            .sql(
                "SELECT id, recipient, subject, body_text, body_html, attempts " +
                    "FROM outgoing_email_claim(:now, :limit, make_interval(secs => :leaseSeconds), :maxAttempts)",
            ).param("now", now.toSqlTimestamp())
            .param("limit", properties.sender.batch)
            .param("leaseSeconds", properties.sender.lease.seconds)
            .param("maxAttempts", MAX_ATTEMPTS)
            .query { row, _ ->
                ClaimedEmail(
                    id = row.getObject("id", UUID::class.java),
                    recipient = row.getString("recipient"),
                    subject = row.getString("subject"),
                    text = row.getString("body_text"),
                    html = row.getString("body_html"),
                    attempts = row.getInt("attempts"),
                )
            }.list()

    /** A database failure while marking one message must not stop the others; that message is due again after its claim. */
    private fun markSafely(
        email: ClaimedEmail,
        mark: () -> Unit,
    ) {
        try {
            mark()
        } catch (failure: RuntimeException) {
            log.error("email {}: its outcome could not be recorded ({})", email.id, failure.javaClass.simpleName)
        }
    }

    private fun markSent(email: ClaimedEmail): Boolean =
        jdbc
            .sql("SELECT outgoing_email_mark_sent(:id, :attempts, :now)")
            .param("id", email.id)
            .param("attempts", email.attempts)
            .param("now", clock.instant().toSqlTimestamp())
            .query(Boolean::class.java)
            .single()

    private fun failed(
        email: ClaimedEmail,
        failure: Exception,
    ) {
        val now = clock.instant()
        // The recipient is not logged: an address is personal data, and the id finds the row.
        val next = if (email.attempts >= MAX_ATTEMPTS) null else now.plus(backoff(email.attempts))
        log.warn("email {} not sent (attempt {}): {}", email.id, email.attempts, failure.javaClass.simpleName)
        if (next == null) log.error("email {} given up after {} attempts", email.id, email.attempts)
        jdbc
            .sql("SELECT outgoing_email_mark_failed(:id, :attempts, :now, :next)")
            .param("id", email.id)
            .param("attempts", email.attempts)
            .param("now", now.toSqlTimestamp())
            .param("next", next?.toSqlTimestamp())
            .query(Boolean::class.java)
            .single()
    }

    internal companion object {
        /** About two hours of retries in all: 1, 2, 4, 8, 16, 32 and 60 minutes. */
        const val MAX_ATTEMPTS = 8

        /** A claim is not used in its last minute: a send that starts then could outlive it. */
        val LEASE_MARGIN: Duration = Duration.ofMinutes(1)

        fun backoff(attempts: Int): Duration = Duration.ofMinutes(minOf(1L shl (attempts - 1).coerceIn(0, 6), 60L))
    }
}

/** Runs the sender every few seconds (`bba.mail.sender.*`). Off in tests, which call [EmailSender.sendDue] themselves. */
@Component
@ConditionalOnProperty(prefix = "bba.mail.sender", name = ["enabled"], havingValue = "true", matchIfMissing = true)
internal class EmailSenderSchedule(
    private val sender: EmailSender,
    private val transport: SmtpMailTransport,
    properties: MailProperties,
    mailSender: ObjectProvider<JavaMailSender>,
) {
    init {
        // Fail at start rather than queue mail nobody will send (the setting has no default, like bba.http.trusted-proxies).
        check(properties.from.isNotBlank()) { "bba.mail.from is required while bba.mail.sender.enabled is true" }
        check(properties.webBaseUrl.isNotBlank()) { "bba.mail.web-base-url is required while bba.mail.sender.enabled is true" }
        checkNotNull(mailSender.getIfAvailable()) { "spring.mail.host is required while bba.mail.sender.enabled is true" }
    }

    @Scheduled(fixedDelayString = "\${bba.mail.sender.interval:PT5S}", initialDelayString = "\${bba.mail.sender.interval:PT5S}")
    fun run() {
        sender.sendDue(transport)
    }
}

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MailProperties::class)
internal class MailConfiguration
