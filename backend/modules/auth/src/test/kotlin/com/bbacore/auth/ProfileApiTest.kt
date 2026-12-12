package com.bbacore.auth

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestPerson
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-AUTH-016..019: a company's own profiles (slice 23b, BR-AUTH-012, BR-AUTH-013). */
class ProfileApiTest : UserApiTest() {
    /** A company whose administrator holds the users' and profiles' codes, `profile.update` and a few more. */
    private inner class Studio {
        val tenant: UUID = TestTenants.create()
        val adminProfile: UUID =
            TestUsers.createProfile(
                tenant,
                "ADM_${suffix()}",
                "user.read",
                "user.create",
                "user.update",
                "profile.read",
                "profile.update",
                "audit.read",
                "probe.read",
                "probe.write",
                "receipt.create",
                "receipt.read",
                "sale.read",
                "purchase_order.approve",
                "purchase_order.approve_unlimited",
            )
        val person: TestPerson = TestUsers.createPerson()
        val adminId: UUID = TestUsers.addUser(person, tenant, adminProfile, name = "Administradora")
        val admin: TestClient = client().also { it.signIn(person.email).andExpect(status().isOk) }

        /** A profile as the owner writes a seeded one: any codes, stored as given. */
        fun seeded(
            code: String,
            vararg codes: String,
        ): UUID = TestUsers.createProfile(tenant, code, *codes)

        fun copy(
            from: UUID,
            code: String,
            name: String = "Perfil $code",
            key: String = UUID.randomUUID().toString(),
            by: TestClient = admin,
        ) = by.post("/api/v1/profiles", """{"copyOf":"$from","code":"$code","name":"$name"}""", mapOf("Idempotency-Key" to key))

        fun field(
            id: UUID,
            name: String,
        ): Any? =
            admin
                .get("/api/v1/profiles")
                .read<List<Map<String, Any?>>>("$.items")
                .single { it["id"] == id.toString() }[name]

        fun etag(id: UUID) = "\"" + (field(id, "version") as Number) + "\""

        fun put(
            id: UUID,
            name: String,
            codes: List<String>,
            ifMatch: String? = etag(id),
            by: TestClient = admin,
        ) = by.put("/api/v1/profiles/$id", """{"name":"$name","permissions":[${codes.joinToString(",") { "\"$it\"" }}]}""", ifMatch)

        fun stored(id: UUID): List<String> =
            TestTenants
                .query(tenant, "SELECT permission FROM profile_permission WHERE profile_id = ? ORDER BY permission", id)
                .map { it["permission"] as String }

        fun holder(profile: UUID): Pair<TestClient, UUID> {
            val p = TestUsers.createPerson()
            val id = TestUsers.addUser(p, tenant, profile)
            return client().also { it.signIn(p.email).andExpect(status().isOk) } to id
        }

        fun permissionVersion(user: UUID): Long =
            (
                TestTenants
                    .query(
                        tenant,
                        "SELECT permission_version FROM app_user WHERE id = ?",
                        user,
                    ).single()["permission_version"] as Number
            ).toLong()
    }

    @Test
    fun `TC-AUTH-016-01 copy a profile`() {
        val s = Studio()
        val source = s.seeded("FUENTE", "audit.read", "probe.read", "probe.write")

        val created =
            s
                .copy(source, "COPIA_UNO", "Copia uno")
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.origin").value("CUSTOM"))
                .andExpect(jsonPath("$.basedOnId").value(source.toString()))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.userCount").value(0))
        val id = UUID.fromString(created.read<String>("$.id"))
        assertEquals(listOf("audit.read", "probe.read", "probe.write"), created.read<List<String>>("$.permissions"))
        created.andExpect(header().string("Location", "/api/v1/profiles/$id"))
        assertEquals(listOf("audit.read", "probe.read", "probe.write"), s.stored(id))

        val event = auditEvents(s.tenant, "profile.create").single()
        assertEquals("CRITICAL", event.severity)
        assertEquals(id, event.entityId)
        listOf("COPIA_UNO", "Copia uno", "FUENTE", "probe.read").forEach { assertTrue(event.after!!.contains(it), "${event.after}") }
        // The list shows the seeded one as SEEDED and the copy as CUSTOM.
        assertEquals("SEEDED", s.field(source, "origin"))
        assertEquals("CUSTOM", s.field(id, "origin"))
    }

    @Test
    fun `TC-AUTH-016-02 refusals of the body and the code`() {
        val s = Studio()
        val other = Studio()
        val source = s.seeded("FUENTE", "audit.read")
        s.copy(source, "ALFA").andExpect(status().isCreated)

        s.copy(source, "ALFA").expectError(409, "AUTH_PROFILE_CODE_TAKEN").andExpect(jsonPath("$.params.code").value("ALFA"))
        s.copy(source, "FUENTE").expectError(409, "AUTH_PROFILE_CODE_TAKEN") // a seeded code
        listOf("AB", "alfa", "1ALFA", "A".repeat(31), "AL FA").forEach {
            s.copy(source, it).expectError(400, "VALIDATION_FAILED")
        }
        s.copy(source, "BETA", name = "").expectError(400, "VALIDATION_FAILED")
        s.admin
            .post(
                "/api/v1/profiles",
                """{"copyOf":"$source","code":"BETA","name":"x","extra":1}""",
                mapOf(
                    "Idempotency-Key" to UUID.randomUUID().toString(),
                ),
            ).expectError(400, "VALIDATION_FAILED")
        // Another company's profile, and one that does not exist: the same answer.
        val foreign = other.seeded("OTRA", "audit.read")
        s.copy(foreign, "GAMMA").expectError(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].field").value("copyOf"))
        s.copy(UUID.randomUUID(), "GAMMA").expectError(400, "VALIDATION_FAILED")
        assertEquals(1, TestTenants.query(s.tenant, "SELECT id FROM profile WHERE origin = 'CUSTOM'").size)
    }

    @Test
    fun `TC-AUTH-016-03 no escalation at the copy`() {
        val s = Studio()
        val source = s.seeded("FUENTE", "audit.read", "audit.export")
        s.copy(source, "COPIA").expectError(403, "AUTH_PERMISSION_NOT_HELD").andExpect(jsonPath("$.params.code").value("audit.export"))
        assertEquals(0, TestTenants.query(s.tenant, "SELECT id FROM profile WHERE origin = 'CUSTOM'").size)
        val held = s.seeded("TODO_MIO", "audit.read", "probe.read")
        s.copy(held, "COPIA").andExpect(status().isCreated)
    }

    @Test
    fun `TC-AUTH-016-04 a stored undeclared code is dropped by the copy`() {
        val s = Studio()
        val source = s.seeded("FUENTE", "audit.read", "futuro.todavia")
        val id = UUID.fromString(s.copy(source, "COPIA").andExpect(status().isCreated).read<String>("$.id"))
        assertEquals(listOf("audit.read"), s.stored(id))
    }

    @Test
    fun `TC-AUTH-016-05 replay, permission and tenants`() {
        val s = Studio()
        val source = s.seeded("FUENTE", "audit.read")
        val key = UUID.randomUUID().toString()
        val first = s.copy(source, "COPIA", key = key).andExpect(status().isCreated).read<String>("$.id")
        val second = s.copy(source, "COPIA", key = key).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(first, second)
        assertEquals(1, TestTenants.query(s.tenant, "SELECT id FROM profile WHERE origin = 'CUSTOM'").size)

        val (reader, _) = s.holder(s.seeded("LECTOR", "profile.read"))
        s
            .copy(
                source,
                "OTRA",
                by = reader,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("profile.update"))
        val other = Studio()
        s.copy(source, "OTRA", by = other.admin).expectError(400, "VALIDATION_FAILED")
        // The other company's list shows none of this company's profiles.
        assertFalse(
            other.admin
                .get("/api/v1/profiles")
                .body()
                .contains("COPIA"),
        )
    }

    @Test
    fun `TC-AUTH-017-01 rename, add and remove`() {
        val s = Studio()
        val source = s.seeded("FUENTE", "audit.read", "probe.read")
        val id = UUID.fromString(s.copy(source, "COPIA").andExpect(status().isCreated).read<String>("$.id"))
        val (holder, user) = s.holder(id)
        val before = s.permissionVersion(user)

        s
            .put(id, "Otro nombre", listOf("audit.read", "probe.write"))
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.name").value("Otro nombre"))
            .andExpect(jsonPath("$.userCount").value(1))
        assertEquals(listOf("audit.read", "probe.write"), s.stored(id))
        holder.get("/api/v1/me").andExpect(jsonPath("$.permissions[1]").value("probe.write"))
        assertEquals(before + 1, s.permissionVersion(user))
        val event = auditEvents(s.tenant, "profile.update").single()
        assertEquals("CRITICAL", event.severity)
        listOf("Otro nombre", "probe.write", "probe.read").forEach {
            assertTrue((event.before + event.after).contains(it), "${event.before} ${event.after}")
        }
        // The source is untouched.
        assertEquals(listOf("audit.read", "probe.read"), s.stored(source))
    }

    @Test
    fun `TC-AUTH-017-02 a seeded, stale, missing and foreign profile`() {
        val s = Studio()
        val other = Studio()
        val seeded = s.seeded("FUENTE", "audit.read")
        val id = UUID.fromString(s.copy(seeded, "COPIA").andExpect(status().isCreated).read<String>("$.id"))
        s.put(seeded, "x", listOf("audit.read"), ifMatch = "\"1\"").expectError(409, "AUTH_PROFILE_SEEDED")
        assertEquals(listOf("audit.read"), s.stored(seeded))
        s.put(id, "Nuevo", listOf("audit.read")).andExpect(status().isOk)
        s
            .put(
                id,
                "Viejo",
                listOf("audit.read"),
                ifMatch = "\"1\"",
            ).expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(2))
        s.put(id, "Sin versión", listOf("audit.read"), ifMatch = null).expectError(428, "VERSION_REQUIRED")
        other.put(id, "Ajeno", listOf("audit.read"), ifMatch = "\"2\"", by = other.admin).expectError(404, "RESOURCE_NOT_FOUND")
        s.admin.put("/api/v1/profiles/$id", """{"name":"x"}""", "\"2\"").expectError(400, "VALIDATION_FAILED")
        s.admin.put("/api/v1/profiles/$id", """{"name":"x","permissions":["Receipt"]}""", "\"2\"").expectError(400, "VALIDATION_FAILED")
        s.admin.put("/api/v1/profiles/$id", """{"name":"x","permissions":"audit.read"}""", "\"2\"").expectError(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-AUTH-017-03 no escalation at the edit`() {
        val s = Studio()
        // The editor holds profile.update and profile.read, nothing of the bank.
        val weakProfile = s.seeded("EDITOR_DEBIL", "profile.read", "profile.update", "user.update", "audit.read")
        val (weak, _) = s.holder(weakProfile)
        val source = s.seeded("FUENTE", "audit.read")
        val id = UUID.fromString(s.copy(source, "COPIA").andExpect(status().isCreated).read<String>("$.id"))
        // The administrator lets the profile keep a code the weak editor lacks (probe.read).
        s.put(id, "Copia", listOf("audit.read", "probe.read")).andExpect(status().isOk)

        s
            .put(id, "Copia", listOf("audit.read", "probe.read", "probe.write"), by = weak)
            .expectError(403, "AUTH_PERMISSION_NOT_HELD")
            .andExpect(jsonPath("$.params.code").value("probe.write"))
        assertEquals(listOf("audit.read", "probe.read"), s.stored(id))
        s.put(id, "Renombrado", listOf("audit.read", "probe.read"), by = weak).andExpect(status().isOk)
        assertEquals("Renombrado", s.field(id, "name"))
        // Removing is always allowed, even of a code the editor lacks.
        s.put(id, "Renombrado", listOf("audit.read"), by = weak).andExpect(status().isOk)
    }

    @Test
    fun `TC-AUTH-017-04 unknown, malformed and needed codes`() {
        val s = Studio()
        val source = s.seeded("FUENTE", "audit.read")
        val id = UUID.fromString(s.copy(source, "COPIA").andExpect(status().isCreated).read<String>("$.id"))
        s
            .put(id, "Copia", listOf("audit.read", "no.existe"))
            .expectError(422, "AUTH_PERMISSION_UNKNOWN")
            .andExpect(jsonPath("$.params.code").value("no.existe"))
        s.admin
            .put(
                "/api/v1/profiles/$id",
                """{"name":"x","permissions":["audit.read","Audit.Read"]}""",
                "\"1\"",
            ).expectError(400, "VALIDATION_FAILED")
        s.admin.put("/api/v1/profiles/$id", """{"name":"x","permissions":[1]}""", "\"1\"").expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("audit.read"), s.stored(id))

        // BR-AUTH-012's needs: a code added without the codes it needs, then a needed code removed while its key stays.
        s
            .put(id, "Copia", listOf("audit.read", "receipt.create"))
            .expectError(422, "AUTH_PERMISSION_NEEDS")
            .andExpect(jsonPath("$.params.code").value("receipt.create"))
            .andExpect(jsonPath("$.params.needs").value("receipt.read"))
        s
            .put(id, "Copia", listOf("audit.read", "purchase_order.approve_unlimited"))
            .expectError(422, "AUTH_PERMISSION_NEEDS")
            .andExpect(jsonPath("$.params.needs").value("purchase_order.approve"))
        assertEquals(listOf("audit.read"), s.stored(id))
        s.put(id, "Copia", listOf("audit.read", "receipt.create", "receipt.read", "sale.read")).andExpect(status().isOk)
        s
            .put(id, "Copia", listOf("audit.read", "receipt.create", "receipt.read"))
            .expectError(422, "AUTH_PERMISSION_NEEDS")
            .andExpect(jsonPath("$.params.needs").value("sale.read"))
        // Taking the key off together with its needs is fine.
        s.put(id, "Copia", listOf("audit.read")).andExpect(status().isOk)
        assertEquals(listOf("audit.read"), s.stored(id))
    }

    @Test
    fun `TC-AUTH-017-05 the last user administrator`() {
        val s = Studio()
        // The administrator's own profile is seeded-style, so the only user able to manage users sits on a custom profile.
        val base = s.seeded("BASE_ADMIN", "user.update", "profile.update", "profile.read", "user.read", "audit.read")
        val id = UUID.fromString(s.copy(base, "ADMIN_PROPIO").andExpect(status().isCreated).read<String>("$.id"))
        val person = TestUsers.createPerson()
        TestUsers.addUser(person, s.tenant, id, name = "Única")
        // The original administrator goes off the list: its user is made inactive by the owner.
        TestTenants.asOwner(s.tenant) { c ->
            c.createStatement().use { it.executeUpdate("UPDATE app_user SET active = false WHERE id = '${s.adminId}'") }
        }
        val only = client().also { it.signIn(person.email).andExpect(status().isOk) }
        val before = s.stored(id)
        s.put(id, "ADMIN_PROPIO", (before - "user.update").toList(), ifMatch = "\"1\"", by = only).expectError(422, "AUTH_LAST_USER_ADMIN")
        assertEquals(before, s.stored(id))
        assertEquals(
            1L,
            (TestTenants.query(s.tenant, "SELECT version FROM profile WHERE id = ?", id).single()["version"] as Number).toLong(),
        )
    }

    @Test
    fun `TC-AUTH-017-06 nothing changes`() {
        val s = Studio()
        val source = s.seeded("FUENTE", "audit.read")
        val id = UUID.fromString(s.copy(source, "COPIA", "Mismo").andExpect(status().isCreated).read<String>("$.id"))
        s.put(id, "Mismo", listOf("audit.read")).andExpect(status().isOk).andExpect(header().string("ETag", "\"1\""))
        assertEquals(0, auditEvents(s.tenant, "profile.update").size)
        assertEquals(1, (s.field(id, "version") as Number).toInt())
    }

    @Test
    fun `TC-AUTH-018-01 deactivate`() {
        val s = Studio()
        val source = s.seeded("FUENTE", "audit.read")
        val id = UUID.fromString(s.copy(source, "COPIA").andExpect(status().isCreated).read<String>("$.id"))
        s.admin
            .post("/api/v1/profiles/$id/deactivate", null, mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.active").value(false))
            .andExpect(header().string("ETag", "\"2\""))
        assertEquals(false, s.field(id, "active"))
        assertEquals("CRITICAL", auditEvents(s.tenant, "profile.deactivate").single().severity)
        // Again: nothing more happens.
        s.admin.post("/api/v1/profiles/$id/deactivate", null, mapOf("If-Match" to "\"2\"")).andExpect(status().isOk)
        assertEquals(1, auditEvents(s.tenant, "profile.deactivate").size)
    }

    @Test
    fun `TC-AUTH-018-02 in use, seeded and stale`() {
        val s = Studio()
        val source = s.seeded("FUENTE", "audit.read")
        val id = UUID.fromString(s.copy(source, "COPIA").andExpect(status().isCreated).read<String>("$.id"))
        val (_, user) = s.holder(id)
        s.admin
            .post("/api/v1/profiles/$id/deactivate", null, mapOf("If-Match" to "\"1\""))
            .expectError(409, "AUTH_PROFILE_IN_USE")
            .andExpect(jsonPath("$.params.userCount").value(1))
        // An inactive user does not count, a pending one (invited, not yet accepted) does.
        TestTenants.asOwner(s.tenant) { c ->
            c.createStatement().use { it.executeUpdate("UPDATE app_user SET active = false WHERE id = '$user'") }
        }
        val pending = TestUsers.addUser(TestUsers.createPerson(), s.tenant, id, accepted = false)
        s.admin.post("/api/v1/profiles/$id/deactivate", null, mapOf("If-Match" to "\"1\"")).expectError(409, "AUTH_PROFILE_IN_USE")
        TestTenants.asOwner(s.tenant) { c ->
            c.createStatement().use { it.executeUpdate("UPDATE app_user SET active = false WHERE id = '$pending'") }
        }
        s.admin.post("/api/v1/profiles/$id/deactivate", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)

        s.admin.post("/api/v1/profiles/$source/deactivate", null, mapOf("If-Match" to "\"1\"")).expectError(409, "AUTH_PROFILE_SEEDED")
        s.admin.post("/api/v1/profiles/$id/reactivate", null, mapOf("If-Match" to "\"1\"")).expectError(412, "VERSION_CONFLICT")
    }

    @Test
    fun `TC-AUTH-019-01 reactivate, and an inactive profile is assigned to nobody`() {
        val s = Studio()
        val source = s.seeded("FUENTE", "audit.read")
        val id = UUID.fromString(s.copy(source, "COPIA").andExpect(status().isCreated).read<String>("$.id"))
        s.admin.post("/api/v1/profiles/$id/deactivate", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)

        // UC-AUTH-007: the invitation is refused.
        s.admin
            .post(
                "/api/v1/users",
                """{"name":"Nueva","email":"${newEmail()}","profileId":"$id"}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            ).expectError(422, "AUTH_PROFILE_INACTIVE")
            .andExpect(jsonPath("$.params.profileId").value(id.toString()))
        // UC-AUTH-008: assigning it is refused, and so is reactivating a user who kept it.
        val person = TestUsers.createPerson()
        val user = TestUsers.addUser(person, s.tenant, source, name = "Otra")
        val version = "\"1\""
        s.admin.patch("/api/v1/users/$user", """{"profileId":"$id"}""", version).expectError(422, "AUTH_PROFILE_INACTIVE")
        val kept = TestUsers.createPerson()
        val keptUser = TestUsers.addUser(kept, s.tenant, id, active = false, name = "Quedó")
        s.admin.patch("/api/v1/users/$keptUser", """{"active":true}""", version).expectError(422, "AUTH_PROFILE_INACTIVE")

        s.admin
            .post(
                "/api/v1/profiles/$id/reactivate",
                null,
                mapOf("If-Match" to "\"2\""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.active").value(true))
        assertEquals("CRITICAL", auditEvents(s.tenant, "profile.reactivate").single().severity)
        s.admin.post("/api/v1/profiles/$id/reactivate", null, mapOf("If-Match" to "\"3\"")).andExpect(status().isOk)
        assertEquals(1, auditEvents(s.tenant, "profile.reactivate").size)
        s.admin.patch("/api/v1/users/$keptUser", """{"active":true}""", version).andExpect(status().isOk)
        s.admin
            .post(
                "/api/v1/users",
                """{"name":"Nueva","email":"${newEmail()}","profileId":"$id"}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            ).andExpect(status().isCreated)
    }
}
