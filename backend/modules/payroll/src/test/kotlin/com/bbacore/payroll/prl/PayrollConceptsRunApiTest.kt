package com.bbacore.payroll.prl

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/**
 * T-PRL P3 (BR-PRL-043..047): what the run reads of the approved pay changes and staff documents (UC-PRL-017 and UC-PRL-019), the
 * submission's refusal while one is pending (UC-PRL-021), the close that lowers the loans and the void that restores them (UC-PRL-049,
 * UC-PRL-025). Every person is invented and every amount worked by hand.
 */
class PayrollConceptsRunApiTest : AbstractApiTest() {
    private val runs = "/api/v1/payroll/runs"
    private val periods = "/api/v1/payroll/periods"
    private val files = "/api/v1/payroll/employees"
    private val documents = "/api/v1/payroll/staff-documents"
    private val loans = "/api/v1/payroll/loans"

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-12-01T18:00:00Z"))
    }

    private var cuis = 4_800_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

    private val roles =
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
            "PAYROLL_COMMISSIONS" to "612010102",
            "EMPLOYEE_LOANS" to "112040101",
            "ASSOCIATION_FEES_PAYABLE" to "211020301",
        )

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val chart: Map<String, UUID> = LedgerSeed.chart(tenant)
        val hr =
            signedIn(
                tenant,
                PrlPermissions.READ,
                PrlPermissions.EMPLOYEE,
                PrlPermissions.ATTENDANCE,
                PrlPermissions.PREPARE,
                "employee.read",
                "employee.create",
            )
        val decider = signedIn(tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.READ)
        val validator = signedIn(tenant, PrlPermissions.VALIDATE, PrlPermissions.READ)
        val reviewer = signedIn(tenant, PrlPermissions.REVIEW, PrlPermissions.READ)
        val approver = signedIn(tenant, PrlPermissions.APPROVE, PrlPermissions.READ)
        val verifier = signedIn(tenant, "employee.verify", "employee.read")
        val payer = signedIn(tenant, PrlPermissions.PAY, PrlPermissions.READ)
        val payerVoider = signedIn(tenant, PrlPermissions.PAY, PrlPermissions.VOID, PrlPermissions.READ)
        val voider = signedIn(tenant, PrlPermissions.VOID, PrlPermissions.READ)
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        val costCentre: UUID = TestDimensions.costCenter(tenant, "11")
        val businessLine: UUID = TestDimensions.businessLine(tenant, "01")

        init {
            LedgerSeed.openYear(tenant, 2026)
            roles.forEach { (role, code) ->
                owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${chart.getValue(code)}')")
            }
        }

        fun owner(sql: String) = TestTenants.asOwner(tenant) { it.createStatement().executeUpdate(sql) }

        fun <T> query(
            sql: String,
            read: (java.sql.ResultSet) -> T,
        ): List<T> =
            TestTenants.asOwner(tenant) { connection ->
                connection.createStatement().use { st ->
                    st.executeQuery(sql).use { rs -> buildList { while (rs.next()) add(read(rs)) } }
                }
            }

        fun file(
            code: String,
            salary: Long = 500_000,
            frequency: String = "MENSUAL",
            hire: String = "2026-02-01",
        ): String {
            val partner =
                hr
                    .post(
                        "/api/v1/employees",
                        """{"name":"Colaborador demo $code","cui":"${cuis++}","bankName":"Banco demo","bankAccountType":"MONETARIA",""" +
                            """"bankAccountNumber":"00$cuis"}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            return hr
                .post(
                    files,
                    """{"employeeId":"$partner","employeeCode":"$code","scheme":"SALARIO_FIJO",""" +
                        """"frequency":"$frequency","restWeekday":7,""" +
                        """"position":"Puesto demo","hireDate":"$hire","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                        """"branchId":"$branch","costCentreId":"$costCentre","businessLineId":"$businessLine","productivityAllowed":true,"monthlySalary":$salary}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        }

        fun propose(
            file: String,
            kind: String,
            from: String,
            extra: String,
        ): ResultActions =
            hr.post(
                "$files/$file/pay-changes",
                """{"kind":"$kind","effectiveFrom":"$from","support":"Acta 2026-001",$extra}""",
                key(),
            )

        /** A change proposed by human resources and approved by another person. */
        fun change(
            file: String,
            kind: String,
            from: String,
            extra: String,
        ): String {
            val id = propose(file, kind, from, extra).andExpect(status().isCreated).read<String>("$.id")
            decider.post("/api/v1/payroll/pay-changes/$id/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
            return id
        }

        fun open(
            kind: String,
            month: String = "2026-11",
        ): String = hr.post(periods, """{"kind":"$kind","month":"$month"}""", key()).andExpect(status().is2xxSuccessful).read("$.id")

        fun validated(
            kind: String,
            month: String = "2026-11",
        ): String {
            val period = open(kind, month)
            val version = hr.get("$periods/$period/attendance").read<Int>("$.period.version")
            validator.post("$periods/$period/validate", null, mapOf("If-Match" to "\"$version\"")).andExpect(status().isOk)
            return period
        }

        /** BR-PRL-076: the fortnight's control is confirmed before a preparation, unless a test is about the gate. */
        var confirmControl = true

        fun prepare(
            period: String,
            frequency: String = "MENSUAL",
        ): ResultActions {
            if (confirmControl) ControlFixtures.confirm(hr, period, frequency)
            return hr.post(runs, """{"periodId":"$period","kind":"ORDINARIA","frequency":"$frequency"}""", key())
        }

        /** The control of the run's fortnight confirmed again (a recomputation needs it, BR-PRL-076). */
        fun confirmRunControl(run: String) {
            val (period, frequency) =
                query("SELECT period_id::text, frequency FROM payroll_run WHERE id = '$run' AND status = 'BORRADOR'") {
                    it.getString(1) to it.getString(2)
                }.firstOrNull() ?: return // a run past its draft is refused by its own status, not by the control
            ControlFixtures.confirm(hr, period, frequency)
        }

        fun version(run: String): Map<String, String> = mapOf("If-Match" to "\"${hr.get("$runs/$run").read<Int>("$.version")}\"")

        fun act(
            run: String,
            action: String,
            client: TestClient,
            body: String? = null,
        ): ResultActions {
            if (action == "recompute" && confirmControl) confirmRunControl(run)
            val lot =
                if (action == "payment/void") {
                    query("SELECT id::text FROM payroll_lot WHERE run_id = '$run' AND status = 'PAGADO' ORDER BY sequence LIMIT 1") {
                        it.getString(1)
                    }.firstOrNull()?.let { "?lotId=$it" }.orEmpty()
                } else {
                    ""
                }
            return client.post("$runs/$run/$action$lot", body, version(run))
        }

        fun submit(run: String): ResultActions {
            verifyBanks()
            return act(run, "submit", hr)
        }

        fun approve(run: String) {
            verifyBanks()
            submit(run).andExpect(status().isOk)
            act(run, "review", reviewer).andExpect(status().isOk)
            act(run, "approve", approver).andExpect(status().isOk)
        }

        /** Every employee's bank details verified by someone other than whoever set them. */
        fun verifyBanks() {
            query("SELECT id::text FROM employee WHERE tenant_id = '$tenant' AND NOT bank_verified ORDER BY id") { it.getString(1) }
                .forEach { employee ->
                    val version = verifier.get("/api/v1/employees/$employee").read<Int>("$.version")
                    verifier
                        .post("/api/v1/employees/$employee/verify-bank", null, mapOf("If-Match" to "\"$version\""))
                        .andExpect(status().isOk)
                }
        }

        val defaultBank: UUID by lazy { bank() }

        fun bank(): UUID {
            query("SELECT id::text FROM bank_account WHERE tenant_id = '$tenant'") { it.getString(1) }.firstOrNull()?.let {
                return UUID.fromString(it)
            }
            return UUID.randomUUID().also {
                owner(
                    "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, " +
                        "active, currency) VALUES ('$it', '$tenant', 'Cuenta demo', 'Banco', 'MONETARIA', '${++cuis}', " +
                        "'${chart.getValue("111020101")}', true, 'GTQ')",
                )
            }
        }

        fun lotOf(run: String): String? =
            query("SELECT id::text FROM payroll_lot WHERE run_id = '$run' AND status = 'POR_PAGAR' ORDER BY sequence LIMIT 1") {
                it.getString(1)
            }.firstOrNull()

        fun paidLot(run: String): String =
            query("SELECT id::text FROM payroll_lot WHERE run_id = '$run' AND status = 'PAGADO' ORDER BY sequence LIMIT 1") {
                it.getString(1)
            }.single()

        /** The entry of [run]'s live lot payment. */
        fun nomEntry(run: String): String =
            query("SELECT entry_id::text FROM payroll_payment WHERE run_id = '$run' AND status = 'PAGADO' ORDER BY created_at LIMIT 1") {
                it.getString(1)
            }.single()

        /** Pays [run]'s first lot in full from [bank] (every recipient by transfer); the payment's answer. */
        fun pay(
            run: String,
            bank: UUID = defaultBank,
            client: TestClient = payer,
            lot: String? = lotOf(run),
        ): ResultActions {
            val lotField = lot?.let { ""","lotId":"$it"""" }.orEmpty()
            return client.post(
                "$runs/$run/payment",
                """{"bankAccountId":"$bank","date":"2026-12-31"$lotField,"transferReference":"TRF-${UUID.randomUUID().toString().take(
                    8,
                )}","cheques":[]}""",
                mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
            )
        }

        /** [run]'s first lot paid in full (the flow has no close since V338:Q5); answers the run. */
        fun close(run: String): ResultActions {
            pay(run).andExpect(status().isCreated)
            return hr.get("$runs/$run")
        }

        fun lines(
            run: String,
            code: String,
        ): Map<String, Long> {
            val body =
                hr
                    .get("$runs/$run")
                    .andReturn()
                    .response.contentAsString
            val lines = JsonPath.read<List<Map<String, Any>>>(body, "$.employees[?(@.employeeCode == '$code')].lines[*]")
            return lines.groupBy { it["concept"] as String }.mapValues { (_, rows) -> rows.sumOf { (it["amount"] as Number).toLong() } }
        }

        fun loan(file: String): Pair<Long, String> =
            query(
                "SELECT balance, status FROM payroll_loan WHERE payroll_employee_id = '$file'",
            ) { it.getLong(1) to it.getString(2) }.single()

        fun record(
            file: String,
            kind: String,
            from: String,
            to: String?,
        ): String =
            hr
                .post(
                    "$files/$file/staff-documents",
                    """{"kind":"$kind","dateFrom":"$from",${to?.let { """"dateTo":"$it",""" }.orEmpty()}"reference":"Acta 55"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")

        fun decideDocument(
            id: String,
            action: String,
        ): ResultActions =
            decider.post(
                "$documents/$id/$action",
                if (action == "reject") """{"reason":"Sin soporte"}""" else null,
                mapOf("If-Match" to "\"1\""),
            )
    }

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(andReturn().response.contentAsString, path)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private val commission = """"amount":150000"""
    private val bonus = """"amount":30000"""
    private val productivity = """"amount":20000,"agreement":"Convenio 4","indicator":"Ventas""""

    // ---- UC-PRL-017 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-017-21 the concepts in the closing run only`() {
        val c = Company()
        val fortnightly = c.file("CR-1", frequency = "QUINCENAL")
        val monthly = c.file("CR-2")
        listOf(fortnightly, monthly).forEach {
            c.change(it, "COMISION", "2026-11-01", commission)
            c.change(it, "BONO_EXTRA", "2026-11-01", bonus)
            c.change(it, "INCENTIVO_PRODUCTIVIDAD", "2026-11-01", productivity)
        }
        val first = c.prepare(c.validated("Q1"), "QUINCENAL").andExpect(status().isCreated).read<String>("$.id")
        assertEquals(emptySet<String>(), c.lines(first, "CR-1").keys.intersect(setOf("COMISION", "BONO_EXTRA", "INCENTIVO_PRODUCTIVIDAD")))
        val second = c.prepare(c.validated("Q2"), "QUINCENAL").andExpect(status().isCreated).read<String>("$.id")
        val q2 = c.lines(second, "CR-1")
        assertEquals(150_000L, q2["COMISION"])
        assertEquals(30_000L, q2["BONO_EXTRA"])
        assertEquals(20_000L, q2["INCENTIVO_PRODUCTIVIDAD"])
        val month = c.prepare(c.validated("MES")).andExpect(status().isCreated)
        val id = month.read<String>("$.id")
        val m = c.lines(id, "CR-2")
        assertEquals(150_000L, m["COMISION"])
        assertEquals(30_000L, m["BONO_EXTRA"])
        assertEquals(20_000L, m["INCENTIVO_PRODUCTIVIDAD"])
        // The accounts of the preview: the commission's own role, the bonus's for the other two.
        assertEquals(
            150_000L,
            JsonPath.read<List<Number>>(month.body(), "$.entryPreview[?(@.role == 'PAYROLL_COMMISSIONS')].debit").sumOf { it.toLong() },
        )
    }

    @Test
    fun `TC-PRL-017-21 a concept ended at 0 has no line`() {
        val c = Company()
        val ended = c.file("CR-1B")
        c.change(ended, "COMISION", "2026-10-01", commission)
        c.change(ended, "COMISION", "2026-11-01", """"amount":0""")
        val run = c.prepare(c.validated("MES")).andExpect(status().isCreated).read<String>("$.id")
        assertNull(c.lines(run, "CR-1B")["COMISION"])
    }

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    @Test
    fun `TC-PRL-017-22 a change of the 16th splits a monthly month`() {
        val c = Company()
        val monthly = c.file("CR-3")
        val fortnightly = c.file("CR-4", frequency = "QUINCENAL")
        listOf(monthly, fortnightly).forEach {
            c.change(it, "COMISION", "2026-10-01", """"amount":100001""")
            c.change(it, "COMISION", "2026-11-16", """"amount":200001""")
        }
        val month = c.prepare(c.validated("MES")).andExpect(status().isCreated).read<String>("$.id")
        // 15 ÷ 30 of each, half up to the cent: (100 001 + 200 001) ÷ 2.
        assertEquals(150_001L, c.lines(month, "CR-3")["COMISION"])
        c.validated("Q1")
        val q2 = c.prepare(c.validated("Q2"), "QUINCENAL").andExpect(status().isCreated).read<String>("$.id")
        assertEquals(200_001L, c.lines(q2, "CR-4")["COMISION"])
    }

    @Test
    fun `TC-PRL-017-23 the contribution base and the ISR`() {
        val c = Company()
        val salary = 500_000L
        c.file("CR-5", salary)
        val commissioned = c.file("CR-6", salary)
        val optedIn = c.file("CR-7", salary)
        listOf(commissioned, optedIn).forEach {
            c.change(it, "COMISION", "2026-11-01", commission)
            c.change(it, "BONO_EXTRA", "2026-11-01", bonus)
        }
        c.change(optedIn, "INCENTIVO_PRODUCTIVIDAD", "2026-11-01", productivity)
        c.change(optedIn, "COTIZACION_INCENTIVO", "2026-11-01", """"optIn":true""")
        val run = c.prepare(c.validated("MES")).andExpect(status().isCreated).read<String>("$.id")

        fun igss(base: Long) = (base * 483 + 5_000) / 10_000
        val a = c.lines(run, "CR-5")
        val b = c.lines(run, "CR-6")
        val d = c.lines(run, "CR-7")
        assertEquals(igss(salary), a["IGSS_LABORAL"])
        assertEquals(
            igss(salary + 150_000 + 30_000),
            b["IGSS_LABORAL"],
            "the commission and the extra bonus are in the base whoever the employee is",
        )
        val incentive = d.getValue("BONIFICACION")
        assertEquals(igss(salary + 150_000 + 30_000 + incentive + 20_000), d["IGSS_LABORAL"], "with the opt-in the incentives join it")
        assertNull(a["COMISION"])
    }

    @Test
    fun `TC-PRL-017-24 the negative net`() {
        val c = Company()
        c.file("CR-9B")
        val broke = c.file("CR-10", salary = 400_228)
        c.change(broke, "CUOTA_ASOCIACION", "2026-11-01", """"amount":450000""")
        val period = c.validated("MES")
        c.prepare(period).expectError(422, "PRL_NET_NEGATIVE").andExpect(jsonPath("$.params.employees[0]").value("CR-10"))
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_run") { it.getLong(1) }.single(), "nothing is written")
    }

    @Test
    fun `TC-PRL-017-24 the instalment is capped at the balance and nothing moves at the preparation`() {
        val c = Company()
        val borrower = c.file("CR-8")
        val settled = c.file("CR-9")
        c.change(borrower, "PRESTAMO", "2026-11-01", """"principal":1200000,"amount":50000""")
        c.change(borrower, "CUOTA_ASOCIACION", "2026-11-01", """"amount":5000""")
        c.change(settled, "PRESTAMO", "2026-11-01", """"principal":1200000,"amount":50000""")
        c.owner("UPDATE payroll_loan SET balance = 30000, version = version + 1 WHERE payroll_employee_id = '$settled'")
        val run = c.prepare(c.validated("MES")).andExpect(status().isCreated)
        val id = run.read<String>("$.id")
        val first = c.lines(id, "CR-8")
        assertEquals(50_000L, first["PRESTAMO_ABONO"])
        assertEquals(5_000L, first["CUOTA_ASOCIACION"])
        assertEquals(30_000L, c.lines(id, "CR-9")["PRESTAMO_ABONO"])
        assertEquals(1_200_000L, c.loan(borrower).first, "the preparation moves no balance")
        val body = run.body()
        assertEquals(
            1_200_000,
            JsonPath.read<List<Int>>(body, "$.employees[?(@.employeeCode == 'CR-8')].loanBalance").single(),
        )
    }

    @Test
    fun `TC-PRL-017-25 the documents' days`() {
        val c = Company()
        val inside = c.file("CR-11", salary = 600_000)
        val straddling = c.file("CR-12", salary = 600_000)
        val other = c.file("CR-13", salary = 600_000)
        c.decideDocument(c.record(inside, "AUSENCIA_SIN_GOCE", "2026-11-10", "2026-11-12"), "approve").andExpect(status().isOk)
        c.decideDocument(c.record(straddling, "AUSENCIA_SIN_GOCE", "2026-11-29", "2026-12-03"), "approve").andExpect(status().isOk)
        c.record(other, "AUSENCIA_SIN_GOCE", "2026-11-20", "2026-11-21") // pending: adds nothing
        c.decideDocument(c.record(other, "CONTRATO", "2026-11-01", null), "approve").andExpect(status().isOk)
        val period = c.validated("MES")
        val novelties = c.query("SELECT count(*) FROM payroll_novelty") { it.getLong(1) }.single()
        // A pending document blocks the submission, not the preparation.
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        // The deduction is salary ÷ 30 × days: 600 000 ÷ 30 = 20 000 a day.
        assertEquals(-60_000L, c.lines(run, "CR-11")["AUSENCIA"])
        assertEquals(-40_000L, c.lines(run, "CR-12")["AUSENCIA"], "two days of the five are inside the period")
        assertNull(c.lines(run, "CR-13")["AUSENCIA"])
        assertEquals(novelties, c.query("SELECT count(*) FROM payroll_novelty") { it.getLong(1) }.single(), "no novelty row is written")
    }

    // ---- UC-PRL-021 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-021-03 a pending change refuses the submission`() {
        val c = Company()
        val first = c.file("CR-14")
        val second = c.file("CR-15")
        val period = c.validated("MES")
        val commission = c.propose(first, "COMISION", "2026-11-01", commission).andExpect(status().isCreated).read<String>("$.id")
        c.propose(second, "SUELDO", "2026-12-01", """"amount":600000""").andExpect(status().isCreated) // after the period's end
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(listOf("CR-14"), c.hr.get("$runs/$run").read<List<String>>("$.pendingEmployees"))
        c.submit(run).expectError(409, "PRL_CHANGES_PENDING").andExpect(jsonPath("$.params.employees[0]").value("CR-14"))
        assertEquals("BORRADOR", c.hr.get("$runs/$run").read<String>("$.status"))
        c.decider.post("/api/v1/payroll/pay-changes/$commission/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        c.submit(run).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-021-04 a pending document refuses it, TC-PRL-059-03 its rejection is the way out`() {
        val c = Company()
        val file = c.file("CR-16")
        val period = c.validated("MES")
        val pending = c.record(file, "AUSENCIA_SIN_GOCE", "2026-11-10", "2026-11-11")
        c.record(file, "CONTRATO", "2026-12-05", null) // another month: does not block
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        c.submit(run).expectError(409, "PRL_CHANGES_PENDING").andExpect(jsonPath("$.params.employees[0]").value("CR-16"))
        c.decideDocument(pending, "reject").andExpect(status().isOk)
        // V338 HR-2: a decided document changes the roster's fingerprint (its status is part of it), so the control is confirmed again
        // and the run recomputed before it is sent.
        c.submit(run).expectError(409, "PRL_PERSONNEL_NOT_CONFIRMED")
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.submit(run).andExpect(status().isOk)
    }

    // ---- UC-PRL-019 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-019-05 the run shows the concepts, the loan before the instalment, the roles by pair and the pending file`() {
        val c = Company()
        val borrower = c.file("CR-35")
        val waiting = c.file("CR-36")
        c.change(borrower, "COMISION", "2026-11-01", commission)
        c.change(borrower, "BONO_EXTRA", "2026-11-01", bonus)
        c.change(borrower, "PRESTAMO", "2026-11-01", """"principal":1200000,"amount":50000""")
        c.change(borrower, "CUOTA_ASOCIACION", "2026-11-01", """"amount":5000""")
        val period = c.validated("MES")
        val pending = c.propose(waiting, "COMISION", "2026-11-01", commission).andExpect(status().isCreated).read<String>("$.id")
        val created = c.prepare(period).andExpect(status().isCreated)
        val run = created.read<String>("$.id")
        val body =
            c.hr
                .get("$runs/$run")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        val lines = c.lines(run, "CR-35")
        assertEquals(150_000L, lines["COMISION"])
        assertEquals(30_000L, lines["BONO_EXTRA"])
        assertEquals(50_000L, lines["PRESTAMO_ABONO"])
        assertEquals(5_000L, lines["CUOTA_ASOCIACION"])
        assertEquals(
            1_200_000,
            JsonPath.read<List<Int>>(body, "$.employees[?(@.employeeCode == 'CR-35')].loanBalance").single(),
            "the balance before",
        )

        // The preview holds the roles of the new lines, and each pair of cost centre and business line nets to 0.
        fun side(
            role: String,
            key: String,
        ) = JsonPath.read<List<Number>>(body, "$.entryPreview[?(@.role == '$role')].$key").sumOf { it.toLong() }
        assertEquals(150_000L, side("PAYROLL_COMMISSIONS", "debit"))
        assertTrue(side("PAYROLL_INCENTIVE_BONUS", "debit") >= 30_000L, "the extra bonus is on the incentive bonus role")
        assertEquals(50_000L, side("EMPLOYEE_LOANS", "credit"))
        assertEquals(5_000L, side("ASSOCIATION_FEES_PAYABLE", "credit"))
        val preview = JsonPath.read<List<Map<String, Any?>>>(body, "$.entryPreview")
        val byPair = preview.groupBy { (it["costCenterId"] as String?) to (it["businessLineId"] as String?) }
        assertTrue(byPair.isNotEmpty())
        byPair.forEach { (pair, rows) ->
            assertEquals(
                rows.sumOf { (it["debit"] as Number).toLong() },
                rows.sumOf { (it["credit"] as Number).toLong() },
                "the pair $pair nets",
            )
        }
        // The file with a change pending is flagged, and the submission is refused until it is decided.
        assertEquals(listOf("CR-36"), JsonPath.read<List<String>>(body, "$.pendingEmployees"))
        c.submit(run).expectError(409, "PRL_CHANGES_PENDING").andExpect(jsonPath("$.params.employees[0]").value("CR-36"))
        c.decider.post("/api/v1/payroll/pay-changes/$pending/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        c.submit(run).andExpect(status().isOk)
    }

    // ---- UC-PRL-049, UC-PRL-025 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-026-19 the close lowers the loans and posts the new lines, TC-PRL-025-04 the void restores them`() {
        val c = Company()
        val borrower = c.file("CR-17")
        val last = c.file("CR-18")
        c.change(borrower, "COMISION", "2026-11-01", commission)
        c.change(borrower, "BONO_EXTRA", "2026-11-01", bonus)
        c.change(borrower, "INCENTIVO_PRODUCTIVIDAD", "2026-11-01", productivity)
        c.change(borrower, "CUOTA_ASOCIACION", "2026-11-01", """"amount":5000""")
        c.change(borrower, "PRESTAMO", "2026-11-01", """"principal":1200000,"amount":50000""")
        c.change(last, "PRESTAMO", "2026-11-01", """"principal":1200000,"amount":50000""")
        c.owner("UPDATE payroll_loan SET balance = 1150000, version = version + 1 WHERE payroll_employee_id = '$borrower'")
        c.owner("UPDATE payroll_loan SET balance = 30000, version = version + 1 WHERE payroll_employee_id = '$last'")
        val run = c.prepare(c.validated("MES")).andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        val closed = c.close(run).andExpect(status().isOk)
        assertEquals(1_100_000L, c.loan(borrower).first)
        assertEquals(0L to "SALDADO", c.loan(last))
        assertEquals(2, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_loan.update'") { 1 }.size)
        assertEquals("PAGADA", closed.read<String>("$.status"))
        val entry = c.nomEntry(run)
        val sides =
            c
                .query(
                    "SELECT a.code, sum(l.debit), sum(l.credit) FROM journal_entry_line l JOIN account a ON a.id = l.account_id " +
                        "WHERE l.entry_id = '$entry' GROUP BY a.code",
                ) { Triple(it.getString(1), it.getLong(2), it.getLong(3)) }
                .associateBy { it.first }
        assertEquals(150_000L, sides["612010102"]?.second, "PAYROLL_COMMISSIONS debit")
        assertTrue(
            (sides["612010107"]?.second ?: 0L) >= 50_000L,
            "PAYROLL_INCENTIVE_BONUS holds the extra bonus and the productivity incentive",
        )
        assertEquals(80_000L, sides["112040101"]?.third, "EMPLOYEE_LOANS credit: both instalments (50 000 and 30 000)")
        assertEquals(5_000L, sides["211020301"]?.third, "ASSOCIATION_FEES_PAYABLE credit")
        assertEquals(sides.values.sumOf { it.second }, sides.values.sumOf { it.third }, "the entry nets to 0")
        // The payment's void restores each balance and reopens the settled loan.
        c.act(run, "payment/void", c.voider, """{"reason":"Error de monto"}""").andExpect(status().isOk)
        assertEquals(1_150_000L, c.loan(borrower).first)
        assertEquals(30_000L to "ACTIVO", c.loan(last))
        assertEquals(4, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_loan.update'") { 1 }.size)
    }

    @Test
    fun `TC-PRL-055-01 the loans list after two closes and a void`() {
        val c = Company()
        val first = c.file("CR-30")
        val second = c.file("CR-31")
        val settled = c.file("CR-32")
        val idle = c.file("CR-33")
        listOf(first, second, settled).forEach { c.change(it, "PRESTAMO", "2026-10-01", """"principal":1200000,"amount":50000""") }
        c.owner("UPDATE payroll_loan SET balance = 20000, version = version + 1 WHERE payroll_employee_id = '$settled'")
        // The first two loans are written at the same instant, so only the id breaks their tie.
        c.owner(
            "ALTER TABLE payroll_loan DISABLE TRIGGER payroll_loan_guard_tg; " +
                "UPDATE payroll_loan SET created_at = '2026-12-01T10:00:00Z' WHERE payroll_employee_id IN ('$first', '$second'); " +
                "ALTER TABLE payroll_loan ENABLE TRIGGER payroll_loan_guard_tg",
        )
        val october = c.prepare(c.validated("MES", "2026-10")).andExpect(status().isCreated).read<String>("$.id")
        c.approve(october)
        c.close(october).andExpect(status().isOk)
        val november = c.prepare(c.validated("MES")).andExpect(status().isCreated).read<String>("$.id")
        c.approve(november)
        c.close(november).andExpect(status().isOk)
        c.act(november, "payment/void", c.voider, """{"reason":"Error de monto"}""").andExpect(status().isOk)

        val body =
            c.hr
                .get("$loans")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        val items = JsonPath.read<List<Map<String, Any>>>(body, "$.items")
        assertEquals(3, items.size, "the file with no loan has no row")
        val byFile = items.associateBy { (it["employee"] as Map<*, *>)["id"] as String }
        assertEquals(setOf(first, second, settled), byFile.keys)
        // The void restored the second close: each open loan is back to the first close's balance.
        listOf(first, second).forEach {
            assertEquals(1_150_000, (byFile.getValue(it)["balance"] as Number).toLong())
            assertEquals(50_000, (byFile.getValue(it)["recovered"] as Number).toLong())
            assertEquals("ACTIVO", byFile.getValue(it)["status"])
        }
        assertEquals(0, (byFile.getValue(settled)["balance"] as Number).toLong())
        assertEquals("SALDADO", byFile.getValue(settled)["status"])
        // Newest first; the tie of the two loans written together is broken by the id.
        assertEquals(
            items.sortedWith(
                compareByDescending<Map<String, Any>> { Instant.parse(it["createdAt"] as String) }.thenBy { it["id"] as String },
            ),
            items,
        )
        assertEquals(2, items.count { it["createdAt"] == "2026-12-01T10:00:00Z" }, "the two loans share the instant")
        // The filters narrow.
        val settledOnly =
            c.hr
                .get("$loans?status=SALDADO")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        assertEquals(listOf(settled), JsonPath.read<List<String>>(settledOnly, "$.items[*].employee.id"))
        c
            .hr
            .get("$loans?employeeId=$first")
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].employee.id").value(first))
        c.hr.get("$loans?employeeId=$idle").andExpect(jsonPath("$.items.length()").value(0))
    }

    @Test
    fun `TC-PRL-055-02 the last instalment is the balance and settles the loan`() {
        val c = Company()
        val file = c.file("CR-34")
        c.change(file, "PRESTAMO", "2026-11-01", """"principal":1200000,"amount":50000""")
        c.owner("UPDATE payroll_loan SET balance = 30000, version = version + 1 WHERE payroll_employee_id = '$file'")
        val run = c.prepare(c.validated("MES")).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(
            30_000L,
            c.lines(run, "CR-34")["PRESTAMO_ABONO"],
            "the instalment taken equals the balance, not the instalment of 50 000",
        )
        c.approve(run)
        c.close(run).andExpect(status().isOk)
        assertEquals(0L to "SALDADO", c.loan(file))
        c
            .hr
            .get("$loans?employeeId=$file")
            .andExpect(jsonPath("$.items[0].balance").value(0))
            .andExpect(jsonPath("$.items[0].status").value("SALDADO"))
            .andExpect(jsonPath("$.items[0].recovered").value(1_200_000))
    }

    @Test
    fun `TC-PRL-033-05 the salary book's per-run figures carry every line of the run and their net is the run's`() {
        val c = Company()
        val borrower = c.file("CR-19")
        c.file("CR-20")
        c.change(borrower, "COMISION", "2026-11-01", commission)
        c.change(borrower, "BONO_EXTRA", "2026-11-01", bonus)
        c.change(borrower, "INCENTIVO_PRODUCTIVIDAD", "2026-11-01", productivity)
        c.change(borrower, "CUOTA_ASOCIACION", "2026-11-01", """"amount":5000""")
        c.change(borrower, "PRESTAMO", "2026-11-01", """"principal":1200000,"amount":50000""")
        val run = c.prepare(c.validated("MES")).andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        c.close(run).andExpect(status().isOk)
        val book = c.hr.get("/api/v1/payroll/reports/salary-book?year=2026").andExpect(status().isOk)
        val body = book.andReturn().response.contentAsString
        val figures = "$.employees[?(@.employeeCode == 'CR-19')].rows[0].figures"
        assertEquals(150_000, JsonPath.read<List<Int>>(body, "$figures.commission").single())
        assertEquals(30_000, JsonPath.read<List<Int>>(body, "$figures.extraBonus").single())
        assertEquals(20_000, JsonPath.read<List<Int>>(body, "$figures.productivityIncentive").single())
        assertEquals(50_000, JsonPath.read<List<Int>>(body, "$figures.loan").single())
        assertEquals(5_000, JsonPath.read<List<Int>>(body, "$figures.associationFee").single())
        // The invariant: each employee's per-run gross, deductions and net are the run's own lines' (GROSS and DEDUCTIONS of the run).
        val earnings =
            setOf(
                "SALARIO",
                "AUSENCIA",
                "RELEVO_ORDINARIO",
                "HORAS_EXTRA",
                "HORAS_DOBLES",
                "VACACION",
                "BONIFICACION",
                "COMISION",
                "BONO_EXTRA",
                "INCENTIVO_PRODUCTIVIDAD",
                "AGUINALDO_PAGO",
                "BONO14_PAGO",
                "APLICACION_NETEADA",
                "AJUSTE",
                "ANTICIPO",
            )
        val taken = setOf("IGSS_LABORAL", "ISR", "ANTICIPO_APLICADO", "PRESTAMO_ABONO", "CUOTA_ASOCIACION")
        var runNet = 0L
        listOf("CR-19", "CR-20").forEach { code ->
            val lines = c.lines(run, code)
            val g = lines.filterKeys { it in earnings }.values.sum()
            val d = lines.filterKeys { it in taken }.values.sum()
            val row = "$.employees[?(@.employeeCode == '$code')].rows[0].figures"
            assertEquals(g, JsonPath.read<List<Number>>(body, "$row.gross").single().toLong(), "gross of $code")
            assertEquals(d, JsonPath.read<List<Number>>(body, "$row.deductions").single().toLong(), "deductions of $code")
            assertEquals(g - d, JsonPath.read<List<Number>>(body, "$row.net").single().toLong(), "net of $code")
            runNet += g - d
        }
        assertEquals(runNet, book.read<Number>("$.totals.net").toLong(), "the book's net is the sum of the employees' lines")
        assertEquals(
            c.hr
                .get("$runs/$run")
                .read<Number>("$.net")
                .toLong(),
            runNet,
            "and the run's net",
        )
    }

    @Test
    fun `TC-PRL-026-19 a loan moved since the preparation`() {
        val c = Company()
        val borrower = c.file("CR-19")
        c.change(borrower, "PRESTAMO", "2026-11-01", """"principal":1200000,"amount":50000""")
        val run = c.prepare(c.validated("MES")).andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        // A void of an earlier run restored the balance, or the loan was settled: here the balance fell behind the run's back.
        c.owner("UPDATE payroll_loan SET balance = 20000, version = version + 1 WHERE payroll_employee_id = '$borrower'")
        c.pay(run).expectError(409, "PRL_DEDUCTION_CHANGED").andExpect(jsonPath("$.params.employees[0]").value("CR-19"))
        assertEquals(20_000L, c.loan(borrower).first)
        assertEquals("APROBADA", c.hr.get("$runs/$run").read<String>("$.status"))
    }

    // ---- UC-PRL-051 A2, UC-PRL-053 A1 ------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-051-04 the date moves to the next month`() {
        val c = Company()
        c.file("CR-22")
        val run = c.prepare(c.validated("MES")).andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        val late = c.file("CR-23")
        c
            .propose(late, "COMISION", "2026-11-16", commission)
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.effectiveFrom").value("2026-12-01"))
    }

    @Test
    fun `TC-PRL-053-07 the date moves at approval`() {
        val c = Company()
        c.file("CR-20")
        // Not one of the run's employees: a file the roster leaves out (an IGSS suspension in force on the period's end that began before the period, so no day to pay, BR-PRL-075), so
        // that the roster, which any new file of the frequency would change, stays the one the run was computed on (V338 HR-2).
        val late = c.file("CR-21")
        val period = c.validated("MES")
        c.owner(
            "INSERT INTO payroll_personnel_movement (id, tenant_id, number, kind, status, period_id, frequency, payroll_employee_id, " +
                "effective_from, effective_to, reference, salary_adjustment, proof_key, proof_name, proof_mime, proof_size, " +
                "recorded_by, created_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', 'MOV-2026-900053', 'SUSPENSION', 'REGISTRADA', " +
                "'$period', 'MENSUAL', '$late', '2026-10-20', '2026-11-30', 'Constancia 53', 0, 'k/53', 'c.pdf', 'application/pdf', 10, " +
                "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
        )
        val run = c.prepare(period).andExpect(status().isCreated).read<String>("$.id")
        val id =
            c
                .propose(late, "COMISION", "2026-11-01", commission)
                .andExpect(status().isCreated)
                .also {
                    it.andExpect(jsonPath("$.effectiveFrom").value("2026-11-01"))
                }.read<String>("$.id")
        c.approve(run) // the month's run is past BORRADOR now
        c.decider
            .post("/api/v1/payroll/pay-changes/$id/approve", null, mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.effectiveFrom").value("2026-12-01"))
        assertEquals(
            "2026-12-01",
            c.query("SELECT valid_from::text FROM payroll_pay_concept WHERE payroll_employee_id = '$late'") { it.getString(1) }.single(),
        )
    }
}
