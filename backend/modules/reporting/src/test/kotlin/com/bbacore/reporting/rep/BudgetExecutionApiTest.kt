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

    private fun JsonNode.section(key: String): JsonNode = get("sections").first { it["key"].asText() == key }

    private fun JsonNode.month(month: String): JsonNode = get("months").first { it["month"].asText() == month }

    /** The row of [code], or "Sin presupuesto" for null. */
    private fun JsonNode.row(code: String?): JsonNode =
        get("rows").first { if (code == null) it["account"].isNull else it["account"]["code"]?.asText() == code }

    private fun JsonNode.codes(): List<String?> = get("rows").map { if (it["account"].isNull) null else it["account"]["code"].asText() }

    private fun JsonNode.long(field: String): Long? = get(field)?.takeIf { !it.isNull }?.asLong()

    private fun JsonNode.bool(field: String): Boolean? = get(field)?.takeIf { !it.isNull }?.asBoolean()

    /** UC-FIN-004's sections from [from] to [to], under UC-REP-016's section keys, and the result. */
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
        val body = reader.execution("year" to "2026", "fromMonth" to "1", "toMonth" to "4")
        val keys = listOf("NET_SALES", "COST_OF_SALES", "OPERATING_EXPENSES", "OTHER_INCOME", "FINANCIAL_ITEMS")
        assertEquals(keys, body["sections"].map { it["key"].asText() })

        fun check(
            figures: (String) -> JsonNode,
            statement: Map<String, Long>,
            label: String,
        ) {
            keys.forEach { assertEquals(statement.getValue(it), figures(it).long("actual"), "$label $it") }
            assertEquals(statement.getValue("RESULT"), figures("RESULT").long("actual"), "$label result")
        }
        check({
            if (it ==
                "RESULT"
            ) {
                body["result"]["range"]
            } else {
                body.section(it)["range"]
            }
        }, reader.statement("2026-01", "2026-04"), "range")
        for (m in 1..4) {
            val month = "2026-%02d".format(m)
            check(
                { if (it == "RESULT") body["result"].month(month) else body.section(it).month(month) },
                reader.statement(month, month),
                month,
            )
        }
        // Each row in its own direction: the discount positive (and subtracted in NET_SALES), the financial income credit less debit.
        assertEquals(
            20_000L,
            body
                .section("NET_SALES")
                .row(DISCOUNT)
                .month("2026-01")
                .long("actual"),
        )
        assertEquals(500_000L - 20_000L, body.section("NET_SALES").month("2026-01").long("actual"))
        assertEquals(
            4_000L,
            body
                .section("FINANCIAL_ITEMS")
                .row(FINANCIAL_INCOME)
                .month("2026-02")
                .long("actual"),
        )
        assertEquals(4_000L - 10_000L, body.section("FINANCIAL_ITEMS").month("2026-02").long("actual"))
        // Each row's account carries its own direction (BR-FIN-004): the discount and the financial expense on the debit side.
        assertEquals(true, body.section("NET_SALES").row(SALES)["account"]["creditSide"].asBoolean())
        assertEquals(false, body.section("NET_SALES").row(DISCOUNT)["account"]["creditSide"].asBoolean())
        assertEquals(true, body.section("FINANCIAL_ITEMS").row(FINANCIAL_INCOME)["account"]["creditSide"].asBoolean())
        assertEquals(false, body.section("FINANCIAL_ITEMS").row(FINANCIAL)["account"]["creditSide"].asBoolean())
        // The unbudgeted commission is "Sin presupuesto"; the voided expense and its reversal net to zero; 2025 counts nowhere.
        val operating = body.section("OPERATING_EXPENSES")
        assertEquals(listOf(SALARIES, null), operating.codes())
        assertEquals(5_000L, operating.row(null).month("2026-04").long("actual"))
        assertEquals(0L, operating.row(null).month("2026-02").long("actual"))
        assertEquals(570_000L - 20_000L, body.section("NET_SALES")["range"].long("actual"))
        // The budget of each section in its direction too: sales less the discount, financial income less the financial expense.
        assertEquals(0L, body.section("NET_SALES").month("2026-01").long("budget"))
        assertEquals(1_000L, body.section("COST_OF_SALES").month("2026-01").long("budget"))
        assertEquals(0L, body.section("FINANCIAL_ITEMS").month("2026-01").long("budget"))
        assertEquals(0L - 1_000L - 1_000L + 1_000L + 0L, body["result"].month("2026-01").long("budget"))
    }

    /** Version 1 (A: sales, B: cost) and version 2 replacing it (A changed, B removed, C: salaries); actual on A, B, C and D. */
    private fun modified(c: Dash): Pair<UUID, UUID> {
        val v1 = BudgetSeed.approved(c.tenant, 2026, mapOf(c.id(SALES) to flat(100_000), c.id(COST) to flat(50_000)))
        val v2 = BudgetSeed.approved(c.tenant, 2026, mapOf(c.id(SALES) to flat(110_000), c.id(SALARIES) to flat(30_000)))
        c.post("2026-01-10", CASH, SALES, 120_000)
        c.post("2026-01-11", COST, CASH, 40_000)
        c.post("2026-02-10", SALARIES, CASH, 35_000)
        c.post("2026-02-11", COMMISSIONS, CASH, 2_000)
        return v1 to v2
    }

    @Test
    fun `TC-REP-016-03 the rows, the original and a modification`() {
        val c = company()
        val (v1, v2) = modified(c)
        val body = c.reader().execution("fromMonth" to "1", "toMonth" to "2")
        assertEquals(2026, body["year"].asInt())
        assertEquals(v2.toString(), body["version"]["id"].asText())
        assertEquals(2, body["version"]["number"].asInt())
        assertFalse(body["version"]["approvedAt"].isNull)
        assertEquals(v1.toString(), body["original"]["id"].asText())
        assertEquals(listOf(SALES, null), body.section("NET_SALES").codes())
        assertEquals(listOf(COST, null), body.section("COST_OF_SALES").codes())
        assertEquals(listOf(SALARIES, null), body.section("OPERATING_EXPENSES").codes())
        val a = body.section("NET_SALES").row(SALES).month("2026-01")
        assertEquals(listOf(100_000L, 110_000L, 120_000L), listOf(a.long("original"), a.long("budget"), a.long("actual")))
        val b = body.section("COST_OF_SALES").row(COST).month("2026-01")
        assertEquals(listOf(50_000L, 0L, 40_000L), listOf(b.long("original"), b.long("budget"), b.long("actual")))
        val cRow = body.section("OPERATING_EXPENSES").row(SALARIES)["range"]
        assertEquals(listOf(0L, 60_000L, 35_000L), listOf(cRow.long("original"), cRow.long("budget"), cRow.long("actual")))
        val d = body.section("OPERATING_EXPENSES").row(null).month("2026-02")
        assertEquals(listOf(0L, 0L, 2_000L), listOf(d.long("original"), d.long("budget"), d.long("actual")))
        assertEquals(null, d.bool("favourable"), "a Sin presupuesto row is not judged")

        // Version 1 alone in force: it is the original, so no figure carries one.
        val one = company()
        BudgetSeed.approved(one.tenant, 2026, mapOf(one.id(SALES) to flat(100_000)))
        val single = one.reader().execution("fromMonth" to "1", "toMonth" to "2")
        assertTrue(single["original"].isNull)
        assertTrue(
            single
                .section("NET_SALES")
                .row(SALES)
                .month("2026-01")["original"]
                .isNull,
        )
        assertTrue(single["result"]["range"]["original"].isNull)
    }

    @Test
    fun `TC-REP-016-04 variation, basis points and favourable`() {
        val c = company()
        val january = { amount: Long -> listOf(amount) + List(11) { 0L } }
        BudgetSeed.approved(
            c.tenant,
            2026,
            mapOf(
                c.id(SALES) to flat(100_000),
                c.id(COST) to flat(50_000),
                c.id(EXPENSE) to listOf(0L) + List(11) { 1_000L },
                c.id(DISCOUNT) to flat(10_000),
                c.id(SALARIES) to january(3),
            ),
        )
        c.post("2026-01-05", CASH, SALES, 110_000)
        c.post("2026-01-06", COST, CASH, 55_000)
        c.post("2026-01-07", EXPENSE, CASH, 1_000)
        c.post("2026-01-08", DISCOUNT, CASH, 8_000)
        c.post("2026-01-09", SALARIES, CASH, 5)
        val body = c.reader().execution("fromMonth" to "1", "toMonth" to "1")

        fun figure(
            section: String,
            code: String,
        ) = body
            .section(
                section,
            ).row(code)
            .month("2026-01")
            .let { Triple(it.long("variation"), it.long("variationBp"), it.bool("favourable")) }
        assertEquals(Triple(10_000L, 1_000L, true), figure("NET_SALES", SALES))
        assertEquals(Triple(5_000L, 1_000L, false), figure("COST_OF_SALES", COST))
        assertEquals(Triple(1_000L, null, false), figure("OPERATING_EXPENSES", EXPENSE))
        assertEquals(Triple(-2_000L, -2_000L, true), figure("NET_SALES", DISCOUNT), "a contra account is a cost")
        assertEquals(Triple(2L, 6_667L, false), figure("OPERATING_EXPENSES", SALARIES), "half away from zero")
        // NET_SALES: budget 100 000 − 10 000, actual 110 000 − 8 000.
        val net = body.section("NET_SALES")["range"]
        assertEquals(listOf(90_000L, 102_000L, 12_000L), listOf(net.long("budget"), net.long("actual"), net.long("variation")))
        assertEquals(true, net.bool("favourable"))
    }

    @Test
    fun `TC-REP-016-05 no approved version`() {
        val c = company()
        BudgetSeed.draft(c.tenant, 2026, mapOf(c.id(SALES) to flat(100_000)))
        c.post("2026-01-05", CASH, SALES, 70_000)
        val body = c.reader().execution("fromMonth" to "1", "toMonth" to "2")
        assertTrue(body["version"].isNull && body["original"].isNull)
        body["sections"].forEach { s ->
            assertEquals(listOf<String?>(null), s.codes(), s["key"].asText())
            (s["months"] + s["rows"][0]["months"] + listOf(s["range"], body["result"]["range"])).forEach {
                assertEquals(0L, it.long("budget"))
                assertTrue(it["variationBp"].isNull && it["favourable"].isNull && it["original"].isNull, "$it")
            }
        }
        assertEquals(
            70_000L,
            body
                .section("NET_SALES")
                .row(null)
                .month("2026-01")
                .long("actual"),
        )

        val next = c.reader().execution("year" to "2027")
        assertEquals(12, next["toMonth"].asInt())
        assertEquals((1..12).map { "2027-%02d".format(it) }, next["result"]["months"].map { it["month"].asText() })
        assertEquals(0L, next["result"]["range"].long("actual"))
    }

    @Test
    fun `TC-REP-016-06 one account`() {
        val c = company()
        modified(c)
        val reader = c.reader()
        val a = reader.execution("fromMonth" to "1", "toMonth" to "2", "accountId" to c.id(SALES).toString())
        assertEquals(listOf("NET_SALES"), a["sections"].map { it["key"].asText() })
        assertEquals(listOf<String?>(SALES), a.section("NET_SALES").codes())
        assertEquals(a.section("NET_SALES").row(SALES)["range"], a.section("NET_SALES")["range"])
        assertTrue(a["result"].isNull)
        val d = reader.execution("fromMonth" to "1", "toMonth" to "2", "accountId" to c.id(COMMISSIONS).toString())
        val row = d.section("OPERATING_EXPENSES").row(COMMISSIONS)["range"]
        assertEquals(listOf(0L, 2_000L), listOf(row.long("budget"), row.long("actual")))
        val other = company()
        listOf(c.id("4110101"), c.id(CASH), other.id(SALES), "x").forEach {
            reader
                .get(PATH, "accountId" to it.toString())
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value("accountId"))
        }
    }

    @Test
    fun `TC-REP-016-07 parameters`() {
        val c = company()
        val reader = c.reader()
        val body = reader.execution()
        assertEquals(listOf(2026, 1, 11), listOf(body["year"].asInt(), body["fromMonth"].asInt(), body["toMonth"].asInt()))
        listOf(
            listOf("year" to "2025") to "year",
            listOf("year" to "2028") to "year",
            listOf("year" to "x") to "year",
            listOf("fromMonth" to "0") to "fromMonth",
            listOf("toMonth" to "13") to "toMonth",
            listOf("fromMonth" to "5", "toMonth" to "4") to "fromMonth",
            listOf("accountId" to "x") to "accountId",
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
                "LOG_GER" to Profiles.LOG_GER,
                "no permission" to emptyArray(),
            )
        (missingBudget.mapValues { "budget.read" } + mapOf("budget.read alone" to "report.read")).forEach { (profile, missing) ->
            val codes = missingBudget[profile] ?: arrayOf("budget.read")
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

        fun csv(vararg query: Pair<String, String>): List<String> =
            reader
                .getWith(PATH, mapOf("Accept" to "text/csv"), "fromMonth" to "1", "toMonth" to "2", *query)
                .andExpect(status().isOk)
                .andReturn()
                .response
                .let {
                    assertTrue(it.getHeader("Content-Disposition")!!.contains("presupuesto-y-ejecucion-2026-01-02.csv"))
                    val text = it.getContentAsString(StandardCharsets.UTF_8)
                    assertTrue(text.startsWith(""), "byte order mark")
                    text.removePrefix("﻿").trim().split("\r\n")
                }
        val lines = csv()
        assertEquals("\"Sección\",\"Código\",\"Cuenta\",\"Mes\",\"Original\",\"Presupuesto\",\"Real\",\"Variación\",\"Var. %\"", lines[0])
        // Rows by section and month (two rows in each of the first three sections, one in the last two), each section's total
        // per month, and the result per month.
        assertEquals(1 + (2 * 2 + 2) * 3 + (1 * 2 + 2) * 2 + 2, lines.size)
        assertTrue(
            lines[1].startsWith("\"Ventas netas\",\"$SALES\",") && lines[1].endsWith(",\"2026-01\",1000.00,1100.00,1200.00,100.00,9.09"),
            lines[1],
        )
        assertTrue(lines[3].startsWith("\"Ventas netas\",\"\",\"Sin presupuesto\",\"2026-01\",0.00,0.00,0.00,0.00,"), lines[3])
        assertTrue(lines[5].startsWith("\"Ventas netas\",\"\",\"Total ventas netas\",\"2026-01\","), lines[5])
        assertTrue(lines.last().startsWith("\"\",\"\",\"Resultado\",\"2026-02\","), lines.last())
        val export = auditEvents(c.tenant, "report.export").single().after!!
        assertTrue(export.contains("budget-execution") && export.contains("\"toMonth\": 2"), export)

        val one = csv("accountId" to c.id(SALES).toString())
        assertEquals(1 + 2, one.size)
        assertTrue(one.drop(1).all { it.contains("\"$SALES\"") })
    }

    @Test
    fun `TC-REP-016-10 tenant isolation`() {
        val a = company()
        val b = company()
        BudgetSeed.approved(a.tenant, 2026, mapOf(a.id(SALES) to flat(500_000), a.id(COST) to flat(1_000)))
        val bVersion = BudgetSeed.approved(b.tenant, 2026, mapOf(b.id(SALES) to flat(100_000)))
        a.post("2026-01-05", CASH, SALES, 900_000)
        b.post("2026-01-05", CASH, SALES, 70_000)
        val body = b.reader().execution("fromMonth" to "1", "toMonth" to "1")
        assertEquals(bVersion.toString(), body["version"]["id"].asText())
        assertEquals(listOf(SALES, null), body.section("NET_SALES").codes())
        assertEquals(listOf<String?>(null), body.section("COST_OF_SALES").codes())
        assertEquals(listOf(100_000L, 70_000L), body.section("NET_SALES")["range"].let { listOf(it.long("budget"), it.long("actual")) })
        assertFalse(body.toString().contains(a.id(SALES).toString()))
    }

    private companion object {
        const val PATH = "/api/v1/reports/budget-execution"

        /** Financial income, under 6130102 (BR-FIN-004): family 6 in the chart, on the credit side. */
        const val FINANCIAL_INCOME = "613010201"

        /** An operating expense no version budgets ("Sin presupuesto"). */
        const val COMMISSIONS = "612010102"
    }
}
