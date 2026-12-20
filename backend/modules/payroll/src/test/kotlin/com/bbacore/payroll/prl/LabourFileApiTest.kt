package com.bbacore.payroll.prl

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.UUID

/**
 * UC-PRL-003..005, UC-PRL-009: the labour files and their salaries (BR-PRL-019, BR-PRL-020, BR-PRL-017, BR-PRL-038). Every person
 * here is invented. The clock is pinned inside 2026, the year the minimum wages are loaded for.
 */
class LabourFileApiTest : AbstractApiTest() {
    private val path = "/api/v1/payroll/employees"

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-07-01T18:00:00Z"))
    }

    private var cuis = 2_000_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

    /** A company with its human resources (files and the employee partners) and a branch. */
    private inner class Company(
        val tenant: UUID = TestTenants.create(),
    ) {
        val hr =
            signedIn(
                tenant,
                PrlPermissions.READ,
                PrlPermissions.EMPLOYEE,
                "employee.read",
                "employee.create",
                "employee.block",
            )
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")

        /** A new employee partner (UC-SUP-012), `ACTIVO`; returns its id. */
        fun partner(name: String = "Colaborador demo ${cuis % 10_000}"): String =
            hr
                .post("/api/v1/employees", """{"name":"$name","cui":"${cuis++}"}""", key())
                .andExpect(status().isCreated)
                .read("$.id")

        fun body(
            employeeId: String,
            code: String,
            extra: String = "",
            hire: String = "2026-02-01",
            salary: Long = 400228,
            scheme: String = "TURNOS",
            workCentre: String = "CE1",
        ): String =
            """{"employeeId":"$employeeId","employeeCode":"$code","scheme":"$scheme","position":"Agente de seguridad",""" +
                """"hireDate":"$hire","workCentre":"$workCentre","activity":"NO_AGRICOLA","branchId":"$branch",""" +
                """"monthlySalary":$salary${if (extra.isEmpty()) "" else ",$extra"}}"""

        fun open(
            json: String,
            key: Map<String, String> = key(),
        ): ResultActions = hr.post(path, json, key)

        /** A file opened for a new partner; returns its id. */
        fun file(
            code: String,
            hire: String = "2026-02-01",
            salary: Long = 400228,
            workCentre: String = "CE1",
            extra: String = "",
            name: String = "Colaborador demo $code",
        ): String = open(body(partner(name), code, extra, hire, salary, workCentre = workCentre)).andExpect(status().isCreated).read("$.id")

        fun version(id: String): String = hr.get("$path/$id").read<Int>("$.version").toString()

        fun ifMatch(id: String) = mapOf("If-Match" to "\"${version(id)}\"")

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        /** A raise as the owner role writes it: the approved pay change that normally writes it is UC-PRL-053's own test. */
        fun raise(
            file: String,
            from: String,
            salary: Long,
        ) = TestTenants.asOwner(tenant) {
            it.createStatement().executeUpdate(
                "INSERT INTO payroll_salary (id, tenant_id, payroll_employee_id, valid_from, monthly_salary, kind, reason) VALUES " +
                    "('${UUID.randomUUID()}', '$tenant', '$file', '$from', $salary, 'CAMBIO', 'Ajuste')",
            )
        }
    }

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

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

    // UC-PRL-003

    @Test
    fun `TC-PRL-003-01 opened, then the same request again`() {
        val c = Company()
        val partner = c.partner()
        val json = c.body(partner, "G-0101", """"igssNumber":"1234567890"""")
        val sent = key()
        val id =
            c
                .open(json, sent)
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("ACTIVO"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.frequency").value("QUINCENAL"))
                .andExpect(jsonPath("$.employee.id").value(partner))
                .andExpect(jsonPath("$.salaryInForce").value(400228))
                .andExpect(jsonPath("$.salaries.length()").value(1))
                .andExpect(jsonPath("$.salaries[0].kind").value("INGRESO"))
                .andExpect(jsonPath("$.salaries[0].validFrom").value("2026-02-01"))
                .read<String>("$.id")
        c.open(json, sent).andExpect(status().isCreated).andExpect(jsonPath("$.id").value(id))
        assertEquals(1, c.query("SELECT id FROM payroll_employee").size)
        val events = auditEvents(c.tenant, "payroll_employee.create")
        assertEquals(1, events.size)
        assertTrue(events[0].after!!.contains("\"monthlySalary\": 400228"), events[0].after)
    }

    @Test
    fun `TC-PRL-003-02 every field error`() {
        val c = Company()
        val inactive = TestDimensions.branch(c.tenant, TestDimensions.region(c.tenant, "09"), "0901", active = false)
        val answer =
            c
                .open(
                    """{"employeeId":"${c.partner()}","scheme":"X","position":"Agente","hireDate":"2026-02-01",""" +
                        """"workCentre":"CE1","activity":"NO_AGRICOLA","branchId":"$inactive","restWeekday":8,"monthlySalary":0,"foo":1}""",
                ).expectError(400, "VALIDATION_FAILED")
        val errors = answer.errors()
        assertTrue(("employeeCode" to "REQUIRED") in errors, errors.toString())
        assertTrue(("scheme" to "NOT_ALLOWED_VALUE") in errors, errors.toString())
        assertTrue(("restWeekday" to "OUT_OF_RANGE") in errors, errors.toString())
        assertTrue(("monthlySalary" to "OUT_OF_RANGE") in errors, errors.toString())
        assertTrue(("foo" to "UNKNOWN_FIELD") in errors, errors.toString())
        // The branch is read once the body parses: a second request with a good shape names it.
        c
            .open(c.body(c.partner(), "G-1").replace(c.branch.toString(), inactive.toString()))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("branchId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_INACTIVE"))
        // A guard with a fixed rest weekday.
        c
            .open(c.body(c.partner(), "G-2", """"restWeekday":7"""))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("restWeekday"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
        assertTrue(c.query("SELECT id FROM payroll_employee").isEmpty())
    }

    @Test
    fun `TC-PRL-003-03 inactive partner, file exists, code taken`() {
        val c = Company()
        val inactive = c.partner()
        c.hr
            .post("/api/v1/employees/$inactive/status", """{"status":"INACTIVO","reason":"Retiro"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        c.open(c.body(inactive, "G-9")).expectError(409, "PRL_EMPLOYEE_NOT_ACTIVE").andExpect(jsonPath("$.params.status").value("INACTIVO"))
        val partner = c.partner()
        c.open(c.body(partner, "G-1")).andExpect(status().isCreated)
        c
            .open(
                c.body(partner, "G-3"),
            ).expectError(409, "PRL_EMPLOYEE_FILE_EXISTS")
            .andExpect(jsonPath("$.params.field").value("employeeId"))
        c
            .open(c.body(c.partner(), "G-1"))
            .expectError(409, "PRL_EMPLOYEE_FILE_EXISTS")
            .andExpect(jsonPath("$.params.field").value("employeeCode"))
    }

    @Test
    fun `TC-PRL-003-04 below the minimum, a 2027 hire, an earlier hire`() {
        val c = Company()
        c
            .open(c.body(c.partner(), "G-1", salary = 400227))
            .expectError(422, "PRL_SALARY_BELOW_MINIMUM")
            .andExpect(jsonPath("$.params.minimum").value(400228))
            .andExpect(jsonPath("$.params.key").value("SALARIO_MINIMO_CE1_NO_AGRICOLA"))
        c
            .open(c.body(c.partner(), "G-2", hire = "2027-01-04"))
            .expectError(422, "PRL_LEGAL_PARAMETER_MISSING")
            .andExpect(jsonPath("$.params.key").value("SALARIO_MINIMO_CE1_NO_AGRICOLA"))
            .andExpect(jsonPath("$.params.date").value("2027-01-04"))
        val earlier = c.partner()
        c
            .open(c.body(earlier, "G-3", hire = "2024-03-01"))
            .expectError(422, "PRL_LEGAL_PARAMETER_MISSING")
            .andExpect(jsonPath("$.params.date").value("2024-03-01"))
        c
            .open(c.body(earlier, "G-3", """"salaryFrom":"2026-01-01"""", hire = "2024-03-01"))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.hireDate").value("2024-03-01"))
            .andExpect(jsonPath("$.salaries[0].validFrom").value("2026-01-01"))
            // T-PRL P4 (BR-PRL-049): two full cycles of 15 000 and four months of the third at 1 250 a month (hired 2024-03-01, today 2026-07-01).
            .andExpect(jsonPath("$.vacation.earned").value(35000))
    }

    private val extra =
        """"address":"Zona 1, Ciudad de Guatemala","phone":"5555-0000","department":"Operaciones","section":"Seguridad",""" +
            """"licenceNumber":"L-123456","birthDate":"1990-05-17","gender":"F","nationality":"Guatemalteca""""

    @Test
    fun `TC-PRL-003-10 the extra fields`() {
        val c = Company()
        val full =
            c
                .open(c.body(c.partner(), "G-1", extra))
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.address").value("Zona 1, Ciudad de Guatemala"))
                .andExpect(jsonPath("$.phone").value("5555-0000"))
                .andExpect(jsonPath("$.department").value("Operaciones"))
                .andExpect(jsonPath("$.section").value("Seguridad"))
                .andExpect(jsonPath("$.licenceNumber").value("L-123456"))
                .andExpect(jsonPath("$.birthDate").value("1990-05-17"))
                .andExpect(jsonPath("$.gender").value("F"))
                .andExpect(jsonPath("$.nationality").value("Guatemalteca"))
        assertTrue(full.read<String>("$.id").isNotBlank())
        c
            .open(c.body(c.partner(), "G-2"))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.address").doesNotExist())
            .andExpect(jsonPath("$.birthDate").doesNotExist())
        val sameDay = c.open(c.body(c.partner(), "G-3", """"birthDate":"2026-02-01"""")).expectError(400, "VALIDATION_FAILED")
        assertEquals(setOf("birthDate" to "OUT_OF_RANGE"), sameDay.errors())
        assertEquals(
            setOf("birthDate" to "OUT_OF_RANGE"),
            c.open(c.body(c.partner(), "G-4", """"birthDate":"1899-12-31"""")).expectError(400, "VALIDATION_FAILED").errors(),
        )
        assertEquals(
            setOf("address" to "TOO_LONG"),
            c.open(c.body(c.partner(), "G-5", """"address":"${"a".repeat(201)}"""")).expectError(400, "VALIDATION_FAILED").errors(),
        )
        assertEquals(
            setOf("phone" to "INVALID_FORMAT"),
            c.open(c.body(c.partner(), "G-6", """"phone":"55\u00075"""")).expectError(400, "VALIDATION_FAILED").errors(),
        )
        assertTrue(auditEvents(c.tenant, "payroll_employee.create").first().after!!.contains("Operaciones"))
    }

    @Test
    fun `TC-PRL-003-11 the database keeps the extra fields`() {
        val c = Company()
        val file = c.file("G-1", hire = "2026-02-01")

        fun refused(set: String): String =
            (
                runCatching {
                    TestTenants.asOwner(c.tenant) {
                        it.createStatement().executeUpdate("UPDATE payroll_employee SET $set, version = version + 1 WHERE id = '$file'")
                    }
                }.exceptionOrNull() as java.sql.SQLException?
            )?.message ?: error("not refused: $set")
        assertTrue(refused("birth_date = DATE '2026-03-02'").contains("payroll_employee_birth_hire_ck"), "born after the hire date")
        assertTrue(refused("birth_date = DATE '2026-02-01'").contains("payroll_employee_birth_hire_ck"), "born on the hire date")
        assertTrue(refused("department = ''").contains("payroll_employee_department_ck"), "an empty department")
        assertTrue(refused("nationality = repeat('x', 61)").contains("payroll_employee_nationality_ck"), "61 characters")
        // The same columns accept what the guards allow.
        TestTenants.asOwner(c.tenant) {
            it.createStatement().executeUpdate(
                "UPDATE payroll_employee SET birth_date = DATE '2000-01-01', department = 'Operaciones', nationality = repeat('x', 60), " +
                    "version = version + 1 WHERE id = '$file'",
            )
        }
    }

    private val v338 =
        """"overtimeAllowed":true,"productivityAllowed":true,"isrMethod":"OPERADOR","givenNames":"Empleado","surnames":"Demo Uno",""" +
            """"licenceStatus":"SI","licenceNumber":"L-1""""

    @Test
    fun `TC-PRL-003-12 the contract permissions, the ISR method, the names and the licence status`() {
        val c = Company()
        c
            .open(c.body(c.partner(), "G-1", v338))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.overtimeAllowed").value(true))
            .andExpect(jsonPath("$.productivityAllowed").value(true))
            .andExpect(jsonPath("$.isrMethod").value("OPERADOR"))
            .andExpect(jsonPath("$.givenNames").value("Empleado"))
            .andExpect(jsonPath("$.surnames").value("Demo Uno"))
            .andExpect(jsonPath("$.licenceStatus").value("SI"))
        // Nothing sent: both permissions off, the system's ISR projection, no names and no licence status.
        c
            .open(c.body(c.partner(), "G-2"))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.overtimeAllowed").value(false))
            .andExpect(jsonPath("$.productivityAllowed").value(false))
            .andExpect(jsonPath("$.isrMethod").value("AUTOMATICO"))
            .andExpect(jsonPath("$.givenNames").doesNotExist())
            .andExpect(jsonPath("$.surnames").doesNotExist())
            .andExpect(jsonPath("$.licenceStatus").doesNotExist())
        assertEquals(
            setOf("surnames" to "REQUIRED"),
            c.open(c.body(c.partner(), "G-3", """"givenNames":"Empleado"""")).expectError(400, "VALIDATION_FAILED").errors(),
        )
        assertEquals(
            setOf("givenNames" to "REQUIRED"),
            c.open(c.body(c.partner(), "G-4", """"surnames":"Demo"""")).expectError(400, "VALIDATION_FAILED").errors(),
        )
        assertEquals(
            setOf("licenceStatus" to "NOT_ALLOWED_VALUE"),
            c
                .open(c.body(c.partner(), "G-5", """"licenceStatus":"NO","licenceNumber":"L-9""""))
                .expectError(400, "VALIDATION_FAILED")
                .errors(),
        )
        assertEquals(
            setOf("isrMethod" to "NOT_ALLOWED_VALUE", "licenceStatus" to "NOT_ALLOWED_VALUE", "overtimeAllowed" to "INVALID_FORMAT"),
            c
                .open(c.body(c.partner(), "G-6", """"isrMethod":"MANUAL","licenceStatus":"TAL VEZ","overtimeAllowed":"si""""))
                .expectError(400, "VALIDATION_FAILED")
                .errors(),
        )
        assertEquals(
            setOf("givenNames" to "TOO_LONG"),
            c
                .open(c.body(c.partner(), "G-7", """"givenNames":"${"a".repeat(121)}","surnames":"Demo""""))
                .expectError(400, "VALIDATION_FAILED")
                .errors(),
        )
        assertEquals(2, c.query("SELECT id FROM payroll_employee").size)
        assertTrue(auditEvents(c.tenant, "payroll_employee.create").any { it.after!!.contains("OPERADOR") })
    }

    @Test
    fun `TC-PRL-003-13 the database keeps the V338 fields`() {
        val c = Company()
        val file = c.file("G-1")

        fun refused(set: String): String =
            (
                runCatching {
                    TestTenants.asOwner(c.tenant) {
                        it.createStatement().executeUpdate("UPDATE payroll_employee SET $set, version = version + 1 WHERE id = '$file'")
                    }
                }.exceptionOrNull() as java.sql.SQLException?
            )?.message ?: error("not refused: $set")
        assertTrue(refused("given_names = 'Ana'").contains("payroll_employee_names_ck"), "a lone given name")
        assertTrue(refused("isr_method = 'MANUAL'").contains("payroll_employee_isr_method_ck"), "an unknown method")
        assertTrue(refused("licence_status = 'X'").contains("payroll_employee_licence_status_ck"), "an unknown status")
        assertTrue(
            refused("licence_status = 'NO', licence_number = 'L-1'").contains("payroll_employee_licence_status_number_ck"),
            "a licence number with the status NO",
        )
        assertTrue(refused("surnames = ' x', given_names = 'y'").contains("payroll_employee_surnames_ck"), "surrounding space")
    }

    @Test
    fun `TC-PRL-004-06 the list carries the names`() {
        val c = Company()
        c.file("G-1", extra = """"givenNames":"Empleado","surnames":"Demo Uno"""")
        c.file("G-2")
        c.hr
            .get("$path?sort=employeeCode")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items[0].givenNames").value("Empleado"))
            .andExpect(jsonPath("$.items[0].surnames").value("Demo Uno"))
            .andExpect(jsonPath("$.items[1].givenNames").doesNotExist())
    }

    @Test
    fun `TC-PRL-005-08 the file shows the V338 fields`() {
        val c = Company()
        val id = c.file("G-1", extra = v338)
        c.hr
            .get("$path/$id")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.overtimeAllowed").value(true))
            .andExpect(jsonPath("$.productivityAllowed").value(true))
            .andExpect(jsonPath("$.isrMethod").value("OPERADOR"))
            .andExpect(jsonPath("$.givenNames").value("Empleado"))
            .andExpect(jsonPath("$.licenceStatus").value("SI"))
        c.hr
            .get("$path/${c.file("G-2")}")
            .andExpect(jsonPath("$.overtimeAllowed").value(false))
            .andExpect(jsonPath("$.isrMethod").value("AUTOMATICO"))
    }

    @Test
    fun `TC-PRL-005-07 the vacation accrual counts full months`() {
        val c = Company()
        // Today is 2026-07-01: hired on 2026-01-01 the sixth month is full (7 500); hired on 2026-01-02 it is not (5 full months, 6 250).
        val sixth = c.file("G-1", hire = "2026-01-01")
        val fifth = c.file("G-2", hire = "2026-01-02")
        c.hr
            .get("$path/$sixth")
            .andExpect(jsonPath("$.vacation.earned").value(7500))
            .andExpect(jsonPath("$.vacation.taken").value(0))
        c.hr
            .get("$path/$fifth")
            .andExpect(jsonPath("$.vacation.earned").value(6250))
            .andExpect(jsonPath("$.vacation.balance").value(6250))
    }

    @Test
    fun `TC-PRL-005-06 the extra fields and the benefits link`() {
        val c = Company()
        val full = c.file("G-1", extra = extra)
        c.hr
            .get("$path/$full")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.licenceNumber").value("L-123456"))
            .andExpect(jsonPath("$.benefits.href").value("$path/$full/benefits"))
            .andExpect(jsonPath("$.benefits.pendingOpenings").value(0))
            .andExpect(jsonPath("$.benefits.pendingApplications").value(0))
        val bare = c.file("G-2")
        c.hr
            .get("$path/$bare")
            .andExpect(jsonPath("$.address").doesNotExist())
            .andExpect(jsonPath("$.nationality").doesNotExist())
    }

    @Test
    fun `TC-PRL-003-05 another tenant's employee`() {
        val a = Company()
        val b = Company()
        a
            .open(a.body(b.partner(), "G-1"))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("employeeId"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REFERENCE_NOT_FOUND"))
    }

    @Test
    fun `TC-PRL-003-07 the payment method defaults to a transfer, takes a cheque and refuses another`() {
        val c = Company()
        val plain =
            c
                .open(
                    c.body(c.partner(), "G-1"),
                ).andExpect(status().isCreated)
                .andExpect(jsonPath("$.paymentMethod").value("TRANSFERENCIA"))
        val cheque =
            c
                .open(c.body(c.partner(), "G-2", """"paymentMethod":"CHEQUE""""))
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.paymentMethod").value("CHEQUE"))
        c.hr.get("$path/${cheque.read<String>("$.id")}").andExpect(jsonPath("$.paymentMethod").value("CHEQUE"))
        c.hr.get("$path/${plain.read<String>("$.id")}").andExpect(jsonPath("$.paymentMethod").value("TRANSFERENCIA"))
        c
            .open(c.body(c.partner(), "G-3", """"paymentMethod":"EFECTIVO""""))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("paymentMethod"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
        assertEquals(2, c.query("SELECT id FROM payroll_employee").size)
        val events = auditEvents(c.tenant, "payroll_employee.create")
        assertTrue(events.any { it.after!!.contains("\"paymentMethod\": \"CHEQUE\"") }, events.toString())
    }

    // UC-PRL-004

    @Test
    fun `TC-PRL-004-01 default order with a tie, filters`() {
        val c = Company()
        val second = c.file("G-0002", hire = "2026-03-01", name = "Ana Demo")
        val first = c.file("G-0001", hire = "2026-03-01", name = "Beto Demo")
        val third = c.file("G-0003", hire = "2026-02-01", name = "Carla Ñandú")
        c.hr.post("$path/$third/termination", """{"terminationDate":"2026-06-30","reason":"Renuncia"}""", c.ifMatch(third))

        fun ids(vararg query: Pair<String, String>): List<String> =
            c.hr
                .get(path, *query)
                .andExpect(status().isOk)
                .read("$.items[*].id")
        assertEquals(listOf(first, second, third), ids())
        c.hr
            .get(path)
            .andExpect(jsonPath("$.page.total").value(3))
            .andExpect(jsonPath("$.items[0].salaryInForce").value(400228))
        val tie = listOf(first, second).sorted()
        assertEquals(listOf(third) + tie, ids("sort" to "hireDate"))
        assertEquals(listOf(third), ids("status" to "BAJA"))
        assertEquals(listOf(third), ids("q" to "CARLA"))
        assertEquals(listOf(second), ids("q" to "g-0002"))
    }

    @Test
    fun `TC-PRL-004-02 invalid sort and filter`() {
        val c = Company()
        c.hr.get(path, "sort" to "salary").expectError(400, "SORT_FIELD_INVALID")
        c.hr
            .get(path, "scheme" to "X")
            .expectError(400, "QUERY_PARAM_INVALID")
            .andExpect(jsonPath("$.params.param").value("scheme"))
    }

    @Test
    fun `TC-PRL-004-03 another tenant`() {
        val a = Company()
        val b = Company()
        b.file("G-1")
        a.hr
            .get(path)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items").isEmpty)
    }

    // UC-PRL-005

    @Test
    fun `TC-PRL-005-01 a file with two salaries and a year of service`() {
        val c = Company()
        val id = c.file("G-1", hire = "2025-01-01", extra = """"salaryFrom":"2026-01-01"""")
        c.raise(id, "2026-06-01", 450000)
        c.hr
            .get("$path/$id")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.salaries[0].validFrom").value("2026-06-01"))
            .andExpect(jsonPath("$.salaries[1].validFrom").value("2026-01-01"))
            .andExpect(jsonPath("$.salaryInForce").value(450000))
            // T-PRL P4: a full first cycle (15 000) and six months of the second (7 500).
            .andExpect(jsonPath("$.vacation.earned").value(22500))
            .andExpect(jsonPath("$.vacation.balance").value(22500))
    }

    @Test
    fun `TC-PRL-005-02 another tenant's file, and a bad id`() {
        val a = Company()
        val id = Company().file("G-1")
        a.hr.get("$path/$id").expectError(404, "RESOURCE_NOT_FOUND")
        a.hr.get("$path/abc").expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PRL-005-03 no permission`() {
        val c = Company()
        val id = c.file("G-1")
        signedIn(c.tenant, PrlPermissions.VALIDATE).get("$path/$id").expectError(403, "AUTH_FORBIDDEN")
    }

    // UC-PRL-006 is retired (V338 HR-3): a file changes through a file-change request, UC-PRL-112 and UC-PRL-117 (`FileChangeApiTest`).
    // UC-PRL-007 is retired (T-PRL P3): a salary changes through a pay change, UC-PRL-051 and UC-PRL-053.

    @Test
    fun `TC-PRL-005-05 the database keeps salaries`() {
        val c = Company()
        val id = c.file("G-1")
        val salary = c.query("SELECT id FROM payroll_salary WHERE payroll_employee_id = ?", UUID.fromString(id)).single()["id"]
        val denied =
            PostgresTestContainer.appConnection().use { connection ->
                connection.autoCommit = false
                try {
                    connection.createStatement().use { st ->
                        st.execute("SELECT set_config('app.tenant_id', '${c.tenant}', true)")
                        listOf(
                            "UPDATE payroll_salary SET monthly_salary = 1 WHERE id = '$salary'",
                            "DELETE FROM payroll_salary WHERE id = '$salary'",
                        ).map { sql ->
                            st.execute("SAVEPOINT s")
                            runCatching { st.executeUpdate(sql) }.exceptionOrNull()?.message.also { st.execute("ROLLBACK TO SAVEPOINT s") }
                        }
                    }
                } finally {
                    connection.rollback()
                }
            }
        // Since V338 HR-1 the application role may update the opening row of a registered Alta's file (UC-PRL-104): the guard refuses
        // every other salary's update, so it is the guard that answers the update of this one; a delete stays denied.
        assertTrue(
            denied[0]?.contains("a salary is never changed") == true || denied[0]?.contains("permission denied") == true,
            denied.toString(),
        )
        assertTrue(denied[1]?.contains("permission denied") == true, denied.toString())
        assertNotNull(TestTenants.ownerAttempt(c.tenant, "UPDATE payroll_salary SET monthly_salary = 500000 WHERE id = '$salary'"))
        assertNotNull(TestTenants.ownerAttempt(c.tenant, "DELETE FROM payroll_salary WHERE id = '$salary'"))
    }

    // UC-PRL-009

    @Test
    fun `TC-PRL-009-01 ended`() {
        val c = Company()
        val id = c.file("G-1")
        c.hr
            .post("$path/$id/termination", """{"terminationDate":"2026-06-30","reason":"Renuncia voluntaria"}""", c.ifMatch(id))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("BAJA"))
            .andExpect(jsonPath("$.terminationDate").value("2026-06-30"))
            .andExpect(jsonPath("$.terminationReason").value("Renuncia voluntaria"))
        val events = auditEvents(c.tenant, "payroll_employee.terminate")
        assertEquals(1, events.size)
        assertEquals("WARNING", events[0].severity)
        FileChangeFixtures.propose(c.hr, id, "position" to "\"Otro\"").expectError(409, "PRL_EMPLOYEE_NOT_ACTIVE") // UC-PRL-112 E2
    }

    @Test
    fun `TC-PRL-009-02 date refused, ended twice`() {
        val c = Company()
        val id = c.file("G-1")
        c.hr
            .post("$path/$id/termination", """{"terminationDate":"2026-01-31","reason":"Antes"}""", c.ifMatch(id))
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].code").value("OUT_OF_RANGE"))
        c.hr
            .post(
                "$path/$id/termination",
                """{"terminationDate":"2026-06-30","reason":"Renuncia"}""",
                c.ifMatch(id),
            ).andExpect(status().isOk)
        c.hr
            .post("$path/$id/termination", """{"terminationDate":"2026-06-30","reason":"Otra vez"}""", c.ifMatch(id))
            .expectError(409, "PRL_EMPLOYEE_NOT_ACTIVE")
    }

    @Test
    fun `TC-PRL-009-03 the database keeps BAJA`() {
        val c = Company()
        val id = c.file("G-1")
        c.hr
            .post(
                "$path/$id/termination",
                """{"terminationDate":"2026-06-30","reason":"Renuncia"}""",
                c.ifMatch(id),
            ).andExpect(status().isOk)
        val refused =
            PostgresTestContainer.appConnection().use { connection ->
                connection.autoCommit = false
                try {
                    connection.createStatement().use { st ->
                        st.execute("SELECT set_config('app.tenant_id', '${c.tenant}', true)")
                        runCatching {
                            st.executeUpdate(
                                "UPDATE payroll_employee SET status = 'ACTIVO', termination_date = NULL, termination_reason = NULL, " +
                                    "version = version + 1 WHERE id = '$id'",
                            )
                        }.exceptionOrNull()?.message
                    }
                } finally {
                    connection.rollback()
                }
            }
        assertTrue(refused?.contains("never changes") == true, refused)
    }
}
