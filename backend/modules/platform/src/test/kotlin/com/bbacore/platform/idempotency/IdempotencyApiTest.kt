package com.bbacore.platform.idempotency

import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * `Idempotency-Key` on a create (ADR-0009, API_CONVENTIONS.md section 8), through a stand-in endpoint: a retry never
 * executes the work twice, however the retries are timed.
 */
class IdempotencyApiTest : AbstractApiTest() {
    @Autowired private lateinit var probe: IdempotencyProbe

    @BeforeEach
    @AfterEach
    fun resetProbe() = probe.reset()

    private val a = "/api/v1/probe-idempotent/a"
    private val b = "/api/v1/probe-idempotent/b"

    private fun send(
        client: TestClient,
        path: String,
        key: UUID?,
        body: String = """{"n":1}""",
    ) = client.post(path, body, key?.let { mapOf("Idempotency-Key" to it.toString()) } ?: emptyMap())

    private fun stored(tenant: UUID) = TestTenants.query(tenant, "SELECT 1 FROM idempotency_key").size

    @Test
    fun `the same key and request again replays the first response and does not run the work`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant)
        val key = UUID.randomUUID()

        val first =
            send(
                client,
                a,
                key,
            ).andExpect(status().isCreated).andExpect(header().string("Location", "/probe/1")).andReturn().response
        val again =
            send(
                client,
                a,
                key,
            ).andExpect(status().isCreated).andExpect(header().string("Location", "/probe/1")).andReturn().response

        assertEquals(first.contentAsString, again.contentAsString, "byte for byte")
        assertEquals(1, probe.runs.get())
        assertEquals(1, stored(tenant))
    }

    @Test
    fun `the same key with another body or another path is refused`() {
        val client = signedIn(TestTenants.create())
        val key = UUID.randomUUID()
        send(client, a, key).andExpect(status().isCreated)

        send(
            client,
            a,
            key,
            """{"n":2}""",
        ).andExpect(status().isUnprocessableEntity).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))
        send(client, b, key).andExpect(status().isUnprocessableEntity).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))
        assertEquals(1, probe.runs.get())
    }

    @Test
    fun `a missing or malformed key is a validation error that names the header`() {
        val client = signedIn(TestTenants.create())

        send(client, a, null)
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.fieldErrors[0].field").value("Idempotency-Key"))
            .andExpect(jsonPath("$.fieldErrors[0].code").value("REQUIRED"))
        client
            .post(a, """{"n":1}""", mapOf("Idempotency-Key" to "not-a-uuid"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.fieldErrors[0].code").value("INVALID_FORMAT"))
        assertEquals(0, probe.runs.get())
    }

    @Test
    fun `the replay comes before any state check, so it survives a change in the world`() {
        val client = signedIn(TestTenants.create())
        val key = UUID.randomUUID()
        send(client, a, key).andExpect(status().isCreated)

        // The work would now refuse; the first request is still the answer.
        probe.failWith = true
        send(client, a, key).andExpect(status().isCreated)

        assertEquals(1, probe.runs.get())
    }

    @Test
    fun `a request that failed stores nothing and can be sent again with the same key`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant)
        val key = UUID.randomUUID()
        probe.failWith = true

        send(client, a, key).andExpect(status().isBadRequest)
        assertEquals(0, stored(tenant))

        probe.failWith = false
        send(client, a, key).andExpect(status().isCreated)
        assertEquals(2, probe.runs.get())
        assertEquals(1, stored(tenant))
    }

    @Test
    fun `a stored response older than 24 hours is neither a replay nor an obstacle`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createUser(tenant)
        val client = client().also { it.signIn(person.email) }
        val key = UUID.randomUUID()
        send(client, a, key).andExpect(status().isCreated)

        clock.advance(Duration.ofHours(25))
        // The session of that day is gone (4 h idle limit): the same person signs in again.
        val later = client().also { it.signIn(person.email) }

        // Not a replay of the old response, and not a "reused key" for a different body either.
        send(later, a, key, """{"n":2}""").andExpect(status().isCreated).andExpect(header().string("Location", "/probe/2"))
        assertEquals(2, probe.runs.get())
        assertEquals(1, stored(tenant), "the old row was forgotten, the new one stored")
    }

    @Test
    fun `a response still inside 24 hours is replayed`() {
        val person = TestUsers.createUser(TestTenants.create())
        val client = client().also { it.signIn(person.email) }
        val key = UUID.randomUUID()
        send(client, a, key).andExpect(status().isCreated)

        clock.advance(Duration.ofHours(23))
        val later = client().also { it.signIn(person.email) }

        send(later, a, key).andExpect(status().isCreated).andExpect(header().string("Location", "/probe/1"))
        assertEquals(1, probe.runs.get())
    }

    @Test
    fun `keys are per user and per tenant`() {
        val key = UUID.randomUUID()
        val tenantA = TestTenants.create()
        val sameTenantOtherUser = signedIn(tenantA)
        val first = signedIn(tenantA)
        val otherTenant = signedIn(TestTenants.create())

        send(first, a, key).andExpect(status().isCreated)
        send(sameTenantOtherUser, a, key).andExpect(status().isCreated)
        send(otherTenant, a, key).andExpect(status().isCreated)

        assertEquals(3, probe.runs.get(), "the same key from three different users runs three times")
    }

    @Test
    fun `a duplicate sent while the first still runs is refused, and a later one replays`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createUser(tenant)
        val one = client().also { it.signIn(person.email) }
        val two = client().also { it.signIn(person.email) }
        val three = client().also { it.signIn(person.email) }
        val key = UUID.randomUUID()
        probe.entered = CountDownLatch(1)
        probe.gate = CountDownLatch(1)
        val pool = Executors.newSingleThreadExecutor()
        try {
            val first = pool.submit<Int> { send(one, a, key).andReturn().response.status }
            assertTrue(probe.entered!!.await(10, TimeUnit.SECONDS), "the first request is inside its work")

            // Same user, same key, same request, while the first is still running: never a second execution.
            send(two, a, key).andExpect(status().isConflict).andExpect(jsonPath("$.code").value("IDEMPOTENCY_IN_PROGRESS"))

            probe.gate!!.countDown()
            assertEquals(201, first.get(30, TimeUnit.SECONDS))
            send(three, a, key).andExpect(status().isCreated).andExpect(header().string("Location", "/probe/1"))
        } finally {
            probe.gate?.countDown()
            pool.shutdownNow()
        }

        assertEquals(1, probe.runs.get())
        assertEquals(1, stored(tenant))
    }

    @Test
    fun `twenty identical requests at the same moment run the work once`() {
        val tenant = TestTenants.create()
        val person = TestUsers.createUser(tenant)
        val key = UUID.randomUUID()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(TWENTY)
        val statuses =
            try {
                val results =
                    (1..TWENTY).map {
                        val browser = client().also { c -> c.signIn(person.email) }
                        pool.submit<Int> {
                            start.await()
                            send(browser, a, key).andReturn().response.status
                        }
                    }
                start.countDown()
                results.map { it.get(60, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }

        // Each answer is the first response, a replay of it, or "still running"; never a second execution.
        assertTrue(statuses.all { it == 201 || it == 409 }, statuses.toString())
        assertTrue(statuses.any { it == 201 })
        assertEquals(1, probe.runs.get(), statuses.toString())
        assertEquals(1, stored(tenant))
    }

    @Test
    fun `a request that waits too long for a lock answers 503 and may be tried again`() {
        val tenant = TestTenants.create()
        val client = signedIn(tenant)
        val key = UUID.randomUUID()
        TestTenants.asOwner(tenant) { connection ->
            connection
                .prepareStatement(
                    "INSERT INTO idempotency_key (tenant_id, user_id, key, request_hash, response_status, response_body, created_at) " +
                        "VALUES (?, ?, ?, ?, 201, '{}', now())",
                ).use { statement ->
                    statement.setObject(1, tenant)
                    statement.setObject(2, UUID.randomUUID())
                    statement.setObject(3, key)
                    statement.setBytes(4, ByteArray(32))
                    statement.executeUpdate()
                }
        }

        // Another connection holds the row; the request waits for the role's lock_timeout (5 s) and gives up.
        PostgresTestContainer.ownerConnection().use { holder ->
            holder.autoCommit = false
            holder.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, tenant.toString())
                it.execute()
            }
            holder.createStatement().executeQuery("SELECT 1 FROM idempotency_key WHERE key = '$key' FOR UPDATE").close()
            client
                .post("/api/v1/probe-idempotent/locked", """{"key":"$key"}""")
                .andExpect(status().isServiceUnavailable)
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"))
                .andExpect(header().string("Retry-After", "1"))
            holder.rollback()
        }

        // The lock is gone: the same request now goes through.
        client.post("/api/v1/probe-idempotent/locked", """{"key":"$key"}""").andExpect(status().isOk)
    }

    private companion object {
        const val TWENTY = 20
    }
}
