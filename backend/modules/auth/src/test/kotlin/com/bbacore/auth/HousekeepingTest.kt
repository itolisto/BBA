package com.bbacore.auth

import com.bbacore.platform.api.files.DeclaredPart
import com.bbacore.platform.api.files.FilePolicy
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestMail
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/** The nightly housekeeping (user decision 2026-11-18): what it deletes, what it keeps, and that it runs on one instance. */
class HousekeepingTest : AbstractApiTest() {
    @Autowired private lateinit var housekeeping: Housekeeping

    @Autowired private lateinit var files: FileStorage

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private fun sessions(tenant: UUID) = TestTenants.query(tenant, "SELECT id FROM auth_session").size

    private fun tokens(tenant: UUID) = TestTenants.query(tenant, "SELECT id FROM auth_refresh_token").size

    private fun keys(tenant: UUID) = TestTenants.query(tenant, "SELECT key FROM idempotency_key").size

    private fun storeKey(
        tenant: UUID,
        at: Instant,
    ) = TestTenants.asOwner(tenant) { connection ->
        connection
            .prepareStatement(
                "INSERT INTO idempotency_key (tenant_id, user_id, key, request_hash, response_status, response_body, created_at) " +
                    "VALUES (?, ?, ?, ?, 201, '{}', ?)",
            ).use {
                it.setObject(1, tenant)
                it.setObject(2, UUID.randomUUID())
                it.setObject(3, UUID.randomUUID())
                it.setBytes(4, ByteArray(32))
                it.setObject(5, at.atOffset(ZoneOffset.UTC))
                it.executeUpdate()
            }
    }

    private fun lockRow(at: Instant): ByteArray {
        val key = MessageDigest.getInstance("SHA-256").digest(UUID.randomUUID().toString().toByteArray())
        PostgresTestContainer.ownerConnection().use { connection ->
            connection
                .prepareStatement("INSERT INTO auth_sign_in_throttle (key_hash, failures, last_failure_at) VALUES (?, 1, ?)")
                .use {
                    it.setBytes(1, key)
                    it.setObject(2, at.atOffset(ZoneOffset.UTC))
                    it.executeUpdate()
                }
        }
        return key
    }

    private fun lockExists(key: ByteArray): Boolean =
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.prepareStatement("SELECT 1 FROM auth_sign_in_throttle WHERE key_hash = ?").use {
                it.setBytes(1, key)
                it.executeQuery().use { rows -> rows.next() }
            }
        }

    /** Moves the sessions of [tenant] signed in during the last hour [days] into the past (the database refuses a cut-off in the future). */
    private fun backdateRecent(
        tenant: UUID,
        days: Long,
    ) = TestTenants.asOwner(tenant) { connection ->
        connection
            .prepareStatement(
                "UPDATE auth_session SET signed_in_at = signed_in_at - make_interval(days => ?), " +
                    "absolute_expires_at = absolute_expires_at - make_interval(days => ?) WHERE signed_in_at > now() - interval '1 hour'",
            ).use {
                it.setInt(1, days.toInt())
                it.setInt(2, days.toInt())
                it.executeUpdate()
            }
    }

    @Test
    fun `sessions ended more than 90 days ago go with their tokens, newer ones stay, in every tenant`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        val personA = TestUsers.createUser(a)
        val personB = TestUsers.createUser(b)
        client().signIn(personA.email)
        backdateRecent(a, 91)
        client().signIn(personA.email)
        backdateRecent(a, 89)
        client().signIn(personA.email)
        client().signIn(personB.email)
        backdateRecent(b, 91)

        val report = housekeeping.run()

        assertTrue(report.ran)
        // A: the one ended 91 days ago went with its token; the one ended 89 days ago and the current one stay.
        assertEquals(2, sessions(a))
        assertEquals(2, tokens(a))
        assertEquals(0, sessions(b))
        assertEquals(0, tokens(b))
        assertTrue(report.sessions >= 2)
    }

    @Test
    fun `stored idempotency responses go after 24 hours`() {
        val tenant = TestTenants.create()
        TestUsers.createUser(tenant)
        val now = clock.instant()
        storeKey(tenant, now.minus(Duration.ofHours(25)))
        storeKey(tenant, now.minus(Duration.ofHours(23)))

        housekeeping.run()

        assertEquals(1, keys(tenant))
    }

    @Test
    fun `sign-in lock rows go a day after their last failure`() {
        val now = clock.instant()
        val old = lockRow(now.minus(Duration.ofHours(25)))
        val recent = lockRow(now.minus(Duration.ofHours(2)))

        housekeeping.run()

        assertFalse(lockExists(old))
        assertTrue(lockExists(recent))
    }

    @Test
    fun `sent emails go 30 days after they were queued, waiting ones stay`() {
        val old = "antiguo-${UUID.randomUUID()}@example.test"
        val waiting = "pendiente-${UUID.randomUUID()}@example.test"
        PostgresTestContainer.ownerConnection().use { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO outgoing_email " +
                        "(id, recipient, template, subject, status, next_attempt_at, created_at, sent_at, body_text) " +
                        "VALUES (?, ?, 'auth/password-reset', 'Asunto', ?, now() - interval '31 days', now() - interval '31 days', ?, ?)",
                ).use { statement ->
                    for ((to, sent) in listOf(old to true, waiting to false)) {
                        statement.setObject(1, UUID.randomUUID())
                        statement.setString(2, to)
                        statement.setString(3, if (sent) "SENT" else "PENDING")
                        statement.setObject(4, if (sent) clock.instant().minus(Duration.ofDays(31)).atOffset(ZoneOffset.UTC) else null)
                        statement.setString(5, if (sent) null else "texto")
                        statement.executeUpdate()
                    }
                }
        }

        val report = housekeeping.run()

        assertTrue(report.emails >= 1)
        assertEquals(emptyList<Any>(), TestMail.to(old))
        assertEquals(1, TestMail.to(waiting).size)
    }

    @Test
    fun `a second instance does not run while the first holds the lock`() {
        PostgresTestContainer.ownerConnection().use { other ->
            other.prepareStatement("SELECT pg_advisory_lock(?)").use {
                it.setLong(1, Housekeeping.LOCK_KEY)
                it.execute()
            }
            assertFalse(housekeeping.run().ran)
            // Released by name: closing the connection frees the lock only once the server has seen the disconnect, which a
            // loaded machine does a moment after `close()` returns.
            other.prepareStatement("SELECT pg_advisory_unlock(?)").use {
                it.setLong(1, Housekeeping.LOCK_KEY)
                it.execute()
            }
        }
        assertTrue(housekeeping.run().ran)
    }

    @Test
    fun `the purge functions refuse to run without a bound tenant or with a bad batch`() {
        PostgresTestContainer.appConnection().use { app ->
            val noTenant = runCatching { app.createStatement().executeQuery("SELECT auth_purge_sessions(now(), 10)") }.exceptionOrNull()
            assertTrue(noTenant?.message?.contains("no tenant is bound") == true, noTenant?.message)
            val badBatch =
                runCatching {
                    app.createStatement().executeQuery(
                        "SELECT auth_purge_throttle(now() - interval '2 hours', 0)",
                    )
                }.exceptionOrNull()
            assertTrue(badBatch?.message?.contains("invalid arguments") == true, badBatch?.message)
            // A cut-off that would reach live rows is refused: sessions younger than a day, locks younger than an hour.
            app.autoCommit = false
            app.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, TestTenants.create().toString())
                it.execute()
            }
            val liveSessions = runCatching { app.createStatement().executeQuery("SELECT auth_purge_sessions(now(), 10)") }.exceptionOrNull()
            assertTrue(liveSessions?.message?.contains("invalid arguments") == true, liveSessions?.message)
            app.rollback()
            val liveLocks = runCatching { app.createStatement().executeQuery("SELECT auth_purge_throttle(now(), 10)") }.exceptionOrNull()
            assertTrue(liveLocks?.message?.contains("invalid arguments") == true, liveLocks?.message)
            app.rollback()
        }
    }

    @Test
    fun `TC-INV-017-09 the nightly run purges the stored files`() {
        val tenant = TestTenants.create()
        TestUsers.createUser(tenant) // the run reaches the companies with users
        val policy = FilePolicy(setOf(FileStorage.JPEG), 1_000)
        val owner = UUID.randomUUID()
        tenantTransaction.execute(tenant) {
            files.prepare("test-file", owner, owner, listOf(DeclaredPart("photo", FileStorage.JPEG, 10, policy)))
        }
        clock.advance(Duration.ofMinutes(76))

        val report = housekeeping.run()

        assertTrue(report.files >= 1, report.toString())
        assertEquals(0, TestTenants.query(tenant, "SELECT id FROM stored_file").size)
    }
}
