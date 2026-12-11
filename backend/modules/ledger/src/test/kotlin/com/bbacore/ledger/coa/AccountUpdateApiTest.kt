package com.bbacore.ledger.coa

import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** UC-COA-004: Update an account's control settings. */
class AccountUpdateApiTest : CoaApiTest() {
    private fun path(id: Any) = "/api/v1/accounts/$id"

    private val posting = "111010101"
    private val json = JsonMapper()

    private fun untouched(
        tenant: UUID,
        id: UUID,
    ) {
        val row = accountRow(tenant, id)
        assertEquals(1L, row["version"])
        assertEquals(
            listOf(false, false, false, false),
            listOf(row["budgetable"], row["require_cost_center"], row["require_business_line"], row["require_project"]),
        )
        assertNull(row["updated_by"])
        assertEquals(0, auditEvents(tenant, "account.update").size)
    }

    @Test
    fun `TC-COA-004-02 partial update`() {
        val tenant = TestTenants.create()
        val account = ChartFixture.loadSmall(tenant).getValue(posting)
        val client = signedIn(tenant, read, update)
        val caller: String = client.get("/api/v1/me").read("$.user.id")

        client
            .patch(path(account), """{"budgetable":true}""", ifMatch = "\"1\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.version").value(2))
            .andExpect(jsonPath("$.budgetable").value(true))
            .andExpect(jsonPath("$.requireCostCenter").value(false))
            .andExpect(jsonPath("$.requireBusinessLine").value(false))
            .andExpect(jsonPath("$.requireProject").value(false))
            .andExpect(jsonPath("$.updatedBy").value(caller))

        val row = accountRow(tenant, account)
        assertEquals(2L, row["version"])
        assertEquals(true, row["budgetable"])
        assertEquals(UUID.fromString(caller), row["updated_by"])
        // The saved version is what the next read hands out.
        client.get(path(account)).andExpect(header().string("ETag", "\"2\"")).andExpect(jsonPath("$.budgetable").value(true))
    }

    @Test
    fun `TC-COA-004-03 audit event`() {
        val tenant = TestTenants.create()
        val account = ChartFixture.loadSmall(tenant).getValue(posting)
        val client = signedIn(tenant, read, update)
        val caller: String = client.get("/api/v1/me").read("$.user.id")

        client
            .patch(
                path(account),
                """{"budgetable":true,"requireCostCenter":true,"requireProject":false}""",
                "\"1\"",
            ).andExpect(status().isOk)

        val event = auditEvents(tenant, "account.update").single()
        assertEquals("USER", event.actorType)
        assertEquals(UUID.fromString(caller), event.actorId)
        assertEquals("account", event.entityType)
        assertEquals(account, event.entityId)
        // Exactly the two fields that changed, and the account's code; requireProject was sent with its stored value.
        assertEquals(
            mapOf("code" to posting, "budgetable" to false, "requireCostCenter" to false),
            json.readValue(event.before, Map::class.java),
        )
        assertEquals(
            mapOf("code" to posting, "budgetable" to true, "requireCostCenter" to true),
            json.readValue(event.after, Map::class.java),
        )
        assertEquals(client.address, event.ip)
    }

    @Test
    fun `TC-COA-004-04 stale If-Match gives 412`() {
        val tenant = TestTenants.create()
        val account = ChartFixture.loadSmall(tenant).getValue(posting)
        val client = signedIn(tenant, read, update)
        client.patch(path(account), """{"budgetable":true}""", "\"1\"").andExpect(status().isOk)

        client
            .patch(path(account), """{"requireProject":true}""", "\"1\"")
            .expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(2))

        val row = accountRow(tenant, account)
        assertEquals(2L, row["version"])
        assertEquals(false, row["require_project"])
        assertEquals(1, auditEvents(tenant, "account.update").size)
    }

    @Test
    fun `TC-COA-004-06 missing If-Match`() {
        val tenant = TestTenants.create()
        val account = ChartFixture.loadSmall(tenant).getValue(posting)
        val client = signedIn(tenant, read, update)

        client.patch(path(account), """{"budgetable":true}""").expectError(428, "VERSION_REQUIRED")
        client
            .patch(path(account), """{"budgetable":true}""", "W/\"1\"")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("If-Match"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))

        untouched(tenant, account)
    }

    @Test
    fun `TC-COA-004-07 grouping account`() {
        val tenant = TestTenants.create()
        val group = ChartFixture.loadSmall(tenant).getValue("1")

        signedIn(tenant, read, update).patch(path(group), """{"budgetable":true}""", "\"1\"").expectError(422, "COA_ACCOUNT_NOT_POSTING")

        untouched(tenant, group)
    }

    @Test
    fun `TC-COA-004-09 official fields are not editable`() {
        val tenant = TestTenants.create()
        val account = ChartFixture.loadSmall(tenant).getValue(posting)

        signedIn(tenant, read, update)
            .patch(path(account), """{"name":"Otro","budgetable":true}""", "\"1\"")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors.length()").value(1))
            .andExpect(jsonPath("$.fieldErrors[0].field").value("name"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))

        assertEquals("Caja Tienda", accountRow(tenant, account)["name"])
        untouched(tenant, account)
    }

    @Test
    fun `TC-COA-004-10 wrong type and null`() {
        val tenant = TestTenants.create()
        val account = ChartFixture.loadSmall(tenant).getValue(posting)

        signedIn(tenant, read, update)
            .patch(path(account), """{"budgetable":"si","requireProject":null}""", "\"1\"")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors.length()").value(2))
            .andExpect(jsonPath("$.fieldErrors[?(@.field=='budgetable')].code").value("INVALID_FORMAT"))
            .andExpect(jsonPath("$.fieldErrors[?(@.field=='requireProject')].code").value("REQUIRED"))

        untouched(tenant, account)
    }

    @Test
    fun `TC-COA-004-11 nothing changes`() {
        val tenant = TestTenants.create()
        val account = ChartFixture.loadSmall(tenant).getValue(posting)
        val client = signedIn(tenant, read, update)

        client
            .patch(path(account), "{}", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
            .andExpect(jsonPath("$.version").value(1))
        client
            .patch(
                path(account),
                """{"budgetable":false,"requireProject":false}""",
                "\"1\"",
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.version").value(1))
        // The version check still applies when nothing would change.
        client.patch(path(account), "{}", "\"7\"").expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(1))

        untouched(tenant, account)
    }

    @Test
    fun `TC-COA-004-12 tenant isolation`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()
        val accountOfA = ChartFixture.loadSmall(tenantA).getValue(posting)
        ChartFixture.loadSmall(tenantB)

        signedIn(tenantB, read, update).patch(path(accountOfA), """{"budgetable":true}""", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")

        untouched(tenantA, accountOfA)
        assertEquals(0, auditEvents(tenantB, "account.update").size)
    }

    @Test
    fun `TC-COA-004-13 no permission`() {
        val tenant = TestTenants.create()
        val account = ChartFixture.loadSmall(tenant).getValue(posting)
        val reader = signedIn(tenant, read)

        reader
            .patch(path(account), """{"budgetable":true}""", "\"1\"")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("account.update"))
        // The same answer whether or not the id exists.
        reader.patch(path(UUID.randomUUID()), """{"budgetable":true}""", "\"1\"").expectError(403, "AUTH_FORBIDDEN")

        untouched(tenant, account)
    }

    @Test
    fun `TC-COA-004-15 missing XSRF header`() {
        val tenant = TestTenants.create()
        val account = ChartFixture.loadSmall(tenant).getValue(posting)
        val client = signedIn(tenant, read, update).apply { sendXsrfHeader = false }

        client.patch(path(account), """{"budgetable":true}""", "\"1\"").expectError(403, "CSRF_TOKEN_INVALID")

        untouched(tenant, account)
    }

    @Test
    fun `UC-COA-004 E5 unknown id and an id that is not a UUID`() {
        val client = signedIn(TestTenants.create(), read, update)

        client.patch(path(UUID.randomUUID()), """{"budgetable":true}""", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        client.patch(path("abc"), """{"budgetable":true}""", "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-COA-004-21 the partner kind is set and cleared, audited, TC-COA-004-22 only a kind, only on a posting account`() {
        val tenant = TestTenants.create()
        val chart = ChartFixture.loadSmall(tenant)
        val account = chart.getValue(posting)
        val client = signedIn(tenant, read, update)

        client
            .patch(path(account), """{"partnerKind":"SUPPLIER"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.partnerKind").value("SUPPLIER"))
            .andExpect(jsonPath("$.version").value(2))
        assertEquals("SUPPLIER", accountRow(tenant, account)["partner_kind"])
        client
            .patch(path(account), """{"partnerKind":null}""", "\"2\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.partnerKind").value(null as Any?))
        val events = auditEvents(tenant, "account.update")
        assertEquals(
            setOf(mapOf("code" to posting, "partnerKind" to "SUPPLIER"), mapOf("code" to posting, "partnerKind" to null)),
            events.map { json.readValue(it.after, Map::class.java) }.toSet(),
        )

        // E4: a value that is not a kind; E1: a grouping account takes no setting.
        client
            .patch(path(account), """{"partnerKind":"TERCERO"}""", "\"3\"")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("partnerKind"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
        client
            .patch(path(chart.getValue("1")), """{"partnerKind":"CUSTOMER"}""", "\"1\"")
            .expectError(422, "COA_ACCOUNT_NOT_POSTING")
        assertEquals(3L, accountRow(tenant, account)["version"])
    }

    @Test
    fun `TC-COA-004-23 the employee kind`() {
        val tenant = TestTenants.create()
        val account = ChartFixture.loadSmall(tenant).getValue(posting)

        signedIn(tenant, read, update)
            .patch(path(account), """{"partnerKind":"EMPLOYEE"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.partnerKind").value("EMPLOYEE"))
        assertEquals("EMPLOYEE", accountRow(tenant, account)["partner_kind"])
    }
}
