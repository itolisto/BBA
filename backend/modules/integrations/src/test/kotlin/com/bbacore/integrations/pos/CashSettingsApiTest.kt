package com.bbacore.integrations.pos

import com.bbacore.integrations.sal.SaleTestBase
import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.fieldErrors
import com.bbacore.integrations.sal.httpStatus
import com.bbacore.integrations.sal.read
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-POS-008 and UC-POS-009 (fix round of 7d): the company's cash-difference limit (BR-POS-007). */
class CashSettingsApiTest : SaleTestBase() {
    private val path = "/api/v1/cash-settings"

    @Test
    fun `TC-POS-008-01 the limit, who reads it, tenant`() {
        val a = company()
        val b = company()
        val cashier = signedIn(a.tenant, "cash.operate")
        val auditor = signedIn(a.tenant, "cash.read")
        val admin = signedIn(a.tenant, "cash.configure")
        val none = signedIn(a.tenant, "sale.read", "customer.read")
        listOf(cashier, auditor, admin).forEach { reader ->
            reader
                .get(path)
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"0\""))
                .andExpect(jsonPath("$.differenceLimit").value(10_000))
                .andExpect(jsonPath("$.version").value(0))
        }
        admin.put(path, """{"differenceLimit":5000}""", "\"0\"").andExpect(status().isOk)
        listOf(cashier, auditor, admin).forEach { reader ->
            reader
                .get(path)
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.differenceLimit").value(5_000))
                .andExpect(jsonPath("$.version").value(1))
        }
        none.get(path).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("cash.read"))
        signedIn(
            b.tenant,
            "cash.read",
        ).get(path).andExpect(jsonPath("$.differenceLimit").value(10_000)).andExpect(jsonPath("$.version").value(0))
        auditor.get(path, "x" to "1").expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("x"))
    }

    @Test
    fun `TC-POS-009-02 set, change, audit, versions, body, permission, tenant`() {
        val a = company()
        val b = company()
        val admin = signedIn(a.tenant, "cash.configure", "cash.read")
        val treasurer = signedIn(a.tenant, "cash.read", "cash.operate")
        val first =
            admin
                .put(
                    path,
                    """{"differenceLimit":5000}""",
                    "\"0\"",
                ).andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"1\""))
        assertEquals(5_000, first.read<Number>("$.differenceLimit").toInt())
        assertNotNull(first.read<String?>("$.updatedAt"))
        admin.put(path, """{"differenceLimit":0}""", "\"1\"").andExpect(status().isOk).andExpect(jsonPath("$.version").value(2))
        admin.put(path, """{"differenceLimit":0}""", "\"2\"").andExpect(status().isOk).andExpect(jsonPath("$.version").value(2))
        admin
            .put(
                path,
                """{"differenceLimit":1}""",
                "\"0\"",
            ).expectError(412, "VERSION_CONFLICT")
            .andExpect(jsonPath("$.params.current").value(2))
        admin.put(path, """{"differenceLimit":1}""").expectError(428, "VERSION_REQUIRED")

        fun refused(
            body: String,
            vararg expected: Pair<String, String>,
        ) = admin.put(path, body, "\"2\"").expectError(400, "VALIDATION_FAILED").also { assertEquals(expected.toSet(), it.fieldErrors()) }
        refused("""{"differenceLimit":-1}""", "differenceLimit" to "OUT_OF_RANGE")
        refused("""{"differenceLimit":100000000001}""", "differenceLimit" to "OUT_OF_RANGE")
        refused("""{"differenceLimit":"abc"}""", "differenceLimit" to "INVALID_FORMAT")
        refused("{}", "differenceLimit" to "REQUIRED")
        refused("""{"differenceLimit":1,"version":2}""", "version" to "UNKNOWN_FIELD")
        treasurer
            .put(path, """{"differenceLimit":1}""", "\"2\"")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("cash.configure"))
        // B's own row; A's unchanged.
        signedIn(b.tenant, "cash.configure").put(path, """{"differenceLimit":7000}""", "\"0\"").andExpect(status().isOk)
        assertEquals(0, admin.get(path).read<Number>("$.differenceLimit").toInt())
        val events = auditEvents(a.tenant, "cash_setting.update")
        assertEquals(2, events.size)
        assertTrue(events[0].before!!.contains("\"differenceLimit\": 10000") && events[0].after!!.contains("\"differenceLimit\": 5000"))
        assertEquals("INFO", events[0].severity)
        // Two first changes at once: one 200, one 412.
        val c = company()
        val one = signedIn(c.tenant, "cash.configure")
        val two = signedIn(c.tenant, "cash.configure")
        val race =
            till(c).concurrently({
                one.put(path, """{"differenceLimit":3000}""", "\"0\"")
            }, { two.put(path, """{"differenceLimit":4000}""", "\"0\"") })
        assertEquals(listOf(200, 412), race.map { it.httpStatus() }.sorted())
        assertEquals(1L, c.query("SELECT count(*) AS n FROM cash_setting").single()["n"])
    }

    @Test
    fun `TC-POS-009-03 the database keeps the setting`() {
        val c = company()
        signedIn(c.tenant, "cash.configure").put(path, """{"differenceLimit":5000}""", "\"0\"").andExpect(status().isOk)

        fun refused(sql: String) = assertNotNull(c.ownerError(sql), sql)
        refused("UPDATE cash_setting SET difference_limit = -1, version = version + 1")
        refused(
            "INSERT INTO cash_setting (id, tenant_id, difference_limit, created_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', 1, " +
                "'${UUID.randomUUID()}')",
        )
        refused("UPDATE cash_setting SET difference_limit = 1")
        refused("UPDATE cash_setting SET id = '${UUID.randomUUID()}', version = version + 1")
        refused("DELETE FROM cash_setting")
        assertNull(c.ownerError("UPDATE cash_setting SET difference_limit = 1, version = version + 1"))
    }
}
