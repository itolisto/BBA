package com.bbacore.reporting.fin

import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** UC-INV-007, revision UX-30 (BR-INV-042): the inventory book against the ledger, per inventory account. */
class InventoryBookLedgerApiTest : ReportApiTest() {
    private val path = "/api/v1/inventory-book"
    private val today get() = LocalDate.now(clock.withZone(ZoneId.of("America/Guatemala")))
    private val abarrotes = "113010201"
    private val souvenirs = "113010101"
    private val repuestos = "113020101"
    private val till = "111010101"

    private inner class Company {
        val world = World("report.read", "journal.post", "journal.void", "journal.read")
        val tenant: UUID = world.tenant
        private val region = TestDimensions.region(tenant, "01")
        val branch: UUID = TestDimensions.branch(tenant, region, "0101")
        val other: UUID = TestDimensions.branch(tenant, region, "0102")

        /** A product fixed on [account] (BR-INV-015), written as the owner. */
        fun product(
            code: String,
            account: String?,
            name: String = "Producto $code",
        ): UUID {
            val id = UUID.randomUUID()
            TestTenants.asOwner(tenant) { connection ->
                connection
                    .prepareStatement(
                        "INSERT INTO product (id, tenant_id, code, name, kind, inventory_account_id) VALUES (?, ?, ?, ?, 'PRODUCTO', ?)",
                    ).use {
                        it.setObject(1, id)
                        it.setObject(2, tenant)
                        it.setString(3, code)
                        it.setString(4, name)
                        it.setObject(5, account?.let { code -> world.id(code) })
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

        fun stock(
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

        fun book(vararg query: Pair<String, String>) = world.client.get(path, *query)
    }

    private fun <T> String.jp(path: String): T = JsonPath.read(this, path)

    @Test
    fun `TC-INV-007-07 the comparison with the ledger, per account`() {
        val c = Company()
        val a = c.product("A", abarrotes)
        val s = c.product("S", souvenirs)
        c.product("R", repuestos) // fixed on an account that holds no stock
        c.stock(a, c.branch, 10, 100)
        c.stock(s, c.branch, 5, 100)
        c.world.post("2026-01-02", abarrotes, till, 1_000)
        c.world.post("2026-01-02", souvenirs, till, 500)
        // Value outside the documents: a manual entry of Q100.00 on one inventory account and one of Q7.00 on the empty one.
        c.world.post("2026-02-01", abarrotes, till, 10_000)
        c.world.post("2026-02-01", repuestos, till, 700)
        val body =
            c
                .book("date" to today.toString())
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertEquals(listOf("113010101", "113010201", "113020101"), body.jp<List<String>>("$.ledger.accounts[*].account.code"))
        assertEquals(listOf(500, 1000, 0), body.jp<List<Int>>("$.ledger.accounts[*].bookValue"))
        assertEquals(listOf(500, 11_000, 700), body.jp<List<Int>>("$.ledger.accounts[*].ledgerBalance"))
        assertEquals(listOf(0, -10_000, -700), body.jp<List<Int>>("$.ledger.accounts[*].difference"))
        assertEquals(1_500, body.jp<Int>("$.ledger.total.bookValue"))
        assertEquals(12_200, body.jp<Int>("$.ledger.total.ledgerBalance"))
        assertEquals(-10_700, body.jp<Int>("$.ledger.total.difference"))
        assertFalse(body.jp<Boolean>("$.ledger.balanced"))
        assertEquals(1_500, body.jp<Int>("$.totalValue"))
        // The cut date applies to both sides: before the manual entries the book agrees with the ledger.
        val january =
            c
                .book("date" to "2026-01-31")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertTrue(january.jp<Boolean>("$.ledger.balanced"))
        assertEquals(listOf(0, 0, 0), january.jp<List<Int>>("$.ledger.accounts[*].difference").map { it })
    }

    @Test
    fun `TC-INV-007-08 a filter drops the comparison`() {
        val c = Company()
        val a = c.product("A", abarrotes, "Agua")
        c.stock(a, c.branch, 10, 100)
        c.stock(a, c.other, 2, 100)
        c.world.post("2026-01-02", abarrotes, till, 1_200)
        val all =
            c
                .book("date" to today.toString())
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertTrue(all.jp<Boolean>("$.ledger.balanced"))
        for (query in listOf("branchId" to c.branch.toString(), "q" to "agua")) {
            val filtered =
                c
                    .book("date" to today.toString(), query)
                    .andExpect(status().isOk)
                    .andReturn()
                    .response.contentAsString
            assertNull(filtered.jp<Any?>("$.ledger"), "no comparison under $query")
            assertTrue(filtered.jp<Int>("$.items.length()") > 0)
        }
    }

    @Test
    fun `TC-INV-007-09 a purchase recorded a month later than its invoice`() {
        val c = Company()
        val a = c.product("A", abarrotes)
        // Its entry is dated in May (the invoice's date), its stock in June (the recording's, BR-INV-011).
        c.stock(a, c.branch, 10, 100, LocalDate.of(2026, 6, 2))
        c.world.post("2026-05-20", abarrotes, till, 1_000)
        val may =
            c
                .book("date" to "2026-05-31")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertEquals(0, may.jp<Int>("$.totalValue"))
        assertEquals(-1_000, may.jp<Int>("$.ledger.accounts[0].difference"))
        val june =
            c
                .book("date" to "2026-06-30")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertTrue(june.jp<Boolean>("$.ledger.balanced"))
    }

    @Test
    fun `TC-INV-007-10 the CSV carries the comparison`() {
        val c = Company()
        val a = c.product("A", abarrotes)
        c.stock(a, c.branch, 10, 100)
        c.world.post("2026-01-02", abarrotes, till, 1_000)
        c.world.post("2026-02-01", abarrotes, till, 10_000)
        val csv =
            c.world.client
                .getWith(path, mapOf("Accept" to "text/csv"), "date" to today.toString())
                .andExpect(status().isOk)
                .andReturn()
                .response
                .getContentAsString(Charsets.UTF_8)
        val lines = csv.lines().filter { it.isNotBlank() }
        val total = lines.indexOfFirst { it.contains("\"Valor total\"") }
        assertTrue(total > 0, csv)
        assertTrue(lines[total + 1].contains("\"Según contabilidad\"") && lines[total + 1].endsWith("110.00"), csv)
        assertTrue(lines[total + 2].contains("\"Diferencia\"") && lines[total + 2].endsWith("-100.00"), csv)
        assertTrue(lines[total + 3].contains("\"Según contabilidad (total)\""), csv)
        assertTrue(lines[total + 4].contains("\"Diferencia (total)\"") && lines[total + 4].endsWith("-100.00"), csv)
    }

    @Test
    fun `TC-INV-007-12 stock of a product with no fixed inventory account is reported, and the book is not called balanced`() {
        val c = Company()
        val a = c.product("A", abarrotes)
        val loose = c.product("L", null, "Sin cuenta")
        c.stock(a, c.branch, 10, 100)
        c.stock(loose, c.branch, 3, 200)
        c.world.post("2026-01-02", abarrotes, till, 1_000)
        val body =
            c
                .book("date" to today.toString())
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        // Every listed account agrees, yet Q6.00 of stock is outside the comparison: it says so and does not claim "Cuadra".
        assertEquals(listOf(0), body.jp<List<Int>>("$.ledger.accounts[*].difference"))
        assertEquals(1, body.jp<Int>("$.ledger.excluded.products"))
        assertEquals(600, body.jp<Int>("$.ledger.excluded.value"))
        assertNull(body.jp<Boolean?>("$.ledger.balanced"))
        assertEquals(1_600, body.jp<Int>("$.totalValue"))
        // A difference is still a difference, excluded or not.
        c.world.post("2026-02-01", abarrotes, till, 500)
        assertFalse(
            c
                .book("date" to today.toString())
                .andReturn()
                .response.contentAsString
                .jp<Boolean>("$.ledger.balanced"),
        )
        // Before the product held stock nothing is excluded.
        val early =
            c
                .book("date" to "2026-01-01")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertEquals(0, early.jp<Int>("$.ledger.excluded.products"))
        val csv =
            c.world.client
                .getWith(path, mapOf("Accept" to "text/csv"), "date" to today.toString())
                .andReturn()
                .response
                .getContentAsString(Charsets.UTF_8)
        assertTrue(csv.contains("Fuera de la comparación: 1 productos sin cuenta de inventario"), csv)
    }
}
