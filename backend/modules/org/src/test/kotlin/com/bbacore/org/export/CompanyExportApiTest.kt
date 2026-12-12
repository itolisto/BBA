package com.bbacore.org.export

import com.bbacore.platform.api.jobs.Jobs
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.jayway.jsonpath.JsonPath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.io.ByteArrayInputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID
import java.util.zip.ZipInputStream

/** UC-ORG-005..007 and UC-ORG-008: the company's data export (ADR-0026). */
class CompanyExportApiTest : AbstractApiTest() {
    @Autowired
    private lateinit var recovery: CompanyExportRecovery

    @Autowired
    private lateinit var jobs: Jobs

    private fun key() = mapOf("Idempotency-Key" to UUID.randomUUID().toString())

    private fun ResultActions.body(): String = andReturn().response.contentAsString

    private fun ResultActions.expectError(
        httpStatus: Int,
        code: String,
    ): ResultActions = andExpect(status().`is`(httpStatus)).andExpect(jsonPath("$.code").value(code))

    private fun TestClient.request(): ResultActions = post("/api/v1/company/exports", null, key())

    private fun zipOf(url: String): Map<String, String> {
        val response =
            HttpClient
                .newHttpClient()
                .send(
                    HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30)).build(),
                    HttpResponse.BodyHandlers.ofByteArray(),
                )
        assertEquals(200, response.statusCode())
        return ZipInputStream(ByteArrayInputStream(response.body())).use { zip ->
            buildMap {
                while (true) {
                    val entry = zip.nextEntry ?: break
                    put(entry.name, String(zip.readAllBytes(), Charsets.UTF_8))
                }
            }
        }
    }

    @Test
    fun `TC-ORG-005-01 a request queues a job, which builds the zip, and the link brings it`() {
        val tenant = TestTenants.create("Empresa Exportadora")
        val other = TestTenants.create("Empresa Vecina")
        TestDimensions.branch(tenant, TestDimensions.region(tenant, "01"), "0101", "Sucursal Uno")
        TestDimensions.branch(other, TestDimensions.region(other, "09"), "0901", "Sucursal Ajena")
        val client = signedIn(tenant, "company.export")

        val accepted = client.request().andExpect(status().isAccepted).andExpect(jsonPath("$.status").value("PENDING"))
        val body = accepted.body()
        val jobId = JsonPath.read<String>(body, "$.jobId")
        accepted.andExpect(header().string("Location", "/api/v1/jobs/$jobId"))
        client.get("/api/v1/jobs/$jobId").andExpect(jsonPath("$.status").value("QUEUED"))
        val audit = auditEvents(tenant, "company_export.request").single()
        assertEquals("CRITICAL", audit.severity)

        recovery.runFor(tenant)

        client
            .get("/api/v1/jobs/$jobId")
            .andExpect(jsonPath("$.status").value("SUCCEEDED"))
            .andExpect(jsonPath("$.progress.done").value(JsonPath.read<Int>(client.get("/api/v1/jobs/$jobId").body(), "$.progress.total")))
        val listed = client.get("/api/v1/company/exports").andExpect(status().isOk).andExpect(jsonPath("$.items[0].status").value("READY"))
        val export = JsonPath.read<String>(listed.body(), "$.items[0].id")
        assertTrue(JsonPath.read<Int>(listed.body(), "$.items[0].rowCount") > 0)
        assertEquals(64, JsonPath.read<String>(listed.body(), "$.items[0].sha256").length)

        val link = client.post("/api/v1/company/exports/$export/download").andExpect(status().isOk)
        val files = zipOf(JsonPath.read(link.body(), "$.url"))
        client.get("/api/v1/company/exports").andExpect(jsonPath("$.items[0].downloadedCount").value(1))
        assertEquals(1, auditEvents(tenant, "company_export.download").size)

        assertTrue("manifest.json" in files)
        assertTrue(files.getValue("manifest.json").contains("Empresa Exportadora"))
        assertTrue(files.getValue("branch.csv").contains("Sucursal Uno"))
        // The company's data only: nothing of the neighbour, in any file, and none of the tables held back.
        assertFalse(files.values.any { it.contains(other.toString()) || it.contains("Sucursal Ajena") })
        assertTrue(files.keys.none { it.startsWith("auth_") || it == "co_signature.csv" || it == "job.csv" || it == "outgoing_email.csv" })
        assertTrue(
            files
                .getValue("app_user.csv")
                .lines()
                .first()
                .split(",")
                .none { Regex("hash|token|secret|password|proof").containsMatchIn(it) },
        )
    }

    @Test
    fun `TC-ORG-005-02 one export at a time, and only for the holder of the code`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, "company.export")
        client.request().andExpect(status().isAccepted)
        client.request().expectError(409, "ORG_EXPORT_RUNNING")
        signedIn(tenant, "company.update").request().expectError(403, "AUTH_FORBIDDEN")
        // Once it has run, the company may ask again.
        recovery.runFor(tenant)
        client.request().andExpect(status().isAccepted)
    }

    @Test
    fun `TC-ORG-006-01 the list is newest first, sortable by createdAt, and the company's own`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, "company.export")
        val first = JsonPath.read<String>(client.request().body(), "$.id")
        recovery.runFor(tenant)
        clock.advance(Duration.ofSeconds(1))
        val second = JsonPath.read<String>(client.request().body(), "$.id")
        recovery.runFor(tenant)
        clock.advance(Duration.ofSeconds(1))
        val third = JsonPath.read<String>(client.request().body(), "$.id")
        TestTenants.asOwner(tenant) { c ->
            c.createStatement().use {
                it.executeUpdate(
                    "UPDATE company_export SET status = 'FAILED', version = version + 1 WHERE id = '$third'",
                )
            }
        }

        client
            .get("/api/v1/company/exports")
            .andExpect(jsonPath("$.items[0].id").value(third))
            .andExpect(jsonPath("$.items[0].status").value("FAILED"))
            .andExpect(jsonPath("$.items[1].id").value(second))
            .andExpect(jsonPath("$.items[2].id").value(first))
        client.get("/api/v1/company/exports", "sort" to "createdAt").andExpect(jsonPath("$.items[0].id").value(first))
        client.get("/api/v1/company/exports", "sort" to "state").expectError(400, "SORT_FIELD_INVALID")
        client.get("/api/v1/company/exports", "filter" to "x").expectError(400, "QUERY_PARAM_INVALID")
        signedIn(TestTenants.create(), "company.export").get("/api/v1/company/exports").andExpect(jsonPath("$.items").isEmpty)
    }

    @Test
    fun `TC-ORG-007-01 a download needs a ready export of the company`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, "company.export")
        val id = JsonPath.read<String>(client.request().body(), "$.id")
        client.post("/api/v1/company/exports/$id/download").expectError(409, "ORG_EXPORT_NOT_READY")
        client.post("/api/v1/company/exports/${UUID.randomUUID()}/download").expectError(404, "RESOURCE_NOT_FOUND")
        recovery.runFor(tenant)
        signedIn(TestTenants.create(), "company.export").post("/api/v1/company/exports/$id/download").expectError(404, "RESOURCE_NOT_FOUND")
        client.post("/api/v1/company/exports/$id/download").andExpect(status().isOk).andExpect(jsonPath("$.url").isNotEmpty)
    }

    @Test
    fun `TC-ORG-007-02 after seven days the export expires and lets go of its file`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, "company.export")
        val id = JsonPath.read<String>(client.request().body(), "$.id")
        recovery.runFor(tenant)
        val file = TestTenants.query(tenant, "SELECT file_id FROM company_export WHERE id = ?::uuid", id).single()["file_id"]
        assertNotNull(file)

        clock.advance(Duration.ofDays(6))
        recovery.runFor(tenant)
        assertEquals("READY", TestTenants.query(tenant, "SELECT status FROM company_export WHERE id = ?::uuid", id).single()["status"])

        clock.advance(Duration.ofDays(2))
        val later = signedIn(tenant, "company.export")
        later.post("/api/v1/company/exports/$id/download").expectError(410, "ORG_EXPORT_EXPIRED")
        recovery.runFor(tenant)
        later.get("/api/v1/company/exports").andExpect(jsonPath("$.items[0].status").value("EXPIRED"))
        later.post("/api/v1/company/exports/$id/download").expectError(410, "ORG_EXPORT_EXPIRED")
        assertEquals("RELEASED", TestTenants.query(tenant, "SELECT status FROM stored_file WHERE id = ?", file).single()["status"])
        assertEquals(0, jobs.runPending(tenant))
    }

    @Test
    fun `TC-ORG-005-08 an export whose job failed without saying so is failed by the next pass`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, "company.export")
        val accepted = client.request().andExpect(status().isAccepted).body()
        val id = JsonPath.read<String>(accepted, "$.id")
        val jobId = JsonPath.read<String>(accepted, "$.jobId")
        // The handler died before it could mark its row: the job is FAILED and the export still PENDING.
        TestTenants.asOwner(tenant) { c ->
            c.createStatement().use {
                it.executeUpdate(
                    "UPDATE job SET status = 'RUNNING', attempts = 1, claimed_until = now(), version = version + 1 WHERE id = '$jobId'",
                )
                it.executeUpdate(
                    "UPDATE job SET status = 'FAILED', claimed_until = NULL, error_code = 'INTERNAL_ERROR', finished_at = now(), " +
                        "version = version + 1 WHERE id = '$jobId'",
                )
            }
        }
        client.request().andExpect(status().isConflict).andExpect(jsonPath("$.code").value("ORG_EXPORT_RUNNING"))
        recovery.runFor(tenant)
        assertEquals("FAILED", TestTenants.query(tenant, "SELECT status FROM company_export WHERE id = ?::uuid", id).single()["status"])
        client.request().andExpect(status().isAccepted)
    }

    @Test
    fun `TC-ORG-005-07 a retry lets go of the file an earlier attempt left`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, "company.export")
        val id = JsonPath.read<String>(client.request().body(), "$.id")
        // What a crashed attempt leaves: an attached file for this export that the row does not name.
        val orphan = UUID.randomUUID()
        TestTenants.asOwner(tenant) { c ->
            c.createStatement().use {
                it.executeUpdate(
                    "INSERT INTO stored_file (id, tenant_id, upload_id, part, purpose, owner_id, object_key, content_type, size, " +
                        "expires_at, created_by) VALUES ('$orphan', '$tenant', '${UUID.randomUUID()}', 'export', 'company-export', " +
                        "'$id', 't/$tenant/company-export/$id/$orphan', 'application/zip', 10, now() + interval '1 hour', '$orphan')",
                )
                it.executeUpdate("UPDATE stored_file SET status = 'ATTACHED', version = version + 1 WHERE id = '$orphan'")
            }
        }
        recovery.runFor(tenant)
        assertEquals("RELEASED", TestTenants.query(tenant, "SELECT status FROM stored_file WHERE id = ?", orphan).single()["status"])
        val export = TestTenants.query(tenant, "SELECT status, file_id FROM company_export WHERE id = ?::uuid", id).single()
        assertEquals("READY", export["status"])
        assertTrue(export["file_id"] != orphan)
        assertEquals(
            1L,
            TestTenants
                .query(
                    tenant,
                    "SELECT count(*) AS n FROM stored_file WHERE owner_id = ?::uuid AND status = 'ATTACHED'",
                    id,
                ).single()["n"],
        )
    }

    @Test
    fun `TC-ORG-005-03 the database keeps an export's rules`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, "company.export")
        val id = JsonPath.read<String>(client.request().body(), "$.id")
        recovery.runFor(tenant)

        fun refused(
            expect: String,
            vararg sql: String,
        ) {
            val message = TestTenants.ownerAttempt(tenant, *sql)
            assertTrue(message != null && message.contains(expect), "${sql.toList()}: $message")
        }
        refused("a row is never deleted", "DELETE FROM company_export WHERE id = '$id'")
        refused("never truncated", "TRUNCATE company_export")
        refused(
            "id, tenant, job and requester never change",
            "UPDATE company_export SET requested_by = gen_random_uuid(), version = version + 1 WHERE id = '$id'",
        )
        refused("bumps the version by one", "UPDATE company_export SET downloaded_count = 5 WHERE id = '$id'")
        refused("keeps its file and counts", "UPDATE company_export SET row_count = 1, version = version + 1 WHERE id = '$id'")
        refused("goes forward only", "UPDATE company_export SET status = 'PENDING', version = version + 1 WHERE id = '$id'")
        refused("lets go of its file", "UPDATE company_export SET status = 'EXPIRED', version = version + 1 WHERE id = '$id'")
        // A second PENDING export for the company is refused by the index, whatever the service says.
        client.request().andExpect(status().isAccepted)
        val pending = TestTenants.query(tenant, "SELECT id, job_id FROM company_export WHERE status = 'PENDING'").single()
        val jobId = UUID.randomUUID()
        val second = UUID.randomUUID()
        val insert =
            "INSERT INTO job (id, tenant_id, type, created_by) VALUES ('$jobId', '$tenant', 'COMPANY_EXPORT', '$jobId'); " +
                "INSERT INTO company_export (id, tenant_id, job_id, requested_by%s) VALUES ('$second', '$tenant', '$jobId', '$jobId'%s)"
        refused("company_export_running_uk", insert.format("", ""))
        refused("an export is written PENDING", insert.format(", status", ", 'FAILED'"))
        refused(
            "company_export_counts_ck",
            "UPDATE company_export SET size_bytes = -1, version = version + 1 WHERE id = '${pending["id"]}'",
        )
        refused(
            "company_export_ready_ck",
            "UPDATE company_export SET expires_at = now(), version = version + 1 WHERE id = '${pending["id"]}'",
        )
        refused(
            "company_export_ready_ck",
            "UPDATE company_export SET sha256 = 'zz', version = version + 1 WHERE id = '${pending["id"]}'",
        )
        refused(
            "company_export_ready_ck",
            "UPDATE company_export SET file_id = '${UUID.randomUUID()}', version = version + 1 WHERE id = '${pending["id"]}'",
        )
        refused(
            "names its own attached file",
            "UPDATE company_export SET status = 'READY', file_id = NULL, version = version + 1 WHERE id = '${pending["id"]}'",
        )
        refused(
            "the download count never goes down",
            "UPDATE company_export SET downloaded_count = 2, version = version + 1 WHERE id = '$id'",
            "UPDATE company_export SET downloaded_count = 1, version = version + 1 WHERE id = '$id'",
        )
        refused(
            "a failed or expired export never changes",
            "UPDATE company_export SET status = 'FAILED', version = version + 1 WHERE id = '${pending["id"]}'; UPDATE company_export SET downloaded_count = 1, version = version + 1 WHERE id = '${pending["id"]}'",
        )
        assertEquals(1, jobs.runPending(tenant))
    }
}
