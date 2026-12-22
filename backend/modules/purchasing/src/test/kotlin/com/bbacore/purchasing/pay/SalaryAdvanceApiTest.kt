package com.bbacore.purchasing.pay

import com.bbacore.payroll.api.SalaryAdvanceChoice
import com.bbacore.payroll.api.SalaryAdvanceDecision
import com.bbacore.payroll.api.SalaryAdvanceRefusalReason
import com.bbacore.payroll.api.SalaryAdvances
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.ifMatch
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * UC-PAY-071, UC-PAY-073 and the revisions of UC-PAY-062..064 (T-TRE stage 2, BR-PAY-053, BR-PAY-054; migration `pay_salary_advance`): an
 * extraordinary salary advance and its payment, prepared in one step and approved by another person, and the interface
 * `payroll.api.SalaryAdvances` that payroll's runs decide, release, settle and unsettle it through. Labour files go through payroll's
 * API (the window reads them), runs and decisions the database keeps are written as the owner. Every person is invented.
 */
class SalaryAdvanceApiTest : AbstractApiTest() {
    @Autowired private lateinit var salaryAdvances: SalaryAdvances

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private var runCounter = 0

    private inner class Desk {
        val d: PaymentDesk
        val c: PayCompany

        init {
            val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
            d = PaymentDesk(PayCompany(clock, signer), signer)
            c = d.c
            c.role("ADVANCES", ADVANCES_ACCOUNT)
        }

        val treasurer: TestClient by lazy { d.person(PAY_READ, PAY_PREPARE, ADV_READ) }
        val approver: TestClient by lazy { d.person(PAY_READ, PAY_APPROVE, PAY_VOID, ADV_READ) }
        val hr: TestClient by lazy { d.person("payroll.read", "payroll.employee") }
        val grantor: UUID by lazy { c.idOf(treasurer) }
        private var codes = 0
        private val periods = mutableMapOf<String, UUID>()

        /** A partners employee (and, with [file], a monthly labour file hired on [hire]); [user] links it to a company user. */
        fun employee(
            hire: String = "2026-01-01",
            file: Boolean = true,
            user: UUID? = null,
        ): UUID {
            val id = UUID.randomUUID()
            val n = ++codes
            c.owner(
                "INSERT INTO employee (id, tenant_id, code, name, cui, bank_name, bank_account_type, bank_account_number, status, " +
                    "user_id, created_by, updated_by) VALUES ('$id', '${c.tenant}', 'EMP-2026-%06d', 'Empleado demo $n', '%d', 'Banco', "
                        .format(n, 4_500_000_000_000L + n) +
                    "'AHORRO', '12345$n', 'ACTIVO', ${user?.let { "'$it'" } ?: "NULL"}, '$grantor', '$grantor')",
            )
            if (file) {
                hr
                    .post(
                        "/api/v1/payroll/employees",
                        """{"employeeId":"$id","employeeCode":"S-%03d","scheme":"SALARIO_FIJO","frequency":"MENSUAL",""".format(n) +
                            """"restWeekday":7,"position":"Puesto demo","hireDate":"$hire","workCentre":"CE1",""" +
                            """"activity":"NO_AGRICOLA","branchId":"${c.b1}","monthlySalary":400228}""",
                        key(),
                    ).andExpect(status().isCreated)
            }
            return id
        }

        fun body(
            employee: UUID,
            amount: Long = 250_000,
            method: String = "CHEQUE",
            reference: String? = reference(),
            advanceDate: LocalDate = c.today(),
            discountDate: LocalDate = c.today(),
            purpose: String? = null,
        ): String =
            """{"employeeId":"$employee","branchId":"${c.b1}","bankAccountId":"${c.bank}","method":"$method",""" +
                (reference?.let { """"reference":"$it",""" } ?: "") +
                (purpose?.let { """"purpose":"$it",""" } ?: "") +
                """"advanceDate":"$advanceDate","discountDate":"$discountDate","amount":$amount}"""

        fun prepare(
            body: String,
            by: TestClient = treasurer,
            headers: Map<String, String> = key(),
        ): ResultActions = by.post(SALARY_ADVANCES, body, headers)

        fun prepared(body: String): String = prepare(body).andExpect(status().isCreated).read("$.id")

        fun version(payment: String): Long = treasurer.get("$EMPLOYEE_PAYMENTS/$payment").read<Number>("$.version").toLong()

        fun approve(
            payment: String,
            by: TestClient = approver,
        ): ResultActions = by.post("$EMPLOYEE_PAYMENTS/$payment/approve", null, ifMatch(version(payment)))

        fun advanceOf(payment: String): String =
            c.query("SELECT advance_id FROM supplier_payment_line WHERE payment_id = ?::uuid", payment).single()["advance_id"].toString()

        fun advanceRow(id: String): Map<String, Any?> = c.query("SELECT * FROM advance WHERE id = ?::uuid", id).single()

        /** A salary advance paid by a cheque another person approved: its id. */
        fun paid(
            employee: UUID,
            amount: Long = 250_000,
            discountDate: LocalDate = c.today(),
        ): String {
            val payment = prepared(body(employee, amount, discountDate = discountDate))
            approve(payment).andExpect(status().isOk)
            return advanceOf(payment)
        }

        /** An employee whose bank details (bank code [code]) one person set and another verified, so a transfer may pay them. */
        fun transferEmployee(code: String = "BAM"): UUID {
            val id = employee()
            val verifier = c.idOf(approver)
            c.owner(
                "UPDATE employee SET bank_code = '$code', updated_at = now(), updated_by = '$grantor', version = version + 1 WHERE id = '$id'",
                "UPDATE employee SET bank_verified = true, updated_at = now(), updated_by = '$verifier', version = version + 1 WHERE id = '$id'",
            )
            return id
        }

        /** An ACH salary advance with no reference yet, approved and posted: its payment's id. */
        fun transferPaid(employee: UUID): String {
            val payment = prepared(body(employee, method = "ACH", reference = null))
            approve(payment).andExpect(status().isOk)
            return payment
        }

        fun completer(): TestClient = d.person(PAY_READ, "payment_reference.update")

        fun complete(
            payment: String,
            reference: String,
            by: TestClient = completer(),
            version: Long = version(payment),
        ): ResultActions = by.patch("$EMPLOYEE_PAYMENTS/$payment/bank-reference", """{"reference":"$reference"}""", "\"$version\"")

        fun audit(
            entity: String,
            action: String,
        ): List<Map<String, Any?>> =
            c.query("SELECT actor_id, action FROM audit_event WHERE entity_id = ?::uuid AND action = ?", entity, action)

        /** A period of [month] and a draft run on it as the owner (the window and the decisions read it); its id and number. */
        fun draftRun(month: YearMonth = YearMonth.from(c.today())): Pair<UUID, String> {
            val start = month.atDay(1)
            val validator = UUID.randomUUID()
            val preparer = UUID.randomUUID()
            val period =
                periods.getOrPut(month.toString()) {
                    UUID.randomUUID().also { id ->
                        c.owner(
                            "INSERT INTO payroll_period (id, tenant_id, kind, period_month, start_date, end_date, novelty_status) " +
                                "VALUES ('$id', '${c.tenant}', 'MES', '$start', '$start', '${month.atEndOfMonth()}', 'ABIERTO')",
                            "UPDATE payroll_period SET novelty_status = 'VALIDADO', validated_by = '$validator', " +
                                "validated_at = TIMESTAMPTZ '2026-12-01T00:00:00Z', version = version + 1 WHERE id = '$id'",
                        )
                    }
                }
            val run = UUID.randomUUID()
            val number = "NOM-${month.year}-%06d".format(++runCounter)
            c.owner(
                "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, frequency, status, prepared_by, " +
                    "validated_by, validated_at, gross, deductions, net, employer_cost, provisions, employee_count, line_count, " +
                    "created_by) VALUES ('$run', '${c.tenant}', '$number', '$period', '${month.atEndOfMonth()}', 'ORDINARIA', " +
                    "'MENSUAL', 'BORRADOR', '$preparer', (SELECT validated_by FROM payroll_period WHERE id = '$period'), " +
                    "TIMESTAMPTZ '2026-12-01T00:00:00Z', 0, 0, 0, 0, 0, 0, 0, '$preparer')",
            )
            return run to number
        }

        /** The month's closing run, moved past its draft the way the stage-1 window test does (the window then refuses the month). */
        fun closeMonth(month: YearMonth = YearMonth.from(c.today())): Pair<UUID, String> {
            val closing = draftRun(month)
            leaveDraft(closing.first)
            return closing
        }

        /** [run] moved past its draft: submitted, in review (the way the stage-1 window test does). */
        fun leaveDraft(run: UUID) {
            val round = UUID.randomUUID()
            val preparer = UUID.randomUUID()
            c.owner(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, step_count) " +
                    "VALUES ('$round', '${c.tenant}', 'PAYROLL', '$run', 1, now(), 2)",
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('${c.tenant}', '$round', 'SUBMIT', '$preparer', now())",
                "ALTER TABLE payroll_run DISABLE TRIGGER payroll_run_check_tg",
                "UPDATE payroll_run SET status = 'EN_REVISION', submitted_by = '$preparer', round_id = '$round', " +
                    "version = version + 1 WHERE id = '$run'",
                "ALTER TABLE payroll_run ENABLE TRIGGER payroll_run_check_tg",
            )
        }

        fun <T> inTenant(block: () -> T): T = tenantTransaction.execute(c.tenant) { block() }

        fun decide(
            run: Pair<UUID, String>,
            vararg choices: SalaryAdvanceChoice,
        ) = inTenant {
            salaryAdvances.decide(run.first, run.second, YearMonth.from(c.today()).atEndOfMonth(), choices.toList(), grantor)
        }
    }

    private fun descontar(advance: String) = SalaryAdvanceChoice(UUID.fromString(advance), SalaryAdvanceDecision.DESCONTAR, null)

    private fun diferir(
        advance: String,
        reason: String = "Se descuenta el mes próximo",
    ) = SalaryAdvanceChoice(UUID.fromString(advance), SalaryAdvanceDecision.DIFERIR, reason)

    @Test
    fun `TC-PAY-071-01 an eligible employee's advance and its payment are prepared and approved`() {
        val a = Desk()
        val c = a.c
        val employee = a.employee()
        val discount = c.today().plusDays(20)
        val created = a.prepare(a.body(employee, amount = 250_000, discountDate = discount)).andExpect(status().isCreated)
        val payment = created.read<String>("$.id")
        assertEquals("PENDIENTE_APROBACION", created.read<String>("$.status"))
        assertEquals(250_000L, created.read<Number>("$.bankAmount").toLong())
        assertEquals("SUELDO", created.read<String>("$.advances[0].kind"))
        assertEquals(discount.toString(), created.read<String>("$.advances[0].discountDate"))
        assertTrue(created.read<String>("$.number").matches(Regex("^PAG-${c.today().year}-\\d{6}$")))
        val advance = a.advanceOf(payment)
        val row = a.advanceRow(advance)
        assertEquals("SUELDO", row["kind"])
        assertEquals("PENDIENTE_PAGO", row["status"])
        assertEquals(discount.toString(), row["discount_date"].toString())
        assertEquals("Anticipo extraordinario de sueldo", row["purpose"])
        // BR-NUM-004: a salary advance is an employee's, so it takes the series AEM.
        assertTrue(row["number"].toString().matches(Regex("^AEM-${c.today().year}-\\d{6}$")))
        assertEquals(1L, c.counter("AEM"))
        assertNull(c.counter("ANT"))
        assertEquals(1, c.query("SELECT 1 FROM supplier_payment_line WHERE payment_id = ?::uuid", payment).size)
        // Both events in the one transaction, by the preparer.
        assertEquals(c.idOf(a.treasurer).toString(), a.audit(advance, "advance.create").single()["actor_id"].toString())
        assertEquals(c.idOf(a.treasurer).toString(), a.audit(payment, "supplier_payment.prepare").single()["actor_id"].toString())
        // Another person approves: the entry debits the advance's account with its branch, and the advance is paid.
        val approved = a.approve(payment).andExpect(status().isOk)
        assertEquals("CONTABILIZADO", approved.read<String>("$.status"))
        assertEquals("PAGADO", a.advanceRow(advance)["status"])
        assertNotNull(a.advanceRow(advance)["account_id"])
        val entry = c.query("SELECT id FROM journal_entry WHERE document_id = ?::uuid AND origin = 'PURCHASING'", payment).single()["id"]
        val lines = c.entryLines(entry)
        assertEquals(250_000L, lines.sumOf { (it["debit"] as Number).toLong() })
        assertEquals(listOf(ADVANCES_ACCOUNT), lines.filter { (it["debit"] as Number).toLong() > 0 }.map { it["code"] })
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        // The list and the page of the advance say what payroll sees of it (UC-PAY-068, UC-PAY-048).
        val listed = a.treasurer.get("/api/v1/employee-advances?kind=SUELDO").andExpect(status().isOk)
        assertEquals(listOf(advance), listed.read<List<String>>("$.items[*].id"))
        assertEquals("PENDIENTE", listed.read<String>("$.items[0].payroll.status"))
        assertEquals(true, listed.read<Boolean>("$.items[0].confirmed"))
        assertEquals(emptyList<String>(), a.treasurer.get("/api/v1/employee-advances?kind=EMPLEADO").read<List<String>>("$.items[*].id"))
        assertEquals(
            listOf(advance),
            a.treasurer
                .get("/api/v1/employee-advances?discountMonth=${YearMonth.from(discount)}")
                .read<List<String>>("$.items[*].id"),
        )
        // The supplier advances' list never shows it.
        assertEquals(emptyList<String>(), a.treasurer.get("/api/v1/advances").read<List<String>>("$.items[*].id"))
    }

    @Test
    fun `TC-PAY-071-02 each reason of the window refuses the advance and nothing is written`() {
        val a = Desk()
        val c = a.c
        val noFile = a.employee(file = false)
        val late = a.employee(hire = c.today().plusDays(5).toString())
        val closed = a.employee()
        a.prepare(a.body(noFile)).expectError(422, "PAY_SALARY_ADVANCE_NOT_ELIGIBLE").andExpect {
            assertEquals("NO_FILE", a.read(it, "$.params.reason"))
        }
        a.prepare(a.body(late)).expectError(422, "PAY_SALARY_ADVANCE_NOT_ELIGIBLE").andExpect {
            assertEquals("HIRED_AFTER", a.read(it, "$.params.reason"))
        }
        a.closeMonth()
        a.prepare(a.body(closed)).expectError(422, "PAY_SALARY_ADVANCE_NOT_ELIGIBLE").andExpect {
            assertEquals("MONTH_IN_PROCESS", a.read(it, "$.params.reason"))
        }
        assertEquals(0, c.query("SELECT 1 FROM advance").size)
        assertEquals(0, c.query("SELECT 1 FROM supplier_payment").size)
        // UC-PAY-073: the same window lists nobody (the month is closed for the one with a file; the others are out).
        assertEquals(emptyList<String>(), a.treasurer.get("$SALARY_ADVANCES/eligible-employees").read<List<String>>("$.items[*].id"))
    }

    @Test
    fun `TC-PAY-073-02 the eligible employees are listed in the order of their codes`() {
        val a = Desk()
        val first = a.employee()
        val second = a.employee()
        a.employee(file = false)
        val listed = a.treasurer.get("$SALARY_ADVANCES/eligible-employees").andExpect(status().isOk)
        assertEquals(listOf(first.toString(), second.toString()), listed.read<List<String>>("$.items[*].id"))
        a.treasurer.get("$SALARY_ADVANCES/eligible-employees?date=2999-01-01").expectError(400, "QUERY_PARAM_INVALID")
        a.treasurer.get("$SALARY_ADVANCES/eligible-employees?date=mañana").expectError(400, "QUERY_PARAM_INVALID")
        a.d.reader
            .get("$SALARY_ADVANCES/eligible-employees")
            .expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-PAY-071-03 dates, validation and isolation`() {
        val a = Desk()
        val c = a.c
        val employee = a.employee()

        fun invalid(body: String) = a.prepare(body).expectError(400, "VALIDATION_FAILED")
        invalid(a.body(employee, advanceDate = c.today().plusDays(1)))
        invalid(a.body(employee, advanceDate = c.today(), discountDate = c.today().minusDays(1)))
        invalid(a.body(employee, advanceDate = c.today(), discountDate = c.today().plusDays(366)))
        invalid(a.body(employee, amount = 0))
        invalid(a.body(employee).dropLast(1) + ""","surprise":1}""")
        a.prepare(a.body(UUID.randomUUID())).expectError(400, "VALIDATION_FAILED")
        // The edge of the year is allowed.
        a.prepare(a.body(employee, discountDate = c.today().plusDays(365))).andExpect(status().isCreated)
        a.d.reader
            .post(SALARY_ADVANCES, a.body(employee), key())
            .expectError(403, "AUTH_FORBIDDEN")
        assertEquals(1, c.query("SELECT 1 FROM advance").size)
    }

    @Test
    fun `TC-PAY-071-04 the method`() {
        val a = Desk()
        val employee = a.employee()
        a.prepare(a.body(employee, method = "BANCASAT")).expectError(400, "VALIDATION_FAILED")
        a.prepare(a.body(employee, method = "TRANSFERENCIA")).expectError(400, "VALIDATION_FAILED")
        a.prepare(a.body(employee, method = "CHEQUE", reference = null)).expectError(400, "VALIDATION_FAILED")
        // A transfer needs bank details another person verified (BR-PAY-044).
        a.prepare(a.body(employee, method = "ACH", reference = null)).expectError(422, "PAY_BANK_NOT_VERIFIED")
        val ref = reference()
        val payment = a.prepared(a.body(employee, method = "CHEQUE", reference = ref))
        // The registry claims the cheque; a second advance with the same cheque is refused (BR-PAY-020).
        assertEquals(1, a.c.query("SELECT 1 FROM bank_reference WHERE document_id = ?::uuid", payment).size)
        a.prepare(a.body(a.employee(), method = "CHEQUE", reference = ref)).expectError(409, "PAY_CHEQUE_DUPLICATE")
    }

    @Test
    fun `TC-PAY-071-05 an advance is paid by its own payment alone`() {
        val a = Desk()
        val c = a.c
        val employee = a.employee()
        val payment = a.prepared(a.body(employee))
        val advance = a.advanceOf(payment)
        val generic =
            """{"employeeId":"$employee","bankAccountId":"${c.bank}","method":"CHEQUE","reference":"${reference()}",""" +
                """"paymentDate":"${c.today()}","advanceIds":["$advance"]}"""
        a.treasurer.post(EMPLOYEE_PAYMENTS, generic, key()).expectError(422, "PAY_ADVANCE_NOT_ALLOWED").andExpect {
            assertEquals("KIND", a.read(it, "$.params.reason"))
        }
        assertEquals(1, c.query("SELECT 1 FROM supplier_payment_line WHERE advance_id = ?::uuid", advance).size)
        // The database keeps a second line out of the payment and the advance out of every other document.
        a.approve(payment).andExpect(status().isOk)
        val refused =
            c.ownerError(
                "UPDATE supplier_payment SET line_count = 2 WHERE id = '$payment'",
            )
        assertNotNull(refused)
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-PAY-071-06 the same call twice is one advance, another body under the key is refused`() {
        val a = Desk()
        val employee = a.employee()
        val headers = key()
        val body = a.body(employee)
        val first = a.prepare(body, headers = headers).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(first, a.prepare(body, headers = headers).andExpect(status().isCreated).read<String>("$.id"))
        a.prepare(a.body(employee, amount = 1), headers = headers).expectError(422, "IDEMPOTENCY_KEY_REUSED")
        assertEquals(1, a.c.query("SELECT 1 FROM advance").size)
        assertEquals(1, a.c.query("SELECT 1 FROM supplier_payment").size)
    }

    @Test
    fun `TC-PAY-071-07 decide takes the advances payroll may count and refuses the others`() {
        val a = Desk()
        val c = a.c
        val employee = a.employee()
        val due = a.paid(employee)
        val notDue = a.paid(employee, discountDate = c.today().plusDays(60))
        val unconfirmed = a.transferEmployee()
        // A transfer with no reference yet is not confirmed (BR-PAY-054); its late reference (UC-PAY-072) confirms it.
        val transfer = a.transferPaid(unconfirmed)
        val pendingBank = a.advanceOf(transfer)
        val run = a.draftRun()
        val refusals = a.decide(run, descontar(due), diferir(notDue), descontar(pendingBank), descontar(UUID.randomUUID().toString()))
        // `notDue` is a deferral and is refused too: it falls after the month's end.
        val reasons = refusals.associate { it.advanceId.toString() to it.reason }
        assertEquals(SalaryAdvanceRefusalReason.NOT_DUE, reasons.getValue(notDue))
        assertEquals(SalaryAdvanceRefusalReason.NOT_CONFIRMED, reasons.getValue(pendingBank))
        assertEquals(3, refusals.size)
        val open = a.inTenant { salaryAdvances.open(listOf(employee, unconfirmed), run.first) }
        assertEquals(SalaryAdvanceDecision.DESCONTAR, open.single { it.advanceId.toString() == due }.decision)
        assertNull(open.single { it.advanceId.toString() == notDue }.decision)
        assertEquals(false, open.single { it.advanceId.toString() == pendingBank }.confirmed)
        assertEquals(1, c.query("SELECT 1 FROM salary_advance_decision WHERE status = 'VIGENTE'").size)
        assertEquals(1, a.audit(due, "salary_advance.decide").size)
        // A deferral needs its reason, and a change of mind rewrites the row; an advance left out loses its row.
        a.decide(run, diferir(due, "Mes siguiente"))
        assertEquals(
            "DIFERIR",
            c
                .query(
                    "SELECT decision FROM salary_advance_decision WHERE advance_id = ?::uuid AND status = 'VIGENTE'",
                    due,
                ).single()["decision"],
        )
        a.decide(run)
        assertEquals(0, c.query("SELECT 1 FROM salary_advance_decision WHERE status = 'VIGENTE'").size)
        assertEquals(1, c.query("SELECT 1 FROM salary_advance_decision WHERE status = 'LIBERADA'").size)
        // Another run cannot count what one already does (CLAIMED); a deferral is no claim.
        val next = a.draftRun(YearMonth.from(c.today()).plusMonths(1))
        a.decide(run, descontar(due))
        val claimed =
            a.inTenant {
                salaryAdvances.decide(
                    next.first,
                    next.second,
                    YearMonth.from(c.today()).plusMonths(1).atEndOfMonth(),
                    listOf(descontar(due)),
                    UUID.randomUUID(),
                )
            }
        assertEquals(SalaryAdvanceRefusalReason.CLAIMED, claimed.single().reason)
        assertEquals(
            run.second,
            a
                .inTenant {
                    salaryAdvances.open(listOf(employee), next.first)
                }.single { it.advanceId.toString() == due }
                .claimedByRunNumber,
        )
        assertTrue(a.decide(next, diferir(due)).isEmpty())
        // Once its reference is recorded the transfer is countable.
        a.complete(transfer, "ACH-0300").andExpect(status().isOk)
        assertTrue(a.decide(next, diferir(due), descontar(pendingBank)).isEmpty())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-PAY-071-08 release frees the decisions and offers the advances again`() {
        val a = Desk()
        val employee = a.employee()
        val first = a.paid(employee)
        val second = a.paid(employee)
        val run = a.draftRun()
        assertTrue(a.decide(run, descontar(first), diferir(second)).isEmpty())
        a.inTenant { salaryAdvances.release(run.first, UUID.randomUUID()) }
        assertEquals(0, a.c.query("SELECT 1 FROM salary_advance_decision WHERE status = 'VIGENTE'").size)
        assertEquals(2, a.c.query("SELECT 1 FROM salary_advance_decision WHERE status = 'LIBERADA'").size)
        assertEquals(2, a.audit(first, "salary_advance.release").size + a.audit(second, "salary_advance.release").size)
        assertTrue(
            a.inTenant { salaryAdvances.open(listOf(employee), run.first) }.all {
                it.decision == null &&
                    it.claimedByRunNumber == null
            },
        )
        val again = a.draftRun(YearMonth.from(a.c.today()).plusMonths(1))
        assertTrue(
            a
                .inTenant {
                    salaryAdvances.decide(
                        again.first,
                        again.second,
                        YearMonth.from(a.c.today()).plusMonths(1).atEndOfMonth(),
                        listOf(descontar(first)),
                        UUID.randomUUID(),
                    )
                }.isEmpty(),
        )
    }

    @Test
    fun `TC-PAY-071-09 settle liquidates the deducted advance and releases the deferral`() {
        val a = Desk()
        val c = a.c
        val employee = a.employee()
        val other = a.employee()
        val deducted = a.paid(employee)
        val deferred = a.paid(employee)
        val elsewhere = a.paid(other)
        val run = a.draftRun()
        assertTrue(a.decide(run, descontar(deducted), diferir(deferred), descontar(elsewhere)).isEmpty())
        val entry = UUID.fromString(c.query("SELECT id FROM journal_entry LIMIT 1").first()["id"].toString())
        val actor = c.idOf(a.treasurer)
        a.inTenant { salaryAdvances.settle(run.first, listOf(employee), entry, actor) }
        assertEquals("LIQUIDADO", a.advanceRow(deducted)["status"])
        assertEquals("PAGADO", a.advanceRow(deferred)["status"])
        assertEquals("PAGADO", a.advanceRow(elsewhere)["status"])
        assertEquals(
            "LIQUIDADA",
            c.query("SELECT status FROM salary_advance_decision WHERE advance_id = ?::uuid", deducted).single()["status"],
        )
        assertEquals(
            "LIBERADA",
            c.query("SELECT status FROM salary_advance_decision WHERE advance_id = ?::uuid", deferred).single()["status"],
        )
        assertEquals(
            "VIGENTE",
            c.query("SELECT status FROM salary_advance_decision WHERE advance_id = ?::uuid", elsewhere).single()["status"],
        )
        assertEquals(actor.toString(), a.audit(deducted, "salary_advance.settle").single()["actor_id"].toString())
        // A settled advance holds nothing and shows what payroll did with it.
        val page = a.treasurer.get("/api/v1/employee-advances?kind=SUELDO&status=LIQUIDADO")
        assertEquals("DESCONTADO", page.read<String>("$.items[0].payroll.status"))
        assertEquals(0L, page.read<Number>("$.items[0].balance").toLong())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-PAY-071-10 unsettle reopens the advance and its decision`() {
        val a = Desk()
        val c = a.c
        val employee = a.employee()
        val advance = a.paid(employee)
        val run = a.draftRun()
        a.decide(run, descontar(advance))
        val entry = UUID.fromString(c.query("SELECT id FROM journal_entry LIMIT 1").first()["id"].toString())
        val actor = c.idOf(a.treasurer)
        a.inTenant { salaryAdvances.settle(run.first, listOf(employee), entry, actor) }
        a.inTenant { salaryAdvances.unsettle(entry, actor) }
        assertEquals("PAGADO", a.advanceRow(advance)["status"])
        assertEquals(
            "VIGENTE",
            c.query("SELECT status FROM salary_advance_decision WHERE advance_id = ?::uuid", advance).single()["status"],
        )
        assertEquals(actor.toString(), a.audit(advance, "salary_advance.unsettle").single()["actor_id"].toString())
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-PAY-071-11 the database refuses a second claim and the rows it keeps`() {
        val a = Desk()
        val c = a.c
        val employee = a.employee()
        val advance = a.paid(employee)
        val run = a.draftRun()
        val next = a.draftRun(YearMonth.from(c.today()).plusMonths(1))
        a.decide(run, descontar(advance))
        val user = c.idOf(a.treasurer)

        fun insert(run: Pair<UUID, String>) =
            "INSERT INTO salary_advance_decision (id, tenant_id, advance_id, payroll_run_id, run_number, decision, decided_by, " +
                "decided_at, " +
                "created_by) VALUES (gen_random_uuid(), '${c.tenant}', '$advance', '${run.first}', '${run.second}', 'DESCONTAR', '$user', now(), '$user')"

        val message = c.ownerError(insert(next))
        assertNotNull(message)
        assertTrue(message!!.contains("salary_advance_decision_claim_uq"), message)
        // A decision is taken in a draft run under its own number, on a paid advance.
        val other = a.paid(a.employee())
        val wrongNumber = c.ownerError(insert(next.first to "NOM-2026-999999").replace("'$advance'", "'$other'"))
        assertNotNull(wrongNumber)
        val closing = a.closeMonth(YearMonth.from(c.today()).plusMonths(2))
        val notDraft = c.ownerError(insert(closing).replace("'$advance'", "'$other'"))
        assertNotNull(notDraft)
        // A decision is taken on a paid salary advance in a draft run, never deleted.
        assertTrue(c.ownerError("DELETE FROM salary_advance_decision")!!.isNotEmpty())
        assertNotNull(c.ownerError("UPDATE salary_advance_decision SET payroll_run_id = '${next.first}'"))
        // A DESCONTAR decision keeps the advance paid and its payment's reference as it was.
        assertNotNull(c.ownerError("UPDATE advance SET status = 'PENDIENTE_PAGO', version = version + 1 WHERE id = '$advance'"))
        // A live decision changes in a draft run only: once the run leaves its draft the decision stays as it was.
        val change =
            "UPDATE salary_advance_decision SET decision = 'DIFERIR', reason = 'Se descuenta el mes próximo', version = version + 1 " +
                "WHERE advance_id = '$advance'"
        a.leaveDraft(run.first)
        val frozen = c.ownerError(change)
        assertTrue(frozen?.contains("a live decision is changed in a draft run only") == true, frozen)
        assertEquals(
            "DESCONTAR",
            c.query("SELECT decision FROM salary_advance_decision WHERE advance_id = ?::uuid", advance).single()["decision"],
        )
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-PAY-071-13 the employee paid neither prepares nor approves their own advance`() {
        val a = Desk()
        val c = a.c
        val own = a.employee(user = c.idOf(a.treasurer))
        a.prepare(a.body(own)).expectError(422, "PAY_SALARY_ADVANCE_OWN")
        assertEquals(0, c.query("SELECT 1 FROM advance").size)
        // The employee linked to the approver: another person prepares it, the approver cannot approve it.
        val theirs = a.employee(user = c.idOf(a.approver))
        val payment = a.prepared(a.body(theirs))
        a.approve(payment).expectError(422, "PAY_SALARY_ADVANCE_OWN")
        assertEquals("PENDIENTE_APROBACION", a.treasurer.get("$EMPLOYEE_PAYMENTS/$payment").read<String>("$.status"))
        assertEquals("PENDIENTE_PAGO", a.advanceRow(a.advanceOf(payment))["status"])
    }

    @Test
    fun `TC-PAY-072-01 the reference of a posted transfer is completed and changed`() {
        val a = Desk()
        val c = a.c
        val payment = a.transferPaid(a.transferEmployee())
        assertNull(c.query("SELECT reference FROM supplier_payment WHERE id = ?::uuid", payment).single()["reference"])
        val completer = a.completer()
        a.complete(payment, "ACH-0001", completer).andExpect(status().isOk).andExpect(jsonPath("$.reference").value("ACH-0001"))
        a.complete(payment, "ACH-0002", completer).andExpect(status().isOk)
        val row = c.query("SELECT reference, reference_set_by FROM supplier_payment WHERE id = ?::uuid", payment).single()
        assertEquals("ACH-0002", row["reference"])
        assertEquals(c.idOf(completer).toString(), row["reference_set_by"].toString())
        // The registry holds the new reference only; each change is one audit event (BR-TRE-018).
        assertEquals(
            listOf("ACH-0002"),
            c.query("SELECT reference_key FROM bank_reference WHERE document_id = ?::uuid AND released_at IS NULL", payment).map {
                it["reference_key"]
            },
        )
        assertEquals(2, a.audit(payment, "supplier_payment.reference").size)
        // The advance is offered to payroll once its reference is recorded (BR-PAY-054).
        assertEquals(true, a.treasurer.get("/api/v1/employee-advances/${a.advanceOf(payment)}").read<Boolean>("$.confirmed"))
        // A cheque has none, a stale version is refused, the permission and the body are checked first.
        val cheque = a.prepared(a.body(a.employee()))
        a.approve(cheque).andExpect(status().isOk)
        a.complete(cheque, "ACH-0003", completer).expectError(422, "PAY_REFERENCE_METHOD")
        a.complete(payment, "ACH-0004", completer, version = 1).expectError(412, "VERSION_CONFLICT")
        completer.patch("$EMPLOYEE_PAYMENTS/$payment/bank-reference", """{"reference":"ACH-0005"}""").expectError(428, "VERSION_REQUIRED")
        a.complete(payment, "has/\n", completer).andExpect(status().isBadRequest)
        a.complete(payment, "ACH-0006", a.treasurer).expectError(403, "AUTH_FORBIDDEN")
        a.complete(payment, "ACH-0007", a.d.person("payment_reference.update")).expectError(403, "AUTH_FORBIDDEN")
        a.complete(UUID.randomUUID().toString(), "ACH-0008", completer, version = 1).expectError(404, "RESOURCE_NOT_FOUND")
        // A second payment cannot take the same reference on the same bank account (BR-TRE-018).
        val other = a.transferPaid(a.transferEmployee())
        a.complete(other, "ACH-0002", completer).expectError(409, "TRE_REFERENCE_DUPLICATE")
    }

    @Test
    fun `TC-PAY-072-02 the reference is frozen once the payment's entry is matched`() {
        val a = Desk()
        val c = a.c
        val payment = a.transferPaid(a.transferEmployee())
        a.complete(payment, "ACH-0100").andExpect(status().isOk)
        val entry = c.query("SELECT entry_id FROM supplier_payment WHERE id = ?::uuid", payment).single()["entry_id"]
        val statement = UUID.randomUUID()
        val match = UUID.randomUUID()
        val today = c.today()
        c.owner(
            "ALTER TABLE bank_statement DISABLE TRIGGER USER",
            "INSERT INTO bank_statement (id, tenant_id, bank_account_id, year, month, is_first, opening_balance) " +
                "VALUES ('$statement', '${c.tenant}', '${c.bank}', ${today.year}, ${today.monthValue}, true, 0)",
            "ALTER TABLE bank_statement ENABLE TRIGGER USER",
            "ALTER TABLE bank_match DISABLE TRIGGER USER",
            "ALTER TABLE bank_match_item DISABLE TRIGGER USER",
            "INSERT INTO bank_match (id, tenant_id, statement_id, total, line_count, item_count, created_by, updated_by) " +
                "VALUES ('$match', '${c.tenant}', '$statement', -250000, 1, 1, gen_random_uuid(), gen_random_uuid())",
            "INSERT INTO bank_match_item (id, tenant_id, match_id, entry_id, line_no, amount, entry_date) " +
                "VALUES (gen_random_uuid(), '${c.tenant}', '$match', '$entry', 2, -250000, '$today')",
            "ALTER TABLE bank_match ENABLE TRIGGER USER",
            "ALTER TABLE bank_match_item ENABLE TRIGGER USER",
        )
        val before = a.version(payment)
        a.complete(payment, "ACH-0101").expectError(409, "PAY_REFERENCE_FROZEN").also {
            assertEquals("RECONCILED", it.read<String>("$.params.reason"))
        }
        assertEquals(before, a.version(payment))
        assertEquals("ACH-0100", c.query("SELECT reference FROM supplier_payment WHERE id = ?::uuid", payment).single()["reference"])
    }

    @Test
    fun `TC-PAY-072-03 the reference is frozen while payroll counts the advance`() {
        val a = Desk()
        val c = a.c
        val payment = a.transferPaid(a.transferEmployee())
        a.complete(payment, "ACH-0200").andExpect(status().isOk)
        val advance = a.advanceOf(payment)
        val run = a.draftRun()
        a.decide(run, descontar(advance))
        a.complete(payment, "ACH-0201").expectError(409, "PAY_REFERENCE_FROZEN").also {
            assertEquals("PAYROLL", it.read<String>("$.params.reason"))
            assertEquals(run.second, it.read<String>("$.params.document"))
        }
        assertEquals("ACH-0200", c.query("SELECT reference FROM supplier_payment WHERE id = ?::uuid", payment).single()["reference"])
        // Allowed again once the decision is released (BR-PAY-054).
        a.inTenant { salaryAdvances.release(run.first, a.grantor) }
        a.complete(payment, "ACH-0202").andExpect(status().isOk)
    }

    @Test
    fun `TC-PAY-062-03 the approval asks the window again`() {
        val a = Desk()
        val employee = a.employee()
        val payment = a.prepared(a.body(employee))
        // The month's closing run leaves its draft while the payment waits: the approval refuses, the payment stays pending.
        a.closeMonth()
        a.approve(payment).expectError(422, "PAY_SALARY_ADVANCE_NOT_ELIGIBLE").andExpect {
            assertEquals("MONTH_IN_PROCESS", a.read(it, "$.params.reason"))
        }
        assertEquals("PENDIENTE_APROBACION", a.treasurer.get("$EMPLOYEE_PAYMENTS/$payment").read<String>("$.status"))
        assertEquals("PENDIENTE_PAGO", a.advanceRow(a.advanceOf(payment))["status"])
    }

    @Test
    fun `TC-PAY-063-03 a rejected payment cancels its salary advance`() {
        val a = Desk()
        val employee = a.employee()
        val payment = a.prepared(a.body(employee))
        val advance = a.advanceOf(payment)
        a.approver
            .post("$EMPLOYEE_PAYMENTS/$payment/reject", """{"reason":"Monto no autorizado"}""", ifMatch(a.version(payment)))
            .andExpect(status().isOk)
        val row = a.advanceRow(advance)
        assertEquals("CANCELADO", row["status"])
        assertEquals("Monto no autorizado", row["cancel_reason"])
        assertEquals(1, a.audit(advance, "advance.cancel").size)
        assertEquals(emptyList<Map<String, Any?>>(), a.c.drift())
    }

    @Test
    fun `TC-PAY-071-14 a paid salary advance is outside the run advance book`() {
        val a = Desk()
        a.paid(a.employee())
        val month = YearMonth.from(a.c.today())
        val ledger = a.hr.get("/api/v1/payroll/advances?month=$month")
        assertEquals(0, ledger.read<List<Any?>>("$.employees").size)
        assertEquals(0, ledger.read<List<Any?>>("$.accounts").size)
        assertEquals(emptyList<Map<String, Any?>>(), a.c.drift())
    }

    @Test
    fun `TC-PAY-071-15 a salary advance is applied by no expense report, no supplier invoice and refunded by no one`() {
        val a = Desk()
        val c = a.c
        val advance = a.paid(a.employee())
        // An expense report settles an employee's advance of kind EMPLEADO only (BR-PAY-053).
        val reporter = a.d.person(ADV_READ, "expense_report.create")
        val line =
            """{"description":"Combustible","documentRef":"F-1","documentDate":"${c.today()}","accountId":"${c.account(
                Codes.EXPENSE,
            )}",""" +
                """"branchId":"${c.b1}","amount":10000}"""
        reporter
            .post("/api/v1/expense-reports", """{"advanceId":"$advance","reportDate":"${c.today()}","lines":[$line]}""", key())
            .expectError(422, "PAY_ADVANCE_NOT_ALLOWED")
            .andExpect(jsonPath("$.params.reason").value("KIND"))
        assertEquals(0, c.query("SELECT 1 FROM expense_report").size)
        // A supplier's invoice applies no salary advance: payroll alone recovers it.
        c
            .record(c.body(extra = """"advanceId":"$advance""""))
            .expectError(422, "PAY_ADVANCE_NOT_ALLOWED")
            .andExpect(jsonPath("$.params.reason").value("KIND"))
        assertEquals(0, c.query("SELECT 1 FROM supplier_invoice").size)
        // A refund of an employee's advance is no refund of a supplier's: refused whatever its kind is among the employees'.
        val refunder = a.d.person(ADV_READ, "advance_refund.create")
        refunder
            .post(
                "/api/v1/advance-refunds",
                """{"advanceId":"$advance","bankAccountId":"${c.bank}","amount":10000,"reference":"${reference()}"}""",
                key(),
            ).expectError(422, "PAY_ADVANCE_NOT_ALLOWED")
            .andExpect(jsonPath("$.params.reason").value("KIND"))
        assertEquals(0, c.query("SELECT 1 FROM advance_refund").size)
        assertEquals("PAGADO", a.advanceRow(advance)["status"])
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    /** BR-APR-008: the list and the page of the payments to employees mark the payment the session prepared (UC-PAY-069). */
    @Test
    fun `TC-PAY-069-03 barred marks the payments the session prepared and still refuses them`() {
        val a = Desk()
        val employee = a.employee()
        val both = a.d.person(PAY_READ, PAY_PREPARE, PAY_APPROVE, PAY_VOID, ADV_READ)
        val payment = a.prepare(a.body(employee), by = both).andExpect(status().isCreated).read<String>("$.id")
        val role = { by: TestClient ->
            by.get(EMPLOYEE_PAYMENTS).read<List<String?>>("$.items[?(@.id == '$payment')].barred.role").singleOrNull()
        }

        assertEquals("SUBMITTER", role(both))
        assertNull(role(a.approver), "another approver may decide it")
        assertNull(role(a.treasurer), "no approving code: the permission's reason, not this field's")
        assertEquals("SUBMITTER", both.get("$EMPLOYEE_PAYMENTS/$payment").read<String>("$.barred.role"))
        a.approve(payment, by = both).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        a.approve(payment).andExpect(status().isOk)
        assertNull(role(both), "an approved payment waits for nothing")
    }

    @Test
    fun `TC-PAY-071-16 whoever prepared a salary advance's payment neither approves nor voids it, whatever they may do`() {
        val a = Desk()
        val c = a.c
        val employee = a.employee()
        // One person with every permission of the payment (as ADMIN has): they prepare, and are refused the approval and, later, the void.
        val both = a.d.person(PAY_READ, PAY_PREPARE, PAY_APPROVE, PAY_VOID, ADV_READ)
        val payment = a.prepare(a.body(employee), by = both).andExpect(status().isCreated).read<String>("$.id")
        a.approve(payment, by = both).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals("PENDIENTE_APROBACION", a.treasurer.get("$EMPLOYEE_PAYMENTS/$payment").read<String>("$.status"))
        assertEquals("PENDIENTE_PAGO", a.advanceRow(a.advanceOf(payment))["status"])
        // Another person approves; the preparer's void is refused, and the database holds the same line for every writer.
        a.approve(payment).andExpect(status().isOk)
        val advance = a.advanceOf(payment)
        both
            .post("$EMPLOYEE_PAYMENTS/$payment/void", """{"reason":"Error de monto"}""", ifMatch(a.version(payment)))
            .expectError(422, "JRN_VOID_BY_AUTHOR")
        assertEquals("CONTABILIZADO", a.treasurer.get("$EMPLOYEE_PAYMENTS/$payment").read<String>("$.status"))
        assertEquals("PAGADO", a.advanceRow(advance)["status"])
        val message =
            c.ownerError(
                "UPDATE supplier_payment SET status = 'ANULADO', void_reason = 'Error de monto', voided_at = now(), " +
                    "voided_by = created_by, version = version + 1 WHERE id = '$payment'",
            )
        assertTrue(message?.contains("whoever prepared a payment cannot void it") == true, message)
        assertEquals("CONTABILIZADO", a.treasurer.get("$EMPLOYEE_PAYMENTS/$payment").read<String>("$.status"))
        // The approver, who is not its preparer, voids it, and the advance is cancelled.
        a.approver
            .post("$EMPLOYEE_PAYMENTS/$payment/void", """{"reason":"Error de monto"}""", ifMatch(a.version(payment)))
            .andExpect(status().isOk)
        assertEquals("CANCELADO", a.advanceRow(advance)["status"])
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-PAY-071-17 a paid salary advance and a run's advance on one account both reconcile with the books`() {
        val a = Desk()
        val c = a.c
        listOf(
            "PAYROLL_SALARIES" to "612010101",
            "PAYROLL_SEVERANCE" to "612010103",
            "PAYROLL_VACATION" to "612010104",
            "PAYROLL_AGUINALDO" to "612010105",
            "PAYROLL_BONO14" to "612010106",
            "PAYROLL_INCENTIVE_BONUS" to "612010107",
            "PAYROLL_EMPLOYER_CONTRIBUTIONS" to "612010108",
            "SALARIES_PAYABLE" to "211030101",
            "IGSS_EMPLOYEE_PAYABLE" to "211020103",
            "IGSS_EMPLOYER_PAYABLE" to "211020104",
            "IRTRA_PAYABLE" to "211020102",
            "ISR_SALARIES_WITHHELD" to "211020203",
            "PROVISION_AGUINALDO" to "231010201",
            "PROVISION_BONO14" to "231010202",
            "PROVISION_SEVERANCE" to "231010203",
            "PROVISION_VACATION" to "231010204",
            "PAYROLL_ADVANCES" to "112040102",
        ).forEach { (role, code) -> c.role(role, code) }
        val runs = "/api/v1/payroll/runs"
        val periods = "/api/v1/payroll/periods"
        val preparer =
            a.d.person("payroll.read", "payroll.employee", "payroll.attendance", "payroll.prepare", "payroll.review", "payroll.approve")
        val validator = a.d.person("payroll.validate", "payroll.read")
        val reviewer = a.d.person("payroll.review", "payroll.read")
        val payrollApprover = a.d.person("payroll.approve", "payroll.read")
        val payer = a.d.person("payroll.pay", "payroll.read")
        val verifier = a.d.person("employee.verify", "employee.read")

        // One employee, with a labour file on a pair of cost centre and business line: the extraordinary advance, then the run's.
        val partner = a.employee(file = false)
        a.hr
            .post(
                "/api/v1/payroll/employees",
                """{"employeeId":"$partner","employeeCode":"TR-1","scheme":"SALARIO_FIJO","frequency":"MENSUAL_ANTICIPO",""" +
                    """"restWeekday":7,"position":"Puesto demo","hireDate":"2026-02-01","workCentre":"CE1",""" +
                    """"activity":"NO_AGRICOLA","branchId":"${c.b1}",""" +
                    """"costCentreId":"${TestDimensions.costCenter(c.tenant, "71")}",""" +
                    """"businessLineId":"${TestDimensions.businessLine(c.tenant, "72")}","monthlySalary":400228}""",
                key(),
            ).andExpect(status().isCreated)
        val salary = a.paid(partner, amount = 250_000)
        val account = c.account(ADVANCES_ACCOUNT)

        fun version(run: String): Map<String, String> = mapOf("If-Match" to "\"${preparer.get("$runs/$run").read<Int>("$.version")}\"")

        fun act(
            run: String,
            action: String,
            by: TestClient,
        ) = by.post("$runs/$run/$action", OperatorCheckBody.of(by, run, action), version(run)).andExpect(status().isOk)

        fun period(kind: String): String =
            preparer.post(periods, """{"kind":"$kind","month":"2026-11"}""", key()).andExpect(status().is2xxSuccessful).read("$.id")

        fun pay(run: String) =
            payer.post(
                "$runs/$run/payment",
                """{"bankAccountId":"${c.bank}","date":"${c.today()}","lotId":"${
                    c
                        .query("SELECT id FROM payroll_lot WHERE run_id = ?::uuid AND status = 'POR_PAGAR' ORDER BY sequence LIMIT 1", run)
                        .first()["id"]
                }","transferReference":"TRF-${run.takeLast(12)}","cheques":[]}""",
                key(),
            )

        // BR-PRL-076: a run is prepared on a confirmed "Control de personal" of its fortnight, each kind answered truthfully, then confirmed.
        fun confirmControl(
            period: String,
            frequency: String,
        ) {
            val path = "$periods/$period/personnel-control"

            fun view(): String =
                preparer
                    .get(path, "frequency" to frequency)
                    .andExpect(status().isOk)
                    .andReturn()
                    .response.contentAsString
            for (kind in listOf("ALTA", "BAJA", "SUSPENSION")) {
                val seen = JsonPath.read<List<String>>(view(), "$.declarations[?(@.kind=='$kind')].seen").single()
                val answer = JsonPath.read<List<Any>>(view(), "$.movements[?(@.kind=='$kind')]").isNotEmpty()
                preparer
                    .put("$path/declarations/$kind", """{"frequency":"$frequency","answer":$answer,"seen":"$seen"}""")
                    .andExpect(status().isOk)
            }
            val roster = JsonPath.read<String>(view(), "$.rosterFingerprint")
            preparer.post("$path/confirm", """{"frequency":"$frequency","seen":"$roster"}""").andExpect(status().isOk)
        }

        val verified = verifier.get("/api/v1/employees/$partner").read<Int>("$.version")
        verifier.post("/api/v1/employees/$partner/verify-bank", null, mapOf("If-Match" to "\"$verified\"")).andExpect(status().isOk)
        // The run's advance of the fortnight, its cut on the account the salary advance debited too.
        val q1 = period("Q1")
        confirmControl(q1, "MENSUAL_ANTICIPO")
        val advance =
            preparer
                .post(runs, """{"periodId":"$q1","kind":"ANTICIPO","frequency":"MENSUAL_ANTICIPO"}""", key())
                .andExpect(status().isCreated)
                .read<String>("$.id")
        preparer
            .put(
                "$runs/$advance/advance-rules",
                """{"generalRateBp":5000,"rules":[],"advanceAccountId":"$account","bankAccountId":"${c.bank}","excessConfirmed":true,""" +
                    """"zeroConfirmed":false,"monthConfirmed":true}""",
                version(advance)["If-Match"],
            ).andExpect(status().isOk)
        act(advance, "load-confirmation", preparer)
        act(advance, "submit", preparer)
        act(advance, "review", reviewer)
        act(advance, "approve", payrollApprover)
        pay(advance).andExpect(status().isCreated)
        // The month's settlement nets it: its payment asks the books, whose account holds the salary advance's entry as well.
        val month = period("MES")
        val validations = preparer.get("$periods/$month/attendance").read<Int>("$.period.version")
        validator.post("$periods/$month/validate", null, mapOf("If-Match" to "\"$validations\"")).andExpect(status().isOk)
        confirmControl(month, "MENSUAL_ANTICIPO")
        val settlement =
            preparer
                .post(runs, """{"periodId":"$month","kind":"ORDINARIA","frequency":"MENSUAL_ANTICIPO"}""", key())
                .andExpect(status().isCreated)
                .read<String>("$.id")
        act(settlement, "submit", preparer)
        act(settlement, "review", reviewer)
        act(settlement, "approve", payrollApprover)
        val settled = pay(settlement)
        assertEquals(201, settled.andReturn().response.status, settled.andReturn().response.contentAsString)
        val ledger = preparer.get("/api/v1/payroll/advances?month=2026-11").andExpect(status().isOk)
        assertEquals(1, ledger.read<List<Any?>>("$.accounts").size)
        assertEquals(ADVANCES_ACCOUNT, ledger.read<String>("$.accounts[0].accountCode"))
        assertEquals(true, ledger.read<Boolean>("$.accounts[0].reconciled"))
        // The account holds more than payroll's own figure, by exactly the salary advance, and nothing was refused for it.
        val posted =
            c
                .query(
                    "SELECT coalesce(sum(l.debit - l.credit), 0) AS n FROM journal_entry_line l " +
                        "JOIN journal_entry e ON e.id = l.entry_id " +
                        "WHERE l.account_id = ?::uuid AND e.status = 'POSTED'",
                    account.toString(),
                ).single()["n"]
                .toString()
                .toLong()
        assertEquals(ledger.read<Number>("$.accounts[0].balance").toLong() + 250_000L, posted)
        assertEquals("PAGADO", a.advanceRow(salary)["status"])
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-PAY-064-02 the void is refused while payroll counts the advance and cancels it afterwards`() {
        val a = Desk()
        val c = a.c
        val employee = a.employee()
        val advance = a.paid(employee)
        val payment =
            c
                .query(
                    "SELECT payment_id FROM supplier_payment_line WHERE advance_id = ?::uuid",
                    advance,
                ).single()["payment_id"]
                .toString()
        val run = a.draftRun()
        a.decide(run, descontar(advance))
        a.approver
            .post("$EMPLOYEE_PAYMENTS/$payment/void", """{"reason":"Error de monto"}""", ifMatch(a.version(payment)))
            .expectError(409, "PAY_ADVANCE_IN_USE")
            .andExpect { assertEquals(run.second, a.read(it, "$.params.document")) }
        assertEquals("CONTABILIZADO", a.treasurer.get("$EMPLOYEE_PAYMENTS/$payment").read<String>("$.status"))
        // A deferral is no claim: it is released with the void, which cancels the advance with the void's reason.
        a.decide(run, diferir(advance))
        a.approver
            .post("$EMPLOYEE_PAYMENTS/$payment/void", """{"reason":"Error de monto"}""", ifMatch(a.version(payment)))
            .andExpect(status().isOk)
        val row = a.advanceRow(advance)
        assertEquals("CANCELADO", row["status"])
        assertEquals("Error de monto", row["cancel_reason"])
        assertEquals(
            "LIBERADA",
            c.query("SELECT status FROM salary_advance_decision WHERE advance_id = ?::uuid", advance).single()["status"],
        )
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    private fun <T> Desk.read(
        result: org.springframework.test.web.servlet.MvcResult,
        path: String,
    ): T =
        com.jayway.jsonpath.JsonPath
            .read(result.response.contentAsString, path)

    private companion object {
        const val SALARY_ADVANCES = "/api/v1/salary-advances"
        const val EMPLOYEE_PAYMENTS = "/api/v1/employee-payments"
        const val ADV_READ = "advance.read"
        const val ADVANCES_ACCOUNT = "112040105"
    }
}
