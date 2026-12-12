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
import java.sql.SQLException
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
    fun `the application role cannot change a user's person, email or acceptance, profiles, or delete a session`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createPerson()
        val user = TestUsers.addUser(person, tenant, active = false)

        tenantTransaction.execute(tenant) {
            listOf(
                "UPDATE app_user SET email = 'otra@example.test' WHERE id = '$user'",
                "UPDATE app_user SET identity_id = identity_id WHERE id = '$user'",
                // Only auth_link_use accepts a user, with the link that proves it (UC-AUTH-010).
                "UPDATE app_user SET accepted_at = now() WHERE id = '$user'",
                "DELETE FROM app_user WHERE id = '$user'",
                "SELECT count(*) FROM auth_link_token",
                "SELECT count(*) FROM auth_password_history",
                "SELECT count(*) FROM auth_identity",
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
    fun `a pending user's membership is inactive, and acceptance is set once`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createPerson()
        val user = TestUsers.addUser(person, tenant, accepted = false)

        client().signIn(person.email).expectError(401, "AUTH_INVALID_CREDENTIALS")
        TestTenants.asOwner(tenant) {
            it.createStatement().use { s ->
                s.executeUpdate("UPDATE app_user SET accepted_at = now() WHERE id = '$user'")
            }
        }
        client().signIn(person.email).andExpect(status().isOk)

        val refused =
            assertThrows(SQLException::class.java) {
                TestTenants.asOwner(tenant) {
                    it.createStatement().use { s ->
                        s.executeUpdate("UPDATE app_user SET accepted_at = NULL WHERE id = '$user'")
                    }
                }
            }
        assertTrue(refused.message!!.contains("accepted_at is set once"), refused.message)
    }

    @Test
    fun `a person is created only with a tenant bound, and the company's copy of an email is normalised`() {
        val tenant = TestTenants.create()
        val outside =
            refusal {
                jdbc
                    .sql("SELECT identity_id FROM auth_ensure_identity('nadie@example.test')")
                    .query {
                        _,
                        _,
                        ->
                        Unit
                    }.list()
            }
        assertTrue(outside.contains("a tenant must be bound"), outside)

        val person = TestUsers.createPerson()
        val mixedCase =
            assertThrows(SQLException::class.java) {
                TestTenants.asOwner(tenant) { connection ->
                    connection.prepareStatement("INSERT INTO app_user (tenant_id, identity_id, name, email) VALUES (?, ?, 'Ana', ?)").use {
                        it.setObject(1, tenant)
                        it.setObject(2, person.identityId)
                        it.setString(3, person.email.uppercase())
                        it.executeUpdate()
                    }
                }
            }
        assertTrue(mixedCase.message!!.contains("app_user_email_norm_ck"), mixedCase.message)
    }

    @Test
    fun `a finished link never changes`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createPerson()
        val user = TestUsers.addUser(person, tenant, accepted = false)
        val hash = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
        TestTenants.asOwner(tenant) { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO auth_link_token (token_hash, kind, identity_id, tenant_id, user_id, created_at, expires_at, used_at) " +
                        "VALUES (?, 'INVITE', ?, ?, ?, now(), now() + interval '1 hour', now())",
                ).use {
                    it.setBytes(1, hash)
                    it.setObject(2, person.identityId)
                    it.setObject(3, tenant)
                    it.setObject(4, user)
                    it.executeUpdate()
                }
        }
        val refused =
            assertThrows(SQLException::class.java) {
                TestTenants.asOwner(tenant) { connection ->
                    connection.prepareStatement("UPDATE auth_link_token SET used_at = NULL WHERE token_hash = ?").use {
                        it.setBytes(1, hash)
                        it.executeUpdate()
                    }
                }
            }
        assertTrue(refused.message!!.contains("a finished link never changes"), refused.message)
    }

    @Autowired
    private lateinit var people: PersonDirectory

    /** A pending user of [tenant] for [person], with a live invitation whose token is returned. */
    private fun invitation(
        tenant: UUID,
        person: com.bbacore.testsupport.TestPerson,
    ): Pair<UUID, LinkToken> {
        val user = TestUsers.addUser(person, tenant, accepted = false)
        val token = LinkToken.generate()
        val now = clock.instant()
        tenantTransaction.execute(tenant) {
            check(people.issueLink(token, LinkKind.INVITE, person.identityId, tenant, user, now, now.plusSeconds(3600), null))
        }
        return user to token
    }

    @Test
    fun `an invitation never sets a password over one that exists, and never accepts without one`() {
        val tenant = TestTenants.create()
        val withPassword = TestUsers.createPerson()
        val (_, tokenA) = invitation(tenant, withPassword)
        val before = TestUsers.passwordState(withPassword)
        val withoutPassword = TestUsers.createPersonWithoutPassword()
        val (userB, tokenB) = invitation(tenant, withoutPassword)
        val now = clock.instant()

        tenantTransaction.execute(tenant) {
            assertEquals(LinkUse.PASSWORD_EXISTS, people.useLink(tokenA.hash, LinkKind.INVITE, now, "hash-nuevo"))
            assertEquals(LinkUse.PASSWORD_REQUIRED, people.useLink(tokenB.hash, LinkKind.INVITE, now, null))
        }
        assertEquals(before, TestUsers.passwordState(withPassword))
        assertEquals(null, TestUsers.passwordState(withoutPassword).first)
        assertEquals(null, TestTenants.query(tenant, "SELECT accepted_at FROM app_user WHERE id = ?", userB).single()["accepted_at"])
        // Both links are still live: nothing was used.
        assertTrue(people.findLink(tokenA.hash, LinkKind.INVITE, now) != null && people.findLink(tokenB.hash, LinkKind.INVITE, now) != null)
    }

    @Test
    fun `an invitation is issued only for a pending user of the bound company and of that person`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createPerson()
        val accepted = TestUsers.addUser(person, tenant)
        val other = TestUsers.createPerson()
        val pendingOfOther = TestUsers.addUser(other, tenant, accepted = false)
        val now = clock.instant()

        for (user in listOf(accepted, pendingOfOther)) {
            val message =
                refusal {
                    tenantTransaction.execute(tenant) {
                        people.issueLink(
                            LinkToken.generate(),
                            LinkKind.INVITE,
                            person.identityId,
                            tenant,
                            user,
                            now,
                            now.plusSeconds(60),
                            null,
                        )
                    }
                }
            assertTrue(message.contains("no pending user of the bound tenant"), message)
        }
    }

    @Test
    fun `a password changes only from the hash just verified (UC-AUTH-013 E4)`() {
        val person = TestUsers.createPerson()
        val (current, version) = TestUsers.passwordState(person)

        assertEquals(false, people.changePassword(person.identityId, "otro-hash", "hash-nuevo", clock.instant()))
        assertEquals(current to version, TestUsers.passwordState(person))
        assertEquals(true, people.changePassword(person.identityId, checkNotNull(current), "hash-nuevo", clock.instant()))
        assertEquals("hash-nuevo", TestUsers.passwordState(person).first)
        assertEquals(listOf("hash-nuevo", current), people.passwordHashes(person.identityId).map { it.hash })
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

    /** TC-AUTH-016-07: what `profile_guard`, `profile_permission_guard` and `app_user_profile_active_guard` refuse (BR-AUTH-012). */
    @Test
    fun `the database refuses what a company's own profiles may not do (BR-AUTH-012)`() {
        val tenant = TestTenants.create()
        val seeded = TestUsers.createProfile(tenant, "SEMBRADO", "probe.read")
        val custom = UUID.randomUUID()
        val inactive = UUID.randomUUID()
        val actor = TestUsers.addUser(TestUsers.createPerson(), tenant, seeded)

        fun insertCustom(
            id: UUID,
            code: String,
            active: Boolean,
        ) = "INSERT INTO profile (id, tenant_id, code, name, origin, based_on_id, active, created_by, updated_by) " +
            "VALUES ('$id', '$tenant', '$code', 'Copia', 'CUSTOM', '$seeded', $active, '$actor', '$actor')"
        TestTenants.asOwner(tenant) { c ->
            c.createStatement().use {
                it.executeUpdate(insertCustom(custom, "COPIA", true))
                it.executeUpdate(insertCustom(inactive, "APAGADA", false))
                it.executeUpdate(
                    "INSERT INTO profile_permission (tenant_id, profile_id, permission) VALUES ('$tenant', '$custom', 'probe.read')",
                )
            }
        }
        val holder = TestUsers.addUser(TestUsers.createPerson(), tenant, custom)

        // The application role: each statement in a savepoint of its own, as above.
        fun asApp(
            statement: String,
            expect: String,
        ) = tenantTransaction.execute(tenant) {
            jdbc.sql("SAVEPOINT attempt").update()
            val message = refusal { jdbc.sql(statement).update() }
            jdbc.sql("ROLLBACK TO SAVEPOINT attempt").update()
            assertTrue(message.contains(expect), "$statement: $message")
        }
        asApp(
            insertCustom(UUID.randomUUID(), "OTRA", true).replace("'CUSTOM'", "'SEEDED'").replace("'$seeded', true", "NULL, true"),
            "only inserts custom",
        )
        asApp("UPDATE profile SET name = 'x', version = version + 1 WHERE id = '$seeded'", "a seeded profile never changes")
        asApp("UPDATE profile SET name = 'x', version = version + 2 WHERE id = '$custom'", "version goes up by one")
        asApp(
            "UPDATE profile SET active = false, version = version + 1 WHERE id = '$custom'",
            "a profile with an active user is not deactivated",
        )
        asApp(
            "INSERT INTO profile_permission (tenant_id, profile_id, permission) VALUES ('$tenant', '$seeded', 'probe.write')",
            "a seeded profile never change",
        )
        asApp("DELETE FROM profile_permission WHERE profile_id = '$seeded'", "a seeded profile never change")
        // No grant at all: a profile is never deleted, its code, origin and base never updated, nor a permission row.
        asApp("DELETE FROM profile WHERE id = '$custom'", "permission denied")
        asApp("UPDATE profile SET code = 'NUEVO' WHERE id = '$custom'", "permission denied")
        asApp("UPDATE profile SET origin = 'SEEDED' WHERE id = '$custom'", "permission denied")
        asApp("UPDATE profile_permission SET permission = 'probe.write' WHERE profile_id = '$custom'", "permission denied")

        // The clauses that hold for the owner too.
        fun asOwner(
            expect: String,
            vararg statements: String,
        ) {
            val message = TestTenants.ownerAttempt(tenant, *statements)
            assertTrue(message != null && message.contains(expect), "${statements.toList()}: $message")
        }
        asOwner(
            "id, tenant, code, origin and base never change",
            "UPDATE profile SET code = 'NUEVO', version = version + 1 WHERE id = '$custom'",
        )
        asOwner(
            "id, tenant, code, origin and base never change",
            "UPDATE profile SET based_on_id = '$custom', version = version + 1 WHERE id = '$custom'",
        )
        asOwner("version goes up by one", "UPDATE profile SET name = 'x' WHERE id = '$custom'")
        asOwner(
            "a profile with an active user is not deactivated",
            "UPDATE profile SET active = false, version = version + 1 WHERE id = '$custom'",
        )
        asOwner("profile: a row is never deleted", "DELETE FROM profile WHERE id = '$inactive'")
        asOwner(
            "profile_origin_ck",
            insertCustom(UUID.randomUUID(), "RARA", true).replace("'CUSTOM'", "'OTRO'").replace("'$seeded', true", "NULL, true"),
        )
        // A seeded profile has no base; a custom one has one, and it is one of the same company's.
        asOwner(
            "profile_based_on_ck",
            insertCustom(UUID.randomUUID(), "SEMBRADA", true).replace("'CUSTOM'", "'SEEDED'"),
        )
        val foreign = TestUsers.createProfile(TestTenants.create(), "AJENO", "probe.read")
        asOwner("profile_based_on_fk", insertCustom(UUID.randomUUID(), "DEOTRA", true).replace("'$seeded'", "'$foreign'"))
        asOwner("profile_custom_code_ck", insertCustom(UUID.randomUUID(), "AB", true))
        asOwner("profile_custom_code_ck", insertCustom(UUID.randomUUID(), "A".repeat(31), true))
        asOwner("profile_based_on_ck", insertCustom(UUID.randomUUID(), "SINBASE", true).replace("'$seeded', true", "NULL, true"))
        asOwner(
            "a permission row is inserted or deleted, never updated",
            "UPDATE profile_permission SET permission = 'probe.write' WHERE profile_id = '$custom'",
        )
        asOwner("an active user is never on an inactive profile", "UPDATE app_user SET profile_id = '$inactive' WHERE id = '$holder'")
        asOwner(
            "an active user is never on an inactive profile",
            "UPDATE app_user SET active = false WHERE id = '$holder'",
            "UPDATE app_user SET profile_id = '$inactive' WHERE id = '$holder'",
            "UPDATE app_user SET active = true WHERE id = '$holder'",
        )
        // The owner may still write a seeded profile (the seeds do), and a deactivation once no active user holds the profile.
        assertEquals(
            null,
            TestTenants.ownerAttempt(tenant, "UPDATE profile SET name = 'Sembrado', version = version + 1 WHERE id = '$seeded'"),
        )
        assertEquals(
            null,
            TestTenants.ownerAttempt(
                tenant,
                "UPDATE app_user SET active = false WHERE id = '$holder'",
                "UPDATE profile SET active = false, version = version + 1 WHERE id = '$custom'",
            ),
        )
    }
}
