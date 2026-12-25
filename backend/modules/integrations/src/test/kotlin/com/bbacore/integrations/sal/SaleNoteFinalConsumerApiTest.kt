package com.bbacore.integrations.sal

import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * V344:R-74: a sale to the consumer final takes no credit note (BR-SAL-002; UC-SAL-036 E3, UC-SAL-038 E5), and what becomes of the
 * notes recorded before: a pending one is rejected or withdrawn, an authorised one stands and is cancelled as any other. Such a note
 * can no longer be written, so a test makes it on a named customer's cash sale and moves both to the consumer final as the owner.
 */
class SaleNoteFinalConsumerApiTest : SaleTestBase() {
    private fun notes(c: SalesCompany): SaleNoteDesk = SaleNoteDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun bankClerk(c: SalesCompany): TestClient = signedIn(c.tenant, SALE_NOTE_CREATE, SALE_READ, "bank.read")

    /** A cash sale of 3 units at 5 000 cents (15 000 in all) to [customer], counted in the accountant's own session. */
    private fun cashSale(
        c: SalesCompany,
        customer: UUID = c.finalConsumer,
    ): String = c.issued(c.cash(listOf(c.line(c.goods, 3000, 5_000)), customer = customer))

    private fun bankBody(
        c: SalesCompany,
        n: SaleNoteDesk,
        sale: String,
        reference: String,
    ): String =
        n.body(
            sale,
            lines = n.lines(1 to 4_000L),
            form = "BANCO",
            extra = """"bankAccountId":"${c.bank}","reference":"$reference"""",
        )

    /** As the owner, the triggers off for these statements: [sale] and its notes become the consumer final's, as if recorded so. */
    private fun toFinalConsumer(
        c: SalesCompany,
        sale: String,
    ) {
        val cf =
            "customer_id = '${c.finalConsumer}', receiver_nit = 'CF', receiver_id_kind = 'CF', receiver_name = 'Consumidor Final'"
        c.owner(
            "ALTER TABLE sale DISABLE TRIGGER USER",
            "ALTER TABLE sale_note DISABLE TRIGGER USER",
            "UPDATE sale SET $cf WHERE id = '$sale'",
            "UPDATE sale_note SET $cf WHERE sale_id = '$sale'",
            "ALTER TABLE sale_note ENABLE TRIGGER USER",
            "ALTER TABLE sale ENABLE TRIGGER USER",
        )
    }

    private fun assertFinalConsumer(answer: ResultActions) {
        answer.expectError(409, "SAL_SALE_NOTE_NOT_ALLOWED").also { assertEquals("FINAL_CONSUMER", it.read<String>("$.params.reason")) }
    }

    @Test
    fun `TC-SAL-036-19 a sale to the consumer final takes no credit note, whatever its refund form`() {
        val c = company()
        val n = notes(c)
        val sale = cashSale(c)
        assertFinalConsumer(n.request(bankBody(c, n, sale, "TRF-1"), bankClerk(c)))
        // Before the refund form is looked at: a balance refund of a cash sale, and an annulment.
        assertFinalConsumer(n.request(n.body(sale, lines = n.lines(1 to 4_000L))))
        assertFinalConsumer(n.request(n.body(sale, lines = null, reasonKind = "ANULACION", form = "EFECTIVO")))
        // At the till, with its session and a supervisor's proof: nothing is paid out.
        val till = signedIn(c.tenant, SALE_NOTE_CREATE, SALE_READ, CASH_OPERATE)
        c.openSession(till, float = 10_000).andExpect(status().isCreated)
        val boss = TestUsers.createUser(c.tenant, SALE_NOTE_AUTHORIZE)
        val proof =
            till
                .post(
                    "/api/v1/auth/co-signatures",
                    """{"purpose":"CREDIT_NOTE","subject":{"saleId":"$sale","refundForm":"EFECTIVO","total":4000},""" +
                        """"reason":"Autorizado en caja","email":"${boss.email}","password":"${TestUsers.PASSWORD}"}""",
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        assertFinalConsumer(
            n.request(
                n.body(sale, lines = n.lines(1 to 4_000L), form = "EFECTIVO", extra = """"coSignatureId":"$proof""""),
                till,
            ),
        )
        assertEquals(0L, n.count())
        assertNull(c.counter("NCV"))
        val session = checkNotNull(c.openSessionOf(till))["id"].toString()
        assertEquals(10_000, till.get("$CASH_SESSIONS/$session").read<Number>("$.expectedCash").toInt())
        // A named customer's cash sale still takes one.
        n.requested(bankBody(c, n, cashSale(c, c.customer(limit = 0)), "TRF-2"), bankClerk(c))
    }

    @Test
    fun `TC-SAL-036-20 the database refuses a new credit note on a sale to the consumer final`() {
        val c = company()
        val n = notes(c)
        val named = c.customer(limit = 0)
        val theirs = cashSale(c, named)
        val note = n.requested(bankBody(c, n, theirs, "TRF-3"), bankClerk(c))
        val sale = cashSale(c)
        // A note as the application writes it, but of the consumer final's sale. The transition guard is put aside (in a
        // transaction rolled back): it would refuse the copied approval round before the insert check is reached.
        val message =
            TestTenants.ownerAttempt(
                c.tenant,
                "ALTER TABLE sale_note DISABLE TRIGGER sale_note_guard_tg",
                "INSERT INTO sale_note SELECT (jsonb_populate_record(t, jsonb_build_object('id', '${UUID.randomUUID()}', " +
                    "'number', 'NCV-2026-999999', 'sale_id', s.id, 'customer_id', s.customer_id, 'receiver_nit', s.receiver_nit, " +
                    "'receiver_id_kind', s.receiver_id_kind, 'receiver_name', s.receiver_name, 'reference', 'TRF-4'))).* " +
                    "FROM sale_note t, sale s WHERE t.id = '$note' AND s.id = '$sale'",
            )
        assertNotNull(message)
        assertTrue(message!!.contains("a credit note is not on a sale to the consumer final"), message)
        assertEquals(1L, n.count())
    }

    @Test
    fun `TC-SAL-038-23 a note to the consumer final left pending is not authorised`() {
        val c = company()
        val n = notes(c)
        val sale = cashSale(c, c.customer(limit = 0))
        val id = n.requested(bankBody(c, n, sale, "TRF-5"), bankClerk(c))
        toFinalConsumer(c, sale)
        assertFinalConsumer(n.authorize(id))
        assertEquals("PENDIENTE", n.status(id))
        assertNull(n.entry(id))
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-038-24 a note to the consumer final from before is rejected, withdrawn or, once authorised, voided`() {
        val c = company()
        val n = notes(c)
        val clerk = bankClerk(c)
        val named = c.customer(limit = 0)
        // Pending: rejected by the authoriser, withdrawn by its requester.
        val first = cashSale(c, named)
        val rejected = n.requested(bankBody(c, n, first, "TRF-6"), clerk)
        val withdrawn = n.requested(bankBody(c, n, first, "TRF-7"), clerk)
        toFinalConsumer(c, first)
        n.reject(rejected).andExpect(status().isOk)
        n.withdraw(withdrawn, by = clerk).andExpect(status().isOk)
        assertEquals("RECHAZADA", n.status(rejected))
        assertEquals("RETIRADA", n.status(withdrawn))
        // Authorised: it stands, certified, and is cancelled in its month.
        val second = cashSale(c, named)
        val authorised = n.requested(bankBody(c, n, second, "TRF-8"), clerk)
        n.authorized(authorised)
        toFinalConsumer(c, second)
        runWorkerFor(c)
        assertEquals("CERTIFICADO", n.felStatus(authorised))
        n.note(authorised).andExpect(status().isOk)
        n.void(authorised, by = n.voider).andExpect(status().isOk)
        runWorkerFor(c)
        assertEquals("ANULADA", n.status(authorised))
        assertEquals("VOIDED", checkNotNull(n.entry(authorised))["status"])
        assertEquals(emptyList<Any>(), c.drift())
    }
}
