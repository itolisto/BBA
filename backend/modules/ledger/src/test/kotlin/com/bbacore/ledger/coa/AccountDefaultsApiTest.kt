package com.bbacore.ledger.coa

import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.util.UUID

/** UC-COA-004's default dimensions (BR-DIM-002) and their answer in UC-COA-002 and UC-COA-003. */
class AccountDefaultsApiTest : CoaApiTest() {
    private fun path(id: Any) = "/api/v1/accounts/$id"

    private val posting = "111010101"

    @Test
    fun `TC-COA-004-16 defaults`() {
        val tenant = TestTenants.create()
        val account = ChartFixture.loadSmall(tenant).getValue(posting)
        val costCenter = TestDimensions.costCenter(tenant, "02", "Ventas")
        val businessLine = TestDimensions.businessLine(tenant, "05", "Abarrotes")
        val client = signedIn(tenant, read, update)

        client
            .patch(path(account), """{"defaultCostCenterId":"$costCenter","defaultBusinessLineId":"$businessLine"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.defaultCostCenter.id").value(costCenter.toString()))
            .andExpect(jsonPath("$.defaultCostCenter.code").value("02"))
            .andExpect(jsonPath("$.defaultCostCenter.name").value("Ventas"))
            .andExpect(jsonPath("$.defaultCostCenter.active").value(true))
            .andExpect(jsonPath("$.defaultBusinessLine.code").value("05"))
            .andExpect(jsonPath("$.defaultProject").value(null as Any?))
            .andExpect(jsonPath("$.version").value(2))
        client
            .get("/api/v1/accounts", "family" to "ASSET")
            .andExpect(jsonPath("$.items[?(@.code=='$posting')].defaultCostCenter.code").value("02"))
        client
            .patch(path(account), """{"defaultCostCenterId":null}""", "\"2\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.defaultCostCenter").value(null as Any?))
            .andExpect(jsonPath("$.defaultBusinessLine.code").value("05"))

        val events = auditEvents(tenant, "account.update")
        assertEquals(2, events.size)
        assertTrue(
            events[0].before!!.contains("\"defaultCostCenter\": null") && events[0].after!!.contains("\"defaultCostCenter\": \"02\""),
            events[0].after,
        )
        assertTrue(events[0].after!!.contains("\"code\": \"$posting\""), events[0].after)
        assertTrue(
            events[1].after!!.contains("\"defaultCostCenter\": null") && !events[1].after!!.contains("defaultBusinessLine"),
            events[1].after,
        )
    }

    @Test
    fun `TC-COA-004-17 unknown default`() {
        val tenant = TestTenants.create()
        val account = ChartFixture.loadSmall(tenant).getValue(posting)
        val businessLine = TestDimensions.businessLine(tenant, "05")
        val foreign = TestDimensions.costCenter(TestTenants.create(), "02")
        val client = signedIn(tenant, read, update)

        val bodies =
            listOf(businessLine, foreign, UUID.randomUUID()).map { id ->
                client
                    .patch(path(account), """{"defaultCostCenterId":"$id"}""", "\"1\"")
                    .expectError(400, "VALIDATION_FAILED")
                    .andExpect(jsonPath("$.fieldErrors[0].field").value("defaultCostCenterId"))
                    .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
                    .body()
                    .substringBefore("traceId")
            }
        assertEquals(1, bodies.distinct().size)
        client
            .patch(
                path(account),
                """{"defaultProjectId":"abc"}""",
                "\"1\"",
            ).andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        assertEquals(1L, accountRow(tenant, account)["version"])
    }

    @Test
    fun `TC-COA-004-18 inactive default`() {
        val tenant = TestTenants.create()
        val account = ChartFixture.loadSmall(tenant).getValue(posting)
        val project = TestDimensions.project(tenant, "007", active = false)

        signedIn(tenant, read, update)
            .patch(path(account), """{"defaultProjectId":"$project"}""", "\"1\"")
            .expectError(422, "COA_DEFAULT_DIMENSION_INACTIVE")
            .andExpect(jsonPath("$.params.field").value("defaultProjectId"))
            .andExpect(jsonPath("$.params.code").value("007"))
        assertEquals(0, auditEvents(tenant, "account.update").size)
    }

    @Test
    fun `TC-COA-004-19 defaults on a grouping account`() {
        val tenant = TestTenants.create()
        val group = ChartFixture.loadSmall(tenant).getValue("1")
        val costCenter = TestDimensions.costCenter(tenant, "02")

        signedIn(tenant, read, update)
            .patch(path(group), """{"defaultCostCenterId":"$costCenter"}""", "\"1\"")
            .expectError(422, "COA_ACCOUNT_NOT_POSTING")
        val refused =
            runCatching {
                TestTenants.asOwner(tenant) {
                    it.createStatement().executeUpdate("UPDATE account SET default_cost_center_id = '$costCenter' WHERE id = '$group'")
                }
            }
        assertTrue(refused.exceptionOrNull() is SQLException, "the settings check refuses a default on a grouping account")
    }
}
