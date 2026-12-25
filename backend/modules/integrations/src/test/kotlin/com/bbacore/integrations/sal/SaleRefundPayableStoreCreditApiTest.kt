package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.YearMonth
import java.util.UUID

/** BR-SAL-050 on a store-credit invoice (BR-SAL-046, BR-SAL-047): the plan's balance is the sale's, and what is paid over is owed. */
class SaleRefundPayableStoreCreditApiTest : StoreCreditBatchFixture() {
    @Test
    fun `TC-SAL-038-45 a credit note on a part paid store-credit invoice owes what was paid over`() {
        val c = twoYears().also { it.rates(socio = 0) }
        c.matrixInForce()
        val item = c.item(100_000, c.klass("AB"))
        val socio = c.associate("DEMO-T001")
        val sale = c.sold(socio, c.line(item))
        c.ordinaryReceipt(sale, socio, 60_000)
        val r = RefundDesk(c) { permissions -> signedIn(c.tenant, *permissions) }
        r.noted(sale, 50_000)
        r.shows(sale, balance = 0, owed = 10_000)
        r.invariants("a note on a store-credit invoice")

        // The plans list the open invoices (UC-SAL-049), from their first month, the month after the sale.
        fun planBalances(): Map<String, Long> {
            val next = YearMonth.from(c.today()).plusMonths(1)
            val answer =
                signedIn(c.tenant, "store_credit.read", "sale.read")
                    .get("/api/v1/store-credit/plans", "month" to next.toString())
                    .andExpect(status().isOk)
            return answer.read<List<Map<String, Any?>>>("$.items").associate {
                (it["sale"] as Map<*, *>)["id"].toString() to it["balance"].long()
            }
        }
        assertEquals(emptyMap<String, Long>(), planBalances(), "nothing of it is left to collect")
        // Before any money, the note only lowers what is due.
        val unpaid = c.sold(socio, c.line(item))
        r.noted(unpaid, 30_000)
        assertEquals(mapOf(unpaid to 70_000L), planBalances())
        assertEquals(
            0L,
            c
                .query("SELECT count(*) AS n FROM customer_refund_movement WHERE sale_id = ?::uuid", UUID.fromString(unpaid))
                .single()["n"]
                .long(),
        )
        r.invariants("a note on an unpaid store-credit invoice")
    }

    @Test
    fun `TC-SAL-038-46 a credit note on a batch-paid invoice, then the batch receipt's void`() {
        val c = twoYears().also { it.rates(socio = 0) }
        c.matrixInForce()
        val item = c.item(100_000, c.klass("AB"))
        val socio = c.associate("DEMO-T001")
        val sale = c.sold(socio, c.line(item))
        moveToMidMonth(1)
        val batch = c.emit()
        val sent = c.query("SELECT sum(amount) AS n FROM store_credit_batch_line WHERE batch_id = ?::uuid", batch).single()["n"].long()
        c.load(batch, rows(Triple("DEMO-T001", sent, 0))).andExpect(status().isOk)
        c.apply(batch, sent).andExpect(status().isOk)
        val receipt = c.query("SELECT id FROM receipt WHERE store_credit_batch_id = ?::uuid", batch).single()["id"].toString()
        val r = RefundDesk(c) { permissions -> signedIn(c.tenant, *permissions) }
        // A note of the whole invoice: what the batch collected is owed back.
        r.noted(sale, 100_000)
        r.shows(sale, balance = 0, owed = sent)
        r.invariants("a note on a batch-paid invoice")
        r.receipts.void(receipt).andExpect(status().isOk)
        r.shows(sale, balance = 0, owed = 0)
        r.invariants("the batch receipt voided")
    }
}
