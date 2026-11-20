package com.bbacore.platform.email

import com.bbacore.platform.api.email.EmailMessage
import com.bbacore.platform.api.email.OutgoingEmail
import com.bbacore.platform.api.email.WebLinks
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractIntegrationTest
import com.bbacore.testsupport.MutableClock
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestMail
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataAccessException
import org.springframework.transaction.IllegalTransactionStateException
import java.sql.SQLException
import java.time.Duration
import java.util.UUID

/** The outbox of ADR-0014: queued with the change, sent after commit, its text cleared once finished. */
class OutgoingEmailTest : AbstractIntegrationTest() {
    @Autowired private lateinit var outgoing: OutgoingEmail

    @Autowired private lateinit var sender: EmailSender

    @Autowired private lateinit var links: WebLinks

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var clock: MutableClock

    @AfterEach
    fun resetClock() = clock.reset()

    private fun recipient() = "destino-${UUID.randomUUID()}@example.test"

    private fun greeting(
        to: String,
        tenant: UUID? = null,
        name: String = "Ana",
    ) = EmailMessage(to, "test/greeting", mapOf("name" to name, "link" to links.withToken("/invitacion", "abc_123")), tenant)

    /** Queues [message] in a transaction of [tenant]. */
    private fun queue(
        tenant: UUID,
        message: EmailMessage,
    ): UUID = tenantTransaction.execute(tenant) { outgoing.queue(message) }

    /** A transport that keeps what it is given, or fails for the addresses in [failFor]. */
    private class Capture(
        val failFor: Set<String> = emptySet(),
    ) : MailTransport {
        val sent = mutableListOf<ClaimedEmail>()

        override fun send(email: ClaimedEmail) {
            if (email.recipient in failFor) error("mail server down")
            sent += email
        }
    }

    @Test
    fun `a message is rendered, escaped in the HTML only, and queued with its tenant`() {
        val tenant = TestTenants.create()
        val to = recipient()
        queue(tenant, greeting(to, tenant, name = "Ana <b>&</b>\r\nBcc: x"))

        val email = TestMail.last(to)
        assertEquals("PENDING", email.status)
        assertEquals(tenant, email.tenantId)
        assertEquals("test/greeting", email.template)
        // A value cannot add a header: the line break of the value is gone from the subject.
        assertEquals("Hola Ana <b>&</b> Bcc: x", email.subject)
        assertTrue(email.text!!.contains("Hola Ana <b>&</b>\r\nBcc: x:"), email.text)
        assertTrue(email.text!!.contains("http://app.test/invitacion#t=abc_123"), email.text)
        assertTrue(email.html!!.contains("Ana &lt;b&gt;&amp;&lt;/b&gt;"), email.html)
        assertEquals("abc_123", email.token("/invitacion"))
    }

    @Test
    fun `queueing outside a transaction is refused, and so is another tenant's name`() {
        val tenant = TestTenants.create()
        val other = TestTenants.create()
        val to = recipient()

        assertThrows<IllegalTransactionStateException> { outgoing.queue(greeting(to)) }
        assertThrows<DataAccessException> { queue(tenant, greeting(to, other)) }
        assertEquals(emptyList<Any>(), TestMail.to(to))
    }

    @Test
    fun `a template with a placeholder and no value fails the change`() {
        val tenant = TestTenants.create()
        val to = recipient()

        assertThrows<IllegalStateException> { queue(tenant, EmailMessage(to, "test/plain", emptyMap())) }
        assertThrows<IllegalStateException> { queue(tenant, EmailMessage(to, "test/missing", emptyMap())) }
        assertEquals(emptyList<Any>(), TestMail.to(to))
    }

    @Test
    fun `a rolled-back change sends nothing`() {
        val tenant = TestTenants.create()
        val to = recipient()

        assertThrows<IllegalStateException> {
            tenantTransaction.execute(tenant) {
                outgoing.queue(greeting(to))
                error("the change fails after queueing")
            }
        }
        assertEquals(emptyList<Any>(), TestMail.to(to))
    }

    @Test
    fun `a sent message keeps no text, and is not sent twice`() {
        val tenant = TestTenants.create()
        val to = recipient()
        queue(tenant, greeting(to))
        val transport = Capture()

        sender.sendDue(transport)
        sender.sendDue(transport)

        assertEquals(1, transport.sent.count { it.recipient == to })
        val email = TestMail.last(to)
        assertEquals("SENT", email.status)
        assertNull(email.text)
        assertNull(email.html)
    }

    @Test
    fun `a failure waits longer each time, and a message is given up after the last attempt`() {
        val tenant = TestTenants.create()
        val to = recipient()
        queue(tenant, greeting(to))
        val transport = Capture(failFor = setOf(to))

        sender.sendDue(transport)
        assertEquals("PENDING", TestMail.last(to).status)
        assertEquals(1, TestMail.last(to).attempts)
        // Not due again until the first wait (1 minute) is over.
        sender.sendDue(transport)
        assertEquals(1, TestMail.last(to).attempts)

        for (attempt in 1 until EmailSender.MAX_ATTEMPTS) {
            clock.advance(EmailSender.backoff(attempt).plusSeconds(1))
            sender.sendDue(transport)
        }
        val email = TestMail.last(to)
        assertEquals("FAILED", email.status)
        assertEquals(EmailSender.MAX_ATTEMPTS, email.attempts)
        assertNull(email.text)
        assertEquals(listOf(1L, 2L, 4L, 8L, 16L, 32L, 60L, 60L), (1..8).map { EmailSender.backoff(it).toMinutes() })
    }

    @Test
    fun `a claim that runs out lets another sender take the message`() {
        val tenant = TestTenants.create()
        val to = recipient()
        val id = queue(tenant, greeting(to))
        // A sender claims it and dies before marking it.
        PostgresTestContainer.appConnection().use { connection ->
            connection
                .prepareStatement("SELECT id FROM outgoing_email_claim(now() + interval '1 hour', 100, interval '2 minutes', 8)")
                .use { it.executeQuery().close() }
        }
        assertEquals("SENDING", TestMail.last(to).status)

        clock.advance(Duration.ofHours(1).plusMinutes(3))
        val transport = Capture()
        sender.sendDue(transport)

        assertTrue(transport.sent.any { it.id == id })
        assertEquals("SENT", TestMail.last(to).status)
    }

    /** Runs [sql] as the application role and answers its one boolean. */
    private fun appBoolean(
        sql: String,
        vararg parameters: Any,
    ): Boolean =
        PostgresTestContainer.appConnection().use { connection ->
            connection.prepareStatement(sql).use { statement ->
                parameters.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
                statement.executeQuery().use { rows -> rows.next() && rows.getBoolean(1) }
            }
        }

    @Test
    fun `a sender whose claim was lost can no longer mark the message`() {
        val tenant = TestTenants.create()
        val to = recipient()
        val id = queue(tenant, greeting(to))
        // Sender A claims it (attempt 1), its claim runs out, and sender B takes it (attempt 2).
        appBoolean("SELECT count(*) > 0 FROM outgoing_email_claim(now() + interval '1 hour', 100, interval '2 minutes', 8)")
        appBoolean("SELECT count(*) > 0 FROM outgoing_email_claim(now() + interval '1 hour 3 minutes', 100, interval '2 minutes', 8)")
        assertEquals(2, TestMail.last(to).attempts)

        // A wakes up: neither of its marks lands, so it cannot undo B's work.
        assertEquals(false, appBoolean("SELECT outgoing_email_mark_failed(?, 1, now(), now() + interval '1 minute')", id))
        assertEquals(false, appBoolean("SELECT outgoing_email_mark_sent(?, 1, now())", id))
        assertEquals("SENDING", TestMail.last(to).status)
        assertEquals(true, appBoolean("SELECT outgoing_email_mark_sent(?, 2, now())", id))
        assertEquals("SENT", TestMail.last(to).status)
    }

    @Test
    fun `a message that keeps killing its sender is given up at the claim`() {
        val tenant = TestTenants.create()
        val to = recipient()
        val id = queue(tenant, greeting(to))
        PostgresTestContainer.ownerConnection().use { connection ->
            connection
                .prepareStatement(
                    "UPDATE outgoing_email SET status = 'SENDING', attempts = ?, next_attempt_at = now() - interval '1 minute' WHERE id = ?",
                ).use {
                    it.setInt(1, EmailSender.MAX_ATTEMPTS)
                    it.setObject(2, id)
                    it.executeUpdate()
                }
        }
        val transport = Capture()

        sender.sendDue(transport)

        assertTrue(transport.sent.none { it.id == id })
        val email = TestMail.last(to)
        assertEquals("FAILED", email.status)
        assertNull(email.text)
    }

    @Test
    fun `a recipient the table would refuse is refused before the insert, so no link reaches an error's detail`() {
        val tenant = TestTenants.create()
        val refused = assertThrows<DataAccessException> { queue(tenant, greeting("x".repeat(300) + "@example.test")) }
        assertTrue(refused.mostSpecificCause.message!!.contains("invalid recipient, template or subject"), refused.message)
        assertTrue(!refused.toString().contains("#t="), refused.toString())
    }

    @Test
    fun `the purge removes only finished messages older than the cut-off`() {
        val tenant = TestTenants.create()
        val sentTo = recipient()
        val waitingTo = recipient()
        // Queued and handled 32 days ago: the purge's cut-off is checked against the database's own clock.
        clock.advance(OutgoingEmail.RETENTION.plusDays(2).negated())
        queue(tenant, greeting(sentTo))
        queue(tenant, greeting(waitingTo))
        sender.sendDue(Capture(failFor = setOf(waitingTo)))
        clock.reset()

        // Refused when the cut-off is not at least a day old: it could never reach a live message anyway.
        assertThrows<DataAccessException> { outgoing.purge(clock.instant(), 100) }
        do {
            val purged = outgoing.purge(clock.instant().minus(OutgoingEmail.RETENTION), 1000)
        } while (purged == 1000)

        assertEquals(emptyList<Any>(), TestMail.to(sentTo))
        assertEquals("PENDING", TestMail.last(waitingTo).status)
    }

    @Test
    fun `the application role has no privilege on the table`() {
        PostgresTestContainer.appConnection().use { connection ->
            for (sql in listOf("SELECT count(*) FROM outgoing_email", "DELETE FROM outgoing_email")) {
                val refused = assertThrows<SQLException> { connection.createStatement().use { it.execute(sql) } }
                assertEquals("42501", refused.sqlState, sql)
            }
        }
    }
}
