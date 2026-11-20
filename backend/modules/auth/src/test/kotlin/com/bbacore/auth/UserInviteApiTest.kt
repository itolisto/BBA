package com.bbacore.auth

import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestMail
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** UC-AUTH-007 and UC-AUTH-009: inviting a person, and sending the invitation again. */
class UserInviteApiTest : UserApiTest() {
    private fun people(email: String): Int =
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.prepareStatement("SELECT count(*) FROM auth_identity WHERE email = ?").use {
                it.setString(1, email)
                it.executeQuery().use { rows -> rows.next().let { rows.getInt(1) } }
            }
        }

    private fun passwordlessPeople(email: String): Int =
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.prepareStatement("SELECT count(*) FROM auth_identity WHERE email = ? AND password_hash IS NULL").use {
                it.setString(1, email)
                it.executeQuery().use { rows -> rows.next().let { rows.getInt(1) } }
            }
        }

    private fun linkHashes(email: String): List<ByteArray> =
        PostgresTestContainer.ownerConnection().use { connection ->
            connection
                .prepareStatement(
                    "SELECT l.token_hash FROM auth_link_token l JOIN auth_identity i ON i.id = l.identity_id WHERE i.email = ? ORDER BY l.created_at",
                ).use {
                    it.setString(1, email)
                    it.executeQuery().use { rows -> buildList { while (rows.next()) add(rows.getBytes(1)) } }
                }
        }

    private fun usersOf(c: Company): Int = TestTenants.query(c.tenant, "SELECT id FROM app_user").size

    @Test
    fun `TC-AUTH-007-02 invite a new email`() {
        val c = Company("Empresa Invitadora ${suffix()}")
        val email = newEmail()

        val created =
            c
                .invite(email, "Ana López")
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.name").value("Ana López"))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.profile.id").value(c.viewerProfile.toString()))
                .andExpect(jsonPath("$.createdBy").value(c.adminId.toString()))
                .andExpect(jsonPath("$.acceptedAt").doesNotExist())
        val id: String = created.read("$.id")
        created.andExpect(header().string("Location", "/api/v1/users/$id"))
        val expires = Instant.parse(created.read("$.invitationExpiresAt"))
        assertTrue(Duration.between(clock.instant(), expires).minus(AuthPolicy.INVITATION_TTL).abs() < Duration.ofMinutes(1), "$expires")

        val mail = TestMail.last(email)
        assertEquals("auth/invitation-new", mail.template)
        assertEquals(c.tenant, mail.tenantId)
        assertTrue(mail.subject.contains("Empresa Invitadora"), mail.subject)
        assertTrue(mail.text!!.contains("Administradora"), mail.text)
        assertEquals(LinkToken.hashOf(invitationToken(email)).toList(), linkHashes(email).single().toList())
        assertEquals(1, people(email))

        val event = auditEvents(c.tenant, "user.invite").single()
        assertEquals(c.adminId, event.actorId)
        assertEquals(UUID.fromString(id), event.entityId)
        val after = checkNotNull(event.after)
        listOf("Ana López", email, c.viewerProfile.toString()).forEach { assertTrue(after.contains(it), after) }
        assertTrue(!after.contains(invitationToken(email)), after)
        assertEquals(1, people(email))
        assertTrue(passwordlessPeople(email) == 1, "the invited person has no password")
    }

    @Test
    fun `TC-AUTH-007-03 invite a person who exists`() {
        val a = Company()
        val b = Company()
        val existing = TestUsers.createPerson()
        TestUsers.addUser(existing, b.tenant, b.viewerProfile)
        val browserB = client().also { it.signIn(existing.email, tenantId = b.tenant).andExpect(status().isOk) }
        val before = TestUsers.passwordState(existing)
        val fresh = newEmail()

        val newOne: Map<String, Any?> = a.invite(fresh).andExpect(status().isCreated).read("$")
        val known: Map<String, Any?> = a.invite(existing.email).andExpect(status().isCreated).read("$")

        val varying = setOf("id", "email", "createdAt", "updatedAt", "invitationExpiresAt")
        assertEquals(newOne.keys, known.keys)
        assertEquals(newOne - varying, known - varying)
        assertEquals("auth/invitation-existing", TestMail.last(existing.email).template)
        assertEquals(before, TestUsers.passwordState(existing))
        assertEquals(1, people(existing.email))
        browserB.get("/api/v1/me").andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-007-04 already a user of the company`() {
        val c = Company()
        val active = TestUsers.createPerson().also { TestUsers.addUser(it, c.tenant, c.viewerProfile) }
        val pending = newEmail().also { c.invited(it) }
        val inactive = TestUsers.createPerson().also { TestUsers.addUser(it, c.tenant, c.viewerProfile, active = false) }
        val queued = TestMail.to(pending).size

        for (email in listOf(active.email, pending, inactive.email)) {
            c
                .invite(email)
                .expectError(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("email"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_UNIQUE"))
        }
        assertEquals(queued, TestMail.to(pending).size)
        assertEquals(0, TestMail.to(active.email).size)
    }

    @Test
    fun `TC-AUTH-007-05 invalid body`() {
        val c = Company()
        val b = Company()
        val users = usersOf(c)

        fun refused(
            body: String,
            field: String,
            code: String,
        ) = c.admin
            .post("/api/v1/users", body, mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[?(@.field == '$field')].code").value(code))

        val p = c.viewerProfile
        refused("""{"email":"${newEmail()}","profileId":"$p"}""", "name", "REQUIRED")
        refused("""{"name":"Ana","email":"ana@","profileId":"$p"}""", "email", "INVALID_FORMAT")
        refused("""{"name":"Ana","email":"ana lopez@example.test","profileId":"$p"}""", "email", "INVALID_FORMAT")
        refused("""{"name":"Ana\tLópez","email":"${newEmail()}","profileId":"$p"}""", "name", "INVALID_FORMAT")
        refused("""{"name":"Ana","email":"${newEmail()}","profileId":"${b.viewerProfile}"}""", "profileId", "REFERENCE_NOT_FOUND")
        refused("""{"name":"Ana","email":"${newEmail()}","profileId":"${UUID.randomUUID()}"}""", "profileId", "REFERENCE_NOT_FOUND")
        refused("""{"name":"Ana","email":"${newEmail()}","profileId":"$p","password":"x"}""", "password", "UNKNOWN_FIELD")
        assertEquals(users, usersOf(c))
    }

    @Test
    fun `TC-AUTH-007-06 email normalised`() {
        val c = Company()
        val b = Company()
        val existing = TestUsers.createPerson()
        TestUsers.addUser(existing, b.tenant, b.viewerProfile)

        c
            .invite("  ${existing.email.uppercase()} ")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.email").value(existing.email))
        assertEquals(1, people(existing.email))
        assertEquals(
            existing.identityId,
            TestTenants.query(c.tenant, "SELECT identity_id FROM app_user WHERE email = ?", existing.email).single()["identity_id"],
        )
    }

    @Test
    fun `TC-AUTH-007-07 replayed key, reused key`() {
        val c = Company()
        val email = newEmail()
        val key = UUID.randomUUID().toString()

        val first: String = c.invite(email, key = key).andExpect(status().isCreated).read("$.id")
        c.invite(email, key = key).andExpect(status().isCreated).andExpect(jsonPath("$.id").value(first))
        c.invite(newEmail(), key = key).expectError(422, "IDEMPOTENCY_KEY_REUSED")

        assertEquals(1, TestMail.to(email).size)
        assertEquals(1, linkHashes(email).size)
        assertEquals(1, auditEvents(c.tenant, "user.invite").size)
    }

    @Test
    fun `TC-AUTH-007-08 no permission, no XSRF header`() {
        val c = Company()
        val email = newEmail()
        val body = """{"name":"Ana","email":"$email","profileId":"${c.viewerProfile}"}"""
        val key = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

        signedIn(c.tenant, "user.read")
            .post("/api/v1/users", body, key)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("user.create"))
        signedIn(c.tenant, "user.create")
            .also { it.sendXsrfHeader = false }
            .post("/api/v1/users", body, key)
            .expectError(403, "CSRF_TOKEN_INVALID")
        assertEquals(0, TestMail.to(email).size)
    }

    @Test
    fun `TC-AUTH-009-02 the new link replaces the old`() {
        val c = Company()
        val email = newEmail()
        val user = c.invited(email)
        val oldToken = invitationToken(email)
        clock.advance(Duration.ofHours(80))
        // Eighty hours end every session (ADR-0006): the administrator signs in again.
        c.admin.signIn(c.adminPerson.email).andExpect(status().isOk)

        c.admin
            .post("/api/v1/users/$user/invitation", null, mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.version").value(2))
            .andExpect(header().string("ETag", "\"2\""))
        val newToken = invitationToken(email)

        accept("""{"token":"$oldToken"}""").expectError(400, "AUTH_LINK_INVALID")
        accept("""{"token":"$newToken"}""").andExpect(status().isOk).andExpect(jsonPath("$.status").value("NEW_PASSWORD_REQUIRED"))
        assertEquals(2, TestMail.to(email).size)
        assertEquals(1, auditEvents(c.tenant, "user.invitation_resend").size)
    }

    @Test
    fun `TC-AUTH-009-03 not pending`() {
        val c = Company()
        val accepted = TestUsers.addUser(TestUsers.createPerson(), c.tenant, c.viewerProfile)
        val inactive = c.invited()
        c.admin.patch("/api/v1/users/$inactive", """{"active":false}""", "\"1\"").andExpect(status().isOk)

        c.admin
            .post("/api/v1/users/$accepted/invitation", null, mapOf("If-Match" to "\"1\""))
            .expectError(409, "AUTH_USER_NOT_PENDING")
            .andExpect(jsonPath("$.params.status").value("ACTIVE"))
        c.admin
            .post("/api/v1/users/$inactive/invitation", null, mapOf("If-Match" to "\"2\""))
            .expectError(409, "AUTH_USER_NOT_PENDING")
            .andExpect(jsonPath("$.params.status").value("INACTIVE"))
    }

    @Test
    fun `TC-AUTH-009-04 stale version, other company, no permission`() {
        val c = Company()
        val b = Company()
        val email = newEmail()
        val user = c.invited(email)
        val ofB = b.invited()

        c.admin.post("/api/v1/users/$user/invitation", null, mapOf("If-Match" to "\"7\"")).expectError(412, "VERSION_CONFLICT")
        c.admin.post("/api/v1/users/$ofB/invitation", null, mapOf("If-Match" to "\"1\"")).expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(c.tenant, "user.read")
            .post("/api/v1/users/$user/invitation", null, mapOf("If-Match" to "\"1\""))
            .expectError(403, "AUTH_FORBIDDEN")
        assertEquals(1, TestMail.to(email).size)
    }
}
