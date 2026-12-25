package com.bbacore.integrations.pos

import com.bbacore.integrations.sal.CASH_OPERATE
import com.bbacore.integrations.sal.Codes
import com.bbacore.integrations.sal.RECEIPTS
import com.bbacore.integrations.sal.RECEIPT_CREATE
import com.bbacore.integrations.sal.SALES
import com.bbacore.integrations.sal.SALE_CREATE
import com.bbacore.integrations.sal.SALE_READ
import com.bbacore.integrations.sal.SaleTestBase
import com.bbacore.integrations.sal.SalesCompany
import com.bbacore.integrations.sal.expectError
import com.bbacore.integrations.sal.fieldErrors
import com.bbacore.integrations.sal.httpStatus
import com.bbacore.integrations.sal.key
import com.bbacore.integrations.sal.read
import com.bbacore.testsupport.TestDimensions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-POS-003: opening a cash session; and the 7d changes it carries for UC-SAL-003 (the session gate E18, the card form A11, the
 * cash tendered), UC-SAL-009 (a cash receipt's branch and session, E12) and UC-COA-006/007 (the two new roles).
 */
class CashSessionOpenApiTest : SaleTestBase() {
    private fun SalesCompany.sessions() = query("SELECT number FROM cash_session ORDER BY number").map { it["number"] as String }

    @Test
    fun `TC-POS-003-02 open, number and audit`() {
        val c = company()
        val t = till(c)
        val year = c.today().year
        val first =
            t
                .open(float = 50_000)
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(header().exists("Location"))
        val id = first.read<String>("$.id")
        assertEquals("/api/v1/cash-sessions/$id", first.andReturn().response.getHeader("Location"))
        assertEquals("CAJ-$year-000001", first.read("$.number"))
        assertEquals("ABIERTA", first.read("$.status"))
        assertEquals(50_000, first.read<Number>("$.openingFloat").toInt())
        assertEquals(50_000, first.read<Number>("$.expectedCash").toInt())
        assertEquals(c.idOf(t.cashier).toString(), first.read("$.cashier.id"))
        assertEquals(c.today().toString(), first.read("$.openingDate"))
        assertEquals("0101", first.read("$.branch.code"))
        assertNull(first.read<Any?>("$.countedCash"))
        assertEquals(emptyList<Any>(), first.read<List<Any>>("$.sales"))
        assertEquals(emptyList<Any>(), first.read<List<Any>>("$.cashDeposits"))
        assertEquals(listOf("BI Monetaria"), first.read<List<String>>("$.depositAccounts[*].name"))
        val second = t.open(branch = c.b2).andExpect(status().isCreated)
        assertEquals("CAJ-$year-000002", second.read("$.number"))
        assertEquals(0, second.read<Number>("$.openingFloat").toInt())
        val events = auditEvents(c.tenant, "cash_session.open")
        assertEquals(2, events.size)
        assertTrue(events.all { it.severity == "INFO" && it.entityType == "cash_session" })
        val after = events.first().after!!
        assertTrue(after.contains("\"number\": \"CAJ-$year-000001\"") && after.contains("\"branch\": \"0101\""), after)
        assertTrue(after.contains("\"openingFloat\": 50000"), after)
        assertEquals(0L, c.query("SELECT count(*) AS n FROM journal_entry").single()["n"], "opening posts nothing")
    }

    @Test
    fun `TC-POS-003-03 one open per cashier and branch`() {
        val c = company()
        val t = till(c)
        val year = c.today().year
        val first = t.opened(t.cashier)
        t
            .open(t.cashier)
            .expectError(409, "POS_SESSION_ALREADY_OPEN")
            .andExpect(jsonPath("$.params.session").value("CAJ-$year-000001"))
            .andExpect(jsonPath("$.params.sessionId").value(first))
        t.open(t.cashier, branch = c.b2).andExpect(status().isCreated) // A1
        t.open(t.cashier2).andExpect(status().isCreated) // A2
        val race = t.concurrently({ t.open(t.cashier2, branch = c.b2) }, { t.open(t.cashier2, branch = c.b2) })
        assertEquals(listOf(201, 409), race.map { it.httpStatus() }.sorted())
        race.single { it.httpStatus() == 409 }.expectError(409, "POS_SESSION_ALREADY_OPEN")
        // The refused openings kept no number: the next one takes the one after the four sessions.
        assertEquals("CAJ-$year-000005", t.open(t.accountant).andExpect(status().isCreated).read("$.number"))
        assertEquals((1..5).map { "CAJ-$year-00000$it" }, c.sessions())
    }

    @Test
    fun `TC-POS-003-04 invalid body and branch`() {
        val c = company()
        val t = till(c)
        val inactive = TestDimensions.branch(c.tenant, TestDimensions.region(c.tenant, "02"), "0201", active = false)
        val term = c.terminalOf(t.cashier, c.b1)

        fun refused(
            body: String,
            vararg expected: Pair<String, String>,
        ) = t.open(body = body).expectError(400, "VALIDATION_FAILED").also { assertEquals(expected.toSet(), it.fieldErrors()) }
        refused("""{"openingFloat":0}""", "branchId" to "REQUIRED", "terminalId" to "REQUIRED")
        refused("""{"branchId":"${c.b1}","terminalId":"abc"}""", "terminalId" to "INVALID_FORMAT")
        refused("""{"terminalId":"$term","branchId":"${c.b1}","openingFloat":-1}""", "openingFloat" to "OUT_OF_RANGE")
            .andExpect(jsonPath("$.fieldErrors[0].params.min").value(0))
        refused("""{"terminalId":"$term","branchId":"${c.b1}","openingFloat":100000001}""", "openingFloat" to "OUT_OF_RANGE")
            .andExpect(jsonPath("$.fieldErrors[0].params.max").value(100_000_000))
        refused("""{"terminalId":"$term","branchId":"${c.b1}","openingFloat":"abc"}""", "openingFloat" to "INVALID_FORMAT")
        refused("""{"terminalId":"$term","branchId":"abc"}""", "branchId" to "INVALID_FORMAT")
        refused("""{"terminalId":"$term","branchId":"${c.b1}","status":"CERRADA"}""", "status" to "UNKNOWN_FIELD")
        refused("""{"terminalId":"$term","branchId":"${c.b1}","cashierId":"${UUID.randomUUID()}"}""", "cashierId" to "UNKNOWN_FIELD")
        refused("""{"terminalId":"$term","branchId":"${c.b1}","foo":1}""", "foo" to "UNKNOWN_FIELD")
        refused("""{"terminalId":"$term","branchId":"${UUID.randomUUID()}"}""", "branchId" to "REFERENCE_NOT_FOUND")
        refused("""{"terminalId":"$term","branchId":"$inactive"}""", "branchId" to "REFERENCE_INACTIVE")
        assertEquals(emptyList<String>(), c.sessions(), "nothing saved")
        assertNull(c.counter("CAJ"))
    }

    @Test
    fun `TC-POS-003-05 cash in Caja needs the author's open session`() {
        val c = company()
        val t = till(c)
        val credit = t.creditSale(100_000)
        t.opened(t.cashier) // another cashier's session at B1 does not count for the accountant
        val banker = signedIn(c.tenant, SALE_CREATE, SALE_READ, RECEIPT_CREATE, "bank.read", CASH_OPERATE, "customer.read")
        val vta = c.counter("VTA")
        val entries = c.query("SELECT count(*) AS n FROM journal_entry").single()["n"]

        fun required(answer: org.springframework.test.web.servlet.ResultActions) =
            answer.expectError(409, "POS_SESSION_REQUIRED").andExpect(jsonPath("$.params.branch").value("0101"))
        required(t.sale(10_000, by = t.accountant))
        required(t.sale(10_000, by = t.accountant, kind = "CARD"))
        assertEquals(vta, c.counter("VTA"), "a refusal takes no VTA number")
        assertEquals(entries, c.query("SELECT count(*) AS n FROM journal_entry").single()["n"])
        banker
            .post(
                SALES,
                c.body(
                    listOf(c.line(c.service, 1000, 10_000)),
                    customer = c.credit,
                    condition = "CONTADO",
                    extra = """"receivedIn":{"kind":"BANK_ACCOUNT","bankAccountId":"${c.bank}","reference":"TRF-15B"}""",
                ),
                key(),
            ).andExpect(status().isCreated)
            .also { assertNull(it.read<Any?>("$.cashSession")) }
        t.accountant.post(SALES, c.body(listOf(c.line(c.service, 1000, 10_000))), key()).andExpect(status().isCreated)
        required(t.receipt(credit, 1_000, by = t.accountant))
        assertNull(c.counter("REC"), "a refusal takes no REC number")
        banker
            .post(
                RECEIPTS,
                t.receiptBody(
                    credit,
                    1_000,
                    branch = null,
                    form = "TRANSFERENCIA",
                    extra = """"bankAccountId":"${c.bank}","reference":"TRF-1"""",
                ),
                key(),
            ).andExpect(status().isCreated)
        // A session at another branch does not count; one at the branch does, until it is closed.
        t.opened(t.accountant, branch = c.b2)
        required(t.sale(10_000, by = t.accountant))
        val own = t.opened(t.accountant)
        val counted = t.sold(10_000, by = t.accountant)
        assertEquals(own, c.sale(counted).read("$.cashSession.id"))
        t.close(own, counted = 10_000, by = t.accountant).andExpect(status().isOk)
        required(t.sale(10_000, by = t.accountant))

        // As the owner role: a cash sale with no session, another cashier's, one of another branch, or a closed one is refused.
        val other = t.opened(t.cashier2)
        val atB2 = c.query("SELECT id FROM cash_session WHERE branch_id = ? AND status = 'ABIERTA'", c.b2).single()["id"]

        fun forged(
            session: Any?,
            createdBy: String = "created_by",
        ) = "INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, " +
            "receiver_id_kind, receiver_name, sale_date, due_date, stock_date, " +
            "branch_id, condition, received_in, cash_session_id, debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, total, " +
            "base_total, vat_total, goods_base, services_base, line_count, entry_id, created_by) SELECT '${UUID.randomUUID()}', " +
            "tenant_id, 'VTA-${c.today().year}-9${(10_000..99_999).random()}', customer_id, receiver_nit, " +
            "receiver_id_kind, receiver_name, sale_date, " +
            "due_date, stock_date, branch_id, condition, received_in, ${session?.let { "'$it'" } ?: "NULL"}, debit_account_id, " +
            "vat_exempt, vat_rate_bp, subtotal, discount, total, base_total, vat_total, goods_base, services_base, line_count, " +
            "'${UUID.randomUUID()}', $createdBy FROM sale WHERE id = '$counted'"
        listOf(forged(null), forged(other), forged(atB2), forged(own)).forEach { sql ->
            val message = c.ownerError(sql)
            assertNotNull(message, sql)
            assertTrue(message!!.contains("BR-POS-004"), message)
        }
        // L6 (fix round): a cash sale in Caja debits the CASH role's account, whoever inserts it.
        val again = t.opened(t.accountant)
        val insert = forged(again)
        val select = insert.indexOf(" SELECT ")
        val wrongDebit =
            insert.substring(0, select) +
                insert.substring(select).replace("debit_account_id, vat_exempt", "'${c.account(Codes.BANK)}', vat_exempt")
        val l6 = c.ownerError(wrongDebit)
        assertTrue(l6!!.contains("debits the account the CASH role names"), l6)
        // A credit sale names no session unless its customer is a SOCIO, and no cash tendered (db-reviewer 2026-11-26, W1).
        val creditSale = c.query("SELECT id FROM sale WHERE condition = 'CREDITO' ORDER BY created_at LIMIT 1").single()["id"]
        val onCredit =
            forged(
                other,
                createdBy = "'${c.idOf(t.cashier2)}'",
            ).replace("FROM sale WHERE id = '$counted'", "FROM sale WHERE id = '$creditSale'")
        // T-PRICE stage 5: a credit sale may name a session now, but only a SOCIO's does (`sale_insert_check`, BR-POS-004); this one is
        // an institutional customer's, so the insert is refused.
        assertTrue(c.ownerError(onCredit)!!.contains("a credit sale to a SOCIO names"))
    }

    @Test
    fun `TC-POS-003-06 a card sale`() {
        val c = company()
        val t = till(c)
        val id = t.opened()
        val balance = c.balance()
        val answer = t.sale(30_000, kind = "CARD").andExpect(status().isCreated)
        assertEquals("CARD", answer.read("$.receivedIn.kind"))
        assertEquals(id, answer.read("$.cashSession.id"))
        assertNull(answer.read<Any?>("$.cashTendered"))
        val entry = c.entries(answer.read("$.id")).single { it["document_purpose"] == "MAIN" }
        assertEquals(PosDesk.CARD, c.entryLines(entry["id"]).first()["code"])
        val session = t.session(id)
        assertEquals(30_000, session.read<Number>("$.cardSales").toInt())
        assertEquals(0, session.read<Number>("$.expectedCash").toInt())
        assertEquals(balance, c.balance(), "a cash sale leaves no receivable")
        // As the owner role: a card sale that debits another account than the CARD_RECEIVABLES role's is refused (BR-POS-003).
        val card = answer.read<String>("$.id")
        val message =
            c.ownerError(
                "INSERT INTO sale (id, tenant_id, number, customer_id, receiver_nit, " +
                    "receiver_id_kind, receiver_name, sale_date, due_date, stock_date, " +
                    "branch_id, condition, received_in, cash_session_id, debit_account_id, vat_exempt, vat_rate_bp, subtotal, discount, " +
                    "total, base_total, vat_total, goods_base, services_base, line_count, entry_id, created_by) SELECT " +
                    "'${UUID.randomUUID()}', tenant_id, 'VTA-${c.today().year}-990002', customer_id, receiver_nit, " +
                    "receiver_id_kind, receiver_name, " +
                    "sale_date, due_date, stock_date, branch_id, condition, received_in, cash_session_id, " +
                    "'${c.account(Codes.CASH)}', vat_exempt, vat_rate_bp, subtotal, discount, total, base_total, vat_total, goods_base, " +
                    "services_base, line_count, '${UUID.randomUUID()}', created_by FROM sale WHERE id = '$card'",
            )
        assertTrue(message!!.contains("BR-POS-003"), message)
    }

    @Test
    fun `TC-POS-003-07 the card role is missing`() {
        val c = company()
        val t = till(c)
        t.opened()
        c.role("CARD_RECEIVABLES", null)
        val vta = c.counter("VTA")
        t
            .sale(30_000, kind = "CARD")
            .expectError(422, "SAL_SYSTEM_ACCOUNT_MISSING")
            .andExpect(jsonPath("$.params.role").value("CARD_RECEIVABLES"))
        assertEquals(vta, c.counter("VTA"))
        assertEquals(0L, c.saleCount())
    }

    @Test
    fun `TC-POS-003-08 cash tendered and change`() {
        val c = company()
        val t = till(c)
        t.opened()
        val first = t.sale(8_500, tendered = 10_000).andExpect(status().isCreated)
        assertEquals(10_000, first.read<Number>("$.cashTendered").toInt())
        assertEquals(1_500, first.read<Number>("$.change").toInt())
        assertEquals(
            8_500L,
            c.entryLines(c.entries(first.read("$.id")).single { it["document_purpose"] == "MAIN" }["id"]).first()["debit"],
            "the entry debits the total, not the tendered cash",
        )
        assertEquals(
            10_000L,
            c.query("SELECT cash_tendered FROM sale WHERE id = ?::uuid", first.read<String>("$.id")).single()["cash_tendered"],
        )
        assertEquals(
            0,
            t
                .sale(8_500, tendered = 8_500)
                .andExpect(status().isCreated)
                .read<Number>("$.change")
                .toInt(),
        )
        t
            .sale(8_500, tendered = 8_499)
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("cashTendered"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"))
            .andExpect(jsonPath("$.fieldErrors[0].params.min").value(8_500))
        assertEquals(
            setOf("cashTendered" to "NOT_ALLOWED_VALUE"),
            t.sale(8_500, kind = "CARD", tendered = 10_000).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        assertEquals(
            setOf("cashTendered" to "NOT_ALLOWED_VALUE"),
            t.cashier
                .post(SALES, c.body(listOf(c.line(c.service, 1000, 8_500)), extra = """"cashTendered":10000"""), key())
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
    }

    @Test
    fun `TC-POS-003-09 a cash receipt names its branch`() {
        val c = company()
        val t = till(c)
        val sale = t.creditSale(100_000)
        val inactive = TestDimensions.branch(c.tenant, TestDimensions.region(c.tenant, "02"), "0201", active = false)
        val id = t.opened(t.accountant)
        assertEquals(
            setOf("branchId" to "REQUIRED"),
            t.receipt(sale, 1_000, by = t.accountant, branch = null).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        val answer = t.receipt(sale, 30_000, by = t.accountant).andExpect(status().isCreated)
        assertEquals(id, answer.read("$.cashSession.id"))
        assertEquals("0101", answer.read("$.cashSession.branch.code"))
        assertEquals(30_000, t.session(id).read<Number>("$.cashReceipts").toInt())
        val line1 = c.entryLines(UUID.fromString(answer.read<String>("$.entry.id"))).first()
        assertEquals(Codes.CASH, line1["code"])
        assertNull(line1["branch_id"], "the receipt's entry is unchanged: line 1 the cash account with no dimension (BR-SAL-019)")
        assertEquals(
            setOf("branchId" to "NOT_ALLOWED_VALUE"),
            t.treasurer
                .post(
                    RECEIPTS,
                    t.receiptBody(sale, 1_000, form = "TRANSFERENCIA", extra = """"bankAccountId":"${c.bank}","reference":"TRF-1""""),
                    key(),
                ).expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
        assertEquals(
            setOf("branchId" to "REFERENCE_INACTIVE"),
            t.accountant
                .post(RECEIPTS, t.receiptBody(sale, 1_000, branch = inactive), key())
                .expectError(400, "VALIDATION_FAILED")
                .fieldErrors(),
        )
    }

    @Test
    fun `TC-POS-003-12 the two new system roles`() {
        val c = company()
        val admin = signedIn(c.tenant, "account.read", "account.update", "account.create")
        val list = admin.get("/api/v1/system-accounts").andExpect(status().isOk)
        val roles = list.read<List<String>>("$.items[*].role")
        // Fourteen since 10a (CARD_FEES, UC-TRE-015), fifteen since slice T-SUP (SUPPLIERS_FOREIGN), sixteen since slice 19b stage 2
        // (ASSET_WRITE_OFF, UC-AST-013), seventeen since slice 17-adj (INVENTORY_ADJUSTMENT), nineteen since slice 19c (ASSET_SALE_REVENUE
        // and ASSET_SALE_COST), twenty since slice 17-rest stage 5 (FUEL_IDP), twenty-two since slice 15b stage 4
        // (CASH_SHORTAGE_RECEIVABLE and CASH_OVERAGE), twenty-seven since slice 14h (the five tax roles of BR-TAX-026), twenty-eight since slice 14c-1 (ADVANCES),
        // twenty-nine since slice 14e (CASH_IN_TRANSIT), thirty-one since slice 14f (CUSTOMER_ADVANCES and VAT_WITHHELD_RECEIVED, last).
        // 31 with slice 14f; 47 with slice 20d (the sixteen payroll roles); 48 with slice 16c (DUCA_PAYABLE); 49 with slice 22
        // (YEAR_RESULT); 50 with slice 14d-1 (SUPPLIER_DEBIT_BALANCES); 51 with T-PRL P2 (PAYROLL_ADVANCES, TC-COA-006-06); 54 with T-PRL P3 (PAYROLL_COMMISSIONS, EMPLOYEE_LOANS,
        // ASSOCIATION_FEES_PAYABLE); 55 with T-PRL-RUN RUN-4 (JUDICIAL_WITHHOLDINGS_PAYABLE);
        // 56 with T-REF stage 4 (CUSTOMER_REFUNDS_PAYABLE).
        assertEquals(56, roles.size)
        // The positions moved with every slice that added roles (stale on main since slice 20d): the six keep their relative order.
        val six = listOf("COST_OF_SALES", "CASH_DIFFERENCE", "CARD_RECEIVABLES", "CARD_FEES", "ISR_WITHHELD", "ASSET_WRITE_OFF")
        assertEquals(six, roles.filter { it in six })
        assertEquals(listOf(null), list.read<List<Any?>>("$.items[?(@.role=='CASH_DIFFERENCE')].account"))
        assertEquals(listOf(null), list.read<List<Any?>>("$.items[?(@.role=='CARD_RECEIVABLES')].account"))
        admin
            .put("/api/v1/system-accounts/CASH_DIFFERENCE", """{"accountId":"${c.account(PosDesk.DIFFERENCE)}"}""", "\"0\"")
            .andExpect(status().isOk)
        admin
            .put("/api/v1/system-accounts/CARD_RECEIVABLES", """{"accountId":"${c.account(PosDesk.CARD)}"}""", "\"0\"")
            .andExpect(status().isOk)
        assertEquals(2, auditEvents(c.tenant, "system_account.update").size)
        // BR-TRE-007: a bank account's ledger account cannot be named by a role other than BANK.
        admin
            .put("/api/v1/system-accounts/CASH_DIFFERENCE", """{"accountId":"${c.account(Codes.BANK)}"}""", "\"1\"")
            .expectError(422, "COA_ACCOUNT_HELD")
    }

    @Test
    fun `TC-POS-003-13 idempotent replay, tenant isolation, no permission`() {
        val a = company()
        val b = company()
        val t = till(a)
        val k = key()
        val first = t.open(key = k).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(first, t.open(key = k).andExpect(status().isCreated).read("$.id"))
        t.open(float = 1, key = k).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        t
            .open(key = emptyMap())
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("Idempotency-Key"))
        assertEquals(1, a.sessions().size, "one session and one number")
        assertEquals(1L, a.counter("CAJ"))
        val u = till(b)
        assertEquals(
            setOf("branchId" to "REFERENCE_NOT_FOUND"),
            u.open(branch = a.b1).expectError(400, "VALIDATION_FAILED").fieldErrors(),
        )
        t
            .open(t.auditor)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value(CASH_OPERATE))
        assertEquals(emptyList<String>(), b.sessions())
    }

    @Test
    fun `TC-POS-003-14 the counted document's author holds cash operate`() {
        val c = company()
        val t = till(c)
        val credit = t.creditSale(100_000)
        t.opened(t.cashier)
        // The cashier's profile changed to one without cash.operate, the session still open.
        val without = signedIn(c.tenant, SALE_CREATE, SALE_READ, RECEIPT_CREATE, "receipt.read", "customer.read", "bank.read")
        c.owner(
            "UPDATE app_user SET profile_id = (SELECT profile_id FROM app_user WHERE id = '${c.idOf(without)}'), version = version + 1 " +
                "WHERE id = '${c.idOf(t.cashier)}'",
        )
        val vta = c.counter("VTA")

        fun forbidden(answer: org.springframework.test.web.servlet.ResultActions) =
            answer.expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value(CASH_OPERATE))
        forbidden(t.sale(10_000, by = t.cashier))
        forbidden(t.sale(10_000, by = t.cashier, kind = "CARD"))
        forbidden(t.receipt(credit, 1_000, by = t.cashier))
        assertEquals(vta, c.counter("VTA"), "no number taken")
        assertNull(c.counter("REC"))
        // A cash sale on a bank account and a credit sale are not counted, so not refused for it.
        t.cashier
            .post(
                SALES,
                c.body(
                    listOf(c.line(c.service, 1000, 10_000)),
                    customer = c.credit,
                    condition = "CONTADO",
                    extra = """"receivedIn":{"kind":"BANK_ACCOUNT","bankAccountId":"${c.bank}","reference":"TRF-15B"}""",
                ),
                key(),
            ).andExpect(status().isCreated)
        t.cashier.post(SALES, c.body(listOf(c.line(c.service, 1000, 10_000))), key()).andExpect(status().isCreated)
    }
}
