package com.bbacore.partners.cli

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-CLI-026 and UC-CLI-031 (V270 build, track T-AR slice A1): the matrix's versions, and one with its ranges and rounds. */
class StoreCreditMatrixReadApiTest : StoreCreditMatrixTestBase() {
    @Test
    fun `TC-CLI-026-01 the versions, newest first, with the one in force`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val first = c.inForce(u, a)
        val discarded = c.draft(u)
        c.act(u, discarded, "discard").ok()
        val second = c.inForce(u, a)
        val third = c.submitted(u, c.draft(u))

        val list = a.client.get(path).andExpect(status().isOk)
        assertEquals(listOf(4, 3, 2, 1), list.read<List<Int>>("$.items[*].number"))
        assertEquals(listOf("EN_APROBACION", "APROBADA", "DESCARTADA", "REEMPLAZADA"), list.read<List<String>>("$.items[*].status"))
        assertEquals(second, list.read<String>("$.inForce.id"))
        assertEquals(3, list.read<Int>("$.inForce.number"))
        assertNotNull(list.read<Any?>("$.inForce.approvedAt"))
        assertEquals(listOf(false, true, false, false), list.read<List<Boolean>>("$.items[*].inForce"))
        assertEquals(listOf(4, 4, 4, 4), list.read<List<Int>>("$.items[*].rangeCount"))
        assertEquals(3, list.read<Int>("$.items[0].basedOn.number"), "a draft copies the version in force")
        assertNotNull(list.read<Any?>("$.items[3].supersededAt"))
        assertNull(list.read<Any?>("$.items[1].supersededAt"))
        assertNotNull(list.read<Any?>("$.items[2].discardedAt"))
        assertEquals(u.id.toString(), list.read<String>("$.items[2].discardedBy.id"))
        assertNotNull(list.read<Any?>("$.items[3].approvedAt"))
        assertNull(list.read<Any?>("$.items[0].approvedAt"))
        assertEquals(u.id.toString(), list.read<String>("$.items[0].createdBy.id"))
        assertNotNull(first)
        assertNotNull(third)
    }

    @Test
    fun `TC-CLI-026-02 no version in force`() {
        val c = Company()
        val u = c.person(*preparer)
        val none = u.client.get(path).andExpect(status().isOk)
        assertNull(none.read<Any?>("$.inForce"))
        assertEquals(emptyList<Any>(), none.read<List<Any>>("$.items"))
        val draft = c.draft(u)
        val one = u.client.get(path).andExpect(status().isOk)
        assertNull(one.read<Any?>("$.inForce"))
        assertEquals(listOf(draft), one.read<List<String>>("$.items[*].id"))
        assertFalse(one.read<Boolean>("$.items[0].inForce"))
    }

    @Test
    fun `TC-CLI-026-03 filter, sort, parameters and permission`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        c.inForce(u, a)
        c.act(u, c.draft(u), "discard").ok()
        c.submitted(u, c.draft(u))

        assertEquals(listOf(1), a.client.get(path, "status" to "APROBADA").read<List<Int>>("$.items[*].number"))
        assertEquals(
            listOf(3, 2),
            a.client.get(path, "status" to "EN_APROBACION", "status" to "DESCARTADA").read<List<Int>>("$.items[*].number"),
        )
        assertEquals(listOf(1, 2, 3), a.client.get(path, "sort" to "number").read<List<Int>>("$.items[*].number"))
        a.client
            .get(path, "sort" to "status")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("SORT_FIELD_INVALID"))
        a.client
            .get(path, "status" to "X")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
        a.client
            .get(path, "foo" to "1")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
        c
            .person("customer.read")
            .client
            .get(path)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
            .andExpect(jsonPath("$.params.permission").value("store_credit.read"))
    }

    @Test
    fun `TC-CLI-026-04 tenant isolation`() {
        val a = Company()
        val b = Company()
        a.draft(a.person(*preparer))
        val own = b.draft(b.person(*preparer))
        val list =
            b
                .person("store_credit.read")
                .client
                .get(path)
                .andExpect(status().isOk)
        assertEquals(listOf(own), list.read<List<String>>("$.items[*].id"))
        assertEquals(listOf(1), list.read<List<Int>>("$.items[*].number"))
    }

    @Test
    fun `TC-CLI-031-01 one version with its ranges and its rounds`() {
        val c = Company()
        val u = c.person(*preparer)
        val a = c.person(*approver)
        val first = c.inForce(u, a)
        val second = c.draft(u)
        c.put(u, second, ranges(Triple(60_000, 4, 2), Triple(120_000, 5, 3))).ok()
        c.submitted(u, second)
        c.act(a, second, "reject", "{\"reason\":\"Revisar los rangos\"}").ok()
        c.put(u, second, ranges(Triple(60_000, 4, 2), Triple(110_000, 5, 3))).ok()
        c.submitted(u, second)
        c.act(a, second, "approve").ok()

        val one = a.client.get("$path/$second").andExpect(status().isOk)
        assertEquals("\"${c.version(second)}\"", one.andReturn().response.getHeader("ETag"))
        assertEquals(listOf(1, 2), one.read<List<Int>>("$.ranges[*].rowNo"))
        assertEquals(listOf(60_000, 110_000), one.read<List<Int>>("$.ranges[*].ceiling"))
        assertEquals(listOf(4, 5), one.read<List<Int>>("$.ranges[*].firstPurchase"))
        assertEquals(listOf(2, 3), one.read<List<Int>>("$.ranges[*].secondPurchase"))
        assertEquals(listOf(1, 2), one.read<List<Int>>("$.rounds[*].number").sorted())
        val rounds = one.read<List<Map<String, Any?>>>("$.rounds").sortedBy { (it["number"] as Number).toInt() }
        assertEquals("REJECTED", rounds[0]["status"])
        assertEquals("Revisar los rangos", rounds[0]["reason"])
        assertEquals("APPROVED", rounds[1]["status"])
        assertEquals(1, (rounds[1]["stepCount"] as Number).toInt())
        assertTrue(one.read<Boolean>("$.inForce"))
        assertEquals(1, one.read<Int>("$.basedOn.number"))
        assertEquals(first, one.read<String>("$.basedOn.id"))
        assertEquals(c.version(second), one.read<Number>("$.version").toLong())
    }

    @Test
    fun `TC-CLI-031-02 permission, tenant isolation and not found`() {
        val a = Company()
        val id = a.draft(a.person(*preparer))
        val b = Company()
        b
            .person("store_credit.read")
            .client
            .get("$path/$id")
            .andExpect(status().isNotFound)
        a
            .person(
                "customer.read",
            ).client
            .get("$path/$id")
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.code").value("AUTH_FORBIDDEN"))
        val reader = a.person("store_credit.read")
        reader.client.get("$path/${UUID.randomUUID()}").andExpect(status().isNotFound)
        reader.client.get("$path/not-an-id").andExpect(status().isNotFound)
    }
}
