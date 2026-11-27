package com.bbacore.treasury.rec

import com.bbacore.testsupport.PostgresTestContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.Connection
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * TC-TRE-012-08 (increment 10a-2, BR-TRE-016 as one claim per line): a void releases its line's claim while a new posting from that
 * line runs. Through the API the new posting reads the live claim under the line's lock, so it either finds the line still claimed
 * (`POSTED`) or, the void committed, free; never two live documents of one line, never a deadlock. In the database a new claim of
 * the line waits on the claim's unique index for the void's transaction, never the other way round (the release locks the claim's
 * row only, not the line).
 */
class LineClaimApiTest : ReconciliationTestBase() {
    private val deposit: Company.() -> String = {
        """{"kind":"DEPOSITO","concept":"Depósito","counterpartAccountId":"${account("111020115")}"}"""
    }

    private fun Company.fromLine(
        statement: UUID,
        line: UUID,
    ): ResultActions =
        treasurer.post(
            "/api/v1/bank-statements/$statement/lines/$line/movement",
            deposit(),
            mapOf("Idempotency-Key" to UUID.randomUUID().toString()),
        )

    @Test
    fun `TC-TRE-012-08 a void's release and a new posting of its line at once`() {
        repeat(ROUNDS) {
            val c = Company()
            val s = c.imported(11, listOf(L("2026-11-10", 1_000, "DEP-1")), opening = 0)
            val line = c.lineId(s, 1_000)
            val first = c.fromLine(s, line).andExpect(status().isCreated)
            val movement = UUID.fromString(first.read("$.id"))
            c.removeMatch(s, UUID.fromString(first.read("$.match.id"))).andExpect(status().isOk)
            val (void, posting) =
                race(
                    {
                        c.manager.post("/api/v1/bank-movements/$movement/void", """{"reason":"Duplicado"}""", mapOf("If-Match" to "\"1\""))
                    },
                    { c.fromLine(s, line) },
                )
            assertEquals(200, void.first, "the void: ${void.second}")
            assertTrue(posting.first == 201 || (posting.first == 409 && posting.second.contains("\"POSTED\"")), "the posting: $posting")
            val live = c.rows("SELECT document_id FROM bank_statement_line_claim WHERE statement_line_id = ? AND status = 'ACTIVA'", line)
            val movements = c.rows("SELECT id FROM bank_movement WHERE statement_line_id = ? AND status = 'REGISTRADO'", line)
            assertEquals(if (posting.first == 201) 1 else 0, live.size)
            assertEquals(live.map { it["document_id"] }, movements.map { it["id"] }, "the live claim is the live movement's")
            assertEquals(
                "LIBERADA",
                c.rows("SELECT status FROM bank_statement_line_claim WHERE document_id = ?", movement).single()["status"],
            )
        }
    }

    @Test
    fun `TC-TRE-012-08 a new claim of the line waits for the release, never the other way round`() {
        val c = Company()
        val s = c.imported(11, listOf(L("2026-11-10", 1_000, "DEP-1")), opening = 0)
        val line = c.lineId(s, 1_000)
        val first = c.fromLine(s, line).andExpect(status().isCreated)
        val movement = UUID.fromString(first.read("$.id"))
        val entry = c.entryOf(movement)

        fun bound(connection: Connection) {
            connection.autoCommit = false
            connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)").use {
                it.setString(1, c.tenant.toString())
                it.execute()
            }
        }
        PostgresTestContainer.ownerConnection().use { releasing ->
            PostgresTestContainer.ownerConnection().use { claiming ->
                bound(releasing)
                bound(claiming)
                // The void's release, not committed: the claim's row locked, the line untouched.
                releasing.createStatement().use {
                    it.execute(
                        "UPDATE bank_statement_line_claim SET status = 'LIBERADA', released_at = " +
                            "now(), released_by = '${UUID.randomUUID()}' " +
                            "WHERE document_id = '$movement'",
                    )
                }
                assertEquals(
                    0,
                    releasing.createStatement().use { st ->
                        st
                            .executeQuery(
                                "SELECT count(*) FROM pg_locks l JOIN pg_class r ON r.oid = l.relation " +
                                    "WHERE l.pid = pg_backend_pid() AND r.relname = 'bank_statement_line' AND l.mode = 'RowShareLock'",
                            ).use { rs ->
                                rs.next()
                                rs.getInt(1)
                            }
                    },
                    "the release takes no row lock of the line",
                )
                val pool = Executors.newSingleThreadExecutor()
                val insert =
                    pool.submit<String?> {
                        runCatching {
                            claiming.createStatement().use {
                                it.execute(
                                    "INSERT INTO bank_statement_line_claim (id, tenant_id, " +
                                        "statement_line_id, document_type, document_id, " +
                                        "entry_id) VALUES ('${UUID.randomUUID()}', '${c.tenant}', '$line', 'BANK_MOVEMENT', " +
                                        "'${UUID.randomUUID()}', '$entry')",
                                )
                            }
                        }.exceptionOrNull()?.message
                    }
                Thread.sleep(WAIT_MS)
                assertTrue(!insert.isDone, "the new claim waits on the unique index for the releasing transaction")
                // The release is rolled back (its void failed): the waiting claim then meets the live claim.
                releasing.rollback()
                val refused = insert.get(30, TimeUnit.SECONDS)
                assertTrue(refused.orEmpty().contains("bank_statement_line_claim_line_uq"), "after the rollback: $refused")
                claiming.rollback()
                pool.shutdown()
            }
        }
        // The release committed (the void through the API), the match removed: a new posting of the line goes in.
        c.manager
            .post("/api/v1/bank-movements/$movement/void", """{"reason":"Duplicado"}""", mapOf("If-Match" to "\"1\""))
            .andExpect(status().isOk)
        c.removeMatch(s, UUID.fromString(first.read("$.match.id"))).andExpect(status().isOk)
        c.fromLine(s, line).andExpect(status().isCreated)
    }

    /** Two requests at the same moment; answers each one's status and body, in the order given. */
    private fun race(
        first: () -> ResultActions,
        second: () -> ResultActions,
    ): List<Pair<Int, String>> {
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        val tasks =
            listOf(first, second).map { call ->
                pool.submit<Pair<Int, String>> {
                    start.await()
                    val response = call().andReturn().response
                    response.status to response.contentAsString
                }
            }
        start.countDown()
        val answers = tasks.map { it.get(60, TimeUnit.SECONDS) }
        pool.shutdown()
        return answers
    }

    private companion object {
        const val ROUNDS = 4
        const val WAIT_MS = 500L
    }
}
