package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.fieldErrors
import com.bbacore.purchasing.pur.long
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/**
 * Slice 14a stage 2: the ISR withheld at a supplier payment (BR-PAY-025, BR-PAY-026, BR-PAY-028, BR-TAX-009, BR-TAX-025), its entry
 * and its withholdings ledger (UC-PAY-001..003, 006..010, 016, 017).
 */
class IsrWithholdingApiTest : AbstractApiTest() {
    private fun desk(): PaymentDesk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        return PaymentDesk(PayCompany(clock, signer), signer)
    }

    /** A supplier whose ISR is withheld at payment: OPCIONAL_SIMPLIFICADO in AUTO (BR-PAY-025). */
    private fun PaymentDesk.isrSupplier(
        mode: String = "AUTO",
        fiscalVerified: Boolean = true,
    ): UUID = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = mode, fiscalVerified = fiscalVerified)

    /** An invoice of [supplier] for [cents] with IVA credit: its base is the amount less IVA (Q10 000.00 for 1 120 000). */
    private fun PaymentDesk.isrInvoice(
        supplier: UUID,
        cents: Long = 1_120_000,
        date: LocalDate = c.today(),
    ): String {
        val body = c.body(listOf(c.expense(cents)), supplier = supplier, date = date)
        return if (date < c.today()) c.recordedOn(date, body) else c.recorded(body)
    }

    /** A payment line's JSON with an optional ISR amount and reason. */
    private fun line(
        invoice: String,
        amount: Long,
        isr: Long? = null,
        reason: String? = null,
    ) = """{"invoiceId":"$invoice","amount":$amount""" +
        (isr?.let { ""","isrAmount":$it""" } ?: "") + (reason?.let { ""","isrReason":"$it"""" } ?: "") + "}"

    private fun PaymentDesk.isrBody(
        supplier: UUID,
        vararg lines: String,
        date: LocalDate = c.today(),
    ) = """{"supplierId":"$supplier","bankAccountId":"${c.bank}","method":"CHEQUE","reference":"${reference()}","paymentDate":"$date",""" +
        """"lines":[${lines.joinToString(",")}]}"""

    private val withholdings = "/api/v1/isr-withholdings"

    private fun PaymentDesk.accountant(): TestClient = person(PAY_READ, "isr_withholding.update")

    // ---- UC-PAY-003 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-003-47 an invoice of a supplier whose ISR is withheld stores its mode and base`() {
        val d = desk()
        val supplier = d.isrSupplier()
        val id = d.isrInvoice(supplier)
        val invoice = d.invoice(id).andExpect(status().isOk)
        assertEquals("AUTO", invoice.read<String>("$.isr.mode"))
        assertEquals(1_000_000L, invoice.read<Any>("$.isr.base").long())
        assertEquals(50_000L, invoice.read<Any>("$.isr.suggested").long())
        assertEquals(0L, invoice.read<Any>("$.isr.withheld").long())
        val row = d.c.query("SELECT isr_mode, isr_base FROM supplier_invoice WHERE id = ?::uuid", id).single()
        assertEquals("AUTO", row["isr_mode"])
        assertEquals(1_000_000L, row["isr_base"])
        // The suggestion follows the date asked (BR-TAX-009 at isrDate); a base under Q2 500.00 is not withheld.
        val small = d.isrInvoice(supplier, cents = 224_000) // base 200 000
        assertEquals(0L, d.invoice(small).read<Any>("$.isr.suggested").long())
        assertTrue(
            d.reader
                .get("$INVOICES/$id", "isrDate" to d.c.today().toString())
                .andExpect(status().isOk)
                .read<Any>("$.isr.base") != null,
        )
        d.reader.get("$INVOICES/$id", "isrDate" to "no").andExpect(status().isBadRequest)
        // A supplier in MANUAL mode stores it too.
        val manual = d.isrInvoice(d.isrSupplier(mode = "MANUAL"))
        assertEquals("MANUAL", d.invoice(manual).read<String>("$.isr.mode"))
    }

    @Test
    fun `TC-PAY-003-48 the base is the amount without IVA, whatever the way the invoice is recorded`() {
        val d = desk()
        val c = d.c
        val credit = c.recorded(c.body(listOf(c.expense(1_120_000)), supplier = d.isrSupplier(), vatCredit = true))
        val noCredit = c.recorded(c.body(listOf(c.expense(1_120_000)), supplier = d.isrSupplier(), vatCredit = false))
        val small = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "AUTO", vatRegime = "PEQUENO")
        val total = c.recorded(c.body(listOf(c.expense(1_120_000)), supplier = small, vatCredit = false))
        assertEquals(1_000_000L, d.invoice(credit).read<Any>("$.isr.base").long(), "IVA credit: the invoice's base")
        assertEquals(1_000_000L, d.invoice(noCredit).read<Any>("$.isr.base").long(), "no credit, GENERAL_12: the split of BR-PAY-008")
        assertEquals(1_120_000L, d.invoice(total).read<Any>("$.isr.base").long(), "another IVA regime: the total")
    }

    @Test
    fun `TC-PAY-003-49 the profiles BR-PAY-010 still refuses, and a supplier paying its ISR directly`() {
        val d = desk()
        val c = d.c
        listOf(
            c.supplier(isrRegime = "NO_RESIDENTE") to "NO_RESIDENTE",
            c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "NO_APLICA") to "OPCIONAL_SIMPLIFICADO",
            c.supplier(isrRegime = "UTILIDADES", mode = "AUTO") to "UTILIDADES",
        ).forEach { (supplier, regime) ->
            val refused = c.record(c.body(supplier = supplier)).refused(422, "PAY_WITHHOLDING_NOT_AVAILABLE")
            assertEquals(regime, refused.read<String>("$.params.regime"))
        }
        val direct = c.supplier(isrRegime = "OPCIONAL_SIMPLIFICADO", mode = "AUTO", paidDirectly = true)
        val id = c.recorded(c.body(supplier = direct))
        assertNull(d.invoice(id).read<Any?>("$.isr"), "paid directly: no withholding at payment")
        assertNull(d.c.query("SELECT isr_mode FROM supplier_invoice WHERE id = ?::uuid", id).single()["isr_mode"])
    }

    @Test
    fun `TC-PAY-003-50 the database keeps the mode and the base together and frozen`() {
        val d = desk()
        val id = d.isrInvoice(d.isrSupplier())
        assertTrue(d.c.ownerError("UPDATE supplier_invoice SET isr_mode = NULL WHERE id = '$id'") != null, "a base without a mode")
        assertTrue(d.c.ownerError("UPDATE supplier_invoice SET isr_base = 1 WHERE id = '$id'") != null, "a changed base")
        assertTrue(d.c.ownerError("UPDATE supplier_invoice SET isr_mode = 'MANUAL' WHERE id = '$id'") != null, "a changed mode")
        assertTrue(d.c.ownerError("UPDATE supplier_invoice SET isr_base = 0, isr_mode = 'AUTO' WHERE id = '$id'") != null, "a base of 0")
    }

    // ---- UC-PAY-008 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-008-17 an absent amount is the suggestion at the payment date`() {
        val d = desk()
        val supplier = d.isrSupplier()
        val invoice = d.isrInvoice(supplier)
        val created = d.prepare(d.isrBody(supplier, line(invoice, 1_120_000))).andExpect(status().isCreated)
        assertEquals(50_000L, created.read<Any>("$.isrTotal").long())
        assertEquals(1_070_000L, created.read<Any>("$.bankAmount").long())
        assertEquals(1_120_000L, created.read<Any>("$.total").long(), "the total stays the gross applied to the invoices")
        assertEquals(50_000L, created.read<Any>("$.lines[0].isrSuggested").long())
        assertEquals(50_000L, created.read<Any>("$.lines[0].isrAmount").long())
        assertFalse(created.read<Boolean>("$.lines[0].isrAdjusted"))
        assertNull(created.read<Any?>("$.lines[0].withholding"), "none until the payment posts")
        val id = created.read<String>("$.id")
        assertEquals(50_000L, d.paymentRow(id)["isr_total"])
        assertEquals(1_070_000L, d.paymentRow(id)["bank_amount"])
        // An invoice under the threshold carries no ISR.
        val small = d.isrInvoice(supplier, cents = 224_000)
        val none = d.prepare(d.isrBody(supplier, line(small, 224_000))).andExpect(status().isCreated)
        assertEquals(0L, none.read<Any>("$.isrTotal").long())
        assertEquals(224_000L, none.read<Any>("$.bankAmount").long())
    }

    @Test
    fun `TC-PAY-008-18 a lower amount needs its reason, a higher one is refused, MANUAL needs the reason always`() {
        val d = desk()
        val supplier = d.isrSupplier()
        val invoice = d.isrInvoice(supplier)
        val noReason = d.prepare(d.isrBody(supplier, line(invoice, 1_120_000, isr = 20_000))).andExpect(status().isBadRequest)
        assertTrue(("lines[0].isrReason" to "REQUIRED") in noReason.fieldErrors())
        val above = d.prepare(d.isrBody(supplier, line(invoice, 1_120_000, isr = 50_001, reason = "Más"))).andExpect(status().isBadRequest)
        assertTrue(("lines[0].isrAmount" to "OUT_OF_RANGE") in above.fieldErrors())
        assertEquals(50_000L, above.read<List<Number>>("$.fieldErrors[?(@.field=='lines[0].isrAmount')].params.max")[0].toLong())
        val ok = d.prepare(d.isrBody(supplier, line(invoice, 1_120_000, isr = 20_000, reason = "Constancia de exención parcial")))
        ok.andExpect(status().isCreated)
        assertEquals(20_000L, ok.read<Any>("$.isrTotal").long())
        assertTrue(ok.read<Boolean>("$.lines[0].isrAdjusted"))
        assertEquals("Constancia de exención parcial", ok.read<String>("$.lines[0].isrReason"))
        val manual = d.isrSupplier(mode = "MANUAL")
        val manualInvoice = d.isrInvoice(manual)
        val missing = d.prepare(d.isrBody(manual, line(manualInvoice, 1_120_000))).andExpect(status().isBadRequest)
        assertTrue(("lines[0].isrReason" to "REQUIRED") in missing.fieldErrors())
        d.prepare(d.isrBody(manual, line(manualInvoice, 1_120_000, reason = "Según constancia"))).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PAY-008-19 a supplier whose fiscal profile is not verified cannot be paid with ISR`() {
        val d = desk()
        val supplier = d.isrSupplier(fiscalVerified = false)
        val invoice = d.isrInvoice(supplier)
        val refused = d.prepare(d.isrBody(supplier, line(invoice, 1_120_000))).refused(422, "PAY_SUPPLIER_FISCAL_NOT_VERIFIED")
        assertEquals(
            0L,
            d.c
                .query("SELECT count(*) AS n FROM supplier_payment")
                .single()["n"]
                .long(),
            "nothing saved",
        )
        assertNull(d.c.counter("PAG"), "no number taken")
        assertNotNull(refused.read<String>("$.params.supplier"))
        // A line whose suggestion is 0 does not ask for it.
        val small = d.isrInvoice(supplier, cents = 224_000)
        d.prepare(d.isrBody(supplier, line(small, 224_000))).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PAY-008-20 an invoice with ISR is paid whole in one payment, and the role must have its account`() {
        val d = desk()
        val supplier = d.isrSupplier()
        val invoice = d.isrInvoice(supplier)
        d.prepare(d.isrBody(supplier, line(invoice, 500_000))).refused(422, "PAY_ISR_FULL_PAYMENT_REQUIRED")
        d.prepare(d.isrBody(supplier, line(invoice, 1_120_000))).andExpect(status().isCreated)
        // Another payment naming the same invoice (E13: nothing else names an invoice that withholds).
        d.prepare(d.isrBody(supplier, line(invoice, 1_120_000))).refused(422, "PAY_ISR_FULL_PAYMENT_REQUIRED")
        // No account for the role: nothing is prepared that withholds.
        val bare = desk()
        bare.c.role("ISR_WITHHELD", null)
        val bareSupplier = bare.isrSupplier()
        val bareInvoice = bare.isrInvoice(bareSupplier)
        bare.prepare(bare.isrBody(bareSupplier, line(bareInvoice, 1_120_000))).refused(422, "PAY_SYSTEM_ACCOUNT_MISSING")
    }

    // ---- UC-PAY-009 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-009-16 approval posts the debits, the ISR credit and the bank credit last, and creates the withholding`() {
        val d = desk()
        val c = d.c
        val supplier = d.isrSupplier()
        val invoice = d.isrInvoice(supplier)
        val id = d.prepared(d.isrBody(supplier, line(invoice, 1_120_000)))
        val approved = d.approve(id).andExpect(status().isOk)
        assertEquals("CONTABILIZADO", approved.read<String>("$.status"))
        assertEquals("PENDIENTE_SAT", approved.read<String>("$.lines[0].withholding.status"))
        val entry = d.entryOf(id)
        val lines = c.entryLines(entry["id"])
        assertEquals(3, lines.size)
        assertEquals(1_120_000L, lines[0]["debit"].long())
        assertEquals(Codes.ISR_WITHHELD, lines[1]["code"])
        assertEquals(50_000L, lines[1]["credit"].long())
        assertEquals(listOf(null, null, null), listOf(lines[1]["branch_id"], lines[1]["cost_center_id"], lines[1]["project_id"]))
        assertEquals(Codes.BANK, lines[2]["code"])
        assertEquals(1_070_000L, lines[2]["credit"].long())
        val row = c.query("SELECT * FROM isr_withholding WHERE source_id = ?::uuid", id).single()
        assertEquals("PENDIENTE_SAT", row["status"])
        assertEquals(1_000_000L, row["base"].long())
        assertEquals(50_000L, row["suggested"].long())
        assertEquals(50_000L, row["amount"].long())
        assertEquals(1, (row["line_no"] as Number).toInt())
        assertEquals(c.today().withDayOfMonth(1).toString(), row["period_month"].toString())
        val due = LocalDate.parse(row["due_date"].toString())
        assertTrue(
            due.isAfter(
                c
                    .today()
                    .withDayOfMonth(1)
                    .plusMonths(1)
                    .minusDays(1),
            ) &&
                due < c.today().withDayOfMonth(1).plusMonths(2),
        )
        assertEquals(0L, d.balanceOf(invoice), "the invoice's balance falls by the gross amount")
        assertEquals(50_000L, d.invoice(invoice).read<Any>("$.isr.withheld").long())
        assertTrue(d.hasMovements(c.bank))
    }

    @Test
    fun `TC-PAY-009-17 a withholding of 0 posts no ISR line and creates no withholding`() {
        val d = desk()
        val supplier = d.isrSupplier()
        val invoice = d.isrInvoice(supplier)
        val id = d.posted(d.isrBody(supplier, line(invoice, 1_120_000, isr = 0, reason = "Constancia de exención")))
        val lines = d.c.entryLines(d.entryOf(id)["id"])
        assertEquals(2, lines.size)
        assertEquals(Codes.BANK, lines[1]["code"])
        assertEquals(1_120_000L, lines[1]["credit"].long())
        assertTrue(d.c.query("SELECT id FROM isr_withholding WHERE source_id = ?::uuid", id).isEmpty())
        assertEquals(0L, d.paymentRow(id)["isr_total"])
    }

    @Test
    fun `TC-PAY-009-18 two invoices with ISR post their credits in line order and the bank last`() {
        val d = desk()
        val supplier = d.isrSupplier()
        val first = d.isrInvoice(supplier, cents = 1_120_000)
        val second = d.isrInvoice(supplier, cents = 2_240_000)
        val id = d.posted(d.isrBody(supplier, line(first, 1_120_000), line(second, 2_240_000)))
        val lines = d.c.entryLines(d.entryOf(id)["id"])
        assertEquals(5, lines.size)
        assertEquals(listOf(Codes.ISR_WITHHELD, Codes.ISR_WITHHELD, Codes.BANK), lines.drop(2).map { it["code"] })
        assertEquals(listOf(50_000L, 100_000L, 3_360_000L - 150_000L), lines.drop(2).map { it["credit"].long() })
        assertEquals(3_360_000L, lines.sumOf { it["debit"].long()!! })
        assertEquals(3_360_000L, lines.sumOf { it["credit"].long()!! })
        val rows = d.c.query("SELECT line_no, amount FROM isr_withholding WHERE source_id = ?::uuid ORDER BY line_no", id)
        assertEquals(listOf(50_000L, 100_000L), rows.map { it["amount"].long() })
    }

    @Test
    fun `TC-PAY-009-19 approval checks the fiscal profile again under the supplier's lock`() {
        val d = desk()
        val supplier = d.isrSupplier()
        val invoice = d.isrInvoice(supplier)
        val id = d.prepared(d.isrBody(supplier, line(invoice, 1_120_000)))
        d.c.owner("UPDATE supplier SET fiscal_verified = false, version = version + 1 WHERE id = '$supplier'")
        d.approve(id).refused(422, "PAY_SUPPLIER_FISCAL_NOT_VERIFIED")
        assertEquals("PENDIENTE_APROBACION", d.status(id))
        assertTrue(d.c.query("SELECT id FROM isr_withholding WHERE source_id = ?::uuid", id).isEmpty())
    }

    @Test
    fun `TC-PAY-009-20 the database refuses a posted payment without its withholding or with another amount`() {
        val d = desk()
        val supplier = d.isrSupplier()
        val invoice = d.isrInvoice(supplier)
        val id = d.posted(d.isrBody(supplier, line(invoice, 1_120_000)))
        assertTrue(d.c.ownerError("UPDATE isr_withholding SET amount = 1 WHERE source_id = '$id'") != null, "the amount is frozen")
        assertTrue(d.c.ownerError("UPDATE isr_withholding SET period_month = '2020-01-01' WHERE source_id = '$id'") != null)
        assertTrue(d.c.ownerError("DELETE FROM isr_withholding WHERE source_id = '$id'") != null, "no delete")
        assertTrue(d.c.ownerError("UPDATE isr_withholding SET status = 'PAGADA_SAT' WHERE source_id = '$id'") != null, "not in one jump")
        assertEquals(
            null,
            d.c.ownerError(
                "UPDATE isr_withholding SET certificate_number = 'C-1', certificate_date = current_date, version = version + 1 WHERE source_id = '$id'",
            ),
            "the certificate columns accept an update",
        )
        assertTrue(d.c.ownerError("UPDATE supplier_payment_line SET isr_amount = 0 WHERE payment_id = '$id'") != null)
    }

    // ---- UC-PAY-010 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PAY-010-12 the void turns the withholding ANULADA and reverses the entry`() {
        val d = desk()
        val supplier = d.isrSupplier()
        val invoice = d.isrInvoice(supplier)
        val id = d.posted(d.isrBody(supplier, line(invoice, 1_120_000)))
        val voided = d.void(id).andExpect(status().isOk)
        assertEquals("ANULADO", voided.read<String>("$.status"))
        assertEquals("ANULADA", d.c.query("SELECT status FROM isr_withholding WHERE source_id = ?::uuid", id).single()["status"])
        assertEquals(1_120_000L, d.balanceOf(invoice))
        assertEquals(0L, d.invoice(invoice).read<Any>("$.isr.withheld").long())
        // The invoice can be paid again, withholding anew.
        val again = d.posted(d.isrBody(supplier, line(invoice, 1_120_000)))
        assertEquals(
            listOf("ANULADA", "PENDIENTE_SAT"),
            d.c
                .query(
                    "SELECT status FROM isr_withholding WHERE invoice_id = ?::uuid ORDER BY created_at, id",
                    invoice,
                ).map { it["status"] },
        )
        assertNotNull(again)
    }

    // ---- UC-PAY-016 ------------------------------------------------------------------------------------------------------------

    private fun PaymentDesk.withheld(
        supplier: UUID,
        date: LocalDate = c.today(),
        cents: Long = 1_120_000,
    ): String {
        val invoice = isrInvoice(supplier, cents, date)
        return posted(isrBody(supplier, line(invoice, cents), date = date))
    }

    @Test
    fun `TC-PAY-016-02 the list, newest first, with the summary of what is pending`() {
        val d = desk()
        val supplier = d.isrSupplier()
        val old = d.c.today().minusDays(95)
        d.withheld(supplier, old)
        d.withheld(supplier, d.c.today())
        d.withheld(supplier, d.c.today(), cents = 2_240_000)
        val list = d.reader.get(withholdings).andExpect(status().isOk)
        assertEquals(3, list.read<List<Any>>("$.items").size)
        val dates = list.read<List<String>>("$.items[*].withholdingDate")
        assertEquals(dates.sortedDescending(), dates)
        assertEquals(200_000L, list.read<Any>("$.summary.pendingTotal").long(), "50 000 + 50 000 + 100 000, the oldest included")
        assertEquals(3L, list.read<Any>("$.summary.pendingCount").long())
        assertEquals(1L, list.read<Any>("$.summary.overdueCount").long())
        assertEquals(50_000L, list.read<Any>("$.summary.overdueTotal").long())
        val months = list.read<List<String>>("$.summary.months[*].month")
        assertEquals(2, months.size)
        assertEquals(months.sorted(), months)
        assertNotNull(list.read<String>("$.summary.months[0].dueDate"))
        assertTrue(list.read<Boolean>("$.summary.months[0].overdue"))
        assertEquals(null, runCatching { list.read<Any>("$.page.total") }.getOrNull(), "no total in page")
        val first = list.read<Map<String, Any?>>("$.items[0]")
        assertEquals(supplier.toString(), (first["supplier"] as Map<*, *>)["id"])
        assertEquals("PENDIENTE_SAT", first["status"])
        assertNull(first["satPayment"])
        assertNull(first["certificateNumber"])
    }

    @Test
    fun `TC-PAY-016-03 filters and sorts, the summary is not narrowed`() {
        val d = desk()
        val one = d.isrSupplier()
        val two = d.isrSupplier()
        val old = d.c.today().minusDays(95)
        val oldPayment = d.withheld(one, old)
        val voidedPayment = d.withheld(two)
        d.withheld(two, cents = 2_240_000)
        d.void(voidedPayment).andExpect(status().isOk)
        val all = d.reader.get(withholdings).read<List<Map<String, Any?>>>("$.items")
        assertEquals(3, all.size)

        fun ids(vararg query: Pair<String, String>) = d.reader.get(withholdings, *query).read<List<String>>("$.items[*].id")
        assertEquals(1, ids("month" to old.toString().substring(0, 7)).size)
        assertEquals(2, ids("supplierId" to two.toString()).size)
        assertEquals(1, ids("status" to "ANULADA").size)
        assertEquals(1, ids("overdue" to "true").size)
        assertEquals(2, ids("overdue" to "false").size)
        val number = (all.first { (it["supplier"] as Map<*, *>)["id"] == one.toString() }["invoice"] as Map<*, *>)["number"] as String
        assertEquals(1, ids("q" to number.lowercase()).size)
        val byAmount =
            d.reader
                .get(withholdings, "sort" to "amount")
                .read<List<Any>>("$.items[*].amount")
                .map { it.long()!! }
        assertEquals(byAmount.sorted(), byAmount)
        val byDue = d.reader.get(withholdings, "sort" to "-dueDate").read<List<String>>("$.items[*].dueDate")
        assertEquals(byDue.sortedDescending(), byDue)
        d.reader.get(withholdings, "sort" to "supplier").refused(400, "SORT_FIELD_INVALID")
        val narrowed = d.reader.get(withholdings, "status" to "ANULADA")
        assertEquals(2L, narrowed.read<Any>("$.summary.pendingCount").long(), "the summary counts every pending withholding")
        assertNotNull(oldPayment)
    }

    @Test
    fun `TC-PAY-016-04 invalid parameters`() {
        val d = desk()
        listOf("month" to "2026-13", "month" to "2026-1", "status" to "X", "overdue" to "1", "supplierId" to "x", "foo" to "1").forEach {
            val refused = d.reader.get(withholdings, it).refused(400, "QUERY_PARAM_INVALID")
            assertEquals(it.first, refused.read<String>("$.params.param"))
        }
        d.reader.get(withholdings, "size" to "201").refused(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-PAY-016-05 another company's withholdings and a user without payment read`() {
        val a = desk()
        val b = desk()
        a.withheld(a.isrSupplier())
        b.withheld(b.isrSupplier())
        assertEquals(
            1,
            b.reader
                .get(withholdings)
                .read<List<Any>>("$.items")
                .size,
        )
        a.person(INV_READ).get(withholdings).andExpect(status().isForbidden)
        assertEquals(
            1,
            a.reader
                .get(withholdings)
                .read<List<Any>>("$.items")
                .size,
        )
    }

    // ---- UC-PAY-017 ------------------------------------------------------------------------------------------------------------

    private fun PaymentDesk.firstWithholding(payment: String): Map<String, Any?> =
        reader.get(withholdings, "q" to paymentNumber(payment)).read<List<Map<String, Any?>>>("$.items").single()

    private fun PaymentDesk.paymentNumber(payment: String): String = reader.get("$PAYMENTS/$payment").read("$.number")

    private fun certificate(
        by: TestClient,
        id: String,
        version: Long,
        number: String?,
        date: String?,
    ) = by.patch(
        "$withholdings/$id",
        """{"certificateNumber":${number?.let { "\"$it\"" }},"certificateDate":${date?.let { "\"$it\"" }}}""",
        "\"$version\"",
    )

    @Test
    fun `TC-PAY-017-02 set, change and clear the certificate, which a paid withholding accepts too`() {
        val d = desk()
        val payment = d.withheld(d.isrSupplier())
        val accountant = d.accountant()
        val row = d.firstWithholding(payment)
        val id = row["id"] as String
        val today = d.c.today().toString()
        val set = certificate(accountant, id, 1, "ISR-2026-001", today).andExpect(status().isOk)
        assertEquals("ISR-2026-001", set.read<String>("$.certificateNumber"))
        assertEquals("PENDIENTE_SAT", set.read<String>("$.status"))
        assertEquals(2L, set.read<Any>("$.version").long())
        val changed = certificate(accountant, id, 2, "ISR-2026-002", today).andExpect(status().isOk)
        assertEquals("ISR-2026-002", changed.read<String>("$.certificateNumber"))
        val cleared = certificate(accountant, id, 3, null, null).andExpect(status().isOk)
        assertNull(cleared.read<Any?>("$.certificateNumber"))
        assertNull(cleared.read<Any?>("$.certificateDate"))
        val events = d.c.query("SELECT count(*) AS n FROM audit_event WHERE action = 'isr_withholding.update' AND entity_id = ?::uuid", id)
        assertEquals(3L, events.single()["n"].long())
        // The certificate of a withholding already in a payment to SAT is tested with that payment (stage 3).
    }

    @Test
    fun `TC-PAY-017-03 refusals`() {
        val d = desk()
        val payment = d.withheld(d.isrSupplier())
        val accountant = d.accountant()
        val row = d.firstWithholding(payment)
        val id = row["id"] as String
        val today = d.c.today()
        certificate(d.treasurer, id, 1, "ISR-1", today.toString()).andExpect(status().isForbidden)
        d.treasurer.patch("$withholdings/$id", "{}").andExpect(status().isForbidden) // E1 before the body and the version
        // The use case's second precondition: the update code alone does not read the payment.
        d.person("isr_withholding.update").patch("$withholdings/$id", "{}").andExpect(status().isForbidden)
        val noMatch = accountant.patch("$withholdings/$id", """{"certificateNumber":"ISR-1","certificateDate":"$today"}""")
        noMatch.andExpect(status().`is`(428))
        certificate(accountant, id, 0, "ISR-1", today.toString()).andExpect(status().`is`(412))
        listOf(
            """{"certificateNumber":"ISR-1"}""",
            """{"certificateNumber":"ISR-1","certificateDate":"${today.plusDays(1)}"}""",
            """{"certificateNumber":"ISR-1","certificateDate":"${today.minusDays(5)}"}""",
            """{"certificateNumber":"${"X".repeat(41)}","certificateDate":"$today"}""",
            """{"certificateNumber":"ISR-1","certificateDate":"$today","status":"PAGADA_SAT"}""",
        ).forEach { accountant.patch("$withholdings/$id", it, "\"1\"").andExpect(status().isBadRequest) }
        assertEquals(
            1L,
            d.c
                .query("SELECT version FROM isr_withholding WHERE id = ?::uuid", id)
                .single()["version"]
                .long(),
        )
        accountant
            .patch("$withholdings/${UUID.randomUUID()}", """{"certificateNumber":null,"certificateDate":null}""", "\"1\"")
            .andExpect(status().isNotFound)
        // An annulled withholding changes no more.
        d.void(payment).andExpect(status().isOk)
        val version =
            d.reader
                .get(withholdings, "status" to "ANULADA")
                .read<List<Any>>("$.items[*].version")
                .single()
                .long()!!
        certificate(accountant, id, version, "ISR-1", today.toString()).refused(409, "PAY_WITHHOLDING_STATUS_INVALID")
    }

    @Test
    fun `TC-PAY-017-04 the database freezes everything but the certificate and the state`() {
        val d = desk()
        val payment = d.withheld(d.isrSupplier())
        assertTrue(d.c.ownerError("UPDATE isr_withholding SET base = 1 WHERE source_id = '$payment'") != null)
        assertTrue(d.c.ownerError("UPDATE isr_withholding SET due_date = '2020-01-01' WHERE source_id = '$payment'") != null)
        assertTrue(
            d.c.ownerError("UPDATE isr_withholding SET status = 'ANULADA' WHERE source_id = '$payment'") != null,
            "only with the void",
        )
        assertTrue(
            d.c.ownerError("UPDATE isr_withholding SET status = 'PAGADA_SAT', version = version + 1 WHERE source_id = '$payment'") != null,
            "a state that names no payment to SAT",
        )
        assertTrue(d.c.ownerError("UPDATE isr_withholding SET status = 'ANULADA' WHERE source_id = '$payment'") != null, "the version")
    }
}
