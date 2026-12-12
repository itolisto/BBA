package com.bbacore.auth

import com.bbacore.platform.api.jobs.Jobs
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID

/** UC-ORG-008 and ADR-0026: a job is enqueued with its request, run by the worker, and followed by its creator only. */
class JobApiTest : AuthApiTest() {
    @Autowired
    private lateinit var jobs: Jobs

    @AfterEach
    fun reset() {
        ProbeJobHandler.fail = false
        ProbeJobHandler.stealLease = false
    }

    private fun enqueue(client: com.bbacore.testsupport.TestClient): UUID =
        UUID.fromString(client.post("/api/v1/probe/job").andExpect(status().isOk).read<String>("$.id"))

    @Test
    fun `TC-ORG-008-01 a job is queued, run and followed by its creator`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, "probe.write")
        val id = enqueue(client)

        client.get("/api/v1/jobs/$id").andExpect(jsonPath("$.status").value("QUEUED")).andExpect(jsonPath("$.progress.total").value(0))
        assertEquals(1, jobs.runPending(tenant))
        client
            .get("/api/v1/jobs/$id")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("SUCCEEDED"))
            .andExpect(jsonPath("$.type").value("PROBE_JOB"))
            .andExpect(jsonPath("$.progress.done").value(1))
            .andExpect(jsonPath("$.progress.total").value(2))
            .andExpect(jsonPath("$.result.attempt").value(1))
            .andExpect(jsonPath("$.error").isEmpty)
        assertEquals(0, jobs.runPending(tenant))
    }

    @Test
    fun `TC-ORG-008-02 a failing handler stores its error code`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, "probe.write")
        val id = enqueue(client)
        ProbeJobHandler.fail = true
        jobs.runPending(tenant)
        client
            .get("/api/v1/jobs/$id")
            .andExpect(jsonPath("$.status").value("FAILED"))
            .andExpect(jsonPath("$.error.code").value("RESOURCE_NOT_FOUND"))
            .andExpect(jsonPath("$.error.params.probe").value(true))
            .andExpect(jsonPath("$.result").isEmpty)
    }

    @Test
    fun `TC-ORG-008-03 only the creator reads a job, in its own company`() {
        val tenant = TestTenants.create()
        val creator = signedIn(tenant, "probe.write")
        val id = enqueue(creator)
        signedIn(tenant, "probe.write").get("/api/v1/jobs/$id").andExpect(status().isNotFound)
        signedIn(TestTenants.create(), "probe.write").get("/api/v1/jobs/$id").andExpect(status().isNotFound)
        creator.get("/api/v1/jobs/${UUID.randomUUID()}").andExpect(status().isNotFound)
        creator.get("/api/v1/jobs/$id").andExpect(status().isOk)
    }

    @Test
    fun `TC-ORG-008-04 a job whose lease ran out is run again, a leased one is left alone`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, "probe.write")
        val id = enqueue(client)
        TestTenants.asOwner(tenant) { c ->
            c.createStatement().use {
                it.executeUpdate(
                    "UPDATE job SET status = 'RUNNING', attempts = 1, claimed_until = now() + interval '1 hour', version = version + 1 WHERE id = '$id'",
                )
            }
        }
        assertEquals(0, jobs.runPending(tenant), "a job another worker holds is not taken")
        TestTenants.asOwner(tenant) { c ->
            c.createStatement().use {
                it.executeUpdate("UPDATE job SET claimed_until = now() - interval '1 minute', version = version + 1 WHERE id = '$id'")
            }
        }
        assertEquals(1, jobs.runPending(tenant))
        client.get("/api/v1/jobs/$id").andExpect(jsonPath("$.status").value("SUCCEEDED")).andExpect(jsonPath("$.result.attempt").value(2))
    }

    @Test
    fun `TC-ORG-008-05 the database keeps a job's rules`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, "probe.write")
        val id = enqueue(client)
        jobs.runPending(tenant)

        fun refused(
            expect: String,
            vararg sql: String,
        ) {
            val message = TestTenants.ownerAttempt(tenant, *sql)
            assertTrue(message != null && message.contains(expect), "${sql.toList()}: $message")
        }
        refused("a finished job never changes", "UPDATE job SET progress_done = 5, version = version + 1 WHERE id = '$id'")
        refused("a row is never deleted", "DELETE FROM job WHERE id = '$id'")
        refused("never truncated", "TRUNCATE job, company_export")
        refused("id, tenant, type and creator never change", "UPDATE job SET type = 'OTRO', version = version + 1 WHERE id = '$id'")
        val open = enqueue(client)
        refused("bumps the version by one", "UPDATE job SET status = 'RUNNING', claimed_until = now() WHERE id = '$open'")
        // The guard's order comes first (QUEUED, RUNNING, then an end state), so the end-state checks start from a legal RUNNING row.
        val running = "UPDATE job SET status = 'RUNNING', attempts = 1, claimed_until = now(), version = version + 1 WHERE id = '$open'"
        refused("job_error_ck", running, "UPDATE job SET status = 'FAILED', finished_at = now(), version = version + 1 WHERE id = '$open'")
        refused("job_result_ck", "UPDATE job SET result = '{}'::jsonb, version = version + 1 WHERE id = '$open'")
        refused("job_finished_ck", running, "UPDATE job SET status = 'SUCCEEDED', version = version + 1 WHERE id = '$open'")
        refused("job_lease_ck", "UPDATE job SET claimed_until = now(), version = version + 1 WHERE id = '$open'")
        refused("job_lease_ck", "UPDATE job SET status = 'RUNNING', version = version + 1 WHERE id = '$open'")
        refused(
            "a state goes forward only",
            "UPDATE job SET status = 'SUCCEEDED', finished_at = now(), version = version + 1 WHERE id = '$open'",
        )
        refused(
            "the attempt number never goes down",
            "UPDATE job SET attempts = 3, claimed_until = now(), status = 'RUNNING', version = version + 1 WHERE id = '$open'",
            "UPDATE job SET attempts = 2, version = version + 1 WHERE id = '$open'",
        )
        val other = UUID.randomUUID()
        refused(
            "a job is written QUEUED",
            "INSERT INTO job (id, tenant_id, type, status, created_by) VALUES ('$other', '$tenant', 'PROBE_JOB', 'RUNNING', '$other')",
        )
        refused("job_type_ck", "INSERT INTO job (id, tenant_id, type, created_by) VALUES ('$other', '$tenant', 'bad type', '$other')")
        refused("job_progress_ck", "UPDATE job SET progress_done = -1, version = version + 1 WHERE id = '$open'")
    }

    @Test
    fun `TC-ORG-008-06 a worker that lost its lease writes nothing`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant, "probe.write")
        val id = enqueue(client)
        ProbeJobHandler.stealLease = true
        jobs.runPending(tenant)
        // The handler's attempt was overtaken: its progress was refused and its end state never written.
        TestTenants.query(tenant, "SELECT status, attempts, progress_done, result::text AS result FROM job WHERE id = ?", id).single().let {
            assertEquals("RUNNING", it["status"])
            assertEquals(2, it["attempts"])
            assertEquals(0L, it["progress_done"])
            assertEquals(null, it["result"])
        }
    }
}
