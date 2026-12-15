package com.bbacore.reporting.rep

import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * V270, T-BUD B1: a budget line is a cell, account × cost centre × business line (BR-REP-014), of any family, with negative months
 * (TC-REP-010-05, TC-REP-011-05, TC-REP-013-09), and the year's warning threshold (TC-REP-029-01, TC-REP-029-02, TC-REP-030-01..03).
 */
class BudgetCellApiTest : BudgetApiBase() {
    private fun Company.cellLine(
        code: String,
        annual: Long,
        costCenter: UUID? = null,
        businessLine: UUID? = null,
    ): String =
        "{\"accountId\":\"${account(code)}\"" +
            (costCenter?.let { ",\"costCenterId\":\"$it\"" } ?: "") +
            (businessLine?.let { ",\"businessLineId\":\"$it\"" } ?: "") + ",\"annual\":$annual}"

    private fun Company.count(
        sql: String,
        vararg args: Any,
    ): Int = (TestTenants.query(tenant, sql, *args).single()["n"] as Number).toInt()

    private fun Company.putCells(
        who: Person,
        id: UUID,
        vararg lines: String,
    ) = who.client.put(linesPath(id), "{\"lines\":[${lines.joinToString(",")}]}", etag(version(id)))

    @Test
    fun `TC-REP-013-09 cells, dimensions and the cap`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val cc = TestDimensions.costCenter(c.tenant, "01")
        val cc2 = TestDimensions.costCenter(c.tenant, "02", active = false)
        val bl = TestDimensions.businessLine(c.tenant, "01")
        val id = c.draft(u)
        c.putCells(u, id, c.cellLine(COST, 1_200, cc), c.cellLine(COST, 2_400, cc, bl), c.cellLine(COST, 600)).ok()
        assertEquals(3, c.count("SELECT count(*) AS n FROM budget_line WHERE version_id = ?", id))

        c
            .putCells(u, id, c.cellLine(COST, 1_200, cc), c.cellLine(COST, 100, cc))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_CELL_DUPLICATE"))
            .andExpect(jsonPath("$.params.costCenterId").value(cc.toString()))
        c
            .putCells(u, id, c.cellLine(COST, 1_200, cc2))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_DIMENSION_INVALID"))
            .andExpect(jsonPath("$.params.field").value("costCenterId"))
            .andExpect(jsonPath("$.params.reason").value("INACTIVE"))
        c
            .putCells(u, id, c.cellLine(COST, 1_200, businessLine = UUID.randomUUID()))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.params.field").value("businessLineId"))
            .andExpect(jsonPath("$.params.reason").value("NOT_FOUND"))
        // A liability account (families 1 to 6) and a negative annual amount.
        c.owner("UPDATE account SET budgetable = true WHERE code = '211010101'")
        c.putCells(u, id, c.cellLine("211010101", -1_201)).ok()
        // A copy keeps a cell whose cost centre was inactivated since.
        c.putCells(u, id, c.cellLine(COST, 1_200, cc)).ok()
        c.inForce(id)
        TestDimensions.setActive(c.tenant, "cost_center", cc, false)
        val copy = c.create(u, reason = "Una copia con centro inactivo")
        assertEquals(1, c.count("SELECT count(*) AS n FROM budget_line WHERE version_id = ?", copy))
        c.putCells(u, copy, c.cellLine(COST, 1_200, cc)).ok()
        c
            .putCells(u, copy, c.cellLine(COST, 1_200, cc), c.cellLine(SALES, 100, cc))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.params.reason").value("INACTIVE"))
        // More than 2 000 lines.
        val many =
            (0..2000).joinToString(
                prefix = "{\"lines\":[",
                postfix = "]}",
            ) { "{\"accountId\":\"${UUID.randomUUID()}\",\"annual\":1}" }
        u.client
            .put(linesPath(copy), many, etag(c.version(copy)))
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.code").value("REP_BUDGET_TOO_MANY_LINES"))
    }

    @Test
    fun `TC-REP-011-05 cells, families 1 to 6 and negatives`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val cc = TestDimensions.costCenter(c.tenant, "01")
        val bl = TestDimensions.businessLine(c.tenant, "02")
        c.owner("UPDATE account SET budgetable = true WHERE code = '211010101'")
        val id = c.draft(u)
        val negative = "{\"accountId\":\"${c.account(COST)}\",\"months\":${listOf(-500L) + List(11) { 0L }}}"
        c.putCells(u, id, c.cellLine(COST, 1_200, cc, bl), negative, c.cellLine(COST, 600, cc), c.cellLine("211010101", 12_000)).ok()
        val body = u.client.get("$PATH/$id").ok()
        assertEquals(listOf(COST, COST, COST, "211010101"), body.read<List<String>>("$.lines[*].account.code"))
        // Account order, then the cost centre, then the business line, "Sin asignar" last in each.
        assertEquals(listOf(1_200, 600, -500, 12_000), body.read<List<Number>>("$.lines[*].annual").map { it.toInt() })
        assertEquals("01", body.read<String>("$.lines[1].costCenter.code"))
        assertNull(body.read<Any?>("$.lines[2].costCenter"), "Sin asignar")
        assertNull(body.read<Any?>("$.lines[3].account.section"))
        assertEquals(true, body.read<Boolean>("$.lines[3].account.creditSide"))
        assertEquals("LIABILITY", body.read<String>("$.lines[3].account.family"))
        assertEquals(-500, (body.read<List<Number>>("$.lines[2].months")[0]).toInt())
    }

    @Test
    fun `TC-REP-010-05 an account with several cells`() {
        val c = Company()
        val u = c.person("budget.read", "budget.prepare")
        val cc = TestDimensions.costCenter(c.tenant, "01")
        val id = c.draft(u)
        c.putCells(u, id, c.cellLine(COST, 1_200, cc), c.cellLine(COST, 600), c.cellLine(SALES, 100)).ok()
        c.inForce(id)
        val account = u.client.get(PATH, "accountId" to c.account(COST).toString()).ok()
        assertEquals(1_800, account.read<Int>("$.account.inForce.annual"))
        assertEquals(150, account.read<List<Int>>("$.account.inForce.months")[0])
        assertEquals(2, account.read<List<Any>>("$.account.inForce.cells").size)
        assertEquals("01", account.read<String>("$.account.inForce.cells[0].costCenter.code"))
        assertNull(account.read<Any?>("$.account.inForce.cells[1].costCenter"), "Sin asignar last")
    }

    // ---- the year's threshold ------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-REP-029-01 and TC-REP-030-01 the default, set, and set again`() {
        val c = Company()
        val u = c.person("budget.read", "budget.configure")
        val path = "/api/v1/budget-years/2027"
        val first = u.client.get(path).ok()
        assertEquals(80, first.read<Int>("$.threshold.percent"))
        assertEquals(true, first.read<Boolean>("$.threshold.default"))
        assertEquals(0, first.read<List<Any>>("$.history").size)

        u.client.put("$path/threshold", "{\"percent\":85}").ok()
        u.client.put("$path/threshold", "{\"percent\":85}").ok()
        val last = u.client.put("$path/threshold", "{\"percent\":90}").ok()
        assertEquals(listOf(90, 85), last.read<List<Int>>("$.history[*].percent"), "the second 85 wrote nothing")
        assertEquals(false, last.read<Boolean>("$.threshold.default"))
        assertEquals(u.id.toString(), last.read<String>("$.history[0].setBy.id"))
        assertEquals(
            80,
            u.client
                .get("/api/v1/budget-years/2028")
                .ok()
                .read<Int>("$.threshold.percent"),
            "another year",
        )
        assertEquals(2, c.count("SELECT count(*) AS n FROM audit_event WHERE action = 'budget_threshold.set'"), "an audit event per row")
    }

    @Test
    fun `TC-REP-030-02 refusals`() {
        val c = Company()
        val u = c.person("budget.read", "budget.configure")
        val path = "/api/v1/budget-years/2027/threshold"
        val bad = listOf("0" to "OUT_OF_RANGE", "101" to "OUT_OF_RANGE", "\"a\"" to "INVALID_FORMAT", "1.5" to "INVALID_FORMAT")
        bad.forEach { (value, code) ->
            u.client
                .put(path, "{\"percent\":$value}")
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.fieldErrors[0].code").value(code))
        }
        u.client
            .put(path, "{}")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        u.client
            .put(
                path,
                "{\"percent\":80,\"x\":1}",
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        listOf(2000, 2032).forEach { year ->
            u.client
                .put("/api/v1/budget-years/$year/threshold", "{\"percent\":80}")
                .andExpect(status().isUnprocessableContent)
                .andExpect(jsonPath("$.code").value("REP_BUDGET_YEAR_INVALID"))
        }
    }

    @Test
    fun `TC-REP-029-02 and TC-REP-030-03 permission, year and tenant`() {
        val a = Company()
        val b = Company()
        val ua = a.person("budget.read", "budget.configure")
        ua.client.put("/api/v1/budget-years/2027/threshold", "{\"percent\":85}").ok()
        a
            .person("budget.read")
            .client
            .put("/api/v1/budget-years/2027/threshold", "{\"percent\":85}")
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.params.permission").value("budget.configure"))
        a
            .person("budget.configure")
            .client
            .get("/api/v1/budget-years/2027")
            .andExpect(status().isForbidden)
        listOf("abc", "1999", "20270").forEach { ua.client.get("/api/v1/budget-years/$it").andExpect(status().isNotFound) }
        val ub = b.person("budget.read")
        val seen = ub.client.get("/api/v1/budget-years/2027").ok()
        assertEquals(80, seen.read<Int>("$.threshold.percent"))
        assertEquals(0, seen.read<List<Any>>("$.history").size, "A's change is not B's")
    }
}
