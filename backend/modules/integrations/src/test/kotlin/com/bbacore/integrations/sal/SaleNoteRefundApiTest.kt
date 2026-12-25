package com.bbacore.integrations.sal

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.integrations.pos.PosDesk
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * A sale's credit note refunded in cash at the till, with a supervisor's co-signature, or to a bank account (slice 15d stage 4,
 * UC-SAL-036 A1, UC-SAL-038, UC-SAL-041, BR-SAL-040, BR-SAL-042, BR-POS-001, BR-POS-005).
 */
class SaleNoteRefundApiTest : SaleTestBase() {
    private fun notes(c: SalesCompany): SaleNoteDesk = SaleNoteDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun cashier(c: SalesCompany): TestClient = signedIn(c.tenant, SALE_NOTE_CREATE, "sale.read", "cash.operate")

    /**
     * A cash sale of 3 units at 5 000 cents (15 000 in all), counted in the accountant's own session; to a named customer, since the
     * consumer final's takes no note (V344:R-74).
     */
    private fun cashSale(c: SalesCompany): String = c.issued(c.cash(listOf(c.line(c.goods, 3000, 5_000)), customer = c.customer(limit = 0)))

    /** A CREDIT_NOTE proof of [by], co-signed by a new holder of `sale_note.authorize`. */
    private fun proof(
        c: SalesCompany,
        sale: String,
        total: Long,
        by: TestClient,
        form: String = "EFECTIVO",
    ): String {
        val boss = TestUsers.createUser(c.tenant, SALE_NOTE_AUTHORIZE)
        return by
            .post(
                "/api/v1/auth/co-signatures",
                """{"purpose":"CREDIT_NOTE","subject":{"saleId":"$sale","refundForm":"$form","total":$total},""" +
                    """"reason":"Autorizado en caja","email":"${boss.email}","password":"${TestUsers.PASSWORD}"}""",
            ).andReturn()
            .response
            .let {
                assertEquals(201, it.status, it.contentAsString)
                com.jayway.jsonpath.JsonPath
                    .read<String>(it.contentAsString, "$.id")
            }
    }

    private fun cash(
        n: SaleNoteDesk,
        sale: String,
        amount: Long,
        proof: String?,
    ): String =
        n.body(
            sale,
            lines = n.lines(1 to amount),
            form = "EFECTIVO",
            extra = proof?.let { """"coSignatureId":"$it"""" } ?: "",
        )

    private fun expectedCash(
        c: SalesCompany,
        by: TestClient,
        session: String,
    ): Long =
        by
            .get("/api/v1/cash-sessions/$session")
            .andExpect(status().isOk)
            .read<Number>("$.expectedCash")
            .toLong()

    private fun SalesCompany.refused(
        expect: String,
        vararg sql: String,
    ) {
        val message = ownerError(*sql)
        assertNotNull(message, "refused: ${sql.joinToString("; ")}")
        assertTrue(message!!.contains(expect), "'$expect' in: $message")
    }

    @Test
    fun `TC-SAL-036-15 a cash refund at the till is authorised at once and lowers the session's expected cash`() {
        val c = company()
        val n = notes(c)
        val sale = cashSale(c)
        val till = cashier(c)
        c.openSession(till, float = 10_000).andExpect(status().isCreated)
        val session = checkNotNull(c.openSessionOf(till))["id"].toString()
        assertEquals(10_000L, expectedCash(c, till, session))
        val id = n.request(cash(n, sale, 4_000, proof(c, sale, 4_000, till)), till).andExpect(status().isCreated).read<String>("$.id")
        n.note(id).andExpect(status().isOk).also {
            assertEquals("AUTORIZADA", it.read<String>("$.status"))
            assertEquals("EFECTIVO", it.read<String>("$.refundForm"))
            assertEquals(session, it.read<String>("$.cashSessionId"))
        }
        // The co-signer authorised it; the cash left the drawer.
        assertTrue(
            c
                .query("SELECT 1 FROM sale_note WHERE id = ?::uuid AND authorised_by <> created_by AND co_signature_id IS NOT NULL", id)
                .isNotEmpty(),
        )
        assertEquals(6_000L, expectedCash(c, till, session))
        // The entry credits the CASH account for the whole note.
        assertEquals(4_000L, n.lines(id).sumOf { it.third })
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-036-16 the till's refusals`() {
        val c = company()
        val n = notes(c)
        val sale = cashSale(c)
        val till = cashier(c)
        // No open session yet.
        n.request(cash(n, sale, 4_000, proof(c, sale, 4_000, till)), till).expectError(409, "POS_SESSION_REQUIRED")
        c.openSession(till, float = 10_000).andExpect(status().isCreated)
        // No co-signature; another sale's, form's or total's proof; a credit sale.
        n
            .request(cash(n, sale, 4_000, null), till)
            .expectError(422, "SAL_SALE_NOTE_REFUND_NOT_ALLOWED")
            .also { assertEquals("CASH_NEEDS_COSIGN", it.read<String>("$.params.reason")) }
        n.request(cash(n, sale, 4_000, proof(c, sale, 3_000, till)), till).expectError(422, "SAL_COSIGNATURE_INVALID")
        val credit = c.issued(c.body(listOf(c.line(c.goods, 3000, 5_000)), customer = c.credit))
        n
            .request(cash(n, credit, 4_000, proof(c, credit, 4_000, till)), till)
            .expectError(422, "SAL_SALE_NOTE_REFUND_NOT_ALLOWED")
            .also { assertEquals("NOT_PAID", it.read<String>("$.params.reason")) }
        // Without cash.operate.
        val plain = signedIn(c.tenant, SALE_NOTE_CREATE, "sale.read")
        n.request(cash(n, sale, 4_000, proof(c, sale, 4_000, plain)), plain).expectError(403, "AUTH_FORBIDDEN")
        // A mixed sale of 10 000 brought in 4 000 in cash and 6 000 on the card: 5 000 of cash is above it, 4 000 is not.
        c.role("CARD_RECEIVABLES", PosDesk.CARD)
        val mixedAnswer =
            c.issue(
                c.cash(
                    listOf(c.line(c.service, 1_000, 10_000)),
                    customer = c.customer(limit = 0),
                    extra = """"receivedIn":{"kind":"MIXED","cashAmount":4000,"cardAmount":6000,"reference":"VOU-77"}""",
                ),
            )
        val mixed =
            mixedAnswer.andReturn().response.let {
                assertEquals(201, it.status, it.contentAsString)
                it.contentAsString.let { b ->
                    com.jayway.jsonpath.JsonPath
                        .read<String>(b, "$.id")
                }
            }
        n
            .request(cash(n, mixed, 5_000, proof(c, mixed, 5_000, till)), till)
            .expectError(422, "SAL_SALE_NOTE_REFUND_NOT_ALLOWED")
            .also {
                assertEquals("ABOVE_CASH", it.read<String>("$.params.reason"))
                assertEquals(4_000, it.read<Number>("$.params.available").toInt())
            }
        n.request(cash(n, mixed, 4_000, proof(c, mixed, 4_000, till)), till).andReturn().response.let {
            assertEquals(201, it.status, it.contentAsString)
        }
        // A proof is for one note.
        val once = proof(c, sale, 3_000, till)
        n
            .request(cash(n, sale, 3_000, once), till)
            .andReturn()
            .response
            .let { assertEquals(201, it.status, it.contentAsString) }
        n.request(cash(n, sale, 3_000, once), till).expectError(422, "SAL_COSIGNATURE_INVALID")
    }

    @Test
    fun `TC-SAL-041-08 a cash refund's void puts the cash back in the session`() {
        val c = company()
        val n = notes(c)
        val sale = cashSale(c)
        val till = cashier(c)
        c.openSession(till, float = 10_000).andExpect(status().isCreated)
        val session = checkNotNull(c.openSessionOf(till))["id"].toString()
        val id = n.request(cash(n, sale, 4_000, proof(c, sale, 4_000, till)), till).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(6_000L, expectedCash(c, till, session))
        runWorkerFor(c)
        assertEquals("CERTIFICADO", n.felStatus(id))
        n.void(id, by = n.voider).andExpect(status().isOk)
        runWorkerFor(c)
        assertEquals("ANULADA", n.status(id))
        assertEquals(10_000L, expectedCash(c, till, session))
        assertEquals("VOIDED", checkNotNull(n.entry(id))["status"])
    }

    @Test
    fun `TC-POS-005-20 a session closes with its cash refunds frozen, and a later void leaves them`() {
        val c = company()
        val n = notes(c)
        val sale = cashSale(c)
        val till = cashier(c)
        c.openSession(till, float = 10_000).andExpect(status().isCreated)
        val session = checkNotNull(c.openSessionOf(till))["id"].toString()
        val id = n.request(cash(n, sale, 4_000, proof(c, sale, 4_000, till)), till).andExpect(status().isCreated).read<String>("$.id")
        // The drawer holds 6 000: a deposit of more is refused whatever the books say about the refund.
        till
            .post(
                "/api/v1/cash-sessions/$session/deposits",
                """{"bankAccountId":"${c.bank}","amount":6001,"slipReference":"BOL-7001"}""",
                key(),
            ).andExpect(status().is4xxClientError)
        val version = till.get("/api/v1/cash-sessions/$session").read<Number>("$.version").toLong()
        till
            .post(
                "/api/v1/cash-sessions/$session/close",
                """{"countedCash":6000,"expectedCash":6000}""",
                ifMatch(version) + key(),
            ).andExpect(status().isOk)
            .also {
                assertEquals("CERRADA", it.read<String>("$.status"))
                assertEquals(4_000, it.read<Number>("$.noteRefunds").toInt())
                assertEquals(6_000, it.read<Number>("$.expectedCash").toInt())
            }
        // The close froze it: the figure cannot be rewritten.
        c.refused("is not a change of BR-POS-001", "UPDATE cash_session SET note_refunds = 0 WHERE id = '$session'")
        // BR-POS-005: the note cancelled after the close reverses its entry outside any session; the closed session stays as counted.
        runWorkerFor(c)
        n.void(id, by = n.voider).andExpect(status().isOk)
        runWorkerFor(c)
        assertEquals("ANULADA", n.status(id))
        till.get("/api/v1/cash-sessions/$session").andExpect(status().isOk).also {
            assertEquals(4_000, it.read<Number>("$.noteRefunds").toInt())
            assertEquals(6_000, it.read<Number>("$.expectedCash").toInt())
        }
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-036-17 a refund to a bank account is authorised by another person`() {
        val c = company()
        val n = notes(c)
        val sale = cashSale(c)
        val clerk = signedIn(c.tenant, SALE_NOTE_CREATE, "sale.read", "bank.read")
        val body =
            n.body(
                sale,
                lines = n.lines(1 to 4_000L),
                form = "BANCO",
                extra = """"bankAccountId":"${c.bank}","reference":"TRF-9001"""",
            )
        // The bank and its reference are the form's; none or another form's fields are refused.
        n
            .request(n.body(sale, lines = n.lines(1 to 4_000L), form = "BANCO"), clerk)
            .expectError(400, "VALIDATION_FAILED")
            .also { assertEquals(setOf("bankAccountId" to "REQUIRED", "reference" to "REQUIRED"), it.fieldErrors()) }
        n
            .request(
                n.body(
                    sale,
                    lines = n.lines(1 to 4_000L),
                    form = "BANCO",
                    extra = """"bankAccountId":"${c.closedBank}","reference":"TRF-1"""",
                ),
                clerk,
            ).expectError(400, "VALIDATION_FAILED")
        val id = n.requested(body, clerk)
        assertEquals("PENDIENTE", n.status(id))
        n.authorized(id)
        n.note(id).andExpect(status().isOk).also {
            assertEquals("BANCO", it.read<String>("$.refundForm"))
            assertEquals("TRF-9001", it.read<String>("$.reference"))
            assertEquals(c.bank.toString(), it.read<String>("$.bankAccountId"))
        }
        val bankCode =
            c
                .query(
                    "SELECT a.code FROM bank_account b JOIN account a ON a.id = b.ledger_account_id WHERE b.id = ?::uuid",
                    c.bank.toString(),
                ).single()["code"]
        assertTrue(n.lines(id).any { it.first == bankCode && it.third == 4_000L })
        // Voided with the note, the entry is reversed.
        runWorkerFor(c)
        n.void(id, by = n.voider).andExpect(status().isOk)
        runWorkerFor(c)
        assertEquals("ANULADA", n.status(id))
        assertEquals(emptyList<Any>(), c.drift())
    }

    private fun bankBody(
        c: SalesCompany,
        n: SaleNoteDesk,
        sale: String,
        reference: String,
    ): String =
        n.body(
            sale,
            lines = n.lines(1 to 1_000L),
            form = "BANCO",
            extra = """"bankAccountId":"${c.bank}","reference":"$reference"""",
        )

    /** The live claims of the company's bank references as (document type, voucher kind, document id). */
    private fun claims(c: SalesCompany): List<Triple<Any?, Any?, String>> =
        c
            .query("SELECT document_type, voucher_kind, document_id FROM bank_reference WHERE released_at IS NULL ORDER BY created_at")
            .map { Triple(it["document_type"], it["voucher_kind"], it["document_id"].toString()) }

    private fun claimOf(id: String) = Triple<Any?, Any?, String>("SALE_NOTE", "TRANSFERENCIA", id)

    @Test
    fun `TC-SAL-036-21 a bank refund claims its reference once, a rejection and a withdrawal free it`() {
        val c = company()
        val n = notes(c)
        val sale = cashSale(c)
        val clerk = signedIn(c.tenant, SALE_NOTE_CREATE, "sale.read", "bank.read")
        val first = n.requested(bankBody(c, n, sale, "TRF-7001"), clerk)
        assertEquals(listOf(claimOf(first)), claims(c))
        // BR-TRE-018: upper case and no spaces make the same key; nothing is taken, not even a number.
        val numbered = c.counter("NCV")
        for (reference in listOf("TRF-7001", "trf -7001")) {
            n.request(bankBody(c, n, sale, reference), clerk).expectError(409, "TRE_REFERENCE_DUPLICATE").also {
                assertEquals("SALE_NOTE", it.read<String>("$.params.documentType"))
                assertEquals(first, it.read<String>("$.params.documentId"))
            }
        }
        assertEquals(1L, n.count())
        assertEquals(numbered, c.counter("NCV"))
        // The same key for another document of the same account and kind: a transfer receipt.
        val owed = n.sale(5_000)
        val receipt = n.desk.body(listOf(owed to 5_000L), form = "TRANSFERENCIA", bank = c.bank, reference = "TRF-7001")
        n.desk.record(receipt).expectError(409, "TRE_REFERENCE_DUPLICATE")
        n.reject(first).andExpect(status().isOk)
        assertEquals(emptyList<Any>(), claims(c))
        val second = n.requested(bankBody(c, n, sale, "TRF-7001"), clerk)
        n.withdraw(second, by = clerk).andExpect(status().isOk)
        assertEquals(emptyList<Any>(), claims(c))
        // Free again: the receipt takes it, and a note is then refused for the receipt.
        val collected = n.desk.recorded(receipt)
        n.request(bankBody(c, n, sale, "TRF-7001"), clerk).expectError(409, "TRE_REFERENCE_DUPLICATE").also {
            assertEquals("RECEIPT", it.read<String>("$.params.documentType"))
            assertEquals(collected, it.read<String>("$.params.documentId"))
        }
        assertEquals(2L, n.count())
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-041-09 a bank refund's cancellation and the certifier's rejection free the reference, a refusal keeps it`() {
        val c = company()
        val n = notes(c)
        val sale = cashSale(c)
        val clerk = signedIn(c.tenant, SALE_NOTE_CREATE, "sale.read", "bank.read")
        val voided = n.requested(bankBody(c, n, sale, "TRF-7002"), clerk)
        n.authorized(voided)
        mode(SimulatedMode.REFUSE_CANCEL)
        n.void(voided).andExpect(status().isOk)
        assertEquals("AUTORIZADA", n.status(voided))
        assertEquals(listOf(claimOf(voided)), claims(c))
        mode(SimulatedMode.SUCCEED)
        n.void(voided).andExpect(status().isOk)
        assertEquals("ANULADA", n.status(voided))
        assertEquals(emptyList<Any>(), claims(c))
        // The certifier rejects at once, on the request's own attempt.
        mode(SimulatedMode.REJECT)
        val rejected = n.requested(bankBody(c, n, sale, "TRF-7002"), clerk)
        n.authorized(rejected)
        assertEquals("ANULADA", n.status(rejected))
        assertEquals(emptyList<Any>(), claims(c))
        // And later, on the worker's: the claim stands while the answer is pending.
        mode(SimulatedMode.UNREACHABLE)
        val late = n.requested(bankBody(c, n, sale, "TRF-7002"), clerk)
        n.authorized(late)
        assertEquals("PENDIENTE", n.felStatus(late))
        assertEquals(listOf(claimOf(late)), claims(c))
        mode(SimulatedMode.REJECT)
        runWorkerFor(c)
        assertEquals("ANULADA", n.status(late))
        assertEquals(emptyList<Any>(), claims(c))
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-038-22 the guard proves a bank refund's account at the authorisation`() {
        val c = company()
        val n = notes(c)
        val sale = cashSale(c)
        val clerk = signedIn(c.tenant, SALE_NOTE_CREATE, "sale.read", "bank.read")
        val id =
            n.requested(
                n.body(
                    sale,
                    lines = n.lines(1 to 4_000L),
                    form = "BANCO",
                    extra = """"bankAccountId":"${c.bank}","reference":"TRF-9002"""",
                ),
                clerk,
            )
        // The account is closed to movements after the request: the authorisation is refused on the field, the note stays as it was.
        c.owner("UPDATE bank_account SET active = false, version = version + 1 WHERE id = '${c.bank}'")
        n
            .authorize(id)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("bankAccountId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_INACTIVE"))
        assertEquals("PENDIENTE", n.status(id))
        assertEquals(emptyList<Any>(), c.drift())
    }

    @Test
    fun `TC-SAL-038-21 the database keeps each refund form as it was proved`() {
        val c = company()
        val n = notes(c)
        val sale = cashSale(c)
        val till = cashier(c)
        c.openSession(till, float = 10_000).andExpect(status().isCreated)
        val id = n.request(cash(n, sale, 4_000, proof(c, sale, 4_000, till)), till).andExpect(status().isCreated).read<String>("$.id")
        val other = UUID.randomUUID()
        val free = "ALTER TABLE sale_note DISABLE TRIGGER sale_note_guard_tg"
        // The columns of each form.
        c.refused("sale_note_refund_shape_ck", free, "UPDATE sale_note SET cash_session_id = NULL WHERE id = '$id'")
        c.refused(
            "sale_note_refund_shape_ck",
            free,
            "UPDATE sale_note SET bank_account_id = '${c.bank}', reference = 'X1' WHERE id = '$id'",
        )
        c.refused("sale_note_refund_shape_ck", free, "UPDATE sale_note SET refund_form = 'SALDO' WHERE id = '$id'")
        c.refused("sale_note_refund_form_ck", free, "UPDATE sale_note SET refund_form = '$other' WHERE id = '$id'")
        c.refused(
            "sale_note_reference_ck",
            free,
            "UPDATE sale_note SET refund_form = 'BANCO', cash_session_id = NULL, co_signature_id = NULL, " +
                "bank_account_id = '${c.bank}', reference = ' bad ' WHERE id = '$id'",
        )
        // The session's frozen figure is what closed it.
        c.refused("is not a change of BR-POS-001", "UPDATE cash_session SET note_refunds = 100 WHERE status = 'ABIERTA'")
        assertEquals(
            4_000L,
            c
                .query(
                    "SELECT note_refunds FROM cash_session_totals('${c.tenant}', (SELECT cash_session_id FROM sale_note WHERE id = '$id'))",
                ).single()["note_refunds"]
                .long(),
        )
        mode(SimulatedMode.SUCCEED)
    }
}
