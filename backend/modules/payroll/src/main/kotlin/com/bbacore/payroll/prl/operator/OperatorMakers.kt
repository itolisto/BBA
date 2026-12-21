package com.bbacore.payroll.prl.operator

import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * BR-PRL-053, BR-PRL-062: the makers the operator's check adds to a run, read by `PayrollLotService.recordMakers` when the run is submitted.
 * Every user who saved a card of the run is a maker of source `CARD`, a replaced card's earlier saver included: the row is written at the save
 * (`OperatorStore.recordMaker`) and by the card's database guard on any insert or update, and never removed. The query also reads the savers of
 * the cards that stand (the same users). The generator of the run's latest operator report is a maker of
 * source `OPERATOR_REPORT`. Reads only: depends on no service,
 * so the lot service can take it.
 */
@Component
internal class OperatorMakers(
    private val jdbc: JdbcClient,
) {
    fun of(runId: UUID): List<Pair<UUID, String>> {
        // Every user who saved a card of the run, recorded at the save (a replaced saver included), and the savers of the cards that stand.
        val savers =
            jdbc
                .sql(
                    "SELECT m.user_id FROM payroll_run_maker m WHERE m.tenant_id = :tenant AND m.run_id = :run AND m.source = 'CARD' " +
                        "UNION SELECT c.saved_by FROM payroll_run_card c WHERE c.tenant_id = :tenant AND c.run_id = :run AND EXISTS " +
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
