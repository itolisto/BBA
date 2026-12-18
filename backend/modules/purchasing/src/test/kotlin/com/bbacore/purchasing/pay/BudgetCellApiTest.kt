package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-PUR-033 (the budget cells of a draft's lines), and the cell every line answers (BR-PUR-027; UC-PUR-002, UC-PUR-010,
 * UC-PAY-002, UC-PAY-003 as revised by V270 T-BUD B3): resolved by the posting's own rules, never by the web.
 */
class BudgetCellApiTest : AbstractApiTest() {
    private class Setup(
        val c: PayCompany,
    ) {
        val centre: UUID = c.cc
        val line: UUID = TestDimensions.businessLine(c.tenant, "21")
        val itemLine: UUID = TestDimensions.businessLine(c.tenant, "22")
        val p1: UUID = c.p1
        val p2: UUID = c.p2
        val expense: UUID = c.account(Codes.EXPENSE)
        val asset: UUID = c.account(FIXED_ASSET)

        init {
            // p1 names its inventory account and its own business line; p2 names neither, so the INVENTORY role's account stands.
            c.owner(
                "UPDATE product SET inventory_account_id = '${c.account("113020101")}', business_line_id = '$itemLine', " +
                    "version = version + 1 WHERE id = '$p1'",
            )
            c.assetClass()
        }
    }

    private fun setup() = Setup(PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) }))

    private fun Setup.url(vararg lines: String) = lines.map { "line" to it }.toTypedArray()

    @Test
    fun `TC-PUR-033-01 the cells of the three kinds`() {
        val s = setup()
        val answer =
            s.c.po.buyer
                .get(
                    BUDGET_CELLS,
                    "costCenterId" to "${s.centre}",
                    "businessLineId" to "${s.line}",
                    *s.url("INVENTARIO:${s.p1}", "INVENTARIO:${s.p2}", "GASTO:${s.expense}", "ACTIVO_FIJO:${s.asset}"),
                ).andExpect(status().isOk)
        assertEquals(listOf("INVENTARIO", "INVENTARIO", "GASTO", "ACTIVO_FIJO"), answer.read<List<String>>("$.items[*].kind"))
        assertEquals(
            listOf(s.p1, s.p2, s.expense, s.asset).map { it.toString() },
            answer.read<List<String>>("$.items[*].id"),
            "the order asked",
        )
        assertEquals(
            listOf("113020101", Codes.INVENTORY, Codes.EXPENSE, FIXED_ASSET),
            answer.read<List<String>>("$.items[*].cell.account.code"),
        )
        assertEquals(listOf("22", "21", "21", "21"), answer.read<List<String>>("$.items[*].cell.businessLine.code"))
        assertEquals(List(4) { "11" }, answer.read<List<String>>("$.items[*].cell.costCenter.code"), "the document's on every line")
    }

    @Test
    fun `TC-PUR-033-02 the cell is the cell the posting uses`() {
        val s = setup()
        val c = s.c
        val lines =
            listOf(
                c.inventory(s.p1, 1000, 1120),
                c.inventory(s.p2, 1000, 1120),
                c.expense(1120, Codes.EXPENSE),
                c.expense(1120, FIXED_ASSET, kind = "ACTIVO_FIJO"),
            )
        val asked =
            c.po.buyer
                .get(
                    BUDGET_CELLS,
                    "costCenterId" to "${s.centre}",
                    "businessLineId" to "${s.line}",
                    *s.url("INVENTARIO:${s.p1}", "INVENTARIO:${s.p2}", "GASTO:${s.expense}", "ACTIVO_FIJO:${s.asset}"),
                ).read<List<Map<String, Any?>>>("$.items[*].cell")
        val id = c.recorded(c.body(lines, extra = """"costCenterId":"${s.centre}","businessLineId":"${s.line}""""))
        val invoice = c.reader.get("$INVOICES/$id").andExpect(status().isOk)
        assertEquals("CONTABILIZADA", invoice.read<String>("$.status"))
        assertEquals(asked, invoice.read<List<Map<String, Any?>>>("$.lines[*].cell"), "the draft's cells are the posted invoice's")
        // ... and each is its entry line's, as posted.
        val entry = c.entryLines(c.entryOf(id)["id"])
        asked.forEachIndexed { index, cell ->
            @Suppress("UNCHECKED_CAST")
            fun id(name: String) = (cell[name] as Map<String, Any?>?)?.get("id")?.toString()
            assertEquals(((cell["account"] as Map<*, *>)["code"]), entry[index]["code"], "line ${index + 1}")
            assertEquals(id("costCenter"), entry[index]["cost_center_id"]?.toString(), "line ${index + 1}")
            assertEquals(id("businessLine"), entry[index]["business_line_id"]?.toString(), "line ${index + 1}")
        }
    }

    @Test
    fun `TC-PAY-002-06 a waiting invoice's cells are resolved as its posting will`() {
        val s = setup()
        val c = s.c
        val order =
            c.approvedOrder(
                listOf(c.po.inventory(s.p1, 12_000, 1000), c.po.expense(15_000)),
                extra = """"businessLineId":"${s.line}"""",
            )
        // A price above the order's: the invoice waits for its authorisation, with no entry yet.
        val waiting =
            c
                .record(
                    c.body(
                        listOf(c.inventory(s.p1, 12_000, 1100, orderLine = 1)),
                        order = order,
                        extra = """"costCenterId":"${s.centre}","businessLineId":"${s.line}"""",
                    ),
                ).andExpect(status().isCreated)
        assertEquals("PENDIENTE_AUTORIZACION", waiting.read<String>("$.status"))
        assertEquals("113020101", waiting.read<String>("$.lines[0].cell.account.code"))
        assertEquals("22", waiting.read<String>("$.lines[0].cell.businessLine.code"), "the item's own business line")
        assertEquals("11", waiting.read<String>("$.lines[0].cell.costCenter.code"))
    }

    @Test
    fun `TC-PUR-033-03 empty is Sin asignar`() {
        val s = setup()
        val answer =
            s.c.po.buyer
                .get(BUDGET_CELLS, *s.url("GASTO:${s.expense}"))
                .andExpect(status().isOk)
        assertEquals(Codes.EXPENSE, answer.read<String>("$.items[0].cell.account.code"))
        assertNull(answer.read<Any?>("$.items[0].cell.costCenter"))
        assertNull(answer.read<Any?>("$.items[0].cell.businessLine"))
    }

    @Test
    fun `TC-PUR-033-04 not found, invalid parameters and permissions`() {
        val s = setup()
        val c = s.c
        val other = setup()
        val buyer = c.po.buyer
        val service = c.product("SERVICIO")
        // E3: the same 404 for a missing and a foreign id, and for a service.
        val bodies =
            listOf(
                "GASTO:${other.expense}",
                "GASTO:${UUID.randomUUID()}",
                "INVENTARIO:${other.p1}",
                "INVENTARIO:${UUID.randomUUID()}",
                "INVENTARIO:$service",
            ).map {
                buyer
                    .get(BUDGET_CELLS, "line" to it)
                    .expectError(404, "RESOURCE_NOT_FOUND")
                    .andReturn()
                    .response.contentAsString
            }
        assertEquals(1, bodies.map { it.replace(Regex("\"(traceId|trace_id)\":\"[^\"]*\""), "") }.toSet().size, "the same body")
        buyer.get(BUDGET_CELLS, "costCenterId" to "${other.centre}", *s.url("GASTO:${s.expense}")).expectError(404, "RESOURCE_NOT_FOUND")
        buyer
            .get(
                BUDGET_CELLS,
                "businessLineId" to "${UUID.randomUUID()}",
                *s.url("GASTO:${s.expense}"),
            ).expectError(404, "RESOURCE_NOT_FOUND")

        // E2.
        fun invalid(
            param: String,
            vararg query: Pair<String, String>,
        ) = assertEquals(param, buyer.get(BUDGET_CELLS, *query).expectError(400, "QUERY_PARAM_INVALID").read<String>("$.params.param"))
        invalid("line")
        invalid("line", *Array(51) { "line" to "GASTO:${s.expense}" })
        invalid("line", "line" to "MAL")
        invalid("line", "line" to "GASTO:no-es-un-id")
        invalid("line", "line" to "IMPORTACION:${s.expense}")
        invalid("line", "line" to "OTRO:${s.expense}")
        invalid("costCenterId", "costCenterId" to "1", *s.url("GASTO:${s.expense}"))
        invalid("businessLineId", "businessLineId" to "${s.line}", "businessLineId" to "${s.line}", *s.url("GASTO:${s.expense}"))
        invalid("otro", "otro" to "1", *s.url("GASTO:${s.expense}"))
        // E1: neither permission; a reader of orders only; and `supplier_invoice.post` alone is enough.
        val refused =
            c.po.reader
                .get(BUDGET_CELLS, *s.url("GASTO:${s.expense}"))
                .expectError(403, "AUTH_FORBIDDEN")
        assertEquals("purchase_order.create", refused.read<String>("$.params.permission"))
        c.reader.get(BUDGET_CELLS, *s.url("GASTO:${s.expense}")).expectError(403, "AUTH_FORBIDDEN")
        c.accountant.get(BUDGET_CELLS, *s.url("GASTO:${s.expense}")).andExpect(status().isOk)
        buyer.get(BUDGET_CELLS, *Array(50) { "line" to "GASTO:${s.expense}" }).andExpect(status().isOk)
    }

    @Test
    fun `TC-PUR-010-06 TC-PAY-003-99 an open order proposes its lines' accounts and cells, and its business line`() {
        val s = setup()
        val c = s.c
        val order =
            c.approvedOrder(
                listOf(c.po.inventory(s.p1, 12_000, 1000), c.po.expense(15_000)),
                extra = """"businessLineId":"${s.line}","costCenterId":"${s.centre}"""",
            )
        val open = c.accountant.get("$ORDERS/open-for-invoice", "supplierId" to c.supplier.toString()).andExpect(status().isOk)
        assertEquals("21", open.read<String>("$.items[0].businessLine.code"))
        assertEquals(
            listOf(null, Codes.EXPENSE),
            open.read<List<Map<String, Any?>?>>("$.items[0].lines[*].account").map { it?.get("code") },
        )
        assertEquals(listOf("113020101", Codes.EXPENSE), open.read<List<String>>("$.items[0].lines[*].cell.account.code"))
        assertEquals(listOf("22", "21"), open.read<List<String>>("$.items[0].lines[*].cell.businessLine.code"))
        // The invoice that bills it takes those proposals (editable) and posts exactly the cells proposed.
        val proposed = open.read<List<Map<String, Any?>>>("$.items[0].lines[*].cell")
        val id =
            c.recorded(
                c.body(
                    listOf(c.inventory(s.p1, 12_000, 1000, orderLine = 1), c.expense(15_000, Codes.EXPENSE, orderLine = 2)),
                    order = order,
                    extra = """"costCenterId":"${s.centre}","businessLineId":"${s.line}"""",
                ),
            )
        val invoice = c.reader.get("$INVOICES/$id").andExpect(status().isOk)
        assertEquals("CONTABILIZADA", invoice.read<String>("$.status"))
        assertEquals(proposed, invoice.read<List<Map<String, Any?>>>("$.lines[*].cell"))
        // The order's own answer carries the same cells.
        val orderCells =
            c.po.admin
                .get("$ORDERS/$order")
                .read<List<Map<String, Any?>>>("$.lines[*].cell")
        assertEquals(proposed, orderCells)
        c.po.admin
            .get("$ORDERS/$order")
            .andExpect(status().isOk)
            .also { assertEquals("FACTURADA", it.read<String>("$.status")) }
    }

    private companion object {
        const val BUDGET_CELLS = "/api/v1/purchasing/budget-cells"
        const val ORDERS = "/api/v1/purchase-orders"
    }
}
