package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** Slice 15b stage 2 (BR-POS-011; c-40, D2): a sale received by card or on a bank account carries its payment reference. */
class SalePaymentReferenceApiTest : SaleTestBase() {
    @Test
    fun `TC-SAL-003-70 the payment reference of a card or bank sale`() {
        val c = company()
        c.role("CARD_RECEIVABLES", com.bbacore.integrations.pos.PosDesk.CARD)
        val card = { reference: String? ->
            """"receivedIn":{"kind":"CARD"${reference?.let { ""","reference":$it""" } ?: ""}}"""
        }
        val bank = { reference: String? ->
            """"receivedIn":{"kind":"BANK_ACCOUNT","bankAccountId":"${c.bank}"${reference?.let { ""","reference":$it""" } ?: ""}}"""
        }

        fun refused(
            extra: String,
            code: String,
        ) = c
            .issue(c.cash(extra = extra))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("receivedIn.reference" to code), it.fieldErrors()) }
        val before = c.counter("VTA")
        refused(card(null), "REQUIRED")
        refused(card("null"), "REQUIRED")
        refused(card("\"   \""), "REQUIRED")
        refused(card("\"${"9".repeat(31)}\""), "TOO_LONG").also { assertEquals(30, it.read<Number>("$.fieldErrors[0].params.max")) }
        refused(card("\"VOU_1\""), "INVALID_FORMAT")
        refused(card("\"VOU\\n1\""), "INVALID_FORMAT")
        refused(card("123456"), "INVALID_FORMAT")
        refused(bank(null), "REQUIRED")
        refused(""""receivedIn":{"kind":"CASH","reference":"VOU-1"}""", "NOT_ALLOWED_VALUE")
        assertEquals(before, c.counter("VTA"), "a refusal takes no number")

        // Trimmed and stored; the answer, the page and the list carry it.
        val carded = c.issue(c.cash(extra = card("\" VOU 4471/88 \""))).andExpect(status().isCreated)
        val id = carded.read<String>("$.id")
        assertEquals("VOU 4471/88", carded.read("$.paymentReference"))
        assertEquals("VOU 4471/88", c.sale(id).read("$.paymentReference"))
        val banked = c.issue(c.cash(extra = bank("\"TRF-2026-11-001\""))).andExpect(status().isCreated)
        assertEquals("TRF-2026-11-001", banked.read("$.paymentReference"))
        val cash = c.issue(c.cash()).andExpect(status().isCreated)
        assertNull(cash.read<Any?>("$.paymentReference"))
        val stored = c.query("SELECT payment_reference FROM sale WHERE id = ?", UUID.fromString(id)).single()
        assertEquals("VOU 4471/88", stored["payment_reference"])
        val event = auditEvents(c.tenant, "sale.issue").single { it.entityId == UUID.fromString(id) }
        assertTrue(event.after.orEmpty().contains("VOU 4471/88"), event.after)

        // The database, whoever writes: a new card sale with no reference; a cash sale with one; a reference changed.
        val copy = { reference: String, from: String ->
            "INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, receiver_id_kind, receiver_name, sale_date, due_date, " +
                "stock_date, branch_id, condition, received_in, cash_session_id, payment_reference, debit_account_id, vat_exempt, " +
                "vat_rate_bp, subtotal, discount, total, base_total, vat_total, goods_base, services_base, line_count, entry_id, " +
                "created_by) SELECT '${UUID.randomUUID()}', tenant_id, 'VTA-${c.today().year}-99${(1000..9999).random()}', " +
                "customer_id, receiver_nit, receiver_id_kind, receiver_name, sale_date, due_date, stock_date, branch_id, condition, " +
                "received_in, cash_session_id, $reference, debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, total, " +
                "base_total, vat_total, goods_base, services_base, line_count, '${UUID.randomUUID()}', created_by FROM sale " +
                "WHERE id = '$from'"
        }
        c.ownerError(copy("NULL", id)).also { assertTrue(it!!.contains("BR-POS-011"), it) }
        c.ownerError(copy("'VOU-1'", cash.read("$.id"))).also { assertTrue(it!!.contains("sale_payment_reference_ck"), it) }
        c.ownerError(copy("'VOU_1'", id)).also { assertTrue(it!!.contains("sale_payment_reference_ck"), it) }
        c.ownerError("UPDATE sale SET payment_reference = 'OTRA' WHERE id = '$id'").also { assertTrue(it != null) }
        assertEquals("VOU 4471/88", c.sale(id).read("$.paymentReference"))
    }
}
