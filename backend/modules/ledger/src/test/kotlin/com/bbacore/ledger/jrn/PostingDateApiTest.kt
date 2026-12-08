package com.bbacore.ledger.jrn

import com.bbacore.ledger.LedgerFixtures
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostedEntry
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Slice 13b, stage 1: the date a document's entry and its reversal take (BR-JRN-018, BR-JRN-019; ADR-0023, ADR-0016 amendment 5),
 * through `ledger.api.Postings` as every module calls it, and the database's guards on the same rule (`V20261209100000__jrn_posting_date`).
 *
 * The ledger has no document of its own, and every document type's deferred agreement check refuses at commit an entry whose
 * document does not exist. So each case runs in one transaction that asserts what it wrote and then rolls back ([StopHere]): the
 * ledger's choice and its insert and void guards act before the commit. Each module proves the commit with its own documents
 * (stage 2's tests across a closed month).
 *
 * The clock is 15 April 2026, 12:00 in Guatemala; March is closed unless a case says otherwise.
 */
class PostingDateApiTest : AbstractApiTest() {
    @Autowired private lateinit var postings: Postings

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var jdbc: JdbcClient

    private class StopHere : RuntimeException()

    private lateinit var tenant: UUID
    private lateinit var accounts: Map<String, UUID>
    private lateinit var periods: Map<Int, UUID>
    private val actor: UUID = UUID.randomUUID()

    @BeforeEach
    fun world() {
        clock.setTo(Instant.parse("2026-04-15T18:00:00Z"))
        tenant = TestTenants.create()
        accounts = LedgerFixtures.chart(tenant)
        periods = LedgerFixtures.openYear(tenant, 2026)
        LedgerFixtures.closePeriod(tenant, periods.getValue(3))
    }

    private val march10 = LocalDate.of(2026, 3, 10)
    private val today = LocalDate.of(2026, 4, 15)

    /** Runs [block] as the application in the tenant and rolls it back; answers what it answered. */
    private fun <T> rolledBack(block: () -> T): T {
        var answer: T? = null
        assertThrows(StopHere::class.java) {
            tenantTransaction.execute(tenant) {
                answer = block()
                throw StopHere()
            }
        }
        @Suppress("UNCHECKED_CAST")
        return answer as T
    }

    private fun post(
        date: LocalDate,
        document: DocumentRef = DocumentRef(DocumentType.BANK_MOVEMENT, UUID.randomUUID()),
    ): PostedEntry =
        postings.post(
            PostingCommand(
                document = document,
                purpose = PostingPurpose.MAIN,
                type = "IN",
                date = date,
                concept = "Depósito",
                reference = "REF-1",
                lines =
                    listOf(
                        PostingLine(accountId = accounts.getValue("111010101"), debit = 12_500, credit = 0),
                        PostingLine(accountId = accounts.getValue("211010101"), debit = 0, credit = 12_500),
                    ),
                actor = actor,
            ),
        )

    private fun row(id: UUID): Map<String, Any?> =
        jdbc
            .sql(
                "SELECT entry_date::text AS entry_date, document_date::text AS document_date, period_id, number, status " +
                    "FROM journal_entry WHERE tenant_id = :t AND id = :id",
            ).param("t", tenant)
            .param("id", id)
            .query()
            .singleRow()

    private fun refused(block: () -> Unit): ApiException {
        var thrown: ApiException? = null
        assertThrows(StopHere::class.java) {
            tenantTransaction.execute(tenant) {
                thrown = assertThrows(ApiException::class.java) { block() }
                throw StopHere()
            }
        }
        return checkNotNull(thrown)
    }

    @Test
    fun `TC-JRN-001-51 a document of a closed month posts today in the current month and keeps its own date`() {
        val (entry, stored, audit) =
            rolledBack {
                val entry = post(march10)
                val audit =
                    jdbc
                        .sql(
                            "SELECT after::text FROM audit_event WHERE tenant_id = :t AND entity_id = :id AND action = 'journal_entry.post'",
                        ).param("t", tenant)
                        .param("id", entry.id)
                        .query(String::class.java)
                        .single()
                Triple(entry, row(entry.id), audit)
            }
        assertEquals(today, entry.date, "the ledger picks today")
        assertEquals("2026-04-15", stored["entry_date"])
        assertEquals("2026-03-10", stored["document_date"])
        assertEquals(periods.getValue(4), stored["period_id"])
        assertTrue(entry.number.startsWith("IN-2026-"), entry.number)
        assertTrue(audit.contains("\"date\": \"2026-04-15\"") && audit.contains("\"documentDate\": \"2026-03-10\""), audit)

        // A document of an open month posts on its own date, as before 13b.
        val onTime = rolledBack { post(LocalDate.of(2026, 4, 2)).let { it to row(it.id) } }
        assertEquals(LocalDate.of(2026, 4, 2), onTime.first.date)
        assertEquals("2026-04-02", onTime.second["document_date"])

        val postingDate = rolledBack { postings.postingDate(march10) }
        assertEquals(today, postingDate, "postingDate answers the same rule without writing")

        // Across a year: a document of closed December posts in January, numbered in the entry's year (BR-NUM-001).
        clock.setTo(Instant.parse("2027-01-05T18:00:00Z"))
        LedgerFixtures.openYear(tenant, 2027)
        LedgerFixtures.closePeriod(tenant, periods.getValue(12))
        val january = rolledBack { post(LocalDate.of(2026, 12, 20)) }
        assertEquals(LocalDate.of(2027, 1, 5), january.date)
        assertTrue(january.number.startsWith("IN-2027-"), january.number)
    }

    @Test
    fun `TC-JRN-001-52 a late document still refuses a future, missing or closed current month`() {
        // The document's own month the current one, closed by hand before it ends: nothing later to post in.
        LedgerFixtures.closePeriod(tenant, periods.getValue(4))
        val closed = refused { post(LocalDate.of(2026, 4, 3)) }
        assertEquals("JRN_PERIOD_CLOSED", closed.errorCode.code)
        assertEquals(4, closed.params["month"])
        // A document of closed March while April is closed too: refused for April.
        val current = refused { post(march10) }
        assertEquals("JRN_PERIOD_CLOSED", current.errorCode.code)
        assertEquals(4, current.params["month"])
        LedgerFixtures.reopenPeriod(tenant, periods.getValue(4))
        // A future month (Decision 2), and a year never opened.
        LedgerFixtures.setStatus(tenant, periods.getValue(6), "FUTURE")
        assertEquals("JRN_PERIOD_FUTURE", refused { post(LocalDate.of(2026, 6, 1)) }.errorCode.code)
        assertEquals("JRN_PERIOD_MISSING", refused { post(LocalDate.of(2025, 12, 31)) }.errorCode.code)
        // The current month missing: a document of closed March has nowhere to post.
        clock.setTo(Instant.parse("2027-01-05T18:00:00Z"))
        val missing = refused { post(march10) }
        assertEquals("JRN_PERIOD_MISSING", missing.errorCode.code)
        assertEquals(2027, missing.params["year"])
    }

    // ---- the database's guards, whatever the application does ---------------------------------------------------------------

    private fun nextNumber(
        type: String,
        year: Int,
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
        return "$type-$year-" + value.toString().padStart(6, '0')
    }

    /** A two-line entry inserted directly as the application role: a bank movement's unless [document] is false. */
    private fun insertEntry(
        date: LocalDate,
        documentDate: LocalDate?,
        document: Boolean = true,
        reversalOf: UUID? = null,
        documentType: String = "BANK_MOVEMENT",
    ): UUID {
        val id = UUID.randomUUID()
        val (docOrigin, docType) =
            when (documentType) {
                "DEPRECIATION_RUN" -> "ASSETS" to "DEP"
                "STOCK_OPENING" -> "INVENTORY" to "AP"
                else -> "TREASURY" to "IN"
            }
        val origin =
            if (reversalOf != null) {
                "REVERSAL"
            } else if (document) {
                docOrigin
            } else {
                "MANUAL"
            }
        val type =
            if (reversalOf != null) {
                "RV"
            } else if (document) {
                docType
            } else {
                "DI"
            }
        val reference = reversalOf?.let { row(it)["number"] } ?: "REF-1"
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, status, currency, total, " +
                    "line_count, reference, reversal_of, document_type, document_id, document_purpose, document_date, created_at, " +
                    "created_by, updated_at, updated_by) VALUES (:id, :t, :number, :type, :origin, :date, " +
                    "(SELECT id FROM accounting_period WHERE tenant_id = :t AND starts_on <= :date AND ends_on >= :date), 'POSTED', " +
                    "'GTQ', 12500, 2, :reference, :reversalOf, :documentType, :documentId, :purpose, :documentDate, :now, :user, " +
                    ":now, :user)",
            ).param("id", id)
            .param("t", tenant)
            .param("number", nextNumber(type, date.year))
            .param("type", type)
            .param("origin", origin)
            .param("date", date)
            .param("reference", reference)
            .param("reversalOf", reversalOf)
            .param("documentType", if (document && reversalOf == null) documentType else null)
            .param("documentId", if (document && reversalOf == null) UUID.randomUUID() else null)
            .param("purpose", if (document && reversalOf == null) "MAIN" else null)
            .param("documentDate", documentDate)
            .param("now", now)
            .param("user", actor)
            .update()
        // A reversal's lines mirror its original's: the same accounts in the same order, each side swapped.
        val (debit, credit) = if (reversalOf != null) 0 to 12_500 else 12_500 to 0
        jdbc
            .sql(
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit) VALUES " +
                    "(:t, :id, 1, :first, :debit, :credit), (:t, :id, 2, :second, :credit, :debit)",
            ).param("t", tenant)
            .param("id", id)
            .param("first", accounts.getValue("111010101"))
            .param("second", accounts.getValue("211010101"))
            .param("debit", debit)
            .param("credit", credit)
            .update()
        return id
    }

    /** The message of the root cause of [block]'s failure, run in its own transaction as the application role. */
    private fun failure(block: () -> Unit): String {
        val thrown = assertThrows(Exception::class.java) { tenantTransaction.execute(tenant) { block() } }
        assertTrue(thrown !is StopHere, "it was expected to fail")
        return generateSequence<Throwable>(thrown) { it.cause }.last().message ?: ""
    }

    @Test
    fun `TC-JRN-001-53 the database dates a document's entry its document's date, later only when that month is closed`() {
        // Later than its document while the document's month (April) is open: refused.
        assertTrue(
            failure { insertEntry(today, LocalDate.of(2026, 4, 2)) }.contains("BR-JRN-018"),
            "a later date needs the document's month closed",
        )
        // Later than a document of closed March: the insert passes (rolled back before its document's check at commit).
        val late = rolledBack { insertEntry(today, march10).let(::row) }
        assertEquals("2026-03-10", late["document_date"])
        // An insert that names no document date is on time: it takes the entry's.
        assertEquals("2026-04-02", rolledBack { insertEntry(LocalDate.of(2026, 4, 2), null).let(::row) }["document_date"])
        // A document date after the entry's: the guard; a document date on a manual entry: the column's check.
        assertTrue(failure { insertEntry(LocalDate.of(2026, 4, 2), today) }.contains("BR-JRN-018"))
        // A depreciation run and an opening load stay in their own month (ADR-0023 amendment 1): no later date even for a closed one.
        listOf("DEPRECIATION_RUN", "STOCK_OPENING").forEach { type ->
            assertTrue(failure { insertEntry(today, march10, documentType = type) }.contains("ADR-0023 amendment 1"), type)
        }
        assertTrue(
            failure {
                insertEntry(LocalDate.of(2026, 4, 2), LocalDate.of(2026, 4, 2), document = false)
            }.contains("journal_entry_document_date_ck"),
        )
    }

    @Test
    fun `TC-JRN-004-37 the database dates a document's reversal on its entry's date, later only when the entry's month is closed`() {
        LedgerFixtures.reopenPeriod(tenant, periods.getValue(3))
        // March open: a reversal of a March entry dated in April is refused at its insert.
        assertTrue(
            failure {
                val original = insertEntry(march10, march10)
                insertEntry(today, null, reversalOf = original)
            }.contains("BR-JRN-019"),
        )
        // March closed in the same transaction: the reversal in April and the void that names it pass.
        val voided =
            rolledBack {
                val original = insertEntry(march10, march10)
                closeInTransaction(3)
                val reversal = insertEntry(today, null, reversalOf = original)
                jdbc
                    .sql(
                        "UPDATE journal_entry SET status = 'VOIDED', void_reason = 'error', reversed_by = :r, version = version + 1, " +
                            "updated_by = :user WHERE tenant_id = :t AND id = :id",
                    ).param("r", reversal)
                    .param("user", UUID.randomUUID())
                    .param("t", tenant)
                    .param("id", original)
                    .update()
                row(original)["status"] to row(reversal)["entry_date"]
            }
        assertEquals("VOIDED" to "2026-04-15", voided)
    }

    /** Closes [month] of 2026 in the caller's transaction, as the application role (the transaction's own shared locks let it). */
    private fun closeInTransaction(month: Int) {
        jdbc
            .sql(
                "UPDATE accounting_period SET status = 'CLOSED', closed_at = :now, closed_by = :user, version = version + 1 " +
                    "WHERE tenant_id = :t AND id = :id",
            ).param("now", clock.instant().toSqlTimestamp())
            .param("user", actor)
            .param("t", tenant)
            .param("id", periods.getValue(month))
            .update()
    }

    private fun voidOf(document: UUID): Pair<LocalDate, Map<String, Any?>> {
        val voided = postings.voidFor(DocumentRef(DocumentType.BANK_MOVEMENT, document), "error", actor).single()
        return voided.reversalDate to row(voided.reversalId)
    }

    @Test
    fun `TC-JRN-004-35 a document's void is dated today when its entry's month is closed, else on the entry's date`() {
        LedgerFixtures.reopenPeriod(tenant, periods.getValue(3))
        val (open, closed) =
            rolledBack {
                assertTrue(
                    postings.voidFor(DocumentRef(DocumentType.BANK_MOVEMENT, UUID.randomUUID()), "nothing", actor).isEmpty(),
                    "a document with no live entry voids nothing",
                )
                // Posted on 10 March while March is open, voided while it is still open: on its own date.
                val first = UUID.randomUUID()
                post(march10, DocumentRef(DocumentType.BANK_MOVEMENT, first))
                val sameMonth = voidOf(first)
                // Another, then March closes; checkVoid and the void take April.
                val second = UUID.randomUUID()
                post(march10, DocumentRef(DocumentType.BANK_MOVEMENT, second))
                closeInTransaction(3)
                postings.checkVoid(DocumentRef(DocumentType.BANK_MOVEMENT, second))
                sameMonth to voidOf(second)
            }
        assertEquals(march10, open.first, "the reversal on the entry's date while its month is open")
        assertEquals("2026-03-10", open.second["entry_date"])
        assertEquals(periods.getValue(3), open.second["period_id"])
        assertEquals(today, closed.first, "today once the entry's month is closed")
        assertEquals("2026-04-15", closed.second["entry_date"])
        assertEquals(periods.getValue(4), closed.second["period_id"])
    }

    @Test
    fun `TC-JRN-004-36 a void across a closed month needs the current month open, and checkVoid says so first`() {
        LedgerFixtures.reopenPeriod(tenant, periods.getValue(3))
        val (checked, voided) =
            rolledBack {
                val document = UUID.randomUUID()
                post(march10, DocumentRef(DocumentType.BANK_MOVEMENT, document))
                closeInTransaction(3)
                closeInTransaction(4)
                val ref = DocumentRef(DocumentType.BANK_MOVEMENT, document)
                val checked = assertThrows(ApiException::class.java) { postings.checkVoid(ref) }
                val voided = assertThrows(ApiException::class.java) { postings.voidFor(ref, "error", actor) }
                checked to voided
            }
        listOf(checked, voided).forEach {
            assertEquals("JRN_PERIOD_CLOSED", it.errorCode.code)
            assertEquals(4, it.params["month"], "refused for the current month, where the reversal would go")
        }
    }
}
