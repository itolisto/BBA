package com.bbacore.platform.email

import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.email.EmailMessage
import com.bbacore.platform.api.email.OutgoingEmail
import com.bbacore.platform.api.email.WebLinks
import com.bbacore.platform.api.persistence.toSqlTimestamp
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.net.URI
import java.net.URLEncoder
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * `bba.mail.*` (ADR-0014). [from] and [webBaseUrl] have no default: a deployment that sends email names them, and the
 * sender does not start without them (see [EmailSender]).
 */
@ConfigurationProperties("bba.mail")
internal data class MailProperties(
    /** The `From` header, for example `BBA CORE <no-reply@example.com>`. Production: an address of the domain verified in SES. */
    val from: String = "",
    /** The web application's address, for the links in an email. */
    val webBaseUrl: String = "",
    val sender: Sender = Sender(),
) {
    data class Sender(
        /** Off in tests, which read the queue themselves; on everywhere else. */
        val enabled: Boolean = true,
        val interval: Duration = Duration.ofSeconds(5),
        val batch: Int = 10,
        /**
         * How long a claim lasts: a sender that dies leaves its messages to another after this. Keep batch × the slowest
         * send (30 s with the SMTP timeouts of application.yml) below it; the sender also stops a batch a minute early.
         */
        val lease: Duration = Duration.ofMinutes(10),
    )
}

/** Queues into `outgoing_email` through its definer function (V20261120140000). */
@Component
internal class JdbcOutgoingEmail(
    private val jdbc: JdbcClient,
    private val templates: EmailTemplates,
    private val clock: Clock,
) : OutgoingEmail {
    // MANDATORY: a message queued outside the transaction of its change would be sent even if the change rolled back.
    @Transactional(propagation = Propagation.MANDATORY)
    override fun queue(message: EmailMessage): UUID {
        val rendered = templates.render(message.template, message.values)
        val now = clock.instant()
        val id = UuidV7.generate(now)
        jdbc
            .sql(
                "SELECT outgoing_email_enqueue(:id, :tenantId, :recipient, :template, :subject, :text, :html, :now)",
            ).param("id", id)
            .param("tenantId", message.tenantId)
            .param("recipient", message.recipient)
            .param("template", message.template)
            .param("subject", rendered.subject)
            .param("text", rendered.text)
            .param("html", rendered.html)
            .param("now", now.toSqlTimestamp())
            .query { _, _ -> Unit }
            .list()
        return id
    }

    override fun purge(
        before: Instant,
        limit: Int,
    ): Int =
        jdbc
            .sql("SELECT outgoing_email_purge(:before, :limit)")
            .param("before", before.toSqlTimestamp())
            .param("limit", limit)
            .query(Int::class.java)
            .single()
}

@Component
internal class ConfiguredWebLinks(
    private val properties: MailProperties,
) : WebLinks {
    override fun withToken(
        path: String,
        token: String,
    ): String {
        val base = properties.webBaseUrl.trimEnd('/')
        check(base.isNotEmpty()) { "bba.mail.web-base-url is not set" }
        require(path.startsWith("/") && "#" !in path && "?" !in path) { "a link path is a plain absolute path" }
        URI.create(base + path) // refuses a malformed address before it goes out
        return "$base$path#t=${URLEncoder.encode(token, Charsets.UTF_8)}"
    }
}
