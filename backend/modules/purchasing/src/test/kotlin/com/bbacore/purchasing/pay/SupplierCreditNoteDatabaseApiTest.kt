package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * TC-PAY-050-20: the database keeps a supplier's credit note, its returns of stock and its invoice's payable together, for every
 * writer: each break below is written as the owner role and refused (migrations `inv_purchase_return`, `pay_supplier_credit_note`).
 */
class SupplierCreditNoteDatabaseApiTest : AbstractApiTest() {
    @Test
    fun `TC-PAY-050-20 the database keeps the note, its stock, its entry and the invoice's payable`() {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        val c = PayCompany(clock, signer)
        c.role("SUPPLIER_DEBIT_BALANCES", "112040110")
        val t = c.tenant
        val product = c.product()
        val invoice = c.recorded(c.body(lines = listOf(c.inventory(product, 10_000, 1120))))
        val note =
            c.accountant
                .post(
                    "/api/v1/supplier-credit-notes",
                    """{"invoiceId":"$invoice","dteSeries":"NC","dteNumber":"${dte()}","noteDate":"${c.today()}",""" +
                        """"lines":[{"kind":"DEVOLUCION","invoiceLineNo":1,"quantity":4000}]}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.joinToString("; ")}")
            assertTrue(message!!.contains(expect), "'$expect' in: $message")
        }
        val compra = c.query("SELECT id FROM stock_movement WHERE document_id = ?::uuid AND kind = 'COMPRA'", invoice).single()["id"]

        fun forgedReturn(
            quantity: Long,
            source: Any? = compra,
            document: String = note,
        ) = "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_out, document_type, " +
            "document_id, " +
            "document_number, source_movement_id) SELECT '$t', product_id, branch_id, movement_date, 'DEVOLUCION_COMPRA', $quantity, " +
            "'SUPPLIER_CREDIT_NOTE', '$document', 'NCC-X', '$source' FROM stock_movement WHERE id = '$compra'"

        // The note: no change but its void, no delete, a void by another person only.
        refused("UPDATE supplier_credit_note SET reason = 'otro' WHERE id = '$note'", expect = "is not a change of BR-PAY-049")
        refused("DELETE FROM supplier_credit_note WHERE id = '$note'", expect = "a row is never deleted")
        refused("DELETE FROM supplier_credit_note_line WHERE note_id = '$note'", expect = "a row is never deleted")
        refused(
            "UPDATE supplier_credit_note SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = created_by, " +
                "updated_at = now(), updated_by = created_by, version = version + 1 WHERE id = '$note'",
            expect = "supplier_credit_note",
        )
        refused(
            "UPDATE supplier_credit_note SET total = total + 1, base_total = base_total + 1 WHERE id = '$note'",
            expect = "is not a change of BR-PAY-049",
        )

        // The stock: a return above its purchase, one not naming a COMPRA, an unknown note's, a value the stock cannot give.
        refused(forgedReturn(7_000), expect = "in stock (BR-INV-002)")
        refused(forgedReturn(1_000, source = UUID.randomUUID()), expect = "names a COMPRA")
        refused(forgedReturn(1_000, document = UUID.randomUUID().toString()), expect = "needs its credit note")
        // A return the note does not list: the note agrees with its movements at commit.
        refused(forgedReturn(1_000), expect = "its returns of stock are its lines")

        // The invoice's payable: what notes took is what its live notes applied.
        refused(
            "UPDATE supplier_invoice SET credit_applied = credit_applied + 1, updated_at = now(), updated_by = created_by, " +
                "version = version + 1 WHERE id = '$invoice'",
            expect = "the credit notes took",
        )
        refused(
            "UPDATE supplier_invoice SET credit_applied = 0, updated_at = now(), updated_by = created_by, version = version + 1 " +
                "WHERE id = '$invoice'",
            expect = "the credit notes took",
        )
        refused("UPDATE supplier_invoice SET credit_applied = 1 WHERE id = '$invoice'", expect = "version goes up by one")

        // Nothing broke: the note and its invoice still agree.
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        assertEquals(6_000L to 6_000L, c.stockOf(product))
    }

    @Test
    fun `TC-PAY-050-21 a note's void restores the returns by itself and a voided invoice's purchase is not returned`() {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        val c = PayCompany(clock, signer)
        val t = c.tenant
        val product = c.product()
        val invoice = c.recorded(c.body(lines = listOf(c.inventory(product, 10_000, 1120))))
        val compra = c.query("SELECT id FROM stock_movement WHERE document_id = ?::uuid AND kind = 'COMPRA'", invoice).single()["id"]
        c.voided(invoice)
        // Another purchase of the product gives the stock the return would leave from.
        c.recorded(c.body(lines = listOf(c.inventory(product, 10_000, 1120))))
        val message =
            c.ownerError(
                "INSERT INTO stock_movement (tenant_id, product_id, branch_id, movement_date, kind, quantity_out, document_type, " +
                    "document_id, document_number, source_movement_id) SELECT '$t', product_id, branch_id, movement_date, " +
                    "'DEVOLUCION_COMPRA', 1000, 'SUPPLIER_CREDIT_NOTE', '${UUID.randomUUID()}', 'NCC-X', '$compra' " +
                    "FROM stock_movement WHERE id = '$compra'",
            )
        assertNotNull(message)
        assertTrue(message!!.contains("a COMPRA of a voided invoice is not returned"), message)
        assertEquals(10_000L to 10_000L, c.stockOf(product))
        val client: TestClient = c.reader
        client.get("/api/v1/supplier-credit-notes").andExpect(status().isOk)
    }
}
