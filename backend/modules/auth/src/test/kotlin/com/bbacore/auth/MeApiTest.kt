package com.bbacore.auth

import com.bbacore.platform.api.security.PermissionRegistry
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** UC-AUTH-004: Get the current user and permissions. */
class MeApiTest : AuthApiTest() {
    @Autowired
    private lateinit var registry: PermissionRegistry

    @Test
    fun `TC-AUTH-004-02 effective permissions`() {
        val tenant = TestTenants.create()
        // Granted in reverse order, to see them come back sorted.
        val client = signedIn(tenant, "probe.write", "probe.read")

        val permissions: List<String> = client.get("/api/v1/me").andExpect(status().isOk).read("$.permissions")

        assertEquals(listOf("probe.read", "probe.write"), permissions)
    }

    @Test
    fun `TC-AUTH-004-03 no session`() {
        val response = client().get("/api/v1/me").expectError(401, "AUTH_UNAUTHENTICATED")

        val xsrf = response.setCookies().single { it.startsWith("XSRF-TOKEN=") }
        assertTrue(xsrf.contains("SameSite=Lax") && !xsrf.contains("HttpOnly"), xsrf)
    }

    @Test
    fun `TC-AUTH-004-04 no profile, no permissions`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createPerson().also { TestUsers.addUser(it, tenant, profileId = null) }
        val client = client().also { it.signIn(person.email) }

        client
            .get("/api/v1/me")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.profile").value(null as Any?))
            .andExpect(jsonPath("$.permissions.length()").value(0))
        client
            .get("/api/v1/probe")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("probe.read"))
    }

    @Test
    fun `TC-AUTH-004-05 ADMIN is explicit`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createPerson()
        TestUsers.addUser(person, tenant, TestUsers.createProfile(tenant, "ADMIN", *registry.codes.toTypedArray()))
        val client = client().also { it.signIn(person.email) }

        val permissions: List<String> = client.get("/api/v1/me").andExpect(status().isOk).read("$.permissions")

        assertEquals(registry.codes.sorted(), permissions)
        client.get("/api/v1/probe").andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-004-06 unknown stored code is ignored`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, "probe.read", "inventado.todo")

        val permissions: List<String> = client.get("/api/v1/me").andExpect(status().isOk).read("$.permissions")

        assertEquals(listOf("probe.read"), permissions)
    }

    @Test
    fun `TC-AUTH-004-07 tenant isolation`() {
        val tenantA = TestTenants.create("Empresa A")
        val tenantB = TestTenants.create("Empresa B")
        val person = TestUsers.createPerson()
        val userA = TestUsers.addUser(person, tenantA, TestUsers.createProfile(tenantA, "AUDITOR", "probe.read"))
        val userB = TestUsers.addUser(person, tenantB, TestUsers.createProfile(tenantB, "CONTADOR", "probe.read", "probe.write"))
        val client = client().also { it.signIn(person.email, tenantId = tenantA) }

        client
            .get("/api/v1/me")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.tenant.id").value(tenantA.toString()))
            .andExpect(jsonPath("$.tenant.name").value("Empresa A"))
            .andExpect(jsonPath("$.user.id").value(userA.toString()))
            .andExpect(jsonPath("$.profile.code").value("AUDITOR"))
            .andExpect(jsonPath("$.permissions.length()").value(1))

        // With tenant A bound, nothing of B is visible, not even the same person's user there.
        assertEquals(0, TestTenants.query(tenantA, "SELECT id FROM app_user WHERE id = ?", userB).size)
        assertEquals(listOf("AUDITOR"), TestTenants.query(tenantA, "SELECT code FROM profile ORDER BY code").map { it["code"] })
        assertEquals(1, sessions(tenantA).size)
        assertEquals(0, sessions(tenantB).size)
        // What the write permission of B would allow is refused in A's session.
        client.post("/api/v1/probe").expectError(403, "AUTH_FORBIDDEN")
    }
}
