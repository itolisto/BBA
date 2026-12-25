package com.bbacore.reporting.rep

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestDimensions
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * UC-REP-020 and UC-REP-021 (T-PRICE stage 3): the range's live sales by product from `sales.api.SaleLineFacts`, by family and by
 * the ABC groups. Goods are sold through the sales API from stock opened as the owner, at their list price.
 */
class ProductProfitApiTest : AbstractApiTest() {
    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("\$.code").value(code))

    @BeforeEach
    fun fixClock() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    private fun today(): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    private fun company() = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)

    private val families = "/api/v1/reports/family-margins"
    private val abc = "/api/v1/reports/abc-profitability"

    /** A catalogue node as the owner: its id. */
    private fun Dash.node(
        code: String,
        name: String,
        parent: UUID? = null,
        businessLine: UUID? = null,
    ): UUID {
        val id = UUID.randomUUID()
        val parentPath = parent?.let { query("SELECT path FROM item_class WHERE id = ?", it).single()["path"] as String }
        val path = if (parentPath == null) code else "$parentPath/$code"
        val level = path.count { it == '/' } + 1
        owner(
            "INSERT INTO item_class (id, tenant_id, code, name, level, parent_id, path, business_line_id) VALUES ('$id', '$tenant', " +
                "'$code', '$name', $level, ${parent?.let { "'$it'" } ?: "NULL"}, '$path', ${businessLine?.let { "'$it'" } ?: "NULL"})",
        )
        return id
    }

    /** A good on [node] with [stock] units opened at [unitCost] cents each, listed at [price] cents. */
    private fun Dash.good(
        node: UUID?,
        price: Long,
        unitCost: Long,
        stock: Long = 100,
    ): UUID {
        val p = product("PRODUCTO", price)
        node?.let { owner("UPDATE product SET class_id = '$it', version = version + 1 WHERE id = '$p'") }
        opening(p, stock * 1000, stock * unitCost, today().minusMonths(1))
        return p
    }

    /** A cash sale of [units] of each product at its list price on [date] at [branchId]: its id. */
    private fun Dash.sell(
        date: LocalDate,
        vararg lines: Pair<UUID, Long>,
        branchId: UUID = branch,
    ): String {
        val body =
            lines.joinToString(",", prefix = "[", postfix = "]") { (product, units) ->
                val price =
                    query("SELECT unit_price FROM product_price_tier WHERE product_id = ? AND from_quantity = 0", product)
                        .single()["unit_price"]
                """{"productId":"$product","quantity":${units * 1000},"unitPrice":$price}"""
            }
        return JsonPath.read(
            seller
                .post(
                    "/api/v1/sales",
                    """{"customerId":"$customer","saleDate":"$date","branchId":"$branchId","condition":"CREDITO","lines":$body}""",
                    key(),
                ).andExpect(status().isCreated)
                .andReturn()
                .response.contentAsString,
            "$.id",
        )
    }

    private fun reader(c: Dash) = c.client("report.read", "stock_cost.read")

    /** A credit note of [quantity] thousandths returned on sale line 1 dated today, authorised by another person: its id. */
    private fun Dash.returnGoods(
        sale: String,
        quantity: Long,
    ): String {
        val returns = id("411010501")
        owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', 'SALES_RETURNS', '$returns')")
        val note =
            JsonPath.read<String>(
                client("sale_note.create", "sale.read")
                    .post(
                        "/api/v1/sale-notes/credit",
                        """{"saleId":"$sale","reasonKind":"DEVOLUCION","reason":"Producto devuelto","noteDate":"${today()}",""" +
                            """"refundForm":"SALDO","goodsOutcome":"RECIBIDA","goodsReference":"REC-001",""" +
                            """"lines":[{"saleLineNo":1,"quantityReturned":$quantity}]}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            )
        val version = query("SELECT version FROM sale_note WHERE id = ?::uuid", note).single()["version"].toString()
        client("sale_note.authorize", "sale.read")
            .post("/api/v1/sale-notes/$note/authorize", "{}", ifMatch(version))
            .andExpect(status().isOk)
        return note
    }

    @Test
    fun `TC-REP-020-01 per family`() {
        val c = company()
        val klass = c.node("AB", "Abarrotes")
        val drinks = c.node("BEB", "Bebidas", klass)
        val snacks = c.node("SNK", "Golosinas", klass)
        val water = c.good(drinks, 1120, 700)
        val soda = c.good(drinks, 2240, 1500)
        val candy = c.good(snacks, 560, 300)
        val bag = c.good(klass, 1120, 1000)
        val loose = c.good(null, 1120, 500)
        c.opening(water, 100_000, 70_000, today().minusMonths(1), c.branch2)
        val day = today().minusDays(2)
        c.sell(day, water to 10, soda to 2, c.service to 1)
        c.sell(day, candy to 4, bag to 1, loose to 1)
        c.voidSale(c.sell(day, water to 5)).andExpect(status().isOk)
        c.sell(day, water to 3, branchId = c.branch2)
        val from = today().withDayOfMonth(1)
        val answer = reader(c).get(families, "from" to "$from", "to" to "${today()}").andExpect(status().isOk)
        // Two families, then the goods on the class alone and those on no node (no family: the path skips them).
        assertEquals(4, JsonPath.read<Int>(answer.andReturn().response.contentAsString, "$.items.length()"))
        assertEquals(
            listOf("AB/BEB", "AB/SNK"),
            JsonPath.read<List<String?>>(answer.andReturn().response.contentAsString, "$.items[*].family.code"),
        )
        // Bebidas: 13 waters (net 1 000 each) and 2 sodas (net 2 000 each): net 17 000, cost 13 × 700 + 2 × 1 500 = 12 100.
        val body = answer.andReturn().response.contentAsString
        assertEquals(17_000, JsonPath.read<Int>(body, "$.items[0].netSales"))
        assertEquals(12_100, JsonPath.read<Int>(body, "$.items[0].cost"))
        assertEquals(4_900, JsonPath.read<Int>(body, "$.items[0].gain"))
        assertEquals(2_882, JsonPath.read<Int>(body, "$.items[0].marginBp"))
        assertEquals(2, JsonPath.read<Int>(body, "$.items[0].products"))
        assertEquals("AB", JsonPath.read<String>(body, "$.items[2].klass.code"))
        assertEquals(null, JsonPath.read<String?>(body, "$.items[3].klass"))
        assertEquals(17_000 + 2_000 + 1_000 + 1_000, JsonPath.read<Int>(body, "$.totals.netSales"))
        // The second branch alone: its 3 waters.
        val branch2 = reader(c).get(families, "from" to "$from", "to" to "${today()}", "branchId" to "${c.branch2}")
        val only =
            branch2
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertEquals(3_000, JsonPath.read<Int>(only, "$.totals.netSales"))
        assertEquals("0102", JsonPath.read<String>(only, "$.branch.code"))
    }

    @Test
    fun `TC-REP-020-09 the credit notes of the range are netted from sales and cost`() {
        val c = company()
        val klass = c.node("AB", "Abarrotes")
        val drinks = c.node("BEB", "Bebidas", klass)
        val water = c.good(drinks, 1120, 700)
        val sale = c.sell(today(), water to 10)
        c.returnGoods(sale, 2000)
        val from = today().withDayOfMonth(1)
        val body =
            reader(c)
                .get(families, "from" to "$from", "to" to "${today()}")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        // 10 waters at a net 1 000 and cost 700, less 2 returned: net 8 000, cost 5 600, gain 2 400.
        assertEquals(8_000, JsonPath.read<Int>(body, "$.totals.netSales"))
        assertEquals(5_600, JsonPath.read<Int>(body, "$.totals.cost"))
        assertEquals(2_400, JsonPath.read<Int>(body, "$.totals.gain"))
    }

    @Test
    fun `TC-REP-020-10 a note whose sale is out of the range shows negative and the branch filter follows the note`() {
        val c = company()
        val klass = c.node("AB", "Abarrotes")
        val drinks = c.node("BEB", "Bebidas", klass)
        val water = c.good(drinks, 1120, 700)
        val sale = c.sell(today().minusDays(2), water to 10)
        c.returnGoods(sale, 2000)
        val range = arrayOf("from" to "${today()}", "to" to "${today()}")
        val body =
            reader(c)
                .get(families, *range)
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        // Only the note falls in the range: 2 waters back, net -2 000, cost -1 400.
        assertEquals(-2_000, JsonPath.read<Int>(body, "$.totals.netSales"))
        assertEquals(-1_400, JsonPath.read<Int>(body, "$.totals.cost"))
        val other =
            reader(
                c,
            ).get(families, *range, "branchId" to "${c.branch2}").andExpect(status().isOk).andReturn().response.contentAsString
        assertEquals(0, JsonPath.read<Int>(other, "$.totals.netSales"))
        val here =
            reader(
                c,
            ).get(families, *range, "branchId" to "${c.branch}").andExpect(status().isOk).andReturn().response.contentAsString
        assertEquals(-2_000, JsonPath.read<Int>(here, "$.totals.netSales"))
        reader(c).get(abc, "groupBy" to "ITEM", *range).andExpect(status().isOk)
        reader(c).get(abc, "groupBy" to "FAMILY", *range).andExpect(status().isOk)
        reader(c).getWith(families, mapOf("Accept" to "text/csv"), *range).andExpect(status().isOk)
    }

    @Test
    fun `TC-REP-020-02 faults`() {
        val c = company()
        val t = today()
        c.client("report.read").get(families, "from" to "$t", "to" to "$t").expectError(403, "AUTH_FORBIDDEN")
        val r = reader(c)
        r.get(families, "from" to "$t").expectError(400, "QUERY_PARAM_INVALID")
        r.get(families, "from" to "$t", "to" to "${t.minusDays(1)}").expectError(400, "QUERY_PARAM_INVALID")
        r.get(families, "from" to "2026-01-01", "to" to "2027-01-02").expectError(400, "QUERY_PARAM_INVALID")
        r.get(families, "from" to "$t", "to" to "${t.plusDays(1)}").expectError(400, "QUERY_PARAM_INVALID")
        r.get(families, "from" to "$t", "to" to "$t", "branchId" to "x").expectError(400, "QUERY_PARAM_INVALID")
        r.get(families, "from" to "$t", "to" to "$t", "branchId" to "${company().branch}").expectError(400, "QUERY_PARAM_INVALID")
        r.get(families, "from" to "$t", "to" to "$t", "sort" to "gain").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-REP-020-03 the CSV`() {
        val c = company()
        val p = c.good(null, 1120, 700)
        c.sell(today(), p to 1)
        val csv =
            reader(c)
                .getWith(families, mapOf("Accept" to "text/csv"), "from" to "${today()}", "to" to "${today()}")
                .andExpect(status().isOk)
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("margenes-por-familia")))
                .andReturn()
                .response.contentAsString
        assertTrue(csv.contains("Totales"), csv)
        assertEquals(
            1,
            c
                .query("SELECT count(*) AS n FROM audit_event WHERE action = 'report.export'")
                .single()["n"]
                .toString()
                .toInt(),
        )
    }

    @Test
    fun `TC-REP-021-01 the classes`() {
        val c = company()
        // Gains per unit (net − cost): 70, 20, 6, 4 (of 100 positive), 0, a loss of 5, one sold at no cost. A class goes by the gain
        // before the group: 0 and 70 are under 80 % (A, A), 90 under 95 % (B), 96 not (C).
        val a = c.good(null, 1120 + 784, 1000)
        val b = c.good(null, 1120 + 224, 1000)
        val c1 = c.good(null, 1120 + 67, 1000)
        val c2 = c.good(null, 1120 + 45, 1000)
        val zero = c.good(null, 1120, 1000)
        val loss = c.good(null, 1064, 1000)
        val free = c.good(null, 1120, 0)
        c.sell(today(), a to 1, b to 1, c1 to 1, c2 to 1, zero to 1, loss to 1, free to 1)
        val body =
            reader(c)
                .get(abc, "groupBy" to "ITEM", "from" to "${today()}", "to" to "${today()}")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertEquals(listOf("A", "A", "B", "C", "SIN_COSTO", "SIN_APORTE", "PERDIDA"), JsonPath.read<List<String>>(body, "$.items[*].abc"))
        assertEquals(10_000, JsonPath.read<Int>(body, "$.items[3].cumulativeBp"))
        assertEquals(listOf(a, b, c1, c2).map { it.toString() }, JsonPath.read<List<String>>(body, "$.items[0:4].group.id"))
    }

    @Test
    fun `TC-REP-021-02 the groupings`() {
        val c = company()
        val line = TestDimensions.businessLine(c.tenant, "01")
        val klass = c.node("AB", "Abarrotes", businessLine = line)
        val drinks = c.node("BEB", "Bebidas", klass)
        val water = c.good(drinks, 1120, 700)
        val loose = c.good(null, 1120, 500)
        val supplier = c.supplier()
        c.owner("UPDATE product SET main_supplier_id = '$supplier', version = version + 1 WHERE id = '$water'")
        c.sell(today(), water to 2, loose to 1, c.service to 1)

        fun groups(by: String): List<String?> =
            JsonPath.read(
                c
                    .client("report.read", "stock_cost.read", "supplier.read")
                    .get(
                        abc,
                        "groupBy" to by,
                        "from" to "${today()}",
                        "to" to "${today()}",
                    ).andExpect(status().isOk)
                    .andReturn()
                    .response.contentAsString,
                "$.items[*].group.id",
            )
        assertTrue("$klass" in groups("CLASS"))
        assertTrue("$drinks" in groups("FAMILY"))
        assertTrue("$line" in groups("BUSINESS_LINE"))
        assertTrue("$supplier" in groups("SUPPLIER"))
        assertTrue(null in groups("SUPPLIER"))
        // The main supplier's name is `supplier.read`'s (UC-INV-002 A3): grouping by it without that code is refused (E3).
        reader(c)
            .get(abc, "groupBy" to "SUPPLIER", "from" to "${today()}", "to" to "${today()}")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("supplier.read"))
    }

    @Test
    fun `TC-REP-021-03 faults and the CSV`() {
        val c = company()
        val t = today()
        val r = reader(c)
        r.get(abc, "groupBy" to "MARCA", "from" to "$t", "to" to "$t").expectError(400, "QUERY_PARAM_INVALID")
        r.get(abc, "from" to "$t", "to" to "$t").expectError(400, "QUERY_PARAM_INVALID")
        c.client("report.read").get(abc, "groupBy" to "ITEM", "from" to "$t", "to" to "$t").expectError(403, "AUTH_FORBIDDEN")
        val csv =
            r
                .getWith(abc, mapOf("Accept" to "text/csv"), "groupBy" to "ITEM", "from" to "$t", "to" to "$t")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertTrue(!csv.contains("SIN NOTAS DE CRÉDITO"), csv)
    }
}
