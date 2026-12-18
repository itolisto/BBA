package com.bbacore.reporting.fin

import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.testsupport.TestClient
import com.bbacore.testsupport.TestDimensions
import com.bbacore.testsupport.TestTenants
import com.bbacore.testsupport.TestUsers
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.LocalDate
import java.util.UUID

/**
 * BR-FIN-018 (slice F1-1): the actual by dimension, [DimensionActuals], over journal lines with and without each dimension, a void
 * on its own day, a void reversed in a later month (BR-JRN-019) and a year close with its void. The clock is at 2026-11-17 and
 * 2025 and 2026 are open (ReportApiTest); the closing is 2025's.
 */
class DimensionActualsTest : ReportApiTest() {
    @Autowired private lateinit var actuals: DimensionActuals

    @Autowired private lateinit var data: FinData

    @Autowired private lateinit var tenantTransaction: TenantTransaction

    private val perms =
        arrayOf("report.read", "journal.post", "journal.void", "journal.read", "year_close.post", "period.read", "period.close")

    private inner class Scene {
        val w = World(*perms)
        val approver: TestClient = other()
        val third: TestClient = other()
        val cc1 = TestDimensions.costCenter(w.tenant, "01")
        val cc2 = TestDimensions.costCenter(w.tenant, "02")
        val retail = TestDimensions.businessLine(w.tenant, "01")
        val services = TestDimensions.businessLine(w.tenant, "02")
        val branch = TestDimensions.branch(w.tenant, TestDimensions.region(w.tenant, "01"), "0101")

        init {
            TestTenants.asOwner(w.tenant) {
                it.createStatement().executeUpdate(
                    "INSERT INTO system_account (tenant_id, role, account_id) VALUES ('${w.tenant}', 'YEAR_RESULT', '${w.id(RESULT)}')",
                )
            }
        }

        private fun other(): TestClient = client().also { it.signIn(TestUsers.createUser(w.tenant, *perms).email) }

        /**
         * 2025: sales with a cost centre and a business line and a branch (March 5), with a business line only (March 6) and with
         * none (March 7, voided on its own day); a salary with a cost centre (April 5), with a cost centre and a business line
         * (April 6) and with none (April 7); a sale of May 10 voided with a reversal dated July 15.
         */
        fun lines() {
            w.result("2025-03-05", Line(SALES, credit = 100_000, branch = branch, costCenter = cc1, businessLine = retail))
            w.result("2025-03-06", Line(SALES, credit = 50_000, businessLine = services))
            val voided = w.result("2025-03-07", Line(SALES, credit = 20_000))
            w.result("2025-04-05", Line(SALARIES, debit = 40_000, costCenter = cc1))
            w.result("2025-04-06", Line(SALARIES, debit = 30_000, costCenter = cc2, businessLine = retail))
            w.result("2025-04-07", Line(SALARIES, debit = 5_000))
            val later = w.result("2025-05-10", Line(SALES, credit = 70_000, costCenter = cc1, businessLine = retail))
            w.void(voided)
            w.void(later, reversalDate = "2025-07-15")
        }

        fun close(): String {
            val id =
                w.client
                    .post("/api/v1/year-closes", """{"year":2025}""", mapOf("Idempotency-Key" to UUID.randomUUID().toString()))
                    .andExpect(status().isCreated)
                    .andReturn()
                    .response.contentAsString
                    .let { read<String>(it, "$.id") }
            approver
                .post("/api/v1/year-closes/$id/approve", null, mapOf("If-Match" to "\"1\""))
                .andExpect(status().isOk)
            return id
        }

        fun voidClose(id: String) {
            third
                .post("/api/v1/year-closes/$id/void", """{"reason":"Error"}""", mapOf("If-Match" to "\"2\""))
                .andExpect(status().isOk)
        }

        fun cells(
            families: Set<String>? = null,
            filter: DimensionFilter = DimensionFilter.NONE,
            tenant: UUID = w.tenant,
        ): List<DimensionCell> = tenantTransaction.execute(tenant) { actuals.cells(2025, 1, 12, families, filter) }

        /** `account_period_balance` of 2025 by month and account, as the stored four columns. */
        fun stored(): Map<Pair<Int, UUID>, List<Long>> =
            TestTenants
                .query(
                    w.tenant,
                    "SELECT p.month, b.account_id, b.debit, b.credit, b.closing_debit, b.closing_credit FROM account_period_balance b " +
                        "JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id WHERE p.year = 2025",
                ).associate {
                    ((it["month"] as Number).toInt() to it["account_id"] as UUID) to
                        listOf("debit", "credit", "closing_debit", "closing_credit").map { column -> (it[column] as Number).toLong() }
                }
    }

    private fun List<DimensionCell>.sums(): Map<Pair<Int, UUID>, List<Long>> =
        groupBy { it.month to it.accountId }.mapValues { (_, group) ->
            listOf(group.sumOf { it.debit }, group.sumOf { it.credit }, group.sumOf { it.closingDebit }, group.sumOf { it.closingCredit })
        }

    /** The operations' debit and credit by month and account: a month with only closing lines has none. */
    private fun operationsOf(cells: List<DimensionCell>) =
        cells.sums().mapValues { it.value.take(2) }.filterValues { it.any { amount -> amount != 0L } }

    @Test
    fun `BR-FIN-018 case 1 the cells of every account and month sum to the stored balance, a void and a later reversal included`() {
        val s = Scene()
        s.lines()

        val cells = s.cells()
        assertEquals(s.stored(), cells.sums(), "debit, credit and the two closing columns, account by account and month by month")
        assertTrue(cells.none { it.closingDebit != 0L || it.closingCredit != 0L }, "no closing before a closing entry")
        // The sale of May 10 and its reversal of July 15 are two cells of the same dimensions, in two months, netting to zero.
        val may = cells.single { it.month == 5 && it.accountId == s.w.id(SALES) }
        val july = cells.single { it.month == 7 && it.accountId == s.w.id(SALES) }
        assertEquals(70_000L, may.credit)
        assertEquals(70_000L, july.debit)
        assertEquals(s.cc1, may.costCenterId)
        assertEquals(s.cc1, july.costCenterId, "the reversal carries its original's dimensions (BR-JRN-013)")
        // A line with no value is its own cell, and so is each combination of the two dimensions.
        val march = cells.filter { it.month == 3 && it.accountId == s.w.id(SALES) }
        assertEquals(
            setOf(Triple(s.cc1, s.retail, 100_000L), Triple(null, s.services, 50_000L), Triple(null, null, 0L)),
            march.map { Triple(it.costCenterId, it.businessLineId, it.credit - it.debit) }.toSet(),
            "the unassigned cell of March holds a sale and its void: zero",
        )
    }

    @Test
    fun `BR-FIN-018 case 2 a year close and its void keep the cells equal to the stored balance, the closing columns apart`() {
        val s = Scene()
        s.lines()
        val operations = operationsOf(s.cells())
        val id = s.close()

        val closed = s.cells()
        assertEquals(s.stored(), closed.sums())
        assertEquals(
            operations,
            operationsOf(closed),
            "the closing lines never reach debit and credit (BR-FIN-015)",
        )
        val closing = closed.filter { it.closingDebit != 0L || it.closingCredit != 0L }
        assertTrue(closing.isNotEmpty(), "the closing entry's lines are the closing columns")
        assertTrue(closing.all { it.month == 12 }, "dated December 31")
        // A result account's closing line keeps the dimensions of its result lines; the year result account's has none.
        val salesCells = closing.filter { it.accountId == s.w.id(SALES) }
        assertEquals(setOf(s.cc1 to s.retail, null to s.services), salesCells.map { it.costCenterId to it.businessLineId }.toSet())
        val result = closing.single { it.accountId == s.w.id(RESULT) }
        assertEquals(null to null, result.costCenterId to result.businessLineId)

        s.voidClose(id)
        val voided = s.cells()
        assertEquals(s.stored(), voided.sums())
        assertEquals(operations, operationsOf(voided))
        assertEquals(
            closing.sumOf { it.closingDebit } * 2,
            voided.sumOf { it.closingDebit },
            "the void's lines are closing lines too (BR-JRN-020), so they add to the closing columns",
        )
        assertEquals(0, TestTenants.query(s.w.tenant, "SELECT * FROM account_period_balance_drift()").size)
    }

    @Test
    fun `BR-FIN-018 case 3 one cost centre's cells equal the filtered statements' sums and the filter cuts the grid`() {
        val s = Scene()
        s.lines()
        s.close()

        val all = s.cells()
        for ((name, filter) in listOf(
            "cost centre" to DimensionFilter(costCenterId = s.cc1),
            "business line" to DimensionFilter(businessLineId = s.retail),
        )) {
            val own = s.cells(filter = filter)
            val expected =
                all.filter {
                    if (filter.costCenterId !=
                        null
                    ) {
                        it.costCenterId == filter.costCenterId
                    } else {
                        it.businessLineId == filter.businessLineId
                    }
                }
            assertEquals(expected, own, "the $name filter keeps the cells of its value")
            val filtered =
                tenantTransaction.execute(s.w.tenant) { data.balancesBetween(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31), filter) }
            val fromBooks =
                filtered
                    .filter { it.range.debit != 0L || it.range.credit != 0L }
                    .associate { it.account.id to listOf(it.range.debit, it.range.credit) }
            val fromCells =
                own
                    .groupBy { it.accountId }
                    .mapValues { (_, group) -> listOf(group.sumOf { it.debit }, group.sumOf { it.credit }) }
                    .filterValues { it.any { amount -> amount != 0L } }
            assertEquals(fromBooks, fromCells, "FinData.balancesBetween for the $name, account by account")
        }
        // The filter never selects the cell with no value: "Sin asignar" is picked from the grid by the caller.
        assertTrue(s.cells(filter = DimensionFilter(costCenterId = s.cc1)).none { it.costCenterId == null })
        // A branch filter reads the line's branch, and a region its branches'.
        val byBranch = s.cells(filter = DimensionFilter(branchId = s.branch))
        assertEquals(listOf(s.w.id(SALES)), byBranch.map { it.accountId }.distinct(), "only the March 5 sale carries the branch")
    }

    @Test
    fun `BR-FIN-018 case 4 the months and the families narrow the grid`() {
        val s = Scene()
        s.lines()

        val all = s.cells()
        val result = s.cells(families = setOf("INCOME", "EXPENSE"))
        assertEquals(all.filter { it.accountId in setOf(s.w.id(SALES), s.w.id(SALARIES)) }, result)
        assertTrue(s.cells(families = emptySet()).isEmpty())
        val april = tenantTransaction.execute(s.w.tenant) { actuals.cells(2025, 4, 4) }
        assertEquals(all.filter { it.month == 4 }, april)
        assertEquals(
            all.filter {
                it.month in 3..5
            },
            tenantTransaction.execute(s.w.tenant) { actuals.cells(2025, 3, 5, null, DimensionFilter.NONE) },
        )
        assertEquals(all.sortedBy { it.month }.map { it.month }, all.map { it.month }, "ordered by month first")
        assertTrue(tenantTransaction.execute(s.w.tenant) { actuals.cells(2026, 1, 12) }.isEmpty(), "a year with no line has no cell")
    }

    @Test
    fun `BR-FIN-018 case 6 the scope keeps one account and the cells with no cost centre or no business line`() {
        val s = Scene()
        s.lines()
        val all = s.cells()

        fun scoped(
            scope: CellScope,
            filter: DimensionFilter = DimensionFilter.NONE,
        ) = tenantTransaction.execute(s.w.tenant) { actuals.cells(2025, 1, 12, null, filter, scope) }
        assertEquals(all.filter { it.accountId == s.w.id(SALARIES) }, scoped(CellScope(accountId = s.w.id(SALARIES))))
        assertEquals(all.filter { it.costCenterId == null }, scoped(CellScope(costCenterNone = true)))
        assertEquals(all.filter { it.businessLineId == null }, scoped(CellScope(businessLineNone = true)))
        assertEquals(
            all.filter { it.accountId == s.w.id(SALES) && it.costCenterId == null && it.businessLineId == s.services },
            scoped(CellScope(accountId = s.w.id(SALES), costCenterNone = true), DimensionFilter(businessLineId = s.services)),
            "a scope and a filter together",
        )
        assertTrue(scoped(CellScope(accountId = UUID.randomUUID())).isEmpty())
    }

    @Test
    fun `BR-FIN-018 case 5 another company sees none of the cells`() {
        val a = Scene()
        a.lines()
        val b = Scene()
        b.w.result("2025-03-05", Line(SALES, credit = 9_000, costCenter = b.cc1))

        val mine = b.cells()
        assertEquals(1, mine.count { it.accountId == b.w.id(SALES) })
        assertTrue(mine.all { it.accountId in b.w.accounts.values }, "only this company's accounts")
        assertTrue(mine.none { it.costCenterId == a.cc1 || it.businessLineId == a.retail })
        assertTrue(
            a.cells(tenant = b.w.tenant).all { it.accountId in b.w.accounts.values },
            "company A's request bound to B's tenant reads B's",
        )
        assertEquals(b.stored(), b.cells().sums())
    }

    private companion object {
        const val RESULT = "311040101"
    }
}
