package com.bbacore.org.org

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** UC-ORG-001..004: the company profile and its FEL establishments. */
class CompanyApiTest : AbstractApiTest() {
    private val update = "company.update"
    private val dimensionRead = "dimension.read"

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun fieldErrors(result: ResultActions): List<Pair<String, String>> =
        JsonPath.read<List<Map<String, Any?>>>(result.body(), "$.fieldErrors").map { it["field"] as String to it["code"] as String }

    private val firstSave = """{"legalName":"Seguridad Demo, S.A.","nit":"1234567K","fiscalAddress":"6a avenida 1-23 zona 4"}"""

    private fun TestClient.establishment(
        code: Int,
        name: String = "Establecimiento $code",
    ): UUID =
        UUID.fromString(
            post("/api/v1/company/establishments", """{"code":$code,"name":"$name","address":"Dirección $code"}""", key())
                .andExpect(status().isCreated)
                .read<String>("$.id"),
        )

    private fun establishment(
        tenant: UUID,
        code: Int,
        active: Boolean = true,
    ): UUID {
        val id = UUID.randomUUID()
        TestTenants.asOwner(tenant) {
            it.createStatement().executeUpdate(
                "INSERT INTO fel_establishment (id, tenant_id, code, name, address, active) " +
                    "VALUES ('$id', '$tenant', $code, 'Establecimiento $code', 'Dirección $code', $active)",
            )
        }
        return id
    }

    private fun pointBranch(
        tenant: UUID,
        branch: UUID,
        establishment: UUID,
    ) = TestTenants.asOwner(tenant) {
        it.createStatement().executeUpdate(
            "UPDATE branch SET establishment_id = '$establishment', version = version + 1 WHERE id = '$branch'",
        )
    }

    // ---- UC-ORG-001 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ORG-001-02 never saved, TC-ORG-001-05 a query parameter`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant)
        client
            .get("/api/v1/company")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"0\""))
            .andExpect(jsonPath("$.legalName").value(null as Any?))
            .andExpect(jsonPath("$.nit").value(null as Any?))
            .andExpect(jsonPath("$.version").value(0))
            .andExpect(jsonPath("$.updatedBy").value(null as Any?))
            .andExpect(jsonPath("$.establishments.length()").value(0))
        client
            .get("/api/v1/company", "x" to "1")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("x"))
    }

    @Test
    fun `TC-ORG-001-03 body, order and branches`() {
        val tenant = TestTenants.create()
        val admin = signedIn(tenant, update)
        admin.patch("/api/v1/company", firstSave, "\"0\"").andExpect(status().isOk)
        val two = establishment(tenant, 2, active = false)
        val one = establishment(tenant, 1)
        val region = TestDimensions.region(tenant, "01")
        val b2 = TestDimensions.branch(tenant, region, "0102")
        val b1 = TestDimensions.branch(tenant, region, "0101")
        pointBranch(tenant, b2, one)
        pointBranch(tenant, b1, one)

        signedIn(tenant, dimensionRead)
            .get("/api/v1/company")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
            .andExpect(jsonPath("$.legalName").value("Seguridad Demo, S.A."))
            .andExpect(jsonPath("$.nit").value("1234567K"))
            .andExpect(jsonPath("$.establishments[0].id").value(one.toString()))
            .andExpect(jsonPath("$.establishments[0].code").value(1))
            .andExpect(jsonPath("$.establishments[0].active").value(true))
            .andExpect(jsonPath("$.establishments[0].branches[0].code").value("0101"))
            .andExpect(jsonPath("$.establishments[0].branches[1].code").value("0102"))
            .andExpect(jsonPath("$.establishments[1].id").value(two.toString()))
            .andExpect(jsonPath("$.establishments[1].active").value(false))
            .andExpect(jsonPath("$.establishments[1].branches.length()").value(0))
        signedIn(tenant)
            .get("/api/v1/company")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.establishments[0].code").value(1))
            .andExpect(jsonPath("$.establishments[0].branches").value(null as Any?))
    }

    @Test
    fun `TC-ORG-001-04 tenant isolation`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        signedIn(a, update).patch("/api/v1/company", firstSave, "\"0\"").andExpect(status().isOk)
        establishment(a, 7)
        establishment(b, 1)
        signedIn(b)
            .get("/api/v1/company")
            .andExpect(jsonPath("$.legalName").value(null as Any?))
            .andExpect(jsonPath("$.establishments.length()").value(1))
            .andExpect(jsonPath("$.establishments[0].code").value(1))
    }

    // ---- UC-ORG-002 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ORG-002-02 first save then a change, TC-ORG-002-03 audit event, TC-ORG-002-08 nothing changes`() {
        val name = "Empresa ${UUID.randomUUID()}"
        val tenant = TestTenants.create(name)
        val client = signedIn(tenant, update)
        client
            .patch("/api/v1/company", firstSave, "\"0\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
            .andExpect(jsonPath("$.legalName").value("Seguridad Demo, S.A."))
            .andExpect(jsonPath("$.tradeName").value(null as Any?))
            .andExpect(jsonPath("$.version").value(1))
            .andExpect(jsonPath("$.updatedBy").exists())
        client
            .patch("/api/v1/company", """{"tradeName":"ASTRA Demo","dteEmail":"dte@example.test"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.tradeName").value("ASTRA Demo"))
            .andExpect(jsonPath("$.legalName").value("Seguridad Demo, S.A."))
        client.patch("/api/v1/company", """{"nit":"76543210"}""", "\"2\"").andExpect(status().isOk)
        // The tenant keeps its name (BR-ORG-002).
        assertEquals(name, TestTenants.query(tenant, "SELECT name FROM tenant").single()["name"])

        val events = auditEvents(tenant, "company.update")
        assertEquals(3, events.size)
        assertEquals("company_profile", events[2].entityType)
        assertTrue(events[2].before!!.contains("1234567K") && !events[2].before!!.contains("legalName"), events[2].before)
        assertTrue(events[2].after!!.contains("76543210") && !events[2].after!!.contains("tradeName"), events[2].after)
        assertNull(events[0].before)

        // A1: the same value again changes nothing and writes no event; the version is still checked.
        client
            .patch("/api/v1/company", """{"tradeName":"ASTRA Demo"}""", "\"3\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.version").value(3))
        assertEquals(3, auditEvents(tenant, "company.update").size)
        client.patch("/api/v1/company", """{"tradeName":"ASTRA Demo"}""", "\"2\"").expectError(412, "VERSION_CONFLICT")
    }

    @Test
    fun `TC-ORG-002-04 NIT normalised and refused, TC-ORG-002-05 invalid body and the first save's required fields`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, update)
        val required = client.patch("/api/v1/company", """{"legalName":"Demo"}""", "\"0\"").expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("nit" to "REQUIRED", "fiscalAddress" to "REQUIRED"), fieldErrors(required))
        val invalid =
            client
                .patch(
                    "/api/v1/company",
                    """{"legalName":"${"x".repeat(201)}","dteEmail":"sin-arroba","active":true,"nit":"12A4"}""",
                    "\"0\"",
                ).expectError(400, "VALIDATION_FAILED")
        assertEquals(
            setOf("active" to "UNKNOWN_FIELD", "legalName" to "TOO_LONG", "dteEmail" to "INVALID_FORMAT", "nit" to "INVALID_FORMAT"),
            fieldErrors(invalid).toSet(),
        )
        client.patch("/api/v1/company", """{"nit":"1"}""", "\"0\"").expectError(400, "VALIDATION_FAILED")
        assertTrue(TestTenants.query(tenant, "SELECT id FROM company_profile").isEmpty())
        client
            .patch(
                "/api/v1/company",
                """{"legalName":"Demo","nit":"001234567-k","fiscalAddress":"Zona 4"}""",
                "\"0\"",
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.nit").value("1234567K"))
        client
            .patch("/api/v1/company", """{"legalName":null}""", "\"1\"")
            .expectError(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-ORG-001-06 the regimes, TC-ORG-002-12 set and change them, TC-ORG-002-13 not required`() {
        val tenant = TestTenants.create()
        val admin = signedIn(tenant, update)
        // A company never saved, and a first save without regimes: both null (TC-ORG-001-06, TC-ORG-002-13).
        signedIn(tenant)
            .get("/api/v1/company")
            .andExpect(jsonPath("$.vatRegime").value(null as Any?))
            .andExpect(jsonPath("$.isrRegime").value(null as Any?))
        admin
            .patch("/api/v1/company", firstSave, "\"0\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.vatRegime").value(null as Any?))
            .andExpect(jsonPath("$.isrRegime").value(null as Any?))
        assertEquals(1, auditEvents(tenant, "company.update").size)
        assertFalse(auditEvents(tenant, "company.update")[0].after!!.contains("Regime"))

        // Set both, then change the ISR one.
        admin
            .patch("/api/v1/company", """{"vatRegime":"GENERAL_12","isrRegime":"UTILIDADES"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.vatRegime").value("GENERAL_12"))
            .andExpect(jsonPath("$.isrRegime").value("UTILIDADES"))
        admin
            .patch("/api/v1/company", """{"isrRegime":"OPCIONAL_SIMPLIFICADO"}""", "\"2\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.vatRegime").value("GENERAL_12"))
            .andExpect(jsonPath("$.isrRegime").value("OPCIONAL_SIMPLIFICADO"))
        val events = auditEvents(tenant, "company.update")
        assertEquals(3, events.size)
        assertTrue(events[1].before!!.contains("vatRegime") && events[1].after!!.contains("GENERAL_12"), events[1].after)
        assertTrue(events[2].before!!.contains("UTILIDADES") && events[2].after!!.contains("OPCIONAL_SIMPLIFICADO"), events[2].after)
        assertFalse(events[2].after!!.contains("vatRegime"), "only what changed")
        // Any session reads them.
        signedIn(tenant)
            .get("/api/v1/company")
            .andExpect(jsonPath("$.vatRegime").value("GENERAL_12"))
            .andExpect(jsonPath("$.isrRegime").value("OPCIONAL_SIMPLIFICADO"))

        // A value outside the list, and a clear of a regime already set: 400 NOT_ALLOWED_VALUE with `allowed`; nothing written.
        val outside = admin.patch("/api/v1/company", """{"vatRegime":"NO_APLICA","isrRegime":"EXENTO"}""", "\"3\"")
        outside.expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("vatRegime" to "NOT_ALLOWED_VALUE"), fieldErrors(outside))
        assertEquals(
            listOf("GENERAL_12", "PEQUENO", "EXENTO"),
            JsonPath.read<List<String>>(outside.body(), "$.fieldErrors[0].params.allowed"),
        )
        val cleared = admin.patch("/api/v1/company", """{"isrRegime":null,"vatRegime":null}""", "\"3\"")
        cleared.expectError(400, "VALIDATION_FAILED")
        assertEquals(setOf("vatRegime" to "NOT_ALLOWED_VALUE", "isrRegime" to "NOT_ALLOWED_VALUE"), fieldErrors(cleared).toSet())
        assertEquals(
            listOf("UTILIDADES", "OPCIONAL_SIMPLIFICADO", "EXENTO"),
            JsonPath.read<List<String>>(cleared.body(), "$.fieldErrors[?(@.field=='isrRegime')].params.allowed[*]"),
        )
        admin
            .patch("/api/v1/company", """{"tradeName":"X"}""", "\"3\"")
            .andExpect(jsonPath("$.vatRegime").value("GENERAL_12"))
        assertEquals(4, auditEvents(tenant, "company.update").size)
        // The same value again changes nothing (A1); the database refuses to empty a regime (BR-ORG-006).
        admin.patch("/api/v1/company", """{"vatRegime":"GENERAL_12"}""", "\"4\"").andExpect(jsonPath("$.version").value(4))
        assertNotNull(TestTenants.ownerAttempt(tenant, "UPDATE company_profile SET vat_regime = NULL, version = version + 1"))
        assertNotNull(TestTenants.ownerAttempt(tenant, "UPDATE company_profile SET isr_regime = 'OTRO', version = version + 1"))
    }

    @Test
    fun `TC-ORG-002-06 stale If-Match, TC-ORG-002-07 missing If-Match`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, update)
        client.patch("/api/v1/company", firstSave).expectError(428, "VERSION_REQUIRED")
        client
            .patch("/api/v1/company", firstSave, "\"1\"")
            .expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(0))
        client.patch("/api/v1/company", firstSave, "\"0\"").andExpect(status().isOk)
        client.patch("/api/v1/company", """{"tradeName":"Uno"}""", "\"1\"").andExpect(status().isOk)
        client
            .patch("/api/v1/company", """{"tradeName":"Dos"}""", "\"1\"")
            .expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(2))
        assertEquals(2, auditEvents(tenant, "company.update").size)

        // Two first saves at once: one wins, the other answers 412.
        val other = TestTenants.create()
        val first = signedIn(other, update)
        val second = signedIn(other, update)
        val results =
            listOf(first, second)
                .map { c ->
                    CompletableFuture.supplyAsync {
                        c
                            .patch("/api/v1/company", firstSave, "\"0\"")
                            .andReturn()
                            .response.status
                    }
                }.map { it.get(30, TimeUnit.SECONDS) }
        assertEquals(listOf(200, 412), results.sorted())
        assertEquals(1, TestTenants.query(other, "SELECT id FROM company_profile").size)
    }

    @Test
    fun `TC-ORG-002-09 no permission, TC-ORG-002-10 tenant isolation`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        signedIn(a, update).patch("/api/v1/company", firstSave, "\"0\"").andExpect(status().isOk)
        signedIn(b, dimensionRead)
            .patch("/api/v1/company", firstSave, "\"0\"")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("company.update"))
        signedIn(b, update)
            .patch("/api/v1/company", """{"legalName":"Otra","nit":"999","fiscalAddress":"Zona 1"}""", "\"0\"")
            .andExpect(status().isOk)
        assertEquals("Seguridad Demo, S.A.", TestTenants.query(a, "SELECT legal_name FROM company_profile").single()["legal_name"])
    }

    @Test
    fun `TC-ORG-002-11 the database keeps the row`() {
        val tenant = TestTenants.create()
        signedIn(tenant, update).patch("/api/v1/company", firstSave, "\"0\"").andExpect(status().isOk)
        val other = TestTenants.create()
        for (sql in listOf(
            "INSERT INTO company_profile (tenant_id, legal_name, nit, fiscal_address) VALUES ('$tenant', 'Dos', '12', 'Zona')",
            "UPDATE company_profile SET nit = '01234', version = version + 1",
            "UPDATE company_profile SET legal_name = 'Sin versión'",
        )) {
            assertNotNull(TestTenants.ownerAttempt(tenant, sql), sql)
        }
        // Moving the row to another company is refused by the guard (and the policy).
        assertNotNull(TestTenants.ownerAttempt(tenant, "UPDATE company_profile SET tenant_id = '$other', version = version + 1"))
    }

    // ---- UC-ORG-003 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ORG-003-02 create, TC-ORG-003-03 audit event, TC-ORG-003-06 replayed and missing key`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, update, dimensionRead)
        val headers = key()
        val body = """{"code":3,"name":"ASTRA Quetzaltenango","address":"4a calle 10-20 zona 1","department":"QUE"}"""
        val created =
            client
                .post("/api/v1/company/establishments", body, headers)
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.code").value(3))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.department").value("QUE"))
                .andExpect(jsonPath("$.branches.length()").value(0))
                .andExpect(jsonPath("$.createdBy").exists())
        val id = created.read<String>("$.id")
        assertEquals("/api/v1/company/establishments/$id", created.andReturn().response.getHeader("Location"))
        client
            .post("/api/v1/company/establishments", body, headers)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.id").value(id))
        client.post("/api/v1/company/establishments", body).expectError(400, "VALIDATION_FAILED")
        assertEquals(1, TestTenants.query(tenant, "SELECT id FROM fel_establishment").size)
        val events = auditEvents(tenant, "establishment.create")
        assertEquals(1, events.size)
        assertEquals("fel_establishment", events[0].entityType)
        listOf(
            "\"code\": 3",
            "ASTRA Quetzaltenango",
            "4a calle",
            "QUE",
        ).forEach { assertTrue(events[0].after!!.contains(it), events[0].after) }
    }

    @Test
    fun `TC-ORG-003-04 code in use, TC-ORG-003-05 invalid body`() {
        val tenant = TestTenants.create()
        establishment(tenant, 1, active = false)
        val client = signedIn(tenant, update)
        client
            .post("/api/v1/company/establishments", """{"code":1,"name":"Uno","address":"Zona 1"}""", key())
            .expectError(409, "ORG_ESTABLISHMENT_CODE_TAKEN")
            .andExpect(jsonPath("$.params.code").value(1))
        for ((body, expected) in listOf(
            """{"code":0,"name":"N","address":"A"}""" to ("code" to "OUT_OF_RANGE"),
            """{"code":1000,"name":"N","address":"A"}""" to ("code" to "OUT_OF_RANGE"),
            """{"code":"1","name":"N","address":"A"}""" to ("code" to "INVALID_FORMAT"),
            """{"code":2,"address":"A"}""" to ("name" to "REQUIRED"),
            """{"code":2,"name":"N","address":"A","department":"XYZ"}""" to ("department" to "INVALID_FORMAT"),
            """{"code":2,"name":"N","address":"A","active":false}""" to ("active" to "UNKNOWN_FIELD"),
        )) {
            val refused = client.post("/api/v1/company/establishments", body, key()).expectError(400, "VALIDATION_FAILED")
            assertEquals(listOf(expected), fieldErrors(refused), body)
        }
        assertEquals(1, TestTenants.query(tenant, "SELECT id FROM fel_establishment").size)
    }

    @Test
    fun `TC-ORG-003-07 no permission, TC-ORG-003-08 tenant isolation`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        establishment(a, 1)
        signedIn(b, dimensionRead)
            .post("/api/v1/company/establishments", """{"code":1,"name":"Uno","address":"Zona 1"}""", key())
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("company.update"))
        signedIn(b, update).establishment(1)
        assertEquals("Establecimiento 1", TestTenants.query(a, "SELECT name FROM fel_establishment").single()["name"])
    }

    // ---- UC-ORG-004 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-ORG-004-02 partial update and audit, TC-ORG-004-06 stale and missing If-Match, TC-ORG-004-09 no change, invalid body`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, update)
        val id = client.establishment(1)
        val path = "/api/v1/company/establishments/$id"
        client.patch(path, """{"address":"Nueva dirección"}""").expectError(428, "VERSION_REQUIRED")
        client
            .patch(path, """{"address":"Nueva dirección"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.address").value("Nueva dirección"))
            .andExpect(jsonPath("$.name").value("Establecimiento 1"))
            .andExpect(jsonPath("$.branches").value(null as Any?))
        val event = auditEvents(tenant, "establishment.update").single()
        assertTrue(event.before!!.contains("Dirección 1") && event.after!!.contains("Nueva dirección"), event.after)
        assertTrue(event.after!!.contains("\"code\": 1") && !event.after!!.contains("name"), event.after)
        client
            .patch(path, """{"name":"Otro"}""", "\"1\"")
            .expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(2))
        client.patch(path, "{}", "\"2\"").andExpect(status().isOk).andExpect(jsonPath("$.version").value(2))
        assertEquals(1, auditEvents(tenant, "establishment.update").size)
        val invalid = client.patch(path, """{"active":"no","name":null}""", "\"2\"").expectError(400, "VALIDATION_FAILED")
        assertEquals(setOf("active" to "INVALID_FORMAT", "name" to "REQUIRED"), fieldErrors(invalid).toSet())
    }

    @Test
    fun `TC-ORG-004-03 in use by an active branch`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, update)
        val one = client.establishment(1)
        val two = client.establishment(2)
        val region = TestDimensions.region(tenant, "01")
        val active = TestDimensions.branch(tenant, region, "0101")
        val inactive = TestDimensions.branch(tenant, region, "0102")
        pointBranch(tenant, active, one)
        pointBranch(tenant, inactive, one)
        TestDimensions.setActive(tenant, "branch", inactive, false)

        client
            .patch("/api/v1/company/establishments/$one", """{"active":false}""", "\"1\"")
            .expectError(409, "ORG_ESTABLISHMENT_IN_USE")
            .andExpect(jsonPath("$.params.branches").value(1))
        pointBranch(tenant, active, two)
        client
            .patch("/api/v1/company/establishments/$one", """{"active":false}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.active").value(false))
    }

    @Test
    fun `TC-ORG-004-04 a deactivation races a pointer change`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, update)
        val two = client.establishment(2)
        val region = TestDimensions.region(tenant, "01")
        val branch = TestDimensions.branch(tenant, region, "0101")
        PostgresTestContainer.ownerConnection().use { change ->
            change.autoCommit = false
            change.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, tenant.toString())
                it.execute()
            }
            // A branch's change to the establishment, in progress: its guard holds the establishment shared until the commit.
            change.createStatement().executeUpdate(
                "UPDATE branch SET establishment_id = '$two', version = version + 1 WHERE id = '$branch'",
            )
            val deactivation =
                CompletableFuture.supplyAsync {
                    client.patch("/api/v1/company/establishments/$two", """{"active":false}""", "\"1\"").andReturn().response
                }
            Thread.sleep(WAIT_MILLIS)
            assertFalse(deactivation.isDone, "the deactivation waits for the branch's change")
            change.commit()
            val response = deactivation.get(30, TimeUnit.SECONDS)
            assertEquals(409, response.status)
            assertTrue(response.contentAsString.contains("ORG_ESTABLISHMENT_IN_USE"), response.contentAsString)
        }
        assertEquals(true, TestTenants.query(tenant, "SELECT active FROM fel_establishment").single()["active"])
    }

    @Test
    fun `TC-ORG-004-05 the code refused, TC-ORG-004-07 not found and tenant isolation, TC-ORG-004-08 no permission`() {
        val a = TestTenants.create()
        val id = establishment(a, 1)
        val admin = signedIn(a, update)
        val refused =
            admin.patch("/api/v1/company/establishments/$id", """{"code":5}""", "\"1\"").expectError(400, "VALIDATION_FAILED")
        assertEquals(listOf("code" to "UNKNOWN_FIELD"), fieldErrors(refused))
        assertNotNull(TestTenants.ownerAttempt(a, "UPDATE fel_establishment SET code = 5, version = version + 1"))

        val b = TestTenants.create()
        signedIn(b, update)
            .patch("/api/v1/company/establishments/$id", """{"name":"Mío"}""", "\"1\"")
            .expectError(404, "RESOURCE_NOT_FOUND")
        admin
            .patch("/api/v1/company/establishments/${UUID.randomUUID()}", """{"name":"X"}""", "\"1\"")
            .expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(a, dimensionRead)
            .patch("/api/v1/company/establishments/$id", """{"name":"X"}""", "\"1\"")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("company.update"))
        assertEquals("Establecimiento 1", TestTenants.query(a, "SELECT name FROM fel_establishment").single()["name"])
    }

    @Test
    fun `TC-ORG-004-10 the database's guards`() {
        val tenant = TestTenants.create()
        val one = establishment(tenant, 1)
        val two = establishment(tenant, 2, active = false)
        val region = TestDimensions.region(tenant, "01")
        val active = TestDimensions.branch(tenant, region, "0101")
        val inactive = TestDimensions.branch(tenant, region, "0102", active = false)
        pointBranch(tenant, active, one)
        TestTenants.asOwner(tenant) {
            it.createStatement().executeUpdate(
                "UPDATE branch SET establishment_id = '$two', version = version + 1 WHERE id = '$inactive'",
            )
        }
        for (sql in listOf(
            "UPDATE fel_establishment SET active = false, version = version + 1 WHERE id = '$one'",
            "UPDATE branch SET establishment_id = '$two', version = version + 1 WHERE id = '$active'",
            "UPDATE branch SET active = true, version = version + 1 WHERE id = '$inactive'",
            "UPDATE fel_establishment SET name = 'Sin versión' WHERE id = '$one'",
        )) {
            assertNotNull(TestTenants.ownerAttempt(tenant, sql), sql)
        }
        // An inactive branch may stay on an inactive establishment; a branch with none is allowed (decision 6).
        assertNull(
            TestTenants.ownerAttempt(tenant, "UPDATE branch SET establishment_id = NULL, version = version + 1 WHERE id = '$active'"),
        )
    }

    private companion object {
        const val WAIT_MILLIS = 700L
    }
}
