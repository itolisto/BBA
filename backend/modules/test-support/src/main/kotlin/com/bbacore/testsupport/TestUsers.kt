package com.bbacore.testsupport

import org.springframework.security.crypto.argon2.Argon2PasswordEncoder
import java.util.UUID

/** A person of the platform: an email and a password, with no company yet (BR-AUTH-005). */
data class TestPerson(
    val identityId: UUID,
    val email: String,
)

/**
 * People, users and profiles for tests, written as the owner role: nothing in the application creates them
 * yet. Every person gets the same password, [PASSWORD].
 */
object TestUsers {
    /** Test-only. Meets BR-AUTH-002 (10+ characters). */
    const val PASSWORD = "una-clave-de-prueba"

    // The same cheap Argon2id cost as the `test` profile; the cost is read from the hash when verifying.
    private val passwordHash: String by lazy { Argon2PasswordEncoder(16, 32, 1, 256, 1).encode(PASSWORD)!! }

    fun createPerson(email: String = "persona-${UUID.randomUUID()}@example.test"): TestPerson {
        val id = UUID.randomUUID()
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.prepareStatement("INSERT INTO auth_identity (id, email, password_hash) VALUES (?, ?, ?)").use {
                it.setObject(1, id)
                it.setString(2, email)
                it.setString(3, passwordHash)
                it.executeUpdate()
            }
        }
        return TestPerson(id, email)
    }

    /** A profile of [tenantId] that grants [permissions]. Any text is stored; only declared codes take effect. */
    fun createProfile(
        tenantId: UUID,
        code: String,
        vararg permissions: String,
    ): UUID {
        val id = UUID.randomUUID()
        TestTenants.asOwner(tenantId) { connection ->
            connection.prepareStatement("INSERT INTO profile (id, tenant_id, code, name) VALUES (?, ?, ?, ?)").use {
                it.setObject(1, id)
                it.setObject(2, tenantId)
                it.setString(3, code)
                it.setString(4, "Perfil $code")
                it.executeUpdate()
            }
            connection
                .prepareStatement("INSERT INTO profile_permission (tenant_id, profile_id, permission) VALUES (?, ?, ?)")
                .use { statement ->
                    permissions.forEach { permission ->
                        statement.setObject(1, tenantId)
                        statement.setObject(2, id)
                        statement.setString(3, permission)
                        statement.addBatch()
                    }
                    statement.executeBatch()
                }
        }
        return id
    }

    /** Makes [person] a user of [tenantId]. Returns the user id. */
    fun addUser(
        person: TestPerson,
        tenantId: UUID,
        profileId: UUID? = null,
        active: Boolean = true,
        name: String = "Usuario de prueba",
    ): UUID {
        val id = UUID.randomUUID()
        TestTenants.asOwner(tenantId) { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO app_user (id, tenant_id, identity_id, name, email, profile_id, active) VALUES (?, ?, ?, ?, ?, ?, ?)",
                ).use {
                    it.setObject(1, id)
                    it.setObject(2, tenantId)
                    it.setObject(3, person.identityId)
                    it.setString(4, name)
                    it.setString(5, person.email)
                    it.setObject(6, profileId)
                    it.setBoolean(7, active)
                    it.executeUpdate()
                }
        }
        return id
    }

    /** A new person who is a user of [tenantId] with a new profile granting [permissions]. */
    fun createUser(
        tenantId: UUID,
        vararg permissions: String,
    ): TestPerson {
        val person = createPerson()
        val profile = createProfile(tenantId, "P_${UUID.randomUUID().toString().take(8).uppercase()}", *permissions)
        addUser(person, tenantId, profile)
        return person
    }

    fun setActive(
        tenantId: UUID,
        userId: UUID,
        active: Boolean,
    ) {
        TestTenants.asOwner(tenantId) { connection ->
            connection.prepareStatement("UPDATE app_user SET active = ? WHERE id = ?").use {
                it.setBoolean(1, active)
                it.setObject(2, userId)
                it.executeUpdate()
            }
        }
    }
}
