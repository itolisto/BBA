package com.bbacore.payroll.prl

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.time.Instant
import java.util.UUID

/**
 * V338 HR-3 stage A (BR-PRL-077..079; UC-PRL-112..119): the file-change requests in five scopes, their drafts, return, close and
 * authorisation. The database's guard and unique indexes are broken as the owner role. Every person is invented; the clock is pinned
 * in December 2026, inside the year the minimum wages are loaded for.
 */
class FileChangeApiTest : AbstractApiTest() {
    private val files = "/api/v1/payroll/employees"
    private val changes = "/api/v1/payroll/file-changes"

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-12-10T18:00:00Z"))
    }

    private var cuis = 4_900_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val hr =
            signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE, "employee.read", "employee.create")
        val hr2 = signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE)
        val approver = signedIn(tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.READ)
        val boss = signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE, PrlPermissions.CHANGE_APPROVE)
        val reader = signedIn(tenant, PrlPermissions.READ)
        val verifier = signedIn(tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.READ, "employee.verify")
        val employeeAdmin = signedIn(tenant, PrlPermissions.READ, "employee.read", "employee.update")
        val nobody = signedIn(tenant, "employee.read")
        val linkedPerson = TestUsers.createUser(tenant, PrlPermissions.CHANGE_APPROVE, PrlPermissions.READ)
        val linked = client().also { it.signIn(linkedPerson.email) }
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        private val periods = mutableMapOf<String, UUID>()
        private var runNumber = 0
        private val validator = UUID.randomUUID()

        fun owner(vararg sql: String) =
            TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.executeUpdate(it) } } }

        /** A file's phone moved behind a request's back, as the owner role: the request flow cannot while a request of the scope is open. */
        fun movePhone(
            file: String,
            phone: String,
        ) = owner("UPDATE payroll_employee SET phone = '$phone', version = version + 1 WHERE id = '$file'")

        fun refusedWith(vararg sql: String): String =
            (runCatching { owner(*sql) }.exceptionOrNull() as SQLException?)?.message ?: error("not refused: ${sql.toList()}")

        fun <T> query(
            sql: String,
            vararg parameters: Any?,
            read: (java.sql.ResultSet) -> T,
        ): List<T> =
            TestTenants.asOwner(tenant) { connection ->
                connection.prepareStatement(sql).use { statement ->
                    parameters.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
                    statement.executeQuery().use { rows -> buildList { while (rows.next()) add(read(rows)) } }
                }
            }

        fun file(
            code: String,
            hire: String = "2026-02-01",
            salary: Long = 400_228,
            frequency: String = "QUINCENAL",
            workCentre: String = "CE1",
            scheme: String = "TURNOS",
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
                        """"position":"Puesto demo","hireDate":"$hire","workCentre":"$workCentre","activity":"NO_AGRICOLA",""" +
                        """"branchId":"$branch","monthlySalary":$salary}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        }

        fun employeeOf(file: String): String = hr.get("$files/$file").read("$.employee.id")

        fun body(
            scope: String?,
            before: String,
            after: String,
            support: String? = "Acta 2026-001",
            draft: Boolean? = null,
        ): String =
            buildString {
                append("{")
                if (scope != null) append(""""scope":"$scope",""")
                append(""""before":{$before},"after":{$after}""")
                if (support != null) append(""","support":"$support"""")
                if (draft != null) append(""","draft":$draft""")
                append("}")
            }

        fun propose(
            file: String,
            scope: String,
            before: String,
            after: String,
            support: String? = "Acta 2026-001",
            draft: Boolean? = null,
            client: TestClient = hr,
        ): ResultActions = client.post("$files/$file/file-changes", body(scope, before, after, support, draft), key())

        fun proposeId(
            file: String,
            scope: String,
            before: String,
            after: String,
            support: String? = "Acta 2026-001",
            draft: Boolean? = null,
            client: TestClient = hr,
        ): String = propose(file, scope, before, after, support, draft, client).andExpect(status().isCreated).read("$.id")

        /** A `LIBRO` request: the quickest valid one. */
        fun libro(
            file: String,
            nationality: String = "Guatemalteca",
            client: TestClient = hr,
        ): String = proposeId(file, "LIBRO", """"nationality":null""", """"nationality":"$nationality"""", null, client = client)

        fun act(
            id: String,
            action: String,
            client: TestClient = approver,
            version: Int? = 1,
            body: String? = null,
        ): ResultActions = client.post("$changes/$id/$action", body, version?.let { mapOf("If-Match" to "\"$it\"") } ?: emptyMap())

        fun approve(
            id: String,
            client: TestClient = approver,
            version: Int? = 1,
            body: String? = null,
        ) = act(id, "approve", client, version, body)

        fun returnIt(
            id: String,
            note: String? = "Falta el acta firmada",
            client: TestClient = approver,
            version: Int? = 1,
        ) = act(id, "return", client, version, note?.let { """{"note":"$it"}""" } ?: "{}")

        fun close(
            id: String,
            note: String? = "El acta no corresponde",
            client: TestClient = approver,
            version: Int? = 1,
        ) = act(id, "close", client, version, note?.let { """{"note":"$it"}""" } ?: "{}")

        /** A run of the file's frequency past `BORRADOR` whose period holds the pinned day (2026-12-10). */
        fun run(
            status: String,
            frequency: String = "QUINCENAL",
        ): UUID {
            val monthly = frequency == "MENSUAL"
            val end = if (monthly) "2026-12-31" else "2026-12-15"
            val kind = if (monthly) "MES" else "Q1"
            val period =
                periods.getOrPut(frequency) {
                    UUID.randomUUID().also { id ->
                        owner(
                            "INSERT INTO payroll_period (id, tenant_id, kind, period_month, start_date, end_date, novelty_status) " +
                                "VALUES ('$id', '$tenant', '$kind', '2026-12-01', '2026-12-01', '$end', 'ABIERTO')",
                            "UPDATE payroll_period SET novelty_status = 'VALIDADO', validated_by = '$validator', " +
                                "validated_at = TIMESTAMPTZ '2026-12-01T00:00:00Z', version = version + 1 WHERE id = '$id'",
                        )
                    }
                }
            val run = UUID.randomUUID()
            val preparer = UUID.randomUUID()
            val round = UUID.randomUUID()
            owner(
                "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, frequency, status, prepared_by, " +
                    "validated_by, validated_at, gross, deductions, net, employer_cost, provisions, employee_count, line_count, " +
                    "created_by) VALUES ('$run', '$tenant', 'NOM-2026-${"%06d".format(++runNumber)}', '$period', '$end', " +
                    "'ORDINARIA', '$frequency', 'BORRADOR', '$preparer', '$validator', " +
                    "TIMESTAMPTZ '2026-12-01T00:00:00Z', 0, 0, 0, 0, 0, 0, 0, '$preparer')",
            )
            if (status != "BORRADOR") {
                owner(
                    "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, step_count) " +
                        "VALUES ('$round', '$tenant', 'PAYROLL', '$run', 1, now(), 2)",
                    "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                        "VALUES ('$tenant', '$round', 'SUBMIT', '$preparer', now())",
                    "ALTER TABLE payroll_run DISABLE TRIGGER payroll_run_check_tg",
                    "UPDATE payroll_run SET status = '$status', submitted_by = '$preparer', round_id = '$round', " +
                        "version = version + 1 WHERE id = '$run'",
                    "ALTER TABLE payroll_run ENABLE TRIGGER payroll_run_check_tg",
                )
            }
            return run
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

    /** A 400 whose `fieldErrors` carry [code] on [field]. */
    private fun ResultActions.expectField(
        field: String,
        code: String,
    ): ResultActions {
        expectError(400, "VALIDATION_FAILED")
        val found = JsonPath.read<List<String>>(body(), "$.fieldErrors[?(@.field=='$field')].code")
        assertTrue(code in found, "$field should carry $code, got ${body()}")
        return this
    }

    private fun Company.fileRow(file: String): Map<String, Any?> =
        query(
            "SELECT phone, address, position, department, nationality, gender, payment_method, version FROM payroll_employee " +
                "WHERE id = ?::uuid",
            file,
        ) {
            mapOf(
                "phone" to it.getString(1),
                "address" to it.getString(2),
                "position" to it.getString(3),
                "department" to it.getString(4),
                "nationality" to it.getString(5),
                "gender" to it.getString(6),
                "paymentMethod" to it.getString(7),
                "version" to it.getLong(8),
            )
        }.single()

    private fun Company.changeRow(id: String): Map<String, Any?> =
        query("SELECT status, revision, round_id::text, version FROM payroll_file_change WHERE id = ?::uuid", id) {
            mapOf("status" to it.getString(1), "revision" to it.getInt(2), "round" to it.getString(3), "version" to it.getLong(4))
        }.single()

    private fun Company.roundStatus(round: String): String =
        query("SELECT status FROM approval_round WHERE id = ?::uuid", round) { it.getString(1) }.single()

    // ---- UC-PRL-112 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-112-01 a request in each scope`() {
        val c = Company()
        val file = c.file("FC-1")
        val before = c.fileRow(file)
        val ids =
            listOf(
                c.propose(file, "IDENTIDAD", """"phone":null""", """"phone":"5555-0001""""),
                c.propose(file, "CONTRATO", """"position":"Puesto demo"""", """"position":"Supervisor demo""""),
                c.propose(file, "PAGO", """"paymentMethod":"TRANSFERENCIA"""", """"paymentMethod":"CHEQUE""""),
                c.propose(file, "ORGANIZACION", """"department":null""", """"department":"Operaciones""""),
                c.propose(file, "LIBRO", """"gender":null""", """"gender":"F"""", support = null),
            ).mapIndexed { index, request ->
                request.andExpect(status().isCreated).andExpect(header().string("ETag", "\"1\""))
                assertEquals("PENDIENTE", request.read<String>("$.status"))
                assertEquals(1, request.read<Int>("$.revision"))
                assertEquals("FI-2026-%06d".format(index + 1), request.read<String>("$.number"))
                val round = request.read<String>("$.roundId")
                assertEquals("OPEN", c.roundStatus(round))
                assertEquals(
                    listOf("SUBMIT"),
                    c.query("SELECT kind FROM approval_step WHERE round_id = ?::uuid", round) { it.getString(1) },
                )
                assertEquals(
                    "PAYROLL_FILE_CHANGE",
                    c.query("SELECT subject_type FROM approval_round WHERE id = ?::uuid", round) { it.getString(1) }.single(),
                )
                request.read<String>("$.id")
            }
        assertEquals(5, ids.size)
        assertEquals(before, c.fileRow(file), "nothing applies before the authorisation")
        assertEquals(5, auditEvents(c.tenant, "payroll_file_change.propose").size)
    }

    @Test
    fun `TC-PRL-112-02 the body's shape`() {
        val c = Company()
        val file = c.file("FC-2")
        val long31 = "5".repeat(31)
        c.hr
            .post(
                "$files/$file/file-changes",
                c.body("OTRO", """"phone":null""", """"phone":"1""""),
                key(),
            ).expectField("scope", "NOT_ALLOWED_VALUE")
        c.propose(file, "LIBRO", """"phone":null""", """"phone":"1"""", null).expectField("after.phone", "UNKNOWN_FIELD")
        c.propose(file, "LIBRO", """"gender":null""", """"nationality":"X"""", null).expectField("before", "REQUIRED")
        c.propose(file, "IDENTIDAD", """"phone":null""", """"phone":"5555-1"""", "ab").expectField("support", "TOO_SHORT")
        c.propose(file, "IDENTIDAD", """"phone":null""", """"phone":"5555-1"""", null).expectField("support", "REQUIRED")
        c.propose(file, "IDENTIDAD", """"phone":null""", """"phone":"$long31"""").expectField("after.phone", "TOO_LONG")
        c.propose(file, "CONTRATO", """"position":"Puesto demo"""", """"position":null""").expectField("after.position", "REQUIRED")
        c
            .propose(file, "ORGANIZACION", """"branchId":"${c.branch}"""", """"branchId":"${UUID.randomUUID()}"""")
            .expectField("after.branchId", "REFERENCE_NOT_FOUND")
        c
            .propose(
                file,
                "IDENTIDAD",
                """"licenceStatus":null,"licenceNumber":null""",
                """"licenceStatus":"NO","licenceNumber":"L-1"""",
            ).expectField("after.licenceStatus", "NOT_ALLOWED_VALUE")
        c
            .propose(file, "PAGO", """"bankAccountNumber":null""", """"bankAccountNumber":"001-234567-8"""")
            .expectField("after.bankName", "REQUIRED")
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_file_change") { it.getLong(1) }.single(), "nothing saved")
    }

    @Test
    fun `TC-PRL-112-03 the seen values are stale`() {
        val c = Company()
        val file = c.file("FC-3")
        c.movePhone(file, "5555-0002")
        c
            .propose(file, "IDENTIDAD", """"phone":null""", """"phone":"5555-0003"""")
            .expectError(409, "PRL_REQUEST_STALE")
            .andExpect(jsonPath("$.params.fields[0]").value("phone"))
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_file_change") { it.getLong(1) }.single())
        assertEquals(0L, c.query("SELECT count(*) FROM number_sequence WHERE type = 'FI'") { it.getLong(1) }.single(), "no number taken")
    }

    @Test
    fun `TC-PRL-112-04 nothing changes`() {
        val c = Company()
        val file = c.file("FC-4")
        c.movePhone(file, "5555-0002")
        c.propose(file, "IDENTIDAD", """"phone":"5555-0002"""", """"phone":"5555-0002"""").expectError(422, "PRL_FILE_CHANGE_NO_CHANGE")
        val request =
            c
                .propose(
                    file,
                    "IDENTIDAD",
                    """"phone":"5555-0002","address":null""",
                    """"phone":"5555-0002","address":"Zona 1 demo"""",
                ).andExpect(status().isCreated)
        request.andExpect(jsonPath("$.after.address").value("Zona 1 demo")).andExpect(jsonPath("$.after.phone").doesNotExist())
        request.andExpect(jsonPath("$.before.phone").doesNotExist())
    }

    @Test
    fun `TC-PRL-112-05 one open request per employee and scope`() {
        val c = Company()
        val file = c.file("FC-5")
        val pago = """"paymentMethod":"TRANSFERENCIA"""" to """"paymentMethod":"CHEQUE""""
        val first = c.proposeId(file, "PAGO", pago.first, pago.second)
        c
            .propose(file, "PAGO", pago.first, pago.second)
            .expectError(409, "PRL_FILE_CHANGE_OPEN")
            .andExpect(jsonPath("$.params.change").value(first))
        c.propose(file, "PAGO", pago.first, pago.second, draft = true).expectError(409, "PRL_FILE_CHANGE_OPEN")
        c.libro(file)
        c.returnIt(first).andExpect(status().isOk)
        c.propose(file, "PAGO", pago.first, pago.second).expectError(409, "PRL_FILE_CHANGE_OPEN") // a DEVUELTA is open
        val update = c.hr.put("$changes/$first", c.body(null, pago.first, pago.second), "\"2\"").andExpect(status().isOk)
        c.close(first, version = update.read<Int>("$.version")).andExpect(status().isOk)
        c.propose(file, "PAGO", pago.first, pago.second).andExpect(status().isCreated)
        val message =
            c.refusedWith(
                "INSERT INTO payroll_file_change (id, tenant_id, number, payroll_employee_id, scope, before, after, status, proposed_by, " +
                    "created_by, updated_by) VALUES ('${UUID.randomUUID()}', '${c.tenant}', 'FI-2026-900001', '$file', 'PAGO', " +
                    "'{\"paymentMethod\":\"TRANSFERENCIA\"}', '{\"paymentMethod\":\"CHEQUE\"}', 'BORRADOR', '${UUID.randomUUID()}', " +
                    "'${UUID.randomUUID()}', '${UUID.randomUUID()}')",
            )
        assertTrue(message.contains("payroll_file_change_open_uq"), message)
    }

    @Test
    fun `TC-PRL-112-06 a draft`() {
        val c = Company()
        val file = c.file("FC-6")
        val draft = c.propose(file, "IDENTIDAD", """"phone":null""", """"phone":"5555-0004"""", support = null, draft = true)
        draft.andExpect(status().isCreated)
        assertEquals("BORRADOR", draft.read<String>("$.status"))
        assertNull(draft.read<String?>("$.roundId"))
        assertEquals(1, draft.read<Int>("$.revision"))
        assertEquals("FI-2026-000001", draft.read<String>("$.number"))
        assertEquals(
            0L,
            c.query("SELECT count(*) FROM approval_round WHERE subject_type = 'PAYROLL_FILE_CHANGE'") { it.getLong(1) }.single(),
        )
        assertNull(c.fileRow(file)["phone"])
        assertEquals(1, auditEvents(c.tenant, "payroll_file_change.draft").size)
        c
            .propose(file, "CONTRATO", """"position":"Puesto demo"""", """"position":null""", support = null, draft = true)
            .expectField("after.position", "REQUIRED")
    }

    @Test
    fun `TC-PRL-112-07 a run is past BORRADOR`() {
        val c = Company()
        val file = c.file("FC-7")
        val monthly = c.file("FC-7B", frequency = "MENSUAL")
        c.run("BORRADOR", frequency = "MENSUAL")
        val locked = c.run("EN_REVISION")
        c
            .propose(file, "ORGANIZACION", """"department":null""", """"department":"Operaciones"""")
            .expectError(409, "PRL_FILE_CHANGE_RUN_LOCKED")
            .andExpect(jsonPath("$.params.run").value(locked.toString()))
        c.propose(file, "LIBRO", """"gender":null""", """"gender":"F"""", null).expectError(409, "PRL_FILE_CHANGE_RUN_LOCKED")
        c
            .propose(
                file,
                "CONTRATO",
                """"overtimeAllowed":false""",
                """"overtimeAllowed":true""",
            ).expectError(409, "PRL_FILE_CHANGE_RUN_LOCKED")
        c.propose(file, "CONTRATO", """"position":"Puesto demo"""", """"position":"Jefe demo"""").andExpect(status().isCreated)
        c.propose(file, "IDENTIDAD", """"phone":null""", """"phone":"5555-0005"""").andExpect(status().isCreated)
        c
            .propose(file, "ORGANIZACION", """"department":null""", """"department":"Operaciones"""", support = null, draft = true)
            .andExpect(status().isCreated)
        // A run of another frequency, or one still in BORRADOR, holds nothing back.
        c.propose(monthly, "ORGANIZACION", """"department":null""", """"department":"Operaciones"""").andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-112-08 the minimum wage`() {
        clock.setTo(Instant.parse("2027-01-01T05:58:00Z")) // 23:50 of 2026-12-31 in Guatemala, before the people sign in
        val c = Company()
        val file = c.file("FC-8", salary = 381_690, workCentre = "CE2")
        c
            .propose(file, "CONTRATO", """"workCentre":"CE2"""", """"workCentre":"CE1"""")
            .expectError(422, "PRL_SALARY_BELOW_MINIMUM")
            .andExpect(jsonPath("$.params.minimum").value(400_228))
            .andExpect(jsonPath("$.params.key").value("SALARIO_MINIMO_CE1_NO_AGRICOLA"))
        // The first minutes of 2027 in Guatemala: no minimum is loaded for the year yet.
        clock.setTo(Instant.parse("2027-01-01T06:01:00Z"))
        c.hr.get("$files/$file")
        c
            .propose(file, "CONTRATO", """"workCentre":"CE2"""", """"workCentre":"CE1"""")
            .expectError(422, "PRL_LEGAL_PARAMETER_MISSING")
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_file_change") { it.getLong(1) }.single())
    }

    @Test
    fun `TC-PRL-112-09 ended file, no permission, another tenant, replay`() {
        val c = Company()
        val gone = c.file("FC-9A")
        TerminationFixtures.terminate(c.tenant, gone, "2026-12-05")
        c
            .propose(gone, "LIBRO", """"gender":null""", """"gender":"F"""", null)
            .expectError(409, "PRL_EMPLOYEE_NOT_ACTIVE")
        val file = c.file("FC-9B")
        c
            .propose(file, "LIBRO", """"gender":null""", """"gender":"F"""", null, client = c.reader)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll.employee"))
        val other = Company()
        val foreign = other.file("FC-9C")
        c.propose(foreign, "LIBRO", """"gender":null""", """"gender":"F"""", null).expectError(404, "RESOURCE_NOT_FOUND")
        val replay = key()
        val request = c.body("LIBRO", """"gender":null""", """"gender":"F"""", null)
        val first = c.hr.post("$files/$file/file-changes", request, replay).andExpect(status().isCreated)
        val second = c.hr.post("$files/$file/file-changes", request, replay).andExpect(status().isCreated)
        assertEquals(first.read<String>("$.id"), second.read<String>("$.id"))
        c
            .hr
            .post("$files/$file/file-changes", c.body("LIBRO", """"gender":null""", """"gender":"M"""", null), replay)
            .andExpect(status().`is`(422))
        assertEquals(1L, c.query("SELECT count(*) FROM payroll_file_change") { it.getLong(1) }.single(), "one request for the key")
    }

    @Test
    fun `TC-PRL-112-10 the employer's IGSS number`() {
        val c = Company()
        val one = c.file("FC-10A")
        val two = c.file("FC-10B")
        val first = c.proposeId(one, "IDENTIDAD", """"employerIgssNumber":null""", """"employerIgssNumber":"123456"""")
        c
            .propose(two, "IDENTIDAD", """"employerIgssNumber":null""", """"employerIgssNumber":"654321"""")
            .expectError(409, "PRL_FILE_CHANGE_OPEN")
            .andExpect(jsonPath("$.params.change").value(first))
        c
            .propose(two, "IDENTIDAD", """"employerIgssNumber":null""", """"employerIgssNumber":"654321"""", draft = true)
            .andExpect(status().isCreated)
        val three = c.file("FC-10C")
        c.propose(three, "IDENTIDAD", """"igssNumber":null""", """"igssNumber":"2"""").andExpect(status().isCreated)
        // The database: a second PENDIENTE change of the number, written by the owner role with its own round.
        val request = UUID.randomUUID()
        val round = UUID.randomUUID()
        val proposer = UUID.randomUUID()
        val four = c.file("FC-10D")
        val message =
            c.refusedWith(
                "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, step_count) " +
                    "VALUES ('$round', '${c.tenant}', 'PAYROLL_FILE_CHANGE', '$request', 1, now(), 1)",
                "INSERT INTO approval_step (tenant_id, round_id, kind, actor_id, occurred_at) " +
                    "VALUES ('${c.tenant}', '$round', 'SUBMIT', '$proposer', now())",
                "INSERT INTO payroll_file_change (id, tenant_id, number, payroll_employee_id, scope, before, after, support, status, " +
                    "round_id, proposed_by, created_by, updated_by) VALUES ('$request', '${c.tenant}', 'FI-2026-900002', '$four', " +
                    "'IDENTIDAD', '{\"employerIgssNumber\":null}', '{\"employerIgssNumber\":\"999\"}', 'Acta 2026-009', 'PENDIENTE', " +
                    "'$round', '$proposer', '$proposer', '$proposer')",
            )
        assertTrue(message.contains("payroll_file_change_employer_igss_uq"), message)
    }

    // ---- UC-PRL-113 ------------------------------------------------------------------------------------------------------------

    private val phone = """"phone":null""" to """"phone":"5555-0010""""

    @Test
    fun `TC-PRL-113-01 complete a draft and send it`() {
        val c = Company()
        val file = c.file("FC-11")
        val draft = c.propose(file, "IDENTIDAD", phone.first, phone.second, support = null, draft = true).andExpect(status().isCreated)
        val sent =
            c.hr
                .put("$changes/${draft.read<String>("$.id")}", c.body(null, phone.first, phone.second, "Acta 2026-010", false), "\"1\"")
                .andExpect(status().isOk)
        assertEquals("PENDIENTE", sent.read<String>("$.status"))
        assertEquals(2, sent.read<Int>("$.revision"))
        assertEquals(draft.read<String>("$.number"), sent.read<String>("$.number"))
        assertEquals("OPEN", c.roundStatus(sent.read("$.roundId")))
        assertEquals(
            listOf("SUBMIT"),
            c.query("SELECT kind FROM approval_step WHERE round_id = ?::uuid", sent.read<String>("$.roundId")) { it.getString(1) },
        )
        assertEquals(
            listOf(1),
            c.query(
                "SELECT revision FROM payroll_request_revision WHERE subject_id = ?::uuid",
                draft.read<String>("$.id"),
            ) { it.getInt(1) },
        )
        assertEquals(1, auditEvents(c.tenant, "payroll_file_change.send").size)
    }

    @Test
    fun `TC-PRL-113-02 correct a returned request`() {
        val c = Company()
        val file = c.file("FC-12")
        val id = c.proposeId(file, "IDENTIDAD", phone.first, phone.second)
        c.returnIt(id, "Falta el acta firmada").andExpect(status().isOk)
        val first = c.hr.put("$changes/$id", c.body(null, phone.first, """"phone":"5555-0011""""), "\"2\"").andExpect(status().isOk)
        assertEquals("PENDIENTE", first.read<String>("$.status"))
        assertEquals(2, first.read<Int>("$.revision"))
        assertNull(first.read<String?>("$.decisionNote"))
        assertNull(first.read<String?>("$.decidedBy"))
        c.returnIt(id, "Corregir el telefono", version = first.read("$.version")).andExpect(status().isOk)
        val second =
            c.hr
                .put(
                    "$changes/$id",
                    c.body(null, phone.first, """"phone":"5555-0012""""),
                    "\"${first.read<Int>("$.version") + 1}\"",
                ).andExpect(status().isOk)
        assertEquals(3, second.read<Int>("$.revision"))
        val detail = c.hr.get("$changes/$id").andExpect(status().isOk)
        assertEquals(listOf("OPEN", "REJECTED", "REJECTED"), detail.read<List<String>>("$.rounds[*].status"))
        assertEquals(listOf(3, 2, 1), detail.read<List<Int>>("$.rounds[*].number"))
        assertEquals(listOf("Falta el acta firmada", "Corregir el telefono"), detail.read<List<String>>("$.revisions[*].note"))
        assertEquals("5555-0010", detail.read<String>("$.revisions[0].snapshot.after.phone"))
    }

    @Test
    fun `TC-PRL-113-03 a draft stays a draft, a returned one cannot`() {
        val c = Company()
        val file = c.file("FC-13")
        val draft = c.propose(file, "IDENTIDAD", phone.first, phone.second, support = null, draft = true).andExpect(status().isCreated)
        val id = draft.read<String>("$.id")
        val saved =
            c.hr.put("$changes/$id", c.body(null, phone.first, """"phone":"5555-0013"""", null, true), "\"1\"").andExpect(status().isOk)
        assertEquals("BORRADOR", saved.read<String>("$.status"))
        assertEquals(1, saved.read<Int>("$.revision"))
        assertNull(saved.read<String?>("$.roundId"))
        assertEquals(2, saved.read<Int>("$.version"))
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_request_revision") { it.getLong(1) }.single())
        val other = c.proposeId(file, "LIBRO", """"gender":null""", """"gender":"F"""", null)
        c.returnIt(other).andExpect(status().isOk)
        c.hr
            .put(
                "$changes/$other",
                c.body(null, """"gender":null""", """"gender":"M"""", null, true),
                "\"2\"",
            ).expectField("draft", "NOT_ALLOWED_VALUE")
    }

    @Test
    fun `TC-PRL-113-04 the refusals`() {
        val c = Company()
        val file = c.file("FC-14")
        val pending = c.proposeId(file, "IDENTIDAD", phone.first, phone.second)
        c.hr
            .put("$changes/$pending", c.body(null, phone.first, phone.second), "\"1\"")
            .expectError(409, "PRL_FILE_CHANGE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("PENDIENTE"))
        val draft = c.proposeId(file, "LIBRO", """"gender":null""", """"gender":"F"""", null, draft = true)
        c.hr2
            .put(
                "$changes/$draft",
                c.body(null, """"gender":null""", """"gender":"M"""", null, true),
                "\"1\"",
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.reason").value("NOT_PROPOSER"))
        // A returned request whose value was changed since is stale.
        c.returnIt(pending).andExpect(status().isOk)
        c.movePhone(file, "5555-0099")
        c.hr.put("$changes/$pending", c.body(null, phone.first, phone.second), "\"2\"").expectError(409, "PRL_REQUEST_STALE")
        c.hr.put("$changes/$pending", c.body(null, """"phone":"5555-0099"""", phone.second), "\"1\"").expectError(412, "VERSION_CONFLICT")
        c.hr.put("$changes/$pending", c.body(null, """"phone":"5555-0099"""", phone.second), null).expectError(428, "VERSION_REQUIRED")
        // A draft sent while a run is past BORRADOR.
        val organisation = c.proposeId(file, "ORGANIZACION", """"department":null""", """"department":"Operaciones"""", null, draft = true)
        c.run("EN_REVISION")
        c.hr
            .put(
                "$changes/$organisation",
                c.body(null, """"department":null""", """"department":"Operaciones"""", "Acta 2026-011", false),
                "\"1\"",
            ).expectError(409, "PRL_FILE_CHANGE_RUN_LOCKED")
        val foreign = Company()
        val foreignId = foreign.libro(foreign.file("FC-14B"))
        c.hr
            .put(
                "$changes/$foreignId",
                c.body(null, """"nationality":null""", """"nationality":"Peruana""""),
                "\"1\"",
            ).expectError(404, "RESOURCE_NOT_FOUND")
    }

    // ---- UC-PRL-114 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-114-01 discard a draft`() {
        val c = Company()
        val file = c.file("FC-15")
        val id = c.proposeId(file, "LIBRO", """"gender":null""", """"gender":"F"""", null, draft = true)
        val discarded = c.hr.post("$changes/$id/discard", null, mapOf("If-Match" to "\"1\"")).andExpect(status().isOk)
        assertEquals("DESCARTADA", discarded.read<String>("$.status"))
        assertEquals(2, discarded.read<Int>("$.version"))
        assertNull(discarded.read<String?>("$.roundId"))
        assertEquals(1, auditEvents(c.tenant, "payroll_file_change.discard").size)
        c.proposeId(file, "LIBRO", """"gender":null""", """"gender":"F"""", null)
        c.hr.post("$changes/$id/discard", null, mapOf("If-Match" to "\"2\"")).expectError(409, "PRL_FILE_CHANGE_STATUS_INVALID")
    }

    @Test
    fun `TC-PRL-114-02 the refusals`() {
        val c = Company()
        val file = c.file("FC-16")
        val pending = c.libro(file)
        c.hr
            .post("$changes/$pending/discard", null, mapOf("If-Match" to "\"1\""))
            .expectError(409, "PRL_FILE_CHANGE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("PENDIENTE"))
        val draft = c.proposeId(file, "IDENTIDAD", phone.first, phone.second, null, draft = true)
        c.hr2
            .post("$changes/$draft/discard", null, mapOf("If-Match" to "\"1\""))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.reason").value("NOT_PROPOSER"))
        c.reader.post("$changes/$draft/discard", null, mapOf("If-Match" to "\"1\"")).expectError(403, "AUTH_FORBIDDEN")
        c.hr.post("$changes/$draft/discard", null, mapOf("If-Match" to "\"7\"")).expectError(412, "VERSION_CONFLICT")
        c.hr.post("$changes/$draft/discard", null).expectError(428, "VERSION_REQUIRED")
        val foreign = Company()
        val foreignDraft = foreign.proposeId(foreign.file("FC-16B"), "LIBRO", """"gender":null""", """"gender":"F"""", null, draft = true)
        c.hr.post("$changes/$foreignDraft/discard", null, mapOf("If-Match" to "\"1\"")).expectError(404, "RESOURCE_NOT_FOUND")
        assertEquals("BORRADOR", c.changeRow(draft)["status"])
    }

    // ---- UC-PRL-115, UC-PRL-116 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-115-01 filters, sort and the permission`() {
        val c = Company()
        val one = c.file("FC-17")
        val two = c.file("FC-18")
        val libro = c.libro(one)
        val identity = c.proposeId(one, "IDENTIDAD", phone.first, phone.second, null, draft = true)
        val closed = c.libro(two)
        c.close(closed).andExpect(status().isOk)
        c.proposeId(two, "CONTRATO", """"position":"Puesto demo"""", """"position":"Jefe demo"""")
        val foreign = Company()
        foreign.libro(foreign.file("FC-17B"))
        val all = c.reader.get(changes).andExpect(status().isOk)
        assertEquals(4, all.read<Int>("$.page.total"))
        assertEquals(all.read<List<String>>("$.items[*].number").sortedDescending(), all.read<List<String>>("$.items[*].number"))
        c.reader.get(changes, "status" to "PENDIENTE").andExpect(jsonPath("$.page.total").value(2))
        c.reader.get(changes, "status" to "PENDIENTE", "status" to "BORRADOR").andExpect(jsonPath("$.page.total").value(3))
        c.reader.get(changes, "scope" to "LIBRO").andExpect(jsonPath("$.page.total").value(2))
        c.reader.get(changes, "employeeId" to one).andExpect(jsonPath("$.page.total").value(2))
        c.reader.get(changes, "sort" to "number").andExpect(jsonPath("$.items[0].id").value(libro))
        c.reader.get(changes, "sort" to "-employeeCode").andExpect(jsonPath("$.items[0].employeeCode").value("FC-18"))
        assertNotNull(identity)
        c.reader.get(changes, "status" to "NOPE").expectError(400, "QUERY_PARAM_INVALID")
        c.reader.get(changes, "sort" to "support").expectError(400, "SORT_FIELD_INVALID")
        c.nobody
            .get(changes)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll.read"))
    }

    @Test
    fun `TC-PRL-115-02 the account number is masked`() {
        val c = Company()
        val file = c.file("FC-19")
        c.proposeId(
            file,
            "PAGO",
            """"bankName":null,"bankAccountType":null,"bankAccountNumber":null""",
            """"bankName":"Banco Demo","bankAccountType":"MONETARIA","bankAccountNumber":"001234567890"""",
        )
        c.reader.get(changes).andExpect(jsonPath("$.items[0].after.bankAccountNumber").value("****7890"))
        // Whole only to who the employee API shows it to (employee.update, employee.verify): not the proposer, not the file's readers.
        c.hr.get(changes).andExpect(jsonPath("$.items[0].after.bankAccountNumber").value("****7890"))
        c.employeeAdmin.get(changes).andExpect(jsonPath("$.items[0].after.bankAccountNumber").value("001234567890"))
    }

    @Test
    fun `TC-PRL-115-03 the approver sees the new number of a pending request only, never the number in force`() {
        val c = Company()
        val file = c.file("FC-40")
        val first =
            c.proposeId(
                file,
                "PAGO",
                """"bankName":null,"bankAccountType":null,"bankAccountNumber":null""",
                """"bankName":"Banco Demo","bankAccountType":"AHORRO","bankAccountNumber":"001234567890"""",
            )
        c.approve(first, client = c.verifier).andExpect(status().isOk)
        val second =
            c.proposeId(file, "PAGO", """"bankAccountNumber":"001234567890"""", """"bankAccountNumber":"009876543210"""")
        // The approver of the pending request sees what he authorises; the number in force stays masked.
        c.approver
            .get("$changes/$second")
            .andExpect(jsonPath("$.after.bankAccountNumber").value("009876543210"))
            .andExpect(jsonPath("$.before.bankAccountNumber").value("****7890"))
        c.hr.get("$changes/$second").andExpect(jsonPath("$.after.bankAccountNumber").value("****3210"))
        c.employeeAdmin.get("$changes/$second").andExpect(jsonPath("$.before.bankAccountNumber").value("001234567890"))
        // Once decided, the approver no longer sees it whole.
        c.approve(second, client = c.verifier).andExpect(status().isOk)
        c.approver.get("$changes/$second").andExpect(jsonPath("$.after.bankAccountNumber").value("****3210"))
        // The audit trail masks it for everyone.
        assertTrue(auditEvents(c.tenant, "payroll_file_change.approve").none { it.after!!.contains("009876543210") })
    }

    @Test
    fun `TC-PRL-116-01 a request with its revisions`() {
        val c = Company()
        val file = c.file("FC-20")
        val id = c.proposeId(file, "IDENTIDAD", phone.first, phone.second)
        c.returnIt(id, "Falta el acta firmada").andExpect(status().isOk)
        c.hr.put("$changes/$id", c.body(null, phone.first, """"phone":"5555-0014""""), "\"2\"").andExpect(status().isOk)
        val detail =
            c.reader
                .get("$changes/$id")
                .andExpect(status().isOk)
                .andExpect(header().string("ETag", "\"3\""))
        assertEquals(2, detail.read<Int>("$.revision"))
        assertEquals(1, detail.read<List<Any>>("$.revisions").size)
        assertEquals("Falta el acta firmada", detail.read<String>("$.revisions[0].note"))
        assertEquals("5555-0010", detail.read<String>("$.revisions[0].snapshot.after.phone"))
        assertEquals(listOf("OPEN", "REJECTED"), detail.read<List<String>>("$.rounds[*].status"))
        assertEquals(listOf("REJECT", "SUBMIT"), detail.read<List<String>>("$.rounds[1].steps[*].kind").sorted())
        assertEquals(
            listOf(true, true),
            detail.read<List<String?>>("$.rounds[1].steps[*].actor.name").map { it != null },
            "UX-6: each step names its actor",
        )
        assertEquals(detail.read<String>("$.proposedBy"), detail.read<String>("$.proposer.id"))
        assertNotNull(detail.read<String?>("$.proposer.name"))
    }

    @Test
    fun `TC-PRL-116-02 not found, no permission`() {
        val c = Company()
        val foreign = Company()
        val foreignId = foreign.libro(foreign.file("FC-21"))
        c.reader.get("$changes/$foreignId").expectError(404, "RESOURCE_NOT_FOUND")
        c.reader.get("$changes/not-an-id").expectError(404, "RESOURCE_NOT_FOUND")
        val own = c.libro(c.file("FC-22"))
        c.nobody
            .get("$changes/$own")
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll.read"))
    }

    // ---- UC-PRL-117 ------------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-117-01 IDENTIDAD applies at once`() {
        val c = Company()
        val file = c.file("FC-23")
        val partner = c.employeeOf(file)
        val newCui = (cuis++).toString()
        val id =
            c.proposeId(
                file,
                "IDENTIDAD",
                """"givenNames":null,"surnames":null,"cui":"${c.hr.get(
                    "/api/v1/employees/$partner",
                ).read<String>("$.cui")}","phone":null,""" +
                    """"birthDate":null,"igssNumber":null,"employerIgssNumber":null""",
                """"givenNames":"Ana Maria","surnames":"Demo Prueba","cui":"$newCui","phone":"5555-0015",""" +
                    """"birthDate":"1990-05-17","igssNumber":"12345","employerIgssNumber":"7788"""",
            )
        val version = c.fileRow(file)["version"] as Long
        val approved = c.approve(id).andExpect(status().isOk)
        assertEquals("AUTORIZADA", approved.read<String>("$.status"))
        assertEquals("APPROVED", c.roundStatus(approved.read("$.roundId")))
        assertEquals(
            listOf("APPROVE", "SUBMIT"),
            c
                .query(
                    "SELECT kind FROM approval_step WHERE round_id = ?::uuid",
                    approved.read<String>("$.roundId"),
                ) { it.getString(1) }
                .sorted(),
        )
        val row = c.fileRow(file)
        assertEquals("5555-0015", row["phone"])
        assertEquals(version + 1, row["version"])
        c.hr
            .get("$files/$file")
            .andExpect(jsonPath("$.givenNames").value("Ana Maria"))
            .andExpect(jsonPath("$.igssNumber").value("12345"))
            .andExpect(jsonPath("$.birthDate").value("1990-05-17"))
        c.hr
            .get("/api/v1/employees/$partner")
            .andExpect(jsonPath("$.name").value("Ana Maria Demo Prueba"))
            .andExpect(jsonPath("$.cui").value(newCui))
        c.approver.get("/api/v1/payroll/settings").andExpect(jsonPath("$.employerIgssNumber").value("7788"))
        assertEquals(1, auditEvents(c.tenant, "payroll_file_change.approve").size)
    }

    @Test
    fun `TC-PRL-117-02 CONTRATO and the minimum wage`() {
        clock.setTo(Instant.parse("2027-01-01T05:58:00Z")) // 23:50 of 2026-12-31 in Guatemala, before the people sign in
        val c = Company()
        val file = c.file("FC-24")
        val ok =
            c.proposeId(
                file,
                "CONTRATO",
                """"position":"Puesto demo","overtimeAllowed":false""",
                """"position":"Jefe demo","overtimeAllowed":true""",
            )
        c.approve(ok).andExpect(status().isOk)
        c.hr
            .get("$files/$file")
            .andExpect(jsonPath("$.position").value("Jefe demo"))
            .andExpect(jsonPath("$.overtimeAllowed").value(true))
        val events = auditEvents(c.tenant, "payroll_employee.update")
        assertEquals(1, events.size)
        assertTrue(events[0].before!!.contains("Puesto demo") && events[0].after!!.contains("Jefe demo"), events[0].toString())
        // The minimum is looked up again when it is authorised: the year turns before the approver acts, and no minimum is loaded.
        val move = c.proposeId(file, "CONTRATO", """"workCentre":"CE1"""", """"workCentre":"CE2"""")
        clock.setTo(Instant.parse("2027-01-01T06:01:00Z"))
        c.approve(move).expectError(422, "PRL_LEGAL_PARAMETER_MISSING")
        assertEquals("PENDIENTE", c.changeRow(move)["status"])
        assertEquals("OPEN", c.roundStatus(c.changeRow(move)["round"] as String))
        c.hr.get("$files/$file").andExpect(jsonPath("$.workCentre").value("CE1"))
    }

    @Test
    fun `TC-PRL-117-03 PAGO set by the proposer, verified by the approver`() {
        val c = Company()
        val file = c.file("FC-25")
        val partner = c.employeeOf(file)
        val id =
            c.proposeId(
                file,
                "PAGO",
                """"paymentMethod":"TRANSFERENCIA","bankName":null,"bankAccountType":null,"bankAccountNumber":null""",
                """"paymentMethod":"CHEQUE","bankName":"Banco Demo","bankAccountType":"AHORRO","bankAccountNumber":"009876543210"""",
            )
        val approved = c.approve(id, client = c.verifier).andExpect(status().isOk)
        assertEquals(true, approved.read<Boolean>("$.bankVerified"))
        assertEquals("CHEQUE", c.fileRow(file)["paymentMethod"])
        val employee = c.hr.get("/api/v1/employees/$partner")
        assertEquals("Banco Demo", employee.read<String>("$.bankName"))
        assertEquals(true, employee.read<Boolean>("$.bankVerified"))
        val proposer = c.query("SELECT proposed_by::text FROM payroll_file_change WHERE id = ?::uuid", id) { it.getString(1) }.single()
        assertEquals(proposer, employee.read<String>("$.bankDetailsSetBy"), "the details are set as the proposer")
        assertNotNull(employee.read<String>("$.bankVerifiedBy"))
        assertTrue(employee.read<String>("$.bankVerifiedBy") != proposer, "and verified by the approver")
        assertEquals(1, auditEvents(c.tenant, "employee.verify_bank").size)
        assertFalse(employee.body().contains(id), "the request id is no part of the record")
    }

    @Test
    fun `TC-PRL-117-04 the bank details stay unverified`() {
        val c = Company()
        val file = c.file("FC-26")
        val partner = c.employeeOf(file)
        val id =
            c.proposeId(
                file,
                "PAGO",
                """"bankName":null,"bankAccountType":null,"bankAccountNumber":null""",
                """"bankName":"Banco Demo","bankAccountType":"AHORRO","bankAccountNumber":"009876543210"""",
            )
        c.owner(
            "UPDATE employee SET user_id = (SELECT id FROM app_user WHERE email = '${c.linkedPerson.email}'), version = version + 1 " +
                "WHERE id = '$partner'",
        )
        val approved = c.approve(id, client = c.linked).andExpect(status().isOk).andExpect(jsonPath("$.status").value("AUTORIZADA"))
        assertEquals(false, approved.read<Boolean>("$.bankVerified"))
        val employee = c.hr.get("/api/v1/employees/$partner")
        assertEquals("Banco Demo", employee.read<String>("$.bankName"))
        assertEquals(false, employee.read<Boolean>("$.bankVerified"))
    }

    @Test
    fun `TC-PRL-117-09 only a change that carried the account number is verified, and only by an employee verifier`() {
        val c = Company()
        val file = c.file("FC-41")
        val partner = c.employeeOf(file)
        val set =
            c.proposeId(
                file,
                "PAGO",
                """"bankName":null,"bankAccountType":null,"bankAccountNumber":null""",
                """"bankName":"Banco Demo","bankAccountType":"AHORRO","bankAccountNumber":"009876543210"""",
            )
        // An approver who does not hold employee.verify authorises it and leaves the details unverified.
        c.approve(set).andExpect(status().isOk).andExpect(jsonPath("$.bankVerified").value(false))
        assertEquals(false, c.hr.get("/api/v1/employees/$partner").read<Boolean>("$.bankVerified"))
        // The same change by a verifier is verified (the approved change carried the number).
        val again =
            c.proposeId(
                file,
                "PAGO",
                """"bankName":"Banco Demo","bankAccountNumber":"009876543210"""",
                """"bankName":"Banco Otro","bankAccountNumber":"001112223334"""",
            )
        c.approve(again, client = c.verifier).andExpect(status().isOk).andExpect(jsonPath("$.bankVerified").value(true))
        // A change of the bank name alone never verifies: the approver saw no account number.
        val rename = c.proposeId(file, "PAGO", """"bankName":"Banco Otro"""", """"bankName":"Banco Tercero"""")
        c.approve(rename, client = c.verifier).andExpect(status().isOk).andExpect(jsonPath("$.bankVerified").value(false))
        val employee = c.hr.get("/api/v1/employees/$partner")
        assertEquals("Banco Tercero", employee.read<String>("$.bankName"))
        assertEquals(false, employee.read<Boolean>("$.bankVerified"))
    }

    @Test
    fun `TC-PRL-112-11 a proposer who cannot read the account number sends its masked form as before`() {
        val c = Company()
        val file = c.file("FC-42")
        val first =
            c.proposeId(
                file,
                "PAGO",
                """"bankName":null,"bankAccountType":null,"bankAccountNumber":null""",
                """"bankName":"Banco Demo","bankAccountType":"AHORRO","bankAccountNumber":"001234567890"""",
            )
        c.approve(first, client = c.verifier).andExpect(status().isOk)
        // The masked form of the number in force is accepted; another last four is stale.
        val stale = c.propose(file, "PAGO", """"bankAccountNumber":"****0000"""", """"bankAccountNumber":"009876543210"""")
        stale.expectError(409, "PRL_REQUEST_STALE")
        val second = c.proposeId(file, "PAGO", """"bankAccountNumber":"****7890"""", """"bankAccountNumber":"009876543210"""")
        c.approve(second, client = c.verifier).andExpect(status().isOk).andExpect(jsonPath("$.bankVerified").value(true))
    }

    @Test
    fun `TC-PRL-117-05 ORGANIZACION and LIBRO`() {
        val c = Company()
        val file = c.file("FC-27")
        val second = TestDimensions.branch(c.tenant, TestDimensions.region(c.tenant, "02"), "0201")
        val project = TestDimensions.project(c.tenant, "001")
        val organisation =
            c.proposeId(
                file,
                "ORGANIZACION",
                """"department":null,"branchId":"${c.branch}","projectId":null""",
                """"department":"Operaciones","branchId":"$second","projectId":"$project"""",
            )
        val libro =
            c.proposeId(
                file,
                "LIBRO",
                """"nationality":null,"gender":null""",
                """"nationality":"Guatemalteca","gender":"F"""",
                null,
            )
        c.approve(organisation).andExpect(status().isOk)
        c.approve(libro).andExpect(status().isOk)
        val row = c.fileRow(file)
        assertEquals("Operaciones", row["department"])
        c.hr
            .get("$files/$file")
            .andExpect(jsonPath("$.branchId").value(second.toString()))
            .andExpect(jsonPath("$.projectId").value(project.toString()))
        assertEquals("Guatemalteca", row["nationality"])
        assertEquals("F", row["gender"])
    }

    @Test
    fun `TC-PRL-117-06 the proposer never authorises`() {
        val c = Company()
        val own = c.libro(c.file("FC-28"), client = c.boss)
        c
            .approve(
                own,
                client = c.boss,
            ).expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        val row = c.changeRow(own)
        assertEquals("PENDIENTE", row["status"])
        assertEquals("OPEN", c.roundStatus(row["round"] as String))
        val message =
            c.refusedWith(
                "UPDATE payroll_file_change SET status = 'AUTORIZADA', decided_by = proposed_by, decided_at = now(), " +
                    "updated_by = proposed_by, version = version + 1 WHERE id = '$own'",
            )
        assertTrue(message.contains("who did not propose it") || message.contains("payroll_file_change_sod_ck"), message)
    }

    @Test
    fun `TC-PRL-117-07 the values moved, a run locks it`() {
        val c = Company()
        val file = c.file("FC-29")
        val moved = c.proposeId(file, "IDENTIDAD", phone.first, phone.second)
        c.movePhone(file, "5555-0077")
        c.approve(moved).expectError(409, "PRL_REQUEST_STALE").andExpect(jsonPath("$.params.fields[0]").value("phone"))
        assertEquals("PENDIENTE", c.changeRow(moved)["status"])
        val libro = c.libro(c.file("FC-30"))
        val run = c.run("EN_REVISION")
        c.approve(libro).expectError(409, "PRL_FILE_CHANGE_RUN_LOCKED").andExpect(jsonPath("$.params.run").value(run.toString()))
        assertEquals("OPEN", c.roundStatus(c.changeRow(libro)["round"] as String))
        // A CUI another employee has.
        val third = c.file("FC-31")
        val taken = c.hr.get("/api/v1/employees/${c.employeeOf(c.file("FC-32"))}").read<String>("$.cui")
        val current = c.hr.get("/api/v1/employees/${c.employeeOf(third)}").read<String>("$.cui")
        val duplicated = c.proposeId(third, "IDENTIDAD", """"cui":"$current"""", """"cui":"$taken"""")
        c.approve(duplicated).expectField("after.cui", "NOT_UNIQUE")
        assertEquals("PENDIENTE", c.changeRow(duplicated)["status"])
    }

    @Test
    fun `TC-PRL-117-08 the refusals`() {
        val c = Company()
        val done = c.libro(c.file("FC-33"))
        c.approve(done).andExpect(status().isOk)
        c
            .approve(
                done,
                version = 2,
            ).expectError(409, "PRL_FILE_CHANGE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("AUTORIZADA"))
        val gone = c.file("FC-34")
        val request = c.libro(gone)
        TerminationFixtures.terminate(c.tenant, gone, "2026-12-05")
        c.approve(request).expectError(409, "PRL_EMPLOYEE_NOT_ACTIVE")
        val foreign = Company()
        val foreignId = foreign.libro(foreign.file("FC-35"))
        c.approve(foreignId).expectError(404, "RESOURCE_NOT_FOUND")
        val own = c.libro(c.file("FC-36"))
        c.reader
            .post("$changes/$own/approve", null, mapOf("If-Match" to "\"1\""))
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll_change.approve"))
        c.approve(own, version = 9).expectError(412, "VERSION_CONFLICT")
        c.approve(own, version = null).expectError(428, "VERSION_REQUIRED")
    }

    // ---- UC-PRL-006 retired (V338 HR-3): what its tests checked, on the request ----------------------------------------------

    @Test
    fun `TC-PRL-112-12 the shapes the direct change refused are refused on the request`() {
        val c = Company()
        val file = c.file("FC-40")

        // A value refused is left out of `after`, so the body's own `after` and `before` come back REQUIRED too: only the fields' errors count.
        fun refused(vararg fields: Pair<String, String>) =
            FileChangeFixtures
                .propose(c.hr, file, *fields)
                .expectError(400, "VALIDATION_FAILED")
                .errors()
                .filter { it.first.startsWith("after.") }
                .toSet()
        // The payment method is never cleared and takes no other value.
        assertEquals(setOf("after.paymentMethod" to "REQUIRED"), refused("paymentMethod" to "null"))
        assertEquals(setOf("after.paymentMethod" to "NOT_ALLOWED_VALUE"), refused("paymentMethod" to "\"OTRO\""))
        // The permissions and the ISR method are never cleared.
        assertEquals(
            setOf("after.overtimeAllowed" to "REQUIRED", "after.isrMethod" to "REQUIRED"),
            refused("overtimeAllowed" to "null", "isrMethod" to "null"),
        )
        // The names come together.
        assertEquals(setOf("after.surnames" to "REQUIRED"), refused("givenNames" to "\"Empleado\""))
        assertEquals(setOf("after.licenceNumber" to "TOO_LONG"), refused("licenceNumber" to FileChangeFixtures.text("L".repeat(31))))
        // The status NO against a licence number the file holds is refused on the status; then, once NO stands, a number on its field.
        FileChangeFixtures.change(c.hr, c.approver, file, "licenceNumber" to "\"L-5\"")
        assertEquals(setOf("after.licenceStatus" to "NOT_ALLOWED_VALUE"), refused("licenceStatus" to "\"NO\""))
        FileChangeFixtures.change(c.hr, c.approver, file, "licenceStatus" to "\"NO\"", "licenceNumber" to "null")
        assertEquals(setOf("after.licenceNumber" to "NOT_ALLOWED_VALUE"), refused("licenceNumber" to "\"L-6\""))
        // A hire date on or before the birth date.
        FileChangeFixtures.change(c.hr, c.approver, file, "birthDate" to "\"2026-01-15\"")
        assertEquals(setOf("after.hireDate" to "OUT_OF_RANGE"), refused("hireDate" to "\"2026-01-15\""))
        assertEquals(0L, c.query("SELECT count(*) FROM payroll_file_change WHERE status <> 'AUTORIZADA'") { it.getLong(1) }.single())
    }

    @Test
    fun `TC-PRL-112-13 the frequency MENSUAL_ANTICIPO and the scheme TURNOS`() {
        val c = Company()
        val fixed = c.file("AD-1", frequency = "MENSUAL", scheme = "SALARIO_FIJO")
        val guard = c.file("TU-1")
        val before = c.fileRow(fixed)["version"] as Long
        FileChangeFixtures.change(c.hr, c.approver, fixed, "frequency" to "\"MENSUAL_ANTICIPO\"")
        c.hr
            .get("$files/$fixed")
            .andExpect(jsonPath("$.frequency").value("MENSUAL_ANTICIPO"))
            .andExpect(jsonPath("$.version").value(before + 1))
        FileChangeFixtures
            .propose(c.hr, guard, "frequency" to "\"MENSUAL_ANTICIPO\"")
            .expectError(400, "VALIDATION_FAILED")
            .andExpect(jsonPath("$.fieldErrors[0].field").value("after.frequency"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("NOT_ALLOWED_VALUE"))
        FileChangeFixtures.propose(c.hr, fixed, "scheme" to "\"TURNOS\"").expectField("after.scheme", "NOT_ALLOWED_VALUE")
        assertEquals(1, auditEvents(c.tenant, "payroll_employee.update").count { it.after!!.contains("MENSUAL_ANTICIPO") })
    }

    @Test
    fun `TC-PRL-117-10 the method, the flags, the names and the extra fields apply, clear and change nothing twice`() {
        val c = Company()
        val file = c.file("FC-41")

        fun change(vararg fields: Pair<String, String>) = FileChangeFixtures.change(c.hr, c.approver, file, *fields)
        // The payment method: one version, one audit event with before and after; the same again changes nothing.
        val version = c.fileRow(file)["version"] as Long
        change("paymentMethod" to "\"CHEQUE\"")
        c.hr
            .get("$files/$file")
            .andExpect(jsonPath("$.paymentMethod").value("CHEQUE"))
            .andExpect(jsonPath("$.version").value(version + 1))
        val events = auditEvents(c.tenant, "payroll_employee.update")
        assertEquals(1, events.size)
        assertTrue(events[0].before!!.contains("TRANSFERENCIA") && events[0].after!!.contains("CHEQUE"), events[0].toString())
        FileChangeFixtures.propose(c.hr, file, "paymentMethod" to "\"CHEQUE\"").expectError(422, "PRL_FILE_CHANGE_NO_CHANGE")
        // The extra fields change and clear.
        change("address" to "\"Zona 10\"", "birthDate" to "\"2026-01-15\"")
        c.hr
            .get("$files/$file")
            .andExpect(jsonPath("$.address").value("Zona 10"))
            .andExpect(jsonPath("$.birthDate").value("2026-01-15"))
        change("address" to "null")
        c.hr.get("$files/$file").andExpect(jsonPath("$.address").doesNotExist())
        // The flags and the method, then the names, which clear together.
        change("overtimeAllowed" to "true", "productivityAllowed" to "true", "isrMethod" to "\"OPERADOR\"")
        change("givenNames" to "\"Empleado\"", "surnames" to "\"Demo\"")
        c
            .hr
            .get("$files/$file")
            .andExpect(jsonPath("$.overtimeAllowed").value(true))
            .andExpect(jsonPath("$.productivityAllowed").value(true))
            .andExpect(jsonPath("$.isrMethod").value("OPERADOR"))
            .andExpect(jsonPath("$.givenNames").value("Empleado"))
            .andExpect(jsonPath("$.surnames").value("Demo"))
        change("givenNames" to "null", "surnames" to "null")
        c.hr
            .get("$files/$file")
            .andExpect(jsonPath("$.givenNames").doesNotExist())
            .andExpect(jsonPath("$.surnames").doesNotExist())
        // The status NO, with the number cleared in the same request.
        change("licenceNumber" to "\"L-5\"")
        change("licenceStatus" to "\"NO\"", "licenceNumber" to "null")
        c.hr
            .get("$files/$file")
            .andExpect(jsonPath("$.licenceStatus").value("NO"))
            .andExpect(jsonPath("$.licenceNumber").doesNotExist())
    }

    // ---- UC-PRL-118, UC-PRL-119 ------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-118-01 return a request`() {
        val c = Company()
        val file = c.file("FC-37")
        val id = c.libro(file)
        val returned = c.returnIt(id, "  Falta el acta firmada  ").andExpect(status().isOk)
        assertEquals("DEVUELTA", returned.read<String>("$.status"))
        assertEquals("Falta el acta firmada", returned.read<String>("$.decisionNote"))
        assertNotNull(returned.read<String>("$.decidedBy"))
        val round = returned.read<String>("$.roundId")
        assertEquals("REJECTED", c.roundStatus(round))
        assertEquals(
            listOf("Falta el acta firmada"),
            c.query("SELECT reason FROM approval_step WHERE round_id = ?::uuid AND kind = 'REJECT'", round) { it.getString(1) },
        )
        assertNull(c.fileRow(file)["nationality"])
        assertEquals(1, auditEvents(c.tenant, "payroll_file_change.return").size)
        c.propose(file, "LIBRO", """"gender":null""", """"gender":"F"""", null).expectError(409, "PRL_FILE_CHANGE_OPEN")
    }

    @Test
    fun `TC-PRL-118-02 a note that says nothing`() {
        val c = Company()
        val id = c.libro(c.file("FC-38"))
        listOf("ab", "No procede.", " NO AUTORIZADO ", "Se negó", "n/a").forEach {
            c.returnIt(id, it).expectError(422, "PRL_DECISION_NOTE_INVALID")
        }
        c.returnIt(id, null).expectField("note", "REQUIRED")
        c.returnIt(id, "x".repeat(301)).expectField("note", "TOO_LONG")
        assertEquals("PENDIENTE", c.changeRow(id)["status"])
        c.returnIt(id, "Adjuntar el acta de la junta").andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-118-03 the refusals`() {
        val c = Company()
        val done = c.libro(c.file("FC-39"))
        c.close(done).andExpect(status().isOk)
        c
            .returnIt(
                done,
                version = 2,
            ).expectError(409, "PRL_FILE_CHANGE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("NO_AUTORIZADA"))
        val own = c.libro(c.file("FC-40"), client = c.boss)
        c
            .returnIt(
                own,
                client = c.boss,
            ).expectError(422, "APR_SEGREGATION_OF_DUTIES")
            .andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        val foreign = Company()
        c.returnIt(foreign.libro(foreign.file("FC-41"))).expectError(404, "RESOURCE_NOT_FOUND")
        val target = c.libro(c.file("FC-42"))
        c.reader
            .post(
                "$changes/$target/return",
                """{"note":"Falta el acta"}""",
                mapOf("If-Match" to "\"1\""),
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll_change.approve"))
        c.returnIt(target, version = 9).expectError(412, "VERSION_CONFLICT")
        c.returnIt(target, version = null).expectError(428, "VERSION_REQUIRED")
    }

    @Test
    fun `TC-PRL-119-01 close a request`() {
        val c = Company()
        val file = c.file("FC-43")
        val id = c.libro(file)
        val closed = c.close(id, "  El acta no corresponde  ").andExpect(status().isOk)
        assertEquals("NO_AUTORIZADA", closed.read<String>("$.status"))
        assertEquals("El acta no corresponde", closed.read<String>("$.decisionNote"))
        assertNotNull(closed.read<String>("$.decidedAt"))
        val round = closed.read<String>("$.roundId")
        assertEquals("REJECTED", c.roundStatus(round))
        assertEquals(
            listOf("El acta no corresponde"),
            c.query("SELECT reason FROM approval_step WHERE round_id = ?::uuid AND kind = 'REJECT'", round) { it.getString(1) },
        )
        assertNull(c.fileRow(file)["nationality"])
        assertEquals(1, auditEvents(c.tenant, "payroll_file_change.close").size)
        c.libro(file).let { assertNotNull(it) }
    }

    @Test
    fun `TC-PRL-119-02 a note that says nothing`() {
        val c = Company()
        val id = c.libro(c.file("FC-44"))
        listOf("ab", "No procede.", " NO AUTORIZADO ", "Se negó", "n/a").forEach {
            c.close(id, it).expectError(422, "PRL_DECISION_NOTE_INVALID")
        }
        c.close(id, null).expectField("note", "REQUIRED")
        c.close(id, "x".repeat(301)).expectField("note", "TOO_LONG")
        assertEquals("PENDIENTE", c.changeRow(id)["status"])
        c.close(id, "La plaza ya no existe").andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-119-03 the refusals`() {
        val c = Company()
        val done = c.libro(c.file("FC-45"))
        c.returnIt(done).andExpect(status().isOk)
        c
            .close(
                done,
                version = 2,
            ).expectError(409, "PRL_FILE_CHANGE_STATUS_INVALID")
            .andExpect(jsonPath("$.params.status").value("DEVUELTA"))
        val own = c.libro(c.file("FC-46"), client = c.boss)
        c.close(own, client = c.boss).expectError(422, "APR_SEGREGATION_OF_DUTIES").andExpect(jsonPath("$.params.role").value("SUBMITTER"))
        val foreign = Company()
        c.close(foreign.libro(foreign.file("FC-47"))).expectError(404, "RESOURCE_NOT_FOUND")
        val target = c.libro(c.file("FC-48"))
        c.reader
            .post(
                "$changes/$target/close",
                """{"note":"Falta el acta"}""",
                mapOf("If-Match" to "\"1\""),
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll_change.approve"))
        c.close(target, version = 9).expectError(412, "VERSION_CONFLICT")
        c.close(target, version = null).expectError(428, "VERSION_REQUIRED")
    }

    @Test
    fun `the database guard ties each status to its round and keeps decided requests`() {
        val c = Company()
        val pending = c.libro(c.file("FC-50"))
        val decider = UUID.randomUUID()

        fun update(set: String) = "UPDATE payroll_file_change SET $set, version = version + 1 WHERE id = '$pending'"
        // Authorised with no approved round, or decided by its own proposer.
        c.refusedWith(update("status = 'AUTORIZADA', decided_by = '$decider', decided_at = now(), updated_by = '$decider'")).let {
            assertTrue(it.contains("AUTORIZADA only with its round approved by the decider"), it)
        }
        // A frozen column of a pending request.
        c.refusedWith(update("support = 'otro soporte'")).let {
            assertTrue(
                it.contains("PENDIENTE cannot go PENDIENTE") || it.contains("may not"),
                it,
            )
        }
        assertTrue(c.refusedWith(update("proposed_by = '$decider'")).contains("payroll_file_change"))
        // A pending request with no round, and a deleted request.
        val noRound =
            "INSERT INTO payroll_file_change (id, tenant_id, number, payroll_employee_id, scope, before, after, status, proposed_by, " +
                "created_by, updated_by) SELECT '${UUID.randomUUID()}', tenant_id, 'FI-2026-900003', payroll_employee_id, 'IDENTIDAD', " +
                "'{\"phone\":null}', '{\"phone\":\"1\"}', 'PENDIENTE', proposed_by, proposed_by, proposed_by FROM payroll_file_change " +
                "WHERE id = '$pending'"
        c.refusedWith(noRound).let { assertTrue(it.contains("with its first round") || it.contains("payroll_file_change_round_ck"), it) }
        assertTrue(c.refusedWith("DELETE FROM payroll_file_change WHERE id = '$pending'").isNotEmpty())
        // A decided request never changes again.
        c.close(pending).andExpect(status().isOk)
        assertTrue(
            c.refusedWith("UPDATE payroll_file_change SET status = 'PENDIENTE', version = version + 1 WHERE id = '$pending'").isNotEmpty(),
        )
        assertTrue(c.refusedWith(update("decision_note = 'otra nota'")).contains("never changes"))
        // The revisions are never changed, and one is kept only for a request that reached that revision.
        val second = c.libro(c.file("FC-52"))
        c.returnIt(second).andExpect(status().isOk)
        c.hr
            .put(
                "$changes/$second",
                c.body(null, """"nationality":null""", """"nationality":"Peruana""""),
                "\"2\"",
            ).andExpect(status().isOk)
        assertTrue(c.refusedWith("UPDATE payroll_request_revision SET note = 'x' WHERE subject_id = '$second'").contains("never changed"))
        val insertRevision =
            "INSERT INTO payroll_request_revision (id, tenant_id, subject_kind, subject_id, revision, snapshot, recorded_by, " +
                "recorded_at) " +
                "VALUES ('${UUID.randomUUID()}', '${c.tenant}', 'FILE_CHANGE', '$pending', 5, '{}', '$decider', now())"
        assertTrue(c.refusedWith(insertRevision).contains("not a draft or a returned request"))
    }

    @Test
    fun `another company sees none of the requests or their revisions`() {
        val c = Company()
        val id = c.libro(c.file("FC-51"))
        c.returnIt(id).andExpect(status().isOk)
        c.hr.put("$changes/$id", c.body(null, """"nationality":null""", """"nationality":"Peruana""""), "\"2\"").andExpect(status().isOk)
        val other = Company()
        assertEquals(0L, other.query("SELECT count(*) FROM payroll_file_change") { it.getLong(1) }.single())
        assertEquals(0L, other.query("SELECT count(*) FROM payroll_request_revision") { it.getLong(1) }.single())
        assertEquals(1L, c.query("SELECT count(*) FROM payroll_request_revision") { it.getLong(1) }.single())
    }

    @Test
    fun `every file field but the code belongs to exactly one scope`() {
        val files = ChangeField.entries.mapNotNull { it.file }
        assertEquals(files.size, files.toSet().size)
        assertEquals(FileField.entries.toSet() - FileField.EMPLOYEE_CODE, files.toSet())
        assertEquals(FileChangeScope.entries.toSet(), ChangeField.entries.map { it.scope }.toSet())
    }
}
