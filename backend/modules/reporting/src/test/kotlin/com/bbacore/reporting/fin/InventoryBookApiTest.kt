package com.bbacore.reporting.fin

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** UC-INV-007: the inventory book at a cut date (BR-INV-008, BR-INV-009). Products and stock are written as fixtures. */
class InventoryBookApiTest : AbstractApiTest() {
    private val path = "/api/v1/inventory-book"
    private val today get() = LocalDate.now(clock.withZone(ZoneId.of("America/Guatemala")))

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        private val region = TestDimensions.region(tenant, "01")
        val b1 = TestDimensions.branch(tenant, region, "0101")
        val b2 = TestDimensions.branch(tenant, region, "0102")
        val reader = signedIn(tenant, "report.read")

        /** A product with its base tier, written as the owner; its id. */
        fun product(
            code: String,
            name: String = "Producto $code",
        ): UUID {
            val id = UUID.randomUUID()
            TestTenants.asOwner(tenant) { connection ->
                connection.prepareStatement("INSERT INTO product (id, tenant_id, code, name, kind) VALUES (?, ?, ?, ?, 'PRODUCTO')").use {
                    it.setObject(1, id)
                    it.setObject(2, tenant)
                    it.setString(3, code)
                    it.setString(4, name)
                    it.executeUpdate()
                }
                connection
                    .prepareStatement(
                        "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) VALUES (?, ?, 0, 0)",
                    ).use {
                        it.setObject(1, tenant)
                        it.setObject(2, id)
                        it.executeUpdate()
                    }
            }
            return id
        }

        fun opening(
            product: UUID,
            branch: UUID,
            units: Long,
            cost: Long,
            date: LocalDate = LocalDate.of(2026, 1, 2),
        ) {
            TestTenants.asOwner(tenant) { connection ->
                connection
                    .prepareStatement(
                        "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in) " +
                            "VALUES (?, ?, ?, ?, 'APERTURA', ?, ?)",
                    ).use {
                        it.setObject(1, tenant)
                        it.setObject(2, product)
                        it.setObject(3, branch)
                        it.setObject(4, date)
                        it.setLong(5, units * 1000)
                        it.setLong(6, units * cost)
                        it.executeUpdate()
                    }
            }
        }

        /**
         * A completed transfer of [quantity] thousandths, written as the owner the way UC-INV-009 and UC-INV-010 write it: a one-step
         * round submitted and approved by two people, the transfer, its two movements, then COMPLETADO.
         */
        fun transfer(
            product: UUID,
            from: UUID,
            to: UUID,
            quantity: Long,
            date: LocalDate,
        ) {
            val transfer = UUID.randomUUID()
            val round = UUID.randomUUID()
            val number = "TRA-2026-9${(++transfers).toString().padStart(5, '0')}"
            TestTenants.asOwner(tenant) { connection ->
                fun run(
                    sql: String,
                    vararg values: Any?,
                ): Long =
                    connection.prepareStatement(sql).use { statement ->
                        values.forEachIndexed { i, v -> statement.setObject(i + 1, v) }
                        val rows = statement.execute()
                        if (rows) {
                            statement.resultSet.use {
                                it.next()
                                it.getLong(1)
                            }
                        } else {
                            0L
                        }
                    }
                run(
                    "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                        "VALUES (?, ?, 'STOCK_TRANSFER', ?, 1, now())",
                    round,
                    tenant,
                    transfer,
                )
                run(
                    "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES (?, ?, 'SUBMIT', ?, now())",
                    tenant,
                    round,
                    UUID.randomUUID(),
                )
                run(
                    "INSERT INTO stock_transfer (id, tenant_id, number, requested_on, origin_branch_id, destination_branch_id, " +
                        "line_count, current_round_id) VALUES (?, ?, ?, ?, ?, ?, 1, ?)",
                    transfer,
                    tenant,
                    number,
                    date,
                    from,
                    to,
                    round,
                )
                run(
                    "INSERT INTO stock_transfer_line (tenant_id, transfer_id, line_no, product_id, quantity) VALUES (?, ?, 1, ?, ?)",
                    tenant,
                    transfer,
                    product,
                    quantity,
                )
                run(
                    "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES (?, ?, 'APPROVE', ?, now())",
                    tenant,
                    round,
                    UUID.randomUUID(),
                )
                val value =
                    run(
                        "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_out, document_type, " +
                            "document_id, document_number) VALUES (?, ?, ?, ?, 'TRASPASO_SALIDA', ?, 'STOCK_TRANSFER', ?, ?) " +
                            "RETURNING value_out",
                        tenant,
                        product,
                        from,
                        date,
                        quantity,
                        transfer,
                        number,
                    )
                run(
                    "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in, " +
                        "document_type, document_id, document_number) " +
                        "VALUES (?, ?, ?, ?, 'TRASPASO_ENTRADA', ?, ?, 'STOCK_TRANSFER', ?, ?)",
                    tenant,
                    product,
                    to,
                    date,
                    quantity,
                    value,
                    transfer,
                    number,
                )
                run(
                    "UPDATE stock_transfer_line SET value = ? WHERE transfer_id = ? AND line_no = 1",
                    value,
                    transfer,
                )
                run(
                    "UPDATE stock_transfer SET status = 'COMPLETADO', value = ?, completed_on = ?, version = version + 1 WHERE id = ?",
                    value,
                    date,
                    transfer,
                )
            }
        }

        private var transfers = 0
    }

    private fun book(
        client: TestClient,
        vararg query: Pair<String, String>,
    ): ResultActions = client.get(path, *query)

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    @Test
    fun `TC-INV-007-02 the cut date returns the balance at that date`() {
        val c = Company()
        val p = c.product("A")
        c.opening(p, c.b1, 10, 100, LocalDate.of(2026, 1, 2))
        c.opening(p, c.b1, 10, 200, LocalDate.of(2026, 2, 2))
        val january = book(c.reader, "date" to "2026-01-31").andExpect(status().isOk)
        assertEquals(10000, january.read<Int>("$.items[0].quantity"))
        assertEquals(100, january.read<Int>("$.items[0].averageCost"))
        val february = book(c.reader, "date" to "2026-02-02").andExpect(status().isOk)
        assertEquals(20000, february.read<Int>("$.items[0].quantity"))
        assertEquals(150, february.read<Int>("$.items[0].averageCost"))
        assertEquals(0, book(c.reader, "date" to "2026-01-01").read<List<Any>>("$.items").size)
    }

    @Test
    fun `TC-INV-007-03 zero rows skipped, filters, totalValue`() {
        val c = Company()
        val a = c.product("A", "Agua")
        val b = c.product("B", "Arroz")
        val empty = c.product("C", "Cero")
        c.opening(a, c.b1, 1, 100)
        c.opening(a, c.b2, 2, 100)
        c.opening(b, c.b1, 3, 100)
        // Its whole stock moved from b1 to b2 by a transfer: b1 is left with neither quantity nor value and is left out.
        c.opening(empty, c.b1, 1, 100)
        c.transfer(empty, c.b1, c.b2, 1000, LocalDate.of(2026, 1, 3))
        val all = book(c.reader, "date" to today.toString()).andExpect(status().isOk)
        assertEquals(listOf("A", "A", "B", "C"), all.read<List<String>>("$.items[*].productCode"))
        assertEquals(
            listOf("0101", "0102", "0101", "0102"),
            all.read<List<String>>("$.items[*].branch.code"),
            "C's emptied b1 is left out",
        )
        assertEquals(700, all.read<Int>("$.totalValue"))
        assertEquals(listOf("0101", "0102"), all.read<List<String>>("$.branches[*].code"), "the branches that have held stock")
        assertEquals(4, all.read<Int>("$.page.total"))
        val branch = book(c.reader, "date" to today.toString(), "branchId" to c.b2.toString())
        assertEquals(2, branch.read<Int>("$.page.total"))
        assertEquals(300, branch.read<Int>("$.totalValue"))
        assertEquals(listOf("B"), book(c.reader, "date" to today.toString(), "q" to "árroz").read<List<String>>("$.items[*].productCode"))
        val paged = book(c.reader, "date" to today.toString(), "size" to "2", "page" to "2")
        assertEquals(listOf("B", "C"), paged.read<List<String>>("$.items[*].productCode"))
        book(c.reader, "date" to today.toString(), "sort" to "code").expectError(400, "QUERY_PARAM_INVALID")
        // Another company's stock never shows.
        assertEquals(0, book(Company().reader, "date" to today.toString()).read<List<Any>>("$.items").size)
    }

    @Test
    fun `TC-INV-007-04 CSV`() {
        val c = Company()
        val p = c.product("AB-001")
        c.opening(p, c.b1, 12, 240)
        val csv =
            c.reader
                .getWith(path, mapOf("Accept" to "text/csv"), "date" to today.toString())
                .andExpect(status().isOk)
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"libro-de-inventarios-$today.csv\""))
                .andReturn()
                .response
                .getContentAsString(Charsets.UTF_8)
        assertTrue(csv.contains("\"AB-001\""), csv)
        assertTrue(csv.contains("12.000,2.40,28.80"), csv)
        assertTrue(csv.contains("\"Valor total\",,,28.80"), csv)
        assertEquals(1, auditEvents(c.tenant, "report.export").size)
    }

    @Test
    fun `TC-INV-007-05 date required and not in the future, TC-INV-007-06 no permission`() {
        val c = Company()
        book(c.reader).expectError(400, "QUERY_PARAM_INVALID")
        book(c.reader, "date" to "2026-13-01").expectError(400, "QUERY_PARAM_INVALID")
        book(c.reader, "date" to today.plusDays(1).toString()).expectError(400, "QUERY_PARAM_INVALID")
        val refused = book(signedIn(c.tenant, "stock.read"), "date" to today.toString()).expectError(403, "AUTH_FORBIDDEN")
        assertEquals("report.read", JsonPath.read<String>(refused.body(), "$.params.permission"))
    }
}
