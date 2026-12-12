package com.bbacore.ledger.jrn

import com.bbacore.ledger.LedgerFixtures
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * What the database itself refuses of a year's closing entry (BR-JRN-020, BR-JRN-021, BR-JRN-022; slice 22), each clause broken
 * with owner SQL past the application: the closing flag, the stored balances' closing columns and their drift, the line guard's
 * new block and its exemption, the closing's own guard, the agreement of its entries and the inactivation of its accounts.
 */
class YearCloseDatabaseTest : JournalApiTest() {
    private val perms = arrayOf("journal.post", "journal.read", "journal.void", "year_close.post", "period.read")

    private inner class Closing {
        val w = World(*perms)
        val approver: TestClient = w.other(*perms)
        val third: TestClient = w.other(*perms)
        val sales: UUID get() = w.accounts.getValue("411010101")
        val result: UUID get() = w.accounts.getValue("311040101")

        init {
            LedgerFixtures.openYear(w.tenant, 2025)
            w.owner("INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${w.tenant}', 'YEAR_RESULT', '$result')")
            w.post(entry("2025-06-10", "Venta", line(w.cash, 100_000, 0), line(sales, 0, 100_000))).andExpect(status().isCreated)
            w
                .post(entry("2025-07-10", "Pago", line(w.accounts.getValue("612010101"), 40_000, 0), line(w.cash, 0, 40_000)))
                .andExpect(status().isCreated)
        }

        fun requested(): String =
            w.client
                .post("/api/v1/year-closes", """{"year":2025}""", key())
                .andExpect(status().isCreated)
                .read("$.id")

        fun approved(): String = requested().also { decide(it, "approve").andExpect(status().isOk) }

        fun decide(
            id: String,
            action: String,
            client: TestClient = approver,
            version: Int = 1,
            reason: String? = null,
        ) = client.post("/api/v1/year-closes/$id/$action", reason?.let { """{"reason":"$it"}""" }, mapOf("If-Match" to "\"$version\""))

        fun december(): UUID = w.rows("SELECT id FROM accounting_period WHERE year = 2025 AND month = 12").single()["id"] as UUID
    }

    private fun failure(statement: () -> Unit): String {
        val thrown = assertThrows(Exception::class.java) { statement() }
        return generateSequence<Throwable>(thrown) { it.cause }.last().message ?: ""
    }

    @Test
    fun `TC-PER-011-06 the closing flag is the database's, TC-PER-011-07 the stored closing columns and their drift`() {
        val c = Closing()
        c.approved()

        assertEquals(
            listOf(true),
            c.w.rows("SELECT DISTINCT closing FROM journal_entry_line WHERE entry_number LIKE 'CI-%'").map { it["closing"] },
        )
        assertEquals(
            listOf(false),
            c.w.rows("SELECT DISTINCT closing FROM journal_entry_line WHERE entry_number LIKE 'DI-%'").map {
                it["closing"]
            },
        )
        assertTrue(failure { c.w.owner("UPDATE journal_entry_line SET closing = NOT closing") }.contains("never update"))
        assertEquals(0, c.w.rows("SELECT * FROM account_period_balance_drift()").size)
        // A stored closing column that no longer agrees with the lines is a difference of the weekly check.
        c.w.owner(
            "UPDATE account_period_balance SET closing_debit = closing_debit + 1 WHERE account_id = '${c.sales}' AND closing_debit > 0",
        )
        assertEquals(1, c.w.rows("SELECT * FROM account_period_balance_drift()").size)
        c.w.owner(
            "UPDATE account_period_balance SET closing_debit = closing_debit - 1 WHERE account_id = '${c.sales}' AND closing_debit > 0",
        )
        assertEquals(0, c.w.rows("SELECT * FROM account_period_balance_drift()").size)
    }

    @Test
    fun `TC-PER-011-08 the line guard refuses a result line in a closed year, even past the application`() {
        val c = Closing()
        c.approved()

        val message =
            PostgresTestContainer.ownerConnection().use { connection ->
                connection.autoCommit = false
                connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                    it.setString(1, c.w.tenant.toString())
                    it.execute()
                }
                val entry = UUID.randomUUID()
                val december = c.december()
                connection.createStatement().executeUpdate(
                    "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('${c.w.tenant}', 'DI', 2025, 1) " +
                        "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
                )
                connection.createStatement().executeUpdate(
                    "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                        "line_count, created_at, created_by, updated_at, updated_by) " +
                        "SELECT '$entry', '${c.w.tenant}', 'DI-2025-' || lpad(last_value::text, 6, '0'), 'DI', 'MANUAL', '2025-12-20', " +
                        "'$december', 'POSTED', 'GTQ', 10, 2, now(), '${UUID.randomUUID()}', now(), '${UUID.randomUUID()}' " +
                        "FROM number_sequence WHERE tenant_id = '${c.w.tenant}' AND type = 'DI' AND year = 2025",
                )
                try {
                    failure {
                        connection.createStatement().executeUpdate(
                            "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) VALUES " +
                                "('${c.w.tenant}', '$entry', 1, '${c.w.cash}', 10, 0), ('${c.w.tenant}', '$entry', 2, '${c.sales}', 0, 10)",
                        )
                    }
                } finally {
                    connection.rollback()
                }
            }
        assertTrue(message.contains("BR-JRN-021"), message)
    }

    @Test
    fun `TC-JRN-006-03 the closing's guard, TC-JRN-006-04 December open for its post and its void`() {
        val c = Closing()
        val id = c.requested()
        val requester = c.w.rows("SELECT requested_by FROM year_close").single()["requested_by"]

        // The requester never decides; a posting needs its parts; every other column is frozen; a closing is never deleted.
        assertTrue(
            failure {
                c.w.owner(
                    "UPDATE year_close SET status = 'RECHAZADO', decided_by = requested_by, decided_at = now(), " +
                        "reject_reason = 'x', version = 2",
                )
            }.contains("requester does not decide"),
        )
        assertTrue(
            failure {
                c.w.owner(
                    "UPDATE year_close SET status = 'CONTABILIZADO', decided_by = '${UUID.randomUUID()}', decided_at = now(), version = 2",
                )
            }.isNotEmpty(),
        )
        assertTrue(
            failure { c.w.owner("UPDATE year_close SET fiscal_year = 2024, version = 2") }.contains("only the decision and the void"),
        )
        assertTrue(failure { c.w.owner("DELETE FROM year_close") }.contains("never delete"))
        assertTrue(requester != null)

        c.decide(id, "approve").andExpect(status().isOk)
        val approver = c.w.rows("SELECT decided_by FROM year_close").single()["decided_by"]
        // Neither the requester nor the approver voids it, past the application too.
        for (who in listOf(requester, approver)) {
            assertTrue(
                failure {
                    c.w.owner(
                        "UPDATE year_close SET status = 'ANULADO', void_reason = 'x', voided_by = '$who', voided_at = now(), version = 3",
                    )
                }.contains("do not void it"),
            )
        }
        // December closed: neither the closing's void nor its post (a reopened December closes again only with its closing).
        LedgerFixtures.closePeriod(c.w.tenant, c.december())
        assertTrue(
            failure {
                c.w.owner(
                    "UPDATE year_close SET status = 'ANULADO', void_reason = 'x', voided_by = '${UUID.randomUUID()}', " +
                        "voided_at = now(), version = 3",
                )
            }.contains("December is open"),
        )
        c.decide(id, "void", client = c.third, version = 2, reason = "x").andExpect(status().isConflict)
    }

    @Test
    fun `TC-PER-011-09 an entry of the closing agrees with its part, and cannot be voided alone`() {
        val c = Closing()
        c.approved()

        val message =
            failure {
                c.w.owner(
                    "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '${UUID.randomUUID()}', " +
                        "version = version + 1 " +
                        "WHERE type = 'CI'",
                )
            }
        assertTrue(message.isNotEmpty(), message)
        assertEquals(listOf("POSTED"), c.w.rows("SELECT status FROM journal_entry WHERE type = 'CI'").map { it["status"] })
    }

    @Test
    fun `TC-PER-011-18 a closing line on another account is refused, TC-PER-011-19 a part only while its closing is pending`() {
        val c = Closing()
        val id = c.approved()

        // One closing line moved to the cash account past every trigger but the closing's own agreement, checked at commit.
        val message =
            failure {
                TestTenants.asOwner(c.w.tenant) { connection ->
                    val statement = connection.createStatement()
                    statement.executeUpdate("ALTER TABLE journal_entry DISABLE TRIGGER journal_entry_void_only_tg")
                    statement.executeUpdate("ALTER TABLE journal_entry_line DISABLE TRIGGER USER")
                    statement.executeUpdate(
                        "UPDATE journal_entry_line SET account_id = '${c.w.cash}' WHERE entry_number LIKE 'CI-%' AND line_no = 1",
                    )
                    statement.executeUpdate("ALTER TABLE journal_entry_line ENABLE TRIGGER USER")
                    statement.executeUpdate("UPDATE journal_entry SET status = 'POSTED' WHERE type = 'CI'")
                }
            }
        assertTrue(message.contains("closing lines on result accounts"), message)

        // The closing is posted, so no further part is accepted.
        val entry = c.w.rows("SELECT id FROM journal_entry WHERE type = 'CI'").single()["id"]
        val part =
            failure {
                c.w.owner(
                    "INSERT INTO year_close_part (id, tenant_id, year_close_id, part_no, entry_id, line_count, created_by) " +
                        "VALUES (gen_random_uuid(), '${c.w.tenant}', '$id', 2, '$entry', 2, '${UUID.randomUUID()}')",
                )
            }
        assertTrue(part.contains("parts are written while their closing is pending"), part)
    }

    @Test
    fun `TC-PER-011-10 an inactive result account is still closed, TC-PER-011-11 the year result account is held by its closing`() {
        val c = Closing()
        // T1-inact lets an income account go inactive with its balance; the closing entry's line on it is exempt (BR-JRN-011 refined).
        c.w.owner("UPDATE account SET status = 'INACTIVE', status_reason = 'x' WHERE id = '${c.sales}'")
        val id = c.approved()

        assertEquals(
            "CONTABILIZADO",
            c.w.client
                .get("/api/v1/year-closes/$id")
                .read<String>("$.status"),
        )
        assertEquals(3, c.w.rows("SELECT 1 FROM journal_entry_line WHERE closing").size)
        // The year result account holds the profit in the closing columns only: it is not inactivated at a balance.
        val message = failure { c.w.owner("UPDATE account SET status = 'INACTIVE', status_reason = 'x' WHERE id = '${c.result}'") }
        assertTrue(message.contains("zero balance"), message)
    }

    @Test
    fun `TC-PER-011-12 the approval waits for a posting in flight in the year's periods`() {
        val c = Closing()
        val id = c.requested()
        val pool = Executors.newSingleThreadExecutor()
        PostgresTestContainer.ownerConnection().use { posting ->
            posting.autoCommit = false
            posting.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, c.w.tenant.toString())
                it.execute()
            }
            // A posting in flight holds its period shared, as the posting does (BR-PER-008).
            posting.createStatement().execute("SELECT 1 FROM accounting_period WHERE id = '${c.december()}' FOR SHARE")
            try {
                val approving =
                    pool.submit<Pair<Int, String>> {
                        c
                            .decide(id, "approve")
                            .andReturn()
                            .response
                            .let { it.status to it.contentAsString }
                    }
                Thread.sleep(HOLD_MILLIS)
                assertTrue(!approving.isDone, "the approval waits for the posting: ${if (approving.isDone) approving.get() else ""}")
                posting.commit()
                assertEquals(200, approving.get(WAIT_SECONDS, TimeUnit.SECONDS).first)
            } finally {
                pool.shutdownNow()
            }
        }
    }

    private companion object {
        const val HOLD_MILLIS = 1000L
        const val WAIT_SECONDS = 30L
    }
}
