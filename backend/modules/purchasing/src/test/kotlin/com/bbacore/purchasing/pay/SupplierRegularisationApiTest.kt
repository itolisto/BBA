package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * Slice 14d-2: a supplier's regularisation notes and their offsets (UC-PAY-054..059, UC-PAY-008 and UC-PAY-009 as revised;
 * BR-PAY-051, BR-PAY-052, BR-APR-007; the migration `pay_supplier_regularisation`).
 */
class SupplierRegularisationApiTest : AbstractApiTest() {
    private inner class Desk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        val d = PaymentDesk(PayCompany(clock, signer), signer)
        val c: PayCompany get() = d.c

        /** CONTADOR: requests notes. */
        val requester: TestClient by lazy { signer(c.tenant, arrayOf(INV_READ, REQUEST)) }

        /** FIN_GER: approves, rejects and voids notes. */
        val approver: TestClient by lazy { signer(c.tenant, arrayOf(INV_READ, APPROVE, VOID)) }

        init {
            c.role("SUPPLIER_DEBIT_BALANCES", DEBIT_ACCOUNT)
        }

        fun body(
            kind: String,
            amount: Long,
            supplier: UUID = c.supplier,
            account: String = Codes.EXPENSE,
            extra: String = "",
        ): String =
            """{"supplierId":"$supplier","kind":"$kind","noteDate":"${c.today()}","branchId":"${c.b1}",""" +
                """"accountId":"${c.account(account)}",$extra"amount":$amount,"reason":"Regularización del saldo"}"""

        fun request(
            body: String,
            by: TestClient = requester,
        ): ResultActions = by.post(NOTES, body, key())

        fun requested(
            kind: String,
            amount: Long,
        ): String = request(body(kind, amount)).andExpect(status().isCreated).read("$.id")

        fun version(id: String): Long =
            c.reader
                .get("$NOTES/$id")
                .read<Number>("$.version")
                .toLong()

        fun approve(
            id: String,
            by: TestClient = approver,
        ): ResultActions = by.post("$NOTES/$id/approve", null, ifMatch(version(id)))

        fun posted(
            kind: String,
            amount: Long,
        ): String = requested(kind, amount).also { approve(it).andExpect(status().isOk) }

        fun void(
            id: String,
            by: TestClient = approver,
        ): ResultActions = by.post("$NOTES/$id/void", """{"reason":"Nota equivocada"}""", ifMatch(version(id)))

        fun get(id: String): ResultActions = c.reader.get("$NOTES/$id").andExpect(status().isOk)

        fun lines(id: String): List<List<Any?>> =
            c
                .entryLines(c.query("SELECT entry_id FROM supplier_regularisation WHERE id = ?::uuid", id).single()["entry_id"])
                .map { listOf(it["code"], (it["debit"] as Number).toLong(), (it["credit"] as Number).toLong()) }

        fun balance(): Long =
            (
                c
                    .query(
                        "SELECT coalesce(sum(balance), 0) AS b FROM supplier_balance WHERE supplier_id = ?",
                        c.supplier,
                    ).single()["b"] as Number
            ).toLong()

        /** A payment body: [lines] are the JSON lines, [offsets] the JSON offsets. */
        fun payment(
            lines: List<String>,
            offsets: List<String> = emptyList(),
        ): String =
            """{"supplierId":"${c.supplier}","bankAccountId":"${c.bank}","method":"CHEQUE","reference":"${reference()}",""" +
                """"paymentDate":"${c.today()}",""" +
                (if (offsets.isEmpty()) "" else """"offsets":[${offsets.joinToString(",")}],""") +
                """"lines":[${lines.joinToString(",")}]}"""

        fun applying(
            invoice: String,
            amount: Long,
        ) = """{"invoiceId":"$invoice","amount":$amount}"""

        fun abono(
            note: String,
            amount: Long,
        ) = """{"kind":"REGULARIZACION","regularisationId":"$note","amount":$amount}"""

        fun offset(
            note: String,
            amount: Long,
        ) = """{"regularisationId":"$note","amount":$amount}"""
    }

    /** BR-APR-008: the list and the page mark the note the session requested, and the server still refuses it (UC-PAY-057). */
    @Test
    fun `TC-PAY-057-04 barred marks the notes the session requested and still refuses them`() {
        val a = Desk()
        val c = a.c
        val both = a.signer(c.tenant, arrayOf(INV_READ, REQUEST, APPROVE))
        val own = a.request(a.body("ABONO", 700), by = both).andExpect(status().isCreated).read<String>("$.id")
        val role = { by: TestClient -> by.get(NOTES).read<List<String?>>("$.items[?(@.id == '$own')].barred.role").singleOrNull() }

        assertEquals("SUBMITTER", role(both))
        assertNull(role(a.approver), "another approver may decide it")
        assertNull(role(a.requester), "no approving code: the permission's reason, not this field's")
        assertEquals("SUBMITTER", both.get("$NOTES/$own").read<String>("$.barred.role"))
        a.approve(own, by = both).refused(422, "APR_SEGREGATION_OF_DUTIES")
        both.post("$NOTES/$own/reject", """{"reason":"Propia"}""", ifMatch(a.version(own))).refused(422, "APR_SEGREGATION_OF_DUTIES")
        a.approve(own).andExpect(status().isOk)
        assertNull(role(both), "a posted note waits for nothing")
    }

    @Test
    fun `TC-PAY-054-01 an ABONO note is requested, approved by another person and posted to the payables`() {
        val a = Desk()
        val c = a.c
        val recorded = a.request(a.body("ABONO", 5_000)).andExpect(status().isCreated)
        val id = recorded.read<String>("$.id")
        assertTrue(recorded.read<String>("$.number").matches(Regex("^REG-${c.today().year}-\\d{6}$")))
        assertEquals("PENDIENTE_APROBACION", recorded.read<String>("$.status"))
        assertEquals(0L, recorded.read<Number>("$.open").toLong(), "nothing to pay until it is approved")
        assertEquals(0L, a.balance(), "a pending note owes nothing")
        // BR-APR-002: the requester cannot approve it, the approver can.
        val both = a.signer(c.tenant, arrayOf(INV_READ, REQUEST, APPROVE))
        val own = a.request(a.body("ABONO", 700), by = both).andExpect(status().isCreated).read<String>("$.id")
        a.approve(own, by = both).refused(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals("PENDIENTE_APROBACION", a.get(own).read<String>("$.status"))
        val approved = a.approve(id).andExpect(status().isOk)
        assertEquals("CONTABILIZADA", approved.read<String>("$.status"))
        assertEquals(5_000L, approved.read<Number>("$.open").toLong())
        assertEquals(Codes.SUPPLIERS, approved.read<String>("$.sideAccount.code"))
        assertEquals(listOf(listOf(Codes.EXPENSE, 5_000L, 0L), listOf(Codes.SUPPLIERS, 0L, 5_000L)), a.lines(id))
        assertEquals(5_000L, a.balance(), "an ABONO note adds to C-004")
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        assertEquals("AJ", c.query("SELECT type FROM journal_entry WHERE document_id = ?::uuid", id).single()["type"])
        // The aging counts it from its date.
        val aging =
            a.d.reader
                .get(PAYABLES, "supplierId" to c.supplier.toString())
                .read<List<Map<String, Any?>>>("$.items")
        assertEquals(5_000L, aging.sumOf { (it["total"] as Number).toLong() })
    }

    @Test
    fun `TC-PAY-054-02 a CARGO note posts a debit balance that no payable carries`() {
        val a = Desk()
        val c = a.c
        val id = a.posted("CARGO", 3_000)
        assertEquals(listOf(listOf(DEBIT_ACCOUNT, 3_000L, 0L), listOf(Codes.EXPENSE, 0L, 3_000L)), a.lines(id))
        assertEquals(DEBIT_ACCOUNT, a.get(id).read<String>("$.sideAccount.code"))
        assertEquals(0L, a.balance(), "a debit balance is outside C-004")
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-PAY-054-03 the request is validated, the account must be one an adjustment may name`() {
        val a = Desk()
        val c = a.c
        a.request("""{"kind":"OTRO","amount":0}""").refused(400, "VALIDATION_FAILED").fieldErrors().also {
            assertTrue(it.any { (field, _) -> field == "kind" })
            assertTrue(it.any { (field, _) -> field == "supplierId" })
            assertTrue(it.any { (field, _) -> field == "amount" })
        }
        a.request(a.body("ABONO", 1_000, account = Codes.BANK)).refused(422, "PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED")
        a.request(a.body("ABONO", 1_000, account = Codes.GROUP)).refused(422, "PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED")
        a.request(a.body("ABONO", 1_000, supplier = UUID.randomUUID())).refused(400, "VALIDATION_FAILED")
        val future =
            a.body("ABONO", 1_000).replace("\"noteDate\":\"${c.today()}\"", "\"noteDate\":\"${c.today().plusDays(1)}\"")
        a
            .request(future)
            .refused(400, "VALIDATION_FAILED")
            .fieldErrors()
            .also { assertEquals(listOf("noteDate" to "OUT_OF_RANGE"), it) }
        assertEquals(0L, c.appCount("SELECT count(*) FROM supplier_regularisation"))
    }

    @Test
    fun `TC-PAY-056-01 a rejected note is final and posts nothing`() {
        val a = Desk()
        val c = a.c
        val id = a.requested("ABONO", 2_000)
        val version = a.version(id)
        a.approver.post("$NOTES/$id/reject", """{"reason":"No procede"}""", ifMatch(version)).andExpect(status().isOk).also {
            assertEquals("RECHAZADA", it.read<String>("$.status"))
        }
        a.approve(id).refused(409, "PAY_REGULARISATION_STATUS_INVALID")
        assertEquals(0L, c.appCount("SELECT count(*) FROM journal_entry WHERE document_id = '$id'::uuid"))
        assertEquals(0L, a.balance())
    }

    @Test
    fun `TC-PAY-059-01 a posted note is voided by another person than its requester and leaves the balance`() {
        val a = Desk()
        val c = a.c
        val id = a.posted("ABONO", 5_000)
        assertEquals(5_000L, a.balance())
        // BR-APR-007: the requester holding the void code is refused too.
        val both = a.signer(c.tenant, arrayOf(INV_READ, REQUEST, VOID))
        val own = a.request(a.body("ABONO", 700), by = both).andExpect(status().isCreated).read<String>("$.id")
        a.approve(own).andExpect(status().isOk)
        a.void(own, by = both).refused(422, "JRN_VOID_BY_AUTHOR")
        val voided = a.void(id).andExpect(status().isOk)
        assertEquals("ANULADA", voided.read<String>("$.status"))
        assertEquals(0L, voided.read<Number>("$.open").toLong())
        assertEquals(
            "VOIDED",
            c
                .query(
                    "SELECT status FROM journal_entry WHERE id = ?",
                    c.query("SELECT entry_id FROM supplier_regularisation WHERE id = ?::uuid", id).single()["entry_id"],
                ).single()["status"],
        )
        assertEquals(700L, a.balance(), "only the other note remains")
        a.void(id).refused(409, "PAY_REGULARISATION_STATUS_INVALID")
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-PAY-008-50 a payment pays an ABONO note by a REGULARIZACION line and holds it until voided`() {
        val a = Desk()
        val c = a.c
        val note = a.posted("ABONO", 4_000)
        val invoice = a.d.invoiceOf(10_000)
        assertEquals(14_000L, a.balance())
        val body = a.payment(listOf(a.applying(invoice, 10_000), a.abono(note, 4_000)))
        val payment = a.d.prepared(body)
        val page = a.d.reader.get("$PAYMENTS/$payment")
        assertEquals(14_000L, page.read<Number>("$.total").toLong())
        assertEquals(14_000L, page.read<Number>("$.bankAmount").toLong())
        assertEquals(listOf("APLICACION", "REGULARIZACION"), page.read<List<String>>("$.lines[*].kind"))
        assertEquals(0L, a.get(note).read<Number>("$.open").toLong(), "a pending payment holds the note")
        // A second payment cannot name it, and it cannot be voided meanwhile.
        val other = a.d.invoiceOf(1_000)
        a.d.prepare(a.payment(listOf(a.applying(other, 1_000), a.abono(note, 1)))).refused(422, "PAY_OFFSET_ABOVE_OPEN")
        a
            .void(
                note,
            ).refused(409, "PAY_NOTE_HELD")
            .also { assertEquals(a.d.paymentRow(payment)["number"], it.read<String>("$.params.payment")) }
        a.d.approved(payment)
        assertEquals(
            listOf(listOf(Codes.SUPPLIERS, 10_000L, 0L), listOf(Codes.SUPPLIERS, 4_000L, 0L), listOf(Codes.BANK, 0L, 14_000L)),
            c
                .entryLines(
                    a.d.entryOf(payment)["id"],
                ).map { listOf(it["code"], (it["debit"] as Number).toLong(), (it["credit"] as Number).toLong()) },
        )
        assertEquals(1_000L, a.balance(), "the invoice and the note are paid, the other invoice is not")
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        a.void(note).refused(409, "PAY_NOTE_HELD")
        a.d.void(payment).andExpect(status().isOk)
        assertEquals(4_000L, a.get(note).read<Number>("$.open").toLong(), "the void frees the note")
        a.void(note).andExpect(status().isOk)
        assertEquals(11_000L, a.balance())
    }

    @Test
    fun `TC-PAY-008-51 a payment offsets a CARGO note, which lowers what the bank pays`() {
        val a = Desk()
        val c = a.c
        val note = a.posted("CARGO", 3_000)
        val invoice = a.d.invoiceOf(10_000)
        val payment = a.d.prepared(a.payment(listOf(a.applying(invoice, 10_000)), listOf(a.offset(note, 2_500))))
        val page = a.d.reader.get("$PAYMENTS/$payment")
        assertEquals(10_000L, page.read<Number>("$.total").toLong())
        assertEquals(7_500L, page.read<Number>("$.bankAmount").toLong())
        assertEquals(listOf("APLICACION", "COMPENSACION"), page.read<List<String>>("$.lines[*].kind"))
        assertEquals("REGULARISATION", page.read<String>("$.lines[1].note.type"))
        assertEquals(500L, a.get(note).read<Number>("$.open").toLong())
        a.d.approved(payment)
        assertEquals(
            listOf(listOf(Codes.SUPPLIERS, 10_000L, 0L), listOf(DEBIT_ACCOUNT, 0L, 2_500L), listOf(Codes.BANK, 0L, 7_500L)),
            c
                .entryLines(
                    a.d.entryOf(payment)["id"],
                ).map { listOf(it["code"], (it["debit"] as Number).toLong(), (it["credit"] as Number).toLong()) },
        )
        assertEquals(0L, a.balance())
        a.void(note).refused(409, "PAY_NOTE_HELD")
        a.d.void(payment).andExpect(status().isOk)
        assertEquals(3_000L, a.get(note).read<Number>("$.open").toLong())
    }

    @Test
    fun `TC-PAY-008-52 an offset needs an invoice line, a note of the supplier of its kind and an open amount`() {
        val a = Desk()
        val c = a.c
        val cargo = a.posted("CARGO", 3_000)
        val abono = a.posted("ABONO", 3_000)
        val invoice = a.d.invoiceOf(10_000)
        // No invoice line: an ABONO application alone, or an offset beside an advance only, is refused.
        a.d.prepare(a.payment(listOf(a.abono(abono, 1_000)))).refused(422, "PAY_OFFSET_REQUIRES_INVOICE")
        a.d
            .prepare(
                a.payment(listOf(a.applying(invoice, 1_000)), listOf(a.offset(cargo, 3_001))),
            ).refused(422, "PAY_OFFSET_ABOVE_OPEN")
            .also {
                assertEquals(3_000, it.read<Number>("$.params.open").toInt())
                assertEquals(3_001, it.read<Number>("$.params.amount").toInt())
            }
        // The wrong kind of note, another supplier's note and an unknown one are field errors.
        a.d.prepare(a.payment(listOf(a.applying(invoice, 1_000)), listOf(a.offset(abono, 100)))).refused(400, "VALIDATION_FAILED").also {
            assertEquals(listOf("offsets[0].regularisationId" to "REFERENCE_NOT_ALLOWED"), it.fieldErrors())
        }
        a.d.prepare(a.payment(listOf(a.applying(invoice, 1_000), a.abono(cargo, 100)))).refused(400, "VALIDATION_FAILED").also {
            assertEquals(listOf("lines[1].regularisationId" to "REFERENCE_NOT_ALLOWED"), it.fieldErrors())
        }
        a.d
            .prepare(
                a.payment(listOf(a.applying(invoice, 1_000)), listOf(a.offset(UUID.randomUUID().toString(), 100))),
            ).refused(400, "VALIDATION_FAILED")
        // The offset cannot bring the bank to nothing.
        a.d
            .prepare(
                a.payment(listOf(a.applying(invoice, 1_000)), listOf(a.offset(cargo, 1_000))),
            ).refused(422, "PAY_BANK_AMOUNT_NOT_POSITIVE")
        // Two payments hold what is open between them.
        a.d.prepared(a.payment(listOf(a.applying(invoice, 5_000)), listOf(a.offset(cargo, 2_000))))
        val second = a.d.invoiceOf(5_000)
        a.d
            .prepare(
                a.payment(listOf(a.applying(second, 5_000)), listOf(a.offset(cargo, 1_001))),
            ).refused(422, "PAY_OFFSET_ABOVE_OPEN")
            .also {
                assertEquals(1_000, it.read<Number>("$.params.open").toInt())
            }
        a.d.prepare(a.payment(listOf(a.applying(second, 5_000)), listOf(a.offset(cargo, 1_000)))).andExpect(status().isCreated)
        assertNull(c.query("SELECT 1 AS x FROM supplier_payment WHERE status = 'CONTABILIZADO'").firstOrNull())
    }

    @Test
    fun `TC-PAY-008-53 a payment offsets a credit note's debit balance and the credit note is held`() {
        val a = Desk()
        val c = a.c
        val product = c.product()
        // An invoice paid whole, then a credit note on it: the whole note is a debit balance (BR-PAY-049).
        val invoice = c.recorded(c.body(lines = listOf(c.inventory(product, 10_000, 1120)), vatCredit = true))
        a.d.posted(a.d.body(listOf(invoice to 11_200)))
        val noteBody =
            """{"invoiceId":"$invoice","dteSeries":"NC","dteNumber":"${dte()}","noteDate":"${c.today()}",""" +
                """"reason":"Mercadería devuelta",""" +
                """"lines":[{"kind":"DEVOLUCION","invoiceLineNo":1,"quantity":4000}]}"""
        val credit = c.accountant.post("/api/v1/supplier-credit-notes", noteBody, key()).andExpect(status().isCreated)
        val creditId = credit.read<String>("$.id")
        assertEquals(4_480L, credit.read<Number>("$.debitAmount").toLong())
        val other = a.d.invoiceOf(10_000)
        val body =
            a.payment(listOf(a.applying(other, 10_000)), listOf("""{"creditNoteId":"$creditId","amount":4_480}""".replace("4_480", "4480")))
        val payment = a.d.prepared(body)
        assertEquals(
            5_520L,
            a.d.reader
                .get("$PAYMENTS/$payment")
                .read<Number>("$.bankAmount")
                .toLong(),
        )
        assertEquals(
            "CREDIT_NOTE",
            a.d.reader
                .get("$PAYMENTS/$payment")
                .read<String>("$.lines[1].note.type"),
        )
        val voidNote = { c.finance.post("/api/v1/supplier-credit-notes/$creditId/void", """{"reason":"Nota equivocada"}""", ifMatch(1)) }
        voidNote().refused(409, "PAY_NOTE_HELD")
        a.d.approved(payment)
        assertEquals(
            listOf(listOf(Codes.SUPPLIERS, 10_000L, 0L), listOf(DEBIT_ACCOUNT, 0L, 4_480L), listOf(Codes.BANK, 0L, 5_520L)),
            c
                .entryLines(
                    a.d.entryOf(payment)["id"],
                ).map { listOf(it["code"], (it["debit"] as Number).toLong(), (it["credit"] as Number).toLong()) },
        )
        // A second payment finds nothing open of that note.
        val third = a.d.invoiceOf(10_000)
        a.d
            .prepare(a.payment(listOf(a.applying(third, 10_000)), listOf("""{"creditNoteId":"$creditId","amount":1}""")))
            .refused(422, "PAY_OFFSET_ABOVE_OPEN")
        a.d.void(payment).andExpect(status().isOk)
        voidNote().andExpect(status().isOk)
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-PAY-030-10 the supplier's statement shows an ABONO note and its void, and closes on C-004`() {
        val a = Desk()
        val c = a.c
        val reader = a.signer(c.tenant, arrayOf(INV_READ, PAY_READ))
        val id = a.posted("ABONO", 6_000)
        val today = c.today().toString()

        fun statement() =
            reader
                .get("/api/v1/suppliers/${c.supplier}/account-statement", "from" to today, "to" to today)
                .andExpect(status().isOk)
        assertEquals(listOf("REGULARISATION"), statement().read<List<String>>("$.movements[*].kind"))
        assertEquals(6_000L, statement().read<Number>("$.closingBalance").toLong())
        assertEquals(listOf(id), statement().read<List<String>>("$.openDocuments[*].id"))
        a.void(id).andExpect(status().isOk)
        assertEquals(listOf("REGULARISATION", "REGULARISATION_VOID"), statement().read<List<String>>("$.movements[*].kind"))
        assertEquals(0L, statement().read<Number>("$.closingBalance").toLong())
    }

    @Test
    fun `TC-PAY-057-01 the list filters by kind, status and what a payment may still name`() {
        val a = Desk()
        val c = a.c
        val abono = a.posted("ABONO", 1_000)
        val cargo = a.posted("CARGO", 2_000)
        val pending = a.requested("ABONO", 3_000)
        val ids = { query: Array<Pair<String, String>> ->
            c.reader
                .get(NOTES, *query)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
                .toSet()
        }
        assertEquals(setOf(abono, cargo, pending), ids(emptyArray()))
        assertEquals(setOf(cargo), ids(arrayOf("kind" to "CARGO")))
        assertEquals(setOf(pending), ids(arrayOf("status" to "PENDIENTE_APROBACION")))
        assertEquals(setOf(abono, cargo), ids(arrayOf("offsettable" to "true")))
        c.reader.get(NOTES, "kind" to "OTRO").andExpect(status().isBadRequest)
        c.reader.get(NOTES, "sort" to "reason").andExpect(status().isBadRequest)
        c.reader.get("$NOTES/${UUID.randomUUID()}").andExpect(status().isNotFound)
    }

    @Test
    fun `TC-PAY-057-02 the default order is the newest date, then the number, and a tie keeps it`() {
        val a = Desk()
        val c = a.c
        val first = a.requested("ABONO", 1_000)
        val second = a.requested("CARGO", 1_000)
        val third = a.requested("ABONO", 1_000)
        assertEquals(
            listOf(third, second, first),
            c.reader
                .get(NOTES)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id"),
        )
        assertEquals(
            listOf(first, second, third),
            c.reader
                .get(NOTES, "sort" to "number")
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id"),
        )
    }

    @Test
    fun `TC-PAY-056-02 the requester cannot reject its own note and another supplier's note is outside the aging`() {
        val a = Desk()
        val c = a.c
        val own = a.requested("ABONO", 1_000)
        val both = a.signer(c.tenant, arrayOf(INV_READ, REQUEST, APPROVE))
        val mine = a.request(a.body("ABONO", 900), by = both).andExpect(status().isCreated).read<String>("$.id")
        both.post("$NOTES/$mine/reject", """{"reason":"Propia"}""", ifMatch(a.version(mine))).refused(422, "APR_SEGREGATION_OF_DUTIES")
        a.approve(own).andExpect(status().isOk)
        val other = c.supplier()
        a
            .request(a.body("ABONO", 7_000, supplier = other))
            .andExpect(status().isCreated)
            .read<String>("$.id")
            .also { a.approve(it) }
        val rows =
            a.d.reader
                .get(PAYABLES, "supplierId" to c.supplier.toString())
                .read<List<Map<String, Any?>>>("$.items")
        assertEquals(1_000L, rows.sumOf { (it["total"] as Number).toLong() }, "only this supplier's note")
        val reader = a.signer(c.tenant, arrayOf(INV_READ, PAY_READ))
        val today = c.today().toString()
        val open =
            reader
                .get("/api/v1/suppliers/${c.supplier}/account-statement", "from" to today, "to" to today)
                .andExpect(status().isOk)
                .read<List<String>>("$.openDocuments[*].id")
        assertEquals(listOf(own), open)
    }

    @Test
    fun `TC-PAY-055-01 a note is approved once and at its version`() {
        val a = Desk()
        val id = a.requested("ABONO", 2_000)
        val stale = a.version(id) + 7
        a.approver.post("$NOTES/$id/approve", null, ifMatch(stale)).andExpect(status().isPreconditionFailed)
        a.approve(id).andExpect(status().isOk)
        a.approve(id).refused(409, "PAY_REGULARISATION_STATUS_INVALID").also {
            assertEquals("CONTABILIZADA", it.read<String>("$.params.status"))
        }
    }

    @Test
    fun `TC-PAY-058-01 the page of a note carries what is open and refuses an unknown id`() {
        val a = Desk()
        val id = a.posted("CARGO", 3_000)
        val page = a.get(id)
        assertEquals(3_000L, page.read<Number>("$.open").toLong())
        assertEquals(0L, page.read<Number>("$.held").toLong())
        assertEquals("CARGO", page.read<String>("$.kind"))
        a.c.reader
            .get("$NOTES/${UUID.randomUUID()}")
            .andExpect(status().isNotFound)
    }

    companion object {
        const val NOTES = "/api/v1/supplier-regularisations"
        const val REQUEST = "supplier_regularisation.request"
        const val APPROVE = "supplier_regularisation.approve"
        const val VOID = "supplier_regularisation.void"
        const val DEBIT_ACCOUNT = "112040110"
    }
}
