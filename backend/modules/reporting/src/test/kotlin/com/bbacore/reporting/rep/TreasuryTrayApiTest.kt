package com.bbacore.reporting.rep

import com.bbacore.reporting.rep.Dash.Companion.CAPITAL
import com.bbacore.reporting.rep.Dash.Companion.CASH
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * UC-REP-025, the treasury tray (slice 14g, BR-TRE-025): each kind gated by its document's own read code. The clock is at
 * 2026-11-17 in Guatemala.
 */
class TreasuryTrayApiTest : AbstractApiTest() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-17T18:00:00Z"))
    }

    private fun today(): LocalDate = clock.instant().atZone(ZoneId.of("America/Guatemala")).toLocalDate()

    private fun company() = Dash({ tenant, codes -> signedIn(tenant, *codes) }, ::today)

    /** A deposit into the company's bank account on [date], credited to capital; its id. */
    private fun Dash.deposit(
        date: String,
        amount: Long,
        reference: String,
    ): String =
        JsonPath.read(
            client("bank.read", "bank_movement.create", "account.read", "dimension.read")
                .post(
                    "/api/v1/bank-movements",
                    """{"kind":"DEPOSITO","bankAccountId":"$bank","date":"$date","amount":$amount,"bankReference":"$reference",""" +
                        """"concept":"Aporte","counterpartAccountId":"${id(CAPITAL)}"}""",
                    key(),
                ).andExpect(status().isCreated)
                .andReturn()
                .response.contentAsString,
            "$.id",
        )

    /**
     * Slice 14e: a deposit in transit of [amount] on [date] from a session and its confirmation, as rows of the owner with the
     * triggers off, each row's entry a manual one: credited in full on [bank]'s account from a statement line of its own when
     * [credited], else never credited (`NO_ACREDITADO`, borne by the company). The deposit's and the confirmation's ids.
     */
    private fun Dash.transitDeposit(
        date: LocalDate,
        amount: Long,
        credited: Boolean = false,
    ): Pair<UUID, UUID> {
        val cashier = UUID.randomUUID()
        val session = sessionInReview(cashier, UUID.randomUUID(), date)
        val deposit = UUID.randomUUID()
        val confirmation = UUID.randomUUID()
        val sent = post(date.toString(), TRANSIT, CASH, amount)
        val confirmed = post(date.toString(), if (credited) "111020101" else DIFFERENCE, TRANSIT, amount)
        val statement = UUID.randomUUID()
        val line = UUID.randomUUID()
        val confirmationRow =
            if (credited) {
                "INSERT INTO cash_deposit_confirmation (id, tenant_id, cash_deposit_id, cashier_id, kind, statement_line_id, " +
                    "bank_account_id, bank_ledger_account_id, confirmation_date, credited_amount, difference, entry_id, created_by) " +
                    "VALUES ('$confirmation', '$tenant', '$deposit', '$cashier', 'ACREDITADO', '$line', '$bank', " +
                    "'${id("111020101")}', '$date', $amount, 0, '$confirmed', '${UUID.randomUUID()}')"
            } else {
                "INSERT INTO cash_deposit_confirmation (id, tenant_id, cash_deposit_id, cashier_id, kind, confirmation_date, " +
                    "credited_amount, difference, shortage_bearer, difference_account_id, reason, entry_id, created_by) VALUES " +
                    "('$confirmation', '$tenant', '$deposit', '$cashier', 'NO_ACREDITADO', '$date', 0, ${-amount}, 'COMPANY', " +
                    "'${id(DIFFERENCE)}', 'El banco no lo registró', '$confirmed', '${UUID.randomUUID()}')"
            }
        if (credited) {
            owner(
                "ALTER TABLE bank_statement DISABLE TRIGGER USER",
                "ALTER TABLE bank_statement_line DISABLE TRIGGER USER",
                "INSERT INTO bank_statement (id, tenant_id, bank_account_id, year, month, is_first, opening_balance) " +
                    "VALUES ('$statement', '$tenant', '$bank', ${date.year}, ${date.monthValue}, true, 0)",
                "INSERT INTO bank_statement_line (id, tenant_id, statement_id, bank_account_id, kind, batch_no, position, line_date, " +
                    "amount, dedupe_key, source, created_by) VALUES ('$line', '$tenant', '$statement', '$bank', 'MOVIMIENTO', 1, 1, " +
                    "'$date', $amount, '$date|$amount|BOL|1', 'MANUAL', '${UUID.randomUUID()}')",
                "ALTER TABLE bank_statement_line ENABLE TRIGGER USER",
                "ALTER TABLE bank_statement ENABLE TRIGGER USER",
            )
        }
        owner(
            "ALTER TABLE cash_deposit DISABLE TRIGGER USER",
            "ALTER TABLE cash_deposit_confirmation DISABLE TRIGGER USER",
            "INSERT INTO cash_deposit (id, tenant_id, cash_session_id, bank_account_id, debit_account_id, credit_account_id, " +
                "deposit_date, amount, slip_reference, status, entry_id, created_by, in_transit) VALUES ('$deposit', '$tenant', " +
                "'$session', '$bank', '${id(TRANSIT)}', '${id(CASH)}', '$date', $amount, 'BOL-TRANSITO', 'CONFIRMADO', '$sent', " +
                "'$cashier', true)",
            confirmationRow,
            "ALTER TABLE cash_deposit_confirmation ENABLE TRIGGER USER",
            "ALTER TABLE cash_deposit ENABLE TRIGGER USER",
        )
        return deposit to confirmation
    }

    @Test
    fun `TC-REP-025-05 a deposit in transit moves cash within the company, its confirmation is the bank's side (slice 14e)`() {
        val c = company()
        val (deposit, confirmation) = c.transitDeposit(LocalDate.parse("2026-11-16"), 40_000)
        val json = c.client("cash.read").get(PATH).json()
        assertEquals(
            listOf(deposit.toString(), confirmation.toString()),
            JsonPath.read<List<String>>(json, "$.items[*].id"),
            "same day: by kind, the deposit before its confirmation",
        )
        assertEquals(listOf("CASH_DEPOSIT", "CASH_DEPOSIT_CONFIRMATION"), JsonPath.read<List<String>>(json, "$.items[*].kind"))
        // Never credited, the deposit's amount leaves the cash; the deposit itself is a transfer to the transit account, its
        // intended bank named only as the destination, so it is listed under that bank but never as the bank's own.
        assertEquals(listOf("TRASPASO", "SALIDA"), JsonPath.read<List<String>>(json, "$.items[*].direction"))
        assertEquals(listOf(40_000L, 40_000L), JsonPath.read<List<Number>>(json, "$.items[*].amount").map { it.toLong() })
        assertEquals(listOf("CONFIRMADO", "REGISTRADA"), JsonPath.read<List<String>>(json, "$.items[*].documentStatus"))
        assertEquals(listOf(null, null), JsonPath.read<List<Map<String, Any?>>>(json, "$.items").map { it["bankAccount"] })
        val underBank = c.client("cash.read").get(PATH, "bankAccountId" to c.bank.toString()).json()
        assertEquals(listOf(deposit.toString()), JsonPath.read<List<String>>(underBank, "$.items[*].id"), "by its destination")
    }

    @Test
    fun `TC-REP-025-06 a credited deposit's confirmation is the collection on the bank credited (slice 14e)`() {
        val c = company()
        val (deposit, confirmation) = c.transitDeposit(LocalDate.parse("2026-11-16"), 25_000, credited = true)
        val json = c.client("cash.read").get(PATH, "kind" to "CASH_DEPOSIT_CONFIRMATION").json()
        assertEquals(listOf(confirmation.toString()), JsonPath.read<List<String>>(json, "$.items[*].id"))
        assertEquals("ENTRADA", JsonPath.read(json, "$.items[0].direction"))
        assertEquals(25_000L, JsonPath.read<Number>(json, "$.items[0].amount").toLong())
        assertEquals(c.bank.toString(), JsonPath.read(json, "$.items[0].bankAccount.id"))
        assertEquals("CONTABILIZADO", JsonPath.read(json, "$.items[0].status"))
        // Both under the bank: the deposit by its destination, the confirmation as the bank's own collection.
        val underBank = c.client("cash.read").get(PATH, "bankAccountId" to c.bank.toString()).json()
        assertEquals(listOf(deposit.toString(), confirmation.toString()), JsonPath.read<List<String>>(underBank, "$.items[*].id"))
        // Not for a holder of bank.read alone: the confirmation is read as the deposits are (UC-POS-023's cash.read).
        assertEquals(emptyList<String>(), JsonPath.read<List<String>>(c.client("bank.read").get(PATH).json(), "$.items[*].id"))
    }

    @Test
    fun `TC-REP-025-01 every kind the session reads, newest first, with its direction, amount and status`() {
        val c = company()
        // A sale is dated at most five days back (its DTE's deadline), so the month's documents fall from the 12th.
        val sale = c.sale(11_200, LocalDate.parse("2026-11-12"))
        val receipt = c.receipt(sale, 11_200, LocalDate.parse("2026-11-13"))
        val voided = c.receipt(c.sale(5_600, LocalDate.parse("2026-11-12")), 5_600, LocalDate.parse("2026-11-14"))
        c.voidReceipt(voided)
        val deposit = c.deposit("2026-11-16", 300_000, "DEP-1")
        c.deposit("2026-10-10", 1_000, "DEP-OCT")
        val reader = c.client("receipt.read", "bank.read", "payment.read", "advance.read", "cash.read")

        val json = reader.get(PATH).json()
        assertEquals(listOf(deposit, voided, receipt), JsonPath.read<List<String>>(json, "$.items[*].id"), "the current month only")
        assertEquals(listOf("BANK_MOVEMENT", "RECEIPT", "RECEIPT"), JsonPath.read<List<String>>(json, "$.items[*].kind"))
        assertEquals(listOf("ENTRADA", "ENTRADA", "ENTRADA"), JsonPath.read<List<String>>(json, "$.items[*].direction"))
        assertEquals(listOf(300_000L, 5_600L, 11_200L), JsonPath.read<List<Number>>(json, "$.items[*].amount").map { it.toLong() })
        assertEquals(listOf("CONTABILIZADO", "ANULADO", "CONTABILIZADO"), JsonPath.read<List<String>>(json, "$.items[*].status"))
        assertEquals("ANULADO", JsonPath.read(json, "$.items[1].documentStatus"))
        assertEquals(c.bank.toString(), JsonPath.read(json, "$.items[0].bankAccount.id"))
        assertEquals("DEP-1", JsonPath.read(json, "$.items[0].number"))
        assertEquals(receipt, JsonPath.read(json, "$.items[2].linkId"))
        assertFalse(JsonPath.read<Boolean>(json, "$.page.hasNext"))

        val oldest = reader.get(PATH, "from" to "2026-10-01", "to" to "2026-11-30", "sort" to "date", "size" to "1").json()
        assertEquals("DEP-OCT", JsonPath.read(oldest, "$.items[0].number"))
        assertEquals(true, JsonPath.read<Boolean>(oldest, "$.page.hasNext"))
    }

    @Test
    fun `TC-REP-025-02 a kind the session may not read is not listed, none of the codes is refused`() {
        val c = company()
        val receipt = c.receipt(c.sale(11_200), 11_200)
        c.deposit("2026-11-10", 300_000, "DEP-1")
        val json = c.client("receipt.read").get(PATH).json()
        assertEquals(listOf(receipt), JsonPath.read<List<String>>(json, "$.items[*].id"))
        val asked = c.client("receipt.read").get(PATH, "kind" to "BANK_MOVEMENT").json()
        assertEquals(0, JsonPath.read<List<Any>>(asked, "$.items").size)
        c.client("sale.read").get(PATH).andExpect(status().isForbidden)
        // Another company's documents never show.
        val other = company()
        assertEquals(0, JsonPath.read<List<Any>>(other.client("receipt.read", "bank.read").get(PATH).json(), "$.items").size)
    }

    @Test
    fun `TC-REP-025-09 the money credit notes give back, in cash and to a bank account, for who reads sales`() {
        val c = company()
        val returns = c.id(Dash.DISCOUNT)
        c.owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${c.tenant}', 'SALES_RETURNS', '$returns')")
        val terminal = UUID.randomUUID()
        c.owner(
            "INSERT INTO cash_terminal (id, tenant_id, branch_id, code, name, created_by, updated_by) VALUES ('$terminal', " +
                "'${c.tenant}', '${c.branch}', 'T1', 'Caja 1', '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
        )
        val clerk = c.client("sale.create", "sale.read", "cash.operate", "sale_note.create", "bank.read")
        clerk
            .post("/api/v1/cash-sessions", """{"branchId":"${c.branch}","openingFloat":100000,"terminalId":"$terminal"}""", key())
            .andExpect(status().isCreated)
        val service = c.product("SERVICIO", 11_200)
        val cash =
            JsonPath.read<String>(
                clerk
                    .post(
                        "/api/v1/sales",
                        """{"customerId":"${c.customer}","saleDate":"${today()}","branchId":"${c.branch}","condition":"CONTADO",""" +
                            """"lines":[{"productId":"$service","quantity":1000,"unitPrice":11200}]}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            )

        fun note(body: String): String =
            JsonPath.read(
                clerk
                    .post(
                        "/api/v1/sale-notes/credit",
                        """{"reasonKind":"DESCUENTO","reason":"Descuento pactado","noteDate":"${today()}",$body}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            )

        val toBank =
            note(
                """"saleId":"$cash","refundForm":"BANCO","bankAccountId":"${c.bank}","reference":"TRF-NCV",""" +
                    """"lines":[{"saleLineNo":1,"amount":2000}]""",
            )
        // In cash, with a supervisor's co-signature: authorised at once.
        val boss = TestUsers.createUser(c.tenant, "sale_note.authorize")
        val proof =
            JsonPath.read<String>(
                clerk
                    .post(
                        "/api/v1/auth/co-signatures",
                        """{"purpose":"CREDIT_NOTE","subject":{"saleId":"$cash","refundForm":"EFECTIVO","total":1000},""" +
                            """"reason":"Autorizado en caja","email":"${boss.email}","password":"${TestUsers.PASSWORD}"}""",
                    ).andExpect(status().isCreated)
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            )
        val inCash =
            note(""""saleId":"$cash","refundForm":"EFECTIVO","coSignatureId":"$proof","lines":[{"saleLineNo":1,"amount":1000}]""")
        // One that lowers a credit sale's balance moves no money: not listed.
        note(""""saleId":"${c.sale(11_200)}","refundForm":"SALDO","lines":[{"saleLineNo":1,"amount":500}]""")

        val reader = c.client("sale.read", "receipt.read")
        val json = reader.get(PATH, "kind" to "SALE_NOTE_REFUND").json()
        // Same day: newest number first, the cash note's.
        assertEquals(listOf(inCash, toBank), JsonPath.read<List<String>>(json, "$.items[*].id"))
        assertEquals(listOf(inCash, toBank), JsonPath.read<List<String>>(json, "$.items[*].linkId"))
        assertEquals(listOf("SALIDA", "SALIDA"), JsonPath.read<List<String>>(json, "$.items[*].direction"))
        assertEquals(listOf(1_000L, 2_000L), JsonPath.read<List<Number>>(json, "$.items[*].amount").map { it.toLong() })
        assertEquals(listOf("CONTABILIZADO", "PENDIENTE"), JsonPath.read<List<String>>(json, "$.items[*].status"))
        assertEquals(listOf("AUTORIZADA", "PENDIENTE"), JsonPath.read<List<String>>(json, "$.items[*].documentStatus"))
        assertEquals(null, JsonPath.read<Any?>(json, "$.items[0].bankAccount"))
        assertEquals(c.bank.toString(), JsonPath.read(json, "$.items[1].bankAccount.id"))
        val underBank = reader.get(PATH, "kind" to "SALE_NOTE_REFUND", "bankAccountId" to c.bank.toString()).json()
        assertEquals(listOf(toBank), JsonPath.read<List<String>>(underBank, "$.items[*].id"))
        // A request taken back never posted: rejected for the tray, its own state kept.
        val version = c.query("SELECT version FROM sale_note WHERE id = ?::uuid", toBank).single()["version"].toString()
        clerk.post("/api/v1/sale-notes/$toBank/withdraw", "{}", ifMatch(version)).andExpect(status().isOk)
        val after = reader.get(PATH, "kind" to "SALE_NOTE_REFUND", "status" to "RECHAZADO").json()
        assertEquals(listOf("RETIRADA"), JsonPath.read<List<String>>(after, "$.items[*].documentStatus"))
        // Not without sale.read.
        val none = c.client("receipt.read").get(PATH, "kind" to "SALE_NOTE_REFUND").json()
        assertEquals(0, JsonPath.read<List<Any>>(none, "$.items").size)
    }

    @Test
    fun `TC-REP-025-10 a customer refund, by its own read code (T-REF part 5b)`() {
        val c = company()
        for ((role, code) in listOf("SALES_RETURNS" to Dash.DISCOUNT, "CUSTOMER_REFUNDS_PAYABLE" to "211020110")) {
            c.owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${c.tenant}', '$role', '${c.id(code)}')")
        }
        val sale = c.sale(11_200)
        c.receipt(sale, 11_200)
        val note =
            JsonPath.read<String>(
                c
                    .client("sale.read", "sale_note.create")
                    .post(
                        "/api/v1/sale-notes/credit",
                        """{"saleId":"$sale","reasonKind":"DESCUENTO","reason":"Descuento pactado","noteDate":"${today()}",""" +
                            """"refundForm":"SALDO","lines":[{"saleLineNo":1,"amount":3000}]}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            )
        val supervisor = c.client("sale.read", "sale_note.authorize")
        val noteVersion = c.query("SELECT version FROM sale_note WHERE id = ?::uuid", note).single()["version"].toString()
        supervisor.post("/api/v1/sale-notes/$note/authorize", "{}", ifMatch(noteVersion)).andExpect(status().isOk)
        val refund =
            JsonPath.read<String>(
                c
                    .client("customer_refund.read", "customer_refund.prepare", "bank.read")
                    .post(
                        "/api/v1/customer-refunds",
                        """{"saleId":"$sale","amount":3000,"refundDate":"${today()}","method":"TRANSFERENCIA",""" +
                            """"bankAccountId":"${c.bank}","reference":"TRF-RCL"}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .andReturn()
                    .response.contentAsString,
                "$.id",
            )
        val reader = c.client("customer_refund.read")

        fun row() = reader.get(PATH, "kind" to "CUSTOMER_REFUND").json()
        assertEquals(listOf(refund), JsonPath.read<List<String>>(row(), "$.items[*].linkId"))
        assertEquals("SALIDA", JsonPath.read(row(), "$.items[0].direction"))
        assertEquals("PENDIENTE", JsonPath.read(row(), "$.items[0].status"))
        assertEquals(3_000L, JsonPath.read<Number>(row(), "$.items[0].amount").toLong())
        val version = c.query("SELECT version FROM customer_refund WHERE id = ?::uuid", refund).single()["version"].toString()
        c
            .client("customer_refund.read", "customer_refund.approve")
            .post("/api/v1/customer-refunds/$refund/approve", null, ifMatch(version))
            .andExpect(status().isOk)
        assertEquals("CONTABILIZADO", JsonPath.read(row(), "$.items[0].status"))
        assertEquals(c.bank.toString(), JsonPath.read(row(), "$.items[0].bankAccount.id"))
        // Not without customer_refund.read, whatever else the session reads.
        val none = c.client("sale.read", "bank.read").get(PATH, "kind" to "CUSTOMER_REFUND").json()
        assertEquals(0, JsonPath.read<List<Any>>(none, "$.items").size)
    }

    @Test
    fun `TC-REP-025-03 the filters, and each bad parameter named`() {
        val c = company()
        val receipt = c.receipt(c.sale(11_200), 11_200)
        val deposit = c.deposit("2026-11-10", 300_000, "DEP-1")
        val other = c.bankAccount("111020102")
        val reader = c.client("receipt.read", "bank.read")

        fun ids(vararg query: Pair<String, String>) = JsonPath.read<List<String>>(reader.get(PATH, *query).json(), "$.items[*].id")
        assertEquals(listOf(deposit), ids("kind" to "BANK_MOVEMENT"))
        // The receipt is today's, the deposit the 10th's: newest first.
        assertEquals(listOf(receipt, deposit), ids("bankAccountId" to "${c.bank}"))
        assertEquals(emptyList<String>(), ids("bankAccountId" to "$other"))
        assertEquals(emptyList<String>(), ids("status" to "ANULADO"))
        assertEquals(listOf(receipt, deposit), ids("status" to "CONTABILIZADO", "status" to "ANULADO"))
        for (query in listOf(
            listOf("from" to "2026-11-30", "to" to "2026-11-01") to "from",
            listOf("from" to "2025-11-01", "to" to "2026-11-30") to "from",
            listOf("from" to "2026-1-01") to "from",
            listOf("kind" to "SALE") to "kind",
            listOf("status" to "PAGADO") to "status",
            listOf("bankAccountId" to "x") to "bankAccountId",
            listOf("x" to "1") to "x",
        )) {
            reader
                .get(PATH, *query.first.toTypedArray())
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("QUERY_PARAM_INVALID"))
                .andExpect(jsonPath("$.params.param").value(query.second))
        }
    }

    private companion object {
        const val PATH = "/api/v1/reports/treasury-tray"

        /** V41's 111020115 "Depositos en transito", the demo's `CASH_IN_TRANSIT` (slice 14e). */
        const val TRANSIT = "111020115"

        /** A posting expense account standing for `CASH_DIFFERENCE` (a never-credited deposit's debit). */
        const val DIFFERENCE = "613010101"
    }
}
