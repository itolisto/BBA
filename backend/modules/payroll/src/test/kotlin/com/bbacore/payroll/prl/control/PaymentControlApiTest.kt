package com.bbacore.payroll.prl.control

import com.bbacore.payroll.prl.ControlFixtures
import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.payroll.prl.operator.OperatorFixtures
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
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
 * UC-PRL-094 (BR-PRL-063): the management payment-control report, read-only. Each test builds its own company with a run of invented
 * administrators on a monthly period, takes it through the real endpoints (preparation, submission, review, approval, the lots'
 * payment, a held case's answer and release) and reads the report as a holder of `payroll.payment_control`. The figures are asserted
 * to the cent against the run's own nets and against `payroll_posted_line`.
 */
class PaymentControlApiTest : AbstractApiTest() {
    private val runs = "/api/v1/payroll/runs"
    private val periods = "/api/v1/payroll/periods"
    private val cases = "/api/v1/payroll/held-cases"
    private val report = "/api/v1/payroll/reports/payment-control"

    private var cuis = 4_300_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-12-01T18:00:00Z"))
    }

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
        )

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(andReturn().response.contentAsString, path)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions {
        try {
            return andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))
        } catch (e: AssertionError) {
            throw AssertionError("${e.message} -- body: ${andReturn().response.contentAsString.take(300)}", e)
        }
    }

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
                PrlPermissions.REVIEW,
                PrlPermissions.APPROVE,
                "employee.read",
                "employee.create",
                "customer.read",
            )
        val validator =
            signedIn(
                tenant,
                PrlPermissions.VALIDATE,
                PrlPermissions.READ,
                PrlPermissions.PREPARE,
                PrlPermissions.REVIEW,
                PrlPermissions.APPROVE,
            )
        val reviewer = signedIn(tenant, PrlPermissions.REVIEW, PrlPermissions.READ)
        val approver = signedIn(tenant, PrlPermissions.APPROVE, PrlPermissions.READ)
        val manager = signedIn(tenant, PrlPermissions.APPROVE, PrlPermissions.READ)
        val voider = signedIn(tenant, PrlPermissions.VOID, PrlPermissions.READ)
        val payer = signedIn(tenant, PrlPermissions.PAY, PrlPermissions.READ)
        val payerVoider = signedIn(tenant, PrlPermissions.PAY, PrlPermissions.VOID, PrlPermissions.READ)
        val verifier = signedIn(tenant, "employee.verify", "employee.read")

        /** A holder of the report's permission and nothing else. */
        val reader = signedIn(tenant, PrlPermissions.PAYMENT_CONTROL)
        private val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        private val costCentre: UUID = TestDimensions.costCenter(tenant, "11")
        private val businessLine: UUID = TestDimensions.businessLine(tenant, "01")
        val projects: List<UUID> = listOf(TestDimensions.project(tenant, "001"), TestDimensions.project(tenant, "002"))
        val dimensions: Triple<UUID, UUID, UUID> get() = Triple(branch, costCentre, businessLine)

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

        /** An administrator's labour file (`SALARIO_FIJO`, `MENSUAL`). */
        private fun admin(
            code: String,
            salary: Long,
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
                    "/api/v1/payroll/employees",
                    """{"employeeId":"$partner","employeeCode":"$code","scheme":"SALARIO_FIJO","frequency":"MENSUAL","restWeekday":7,""" +
                        """"position":"Puesto demo","hireDate":"2026-02-01","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                        """"branchId":"$branch","costCentreId":"$costCentre","businessLineId":"$businessLine",""" +
                        """"overtimeAllowed":true,"productivityAllowed":true,"monthlySalary":$salary}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")
        }

        /** A draft monthly run of November for the administrators A-1, A-2, ... with these salaries (cents). */
        fun draft(vararg salaries: Long): String {
            salaries.forEachIndexed { index, salary -> admin("A-${index + 1}", salary) }
            val period =
                hr
                    .post(
                        periods,
                        """{"kind":"MES","month":"2026-11"}""",
                        key(),
                    ).andExpect(status().is2xxSuccessful)
                    .read<String>("$.id")
            val version = hr.get("$periods/$period/attendance").read<Int>("$.period.version")
            validator.post("$periods/$period/validate", null, mapOf("If-Match" to "\"$version\"")).andExpect(status().isOk)
            ControlFixtures.confirm(hr, period, "MENSUAL")
            return hr
                .post(runs, """{"periodId":"$period","kind":"ORDINARIA","frequency":"MENSUAL"}""", key())
                .andExpect(status().isCreated)
                .read("$.id")
        }

        fun version(run: String): Map<String, String> = mapOf("If-Match" to "\"${hr.get("$runs/$run").read<Int>("$.version")}\"")

        fun act(
            run: String,
            action: String,
            client: TestClient,
            body: String? = null,
        ): ResultActions {
            val path = if (action == "payment/void") "$action${lotQ(run)}" else action
            return client.post("$runs/$run/$path", body ?: OperatorFixtures.forAction(action, client, run), version(run))
        }

        private fun verifyBanks() {
            query("SELECT id::text FROM employee WHERE tenant_id = '$tenant' AND NOT bank_verified ORDER BY id") { it.getString(1) }
                .forEach { employee ->
                    val version = verifier.get("/api/v1/employees/$employee").read<Int>("$.version")
                    verifier
                        .post("/api/v1/employees/$employee/verify-bank", null, mapOf("If-Match" to "\"$version\""))
                        .andExpect(status().isOk)
                }
        }

        /** [run] submitted: `EN_REVISION`, its recipients' snapshot taken. */
        fun submitted(run: String) {
            verifyBanks()
            act(run, "submit", hr).andExpect(status().isOk)
        }

        /** [run] submitted and reviewed: `VALIDADA`. */
        fun reviewed(run: String) {
            submitted(run)
            act(run, "review", reviewer).andExpect(status().isOk)
        }

        /** [run] approved: `APROBADA`, its first lot `POR_PAGAR`. */
        fun approved(run: String) {
            reviewed(run)
            act(run, "approve", approver).andExpect(status().isOk)
        }

        private val defaultBank: UUID by lazy {
            UUID.randomUUID().also {
                owner(
                    "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, " +
                        "active, currency) VALUES ('$it', '$tenant', 'Cuenta de nómina', 'Banco', 'MONETARIA', '${++cuis}', " +
                        "'${chart.getValue("111020101")}', true, 'GTQ')",
                )
            }
        }

        val bankId: UUID get() = defaultBank

        fun lotOf(run: String): String? =
            query("SELECT id::text FROM payroll_lot WHERE run_id = '$run' AND status = 'POR_PAGAR' ORDER BY sequence LIMIT 1") {
                it.getString(1)
            }.firstOrNull()

        private fun lotQ(run: String): String =
            query("SELECT id::text FROM payroll_lot WHERE run_id = '$run' AND status = 'PAGADO' ORDER BY sequence LIMIT 1") {
                it.getString(1)
            }.firstOrNull()?.let { "?lotId=$it" }.orEmpty()

        /** Pays [run]'s first lot to pay, in full, by one transfer. */
        fun payLot(
            run: String,
            client: TestClient = payer,
        ) {
            val lot = checkNotNull(lotOf(run))
            val answer =
                client.post(
                    "$runs/$run/payment",
                    """{"bankAccountId":"$defaultBank","date":"2026-12-31","lotId":"$lot","transferReference":"TRF-${++cuis}","cheques":[]}""",
                    key(),
                )
            check(answer.andReturn().response.status == 201) { "payment refused: ${answer.andReturn().response.contentAsString.take(400)}" }
        }

        /** The run's employees by code: the labour file's id and the net. */
        fun staff(run: String): Map<String, Pair<String, Long>> {
            val body =
                hr
                    .get("$runs/$run")
                    .andReturn()
                    .response.contentAsString
            val codes = JsonPath.read<List<String>>(body, "$.employees[*].employeeCode")
            val files = JsonPath.read<List<String>>(body, "$.employees[*].fileId")
            val nets = JsonPath.read<List<Number>>(body, "$.employees[*].net")
            return codes.indices.associate { codes[it] to (files[it] to nets[it].toLong()) }
        }

        fun net(run: String): Long = hr.get("$runs/$run").read<Int>("$.net").toLong()

        fun mark(
            run: String,
            file: String,
        ): ResultActions =
            approver.post(
                "$runs/$run/held-cases",
                """{"employeeId":"$file","note":"Pendiente de verificar su documentación"}""",
                version(run),
            )

        fun caseAct(
            id: String,
            action: String,
            client: TestClient,
            body: String? = null,
        ): ResultActions {
            val current = query("SELECT version FROM payroll_held_case WHERE id = '$id'") { it.getLong(1) }.single()
            return client.post(
                "$cases/$id/$action",
                body,
                mapOf(
                    "If-Match" to "\"$current\"",
                    "Idempotency-Key" to UUID.randomUUID().toString(),
                ),
            )
        }

        fun get(run: String): ResultActions = reader.get(report, "runId" to run)
    }

    private val answerBody = """{"outcome":"CONFIRMAR","note":"Confirmado con su documentación"}"""

    /** The net of [file] in the view the books hold (`payroll_posted_line`), as the owner reads it. */
    private fun Company.bookedNet(
        run: String,
        file: String,
    ): Long =
        query(
            "SELECT coalesce(sum(CASE WHEN concept IN ('IGSS_LABORAL', 'ISR', 'ANTICIPO_APLICADO', 'PRESTAMO_ABONO', 'CUOTA_ASOCIACION') " +
                "THEN -amount ELSE amount END), 0) FROM payroll_posted_line WHERE run_id = '$run' AND payroll_employee_id = '$file' " +
                "AND concept NOT IN ('IGSS_PATRONAL', 'INTECAP', 'IRTRA', 'PROVISION_AGUINALDO', 'PROVISION_BONO14', " +
                "'PROVISION_SEVERANCE', 'PROVISION_VACATION')",
        ) { it.getLong(1) }.single()

    @Test
    fun `TC-PRL-094-01 a paid run reconciles to the cent`() {
        val c = Company()
        val run = c.draft(400_228, 600_000)
        c.approved(run)
        c.payLot(run)
        val staff = c.staff(run)
        assertEquals(405_897L, staff.getValue("A-1").second)
        val answer = c.get(run).andExpect(status().isOk)
        assertEquals("PAID", answer.read<String>("$.state"))
        assertEquals(run, answer.read<String>("$.run.id"))
        assertEquals("ORDINARIA", answer.read<String>("$.run.kind"))
        assertEquals("PAGADA", answer.read<String>("$.run.status"))
        assertEquals("2026-11-01", answer.read<String>("$.run.periodStart"))
        assertEquals("2026-11-30", answer.read<String>("$.run.periodEnd"))
        assertEquals(listOf("A-1", "A-2"), answer.read<List<String>>("$.employees[*].code"))
        for ((code, pair) in staff) {
            val (file, net) = pair
            val row = "$.employees[?(@.code == '$code')]"
            assertEquals(net, answer.read<List<Number>>("$row.authorised").single().toLong())
            assertEquals(net, answer.read<List<Number>>("$row.batched").single().toLong())
            assertEquals(net, answer.read<List<Number>>("$row.posted").single().toLong())
            assertEquals(0L, answer.read<List<Number>>("$row.difference").single().toLong())
            assertEquals(file, answer.read<List<String>>("$row.employeeId").single())
            // The books' figure is the one the report shows, per lot too.
            assertEquals(net, c.bookedNet(run, file))
            assertEquals(net, answer.read<List<Number>>("$row.lots[0].posted").single().toLong())
            assertEquals(net, answer.read<List<Number>>("$row.lots[0].batched").single().toLong())
        }
        val total = c.net(run)
        assertEquals(total, staff.values.sumOf { it.second })
        assertEquals(total, answer.read<Int>("$.totals.authorised").toLong())
        assertEquals(total, answer.read<Int>("$.totals.batched").toLong())
        assertEquals(total, answer.read<Int>("$.totals.posted").toLong())
        assertEquals(0, answer.read<Int>("$.totals.difference"))
        // The lot, its bank, reference and entries.
        assertEquals("LOT-2026-11-MES", answer.read<String>("$.lots[0].number"))
        assertEquals("PAGADO", answer.read<String>("$.lots[0].status"))
        assertEquals(total, answer.read<Int>("$.lots[0].amount").toLong())
        assertEquals(c.bankId.toString(), answer.read<String>("$.lots[0].bankAccount.id"))
        assertEquals("Cuenta de nómina", answer.read<String>("$.lots[0].bankAccount.name"))
        assertTrue(answer.read<String>("$.lots[0].transferReference").startsWith("TRF-"))
        assertEquals("2026-12-31", answer.read<String>("$.lots[0].paidOn"))
        assertTrue(answer.read<String>("$.lots[0].entryNumber").isNotBlank())
        assertTrue(answer.read<String>("$.lots[0].provisionEntryNumber").isNotBlank())
        // The people: the preparer, the reviewer, the approver and the lot's payer, with their times.
        val preparer = c.query("SELECT prepared_by::text FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single()
        assertEquals(preparer, answer.read<String>("$.people.preparedBy.id"))
        assertNotNull(answer.read<String>("$.people.reviewedBy.at"))
        assertNotNull(answer.read<String>("$.people.approvedBy.at"))
        assertEquals("LOT-2026-11-MES", answer.read<String>("$.people.payers[0].lotNumber"))
        assertEquals(emptyList<Any>(), answer.read<List<Any>>("$.heldCases"))
    }

    @Test
    fun `TC-PRL-094-02 before the approval nothing is authorised`() {
        val c = Company()
        val run = c.draft(400_228, 600_000)
        // A draft has taken no snapshot: no rows.
        val draft = c.get(run).andExpect(status().isOk)
        assertEquals("PENDING_AUTHORISATION", draft.read<String>("$.state"))
        assertEquals(emptyList<Any>(), draft.read<List<Any>>("$.employees"))
        assertEquals(emptyList<Any>(), draft.read<List<Any>>("$.lots"))
        // Submitted: the snapshot holds the nets, and nothing is authorised yet.
        c.submitted(run)
        val sent = c.get(run).andExpect(status().isOk)
        assertEquals("PENDING_AUTHORISATION", sent.read<String>("$.state"))
        assertEquals(listOf(0, 0), sent.read<List<Int>>("$.employees[*].authorised"))
        assertEquals(listOf(0, 0), sent.read<List<Int>>("$.employees[*].posted"))
        assertNull(sent.read<Any?>("$.employees[0].batched"))
        assertNull(sent.read<Any?>("$.totals.batched"))
        assertEquals(emptyList<Any>(), sent.read<List<Any>>("$.lots"))
        // Reviewed, still not approved.
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        assertEquals("PENDING_AUTHORISATION", c.get(run).read<String>("$.state"))
    }

    @Test
    fun `TC-PRL-094-03 a lot not yet paid`() {
        val c = Company()
        val run = c.draft(400_228, 600_000)
        c.approved(run)
        val staff = c.staff(run)
        val answer = c.get(run).andExpect(status().isOk)
        assertEquals("PENDING_PAYMENT", answer.read<String>("$.state"))
        assertEquals("APROBADA", answer.read<String>("$.run.status"))
        for ((code, pair) in staff) {
            val row = "$.employees[?(@.code == '$code')]"
            assertEquals(pair.second, answer.read<List<Number>>("$row.authorised").single().toLong())
            assertEquals(pair.second, answer.read<List<Number>>("$row.batched").single().toLong())
            assertEquals(0L, answer.read<List<Number>>("$row.posted").single().toLong())
            assertEquals(pair.second, answer.read<List<Number>>("$row.difference").single().toLong())
            assertEquals(0L, answer.read<List<Number>>("$row.lots[0].posted").single().toLong())
        }
        assertEquals("POR_PAGAR", answer.read<String>("$.lots[0].status"))
        assertNull(answer.read<Any?>("$.lots[0].paidOn"))
        assertNull(answer.read<Any?>("$.lots[0].transferReference"))
        assertNull(answer.read<Any?>("$.lots[0].entryNumber"))
        assertEquals(c.net(run), answer.read<Int>("$.totals.difference").toLong())
        assertEquals(emptyList<Any>(), answer.read<List<Any>>("$.people.payers"))
    }

    /** A run of three administrators, the third held by the approver and the run approved, its first lot paid: the case waits. */
    private fun Company.heldRun(): Triple<String, String, Map<String, Pair<String, Long>>> {
        val run = draft(400_228, 600_000, 500_000)
        reviewed(run)
        val staff = staff(run)
        val id = mark(run, staff.getValue("A-3").first).andExpect(status().isCreated).read<String>("$.id")
        act(run, "approve", approver).andExpect(status().isOk)
        payLot(run)
        return Triple(run, id, staff)
    }

    @Test
    fun `TC-PRL-094-04 a held case explains a difference`() {
        val c = Company()
        val (run, id, staff) = c.heldRun()
        val answer = c.get(run).andExpect(status().isOk)
        assertEquals("PARTIAL_PAYMENT", answer.read<String>("$.state"))
        val held = staff.getValue("A-3").second
        val row = "$.employees[?(@.code == 'A-3')]"
        assertEquals(held, answer.read<List<Number>>("$row.authorised").single().toLong())
        assertEquals(0L, answer.read<List<Number>>("$row.batched").single().toLong())
        assertEquals(0L, answer.read<List<Number>>("$row.posted").single().toLong())
        assertEquals(held, answer.read<List<Number>>("$row.difference").single().toLong())
        assertTrue(answer.read<List<List<Any>>>("$row.lots").single().isEmpty())
        // The others are paid and equal.
        for (code in listOf("A-1", "A-2")) {
            val paid = "$.employees[?(@.code == '$code')]"
            assertEquals(staff.getValue(code).second, answer.read<List<Number>>("$paid.posted").single().toLong())
            assertEquals(0L, answer.read<List<Number>>("$paid.difference").single().toLong())
        }
        assertEquals(held, answer.read<Int>("$.totals.difference").toLong())
        // The case is listed with its stage.
        assertEquals(listOf(id), answer.read<List<String>>("$.heldCases[*].id"))
        assertEquals("A-3", answer.read<String>("$.heldCases[0].code"))
        val stage = c.query("SELECT stage FROM payroll_held_case WHERE id = '$id'") { it.getString(1) }.single()
        assertEquals(stage, answer.read<String>("$.heldCases[0].stage"))
        assertNull(answer.read<Any?>("$.heldCases[0].outcome"))
        assertNull(answer.read<Any?>("$.heldCases[0].finalNet"))
        assertEquals("PAGADO", answer.read<String>("$.lots[0].status"))
        assertEquals(1, answer.read<List<Any>>("$.lots").size)
    }

    @Test
    fun `TC-PRL-094-05 a released case in a second lot, paid`() {
        val c = Company()
        val (run, id, staff) = c.heldRun()
        c.caseAct(id, "answer", c.reviewer, answerBody).andExpect(status().isOk)
        c.caseAct(id, "release", c.manager).andExpect(status().isOk)
        // The case is released into a second lot to pay: the run waits for it.
        val waiting = c.get(run).andExpect(status().isOk)
        assertEquals("PARTIAL_PAYMENT", waiting.read<String>("$.state"))
        assertEquals(2, waiting.read<List<Any>>("$.lots").size)
        assertEquals("LOT-2026-11-MES-C01", waiting.read<String>("$.lots[1].number"))
        assertEquals("POR_PAGAR", waiting.read<String>("$.lots[1].status"))
        c.payLot(run)
        val held = staff.getValue("A-3").second
        val answer = c.get(run).andExpect(status().isOk)
        assertEquals("PAID", answer.read<String>("$.state"))
        assertEquals("PAGADA", answer.read<String>("$.run.status"))
        val row = "$.employees[?(@.code == 'A-3')]"
        assertEquals(held, answer.read<List<Number>>("$row.authorised").single().toLong())
        assertEquals(held, answer.read<List<Number>>("$row.batched").single().toLong())
        assertEquals(held, answer.read<List<Number>>("$row.posted").single().toLong())
        assertEquals(0L, answer.read<List<Number>>("$row.difference").single().toLong())
        // His whole net is posted in the second lot, and only there.
        assertEquals(listOf("LOT-2026-11-MES-C01"), answer.read<List<String>>("$row.lots[*].number"))
        assertEquals(held, answer.read<List<Number>>("$row.lots[0].posted").single().toLong())
        assertEquals(held, c.bookedNet(run, staff.getValue("A-3").first))
        // The totals are the run's: every authorised net is posted.
        assertEquals(c.net(run), answer.read<Int>("$.totals.authorised").toLong())
        assertEquals(c.net(run), answer.read<Int>("$.totals.posted").toLong())
        assertEquals(0, answer.read<Int>("$.totals.difference"))
        assertEquals(2, answer.read<List<Any>>("$.people.payers").size)
        // The released case stays listed, with its outcome and final net.
        assertEquals("RESUELTA", answer.read<String>("$.heldCases[0].stage"))
        assertEquals("CONFIRMAR", answer.read<String>("$.heldCases[0].outcome"))
        assertEquals(held, answer.read<Int>("$.heldCases[0].finalNet").toLong())
    }

    @Test
    fun `TC-PRL-094-06 a lot line moved by a cent after the approval is a difference`() {
        val c = Company()
        val run = c.draft(400_228, 600_000)
        c.approved(run)
        val staff = c.staff(run)
        val first = staff.getValue("A-1")
        // The owner role moves the line by a cent: lot lines are written once, so the guard of the update is lifted for it.
        c.owner(
            "ALTER TABLE payroll_lot_line DISABLE TRIGGER payroll_lot_line_no_update_tg; " +
                "UPDATE payroll_lot_line SET net = net + 1 WHERE payroll_employee_id = '${first.first}'; " +
                "ALTER TABLE payroll_lot_line ENABLE TRIGGER payroll_lot_line_no_update_tg",
        )
        val answer = c.get(run).andExpect(status().isOk)
        assertEquals("DIFFERENCE", answer.read<String>("$.state"))
        val row = "$.employees[?(@.code == 'A-1')]"
        assertEquals(first.second, answer.read<List<Number>>("$row.authorised").single().toLong())
        assertEquals(first.second + 1, answer.read<List<Number>>("$row.batched").single().toLong())
        assertEquals(
            staff.getValue("A-2").second,
            answer.read<List<Number>>("$.employees[?(@.code == 'A-2')].batched").single().toLong(),
        )
        assertEquals(c.net(run) + 1, answer.read<Int>("$.totals.batched").toLong())
    }

    @Test
    fun `TC-PRL-094-07 a zero-net run and a voided one`() {
        val zero = Company()
        val run = zero.draft(400_228)
        val net = zero.net(run)
        // The owner raises the employee's IGSS line by his whole net while the run is a draft: a zero-net run (BR-PRL-031).
        zero.owner(
            "ALTER TABLE payroll_run_line DISABLE TRIGGER payroll_run_line_guard_tg; " +
                "UPDATE payroll_run_line SET amount = amount + $net WHERE run_id = '$run' AND concept = 'IGSS_LABORAL'; " +
                "ALTER TABLE payroll_run_line ENABLE TRIGGER payroll_run_line_guard_tg; " +
                "UPDATE payroll_run SET deductions = deductions + $net, net = 0, version = version + 1 WHERE id = '$run'",
        )
        zero.approved(run)
        val none = zero.get(run).andExpect(status().isOk)
        assertEquals("CERRADA", none.read<String>("$.run.status"))
        assertEquals("NO_DISBURSEMENT", none.read<String>("$.state"))
        assertEquals(0, none.read<Int>("$.totals.authorised"))
        assertEquals(emptyList<Any>(), none.read<List<Any>>("$.lots"))
        // A paid run whose payment is voided and the run voided: the authorised column stays, the books hold nothing.
        val c = Company()
        val paid = c.draft(400_228, 600_000)
        c.approved(paid)
        c.payLot(paid, client = c.payerVoider)
        c.act(paid, "payment/void", c.voider, """{"reason":"Cuenta equivocada"}""").andExpect(status().isOk)
        c.act(paid, "void", c.voider, """{"reason":"Error de monto"}""").andExpect(status().isOk)
        val voided = c.get(paid).andExpect(status().isOk)
        assertEquals("VOIDED", voided.read<String>("$.state"))
        assertEquals("ANULADA", voided.read<String>("$.run.status"))
        assertEquals(c.net(paid), voided.read<Int>("$.totals.authorised").toLong())
        assertEquals(0, voided.read<Int>("$.totals.posted"))
        assertEquals(listOf(0, 0), voided.read<List<Int>>("$.employees[*].posted"))
        assertEquals(emptyList<Any>(), voided.read<List<Any>>("$.lots"))
    }

    @Test
    fun `TC-PRL-094-08 the permission is read by its code`() {
        val c = Company()
        val run = c.draft(400_228)
        c.get(run).andExpect(status().isOk)
        // The code alone reads; payroll.read alone does not, and the answer names the code.
        signedIn(c.tenant, PrlPermissions.PAYMENT_CONTROL).get(report, "runId" to run).andExpect(status().isOk)
        signedIn(c.tenant, PrlPermissions.READ)
            .get(report, "runId" to run)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll.payment_control"))
        // The seeded profiles by their codes: the finance manager, the accountant, the auditor and the administrator read; the human
        // resources officer and the treasurer, who hold payroll.read or payroll.pay, do not.
        val reading =
            mapOf(
                "FIN_GER" to arrayOf(PrlPermissions.READ, PrlPermissions.APPROVE, PrlPermissions.VOID, PrlPermissions.PAYMENT_CONTROL),
                "CONTADOR" to arrayOf(PrlPermissions.READ, PrlPermissions.REVIEW, PrlPermissions.PAYMENT_CONTROL),
                "AUDITOR" to arrayOf(PrlPermissions.READ, PrlPermissions.PAYMENT_CONTROL),
                "ADMIN" to
                    arrayOf(
                        PrlPermissions.READ,
                        PrlPermissions.PREPARE,
                        PrlPermissions.APPROVE,
                        PrlPermissions.PAY,
                        PrlPermissions.PAYMENT_CONTROL,
                    ),
            )
        for ((profile, codes) in reading) {
            signedIn(c.tenant, *codes).get(report, "runId" to run).andExpect(status().isOk)
            assertTrue(profile.isNotBlank())
        }
        val refused =
            mapOf(
                "RRHH" to arrayOf(PrlPermissions.READ, PrlPermissions.EMPLOYEE, PrlPermissions.ATTENDANCE),
                "TESORERIA" to arrayOf(PrlPermissions.PAY, PrlPermissions.READ),
            )
        for ((_, codes) in refused) {
            signedIn(c.tenant, *codes)
                .get(report, "runId" to run)
                .expectError(403, "AUTH_FORBIDDEN")
                .andExpect(jsonPath("$.params.permission").value("payroll.payment_control"))
        }
        // Nobody signed in.
        client().get(report, "runId" to run).andExpect(status().isUnauthorized)
    }

    @Test
    fun `TC-PRL-094-09 a bad runId, another company's run, an unknown run`() {
        val c = Company()
        val run = c.draft(400_228)
        c.reader
            .get(report)
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("runId"))
        c.reader
            .get(report, "runId" to run, "runId" to UUID.randomUUID().toString())
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("runId"))
        c.reader
            .get(report, "runId" to "x")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("runId"))
        c.reader
            .get(report, "runId" to run, "month" to "2026-11")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("month"))
        // Another company's run is not found, nor is an unknown one.
        val other = Company()
        other.reader.get(report, "runId" to run).expectError(404, "RESOURCE_NOT_FOUND")
        c.reader.get(report, "runId" to UUID.randomUUID().toString()).expectError(404, "RESOURCE_NOT_FOUND")
        // Its own company reads it.
        c.reader.get(report, "runId" to run).andExpect(status().isOk)
    }

    /** The `dimensionBalance` rows of a run's answer as (document, projectId, debit, credit, net, balanced). */
    private fun ResultActions.rows(): List<List<Any?>> =
        read<List<Map<String, Any?>>>("$.dimensionBalance").map {
            listOf(
                it["document"],
                it["projectId"],
                (it["debit"] as Number).toLong(),
                (it["credit"] as Number).toLong(),
                (it["net"] as Number).toLong(),
                it["balanced"],
            )
        }

    @Test
    fun `TC-PRL-019-30 the readout nets for an administrator's run`() {
        val c = Company()
        val run = c.draft(400_228, 600_000)
        val answer = c.hr.get("$runs/$run").andExpect(status().isOk)
        val (branch, centre, line) = c.dimensions
        val rows = answer.read<List<Map<String, Any?>>>("$.dimensionBalance")
        // One NOM tuple and one PROV tuple: the two administrators share the pair; no project.
        assertEquals(listOf("NOM", "PROV"), rows.map { it["document"] })
        assertTrue(rows.all { it["balanced"] == true && (it["net"] as Number).toLong() == 0L && it["projectId"] == null })
        assertTrue(
            rows.all {
                it["branchId"] == branch.toString() &&
                    it["costCenterId"] == centre.toString() &&
                    it["businessLineId"] == line.toString()
            },
        )
        assertTrue(answer.read<Boolean>("$.dimensionBalanced"))
        // The readout is read from the preview's own lines: its totals are the preview's.
        val preview = answer.read<List<Map<String, Any?>>>("$.entryPreview")
        assertEquals(preview.sumOf { (it["debit"] as Number).toLong() }, rows.sumOf { (it["debit"] as Number).toLong() })
        assertEquals(preview.sumOf { (it["credit"] as Number).toLong() }, rows.sumOf { (it["credit"] as Number).toLong() })
        // The provisions' expense and liability are the PROV: its debit is the run's provisions.
        assertEquals(
            c.hr
                .get("$runs/$run")
                .read<Int>("$.provisions")
                .toLong(),
            (rows[1]["debit"] as Number).toLong(),
        )
    }

    @Test
    fun `TC-PRL-019-31 the readout flags a tuple that does not net and refuses nothing`() {
        val c = Company()
        val run = c.draft(400_228, 600_000)
        val staff = c.staff(run)
        // The owner role splits the two administrators over two projects, as a guard's salary is split: each one's debits carry his
        // project, the credits do not.
        listOf("A-1" to c.projects[0], "A-2" to c.projects[1]).forEach { (code, project) ->
            c.owner(
                "ALTER TABLE payroll_run_line DISABLE TRIGGER payroll_run_line_guard_tg; " +
                    "UPDATE payroll_run_line SET project_id = '$project' WHERE run_id = '$run' AND payroll_employee_id = '${staff.getValue(
                        code,
                    ).first}'; " +
                    "ALTER TABLE payroll_run_line ENABLE TRIGGER payroll_run_line_guard_tg",
            )
        }
        val answer = c.hr.get("$runs/$run").andExpect(status().isOk)
        assertTrue(!answer.read<Boolean>("$.dimensionBalanced"))
        val rows = answer.rows()
        assertEquals(6, rows.size)
        for (document in listOf("NOM", "PROV")) {
            val own = rows.filter { it[0] == document }
            assertEquals(3, own.size)
            // The project tuples carry a debit and no credit; the tuple with no project carries the credits; none of them nets...
            assertEquals(listOf(c.projects[0].toString(), c.projects[1].toString(), null).sortedWith(nullsLast()), own.map { it[1] })
            assertTrue(own.all { it[5] == false })
            assertTrue(own.filter { it[1] != null }.all { it[3] == 0L && (it[2] as Long) > 0 })
            assertTrue(own.single { it[1] == null }.let { (it[4] as Long) < 0 })
            // ... but the pair as a whole does (BR-PRL-041 intact).
            assertEquals(0L, own.sumOf { it[4] as Long })
        }
        // Nothing is refused for the tuples: the run is sent and the preview still answers.
        c.submitted(run)
        assertEquals("EN_REVISION", c.hr.get("$runs/$run").read<String>("$.status"))
    }

    @Test
    fun `TC-PRL-019-32 a benefit run has no readout, TC-PRL-019-34 the readout is the owner's answer`() {
        val c = Company()
        val run = c.draft(400_228)
        c.approved(run)
        c.payLot(run)
        val period = c.query("SELECT period_id::text FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single()
        val benefit =
            c.hr
                .post(runs, """{"periodId":"$period","kind":"AGUINALDO","frequency":"MENSUAL"}""", key())
                .andExpect(status().isCreated)
        assertEquals("AGUINALDO", benefit.read<String>("$.kind"))
        assertEquals(emptyList<Any>(), benefit.read<List<Any>>("$.dimensionBalance"))
        assertTrue(benefit.read<Boolean>("$.dimensionBalanced"))
        // The ordinary run has its readout; another company's run is not found.
        assertEquals(
            2,
            c.hr
                .get("$runs/$run")
                .read<List<Any>>("$.dimensionBalance")
                .size,
        )
        Company().hr.get("$runs/$run").expectError(404, "RESOURCE_NOT_FOUND")
    }
}
