package com.bbacore.payroll.prl

import com.bbacore.payroll.api.AppliedDeduction
import com.bbacore.payroll.api.StoreCreditDeductions
import com.bbacore.payroll.api.StoreInstalment
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/**
 * `payroll`'s tests run without `sales`, which implements `payroll.api.StoreCreditDeductions` (slice 20f): no associate owes anything
 * here, so nothing is due and nothing is applied. The real round trip, with the sales' locks, the balance and the entry's receivable
 * lines, is tested in `sales` and `integrations` where both modules are present.
 */
@Component
internal class StubStoreCreditDeductions : StoreCreditDeductions {
    override fun due(
        employeeCodes: Collection<String>,
        periodEnd: LocalDate,
    ): List<StoreInstalment> = emptyList()

    override fun apply(
        runId: UUID,
        periodEnd: LocalDate,
        allocations: List<StoreInstalment>,
        actor: UUID,
    ): List<AppliedDeduction> = emptyList()

    override fun appliedBy(runId: UUID): List<AppliedDeduction> = emptyList()

    override fun release(
        runId: UUID,
        actor: UUID,
    ) = Unit
}
