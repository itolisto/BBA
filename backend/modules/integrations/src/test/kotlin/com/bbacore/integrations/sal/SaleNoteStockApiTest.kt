package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** UC-SAL-036, UC-SAL-038, UC-SAL-039, UC-SAL-041: a credit note's returned stock (slice 15d stage 3, BR-SAL-039, BR-SAL-043, BR-INV-001). */
class SaleNoteStockApiTest : SaleTestBase() {
    private fun notes(c: SalesCompany): SaleNoteDesk = SaleNoteDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    /** The sale's entry of [purpose] as (account code, debit, credit) lines. */
    private fun saleLines(
        c: SalesCompany,
        sale: String,
        purpose: String,
    ): List<Triple<Any?, Long, Long>> {
        val entry =
            c
                .query(
                    "SELECT id FROM journal_entry WHERE document_type = 'SALE' AND document_id = ?::uuid AND document_purpose = ? " +
                        "AND reversal_of IS NULL",
                    sale,
                    purpose,
                ).single()["id"]
        return c.entryLines(entry).map { Triple(it["code"], it["debit"].long(), it["credit"].long()) }
    }

    private fun costLines(
        c: SalesCompany,
        n: SaleNoteDesk,
        id: String,
    ): List<Triple<Any?, Long, Long>> =
        c.entryLines(checkNotNull(n.costEntry(id))["id"]).map { Triple(it["code"], it["debit"].long(), it["credit"].long()) }

    @Test
    fun `TC-SAL-038-13 a return puts the goods back at the cost they left at`() {
        val c = company()
        val n = notes(c)
        val (stock0, value0) = c.stockOf()
        val sale = c.issued(c.body(listOf(c.line(c.goods, 3000, 5_000)), customer = c.credit))
        assertEquals((stock0 - 3000) to (value0 - 7_800), c.stockOf())
        val owed = c.balance()
        val id = n.requested(n.body(sale, lines = n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION", reason = "Producto dañado"))
        // The credit is the share of the line the units are (a third of Q150.00), the goods not yet back.
        n.note(id).andExpect(status().isOk).also {
            assertEquals(5_000L, it.read<Number>("$.total").toLong())
            assertEquals(1000L, it.read<Number>("$.lines[0].quantityReturned").toLong())
            assertEquals(5_000L, it.read<Number>("$.lines[0].amount").toLong())
        }
        assertEquals(emptyList<Any>(), n.movements(id))
        assertNull(n.costEntry(id))
        n.authorized(id)
        // The stock is back at the cost the exit took (7 800 for 3 000, so 2 600 for 1 000), dated the day of the authorisation.
        assertEquals((stock0 - 2000) to (value0 - 5_200), c.stockOf())
        val moved = n.movements(id).single()
        assertEquals("DEVOLUCION_VENTA", moved["kind"])
        assertEquals(1000L, moved["quantity_in"].long())
        assertEquals(2_600L, moved["value_in"].long())
        assertEquals(c.today().toString(), moved["movement_date"].toString())
        assertNotNull(moved["source_movement_id"])
        // Two entries: the credit (returns, IVA, the receivable) and the cost (the inventory account debited, the cost account credited).
        assertEquals(3, n.lines(id).size)
        val cost = costLines(c, n, id)
        assertEquals(2, cost.size)
        val own = saleLines(c, sale, "COST")
        assertEquals(Triple(own[1].first, 2_600L, 0L), cost[0])
        assertEquals(Triple(own[0].first, 0L, 2_600L), cost[1])
        assertEquals(2_600L, checkNotNull(n.costEntry(id))["total"].long())
        assertEquals(owed - 5_000, c.balance())
        // A second return of one unit, then the last one: the rest of the line's money, the rest of its units.
        val second = n.requested(n.body(sale, lines = n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION"))
        assertEquals(5_000L, n.note(second).read<Number>("$.total").toLong())
        n.authorized(second)
        val third = n.requested(n.body(sale, lines = n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION"))
        assertEquals(5_000L, n.note(third).read<Number>("$.total").toLong())
        n.authorized(third)
        assertEquals(stock0 to value0, c.stockOf())
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-036-13 the quantity of a return`() {
        val c = company()
        val n = notes(c)
        val sale = c.issued(c.body(listOf(c.line(c.goods, 3000, 5_000), c.line(c.service, 1000, 100_000)), customer = c.credit))
        // E9: no more than the line sold, less what the live notes already take (a pending one counts).
        n
            .request(
                n.body(sale, lines = n.goodsLines(1 to 3001L), reasonKind = "DEVOLUCION"),
            ).expectError(422, "SAL_SALE_NOTE_RETURN_ABOVE_SOLD")
            .also {
                assertEquals(3000L, it.read<Number>("$.params.available").toLong())
            }
        n.requested(n.body(sale, lines = n.goodsLines(1 to 2000L), reasonKind = "DEVOLUCION"))
        n
            .request(
                n.body(sale, lines = n.goodsLines(1 to 1001L), reasonKind = "DEVOLUCION"),
            ).expectError(422, "SAL_SALE_NOTE_RETURN_ABOVE_SOLD")
            .also {
                assertEquals(1000L, it.read<Number>("$.params.available").toLong())
            }
        // A goods line under a return names its quantity; a service or a discount takes no goods back.
        n.request(n.body(sale, lines = n.lines(1 to 1_000L), reasonKind = "DEVOLUCION")).expectError(400, "VALIDATION_FAILED")
        n.request(n.body(sale, lines = n.goodsLines(1 to 1000L), reasonKind = "DESCUENTO")).expectError(400, "VALIDATION_FAILED")
        n.request(n.body(sale, lines = n.goodsLines(2 to 1000L), reasonKind = "DEVOLUCION")).expectError(400, "VALIDATION_FAILED")
        // A goods line under a return takes no amount of its own: the share is the server's (the amount sent is not read).
        n
            .requested(
                n.body(sale, lines = """[{"saleLineNo":1,"quantityReturned":1000,"amount":1}]""", reasonKind = "DEVOLUCION"),
            ).also { assertEquals(5_000L, n.note(it).read<Number>("$.total").toLong()) }
        // A line of neither an amount nor a quantity.
        n.request(n.body(sale, lines = """[{"saleLineNo":1}]""", reasonKind = "DEVOLUCION")).expectError(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-SAL-038-14 each line returns against its own exit and a total annulment takes every unit`() {
        val c = company()
        val n = notes(c)
        val other = c.product("PRODUCTO", 4_000).also { c.opening(it, quantity = 50_000, value = 400_000) }
        val (stock0, value0) = c.stockOf()
        val (otherStock0, otherValue0) = c.stockOf(other)
        // Goods twice and another product between them: the third line is the second exit of its product.
        val sale =
            c.issued(
                c.body(listOf(c.line(c.goods, 1000, 5_000), c.line(other, 2000, 4_000), c.line(c.goods, 2000, 5_000)), customer = c.credit),
            )
        val exits =
            c
                .query(
                    "SELECT id FROM stock_movement WHERE document_id = ?::uuid AND product_id = ?::uuid AND kind = 'VENTA' ORDER BY sequence",
                    sale,
                    c.goods.toString(),
                ).map { it["id"].toString() }
        assertEquals(2, exits.size)
        val line3 = n.requested(n.body(sale, lines = n.goodsLines(3 to 2000L), reasonKind = "DEVOLUCION"))
        n.authorized(line3)
        assertEquals(exits[1], n.movements(line3).single()["source_movement_id"].toString())
        // The annulment takes what is left of each line: line 1 and line 2 whole, the cost entry a pair per line.
        val annulment =
            n.requested(
                n.body(sale, lines = null, reasonKind = "ANULACION", reason = "Factura emitida por error", goods = n.goods()),
            )
        assertEquals(
            listOf(1000L, 2000L),
            n.note(annulment).read<List<Number>>("$.lines[*].quantityReturned").map { it.toLong() },
        )
        n.authorized(annulment)
        assertEquals(stock0 to value0, c.stockOf())
        assertEquals(otherStock0 to otherValue0, c.stockOf(other))
        val returns = n.movements(annulment)
        assertEquals(listOf("DEVOLUCION_VENTA", "DEVOLUCION_VENTA"), returns.map { it["kind"] })
        assertEquals(4, costLines(c, n, annulment).size)
        assertEquals(returns.sumOf { it["value_in"].long() }, checkNotNull(n.costEntry(annulment))["total"].long())
        // Nothing is left to take back.
        n.request(n.body(sale, lines = null, reasonKind = "ANULACION")).expectError(422, "SAL_SALE_NOTE_ABOVE_SALE")
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-041-04 a cancelled note takes its goods out again`() {
        val c = company()
        val n = notes(c)
        val (stock0, value0) = c.stockOf()
        val sale = c.issued(c.body(listOf(c.line(c.goods, 3000, 5_000)), customer = c.credit))
        val afterSale = c.stockOf()
        val id = n.requested(n.body(sale, lines = n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION"))
        n.authorized(id)
        assertEquals((stock0 - 2000) to (value0 - 5_200), c.stockOf())
        n.void(id).andExpect(status().isOk)
        // The goods are out again at the value they came in at, and both entries are reversed.
        assertEquals(afterSale, c.stockOf())
        assertEquals(listOf("DEVOLUCION_VENTA", "ANULACION_DEVOLUCION_VENTA"), n.movements(id).map { it["kind"] })
        assertEquals(2_600L, n.movements(id)[1]["value_out"].long())
        assertEquals("VOIDED", checkNotNull(n.entry(id))["status"])
        assertEquals("VOIDED", checkNotNull(n.costEntry(id))["status"])
        assertEquals(emptyList<Any>(), c.drift())
        // Its quantity is free for a new note.
        n.requested(n.body(sale, lines = n.goodsLines(1 to 3000L), reasonKind = "DEVOLUCION"))
        // With its note cancelled, the sale itself is voided and its goods come back whole.
        c.void(sale, by = n.admin).andExpect(status().isOk)
        assertEquals((stock0 to value0), c.stockOf())
    }

    @Test
    fun `TC-SAL-041-05 goods sold since stay and the cancellation is refused`() {
        val c = company()
        val n = notes(c)
        val sale = c.issued(c.body(listOf(c.line(c.goods, 3000, 5_000)), customer = c.credit))
        val id = n.requested(n.body(sale, lines = n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION"))
        n.authorized(id)
        // The shelf is emptied: no unit of the returned ones is left to go out.
        val (onHand, _) = c.stockOf()
        c.issued(c.body(listOf(c.line(c.goods, onHand, 5_000)), customer = c.credit))
        assertEquals(0L, c.stockOf().first)
        n.void(id).expectError(422, "INV_INSUFFICIENT_STOCK")
        assertEquals("AUTORIZADA", n.status(id))
        assertEquals("CERTIFICADO", n.felStatus(id))
        assertEquals(1, n.movements(id).size)
        assertEquals("POSTED", checkNotNull(n.entry(id))["status"])
        assertEquals("POSTED", checkNotNull(n.costEntry(id))["status"])
    }

    @Test
    fun `TC-SAL-038-16 the certifier's rejection takes the goods out and reverses both entries`() {
        val c = company()
        val n = notes(c)
        val sale = c.issued(c.body(listOf(c.line(c.goods, 3000, 5_000)), customer = c.credit))
        val afterSale = c.stockOf()
        mode(SimulatedMode.REJECT)
        val id = n.requested(n.body(sale, lines = n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION"))
        val answer = n.authorize(id).andExpect(status().isOk)
        assertEquals("ANULADA", answer.read<String>("$.status"))
        assertEquals("RECHAZADO", answer.read<String>("$.fel.status"))
        assertEquals(afterSale, c.stockOf())
        assertEquals(listOf("DEVOLUCION_VENTA", "ANULACION_DEVOLUCION_VENTA"), n.movements(id).map { it["kind"] })
        assertEquals("VOIDED", checkNotNull(n.entry(id))["status"])
        assertEquals("VOIDED", checkNotNull(n.costEntry(id))["status"])
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-038-15 a note on services only moves no stock and has no cost entry`() {
        val c = company()
        val n = notes(c)
        val sale = n.sale(100_000)
        val id = n.requested(n.body(sale))
        n.authorized(id)
        assertEquals(emptyList<Any>(), n.movements(id))
        assertNull(n.costEntry(id))
    }
}
