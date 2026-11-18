package com.bbacore.ledger.jrn

import com.bbacore.ledger.LedgerFixtures
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import java.io.File
import java.util.UUID

/**
 * The plans the journal's queries get at the projected volume (db/CLAUDE.md, "Indexes"): one year of a busy tenant, 120 000
 * entries and 240 000 lines, next to 20 small tenants. The plans are asserted, so an index that stops serving its query fails
 * here, and written to `build/index-plans.txt` for the migration's evidence. Run as the application role with the tenant bound.
 */
class JournalIndexPlanTest : AbstractApiTest() {
    @Autowired private lateinit var jdbc: JdbcClient

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private fun load(tenant: UUID) {
        val accounts = LedgerFixtures.chart(tenant)
        LedgerFixtures.openYear(tenant, 2026)
        val posting = accounts.filterKeys { it.length == 9 }.values.toList()
        TestTenants.asOwner(tenant) { connection ->
            connection.autoCommit = false
            connection.createStatement().use { statement ->
                // Bulk load with the user triggers off: the triggers are tested elsewhere and would make this take minutes.
                // The DDL is transactional, so a failure leaves them as they were.
                statement.execute("ALTER TABLE journal_entry DISABLE TRIGGER USER")
                statement.execute("ALTER TABLE journal_entry_line DISABLE TRIGGER USER")
                statement.execute(
                    """
                    INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency,
                      total, line_count, created_at, created_by, updated_at, updated_by)
                    SELECT uuidv7(), '$tenant', 'DI-2026-' || lpad(n::text, 6, '0'), 'DI', 'MANUAL',
                           date '2026-01-01' + (n % 365), p.id, 'Concepto ' || n, 'POSTED', 'GTQ', 1000, 2,
                           now(), gen_random_uuid(), now(), gen_random_uuid()
                    FROM generate_series(1, $ENTRIES) AS n
                    JOIN accounting_period p ON p.tenant_id = '$tenant' AND p.year = 2026
                      AND p.month = extract(month FROM date '2026-01-01' + (n % 365))::int
                    """.trimIndent(),
                )
                val ids = posting.joinToString(",") { "'$it'" }
                statement.execute(
                    """
                    WITH acc AS (SELECT array[$ids]::uuid[] AS ids)
                    INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, debit, credit)
                    SELECT e.tenant_id, e.id, l.n, acc.ids[1 + ((row_number() OVER ()) % array_length(acc.ids, 1))::int],
                           CASE WHEN l.n = 1 THEN 1000 ELSE 0 END, CASE WHEN l.n = 1 THEN 0 ELSE 1000 END
                    FROM journal_entry e CROSS JOIN acc CROSS JOIN LATERAL generate_series(1, 2) AS l(n)
                    WHERE e.tenant_id = '$tenant'
                    """.trimIndent(),
                )
                statement.execute("ALTER TABLE journal_entry ENABLE TRIGGER USER")
                statement.execute("ALTER TABLE journal_entry_line ENABLE TRIGGER USER")
                statement.execute("ANALYZE journal_entry")
                statement.execute("ANALYZE journal_entry_line")
            }
            connection.commit()
        }
    }

    private fun plan(
        tenant: UUID,
        title: String,
        sql: String,
        report: StringBuilder,
    ): String {
        val text =
            tenantTransaction.execute(tenant) {
                jdbc
                    .sql("EXPLAIN (ANALYZE, BUFFERS) $sql")
                    .param("tenant", tenant)
                    .query(String::class.java)
                    .list()
                    .joinToString("\n")
            }
        report.append("-- $title\n-- $sql\n").append(text.lines().joinToString("\n") { "--   $it" }).append("\n\n")
        return text
    }

    @Test
    fun `the register, the lookups and the account filter use their indexes at one year of a busy tenant`() {
        val busy = TestTenants.create()
        load(busy)
        repeat(SMALL_TENANTS) { LedgerFixtures.openYear(TestTenants.create(), 2026) }
        val report = StringBuilder()
        val account = TestTenants.query(busy, "SELECT account_id FROM journal_entry_line LIMIT 1").single()["account_id"]
        val select = "SELECT e.id, e.number, e.entry_date FROM journal_entry e WHERE e.tenant_id = :tenant"
        val range = "AND e.entry_date BETWEEN '2026-01-01' AND '2026-12-31'"

        val register =
            plan(
                busy,
                "Register, default sort, first page",
                "$select $range ORDER BY e.entry_date DESC, e.number DESC, e.id DESC LIMIT 51",
                report,
            )
        val byNumber = plan(busy, "Register by number, first page", "$select $range ORDER BY e.number ASC, e.id ASC LIMIT 51", report)
        val lookup = plan(busy, "Lookup by number", "$select AND e.number = 'DI-2026-060000'", report)
        val month =
            plan(
                busy,
                "Register, one month",
                "$select AND e.entry_date BETWEEN '2026-03-01' AND '2026-03-31' ORDER BY e.entry_date DESC, e.number DESC, e.id DESC LIMIT 51",
                report,
            )
        val lines =
            plan(
                busy,
                "Lines of one entry",
                "SELECT l.line_no, l.account_id FROM journal_entry_line l WHERE l.tenant_id = :tenant AND l.entry_id = " +
                    "(SELECT id FROM journal_entry WHERE tenant_id = :tenant AND number = 'DI-2026-060000') ORDER BY l.line_no",
                report,
            )
        val byAccount =
            plan(
                busy,
                "Register filtered by account, first page",
                "$select $range AND EXISTS (SELECT 1 FROM journal_entry_line l WHERE l.tenant_id = e.tenant_id AND l.entry_id = e.id " +
                    "AND l.account_id = '$account') ORDER BY e.entry_date DESC, e.number DESC, e.id DESC LIMIT 51",
                report,
            )
        val period =
            plan(
                busy,
                "Period of a date",
                "SELECT id FROM accounting_period WHERE tenant_id = :tenant AND year = 2026 AND month = 3",
                report,
            )
        File("build").mkdirs()
        File("build/index-plans.txt").writeText(report.toString())

        assertTrue(register.contains("journal_entry_register_idx") && !register.contains("Seq Scan"), register)
        assertTrue(byNumber.contains("journal_entry_tenant_number_uq"), byNumber)
        assertTrue(lookup.contains("Index Scan") && lookup.contains("number"), lookup)
        assertTrue(month.contains("journal_entry_register_idx"), month)
        assertTrue(lines.contains("journal_entry_line_entry_uq"), lines)
        assertTrue(!byAccount.contains("Seq Scan on journal_entry "), byAccount)
        assertTrue(period.contains("Index Scan") || period.contains("Index Only Scan"), period)
    }

    private companion object {
        const val ENTRIES = 120_000
        const val SMALL_TENANTS = 20
    }
}
