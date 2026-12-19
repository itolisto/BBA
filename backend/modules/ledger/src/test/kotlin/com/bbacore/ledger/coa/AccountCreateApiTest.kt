package com.bbacore.ledger.coa

import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-COA-005: Create a sub-account. */
class AccountCreateApiTest : CoaApiTest() {
    private val create = "account.create"

    /** A tenant with the whole V41 chart: the ids by code. */
    private class Chart(
        val tenant: UUID,
        val ids: Map<String, UUID>,
    )

    private fun chart(): Chart = TestTenants.create().let { Chart(it, ChartFixture.load(it)) }

    private fun key(value: String = UUID.randomUUID().toString()) = mapOf("Idempotency-Key" to value)

    private fun body(
        parentId: Any,
        code: String,
        name: String = "Caja Sucursal Norte",
    ) = """{"parentId":"$parentId","code":"$code","name":"$name"}"""

    private fun TestClient.create(
        body: String,
        headers: Map<String, String> = key(),
    ) = post("/api/v1/accounts", body, headers)

    private fun codes(tenant: UUID): List<String> =
        TestTenants.query(tenant, "SELECT code FROM account ORDER BY code").map { it["code"] as String }

    private fun Chart.unchanged() {
        assertEquals(ChartFixture.rows.size, codes(tenant).size)
        assertEquals(0, auditEvents(tenant, "account.create").size)
    }

    @Test
    fun `TC-COA-005-02 a posting sub-account, TC-COA-005-04 audit event`() {
        val c = chart()
        val client = signedIn(c.tenant, read, create)
        val caller: String = client.get("/api/v1/me").read("$.user.id")
        val before: Int = client.get("/api/v1/account-families").read("$.items[0].postingAccountCount")

        val created =
            client
                .create(body(c.ids.getValue("1110101"), "111010103"))
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.code").value("111010103"))
                .andExpect(jsonPath("$.name").value("Caja Sucursal Norte"))
                .andExpect(jsonPath("$.parentId").value(c.ids.getValue("1110101").toString()))
                .andExpect(jsonPath("$.level").value(6))
                .andExpect(jsonPath("$.family").value("ASSET"))
                .andExpect(jsonPath("$.role").value("POSTING"))
                .andExpect(jsonPath("$.origin").value("COMPANY"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.currency").value("GTQ"))
                .andExpect(jsonPath("$.budgetable").value(false))
                .andExpect(jsonPath("$.requireCostCenter").value(false))
                .andExpect(jsonPath("$.lineCount").value(0))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.createdBy").value(caller))
        val id: String = created.read("$.id")
        created.andExpect(header().string("Location", "/api/v1/accounts/$id"))

        client
            .get("/api/v1/accounts/$id")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.origin").value("COMPANY"))
            .andExpect(jsonPath("$.code").value("111010103"))
        client
            .get("/api/v1/account-families")
            .andExpect(jsonPath("$.items[0].accountCount").value(ChartFixture.rows.count { it.code.startsWith("1") } + 1))
            .andExpect(jsonPath("$.items[0].postingAccountCount").value(before + 1))
        // The catalogue's accounts stay official.
        client.get("/api/v1/accounts/${c.ids.getValue("1110101")}").andExpect(jsonPath("$.origin").value("OFFICIAL"))

        val event = auditEvents(c.tenant, "account.create").single()
        assertEquals(UUID.fromString(id), event.entityId)
        assertEquals(UUID.fromString(caller), event.actorId)
        assertEquals("account", event.entityType)
        val after = checkNotNull(event.after)
        listOf(
            "\"code\": \"111010103\"",
            "\"name\": \"Caja Sucursal Norte\"",
            "\"role\": \"POSTING\"",
            c.ids.getValue("1110101").toString(),
        ).forEach { assertTrue(after.contains(it), after) }
    }

    @Test
    fun `TC-COA-005-03 a grouping sub-account, then one under it`() {
        val c = chart()
        val client = signedIn(c.tenant, read, create)

        val group: String =
            client
                .create(body(c.ids.getValue("11101"), "1110103", "CAJAS DE SUCURSALES"))
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.level").value(5))
                .andExpect(jsonPath("$.role").value("GROUP"))
                .read("$.id")
        client
            .create(body(group, "111010301"))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.role").value("POSTING"))
            .andExpect(jsonPath("$.parentId").value(group))
    }

    @Test
    fun `TC-COA-005-05 parent is a posting account, TC-COA-005-06 parent is inactive`() {
        val c = chart()
        val client = signedIn(c.tenant, read, create)

        client.create(body(c.ids.getValue("111010101"), "111010109")).expectError(422, "COA_PARENT_NOT_GROUP")
        client.create(body(c.ids.getValue("4110103"), "411010301")).expectError(422, "COA_PARENT_INACTIVE")
        c.unchanged()
    }

    @Test
    fun `TC-COA-005-18 a parent inactivated while the creation waits is refused, not a 500 (BR-COA-009)`() {
        val c = chart()
        val client = signedIn(c.tenant, read, create)
        val group: String =
            client
                .create(body(c.ids.getValue("11101"), "1110103", "CAJAS DE SUCURSALES"))
                .andExpect(status().isCreated)
                .read("$.id")
        val pool = Executors.newSingleThreadExecutor()
        PostgresTestContainer.ownerConnection().use { inactivating ->
            inactivating.autoCommit = false
            inactivating.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, c.tenant.toString())
                it.execute()
            }
            // An inactivation in progress: the group is locked and not committed (it has no active sub-account, so its guard passes).
            inactivating.createStatement().executeUpdate("UPDATE account SET status = 'INACTIVE' WHERE code = '1110103'")
            try {
                val creating =
                    pool.submit<Pair<Int, String>> {
                        val response = client.create(body(group, "111010301")).andReturn().response
                        response.status to response.contentAsString
                    }
                Thread.sleep(HOLD_MILLIS)
                assertTrue(!creating.isDone, "the creation waits for the parent")
                inactivating.commit()
                val (code, answer) = creating.get(WAIT_SECONDS, TimeUnit.SECONDS)
                assertEquals(422, code)
                assertTrue(answer.contains("COA_PARENT_INACTIVE"), answer)
            } finally {
                pool.shutdownNow()
            }
        }
        assertEquals(0, codes(c.tenant).count { it == "111010301" })
    }

    @Test
    fun `TC-COA-005-07 code does not extend the parent's`() {
        val c = chart()
        val client = signedIn(c.tenant, read, create)
        val parent = c.ids.getValue("1110101")

        for (code in listOf("111020103", "11101013")) {
            client
                .create(body(parent, code))
                .expectError(422, "COA_CODE_NOT_UNDER_PARENT")
                .andExpect(jsonPath("$.params.parentCode").value("1110101"))
                .andExpect(jsonPath("$.params.length").value(9))
        }
        client
            .create(body(parent, "1110101031"))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("code"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_LONG"))
        c.unchanged()
    }

    @Test
    fun `TC-COA-005-08 code in use, TC-COA-005-09 code that begins an existing account`() {
        val c = chart()
        val client = signedIn(c.tenant, read, create)

        client
            .create(body(c.ids.getValue("1110101"), "111010101"))
            .expectError(409, "COA_CODE_IN_USE")
            .andExpect(jsonPath("$.params.account").value("111010101"))
        // 113020201 hangs from 11302 because 1130202 does not exist; a new 1130202 would sit between them.
        client
            .create(body(c.ids.getValue("11302"), "1130202"))
            .expectError(409, "COA_CODE_IN_USE")
            .andExpect(jsonPath("$.params.account").value("113020201"))
        c.unchanged()
    }

    @Test
    fun `TC-COA-005-10 two requests at once`() {
        val c = chart()
        val person = TestUsers.createUser(c.tenant, read, create)
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val statuses =
            try {
                val results =
                    (1..2).map {
                        val browser = client().also { b -> b.signIn(person.email) }
                        pool.submit<Int> {
                            start.await()
                            browser
                                .create(body(c.ids.getValue("1110101"), "111010103"))
                                .andReturn()
                                .response.status
                        }
                    }
                start.countDown()
                results.map { it.get(WAIT_SECONDS, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }

        assertEquals(listOf(201, 409), statuses.sorted())
        assertEquals(1, codes(c.tenant).count { it == "111010103" })
    }

    @Test
    fun `TC-COA-005-11 invalid body`() {
        val c = chart()
        val client = signedIn(c.tenant, read, create)
        val parent = c.ids.getValue("1110101")

        fun fieldError(
            body: String,
            field: String,
            code: String,
        ) = client
            .create(body)
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[?(@.field == '$field')].code").value(code))

        fieldError("""{"parentId":"$parent","code":"111010103"}""", "name", "REQUIRED")
        fieldError(body(parent, "111010103", "Caja\\tNorte"), "name", "INVALID_FORMAT")
        fieldError(body(parent, "111010103", "N".repeat(201)), "name", "TOO_LONG")
        fieldError(body(parent, "11101a"), "code", "INVALID_FORMAT")
        fieldError(body("x", "111010103"), "parentId", "INVALID_FORMAT")
        fieldError("""{"parentId":"$parent","code":"111010103","name":"Caja","role":"GROUP"}""", "role", "UNKNOWN_FIELD")
        c.unchanged()
    }

    @Test
    fun `TC-COA-005-12 tenant isolation`() {
        val a = chart()
        val b = chart()
        val client = signedIn(b.tenant, read, create)

        val answers =
            listOf(a.ids.getValue("1110101"), UUID.randomUUID()).map { parent ->
                client
                    .create(body(parent, "111010103"))
                    .expectError(400, "VALIDATION_FAILED")
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("parentId"))
                    .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
                    .read<Map<String, Any?>>("$")
                    .filterKeys { it != "traceId" }
            }
        assertEquals(answers[0], answers[1])
        a.unchanged()
        b.unchanged()
    }

    @Test
    fun `TC-COA-005-13 replayed key, missing key, reused key`() {
        val c = chart()
        val client = signedIn(c.tenant, read, create)
        val parent = c.ids.getValue("1110101")
        val key = key()

        val first: String = client.create(body(parent, "111010103"), key).andExpect(status().isCreated).read("$.id")
        client
            .create(body(parent, "111010103"), key)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.id").value(first))
        client.create(body(parent, "111010104"), emptyMap()).expectError(400, "VALIDATION_FAILED")
        client.create(body(parent, "111010104"), key).expectError(422, "IDEMPOTENCY_KEY_REUSED")

        assertEquals(ChartFixture.rows.size + 1, codes(c.tenant).size)
        assertEquals(1, auditEvents(c.tenant, "account.create").size)
    }

    @Test
    fun `TC-COA-005-14 no permission, missing XSRF header`() {
        val c = chart()
        val parent = c.ids.getValue("1110101")

        signedIn(c.tenant, read)
            .create(body(parent, "111010103"))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("account.create"))
        val noHeader = signedIn(c.tenant, read, create).also { it.sendXsrfHeader = false }
        noHeader.create(body(parent, "111010103")).expectError(403, "CSRF_TOKEN_INVALID")
        c.unchanged()
    }

    @Test
    fun `TC-COA-005-19 a posting sub-account with settings`() {
        val c = chart()
        val parent = c.ids.getValue("1110101")
        val costCenter = TestDimensions.costCenter(c.tenant, "02", "Ventas")
        val businessLine = TestDimensions.businessLine(c.tenant, "05", "Abarrotes")
        val client = signedIn(c.tenant, read, create, update)

        val created =
            client
                .create(
                    """{"parentId":"$parent","code":"111010103","name":"Caja Sucursal Norte","requireCostCenter":true,""" +
                        """"requireProject":true,"defaultCostCenterId":"$costCenter","defaultBusinessLineId":"$businessLine"}""",
                ).andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.requireCostCenter").value(true))
                .andExpect(jsonPath("$.requireBusinessLine").value(false))
                .andExpect(jsonPath("$.requireProject").value(true))
                .andExpect(jsonPath("$.defaultCostCenter.code").value("02"))
                .andExpect(jsonPath("$.defaultBusinessLine.name").value("Abarrotes"))
                .andExpect(jsonPath("$.defaultProject").value(null as Any?))
        val id: String = created.read("$.id")
        client
            .get("/api/v1/accounts/$id")
            .andExpect(jsonPath("$.requireCostCenter").value(true))
            .andExpect(jsonPath("$.requireProject").value(true))
            .andExpect(jsonPath("$.defaultCostCenter.id").value(costCenter.toString()))
            .andExpect(jsonPath("$.defaultBusinessLine.code").value("05"))

        val events = auditEvents(c.tenant, "account.create")
        assertEquals(1, events.size)
        val after = events.single().after!!
        assertTrue(after.contains("\"defaultCostCenter\": \"02\"") && after.contains("\"requireProject\": true"), after)
        assertTrue(after.contains("\"code\": \"111010103\""), after)
        assertEquals(0, auditEvents(c.tenant, "account.update").size)
    }

    @Test
    fun `TC-COA-005-20 settings without account update`() {
        val c = chart()
        val parent = c.ids.getValue("1110101")
        val costCenter = TestDimensions.costCenter(c.tenant, "02")
        val client = signedIn(c.tenant, read, create)

        listOf(
            """"requireCostCenter":true""",
            """"requireProject":false""",
            """"defaultCostCenterId":"$costCenter"""",
            """"defaultProjectId":null""",
        ).forEach { setting ->
            client
                .create("""{"parentId":"$parent","code":"111010103","name":"Caja Sucursal Norte",$setting}""")
                .expectError(403, "AUTH_FORBIDDEN")
                .andExpect(jsonPath("$.params.permission").value("account.update"))
        }
        client.create(body(parent, "111010103")).andExpect(status().isCreated)
        assertEquals(ChartFixture.rows.size + 1, codes(c.tenant).size)
        assertEquals(1, auditEvents(c.tenant, "account.create").size)
    }

    @Test
    fun `TC-COA-005-21 settings on a grouping sub-account`() {
        val c = chart()
        val client = signedIn(c.tenant, read, create, update)

        client
            .create("""{"parentId":"${c.ids.getValue("11101")}","code":"1110103","name":"Grupo","requireProject":true}""")
            .expectError(422, "COA_ACCOUNT_NOT_POSTING")
        client
            .create("""{"parentId":"${c.ids.getValue("11101")}","code":"1110103","name":"Grupo","requireProject":false}""")
            .expectError(422, "COA_ACCOUNT_NOT_POSTING")
        c.unchanged()
    }

    @Test
    fun `TC-COA-005-22 an inactive default, another tenant's, another kind's`() {
        val c = chart()
        val parent = c.ids.getValue("1110101")
        val inactive = TestDimensions.project(c.tenant, "007", active = false)
        val businessLine = TestDimensions.businessLine(c.tenant, "05")
        val foreign = TestDimensions.costCenter(TestTenants.create(), "02")
        val client = signedIn(c.tenant, read, create, update)

        client
            .create("""{"parentId":"$parent","code":"111010103","name":"Caja","defaultProjectId":"$inactive"}""")
            .expectError(422, "COA_DEFAULT_DIMENSION_INACTIVE")
            .andExpect(jsonPath("$.params.field").value("defaultProjectId"))
            .andExpect(jsonPath("$.params.code").value("007"))
        val bodies =
            listOf(businessLine, foreign, UUID.randomUUID()).map { id ->
                client
                    .create("""{"parentId":"$parent","code":"111010103","name":"Caja","defaultCostCenterId":"$id"}""")
                    .expectError(400, "VALIDATION_FAILED")
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("defaultCostCenterId"))
                    .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
                    .body()
                    .substringBefore("traceId")
            }
        assertEquals(1, bodies.distinct().size)
        client
            .create("""{"parentId":"$parent","code":"111010103","name":"Caja","defaultCostCenterId":"x","requireProject":null}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[?(@.field=='defaultCostCenterId')].code").value("INVALID_FORMAT"))
            .andExpect(jsonPath("$.fieldErrors[?(@.field=='requireProject')].code").value("REQUIRED"))
        client
            .create("""{"parentId":"$parent","code":"111010103","name":"Caja","budgetable":true}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        c.unchanged()
    }

    private companion object {
        const val WAIT_SECONDS = 30L
        const val HOLD_MILLIS = 1000L
    }
}
