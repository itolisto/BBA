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
import java.time.LocalDate
import java.util.UUID

/**
 * Slice 14c-1 part b: a supplier invoice applies an advance (UC-PAY-003 E24, E25 and the application, UC-PAY-004 as revised,
 * UC-PAY-010 E13, UC-PAY-012 as revised, UC-PAY-016 as revised, UC-PAY-028 as revised; BR-PAY-032, BR-PAY-046, BR-PAY-045; the
 * migration `pay_invoice_advance`).
 */
class InvoiceAdvanceApiTest : AbstractApiTest() {
    private class Desk(
        val d: PaymentDesk,
    ) {
        val c: PayCompany get() = d.c
        val recorder: TestClient by lazy { d.person(ADV_READ, ADV_CREATE) }
        val reader: TestClient by lazy { d.person(ADV_READ) }

        /** A `PROVEEDOR` advance of [amount] recorded for [supplier] at [branch], dated [date]; paid when [paid]. */
        fun advance(
            amount: Long = 500_000,
            supplier: UUID = c.supplier,
            branch: UUID = c.b1,
            date: LocalDate = c.today(),
            order: String? = null,
            paid: Boolean = true,
        ): String {
            val body =
                """{"kind":"PROVEEDOR","supplierId":"$supplier","branchId":"$branch","advanceDate":"$date","amount":$amount,""" +
                    (order?.let { """"purchaseOrderId":"$it",""" } ?: "") + """"purpose":"Anticipo de compra"}"""
            val id = recorder.post(ADVANCES, body, key()).andExpect(status().isCreated).read<String>("$.id")
            if (paid) payment[id] = d.posted(paymentBody(listOf(id to amount), supplier = supplier))
            return id
        }

        /** The payment that paid each advance. */
        val payment = mutableMapOf<String, String>()

        fun paymentBody(
            advances: List<Pair<String, Long>> = emptyList(),
            invoices: List<Pair<String, Long>> = emptyList(),
            supplier: UUID = c.supplier,
        ): String {
            val lines =
                invoices.map { (id, amount) -> """{"invoiceId":"$id","amount":$amount}""" } +
                    advances.map { (id, amount) -> """{"kind":"ANTICIPO","advanceId":"$id","amount":$amount}""" }
            return """{"supplierId":"$supplier","bankAccountId":"${c.bank}","method":"CHEQUE","reference":"${reference()}",""" +
                """"paymentDate":"${c.today()}","lines":[${lines.joinToString(",")}]}"""
        }

        fun get(advance: String): ResultActions = reader.get("$ADVANCES/$advance").andExpect(status().isOk)

        fun balance(advance: String): Long = get(advance).read<Any>("$.balance").cents()

        /** An expense invoice's body of [cents] applying [advance] (or saying it is independent of the supplier's advances). */
        fun body(
            cents: Long,
            advance: String? = null,
            independent: Boolean? = null,
            supplier: UUID = c.supplier,
            vatCredit: Boolean = false,
            date: LocalDate = c.today(),
            branch: UUID = c.b1,
        ): String =
            c.body(
                listOf(c.expense(cents)),
                supplier = supplier,
                vatCredit = vatCredit,
                date = date,
                branch = branch,
                extra =
                    listOfNotNull(
                        advance?.let { """"advanceId":"$it"""" },
                        independent?.let { """"independentOfAdvance":$it""" },
                    ).joinToString(","),
            )

        fun invoice(id: String): ResultActions = d.invoice(id).andExpect(status().isOk)

        fun row(id: String): Map<String, Any?> = c.query("SELECT * FROM supplier_invoice WHERE id = ?::uuid", id).single()
    }

    private fun desk(): Desk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        val d = Desk(PaymentDesk(PayCompany(clock, signer), signer))
        d.c.role("ADVANCES", ADVANCES_ACCOUNT)
        return d
    }

    private fun lines(
        c: PayCompany,
        invoice: String,
    ): List<List<Any?>> = c.entryLines(c.entryOf(invoice)["id"]).map { listOf(it["code"], it["debit"].cents(), it["credit"].cents()) }

    @Test
    fun `TC-PAY-003-59 an invoice applies an advance, min of its total and the advance's balance`() {
        val a = desk()
        val c = a.c
        val advance = a.advance(500_000)
        val before = c.balance()

        // The advance pays the first invoice whole: no payables line, nothing owed.
        val first = c.record(a.body(300_000, advance)).andExpect(status().isCreated)
        assertEquals(0L, first.read<Any>("$.payable").cents())
        assertEquals(300_000L, first.read<Any>("$.advance.applied").cents())
        assertEquals(0L, first.read<Any>("$.advance.isr").cents())
        assertEquals(0L, first.read<Any>("$.balance").cents())
        assertNull(first.read<Any?>("$.independentOfAdvance"))
        val firstId = first.read<String>("$.id")
        assertEquals(listOf(listOf(Codes.EXPENSE, 300_000L, 0L), listOf(ADVANCES_ACCOUNT, 0L, 300_000L)), lines(c, firstId))
        assertEquals(c.b1, c.entryLines(c.entryOf(firstId)["id"])[1]["branch_id"], "the advance's line carries its branch")
        assertEquals(200_000L, a.balance(advance))
        assertEquals(before, c.balance(), "what the advance pays is owed nothing (C-004)")

        // The second applies what is left; the rest is payable like any invoice, the payables its first credit.
        val second = c.recorded(a.body(400_000, advance))
        assertEquals(400_000L, a.invoice(second).read<Any>("$.payable").cents() + 200_000L)
        assertEquals(
            listOf(listOf(Codes.EXPENSE, 400_000L, 0L), listOf(Codes.SUPPLIERS, 0L, 200_000L), listOf(ADVANCES_ACCOUNT, 0L, 200_000L)),
            lines(c, second),
        )
        assertEquals(0L, a.balance(advance))
        assertEquals(before + 200_000, c.balance())
        assertTrue(c.drift().isEmpty())

        // UC-PAY-001's open invoices hold the second only; a payment of more than its payable part is refused, of it posts.
        val open = c.reader.get(INVOICES, "open" to "true").read<List<String>>("$.items[*].id")
        assertEquals(listOf(second), open)
        a.d.prepare(a.paymentBody(invoices = listOf(second to 200_001L))).refused(422, "PAY_AMOUNT_ABOVE_BALANCE")
        val paid = a.d.posted(a.paymentBody(invoices = listOf(second to 200_000L)))
        assertEquals(Codes.SUPPLIERS, c.entryLines(a.d.entryOf(paid)["id"])[0]["code"], "a payment copies the payables line")
        assertEquals(before, c.balance())
        assertTrue(c.drift().isEmpty())

        // UC-PAY-028: the advance's applications.
        val page = a.get(advance)
        assertEquals(500_000L, page.read<Any>("$.applied").cents())
        assertEquals(0L, page.read<Any>("$.isrToRecover").cents())
        assertEquals(listOf(second, firstId).sorted(), page.read<List<String>>("$.invoices[*].id").sorted())
        // The audit event names the advance and the part applied.
        val after =
            c
                .query(
                    "SELECT after FROM audit_event WHERE entity_id = ?::uuid AND action = 'supplier_invoice.record'",
                    second,
                ).single()
        assertTrue(after["after"].toString().contains("\"advanceApplied\": 200000"), after.toString())
    }

    @Test
    fun `TC-PAY-003-60 an open advance asks the invoice to apply it or say it is independent (E24, E25)`() {
        val a = desk()
        val c = a.c
        val advance = a.advance(500_000)
        val number = a.get(advance).read<String>("$.number")
        c.record(a.body(100_000)).refused(422, "PAY_ADVANCE_CONFIRMATION_REQUIRED").also {
            assertEquals(listOf(number), it.read<List<String>>("$.params.advances"))
        }
        c.record(a.body(100_000, independent = false)).refused(422, "PAY_ADVANCE_CONFIRMATION_REQUIRED")
        val independent = c.record(a.body(100_000, independent = true)).andExpect(status().isCreated)
        assertEquals(true, independent.read<Boolean>("$.independentOfAdvance"))
        assertEquals(100_000L, independent.read<Any>("$.payable").cents())
        assertEquals(500_000L, a.balance(advance), "an independent invoice applies nothing")
        assertEquals(
            listOf("independentOfAdvance" to "NOT_ALLOWED_VALUE"),
            c.record(a.body(100_000, advance, independent = true)).refused(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            listOf("advanceId" to "REFERENCE_NOT_FOUND"),
            c.record(a.body(100_000, UUID.randomUUID().toString())).refused(400, "VALIDATION_FAILED").fieldErrors(),
        )

        fun reason(response: ResultActions): String = response.refused(422, "PAY_ADVANCE_NOT_ALLOWED").read("$.params.reason")
        val other = c.supplier()
        val others = a.advance(10_000, supplier = other)
        assertEquals("SUPPLIER", reason(c.record(a.body(100_000, others))))
        val elsewhere = a.advance(10_000, branch = c.b2)
        assertEquals("BRANCH", reason(c.record(a.body(100_000, elsewhere))))
        val order = c.approvedOrder(listOf(c.po.expense(20_000)))
        val ordered = a.advance(10_000, order = order)
        assertEquals("ORDER", reason(c.record(a.body(100_000, ordered))), "c-27 a: an order's advance only by its invoices")
        assertEquals("DATE", reason(c.record(a.body(100_000, advance, date = c.today().minusDays(1)))))
        val unpaid = a.advance(10_000, paid = false)
        c.record(a.body(100_000, unpaid)).refused(409, "PAY_ADVANCE_STATUS_INVALID").also {
            assertEquals("PENDIENTE_PAGO", it.read<String>("$.params.status"))
        }
        // One consumed whole is no longer open, and naming it is refused.
        val small = a.advance(1_000)
        c.recorded(a.body(1_000, small))
        assertEquals("BALANCE", reason(c.record(a.body(1_000, small))))
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-003-61 the ISR withheld whole at the application (BR-PAY-046)`() {
        val a = desk()
        val c = a.c
        val supplier = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "AUTO", fiscalVerified = true)
        val advance = a.advance(500_000, supplier = supplier)
        val recorded = c.record(a.body(1_120_000, advance, supplier = supplier, vatCredit = true)).andExpect(status().isCreated)
        val id = recorded.read<String>("$.id")
        assertEquals(620_000L, recorded.read<Any>("$.payable").cents())
        assertEquals(50_000L, recorded.read<Any>("$.advance.isr").cents())
        assertEquals(0L, recorded.read<Any>("$.isr.suggested").cents(), "its payment suggests none")
        assertEquals(50_000L, recorded.read<Any>("$.isr.withheld").cents())
        assertEquals(
            listOf(
                listOf(Codes.EXPENSE, 1_000_000L, 0L),
                listOf(Codes.VAT_CREDIT, 120_000L, 0L),
                listOf(Codes.SUPPLIERS, 0L, 620_000L),
                listOf(ADVANCES_ACCOUNT, 0L, 500_000L),
                listOf(ADVANCES_ACCOUNT, 50_000L, 0L),
                listOf(Codes.ISR_WITHHELD, 0L, 50_000L),
            ),
            lines(c, id),
        )
        assertEquals(1_170_000L, c.entryOf(id)["total"].cents())
        val withholding =
            c
                .query(
                    "SELECT source_type, line_no, amount, suggested, status, withholding_date FROM isr_withholding WHERE invoice_id = ?::uuid",
                    id,
                ).single()
        assertEquals("SUPPLIER_INVOICE", withholding["source_type"])
        assertEquals(50_000L, withholding["amount"].cents())
        assertEquals("PENDIENTE_SAT", withholding["status"])
        assertEquals(c.today().toString(), withholding["withholding_date"].toString())
        // The ISR to recover stays on the advance.
        val page = a.get(advance)
        assertEquals(50_000L, page.read<Any>("$.balance").cents())
        assertEquals(50_000L, page.read<Any>("$.isrToRecover").cents())
        // UC-PAY-016: the withholding listed with its source and no payment.
        val listed =
            a.d
                .person(PAY_READ)
                .get("/api/v1/isr-withholdings", "supplierId" to supplier.toString())
                .andExpect(status().isOk)
        assertEquals(listOf("SUPPLIER_INVOICE"), listed.read<List<String>>("$.items[*].sourceType"))
        assertEquals(listOf<String?>(null), listed.read<List<String?>>("$.items[*].paymentNumber"))
        // The payment of the rest withholds nothing: an ISR typed on its line is above the suggestion of 0.
        val typed =
            a
                .paymentBody(invoices = listOf(id to 620_000L), supplier = supplier)
                .replace(""""amount":620000}""", """"amount":620000,"isrAmount":1,"isrReason":"Retención pendiente"}""")
        assertEquals(
            listOf("lines[0].isrAmount" to "OUT_OF_RANGE"),
            a.d
                .prepare(typed)
                .refused(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        val payment = a.d.posted(a.paymentBody(invoices = listOf(id to 620_000L), supplier = supplier))
        assertEquals(0L, a.d.paymentRow(payment)["isr_total"].cents())
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-003-64 a supplier in MANUAL mode has its ISR withheld at the application too`() {
        val a = desk()
        val c = a.c
        val supplier = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "MANUAL", fiscalVerified = true)
        val advance = a.advance(500_000, supplier = supplier)
        val recorded = c.record(a.body(1_120_000, advance, supplier = supplier, vatCredit = true)).andExpect(status().isCreated)
        val id = recorded.read<String>("$.id")
        assertEquals(620_000L, recorded.read<Any>("$.payable").cents())
        assertEquals(50_000L, recorded.read<Any>("$.advance.isr").cents(), "the suggestion, whatever the mode (BR-PAY-046)")
        assertEquals(0L, recorded.read<Any>("$.isr.suggested").cents())
        val withholding = c.query("SELECT amount, suggested FROM isr_withholding WHERE invoice_id = ?::uuid", id).single()
        assertEquals(50_000L, withholding["amount"].cents())
        assertEquals(50_000L, withholding["suggested"].cents())
        assertEquals(50_000L, a.get(advance).read<Any>("$.isrToRecover").cents())
        val payment = a.d.posted(a.paymentBody(invoices = listOf(id to 620_000L), supplier = supplier))
        assertEquals(0L, a.d.paymentRow(payment)["isr_total"].cents())
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-003-63 no ISR withheld at the application without the supplier's verified fiscal profile (E26)`() {
        val a = desk()
        val c = a.c
        val supplier = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "AUTO", fiscalVerified = false)
        val advance = a.advance(500_000, supplier = supplier)
        c.record(a.body(1_120_000, advance, supplier = supplier, vatCredit = true)).refused(422, "PAY_SUPPLIER_FISCAL_NOT_VERIFIED")
        assertEquals(500_000L, a.balance(advance))
        assertEquals(0L, c.appCount("SELECT count(*) FROM supplier_invoice WHERE supplier_id = '$supplier'"))
    }

    @Test
    fun `TC-PAY-004-23 the void gives the application back and annuls its withholding`() {
        val a = desk()
        val c = a.c
        val supplier = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "AUTO", fiscalVerified = true)
        val advance = a.advance(500_000, supplier = supplier)
        val id = c.recorded(a.body(1_120_000, advance, supplier = supplier, vatCredit = true))
        val before = c.balance(supplier)
        c.voided(id)
        assertEquals(500_000L, a.balance(advance), "the application given back")
        assertEquals(before - 620_000, c.balance(supplier), "only the payable part leaves the balance")
        assertEquals("ANULADA", c.query("SELECT status FROM isr_withholding WHERE invoice_id = ?::uuid", id).single()["status"])
        assertTrue(c.drift().isEmpty())
        val audit = c.query("SELECT after FROM audit_event WHERE entity_id = ?::uuid AND action = 'supplier_invoice.void'", id).single()
        assertTrue(audit["after"].toString().contains("\"advanceReleased\": 500000"), audit.toString())
        // Applied again by a new invoice.
        val again = c.record(a.body(100_000, advance, supplier = supplier)).andExpect(status().isCreated)
        assertEquals(100_000L, again.read<Any>("$.advance.applied").cents())
    }

    @Test
    fun `TC-PAY-004-24 no void while its withholding is in a payment to SAT (E15)`() {
        val a = desk()
        val c = a.c
        val supplier = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "AUTO", fiscalVerified = true)
        val advance = a.advance(500_000, supplier = supplier)
        val id = c.recorded(a.body(1_120_000, advance, supplier = supplier, vatCredit = true))
        val month = c.today().toString().take(7)
        val sat =
            a.d.treasurer
                .post(
                    "/api/v1/sat-payments",
                    """{"month":"$month","bankAccountId":"${c.otherBank}","paymentDate":"${c.today()}","total":50000,"count":1,""" +
                        """"method":"BANCASAT"}""",
                    key(),
                ).andExpect(status().isCreated)
        c.void(id).refused(409, "PAY_ISR_WITHHELD_PAID").also {
            assertEquals(sat.read<String>("$.number"), it.read<String>("$.params.satPayment"))
            assertEquals("EN_PAGO_SAT", it.read<String>("$.params.status"))
        }
        assertEquals("CONTABILIZADA", a.row(id)["status"])
        assertEquals(50_000L, a.balance(advance))
    }

    @Test
    fun `TC-PAY-004-25 no void that would leave the advance below 0 (E18)`() {
        val a = desk()
        val c = a.c
        val supplier = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "AUTO", fiscalVerified = true)
        val advance = a.advance(10_000, supplier = supplier)
        // A applies the 10 000 and withholds 50 000 of ISR, which stays on the advance; B applies those 50 000.
        val first = c.recorded(a.body(1_120_000, advance, supplier = supplier, vatCredit = true))
        assertEquals(50_000L, a.balance(advance))
        val second = c.record(a.body(56_000, advance, supplier = supplier)).andExpect(status().isCreated)
        assertEquals(50_000L, second.read<Any>("$.advance.applied").cents())
        val left = a.balance(advance)
        c.void(first).refused(409, "PAY_ADVANCE_IN_USE").also {
            assertEquals(a.get(advance).read<String>("$.number"), it.read<String>("$.params.advance"))
            assertEquals(second.read<String>("$.number"), it.read<String>("$.params.document"))
        }
        assertEquals("CONTABILIZADA", a.row(first)["status"])
        assertEquals(left, a.balance(advance))
        c.voided(second.read("$.id"))
        c.voided(first)
        assertEquals(10_000L, a.balance(advance))
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-010-18 no void of the payment of an advance an invoice applies (E13)`() {
        val a = desk()
        val c = a.c
        val advance = a.advance(500_000)
        val invoice = c.record(a.body(100_000, advance)).andExpect(status().isCreated)
        val payment = a.payment.getValue(advance)
        a.d.void(payment).refused(409, "PAY_ADVANCE_IN_USE").also {
            assertEquals(a.get(advance).read<String>("$.number"), it.read<String>("$.params.advance"))
            assertEquals(invoice.read<String>("$.number"), it.read<String>("$.params.document"))
        }
        assertEquals("CONTABILIZADO", a.d.status(payment))
        c.voided(invoice.read("$.id"))
        a.d.void(payment).andExpect(status().isOk)
        assertEquals("PENDIENTE_PAGO", a.get(advance).read<String>("$.status"))
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-012-13 a waiting invoice names its advance and applies it when it posts`() {
        val a = desk()
        val c = a.c
        val order = c.approvedOrder(listOf(c.po.expense(15_000)))
        val advance = a.advance(10_000)
        // A GASTO billed above its order line waits; its advance is named and applies nothing yet.
        val body =
            c.body(
                listOf(c.expense(20_000, orderLine = 1)),
                order = order,
                vatCredit = false,
                extra = """"advanceId":"$advance"""",
            )
        val waiting = c.record(body).andExpect(status().isCreated)
        assertEquals("PENDIENTE_AUTORIZACION", waiting.read<String>("$.status"))
        assertEquals(0L, waiting.read<Any>("$.advance.applied").cents())
        assertEquals(10_000L, a.balance(advance), "a waiting invoice holds nothing of the advance")
        val id = waiting.read<String>("$.id")
        val approver = signedIn(c.tenant, INV_READ, INV_APPROVE)
        val posted = approver.post("$INVOICES/$id/authorize", null, ifMatch(1)).andExpect(status().isOk)
        assertEquals("CONTABILIZADA", posted.read<String>("$.status"))
        assertEquals(10_000L, posted.read<Any>("$.advance.applied").cents())
        assertEquals(10_000L, posted.read<Any>("$.payable").cents())
        assertEquals(0L, a.balance(advance))
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-012-14 a waiting invoice whose advance was consumed meanwhile is refused at its authorisation`() {
        val a = desk()
        val c = a.c
        val order = c.approvedOrder(listOf(c.po.expense(15_000)))
        val advance = a.advance(10_000)
        val body =
            c.body(listOf(c.expense(20_000, orderLine = 1)), order = order, vatCredit = false, extra = """"advanceId":"$advance"""")
        val id = c.record(body).andExpect(status().isCreated).read<String>("$.id")
        c.recorded(a.body(10_000, advance))
        val approver = signedIn(c.tenant, INV_READ, INV_APPROVE)
        approver.post("$INVOICES/$id/authorize", null, ifMatch(1)).refused(422, "PAY_ADVANCE_NOT_ALLOWED").also {
            assertEquals("BALANCE", it.read<String>("$.params.reason"))
        }
        assertEquals("PENDIENTE_AUTORIZACION", a.row(id)["status"])
    }

    @Test
    fun `TC-PAY-030-06 the statement shows each application beside its invoice`() {
        val a = desk()
        val c = a.c
        val supplier = c.supplier()
        val advance = a.advance(500_000, supplier = supplier)
        val whole = c.recorded(a.body(300_000, advance, supplier = supplier))
        val part = c.recorded(a.body(400_000, advance, supplier = supplier))
        c.voided(whole)
        val statement =
            a.d
                .person(INV_READ, PAY_READ)
                .get("/api/v1/suppliers/$supplier/account-statement", "from" to c.today().toString(), "to" to c.today().toString())
                .andExpect(status().isOk)
        val number = a.get(advance).read<String>("$.number")

        fun moves(id: String): List<List<Any?>> =
            statement
                .read<List<Map<String, Any?>>>("$.movements[?(@.documentId == '$id')]")
                .map { listOf(it["kind"], it["charge"].cents(), it["credit"].cents()) }
        assertEquals(
            listOf(
                listOf("INVOICE", 300_000L, 0L),
                listOf("ADVANCE_APPLICATION", 0L, 300_000L),
                listOf("INVOICE_VOID", 0L, 300_000L),
                listOf("ADVANCE_APPLICATION_VOID", 300_000L, 0L),
            ),
            moves(whole),
            "an invoice the advance pays whole shows with its application, and its void gives it back",
        )
        assertEquals(listOf(listOf("INVOICE", 400_000L, 0L), listOf("ADVANCE_APPLICATION", 0L, 200_000L)), moves(part))
        assertEquals(
            listOf(number),
            statement.read<List<String>>("$.movements[?(@.kind == 'ADVANCE_APPLICATION' && @.documentId == '$part')].reference"),
        )
        assertEquals(0L, statement.read<Any>("$.openingBalance").cents())
        assertEquals(200_000L, statement.read<Any>("$.closingBalance").cents())
        assertEquals(200_000L, statement.read<List<Any>>("$.movements[*].balance").last().cents(), "the movements reach the closing")
        assertEquals(c.balance(supplier), 200_000L, "the closing at today is C-004")
        assertEquals(listOf(part), statement.read<List<String>>("$.openDocuments[*].id"))
    }

    @Test
    fun `TC-PAY-003-62 the database keeps the application`() {
        val a = desk()
        val c = a.c
        val advance = a.advance(500_000)
        val whole = c.recorded(a.body(300_000, advance))
        val part = c.recorded(a.body(400_000, advance))

        // The guards and checks behind each part of the application, broken one at a time as the owner role, with the BEFORE
        // guards off where they would answer first (each attempt rolls back, the guards with it).
        fun unguarded(
            vararg sql: String,
            tables: List<String> = GUARDS,
        ): String? =
            c.ownerError(
                *tables.map { "ALTER TABLE $it DISABLE TRIGGER ${it}_guard_tg" }.toTypedArray(),
                *sql,
                // The deferred checks fire here, before the guards are turned on again (no table alters with pending events).
                "SET CONSTRAINTS ALL IMMEDIATE",
                *tables.map { "ALTER TABLE $it ENABLE TRIGGER ${it}_guard_tg" }.toTypedArray(),
            )

        // supplier_invoice_guard: the application is frozen once posted.
        refusedWith(
            c.ownerError("UPDATE supplier_invoice SET advance_applied = 299999, version = version + 1 WHERE id = '$whole'"),
            "CONTABILIZADA to CONTABILIZADA is not a change",
        )
        // supplier_invoice_advance_ck: ISR at the application only on an invoice whose ISR is withheld.
        refusedWith(unguarded("UPDATE supplier_invoice SET advance_isr = 1 WHERE id = '$whole'"), "supplier_invoice_advance_ck")
        // supplier_invoice_entry_agrees (W1): the entry's first credit is the payables, of the payable part.
        refusedWith(
            unguarded("UPDATE supplier_invoice SET advance_applied = 100000 WHERE id = '$part'"),
            "its entry's first credit is the payables",
        )
        // advance_agrees: the invoices that name the advance are of its branch, and of a supplier's advance only.
        refusedWith(
            unguarded("UPDATE advance SET branch_id = '${c.b2}', version = version + 1 WHERE id = '$advance'"),
            "of its supplier and branch, dated on or after it",
        )
        refusedWith(
            unguarded("UPDATE advance SET kind = 'IMPORTACION', version = version + 1 WHERE id = '$advance'"),
            // Slice 16f-a: an import advance is applied by the invoices of its file, never by one of no file.
            "an import advance goes on an invoice of the file it was attached to",
        )
        // advance_agrees: the balance never below 0 (the advance's check queued first, so it answers before the invoice's).
        refusedWith(
            unguarded(
                "UPDATE advance SET version = version + 1 WHERE id = '$advance'",
                "UPDATE supplier_invoice SET advance_applied = 400000 WHERE id = '$part'",
            ),
            "its open balance is -200000",
        )
        // supplier_invoice_advance_applies: at its posting the invoice applies the least of its total and what the advance held.
        // The part annulled and posted again (its check's events in order, each reading the rows as they end; the other invoice's
        // queued last) after the whole one gave back
        // 100 000: the advance held 300 000 for it, so its 200 000 is refused.
        refusedWith(
            unguarded(
                "UPDATE supplier_invoice SET status = 'ANULADA', void_reason = 'x', voided_at = now(), voided_by = created_by " +
                    "WHERE id = '$part'",
                "UPDATE supplier_invoice SET status = 'CONTABILIZADA', void_reason = NULL, voided_at = NULL, voided_by = NULL " +
                    "WHERE id = '$part'",
                "UPDATE supplier_invoice SET advance_applied = 200000 WHERE id = '$whole'",
            ),
            "it applies 200000 of an advance that held 300000, not the least of that and its total 400000",
        )
        // supplier_invoice_entry_agrees: the applied part is credited to the advance's own account (here moved to the expense's).
        refusedWith(
            unguarded(
                "UPDATE supplier_invoice SET version = version WHERE id = '$part'",
                "UPDATE advance SET account_id = (SELECT l.account_id FROM journal_entry_line l JOIN supplier_invoice i " +
                    "ON i.tenant_id = l.tenant_id AND i.entry_id = l.entry_id WHERE i.id = '$part' AND l.debit > 0 LIMIT 1), " +
                    "version = version + 1 WHERE id = '$advance'",
            ),
            "its entry credits the advance's account with the applied part and debits it with the ISR withheld",
        )
        // advance_agrees: a posted invoice applies it, so it stays paid (its payment's line moved to another advance first, so the
        // payment's clauses pass).
        val other = a.advance(10_000, paid = false)
        refusedWith(
            unguarded(
                "UPDATE advance SET status = 'PENDIENTE_PAGO', version = version + 1 WHERE id = '$advance'",
                "UPDATE supplier_payment_line SET advance_id = '$other' WHERE advance_id = '$advance'",
                tables = GUARDS + "supplier_payment_line",
            ),
            "a posted invoice applies it, so it stays paid",
        )
        // supplier_invoice_payments_hold (W3): the payment of the rest of an invoice an advance paid part of withholds no ISR.
        a.d.posted(a.paymentBody(invoices = listOf(part to 200_000L)))
        refusedWith(
            unguarded(
                "UPDATE supplier_invoice SET version = version WHERE id = '$part'",
                "UPDATE supplier_payment_line SET isr_suggested = 1 WHERE invoice_id = '$part'",
                tables = GUARDS + "supplier_payment_line",
            ),
            "its ISR was withheld at the advance's application; its payment withholds none",
        )

        // The ISR withheld at the application: its withholding is line 1 of its invoice, live while the invoice is posted.
        val supplier = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "AUTO", fiscalVerified = true)
        val withheld = c.recorded(a.body(1_120_000, a.advance(500_000, supplier = supplier), supplier = supplier, vatCredit = true))
        refusedWith(
            unguarded("UPDATE isr_withholding SET line_no = 2 WHERE invoice_id = '$withheld'"),
            "isr_withholding_invoice_source_ck",
        )
        refusedWith(
            unguarded(
                "UPDATE isr_withholding SET status = 'ANULADA', version = version + 1 WHERE invoice_id = '$withheld'",
            ),
            "has its one withholding",
        )

        assertEquals(500_000L, a.get(advance).read<Any>("$.applied").cents())
        assertTrue(c.drift().isEmpty())
    }

    private fun refusedWith(
        error: String?,
        expected: String,
    ) {
        assertTrue(error != null && expected in error, "refused by '$expected', got: $error")
    }

    private companion object {
        /** The tables whose BEFORE guard `<table>_guard_tg` would answer before the check a test breaks. */
        val GUARDS = listOf("supplier_invoice", "advance", "isr_withholding")

        const val ADVANCES = "/api/v1/advances"
        const val ADV_READ = "advance.read"
        const val ADV_CREATE = "advance.create"
        const val INV_APPROVE = "supplier_invoice.approve"

        /** V41's 112040105 "Cuentas por Liquidar", the role ADVANCES's in the seed (a-52 a). */
        const val ADVANCES_ACCOUNT = "112040105"
    }
}

private fun Any?.cents(): Long = (this as Number).toLong()
