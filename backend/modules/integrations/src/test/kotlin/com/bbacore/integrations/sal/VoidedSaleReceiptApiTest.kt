package com.bbacore.integrations.sal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * What happens to a voided sale's money afterwards (UC-SAL-004 A7, BR-SAL-050): its receipts voided and its cheques returned
 * (UC-SAL-010 TC-32, UC-SAL-011 TC-43, UC-SAL-012 TC-24), and the receipt it takes once it owes again (UC-SAL-009 A9, TC-41, 42).
 */
class VoidedSaleReceiptApiTest : SaleTestBase() {
    private class World(
        val c: SalesCompany,
        val r: RefundDesk,
        val docs: RefundDocDesk,
    ) {
        val finance get() = r.receipts.finance

        /** The balance of [sale] by the documents, with the books checked first. */
        fun balance(
            sale: String,
            label: String,
        ): Long = r.books(label).single { it.id == UUID.fromString(sale) }.balance

        fun owed(sale: String): Long =
            c.query("SELECT coalesce(sum(amount), 0) AS n FROM customer_refund_movement WHERE sale_id = ?::uuid", sale).single()["n"].long()
    }

    @BeforeEach
    fun fixedToday() = at(26)

    private fun at(n: Int) = clock.setTo(day(n).atTime(12, 0).atZone(ZoneId.of("America/Guatemala")).toInstant())

    private fun day(n: Int): LocalDate = LocalDate.of(2026, 11, n)

    private fun world(c: SalesCompany = company()): World {
        val signer = { permissions: Array<out String> -> signedIn(c.tenant, *permissions) }
        return World(c, RefundDesk(c, signer), RefundDocDesk(c, signer))
    }

    // At the version the database holds, by a client signed now: the company's own clients expire when the clock moves.
    private fun World.voided(sale: String) =
        c
            .void(sale, version = c.query("SELECT version FROM sale WHERE id = ?::uuid", sale).single()["version"].long(), by = finance)
            .andExpect(status().isOk)
            .also { assertEquals("ANULADO", it.read<String>("$.felStatus")) }

    /** A cheque receipt of the whole of [sale], its funds confirmed, so a refund of its money is not held. */
    private fun World.confirmedCheque(sale: String): String {
        val cheque = r.returns.cheque(listOf(sale to 100_000L))
        docs.admin
            .post("$RECEIPTS/$cheque/confirm-cheque", """{"fundsReleasedOn":"${c.today()}"}""", ifMatch(r.returns.version(cheque)))
            .andExpect(status().isOk)
        return cheque
    }

    private fun World.refunded(
        sale: String,
        amount: Long,
    ): String = docs.prepared(sale, amount).also { docs.approved(it) }

    /** A sale of 100 000 voided, its money refunded and its cheque then returned: it owes 100 000 again. Answers it and the cheque. */
    private fun World.owingAgain(): Pair<String, String> {
        val sale = r.sale()
        val cheque = confirmedCheque(sale)
        voided(sale)
        refunded(sale, 100_000)
        r.returns.returned(cheque)
        assertEquals(100_000L, balance(sale, "returned after its refund"))
        assertEquals(0L, owed(sale))
        return sale to cheque
    }

    @Test
    fun `TC-SAL-009-41 a voided sale that owes again takes a receipt`() {
        val w = world()
        val (sale, _) = w.owingAgain()
        assertEquals(100_000L, w.c.balance())
        w.r.paid(sale, 40_000)
        assertEquals(60_000L, w.balance(sale, "collected in part"))
        w.r.paid(sale, 60_000)
        assertEquals(0L, w.balance(sale, "collected"))
        assertEquals(0L, w.c.balance())
        assertEquals(0L, w.owed(sale))
    }

    @Test
    fun `TC-SAL-009-42 what a voided sale refuses`() {
        val c = company()
        c.role("VAT_WITHHELD_RECEIVED", "112020106")
        c.owner("UPDATE customer SET vat_withholding_agent = true, version = version + 1 WHERE id = '${c.credit}'")
        at(20)
        var w = world(c)
        val owing = w.r.sale()
        val cheque = w.confirmedCheque(owing)
        val quiet = w.r.sale()
        at(24)
        w = world(c)
        w.voided(owing)
        w.voided(quiet)
        w.refunded(owing, 100_000)
        at(26)
        w = world(c)
        w.r.returns.returned(cheque)
        val d = w.r.receipts
        val receipts = d.receiptCount()

        d.record(d.body(listOf(quiet to 1_000L))).expectError(409, "SAL_SALE_NOT_COLLECTABLE").also {
            assertEquals("ANULADO", it.read<String>("$.params.felStatus"))
        }
        d.record(d.body(listOf(owing to 100_001L))).expectError(422, "SAL_RECEIPT_ABOVE_BALANCE")
        d
            .record(
                """{"customerId":"${c.credit}","receiptDate":"${c.today()}","form":"EFECTIVO","branchId":"${c.b1}","amount":99000,""" +
                    """"applications":[{"saleId":"$owing","amount":100000,"vatWithheld":{"amount":1000,""" +
                    """"certificateNumber":"CR-9","certificateDate":"${c.today()}"}}]}""",
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("applications[0].vatWithheld.amount"))
        // Before the void (the 24th) and before the cheque's return (the 26th) it did not owe.
        listOf(day(23), day(25)).forEach {
            d
                .record(d.body(listOf(owing to 1_000L), date = it))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.fieldErrors[0].field").value("receiptDate"))
        }
        assertEquals(receipts, d.receiptCount())
        d.recorded(d.body(listOf(owing to 1_000L)))
        assertEquals(99_000L, w.balance(owing, "one centavo note collected"))
    }

    @Test
    fun `TC-SAL-010-32 a receipt of a voided sale is voided`() {
        val w = world()
        val sale = w.r.sale()
        val first = w.r.paid(sale, 60_000)
        val second = w.r.paid(sale, 40_000)
        w.voided(sale)
        assertEquals(100_000L, w.owed(sale))
        val d = w.r.receipts

        d.void(first).andExpect(status().isOk)
        assertEquals(40_000L, w.owed(sale))
        assertEquals(0L, w.balance(sale, "a receipt voided before any refund"))

        // A live refund, pending or posted, holds its sale's receipts (BR-SAL-052).
        val refund = w.docs.prepared(sale, 20_000)
        d.void(second).expectError(409, "SAL_HAS_REFUNDS")
        w.docs.approved(refund)
        d.void(second).expectError(409, "SAL_HAS_REFUNDS")
        assertEquals(20_000L, w.owed(sale))
        assertEquals(0L, w.balance(sale, "a posted refund"))

        w.docs.void(refund).andExpect(status().isOk)
        assertEquals(40_000L, w.owed(sale))
        d.void(second).andExpect(status().isOk)
        assertEquals(0L, w.owed(sale))
        assertEquals(0L, w.balance(sale, "both receipts voided"))
        assertEquals(0L, w.c.balance())
    }

    @Test
    fun `TC-SAL-011-43 a cheque of a voided sale is returned`() {
        val w = world()
        // Before any refund.
        val plain = w.r.sale()
        val one = w.r.returns.cheque(listOf(plain to 100_000L))
        w.voided(plain)
        w.r.returns.returned(one)
        assertEquals(0L, w.owed(plain))
        assertEquals(0L, w.balance(plain, "returned before any refund"))

        // With a refund pending: the return is a fact of the bank and passes; the refund then has nothing left to pay.
        val waiting = w.r.sale()
        val two = w.confirmedCheque(waiting)
        w.voided(waiting)
        val pending = w.docs.prepared(waiting, 30_000)
        w.r.returns.returned(two)
        assertEquals(0L, w.owed(waiting))
        assertEquals(0L, w.balance(waiting, "returned with a refund pending"))
        w.docs.approve(pending).andExpect(status().is4xxClientError)
        w.docs.withdraw(pending).andExpect(status().isOk)

        // After a posted refund the sale owes again, and voiding the refund clears it.
        val paid = w.r.sale()
        val three = w.confirmedCheque(paid)
        w.voided(paid)
        val refund = w.refunded(paid, 100_000)
        w.r.returns.returned(three)
        assertEquals(100_000L, w.balance(paid, "returned after its refund"))
        w.docs.void(refund).andExpect(status().isOk)
        assertEquals(0L, w.owed(paid))
        assertEquals(0L, w.balance(paid, "the refund voided"))
        assertEquals(0L, w.c.balance())
    }

    @Test
    fun `TC-SAL-012-24 a return is not voided once its sale is voided`() {
        val w = world()
        val returned = w.r.sale()
        val cheque = w.r.returns.cheque(listOf(returned to 100_000L))
        w.r.returns.returned(cheque)
        // A returned cheque is not money: the void moves nothing for it.
        w.voided(returned)
        assertEquals(emptyList<Any>(), w.r.movements(returned))
        w.r.returns
            .voidReturn(cheque)
            .expectError(409, "SAL_SALE_NOT_COLLECTABLE")

        val (_, refundedCheque) = w.owingAgain()
        w.r.returns
            .voidReturn(refundedCheque)
            .expectError(409, "SAL_SALE_NOT_COLLECTABLE")
        w.r.books("return voids refused")
    }
}
