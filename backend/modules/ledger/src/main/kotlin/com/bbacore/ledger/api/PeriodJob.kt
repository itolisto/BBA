package com.bbacore.ledger.api

import java.time.YearMonth
import java.util.UUID

/**
 * The ledger's nightly pass over one company's periods (UC-PER-003 A3, slice 13b): the started `FUTURE` months open (BR-PER-006), then
 * each month the system closes by force (BR-PER-007) closes, oldest first, each in its own transaction. It runs on its own at 00:30
 * America/Guatemala and at start-up; published so that the tests of the modules above the ledger run the real forced close on their
 * own company, the schedule being off in tests, as `sales.api.FelOutboxJob` is.
 */
interface PeriodJob {
    /** One pass over [tenant]'s periods; what it opened and closed. A second pass finds nothing. */
    fun runFor(tenant: UUID): PeriodPass
}

/** What one pass did: the months it opened and those it closed by force, each in month order. */
data class PeriodPass(
    val opened: Int,
    val closed: List<YearMonth>,
)
