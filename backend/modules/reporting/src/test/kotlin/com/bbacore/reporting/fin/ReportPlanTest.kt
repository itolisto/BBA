package com.bbacore.reporting.fin

import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.reporting.rep.BoardRange
import com.bbacore.reporting.rep.BoardService
import com.bbacore.reporting.rep.BudgetExecutionFilter
import com.bbacore.reporting.rep.BudgetExecutionService
import com.bbacore.reporting.rep.BudgetReads
import com.bbacore.reporting.rep.BudgetSeed
import com.bbacore.reporting.rep.BudgetView
import com.bbacore.reporting.rep.BusinessLineMatrixService
import com.bbacore.reporting.rep.ControlsService
import com.bbacore.reporting.rep.DashVolume
import com.bbacore.reporting.rep.DashboardService
import com.bbacore.reporting.rep.DimensionKind
import com.bbacore.reporting.rep.ManagementService
import com.bbacore.reporting.rep.MonthlyResultsService
import com.bbacore.reporting.rep.PanelService
import com.bbacore.reporting.rep.PendingService
import com.bbacore.reporting.rep.PurchasesBookService
import com.bbacore.reporting.rep.RepVolume
import com.bbacore.reporting.rep.ResultsByDimensionService
import com.bbacore.testsupport.AbstractApiTest
import com.bbacore.testsupport.LedgerSeed
import com.bbacore.testsupport.PostgresTestContainer
import com.bbacore.testsupport.TestTenants
import com.bbacore.treasury.api.CashAccounts
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import java.io.File
import java.time.LocalDate
import java.util.UUID

/**
 * The plans of the reports' queries (UseCase-FIN.md, "Entities") at three years of a busy tenant: 360 000 entries, 720 000 lines,
 * one account on every entry. Run as the application role with the tenant bound and parallel workers off. The plans are asserted
 * and written with their times to `build/report-plans.txt`. A volume test: it runs with `-PvolumeTests` (`scripts/verify.sh --full`).
 */
@Tag("volume")
class ReportPlanTest : AbstractApiTest() {
    @Autowired private lateinit var jdbc: JdbcClient

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    /** While true, [plan] measures with sequential scans off: the plan the planner takes when the table holds many tenants. */
    private var withoutSeqScan = false

    private fun plan(
        tenant: UUID,
        title: String,
        sql: String,
        report: StringBuilder,
        vararg parameters: Pair<String, Any?>,
    ): String = planWith(tenant, title, sql, report, emptyList(), *parameters)

    /** [plan] after [settings] (each a `SET LOCAL ...`), to record what a planner setting changes in one statement. */
    private fun planWith(
        tenant: UUID,
        title: String,
        sql: String,
        report: StringBuilder,
        settings: List<String>,
        vararg parameters: Pair<String, Any?>,
    ): String {
        val text =
            tenantTransaction.execute(tenant) {
                jdbc.sql("SET LOCAL max_parallel_workers_per_gather = 0").update()
                settings.forEach { jdbc.sql(it).update() }
                if (withoutSeqScan) jdbc.sql("SET LOCAL enable_seqscan = off").update()
                // Measured warm: the statement runs once first, so the time is not that of the first read of pages the bulk
                // load left unread or dirty (a 5 ms budget measured 8.7 ms cold in a full run, 2026-11-20).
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

    private fun ms(plan: String): Double = Regex("Execution Time: ([0-9.]+) ms").find(plan)!!.groupValues[1].toDouble()

    @Test
    fun `the reports' queries use their indexes at three years of a busy tenant`() {
        val busy = TestTenants.create()
        val accounts = LedgerSeed.volume(busy, YEARS, PER_YEAR, COMMON)
        LedgerSeed.heavyDay(busy, HEAVY_DAY, HEAVY, HEAVY_FIRST, debit = accounts.rare, credit = accounts.sometimes)
        repeat(SMALL_TENANTS) { LedgerSeed.openYear(TestTenants.create(), YEARS.last()) }
        val report = StringBuilder()
        val from = LocalDate.parse("2026-01-01")
        val to = LocalDate.parse("2026-12-31")
        val middle = LocalDate.parse("2026-07-01")
        val heavyDay = LocalDate.parse(HEAVY_DAY)

        val balances =
            plan(
                busy,
                "Balances of a year (trial balance and statements)",
                """
                SELECT a.id, a.code,
                  coalesce(sum(b.debit) FILTER (WHERE p.year < :year), 0),
                  coalesce(sum(b.debit) FILTER (WHERE p.year = :year AND p.month >= :from), 0)
                FROM account_period_balance b
                JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id
                JOIN account a ON a.tenant_id = b.tenant_id AND a.id = b.account_id
                WHERE b.tenant_id = :tenant AND (p.year < :year OR (p.year = :year AND p.month <= :to))
                GROUP BY a.id, a.code ORDER BY a.code
                """.trimIndent(),
                report,
                "year" to 2026,
                "from" to 1,
                "to" to 12,
            )
        val bookSelect =
            "SELECT e.id, e.number, e.entry_date, e.total FROM journal_entry e WHERE e.tenant_id = :tenant AND e.entry_date BETWEEN :from AND :to"
        val bookOrder = "ORDER BY e.entry_date ASC, e.posting_seq ASC LIMIT 51"
        // A later page starts after the posting order of the cursor's entry, looked up by its number.
        val seq = { number: String ->
            TestTenants.query(busy, "SELECT posting_seq FROM journal_entry WHERE number = ?", number).single()["posting_seq"] as Long
        }
        val cursorEntry =
            plan(
                busy,
                "Posting order of a cursor's entry",
                "SELECT posting_seq FROM journal_entry WHERE tenant_id = :tenant AND number = :number AND entry_date = :date",
                report,
                "number" to "DI-2026-300000",
                "date" to LocalDate.parse("2026-12-20"),
            )
        val book = plan(busy, "Journal book, first page of a year", "$bookSelect $bookOrder", report, "from" to from, "to" to to)
        val bookDeep =
            plan(
                busy,
                "Journal book, a page near the end of the year",
                "$bookSelect AND e.entry_date >= :afterDate AND (e.entry_date, e.posting_seq) > (:afterDate, :afterSeq) $bookOrder",
                report,
                "from" to from,
                "to" to to,
                "afterDate" to LocalDate.parse("2026-12-20"),
                "afterSeq" to seq("DI-2026-300000"),
            )
        val monthOfEntries =
            plan(
                busy,
                "Totals of the days of one month, every entry (an edge of a range)",
                "SELECT coalesce(sum(total), 0) FROM journal_entry WHERE tenant_id = :tenant AND entry_date BETWEEN :from AND :to",
                report,
                "from" to LocalDate.parse("2026-03-02"),
                "to" to LocalDate.parse("2026-03-31"),
            )
        val storedYear =
            plan(
                busy,
                "Totals of whole months, every account, from the stored balances",
                "SELECT coalesce(sum(b.debit), 0), coalesce(sum(b.credit), 0) FROM account_period_balance b " +
                    "JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id " +
                    "WHERE b.tenant_id = :tenant AND (p.year, p.month) >= (2026, 1) AND (p.year, p.month) <= (2026, 12)",
                report,
            )
        val ledgerSelect =
            "SELECT l.entry_id, l.entry_number, l.entry_date, l.line_no, coalesce(l.description, e.concept), l.debit, l.credit " +
                "FROM journal_entry_line l JOIN journal_entry e ON e.tenant_id = l.tenant_id AND e.id = l.entry_id " +
                "WHERE l.tenant_id = :tenant AND l.account_id = :account AND l.entry_date BETWEEN :from AND :to"
        val ledgerOrder = "ORDER BY l.entry_date ASC, l.posting_seq ASC, l.line_no ASC LIMIT 101"
        val ledgerAfter = "AND (l.entry_date, l.posting_seq, l.line_no) > (:afterDate, :afterSeq, :afterLine)"
        val ledger =
            plan(
                busy,
                "General ledger of the account on every entry, first page of a year",
                "$ledgerSelect $ledgerOrder",
                report,
                "account" to accounts.frequent,
                "from" to from,
                "to" to to,
            )
        val ledgerDeep =
            plan(
                busy,
                "General ledger of the account on every entry, a page in the middle of the year",
                "$ledgerSelect $ledgerAfter $ledgerOrder",
                report,
                "account" to accounts.frequent,
                "from" to from,
                "to" to to,
                "afterDate" to middle,
                "afterSeq" to seq("DI-2026-300000"),
                "afterLine" to 2,
            )
        val ledgerRare =
            plan(
                busy,
                "General ledger of an account on 1 entry in 1 000, a year",
                "$ledgerSelect $ledgerOrder",
                report,
                "account" to accounts.rare,
                "from" to from,
                "to" to to,
            )
        val heavyFirst =
            plan(
                busy,
                "General ledger of an account with $HEAVY lines on one day, first page",
                "$ledgerSelect $ledgerOrder",
                report,
                "account" to accounts.rare,
                "from" to heavyDay,
                "to" to to,
            )
        val heavyDeep =
            plan(
                busy,
                "General ledger of an account with $HEAVY lines on one day, a page in the middle of that day",
                "$ledgerSelect $ledgerAfter $ledgerOrder",
                report,
                "account" to accounts.rare,
                "from" to from,
                "to" to to,
                "afterDate" to heavyDay,
                "afterSeq" to seq("DI-2026-${HEAVY_FIRST + HEAVY / 2}"),
                "afterLine" to 1,
            )
        val opening =
            plan(
                busy,
                "Opening of one account from the stored balances",
                "SELECT coalesce(sum(b.debit - b.credit), 0) FROM account_period_balance b " +
                    "JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id " +
                    "WHERE b.tenant_id = :tenant AND b.account_id = :account AND (p.year < 2026 OR (p.year = 2026 AND p.month < 7))",
                report,
                "account" to accounts.frequent,
            )
        val monthOfLines =
            plan(
                busy,
                "Lines of one account in the days of one month (an edge of a range, or the opening in the middle of a month)",
                "SELECT coalesce(sum(debit), 0), coalesce(sum(credit), 0) FROM journal_entry_line " +
                    "WHERE tenant_id = :tenant AND account_id = :account AND entry_date BETWEEN :from AND :to",
                report,
                "account" to accounts.frequent,
                "from" to LocalDate.parse("2026-03-02"),
                "to" to LocalDate.parse("2026-03-31"),
            )
        File("build").mkdirs()
        File("build/report-plans.txt").writeText(report.toString())

        assertTrue(ms(balances) < BUDGET_MS && !balances.contains("Seq Scan on journal"), balances)
        for (page in listOf(book, bookDeep)) {
            assertTrue(page.contains("journal_entry_book_uq") && !page.contains("Sort Key"), page)
            assertTrue(ms(page) < PAGE_BUDGET_MS, page)
        }
        // One row found through an index on (tenant, number), whichever the planner picks.
        assertTrue(cursorEntry.contains("Index Scan") && !cursorEntry.contains("Seq Scan") && ms(cursorEntry) < PAGE_BUDGET_MS, cursorEntry)
        assertTrue(ms(monthOfEntries) < BUDGET_MS, monthOfEntries)
        assertTrue(ms(storedYear) < PAGE_BUDGET_MS, storedYear)
        // The index holds the whole order: no sort, and a page costs the same wherever it starts, also inside a day with
        // thousands of lines of the account (review of 2026-11-19, finding 2).
        for (page in listOf(ledger, ledgerDeep, ledgerRare, heavyFirst, heavyDeep)) {
            assertTrue(page.contains("journal_entry_line_account_book_idx") && !page.contains("Seq Scan") && !page.contains("Sort"), page)
            assertTrue(ms(page) < PAGE_BUDGET_MS, page)
        }
        assertTrue(ms(opening) < PAGE_BUDGET_MS, opening)
        assertTrue(monthOfLines.contains("journal_entry_line_account_book_idx") && ms(monthOfLines) < BUDGET_MS, monthOfLines)
    }

    /**
     * UseCase-REP.md, "Volume plan, measured at build": three years of a busy tenant (360 000 entries, 720 000 lines), half of the
     * lines on accounts of families 4 to 6, each of those on a branch (9 in 4 regions), three in four on a cost centre (6) and a
     * business line (7), one in ten on a project (20); and 15 000 supplier invoices of two lines (`INVOICES`). The result by dimension is
     * read for a year and for one month by each kind through the existing indexes, the statement the service runs; the purchases
     * book's page and summary of a month through `supplier_invoice_date_idx`. Written to `build/rep-plans.txt`.
     */
    @Test
    fun `the result by dimension and the purchases book at three years of a busy tenant`() {
        val busy = TestTenants.create()
        val dims = RepVolume.load(busy, YEARS, PER_YEAR, INVOICES)
        repeat(SMALL_TENANTS) { LedgerSeed.openYear(TestTenants.create(), YEARS.last()) }
        val report = StringBuilder()
        val year = arrayOf<Pair<String, Any?>>("first" to LocalDate.parse("2026-01-01"), "last" to LocalDate.parse("2026-12-31"))
        val month = arrayOf<Pair<String, Any?>>("first" to LocalDate.parse("2026-07-01"), "last" to LocalDate.parse("2026-07-31"))
        val results =
            DimensionKind.entries.flatMap { kind ->
                listOf("a year" to year, "one month" to month).map { (range, params) ->
                    "${kind.token}, $range" to
                        plan(busy, "Result by dimension, ${kind.token}, $range", ResultsByDimensionService.linesSql(kind), report, *params)
                }
            }
        // A year through journal_entry_line_account_book_idx, recorded only: the plan of a table that holds other tenants' lines too.
        withoutSeqScan = true
        listOf(DimensionKind.BRANCHES, DimensionKind.PROJECTS).forEach { kind ->
            plan(
                busy,
                "Result by dimension, ${kind.token}, a year, sequential scans off",
                ResultsByDimensionService.linesSql(kind),
                report,
                *year,
            )
        }
        withoutSeqScan = false
        val monthOfInvoices = arrayOf<Pair<String, Any?>>("first" to LocalDate.parse("2026-07-01"), "last" to LocalDate.parse("2026-07-31"))
        val bookPage =
            plan(
                busy,
                "Purchases book, first page of a month",
                PurchasesBookService.rowsSql(paged = true),
                report,
                *monthOfInvoices,
                "limit" to 51,
                "offset" to 0,
            )
        val bookSummary = plan(busy, "Purchases book, the month's summary", PurchasesBookService.SUMMARY_SQL, report, *monthOfInvoices)
        File("build").mkdirs()
        File("build/rep-plans.txt").writeText("-- ${dims.lines} lines, ${dims.invoices} invoices\n\n$report")

        // The month is asserted. The year is recorded, not asserted: through the existing indexes it took 55-71 ms (the planner's
        // Seq Scan), over the 60 ms list budget on some runs, and 49-55 ms (journal_entry_line_account_book_idx, sequential scans
        // off), 2026-11-30. No index (user, 2026-11-30), accepted for a report read now and then; journal_entry_line_result_idx
        // (28-33 ms) and its posting and WAL cost are recorded in UseCase-REP.md, "Volume plan", for when a tenant's year read grows.
        results.filter { it.first.endsWith("one month") }.forEach { (title, text) -> assertTrue(ms(text) < BUDGET_MS, "$title\n$text") }
        for (text in listOf(bookPage, bookSummary)) {
            assertTrue(text.contains("supplier_invoice_date_idx") && !text.contains("Seq Scan on supplier_invoice"), text)
            assertTrue(ms(text) < BUDGET_MS, text)
        }
    }

    /**
     * Slice 18g (UseCase-FIN.md, UC-FIN-003, UC-FIN-004, UC-FIN-006, UC-FIN-010, "Counts"): the filtered statements and ledgers on
     * 11a-1's busy tenant, whose lines carry dimensions ([RepVolume]): the year's income statement of one business line, the year's
     * ledger of every account for one branch (first page, and the CSV's read of a quarter) and the changes in equity of one region.
     * A filtered answer reads the journal lines, so a year is recorded, not asserted, as the result by dimension's (user, 2026-11-30);
     * written to `build/fin-18g-plans.txt` with the plan of the filtered year's balances.
     */
    @Test
    fun `the filtered statements and ledgers at three years of a busy tenant`() {
        val busy = TestTenants.create()
        val dims = RepVolume.load(busy, YEARS, PER_YEAR, INVOICES)
        repeat(SMALL_TENANTS) { LedgerSeed.openYear(TestTenants.create(), YEARS.last()) }
        val firstOf = { table: String ->
            TestTenants.query(busy, "SELECT id FROM $table ORDER BY code LIMIT 1").single()["id"] as UUID
        }
        val line = DimensionFilter(businessLineId = firstOf("business_line"))
        val branch = DimensionFilter(branchId = firstOf("branch"))
        val region = DimensionFilter(regionId = firstOf("region"))
        val from = java.time.YearMonth.parse("2026-01")
        val to = java.time.YearMonth.parse("2026-11")
        val year = LocalDate.parse("2026-01-01")
        val yearEnd = LocalDate.parse("2026-12-31")
        val requests =
            listOf(
                "UC-FIN-004, January to November, one business line" to
                    timed(busy) { statements.incomeStatement(from, to, null, line) },
                "UC-FIN-004, January to November with 2025's, one business line" to
                    timed(busy) {
                        statements.incomeStatement(
                            from,
                            to,
                            java.time.YearMonth.parse("2025-01") to java.time.YearMonth.parse("2025-11"),
                            line,
                        )
                    },
                "UC-FIN-006, January to November, one region" to timed(busy) { statements.equityChanges(from, to, region) },
                "UC-FIN-010, the year's first page (100 lines), one branch" to
                    timed(busy) { ledgerBook.page(year, yearEnd, null, null, null, 100, branch) },
                "UC-FIN-010, the CSV's read of March and April, one branch" to
                    timed(busy) { ledgerBook.all(LocalDate.parse("2026-03-01"), LocalDate.parse("2026-04-30"), null, null, branch) },
            )
        val unfiltered = timed(busy) { statements.incomeStatement(from, to, null) }
        val report = StringBuilder("-- ${dims.lines} lines\n-- Whole requests (service, warm, $RUNS runs: min / median / max ms)\n")
        report.append("--   UC-FIN-004, January to November, unfiltered: ${unfiltered.joinToString(" / ") { "%.1f".format(it) }}\n")
        requests.forEach { (title, ms) -> report.append("--   $title: ${ms.joinToString(" / ") { "%.1f".format(it) }}\n") }
        File("build").mkdirs()
        File("build/fin-18g-plans.txt").writeText(report.toString())
        // Recorded, not held to the 60 ms budget (a filtered read cannot use the stored balances); it must stay under a second.
        requests.forEach { (title, ms) -> assertTrue(ms[1] < PLAN_CEILING_MS, "$title: $ms") }
    }

    /**
     * Slice F1-1 (BR-FIN-018): [DimensionActuals], the journal lines grouped by account, cost centre, business line and month, on
     * 11a-1's busy tenant: a year of every family, a year of the results (families 4 to 6), one month, and a year of one business
     * line. Whole requests, warm, min / median / max ms; recorded and not asserted past a second, since no index is proposed here
     * (the parked `journal_entry_line_result_idx` is T-BUD's, `pending.md`). Written to `build/fin-f1-plans.txt`.
     */
    @Test
    fun `the actual by dimension at three years of a busy tenant`() {
        val busy = TestTenants.create()
        val dims = RepVolume.load(busy, YEARS, PER_YEAR, INVOICES)
        repeat(SMALL_TENANTS) { LedgerSeed.openYear(TestTenants.create(), YEARS.last()) }
        val line =
            DimensionFilter(
                businessLineId = TestTenants.query(busy, "SELECT id FROM business_line ORDER BY code LIMIT 1").single()["id"] as UUID,
            )
        val results = setOf("INCOME", "COST", "EXPENSE")
        val requests =
            listOf(
                "the year, every family" to timed(busy) { actuals.cells(2026, 1, 12, null, DimensionFilter.NONE) },
                "the year, families 4 to 6" to timed(busy) { actuals.cells(2026, 1, 12, results, DimensionFilter.NONE) },
                "one month, families 4 to 6" to timed(busy) { actuals.cells(2026, 7, 7, results, DimensionFilter.NONE) },
                "the year, families 4 to 6, one business line" to timed(busy) { actuals.cells(2026, 1, 12, results, line) },
            )
        val cells = tenantTransaction.execute(busy) { actuals.cells(2026, 1, 12, results, DimensionFilter.NONE).size }
        val report =
            StringBuilder(
                "-- ${dims.lines} lines, $cells cells of families 4 to 6 in 2026\n-- DimensionActuals.cells, whole requests, warm, $RUNS runs: min / median / max ms\n",
            )
        requests.forEach { (title, ms) -> report.append("--   $title: ${ms.joinToString(" / ") { "%.1f".format(it) }}\n") }
        File("build").mkdirs()
        File("build/fin-f1-plans.txt").writeText(report.toString())
        requests.forEach { (title, ms) -> assertTrue(ms[1] < PLAN_CEILING_MS, "$title: $ms") }
    }

    /**
     * Slice F1-2 (BR-FIN-016 revised): the trial balance, the balance sheet and the journal book by dimension on 11a-1's busy tenant:
     * the trial balance of a year for one business line, the balance sheet of December with its comparative of December 2025 for one
     * region (every year up to `asOf` is read from the lines), the journal book's first page of a year for one cost centre, and the
     * income statement with the 612 breakdown. Whole requests, warm, min / median / max ms; recorded, held to a second. Written to
     * `build/fin-f1-2-plans.txt`.
     */
    @Test
    fun `the books and statements by dimension at three years of a busy tenant`() {
        val busy = TestTenants.create()
        val dims = RepVolume.load(busy, YEARS, PER_YEAR, INVOICES)
        repeat(SMALL_TENANTS) { LedgerSeed.openYear(TestTenants.create(), YEARS.last()) }
        val firstOf = { table: String ->
            TestTenants.query(busy, "SELECT id FROM $table ORDER BY code LIMIT 1").single()["id"] as UUID
        }
        val line = DimensionFilter(businessLineId = firstOf("business_line"))
        val region = DimensionFilter(regionId = firstOf("region"))
        val centre = DimensionFilter(costCenterId = firstOf("cost_center"))
        val year = LocalDate.parse("2026-01-01")
        val yearEnd = LocalDate.parse("2026-12-31")
        val december = java.time.YearMonth.parse("2026-12")
        val requests =
            listOf(
                "UC-FIN-001, the year, level 6, unfiltered" to timed(busy) { statements.trialBalance(year, yearEnd, 6) },
                "UC-FIN-001, the year, level 6, one business line" to timed(busy) { statements.trialBalance(year, yearEnd, 6, line) },
                "UC-FIN-005, December, unfiltered" to timed(busy) { statements.balanceSheet(december, 4, null) },
                "UC-FIN-005, December with December 2025, one region" to
                    timed(busy) { statements.balanceSheet(december, 4, java.time.YearMonth.parse("2025-12"), region) },
                "UC-FIN-002, the year's first page (50 entries), unfiltered" to
                    timed(busy) { books.journalBook(year, yearEnd, null, 50) },
                "UC-FIN-002, the year's first page (50 entries), one cost centre" to
                    timed(busy) { books.journalBook(year, yearEnd, null, 50, centre) },
                "UC-FIN-004, January to December with the 612 breakdown, unfiltered" to
                    timed(busy) { statements.incomeStatement(java.time.YearMonth.parse("2026-01"), december) },
            )
        val report = StringBuilder("-- ${dims.lines} lines\n-- Whole requests (service, warm, $RUNS runs: min / median / max ms)\n")
        requests.forEach { (title, ms) -> report.append("--   $title: ${ms.joinToString(" / ") { "%.1f".format(it) }}\n") }
        File("build").mkdirs()
        File("build/fin-f1-2-plans.txt").writeText(report.toString())
        requests.forEach { (title, ms) -> assertTrue(ms[1] < PLAN_CEILING_MS, "$title: $ms") }
    }

    @Autowired private lateinit var dashboards: DashboardService

    @Autowired private lateinit var pendingWork: PendingService

    @Autowired private lateinit var finData: FinData

    @Autowired private lateinit var boards: BoardService

    @Autowired private lateinit var controlCentre: ControlsService

    @Autowired private lateinit var productProfit: com.bbacore.reporting.rep.ProductProfitService

    /** [block]'s time in ms, warm: run once first, then [RUNS] times in its own transaction bound to [tenant]; min, median, max. */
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

    /**
     * UseCase-REP.md, "Volume plan, measured at build" (slice 11a-2): the four dashboards on 11a-1's busy tenant ([RepVolume]) with
     * the stock, sales, open rounds, cash sessions and received DTEs of [DashVolume]. Each request's service is timed whole, warm, for
     * a person who holds every code (and without the received DTEs' codes, whose read alone was measured at 51-65 ms in stage 1 and
     * is accepted, since the card loads in its own request), and the statements of `reporting` are planned. Written to
     * `build/dash-plans.txt`. The clock is at 2026-11-17, a mid-month date.
     */
    @Test
    fun `the dashboards at three years of a busy tenant`() {
        clock.setTo(java.time.Instant.parse("2026-11-17T18:00:00Z"))
        val today = LocalDate.parse("2026-11-17")
        val busy = TestTenants.create()
        val dims = RepVolume.load(busy, YEARS, PER_YEAR, INVOICES)
        DashVolume.load(busy, today)
        repeat(SMALL_TENANTS) { LedgerSeed.openYear(TestTenants.create(), YEARS.last()) }
        val report =
            StringBuilder(
                "-- ${dims.lines} lines, ${dims.invoices} invoices; DashVolume: ${DashVolume.SALES} + ${DashVolume.OLDER_SALES} sales, " +
                    "${DashVolume.PRODUCTS * DashVolume.STOCK_BRANCHES} stock pairs, ${DashVolume.MOVEMENTS} movements, " +
                    "${DashVolume.ROUNDS} " +
                    "open rounds, ${DashVolume.DTE_BATCHES * DashVolume.DTE_ROWS} DTE candidates\n\n",
            )
        val month =
            arrayOf<Pair<String, Any?>>(
                "year" to 2026,
                "month" to 11,
                "first" to LocalDate.parse("2026-11-01"),
                "asOf" to today,
            )
        val statements =
            listOf(
                "UC-REP-003, the lines of the date's month by account" to
                    plan(
                        busy,
                        "Month lines",
                        FinData.MONTH_LINES_SQL,
                        report,
                        *month,
                    ),
                "UC-REP-003, the cash accounts" to plan(busy, "Cash accounts", CashAccounts.SQL, report),
                "UC-REP-004/006, the sales pending" to plan(busy, "Sales pending", PendingService.SALES_OPEN_SQL, report),
                "UC-REP-004/006, the sales rejected in 30 days" to
                    plan(busy, "Sales rejected", PendingService.SALES_REJECTED_SQL, report, "since" to today.minusDays(30)),
                "UC-REP-004, the cash closes in review" to
                    plan(busy, "Cash review", PendingService.CASH_REVIEW_SQL, report, "me" to UUID.randomUUID()),
                "UC-REP-004, the products low" to plan(busy, "Low stock", PendingService.LOW_STOCK_SQL, report),
                "UC-REP-006, the periods" to plan(busy, "Periods", ControlsService.PERIODS_SQL, report, "year" to 2026),
                "UC-REP-006, the last check" to plan(busy, "Last check", ControlsService.BALANCE_CHECK_SQL, report),
                "UC-REP-006, the cash sessions in review" to plan(busy, "Cash reviews", ControlsService.CASH_REVIEWS_SQL, report),
                "UC-REP-006, the open statements" to
                    plan(busy, "Open statements", ControlsService.BANK_STATEMENTS_SQL, report, "year" to 2026, "month" to 11),
                "UC-REP-005, the opened years" to
                    plan(busy, "Opened years", BoardService.OPENED_YEARS_SQL, report, "first" to 2026, "year" to 2026),
                // Fix round of slice 11a-2: the last completed check.
                "UC-REP-006, the last completed check" to
                    plan(busy, "Last completed check", ControlsService.LAST_COMPLETED_CHECK_SQL, report),
            )
        // The rejected sales also with sequential scans off: with the year's history of sales behind the 30 days the planner reads
        // their range of sale_date_idx either way (db-reviewer 2026-11-30, W1: measured with history, not with the 30 days alone).
        withoutSeqScan = true
        val rejectedByIndex =
            plan(busy, "Sales rejected, sequential scans off", PendingService.SALES_REJECTED_SQL, report, "since" to today.minusDays(30))
        withoutSeqScan = false
        // Slice 13b stage 4: the sales book of the month (UC-SAL-005, ADR-0023 amendment 3), its DTEs by `sale.book_date` and its
        // reversal rows by `journal_entry_reversal_idx`; the page and the summary.
        val salesMonth = arrayOf<Pair<String, Any?>>("first" to LocalDate.parse("2026-11-01"), "last" to LocalDate.parse("2026-11-30"))
        val salesBook =
            listOf(
                plan(
                    busy,
                    "Sales book, first page of the month",
                    SalesBookService.rowsSql(paged = true),
                    report,
                    *salesMonth,
                    "limit" to 51,
                    "offset" to 0,
                    "window" to 51,
                ),
                plan(busy, "Sales book, the month's summary", SalesBookService.SUMMARY_SQL, report, *salesMonth),
            )
        // The stock at an earlier date, recorded: UC-INV-007's own read, one probe per pair.
        val stockBefore =
            plan(
                busy,
                "Stock value at an earlier date (UC-INV-007's total)",
                InventoryBookService.TOTAL_SQL,
                report,
                "date" to today.minusDays(30),
            )

        // UC-INV-007's comparison with the ledger (BR-INV-042): the ledger's balance of the inventory accounts to the cut date is
        // FinData.balancesAt (stored months plus the cut month's lines, the read UC-REP-003 measures), not a sum of the accounts'
        // whole history. The dropped sum is planned beside it for the record: the three accounts with the most lines, every line up to the date.
        val someAccounts =
            TestTenants
                .query(
                    busy,
                    "SELECT account_id AS id FROM journal_entry_line WHERE tenant_id = '$busy' " +
                        "GROUP BY account_id ORDER BY count(*) DESC, account_id LIMIT 3",
                ).map { it["id"] as UUID }
        val wholeHistory =
            plan(
                busy,
                "UC-INV-007 comparison, the dropped sum of the accounts' lines to the date (not used)",
                "SELECT l.account_id, (coalesce(sum(l.debit), 0) - coalesce(sum(l.credit), 0))::bigint AS balance " +
                    "FROM journal_entry_line l WHERE l.tenant_id = :tenant AND l.account_id IN (:accounts) " +
                    "AND l.entry_date <= :date GROUP BY l.account_id",
                report,
                "accounts" to someAccounts,
                "date" to today.minusDays(5),
            )
        assertTrue(ms(wholeHistory) > 0)

        val all = PERMISSION_CODES
        val withoutDte = all - setOf("dte_import.read", "dte_import.create")

        fun session(codes: Set<String>) = CurrentSession(busy, UUID.randomUUID(), UUID.randomUUID(), codes)
        val requests =
            listOf(
                "UC-REP-003 the year to today" to
                    timed(busy) { dashboards.dashboard(BoardRange.of(2026, null, today), today, session(all)) },
                "UC-REP-003 the last month (the agings at its end)" to
                    timed(busy) { dashboards.dashboard(BoardRange.of(2026, 10, today), today, session(all)) },
                "UC-INV-007 the comparison's ledger read at a mid-month date (FinData.balancesAt)" to
                    timed(busy) { finData.balancesAt(today.minusDays(5)) },
                "UC-REP-004 every code" to timed(busy) { pendingWork.pending(session(all)) },
                "UC-REP-004 without the DTE codes" to timed(busy) { pendingWork.pending(session(withoutDte)) },
                "UC-REP-005 the current year" to timed(busy) { boards.board(BoardRange.of(2026, null, today), today, true) },
                "UC-REP-006 every code" to timed(busy) { controlCentre.controls(session(all)) },
                "UC-REP-006 without the DTE codes" to timed(busy) { controlCentre.controls(session(withoutDte)) },
            )
        report.append("-- Whole requests (service, warm, $RUNS runs: min / median / max ms)\n")
        requests.forEach { (title, ms) -> report.append("--   $title: ${ms.joinToString(" / ") { "%.1f".format(it) }}\n") }
        // T-PRICE stage 3 (UC-REP-020, UC-REP-021): the year's sales by product (`sales`' SaleLineFacts) and their products' groups,
        // the whole request timed; recorded, no budget set yet (UseCase-REP.md, "Volume plan", T-PRICE).
        val branch = TestTenants.query(busy, "SELECT id FROM branch ORDER BY code LIMIT 1").single()["id"] as UUID
        val year = LocalDate.parse("2026-01-01")
        val profits =
            listOf(
                "UC-REP-020 the year" to timed(busy) { productProfit.families(year, today, null) },
                "UC-REP-020 the month" to timed(busy) { productProfit.families(LocalDate.parse("2026-11-01"), today, null) },
                "UC-REP-021 the year by item" to timed(busy) { productProfit.abc(year, today, null, "ITEM") },
                "UC-REP-021 the year by family" to timed(busy) { productProfit.abc(year, today, null, "FAMILY") },
                "UC-REP-021 the year at one branch" to timed(busy) { productProfit.abc(year, today, branch, "ITEM") },
            )
        report.append("-- T-PRICE stage 3, whole requests (${DashVolume.SALES + DashVolume.OLDER_SALES} sale lines in 2026)\n")
        profits.forEach { (title, ms) -> report.append("--   $title: ${ms.joinToString(" / ") { "%.1f".format(it) }}\n") }
        File("build").mkdirs()
        File("build/dash-plans.txt").writeText(report.toString())

        statements.forEach { (title, text) -> assertTrue(ms(text) < BUDGET_MS, "$title\n$text") }
        assertTrue(statements[0].second.contains("journal_entry_line_account_book_idx"), statements[0].second)
        assertTrue(statements[2].second.contains("sale_fel_open_idx"), statements[2].second)
        for (text in listOf(statements[3].second, rejectedByIndex)) {
            assertTrue(text.contains("sale_date_idx") && ms(text) < BUDGET_MS * RULE_3_SHARE, text)
        }
        assertTrue(statements[4].second.contains("cash_session_review_idx"), statements[4].second)
        assertTrue(statements[8].second.contains("cash_session_review_idx"), statements[8].second)
        // The budget of a whole request, asserted where the UC sets it: UC-REP-003 at a month, UC-REP-004 and UC-REP-006 without
        // the received DTEs' read (recorded with it), UC-REP-005 recorded (UC-REP-002's year read, accepted by the user 2026-11-30).
        // Inicio's whole year to today (about 76 ms, slice 18b stage 3's year and month) is recorded, not asserted: the user accepted
        // it on 2026-12-09, as the boards' year views on 2026-12-08.
        requests
            .filter { (title, _) ->
                title.startsWith("UC-REP-003 the last month") ||
                    title.startsWith("UC-INV-007 the comparison") ||
                    title.endsWith("without the DTE codes")
            }.forEach { (title, ms) -> assertTrue(ms[1] < BUDGET_MS, "$title: $ms") }
        assertTrue(ms(stockBefore) > 0)
        salesBook.forEach { text ->
            // No JIT: the summary's estimate once crossed jit_inline_above_cost (a sublink costed for every booked sale) and 217 of
            // its 227 ms were compilation, as V20261207150300's test asserts for the book items.
            val indexed = text.contains("sale_book_date_idx") && !text.contains("Seq Scan on sale ")
            assertTrue(indexed && !text.contains("JIT:") && ms(text) < BUDGET_MS, text)
        }
    }

    @Autowired private lateinit var monthly: MonthlyResultsService

    /**
     * UseCase-REP.md, "Slice 11b: what the monthly results read": UC-REP-007 on 11a-1's busy tenant ([RepVolume], 720 000 lines) at a
     * mid-December date (eleven whole months of stored balances and December's lines to the date, the most a request reads) and at
     * December 31 (twelve months of stored balances, no line). The service timed whole, warm, [RUNS] runs; the budget of 60 ms
     * asserted on the median, as UC-REP-003's. The two statements it runs are planned. Written to `build/monthly-plans.txt`.
     */
    @Test
    fun `the monthly results at three years of a busy tenant`() {
        clock.setTo(java.time.Instant.parse("2026-12-31T18:00:00Z"))
        val today = LocalDate.parse("2026-12-31")
        val midDecember = LocalDate.parse("2026-12-15")
        val busy = TestTenants.create()
        val dims = RepVolume.load(busy, YEARS, PER_YEAR, INVOICES)
        repeat(SMALL_TENANTS) { LedgerSeed.openYear(TestTenants.create(), YEARS.last()) }
        val report = StringBuilder("-- ${dims.lines} lines\n\n")
        val oneMonth =
            plan(
                busy,
                "UC-REP-007, the stored balances of one month (FinData.balances(2026, 11, 11))",
                """
                SELECT a.id, a.code,
                  coalesce(sum(b.debit) FILTER (WHERE p.year < :year), 0),
                  coalesce(sum(b.debit) FILTER (WHERE p.year = :year AND p.month >= :from), 0)
                FROM account_period_balance b
                JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id
                JOIN account a ON a.tenant_id = b.tenant_id AND a.id = b.account_id
                WHERE b.tenant_id = :tenant AND (p.year < :year OR (p.year = :year AND p.month <= :to))
                GROUP BY a.id, a.code ORDER BY a.code
                """.trimIndent(),
                report,
                "year" to 2026,
                "from" to 11,
                "to" to 11,
            )
        val lines =
            plan(
                busy,
                "UC-REP-007, December's lines to the 15th (FinData.monthLines)",
                FinData.MONTH_LINES_SQL,
                report,
                "year" to 2026,
                "month" to 12,
                "first" to LocalDate.parse("2026-12-01"),
                "asOf" to midDecember,
            )
        val requests =
            listOf(
                "UC-REP-007 at 2026-12-15 (11 whole months + December's lines)" to
                    timed(busy) { monthly.monthlyResults(midDecember, today, true) },
                "UC-REP-007 at 2026-12-31 (12 whole months)" to timed(busy) { monthly.monthlyResults(today, today, true) },
            )
        report.append("-- Whole requests (service, warm, $RUNS runs: min / median / max ms)\n")
        requests.forEach { (title, ms) -> report.append("--   $title: ${ms.joinToString(" / ") { "%.1f".format(it) }}\n") }
        File("build").mkdirs()
        File("build/monthly-plans.txt").writeText(report.toString())

        assertTrue(ms(oneMonth) < BUDGET_MS, oneMonth)
        assertTrue(lines.contains("journal_entry_line_account_book_idx") && ms(lines) < BUDGET_MS, lines)
        requests.forEach { (title, ms) -> assertTrue(ms[1] < BUDGET_MS, "$title: $ms") }
    }

    @Autowired private lateinit var budgetExecution: BudgetExecutionService

    @Autowired private lateinit var budgetReads: BudgetReads

    /** `VACUUM (ANALYZE)` of the tables the volume tests read, outside a transaction (a bulk load leaves their statistics stale). */
    private fun vacuumAnalyze() {
        PostgresTestContainer.ownerConnection().use { connection ->
            connection.createStatement().use { st ->
                listOf("journal_entry_line", "journal_entry", "accounting_period", "account").forEach { st.execute("VACUUM (ANALYZE) $it") }
            }
        }
    }

    /**
     * UseCase-REP.md, "Volume plan": UC-REP-016 on 11a-1's busy tenant ([RepVolume], 720 000 lines) with a 2026 budget in force and its
     * original, each one cell per posting account of families 1 to 6 times three cost centres times three business lines (written
     * through the guards' valid path, `BudgetSeed`). The year by cell (`CELLS`, families 1 to 6) is measured against the list budget
     * of 60 ms on the median with no new index, then the same requests with the parked `journal_entry_line_result_idx` created for
     * the measurement and dropped after (ADR-0029, point 4: a miss goes to the user, `pending.md`; the index is not applied here):
     * recorded with `GROUPS`, `ALERTS` and the two years of `HISTORY`, and UC-REP-007 and the board with their budget. Held to
     * [PLAN_CEILING_MS] (the verdict on the 60 ms is the user's).
     * The services timed whole, warm, [RUNS] runs. Written to `build/budget-execution-plans.txt`.
     */
    @Test
    fun `the budget by cell against the actual at three years of a busy tenant`() {
        clock.setTo(java.time.Instant.parse("2026-12-31T18:00:00Z"))
        val today = LocalDate.parse("2026-12-31")
        val busy = TestTenants.create()
        val dims = RepVolume.load(busy, YEARS, PER_YEAR, INVOICES)
        repeat(SMALL_TENANTS) { LedgerSeed.openYear(TestTenants.create(), YEARS.last()) }
        val accounts = TestTenants.query(busy, "SELECT id FROM account WHERE role = 'POSTING' ORDER BY code").map { it["id"] as UUID }
        val centres = TestTenants.query(busy, "SELECT id FROM cost_center ORDER BY code LIMIT 3").map { it["id"] as UUID }
        val lines = TestTenants.query(busy, "SELECT id FROM business_line ORDER BY code LIMIT 3").map { it["id"] as UUID }
        val cells = accounts.flatMap { a -> centres.flatMap { c -> lines.map { l -> BudgetSeed.Cell(a, c, l) } } }
        BudgetSeed.approvedCells(busy, 2026, cells.associateWith { BudgetSeed.flat(1_000) })
        BudgetSeed.approvedCells(busy, 2026, cells.associateWith { BudgetSeed.flat(1_100) })
        // The bulk load leaves the planner's statistics stale (it estimated 240 000 groups for 33 924): measured after a VACUUM ANALYZE.
        vacuumAnalyze()
        val report = StringBuilder("-- ${dims.lines} lines; a version in force and its original of ${cells.size} cells each\n\n")
        val versions =
            plan(
                busy,
                "UC-REP-016, the year's approved versions (BudgetReads.APPROVED_VERSIONS_SQL)",
                BudgetReads.APPROVED_VERSIONS_SQL,
                report,
                "year" to 2026,
            )
        val account =
            plan(
                busy,
                "UC-REP-016, the account of accountId (BudgetReads.RESULT_ACCOUNT_SQL)",
                BudgetReads.RESULT_ACCOUNT_SQL,
                report,
                "id" to accounts.first(),
            )
        val periods2026 =
            TestTenants.query(busy, "SELECT id FROM accounting_period WHERE year = 2026 ORDER BY month").map { it["id"] as UUID }
        val periodsParam = "periods" to SqlArrayValue("uuid", *periods2026.toTypedArray())
        val tableQuery = "SELECT reltuples::bigint AS n FROM pg_class WHERE relname = 'journal_entry_line'"
        val tableLines = TestTenants.query(busy, tableQuery).single()["n"]
        report.append("-- journal_entry_line holds about $tableLines lines in this run, the busy tenant's ${dims.lines}\n\n")

        // The statement as it was before slice B2 (the year only through a hash join with accounting_period), the statement as built
        // (the period ids first) at the default work_mem (4 MB) and at the 16 MB `cells` sets, in one run so the table is the same.
        fun statements(label: String): List<Pair<String, String>> =
            listOf(
                "before: the join with accounting_period, 4MB" to
                    planWith(
                        busy,
                        "UC-REP-016, the year by cell, before B2 ($label)",
                        OLD_CELLS_SQL,
                        report,
                        emptyList(),
                        "year" to 2026,
                        "from" to 1,
                        "to" to 12,
                    ),
                "A: the period ids first, 4MB" to
                    planWith(
                        busy,
                        "UC-REP-016, the year by cell (DimensionActuals.CELLS_SQL), 4MB ($label)",
                        DimensionActuals.CELLS_SQL.replace("/*filter*/", ""),
                        report,
                        emptyList(),
                        periodsParam,
                    ),
                "A: the period ids first, 16MB (as built)" to
                    planWith(
                        busy,
                        "UC-REP-016, the year by cell (DimensionActuals.CELLS_SQL), 16MB ($label)",
                        DimensionActuals.CELLS_SQL.replace("/*filter*/", ""),
                        report,
                        listOf("SET LOCAL work_mem = '16MB'"),
                        periodsParam,
                    ),
            )

        val withoutIndexStatements = statements("without the parked index")
        val actual = withoutIndexStatements[1].second

        // CREATE STATISTICS (ndistinct) on the grouping columns, at the default work_mem (created as owner, dropped after).
        fun owner(vararg sql: String) = TestTenants.asOwner(busy) { c -> c.createStatement().use { st -> sql.forEach { st.execute(it) } } }
        owner(
            "CREATE STATISTICS journal_entry_line_cells_st (ndistinct) ON period_id, account_id, cost_center_id, business_line_id " +
                "FROM journal_entry_line",
            "ANALYZE journal_entry_line",
        )
        val withStatistics =
            try {
                planWith(
                    busy,
                    "UC-REP-016, the year by cell, 4MB, with CREATE STATISTICS (ndistinct)",
                    DimensionActuals.CELLS_SQL.replace("/*filter*/", ""),
                    report,
                    emptyList(),
                    periodsParam,
                )
            } finally {
                owner("DROP STATISTICS journal_entry_line_cells_st", "ANALYZE journal_entry_line")
            }

        fun requests() =
            listOf(
                "UC-REP-016 CELLS, the year, families 1 to 6" to
                    timed(busy) { budgetExecution.execution(2026, 1, 12, BudgetView.CELLS, BudgetExecutionFilter.NO_FILTER) },
                "UC-REP-016 GROUPS, the year" to
                    timed(busy) { budgetExecution.execution(2026, 1, 12, BudgetView.GROUPS, BudgetExecutionFilter.NO_FILTER) },
                "UC-REP-016 ALERTS, the year" to
                    timed(busy) { budgetExecution.execution(2026, 1, 12, BudgetView.ALERTS, BudgetExecutionFilter.NO_FILTER) },
                "UC-REP-016 HISTORY, 2026 beside 2025 (recorded)" to
                    timed(busy) { budgetExecution.execution(2026, 1, 12, BudgetView.HISTORY, BudgetExecutionFilter.NO_FILTER) },
                "UC-REP-016 CELLS, one account" to
                    timed(busy) {
                        budgetExecution.execution(
                            2026,
                            1,
                            12,
                            BudgetView.CELLS,
                            BudgetExecutionFilter(null, accounts.first(), null, false, null, false),
                        )
                    },
            )

        val without = requests()
        var indexStatements: List<Pair<String, String>> = emptyList()
        val withIndex =
            try {
                TestTenants.asOwner(busy) {
                    it.createStatement().use { st ->
                        st.execute(
                            "CREATE INDEX journal_entry_line_result_idx ON journal_entry_line " +
                                "(tenant_id, period_id, account_id, cost_center_id, business_line_id) INCLUDE (debit, credit, closing)",
                        )
                        st.execute("ANALYZE journal_entry_line")
                    }
                }
                indexStatements = statements("with the parked index")
                requests()
            } finally {
                TestTenants.asOwner(busy) {
                    it.createStatement().use { st ->
                        st.execute("DROP INDEX IF EXISTS journal_entry_line_result_idx")
                    }
                }
            }
        // Where the request's time goes besides the actual (recorded): the version in force, the original, the books of the year.
        val parts =
            listOf(
                "the version in force (BudgetReads.cells)" to
                    timed(busy) { budgetReads.approved(2026).inForce?.let(budgetReads::cells) },
                "the original per cell (BudgetReads.originalCells)" to timed(busy) { budgetReads.originalCells(2026) },
                "the year's actual, families 1 to 6 (DimensionActuals.cells)" to
                    timed(busy) { actuals.cells(2026, 1, 12, setOf("ASSET", "LIABILITY", "EQUITY", "INCOME", "COST", "EXPENSE")) },
            )
        val recorded =
            listOf(
                "UC-REP-007 at 2026-12-15 with the budget" to
                    timed(busy) { monthly.monthlyResults(LocalDate.parse("2026-12-15"), today, true) },
                "UC-REP-005 2026 with the budget tile (recorded)" to
                    timed(busy) { boards.board(BoardRange.of(2026, null, today), today, true) },
            )
        report.append("-- The statement alone (ms, without / with the parked index)\n")
        withoutIndexStatements.zip(indexStatements).forEach { (without, with) ->
            report.append("--   ${without.first}: ${ms(without.second)} / ${ms(with.second)}\n")
        }
        report.append("--   A, 4MB, with CREATE STATISTICS (ndistinct): ${ms(withStatistics)}\n")
        report.append("-- Whole requests (service, warm, $RUNS runs: min / median / max ms), without the parked index\n")
        without.forEach { (title, ms) -> report.append("--   $title: ${ms.joinToString(" / ") { "%.1f".format(it) }}\n") }
        report.append(
            "-- The same with journal_entry_line_result_idx (tenant_id, period_id, account_id, cost_center_id, business_line_id) " +
                "INCLUDE (debit, credit, closing), recorded\n",
        )
        withIndex.forEach { (title, ms) -> report.append("--   $title: ${ms.joinToString(" / ") { "%.1f".format(it) }}\n") }
        report.append("-- The parts of the request (without the parked index)\n")
        parts.forEach { (title, ms) -> report.append("--   $title: ${ms.joinToString(" / ") { "%.1f".format(it) }}\n") }
        report.append("-- Other readers of the budget\n")
        recorded.forEach { (title, ms) -> report.append("--   $title: ${ms.joinToString(" / ") { "%.1f".format(it) }}\n") }
        File("build").mkdirs()
        File("build/budget-execution-plans.txt").writeText(report.toString())

        assertTrue(versions.contains("budget_version_year_number_uq") && ms(versions) < BUDGET_MS, versions)
        assertTrue(
            (account.contains("account_tenant_id_uq") || account.contains("account_pkey")) && ms(account) < BUDGET_MS,
            account,
        )
        // ADR-0029, point 4 (`pending.md`): the 60 ms of the year by cell was measured at 2026-12-14 and missed, 256 ms for the
        // statement, 268 ms for the request without the parked index and 160 ms with it; whether to apply it is the user's, so the
        // test records the figures and holds them to the ceiling of the other recorded reads.
        assertTrue(ms(actual) < PLAN_CEILING_MS, actual)
        (without + withIndex).forEach { (title, ms) -> assertTrue(ms[1] < PLAN_CEILING_MS, "$title: $ms") }
    }

    @Autowired private lateinit var matrices: BusinessLineMatrixService

    @Autowired private lateinit var panels: PanelService

    @Autowired private lateinit var managements: ManagementService

    /**
     * Slice 18b (UseCase-REP.md, "Slice 18b: what the boards read"): the boards on the busy tenant of the dashboards' test ([RepVolume]
     * and [DashVolume]), the clock at 2026-11-17. The statements 18b adds are planned (the matrix's lines for a year and a month, the
     * cash accounts, the Panel's counts) and the three requests timed whole, warm, over the year to date and over the current month.
     * The month's statements are asserted within the budget; the year's lines and the whole requests are recorded, as UC-REP-002's year
     * read (accepted by the user 2026-11-30), which the matrix's year read repeats. Written to `build/boards-plans.txt`.
     */
    @Test
    fun `the boards at three years of a busy tenant`() {
        clock.setTo(java.time.Instant.parse("2026-11-17T18:00:00Z"))
        val today = LocalDate.parse("2026-11-17")
        val busy = TestTenants.create()
        val dims = RepVolume.load(busy, YEARS, PER_YEAR, INVOICES)
        DashVolume.load(busy, today)
        repeat(SMALL_TENANTS) { LedgerSeed.openYear(TestTenants.create(), YEARS.last()) }
        val report = StringBuilder("-- ${dims.lines} lines, ${dims.invoices} invoices; DashVolume as the dashboards' test\n\n")
        val year = BoardRange.of(2026, null, today)
        val month = BoardRange.of(2026, 11, today)

        fun range(r: BoardRange) = arrayOf<Pair<String, Any?>>("first" to r.from, "last" to r.to)
        val yearLines =
            plan(busy, "UC-REP-018, the matrix's lines, the year to date", BusinessLineMatrixService.LINES_SQL, report, *range(year))
        val monthLines = plan(busy, "UC-REP-018, the matrix's lines, a month", BusinessLineMatrixService.LINES_SQL, report, *range(month))
        val statements =
            listOf(
                "UC-REP-018, the business lines" to plan(busy, "Business lines", BusinessLineMatrixService.BUSINESS_LINES_SQL, report),
                "UC-REP-008/009, the cash accounts (all of 111)" to plan(busy, "Cash accounts", CashAccounts.SQL, report),
                "UC-REP-008, the stock's value at today" to plan(busy, "Stock value", DashboardService.STOCK_VALUE_SQL, report),
                "UC-REP-008, the entries of a month" to
                    plan(busy, "Entries", PanelService.ENTRIES_SQL, report, "from" to month.from, "to" to month.to),
                "UC-REP-008, the entries of the year" to
                    plan(busy, "Entries, year", PanelService.ENTRIES_SQL, report, "from" to year.from, "to" to year.to),
                "UC-REP-008, the invoices of a month" to
                    plan(busy, "Invoices", PanelService.INVOICES_SQL, report, "from" to month.from, "to" to month.to),
                "UC-REP-008, the stock alerts" to plan(busy, "Stock alerts", PanelService.STOCK_ALERTS_SQL, report),
            )
        // Recorded, not asserted: the year's sales EMITIDA, every row of the year read for its status (69-76 ms on a machine at a load
        // average of about 30, 2026-12-08; db-reviewer: a partial index `sale (tenant_id, sale_date) WHERE status = 'EMITIDA'` would
        // make it index-only, left to the user since slice 18b adds no schema).
        val invoicesOfTheYear =
            plan(busy, "Invoices, year (recorded)", PanelService.INVOICES_SQL, report, "from" to year.from, "to" to year.to)

        // The audit log at volume: 360 000 events over the three years, one in ten a WARNING and one in two hundred CRITICAL (the
        // critical events' count reads `audit_event_tenant_notable_idx`, every event not INFO; db-reviewer 2026-12-08).
        TestTenants.asOwner(busy) { connection ->
            connection.createStatement().use {
                it.execute(
                    "INSERT INTO audit_event (tenant_id, occurred_at, actor_type, action, entity_type, severity) " +
                        "SELECT '$busy', timestamptz '2024-01-01 06:00+00' + (g * interval '263 seconds'), 'SYSTEM', 'test.volume', " +
                        "'test', CASE WHEN g % 200 = 0 THEN 'CRITICAL' WHEN g % 10 = 0 THEN 'WARNING' ELSE 'INFO' END " +
                        "FROM generate_series(1, $AUDIT_EVENTS) g",
                )
                it.execute("ANALYZE audit_event")
            }
        }
        val criticalBounds =
            { r: BoardRange ->
                arrayOf<Pair<String, Any?>>(
                    "from" to r.from.atStartOfDay(GUATEMALA).toOffsetDateTime(),
                    "to" to
                        r.to
                            .plusDays(1)
                            .atStartOfDay(GUATEMALA)
                            .toOffsetDateTime(),
                )
            }
        val critical =
            listOf(
                "UC-REP-008, the critical events of a month (audit's statement)" to
                    plan(busy, "Critical events", AUDIT_CRITICAL_SQL, report, *criticalBounds(month)),
                "UC-REP-008, the critical events of the year (audit's statement)" to
                    plan(busy, "Critical events, year", AUDIT_CRITICAL_SQL, report, *criticalBounds(year)),
            )

        val all = PERMISSION_CODES + setOf("journal.read", "audit.read")

        fun session() = CurrentSession(busy, UUID.randomUUID(), UUID.randomUUID(), all)
        val requests =
            listOf(
                "UC-REP-008 the year to date" to timed(busy) { panels.panel(year, today, session()) },
                "UC-REP-008 the current month" to timed(busy) { panels.panel(month, today, session()) },
                "UC-REP-008 last month" to timed(busy) { panels.panel(BoardRange.of(2026, 10, today), today, session()) },
                "UC-REP-009 the year to date" to timed(busy) { managements.management(year, today, session()) },
                "UC-REP-009 the current month" to timed(busy) { managements.management(month, today, session()) },
                "UC-REP-018 the year to date" to timed(busy) { matrices.matrix(year, false) },
                "UC-REP-018 the year to date with the accounts" to timed(busy) { matrices.matrix(year, true) },
                "UC-REP-018 the current month" to timed(busy) { matrices.matrix(month, false) },
            )
        report.append("-- Whole requests (service, warm, $RUNS runs: min / median / max ms)\n")
        requests.forEach { (title, ms) -> report.append("--   $title: ${ms.joinToString(" / ") { "%.1f".format(it) }}\n") }
        File("build").mkdirs()
        File("build/boards-plans.txt").writeText(report.toString())

        assertTrue(ms(monthLines) < BUDGET_MS, monthLines)
        assertTrue(ms(yearLines) > 0 && ms(invoicesOfTheYear) > 0)
        (statements + critical).forEach { (title, text) -> assertTrue(ms(text) < BUDGET_MS, "$title\n$text") }
    }

    @Autowired private lateinit var statements: StatementService

    @Autowired private lateinit var ledgerBook: GeneralLedgerBookService

    @Autowired private lateinit var actuals: DimensionActuals

    @Autowired private lateinit var books: BookService

    /**
     * Slice 18a (UseCase-FIN.md, "Entities"): the trial balance on any dates and the statements' comparative, on the busy tenant of
     * the first test with its heavy day. The stored part of `FinData.balancesBetween`, each cut month's lines (both ends cut, the
     * worst case: two months read from the lines, one of them the heavy day's), and the line counts of a comparative; the whole
     * requests timed; and the general ledger of every account (UC-FIN-010): its pages' lines, from the start, in the middle of the
     * year, inside the heavy day and over every other account at once, its stored line counts, and its pages timed. Written to
     * `build/fin-18a-plans.txt`.
     */
    @Test
    fun `the trial balance on any dates, the comparatives and the general ledger of every account at three years of a busy tenant`() {
        val busy = TestTenants.create()
        val accounts = LedgerSeed.volume(busy, YEARS, PER_YEAR, COMMON)
        LedgerSeed.heavyDay(busy, HEAVY_DAY, HEAVY, HEAVY_FIRST, debit = accounts.rare, credit = accounts.sometimes)
        repeat(SMALL_TENANTS) { LedgerSeed.openYear(TestTenants.create(), YEARS.last()) }
        val report = StringBuilder()
        val from = LocalDate.parse("2026-03-10")
        val to = LocalDate.parse("2026-09-20")
        val stored =
            plan(
                busy,
                "FinData.balancesBetween, the stored part (10 March to 20 September)",
                FinData.BALANCES_BETWEEN_SQL,
                report,
                "year" to 2026,
                "from" to 3,
                "to" to 9,
                "wholeFrom" to 4,
                "wholeTo" to 8,
            )
        val cutMonths =
            listOf(
                plan(
                    busy,
                    "FinData.balancesBetween, March's lines cut at the 10th",
                    FinData.CUT_MONTH_LINES_SQL,
                    report,
                    "year" to 2026,
                    "month" to 3,
                    "first" to LocalDate.parse("2026-03-01"),
                    "last" to LocalDate.parse("2026-03-31"),
                    "from" to from,
                ),
                plan(
                    busy,
                    "FinData.balancesBetween, September's lines to the 20th (with the heavy day's $HEAVY lines)",
                    FinData.CUT_MONTH_LINES_SQL,
                    report,
                    "year" to 2026,
                    "month" to 9,
                    "first" to LocalDate.parse("2026-09-01"),
                    "last" to to,
                    "from" to from,
                ),
            )
        val hasLines =
            plan(
                busy,
                "FinData.hasLines, a year with lines",
                FinData.HAS_LINES_SQL,
                report,
                "fromYear" to 2025,
                "fromMonth" to 1,
                "toYear" to 2025,
                "toMonth" to 12,
            )
        val noLines =
            plan(
                busy,
                "FinData.hasLines, a year without lines (every period read)",
                FinData.HAS_LINES_SQL,
                report,
                "fromYear" to 2020,
                "fromMonth" to 1,
                "toYear" to 2020,
                "toMonth" to 12,
            )
        val thisYear = java.time.YearMonth.parse("2026-01") to java.time.YearMonth.parse("2026-11")
        val requests =
            listOf(
                "UC-FIN-001, 10 March to 20 September (two cut months)" to
                    timed(busy) { statements.trialBalance(from, to, 6) },
                "UC-FIN-001, the year (whole months)" to
                    timed(busy) { statements.trialBalance(LocalDate.parse("2026-01-01"), LocalDate.parse("2026-12-31"), 6) },
                "UC-FIN-004, January to November with 2025's" to
                    timed(busy) {
                        statements.incomeStatement(
                            thisYear.first,
                            thisYear.second,
                            java.time.YearMonth.parse("2025-01") to java.time.YearMonth.parse("2025-11"),
                        )
                    },
                "UC-FIN-005, November with December 2025" to
                    timed(busy) {
                        statements.balanceSheet(java.time.YearMonth.parse("2026-11"), 6, java.time.YearMonth.parse("2025-12"))
                    },
            )
        // UC-FIN-010, the general ledger of every account: the page's lines, one range of the index per account from its key.
        val seq = { number: String ->
            TestTenants.query(busy, "SELECT posting_seq FROM journal_entry WHERE number = ?", number).single()["posting_seq"] as Long
        }
        val bookFrom = LocalDate.parse("2026-01-01")
        val bookTo = LocalDate.parse("2026-12-31")

        fun bookLines(
            title: String,
            accounts: List<UUID>,
            limit: Int,
            after: Triple<LocalDate, Long, Int>?,
        ) = plan(
            busy,
            "UC-FIN-010, $title",
            GeneralLedgerBookService.LINES_SQL,
            report,
            "from" to bookFrom,
            "to" to bookTo,
            "accounts" to SqlArrayValue("uuid", *accounts.toTypedArray()),
            "limits" to SqlArrayValue("int4", *accounts.map { limit + 1 }.toTypedArray()),
            "afterDates" to SqlArrayValue("text", *accounts.map { (after?.first ?: bookFrom.minusDays(1)).toString() }.toTypedArray()),
            "afterSeqs" to SqlArrayValue("int8", *accounts.map { after?.second ?: 0L }.toTypedArray()),
            "afterLines" to SqlArrayValue("int4", *accounts.map { after?.third ?: 0 }.toTypedArray()),
        )
        val bookPages =
            listOf(
                bookLines("the first page of the account on every entry", listOf(accounts.frequent), 100, null),
                bookLines(
                    "a page in the middle of the year of the account on every entry",
                    listOf(accounts.frequent),
                    100,
                    Triple(LocalDate.parse("2026-07-01"), seq("DI-2026-300000"), 2),
                ),
                bookLines(
                    "a page inside the day of $HEAVY lines",
                    listOf(accounts.rare),
                    100,
                    Triple(LocalDate.parse(HEAVY_DAY), seq("DI-2026-${HEAVY_FIRST + HEAVY / 2}"), 1),
                ),
                bookLines("a page of every other account, 2 lines each", accounts.posting - accounts.frequent, 2, null),
            )
        val bookCounts =
            plan(
                busy,
                "UC-FIN-010, the stored line counts of the year's months",
                GeneralLedgerBookService.LINE_COUNTS_SQL,
                report,
                "year" to 2026,
                "fromMonth" to 1,
                "toMonth" to 12,
            )
        // The CSV: its bounded count over every account for the year (past the limit), and its read of two months under the limit.
        val csvCount =
            plan(
                busy,
                "UC-FIN-010, the CSV's count of the year's lines of every account, stopped at the limit",
                GeneralLedgerBookService.COUNT_SQL,
                report,
                "accounts" to SqlArrayValue("uuid", *accounts.posting.toTypedArray()),
                "from" to bookFrom,
                "to" to bookTo,
                "limit" to CSV_LIMIT + 1,
            )
        val march = LocalDate.parse("2026-03-01")
        val april = LocalDate.parse("2026-04-30")
        val csvLines = timed(busy) { ledgerBook.all(march, april, null, null).sumOf { it.lines.size } }
        val csvLineCount =
            tenantTransaction.execute(busy) { ledgerBook.all(march, april, null, null).sumOf { it.lines.size } }
        var firstPage: GeneralLedgerBookResponse? = null
        val bookRequests =
            listOf(
                "UC-FIN-010, the year's first page (100 lines)" to
                    timed(busy) { ledgerBook.page(bookFrom, bookTo, null, null, null, 100).also { firstPage = it } },
                "UC-FIN-010, the year's second page (the first account goes on)" to
                    timed(busy) { ledgerBook.page(bookFrom, bookTo, null, null, firstPage!!.page.nextCursor, 100) },
                "UC-FIN-010, the first page from 10 March to 20 September (two cut months)" to
                    timed(busy) { ledgerBook.page(from, to, null, null, null, 100) },
            )
        report.append("-- Whole requests (service, warm, $RUNS runs: min / median / max ms)\n")
        report.append("--   UC-FIN-010, the CSV's read of March and April ($csvLineCount lines): ")
        report.append("${csvLines.joinToString(" / ") { "%.1f".format(it) }}\n")
        (requests + bookRequests).forEach { (title, ms) -> report.append("--   $title: ${ms.joinToString(" / ") { "%.1f".format(it) }}\n") }
        File("build").mkdirs()
        File("build/fin-18a-plans.txt").writeText(report.toString())

        for (page in bookPages) {
            assertTrue(page.contains("journal_entry_line_account_book_idx") && !page.contains("Seq Scan on journal_entry_line"), page)
            assertTrue(ms(page) < PAGE_BUDGET_MS, page)
        }
        assertTrue(ms(bookCounts) < PAGE_BUDGET_MS, bookCounts)
        assertTrue(
            csvCount.contains("journal_entry_line_account_book_idx") &&
                !csvCount.contains("Seq Scan on journal") &&
                !csvCount.contains("Bitmap"),
            csvCount,
        )
        assertTrue(ms(csvCount) < BUDGET_MS, csvCount)
        assertTrue(csvLineCount < CSV_LIMIT, "the two months are under the CSV's limit: $csvLineCount")
        bookRequests.forEach { (title, ms) -> assertTrue(ms[1] < BUDGET_MS, "$title: $ms") }

        assertTrue(ms(stored) < BUDGET_MS && !stored.contains("Seq Scan on journal"), stored)
        for (lines in cutMonths) {
            assertTrue(lines.contains("journal_entry_line_account_book_idx") && !lines.contains("Seq Scan on journal"), lines)
            assertTrue(ms(lines) < BUDGET_MS, lines)
        }
        assertTrue(ms(hasLines) < PAGE_BUDGET_MS, hasLines)
        assertTrue(ms(noLines) < PAGE_BUDGET_MS, noLines)
        requests.forEach { (title, ms) -> assertTrue(ms[1] < BUDGET_MS, "$title: $ms") }
    }

    @Autowired private lateinit var cashFlow: CashFlowService

    /**
     * Slice 18e (UseCase-FIN.md, UC-FIN-011 and UC-FIN-012, "Counts"): the cash-flow statement on a busy tenant of the books' test
     * ([LedgerSeed.volume], 720 000 lines), in two loads. In the first the frequent account that line 2 of every entry credits is the
     * chart's first posting account by id, which happens to be no cash account: about a tenth of the entries have a line on the
     * cash (the fourteen accounts under 111 are among the fifty common ones), the shape of a company that mostly sells on credit.
     * In the second it is the till, `111010101` (`frequentCode`): every entry has a line on the cash, the worst case. A map of four
     * rubros over the groups 11, 12, 21 and 22 in both. The statements of [CashFlowService] and the cash accounts' ([CashAccounts.SQL],
     * relocated from the dashboards' plans) are planned, and the requests timed whole, warm, [RUNS] runs: the year, one month and the
     * three kinds of movements page, each as the table of this test plans them and with sequential scans off, the plan of a table that
     * holds many tenants. Correctness is asserted for both (every month `balanced` against the stored balances). The budget is asserted
     * for the first load's month and pages with sequential scans off; the year's read, and everything of the second load, are recorded
     * (UseCase-FIN.md, "Counts": a stored sum is not the answer). Written to `build/cash-flow-plans.txt`.
     */
    @Test
    fun `the cash-flow statement at three years of a busy tenant`() {
        clock.setTo(java.time.Instant.parse("2026-12-31T18:00:00Z"))
        repeat(SMALL_TENANTS) { LedgerSeed.openYear(TestTenants.create(), YEARS.last()) }
        val report = StringBuilder()
        val cashPlan = StringBuilder()
        listOf(
            null to "a tenth of the entries have a line on the cash",
            "111010101" to "every entry has a line on the cash (the worst case)",
        ).forEachIndexed { index, (frequent, label) ->
            val busy = TestTenants.create()
            LedgerSeed.volume(busy, YEARS, PER_YEAR, COMMON, frequentCode = frequent)
            val cash =
                TestTenants.query(busy, "SELECT id FROM account WHERE code LIKE '111%' AND role = 'POSTING' ORDER BY code").map {
                    it["id"] as UUID
                }
            val rubros =
                mapOf(
                    "COBROS" to "OPERACION",
                    "ACTIVOS" to "INVERSION",
                    "PROVEEDORES" to "OPERACION",
                    "PRESTAMOS" to "FINANCIAMIENTO",
                )
            val mapped = mapOf("11" to "COBROS", "12" to "ACTIVOS", "21" to "PROVEEDORES", "22" to "PRESTAMOS")
            TestTenants.asOwner(busy) { connection ->
                connection.createStatement().use { statement ->
                    rubros.forEach { (code, activity) ->
                        statement.execute(
                            "INSERT INTO cash_flow_rubro (tenant_id, code, name, activity) " +
                                "VALUES ('$busy', '$code', 'Rubro $code', '$activity')",
                        )
                    }
                    mapped.forEach { (account, rubro) ->
                        statement.execute(
                            "INSERT INTO account_cash_flow_rubro (tenant_id, account_id, rubro_id) " +
                                "SELECT '$busy', a.id, r.id FROM account a " +
                                "JOIN cash_flow_rubro r ON r.tenant_id = a.tenant_id AND r.code = '$rubro' " +
                                "WHERE a.tenant_id = '$busy' AND a.code = '$account'",
                        )
                    }
                }
            }
            report.append("-- Load ${index + 1}: $label; ${cash.size} cash accounts, 720 000 lines\n\n")
            val array = SqlArrayValue("uuid", *cash.toTypedArray())
            val year =
                arrayOf<Pair<String, Any?>>(
                    "cash" to array,
                    "first" to LocalDate.parse("2026-01-01"),
                    "last" to LocalDate.parse("2026-12-31"),
                )
            val november =
                arrayOf<Pair<String, Any?>>(
                    "cash" to array,
                    "first" to LocalDate.parse("2026-11-01"),
                    "last" to LocalDate.parse("2026-11-30"),
                )
            if (index == 0) {
                cashPlan.append(plan(busy, "UC-FIN-011, the cash accounts (CashAccounts.SQL)", CashAccounts.SQL, report))
            }
            val stored =
                plan(
                    busy,
                    "UC-FIN-011, the cash accounts' stored nets up to December (STORED_NETS_SQL)",
                    CashFlowService.STORED_NETS_SQL,
                    report,
                    "cash" to array,
                    "year" to 2026,
                    "to" to 12,
                )
            val counterpartsYear =
                plan(
                    busy,
                    "UC-FIN-011, the counterpart lines of a year (COUNTERPARTS_SQL)",
                    CashFlowService.COUNTERPARTS_SQL,
                    report,
                    *year,
                )
            // The table of a real database holds many tenants, where a sequential scan of journal_entry is not the plan: measured with them off.
            withoutSeqScan = true
            val manyYear =
                plan(busy, "UC-FIN-011, a year, seq scans off (COUNTERPARTS_SQL)", CashFlowService.COUNTERPARTS_SQL, report, *year)
            val manyMonth =
                plan(busy, "UC-FIN-011, one month, seq scans off (COUNTERPARTS_SQL)", CashFlowService.COUNTERPARTS_SQL, report, *november)
            // The movements' statements (UC-FIN-012): a page of the operating figure, of "Sin clasificar" after a cursor, the figure's totals
            // and the counterpart lines of a page, in November, with the accounts the map takes as the operating ones.
            val operatingIds =
                SqlArrayValue(
                    "uuid",
                    *TestTenants
                        .query(
                            busy,
                            "SELECT id FROM account WHERE role = 'POSTING' AND (code LIKE '11%' OR code LIKE '21%') AND code NOT LIKE '111%'",
                        ).map { it["id"] as UUID }
                        .toTypedArray(),
                )
            val page = arrayOf<Pair<String, Any?>>("opening" to false, "limit" to 51, "ids" to operatingIds)
            val operatingBucket = CashFlowBucket("OPERACION", null, null)
            val unclassifiedBucket = CashFlowBucket(CashFlowService.SIN_CLASIFICAR, null, null)
            val firstEntries =
                SqlArrayValue(
                    "uuid",
                    *TestTenants
                        .query(
                            busy,
                            "SELECT id FROM journal_entry WHERE entry_date >= '2026-11-01' ORDER BY entry_date, posting_seq LIMIT 50",
                        ).map { it["id"] as UUID }
                        .toTypedArray(),
                )
            val entriesPlan =
                plan(
                    busy,
                    "UC-FIN-012, a page of the operating figure (ENTRIES_HEAD_SQL, seq scans off)",
                    CashFlowService.entriesSql(operatingBucket, false),
                    report,
                    *november,
                    *page,
                )
            plan(
                busy,
                "UC-FIN-012, a page of Sin clasificar after a cursor (ENTRIES_HEAD_SQL, seq scans off)",
                CashFlowService.entriesSql(unclassifiedBucket, true),
                report,
                *november,
                *page,
                "afterDate" to LocalDate.parse("2026-11-10"),
                "afterSeq" to 0L,
                "afterId" to UUID(0, 0),
            )
            val totalsPlan =
                plan(
                    busy,
                    "UC-FIN-012, the figure's totals (TOTALS_HEAD_SQL, seq scans off)",
                    CashFlowService.totalsSql(operatingBucket),
                    report,
                    *november,
                    "opening" to false,
                    "ids" to operatingIds,
                )
            val linesPlan =
                plan(
                    busy,
                    "UC-FIN-012, the counterpart lines of a page (COUNTERPART_LINES_SQL, seq scans off)",
                    CashFlowService.COUNTERPART_LINES_SQL,
                    report,
                    "cash" to array,
                    "entries" to firstEntries,
                    "limit" to 25_000,
                )
            withoutSeqScan = false

            val operating = CashFlowBucket("OPERACION", null, null)
            val unclassified = CashFlowBucket(CashFlowService.SIN_CLASIFICAR, null, null)
            val opening = CashFlowBucket(CashFlowService.SALDOS_APERTURA, null, null)

            /** [block] with sequential scans off, as the plan of a table that holds many tenants. */
            fun manyTenants(block: () -> Any?): () -> Any? =
                {
                    jdbc.sql("SET LOCAL enable_seqscan = off").update()
                    block()
                }

            val requests =
                listOf<Pair<String, () -> Any?>>(
                    "UC-FIN-011 January to December 2026" to { cashFlow.statement(2026, 1, 12) },
                    "UC-FIN-011 November 2026" to { cashFlow.statement(2026, 11, 11) },
                    "UC-FIN-012 November, operating, a page of 50" to { cashFlow.lines(2026, 11, operating, null, 50) },
                    "UC-FIN-012 November, Sin clasificar, a page of 50" to { cashFlow.lines(2026, 11, unclassified, null, 50) },
                    "UC-FIN-012 November, Saldos de apertura, a page of 50" to { cashFlow.lines(2026, 11, opening, null, 50) },
                )
            val asPlanned = requests.map { (title, block) -> title to timed(busy, block) }
            val many = requests.map { (title, block) -> title to timed(busy, manyTenants(block)) }
            report.append("-- Whole requests (service, warm, $RUNS runs: min / median / max ms)\n")
            asPlanned.forEach { (title, ms) -> report.append("--   $title: ${ms.joinToString(" / ") { "%.1f".format(it) }}\n") }
            report.append("-- The same with sequential scans off (the plan of a table with many tenants)\n")
            many.forEach { (title, ms) -> report.append("--   $title: ${ms.joinToString(" / ") { "%.1f".format(it) }}\n") }
            report.append("\n")

            val statement = tenantTransaction.execute(busy) { cashFlow.statement(2026, 1, 12) }
            assertTrue(statement.months.all { it.balanced }, "every month agrees with the stored balances")
            assertTrue(statement.totals.netChange != 0L)
            assertTrue(ms(stored) < BUDGET_MS, stored)
            assertTrue(counterpartsYear.contains("journal_entry_line_account_book_idx"), counterpartsYear)
            assertTrue(ms(manyYear) > 0)
            assertTrue(ms(linesPlan) < PAGE_BUDGET_MS, linesPlan)
            if (index == 0) {
                assertTrue(ms(manyMonth) < BUDGET_MS && manyMonth.contains("journal_entry_line_account_book_idx"), manyMonth)
                assertTrue(ms(entriesPlan) < BUDGET_MS && ms(totalsPlan) < BUDGET_MS, entriesPlan + totalsPlan)
                many.filter { it.first.contains("November") }.forEach { (title, ms) -> assertTrue(ms[1] < BUDGET_MS, "$title: $ms") }
            }
        }
        File("build").mkdirs()
        File("build/cash-flow-plans.txt").writeText(report.toString())
        assertTrue(ms(cashPlan.toString()) < PAGE_BUDGET_MS, cashPlan.toString())
    }

    private companion object {
        /** Slice 18b: the busy tenant's audit events, three years of about 330 a day. */
        const val AUDIT_EVENTS = 360_000

        val GUATEMALA: java.time.ZoneId = java.time.ZoneId.of("America/Guatemala")

        /** `audit`'s `JdbcAuditCounts.CRITICAL_SQL`, copied: it is internal to `audit`. Keep the two in step. */
        const val AUDIT_CRITICAL_SQL =
            "SELECT count(*) FROM audit_event WHERE tenant_id = :tenant AND severity <> 'INFO' AND severity = 'CRITICAL' " +
                "AND occurred_at >= :from AND occurred_at < :to"

        /**
         * Supplier invoices of the result-by-dimension tenant: three years of 5 000 ("a few thousand a year", UseCase-REP.md,
         * "Entities"), all dated in 2026 since the table refuses an earlier date: 1 250 a month, three times a month of the use case.
         */
        const val INVOICES = 15_000
        val YEARS = listOf(2024, 2025, 2026)
        const val PER_YEAR = 120_000
        const val COMMON = 50
        const val SMALL_TENANTS = 20

        /** One day on which one account takes this many lines (a till, a bank account). */
        const val HEAVY_DAY = "2026-09-15"
        const val HEAVY = 10_000
        const val HEAVY_FIRST = 500_001

        /** The statement of `DimensionActuals` before slice B2 of T-BUD, kept to measure against (the year only by a hash join). */
        const val OLD_CELLS_SQL =
            """
            SELECT l.account_id, l.cost_center_id, l.business_line_id, p.month,
              coalesce(sum(l.debit) FILTER (WHERE NOT l.closing), 0)::bigint AS debit,
              coalesce(sum(l.credit) FILTER (WHERE NOT l.closing), 0)::bigint AS credit,
              coalesce(sum(l.debit) FILTER (WHERE l.closing), 0)::bigint AS closing_debit,
              coalesce(sum(l.credit) FILTER (WHERE l.closing), 0)::bigint AS closing_credit
            FROM journal_entry_line l
            JOIN accounting_period p ON p.tenant_id = l.tenant_id AND p.id = l.period_id
            JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id
            WHERE l.tenant_id = :tenant AND p.year = :year AND p.month BETWEEN :from AND :to
            GROUP BY l.account_id, l.cost_center_id, l.business_line_id, p.month
            ORDER BY p.month, l.account_id, l.cost_center_id NULLS FIRST, l.business_line_id NULLS FIRST
            """

        /** The latency budget of a read (db/CLAUDE.md, "Counters"); a keyset page or a stored figure should take a fraction of it. */
        const val BUDGET_MS = 60.0

        /** A filtered year read is recorded, not held to [BUDGET_MS] (slice 18g); it must still stay under a second. */
        const val PLAN_CEILING_MS = 1000.0

        /** `bba.reports.csv-max-lines`' default. */
        const val CSV_LIMIT = 50_000
        const val RUNS = 5

        /** db/CLAUDE.md, "Counters", rule 3: an aggregate whose time passes a fifth of the budget is stored instead. */
        const val RULE_3_SHARE = 0.2

        /** Every code a gate of the dashboards names (UC-REP-003, UC-REP-004, UC-REP-006). */
        val PERMISSION_CODES: Set<String> =
            com.bbacore.reporting.rep.Part.entries
                .flatMap { it.all + it.anyOf }
                .toSet() + "purchase_order.approve_unlimited"
        const val PAGE_BUDGET_MS = 12.0
    }
}
