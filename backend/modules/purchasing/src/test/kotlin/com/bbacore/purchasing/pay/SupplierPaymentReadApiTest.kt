package com.bbacore.purchasing.pay

import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.long
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-PAY-006 and UC-PAY-007: list and see supplier payments; UC-PAY-011: reject one (BR-PAY-017, BR-APR-002). */
class SupplierPaymentReadApiTest : AbstractApiTest() {
    private fun desk(): PaymentDesk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        return PaymentDesk(PayCompany(clock, signer), signer)
    }

    @Test
    fun `TC-PAY-006-02 body and default order`() {
        val d = desk()
        val c = d.c
        val invoice = d.invoiceOf(500_000, date = c.today().minusDays(5))
        val yesterday = d.prepared(d.body(listOf(invoice to 1_000L), date = c.today().minusDays(1)))
        val second = d.prepared(d.body(listOf(invoice to 2_000L)))
        val third = d.prepared(d.body(listOf(invoice to 3_000L)))
        val list = d.reader.get(PAYMENTS).andExpect(status().isOk)
        assertEquals(listOf(third, second, yesterday), list.read<List<String>>("$.items[*].id"))
        assertFalse(list.read<Boolean>("$.page.hasNext"))
        assertNull(list.read<Map<String, Any?>>("$.page")["total"])
        val item = list.read<Map<String, Any?>>("$.items[0]")
        listOf(
            "id",
            "number",
            "status",
            "supplier",
            "bankAccount",
            "bankLedgerAccount",
            "method",
            "reference",
            "paymentDate",
            "currency",
            "total",
            "lineCount",
            "notes",
            "round",
            "preparedBy",
            "decidedBy",
            "decidedAt",
            "entry",
            "reversal",
            "voidReason",
            "voidedAt",
            "voidedBy",
            "version",
            "createdAt",
            "createdBy",
            "updatedAt",
            "updatedBy",
        ).forEach { assertTrue(it in item, "$it in the item") }
        assertEquals(1, list.read<Int>("$.items[0].round.stepCount"))
        assertNull(list.read<Any?>("$.items[0].entry"))
        assertNull(list.read<Any?>("$.items[0].lines"))
        assertEquals("BI Monetaria", list.read<String>("$.items[0].bankAccount.name"))
    }

    @Test
    fun `TC-PAY-006-03 sort and invalid sort`() {
        val d = desk()
        val invoice = d.invoiceOf(500_000)
        val ids = listOf(5_000L, 2_000L, 2_000L, 9_000L).map { d.prepared(d.body(listOf(invoice to it))) }
        val byTotal = d.reader.get(PAYMENTS, "sort" to "total").read<List<String>>("$.items[*].id")
        assertEquals(listOf(ids[1], ids[2], ids[0], ids[3]), byTotal, "totals ascending, the id breaking the tie")
        val byNumber = d.reader.get(PAYMENTS, "sort" to "-number").read<List<String>>("$.items[*].id")
        assertEquals(ids.reversed(), byNumber)
        d.reader
            .get(PAYMENTS, "sort" to "supplier")
            .refused(400, "SORT_FIELD_INVALID")
            .also {
                assertEquals(
                    listOf("paymentDate", "number", "total"),
                    it.read<List<String>>("$.params.allowed").sortedBy { f ->
                        listOf("paymentDate", "number", "total").indexOf(f)
                    },
                )
            }
    }

    @Test
    fun `TC-PAY-006-04 filters`() {
        val d = desk()
        val c = d.c
        val other = c.supplier()
        val invoice = d.invoiceOf(500_000, date = c.today().minusDays(5))
        val theirs = d.invoiceOf(500_000, supplier = other)
        val pending = d.prepared(d.body(listOf(invoice to 1_000L), reference = "ALFA-001", date = c.today().minusDays(2)))
        val posted = d.posted(d.body(listOf(invoice to 1_000L), reference = "BETA-002", date = c.today().minusDays(1)))
        val rejected = d.prepared(d.body(listOf(theirs to 1_000L), supplier = other, bank = c.otherBank, reference = "GAMA-003"))
        d.reject(rejected).andExpect(status().isOk)
        val voided = d.posted(d.body(listOf(theirs to 1_000L), supplier = other, bank = c.otherBank, reference = "DELTA-004"))
        d.void(voided).andExpect(status().isOk)

        fun ids(vararg query: Pair<String, String>) =
            d.reader
                .get(PAYMENTS, *query)
                .read<List<String>>("$.items[*].id")
                .toSet()
        assertEquals(setOf(pending, posted), ids("supplierId" to c.supplier.toString()))
        assertEquals(setOf(pending), ids("status" to "PENDIENTE_APROBACION"))
        val response = d.reader.get(PAYMENTS, "status" to "CONTABILIZADO")
        assertEquals(setOf(posted), response.read<List<String>>("$.items[*].id").toSet())
        val both = d.reader.getWith(PAYMENTS, emptyMap(), "status" to "CONTABILIZADO", "status" to "ANULADO")
        assertEquals(setOf(posted, voided), both.read<List<String>>("$.items[*].id").toSet())
        assertEquals(setOf(rejected, voided), ids("bankAccountId" to c.otherBank.toString()))
        val yesterday = c.today().minusDays(1).toString()
        assertEquals(setOf(posted), ids("from" to yesterday, "to" to yesterday))
        assertEquals(setOf(rejected), ids("q" to "gama"))
        val number = d.reader.get("$PAYMENTS/$posted").read<String>("$.number")
        assertEquals(setOf(posted), ids("q" to number.takeLast(6)))
        val page = d.reader.get(PAYMENTS, "size" to "1")
        assertEquals(1, page.read<List<Any>>("$.items").size)
        assertTrue(page.read<Boolean>("$.page.hasNext"))
    }

    @Test
    fun `TC-PAY-006-05 invalid parameters`() {
        val d = desk()
        listOf(
            arrayOf("status" to "APLICADO") to "status",
            arrayOf("supplierId" to "abc") to "supplierId",
            arrayOf("bankAccountId" to "abc") to "bankAccountId",
            arrayOf("from" to "2026-13-01") to "from",
            arrayOf("from" to "2026-11-02", "to" to "2026-11-01") to "from",
            arrayOf("q" to "q".repeat(51)) to "q",
            arrayOf("foo" to "1") to "foo",
        ).forEach { (query, param) ->
            d.reader
                .get(PAYMENTS, *query)
                .refused(400, "QUERY_PARAM_INVALID")
                .also { assertEquals(param, it.read<String>("$.params.param")) }
        }
        d.reader.get(PAYMENTS, "size" to "201").refused(400, "PAGE_SIZE_INVALID")
    }

    @Test
    fun `TC-PAY-006-06 tenant isolation and no permission`() {
        val a = desk()
        val b = desk()
        val aReference = reference()
        val aPayment = a.prepared(a.body(listOf(a.invoiceOf(50_000) to 1_000L), reference = aReference))
        val bPayment = b.prepared(b.body(listOf(b.invoiceOf(50_000) to 1_000L)))
        val listed = b.reader.get(PAYMENTS)
        assertEquals(listOf(bPayment), listed.read<List<String>>("$.items[*].id"))
        assertFalse(listed.read<List<String>>("$.items[*].id").contains(aPayment))
        assertEquals(
            0,
            b.reader
                .get(PAYMENTS, "supplierId" to a.c.supplier.toString())
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(
            0,
            b.reader
                .get(PAYMENTS, "q" to aReference)
                .read<List<Any>>("$.items")
                .size,
        )
        // RLS alone, as the application role: tenant B sees none of A's payments or lines.
        assertEquals(0L, b.c.appCount("SELECT count(*) FROM supplier_payment WHERE id = '$aPayment'"))
        assertEquals(0L, b.c.appCount("SELECT count(*) FROM supplier_payment_line WHERE payment_id = '$aPayment'"))
        assertEquals(1L, a.c.appCount("SELECT count(*) FROM supplier_payment"))
        val purchases = a.person(INV_READ, "purchase_order.read", "purchase_order.review")
        purchases.get(PAYMENTS).refused(403, "AUTH_FORBIDDEN").also { assertEquals(PAY_READ, it.read<String>("$.params.permission")) }
    }

    @Test
    fun `TC-PAY-007-02 body with lines, round and entry`() {
        val d = desk()
        val c = d.c
        val first = d.invoiceOf(649_600)
        val second = d.invoiceOf(400_000)
        val id = d.posted(d.body(listOf(first to 649_600L, second to 200_000L)))
        val page =
            d.reader
                .get("$PAYMENTS/$id")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals(listOf(first, second), page.read<List<String>>("$.lines[*].invoice.id"))
        assertEquals(listOf(0, 200_000), page.read<List<Int>>("$.lines[*].invoice.balance"))
        assertEquals(listOf(649_600, 200_000), page.read<List<Int>>("$.lines[*].amount"))
        assertEquals("APPROVED", page.read<String>("$.round.status"))
        assertEquals(1, page.read<Int>("$.round.stepCount"))
        assertEquals(c.idOf(d.treasurer).toString(), page.read<String>("$.round.submittedBy"))
        assertEquals(c.idOf(d.manager).toString(), page.read<String>("$.round.closedBy"))
        assertNotNull(page.read<String>("$.decidedBy.name"))
        assertTrue(page.read<String>("$.entry.number").startsWith("EG-"))
        assertEquals("POSTED", page.read<String>("$.entry.status"))
        assertNull(page.read<Any?>("$.payee"), "not pending")
    }

    @Test
    fun `TC-PAY-007-03 the payee while pending`() {
        val d = desk()
        val c = d.c
        val supplier = c.supplier(method = "TRANSFERENCIA", bankVerified = true, beneficiary = "Juan Pérez")
        val id =
            d.prepared(
                d.body(listOf(d.invoiceOf(50_000, supplier = supplier) to 1_000L), supplier = supplier, method = "TRANSFERENCIA"),
            )
        listOf(d.treasurer, d.manager).forEach { by ->
            val page = by.get("$PAYMENTS/$id")
            assertEquals("Juan Pérez", page.read<String>("$.payee.beneficiary"))
            assertEquals("Banco Industrial", page.read<String>("$.payee.bankName"))
            assertEquals("MONETARIA", page.read<String>("$.payee.bankAccountType"))
            assertTrue(page.read<String>("$.payee.bankAccountNumber").startsWith("000-654321-"))
            assertTrue(page.read<Boolean>("$.payee.bankVerified"))
            assertEquals("TRANSFERENCIA", page.read<String>("$.payee.paymentMethod"))
        }
        c.owner("UPDATE supplier SET beneficiary = NULL, version = version + 1 WHERE id = '$supplier'")
        val legal = d.manager.get("$PAYMENTS/$id")
        assertEquals(legal.read<String>("$.supplier.legalName"), legal.read<String>("$.payee.beneficiary"))
    }

    @Test
    fun `TC-PAY-007-04 not found, tenant isolation, no permission`() {
        val a = desk()
        val b = desk()
        val id = a.prepared(a.body(listOf(a.invoiceOf(50_000) to 1_000L)))
        b.reader.get("$PAYMENTS/$id").refused(404, "RESOURCE_NOT_FOUND")
        a.reader.get("$PAYMENTS/${UUID.randomUUID()}").refused(404, "RESOURCE_NOT_FOUND")
        a.reader.get("$PAYMENTS/abc").refused(404, "RESOURCE_NOT_FOUND")
        a
            .person(INV_READ, "purchase_order.read", "purchase_order.review")
            .get("$PAYMENTS/$id")
            .refused(403, "AUTH_FORBIDDEN")
            .also { assertEquals(PAY_READ, it.read<String>("$.params.permission")) }
    }

    @Test
    fun `TC-PAY-007-05 the payee only for who prepares or approves payments`() {
        val d = desk()
        val c = d.c
        val supplier = c.supplier(method = "TRANSFERENCIA", bankVerified = true)
        val id =
            d.prepared(
                d.body(listOf(d.invoiceOf(50_000, supplier = supplier) to 1_000L), supplier = supplier, method = "TRANSFERENCIA"),
            )
        // CONTADOR and AUDITOR hold payment.read only.
        val page = d.reader.get("$PAYMENTS/$id").andExpect(status().isOk)
        assertNull(page.read<Any?>("$.payee"))
        assertEquals(1, page.read<List<Any>>("$.lines").size)
        assertNotNull(d.treasurer.get("$PAYMENTS/$id").read<Any?>("$.payee"))
        assertNotNull(d.manager.get("$PAYMENTS/$id").read<Any?>("$.payee"))
    }

    @Test
    fun `TC-PAY-011-02 rejected with a reason, amounts and number freed`() {
        val d = desk()
        val c = d.c
        val invoice = d.invoiceOf(100_000)
        val id = d.prepared(d.body(listOf(invoice to 60_000L), reference = "000777"))
        val last = c.counter("PAG")
        val rejected =
            d
                .reject(
                    id,
                    reason = "Cuenta equivocada",
                    version = 1,
                ).andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"2\""))
        assertEquals("RECHAZADO", rejected.read<String>("$.status"))
        assertEquals("REJECTED", rejected.read<String>("$.round.status"))
        assertEquals("Cuenta equivocada", rejected.read<String>("$.round.rejectionReason"))
        assertEquals(c.idOf(d.manager).toString(), rejected.read<String>("$.decidedBy.id"))
        assertNull(rejected.read<Any?>("$.entry"))
        assertNull(rejected.read<Any?>("$.payee"))
        val reason =
            c
                .query(
                    "SELECT reason FROM approval_step WHERE kind = 'REJECT' " +
                        "AND round_id = (SELECT current_round_id FROM supplier_payment " +
                        "WHERE id = ?::uuid)",
                    id,
                ).single()["reason"]
        assertEquals("Cuenta equivocada", reason)
        val event = auditEvents(c.tenant, "supplier_payment.reject").single()
        assertEquals("WARNING", event.severity)
        assertTrue(checkNotNull(event.after).contains("\"reason\": \"Cuenta equivocada\""))
        assertEquals(0L, c.appCount("SELECT count(*) FROM journal_entry WHERE document_id = '$id'"))
        assertEquals(last, c.counter("PAG"), "the rejected payment keeps its number")
        assertEquals(0L, d.pendingOf(invoice))
        d.prepare(d.body(listOf(invoice to 100_000L), reference = "000777")).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PAY-011-03 the preparer cannot, reason required, wrong status, tenant`() {
        val d = desk()
        val invoice = d.invoiceOf(100_000)
        val both = d.person(PAY_READ, PAY_PREPARE, PAY_APPROVE)
        val id = d.prepare(d.body(listOf(invoice to 10_000L)), by = both).andExpect(status().isCreated).read<String>("$.id")
        d.reject(id, by = both, version = 1).refused(422, "APR_SEGREGATION_OF_DUTIES").also {
            assertEquals("REJECT", it.read<String>("$.params.step"))
            assertEquals("SUBMITTER", it.read<String>("$.params.role"))
        }
        val bodies = listOf("{}" to "REQUIRED", """{"reason":"  "}""" to "REQUIRED", """{"reason":"${"r".repeat(501)}"}""" to "TOO_LONG")
        bodies.forEach { (body, code) ->
            val refused = d.manager.post("$PAYMENTS/$id/reject", body, ifMatch(1)).refused(400, "VALIDATION_FAILED")
            assertEquals(code, refused.read<String>("$.fieldErrors[0].code"))
        }
        val posted = d.posted(d.body(listOf(invoice to 10_000L)))
        d
            .reject(
                posted,
            ).refused(409, "PAY_PAYMENT_STATUS_INVALID")
            .also { assertEquals("CONTABILIZADO", it.read<String>("$.params.status")) }
        d.reject(id, version = 0).refused(412, "VERSION_CONFLICT")
        d.manager.post("$PAYMENTS/$id/reject", """{"reason":"x"}""").refused(428, "VERSION_REQUIRED")
        desk().reject(id, version = 1).refused(404, "RESOURCE_NOT_FOUND")
        d.reject(id, by = d.treasurer, version = 1).refused(403, "AUTH_FORBIDDEN").also {
            assertEquals(PAY_APPROVE, it.read<String>("$.params.permission"))
        }
        assertEquals("PENDIENTE_APROBACION", d.status(id))
        assertEquals(1L, d.version(id))
        assertEquals(
            10_000L,
            d.reader
                .get("$PAYMENTS/$id")
                .read<Any>("$.total")
                .long(),
        )
    }
}
