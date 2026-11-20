package com.bbacore.testsupport

import java.util.UUID

/** One row of the outbox of ADR-0014, as a test reads it. */
data class QueuedEmail(
    val id: UUID,
    val tenantId: UUID?,
    val recipient: String,
    val template: String,
    val subject: String,
    val text: String?,
    val html: String?,
    val status: String,
    val attempts: Int,
) {
    /** The token of the link to [path] in the text (`{web}{path}#t={token}`). */
    fun token(path: String): String =
        Regex(Regex.escape(path) + "#t=([A-Za-z0-9_%-]+)")
            .find(checkNotNull(text) { "email $id has no text left (status $status)" })
            ?.groupValues
            ?.get(1)
            ?.let { java.net.URLDecoder.decode(it, Charsets.UTF_8) }
            ?: error("email $id holds no link to $path")
}

/**
 * The outbox read as the owner role: the application role has no privilege on it. In tests the sender does not run on its
 * own (`bba.mail.sender.enabled: false`), so a queued message keeps its text until a test sends it.
 */
object TestMail {
    /** Every message queued for [recipient], oldest first. */
    fun to(recipient: String): List<QueuedEmail> =
        PostgresTestContainer.ownerConnection().use { connection ->
            connection
                .prepareStatement(
                    "SELECT id, tenant_id, recipient, template, subject, body_text, body_html, status, attempts " +
                        "FROM outgoing_email WHERE recipient = ? ORDER BY created_at, id",
                ).use { statement ->
                    statement.setString(1, recipient)
                    statement.executeQuery().use { rows ->
                        buildList {
                            while (rows.next()) {
                                add(
                                    QueuedEmail(
                                        id = rows.getObject("id", UUID::class.java),
                                        tenantId = rows.getObject("tenant_id", UUID::class.java),
                                        recipient = rows.getString("recipient"),
                                        template = rows.getString("template"),
                                        subject = rows.getString("subject"),
                                        text = rows.getString("body_text"),
                                        html = rows.getString("body_html"),
                                        status = rows.getString("status"),
                                        attempts = rows.getInt("attempts"),
                                    ),
                                )
                            }
                        }
                    }
                }
        }

    /** The last message queued for [recipient]. */
    fun last(recipient: String): QueuedEmail = to(recipient).lastOrNull() ?: error("no email queued for $recipient")
}
