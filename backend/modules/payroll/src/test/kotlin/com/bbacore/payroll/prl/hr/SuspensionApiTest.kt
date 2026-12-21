package com.bbacore.payroll.prl.hr

import com.bbacore.payroll.prl.PrlPermissions
import com.bbacore.payroll.prl.TerminationFixtures
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PRL-102, 103, 108 and the suspension's cases of 104, 105, 106, 107 (V338 HR-1 stage 2; BR-PRL-071, BR-PRL-073, BR-PRL-078, ADR-0019):
 * an IGSS suspension recorded in the open fortnight it overlaps with its proof, corrected, withdrawn, listed, seen and its proof
 * downloaded. The clock is pinned in July 2026; the fortnights are `Q1` (1 to 15 July) and `Q2` (16 to 31 July). Every person is invented.
 */
class SuspensionApiTest : AbstractApiTest() {
    private val path = "/api/v1/payroll/movements"
    private val files = "/api/v1/payroll/employees"
    private val uploads = "$path/suspension-proofs/uploads"
    private val http = HttpClient.newHttpClient()

    @BeforeEach
    fun pinClock() {
        clock.setTo(Instant.parse("2026-07-01T18:00:00Z"))
    }

    private var cuis = 3_800_000_000_000L + (System.nanoTime() % 1_000_000L) * 1_000L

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

    private fun json(fields: Map<String, Any?>): String =
        fields.entries.joinToString(",", "{", "}") { (name, value) ->
            "\"$name\":" + if (value is String) "\"" + value.replace("\"", "\\\"") + "\"" else value.toString()
        }

    private fun send(
        url: String,
        type: String,
        bytes: ByteArray,
    ): Int =
        http
            .send(
                HttpRequest
                    .newBuilder(URI.create(url))
                    .header("Content-Type", type)
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes))
                    .build(),
                HttpResponse.BodyHandlers.discarding(),
            ).statusCode()

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun fetch(url: String): ByteArray =
        http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofByteArray()).body()

    private fun declared(
        type: String,
        size: Int,
    ) = """{"file":{"contentType":"$type","size":$size}}"""

    private inner class Company {
        val tenant: UUID = TestTenants.create()
        val hr = signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE, "employee.read", "employee.create", "employee.update")
        val other = signedIn(tenant, PrlPermissions.READ, PrlPermissions.EMPLOYEE, "employee.read")
        val reader = signedIn(tenant, PrlPermissions.READ)
        val nobody = signedIn(tenant, "employee.read")
        val branch: UUID = TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101")
        private val periods = mutableMapOf<String, UUID>()
        private var runNumber = 0

        fun owner(vararg sql: String) =
            TestTenants.asOwner(tenant) { c -> c.createStatement().use { st -> sql.forEach { st.executeUpdate(it) } } }

        fun query(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun period(kind: String): UUID =
            periods.getOrPut(kind) {
                val start = LocalDate.parse("2026-07-01")
                val from = if (kind == "Q2") start.plusDays(15) else start
                val to = if (kind == "Q1") start.plusDays(14) else start.plusMonths(1).minusDays(1)
                UUID.randomUUID().also { id ->
                    owner(
                        "INSERT INTO payroll_period (id, tenant_id, kind, period_month, start_date, end_date, novelty_status) " +
                            "VALUES ('$id', '$tenant', '$kind', '$start', '$from', '$to', 'ABIERTO')",
                    )
                }
            }

        /** A run of [period] in [status], written as the owner (as the stage 1 tests do). */
        fun run(
            period: UUID,
            status: String,
        ) {
            val preparer = UUID.randomUUID()
            val round = UUID.randomUUID()
            val run = UUID.randomUUID()
            val end = query("SELECT end_date FROM payroll_period WHERE id = ?", period).single()["end_date"]
            owner(
                "UPDATE payroll_period SET novelty_status = 'VALIDADO', validated_by = '${UUID.randomUUID()}', " +
                    "validated_at = TIMESTAMPTZ '2026-12-01T00:00:00Z', version = version + 1 " +
                    "WHERE id = '$period' AND novelty_status = 'ABIERTO'",
                "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, frequency, status, prepared_by, " +
                    "validated_by, validated_at, gross, deductions, net, employer_cost, provisions, employee_count, line_count, " +
                    "created_by) SELECT '$run', '$tenant', 'NOM-2026-${"%06d".format(++runNumber)}', '$period', '$end', 'ORDINARIA', " +
                    "'QUINCENAL', 'BORRADOR', '$preparer', validated_by, validated_at, 0, 0, 0, 0, 0, 0, 0, '$preparer' " +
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

        /** A partner with an `ACTIVO` labour file hired on [hire]; answers the file's id. */
        fun file(
            code: String,
            hire: String = "2026-02-01",
        ): String {
            val partner =
                hr
                    .post("/api/v1/employees", """{"name":"Colaborador demo $code","cui":"${cuis++}"}""", key())
                    .andExpect(status().isCreated)
                    .read<String>("$.id")
            return hr
                .post(
                    files,
                    """{"employeeId":"$partner","employeeCode":"$code","scheme":"SALARIO_FIJO","position":"Puesto demo",""" +
                        """"hireDate":"$hire","workCentre":"CE1","activity":"NO_AGRICOLA","branchId":"$branch","monthlySalary":400228,""" +
                        """"restWeekday":7}""",
                    key(),
                ).andExpect(status().isCreated)
                .read("$.id")
        }

        /** Asked by [by] and sent: answers the upload id. */
        fun proofUpload(
            by: TestClient = hr,
            type: String = PDF_TYPE,
            bytes: ByteArray = PDF,
            declaredSize: Int = bytes.size,
        ): String {
            val answer = by.post(uploads, declared(type, declaredSize)).andExpect(status().isCreated)
            assertEquals(200, send(answer.read("$.file.url"), type, bytes))
            return answer.read("$.uploadId")
        }

        fun suspend(
            file: String,
            upload: String? = proofUpload(),
            from: String = "2026-06-20",
            to: String = "2026-08-10",
            extra: Map<String, Any?> = emptyMap(),
            by: TestClient = hr,
            key: Map<String, String> = key(),
        ): ResultActions =
            by.post(
                "$path/suspensions",
                json(
                    linkedMapOf<String, Any?>(
                        "employeeId" to file,
                        "dateFrom" to from,
                        "dateTo" to to,
                        "reference" to "Constancia IGSS 55-2026",
                    ) +
                        (if (upload != null) mapOf("uploadId" to upload) else emptyMap()) + extra,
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
            by: TestClient = hr,
        ): ResultActions =
            by.post(
                "$path/$id/withdraw",
                """{"reason":"Registrada por error: la constancia era de otra persona"}""",
                mapOf(
                    "If-Match" to "\"${version(id)}\"",
                ),
            )

        fun row(id: String) = query("SELECT * FROM payroll_personnel_movement WHERE id = ?", UUID.fromString(id)).single()

        /** The register's status of the object the movement keeps as its proof. */
        fun statusOfProof(id: String): Any? =
            query("SELECT status FROM stored_file WHERE object_key = ?", row(id)["proof_key"] as String).single()["status"]
    }

    // ---- UC-PRL-102 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-102-01 ask, send, record`() {
        val c = Company()
        c.period("Q1")
        val file = c.file("S-0101")
        val answer = c.hr.post(uploads, declared(PDF_TYPE, PDF.size)).andExpect(status().isCreated)
        val uploadId = answer.read<String>("$.uploadId")
        assertNotNull(answer.read<String>("$.expiresAt"))
        val pending =
            c.query(
                "SELECT purpose, part, owner_id, status, object_key, created_by FROM stored_file WHERE upload_id = ?::uuid",
                uploadId,
            )
        assertEquals("payroll-suspension-proof", pending.single()["purpose"])
        assertEquals("file", pending.single()["part"])
        assertEquals("PENDING", pending.single()["status"])
        assertTrue((pending.single()["object_key"] as String).contains("/payroll-suspension-proof/${pending.single()["created_by"]}/"))
        assertEquals(200, send(answer.read("$.file.url"), PDF_TYPE, PDF))
        val id = c.suspend(file, uploadId, from = "2026-07-02", to = "2026-07-04").andExpect(status().isCreated).read<String>("$.id")
        // The client's upload is spent; the movement keeps the server's own copy (BR-PRL-073).
        assertEquals("RELEASED", c.query("SELECT status FROM stored_file WHERE upload_id = ?::uuid", uploadId).single()["status"])
        assertEquals("ATTACHED", c.statusOfProof(id))
    }

    @Test
    fun `TC-PRL-102-02 refusals`() {
        val c = Company()
        c.hr.post(uploads, declared("text/plain", 10)).expectError(422, "FILE_TYPE_NOT_ALLOWED")
        c.hr.post(uploads, declared("image/webp", 10)).expectError(422, "FILE_TYPE_NOT_ALLOWED")
        c.hr
            .post(
                uploads,
                declared(PDF_TYPE, 1_048_577),
            ).expectError(422, "FILE_TOO_LARGE")
            .andExpect(jsonPath("$.params.max").value(1_048_576))
        assertEquals(
            setOf("file" to "REQUIRED"),
            c.hr
                .post(uploads, "{}")
                .andExpect(status().isBadRequest)
                .errors(),
        )
        assertEquals(
            setOf("file.size" to "REQUIRED"),
            c.hr
                .post(uploads, """{"file":{"contentType":"application/pdf"}}""")
                .andExpect(status().isBadRequest)
                .errors(),
        )
        assertTrue(
            c.hr
                .post(uploads, """{"file":{"contentType":"application/pdf","size":10},"other":1}""")
                .andExpect(status().isBadRequest)
                .errors()
                .contains("other" to "UNKNOWN_FIELD"),
        )
        c.reader
            .post(
                uploads,
                declared(PDF_TYPE, 10),
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll.employee"))
        assertEquals(0, c.query("SELECT id FROM stored_file WHERE purpose = 'payroll-suspension-proof'").size)
    }

    // ---- UC-PRL-103 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-103-01 a suspension recorded with its proof`() {
        val c = Company()
        val q1 = c.period("Q1")
        c.period("Q2")
        val file = c.file("S-0201")
        val upload = c.proofUpload()
        val created =
            c
                .suspend(file, upload, extra = mapOf("salaryAdjustment" to 120_000, "proofName" to "constancia-igss-55.pdf"))
                .andExpect(status().isCreated)
                .andExpect(header().string("ETag", "\"1\""))
                .andExpect(jsonPath("$.kind").value("SUSPENSION"))
                .andExpect(jsonPath("$.status").value("REGISTRADA"))
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.employeeCode").value("S-0201"))
                .andExpect(jsonPath("$.periodId").value(q1.toString()))
                .andExpect(jsonPath("$.frequency").value("QUINCENAL"))
                .andExpect(jsonPath("$.effectiveFrom").value("2026-06-20"))
                .andExpect(jsonPath("$.effectiveTo").value("2026-08-10"))
                .andExpect(jsonPath("$.reference").value("Constancia IGSS 55-2026"))
                .andExpect(jsonPath("$.salaryAdjustment").value(120_000))
                .andExpect(jsonPath("$.proof.name").value("constancia-igss-55.pdf"))
                .andExpect(jsonPath("$.proof.mime").value(PDF_TYPE))
                .andExpect(jsonPath("$.proof.size").value(PDF.size))
                .andExpect(jsonPath("$.values.dateTo").value("2026-08-10"))
        val id = created.read<String>("$.id")
        assertTrue(Regex("^MOV-2026-[0-9]{6}$").matches(created.read<String>("$.number")))
        assertFalse(created.body().contains("proofKey") || created.body().contains("t/${c.tenant}"), "the key never leaves")
        assertEquals("ACTIVO", c.query("SELECT status FROM payroll_employee WHERE id = ?", UUID.fromString(file)).single()["status"])
        assertEquals("RELEASED", c.query("SELECT status FROM stored_file WHERE upload_id = ?::uuid", upload).single()["status"])
        assertEquals("ATTACHED", c.statusOfProof(id))
        val row = c.row(id)
        assertEquals(
            "t/${c.tenant}/payroll-suspension-proof/",
            (row["proof_key"] as String).substringBeforeLast("/").substringBeforeLast("/") + "/",
        )
        val events = auditEvents(c.tenant, "payroll_movement.create")
        assertEquals(1, events.size)
        val after = events.single().after!!
        assertTrue(after.contains("constancia-igss-55.pdf") && after.contains("120000"), after)
        assertFalse(after.contains(row["proof_key"] as String) || after.contains("t/${c.tenant}"), "no key in the audit event")
    }

    @Test
    fun `TC-PRL-103-09 the proof is the server's copy, out of the client's reach`() {
        val c = Company()
        c.period("Q1")
        val file = c.file("S-0221")
        val asked = c.hr.post(uploads, declared(PDF_TYPE, PDF.size)).andExpect(status().isCreated)
        val link = asked.read<String>("$.file.url")
        val upload = asked.read<String>("$.uploadId")
        assertEquals(200, send(link, PDF_TYPE, PDF))
        val id = c.suspend(file, upload, from = "2026-07-02", to = "2026-07-04").andExpect(status().isCreated).read<String>("$.id")
        val copyKey = c.row(id)["proof_key"] as String
        val uploadKey = c.query("SELECT object_key FROM stored_file WHERE upload_id = ?::uuid", upload).single()["object_key"] as String
        assertTrue(copyKey != uploadKey, "the movement keeps its own object, never the client's")
        // The client still holds its presigned PUT (ADR-0019): it replaces the object it uploaded, after the store checked it.
        // (The link signs the declared length, so the forged object has the same size.)
        val forged = "%PDF-1.7\n".toByteArray(Charsets.US_ASCII) + ByteArray(PDF.size - 9) { 7 }
        assertEquals(200, send(link, PDF_TYPE, forged))
        assertTrue(
            fetch(
                c.hr
                    .get("$path/$id/proof")
                    .andExpect(status().isOk)
                    .read("$.url"),
            ).contentEquals(PDF),
            "the proof's bytes stand",
        )
        assertEquals(sha256(PDF), sha256(fetch(c.hr.get("$path/$id/proof").read<String>("$.url"))))
        assertEquals(PDF.size, c.row(id)["proof_size"].toString().toInt())
        // A correction takes its new proof the same way, and the replaced one's copy stays with the revision.
        val second = c.hr.post(uploads, declared("image/jpeg", JPEG.size)).andExpect(status().isCreated)
        assertEquals(200, send(second.read("$.file.url"), "image/jpeg", JPEG))
        c
            .put(
                id,
                mapOf(
                    "dateFrom" to "2026-07-02",
                    "dateTo" to "2026-07-04",
                    "reference" to "Constancia 10-2026",
                    "uploadId" to second.read<String>("$.uploadId"),
                ),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.proof.mime").value("image/jpeg"))
        assertEquals(200, send(second.read("$.file.url"), "image/jpeg", ByteArray(JPEG.size) { 1 }))
        assertTrue(fetch(c.hr.get("$path/$id/proof").read<String>("$.url")).contentEquals(JPEG), "the corrected proof's bytes stand")
        assertEquals("ATTACHED", c.query("SELECT status FROM stored_file WHERE object_key = ?", copyKey).single()["status"])
        assertEquals("ATTACHED", c.statusOfProof(id))
        assertEquals(
            "RELEASED",
            c.query("SELECT status FROM stored_file WHERE upload_id = ?::uuid", second.read<String>("$.uploadId")).single()["status"],
        )
    }

    @Test
    fun `TC-PRL-103-10 a refused record spends its upload and keeps no copy`() {
        val c = Company()
        c.period("Q1")
        val file = c.file("S-0222")
        val upload = c.proofUpload()
        // The upload is attached, copied and released; the movement's own checks refuse the dates after that.
        c.suspend(file, upload, from = "2026-08-02", to = "2026-08-09").expectError(422, "PRL_MOVEMENT_DATE_INVALID")
        assertEquals(0, c.query("SELECT id FROM payroll_personnel_movement").size)
        assertEquals(0, c.query("SELECT id FROM stored_file WHERE purpose = 'payroll-suspension-proof' AND status = 'ATTACHED'").size)
        assertEquals("RELEASED", c.query("SELECT status FROM stored_file WHERE upload_id = ?::uuid", upload).single()["status"])
        c.suspend(file, upload, from = "2026-07-02", to = "2026-07-04").expectError(422, "FILE_UPLOAD_NOT_FOUND")
        // Another upload records.
        c.suspend(file, from = "2026-07-02", to = "2026-07-04").andExpect(status().isCreated)
    }

    @Test
    fun `TC-PRL-103-02 a draft is the live movement`() {
        val c = Company()
        c.period("Q1")
        val file = c.file("S-0202")
        val draft =
            c.hr
                .post("$path/suspensions", """{"draft":true,"employeeId":"$file","reference":"Constancia"}""", key())
                .andExpect(status().isCreated)
                .andExpect(jsonPath("$.status").value("BORRADOR"))
                .andExpect(jsonPath("$.periodId").doesNotExist())
                .andExpect(jsonPath("$.proof").doesNotExist())
                .andExpect(jsonPath("$.values.reference").value("Constancia"))
        assertTrue(Regex("^MOV-2026-[0-9]{6}$").matches(draft.read<String>("$.number")))
        val baja =
            c.hr.post(
                "$path/terminations",
                """{"employeeId":"$file","terminationDate":"2026-07-05","reference":"Carta 7"}""",
                key(),
            )
        baja.expectError(409, "PRL_MOVEMENT_PENDING").andExpect(jsonPath("$.params.movement").value(draft.read<String>("$.id")))
        c.suspend(file).expectError(409, "PRL_MOVEMENT_PENDING")
        c
            .suspend(file, from = "2026-07-02", to = "2026-07-03", extra = mapOf("draft" to true, "uploadId" to c.proofUpload()))
            .andExpect(status().isBadRequest)
        assertEquals(1, c.query("SELECT id FROM payroll_personnel_movement").size)
    }

    @Test
    fun `TC-PRL-103-03 the proof is refused`() {
        val c = Company()
        c.period("Q1")
        val file = c.file("S-0203")
        val text = c.proofUpload(type = PDF_TYPE, bytes = "esto no es un pdf".toByteArray())
        c.suspend(file, text).expectError(422, "FILE_TYPE_NOT_ALLOWED")
        val never =
            c.hr
                .post(uploads, declared(PDF_TYPE, 100))
                .andExpect(status().isCreated)
                .read<String>("$.uploadId")
        c.suspend(file, never).expectError(422, "FILE_NOT_UPLOADED")
        val others = c.proofUpload(by = c.other)
        c.suspend(file, others).expectError(422, "FILE_UPLOAD_NOT_FOUND")
        c.suspend(file, UUID.randomUUID().toString()).expectError(422, "FILE_UPLOAD_NOT_FOUND")
        assertEquals(0, c.query("SELECT id FROM payroll_personnel_movement").size)
        assertEquals(0, c.query("SELECT id FROM stored_file WHERE status = 'ATTACHED'").size)
        // Nothing was used up: the same file's good upload still records, and takes the first number.
        val good = c.suspend(file).andExpect(status().isCreated)
        assertTrue(good.read<String>("$.number").endsWith("000001"), good.read<String>("$.number"))
        // The size limit is inclusive: a file of exactly 1 048 576 bytes is the largest the store takes (a link signs its length).
        val edge = "%PDF-1.7\n".toByteArray() + ByteArray(1_048_576 - 9)
        val file2 = c.file("S-0211")
        c.suspend(file2, c.proofUpload(bytes = edge)).andExpect(status().isCreated).andExpect(jsonPath("$.proof.size").value(1_048_576))
    }

    @Test
    fun `TC-PRL-103-04 the dates and the adjustment bound`() {
        val c = Company()
        val q1 = c.period("Q1")
        c.period("Q2")
        val file = c.file("S-0204")
        c.suspend(file, from = "2026-07-10", to = "2026-07-05").expectError(400, "VALIDATION_FAILED").also {
            assertTrue(it.errors().contains("dateTo" to "OUT_OF_RANGE"), "${it.errors()}")
        }
        c
            .suspend(file, from = "2026-08-02", to = "2026-08-09")
            .expectError(422, "PRL_MOVEMENT_DATE_INVALID")
            .andExpect(jsonPath("$.params.min").value("2026-07-01"))
            .andExpect(jsonPath("$.params.max").value("2026-07-31"))
        c.suspend(file, from = "2026-06-01", to = "2026-06-30").expectError(422, "PRL_MOVEMENT_DATE_INVALID")
        // Before the hire (2026-02-01).
        c.suspend(file, from = "2026-01-15", to = "2026-07-02").expectError(422, "PRL_MOVEMENT_DATE_INVALID")
        c.suspend(file, extra = mapOf("salaryAdjustment" to 400_229)).expectError(400, "VALIDATION_FAILED").also {
            assertTrue(it.errors().contains("salaryAdjustment" to "OUT_OF_RANGE"), "${it.errors()}")
        }
        c.suspend(file, extra = mapOf("salaryAdjustment" to -1)).expectError(400, "VALIDATION_FAILED")
        c.suspend(file, extra = mapOf("salaryAdjustment" to "12")).expectError(400, "VALIDATION_FAILED")
        c
            .suspend(
                file,
                extra = mapOf("salaryAdjustment" to 400_228),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.salaryAdjustment").value(400_228))
        // Starting on the last day of Q1 still overlaps it; a movement that overlaps Q1 and Q2 belongs to the earlier.
        val file2 = c.file("S-0205")
        c
            .suspend(file2, from = "2026-07-15", to = "2026-07-20")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.periodId").value(q1.toString()))
            .andExpect(jsonPath("$.salaryAdjustment").value(0))
        // A run past draft closes Q1: the movement belongs to Q2, which overlaps it and is still open.
        val file3 = c.file("S-0206")
        c.run(q1, "EN_REVISION")
        c
            .suspend(file3, from = "2026-07-10", to = "2026-07-20")
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.periodId").value(c.period("Q2").toString()))
        val file4 = c.file("S-0207")
        c
            .suspend(
                file4,
                from = "2026-07-02",
                to = "2026-07-04",
            ).expectError(409, "PRL_MOVEMENT_PERIOD_CLOSED")
            .andExpect(jsonPath("$.params.reason").value("RUN_PAST_DRAFT"))
    }

    @Test
    fun `TC-PRL-103-05 body, file, permission, replay`() {
        val c = Company()
        c.period("Q1")
        val file = c.file("S-0208")
        val bad =
            c.hr
                .post(
                    "$path/suspensions",
                    """{"dateFrom":"2026-07-02","reference":"ab","other":1}""",
                    key(),
                ).andExpect(status().isBadRequest)
        assertTrue(
            bad.errors().containsAll(
                setOf(
                    "employeeId" to "REQUIRED",
                    "dateTo" to "REQUIRED",
                    "reference" to "TOO_SHORT",
                    "uploadId" to "REQUIRED",
                    "other" to "UNKNOWN_FIELD",
                ),
            ),
            "${bad.errors()}",
        )
        c.suspend(UUID.randomUUID().toString()).expectError(400, "VALIDATION_FAILED")
        c.suspend(file, from = "2026-07-02", to = "2026-07-04", by = c.reader).expectError(403, "AUTH_FORBIDDEN")
        c.hr.post("$path/suspensions", "{}").expectError(400, "VALIDATION_FAILED") // no Idempotency-Key
        val key = key()
        val upload = c.proofUpload()
        val first = c.suspend(file, upload, from = "2026-07-02", to = "2026-07-04", key = key).andExpect(status().isCreated)
        val again = c.suspend(file, upload, from = "2026-07-02", to = "2026-07-04", key = key).andExpect(status().isCreated)
        assertEquals(first.read<String>("$.id"), again.read<String>("$.id"))
        assertEquals(1, c.query("SELECT id FROM payroll_personnel_movement").size)
        // Not active: a file the Baja ended.
        val ended = c.file("S-0209")
        TerminationFixtures.terminate(c.tenant, ended, "2026-06-30")
        c.suspend(ended).expectError(409, "PRL_EMPLOYEE_NOT_ACTIVE")
        // A file of another company is not a reference.
        c.suspend(Company().file("S-0210")).expectError(400, "VALIDATION_FAILED")
    }

    // ---- UC-PRL-104 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-104-10 a draft is completed with a proof`() {
        val c = Company()
        val q1 = c.period("Q1")
        val file = c.file("S-0301")
        val draft = c.hr.post("$path/suspensions", """{"draft":true,"employeeId":"$file"}""", key()).andExpect(status().isCreated)
        val id = draft.read<String>("$.id")
        val number = draft.read<String>("$.number")
        val complete = mapOf("dateFrom" to "2026-07-03", "dateTo" to "2026-07-09", "reference" to "Constancia 9-2026")
        c.put(id, complete).expectError(400, "VALIDATION_FAILED").also { assertTrue(it.errors().contains("uploadId" to "REQUIRED")) }
        val upload = c.proofUpload(type = "image/png", bytes = PNG)
        c
            .put(id, complete + mapOf("uploadId" to upload, "salaryAdjustment" to 5_000))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("REGISTRADA"))
            .andExpect(jsonPath("$.revision").value(1))
            .andExpect(jsonPath("$.number").value(number))
            .andExpect(jsonPath("$.periodId").value(q1.toString()))
            .andExpect(jsonPath("$.proof.mime").value("image/png"))
            .andExpect(jsonPath("$.proof.name").value("respaldo-${number.lowercase()}.png"))
            .andExpect(jsonPath("$.salaryAdjustment").value(5_000))
        // Keeping a draft a draft: only typed values.
        val file2 = c.file("S-0302")
        val draft2 =
            c.hr
                .post(
                    "$path/suspensions",
                    """{"draft":true,"employeeId":"$file2"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        c
            .put(
                draft2,
                mapOf("draft" to true, "reference" to "Borrador"),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("BORRADOR"))
    }

    @Test
    fun `TC-PRL-104-11 a registered suspension is corrected, with a new proof or keeping its own`() {
        val c = Company()
        c.period("Q1")
        c.period("Q2")
        val file = c.file("S-0303")
        val first = c.proofUpload()
        val id = c.suspend(file, first, from = "2026-07-02", to = "2026-07-04").andExpect(status().isCreated).read<String>("$.id")
        val firstKey = c.row(id)["proof_key"] as String
        // A correction with no upload keeps the proof.
        c
            .put(id, mapOf("dateFrom" to "2026-07-02", "dateTo" to "2026-07-08", "reference" to "Constancia 10-2026"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.revision").value(2))
            .andExpect(jsonPath("$.effectiveTo").value("2026-07-08"))
            .andExpect(jsonPath("$.proof.mime").value(PDF_TYPE))
        assertEquals(firstKey, c.row(id)["proof_key"])
        // A correction with another proof replaces it; the old object stays attached, with the revision.
        val second = c.proofUpload(type = "image/jpeg", bytes = JPEG)
        val corrected =
            c
                .put(
                    id,
                    mapOf("dateFrom" to "2026-07-02", "dateTo" to "2026-07-08", "reference" to "Constancia 10-2026", "uploadId" to second),
                ).andExpect(status().isOk)
                .andExpect(jsonPath("$.revision").value(3))
                .andExpect(jsonPath("$.proof.mime").value("image/jpeg"))
        assertFalse(corrected.body().contains("t/${c.tenant}"))
        assertEquals("RELEASED", c.query("SELECT status FROM stored_file WHERE upload_id = ?::uuid", first).single()["status"])
        assertEquals("ATTACHED", c.query("SELECT status FROM stored_file WHERE object_key = ?", firstKey).single()["status"])
        assertEquals("ATTACHED", c.statusOfProof(id))
        assertEquals(
            2,
            c.query("SELECT 1 FROM payroll_request_revision WHERE subject_kind = 'MOVEMENT' AND subject_id = ?", UUID.fromString(id)).size,
        )
        val seen = c.get(id).andExpect(status().isOk)
        assertEquals(listOf(1, 2), seen.read<List<Int>>("$.revisions[*].revision"))
        assertEquals("application/pdf", seen.read<String>("$.revisions[0].snapshot.proof.mime"))
        assertNotNull(seen.read<String>("$.revisions[0].snapshot.proofFileId"))
        assertFalse(seen.body().contains("t/${c.tenant}") || seen.body().contains(firstKey), "no key in the revisions")
        // Only the recorder corrects; a stale version, a run past draft.
        c
            .put(id, mapOf("dateFrom" to "2026-07-02", "dateTo" to "2026-07-09", "reference" to "Constancia 11"), c.other)
            .expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.reason").value("NOT_RECORDER"))
        c.hr
            .put(
                "$path/$id",
                """{"dateFrom":"2026-07-02","dateTo":"2026-07-09","reference":"Constancia 11"}""",
                "\"1\"",
            ).expectError(412, "VERSION_CONFLICT")
        c.run(c.period("Q1"), "EN_REVISION")
        c
            .put(id, mapOf("dateFrom" to "2026-07-02", "dateTo" to "2026-07-09", "reference" to "Constancia 11"))
            .expectError(409, "PRL_MOVEMENT_PERIOD_CLOSED")
    }

    // ---- UC-PRL-105, 106, 107 -----------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-105-10 a suspension is withdrawn and its proof is kept`() {
        val c = Company()
        c.period("Q1")
        val file = c.file("S-0401")
        val upload = c.proofUpload()
        val id = c.suspend(file, upload, from = "2026-07-02", to = "2026-07-04").andExpect(status().isCreated).read<String>("$.id")
        c.withdraw(id, c.other).expectError(403, "AUTH_FORBIDDEN")
        c
            .withdraw(
                id,
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("RETIRADA"))
            .andExpect(jsonPath("$.proof.size").value(PDF.size))
        assertEquals("RELEASED", c.query("SELECT status FROM stored_file WHERE upload_id = ?::uuid", upload).single()["status"])
        assertEquals("ATTACHED", c.statusOfProof(id))
        c.hr.get("$path/$id/proof").andExpect(status().isOk)
        // The employee is free again; a draft is discarded with no reason.
        val draft =
            c.hr
                .post(
                    "$path/suspensions",
                    """{"draft":true,"employeeId":"$file"}""",
                    key(),
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        c.hr
            .post(
                "$path/$draft/withdraw",
                null,
                mapOf("If-Match" to "\"1\""),
            ).andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("DESCARTADA"))
        assertEquals(1, auditEvents(c.tenant, "payroll_movement.discard").size)
        assertEquals(1, auditEvents(c.tenant, "payroll_movement.withdraw").size)
        assertFalse(auditEvents(c.tenant, "payroll_movement.withdraw").single().after!!.contains("t/${c.tenant}"))
    }

    @Test
    fun `TC-PRL-106-10 the list shows the suspension with its proof, never its key`() {
        val c = Company()
        c.period("Q1")
        val file = c.file("S-0402")
        val baja = c.file("S-0403")
        c.hr
            .post(
                "$path/terminations",
                """{"employeeId":"$baja","terminationDate":"2026-07-05","reference":"Carta 7"}""",
                key(),
            ).andExpect(status().isCreated)
        c.suspend(file, from = "2026-07-02", to = "2026-07-04").andExpect(status().isCreated)
        val listed = c.reader.get("$path?kind=SUSPENSION").andExpect(status().isOk)
        assertEquals(1, listed.read<List<Any>>("$.items").size)
        listed
            .andExpect(jsonPath("$.items[0].kind").value("SUSPENSION"))
            .andExpect(jsonPath("$.items[0].proof.name").isNotEmpty)
            .andExpect(jsonPath("$.items[0].proof.mime").value(PDF_TYPE))
            .andExpect(jsonPath("$.items[0].effectiveTo").value("2026-07-04"))
        assertFalse(listed.body().contains("t/${c.tenant}") || listed.body().contains("proofKey") || listed.body().contains("proof_key"))
        assertEquals(
            2,
            c.reader
                .get(path)
                .read<List<Any>>("$.items")
                .size,
        )
        c.nobody.get("$path?kind=SUSPENSION").expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-PRL-107-10 the suspension seen whole`() {
        val c = Company()
        c.period("Q1")
        val file = c.file("S-0404")
        val id = c.suspend(file, from = "2026-07-02", to = "2026-07-04", extra = mapOf("salaryAdjustment" to 1_000)).read<String>("$.id")
        c.reader
            .get("$path/$id")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"1\""))
            .andExpect(jsonPath("$.values.reference").value("Constancia IGSS 55-2026"))
            .andExpect(jsonPath("$.values.salaryAdjustment").value(1_000))
            .andExpect(jsonPath("$.values.proofName").isNotEmpty)
            .andExpect(jsonPath("$.revisions").isEmpty)
    }

    // ---- UC-PRL-108 ---------------------------------------------------------------------------------------------------------

    @Test
    fun `TC-PRL-108-01 the proof downloads, a PDF as an attachment`() {
        val c = Company()
        c.period("Q1")
        val pdfFile = c.file("S-0501")
        val pngFile = c.file("S-0502")
        val pdf = c.suspend(pdfFile, from = "2026-07-02", to = "2026-07-04").andExpect(status().isCreated).read<String>("$.id")
        val png =
            c
                .suspend(pngFile, c.proofUpload(type = "image/png", bytes = PNG), from = "2026-07-02", to = "2026-07-04")
                .andExpect(status().isCreated)
                .read<String>("$.id")
        c.withdraw(png).andExpect(status().isOk)
        val pdfLink = c.reader.get("$path/$pdf/proof").andExpect(status().isOk)
        pdfLink
            .andExpect(
                jsonPath("$.mime").value(PDF_TYPE),
            ).andExpect(jsonPath("$.size").value(PDF.size))
            .andExpect(jsonPath("$.name").isNotEmpty)
        assertTrue(pdfFile.isNotEmpty())
        assertTrue(fetch(pdfLink.read("$.url")).contentEquals(PDF), "the link reads the stored bytes back")
        assertTrue(pdfLink.read<String>("$.url").contains("response-content-disposition"), "a PDF is signed as an attachment")
        val pngLink = c.reader.get("$path/$png/proof").andExpect(status().isOk)
        assertTrue(fetch(pngLink.read("$.url")).contentEquals(PNG))
        assertFalse(pngLink.read<String>("$.url").contains("response-content-disposition"), "an image opens inline")
    }

    @Test
    fun `TC-PRL-108-02 refusals`() {
        val c = Company()
        c.period("Q1")
        val file = c.file("S-0503")
        val baja = c.file("S-0504")
        val bajaId =
            c.hr
                .post(
                    "$path/terminations",
                    """{"employeeId":"$baja","terminationDate":"2026-07-05","reference":"Carta 7"}""",
                    key(),
                ).read<String>("$.id")
        val draft = c.hr.post("$path/suspensions", """{"draft":true,"employeeId":"$file"}""", key()).read<String>("$.id")
        c.hr.get("$path/$bajaId/proof").expectError(404, "RESOURCE_NOT_FOUND")
        c.hr.get("$path/$draft/proof").expectError(404, "RESOURCE_NOT_FOUND")
        c.hr.get("$path/not-an-id/proof").expectError(404, "RESOURCE_NOT_FOUND")
        c.hr.get("$path/${UUID.randomUUID()}/proof").expectError(404, "RESOURCE_NOT_FOUND")
        c.nobody
            .get(
                "$path/$draft/proof",
            ).expectError(403, "AUTH_FORBIDDEN")
            .andExpect(jsonPath("$.params.permission").value("payroll.read"))
        // Another company's suspension is not found, whoever asks.
        val rival = Company()
        rival.period("Q1")
        val theirs =
            rival
                .suspend(
                    rival.file("S-0599"),
                    from = "2026-07-02",
                    to = "2026-07-04",
                ).andExpect(status().isCreated)
                .read<String>("$.id")
        c.hr.get("$path/$theirs/proof").expectError(404, "RESOURCE_NOT_FOUND")
        c.hr.get("$path/$theirs").expectError(404, "RESOURCE_NOT_FOUND")
        rival.hr.get("$path/$theirs/proof").andExpect(status().isOk)
    }

    @Test
    fun `TC-PRL-103-06 the database refuses a suspension without its proof or its dates`() {
        val c = Company()
        val q1 = c.period("Q1")
        val file = c.file("S-0601")
        val columns =
            "id, tenant_id, number, kind, status, period_id, frequency, payroll_employee_id, effective_from, reference, " +
                "recorded_by, created_by, updated_by"
        val values =
            "gen_random_uuid(), '${c.tenant}', 'MOV-2026-900001', 'SUSPENSION', 'REGISTRADA', '$q1', 'QUINCENAL', '$file', " +
                "'2026-07-02', 'Constancia 1', gen_random_uuid(), gen_random_uuid(), gen_random_uuid()"
        val refused = runCatching { c.owner("INSERT INTO payroll_personnel_movement ($columns) VALUES ($values)") }
        assertTrue(refused.isFailure, "no end date, no proof, no adjustment")
    }

    companion object {
        const val PDF_TYPE = "application/pdf"
        val PDF = "%PDF-1.7\n".toByteArray(Charsets.US_ASCII) + ByteArray(200) { it.toByte() }
        val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(120)
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(100)
    }
}
