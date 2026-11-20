package com.bbacore.auth

import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-AUTH-001: Sign in. Lockout cases are in [SignInLockoutApiTest]. */
class SignInApiTest : AuthApiTest() {
    @Test
    fun `TC-AUTH-001-02 cookies and body`() {
        val tenant = TestTenants.create("Empresa Uno")
        val person = TestUsers.createPerson()
        val profile = TestUsers.createProfile(tenant, "CONTADOR", "probe.read")
        val user = TestUsers.addUser(person, tenant, profile, name = "Ana Contadora")
        val client = client()

        val response =
            client
                .signIn(person.email)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("SIGNED_IN"))
                .andExpect(jsonPath("$.tenants").value(null as Any?))
                .andExpect(jsonPath("$.me.user.id").value(user.toString()))
                .andExpect(jsonPath("$.me.user.email").value(person.email))
                .andExpect(jsonPath("$.me.user.name").value("Ana Contadora"))
                .andExpect(jsonPath("$.me.tenant.id").value(tenant.toString()))
                .andExpect(jsonPath("$.me.tenant.name").value("Empresa Uno"))
                .andExpect(jsonPath("$.me.profile.code").value("CONTADOR"))
                .andExpect(jsonPath("$.me.permissions[0]").value("probe.read"))
                .andExpect(jsonPath("$.me.session.idleExpiresAt").exists())
                .andExpect(jsonPath("$.me.session.absoluteExpiresAt").exists())

        val cookies = response.setCookies()
        val access = cookies.single { it.startsWith("bba_access=") }
        val refresh = cookies.single { it.startsWith("bba_refresh=") }
        listOf(access, refresh).forEach {
            assertTrue(it.contains("HttpOnly"), it)
            assertTrue(it.contains("SameSite=Lax"), it)
        }
        assertTrue(access.contains("Path=/api/v1;"), access)
        assertTrue(refresh.contains("Path=/api/v1/auth/refresh;"), refresh)
        // No token in the body: tokens start with the base64 of a JSON header.
        assertFalse(response.body().contains("eyJ"))
    }

    @Test
    fun `TC-AUTH-001-03 email is trimmed and case-insensitive`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createPerson("ana-${UUID.randomUUID()}@example.test")
        val user = TestUsers.addUser(person, tenant)

        client()
            .signIn("  ${person.email.uppercase()} ")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.me.user.id").value(user.toString()))
    }

    @Test
    fun `TC-AUTH-001-05 the refusals are identical`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()
        val known = TestUsers.createPerson().also { TestUsers.addUser(it, tenantA) }
        val inactive = TestUsers.createPerson().also { TestUsers.addUser(it, tenantA, active = false) }
        // A person invited who never set a password (UC-AUTH-007). Their user is made accepted here on purpose, so the empty
        // hash itself is what refuses, not the pending membership: it must answer like a wrong password, never a 500.
        val invited = TestUsers.createPersonWithoutPassword().also { TestUsers.addUser(it, tenantA) }

        val refusals =
            listOf(
                client().signIn("nadie-${UUID.randomUUID()}@example.test"),
                client().signIn(known.email, wrongPassword),
                client().signIn(inactive.email),
                client().signIn(known.email, tenantId = tenantB),
                client().signIn(known.email, tenantId = UUID.randomUUID()),
                client().signIn(invited.email, TestUsers.PASSWORD),
            ).map { it.andReturn().response }

        refusals.forEach { response ->
            assertEquals(401, response.status)
            assertEquals(
                "AUTH_INVALID_CREDENTIALS",
                com.jayway.jsonpath.JsonPath
                    .read<String>(response.contentAsString, "$.code"),
            )
        }
        val traceId = Regex("\"traceId\":\"[0-9a-f]{32}\"")
        assertEquals(1, refusals.map { it.contentAsString.replace(traceId, "") }.distinct().size)
        assertEquals(1, refusals.map { it.headerNames.sorted() }.distinct().size, "same headers in every refusal")
        refusals.forEach { assertTrue(it.getHeaders("Set-Cookie").isEmpty(), "no cookie is set") }
    }

    @Test
    fun `TC-AUTH-001-12 audit of success`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createPerson()
        val user = TestUsers.addUser(person, tenant)
        val client = client().apply { extraHeaders["User-Agent"] = "PruebaNavegador/1.0" }

        client.signIn(person.email).andExpect(status().isOk)

        val event = auditEvents(tenant, "auth.sign_in").single()
        val session = sessions(tenant).single()
        assertEquals("USER", event.actorType)
        assertEquals(user, event.actorId)
        assertEquals("auth_session", event.entityType)
        assertEquals(session["id"], event.entityId)
        assertEquals(client.address, event.ip)
        assertEquals("PruebaNavegador/1.0", event.userAgent)
        assertNull(event.before)
        assertNull(event.after)
    }

    @Test
    fun `TC-AUTH-001-14 missing field`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createPerson().also { TestUsers.addUser(it, tenant) }
        val client = client()

        repeat(6) {
            client
                .post("/api/v1/auth/sign-in", """{"email":"${person.email}"}""")
                .expectError(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors.length()").value(1))
                .andExpect(jsonPath("$.fieldErrors[0].field").value("password"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        }

        // The six invalid requests were not counted as failures: the next refusal is a plain 401, not a lock.
        client.signIn(person.email, wrongPassword).expectError(401, "AUTH_INVALID_CREDENTIALS")
    }

    @Test
    fun `TC-AUTH-001-15 missing XSRF header`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createPerson().also { TestUsers.addUser(it, tenant) }
        val client = client().apply { sendXsrfHeader = false }

        repeat(6) { client.signIn(person.email).expectError(403, "CSRF_TOKEN_INVALID") }

        assertEquals(0, sessions(tenant).size)
        client.sendXsrfHeader = true
        client.signIn(person.email, wrongPassword).expectError(401, "AUTH_INVALID_CREDENTIALS")
    }

    @Test
    fun `TC-AUTH-001-16 several companies - the chooser is required`() {
        val tenantB = TestTenants.create("Beta ${UUID.randomUUID()}")
        val tenantA = TestTenants.create("Alfa ${UUID.randomUUID()}")
        val person = TestUsers.createPerson()
        TestUsers.addUser(person, tenantA)
        TestUsers.addUser(person, tenantB)
        val client = client()
        client.failSignIn(person.email, 4)

        val response =
            client
                .signIn(person.email)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.status").value("TENANT_SELECTION_REQUIRED"))
                .andExpect(jsonPath("$.me").value(null as Any?))
                .andExpect(jsonPath("$.tenants.length()").value(2))
                .andExpect(jsonPath("$.tenants[0].id").value(tenantA.toString()))
                .andExpect(jsonPath("$.tenants[1].id").value(tenantB.toString()))

        assertTrue(response.setCookies().isEmpty(), "no cookie")
        listOf(tenantA, tenantB).forEach {
            assertEquals(0, sessions(it).size, "no session")
            assertEquals(0, auditEvents(it, "auth.sign_in").size, "no audit event")
        }
        // The right password did not forget the four failures of the address: the next wrong one is the fifth.
        client.signIn(person.email, wrongPassword).expectError(429, "AUTH_ACCOUNT_LOCKED")
    }

    @Test
    fun `TC-AUTH-001-17 several companies - enter the chosen one`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()
        val person = TestUsers.createPerson()
        TestUsers.addUser(person, tenantA, TestUsers.createProfile(tenantA, "AUDITOR", "probe.read"))
        val userB = TestUsers.addUser(person, tenantB, TestUsers.createProfile(tenantB, "CONTADOR", "probe.read", "probe.write"))

        client()
            .signIn(person.email, tenantId = tenantB)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("SIGNED_IN"))
            .andExpect(jsonPath("$.me.tenant.id").value(tenantB.toString()))
            .andExpect(jsonPath("$.me.user.id").value(userB.toString()))
            .andExpect(jsonPath("$.me.profile.code").value("CONTADOR"))
            .andExpect(jsonPath("$.me.permissions.length()").value(2))

        // The session row exists under tenant B and is invisible under tenant A.
        assertEquals(1, sessions(tenantB).size)
        assertEquals(0, sessions(tenantA).size)
        assertEquals(1, auditEvents(tenantB, "auth.sign_in").size)
        assertEquals(0, auditEvents(tenantA, "auth.sign_in").size)
    }

    @Test
    fun `TC-AUTH-001-19 inactive in one of two companies`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()
        val person = TestUsers.createPerson()
        TestUsers.addUser(person, tenantA)
        TestUsers.addUser(person, tenantB, active = false)

        client()
            .signIn(person.email)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("SIGNED_IN"))
            .andExpect(jsonPath("$.me.tenant.id").value(tenantA.toString()))
        client().signIn(person.email, tenantId = tenantB).expectError(401, "AUTH_INVALID_CREDENTIALS")
    }

    @Test
    fun `TC-AUTH-001-21 failure of a person in two companies`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()
        val person = TestUsers.createPerson()
        val userA = TestUsers.addUser(person, tenantA)
        val userB = TestUsers.addUser(person, tenantB)

        client().signIn(person.email, wrongPassword).expectError(401, "AUTH_INVALID_CREDENTIALS")

        val inA = auditEvents(tenantA, "auth.sign_in_failed").single()
        val inB = auditEvents(tenantB, "auth.sign_in_failed").single()
        assertEquals("SYSTEM", inA.actorType)
        assertEquals("app_user", inA.entityType)
        assertEquals(userA, inA.entityId)
        assertEquals(userB, inB.entityId)
        assertTrue(inA.after!!.contains("WRONG_PASSWORD"), inA.after)
    }

    @Test
    fun `TC-AUTH-001-22 user without a profile`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createPerson().also { TestUsers.addUser(it, tenant, profileId = null) }
        val client = client()

        client
            .signIn(person.email)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.me.profile").value(null as Any?))
            .andExpect(jsonPath("$.me.permissions.length()").value(0))

        client
            .get("/api/v1/probe")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("probe.read"))
    }

    @Test
    fun `TC-AUTH-001-23 signing in again replaces the session`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()
        val person = TestUsers.createPerson()
        TestUsers.addUser(person, tenantA)
        TestUsers.addUser(person, tenantB)
        val client = client()
        client.signIn(person.email, tenantId = tenantA).andExpect(status().isOk)
        val refreshTokenOfA = client.cookie("bba_refresh")!!

        client
            .signIn(person.email, tenantId = tenantB)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.me.tenant.id").value(tenantB.toString()))

        assertEquals("REPLACED", sessions(tenantA).single()["revoked_reason"])
        assertNull(sessions(tenantB).single()["revoked_reason"])
        assertEquals(1, auditEvents(tenantA, "auth.session_revoked").size)
        val oldBrowser = client().apply { setCookie("bba_refresh", refreshTokenOfA, "/api/v1/auth/refresh") }
        oldBrowser.post("/api/v1/auth/refresh").expectError(401, "AUTH_SESSION_EXPIRED")
    }

    @Test
    fun `TC-AUTH-001-24 unknown field`() {
        client()
            .post("/api/v1/auth/sign-in", """{"email":"a@example.test","password":"x","role":"ADMIN"}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors.length()").value(1))
            .andExpect(jsonPath("$.fieldErrors[0].field").value("role"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
    }

    @Test
    fun `UC-AUTH-001 E4 too long, wrong type and a tenant id that is not a UUID`() {
        client()
            .post("/api/v1/auth/sign-in", """{"email":"${"a".repeat(255)}","password":123,"tenantId":"abc"}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[?(@.field=='email')].code").value("TOO_LONG"))
            .andExpect(jsonPath("$.fieldErrors[?(@.field=='email')].params.max").value(254))
            .andExpect(jsonPath("$.fieldErrors[?(@.field=='password')].code").value("INVALID_FORMAT"))
            .andExpect(jsonPath("$.fieldErrors[?(@.field=='tenantId')].code").value("INVALID_FORMAT"))
    }
}
