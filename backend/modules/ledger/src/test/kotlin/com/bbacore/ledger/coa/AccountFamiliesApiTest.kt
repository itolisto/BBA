package com.bbacore.ledger.coa

import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** UC-COA-001: List account families with their counts. */
class AccountFamiliesApiTest : CoaApiTest() {
    private val path = "/api/v1/account-families"

    @Test
    fun `TC-COA-001-02 counts match the seed`() {
        val tenant = TestTenants.create()
        ChartFixture.load(tenant)

        val response =
            signedIn(tenant, read)
                .get(path)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.items.length()").value(6))
                .andExpect(jsonPath("$.page.size").value(6))
                .andExpect(jsonPath("$.page.hasNext").value(false))

        assertEquals(listOf("ASSET", "LIABILITY", "EQUITY", "INCOME", "COST", "EXPENSE"), response.read<List<String>>("$.items[*].family"))
        assertEquals(listOf(124, 56, 20, 57, 27, 80), response.read<List<Int>>("$.items[*].accountCount"))
        assertEquals(listOf(86, 35, 7, 41, 11, 71), response.read<List<Int>>("$.items[*].postingAccountCount"))
        // Each figure equals a recount of the table.
        val recount =
            TestTenants.query(
                tenant,
                "SELECT left(code, 1) AS digit, count(*)::int AS n, (count(*) FILTER (WHERE role = 'POSTING'))::int AS posting " +
                    "FROM account GROUP BY 1 ORDER BY 1",
            )
        assertEquals(recount.map { it["n"] }, response.read<List<Int>>("$.items[*].accountCount"))
        assertEquals(recount.map { it["posting"] }, response.read<List<Int>>("$.items[*].postingAccountCount"))
        assertEquals(364, recount.sumOf { it["n"] as Int })
        assertEquals(251, recount.sumOf { it["posting"] as Int })
    }

    @Test
    fun `TC-COA-001-03 inactive accounts are counted`() {
        val tenant = TestTenants.create()
        ChartFixture.load(tenant)
        assertEquals("INACTIVE", TestTenants.query(tenant, "SELECT status FROM account WHERE code = '4110103'").single()["status"])

        signedIn(tenant, read)
            .get(path)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[3].family").value("INCOME"))
            .andExpect(jsonPath("$.items[3].accountCount").value(57))
    }

    @Test
    fun `TC-COA-001-04 default order`() {
        val tenant = TestTenants.create()
        ChartFixture.loadSmall(tenant)
        val client = signedIn(tenant, read)

        assertEquals(listOf("1", "2", "3", "4", "5", "6"), client.get(path).read<List<String>>("$.items[*].digit"))
        assertEquals(listOf("1", "2", "3", "4", "5", "6"), client.get(path, "sort" to "digit").read<List<String>>("$.items[*].digit"))
        assertEquals(listOf("6", "5", "4", "3", "2", "1"), client.get(path, "sort" to "-digit").read<List<String>>("$.items[*].digit"))
    }

    @Test
    fun `TC-COA-001-05 invalid sort field`() {
        val client = signedIn(TestTenants.create(), read)

        client
            .get(path, "sort" to "name")
            .expectError(400, "SORT_FIELD_INVALID")
            .andExpect(jsonPath("$.params.field").value("name"))
            .andExpect(jsonPath("$.params.allowed.length()").value(1))
            .andExpect(jsonPath("$.params.allowed[0]").value("digit"))
        // The six families are not paged, and there is no filter.
        client.get(path, "page" to "1").expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("page"))
        client.get(path, "family" to "ASSET").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-COA-001-06 empty chart`() {
        val response = signedIn(TestTenants.create(), read).get(path).andExpect(status().isOk)

        assertEquals(List(6) { 0 }, response.read<List<Int>>("$.items[*].accountCount"))
        assertEquals(List(6) { 0 }, response.read<List<Int>>("$.items[*].postingAccountCount"))
    }

    @Test
    fun `TC-COA-001-07 no permission`() {
        signedIn(TestTenants.create(), update)
            .get(path)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("account.read"))
        client().get(path).expectError(401, "AUTH_UNAUTHENTICATED")
    }

    @Test
    fun `TC-COA-001-08 tenant isolation`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()
        ChartFixture.load(tenantA)
        ChartFixture.loadSmall(tenantB)

        val asB = signedIn(tenantB, read).get(path).andExpect(status().isOk)

        assertEquals(10, asB.read<List<Int>>("$.items[*].accountCount").sum())
        assertEquals(364, signedIn(tenantA, read).get(path).read<List<Int>>("$.items[*].accountCount").sum())
    }
}
