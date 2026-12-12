package com.bbacore.ledger.jrn

import com.bbacore.ledger.LedgerFixtures
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.LocalDate
import java.util.UUID

/**
 * What the database refuses to the application role whatever the application's code does, so that a bug can never
 * leave the books wrong (migrations `jrn_journal_entry`, `per_accounting_period`, `num_number_sequence` and
 * `platform_idempotency_key`). Every statement runs as `bba_app` in a transaction bound to the tenant, as the
 * application's own do; the few owner-role checks say so.
 */
class JournalDatabaseTest : AbstractApiTest() {
    @Autowired private lateinit var jdbc: JdbcClient

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private class StopHere : RuntimeException()

    private inner class World {
        val tenant: UUID = TestTenants.create()
        val accounts: Map<String, UUID> = LedgerFixtures.chart(tenant)
        val periods: Map<Int, UUID> = LedgerFixtures.openYear(tenant, 2026)
        val cash: UUID get() = accounts.getValue("111010101")
        val suppliers: UUID get() = accounts.getValue("211010101")

        fun <T> asApp(block: () -> T): T = tenantTransaction.execute(tenant, block)

        /** One statement as the application role, parameters by name. */
        fun run(
            sql: String,
            vararg named: Pair<String, Any?>,
        ): Int = asApp { exec(sql, *named) }

        fun exec(
            sql: String,
            vararg named: Pair<String, Any?>,
        ): Int {
            var statement = jdbc.sql(sql)
            named.forEach { (name, value) -> statement = statement.param(name, value) }
            return statement.update()
        }

        fun rows(
            sql: String,
            vararg parameters: Any?,
        ) = TestTenants.query(tenant, sql, *parameters)

        fun ownerSql(sql: String) = TestTenants.asOwner(tenant) { it.createStatement().executeUpdate(sql) }

        /** The next number from the real counter, as the application takes it (the database refuses any other number). */
        fun nextNumber(
            type: String,
            year: Int = 2026,
        ): String {
            val value =
                jdbc
                    .sql(
                        "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES (:t, :type, :year, 1) " +
                            "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1 RETURNING last_value",
                    ).param("t", tenant)
                    .param("type", type)
                    .param("year", year)
                    .query(Long::class.java)
                    .single()
            return "$type-$year-" + value.toString().padStart(NUMBER_WIDTH, '0')
        }

        fun insertEntry(
            id: UUID = UUID.randomUUID(),
            date: LocalDate = LocalDate.of(2026, 3, 10),
            period: UUID = periods.getValue(date.monthValue),
            total: Long = 12500,
            lineCount: Int = 2,
            origin: String = "MANUAL",
            reversalOf: UUID? = null,
            reference: String? = null,
            partner: Pair<String, UUID>? = null,
        ): UUID {
            val type = if (origin == "REVERSAL") "RV" else "DI"
            val now = clock.instant().toSqlTimestamp()
            exec(
                """
                INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total,
                  line_count, reference, reversal_of, partner_kind, partner_id, created_at, created_by, updated_at, updated_by)
                VALUES (:id, :tenant, :number, :type, :origin, :date, :period, 'POSTED', 'GTQ', :total,
                  :lines, :reference, :reversalOf, :partnerKind, :partnerId, :now, :user, :now, :user)
                """.trimIndent(),
                "id" to id,
                "tenant" to tenant,
                "number" to nextNumber(type, date.year),
                "type" to type,
                "origin" to origin,
                "date" to date,
                "period" to period,
                "total" to total,
                "lines" to lineCount,
                "reference" to reference,
                "reversalOf" to reversalOf,
                "partnerKind" to partner?.first,
                "partnerId" to partner?.second,
                "now" to now,
                "user" to UUID.randomUUID(),
            )
            return id
        }

        fun insertLine(
            entry: UUID,
            lineNo: Int,
            account: UUID,
            debit: Long,
            credit: Long,
        ) {
            exec(
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) " +
                    "VALUES (:tenant, :entry, :lineNo, :account, :debit, :credit)",
                "tenant" to tenant,
                "entry" to entry,
                "lineNo" to lineNo,
                "account" to account,
                "debit" to debit,
                "credit" to credit,
            )
        }

        /** The reversal of [original] (a two-line entry from [post]) and the void of the original, as the application does it. */
        fun reverse(
            original: UUID,
            date: LocalDate = LocalDate.of(2026, 3, 10),
            total: Long = 12500,
            partner: Pair<String, UUID>? = null,
        ): UUID {
            val number = rows("SELECT number FROM journal_entry WHERE id = ?", original).single()["number"].toString()
            val reversal =
                insertEntry(date = date, total = total, origin = "REVERSAL", reversalOf = original, reference = number, partner = partner)
            insertLine(reversal, 1, suppliers, 0, total)
            insertLine(reversal, 2, cash, total, 0)
            exec(
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'error', reversed_by = :reversal, version = version + 1, " +
                    "updated_by = :user WHERE id = :id AND version = 1 AND status = 'POSTED'",
                "reversal" to reversal,
                "user" to UUID.randomUUID(),
                "id" to original,
            )
            return reversal
        }

        /** A balanced two-line entry: [total] cents from suppliers to cash. */
        fun post(
            date: LocalDate = LocalDate.of(2026, 3, 10),
            total: Long = 12500,
            origin: String = "MANUAL",
            reversalOf: UUID? = null,
            reference: String? = null,
            partner: Pair<String, UUID>? = null,
        ): UUID {
            val id =
                insertEntry(date = date, total = total, origin = origin, reversalOf = reversalOf, reference = reference, partner = partner)
            insertLine(id, 1, suppliers, total, 0)
            insertLine(id, 2, cash, 0, total)
            return id
        }
    }

    /** The message of the root cause: a trigger that fires at commit surfaces as a transaction exception. */
    private fun failure(statement: () -> Unit): String {
        val thrown = assertThrows(Exception::class.java) { statement() }
        return generateSequence<Throwable>(thrown) { it.cause }.last().message ?: ""
    }

    private val untrue = "do not match its total and line count, or do not balance"

    // ---- balance and completeness (BR-JRN-001, BR-JRN-002) -----------------------------------------------------------

    @Test
    fun `a balanced entry with its lines commits`() {
        val w = World()

        val id = w.asApp { w.post() }

        assertEquals(2, w.rows("SELECT 1 FROM journal_entry_line WHERE entry_id = ?", id).size)
    }

    @Test
    fun `an entry whose debits and credits differ cannot commit (BR-JRN-001)`() {
        val w = World()

        val message =
            failure {
                w.asApp {
                    val id = w.insertEntry(total = 12500)
                    w.insertLine(id, 1, w.suppliers, 12500, 0)
                    w.insertLine(id, 2, w.cash, 0, 12000)
                }
            }

        assertTrue(message.contains(untrue), message)
        assertEquals(0, w.rows("SELECT 1 FROM journal_entry").size)
    }

    @Test
    fun `an entry needs two lines, and its stored total and line count must be true (BR-JRN-002)`() {
        val w = World()

        // One line behind a stored count of two.
        assertTrue(failure { w.asApp { w.insertEntry(total = 100).also { w.insertLine(it, 1, w.cash, 100, 0) } } }.contains(untrue))
        // Lines that balance with each other but not with the stored total.
        val wrongTotal =
            failure {
                w.asApp {
                    val id = w.insertEntry(total = 999)
                    w.insertLine(id, 1, w.suppliers, 100, 0)
                    w.insertLine(id, 2, w.cash, 0, 100)
                }
            }
        assertTrue(wrongTotal.contains(untrue))
        // An entry with no lines at all.
        assertTrue(failure { w.asApp { w.insertEntry() } }.contains(untrue))
        // A stored line count below two is refused when the row is inserted.
        assertTrue(failure { w.asApp { w.insertEntry(lineCount = 1) } }.contains("journal_entry_line_count_check"))
        assertEquals(0, w.rows("SELECT 1 FROM journal_entry").size)
    }

    @Test
    fun `a line appended to a posted entry later cannot commit`() {
        val w = World()
        val id = w.asApp { w.post() }

        val unbalanced = failure { w.asApp { w.insertLine(id, 3, w.cash, 500, 0) } }
        val balancingPair =
            failure {
                w.asApp {
                    w.insertLine(id, 3, w.cash, 500, 0)
                    w.insertLine(id, 4, w.suppliers, 0, 500)
                }
            }

        assertTrue(unbalanced.contains(untrue), unbalanced)
        // Balanced among themselves, but the entry's stored line count and total do not move.
        assertTrue(balancingPair.contains(untrue), balancingPair)
        assertEquals(2, w.rows("SELECT 1 FROM journal_entry_line WHERE entry_id = ?", id).size)
    }

    @Test
    fun `a line has one side and an amount within the cap (BR-JRN-002, BR-JRN-007)`() {
        val w = World()
        val cap = 1_000_000_000_000

        listOf(
            Triple(100L, 100L, "journal_entry_line_side_ck"),
            Triple(0L, 0L, "journal_entry_line_side_ck"),
            Triple(-1L, 0L, "journal_entry_line_debit_check"),
            Triple(cap + 1, 0L, "journal_entry_line_debit_check"),
            Triple(0L, cap + 1, "journal_entry_line_credit_check"),
        ).forEach { (debit, credit, constraint) ->
            val message = failure { w.asApp { w.insertLine(w.insertEntry(), 1, w.cash, debit, credit) } }
            assertTrue(message.contains(constraint), "debit $debit credit $credit: $message")
        }
        // The cap itself is allowed.
        w.asApp { w.post(total = cap) }
    }

    // ---- posted records never change (BR-JRN-005) -----------------------------------------------------------------

    @Test
    fun `TC-JRN-001-26 posted lines cannot change, not even by the owner`() {
        val w = World()
        val id = w.asApp { w.post() }

        assertTrue(
            failure { w.run("UPDATE journal_entry_line SET debit = 1 WHERE entry_id = :id", "id" to id) }.contains("permission denied"),
        )
        assertTrue(failure { w.run("DELETE FROM journal_entry_line WHERE entry_id = :id", "id" to id) }.contains("permission denied"))
        // The owner has the privilege, so the trigger is what refuses.
        assertTrue(failure { w.ownerSql("UPDATE journal_entry_line SET debit = debit + 1") }.contains("never update"))
        assertTrue(failure { w.ownerSql("DELETE FROM journal_entry_line") }.contains("never delete"))
        // Since 10a the bank reconciliation's tables reference the lines, so a plain TRUNCATE is refused for that first.
        assertTrue(
            failure { w.ownerSql("TRUNCATE journal_entry_line") }.let { it.contains("never truncate") || it.contains("foreign key") },
        )
        assertTrue(failure { w.ownerSql("TRUNCATE journal_entry CASCADE") }.contains("never truncate"))
        assertEquals(2, w.rows("SELECT 1 FROM journal_entry_line WHERE entry_id = ?", id).size)
    }

    @Test
    fun `TC-JRN-001-26 a posted entry changes in one way only, from posted to voided`() {
        val w = World()
        val original = w.asApp { w.post() }
        val second = w.asApp { w.post() }

        // Not through a column the role cannot update, and not by delete.
        assertTrue(
            failure { w.run("UPDATE journal_entry SET concept = 'otro' WHERE id = :id", "id" to original) }.contains("permission denied"),
        )
        assertTrue(failure { w.run("UPDATE journal_entry SET total = 1 WHERE id = :id", "id" to original) }.contains("permission denied"))
        assertTrue(failure { w.run("DELETE FROM journal_entry WHERE id = :id", "id" to original) }.contains("permission denied"))
        // Not by a void that does not say why, or by which reversal (the trigger answers before the CHECK would).
        val noReason = "UPDATE journal_entry SET status = 'VOIDED', version = version + 1, updated_by = gen_random_uuid() WHERE id = :id"
        assertTrue(failure { w.run(noReason, "id" to original) }.contains("must be this entry's reversal"))

        // A proper void: the reversal first, then the original.
        w.asApp { w.reverse(original) }

        // A voided entry never goes back, and a void moves the version by one only.
        val back =
            "UPDATE journal_entry SET status = 'POSTED', void_reason = NULL, reversed_by = NULL, version = version + 1 WHERE id = :id"
        assertTrue(failure { w.run(back, "id" to original) }.contains("the only change is POSTED to VOIDED"))
        val twoUp =
            "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = :r, version = version + 2 WHERE id = :id"
        assertTrue(failure { w.run(twoUp, "r" to original, "id" to second) }.contains("version goes up by one"))
        // Even the owner cannot alter what identifies an entry while voiding it.
        val tamper =
            "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$original', total = total + 1, " +
                "version = version + 1 WHERE id = '$second'"
        assertTrue(failure { w.ownerSql(tamper) }.contains("a void changes only"))
    }

    @Test
    fun `a void must name the reversal of that very entry`() {
        val w = World()
        val a = w.asApp { w.post() }
        val b = w.asApp { w.post() }

        // B is voided properly, then A is voided naming B's reversal: same date, period, total, lines, but not A's reversal.
        val message =
            failure {
                w.asApp {
                    val reversalOfB = w.reverse(b)
                    w.exec(
                        "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = :r, version = version + 1, updated_by = gen_random_uuid() WHERE id = :id",
                        "r" to reversalOfB,
                        "id" to a,
                    )
                }
            }

        assertTrue(message.contains("must be this entry's reversal"), message)
        assertEquals(listOf("POSTED", "POSTED"), w.rows("SELECT status FROM journal_entry").map { it["status"] })
    }

    @Test
    fun `an entry can be reversed once`() {
        val w = World()
        val original = w.asApp { w.post() }
        w.asApp { w.reverse(original) }

        // The second reversal is refused at the door: its original is no longer a posted entry.
        val message = failure { w.asApp { w.reverse(original) } }

        assertTrue(message.contains("reverses one posted entry that is not a reversal"), message)
        assertEquals(1, w.rows("SELECT 1 FROM journal_entry WHERE reversal_of = ?", original).size)
    }

    @Test
    fun `two reversals of one posted entry in the same transaction hit the unique index`() {
        val w = World()
        val original = w.asApp { w.post() }
        val number = w.rows("SELECT number FROM journal_entry WHERE id = ?", original).single()["number"].toString()

        val message =
            failure {
                w.asApp {
                    w.insertEntry(origin = "REVERSAL", reversalOf = original, reference = number)
                    w.insertEntry(origin = "REVERSAL", reversalOf = original, reference = number)
                }
            }

        assertTrue(message.contains("journal_entry_one_reversal_uq"), message)
    }

    @Test
    fun `a manual entry may carry the reference of its document, never a blank one or one with a control character`() {
        val w = World()
        w.asApp { w.post(reference = "FAC-4471") }
        assertTrue(failure { w.asApp { w.post(reference = " FAC-4471") } }.contains("journal_entry_reference_ck"))
        assertTrue(failure { w.asApp { w.post(reference = "") } }.contains("journal_entry_reference_ck"))
        assertTrue(failure { w.asApp { w.post(reference = "FAC\t4471") } }.contains("journal_entry_reference_ck"))
        assertTrue(failure { w.asApp { w.post(reference = "FAC\u00854471") } }.contains("journal_entry_reference_ck"))
        assertTrue(failure { w.asApp { w.post(reference = "x".repeat(31)) } }.contains("journal_entry_reference_check"))
        assertEquals(listOf("FAC-4471"), w.rows("SELECT reference FROM journal_entry").map { it["reference"] })
    }

    @Test
    fun `a reversal says what it reverses, is of type RV, and exists only with the void of its original`() {
        val w = World()
        val original = w.asApp { w.post() }
        val number = w.rows("SELECT number FROM journal_entry WHERE id = ?", original).single()["number"].toString()

        // A reversal that names no original, and an original that claims to reverse one.
        assertTrue(failure { w.asApp { w.insertEntry(origin = "REVERSAL") } }.contains("reverses one posted entry"))
        assertTrue(failure { w.asApp { w.insertEntry(reversalOf = original, reference = number) } }.contains("journal_entry_reversal_ck"))
        // Nor a reversal a reference of another number.
        assertTrue(
            failure { w.asApp { w.insertEntry(origin = "REVERSAL", reversalOf = original, reference = "DI-2026-999999") } }
                .contains("reverses one posted entry"),
        )
        // A reversal of another total, or dated before its manual original (ADR-0021: on its date or later).
        assertTrue(failure { w.asApp { w.reverse(original, total = 100) } }.contains("reverses one posted entry"))
        assertTrue(
            failure { w.asApp { w.reverse(original, date = LocalDate.of(2026, 3, 9)) } }.contains("reverses one posted entry"),
        )
        // Nor with a partner its original does not name (BR-JRN-017).
        assertTrue(
            failure {
                w.asApp {
                    w.exec(
                        "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                            "line_count, reference, reversal_of, partner_kind, partner_id, " +
                            "created_at, created_by, updated_at, updated_by) " +
                            "VALUES (gen_random_uuid(), :t, :n, 'RV', 'REVERSAL', '2026-03-10', :p, 'POSTED', 'GTQ', 12500, 2, :r, :o, " +
                            "'SUPPLIER', gen_random_uuid(), now(), gen_random_uuid(), now(), gen_random_uuid())",
                        "t" to w.tenant,
                        "n" to w.nextNumber("RV"),
                        "p" to w.periods.getValue(3),
                        "r" to number,
                        "o" to original,
                    )
                }
            }.contains("reverses one posted entry"),
        )
        // A reversal whose original is not voided with it.
        val alone =
            failure {
                w.asApp {
                    val reversal = w.insertEntry(origin = "REVERSAL", reversalOf = original, reference = number)
                    w.insertLine(reversal, 1, w.suppliers, 0, 12500)
                    w.insertLine(reversal, 2, w.cash, 12500, 0)
                }
            }
        assertTrue(alone.contains("a reversal exists only together with the void of its original"), alone)
        // A reversal that is not the mirror: the same side twice.
        val notMirror =
            failure {
                w.asApp {
                    val reversal = w.insertEntry(origin = "REVERSAL", reversalOf = original, reference = number)
                    w.insertLine(reversal, 1, w.suppliers, 12500, 0)
                    w.insertLine(reversal, 2, w.cash, 0, 12500)
                    w.exec(
                        "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = :r, version = version + 1, updated_by = gen_random_uuid() WHERE id = :id",
                        "r" to reversal,
                        "id" to original,
                    )
                }
            }
        assertTrue(notMirror.contains("must mirror"), notMirror)
        assertEquals(1, w.rows("SELECT 1 FROM journal_entry").size)
    }

    @Test
    fun `an entry is born posted at version one with no void in it, and a reversal cannot be voided`() {
        val w = World()
        val original = w.asApp { w.post() }
        val reversal = w.asApp { w.reverse(original) }

        val bornVoided =
            failure {
                w.asApp {
                    w.exec(
                        "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                            "line_count, void_reason, reversed_by, created_at, created_by, updated_at, updated_by) " +
                            "VALUES (gen_random_uuid(), :t, 'DI-2026-000900', 'DI', 'MANUAL', '2026-03-10', :p, 'VOIDED', 'GTQ', 100, 2, " +
                            "'x', :r, now(), :u, now(), :u)",
                        "t" to w.tenant,
                        "p" to w.periods.getValue(3),
                        "r" to reversal,
                        "u" to UUID.randomUUID(),
                    )
                }
            }
        assertTrue(bornVoided.contains("inserted POSTED at version 1"), bornVoided)
        val voidReversal =
            failure {
                w.run(
                    "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = :r, version = version + 1, updated_by = gen_random_uuid() WHERE id = :id",
                    "r" to original,
                    "id" to reversal,
                )
            }
        assertTrue(voidReversal.contains("a reversal cannot be voided"), voidReversal)
    }

    @Test
    fun `a number carries the type and the year of the date, and line numbers have no gaps`() {
        val w = World()

        val wrongNumber =
            failure {
                w.asApp {
                    w.exec(
                        "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                            "line_count, created_at, created_by, updated_at, updated_by) " +
                            "VALUES (gen_random_uuid(), :t, 'RV-2026-000001', 'DI', 'MANUAL', " +
                            "'2026-03-10', :p, 'POSTED', 'GTQ', 100, 2, now(), :u, now(), :u)",
                        "t" to w.tenant,
                        "p" to w.periods.getValue(3),
                        "u" to UUID.randomUUID(),
                    )
                }
            }
        assertTrue(wrongNumber.contains("the one its counter has just given"), wrongNumber)
        val gap =
            failure {
                w.asApp {
                    val id = w.insertEntry(total = 100)
                    w.insertLine(id, 1, w.suppliers, 100, 0)
                    w.insertLine(id, 3, w.cash, 0, 100)
                }
            }
        assertTrue(gap.contains(untrue), gap)
    }

    // ---- the period (BR-JRN-004, BR-PER-004) ---------------------------------------------------------------------

    @Test
    fun `an entry goes only into an existing, open period that contains its date`() {
        val w = World()
        LedgerFixtures.closePeriod(w.tenant, w.periods.getValue(4))

        assertTrue(failure { w.asApp { w.post(date = LocalDate.of(2026, 4, 10)) } }.contains("its period is closed"))
        val wrongMonth = failure { w.asApp { w.insertEntry(date = LocalDate.of(2026, 5, 1), period = w.periods.getValue(3)) } }
        assertTrue(wrongMonth.contains("its date is outside its period"), wrongMonth)
        assertTrue(failure { w.asApp { w.insertEntry(period = UUID.randomUUID()) } }.contains("its period does not exist"))
        assertEquals(0, w.rows("SELECT 1 FROM journal_entry").size)
    }

    @Test
    fun `an entry in flight holds its period, so a close has to wait for it`() {
        val w = World()
        val march = w.periods.getValue(3)

        assertThrows(StopHere::class.java) {
            w.asApp {
                w.insertEntry(date = LocalDate.of(2026, 3, 10))
                // Another connection asks for the row the way a close does (an UPDATE of non-key columns takes FOR NO KEY UPDATE, which
                // the foreign key's own weak lock does not block), without waiting: only the guard's FOR SHARE holds it.
                val refused =
                    runCatching {
                        TestTenants.asOwner(w.tenant) {
                            it.createStatement().executeQuery(
                                "SELECT 1 FROM accounting_period WHERE id = '$march' FOR NO KEY UPDATE NOWAIT",
                            )
                        }
                    }.exceptionOrNull()
                assertTrue(refused?.message?.contains("could not obtain lock") == true, refused?.message)
                throw StopHere()
            }
        }
    }

    // ---- a tenant sees and reaches only its own ----------------------------------------------------------------

    @Test
    fun `another tenant's account or entry cannot be referenced, and its rows are not visible`() {
        val a = World()
        val b = World()
        val entryOfA = a.asApp { a.post() }

        // A line of B cannot point at A's account, nor at A's entry, even with B's own tenant id written on it.
        assertTrue(failure { b.asApp { b.insertLine(b.insertEntry(), 1, a.cash, 100, 0) } }.contains("journal_entry_line_account_fk"))
        assertTrue(
            failure { b.asApp { b.insertLine(entryOfA, 3, b.cash, 100, 0) } }.let {
                it.contains("journal_entry_line_entry_fk") ||
                    it.contains("its entry does not exist")
            },
        )
        val visible = b.asApp { b.exec("UPDATE journal_entry SET updated_by = updated_by WHERE id = :id", "id" to entryOfA) }
        assertEquals(0, visible, "tenant B does not see A's entry")
    }

    // ---- counters, periods, idempotency keys ---------------------------------------------------------------------

    @Test
    fun `a counter moves up by exactly one and is never removed (BR-NUM-001)`() {
        val w = World()
        w.run("INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES (:t, 'DI', 2026, 1)", "t" to w.tenant)

        assertTrue(
            failure { w.run("INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES (:t, 'RV', 2026, 5)", "t" to w.tenant) }
                .contains("starts at 1"),
        )
        w.run("UPDATE number_sequence SET last_value = last_value + 1 WHERE type = 'DI'")
        assertTrue(failure { w.run("UPDATE number_sequence SET last_value = last_value + 2 WHERE type = 'DI'") }.contains("exactly one"))
        assertTrue(failure { w.run("UPDATE number_sequence SET last_value = last_value - 1 WHERE type = 'DI'") }.contains("exactly one"))
        assertTrue(failure { w.run("UPDATE number_sequence SET year = 2027 WHERE type = 'DI'") }.contains("permission denied"))
        assertTrue(failure { w.run("DELETE FROM number_sequence WHERE type = 'DI'") }.contains("permission denied"))
        assertEquals(1, w.rows("SELECT 1 FROM number_sequence WHERE last_value = 2").size)
    }

    @Test
    fun `a period closes and reopens, never changes its month, and a closed one says when and by whom`() {
        val w = World()
        val march = w.periods.getValue(3)

        w.run(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = :now, closed_by = :user, version = version + 1 WHERE id = :id",
            "now" to clock.instant().toSqlTimestamp(),
            "user" to UUID.randomUUID(),
            "id" to march,
        )
        // Since slice 13a the application role reopens only by an approved request (BR-PER-009, TC-PER-005-11); the owner may.
        assertTrue(
            failure {
                w.run(
                    "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 WHERE id = :id",
                    "id" to march,
                )
            }.contains("approved request"),
        )
        w.ownerSql(
            "UPDATE accounting_period SET status = 'OPEN', closed_at = NULL, closed_by = NULL, version = version + 1 WHERE id = '$march'",
        )

        assertTrue(failure { w.run("UPDATE accounting_period SET month = 4 WHERE id = :id", "id" to march) }.contains("permission denied"))
        assertTrue(failure { w.run("DELETE FROM accounting_period WHERE id = :id", "id" to march) }.contains("permission denied"))
        val noTrace = "UPDATE accounting_period SET status = 'CLOSED', version = version + 1 WHERE id = :id"
        val openWithTrace = "UPDATE accounting_period SET closed_at = now(), version = version + 1 WHERE id = :id"
        assertTrue(failure { w.run(openWithTrace, "id" to march) }.contains("accounting_period_closed_ck"))
        assertTrue(failure { w.run(noTrace, "id" to march) }.contains("accounting_period_closed_ck"))
        assertTrue(failure { w.ownerSql("UPDATE accounting_period SET month = 12 WHERE id = '$march'") }.contains("never change"))
        val february = w.rows("SELECT ends_on FROM accounting_period WHERE id = ?", w.periods.getValue(2)).single()
        assertEquals(LocalDate.of(2026, 2, 28), LocalDate.parse(february["ends_on"].toString()))
    }

    @Test
    fun `a year can be opened once`() {
        val w = World()

        val message = failure { w.run("INSERT INTO accounting_period (tenant_id, year, month) VALUES (:t, 2026, 5)", "t" to w.tenant) }

        assertTrue(message.contains("accounting_period_tenant_month_uq"), message)
    }

    @Test
    fun `a stored idempotency response is never edited, and a key is unique per user`() {
        val w = World()
        val user = UUID.randomUUID()
        val key = UUID.randomUUID()
        val insert =
            "INSERT INTO idempotency_key (tenant_id, user_id, key, request_hash, response_status, response_body, created_at) " +
                "VALUES (:t, :u, :k, :h, :s, '{}', :now)"

        fun store(
            k: UUID,
            status: Int,
        ) = w.run(
            insert,
            "t" to w.tenant,
            "u" to user,
            "k" to k,
            "h" to ByteArray(32),
            "s" to status,
            "now" to clock.instant().toSqlTimestamp(),
        )

        store(key, 201)

        assertTrue(failure { store(key, 201) }.contains("idempotency_key_pkey"))
        assertTrue(failure { w.run("UPDATE idempotency_key SET response_body = 'x'") }.contains("permission denied"))
        assertTrue(failure { store(UUID.randomUUID(), 500) }.contains("idempotency_key_response_status_check"))
        w.run("DELETE FROM idempotency_key WHERE key = :k", "k" to key)
        assertEquals(0, w.rows("SELECT 1 FROM idempotency_key").size)
    }

    // ---- hardening of 2026-11-18 (migration jrn_hardening) ----------------------------------------------------------

    @Test
    fun `a manual line refuses a grouping, inactive or dimension account, while a reversal may use one`() {
        val w = World()
        val group = w.accounts.getValue("1")
        val dimension = w.accounts.getValue("111010102")
        val original = w.asApp { w.post() }
        // Cash, used by the posted entry, is deactivated afterwards; another account starts requiring a cost centre.
        // Cash has a balance after the post, which account_status_guard (BR-COA-009) refuses at an inactivation: the guard is lifted
        // for this statement, as the legacy data this test stands for had no such rule.
        w.ownerSql("ALTER TABLE account DISABLE TRIGGER account_status_guard_tg")
        w.ownerSql("UPDATE account SET status = 'INACTIVE' WHERE id = '${w.cash}'")
        w.ownerSql("ALTER TABLE account ENABLE TRIGGER account_status_guard_tg")
        w.ownerSql("UPDATE account SET require_cost_center = true WHERE id = '$dimension'")

        for (account in listOf(group, w.cash)) {
            val message = failure { w.asApp { w.insertLine(w.insertEntry(total = 5), 1, account, 5, 0) } }
            assertTrue(message.contains("active posting accounts"), message)
        }
        // Since BR-JRN-013 the account is accepted with its dimension, and refused without it.
        val missing = failure { w.asApp { w.insertLine(w.insertEntry(total = 5), 1, dimension, 5, 0) } }
        assertTrue(missing.contains("carries the dimensions its account requires"), missing)
        // The void of an entry whose account was deactivated afterwards still goes through (BR-JRN-008).
        w.asApp { w.reverse(original) }
        assertEquals(1, w.rows("SELECT 1 FROM journal_entry WHERE reversal_of = ?", original).size)
    }

    @Test
    fun `a line takes its date, period and number from its entry, whatever the insert says`() {
        val w = World()
        val march = w.periods.getValue(3)

        val id =
            w.asApp {
                val id = w.insertEntry(total = 7)
                for ((lineNo, debit) in listOf(1 to 7L, 2 to 0L)) {
                    w.exec(
                        "INSERT INTO journal_entry_line " +
                            "(tenant_id, entry_id, line_no, account_id, debit, credit, entry_date, period_id, entry_number) " +
                            "VALUES (:t, :e, :n, :a, :d, :c, '2020-01-01', :p, 'XX-2020-000009')",
                        "t" to w.tenant,
                        "e" to id,
                        "n" to lineNo,
                        "a" to w.cash,
                        "d" to debit,
                        "c" to 7 - debit,
                        "p" to w.periods.getValue(4),
                    )
                }
                id
            }

        val lines = w.rows("SELECT entry_date::text AS d, period_id, entry_number FROM journal_entry_line WHERE entry_id = ?", id)
        assertEquals(listOf("2026-03-10", "2026-03-10"), lines.map { it["d"] })
        assertEquals(listOf(march, march), lines.map { it["period_id"] })
        val number = w.rows("SELECT number FROM journal_entry WHERE id = ?", id).single()["number"]
        assertEquals(listOf(number, number), lines.map { it["entry_number"] })
        val order = w.rows("SELECT posting_seq FROM journal_entry WHERE id = ?", id).single()["posting_seq"]
        assertEquals(
            listOf(order, order),
            w.rows("SELECT posting_seq FROM journal_entry_line WHERE entry_id = ?", id).map { it["posting_seq"] },
        )
    }

    @Test
    fun `the posting order comes from the database, rises with each entry, and nobody else writes it`() {
        val w = World()
        val first = w.asApp { w.post() }
        val second = w.asApp { w.post() }
        val order = { id: UUID -> w.rows("SELECT posting_seq FROM journal_entry WHERE id = ?", id).single()["posting_seq"] as Long }
        assertTrue(order(second) > order(first))
        // The reversal of the first, posted later, comes after both.
        val reversal = w.asApp { w.reverse(first) }
        assertTrue(order(reversal) > order(second), "first ${order(first)}, second ${order(second)}, reversal ${order(reversal)}")

        // The application cannot choose the value: whatever its insert says, the next one is taken.
        val chosen =
            w.asApp {
                val id = UUID.randomUUID()
                w.exec(
                    "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                        "line_count, created_at, created_by, updated_at, updated_by, posting_seq) " +
                        "VALUES (:id, :t, :n, 'DI', 'MANUAL', '2026-03-10', :p, 'POSTED', 'GTQ', 12500, 2, " +
                        "now(), gen_random_uuid(), now(), gen_random_uuid(), 1)",
                    "id" to id,
                    "n" to w.nextNumber("DI", 2026),
                    "t" to w.tenant,
                    "p" to w.periods.getValue(3),
                )
                w.insertLine(id, 1, w.suppliers, 12500, 0)
                w.insertLine(id, 2, w.cash, 0, 12500)
                id
            }
        assertTrue(order(chosen) > order(reversal))
        // Nor change it, on an entry or on a line.
        assertTrue(
            failure { w.asApp { w.exec("UPDATE journal_entry SET posting_seq = 1 WHERE id = :id", "id" to second) } }
                .contains("permission denied"),
        )
        assertTrue(
            failure { w.asApp { w.exec("UPDATE journal_entry_line SET posting_seq = 1 WHERE entry_id = :id", "id" to second) } }
                .contains("permission denied"),
        )
    }

    @Test
    fun `a number must be the one the counter has just given`() {
        val w = World()
        w.asApp { w.post() }

        val reused =
            failure {
                w.asApp {
                    w.exec(
                        "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                            "line_count, created_at, created_by, updated_at, updated_by) " +
                            "VALUES (gen_random_uuid(), :t, 'DI-2026-000009', " +
                            "'DI', 'MANUAL', '2026-03-10', :p, 'POSTED', 'GTQ', 100, 2, now(), :u, now(), :u)",
                        "t" to w.tenant,
                        "p" to w.periods.getValue(3),
                        "u" to UUID.randomUUID(),
                    )
                }
            }
        assertTrue(reused.contains("the one its counter has just given"), reused)
    }

    @Test
    fun `a period's version goes up by one, and counters, periods and stored responses are never truncated`() {
        val w = World()
        val march = w.periods.getValue(3)

        val twoUp =
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = now(), closed_by = :u, version = version + 2 WHERE id = :id"
        assertTrue(failure { w.run(twoUp, "u" to UUID.randomUUID(), "id" to march) }.contains("version goes up by one"))
        for (table in listOf("number_sequence", "accounting_period", "idempotency_key")) {
            assertTrue(failure { w.ownerSql("TRUNCATE $table CASCADE") }.contains("never truncated"), table)
        }
        assertTrue(failure { w.ownerSql("DELETE FROM accounting_period") }.contains("never deleted"))
        w.asApp { w.nextNumber("DI") }
        assertTrue(failure { w.ownerSql("DELETE FROM number_sequence") }.contains("never deleted"))
    }

    // ---- slice 12e: a manual reversal's date (ADR-0021) and the entry's partner (BR-JRN-017) ------------------------------

    @Test
    fun `TC-JRN-004-29 a manual entry's reversal may be dated later, in its own date's open period, with the original's closed`() {
        val w = World()
        val original = w.asApp { w.post() }
        val march = w.periods.getValue(3)
        w.run(
            "UPDATE accounting_period SET status = 'CLOSED', closed_at = :now, closed_by = :user, version = version + 1 WHERE id = :id",
            "now" to clock.instant().toSqlTimestamp(),
            "user" to UUID.randomUUID(),
            "id" to march,
        )
        // On the original's date the reversal would go into closed March.
        assertTrue(failure { w.asApp { w.reverse(original) } }.contains("its period is closed"))

        val reversal = w.asApp { w.reverse(original, date = LocalDate.of(2026, 4, 2)) }

        val row = w.rows("SELECT entry_date::text AS d, period_id, number FROM journal_entry WHERE id = ?", reversal).single()
        assertEquals("2026-04-02", row["d"])
        assertEquals(w.periods.getValue(4), row["period_id"])
        assertTrue(row["number"].toString().startsWith("RV-2026-"))
        assertEquals("VOIDED", w.rows("SELECT status FROM journal_entry WHERE id = ?", original).single()["status"])
        // Its lines take its own date and period.
        assertEquals(
            listOf("2026-04-02", "2026-04-02"),
            w.rows("SELECT entry_date::text AS d FROM journal_entry_line WHERE entry_id = ?", reversal).map { it["d"] },
        )
    }

    @Test
    fun `TC-JRN-001-46 a manual line on an account with a partner kind names a partner of that kind, copied from its entry`() {
        val w = World()
        val supplier = "SUPPLIER" to UUID.randomUUID()
        w.ownerSql("UPDATE account SET partner_kind = 'SUPPLIER' WHERE id = '${w.suppliers}'")

        assertTrue(failure { w.asApp { w.post() } }.contains("BR-JRN-017"), "no partner")
        assertTrue(failure { w.asApp { w.post(partner = "CUSTOMER" to UUID.randomUUID()) } }.contains("BR-JRN-017"), "another kind")
        // Both columns or neither, of a known kind, and only on a manual entry or its reversal.
        assertTrue(
            failure {
                w.asApp {
                    w.exec(
                        "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                            "line_count, partner_kind, created_at, created_by, updated_at, updated_by) " +
                            "VALUES (gen_random_uuid(), :t, :n, " +
                            "'DI', 'MANUAL', '2026-03-10', :p, 'POSTED', 'GTQ', 5, 2, 'SUPPLIER', now(), gen_random_uuid(), now(), " +
                            "gen_random_uuid())",
                        "t" to w.tenant,
                        "n" to w.nextNumber("DI"),
                        "p" to w.periods.getValue(3),
                    )
                }
            }.contains("journal_entry_partner_ck"),
        )
        assertTrue(failure { w.asApp { w.post(partner = "TERCERO" to UUID.randomUUID()) } }.contains("journal_entry_partner_ck"))
        assertTrue(
            failure {
                w.asApp {
                    w.exec(
                        "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                            "line_count, document_type, document_id, document_purpose, partner_kind, partner_id, created_at, created_by, " +
                            "updated_at, updated_by) VALUES (gen_random_uuid(), :t, :n, 'IN', 'TREASURY', '2026-03-10', :p, 'POSTED', " +
                            "'GTQ', 5, 2, 'BANK_MOVEMENT', gen_random_uuid(), 'MAIN', 'SUPPLIER', gen_random_uuid(), now(), " +
                            "gen_random_uuid(), now(), gen_random_uuid())",
                        "t" to w.tenant,
                        "n" to w.nextNumber("IN"),
                        "p" to w.periods.getValue(3),
                    )
                }
            }.contains("journal_entry_partner_ck"),
            "a module's posting carries no partner",
        )

        // A line takes the entry's partner whatever the insert says.
        val id =
            w.asApp {
                val id = w.insertEntry(partner = supplier)
                for ((lineNo, debit) in listOf(1 to 12500L, 2 to 0L)) {
                    w.exec(
                        "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit, " +
                            "partner_kind, partner_id) " +
                            "VALUES (:t, :e, :n, :a, :d, :c, 'CUSTOMER', gen_random_uuid())",
                        "t" to w.tenant,
                        "e" to id,
                        "n" to lineNo,
                        "a" to if (lineNo == 1) w.suppliers else w.cash,
                        "d" to debit,
                        "c" to 12500 - debit,
                    )
                }
                id
            }
        val lines = w.rows("SELECT partner_kind, partner_id FROM journal_entry_line WHERE entry_id = ? ORDER BY line_no", id)
        assertEquals(listOf(supplier.first, supplier.first), lines.map { it["partner_kind"] })
        assertEquals(listOf(supplier.second, supplier.second), lines.map { it["partner_id"] })

        // The account's kind changes afterwards: its reversal still copies the original's partner and passes; without it, refused.
        w.ownerSql("UPDATE account SET partner_kind = 'CUSTOMER' WHERE id = '${w.suppliers}'")
        assertTrue(failure { w.asApp { w.reverse(id) } }.contains("reverses one posted entry"))
        w.asApp { w.reverse(id, partner = supplier) }
        assertEquals("VOIDED", w.rows("SELECT status FROM journal_entry WHERE id = ?", id).single()["status"])
        // The partner is frozen like the rest of the entry.
        assertTrue(
            failure {
                w.ownerSql(
                    "UPDATE journal_entry SET partner_id = gen_random_uuid() WHERE id = '$id'",
                )
            }.contains("POSTED to VOIDED"),
        )
    }

    @Test
    fun `TC-JRN-004-32 a void names a reversal of its partner, dated on or after it, even past the insert guard`() {
        // The void's own check (journal_entry_void_only, slice 12e) holds without the reversal's insert guard: as the owner, the
        // guard disabled inside the attempt's transaction only, a reversal dated before its original, or of another partner, is
        // written, and the void naming it is still refused (db-reviewer 2026-12-07, optional note on stage 1).
        val w = World()
        val partner = "SUPPLIER" to UUID.randomUUID()
        val original =
            w.asApp {
                w.insertEntry(partner = partner).also {
                    w.insertLine(it, 1, w.suppliers, 12500, 0)
                    w.insertLine(it, 2, w.cash, 0, 12500)
                }
            }
        val number = w.rows("SELECT number FROM journal_entry WHERE id = ?", original).single()["number"]

        fun voidSql(
            date: String,
            partnerSql: String,
        ): Array<String> {
            val reversal = UUID.randomUUID()
            val user = UUID.randomUUID()
            return arrayOf(
                "ALTER TABLE journal_entry DISABLE TRIGGER journal_entry_insert_guard_tg",
                "INSERT INTO number_sequence (tenant_id, type, year, last_value) VALUES ('${w.tenant}', 'RV', 2026, 1) " +
                    "ON CONFLICT (tenant_id, type, year) DO UPDATE SET last_value = number_sequence.last_value + 1",
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, reversal_of, partner_kind, partner_id, created_at, created_by, updated_at, updated_by) " +
                    "SELECT '$reversal', tenant_id, 'RV-2026-000001', 'RV', 'REVERSAL', DATE '$date', " +
                    "(SELECT id FROM accounting_period WHERE year = 2026 AND month = 3), 'POSTED', 'GTQ', total, line_count, " +
                    "number, id, $partnerSql, now(), '$user', now(), '$user' FROM journal_entry WHERE id = '$original'",
                // Not enabled again here (the insert's deferred checks are pending): the attempt's rollback restores it.
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) SELECT tenant_id, " +
                    "'$reversal', line_no, account_id, credit, debit FROM journal_entry_line WHERE entry_id = '$original'",
                "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'x', reversed_by = '$reversal', updated_by = '$user', " +
                    "version = version + 1 WHERE id = '$original'",
            )
        }
        val partnerOk = "'${partner.first}', '${partner.second}'"
        val earlier = TestTenants.ownerAttempt(w.tenant, *voidSql("2026-03-09", partnerOk))
        assertTrue(earlier.orEmpty().contains("must be this entry's reversal"), earlier)
        val otherPartner = TestTenants.ownerAttempt(w.tenant, *voidSql("2026-03-12", "'SUPPLIER', gen_random_uuid()"))
        assertTrue(otherPartner.orEmpty().contains("must be this entry's reversal"), otherPartner)
        val noPartner = TestTenants.ownerAttempt(w.tenant, *voidSql("2026-03-12", "NULL, NULL"))
        assertTrue(noPartner.orEmpty().contains("must be this entry's reversal"), noPartner)
        // The same statements with a later date and the original's partner pass (the attempt rolls back), so the refusals above are
        // the void's own check.
        assertNull(TestTenants.ownerAttempt(w.tenant, *voidSql("2026-03-12", partnerOk)))
        assertEquals("POSTED", w.rows("SELECT status FROM journal_entry WHERE id = ?", original).single()["status"])
        assertEquals(number, w.rows("SELECT number FROM journal_entry WHERE id = ?", original).single()["number"])
        assertEquals(
            "O",
            w.rows("SELECT tgenabled::text AS e FROM pg_trigger WHERE tgname = 'journal_entry_insert_guard_tg'").single()["e"],
            "the guard is enabled again by each attempt's rollback",
        )
    }

    @Test
    fun `TC-JRN-004-33 the counterpart date is the database's, set at the reversal and the void, never by the caller`() {
        // journal_entry.counterpart_date (slice 12e stage 1b, V20261207150300) tells account_book_lines a pair dated apart.
        val w = World()
        val original = w.asApp { w.post(date = LocalDate.of(2026, 3, 10)) }
        val reversal = w.asApp { w.reverse(original, date = LocalDate.of(2026, 3, 12)) }
        val dates =
            w
                .rows("SELECT id, counterpart_date::text AS d FROM journal_entry WHERE id IN (?, ?)", original, reversal)
                .associate { it["id"] to it["d"] }
        assertEquals("2026-03-12", dates[original], "the voided entry carries its reversal's date")
        assertEquals("2026-03-10", dates[reversal], "the reversal carries its original's date")
        // An entry with no counterpart has none, and even the owner's update of it (the void-only guard disabled inside the
        // attempt, rolled back) keeps the old value.
        val plain = w.asApp { w.post(date = LocalDate.of(2026, 3, 11)) }
        assertNull(w.rows("SELECT counterpart_date FROM journal_entry WHERE id = ?", plain).single()["counterpart_date"])
        val kept =
            TestTenants.ownerAttempt(
                w.tenant,
                "ALTER TABLE journal_entry DISABLE TRIGGER journal_entry_void_only_tg",
                "UPDATE journal_entry SET counterpart_date = DATE '2026-03-01' WHERE id = '$plain'",
                "DO \$\$ BEGIN IF (SELECT counterpart_date FROM journal_entry WHERE id = '$plain') IS NOT NULL THEN " +
                    "RAISE EXCEPTION 'counterpart_date changed'; END IF; END \$\$",
            )
        assertNull(kept, kept)
        // The application cannot update it at all (its column-level UPDATE grant does not name it).
        val refused = failure { w.run("UPDATE journal_entry SET counterpart_date = DATE '2026-03-01' WHERE id = :id", "id" to plain) }
        assertTrue(refused.contains("permission denied"), refused)
    }

    private companion object {
        const val NUMBER_WIDTH = 6
    }
}
