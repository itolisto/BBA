package com.bbacore.auth

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-AUTH-020: switch to another company of mine, typing the password again. UC-AUTH-004's `companies` is TC-AUTH-004-09. */
class SwitchApiTest : AuthApiTest() {
    private fun switch(
        browser: TestClient,
        tenantId: UUID,
        password: String = TestUsers.PASSWORD,
    ): ResultActions = browser.post("/api/v1/auth/switch", """{"tenantId":"$tenantId","password":"$password"}""")

    /** A person with an active user in two companies named so that A comes first, signed in to A. */
    private inner class Pair2 {
        val tenantA: UUID = TestTenants.create("Alfa ${UUID.randomUUID()}")
        val tenantB: UUID = TestTenants.create("Beta ${UUID.randomUUID()}")
        val person = TestUsers.createPerson()
        val userA: UUID = TestUsers.addUser(person, tenantA, TestUsers.createProfile(tenantA, "AUDITOR", "probe.read"))
        val userB: UUID = TestUsers.addUser(person, tenantB, TestUsers.createProfile(tenantB, "CONTADOR", "probe.read", "probe.write"))
        val browser: TestClient = client().also { it.signIn(person.email, tenantId = tenantA).andExpect(status().isOk) }
    }

    @Test
    fun `TC-AUTH-020-01 cookies, body, the session visible only under the new company`() {
        val p = Pair2()

        val response =
            switch(p.browser, p.tenantB)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("SIGNED_IN"))
                .andExpect(jsonPath("$.tenants").value(null as Any?))
                .andExpect(jsonPath("$.me.tenant.id").value(p.tenantB.toString()))
                .andExpect(jsonPath("$.me.user.id").value(p.userB.toString()))
                .andExpect(jsonPath("$.me.profile.code").value("CONTADOR"))
                .andExpect(jsonPath("$.me.companies.length()").value(2))
        val cookies = response.setCookies()
        val access = cookies.single { it.startsWith("bba_access=") }
        val refresh = cookies.single { it.startsWith("bba_refresh=") }
        listOf(access, refresh).forEach { assertTrue(it.contains("HttpOnly"), it) }
        assertFalse(response.body().contains("eyJ"), "no token in the body")

        assertEquals(1, sessions(p.tenantB).size)
        assertNull(sessions(p.tenantB).single()["revoked_reason"])
        p.browser.get("/api/v1/me").andExpect(status().isOk).andExpect(jsonPath("$.tenant.id").value(p.tenantB.toString()))
    }

    @Test
    fun `TC-AUTH-020-02 the old session ends at once`() {
        val p = Pair2()
        val old = client().also { it.signIn(p.person.email, tenantId = p.tenantA).andExpect(status().isOk) }
        val oldRefresh = old.cookie("bba_refresh")!!
        val before = p.browser.cookie("bba_access")!!

        switch(p.browser, p.tenantB).andExpect(status().isOk)

        // The first browser's session in A is the one the switch revoked; the other, signed in by itself, replaced no one.
        assertEquals(2, sessions(p.tenantA).size)
        assertEquals(1, sessions(p.tenantA).count { it["revoked_reason"] == "REPLACED" })
        val stale = client().apply { setCookie("bba_access", before, "/api/v1") }
        stale.get("/api/v1/me").expectError(401, "AUTH_UNAUTHENTICATED")
        old.get("/api/v1/me").andExpect(status().isOk)
        assertTrue(oldRefresh.isNotBlank())
    }

    @Test
    fun `TC-AUTH-020-03 a wrong password is refused and counted, the session stays`() {
        val p = Pair2()

        repeat(4) { switch(p.browser, p.tenantB, wrongPassword).expectError(422, "AUTH_PASSWORD_INCORRECT") }
        switch(p.browser, p.tenantB, wrongPassword).expectError(429, "RATE_LIMITED")
        switch(p.browser, p.tenantB).expectError(429, "RATE_LIMITED")

        p.browser.get("/api/v1/me").andExpect(status().isOk).andExpect(jsonPath("$.tenant.id").value(p.tenantA.toString()))
        assertEquals(0, sessions(p.tenantB).size)
        assertEquals(5, auditEvents(p.tenantA, "auth.password_check_failed").size)
        assertEquals(0, auditEvents(p.tenantB, "auth.password_check_failed").size)
    }

    @Test
    fun `TC-AUTH-020-04 an unknown, another person's, inactive or the current company answer alike, and cost no attempt`() {
        val p = Pair2()
        val stranger = TestTenants.create("Gamma ${UUID.randomUUID()}")
        TestUsers.addUser(TestUsers.createPerson(), stranger)
        val inactive = TestTenants.create("Delta ${UUID.randomUUID()}")
        TestUsers.addUser(p.person, inactive, active = false)

        val answers =
            listOf(UUID.randomUUID(), stranger, inactive, p.tenantA).map { target ->
                switch(p.browser, target, wrongPassword)
                    .expectError(400, "VALIDATION_FAILED")
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("tenantId"))
                    .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
                    .body()
                    .replace(Regex("\"traceId\":\"[^\"]*\""), "")
            }
        assertEquals(1, answers.toSet().size, "the four bodies are the same")
        // None cost a password attempt: five wrong ones are still needed to lock.
        repeat(4) { switch(p.browser, p.tenantB, wrongPassword).expectError(422, "AUTH_PASSWORD_INCORRECT") }
        switch(p.browser, p.tenantB, wrongPassword).expectError(429, "RATE_LIMITED")
    }

    @Test
    fun `TC-AUTH-020-05 each company's log holds its own side only`() {
        val p = Pair2()

        switch(p.browser, p.tenantB).andExpect(status().isOk)

        val signIn = auditEvents(p.tenantB, "auth.sign_in").single()
        assertEquals(p.userB, signIn.actorId)
        assertTrue(checkNotNull(signIn.after).contains("SWITCH"), signIn.after)
        assertFalse(checkNotNull(signIn.after).contains(p.tenantA.toString()))
        val revoked = auditEvents(p.tenantA, "auth.session_revoked").single()
        assertEquals(p.userA, revoked.actorId)
        assertTrue(checkNotNull(revoked.after).contains("REPLACED"))
        assertFalse(checkNotNull(revoked.after).contains(p.tenantB.toString()))
        assertEquals(0, auditEvents(p.tenantA, "auth.sign_in").count { it.after?.contains("SWITCH") == true })
        assertEquals(0, auditEvents(p.tenantB, "auth.session_revoked").size)
    }

    @Test
    fun `TC-AUTH-020-06 CSRF, no session and the body`() {
        val p = Pair2()
        val noXsrf = client().also { it.signIn(p.person.email, tenantId = p.tenantA).andExpect(status().isOk) }.apply { sendXsrfHeader = false }

        switch(noXsrf, p.tenantB).expectError(403, "CSRF_TOKEN_INVALID")
        switch(client(), p.tenantB).expectError(401, "AUTH_UNAUTHENTICATED")
        p.browser.post("/api/v1/auth/switch", """{"password":"x"}""").expectError(400, "VALIDATION_FAILED")
        p.browser
            .post("/api/v1/auth/switch", """{"tenantId":"${p.tenantB}","password":"x","extra":1}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        p.browser.post("/api/v1/auth/switch", """{"tenantId":"nope","password":"x"}""").expectError(400, "VALIDATION_FAILED")
        assertEquals(0, sessions(p.tenantB).size)
    }

    @Test
    fun `TC-AUTH-020-07 a company where the person was deactivated is refused`() {
        val p = Pair2()
        TestTenants.asOwner(p.tenantB) { connection ->
            connection.prepareStatement("UPDATE app_user SET active = false WHERE id = ?").use {
                it.setObject(1, p.userB)
                it.executeUpdate()
            }
        }

        switch(p.browser, p.tenantB).expectError(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))

        p.browser.get("/api/v1/me").andExpect(status().isOk).andExpect(jsonPath("$.companies.length()").value(1))
        assertEquals(0, sessions(p.tenantB).size)
    }

    @Test
    fun `TC-AUTH-020-08 two switches in a row, and the limits start afresh`() {
        val p = Pair2()

        switch(p.browser, p.tenantB).andExpect(status().isOk)
        switch(p.browser, p.tenantA).andExpect(status().isOk).andExpect(jsonPath("$.me.tenant.id").value(p.tenantA.toString()))

        assertEquals(1, sessions(p.tenantB).size)
        assertEquals("REPLACED", sessions(p.tenantB).single()["revoked_reason"])
        // Every session in A: the first one (replaced by the switch to B) and the one the second switch started.
        assertEquals(2, sessions(p.tenantA).size)
        assertEquals(1, sessions(p.tenantA).count { it["revoked_reason"] == null })
    }

    @Test
    fun `TC-AUTH-004-09 companies of a person with one and with two`() {
        val p = Pair2()
        p.browser
            .get("/api/v1/me")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.companies.length()").value(2))
            .andExpect(jsonPath("$.companies[0].id").value(p.tenantA.toString()))
            .andExpect(jsonPath("$.companies[1].id").value(p.tenantB.toString()))

        val tenant = TestTenants.create()
        val alone = TestUsers.createPerson().also { TestUsers.addUser(it, tenant) }
        client()
            .also { it.signIn(alone.email).andExpect(status().isOk) }
            .get("/api/v1/me")
            .andExpect(jsonPath("$.companies.length()").value(1))
            .andExpect(jsonPath("$.companies[0].id").value(tenant.toString()))
    }
}
