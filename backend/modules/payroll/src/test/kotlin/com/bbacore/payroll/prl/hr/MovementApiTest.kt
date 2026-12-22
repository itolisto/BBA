package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.ControlFixtures
import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.payroll.prl.TerminationFixtures
import com.bbacore.testsupport.AbstractApiTest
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PRL-100, 101, 104, 105, 106, 107 (V338 HR-1 stage 1): the Alta and the Baja recorded in the open fortnight, completed, corrected,
 * withdrawn, listed and seen (BR-PRL-071, BR-PRL-072, BR-PRL-074, BR-PRL-078). The clock is pinned in July 2026, the year the minimum
 * wages are loaded for; the company's fortnights are `Q1` (1 to 15 July) and `Q2` (16 to 31 July). Every person is invented.
 */
class MovementApiTest : AbstractApiTest() {
    private val path = "/api/v1/payroll/movements"
    private val files = "/api/v1/payroll/employees"

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-07-01T18:00:00Z"))
    }

    private var cuis = 3_300_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L
    private var igss = 70_000_000L + (System.nanoTime() % 1_000_000L) * 100L
    private var runNumber = 0

    private fun nextCui() = (cuis++).toString()

    private fun nextIgss() = (igss++).toString()

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun ifMatch(version: Int) = mapOf("If-Match" to "\"$version\"")

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun ResultActions.errors(): Set<Pair<String, String>> =
        JsonPath
            .read<List<String>>(body(), "$.fieldErrors[*].field")
            .zip(JsonPath.read<List<String>>(body(), "$.fieldErrors[*].code"))
            .toSet()

    /** A JSON object from [fields]: texts quoted, everything else as it is. */
    private fun json(fields: Map<String, Any?>): String =
        fields.entries.joinToString(",", "{", "}") { (name, value) ->
            "\"$name\":" + if (value is String) "\"" + value.replace("\"", "\\\"") + "\"" else value.toString()
        }

    /** A company with its human resources, the fortnights of July 2026 and a branch, a business line and a cost centre. */
    private inner class Company(
        employer: String? = "999",
    ) {
        val tenant: UUID = TestTenants.create()
        val hr = signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE, "employee.read", "employee.create", "employee.update")
        val creator = signedIn(tenant, PrlPermissions.EMPLOYEE, "employee.create")
        val updater = signedIn(tenant, PrlPermissions.EMPLOYEE, "employee.update")
        val second = signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE, "employee.read", "employee.create", "employee.update")
        val reader = signedIn(tenant, PrlPermissions.READ)
        val verifier = signedIn(tenant, PrlPermissions.READ, "employee.verify")
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        val costCentre: UUID = TestDimensions.costCenter(tenant, "11")
        val businessLine: UUID = TestDimensions.businessLine(tenant, "01")
        private val periods = mutableMapOf<Pair<String, String>, UUID>()

        init {
            employer?.let {
                signedIn(tenant, PrlPermissions.SETTINGS)
                    .put(
                        "/api/v1/payroll/settings",
                        """{"hourDivisor":240,"defaultFrequency":"QUINCENAL","employerIgssNumber":"$it"}""",
                        "\"0\"",
                    ).andExpect(status().isOk)
            }
        }

        fun owner(vararg sql: String) =
            TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.executeUpdate(it) } } }

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun count(sql: String): Long = query(sql).single().values.single() as Long

        /** The period of [kind] (`Q1`, `Q2`, `MES`) of [month] (`YYYY-MM`), made as the owner on first use. */
        fun period(
            kind: String,
            month: String = "2026-07",
        ): UUID =
            periods.getOrPut(kind to month) {
                val start = LocalDate.parse("$month-01")
                val from = if (kind == "Q2") start.plusDays(15) else start
                val to = if (kind == "Q1") start.plusDays(14) else start.plusMonths(1).minusDays(1)
                UUID.randomUUID().also { id ->
                    owner(
                        "INSERT INTO payroll_period (id, tenant_id, kind, period_month, start_date, end_date, novelty_status) " +
                            "VALUES ('$id', '$tenant', '$kind', '$start', '$from', '$to', 'ABIERTO')",
                    )
                }
            }

        /** A run of [period] and [frequency] in [status], written as the owner: no guard of the run flow is exercised. */
        fun run(
            period: UUID,
            frequency: String,
            status: String,
        ) {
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
        }

        /** The body of a complete Alta, a map the test may change. */
        fun hire(
            cui: String = nextCui(),
            hireDate: String = "2026-07-20",
            salary: Long = 400_228,
        ): MutableMap<String, Any?> =
            linkedMapOf(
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
                "monthlySalary" to salary,
                "paymentMethod" to "TRANSFERENCIA",
                "bankName" to "Banco demo",
                "bankAccountType" to "MONETARIA",
                "bankAccountNumber" to "0012345678",
            )

        fun record(
            body: Map<String, Any?>,
            by: TestClient = hr,
            key: Map<String, String> = key(),
        ): ResultActions = by.post("$path/hires", json(body), key)

        /** An Alta recorded in the fortnight of the hire date; returns its id. */
        fun alta(
            body: Map<String, Any?> = hire(),
            by: TestClient = hr,
        ): String = record(body, by).andExpect(status().isCreated).read("$.id")

        /** A partner with an `ACTIVO` labour file hired on [hire] (the initial load, UC-PRL-003); returns the file's id. */
        fun file(
            code: String,
            hire: String = "2026-02-01",
        ): String {
            val partner =
                hr
                    .post("/api/v1/employees", """{"name":"Colaborador demo $code","cui":"${nextCui()}"}""", key())
                    .andExpect(status().isCreated)
                    .read<String>("$.id")
            return hr
                .post(
                    files,
                    """{"employeeId":"$partner","employeeCode":"$code","scheme":"SALARIO_FIJO",""" +
                        """"position":"Puesto demo","hireDate":"$hire",""" +
                        """"workCentre":"CE1","activity":"NO_AGRICOLA","branchId":"$branch","monthlySalary":400228}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")
        }

        fun baja(
            file: String,
            date: String = "2026-07-20",
            extra: Map<String, Any?> = emptyMap(),
            by: TestClient = hr,
            key: Map<String, String> = key(),
        ): ResultActions =
            by.post(
                "$path/terminations",
                json(
                    linkedMapOf<String, Any?>("employeeId" to file, "terminationDate" to date, "reference" to "Carta de renuncia 114") +
                        extra,
                ),
                key,
            )

        fun get(
            id: String,
            by: TestClient = hr,
        ): ResultActions = by.get("$path/$id")

        fun version(id: String): Int = get(id).read("$.version")

        fun put(
            id: String,
            body: Map<String, Any?>,
            by: TestClient = hr,
        ): ResultActions = by.put("$path/$id", json(body), "\"${version(id)}\"")

        fun withdraw(
            id: String,
            reason: String? = "Registrada por error: la persona no se presentó",
            by: TestClient = hr,
        ): ResultActions = by.post("$path/$id/withdraw", reason?.let { """{"reason":"$it"}""" }, ifMatch(version(id)))

        fun movementRow(id: String) = query("SELECT * FROM payroll_personnel_movement WHERE id = ?", UUID.fromString(id)).single()
    }

    // ---- UC-PRL-100 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-100-01 an Alta is recorded in the open fortnight`() {
        val c = Company()
        val q2 = c.period("Q2")
        val body = c.hire()
        val created =
            c
                .record(body)
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.status").value("REGISTRADA"))
                .andExpect(jsonPath("$.kind").value("ALTA"))
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.employeeCode").value("EXP-2026-000001"))
                .andExpect(jsonPath("$.periodId").value(q2.toString()))
                .andExpect(jsonPath("$.frequency").value("QUINCENAL"))
                .andExpect(jsonPath("$.effectiveFrom").value("2026-07-20"))
                .andExpect(jsonPath("$.employerIgssNumber").doesNotExist())
                .andExpect(jsonPath("$.values.bankAccountNumber").value("0012345678"))
                .andExpect(jsonPath("$.values.overtimeAllowed").value(false))
                .andExpect(jsonPath("$.values.cui").value(body["cui"]))
        val id = created.read<String>("$.id")
        assertTrue(Regex("^MOV-2026-[0-9]{6}$").matches(created.read<String>("$.number")))
        val file = c.query("SELECT status, employee_code, hire_date::text AS hire, given_names, version FROM payroll_employee").single()
        assertEquals("ALTA_REGISTRADA", file["status"])
        assertEquals("EXP-2026-000001", file["employee_code"])
        assertEquals("2026-07-20", file["hire"])
        assertEquals("Empleado Demo", file["given_names"])
        val salary = c.query("SELECT kind, monthly_salary, valid_from::text AS valid_from FROM payroll_salary").single()
        assertEquals(listOf("INGRESO", 400_228L, "2026-07-20"), listOf(salary["kind"], salary["monthly_salary"], salary["valid_from"]))
        val partner = c.query("SELECT code, status, bank_verified, name FROM employee WHERE cui = ?", body["cui"]).single()
        assertTrue((partner["code"] as String).startsWith("EMP-2026-"))
        assertEquals(false, partner["bank_verified"])
        assertEquals("Empleado Demo Uno ${(body["cui"] as String).takeLast(4)}", partner["name"])
        assertEquals(1, auditEvents(c.tenant, "payroll_movement.create").size)
        assertEquals(1, auditEvents(c.tenant, "payroll_employee.create").size)
        assertEquals(1, auditEvents(c.tenant, "employee.create").size)
        val audit = auditEvents(c.tenant, "payroll_movement.create").single()
        assertTrue(audit.after!!.contains("****5678") && !audit.after!!.contains("0012345678"), "the account number is masked in the audit")
        assertEquals(id, c.movementRow(id)["id"].toString())
    }

    @Test
    fun `TC-PRL-100-02 the extra bonus, the permissions and the ISR method`() {
        val c = Company()
        c.period("Q2")
        val first =
            c.hire().also {
                it["extraBonus"] = 25_000
                it["overtimeAllowed"] = true
                it["isrMethod"] = "OPERADOR"
            }
        val one = c.alta(first)
        val concept =
            c
                .query(
                    "SELECT kind, amount, valid_from::text AS valid_from, change_id, movement_id::text AS" +
                        " movement FROM payroll_pay_concept",
                ).single()
        assertEquals(
            listOf("BONO_EXTRA", 25_000L, "2026-07-20", null, one),
            listOf(concept["kind"], concept["amount"], concept["valid_from"], concept["change_id"], concept["movement"]),
        )
        c.get(one).andExpect(jsonPath("$.values.extraBonus").value(25_000)).andExpect(jsonPath("$.values.isrMethod").value("OPERADOR"))
        val two = c.alta()
        c
            .get(
                two,
            ).andExpect(jsonPath("$.values.isrMethod").value("AUTOMATICO"))
            .andExpect(jsonPath("$.values.overtimeAllowed").value(false))
        assertEquals(1L, c.count("SELECT count(*) FROM payroll_pay_concept"), "the second Alta has no bonus")
        val rows = c.query("SELECT overtime_allowed, isr_method FROM payroll_employee ORDER BY employee_code")
        assertEquals(listOf(true, "OPERADOR"), listOf(rows[0]["overtime_allowed"], rows[0]["isr_method"]))
    }

    @Test
    fun `TC-PRL-100-03 a draft is saved unvalidated`() {
        val c = Company()
        val draft = c.hr.post("$path/hires", """{"draft":true,"givenNames":"Ana","cui":"123"}""", key())
        draft
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.status").value("BORRADOR"))
            .andExpect(jsonPath("$.employeeId").doesNotExist())
            .andExpect(jsonPath("$.periodId").doesNotExist())
            .andExpect(jsonPath("$.values.cui").value("123"))
        assertTrue(Regex("^MOV-2026-[0-9]{6}$").matches(draft.read<String>("$.number")))
        assertEquals(0L, c.count("SELECT count(*) FROM payroll_employee"))
        assertEquals(0L, c.count("SELECT count(*) FROM payroll_salary"))
        assertEquals(0L, c.count("SELECT count(*) FROM employee"))
        assertEquals(0, auditEvents(c.tenant, "payroll_employee.create").size)
        assertEquals(1, auditEvents(c.tenant, "payroll_movement.create").size)
        val number = c.query("SELECT draft_data::text AS data FROM payroll_personnel_movement").single()["data"] as String
        assertTrue(number.contains("\"givenNames\"") && number.contains("\"123\""))
        c.hr
            .post("$path/hires", """{"draft":true,"position":"${"x".repeat(5_000)}"}""", key())
            .andExpect(status().isBadRequest)
        assertEquals(1L, c.count("SELECT count(*) FROM payroll_personnel_movement"))
    }

    @Test
    fun `TC-PRL-100-16 a draft's audit never carries the whole account number`() {
        val c = Company()
        c.hr
            .post("$path/hires", """{"draft":true,"givenNames":"Ana","bankAccountNumber":"0044556677"}""", key())
            .andExpect(status().isCreated)
        val audit = auditEvents(c.tenant, "payroll_movement.create").single().after!!
        assertTrue(audit.contains("****6677") && !audit.contains("0044556677"), "the draft's account number is masked in the audit")
    }

    @Test
    fun `TC-PRL-100-04 validation errors come in one answer and write nothing`() {
        val c = Company()
        c.period("Q2")

        fun refused(
            change: (MutableMap<String, Any?>) -> Unit,
            vararg expected: Pair<String, String>,
        ) {
            val body = c.hire().also(change)
            val answer = c.record(body).andExpect(status().isBadRequest)
            assertTrue(answer.errors().containsAll(expected.toSet()), "${answer.errors()} should hold ${expected.toList()}")
        }
        refused({ it.remove("givenNames") }, "givenNames" to "REQUIRED")
        refused({ it["cui"] = "123456789012" }, "cui" to "INVALID_FORMAT")
        refused({ it.remove("bankAccountNumber") }, "bankAccountNumber" to "REQUIRED")
        refused({
            it["scheme"] = "TURNOS"
            it["restWeekday"] = 3
        }, "restWeekday" to "NOT_ALLOWED_VALUE")
        refused({ it.remove("costCentreId") }, "costCentreId" to "REQUIRED")
        refused({ it["branchId"] = UUID.randomUUID().toString() }, "branchId" to "REFERENCE_NOT_FOUND")
        refused({ it["employeeCode"] = "EM-9" }, "employeeCode" to "UNKNOWN_FIELD")
        refused({ it["nickname"] = "x" }, "nickname" to "UNKNOWN_FIELD")
        refused({ it.remove("surnames") }, "surnames" to "REQUIRED")
        refused({ it["monthlySalary"] = 0 }, "monthlySalary" to "OUT_OF_RANGE")
        // Several at once.
        val many =
            c
                .record(
                    c.hire().also {
                        it.remove("givenNames")
                        it.remove("costCentreId")
                        it["nickname"] = 1
                    },
                ).andExpect(status().isBadRequest)
        assertEquals(3, many.errors().size)
        assertEquals(0L, c.count("SELECT count(*) FROM payroll_personnel_movement"))
        assertEquals(0L, c.count("SELECT count(*) FROM payroll_employee"))
    }

    @Test
    fun `TC-PRL-100-05 the CUI or the IGSS number is taken`() {
        val c = Company()
        c.period("Q2")
        val firstCui = nextCui()
        val first = c.hire(firstCui).also { it["igssNumber"] = nextIgss() }
        c.alta(first)
        // A BAJA file with its own CUI and IGSS number: terminated people still hold both.
        val bajaCui = nextCui()
        val bajaIgss = nextIgss()
        val partner =
            c.hr
                .post(
                    "/api/v1/employees",
                    """{"name":"Persona Dada de Baja","cui":"$bajaCui"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val terminated =
            c.hr
                .post(
                    files,
                    """{"employeeId":"$partner","employeeCode":"G-0050","scheme":"SALARIO_FIJO",""" +
                        """"position":"Puesto demo","hireDate":"2026-02-01",""" +
                        """"workCentre":"CE1","activity":"NO_AGRICOLA","branchId":"${c.branch}",""" +
                        """"monthlySalary":400228,"igssNumber":"$bajaIgss"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        TerminationFixtures.terminate(c.tenant, terminated, "2026-07-01")
        c.record(c.hire(firstCui)).expectError(409, "PRL_HIRE_IDENTITY_TAKEN").andExpect(jsonPath("$.params.field").value("cui"))
        c
            .record(
                c.hire().also {
                    it["igssNumber"] = first["igssNumber"]
                },
            ).expectError(409, "PRL_HIRE_IDENTITY_TAKEN")
            .andExpect(jsonPath("$.params.field").value("igssNumber"))
        c.record(c.hire(bajaCui)).expectError(409, "PRL_HIRE_IDENTITY_TAKEN").andExpect(jsonPath("$.params.field").value("cui"))
        c
            .record(
                c.hire().also {
                    it["igssNumber"] = bajaIgss
                },
            ).expectError(409, "PRL_HIRE_IDENTITY_TAKEN")
            .andExpect(jsonPath("$.params.field").value("igssNumber"))
        assertEquals(1L, c.count("SELECT count(*) FROM payroll_personnel_movement"), "nothing written by the refusals")
        assertEquals(2L, c.count("SELECT count(*) FROM payroll_employee"))
        // The next code is not consumed by a refusal.
        c.alta(c.hire()).let { c.get(it).andExpect(jsonPath("$.employeeCode").value("EXP-2026-000002")) }
    }

    @Test
    fun `TC-PRL-100-06 a known employee with no file is reused`() {
        val c = Company()
        c.period("Q2")
        val cui = nextCui()
        c.hr.post("/api/v1/employees", """{"name":"Nombre Antiguo","cui":"$cui"}""", key()).andExpect(status().isCreated)
        val inactive = nextCui()
        val inactiveId =
            c.hr
                .post(
                    "/api/v1/employees",
                    """{"name":"Persona Inactiva","cui":"$inactive"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val blocker = signedIn(c.tenant, "employee.read", "employee.block")
        val seen = blocker.get("/api/v1/employees/$inactiveId").read<Int>("$.version")
        blocker
            .post(
                "/api/v1/employees/$inactiveId/status",
                """{"status":"INACTIVO","reason":"Prueba"}""",
                ifMatch(seen),
            ).andExpect(status().isOk)
        val body = c.hire(cui)
        // A holder of employee.create alone does not reuse a known employee; a holder of employee.update alone does not register one.
        c.record(body, c.creator).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("employee.update"))
        c.record(c.hire(), c.updater).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("employee.create"))
        c.record(c.hire(inactive)).expectError(409, "PRL_EMPLOYEE_NOT_ACTIVE").andExpect(jsonPath("$.params.status").value("INACTIVO"))
        assertEquals(0L, c.count("SELECT count(*) FROM payroll_employee"))
        c.record(body, c.updater).andExpect(status().isCreated)
        val partners = c.query("SELECT code, name, bank_verified FROM employee WHERE cui = ?", cui)
        assertEquals(1, partners.size, "the partner is reused: no second EMP- number")
        assertEquals("Empleado Demo Uno ${cui.takeLast(4)}", partners.single()["name"])
        assertEquals(false, partners.single()["bank_verified"])
        assertTrue(auditEvents(c.tenant, "employee.update").isNotEmpty(), "the partner's own events: the identity and the bank details")
    }

    @Test
    fun `TC-PRL-100-07 the open fortnight`() {
        val c = Company()
        val q1 = c.period("Q1")
        val q2 = c.period("Q2")
        c.run(q1, "QUINCENAL", "EN_REVISION")
        c
            .record(
                c.hire(hireDate = "2026-07-10"),
            ).expectError(409, "PRL_MOVEMENT_PERIOD_CLOSED")
            .andExpect(jsonPath("$.params.reason").value("RUN_PAST_DRAFT"))
            // The pay frequency whose periods were looked at, so the message names the right kind of period (GAP-PAY-02).
            .andExpect(jsonPath("$.params.frequency").value("QUINCENAL"))
        c.record(c.hire(hireDate = "2026-07-20")).andExpect(status().isCreated).andExpect(jsonPath("$.periodId").value(q2.toString()))
        c
            .record(c.hire(hireDate = "2026-08-05"))
            .expectError(422, "PRL_MOVEMENT_DATE_INVALID")
            .andExpect(jsonPath("$.params.min").value("2026-07-16"))
            .andExpect(jsonPath("$.params.max").value("2026-07-31"))
        // A BORRADOR run does not close its period.
        c.run(q2, "QUINCENAL", "BORRADOR")
        c.record(c.hire(hireDate = "2026-07-25")).andExpect(status().isCreated)
        // A frequency with no period, and a company with none at all.
        c
            .record(
                c.hire().also {
                    it["frequency"] = "MENSUAL"
                },
            ).expectError(409, "PRL_MOVEMENT_PERIOD_CLOSED")
            .andExpect(jsonPath("$.params.reason").value("NO_PERIOD"))
            .andExpect(jsonPath("$.params.frequency").value("MENSUAL"))
        val bare = Company()
        bare.record(bare.hire()).expectError(409, "PRL_MOVEMENT_PERIOD_CLOSED").andExpect(jsonPath("$.params.reason").value("NO_PERIOD"))
        assertEquals(2L, c.count("SELECT count(*) FROM payroll_personnel_movement"))
    }

    @Test
    fun `TC-PRL-100-08 the minimum wage`() {
        val c = Company()
        c.period("Q2")
        c.period("Q1", "2027-01")
        c
            .record(
                c.hire(salary = 400_227),
            ).expectError(
                422,
                "PRL_SALARY_BELOW_MINIMUM",
            ).andExpect(jsonPath("$.params.minimum").value(400_228))
            .andExpect(jsonPath("$.params.key").exists())
        c.record(c.hire(salary = 400_228)).andExpect(status().isCreated)
        c
            .record(
                c.hire(hireDate = "2027-01-10"),
            ).expectError(422, "PRL_LEGAL_PARAMETER_MISSING")
            .andExpect(jsonPath("$.params.date").value("2027-01-10"))
        assertEquals(1L, c.count("SELECT count(*) FROM payroll_personnel_movement"))
    }

    @Test
    fun `TC-PRL-100-09 the employer's IGSS number`() {
        val none = Company(employer = null)
        none.period("Q2")
        none
            .record(
                none.hire(),
            ).andExpect(
                status().isBadRequest,
            ).andExpect(
                jsonPath("$.fieldErrors[0].field").value("employerIgssNumber"),
            ).andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        val a = none.alta(none.hire().also { it["employerIgssNumber"] = "111" })
        assertEquals("111", none.movementRow(a)["employer_igss_number"])
        none.alta(none.hire().also { it["employerIgssNumber"] = "111" })
        none
            .record(
                none.hire().also {
                    it["employerIgssNumber"] = "222"
                },
            ).expectError(422, "PRL_EMPLOYER_IGSS_MISMATCH")
            .andExpect(jsonPath("$.params.expected").value("111"))
        val held = Company(employer = "999")
        held.period("Q2")
        val b = held.alta(held.hire())
        assertNull(held.movementRow(b)["employer_igss_number"])
        held.alta(held.hire().also { it["employerIgssNumber"] = "999" })
        held
            .record(
                held.hire().also {
                    it["employerIgssNumber"] = "111"
                },
            ).expectError(422, "PRL_EMPLOYER_IGSS_MISMATCH")
            .andExpect(jsonPath("$.params.expected").value("999"))
    }

    @Test
    fun `TC-PRL-100-10 the codes follow one another, even at the same time`() {
        val c = Company()
        c.period("Q2")
        // Codes typed by hand (UC-PRL-003) are free text and never counted.
        c.file("EM-000007")
        c.file("EM-D01")
        c.file("EXP-12")
        c.alta().let { c.get(it).andExpect(jsonPath("$.employeeCode").value("EXP-2026-000001")) }
        val statuses = java.util.concurrent.CopyOnWriteArrayList<Int>()
        listOf(c.hr to c.hire(), c.second to c.hire())
            .map { (client, body) ->
                Thread {
                    statuses +=
                        c
                            .record(body, client)
                            .andReturn()
                            .response.status
                }
            }.onEach { it.start() }
            .forEach { it.join() }
        assertEquals(listOf(201, 201), statuses.toList())
        val codes =
            c.query("SELECT employee_code FROM payroll_employee WHERE employee_code ~ '^EXP-2026-[0-9]{6}$' ORDER BY employee_code").map {
                it["employee_code"]
            }
        assertEquals(listOf("EXP-2026-000001", "EXP-2026-000002", "EXP-2026-000003"), codes)
        // The counter is the company's `EXP` series of the year, the one `numbering` keeps.
        assertEquals(
            3L,
            c.count("SELECT last_value FROM number_sequence WHERE tenant_id = '${c.tenant}' AND type = 'EXP' AND year = 2026"),
        )
    }

    @Test
    fun `TC-PRL-100-11 the same request again`() {
        val c = Company()
        c.period("Q2")
        val body = c.hire()
        val sent = key()
        val first = c.record(body, key = sent).andExpect(status().isCreated).read<String>("$.id")
        val replay = c.record(body, key = sent).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(first, replay)
        assertEquals(1L, c.count("SELECT count(*) FROM payroll_personnel_movement"))
        assertEquals(1L, c.count("SELECT count(*) FROM payroll_employee"))
        c.record(c.hire(), key = sent).expectError(422, "IDEMPOTENCY_KEY_REUSED")
    }

    @Test
    fun `TC-PRL-100-12 permissions and tenant isolation`() {
        val a = Company()
        a.period("Q2")
        a.record(a.hire(), a.reader).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("payroll.employee"))
        val b = Company()
        b.period("Q2")
        val answer = b.record(a.hire()).andExpect(status().isBadRequest)
        assertTrue(
            answer.errors().containsAll(
                setOf(
                    "branchId" to "REFERENCE_NOT_FOUND",
                    "businessLineId" to "REFERENCE_NOT_FOUND",
                    "costCentreId" to "REFERENCE_NOT_FOUND",
                ),
            ),
        )
        assertEquals(0L, a.count("SELECT count(*) FROM payroll_personnel_movement"))
        assertEquals(0L, b.count("SELECT count(*) FROM payroll_personnel_movement"))
    }

    @Test
    fun `TC-PRL-100-13 the run's selection takes an Alta and leaves a withdrawn one out`() {
        val c = Company()
        val q2 = c.period("Q2")
        val kept = c.alta()
        val withdrawn = c.alta()
        c.withdraw(withdrawn).andExpect(status().isOk)
        assertEquals(
            listOf("ALTA_REGISTRADA", "ALTA_RETIRADA"),
            c.query("SELECT status FROM payroll_employee ORDER BY employee_code").map {
                it["status"]
            },
        )
        c.owner(
            "UPDATE payroll_period SET novelty_status = 'VALIDADO', validated_by = '${UUID.randomUUID()}', " +
                "validated_at = TIMESTAMPTZ '2026-12-01T00:00:00Z', version = version + 1 WHERE id = '$q2'",
        )
        val preparer = signedIn(c.tenant, PrlPermissions.READ, PrlPermissions.PREPARE)
        ControlFixtures.confirm(c.hr, q2.toString(), "QUINCENAL")
        val run =
            preparer
                .post("/api/v1/payroll/runs", """{"periodId":"$q2","kind":"ORDINARIA","frequency":"QUINCENAL"}""", key())
                .andExpect(status().isCreated)
                .read<String>("$.id")
        val inRun =
            c
                .query(
                    "SELECT DISTINCT f.employee_code FROM payroll_run_line l JOIN payroll_employee f ON f.id" +
                        " = l.payroll_employee_id WHERE l.run_id = ?",
                    UUID.fromString(run),
                ).map {
                    it["employee_code"]
                }
        assertEquals(listOf("EXP-2026-000001"), inRun)
        assertEquals(kept, c.query("SELECT id::text AS id FROM payroll_personnel_movement WHERE status = 'REGISTRADA'").single()["id"])
    }

    // ---- UC-PRL-101 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-101-01 a Baja is recorded`() {
        val c = Company()
        val q2 = c.period("Q2")
        val file = c.file("G-0101")
        val created =
            c
                .baja(file, extra = mapOf("reason" to "Renuncia voluntaria"))
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.status").value("REGISTRADA"))
                .andExpect(jsonPath("$.kind").value("BAJA"))
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.employeeCode").value("G-0101"))
                .andExpect(jsonPath("$.effectiveFrom").value("2026-07-20"))
                .andExpect(jsonPath("$.periodId").value(q2.toString()))
                .andExpect(jsonPath("$.reference").value("Carta de renuncia 114"))
                .andExpect(jsonPath("$.values.terminationDate").value("2026-07-20"))
        assertTrue(Regex("^MOV-2026-[0-9]{6}$").matches(created.read<String>("$.number")))
        c.get(created.read("$.id")).andExpect(status().isOk)
        val row = c.query("SELECT status, termination_date FROM payroll_employee WHERE id = ?", UUID.fromString(file)).single()
        assertEquals("ACTIVO", row["status"])
        assertNull(row["termination_date"])
        assertEquals(1, auditEvents(c.tenant, "payroll_movement.create").size)
    }

    @Test
    fun `TC-PRL-101-02 a Baja draft is the live movement`() {
        val c = Company()
        c.period("Q2")
        val file = c.file("G-0102")
        val draft = c.hr.post("$path/terminations", """{"draft":true,"employeeId":"$file"}""", key()).andExpect(status().isCreated)
        draft
            .andExpect(
                jsonPath("$.status").value("BORRADOR"),
            ).andExpect(jsonPath("$.employeeId").value(file))
            .andExpect(jsonPath("$.periodId").doesNotExist())
        c.baja(file).expectError(409, "PRL_MOVEMENT_PENDING").andExpect(jsonPath("$.params.movement").value(draft.read<String>("$.id")))
    }

    @Test
    fun `TC-PRL-101-03 validation errors`() {
        val c = Company()
        c.period("Q2")
        val file = c.file("G-0103")

        fun refused(
            body: String,
            vararg expected: Pair<String, String>,
        ) {
            val answer = c.hr.post("$path/terminations", body, key()).andExpect(status().isBadRequest)
            assertTrue(answer.errors().containsAll(expected.toSet()), "${answer.errors()} should hold ${expected.toList()}")
        }
        refused("""{"terminationDate":"2026-07-20","reference":"Carta 1"}""", "employeeId" to "REQUIRED")
        refused("""{"employeeId":"$file","terminationDate":"2026-07-20"}""", "reference" to "REQUIRED")
        refused("""{"employeeId":"$file","terminationDate":"2026-07-20","reference":"ab"}""", "reference" to "TOO_SHORT")
        refused("""{"employeeId":"$file","terminationDate":"2026-07-20","reference":"${"r".repeat(101)}"}""", "reference" to "TOO_LONG")
        refused(
            """{"employeeId":"$file","terminationDate":"2026-07-20","reference":"Carta 1","reason":"${"r".repeat(201)}"}""",
            "reason" to "TOO_LONG",
        )
        refused(
            """{"employeeId":"$file","terminationDate":"2026-07-20","reference":"Carta 1","nickname":1}""",
            "nickname" to "UNKNOWN_FIELD",
        )
        refused("""{"employeeId":"$file","terminationDate":"18/12/2026","reference":"Carta 1"}""", "terminationDate" to "INVALID_FORMAT")
        assertEquals(0L, c.count("SELECT count(*) FROM payroll_personnel_movement"))
    }

    @Test
    fun `TC-PRL-101-04 the date rules`() {
        val c = Company()
        val q1 = c.period("Q1")
        val q2 = c.period("Q2")
        val file = c.file("G-0104", hire = "2026-07-10")
        c.baja(file, "2026-07-05").expectError(422, "PRL_MOVEMENT_DATE_INVALID").andExpect(jsonPath("$.params.min").value("2026-07-10"))
        c
            .baja(
                file,
                "2026-08-20",
            ).expectError(
                422,
                "PRL_MOVEMENT_DATE_INVALID",
            ).andExpect(jsonPath("$.params.min").value("2026-07-01"))
            .andExpect(jsonPath("$.params.max").value("2026-07-31"))
        c.run(q2, "QUINCENAL", "EN_REVISION")
        c
            .baja(
                file,
                "2026-07-20",
            ).expectError(409, "PRL_MOVEMENT_PERIOD_CLOSED")
            .andExpect(jsonPath("$.params.reason").value("RUN_PAST_DRAFT"))
        c.run(q1, "QUINCENAL", "EN_REVISION")
        c.baja(file, "2026-07-12").expectError(409, "PRL_MOVEMENT_PERIOD_CLOSED")
        val bare = Company()
        val other = bare.file("G-0105")
        bare.baja(other).expectError(409, "PRL_MOVEMENT_PERIOD_CLOSED").andExpect(jsonPath("$.params.reason").value("NO_PERIOD"))
        assertEquals(0L, c.count("SELECT count(*) FROM payroll_personnel_movement"))
    }

    @Test
    fun `TC-PRL-101-05 refusals`() {
        val c = Company()
        c.period("Q2")
        val terminated = c.file("G-0106")
        TerminationFixtures.terminate(c.tenant, terminated, "2026-07-01")
        c.baja(terminated).expectError(409, "PRL_EMPLOYEE_NOT_ACTIVE").andExpect(jsonPath("$.params.status").value("BAJA"))
        c.alta()
        val pending = c.query("SELECT id::text AS id FROM payroll_employee WHERE status = 'ALTA_REGISTRADA'").single()["id"] as String
        c.baja(pending).expectError(409, "PRL_EMPLOYEE_NOT_ACTIVE").andExpect(jsonPath("$.params.status").value("ALTA_REGISTRADA"))
        val b = Company()
        val foreign = b.file("G-0107")
        c.baja(foreign).andExpect(status().isBadRequest).andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
        c
            .baja(
                UUID.randomUUID().toString(),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("employeeId"))
    }

    @Test
    fun `TC-PRL-101-06 one live movement per employee`() {
        val c = Company()
        c.period("Q2")
        val first = c.file("G-0108")
        val second = c.file("G-0109")
        val one = c.baja(first).andExpect(status().isCreated).read<String>("$.id")
        c.baja(first).expectError(409, "PRL_MOVEMENT_PENDING").andExpect(jsonPath("$.params.movement").value(one))
        val draft =
            c.hr
                .post(
                    "$path/terminations",
                    """{"draft":true,"employeeId":"$second"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        c.baja(second).expectError(409, "PRL_MOVEMENT_PENDING").andExpect(jsonPath("$.params.movement").value(draft))
        c.withdraw(one).andExpect(status().isOk)
        c.baja(first).andExpect(status().isCreated)
        // The database refuses a second live row written by the owner role.
        val refused =
            runCatching {
                c.owner(
                    "INSERT INTO payroll_personnel_movement (id, tenant_id, number, kind, status," +
                        " payroll_employee_id, recorded_by, created_by) " +
                        "VALUES ('${UUID.randomUUID()}', '${c.tenant}', 'MOV-2026-900001', 'BAJA'," +
                        " 'BORRADOR', '$second', '${UUID.randomUUID()}', '${UUID.randomUUID()}')",
                )
            }
        assertTrue(refused.isFailure)
    }

    @Test
    fun `TC-PRL-101-07 permissions and replay`() {
        val c = Company()
        c.period("Q2")
        val file = c.file("G-0110")
        c.baja(file, by = c.reader).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("payroll.employee"))
        val sent = key()
        val first = c.baja(file, key = sent).andExpect(status().isCreated).read<String>("$.id")
        assertEquals(first, c.baja(file, key = sent).andExpect(status().isCreated).read<String>("$.id"))
        assertEquals(1L, c.count("SELECT count(*) FROM payroll_personnel_movement"))
        c.baja(file, "2026-07-21", key = sent).expectError(422, "IDEMPOTENCY_KEY_REUSED")
    }

    // ---- UC-PRL-104 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-104-01 a draft is completed`() {
        val c = Company()
        val q2 = c.period("Q2")
        val draft = c.hr.post("$path/hires", """{"draft":true,"givenNames":"Ana"}""", key()).andExpect(status().isCreated)
        val id = draft.read<String>("$.id")
        val number = draft.read<String>("$.number")
        c
            .put(id, c.hire())
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("REGISTRADA"))
            .andExpect(jsonPath("$.revision").value(1))
            .andExpect(jsonPath("$.id").value(id))
            .andExpect(jsonPath("$.number").value(number))
            .andExpect(jsonPath("$.periodId").value(q2.toString()))
            .andExpect(jsonPath("$.employeeCode").value("EXP-2026-000001"))
        assertEquals(1L, c.count("SELECT count(*) FROM payroll_salary"))
        assertEquals(1, auditEvents(c.tenant, "payroll_movement.update").size)
        val file = c.file("G-0111")
        val bajaDraft =
            c.hr
                .post(
                    "$path/terminations",
                    """{"draft":true,"employeeId":"$file"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        c
            .put(bajaDraft, mapOf("terminationDate" to "2026-07-20", "reference" to "Carta 55"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("REGISTRADA"))
            .andExpect(jsonPath("$.employeeId").value(file))
    }

    @Test
    fun `TC-PRL-104-02 a draft is saved again`() {
        val c = Company()
        val draft =
            c.hr
                .post(
                    "$path/hires",
                    """{"draft":true,"givenNames":"Ana"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        c
            .put(draft, mapOf("draft" to true, "givenNames" to "Beatriz"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("BORRADOR"))
            .andExpect(jsonPath("$.revision").value(1))
            .andExpect(jsonPath("$.version").value(2))
            .andExpect(jsonPath("$.values.givenNames").value("Beatriz"))
        assertEquals(0L, c.count("SELECT count(*) FROM payroll_request_revision"))
        assertEquals(0L, c.count("SELECT count(*) FROM payroll_employee"))
    }

    @Test
    fun `TC-PRL-104-03 a registered Alta is corrected`() {
        val c = Company()
        val q1 = c.period("Q1")
        val q2 = c.period("Q2")
        val body = c.hire(hireDate = "2026-07-20").also { it["extraBonus"] = 25_000 }
        val id = c.alta(body)
        // The salary.
        c
            .put(
                id,
                body.toMutableMap().also { it["monthlySalary"] = 450_000 },
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.revision").value(2))
        assertEquals(450_000L, c.query("SELECT monthly_salary FROM payroll_salary").single()["monthly_salary"])
        // A later hire date inside the fortnight, an earlier one in the other open fortnight.
        c
            .put(
                id,
                body.toMutableMap().also {
                    it["monthlySalary"] = 450_000
                    it["hireDate"] = "2026-07-22"
                },
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.revision").value(3))
        val later = c.query("SELECT hire_date::text AS hire FROM payroll_employee").single()["hire"]
        assertEquals("2026-07-22", later)
        assertEquals("2026-07-22", c.query("SELECT valid_from::text AS v FROM payroll_salary").single()["v"])
        assertEquals("2026-07-22", c.query("SELECT valid_from::text AS v FROM payroll_pay_concept").single()["v"])
        c
            .put(
                id,
                body.toMutableMap().also {
                    it["monthlySalary"] = 450_000
                    it["hireDate"] = "2026-07-10"
                },
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.revision").value(4))
            .andExpect(jsonPath("$.periodId").value(q1.toString()))
        assertEquals(q1, c.movementRow(id)["period_id"])
        // The bonus changed, then dropped.
        c
            .put(
                id,
                body.toMutableMap().also {
                    it["monthlySalary"] = 450_000
                    it["hireDate"] = "2026-07-10"
                    it["extraBonus"] = 30_000
                },
            ).andExpect(status().isOk)
        assertEquals(30_000L, c.query("SELECT amount FROM payroll_pay_concept").single()["amount"])
        c
            .put(
                id,
                body.toMutableMap().also {
                    it["monthlySalary"] = 450_000
                    it["hireDate"] = "2026-07-10"
                    it.remove("extraBonus")
                },
            ).andExpect(status().isOk)
        assertEquals(0L, c.query("SELECT amount FROM payroll_pay_concept").single()["amount"])
        c.get(id).andExpect(jsonPath("$.values.extraBonus").doesNotExist())
        // The names and the bank: the partner follows, unverified; the revisions keep what was.
        val renamed =
            body.toMutableMap().also {
                it["monthlySalary"] = 450_000
                it["hireDate"] = "2026-07-10"
                it["givenNames"] =
                    "Otro Nombre"
                it["bankAccountNumber"] = "0099887766"
            }
        c.put(id, renamed).andExpect(status().isOk)
        assertEquals(
            listOf("Otro Nombre Uno ${(body["cui"] as String).takeLast(4)}", "0099887766"),
            c
                .query("SELECT name, bank_account_number FROM employee")
                .single()
                .values
                .toList(),
        )
        val seen = c.get(id).andExpect(status().isOk)
        assertEquals(7, seen.read<Int>("$.revision"))
        assertEquals(6, seen.read<List<Any>>("$.revisions").size)
        assertEquals(400_228, JsonPath.read<Int>(seen.body(), "$.revisions[0].snapshot.values.monthlySalary"))
        assertEquals("2026-07-20", JsonPath.read<String>(seen.body(), "$.revisions[0].snapshot.values.hireDate"))
        assertEquals(q2.toString(), JsonPath.read<String>(seen.body(), "$.revisions[0].snapshot.periodId"))
        // Without employee.update the same names are refused and nothing changes.
        val before = c.get(id).read<Int>("$.version")
        val nameless = renamed.toMutableMap().also { it["givenNames"] = "Nombre Tercero" }
        c.put(id, nameless, c.creator).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(before, c.get(id).read<Int>("$.version"))
    }

    @Test
    fun `TC-PRL-104-04 a Baja is corrected`() {
        val c = Company()
        c.period("Q1")
        c.period("Q2")
        val file = c.file("G-0112")
        val id = c.baja(file, "2026-07-20").andExpect(status().isCreated).read<String>("$.id")
        c
            .put(id, mapOf("terminationDate" to "2026-07-12", "reference" to "Carta 77", "reason" to "Nuevo motivo"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.revision").value(2))
            .andExpect(jsonPath("$.effectiveFrom").value("2026-07-12"))
            .andExpect(jsonPath("$.reference").value("Carta 77"))
        val seen = c.get(id).andExpect(status().isOk)
        assertEquals("2026-07-20", JsonPath.read<String>(seen.body(), "$.revisions[0].snapshot.values.terminationDate"))
        c
            .put(
                id,
                mapOf("employeeId" to file, "terminationDate" to "2026-07-12", "reference" to "Carta 77"),
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].code").value("UNKNOWN_FIELD"))
        assertEquals("ACTIVO", c.query("SELECT status FROM payroll_employee WHERE id = ?", UUID.fromString(file)).single()["status"])
    }

    @Test
    fun `TC-PRL-104-05 refusals`() {
        val c = Company()
        val q2 = c.period("Q2")
        val body = c.hire()
        val id = c.alta(body)
        c.put(id, body, c.second).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.reason").value("NOT_RECORDER"))
        c
            .put(
                id,
                body.toMutableMap().also {
                    it["draft"] = true
                },
            ).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("draft"))
        c.hr.put("$path/$id", json(body), "\"99\"").expectError(412, "VERSION_CONFLICT")
        c.hr.put("$path/$id", json(body)).expectError(428, "VERSION_REQUIRED")
        val retired = c.alta()
        c.withdraw(retired).andExpect(status().isOk)
        c.put(retired, body).expectError(409, "PRL_MOVEMENT_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("RETIRADA"))
        val discarded =
            c.hr
                .post("$path/hires", """{"draft":true}""", key())
                .andExpect(status().isCreated)
                .read<String>("$.id")
        c.hr.post("$path/$discarded/withdraw", null, ifMatch(1)).andExpect(status().isOk)
        c.put(discarded, body).expectError(409, "PRL_MOVEMENT_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("DESCARTADA"))
        c.run(q2, "QUINCENAL", "EN_REVISION")
        c.put(id, body).expectError(409, "PRL_MOVEMENT_PERIOD_CLOSED").andExpect(jsonPath("$.params.reason").value("RUN_PAST_DRAFT"))
        c.hr.put("$path/${UUID.randomUUID()}", json(body), "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
        val other = Company()
        other.period("Q2")
        c.hr.put("$path/${other.alta()}", json(body), "\"1\"").expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PRL-104-06 a refused correction writes nothing`() {
        val c = Company()
        c.period("Q2")
        val taken = nextIgss()
        c.alta(c.hire().also { it["igssNumber"] = taken })
        val body = c.hire()
        val id = c.alta(body)
        val version = c.version(id)
        val events = auditEvents(c.tenant, "payroll_movement.update").size
        c.put(id, body.toMutableMap().also { it["monthlySalary"] = 400_000 }).expectError(422, "PRL_SALARY_BELOW_MINIMUM")
        c
            .put(
                id,
                body.toMutableMap().also {
                    it["igssNumber"] = taken
                },
            ).expectError(409, "PRL_HIRE_IDENTITY_TAKEN")
            .andExpect(jsonPath("$.params.field").value("igssNumber"))
        c.put(id, body.toMutableMap().also { it["hireDate"] = "2026-08-20" }).expectError(422, "PRL_MOVEMENT_DATE_INVALID")
        c.put(id, body.toMutableMap().also { it["bankAccountNumber"] = "0000000001" }, c.creator).expectError(403, "AUTH_FORBIDDEN")
        assertEquals(version, c.version(id))
        assertEquals(1, c.movementRow(id)["revision"])
        assertEquals(0L, c.count("SELECT count(*) FROM payroll_request_revision"))
        assertEquals(events, auditEvents(c.tenant, "payroll_movement.update").size)
        assertEquals(
            400_228L,
            c
                .query(
                    "SELECT monthly_salary FROM payroll_salary s JOIN payroll_employee f ON f.id =" +
                        " s.payroll_employee_id WHERE f.id = (SELECT payroll_employee_id FROM payroll_personnel_movement WHERE id = ?)",
                    UUID.fromString(id),
                ).single()["monthly_salary"],
        )
    }

    // ---- UC-PRL-105 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-105-01 a registered Baja is withdrawn`() {
        val c = Company()
        c.period("Q2")
        val file = c.file("G-0120")
        val id = c.baja(file).andExpect(status().isCreated).read<String>("$.id")
        c
            .withdraw(id, "Registrada por error de fecha")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("RETIRADA"))
            .andExpect(jsonPath("$.withdrawReason").value("Registrada por error de fecha"))
            .andExpect(jsonPath("$.version").value(2))
        assertEquals("ACTIVO", c.query("SELECT status FROM payroll_employee WHERE id = ?", UUID.fromString(file)).single()["status"])
        val event = auditEvents(c.tenant, "payroll_movement.withdraw").single()
        assertTrue(event.after!!.contains("Registrada por error de fecha"))
        c.baja(file).andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-105-02 a registered Alta is withdrawn and the person can be hired again`() {
        val c = Company()
        c.period("Q2")
        val cui = nextCui()
        val igssNumber = nextIgss()
        val body =
            c.hire(cui).also {
                it["igssNumber"] = igssNumber
                it["extraBonus"] = 10_000
            }
        val id = c.alta(body)
        c.withdraw(id).andExpect(status().isOk).andExpect(jsonPath("$.status").value("RETIRADA"))
        assertEquals("ALTA_RETIRADA", c.query("SELECT status FROM payroll_employee").single()["status"])
        assertEquals(1L, c.count("SELECT count(*) FROM payroll_salary"))
        assertEquals(1L, c.count("SELECT count(*) FROM employee"))
        c.record(body).andExpect(status().isCreated).andExpect(jsonPath("$.employeeCode").value("EXP-2026-000002"))
        assertEquals(1L, c.count("SELECT count(*) FROM employee WHERE cui = '$cui'"), "the partner is reused: no second EMP- number")
        assertEquals(
            listOf(
                "ALTA_REGISTRADA",
                "ALTA_RETIRADA",
            ),
            c.query("SELECT status FROM payroll_employee ORDER BY employee_code DESC").map {
                it["status"]
            },
        )
    }

    @Test
    fun `TC-PRL-105-03 a draft is discarded`() {
        val c = Company()
        c.period("Q2")
        val alta = c.hr.post("$path/hires", """{"draft":true,"givenNames":"Ana"}""", key()).andExpect(status().isCreated)
        val file = c.file("G-0121")
        val baja = c.hr.post("$path/terminations", """{"draft":true,"employeeId":"$file"}""", key()).andExpect(status().isCreated)
        c.hr
            .post("$path/${alta.read<String>("$.id")}/withdraw", null, ifMatch(1))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("DESCARTADA"))
            .andExpect(jsonPath("$.number").value(alta.read<String>("$.number")))
            .andExpect(jsonPath("$.version").value(2))
        c.hr.post("$path/${baja.read<String>("$.id")}/withdraw", null, ifMatch(1)).andExpect(status().isOk)
        assertEquals(1, auditEvents(c.tenant, "payroll_movement.discard").size.coerceAtMost(1))
        assertEquals(2, auditEvents(c.tenant, "payroll_movement.discard").size)
        c.baja(file).andExpect(status().isCreated)
        c.hr.post("$path/${alta.read<String>("$.id")}/withdraw", null, ifMatch(2)).expectError(409, "PRL_MOVEMENT_STATUS_INVALID")
    }

    @Test
    fun `TC-PRL-105-04 refusals`() {
        val c = Company()
        val q2 = c.period("Q2")
        val file = c.file("G-0122")
        val id = c.baja(file).andExpect(status().isCreated).read<String>("$.id")
        c.withdraw(id, null).andExpect(status().isBadRequest).andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        c.withdraw(id, "ab").expectError(422, "PRL_DECISION_NOTE_INVALID")
        c.withdraw(id, "No procede").expectError(422, "PRL_DECISION_NOTE_INVALID")
        c.withdraw(id, "r".repeat(301)).andExpect(status().isBadRequest).andExpect(jsonPath("$.fieldErrors[0].code").value("TOO_LONG"))
        c.withdraw(id, by = c.second).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.reason").value("NOT_RECORDER"))
        c.hr.post("$path/$id/withdraw", """{"reason":"Motivo válido"}""", ifMatch(99)).expectError(412, "VERSION_CONFLICT")
        c.hr.post("$path/$id/withdraw", """{"reason":"Motivo válido"}""").expectError(428, "VERSION_REQUIRED")
        c.run(q2, "QUINCENAL", "EN_REVISION")
        c.withdraw(id).expectError(409, "PRL_MOVEMENT_PERIOD_CLOSED").andExpect(jsonPath("$.params.reason").value("RUN_PAST_DRAFT"))
        val draft =
            c.hr
                .post("$path/hires", """{"draft":true}""", key())
                .andExpect(status().isCreated)
                .read<String>("$.id")
        c.hr.post("$path/$draft/withdraw", null, ifMatch(1)).andExpect(status().isOk)
        c.hr
            .post(
                "$path/$draft/withdraw",
                null,
                ifMatch(2),
            ).expectError(409, "PRL_MOVEMENT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("DESCARTADA"))
        val other = Company()
        c.hr
            .post(
                "$path/${UUID.randomUUID()}/withdraw",
                """{"reason":"Motivo válido"}""",
                ifMatch(1),
            ).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals(0L, other.count("SELECT count(*) FROM payroll_personnel_movement"))
    }

    // ---- UC-PRL-106 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-106-01 the default order and the pages`() {
        val c = Company()
        c.period("Q2")
        val ids = (1..5).map { c.alta() }
        // The pinned clock gives every movement the same creation time: the whole page order falls back to the id.
        val all =
            c.hr
                .get(path)
                .andExpect(status().isOk)
                .andExpect(jsonPath("$.page.total").value(5))
                .read<List<String>>("$.items[*].id")
        assertEquals(5, all.size)
        val rows = c.query("SELECT id::text AS id FROM payroll_personnel_movement ORDER BY created_at DESC, id DESC").map { it["id"] }
        assertEquals(rows, all)
        val first = c.hr.get(path, "size" to "2").read<List<String>>("$.items[*].id")
        val second = c.hr.get(path, "size" to "2", "page" to "2").read<List<String>>("$.items[*].id")
        val third = c.hr.get(path, "size" to "2", "page" to "3").read<List<String>>("$.items[*].id")
        assertEquals(all, first + second + third)
        c.hr.get(path, "size" to "2").andExpect(jsonPath("$.page.hasNext").value(true))
        c.hr.post("$path/hires", """{"draft":true}""", key()).andExpect(status().isCreated)
        val draft = c.hr.get(path, "size" to "1").andExpect(jsonPath("$.items[0].status").value("BORRADOR"))
        draft.andExpect(jsonPath("$.items[0].employeeId").doesNotExist()).andExpect(jsonPath("$.items[0].effectiveFrom").doesNotExist())
    }

    @Test
    fun `TC-PRL-106-02 the filters`() {
        val c = Company()
        val q1 = c.period("Q1")
        val q2 = c.period("Q2")
        val alta = c.alta(c.hire(hireDate = "2026-07-20"))
        val fileA = c.file("G-0130")
        val fileB = c.file("G-0131")
        val baja = c.baja(fileA, "2026-07-10").andExpect(status().isCreated).read<String>("$.id")
        val draft =
            c.hr
                .post(
                    "$path/terminations",
                    """{"draft":true,"employeeId":"$fileB"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")

        fun ids(vararg query: Pair<String, String>): Set<String> =
            c.hr
                .get(path, *query)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
                .toSet()
        assertEquals(setOf(baja), ids("periodId" to q1.toString()))
        assertEquals(setOf(alta), ids("periodId" to q2.toString()))
        assertEquals(setOf(alta, baja, draft), ids("frequency" to "QUINCENAL").plus(draft))
        assertEquals(setOf(alta, baja, draft), ids("kind" to "ALTA", "kind" to "BAJA"))
        assertEquals(setOf(alta), ids("kind" to "ALTA"))
        assertEquals(setOf(alta, baja, draft), ids("status" to "REGISTRADA", "status" to "BORRADOR"))
        assertEquals(setOf(baja), ids("employeeId" to fileA))
        assertEquals(setOf(baja), ids("kind" to "BAJA", "status" to "REGISTRADA"))
        val numbers = c.hr.get(path, "sort" to "number").read<List<String>>("$.items[*].number")
        assertEquals(numbers.sorted(), numbers)
        val dated = c.hr.get(path, "sort" to "-effectiveFrom").read<List<String>>("$.items[*].id")
        assertEquals(listOf(alta, baja), dated.take(2))
        assertEquals(draft, dated.last())
    }

    @Test
    fun `TC-PRL-106-03 an invalid sort or filter`() {
        val c = Company()
        c.hr.get(path, "sort" to "version").expectError(400, "SORT_FIELD_INVALID")
        for ((name, value) in listOf(
            "kind" to "HIRE",
            "status" to "OTRO",
            "frequency" to "SEMANAL",
            "employeeId" to "x",
            "periodId" to "x",
            "color" to "rojo",
        )) {
            c.hr.get(path, name to value).expectError(400, "QUERY_PARAM_INVALID")
        }
    }

    @Test
    fun `TC-PRL-106-04 permission and tenant isolation`() {
        val a = Company()
        a.period("Q2")
        val b = Company()
        b.period("Q2")
        a.alta()
        b.alta()
        a.reader
            .get(path)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.page.total").value(1))
        val nobody = signedIn(a.tenant, "employee.read")
        nobody.get(path).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("payroll.read"))
    }

    // ---- UC-PRL-107 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-107-01 a movement with its revisions and values`() {
        val c = Company()
        c.period("Q2")
        val body = c.hire()
        val alta = c.alta(body)
        c.put(alta, body.toMutableMap().also { it["monthlySalary"] = 450_000 }).andExpect(status().isOk)
        val file = c.file("G-0140")
        val baja = c.baja(file, extra = mapOf("reason" to "Renuncia")).andExpect(status().isCreated).read<String>("$.id")
        val draft =
            c.hr
                .post(
                    "$path/hires",
                    """{"draft":true,"givenNames":"Ana","bankAccountNumber":"0044556677"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        val seen = c.get(alta).andExpect(status().isOk).andExpect(header().string("ETag", "\"2\""))
        assertEquals(2, seen.read<Int>("$.revision"))
        assertEquals(1, seen.read<List<Any>>("$.revisions").size)
        assertEquals(400_228, seen.read<Int>("$.revisions[0].snapshot.values.monthlySalary"))
        assertEquals(450_000, seen.read<Int>("$.values.monthlySalary"))
        assertEquals("0012345678", seen.read<String>("$.values.bankAccountNumber"))
        assertEquals("****5678", c.reader.get("$path/$alta").read<String>("$.values.bankAccountNumber"))
        assertEquals("0012345678", c.verifier.get("$path/$alta").read<String>("$.values.bankAccountNumber"))
        c
            .get(
                baja,
            ).andExpect(
                jsonPath("$.values.terminationDate").value("2026-07-20"),
            ).andExpect(jsonPath("$.values.reference").value("Carta de renuncia 114"))
            .andExpect(jsonPath("$.values.reason").value("Renuncia"))
        c
            .get(
                draft,
            ).andExpect(jsonPath("$.values.givenNames").value("Ana"))
            .andExpect(jsonPath("$.values.bankAccountNumber").value("0044556677"))
        assertEquals("****6677", c.reader.get("$path/$draft").read<String>("$.values.bankAccountNumber"))
    }

    @Test
    fun `TC-PRL-107-02 not found`() {
        val a = Company()
        a.period("Q2")
        val b = Company()
        b.period("Q2")
        val foreign = b.alta()
        a.get(foreign).expectError(404, "RESOURCE_NOT_FOUND")
        a.get("not-an-id").expectError(404, "RESOURCE_NOT_FOUND")
        a.get(UUID.randomUUID().toString()).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PRL-107-03 no permission`() {
        val c = Company()
        c.period("Q2")
        val id = c.alta()
        signedIn(
            c.tenant,
            "employee.read",
        ).get("$path/$id").expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("payroll.read"))
    }
}
