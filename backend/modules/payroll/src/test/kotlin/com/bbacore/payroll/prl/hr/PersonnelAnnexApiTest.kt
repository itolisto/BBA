package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.export.PayrollExportPart
import com.bbacore.payroll.prl.ControlFixtures
import com.bbacore.payroll.prl.FileChangeFixtures
import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.payroll.prl.operator.OperatorFixtures
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode
import java.sql.SQLException
import java.time.Instant
import java.util.UUID

/**
 * UC-PRL-126 (V338 HR-4 stage 1; BR-PRL-081): the personnel annex of an `ORDINARIA` run frozen at its submission, read back as stored,
 * compared by the review and the approval, with its append-only table. The fortnight is the second of November 2026 (16 to 30), the clock
 * is 1 December 2026, and every person is invented.
 */
class PersonnelAnnexApiTest : AbstractApiTest() {
    private val runs = "/api/v1/payroll/runs"
    private val periods = "/api/v1/payroll/periods"
    private val movements = "/api/v1/payroll/movements"
    private val filesPath = "/api/v1/payroll/employees"

    @Autowired
    private lateinit var tenantTx: TenantTransaction

    @Autowired
    private lateinit var builder: PersonnelAnnexBuilder

    @Autowired
    private lateinit var mapper: JsonMapper

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-12-01T18:00:00Z"))
    }

    private var cuis = 4_300_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L
    private var suspensions = 910_000

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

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
                "employee.read",
                "employee.create",
            )
        val validator = signedIn(tenant, PrlPermissions.VALIDATE, PrlPermissions.READ)
        val reviewer = signedIn(tenant, PrlPermissions.REVIEW, PrlPermissions.READ)
        val approver = signedIn(tenant, PrlPermissions.APPROVE, PrlPermissions.READ)
        val manager = signedIn(tenant, PrlPermissions.APPROVE, PrlPermissions.READ)
        val decider = signedIn(tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.READ)
        val reader = signedIn(tenant, PrlPermissions.READ)
        val verifier = signedIn(tenant, "employee.verify", "employee.read")
        val nobody = signedIn(tenant, "employee.read")
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        val costCentre: UUID = TestDimensions.costCenter(tenant, "11")
        val businessLine: UUID = TestDimensions.businessLine(tenant, "01")

        init {
            LedgerSeed.openYear(tenant, 2026)
            roles.forEach { (role, code) ->
                owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('$tenant', '$role', '${chart.getValue(code)}')")
            }
        }

        fun owner(vararg sql: String) =
            TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.executeUpdate(it) } } }

        fun refusedWith(sql: String): String {
            val failure = runCatching { owner(sql) }.exceptionOrNull() ?: error("not refused: $sql")
            return (failure as SQLException).message.orEmpty()
        }

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun count(sql: String): Long = query(sql).single().values.single() as Long

        fun one(sql: String): String? =
            query(sql)
                .single()
                .values
                .single()
                ?.toString()

        /** A labour file ([scheme] `SALARIO_FIJO` unless a guard) hired [hire], paid by cheque; answers the file's id. */
        fun file(
            code: String,
            hire: String = "2026-02-01",
            scheme: String = "SALARIO_FIJO",
            frequency: String = "QUINCENAL",
            method: String = "CHEQUE",
        ): String {
            val partner =
                hr
                    .post("/api/v1/employees", """{"name":"Colaborador demo $code","cui":"${cuis++}"}""", key())
                    .andExpect(status().isCreated)
                    .read<String>("$.id")
            return hr
                .post(
                    filesPath,
                    """{"employeeId":"$partner","employeeCode":"$code","scheme":"$scheme","frequency":"$frequency",""" +
                        (if (scheme == "TURNOS") "" else """"restWeekday":7,""") +
                        """"position":"Puesto demo","hireDate":"$hire","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                        """"branchId":"$branch","costCentreId":"$costCentre","businessLineId":"$businessLine",""" +
                        """"monthlySalary":400228,"paymentMethod":"$method"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")
        }

        fun open(
            kind: String,
            month: String,
        ): String = hr.post(periods, """{"kind":"$kind","month":"$month"}""", key()).andExpect(status().is2xxSuccessful).read("$.id")

        fun validate(period: String) {
            val version = hr.get("$periods/$period/attendance").read<Int>("$.period.version")
            validator.post("$periods/$period/validate", null, mapOf("If-Match" to "\"$version\"")).andExpect(status().isOk)
        }

        /** The second fortnight of November, validated. */
        fun fortnight(): String = open("Q2", "2026-11").also { validate(it) }

        fun hireBody(
            hire: String = "2026-11-20",
            bank: String? = null,
        ): String {
            val cui = cuis++
            val payment =
                if (bank == null) {
                    """"paymentMethod":"CHEQUE""""
                } else {
                    """"paymentMethod":"TRANSFERENCIA","bankName":"Banco demo","bankAccountType":"MONETARIA","bankAccountNumber":"$bank""""
                }
            return """{"givenNames":"Empleado Demo","surnames":"Alta $cui","cui":"$cui","position":"Auxiliar","scheme":"SALARIO_FIJO",""" +
                """"hireDate":"$hire","workCentre":"CE1","activity":"NO_AGRICOLA","branchId":"$branch",""" +
                """"businessLineId":"$businessLine","costCentreId":"$costCentre","monthlySalary":400228,""" +
                """$payment,"employerIgssNumber":"999"}"""
        }

        fun alta(
            hire: String = "2026-11-20",
            bank: String? = null,
        ): String = hr.post("$movements/hires", hireBody(hire, bank), key()).andExpect(status().isCreated).read("$.id")

        fun baja(
            file: String,
            date: String = "2026-11-25",
        ): String =
            hr
                .post(
                    "$movements/terminations",
                    """{"employeeId":"$file","terminationDate":"$date","reference":"Carta de renuncia 114"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")

        /** A registered suspension of [file] written as the owner (its proof is a column set, not a file here). */
        fun suspend(
            file: String,
            period: String,
            from: String = "2026-11-18",
            to: String = "2026-11-19",
            adjustment: Long = 0,
        ): String {
            val id = UUID.randomUUID().toString()
            owner(
                "INSERT INTO payroll_personnel_movement (id, tenant_id, number, kind, status, period_id, frequency, payroll_employee_id, " +
                    "effective_from, effective_to, reference, salary_adjustment, proof_key, proof_name, proof_mime, proof_size, " +
                    "recorded_by, created_by) VALUES ('$id', '$tenant', 'MOV-2026-${suspensions++}', 'SUSPENSION', 'REGISTRADA', " +
                    "'$period', 'QUINCENAL', '$file', '$from', '$to', 'Constancia IGSS demo', $adjustment, 'k/$id', 'c.pdf', " +
                    "'application/pdf', 10, '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
            )
            return id
        }

        /** A pay change of [kind] proposed by [by] for [file] from [from] and approved by [decider]; answers its id. */
        fun change(
            file: String,
            kind: String = "COMISION",
            from: String = "2026-11-16",
            extra: String = ""","amount":30000""",
            by: TestClient = hr,
            deciding: TestClient = decider,
            body: String? = null,
        ): String {
            val id =
                by
                    .post(
                        "$filesPath/$file/pay-changes",
                        """{"kind":"$kind","effectiveFrom":"$from","support":"Acta 2026-001"$extra}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            deciding.post("/api/v1/payroll/pay-changes/$id/approve", body, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
            return id
        }

        fun prepare(
            period: String,
            frequency: String = "QUINCENAL",
        ): String {
            ControlFixtures.confirm(hr, period, frequency)
            return hr
                .post(runs, """{"periodId":"$period","kind":"ORDINARIA","frequency":"$frequency"}""", key())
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
            if (action == "recompute") {
                val (period, frequency) =
                    query("SELECT period_id::text AS p, frequency AS f FROM payroll_run WHERE id = ?::uuid", run).single().let {
                        it["p"].toString() to it["f"].toString()
                    }
                ControlFixtures.confirm(hr, period, frequency)
            }
            return client.post("$runs/$run/$action", body ?: OperatorFixtures.forAction(action, client, run), version(run))
        }

        /** A run of the fortnight prepared and sent by human resources. */
        fun submitted(period: String): String {
            val run = prepare(period)
            act(run, "submit", hr).andExpect(status().isOk)
            return run
        }

        /** Every employee's bank details verified by someone other than whoever set them (the submission takes them, BR-SUP-023). */
        fun verifyBanks() {
            query("SELECT id::text AS id FROM employee WHERE NOT bank_verified AND bank_name IS NOT NULL ORDER BY id")
                .forEach {
                    val version = verifier.get("/api/v1/employees/${it["id"]}").read<Int>("$.version")
                    verifier
                        .post("/api/v1/employees/${it["id"]}/verify-bank", null, mapOf("If-Match" to "\"$version\""))
                        .andExpect(status().isOk)
                }
        }

        fun runStatus(run: String): String = one("SELECT status FROM payroll_run WHERE id = '$run'")!!

        fun annexRows(run: String): Long = count("SELECT count(*) FROM payroll_run_annex WHERE run_id = '$run'")

        fun annex(
            run: String,
            by: TestClient = reader,
        ): ResultActions = by.get("$runs/$run/personnel-annex")

        fun frozen(run: String): Pair<String, String> =
            query(
                "SELECT annex::text AS a, fingerprint AS f FROM payroll_run_annex WHERE run_id = ?::uuid ORDER BY submission DESC LIMIT 1",
                run,
            ).single()
                .let { it["a"].toString() to it["f"].toString() }

        /** The file's labour record changed behind the run's back, as the owner (version goes up by one). */
        fun editFile(
            file: String,
            set: String,
        ) = owner("UPDATE payroll_employee SET $set, version = version + 1 WHERE id = '$file'")

        fun disabled(
            table: String,
            trigger: String,
            vararg sql: String,
        ) {
            owner("ALTER TABLE $table DISABLE TRIGGER $trigger")
            try {
                owner(*sql)
            } finally {
                owner("ALTER TABLE $table ENABLE TRIGGER $trigger")
            }
        }
    }

    private fun records(
        body: String,
        code: String,
    ): List<Map<String, Any?>> = JsonPath.read(body, "$.annex.records[?(@.code=='$code')]")

    private fun refusal(
        result: ResultActions,
        reason: String,
    ): ResultActions = result.expectError(409, "PRL_ANNEX_CHANGED").andExpect(jsonPath("$.params.reason").value(reason))

    @Test
    fun `TC-PRL-126-01 the annex is frozen at the submission and read back`() {
        val c = Company()
        val a1 = c.file("A-1")
        val a2 = c.file("A-2")
        val a3 = c.file("A-3")
        val period = c.fortnight()
        val alta = c.alta()
        val baja = c.baja(a2)
        val suspension = c.suspend(a3, period)
        val change = c.change(a1)
        val run = c.submitted(period)
        val read = c.annex(run).andExpect(status().isOk)
        assertEquals(1, c.annexRows(run))
        val row =
            c
                .query(
                    "SELECT submission, folio, created_by::text AS by, fingerprint FROM payroll_run_annex WHERE run_id = ?::uuid",
                    run,
                ).single()
        assertEquals(1, row["submission"])
        assertTrue((row["folio"] as String).endsWith("-R1"))
        assertEquals(c.one("SELECT submitted_by FROM payroll_run WHERE id = '$run'"), row["by"])
        assertTrue((row["fingerprint"] as String).matches(Regex("[0-9a-f]{64}")))
        assertEquals(row["fingerprint"], read.read<String>("$.fingerprint"))
        assertEquals("EN_REVISION", read.read<String>("$.runStatus"))
        assertEquals(
            "1",
            read
                .andReturn()
                .response
                .getHeader("ETag")
                ?.trim('"'),
        )
        val moves = read.read<List<Map<String, Any?>>>("$.annex.records[?(@.origin=='MOVEMENT')]")
        assertEquals(setOf("ALTA", "BAJA", "SUSPENSION"), moves.map { it["kind"] }.toSet())
        assertEquals(3, moves.size)
        moves.forEach {
            assertTrue((it["number"] as String).matches(Regex("MOV-2026-\\d{6,7}")))
            assertNotEquals(null, it["recordedBy"])
            assertEquals(1, it["revision"])
        }
        assertEquals(listOf(baja), moves.filter { it["kind"] == "BAJA" }.map { it["movementId"] })
        assertEquals(listOf(suspension), moves.filter { it["kind"] == "SUSPENSION" }.map { it["movementId"] })
        assertEquals(listOf(alta), moves.filter { it["kind"] == "ALTA" }.map { it["movementId"] })
        val changes = read.read<List<Map<String, Any?>>>("$.annex.payChanges")
        assertEquals(1, changes.size)
        assertEquals(change, changes.single()["id"])
        assertEquals("COMISION", changes.single()["kind"])
        assertEquals(30_000, changes.single()["after"])
        assertEquals(
            c.one("SELECT previous_amount FROM payroll_pay_change WHERE id = '$change'")?.toInt(),
            changes.single()["before"],
        )
        assertEquals(c.one("SELECT resolved_by FROM payroll_pay_change WHERE id = '$change'"), changes.single()["approvedBy"])
        val declarations = read.read<List<Map<String, Any?>>>("$.annex.declarations")
        assertEquals(listOf("ALTA", "BAJA", "SUSPENSION"), declarations.map { it["kind"] })
        declarations.forEach {
            assertEquals(true, it["answer"])
            assertNotEquals(null, it["by"])
            assertNotEquals(null, it["at"])
        }
        assertEquals(1, c.count("SELECT count(*) FROM audit_event WHERE action = 'payroll_run.annex_freeze'"))
        assertEquals("EN_REVISION", read.read<String>("$.runStatus"))
        assertEquals(c.one("SELECT prepared_by FROM payroll_run WHERE id = '$run'"), read.read<String>("$.signers.preparedBy"))
        assertNull(read.read<String?>("$.signers.reviewedBy"))
    }

    @Test
    fun `TC-PRL-126-02 the read is the stored row, never a rebuild`() {
        val c = Company()
        val a2 = c.file("A-2")
        val period = c.fortnight()
        c.baja(a2)
        val run = c.submitted(period)
        val before = c.annex(run).andExpect(status().isOk).body()
        c.editFile(a2, "position = 'Otro puesto'")
        val after = c.annex(run).andExpect(status().isOk).body()
        assertEquals(JsonPath.read<String>(before, "$.fingerprint"), JsonPath.read<String>(after, "$.fingerprint"))
        assertEquals("Puesto demo", records(after, "A-2").single()["position"])
        assertFalse(after.contains("Otro puesto"))
    }

    @Test
    fun `TC-PRL-126-03 the fingerprint is a pure function of the stored annex, with no status and no time`() {
        val c = Company()
        val a2 = c.file("A-2")
        val period = c.fortnight()
        c.alta()
        c.baja(a2)
        val run = c.submitted(period)
        val (text, fingerprint) = c.frozen(run)
        val tree = mapper.readTree(text)
        assertEquals(fingerprint, PersonnelAnnexLines.fingerprint(tree))
        // The line format is pinned by hand too, apart from the production helper: the header and the three declarations, and the digest.
        val lines = PersonnelAnnexLines.of(tree)
        val declared =
            tree["declarations"].map {
                "D|${it["kind"].asString()}|${if (it["answer"].asBoolean()) "Y" else "N"}|${it["by"].asString()}"
            }
        assertEquals(listOf("ANNEX1|${tree["periodId"].asString()}|QUINCENAL|ORDINARIA") + declared, lines.take(4))
        assertTrue(lines.drop(4).all { it.startsWith("R|") || it.startsWith("C|") })
        assertEquals(
            java.security.MessageDigest
                .getInstance("SHA-256")
                .digest(lines.joinToString("\n").toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) },
            fingerprint,
        )
        // Reviewed and approved: the movements are AUTORIZADA now, and the annex rebuilt is still the frozen one.
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
        assertEquals("AUTORIZADA", c.one("SELECT status FROM payroll_personnel_movement WHERE kind = 'BAJA'"))
        val rebuilt = tenantTx.execute(c.tenant) { builder.build(UUID.fromString(run)) }
        assertEquals(fingerprint, rebuilt.fingerprint)

        // A declaration's time is not in it; the position, a date, the salary, a recorder, a revision are.
        fun edited(change: (ObjectNode) -> Unit): String {
            val copy = tree.deepCopy() as ObjectNode
            change(copy)
            return PersonnelAnnexLines.fingerprint(copy)
        }
        assertEquals(fingerprint, edited { (it["declarations"][0] as ObjectNode).put("at", "2027-01-01T00:00:00Z") })
        assertNotEquals(fingerprint, edited { (it["records"][0] as ObjectNode).put("position", "Otro") })
        assertNotEquals(fingerprint, edited { (it["records"][0] as ObjectNode).put("from", "2026-11-30") })
        assertNotEquals(fingerprint, edited { (it["records"][0] as ObjectNode).put("salary", 1L) })
        assertNotEquals(fingerprint, edited { (it["records"][0] as ObjectNode).put("recordedBy", UUID.randomUUID().toString()) })
        assertNotEquals(fingerprint, edited { (it["records"][0] as ObjectNode).put("revision", 9) })
        assertEquals(1, c.annexRows(run))
    }

    @Test
    fun `TC-PRL-126-04 a file En expediente is a record`() {
        val c = Company()
        val joiner = c.file("F-ALTA", hire = "2026-11-18")
        val leaver = c.file("F-BAJA")
        c.file("F-OLD")
        val period = c.fortnight()
        val retired = c.alta(hire = "2026-11-21")
        val registeredFile = c.one("SELECT payroll_employee_id FROM payroll_personnel_movement WHERE id = '$retired'")!!
        val kept = c.alta(hire = "2026-11-22")
        c.hr
            .post("$movements/$retired/withdraw", """{"reason":"Registrada por error: no se presentó"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        assertEquals("ALTA_RETIRADA", c.one("SELECT status FROM payroll_employee WHERE id = '$registeredFile'"))
        c.disabled(
            "payroll_employee",
            "payroll_employee_guard_tg",
            "UPDATE payroll_employee SET status = 'BAJA', termination_date = DATE '2026-11-22', termination_reason = 'Renuncia demo', " +
                "version = version + 1 WHERE id = '$leaver'",
        )
        val run = c.submitted(period)
        val body = c.annex(run).andExpect(status().isOk).body()
        val files = JsonPath.read<List<Map<String, Any?>>>(body, "$.annex.records[?(@.origin=='FILE')]")
        assertEquals(setOf("F-ALTA" to "ALTA", "F-BAJA" to "BAJA"), files.map { it["code"] as String to it["kind"] as String }.toSet())
        assertEquals(2, files.size)
        files.forEach {
            assertNull(it["number"])
            assertNull(it["recordedBy"])
            assertNull(it["revision"])
            assertNull(it["movementId"])
        }
        assertEquals("2026-11-18", files.single { it["code"] == "F-ALTA" }["from"])
        assertEquals("2026-11-22", files.single { it["code"] == "F-BAJA" }["from"])
        assertEquals(joiner, files.single { it["code"] == "F-ALTA" }["employeeId"])
        // The registered Alta appears once, as a movement, never also as a file; the retired Alta's file and the old hire are out.
        val registered = JsonPath.read<List<Map<String, Any?>>>(body, "$.annex.records[?(@.movementId=='$kept')]")
        assertEquals(1, registered.size)
        assertEquals("MOVEMENT", registered.single()["origin"])
        assertEquals(1, JsonPath.read<List<Any>>(body, "$.annex.records[?(@.kind=='ALTA' && @.origin=='MOVEMENT')]").size)
        assertEquals(0, JsonPath.read<List<Any>>(body, "$.annex.records[?(@.code=='F-OLD')]").size)
        assertEquals(0, JsonPath.read<List<Any>>(body, "$.annex.records[?(@.employeeId=='$registeredFile')]").size)
    }

    @Test
    fun `TC-PRL-126-05 a suspension in force on the cut-off is paid to the day before it, one with no day left is out of the pay`() {
        val c = Company()
        val fixed = c.file("A-1")
        val guard = c.file("G-1", scheme = "TURNOS")
        val early = c.file("A-2")
        val period = c.fortnight()
        // V338:Q7-SUSP (HR-2d): a suspension in force at the cut-off pays the days before it, for a fixed salary and for a guard.
        c.suspend(fixed, period, from = "2026-11-25", to = "2026-12-05", adjustment = 150_000)
        c.suspend(guard, period, from = "2026-11-25", to = "2026-12-05", adjustment = 0)
        // One that began before the period leaves no day to pay: the file stays out as SUSPENSION_VIGENTE.
        c.suspend(early, period, from = "2026-11-10", to = "2026-12-05", adjustment = 0)
        val run = c.submitted(period)
        val body = c.annex(run).andExpect(status().isOk).body()
        val fixedRecord = records(body, "A-1").single()
        assertEquals(false, fixedRecord["outOfPay"])
        assertNull(fixedRecord["outReason"])
        assertEquals(150_000, fixedRecord["adjustment"])
        val guardRecord = records(body, "G-1").single()
        assertEquals(false, guardRecord["outOfPay"])
        assertNull(guardRecord["outReason"])
        val earlyRecord = records(body, "A-2").single()
        assertEquals(true, earlyRecord["outOfPay"])
        assertEquals("SUSPENSION_VIGENTE", earlyRecord["outReason"])
    }

    @Test
    fun `TC-PRL-126-06 a pay change is in the annex only when approved, dated in the period and not a loan`() {
        val c = Company()
        val commission = c.file("A-1")
        val rejected = c.file("A-2")
        val loan = c.file("A-3")
        val later = c.file("A-4")
        val period = c.fortnight()
        val kept = c.change(commission)
        val denied =
            c.hr
                .post(
                    "$filesPath/$rejected/pay-changes",
                    """{"kind":"BONO_EXTRA","effectiveFrom":"2026-11-16","support":"Acta 2026-002","amount":10000}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        c.decider
            .post("/api/v1/payroll/pay-changes/$denied/reject", """{"reason":"Falta el soporte firmado"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        c.change(loan, kind = "PRESTAMO", extra = ""","principal":120000,"amount":10000""")
        c.change(later, kind = "SUELDO", from = "2026-12-01", extra = ""","amount":450000""", body = """{"salary":450000}""")
        // A change still pending would stop the submission (UC-PRL-021 E5): the run is sent with every change decided.
        val run = c.submitted(period)
        val changes = c.annex(run).andExpect(status().isOk).read<List<Map<String, Any?>>>("$.annex.payChanges")
        assertEquals(listOf(kept), changes.map { it["id"] })
        assertEquals("COMISION", changes.single()["kind"])
    }

    @Test
    fun `TC-PRL-126-07 each submission freezes its own annex`() {
        val c = Company()
        val a2 = c.file("A-2")
        val a3 = c.file("A-3")
        val period = c.fortnight()
        c.baja(a2)
        val run = c.submitted(period)
        val (_, first) = c.frozen(run)
        c.act(run, "reject", c.reviewer, """{"reason":"Falta una baja"}""").andExpect(status().isOk)
        c.baja(a3, "2026-11-26")
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        val rows = c.query("SELECT submission, folio, fingerprint FROM payroll_run_annex WHERE run_id = ?::uuid ORDER BY submission", run)
        assertEquals(listOf(1, 2), rows.map { it["submission"] })
        assertTrue((rows[0]["folio"] as String).endsWith("-R1") && (rows[1]["folio"] as String).endsWith("-R2"))
        assertEquals(first, rows[0]["fingerprint"])
        assertNotEquals(first, rows[1]["fingerprint"])
        val read = c.annex(run).andExpect(status().isOk)
        assertEquals(2, read.read<Int>("$.submission"))
        assertEquals(2, read.read<List<Any>>("$.annex.records[?(@.kind=='BAJA')]").size)
    }

    @Test
    fun `TC-PRL-126-08 a benefit run gets no annex and is never checked`() {
        val c = Company()
        c.file("A-1", frequency = "MENSUAL")
        val period = c.open("MES", "2026-11")
        c.validate(period)
        val run =
            c.hr
                .post(runs, """{"periodId":"$period","kind":"AGUINALDO","frequency":"MENSUAL"}""", key())
                .andExpect(status().isCreated)
                .read<String>("$.id")
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        assertEquals(0, c.annexRows(run))
        c.annex(run).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PRL-126-09 a draft, another company's run and no permission`() {
        val c = Company()
        c.file("A-1")
        val period = c.fortnight()
        val draft = c.prepare(period)
        c.annex(draft).expectError(404, "RESOURCE_NOT_FOUND")
        val other = Company()
        other.file("B-1")
        val otherRun = other.submitted(other.fortnight())
        c.annex(otherRun).expectError(404, "RESOURCE_NOT_FOUND")
        c.annex(draft, c.nobody).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("payroll.read"))
    }

    @Test
    fun `TC-PRL-126-10 the review is refused when the annex changed, and a return and a resubmission clear it`() {
        val c = Company()
        val a2 = c.file("A-2")
        val period = c.fortnight()
        c.baja(a2)
        val run = c.submitted(period)
        FileChangeFixtures.change(
            c.hr,
            c.decider,
            a2,
            "givenNames" to FileChangeFixtures.text("Nombre Nuevo"),
            "surnames" to FileChangeFixtures.text("Apellido Nuevo"),
        )
        refusal(c.act(run, "review", c.reviewer), "CHANGED").andExpect(jsonPath("$.params.employees[0]").value("A-2"))
        assertEquals("EN_REVISION", c.runStatus(run))
        assertEquals(1, c.annexRows(run))
        c.act(run, "reject", c.reviewer, """{"reason":"Cambió la identidad"}""").andExpect(status().isOk)
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        assertEquals(2, c.annexRows(run))
        val read = c.annex(run).andExpect(status().isOk)
        assertEquals("Nombre Nuevo", records(read.body(), "A-2").single()["givenNames"])
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-126-11 the approval is refused the same way, before anything is authorised`() {
        val c = Company()
        val a1 = c.file("A-1")
        val period = c.fortnight()
        val alta = c.alta()
        val run = c.submitted(period)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        // A kind the roster's fingerprint does not carry: an approved commission dated in the period, written by the owner after the review
        // (the API shuts changes of a period whose run has left its draft).
        val change = UUID.randomUUID()
        val round = UUID.randomUUID()
        c.owner(
            "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, step_count) " +
                "VALUES ('$round', '${c.tenant}', 'PAYROLL_CHANGE', '$change', 1, now(), 1)",
            "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                "VALUES ('${c.tenant}', '$round', 'SUBMIT', '${UUID.randomUUID()}', now())",
        )
        c.disabled(
            "payroll_pay_change",
            "payroll_pay_change_guard_tg",
            "INSERT INTO payroll_pay_change (id, tenant_id, payroll_employee_id, kind, amount, effective_from, support, status, " +
                "round_id, " +
                "proposed_by, resolved_by, resolved_at, created_by) VALUES ('$change', '${c.tenant}', '$a1', " +
                "'COMISION', 25000, DATE '2026-11-16', 'Acta tardia 7', 'APROBADO', '$round', " +
                "'${UUID.randomUUID()}', '${UUID.randomUUID()}', now(), '${UUID.randomUUID()}')",
        )
        refusal(c.act(run, "approve", c.approver), "CHANGED").andExpect(jsonPath("$.params.employees[0]").value("A-1"))
        assertEquals("VALIDADA", c.runStatus(run))
        assertEquals("REGISTRADA", c.one("SELECT status FROM payroll_personnel_movement WHERE id = '$alta'"))
        assertEquals(0, c.count("SELECT count(*) FROM payroll_lot WHERE run_id = '$run'"))
    }

    @Test
    fun `TC-PRL-126-12 a run past its draft with no annex is refused, and a return and a resubmission clear it`() {
        val c = Company()
        c.file("A-1")
        val period = c.fortnight()
        val run = c.submitted(period)
        val erase = {
            c.disabled(
                "payroll_run_annex",
                "payroll_run_annex_no_delete_tg",
                "DELETE FROM payroll_run_annex WHERE run_id = '$run'",
            )
        }
        erase()
        refusal(c.act(run, "review", c.reviewer), "NO_ANNEX").andExpect(jsonPath("$.params.employees").isEmpty)
        assertEquals("EN_REVISION", c.runStatus(run))
        // The return never reads the annex; the resubmission freezes submission 1 of the run again.
        c.act(run, "reject", c.reviewer, """{"reason":"Sin anexo"}""").andExpect(status().isOk)
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        assertEquals(listOf(1), c.query("SELECT submission FROM payroll_run_annex WHERE run_id = ?::uuid", run).map { it["submission"] })
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        erase()
        refusal(c.act(run, "approve", c.approver), "NO_ANNEX")
        assertEquals("VALIDADA", c.runStatus(run))
        c.act(run, "reject", c.manager, """{"reason":"Sin anexo"}""").andExpect(status().isOk)
        c.act(run, "recompute", c.hr).andExpect(status().isOk)
        c.act(run, "submit", c.hr).andExpect(status().isOk)
        c.act(run, "review", c.reviewer).andExpect(status().isOk)
        c.act(run, "approve", c.approver).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-126-14 the decider of a pay change is no maker, and the reviewer who decided it is not barred by the annex`() {
        val c = Company()
        val a1 = c.file("A-1")
        val proposer = signedIn(c.tenant, PrlPermissions.EMPLOYEE, PrlPermissions.REVIEW, PrlPermissions.READ)
        val decider = signedIn(c.tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.REVIEW, PrlPermissions.READ)
        val period = c.fortnight()
        val change = c.change(a1, by = proposer, deciding = decider)
        val run = c.submitted(period)
        val proposed = c.one("SELECT proposed_by FROM payroll_pay_change WHERE id = '$change'")
        val decidedBy = c.one("SELECT resolved_by FROM payroll_pay_change WHERE id = '$change'")
        val makers = c.query("SELECT user_id::text AS u, source FROM payroll_run_maker WHERE run_id = ?::uuid", run)
        assertTrue(makers.any { it["u"] == proposed && it["source"] == "PAY_CHANGE" })
        assertTrue(makers.none { it["u"] == decidedBy })
        val read = c.annex(run).andExpect(status().isOk)
        assertEquals(proposed, read.read<List<String>>("$.annex.payChanges[*].proposedBy").single())
        assertEquals(decidedBy, read.read<List<String>>("$.annex.payChanges[*].approvedBy").single())
        c.act(run, "review", proposer).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        c.act(run, "review", decider).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-126-15 names, positions and salaries are tenant data and no bank account is in the annex`() {
        val c = Company()
        val account = "9${cuis++}"
        val period = c.fortnight()
        c.alta(bank = account)
        c.verifyBanks()
        val run = c.submitted(period)
        val body = c.annex(run).andExpect(status().isOk).body()
        val lower = body.lowercase()
        listOf(account, "bank", "cui", "igss", "proof").forEach { assertFalse(lower.contains(it), "the annex holds no $it: $body") }
        val other = Company()
        other.annex(run, other.reader).expectError(404, "RESOURCE_NOT_FOUND")
        assertTrue("payroll_run_annex" in PayrollExportPart().tables)
    }

    @Test
    fun `TC-PRL-126-16 the database proves the table`() {
        val c = Company()
        c.file("A-1")
        val run = c.submitted(c.fortnight())
        val sql = "payroll_run_annex"
        assertTrue(c.refusedWith("UPDATE $sql SET folio = folio WHERE run_id = '$run'").contains("kept as it was frozen"))
        assertTrue(c.refusedWith("DELETE FROM $sql WHERE run_id = '$run'").isNotEmpty())
        assertTrue(c.refusedWith("TRUNCATE $sql").isNotEmpty())
        val number = c.one("SELECT number FROM payroll_run WHERE id = '$run'")
        val insert = { target: String, submission: Int, fingerprint: String ->
            "INSERT INTO $sql (id, tenant_id, run_id, submission, folio, annex, fingerprint, created_by) SELECT '${UUID.randomUUID()}', " +
                "tenant_id, id, $submission, number || '-R$submission', '{}'::jsonb, '$fingerprint', prepared_by " +
                "FROM payroll_run WHERE id = '$target'"
        }
        val hex = "a".repeat(64)
        assertTrue(c.refusedWith(insert(run, 3, hex)).contains("one more than"))
        assertTrue(c.refusedWith(insert(run, 2, "a".repeat(63))).contains("payroll_run_annex_fingerprint_ck"))
        assertTrue(
            c
                .refusedWith(
                    "INSERT INTO $sql (id, tenant_id, run_id, submission, folio, annex, fingerprint, created_by) " +
                        "SELECT '${UUID.randomUUID()}', tenant_id, id, 2, '$number-R9', '{}'::jsonb, '$hex', prepared_by " +
                        "FROM payroll_run WHERE id = '$run'",
                ).contains("folio"),
        )
        // A complementary run has none.
        c.disabled(
            "payroll_run",
            "USER",
            "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, frequency, status, prepared_by, validated_by, " +
                "validated_at, gross, deductions, net, employer_cost, provisions, employee_count, line_count, created_by) " +
                "SELECT '${UUID.randomUUID()}', tenant_id, 'NOM-2026-900001', period_id, period_end, 'COMPLEMENTARIA', frequency, " +
                "'BORRADOR', " +
                "prepared_by, validated_by, validated_at, 0, 0, 0, 0, 0, 0, 0, prepared_by FROM payroll_run WHERE id = '$run'",
        )
        val complementary = c.one("SELECT id FROM payroll_run WHERE number = 'NOM-2026-900001'")!!
        assertTrue(c.refusedWith(insert(complementary, 1, hex)).contains("only an ordinary run or an advance"))
        assertEquals(1, c.annexRows(run))
    }
}
