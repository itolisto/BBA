package com.bbacore.reporting.rep

import com.bbacore.reporting.rep.BudgetSeed.flat
import com.bbacore.reporting.rep.Dash.Companion.CASH
import com.bbacore.reporting.rep.Dash.Companion.COST
import com.bbacore.reporting.rep.Dash.Companion.DISCOUNT
import com.bbacore.reporting.rep.Dash.Companion.EXPENSE
import com.bbacore.reporting.rep.Dash.Companion.FINANCIAL
import com.bbacore.reporting.rep.Dash.Companion.OTHER_INCOME
import com.bbacore.reporting.rep.Dash.Companion.SALARIES
import com.bbacore.reporting.rep.Dash.Companion.SALES
import com.bbacore.reporting.rep.Dash.Companion.SUPPLIERS
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * UC-REP-016, the budget against the actual (BR-REP-020), against the income statement its actual repeats (UC-FIN-004). The entries
 * are manual ones posted through the ledger's API; the budget's versions are written by [BudgetSeed]. The clock is 2026-11-17.
 */
class BudgetExecutionApiTest : AbstractApiTest() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    private fun today(): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    private fun company() = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)

    private val mapper = ObjectMapper()

    private fun TestClient.execution(vararg query: Pair<String, String>): JsonNode = mapper.readTree(get(PATH, *query).json())

    private fun JsonNode.group(key: String): JsonNode = get("groups").first { it["key"].asText() == key }

    private fun JsonNode.groupKeys(): List<String> = get("groups").map { it["key"].asText() }

    /** The row of the cell: [code] with the cost centre's and the business line's codes, null for "Sin asignar". */
    private fun JsonNode.cell(
        code: String,
        costCenter: String? = null,
        businessLine: String? = null,
    ): JsonNode =
        get("rows").first {
            it["account"]["code"].asText() == code &&
                it["costCenter"].let { n -> if (n.isNull) null else n["code"].asText() } == costCenter &&
                it["businessLine"].let { n -> if (n.isNull) null else n["code"].asText() } == businessLine
        }

    private fun JsonNode.codes(): List<String> = get("rows").map { it["account"]["code"].asText() }

    private fun JsonNode.figure(field: String): Long? = get("figures").get(field)?.takeIf { !it.isNull }?.asLong()

    private fun JsonNode.state(): String? = get("figures").get("state")?.takeIf { !it.isNull }?.asText()

    private fun JsonNode.long(field: String): Long? = get(field)?.takeIf { !it.isNull }?.asLong()

    /** UC-FIN-004's sections from [from] to [to], under UC-REP-016's group keys, and the result. */
    private fun TestClient.statement(
        from: String,
        to: String,
    ): Map<String, Long> {
        val s = get("/api/v1/reports/income-statement", "from" to from, "to" to to).json()

        fun section(key: String) = (JsonPath.read<List<Number>>(s, "$.sections[?(@.key=='$key')].amount").single()).toLong()
        return mapOf(
            "NET_SALES" to section("NET_SALES"),
            "COST_OF_SALES" to section("COST_OF_SALES"),
            "OPERATING_EXPENSES" to section("OPERATING_EXPENSES"),
            "OTHER_INCOME" to section("OTHER_INCOME"),
            "FINANCIAL_ITEMS" to section("FINANCIAL_INCOME") - section("FINANCIAL_EXPENSES"),
            "RESULT" to (JsonPath.read<Number>(s, "$.result")).toLong(),
        )
    }

    private fun Dash.reader(): TestClient = client("report.read", "budget.read")

    private fun january(amount: Long): List<Long> = listOf(amount) + List(11) { 0L }

    @Test
    fun `TC-REP-016-02 the actual agrees with the income statement`() {
        val c = company()
        c.post("2025-06-10", CASH, SALES, 100_000)
        c.post("2026-01-05", CASH, SALES, 500_000)
        c.post("2026-01-06", DISCOUNT, CASH, 20_000)
        c.post("2026-01-07", COST, CASH, 200_000)
        c.post("2026-02-05", SALARIES, SUPPLIERS, 80_000)
        c.post("2026-02-06", FINANCIAL, CASH, 10_000)
        c.post("2026-02-07", CASH, FINANCIAL_INCOME, 4_000)
        c.void(c.post("2026-02-08", EXPENSE, CASH, 7_000))
        c.post("2026-04-06", CASH, OTHER_INCOME, 30_000)
        c.post("2026-04-08", CASH, SALES, 70_000)
        c.post("2026-04-09", COMMISSIONS, CASH, 5_000)
        BudgetSeed.approved(
            c.tenant,
            2026,
            listOf(SALES, DISCOUNT, COST, SALARIES, FINANCIAL, FINANCIAL_INCOME, OTHER_INCOME).associate { c.id(it) to flat(1_000) },
        )
        val reader = c.reader()
        val keys = listOf("NET_SALES", "COST_OF_SALES", "OPERATING_EXPENSES", "OTHER_INCOME", "FINANCIAL_ITEMS")

        fun check(
            body: JsonNode,
            statement: Map<String, Long>,
            label: String,
        ) {
            assertEquals(keys, body.groupKeys(), label)
            keys.forEach { assertEquals(statement.getValue(it), body.group(it).figure("actual"), "$label $it") }
            assertEquals(statement.getValue("RESULT"), body["result"].long("actual"), "$label result")
        }
        check(reader.execution("fromMonth" to "1", "toMonth" to "4"), reader.statement("2026-01", "2026-04"), "range")
        for (m in 1..4) {
            val month = "2026-%02d".format(m)
            check(reader.execution("fromMonth" to "$m", "toMonth" to "$m"), reader.statement(month, month), month)
        }
        val body = reader.execution("fromMonth" to "1", "toMonth" to "4")
        // The budget of each group in its direction: sales less the discount, financial income less the financial expense; the
        // result is the credit groups less the debit ones.
        assertEquals(0L, body.group("NET_SALES").figure("authorized"))
        assertEquals(4_000L, body.group("COST_OF_SALES").figure("authorized"))
        assertEquals(0L, body.group("FINANCIAL_ITEMS").figure("authorized"))
        assertEquals(0L + 4_000L + 0L - 4_000L - 4_000L, body["result"].long("authorized"))
        // A group's figures are in its direction: the debit groups carry a state, the credit groups none.
        assertEquals(null, body.group("NET_SALES").state())
        assertEquals("SOBREGIRADO", body.group("OPERATING_EXPENSES").state())
        // Each cell in its own direction: the discount positive, the financial income credit less debit.
        val cells = reader.execution("view" to "CELLS", "fromMonth" to "1", "toMonth" to "4")
        assertEquals(20_000L, cells.cell(DISCOUNT).figure("actual"))
        assertEquals(false, cells.cell(DISCOUNT)["creditSide"].asBoolean())
        assertEquals(4_000L, cells.cell(FINANCIAL_INCOME).figure("actual"))
        assertEquals(true, cells.cell(FINANCIAL_INCOME)["creditSide"].asBoolean())
        assertEquals(500_000L - 20_000L + 70_000L, body.group("NET_SALES").figure("actual"))
        // The unbudgeted commission is its own cell, "Sin presupuesto"; the voided expense and its reversal net to nothing; 2025
        // counts nowhere.
        assertEquals(5_000L, cells.cell(COMMISSIONS).figure("actual"))
        assertEquals("SIN_PRESUPUESTO", cells.cell(COMMISSIONS).state())
        assertFalse(cells.codes().contains(EXPENSE), "a cell that nets to nothing and no version carries is no cell")
        assertEquals(500_000L + 70_000L, cells.cell(SALES).figure("actual"))
    }

    /** Version 1 (A: sales, B: cost) and version 2 replacing it (A changed, a cell of A with centre and line, C: salaries). */
    private fun modified(c: Dash): Triple<UUID, UUID, Pair<UUID, UUID>> {
        val cc = TestDimensions.costCenter(c.tenant, "01")
        val bl = TestDimensions.businessLine(c.tenant, "01")
        val v1 = BudgetSeed.approved(c.tenant, 2026, mapOf(c.id(SALES) to flat(100_000), c.id(COST) to flat(50_000)))
        val v2 =
            BudgetSeed.approvedCells(
                c.tenant,
                2026,
                mapOf(
                    BudgetSeed.Cell(c.id(SALES)) to flat(110_000),
                    BudgetSeed.Cell(c.id(SALES), cc, bl) to flat(40_000),
                    BudgetSeed.Cell(c.id(SALARIES)) to flat(30_000),
                ),
            )
        c.post("2026-01-10", CASH, SALES, 120_000)
        c.post("2026-01-11", CASH, SALES, 25_000, cc, bl)
        c.post("2026-01-12", CASH, SALES, 7_000, cc, null)
        c.post("2026-01-13", COST, CASH, 40_000)
        c.post("2026-02-10", SALARIES, CASH, 35_000)
        c.post("2026-02-11", COMMISSIONS, CASH, 2_000)
        return Triple(v1, v2, cc to bl)
    }

    @Test
    fun `TC-REP-016-03 the cells, the original and a modification`() {
        val c = company()
        val (v1, v2, _) = modified(c)
        val body = c.reader().execution("view" to "CELLS", "fromMonth" to "1", "toMonth" to "2")
        assertEquals(2026, body["year"].asInt())
        assertEquals("CELLS", body["view"].asText())
        assertEquals(v2.toString(), body["version"]["id"].asText())
        assertEquals(2, body["version"]["number"].asInt())
        assertFalse(body["version"]["approvedAt"].isNull)
        assertEquals(v1.toString(), body["original"]["id"].asText())
        assertEquals(80, body["thresholdPercent"].asInt())
        // The cells by group, account, centre code and line code, "Sin asignar" last of each.
        assertEquals(
            listOf(SALES, SALES, SALES, COST, SALARIES, COMMISSIONS),
            body.codes(),
        )
        val keys = body["rows"].map { it["costCenter"].let { n -> if (n.isNull) null else n["code"].asText() } }
        assertEquals(listOf("01", "01", null), keys.take(3))
        // A cell is matched by account, cost centre and business line: "Sin asignar" is its own cell.
        val plain = body.cell(SALES)
        assertEquals(
            listOf(200_000L, 220_000L, 120_000L),
            listOf(plain.long("original"), plain.figure("authorized"), plain.figure("actual")),
        )
        val dimensioned = body.cell(SALES, "01", "01")
        assertEquals(
            // BR-REP-017 (V270): the original is per cell, so a cell the modification added starts with its own first amount.
            listOf(80_000L, 80_000L, 25_000L),
            listOf(dimensioned.long("original"), dimensioned.figure("authorized"), dimensioned.figure("actual")),
        )
        val centreOnly = body.cell(SALES, "01", null)
        assertEquals(
            listOf(0L, 0L, 7_000L),
            listOf(centreOnly.long("original"), centreOnly.figure("authorized"), centreOnly.figure("actual")),
        )
        // A credit-side cell has figures and no state.
        assertEquals(null, centreOnly.state())
        // The cell only the original carried is a cell of the report with nothing authorized; its actual is "Sin presupuesto".
        val cost = body.cell(COST)
        assertEquals(listOf(100_000L, 0L, 40_000L), listOf(cost.long("original"), cost.figure("authorized"), cost.figure("actual")))
        assertEquals("SIN_PRESUPUESTO", cost.state())
        val salaries = body.cell(SALARIES)
        assertEquals(
            // A cell the modification added: its original is its own first approved amount (BR-REP-017, V270).
            listOf(60_000L, 60_000L, 35_000L),
            listOf(salaries.long("original"), salaries.figure("authorized"), salaries.figure("actual")),
        )
        assertEquals("DISPONIBLE", salaries.state())
        val commissions = body.cell(COMMISSIONS)
        assertEquals(
            listOf(0L, 0L, 2_000L),
            listOf(commissions.long("original"), commissions.figure("authorized"), commissions.figure("actual")),
        )
        // The groups sum the cells in the group's direction.
        assertEquals(220_000L + 80_000L, body.group("NET_SALES").figure("authorized"))
        assertEquals(120_000L + 25_000L + 7_000L, body.group("NET_SALES").figure("actual"))
        assertEquals(3, body.group("NET_SALES")["cellCount"].asInt())

        // Version 1 alone in force: it is the original, so no figure carries one.
        val one = company()
        BudgetSeed.approved(one.tenant, 2026, mapOf(one.id(SALES) to flat(100_000)))
        val single = one.reader().execution("view" to "CELLS", "fromMonth" to "1", "toMonth" to "2")
        assertTrue(single["original"].isNull)
        assertEquals(null, single.cell(SALES).long("original"))
        assertTrue(single.group("NET_SALES")["original"].isNull)
    }

    @Test
    fun `TC-REP-016-04 the figures and the six states`() {
        val c = company()
        BudgetSeed.approved(
            c.tenant,
            2026,
            mapOf(
                c.id(SALES) to january(5_000),
                c.id(EXPENSE) to january(1_000),
                c.id(SALARIES) to january(1_000),
                c.id(COST) to january(1_000),
                c.id(FINANCIAL) to january(1_000),
                c.id(COMMISSIONS) to flat(0),
            ),
        )
        c.post("2026-01-05", CASH, SALES, 6_000)
        c.post("2026-01-06", EXPENSE, CASH, 1_000)
        c.post("2026-01-07", SALARIES, CASH, 1_200)
        c.post("2026-01-08", COST, CASH, 850)
        c.post("2026-01-09", FINANCIAL, CASH, 100)
        c.post("2026-01-10", DISCOUNT, CASH, 300)
        val reader = c.reader()
        val body = reader.execution("view" to "CELLS", "fromMonth" to "1", "toMonth" to "1")

        fun figures(code: String) =
            body.cell(code).let {
                listOf(it.figure("authorized"), it.figure("actual"), it.figure("committed"), it.figure("available"), it.figure("usedBp"))
            } to
                body.cell(code).state()
        assertEquals(listOf<Long?>(1_000, 1_000, 0, 0, 10_000) to "AGOTADO", figures(EXPENSE))
        assertEquals(listOf<Long?>(1_000, 1_200, 0, -200, 12_000) to "SOBREGIRADO", figures(SALARIES))
        assertEquals(listOf<Long?>(1_000, 850, 0, 150, 8_500) to "ALERTA", figures(COST))
        assertEquals(listOf<Long?>(1_000, 100, 0, 900, 1_000) to "DISPONIBLE", figures(FINANCIAL))
        assertEquals(listOf<Long?>(0, 0, 0, 0, null) to "SIN_ASIGNACION", figures(COMMISSIONS))
        assertEquals(listOf<Long?>(0, 300, 0, -300, null) to "SIN_PRESUPUESTO", figures(DISCOUNT))
        assertEquals(listOf<Long?>(5_000, 6_000, 0, -1_000, 12_000) to null, figures(SALES), "the credit side has figures and no state")
        // The metrics add the debit-side cells up and count them by state.
        val m = body["metrics"]
        assertEquals(listOf(4_000L, 3_450L, 0L, 550L), listOf("authorized", "actual", "committed", "available").map { m.long(it) })
        assertEquals(8_625L, m.long("usedBp"))
        assertEquals(
            mapOf("SIN_PRESUPUESTO" to 1, "SOBREGIRADO" to 1, "SIN_ASIGNACION" to 1, "AGOTADO" to 1, "ALERTA" to 1, "DISPONIBLE" to 1),
            m["states"].fields().asSequence().associate { it.key to it.value.asInt() },
        )
        // The year's threshold moves the alert: at 90 % the cell at 85 % is available again (BR-REP-029).
        c
            .client("budget.configure", "budget.read")
            .put("/api/v1/budget-years/2026/threshold", """{"percent":90}""")
            .andExpect(status().isOk)
        val later = reader.execution("view" to "CELLS", "fromMonth" to "1", "toMonth" to "1")
        assertEquals(90, later["thresholdPercent"].asInt())
        assertEquals("DISPONIBLE", later.cell(COST).state())
        assertEquals("SOBREGIRADO", later.cell(SALARIES).state())
    }

    @Test
    fun `TC-REP-016-05 no approved version`() {
        val c = company()
        BudgetSeed.draft(c.tenant, 2026, mapOf(c.id(SALES) to flat(100_000)))
        c.post("2026-01-05", CASH, SALES, 70_000)
        c.post("2026-01-06", EXPENSE, CASH, 3_000)
        val body = c.reader().execution("view" to "CELLS", "fromMonth" to "1", "toMonth" to "2")
        assertTrue(body["version"].isNull && body["original"].isNull)
        assertEquals(listOf(SALES, EXPENSE), body.codes())
        assertEquals(listOf(0L, 70_000L), listOf(body.cell(SALES).figure("authorized"), body.cell(SALES).figure("actual")))
        assertEquals("SIN_PRESUPUESTO", body.cell(EXPENSE).state())
        assertTrue(body.cell(SALES)["original"].isNull)
        assertEquals(80, body["thresholdPercent"].asInt())

        val next = c.reader().execution("year" to "2027")
        assertEquals(12, next["toMonth"].asInt())
        assertTrue(next["groups"].isEmpty)
        assertEquals(0L, next["result"].long("actual"))
        assertEquals(0L, next["metrics"].long("actual"))
    }

    @Test
    fun `TC-REP-016-06 the filters`() {
        val c = company()
        val (_, _, dims) = modified(c)
        val reader = c.reader()
        val q = arrayOf("view" to "CELLS", "fromMonth" to "1", "toMonth" to "2")
        val group = reader.execution(*q, "group" to "NET_SALES")
        assertEquals(listOf(SALES, SALES, SALES), group.codes())
        assertEquals(listOf("NET_SALES"), group.groupKeys())
        assertTrue(group["result"].isNull, "only the whole report adds up to the income statement")
        val account = reader.execution(*q, "accountId" to c.id(SALARIES).toString())
        assertEquals(listOf(SALARIES), account.codes())
        val centre = reader.execution(*q, "costCenterId" to dims.first.toString())
        assertEquals(listOf(SALES, SALES), centre.codes())
        assertEquals(listOf(25_000L + 7_000L), listOf(centre.group("NET_SALES").figure("actual")))
        val none = reader.execution(*q, "costCenterId" to "none")
        assertEquals(listOf(SALES, COST, SALARIES, COMMISSIONS), none.codes())
        val line = reader.execution(*q, "businessLineId" to dims.second.toString())
        assertEquals(listOf(SALES), line.codes())
        val both = reader.execution(*q, "costCenterId" to dims.first.toString(), "businessLineId" to "none")
        assertEquals(listOf(SALES), both.codes())
        assertEquals(7_000L, both.cell(SALES, "01", null).figure("actual"))
        // The metrics and the groups follow the filter.
        assertEquals(0L, centre["metrics"].long("authorized"), "no debit-side cell of the centre")
        // Another company's centre or account is invalid, never its figures.
        val other = company()
        val foreign = TestDimensions.costCenter(other.tenant, "09")
        listOf("costCenterId" to foreign.toString(), "accountId" to other.id(SALES).toString(), "accountId" to c.id("4110101").toString())
            .forEach { (param, value) ->
                reader
                    .get(PATH, param to value)
                    .andExpect(status().isBadRequest)
                    .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                    .andExpect(jsonPath("$.params.param").value(param))
            }
    }

    @Test
    fun `TC-REP-016-07 parameters`() {
        val c = company()
        val reader = c.reader()
        val body = reader.execution()
        assertEquals(listOf(2026, 1, 11), listOf(body["year"].asInt(), body["fromMonth"].asInt(), body["toMonth"].asInt()))
        assertEquals("GROUPS", body["view"].asText())
        assertTrue(body["rows"].isEmpty)
        reader.execution("year" to "2023")
        reader.execution("year" to "2031")
        listOf(
            listOf("year" to "2022") to "year",
            listOf("year" to "2032") to "year",
            listOf("year" to "x") to "year",
            listOf("fromMonth" to "0") to "fromMonth",
            listOf("toMonth" to "13") to "toMonth",
            listOf("fromMonth" to "5", "toMonth" to "4") to "fromMonth",
            listOf("view" to "TABLE") to "view",
            listOf("group" to "OTHER") to "group",
            listOf("accountId" to "x") to "accountId",
            listOf("costCenterId" to "x") to "costCenterId",
            listOf("businessLineId" to "x") to "businessLineId",
            listOf("sort" to "code") to "sort",
        ).forEach { (query, param) ->
            reader
                .get(PATH, *query.toTypedArray())
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value(param))
        }
    }

    @Test
    fun `TC-REP-016-08 permission and session`() {
        val c = company()
        mapOf("ADMIN" to Profiles.ADMIN, "CONTADOR" to Profiles.CONTADOR, "FIN_GER" to Profiles.FIN_GER, "AUDITOR" to Profiles.AUDITOR)
            .forEach { (profile, codes) ->
                assertEquals(
                    200,
                    c
                        .client(*codes)
                        .get(PATH)
                        .andReturn()
                        .response.status,
                    profile,
                )
            }
        val missingBudget =
            mapOf(
                "TESORERIA" to Profiles.TESORERIA,
                "report.read alone" to arrayOf("report.read"),
                "VENTAS_AUX" to Profiles.VENTAS_AUX,
                "CAJERO" to Profiles.CAJERO,
                "COMPRAS_AUX" to Profiles.COMPRAS_AUX,
                "COMPRAS_REV" to Profiles.COMPRAS_REV,
                "no permission" to emptyArray(),
            )
        // V270 T-BUD B2: LOG_GER reads the budget (to see the amounts in force) but not the reports: the execution needs both.
        val lineManager = arrayOf(*Profiles.LOG_GER)
        (
            missingBudget.mapValues { "budget.read" } + mapOf("budget.read alone" to "report.read", "LOG_GER" to "report.read")
        ).forEach { (profile, missing) ->
            val codes = missingBudget[profile] ?: if (profile == "LOG_GER") lineManager else arrayOf("budget.read")
            listOf(c.client(*codes).get(PATH), c.client(*codes).getWith(PATH, mapOf("Accept" to "text/csv"))).forEach {
                val response = it.andReturn().response
                assertEquals(403, response.status, profile)
                assertEquals(missing, JsonPath.read(response.contentAsString, "$.params.permission"), profile)
            }
        }
        client().get(PATH).andExpect(status().isUnauthorized).andExpect(jsonPath("$.code").value("AUTH_UNAUTHENTICATED"))
    }

    @Test
    fun `TC-REP-016-09 CSV`() {
        val c = company()
        modified(c)
        val reader = c.reader()

        fun csv(
            view: String,
            vararg query: Pair<String, String>,
        ): List<String> =
            reader
                .getWith(PATH, mapOf("Accept" to "text/csv"), "view" to view, "fromMonth" to "1", "toMonth" to "2", *query)
                .andExpect(status().isOk)
                .andReturn()
                .response
                .let {
                    assertTrue(it.getHeader("Content-Disposition")!!.contains("ejecucion-y-alertas-2026-${view.lowercase()}-01-02.csv"))
                    val text = it.getContentAsString(StandardCharsets.UTF_8)
                    assertTrue(text.startsWith("\uFEFF"), "byte order mark")
                    text.removePrefix("\uFEFF").trim().split("\r\n")
                }
        val groups = csv("GROUPS")
        assertEquals("\"Grupo\",\"Autorizado\",\"Real\",\"Comprometido\",\"Disponible\",\"% usado\",\"Estado\"", groups[0])
        assertEquals(1 + 3, groups.size)
        assertTrue(groups[1].startsWith("\"Ventas netas\",3000.00,1520.00,0.00,1480.00,"), groups[1])
        val cells = csv("CELLS")
        assertEquals(
            "\"Grupo\",\"Código\",\"Cuenta\",\"Centro de costo\",\"Línea de negocio\",\"Original\",\"Autorizado\",\"Real\"," +
                "\"Comprometido\",\"Disponible\",\"% usado\",\"Estado\"",
            cells[0],
        )
        assertEquals(1 + 6, cells.size)
        assertTrue(cells[1].contains("\"01 Centro 01\",\"01 Línea 01\",800.00,800.00,250.00,0.00,550.00,"), cells[1])
        assertTrue(cells[3].contains("\"Sin asignar\",\"Sin asignar\",2000.00,2200.00,1200.00,"), cells[3])
        assertTrue(cells.last().endsWith("\"Sin presupuesto\""), cells.last())
        assertTrue(csv("ALERTS")[0].contains("\"Mes\""))
        assertTrue(csv("HISTORY")[0].endsWith("\"Autorizado año anterior\",\"Real año anterior\""))
        val one = csv("CELLS", "accountId" to c.id(SALARIES).toString())
        assertEquals(1 + 1, one.size)
        val exports = auditEvents(c.tenant, "report.export")
        assertEquals(5, exports.size)
        assertTrue(exports.all { it.after!!.contains("budget-execution") }, "one report.export each")
        assertTrue(exports.any { it.after!!.contains("\"view\": \"HISTORY\"") && it.after!!.contains("\"toMonth\": 2") })
    }

    @Test
    fun `TC-REP-016-10 tenant isolation`() {
        val a = company()
        val b = company()
        BudgetSeed.approved(a.tenant, 2026, mapOf(a.id(SALES) to flat(500_000), a.id(COST) to flat(1_000)))
        val bVersion = BudgetSeed.approved(b.tenant, 2026, mapOf(b.id(SALES) to flat(100_000)))
        a.post("2026-01-05", CASH, SALES, 900_000)
        b.post("2026-01-05", CASH, SALES, 70_000)
        val body = b.reader().execution("view" to "CELLS", "fromMonth" to "1", "toMonth" to "1")
        assertEquals(bVersion.toString(), body["version"]["id"].asText())
        assertEquals(listOf(SALES), body.codes())
        assertEquals(listOf(100_000L, 70_000L), body.cell(SALES).let { listOf(it.figure("authorized"), it.figure("actual")) })
        assertFalse(body.toString().contains(a.id(SALES).toString()))
    }

    @Test
    fun `TC-REP-016-11 the alerts by month`() {
        val c = company()
        BudgetSeed.approved(
            c.tenant,
            2026,
            mapOf(c.id(EXPENSE) to flat(1_000), c.id(SALARIES) to flat(1_000), c.id(SALES) to flat(1_000)),
        )
        c.post("2026-01-05", EXPENSE, CASH, 1_200)
        c.post("2026-02-05", EXPENSE, CASH, 500)
        c.post("2026-03-05", EXPENSE, CASH, 900)
        c.post("2026-03-06", SALARIES, CASH, 1_000)
        c.post("2026-03-07", COMMISSIONS, CASH, 10)
        c.post("2026-01-06", CASH, SALES, 5_000)
        val body = c.reader().execution("view" to "ALERTS", "fromMonth" to "1", "toMonth" to "3")
        // Each month on its own: January over, February fine (not listed), March at 90 %, at 100 % and an unbudgeted cell; the credit
        // side and the cells with nothing to say are never listed. Order: month, BR-REP-028's state order, account code.
        val listed = body["rows"].map { Triple(it["month"].asInt(), it["account"]["code"].asText(), it["figures"]["state"].asText()) }
        assertEquals(
            listOf(
                Triple(1, EXPENSE, "SOBREGIRADO"),
                Triple(3, COMMISSIONS, "SIN_PRESUPUESTO"),
                Triple(3, SALARIES, "AGOTADO"),
                Triple(3, EXPENSE, "ALERTA"),
            ),
            listed,
        )
    }

    @Test
    fun `TC-REP-016-12 the year before beside the year`() {
        val c = company()
        BudgetSeed.approved(c.tenant, 2025, mapOf(c.id(SALARIES) to flat(900), c.id(SALES) to flat(2_000)))
        BudgetSeed.approved(c.tenant, 2026, mapOf(c.id(SALARIES) to flat(1_000), c.id(SALES) to flat(2_500)))
        c.post("2025-01-05", SALARIES, CASH, 800)
        c.post("2025-02-05", SALARIES, CASH, 700)
        c.post("2025-03-05", SALARIES, CASH, 5_000)
        c.post("2025-01-06", COMMISSIONS, CASH, 40)
        c.post("2026-01-05", SALARIES, CASH, 950)
        c.post("2026-02-05", SALARIES, CASH, 1_100)
        c.post("2025-01-07", CASH, SALES, 3_000)
        val body = c.reader().execution("view" to "HISTORY", "fromMonth" to "1", "toMonth" to "2")
        val salaries = body.cell(SALARIES)
        assertEquals(listOf(2_000L, 2_050L), listOf(salaries.figure("authorized"), salaries.figure("actual")))
        assertEquals(
            listOf(1_800L, 1_500L),
            listOf(salaries["previous"].long("authorized"), salaries["previous"].long("actual")),
            "the same months",
        )
        // A cell only the year before had is a cell of this report, with nothing authorized and nothing done now.
        val commissions = body.cell(COMMISSIONS)
        assertEquals(
            listOf(0L, 0L, 0L, 40L),
            listOf(
                commissions.figure("authorized"),
                commissions.figure("actual"),
                commissions["previous"].long("authorized"),
                commissions["previous"].long("actual"),
            ),
        )
        assertEquals(
            listOf(4_000L, 3_000L),
            listOf(body.cell(SALES)["previous"].long("authorized"), body.cell(SALES)["previous"].long("actual")),
        )
        assertEquals(
            listOf(1_800L, 1_540L + 0L),
            listOf(
                body.group("OPERATING_EXPENSES")["previous"].long("authorized"),
                body.group("OPERATING_EXPENSES")["previous"].long("actual"),
            ),
        )
        // The other views carry no previous figures.
        assertTrue(
            c
                .reader()
                .execution("view" to "CELLS", "fromMonth" to "1", "toMonth" to "2")
                .cell(SALARIES)["previous"]
                .isNull,
        )
    }

    @Test
    fun `TC-REP-016-13 the balance-sheet families`() {
        val c = company()
        BudgetSeed.approved(c.tenant, 2026, mapOf(c.id(CASH) to january(10_000), c.id(SALARIES) to january(1_000)))
        c.post("2026-01-05", CASH, SALES, 4_000)
        c.post("2026-01-06", SUPPLIERS, CASH, 1_000)
        c.post("2026-01-07", SALARIES, SUPPLIERS, 500)
        val body = c.reader().execution("view" to "CELLS", "fromMonth" to "1", "toMonth" to "1")
        // An asset's actual is the month's movement, debit less credit; the liability the books touch is no cell, no version names it.
        assertEquals(
            listOf(SALARIES, CASH),
            body.codes().filter {
                it == CASH || it == SALARIES
            },
            "the income statement groups, then the balance sheet's",
        )
        assertFalse(body.codes().contains(SUPPLIERS))
        val cash = body.cell(CASH)
        assertEquals(listOf(10_000L, 3_000L, 7_000L), listOf(cash.figure("authorized"), cash.figure("actual"), cash.figure("available")))
        assertEquals("DISPONIBLE", cash.state())
        assertEquals("ASSET", cash["group"].asText())
        assertEquals(true, body.groupKeys().contains("ASSET"))
        assertEquals(3_000L, body.group("ASSET").figure("actual"))
        // The result covers the income statement's groups only: sales less the salaries.
        assertEquals(4_000L - 500L, body["result"].long("actual"))
    }

    private companion object {
        const val PATH = "/api/v1/reports/budget-execution"

        /** Financial income, under 6130102 (BR-FIN-004): family 6 in the chart, on the credit side. */
        const val FINANCIAL_INCOME = "613010201"

        /** An operating expense no version budgets ("Sin presupuesto"). */
        const val COMMISSIONS = "612010102"
    }
}
