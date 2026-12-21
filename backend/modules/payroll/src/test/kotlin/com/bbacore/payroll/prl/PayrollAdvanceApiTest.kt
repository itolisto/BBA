package com.bbacore.payroll.prl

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
import java.sql.SQLException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/**
 * T-PRL P2 (R-44, R-45; BR-PRL-021, BR-PRL-026, BR-PRL-041): the fortnight advance of the `MENSUAL_ANTICIPO` files (UC-PRL-017 on `Q1`,
 * its payment UC-PRL-026, its void UC-PRL-029, the batches UC-PRL-050), the month's settlement that nets it, and the per-dimension check
 * of every run. The database's guards are broken as the owner role. Every person is invented and every amount worked by hand.
 */
class PayrollAdvanceApiTest : AbstractApiTest() {
    private val runs = "/api/v1/payroll/runs"
    private val periods = "/api/v1/payroll/periods"
    private val batches = "/api/v1/payroll/batches"
    private val files = "/api/v1/payroll/employees"

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-12-01T18:00:00Z"))
    }

    private var cuis = 4_300_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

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
            )
        val validator = signedIn(tenant, PrlPermissions.VALIDATE, PrlPermissions.READ)
        val reviewer = signedIn(tenant, PrlPermissions.REVIEW, PrlPermissions.READ)
        val approver = signedIn(tenant, PrlPermissions.APPROVE, PrlPermissions.READ)
        val voider = signedIn(tenant, PrlPermissions.VOID, PrlPermissions.READ)
        val payer = signedIn(tenant, PrlPermissions.PAY, PrlPermissions.READ)
        val payerVoider = signedIn(tenant, PrlPermissions.PAY, PrlPermissions.VOID, PrlPermissions.READ)
        val verifier = signedIn(tenant, "employee.verify", "employee.read")
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        val costCentre: UUID = TestDimensions.costCenter(tenant, "11")
        val businessLine: UUID = TestDimensions.businessLine(tenant, "01")
        val costCentre2: UUID = TestDimensions.costCenter(tenant, "12")
        val businessLine2: UUID = TestDimensions.businessLine(tenant, "02")

        init {
            LedgerSeed.openYear(tenant, 2026)
            roles.forEach { (role, code) ->
                owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${chart.getValue(code)}')")
            }
        }

        fun owner(sql: String) = TestTenants.asOwner(tenant) { it.createStatement().executeUpdate(sql) }

        fun refusedWith(sql: String): String =
            (runCatching { owner(sql) }.exceptionOrNull() as SQLException?)?.message ?: error("not refused: $sql")

        fun <T> query(
            sql: String,
            read: (java.sql.ResultSet) -> T,
        ): List<T> =
            TestTenants.asOwner(tenant) { connection ->
                connection.createStatement().use { st ->
                    st.executeQuery(sql).use { rs -> buildList { while (rs.next()) add(read(rs)) } }
                }
            }

        /**
         * A labour file of an administrator (`SALARIO_FIJO`) of [frequency], on the first pair of cost centre and business line unless
         * [pair] says the second or [dimensions] is false (a file with neither, or with one of them: [withCostCentre], [withBusinessLine]).
         */
        fun file(
            code: String,
            salary: Long = 400_228,
            frequency: String = "MENSUAL_ANTICIPO",
            hire: String = "2026-02-01",
            pair: Int = 1,
            withCostCentre: Boolean = true,
            withBusinessLine: Boolean = true,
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
            val cc = if (pair == 1) costCentre else costCentre2
            val bl = if (pair == 1) businessLine else businessLine2
            val dims =
                (if (withCostCentre) ""","costCentreId":"$cc"""" else "") + (if (withBusinessLine) ""","businessLineId":"$bl"""" else "")
            return hr
                .post(
                    files,
                    """{"employeeId":"$partner","employeeCode":"$code","scheme":"SALARIO_FIJO",""" +
                        """"frequency":"$frequency","restWeekday":7,""" +
                        """"position":"Puesto demo","hireDate":"$hire","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                        """"branchId":"$branch"$dims,""" +
                        """"monthlySalary":$salary}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        }

        fun ifMatch(file: String): Map<String, String> = mapOf("If-Match" to etag(file))

        fun etag(file: String): String = "\"${hr.get("$files/$file").read<Int>("$.version")}\""

        fun terminate(
            file: String,
            date: String,
        ) = TerminationFixtures.terminate(tenant, file, date)

        fun raise(
            file: String,
            from: String,
            salary: Long,
        ) = owner(
            "INSERT INTO payroll_salary (id, tenant_id, payroll_employee_id, valid_from, monthly_salary, kind, reason) VALUES " +
                "('${UUID.randomUUID()}', '$tenant', '$file', '$from', $salary, 'CAMBIO', 'Ajuste')",
        )

        /** The file moves to another cost centre: the load's seal covers it, the personnel roster does not (V338 HR-2). */
        fun moveCostCentre(file: String) =
            owner("UPDATE payroll_employee SET cost_centre_id = '$costCentre2', version = version + 1 WHERE id = '$file'")

        fun open(
            kind: String,
            month: String = "2026-11",
        ): String = hr.post(periods, """{"kind":"$kind","month":"$month"}""", key()).andExpect(status().is2xxSuccessful).read("$.id")

        fun validate(period: String): ResultActions {
            val version = hr.get("$periods/$period/attendance").read<Int>("$.period.version")
            return validator.post("$periods/$period/validate", null, mapOf("If-Match" to "\"$version\""))
        }

        /** The month's `MES` period, opened and validated. */
        fun month(): String = open("MES").also { validate(it).andExpect(status().isOk) }

        fun bank(ledger: String = "111020101"): UUID {
            query("SELECT id::text FROM bank_account WHERE tenant_id = '$tenant' AND ledger_account_id = '${chart.getValue(ledger)}'") {
                it.getString(1)
            }.firstOrNull()?.let { return UUID.fromString(it) }
            return UUID.randomUUID().also {
                owner(
                    "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, " +
                        "active, currency) VALUES ('$it', '$tenant', 'Cuenta $ledger', 'Banco', 'MONETARIA', '${++cuis}', " +
                        "'${chart.getValue(ledger)}', true, 'GTQ')",
                )
            }
        }

        fun verifyBanks() {
            query(
                "SELECT id::text FROM employee WHERE tenant_id = '$tenant' AND NOT bank_verified ORDER BY id",
            ) { it.getString(1) }.forEach { employee ->
                val version = verifier.get("/api/v1/employees/$employee").read<Int>("$.version")
                verifier
                    .post("/api/v1/employees/$employee/verify-bank", null, mapOf("If-Match" to "\"$version\""))
                    .andExpect(status().isOk)
            }
        }

        /** BR-PRL-076: the fortnight's control is confirmed before a preparation, unless a test is about the gate. */
        var confirmControl = true

        /** Who declares and who confirms the control before an advance, when not human resources (they become makers, BR-PRL-053). */
        var declarant: TestClient? = null
        var confirmer: TestClient? = null

        fun advance(
            period: String,
            client: TestClient = hr,
        ): ResultActions {
            if (confirmControl) ControlFixtures.confirm(declarant ?: hr, period, "MENSUAL_ANTICIPO", confirmer ?: declarant ?: hr)
            return client.post(runs, """{"periodId":"$period","kind":"ANTICIPO","frequency":"MENSUAL_ANTICIPO"}""", key())
        }

        fun prepare(
            period: String,
            frequency: String = "MENSUAL_ANTICIPO",
            client: TestClient = hr,
        ): ResultActions {
            if (confirmControl) ControlFixtures.confirm(hr, period, frequency)
            return client.post(runs, """{"periodId":"$period","kind":"ORDINARIA","frequency":"$frequency"}""", key())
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
            if (action == "submit" && verifyOnSubmit) verifyBanks()
            if (action == "submit") cutReady(run, client)
            if (action == "recompute" && confirmControl) confirmRunControl(run)
            val lot =
                if (action == "payment/void") {
                    query("SELECT id::text FROM payroll_lot WHERE run_id = '$run' AND status = 'PAGADO' ORDER BY sequence LIMIT 1") {
                        it.getString(1)
                    }.firstOrNull()?.let { "?lotId=$it" }.orEmpty()
                } else {
                    ""
                }
            return client.post("$runs/$run/$action$lot", body ?: OperatorFixtures.forAction(action, client, run), version(run))
        }

        /**
         * RUN-2 (BR-PRL-054, BR-PRL-055): an advance in draft whose load is not sealed gets the default cut (the role's account, [defaultBank],
         * the month confirmed) when it has no bank yet, and its load sealed by [client], who submits it. Any other run is left alone.
         */
        fun cutReady(
            run: String,
            client: TestClient,
        ) {
            val json =
                hr
                    .get("$runs/$run")
                    .andReturn()
                    .response.contentAsString
            if (JsonPath.read<String>(json, "$.kind") != "ANTICIPO" || JsonPath.read<String>(json, "$.status") != "BORRADOR") return
            if (JsonPath.read<Any?>(json, "$.advance.loadConfirmedBy") != null) return
            if (JsonPath.read<Any?>(json, "$.advance.advanceAccountId") == null || JsonPath.read<Any?>(json, "$.bankAccountId") == null) {
                setCut(run, excess = true, client = client).andExpect(status().isOk)
            }
            client.post("$runs/$run/load-confirmation", null, version(run)).andExpect(status().isOk)
        }

        /** A submission by the preparer with nothing done for it: the cut as the test left it (the seal and the bank are the test's business); the operator's report is sent when the cut allows one. */
        fun rawSubmit(run: String): ResultActions {
            verifyBanks()
            return hr.post("$runs/$run/submit", OperatorFixtures.checkBody(hr, run), version(run))
        }

        /** UC-PRL-082: the preparer seals the load of [run] as it stands. */
        fun cutReadyLoad(run: String) {
            hr.post("$runs/$run/load-confirmation", null, version(run)).andExpect(status().isOk)
        }

        /** UC-PRL-081: the cut of [run] as the preparer sets it: the default rate, [rules], the role's account, [bank], the month confirmed. */
        fun setCut(
            run: String,
            rate: Int = 5_000,
            rules: String = "",
            bank: UUID? = defaultBank,
            excess: Boolean = false,
            zero: Boolean = false,
            client: TestClient = hr,
            account: UUID = chart.getValue("112040102"),
        ): ResultActions =
            client.put(
                "$runs/$run/advance-rules",
                """{"generalRateBp":$rate,"rules":[$rules],"advanceAccountId":"$account",""" +
                    """"bankAccountId":${bank?.let { "\"$it\"" }},"excessConfirmed":$excess,"zeroConfirmed":$zero,"monthConfirmed":true}""",
                version(run)["If-Match"],
            )

        /** [run]'s first lot paid in full (the flow has no close since V338:Q5); answers the run. */
        fun close(run: String): ResultActions {
            pay(run, defaultBank, reference = "TRF-${++cuis}").andExpect(status().isCreated)
            return hr.get("$runs/$run")
        }

        val defaultBank: UUID by lazy { bank() }

        /** False in a test that submits with bank details unverified (the submission takes the verified details, BR-SUP-023). */
        var verifyOnSubmit = true

        /** The NOM or advance entry of [run]'s live payment. */
        fun nomEntry(run: String): String =
            query("SELECT entry_id::text FROM payroll_payment WHERE run_id = '$run' AND status = 'PAGADO' ORDER BY created_at LIMIT 1") {
                it.getString(1)
            }.single()

        fun lotOf(run: String): String? =
            query("SELECT id::text FROM payroll_lot WHERE run_id = '$run' AND status = 'POR_PAGAR' ORDER BY sequence LIMIT 1") {
                it.getString(1)
            }.firstOrNull()

        fun approve(run: String) {
            verifyBanks()
            act(run, "submit", hr).andExpect(status().isOk)
            act(run, "review", reviewer).andExpect(status().isOk)
            act(run, "approve", approver).andExpect(status().isOk)
        }

        fun pay(
            run: String,
            bank: UUID,
            client: TestClient = payer,
            reference: String? = "TRF-001",
            cheques: String = "",
            lot: String? = lotOf(run),
        ): ResultActions {
            val ref = reference?.let { ""","transferReference":"$it"""" }.orEmpty()
            val lotField = lot?.let { ""","lotId":"$it"""" }.orEmpty()
            return client.post(
                "$runs/$run/payment",
                """{"bankAccountId":"$bank","date":"2026-12-31"$lotField$ref,"cheques":[$cheques]}""",
                key(),
            )
        }

        /** An advance of the `Q1` of November for [codes] (made as `AD-n` files), approved and paid: its run's id. */
        fun paidAdvance(bank: UUID = bank()): String {
            val q1 = open("Q1")
            val run = advance(q1).andExpect(status().isCreated).read<String>("$.id")
            approve(run)
            verifyBanks()
            pay(run, bank).andExpect(status().isCreated)
            return run
        }

        /** An employee's concept amounts in a run's body. */
        fun concepts(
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
    }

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

    // ---- the advance -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-017-11 the advance is half the salary of the 15th for each file active that day, with no novelty needed`() {
        val c = Company()
        c.file("AD-1", salary = 500_001)
        c.file("AD-2", hire = "2026-11-16") // hired after the 15th
        val ended = c.file("AD-3")
        c.terminate(ended, "2026-11-10") // ended before the 15th
        val raised = c.file("AD-4", salary = 400_228)
        c.raise(raised, "2026-11-16", 700_000) // the rise of the 16th is not in force on the 15th
        c.file("QU-1", frequency = "QUINCENAL") // another frequency: no advance
        val q1 = c.open("Q1") // ABIERTO: no VALIDADO period needed
        val run = c.advance(q1).andExpect(status().isCreated)
        val id = run.read<String>("$.id")
        assertEquals("ANTICIPO", run.read<String>("$.kind"))
        assertEquals("MENSUAL_ANTICIPO", run.read<String>("$.frequency"))
        assertEquals("BORRADOR", run.read<String>("$.status"))
        assertEquals(null, run.read<String?>("$.validatedBy"))
        assertEquals(listOf("AD-1", "AD-4"), run.read<List<String>>("$.employees[*].employeeCode"))
        // Half of 500 001 rounded half up to the cent (BR-PRL-054) and the old salary's half: nothing but the one line, no deduction, bonus,
        // provision or contribution.
        assertEquals(mapOf("ANTICIPO" to 250_001L), c.concepts(id, "AD-1"))
        assertEquals(mapOf("ANTICIPO" to 200_114L), c.concepts(id, "AD-4"))
        assertEquals(450_115, run.read<Int>("$.gross"))
        assertEquals(0, run.read<Int>("$.deductions"))
        assertEquals(450_115, run.read<Int>("$.net"))
        assertEquals(0, run.read<Int>("$.employerCost"))
        assertEquals(0, run.read<Int>("$.provisions"))
        assertEquals(emptyList<Any>(), run.read<List<Any>>("$.entryPreview"))
        // A second live advance of the period is refused, and a discarded one frees it.
        c.advance(q1).expectError(409, "PRL_RUN_EXISTS")
        c.act(id, "discard", c.hr).andExpect(status().isOk)
        c.advance(q1).andExpect(status().isCreated)
        assertEquals(1, auditEvents(c.tenant, "payroll_run.create").count { it.after!!.contains("ANTICIPO") } - 1)
    }

    @Test
    fun `TC-PRL-017-11 the advance is recomputed by its preparer, goes through its round and is never closed`() {
        val c = Company()
        c.file("AD-1", salary = 500_000)
        val q1 = c.open("Q1")
        val run = c.advance(q1).andExpect(status().isCreated).read<String>("$.id")
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        val approved = c.act(run, "approve", c.approver).andExpect(status().isOk)
        assertEquals("APROBADA", approved.read<String>("$.status"))
        assertEquals(0L, c.query("SELECT count(*) FROM journal_entry WHERE document_id = '$run'") { it.getLong(1) }.single())
        assertEquals("APROBADA", c.hr.get("$runs/$run").read<String>("$.status"))
    }

    @Test
    fun `TC-PRL-017-32 a registered Baja of the first half keeps its person out of the advance and cuts the settlement at its date`() {
        val c = Company()
        c.file("AD-1", salary = 500_001)
        val leaver = c.file("AD-2", salary = 400_228)
        val q1 = c.open("Q1")
        // The Baja of the 10th is recorded on the first half's period (the advance is not yet prepared).
        c.hr
            .post(
                "/api/v1/payroll/movements/terminations",
                """{"employeeId":"$leaver","terminationDate":"2026-11-10","reference":"Carta 32"}""",
                key(),
            ).andExpect(status().isCreated)
        val advance = c.advance(q1).andExpect(status().isCreated)
        assertEquals(listOf("AD-1"), advance.read<List<String>>("$.employees[*].employeeCode"))
        // With no live advance the settlement pays the whole month (A3); the leaver's file is `ACTIVO` and the run pays him 10 days:
        // 400 228 x 10 / 30 = 133 409.3 -> 133 409.
        c.act(advance.read("$.id"), "discard", c.hr).andExpect(status().isOk)
        val settlement = c.prepare(c.month()).andExpect(status().isCreated)
        assertEquals(133_409L, c.concepts(settlement.read("$.id"), "AD-2")["SALARIO"])
        assertEquals(500_001L, c.concepts(settlement.read("$.id"), "AD-1")["SALARIO"])
    }

    @Test
    fun `TC-PRL-017-12 the settlement pays the whole month and nets the advance paid`() {
        val c = Company()
        c.file("AD-1", salary = 500_001)
        c.file("AD-2", salary = 400_228) // advanced too
        c.file("AD-3", salary = 400_228, hire = "2026-11-16") // no advance (hired after the 15th): settles from its hire
        val advance = c.paidAdvance()
        val month = c.month()
        val run = c.prepare(month).andExpect(status().isCreated)
        val id = run.read<String>("$.id")
        assertEquals(advance, run.read<String>("$.advanceRunId"))
        assertEquals("MENSUAL_ANTICIPO", run.read<String>("$.frequency"))
        val first = c.concepts(id, "AD-1")
        assertEquals(500_001L, first["SALARIO"])
        assertEquals(250_001L, first["ANTICIPO_APLICADO"])
        assertEquals(null, first["ANTICIPO"])
        assertEquals(200_114L, c.concepts(id, "AD-2")["ANTICIPO_APLICADO"])
        assertEquals(null, c.concepts(id, "AD-3")["ANTICIPO_APLICADO"])
        // gross − deductions = net, the advance among the deductions, IGSS and ISR on the whole month's earnings.
        val body =
            c.hr
                .get("$runs/$id")
                .andReturn()
                .response.contentAsString
        val deductions = JsonPath.read<Int>(body, "$.deductions").toLong()
        assertEquals(JsonPath.read<Int>(body, "$.gross").toLong() - deductions, JsonPath.read<Int>(body, "$.net").toLong())
        val netted =
            first.getValue("IGSS_LABORAL") + (first["ISR"] ?: 0L) + first.getValue("ANTICIPO_APLICADO")
        assertEquals(netted, JsonPath.read<List<Number>>(body, "$.employees[?(@.employeeCode == 'AD-1')].deductions").single().toLong())
        // IGSS is on the month's earnings (4.83 % of 500 001), the advance leaves it as is.
        assertEquals(24_150L, first.getValue("IGSS_LABORAL"))
        // The preview credits the advance role with the sum netted, and the entry nets to nothing.
        val advances = JsonPath.read<List<Number>>(body, "$.entryPreview[?(@.role == 'PAYROLL_ADVANCES')].credit").sumOf { it.toLong() }
        assertEquals(250_001L + 200_114L, advances)
    }

    @Test
    fun `TC-PRL-017-12 a month with no advance live settles whole, and a voided advance frees the month`() {
        val c = Company()
        c.file("AD-1", salary = 500_000)
        val q1 = c.open("Q1")
        val advance = c.advance(q1).andExpect(status().isCreated).read<String>("$.id")
        c.approve(advance)
        c.act(advance, "void", c.voider, """{"reason":"Error de monto"}""").andExpect(status().isOk)
        val month = c.month()
        val run = c.prepare(month).andExpect(status().isCreated)
        assertEquals(null, run.read<String?>("$.advanceRunId"))
        assertEquals(null, c.concepts(run.read("$.id"), "AD-1")["ANTICIPO_APLICADO"])
        // The advance can no longer be made once the settlement lives (the month is settled whole).
        c.advance(q1).expectError(409, "PRL_RUN_EXISTS")
    }

    @Test
    fun `TC-PRL-017-41 the advance and the settlement need the confirmed control, and an advanced file stays in the settlement`() {
        val c = Company()
        c.confirmControl = false
        c.file("AD-1", salary = 500_000)
        val suspended = c.file("AD-2", salary = 400_228)
        val q1 = c.open("Q1")
        // The advance: no control, then declared and not confirmed, then confirmed (BR-PRL-076; the roster of the Q1 is the 15th's).
        c.advance(q1).expectError(409, "PRL_PERSONNEL_NOT_CONFIRMED").andExpect(jsonPath("$.params.reason").value("DECLARATION_MISSING"))
        ControlFixtures.declare(c.hr, q1, "MENSUAL_ANTICIPO")
        c.advance(q1).expectError(409, "PRL_PERSONNEL_NOT_CONFIRMED").andExpect(jsonPath("$.params.reason").value("NOT_CONFIRMED"))
        ControlFixtures.confirm(c.hr, q1, "MENSUAL_ANTICIPO")
        val run = c.advance(q1).andExpect(status().isCreated).read<String>("$.id")
        val roster = c.hr.get("$periods/$q1/personnel-control", "frequency" to "MENSUAL_ANTICIPO").read<String>("$.rosterFingerprint")
        assertEquals(roster, c.query("SELECT roster_fingerprint FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single())
        c.approve(run)
        c.verifyBanks()
        c.pay(run, c.bank()).andExpect(status().isCreated)
        // The settlement of the month: the control of the month's second half is its own (the window of the 16th to the end).
        val month = c.month()
        c.prepare(month).expectError(409, "PRL_PERSONNEL_NOT_CONFIRMED").andExpect(jsonPath("$.params.reason").value("DECLARATION_MISSING"))
        // An IGSS suspension from the 20th, in force on the 30th, keeps AD-2 in the month's roster paid to the 19th (V338:Q7-SUSP); the advance it
        // received (200 114) is netted in full, the file having earned 400 228 x 19 / 30 = 253 478.4, 253 478 to the pay end.
        c.owner(
            "INSERT INTO payroll_personnel_movement (id, tenant_id, number, kind, status, period_id, frequency, payroll_employee_id, " +
                "effective_from, effective_to, reference, salary_adjustment, proof_key, proof_name, proof_mime, proof_size, " +
                "recorded_by, created_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', 'MOV-2026-900140', 'SUSPENSION', 'REGISTRADA', " +
                "'$month', 'MENSUAL_ANTICIPO', '$suspended', '2026-11-20', '2026-11-30', 'Constancia 40', 0, 'k/40', 'c.pdf', " +
                "'application/pdf', 10, '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
        )
        ControlFixtures.confirm(c.hr, month, "MENSUAL_ANTICIPO")
        val settlement = c.prepare(month).andExpect(status().isCreated)
        val id = settlement.read<String>("$.id")
        assertEquals(200_114L, c.concepts(id, "AD-2")["ANTICIPO_APLICADO"])
        assertEquals(253_478L, c.concepts(id, "AD-2")["SALARIO"])
        assertEquals(250_000L, c.concepts(id, "AD-1")["ANTICIPO_APLICADO"])
        // Recomputed after a raise: the control (and so the roster) is confirmed again first; the gate then submits.
        c.raise(suspended, "2026-11-20", 450_000)
        c
            .act(
                id,
                "submit",
                c.hr,
            ).expectError(409, "PRL_PERSONNEL_NOT_CONFIRMED")
            .andExpect(jsonPath("$.params.reason").value("ROSTER_CHANGED"))
        c.confirmControl = true // the recomputation confirms the control again
        c.act(id, "recompute", c.hr).andExpect(status().isOk)
        c.act(id, "submit", c.hr).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-017-13 the settlement waits for the advance to be paid`() {
        val c = Company()
        c.file("AD-1", salary = 500_000)
        val q1 = c.open("Q1")
        val advance = c.advance(q1).andExpect(status().isCreated).read<String>("$.id")
        c.approve(advance)
        val month = c.month()
        c
            .prepare(month)
            .expectError(409, "PRL_ADVANCE_UNPAID")
            .andExpect(jsonPath("$.params.run").value(advance))
            .andExpect(jsonPath("$.params.status").value("APROBADA"))
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_run WHERE kind = 'ORDINARIA'") { it.getLong(1) }.single())
        c.verifyBanks()
        c.pay(advance, c.bank()).andExpect(status().isCreated)
        c.prepare(month).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-017-14 an advance above the month's pay is netted up to the pay and the rest is carried (RUN-2)`() {
        val c = Company()
        val low = c.file("AD-1", salary = 1_000_000)
        c.file("AD-2", salary = 400_228)
        c.raise(low, "2026-11-20", 400_228) // the month is paid at the salary of its end: the advance was of the old one
        c.paidAdvance()
        val month = c.month()
        val run = c.prepare(month).andExpect(status().isCreated)
        val id = run.read<String>("$.id")
        val first = c.concepts(id, "AD-1")
        // The advance was 500 000; what the file earned in the month is 400 228 (its salary), and the settlement nets no more than that.
        val applied = first.getValue("ANTICIPO_APLICADO")
        assertEquals(400_228L, applied, first.toString())
        assertEquals(400_228L, first.getValue("SALARIO"))
        // The other file is netted in full, as before.
        assertEquals(200_114L, c.concepts(id, "AD-2")["ANTICIPO_APLICADO"])
        // The rest is carried: the database refuses a line above the advance and the carried balance (none yet) together.
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_run_line SET amount = 500001 WHERE run_id = '$id' AND concept = 'ANTICIPO_APLICADO' AND amount = $applied",
                ).isNotBlank(),
        )
    }

    @Test
    fun `TC-PRL-017-16 a file with no business line or no cost centre refuses the run, naming it`() {
        val c = Company()
        c.file("NB-1", frequency = "MENSUAL", withBusinessLine = false)
        c.file("NC-1", frequency = "MENSUAL", withCostCentre = false)
        c.file("OK-1", frequency = "MENSUAL")
        val month = c.month()
        c
            .prepare(month, frequency = "MENSUAL")
            .expectError(422, "PRL_EMPLOYEE_DIMENSION_MISSING")
            .andExpect(jsonPath("$.params.employees[0]").value("NB-1"))
            .andExpect(jsonPath("$.params.employees[1]").value("NC-1"))
            .andExpect(jsonPath("$.params.employees.length()").value(2))
        // An advance too: the file of the advance has no pair.
        val c2 = Company()
        c2.file("NB-2", withBusinessLine = false)
        c2.advance(c2.open("Q1")).expectError(422, "PRL_EMPLOYEE_DIMENSION_MISSING")
    }

    @Test
    fun `TC-PRL-017-16 files on two pairs make a preview whose pairs each net, closed and dated on the period's end`() {
        val c = Company()
        c.file("P1-1", frequency = "MENSUAL", salary = 500_000)
        c.file("P2-1", frequency = "MENSUAL", salary = 450_000, pair = 2)
        val month = c.month()
        val run = c.prepare(month, frequency = "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        val body =
            c.hr
                .get("$runs/$run")
                .andReturn()
                .response.contentAsString
        val lines = JsonPath.read<List<Map<String, Any?>>>(body, "$.entryPreview[*]")
        val byPair = lines.groupBy { (it["costCenterId"] as String?) to (it["businessLineId"] as String?) }
        assertEquals(
            setOf(c.costCentre.toString() to c.businessLine.toString(), c.costCentre2.toString() to c.businessLine2.toString()),
            byPair.keys,
        )
        byPair.values.forEach { group ->
            assertEquals(group.sumOf { (it["debit"] as Number).toLong() }, group.sumOf { (it["credit"] as Number).toLong() })
        }
        c.approve(run)
        c.close(run).andExpect(status().isOk)
        val entry = c.nomEntry(run)
        assertEquals(
            "2026-11-30",
            c.query("SELECT document_date::text FROM journal_entry WHERE id = '$entry'") { it.getString(1) }.single(),
        )
    }

    @Test
    fun `TC-PRL-017-17 the frequency's shape, and the database's tie of it for every writer`() {
        val c = Company()
        c.file("AD-1")
        val month = c.month()
        val q1 = c.open("Q1")
        c
            .advance(month)
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[?(@.field == 'periodId')].code").value("NOT_ALLOWED_VALUE"))
        c.prepare(q1).expectError(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].field").value("frequency"))
        c.hr
            .post(runs, """{"periodId":"$q1","kind":"ANTICIPO","frequency":"QUINCENAL"}""", key())
            .expectError(400, "VALIDATION_FAILED")
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_run") { it.getLong(1) }.single())
        // The database: an advance on a MES, an ordinary run of the frequency on a Q1, a second live advance.
        val run = c.advance(q1).andExpect(status().isCreated).read<String>("$.id")

        fun insert(
            period: String,
            kind: String,
            frequency: String,
        ) = "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, frequency, status, " +
            "prepared_by, gross, deductions, net, " +
            "employer_cost, provisions, employee_count, line_count, created_by, updated_by) SELECT " +
            "'${UUID.randomUUID()}', tenant_id, 'NOM-2026-9' || lpad((random() * 99999)::int::text, 5, '0'), id, end_date, '$kind', " +
            "'$frequency', 'BORRADOR', '${UUID.randomUUID()}', 0, 0, 0, 0, 0, 0, 0, '${UUID.randomUUID()}', '${UUID.randomUUID()}' FROM payroll_period WHERE id = '$period'"
        c
            .refusedWith(
                insert(month, "ANTICIPO", "MENSUAL_ANTICIPO"),
            ).let { assertTrue(it.contains("an advance sits on the first fortnight"), it) }
        c.refusedWith(insert(q1, "ORDINARIA", "MENSUAL_ANTICIPO")).let {
            assertTrue(it.contains("its end date and frequency are its period's"), it)
        }
        c.refusedWith(insert(q1, "ANTICIPO", "MENSUAL_ANTICIPO")).let { assertTrue(it.contains("payroll_run_live_uq"), it) }
        assertNotNull(run)
    }

    // ---- UC-PRL-019 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-019-04 the advance with its lines and no entry, the settlement with its advance among the deductions`() {
        val c = Company()
        c.file("AD-1", salary = 500_000)
        c.file("AD-2", salary = 400_228, pair = 2)
        val q1 = c.open("Q1")
        val advance = c.advance(q1).andExpect(status().isCreated).read<String>("$.id")
        val shown = c.hr.get("$runs/$advance").andExpect(status().isOk)
        assertEquals(null, shown.read<String?>("$.entryId"))
        assertEquals(emptyList<Any>(), shown.read<List<Any>>("$.entryPreview"))
        assertEquals(listOf("ANTICIPO", "ANTICIPO"), shown.read<List<String>>("$.employees[*].lines[*].concept"))
        c.approve(advance)
        c.verifyBanks()
        c.pay(advance, c.bank()).andExpect(status().isCreated)
        val settlement = c.prepare(c.month()).andExpect(status().isCreated).read<String>("$.id")
        val body =
            c.hr
                .get("$runs/$settlement")
                .andReturn()
                .response.contentAsString
        assertEquals(
            listOf("ANTICIPO_APLICADO", "ANTICIPO_APLICADO"),
            JsonPath.read<List<String>>(body, "$.employees[*].lines[?(@.concept == 'ANTICIPO_APLICADO')].concept"),
        )
        val pairs = JsonPath.read<List<Map<String, Any?>>>(body, "$.entryPreview[*]").groupBy { it["costCenterId"] to it["businessLineId"] }
        assertEquals(2, pairs.size)
        pairs.values.forEach { group ->
            assertEquals(group.sumOf { (it["debit"] as Number).toLong() }, group.sumOf { (it["credit"] as Number).toLong() })
            assertTrue(group.any { it["role"] == "PAYROLL_ADVANCES" })
        }
    }

    // ---- the settlement's close ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-026-19 the settlement's lot credits the advance role for what it netted and the bank for the net`() {
        val c = Company()
        c.file("AD-1", salary = 500_000)
        c.file("AD-2", salary = 400_228, pair = 2)
        c.paidAdvance()
        val run = c.prepare(c.month()).andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        val closed = c.close(run).andExpect(status().isOk)
        val entry = c.nomEntry(run)
        val net = closed.read<Int>("$.net").toLong()
        val credits =
            c
                .query(
                    "SELECT a.code, sum(l.credit), sum(l.debit) FROM journal_entry_line l JOIN account a ON a.id = l.account_id " +
                        "WHERE l.entry_id = '$entry' GROUP BY a.code ORDER BY a.code",
                ) { Triple(it.getString(1), it.getLong(2), it.getLong(3)) }
                .associate { it.first to it.second }
        assertEquals(250_000L + 200_114L, credits["112040102"], credits.toString())
        // The net is paid from the bank (one credit line), no line stays on salaries payable.
        assertEquals(net, credits["111020101"])
        assertNull(credits["211030101"])
        assertEquals(
            "2026-11-30",
            c.query("SELECT document_date::text FROM journal_entry WHERE id = '$entry'") { it.getString(1) }.single(),
        )
        val sides =
            c
                .query("SELECT sum(debit), sum(credit) FROM journal_entry_line WHERE entry_id = '$entry'") {
                    it.getLong(1) to
                        it.getLong(2)
                }.single()
        assertEquals(sides.first, sides.second)
    }

    @Test
    fun `TC-PRL-033-06 the salary book counts an advance once across the advance run and its settlement`() {
        val c = Company()
        c.file("AD-1", salary = 500_000)
        c.paidAdvance()
        val settlement = c.prepare(c.month()).andExpect(status().isCreated).read<String>("$.id")
        c.approve(settlement)
        c.close(settlement).andExpect(status().isOk)
        val body =
            c.hr
                .get("/api/v1/payroll/reports/salary-book?year=2026")
                .andExpect(status().isOk)
                .andReturn()
                .response.contentAsString
        val employee = "$.employees[?(@.employeeCode == 'AD-1')]"

        fun long(path: String): Long {
            // A filter answers a list, and an index after it may answer the bare value.
            var value: Any = JsonPath.read<Any>(body, path)
            while (value is List<*>) value = value.single() as Any
            return (value as Number).toLong()
        }

        fun run(
            kind: String,
            field: String,
        ) = long("$employee.rows[?(@.runKind == '$kind')].figures.$field")
        // The advance run: its one line is the advance, in neither gross nor deductions; its net is what was paid.
        assertEquals(250_000L, run("ANTICIPO", "advance"))
        assertEquals(0L, run("ANTICIPO", "gross"))
        assertEquals(0L, run("ANTICIPO", "deductions"))
        assertEquals(250_000L, run("ANTICIPO", "net"))
        // The settlement: the whole month's earnings, the advance netted outside deductions; its net is the run line's own.
        assertEquals(250_000L, run("ORDINARIA", "advanceApplied"))
        assertEquals(525_000L, run("ORDINARIA", "gross"), "the salary and the Q250 bonus, with no advance")
        assertEquals(
            c.concepts(settlement, "AD-1").getValue("IGSS_LABORAL") + (c.concepts(settlement, "AD-1")["ISR"] ?: 0L),
            run("ORDINARIA", "deductions"),
        )
        val runBody =
            c.hr
                .get("$runs/$settlement")
                .andReturn()
                .response.contentAsString
        assertEquals(
            JsonPath.read<List<Number>>(runBody, "$.employees[?(@.employeeCode == 'AD-1')].net").single().toLong(),
            run("ORDINARIA", "net"),
            "per-run net is the run line's net",
        )
        // The totals count the month once: the earnings are the month's (no advance in gross), and the net is the month's net.
        val november = "$employee.months[10]"
        assertEquals(long("$november.totalIncome"), long("$employee.totals.gross"))
        assertEquals(long("$november.totalDeductions"), long("$employee.totals.deductions"))
        assertEquals(long("$november.net"), long("$employee.totals.net"))
        assertEquals(long("$november.balance"), run("ORDINARIA", "net"))
        assertEquals(long("$november.advance"), run("ANTICIPO", "net"))
        assertEquals(long("$employee.totals.net"), long("$.totals.net"))
        assertEquals(long("$employee.totals.gross"), long("$.totals.gross"))
    }

    @Test
    fun `TC-PRL-026-22 a line with no business line is refused at the close, nothing posted, the run still approved`() {
        val c = Company()
        c.file("AD-1", frequency = "MENSUAL")
        val run = c.prepare(c.month(), frequency = "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        // Written behind the application's back (the owner role, the line's guard off): payroll's own check answers at the close.
        c.owner(
            "ALTER TABLE payroll_run_line DISABLE TRIGGER USER; " +
                "UPDATE payroll_run_line SET business_line_id = NULL WHERE run_id = '$run' AND concept = 'SALARIO'; " +
                "ALTER TABLE payroll_run_line ENABLE TRIGGER USER",
        )
        c
            .pay(run, c.bank())
            .expectError(422, "PRL_EMPLOYEE_DIMENSION_MISSING")
            .andExpect(jsonPath("$.params.employees[0]").value("AD-1"))
        assertEquals("APROBADA", c.hr.get("$runs/$run").read<String>("$.status"))
        assertEquals(0L, c.query("SELECT count(*) FROM journal_entry WHERE document_id = '$run'") { it.getLong(1) }.single())
    }

    // ---- the payment ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-026-10 the advance is paid whole by transfer in one entry that debits the advance role per dimension`() {
        val c = Company()
        c.file("AD-1", salary = 500_000)
        c.file("AD-2", salary = 400_228, pair = 2)
        val run = c.advance(c.open("Q1")).andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        c.verifyBanks()
        val bank = c.bank()
        // No cheques for an advance, whoever it is for.
        val any =
            c.hr
                .get("$runs/$run")
                .read<List<String>>("$.employees[*].fileId")
                .first()
        c.pay(run, bank, cheques = """{"employeeId":"$any","number":"1001"}""").expectError(422, "PRL_CHEQUES_MISMATCH")
        val paid = c.pay(run, bank).andExpect(status().isCreated)
        assertEquals("PAGADA", paid.read<String>("$.status"))
        assertEquals(450_114, paid.read<Int>("$.payments[0].amount"))
        assertEquals(450_114, paid.read<Int>("$.payments[0].transferAmount"))
        val entry = paid.read<String>("$.payments[0].entryId")
        val lines =
            c.query(
                "SELECT a.code, l.debit, l.credit, l.cost_center_id::text, l.business_line_id::text FROM journal_entry_line l " +
                    "JOIN account a ON a.id = l.account_id WHERE l.entry_id = '$entry' ORDER BY l.line_no",
            ) { listOf(it.getString(1), it.getLong(2), it.getLong(3), it.getString(4), it.getString(5)) }
        assertEquals(3, lines.size)
        val debits = lines.filter { it[1] as Long > 0 }
        assertEquals(setOf("112040102"), debits.map { it[0] }.toSet())
        assertEquals(setOf(250_000L, 200_114L), debits.map { it[1] as Long }.toSet())
        assertEquals(setOf(c.costCentre.toString(), c.costCentre2.toString()), debits.map { it[3] as String }.toSet())
        val credit = lines.single { it[2] as Long > 0 }
        assertEquals(listOf("111020101", 0L, 450_114L, null, null), credit)
        // The run holds no PL: its only entry is the payment's.
        assertEquals(0L, c.query("SELECT count(*) FROM journal_entry WHERE document_id = '$run'") { it.getLong(1) }.single())
        assertEquals("PAYROLL_PAYMENT", c.query("SELECT document_type FROM journal_entry WHERE id = '$entry'") { it.getString(1) }.single())
    }

    @Test
    fun `TC-PRL-026-11 the advance's refusals, and a payer who is none of the three who made it`() {
        val c = Company()
        c.file("AD-1", salary = 500_000)
        val preparer = signedIn(c.tenant, PrlPermissions.PREPARE, PrlPermissions.PAY, PrlPermissions.READ)
        val reviewer = signedIn(c.tenant, PrlPermissions.REVIEW, PrlPermissions.PAY, PrlPermissions.READ)
        val approver = signedIn(c.tenant, PrlPermissions.APPROVE, PrlPermissions.PAY, PrlPermissions.READ)
        val run = c.advance(c.open("Q1"), client = preparer).andExpect(status().isCreated).read<String>("$.id")
        c.verifyBanks()
        val bank = c.bank()
        c.pay(run, bank).expectError(409, "PRL_RUN_STATUS_INVALID") // BORRADOR
        c.act(run, "submit", preparer).andExpect(status().isOk)
        c.act(run, "review", reviewer).andExpect(status().isOk)
        c.act(run, "approve", approver).andExpect(status().isOk)
        // RUN-2 (BR-PRL-055): the EG debits the account the cut chose, so a role left unnamed afterwards does not stop the payment.
        c
            .pay(
                run,
                bank,
                client = preparer,
            ).expectError(422, "PRL_PAYER_NOT_INDEPENDENT")
            .andExpect(jsonPath("$.params.role").value("PREPARER"))
        c
            .pay(
                run,
                bank,
                client = reviewer,
            ).expectError(422, "PRL_PAYER_NOT_INDEPENDENT")
            .andExpect(jsonPath("$.params.role").value("REVIEWER"))
        c
            .pay(
                run,
                bank,
                client = approver,
            ).expectError(422, "PRL_PAYER_NOT_INDEPENDENT")
            .andExpect(jsonPath("$.params.role").value("APPROVER"))
        c.pay(run, bank).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-026-11 an employee whose bank details are not verified stops the advance`() {
        val c = Company()
        c.file("AD-1", salary = 500_000)
        val run = c.advance(c.open("Q1")).andExpect(status().isCreated).read<String>("$.id")
        c.verifyOnSubmit = false
        c.act(run, "submit", c.hr).expectError(422, "PRL_BANK_NOT_VERIFIED").andExpect(jsonPath("$.params.employees[0]").value("AD-1"))
        assertEquals("BORRADOR", c.hr.get("$runs/$run").read<String>("$.status"))
    }

    @Test
    fun `TC-PRL-022-25 the advance's lot pays every employee by transfer`() {
        val c = Company()
        c.file("AD-1", salary = 500_000)
        c.file("AD-2", salary = 400_228, pair = 2)
        val run = c.advance(c.open("Q1")).andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        val lot = c.query("SELECT id::text FROM payroll_lot WHERE run_id = '$run'") { it.getString(1) }.single()
        assertEquals(
            2L,
            c
                .query("SELECT count(*) FROM payroll_lot_line WHERE lot_id = '$lot' AND method = 'TRANSFERENCIA'") {
                    it.getLong(1)
                }.single(),
        )
        assertEquals("APROBADA", c.hr.get("$runs/$run").read<String>("$.status"))
    }

    // ---- the void --------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-029-03 an advance's payment voided returns the run to approved and the reference is free`() {
        val c = Company()
        c.file("AD-1", salary = 500_000)
        val run = c.advance(c.open("Q1")).andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        c.verifyBanks()
        val bank = c.bank()
        val paid = c.pay(run, bank, client = c.payerVoider).andExpect(status().isCreated)
        val entry = paid.read<String>("$.payments[0].entryId")
        val voided = c.act(run, "payment/void", c.voider, """{"reason":"Cuenta equivocada"}""").andExpect(status().isOk)
        assertEquals("APROBADA", voided.read<String>("$.status"))
        assertEquals(listOf("VOIDED"), c.query("SELECT status FROM journal_entry WHERE id = '$entry'") { it.getString(1) })
        assertEquals(1L, c.query("SELECT count(*) FROM journal_entry WHERE reversal_of = '$entry'") { it.getLong(1) }.single())
        // Paid again with the same reference, now free.
        assertEquals("PAGADA", c.pay(run, bank).andExpect(status().isCreated).read<String>("$.status"))
    }

    @Test
    fun `TC-PRL-029-04 refused while a settlement nets the advance, free once the settlement is discarded`() {
        val c = Company()
        c.file("AD-1", salary = 500_000)
        val advance = c.paidAdvance()
        val settlement = c.prepare(c.month()).andExpect(status().isCreated).read<String>("$.id")
        val body = """{"reason":"Cuenta equivocada"}"""
        c
            .act(advance, "payment/void", c.voider, body)
            .expectError(409, "PRL_ADVANCE_SETTLED")
            .andExpect(jsonPath("$.params.run").value(settlement))
        assertEquals("PAGADA", c.hr.get("$runs/$advance").read<String>("$.status"))
        c.act(settlement, "discard", c.hr).andExpect(status().isOk)
        assertEquals("APROBADA", c.act(advance, "payment/void", c.voider, body).andExpect(status().isOk).read<String>("$.status"))
    }

    @Test
    fun `TC-PRL-029-04 the database refuses the void of the payment and a settlement made before the advance is paid, for every writer`() {
        val c = Company()
        c.file("AD-1", salary = 500_000)
        val advance = c.paidAdvance()
        val settlement = c.prepare(c.month()).andExpect(status().isCreated).read<String>("$.id")
        // The run back to approved while a live settlement nets it: refused by the guard, the payment's void having come first.
        val refused =
            c.refusedWith(
                "UPDATE payroll_payment SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = " +
                    "'${UUID.randomUUID()}', " +
                    "version = version + 1 WHERE run_id = '$advance'; " +
                    "UPDATE payroll_lot SET status = 'POR_PAGAR', bank_account_id = NULL, version = version + 1 WHERE run_id " +
                    "= '$advance'; " +
                    "UPDATE payroll_run SET status = 'APROBADA', version = version + 1 WHERE id = '$advance'",
            )
        assertTrue(refused.contains("a live settlement nets the advance"), refused)
        // A settlement that names no advance while the month's is paid, or one before the advance is paid, is refused by the tie.
        c.act(settlement, "discard", c.hr).andExpect(status().isOk)
        val insert =
            "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, frequency, status, prepared_by, validated_by, " +
                "validated_at, advance_run_id, gross, deductions, net, employer_cost, provisions, employee_count, " +
                "line_count) SELECT '${UUID.randomUUID()}', p.tenant_id, " +
                "'X-${UUID.randomUUID()}', p.id, p.end_date, 'ORDINARIA', 'MENSUAL_ANTICIPO', 'BORRADOR', '${UUID.randomUUID()}', " +
                "p.validated_by, p.validated_at, NULL, 0, 0, 0, 0, 0, 0, 0 FROM payroll_period p WHERE p.kind = 'MES'"
        val tie = c.refusedWith(insert)
        assertTrue(tie.contains("the settlement nets the month's paid advance"), tie)
    }

    // ---- the batches -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-050-09 the approved advance's lot waits among the batches, the paid one is paid`() {
        val c = Company()
        c.file("AD-1", salary = 500_000)
        c.file("OR-1", salary = 400_228, frequency = "MENSUAL")
        val waiting = c.advance(c.open("Q1")).andExpect(status().isCreated).read<String>("$.id")
        c.approve(waiting)
        // An approved ordinary run has its lot too (RUN-1): both wait.
        val month = c.month()
        val ordinary = c.prepare(month, frequency = "MENSUAL").andExpect(status().isCreated).read<String>("$.id")
        c.approve(ordinary)
        val list = c.payer.get(batches).andExpect(status().isOk)
        assertEquals(setOf(waiting, ordinary), list.read<List<String>>("$.items[*].runId").toSet())
        assertEquals(listOf("POR_PAGAR", "POR_PAGAR"), list.read<List<String>>("$.items[*].status"))
        assertEquals(listOf<String?>(null, null), list.read<List<String?>>("$.items[*].paymentDate"))
        assertEquals(
            setOf(waiting, ordinary),
            c.payer
                .get("$batches?status=POR_PAGAR")
                .read<List<String>>("$.items[*].runId")
                .toSet(),
        )
        c.pay(waiting, c.bank(), client = c.payerVoider).andExpect(status().isCreated)
        val paid = c.payer.get(batches).andExpect(status().isOk)
        assertEquals("PAGADO", paid.read<List<String>>("$.items[?(@.runId == '$waiting')].status").single())
        assertNotNull(paid.read<List<String>>("$.items[?(@.runId == '$waiting')].entryNumber").single())
        assertEquals(null, paid.read<List<String?>>("$.items[?(@.runId == '$waiting')].plEntryNumber").single())
        c.act(waiting, "payment/void", c.voider, """{"reason":"Cuenta equivocada"}""").andExpect(status().isOk)
        assertEquals(
            setOf(waiting, ordinary),
            c.payer
                .get("$batches?status=POR_PAGAR")
                .read<List<String>>("$.items[*].runId")
                .toSet(),
        )
    }

    // ---- the frequency of a labour file ------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-003-08 the frequency MENSUAL_ANTICIPO is for a fixed salary only`() {
        val c = Company()
        c.file("AD-1")
        val partner =
            c.hr
                .post(
                    "/api/v1/employees",
                    """{"name":"Colaborador demo TU-1","cui":"${cuis++}","bankName":"Banco demo","bankAccountType":"MONETARIA",""" +
                        """"bankAccountNumber":"00$cuis"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        c.hr
            .post(
                c.run { files },
                """{"employeeId":"$partner","employeeCode":"TU-1","scheme":"TURNOS","frequency":"MENSUAL_ANTICIPO",""" +
                    """"position":"Puesto demo",""" +
                    """"hireDate":"2026-02-01","workCentre":"CE1","activity":"NO_AGRICOLA","branchId":"${c.branch}","monthlySalary":400228}""",
                key(),
            ).expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("frequency"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
        assertEquals(1L, c.query("SELECT count(*) FROM payroll_employee") { it.getLong(1) }.single())
        // The filter of the list takes it.
        assertEquals(
            1,
            c.hr
                .get("$files?frequency=MENSUAL_ANTICIPO")
                .read<List<String>>("$.items[*].id")
                .size,
        )
    }

    // ---- the periods -----------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-047-03 a company with only advanced files closes its month on the settlement, not on the Q1`() {
        val c = Company()
        c.file("AD-1", salary = 500_000)
        val q1 = c.open("Q1") // left ABIERTO: no QUINCENAL file is active in it
        val month = c.month()
        val periodsOf =
            c
                .query("SELECT id::text, month FROM accounting_period WHERE tenant_id = '${c.tenant}' ORDER BY month") {
                    it.getString(1) to
                        it.getInt(2)
                }.associate { it.second to it.first }
        val checker = signedIn(c.tenant, "period.read", PrlPermissions.READ)

        fun count(code: String) =
            checker
                .get("/api/v1/periods/${periodsOf.getValue(11)}/checks")
                .andExpect(status().isOk)
                .read<List<Int>>("$.items[?(@.code == '$code')].count")
                .single()
        // The settlement is missing: the month is held, by the MES alone (the Q1 is exempt).
        assertEquals(1, count("PRL_PERIODS_UNPAID"))
        val advance = c.advance(q1).andExpect(status().isCreated).read<String>("$.id")
        c.approve(advance)
        // An approved advance not paid at the month's end is a warning.
        assertEquals(1, count("PRL_RUNS_UNPAID"))
        c.verifyBanks()
        c.pay(advance, c.bank()).andExpect(status().isCreated)
        assertEquals(0, count("PRL_RUNS_UNPAID"))
        val settlement = c.prepare(month).andExpect(status().isCreated).read<String>("$.id")
        c.approve(settlement)
        assertEquals(1, count("PRL_PERIODS_UNPAID"))
        c.close(settlement).andExpect(status().isOk)
        assertEquals(0, count("PRL_PERIODS_UNPAID"))
        assertEquals(0, count("PRL_RUNS_UNPAID")) // the settlement's first lot is paid
    }

    // ---- the cut of the advance (T-PRL-RUN RUN-2; BR-PRL-054, BR-PRL-055) -----------------------------------------------------

    private fun rule(
        file: String,
        mode: String,
        extra: String = "",
    ) = """{"employeeId":"$file","mode":"$mode"$extra}"""

    private fun draft(
        c: Company,
        vararg codes: Pair<String, Long>,
    ): Pair<String, Map<String, String>> {
        val made = codes.associate { (code, salary) -> code to c.file(code, salary = salary) }
        val run = c.advance(c.open("Q1")).andExpect(status().isCreated).read<String>("$.id")
        return run to made
    }

    @Test
    fun `TC-PRL-081-01 the four modes are the general rate, a percentage, an amount and no advance with its note`() {
        val c = Company()
        val (run, f) = draft(c, "AD-1" to 400_228, "AD-2" to 400_228, "AD-3" to 400_228, "AD-4" to 400_228)
        c
            .setCut(
                run,
                rate = 3_000,
                rules =
                    listOf(
                        rule(f.getValue("AD-2"), "PORCENTAJE", ""","rateBp":2000"""),
                        rule(f.getValue("AD-3"), "MONTO", ""","amount":150000"""),
                        rule(f.getValue("AD-4"), "OMITIR", ""","note":"Sin anticipo este mes""""),
                    ).joinToString(","),
            ).andExpect(status().isOk)
        // AD-1 takes the general 30 %: 120 068.4 rounds to 120 068; AD-2 20 % is 80 045.6, to 80 046; AD-3 the amount; AD-4 nothing (no line).
        assertEquals(mapOf("ANTICIPO" to 120_068L), c.concepts(run, "AD-1"))
        assertEquals(mapOf("ANTICIPO" to 80_046L), c.concepts(run, "AD-2"))
        assertEquals(mapOf("ANTICIPO" to 150_000L), c.concepts(run, "AD-3"))
        assertEquals(emptyMap<String, Long>(), c.concepts(run, "AD-4"))
        val cut = c.hr.get("$runs/$run")
        cut.andExpect(jsonPath("$.net").value(120_068 + 80_046 + 150_000)).andExpect(jsonPath("$.advance.generalRateBp").value(3_000))
        assertEquals("OMITIR", cut.read<List<String>>("$.advance.employees[?(@.employeeCode == 'AD-4')].mode").single())
        assertEquals(400_228, cut.read<List<Int>>("$.advance.employees[?(@.employeeCode == 'AD-4')].ceiling").single())
        // The rules are the replacement of the last call: a call with none puts every file back on the general rate.
        c.setCut(run, rate = 5_000).andExpect(status().isOk)
        assertEquals(mapOf("ANTICIPO" to 200_114L), c.concepts(run, "AD-4"))
        assertEquals(0, c.query("SELECT count(*) FROM payroll_advance_rule WHERE run_id = '$run'") { it.getLong(1) }.single().toInt())
        c
            .query(
                "SELECT action FROM audit_event WHERE entity_id = '$run' AND action = 'payroll_run.advance_rules'",
            ) { it.getString(1) }
            .let {
                assertEquals(2, it.size)
            }
    }

    @Test
    fun `TC-PRL-081-02 a rule that does not fit its mode, a repeated file or a file outside the cut is refused`() {
        val c = Company()
        val (run, f) = draft(c, "AD-1" to 400_228)
        val outsider = c.file("QU-1", frequency = "QUINCENAL")
        val one = f.getValue("AD-1")

        fun refused(rules: String) = c.setCut(run, rules = rules).expectError(422, "PRL_ADVANCE_RULE_INVALID")
        refused(rule(one, "OMITIR")) // no note
        refused(rule(one, "OMITIR", ""","note":"ab"""")) // a note under 3
        refused(rule(one, "OMITIR", ""","note":"Sin anticipo","amount":10"""))
        refused(rule(one, "PORCENTAJE")) // no rate
        refused(rule(one, "PORCENTAJE", ""","rateBp":1000,"amount":10"""))
        refused(rule(one, "MONTO")) // no amount
        refused(rule(one, "GENERAL", ""","rateBp":1000"""))
        refused(rule(one, "MONTO", ""","amount":5""") + "," + rule(one, "MONTO", ""","amount":6""")) // the same file twice
        refused(rule(outsider, "MONTO", ""","amount":5""")) // a file of another frequency
        c.setCut(run, rate = 10_001).expectError(400, "VALIDATION_FAILED")
        c.setCut(run, rules = rule(one, "PORCENTAJE", ""","rateBp":10001""")).expectError(400, "VALIDATION_FAILED")
        c.setCut(run, rules = rule(one, "BONO")).expectError(400, "VALIDATION_FAILED")
        // Nothing of the refused calls was kept.
        assertEquals(0, c.query("SELECT count(*) FROM payroll_advance_rule WHERE run_id = '$run'") { it.getLong(1) }.single().toInt())
        assertEquals(mapOf("ANTICIPO" to 200_114L), c.concepts(run, "AD-1"))
    }

    @Test
    fun `TC-PRL-081-03 an amount above what is earned to the month's end is refused, one above the 15th needs the confirmation`() {
        val c = Company()
        val (run, f) = draft(c, "AD-1" to 400_228)
        val one = f.getValue("AD-1")
        c
            .setCut(run, rules = rule(one, "MONTO", ""","amount":400229"""))
            .expectError(422, "PRL_ADVANCE_OVER_CEILING")
            .andExpect(jsonPath("$.params.employees[0]").value("AD-1"))
        // The whole earned month is allowed, but it is over the 15th's: confirmation needed at the submission.
        c.setCut(run, rules = rule(one, "MONTO", ""","amount":400228""")).andExpect(status().isOk)
        c.cutReadyLoad(run)
        c.rawSubmit(run).expectError(422, "PRL_ADVANCE_EXCESS_UNCONFIRMED").andExpect(jsonPath("$.params.employees[0]").value("AD-1"))
        c.setCut(run, rules = rule(one, "MONTO", ""","amount":400228"""), excess = true).andExpect(status().isOk)
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-082-01 the load must be confirmed by who submits, current, and any change of the cut takes the confirmation away`() {
        val c = Company()
        val (run, _) = draft(c, "AD-1" to 400_228)
        c.setCut(run).andExpect(status().isOk)
        c.rawSubmit(run).expectError(409, "PRL_ADVANCE_LOAD_UNCONFIRMED")
        // Another operator seals it: the confirmation is theirs, and the preparer who submits is not the one who confirmed.
        val operator = signedIn(c.tenant, PrlPermissions.PREPARE, PrlPermissions.READ)
        operator
            .post("$runs/$run/load-confirmation", null, c.version(run))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.advance.loadCurrent").value(true))
        c.rawSubmit(run).expectError(409, "PRL_ADVANCE_LOAD_UNCONFIRMED")
        // A change of the cut clears it; the preparer seals it again and submits.
        c.setCut(run, rate = 4_000).andExpect(status().isOk).andExpect(jsonPath("$.advance.loadConfirmedBy").doesNotExist())
        c.rawSubmit(run).expectError(409, "PRL_ADVANCE_LOAD_UNCONFIRMED")
        c.hr.post("$runs/$run/load-confirmation", null, c.version(run)).andExpect(status().isOk)
        // A cost centre moved after the seal: the load is no longer current, so the submission refuses until it is recomputed.
        // (V338 HR-2: a salary moved is caught first by the personnel roster's fingerprint, TC-PRL-021-17; the seal still covers what the roster does not.)
        val file = c.query("SELECT id::text FROM payroll_employee WHERE tenant_id = '${c.tenant}'") { it.getString(1) }.single()
        c.moveCostCentre(file)
        c.rawSubmit(run).expectError(409, "PRL_ADVANCE_LOAD_UNCONFIRMED")
        // (A salary moved also made the seal refuse here; a cost centre moved is sealed as it now stands, so the recomputation clears it.)
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.hr.post("$runs/$run/load-confirmation", null, c.version(run)).andExpect(status().isOk)
        c.rawSubmit(run).andExpect(status().isOk)
        // Past the draft the seal is not asked again.
        c.hr.post("$runs/$run/load-confirmation", null, c.version(run)).expectError(409, "PRL_RUN_STATUS_INVALID")
    }

    @Test
    fun `TC-PRL-081-04 only the preparer sets the cut, and only a draft takes it`() {
        val c = Company()
        val (run, _) = draft(c, "AD-1" to 400_228)
        val other = signedIn(c.tenant, PrlPermissions.PREPARE, PrlPermissions.READ)
        c.setCut(run, client = other).expectError(403, "AUTH_FORBIDDEN")
        val reader = signedIn(c.tenant, PrlPermissions.READ)
        c.setCut(run, client = reader).expectError(403, "AUTH_FORBIDDEN")
        c.hr
            .put(
                "$runs/$run/advance-rules",
                """{"generalRateBp":5000,"rules":[],"excessConfirmed":false,"zeroConfirmed":false,"monthConfirmed":false}""",
                "\"999\"",
            ).expectError(412, "VERSION_CONFLICT")
        c.approve(run)
        c.setCut(run).expectError(409, "PRL_RUN_STATUS_INVALID")
        // A run that is not an advance has no cut.
        val c2 = Company()
        c2.file("AD-1")
        val ordinary = c2.prepare(c2.month()).andExpect(status().isCreated).read<String>("$.id")
        c2.setCut(ordinary).expectError(409, "PRL_RUN_STATUS_INVALID")
    }

    @Test
    fun `TC-PRL-081-05 the month, the accounts and the bank are checked at the submission, and the cut's account is the entry's debit`() {
        val c = Company()
        val (run, _) = draft(c, "AD-1" to 400_228)
        c.verifyBanks()
        val bank = c.bank()
        val advances = c.chart.getValue("112040102")

        fun cut(
            account: UUID? = advances,
            bankAccount: UUID? = bank,
            month: Boolean = true,
        ) = c.hr.put(
            "$runs/$run/advance-rules",
            """{"generalRateBp":5000,"rules":[],"advanceAccountId":${account?.let {
                "\"$it\""
            }},"bankAccountId":${bankAccount?.let { "\"$it\"" }},""" +
                """"excessConfirmed":false,"zeroConfirmed":false,"monthConfirmed":$month}""",
            c.version(run).getValue("If-Match"),
        )
        // An account outside 11204, an inactive one and a bank whose ledger account is the asset one are refused when chosen.
        cut(
            account = c.chart.getValue("111020101"),
        ).expectError(422, "PRL_ADVANCE_ACCOUNT_INVALID").andExpect(jsonPath("$.params.field").value("advanceAccountId"))
        cut(
            bankAccount = UUID.randomUUID(),
        ).expectError(422, "PRL_ADVANCE_ACCOUNT_INVALID").andExpect(jsonPath("$.params.field").value("bankAccountId"))
        // Unfinished cuts are kept, and the submission names what is missing, in order: the month, then the account and bank.
        cut(month = false, account = null, bankAccount = null).andExpect(status().isOk)
        c.hr.post("$runs/$run/load-confirmation", null, c.version(run)).andExpect(status().isOk)
        c.rawSubmit(run).expectError(422, "PRL_ADVANCE_MONTH_UNCONFIRMED")
        cut(account = null, bankAccount = null).andExpect(status().isOk)
        c.hr.post("$runs/$run/load-confirmation", null, c.version(run)).andExpect(status().isOk)
        c.rawSubmit(run).expectError(422, "PRL_ADVANCE_ACCOUNT_INVALID")
        // A cut of its own account: a second 11204 account of the company takes the debit, the bank the credit.
        val own = UUID.randomUUID()
        c.owner(
            "INSERT INTO account (id, tenant_id, code, name, parent_id, role, status) " +
                "SELECT '$own', tenant_id, '112040199', 'Anticipos de prueba', parent_id, role, status FROM account WHERE id = '$advances'",
        )
        cut(account = own).andExpect(status().isOk)
        c.hr.post("$runs/$run/load-confirmation", null, c.version(run)).andExpect(status().isOk)
        c.rawSubmit(run).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        // BR-PRL-055: the payment is by the cut's bank only, and its entry debits the cut's account, not the role's.
        val otherBank = c.bank("111020102")
        c.pay(run, otherBank).expectError(422, "PRL_LOT_BANK_MISMATCH")
        c.pay(run, bank).andExpect(status().isCreated)
        val debit =
            c.query(
                "SELECT a.code FROM journal_entry_line l JOIN account a ON a.id = l.account_id WHERE l.entry_id = '${c.nomEntry(
                    run,
                )}' AND l.debit > 0",
            ) {
                it.getString(1)
            }
        assertEquals(listOf("112040199"), debit)
        // BR-PRL-055: the month's settlement credits the same account (the cut's), not the role's.
        val settlement = c.prepare(c.month()).andExpect(status().isCreated).read<String>("$.id")
        c.approve(settlement)
        c.close(settlement).andExpect(status().isOk)
        val credits =
            c
                .query(
                    "SELECT a.code, sum(l.credit) FROM journal_entry_line l JOIN account a ON a.id = l.account_id " +
                        "WHERE l.entry_id = '${c.nomEntry(settlement)}' AND l.credit > 0 GROUP BY a.code",
                ) { it.getString(1) to it.getLong(2) }
                .toMap()
        assertEquals(200_114L, credits["112040199"], credits.toString())
        assertNull(credits["112040102"])
    }

    @Test
    fun `TC-PRL-081-06 a cut that pays nothing is confirmed, is approved with no payment and keeps no line`() {
        val c = Company()
        val (run, f) = draft(c, "AD-1" to 400_228)
        val omit = rule(f.getValue("AD-1"), "OMITIR", ""","note":"Sin anticipo este mes"""")
        c.setCut(run, rules = omit, bank = null).andExpect(status().isOk).andExpect(jsonPath("$.net").value(0))
        c.cutReadyLoad(run)
        c.rawSubmit(run).expectError(422, "PRL_ADVANCE_ZERO_UNCONFIRMED")
        c.setCut(run, rules = omit, bank = null, zero = true).andExpect(status().isOk)
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk).andExpect(jsonPath("$.status").value("PAGADA"))
        assertEquals(0, c.query("SELECT count(*) FROM payroll_payment WHERE run_id = '$run'") { it.getLong(1) }.single().toInt())
        assertEquals(0, c.query("SELECT count(*) FROM payroll_run_line WHERE run_id = '$run'") { it.getLong(1) }.single().toInt())
    }

    @Test
    fun `TC-PRL-083-01 the preparer takes a submitted advance back, its round is withdrawn and its revision kept and its seal cleared`() {
        val c = Company()
        val (run, _) = draft(c, "AD-1" to 400_228)
        c.setCut(run).andExpect(status().isOk)
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk).andExpect(jsonPath("$.status").value("EN_REVISION"))
        val round = c.query("SELECT round_id::text FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single()
        // Not the preparer (who also holds prepare): refused, and a run not in review is not recalled.
        val other = signedIn(c.tenant, PrlPermissions.PREPARE, PrlPermissions.READ)
        other.post("$runs/$run/recall", null, c.version(run)).expectError(422, "PRL_RECALL_NOT_PREPARER")
        c.hr.post("$runs/$run/recall", null, mapOf("If-Match" to "\"1\"")).expectError(412, "VERSION_CONFLICT")
        c.hr
            .post("$runs/$run/recall", null, c.version(run))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("BORRADOR"))
            .andExpect(jsonPath("$.advance.loadConfirmedBy").doesNotExist())
            .andExpect(jsonPath("$.advance.revisions").value(1))
        assertEquals("WITHDRAWN", c.query("SELECT status FROM approval_round WHERE id = '$round'") { it.getString(1) }.single())
        assertEquals(1, c.query("SELECT count(*) FROM payroll_run_revision WHERE run_id = '$run'") { it.getLong(1) }.single().toInt())
        // The cut is editable again, and a second recall of a draft is refused.
        c.hr.post("$runs/$run/recall", null, c.version(run)).expectError(409, "PRL_RUN_STATUS_INVALID")
        c.setCut(run, rate = 4_000).andExpect(status().isOk)
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk)
        // A reviewed advance is recalled too, but one approved is not.
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.hr
            .post("$runs/$run/recall", null, c.version(run))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.advance.revisions").value(2))
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        c.hr.post("$runs/$run/recall", null, c.version(run)).expectError(409, "PRL_RUN_STATUS_INVALID")
        // The history is append-only.
        assertTrue(c.refusedWith("DELETE FROM payroll_run_revision WHERE run_id = '$run'").isNotBlank())
        assertTrue(c.refusedWith("UPDATE payroll_run_revision SET recalled_by = prepared_by WHERE run_id = '$run'").isNotBlank())
    }

    @Test
    fun `TC-PRL-126-19 an advance's annex is frozen, compared at the review, and a recall and a resubmission freeze a new one`() {
        val c = Company()
        c.file("AD-1", salary = 400_228)
        // A file hired inside the period is a record of the annex (an Alta "En expediente"), with its names.
        val hired = c.file("AD-2", salary = 400_228, hire = "2026-12-05")
        val run = c.advance(c.open("Q1", "2026-12")).andExpect(status().isCreated).read<String>("$.id")
        // The hired file's advance is over what it has earned by the 15th: the preparer confirms the excess.
        c.setCut(run, excess = true).andExpect(status().isOk)
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk)
        val rows = "SELECT submission, folio FROM payroll_run_annex WHERE run_id = '$run' ORDER BY submission"
        assertEquals(listOf(1), c.query(rows) { it.getInt(1) })
        c.hr
            .get("$runs/$run/personnel-annex")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.annex.runKind").value("ANTICIPO"))
            .andExpect(jsonPath("$.annex.records[?(@.code=='AD-2')].kind").value("ALTA"))
        // A new name of that file moves the annex and not the roster: the review is refused with PRL_ANNEX_CHANGED and nothing else.
        val decider = signedIn(c.tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.READ)
        FileChangeFixtures.change(
            c.hr,
            decider,
            hired,
            "givenNames" to FileChangeFixtures.text("Nombre Nuevo"),
            "surnames" to FileChangeFixtures.text("Apellido Nuevo"),
        )
        c
            .act(run, "review", c.reviewer)
            .expectError(409, "PRL_ANNEX_CHANGED")
            .andExpect(jsonPath("$.params.reason").value("CHANGED"))
            .andExpect(jsonPath("$.params.employees[0]").value("AD-2"))
        assertEquals("EN_REVISION", c.query("SELECT status FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single())
        // The preparer takes the advance back and sends it again: the second submission freezes its own annex, and the review passes.
        c.hr
            .post("$runs/$run/recall", null, c.version(run))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("BORRADOR"))
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk)
        val second = c.query(rows) { it.getInt(1) to it.getString(2) }
        assertEquals(listOf(1, 2), second.map { it.first })
        assertTrue(second[1].second.endsWith("-R2"))
        val read = c.hr.get("$runs/$run/personnel-annex").andExpect(status().isOk)
        assertEquals(2, read.read<Int>("$.submission"))
        assertEquals("Nombre Nuevo", read.read<List<String>>("$.annex.records[?(@.code=='AD-2')].givenNames").single())
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-083-04 a recall clears the reviewer's validation and the resubmitted round records its editors again`() {
        val c = Company()
        val files = mapOf("AD-1" to c.file("AD-1", salary = 400_228))
        val run = c.advance(c.open("Q1", "2026-12")).andExpect(status().isCreated).read<String>("$.id")
        // A maker: who proposed a pay change of the period is barred from the round's steps (BR-PRL-053).
        val maker = signedIn(c.tenant, PrlPermissions.EMPLOYEE, PrlPermissions.REVIEW, PrlPermissions.APPROVE, PrlPermissions.READ)
        val decider = signedIn(c.tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.READ)
        val change =
            maker
                .post(
                    "/api/v1/payroll/employees/${files.getValue("AD-1")}/pay-changes",
                    """{"kind":"BONO_EXTRA","effectiveFrom":"2026-12-01","support":"Acta 2026-001","amount":30000}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        decider.post("/api/v1/payroll/pay-changes/$change/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        val makerId = c.query("SELECT proposed_by::text FROM payroll_pay_change WHERE id = '$change'") { it.getString(1) }.single()

        fun roundOf() = c.query("SELECT round_id::text FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single()

        fun editors(round: String) =
            c.query("SELECT actor_id::text FROM approval_step WHERE round_id = '$round' AND kind = 'EDIT' ORDER BY 1") { it.getString(1) }

        c.setCut(run).andExpect(status().isOk)
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk)
        val first = roundOf()
        assertEquals(listOf(makerId), editors(first))
        // The reviewer validates; the preparer takes the advance back: the validation is cleared with the seal, the round withdrawn.
        val both = signedIn(c.tenant, PrlPermissions.REVIEW, PrlPermissions.APPROVE, PrlPermissions.READ)
        c.act(run, "review", both).andExpect(status().isOk).andExpect(jsonPath("$.status").value("VALIDADA"))
        c.hr
            .post("$runs/$run/recall", null, c.version(run))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("BORRADOR"))
        assertEquals(
            listOf(true),
            c.query("SELECT reviewed_by IS NULL AND reviewed_at IS NULL FROM payroll_run WHERE id = '$run'") { it.getBoolean(1) },
        )
        assertEquals("WITHDRAWN", c.query("SELECT status FROM approval_round WHERE id = '$first'") { it.getString(1) }.single())
        c.act(run, "review", both).expectError(409, "PRL_RUN_STATUS_INVALID")
        // Sent again: a round of its own, with the same editors recorded; the maker is still barred, the reviewer of the first round is not.
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk)
        val second = roundOf()
        assertTrue(first != second)
        assertEquals(listOf(makerId), editors(second))
        maker
            .post("$runs/$run/review", null, c.version(run))
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("EDITOR"))
        c.act(run, "review", both).andExpect(status().isOk)
        // Whoever validated the second round cannot approve it; another person does.
        c.act(run, "approve", both).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("VALIDATOR"))
        c.act(run, "approve", c.approver).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-081-07 the database refuses what the service refuses, a rule on a run past the draft, a stamp that is not a hash`() {
        val c = Company()
        val (run, f) = draft(c, "AD-1" to 400_228)
        c.setCut(run, rules = rule(f.getValue("AD-1"), "PORCENTAJE", ""","rateBp":1000""")).andExpect(status().isOk)
        // A rule that does not fit its mode is refused by the table, not only by the service.
        assertTrue(
            c
                .refusedWith(
                    "INSERT INTO payroll_advance_rule (tenant_id, run_id, payroll_employee_id, mode, rate_bp, created_by) " +
                        "SELECT tenant_id, '$run', '${f.getValue("AD-1")}', 'MONTO', 5, created_by FROM payroll_run WHERE id = '$run'",
                ).isNotBlank(),
        )
        // A load stamp that is not a SHA-256 hex is refused.
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_run SET load_confirmed_by = prepared_by, load_confirmed_at = now(), load_stamp = 'x' WHERE id = '$run'",
                ).isNotBlank(),
        )
        c.cutReadyLoad(run)
        // While the load is sealed the rules are fixed too: the seal's stamp covers them.
        assertTrue(c.refusedWith("DELETE FROM payroll_advance_rule WHERE run_id = '$run'").isNotBlank())
        c.rawSubmit(run).andExpect(status().isOk)
        // Past the draft the rules are fixed: no insert, no delete.
        assertTrue(c.refusedWith("DELETE FROM payroll_advance_rule WHERE run_id = '$run'").isNotBlank())
        // The cut's columns are fixed outside the draft.
        assertTrue(c.refusedWith("UPDATE payroll_run SET general_rate_bp = 1000 WHERE id = '$run'").isNotBlank())
        assertTrue(c.refusedWith("UPDATE payroll_run SET month_confirmed = false WHERE id = '$run'").isNotBlank())
    }

    @Test
    fun `TC-PRL-017-33 the default cut advances half the salary rounded half up and carries its ceilings`() {
        val c = Company()
        val (run, _) = draft(c, "AD-1" to 500_001, "AD-4" to 400_228)
        val cut = c.hr.get("$runs/$run")
        assertEquals(mapOf("ANTICIPO" to 250_001L), c.concepts(run, "AD-1"))
        cut.andExpect(jsonPath("$.advance.generalRateBp").value(5_000)).andExpect(jsonPath("$.advance.monthConfirmed").value(false))
        assertEquals(500_001, cut.read<List<Int>>("$.advance.employees[?(@.employeeCode == 'AD-1')].ceiling").single())
        assertEquals(250_000, cut.read<List<Int>>("$.advance.employees[?(@.employeeCode == 'AD-1')].earnedTo15").single())
        assertEquals(chartAdvances(c), cut.read<String>("$.advance.advanceAccountId"))
    }

    private fun chartAdvances(c: Company) = c.chart.getValue("112040102").toString()

    @Test
    fun `TC-PRL-019-07 the cut's response says whether the load's seal is current`() {
        val c = Company()
        val (run, _) = draft(c, "AD-1" to 400_228)
        c.hr.get("$runs/$run").andExpect(jsonPath("$.advance.loadCurrent").value(false))
        c.cutReadyLoad(run)
        c.hr
            .get(
                "$runs/$run",
            ).andExpect(jsonPath("$.advance.loadCurrent").value(true))
            .andExpect(jsonPath("$.advance.loadConfirmedByName").exists())
        c.raise(
            c
                .query("SELECT id::text FROM payroll_employee WHERE tenant_id = '${c.tenant}'") {
                    it.getString(1)
                }.single(),
            "2026-11-10",
            450_000,
        )
        c.hr.get("$runs/$run").andExpect(jsonPath("$.advance.loadCurrent").value(false))
        val ordinary = Company()
        ordinary.file("AD-1")
        val settlement = ordinary.prepare(ordinary.month()).andExpect(status().isCreated)
        assertNull(settlement.read<Any?>("$.advance"))
    }

    @Test
    fun `TC-PRL-021-16 the submission of an advance names what its cut lacks, in order`() {
        val c = Company()
        val (run, f) = draft(c, "AD-1" to 400_228)
        c.rawSubmit(run).expectError(409, "PRL_ADVANCE_LOAD_UNCONFIRMED")
        c.setCut(run, rules = rule(f.getValue("AD-1"), "MONTO", ""","amount":300000""")).andExpect(status().isOk)
        c.cutReadyLoad(run)
        c.rawSubmit(run).expectError(422, "PRL_ADVANCE_EXCESS_UNCONFIRMED")
        c.setCut(run, rules = rule(f.getValue("AD-1"), "MONTO", ""","amount":300000"""), excess = true).andExpect(status().isOk)
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk).andExpect(jsonPath("$.status").value("EN_REVISION"))
    }

    @Test
    fun `TC-PRL-022-48 an approved advance whose cut pays nothing is paid at once and a moved salary stops the approval`() {
        val c = Company()
        val (run, f) = draft(c, "AD-1" to 400_228)
        val omit = rule(f.getValue("AD-1"), "OMITIR", ""","note":"Sin anticipo este mes"""")
        c.setCut(run, rules = omit, bank = null, zero = true).andExpect(status().isOk)
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk).andExpect(jsonPath("$.status").value("PAGADA"))
        // Another advance, sent and then its file's salary moves: the approval checks the seal again and refuses.
        val c2 = Company()
        val (run2, _) = draft(c2, "AD-1" to 400_228)
        c2.setCut(run2).andExpect(status().isOk)
        c2.cutReadyLoad(run2)
        c2.rawSubmit(run2).andExpect(status().isOk)
        c2.act(run2, "review", c2.reviewer).andExpect(status().isOk)
        val file2 = c2.query("SELECT id::text FROM payroll_employee WHERE tenant_id = '${c2.tenant}'") { it.getString(1) }.single()
        // V338 HR-2: a cost centre moved is the seal's (the roster does not cover it); a salary moved is the roster's gate, first.
        c2.moveCostCentre(file2)
        c2.act(run2, "approve", c2.approver).expectError(409, "PRL_ADVANCE_LOAD_UNCONFIRMED")
        val c3 = Company()
        val (run3, _) = draft(c3, "AD-1" to 400_228)
        c3.setCut(run3).andExpect(status().isOk)
        c3.cutReadyLoad(run3)
        c3.rawSubmit(run3).andExpect(status().isOk)
        c3.act(run3, "review", c3.reviewer).andExpect(status().isOk)
        c3.raise(
            c3
                .query("SELECT id::text FROM payroll_employee WHERE tenant_id = '${c3.tenant}'") {
                    it.getString(1)
                }.single(),
            "2026-11-10",
            450_000,
        )
        c3.act(run3, "approve", c3.approver).notConfirmed("ROSTER_CHANGED")
    }

    @Test
    fun `TC-PRL-026-34 the advance is paid from the cut's bank and debits the cut's account`() {
        val c = Company()
        val (run, _) = draft(c, "AD-1" to 400_228)
        c.setCut(run).andExpect(status().isOk)
        c.approve(run)
        c.pay(run, c.bank("111020102")).expectError(422, "PRL_LOT_BANK_MISMATCH")
        c.pay(run, c.defaultBank).andExpect(status().isCreated)
        val debit =
            c.query(
                "SELECT a.code FROM journal_entry_line l JOIN account a ON a.id = l.account_id WHERE l.entry_id = '${c.nomEntry(
                    run,
                )}' AND l.debit > 0",
            ) {
                it.getString(1)
            }
        assertEquals(listOf("112040102"), debit)
    }

    @Test
    fun `TC-PRL-083-02 a recall takes back the marks not yet sent, as a return does`() {
        val c = Company()
        val (run, f) = draft(c, "AD-1" to 400_228, "AD-2" to 400_228)
        c.setCut(run).andExpect(status().isOk)
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.approver
            .post("$runs/$run/held-cases", """{"employeeId":"${f.getValue("AD-2")}","note":"Pendiente de revisar"}""", c.version(run))
            .andExpect(status().isCreated)
        assertEquals(
            1,
            c
                .query("SELECT count(*) FROM payroll_held_case WHERE run_id = '$run' AND removed_at IS NULL") {
                    it.getLong(1)
                }.single()
                .toInt(),
        )
        c.hr
            .post("$runs/$run/recall", null, c.version(run))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("BORRADOR"))
        assertEquals(
            0,
            c
                .query("SELECT count(*) FROM payroll_held_case WHERE run_id = '$run' AND removed_at IS NULL") {
                    it.getLong(1)
                }.single()
                .toInt(),
        )
        // The file can now be omitted and the advance sent again.
        c.setCut(run, rules = rule(f.getValue("AD-2"), "OMITIR", ""","note":"Sin anticipo este mes"""")).andExpect(status().isOk)
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-081-10 a Baja registered after the draft takes its person out of the cut, and the new figures are sendable`() {
        val c = Company()
        val (run, files) = draft(c, "AD-1" to 500_001, "AD-2" to 400_228)
        c.setCut(run).andExpect(status().isOk)
        c.cutReadyLoad(run)
        // A Baja of the 10th is registered for the second file after the preparation: the cut is out of date and the control of the
        // fortnight no longer holds (V338 HR-2: the gate replaces HR-1's `PRL_RUN_MOVEMENTS_CHANGED`; saving the cut is gated as a recomputation).
        c.hr
            .post(
                "/api/v1/payroll/movements/terminations",
                """{"employeeId":"${files.getValue("AD-2")}","terminationDate":"2026-11-10","reference":"Carta 33"}""",
                key(),
            ).andExpect(status().isCreated)
        c.rawSubmit(run).notConfirmed("DECLARATION_STALE", "BAJA")
        c.setCut(run).notConfirmed("DECLARATION_STALE", "BAJA")
        // The control is confirmed again: the cut as it was is still the old roster's.
        c.confirmRunControl(run)
        c.rawSubmit(run).notConfirmed("ROSTER_CHANGED")
        // The rule of a person the Baja took out is refused; the cut itself, saved again, is computed anew and leaves him out.
        c.setCut(run, rules = rule(files.getValue("AD-2"), "MONTO", ""","amount":100000""")).expectError(422, "PRL_ADVANCE_RULE_INVALID")
        // AD-1's half is a cent over what it earned to the 15th: the excess is confirmed.
        c.setCut(run, excess = true).andExpect(status().isOk).andExpect(jsonPath("$.advance.loadConfirmedBy").doesNotExist())
        assertEquals(listOf("AD-1"), c.hr.get("$runs/$run").read<List<String>>("$.advance.employees[*].employeeCode"))
        assertEquals(setOf("ANTICIPO"), c.concepts(run, "AD-1").keys)
        assertTrue(c.concepts(run, "AD-2").isEmpty())
        // Its figures are current again (the run's roster fingerprint moved with the cut): sealed, the advance is sent.
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk).andExpect(jsonPath("$.status").value("EN_REVISION"))
    }

    /** A suspension of [code]'s file that an earlier approval authorised (by [run]; a draft stands for it here): registered, then authorised. */
    private fun Company.authorisedSuspension(
        file: String,
        run: String,
        number: String,
        from: String,
        to: String,
        adjustment: Long,
        period: String? = null,
    ) {
        val id = UUID.randomUUID()
        val period = period ?: query("SELECT period_id::text FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single()
        owner(
            "INSERT INTO payroll_personnel_movement (id, tenant_id, number, kind, status, period_id, frequency, payroll_employee_id, " +
                "effective_from, effective_to, reference, salary_adjustment, proof_key, proof_name, proof_mime, proof_size, " +
                "recorded_by, created_by) VALUES ('$id', '$tenant', '$number', 'SUSPENSION', 'REGISTRADA', '$period', " +
                "'MENSUAL_ANTICIPO', '$file', '$from', '$to', 'Constancia 1', $adjustment, 'k/$id', 'c.pdf', 'application/pdf', 10, " +
                "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
        )
        val guard = "ALTER TABLE payroll_personnel_movement %s TRIGGER payroll_personnel_movement_guard_tg"
        owner(guard.format("DISABLE"))
        try {
            owner(
                "UPDATE payroll_personnel_movement SET status = 'AUTORIZADA', run_id = '$run', authorised_by = '${UUID.randomUUID()}', " +
                    "authorised_at = now(), version = version + 1 WHERE id = '$id'",
            )
        } finally {
            owner(guard.format("ENABLE"))
        }
    }

    private fun Company.baja(
        file: String,
        date: String,
        reference: String,
    ) = hr
        .post(
            "/api/v1/payroll/movements/terminations",
            """{"employeeId":"$file","terminationDate":"$date","reference":"$reference"}""",
            key(),
        ).andExpect(status().isCreated)

    @Test
    fun `TC-PRL-081-13 a leaver of the first half, suspended from the 10th, is out of the advance and paid by the settlement`() {
        val c = Company()
        val (run, files) = draft(c, "AD-1" to 400_228, "AD-2" to 400_228)
        // A Baja of the 13th with a suspension from the 10th to the 30th, in force at the 15th: the Baja is before the cut-off, so the file is out
        // of the advance as any leaver before it is (TC-PRL-081-10); no ceiling to bound.
        c.authorisedSuspension(files.getValue("AD-1"), run, "MOV-2026-900501", "2026-11-10", "2026-11-30", 110_000)
        c.baja(files.getValue("AD-1"), "2026-11-13", "Carta 91")
        c.confirmRunControl(run)
        c.setCut(run, rules = rule(files.getValue("AD-1"), "MONTO", ""","amount":100000""")).expectError(422, "PRL_ADVANCE_RULE_INVALID")
        c.setCut(run).andExpect(status().isOk)
        assertEquals(listOf("AD-2"), c.hr.get("$runs/$run").read<List<String>>("$.advance.employees[*].employeeCode"))
        c.cutReadyLoad(run)
        c.approve(run)
        c.close(run)
        // The settlement keeps the leaver (BR-PRL-075): the 1st to the 9th, 400 228 x 9 / 30 = 120 068.4, 120 068, nothing deducted, no advance.
        val settlement = c.prepare(c.month()).andExpect(status().isCreated).read<String>("$.id")
        val lines = c.concepts(settlement, "AD-1")
        assertEquals(120_068, lines["SALARIO"])
        assertEquals(null, lines["AUSENCIA"])
        assertEquals(null, lines["ANTICIPO_APLICADO"])
    }

    @Test
    fun `TC-PRL-081-14 an advance paid to a person who then leaves suspended is netted by the settlement, whose net stays above 0`() {
        val c = Company()
        val (run, files) = draft(c, "AD-1" to 400_228)
        c.setCut(run).andExpect(status().isOk) // the half: 200 114
        c.cutReadyLoad(run)
        c.approve(run)
        c.close(run)
        // (HR-2d: unchanged by the pay end rule, since the advance was paid before the suspension was known; TC-PRL-081-15 has it known.)
        // After the advance: a suspension of the 16th to the 30th and a Baja of the 20th. The settlement pays the 1st to the 15th only, the days
        // before the suspension: 400 228 x 15 / 30 = 200 114, with the 12 500 bonus and the 9 666 IGSS, 202 948 available: the advance of 200 114 is
        // netted whole (the file earned 200 114 in the month) and the net is 2 834, not below 0.
        val month = c.month()
        c.authorisedSuspension(files.getValue("AD-1"), run, "MOV-2026-900502", "2026-11-16", "2026-11-30", 110_000, month)
        c.baja(files.getValue("AD-1"), "2026-11-20", "Carta 92")
        val settlement = c.prepare(month).andExpect(status().isCreated).read<String>("$.id")
        val lines = c.concepts(settlement, "AD-1")
        assertEquals(200_114, lines["SALARIO"])
        assertEquals(null, lines["AUSENCIA"])
        assertEquals(200_114, lines["ANTICIPO_APLICADO"])
        assertEquals(2_834, c.hr.get("$runs/$settlement").read<Int>("$.net"))
    }

    @Test
    fun `TC-PRL-081-15 a person suspended at the advance's cut-off is advanced on the days before the suspension only`() {
        val c = Company()
        val (run, files) = draft(c, "AD-1" to 400_228, "AD-2" to 400_228)
        // AD-1 is not leaving: a suspension of the 10th to the 30th is in force on the 15th and on the month's end. The cut keeps him (V338:Q7-SUSP)
        // with the pay end the 9th: he has earned 400 228 x 9 / 30 = 120 068.4, 120 068, to the 15th and to the month's end (not 200 114 and 400 228).
        c.authorisedSuspension(files.getValue("AD-1"), run, "MOV-2026-900511", "2026-11-10", "2026-11-30", 110_000)
        c.confirmRunControl(run)
        // The default half (200 114) is over what he has earned (120 068): the cut is refused until a rule brings it under the ceiling.
        c.setCut(run).expectError(422, "PRL_ADVANCE_OVER_CEILING")
        c.setCut(run, rules = rule(files.getValue("AD-1"), "MONTO", ""","amount":100000""")).andExpect(status().isOk)
        val cut = c.hr.get("$runs/$run")
        assertEquals(120_068, cut.read<List<Int>>("$.advance.employees[?(@.employeeCode == 'AD-1')].earnedTo15").single())
        assertEquals(120_068, cut.read<List<Int>>("$.advance.employees[?(@.employeeCode == 'AD-1')].ceiling").single())
        assertEquals(200_114, cut.read<List<Int>>("$.advance.employees[?(@.employeeCode == 'AD-2')].earnedTo15").single())
        c.cutReadyLoad(run)
        c.approve(run)
        c.close(run)
        // The settlement pays the same 9 days (the suspension is in force on the 30th), deducts nothing and nets the 100 000; he is not terminated.
        val settlement = c.prepare(c.month()).andExpect(status().isCreated).read<String>("$.id")
        val lines = c.concepts(settlement, "AD-1")
        assertEquals(120_068, lines["SALARIO"])
        assertEquals(null, lines["AUSENCIA"])
        assertEquals(100_000, lines["ANTICIPO_APLICADO"])
        assertTrue(c.hr.get("$runs/$settlement").read<Int>("$.net") > 0)
        assertEquals(
            listOf<String?>(null),
            c.query("SELECT termination_date::text FROM payroll_employee WHERE id = '${files.getValue("AD-1")}'") { it.getString(1) },
        )
    }

    @Test
    fun `TC-PRL-081-11 saving the cut waits for a movement write holding the period, so the two are ordered`() {
        val c = Company()
        val (run, _) = draft(c, "AD-1" to 500_001)
        val period = c.query("SELECT period_id::text FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single()
        // A movement write holds the period `FOR SHARE` from its window check to its commit: saving the cut stores the roster's fingerprint, so
        // it takes the period `FOR NO KEY UPDATE` as a recomputation does (TC-PRL-020-04) and answers only after the holder commits.
        lateinit var saved: Pair<Thread, AtomicReference<String>>
        holding(c, "SELECT 1 FROM payroll_period WHERE id = '$period' FOR SHARE") {
            saved = inThread { c.setCut(run).summary() }
            Thread.sleep(1_500)
            assertTrue(saved.first.isAlive, "saving the cut waits for the movement write's period lock")
        }
        saved.first.join(30_000)
        assertTrue(saved.second.get().startsWith("200 "), saved.second.get())
    }

    @Test
    fun `TC-PRL-083-06 the control's declarant and confirmer stay makers of the resubmitted round after a recall and cannot approve it`() {
        val c = Company()
        c.declarant = signedIn(c.tenant, PrlPermissions.EMPLOYEE, PrlPermissions.REVIEW, PrlPermissions.APPROVE, PrlPermissions.READ)
        c.confirmer = signedIn(c.tenant, PrlPermissions.EMPLOYEE, PrlPermissions.REVIEW, PrlPermissions.APPROVE, PrlPermissions.READ)
        val (run, _) = draft(c, "AD-1" to 500_001)

        fun roundOf() = c.query("SELECT round_id::text FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single()

        fun editors(round: String) =
            c.query("SELECT actor_id::text FROM approval_step WHERE round_id = '$round' AND kind = 'EDIT' ORDER BY 1") { it.getString(1) }
        c.setCut(run, rate = 4_000).andExpect(status().isOk)
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk)
        val first = roundOf()
        val makers =
            c
                .query("SELECT user_id::text FROM payroll_run_maker WHERE run_id = '$run' AND source = 'DECLARATION' ORDER BY 1") {
                    it.getString(1)
                }
        // The makers are noted at the submission: the two people who declared and confirmed the control (and the preparer, by his own source).
        assertEquals(2, makers.size)
        assertTrue(editors(first).containsAll(makers))
        c.hr
            .post("$runs/$run/recall", null, c.version(run))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("BORRADOR"))
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk)
        val second = roundOf()
        assertTrue(first != second)
        assertTrue(editors(second).containsAll(makers), "the makers are kept by the resubmitted round")
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        // The engine bars each of them from the approval (the role is the editor's), as it bars a movement's recorder (TC-PRL-083-05).
        for (maker in listOfNotNull(c.declarant, c.confirmer)) {
            c.act(run, "approve", maker).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("EDITOR"))
        }
        c.act(run, "approve", c.approver).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-083-05 a movement's recorder stays a maker of the resubmitted round after a recall and cannot approve it`() {
        val c = Company()
        val (run, files) = draft(c, "AD-1" to 500_001)
        val recorder = signedIn(c.tenant, PrlPermissions.EMPLOYEE, PrlPermissions.REVIEW, PrlPermissions.APPROVE, PrlPermissions.READ)
        // A Baja of the 15th keeps the person in the advance; its recorder is a maker of the run (BR-PRL-053), the cut saved after it.
        recorder
            .post(
                "/api/v1/payroll/movements/terminations",
                """{"employeeId":"${files.getValue("AD-1")}","terminationDate":"2026-11-15","reference":"Carta 83"}""",
                key(),
            ).andExpect(status().isCreated)
        val recorderId =
            c.query("SELECT recorded_by::text FROM payroll_personnel_movement WHERE reference = 'Carta 83'") { it.getString(1) }.single()

        fun roundOf() = c.query("SELECT round_id::text FROM payroll_run WHERE id = '$run'") { it.getString(1) }.single()

        fun editors(round: String) =
            c.query("SELECT actor_id::text FROM approval_step WHERE round_id = '$round' AND kind = 'EDIT' ORDER BY 1") { it.getString(1) }
        c.confirmRunControl(run) // the Baja changed the fortnight's personnel after the control was confirmed (V338 HR-2)
        c.setCut(run, rate = 4_000).andExpect(status().isOk)
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk)
        val first = roundOf()
        assertEquals(listOf(recorderId), editors(first))
        c.hr
            .post("$runs/$run/recall", null, c.version(run))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("BORRADOR"))
        c.cutReadyLoad(run)
        c.rawSubmit(run).andExpect(status().isOk)
        val second = roundOf()
        assertTrue(first != second)
        assertEquals(listOf(recorderId), editors(second))
        val reviewer = signedIn(c.tenant, PrlPermissions.REVIEW, PrlPermissions.READ)
        c.act(run, "review", reviewer).andExpect(status().isOk)
        c.act(run, "approve", recorder).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("EDITOR"))
        c.act(run, "approve", c.approver).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-081-09 a file whose absences leave it less than the default advance still gets a draft that a rule mends`() {
        val c = Company()
        val file = c.file("AD-1", salary = 400_228)
        val c0 =
            c.hr
                .post(
                    "$files/$file/staff-documents",
                    """{"kind":"AUSENCIA_SIN_GOCE","dateFrom":"2026-11-01","dateTo":"2026-11-20","reference":"Acta 1"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val boss = signedIn(c.tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.READ)
        boss.post("/api/v1/payroll/staff-documents/$c0/approve", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        // 20 days of 30 are lost: the ceiling is a third of the salary, under the default half.
        val run = c.advance(c.open("Q1")).andExpect(status().isCreated).read<String>("$.id")
        val cut = c.hr.get("$runs/$run")
        assertEquals(133_410, cut.read<Int>("$.advance.employees[0].ceiling"))
        // The default advance is over it: the draft exists, but it is not sealed, and a rule under the ceiling mends it.
        c.hr.post("$runs/$run/load-confirmation", null, c.version(run)).expectError(422, "PRL_ADVANCE_OVER_CEILING")
        c.setCut(run, rules = rule(file, "MONTO", ""","amount":100000""")).andExpect(status().isOk)
        c.cutReadyLoad(run)
        c.act(run, "recompute", c.hr).andExpect(status().isOk).andExpect(jsonPath("$.advance.loadConfirmedBy").doesNotExist())
    }

    private fun settleNovember(c: Company): String {
        val low = c.file("AD-1", salary = 1_000_000)
        c.file("AD-2", salary = 400_228)
        c.raise(low, "2026-11-20", 400_228) // the month is paid at the salary of its end: the advance was of the old one
        c.paidAdvance()
        val run = c.prepare(c.month()).andExpect(status().isCreated).read<String>("$.id")
        c.approve(run)
        return run
    }

    @Test
    fun `TC-PRL-084-01 the advance ledger shows the balance carried and reconciles with the books`() {
        val c = Company()
        val november = settleNovember(c)
        c.close(november).andExpect(status().isOk)
        val ledger = signedIn(c.tenant, PrlPermissions.READ)
        val nov = ledger.get("/api/v1/payroll/advances", "month" to "2026-11")
        nov.andExpect(status().isOk).andExpect(jsonPath("$.month").value("2026-11"))
        assertEquals(500_000, nov.read<List<Int>>("$.employees[?(@.employeeCode == 'AD-1')].advanced").single())
        assertEquals(400_228, nov.read<List<Int>>("$.employees[?(@.employeeCode == 'AD-1')].applied").single())
        assertEquals(99_772, nov.read<List<Int>>("$.employees[?(@.employeeCode == 'AD-1')].carriedOut").single())
        assertEquals(0, nov.read<List<Int>>("$.employees[?(@.employeeCode == 'AD-2')].carriedOut").single())
        assertEquals(99_772, nov.read<Int>("$.accounts[0].books"))
        nov.andExpect(jsonPath("$.accounts[0].reconciled").value(true)).andExpect(jsonPath("$.accounts[0].accountCode").value("112040102"))
        // Another month shows the balance carried in; a reader with no payroll permission, a bad month and another parameter are refused.
        assertEquals(
            99_772,
            ledger
                .get(
                    "/api/v1/payroll/advances",
                    "month" to "2026-12",
                ).read<List<Int>>("$.employees[?(@.employeeCode == 'AD-1')].carriedIn")
                .single(),
        )
        signedIn(c.tenant, "employee.read").get("/api/v1/payroll/advances", "month" to "2026-11").andExpect(status().isForbidden)
        ledger.get("/api/v1/payroll/advances", "month" to "2026-13").expectError(400, "QUERY_PARAM_INVALID")
        ledger.get("/api/v1/payroll/advances").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-PRL-084-02 the next month's settlement nets the carried balance first`() {
        val c = Company()
        val november = settleNovember(c)
        c.close(november).andExpect(status().isOk)
        // December: its advance paid, then its settlement.
        val q1 = c.open("Q1", "2026-12")
        val advance = c.advance(q1).andExpect(status().isCreated).read<String>("$.id")
        c.approve(advance)
        c.pay(advance, c.defaultBank, reference = "TRF-DIC-1").andExpect(status().isCreated)
        val dec = c.open("MES", "2026-12").also { c.validate(it).andExpect(status().isOk) }
        val settlement = c.prepare(dec).andExpect(status().isCreated).read<String>("$.id")
        // AD-1: the December advance (200 114) and the 99 772 carried; AD-2 only its own.
        assertEquals(200_114L + 99_772L, c.concepts(settlement, "AD-1")["ANTICIPO_APLICADO"])
        assertEquals(200_114L, c.concepts(settlement, "AD-2")["ANTICIPO_APLICADO"])
        // The database holds a line to the advance and the balance carried, and to what was ever advanced.
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_run_line SET amount = 400000 WHERE run_id = '$settlement' AND concept = 'ANTICIPO_APLICADO' AND amount = 299886",
                ).isNotBlank(),
        )
        // The December advance is not voided while its own settlement is live.
        c.act(advance, "payment/void", c.payerVoider, """{"reason":"Error de banco"}""").expectError(409, "PRL_ADVANCE_SETTLED")
        // November's settlement is voided, and November's advance still is not voided: December's settlement nets part of it as a carried balance.
        c.act(november, "payment/void", c.payerVoider, """{"reason":"Error de banco"}""").andExpect(status().isOk)
        c.act(november, "void", c.voider, """{"reason":"Error de banco"}""").andExpect(status().isOk)
        val novAdvance =
            c
                .query("SELECT id::text FROM payroll_run WHERE kind = 'ANTICIPO' ORDER BY created_at LIMIT 1") {
                    it.getString(1)
                }.single()
        c
            .act(novAdvance, "payment/void", c.payerVoider, """{"reason":"Error de banco"}""")
            .expectError(409, "PRL_ADVANCE_SETTLED")
            .andExpect(jsonPath("$.params.run").value(settlement))
    }

    @Test
    fun `TC-PRL-084-03 a difference between the books and the advances stops the settlement's payment`() {
        val c = Company()
        val november = settleNovember(c)
        // A line of the advance's own entry moves by a cent, as a fix by hand outside the application would.
        c.owner("ALTER TABLE journal_entry_line DISABLE TRIGGER USER")
        try {
            c.owner(
                "UPDATE journal_entry_line SET debit = debit + 1 WHERE tenant_id = '${c.tenant}' AND debit > 0 " +
                    "AND account_id = '${c.chart.getValue("112040102")}'",
            )
        } finally {
            c.owner("ALTER TABLE journal_entry_line ENABLE TRIGGER USER")
        }
        c.pay(november, c.defaultBank).expectError(409, "PRL_ADVANCE_UNRECONCILED")
    }

    @Test
    fun `TC-PRL-084-05 a settlement whose every net is zero is posted only when the advances agree with the books`() {
        val c = Company()
        c.file("AD-1", salary = 400_228)
        c.paidAdvance()
        // The advance's entry moves by a cent, as a fix by hand outside the application would.
        c.owner("ALTER TABLE journal_entry_line DISABLE TRIGGER USER")
        try {
            c.owner(
                "UPDATE journal_entry_line SET debit = debit + 1 WHERE tenant_id = '${c.tenant}' AND debit > 0 " +
                    "AND account_id = '${c.chart.getValue("112040102")}'",
            )
        } finally {
            c.owner("ALTER TABLE journal_entry_line ENABLE TRIGGER USER")
        }
        val run = c.prepare(c.month()).andExpect(status().isCreated).read<String>("$.id")
        val net = c.hr.get("$runs/$run").read<Int>("$.net")
        // The owner raises the IGSS line by the whole net while the run is a draft: the zero-net run (BR-PRL-031).
        c.owner(
            "ALTER TABLE payroll_run_line DISABLE TRIGGER payroll_run_line_guard_tg; " +
                "UPDATE payroll_run_line SET amount = amount + $net WHERE run_id = '$run' AND concept = 'IGSS_LABORAL'; " +
                "ALTER TABLE payroll_run_line ENABLE TRIGGER payroll_run_line_guard_tg; " +
                "UPDATE payroll_run SET deductions = deductions + $net, net = 0, version = version + 1 WHERE id = '$run'",
        )
        c.rawSubmit(run).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "approve", c.approver).expectError(409, "PRL_ADVANCE_UNRECONCILED")
    }

    /** The owner raises a file's IGSS line of the draft [run] by his whole net while it is a draft: his net is 0 (BR-PRL-031). */
    private fun Company.zeroNetOf(
        run: String,
        file: String,
        net: Long,
    ) = owner(
        "ALTER TABLE payroll_run_line DISABLE TRIGGER payroll_run_line_guard_tg; " +
            "UPDATE payroll_run_line SET amount = amount + $net WHERE run_id = '$run' AND payroll_employee_id = '$file' " +
            "AND concept = 'IGSS_LABORAL'; " +
            "ALTER TABLE payroll_run_line ENABLE TRIGGER payroll_run_line_guard_tg; " +
            "UPDATE payroll_run SET deductions = deductions + $net, net = net - $net, version = version + 1 WHERE id = '$run'",
    )

    @Test
    fun `TC-PRL-084-06 a month with no advance nets the carried balance and its payment reconciles`() {
        val c = Company()
        val november = settleNovember(c)
        c.close(november).andExpect(status().isOk)
        val dec = c.open("MES", "2026-12").also { c.validate(it).andExpect(status().isOk) }
        val run =
            c
                .prepare(
                    dec,
                ).andExpect(status().isCreated)
                .also { assertEquals(null, it.read<String?>("$.advanceRunId")) }
                .read<String>("$.id")
        assertEquals(99_772L, c.concepts(run, "AD-1")["ANTICIPO_APLICADO"])
        c.approve(run)
        c.close(run).andExpect(status().isOk)
        val ledger = signedIn(c.tenant, PrlPermissions.READ).get("/api/v1/payroll/advances", "month" to "2026-12")
        assertEquals(0, ledger.read<Int>("$.accounts[0].books"))
        ledger.andExpect(jsonPath("$.accounts[0].reconciled").value(true))
        assertEquals(0, ledger.read<List<Int>>("$.employees[?(@.employeeCode == 'AD-1')].carriedOut").single())
        assertEquals(99_772, ledger.read<List<Int>>("$.employees[?(@.employeeCode == 'AD-1')].applied").single())
    }

    @Test
    fun `TC-PRL-084-07 a zero-net settlement posts at its approval and the ledger holds what it applied`() {
        val c = Company()
        c.file("AD-1", salary = 400_228)
        c.paidAdvance()
        val run = c.prepare(c.month()).andExpect(status().isCreated).read<String>("$.id")
        c.zeroNetOf(
            run,
            c
                .query("SELECT id::text FROM payroll_employee WHERE tenant_id = '${c.tenant}'") {
                    it.getString(1)
                }.single(),
            c.hr
                .get("$runs/$run")
                .read<Int>("$.net")
                .toLong(),
        )
        c.rawSubmit(run).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk).andExpect(jsonPath("$.status").value("CERRADA"))
        val ledger = signedIn(c.tenant, PrlPermissions.READ).get("/api/v1/payroll/advances", "month" to "2026-11")
        ledger.andExpect(jsonPath("$.accounts[0].reconciled").value(true))
        assertEquals(200_114, ledger.read<Int>("$.accounts[0].applied"))
        assertEquals(0, ledger.read<Int>("$.accounts[0].balance"))
    }

    @Test
    fun `TC-PRL-084-08 a zero lot posts its one entry and the ledger holds what it applied`() {
        val c = Company()
        val f1 = c.file("AD-1", salary = 400_228)
        val f2 = c.file("AD-2", salary = 400_228)
        c.paidAdvance()
        val run = c.prepare(c.month()).andExpect(status().isCreated).read<String>("$.id")
        c.zeroNetOf(
            run,
            f1,
            c.concepts(run, "AD-1").let {
                c.hr
                    .get("$runs/$run")
                    .read<List<Int>>("$.employees[?(@.employeeCode == 'AD-1')].net")
                    .single()
                    .toLong()
            },
        )
        c.rawSubmit(run).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.approver
            .post(
                "$runs/$run/held-cases",
                """{"employeeId":"$f2","note":"Pendiente de revisar"}""",
                c.version(run),
            ).andExpect(status().isCreated)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        assertEquals("PAGADO", c.query("SELECT status FROM payroll_lot WHERE run_id = '$run'") { it.getString(1) }.single())
        assertEquals(0L, c.query("SELECT amount FROM payroll_lot WHERE run_id = '$run'") { it.getLong(1) }.single())
        val ledger = signedIn(c.tenant, PrlPermissions.READ).get("/api/v1/payroll/advances", "month" to "2026-11")
        ledger.andExpect(jsonPath("$.accounts[0].reconciled").value(true))
        assertEquals(200_114, ledger.read<Int>("$.accounts[0].applied"))
    }

    @Test
    fun `TC-PRL-029-13 the database refuses the void of an advance whose carried balance a later settlement nets, for every writer`() {
        val c = Company()
        val november = settleNovember(c)
        c.close(november).andExpect(status().isOk)
        val dec = c.open("MES", "2026-12").also { c.validate(it).andExpect(status().isOk) }
        val december = c.prepare(dec).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(99_772L, c.concepts(december, "AD-1")["ANTICIPO_APLICADO"])
        // November's settlement no longer names the advance: its payment and the run are voided; December's still nets 99 772 of the advance.
        c.act(november, "payment/void", c.payerVoider, """{"reason":"Error de banco"}""").andExpect(status().isOk)
        c.act(november, "void", c.voider, """{"reason":"Error de banco"}""").andExpect(status().isOk)
        val advance =
            c
                .query(
                    "SELECT id::text FROM payroll_run WHERE kind = 'ANTICIPO' ORDER BY created_at LIMIT 1",
                ) { it.getString(1) }
                .single()
        val refused =
            c.refusedWith(
                "UPDATE payroll_payment SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = " +
                    "'${UUID.randomUUID()}', version = version + 1 WHERE run_id = '$advance'; " +
                    "UPDATE payroll_lot SET status = 'POR_PAGAR', bank_account_id = NULL, version = version + 1 " +
                    "WHERE run_id = '$advance'; " +
                    "UPDATE payroll_run SET status = 'APROBADA', version = version + 1 WHERE id = '$advance'",
            )
        assertTrue(refused.contains("a live settlement of a later month nets part of the advance"), refused)
        // Once December's settlement is discarded the advance is free to be voided at the table.
        c.act(december, "discard", c.hr).andExpect(status().isOk)
        c.act(advance, "payment/void", c.payerVoider, """{"reason":"Error de banco"}""").andExpect(status().isOk)
    }

    // ---- RUN-2 review: the race, the void that must pass, a shared account --------------------------------------------------------

    /** Holds [sql] (a `SELECT ... FOR UPDATE`) as the owner until [during] returns, as a request in flight would. */
    private fun holding(
        c: Company,
        sql: String,
        during: () -> Unit,
    ) = TestTenants.asOwner(c.tenant) { connection ->
        connection.createStatement().use { it.executeQuery(sql).use { rs -> assertTrue(rs.next(), "the row to hold exists: $sql") } }
        during()
    }

    private fun inThread(work: () -> String): Pair<Thread, AtomicReference<String>> {
        val result = AtomicReference("")
        return Thread { result.set(work()) }.also { it.start() } to result
    }

    private fun ResultActions.summary() = andReturn().response.let { "${it.status} ${it.contentAsString}" }

    @Test
    fun `TC-PRL-029-14 a void waits for the settlement being prepared and is refused, in the other order the preparation nets nothing`() {
        val c = Company()
        c.file("AD-1", salary = 1_000_000)
        val advance = c.paidAdvance()
        val december = c.open("MES", "2026-12").also { c.validate(it).andExpect(status().isOk) }
        val reason = """{"reason":"Error de banco"}"""
        val sequence = "SELECT 1 FROM number_sequence WHERE tenant_id = '${c.tenant}' AND type = 'NOM' FOR UPDATE"
        // The preparation holds the advance FOR SHARE (it reads the carried balance), then waits for the run number: the void asks for the
        // advance meanwhile, waits for the preparation, and is refused once the settlement is committed (UC-PRL-029 E8).
        lateinit var prepared: Pair<Thread, AtomicReference<String>>
        lateinit var voided: Pair<Thread, AtomicReference<String>>
        holding(c, sequence) {
            prepared = inThread { c.prepare(december).summary() }
            Thread.sleep(1_500)
            voided = inThread { c.act(advance, "payment/void", c.payerVoider, reason).summary() }
            Thread.sleep(1_500)
        }
        prepared.first.join(60_000)
        voided.first.join(60_000)
        assertTrue(prepared.second.get().startsWith("201"), prepared.second.get())
        assertTrue(voided.second.get().startsWith("409") && voided.second.get().contains("PRL_ADVANCE_SETTLED"), voided.second.get())
        assertEquals("PAGADA", c.hr.get("$runs/$advance").read<String>("$.status"))
        val settlement = JsonPath.read<String>(prepared.second.get().substringAfter(' '), "$.id")
        assertEquals(500_000L, c.concepts(settlement, "AD-1")["ANTICIPO_APLICADO"])
        // The other order: the void holds the advance and waits for its lot; the preparation waits for the advance, then reads it voided.
        c.act(settlement, "discard", c.hr).andExpect(status().isOk)
        val lot = "SELECT 1 FROM payroll_lot WHERE tenant_id = '${c.tenant}' AND run_id = '$advance' FOR UPDATE"
        holding(c, lot) {
            voided = inThread { c.act(advance, "payment/void", c.payerVoider, reason).summary() }
            Thread.sleep(1_500)
            prepared = inThread { c.prepare(december).summary() }
            Thread.sleep(1_500)
        }
        prepared.first.join(60_000)
        voided.first.join(60_000)
        assertTrue(voided.second.get().startsWith("200"), voided.second.get())
        assertTrue(prepared.second.get().startsWith("201"), prepared.second.get())
        val second = JsonPath.read<String>(prepared.second.get().substringAfter(' '), "$.id")
        assertNull(c.concepts(second, "AD-1")["ANTICIPO_APLICADO"], "the voided advance is no carried balance")
        assertEquals("APROBADA", c.hr.get("$runs/$advance").read<String>("$.status"))
    }

    /**
     * The statements a payment's void and its run's return to approved run as, at the table (TC-PRL-029-04). The payment's own check of its
     * entry is deferred to the commit, so a run that passes is rolled back: only the guards of the statements are in question.
     */
    private fun voidAtTheTable(advance: String) =
        listOf(
            "UPDATE payroll_payment SET status = 'ANULADO', void_reason = 'x', voided_at = now(), voided_by = '${UUID.randomUUID()}', " +
                "version = version + 1 WHERE run_id = '$advance'",
            "UPDATE payroll_lot SET status = 'POR_PAGAR', bank_account_id = NULL, version = version + 1 WHERE run_id = '$advance'",
            "UPDATE payroll_run SET status = 'APROBADA', version = version + 1 WHERE id = '$advance'",
        )

    private fun passesAtTheTable(
        c: Company,
        advance: String,
    ) = assertNull(TestTenants.ownerAttempt(c.tenant, *voidAtTheTable(advance).toTypedArray()), "the guards let the void of $advance pass")

    private fun refusedAtTheTable(
        c: Company,
        advance: String,
    ): String = TestTenants.ownerAttempt(c.tenant, *voidAtTheTable(advance).toTypedArray()) ?: error("not refused: $advance")

    @Test
    fun `TC-PRL-029-15 the database lets the void of an advance pass when no live settlement nets it, for every writer`() {
        // (a) A later settlement made before the advance was paid holds no ANTICIPO_APLICADO line.
        run {
            val c = Company()
            c.file("AD-1", salary = 1_000_000)
            val advance = c.advance(c.open("Q1")).andExpect(status().isCreated).read<String>("$.id")
            c.approve(advance)
            val december = c.open("MES", "2026-12").also { c.validate(it).andExpect(status().isOk) }
            val settlement = c.prepare(december).andExpect(status().isCreated).read<String>("$.id")
            assertNull(c.concepts(settlement, "AD-1")["ANTICIPO_APLICADO"])
            c.pay(advance, c.bank()).andExpect(status().isCreated)
            passesAtTheTable(c, advance)
        }
        // (b) An employee outside the advance: the settlement nets another file's balance, and the voided advance holds no line of it.
        run {
            val c = Company()
            val first = c.file("AD-1", salary = 1_000_000)
            val second = c.file("AD-2", salary = 400_228)
            val october = c.advance(c.open("Q1", "2026-10")).andExpect(status().isCreated).read<String>("$.id")
            c.setCut(october, rules = rule(second, "OMITIR", ""","note":"Sin anticipo""""), zero = true).andExpect(status().isOk)
            c.cutReadyLoad(october)
            c.approve(october)
            c.verifyBanks()
            c.pay(october, c.bank()).andExpect(status().isCreated)
            val november = c.advance(c.open("Q1")).andExpect(status().isCreated).read<String>("$.id")
            c.setCut(november, rules = rule(first, "OMITIR", ""","note":"Sin anticipo""""), zero = true).andExpect(status().isOk)
            c.cutReadyLoad(november)
            c.approve(november)
            c.pay(november, c.bank(), reference = "TRF-NOV").andExpect(status().isCreated)
            c.terminate(second, "2026-11-30")
            val december = c.open("MES", "2026-12").also { c.validate(it).andExpect(status().isOk) }
            val settlement = c.prepare(december).andExpect(status().isCreated).read<String>("$.id")
            assertEquals(500_000L, c.concepts(settlement, "AD-1")["ANTICIPO_APLICADO"], "the October balance of AD-1 is netted")
            assertNull(c.concepts(settlement, "AD-2")["ANTICIPO_APLICADO"])
            passesAtTheTable(c, november)
            // The October advance is still netted by the live settlement, and the guard refuses it.
            assertTrue(refusedAtTheTable(c, october).contains("a live settlement of a later month nets part of the advance"))
        }
        // (c) A settlement of the advance's own month that is no longer live: the guard's clause for later months does not read it, and the
        // one for the month's own settlement (TC-PRL-029-04, which refuses while that settlement is live) lets the void through.
        run {
            val c = Company()
            c.file("AD-1", salary = 500_000)
            val advance = c.paidAdvance()
            val settlement = c.prepare(c.month()).andExpect(status().isCreated).read<String>("$.id")
            c.act(settlement, "discard", c.hr).andExpect(status().isOk)
            passesAtTheTable(c, advance)
        }
    }

    @Test
    fun `TC-PRL-084-09 an entry of another module on the cut's account does not disturb the book check`() {
        val c = Company()
        // The cut's account carries the ADVANCES role as well (a payables employee advance posts there): a second 11204 account of the company.
        val shared = UUID.randomUUID()
        val role = c.chart.getValue("112040102")
        c.owner(
            "INSERT INTO account (id, tenant_id, code, name, parent_id, role, status) " +
                "SELECT '$shared', tenant_id, '112040198', 'Anticipos a empleados', parent_id, role, status FROM account WHERE id = '$role'",
        )
        c.owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${c.tenant}', 'ADVANCES', '$shared')")
        val accountant = signedIn(c.tenant, "journal.post", "journal.read")
        accountant
            .post(
                "/api/v1/journal-entries",
                """{"date":"2026-11-10","concept":"Anticipo a un empleado (cuentas por pagar)","lines":[""" +
                    """{"accountId":"$shared","debit":75000,"credit":0},""" +
                    """{"accountId":"${c.chart.getValue("111020101")}","debit":0,"credit":75000}]}""",
                key(),
            ).andExpect(status().isCreated)
        c.file("AD-1", salary = 1_000_000)
        c.file("AD-2", salary = 400_228)
        val advance = c.advance(c.open("Q1")).andExpect(status().isCreated).read<String>("$.id")
        c.setCut(advance, account = shared).andExpect(status().isOk)
        c.cutReadyLoad(advance)
        c.approve(advance)
        c.verifyBanks()
        c.pay(advance, c.bank()).andExpect(status().isCreated)
        val settlement = c.prepare(c.month()).andExpect(status().isCreated).read<String>("$.id")
        c.approve(settlement)
        // The book check reads payroll's own entries on the account, not its whole balance: the settlement is paid, and credits the cut's account.
        c.close(settlement).andExpect(status().isOk)
        val credit =
            c
                .query(
                    "SELECT sum(l.credit) FROM journal_entry_line l WHERE l.entry_id = '${c.nomEntry(
                        settlement,
                    )}' AND l.account_id = '$shared'",
                ) { it.getLong(1) }
                .single()
        assertEquals(700_114L, credit)
    }

    @Test
    fun `TC-PRL-085-01 the preparer lists the accounts and banks a cut may name without the account or bank permissions`() {
        val c = Company()
        val bank = UUID.randomUUID()
        val quetzal = c.chart.getValue("111020101")
        c.owner(
            "INSERT INTO bank_account (id, tenant_id, name, bank_name, account_type, account_number, ledger_account_id, active, " +
                "currency) " +
                "VALUES ('$bank', '${c.tenant}', 'Cuenta de nómina', 'Banco Uno', 'MONETARIA', '12345678901234', '$quetzal', true, " +
                "'GTQ'), " +
                "('${UUID.randomUUID()}', '${c.tenant}', 'Cuenta apagada', 'Banco Dos', 'MONETARIA', '99999999999999', '$quetzal', false, 'GTQ')",
        )
        val prepare = signedIn(c.tenant, PrlPermissions.PREPARE)
        val options = prepare.get("/api/v1/payroll/advance-options")
        options.andExpect(status().isOk)
        // The default account is the role's; every account is under 11204; no cash or bank account is offered.
        assertEquals(1, options.read<List<Any>>("$.accounts[?(@.isDefault == true)]").size)
        assertEquals("112040102", options.read<List<String>>("$.accounts[?(@.isDefault == true)].code").single())
        assertTrue(options.read<List<String>>("$.accounts[*].code").all { it.startsWith("11204") })
        // The active bank is listed with its number masked but the last four, the inactive one is not, and nothing shows a balance.
        options.andExpect(jsonPath("$.banks[?(@.id == '$bank')].maskedNumber").value("**********1234"))
        assertTrue(options.read<List<String>>("$.banks[*].name").none { it == "Cuenta apagada" })
        assertTrue(
            !options
                .andReturn()
                .response.contentAsString
                .contains("12345678901234"),
        )
        assertTrue(
            !options
                .andReturn()
                .response.contentAsString
                .contains("balance"),
        )
        // Another permission is refused, and a run's cut names its bank for a reader without `bank.read`.
        signedIn(c.tenant, PrlPermissions.READ).get("/api/v1/payroll/advance-options").expectError(403, "AUTH_FORBIDDEN")
        c.file("AD-1")
        val run = c.advance(c.open("Q1")).andExpect(status().isCreated).read<String>("$.id")
        c.setCut(run, bank = bank).andExpect(status().isOk)
        signedIn(c.tenant, PrlPermissions.READ)
            .get("$runs/$run")
            .andExpect(jsonPath("$.advance.bankAccountId").value(bank.toString()))
            .andExpect(jsonPath("$.advance.bankAccountName").value("Cuenta de nómina · Banco Uno"))
    }
}
