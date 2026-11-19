package com.bbacore.numbering

import com.bbacore.numbering.api.NumberSequences
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/** UC-NUM-001: List the number series of a year. */
class NumberSeriesApiTest : AbstractApiTest() {
    @Autowired private lateinit var numbers: NumberSequences

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private val read = "numbering.read"

    /** Takes numbers as a posting would; the journal itself is in a module above this one. */
    private fun take(
        tenant: UUID,
        type: String,
        year: Int,
        count: Int,
    ) = tenantTransaction.execute(tenant) { repeat(count) { numbers.next(type, year) } }

    @Test
    fun `TC-NUM-001-02 body and order, TC-NUM-001-03 another year`() {
        val tenant = TestTenants.create()
        take(tenant, "DI", 2026, 2)
        take(tenant, "AJ", 2026, 1)
        val client = signedIn(tenant, read)

        val body =
            client
                .get("/api/v1/number-series", "year" to "2026")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString

        assertEquals(SERIES_TYPES, JsonPath.read<List<String>>(body, "$.items[*].type"))
        assertEquals(listOf(2), JsonPath.read<List<Int>>(body, "$.items[?(@.type=='DI')].lastValue"))
        assertEquals(listOf("DI-2026-000002"), JsonPath.read<List<String>>(body, "$.items[?(@.type=='DI')].lastNumber"))
        assertEquals(listOf("AJ-2026-000001"), JsonPath.read<List<String>>(body, "$.items[?(@.type=='AJ')].lastNumber"))
        assertEquals(listOf(0), JsonPath.read<List<Int>>(body, "$.items[?(@.type=='VTA')].lastValue"))
        assertEquals(listOf(null), JsonPath.read<List<String?>>(body, "$.items[?(@.type=='VTA')].lastNumber"))
        assertEquals(false, JsonPath.read<Boolean>(body, "$.page.hasNext"))

        val other =
            client
                .get("/api/v1/number-series", "year" to "2025")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertEquals(List(SERIES_TYPES.size) { 0 }, JsonPath.read<List<Int>>(other, "$.items[*].lastValue"))
    }

    @Test
    fun `TC-NUM-001-04 default year is the one of Guatemala`() {
        val tenant = TestTenants.create()
        take(tenant, "DI", 2026, 3)
        take(tenant, "DI", 2027, 1)

        // 2027-01-01 05:00 UTC is still 31 December 2026 in Guatemala.
        clock.setTo(Instant.parse("2027-01-01T05:00:00Z"))
        signedIn(tenant, read).get("/api/v1/number-series").andExpect(jsonPath("$.items[?(@.type=='DI')].lastValue").value(3))
        clock.setTo(Instant.parse("2027-01-01T06:30:00Z"))
        signedIn(tenant, read).get("/api/v1/number-series").andExpect(jsonPath("$.items[?(@.type=='DI')].lastValue").value(1))
    }

    @Test
    fun `TC-NUM-001-05 invalid parameters`() {
        val client = signedIn(TestTenants.create(), read)

        for ((name, value) in listOf("year" to "abc", "year" to "1999", "sort" to "type")) {
            client
                .get("/api/v1/number-series", name to value)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value(name))
        }
    }

    @Test
    fun `TC-NUM-001-06 no permission`() {
        signedIn(TestTenants.create(), "period.read")
            .get("/api/v1/number-series")
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value(read))
    }

    @Test
    fun `TC-NUM-001-07 tenant isolation`() {
        val a = TestTenants.create()
        val b = TestTenants.create()
        take(a, "DI", 2026, 5)
        take(b, "DI", 2026, 1)

        signedIn(b, read)
            .get("/api/v1/number-series", "year" to "2026")
            .andExpect(jsonPath("$.items[?(@.type=='DI')].lastValue").value(1))
    }
}
