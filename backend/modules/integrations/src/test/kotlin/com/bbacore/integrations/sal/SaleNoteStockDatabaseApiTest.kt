package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * UC-SAL-036, UC-SAL-038 TC-DB (slice 15d stage 3, migrations `inv_sale_note_return` and `sal_sale_note_return`): the database keeps a
 * credit note's returned goods in agreement with the sale's exits, the note's lines, its cost entry and its undo, whoever writes. Each
 * break runs as the owner role in one transaction and asserts the text of the check that refuses it. Where a guard stands in the way
 * of the state to break (a line written once, a frozen note), the test disables that guard for the one transaction and calls the
 * agreement function, the check the deferred triggers run at commit, by name.
 */
class SaleNoteStockDatabaseApiTest : SaleTestBase() {
    private fun notes(c: SalesCompany): SaleNoteDesk = SaleNoteDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun SalesCompany.refused(
        expect: String,
        vararg sql: String,
    ) {
        val message = ownerError(*sql)
        assertNotNull(message, "refused: ${sql.joinToString("; ")}")
        assertTrue(message!!.contains(expect), "'$expect' in: $message")
    }

    /** A goods sale of 3 units to the credit customer, and the id of its one exit. */
    private fun goodsSale(c: SalesCompany): Pair<String, String> {
        val sale = c.issued(c.body(listOf(c.line(c.goods, 3000, 5_000)), customer = c.credit))
        val exit = c.query("SELECT id FROM stock_movement WHERE document_id = ?::uuid AND kind = 'VENTA'", sale).single()["id"].toString()
        return sale to exit
    }

    private fun forged(
        c: SalesCompany,
        kind: String,
        column: String,
        quantity: Long,
        exit: String,
        document: String = UUID.randomUUID().toString(),
        documentType: String = "SALE_NOTE",
        source: String? = null,
    ) = "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, $column, document_type, document_id, " +
        "document_number" + (if (source != null) ", source_movement_id" else "") + ") SELECT '${c.tenant}', product_id, branch_id, " +
        "movement_date, '$kind', $quantity, '$documentType', '$document', 'NCV-X'" + (if (source != null) ", '$source'" else "") +
        " FROM stock_movement WHERE id = '$exit'"

    @Test
    fun `TC-SAL-038-17 a return of sold goods is of its own exit, within it, and an undo mirrors its return`() {
        val c = company()
        val n = notes(c)
        val (sale, exit) = goodsSale(c)
        val id = n.requested(n.body(sale, lines = n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION"))
        n.authorized(id)
        val back = n.movements(id).single()
        val returned = c.query("SELECT id FROM stock_movement WHERE document_id = ?::uuid AND kind = 'DEVOLUCION_VENTA'", id).single()["id"]
        // It names a VENTA of its product and branch: none, or another kind of movement.
        c.refused(
            "a DEVOLUCION_VENTA names a VENTA of the same product and branch",
            forged(c, "DEVOLUCION_VENTA", "quantity_in", 100, exit, source = returned.toString()),
        )
        assertNotNull(back["source_movement_id"])
        // It stays within the exit, less the returns standing (1 000 of 3 000 are back).
        c.refused(
            "the returns of a VENTA stay within its quantity",
            forged(c, "DEVOLUCION_VENTA", "quantity_in", 2001, exit, source = exit),
        )
        // The exit of a voided sale is not returned.
        val (voidedSale, voidedExit) = goodsSale(c)
        c.void(voidedSale, by = n.admin).andExpect(
            org.springframework.test.web.servlet.result.MockMvcResultMatchers
                .status()
                .isOk,
        )
        c.refused(
            "a VENTA of a voided sale is not returned",
            forged(c, "DEVOLUCION_VENTA", "quantity_in", 100, voidedExit, source = voidedExit),
        )
        // An undo gives back its return's quantity.
        c.refused(
            "an ANULACION_DEVOLUCION_VENTA mirrors a DEVOLUCION_VENTA of its sale note",
            forged(c, "ANULACION_DEVOLUCION_VENTA", "quantity_out", 500, exit, document = id, source = returned.toString()),
        )
        // A sale whose goods a note returned is not annulled whole while the return stands.
        c.refused(
            "a sale whose goods a credit note returned is not undone while the return stands",
            forged(c, "ANULACION_VENTA", "quantity_in", 3000, exit, document = sale, documentType = "SALE"),
        )
        // Only the kinds of a return name a source: any other kind with one is refused by the table's check.
        c.refused(
            "stock_movement_source_ck",
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_in, value_in, " +
                "source_movement_id) SELECT '${c.tenant}', product_id, branch_id, movement_date, 'APERTURA', 100, 100, '$exit' " +
                "FROM stock_movement WHERE id = '$exit'",
        )
        // An undo takes the goods out at the return's value: the stock must still hold it.
        c.refused(
            "which taking back the return of",
            "ALTER TABLE stock_movement DISABLE TRIGGER stock_movement_append_only_tg",
            "UPDATE stock_movement SET balance_value = 100 WHERE id = (SELECT m.id FROM stock_movement m JOIN stock_movement x " +
                "ON x.product_id = m.product_id AND x.branch_id = m.branch_id WHERE x.id = '$exit' ORDER BY m.sequence DESC LIMIT 1)",
            forged(c, "ANULACION_DEVOLUCION_VENTA", "quantity_out", 1000, exit, document = id, source = returned.toString()),
        )
        // One undo per return, whoever writes it: the mirror check lets two through, the unique index refuses the second.
        val undo =
            "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_out, value_out, document_type, " +
                "document_id, document_number, source_movement_id) SELECT '${c.tenant}', product_id, branch_id, movement_date, " +
                "'ANULACION_DEVOLUCION_VENTA', 1000, 2600, 'SALE_NOTE', '$id', 'NCV-X', '$returned' FROM stock_movement WHERE id = '$exit'"
        c.refused(
            "stock_movement_sale_return_undo_uq",
            undo,
            undo,
        )
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-036-14 the lines of a return and the caps across the authorised notes`() {
        val c = company()
        val n = notes(c)
        val (sale, _) = goodsSale(c)
        val pending = n.requested(n.body(sale, lines = n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION"))
        val t = c.tenant
        val freeLines = "ALTER TABLE sale_note_line DISABLE TRIGGER sale_note_line_guard_tg"
        // A goods line under a return takes back some goods.
        c.refused(
            "a goods line takes back some of what it sold",
            freeLines,
            "UPDATE sale_note_line SET quantity_returned = 0 WHERE note_id = '$pending'",
            "SELECT public.sale_note_lines_agree('$t', '$pending')",
        )
        // A line that is not goods, or a note that is not a return, takes back none.
        val services = n.sale(100_000)
        val discount = n.requested(n.body(services))
        c.refused(
            "no other line takes back any",
            freeLines,
            "UPDATE sale_note_line SET quantity_returned = 1000 WHERE note_id = '$discount'",
            "SELECT public.sale_note_lines_agree('$t', '$discount')",
        )
        // Across the authorised notes a goods line takes back at most what it sold.
        val first = n.requested(n.body(sale, lines = n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION"))
        n.authorized(first)
        c.refused(
            "a goods line takes back at most what it sold across its authorised credit notes",
            freeLines,
            "UPDATE sale_note_line SET quantity_returned = 3001 WHERE note_id = '$first'",
            "SELECT public.sale_note_caps('$t', '$sale')",
        )
        // A total annulment takes back every unit of every goods line.
        val (whole, _) = goodsSale(c)
        val annulment =
            n.requested(
                n.body(whole, lines = null, reasonKind = "ANULACION", reason = "Factura emitida por error", goods = n.goods()),
            )
        n.authorized(annulment)
        c.refused(
            "a total annulment takes back every unit of every goods line",
            freeLines,
            "UPDATE sale_note_line SET quantity_returned = 2999 WHERE note_id = '$annulment'",
            "SELECT public.sale_note_caps('$t', '$whole')",
        )
    }

    @Test
    fun `TC-SAL-038-18 the returns agree with the note's lines, its undo and its cost entry`() {
        val c = company()
        val n = notes(c)
        val (sale, _) = goodsSale(c)
        val id = n.requested(n.body(sale, lines = n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION"))
        n.authorized(id)
        val t = c.tenant
        val agree = "SELECT public.sale_note_entry_agrees('$t', '$id')"
        val freeNote = "ALTER TABLE sale_note DISABLE TRIGGER sale_note_guard_tg"
        val freeLines = "ALTER TABLE sale_note_line DISABLE TRIGGER sale_note_line_guard_tg"
        val returned = c.query("SELECT id FROM stock_movement WHERE document_id = ?::uuid AND kind = 'DEVOLUCION_VENTA'", id).single()["id"]
        // The movements are the lines' quantities, on the day the note was authorised.
        c.refused(
            "its returns of stock are its lines' quantities",
            freeLines,
            "UPDATE sale_note_line SET quantity_returned = 500 WHERE note_id = '$id'",
            agree,
        )
        c.refused(
            "its returns of stock are its lines' quantities",
            freeNote,
            "UPDATE sale_note SET authorised_at = authorised_at + interval '3 days' WHERE id = '$id'",
            agree,
        )
        // The returns are undone exactly when the note is cancelled: an undo of an authorised note is refused at commit.
        c.refused(
            "its returns are undone exactly when it is cancelled",
            forged(
                c,
                "ANULACION_DEVOLUCION_VENTA",
                "quantity_out",
                1000,
                returned.toString(),
                document = id,
                source = returned.toString(),
            ),
        )
        // The cost entry is the note's own, and its lines are the sale's accounts for the line, at the value the stock took.
        c.refused("its cost entry must be its own", freeNote, "UPDATE sale_note SET cost_entry_id = NULL WHERE id = '$id'", agree)
        c.refused(
            "its cost entry debits each returned line's inventory account",
            "ALTER TABLE journal_entry_line DISABLE TRIGGER USER",
            "UPDATE journal_entry_line SET account_id = (SELECT account_id FROM journal_entry_line m WHERE m.entry_id = " +
                "(SELECT entry_id FROM sale_note WHERE id = '$id') AND m.line_no = 1) " +
                "WHERE entry_id = (SELECT cost_entry_id FROM sale_note WHERE id = '$id') AND line_no = 1",
            agree,
        )
        // A return with no value has no cost entry.
        val services = n.sale(100_000)
        val plain = n.requested(n.body(services))
        n.authorized(plain)
        c.refused(
            "returns with no value have no cost entry",
            freeNote,
            "UPDATE sale_note SET cost_entry_id = entry_id WHERE id = '$plain'",
            "SELECT public.sale_note_entry_agrees('$t', '$plain')",
        )
        // A note not authorised has no stock movement.
        val pending = n.requested(n.body(sale, lines = n.goodsLines(1 to 1000L), reasonKind = "DEVOLUCION"))
        val exit = c.query("SELECT id FROM stock_movement WHERE document_id = ?::uuid AND kind = 'VENTA'", sale).single()["id"].toString()
        c.refused(
            "a note not authorised has no entry and no stock movement",
            forged(c, "DEVOLUCION_VENTA", "quantity_in", 100, exit, document = pending, source = exit),
        )
        // A movement of a note that does not exist is refused at commit.
        c.refused(
            "a return of sold goods needs its sale note",
            forged(c, "DEVOLUCION_VENTA", "quantity_in", 100, exit, source = exit),
        )
        assertEquals(emptyList<Any>(), c.drift())
    }
}
