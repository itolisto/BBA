package com.bbacore.org.dim

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.util.UUID

/**
 * UC-DIM-001..004 as `org` sees them: the values and their own rules. What needs journal lines or accounts (the usage, a value
 * in use, an account's default) is tested in `ledger`, which can post (`DimensionUsageApiTest`).
 */
class DimensionApiTest : AbstractApiTest() {
    private val read = "dimension.read"
    private val all = arrayOf(read, "dimension.create", "dimension.update", "dimension.delete")

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    /** A path that answers several values (`$.items[*].code`), compared as a list. */
    private fun ResultActions.andExpectList(
        path: String,
        expected: List<Any?>,
    ): ResultActions = also { assertEquals(expected, JsonPath.read<List<Any?>>(body(), path)) }

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun TestClient.create(
        kind: String,
        body: String,
        headers: Map<String, String> = key(),
    ) = post("/api/v1/dimensions/$kind", body, headers)

    private fun rows(
        tenant: UUID,
        sql: String,
        vararg parameters: Any?,
    ) = TestTenants.query(tenant, sql, *parameters)

    // ---- UC-DIM-001 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-DIM-001-02 body and default order`() {
        val tenant = TestTenants.create()
        TestDimensions.costCenter(tenant, "02", "Ventas")
        TestDimensions.costCenter(tenant, "01", "Administración")
        TestDimensions.costCenter(tenant, "03", "Operaciones", active = false)

        signedIn(tenant, read)
            .get("/api/v1/dimensions/cost-centers")
            .andExpect(status().isOk)
            .andExpectList("$.items[*].code", listOf("01", "02", "03"))
            .andExpect(jsonPath("$.items[0].name").value("Administración"))
            .andExpect(jsonPath("$.items[0].active").value(true))
            .andExpect(jsonPath("$.items[2].active").value(false))
            .andExpect(jsonPath("$.items[0].regionId").value(null as Any?))
            .andExpect(jsonPath("$.items[0].department").value(null as Any?))
            .andExpect(jsonPath("$.items[0].owner").value(null as Any?))
            .andExpect(jsonPath("$.items[0].legacyCode").value(null as Any?))
            .andExpect(jsonPath("$.items[0].branchCount").value(null as Any?))
            .andExpect(jsonPath("$.items[0].lineCount").value(0))
            .andExpect(jsonPath("$.items[0].version").value(1))
            .andExpect(jsonPath("$.items[0].createdAt").exists())
            .andExpect(jsonPath("$.page.hasNext").value(false))
    }

    @Test
    fun `TC-DIM-001-14 a lookup-only holder does not read the dimension screen's endpoint`() {
        val tenant = TestTenants.create()
        val region = TestDimensions.region(tenant, "01")
        TestDimensions.branch(tenant, region, "0101")
        val cashier = signedIn(tenant, "dimension.lookup")
        listOf("branches", "regions").forEach { kind ->
            cashier
                .get("/api/v1/dimensions/$kind")
                .expectError(403, "AUTH_FORBIDDEN")
                .andExpect(jsonPath("$.params.permission").value(read))
            signedIn(tenant, read).get("/api/v1/dimensions/$kind").andExpect(status().isOk)
        }
        cashier.get("/api/v1/dimension-lookup/branches").andExpect(status().isOk).andExpect(jsonPath("$.items.length()").value(1))
    }

    @Test
    fun `TC-DIM-001-03 sort by name and an invalid sort`() {
        val tenant = TestTenants.create()
        val b = TestDimensions.project(tenant, "002", "Mismo")
        val a = TestDimensions.project(tenant, "001", "Mismo")
        TestDimensions.project(tenant, "003", "Antes")
        val client = signedIn(tenant, read)
        // Two values with the same name keep the id order (PostgreSQL compares uuids as their text does).
        val tie = listOf(a to "001", b to "002").sortedBy { it.first.toString() }.map { it.second }

        client.get("/api/v1/dimensions/projects", "sort" to "name").andExpectList("$.items[*].code", listOf("003") + tie)
        client
            .get("/api/v1/dimensions/projects", "sort" to "-name")
            .andExpect(jsonPath("$.items[2].code").value("003"))
        client.get("/api/v1/dimensions/projects", "sort" to "owner").expectError(400, "SORT_FIELD_INVALID")
    }

    @Test
    fun `TC-DIM-001-04 filters, A1 a region's branches, A2 search, A3 active only`() {
        val tenant = TestTenants.create()
        val r1 = TestDimensions.region(tenant, "01")
        val r2 = TestDimensions.region(tenant, "02")
        TestDimensions.branch(tenant, r1, "0101", "ASTRA Zona 12")
        TestDimensions.branch(tenant, r2, "0201", "Escuintla")
        TestDimensions.branch(tenant, r2, "0202", "Retalhuleu", active = false)
        val client = signedIn(tenant, read)

        client
            .get("/api/v1/dimensions/regions")
            .andExpectList("$.items[*].branchCount", listOf(1, 2))
            .andExpect(jsonPath("$.items[0].lineCount").value(null as Any?))
        client
            .get("/api/v1/dimensions/branches", "regionId" to r1.toString())
            .andExpectList("$.items[*].code", listOf("0101"))
            .andExpect(jsonPath("$.items[0].regionId").value(r1.toString()))
            .andExpect(jsonPath("$.items[0].regionCode").value("01"))
        client
            .get("/api/v1/dimensions/branches", "active" to "true")
            .andExpectList("$.items[*].code", listOf("0101", "0201"))
        client.get("/api/v1/dimensions/branches", "q" to "escu").andExpectList("$.items[*].code", listOf("0201"))
        client.get("/api/v1/dimensions/branches", "q" to "02").andExpectList("$.items[*].code", listOf("0201", "0202"))
        // Accents are ignored both ways.
        TestDimensions.costCenter(tenant, "05", "Logística")
        client.get("/api/v1/dimensions/cost-centers", "q" to "logistica").andExpectList("$.items[*].code", listOf("05"))
        // The owner is searched too, as in the prototype.
        val sales = TestDimensions.costCenter(tenant, "02", "Ventas")
        TestTenants.asOwner(tenant) {
            it.createStatement().executeUpdate(
                "UPDATE cost_center SET owner = 'Gerencia Comercial', version = version + 1 WHERE id = '$sales'",
            )
        }
        client.get("/api/v1/dimensions/cost-centers", "q" to "comercial").andExpectList("$.items[*].code", listOf("02"))
        // Another tenant's region gives an empty list.
        val foreign = TestDimensions.region(TestTenants.create(), "01")
        client.get("/api/v1/dimensions/branches", "regionId" to foreign.toString()).andExpect(jsonPath("$.items.length()").value(0))
    }

    @Test
    fun `TC-DIM-001-06 invalid parameters, TC-DIM-001-07 unknown kind`() {
        val client = signedIn(TestTenants.create(), read)
        for ((kind, param, value) in listOf(
            Triple("regions", "active", "si"),
            Triple("regions", "q", "x".repeat(51)),
            Triple("projects", "regionId", UUID.randomUUID().toString()),
            Triple("branches", "regionId", "abc"),
            Triple("regions", "foo", "1"),
        )) {
            client
                .get(
                    "/api/v1/dimensions/$kind",
                    param to value,
                ).expectError(400, "QUERY_PARAM_INVALID")
                .andExpect(jsonPath("$.params.param").value(param))
        }
        client.get("/api/v1/dimensions/regions", "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        client.get("/api/v1/dimensions/agencies").expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-DIM-001-08 no permission`() {
        signedIn(TestTenants.create(), "account.read")
            .get("/api/v1/dimensions/regions")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(read))
    }

    @Test
    fun `TC-DIM-001-10 tenant isolation`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        TestDimensions.costCenter(a, "09", "De A")
        TestDimensions.businessLine(a, "09", "De A")
        TestDimensions.costCenter(b, "01", "De B")
        val client = signedIn(b, read)

        client.get("/api/v1/dimensions/cost-centers").andExpectList("$.items[*].code", listOf("01"))
        for (kind in listOf("regions", "branches", "business-lines", "projects")) {
            client.get("/api/v1/dimensions/$kind").andExpect(jsonPath("$.items.length()").value(0))
        }
    }

    // ---- UC-DIM-002 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-DIM-002-02 create each kind, TC-DIM-002-03 audit event`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, *all)
        val caller: String = client.get("/api/v1/me").read("$.user.id")

        val region: String =
            client
                .create("regions", """{"code":"04","name":"Región Nororiente"}""")
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.branchCount").value(0))
                .andExpect(jsonPath("$.createdBy").value(caller))
                .read("$.id")
        client
            .create("branches", """{"code":"0405","name":"Puerto Barrios","regionId":"$region","department":"IZA"}""")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.regionCode").value("04"))
            .andExpect(jsonPath("$.department").value("IZA"))
            .andExpect(jsonPath("$.lineCount").value(0))
        client
            .create("cost-centers", """{"code":"07","name":"  Finanzas ","owner":"Gerencia Financiera"}""")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.name").value("Finanzas"))
            .andExpect(jsonPath("$.owner").value("Gerencia Financiera"))
        val line: String =
            client
                .create("business-lines", """{"code":"08","name":"Panadería","legacyCode":"LN-PAN"}""")
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.legacyCode").value("LN-PAN"))
                .read("$.id")
        client.create("projects", """{"code":"001","name":"Apertura"}""").andExpect(status().isCreated)

        val event = auditEvents(tenant, "dimension.create").single { it.entityId == UUID.fromString(line) }
        assertEquals("business_line", event.entityType)
        assertEquals(UUID.fromString(caller), event.actorId)
        assertTrue(event.after!!.contains("\"code\": \"08\"") && event.after!!.contains("\"legacyCode\": \"LN-PAN\""), event.after)
        assertEquals(5, auditEvents(tenant, "dimension.create").size)
    }

    @Test
    fun `TC-DIM-002-04 code shape, TC-DIM-002-08 invalid body`() {
        val tenant = TestTenants.create()
        val region = TestDimensions.region(tenant, "01")
        val client = signedIn(tenant, *all)

        for ((kind, body) in listOf(
            "regions" to """{"code":"1","name":"X"}""",
            "branches" to """{"code":"011","name":"X","regionId":"$region"}""",
            "projects" to """{"code":"0001","name":"X"}""",
            "cost-centers" to """{"code":"A1","name":"X"}""",
        )) {
            client
                .create(kind, body)
                .expectError(400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.fieldErrors[0].field").value("code"))
                .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        }
        client.create("projects", """{"code":"001"}""").andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        client
            .create(
                "projects",
                """{"code":"001","name":"${"x".repeat(81)}"}""",
            ).andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_LONG"))
        client
            .create(
                "projects",
                """{"code":"001","name":"X","owner":"Y"}""",
            ).andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        client
            .create("branches", """{"code":"0101","name":"X","regionId":"$region","department":"XYZ"}""")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("department"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        client
            .create(
                "regions",
                """{"code":"02","name":"X","active":false}""",
            ).andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        client.create("branches", """{"code":"0101","name":"X"}""").andExpect(jsonPath("$.fieldErrors[0].field").value("regionId"))
        assertEquals(0, rows(tenant, "SELECT 1 FROM project").size + rows(tenant, "SELECT 1 FROM branch").size)
    }

    @Test
    fun `TC-DIM-002-05 code in use, TC-DIM-002-11 tenant isolation`() {
        val tenant = TestTenants.create()
        TestDimensions.costCenter(tenant, "02", active = false)
        val client = signedIn(tenant, *all)

        client
            .create(
                "cost-centers",
                """{"code":"02","name":"Ventas"}""",
            ).expectError(409, "DIM_CODE_TAKEN")
            .andExpect(jsonPath("$.params.code").value("02"))
        client.create("business-lines", """{"code":"02","name":"Mensajería"}""").andExpect(status().isCreated)

        val other = TestTenants.create()
        signedIn(other, *all).create("cost-centers", """{"code":"02","name":"Ventas"}""").andExpect(status().isCreated)
        assertEquals(1, rows(tenant, "SELECT 1 FROM cost_center").size)
    }

    @Test
    fun `TC-DIM-002-06 branch outside its region, TC-DIM-002-07 unknown region and another tenant's`() {
        val tenant = TestTenants.create()
        val r1 = TestDimensions.region(tenant, "01")
        TestDimensions.region(tenant, "02")
        val client = signedIn(tenant, *all)

        client
            .create("branches", """{"code":"0201","name":"X","regionId":"$r1"}""")
            .expectError(422, "DIM_BRANCH_CODE_NOT_UNDER_REGION")
            .andExpect(jsonPath("$.params.region").value("01"))
        val foreign = TestDimensions.region(TestTenants.create(), "01")
        val unknown =
            client
                .create(
                    "branches",
                    """{"code":"0101","name":"X","regionId":"${UUID.randomUUID()}"}""",
                ).expectError(400, "VALIDATION_FAILED")
                .body()
        val other =
            client
                .create(
                    "branches",
                    """{"code":"0101","name":"X","regionId":"$foreign"}""",
                ).expectError(400, "VALIDATION_FAILED")
                .body()
        assertTrue(unknown.contains("REFERENCE_NOT_FOUND") && unknown.contains("regionId"))
        assertEquals(unknown.substringBefore("traceId"), other.substringBefore("traceId"))
    }

    @Test
    fun `TC-DIM-002-09 replayed and missing key, A1`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, *all)
        val headers = key()

        val first: String = client.create("projects", """{"code":"001","name":"X"}""", headers).andExpect(status().isCreated).read("$.id")
        val second: String = client.create("projects", """{"code":"001","name":"X"}""", headers).andExpect(status().isCreated).read("$.id")
        assertEquals(first, second)
        client.create("projects", """{"code":"002","name":"X"}""", emptyMap()).expectError(400, "VALIDATION_FAILED")
        assertEquals(1, rows(tenant, "SELECT 1 FROM project").size)
        assertEquals(1, auditEvents(tenant, "dimension.create").size)
    }

    @Test
    fun `TC-DIM-002-10 no permission`() {
        signedIn(TestTenants.create(), read)
            .create("projects", """{"code":"001","name":"X"}""")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("dimension.create"))
    }

    // ---- UC-DIM-003 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-DIM-003-02 partial update, TC-DIM-003-09 nothing changes, TC-DIM-003-04 stale If-Match`() {
        val tenant = TestTenants.create()
        val id = TestDimensions.costCenter(tenant, "02", "Ventas")
        val client = signedIn(tenant, *all)
        val caller: String = client.get("/api/v1/me").read("$.user.id")

        client
            .patch(
                "/api/v1/dimensions/cost-centers/$id",
                "{}",
                "\"1\"",
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.version").value(1))
        assertEquals(0, auditEvents(tenant, "dimension.update").size)
        client
            .patch("/api/v1/dimensions/cost-centers/$id", """{"owner":"Finanzas"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.owner").value("Finanzas"))
            .andExpect(jsonPath("$.name").value("Ventas"))
            .andExpect(jsonPath("$.active").value(true))
            .andExpect(jsonPath("$.updatedBy").value(caller))
        client
            .patch("/api/v1/dimensions/cost-centers/$id", """{"owner":null,"active":false}""", "\"2\"")
            .andExpect(jsonPath("$.owner").value(null as Any?))
            .andExpect(jsonPath("$.active").value(false))
        client
            .patch("/api/v1/dimensions/cost-centers/$id", """{"name":"Otro"}""", "\"1\"")
            .expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(3))
        assertEquals("Ventas", rows(tenant, "SELECT name FROM cost_center").single()["name"])
        assertEquals(2, auditEvents(tenant, "dimension.update").size)
    }

    @Test
    fun `TC-DIM-003-03 audit event`() {
        val tenant = TestTenants.create()
        val branch = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101", "Zona 12")
        signedIn(tenant, *all)
            .patch("/api/v1/dimensions/branches/$branch", """{"name":"ASTRA Zona 12","department":"GUA"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.department").value("GUA"))

        val event = auditEvents(tenant, "dimension.update").single()
        assertEquals("branch", event.entityType)
        assertEquals(branch, event.entityId)
        assertTrue(event.before!!.contains("\"code\": \"0101\"") && event.before!!.contains("\"name\": \"Zona 12\""), event.before)
        assertTrue(event.after!!.contains("\"department\": \"GUA\"") && !event.after!!.contains("active"), event.after)
    }

    @Test
    fun `TC-DIM-003-05 missing If-Match, TC-DIM-003-06 code and region refused, TC-DIM-003-07 invalid body`() {
        val tenant = TestTenants.create()
        val region = TestDimensions.region(tenant, "01")
        val branch = TestDimensions.branch(tenant, region, "0101")
        val project = TestDimensions.project(tenant, "001")
        val client = signedIn(tenant, *all)

        client.patch("/api/v1/dimensions/projects/$project", """{"name":"X"}""").expectError(428, "VERSION_REQUIRED")
        client
            .patch("/api/v1/dimensions/branches/$branch", """{"code":"0102"}""", "\"1\"")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("code"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        client
            .patch("/api/v1/dimensions/branches/$branch", """{"regionId":"$region"}""", "\"1\"")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("regionId"))
        val body =
            client
                .patch("/api/v1/dimensions/projects/$project", """{"active":"no","name":null,"owner":"x"}""", "\"1\"")
                .expectError(400, "VALIDATION_FAILED")
                .body()
        assertTrue(body.contains("\"field\":\"active\",\"code\":\"INVALID_FORMAT\""), body)
        assertTrue(body.contains("\"field\":\"name\",\"code\":\"REQUIRED\""), body)
        assertTrue(body.contains("\"field\":\"owner\",\"code\":\"UNKNOWN_FIELD\""), body)
        assertEquals(listOf(1L, 1L), rows(tenant, "SELECT version FROM branch UNION ALL SELECT version FROM project").map { it["version"] })
    }

    @Test
    fun `TC-DIM-003-08 the database keeps codes`() {
        val tenant = TestTenants.create()
        val r1 = TestDimensions.region(tenant, "01")
        val r2 = TestDimensions.region(tenant, "02")
        TestDimensions.branch(tenant, r1, "0101")
        for (sql in listOf(
            "UPDATE region SET code = '03', version = version + 1 WHERE id = '$r1'",
            "UPDATE branch SET code = '0102', version = version + 1",
            "UPDATE branch SET region_id = '$r2', region_code = '02', version = version + 1",
        )) {
            val refused = runCatching { TestTenants.asOwner(tenant) { it.createStatement().executeUpdate(sql) } }
            assertTrue(refused.exceptionOrNull() is SQLException, sql)
        }
        val region = TestDimensions.region(tenant, "05")
        val noVersion =
            runCatching {
                TestTenants.asOwner(
                    tenant,
                ) { it.createStatement().executeUpdate("UPDATE region SET name = 'x' WHERE id = '$region'") }
            }
        assertTrue(noVersion.exceptionOrNull() is SQLException, "the version goes up by one")
        assertEquals("0101", rows(tenant, "SELECT code FROM branch").single()["code"])
    }

    @Test
    fun `TC-DIM-003-10 not found, other kind, other tenant, TC-DIM-003-11 no permission, TC-DIM-003-12 missing XSRF header`() {
        val a = TestTenants.create()
        val id = TestDimensions.costCenter(a, "02")
        val owner = signedIn(a, *all)

        owner.patch("/api/v1/dimensions/business-lines/$id", """{"name":"X"}""", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        owner
            .patch(
                "/api/v1/dimensions/cost-centers/${UUID.randomUUID()}",
                """{"name":"X"}""",
                "\"1\"",
            ).expectError(404, "RESOURCE_NOT_FOUND")
        owner.patch("/api/v1/dimensions/cost-centers/abc", """{"name":"X"}""", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(
            TestTenants.create(),
            *all,
        ).patch("/api/v1/dimensions/cost-centers/$id", """{"name":"X"}""", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(a, read)
            .patch("/api/v1/dimensions/cost-centers/$id", """{"name":"X"}""", "\"1\"")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("dimension.update"))
        signedIn(a, *all)
            .apply { sendXsrfHeader = false }
            .patch("/api/v1/dimensions/cost-centers/$id", """{"name":"X"}""", "\"1\"")
            .expectError(403, "CSRF_TOKEN_INVALID")
        assertEquals("Centro 02", rows(a, "SELECT name FROM cost_center").single()["name"])
    }

    @Test
    fun `TC-DIM-003-13 an inactivation behind a posting past the lock timeout, TC-DIM-004-10 a delete likewise`() {
        val tenant = TestTenants.create()
        val id = TestDimensions.costCenter(tenant, "02")
        val client = signedIn(tenant, *all)
        PostgresTestContainer.ownerConnection().use { posting ->
            posting.autoCommit = false
            posting.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, tenant.toString())
                it.execute()
            }
            // A posting in progress holds the value shared until it commits (UC-JRN-001 step 6, BR-JRN-013).
            posting.createStatement().execute("SELECT 1 FROM cost_center WHERE id = '$id' FOR SHARE")

            client
                .patch("/api/v1/dimensions/cost-centers/$id", """{"active":false}""", "\"1\"")
                .expectError(503, "SERVICE_UNAVAILABLE")
                .andExpect(header().string("Retry-After", "1"))
            client.delete("/api/v1/dimensions/cost-centers/$id", "\"1\"").expectError(503, "SERVICE_UNAVAILABLE")
            posting.rollback()
        }
        assertEquals(listOf(true), rows(tenant, "SELECT active FROM cost_center").map { it["active"] })
        client.patch("/api/v1/dimensions/cost-centers/$id", """{"active":false}""", "\"1\"").andExpect(status().isOk)
    }

    // ---- UC-DIM-004 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-DIM-004-02 delete and its audit event, TC-DIM-004-06 stale and missing If-Match`() {
        val tenant = TestTenants.create()
        val id = TestDimensions.businessLine(tenant, "08", "Panadería")
        val client = signedIn(tenant, *all)

        client.delete("/api/v1/dimensions/business-lines/$id").expectError(428, "VERSION_REQUIRED")
        client
            .delete(
                "/api/v1/dimensions/business-lines/$id",
                "\"2\"",
            ).expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(1))
        client.delete("/api/v1/dimensions/business-lines/$id", "\"1\"").andExpect(status().isNoContent)

        assertEquals(0, rows(tenant, "SELECT 1 FROM business_line").size)
        val event = auditEvents(tenant, "dimension.delete").single()
        assertEquals("WARNING", event.severity)
        assertEquals("business_line", event.entityType)
        assertTrue(event.before!!.contains("\"code\": \"08\"") && event.before!!.contains("\"name\": \"Panadería\""), event.before)
    }

    @Test
    fun `TC-DIM-004-04 region with branches`() {
        val tenant = TestTenants.create()
        val region = TestDimensions.region(tenant, "04")
        TestDimensions.branch(tenant, region, "0401", active = false)

        signedIn(tenant, *all)
            .delete("/api/v1/dimensions/regions/$region", "\"1\"")
            .expectError(409, "DIM_REGION_HAS_BRANCHES")
            .andExpect(jsonPath("$.params.branches").value(1))
        assertEquals(1, rows(tenant, "SELECT 1 FROM region").size)
        assertEquals(0, auditEvents(tenant, "dimension.delete").size)
    }

    @Test
    fun `TC-DIM-004-08 not found and tenant isolation, TC-DIM-004-09 no permission`() {
        val a = TestTenants.create()
        val id = TestDimensions.project(a, "001")

        signedIn(TestTenants.create(), *all).delete("/api/v1/dimensions/projects/$id", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(a, *all).delete("/api/v1/dimensions/projects/${UUID.randomUUID()}", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        signedIn(a, read, "dimension.update")
            .delete("/api/v1/dimensions/projects/$id", "\"1\"")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("dimension.delete"))
        assertEquals(1, rows(a, "SELECT 1 FROM project").size)
    }
}
