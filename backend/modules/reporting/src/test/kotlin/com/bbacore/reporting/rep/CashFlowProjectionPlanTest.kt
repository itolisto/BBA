package com.bbacore.reporting.rep

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.list.ListRequest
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
 * The plans and times of slice 14g's reads (UC-REP-025, UC-REP-027) on the dashboards' busy tenant ([RepVolume]'s 720 000 lines and
 * 15 000 supplier invoices, [DashVolume]'s 300 000 sales), with [CREDIT_SALES] of those sales turned into open credit sales due over the
 * next 90 days and the next 12 months. As the application role with the tenant bound and parallel workers off, warm; written to
 * `build/cash-flow-projection-plans.txt`. A volume test: it runs with `-PvolumeTests` (`scripts/verify.sh --full`).
 */
@Tag("volume")
class CashFlowProjectionPlanTest : AbstractApiTest() {
    @Autowired private lateinit var jdbc: JdbcClient

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    @Autowired private lateinit var projections: CashFlowProjectionService

    @Autowired private lateinit var trays: TreasuryTrayService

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
        val text = explain("ANALYZE, BUFFERS")
        report
            .append("-- $title: ${ms(text)} ms\n-- $sql\n")
            .append(text.lines().joinToString("\n") { "--   $it" })
            .append("\n\n")
        return text
    }

    private fun ms(plan: String): Double = Regex("Execution Time: ([0-9.]+) ms").find(plan)!!.groupValues[1].toDouble()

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
    fun `the projection and the tray at the dashboards' volume`() {
        clock.setTo(java.time.Instant.parse("2026-11-17T18:00:00Z"))
        val today = LocalDate.parse("2026-11-17")
        val busy = TestTenants.create()
        RepVolume.load(busy, listOf(2024, 2025, 2026), PER_YEAR, INVOICES)
        DashVolume.load(busy, today)
        credit(busy)
        val report =
            StringBuilder(
                "-- $INVOICES invoices, ${DashVolume.SALES + DashVolume.OLDER_SALES} sales, $CREDIT_SALES of them open on credit\n\n",
            )
        val sales =
            plan(
                busy,
                "UC-REP-027, the open credit sales at today",
                CashFlowProjectionService.OPEN_SALES_SQL,
                report,
                mapOf(
                    "today" to today,
                ),
            )
        val invoices =
            plan(
                busy,
                "UC-REP-027, the open invoices at today",
                CashFlowProjectionService.OPEN_INVOICES_SQL,
                report,
                mapOf("today" to today, "local" to null, "foreign" to null),
            )
        val session =
            CurrentSession(
                busy,
                UUID.randomUUID(),
                UUID.randomUUID(),
                setOf(
                    "cash_flow_plan.read",
                    "sale.read",
                    "supplier_invoice.read",
                    "payment.read",
                    "advance.read",
                    "receipt.read",
                    "bank.read",
                    "cash.read",
                ),
            )
        val weeks = timed(busy) { projections.projection(ProjectionGrain.WEEK, 6, 100, 100) }
        val months = timed(busy) { projections.projection(ProjectionGrain.MONTH, 12, 100, 100) }
        val bare = timed(busy) { projections.projection(ProjectionGrain.WEEK, 0, 100, 100) }
        val cell = timed(busy) { projections.items(ProjectionGrain.WEEK, 0, null, false, null, session) }
        report
            .append("-- UC-REP-027, 13 weeks and 6 months of history, the request as a whole: min, median, max $weeks ms\n")
            .append("-- UC-REP-027, 12 months and 12 months of history: min, median, max $months ms\n")
            .append("-- UC-REP-027, 13 weeks and no history (the projection alone): min, median, max $bare ms\n")
            .append("-- UC-REP-028, the overdue week's flows: min, median, max $cell ms\n\n")
        val month = TrayFilter(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30"), emptySet(), null, emptySet())
        val page = ListRequest(1, 50, listOf(SortKey("date", descending = true)), emptyMap())
        val tray = timed(busy) { trays.list(page, month, session) }
        val year = TrayFilter(LocalDate.parse("2026-01-01"), LocalDate.parse("2026-12-31"), emptySet(), null, emptySet())
        val trayYear = timed(busy) { trays.list(page, year, session) }
        report
            .append("-- UC-REP-025, the month's first page, every kind: min, median, max $tray ms\n")
            .append("-- UC-REP-025, the year's first page, every kind: min, median, max $trayYear ms\n\n")
        File("build").mkdirs()
        File("build/cash-flow-projection-plans.txt").writeText(report.toString())

        assertTrue(sales.contains("sale_credit_customer_idx"), sales)
        assertTrue(!invoices.contains("SubPlan"), invoices)
        // Recorded in UseCase-REP.md, UC-REP-027, "Volume plan": the tray, the projection alone and a cell's flows held to the list
        // budget; the history is the cash-flow statement's months (UC-FIN-011, its year view accepted at 57 to 63 ms), so the
        // request with it is recorded and held only to twice the budget.
        assertTrue(tray[1] < BUDGET_MS, "$tray")
        assertTrue(bare[1] < BUDGET_MS, "$bare")
        assertTrue(cell[1] < BUDGET_MS, "$cell")
        assertTrue(weeks[1] < 2 * BUDGET_MS, "$weeks")
    }

    /** [CREDIT_SALES] certified sales turned into credit sales due 1 to 365 days after today, as the owner with the triggers off. */
    private fun credit(tenant: UUID) {
        // Bound to the tenant: forced RLS binds the owner too (db/CLAUDE.md), so an unbound update would match nothing.
        TestTenants.asOwner(tenant) { connection ->
            connection.createStatement().use { s ->
                s.execute("ALTER TABLE sale DISABLE TRIGGER USER")
                s.execute(
                    """
                    UPDATE sale SET condition = 'CREDITO', received_in = NULL, due_date = DATE '2026-11-17' + 1 + (hashtext(id::text) & 1023) % 365
                    WHERE tenant_id = '$tenant' AND id IN (SELECT id FROM sale WHERE tenant_id = '$tenant' AND status = 'EMITIDA'
                      AND fel_status = 'CERTIFICADO' ORDER BY id LIMIT $CREDIT_SALES)
                    """.trimIndent(),
                )
                s.execute("ALTER TABLE sale ENABLE TRIGGER USER")
            }
        }
        PostgresTestContainer.ownerConnection().use { connection -> connection.createStatement().use { it.execute("VACUUM ANALYZE sale") } }
        val credit = TestTenants.query(tenant, "SELECT count(*) AS n FROM sale WHERE condition = 'CREDITO'").single()["n"] as Long
        assertTrue(credit == CREDIT_SALES.toLong(), "$credit credit sales")
    }

    private companion object {
        const val INVOICES = 15_000
        const val PER_YEAR = 120_000
        const val CREDIT_SALES = 6_000
        const val RUNS = 5
        const val BUDGET_MS = 60.0
    }
}
