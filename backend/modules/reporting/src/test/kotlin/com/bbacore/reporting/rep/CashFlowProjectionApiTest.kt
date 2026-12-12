package com.bbacore.reporting.rep

import com.bbacore.purchasing.api.PayablesTotal
import com.bbacore.reporting.rep.Dash.Companion.CAPITAL
import com.bbacore.reporting.rep.Dash.Companion.CASH
import com.bbacore.sales.api.ReceivablesTotal
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * UC-REP-027, the cash flow, historical and projected (slice 14g, BR-TRE-024, BR-TRE-023), against the open items' own totals
 * (UC-SAL-006 and UC-PAY-005 through `ReceivablesTotal` and `PayablesTotal`) and the cash-flow statement (UC-FIN-011). The clock is
 * at Tuesday 2026-11-17 in Guatemala: week 0 runs from Monday 2026-11-16.
 */
class CashFlowProjectionApiTest : AbstractApiTest() {
    @Autowired private lateinit var receivables: ReceivablesTotal

    @Autowired private lateinit var payables: PayablesTotal

    @Autowired private lateinit var tenantTransaction: com.bbacore.platform.api.tenant.TenantTransaction

    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    private fun today(): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    private val monday = LocalDate.parse("2026-11-16")

    private fun week(date: LocalDate): Int = maxOf(0, (ChronoUnit.DAYS.between(monday, date) / 7).toInt())

    /** A company with its cash, the rubros COBROS (group 11) and PROVEEDORES (group 21), and the planning codes' clients. */
    private inner class World {
        val dash = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)
        val cobros: UUID
        val proveedores: UUID
        val otros: UUID
        val planner: TestClient by lazy {
            dash.client(
                "cash_flow_plan.read",
                "cash_flow_plan.update",
                "sale.read",
                "supplier_invoice.read",
            )
        }

        init {
            dash.owner(
                "INSERT INTO cash_flow_rubro (tenant_id, code, name, activity) VALUES ('${dash.tenant}', 'COBROS', 'Cobros', 'OPERACION')",
                "INSERT INTO cash_flow_rubro (tenant_id, code, name, activity) VALUES " +
                    "('${dash.tenant}', 'PROVEEDORES', 'Proveedores', 'OPERACION')",
                "INSERT INTO cash_flow_rubro (tenant_id, code, name, activity) VALUES ('${dash.tenant}', 'OTROS', 'Otros', 'FINANCIAMIENTO')",
                "INSERT INTO account_cash_flow_rubro (tenant_id, account_id, rubro_id) SELECT a.tenant_id, a.id, r.id FROM account a " +
                    "JOIN cash_flow_rubro r ON r.tenant_id = a.tenant_id AND r.code = 'COBROS' WHERE a.tenant_id = '${dash.tenant}' AND a.code = '11'",
                "INSERT INTO account_cash_flow_rubro (tenant_id, account_id, rubro_id) SELECT a.tenant_id, a.id, r.id FROM account a " +
                    "JOIN cash_flow_rubro r ON r.tenant_id = a.tenant_id AND r.code = 'PROVEEDORES' " +
                    "WHERE a.tenant_id = '${dash.tenant}' AND a.code = '21'",
            )
            cobros = dash.query("SELECT id FROM cash_flow_rubro WHERE code = 'COBROS'").single()["id"] as UUID
            proveedores = dash.query("SELECT id FROM cash_flow_rubro WHERE code = 'PROVEEDORES'").single()["id"] as UUID
            otros = dash.query("SELECT id FROM cash_flow_rubro WHERE code = 'OTROS'").single()["id"] as UUID
            dash.post("2026-11-02", CASH, CAPITAL, 1_000_000)
        }

        fun due(
            table: String,
            id: String,
        ): LocalDate =
            LocalDate.parse(
                dash.query("SELECT due_date::text AS due FROM $table WHERE id = ?", UUID.fromString(id)).single()["due"] as String,
            )

        fun commitment(
            direction: String,
            amount: Long,
            date: LocalDate,
            rubro: UUID = otros,
        ): String =
            JsonPath.read(
                planner
                    .post(
                        "/api/v1/cash-flow/commitments",
                        """{"direction":"$direction","rubroId":"$rubro","description":"Compromiso $amount",""" +
                            """"counterparty":"Banco","amount":$amount,"expectedDate":"$date"}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            )

        fun projection(vararg query: Pair<String, String>): String = planner.get(PATH, *query).json()
    }

    private fun cents(
        json: String,
        path: String,
    ): Long = (JsonPath.read<Any>(json, path) as Number).toLong()

    private fun row(
        json: String,
        rubro: UUID?,
        side: String,
    ): List<Long> {
        val filter = if (rubro == null) "@.rubro == null" else "@.rubro.id == '$rubro'"
        return JsonPath.read<List<List<Number>>>(json, "$.rubros[?($filter)].$side").single().map { it.toLong() }
    }

    @Test
    fun `TC-REP-027-01 each source in its period and rubro, chained from the cash at today`() {
        val w = World()
        val sale = w.dash.sale(11_200)
        // An overdue receivable: a sale recorded on 1 October (a DTE is dated at most five days back), due the 31st.
        clock.setTo(Instant.parse("2026-10-01T18:00:00Z"))
        val overdue = w.dash.sale(22_400, LocalDate.parse("2026-10-01"))
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
        // The aging's formula (BR-SAL-021): a partial collection lowers the open balance, a voided one does not.
        w.dash.receipt(sale, 4_200)
        w.dash.voidReceipt(w.dash.receipt(overdue, 22_400))
        val invoice = w.dash.invoice(5_600)
        // An advance awaiting payment (on its date, the role ADVANCES' account) and a payment to SAT of IVA awaiting approval (on its
        // date, the tax line's account): both outflows of today's week (slice 14c-1, 14h).
        w.dash.owner(
            "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${w.dash.tenant}', 'ADVANCES', '${w.dash.id("112040105")}')",
        )
        w.dash
            .client("advance.read", "advance.create", "supplier.read", "dimension.read")
            .post(
                "/api/v1/advances",
                """{"kind":"PROVEEDOR","supplierId":"${w.dash.supplier}","branchId":"${w.dash.branch}","advanceDate":"${today()}",""" +
                    """"amount":3000,"purpose":"Anticipo de repuestos"}""",
                key(),
            ).andExpect(status().isCreated)
        w.dash
            .client("payment.read", "payment.prepare", "supplier_invoice.read", "supplier.read", "bank.read")
            .post(
                "/api/v1/sat-payments",
                """{"kind":"IMPUESTO","taxType":"IVA","month":"2026-10","bankAccountId":"${w.dash.bank}","paymentDate":"${today()}",""" +
                    """"amount":1250,"method":"BANCASAT"}""",
                key(),
            ).andExpect(status().isCreated)
        val outflow = w.commitment("SALIDA", 30_000, LocalDate.parse("2026-12-01"))
        val inflow = w.commitment("ENTRADA", 7_000, LocalDate.parse("2026-11-20"), w.cobros)
        val cancelled = w.commitment("SALIDA", 99_000, LocalDate.parse("2026-11-20"))
        w.planner
            .post("/api/v1/cash-flow/commitments/$cancelled/close", """{"status":"CANCELADO","reason":"No va"}""", ifMatch(1))
            .andExpect(status().isOk)

        // Slice 14e: cash sent to the transit account (a deposit in transit, 111020115) is cash already held, never an inflow to come.
        w.dash.post(today().toString(), "111020115", CASH, 4_000)
        val json = w.projection("grain" to "WEEK", "history" to "0")
        assertEquals("2026-11-17", JsonPath.read(json, "$.asOf"))
        assertEquals(13, JsonPath.read<List<Any>>(json, "$.periods").size)
        assertEquals("2026-11-16", JsonPath.read(json, "$.periods[0].from"))
        assertEquals(1_004_200, cents(json, "$.openingCash"), "the capital and the collection received in cash")
        val expected = LongArray(13)
        expected[week(w.due("sale", sale))] += 7_000
        expected[week(w.due("sale", overdue))] += 22_400
        expected[week(LocalDate.parse("2026-11-20"))] += 7_000
        assertEquals(0, week(w.due("sale", overdue)), "the overdue sale in week 0")
        assertEquals(expected.toList(), row(json, w.cobros, "inflows"))
        assertEquals(22_400, cents(json, "$.overdueInflow"))
        val payable = row(json, w.proveedores, "outflows")
        val tax = LongArray(13).also { it[0] = 1_250 }
        assertEquals(5_600 + tax[week(w.due("supplier_invoice", invoice))], payable[week(w.due("supplier_invoice", invoice))])
        assertEquals(5_600 + 1_250, payable.sum(), "the invoice and the IVA to pay, both on group 21")
        assertEquals(3_000, row(json, w.cobros, "outflows")[0], "the advance, on 112040105 (group 11)")
        val others = row(json, w.otros, "outflows")
        assertEquals(30_000, others[week(LocalDate.parse("2026-12-01"))], "the commitment in its own rubro")
        assertEquals(30_000, others.sum(), "the cancelled commitment is not counted")
        assertTrue(JsonPath.read<List<Any>>(json, "$.rubros[?(@.rubro == null)]").isEmpty(), "every flow classified")
        // The closings chain from the cash at today.
        var closing = 1_004_200L
        JsonPath.read<List<Map<String, Number>>>(json, "$.periods").forEach {
            closing += it.getValue("inflow").toLong() - it.getValue("outflow").toLong()
            assertEquals(closing, it.getValue("closing").toLong())
        }
        assertEquals("VERDE", JsonPath.read(json, "$.light"))
        // The open items agree with the receivables' and payables' own totals at today.
        val today = today()
        val totals =
            tenantTransaction.execute(w.dash.tenant) { receivables.at(today, today).amount to payables.at(today, today).amount }
        assertEquals(totals.first, 7_000L + 22_400)
        assertEquals(totals.second, 5_600L)
        listOf(outflow, inflow).forEach { assertTrue(it.isNotBlank()) }
    }

    @Test
    fun `TC-REP-027-02 a moved date moves its flow, and back when cleared`() {
        val w = World()
        val sale = w.dash.sale(11_200)
        val due = w.due("sale", sale)
        val later = due.plusWeeks(2)
        w.planner
            .put("/api/v1/cash-flow/expected-dates/SALE/$sale", """{"expectedDate":"$later","reason":"Cliente pidió plazo"}""", "\"0\"")
            .andExpect(status().isOk)
        val moved = w.projection()
        assertEquals(0, row(moved, w.cobros, "inflows")[week(due)])
        assertEquals(11_200, row(moved, w.cobros, "inflows")[week(later)])
        val item =
            w.planner
                .get("$PATH/items", "period" to "${week(later)}", "rubroId" to "${w.cobros}", "direction" to "ENTRADA")
                .json()
        assertEquals(1, cents(item, "$.items[0].movedVersion"))
        assertEquals(later.toString(), JsonPath.read(item, "$.items[0].expectedDate"))
        assertEquals(due.toString(), JsonPath.read(item, "$.items[0].dueDate"))
        w.planner.delete("/api/v1/cash-flow/expected-dates/SALE/$sale", "\"1\"").andExpect(status().isNoContent)
        assertEquals(11_200, row(w.projection(), w.cobros, "inflows")[week(due)])
    }

    @Test
    fun `TC-REP-027-03 a fulfilled commitment leaves the projection`() {
        val w = World()
        val sale = w.dash.sale(11_200)
        val commitment = w.commitment("ENTRADA", 11_200, LocalDate.parse("2026-11-25"), w.cobros)
        assertEquals(11_200, row(w.projection(), w.cobros, "inflows")[1])
        w.planner
            .post(
                "/api/v1/cash-flow/commitments/$commitment/close",
                """{"status":"CUMPLIDO","documentType":"SALE","documentId":"$sale"}""",
                ifMatch(1),
            ).andExpect(status().isOk)
        assertEquals(0, row(w.projection(), w.cobros, "inflows")[1])
    }

    @Test
    fun `TC-REP-027-04 the scenario scales each cell half up, and the light follows the reserve`() {
        val w = World()
        w.commitment("ENTRADA", 1_001, LocalDate.parse("2026-11-20"), w.cobros)
        w.commitment("SALIDA", 1_001, LocalDate.parse("2026-11-27"), w.cobros)
        w.commitment("SALIDA", 900_000, LocalDate.parse("2026-12-04"))
        val scaled = w.projection("collectionPct" to "50", "paymentPct" to "150")
        assertEquals(501, row(scaled, w.cobros, "inflows")[0], "1001 × 50 % = 500.5, half up")
        assertEquals(1_502, row(scaled, w.cobros, "outflows")[1], "1001 × 150 % = 1501.5, half up")
        assertEquals(1_000_000 + 501 - 1_502 - 1_350_000, cents(scaled, "$.lowestClosing"))
        assertEquals("ROJO", JsonPath.read(scaled, "$.light"))

        assertEquals(1_000_000 + 1_001 - 1_001 - 900_000, cents(w.projection(), "$.lowestClosing"))
        assertEquals("VERDE", JsonPath.read(w.projection(), "$.light"), "no reserve: compared with zero")
        val settings =
            w.planner
                .get("/api/v1/cash-flow/settings")
                .andReturn()
                .response
                .getHeader("ETag")
        w.planner.put("/api/v1/cash-flow/settings", """{"minimumReserve":150000}""", settings).andExpect(status().isOk)
        val amber = w.projection()
        assertEquals(150_000, cents(amber, "$.minimumReserve"))
        assertEquals("AMARILLO", JsonPath.read(amber, "$.light"))
    }

    @Test
    fun `TC-REP-027-05 months, and the history equal to the cash-flow statement`() {
        val w = World()
        w.dash.post("2026-09-10", CASH, CAPITAL, 50_000)
        val json = w.projection("grain" to "MONTH", "history" to "3")
        assertEquals(12, JsonPath.read<List<Any>>(json, "$.periods").size)
        assertEquals("2026-11-01", JsonPath.read(json, "$.periods[0].from"))
        assertEquals("2027-10-31", JsonPath.read(json, "$.periods[11].to"))
        assertEquals(listOf(8, 9, 10), JsonPath.read<List<Int>>(json, "$.history[*].month"))
        val statement =
            w.dash
                .client("report.read")
                .get("/api/v1/reports/cash-flow", "year" to "2026", "fromMonth" to "8", "toMonth" to "10")
                .json()
        assertEquals(
            JsonPath.read<List<Number>>(statement, "$.months[*].closing").map { it.toLong() },
            JsonPath.read<List<Number>>(json, "$.history[*].closing").map { it.toLong() },
        )
        assertEquals(50_000, cents(json, "$.history[1].net"))
    }

    @Test
    fun `TC-REP-028-01 the flows behind a figure, each gated by its source's code`() {
        val w = World()
        val sale = w.dash.sale(11_200)
        val invoice = w.dash.invoice(5_600)
        // Both in one cell: the invoice's due date moved to the sale's.
        val due = w.due("sale", sale)
        w.planner
            .put("/api/v1/cash-flow/expected-dates/SUPPLIER_INVOICE/$invoice", """{"expectedDate":"$due","reason":"Acuerdo"}""", "\"0\"")
            .andExpect(status().isOk)
        val limited = w.dash.client("cash_flow_plan.read", "sale.read")
        val cell = limited.get("$PATH/items", "period" to "${week(due)}").json()
        assertEquals(listOf(sale), JsonPath.read<List<String>>(cell, "$.items[*].id"))
        assertEquals(1, cents(cell, "$.hidden"))
        val full = w.planner.get("$PATH/items", "period" to "${week(due)}", "rubroId" to "NONE").json()
        assertEquals(0, JsonPath.read<List<Any>>(full, "$.items").size)
    }

    @Test
    fun `TC-REP-027-07 bad parameters, the permission and the tenant`() {
        val w = World()
        for (query in listOf("grain" to "DAY", "collectionPct" to "201", "paymentPct" to "-1", "history" to "13", "x" to "1")) {
            w.planner
                .get(PATH, query)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value(query.first))
        }
        w.dash
            .client("report.read")
            .get(PATH)
            .andExpect(status().isForbidden)
        val other = World()
        other.commitment("SALIDA", 77_000, LocalDate.parse("2026-11-20"))
        assertTrue(
            JsonPath.read<List<Any>>(w.projection(), "$.rubros[?(@.rubro.code == 'OTROS')]").isEmpty(),
            "B's commitment never counted",
        )
    }

    @Test
    fun `TC-REP-028-02 bad parameters`() {
        val w = World()
        for (query in listOf(listOf("period" to "13"), listOf("period" to "0", "rubroId" to "x"), listOf("direction" to "X"))) {
            w.planner
                .get("$PATH/items", *query.toTypedArray())
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
        }
    }

    private companion object {
        const val PATH = "/api/v1/reports/cash-flow-projection"
    }
}
