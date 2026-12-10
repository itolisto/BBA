package com.bbacore.reporting.rep

import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestTenants
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import java.io.File
import java.time.LocalDate
import java.util.UUID

/**
 * The plans and times of the purchase reports of slice 17-rest (UC-INV-037..039) at the volume UC-INV-037's "Plan" names, on
 * [RepVolume]'s busy tenant (15 000 supplier invoices, each given here one inventory line of a good, cycled): [GOODS] goods with a
 * coverage or a minimum, [PAIRS] stock pairs over 4 branches (every good at the first, the heaviest; [OTHER_PAIRS] spread over the
 * other three), [MOVEMENTS] stock movements, 60 % of them sales, over the 12 months to yesterday, and [ORDER_LINES] open order lines
 * at the first branch. As the application role with the tenant bound and parallel workers off, warm; written to
 * `build/purchase-report-plans.txt`. A volume test: it runs with `-PvolumeTests` (`scripts/verify.sh --full`).
 */
@Tag("volume")
class PurchaseReportPlanTest : AbstractApiTest() {
    @Autowired private lateinit var jdbc: JdbcClient

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var replenishments: ReplenishmentService

    private fun plan(
        tenant: UUID,
        title: String,
        sql: String,
        report: StringBuilder,
        parameters: Map<String, Any?>,
    ): String {
        fun explain(options: String): String =
            tenantTransaction.execute(tenant) {
                jdbc.sql("SET LOCAL max_parallel_workers_per_gather = 0").update()
                jdbc
                    .sql("EXPLAIN ($options) $sql")
                    .param("tenant", tenant)
                    .params(parameters)
                    .query(String::class.java)
                    .list()
                    .joinToString("\n")
            }
        explain("ANALYZE")
        // The statement's own time, without the cost of timing each node of a thousand-loop plan.
        val untimed = ms(explain("ANALYZE, TIMING OFF"))
        val text = explain("ANALYZE, BUFFERS")
        report
            .append("-- $title: ${ms(text)} ms ($untimed ms with node timing off)\n-- $sql\n")
            .append(text.lines().joinToString("\n") { "--   $it" })
            .append("\n\n")
        return text
    }

    private fun ms(plan: String): Double = Regex("Execution Time: ([0-9.]+) ms").find(plan)!!.groupValues[1].toDouble()

    /** [block]'s time in ms, warm: run once, then [RUNS] times, each in its own transaction bound to [tenant]; min, median, max. */
    private fun timed(
        tenant: UUID,
        block: () -> Any?,
    ): List<Double> {
        fun once(): Double =
            tenantTransaction.execute(tenant) {
                jdbc.sql("SET LOCAL max_parallel_workers_per_gather = 0").update()
                val start = System.nanoTime()
                block()
                (System.nanoTime() - start) / 1_000_000.0
            }
        once()
        val runs = (1..RUNS).map { once() }.sorted()
        return listOf(runs.first(), runs[RUNS / 2], runs.last())
    }

    @Test
    fun `the purchase reports at the volume of UC-INV-037's plan`() {
        val today = LocalDate.parse("2026-11-17")
        val busy = TestTenants.create()
        RepVolume.load(busy, listOf(2024, 2025, 2026), PER_YEAR, INVOICES)
        val branch = load(busy)
        val report =
            StringBuilder(
                "-- $INVOICES invoices; $GOODS goods, $PAIRS pairs, $MOVEMENTS movements (60 % sales), $ORDER_LINES open order lines\n\n",
            )
        val sales = mapOf("branch" to branch, "first" to today.minusDays(90), "last" to today.minusDays(1))
        val replenishment = plan(busy, "UC-INV-037, the heaviest branch's items with their 90 days' sales", ITEMS_SQL, report, sales)
        val session = CurrentSession(busy, UUID.randomUUID(), UUID.randomUUID(), setOf("stock.read", "purchase_order.read"))
        val request = timed(busy) { replenishments.replenishment(branch, today, session) }
        report.append("-- UC-INV-037, the request as a whole (with the open orders' pending): min, median, max $request ms\n\n")

        // The alternative UC-INV-037's plan names, recorded only: a partial index of the sales, read index-only. Created and dropped
        // here, on the test database.
        val probe = "stock_movement_sales_probe_idx"
        owner(
            "CREATE INDEX $probe ON stock_movement (tenant_id, product_id, branch_id, movement_date) " +
                "INCLUDE (kind, quantity_out, quantity_in) WHERE kind IN ('VENTA', 'ANULACION_VENTA')",
            "VACUUM ANALYZE stock_movement",
        )
        try {
            plan(busy, "UC-INV-037, the same with a partial index of the sales", ITEMS_SQL, report, sales)
            val indexed = timed(busy) { replenishments.replenishment(branch, today, session) }
            report.append("-- UC-INV-037, the request as a whole with that index: min, median, max $indexed ms\n\n")
        } finally {
            owner("DROP INDEX $probe")
        }

        val range = mapOf<String, Any?>("from" to today.minusDays(89), "to" to today, "limit" to 51, "offset" to 0)
        val history =
            plan(busy, "UC-INV-038, the first page of 90 days", PurchaseHistoryService.historySql(emptyList(), true), report, range)
        val historyQ =
            plan(
                busy,
                "UC-INV-038, the first page of 90 days, q",
                PurchaseHistoryService.historySql(listOf(PurchaseHistoryService.Q_CONDITION), true),
                report,
                range + ("q" to "%articulo 7%"),
            )
        val year = mapOf<String, Any?>("from" to LocalDate.parse("2026-01-01"), "to" to today)
        val bySupplier =
            plan(
                busy,
                "UC-INV-039, the first page of the year",
                PurchasesBySupplierService.rowsSql(paged = true),
                report,
                year + mapOf("limit" to 51, "offset" to 0),
            )
        val summary = plan(busy, "UC-INV-039, the year's summary", PurchasesBySupplierService.SUMMARY_SQL, report, year)
        File("build").mkdirs()
        File("build/purchase-report-plans.txt").writeText(report.toString())

        // The plans' shapes are asserted; the replenishment's time is recorded (UseCase-INV.md, UC-INV-037, "Plan"), the others held to
        // the list budget with a wide margin.
        assertTrue(replenishment.contains("stock_movement_book_idx"), replenishment)
        assertTrue(history.contains("supplier_invoice_date_idx") && !history.contains("Seq Scan on supplier_invoice "), history)
        listOf(history, historyQ, bySupplier, summary).forEach { assertTrue(ms(it) < BUDGET_MS, it) }
    }

    private fun owner(vararg sql: String) =
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.createStatement().use { s -> sql.forEach { s.execute(it) } }
        }

    /**
     * The stock, the goods and the open orders of the plan, in bulk as the owner with the loaded tables' user triggers off (tested
     * elsewhere); the heaviest branch's id. Good g (1 to [GOODS]): coverage 30 days when odd, else a minimum of 5 units; at the
     * first branch, and the first [OTHER_PAIRS] at one other branch each in turn. Movement k (1 to [PER_PAIR]) of a pair: on day
     * k × 364 / [PER_PAIR] after 2025-11-17, a sale of one unit when k % 5 < 3, else an entry of two.
     */
    private fun load(tenant: UUID): UUID {
        val branches = TestTenants.query(tenant, "SELECT id FROM branch ORDER BY code LIMIT 4").map { it["id"] as UUID }
        val supplier = TestTenants.query(tenant, "SELECT id FROM supplier ORDER BY code LIMIT 1").single()["id"] as UUID
        val user = UUID.randomUUID()
        val array = "ARRAY[${branches.joinToString(",") { "'$it'::uuid" }}]"
        val tables = listOf("product", "stock_movement", "stock_balance", "approval_round", "purchase_order", "purchase_order_line")
        TestTenants.asOwner(tenant) { connection ->
            connection.createStatement().use { s ->
                tables.forEach { s.execute("ALTER TABLE $it DISABLE TRIGGER USER") }
                s.execute(
                    """
                    INSERT INTO product (id, tenant_id, code, name, kind, minimum, coverage_days, purchasable, created_by, updated_by)
                    SELECT md5('$tenant' || 'g' || g)::uuid, '$tenant', 'G-' || lpad(g::text, 5, '0'), 'Artículo ' || g, 'PRODUCTO',
                           CASE WHEN g % 2 = 0 THEN 5000 ELSE 0 END, CASE WHEN g % 2 = 1 THEN 30 END, true, '$user', '$user'
                    FROM generate_series(1, $GOODS) AS g
                    """.trimIndent(),
                )
                val pairs =
                    "SELECT md5('$tenant' || 'g' || g)::uuid AS product_id, ($array)[1] AS branch_id " +
                        "FROM generate_series(1, $GOODS) AS g " +
                        "UNION ALL SELECT md5('$tenant' || 'g' || g)::uuid, ($array)[2 + g % 3] FROM generate_series(1, $OTHER_PAIRS) AS g"
                s.execute(
                    """
                    INSERT INTO stock_movement (tenant_id, product_id, branch_id, sequence, movement_date, kind, quantity_in, quantity_out,
                      value_in, value_out, balance_quantity, balance_value, document_type, document_id, document_number, created_by)
                    SELECT '$tenant', p.product_id, p.branch_id, k, DATE '2025-11-17' + (k * 364 / $PER_PAIR),
                           CASE WHEN k % 5 < 3 THEN 'VENTA' ELSE 'APERTURA' END,
                           CASE WHEN k % 5 < 3 THEN 0 ELSE 2000 END, CASE WHEN k % 5 < 3 THEN 1000 ELSE 0 END,
                           CASE WHEN k % 5 < 3 THEN 0 ELSE 2000 END, CASE WHEN k % 5 < 3 THEN 1000 ELSE 0 END, 1000, 1000,
                           CASE WHEN k % 5 < 3 THEN 'SALE' END, CASE WHEN k % 5 < 3 THEN gen_random_uuid() END,
                           CASE WHEN k % 5 < 3 THEN 'V-' || k END, '$user'
                    FROM ($pairs) p CROSS JOIN generate_series(1, $PER_PAIR) AS k
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO stock_balance (tenant_id, product_id, branch_id, quantity, value, last_sequence, last_date)
                    SELECT '$tenant', p.product_id, p.branch_id, 3000, 3000, $PER_PAIR, DATE '2026-11-16' FROM ($pairs) p
                    """.trimIndent(),
                )
                // ORDER_LINES / 10 approved orders of 10 lines each at the first branch, on one approved round.
                s.execute(
                    "INSERT INTO approval_round (id, tenant_id, subject_type, subject_id, number, opened_at, status, closed_at, " +
                        "step_count) " +
                        "VALUES (md5('$tenant' || 'or')::uuid, '$tenant', 'PURCHASE_ORDER', md5('$tenant' || 'o1')::uuid, 1, now(), " +
                        "'APPROVED', now(), 2)",
                )
                s.execute(
                    """
                    INSERT INTO purchase_order (id, tenant_id, number, order_date, required_date, supplier_id, branch_id, status, total,
                      line_count, current_round_id, created_by)
                    SELECT md5('$tenant' || 'o' || o)::uuid, '$tenant', 'OC-2026-' || lpad(o::text, 6, '0'), DATE '2026-11-02',
                           DATE '2026-11-30', '$supplier', ($array)[1], 'APROBADA', 100000, 10, md5('$tenant' || 'or')::uuid, '$user'
                    FROM generate_series(1, ${ORDER_LINES / 10}) AS o
                    """.trimIndent(),
                )
                s.execute(
                    """
                    INSERT INTO purchase_order_line (tenant_id, order_id, line_no, kind, product_id, quantity, unit_price)
                    SELECT '$tenant', md5('$tenant' || 'o' || o)::uuid, l, 'INVENTARIO',
                           md5('$tenant' || 'g' || (1 + ((o - 1) * 10 + l) * 7 % $GOODS))::uuid, 10000, 1000
                    FROM generate_series(1, ${ORDER_LINES / 10}) AS o CROSS JOIN generate_series(1, 10) AS l
                    """.trimIndent(),
                )
                tables.forEach { s.execute("ALTER TABLE $it ENABLE TRIGGER USER") }
                // Line 3 of every invoice of RepVolume: one unit of a good, cycled, at Q11.20 (IVA included).
                s.execute("ALTER TABLE supplier_invoice_line DISABLE TRIGGER USER")
                s.execute(
                    """
                    INSERT INTO supplier_invoice_line (tenant_id, invoice_id, line_no, kind, product_id, quantity, unit_price, base, vat)
                    SELECT i.tenant_id, i.id, 3, 'INVENTARIO', md5('$tenant' || 'g' || (1 + i.n % $GOODS))::uuid, 1000, 1120, 1000, 120
                    FROM (SELECT id, tenant_id, row_number() OVER (ORDER BY id) AS n FROM supplier_invoice WHERE tenant_id = '$tenant') i
                    """.trimIndent(),
                )
                s.execute("ALTER TABLE supplier_invoice_line ENABLE TRIGGER USER")
            }
        }
        val analysed = tables + listOf("supplier_invoice_line", "supplier")
        owner(*analysed.map { "VACUUM ANALYZE $it" }.toTypedArray())
        return branches.first()
    }

    private companion object {
        val ITEMS_SQL = ReplenishmentService.ITEMS_SQL
        const val INVOICES = 15_000
        const val PER_YEAR = 120_000
        const val GOODS = 2_600
        const val OTHER_PAIRS = 400
        const val PAIRS = GOODS + OTHER_PAIRS

        /** About 500 000 movements: 166 a pair, 100 of them sales. */
        const val PER_PAIR = 166
        const val MOVEMENTS = PAIRS * PER_PAIR
        const val ORDER_LINES = 300
        const val RUNS = 5
        const val BUDGET_MS = 60.0
    }
}
