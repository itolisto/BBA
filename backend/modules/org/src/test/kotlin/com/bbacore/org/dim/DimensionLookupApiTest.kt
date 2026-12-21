package com.bbacore.org.dim

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-DIM-005: Look up dimension values for a form's pickers (BR-AUTH-017). */
class DimensionLookupApiTest : AbstractApiTest() {
    private val lookup = "dimension.lookup"
    private val read = "dimension.read"
    private val path = "/api/v1/dimension-lookup"

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    @Test
    fun `TC-DIM-005-01 fields, rows and default order`() {
        val tenant = TestTenants.create()
        TestDimensions.costCenter(tenant, "02", "Ventas")
        TestDimensions.costCenter(tenant, "01", "Administración")
        TestDimensions.costCenter(tenant, "03", "Operaciones", active = false)
        val region = TestDimensions.region(tenant, "01")
        TestDimensions.branch(tenant, region, "0101", "ASTRA Zona 12", department = "GUA")
        // The same name twice: the id breaks the tie (PostgreSQL compares uuids as their text does).
        val same = listOf(TestDimensions.project(tenant, "002", "Mismo"), TestDimensions.project(tenant, "001", "Mismo"))
        val client = signedIn(tenant, lookup)

        val centers = client.get("$path/cost-centers").andExpect(status().isOk)
        assertEquals(listOf("01", "02"), centers.read<List<String>>("$.items[*].code"))
        assertEquals(setOf("id", "code", "name"), centers.read<Map<String, Any?>>("$.items[0]").keys)
        assertEquals("Administración", centers.read<String>("$.items[0].name"))
        assertFalse(centers.read<List<String>>("$.items[*].code").contains("03"), "the inactive value is absent")
        val branches = client.get("$path/branches").andExpect(status().isOk)
        assertEquals(setOf("id", "code", "name"), branches.read<Map<String, Any?>>("$.items[0]").keys)
        assertEquals("0101", branches.read<String>("$.items[0].code"))
        val projects = client.get("$path/projects").andExpect(status().isOk)
        assertEquals(listOf("001", "002"), projects.read<List<String>>("$.items[*].code"), "code order, ${same.size} with one name")
        client.get("$path/business-lines").andExpect(status().isOk).andExpect(jsonPath("$.items.length()").value(0))
    }

    @Test
    fun `TC-DIM-005-02 filters, empty page and invalid parameters`() {
        val tenant = TestTenants.create()
        val other = TestTenants.create()
        val sales = TestDimensions.costCenter(tenant, "02", "Ventas")
        val admin = TestDimensions.costCenter(tenant, "01", "Administración")
        TestDimensions.costCenter(tenant, "03", "Operaciones")
        TestDimensions.costCenter(tenant, "04", "Logística")
        val foreign = TestDimensions.costCenter(other, "01", "Ajeno")
        val client = signedIn(tenant, lookup)
        val kind = "$path/cost-centers"

        client.get(kind, "q" to "ven").andExpect(status().isOk).andExpect(jsonPath("$.items.length()").value(1))
        assertEquals(
            listOf("01"),
            client.get(kind, "q" to "ADMINISTRACION").read<List<String>>("$.items[*].code"),
            "ignores case and accents",
        )
        assertEquals(listOf("01", "02"), client.get(kind, "id" to "$admin", "id" to "$sales").read<List<String>>("$.items[*].code"))
        client.get(kind, "id" to "$foreign").andExpect(status().isOk).andExpect(jsonPath("$.items.length()").value(0))
        client.get(kind, "q" to "zzz").andExpect(status().isOk).andExpect(jsonPath("$.items.length()").value(0))
        client.get(kind, "active" to "false").expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("active"))
        client.get(kind, "q" to "x".repeat(51)).expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("q"))
        val tooMany = (1..101).map { "id" to "${UUID.randomUUID()}" }.toTypedArray()
        client.get(kind, *tooMany).expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("id"))
        client.get(kind, "id" to "nope").expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("id"))
        client.get(kind, "sort" to "name").expectError(400, "SORT_FIELD_INVALID")
        client.get(kind, "size" to "201").expectError(400, "PAGE_SIZE_INVALID")
        assertEquals(listOf("04", "03", "02", "01"), client.get(kind, "sort" to "-code").read<List<String>>("$.items[*].code"))
    }

    @Test
    fun `TC-DIM-005-03 no permission and an unknown kind`() {
        val tenant = TestTenants.create()
        TestDimensions.region(tenant, "01")
        signedIn(tenant, "dimension.create")
            .get("$path/branches")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(lookup))
        val cashier = signedIn(tenant, lookup)
        cashier.get("$path/regions").expectError(404, "RESOURCE_NOT_FOUND")
        cashier.get("$path/agencies").expectError(404, "RESOURCE_NOT_FOUND")
        // UC-DIM-001 still serves regions to its own holders.
        signedIn(tenant, read).get("/api/v1/dimensions/regions").andExpect(status().isOk)
        client().get("$path/branches").expectError(401, "AUTH_UNAUTHENTICATED")
    }

    @Test
    fun `TC-DIM-005-04 a holder of dimension read is accepted, a lookup-only holder lists a kind whole`() {
        val tenant = TestTenants.create()
        (1..120).forEach { TestDimensions.project(tenant, "%03d".format(it)) }
        val accountant = signedIn(tenant, read)
        val cashier = signedIn(tenant, lookup)
        listOf(accountant, cashier).forEach { client ->
            val codes =
                (1..3).map { page ->
                    val answer = client.get("$path/projects", "size" to "50", "page" to "$page").andExpect(status().isOk)
                    answer.andExpect(jsonPath("$.page.hasNext").value(page < 3))
                    answer.read<List<String>>("$.items[*].code")
                }
            assertEquals((1..120).map { "%03d".format(it) }, codes.flatten(), "no repeat or gap")
        }
    }

    @Test
    fun `TC-DIM-005-05 tenant isolation`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        val aCenter = TestDimensions.costCenter(a, "01", "Del A")
        TestDimensions.costCenter(b, "02", "Del B")
        val regionA = TestDimensions.region(a, "01")
        TestDimensions.branch(a, regionA, "0101", "Sucursal de A")
        val cashier = signedIn(b, lookup)

        assertEquals(listOf("02"), cashier.get("$path/cost-centers").read<List<String>>("$.items[*].code"))
        listOf("branches", "business-lines", "projects").forEach { kind ->
            cashier.get("$path/$kind").andExpect(status().isOk).andExpect(jsonPath("$.items.length()").value(0))
        }
        cashier.get("$path/cost-centers", "id" to "$aCenter").andExpect(status().isOk).andExpect(jsonPath("$.items.length()").value(0))
    }
}
