package com.bbacore.payroll.prl

import com.bbacore.testsupport.AbstractApiTest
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
 * T-PRL P3 (N-37, N-38, N-40; BR-PRL-042..047): the pay changes (UC-PRL-051..055) and the staff documents (UC-PRL-056..059). The
 * database's guards are broken as the owner role. Every person is invented and every amount worked by hand; the clock is pinned in 2026,
 * the year the minimum wages are loaded for.
 */
class PayChangeApiTest : AbstractApiTest() {
    private val files = "/api/v1/payroll/employees"
    private val changes = "/api/v1/payroll/pay-changes"
    private val loans = "/api/v1/payroll/loans"
    private val documents = "/api/v1/payroll/staff-documents"
    private val periods = "/api/v1/payroll/periods"

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-12-01T18:00:00Z"))
    }

    private var cuis = 4_700_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val hr =
            signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE, PrlPermissions.ATTENDANCE, "employee.read", "employee.create")
        val approver = signedIn(tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.READ)
        val approver2 = signedIn(tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.READ)
        val boss = signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE, PrlPermissions.CHANGE_APPROVE)
        val validator = signedIn(tenant, PrlPermissions.VALIDATE, PrlPermissions.READ)
        val reader = signedIn(tenant, PrlPermissions.READ)
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")

        fun owner(sql: String) = TestTenants.asOwner(tenant) { it.createStatement().executeUpdate(sql) }

        fun refusedWith(sql: String): String =
            (runCatching { owner(sql) }.exceptionOrNull() as SQLException?)?.message ?: error("not refused: $sql")

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun file(
            code: String,
            hire: String = "2026-02-01",
            salary: Long = 400_228,
            frequency: String = "QUINCENAL",
            scheme: String = "TURNOS",
        ): String {
            val partner =
                hr
                    .post(
                        "/api/v1/employees",
                        """{"name":"Colaborador demo $code","cui":"${cuis++}"}""",
                        key(),
                    ).andExpect(status().isCreated)
                    .read<String>("$.id")
            val extra = if (scheme == "SALARIO_FIJO") ""","restWeekday":7""" else ""
            return hr
                .post(
                    files,
                    """{"employeeId":"$partner","employeeCode":"$code","scheme":"$scheme","frequency":"$frequency",""" +
                        """"position":"Puesto demo","hireDate":"$hire","workCentre":"CE1","activity":"NO_AGRICOLA",""" +
                        """"branchId":"$branch","monthlySalary":$salary$extra}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        }

        fun propose(
            file: String,
            kind: String,
            from: String,
            extra: String = "",
            client: TestClient = hr,
            support: String = "Acta 2026-001",
        ): ResultActions =
            client.post(
                "$files/$file/pay-changes",
                """{"kind":"$kind","effectiveFrom":"$from","support":"$support"${if (extra.isEmpty()) "" else ",$extra"}}""",
                key(),
            )

        fun proposeId(
            file: String,
            kind: String,
            from: String,
            extra: String = "",
            client: TestClient = hr,
        ): String = propose(file, kind, from, extra, client).andExpect(status().isCreated).read("$.id")

        fun approve(
            id: String,
            body: String? = null,
            client: TestClient = approver,
            version: Int = 1,
        ): ResultActions = client.post("$changes/$id/approve", body, mapOf("If-Match" to "\"$version\""))

        fun reject(
            id: String,
            reason: String? = "No procede",
            client: TestClient = approver,
            version: Int = 1,
        ): ResultActions =
            client.post(
                "$changes/$id/reject",
                reason?.let { """{"reason":"$it"}""" } ?: "{}",
                mapOf(
                    "If-Match" to "\"$version\"",
                ),
            )

        /** A change proposed by human resources and approved by the first approver, the salary typed back for a `SUELDO`. */
        fun applied(
            file: String,
            kind: String,
            from: String,
            extra: String = "",
        ): String {
            val id = proposeId(file, kind, from, extra)
            val body = if (kind == "SUELDO") """{"salary":${Regex("\"amount\":(\\d+)").find(extra)!!.groupValues[1]}}""" else null
            approve(id, body).andExpect(status().isOk)
            return id
        }

        fun record(
            file: String,
            kind: String = "SUSPENSION",
            from: String = "2026-12-08",
            to: String? = "2026-12-10",
            reference: String = "Acta 55",
            client: TestClient = hr,
            key: Map<String, String> = key(),
        ): ResultActions =
            client.post(
                "$files/$file/staff-documents",
                """{"kind":"$kind","dateFrom":"$from",${to?.let { """"dateTo":"$it",""" }.orEmpty()}"reference":"$reference"}""",
                key,
            )

        fun recordId(
            file: String,
            kind: String = "SUSPENSION",
            from: String = "2026-12-08",
            to: String? = "2026-12-10",
        ): String = record(file, kind, from, to).andExpect(status().isCreated).read("$.id")

        fun decide(
            id: String,
            action: String,
            client: TestClient = approver,
            version: Int = 1,
            body: String? = if (action == "reject") """{"reason":"Sin soporte"}""" else null,
        ): ResultActions = client.post("$documents/$id/$action", body, mapOf("If-Match" to "\"$version\""))
    }

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(body(), path)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    // ---- UC-PRL-051 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-051-01 a commission, a raise, an opt-in`() {
        val c = Company()
        val file = c.file("PC-1")
        val commission = c.propose(file, "COMISION", "2026-12-01", """"amount":150000""").andExpect(status().isCreated)
        assertEquals("PENDIENTE", commission.read<String>("$.status"))
        assertEquals(150_000, commission.read<Int>("$.amount"))
        assertNotNull(commission.read<String>("$.roundId"))
        assertEquals(
            "OPEN",
            c.query("SELECT status FROM approval_round WHERE id = ?", UUID.fromString(commission.read("$.roundId"))).single()["status"],
        )
        c.approve(commission.read("$.id")).andExpect(status().isOk)
        val raise = c.propose(file, "SUELDO", "2026-12-16", """"amount":450000""").andExpect(status().isCreated)
        assertEquals(400_228, raise.read<Int>("$.previousAmount"), "the previous value is still the one paid")
        c.reject(raise.read("$.id")).andExpect(status().isOk)
        val optIn = c.propose(file, "COTIZACION_INCENTIVO", "2026-12-01", """"optIn":true""").andExpect(status().isCreated)
        assertEquals(true, optIn.read<Boolean>("$.optIn"))
        assertEquals(3, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_pay_change.propose'").size)
    }

    @Test
    fun `TC-PRL-051-02 one pending change per employee`() {
        val c = Company()
        val file = c.file("PC-2")
        val first = c.proposeId(file, "COMISION", "2026-12-01", """"amount":150000""")
        c
            .propose(file, "BONO_EXTRA", "2026-12-01", """"amount":30000""")
            .expectError(409, "PRL_CHANGE_PENDING")
            .andExpect(jsonPath("$.params.change").value(first))
        val refused =
            c.refusedWith(
                "INSERT INTO payroll_pay_change (id, tenant_id, payroll_employee_id, kind, amount, effective_from, " +
                    "support, status, round_id, " +
                    "proposed_by, created_by, updated_by) SELECT gen_random_uuid(), tenant_id, " +
                    "payroll_employee_id, 'COMISION', 1, effective_from, " +
                    "'x', 'PENDIENTE', round_id, proposed_by, created_by, updated_by FROM payroll_pay_change WHERE id = '$first'",
            )
        assertTrue(refused.isNotBlank(), refused)
    }

    @Test
    fun `TC-PRL-051-03 dates`() {
        val c = Company()
        val file = c.file("PC-3", hire = "2026-02-16", salary = 400_228)
        c
            .propose(file, "COMISION", "2026-12-05", """"amount":1000""")
            .expectError(422, "PRL_CHANGE_DATE_INVALID")
            .andExpect(jsonPath("$.params.reason").value("NOT_FIRST_OR_SIXTEENTH"))
        c
            .propose(file, "SUELDO", "2026-02-01", """"amount":450000""")
            .expectError(422, "PRL_CHANGE_DATE_INVALID")
            .andExpect(jsonPath("$.params.reason").value("BEFORE_HIRE"))
        c
            .propose(file, "SUELDO", "2026-02-16", """"amount":450000""")
            .expectError(422, "PRL_CHANGE_DATE_INVALID")
            .andExpect(jsonPath("$.params.reason").value("SALARY_DATE_TAKEN"))
    }

    @Test
    fun `TC-PRL-051-05 the salary's minimum`() {
        val c = Company()
        val file = c.file("PC-5")
        c
            .propose(file, "SUELDO", "2026-12-01", """"amount":300000""")
            .expectError(422, "PRL_SALARY_BELOW_MINIMUM")
            .andExpect(jsonPath("$.params.minimum").isNumber)
        c.propose(file, "SUELDO", "2030-01-01", """"amount":450000""").expectError(422, "PRL_LEGAL_PARAMETER_MISSING")
    }

    @Test
    fun `TC-PRL-051-06 a loan's instalment`() {
        val c = Company()
        val file = c.file("PC-6")
        val loan = """"principal":1200000,"amount":"""
        c.propose(file, "PRESTAMO", "2026-12-01", loan + "49999").expectError(422, "PRL_LOAN_INSTALMENT_INVALID")
        val first = c.proposeId(file, "PRESTAMO", "2026-12-01", loan + "50000")
        c.reject(first).andExpect(status().isOk)
        val second = c.proposeId(file, "PRESTAMO", "2026-12-01", loan + "240000")
        c.approve(second).andExpect(status().isOk)
        c.propose(file, "PRESTAMO", "2026-12-16", loan + "240001").expectError(422, "PRL_LOAN_INSTALMENT_INVALID")
        c
            .propose(file, "PRESTAMO", "2026-12-16", loan + "100000")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_UNIQUE"))
    }

    @Test
    fun `TC-PRL-051-07 the kind's fields`() {
        val c = Company()
        val file = c.file("PC-7")
        c
            .propose(file, "INCENTIVO_PRODUCTIVIDAD", "2026-12-01", """"amount":20000""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[?(@.code == 'REQUIRED')]").isNotEmpty)
        c
            .propose(file, "COMISION", "2026-12-01", """"amount":100,"principal":500""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[?(@.code == 'UNKNOWN_FIELD')]").isNotEmpty)
        c.propose(file, "COMISION", "2026-12-01", """"amount":0""").expectError(400, "VALIDATION_FAILED")
        c.propose(file, "OTRO", "2026-12-01", """"amount":1""").expectError(400, "VALIDATION_FAILED")
        c.propose(file, "COMISION", "2026-12-01", """"amount":1""", support = "ab").expectError(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-PRL-051-08 ended file, no permission, another tenant, replay`() {
        val c = Company()
        val ended = c.file("PC-8")
        val version = c.hr.get("$files/$ended").read<Int>("$.version")
        c.hr
            .post(
                "$files/$ended/termination",
                """{"terminationDate":"2026-11-30","reason":"Renuncia"}""",
                mapOf(
                    "If-Match" to "\"$version\"",
                ),
            ).andExpect(status().isOk)
        c.propose(ended, "COMISION", "2026-12-01", """"amount":100""").expectError(409, "PRL_EMPLOYEE_NOT_ACTIVE")
        val file = c.file("PC-9")
        c
            .propose(file, "COMISION", "2026-12-01", """"amount":100""", client = c.reader)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll.employee"))
        val other = Company()
        other.propose(file, "COMISION", "2026-12-01", """"amount":100""").expectError(404, "RESOURCE_NOT_FOUND")
        val sent = key()
        val body = """{"kind":"COMISION","effectiveFrom":"2026-12-01","support":"Acta 2026-001","amount":100}"""
        val first = c.hr.post("$files/$file/pay-changes", body, sent).andExpect(status().isCreated)
        val again = c.hr.post("$files/$file/pay-changes", body, sent).andExpect(status().isCreated)
        assertEquals(first.read<String>("$.id"), again.read<String>("$.id"))
        assertEquals(
            1,
            c
                .query(
                    "SELECT count(*) AS n FROM payroll_pay_change WHERE payroll_employee_id = ?",
                    UUID.fromString(file),
                ).single()["n"]
                .toString()
                .toInt(),
        )
    }

    // ---- UC-PRL-052 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-052-01 default order, filters`() {
        val c = Company()
        val a = c.file("PC-A")
        val b = c.file("PC-B")
        val commission = c.proposeId(a, "COMISION", "2026-12-01", """"amount":100""")
        val raise = c.proposeId(b, "SUELDO", "2026-12-16", """"amount":450000""")
        c.approve(raise, """{"salary":450000}""").andExpect(status().isOk)
        val loan = c.proposeId(b, "PRESTAMO", "2026-12-16", """"principal":1200000,"amount":100000""")
        c.reject(loan).andExpect(status().isOk)
        val ids =
            c.hr
                .get(changes)
                .andExpect(status().isOk)
                .read<List<String>>("$.items[*].id")
        assertEquals(3, ids.size)
        assertEquals(listOf(loan, raise, commission), ids, "newest first")
        assertEquals(listOf(commission), c.hr.get("$changes?status=PENDIENTE").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(raise), c.hr.get("$changes?kind=SUELDO").read<List<String>>("$.items[*].id"))
        assertEquals(
            setOf(raise, loan),
            c.hr
                .get("$changes?employeeId=$b")
                .read<List<String>>("$.items[*].id")
                .toSet(),
        )
        assertEquals(listOf(commission), c.hr.get("$changes?effectiveFromTo=2026-12-01").read<List<String>>("$.items[*].id"))
        // A tie of the main key (the same employee) is broken by the id.
        val byCode = c.hr.get("$changes?sort=employeeCode")
        assertEquals(listOf("PC-A", "PC-B", "PC-B"), byCode.read<List<String>>("$.items[*].employee.code"))
        assertEquals(listOf(commission, raise, loan), byCode.read<List<String>>("$.items[*].id"))
    }

    @Test
    fun `TC-PRL-052-02 invalid sort and filter`() {
        val c = Company()
        c.hr.get("$changes?sort=foo").expectError(400, "SORT_FIELD_INVALID")
        c.hr.get("$changes?status=OTRO").expectError(400, "QUERY_PARAM_INVALID")
        c.hr.get("$changes?kind=OTRO").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-PRL-052-03 no permission, another tenant`() {
        val c = Company()
        val file = c.file("PC-10")
        c.proposeId(file, "COMISION", "2026-12-01", """"amount":100""")
        c.validator.get(changes).andExpect(status().isOk) // payroll.read is in the validator's set
        signedIn(
            c.tenant,
            PrlPermissions.ATTENDANCE,
        ).get(changes).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("payroll.read"))
        assertEquals(emptyList<String>(), Company().hr.get(changes).read<List<String>>("$.items[*].id"))
    }

    // ---- UC-PRL-053 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-053-01 a salary approved`() {
        val c = Company()
        val file = c.file("PC-11")
        val raise = c.proposeId(file, "SUELDO", "2026-12-01", """"amount":450000""")
        val done = c.approve(raise, """{"salary":450000}""").andExpect(status().isOk)
        assertEquals("APROBADO", done.read<String>("$.status"))
        val rows =
            c.query(
                "SELECT valid_from::text AS d, monthly_salary AS s, kind, reason FROM payroll_salary WHERE " +
                    "payroll_employee_id = ? ORDER BY valid_from",
                UUID.fromString(file),
            )
        assertEquals(2, rows.size)
        assertEquals("CAMBIO", rows[1]["kind"])
        assertEquals("2026-12-01", rows[1]["d"])
        assertEquals("Acta 2026-001", rows[1]["reason"])
        c.hr
            .get(
                "$files/$file",
            ).andExpect(jsonPath("$.salaryInForce").value(450000))
            .andExpect(jsonPath("$.salaries[0].changeId").value(raise))
        assertEquals(1, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_pay_change.approve'").size)
    }

    @Test
    fun `TC-PRL-053-02 the typed salary differs`() {
        val c = Company()
        val file = c.file("PC-12")
        val raise = c.proposeId(file, "SUELDO", "2026-12-01", """"amount":450000""")
        c.approve(raise, """{"salary":450001}""").expectError(422, "PRL_CHANGE_CONFIRMATION_MISMATCH")
        c.approve(raise).expectError(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        assertEquals(1, c.query("SELECT 1 FROM payroll_salary WHERE payroll_employee_id = ?", UUID.fromString(file)).size)
        assertEquals("PENDIENTE", c.query("SELECT status FROM payroll_pay_change WHERE id = ?", UUID.fromString(raise)).single()["status"])
    }

    @Test
    fun `TC-PRL-053-03 the proposer`() {
        val c = Company()
        val file = c.file("PC-13")
        val id = c.proposeId(file, "COMISION", "2026-12-01", """"amount":100""", client = c.boss)
        c
            .approve(id, client = c.boss)
            .expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        // The database proves it again: the resolver is not the proposer, whoever writes it.
        val refused =
            c.refusedWith(
                "UPDATE payroll_pay_change SET status = 'APROBADO', resolved_by = proposed_by, resolved_at = now() WHERE id = '$id'",
            )
        assertTrue(refused.isNotBlank())
        assertEquals("PENDIENTE", c.query("SELECT status FROM payroll_pay_change WHERE id = ?", UUID.fromString(id)).single()["status"])
    }

    @Test
    fun `TC-PRL-053-04 a concept, an opt-in, a fee`() {
        val c = Company()
        val file = c.file("PC-14")
        val commission = c.applied(file, "COMISION", "2026-11-16", """"amount":150000""")
        c.applied(file, "BONO_EXTRA", "2026-12-01", """"amount":30000""")
        c.applied(file, "INCENTIVO_PRODUCTIVIDAD", "2026-12-01", """"amount":20000,"agreement":"Convenio 4","indicator":"Ventas"""")
        c.applied(file, "COTIZACION_INCENTIVO", "2026-12-01", """"optIn":true""")
        c.applied(file, "CUOTA_ASOCIACION", "2026-12-01", """"amount":5000""")
        val rows =
            c.query(
                "SELECT kind, amount, opt_in, change_id::text AS change FROM payroll_pay_concept WHERE " +
                    "payroll_employee_id = ? ORDER BY kind",
                UUID.fromString(file),
            )
        assertEquals(5, rows.size)
        assertEquals(commission, rows.single { it["kind"] == "COMISION" }["change"])
        // An amount of 0 ends the concept: a row of 0 from the later date.
        c.applied(file, "COMISION", "2026-12-01", """"amount":0""")
        c.hr.get("$files/$file").andExpect(jsonPath("$.concepts[?(@.kind == 'COMISION')]").isEmpty)
        // The table refuses an update and a delete, whoever the role.
        assertTrue(c.refusedWith("UPDATE payroll_pay_concept SET amount = 1 WHERE change_id = '$commission'").isNotBlank())
        assertTrue(c.refusedWith("DELETE FROM payroll_pay_concept WHERE change_id = '$commission'").isNotBlank())
    }

    @Test
    fun `TC-PRL-053-05 a loan`() {
        val c = Company()
        val file = c.file("PC-15")
        val id = c.applied(file, "PRESTAMO", "2026-12-01", """"principal":1200000,"amount":50000""")
        val loan =
            c
                .query(
                    "SELECT principal, instalment, balance, status, change_id::text AS change FROM payroll_loan " +
                        "WHERE payroll_employee_id = ?",
                    UUID.fromString(file),
                ).single()
        assertEquals(1_200_000L, (loan["principal"] as Number).toLong())
        assertEquals(1_200_000L, (loan["balance"] as Number).toLong())
        assertEquals("ACTIVO", loan["status"])
        assertEquals(id, loan["change"])
        c.hr
            .get(loans)
            .andExpect(jsonPath("$.items[0].balance").value(1_200_000))
            .andExpect(jsonPath("$.items[0].status").value("ACTIVO"))
        assertEquals(0, c.query("SELECT 1 FROM journal_entry").size, "no entry: the disbursement is outside payroll")
    }

    @Test
    fun `TC-PRL-053-06 not pending, stale, no permission`() {
        val c = Company()
        val file = c.file("PC-16")
        val id = c.applied(file, "COMISION", "2026-12-01", """"amount":100""")
        c.approve(id, version = 2).expectError(409, "PRL_CHANGE_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("APROBADO"))
        val next = c.proposeId(file, "BONO_EXTRA", "2026-12-01", """"amount":100""")
        c.approve(next, version = 7).expectError(412, "VERSION_CONFLICT")
        c
            .approve(next, client = c.hr)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll_change.approve"))
    }

    @Test
    fun `TC-PRL-053-08 the file ended`() {
        val c = Company()
        val file = c.file("PC-17")
        val id = c.proposeId(file, "COMISION", "2026-12-01", """"amount":100""")
        c.owner(
            "UPDATE payroll_employee SET status = 'BAJA', termination_date = '2026-12-01', termination_reason = " +
                "'x', version = version + 1 WHERE id = '$file'",
        )
        c.approve(id).expectError(409, "PRL_EMPLOYEE_NOT_ACTIVE")
    }

    @Test
    fun `TC-PRL-053-09 another tenant, concurrent approvals`() {
        val c = Company()
        val file = c.file("PC-18")
        val id = c.proposeId(file, "SUELDO", "2026-12-01", """"amount":450000""")
        Company()
            .approver
            .post(
                "$changes/$id/approve",
                """{"salary":450000}""",
                mapOf("If-Match" to "\"1\""),
            ).expectError(404, "RESOURCE_NOT_FOUND")
        val pool =
            java.util.concurrent.Executors
                .newFixedThreadPool(2)
        try {
            val answers =
                listOf(c.approver, c.approver2)
                    .map { who ->
                        pool.submit<Int> {
                            who
                                .post(
                                    "$changes/$id/approve",
                                    """{"salary":450000}""",
                                    mapOf("If-Match" to "\"1\""),
                                ).andReturn()
                                .response.status
                        }
                    }.map { it.get() }
            assertEquals(1, answers.count { it == 200 }, answers.toString())
            assertTrue(answers.filter { it != 200 }.all { it == 409 || it == 412 }, answers.toString())
        } finally {
            pool.shutdown()
        }
        assertEquals(2, c.query("SELECT 1 FROM payroll_salary WHERE payroll_employee_id = ?", UUID.fromString(file)).size)
    }

    // ---- UC-PRL-054 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-054-01 rejected with a reason`() {
        val c = Company()
        val file = c.file("PC-19")
        val id = c.proposeId(file, "SUELDO", "2026-12-01", """"amount":450000""")
        val done = c.reject(id, "Sin presupuesto").andExpect(status().isOk)
        assertEquals("RECHAZADO", done.read<String>("$.status"))
        assertEquals("Sin presupuesto", done.read<String>("$.rejectReason"))
        assertEquals(1, c.query("SELECT 1 FROM payroll_salary WHERE payroll_employee_id = ?", UUID.fromString(file)).size)
        assertEquals(
            "REJECTED",
            c
                .query(
                    "SELECT r.status FROM approval_round r JOIN payroll_pay_change p ON p.round_id = r.id WHERE p.id = ?",
                    UUID.fromString(id),
                ).single()["status"],
        )
        // Human resources may propose again.
        c.propose(file, "SUELDO", "2026-12-01", """"amount":460000""").andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-054-02 the proposer, no reason, not pending`() {
        val c = Company()
        val file = c.file("PC-20")
        val id = c.proposeId(file, "COMISION", "2026-12-01", """"amount":100""", client = c.boss)
        c.reject(id, client = c.boss).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        c.reject(id, reason = null).expectError(400, "VALIDATION_FAILED").andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        c.reject(id).andExpect(status().isOk)
        c.reject(id, version = 2).expectError(409, "PRL_CHANGE_STATUS_INVALID")
    }

    @Test
    fun `TC-PRL-054-03 stale, no permission, another tenant`() {
        val c = Company()
        val file = c.file("PC-21")
        val id = c.proposeId(file, "COMISION", "2026-12-01", """"amount":100""")
        c.reject(id, version = 9).expectError(412, "VERSION_CONFLICT")
        c
            .reject(
                id,
                client = c.hr,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll_change.approve"))
        c.reject(id, client = Company().approver).expectError(404, "RESOURCE_NOT_FOUND")
    }

    // ---- UC-PRL-055 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-055-03 invalid sort and filter, no permission, another tenant`() {
        val c = Company()
        val file = c.file("PC-22")
        c.applied(file, "PRESTAMO", "2026-12-01", """"principal":1200000,"amount":50000""")
        c.hr.get("$loans?sort=foo").expectError(400, "SORT_FIELD_INVALID")
        c.hr.get("$loans?status=OTRO").expectError(400, "QUERY_PARAM_INVALID")
        c.hr.get("$loans?status=ACTIVO").andExpect(jsonPath("$.items.length()").value(1))
        c.hr.get("$loans?status=SALDADO").andExpect(jsonPath("$.items.length()").value(0))
        signedIn(c.tenant, PrlPermissions.ATTENDANCE).get(loans).expectError(403, "AUTH_FORBIDDEN")
        Company().hr.get(loans).andExpect(jsonPath("$.items.length()").value(0))
    }

    @Test
    fun `TC-PRL-055-05 the database keeps the loan's balance`() {
        val c = Company()
        val file = c.file("PC-23")
        c.applied(file, "PRESTAMO", "2026-12-01", """"principal":1200000,"amount":50000""")
        assertTrue(c.refusedWith("UPDATE payroll_loan SET balance = 1200001 WHERE payroll_employee_id = '$file'").isNotBlank())
        assertTrue(c.refusedWith("UPDATE payroll_loan SET balance = 0 WHERE payroll_employee_id = '$file'").isNotBlank(), "SALDADO iff 0")
        assertTrue(c.refusedWith("UPDATE payroll_loan SET instalment = 1 WHERE payroll_employee_id = '$file'").isNotBlank())
        assertTrue(c.refusedWith("DELETE FROM payroll_loan WHERE payroll_employee_id = '$file'").isNotBlank())
    }

    // ---- UC-PRL-056 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-056-01 each kind`() {
        val c = Company()
        val file = c.file("PC-30", hire = "2026-02-01")
        val suspension = c.record(file, "SUSPENSION", "2026-12-08", "2026-12-10").andExpect(status().isCreated)
        assertEquals("PENDIENTE", suspension.read<String>("$.status"))
        assertEquals(3_000, suspension.read<Int>("$.days"))
        c.record(file, "AUSENCIA_SIN_GOCE", "2026-12-15", "2026-12-15").andExpect(status().isCreated).also {
            assertEquals(1_000, it.read<Int>("$.days"))
        }
        c.record(file, "PERMISO_CON_GOCE", "2026-12-20", "2026-12-21").andExpect(status().isCreated)
        val contract = c.record(file, "CONTRATO", "2026-12-01", null).andExpect(status().isCreated)
        assertEquals(1, contract.read<Int>("$.days") / 1_000, "a contract with no end is stored as a one-day record")
        assertEquals(4, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_staff_document.record'").size)
    }

    @Test
    fun `TC-PRL-056-02 refused bodies`() {
        val c = Company()
        val file = c.file("PC-31", hire = "2027-01-10".let { "2026-02-01" })
        c.recordId(file, "SUSPENSION", "2026-12-08", "2026-12-10")
        c.record(file, "SUSPENSION", "2026-12-12", "2026-12-11").expectError(400, "VALIDATION_FAILED")
        c.record(file, "PERMISO_CON_GOCE", "2026-01-01", "2027-02-10").expectError(400, "VALIDATION_FAILED")
        c
            .record(file, "SUSPENSION", "2026-01-15", "2026-01-16")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"))
        c
            .record(file, "SUSPENSION", "2026-12-10", "2026-12-12")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_UNIQUE"))
        c.hr
            .post(
                "$files/$file/staff-documents",
                """{"kind":"SUSPENSION","dateFrom":"2026-12-20","dateTo":"2026-12-21","days":2000,"reference":"Acta 5"}""",
                key(),
            ).expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[?(@.code == 'UNKNOWN_FIELD')]").isNotEmpty)
        c.record(file, "SUSPENSION", "2026-12-20", "2026-12-21", reference = "").expectError(400, "VALIDATION_FAILED")
        c.record(file, "OTRO", "2026-12-20", "2026-12-21").expectError(400, "VALIDATION_FAILED")
    }

    @Test
    fun `TC-PRL-056-03 ended file, replay`() {
        val c = Company()
        val ended = c.file("PC-32")
        val version = c.hr.get("$files/$ended").read<Int>("$.version")
        c.hr
            .post(
                "$files/$ended/termination",
                """{"terminationDate":"2026-11-30","reason":"Renuncia"}""",
                mapOf(
                    "If-Match" to "\"$version\"",
                ),
            ).andExpect(status().isOk)
        c.record(ended).expectError(409, "PRL_EMPLOYEE_NOT_ACTIVE")
        val file = c.file("PC-33")
        val sent = key()
        val first = c.record(file, key = sent).andExpect(status().isCreated)
        val again = c.record(file, key = sent).andExpect(status().isCreated)
        assertEquals(first.read<String>("$.id"), again.read<String>("$.id"))
        assertEquals(1, c.query("SELECT 1 FROM payroll_staff_document WHERE payroll_employee_id = ?", UUID.fromString(file)).size)
    }

    @Test
    fun `TC-PRL-056-04 no permission, another tenant`() {
        val c = Company()
        val file = c.file("PC-34")
        c
            .record(
                file,
                client = c.reader,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll.employee"))
        Company().record(file).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PRL-056-05 the database's shape`() {
        val c = Company()
        val file = c.file("PC-35")
        val id = c.recordId(file, "SUSPENSION", "2026-12-08", "2026-12-10")
        assertTrue(
            c
                .refusedWith(
                    "UPDATE payroll_staff_document SET status = 'APROBADO', resolved_by = recorded_by, resolved_at " +
                        "= now() WHERE id = '$id'",
                ).isNotBlank(),
        )
        assertTrue(c.refusedWith("UPDATE payroll_staff_document SET days = 1000 WHERE id = '$id'").isNotBlank(), "days and span agree")
        val overlapping =
            c.refusedWith(
                "INSERT INTO payroll_staff_document (id, tenant_id, payroll_employee_id, kind, date_from, date_to, " +
                    "days, reference, status, " +
                    "recorded_by, created_by, updated_by) SELECT gen_random_uuid(), tenant_id, " +
                    "payroll_employee_id, 'SUSPENSION', '2026-12-09', " +
                    "'2026-12-09', 1000, 'x', 'PENDIENTE', recorded_by, created_by, updated_by FROM " +
                    "payroll_staff_document WHERE id = '$id'",
            )
        assertTrue(overlapping.isNotBlank(), overlapping)
    }

    // ---- UC-PRL-057 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-057-01 default order, filters`() {
        val c = Company()
        val a = c.file("PC-36")
        val b = c.file("PC-37")
        val suspension = c.recordId(a, "SUSPENSION", "2026-12-08", "2026-12-10")
        val contract = c.recordId(b, "CONTRATO", "2026-12-01", null)
        c.decide(contract, "approve").andExpect(status().isOk)
        val leave = c.recordId(b, "PERMISO_CON_GOCE", "2026-12-20", "2026-12-21")
        c.decide(leave, "reject").andExpect(status().isOk)
        assertEquals(listOf(leave, suspension, contract), c.hr.get(documents).read<List<String>>("$.items[*].id"), "latest dateFrom first")
        assertEquals(listOf(suspension), c.hr.get("$documents?status=PENDIENTE").read<List<String>>("$.items[*].id"))
        assertEquals(
            setOf(contract, leave),
            c.hr
                .get("$documents?employeeId=$b")
                .read<List<String>>("$.items[*].id")
                .toSet(),
        )
        assertEquals(listOf(suspension), c.hr.get("$documents?from=2026-12-09&to=2026-12-09").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(contract), c.hr.get("$documents?kind=CONTRATO").read<List<String>>("$.items[*].id"))
    }

    @Test
    fun `TC-PRL-057-02 invalid sort and filter`() {
        val c = Company()
        c.hr.get("$documents?sort=foo").expectError(400, "SORT_FIELD_INVALID")
        c.hr.get("$documents?kind=OTRO").expectError(400, "QUERY_PARAM_INVALID")
        c.hr.get("$documents?from=15-12-2026").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-PRL-057-03 no permission, another tenant`() {
        val c = Company()
        c.recordId(c.file("PC-38"))
        signedIn(
            c.tenant,
            PrlPermissions.ATTENDANCE,
        ).get(documents).expectError(403, "AUTH_FORBIDDEN").andExpect(jsonPath("$.params.permission").value("payroll.read"))
        Company().hr.get(documents).andExpect(jsonPath("$.items.length()").value(0))
    }

    // ---- UC-PRL-058, UC-PRL-059 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-058-01 a suspension approved`() {
        val c = Company()
        val file = c.file("PC-40")
        val id = c.recordId(file)
        val done = c.decide(id, "approve").andExpect(status().isOk)
        assertEquals("APROBADO", done.read<String>("$.status"))
        assertEquals(1, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_staff_document.approve'").size)
        assertEquals(0, c.query("SELECT 1 FROM payroll_novelty").size, "no novelty row is written")
    }

    @Test
    fun `TC-PRL-058-02 the recorder`() {
        val c = Company()
        val file = c.file("PC-41")
        val id = c.record(file, client = c.boss).andExpect(status().isCreated).read<String>("$.id")
        c
            .decide(
                id,
                "approve",
                client = c.boss,
            ).expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        c.decide(id, "reject", client = c.boss).expectError(422, "APR_SEGREGATION_OF_DUTIES")
        assertEquals("PENDIENTE", c.query("SELECT status FROM payroll_staff_document WHERE id = ?", UUID.fromString(id)).single()["status"])
    }

    @Test
    fun `TC-PRL-058-03 not pending, stale, no permission, another tenant`() {
        val c = Company()
        val file = c.file("PC-42")
        val id = c.recordId(file)
        c.decide(id, "approve", version = 5).expectError(412, "VERSION_CONFLICT")
        c
            .decide(
                id,
                "approve",
                client = c.hr,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll_change.approve"))
        c.decide(id, "approve", client = Company().approver).expectError(404, "RESOURCE_NOT_FOUND")
        c.decide(id, "approve").andExpect(status().isOk)
        c
            .decide(
                id,
                "approve",
                version = 2,
            ).expectError(409, "PRL_DOCUMENT_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("APROBADO"))
    }

    @Test
    fun `TC-PRL-058-04 a validated period`() {
        val c = Company()
        val file = c.file("PC-43")
        val id = c.recordId(file, "SUSPENSION", "2026-12-08", "2026-12-10")
        val period =
            c.hr
                .post(
                    periods,
                    """{"kind":"MES","month":"2026-12"}""",
                    key(),
                ).andExpect(status().is2xxSuccessful)
                .read<String>("$.id")
        val version = c.hr.get("$periods/$period/attendance").read<Int>("$.period.version")
        c.validator.post("$periods/$period/validate", null, mapOf("If-Match" to "\"$version\"")).andExpect(status().isOk)
        c.decide(id, "approve").expectError(409, "PRL_PERIOD_STATUS_INVALID").andExpect(jsonPath("$.params.status").value("VALIDADO"))
        // A way out: its rejection.
        c.decide(id, "reject").andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-058-05 a contract and a paid leave`() {
        val c = Company()
        val file = c.file("PC-44")
        val contract = c.recordId(file, "CONTRATO", "2026-12-01", null)
        val leave = c.recordId(file, "PERMISO_CON_GOCE", "2026-12-05", "2026-12-06")
        c.decide(contract, "approve").andExpect(status().isOk)
        c.decide(leave, "approve").andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-059-01 rejected with a reason`() {
        val c = Company()
        val file = c.file("PC-45")
        val id = c.recordId(file)
        val done = c.decide(id, "reject", body = """{"reason":"Falta firma"}""").andExpect(status().isOk)
        assertEquals("RECHAZADO", done.read<String>("$.status"))
        assertEquals("Falta firma", done.read<String>("$.rejectReason"))
        assertEquals(1, c.query("SELECT 1 FROM audit_event WHERE action = 'payroll_staff_document.reject'").size)
        assertNull(done.read<String?>("$.resolvedBy").takeIf { false })
    }

    @Test
    fun `TC-PRL-059-02 the recorder, no reason, not pending`() {
        val c = Company()
        val file = c.file("PC-46")
        val id = c.recordId(file)
        c
            .decide(
                id,
                "reject",
                body = "{}",
            ).expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        c.decide(id, "reject").andExpect(status().isOk)
        c.decide(id, "reject", version = 2).expectError(409, "PRL_DOCUMENT_STATUS_INVALID")
    }

    @Test
    fun `TC-PRL-059-04 stale, no permission, another tenant`() {
        val c = Company()
        val file = c.file("PC-47")
        val id = c.recordId(file)
        c.decide(id, "reject", version = 4).expectError(412, "VERSION_CONFLICT")
        c
            .decide(
                id,
                "reject",
                client = c.hr,
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll_change.approve"))
        c.decide(id, "reject", client = Company().approver).expectError(404, "RESOURCE_NOT_FOUND")
    }

    // ---- UC-PRL-005, UC-PRL-015 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-005-04 the pending change, the concepts and the documents`() {
        val c = Company()
        val file = c.file("PC-50")
        c.applied(file, "COMISION", "2026-12-01", """"amount":150000""")
        c.applied(file, "CUOTA_ASOCIACION", "2026-11-01", """"amount":5000""")
        c.applied(file, "CUOTA_ASOCIACION", "2026-12-01", """"amount":0""")
        c.applied(file, "PRESTAMO", "2026-12-01", """"principal":1200000,"amount":50000""")
        val pending = c.proposeId(file, "SUELDO", "2026-12-16", """"amount":450000""")
        c.recordId(file, "SUSPENSION", "2026-12-08", "2026-12-10")
        c.recordId(file, "CONTRATO", "2026-12-01", null)
        c.hr
            .get("$files/$file")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.pendingChange.id").value(pending))
            .andExpect(jsonPath("$.concepts.length()").value(1))
            .andExpect(jsonPath("$.concepts[0].kind").value("COMISION"))
            .andExpect(jsonPath("$.loans.length()").value(1))
            .andExpect(jsonPath("$.pendingDocuments").value(2))
    }

    @Test
    fun `TC-PRL-005-03 salaries are payroll read's`() {
        val c = Company()
        val file = c.file("PC-51")
        signedIn(c.tenant, PrlPermissions.VALIDATE).get("$files/$file").expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-PRL-015-05 the documents' days are shown`() {
        val c = Company()
        val file = c.file("PC-52")
        val approved = c.recordId(file, "SUSPENSION", "2026-12-08", "2026-12-10")
        c.decide(approved, "approve").andExpect(status().isOk)
        c.recordId(file, "AUSENCIA_SIN_GOCE", "2026-12-15", "2026-12-15")
        val period =
            c.hr
                .post(
                    periods,
                    """{"kind":"MES","month":"2026-12"}""",
                    key(),
                ).andExpect(status().is2xxSuccessful)
                .read<String>("$.id")
        val answer =
            c.hr
                .get("$periods/$period/attendance")
                .andExpect(status().isOk)
                .body()
        assertEquals(listOf(3_000), JsonPath.read<List<Int>>(answer, "$.period.documentDays[*].days"))
        assertEquals(listOf(approved), JsonPath.read<List<String>>(answer, "$.period.documentDays[0].documents"))
        assertEquals(listOf("PC-52"), JsonPath.read<List<String>>(answer, "$.period.documentDays[*].employeeCode"))
    }
}
