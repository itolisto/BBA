package com.bbacore.purchasing.pay

import com.bbacore.payroll.api.SalaryAdvanceChoice
import com.bbacore.payroll.api.SalaryAdvanceDecision
import com.bbacore.payroll.api.SalaryAdvances
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.purchasing.pur.expectError
import com.bbacore.purchasing.pur.key
import com.bbacore.purchasing.pur.read
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * UC-PRL-088 (the salary advances), UC-PRL-090, UC-PRL-021 E14, UC-PRL-022 E15 (T-PRL-RUN RUN-4; BR-PRL-059; `payroll.api.SalaryAdvances`): the
 * settlement of a month decides on a paid salary advance through the real implementation, so this test sits in `purchasing`, which owns the
 * advance, the payment and the decision rows (the edge `purchasing -> payroll`). Labour files and runs go through payroll's API. Every person is
 * invented.
 */
class RunSalaryAdvanceApiTest : AbstractApiTest() {
    @Autowired private lateinit var salaryAdvances: SalaryAdvances

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private inner class Desk {
        val d: PaymentDesk
        val c: PayCompany

        init {
            val signer = { tenant: UUID, permissions: Array<out String> -> signedIn(tenant, *permissions) }
            d = PaymentDesk(PayCompany(clock, signer), signer)
            c = d.c
            c.role("ADVANCES", ADVANCES_ACCOUNT)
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
        }

        val treasurer: TestClient by lazy { d.person(PAY_READ, PAY_PREPARE, ADV_READ) }
        val approver: TestClient by lazy { d.person(PAY_READ, PAY_APPROVE, PAY_VOID, ADV_READ) }
        val hr: TestClient by lazy { d.person("payroll.read", "payroll.employee") }
        val grantor: UUID by lazy { c.idOf(treasurer) }
        val preparer: TestClient by lazy {
            d.person("payroll.read", "payroll.employee", "payroll.attendance", "payroll.prepare", "payroll.review", "payroll.approve")
        }
        val reader: TestClient by lazy { d.person("payroll.read") }
        val validator: TestClient by lazy { d.person("payroll.validate", "payroll.read") }
        val reviewer: TestClient by lazy { d.person("payroll.review", "payroll.read") }
        val payrollApprover: TestClient by lazy { d.person("payroll.approve", "payroll.read") }
        val payer: TestClient by lazy { d.person("payroll.pay", "payroll.read") }
        val verifier: TestClient by lazy { d.person("employee.verify", "employee.read") }
        private var codes = 0

        val month: YearMonth = YearMonth.from(c.today())

        private val costCentre: UUID by lazy { TestDimensions.costCenter(c.tenant, "71") }
        private val businessLine: UUID by lazy { TestDimensions.businessLine(c.tenant, "72") }

        /** A partners employee with a monthly labour file (its code [code]) on a pair of cost centre and business line: the two ids. */
        fun employee(
            code: String,
            frequency: String = "MENSUAL",
        ): Pair<UUID, String> {
            val id = UUID.randomUUID()
            val n = ++codes
            c.owner(
                "INSERT INTO employee (id, tenant_id, code, name, cui, bank_name, bank_account_type, bank_account_number, status, " +
                    "created_by, updated_by) VALUES ('$id', '${c.tenant}', 'EMP-2026-%06d', 'Empleado demo $n', '%d', 'Banco', "
                        .format(n, 4_500_000_000_000L + n) +
                    "'AHORRO', '12345$n', 'ACTIVO', '$grantor', '$grantor')",
            )
            val file =
                hr
                    .post(
                        "/api/v1/payroll/employees",
                        """{"employeeId":"$id","employeeCode":"$code","scheme":"SALARIO_FIJO","frequency":"$frequency",""" +
                            """"restWeekday":7,"position":"Puesto demo","hireDate":"2026-02-01","workCentre":"CE1",""" +
                            """"activity":"NO_AGRICOLA","branchId":"${c.b1}",""" +
                            """"costCentreId":"$costCentre","businessLineId":"$businessLine","monthlySalary":400228}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            val verified = verifier.get("/api/v1/employees/$id").read<Int>("$.version")
            verifier.post("/api/v1/employees/$id/verify-bank", null, mapOf("If-Match" to "\"$verified\"")).andExpect(status().isOk)
            return id to file
        }

        fun advanceBody(
            employee: UUID,
            amount: Long,
            discountDate: LocalDate,
        ): String =
            """{"employeeId":"$employee","branchId":"${c.b1}","bankAccountId":"${c.bank}","method":"CHEQUE","reference":"${reference()}",""" +
                """"advanceDate":"${c.today()}","discountDate":"$discountDate","amount":$amount}"""

        /** A salary advance paid by a cheque another person approved: its id. */
        fun paid(
            employee: UUID,
            amount: Long,
            discountDate: LocalDate = c.today(),
        ): String {
            val payment =
                treasurer
                    .post(SALARY_ADVANCES, advanceBody(employee, amount, discountDate), key())
                    .andExpect(status().isCreated)
                    .read<String>("$.id")
            val version = treasurer.get("$EMPLOYEE_PAYMENTS/$payment").read<Number>("$.version").toLong()
            approver.post("$EMPLOYEE_PAYMENTS/$payment/approve", null, mapOf("If-Match" to "\"$version\"")).andExpect(status().isOk)
            return c.query("SELECT advance_id FROM supplier_payment_line WHERE payment_id = ?::uuid", payment).single()["advance_id"].toString()
        }

        fun row(
            table: String,
            id: String,
        ): Map<String, Any?> = c.query("SELECT * FROM $table WHERE id = ?::uuid", id).single()

        private fun version(run: String): Map<String, String> = mapOf("If-Match" to "\"${preparer.get("$RUNS/$run").read<Int>("$.version")}\"")

        fun act(
            run: String,
            action: String,
            by: TestClient = preparer,
        ): ResultActions = by.post("$RUNS/$run/$action", null, version(run))

        private fun period(kind: String): String =
            preparer.post(PERIODS, """{"kind":"$kind","month":"$month"}""", key()).andExpect(status().is2xxSuccessful).read("$.id")

        /** BR-PRL-076: a run is prepared on a confirmed "Control de personal" of its fortnight, each kind answered truthfully, then confirmed. */
        private fun confirmControl(
            period: String,
            frequency: String,
        ) {
            val path = "$PERIODS/$period/personnel-control"

            fun view(): String = preparer.get(path, "frequency" to frequency).andExpect(status().isOk).andReturn().response.contentAsString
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

        /** The month's settlement of the monthly files, prepared on a validated period and a confirmed control: its id. */
        fun settlement(frequency: String = "MENSUAL"): String {
            val period = period("MES")
            val validations = preparer.get("$PERIODS/$period/attendance").read<Int>("$.period.version")
            validator.post("$PERIODS/$period/validate", null, mapOf("If-Match" to "\"$validations\"")).andExpect(status().isOk)
            confirmControl(period, frequency)
            return preparer
                .post(RUNS, """{"periodId":"$period","kind":"ORDINARIA","frequency":"$frequency"}""", key())
                .andExpect(status().isCreated)
                .read("$.id")
        }

        /** The month's advance run of the `MENSUAL_ANTICIPO` files, cut on [account], approved and paid (the way UC-PRL-081 does). */
        fun paidAdvanceRun(account: UUID) {
            val q1 = period("Q1")
            confirmControl(q1, "MENSUAL_ANTICIPO")
            val advance =
                preparer
                    .post(RUNS, """{"periodId":"$q1","kind":"ANTICIPO","frequency":"MENSUAL_ANTICIPO"}""", key())
                    .andExpect(status().isCreated)
                    .read<String>("$.id")
            preparer
                .put(
                    "$RUNS/$advance/advance-rules",
                    """{"generalRateBp":5000,"rules":[],"advanceAccountId":"$account","bankAccountId":"${c.bank}","excessConfirmed":true,""" +
                        """"zeroConfirmed":false,"monthConfirmed":true}""",
                    "\"${preparer.get("$RUNS/$advance").read<Int>("$.version")}\"",
                ).andExpect(status().isOk)
            act(advance, "load-confirmation").andExpect(status().isOk)
            act(advance, "submit").andExpect(status().isOk)
            act(advance, "review", reviewer).andExpect(status().isOk)
            act(advance, "approve", payrollApprover).andExpect(status().isOk)
            pay(advance).andExpect(status().isCreated)
        }

        fun deduct(
            run: String,
            file: String,
            body: String,
            by: TestClient = preparer,
        ): ResultActions = by.put("$RUNS/$run/deductions/$file", body, "\"${by.get("$RUNS/$run").read<Int>("$.version")}\"")

        fun lines(
            run: String,
            code: String,
        ): List<Map<String, Any?>> =
            c.query(
                "SELECT l.concept, l.amount, l.salary_advance_id, l.salary_advance_number, l.salary_advance_account_id FROM payroll_run_line l " +
                    "JOIN payroll_employee f ON f.id = l.payroll_employee_id WHERE l.run_id = ?::uuid AND f.employee_code = ? ORDER BY l.line_no",
                run,
                code,
            )

        fun pay(run: String): ResultActions =
            payer.post(
                "$RUNS/$run/payment",
                """{"bankAccountId":"${c.bank}","date":"${month.atEndOfMonth()}","lotId":"${
                    c
                        .query("SELECT id FROM payroll_lot WHERE run_id = ?::uuid AND status = 'POR_PAGAR' ORDER BY sequence LIMIT 1", run)
                        .first()["id"]
                }","transferReference":"TRF-${run.takeLast(12)}","cheques":[]}""",
                key(),
            )

        fun <T> inTenant(block: () -> T): T = tenantTransaction.execute(c.tenant) { block() }

        fun decisions(run: String): List<Map<String, Any?>> =
            c.query(
                "SELECT a.number, d.decision, d.status FROM salary_advance_decision d JOIN advance a ON a.id = d.advance_id " +
                    "WHERE d.payroll_run_id = ?::uuid ORDER BY a.number, d.created_at",
                run,
            )
    }

    private fun descontar(advance: String) = """{"advanceId":"$advance","decision":"DESCONTAR"}"""

    private fun diferir(
        advance: String,
        reason: String = "Se descuenta el mes próximo",
    ) = """{"advanceId":"$advance","decision":"DIFERIR","reason":"$reason"}"""

    private fun advances(vararg items: String) = """{"advances":[${items.joinToString(",")}]}"""

    @Test
    fun `TC-PRL-090-01 the open advances with their decision, TC-PRL-088-09 discounted, deferred, refused`() {
        val a = Desk()
        val c = a.c
        val (partner1, file1) = a.employee("RS-1")
        val (partner2, file2) = a.employee("RS-2")
        val first = a.paid(partner1, 250_000)
        val second = a.paid(partner1, 100_000)
        val future = a.paid(partner1, 50_000, discountDate = c.today().plusDays(60))
        val other = a.paid(partner2, 70_000)
        val run = a.settlement()
        val listed = a.preparer.get("$RUNS/$run/salary-advances").andExpect(status().isOk)
        assertEquals(listOf("RS-1", "RS-2"), listed.read<List<String>>("$.items[*].code"))
        // The advance that falls after the month's end is not due (UC-PRL-090 lists the confirmed ones due by the month's end).
        assertEquals(2, listed.read<List<Any?>>("$.items[0].advances").size)
        assertEquals(listOf(first, second), listed.read<List<String>>("$.items[0].advances[*].advanceId"))
        assertNull(listed.read<String?>("$.items[0].advances[0].decision"))
        assertEquals(a.row("advance", first)["account_id"].toString(), listed.read<String>("$.items[0].advances[0].accountId"))
        // One employee: the first discounted, the second deferred with its reason; the answer lists them.
        a.deduct(run, file1, advances(descontar(first), diferir(second)))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.advances.length()").value(2))
            .andExpect(jsonPath("$.advances[0].decision").value("DESCONTAR"))
            .andExpect(jsonPath("$.advances[1].reason").value("Se descuenta el mes próximo"))
        assertEquals(listOf("VIGENTE", "VIGENTE"), a.decisions(run).map { it["status"] })
        assertEquals(
            "DESCONTAR",
            a.preparer.get("$RUNS/$run/salary-advances").read<String>("$.items[0].advances[0].decision"),
        )
        // Refused: an advance not due, one that is no advance of the employee; the whole call is rolled back.
        a.deduct(run, file1, advances(descontar(first), descontar(future)))
            .expectError(422, "PRL_SALARY_ADVANCE_REFUSED")
            .andExpect(jsonPath("$.params.reason").value("NOT_DUE"))
            .andExpect(jsonPath("$.params.advances[0]").value(future))
        a.deduct(run, file1, advances(descontar(other))).expectError(422, "PRL_SALARY_ADVANCE_REFUSED")
            .andExpect(jsonPath("$.params.reason").value("NOT_OPEN"))
        a.deduct(run, file1, advances(descontar(UUID.randomUUID().toString()))).expectError(422, "PRL_SALARY_ADVANCE_REFUSED")
        assertEquals(listOf("VIGENTE", "VIGENTE"), a.decisions(run).map { it["status"] })
        assertEquals(listOf("DESCONTAR", "DIFERIR"), a.decisions(run).map { it["decision"] })
        // The other employee's decision does not touch the first's (the set sent is what `open` returned, one employee replaced).
        a.deduct(run, file2, advances(descontar(other))).andExpect(status().isOk)
        assertEquals(3, a.decisions(run).count { it["status"] == "VIGENTE" })
        // The body: a reason with a discount, none with a deferral, an advance twice.
        listOf(
            advances("""{"advanceId":"$first","decision":"DESCONTAR","reason":"Motivo"}"""),
            advances("""{"advanceId":"$first","decision":"DIFERIR"}"""),
            advances(descontar(first), descontar(first)),
            advances("""{"advanceId":"x","decision":"DESCONTAR"}"""),
            """{"advances":{}}""",
        ).forEach { body -> a.deduct(run, file1, body).andExpect(status().isBadRequest) }
        // `advances` left out leaves the decisions as they are; an empty list clears this employee's.
        a.deduct(run, file1, "{}").andExpect(status().isOk).andExpect(jsonPath("$.advances.length()").value(2))
        a.deduct(run, file1, advances()).andExpect(status().isOk).andExpect(jsonPath("$.advances.length()").value(0))
        assertEquals(1, a.decisions(run).count { it["status"] == "VIGENTE" })
        // A net the discount would make negative refuses the computation (BR-PRL-026): the advance is larger than the month's pay.
        val big = a.paid(partner2, 900_000)
        a.deduct(run, file2, advances(descontar(big))).andExpect(status().isOk)
        a.act(run, "recompute").expectError(422, "PRL_NET_NEGATIVE")
        a.deduct(run, file2, advances(descontar(other), diferir(big))).andExpect(status().isOk)
        a.act(run, "recompute").andExpect(status().isOk)
        assertEquals(listOf("ANTICIPO_EXTRAORDINARIO"), a.lines(run, "RS-2").map { it["concept"] }.filter { it == "ANTICIPO_EXTRAORDINARIO" })
        assertEquals(true, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_run.deductions'").isNotEmpty())
    }

    @Test
    fun `TC-PRL-021-30 an advance due with no decision refuses the submission, one changed after the computation too`() {
        val a = Desk()
        val (partner1, file1) = a.employee("RS-1")
        val (partner2, file2) = a.employee("RS-2")
        val first = a.paid(partner1, 250_000)
        val other = a.paid(partner2, 70_000)
        val run = a.settlement()
        a.act(run, "submit").expectError(422, "PRL_SALARY_ADVANCE_UNDECIDED")
            .andExpect(jsonPath("$.params.employees.length()").value(2))
        a.deduct(run, file1, advances(descontar(first))).andExpect(status().isOk)
        // The save left the run stale (the row's mark), then a recomputation brings the advance's line in.
        a.act(run, "submit").expectError(409, "PRL_DEDUCTION_CHANGED").andExpect(jsonPath("$.params.employees[0]").value("RS-1"))
        a.act(run, "recompute").andExpect(status().isOk)
        a.act(run, "submit").expectError(422, "PRL_SALARY_ADVANCE_UNDECIDED").andExpect(jsonPath("$.params.employees[0]").value("RS-2"))
        a.deduct(run, file2, advances(diferir(other))).andExpect(status().isOk)
        a.act(run, "recompute").andExpect(status().isOk)
        val line = a.lines(run, "RS-1").single { it["concept"] == "ANTICIPO_EXTRAORDINARIO" }
        assertEquals(250_000L, (line["amount"] as Number).toLong())
        assertEquals(first, line["salary_advance_id"].toString())
        assertEquals(a.row("advance", first)["number"], line["salary_advance_number"])
        assertEquals(a.row("advance", first)["account_id"], line["salary_advance_account_id"])
        assertEquals(0, a.lines(run, "RS-2").count { it["concept"] == "ANTICIPO_EXTRAORDINARIO" })
        // An advance changed in T-TRE after the computation (the decision released through the seam): the run is stale, not undecided.
        a.inTenant {
            salaryAdvances.decide(
                UUID.fromString(run),
                a.c.query("SELECT number FROM payroll_run WHERE id = ?::uuid", run).single()["number"].toString(),
                a.month.atEndOfMonth(),
                listOf(SalaryAdvanceChoice(UUID.fromString(other), SalaryAdvanceDecision.DIFERIR, "Mes siguiente")),
                a.grantor,
            )
        }
        a.act(run, "submit").expectError(409, "PRL_DEDUCTION_CHANGED").andExpect(jsonPath("$.params.employees[0]").value("RS-1"))
        a.deduct(run, file1, advances(descontar(first))).andExpect(status().isOk)
        a.act(run, "recompute").andExpect(status().isOk)
        a.act(run, "submit").andExpect(status().isOk)
        // The run is past its draft: the database refuses to release the discount (RUN-4's guard), and the API refuses the save.
        a.deduct(run, file1, advances(diferir(first))).expectError(409, "PRL_RUN_STATUS_INVALID")
    }

    @Test
    fun `TC-PRL-088-08 the settlement recovers the advance on its stored account, the payment settles it, a discard releases`() {
        val a = Desk()
        val c = a.c
        val (partner, file) = a.employee("RS-1")
        val advance = a.paid(partner, 250_000)
        val account = c.account(ADVANCES_ACCOUNT)
        fun balanceOfAccount(): Long =
            c
                .query(
                    "SELECT coalesce(sum(l.debit - l.credit), 0) AS n FROM journal_entry_line l JOIN journal_entry e ON e.id = l.entry_id " +
                        "WHERE l.account_id = ?::uuid AND e.status = 'POSTED'",
                    account.toString(),
                ).single()["n"]
                .toString()
                .toLong()
        assertEquals(250_000L, balanceOfAccount())
        val run = a.settlement()
        a.deduct(run, file, advances(descontar(advance))).andExpect(status().isOk)
        a.act(run, "recompute").andExpect(status().isOk)
        a.act(run, "submit").andExpect(status().isOk)
        a.act(run, "review", a.reviewer).andExpect(status().isOk)
        a.act(run, "approve", a.payrollApprover).andExpect(status().isOk)
        // The database refuses to release a discount while the run is approved (T-TRE's guard restated, RUN-4).
        assertEquals(
            "23514",
            a.c.ownerState(
                "UPDATE salary_advance_decision SET status = 'LIBERADA', released_by = '${a.grantor}', released_at = now(), " +
                    "version = version + 1 WHERE payroll_run_id = '$run' AND status = 'VIGENTE'",
            ),
        )
        val paid = a.pay(run)
        assertEquals(201, paid.andReturn().response.status, paid.andReturn().response.contentAsString)
        // The NOM credited the advance's own account for the whole advance: what its payment debited is cleared, and the books agree.
        assertEquals(0L, balanceOfAccount())
        assertEquals("LIQUIDADO", a.row("advance", advance)["status"])
        assertEquals(listOf("LIQUIDADA"), a.decisions(run).map { it["status"] })
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
        // The net paid is the pay less the advance recovered.
        val net = a.preparer.get("$RUNS/$run").read<Number>("$.net").toLong()
        assertEquals(net, c.query("SELECT amount FROM payroll_lot WHERE run_id = ?::uuid", run).single()["amount"].toString().toLong())
    }

    @Test
    fun `TC-PRL-088-08 the first settlement that recovers a salary advance does not trip the book check of the run's advance`() {
        val a = Desk()
        val c = a.c
        val (partner, file) = a.employee("RS-1", "MENSUAL_ANTICIPO")
        // Small enough that the month's pay, less the run's advance of half of it, still covers it (BR-PRL-026).
        val advance = a.paid(partner, 100_000)
        val account = c.account(ADVANCES_ACCOUNT)
        a.paidAdvanceRun(account)
        val run = a.settlement("MENSUAL_ANTICIPO")
        a.deduct(run, file, advances(descontar(advance))).andExpect(status().isOk)
        a.act(run, "recompute").andExpect(status().isOk)
        a.act(run, "submit").andExpect(status().isOk)
        a.act(run, "review", a.reviewer).andExpect(status().isOk)
        a.act(run, "approve", a.payrollApprover).andExpect(status().isOk)
        val paid = a.pay(run)
        assertEquals(201, paid.andReturn().response.status, paid.andReturn().response.contentAsString)
        val ledger = a.preparer.get("/api/v1/payroll/advances?month=${a.month}").andExpect(status().isOk)
        assertEquals(true, ledger.read<Boolean>("$.accounts[0].reconciled"))
        // The account holds payroll's own figure only: the salary advance's debit and the settlement's credit on it cancel.
        val posted =
            c
                .query(
                    "SELECT coalesce(sum(l.debit - l.credit), 0) AS n FROM journal_entry_line l JOIN journal_entry e ON e.id = l.entry_id " +
                        "WHERE l.account_id = ?::uuid AND e.status = 'POSTED'",
                    account.toString(),
                ).single()["n"]
                .toString()
                .toLong()
        assertEquals(ledger.read<Number>("$.accounts[0].balance").toLong(), posted)
        assertEquals("LIQUIDADO", a.row("advance", advance)["status"])
        assertEquals(emptyList<Map<String, Any?>>(), c.drift())
    }

    @Test
    fun `TC-PRL-088-10 two employees save at once and neither loses the other's decision, a discard releases them`() {
        val a = Desk()
        val (partner1, file1) = a.employee("RS-1")
        val (partner2, file2) = a.employee("RS-2")
        val first = a.paid(partner1, 250_000)
        val other = a.paid(partner2, 70_000)
        val run = a.settlement()
        val version = "\"${a.preparer.get("$RUNS/$run").read<Int>("$.version")}\""
        val statuses = java.util.concurrent.ConcurrentHashMap<String, Int>()
        listOf("RS-1" to (file1 to descontar(first)), "RS-2" to (file2 to descontar(other)))
            .map { (code, call) ->
                Thread {
                    statuses[code] =
                        a.preparer
                            .put("$RUNS/$run/deductions/${call.first}", advances(call.second), version)
                            .andReturn()
                            .response.status
                }.also { it.start() }
            }.forEach { it.join(30_000) }
        assertEquals(mapOf("RS-1" to 200, "RS-2" to 200), statuses.toMap())
        assertEquals(2, a.decisions(run).count { it["status"] == "VIGENTE" && it["decision"] == "DESCONTAR" })
        // A discard of the draft releases the decisions and offers the advances again (BR-PRL-059).
        a.act(run, "discard").andExpect(status().isOk)
        assertEquals(listOf("LIBERADA", "LIBERADA"), a.decisions(run).map { it["status"] })
        assertEquals("PAGADO", a.row("advance", first)["status"])
        val next = a.settlement2()
        a.preparer.get("$RUNS/$next/salary-advances").andExpect(status().isOk).andExpect(jsonPath("$.items[0].advances[0].decision").doesNotExist())
    }

    private fun Desk.settlement2(): String =
        preparer
            .post(RUNS, """{"periodId":"${c.query("SELECT id FROM payroll_period WHERE kind = 'MES'").first()["id"]}","kind":"ORDINARIA","frequency":"MENSUAL"}""", key())
            .andExpect(status().isCreated)
            .read("$.id")

    private companion object {
        const val RUNS = "/api/v1/payroll/runs"
        const val PERIODS = "/api/v1/payroll/periods"
        const val SALARY_ADVANCES = "/api/v1/salary-advances"
        const val EMPLOYEE_PAYMENTS = "/api/v1/employee-payments"
        const val ADV_READ = "advance.read"
        const val ADVANCES_ACCOUNT = "112040105"
    }
}
