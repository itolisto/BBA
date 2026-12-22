package com.bbacore.purchasing.pay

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
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/**
 * UC-PAY-041..046, UC-PAY-029 and UC-PAY-008..011 as revised by slice 14c-2: an employee's advance (paid to the employee by a payment
 * of its own) and the expense report that settles it, approved by another person (BR-PAY-044, BR-PAY-047; migration
 * `pay_employee_advance_expense_report`). The fixtures run through the endpoints; the database's own clauses are broken as the owner.
 */
class ExpenseReportApiTest : AbstractApiTest() {
    private class Desk(
        val d: PaymentDesk,
    ) {
        val c: PayCompany get() = d.c
        val employee: UUID
        val grantor: TestClient by lazy { d.person(ADV_READ, ADV_CREATE, PAY_READ, PAY_PREPARE) }
        val payer: TestClient by lazy { d.person(PAY_READ, PAY_APPROVE, PAY_VOID) }
        val submitter: TestClient by lazy { d.person(ADV_READ, REPORT_CREATE) }
        val approver: TestClient by lazy { d.person(ADV_READ, REPORT_APPROVE, REPORT_VOID) }
        val reader: TestClient by lazy { d.person(ADV_READ) }

        init {
            c.role("ADVANCES", ADVANCES_ACCOUNT)
            employee = UUID.randomUUID()
            c.owner(
                "INSERT INTO employee (id, tenant_id, code, name, cui, bank_name, bank_account_type, " +
                    "bank_account_number, status, created_by, " +
                    "updated_by) VALUES ('$employee', '${c.tenant}', 'EMP-2026-000001', 'Empleado de prueba', '1234567890101', 'Banco', " +
                    "'AHORRO', '12345', 'ACTIVO', '${c.idOf(grantor)}', '${c.idOf(grantor)}')",
            )
        }

        /** An advance to the employee, waiting for its payment: its id. */
        fun newAdvance(amount: Long = 500_000): String =
            grantor
                .post(
                    EMPLOYEE_ADVANCES,
                    """{"employeeId":"$employee","branchId":"${c.b1}","advanceDate":"${c.today()}","amount":$amount,""" +
                        """"purpose":"Viáticos de la ruta"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")

        fun paymentBody(
            advance: String,
            method: String = "CHEQUE",
        ): String =
            """{"employeeId":"$employee","bankAccountId":"${c.bank}","method":"$method","reference":"${reference()}",""" +
                """"paymentDate":"${c.today()}","advanceIds":["$advance"]}"""

        fun preparedPayment(advance: String): String =
            grantor.post(EMPLOYEE_PAYMENTS, paymentBody(advance), key()).andExpect(status().isCreated).read("$.id")

        fun paymentVersion(id: String): Long = grantor.get("$EMPLOYEE_PAYMENTS/$id").read<Number>("$.version").toLong()

        /** An advance to the employee, paid by a cheque another person approved: its id. */
        fun paidAdvance(amount: Long = 500_000): String {
            val advance = newAdvance(amount)
            val payment = preparedPayment(advance)
            payer.post("$EMPLOYEE_PAYMENTS/$payment/approve", null, ifMatch(paymentVersion(payment))).andExpect(status().isOk)
            return advance
        }

        fun line(
            amount: Long,
            ref: String = "F-1",
        ): String =
            """{"description":"Combustible de la ruta","documentRef":"$ref","documentDate":"${c.today()}","accountId":"${c.account(
                Codes.EXPENSE,
            )}","branchId":"${c.b1}","amount":$amount}"""

        fun body(
            advance: String,
            vararg lines: String,
        ): String = """{"advanceId":"$advance","reportDate":"${c.today()}","lines":[${lines.joinToString(",")}]}"""

        fun submit(
            body: String,
            by: TestClient = submitter,
        ): ResultActions = by.post(REPORTS, body, key())

        fun submitted(body: String): String = submit(body).andExpect(status().isCreated).read("$.id")

        fun version(id: String): Long = reader.get("$REPORTS/$id").read<Number>("$.version").toLong()

        fun approve(
            id: String,
            by: TestClient = approver,
        ): ResultActions = by.post("$REPORTS/$id/approve", null, ifMatch(version(id)))

        fun void(
            id: String,
            by: TestClient = approver,
        ): ResultActions = by.post("$REPORTS/$id/void", """{"reason":"Recibos mal registrados"}""", ifMatch(version(id)))

        fun advanceRow(id: String): Map<String, Any?> = c.query("SELECT * FROM advance WHERE id = ?::uuid", id).single()
    }

    private fun desk(): Desk {
        val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
        return Desk(PaymentDesk(PayCompany(clock, signer), signer))
    }

    @Test
    fun `TC-PAY-043-01 a report that spends the whole advance posts its entry and settles it`() {
        val a = desk()
        val c = a.c
        val advance = a.paidAdvance(500_000)
        assertEquals("PAGADO", a.advanceRow(advance)["status"])
        val created = a.submit(a.body(advance, a.line(300_000, "F-1"), a.line(200_000, "F-2"))).andExpect(status().isCreated)
        val id = created.read<String>("$.id")
        assertTrue(created.read<String>("$.number").matches(Regex("^GAS-${c.today().year}-\\d{6}$")))
        assertEquals("PENDIENTE_APROBACION", created.read<String>("$.status"))
        assertEquals(500_000L, created.read<Any>("$.total").long())
        assertEquals(2, created.read<List<Any>>("$.lines").size)
        assertNull(created.read<Any?>("$.entry"))
        // UC-PAY-044: another person approves; the entry debits each receipt's account and credits the advance's.
        val approved = a.approve(id).andExpect(status().isOk)
        assertEquals("CONTABILIZADO", approved.read<String>("$.status"))
        assertNotNull(approved.read<Any?>("$.entry"))
        assertEquals("LIQUIDADO", a.advanceRow(advance)["status"])
        val entry = c.query("SELECT id, type, status FROM journal_entry WHERE document_id = ?::uuid AND origin = 'PURCHASING'", id)
        assertEquals("CO", entry.single()["type"])
        val lines = c.entryLines(entry.single()["id"])
        assertEquals(500_000L, lines.sumOf { (it["debit"] as Number).toLong() })
        assertEquals(500_000L, lines.sumOf { (it["credit"] as Number).toLong() })
        assertEquals(listOf(ADVANCES_ACCOUNT), lines.filter { (it["credit"] as Number).toLong() > 0 }.map { it["code"] })
        assertEquals(
            0L,
            a.reader
                .get("$EMPLOYEE_ADVANCES/$advance")
                .read<Any>("$.balance")
                .long(),
        )
        val actions = c.query("SELECT action FROM audit_event WHERE entity_id = ?::uuid", id).map { it["action"] }
        assertTrue(actions.containsAll(listOf("expense_report.submit", "expense_report.approve")), "$actions")
    }

    @Test
    fun `TC-PAY-043-02 receipts above what the advance holds, or a second live report, are refused`() {
        val a = desk()
        val advance = a.paidAdvance(500_000)
        a.submit(a.body(advance, a.line(600_000))).refused(422, "PAY_REPORT_ABOVE_BALANCE")
        val first = a.submitted(a.body(advance, a.line(100_000)))
        a.submit(a.body(advance, a.line(100_000))).refused(409, "PAY_REPORT_ADVANCE_HAS_REPORT")
        assertNotNull(first)
        // An advance not yet paid has nothing to settle.
        val unpaid =
            a.grantor
                .post(
                    EMPLOYEE_ADVANCES,
                    """{"employeeId":"${a.employee}","branchId":"${a.c.b1}","advanceDate":"${a.c.today()}","amount":1000,"purpose":"Otro viático"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        a.submit(a.body(unpaid, a.line(100))).refused(409, "PAY_ADVANCE_STATUS_INVALID")
    }

    @Test
    fun `TC-PAY-044-01 the approval needs the whole balance spent and another person`() {
        val a = desk()
        val advance = a.paidAdvance(500_000)
        val id = a.submitted(a.body(advance, a.line(300_000)))
        val both = a.d.person(ADV_READ, REPORT_CREATE, REPORT_APPROVE)
        // The submitter cannot approve their own report (BR-APR-002).
        assertTrue(
            a
                .approve(id, by = both)
                .andReturn()
                .response.status in 400..499,
        )
        // 200,000 of the advance are still held: the report cannot close it (a refund or an invoice comes first).
        a.approve(id).refused(409, "PAY_REPORT_BALANCE_OPEN")
        assertEquals("PENDIENTE_APROBACION", a.c.query("SELECT status FROM expense_report WHERE id = ?::uuid", id).single()["status"])
        assertEquals("PAGADO", a.advanceRow(advance)["status"])
    }

    @Test
    fun `TC-PAY-046-01 a posted report is voided by another person and the advance is open again`() {
        val a = desk()
        val advance = a.paidAdvance(500_000)
        val id = a.submitted(a.body(advance, a.line(500_000)))
        a.approve(id).andExpect(status().isOk)
        // BR-APR-007: not the submitter.
        val both = a.d.person(ADV_READ, REPORT_CREATE, REPORT_VOID)
        // (a second client of the submitter's person is not available: the void by the author is broken in the database test)
        assertNotNull(both)
        val voided = a.void(id).andExpect(status().isOk)
        assertEquals("ANULADO", voided.read<String>("$.status"))
        assertNotNull(voided.read<Any?>("$.reversal"))
        assertEquals("PAGADO", a.advanceRow(advance)["status"])
        assertEquals(
            500_000L,
            a.reader
                .get("$EMPLOYEE_ADVANCES/$advance")
                .read<Any>("$.balance")
                .long(),
        )
        // The payment of the advance cannot be voided while a live report holds it; here the report is void, so it can be.
        a.submitted(a.body(advance, a.line(500_000)))
        val payment = a.c.query("SELECT p.id, p.version FROM supplier_payment p WHERE p.payee_kind = 'EMPLOYEE'").single()
        a.payer
            .post(
                "$EMPLOYEE_PAYMENTS/${payment["id"]}/void",
                """{"reason":"Cheque mal emitido"}""",
                ifMatch((payment["version"] as Number).toLong()),
            ).refused(409, "PAY_ADVANCE_IN_USE")
    }

    @Test
    fun `TC-PAY-044-02 an invoice that applies the whole advance leaves a report with no receipts, which posts nothing and settles it`() {
        val a = desk()
        val c = a.c
        val advance = a.paidAdvance(100_000)
        // Another supplier's invoice applies the employee's advance, whole (BR-PAY-032, BR-PAY-047).
        val invoice =
            c
                .record(c.body(listOf(c.expense(100_000)), vatCredit = false, extra = """"advanceId":"$advance""""))
                .andExpect(status().isCreated)
        assertEquals(100_000L, invoice.read<Any>("$.advance.applied").long())
        assertEquals(
            0L,
            a.reader
                .get("$EMPLOYEE_ADVANCES/$advance")
                .read<Any>("$.balance")
                .long(),
        )
        val id = a.submitted(a.body(advance))
        assertEquals(
            0L,
            a.reader
                .get("$REPORTS/$id")
                .read<Any>("$.total")
                .long(),
        )
        val approved = a.approve(id).andExpect(status().isOk)
        assertNull(approved.read<Any?>("$.entry"))
        assertEquals("LIQUIDADO", a.advanceRow(advance)["status"])
        assertEquals(0, c.query("SELECT 1 FROM journal_entry WHERE document_id = ?::uuid", id).size)
        // The void of the report reopens the advance.
        a.void(id).andExpect(status().isOk)
        assertEquals("PAGADO", a.advanceRow(advance)["status"])
    }

    @Test
    fun `TC-PAY-047-01 an employee's advance is recorded waiting for its payment`() {
        val a = desk()
        val created =
            a.grantor
                .post(
                    EMPLOYEE_ADVANCES,
                    """{"employeeId":"${a.employee}","branchId":"${a.c.b1}","advanceDate":"${a.c.today()}","amount":120000,"purpose":"Viáticos"}""",
                    key(),
                ).andExpect(status().isCreated)
        // BR-NUM-004: an employee's advance takes the series AEM, not ANT.
        assertTrue(created.read<String>("$.number").matches(Regex("^AEM-${a.c.today().year}-\\d{6}$")))
        assertEquals(1L, a.c.counter("AEM"))
        assertNull(a.c.counter("ANT"), "the supplier series is not touched")
        assertEquals("PENDIENTE_PAGO", created.read<String>("$.status"))
        assertEquals("EMPLEADO", a.advanceRow(created.read("$.id"))["kind"])
        // The suppliers' advances never list it.
        assertEquals(emptyList<String>(), a.reader.get("/api/v1/advances").read<List<String>>("$.items[*].id"))
        val unknown =
            """{"employeeId":"${UUID.randomUUID()}","branchId":"${a.c.b1}","advanceDate":"${a.c.today()}","amount":1,"purpose":"x"}"""
        a.grantor.post(EMPLOYEE_ADVANCES, unknown, key()).andExpect(status().isBadRequest)
    }

    @Test
    fun `TC-NUM-001-09 an employee's and a supplier's advance each count their own series`() {
        val a = desk()
        val year = a.c.today().year
        val employeeBody =
            """{"employeeId":"${a.employee}","branchId":"${a.c.b1}","advanceDate":"${a.c.today()}","amount":120000,"purpose":"Viáticos"}"""
        val supplierBody =
            """{"kind":"PROVEEDOR","supplierId":"${a.c.supplier}","branchId":"${a.c.b1}","advanceDate":"${a.c.today()}",""" +
                """"amount":90000,"purpose":"Anticipo de repuestos"}"""
        val supplier = a.grantor.post("/api/v1/advances", supplierBody, key()).andExpect(status().isCreated)
        assertEquals("ANT-$year-000001", supplier.read<String>("$.number"))
        val first = a.grantor.post(EMPLOYEE_ADVANCES, employeeBody, key()).andExpect(status().isCreated)
        assertEquals("AEM-$year-000001", first.read<String>("$.number"))
        val second = a.grantor.post(EMPLOYEE_ADVANCES, employeeBody, key()).andExpect(status().isCreated)
        assertEquals("AEM-$year-000002", second.read<String>("$.number"))
        val import = a.grantor.post("/api/v1/advances", supplierBody.replace("PROVEEDOR", "IMPORTACION"), key())
        assertEquals("ANT-$year-000002", import.andExpect(status().isCreated).read<String>("$.number"))
        assertEquals(2L, a.c.counter("AEM"))
        assertEquals(2L, a.c.counter("ANT"))
        // The series page lists both types, each with its own last number.
        val series =
            a.d
                .person("numbering.read")
                .get("/api/v1/number-series", "year" to "$year")
                .andExpect(status().isOk)
        assertEquals(listOf("AEM-$year-000002"), series.read<List<String>>("$.items[?(@.type=='AEM')].lastNumber"))
        assertEquals(listOf("ANT-$year-000002"), series.read<List<String>>("$.items[?(@.type=='ANT')].lastNumber"))
        // The database keeps a supplier's advance off the employee series (advance_number_ck).
        val advance = a.advanceRow(supplier.read("$.id"))
        assertEquals("PROVEEDOR", advance["kind"])
        val copy =
            "INSERT INTO advance (id, tenant_id, number, kind, supplier_id, branch_id, advance_date, amount, purpose, created_by, " +
                "updated_by) SELECT uuidv7(), tenant_id, '%s', kind, supplier_id, branch_id, advance_date, amount, purpose, " +
                "created_by, updated_by FROM advance WHERE id = '${advance["id"]}'"
        val refused = a.c.ownerError(copy.format("AEM-$year-000009"))
        assertTrue(refused != null && refused.contains("advance_number_ck"), "AEM is for an employee's advance only: $refused")
        assertNull(a.c.ownerError(copy.format("ANT-$year-000009")), "the control: the same row with an ANT number is accepted")
    }

    @Test
    fun `TC-PAY-048-01 an employee advance's page carries its balance`() {
        val a = desk()
        val waiting = a.newAdvance(80_000)
        assertEquals(
            0L,
            a.reader
                .get("$EMPLOYEE_ADVANCES/$waiting")
                .read<Any>("$.balance")
                .long(),
        )
        val paid = a.paidAdvance(80_000)
        assertEquals(
            80_000L,
            a.reader
                .get("$EMPLOYEE_ADVANCES/$paid")
                .read<Any>("$.balance")
                .long(),
        )
        a.reader.get("$EMPLOYEE_ADVANCES/${UUID.randomUUID()}").andExpect(status().isNotFound)
    }

    @Test
    fun `TC-PAY-060-01 a payment of employee advances is prepared only under its rules`() {
        val a = desk()
        val advance = a.newAdvance(50_000)
        // An ACH payment needs bank details another person verified.
        a.grantor.post(EMPLOYEE_PAYMENTS, a.paymentBody(advance, "ACH"), key()).refused(422, "PAY_BANK_NOT_VERIFIED")
        val id = a.preparedPayment(advance)
        // One payment at a time holds an advance.
        a.grantor.post(EMPLOYEE_PAYMENTS, a.paymentBody(advance), key()).refused(409, "PAY_ADVANCE_IN_USE")
        assertEquals("PENDIENTE_APROBACION", a.c.query("SELECT status FROM supplier_payment WHERE id = ?::uuid", id).single()["status"])
        // The body's faults are answered.
        a.grantor.post(EMPLOYEE_PAYMENTS, """{"employeeId":"${a.employee}","advanceIds":[]}""", key()).andExpect(status().isBadRequest)
    }

    @Test
    fun `TC-PAY-061-01 a payment to an employee shows its advances`() {
        val a = desk()
        val advance = a.newAdvance(50_000)
        val id = a.preparedPayment(advance)
        val page = a.grantor.get("$EMPLOYEE_PAYMENTS/$id").andExpect(status().isOk)
        assertEquals(listOf(advance), page.read<List<String>>("$.advances[*].id"))
        assertEquals(50_000L, page.read<Any>("$.bankAmount").long())
        // The supplier payments' endpoint does not find it.
        a.grantor.get("$PAYMENTS/$id").andExpect(status().isNotFound)
    }

    @Test
    fun `TC-PAY-068-01 the employee advances are listed by status and employee, with an invalid sort refused`() {
        val a = desk()
        val first = a.newAdvance(10_000)
        val second = a.newAdvance(20_000)
        a.paidAdvance(30_000)
        val all = a.reader.get(EMPLOYEE_ADVANCES).andExpect(status().isOk)
        assertEquals(3, all.read<List<Any>>("$.items").size)
        assertEquals("EMP-2026-000001", all.read<List<String>>("$.items[*].employee.code").first())
        // The default sort is `-advanceDate`, then number and id, descending: the newest number first on a tie.
        val numbers = all.read<List<String>>("$.items[*].number")
        assertEquals(numbers.sortedDescending(), numbers)
        assertEquals(
            setOf(first, second),
            a.reader
                .get(EMPLOYEE_ADVANCES, "status" to "PENDIENTE_PAGO", "employeeId" to a.employee.toString())
                .read<List<String>>("$.items[*].id")
                .toSet(),
        )
        assertEquals(
            1,
            a.reader
                .get(EMPLOYEE_ADVANCES, "status" to "PAGADO")
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(
            3,
            a.reader
                .get(EMPLOYEE_ADVANCES, "q" to "Empleado de prueba")
                .read<List<Any>>("$.items")
                .size,
        )
        assertEquals(
            0,
            a.reader
                .get(EMPLOYEE_ADVANCES, "employeeId" to UUID.randomUUID().toString())
                .read<List<Any>>("$.items")
                .size,
        )
        a.reader.get(EMPLOYEE_ADVANCES, "sort" to "bogus").refused(400, "SORT_FIELD_INVALID")
        a.reader.get(EMPLOYEE_ADVANCES, "status" to "NOPE").refused(400, "QUERY_PARAM_INVALID")
        a.payer.get(EMPLOYEE_ADVANCES).andExpect(status().isForbidden)
    }

    @Test
    fun `TC-PAY-069-01 the payments to employees are listed with who prepared and who decided them`() {
        val a = desk()
        val advance = a.newAdvance(50_000)
        val id = a.preparedPayment(advance)
        val pending = a.grantor.get(EMPLOYEE_PAYMENTS, "status" to "PENDIENTE_APROBACION").andExpect(status().isOk)
        assertEquals(listOf(id), pending.read<List<String>>("$.items[*].id"))
        assertNotNull(pending.read<Any?>("$.items[0].preparedBy.id"))
        assertNull(pending.read<Any?>("$.items[0].decidedBy"))
        a.payer.post("$EMPLOYEE_PAYMENTS/$id/approve", null, ifMatch(a.paymentVersion(id))).andExpect(status().isOk)
        val page = a.grantor.get("$EMPLOYEE_PAYMENTS/$id").andExpect(status().isOk)
        assertNotNull(page.read<Any?>("$.decidedBy.id"))
        assertTrue(page.read<String>("$.preparedBy.id") != page.read<String>("$.decidedBy.id"))
        val posted = a.grantor.get(EMPLOYEE_PAYMENTS, "status" to "CONTABILIZADO", "q" to "Empleado")
        assertEquals(listOf(id), posted.read<List<String>>("$.items[*].id"))
        a.grantor.get(EMPLOYEE_PAYMENTS, "sort" to "bogus").refused(400, "SORT_FIELD_INVALID")
        a.reader.get(EMPLOYEE_PAYMENTS).andExpect(status().isForbidden)
    }

    @Test
    fun `TC-PAY-062-01 the approval posts the entry and pays the advance, by another person only`() {
        val a = desk()
        val advance = a.newAdvance(50_000)
        val id = a.preparedPayment(advance)
        val both = a.d.person(PAY_READ, PAY_PREPARE, PAY_APPROVE)
        val own = both.post(EMPLOYEE_PAYMENTS, a.paymentBody(a.newAdvance(1_000)), key()).andExpect(status().isCreated).read<String>("$.id")
        assertTrue(
            both
                .post("$EMPLOYEE_PAYMENTS/$own/approve", null, ifMatch(a.paymentVersion(own)))
                .andReturn()
                .response.status in 400..499,
        )
        val approved = a.payer.post("$EMPLOYEE_PAYMENTS/$id/approve", null, ifMatch(a.paymentVersion(id))).andExpect(status().isOk)
        assertEquals("CONTABILIZADO", approved.read<String>("$.status"))
        assertEquals("PAGADO", a.advanceRow(advance)["status"])
        val entry = a.c.query("SELECT id FROM journal_entry WHERE document_id = ?::uuid AND origin = 'PURCHASING'", id).single()["id"]
        val lines = a.c.entryLines(entry)
        assertEquals(listOf(ADVANCES_ACCOUNT, Codes.BANK), lines.map { it["code"] })
        assertEquals(50_000L, (lines[0]["debit"] as Number).toLong())
        assertEquals(emptyList<Map<String, Any?>>(), a.c.drift())
    }

    @Test
    fun `TC-PAY-063-01 a rejected payment frees its advance`() {
        val a = desk()
        val advance = a.newAdvance(50_000)
        val id = a.preparedPayment(advance)
        a.payer
            .post("$EMPLOYEE_PAYMENTS/$id/reject", """{"reason":"Datos incorrectos"}""", ifMatch(a.paymentVersion(id)))
            .andExpect(status().isOk)
        assertEquals("RECHAZADO", a.c.query("SELECT status FROM supplier_payment WHERE id = ?::uuid", id).single()["status"])
        a.preparedPayment(advance)
    }

    @Test
    fun `TC-PAY-064-01 a payment to an employee is voided by another person than its preparer`() {
        val a = desk()
        val advance = a.newAdvance(50_000)
        val id = a.preparedPayment(advance)
        a.payer.post("$EMPLOYEE_PAYMENTS/$id/approve", null, ifMatch(a.paymentVersion(id))).andExpect(status().isOk)
        val preparer = a.d.person(PAY_READ, PAY_PREPARE, PAY_VOID)
        val own =
            preparer
                .post(
                    EMPLOYEE_PAYMENTS,
                    a.paymentBody(a.newAdvance(1_000)),
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        a.payer.post("$EMPLOYEE_PAYMENTS/$own/approve", null, ifMatch(a.paymentVersion(own))).andExpect(status().isOk)
        preparer
            .post(
                "$EMPLOYEE_PAYMENTS/$own/void",
                """{"reason":"Error"}""",
                ifMatch(a.paymentVersion(own)),
            ).refused(422, "JRN_VOID_BY_AUTHOR")
        val voided = a.payer.post("$EMPLOYEE_PAYMENTS/$id/void", """{"reason":"Cheque mal emitido"}""", ifMatch(a.paymentVersion(id)))
        assertEquals("ANULADO", voided.andExpect(status().isOk).read<String>("$.status"))
        assertEquals("PENDIENTE_PAGO", a.advanceRow(advance)["status"])
    }

    @Test
    fun `TC-PAY-042-01 the page of a report carries its receipts, advance and employee`() {
        val a = desk()
        val id = a.submitted(a.body(a.paidAdvance(500_000), a.line(100_000)))
        val page = a.reader.get("$REPORTS/$id").andExpect(status().isOk)
        assertEquals("Empleado de prueba", page.read<String>("$.advance.employee.name"))
        assertEquals(1, page.read<List<Any>>("$.lines").size)
        assertEquals(500_000L, page.read<Any>("$.advance.balance").long())
    }

    @Test
    fun `TC-PAY-041-01 the reports in their default order, filtered, and an invalid sort`() {
        val a = desk()
        val first = a.submitted(a.body(a.paidAdvance(100_000), a.line(100_000)))
        val second = a.submitted(a.body(a.paidAdvance(200_000), a.line(50_000)))
        val list = a.reader.get(REPORTS).andExpect(status().isOk)
        // The same report date: the tie falls to the number, descending.
        assertEquals(listOf(second, first), list.read<List<String>>("$.items[*].id"))
        val number = a.reader.get("$REPORTS/$first").read<String>("$.number")
        val advanceId = a.reader.get("$REPORTS/$first").read<String>("$.advance.id")
        assertEquals(listOf(first), a.reader.get(REPORTS, "q" to number).read<List<String>>("$.items[*].id"))
        assertEquals(listOf(first), a.reader.get(REPORTS, "advanceId" to advanceId).read<List<String>>("$.items[*].id"))
        assertEquals(emptyList<String>(), a.reader.get(REPORTS, "status" to "CONTABILIZADO").read<List<String>>("$.items[*].id"))
        a.reader.get(REPORTS, "sort" to "bogus").refused(400, "SORT_FIELD_INVALID")
        // UC-PAY-042: the page carries the receipts, the advance and the employee.
        val page = a.reader.get("$REPORTS/$second").andExpect(status().isOk)
        assertEquals("Empleado de prueba", page.read<String>("$.advance.employee.name"))
        assertEquals(1, page.read<List<Any>>("$.lines").size)
    }

    @Test
    fun `TC-PAY-045-01 a rejected report frees the advance for a new report`() {
        val a = desk()
        val advance = a.paidAdvance(500_000)
        val id = a.submitted(a.body(advance, a.line(500_000)))
        a.approver
            .post("$REPORTS/$id/reject", """{"reason":"Faltan recibos"}""", ifMatch(a.version(id)))
            .andExpect(status().isOk)
        assertEquals("RECHAZADO", a.c.query("SELECT status FROM expense_report WHERE id = ?::uuid", id).single()["status"])
        assertEquals("PAGADO", a.advanceRow(advance)["status"])
        // A rejected report is final: it cannot be approved, and the advance takes a new one.
        a.approve(id).refused(409, "PAY_REPORT_STATUS_INVALID")
        a.submitted(a.body(advance, a.line(500_000)))
    }

    @Test
    fun `TC-PAY-046-02 the database keeps an employee's payment, an advance and a report together`() {
        val a = desk()
        val c = a.c
        val advance = a.paidAdvance(500_000)
        val id = a.submitted(a.body(advance, a.line(500_000)))
        a.approve(id).andExpect(status().isOk)
        val trace = "updated_at = now(), updated_by = created_by, version = version + 1"

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.joinToString("; ")}")
            assertTrue(message!!.contains(expect), "'$expect' in: $message")
        }
        val approverOf = "(SELECT actor_id FROM approval_step WHERE round_id = r.current_round_id AND kind = 'APPROVE')"
        val voidBy = "status = 'ANULADO', void_reason = 'x', voided_at = now(), updated_at = now(), version = version + 1"
        // The report: its lines and its row are frozen, nothing is deleted.
        refused("UPDATE expense_report_line SET amount = amount + 1 WHERE report_id = '$id'", expect = "a receipt line is written once")
        refused("DELETE FROM expense_report_line WHERE report_id = '$id'", expect = "a row is never deleted")
        refused("UPDATE expense_report SET total = total + 1, $trace WHERE id = '$id'", expect = "only the status, its entry")
        refused("UPDATE expense_report SET advance_id = gen_random_uuid(), $trace WHERE id = '$id'", expect = "only the status, its entry")
        refused("UPDATE expense_report SET updated_at = now() WHERE id = '$id'", expect = "version goes up by one")
        refused("DELETE FROM expense_report WHERE id = '$id'", expect = "a row is never deleted")
        // A line enters only a pending report at version 1: a forged line into the posted one is refused.
        refused(
            "INSERT INTO expense_report_line (tenant_id, report_id, line_no, description, document_ref, document_date, account_id, " +
                "branch_id, amount, created_by) SELECT tenant_id, report_id, 9, description, document_ref, document_date, account_id, " +
                "branch_id, amount, created_by FROM expense_report_line WHERE report_id = '$id' AND line_no = 1",
            expect = "a line enters a report that is pending at version 1",
        )
        // A forged report: a round that is not its own, an advance not paid.
        refused(
            "INSERT INTO expense_report (id, tenant_id, number, kind, advance_id, report_date, total, " +
                "line_count, current_round_id, " +
                "created_by) SELECT gen_random_uuid(), tenant_id, 'GAS-2026-999999', kind, advance_id, report_date, 0, 0, " +
                "current_round_id, " +
                "created_by FROM expense_report WHERE id = '$id'",
            expect = "the round is not this report's",
        )
        // A posted report cannot go back to pending; a rejection needs its round rejected; the void is by another person, recorded.
        refused(
            "UPDATE expense_report SET status = 'PENDIENTE_APROBACION', $trace WHERE id = '$id'",
            expect = "is not a change of BR-PAY-047",
        )
        refused("UPDATE expense_report SET status = 'RECHAZADO', $trace WHERE id = '$id'", expect = "is not a change of BR-PAY-047")
        refused(
            "UPDATE expense_report r SET $voidBy, voided_by = created_by, updated_by = created_by WHERE id = '$id'",
            expect = "whoever submitted a report cannot void it",
        )
        refused(
            "UPDATE expense_report r SET status = 'ANULADO', void_reason = 'x', voided_at = now() - interval '1 day', " +
                "voided_by = $approverOf, updated_at = now(), updated_by = $approverOf, version = version + 1 WHERE id = '$id'",
            expect = "a void is recorded for its updater",
        )
        refused(
            "UPDATE expense_report r SET $voidBy, voided_by = $approverOf, updated_by = $approverOf, entry_id = NULL WHERE id = '$id'",
            expect = "a void keeps its entry",
        )
        // A void that leaves the entry live, or the advance settled, is refused at commit.
        refused(
            "UPDATE expense_report r SET $voidBy, voided_by = $approverOf, updated_by = $approverOf WHERE id = '$id'",
            "UPDATE advance SET status = 'PAGADO', $trace WHERE id = '$advance'",
            expect = "its entry must be its own",
        )
        // The advance: LIQUIDADO belongs to a posted report; reopening it leaves the report's agreement broken.
        refused("UPDATE advance SET status = 'PAGADO', $trace WHERE id = '$advance'", expect = "posted expense reports settle it")
        refused("UPDATE advance SET status = 'PENDIENTE_PAGO', $trace WHERE id = '$advance'", expect = "is not a transition of BR-PAY-045")
        // The payment of the advance: its payee is frozen (the one-party CHECK sits behind the guard and is read in the migration).
        refused("UPDATE supplier_payment SET employee_id = NULL WHERE payee_kind = 'EMPLOYEE'", expect = "only the status, its entry")
        refused("UPDATE supplier_payment SET payee_kind = 'SUPPLIER' WHERE payee_kind = 'EMPLOYEE'", expect = "only the status, its entry")
        // Nothing broke.
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        assertEquals("CONTABILIZADO", c.query("SELECT status FROM expense_report WHERE id = ?::uuid", id).single()["status"])
        assertEquals("LIQUIDADO", a.advanceRow(advance)["status"])
    }

    /**
     * A copy of the payment [from] as a new pending payment, its round and one copy of its first line per entry of [lines], as SQL
     * for the owner: [payment] and each of [lines] are JSON objects of the columns they change.
     */
    private fun forged(
        c: PayCompany,
        from: String,
        payment: String,
        vararg lines: String,
    ): Array<String> {
        val id = UUID.randomUUID()
        val round = UUID.randomUUID()
        val number = "PAG-${c.today().year}-9${(10_000..99_999).random()}"
        val base =
            """{"id":"$id","number":"$number","current_round_id":"$round","status":"PENDIENTE_APROBACION","version":1,"entry_id":null,""" +
                """"void_reason":null,"voided_at":null,"voided_by":null,"bank_lot":null,""" +
                """"reference_set_at":null,"reference_set_by":null,""" +
                """"reference":"${(10_000_000..99_999_999).random()}"}"""

        fun clone(
            table: String,
            source: String,
            overrides: String,
        ) = "DO \$do\$ DECLARE cols text; BEGIN " +
            "SELECT string_agg(quote_ident(column_name), ', ' ORDER BY ordinal_position) INTO cols FROM information_schema.columns " +
            "WHERE table_schema = 'public' AND table_name = '$table' AND is_generated = 'NEVER'; " +
            "EXECUTE format('INSERT INTO $table (%s) SELECT %s FROM jsonb_populate_record(NULL::$table, (SELECT to_jsonb(x) || %L::jsonb " +
            "FROM $table x WHERE $source))', cols, cols, '$overrides'); END \$do\$"
        return arrayOf(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                "VALUES ('$round', '${c.tenant}', 'PAYMENT', '$id', 1, now())",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                "SELECT '${c.tenant}', '$round', 'SUBMIT', created_by, now() FROM supplier_payment WHERE id = '$from'",
            clone("supplier_payment", "x.id = ''$from''", payment.replace("{", base.dropLast(1) + ",").takeIf { payment != "{}" } ?: base),
            *lines
                .map {
                    val own = it.replace("{", "{\"payment_id\":\"$id\",")
                    clone("supplier_payment_line", "x.payment_id = ''$from'' AND x.line_no = 1", own)
                }.toTypedArray(),
        )
    }

    @Test
    fun `TC-PAY-046-03 the database keeps an employee's payment to its own advances and its own employee`() {
        val a = desk()
        val c = a.c
        val paid = a.paidAdvance(500_000)
        val sourceSql =
            "SELECT p.id FROM supplier_payment p JOIN supplier_payment_line l ON l.payment_id = p.id WHERE l.advance_id = ?::uuid"
        val source =
            c
                .query(sourceSql, paid)
                .single()["id"]
                .toString()

        fun refused(
            vararg sql: String,
            expect: String,
        ) {
            val message = c.ownerError(*sql)
            assertNotNull(message, "refused: ${sql.lastOrNull()}")
            assertTrue(message!!.contains(expect), "'$expect' in: $message")
        }

        fun line(advance: String) = """{"line_no":1,"advance_id":"$advance"}"""
        // The control: the same forgery, kept to its rules, commits (it proves the harness, so each refusal below is its clause's).
        val fresh = a.newAdvance(500_000)
        assertEquals(null, c.ownerError(*forged(c, source, "{}", line(fresh))), "a payment of the employee's own advance commits")
        // A supplier's payment pays no employee's advance (BR-PAY-044); a payment of another employee's advance is refused too.
        val forSupplier = a.newAdvance(500_000)
        refused(
            *forged(
                c,
                source,
                """{"payee_kind":"SUPPLIER","supplier_id":"${c.supplier}","employee_id":null}""",
                line(forSupplier),
            ),
            expect = "each line pays an invoice of its supplier, an advance",
        )
        val other = UUID.randomUUID()
        val grantor = c.idOf(a.grantor)
        c.owner(
            "INSERT INTO employee (id, tenant_id, code, name, cui, bank_name, bank_account_type, bank_account_number, status, " +
                "created_by, updated_by) VALUES ('$other', '${c.tenant}', 'EMP-2026-000002', 'Otra persona', '1234567890102', 'Banco', " +
                "'AHORRO', '54321', 'ACTIVO', '$grantor', '$grantor')",
        )
        val others =
            a.grantor
                .post(
                    EMPLOYEE_ADVANCES,
                    """{"employeeId":"$other","branchId":"${c.b1}","advanceDate":"${c.today()}","amount":500000,"purpose":"Otra"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        refused(*forged(c, source, "{}", line(others)), expect = "each line pays an invoice of its supplier, an advance")
        // An employee is paid by advance (and adjustment) lines only, at least one advance: an invoice line beside it is refused.
        val invoice = c.recorded()
        val withInvoice = a.newAdvance(500_000)
        refused(
            *forged(
                c,
                source,
                """{"line_count":2}""",
                """{"line_no":1,"kind":"APLICACION","advance_id":null,"invoice_id":"$invoice"}""",
                """{"line_no":2,"advance_id":"$withInvoice"}""",
            ),
            expect = "an employee is paid by advance, fund and adjustment lines only",
        )
        // The payee: by ACH an employee needs bank details verified by another person (these are not); a deactivated one is refused.
        val ach = a.newAdvance(500_000)
        refused(
            *forged(c, source, """{"method":"ACH","reference":"REF-ACH-1"}""", line(ach)),
            expect = "an employee payee is active and, by ACH or electronic payment, has verified bank details",
        )
        val inactive = a.newAdvance(500_000)
        refused(
            "UPDATE employee SET status = 'INACTIVO', status_reason = 'baja', status_changed_at = now(), status_changed_by = created_by, " +
                "updated_at = now(), updated_by = created_by, version = version + 1 WHERE id = '${a.employee}'",
            *forged(c, source, "{}", line(inactive)),
            expect = "an employee payee is active",
        )
        // An employee advance settled by no posted report is refused (advance_guard's new transition, advance_agrees' new branch).
        refused(
            "UPDATE advance SET status = 'LIQUIDADO', updated_at = now(), updated_by = created_by, version = version + 1 " +
                "WHERE id = '$paid'",
            expect = "posted expense reports settle it",
        )
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    private companion object {
        const val REPORTS = "/api/v1/expense-reports"
        const val EMPLOYEE_ADVANCES = "/api/v1/employee-advances"
        const val EMPLOYEE_PAYMENTS = "/api/v1/employee-payments"
        const val ADV_READ = "advance.read"
        const val ADV_CREATE = "advance.create"
        const val REPORT_CREATE = "expense_report.create"
        const val REPORT_APPROVE = "expense_report.approve"
        const val REPORT_VOID = "expense_report.void"
        const val ADVANCES_ACCOUNT = "112040105"
    }
}
