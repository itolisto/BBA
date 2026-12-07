package com.bbacore.integrations.rec

import com.bbacore.integrations.api.SimulatedMode
import com.bbacore.integrations.pos.PosDesk
import com.bbacore.integrations.sal.SaleTestBase
import com.bbacore.integrations.sal.SalesCompany
import com.bbacore.integrations.sal.body
import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.ifMatch
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * The bank reconciliation with the documents of `purchasing` and `sales` (UseCase-TRE.md, "Where these tests live"): TC-TRE-011-02,
 * TC-TRE-011-07, TC-TRE-013-04, TC-TRE-013-09, TC-TRE-013-10, TC-TRE-021-01 and TC-TRE-022-02. They run here, the lowest module above
 * both, as the cash sessions' tests do. The clock is fixed at noon of 2026-11-26 in Guatemala, so the month reconciled is November.
 */
class ReconciliationDocumentsApiTest : SaleTestBase() {
    @BeforeEach
    fun fixedToday() {
        clock.setTo(Instant.parse("2026-11-26T18:00:00Z"))
    }

    /** A company of the sales fixture with the people and the documents of the reconciliation. */
    private inner class Bank(
        val c: SalesCompany = company(),
    ) {
        val till: PosDesk = till(c)
        val desk = desk(c)
        val reconciler: TestClient = signedIn(c.tenant, "bank.read", "bank.reconcile", "bank_movement.create")
        val approver: TestClient = signedIn(c.tenant, "bank.read", "bank.approve", "bank_movement.void")
        val accountant: TestClient = signedIn(c.tenant, "journal.post", "journal.read")
        val journalVoider: TestClient = signedIn(c.tenant, "journal.read", "journal.void")
        val payer: TestClient = signedIn(c.tenant, "payment.read", "payment.prepare", "supplier_invoice.read", "supplier.read", "bank.read")
        val payApprover: TestClient = signedIn(c.tenant, "payment.read", "payment.approve", "payment.void", "supplier_invoice.read")
        val buyer: TestClient = signedIn(c.tenant, "supplier_invoice.read", "supplier_invoice.post")
        val supplier: UUID by lazy { supplier() }

        fun day(n: Int): LocalDate = LocalDate.of(2026, 11, n)

        fun entryOf(
            type: String,
            id: Any,
        ): UUID =
            c
                .query(
                    "SELECT id FROM journal_entry WHERE document_type = ? AND document_id = ?::uuid AND document_purpose = 'MAIN'",
                    type,
                    id.toString(),
                ).single()["id"] as UUID

        // ---- documents ----------------------------------------------------------------------------------------------------------

        fun movement(
            amount: Long,
            date: LocalDate,
            reference: String = "MOV-${UUID.randomUUID().toString().take(6)}",
        ): UUID {
            val kind = if (amount > 0) "DEPOSITO" else "NOTA_DEBITO_BANCARIA"
            val other = if (amount > 0) "111020115" else "613010102"
            val body =
                """{"kind":"$kind","bankAccountId":"${c.bank}","date":"$date","amount":${kotlin.math.abs(
                    amount,
                )},"bankReference":"$reference",""" +
                    """"concept":"Movimiento","counterpartAccountId":"${c.account(other)}"}"""
            return UUID.fromString(reconciler.post("/api/v1/bank-movements", body, key()).andExpect(status().isCreated).read("$.id"))
        }

        fun manual(
            amount: Long,
            date: LocalDate,
        ): UUID {
            val bank = """{"accountId":"${c.account("111020101")}","debit":${maxOf(amount, 0)},"credit":${maxOf(-amount, 0)}}"""
            val other = """{"accountId":"${c.account("311010101")}","debit":${maxOf(-amount, 0)},"credit":${maxOf(amount, 0)}}"""
            return UUID.fromString(
                accountant
                    .post("/api/v1/journal-entries", """{"date":"$date","concept":"Manual","lines":[$bank,$other]}""", key())
                    .andExpect(status().isCreated)
                    .read("$.id"),
            )
        }

        /** A posted supplier payment of [amount] cents by cheque [cheque], dated [date]; answers its id. */
        fun payment(
            amount: Long,
            cheque: String,
            date: LocalDate = c.today(),
        ): String {
            c.role("SUPPLIERS", "211010101")
            val invoice =
                buyer
                    .post(
                        "/api/v1/supplier-invoices",
                        """{"supplierId":"$supplier","dteType":"FACT","dteSeries":"A1","dteNumber":"D${UUID.randomUUID().toString().take(
                            8,
                        )}",""" +
                            """"invoiceDate":"${day(1)}","branchId":"${c.b1}","vatCredit":false,""" +
                            """"lines":[{"kind":"GASTO","description":"Servicio","accountId":"${c.account("612010109")}",""" +
                            """"quantity":1000,"unitPrice":$amount}]}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            val id =
                payer
                    .post(
                        "/api/v1/supplier-payments",
                        """{"supplierId":"$supplier","bankAccountId":"${c.bank}","method":"CHEQUE","reference":"$cheque",""" +
                            """"paymentDate":"$date","lines":[{"invoiceId":"$invoice","amount":$amount}]}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            payApprover.post("/api/v1/supplier-payments/$id/approve", null, ifMatch(paymentVersion(id))).andExpect(status().isOk)
            return id
        }

        fun paymentVersion(id: String): Long = payApprover.get("/api/v1/supplier-payments/$id").read<Number>("$.version").toLong()

        /** A cash sale of [amount] received on the bank account; answers its id. */
        fun bankSale(amount: Long): String =
            c.issued(
                c.body(
                    listOf(c.line(c.service, 1000, amount)),
                    customer = c.finalConsumer,
                    condition = "CONTADO",
                    extra = """"receivedIn":{"kind":"BANK_ACCOUNT","bankAccountId":"${c.bank}"}""",
                ),
            )

        /** A receipt by transfer into the bank account collecting a credit sale of [amount]; answers its id. */
        fun receipt(amount: Long): String {
            val sale = desk.sale(amount)
            return desk.recorded(
                desk.body(listOf(sale to amount), form = "TRANSFERENCIA", bank = c.bank, reference = "TRF-${(100_000..999_999).random()}"),
            )
        }

        // ---- the reconciliation -------------------------------------------------------------------------------------------------

        fun import(
            lines: List<Pair<LocalDate, Long>>,
            opening: Long? = 0,
            references: List<String?> = lines.map { null },
        ): UUID {
            val body =
                """{"year":2026,"month":11,"source":"MANUAL",""" + (opening?.let { """"openingBalance":$it,""" } ?: "") +
                    """"lines":[${lines.mapIndexed { i, (d, a) ->
                        """{"date":"$d","amount":$a""" + (references[i]?.let { ""","reference":"$it"""" } ?: "") + "}"
                    }.joinToString(",")}]}"""
            val result = reconciler.post("/api/v1/bank-accounts/${c.bank}/statements", body, key())
            check(result.andReturn().response.status in setOf(200, 201)) { result.body() }
            return UUID.fromString(result.read("$.id"))
        }

        fun lineId(
            statement: UUID,
            amount: Long,
        ): UUID =
            c
                .query(
                    "SELECT id FROM bank_statement_line WHERE statement_id = ? AND amount = ? AND status = 'PENDIENTE' ORDER BY id LIMIT 1",
                    statement,
                    amount,
                ).single()["id"] as UUID

        fun match(
            statement: UUID,
            line: UUID,
            entry: UUID,
        ): ResultActions =
            reconciler.post(
                "/api/v1/bank-statements/$statement/matches",
                """{"lineIds":["$line"],"items":[{"entryId":"$entry","lineNo":${bankLineNo(entry)}}]}""",
                key(),
            )

        fun matched(
            statement: UUID,
            amount: Long,
            entry: UUID,
        ): UUID = UUID.fromString(match(statement, lineId(statement, amount), entry).andExpect(status().isCreated).read("$.id"))

        /** The line of [entry] on the bank's ledger account. */
        fun bankLineNo(entry: UUID): Int =
            c
                .query("SELECT line_no FROM journal_entry_line WHERE entry_id = ? AND account_id = ?", entry, c.account("111020101"))
                .single()["line_no"] as Int

        fun statementVersion(statement: UUID): Long =
            (c.query("SELECT version FROM bank_statement WHERE id = ?", statement).single()["version"] as Number).toLong()

        fun close(
            statement: UUID,
            closing: Long,
        ): ResultActions =
            reconciler.post(
                "/api/v1/bank-statements/$statement/close",
                """{"closingBalance":$closing}""",
                ifMatch(statementVersion(statement)),
            )

        fun reopen(statement: UUID): ResultActions =
            approver.post("/api/v1/bank-statements/$statement/reopen", """{"reason":"Corregir"}""", ifMatch(statementVersion(statement)))

        /** An active supplier taken through its round, as the owner role (`SalePurchaseVoidApiTest`'s fixture). */
        private fun supplier(): UUID {
            val id = UUID.randomUUID()
            val round = UUID.randomUUID()

            fun step(kind: String) =
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) VALUES ('${c.tenant}', '$round', '$kind', " +
                    "'${UUID.randomUUID()}', now())"
            c.owner(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                    "VALUES ('$round', '${c.tenant}', 'SUPPLIER', '$id', 1, now())",
                step("SUBMIT"),
                "INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, " +
                    "vat_regime, isr_withholding_mode, isr_paid_directly, usual_purchase_type, currency, payment_method, " +
                    "bank_account_type, credit_limit, credit_days, fiscal_verified, legal_docs_reviewed, due_diligence_done, " +
                    "conflict_of_interest_reviewed, created_by, updated_by) VALUES ('$id', '${c.tenant}', 'PRV-2026-000901', " +
                    "'PENDIENTE_VALIDACION', '$round', 'Distribuidora La Fe, S.A.', '7300001', 'UTILIDADES', 'GENERAL_12', 'NO_APLICA', " +
                    "false, 'INVENTARIO', 'GTQ', 'CHEQUE', 'MONETARIA', 0, 30, true, true, true, true, " +
                    "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
                step("VALIDATE"),
                "UPDATE supplier SET status = 'PENDIENTE_APROBACION', version = version + 1 WHERE id = '$id'",
                step("APPROVE"),
                "UPDATE supplier SET status = 'ACTIVO', version = version + 1 WHERE id = '$id'",
            )
            return id
        }
    }

    @Test
    fun `TC-TRE-011-02 each kind of book item`() {
        val b = Bank()
        val c = b.c
        val movement = b.entryOf("BANK_MOVEMENT", b.movement(11_000, b.day(20)))
        val payment = b.payment(22_000, "123456")
        val sale = b.bankSale(33_000)
        val receipt = b.receipt(44_000)
        val session = b.till.opened()
        b.till.sold(55_000)
        val deposit = b.till.deposited(session, 55_000)
        val manual = b.manual(66_000, b.day(21))
        // Stage 2: a card sale at the counter, settled by its processor (UC-TRE-015, matched when recorded).
        val card = b.till.sold(77_000, kind = "CARD")
        val cardTotal =
            c.accountant
                .get("/api/v1/sales/$card")
                .read<Number>("$.total")
                .toLong()
        val s = b.import(listOf(11_000L, -22_000L, 33_000L, 44_000L, 55_000L, 66_000L, cardTotal).map { b.day(26) to it })
        val entries =
            listOf(
                11_000L to movement,
                -22_000L to b.entryOf("SUPPLIER_PAYMENT", payment),
                33_000L to b.entryOf("SALE", sale),
                44_000L to b.entryOf("RECEIPT", receipt),
                55_000L to b.entryOf("CASH_DEPOSIT", deposit),
                66_000L to manual,
            )
        entries.forEach { (amount, entry) -> b.matched(s, amount, entry) }
        b.reconciler
            .post(
                "/api/v1/card-settlements",
                """{"statementLineId":"${b.lineId(s, cardTotal)}","bankAccountId":"${c.bank}","date":"${b.day(26)}",""" +
                    """"processor":"VisaNet","processorReference":"LIQ-1","gross":$cardTotal,"fee":0,"concept":"Liquidación"}""",
                key(),
            ).andExpect(status().isCreated)
        assertEquals(0, c.query("SELECT 1 FROM bank_statement_line WHERE statement_id = ? AND status = 'PENDIENTE'", s).size)
        val items = b.reconciler.get("/api/v1/bank-statements/$s/book-items", "matched" to "true")
        val byAmount = items.read<List<Map<String, Any?>>>("$.items").associateBy { (it["amount"] as Number).toLong() }
        assertEquals("BANK_MOVEMENT", (byAmount.getValue(11_000)["document"] as Map<*, *>)["type"])
        assertEquals("SUPPLIER_PAYMENT", (byAmount.getValue(-22_000)["document"] as Map<*, *>)["type"])
        assertEquals("123456", byAmount.getValue(-22_000)["bankReference"])
        assertEquals("Distribuidora La Fe, S.A.", byAmount.getValue(-22_000)["party"])
        assertEquals("SALE", (byAmount.getValue(33_000)["document"] as Map<*, *>)["type"])
        assertEquals("RECEIPT", (byAmount.getValue(44_000)["document"] as Map<*, *>)["type"])
        assertTrue((byAmount.getValue(44_000)["bankReference"] as String).startsWith("TRF-"))
        assertEquals("CASH_DEPOSIT", (byAmount.getValue(55_000)["document"] as Map<*, *>)["type"])
        assertTrue((byAmount.getValue(55_000)["bankReference"] as String).startsWith("BOL-"))
        assertEquals(null, byAmount.getValue(66_000)["document"])
        assertEquals("CARD_SETTLEMENT", (byAmount.getValue(cardTotal)["document"] as Map<*, *>)["type"])
        assertTrue(byAmount.values.all { it["match"] != null })
        assertEquals(7, auditEvents(c.tenant, "bank_match.create").size)
    }

    @Test
    fun `TC-TRE-021-01 what is a book item`() {
        val b = Bank()
        val c = b.c
        b.movement(1_000, b.day(3))
        val voided = b.movement(2_000, b.day(4))
        b.approver.post("/api/v1/bank-movements/$voided/void", """{"reason":"Error"}""", ifMatch(1)).andExpect(status().isOk)
        b.payment(3_000, "777001")
        b.receipt(4_000)
        val session = b.till.opened()
        b.till.sold(5_000)
        b.till.deposited(session, 5_000)
        b.manual(6_000, b.day(5))
        b.movement(7_000, LocalDate.of(2026, 12, 1)) // after the month end
        b.manual(8_000, b.day(6)).also { /* the other side, 311010101, is another account's line */ }
        val s = b.import(listOf(b.day(26) to 1L))
        val items = b.reconciler.get("/api/v1/bank-statements/$s/book-items", "size" to "50").read<List<Map<String, Any?>>>("$.items")
        assertEquals(
            listOf(1_000L, -3_000L, 4_000L, 5_000L, 6_000L, 8_000L).sorted(),
            items.map { (it["amount"] as Number).toLong() }.sorted(),
        )
        val payment = items.single { (it["amount"] as Number).toLong() == -3_000L }
        assertEquals("777001", payment["bankReference"])
        assertEquals("Distribuidora La Fe, S.A.", payment["party"])
        assertTrue((items.single { (it["amount"] as Number).toLong() == 4_000L }["party"] as String).isNotBlank())
        assertEquals(null, items.single { (it["amount"] as Number).toLong() == 6_000L }["document"])
        assertTrue(c.query("SELECT 1 FROM journal_entry WHERE status = 'VOIDED'").isNotEmpty())
    }

    @Test
    fun `TC-TRE-022-02 what is proposed`() {
        val b = Bank()
        b.payment(849_600, "123", date = b.day(2))
        b.receipt(100_000)
        b.movement(50_000, b.day(1))
        b.movement(50_000, LocalDate.of(2026, 6, 1))
        b.movement(70_000, b.day(28))
        val s =
            b.import(
                listOf(b.day(5) to -849_600L, b.day(26) to 100_000L, b.day(26) to 100_000L, b.day(20) to 50_000L, b.day(20) to 70_000L),
                references = listOf("000123", null, null, null, null),
            )
        val before = b.statementVersion(s)
        val answer = b.reconciler.get("/api/v1/bank-statements/$s/suggestions").andExpect(status().isOk)
        val pairs = answer.read<List<Map<String, Any?>>>("$.items")
        assertEquals(2, pairs.size, answer.body())
        val cheque = pairs.single { ((it["line"] as Map<*, *>)["amount"] as Number).toLong() == -849_600L }
        assertEquals("REFERENCE", cheque["reason"])
        assertEquals(-3, (cheque["days"] as Number).toInt())
        val dated = pairs.single { ((it["line"] as Map<*, *>)["amount"] as Number).toLong() == 50_000L }
        assertEquals("DATE", dated["reason"])
        assertEquals("2026-11-01", (dated["item"] as Map<*, *>)["date"])
        assertEquals(before, b.statementVersion(s), "nothing written")
        // A matched line or item is never proposed.
        b.match(s, b.lineId(s, -849_600), UUID.fromString((cheque["item"] as Map<*, *>)["entryId"] as String)).andExpect(status().isCreated)
        assertEquals(
            1,
            b.reconciler
                .get("/api/v1/bank-statements/$s/suggestions")
                .read<List<Any>>("$.items")
                .size,
        )
    }

    @Test
    fun `TC-TRE-011-07 a match and a void at once`() {
        repeat(RACES) {
            val b = Bank()
            val payment = b.payment(10_000, "5550$it")
            val entry = b.entryOf("SUPPLIER_PAYMENT", payment)
            val s = b.import(listOf(b.day(26) to -10_000L))
            val line = b.lineId(s, -10_000)
            val version = b.paymentVersion(payment)
            val (matched, voided) =
                b.desk.concurrently(
                    { b.match(s, line, entry) },
                    {
                        b.payApprover.post("/api/v1/supplier-payments/$payment/void", """{"reason":"Pagado por error"}""", ifMatch(version))
                    },
                )
            val m = matched.andReturn().response.status
            val v = voided.andReturn().response.status
            assertEquals(200, v, voided.body())
            if (m == 201) {
                assertEquals(1, b.c.query("SELECT 1 FROM bank_match WHERE status = 'ACTIVA'").size)
            } else {
                assertEquals(422, m, matched.body())
                assertEquals("VOIDED", matched.read<String>("$.params.reason"))
            }
        }
    }

    @Test
    fun `TC-TRE-013-04 a voided match and a pending sale`() {
        val b = Bank()
        val payment = b.payment(10_000, "880001")
        mode(SimulatedMode.UNREACHABLE)
        val sale = b.bankSale(20_000)
        mode(SimulatedMode.SUCCEED)
        assertEquals("PENDIENTE", b.c.felStatus(sale))
        val s = b.import(listOf(b.day(26) to -10_000L, b.day(26) to 20_000L))
        val paid = b.matched(s, -10_000, b.entryOf("SUPPLIER_PAYMENT", payment))
        b.matched(s, 20_000, b.entryOf("SALE", sale))
        b.payApprover
            .post("/api/v1/supplier-payments/$payment/void", """{"reason":"Error"}""", ifMatch(b.paymentVersion(payment)))
            .andExpect(status().isOk)
        val number = b.c.query("SELECT number FROM journal_entry WHERE id = ?", b.entryOf("SUPPLIER_PAYMENT", payment)).single()["number"]
        b.close(s, 10_000).expectError(409, "TRE_RECONCILIATION_MATCH_VOIDED").andExpect(jsonPath("$.params.entries[0]").value(number))
        b.reconciler
            .deleteWith("/api/v1/bank-statements/$s/matches/$paid", """{"reason":"Pago anulado"}""", ifMatch(1))
            .andExpect(status().isOk)
        b.close(s, 10_000).expectError(409, "TRE_RECONCILIATION_DOCUMENT_PENDING").andExpect(jsonPath("$.params.holder").value("SALE"))
        runWorkerFor(b.c)
        assertEquals("CERTIFICADO", b.c.felStatus(sale))
        b.close(s, 10_000).andExpect(status().isOk)
    }

    @Test
    fun `TC-TRE-013-09 every module's void is refused while its item is reconciled`() {
        val b = Bank()
        val c = b.c
        val payment = b.payment(10_000, "990001")
        val receipt = b.receipt(20_000)
        val open = b.till.opened()
        b.till.sold(30_000)
        val openDeposit = b.till.deposited(open, 30_000)
        val closing = b.till.opened(by = b.till.cashier2)
        b.till.sold(40_000, by = b.till.cashier2)
        b.till.close(closing, counted = 40_000, by = b.till.cashier2).andExpect(status().isOk)
        val afterClose = b.till.deposited(closing, 40_000, by = b.till.cashier2)
        val manual = b.manual(50_000, b.day(25))
        val entries =
            mapOf(
                "payment" to b.entryOf("SUPPLIER_PAYMENT", payment),
                "receipt" to b.entryOf("RECEIPT", receipt),
                "openDeposit" to b.entryOf("CASH_DEPOSIT", openDeposit),
                "afterClose" to b.entryOf("CASH_DEPOSIT", afterClose),
                "manual" to manual,
            )
        val amounts =
            mapOf(
                "payment" to -10_000L,
                "receipt" to 20_000L,
                "openDeposit" to 30_000L,
                "afterClose" to 40_000L,
                "manual" to 50_000L,
            )
        val s = b.import(amounts.values.map { b.day(26) to it })
        entries.forEach { (name, entry) -> b.matched(s, amounts.getValue(name), entry) }
        b.close(s, 130_000).andExpect(status().isOk)

        fun voids(): Map<String, () -> ResultActions> =
            mapOf(
                "payment" to {
                    b.payApprover.post(
                        "/api/v1/supplier-payments/$payment/void",
                        """{"reason":"Error"}""",
                        ifMatch(b.paymentVersion(payment)),
                    )
                },
                "receipt" to { b.desk.void(receipt) },
                "openDeposit" to { b.till.voidDeposit(open, openDeposit) },
                "afterClose" to { b.till.voidDeposit(closing, afterClose) },
                "manual" to {
                    b.journalVoider.post("/api/v1/journal-entries/$manual/void", """{"reason":"Error"}""", ifMatch(1))
                },
            )
        val aj = { c.query("SELECT last_value FROM number_sequence WHERE type = 'RV'").singleOrNull()?.get("last_value") }
        val counter = aj()
        // Every path is tried before any assertion, so a broken hold shows each path that lets its void through.
        val answers =
            voids().mapValues { (_, void) ->
                val answer = void()
                listOf(
                    answer.andReturn().response.status,
                    runCatching { answer.read<String>("$.code") }.getOrNull(),
                    runCatching { answer.read<String>("$.params.bankAccountId") }.getOrNull(),
                    runCatching { answer.read<String>("$.params.statementId") }.getOrNull(),
                    runCatching { answer.read<Int>("$.params.year") }.getOrNull(),
                    runCatching { answer.read<Int>("$.params.month") }.getOrNull(),
                )
            }
        // The bank account and the statement only for a voider with bank.read (the treasurer voids the deposits); the month to all
        // (the fix round of 10a, security review INFO-2).
        val refused = listOf(409, "TRE_ENTRY_RECONCILED", c.bank.toString(), s.toString(), 2026, 11)
        val monthOnly = listOf(409, "TRE_ENTRY_RECONCILED", null, null, 2026, 11)
        assertEquals(
            answers.keys.associateWith { if (it == "openDeposit" || it == "afterClose") refused else monthOnly },
            answers,
        )
        entries.forEach { (name, entry) ->
            assertEquals("POSTED", c.query("SELECT status FROM journal_entry WHERE id = ?", entry).single()["status"], name)
        }
        assertEquals(counter, aj(), "no RV number taken")
        assertEquals("CONTABILIZADO", c.query("SELECT status FROM supplier_payment WHERE id = ?::uuid", payment).single()["status"])
        b.reopen(s).andExpect(status().isOk)
        voids().forEach { (name, void) -> void().andExpect(status().isOk).also { assertTrue(true, name) } }
        assertEquals(
            5,
            c
                .query(
                    "SELECT 1 FROM journal_entry e JOIN bank_match_item i ON i.entry_id = e.id WHERE e.status = 'VOIDED' AND i.active",
                ).size,
        )
        b.close(s, 130_000).expectError(409, "TRE_RECONCILIATION_MATCH_VOIDED")
    }

    @Test
    fun `TC-TRE-013-10 a reconciled sale is refused before the certifier`() {
        val b = Bank()
        val c = b.c
        val sale = b.bankSale(25_000)
        val s = b.import(listOf(b.day(26) to 25_000L))
        b.matched(s, 25_000, b.entryOf("SALE", sale))
        b.close(s, 25_000).andExpect(status().isOk)
        val version = c.version(sale)
        certifier.reset()
        c.void(sale).expectError(409, "TRE_ENTRY_RECONCILED").andExpect(jsonPath("$.params.month").value(11))
        assertEquals(0, certifier.findCount)
        assertEquals(0, certifier.cancelCount)
        assertEquals("CERTIFICADO", c.felStatus(sale))
        assertEquals(version, c.version(sale))
        assertEquals(0, c.query("SELECT 1 FROM sale_fel_outbox WHERE sale_id = ?::uuid AND action = 'CANCEL'", sale).size)
        assertEquals(0, auditEvents(c.tenant, "sale.void_request").size)
        b.reopen(s).andExpect(status().isOk)
        c.void(sale).andExpect(status().isOk)
    }

    @Test
    fun `TC-POS-002-09 a deposit's reconciliation on its session's page`() {
        val b = Bank()
        val session = b.till.opened()
        b.till.sold(90_000)
        b.till.deposited(session, 30_000)
        b.till.deposited(session, 40_000)

        fun reconciliation(by: TestClient): Map<Int, Any?> =
            b.till
                .session(session, by)
                .andExpect(status().isOk)
                .read<List<Map<String, Any?>>>("$.cashDeposits")
                .associate { (it["amount"] as Number).toInt() to it["reconciliation"] }
        assertEquals(mapOf(30_000 to null, 40_000 to null), reconciliation(b.till.auditor), "not matched yet")
        val s = b.import(listOf(b.day(26) to 30_000L, b.day(26) to 40_000L))
        val deposit = b.entryOf("CASH_DEPOSIT", b.till.session(session).read<String>("$.cashDeposits[0].id"))
        b.matched(s, 30_000, deposit)
        assertEquals(mapOf("year" to 2026, "month" to 11, "statementStatus" to "ABIERTO"), reconciliation(b.till.auditor)[30_000])
        assertEquals(null, reconciliation(b.till.auditor)[40_000])
        // Shown to whoever sees the deposit, also without bank.read (no bank detail: the month and whether it is closed).
        assertEquals(mapOf("year" to 2026, "month" to 11, "statementStatus" to "ABIERTO"), reconciliation(b.till.accountant)[30_000])
        b.close(s, 70_000).andExpect(status().isOk)
        assertEquals(mapOf("year" to 2026, "month" to 11, "statementStatus" to "CERRADO"), reconciliation(b.till.cashier)[30_000])
        assertEquals(null, reconciliation(b.till.cashier)[40_000])
    }

    private companion object {
        const val RACES = 4
    }
}
