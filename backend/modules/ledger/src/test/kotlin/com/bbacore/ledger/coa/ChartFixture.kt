package com.bbacore.ledger.coa

import com.bbacore.testsupport.LedgerSeed
import java.util.UUID

/**
 * The official V41 chart of accounts for tests: the same file the demo seed loads
 * (`db/seeds/data/chart_of_accounts_v41.csv`), so "Seeded V41 chart" in a test case means the real 364
 * accounts. Written as the owner role, marked as the catalogue's (`origin` `OFFICIAL`): the application can only add accounts of the
 * company's own (UC-COA-005). The loader itself lives in
 * `test-support` (`LedgerSeed`), where the modules above `ledger` use it too.
 */
object ChartFixture {
    /** The rows of the chart file, for tests that count them. */
    val rows: List<LedgerSeed.AccountRow> get() = LedgerSeed.chartRows

    /** Loads the whole chart into [tenantId] and returns the id of each account by its code. */
    fun load(tenantId: UUID): Map<String, UUID> = LedgerSeed.chart(tenantId)

    /** The first ten accounts of the chart, which are a closed branch of family 1. */
    fun loadSmall(tenantId: UUID): Map<String, UUID> = LedgerSeed.chart(tenantId, LedgerSeed.chartRows.take(SMALL))

    private const val SMALL = 10
}
