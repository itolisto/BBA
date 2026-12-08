package com.bbacore.purchasing.pay

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import java.io.File
import java.util.UUID

/**
 * The plans of the waiting invoices' reads (slice 12c, db-reviewer W2 of stage 3; db/CLAUDE.md, "Indexes"): the month's waiting
 * invoices (`WaitingSupplierInvoices.inMonth`, the period close's hold, BR-PER-005), the count "Por atender" reads (`toAuthorize`)
 * and UC-PAY-001's chip "Por autorizar" (the list filtered by the waiting statuses, newest first). Volume: 40 000 invoices of one
 * company in eleven months (a busy year; an invoice is dated from 2026 on), 60 of them waiting (a company decides its waiting invoices within days), loaded as the owner with the
 * user triggers off in the loading transaction, then analysed. The bulk is `DESCARTADA` (it needs neither an entry nor a round, and
 * `supplier_invoice_waiting_idx`'s predicate leaves it out as it leaves a posted invoice out). Each statement is the service's own
 * text, run as the application role with the tenant bound, parallel workers off, its custom plan and its generic plan (the one a
 * prepared statement gets after five runs: a bound list of statuses never matches a partial index, so the list adds the literal
 * predicate). Written to `build/waiting-invoice-plans.txt`; each plan is asserted to read `supplier_invoice_waiting_idx`. A volume
 * test (`-PvolumeTests`).
 */
@Tag("volume")
class SupplierInvoiceWaitingPlanTest : AbstractApiTest() {
    @Autowired private lateinit var jdbc: JdbcClient

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private fun explain(
        tenant: UUID,
        title: String,
        sql: String,
        types: String,
        arguments: String,
        report: StringBuilder,
    ): List<String> =
        listOf("auto", "force_generic_plan").map { mode ->
            val text =
                tenantTransaction.execute(tenant) {
                    jdbc.sql("SET LOCAL max_parallel_workers_per_gather = 0").update()
                    jdbc.sql("SET LOCAL plan_cache_mode = $mode").update()
                    jdbc.sql("PREPARE waiting_plan ($types) AS $sql").update()
                    try {
                        jdbc.sql("EXECUTE waiting_plan ($arguments)").query { _, _ -> }.list()
                        jdbc
                            .sql("EXPLAIN (ANALYZE, BUFFERS) EXECUTE waiting_plan ($arguments)")
                            .query(String::class.java)
                            .list()
                            .joinToString("\n")
                    } finally {
                        jdbc.sql("DEALLOCATE waiting_plan").update()
                    }
                }
            val time = Regex("Execution Time: ([0-9.]+) ms").find(text)?.groupValues?.get(1)
            report.append("-- $title ($mode): $time ms\n-- $sql\n").append(text.lines().joinToString("\n") { "--   $it" }).append("\n\n")
            text
        }

    @Test
    fun `the waiting invoices are read through their partial index at a busy year of invoices`() {
        val c = PayCompany(clock, { tenant, permissions -> signedIn(tenant, *permissions) }, roles = false, years = emptyList())
        val t = c.tenant
        val user = UUID.randomUUID()
        TestTenants.asOwner(t) { connection ->
            connection.createStatement().use { s ->
                listOf("supplier_invoice", "approval_round").forEach { s.execute("ALTER TABLE $it DISABLE TRIGGER USER") }
                s.execute(
                    """
                    INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, step_count)
                    SELECT md5('wr' || n)::uuid, '$t', 'SUPPLIER_INVOICE', md5('wi' || n)::uuid, 1, now(), 1
                    FROM generate_series(1, $WAITING) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO supplier_invoice (id, tenant_id, number, supplier_id, dte_series, dte_number, invoice_date, due_date,
                      branch_id, vat_credit, vat_rate_bp, total, base_total, vat_total, line_count, status, created_by, updated_by,
                      dte_type, supplier_nit, supplier_name, current_round_id, differences_fingerprint, discard_reason, discarded_at,
                      discarded_by)
                    SELECT CASE WHEN n <= $WAITING THEN md5('wi' || n)::uuid ELSE md5('di' || n)::uuid END, '$t',
                           'CMP-2026-' || lpad(n::text, 6, '0'), '${c.supplier}', 'A', 'N' || n,
                           CASE WHEN n <= $WAITING THEN DATE '2026-11-01' + (n % 30) ELSE DATE '2026-01-01' + (n % 334) END,
                           DATE '2026-12-31', '${c.b1}', true, 1200, 112000, 100000, 12000, 1,
                           CASE WHEN n <= $WAITING THEN (CASE WHEN n % 3 = 0 THEN 'DIFERENCIA_RECHAZADA' ELSE 'PENDIENTE_AUTORIZACION' END)
                                ELSE 'DESCARTADA' END,
                           '$user', '$user', 'FACT', '1234567', 'Proveedor',
                           CASE WHEN n <= $WAITING THEN md5('wr' || n)::uuid END, CASE WHEN n <= $WAITING THEN md5('fp' || n) || md5('fq' || n) END,
                           CASE WHEN n > $WAITING THEN 'x' END, CASE WHEN n > $WAITING THEN now() END,
                           CASE WHEN n > $WAITING THEN '$user'::uuid END
                    FROM generate_series(1, $INVOICES) AS n
                    """.trimIndent(),
                )
                listOf("supplier_invoice", "approval_round").forEach { s.execute("ALTER TABLE $it ENABLE TRIGGER USER") }
            }
        }
        TestTenants.asOwner(t) { connection -> connection.createStatement().use { it.execute("ANALYZE supplier_invoice") } }

        val report = StringBuilder("-- supplier_invoice_waiting_idx at $INVOICES invoices, $WAITING waiting (slice 12c, W2)\n\n")
        val plans =
            explain(
                t,
                "the month's waiting invoices (inMonth)",
                "SELECT number FROM supplier_invoice WHERE tenant_id = $1 " +
                    "AND status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') AND invoice_date BETWEEN $2 AND $3 ORDER BY number",
                "uuid, date, date",
                "'$t', DATE '2026-11-01', DATE '2026-11-30'",
                report,
            ) +
                explain(
                    t,
                    "the invoices to authorise (toAuthorize)",
                    "SELECT count(*) FILTER (WHERE created_by <> $2) AS count, count(*) AS waiting FROM supplier_invoice " +
                        "WHERE tenant_id = $1 AND status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') " +
                        "AND status = 'PENDIENTE_AUTORIZACION'",
                    "uuid, uuid",
                    "'$t', '$user'",
                    report,
                ) +
                explain(
                    t,
                    "UC-PAY-001's chip Por autorizar",
                    "SELECT id, number FROM supplier_invoice WHERE tenant_id = $1 AND status IN ($2) " +
                        "AND status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') " +
                        "ORDER BY invoice_date DESC, number DESC, id DESC LIMIT $3 OFFSET $4",
                    "uuid, text, int, int",
                    "'$t', 'PENDIENTE_AUTORIZACION', 51, 0",
                    report,
                )
        File("build").mkdirs()
        File("build/waiting-invoice-plans.txt").writeText(report.toString())
        plans.forEach { assertTrue(it.contains("supplier_invoice_waiting_idx"), it) }
    }

    private companion object {
        const val INVOICES = 40_000
        const val WAITING = 60
    }
}
