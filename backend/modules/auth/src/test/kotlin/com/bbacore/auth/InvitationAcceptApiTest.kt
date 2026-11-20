package com.bbacore.auth

import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-AUTH-010: accept an invitation. */
class InvitationAcceptApiTest : UserApiTest() {
    private fun status(
        c: Company,
        user: UUID,
    ): String = c.admin.get("/api/v1/users/$user").read("$.status")

    /** The number of rows in the person's password history. */
    private fun history(email: String): Int =
        com.bbacore.testsupport.PostgresTestContainer.ownerConnection().use { connection ->
            connection
                .prepareStatement(
                    "SELECT count(*) FROM auth_password_history h JOIN auth_identity i ON i.id = h.identity_id WHERE i.email = ?",
                ).use {
                    it.setString(1, email)
                    it.executeQuery().use { rows -> rows.next().let { rows.getInt(1) } }
                }
        }

    /** A person with a user in another company, invited to [c]. */
    private fun existingInvitedTo(c: Company): Pair<com.bbacore.testsupport.TestPerson, UUID> {
        val elsewhere = Company()
        val person = TestUsers.createPerson()
        TestUsers.addUser(person, elsewhere.tenant, elsewhere.viewerProfile)
        return person to c.invited(person.email)
    }

    @Test
    fun `TC-AUTH-010-02 the first call uses nothing`() {
        val c = Company("Empresa Acepta ${suffix()}")
        val email = newEmail()
        val user = c.invited(email)
        val token = invitationToken(email)

        repeat(2) {
            accept("""{"token":"$token"}""")
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("NEW_PASSWORD_REQUIRED"))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.tenant.id").value(c.tenant.toString()))
                .andExpect(jsonPath("$.tenant.name").value(org.hamcrest.Matchers.startsWith("Empresa Acepta")))
        }
        assertEquals("PENDING", status(c, user))
    }

    @Test
    fun `TC-AUTH-010-03 set the first password`() {
        val c = Company()
        val email = newEmail()
        val user = c.invited(email)
        val token = invitationToken(email)

        accept("""{"token":"$token","newPassword":"$NEW_PASSWORD"}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ACCEPTED"))

        client().signIn(email, NEW_PASSWORD).andExpect(status().isOk).andExpect(jsonPath("$.me.tenant.id").value(c.tenant.toString()))
        c.admin
            .get("/api/v1/users/$user")
            .andExpect(jsonPath("$.status").value("ACTIVE"))
            .andExpect(jsonPath("$.acceptedAt").isString)
        assertEquals(0, history(email))
        val event = auditEvents(c.tenant, "user.accept").single()
        assertEquals(user, event.actorId)
        assertTrue(!checkNotNull(event.after).contains(NEW_PASSWORD))
        accept("""{"token":"$token"}""").expectError(400, "AUTH_LINK_INVALID")
    }

    @Test
    fun `TC-AUTH-010-04 a person with a password accepts`() {
        val c = Company()
        val (person, user) = existingInvitedTo(c)
        val before = TestUsers.passwordState(person)
        val token = invitationToken(person.email)

        accept("""{"token":"$token"}""").andExpect(jsonPath("$.status").value("CURRENT_PASSWORD_REQUIRED"))
        accept("""{"token":"$token","currentPassword":"${TestUsers.PASSWORD}"}""").andExpect(jsonPath("$.status").value("ACCEPTED"))

        assertEquals(before, TestUsers.passwordState(person))
        assertEquals("ACTIVE", status(c, user))
        client().signIn(person.email, tenantId = c.tenant).andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-010-05 a new password for a person who has one`() {
        val c = Company()
        val (person, user) = existingInvitedTo(c)
        val before = TestUsers.passwordState(person)
        val token = invitationToken(person.email)

        accept("""{"token":"$token","newPassword":"$NEW_PASSWORD"}""").andExpect(jsonPath("$.status").value("CURRENT_PASSWORD_REQUIRED"))

        assertEquals(before, TestUsers.passwordState(person))
        assertEquals("PENDING", status(c, user))
        accept("""{"token":"$token"}""").andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-010-06 links that do not work`() {
        val c = Company()
        val used = newEmail().also { c.invited(it) }
        val usedToken = invitationToken(used)
        accept("""{"token":"$usedToken","newPassword":"$NEW_PASSWORD"}""").andExpect(status().isOk)
        val replaced = newEmail()
        val replacedUser = c.invited(replaced)
        val replacedToken = invitationToken(replaced)
        c.admin.post("/api/v1/users/$replacedUser/invitation", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        val withdrawn = newEmail()
        val withdrawnUser = c.invited(withdrawn)
        val withdrawnToken = invitationToken(withdrawn)
        c.admin.patch("/api/v1/users/$withdrawnUser", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        val expired = newEmail().also { c.invited(it) }
        val expiredToken = invitationToken(expired)
        val resetPerson = TestUsers.createPerson().also { TestUsers.addUser(it, c.tenant, c.viewerProfile) }
        client().post("/api/v1/auth/password-reset", """{"email":"${resetPerson.email}"}""").andExpect(status().isAccepted)
        val resetToken = resetToken(resetPerson.email)

        val answers =
            listOf("sin-token-conocido", usedToken, replacedToken, withdrawnToken, resetToken).map { token ->
                accept("""{"token":"$token"}""").expectError(400, "AUTH_LINK_INVALID").read<Map<String, Any?>>("$") - "traceId"
            }
        clock.advance(AuthPolicy.INVITATION_TTL.plusSeconds(1))
        val late = accept("""{"token":"$expiredToken"}""").expectError(400, "AUTH_LINK_INVALID").read<Map<String, Any?>>("$") - "traceId"
        assertEquals(1, (answers + late).distinct().size)
    }

    @Test
    fun `TC-AUTH-010-07 wrong current password, then the limit`() {
        val c = Company()
        val (person, user) = existingInvitedTo(c)
        val token = invitationToken(person.email)
        val browser = client()

        repeat(4) {
            accept("""{"token":"$token","currentPassword":"$wrongPassword"}""", browser).expectError(422, "AUTH_PASSWORD_INCORRECT")
        }
        accept("""{"token":"$token","currentPassword":"$wrongPassword"}""", browser)
            .expectError(429, "RATE_LIMITED")
            .andExpect(jsonPath("$.params.retryAfterSeconds").isNumber)
        accept("""{"token":"$token","currentPassword":"${TestUsers.PASSWORD}"}""", browser).expectError(429, "RATE_LIMITED")

        // No event in the inviting company: only a person who already had a password can fail here (BR-AUTH-004).
        assertEquals(0, auditEvents(c.tenant, "auth.password_check_failed").size)
        // The sign-in lock is a count of its own (BR-AUTH-008): the same browser still signs in.
        browser.signIn(person.email).andExpect(status().isOk)
        assertEquals("PENDING", status(c, user))
        accept("""{"token":"$token"}""").andExpect(jsonPath("$.status").value("CURRENT_PASSWORD_REQUIRED"))
    }

    @Test
    fun `TC-AUTH-010-08 invalid body`() {
        val c = Company()
        val email = newEmail().also { c.invited(it) }
        val token = invitationToken(email)

        fun refused(
            body: String,
            field: String,
            code: String,
        ) = accept(body)
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[?(@.field == '$field')].code").value(code))

        refused("""{"token":"$token","newPassword":"123456789"}""", "newPassword", "TOO_SHORT")
            .andExpect(jsonPath("$.fieldErrors[0].params.min").value(10))
        refused("""{"token":"$token","newPassword":"${"x".repeat(129)}"}""", "newPassword", "TOO_LONG")
        refused("""{"newPassword":"$NEW_PASSWORD"}""", "token", "REQUIRED")
        refused("""{"token":"$token","newPassword":"$NEW_PASSWORD","currentPassword":"x"}""", "currentPassword", "UNKNOWN_FIELD")
        refused("""{"token":"$token","email":"$email"}""", "email", "UNKNOWN_FIELD")
        accept("""{"token":"$token"}""").andExpect(jsonPath("$.status").value("NEW_PASSWORD_REQUIRED"))
    }

    @Test
    fun `TC-AUTH-010-09 two tabs set a first password at once`() {
        val c = Company()
        val email = newEmail()
        val user = c.invited(email)
        val token = invitationToken(email)
        val passwords = listOf("primera frase larga", "segunda frase larga")
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val answers =
            try {
                passwords
                    .map { password ->
                        val browser = client()
                        pool.submit<Pair<String, String>> {
                            start.await()
                            val result = accept("""{"token":"$token","newPassword":"$password"}""", browser).andReturn().response
                            password to
                                (
                                    if (result.status ==
                                        200
                                    ) {
                                        com.jayway.jsonpath.JsonPath
                                            .read(result.contentAsString, "$.status")
                                    } else {
                                        result.status.toString()
                                    }
                                )
                        }
                    }.also { start.countDown() }
                    .map { it.get(WAIT_SECONDS, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }

        val winner = answers.single { it.second == "ACCEPTED" }.first
        val loser = answers.single { it.second != "ACCEPTED" }
        assertTrue(loser.second in setOf("CURRENT_PASSWORD_REQUIRED", "400"), "$loser")
        client().signIn(email, winner).andExpect(status().isOk)
        client().signIn(email, loser.first).expectError(401, "AUTH_INVALID_CREDENTIALS")
        assertEquals("ACTIVE", status(c, user))
    }

    @Test
    fun `an invitation's user deactivated after the first call is refused at the second`() {
        val c = Company()
        val email = newEmail()
        val user = c.invited(email)
        val token = invitationToken(email)
        accept("""{"token":"$token"}""").andExpect(status().isOk)
        TestTenants.asOwner(c.tenant) {
            it.createStatement().use { s ->
                s.executeUpdate("UPDATE app_user SET active = false WHERE id = '$user'")
            }
        }

        accept("""{"token":"$token","newPassword":"$NEW_PASSWORD"}""").expectError(400, "AUTH_LINK_INVALID")
        assertNull(TestUsers.passwordState(com.bbacore.testsupport.TestPerson(identity(c, user), email)).first)
    }

    private fun identity(
        c: Company,
        user: UUID,
    ): UUID = TestTenants.query(c.tenant, "SELECT identity_id FROM app_user WHERE id = ?", user).single()["identity_id"] as UUID

    private companion object {
        const val WAIT_SECONDS = 30L
    }
}
