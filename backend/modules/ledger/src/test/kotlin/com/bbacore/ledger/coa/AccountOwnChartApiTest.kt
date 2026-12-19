package com.bbacore.ledger.coa

import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-COA-005 in a company with its own chart (V338:Q8, V338:Q14, ADR-0030): TC-COA-005-25 to 28. */
class AccountOwnChartApiTest : CoaApiTest() {
    private val create = "account.create"

    private class Company(
        val tenant: UUID,
        val ids: Map<String, UUID>,
    )

    private fun own(): Company = TestTenants.create().let { Company(it, LedgerSeed.ownChart(it)) }

    private fun TestClient.create(
        parent: UUID,
        code: String,
        role: String?,
    ) = post(
        "/api/v1/accounts",
        """{"parentId":"$parent","code":"$code","name":"Cuenta de prueba"${role?.let { ""","role":"$it"""" } ?: ""}}""",
        mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
    )

    private fun classification(
        c: Company,
        code: String,
    ): Map<String, Any?> =
        TestTenants
            .query(
                c.tenant,
                "SELECT family, chart_family, result_section, role, level, origin FROM account WHERE code = ?",
                code,
            ).single()

    @Test
    fun `TC-COA-005-25 an own grouping sub-account, the role chosen`() {
        val c = own()
        val client = signedIn(c.tenant, read, create)

        val group =
            client
                .create(c.ids.getValue("111"), "11102", "GROUP")
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.role").value("GROUP"))
                .andExpect(jsonPath("$.level").value(4))
                .andExpect(jsonPath("$.origin").value("COMPANY"))
        val groupId = UUID.fromString(group.read<String>("$.id"))
        client
            .create(groupId, "1110201", "POSTING")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.role").value("POSTING"))
            .andExpect(jsonPath("$.level").value(5))
        // The role is the caller's choice here and required: not given, or neither of the two, is refused.
        client
            .create(c.ids.getValue("111"), "11103", null)
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("role"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        client.create(c.ids.getValue("111"), "11103", "OTHER").expectError(400, "VALIDATION_FAILED")
        assertEquals(
            setOf("11102", "1110201"),
            TestTenants
                .query(c.tenant, "SELECT code FROM account WHERE origin = 'COMPANY'")
                .map {
                    it["code"]
                }.toSet(),
        )
    }

    @Test
    fun `TC-COA-005-26 an own posting sub-account at 5 and at 7 digits, a grouping one at the last level`() {
        val c = own()
        val client = signedIn(c.tenant, read, create)

        client
            .create(c.ids.getValue("411"), "41103", "POSTING")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.level").value(4))
            .andExpect(jsonPath("$.role").value("POSTING"))
        client
            .create(c.ids.getValue("41101"), "4110102", "POSTING")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.level").value(5))
        // A 7-digit grouping account takes 9-digit children, which post (the last level groups nothing).
        val seven = client.create(c.ids.getValue("11101"), "1110102", "GROUP").andExpect(status().isCreated)
        client.create(UUID.fromString(seven.read("$.id")), "111010201", "GROUP").expectError(400, "VALIDATION_FAILED")
        client.create(UUID.fromString(seven.read("$.id")), "111010201", "POSTING").andExpect(status().isCreated)
        // The code still extends the parent's by one level.
        client.create(c.ids.getValue("411"), "4110301", "POSTING").expectError(422, "COA_CODE_NOT_UNDER_PARENT")
    }

    @Test
    fun `TC-COA-005-27 a V41 company is unchanged, its role follows the level and role is an unknown field`() {
        val c = TestTenants.create().let { Company(it, ChartFixture.load(it)) }
        val client = signedIn(c.tenant, read, create)

        client
            .create(c.ids.getValue("1110101"), "111010103", "POSTING")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        client
            .create(c.ids.getValue("1110101"), "111010103", null)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.role").value("POSTING"))
            .andExpect(jsonPath("$.family").value("ASSET"))
        // The database, as the application role: a posting account at 5 digits is still refused in a V41 company.
        val refused =
            TestTenants.ownerAttempt(
                c.tenant,
                "INSERT INTO account (tenant_id, code, name, parent_id, role) " +
                    "SELECT tenant_id, '1110109', 'X', id, 'POSTING' FROM account WHERE code = '11101'",
            )
        assertTrue(refused?.contains("posts at level 6 only") == true, refused)
    }

    @Test
    fun `TC-COA-005-28 a sub-account inherits its parent's family and section`() {
        val c = own()
        val client = signedIn(c.tenant, read, create)

        val cost =
            client
                .create(c.ids.getValue("511"), "51102", "POSTING")
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.family").value("COST"))
        assertEquals("COST", classification(c, "51102")["chart_family"])
        assertEquals("COST_OF_SALES", classification(c, "51102")["result_section"])
        val expense = client.create(c.ids.getValue("512"), "51203", "POSTING").andExpect(status().isCreated)
        assertEquals("EXPENSE", classification(c, "51203")["family"])
        assertEquals("OPERATING_EXPENSES", classification(c, "51203")["result_section"])
        // The asset side names nothing: the first digit decides, as in a V41 company.
        client.create(c.ids.getValue("111"), "11104", "GROUP").andExpect(status().isCreated)
        val asset = classification(c, "11104")
        assertEquals("ASSET", asset["family"])
        assertNull(asset["chart_family"])
        assertNull(asset["result_section"])
        // The account list reports the family the account has.
        client.get("/api/v1/accounts/${cost.read<String>("$.id")}").andExpect(jsonPath("$.family").value("COST"))
        client.get("/api/v1/accounts/${expense.read<String>("$.id")}").andExpect(jsonPath("$.family").value("EXPENSE"))
        // The generated family of the seeded accounts: 5 is EXPENSE in this chart, 511 and its children COST.
        assertEquals("EXPENSE", classification(c, "5")["family"])
        assertEquals("EXPENSE", classification(c, "512")["family"])
        assertEquals("COST", classification(c, "511")["family"])
        assertEquals("EXPENSE", classification(c, "52")["family"])
    }
}
