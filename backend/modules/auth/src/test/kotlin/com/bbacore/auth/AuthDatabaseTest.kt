package com.bbacore.auth

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * What the database itself refuses to the application role, whatever the application's code does (ADR-0004,
 * amended 2026-11-12; migrations `auth_*`), and the platform-level list of who is a user where.
 */
class AuthDatabaseTest : AuthApiTest() {
    @Autowired
    private lateinit var jdbc: JdbcClient

    @Autowired
    private lateinit var tenantTransaction: TenantTransaction

    @Autowired
    private lateinit var directory: IdentityDirectory

    private fun refusal(statement: () -> Unit): String =
        assertThrows(DataAccessException::class.java) { statement() }.mostSpecificCause.message ?: ""

    @Test
    fun `the application role has no access to the platform tables`() {
        listOf("auth_identity", "auth_membership", "auth_sign_in_throttle").forEach { table ->
            val message = refusal { jdbc.sql("SELECT count(*) FROM $table").query(Int::class.java).single() }
            assertTrue(message.contains("permission denied"), "$table: $message")
        }
    }

    @Test
    fun `nothing can forget the failures of an address, only time does (BR-AUTH-003)`() {
        // One key for every email means a success must not reset the count (TC-AUTH-001-27); the database has no way to do it.
        val message =
            refusal {
                jdbc
                    .sql("SELECT auth_throttle_clear(:key, now())")
                    .param("key", ByteArray(32))
                    .query { _, _ -> 1 }
                    .list()
            }
        assertTrue(message.contains("does not exist"), message)
    }

    @Test
    fun `an address gets five attempts, a release gives back exactly one, and none can go below zero (BR-AUTH-003)`() {
        val key = ThrottleKey.of("10.99.${(1..254).random()}.${(1..254).random()}")
        val now = clock.instant()

        val claims = (1..6).map { directory.reserveAttempt(key, now) }

        assertEquals(List(5) { true } + false, claims.map { it.granted })
        assertEquals(5, claims[4].attempts)
        assertEquals(now.plus(AuthPolicy.LOCK_DURATION), claims[4].lockedUntil, "the fifth claim sets the lock at once")
        assertEquals(claims[4].lockedUntil, claims[5].lockedUntil, "the sixth is refused, and the lock is not extended")

        // One attempt given back leaves four counted, so the lock it helped set is lifted, and the next claim is the fifth again.
        directory.releaseAttempt(key)
        val again = directory.reserveAttempt(key, now)
        assertEquals(true, again.granted)
        assertEquals(5, again.attempts)

        // Releasing more than was claimed stops at zero (the function never takes the count below it).
        repeat(10) { directory.releaseAttempt(key) }
        val fresh = directory.reserveAttempt(key, now)
        assertEquals(1, fresh.attempts)
        assertEquals(null, fresh.lockedUntil)
    }

    @Test
    fun `the application role cannot change users or profiles, or delete a session`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createPerson()
        val user = TestUsers.addUser(person, tenant, active = false)

        tenantTransaction.execute(tenant) {
            listOf(
                "UPDATE app_user SET active = true WHERE id = '$user'",
                "INSERT INTO profile (tenant_id, code, name) VALUES ('$tenant', 'ADMIN', 'x')",
                "INSERT INTO profile_permission (tenant_id, profile_id, permission) VALUES ('$tenant', '$user', 'probe.read')",
                "DELETE FROM auth_session",
                "DELETE FROM auth_refresh_token",
                "UPDATE tenant SET name = 'x'",
            ).forEach { statement ->
                // A refused statement aborts the transaction, so each one runs in a savepoint of its own.
                jdbc.sql("SAVEPOINT attempt").update()
                val message = refusal { jdbc.sql(statement).update() }
                jdbc.sql("ROLLBACK TO SAVEPOINT attempt").update()
                assertTrue(message.contains("permission denied"), "$statement: $message")
            }
        }
    }

    @Test
    fun `a revoked session cannot be revived and a used token cannot be made fresh`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createPerson().also { TestUsers.addUser(it, tenant) }
        val client = client()
        client.signIn(person.email).andExpect(status().isOk)
        client.post("/api/v1/auth/refresh").andExpect(status().isNoContent)
        client.post("/api/v1/auth/sign-out").andExpect(status().isNoContent)

        val revive =
            refusal {
                tenantTransaction.execute(tenant) { jdbc.sql("UPDATE auth_session SET revoked_at = NULL, revoked_reason = NULL").update() }
            }
        val reuse =
            refusal {
                tenantTransaction.execute(
                    tenant,
                ) { jdbc.sql("UPDATE auth_refresh_token SET used_at = NULL WHERE used_at IS NOT NULL").update() }
            }

        assertTrue(revive.contains("a revoked session never changes"), revive)
        assertTrue(reuse.contains("a used token never changes"), reuse)
        assertEquals("SIGNED_OUT", sessions(tenant).single()["revoked_reason"])
    }

    @Test
    fun `the list of a person's companies follows the users and the company names`() {
        val name = "Empresa ${UUID.randomUUID()}"
        val tenantA = TestTenants.create("A $name")
        val tenantB = TestTenants.create("B $name")
        val person = TestUsers.createPerson()
        val userA = TestUsers.addUser(person, tenantA)
        val userB = TestUsers.addUser(person, tenantB)
        val identity = directory.findIdentity(person.email)!!

        assertEquals(
            listOf(Membership(tenantA, "A $name", userA), Membership(tenantB, "B $name", userB)),
            directory.listMemberships(identity.id),
        )

        // Deactivated in B: the company leaves the list. Activated again: it is back.
        TestUsers.setActive(tenantB, userB, active = false)
        assertEquals(listOf(tenantA), directory.listMemberships(identity.id).map { it.tenantId })
        TestUsers.setActive(tenantB, userB, active = true)
        assertEquals(listOf(tenantA, tenantB), directory.listMemberships(identity.id).map { it.tenantId })

        // A renamed company shows its new name, and the order of the chooser follows it.
        TestTenants.asOwner(tenantA) {
            it.createStatement().use { s ->
                s.executeUpdate("UPDATE tenant SET name = 'Z $name' WHERE id = '$tenantA'")
            }
        }
        assertEquals(listOf("B $name", "Z $name"), directory.listMemberships(identity.id).map { it.tenantName })

        // A deleted user is no longer a member.
        TestTenants.asOwner(tenantB) { it.createStatement().use { s -> s.executeUpdate("DELETE FROM app_user WHERE id = '$userB'") } }
        assertEquals(listOf(tenantA), directory.listMemberships(identity.id).map { it.tenantId })
    }

    @Test
    fun `a person is found by the normalised email only, and another person's companies are not listed`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createPerson().also { TestUsers.addUser(it, tenant) }
        val other = TestUsers.createPerson()

        assertEquals(person.identityId, directory.findIdentity("  ${person.email.uppercase()} ")?.id)
        assertEquals(null, directory.findIdentity("%"))
        assertEquals(emptyList<Membership>(), directory.listMemberships(other.identityId))
        assertEquals(emptyList<Membership>(), directory.listMemberships(UUID.randomUUID()))
    }
}
