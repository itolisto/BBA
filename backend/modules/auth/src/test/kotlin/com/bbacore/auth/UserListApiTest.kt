package com.bbacore.auth

import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-AUTH-005, UC-AUTH-006, UC-AUTH-014: reading the company's users and profiles. */
class UserListApiTest : UserApiTest() {
    private fun names(
        c: Company,
        vararg query: Pair<String, String>,
    ): List<String> =
        c.admin
            .get("/api/v1/users", *query)
            .andExpect(status().isOk)
            .read("$.items[*].name")

    @Test
    fun `TC-AUTH-005-02 default order and a tie`() {
        val c = Company()
        val carlos1 = TestUsers.addUser(TestUsers.createPerson(), c.tenant, c.viewerProfile, name = "Carlos")
        val carlos2 = TestUsers.addUser(TestUsers.createPerson(), c.tenant, c.viewerProfile, name = "Carlos")
        TestUsers.addUser(TestUsers.createPerson(), c.tenant, c.viewerProfile, name = "Beatriz")
        TestUsers.addUser(TestUsers.createPerson(), c.tenant, c.viewerProfile, name = "ana")

        val answer = c.admin.get("/api/v1/users").andExpect(status().isOk)

        assertEquals(listOf("Administradora", "ana", "Beatriz", "Carlos", "Carlos"), answer.read<List<String>>("$.items[*].name"))
        // PostgreSQL orders a uuid byte by byte, which is the order of its text, not of java.util.UUID.compareTo.
        val carlosIds = answer.read<List<String>>("$.items[3:5].id")
        assertEquals(listOf(carlos1, carlos2).map(UUID::toString).sorted(), carlosIds)
        answer.andExpect(jsonPath("$.page.total").value(5)).andExpect(jsonPath("$.page.hasNext").value(false))
    }

    @Test
    fun `TC-AUTH-005-03 sort by email descending, invalid sort`() {
        val c = Company()
        repeat(3) { TestUsers.addUser(TestUsers.createPerson(), c.tenant, c.viewerProfile) }

        val emails: List<String> = c.admin.get("/api/v1/users", "sort" to "-email").read("$.items[*].email")
        assertEquals(emails.sortedDescending(), emails)
        c.admin
            .get("/api/v1/users", "sort" to "password")
            .expectError(400, "SORT_FIELD_INVALID")
            .andExpect(jsonPath("$.params.allowed[0]").value("createdAt"))
            .andExpect(jsonPath("$.params.allowed[1]").value("email"))
            .andExpect(jsonPath("$.params.allowed[2]").value("name"))
    }

    @Test
    fun `TC-AUTH-005-04 filters`() {
        val c = Company()
        val other = TestUsers.createProfile(c.tenant, "OTRO_${suffix()}")
        TestUsers.addUser(TestUsers.createPerson(), c.tenant, c.viewerProfile, name = "Ana López")
        TestUsers.addUser(TestUsers.createPerson(), c.tenant, other, name = "Pedro Pendiente", accepted = false)
        TestUsers.addUser(TestUsers.createPerson(), c.tenant, c.viewerProfile, name = "Irma Inactiva", active = false)

        assertEquals(listOf("Pedro Pendiente"), names(c, "status" to "PENDING"))
        assertEquals(listOf("Irma Inactiva", "Pedro Pendiente"), names(c, "status" to "INACTIVE", "status" to "PENDING"))
        assertEquals(listOf("Pedro Pendiente"), names(c, "profileId" to other.toString()))
        assertEquals(listOf("Ana López"), names(c, "q" to "LÓPEZ"))
        c.admin.get("/api/v1/users", "status" to "PENDING").andExpect(jsonPath("$.page.total").value(1))
        c.admin
            .get(
                "/api/v1/users",
                "rol" to "x",
            ).expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("rol"))
        c.admin.get("/api/v1/users", "status" to "ALERTA").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-AUTH-005-05 tenant isolation`() {
        val a = Company()
        val b = Company()
        val shared = TestUsers.createPerson()
        TestUsers.addUser(shared, a.tenant, a.viewerProfile, name = "Nombre en A")
        TestUsers.addUser(shared, b.tenant, b.adminProfile, name = "Nombre en B")

        val answer = a.admin.get("/api/v1/users", "q" to shared.email).andExpect(status().isOk)

        answer.andExpect(jsonPath("$.items.length()").value(1))
        answer.andExpect(jsonPath("$.items[0].name").value("Nombre en A"))
        answer.andExpect(jsonPath("$.items[0].profile.id").value(a.viewerProfile.toString()))
        assertEquals(listOf("Administradora"), names(a, "q" to "administradora"))
    }

    @Test
    fun `TC-AUTH-005-06 no permission`() {
        val c = Company()
        signedIn(c.tenant, "account.read")
            .get("/api/v1/users")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("user.read"))
    }

    @Test
    fun `TC-AUTH-005-07 a pending user reveals nothing`() {
        val c = Company()
        val elsewhere = Company()
        val existing = TestUsers.createPerson()
        TestUsers.addUser(existing, elsewhere.tenant, elsewhere.viewerProfile)
        val fresh = c.invited(newEmail(), name = "Nueva")
        val known = c.invited(existing.email, name = "Conocida")

        val items: List<Map<String, Any?>> = c.admin.get("/api/v1/users", "status" to "PENDING").read("$.items")
        val byId = items.associateBy { it["id"] }
        val varying = setOf("id", "name", "email", "createdAt", "updatedAt", "invitationExpiresAt")
        assertEquals(byId.getValue(fresh.toString()).keys, byId.getValue(known.toString()).keys)
        assertEquals(byId.getValue(fresh.toString()) - varying, byId.getValue(known.toString()) - varying)
    }

    @Test
    fun `TC-AUTH-006-01 read a user`() {
        val c = Company()
        val user = c.invited(name = "Lectura")

        c.admin
            .get("/api/v1/users/$user")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
            .andExpect(jsonPath("$.name").value("Lectura"))
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.profile.id").value(c.viewerProfile.toString()))
            .andExpect(jsonPath("$.acceptedAt").doesNotExist())
            .andExpect(jsonPath("$.invitationExpiresAt").isString)
            .andExpect(jsonPath("$.createdBy").value(c.adminId.toString()))
            .andExpect(jsonPath("$.version").value(1))
    }

    @Test
    fun `TC-AUTH-006-02 tenant isolation`() {
        val a = Company()
        val b = Company()
        val ofB = b.invited()

        val foreign =
            a.admin
                .get("/api/v1/users/$ofB")
                .expectError(404, "RESOURCE_NOT_FOUND")
                .read<Map<String, Any?>>("$")
        val random =
            a.admin
                .get("/api/v1/users/${UUID.randomUUID()}")
                .expectError(404, "RESOURCE_NOT_FOUND")
                .read<Map<String, Any?>>("$")
        assertEquals(foreign - "traceId", random - "traceId")
    }

    @Test
    fun `TC-AUTH-006-03 no permission`() {
        val c = Company()
        signedIn(c.tenant, "account.read").get("/api/v1/users/${c.adminId}").expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-AUTH-014-02 order, codes and counts`() {
        val c = Company()
        // Only this module's codes are declared in its tests, so the profile grants two of them and one unknown code.
        val zeta = TestUsers.createProfile(c.tenant, "ZETA_${suffix()}", "user.read")
        val alfa = TestUsers.createProfile(c.tenant, "ALFA_${suffix()}", "user.read", "profile.read", "probe.unknown")
        TestUsers.addUser(TestUsers.createPerson(), c.tenant, alfa)
        TestUsers.addUser(TestUsers.createPerson(), c.tenant, alfa, accepted = false)
        TestUsers.addUser(TestUsers.createPerson(), c.tenant, alfa, active = false)

        val items: List<Map<String, Any?>> =
            c.admin
                .get("/api/v1/profiles")
                .andExpect(status().isOk)
                .read("$.items")

        val names = items.map { it["name"] as String }
        assertEquals(names.sorted(), names)
        val alfaItem = items.single { it["id"] == alfa.toString() }
        assertEquals(listOf("profile.read", "user.read"), alfaItem["permissions"])
        assertEquals(2, (alfaItem["userCount"] as Number).toInt())
        assertEquals(0, (items.single { it["id"] == zeta.toString() }["userCount"] as Number).toInt())
    }

    @Test
    fun `TC-AUTH-014-03 tenant isolation, no permission, a parameter`() {
        val a = Company()
        val b = Company()

        val ids: List<String> = a.admin.get("/api/v1/profiles").read("$.items[*].id")
        assertEquals(setOf(a.adminProfile.toString(), a.viewerProfile.toString()), ids.toSet())
        assertEquals(false, b.adminProfile.toString() in ids)
        signedIn(a.tenant, "user.read").get("/api/v1/profiles").expectError(403, "AUTH_FORBIDDEN")
        a.admin.get("/api/v1/profiles", "sort" to "name").expectError(400, "QUERY_PARAM_INVALID")
    }
}
