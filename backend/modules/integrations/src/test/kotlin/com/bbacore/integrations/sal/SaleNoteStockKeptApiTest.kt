package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/**
 * BR-SAL-043's terminal outcome (slice 15d, the risk fix): a certifier's rejection, or its cancellation, of a goods-return note after
 * the returned goods were sold again cannot take them out of stock; the note ends `ANULADA` with its returns and its cost entry
 * standing, flagged `stock_kept`, and the worker stops retrying.
 */
class SaleNoteStockKeptApiTest : SaleTestBase() {
    private fun notes(c: SalesCompany): SaleNoteDesk = SaleNoteDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun SalesCompany.refused(
        expect: String,
        vararg sql: String,
    ) {
        val message = ownerError(*sql)
        assertNotNull(message, "refused: ${sql.joinToString("; ")}")
        assertTrue(message!!.contains(expect), "'$expect' in: $message")
    }

    /** A credit sale of goods, a return of 1 000 of its 3 000 authorised while the certifier is down, and the shelf emptied. */
    private fun returnedThenResold(
        c: SalesCompany,
        n: SaleNoteDesk,
    ): Pair<String, String> {
        val sale = c.issued(c.body(listOf(c.line(c.goods, 3000, 5_000)), customer = c.credit))
        mode(SimulatedMode.UNREACHABLE)
        val id = n.requested(n.body(sale, lines = n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION"))
        n.authorized(id)
        assertEquals("PENDIENTE", n.felStatus(id))
        mode(SimulatedMode.SUCCEED)
        val (onHand, _) = c.stockOf()
        c.issued(c.body(listOf(c.line(c.goods, onHand, 5_000)), customer = c.credit))
        assertEquals(0L, c.stockOf().first)
        return sale to id
    }

    @Test
    fun `TC-SAL-038-19 a rejection after the goods were sold again ends the note keeping them`() {
        val c = company()
        val n = notes(c)
        val (sale, id) = returnedThenResold(c, n)
        val owed = c.balance()
        mode(SimulatedMode.REJECT)
        assertEquals(1, runWorkerFor(c))
        // Terminal: cancelled by the system, the DTE rejected, the goods kept, nothing left for the worker or the month.
        assertEquals("ANULADA", n.status(id))
        assertEquals("RECHAZADO", n.felStatus(id))
        assertEquals(true, c.query("SELECT stock_kept FROM sale_note WHERE id = ?::uuid", id).single()["stock_kept"])
        assertEquals("VOIDED", checkNotNull(n.entry(id))["status"])
        assertEquals("POSTED", checkNotNull(n.costEntry(id))["status"])
        assertEquals(listOf("DEVOLUCION_VENTA"), n.movements(id).map { it["kind"] })
        assertEquals(owed + 5_000, c.balance())
        assertEquals(emptyList<Any>(), c.drift())
        assertEquals(0, runWorkerFor(c))
        n.note(id).andExpect(status().isOk).also {
            assertEquals(true, it.read<Boolean>("$.stockKept"))
            assertEquals("RECHAZADO", it.read<String>("$.fel.status"))
        }
        // The returned units still count against the sale line: they cannot come back twice, and the correction is an amount.
        n
            .request(
                n.body(sale, lines = n.goodsLines(1 to 2500L), reasonKind = "DEVOLUCION"),
            ).expectError(422, "SAL_SALE_NOTE_RETURN_ABOVE_SOLD")
        n.requested(n.body(sale, lines = n.goodsLines(1 to 2000L), reasonKind = "DEVOLUCION"))
        // The month is not held by it.
        val period = c.periods.getValue(c.today().year).getValue(c.today().monthValue)
        val waiting =
            signedIn(c.tenant, "period.read", "sale.read")
                .get("/api/v1/periods/$period/checks")
                .read<List<Map<String, Any?>>>("$.items[?(@.code == 'SAL_SALES_FEL_WAITING')]")
                .single()
        assertEquals(0, (waiting["count"] as Number).toInt())
    }

    @Test
    fun `TC-SAL-004-19 a sale with a note that kept its goods is not voided`() {
        val c = company()
        val n = notes(c)
        val (sale, id) = returnedThenResold(c, n)
        mode(SimulatedMode.REJECT)
        runWorkerFor(c)
        assertEquals("ANULADA", n.status(id))
        // The kept goods stand in stock, so the sale cannot be voided: an answer with a code, never a 500.
        c.void(sale).expectError(409, "SAL_HAS_NOTES").also {
            assertEquals(
                listOf(c.query("SELECT number FROM sale_note WHERE id = ?::uuid", id).single()["number"]),
                it.read<List<String>>("$.params.notes"),
            )
        }
        assertEquals("CERTIFICADO", c.query("SELECT fel_status FROM sale WHERE id = ?::uuid", sale).single()["fel_status"])
    }

    @Test
    fun `TC-SAL-041-07 a cancellation asked while the goods could leave and answered after they were sold stands`() {
        val c = company()
        val n = notes(c)
        val sale = c.issued(c.body(listOf(c.line(c.goods, 3000, 5_000)), customer = c.credit))
        val id = n.requested(n.body(sale, lines = n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION"))
        n.authorized(id)
        assertEquals("CERTIFICADO", n.felStatus(id))
        // The certifier is down when the cancellation is asked: it waits, and meanwhile the shelf is emptied.
        mode(SimulatedMode.UNREACHABLE)
        n.void(id).andExpect(status().isOk)
        assertEquals("ANULACION_PENDIENTE", n.felStatus(id))
        mode(SimulatedMode.SUCCEED)
        val (onHand, _) = c.stockOf()
        c.issued(c.body(listOf(c.line(c.goods, onHand, 5_000)), customer = c.credit))
        // The worker asks the stock again before the certifier: the note stands with the code of why, and the DTE is untouched.
        assertEquals(1, runWorkerFor(c))
        assertEquals("AUTORIZADA", n.status(id))
        assertEquals("CERTIFICADO", n.felStatus(id))
        assertEquals(
            "STOCK_SOLD",
            c.query("SELECT fel_cancel_refusal_code FROM sale_note WHERE id = ?::uuid", id).single()["fel_cancel_refusal_code"],
        )
        assertEquals("POSTED", checkNotNull(n.entry(id))["status"])
        assertEquals(emptyList<Any>(), c.drift())
        assertEquals(0, runWorkerFor(c))
    }

    @Test
    fun `TC-SAL-038-20 the database keeps the kept note as it ended`() {
        val c = company()
        val n = notes(c)
        val (_, id) = returnedThenResold(c, n)
        // The flag is for a cancelled note only: the guard allows it on no other change.
        c.refused("is not a change of BR-SAL-002", "UPDATE sale_note SET stock_kept = true, version = version + 1 WHERE id = '$id'")
        mode(SimulatedMode.REJECT)
        runWorkerFor(c)
        assertEquals("ANULADA", n.status(id))
        // Once ended it is not changed: not the flag back.
        c.refused(
            "is not a change of BR-SAL-002",
            "UPDATE sale_note SET stock_kept = false, version = version + 1 WHERE id = '$id'",
        )
        val agree = "SELECT public.sale_note_entry_agrees('${c.tenant}', '$id')"
        val freeNote = "ALTER TABLE sale_note DISABLE TRIGGER sale_note_guard_tg"
        // A cancelled note that did not keep its goods has undone its returns: with the flag off, the standing return is refused.
        c.refused(
            "its returns are undone exactly when it is cancelled",
            freeNote,
            "UPDATE sale_note SET stock_kept = false WHERE id = '$id'",
            agree,
        )
    }
}
