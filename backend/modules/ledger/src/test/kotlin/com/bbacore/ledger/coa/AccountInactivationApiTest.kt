package com.bbacore.ledger.coa

import com.bbacore.ledger.jrn.JournalApiTest
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.TestClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** UC-COA-008 and UC-COA-009: inactivate and reactivate an account (BR-COA-009), and the database's guard behind them. */
class AccountInactivationApiTest : JournalApiTest() {
    @Autowired private lateinit var jdbc: JdbcClient

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private val reason = """{"reason":"Cuenta en desuso"}"""

    private fun World.inactivate(
        code: String,
        version: String = "\"1\"",
        body: String = reason,
        client: TestClient = this.client,
    ) = client.post("/api/v1/accounts/${accounts.getValue(code)}/deactivate", body, mapOf("If-Match" to version))

    private fun World.reactivate(
        code: String,
        version: String,
    ) = client.post("/api/v1/accounts/${accounts.getValue(code)}/reactivate", "{}", mapOf("If-Match" to version))

    private fun World.status(code: String) =
        rows("SELECT status, status_reason, version FROM account WHERE id = ?", accounts.getValue(code)).single()

    private fun world() = World("journal.post", "journal.read", "account.read", "account.update")

    @Test
    fun `TC-COA-008-01 inactivate a result account with a balance, and reactivate it`() {
        val w = world()
        val caller: String = w.client.get("/api/v1/me").read("$.user.id")
        w
            .post(
                entry("2026-03-10", "Venta", line(w.cash, 5000, 0), line(w.accounts.getValue("411010101"), 0, 5000)),
            ).andExpect(status().isCreated)

        w
            .inactivate("411010101")
            .andExpect(status().isOk)
            .andExpect(header().string("ETag", "\"2\""))
            .andExpect(jsonPath("$.status").value("INACTIVE"))
            .andExpect(jsonPath("$.statusReason").value("Cuenta en desuso"))
        assertEquals(mapOf("status" to "INACTIVE", "status_reason" to "Cuenta en desuso", "version" to 2L), w.status("411010101"))
        val event = auditEvents(w.tenant, "account.deactivate").single()
        assertEquals("CRITICAL", event.severity)
        assertEquals(UUID.fromString(caller), event.actorId)
        // BR-JRN-011: the inactive account takes no new line.
        w
            .post(
                entry("2026-03-11", "Venta", line(w.cash, 100, 0), line(w.accounts.getValue("411010101"), 0, 100)),
            ).expectError(422, "JRN_ACCOUNT_INACTIVE")

        w
            .reactivate("411010101", "\"2\"")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.status").value("ACTIVE"))
            .andExpect(jsonPath("$.statusReason").value(null as Any?))
        assertEquals(mapOf("status" to "ACTIVE", "status_reason" to null, "version" to 3L), w.status("411010101"))
        assertEquals(1, auditEvents(w.tenant, "account.reactivate").size)
    }

    @Test
    fun `TC-COA-008-02 a balance-sheet account needs a zero balance over every date`() {
        val w = world()
        w.posted("2026-03-10", 12500)
        w.inactivate("111010101").expectError(422, "COA_ACCOUNT_HAS_BALANCE")
        // The balance is counted over every period: a line dated next month counts too.
        w
            .inactivate("211010101")
            .andExpect(status().isUnprocessableContent)
            .andExpect(jsonPath("$.params.balance").value(12500))
            .andExpect(jsonPath("$.params.side").value("DEBIT"))
        w.post(entry("2026-04-15", "Cobro", line(w.cash, 12500, 0), line(w.suppliers, 0, 12500))).andExpect(status().isCreated)
        w.inactivate("111010101").andExpect(status().isOk)
        w.inactivate("211010101").andExpect(status().isOk)
        assertEquals("INACTIVE", w.status("111010101")["status"])
    }

    @Test
    fun `TC-COA-008-03 a system role holds the account`() {
        val w = world()
        w.owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${w.tenant}', 'CASH', '${w.cash}')")
        w
            .inactivate("111010101")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("COA_INACTIVATION_HELD"))
            .andExpect(jsonPath("$.params.holder").value("SYSTEM_ROLE"))
            .andExpect(jsonPath("$.params.holderCode").value("CASH"))
        assertEquals("ACTIVE", w.status("111010101")["status"])
    }

    @Test
    fun `TC-COA-008-04 a grouping account with an active child, then with none`() {
        val w = world()
        w.inactivate("1110101").expectError(409, "COA_GROUP_HAS_ACTIVE_CHILD")
        val children = w.rows("SELECT code FROM account WHERE parent_id = ? ORDER BY code", w.accounts.getValue("1110101"))
        assertTrue(children.isNotEmpty())
        children.forEach { w.inactivate(it["code"] as String).andExpect(status().isOk) }
        w.inactivate("1110101").andExpect(status().isOk)
    }

    @Test
    fun `TC-COA-009-01 reactivate under an inactive parent is refused`() {
        val w = world()
        w.inactivate("4110101").andExpect(status().isConflict)
        w.rows("SELECT code FROM account WHERE parent_id = ? ORDER BY code", w.accounts.getValue("4110101")).forEach {
            w.inactivate(it["code"] as String).andExpect(status().isOk)
        }
        w.inactivate("4110101").andExpect(status().isOk)
        val child =
            w
                .rows(
                    "SELECT code FROM account WHERE parent_id = ? ORDER BY code LIMIT 1",
                    w.accounts.getValue("4110101"),
                ).single()["code"] as String
        w.reactivate(child, "\"2\"").expectError(422, "COA_PARENT_INACTIVE")
        w.reactivate("4110101", "\"2\"").andExpect(status().isOk)
        w.reactivate(child, "\"2\"").andExpect(status().isOk)
    }

    @Test
    fun `TC-COA-008-05 state and version errors`() {
        val w = world()
        w.inactivate("411010101").andExpect(status().isOk)
        w.inactivate("411010101", "\"2\"").expectError(409, "COA_ACCOUNT_STATUS_INVALID")
        w.inactivate("411010101", "\"1\"").expectError(412, "VERSION_CONFLICT")
        w.reactivate("411010101", "\"2\"").andExpect(status().isOk)
        w.reactivate("411010101", "\"3\"").expectError(409, "COA_ACCOUNT_STATUS_INVALID")
        w.inactivate("411010201", body = """{"reason":""}""").expectError(400, "VALIDATION_FAILED")
        w.inactivate("411010201", body = "{}").expectError(400, "VALIDATION_FAILED")
        w.client
            .post(
                "/api/v1/accounts/${UUID.randomUUID()}/deactivate",
                reason,
                mapOf("If-Match" to "\"1\""),
            ).expectError(404, "RESOURCE_NOT_FOUND")
        val reader = w.other("account.read")
        reader.post("/api/v1/accounts/${w.cash}/deactivate", reason, mapOf("If-Match" to "\"1\"")).expectError(403, "AUTH_FORBIDDEN")
    }

    @Test
    fun `TC-COA-008-06 a posting and an inactivation of one account wait for each other`() {
        val w = world()
        w.posted("2026-03-10", 12500)
        w.post(entry("2026-03-12", "Cobro", line(w.cash, 12500, 0), line(w.suppliers, 0, 12500))).andExpect(status().isCreated)
        // Both accounts net zero. A second posting racing the inactivation either lands first (the inactivation is then refused for
        // its balance) or comes second (refused as inactive): never both succeed.
        val pool = Executors.newFixedThreadPool(2)
        try {
            val results =
                listOf(
                    Callable {
                        w
                            .post(
                                entry("2026-03-13", "Pago", line(w.suppliers, 700, 0), line(w.cash, 0, 700)),
                            ).andReturn()
                            .response.status
                    },
                    Callable {
                        w
                            .inactivate("111010101")
                            .andReturn()
                            .response.status
                    },
                ).map { pool.submit(it) }.map { it.get(60, TimeUnit.SECONDS) }
            val posted = results[0] == 201
            val inactivated = results[1] == 200
            assertTrue(posted != inactivated, "exactly one of them wins: $results")
            val net = w.rows("SELECT sum(debit) - sum(credit) AS net FROM journal_entry_line WHERE account_id = ?", w.cash).single()["net"]
            assertEquals(if (posted) -700L else 0L, (net as Number).toLong())
        } finally {
            pool.shutdown()
        }
    }

    /** Runs [sql] as the application role with the tenant bound; the error's text, or null when accepted. */
    private fun refusal(
        tenant: UUID,
        sql: String,
    ): String? =
        runCatching { tenantTransaction.execute(tenant) { jdbc.sql(sql).update() } }
            .exceptionOrNull()
            ?.let { error -> generateSequence(error) { it.cause }.mapNotNull { it.message }.joinToString(" | ") }

    @Test
    fun `TC-COA-008-07 the database keeps the rule`() {
        val w = world()
        w.posted("2026-03-10", 12500)
        val set = "UPDATE account SET status = 'INACTIVE' WHERE code = "
        // A balance-sheet account with a balance, a group with an active child, a role's account.
        assertTrue(refusal(w.tenant, set + "'111010101'")?.contains("zero balance") == true)
        assertTrue(refusal(w.tenant, set + "'1110101'")?.contains("every sub-account is inactive") == true)
        w.owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${w.tenant}', 'CASH', '${w.cash}')")
        w.owner(
            "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${w.tenant}', 'SALES', '${w.accounts.getValue(
                "411010101",
            )}')",
        )
        assertTrue(refusal(w.tenant, set + "'411010101'")?.contains("a system role names it") == true)
        // A result account at any balance, a zero one of the balance sheet; then the reactivation under an inactive parent.
        assertEquals(null, refusal(w.tenant, set + "'411010201'"))
        val children = w.rows("SELECT code FROM account WHERE parent_id = ? ORDER BY code", w.accounts.getValue("4110103"))
        children.forEach { w.owner("UPDATE account SET status = 'INACTIVE' WHERE code = '${it["code"]}'") }
        w.owner("UPDATE account SET status = 'INACTIVE' WHERE code = '4110103'")
        val under = refusal(w.tenant, "UPDATE account SET status = 'ACTIVE' WHERE code = '${children.first()["code"]}'")
        assertTrue(under?.contains("an active parent") == true, under)
        // The reason is tied to INACTIVE and bounded; the application may write it.
        assertTrue(
            refusal(w.tenant, "UPDATE account SET status_reason = 'x' WHERE code = '111010102'")?.contains("account_status_reason_ck") ==
                true,
        )
        assertEquals(null, refusal(w.tenant, "UPDATE account SET status = 'INACTIVE', status_reason = 'x' WHERE code = '111010102'"))
        assertTrue(
            refusal(w.tenant, "UPDATE account SET status = 'INACTIVE', status_reason = '' WHERE code = '111010201'")
                ?.contains("account_status_reason_ck") == true,
        )
        // Still no write of the catalogue's other columns.
        assertTrue(refusal(w.tenant, "UPDATE account SET name = 'X' WHERE code = '111010101'")?.contains("permission denied") == true)
    }
}
