package com.bbacore.purchasing.pay

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.PendingCount
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.pending
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.long
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-PAY-009: approve a supplier payment, which posts it (BR-PAY-013..018, BR-TRE-008, BR-JRN-015, BR-APR-002). */
class SupplierPaymentApproveApiTest : AbstractApiTest() {
    @Autowired private lateinit var approvals: Approvals

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    /** UC-REP-004's payment line for [person] from the engine's read of the open rounds (slice 11a-2). */
    private fun PaymentDesk.pendingFor(person: TestClient): PendingCount {
        val id = UUID.fromString(person.get("/api/v1/me").read<String>("$.user.id"))
        return tenantTransaction
            .execute(c.tenant) { approvals.open(setOf(SubjectType.PAYMENT), id) }
            .pending(SubjectType.PAYMENT, StepKind.APPROVE)
    }

    /**
     * `approval.api.Approvals.open` (slice 11a-2, for UC-REP-004's payment line): a payment counts for whoever may approve it, never for
     * whoever prepared it (BR-APR-002), and the approval endpoint answers each person as the count says.
     */
    @Test
    fun `the payments a person may approve are the ones the endpoint approves for them`() {
        val d = desk()
        val invoice = d.invoiceOf(50_000)
        val preparer = d.person(PAY_READ, PAY_PREPARE, PAY_APPROVE)
        val payment = d.prepare(d.body(listOf(invoice to 10_000L)), by = preparer).andExpect(status().isCreated).read<String>("$.id")
        desk().let { other -> other.prepared(other.body(listOf(other.invoiceOf(5_000) to 1_000L))) }

        assertEquals(PendingCount(0, 1), d.pendingFor(preparer))
        assertEquals(PendingCount(1, 1), d.pendingFor(d.manager), "another company's payment never counts")
        assertEquals("SUBMITTER", d.approve(payment, by = preparer).refused(422, "APR_SEGREGATION_OF_DUTIES").read<String>("$.params.role"))
        d.approve(payment, by = d.manager).andExpect(status().isOk)
        assertEquals(PendingCount(0, 0), d.pendingFor(d.manager))
        assertEquals(PendingCount(0, 0), d.pendingFor(preparer))
    }

    /** BR-APR-008: the list and the page mark the payment the session prepared, and the server still refuses it (UC-PAY-006). */
    @Test
    fun `TC-PAY-006-07 barred marks the payments the session prepared and still refuses them`() {
        val d = desk()
        val invoice = d.invoiceOf(50_000)
        val preparer = d.person(PAY_READ, PAY_PREPARE, PAY_APPROVE)
        val reader = d.person(PAY_READ)
        val payment = d.prepare(d.body(listOf(invoice to 10_000L)), by = preparer).andExpect(status().isCreated).read<String>("$.id")
        val role = { by: TestClient -> by.get(PAYMENTS).read<List<String?>>("$.items[?(@.id == '$payment')].barred.role").singleOrNull() }

        assertEquals("SUBMITTER", role(preparer))
        assertNull(role(d.manager), "another approver may decide it")
        assertNull(role(reader), "no permission to approve: the permission's reason, not this field's")
        assertEquals("SUBMITTER", preparer.get("$PAYMENTS/$payment").read<String>("$.barred.role"))
        assertEquals("SUBMITTER", d.approve(payment, by = preparer).refused(422, "APR_SEGREGATION_OF_DUTIES").read<String>("$.params.role"))
        d.approve(payment, by = d.manager).andExpect(status().isOk)
        assertNull(role(preparer), "an approved payment waits for nothing")
    }

    private fun desk(years: List<Int>? = null): PaymentDesk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        val c = if (years == null) PayCompany(clock, signer) else PayCompany(clock, signer, years = years)
        return PaymentDesk(c, signer)
    }

    private fun PaymentDesk.banker(): TestClient = person("bank.read", "bank_account.update", "bank_account.create")

    private fun PaymentDesk.bankVersion(id: UUID): Long = banker().get("/api/v1/bank-accounts/$id").read<Number>("$.version").toLong()

    private fun PaymentDesk.changeBank(
        id: UUID,
        body: String,
        version: Long = bankVersion(id),
    ) = banker().patch("/api/v1/bank-accounts/$id", body, "\"$version\"")

    /** A sensitive change of [supplier] through UC-SUP-004, then its validation and approval by two other people. */
    private fun PaymentDesk.reapprove(
        supplier: UUID,
        patch: String,
    ) {
        val editor = person("supplier.read", "supplier.update")
        val version = editor.get("/api/v1/suppliers/$supplier").read<Number>("$.version")
        editor.patch("/api/v1/suppliers/$supplier", patch, "\"$version\"").andExpect(status().isOk)
        val reviewer = person("supplier.read", "supplier.review")
        reviewer
            .post(
                "/api/v1/suppliers/$supplier/validate",
                null,
                ifMatch(reviewer.get("/api/v1/suppliers/$supplier").read<Number>("$.version")),
            ).andExpect(status().isOk)
        val approver = person("supplier.read", "supplier.approve")
        approver
            .post(
                "/api/v1/suppliers/$supplier/approve",
                null,
                ifMatch(approver.get("/api/v1/suppliers/$supplier").read<Number>("$.version")),
            ).andExpect(status().isOk)
    }

    @Test
    fun `TC-PAY-009-02 approval posts the entry and lowers the balances`() {
        val d = desk()
        val c = d.c
        val first = c.recorded(c.body(listOf(c.expense(649_600)), vatCredit = false, extra = """"costCenterId":"${c.cc}""""))
        val second = c.recorded(c.body(listOf(c.expense(400_000)), vatCredit = false, branch = c.b2))
        val id = d.prepared(d.body(listOf(first to 649_600L, second to 200_000L), reference = "000777"))
        val balance = c.balance()
        assertFalse(d.hasMovements(c.bank))
        val approved = d.approve(id).andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
        val number = approved.read<String>("$.number")
        assertEquals("CONTABILIZADO", approved.read<String>("$.status"))
        assertEquals("APPROVED", approved.read<String>("$.round.status"))
        assertEquals(c.idOf(d.manager).toString(), approved.read<String>("$.round.closedBy"))
        assertEquals(c.idOf(d.manager).toString(), approved.read<String>("$.decidedBy.id"))
        assertNull(approved.read<Any?>("$.payee"), "not pending")
        assertEquals("POSTED", approved.read<String>("$.entry.status"))
        assertTrue(approved.read<String>("$.entry.number").startsWith("EG-${c.today().year}-"))
        assertEquals(listOf(0, 200_000), approved.read<List<Int>>("$.lines[*].invoice.balance"))
        val entry = d.entryOf(id)
        assertEquals("PURCHASING", entry["origin"])
        assertEquals("EG", entry["type"])
        assertEquals("MAIN", entry["document_purpose"])
        assertEquals(number, entry["reference"])
        assertEquals(c.today(), (entry["entry_date"] as java.sql.Date).toLocalDate())
        val lines = c.entryLines(entry["id"])
        assertEquals(
            listOf(
                listOf(Codes.SUPPLIERS, 649_600L, 0L, c.b1, c.cc),
                listOf(Codes.SUPPLIERS, 200_000L, 0L, c.b2, null),
                listOf(Codes.BANK, 0L, 849_600L, null, null),
            ),
            lines.map { listOf(it["code"], it["debit"], it["credit"], it["branch_id"], it["cost_center_id"]) },
        )
        // UC-PAY-001 and UC-PAY-002.
        val list = c.reader.get(INVOICES, "supplierId" to c.supplier.toString())
        assertEquals(0L, list.read<List<Any>>("$.items[?(@.id == '$first')].balance").single().long())
        assertEquals(0L, list.read<List<Any>>("$.items[?(@.id == '$first')].pendingPayments").single().long())
        assertEquals(200_000L, list.read<List<Any>>("$.items[?(@.id == '$second')].balance").single().long())
        val open = c.reader.get(INVOICES, "supplierId" to c.supplier.toString(), "open" to "true").read<List<String>>("$.items[*].id")
        assertFalse(first in open)
        assertTrue(second in open)
        val closed = c.reader.get(INVOICES, "supplierId" to c.supplier.toString(), "open" to "false").read<List<String>>("$.items[*].id")
        assertTrue(first in closed)
        val page = d.invoice(first)
        assertEquals(listOf(number), page.read<List<String>>("$.payments[*].number"))
        assertEquals(listOf(649_600), page.read<List<Int>>("$.payments[*].amount"))
        assertNull(c.reader.get("$INVOICES/$first").read<Any?>("$.payments"), "a reader without payment.read")
        assertEquals(balance - 849_600, c.balance())
        // UC-TRE-002.
        assertTrue(d.banker().get("/api/v1/bank-accounts/${c.bank}").read<Boolean>("$.hasMovements"))
    }

    @Test
    fun `TC-PAY-009-03 the payables account the invoice credited`() {
        val d = desk()
        val c = d.c
        val supplier = c.supplier(payables = Codes.SUPPLIERS_SIBLING)
        val invoice = d.invoiceOf(50_000, supplier = supplier)
        d.reapprove(supplier, """{"payablesAccountId":"${c.account(Codes.OTHER_PAYABLES)}"}""")
        val id = d.prepared(d.body(listOf(invoice to 50_000L), supplier = supplier))
        d.approved(id)
        val debit = c.entryLines(d.entryOf(id)["id"]).first()
        assertEquals(Codes.SUPPLIERS_SIBLING, debit["code"], "the account the invoice's entry credited, not P2 nor the role's")
    }

    @Test
    fun `TC-PAY-009-04 the preparer cannot approve`() {
        val d = desk()
        val c = d.c
        val invoice = d.invoiceOf(50_000)
        val admin = d.person(PAY_READ, PAY_PREPARE, PAY_APPROVE)
        val first = d.prepare(d.body(listOf(invoice to 10_000L)), by = admin).andExpect(status().isCreated).read<String>("$.id")
        val both = d.person(PAY_READ, PAY_PREPARE, PAY_APPROVE)
        val second = d.prepare(d.body(listOf(invoice to 10_000L)), by = both).andExpect(status().isCreated).read<String>("$.id")
        val eg = c.counter("EG")
        listOf(first to admin, second to both).forEach { (id, by) ->
            d
                .approve(id, by = by)
                .refused(422, "APR_SEGREGATION_OF_DUTIES")
                .also {
                    assertEquals("APPROVE", it.read<String>("$.params.step"))
                    assertEquals("SUBMITTER", it.read<String>("$.params.role"))
                }
            val after = d.reader.get("$PAYMENTS/$id")
            assertEquals("PENDIENTE_APROBACION", after.read<String>("$.status"))
            assertEquals("OPEN", after.read<String>("$.round.status"))
            assertNull(after.read<Any?>("$.entry"))
        }
        assertEquals(eg, c.counter("EG"))
    }

    @Test
    fun `TC-PAY-009-05 the supplier or its bank details changed since`() {
        val d = desk()
        val c = d.c
        val changed = c.supplier(method = "ELECTRONICO", bankVerified = true)
        val unverified = c.supplier(method = "ELECTRONICO", bankVerified = true, bankCode = "BAC")
        val first =
            d.prepared(
                d.body(listOf(d.invoiceOf(10_000, supplier = changed) to 10_000L), supplier = changed, method = "ELECTRONICO"),
            )
        val second =
            d.prepared(d.body(listOf(d.invoiceOf(10_000, supplier = unverified) to 10_000L), supplier = unverified, method = "ACH"))
        val editor = d.person("supplier.read", "supplier.update")
        val version = editor.get("/api/v1/suppliers/$changed").read<Number>("$.version")
        editor.patch("/api/v1/suppliers/$changed", """{"beneficiary":"Otra persona"}""", "\"$version\"").andExpect(status().isOk)
        c.owner("UPDATE supplier SET bank_verified = false, version = version + 1 WHERE id = '$unverified'")
        d
            .approve(first)
            .refused(422, "PAY_SUPPLIER_NOT_ACTIVE")
            .also { assertEquals("PENDIENTE_VALIDACION", it.read<String>("$.params.status")) }
        d.approve(second).refused(422, "PAY_BANK_NOT_VERIFIED").also { assertEquals("ACH", it.read<String>("$.params.method")) }
        listOf(first, second).forEach {
            assertEquals("PENDIENTE_APROBACION", d.status(it))
            assertEquals(0L, c.appCount("SELECT count(*) FROM journal_entry WHERE document_id = '$it'"))
        }
    }

    @Test
    fun `TC-PAY-009-06 the bank account changed since, and its ledger account frozen after`() {
        val d = desk()
        val c = d.c
        val k = c.bankAccount("111020104", "K", true)
        val k2 = c.bankAccount("111020106", "K2", true)
        val k4 = c.bankAccount("111020115", "K4", true)
        val invoice = d.invoiceOf(100_000)
        val first = d.prepared(d.body(listOf(invoice to 10_000L), bank = k))
        val second = d.prepared(d.body(listOf(invoice to 10_000L), bank = k2))
        val third = d.prepared(d.body(listOf(invoice to 10_000L), bank = k4))
        val fourth = d.prepared(d.body(listOf(invoice to 10_000L), bank = c.otherBank))
        d.changeBank(k, """{"ledgerAccountId":"${c.account("111020105")}"}""").andExpect(status().isOk)
        d.changeBank(k2, """{"active":false}""").andExpect(status().isOk)
        d.changeBank(k4, """{"active":false}""").andExpect(status().isOk)
        c.bankAccount("111020115", "K4 nueva", true)
        d.approve(first).refused(409, "PAY_BANK_ACCOUNT_CHANGED")
        d.approve(second).refused(422, "PAY_BANK_ACCOUNT_INACTIVE")
        d.approve(third).refused(422, "PAY_BANK_ACCOUNT_INACTIVE")
        d.approved(fourth)
        d.changeBank(c.otherBank, """{"ledgerAccountId":"${c.account("111020105")}"}""").refused(409, "TRE_BANK_ACCOUNT_HAS_MOVEMENTS")
        listOf(first, second, third).forEach { assertEquals("PENDIENTE_APROBACION", d.status(it)) }
        listOf(k, k2, k4).forEach { assertFalse(d.hasMovements(it)) }
        assertTrue(d.hasMovements(c.otherBank))
        val movements = d.person("bank.read").get("/api/v1/bank-movements", "bankAccountId" to c.otherBank.toString())
        assertEquals(0, movements.read<List<Any>>("$.items").size, "a payment is not a bank movement (BR-TRE-004)")
    }

    @Test
    fun `TC-PAY-009-07 the posting is refused, and the copied values are not (BR-JRN-015)`() {
        clock.setTo(Instant.parse("2027-01-10T18:00:00Z"))
        val d = desk(years = listOf(2026))
        val c = d.c
        val december = LocalDate.parse("2026-12-30")
        val invoice = d.invoiceOf(500_000, date = december)
        val costCenter =
            c.recorded(
                c.body(listOf(c.expense(50_000)), vatCredit = false, date = december, extra = """"costCenterId":"${c.cc}""""),
            )
        val closed = d.prepared(d.body(listOf(invoice to 10_000L), date = december))
        val missing = d.prepared(d.body(listOf(invoice to 10_000L), date = LocalDate.parse("2027-01-05")))
        val dimension = d.prepared(d.body(listOf(costCenter to 50_000L), date = december))
        // A supplier's own payables account (one no system role names, so it can be deactivated, BR-COA-007).
        val own = c.supplier(payables = Codes.SUPPLIERS_SIBLING)
        val ownInvoice = d.invoiceOf(10_000, supplier = own, date = december)
        val payables = d.prepared(d.body(listOf(ownInvoice to 10_000L), supplier = own, date = december))
        val bankLine = d.prepared(d.body(listOf(invoice to 10_000L), date = december, bank = c.otherBank))
        val eg = c.counter("EG", 2026)
        val balance = c.balance() + c.balance(own)
        // The invoice's cost centre and payables account deactivated since: the copied values are not refused (BR-JRN-015).
        c.owner("UPDATE cost_center SET active = false, version = version + 1 WHERE id = '${c.cc}'")
        d.approved(dimension)
        // A balance-sheet account with a balance is inactivated through the screen only at zero (BR-COA-009): the fixture sets its guard aside.
        c.owner(
            "ALTER TABLE account DISABLE TRIGGER account_status_guard_tg",
            "UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE id = '${c.account(Codes.SUPPLIERS_SIBLING)}'",
            "ALTER TABLE account ENABLE TRIGGER account_status_guard_tg",
        )
        d.approved(payables)
        assertEquals((eg ?: 0) + 2, c.counter("EG", 2026))
        // The bank's ledger account is checked as ever.
        // A balance-sheet account with a balance is inactivated through the screen only at zero (BR-COA-009): the fixture sets its guard aside.
        c.owner(
            "ALTER TABLE account DISABLE TRIGGER account_status_guard_tg",
            "UPDATE account SET status = 'INACTIVE', version = version + 1 WHERE id = '${c.account(Codes.OTHER_BANK)}'",
            "ALTER TABLE account ENABLE TRIGGER account_status_guard_tg",
        )
        d
            .approve(
                bankLine,
            ).refused(422, "JRN_ACCOUNT_INACTIVE")
            .also { assertEquals(Codes.OTHER_BANK, it.read<String>("$.params.account")) }
        c.owner("UPDATE account SET status = 'ACTIVE', version = version + 1 WHERE id = '${c.account(Codes.OTHER_BANK)}'")
        c.closePeriod(2026, 12)
        // Since slice 13b a payment of closed December posts late in the current month (BR-JRN-018), January 2027, not opened here.
        d.approve(closed).refused(409, "JRN_PERIOD_MISSING").also { assertEquals(2027, it.read<Int>("$.params.year")) }
        d.approve(missing).refused(409, "JRN_PERIOD_MISSING")
        listOf(closed, missing, bankLine).forEach {
            val after = d.reader.get("$PAYMENTS/$it")
            assertEquals("PENDIENTE_APROBACION", after.read<String>("$.status"))
            assertEquals("OPEN", after.read<String>("$.round.status"))
            assertNull(after.read<Any?>("$.entry"))
        }
        assertEquals((eg ?: 0) + 2, c.counter("EG", 2026), "no EG number taken by a refusal")
        assertEquals(balance - 60_000, c.balance() + c.balance(own))
        assertEquals(Codes.SUPPLIERS_SIBLING, c.entryLines(d.entryOf(payables)["id"]).first()["code"])
        assertEquals(c.cc, c.entryLines(d.entryOf(dimension)["id"]).first()["cost_center_id"])
    }

    @Test
    fun `TC-PAY-009-08 wrong status, stale and missing version, not found, no permission`() {
        val d = desk()
        val c = d.c
        val invoice = d.invoiceOf(100_000)
        val approved = d.posted(d.body(listOf(invoice to 10_000L)))
        val rejected = d.prepared(d.body(listOf(invoice to 10_000L))).also { d.reject(it).andExpect(status().isOk) }
        val voided = d.posted(d.body(listOf(invoice to 10_000L))).also { d.void(it).andExpect(status().isOk) }
        listOf(approved to "CONTABILIZADO", rejected to "RECHAZADO", voided to "ANULADO").forEach { (id, s) ->
            d.approve(id).refused(409, "PAY_PAYMENT_STATUS_INVALID").also { assertEquals(s, it.read<String>("$.params.status")) }
        }
        val pending = d.prepared(d.body(listOf(invoice to 10_000L)))
        d.approve(pending, version = 0).refused(412, "VERSION_CONFLICT").also { assertEquals(1, it.read<Int>("$.params.current")) }
        d.manager.post("$PAYMENTS/$pending/approve", null).refused(428, "VERSION_REQUIRED")
        val other = desk()
        other.approve(pending, version = 1).refused(404, "RESOURCE_NOT_FOUND")
        d.approve(pending, by = d.treasurer, version = 1).refused(403, "AUTH_FORBIDDEN").also {
            assertEquals(PAY_APPROVE, it.read<String>("$.params.permission"))
        }
        assertEquals("PENDIENTE_APROBACION", d.status(pending))
        assertEquals(1L, d.version(pending))
    }

    @Test
    fun `TC-PAY-009-10 dates of the entry and the number`() {
        clock.setTo(Instant.parse("2027-01-05T18:00:00Z"))
        val d = desk(years = listOf(2026, 2027))
        val c = d.c
        val invoice = d.invoiceOf(100_000, date = LocalDate.parse("2026-12-20"))
        val id = d.prepared(d.body(listOf(invoice to 40_000L), date = LocalDate.parse("2026-12-31")))
        val approved = d.approved(id)
        assertTrue(approved.read<String>("$.number").startsWith("PAG-2026-"))
        assertTrue(approved.read<String>("$.entry.number").startsWith("EG-2026-"))
        assertEquals(LocalDate.parse("2026-12-31"), (d.entryOf(id)["entry_date"] as java.sql.Date).toLocalDate())
        val aging = d.reader.get(PAYABLES, "asOf" to "2026-12-31")
        assertEquals(60_000, aging.read<Int>("$.totals.total"))
    }

    @Test
    fun `TC-PAY-009-11 the payment's entry in the journal`() {
        val d = desk()
        val c = d.c
        val id = d.posted(d.body(listOf(d.invoiceOf(100_000) to 10_000L)))
        val entry = d.entryOf(id)
        val journal = d.person("journal.read", "journal.void")
        val listed = journal.get("/api/v1/journal-entries", "type" to "EG")
        assertEquals(listOf("PURCHASING"), listed.read<List<String>>("$.items[?(@.id == '${entry["id"]}')].origin"))
        val page = journal.get("/api/v1/journal-entries/${entry["id"]}")
        assertEquals("SUPPLIER_PAYMENT", page.read<String>("$.document.type"))
        assertEquals(id, page.read<String>("$.document.id"))
        assertEquals("MAIN", page.read<String>("$.document.purpose"))
        journal
            .post("/api/v1/journal-entries/${entry["id"]}/void", """{"reason":"A mano"}""", ifMatch(page.read<Int>("$.version")))
            .refused(409, "JRN_ENTRY_BELONGS_TO_DOCUMENT")
            .also {
                assertEquals("SUPPLIER_PAYMENT", it.read<String>("$.params.documentType"))
                assertEquals(id, it.read<String>("$.params.documentId"))
            }
        assertEquals("POSTED", d.entryOf(id)["status"])
    }

    @Test
    fun `TC-PAY-009-12 concurrency on one bank account and one supplier`() {
        val d = desk()
        val c = d.c
        val k = c.bankAccount("111020104", "K", true)
        val k2 = c.bankAccount("111020106", "K2", true)
        val other = c.supplier()
        val a = d.prepared(d.body(listOf(d.invoiceOf(30_000) to 30_000L), bank = k))
        val b = d.prepared(d.body(listOf(d.invoiceOf(20_000, supplier = other) to 20_000L), supplier = other, bank = k))
        val second = d.person(PAY_READ, PAY_APPROVE)
        val before = c.balance() + c.balance(other)
        assertEquals(listOf(200, 200), concurrently({ d.approve(a).status() }, { d.approve(b, by = second).status() }).toList())
        assertEquals(before - 50_000, c.balance() + c.balance(other))
        assertTrue(d.hasMovements(k))
        // The approval and a change of the bank account's ledger account at once.
        val p = d.prepared(d.body(listOf(d.invoiceOf(10_000) to 10_000L), bank = k2))
        val version = d.bankVersion(k2)
        val versionOfP = d.version(p)
        val banker = d.banker()
        val raced =
            concurrently(
                { d.approve(p, version = versionOfP).let { it.status() to it.body() } },
                {
                    banker.patch("/api/v1/bank-accounts/$k2", """{"ledgerAccountId":"${c.account("111020105")}"}""", "\"$version\"").let {
                        it.status() to
                            it.body()
                    }
                },
            )
        val (approval, change) = raced
        assertTrue(
            (
                approval.first == 200 &&
                    (change.second.contains("TRE_BANK_ACCOUNT_HAS_MOVEMENTS") || change.second.contains("VERSION_CONFLICT"))
            ) ||
                (change.first == 200 && approval.second.contains("PAY_BANK_ACCOUNT_CHANGED")),
            "approval $approval, change $change",
        )
        // Two payments of one supplier at once.
        val x = d.prepared(d.body(listOf(d.invoiceOf(5_000) to 5_000L)))
        val y = d.prepared(d.body(listOf(d.invoiceOf(7_000) to 7_000L)))
        val balance = c.balance()
        assertEquals(listOf(200, 200), concurrently({ d.approve(x).status() }, { d.approve(y, by = second).status() }).toList())
        assertEquals(balance - 12_000, c.balance())
        assertTrue(c.drift().isEmpty())
    }

    @Test
    fun `TC-PAY-009-13 audit events`() {
        val d = desk()
        val c = d.c
        val id = d.prepared(d.body(listOf(d.invoiceOf(100_000) to 25_000L)))
        val approved = d.approved(id)
        val event = auditEvents(c.tenant, "supplier_payment.approve").single()
        assertEquals(UUID.fromString(id), event.entityId)
        assertEquals("INFO", event.severity)
        val after = checkNotNull(event.after)
        assertTrue(after.contains("\"entry\": \"${approved.read<String>("$.entry.number")}\""), after)
        assertTrue(after.contains("\"total\": 25000") && after.contains("\"status\": \"CONTABILIZADO\""), after)
        assertTrue(checkNotNull(event.before).contains("\"status\": \"PENDIENTE_APROBACION\""))
        assertEquals(
            1,
            auditEvents(c.tenant, "journal_entry.post").count { it.entityId == d.entryOf(id)["id"] },
        )
        // BR-PAY-020: the payee approved, its account number masked to its last four characters.
        val banked = c.supplier(method = "ELECTRONICO", bankVerified = true)
        val paid =
            d.posted(d.body(listOf(d.invoiceOf(10_000, supplier = banked) to 10_000L), supplier = banked, method = "ELECTRONICO"))
        val payee = checkNotNull(auditEvents(c.tenant, "supplier_payment.approve").single { it.entityId == UUID.fromString(paid) }.after)
        val supplier = c.query("SELECT legal_name, bank_name, bank_account_number FROM supplier WHERE id = ?", banked).single()
        val number = supplier["bank_account_number"].toString()
        assertTrue(payee.contains("\"bankName\": \"${supplier["bank_name"]}\""), payee)
        assertTrue(payee.contains("\"bankAccountNumber\": \"****${number.takeLast(4)}\""), payee)
        assertTrue(payee.contains("\"beneficiary\": \"${supplier["legal_name"]}\""), payee)
        assertFalse(payee.contains(number), payee)
    }

    @Test
    fun `TC-PAY-009-14 the payee changed since the preparation`() {
        // BR-PAY-020 (security review of 6c-2, L1): approval is tied to the bank details the payment was prepared for.
        val d = desk()
        val c = d.c
        val moved = c.supplier(method = "ELECTRONICO", bankVerified = true)
        val termsOnly = c.supplier(method = "ELECTRONICO", bankVerified = true)
        val first =
            d.prepared(d.body(listOf(d.invoiceOf(10_000, supplier = moved) to 10_000L), supplier = moved, method = "ELECTRONICO"))
        val second =
            d.prepared(
                d.body(listOf(d.invoiceOf(10_000, supplier = termsOnly) to 10_000L), supplier = termsOnly, method = "ELECTRONICO"),
            )
        val editor = d.person("supplier.read", "supplier.update")
        val reviewer = d.person("supplier.read", "supplier.review")
        val approver = d.person("supplier.read", "supplier.approve")

        fun reapprove(
            supplier: UUID,
            change: String,
        ) {
            val path = "/api/v1/suppliers/$supplier"
            val version = { editor.get(path).read<Number>("$.version") }
            editor.patch(path, change, "\"${version()}\"").andExpect(status().isOk)
            reviewer.post("$path/validate", null, ifMatch(version())).andExpect(status().isOk)
            approver.post("$path/approve", null, ifMatch(version())).andExpect(status().isOk)
            assertEquals("ACTIVO", editor.get(path).read<String>("$.status"))
        }
        // The account number changed, verified again and the supplier approved again (BR-SUP-001, BR-SUP-009): still the old payee.
        reapprove(moved, """{"bankAccountNumber":"999-000111-7","bankVerified":true}""")
        // A change of the credit terms only: the payee is the same.
        reapprove(termsOnly, """{"creditDays":45}""")
        d.approve(first).refused(409, "PAY_PAYEE_CHANGED")
        assertEquals("PENDIENTE_APROBACION", d.status(first))
        assertEquals("OPEN", d.reader.get("$PAYMENTS/$first").read<String>("$.round.status"))
        assertEquals(0L, c.appCount("SELECT count(*) FROM journal_entry WHERE document_id = '$first'"))
        d.approved(second)
        // The way out is a rejection and a new preparation, for the payee as it is now.
        d.reject(first).andExpect(status().isOk)
        val again =
            d.prepared(d.body(listOf(d.invoiceOf(10_000, supplier = moved) to 10_000L), supplier = moved, method = "ELECTRONICO"))
        d.approved(again)
        // A payment prepared before the fingerprint was kept (none stored) is refused too: the check fails closed.
        val legacy =
            d.prepared(
                d.body(listOf(d.invoiceOf(10_000, supplier = termsOnly) to 10_000L), supplier = termsOnly, method = "ELECTRONICO"),
            )
        // Such a row cannot be written any more (the insert check, and the guard freezes the column), so the owner writes it with the
        // guard off inside one transaction: DDL is transactional, so no other session ever sees the guard disabled.
        c.owner(
            "BEGIN; ALTER TABLE supplier_payment DISABLE TRIGGER supplier_payment_guard_tg; " +
                "UPDATE supplier_payment SET payee_fingerprint = NULL WHERE id = '$legacy'; SET CONSTRAINTS ALL IMMEDIATE; " +
                "ALTER TABLE supplier_payment ENABLE TRIGGER supplier_payment_guard_tg; COMMIT",
        )
        assertEquals(1L, c.appCount("SELECT count(*) FROM supplier_payment WHERE id = '$legacy' AND payee_fingerprint IS NULL"))
        d.approve(legacy).refused(409, "PAY_PAYEE_CHANGED")
        assertEquals("PENDIENTE_APROBACION", d.status(legacy))
    }

    @Test
    fun `TC-PAY-009-32 the payee's bank code is part of the fingerprint (security review of 14b-5)`() {
        // BR-PAY-020: an ACH payment to one bank (BAC, not the paying account's own) must not go to another (GYT) once approved
        // again: both pass the destination check, so only the fingerprint sees the change.
        val d = desk()
        val c = d.c
        val supplier = c.supplier(method = "ACH", bankVerified = true, bankCode = "BAC")
        val id = d.prepared(d.body(listOf(d.invoiceOf(10_000, supplier = supplier) to 10_000L), supplier = supplier, method = "ACH"))
        val editor = d.person("supplier.read", "supplier.update")
        val reviewer = d.person("supplier.read", "supplier.review")
        val approver = d.person("supplier.read", "supplier.approve")
        val path = "/api/v1/suppliers/$supplier"
        val version = { editor.get(path).read<Number>("$.version") }
        editor.patch(path, """{"bankCode":"GYT","bankVerified":true}""", "\"${version()}\"").andExpect(status().isOk)
        reviewer.post("$path/validate", null, ifMatch(version())).andExpect(status().isOk)
        approver.post("$path/approve", null, ifMatch(version())).andExpect(status().isOk)
        assertEquals("ACTIVO", editor.get(path).read<String>("$.status"))
        d.approve(id).refused(409, "PAY_PAYEE_CHANGED")
        assertEquals("PENDIENTE_APROBACION", d.status(id))
        assertEquals(0L, c.appCount("SELECT count(*) FROM journal_entry WHERE document_id = '$id'"))
        // The way out is a rejection and a new preparation for the bank as it is now.
        d.reject(id).andExpect(status().isOk)
        d.approved(d.prepared(d.body(listOf(d.invoiceOf(10_000, supplier = supplier) to 10_000L), supplier = supplier, method = "ACH")))
    }

    @Test
    fun `TC-PAY-009-33 a payment prepared under the earlier four-field fingerprint is refused cleanly`() {
        // The hash gained the bank code on 2026-12-12: a payment pending then keeps the old value and fails the check with the
        // same code as any changed payee (409 PAY_PAYEE_CHANGED, never a 500); it is rejected and prepared again.
        val d = desk()
        val c = d.c
        val supplier = c.supplier(method = "ELECTRONICO", bankVerified = true, bankCode = "BI")
        val id =
            d.prepared(
                d.body(listOf(d.invoiceOf(10_000, supplier = supplier) to 10_000L), supplier = supplier, method = "ELECTRONICO"),
            )

        // The value as the hash computes it: each field "length:text;", the SHA-256 in lower-case hex (ASCII fixture). The control
        // payment written with the bank code approves, so the SQL below is the hash and the four-field one differs only by the code.
        fun field(expr: String) = "length($expr) || ':' || $expr || ';'"

        fun setFingerprint(
            payment: String,
            withCode: Boolean,
        ) {
            val text =
                listOfNotNull(
                    field("coalesce(nullif(s.beneficiary, ''), s.legal_name)"),
                    field("s.bank_name"),
                    if (withCode) field("s.bank_code") else null,
                    field("s.bank_account_type"),
                    field("s.bank_account_number"),
                ).joinToString(" || ")
            c.owner(
                "BEGIN; ALTER TABLE supplier_payment DISABLE TRIGGER supplier_payment_guard_tg; " +
                    "UPDATE supplier_payment p SET payee_fingerprint = encode(sha256(convert_to($text, 'UTF8')), 'hex') " +
                    "FROM supplier s WHERE s.id = p.supplier_id AND p.id = '$payment'; SET CONSTRAINTS ALL IMMEDIATE; " +
                    "ALTER TABLE supplier_payment ENABLE TRIGGER supplier_payment_guard_tg; COMMIT",
            )
        }
        val control =
            d.prepared(d.body(listOf(d.invoiceOf(10_000, supplier = supplier) to 10_000L), supplier = supplier, method = "ELECTRONICO"))
        setFingerprint(control, withCode = true)
        d.approved(control)
        setFingerprint(id, withCode = false)
        d.approve(id).refused(409, "PAY_PAYEE_CHANGED")
        assertEquals("PENDIENTE_APROBACION", d.status(id))
        d.reject(id).andExpect(status().isOk)
        d.approved(
            d.prepared(d.body(listOf(d.invoiceOf(10_000, supplier = supplier) to 10_000L), supplier = supplier, method = "ELECTRONICO")),
        )
    }

    @Test
    fun `TC-PAY-009-15 a payables account that requires a dimension now (BR-JRN-015)`() {
        // BR-JRN-015 widened by the user on 2026-11-24: the copied debit is exempt from the required-dimension test too.
        val d = desk()
        val c = d.c
        val invoice = d.invoiceOf(30_000)
        val payment = d.prepared(d.body(listOf(invoice to 30_000L)))
        val other = d.prepared(d.body(listOf(d.invoiceOf(10_000) to 10_000L), bank = c.otherBank))
        val payables = c.account(Codes.SUPPLIERS)
        c.owner("UPDATE account SET require_cost_center = true, version = version + 1 WHERE id = '$payables'")
        d.approved(payment)
        val debit = c.entryLines(d.entryOf(payment)["id"]).first()
        assertEquals(Codes.SUPPLIERS, debit["code"])
        assertNull(debit["cost_center_id"])
        // The bank's credit keeps the test: a bank ledger account that requires a cost centre refuses the posting (E8).
        c.owner("UPDATE account SET require_cost_center = true, version = version + 1 WHERE id = '${c.account(Codes.OTHER_BANK)}'")
        d
            .approve(other)
            .refused(422, "JRN_LINE_DIMENSION_REQUIRED")
            .also { assertEquals(2, it.read<Number>("$.params.line").toInt()) }
        assertEquals("PENDIENTE_APROBACION", d.status(other))
    }

    private fun org.springframework.test.web.servlet.ResultActions.status(): Int = andReturn().response.status

    private fun org.springframework.test.web.servlet.ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> concurrently(
        first: () -> T,
        second: () -> T,
    ): Pair<T, T> {
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val a =
            pool.submit<T> {
                start.await()
                first()
            }
        val b =
            pool.submit<T> {
                start.await()
                second()
            }
        start.countDown()
        val result = a.get(60, TimeUnit.SECONDS) to b.get(60, TimeUnit.SECONDS)
        pool.shutdown()
        return result
    }
}
