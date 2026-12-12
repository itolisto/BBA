package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Slice 14f stage 1 (BR-SAL-035, BR-SAL-017 and BR-SAL-019 as revised): the IVA a withholding agent customer withholds, recorded at
 * the receipt (UC-SAL-009 E14..E16), freed by the receipt's void (UC-SAL-010) and by a cheque's return (UC-SAL-011), and refused back
 * at the return's void beside a newer one (UC-SAL-012 E12). The clock is noon of 2026-11-26 in Guatemala.
 */
class ReceiptVatWithholdingApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    private fun returns(c: SalesCompany): Returns = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }

    /** A credit customer marked a withholding agent (BR-CLI-017), as the owner role. */
    private fun agent(c: SalesCompany): UUID =
        c.customer().also { c.owner("UPDATE customer SET vat_withholding_agent = true, version = version + 1 WHERE id = '$it'") }

    private fun vatOf(
        c: SalesCompany,
        sale: String,
    ): Long = c.query("SELECT vat_total FROM sale WHERE id = ?::uuid", sale).single()["vat_total"].long()

    /** An application's body; with [withheld] its withholding and certificate. */
    private fun application(
        sale: String,
        amount: Long,
        withheld: Long? = null,
        certificate: String = "CR-0001",
        date: LocalDate = LocalDate.of(2026, 11, 26),
        extra: String = "",
    ): String =
        """{"saleId":"$sale","amount":$amount""" +
            (
                withheld?.let {
                    ""","vatWithheld":{"amount":$it,"certificateNumber":"$certificate","certificateDate":"$date"$extra}"""
                } ?: ""
            ) + "}"

    /** A receipt's body of the [applications]' bodies: cash at the first branch, or a cheque into the company's bank account. */
    private fun body(
        c: SalesCompany,
        customer: UUID,
        amount: Long,
        applications: List<String>,
        cheque: Boolean = false,
        date: LocalDate = c.today(),
    ): String =
        """{"customerId":"$customer","receiptDate":"$date",""" +
            (
                if (cheque) {
                    """"form":"CHEQUE","bankAccountId":"${c.bank}","reference":"CHQ-${(100_000..999_999).random()}","""
                } else {
                    """"form":"EFECTIVO","branchId":"${c.b1}","""
                }
            ) + """"amount":$amount,"applications":[${applications.joinToString(",")}]}"""

    private fun entryOf(
        c: SalesCompany,
        receipt: String,
    ): Map<String, Any?> =
        c
            .query(
                "SELECT id, total, line_count FROM journal_entry WHERE document_type = 'RECEIPT' AND document_id = ?::uuid",
                receipt,
            ).single()

    /** The lines of an entry as (code, debit, credit). */
    private fun lines(
        c: SalesCompany,
        entry: Any?,
    ): List<Triple<String, Long, Long>> = c.entryLines(entry).map { Triple(it["code"] as String, it["debit"].long(), it["credit"].long()) }

    @Test
    fun `TC-SAL-009-23 a withholding agent's receipt records the IVA withheld (BR-SAL-035)`() {
        val c = company()
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        val d = desk(c)
        val customer = agent(c)
        val sale = d.sale(300_000, customer = customer)
        val vat = vatOf(c, sale)
        assertTrue(vat > 4_000, "the sale's IVA: $vat")
        val before = c.balance(customer)
        val answer =
            d
                .record(body(c, customer, 296_000, listOf(application(sale, 300_000, withheld = 4_000, certificate = " CR-77 "))))
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.amount").value(296_000))
                .andExpect(jsonPath("$.vatWithheld").value(4_000))
                .andExpect(jsonPath("$.applications[0].amount").value(300_000))
                .andExpect(jsonPath("$.applications[0].vatWithheld.amount").value(4_000))
                .andExpect(jsonPath("$.applications[0].vatWithheld.certificateNumber").value("CR-77"))
                .andExpect(jsonPath("$.applications[0].vatWithheld.certificateDate").value("2026-11-26"))
                .andExpect(jsonPath("$.applications[0].sale.balance").value(0))
        val id = answer.read<String>("$.id")
        // The entry: line 1 the money on the cash account, line 2 the IVA withheld on the role's account, line 3 the sale's receivables.
        val entry = entryOf(c, id)
        assertEquals(300_000L, entry["total"].long())
        assertEquals(
            listOf(
                Triple(Codes.CASH, 296_000L, 0L),
                Triple("112020106", 4_000L, 0L),
                Triple(Codes.RECEIVABLES, 0L, 300_000L),
            ),
            lines(c, entry["id"]),
        )
        val stored =
            c.query("SELECT vat_withheld, vat_withheld_account_id FROM receipt WHERE id = ?::uuid", id).single()
        assertEquals(4_000L, stored["vat_withheld"].long())
        assertEquals(c.account("112020106"), stored["vat_withheld_account_id"])
        // The sale is collected in full and the customer's balance falls by the applications' sum (C-005).
        assertEquals(0L, d.saleBalance(sale))
        assertEquals(before - 300_000, c.balance(customer))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        // A receipt without a withholding is unchanged: one debit, one credit.
        val plain = d.sale(100_000, customer = customer)
        val other = d.recorded(d.body(listOf(plain to 100_000L), customer = customer))
        assertEquals(listOf(Triple(Codes.CASH, 100_000L, 0L), Triple(Codes.RECEIVABLES, 0L, 100_000L)), lines(c, entryOf(c, other)["id"]))
        d.receipt(other).andExpect(jsonPath("$.vatWithheld").value(0)).andExpect(jsonPath("$.applications[0].vatWithheld").doesNotExist())
        // The statement of account credits the applications' sum.
        val statement =
            signedIn(c.tenant, SALE_READ, RECEIPT_READ)
                .get("/api/v1/customers/$customer/account-statement", "from" to "2026-11-01", "to" to "2026-11-26")
                .andExpect(status().isOk)
        assertEquals(0L, statement.read<Number>("$.closingBalance").toLong())
        assertTrue(
            statement.read<List<Number>>("$.movements[?(@.number == '${answer.read<String>("$.number")}')].credit").single().toLong() ==
                300_000L,
        )
        // The audit event names the withholding and its certificate.
        val event = auditEvents(c.tenant, "receipt.record").first { it.entityId == UUID.fromString(id) }
        for (field in listOf("\"vatWithheld\": 4000", "\"certificateNumber\": \"CR-77\"", "\"certificateDate\": \"2026-11-26\"")) {
            assertTrue(event.after!!.contains(field), "$field in ${event.after}")
        }
    }

    @Test
    fun `TC-SAL-009-24 what a withholding refuses (E2, E3, E5, E8, E14, E16)`() {
        val c = company()
        val d = desk(c)
        val customer = agent(c)
        val sale = d.sale(300_000, customer = customer)
        val vat = vatOf(c, sale)
        val count = d.receiptCount()
        // E8: the role names no account yet.
        d
            .record(body(c, customer, 296_000, listOf(application(sale, 300_000, withheld = 4_000))))
            .expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("VAT_WITHHELD_RECEIVED"))
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        // E14: a customer that is not a withholding agent.
        val notAgent = d.sale(300_000)
        d
            .record(body(c, c.credit, 296_000, listOf(application(notAgent, 300_000, withheld = 4_000))))
            .expectError(422, "SAL_VAT_WITHHOLDING_NOT_AGENT")
        // E14 (the security review of 2026-12-11): a mark set through the API sends the customer back to its approval round
        // (BR-CLI-004), and until a second person approves it no receipt withholds.
        val marked = c.customer()
        val markedSale = d.sale(300_000, customer = marked)
        val version = c.query("SELECT version FROM customer WHERE id = ?", marked).single()["version"].long()
        signedIn(c.tenant, "customer.read", "customer.update")
            .patch("/api/v1/customers/$marked", """{"vatWithholdingAgent":true}""", "\"$version\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("PENDIENTE_VALIDACION"))
        d
            .record(body(c, marked, 296_000, listOf(application(markedSale, 300_000, withheld = 4_000))))
            .expectError(422, "SAL_VAT_WITHHOLDING_NOT_AGENT")
            .andExpect(jsonPath("$.params.status").value("PENDIENTE_VALIDACION"))
        // E16:above the IVA agents' rate in force times the sale's IVA, half up (15 %; the security review of 2026-12-11), and so
        // above the whole IVA too.
        val cap = (vat * 1_500 + 5_000) / 10_000
        for (withheld in listOf(cap + 1, vat)) {
            d
                .record(body(c, customer, 300_000 - withheld, listOf(application(sale, 300_000, withheld = withheld))))
                .expectError(422, "SAL_VAT_WITHHOLDING_ABOVE_RATE")
                .andExpect(jsonPath("$.params.line").value(1))
                .andExpect(jsonPath("$.params.vat").value(vat))
                .andExpect(jsonPath("$.params.rateBp").value(1_500))
                .andExpect(jsonPath("$.params.max").value(cap))
        }
        // E5: the money received plus the IVA withheld is the applications' sum.
        d
            .record(body(c, customer, 300_000, listOf(application(sale, 300_000, withheld = 4_000))))
            .expectError(422, "SAL_RECEIPT_UNAPPLIED")
            .andExpect(jsonPath("$.params.amount").value(300_000))
            .andExpect(jsonPath("$.params.applied").value(300_000))
            .andExpect(jsonPath("$.params.vatWithheld").value(4_000))
        // E3: a certificate dated before its sale.
        val early =
            d
                .record(body(c, customer, 296_000, listOf(application(sale, 300_000, withheld = 4_000, date = LocalDate.of(2026, 11, 25)))))
                .andExpect(status().isBadRequest)
        assertEquals(setOf("applications[0].vatWithheld.certificateDate" to "OUT_OF_RANGE"), early.fieldErrors())
        assertEquals("2026-11-26", early.read<String>("$.fieldErrors[0].params.min"))
        // E2: after the receipt, above the applied amount, without a certificate, an unknown field.
        val late = d.sale(300_000, customer = customer, date = LocalDate.of(2026, 11, 22))
        assertEquals(
            setOf("applications[0].vatWithheld.certificateDate" to "OUT_OF_RANGE"),
            d
                .record(
                    body(
                        c,
                        customer,
                        296_000,
                        listOf(application(late, 300_000, withheld = 4_000, date = LocalDate.of(2026, 11, 25))),
                        date = LocalDate.of(2026, 11, 24),
                    ),
                ).andExpect(status().isBadRequest)
                .fieldErrors(),
        )
        assertEquals(
            setOf("applications[0].vatWithheld.amount" to "OUT_OF_RANGE"),
            d
                .record(
                    body(c, customer, 1, listOf(application(sale, 1_000, withheld = 1_001))),
                ).andExpect(status().isBadRequest)
                .fieldErrors(),
        )
        assertEquals(
            setOf("applications[0].vatWithheld.certificateNumber" to "REQUIRED"),
            d
                .record(
                    body(
                        c,
                        customer,
                        296_000,
                        listOf("""{"saleId":"$sale","amount":300000,"vatWithheld":{"amount":4000,"certificateDate":"2026-11-26"}}"""),
                    ),
                ).andExpect(status().isBadRequest)
                .fieldErrors(),
        )
        assertEquals(
            setOf("applications[0].vatWithheld.rate" to "UNKNOWN_FIELD"),
            d
                .record(body(c, customer, 296_000, listOf(application(sale, 300_000, withheld = 4_000, extra = ""","rate":15"""))))
                .andExpect(status().isBadRequest)
                .fieldErrors(),
        )
        assertEquals(count, d.receiptCount(), "no refusal saved a receipt")
        // The same receipt within the bounds is recorded: IVA withheld up to the cap (the suggestion's amount at most).
        d.record(body(c, customer, 300_000 - cap, listOf(application(sale, 300_000, withheld = cap)))).andExpect(status().isCreated)
    }

    @Test
    fun `TC-SAL-009-25 one live withholding per sale, partial receipts around it (E15)`() {
        val c = company()
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        val d = desk(c)
        val customer = agent(c)
        val sale = d.sale(300_000, customer = customer)
        val first = d.recorded(body(c, customer, 96_000, listOf(application(sale, 100_000, withheld = 4_000))))
        val number = d.receipt(first).read<String>("$.number")
        d
            .record(body(c, customer, 199_000, listOf(application(sale, 200_000, withheld = 1_000, certificate = "CR-2"))))
            .expectError(409, "SAL_VAT_WITHHOLDING_TAKEN")
            .andExpect(jsonPath("$.params.line").value(1))
            .andExpect(jsonPath("$.params.receiptId").value(first))
            .andExpect(jsonPath("$.params.receipt").value(number))
        // The rest of the sale is collected without one.
        d.record(body(c, customer, 200_000, listOf(application(sale, 200_000)))).andExpect(status().isCreated)
        assertEquals(0L, d.saleBalance(sale))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-010-12 a receipt's void frees its withholding`() {
        val c = company()
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        val d = desk(c)
        val customer = agent(c)
        val sale = d.sale(300_000, customer = customer)
        val receipt = d.recorded(body(c, customer, 96_000, listOf(application(sale, 100_000, withheld = 4_000))))
        val balance = c.balance(customer)
        d.void(receipt).andExpect(status().isOk)
        assertEquals(balance + 100_000, c.balance(customer), "the balance rises by the applications' sum")
        assertEquals(300_000L, d.saleBalance(sale))
        val entry = entryOf(c, receipt)
        val reversal = c.query("SELECT reversed_by FROM journal_entry WHERE id = ?", entry["id"]).single()["reversed_by"]
        assertEquals(lines(c, entry["id"]).map { Triple(it.first, it.third, it.second) }, lines(c, reversal), "the reversal mirrors it")
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        // Freed: another receipt withholds the sale's IVA.
        d.record(body(c, customer, 297_000, listOf(application(sale, 300_000, withheld = 3_000)))).andExpect(status().isCreated)
    }

    @Test
    fun `TC-SAL-011-19 a returned cheque gives back its withholding (BR-SAL-022 as revised)`() {
        val c = company()
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        val r = returns(c)
        val customer = agent(c)
        val sale = r.sale(300_000, customer = customer)
        val receipt =
            r.desk
                .record(body(c, customer, 296_000, listOf(application(sale, 300_000, withheld = 4_000)), cheque = true), by = r.treasurer)
                .andExpect(status().isCreated)
                .read<String>("$.id")
        val balance = c.balance(customer)
        r.returned(receipt)
        val stored = r.returnsOf(receipt).single()
        assertEquals(296_000L, stored["amount"].long(), "the return's amount is the money the bank took back")
        val entry = r.entryOf("RECEIPT_RETURN", stored["id"]!!)
        assertEquals(300_000L, entry["total"].long())
        assertEquals(
            listOf(
                Triple(Codes.BANK, 0L, 296_000L),
                Triple("112020106", 0L, 4_000L),
                Triple(Codes.RECEIVABLES, 300_000L, 0L),
            ),
            lines(c, entry["id"]),
        )
        assertEquals(balance + 300_000, c.balance(customer))
        assertEquals(300_000L, r.saleBalance(sale))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        assertEquals(c.balance(customer), closing(c, customer), "the statement's return row charges the applications' sum")
        // Freed: another receipt withholds the sale's IVA.
        r.desk.record(body(c, customer, 297_000, listOf(application(sale, 300_000, withheld = 3_000)))).andExpect(status().isCreated)
    }

    @Test
    fun `TC-SAL-012-13 a return's void is refused while a newer receipt withholds the sale (E12)`() {
        val c = company()
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        val r = returns(c)
        val customer = agent(c)
        val sale = r.sale(600_000, customer = customer)
        val receipt =
            r.desk
                .record(body(c, customer, 296_000, listOf(application(sale, 300_000, withheld = 4_000)), cheque = true), by = r.treasurer)
                .andExpect(status().isCreated)
                .read<String>("$.id")
        r.returned(receipt)
        val newer = r.desk.recorded(body(c, customer, 97_000, listOf(application(sale, 100_000, withheld = 3_000))))
        r
            .voidReturn(receipt)
            .expectError(409, "SAL_VAT_WITHHOLDING_TAKEN")
            .andExpect(jsonPath("$.params.receiptId").value(newer))
        assertEquals("DEVUELTO", r.status(receipt))
        // Once the newer receipt is voided, the return's void goes through.
        r.desk.void(newer).andExpect(status().isOk)
        r.voidReturn(receipt).andExpect(status().isOk)
        assertEquals("CONTABILIZADO", r.status(receipt))
        assertEquals(300_000L, r.saleBalance(sale))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        assertEquals(c.balance(customer), closing(c, customer), "the statement's return-void row credits the applications' sum")
    }

    private fun closing(
        c: SalesCompany,
        customer: UUID,
    ): Long =
        signedIn(c.tenant, SALE_READ, RECEIPT_READ)
            .get("/api/v1/customers/$customer/account-statement", "from" to "2026-11-01", "to" to "2026-11-26")
            .andExpect(status().isOk)
            .read<Number>("$.closingBalance")
            .toLong()
}
