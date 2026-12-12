package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * Slice 14d-1: a supplier's credit note with returns per line, and the debit note (UC-PAY-050..053, UC-PAY-003 as revised, UC-PAY-004
 * E19; BR-PAY-049, BR-PAY-050, BR-INV-001 as refined, BR-APR-007; the migrations `inv_purchase_return` and `pay_supplier_credit_note`).
 */
class SupplierCreditNoteApiTest : AbstractApiTest() {
    private inner class Desk {
        private val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        val d = PaymentDesk(PayCompany(clock, signer), signer)
        val c: PayCompany get() = d.c

        /** Records and posts credit notes (the invoice's accountant). */
        val recorder: TestClient get() = c.accountant

        /** Another person who voids notes and invoices. */
        val voider: TestClient get() = c.finance
        val product: UUID by lazy { c.product() }

        init {
            c.role("SUPPLIER_DEBIT_BALANCES", DEBIT_ACCOUNT)
        }

        /** An invoice of [quantity] thousandths of the product at [unitPrice] cents a unit, with IVA credit unless [vat] is false. */
        fun invoice(
            quantity: Long = 10_000,
            unitPrice: Long = 1120,
            vat: Boolean = true,
        ): String = c.recorded(c.body(lines = listOf(c.inventory(product, quantity, unitPrice)), vatCredit = vat))

        fun note(
            invoice: String,
            lines: List<String>,
            series: String = "NC",
            number: String = dte(),
        ): String =
            """{"invoiceId":"$invoice","dteSeries":"$series","dteNumber":"$number","noteDate":"${c.today()}",""" +
                """"reason":"Mercadería devuelta","lines":[${lines.joinToString(",")}]}"""

        fun returned(
            line: Int,
            quantity: Long,
        ) = """{"kind":"DEVOLUCION","invoiceLineNo":$line,"quantity":$quantity}"""

        fun lowered(
            line: Int,
            amount: Long,
        ) = """{"kind":"IMPORTE","invoiceLineNo":$line,"amount":$amount,"description":"Descuento posterior"}"""

        fun record(
            body: String,
            by: TestClient = recorder,
        ): ResultActions = by.post(NOTES, body, key())

        fun recorded(
            body: String,
            by: TestClient = recorder,
        ): String = record(body, by).andExpect(status().isCreated).read("$.id")

        fun get(id: String): ResultActions = c.reader.get("$NOTES/$id").andExpect(status().isOk)

        fun void(
            id: String,
            by: TestClient = voider,
            version: Long = get(id).read<Number>("$.version").toLong(),
        ): ResultActions = by.post("$NOTES/$id/void", """{"reason":"Nota equivocada"}""", ifMatch(version))

        fun payable(invoice: String): Long =
            c.reader
                .get("$INVOICES/$invoice")
                .read<Number>("$.payable")
                .toLong()

        fun lines(id: String): List<List<Any?>> =
            c
                .entryLines(c.query("SELECT entry_id FROM supplier_credit_note WHERE id = ?::uuid", id).single()["entry_id"])
                .map { listOf(it["code"], it["debit"].toLong(), it["credit"].toLong()) }

        private fun Any?.toLong(): Long = (this as Number).toLong()
    }

    @Test
    fun `TC-PAY-050-01 a partial return posts the entry, lowers the stock at its cost and the invoice's payable`() {
        val a = Desk()
        val c = a.c
        val invoice = a.invoice()
        assertEquals(11_200L, a.payable(invoice))
        assertEquals(10_000L to 10_000L, c.stockOf(a.product))

        val recorded = a.record(a.note(invoice, listOf(a.returned(1, 4_000)))).andExpect(status().isCreated)
        val id = recorded.read<String>("$.id")
        assertTrue(recorded.read<String>("$.number").matches(Regex("^NCC-${c.today().year}-\\d{6}$")))
        assertEquals("CONTABILIZADA", recorded.read<String>("$.status"))
        assertEquals(4_000L, recorded.read<Number>("$.baseTotal").toLong())
        assertEquals(480L, recorded.read<Number>("$.vatTotal").toLong())
        assertEquals(4_480L, recorded.read<Number>("$.total").toLong())
        assertEquals(4_480L, recorded.read<Number>("$.appliedToInvoice").toLong())
        assertEquals(0L, recorded.read<Number>("$.debitAmount").toLong())
        assertEquals(
            listOf(listOf(Codes.SUPPLIERS, 4_480L, 0L), listOf(Codes.INVENTORY, 0L, 4_000L), listOf(Codes.VAT_CREDIT, 0L, 480L)),
            a.lines(id),
        )
        assertEquals(6_000L to 6_000L, c.stockOf(a.product), "the return left at the cost of its purchase")
        assertEquals(6_720L, a.payable(invoice))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift(), "the supplier's stored balance agrees with the invoices and notes")
        val movement = c.query("SELECT kind, quantity_out, value_out FROM stock_movement WHERE document_id = ?::uuid", id).single()
        assertEquals(listOf("DEVOLUCION_COMPRA", 4_000L, 4_000L), movement.values.toList())
    }

    @Test
    fun `TC-PAY-050-02 returning all of a line leaves nothing in the stock and the invoice payable at zero`() {
        val a = Desk()
        val c = a.c
        val invoice = a.invoice()
        a.recorded(a.note(invoice, listOf(a.returned(1, 4_000))))
        val second = a.record(a.note(invoice, listOf(a.returned(1, 6_000)))).andExpect(status().isCreated)
        assertEquals(6_000L, second.read<Number>("$.baseTotal").toLong())
        assertEquals(720L, second.read<Number>("$.vatTotal").toLong(), "the rest of the line's IVA on its last return")
        assertEquals(0L to 0L, c.stockOf(a.product))
        assertEquals(0L, a.payable(invoice))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        val above = a.record(a.note(invoice, listOf(a.returned(1, 1_000)))).andExpect(status().isUnprocessableEntity)
        assertEquals("PAY_RETURN_ABOVE_LINE", above.read<String>("$.code"))
    }

    @Test
    fun `TC-PAY-050-03 a return above the line, a wrong line kind and a line that is not the invoice's are refused`() {
        val a = Desk()
        val invoice = a.invoice()
        val above = a.record(a.note(invoice, listOf(a.returned(1, 10_001)))).andExpect(status().isUnprocessableEntity)
        assertEquals("PAY_RETURN_ABOVE_LINE", above.read<String>("$.code"))
        assertEquals(10_000, above.read<Number>("$.params.available").toInt())
        a.record(a.note(invoice, listOf(a.lowered(1, 100)))).andExpect(status().isBadRequest)
        a.record(a.note(invoice, listOf(a.returned(2, 1_000)))).andExpect(status().isBadRequest)
        val body = a.note(invoice, listOf("""{"kind":"DEVOLUCION","invoiceLineNo":1,"quantity":1000,"amount":5}"""))
        a.record(body).andExpect(status().isBadRequest)
    }

    @Test
    fun `TC-PAY-050-04 the invoice paid in full leaves the whole note as the supplier's debit balance`() {
        val a = Desk()
        val c = a.c
        val invoice = a.invoice()
        a.d.posted(a.d.body(listOf(invoice to 11_200L)))
        val recorded = a.record(a.note(invoice, listOf(a.returned(1, 4_000)))).andExpect(status().isCreated)
        val id = recorded.read<String>("$.id")
        assertEquals(0L, recorded.read<Number>("$.appliedToInvoice").toLong())
        assertEquals(4_480L, recorded.read<Number>("$.debitAmount").toLong())
        assertEquals(
            listOf(listOf(DEBIT_ACCOUNT, 4_480L, 0L), listOf(Codes.INVENTORY, 0L, 4_000L), listOf(Codes.VAT_CREDIT, 0L, 480L)),
            a.lines(id),
        )
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        assertEquals(11_200L, a.payable(invoice), "nothing was left to lower: the note is all debit balance")
    }

    @Test
    fun `TC-PAY-050-05 an amount lowered on an expense line credits that line's account and its IVA`() {
        val a = Desk()
        val c = a.c
        val invoice = c.recorded(c.body(lines = listOf(c.expense(112_000))))
        val recorded = a.record(a.note(invoice, listOf(a.lowered(1, 11_200)))).andExpect(status().isCreated)
        val id = recorded.read<String>("$.id")
        assertEquals(10_000L, recorded.read<Number>("$.baseTotal").toLong())
        assertEquals(1_200L, recorded.read<Number>("$.vatTotal").toLong())
        assertEquals(
            listOf(listOf(Codes.SUPPLIERS, 11_200L, 0L), listOf(Codes.EXPENSE, 0L, 10_000L), listOf(Codes.VAT_CREDIT, 0L, 1_200L)),
            a.lines(id),
        )
        assertEquals(100_800L, a.payable(invoice))
        val above = a.record(a.note(invoice, listOf(a.lowered(1, 101_000)))).andExpect(status().isUnprocessableEntity)
        assertEquals("PAY_RETURN_ABOVE_LINE", above.read<String>("$.code"))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-PAY-050-06 returns of one line at three times share its cost to the cent and the last takes the rest`() {
        val a = Desk()
        val c = a.c
        // 300 thousandths at 333 cents a unit: 99.9, so a line of 100 cents without IVA; each third is 33.3 cents.
        val invoice = a.invoice(quantity = 300, unitPrice = 333, vat = false)
        val values =
            (1..3).map {
                a
                    .record(a.note(invoice, listOf(a.returned(1, 100))))
                    .andExpect(status().isCreated)
                    .read<Number>("$.baseTotal")
                    .toLong()
            }
        assertEquals(listOf(33L, 33L, 34L), values)
        assertEquals(0L to 0L, c.stockOf(a.product))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-PAY-050-07 the note needs a posted invoice, a date between its invoice's and today, and its own DTE once`() {
        val a = Desk()
        val c = a.c
        val invoice = a.invoice()
        val number = dte()
        a.recorded(a.note(invoice, listOf(a.returned(1, 1_000)), number = number))
        val duplicate = a.record(a.note(invoice, listOf(a.returned(1, 1_000)), number = number)).andExpect(status().isConflict)
        assertEquals("PAY_DUPLICATE_INVOICE", duplicate.read<String>("$.code"))
        val future = a.note(invoice, listOf(a.returned(1, 1_000))).replace(c.today().toString(), c.today().plusDays(2).toString())
        assertTrue(
            a
                .record(future)
                .andExpect(status().isBadRequest)
                .fieldErrors()
                .any { it.first == "noteDate" },
        )
        val missing = a.note(UUID.randomUUID().toString(), listOf(a.returned(1, 1_000)))
        assertTrue(
            a
                .record(missing)
                .andExpect(status().isBadRequest)
                .fieldErrors()
                .any { it.first == "invoiceId" },
        )
        val other = a.invoice()
        c.voided(other)
        val voided = a.record(a.note(other, listOf(a.returned(1, 1_000)))).andExpect(status().isUnprocessableEntity)
        assertEquals("PAY_CITED_INVOICE_INVALID", voided.read<String>("$.code"))
        assertEquals("STATUS", voided.read<String>("$.params.reason"))
    }

    @Test
    fun `TC-PAY-053-01 a note is voided by another person, gives back the stock and the payable, once`() {
        val a = Desk()
        val c = a.c
        val invoice = a.invoice()
        val id = a.recorded(a.note(invoice, listOf(a.returned(1, 4_000))))
        assertEquals(6_000L to 6_000L, c.stockOf(a.product))
        val both = a.d.person(INV_READ, INV_POST, INV_VOID)
        val mine = a.recorded(a.note(invoice, listOf(a.returned(1, 1_000))), by = both)
        val own = a.void(mine, by = both).andExpect(status().isUnprocessableEntity)
        assertEquals("JRN_VOID_BY_AUTHOR", own.read<String>("$.code"))
        a.void(mine).andExpect(status().isOk)
        val voided = a.void(id).andExpect(status().isOk)
        assertEquals("ANULADA", voided.read<String>("$.status"))
        assertEquals("VOIDED", voided.read<String>("$.entry.status"))
        assertEquals(10_000L to 10_000L, c.stockOf(a.product), "the stock is back at the value it left at")
        assertEquals(11_200L, a.payable(invoice))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        val again = a.void(id, version = 2).andExpect(status().isConflict)
        assertEquals("PAY_CREDIT_NOTE_STATUS_INVALID", again.read<String>("$.code"))
        // The returned stock can be returned again after the void.
        a.recorded(a.note(invoice, listOf(a.returned(1, 10_000))))
        assertEquals(0L to 0L, c.stockOf(a.product))
    }

    @Test
    fun `TC-PAY-004-19 an invoice with a live credit note is not voided until the note is`() {
        val a = Desk()
        val c = a.c
        val invoice = a.invoice()
        val id = a.recorded(a.note(invoice, listOf(a.returned(1, 4_000))))
        val refused = c.void(invoice).andExpect(status().isConflict)
        assertEquals("PAY_CREDIT_NOTE_IN_USE", refused.read<String>("$.code"))
        a.void(id).andExpect(status().isOk)
        c.voided(invoice)
        assertEquals(0L to 0L, c.stockOf(a.product))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-PAY-003-27 a debit note cites a posted invoice of the supplier, with expense lines only`() {
        val a = Desk()
        val c = a.c
        val invoice = c.recorded(c.body(lines = listOf(c.expense(112_000))))
        val ok =
            c
                .record(c.body(lines = listOf(c.expense(11_200)), dteType = "NDEB", extra = """"citedInvoiceId":"$invoice""""))
                .andExpect(status().isCreated)
        assertEquals(11_200L, ok.read<Number>("$.total").toLong())
        val missing = c.record(c.body(lines = listOf(c.expense(11_200)), dteType = "NDEB")).andExpect(status().isBadRequest)
        assertTrue(missing.fieldErrors().any { it.first == "citedInvoiceId" })
        val other =
            c
                .record(
                    c.body(lines = listOf(c.expense(11_200)), extra = """"citedInvoiceId":"$invoice""""),
                ).andExpect(status().isBadRequest)
        assertTrue(other.fieldErrors().any { it.first == "citedInvoiceId" })
        val goods =
            c
                .record(c.body(lines = listOf(c.inventory(a.product)), dteType = "NDEB", extra = """"citedInvoiceId":"$invoice""""))
                .andExpect(status().isUnprocessableEntity)
        assertEquals("PAY_CITED_INVOICE_INVALID", goods.read<String>("$.code"))
        assertEquals("LINES", goods.read<String>("$.params.reason"))
        val voidRefused = c.void(invoice).andExpect(status().isConflict)
        assertEquals("PAY_CREDIT_NOTE_IN_USE", voidRefused.read<String>("$.code"))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-PAY-051-01 the list and the page show the notes of a supplier and an invoice`() {
        val a = Desk()
        val c = a.c
        val invoice = a.invoice()
        val id = a.recorded(a.note(invoice, listOf(a.returned(1, 1_000))))
        val list = c.reader.get("$NOTES?invoiceId=$invoice").andExpect(status().isOk)
        assertEquals(listOf(id), list.read<List<String>>("$.items[*].id"))
        assertEquals(listOf(id), c.reader.get("$NOTES?supplierId=${c.supplier}&status=CONTABILIZADA").read<List<String>>("$.items[*].id"))
        assertEquals(emptyList<String>(), c.reader.get("$NOTES?status=ANULADA").read<List<String>>("$.items[*].id"))
        c.reader.get("$NOTES?sort=nothing").andExpect(status().isBadRequest)
        val page = a.get(id)
        assertEquals(1, page.read<List<Any?>>("$.lines").size)
        assertEquals(invoice, page.read<String>("$.invoice.id"))
        c.reader.get("$NOTES/${UUID.randomUUID()}").andExpect(status().isNotFound)
    }

    private companion object {
        const val NOTES = "/api/v1/supplier-credit-notes"
        const val DEBIT_ACCOUNT = "112040110"
    }
}
