package com.bbacore.integrations.sal

import com.bbacore.integrations.pos.PosDesk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** Slice 15b stage 3 (BR-POS-012; c-92 a): a cash sale paid part in Caja and part by card (UC-SAL-003 A15, E27). */
class SaleMixedPaymentApiTest : SaleTestBase() {
    private fun mixed(
        cash: Any?,
        card: Any?,
        reference: String? = "\"VOU-71\"",
        more: String = "",
    ): String {
        val parts =
            listOfNotNull(
                cash?.let { """"cashAmount":$it""" },
                card?.let { """"cardAmount":$it""" },
                reference?.let { """"reference":$it""" },
            )
        return """"receivedIn":{"kind":"MIXED"${parts.joinToString("") { ",$it" }}$more}"""
    }

    private fun SalesCompany.withCard() = also { role("CARD_RECEIVABLES", PosDesk.CARD) }

    private fun SalesCompany.sessionOf() = openSessionOf(accountant)!!["id"].toString()

    @Test
    fun `TC-SAL-003-71 a mixed sale - cash and card, its entry and the session's figures`() {
        val c = company().withCard()
        val line = c.line(c.service, 1_000, 10_000)
        val answer = c.issue(c.cash(listOf(line), extra = mixed(6_000, 4_000))).andExpect(status().isCreated)
        val id = answer.read<String>("$.id")
        assertEquals("MIXED", answer.read("$.receivedIn.kind"))
        assertEquals(6_000, answer.read<Number>("$.receivedIn.cashAmount").toInt())
        assertEquals(4_000, answer.read<Number>("$.receivedIn.cardAmount").toInt())
        assertEquals("VOU-71", answer.read("$.paymentReference"))
        assertNull(answer.read<Any?>("$.cashTendered"))
        assertEquals(c.sessionOf(), answer.read("$.cashSession.id"))
        // Line 1 the cash part on the CASH role's account, line 2 the card part on CARD_RECEIVABLES's, then the credits as ever.
        val entry = c.entries(id).single { it["document_purpose"] == "MAIN" }
        val lines = c.entryLines(entry["id"])
        assertEquals(
            listOf(Codes.CASH to 6_000L, PosDesk.CARD to 4_000L),
            lines.take(2).map {
                it["code"] to
                    (it["debit"] as Number).toLong()
            },
        )
        assertEquals(10_000L, lines.sumOf { (it["credit"] as Number).toLong() })
        assertEquals(
            "Cobro tarjeta pendiente de liquidación",
            c.query("SELECT description FROM journal_entry_line WHERE entry_id = ? AND line_no = 2", entry["id"]).single()["description"],
        )
        // The session counts the cash part in its expected cash and the card part apart; its sales list shows both.
        val reader = signedIn(c.tenant, "cash.read", "sale.read")
        val session = reader.get("$CASH_SESSIONS/${c.sessionOf()}")
        assertEquals(6_000, session.read<Number>("$.cashSales").toInt())
        assertEquals(4_000, session.read<Number>("$.cardSales").toInt())
        assertEquals(6_000, session.read<Number>("$.expectedCash").toInt())
        assertEquals(listOf("MIXED"), session.read<List<String>>("$.sales[?(@.id=='$id')].receivedIn"))
        assertEquals(listOf(6_000), session.read<List<Number>>("$.sales[?(@.id=='$id')].cashAmount").map { it.toInt() })
        assertEquals(listOf(4_000), session.read<List<Number>>("$.sales[?(@.id=='$id')].cardAmount").map { it.toInt() })
        // The page and the audit.
        assertEquals(6_000, c.sale(id).read<Number>("$.receivedIn.cashAmount").toInt())
        val event = auditEvents(c.tenant, "sale.issue").single { it.entityId == UUID.fromString(id) }
        assertTrue(event.after.orEmpty().contains("\"receivedIn\": \"MIXED\""), event.after)
        assertTrue(event.after.orEmpty().contains("\"cardAmount\": 4000"), event.after)
        // Its void while the session is open takes both parts out of the session's figures.
        c.void(id).andExpect(status().isOk)
        val after = reader.get("$CASH_SESSIONS/${c.sessionOf()}")
        assertEquals(0, after.read<Number>("$.cashSales").toInt())
        assertEquals(0, after.read<Number>("$.cardSales").toInt())
        // Another, voided after the close: the close froze both parts, and the list marks it.
        val late = c.issued(c.cash(listOf(line), extra = mixed(2_500, 7_500)))
        val sessionId = c.sessionOf()
        val version = reader.get("$CASH_SESSIONS/$sessionId").read<Number>("$.version").toLong()
        c.accountant
            .post("$CASH_SESSIONS/$sessionId/close", """{"countedCash":2500,"expectedCash":2500}""", ifMatch(version) + key())
            .andExpect(status().isOk)
        val closed = reader.get("$CASH_SESSIONS/$sessionId")
        assertEquals(2_500, closed.read<Number>("$.cashSales").toInt())
        assertEquals(7_500, closed.read<Number>("$.cardSales").toInt())
        c.void(late).andExpect(status().isOk)
        val voided = reader.get("$CASH_SESSIONS/$sessionId")
        assertEquals(2_500, voided.read<Number>("$.cashSales").toInt(), "a closed session keeps its frozen figures")
        assertEquals(listOf(true), voided.read<List<Boolean>>("$.sales[?(@.id=='$late')].voidedAfterClose"))
    }

    @Test
    fun `TC-SAL-003-72 a mixed sale's refusals`() {
        val c = company().withCard()
        val line = c.line(c.service, 1_000, 10_000)
        val before = c.counter("VTA")

        fun refused(
            extra: String,
            vararg expected: Pair<String, String>,
        ) = c
            .issue(c.cash(listOf(line), extra = extra))
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(expected.toSet(), it.fieldErrors()) }
        refused(mixed(0, 10_000), "receivedIn.cashAmount" to "OUT_OF_RANGE")
        refused(mixed(10_000, 0), "receivedIn.cardAmount" to "OUT_OF_RANGE")
        refused(mixed(null, null), "receivedIn.cashAmount" to "REQUIRED", "receivedIn.cardAmount" to "REQUIRED")
        refused(mixed("\"60\"", 4_000), "receivedIn.cashAmount" to "INVALID_FORMAT")
        refused(mixed(6_000, 4_000, reference = null), "receivedIn.reference" to "REQUIRED")
        refused(mixed(0, 4_000, reference = null), "receivedIn.cashAmount" to "OUT_OF_RANGE", "receivedIn.reference" to "REQUIRED")
        refused(
            mixed(6_000, 4_000, more = ""","bankAccountId":"${c.bank}""""),
            "receivedIn.bankAccountId" to "NOT_ALLOWED_VALUE",
        )
        refused(""""receivedIn":{"kind":"CASH","cashAmount":6000}""", "receivedIn.cashAmount" to "NOT_ALLOWED_VALUE")
        refused(""""receivedIn":{"kind":"CARD","cardAmount":6000,"reference":"V-1"}""", "receivedIn.cardAmount" to "NOT_ALLOWED_VALUE")
        refused(mixed(6_000, 4_000) + ""","cashTendered":20000""", "cashTendered" to "NOT_ALLOWED_VALUE")
        // E27: the parts off the total by a cent either way; no change.
        for ((cash, card) in listOf(6_000 to 3_999, 6_001 to 4_000)) {
            c
                .issue(c.cash(listOf(line), extra = mixed(cash, card)))
                .expectError(422, "SAL_MIXED_SUM_MISMATCH")
                .andExpect(jsonPath("$.params.total").value(10_000))
                .andExpect(jsonPath("$.params.cashAmount").value(cash))
                .andExpect(jsonPath("$.params.cardAmount").value(card))
        }
        // E10: the card part's role missing.
        c.role("CARD_RECEIVABLES", null)
        c
            .issue(c.cash(listOf(line), extra = mixed(6_000, 4_000)))
            .expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("CARD_RECEIVABLES"))
        // E18: a mixed sale is counted in a session, so it needs cash.operate.
        c.role("CARD_RECEIVABLES", PosDesk.CARD)
        val noCash = signedIn(c.tenant, SALE_CREATE, SALE_READ, "customer.read")
        noCash
            .post(SALES, c.cash(listOf(line), extra = mixed(6_000, 4_000)), key())
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("cash.operate"))
        assertEquals(before, c.counter("VTA"), "a refusal takes no number")
    }

    @Test
    fun `TC-SAL-003-73 a SOCIO's mixed sale takes its segment discount`() {
        val c = company().withCard()
        val member = c.customer(limit = 0, associate = true)
        val line = c.line(c.service, 1_000, 10_010)
        // 10 010 at 5 % is 501: the total is 9 509, so the parts add up to that, not to the list total.
        c
            .issue(c.cash(listOf(line), customer = member, extra = mixed(5_000, 5_010)))
            .expectError(422, "SAL_MIXED_SUM_MISMATCH")
            .andExpect(jsonPath("$.params.total").value(9_509))
        val sale = c.issue(c.cash(listOf(line), customer = member, extra = mixed(5_000, 4_509))).andExpect(status().isCreated)
        assertEquals("SEGMENT", sale.read("$.discountKind"))
        assertEquals(501, sale.read<Number>("$.discount").toInt())
        assertEquals(9_509, sale.read<Number>("$.total").toInt())
        assertEquals(c.sessionOf(), sale.read("$.cashSession.id"))
    }

    @Test
    fun `TC-SAL-003-74 the database keeps a mixed sale's shape, whoever writes`() {
        val c = company().withCard()
        val line = c.line(c.service, 1_000, 10_000)
        val id = c.issued(c.cash(listOf(line), extra = mixed(6_000, 4_000)))
        val cash = c.issued(c.cash(listOf(line)))
        val copy = { from: String, receivedIn: String, cashAmount: String, cardAmount: String, reference: String ->
            "INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, receiver_id_kind, receiver_name, sale_date, due_date, " +
                "stock_date, branch_id, condition, received_in, cash_session_id, cash_amount, card_amount, payment_reference, " +
                "debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, total, base_total, vat_total, goods_base, services_base, " +
                "line_count, entry_id, created_by) SELECT '${UUID.randomUUID()}', tenant_id, " +
                "'VTA-${c.today().year}-98${(1000..9999).random()}', customer_id, receiver_nit, receiver_id_kind, receiver_name, " +
                "sale_date, due_date, stock_date, branch_id, condition, $receivedIn, cash_session_id, $cashAmount, $cardAmount, " +
                "$reference, debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, total, base_total, vat_total, goods_base, " +
                "services_base, line_count, entry_id, created_by FROM sale WHERE id = '$from'"
        }

        fun refusedWith(
            sql: String,
            text: String,
        ) = c.ownerError(sql).also { assertTrue(it != null && it.contains(text), it) }
        // The parts: off the total, a zero part, parts on a Caja sale.
        refusedWith(copy(id, "received_in", "6000", "3999", "payment_reference"), "sale_mixed_payment_ck")
        refusedWith(copy(id, "received_in", "0", "10000", "payment_reference"), "sale_mixed_payment_ck")
        refusedWith(copy(cash, "received_in", "6000", "4000", "payment_reference"), "sale_mixed_payment_ck")
        // A mixed sale with no reference (BR-POS-011), one on a Caja sale's entry whose line 2 is no card debit (BR-POS-012).
        refusedWith(copy(id, "received_in", "cash_amount", "card_amount", "NULL"), "BR-POS-011")
        refusedWith(copy(cash, "'MIXED'", "6000", "4000", "'VOU-1'"), "card part debits the account the CARD_RECEIVABLES role names")

        // A mixed sale's entry debits its cash part on line 1 and its card part on line 2 (BR-POS-012, checked at commit): a copy of
        // the sale with an entry of its own passes, and the same copy whose entry swaps the two debits is refused.
        fun withEntry(swapped: Boolean): Array<String> {
            val sale = UUID.randomUUID()
            val entry = UUID.randomUUID()
            val number = "VTA-${c.today().year}-97${(1000..9999).random()}"
            val source = c.entries(id).single { it["document_purpose"] == "MAIN" }["id"]
            val ve = (c.counter("VE") ?: 0) + 1
            val debit = if (swapped) "CASE line_no WHEN 1 THEN 4000 WHEN 2 THEN 6000 ELSE debit END" else "debit"
            return arrayOf(
                "UPDATE number_sequence SET last_value = last_value + 1 " +
                    "WHERE type = 'VE' AND year = ${c.today().year}",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency, " +
                    "total, line_count, reference, document_type, document_id, document_purpose, document_date, partner_kind, " +
                    "partner_id, created_at, created_by, updated_at, updated_by) SELECT '$entry', tenant_id, " +
                    "'VE-${c.today().year}-${"%06d".format(ve)}', type, origin, entry_date, period_id, concept, status, currency, total, " +
                    "line_count, '$number', document_type, '$sale', document_purpose, document_date, partner_kind, partner_id, " +
                    "created_at, created_by, updated_at, updated_by FROM journal_entry WHERE id = '$source'",
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, description, debit, credit, branch_id, " +
                    "cost_center_id, business_line_id, project_id) SELECT tenant_id, '$entry', line_no, account_id, description, $debit, " +
                    "credit, branch_id, cost_center_id, business_line_id, project_id FROM journal_entry_line WHERE entry_id = '$source'",
                "INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, receiver_id_kind, receiver_name, sale_date, " +
                    "due_date, stock_date, branch_id, condition, received_in, cash_session_id, cash_amount, card_amount, " +
                    "payment_reference, debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, total, base_total, vat_total, " +
                    "goods_base, services_base, line_count, entry_id, created_by) SELECT '$sale', tenant_id, '$number', customer_id, " +
                    "receiver_nit, receiver_id_kind, receiver_name, sale_date, due_date, stock_date, branch_id, condition, received_in, " +
                    "cash_session_id, cash_amount, card_amount, payment_reference, debit_account_id, vat_exempt, vat_rate_bp, subtotal, " +
                    "discount, total, base_total, vat_total, goods_base, services_base, line_count, '$entry', created_by " +
                    "FROM sale WHERE id = '$id'",
                "INSERT INTO sale_line (tenant_id, sale_id, line_no, product_id, product_kind, quantity, list_price, unit_price, " +
                    "discount, base, vat, cost) SELECT tenant_id, '$sale', line_no, product_id, product_kind, quantity, list_price, " +
                    "unit_price, discount, base, vat, cost FROM sale_line WHERE sale_id = '$id'",
                "INSERT INTO sale_fel_outbox (id, tenant_id, sale_id, action, next_attempt_at, created_at) VALUES " +
                    "('${UUID.randomUUID()}', '${c.tenant}', '$sale', 'CERTIFY', now(), now())",
            )
        }
        c.ownerError(*withEntry(swapped = true)).also { assertTrue(it != null && it.contains("its entry must be its own"), it) }
        assertNull(c.ownerError(*withEntry(swapped = false)))
        // The parts never change after the insert.
        assertTrue(c.ownerError("UPDATE sale SET cash_amount = 5000, card_amount = 5000 WHERE id = '$id'") != null)
        assertEquals(6_000, c.sale(id).read<Number>("$.receivedIn.cashAmount").toInt())
    }
}
