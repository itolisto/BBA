package com.bbacore.payroll.prl

import com.bbacore.payroll.api.AttendanceKind
import com.bbacore.payroll.api.VerifiedHour
import com.bbacore.payroll.api.VerifiedHours
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.io.File
import java.sql.SQLException
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PRL-047, UC-PRL-010..016 (BR-PRL-021..023): the periods, their attendance and novedades, the validation by someone who did none
 * of it, the reopening, and `payroll.api.VerifiedHours`. The contracts are written as the owner role (as `PostAssignmentApiTest`).
 * Every person here is invented.
 */
class PeriodApiTest : AbstractApiTest() {
    private val path = "/api/v1/payroll/periods"

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var verified: VerifiedHours

    @Autowired private lateinit var jdbc: JdbcClient

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-12-01T18:00:00Z"))
    }

    private var cuis = 4_000_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

    private inner class Company(
        val tenant: UUID = TestTenants.create(),
    ) {
        val hr =
            signedIn(
                tenant,
                PrlPermissions.READ,
                PrlPermissions.EMPLOYEE,
                PrlPermissions.ATTENDANCE,
                "employee.read",
                "employee.create",
                "customer.read",
            )
        val validator = signedIn(tenant, PrlPermissions.VALIDATE)
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        private val project: UUID = TestDimensions.project(tenant, "001")
        private val customer: UUID = customer()
        private val service: UUID =
            UUID.randomUUID().also {
                owner(
                    "INSERT INTO product (id, tenant_id, code, name, kind, purchasable, consumable) VALUES ('$it', '$tenant', " +
                        "'SEG-${it.toString().take(6).uppercase()}', 'Servicio de seguridad', 'SERVICIO', false, false); " +
                        "INSERT INTO product_price_tier (tenant_id, product_id, from_quantity, unit_price) " +
                        "VALUES ('$tenant', '$it', 0, 4500)",
                )
            }

        /** CT-1's posts 1 and 2. */
        val posts: List<UUID> = contract()

        fun owner(sql: String) = TestTenants.asOwner(tenant) { it.createStatement().executeUpdate(sql) }

        fun refused(sql: String): String? = (runCatching { owner(sql) }.exceptionOrNull() as SQLException?)?.sqlState

        private fun customer(): UUID {
            val id = UUID.randomUUID()
            val round = UUID.randomUUID()
            TestTenants.asOwner(tenant) { connection ->
                connection.createStatement().use { st ->
                    st.executeUpdate(
                        "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at) " +
                            "VALUES ('$round', '$tenant', 'CUSTOMER', '$id', 1, now())",
                    )
                    st.executeUpdate(
                        "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                            "VALUES ('$tenant', '$round', 'SUBMIT', '${UUID.randomUUID()}', now())",
                    )
                    st.executeUpdate(
                        "INSERT INTO customer (id, tenant_id, code, status, current_round_id, legal_name, nit, id_kind, customer_type, " +
                            "segment, created_by, updated_by) VALUES ('$id', '$tenant', '$CUSTOMER', 'PENDIENTE_VALIDACION', " +
                            "'$round', 'Cliente institucional demo, S.A.', '56781234', 'NIT', 'EMPRESA', 'INSTITUCIONAL', " +
                            "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
                    )
                }
            }
            return id
        }

        private fun contract(): List<UUID> {
            val contract = UUID.randomUUID()
            owner(
                "INSERT INTO customer_contract (id, tenant_id, customer_id, reference, unit, project_id) VALUES " +
                    "('$contract', '$tenant', '$customer', 'CT-1', 'Sede', '$project')",
            )
            return (1..2).map { number ->
                UUID.randomUUID().also {
                    owner(
                        "INSERT INTO customer_contract_line (id, tenant_id, contract_id, number, kind, product_id, description, " +
                            "schedule, shift_hours, monthly_hours) VALUES ('$it', '$tenant', '$contract', $number, 'PUESTO', '$service', " +
                            "'Puesto $number', '24x24', 24000, 360000)",
                    )
                }
            }
        }

        /** A file opened through the API; a guard (`TURNOS`, `QUINCENAL`) unless [admin] (`SALARIO_FIJO`, `MENSUAL`). */
        fun file(
            code: String,
            admin: Boolean = false,
        ): String {
            val partner =
                hr
                    .post("/api/v1/employees", """{"name":"Colaborador demo $code","cui":"${cuis++}"}""", key())
                    .andExpect(status().isCreated)
                    .read<String>("$.id")
            val scheme = if (admin) """"SALARIO_FIJO","frequency":"MENSUAL","restWeekday":7""" else """"TURNOS","frequency":"QUINCENAL""""
            return hr
                .post(
                    "/api/v1/payroll/employees",
                    """{"employeeId":"$partner","employeeCode":"$code","scheme":$scheme,"position":"Puesto demo",""" +
                        """"hireDate":"2026-02-01","workCentre":"CE1","activity":"NO_AGRICOLA","branchId":"$branch",""" +
                        """"monthlySalary":400228}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")
        }

        /** A guard on post 1 from 2026-10-01. */
        fun guard(code: String): String =
            file(code).also { id ->
                val version = hr.get("/api/v1/payroll/employees/$id").read<Int>("$.version")
                hr
                    .post(
                        "/api/v1/payroll/employees/$id/post-assignments",
                        """{"contractLineId":"${posts[0]}","validFrom":"2026-10-01"}""",
                        mapOf("If-Match" to "\"$version\""),
                    ).andExpect(status().isCreated)
            }

        fun open(
            kind: String,
            month: String,
        ): String = hr.post(path, """{"kind":"$kind","month":"$month"}""", key()).andExpect(status().is2xxSuccessful).read("$.id")

        fun import(
            period: String,
            vararg rows: String,
        ): ResultActions =
            hr.post(
                "$path/$period/attendance",
                """{"fileName":"asistencia.csv","fileSha256":"${"a".repeat(64)}","rows":[${rows.joinToString(",")}]}""",
                key(),
            )

        fun attendance(
            period: String,
            client: TestClient = hr,
        ): ResultActions = client.get("$path/$period/attendance")

        fun version(period: String): String = attendance(period).read<Int>("$.period.version").toString()

        fun validate(
            period: String,
            client: TestClient = validator,
        ): ResultActions = client.post("$path/$period/validate", null, mapOf("If-Match" to "\"${version(period)}\""))

        fun novelties(
            period: String,
            file: String,
            body: String,
        ): ResultActions = hr.put("$path/$period/novelties/$file", body, "\"${version(period)}\"")
    }

    private fun row(
        code: String,
        date: String,
        post: Int = 1,
        kind: String = "TURNO",
        status: String = "PRESENTE",
        hours: Long = 24_000,
    ) = """{"employeeCode":"$code","customerCode":"$CUSTOMER","contractReference":"ct-1","postNumber":$post,"date":"$date",""" +
        """"start":"06:00","end":"06:00","hours":$hours,"kind":"$kind","status":"$status","restDay":false}"""

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun <T> ResultActions.read(path: String): T = JsonPath.read(andReturn().response.contentAsString, path)

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun ResultActions.errors(): Set<Pair<String, String>> {
        val body = andReturn().response.contentAsString
        return JsonPath
            .read<List<String>>(body, "$.fieldErrors[*].field")
            .zip(JsonPath.read<List<String>>(body, "$.fieldErrors[*].code"))
            .toSet()
    }

    @Test
    fun `TC-PRL-047-01 opened, replayed, then again`() {
        val c = Company()
        val key = key()
        val first = c.hr.post(path, """{"kind":"Q2","month":"2026-02"}""", key).andExpect(status().isCreated)
        first
            .andExpect(jsonPath("$.startDate").value("2026-02-16"))
            .andExpect(jsonPath("$.endDate").value("2026-02-28"))
            .andExpect(jsonPath("$.noveltyStatus").value("ABIERTO"))
        val id = first.read<String>("$.id")
        assertEquals(
            id,
            c.hr
                .post(path, """{"kind":"Q2","month":"2026-02"}""", key)
                .andExpect(status().isCreated)
                .read("$.id"),
        )
        assertEquals(
            id,
            c.hr
                .post(path, """{"kind":"Q2","month":"2026-02"}""", key())
                .andExpect(status().isOk)
                .read("$.id"),
        )
        assertEquals(1, auditEvents(c.tenant, "payroll_period.create").size)
        // The database keeps the dates and the kind.
        assertEquals("23514", c.refused("UPDATE payroll_period SET end_date = '2026-02-27', version = version + 1 WHERE id = '$id'"))
        assertEquals("P0001", c.refused("DELETE FROM payroll_period WHERE id = '$id'"))
    }

    @Test
    fun `TC-PRL-047-02 every field error, no permission`() {
        val c = Company()
        assertEquals(
            setOf("kind" to "NOT_ALLOWED_VALUE", "month" to "INVALID_FORMAT"),
            c.hr
                .post(path, """{"kind":"Q3","month":"2026-13"}""", key())
                .expectError(400, "VALIDATION_FAILED")
                .errors(),
        )
        assertEquals(
            setOf("month" to "OUT_OF_RANGE"),
            c.hr
                .post(path, """{"kind":"Q1","month":"2028-01"}""", key())
                .expectError(400, "VALIDATION_FAILED")
                .errors(),
        )
        c.validator.post(path, """{"kind":"Q1","month":"2026-11"}""", key()).expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-PRL-010-01 default order, filters, the three permissions`() {
        val c = Company()
        val q2 = c.open("Q2", "2026-11")
        val q1 = c.open("Q1", "2026-11")
        val mes = c.open("MES", "2026-11")
        val older = c.open("Q1", "2026-10")
        c.guard("G-1")
        c.import(q1, row("G-1", "2026-11-03")).andExpect(status().isCreated)
        val list = c.hr.get(path).andExpect(status().isOk)
        // Newest first; Q1 and MES start on the same day, so the kind breaks the tie.
        assertEquals(listOf(q2, mes, q1, older), list.read<List<String>>("$.items[*].id"))
        assertEquals(1, list.read<Int>("$.items[2].attendanceRows"))
        assertEquals(4, list.read<Int>("$.page.total"))
        c.validate(q1).andExpect(status().isOk)
        assertEquals(listOf(q1), c.hr.get(path, "noveltyStatus" to "VALIDADO").read<List<String>>("$.items[*].id"))
        assertEquals(listOf(q2, mes, q1), c.hr.get(path, "month" to "2026-11").read<List<String>>("$.items[*].id"))
        c.validator.get(path).andExpect(status().isOk)
        signedIn(c.tenant, PrlPermissions.READ).get(path).andExpect(status().isOk)
        signedIn(c.tenant, PrlPermissions.ATTENDANCE).get(path).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-010-02 invalid sort, no permission, another tenant`() {
        val c = Company()
        c.hr.get(path, "sort" to "foo").expectError(400, "SORT_FIELD_INVALID")
        signedIn(c.tenant, "customer.read").get(path).expectError(403, "AUTH_FORBIDDEN")
        val b = Company()
        b.open("Q1", "2026-11")
        assertEquals(0, c.hr.get(path).read<Int>("$.page.total"))
    }

    @Test
    fun `TC-PRL-011-01 imported, then the same request again`() {
        val c = Company()
        c.guard("G-1")
        val period = c.open("Q1", "2026-11")
        val body =
            """{"fileName":"asistencia.csv","fileSha256":"${"b".repeat(64)}","rows":[${row("G-1", "2026-11-01")},""" +
                "${row("G-1", "2026-11-03")},${row("G-1", "2026-11-05", status = "AUSENCIA", hours = 0)}]}"
        val key = key()
        val first = c.hr.post("$path/$period/attendance", body, key).andExpect(status().isCreated)
        assertEquals(3, first.read<Int>("$.rowCount"))
        assertEquals(first.read<String>("$.id"), c.hr.post("$path/$period/attendance", body, key).read<String>("$.id"))
        val read = c.attendance(period).andExpect(status().isOk)
        assertEquals(3, read.read<List<Any>>("$.rows").size)
        // 1 November is a holiday (tax.api.LegalCalendar), never typed.
        assertEquals(listOf(true, false, false), read.read<List<Boolean>>("$.rows[*].holiday"))
        assertEquals(true, read.read<Boolean>("$.period.contributed"))
        assertEquals(1, auditEvents(c.tenant, "attendance_import.create").size)
    }

    @Test
    fun `TC-PRL-011-02 every row issue at once`() {
        val c = Company()
        c.guard("G-1")
        val period = c.open("Q1", "2026-11")
        c.import(period, row("G-1", "2026-11-03")).andExpect(status().isCreated)
        val refused =
            c
                .import(
                    period,
                    row("X-9", "2026-11-04"),
                    row("G-1", "2026-11-04", post = 9),
                    row("G-1", "2026-11-04", post = 2),
                    row("G-1", "2026-11-20"),
                    row("G-1", "2026-11-06", hours = 25_000),
                    row("G-1", "2026-11-03"),
                ).expectError(422, "PRL_ATTENDANCE_ROW_INVALID")
        val body = refused.andReturn().response.contentAsString
        assertEquals(
            listOf(
                0 to "UNKNOWN_EMPLOYEE",
                1 to "UNKNOWN_POST",
                2 to "NOT_ASSIGNED",
                3 to "OUT_OF_PERIOD",
                4 to "HOURS_OUT_OF_RANGE",
                5 to "DUPLICATE",
            ),
            JsonPath.read<List<Int>>(body, "$.params.rows[*].row").zip(JsonPath.read<List<String>>(body, "$.params.rows[*].issue")),
        )
        assertEquals(1, c.attendance(period).read<List<Any>>("$.rows").size)
        // An administrator's file, and a guard's row in a monthly period: neither is this period's.
        val admin = c.file("A-1", admin = true)
        assertTrue(admin.isNotEmpty())
        val month = c.open("MES", "2026-11")
        val other = c.import(month, row("G-1", "2026-11-04")).expectError(422, "PRL_ATTENDANCE_ROW_INVALID")
        assertEquals("OUT_OF_PERIOD", other.read<String>("$.params.rows[0].issue"))
        assertEquals("UNKNOWN_EMPLOYEE", c.import(period, row("A-1", "2026-11-04")).read<String>("$.params.rows[0].issue"))
    }

    @Test
    fun `TC-PRL-011-03 a relief anywhere, a frozen period`() {
        val c = Company()
        c.guard("G-1")
        val period = c.open("Q1", "2026-11")
        c.import(period, row("G-1", "2026-11-04", post = 2, kind = "RELEVO")).andExpect(status().isCreated)
        c.validate(period).andExpect(status().isOk)
        c.import(period, row("G-1", "2026-11-06")).expectError(409, "PRL_PERIOD_STATUS_INVALID")
        assertEquals(
            setOf("rows" to "OUT_OF_RANGE", "fileSha256" to "INVALID_FORMAT"),
            c.hr
                .post("$path/$period/attendance", """{"fileName":"x.csv","fileSha256":"XYZ","rows":[]}""", key())
                .expectError(400, "VALIDATION_FAILED")
                .errors(),
        )
    }

    @Test
    fun `TC-PRL-012-01 the rows, novedades and totals`() {
        val c = Company()
        val g1 = c.guard("G-1")
        c.guard("G-2")
        val period = c.open("Q1", "2026-11")
        c
            .import(
                period,
                row("G-2", "2026-11-02"),
                row("G-1", "2026-11-03"),
                row("G-1", "2026-11-01"),
                row("G-1", "2026-11-04", post = 2, kind = "RELEVO", hours = 12_000),
                row("G-1", "2026-11-05", status = "AUSENCIA", hours = 0),
            ).andExpect(status().isCreated)
        c.novelties(period, g1, """{"items":[{"kind":"HORAS_EXTRA","quantity":2000,"reason":"Refuerzo"}]}""").andExpect(status().isOk)
        val read = c.attendance(period).andExpect(status().isOk)
        assertEquals(
            listOf("G-1" to "2026-11-01", "G-1" to "2026-11-03", "G-1" to "2026-11-04", "G-1" to "2026-11-05", "G-2" to "2026-11-02"),
            read.read<List<String>>("$.rows[*].employeeCode").zip(read.read<List<String>>("$.rows[*].date")),
        )
        assertEquals("G-1", read.read<String>("$.totals[0].employeeCode"))
        assertEquals(48_000, read.read<Int>("$.totals[0].shiftHours"))
        assertEquals(12_000, read.read<Int>("$.totals[0].reliefHours"))
        assertEquals(1, read.read<Int>("$.totals[0].absences"))
        assertEquals(24_000, read.read<Int>("$.totals[0].holidayHours"))
        assertEquals("HORAS_EXTRA", read.read<String>("$.novelties[0].items[0].kind"))
        assertFalse(
            read
                .andReturn()
                .response.contentAsString
                .contains("alar"),
            "no salary",
        )
        assertEquals(
            4,
            c.hr
                .get("$path/$period/attendance", "employeeId" to g1)
                .read<List<Any>>("$.rows")
                .size,
        )
        c.hr.get("$path/$period/attendance", "employeeId" to "x").expectError(400, "QUERY_PARAM_INVALID")
    }

    @Test
    fun `TC-PRL-012-02 the operations head, no permission, another tenant`() {
        val c = Company()
        val period = c.open("Q1", "2026-11")
        c.attendance(period, c.validator).andExpect(status().isOk)
        c.attendance(period, signedIn(c.tenant, PrlPermissions.READ)).expectError(403, "AUTH_FORBIDDEN")
        Company().attendance(period).expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PRL-013-01 corrected`() {
        val c = Company()
        c.guard("G-1")
        val period = c.open("Q1", "2026-11")
        c.import(period, row("G-1", "2026-11-03")).andExpect(status().isCreated)
        val before = c.version(period).toInt()
        val row = c.attendance(period).read<String>("$.rows[0].id")
        c.hr
            .patch("$path/$period/attendance/$row", """{"hours":8000,"reason":"Salida anticipada autorizada"}""", "\"1\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.hours").value(8000))
            .andExpect(jsonPath("$.correctedReason").value("Salida anticipada autorizada"))
            .andExpect(jsonPath("$.version").value(2))
        assertEquals(before + 1, c.version(period).toInt())
        val events = auditEvents(c.tenant, "attendance_row.update")
        assertEquals(1, events.size)
        assertTrue(events[0].before!!.contains("24000") && events[0].after!!.contains("8000"))
    }

    @Test
    fun `TC-PRL-013-02 refused`() {
        val c = Company()
        c.guard("G-1")
        val period = c.open("Q1", "2026-11")
        c.import(period, row("G-1", "2026-11-07"), row("G-1", "2026-11-07", kind = "RELEVO")).andExpect(status().isCreated)
        val turno = c.attendance(period).read<List<String>>("$.rows[?(@.kind == 'TURNO')].id").first()
        val duplicate =
            c.hr
                .patch("$path/$period/attendance/$turno", """{"kind":"RELEVO","reason":"Fue relevo"}""", "\"1\"")
                .expectError(422, "PRL_ATTENDANCE_ROW_INVALID")
        assertEquals("DUPLICATE", duplicate.read<String>("$.params.rows[0].issue"))
        assertEquals(0, duplicate.read<Int>("$.params.rows[0].row"))
        assertEquals(
            setOf("reason" to "REQUIRED"),
            c.hr
                .patch("$path/$period/attendance/$turno", """{"hours":1000}""", "\"1\"")
                .expectError(400, "VALIDATION_FAILED")
                .errors(),
        )
        c.validate(period).andExpect(status().isOk)
        c.hr
            .patch("$path/$period/attendance/$turno", """{"hours":1000,"reason":"x"}""", "\"1\"")
            .expectError(409, "PRL_PERIOD_STATUS_INVALID")
        // The guard refuses a direct change of a frozen row, and any delete.
        assertEquals(
            "23514",
            c.refused("UPDATE attendance_row SET hours = 1, corrected_reason = 'x', version = version + 1 WHERE id = '$turno'"),
        )
        assertEquals("P0001", c.refused("DELETE FROM attendance_row WHERE id = '$turno'"))
    }

    @Test
    fun `TC-PRL-013-03 stale, another period`() {
        val c = Company()
        c.guard("G-1")
        val period = c.open("Q1", "2026-11")
        val other = c.open("Q2", "2026-11")
        c.import(period, row("G-1", "2026-11-03")).andExpect(status().isCreated)
        val row = c.attendance(period).read<String>("$.rows[0].id")
        c.hr
            .patch("$path/$period/attendance/$row", """{"hours":1000,"reason":"x"}""", "\"7\"")
            .expectError(412, "VERSION_CONFLICT")
        c.hr
            .patch("$path/$other/attendance/$row", """{"hours":1000,"reason":"x"}""", "\"1\"")
            .expectError(404, "RESOURCE_NOT_FOUND")
    }

    @Test
    fun `TC-PRL-014-01 recorded, then replaced`() {
        val c = Company()
        val admin = c.file("A-1", admin = true)
        val period = c.open("MES", "2026-11")
        c
            .novelties(
                period,
                admin,
                """{"items":[{"kind":"AUSENCIA_DIAS","quantity":6000,"reason":"Inventario de cierre"},""" +
                    """{"kind":"VACACION_DIAS","quantity":2000,"reason":"Vacaciones"}]}""",
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.items.length()").value(2))
        assertEquals(2000, c.hr.get("/api/v1/payroll/employees/$admin").read<Int>("$.vacation.taken"))
        c
            .novelties(period, admin, """{"items":[{"kind":"AUSENCIA_DIAS","quantity":1000,"reason":"Permiso sin goce"}]}""")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.items.length()").value(1))
        assertEquals(0, c.hr.get("/api/v1/payroll/employees/$admin").read<Int>("$.vacation.taken"))
        val read = c.attendance(period)
        assertEquals(listOf("AUSENCIA_DIAS"), read.read<List<String>>("$.novelties[0].items[*].kind"))
        assertEquals(true, read.read<Boolean>("$.period.contributed"))
        assertEquals(2, auditEvents(c.tenant, "payroll_novelty.update").size)
    }

    @Test
    fun `TC-PRL-014-02 refused`() {
        val c = Company()
        val admin = c.file("A-1", admin = true)
        val ended = c.file("A-2", admin = true)
        TerminationFixtures.terminate(c.tenant, ended, "2026-10-15")
        val period = c.open("MES", "2026-11")
        assertEquals(
            setOf("items[1].kind" to "NOT_UNIQUE"),
            c
                .novelties(
                    period,
                    admin,
                    """{"items":[{"kind":"AUSENCIA_DIAS","quantity":1000,"reason":"a"},""" +
                        """{"kind":"AUSENCIA_DIAS","quantity":1000,"reason":"b"}]}""",
                ).expectError(400, "VALIDATION_FAILED")
                .errors(),
        )
        assertEquals(
            setOf("employeeId" to "OUT_OF_RANGE"),
            c.novelties(period, ended, """{"items":[]}""").expectError(400, "VALIDATION_FAILED").errors(),
        )
        assertEquals(
            setOf("items[0].quantity" to "OUT_OF_RANGE", "items[1].reason" to "REQUIRED"),
            c
                .novelties(
                    period,
                    admin,
                    """{"items":[{"kind":"VACACION_DIAS","quantity":31000,"reason":"a"},{"kind":"AUSENCIA_DIAS","quantity":1000}]}""",
                ).expectError(400, "VALIDATION_FAILED")
                .errors(),
        )
        c.novelties(period, admin, """{"items":[{"kind":"AUSENCIA_DIAS","quantity":1000,"reason":"a"}]}""").andExpect(status().isOk)
        c.validate(period).andExpect(status().isOk)
        c.novelties(period, admin, """{"items":[]}""").expectError(409, "PRL_PERIOD_STATUS_INVALID")
        assertEquals("23514", c.refused("DELETE FROM payroll_novelty WHERE period_id = '$period'"))
    }

    @Test
    fun `TC-PRL-014-06 a fixed-salary file's overtime is not a novelty, a guard's is`() {
        val c = Company()
        val admin = c.file("A-1", admin = true)
        val guard = c.file("G-1")
        val month = c.open("MES", "2026-11")
        c
            .novelties(month, admin, """{"items":[{"kind":"HORAS_EXTRA","quantity":1000,"reason":"Cierre"}]}""")
            .expectError(422, "PRL_CONCEPT_NOT_ALLOWED")
            .andExpect(jsonPath("$.params.concept").value("HORAS_EXTRA"))
            .andExpect(jsonPath("$.params.employees[0]").value("A-1"))
        assertEquals(
            0,
            c.hr
                .get("$path/$month/attendance")
                .read<List<Any>>("$.novelties")
                .size,
        )
        // A zero quantity clears, so it is not refused; a guard's overtime stays a novelty.
        c.novelties(month, admin, """{"items":[{"kind":"HORAS_EXTRA","quantity":0,"reason":"Cierre"}]}""").andExpect(status().isOk)
        val fortnight = c.open("Q2", "2026-11")
        c.novelties(fortnight, guard, """{"items":[{"kind":"HORAS_EXTRA","quantity":2000,"reason":"Refuerzo"}]}""").andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-014-04 vacation days against the accrual`() {
        val c = Company()
        // Hired 2026-02-01: to 2026-10-31 eight full months, 10 000 thousandths of days at 1 250 a month.
        val admin = c.file("A-1", admin = true)
        val period = c.open("MES", "2026-10")
        c.novelties(period, admin, """{"items":[{"kind":"AUSENCIA_DIAS","quantity":1000,"reason":"a"}]}""").andExpect(status().isOk)
        val refused =
            c
                .novelties(period, admin, """{"items":[{"kind":"VACACION_DIAS","quantity":10001,"reason":"Vacaciones"}]}""")
                .expectError(400, "VALIDATION_FAILED")
        assertEquals(setOf("items[0].quantity" to "OUT_OF_RANGE"), refused.errors())
        refused.andExpect(jsonPath("$.fieldErrors[0].params.maximum").value(10000))
        // Nothing was replaced by the refusal.
        assertEquals(listOf("AUSENCIA_DIAS"), c.attendance(period).read<List<String>>("$.novelties[0].items[*].kind"))
        c
            .novelties(
                period,
                admin,
                """{"items":[{"kind":"VACACION_DIAS","quantity":10000,"reason":"Vacaciones"}]}""",
            ).andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-014-05 two open periods cannot take the same days`() {
        val c = Company()
        val admin = c.file("A-1", admin = true)
        val november = c.open("MES", "2026-11")
        val october = c.open("MES", "2026-10")
        // To 2026-11-30 nine full months (11 250), to 2026-10-31 eight (10 000).
        c
            .novelties(
                november,
                admin,
                """{"items":[{"kind":"VACACION_DIAS","quantity":4000,"reason":"Vacaciones"}]}""",
            ).andExpect(status().isOk)
        c
            .novelties(october, admin, """{"items":[{"kind":"VACACION_DIAS","quantity":6001,"reason":"Vacaciones"}]}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].params.maximum").value(6000))
        c
            .novelties(
                october,
                admin,
                """{"items":[{"kind":"VACACION_DIAS","quantity":6000,"reason":"Vacaciones"}]}""",
            ).andExpect(status().isOk)
        // A period's own rows do not count against it when they are replaced: 11 250 less the 6 000 of October leaves 5 250.
        c
            .novelties(
                november,
                admin,
                """{"items":[{"kind":"VACACION_DIAS","quantity":5250,"reason":"Vacaciones"}]}""",
            ).andExpect(status().isOk)
        c
            .novelties(november, admin, """{"items":[{"kind":"VACACION_DIAS","quantity":5251,"reason":"Vacaciones"}]}""")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].params.maximum").value(5250))
    }

    @Test
    fun `TC-PRL-015-01 validated, the rows frozen`() {
        val c = Company()
        c.guard("G-1")
        val period = c.open("Q1", "2026-11")
        c
            .import(period, row("G-1", "2026-11-03"), row("G-1", "2026-11-04", post = 2, kind = "RELEVO", hours = 12_000))
            .andExpect(status().isCreated)
        // Before the validation the days are pending and nothing is verified.
        assertEquals(15, pending("2026-11-01", "2026-11-15", c).size)
        c
            .validate(period)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.noveltyStatus").value("VALIDADO"))
            .andExpect(jsonPath("$.validatedAt").exists())
        assertEquals(1, auditEvents(c.tenant, "payroll_period.validate").size)
        assertEquals(emptyList<LocalDate>(), pending("2026-11-01", "2026-11-15", c))
        assertEquals(15, pending("2026-11-01", "2026-11-30", c).size)
        // Ordered by line, day and kind; the lines' ids are random, so the order is the ids' (PostgreSQL compares a uuid's bytes
        // unsigned, as its text sorts; Java's UUID.compareTo is signed).
        assertEquals(
            listOf(
                VerifiedHour(c.posts[0], LocalDate.parse("2026-11-03"), AttendanceKind.TURNO, 24_000),
                VerifiedHour(c.posts[1], LocalDate.parse("2026-11-04"), AttendanceKind.RELEVO, 12_000),
            ).sortedBy { it.contractLineId.toString() },
            tenantTransaction.execute(c.tenant) { verified.hours(c.posts, LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-15")) },
        )
        c.import(period, row("G-1", "2026-11-06")).expectError(409, "PRL_PERIOD_STATUS_INVALID")
        assertEquals(
            "23514",
            c.refused(
                "INSERT INTO payroll_novelty (id, tenant_id, period_id, payroll_employee_id, kind, quantity, reason, last_changed_by) " +
                    "SELECT gen_random_uuid(), tenant_id, period_id, payroll_employee_id, 'HORAS_EXTRA', 1000, 'x', last_changed_by " +
                    "FROM attendance_row WHERE period_id = '$period' LIMIT 1",
            ),
        )
    }

    private fun pending(
        from: String,
        to: String,
        c: Company,
    ): List<LocalDate> = tenantTransaction.execute(c.tenant) { verified.pendingDays(LocalDate.parse(from), LocalDate.parse(to)) }

    @Test
    fun `TC-PRL-015-02 a contributor, twice`() {
        val c = Company()
        c.guard("G-1")
        val both = signedIn(c.tenant, PrlPermissions.ATTENDANCE, PrlPermissions.VALIDATE)
        val period = c.open("Q1", "2026-11")
        both
            .post(
                "$path/$period/attendance",
                """{"fileName":"a.csv","fileSha256":"${"c".repeat(64)}","rows":[${row("G-1", "2026-11-03")}]}""",
                key(),
            ).andExpect(status().isCreated)
        c.validate(period, both).expectError(403, "PRL_VALIDATOR_IS_CONTRIBUTOR")
        c.validate(period).andExpect(status().isOk)
        c.validate(period).expectError(409, "PRL_PERIOD_STATUS_INVALID")
        // Novedades replaced by nothing (a delete only, no writer at the database) still count their author.
        val admin = c.file("A-1", admin = true)
        val month = c.open("MES", "2026-11")
        val bothOnFiles = signedIn(c.tenant, PrlPermissions.ATTENDANCE, PrlPermissions.VALIDATE, PrlPermissions.READ)
        bothOnFiles.put("$path/$month/novelties/$admin", """{"items":[]}""", "\"${c.version(month)}\"").andExpect(status().isOk)
        c.validate(month, bothOnFiles).expectError(403, "PRL_VALIDATOR_IS_CONTRIBUTOR")
    }

    @Test
    fun `TC-PRL-015-03 the database bars a contributor`() {
        val c = Company()
        c.guard("G-1")
        val period = c.open("Q1", "2026-11")
        c.import(period, row("G-1", "2026-11-03")).andExpect(status().isCreated)
        assertEquals(
            "23514",
            c.refused(
                "UPDATE payroll_period SET novelty_status = 'VALIDADO', validated_by = contributors[1], validated_at = now(), " +
                    "version = version + 1 WHERE id = '$period'",
            ),
        )
        // A writer the period does not name is refused too.
        assertEquals(
            "23514",
            c.refused(
                "UPDATE attendance_row SET hours = 1, corrected_reason = 'x', last_changed_by = gen_random_uuid(), " +
                    "version = version + 1 WHERE period_id = '$period'",
            ),
        )
    }

    @Test
    fun `TC-PRL-016-01 reopened, corrected, validated again`() {
        val c = Company()
        c.guard("G-1")
        val period = c.open("Q1", "2026-11")
        c.import(period, row("G-1", "2026-11-03")).andExpect(status().isCreated)
        c.validate(period).andExpect(status().isOk)
        c.validator
            .post("$path/$period/reopen", """{"reason":"Relevo no registrado el 12/11"}""", mapOf("If-Match" to "\"${c.version(period)}\""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.noveltyStatus").value("REABIERTO"))
            .andExpect(jsonPath("$.reopenReason").value("Relevo no registrado el 12/11"))
            .andExpect(jsonPath("$.validatedBy").doesNotExist())
        val events = auditEvents(c.tenant, "payroll_period.reopen")
        assertEquals("WARNING", events.single().severity)
        val row = c.attendance(period).read<String>("$.rows[0].id")
        c.hr.patch("$path/$period/attendance/$row", """{"hours":12000,"reason":"Medio turno"}""", "\"1\"").andExpect(status().isOk)
        c.validate(period).andExpect(status().isOk).andExpect(jsonPath("$.noveltyStatus").value("VALIDADO"))
        // Reopened a second time (the test clock runs on after setTo): a reopening of its own, its reason the new one.
        c.validator
            .post("$path/$period/reopen", """{"reason":"Segunda revisión"}""", mapOf("If-Match" to "\"${c.version(period)}\""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.reopenReason").value("Segunda revisión"))
        assertEquals(2, auditEvents(c.tenant, "payroll_period.reopen").size)
    }

    @Test
    fun `TC-PRL-016-02 held`() {
        val c = Company()
        val period = c.open("Q1", "2026-11")
        c.validate(period).andExpect(status().isOk)
        StubAttendanceHolds.held += c.tenant
        try {
            c.validator
                .post("$path/$period/reopen", """{"reason":"x"}""", mapOf("If-Match" to "\"${c.version(period)}\""))
                .expectError(409, "PRL_NOVELTIES_IN_USE")
                .andExpect(jsonPath("$.params.reason").value("BILL"))
        } finally {
            StubAttendanceHolds.held -= c.tenant
        }
    }

    @Test
    fun `TC-PRL-016-03 not validated, no reason`() {
        val c = Company()
        val period = c.open("Q1", "2026-11")
        c.validator
            .post("$path/$period/reopen", """{"reason":"x"}""", mapOf("If-Match" to "\"${c.version(period)}\""))
            .expectError(409, "PRL_PERIOD_STATUS_INVALID")
        c.validate(period).andExpect(status().isOk)
        assertEquals(
            setOf("reason" to "REQUIRED"),
            c.validator
                .post("$path/$period/reopen", """{}""", mapOf("If-Match" to "\"${c.version(period)}\""))
                .expectError(400, "VALIDATION_FAILED")
                .errors(),
        )
        c.hr.post("$path/$period/reopen", """{"reason":"x"}""", mapOf("If-Match" to "\"1\"")).expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `the guards of the periods, rows and novedades, each broken`() {
        val c = Company()
        c.guard("G-1")
        val admin = c.file("A-1", admin = true)
        val period = c.open("Q1", "2026-11")
        c.import(period, row("G-1", "2026-11-03")).andExpect(status().isCreated)
        // A period: its contributors only grow and hold no NULL, its version goes up by one, a new one carries no reopening.
        assertEquals("23514", c.refused("UPDATE payroll_period SET contributors = '{}', version = version + 1 WHERE id = '$period'"))
        assertEquals(
            "23514",
            c.refused("UPDATE payroll_period SET contributors = contributors || NULL::uuid, version = version + 1 WHERE id = '$period'"),
        )
        assertEquals("23514", c.refused("UPDATE payroll_period SET version = version + 2 WHERE id = '$period'"))
        assertEquals(
            "23514",
            c.refused(
                "INSERT INTO payroll_period (id, tenant_id, kind, period_month, start_date, end_date, novelty_status, reopen_reason, " +
                    "reopened_by, reopened_at) VALUES (gen_random_uuid(), '${c.tenant}', 'Q2', '2026-11-01', '2026-11-16', " +
                    "'2026-11-30', 'ABIERTO', 'x', gen_random_uuid(), now())",
            ),
        )
        // A row: its day never changes, it is never deleted, it is a guard's, at a post, within its period.
        assertEquals(
            "23514",
            c.refused(
                "UPDATE attendance_row SET work_date = '2026-11-04', corrected_reason = 'x', version = version + 1 " +
                    "WHERE period_id = '$period'",
            ),
        )
        assertEquals("P0001", c.refused("DELETE FROM attendance_row WHERE period_id = '$period'"))

        // An import of its own transaction, of one row copied from the first with a file and a date.
        fun copy(
            file: String,
            date: String,
            import: String? = null,
            count: Int = 1,
        ): String {
            val own = UUID.randomUUID()
            return "INSERT INTO attendance_import (id, tenant_id, period_id, file_name, file_sha256, row_count, created_by) " +
                "SELECT '$own', tenant_id, id, 'a.csv', repeat('a', 64), $count, contributors[1] FROM payroll_period " +
                "WHERE id = '$period'; INSERT INTO attendance_row (id, tenant_id, period_id, import_id, payroll_employee_id, " +
                "contract_line_id, work_date, kind, status, hours, rest_day, holiday, last_changed_by) SELECT gen_random_uuid(), " +
                "tenant_id, period_id, ${import?.let { "'$it'" } ?: "'$own'"}, $file, contract_line_id, $date, 'RELEVO', 'PRESENTE', " +
                "12000, false, false, last_changed_by FROM attendance_row WHERE period_id = '$period' AND kind = 'TURNO'"
        }
        assertEquals(null, runCatching { c.owner(copy("payroll_employee_id", "DATE '2026-11-05'")) }.exceptionOrNull())
        assertEquals("23514", c.refused(copy("'$admin'", "DATE '2026-11-06'")))
        assertEquals("23514", c.refused(copy("payroll_employee_id", "DATE '2026-11-20'")))
        // An earlier import takes no row, and an import's rows are its row_count, proved at commit.
        val first =
            TestTenants.asOwner(c.tenant) { connection ->
                connection.createStatement().use { s ->
                    s.executeQuery("SELECT min(import_id::text) FROM attendance_row WHERE period_id = '$period'").use {
                        it.next()
                        it.getString(1)
                    }
                }
            }
        assertEquals("23514", c.refused(copy("payroll_employee_id", "DATE '2026-11-07'", import = first)))
        assertEquals("23514", c.refused(copy("payroll_employee_id", "DATE '2026-11-08'", count = 2)))
        assertEquals(2, c.hr.get(path).read<Int>("$.items[0].attendanceRows"))
        // A novelty is replaced, never updated.
        val month = c.open("MES", "2026-11")
        c.novelties(month, admin, """{"items":[{"kind":"AUSENCIA_DIAS","quantity":1000,"reason":"Cierre"}]}""").andExpect(status().isOk)
        assertEquals("23514", c.refused("UPDATE payroll_novelty SET quantity = 2000, version = version + 1 WHERE period_id = '$month'"))
        // A validated period goes only to a reopening of its own: never back to ABIERTO, never reopened on its last reopening.
        c.validate(month).andExpect(status().isOk)
        assertEquals(
            "23514",
            c.refused(
                "UPDATE payroll_period SET novelty_status = 'ABIERTO', validated_by = NULL, validated_at = NULL, version = version + 1 " +
                    "WHERE id = '$month'",
            ),
        )
        c.validator
            .post("$path/$month/reopen", """{"reason":"Revisión"}""", mapOf("If-Match" to "\"${c.version(month)}\""))
            .andExpect(status().isOk)
        c.validate(month).andExpect(status().isOk)
        assertEquals(
            "23514",
            c.refused(
                "UPDATE payroll_period SET novelty_status = 'REABIERTO', validated_by = NULL, validated_at = NULL, " +
                    "version = version + 1 WHERE id = '$month'",
            ),
        )
    }

    /**
     * The volume of UC-PRL-010 "Counts" and UC-PRL-012 (db-reviewer W1 of slice 20c): two years of quincenas at the launch tenant's
     * size (about 9 000 rows each: 20 guards, 15 days, 30 posts; loaded as the owner with the user triggers off), then one quincena
     * filled to 9 000 rows by four imports of 2 250 rows through the API (UC-PRL-011's bound is 2 500; every row through
     * `attendance_row_guard`, and each later import's duplicate check against the rows already there), the list's page of 50 with
     * its counts, and that quincena's attendance. Times and the counts' plan are written to `build/attendance-plans.txt`. A volume
     * test (`-PvolumeTests`).
     */
    @Tag("volume")
    @Test
    fun `four imports of a quincena and the periods at two years of attendance`() {
        val c = Company()
        val codes = (1..20).map { "G-%02d".format(it) }
        codes.forEach { c.file(it) }
        c.owner(
            "INSERT INTO customer_contract_line (id, tenant_id, contract_id, number, kind, product_id, description, schedule, " +
                "shift_hours, monthly_hours) SELECT gen_random_uuid(), l.tenant_id, l.contract_id, n, 'PUESTO', l.product_id, " +
                "'Puesto ' || n, '24x24', 24000, 360000 FROM customer_contract_line l CROSS JOIN generate_series(3, 30) AS n " +
                "WHERE l.id = '${c.posts[0]}'",
        )
        val t = c.tenant
        TestTenants.asOwner(t) { connection ->
            connection.createStatement().use { s ->
                val tables = listOf("payroll_period", "attendance_import", "attendance_row")
                tables.forEach { s.execute("ALTER TABLE $it DISABLE TRIGGER USER") }
                s.execute(
                    """
                    INSERT INTO payroll_period (id, tenant_id, kind, period_month, start_date, end_date, novelty_status, validated_by,
                      validated_at)
                    SELECT md5('vp' || m || k)::uuid, '$t', k, mo, CASE k WHEN 'Q2' THEN mo + 15 ELSE mo END,
                           CASE k WHEN 'Q1' THEN mo + 14 ELSE (mo + interval '1 month')::date - 1 END, 'VALIDADO', gen_random_uuid(), now()
                    FROM generate_series(0, 23) AS m, (VALUES ('Q1'), ('Q2')) AS q (k),
                         LATERAL (SELECT (DATE '2024-01-01' + make_interval(months => m))::date AS mo) AS d
                    """.trimIndent(),
                )
                // Four imports a quincena, as UC-PRL-011's bound makes them.
                s.execute(
                    "INSERT INTO attendance_import (id, tenant_id, period_id, file_name, file_sha256, row_count, created_by) " +
                        "SELECT md5('vi' || id || n)::uuid, tenant_id, id, 'asistencia.csv', repeat('a', 64), 2250, gen_random_uuid() " +
                        "FROM payroll_period, generate_series(0, 3) AS n WHERE tenant_id = '$t' AND start_date < DATE '2026-01-01'",
                )
                s.execute(
                    """
                    INSERT INTO attendance_row (id, tenant_id, period_id, import_id, payroll_employee_id, contract_line_id, work_date, kind,
                      status, hours, rest_day, holiday, last_changed_by)
                    SELECT gen_random_uuid(), p.tenant_id, p.id, md5('vi' || p.id || (l.number % 4))::uuid, f.id, l.id, p.start_date + d,
                           'RELEVO', 'PRESENTE', 12000, false, false, gen_random_uuid()
                    FROM payroll_period p
                    CROSS JOIN generate_series(0, 14) AS d
                    JOIN payroll_employee f ON f.tenant_id = p.tenant_id AND f.scheme = 'TURNOS'
                    JOIN customer_contract_line l ON l.tenant_id = p.tenant_id AND l.number <= 30
                    WHERE p.tenant_id = '$t' AND p.start_date < DATE '2026-01-01' AND p.start_date + d <= p.end_date
                    """.trimIndent(),
                )
                tables.forEach { s.execute("ALTER TABLE $it ENABLE TRIGGER USER") }
            }
        }
        TestTenants.asOwner(t) { connection ->
            connection.createStatement().use { s -> listOf("payroll_period", "attendance_row").forEach { s.execute("ANALYZE $it") } }
        }

        val report = StringBuilder("-- slice 20c: 48 quincenas of about 9 000 rows, then one filled through the API\n\n")
        val period = c.open("Q1", "2026-11")
        // 20 guards x 15 days x 30 posts = 9 000 rows, sent by post: each import holds 7 or 8 posts (2 100 to 2 400 rows).
        val rows =
            (1..30).map { post ->
                codes.flatMap { code ->
                    (1..15).map { day -> row(code, "2026-11-%02d".format(day), post = post, kind = "RELEVO", hours = 12_000) }
                }
            }
        val parts = listOf(1..8, 9..15, 16..23, 24..30).map { posts -> posts.flatMap { rows[it - 1] } }
        parts.forEachIndexed { index, part ->
            val started = System.nanoTime()
            c.import(period, *part.toTypedArray()).andExpect(status().isCreated)
            val ms = (System.nanoTime() - started) / 1_000_000
            report.append("-- import ${index + 1} of ${part.size} rows through the API: $ms ms\n")
        }

        fun median(block: () -> Unit): Long =
            (1..5)
                .map {
                    val t0 = System.nanoTime()
                    block()
                    (System.nanoTime() - t0) / 1_000_000
                }.sorted()[2]
        val listMs = median { c.hr.get(path, "size" to "50").andExpect(status().isOk) }
        val readMs = median { c.attendance(period).andExpect(status().isOk) }
        report.append("-- the list's page of 50 through the API (median of 5): $listMs ms\n")
        report.append("-- one quincena's attendance, 9 000 rows, through the API (median of 5): $readMs ms\n\n")

        val ids =
            TestTenants.asOwner(t) { connection ->
                connection.createStatement().use { s ->
                    s.executeQuery("SELECT id FROM payroll_period WHERE tenant_id = '$t' ORDER BY start_date DESC, kind, id LIMIT 50").use {
                        generateSequence { if (it.next()) it.getString(1) else null }.toList()
                    }
                }
            }
        val idList = ids.joinToString(",")
        val plan =
            tenantTransaction.execute(t) {
                jdbc.sql("SET LOCAL max_parallel_workers_per_gather = 0").update()
                jdbc
                    .sql(
                        "EXPLAIN (ANALYZE, BUFFERS) SELECT p.id, " +
                            "(SELECT coalesce(sum(i.row_count), 0) FROM attendance_import i WHERE i.tenant_id = p.tenant_id " +
                            "AND i.period_id = p.id) AS row_count, (SELECT count(*) FROM payroll_novelty n " +
                            "WHERE n.tenant_id = p.tenant_id " +
                            "AND n.period_id = p.id) AS novelties FROM payroll_period p " +
                            "WHERE p.tenant_id = '$t' AND p.id = ANY('{$idList}'::uuid[]) ORDER BY p.id",
                    ).query(String::class.java)
                    .list()
                    .joinToString("\n")
            }
        report
            .append(
                "-- the counts of a page of 50 (PayrollPeriodService.counts)\n",
            ).append(plan.lines().joinToString("\n") { "--   $it" })
        File("build").mkdirs()
        File("build/attendance-plans.txt").writeText(report.toString())
        println(report)
        assertTrue(plan.contains("attendance_import_period_idx"), plan)
    }

    private companion object {
        const val CUSTOMER = "CLI-2026-000001"
    }
}
