package com.bbacore.integrations.sal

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
 * UC-SAL-036 A3 (slice 15d stage 5, BR-SAL-033 as revised): a credit note on a customer's advance, refunded to a bank account, debits
 * the CUSTOMER_ADVANCES account its invoice credited and lowers the advance's balance; a debit note is refused on an advance.
 */
class SaleNoteAdvanceApiTest : SaleTestBase() {
    private fun notes(c: SalesCompany): SaleNoteDesk = SaleNoteDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    private fun SalesCompany.withAdvances() = also { role("CUSTOMER_ADVANCES", ADVANCES) }

    private fun SalesCompany.advance(amount: Long = 11_200): String =
        issued(
            body(
                listOf("""{"description":"Anticipo contrato 2027","amount":$amount}"""),
                credit,
                "CONTADO",
                extra = """"kind":"ANTICIPO"""",
            ),
        )

    private fun SalesCompany.refused(
        expect: String,
        vararg sql: String,
    ) {
        val message = ownerError(*sql)
        assertNotNull(message, "refused: ${sql.joinToString("; ")}")
        assertTrue(message!!.contains(expect), "'$expect' in: $message")
    }

    private fun bankBody(
        n: SaleNoteDesk,
        c: SalesCompany,
        advance: String,
        amount: Long,
        reasonKind: String = "DESCUENTO",
        form: String = "BANCO",
        reference: String = "TRF-7001",
    ): String =
        n.body(
            advance,
            lines = n.lines(1 to amount),
            reasonKind = reasonKind,
            form = form,
            extra = """"bankAccountId":"${c.bank}","reference":"$reference"""",
        )

    @Test
    fun `TC-SAL-036-30 a credit note on a customer's advance debits the advance account and lowers its balance`() {
        val c = company().withAdvances()
        val n = notes(c)
        val advance = c.advance()
        val clerk = signedIn(c.tenant, SALE_NOTE_CREATE, "sale.read", "bank.read")
        // No goods come back and an unapplied advance is voided whole: a devolution and an annulment are refused; a credit to the
        // customer's balance too (an advance is a cash sale).
        n
            .request(bankBody(n, c, advance, 1_000, reasonKind = "DEVOLUCION"), clerk)
            .expectError(400, "VALIDATION_FAILED")
        n
            .request(n.body(advance, lines = n.lines(1 to 1_000L), reasonKind = "ERROR", form = "SALDO"), clerk)
            .expectError(422, "SAL_SALE_NOTE_REFUND_NOT_ALLOWED")
        // More than the advance holds is refused.
        n
            .request(bankBody(n, c, advance, 11_201), clerk)
            .expectError(422, "SAL_SALE_NOTE_ABOVE_SALE")
        val id = n.requested(bankBody(n, c, advance, 4_480), clerk)
        n.authorized(id)
        assertEquals("AUTORIZADA", n.status(id))
        // The certifier takes the note as any other: its lines name no product (an advance's line has none).
        runWorkerFor(c)
        assertEquals("CERTIFICADO", n.felStatus(id))
        // Dr CUSTOMER_ADVANCES the base, Dr IVA debit the IVA, Cr the bank the total (BR-SAL-033, BR-SAL-038).
        val bankCode =
            c
                .query(
                    "SELECT a.code FROM bank_account b JOIN account a ON a.id = b.ledger_account_id WHERE b.id = ?::uuid",
                    c.bank.toString(),
                ).single()["code"]
        assertEquals(
            listOf(Triple<Any?, Long, Long>(ADVANCES, 4_000L, 0L), Triple(Codes.VAT_DEBIT, 480L, 0L), Triple(bankCode, 0L, 4_480L)),
            n.lines(id),
        )
        // The advance's balance is its total less its credit notes, on its page and in the list.
        assertEquals(11_200 - 4_480, c.sale(advance).read<Number>("$.advanceBalance").toInt())
        assertEquals(
            11_200 - 4_480,
            c.auditor
                .get("$ADVANCES_PATH?customerId=${c.credit}")
                .read<List<Number>>("$.items[*].balance")
                .single()
                .toInt(),
        )
        // A sale applies at most what is left, and at most what the notes left (E29).
        val line = c.line(c.service, 1_000, 22_400)
        c
            .issue(c.body(listOf(line), extra = """"advanceApplications":[{"advanceSaleId":"$advance","amount":6721}]"""))
            .expectError(422, "SAL_ADVANCE_ABOVE_BALANCE")
        c
            .issue(c.body(listOf(line), extra = """"advanceApplications":[{"advanceSaleId":"$advance","amount":6720}]"""))
            .andExpect(status().isCreated)
        // Used up: no more credit, and the advance's void is refused while applied or credited.
        n
            .request(bankBody(n, c, advance, 1), clerk)
            .expectError(422, "SAL_SALE_NOTE_REFUND_NOT_ALLOWED")
        c.void(advance).expectError(409, "SAL_HAS_NOTES")
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-036-33 a cash refund of a customer's advance at the till lowers the session's expected cash and the advance's balance`() {
        val c = company().withAdvances()
        val n = notes(c)
        val advance = c.advance()
        val till: TestClient = signedIn(c.tenant, SALE_NOTE_CREATE, "sale.read", "cash.operate")
        c.openSession(till, float = 10_000).andExpect(status().isCreated)
        val session = checkNotNull(c.openSessionOf(till))["id"].toString()
        val boss = TestUsers.createUser(c.tenant, SALE_NOTE_AUTHORIZE)
        val proof =
            till
                .post(
                    "/api/v1/auth/co-signatures",
                    """{"purpose":"CREDIT_NOTE","subject":{"saleId":"$advance","refundForm":"EFECTIVO","total":4480},""" +
                        """"reason":"Autorizado en caja","email":"${boss.email}","password":"${TestUsers.PASSWORD}"}""",
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val body =
            n.body(
                advance,
                lines = n.lines(1 to 4_480L),
                reasonKind = "ERROR",
                form = "EFECTIVO",
                extra = """"coSignatureId":"$proof"""",
            )
        val id = n.request(body, till).andExpect(status().isCreated).read<String>("$.id")
        n.note(id).andExpect(status().isOk).also {
            assertEquals("AUTORIZADA", it.read<String>("$.status"))
            assertEquals(session, it.read<String>("$.cashSessionId"))
        }
        runWorkerFor(c)
        assertEquals("CERTIFICADO", n.felStatus(id))
        assertEquals(
            10_000L - 4_480L,
            till
                .get("/api/v1/cash-sessions/$session")
                .andExpect(status().isOk)
                .read<Number>("$.expectedCash")
                .toLong(),
        )
        assertEquals(listOf(4_000L, 480L, 0L), n.lines(id).map { it.second })
        assertEquals(4_480L, n.lines(id).sumOf { it.third })
        assertEquals(11_200 - 4_480, c.sale(advance).read<Number>("$.advanceBalance").toInt())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-036-31 a debit note is refused on a customer's advance`() {
        val c = company().withAdvances()
        val n = notes(c)
        val advance = c.advance()
        n
            .requestDebit(n.debitBody(advance))
            .expectError(409, "SAL_SALE_NOTE_NOT_ALLOWED")
            .andExpect(jsonPath("$.params.reason").value("ADVANCE"))
    }

    @Test
    fun `TC-SAL-036-32 the database keeps the advance's debit account and its balance across applications and credit notes`() {
        val c = company().withAdvances()
        val n = notes(c)
        val advance = c.advance()
        val clerk = signedIn(c.tenant, SALE_NOTE_CREATE, "sale.read", "bank.read")
        val id = n.requested(bankBody(n, c, advance, 4_480), clerk)
        n.authorized(id)
        val user = UUID.randomUUID()
        // Its own reference: the first note's is claimed (BR-TRE-018).
        val next = n.requested(bankBody(n, c, advance, 1_120, reference = "TRF-7002"), clerk)
        // A credit note on an advance debits the CUSTOMER_ADVANCES role's account, not the returns account (the guard).
        c.refused(
            "its returns (or, on an advance, customer advances) and IVA accounts are those the system roles name",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                "SELECT tenant_id, current_round_id, 'APPROVE', '$user', now() FROM sale_note WHERE id = '$next'",
            "UPDATE sale_note SET status = 'AUTORIZADA', fel_status = 'PENDIENTE', authorised_by = '$user', authorised_at = now(), " +
                "updated_by = '$user', version = version + 1, returns_account_id = (SELECT account_id FROM system_account " +
                "WHERE role = 'SALES_RETURNS' LIMIT 1), vat_account_id = (SELECT account_id FROM system_account " +
                "WHERE role = 'VAT_DEBIT' LIMIT 1), receivable_account_id = (SELECT ledger_account_id FROM bank_account " +
                "WHERE id = '${c.bank}') WHERE id = '$next'",
        )
        // The other way round, a credit note on an ordinary sale debiting the customer advances account is refused by the same guard.
        val plain = n.sale(100_000)
        val ordinary = n.requested(n.body(plain, lines = n.lines(1 to 1_000L)))
        c.refused(
            "its returns (or, on an advance, customer advances) and IVA accounts are those the system roles name",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                "SELECT tenant_id, current_round_id, 'APPROVE', '$user', now() FROM sale_note WHERE id = '$ordinary'",
            "UPDATE sale_note SET status = 'AUTORIZADA', fel_status = 'PENDIENTE', authorised_by = '$user', authorised_at = now(), " +
                "updated_by = '$user', version = version + 1, returns_account_id = (SELECT account_id FROM system_account " +
                "WHERE role = 'CUSTOMER_ADVANCES' LIMIT 1), vat_account_id = (SELECT account_id FROM system_account " +
                "WHERE role = 'VAT_DEBIT' LIMIT 1), receivable_account_id = (SELECT account_id FROM system_account " +
                "WHERE role = 'RECEIVABLES' LIMIT 1) WHERE id = '$ordinary'",
        )
        // A live application above what the credit notes left breaks both checks, by their own texts.
        val line = c.line(c.service, 1_000, 22_400)
        c
            .issue(c.body(listOf(line), extra = """"advanceApplications":[{"advanceSaleId":"$advance","amount":6720}]"""))
            .andExpect(status().isCreated)
        c.refused(
            "its live applications and credit notes take",
            "ALTER TABLE sale_advance_application DISABLE TRIGGER USER",
            "UPDATE sale_advance_application SET amount = amount + 2000, base = base + 2000 WHERE advance_sale_id = '$advance'",
            "SELECT public.sale_advance_holds('${c.tenant}', '$advance')",
        )
        c.refused(
            "its live applications to",
            "ALTER TABLE sale_advance_application DISABLE TRIGGER USER",
            "UPDATE sale_advance_application SET amount = amount + 2000, base = base + 2000 WHERE advance_sale_id = '$advance'",
            "SELECT public.sale_note_caps('${c.tenant}', '$advance')",
        )
    }

    private companion object {
        /** The test chart's 211020101 (Anticipos y Varios por pagar) stands for the demo's provisional 211020111. */
        const val ADVANCES = "211020101"
        const val ADVANCES_PATH = "/api/v1/customer-advances"
    }
}
