package com.bbacore.auth

import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-AUTH-008: change a user's name, profile or active flag. */
class UserUpdateApiTest : UserApiTest() {
    private fun permissionVersion(
        c: Company,
        user: java.util.UUID,
    ): Long =
        (
            TestTenants
                .query(
                    c.tenant,
                    "SELECT permission_version FROM app_user WHERE id = ?",
                    user,
                ).single()["permission_version"] as Number
        ).toLong()

    @Test
    fun `TC-AUTH-008-02 change name and profile`() {
        val c = Company()
        val reader = TestUsers.createProfile(c.tenant, "LECTOR_${suffix()}", "user.read", "profile.read")
        val person = TestUsers.createPerson()
        val user = TestUsers.addUser(person, c.tenant, c.viewerProfile, name = "Antes")
        val browser = client().also { it.signIn(person.email).andExpect(status().isOk) }
        val before = permissionVersion(c, user)

        c.admin
            .patch("/api/v1/users/$user", """{"name":"Después","profileId":"$reader"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.name").value("Después"))
            .andExpect(jsonPath("$.profile.id").value(reader.toString()))
            .andExpect(jsonPath("$.updatedBy").value(c.adminId.toString()))

        browser.get("/api/v1/me").andExpect(jsonPath("$.permissions[1]").value("user.read"))
        assertEquals(before + 1, permissionVersion(c, user))
        val event = auditEvents(c.tenant, "user.update").single()
        listOf("Antes", "Después", c.viewerProfile.toString(), reader.toString()).forEach {
            assertTrue((event.before + event.after).contains(it), "${event.before} ${event.after}")
        }
    }

    @Test
    fun `TC-AUTH-008-03 deactivate and reactivate`() {
        val a = Company()
        val b = Company()
        val person = TestUsers.createPerson()
        val user = TestUsers.addUser(person, a.tenant, a.viewerProfile)
        TestUsers.addUser(person, b.tenant, b.viewerProfile)
        val inA = client().also { it.signIn(person.email, tenantId = a.tenant).andExpect(status().isOk) }
        val inB = client().also { it.signIn(person.email, tenantId = b.tenant).andExpect(status().isOk) }

        a.admin
            .patch(
                "/api/v1/users/$user",
                """{"active":false}""",
                "\"1\"",
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("INACTIVE"))

        inA.get("/api/v1/me").andExpect(status().isUnauthorized)
        inA.post("/api/v1/auth/refresh").expectError(401, "AUTH_SESSION_EXPIRED")
        client().signIn(person.email, tenantId = a.tenant).expectError(401, "AUTH_INVALID_CREDENTIALS")
        client()
            .signIn(
                person.email,
            ).andExpect(jsonPath("$.status").value("SIGNED_IN"))
            .andExpect(jsonPath("$.me.tenant.id").value(b.tenant.toString()))
        inB.get("/api/v1/me").andExpect(status().isOk)
        assertEquals("DEACTIVATED", sessions(a.tenant).single { it["user_id"] == user }["revoked_reason"])

        a.admin.patch("/api/v1/users/$user", """{"active":true}""", "\"2\"").andExpect(jsonPath("$.status").value("ACTIVE"))
        client().signIn(person.email, tenantId = a.tenant).andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-008-04 own user`() {
        val c = Company()
        val other = TestUsers.createProfile(c.tenant, "OTRO_${suffix()}", "account.read")

        c.admin
            .patch("/api/v1/users/${c.adminId}", """{"active":false}""", "\"1\"")
            .expectError(422, "AUTH_OWN_USER_CHANGE")
            .andExpect(jsonPath("$.params.field").value("active"))
        c.admin
            .patch("/api/v1/users/${c.adminId}", """{"profileId":"$other"}""", "\"1\"")
            .expectError(422, "AUTH_OWN_USER_CHANGE")
            .andExpect(jsonPath("$.params.field").value("profileId"))
        c.admin
            .patch("/api/v1/users/${c.adminId}", """{"name":"Otro nombre"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.name").value("Otro nombre"))
            .andExpect(jsonPath("$.profile.id").value(c.adminProfile.toString()))
    }

    @Test
    fun `TC-AUTH-008-05 two administrators deactivate each other at once`() {
        val c = Company()
        val secondPerson = TestUsers.createPerson()
        val second = TestUsers.addUser(secondPerson, c.tenant, c.adminProfile, name = "Segunda")
        val secondBrowser = client().also { it.signIn(secondPerson.email).andExpect(status().isOk) }
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val statuses =
            try {
                listOf(c.admin to second, secondBrowser to c.adminId)
                    .map { (browser, target) ->
                        pool.submit<Int> {
                            start.await()
                            browser
                                .patch("/api/v1/users/$target", """{"active":false}""", "\"1\"")
                                .andReturn()
                                .response.status
                        }
                    }.also { start.countDown() }
                    .map { it.get(WAIT_SECONDS, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }

        // One wins. The other is refused: 422 when it reached the check, or 401 when the winner had already ended its session
        // before its probe ran. Either way exactly one administrator is left (BR-AUTH-009).
        assertEquals(1, statuses.count { it == 200 }, "$statuses")
        assertTrue(statuses.single { it != 200 } in setOf(401, 422), "$statuses")
        val active = TestTenants.query(c.tenant, "SELECT id FROM app_user WHERE active AND profile_id = ?", c.adminProfile)
        assertEquals(1, active.size)
    }

    @Test
    fun `TC-AUTH-008-06 stale version, missing version, other company, invalid body`() {
        val c = Company()
        val b = Company()
        val user = c.invited()
        val ofB = b.invited()

        c.admin
            .patch(
                "/api/v1/users/$user",
                """{"name":"X"}""",
                "\"9\"",
            ).expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(1))
        c.admin.patch("/api/v1/users/$user", """{"name":"X"}""").expectError(428, "VERSION_REQUIRED")
        c.admin.patch("/api/v1/users/$ofB", """{"name":"X"}""", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")

        fun refused(
            body: String,
            field: String,
            code: String,
        ) = c.admin
            .patch("/api/v1/users/$user", body, "\"1\"")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[?(@.field == '$field')].code").value(code))
        refused("""{"profileId":null}""", "profileId", "REQUIRED")
        refused("""{"profileId":"${b.viewerProfile}"}""", "profileId", "REFERENCE_NOT_FOUND")
        refused("""{"email":"otra@example.test"}""", "email", "UNKNOWN_FIELD")
        c.admin.get("/api/v1/users/$user").andExpect(jsonPath("$.version").value(1))
    }

    @Test
    fun `TC-AUTH-008-07 no permission, no XSRF header`() {
        val c = Company()
        val user = c.invited()

        signedIn(c.tenant, "user.read")
            .patch("/api/v1/users/$user", """{"name":"X"}""", "\"1\"")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("user.update"))
        c.admin
            .also { it.sendXsrfHeader = false }
            .patch(
                "/api/v1/users/$user",
                """{"name":"X"}""",
                "\"1\"",
            ).expectError(403, "CSRF_TOKEN_INVALID")
    }

    @Test
    fun `TC-AUTH-008-08 deactivating a pending user ends the link`() {
        val c = Company()
        val email = newEmail()
        val user = c.invited(email)
        val token = invitationToken(email)

        c.admin.patch("/api/v1/users/$user", """{"active":false}""", "\"1\"").andExpect(status().isOk)
        accept("""{"token":"$token"}""").expectError(400, "AUTH_LINK_INVALID")
        c.admin.patch("/api/v1/users/$user", """{"active":true}""", "\"2\"").andExpect(jsonPath("$.status").value("PENDING"))
        accept("""{"token":"$token"}""").expectError(400, "AUTH_LINK_INVALID")
    }

    @Test
    fun `TC-AUTH-008-09 an unchanged body`() {
        val c = Company()
        val user = c.invited(name = "Igual")

        c.admin
            .patch("/api/v1/users/$user", """{"name":"Igual","profileId":"${c.viewerProfile}","active":true}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.version").value(1))
        assertEquals(0, auditEvents(c.tenant, "user.update").size)
    }

    private companion object {
        const val WAIT_SECONDS = 30L
    }
}
