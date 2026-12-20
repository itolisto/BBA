package com.bbacore.payroll.prl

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

        fun advance(
            period: String,
            client: TestClient = hr,
        ): ResultActions = client.post(runs, """{"periodId":"$period","kind":"ANTICIPO","frequency":"MENSUAL_ANTICIPO"}""", key())

        fun prepare(
            period: String,
            frequency: String = "MENSUAL_ANTICIPO",
            client: TestClient = hr,
        ): ResultActions = client.post(runs, """{"periodId":"$period","kind":"ORDINARIA","frequency":"$frequency"}""", key())

        fun version(run: String): Map<String, String> = mapOf("If-Match" to "\"${hr.get("$runs/$run").read<Int>("$.version")}\"")

        fun act(
            run: String,
            action: String,
            client: TestClient,
            body: String? = null,
        ): ResultActions {
            if (action == "submit" && verifyOnSubmit) verifyBanks()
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
        // ⌊500 001 ÷ 2⌋ and the old salary's half: nothing but the one line, no deduction, bonus, provision or contribution.
        assertEquals(mapOf("ANTICIPO" to 250_000L), c.concepts(id, "AD-1"))
        assertEquals(mapOf("ANTICIPO" to 200_114L), c.concepts(id, "AD-4"))
        assertEquals(450_114, run.read<Int>("$.gross"))
        assertEquals(0, run.read<Int>("$.deductions"))
        assertEquals(450_114, run.read<Int>("$.net"))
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
        assertEquals(250_000L, first["ANTICIPO_APLICADO"])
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
        assertEquals(250_000L + 200_114L, advances)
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
    fun `TC-PRL-017-14 a negative net refuses the settlement, naming the employee`() {
        val c = Company()
        val low = c.file("AD-1", salary = 1_000_000)
        c.file("AD-2", salary = 400_228)
        c.raise(low, "2026-11-20", 400_228) // the month is paid at the salary of its end: the advance was of the old one
        c.paidAdvance()
        val month = c.month()
        c
            .prepare(month)
            .expectError(422, "PRL_NET_NEGATIVE")
            .andExpect(jsonPath("$.params.employees[0]").value("AD-1"))
            .andExpect(jsonPath("$.params.employees.length()").value(1))
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_run WHERE kind = 'ORDINARIA'") { it.getLong(1) }.single())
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
        c.owner("DELETE FROM system_account WHERE tenant_id = '${c.tenant}' AND role = 'PAYROLL_ADVANCES'")
        c.pay(run, bank).expectError(422, "PRL_SYSTEM_ACCOUNT_MISSING").andExpect(jsonPath("$.params.role").value("PAYROLL_ADVANCES"))
        c.owner(
            "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${c.tenant}', 'PAYROLL_ADVANCES', '${c.chart.getValue(
                "112040102",
            )}')",
        )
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
}
