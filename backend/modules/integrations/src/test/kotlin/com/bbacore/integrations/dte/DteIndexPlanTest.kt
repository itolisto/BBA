package com.bbacore.integrations.dte

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import java.io.File
import java.util.UUID

/**
 * The plans of the received DTEs' queries (UC-INT-001..003, UC-INT-006, increment 10b stage 1; db/CLAUDE.md, "Indexes") at the
 * volume of several busy years: 60 batches of 2 000 rows (120 000 rows, one in ten discarded), 20 000 supplier invoices of 50
 * suppliers (half with an authorisation, one in twenty voided) among the company's 5 050, loaded in bulk with the user triggers off,
 * then analysed, `supplier` included. Run as the application role, tenant bound, parallel workers off. Written to
 * `build/dte-plans.txt` (the migrations `int_dte_import`, `pay_dte_authorization_uq` and `int_dte_row_discard_frees` record the
 * figures of their day; migrations are never edited, so the figures since are here); the index each query needs is asserted. A
 * volume test (`-PvolumeTests`).
 *
 * Stable after other tests (10b fix round, 2026-11-28): the container is shared, so a plan must not turn on what earlier tests left.
 * `supplier` was not analysed (no statistics at all) and held the tenant's 50 suppliers only, so any index on `tenant_id` read them
 * as cheaply as `supplier_nit_uq` and the planner took `supplier_round_idx` after TC-INT-003-10's 300 suppliers; with 5 050 and
 * fresh statistics, `supplier_nit_uq` in nine runs of nine (eight beside TC-INT-003-10, one of the whole module; 0.03 to 0.06 ms).
 * The batch's rows: see their assertion; 0.30 to 0.32 ms (Index Scan) or 0.53 to 0.62 ms (bitmap and sort), 2026-11-28.
 */
@Tag("volume")
class DteIndexPlanTest : DteTestBase() {
    @Autowired private lateinit var jdbc: JdbcClient

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private fun plan(
        tenant: UUID,
        title: String,
        sql: String,
        report: StringBuilder,
        vararg parameters: Pair<String, Any?>,
    ): String {
        val text =
            tenantTransaction.execute(tenant) {
                jdbc.sql("SET LOCAL max_parallel_workers_per_gather = 0").update()
                var warm = jdbc.sql("EXPLAIN (ANALYZE) $sql").param("tenant", tenant)
                parameters.forEach { (name, value) -> warm = warm.param(name, value) }
                warm.query(String::class.java).list()
                var statement = jdbc.sql("EXPLAIN (ANALYZE, BUFFERS) $sql").param("tenant", tenant)
                parameters.forEach { (name, value) -> statement = statement.param(name, value) }
                statement.query(String::class.java).list().joinToString("\n")
            }
        val time = Regex("Execution Time: ([0-9.]+) ms").find(text)?.groupValues?.get(1)
        report.append("-- $title: $time ms\n-- $sql\n").append(text.lines().joinToString("\n") { "--   $it" }).append("\n\n")
        return text
    }

    /**
     * The generic plan of [sql], as a statement the driver prepares on the server gets after its fifth run: prepared with [types],
     * run with `plan_cache_mode = force_generic_plan` on [arguments] (SQL literals).
     */
    @Suppress("LongParameterList")
    private fun generic(
        tenant: UUID,
        title: String,
        sql: String,
        types: String,
        arguments: String,
        report: StringBuilder,
    ): String {
        val text =
            tenantTransaction.execute(tenant) {
                jdbc.sql("SET LOCAL max_parallel_workers_per_gather = 0").update()
                jdbc.sql("SET LOCAL plan_cache_mode = force_generic_plan").update()
                jdbc.sql("PREPARE dte_plan ($types) AS $sql").update()
                try {
                    jdbc
                        .sql("EXPLAIN (ANALYZE, BUFFERS) EXECUTE dte_plan ($arguments)")
                        .query(String::class.java)
                        .list()
                        .joinToString("\n")
                } finally {
                    jdbc.sql("DEALLOCATE dte_plan").update()
                }
            }
        val time = Regex("Execution Time: ([0-9.]+) ms").find(text)?.groupValues?.get(1)
        report.append("-- $title (generic plan): $time ms\n-- $sql\n").append(text.lines().joinToString("\n") { "--   $it" }).append("\n\n")
        return text
    }

    private fun ms(plan: String): Double = Regex("Execution Time: ([0-9.]+) ms").find(plan)!!.groupValues[1].toDouble()

    @Test
    fun `the received DTEs' queries use their indexes at several busy years`() {
        val c = company()
        val t = c.tenant
        val suppliers = (1..SUPPLIERS).map { c.supplier(nit = "${9_000_000 + it}") }
        val supplierArray = "ARRAY[${suppliers.joinToString(",") { "'$it'::uuid" }}]"
        val user = UUID.randomUUID()
        val tables =
            listOf(
                "supplier",
                "journal_entry",
                "supplier_invoice",
                "supplier_invoice_line",
                "approval_round",
                "purchase_order",
                "purchase_order_line",
                "dte_import_batch",
                "dte_import_row",
            )
        val expense = c.account(DteCodes.EXPENSE)
        TestTenants.asOwner(t) { connection ->
            connection.createStatement().use { s ->
                tables.forEach { s.execute("ALTER TABLE $it DISABLE TRIGGER USER") }
                // The company's other suppliers, each approved through its own round: Suppliers.byNits looks up 50 NITs among
                // 5 050, not among the tenant's only 50 (where any index on tenant_id reads them all as cheaply; see the KDoc).
                s.execute(
                    """
                    INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, status, closed_at, step_count)
                    SELECT md5('sr' || n)::uuid, '$t', 'SUPPLIER', md5('sp' || n)::uuid, 1, now(), 'APPROVED', now(), 2
                    FROM generate_series(1, $OTHER_SUPPLIERS) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO supplier (id, tenant_id, code, status, current_round_id, legal_name, nit, isr_regime, vat_regime,
                      isr_withholding_mode, isr_paid_directly, usual_purchase_type, currency, payment_method, bank_account_type,
                      credit_limit, credit_days, fiscal_verified, legal_docs_reviewed, due_diligence_done, conflict_of_interest_reviewed,
                      created_by, updated_by)
                    SELECT md5('sp' || n)::uuid, '$t', 'PRV-2025-' || lpad(n::text, 6, '0'), 'ACTIVO', md5('sr' || n)::uuid,
                           'Proveedor ' || n || ', S.A.', (8000000 + n)::text, 'UTILIDADES', 'GENERAL_12', 'NO_APLICA', false, 'GASTO',
                           'GTQ', 'CHEQUE', 'MONETARIA', 0, 30, true, true, true, true, '$user', '$user'
                    FROM generate_series(1, $OTHER_SUPPLIERS) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency, total,
                      line_count, created_at, created_by, updated_at, updated_by, posting_seq, document_type, document_id, document_purpose, document_date)
                    SELECT md5('je' || n)::uuid, '$t', 'CO-2026-' || lpad(n::text, 6, '0'), 'CO', 'PURCHASING', make_date(2026, 1, 1) + (n % 300),
                           p.id, 'Compra', 'POSTED', 'GTQ', 112000, 3, now(), '$user', now(), '$user', nextval('journal_entry_posting_seq'),
                           'SUPPLIER_INVOICE', md5('si' || n)::uuid, 'MAIN', make_date(2026, 1, 1) + (n % 300)
                    FROM generate_series(1, $INVOICES) AS n
                    JOIN accounting_period p ON p.tenant_id = '$t' AND p.year = 2026
                     AND p.month = extract(month FROM make_date(2026, 1, 1) + (n % 300))::int
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO supplier_invoice (id, tenant_id, number, supplier_id, dte_series, dte_number, dte_authorization, invoice_date,
                      due_date, stock_date, branch_id, vat_credit, vat_rate_bp, total, base_total, vat_total, line_count, status, entry_id,
                      void_reason, voided_at, voided_by, created_by, updated_by, dte_type, supplier_nit, supplier_name, posted_at, posted_by)
                    SELECT md5('si' || n)::uuid, '$t', 'CMP-2026-' || lpad(n::text, 6, '0'), ($supplierArray)[1 + n % $SUPPLIERS], 'A' || (n % 7),
                           'N' || n, CASE WHEN n % 2 = 0 THEN md5('au' || n)::uuid END, make_date(2026, 1, 1) + (n % 300),
                           make_date(2026, 1, 1) + (n % 300) + 30, make_date(2026, 1, 1) + (n % 300), '${c.b1}', true, 1200, 112000, 100000,
                           12000, 1, CASE WHEN n % 20 = 0 THEN 'ANULADA' ELSE 'CONTABILIZADA' END, md5('je' || n)::uuid,
                           CASE WHEN n % 20 = 0 THEN 'x' END, CASE WHEN n % 20 = 0 THEN now() END, CASE WHEN n % 20 = 0 THEN '$user'::uuid END,
                           '$user', '$user', 'FACT', '1234567', 'Proveedor', now(), '$user'
                    FROM generate_series(1, $INVOICES) AS n
                    """.trimIndent(),
                )
                // 400 approved orders of the 50 suppliers, two GASTO lines each; one invoice in 40 bills line 1 of one of them.
                s.execute(
                    """
                    INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, status, closed_at, step_count)
                    SELECT md5('ar' || o)::uuid, '$t', 'PURCHASE_ORDER', md5('po' || o)::uuid, 1, now(), 'APPROVED', now(), 1
                    FROM generate_series(1, $ORDERS) AS o
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO purchase_order (id, tenant_id, number, order_date, required_date, supplier_id, branch_id, status, total,
                      line_count, current_round_id, created_by, updated_by)
                    SELECT md5('po' || o)::uuid, '$t', 'OC-2026-' || lpad(o::text, 6, '0'), make_date(2026, 1, 1) + (o % 300),
                           make_date(2026, 1, 1) + (o % 300), ($supplierArray)[1 + o % $SUPPLIERS], '${c.b1}', 'APROBADA', 224000, 2,
                           md5('ar' || o)::uuid, '$user', '$user'
                    FROM generate_series(1, $ORDERS) AS o
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO purchase_order_line (tenant_id, order_id, line_no, kind, description, quantity, unit_price)
                    SELECT '$t', md5('po' || o)::uuid, l, 'GASTO', 'Servicio', 1000, 112000
                    FROM generate_series(1, $ORDERS) AS o, generate_series(1, 2) AS l
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO supplier_invoice_line (tenant_id, invoice_id, line_no, kind, purchase_order_id, order_line_no, description,
                      account_id, quantity, unit_price, base, vat)
                    SELECT '$t', md5('si' || n)::uuid, 1, 'GASTO', CASE WHEN n % 40 = 0 THEN md5('po' || (1 + (n / 40) % $ORDERS))::uuid END,
                           CASE WHEN n % 40 = 0 THEN 1 END, 'Servicio', '$expense', 500, 112000, 50000, 6000
                    FROM generate_series(1, $INVOICES) AS n
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO dte_import_batch (id, tenant_id, source, file_name, row_count, skipped_count, omitted_count, annulled_count,
                      date_from, date_to, total, created_at, created_by, updated_at, updated_by)
                    SELECT md5('b' || b)::uuid, '$t', 'CSV', 'DTE-' || b || '.csv', $ROWS, 0, 0, 0, DATE '2026-01-01', DATE '2026-10-31',
                           $ROWS::bigint * 112000, now() - (b || ' days')::interval, '$user', now(), '$user'
                    FROM generate_series(1, $BATCHES) AS b
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO dte_import_row (id, tenant_id, batch_id, position, issuer_nit, issuer_name, dte_type, series, number,
                      dte_authorization, issue_date, sat_status, currency, total, vat, status, discard_reason, discarded_at, discarded_by,
                      created_by, updated_by)
                    SELECT md5('r' || n)::uuid, '$t', md5('b' || (1 + (n - 1) / $ROWS))::uuid, 1 + (n - 1) % $ROWS,
                           (9000001 + n % $SUPPLIERS)::text, 'Emisor', 'FACT', 'A' || (n % 7), 'N' || n,
                           CASE WHEN n % 2 = 0 THEN md5('au' || n)::uuid END, make_date(2026, 1, 1) + (n % 300), 'VIGENTE', 'GTQ', 112000,
                           12000, CASE WHEN n % 10 = 0 THEN 'DESCARTADA' ELSE 'PENDIENTE' END, CASE WHEN n % 10 = 0 THEN 'x' END,
                           CASE WHEN n % 10 = 0 THEN now() END, CASE WHEN n % 10 = 0 THEN '$user'::uuid END, '$user', '$user'
                    FROM generate_series(1, $BATCHES * $ROWS) AS n
                    """.trimIndent(),
                )
                tables.forEach {
                    s.execute("ALTER TABLE $it ENABLE TRIGGER USER")
                    s.execute("ANALYZE $it")
                }
            }
        }
        val report = StringBuilder()
        // The rows the analysed tables hold for every tenant: the other tests' companies share the container (see the batch's rows).
        TestTenants.asOwner(t) { connection ->
            connection.createStatement().use { s ->
                s
                    .executeQuery(
                        "SELECT relname, reltuples::bigint FROM pg_class WHERE relname IN ('dte_import_row', 'supplier') ORDER BY relname",
                    ).use { r ->
                        while (r.next()) report.append("-- rows ${r.getString(1)}: ${r.getLong(2)} (every tenant)\n")
                    }
            }
        }
        val batch = md5(t, "b1")
        val keys = (1..ROWS).map { it * 37 }
        val nits = keys.map { (9_000_001 + it % SUPPLIERS).toString() }
        val authorizations = keys.filter { it % 2 == 0 }.map { md5(t, "au$it") }

        val list =
            plan(
                t,
                "UC-INT-001, the default page (-importedAt, then the id)",
                "SELECT id, file_name, created_at FROM dte_import_batch WHERE tenant_id = :tenant ORDER BY created_at DESC, id DESC " +
                    "LIMIT 51 OFFSET 0",
                report,
            )
        val range =
            plan(
                t,
                "UC-INT-001, importedFrom and importedTo (the created_at range) and its count",
                "SELECT count(*) FROM dte_import_batch WHERE tenant_id = :tenant AND created_at >= now() - interval '20 days' " +
                    "AND created_at < now() - interval '10 days'",
                report,
            )
        val tallies =
            plan(
                t,
                "UC-INT-001, the recorded and discarded counts of a page of 50 batches (DteStore.responses)",
                "SELECT batch_id, count(*) FILTER (WHERE status = 'DESCARTADA') AS discarded, coalesce(array_agg(invoice_id) FILTER " +
                    "(WHERE status = 'REGISTRADA'), '{}') AS invoices FROM dte_import_row WHERE tenant_id = :tenant " +
                    "AND batch_id = ANY(:batches) GROUP BY batch_id ORDER BY batch_id",
                report,
                "batches" to SqlArrayValue("uuid", *(1..50).map { md5(t, "b$it") }.toTypedArray()),
            )
        val rows =
            plan(
                t,
                "UC-INT-003, a batch's 2 000 rows in position order (DteStore.rows)",
                "SELECT id, position, issuer_nit, series, number, total, status FROM dte_import_row WHERE tenant_id = :tenant " +
                    "AND batch_id = :batch ORDER BY position",
                report,
                "batch" to batch,
            )
        val earlier =
            plan(
                t,
                "UC-INT-002, a request's 2 000 DTEs among the stored rows, by key and by authorisation",
                "SELECT r.id FROM dte_import_row r JOIN unnest(CAST(:nits AS text[]), CAST(:series AS text[]), CAST(:numbers AS text[])) " +
                    "AS k (nit, series_key, number_key) ON r.issuer_nit = k.nit AND r.series_key = k.series_key " +
                    "AND r.number_key = k.number_key WHERE r.tenant_id = :tenant AND r.status <> 'DESCARTADA' UNION SELECT r.id " +
                    "FROM dte_import_row r WHERE r.tenant_id = :tenant AND r.dte_authorization = ANY(:authorizations) " +
                    "AND r.status <> 'DESCARTADA' ORDER BY 1",
                report,
                "nits" to SqlArrayValue("text", *nits.toTypedArray()),
                "series" to SqlArrayValue("text", *keys.map { "A${it % 7}" }.toTypedArray()),
                "numbers" to SqlArrayValue("text", *keys.map { "N$it" }.toTypedArray()),
                "authorizations" to SqlArrayValue("uuid", *authorizations.toTypedArray()),
            )
        val byAuthorization =
            plan(
                t,
                "ReceivedDteChecks 2, the live invoices of 1 000 authorisations",
                "SELECT id, number, dte_authorization FROM supplier_invoice WHERE tenant_id = :tenant AND dte_authorization = " +
                    "ANY(:authorizations) AND status NOT IN ('ANULADA', 'DESCARTADA') ORDER BY dte_authorization, id",
                report,
                "authorizations" to SqlArrayValue("uuid", *keys.map { md5(t, "au$it") }.toTypedArray()),
            )
        val oneAuthorization =
            plan(
                t,
                "UC-PAY-003 step 8 (E17), the live invoice of one authorisation (SupplierInvoiceService.liveWithAuthorization)",
                "SELECT number FROM supplier_invoice WHERE tenant_id = :tenant AND dte_authorization = :authorization " +
                    "AND status NOT IN ('ANULADA', 'DESCARTADA')",
                report,
                "authorization" to md5(t, "au${keys[1]}"),
            )
        val genericOneAuthorization =
            generic(
                t,
                "UC-PAY-003 step 8 (E17), generic plan",
                "SELECT number FROM supplier_invoice WHERE tenant_id = CAST(${'$'}1 AS uuid) " +
                    "AND dte_authorization = CAST(${'$'}2 AS uuid) " +
                    "AND status NOT IN ('ANULADA', 'DESCARTADA')",
                "uuid, uuid",
                "'$t'::uuid, '${md5(t, "au${keys[1]}")}'::uuid",
                report,
            )
        val bySeries =
            plan(
                t,
                "ReceivedDteChecks 3, the live invoices of 2 000 supplier, series and number keys",
                "SELECT i.id, i.number FROM supplier_invoice i JOIN unnest(CAST(:suppliers AS uuid[]), CAST(:series AS text[]), " +
                    "CAST(:numbers AS text[])) AS c (supplier_id, series_key, number_key) ON i.supplier_id = c.supplier_id " +
                    "AND i.dte_series_key = c.series_key AND i.dte_number_key = c.number_key WHERE i.tenant_id = :tenant " +
                    "AND i.status NOT IN ('ANULADA', 'DESCARTADA') ORDER BY i.id",
                report,
                "suppliers" to SqlArrayValue("uuid", *keys.map { suppliers[it % SUPPLIERS] }.toTypedArray()),
                "series" to SqlArrayValue("text", *keys.map { "A${it % 7}" }.toTypedArray()),
                "numbers" to SqlArrayValue("text", *keys.map { "N$it" }.toTypedArray()),
            )
        val states =
            plan(
                t,
                "SupplierInvoices.states, 2 000 invoices by id",
                "SELECT id, number, status FROM supplier_invoice WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id",
                report,
                "ids" to SqlArrayValue("uuid", *keys.map { md5(t, "si$it") }.toTypedArray()),
            )
        val bySupplier =
            plan(
                t,
                "Suppliers.byNits, the suppliers of 50 NITs",
                "SELECT id, nit, status FROM supplier WHERE tenant_id = :tenant AND nit = ANY(:nits) ORDER BY nit",
                report,
                "nits" to SqlArrayValue("text", *nits.distinct().toTypedArray()),
            )
        val openOrders =
            plan(
                t,
                "ReceivedDteChecks 4, the open orders of 50 suppliers with what the live invoices billed of each line",
                "SELECT o.id, o.number, o.supplier_id, o.order_date, l.quantity, l.unit_price, coalesce((SELECT sum(il.quantity) " +
                    "FROM supplier_invoice_line il JOIN supplier_invoice i ON i.tenant_id = il.tenant_id AND i.id = il.invoice_id " +
                    "AND i.status = 'CONTABILIZADA' WHERE il.tenant_id = l.tenant_id AND il.purchase_order_id = l.order_id " +
                    "AND il.order_line_no = l.line_no), 0) AS billed FROM purchase_order o JOIN purchase_order_line l " +
                    "ON l.tenant_id = o.tenant_id AND l.order_id = o.id WHERE o.tenant_id = :tenant AND o.supplier_id = ANY(:suppliers) " +
                    "AND o.status IN ('APROBADA', 'FACTURADA_PARCIAL') ORDER BY o.order_date, o.number, o.id, l.line_no",
                report,
                "suppliers" to SqlArrayValue("uuid", *suppliers.toTypedArray()),
            )
        val genericEarlier =
            generic(
                t,
                "UC-INT-002, the stored rows of a request's keys",
                "SELECT r.id FROM dte_import_row r JOIN unnest(CAST(${'$'}2 AS text[]), CAST(${'$'}3 AS text[]), CAST(${'$'}4 AS " +
                    "text[])) " +
                    "AS k (nit, series_key, number_key) ON r.issuer_nit = k.nit AND r.series_key = k.series_key " +
                    "AND r.number_key = k.number_key WHERE r.tenant_id = CAST(${'$'}1 AS uuid) AND r.status <> 'DESCARTADA' UNION " +
                    "SELECT r.id FROM dte_import_row r WHERE r.tenant_id = CAST(${'$'}1 AS uuid) " +
                    "AND r.dte_authorization = ANY(CAST(${'$'}5 AS uuid[])) AND r.status <> 'DESCARTADA' ORDER BY 1",
                "uuid, text[], text[], text[], uuid[]",
                "'$t'::uuid, ${literal(nits)}, ${literal(keys.map { "A${it % 7}" })}, ${literal(keys.map { "N$it" })}, " +
                    "${literal(authorizations.map { it.toString() }, "uuid")}",
                report,
            )
        val genericSeries =
            generic(
                t,
                "ReceivedDteChecks 3, the live invoices of the candidates' keys",
                "SELECT i.id, i.number FROM supplier_invoice i JOIN unnest(CAST(${'$'}2 AS uuid[]), CAST(${'$'}3 AS text[]), " +
                    "CAST(${'$'}4 AS text[])) AS c (supplier_id, series_key, number_key) ON i.supplier_id = c.supplier_id " +
                    "AND i.dte_series_key = c.series_key AND i.dte_number_key = c.number_key WHERE i.tenant_id = CAST(${'$'}1 AS uuid) " +
                    "AND i.status NOT IN ('ANULADA', 'DESCARTADA') ORDER BY i.id",
                "uuid, uuid[], text[], text[]",
                "'$t'::uuid, ${literal(
                    keys.map { suppliers[it % SUPPLIERS].toString() },
                    "uuid",
                )}, ${literal(keys.map { "A${it % 7}" })}, " +
                    literal(keys.map { "N$it" }),
                report,
            )
        File("build").mkdirs()
        File("build/dte-plans.txt").writeText(report.toString())
        // Sixty batches (five years of monthly files) fit in two pages: the planner scans them, and only the time is asserted; the
        // created and date indexes serve the sorts once the table is large.
        assertTrue(ms(list) < LOOKUP_MS, list)
        assertTrue(ms(range) < LOOKUP_MS, range)
        // Fifty batches of 2 000 rows are most of the table: read whole, inside the budget (a page of real batches holds far fewer).
        assertTrue(ms(tallies) < BUDGET_MS, tallies)
        // A batch's rows come through dte_import_row_batch_key, which reads the batch alone either way: an Index Scan in position
        // order (0.31 ms), or a Bitmap Index Scan of the same index and a quicksort of the batch's own 2 000 rows (0.53 to 0.62 ms;
        // 2026-11-28). The planner picks between them on tenant_id's physical correlation (the index's first column), which other
        // tenants' rows lower: here the 2 020 rows TC-INT-003-10 leaves before these, the choice following how the two tenants'
        // ids sort (bitmap and sort in four of seven runs after it); in production, companies interleaved. int_dte_import's
        // "no sort" was measured with one tenant in the table. So the index and the time are asserted, not the absence of a sort.
        assertTrue(rows.contains("dte_import_row_batch_key") && !rows.contains("Seq Scan") && ms(rows) < BUDGET_MS, rows)
        // 2 000 keys against 120 000 rows: the planner hashes the rows rather than probe dte_import_row_dte_uq 2 000 times (the
        // unique index still holds BR-INT-007); the authorisations go through their index. The generic plan probes the indexes, both
        // partial on status <> 'DESCARTADA' since the 10b fix round (the lookup carries the predicate literally).
        assertTrue(earlier.contains("dte_import_row_authorization_uq") && ms(earlier) < BUDGET_MS, earlier)
        assertTrue(
            genericEarlier.contains("dte_import_row_dte_uq") && genericEarlier.contains("dte_import_row_authorization_uq"),
            genericEarlier,
        )
        assertTrue(byAuthorization.contains("supplier_invoice_dte_authorization_uq") && ms(byAuthorization) < LOOKUP_MS, byAuthorization)
        assertTrue(oneAuthorization.contains("supplier_invoice_dte_authorization_uq") && ms(oneAuthorization) < LOOKUP_MS, oneAuthorization)
        assertTrue(genericOneAuthorization.contains("supplier_invoice_dte_authorization_uq"), genericOneAuthorization)
        // 2 000 keys against 20 000 invoices: a hash join over the live invoices; the generic plan probes supplier_invoice_dte_uq.
        assertTrue(ms(bySeries) < BUDGET_MS, bySeries)
        assertTrue(genericSeries.contains("supplier_invoice_dte_uq"), genericSeries)
        assertTrue(states.contains("supplier_invoice_pkey") || states.contains("supplier_invoice_tenant_id_uq"), states)
        assertTrue(bySupplier.contains("supplier_nit_uq") && ms(bySupplier) < LOOKUP_MS, bySupplier)
        assertTrue(openOrders.contains("supplier_invoice_line_order_idx") && ms(openOrders) < BUDGET_MS, openOrders)
    }

    /** An array literal of plain letters, digits and dashes (no quoting needed). */
    private fun literal(
        values: List<String>,
        type: String = "text",
    ): String = "ARRAY[" + values.joinToString(",") { "'$it'" } + "]::$type[]"

    private fun md5(
        tenant: UUID,
        seed: String,
    ): UUID =
        tenantTransaction.execute(tenant) {
            jdbc
                .sql("SELECT md5(:seed)::uuid")
                .param("seed", seed)
                .query(UUID::class.java)
                .single()
        }

    private companion object {
        const val SUPPLIERS = 50
        const val OTHER_SUPPLIERS = 5_000
        const val INVOICES = 20_000
        const val BATCHES = 60
        const val ROWS = 2_000
        const val ORDERS = 400
        const val LOOKUP_MS = 5.0

        /** The latency budget of a read (db/CLAUDE.md, "Counters"). */
        const val BUDGET_MS = 60.0
    }
}
