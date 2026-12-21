package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.PayFrequency
import com.bbacore.payroll.prl.PrlErrorCode
import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.hamcrest.Matchers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PRL-109, 110, 111 (V338 HR-2 stage 1): a fortnight's "Control de personal" seen, declared kind by kind and confirmed (BR-PRL-075,
 * BR-PRL-076), and the seam `PersonnelControl` (the roster, the gate and the makers). The clock is pinned in July 2026; the fortnights
 * are `Q1` (1 to 15 July), `Q2` (16 to 31 July) and the month. Every person is invented.
 */
class PersonnelControlApiTest : AbstractApiTest() {
    private val periods = "/api/v1/payroll/periods"
    private val movements = "/api/v1/payroll/movements"
    private val files = "/api/v1/payroll/employees"

    @Autowired
    private lateinit var tenantTx: TenantTransaction

    @Autowired
    private lateinit var control: PersonnelControl

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-07-01T18:00:00Z"))
    }

    private var cuis = 3_500_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L
    private var suspensions = 900_000

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun json(fields: Map<String, Any?>): String =
        fields.entries.joinToString(",", "{", "}") { (name, value) ->
            "\"$name\":" + if (value is String) "\"" + value.replace("\"", "\\\"") + "\"" else value.toString()
        }

    private val kinds = listOf("ALTA", "BAJA", "SUSPENSION")

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val hr = signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE, "employee.read", "employee.create", "employee.update")
        val second = signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE, "employee.read", "employee.create", "employee.update")
        val reader = signedIn(tenant, PrlPermissions.READ)
        val nobody = signedIn(tenant, "employee.read")
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        val costCentre: UUID = TestDimensions.costCenter(tenant, "11")
        val businessLine: UUID = TestDimensions.businessLine(tenant, "01")
        private val made = mutableMapOf<String, UUID>()
        private var runNumber = 0

        init {
            signedIn(tenant, PrlPermissions.SETTINGS)
                .put(
                    "/api/v1/payroll/settings",
                    """{"hourDivisor":240,"defaultFrequency":"QUINCENAL","employerIgssNumber":"999"}""",
                    "\"0\"",
                ).andExpect(status().isOk)
        }

        fun owner(vararg sql: String) =
            TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.executeUpdate(it) } } }

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun count(sql: String): Long = query(sql).single().values.single() as Long

        fun period(kind: String): UUID =
            made.getOrPut(kind) {
                val from = if (kind == "Q2") "2026-07-16" else "2026-07-01"
                val to = if (kind == "Q1") "2026-07-15" else "2026-07-31"
                UUID.randomUUID().also { id ->
                    owner(
                        "INSERT INTO payroll_period (id, tenant_id, kind, period_month, start_date, end_date, novelty_status) " +
                            "VALUES ('$id', '$tenant', '$kind', '2026-07-01', '$from', '$to', 'ABIERTO')",
                    )
                }
            }

        /** A run of [period] and [frequency] in [status], written as the owner. */
        fun run(
            period: UUID,
            frequency: String,
            status: String,
        ): UUID {
            val preparer = UUID.randomUUID()
            val round = UUID.randomUUID()
            val run = UUID.randomUUID()
            val end = query("SELECT end_date FROM payroll_period WHERE id = ?", period).single()["end_date"]
            owner(
                "UPDATE payroll_period SET novelty_status = 'VALIDADO', validated_by = '${UUID.randomUUID()}', " +
                    "validated_at = TIMESTAMPTZ '2026-12-01T00:00:00Z', version = version + 1 WHERE id =" +
                    " '$period' AND novelty_status = 'ABIERTO'",
                "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, frequency, status, prepared_by, " +
                    "validated_by, validated_at, gross, deductions, net, employer_cost, provisions, employee_count, line_count, " +
                    "created_by) SELECT '$run', '$tenant', 'NOM-2026-${"%06d".format(++runNumber)}', '$period', '$end', 'ORDINARIA', " +
                    "'$frequency', 'BORRADOR', '$preparer', validated_by, validated_at, 0, 0, 0, 0, 0, 0, 0, '$preparer' " +
                    "FROM payroll_period WHERE id = '$period'",
            )
            if (status != "BORRADOR") {
                owner(
                    "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, step_count) " +
                        "VALUES ('$round', '$tenant', 'PAYROLL', '$run', 1, now(), 2)",
                    "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                        "VALUES ('$tenant', '$round', 'SUBMIT', '$preparer', now())",
                    "ALTER TABLE payroll_run DISABLE TRIGGER payroll_run_check_tg",
                    "UPDATE payroll_run SET status = '$status', submitted_by = '$preparer', round_id = '$round', version = version + 1 " +
                        "WHERE id = '$run'",
                    "ALTER TABLE payroll_run ENABLE TRIGGER payroll_run_check_tg",
                )
            }
            return run
        }

        /** A suspension an earlier approval authorised, by [run]: a file holds one registered movement, so it is registered, then authorised. */
        fun authorise(
            movement: UUID,
            run: UUID,
        ) {
            val guard = "ALTER TABLE payroll_personnel_movement %s TRIGGER payroll_personnel_movement_guard_tg"
            owner(guard.format("DISABLE"))
            try {
                owner(
                    "UPDATE payroll_personnel_movement SET status = 'AUTORIZADA', run_id = '$run', " +
                        "authorised_by = '${UUID.randomUUID()}', " +
                        "authorised_at = now(), version = version + 1 WHERE id = '$movement'",
                )
            } finally {
                owner(guard.format("ENABLE"))
            }
        }

        /** A partner with a labour file hired on [hire] (the initial load, UC-PRL-003); answers the file's id. */
        fun file(
            code: String,
            hire: String = "2026-02-01",
            scheme: String = "SALARIO_FIJO",
            frequency: String = "QUINCENAL",
        ): String {
            val partner =
                hr
                    .post("/api/v1/employees", """{"name":"Colaborador demo $code","cui":"${cuis++}"}""", key())
                    .andExpect(status().isCreated)
                    .read<String>("$.id")
            return hr
                .post(
                    files,
                    """{"employeeId":"$partner","employeeCode":"$code","scheme":"$scheme","frequency":"$frequency",""" +
                        (if (scheme == "TURNOS") "" else """"restWeekday":7,""") +
                        """"position":"Puesto demo","hireDate":"$hire","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                        """"branchId":"$branch","monthlySalary":400228}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")
        }

        fun hireBody(
            hireDate: String,
            extra: Map<String, Any?> = emptyMap(),
        ): String {
            val cui = (cuis++).toString()
            return json(
                linkedMapOf<String, Any?>(
                    "givenNames" to "Empleado Demo",
                    "surnames" to "Uno ${cui.takeLast(4)}",
                    "cui" to cui,
                    "position" to "Auxiliar administrativo",
                    "scheme" to "SALARIO_FIJO",
                    "hireDate" to hireDate,
                    "workCentre" to "CE1",
                    "activity" to "NO_AGRICOLA",
                    "branchId" to branch.toString(),
                    "businessLineId" to businessLine.toString(),
                    "costCentreId" to costCentre.toString(),
                    "monthlySalary" to 400_228,
                    "paymentMethod" to "CHEQUE",
                ) + extra,
            )
        }

        /** A registered Alta hired on [hireDate]; answers the movement's id. */
        fun alta(hireDate: String = "2026-07-05"): String =
            hr.post("$movements/hires", hireBody(hireDate), key()).andExpect(status().isCreated).read("$.id")

        fun altaDraft(extra: Map<String, Any?> = emptyMap()): String =
            hr
                .post("$movements/hires", json(linkedMapOf<String, Any?>("draft" to true, "givenNames" to "Borrador") + extra), key())
                .andExpect(status().isCreated)
                .read("$.id")

        fun baja(
            file: String,
            date: String = "2026-07-10",
            draft: Boolean = false,
        ): ResultActions =
            hr.post(
                "$movements/terminations",
                json(
                    if (draft) {
                        linkedMapOf<String, Any?>("draft" to true, "employeeId" to file)
                    } else {
                        linkedMapOf("employeeId" to file, "terminationDate" to date, "reference" to "Carta de renuncia 114")
                    },
                ),
                key(),
            )

        fun movementVersion(id: String): Int = hr.get("$movements/$id").read("$.version")

        fun withdraw(id: String) =
            hr
                .post(
                    "$movements/$id/withdraw",
                    """{"reason":"Registrada por error: no se presentó"}""",
                    mapOf(
                        "If-Match" to "\"${movementVersion(id)}\"",
                    ),
                ).andExpect(status().isOk)

        /** A registered suspension written as the owner (the proof's upload is UC-PRL-102's own test): `REGISTRADA` over the file. */
        fun suspension(
            file: String,
            period: UUID,
            from: String,
            to: String,
            frequency: String = "QUINCENAL",
        ): UUID {
            val id = UUID.randomUUID()
            owner(
                "INSERT INTO payroll_personnel_movement (id, tenant_id, number, kind, status, period_id, frequency, payroll_employee_id, " +
                    "effective_from, effective_to, reference, salary_adjustment, proof_key, proof_name, proof_mime, proof_size, " +
                    "revision, " +
                    "recorded_by, created_by) VALUES ('$id', '$tenant', 'MOV-2026-${suspensions++}', " +
                    "'SUSPENSION', 'REGISTRADA', '$period', " +
                    "'$frequency', '$file', '$from', '$to', 'Constancia IGSS demo', 0, 'k/demo', 'demo.pdf', 'application/pdf', 10, 1, " +
                    "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
            )
            return id
        }

        fun pendingChange(file: String) =
            hr
                .post(
                    "$files/$file/file-changes",
                    """{"scope":"IDENTIDAD","before":{"phone":null},"after":{"phone":"5555-0001"},"support":"Acta 2026-001"}""",
                    key(),
                ).andExpect(status().isCreated)

        fun control(
            period: UUID,
            frequency: String? = "QUINCENAL",
            by: TestClient = hr,
        ): ResultActions =
            if (frequency ==
                null
            ) {
                by.get("$periods/$period/personnel-control")
            } else {
                by.get(
                    "$periods/$period/personnel-control",
                    "frequency" to frequency,
                )
            }

        fun seen(
            period: UUID,
            kind: String,
            frequency: String = "QUINCENAL",
        ): String = control(period, frequency).read<List<String>>("$.declarations[?(@.kind=='$kind')].seen").single()

        fun rosterSeen(
            period: UUID,
            frequency: String = "QUINCENAL",
        ): String = control(period, frequency).read("$.rosterFingerprint")

        fun declare(
            period: UUID,
            kind: String,
            answer: Boolean,
            frequency: String = "QUINCENAL",
            seen: String? = seen(period, kind, frequency),
            by: TestClient = hr,
        ): ResultActions =
            by.put(
                "$periods/$period/personnel-control/declarations/$kind",
                json(linkedMapOf("frequency" to frequency, "answer" to answer, "seen" to seen)),
            )

        /** Each kind declared as the movements say ("Sí" when it has any, "No" otherwise). */
        fun declareAll(
            period: UUID,
            frequency: String = "QUINCENAL",
            by: TestClient = hr,
        ) = kinds.forEach { kind ->
            val any = control(period, frequency).read<List<Any>>("$.movements[?(@.kind=='$kind')]").isNotEmpty()
            declare(period, kind, any, frequency, by = by).andExpect(status().isOk)
        }

        fun confirm(
            period: UUID,
            frequency: String = "QUINCENAL",
            seen: String? = rosterSeen(period, frequency),
            by: TestClient = hr,
        ): ResultActions =
            by.post("$periods/$period/personnel-control/confirm", json(linkedMapOf("frequency" to frequency, "seen" to seen)))

        fun gate(
            period: UUID,
            frequency: String = "QUINCENAL",
        ): String? = control(period, frequency).read<String?>("$.gate.reason")

        fun codes(
            response: ResultActions,
            path: String,
        ): Set<String> = response.read<List<String>>(path).toSet()
    }

    // ---- UC-PRL-109 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-109-01 a control never declared`() {
        val c = Company()
        val q1 = c.period("Q1")
        c.file("PC-1")
        c.file("PC-2", hire = "2026-07-20")
        val first = c.control(q1).andExpect(status().isOk)
        assertEquals(kinds, first.read<List<String>>("$.declarations[*].kind"))
        assertEquals(listOf("NONE", "NONE", "NONE"), first.read<List<String>>("$.declarations[*].standing"))
        assertTrue(first.read<List<Any>>("$.history").isEmpty())
        assertNull(first.read<Any?>("$.confirmation"))
        assertEquals(setOf("PC-1"), c.codes(first, "$.roster.included[*].employeeCode"))
        assertEquals(setOf("PC-2"), c.codes(first, "$.roster.excluded[*].employeeCode"))
        assertEquals("ALTA_POSTERIOR", first.read<String>("$.roster.excluded[0].reason"))
        assertEquals("DECLARATION_MISSING", first.read<String>("$.gate.reason"))
        assertEquals(kinds, first.read<List<String>>("$.gate.kinds"))
        assertFalse(first.read<Boolean>("$.ready"))
        assertEquals("2026-07-01", first.read<String>("$.windowFrom"))
        assertEquals("2026-07-15", first.read<String>("$.cutoff"))
        assertEquals(0, c.count("SELECT count(*) FROM payroll_hr_control"), "a read never creates the control")
        val again = c.control(q1).andExpect(status().isOk)
        assertEquals(first.read<String>("$.rosterFingerprint"), again.read<String>("$.rosterFingerprint"))
        assertEquals(first.read<List<String>>("$.declarations[*].seen"), again.read<List<String>>("$.declarations[*].seen"))
        assertTrue(first.read<String>("$.rosterFingerprint").matches(Regex("^[0-9a-f]{64}$")))
    }

    @Test
    fun `TC-PRL-109-02 the roster by BR-PRL-075`() {
        val c = Company()
        val q1 = c.period("Q1")
        val suspended = c.file("PC-S")
        val guard = c.file("PC-G", scheme = "TURNOS")
        val leaver = c.file("PC-B")
        c.file("PC-OK")
        c.file("PC-LATE", hire = "2026-07-20")
        val suspendedMovement = c.suspension(suspended, q1, "2026-07-10", "2026-07-20")
        c.suspension(guard, q1, "2026-07-10", "2026-07-20")
        val baja = c.baja(leaver).andExpect(status().isCreated).read<String>("$.id")
        val alta = c.alta("2026-07-05")
        val view = c.control(q1).andExpect(status().isOk)
        assertEquals(
            setOf("PC-S", "PC-G", "PC-B", "PC-OK"),
            c.codes(view, "$.roster.included[*].employeeCode").filter { !it.startsWith("EXP-") }.toSet(),
        )
        assertEquals(5, view.read<List<String>>("$.roster.included[*].employeeCode").size, "the registered Alta is included too")
        assertEquals(setOf("PC-LATE"), c.codes(view, "$.roster.excluded[*].employeeCode"))
        // A suspension in force on the 15th keeps the file, paid to the day before it begins (the user's decision of 2026-12-20, V338:Q7-SUSP):
        // a pay end, no termination; a guard the same.
        for (code in listOf("PC-S", "PC-G")) {
            assertEquals(
                "2026-07-09",
                view.read<List<String>>("$.roster.included[?(@.employeeCode=='$code')].payEndDate").single(),
            )
            assertEquals(
                emptyList<String>(),
                view.read<List<String>>("$.roster.included[?(@.employeeCode=='$code')].projectedTerminationDate").filterNotNull(),
            )
        }
        assertEquals(
            "ALTA_POSTERIOR",
            view.read<List<String>>("$.roster.excluded[?(@.employeeCode=='PC-LATE')].reason").single(),
        )
        assertEquals(
            "2026-07-10",
            view.read<List<String>>("$.roster.included[?(@.employeeCode=='PC-B')].projectedTerminationDate").single(),
        )
        assertEquals("2026-07-10", view.read<List<String>>("$.roster.included[?(@.employeeCode=='PC-B')].payEndDate").single())
        assertEquals(0, view.read<List<Int>>("$.roster.included[?(@.employeeCode=='PC-B')].absenceAdjustmentCents").single())
        assertEquals(
            "TURNOS",
            view.read<List<String>>("$.roster.included[?(@.employeeCode=='PC-G')].scheme").single(),
        )
        assertEquals(setOf(baja), view.read<List<String>>("$.movements[?(@.kind=='BAJA')].id").toSet())
        assertEquals(setOf(alta), view.read<List<String>>("$.movements[?(@.kind=='ALTA')].id").toSet())
        assertEquals(2, view.read<List<String>>("$.movements[?(@.kind=='SUSPENSION')].id").size)
        assertTrue(suspendedMovement.toString() in view.read<List<String>>("$.movements[?(@.kind=='SUSPENSION')].id"))
        // The seam answers the same roster.
        val seam = tenantTx.execute(c.tenant) { control.roster(q1, PayFrequency.QUINCENAL) }
        assertEquals(view.read<String>("$.rosterFingerprint"), seam.fingerprint)
        assertEquals(setOf("PC-LATE"), seam.excluded.map { it.employeeCode }.toSet())
    }

    @Test
    fun `TC-PRL-109-13 a suspension in force on the cut-off keeps the file, paid to the day before it begins`() {
        val c = Company()
        val month = c.period("MES")
        val run = c.run(month, "MENSUAL", "BORRADOR")

        fun leaver(
            code: String,
            from: String,
            to: String,
        ) {
            val file = c.file(code, frequency = "MENSUAL")
            c.authorise(c.suspension(file, month, from, to, "MENSUAL"), run)
            c.baja(file, "2026-07-20").andExpect(status().isCreated)
        }
        // July, a monthly file leaving on the 20th: suspended from the 10th (paid 1st to 9th), from the 25th (after the Baja: paid to the 20th),
        // from before the period or from its first day (no day to pay: excluded), and a file not leaving (excluded as always).
        leaver("PC-L1", "2026-07-10", "2026-07-31")
        leaver("PC-L2", "2026-07-25", "2026-07-31")
        leaver("PC-L3", "2026-06-25", "2026-07-31")
        leaver("PC-L4", "2026-07-01", "2026-07-31")
        val stays = c.file("PC-N", frequency = "MENSUAL")
        c.suspension(stays, month, "2026-07-10", "2026-07-31", "MENSUAL")
        val view = c.control(month, "MENSUAL").andExpect(status().isOk)
        assertEquals(
            setOf("PC-L1", "PC-L2", "PC-N"),
            c.codes(view, "$.roster.included[*].employeeCode").filter { !it.startsWith("EXP-") }.toSet(),
        )
        assertEquals(setOf("PC-L3", "PC-L4"), c.codes(view, "$.roster.excluded[*].employeeCode"))
        assertEquals(setOf("SUSPENSION_VIGENTE"), view.read<List<String>>("$.roster.excluded[*].reason").toSet())

        fun field(
            code: String,
            name: String,
        ) = view.read<List<String?>>("$.roster.included[?(@.employeeCode=='$code')].$name").single()
        // The leaver of the 20th suspended from the 10th: paid to the 9th, the Baja kept as his termination; from the 25th: paid to the 20th.
        assertEquals("2026-07-09", field("PC-L1", "payEndDate"))
        assertEquals("2026-07-20", field("PC-L1", "projectedTerminationDate"))
        assertEquals("2026-07-20", field("PC-L2", "payEndDate"))
        // The file not leaving, suspended from the 10th: paid to the 9th, no termination.
        assertEquals("2026-07-09", field("PC-N", "payEndDate"))
        assertEquals(null, field("PC-N", "projectedTerminationDate"))
        // The suspension of a day the file is not paid deducts nothing.
        assertEquals(setOf(0), view.read<List<Int>>("$.roster.included[*].absenceAdjustmentCents").toSet())
    }

    @Test
    fun `TC-PRL-109-03 the fingerprints follow the movements`() {
        val c = Company()
        val q1 = c.period("Q1")
        val file = c.file("PC-F")
        c.declareAll(q1)
        val before = c.control(q1)
        val seen0 = before.read<List<String>>("$.declarations[?(@.kind=='BAJA')].seen").single()
        val roster0 = before.read<String>("$.rosterFingerprint")
        assertEquals("CURRENT", before.read<List<String>>("$.declarations[?(@.kind=='BAJA')].standing").single())
        val baja = c.baja(file, "2026-07-10").andExpect(status().isCreated).read<String>("$.id")
        val recorded = c.control(q1)
        assertEquals("STALE", recorded.read<List<String>>("$.declarations[?(@.kind=='BAJA')].standing").single())
        val seen1 = recorded.read<List<String>>("$.declarations[?(@.kind=='BAJA')].seen").single()
        val roster1 = recorded.read<String>("$.rosterFingerprint")
        assertNotEquals(seen0, seen1)
        assertNotEquals(roster0, roster1)
        assertEquals("DECLARATION_STALE", recorded.read<String>("$.gate.reason"))
        assertEquals(listOf("BAJA"), recorded.read<List<String>>("$.gate.kinds"))
        // A correction of the date changes both again.
        c.hr
            .put(
                "$movements/$baja",
                """{"terminationDate":"2026-07-11","reference":"Carta de renuncia 114"}""",
                "\"${c.movementVersion(baja)}\"",
            ).andExpect(status().isOk)
        val corrected = c.control(q1)
        assertNotEquals(seen1, corrected.read<List<String>>("$.declarations[?(@.kind=='BAJA')].seen").single())
        assertNotEquals(roster1, corrected.read<String>("$.rosterFingerprint"))
        // Withdrawn, the movements are as the "No" saw them: it is current again (A2).
        c.withdraw(baja)
        val back = c.control(q1)
        assertEquals(seen0, back.read<List<String>>("$.declarations[?(@.kind=='BAJA')].seen").single())
        assertEquals(roster0, back.read<String>("$.rosterFingerprint"))
        assertEquals("CURRENT", back.read<List<String>>("$.declarations[?(@.kind=='BAJA')].standing").single())
    }

    @Test
    fun `TC-PRL-109-04 the window, the frequencies and the monthly advance`() {
        val c = Company()
        val q1 = c.period("Q1")
        val month = c.period("MES")
        val advance = c.file("PC-A", frequency = "MENSUAL_ANTICIPO")
        c.baja(advance, "2026-07-05").andExpect(status().isCreated)
        val first = c.control(q1, "MENSUAL_ANTICIPO").andExpect(status().isOk)
        assertEquals("2026-07-01", first.read<String>("$.windowFrom"))
        assertEquals(
            "2026-07-05",
            first.read<List<String>>("$.roster.included[?(@.employeeCode=='PC-A')].projectedTerminationDate").single(),
        )
        assertEquals(1, first.read<List<Any>>("$.movements").size)
        val second = c.control(month, "MENSUAL_ANTICIPO").andExpect(status().isOk)
        assertEquals("2026-07-16", second.read<String>("$.windowFrom"))
        assertEquals("2026-07-31", second.read<String>("$.windowTo"))
        assertEquals(
            "2026-07-05",
            second.read<List<String>>("$.roster.included[?(@.employeeCode=='PC-A')].projectedTerminationDate").single(),
            "a leaver of the first half stays in the month's roster (V338:Q10)",
        )
        assertTrue(second.read<List<Any>>("$.movements").isEmpty(), "the Baja sits on the Q1 control")
        val whole = c.control(month, "MENSUAL").andExpect(status().isOk)
        assertEquals("2026-07-01", whole.read<String>("$.windowFrom"))
        assertTrue(whole.read<List<Any>>("$.roster.included").isEmpty(), "no MENSUAL file")
        c.control(month, "QUINCENAL").expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("frequency"))
        c.control(q1, "MENSUAL").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-PRL-109-05 refusals`() {
        val c = Company()
        val q1 = c.period("Q1")
        val foreign = Company()
        c.control(q1, null).expectError(400, "QUERY_PARAM_INVALID").andExpect(jsonPath("$.params.param").value("frequency"))
        c.control(q1, "X").expectError(400, "QUERY_PARAM_INVALID")
        c.control(q1, by = c.nobody).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("payroll.read"))
        assertEquals(
            200,
            c
                .control(q1, by = c.reader)
                .andReturn()
                .response.status,
        )
        c.control(foreign.period("Q1")).expectError(404, "RESOURCE_NOT_FOUND")
        c.hr.get("$periods/not-an-id/personnel-control", "frequency" to "QUINCENAL").expectError(404, "RESOURCE_NOT_FOUND")
        c.control(UUID.randomUUID()).expectError(404, "RESOURCE_NOT_FOUND")
    }

    // ---- UC-PRL-110 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-110-01 No and Si`() {
        val c = Company()
        val q1 = c.period("Q1")
        val file = c.file("PC-F")
        val baja = c.baja(file).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(0, c.count("SELECT count(*) FROM payroll_hr_control"))
        c.declare(q1, "ALTA", false).andExpect(status().isOk)
        c.declare(q1, "SUSPENSION", false).andExpect(status().isOk)
        val view = c.declare(q1, "BAJA", true).andExpect(status().isOk)
        assertEquals(1, c.count("SELECT count(*) FROM payroll_hr_control"))
        assertEquals(3, c.count("SELECT count(*) FROM payroll_hr_declaration"))
        assertEquals(listOf("CURRENT", "CURRENT", "CURRENT"), view.read<List<String>>("$.declarations[*].standing"))
        assertEquals(listOf(false, true, false), view.read<List<Boolean>>("$.declarations[*].answer"))
        assertEquals(listOf(baja), view.read<List<List<String>>>("$.declarations[?(@.kind=='BAJA')].movementIds").single())
        assertEquals(3, view.read<List<String>>("$.declarations[*].declaredBy").size)
        assertEquals(3, view.read<List<String>>("$.history[*].id").size)
        assertTrue(view.read<Boolean>("$.ready"))
        assertEquals("NOT_CONFIRMED", view.read<String>("$.gate.reason"))
        val audit = auditEvents(c.tenant, "payroll_hr_declaration.create")
        assertEquals(3, audit.size)
        assertTrue(audit.all { it.entityType == "payroll_hr_declaration" && it.entityId != null })
        assertTrue(audit.all { event -> listOf("name", "cui", "bank", "salary").none { event.after!!.contains(it, ignoreCase = true) } })
    }

    @Test
    fun `TC-PRL-110-02 an answer turns stale and is declared again`() {
        val c = Company()
        val q1 = c.period("Q1")
        c.declare(q1, "ALTA", false).andExpect(status().isOk)
        val alta = c.alta("2026-07-05")
        val stale = c.control(q1)
        assertEquals("STALE", stale.read<List<String>>("$.declarations[?(@.kind=='ALTA')].standing").single())
        c.declare(q1, "ALTA", true).andExpect(status().isOk)
        val history = c.control(q1).read<List<Boolean>>("$.history[?(@.kind=='ALTA')].answer")
        assertEquals(listOf(true, false), history, "newest first, the first answer kept")
        c.withdraw(alta)
        val after = c.control(q1)
        assertEquals(
            "STALE",
            after.read<List<String>>("$.declarations[?(@.kind=='ALTA')].standing").single(),
            "the latest 'Sí' saw the Alta",
        )
        c.declare(q1, "ALTA", false).andExpect(status().isOk)
        assertEquals(3, c.count("SELECT count(*) FROM payroll_hr_declaration WHERE kind = 'ALTA'"))
        assertEquals(
            listOf(false, true, false),
            c.control(q1).read<List<Boolean>>("$.history[?(@.kind=='ALTA')].answer"),
        )
    }

    @Test
    fun `TC-PRL-110-03 an answer that does not fit`() {
        val c = Company()
        val q1 = c.period("Q1")
        val file = c.file("PC-F")
        val other = c.file("PC-M", frequency = "MENSUAL")
        c.baja(file).andExpect(status().isCreated)
        c
            .declare(q1, "BAJA", false)
            .expectError(409, "PRL_DECLARATION_INVALID")
            .andExpect(jsonPath("$.params.reason").value("MOVEMENTS_EXIST"))
            .andExpect(jsonPath("$.params.kind").value("BAJA"))
        c
            .declare(
                q1,
                "ALTA",
                true,
            ).expectError(409, "PRL_DECLARATION_INVALID")
            .andExpect(jsonPath("$.params.reason").value("NONE_TO_DECLARE"))
        c.altaDraft()
        c
            .declare(
                q1,
                "ALTA",
                false,
            ).expectError(409, "PRL_DECLARATION_INVALID")
            .andExpect(jsonPath("$.params.reason").value("DRAFTS_EXIST"))
        assertEquals(0, c.count("SELECT count(*) FROM payroll_hr_declaration"))
        assertEquals(0, c.count("SELECT count(*) FROM payroll_hr_control"), "a refusal leaves no control behind")
        // A Baja draft of a MENSUAL file concerns another frequency; an Alta draft that typed another frequency too.
        c.baja(other, draft = true).andExpect(status().isCreated)
        c.declare(q1, "SUSPENSION", false).andExpect(status().isOk)
        c.declare(q1, "BAJA", true).andExpect(status().isOk)
        val view = c.control(q1)
        assertEquals(1, view.read<List<Int>>("$.declarations[?(@.kind=='ALTA')].drafts").single())
        assertEquals(0, view.read<List<Int>>("$.declarations[?(@.kind=='BAJA')].drafts").single())
    }

    @Test
    fun `TC-PRL-110-04 the control changed under the client`() {
        val c = Company()
        val q1 = c.period("Q1")
        val file = c.file("PC-F")
        val old = c.seen(q1, "BAJA")
        c.baja(file).andExpect(status().isCreated)
        c.declare(q1, "BAJA", true, seen = old).expectError(409, "PRL_CONTROL_CHANGED").andExpect(jsonPath("$.params.kind").value("BAJA"))
        assertEquals(0, c.count("SELECT count(*) FROM payroll_hr_declaration"))
        assertEquals(0, c.count("SELECT count(*) FROM payroll_hr_control"))
        c.declare(q1, "BAJA", true).andExpect(status().isOk)
        assertEquals(1, c.count("SELECT count(*) FROM payroll_hr_declaration"))
    }

    @Test
    fun `TC-PRL-110-05 refusals`() {
        val c = Company()
        val q1 = c.period("Q1")
        val foreign = Company()
        val url = "$periods/$q1/personnel-control/declarations/ALTA"
        val seen = c.seen(q1, "ALTA")
        val good = """{"frequency":"QUINCENAL","answer":false,"seen":"$seen"}"""
        c.reader
            .put(url, good)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll.employee"))
        c.hr.put(url, "").andExpect(status().is4xxClientError)
        c.hr
            .put(url, """{"frequency":"QUINCENAL","answer":"si","seen":"$seen"}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[?(@.field=='answer')].code").value("INVALID_FORMAT"))
        c.hr
            .put(url, """{"frequency":"QUINCENAL","answer":false,"seen":"abc"}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[?(@.field=='seen')].code").isNotEmpty)
        c.hr.put(url, """{"answer":false,"extra":1}""").expectError(400, "VALIDATION_FAILED")
        c.hr
            .put(url, """{"frequency":"MENSUAL","answer":false,"seen":"$seen"}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[?(@.field=='frequency')].code").value("NOT_ALLOWED_VALUE"))
        c.hr.put("$periods/$q1/personnel-control/declarations/CAMBIO", good).expectError(404, "RESOURCE_NOT_FOUND")
        c.hr.put("$periods/${foreign.period("Q1")}/personnel-control/declarations/ALTA", good).expectError(404, "RESOURCE_NOT_FOUND")
        c.run(q1, "QUINCENAL", "EN_REVISION")
        c.hr
            .put(url, good)
            .expectError(409, "PRL_MOVEMENT_PERIOD_CLOSED")
            .andExpect(jsonPath("$.params.reason").value("RUN_PAST_DRAFT"))
        assertEquals(0, c.count("SELECT count(*) FROM payroll_hr_declaration"))
    }

    @Test
    fun `TC-PRL-110-06 the same answer again`() {
        val c = Company()
        val q1 = c.period("Q1")
        val first = c.declare(q1, "ALTA", false).andExpect(status().isOk)
        val at = first.read<List<String>>("$.declarations[?(@.kind=='ALTA')].declaredAt").single()
        val again = c.declare(q1, "ALTA", false, by = c.second).andExpect(status().isOk)
        assertEquals(1, c.count("SELECT count(*) FROM payroll_hr_declaration"))
        assertEquals(at, again.read<List<String>>("$.declarations[?(@.kind=='ALTA')].declaredAt").single())
        assertEquals(1, auditEvents(c.tenant, "payroll_hr_declaration.create").size)
    }

    // ---- UC-PRL-111 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-111-01 confirm`() {
        val c = Company()
        val q1 = c.period("Q1")
        c.file("PC-F")
        c.declareAll(q1)
        val before = c.control(q1)
        assertTrue(before.read<Boolean>("$.ready"))
        val view = c.confirm(q1, by = c.second).andExpect(status().isOk)
        val roster = view.read<String>("$.rosterFingerprint")
        assertEquals(roster, view.read<String>("$.confirmation.rosterFingerprint"))
        assertTrue(view.read<Boolean>("$.confirmation.current"))
        assertNull(view.read<String?>("$.gate.reason"))
        assertEquals(
            2,
            c
                .query("SELECT version FROM payroll_hr_control")
                .single()["version"]
                .toString()
                .toInt(),
        )
        assertEquals(1, auditEvents(c.tenant, "payroll_hr_control.confirm").size)
        tenantTx.execute(c.tenant) { control.requireConfirmed(q1, PayFrequency.QUINCENAL) }
        // Again on the same roster: nothing is written.
        c.confirm(q1).andExpect(status().isOk)
        assertEquals(1, auditEvents(c.tenant, "payroll_hr_control.confirm").size)
        assertEquals(
            2,
            c
                .query("SELECT version FROM payroll_hr_control")
                .single()["version"]
                .toString()
                .toInt(),
        )
    }

    @Test
    fun `TC-PRL-111-02 not ready`() {
        val c = Company()
        val q1 = c.period("Q1")
        val file = c.file("PC-F")
        // No control at all.
        c
            .confirm(q1)
            .expectError(409, "PRL_PERSONNEL_NOT_CONFIRMED")
            .andExpect(jsonPath("$.params.reason").value("DECLARATION_MISSING"))
            .andExpect(jsonPath("$.params.kinds").value(Matchers.contains(*kinds.toTypedArray())))
        c.declare(q1, "BAJA", false).andExpect(status().isOk)
        c.declare(q1, "SUSPENSION", false).andExpect(status().isOk)
        c
            .confirm(q1)
            .expectError(409, "PRL_PERSONNEL_NOT_CONFIRMED")
            .andExpect(jsonPath("$.params.reason").value("DECLARATION_MISSING"))
            .andExpect(jsonPath("$.params.kinds").value(Matchers.contains("ALTA")))
        c.declare(q1, "ALTA", false).andExpect(status().isOk)
        // A Baja makes the "No" stale.
        c.baja(file).andExpect(status().isCreated)
        c
            .confirm(q1)
            .expectError(409, "PRL_PERSONNEL_NOT_CONFIRMED")
            .andExpect(jsonPath("$.params.reason").value("DECLARATION_STALE"))
            .andExpect(jsonPath("$.params.kinds").value(Matchers.contains("BAJA")))
        c.declare(q1, "BAJA", true).andExpect(status().isOk)
        // A draft of an Alta, then a pending file change.
        val draft = c.altaDraft()
        c
            .confirm(q1)
            .expectError(409, "PRL_PERSONNEL_NOT_CONFIRMED")
            .andExpect(jsonPath("$.params.reason").value("HR_PENDING"))
            .andExpect(jsonPath("$.params.kinds").value(Matchers.contains("ALTA")))
        c.hr.post("$movements/$draft/withdraw", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        c.pendingChange(file)
        c
            .confirm(q1)
            .expectError(409, "PRL_PERSONNEL_NOT_CONFIRMED")
            .andExpect(jsonPath("$.params.reason").value("HR_PENDING"))
            .andExpect(jsonPath("$.params.kinds").value(Matchers.empty<Any>()))
        assertNull(c.query("SELECT confirmed_at FROM payroll_hr_control").single()["confirmed_at"])
        assertEquals("HR_PENDING", c.gate(q1))
    }

    @Test
    fun `TC-PRL-111-03 the gate follows the roster`() {
        val c = Company()
        val q1 = c.period("Q1")
        val file = c.file("PC-F")
        c.declareAll(q1)
        // Ready, never confirmed.
        assertEquals("NOT_CONFIRMED", c.gate(q1))
        assertThrows<ApiException> { tenantTx.execute(c.tenant) { control.requireConfirmed(q1, PayFrequency.QUINCENAL) } }
            .also {
                assertEquals(PrlErrorCode.PRL_PERSONNEL_NOT_CONFIRMED, it.errorCode)
                assertEquals("NOT_CONFIRMED", it.params["reason"])
            }
        c.confirm(q1).andExpect(status().isOk)
        assertNull(c.gate(q1))
        c.baja(file).andExpect(status().isCreated)
        assertEquals("DECLARATION_STALE", c.gate(q1))
        c.declare(q1, "BAJA", true).andExpect(status().isOk)
        val changed = c.control(q1)
        assertEquals("ROSTER_CHANGED", changed.read<String>("$.gate.reason"))
        assertFalse(changed.read<Boolean>("$.confirmation.current"))
        assertThrows<ApiException> { tenantTx.execute(c.tenant) { control.requireConfirmed(q1, PayFrequency.QUINCENAL) } }
            .also {
                assertEquals("ROSTER_CHANGED", it.params["reason"])
                assertEquals(emptyList<String>(), it.params["kinds"])
            }
        val again = c.confirm(q1).andExpect(status().isOk)
        assertNull(again.read<String?>("$.gate.reason"))
        assertTrue(again.read<Boolean>("$.confirmation.current"))
        assertEquals(
            3,
            c
                .query("SELECT version FROM payroll_hr_control")
                .single()["version"]
                .toString()
                .toInt(),
        )
        assertEquals(2, auditEvents(c.tenant, "payroll_hr_control.confirm").size)
        // A suspension recorded for the staff changes the roster too (not only the control's own movements).
        val guard = c.file("PC-G")
        assertEquals("ROSTER_CHANGED", c.gate(q1), "a new file changes the roster")
        c.suspension(guard, c.period("Q2"), "2026-07-10", "2026-08-10")
    }

    @Test
    fun `TC-PRL-111-04 the roster changed under the client, the run past BORRADOR`() {
        val c = Company()
        val q1 = c.period("Q1")
        c.file("PC-F")
        c.declareAll(q1)
        val old = c.rosterSeen(q1)
        c.file("PC-NEW")
        c.confirm(q1, seen = old).expectError(409, "PRL_CONTROL_CHANGED")
        assertNull(c.query("SELECT confirmed_at FROM payroll_hr_control").single()["confirmed_at"])
        assertNotEquals(old, c.rosterSeen(q1))
        c.run(q1, "QUINCENAL", "EN_REVISION")
        c.confirm(q1).expectError(409, "PRL_MOVEMENT_PERIOD_CLOSED").andExpect(jsonPath("$.params.reason").value("RUN_PAST_DRAFT"))
        assertNull(c.query("SELECT confirmed_at FROM payroll_hr_control").single()["confirmed_at"])
    }

    @Test
    fun `TC-PRL-111-05 refusals and the makers`() {
        val c = Company()
        val q1 = c.period("Q1")
        val foreign = Company()
        val file = c.file("PC-F")
        val url = "$periods/$q1/personnel-control/confirm"
        val seen = c.rosterSeen(q1)
        c.reader
            .post(url, """{"frequency":"QUINCENAL","seen":"$seen"}""")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll.employee"))
        c.hr.post(url, "{}").expectError(400, "VALIDATION_FAILED")
        c.hr.post(url, """{"frequency":"QUINCENAL","seen":"abc"}""").expectError(400, "VALIDATION_FAILED")
        c.hr
            .post("$periods/${foreign.period("Q1")}/personnel-control/confirm", """{"frequency":"QUINCENAL","seen":"$seen"}""")
            .expectError(404, "RESOURCE_NOT_FOUND")
        // Makers: the recorder of a Baja, a withdrawn Alta's recorder (none), the declarants and the confirmer.
        val recorder = c.second
        val baja =
            recorder
                .post(
                    "$movements/terminations",
                    json(
                        linkedMapOf(
                            "employeeId" to file,
                            "terminationDate" to "2026-07-10",
                            "reference" to "Carta 77",
                        ),
                    ),
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        c.declare(q1, "BAJA", true, by = c.hr).andExpect(status().isOk)
        c.declare(q1, "ALTA", false, by = c.second).andExpect(status().isOk)
        // A superseded answer takes no effect: the third kind is declared by the reader's replacement, a later declarant.
        val replaced = signedIn(c.tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE)
        c.declare(q1, "SUSPENSION", false, by = c.reader.let { c.hr }).andExpect(status().isOk)
        c.declare(q1, "SUSPENSION", true, by = replaced).expectError(409, "PRL_DECLARATION_INVALID")
        val confirmer = signedIn(c.tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE)
        c.confirm(q1, by = confirmer).andExpect(status().isOk)
        assertEquals(baja, c.query("SELECT id::text AS id FROM payroll_personnel_movement WHERE kind = 'BAJA'").single()["id"])
        val users = { source: String ->
            tenantTx
                .execute(c.tenant) { control.makers(q1, PayFrequency.QUINCENAL) }
                .filter { it.source == source }
                .map { it.userId.toString() }
                .toSet()
        }
        val recorded = c.query("SELECT recorded_by::text AS u FROM payroll_personnel_movement").map { it["u"].toString() }.toSet()
        assertEquals(recorded, users("MOVEMENT"))
        val declarants = c.query("SELECT DISTINCT declared_by::text AS u FROM payroll_hr_declaration").map { it["u"].toString() }.toSet()
        val confirmed = c.query("SELECT confirmed_by::text AS u FROM payroll_hr_control").single()["u"].toString()
        assertEquals(declarants + confirmed, users("DECLARATION"))
        assertTrue(declarants.size >= 2)
    }

    // ---- the migration's guards ---------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-109-10 the tables keep what the application leaves to them`() {
        val c = Company()
        val q1 = c.period("Q1")
        val file = c.file("PC-F")
        c.baja(file).andExpect(status().isCreated)
        c.declare(q1, "BAJA", true).andExpect(status().isOk)
        c.declare(q1, "ALTA", false).andExpect(status().isOk)
        val control = c.query("SELECT id::text AS id FROM payroll_hr_control").single()["id"]
        val declaration = c.query("SELECT id::text AS id FROM payroll_hr_declaration WHERE kind = 'BAJA'").single()["id"]

        fun refusal(vararg sql: String): String? = TestTenants.ownerAttempt(c.tenant, *sql)
        assertTrue(
            refusal(
                "UPDATE payroll_hr_declaration SET answer = false, movement_ids = '{}' WHERE id = '$declaration'",
            )!!.contains("new row"),
        )
        assertTrue(refusal("DELETE FROM payroll_hr_declaration WHERE id = '$declaration'")!!.contains("never deleted"))
        assertTrue(refusal("TRUNCATE payroll_hr_declaration")!!.contains("never truncated"))
        assertTrue(refusal("DELETE FROM payroll_hr_control WHERE id = '$control'")!!.contains("never deleted"))
        // A confirmation needs the three kinds declared, replaces and never withdraws.
        val confirm =
            "UPDATE payroll_hr_control SET confirmed_by = '${UUID.randomUUID()}', confirmed_at = now(), roster_fingerprint = '${"a".repeat(
                64,
            )}', " +
                "version = version + 1 WHERE id = '$control'"
        assertTrue(refusal(confirm)!!.contains("three declarations"))
        c.declare(q1, "SUSPENSION", false).andExpect(status().isOk)
        assertNull(refusal(confirm))
        c.confirm(q1).andExpect(status().isOk)
        assertTrue(
            refusal(
                "UPDATE payroll_hr_control SET confirmed_by = NULL, confirmed_at = NULL, roster_fingerprint = NULL, " +
                    "version = version + 1 WHERE id = '$control'",
            )!!
                .contains("only replaced by a later one"),
        )
        assertTrue(refusal("UPDATE payroll_hr_control SET confirmed_by = NULL WHERE id = '$control'") != null)
        assertTrue(
            refusal("UPDATE payroll_hr_control SET period_id = gen_random_uuid(), version = version + 1 WHERE id = '$control'") != null,
        )
        assertTrue(refusal("UPDATE payroll_hr_control SET roster_fingerprint = 'zz', version = version + 1 WHERE id = '$control'") != null)
        // A declaration names distinct movements of its kind in its control.
        val alta = c.alta("2026-07-05")
        val insert = { kind: String, answer: Boolean, ids: String ->
            "INSERT INTO payroll_hr_declaration (id, tenant_id, control_id, kind, answer, fingerprint, movement_ids, " +
                "declared_by, declared_at) " +
                "VALUES (gen_random_uuid(), '${c.tenant}', '$control', '$kind', $answer, '${"b".repeat(
                    64,
                )}', $ids, '${UUID.randomUUID()}', now())"
        }
        val baja = c.query("SELECT id::text AS id FROM payroll_personnel_movement WHERE kind = 'BAJA'").single()["id"]
        assertNull(refusal(insert("BAJA", true, "ARRAY['$baja']::uuid[]")))
        assertTrue(refusal(insert("ALTA", true, "ARRAY['$baja']::uuid[]"))!!.contains("not distinct movements of the kind"))
        assertTrue(refusal(insert("BAJA", true, "ARRAY['$baja','$baja']::uuid[]"))!!.contains("not distinct movements"))
        assertTrue(refusal(insert("ALTA", true, "ARRAY['${UUID.randomUUID()}']::uuid[]"))!!.contains("not distinct movements"))
        assertTrue(refusal(insert("ALTA", true, "'{}'::uuid[]")) != null, "a 'Sí' names its movements")
        assertTrue(refusal(insert("ALTA", false, "ARRAY['$alta']::uuid[]")) != null, "a 'No' names none")
        // Another company sees none of it.
        val foreign = Company()
        assertEquals(0, foreign.count("SELECT count(*) FROM payroll_hr_declaration"))
        assertEquals(0, foreign.count("SELECT count(*) FROM payroll_hr_control"))
        assertTrue(LocalDate.parse("2026-07-15").isAfter(LocalDate.parse("2026-07-01")))
    }
}
