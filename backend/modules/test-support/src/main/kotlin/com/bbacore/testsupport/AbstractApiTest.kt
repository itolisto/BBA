package com.bbacore.testsupport

import org.junit.jupiter.api.AfterEach
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.test.web.servlet.MockMvc
import java.util.UUID

/**
 * Base class of the `api` tests (ADR-0011): requests go through the whole application (filters, the session
 * probe, the access checks, the tenant binding) against the shared database, as the application role.
 *
 * Name each test after the `TC` id of its use case.
 */
@AutoConfigureMockMvc
abstract class AbstractApiTest : AbstractIntegrationTest() {
    @Autowired
    protected lateinit var mockMvc: MockMvc

    @Autowired
    protected lateinit var clock: MutableClock

    @AfterEach
    fun resetClock() {
        clock.reset()
    }

    /** A new browser, with no cookies and its own network address. */
    protected fun client(): TestClient = TestClient(mockMvc)

    /** A browser signed in as a new user of [tenantId] whose profile grants [permissions]. */
    protected fun signedIn(
        tenantId: UUID,
        vararg permissions: String,
    ): TestClient {
        val person = TestUsers.createUser(tenantId, *permissions)
        return client().also { it.signIn(person.email) }
    }

    /** The audit events of [tenantId] with [action], oldest first, read as the owner with that tenant bound. */
    protected fun auditEvents(
        tenantId: UUID,
        action: String,
    ): List<AuditRow> =
        TestTenants.asOwner(tenantId) { connection ->
            connection
                .prepareStatement(
                    "SELECT actor_type, actor_id, entity_type, entity_id, before::text, after::text, host(ip), user_agent, trace_id, " +
                        "severity " +
                        "FROM audit_event WHERE action = ? ORDER BY occurred_at, id",
                ).use { statement ->
                    statement.setString(1, action)
                    statement.executeQuery().use { rows ->
                        buildList {
                            while (rows.next()) {
                                add(
                                    AuditRow(
                                        actorType = rows.getString(1),
                                        actorId = rows.getObject(2, UUID::class.java),
                                        entityType = rows.getString(3),
                                        entityId = rows.getObject(4, UUID::class.java),
                                        before = rows.getString(5),
                                        after = rows.getString(6),
                                        ip = rows.getString(7),
                                        userAgent = rows.getString(8),
                                        traceId = rows.getString(9),
                                        severity = rows.getString(10),
                                    ),
                                )
                            }
                        }
                    }
                }
        }
}

data class AuditRow(
    val actorType: String,
    val actorId: UUID?,
    val entityType: String,
    val entityId: UUID?,
    val before: String?,
    val after: String?,
    val ip: String?,
    val userAgent: String?,
    val traceId: String?,
    val severity: String,
)
