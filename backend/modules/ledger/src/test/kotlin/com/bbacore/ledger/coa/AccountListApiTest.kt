package com.bbacore.ledger.coa

import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** UC-COA-002: List the accounts of a family. */
class AccountListApiTest : CoaApiTest() {
    private val path = "/api/v1/accounts"

    @Test
    fun `TC-COA-002-02 family filter`() {
        val tenant = TestTenants.create()
        ChartFixture.load(tenant)
        val client = signedIn(tenant, read)

        val assets =
            client
                .get(path, "family" to "ASSET", "size" to "200")
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.items.length()").value(124))
                .andExpect(jsonPath("$.page.size").value(200))
                .andExpect(jsonPath("$.page.hasNext").value(false))
                .andExpect(jsonPath("$.page.total").doesNotExist())
        assertTrue(assets.read<List<String>>("$.items[*].code").all { it.startsWith("1") })
        assertEquals(setOf("ASSET"), assets.read<List<String>>("$.items[*].family").toSet())

        // A repeated filter is OR: 124 assets and 56 liabilities.
        client
            .get(path, "family" to "ASSET", "family" to "LIABILITY", "size" to "200")
            .andExpect(jsonPath("$.items.length()").value(180))
    }

    @Test
    fun `TC-COA-002-13 a lookup-only holder does not read the chart`() {
        val tenant = TestTenants.create()
        val chart = ChartFixture.load(tenant)
        val cashier = signedIn(tenant, "account.lookup")
        val accountant = signedIn(tenant, read)
        val id = chart.getValue("111010101")

        listOf("/api/v1/accounts", "/api/v1/accounts/$id", "/api/v1/system-accounts", "/api/v1/account-families").forEach { target ->
            cashier
                .get(target)
                .andExpect(status().isForbidden)
                .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
                .andExpect(jsonPath("$.params.permission").value(read))
            accountant.get(target).andExpect(status().isOk)
        }
        cashier.get("/api/v1/account-lookup", "systemRole" to "CASH").andExpect(status().isOk)
    }

    @Test
    fun `TC-COA-002-03 default order puts parents first`() {
        val tenant = TestTenants.create()
        ChartFixture.load(tenant)
        val client = signedIn(tenant, read)

        val response = client.get(path, "family" to "ASSET", "size" to "200").andExpect(status().isOk)

        val codes = response.read<List<String>>("$.items[*].code")
        assertEquals(listOf("1", "11", "111", "11101", "1110101", "111010101"), codes.take(6))
        assertEquals(codes.sorted(), codes, "ordered by code as text")
        val ids = response.read<List<String>>("$.items[*].id")
        val parents = response.read<List<String?>>("$.items[*].parentId")
        ids.indices.forEach { index ->
            val parent = parents[index] ?: return@forEach
            assertTrue(ids.indexOf(parent) in 0 until index, "${codes[index]} comes after its parent")
        }
        // Without size the default page holds 50, and the reverse order starts at the last code.
        client.get(path).andExpect(jsonPath("$.items.length()").value(50)).andExpect(jsonPath("$.page.hasNext").value(true))
        client.get(path, "family" to "ASSET", "sort" to "-code").andExpect(jsonPath("$.items[0].code").value(codes.last()))
    }

    @Test
    fun `TC-COA-002-04 whole chart in two pages`() {
        val tenant = TestTenants.create()
        ChartFixture.load(tenant)
        val client = signedIn(tenant, read)

        val first =
            client
                .get(path, "size" to "200")
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.items.length()").value(200))
                .andExpect(jsonPath("$.page.hasNext").value(true))
        val second =
            client
                .get(path, "size" to "200", "page" to "2")
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.items.length()").value(164))
                .andExpect(jsonPath("$.page.hasNext").value(false))

        val codes = first.read<List<String>>("$.items[*].code") + second.read<List<String>>("$.items[*].code")
        assertEquals(ChartFixture.rows.map { it.code }.sorted(), codes, "no account repeated or skipped")
    }

    @Test
    fun `TC-COA-002-05 level and parent`() {
        val tenant = TestTenants.create()
        val ids = ChartFixture.load(tenant)
        val client = signedIn(tenant, read)

        val pages = listOf(client.get(path, "size" to "200"), client.get(path, "size" to "200", "page" to "2"))
        val codes = pages.flatMap { it.read<List<String>>("$.items[*].code") }
        val levels = pages.flatMap { it.read<List<Int>>("$.items[*].level") }
        val parents = pages.flatMap { it.read<List<String?>>("$.items[*].parentId") }

        val levelOfLength = mapOf(1 to 1, 2 to 2, 3 to 3, 5 to 4, 7 to 5, 9 to 6)
        codes.indices.forEach { index ->
            val code = codes[index]
            assertEquals(levelOfLength[code.length], levels[index], "level of $code")
            // The parent is the account whose code is the longest prefix that exists in the chart.
            val longestPrefix = (code.length - 1 downTo 1).map { code.take(it) }.firstOrNull { it in ids }
            assertEquals(longestPrefix?.let { ids.getValue(it).toString() }, parents[index], "parent of $code")
        }
        assertEquals(ids.getValue("11302").toString(), parents[codes.indexOf("113020201")], "1130202 does not exist")
        assertEquals(listOf("1", "2", "3", "4", "5", "6"), codes.filterIndexed { index, _ -> parents[index] == null })
        assertNull(parents[codes.indexOf("1")])
    }

    @Test
    fun `TC-COA-002-06 invalid sort field`() {
        signedIn(TestTenants.create(), read)
            .get(path, "sort" to "name")
            .expectError(400, "SORT_FIELD_INVALID")
            .andExpect(jsonPath("$.params.allowed.length()").value(1))
            .andExpect(jsonPath("$.params.allowed[0]").value("code"))
    }

    @Test
    fun `TC-COA-002-07 invalid family`() {
        val client = signedIn(TestTenants.create(), read)

        client.get(path, "family" to "OTHER").expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("family"))
        // There is no free-text filter: the search is done by the web on the rows it already has.
        client.get(path, "q" to "caja").expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("q"))
        client.get(path, "page" to "0").expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("page"))
    }

    @Test
    fun `TC-COA-002-08 page size too large`() {
        val client = signedIn(TestTenants.create(), read)

        client.get(path, "size" to "201").expectError(400, "PAGE_SIZE_INVALID").andExpect(jsonPath("$.params.max").value(200))
        client.get(path, "size" to "0").expectError(400, "PAGE_SIZE_INVALID")
        client.get(path, "size" to "200").andExpect(status().isOk)
    }

    @Test
    fun `TC-COA-002-11 no permission`() {
        signedIn(TestTenants.create(), update)
            .get(path)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("account.read"))
    }

    @Test
    fun `TC-COA-002-12 tenant isolation`() {
        val tenantA = TestTenants.create()
        val tenantB = TestTenants.create()
        val idsOfA =
            ChartFixture
                .load(tenantA)
                .values
                .map { it.toString() }
                .toSet()
        val idsOfB =
            ChartFixture
                .loadSmall(tenantB)
                .values
                .map { it.toString() }
                .toSet()
        val asB = signedIn(tenantB, read)

        val whole = asB.get(path, "size" to "200").andExpect(status().isOk).read<List<String>>("$.items[*].id")
        val assets = asB.get(path, "size" to "200", "family" to "ASSET").read<List<String>>("$.items[*].id")

        assertEquals(idsOfB, whole.toSet())
        assertEquals(idsOfB, assets.toSet())
        assertTrue(whole.none { it in idsOfA })
    }
}
