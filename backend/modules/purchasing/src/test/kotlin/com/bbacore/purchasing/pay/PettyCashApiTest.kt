package com.bbacore.purchasing.pay

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.purchasing.api.BudgetDocumentRef
import com.bbacore.purchasing.api.BudgetDocumentState
import com.bbacore.purchasing.api.BudgetDocumentType
import com.bbacore.purchasing.api.BudgetDocuments
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.long
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * UC-TRE-032..035, UC-PAY-049, UC-PAY-065, UC-PAY-066, UC-PAY-043..046 as revised and UC-PAY-008..010 as revised by slice 14c-3
 * (BR-PAY-048, BR-TRE-019; migrations `tre_petty_cash_fund` and `pay_petty_cash`): a petty-cash fund, the vouchers its custodian
 * records, the payment that restores it and the report that replenishes the vouchers. The fixtures run through the endpoints; the
 * database's own clauses are broken as the owner.
 */
class PettyCashApiTest : AbstractApiTest() {
    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var documents: BudgetDocuments

    private class Desk(
        val d: PaymentDesk,
    ) {
        val c: PayCompany get() = d.c
        val custodian: TestClient by lazy {
            d.person(PETTY_READ, PETTY_OPERATE, REPORT_READ, REPORT_APPROVE, PAY_READ, PAY_APPROVE)
        }
        val otherClerk: TestClient by lazy { d.person(PETTY_READ, PETTY_OPERATE) }
        val configurer: TestClient by lazy { d.person(PETTY_CONFIGURE, PETTY_READ) }
        val preparer: TestClient by lazy { d.person(PAY_READ, PAY_PREPARE) }
        val payer: TestClient by lazy { d.person(PAY_READ, PAY_APPROVE, PAY_VOID) }
        val submitter: TestClient by lazy { d.person(REPORT_READ, REPORT_CREATE) }
        val approver: TestClient by lazy { d.person(REPORT_READ, REPORT_APPROVE, REPORT_VOID) }
        val employee: UUID = UUID.randomUUID()
        private var nextAccount = 0

        init {
            val user = c.idOf(custodian)
            c.owner(
                "INSERT INTO employee (id, tenant_id, code, name, cui, bank_name, bank_account_type, bank_account_number, status, " +
                    "user_id, created_by, updated_by) VALUES ('$employee', '${c.tenant}', 'EMP-2026-000001', 'Custodio de prueba', " +
                    "'1234567890101', 'Banco', 'AHORRO', '12345', 'ACTIVO', '$user', '$user', '$user')",
            )
        }

        fun userOf(client: TestClient): UUID = c.idOf(client)

        /** A fund of [amount] kept by the custodian, on [account]: its id. */
        fun newFund(
            amount: Long = 1_000_000,
            account: String = POOL[nextAccount++],
            custodianUser: UUID = userOf(custodian),
        ): String =
            configurer
                .post(
                    FUNDS,
                    """{"name":"Caja chica ${counter.incrementAndGet()}","accountId":"${c.account(account)}","branchId":"${c.b1}",""" +
                        """"custodianUserId":"$custodianUser","amount":$amount}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")

        fun restoreBody(
            fund: String,
            amount: Long,
        ): String =
            """{"employeeId":"$employee","bankAccountId":"${c.bank}","method":"CHEQUE","reference":"${reference()}",""" +
                """"paymentDate":"${c.today()}","funds":[{"fundId":"$fund","amount":$amount}]}"""

        fun paymentVersion(id: String): Long = payer.get("$EMPLOYEE_PAYMENTS/$id").read<Number>("$.version").toLong()

        /** A fund holding [amount] in its box: a restoring payment another person approved. */
        fun fundedFund(amount: Long = 1_000_000): String {
            val fund = newFund(amount)
            val payment =
                preparer
                    .post(
                        EMPLOYEE_PAYMENTS,
                        restoreBody(fund, amount),
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            payer.post("$EMPLOYEE_PAYMENTS/$payment/approve", null, ifMatch(paymentVersion(payment))).andExpect(status().isOk)
            return fund
        }

        fun balance(fund: String): Long = checkNotNull(configurer.get("$FUNDS/$fund").read<Any>("$.ledgerBalance").long())

        fun voucherBody(
            fund: String,
            amount: Long,
            ref: String = "R-${counter.incrementAndGet()}",
        ): String =
            """{"fundId":"$fund","voucherDate":"${c.today()}","description":"Papelería y útiles","documentKind":"RECIBO",""" +
                """"documentRef":"$ref","accountId":"${c.account(Codes.EXPENSE)}","branchId":"${c.b1}","amount":$amount}"""

        fun voucher(
            fund: String,
            amount: Long,
            by: TestClient = custodian,
        ): ResultActions = by.post(VOUCHERS, voucherBody(fund, amount), key())

        fun recorded(
            fund: String,
            amount: Long,
        ): String = voucher(fund, amount).andExpect(status().isCreated).read("$.id")

        fun reportBody(
            fund: String,
            vararg vouchers: String,
        ): String = """{"fundId":"$fund","reportDate":"${c.today()}","voucherIds":[${vouchers.joinToString(",") { "\"$it\"" }}]}"""

        fun submit(body: String): ResultActions = submitter.post(REPORTS, body, key())

        fun reportVersion(id: String): Long = approver.get("$REPORTS/$id").read<Number>("$.version").toLong()

        fun approve(id: String): ResultActions = approver.post("$REPORTS/$id/approve", null, ifMatch(reportVersion(id)))

        fun voidReport(id: String): ResultActions =
            approver.post("$REPORTS/$id/void", """{"reason":"Recibos mal registrados"}""", ifMatch(reportVersion(id)))

        fun voucherRow(id: String): Map<String, Any?> = c.query("SELECT * FROM petty_cash_voucher WHERE id = ?::uuid", id).single()
    }

    private fun desk(): Desk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        return Desk(PaymentDesk(PayCompany(clock, signer), signer))
    }

    @Test
    fun `TC-TRE-034-01 a fund is created with its account, branch, custodian and amount, and listed`() {
        val a = desk()
        val c = a.c
        val fund = a.newFund(500_000)
        val page = a.configurer.get("$FUNDS/$fund").andExpect(status().isOk)
        assertEquals("ACTIVO", page.read<String>("$.status"))
        assertEquals(0L, page.read<Any>("$.ledgerBalance").long())
        assertEquals(FUND_ACCOUNT, page.read<String>("$.account.code"))
        assertEquals(
            1,
            a.configurer
                .get(FUNDS, "status" to "ACTIVO")
                .read<List<Any>>("$.items")
                .size,
        )
        // E2: an unknown field and a missing one are refused together; E3/E4: the account is one only the fund's documents move.
        a.configurer.post(FUNDS, """{"name":"x","other":1}""", key()).refused(400, "VALIDATION_FAILED")
        val body = { account: String ->
            """{"name":"Otra ${UUID.randomUUID()}","accountId":"${c.account(account)}","branchId":"${c.b1}",""" +
                """"custodianUserId":"${a.userOf(a.custodian)}","amount":100000}"""
        }
        a.configurer.post(FUNDS, body(FUND_ACCOUNT), key()).refused(400, "VALIDATION_FAILED") // the account holds one fund already
        a.configurer.post(FUNDS, body(Codes.BANK), key()).refused(400, "VALIDATION_FAILED") // a bank account's
        a.configurer.post(FUNDS, body(Codes.SUPPLIERS), key()).refused(400, "VALIDATION_FAILED") // not under 111 and a system role's
        // Only a holder of petty_cash.configure creates one.
        a.custodian.post(FUNDS, body("111010101"), key()).andExpect(status().isForbidden)
        assertEquals(
            listOf("petty_cash_fund.create"),
            c.query("SELECT action FROM audit_event WHERE entity_id = ?::uuid", fund).map { it["action"] },
        )
    }

    @Test
    fun `TC-TRE-035-01 a fund changes, and closes only at a ledger balance of 0 with nothing open`() {
        val a = desk()
        val fund = a.newFund(500_000)
        val version = {
            a.configurer
                .get("$FUNDS/$fund")
                .read<Number>("$.version")
                .toLong()
        }
        a.configurer.patch("$FUNDS/$fund", """{"amount":600000}""", etag(version())).andExpect(status().isOk)
        assertEquals(
            600_000L,
            a.configurer
                .get("$FUNDS/$fund")
                .read<Any>("$.amount")
                .long(),
        )
        a.configurer.patch("$FUNDS/$fund", """{"account":"x"}""", etag(version())).refused(400, "VALIDATION_FAILED")
        // E7: not below the vouchers it has open.
        a.recorded(fund, 400_000)
        a.configurer.patch("$FUNDS/$fund", """{"amount":300000}""", etag(version())).refused(422, "TRE_FUND_AMOUNT_BELOW_OPEN")
        // E6: an open voucher keeps it open; E5: so does a balance.
        a.configurer.patch("$FUNDS/$fund", """{"status":"CERRADO"}""", etag(version())).refused(409, "TRE_FUND_HAS_OPEN_DOCUMENTS")
        val funded = a.fundedFund(200_000)
        a.configurer
            .patch(
                "$FUNDS/$funded",
                """{"status":"CERRADO"}""",
                etag(
                    a.configurer
                        .get("$FUNDS/$funded")
                        .read<Number>("$.version")
                        .toLong(),
                ),
            ).refused(409, "TRE_FUND_BALANCE_OPEN")
        // An empty fund closes, and a closed fund is final (E4).
        val empty = a.newFund(100_000)
        a.configurer
            .patch(
                "$FUNDS/$empty",
                """{"status":"CERRADO"}""",
                etag(
                    a.configurer
                        .get("$FUNDS/$empty")
                        .read<Number>("$.version")
                        .toLong(),
                ),
            ).andExpect(status().isOk)
        a.configurer
            .patch(
                "$FUNDS/$empty",
                """{"amount":1}""",
                etag(
                    a.configurer
                        .get("$FUNDS/$empty")
                        .read<Number>("$.version")
                        .toLong(),
                ),
            ).refused(409, "TRE_FUND_STATUS_INVALID")
        a.voucher(empty, 100).refused(409, "PAY_FUND_NOT_ACTIVE")
    }

    @Test
    fun `TC-PAY-065-01 a voucher is recorded by the custodian only, within the fund's amount, and discarded while open`() {
        val a = desk()
        val fund = a.newFund(500_000)
        val id = a.recorded(fund, 300_000)
        assertEquals("ABIERTO", a.voucherRow(id)["status"])
        assertEquals(1, (a.voucherRow(id)["voucher_no"] as Number).toInt())
        // E3: another holder of petty_cash.operate is not the custodian.
        a.voucher(fund, 100, by = a.otherClerk).refused(403, "PAY_FUND_NOT_CUSTODIAN")
        // E7: the open vouchers never exceed the fund's amount.
        a.voucher(fund, 300_000).refused(422, "PAY_FUND_OVER_AMOUNT")
        a.voucher(fund, 200_000).andExpect(status().isCreated)
        // UC-PAY-049: the list, by fund and status, newest first.
        assertEquals(
            2,
            a.custodian
                .get(VOUCHERS, "fundId" to fund, "status" to "ABIERTO")
                .read<List<Any>>("$.items")
                .size,
        )
        a.custodian.get(VOUCHERS, "sort" to "bogus").refused(400, "SORT_FIELD_INVALID")
        // UC-PAY-066: discarded with a reason by the custodian only; once discarded the cap is free again.
        val version =
            a.custodian
                .get("$VOUCHERS/$id")
                .read<Number>("$.version")
                .toLong()
        a.otherClerk.post("$VOUCHERS/$id/discard", """{"reason":"Duplicado"}""", ifMatch(version)).refused(403, "PAY_FUND_NOT_CUSTODIAN")
        a.custodian.post("$VOUCHERS/$id/discard", """{"reason":"Duplicado"}""", ifMatch(version)).andExpect(status().isOk)
        assertEquals("DESCARTADO", a.voucherRow(id)["status"])
        a.custodian
            .post("$VOUCHERS/$id/discard", """{"reason":"Otra vez"}""", ifMatch(version + 1))
            .refused(409, "PAY_VOUCHER_STATUS_INVALID")
        a.voucher(fund, 300_000).andExpect(status().isCreated)
        val actions = a.c.query("SELECT action FROM audit_event WHERE entity_id = ?::uuid ORDER BY occurred_at", id).map { it["action"] }
        assertEquals(listOf("petty_cash_voucher.record", "petty_cash_voucher.discard"), actions)
    }

    @Test
    fun `TC-PAY-060-03 a payment restores a fund to its custodian, posts Dr the fund and Cr the bank, and is voided by another person`() {
        val a = desk()
        val c = a.c
        val fund = a.newFund(400_000)
        // E22: the payee is the fund's custodian; another employee is not.
        val stranger = UUID.randomUUID()
        val grantor = c.idOf(a.preparer)
        c.owner(
            "INSERT INTO employee (id, tenant_id, code, name, cui, bank_name, bank_account_type, bank_account_number, status, " +
                "created_by, updated_by) VALUES ('$stranger', '${c.tenant}', 'EMP-2026-000002', 'Otra persona', '1234567890102', " +
                "'Banco', 'AHORRO', '54321', 'ACTIVO', '$grantor', '$grantor')",
        )
        a.preparer
            .post(EMPLOYEE_PAYMENTS, a.restoreBody(fund, 100_000).replace(a.employee.toString(), stranger.toString()), key())
            .refused(422, "PAY_FUND_PAYEE")
        // E23: no more than the fund lacks.
        a.preparer.post(EMPLOYEE_PAYMENTS, a.restoreBody(fund, 400_001), key()).refused(422, "PAY_FUND_RESTORE_ABOVE")
        val created = a.preparer.post(EMPLOYEE_PAYMENTS, a.restoreBody(fund, 400_000), key()).andExpect(status().isCreated)
        val id = created.read<String>("$.id")
        assertEquals(400_000L, created.read<Any>("$.bankAmount").long())
        assertEquals(1, created.read<List<Any>>("$.funds").size)
        val approved = a.payer.post("$EMPLOYEE_PAYMENTS/$id/approve", null, ifMatch(a.paymentVersion(id))).andExpect(status().isOk)
        assertEquals("CONTABILIZADO", approved.read<String>("$.status"))
        assertEquals(400_000L, a.balance(fund))
        val entry = c.query("SELECT id FROM journal_entry WHERE document_id = ?::uuid AND origin = 'PURCHASING'", id).single()["id"]
        val lines = c.entryLines(entry)
        assertEquals(listOf(FUND_ACCOUNT), lines.filter { (it["debit"] as Number).toLong() > 0 }.map { it["code"] })
        assertEquals(listOf(Codes.BANK), lines.filter { (it["credit"] as Number).toLong() > 0 }.map { it["code"] })
        // A full fund takes no more; and a pending restoring payment keeps the fund from closing (checked in TC-PAY-065-02).
        a.preparer.post(EMPLOYEE_PAYMENTS, a.restoreBody(fund, 1), key()).refused(422, "PAY_FUND_RESTORE_ABOVE")
        // BR-APR-007: not by its preparer; the void takes the box's money back.
        val voided = a.payer.post("$EMPLOYEE_PAYMENTS/$id/void", """{"reason":"Cheque mal emitido"}""", ifMatch(a.paymentVersion(id)))
        voided.andExpect(status().isOk)
        assertEquals(0L, a.balance(fund))
        // A voided restoring payment leaves the box as it was, so a spent box cannot be emptied below 0 by a void (E12).
        val funded = a.fundedFund(300_000)
        val voucher = a.recorded(funded, 300_000)
        val report = a.submit(a.reportBody(funded, voucher)).andExpect(status().isCreated).read<String>("$.id")
        a.approve(report).andExpect(status().isOk)
        assertEquals(0L, a.balance(funded))
        val payment =
            c
                .query(
                    "SELECT p.id FROM supplier_payment p JOIN supplier_payment_line l ON l.payment_id = p.id WHERE l.fund_id = ?::uuid",
                    funded,
                ).single()["id"]
        a.payer
            .post("$EMPLOYEE_PAYMENTS/$payment/void", """{"reason":"Cheque mal emitido"}""", ifMatch(a.paymentVersion(payment.toString())))
            .refused(422, "PAY_FUND_BALANCE_BELOW")
    }

    @Test
    fun `TC-PAY-043-05 a petty-cash report replenishes vouchers, posts Dr each account and Cr the fund, and is voided by another person`() {
        val a = desk()
        val c = a.c
        val fund = a.fundedFund(1_000_000)
        val v1 = a.recorded(fund, 300_000)
        val v2 = a.recorded(fund, 200_000)
        val open = a.recorded(fund, 100_000)
        // E11: a voucher that is not open is refused; E9: nor more than the box holds.
        val created = a.submit(a.reportBody(fund, v1, v2)).andExpect(status().isCreated)
        val id = created.read<String>("$.id")
        assertEquals("CAJA_CHICA", created.read<String>("$.kind"))
        assertNull(created.read<Any?>("$.advance"))
        assertEquals(500_000L, created.read<Any>("$.total").long())
        assertEquals(2, created.read<List<Any>>("$.lines").size)
        assertEquals("EN_REPOSICION", a.voucherRow(v1)["status"])
        a.submit(a.reportBody(fund, v1)).refused(422, "PAY_VOUCHER_NOT_OPEN")
        // UC-PAY-044: another person approves; the vouchers are replenished and the fund's balance drops.
        val approved = a.approve(id).andExpect(status().isOk)
        assertEquals("CONTABILIZADO", approved.read<String>("$.status"))
        assertEquals("REPUESTO", a.voucherRow(v1)["status"])
        assertEquals("REPUESTO", a.voucherRow(v2)["status"])
        assertEquals("ABIERTO", a.voucherRow(open)["status"])
        assertEquals(500_000L, a.balance(fund))
        val entry = c.query("SELECT id FROM journal_entry WHERE document_id = ?::uuid AND origin = 'PURCHASING'", id).single()["id"]
        val lines = c.entryLines(entry)
        assertEquals(500_000L, lines.sumOf { (it["debit"] as Number).toLong() })
        assertEquals(listOf(FUND_ACCOUNT), lines.filter { (it["credit"] as Number).toLong() > 0 }.map { it["code"] })
        // UC-PAY-046: voided by another person; the vouchers are open again and the fund holds what it did.
        a.voidReport(id).andExpect(status().isOk)
        assertEquals("ABIERTO", a.voucherRow(v1)["status"])
        assertNull(a.voucherRow(v1)["report_id"])
        assertEquals(1_000_000L, a.balance(fund))
        // UC-PAY-045: a rejected report gives its vouchers back too.
        val second = a.submit(a.reportBody(fund, v1)).andExpect(status().isCreated).read<String>("$.id")
        a.approver
            .post("$REPORTS/$second/reject", """{"reason":"Falta el comprobante"}""", ifMatch(a.reportVersion(second)))
            .andExpect(status().isOk)
        assertEquals("ABIERTO", a.voucherRow(v1)["status"])
        // The filter by fund, and the audit events.
        assertTrue(
            a.approver
                .get(REPORTS, "fundId" to fund)
                .read<List<Any>>("$.items")
                .size >= 2,
        )
        val actions = c.query("SELECT action FROM audit_event WHERE entity_id = ?::uuid", id).map { it["action"] }
        assertTrue(actions.containsAll(listOf("expense_report.submit", "expense_report.approve", "expense_report.void")), "$actions")
    }

    @Test
    fun `BR-REP-033 a voucher is posted through the report that copies it`() {
        val a = desk()
        val c = a.c
        val fund = a.fundedFund(1_000_000)
        val voucher = a.recorded(fund, 300_000)
        val open = a.recorded(fund, 100_000)

        fun state(
            type: BudgetDocumentType,
            id: String,
        ): BudgetDocumentState? {
            val ref = BudgetDocumentRef(type, UUID.fromString(id))
            return tenantTransaction.execute(c.tenant) { documents.states(listOf(ref)) }[ref]?.state
        }
        assertEquals(BudgetDocumentState.NOT_POSTED, state(BudgetDocumentType.PETTY_CASH_VOUCHER, voucher))
        val report = a.submit(a.reportBody(fund, voucher)).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(BudgetDocumentState.NOT_POSTED, state(BudgetDocumentType.PETTY_CASH_VOUCHER, voucher), "in its replenishment")
        assertEquals(BudgetDocumentState.NOT_POSTED, state(BudgetDocumentType.EXPENSE_REPORT, report), "waiting for its approval")
        a.approve(report).andExpect(status().isOk)
        assertEquals(BudgetDocumentState.POSTED, state(BudgetDocumentType.PETTY_CASH_VOUCHER, voucher))
        assertEquals(BudgetDocumentState.POSTED, state(BudgetDocumentType.EXPENSE_REPORT, report))
        assertEquals(BudgetDocumentState.NOT_POSTED, state(BudgetDocumentType.PETTY_CASH_VOUCHER, open), "never replenished")
        val number =
            tenantTransaction
                .execute(c.tenant) {
                    documents.states(listOf(BudgetDocumentRef(BudgetDocumentType.PETTY_CASH_VOUCHER, UUID.fromString(voucher))))
                }.values
                .single()
                .number
        assertEquals(a.voucherRow(voucher)["voucher_no"].toString(), number)
        // The report voided: the voucher is open again, so it settles nothing; the report itself is VOIDED.
        a.voidReport(report).andExpect(status().isOk)
        assertEquals(BudgetDocumentState.NOT_POSTED, state(BudgetDocumentType.PETTY_CASH_VOUCHER, voucher))
        assertEquals(BudgetDocumentState.VOIDED, state(BudgetDocumentType.EXPENSE_REPORT, report))
        assertNull(state(BudgetDocumentType.PETTY_CASH_VOUCHER, UUID.randomUUID().toString()))
    }

    @Test
    fun `TC-PAY-046-04 a petty-cash report is not voided when the box would then exceed its amount`() {
        val a = desk()
        val fund = a.fundedFund(500_000)
        val voucher = a.recorded(fund, 200_000)
        val report = a.submit(a.reportBody(fund, voucher)).andExpect(status().isCreated).read<String>("$.id")
        a.approve(report).andExpect(status().isOk)
        assertEquals(300_000L, a.balance(fund))
        val payment =
            a.preparer
                .post(
                    EMPLOYEE_PAYMENTS,
                    a.restoreBody(fund, 200_000),
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        a.payer.post("$EMPLOYEE_PAYMENTS/$payment/approve", null, ifMatch(a.paymentVersion(payment))).andExpect(status().isOk)
        assertEquals(500_000L, a.balance(fund))
        a.voidReport(report).refused(422, "PAY_FUND_RESTORE_ABOVE")
        assertEquals("REPUESTO", a.voucherRow(voucher)["status"])
    }

    @Test
    fun `TC-PAY-044-03 the custodian never approves the report that replenishes the fund`() {
        val a = desk()
        val fund = a.fundedFund(500_000)
        val voucher = a.recorded(fund, 100_000)
        val report = a.submit(a.reportBody(fund, voucher)).andExpect(status().isCreated).read<String>("$.id")
        a.custodian
            .post("$REPORTS/$report/approve", null, ifMatch(a.reportVersion(report)))
            .refused(422, "PAY_FUND_CUSTODIAN_APPROVAL")
        assertEquals("EN_REPOSICION", a.voucherRow(voucher)["status"])
        a.approve(report).andExpect(status().isOk)
    }

    @Test
    fun `TC-PAY-062-02 the custodian never approves the payment that restores the fund`() {
        val a = desk()
        val fund = a.newFund(500_000)
        val payment =
            a.preparer
                .post(
                    EMPLOYEE_PAYMENTS,
                    a.restoreBody(fund, 500_000),
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        a.custodian
            .post("$EMPLOYEE_PAYMENTS/$payment/approve", null, ifMatch(a.paymentVersion(payment)))
            .refused(422, "PAY_FUND_CUSTODIAN_APPROVAL")
        a.payer.post("$EMPLOYEE_PAYMENTS/$payment/approve", null, ifMatch(a.paymentVersion(payment))).andExpect(status().isOk)
    }

    @Test
    fun `TC-PAY-046-05 a petty-cash report of a closed fund is not voided`() {
        val a = desk()
        val fund = a.fundedFund(100_000)
        val voucher = a.recorded(fund, 100_000)
        val report = a.submit(a.reportBody(fund, voucher)).andExpect(status().isCreated).read<String>("$.id")
        a.approve(report).andExpect(status().isOk)
        assertEquals(0L, a.balance(fund))
        a.configurer
            .patch(
                "$FUNDS/$fund",
                """{"status":"CERRADO"}""",
                etag(
                    a.configurer
                        .get("$FUNDS/$fund")
                        .read<Number>("$.version")
                        .toLong(),
                ),
            ).andExpect(status().isOk)
        a.voidReport(report).refused(409, "PAY_FUND_NOT_ACTIVE")
        // The database says so too: a forged void of the report reads its closed fund.
        val message =
            a.c.ownerError(
                "UPDATE expense_report SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${a.c.idOf(
                    a.approver,
                )}', " +
                    "updated_at = now(), updated_by = '${a.c.idOf(a.approver)}', version = version + 1 WHERE id = '$report'",
            )
        assertNotNull(message)
        assertTrue(message!!.contains("of a closed fund is not voided") || message.contains("reversal"), message)
    }

    @Test
    fun `TC-PAY-065-03 the database refuses a report approved by its custodian`() {
        val a = desk()
        val c = a.c
        val fund = a.fundedFund(500_000)
        val voucher = a.recorded(fund, 100_000)
        val report = a.submit(a.reportBody(fund, voucher)).andExpect(status().isCreated).read<String>("$.id")
        val round = c.query("SELECT current_round_id FROM expense_report WHERE id = ?::uuid", report).single()["current_round_id"]
        val custodian = c.idOf(a.custodian)
        val message =
            c.ownerError(
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('${c.tenant}', '$round', 'APPROVE', '$custodian', now())",
                "UPDATE expense_report SET status = 'CONTABILIZADO', updated_at = now(), updated_by = '$custodian', " +
                    "version = version + 1 " +
                    "WHERE id = '$report'",
            )
        assertNotNull(message)
        assertTrue(message!!.contains("not approved by its fund's custodian"), message)
    }

    @Test
    fun `TC-PAY-043-06 a report above the box's balance is refused and a closed fund takes none`() {
        val a = desk()
        val fund = a.newFund(500_000) // never restored: its ledger balance is 0
        val voucher = a.recorded(fund, 100_000)
        a.submit(a.reportBody(fund, voucher)).refused(422, "PAY_FUND_BALANCE_BELOW")
        assertNotNull(a.voucherRow(voucher))
        a
            .submit(
                """{"fundId":"${UUID.randomUUID()}","reportDate":"${a.c.today()}","voucherIds":["$voucher"]}""",
            ).refused(400, "VALIDATION_FAILED")
        a
            .submit("""{"fundId":"$fund","advanceId":"${UUID.randomUUID()}","reportDate":"${a.c.today()}","voucherIds":["$voucher"]}""")
            .refused(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-TRE-032-01 the funds are listed by status, with an invalid sort refused`() {
        val a = desk()
        a.newFund(500_000)
        assertEquals(
            1,
            a.configurer
                .get(FUNDS, "status" to "ACTIVO")
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(
            0,
            a.configurer
                .get(FUNDS, "status" to "CERRADO")
                .read<List<Any>>("$.items")
                .size,
        )
        a.configurer.get(FUNDS, "sort" to "bogus").refused(400, "SORT_FIELD_INVALID")
        a.custodian.get(FUNDS).andExpect(status().isOk)
        a.preparer.get(FUNDS).andExpect(status().isForbidden)
    }

    @Test
    fun `TC-TRE-033-01 a fund's page carries its balance and its version`() {
        val a = desk()
        val fund = a.newFund(500_000)
        val page = a.configurer.get("$FUNDS/$fund").andExpect(status().isOk)
        assertEquals("ACTIVO", page.read<String>("$.status"))
        assertEquals(0L, page.read<Any>("$.ledgerBalance").long())
        a.configurer.get("$FUNDS/${UUID.randomUUID()}").refused(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PAY-049-01 the vouchers are listed by fund and status, with an invalid sort refused`() {
        val a = desk()
        val fund = a.newFund(500_000)
        a.recorded(fund, 100_000)
        a.recorded(fund, 200_000)
        assertEquals(
            2,
            a.custodian
                .get(VOUCHERS, "fundId" to fund, "status" to "ABIERTO")
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(
            0,
            a.custodian
                .get(VOUCHERS, "fundId" to fund, "status" to "REPUESTO")
                .read<List<Any>>("$.items")
                .size,
        )
        a.custodian.get(VOUCHERS, "sort" to "bogus").refused(400, "SORT_FIELD_INVALID")
        a.preparer.get(VOUCHERS).andExpect(status().isForbidden)
    }

    @Test
    fun `TC-PAY-066-01 an open voucher is discarded by its custodian only, once`() {
        val a = desk()
        val fund = a.newFund(500_000)
        val id = a.recorded(fund, 300_000)
        val version =
            a.custodian
                .get("$VOUCHERS/$id")
                .read<Number>("$.version")
                .toLong()
        a.otherClerk.post("$VOUCHERS/$id/discard", """{"reason":"Duplicado"}""", ifMatch(version)).refused(403, "PAY_FUND_NOT_CUSTODIAN")
        a.custodian.post("$VOUCHERS/$id/discard", """{"reason":"Duplicado"}""", ifMatch(version)).andExpect(status().isOk)
        a.custodian
            .post("$VOUCHERS/$id/discard", """{"reason":"Otra vez"}""", ifMatch(version + 1))
            .refused(409, "PAY_VOUCHER_STATUS_INVALID")
    }

    @Test
    fun `TC-PAY-067-01 a voucher's page carries its state and its number`() {
        val a = desk()
        val fund = a.newFund(500_000)
        val id = a.recorded(fund, 100_000)
        val page = a.custodian.get("$VOUCHERS/$id").andExpect(status().isOk)
        assertEquals("ABIERTO", page.read<String>("$.status"))
        assertEquals(1, page.read<Number>("$.voucherNo").toInt())
        a.custodian.get("$VOUCHERS/${UUID.randomUUID()}").refused(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PAY-065-02 the database keeps a fund, its vouchers, its report and its payment together`() {
        val a = desk()
        val c = a.c
        val fund = a.fundedFund(500_000)
        val other = c.idOf(a.otherClerk)

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.lastOrNull()}")
            assertTrue(message!!.contains(expect), "'$expect' in: $message")
        }

        fun voucherInsert(
            by: UUID,
            amount: Long,
            no: Int,
        ) = "INSERT INTO petty_cash_voucher (id, tenant_id, fund_id, voucher_no, voucher_date, description, document_kind, document_ref, " +
            "account_id, branch_id, amount, created_by, updated_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$fund', $no, " +
            "'${c.today()}', 'Papelería', 'RECIBO', 'X-$no', '${c.account(Codes.EXPENSE)}', '${c.b1}', $amount, '$by', '$by')"
        // The fund: its account, branch and creation never change; it closes only at a balance of 0.
        refused(
            "UPDATE petty_cash_fund SET account_id = '${c.account("111010101")}', version = version + 1 WHERE id = '$fund'",
            expect = "never change",
        )
        refused("UPDATE petty_cash_fund SET status = 'CERRADO', version = version + 1 WHERE id = '$fund'", expect = "ledger balance of 0")
        // A system role, a bank account and a movement's other side cannot take a fund's account (BR-TRE-005, BR-TRE-019).
        refused(
            "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${c.tenant}', 'CASH_OVERAGE', '${c.account(FUND_ACCOUNT)}')",
            expect = "a petty-cash fund holds the account",
        )
        refused(
            "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, active) " +
                "VALUES ('${UUID.randomUUID()}', '${c.tenant}', 'Banco falso', 'Banco', 'MONETARIA', '999', '${c.account(
                    FUND_ACCOUNT,
                )}', true)",
            expect = "its ledger account is a petty-cash fund's",
        )
        // The voucher: recorded by the fund's custodian only, ABIERTO, and the open ones within the fund's amount at commit.
        refused(voucherInsert(other, 100, 1), expect = "recorded by the custodian of an active fund")
        val custodian = c.idOf(a.custodian)
        refused(voucherInsert(custodian, 500_001, 1), expect = "total at most its amount")
        val id = a.recorded(fund, 100_000)
        refused("UPDATE petty_cash_voucher SET amount = 1, version = version + 1 WHERE id = '$id'", expect = "only its state")
        refused(
            "UPDATE petty_cash_voucher SET status = 'REPUESTO', report_id = '${UUID.randomUUID()}', version = version + 1 WHERE id = '$id'",
            expect = "is not a change of BR-PAY-048",
        )
        refused(
            "UPDATE petty_cash_voucher SET status = 'DESCARTADO', discard_reason = 'x', discarded_at = now(), discarded_by = '$other', " +
                "updated_at = now(), updated_by = '$other', version = version + 1 WHERE id = '$id'",
            expect = "discarded by the fund's custodian",
        )
        // The fund keeps its open vouchers: it does not close with one open, nor take an amount below them.
        refused(
            "UPDATE petty_cash_fund SET amount = 50000, version = version + 1 WHERE id = '$fund'",
            expect = "not lowered below its open vouchers",
        )
        // The report: the vouchers a live report holds are exactly its lines, each in its state.
        val report = a.submit(a.reportBody(fund, id)).andExpect(status().isCreated).read<String>("$.id")
        refused(
            "UPDATE petty_cash_voucher SET status = 'ABIERTO', report_id = NULL, version = version + 1 WHERE id = '$id'",
            expect = "is named by no live report",
        )
        refused("UPDATE petty_cash_fund SET status = 'CERRADO', version = version + 1 WHERE id = '$fund'", expect = "ledger balance of 0")
        assertNotNull(report)
        // The payment: a restoring line is the fund's custodian's; a fund cannot close under a pending restoration.
        val restoring = a.newFund(100_000)
        val payment =
            a.preparer
                .post(
                    EMPLOYEE_PAYMENTS,
                    a.restoreBody(restoring, 100_000),
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        refused("UPDATE petty_cash_fund SET status = 'CERRADO', version = version + 1 WHERE id = '$restoring'", expect = "is not closed")
        refused(
            "UPDATE supplier_payment_line SET amount = 1 WHERE fund_id = '$restoring'",
            expect = "written once with its payment",
        )
        // The custodian is not replaced while the restoration waits (TRE_FUND_CUSTODIAN_LOCKED, kept by the database too): the payee
        // stays the custodian's, and another person approves it.
        refused(
            "UPDATE petty_cash_fund SET custodian_user_id = '$other', version = version + 1 WHERE id = '$restoring'",
            expect = "its custodian does not change while it has an open voucher",
        )
        a.payer.post("$EMPLOYEE_PAYMENTS/$payment/approve", null, ifMatch(a.paymentVersion(payment))).andExpect(status().isOk)
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-TRE-035-03 the custodian changes only while the fund has nothing open or waiting`() {
        val a = desk()
        val c = a.c
        val other = c.idOf(a.otherClerk)
        val mine = c.idOf(a.custodian)

        fun version(fund: String) =
            a.configurer
                .get("$FUNDS/$fund")
                .read<Number>("$.version")
                .toLong()

        fun swap(
            fund: String,
            to: UUID,
        ) = a.configurer.patch("$FUNDS/$fund", """{"custodianUserId":"$to"}""", etag(version(fund)))

        fun custodianOf(fund: String): Any? =
            c.query("SELECT custodian_user_id FROM petty_cash_fund WHERE id = ?::uuid", fund).single()["custodian_user_id"]

        fun updates(fund: String): Long? =
            c
                .query("SELECT count(*) AS n FROM audit_event WHERE entity_id = ?::uuid AND action = 'petty_cash_fund.update'", fund)
                .single()["n"]
                .long()
        // With nothing open the custodian changes, and changes back.
        val fund = a.fundedFund(500_000)
        swap(fund, other).andExpect(status().isOk)
        swap(fund, mine).andExpect(status().isOk)
        assertEquals(2L, updates(fund))
        // An open voucher keeps it: refused, unchanged, no audit event.
        val voucher = a.recorded(fund, 100_000)
        swap(fund, other).refused(409, "TRE_FUND_CUSTODIAN_LOCKED")
        assertEquals(mine, custodianOf(fund))
        assertEquals(2L, updates(fund))
        // A report waiting for approval keeps it (its voucher is EN_REPOSICION, still open).
        val report = a.submit(a.reportBody(fund, voucher)).andExpect(status().isCreated).read<String>("$.id")
        swap(fund, other).refused(409, "TRE_FUND_CUSTODIAN_LOCKED")
        // Approved, the voucher is replaced and nothing is open: the custodian changes again.
        a.approve(report).andExpect(status().isOk)
        swap(fund, other).andExpect(status().isOk)
        assertEquals(other, custodianOf(fund))
        // A restoring payment waiting for approval keeps it; this fund has no voucher, so the payment alone holds it.
        val restoring = a.newFund(300_000)
        val payment =
            a.preparer
                .post(EMPLOYEE_PAYMENTS, a.restoreBody(restoring, 300_000), key())
                .andExpect(status().isCreated)
                .read<String>("$.id")
        swap(restoring, other).refused(409, "TRE_FUND_CUSTODIAN_LOCKED")
        assertEquals(mine, custodianOf(restoring))
        a.payer.post("$EMPLOYEE_PAYMENTS/$payment/approve", null, ifMatch(a.paymentVersion(payment))).andExpect(status().isOk)
        swap(restoring, other).andExpect(status().isOk)
        // The same custodian sent again changes nothing and is never refused.
        swap(restoring, other).andExpect(status().isOk)
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-TRE-035-04 the database keeps the custodian around an approval`() {
        val a = desk()
        val c = a.c
        val other = c.idOf(a.otherClerk)
        val mine = c.idOf(a.custodian)
        val approver = c.idOf(a.approver)

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.lastOrNull()}")
            assertTrue(message!!.contains(expect), "'$expect' in: $message")
        }

        fun swap(fund: String) = "UPDATE petty_cash_fund SET custodian_user_id = '$other', version = version + 1 WHERE id = '$fund'"
        val guard = "its custodian does not change while it has an open voucher, a pending restoration or a pending report"
        // The guard's clause, for each holder: an open voucher, a pending report (its voucher is EN_REPOSICION) and, alone, a pending
        // restoring payment.
        val fund = a.fundedFund(500_000)
        val voucher = a.recorded(fund, 100_000)
        refused(swap(fund), expect = guard)
        val report = a.submit(a.reportBody(fund, voucher)).andExpect(status().isCreated).read<String>("$.id")
        refused(swap(fund), expect = guard)
        val restoring = a.newFund(200_000)
        val payment =
            a.preparer
                .post(EMPLOYEE_PAYMENTS, a.restoreBody(restoring, 200_000), key())
                .andExpect(status().isCreated)
                .read<String>("$.id")
        refused(swap(restoring), expect = guard)
        // The attack in one transaction: the custodian swapped and the old custodian approving. The guard refuses the swap first.
        val round = c.query("SELECT current_round_id FROM supplier_payment WHERE id = ?::uuid", payment).single()["current_round_id"]
        val approve =
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                "VALUES ('${c.tenant}', '$round', 'APPROVE', '$mine', now())"
        refused(
            swap(restoring),
            approve,
            "UPDATE supplier_payment SET status = 'CONTABILIZADO', updated_at = now(), updated_by = '$mine', version = version + 1 " +
                "WHERE id = '$payment'",
            expect = guard,
        )
        // The payment's own clause, apart from the guard: a posted restoration of `fund`, approved by the payer, whose fund and employee
        // now name the payer as custodian.
        val posted = c.query("SELECT payment_id FROM supplier_payment_line WHERE fund_id = ?::uuid", fund).single()["payment_id"]
        val payer = c.idOf(a.payer)
        refused(
            "ALTER TABLE petty_cash_fund DISABLE TRIGGER USER",
            "ALTER TABLE employee DISABLE TRIGGER USER",
            "UPDATE petty_cash_fund SET custodian_user_id = '$payer' WHERE id = '$fund'",
            "UPDATE employee SET user_id = '$payer' WHERE id = '${a.employee}'",
            "SELECT public.petty_cash_fund_payment_agrees('${c.tenant}', '$posted', '$fund')",
            expect = "a restoring payment is not approved by the fund's custodian",
        )
        // The report's agreement reads the custodian again under the fund's lock: a posted report whose approver the fund now names.
        a.approve(report).andExpect(status().isOk)
        refused(
            "ALTER TABLE petty_cash_fund DISABLE TRIGGER USER",
            "UPDATE petty_cash_fund SET custodian_user_id = '$approver' WHERE id = '$fund'",
            "SELECT public.expense_report_agrees('${c.tenant}', '$report')",
            expect = "was not approved by its fund's custodian, read again under the fund's lock",
        )
        assertEquals(mine, c.query("SELECT custodian_user_id FROM petty_cash_fund WHERE id = ?::uuid", fund).single()["custodian_user_id"])
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    private fun etag(version: Any) = "\"$version\""

    private companion object {
        const val FUNDS = "/api/v1/petty-cash-funds"
        const val VOUCHERS = "/api/v1/petty-cash-vouchers"
        const val REPORTS = "/api/v1/expense-reports"
        const val EMPLOYEE_PAYMENTS = "/api/v1/employee-payments"
        const val PETTY_READ = "petty_cash.read"
        const val PETTY_OPERATE = "petty_cash.operate"
        const val PETTY_CONFIGURE = "petty_cash.configure"
        const val REPORT_READ = "advance.read"
        const val REPORT_CREATE = "expense_report.create"
        const val REPORT_APPROVE = "expense_report.approve"
        const val REPORT_VOID = "expense_report.void"
        val POOL = listOf("111010201", "111010203", "111010204", "111010205", "111010206")
        val FUND_ACCOUNT = POOL.first()
        val counter = AtomicInteger()
    }
}
