package com.bbacore.ledger.coa

import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-COA-003: Get one account. */
class AccountGetApiTest : CoaApiTest() {
    private fun path(id: Any) = "/api/v1/accounts/$id"

    private val traceId = Regex("\"traceId\":\"[0-9a-f]{32}\"")

    @Test
    fun `TC-COA-003-02 body and ETag`() {
        val tenant = TestTenants.create()
        val ids = ChartFixture.load(tenant)

        val response =
            signedIn(tenant, read)
                .get(path(ids.getValue("111010101")))
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.id").value(ids.getValue("111010101").toString()))
                .andExpect(jsonPath("$.code").value("111010101"))
                .andExpect(jsonPath("$.name").value("Caja Tienda"))
                .andExpect(jsonPath("$.parentId").value(ids.getValue("1110101").toString()))
                .andExpect(jsonPath("$.level").value(6))
                .andExpect(jsonPath("$.family").value("ASSET"))
                .andExpect(jsonPath("$.role").value("POSTING"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.currency").value("GTQ"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.createdBy").value(null as Any?))
                .andExpect(jsonPath("$.updatedBy").value(null as Any?))
                .andExpect(jsonPath("$.sourceNote").value(null as Any?))
                .andExpect(jsonPath("$.lineCount").value(0))
                .andExpect(jsonPath("$.origin").value("OFFICIAL"))

        // Every field is present, null when empty, and nothing else is exposed (of the source columns only the note; no tenant).
        val fields = response.read<Map<String, Any?>>("$").keys
        assertEquals(
            setOf(
                "id",
                "code",
                "name",
                "parentId",
                "level",
                "family",
                "role",
                "status",
                "statusReason",
                "currency",
                "origin",
                "budgetable",
                "requireCostCenter",
                "requireBusinessLine",
                "requireProject",
                "defaultCostCenter",
                "defaultBusinessLine",
                "defaultProject",
                "partnerKind",
                "sourceNote",
                "lineCount",
                "version",
                "createdAt",
                "createdBy",
                "updatedAt",
                "updatedBy",
            ),
            fields,
        )
        assertTrue(Regex("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z$").matches(response.read("$.createdAt")))
    }

    @Test
    fun `TC-COA-003-07 the catalogue's note`() {
        val tenant = TestTenants.create()
        val ids = ChartFixture.load(tenant)

        signedIn(tenant, read)
            .get(path(ids.getValue("113020201")))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.sourceNote").value(org.hamcrest.Matchers.startsWith("No figura la cuenta inmediata 1130202")))
    }

    @Test
    fun `TC-COA-003-03 unknown id`() {
        signedIn(TestTenants.create(), read).get(path(UUID.randomUUID())).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-COA-003-04 tenant isolation`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()
        val accountOfA = ChartFixture.loadSmall(tenantA).getValue("1")
        ChartFixture.loadSmall(tenantB)
        val asB = signedIn(tenantB, read)

        val foreign = asB.get(path(accountOfA)).expectError(404, "RESOURCE_NOT_FOUND").body()
        val unknown = asB.get(path(UUID.randomUUID())).expectError(404, "RESOURCE_NOT_FOUND").body()

        assertEquals(unknown.replace(traceId, ""), foreign.replace(traceId, ""))
        signedIn(tenantA, read).get(path(accountOfA)).andExpect(status().isOk)
    }

    @Test
    fun `TC-COA-003-05 id is not a UUID`() {
        signedIn(TestTenants.create(), read).get(path("abc")).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-COA-003-06 no permission`() {
        val tenant = TestTenants.create()
        val account = ChartFixture.loadSmall(tenant).getValue("1")
        val client = signedIn(tenant, update)

        val existing = client.get(path(account)).expectError(403, "AUTH_FORBIDDEN").body()
        val random = client.get(path(UUID.randomUUID())).expectError(403, "AUTH_FORBIDDEN").body()

        assertEquals(random.replace(traceId, ""), existing.replace(traceId, ""))
    }
}
