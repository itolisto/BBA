package com.bbacore.assets.ast

import com.bbacore.ledger.api.CheckSeverity
import com.bbacore.ledger.api.CloseCheck
import com.bbacore.ledger.api.PeriodCloseChecks
import com.bbacore.ledger.api.PeriodRef
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.YearMonth

/**
 * BR-PER-008 check 6, `AST_DEPRECIATION_MISSING` (BR-AST-010, c-118 b; slice 19a stage 5, built at slice 13a's merge): a month does
 * not close while an asset waits for its depreciation, counted by the one definition UC-AST-007 and UC-AST-008 use
 * ([DepreciationQueue]): an `ACTIVO` asset whose first month is the month or earlier, with no live depreciation of the month and a
 * quota above zero. A month with no depreciable asset holds nothing, and pending assets never hold it (the 19 list's decision 6).
 *
 * Locks. With `lock` the close holds the month's period row `FOR NO KEY UPDATE`; whatever changes the count for that month and holds
 * the same row shared is counted or waits: a generation or a run's void of the month (`Postings.checkPeriod`, `Postings.voidFor`),
 * and an asset written or completed whose first month is the month (`AssetChecks.holdFirstMonth`). An asset whose first month is an
 * earlier open month holds that month's row, not this one, so it may become waiting for this month while the close runs and is not
 * counted: the month closes and that asset's quota for it is lost, as the 19 list's decision 7 says of any closed month (Claude's
 * choice at the merge, recorded in UseCase-PER.md, "The close checks"). Nothing else is locked. The count is UC-AST-008's for one
 * month: the company's assets, each probed in `depreciation_line_live_uq` (its month's live line) and `depreciation_line_asset_idx`
 * (its live sum for the quota).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class DepreciationPeriodChecks(
    private val queue: DepreciationQueue,
) : PeriodCloseChecks {
    override fun checks(
        period: PeriodRef,
        lock: Boolean,
    ): List<CloseCheck> =
        listOf(
            CloseCheck(
                "AST_DEPRECIATION_MISSING",
                CheckSeverity.BLOCKING,
                queue.count(YearMonth.of(period.year, period.month)).toLong(),
                "ASSET",
                AstPermissions.FIXED_ASSET_READ,
            ),
        )
}
