package com.bbacore.platform.api.email

import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * The outbox of outgoing email (ADR-0014). A module queues a message inside the transaction of the change that causes it,
 * so a change that rolls back sends nothing; a sender in `platform` delivers it after commit and retries on its own.
 *
 * The text is the module's: a template per message in its own resources, Spanish only for now (`backend/CLAUDE.md`, "Errors
 * are codes, not text": an email is a document the server produces for a person). `platform` renders and sends; it holds no
 * feature text.
 */
interface OutgoingEmail {
    /** Renders the message and queues it. Refuses to run outside a transaction. Returns the message's id. */
    fun queue(message: EmailMessage): UUID

    /** Nightly housekeeping: deletes up to [limit] finished messages queued before [before]; returns how many. */
    fun purge(
        before: Instant,
        limit: Int,
    ): Int

    companion object {
        /** Finished messages are kept this long, for an operator to see what was sent and when (ADR-0014). */
        val RETENTION: Duration = Duration.ofDays(30)
    }
}

data class EmailMessage(
    /** The address, already normalised by the caller. */
    val recipient: String,
    /**
     * `<module>/<name>`: the resources `email/<module>/<name>.es.txt` (first line `Asunto: ...`, a blank line, the text) and,
     * when it exists, `email/<module>/<name>.es.html` (the body only). Both use `{{key}}` placeholders; every one must have
     * a value. Values are escaped in the HTML, never in the text.
     */
    val template: String,
    val values: Map<String, String>,
    /** The company the message belongs to, or null when it has none (a reset link). When set, it must be the bound tenant. */
    val tenantId: UUID? = null,
)

/** Addresses of the web application for links in an email (`bba.mail.web-base-url`). */
interface WebLinks {
    /**
     * `{base}{path}#t={token}`: the token goes in the fragment, which browsers never send to a server, so it cannot end up in
     * an access log or a `Referer` header (ADR-0014).
     */
    fun withToken(
        path: String,
        token: String,
    ): String
}
