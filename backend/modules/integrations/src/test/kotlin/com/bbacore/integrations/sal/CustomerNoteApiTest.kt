package com.bbacore.integrations.sal

import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** UC-SAL-027..033: the customers' regularisation notes (slice 15c). */
class CustomerNoteApiTest : SaleTestBase() {
    private fun notes(c: SalesCompany): NoteDesk = NoteDesk(c) { permissions -> signedIn(c.tenant, *permissions) }

    @Test
    fun `TC-SAL-029-01 a cargo and an abono requested`() {
        val c = company()
        val n = notes(c)
        val sale = n.desk.sale(100_000)
        val before = c.balance()
        val cargo = n.request().andExpect(status().isCreated).andExpect(header().string("ETag", "\"1\""))
        assertEquals("PENDIENTE", cargo.read<String>("$.status"))
        assertTrue(cargo.read<String>("$.number").startsWith("NRC-${c.today().year}-"))
        assertEquals("CARGO", cargo.read<String>("$.kind"))
        val abono =
            n
                .request(
                    n.body("ABONO", 50_000, applications = n.applications(Triple(sale, false, 50_000L))),
                ).andExpect(status().isCreated)
        assertEquals("ABONO", abono.read<String>("$.kind"))
        assertEquals(sale, abono.read<List<String>>("$.applications[*].documentId").single())
        // Nothing posted: no entry, no balance change, the sale still owes all.
        assertNull(n.entry(cargo.read("$.id")))
        assertEquals(before, c.balance())
        assertEquals(100_000L, n.desk.saleBalance(sale))
        assertEquals(2L, c.query("SELECT count(*) AS n FROM customer_note WHERE status = 'PENDIENTE'").single()["n"].long())
        assertEquals(
            1L,
            c
                .query(
                    "SELECT count(*) AS n FROM audit_event WHERE action = 'customer_note.request' AND entity_id = ?::uuid",
                    abono.read<String>("$.id"),
                ).single()["n"]
                .long(),
        )
    }

    @Test
    fun `TC-SAL-029-02 body`() {
        val c = company()
        val n = notes(c)
        val sale = n.desk.sale(100_000)
        val one = n.applications(Triple(sale, false, 50_000L))
        listOf(
            n.body(reason = "") to ("reason" to "REQUIRED"),
            n.body(reason = "r".repeat(501)) to ("reason" to "TOO_LONG"),
            n.body(date = c.today().plusDays(1)) to ("noteDate" to "OUT_OF_RANGE"),
            n.body(amount = 0) to ("amount" to "OUT_OF_RANGE"),
            n.body(applications = one) to ("applications" to "NOT_ALLOWED_VALUE"),
            n.body("ABONO", 50_000) to ("applications" to "REQUIRED"),
            n.body("ABONO", 40_000, applications = one) to ("amount" to "OUT_OF_RANGE"),
            n.body("ABONO", 100_000, applications = n.applications(Triple(sale, false, 50_000L), Triple(sale, false, 50_000L))) to
                ("applications" to "NOT_UNIQUE"),
            n.body(extra = """"foo":1""") to ("foo" to "UNKNOWN_FIELD"),
        ).forEach { (body, error) ->
            n.request(body).expectError(400, "VALIDATION_FAILED").also {
                assertTrue(
                    it.fieldErrors().any { f ->
                        f.first.startsWith(error.first) && f.second == error.second
                    },
                    "$error in ${it.body()}",
                )
            }
        }
        assertEquals(0L, c.query("SELECT count(*) AS n FROM customer_note").single()["n"].long())
        assertNull(c.counter("NRC"))
    }

    @Test
    fun `TC-SAL-029-03 the consumer final and other customers' documents`() {
        val c = company()
        val n = notes(c)
        n.request(n.body(customer = c.finalConsumer)).expectError(422, "SAL_CUSTOMER_NOTE_FINAL_CONSUMER")
        val other = c.customer()
        val theirs = n.desk.sale(80_000, customer = other)
        n
            .request(n.body("ABONO", 10_000, applications = n.applications(Triple(theirs, false, 10_000L))))
            .expectError(400, "VALIDATION_FAILED")
        assertEquals(0L, c.query("SELECT count(*) AS n FROM customer_note").single()["n"].long())
        assertNull(c.counter("NRC"))
    }

    @Test
    fun `TC-SAL-029-04 above a balance`() {
        val c = company()
        val n = notes(c)
        val sale = n.desk.sale(100_000)
        n.desk.recorded(n.desk.body(listOf(sale to 40_000L)))
        val cargo = n.requested(n.body(amount = 20_000))
        n.approved(cargo)
        n
            .request(
                n.body("ABONO", 70_000, applications = n.applications(Triple(sale, false, 70_000L))),
            ).expectError(422, "SAL_CUSTOMER_NOTE_ABOVE_BALANCE")
            .also {
                assertEquals(1, it.read<Number>("$.params.line").toInt())
                assertEquals(60_000L, it.read<Number>("$.params.balance").toLong())
            }
        n
            .request(n.body("ABONO", 30_000, applications = n.applications(Triple(cargo, true, 30_000L))))
            .expectError(422, "SAL_CUSTOMER_NOTE_ABOVE_BALANCE")
        // A cargo not yet posted cannot be a target.
        val pending = n.requested(n.body(amount = 5_000))
        n
            .request(n.body("ABONO", 1_000, applications = n.applications(Triple(pending, true, 1_000L))))
            .expectError(409, "SAL_CUSTOMER_NOTE_STATUS_INVALID")
    }

    @Test
    fun `TC-SAL-029-05 the counter account`() {
        val c = company()
        val n = notes(c)
        val cases =
            mapOf(
                "BANK" to c.account(Codes.BANK),
                "SYSTEM_ROLE" to c.account(Codes.SALES),
                "SUBLEDGER" to c.account(Codes.RECEIVABLES_SIBLING),
            )
        cases.forEach { (reason, account) ->
            n.request(n.body(account = account)).expectError(422, "SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED").also {
                assertEquals(reason, it.read<String>("$.params.reason"), it.body())
            }
        }
        assertNull(c.counter("NRC"))
    }

    @Test
    fun `TC-SAL-029-06 the fee of a returned cheque`() {
        val c = company()
        val n = notes(c)
        val r = Returns(c) { permissions -> signedIn(c.tenant, *permissions) }
        val sale = r.sale(100_000)
        val receipt = r.cheque(listOf(sale to 100_000L))
        r.returned(receipt)
        val returnId = r.returnsOf(receipt).single()["id"].toString()
        val movement = debitNote(r, c.bank, 12_500)
        val taken = debitNote(r, c.bank, 3_000)
        val body =
            """{"receiptReturnId":"$returnId","bankMovementId":"$movement","noteDate":"${c.today()}",""" +
                """"branchId":"${c.b1}","reason":"Comisión del banco"}"""
        val first = n.request(body).andExpect(status().isCreated)
        assertEquals(12_500L, first.read<Number>("$.amount").toLong())
        assertEquals("CARGO", first.read<String>("$.kind"))
        assertEquals(c.credit.toString(), first.read<String>("$.customer.id"))
        assertEquals(n.counter.toString(), first.read<String>("$.counterAccount.id"))
        assertEquals(movement, first.read<String>("$.fee.bankMovementId"))
        // The same movement, then the same return again, are taken.
        n.request(body).expectError(422, "SAL_FEE_MOVEMENT_INVALID").also { assertEquals("TAKEN", it.read<String>("$.params.reason")) }
        n.request(body.replace(movement, taken)).expectError(422, "SAL_FEE_MOVEMENT_INVALID")
        // A credit is not a debit note; the amount and customer are not the requester's to send.
        n.request(body.replace("\"reason\"", "\"amount\":1,\"reason\"")).expectError(400, "VALIDATION_FAILED")
    }

    private fun debitNote(
        r: Returns,
        bank: java.util.UUID,
        amount: Long,
    ): String =
        r.treasurer
            .post(
                "/api/v1/bank-movements",
                """{"kind":"NOTA_DEBITO_BANCARIA","bankAccountId":"$bank","date":"${r.c.today()}","amount":$amount,""" +
                    """"bankReference":"ND-${(100_000..999_999).random()}","concept":"Comisión por cheque devuelto",""" +
                    """"counterpartAccountId":"${r.c.account("613010103")}"}""",
                key(),
            ).andExpect(status().isCreated)
            .read("$.id")

    @Test
    fun `TC-SAL-030-01 a cargo posts`() {
        val c = company()
        val n = notes(c)
        val before = c.balance()
        val id = n.requested()
        val answer = n.approve(id).andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
        assertEquals("CONTABILIZADA", answer.read<String>("$.status"))
        assertEquals("AJ", n.entry(id)!!["type"])
        assertEquals("SALES", n.entry(id)!!["origin"])
        assertEquals(30_000L, n.entry(id)!!["total"].long())
        assertEquals(
            listOf(Triple<Any?, Long, Long>(Codes.RECEIVABLES, 30_000, 0), Triple<Any?, Long, Long>("613010103", 0, 30_000)),
            n.lines(id),
        )
        assertEquals(before + 30_000, c.balance())
        assertEquals(30_000L, n.cargoBalance(id))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        // The cargo is an open document of the aging.
        val aging = c.accountant.get(RECEIVABLES, "customerId" to c.credit.toString())
        assertEquals(30_000L, aging.read<Number>("$.totals.total").toLong())
    }

    @Test
    fun `TC-SAL-030-02 the requester cannot approve`() {
        val c = company()
        val n = notes(c)
        val id = n.requested(by = n.admin)
        n.approve(id, by = n.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals("PENDIENTE", n.status(id))
        assertNull(n.entry(id))
        n.approve(id).andExpect(status().isOk)
    }

    /** BR-APR-008: the list and the page mark the note the session requested, and the server still refuses it (UC-SAL-027). */
    @Test
    fun `TC-SAL-027-05 barred marks the notes the session requested and still refuses them`() {
        val c = company()
        val n = notes(c)
        val id = n.requested(by = n.admin)
        val role = { by: TestClient -> by.get(NOTES).read<List<String?>>("$.items[?(@.id == '$id')].barred.role").singleOrNull() }

        assertEquals("SUBMITTER", role(n.admin))
        assertNull(role(n.approver), "another approver may decide it")
        assertNull(role(n.reader), "no approving code: the permission's reason, not this field's")
        assertEquals("SUBMITTER", n.admin.get("$NOTES/$id").read<String>("$.barred.role"))
        n.approve(id, by = n.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        n.reject(id, by = n.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        n.approved(id)
        assertNull(role(n.admin), "a posted note waits for nothing")
    }

    @Test
    fun `TC-SAL-030-03 an abono posts and lowers its targets`() {
        val c = company()
        val n = notes(c)
        val sale = n.desk.sale(100_000)
        val cargo = n.requested(n.body(amount = 20_000))
        n.approved(cargo)
        val before = c.balance()
        val id =
            n.requested(
                n.body("ABONO", 50_000, applications = n.applications(Triple(sale, false, 30_000L), Triple(cargo, true, 20_000L))),
            )
        n.approved(id)
        assertEquals(
            listOf(
                Triple<Any?, Long, Long>("613010103", 50_000, 0),
                Triple<Any?, Long, Long>(Codes.RECEIVABLES, 0, 30_000),
                Triple<Any?, Long, Long>(Codes.RECEIVABLES, 0, 20_000),
            ),
            n.lines(id),
        )
        assertEquals(70_000L, n.desk.saleBalance(sale))
        assertEquals(0L, n.cargoBalance(cargo))
        assertEquals(before - 50_000, c.balance())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        // The abono's lines carry the target's branch; the cargo is paid, so it takes no more.
        n
            .request(
                n.body("ABONO", 1_000, applications = n.applications(Triple(cargo, true, 1_000L))),
            ).expectError(422, "SAL_CUSTOMER_NOTE_ABOVE_BALANCE")
    }

    @Test
    fun `TC-SAL-030-04 a target changed since the request`() {
        val c = company()
        val n = notes(c)
        val sale = n.desk.sale(100_000)
        val id = n.requested(n.body("ABONO", 60_000, applications = n.applications(Triple(sale, false, 60_000L))))
        n.desk.recorded(n.desk.body(listOf(sale to 70_000L)))
        n.approve(id).expectError(422, "SAL_CUSTOMER_NOTE_ABOVE_BALANCE")
        assertEquals("PENDIENTE", n.status(id))
        assertNull(n.entry(id))
    }

    @Test
    fun `TC-SAL-030-05 state and version`() {
        val c = company()
        val n = notes(c)
        val id = n.requested()
        n.approve(id, version = 0).expectError(412, "VERSION_CONFLICT")
        n.approver.post("$NOTES/$id/approve", "{}").expectError(428, "VERSION_REQUIRED")
        n.approved(id)
        n.approve(id, version = 2).expectError(409, "SAL_CUSTOMER_NOTE_STATUS_INVALID").also {
            assertEquals("CONTABILIZADA", it.read<String>("$.params.status"))
        }
        val rejected = n.requested()
        n.reject(rejected).andExpect(status().isOk)
        n.approve(rejected).expectError(409, "SAL_CUSTOMER_NOTE_STATUS_INVALID")
    }

    @Test
    fun `TC-SAL-030-06 the counter account turned unusable, the month closed`() {
        val c = company()
        val n = notes(c)
        val id = n.requested()
        c.owner("UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE id = '${n.counter}'")
        n.approve(id).expectError(422, "SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED").also {
            assertEquals("INACTIVE", it.read<String>("$.params.reason"))
        }
        assertEquals("PENDIENTE", n.status(id))
        c.owner("UPDATE account SET status = 'ACTIVE', version = version + 1 WHERE id = '${n.counter}'")
        // A note dated in a month closed since posts today in the current month (BR-JRN-018).
        val yesterday = c.today().minusMonths(1)
        val old = n.requested(n.body(date = yesterday))
        c.closePeriod(yesterday.year, yesterday.monthValue)
        n.approve(old).andExpect(status().isOk)
        assertEquals(c.today().toString(), n.entry(old)!!["entry_date"].toString())
    }

    @Test
    fun `TC-SAL-030-07 two approvals at once`() {
        val c = company()
        val n = notes(c)
        val id = n.requested()
        val results = n.desk.concurrently({ n.approve(id, version = 1) }, { n.approve(id, version = 1, by = n.approver2) })
        assertEquals(1, results.count { it.httpStatus() == 200 })
        assertTrue(results.single { it.httpStatus() != 200 }.httpStatus().let { it == 409 || it == 412 || it == 422 })
        assertEquals(1L, c.query("SELECT count(*) AS n FROM journal_entry WHERE document_type = 'CUSTOMER_NOTE'").single()["n"].long())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-030-08 a receipt and an approval at once`() {
        val c = company()
        val n = notes(c)
        repeat(3) {
            val cargo = n.requested(n.body(amount = 10_000))
            n.approved(cargo)
            val abono = n.requested(n.body("ABONO", 4_000, applications = n.applications(Triple(cargo, true, 4_000L))))
            val results = n.desk.concurrently({ n.approve(abono) }, { n.receiptOnCargo(cargo, 5_000) })
            results.forEach { assertTrue(it.httpStatus() in listOf(200, 201), it.body()) }
        }
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-030-10 permission and tenancy`() {
        val a = company()
        val b = company()
        val n = notes(a)
        val id = n.requested()
        n.approve(id, by = n.requester).expectError(403, "AUTH_FORBIDDEN").also {
            assertEquals(NOTE_APPROVE, it.read<String>("$.params.permission"))
        }
        n.approve(id, by = notes(b).approver).expectError(404, "RESOURCE_NOT_FOUND")
        n
            .request(
                by = n.approver,
            ).expectError(403, "AUTH_FORBIDDEN")
            .also { assertEquals(NOTE_CREATE, it.read<String>("$.params.permission")) }
        notes(b).note(id, by = notes(b).reader).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals("PENDIENTE", n.status(id))
    }

    @Test
    fun `TC-SAL-031-01 rejected with a reason`() {
        val c = company()
        val n = notes(c)
        val id = n.requested()
        val before = c.balance()
        n.reject(id, "No procede").andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
        assertEquals("RECHAZADA", n.status(id))
        assertNull(n.entry(id))
        assertEquals(before, c.balance())
        assertEquals("No procede", n.note(id).read<String>("$.round.reason"))
        // The requester cannot reject; the reason is required.
        val second = n.requested(by = n.admin)
        n.reject(second, by = n.admin).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        n.approver.post("$NOTES/$second/reject", """{"reason":" "}""", ifMatch(1)).expectError(400, "VALIDATION_FAILED")
        n.reject(second, version = 0).expectError(412, "VERSION_CONFLICT")
    }

    @Test
    fun `TC-SAL-032-01 the requester withdraws`() {
        val c = company()
        val n = notes(c)
        val id = n.requested()
        n
            .withdraw(
                id,
                by = n.admin,
            ).expectError(403, "AUTH_FORBIDDEN")
            .also { assertEquals("NOT_REQUESTER", it.read<String>("$.params.reason")) }
        n.withdraw(id).andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
        assertEquals("RETIRADA", n.status(id))
        assertNull(n.entry(id))
        n.approve(id).expectError(409, "SAL_CUSTOMER_NOTE_STATUS_INVALID")
        n.withdraw(id).expectError(409, "SAL_CUSTOMER_NOTE_STATUS_INVALID")
    }

    @Test
    fun `TC-SAL-033-01 a cargo's void and an abono's void`() {
        val c = company()
        val n = notes(c)
        val sale = n.desk.sale(100_000)
        val cargo = n.requested(n.body(amount = 30_000))
        n.approved(cargo)
        val before = c.balance()
        // The approver and the requester cannot void it; a third holder can.
        n.void(cargo, by = n.approver).expectError(422, "JRN_VOID_BY_AUTHOR")
        n.void(cargo, by = n.requester).expectError(403, "AUTH_FORBIDDEN")
        n.void(cargo).andExpect(status().isOk).andExpect(header().string("ETag", "\"3\""))
        assertEquals("ANULADA", n.status(cargo))
        assertEquals("VOIDED", c.query("SELECT status FROM journal_entry WHERE id = ?", n.entry(cargo)!!["id"]).single()["status"])
        assertEquals(before - 30_000, c.balance())
        val abono = n.requested(n.body("ABONO", 50_000, applications = n.applications(Triple(sale, false, 50_000L))))
        n.approved(abono)
        assertEquals(50_000L, n.desk.saleBalance(sale))
        n.void(abono).andExpect(status().isOk)
        assertEquals(100_000L, n.desk.saleBalance(sale))
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-033-04 a collected cargo is not voided`() {
        val c = company()
        val n = notes(c)
        val cargo = n.requested(n.body(amount = 30_000))
        n.approved(cargo)
        val receipt = n.receiptOnCargo(cargo, 10_000).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(20_000L, n.cargoBalance(cargo))
        n.void(cargo).expectError(409, "SAL_CUSTOMER_NOTE_APPLIED").also {
            assertEquals(10_000L, it.read<Number>("$.params.collected").toLong())
        }
        n.desk.void(receipt).andExpect(status().isOk)
        n.void(cargo).andExpect(status().isOk)
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-SAL-027-01 the list and its filters`() {
        val c = company()
        val n = notes(c)
        val other = c.customer()
        val one = n.requested()
        n.approved(one)
        val two = n.requested(n.body(customer = other, amount = 5_000))
        val three = n.requested(n.body(amount = 7_000))
        n.reject(three)
        val all = n.reader.get(NOTES).andExpect(status().isOk)
        assertEquals(3, all.read<List<String>>("$.items[*].id").size)
        assertEquals(listOf(two), n.reader.get(NOTES, "status" to "PENDIENTE").read<List<String>>("$.items[*].id"))
        assertEquals(
            setOf(one),
            n.reader
                .get(
                    NOTES,
                    "customerId" to c.credit.toString(),
                    "status" to "CONTABILIZADA",
                ).read<List<String>>("$.items[*].id")
                .toSet(),
        )
        assertEquals(
            0,
            n.reader
                .get(NOTES, "kind" to "ABONO")
                .read<List<String>>("$.items[*].id")
                .size,
        )
        assertEquals(
            listOf(
                7_000L,
                5_000L,
                30_000L,
            ).sorted().reversed(),
            n.reader.get(NOTES, "sort" to "-amount").read<List<Number>>("$.items[*].amount").map {
                it.toLong()
            },
        )
        n.reader.get(NOTES, "sort" to "foo").expectError(400, "SORT_FIELD_INVALID")
        n.reader.get(NOTES, "status" to "X").expectError(400, "QUERY_PARAM_INVALID")
        n.reader.get(NOTES, "from" to "2026-12-31", "to" to "2026-01-01").expectError(400, "QUERY_PARAM_INVALID")
        n.requester.get(NOTES).andExpect(status().isOk)
        signedIn(c.tenant, NOTE_CREATE.replace("create", "approve")).get(NOTES).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(
            0,
            notes(company())
                .reader
                .get(NOTES)
                .read<List<String>>("$.items[*].id")
                .size,
        )
    }
}
