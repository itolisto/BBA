package com.bbacore.integrations.sal

import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-SAL-056 (V270 build, track T-AR slice A2; BR-SAL-048, BR-SAL-017..019, BR-TRE-018): the application of RR.HH.'s return, one receipt
 * per associate, with what it refuses and what it never half-does (B-030). Every associate is invented.
 */
class StoreCreditApplyApiTest : StoreCreditBatchFixture() {
    /** What a refused application must leave: the batch open at [version], no receipt, no application, no claim, no number taken. */
    private fun SalesCompany.assertNothingSaved(
        batch: String,
        version: Long,
        receiptNumber: Long?,
    ) {
        assertEquals("EMITIDA", query("SELECT status FROM store_credit_batch WHERE id = ?::uuid", batch).single()["status"])
        assertEquals(version, batchVersion(batch))
        assertEquals(0L, query("SELECT count(*) AS n FROM receipt WHERE store_credit_batch_id = ?::uuid", batch).single()["n"].long())
        assertEquals(0L, query("SELECT count(*) AS n FROM store_credit_application WHERE batch_id = ?::uuid", batch).single()["n"].long())
        assertEquals(
            0L,
            query("SELECT count(*) AS n FROM bank_reference WHERE document_type = 'STORE_CREDIT_BATCH' AND document_id = ?::uuid", batch)
                .single()["n"]
                .long(),
        )
        assertEquals(receiptNumber, counter("REC"))
    }

    private fun SalesCompany.receipts(batch: String) =
        query("SELECT id, number, customer_id, amount, status FROM receipt WHERE store_credit_batch_id = ?::uuid ORDER BY number", batch)

    @Test
    fun `TC-SAL-056-04 a shortfall stays arrears, and an associate who returned nothing gets no receipt`() {
        val c = twoYears()
        val f = Fixture(c)
        val batch = c.emit()
        // DEMO-T001 returned the Abarrotes only; DEMO-T002's row is 0 and 0.
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 0), Triple("DEMO-T002", 0, 0))).andExpect(status().isOk)
        c
            .apply(batch, 100_000)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("APLICADA"))
            .andExpect(jsonPath("$.receipts.length()").value(1))
            .andExpect(jsonPath("$.receipts[0].customerId").value(f.one.toString()))
            .andExpect(jsonPath("$.receipts[0].amount").value(100_000))
            .andExpect(jsonPath("$.associates[0].shortfall").value(10_000))
            .andExpect(jsonPath("$.associates[1].shortfall").value(20_000))
        assertEquals(listOf(f.one), c.receipts(batch).map { it["customer_id"] })
        assertEquals(1L, c.query("SELECT count(*) AS n FROM store_credit_application").single()["n"].long())
        assertEquals(40_000L, c.balance(f.one))
        assertEquals(20_000L, c.balance(f.two))
        assertEquals(1, JsonPath.parse(auditEvents(c.tenant, "store_credit_batch.apply").single().after).read<Int>("$.receipts"))

        // What was not deducted is arrears in the next batch, oldest first, with the next instalment.
        moveToMidMonth(1)
        val next = c.preview().andExpect(status().isOk)
        next.andExpect(jsonPath("$.associates[?(@.employeeCode == 'DEMO-T002')].groceries").value(20_000))
        next.andExpect(jsonPath("$.associates[?(@.employeeCode == 'DEMO-T002')].arrears").value(20_000))
        next.andExpect(jsonPath("$.associates[?(@.employeeCode == 'DEMO-T001')].groceries").value(0))
        next.andExpect(jsonPath("$.associates[?(@.employeeCode == 'DEMO-T001')].souvenirs").value(20_000))
        next.andExpect(jsonPath("$.associates[?(@.employeeCode == 'DEMO-T001')].arrears").value(10_000))
        next.andExpect(jsonPath("$.totals.total").value(40_000))
    }

    @Test
    fun `TC-SAL-056-08 a second application is refused, whatever its key`() {
        val c = twoYears()
        Fixture(c)
        val batch = c.emit()
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 10_000), Triple("DEMO-T002", 20_000, 0))).andExpect(status().isOk)
        c.apply(batch, 130_000, reference = "TRF-8").andExpect(status().isOk)
        val version = c.batchVersion(batch)
        val number = c.counter("REC")
        c
            .apply(batch, 130_000, reference = "TRF-8B")
            .expectError(409, "SAL_STORE_CREDIT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("APLICADA"))
        // The state is checked before the version, the emitter and the total.
        c.apply(batch, 1, reference = "TRF-8C", version = 99).expectError(409, "SAL_STORE_CREDIT_STATUS_INVALID")
        assertEquals(version, c.batchVersion(batch))
        assertEquals(2, c.receipts(batch).size)
        assertEquals(number, c.counter("REC"))
        assertEquals(
            1L,
            c.query("SELECT count(*) AS n FROM bank_reference WHERE document_type = 'STORE_CREDIT_BATCH'").single()["n"].long(),
        )
        assertEquals(1, auditEvents(c.tenant, "store_credit_batch.apply").size)
    }

    @Test
    fun `TC-SAL-056-09 the reference of the deposit, a live receipt's, another account, the batch's own claim`() {
        val c = twoYears()
        val d0 = desk(c)
        // An ordinary receipt of another customer, into the company's bank account, holds a reference.
        val credit = d0.sale(100_000)
        val f = Fixture(c)
        val d = desk(c)
        d
            .record(
                d.body(listOf(credit to 10_000L), form = "TRANSFERENCIA", bank = c.bank, reference = "RRHH-DUP"),
            ).andExpect(status().isCreated)
        val batch = c.emit()
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 10_000), Triple("DEMO-T002", 20_000, 0))).andExpect(status().isOk)
        val version = c.batchVersion(batch)
        val number = c.counter("REC")

        // Taken by a live receipt on that account: nothing is saved.
        c.apply(batch, 130_000, reference = "RRHH-DUP").expectError(409, "TRE_REFERENCE_DUPLICATE")
        c.assertNothingSaved(batch, version, number)

        // The same text on another account is another deposit.
        val other = c.bankAccount(Codes.OTHER_BANK, "Otra cuenta", true)
        c.apply(batch, 130_000, reference = "RRHH-DUP", bank = other).andExpect(status().isOk)
        assertEquals(
            listOf("STORE_CREDIT_BATCH"),
            c.query("SELECT document_type FROM bank_reference WHERE bank_account_id = ?::uuid", other).map { it["document_type"] },
        )

        // The batch's own claim: the next month's batch cannot deposit with the same reference into that account.
        moveToMidMonth(1)
        val second = c.emit()
        c.load(second, rows(Triple("DEMO-T001", 0, 10_000))).andExpect(status().isOk)
        val secondVersion = c.batchVersion(second)
        val secondNumber = c.counter("REC")
        c.apply(second, 10_000, reference = "RRHH-DUP", bank = other).expectError(409, "TRE_REFERENCE_DUPLICATE")
        c.assertNothingSaved(second, secondVersion, secondNumber)
        c.apply(second, 10_000, reference = "RRHH-DUP-2", bank = other).andExpect(status().isOk)
        assertEquals(
            2L,
            c.query("SELECT count(*) AS n FROM bank_reference WHERE document_type = 'STORE_CREDIT_BATCH'").single()["n"].long(),
        )
        assertEquals(f.one, c.receipts(second).single()["customer_id"])
    }

    @Test
    fun `TC-SAL-056-11 the body, the bank account, bank_read, the versions, a replay, the company and the audit`() {
        val c = twoYears()
        Fixture(c)
        val batch = c.emit()
        c.load(batch, rows(Triple("DEMO-T001", 100_000, 10_000), Triple("DEMO-T002", 20_000, 0))).andExpect(status().isOk)
        val version = c.batchVersion(batch)
        val number = c.counter("REC")
        val path = "$batches/$batch/apply"
        val applier = c.applier()

        fun body(
            reference: String? = "\"TRF-11\"",
            date: String? = "\"${c.today()}\"",
            bank: String? = "\"${c.bank}\"",
            received: String? = "130000",
            extra: String = "",
        ) = listOfNotNull(
            reference?.let { "\"reference\":$it" },
            date?.let { "\"payDate\":$it" },
            bank?.let { "\"bankAccountId\":$it" },
            received?.let { "\"received\":$it" },
            extra.ifEmpty { null },
        ).joinToString(",", "{", "}")

        fun send(
            body: String,
            by: com.bbacore.testsupport.TestClient = applier,
            headers: Map<String, String> = key() + ifMatch(version),
            target: String = path,
        ) = by.post(target, body, headers)

        // E7: the body.
        listOf(
            "{}",
            body(reference = null),
            body(reference = "\"\""),
            body(reference = "\"${"X".repeat(41)}\""),
            body(reference = "\"BAD#REF\""),
            body(date = "\"2027-13-45\""),
            body(date = "\"x\""),
            body(date = null),
            body(bank = null),
            body(bank = "\"x\""),
            body(received = "0"),
            body(received = "-1"),
            body(received = "\"130000\""),
            body(received = "1.5"),
            body(extra = "\"x\":1"),
        ).forEach { send(it).expectError(400, "VALIDATION_FAILED") }
        // E13: a missing key.
        send(body(), headers = ifMatch(version)).expectError(400, "VALIDATION_FAILED")
        // E10: a bank account that cannot be used (unknown, inactive, another company's); nothing is saved.
        val foreign = twoYears().bank
        for (bank in listOf(UUID.randomUUID(), c.closedBank, foreign)) {
            send(body(bank = "\"$bank\"")).expectError(400, "VALIDATION_FAILED").also {
                assertTrue(it.fieldErrors().any { f -> f.first == "bankAccountId" }, it.body())
            }
        }
        c.assertNothingSaved(batch, version, number)
        // E1: bank.read decides at the first receipt; store_credit.post alone is not enough.
        val noBank = signedIn(c.tenant, "store_credit.read", "store_credit.post", "sale.read")
        send(body(), by = noBank).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("bank.read"))
        c.assertNothingSaved(batch, version, number)
        // E12: the version, and its absence before the body is read.
        send(
            body(),
            headers = key() + ifMatch(99),
        ).expectError(412, "VERSION_CONFLICT").andExpect(jsonPath("$.params.current").value(version))
        send("{}", headers = key()).expectError(428, "VERSION_REQUIRED")
        // E14: another company's batch and an unknown one.
        send(body(), by = twoYears().applier()).expectError(404, "RESOURCE_NOT_FOUND")
        send(body(), target = "$batches/${UUID.randomUUID()}/apply").expectError(404, "RESOURCE_NOT_FOUND")
        client().post(path, body(), key() + ifMatch(version)).expectError(401, "AUTH_UNAUTHENTICATED")
        c.assertNothingSaved(batch, version, number)

        // A good application, its replay with the same key and its reuse with another body.
        val headers = key() + ifMatch(version)
        val first = send(body(), headers = headers).andExpect(status().isOk).andExpect(header().string("ETag", "\"${version + 1}\""))
        val replay = send(body(), headers = headers).andExpect(status().isOk)
        assertEquals(first.body(), replay.body())
        send(body(received = "130001"), headers = headers).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(2, c.receipts(batch).size)
        assertEquals((number ?: 0L) + 2, c.counter("REC"))

        // The audit: the batch's apply once, and each receipt's own record.
        val apply = JsonPath.parse(auditEvents(c.tenant, "store_credit_batch.apply").single().after)
        assertEquals(c.month(), apply.read<String>("$.month"))
        assertEquals("TRF-11", apply.read<String>("$.reference"))
        assertEquals(c.today().toString(), apply.read<String>("$.payDate"))
        assertEquals(130_000, apply.read<Int>("$.received"))
        assertEquals(2, apply.read<Int>("$.receipts"))
        assertEquals(2, auditEvents(c.tenant, "receipt.record").size)
    }

    @Test
    fun `TC-SAL-056-13 more than 50 invoices of one associate are paid by as many receipts as needed`() {
        val c = twoYears()
        c.rates(socio = 0)
        c.matrixInForce()
        val item = c.item(1_000, c.klass("AB"))
        val socio = c.associate("DEMO-T009")
        val sales = List(51) { c.sold(socio, c.line(item)) }
        moveToMidMonth(1)
        val batch = c.emit()
        c
            .preparer()
            .get("$batches/$batch")
            .andExpect(jsonPath("$.lineCount").value(51))
            .andExpect(jsonPath("$.associateCount").value(1))
        c.load(batch, rows(Triple("DEMO-T009", 51_000, 0))).andExpect(status().isOk)
        c.apply(batch, 51_000).andExpect(status().isOk).andExpect(jsonPath("$.receipts.length()").value(2))

        val receipts = c.receipts(batch)
        assertEquals(listOf(socio, socio), receipts.map { it["customer_id"] })
        assertEquals(listOf(50_000L, 1_000L), receipts.map { it["amount"].long() }.sortedDescending())
        val perReceipt =
            receipts.associate {
                it["id"] to
                    c.query("SELECT sale_id FROM receipt_application WHERE receipt_id = ?::uuid", it["id"].toString()).map { r ->
                        r["sale_id"].toString()
                    }
            }
        assertEquals(listOf(1, 50), perReceipt.values.map { it.size }.sorted())
        assertEquals(sales.toSet(), perReceipt.values.flatten().toSet())
        assertEquals(51L, c.query("SELECT count(*) AS n FROM store_credit_application").single()["n"].long())
        assertEquals(0L, c.balance(socio))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-056-14 a refused posting saves nothing, a closed period or a missing one`() {
        val closed = twoYears()
        Fixture(closed)
        val batch = closed.emit()
        closed.settleLoad(batch)
        val version = closed.batchVersion(batch)
        val number = closed.counter("REC")
        // The receipts post today: the period of today's month closed, the application is refused.
        val today = closed.today()
        closed.closePeriod(today.year, today.monthValue)
        closed.apply(batch, 130_000).expectError(409, "JRN_PERIOD_CLOSED")
        closed.assertNothingSaved(batch, version, number)

        // A period that is missing: the company has two years of periods, and the money is received after them.
        val open = twoYears()
        Fixture(open)
        val other = open.emit()
        open.settleLoad(other)
        val otherVersion = open.batchVersion(other)
        val otherNumber = open.counter("REC")
        moveToMidMonth(30)
        open.apply(other, 130_000).expectError(409, "JRN_PERIOD_MISSING")
        open.assertNothingSaved(other, otherVersion, otherNumber)
    }

    @Test
    fun `TC-SAL-056-15 two applications at once, and an application against ordinary receipts`() {
        repeat(2) {
            val c = twoYears()
            // A customer of the company's own, whose ordinary receipts go into the same bank account.
            desk(c).sale(100_000)
            val f = Fixture(c)
            val batch = c.emit()
            c.settleLoad(batch)
            val d = desk(c)
            val first = signedIn(c.tenant, "store_credit.read", "store_credit.post", "bank.read", "sale.read")
            val second = signedIn(c.tenant, "store_credit.read", "store_credit.post", "bank.read", "sale.read")
            val version = c.batchVersion(batch)

            // Two applications at once: one passes, the other finds the batch applied.
            val both =
                d.concurrently(
                    { c.apply(batch, 130_000, by = first, reference = "RACE-1", version = version) },
                    { c.apply(batch, 130_000, by = second, reference = "RACE-2", version = version) },
                )
            assertEquals(1, both.count { it.httpStatus() == 200 }, both.joinToString { it.body() })
            val loser = both.single { it.httpStatus() != 200 }
            assertEquals(409, loser.httpStatus(), loser.body())
            assertEquals("SAL_STORE_CREDIT_STATUS_INVALID", JsonPath.read<String>(loser.body(), "$.code"))
            assertEquals(2, c.receipts(batch).size)
            assertEquals(
                1L,
                c.query("SELECT count(*) AS n FROM bank_reference WHERE document_type = 'STORE_CREDIT_BATCH'").single()["n"].long(),
            )
            assertEquals(emptyList<Map<String, Any?>>(), c.drift())
            assertEquals(f.one, c.receipts(batch).first()["customer_id"])

            // An application and another customer's ordinary receipt into the same account, at once: both pass.
            val next = twoYears()
            val own = desk(next).sale(100_000)
            Fixture(next)
            val nextBatch = next.emit()
            next.settleLoad(nextBatch)
            val e = desk(next)
            val teller = e.treasurer
            val applier = signedIn(next.tenant, "store_credit.read", "store_credit.post", "bank.read", "sale.read")
            val pair =
                e.concurrently(
                    { next.apply(nextBatch, 130_000, by = applier, reference = "RACE-3") },
                    {
                        e.record(
                            e.body(listOf(own to 5_000L), form = "TRANSFERENCIA", bank = next.bank, reference = "RACE-4"),
                            by = teller,
                        )
                    },
                )
            assertEquals(listOf(200, 201), pair.map { it.httpStatus() }, pair.joinToString { it.body() })
            assertEquals(emptyList<Map<String, Any?>>(), next.drift())

            // An application and an ordinary receipt on a sale of the batch, at once: either the application passes and the receipt finds
            // nothing to collect, or the receipt passes first and the application finds the invoice changed.
            val third = twoYears()
            val h = Fixture(third)
            val thirdBatch = third.emit()
            third.settleLoad(thirdBatch)
            val t = desk(third)
            val teller3 = t.treasurer
            val applier3 = signedIn(third.tenant, "store_credit.read", "store_credit.post", "bank.read", "sale.read")
            val outcome =
                t.concurrently(
                    { third.apply(thirdBatch, 130_000, by = applier3, reference = "RACE-5") },
                    {
                        t.record(
                            t.body(
                                listOf(h.saleTwo to 1_000L),
                                customer = h.two,
                                form = "TRANSFERENCIA",
                                bank = third.bank,
                                reference = "RACE-6",
                            ),
                            by = teller3,
                        )
                    },
                )
            val applied = outcome[0].httpStatus()
            val received = outcome[1].httpStatus()
            assertTrue(
                (applied == 200 && received in setOf(409, 422)) || ((applied == 409 || applied == 422) && received == 201),
                "apply $applied ${outcome[0].body()} / receipt $received ${outcome[1].body()}",
            )
            if (applied != 200) {
                // The receipt was first: the application finds the invoice held (409) or collected beyond its balance (E8, 422).
                val code = JsonPath.read<String>(outcome[0].body(), "$.code")
                assertTrue(code in setOf("SAL_STORE_CREDIT_INVOICE_CHANGED", "SAL_RECEIPT_ABOVE_BALANCE"), code)
                assertEquals(
                    "EMITIDA",
                    third.query("SELECT status FROM store_credit_batch WHERE id = ?::uuid", thirdBatch).single()["status"],
                )
                assertEquals(
                    0L,
                    third.query("SELECT count(*) AS n FROM receipt WHERE store_credit_batch_id IS NOT NULL").single()["n"].long(),
                )
            }
            assertEquals(
                emptyList<Map<String, Any?>>(),
                third.query(
                    "SELECT s.id FROM sale s JOIN receipt_application x ON x.sale_id = s.id JOIN receipt r ON r.id = x.receipt_id " +
                        "WHERE r.status = 'CONTABILIZADO' GROUP BY s.id, s.total HAVING sum(x.amount) > s.total",
                ),
            )
            assertEquals(emptyList<Map<String, Any?>>(), third.drift())
        }
    }

    /** Loads the return of the fixture's two associates, whole, as the one who prepared the batch. */
    private fun SalesCompany.settleLoad(batch: String) {
        load(batch, rows(Triple("DEMO-T001", 100_000, 10_000), Triple("DEMO-T002", 20_000, 0))).andExpect(status().isOk)
    }
}
