package com.bbacore.payroll.prl.operator

import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * BR-PRL-053, BR-PRL-062: the makers the operator's check adds to a run, read by `PayrollLotService.recordMakers` when the run is submitted.
 * A card's saver is a maker of source `CARD` (the latest saver of each card of an employee the run pays: a replaced card keeps only its
 * current saver); the generator of the run's latest operator report is a maker of source `OPERATOR_REPORT`. Reads only: depends on no service,
 * so the lot service can take it.
 */
@Component
internal class OperatorMakers(
    private val jdbc: JdbcClient,
) {
    fun of(runId: UUID): List<Pair<UUID, String>> {
        val savers =
            jdbc
                .sql(
                    "SELECT DISTINCT c.saved_by FROM payroll_run_card c WHERE c.tenant_id = :tenant AND c.run_id = :run AND EXISTS " +
                        "(SELECT 1 FROM payroll_run_line l WHERE l.tenant_id = c.tenant_id AND l.run_id = c.run_id " +
                        "AND l.payroll_employee_id = c.payroll_employee_id) ORDER BY 1",
                ).param("tenant", TenantContext.require())
                .param("run", runId)
                .query(UUID::class.java)
                .list()
                .filterNotNull()
        val generator =
            jdbc
                .sql(
                    "SELECT generated_by FROM payroll_operator_report WHERE tenant_id = :tenant AND run_id = :run " +
                        "ORDER BY revision DESC LIMIT 1",
                ).param("tenant", TenantContext.require())
                .param("run", runId)
                .query(UUID::class.java)
                .optional()
                .orElse(null)
        return savers.map { it to "CARD" } + listOfNotNull(generator?.let { it to "OPERATOR_REPORT" })
    }
}
