package com.bbacore.auth

import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestMail
import com.bbacore.testsupport.TestPerson
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.Instant

/** UC-AUTH-011, UC-AUTH-012, UC-AUTH-013: a password reset by a link the person asks for, and a change while signed in. */
class PasswordApiTest : UserApiTest() {
    private fun askReset(
        email: String,
        browser: TestClient = client(),
    ): ResultActions = browser.post("/api/v1/auth/password-reset", """{"email":"$email"}""")

    private fun confirm(
        token: String,
        password: String,
    ): ResultActions = client().post("/api/v1/auth/password-reset/confirm", """{"token":"$token","newPassword":"$password"}""")

    private fun change(
        browser: TestClient,
        current: String,
        new: String,
    ): ResultActions = browser.post("/api/v1/me/password", """{"currentPassword":"$current","newPassword":"$new"}""")

    /** A person with an active user in each of [companies]. */
    private fun personIn(vararg companies: Company): TestPerson =
        TestUsers.createPerson().also { person -> companies.forEach { TestUsers.addUser(person, it.tenant, it.viewerProfile) } }

    private fun resetExpiry(email: String): Instant =
        PostgresTestContainer.ownerConnection().use { connection ->
            connection
                .prepareStatement(
                    "SELECT l.expires_at FROM auth_link_token l JOIN auth_identity i ON i.id = l.identity_id " +
                        "WHERE i.email = ? AND l.kind = 'RESET' ORDER BY l.created_at DESC LIMIT 1",
                ).use {
                    it.setString(1, email)
                    it.executeQuery().use { rows -> rows.next().let { rows.getTimestamp(1).toInstant() } }
                }
        }

    /** Sets the person's password to each of [passwords] in turn, the last one becoming the current one. */
    private fun setPasswords(
        person: TestPerson,
        vararg passwords: String,
    ) {
        var current = TestUsers.PASSWORD
        for (next in passwords) {
            val browser = client().also { it.signIn(person.email, current).andExpect(status().isOk) }
            change(browser, current, next).andExpect(status().isNoContent)
            current = next
        }
    }

    @Test
    fun `TC-AUTH-011-02 a registered person`() {
        val a = Company()
        val b = Company()
        val person = personIn(a, b)

        askReset(person.email).andExpect(status().isAccepted)

        val mail = TestMail.last(person.email)
        assertEquals("auth/password-reset", mail.template)
        assertEquals(null, mail.tenantId)
        val token = resetToken(person.email)
        assertTrue(Duration.between(clock.instant(), resetExpiry(person.email)).minus(AuthPolicy.RESET_TTL).abs() < Duration.ofMinutes(1))
        for (c in listOf(a, b)) {
            val event = auditEvents(c.tenant, "auth.password_reset_requested").single()
            assertEquals("SYSTEM", event.actorType)
            assertTrue((event.after ?: "").let { !it.contains(token) })
        }
    }

    @Test
    fun `TC-AUTH-011-03 the same answer for nobody`() {
        val c = Company()
        val invited = newEmail().also { c.invited(it) }
        val inactive = TestUsers.createPerson().also { TestUsers.addUser(it, c.tenant, c.viewerProfile, active = false) }
        val registered = personIn(c)
        val invitationsBefore = TestMail.to(invited).size

        val answers =
            listOf(newEmail(), invited, inactive.email, registered.email).map { email ->
                askReset(email)
                    .andExpect(status().isAccepted)
                    .andReturn()
                    .response
                    .let { it.status to it.contentAsString }
            }

        assertEquals(1, answers.distinct().size)
        assertEquals(invitationsBefore, TestMail.to(invited).size)
        assertEquals(0, TestMail.to(inactive.email).size)
        assertEquals(1, TestMail.to(registered.email).size)
    }

    @Test
    fun `TC-AUTH-011-04 per-person limit`() {
        val c = Company()
        val person = personIn(c)

        repeat(4) { askReset(person.email).andExpect(status().isAccepted) }
        assertEquals(3, TestMail.to(person.email).size)
        clock.advance(Duration.ofMinutes(61))
        askReset(person.email).andExpect(status().isAccepted)

        val mails = TestMail.to(person.email)
        assertEquals(4, mails.size)
        confirm(mails[2].token("/restablecer"), NEW_PASSWORD).expectError(400, "AUTH_LINK_INVALID")
        confirm(mails[3].token("/restablecer"), NEW_PASSWORD).andExpect(status().isNoContent)
    }

    @Test
    fun `TC-AUTH-011-05 per-address limit`() {
        val c = Company()
        val person = personIn(c)
        val browser = client()

        repeat(5) { askReset(newEmail(), browser).andExpect(status().isAccepted) }
        askReset(newEmail(), browser).expectError(429, "RATE_LIMITED").andExpect(header().exists("Retry-After"))

        browser.signIn(person.email).andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-011-06 a new link replaces the previous one`() {
        val c = Company()
        val person = personIn(c)

        askReset(person.email).andExpect(status().isAccepted)
        val first = resetToken(person.email)
        askReset(person.email).andExpect(status().isAccepted)
        val second = resetToken(person.email)

        confirm(first, NEW_PASSWORD).expectError(400, "AUTH_LINK_INVALID")
        confirm(second, NEW_PASSWORD).andExpect(status().isNoContent)
    }

    @Test
    fun `TC-AUTH-011-07 invalid body, no XSRF header`() {
        val browser = client()
        browser
            .post("/api/v1/auth/password-reset", "{}")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("email"))
        browser
            .post("/api/v1/auth/password-reset", """{"email":"${newEmail()}","tenantId":null}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        browser
            .also { it.sendXsrfHeader = false }
            .post("/api/v1/auth/password-reset", """{"email":"${newEmail()}"}""")
            .expectError(403, "CSRF_TOKEN_INVALID")
        // None of the three counted: five more requests still pass.
        val again = client()
        repeat(5) { askReset(newEmail(), again).andExpect(status().isAccepted) }
    }

    @Test
    fun `TC-AUTH-012-02 reset ends every session`() {
        val a = Company()
        val b = Company()
        val person = personIn(a, b)
        val inA = client().also { it.signIn(person.email, tenantId = a.tenant).andExpect(status().isOk) }
        val inB = client().also { it.signIn(person.email, tenantId = b.tenant).andExpect(status().isOk) }
        askReset(person.email).andExpect(status().isAccepted)
        val token = resetToken(person.email)

        confirm(token, NEW_PASSWORD).andExpect(status().isNoContent)

        client().signIn(person.email).expectError(401, "AUTH_INVALID_CREDENTIALS")
        client().signIn(person.email, NEW_PASSWORD, a.tenant).andExpect(status().isOk)
        inA.post("/api/v1/auth/refresh").expectError(401, "AUTH_SESSION_EXPIRED")
        inB.post("/api/v1/auth/refresh").expectError(401, "AUTH_SESSION_EXPIRED")
        for (c in listOf(a, b)) {
            val event = auditEvents(c.tenant, "auth.password_reset").single()
            assertTrue(checkNotNull(event.after).contains("\"sessionsEnded\": 1"), event.after)
        }
        confirm(token, "otra frase muy larga").expectError(400, "AUTH_LINK_INVALID")
    }

    @Test
    fun `TC-AUTH-012-03 links that do not work`() {
        val c = Company()
        val person = personIn(c)
        askReset(person.email).andExpect(status().isAccepted)
        val replaced = resetToken(person.email)
        askReset(person.email).andExpect(status().isAccepted)
        val used = resetToken(person.email)
        confirm(used, NEW_PASSWORD).andExpect(status().isNoContent)
        val invitee = newEmail().also { c.invited(it) }
        val invitation = invitationToken(invitee)
        val other = personIn(c)
        askReset(other.email).andExpect(status().isAccepted)
        val expired = resetToken(other.email)

        val answers =
            listOf("desconocido", replaced, used, invitation).map {
                confirm(it, "otra frase muy larga").expectError(400, "AUTH_LINK_INVALID").read<Map<String, Any?>>("$") - "traceId"
            }
        clock.advance(AuthPolicy.RESET_TTL.plusSeconds(1))
        val late = confirm(expired, "otra frase muy larga").expectError(400, "AUTH_LINK_INVALID").read<Map<String, Any?>>("$") - "traceId"
        assertEquals(1, (answers + late).distinct().size)
        client().signIn(other.email).andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-012-04 password history`() {
        val c = Company()
        val person = personIn(c)
        val p = (1..6).map { "contraseña número $it" }
        setPasswords(person, *p.toTypedArray()) // P6 is current; P2 to P5 are the history

        askReset(person.email).andExpect(status().isAccepted)
        val token = resetToken(person.email)
        confirm(token, p[5]).expectError(422, "AUTH_PASSWORD_REUSED").andExpect(jsonPath("$.params.history").value(5))
        confirm(token, p[1]).expectError(422, "AUTH_PASSWORD_REUSED")
        confirm(token, p[0]).andExpect(status().isNoContent)
    }

    @Test
    fun `TC-AUTH-012-05 invalid body, no XSRF header`() {
        val c = Company()
        val person = personIn(c)
        askReset(person.email).andExpect(status().isAccepted)
        val token = resetToken(person.email)

        fun refused(
            body: String,
            field: String,
            code: String,
        ) = client()
            .post("/api/v1/auth/password-reset/confirm", body)
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[?(@.field == '$field')].code").value(code))
        refused("""{"token":"$token","newPassword":"123456789"}""", "newPassword", "TOO_SHORT")
        refused("""{"token":"$token","newPassword":"${"x".repeat(129)}"}""", "newPassword", "TOO_LONG")
        refused("""{"newPassword":"$NEW_PASSWORD"}""", "token", "REQUIRED")
        refused("""{"token":"$token","newPassword":"$NEW_PASSWORD","email":"x"}""", "email", "UNKNOWN_FIELD")
        client()
            .also { it.sendXsrfHeader = false }
            .post("/api/v1/auth/password-reset/confirm", """{"token":"$token","newPassword":"$NEW_PASSWORD"}""")
            .expectError(403, "CSRF_TOKEN_INVALID")
        confirm(token, NEW_PASSWORD).andExpect(status().isNoContent)
    }

    @Test
    fun `TC-AUTH-012-06 a pending invitation reveals nothing in the inviting company's log`() {
        val a = Company()
        val b = Company()
        val person = personIn(b)
        a.invited(person.email) // pending in A
        askReset(person.email).andExpect(status().isAccepted)

        confirm(resetToken(person.email), NEW_PASSWORD).andExpect(status().isNoContent)
        val browser = client().also { it.signIn(person.email, NEW_PASSWORD).andExpect(status().isOk) }
        change(browser, NEW_PASSWORD, "otra frase muy larga").andExpect(status().isNoContent)

        for (action in listOf("auth.password_reset_requested", "auth.password_reset", "auth.password_change")) {
            assertEquals(0, auditEvents(a.tenant, action).size, action)
            assertEquals(1, auditEvents(b.tenant, action).size, action)
        }
    }

    @Test
    fun `TC-AUTH-013-02 other sessions end, this one stays`() {
        val a = Company()
        val b = Company()
        val person = personIn(a, b)
        val first = client().also { it.signIn(person.email, tenantId = a.tenant).andExpect(status().isOk) }
        val second = client().also { it.signIn(person.email, tenantId = a.tenant).andExpect(status().isOk) }
        val inB = client().also { it.signIn(person.email, tenantId = b.tenant).andExpect(status().isOk) }

        change(first, TestUsers.PASSWORD, NEW_PASSWORD).andExpect(status().isNoContent)

        first.get("/api/v1/me").andExpect(status().isOk)
        first.post("/api/v1/auth/refresh").andExpect(status().isNoContent)
        second.post("/api/v1/auth/refresh").expectError(401, "AUTH_SESSION_EXPIRED")
        inB.post("/api/v1/auth/refresh").expectError(401, "AUTH_SESSION_EXPIRED")
        for (c in listOf(a, b)) {
            assertTrue(checkNotNull(auditEvents(c.tenant, "auth.password_change").single().after).contains("\"sessionsEnded\": 1"))
        }
        client().signIn(person.email, tenantId = a.tenant).expectError(401, "AUTH_INVALID_CREDENTIALS")
    }

    @Test
    fun `TC-AUTH-013-03 wrong current password, then the limit`() {
        val c = Company()
        val person = personIn(c)
        val browser = client().also { it.signIn(person.email).andExpect(status().isOk) }

        repeat(4) { change(browser, wrongPassword, NEW_PASSWORD).expectError(422, "AUTH_PASSWORD_INCORRECT") }
        change(browser, wrongPassword, NEW_PASSWORD).expectError(429, "RATE_LIMITED")
        change(browser, TestUsers.PASSWORD, NEW_PASSWORD).expectError(429, "RATE_LIMITED")

        assertEquals(5, auditEvents(c.tenant, "auth.password_check_failed").size)
        browser.signIn(person.email).andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-013-04 policy`() {
        val c = Company()
        val person = personIn(c)
        val p = (1..5).map { "clave anterior número $it" }
        setPasswords(person, *p.toTypedArray())
        val browser = client().also { it.signIn(person.email, p[4]).andExpect(status().isOk) }

        change(browser, p[4], p[4]).expectError(422, "AUTH_PASSWORD_REUSED")
        change(browser, p[4], p[0]).expectError(422, "AUTH_PASSWORD_REUSED")
        change(
            browser,
            p[4],
            "123456789",
        ).expectError(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_SHORT"))
        browser.get("/api/v1/me").andExpect(status().isOk)
        client().signIn(person.email, p[4]).andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-013-05 a live reset link ends`() {
        val c = Company()
        val person = personIn(c)
        askReset(person.email).andExpect(status().isAccepted)
        val token = resetToken(person.email)
        val browser = client().also { it.signIn(person.email).andExpect(status().isOk) }

        change(browser, TestUsers.PASSWORD, NEW_PASSWORD).andExpect(status().isNoContent)
        confirm(token, "otra frase muy larga").expectError(400, "AUTH_LINK_INVALID")
    }

    @Test
    fun `TC-AUTH-013-06 no session, no XSRF header`() {
        val c = Company()
        val person = personIn(c)
        client()
            .post(
                "/api/v1/me/password",
                """{"currentPassword":"x","newPassword":"$NEW_PASSWORD"}""",
            ).expectError(401, "AUTH_UNAUTHENTICATED")
        client()
            .also { it.signIn(person.email).andExpect(status().isOk) }
            .also { it.sendXsrfHeader = false }
            .post("/api/v1/me/password", """{"currentPassword":"${TestUsers.PASSWORD}","newPassword":"$NEW_PASSWORD"}""")
            .expectError(403, "CSRF_TOKEN_INVALID")
    }
}
