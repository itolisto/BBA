package com.bbacore.sales.sal

import com.bbacore.kernel.UuidV7
import com.bbacore.partners.api.Customers
import com.bbacore.payroll.api.AppliedDeduction
import com.bbacore.payroll.api.StoreCreditChangedException
import com.bbacore.payroll.api.StoreCreditDeductions
import com.bbacore.payroll.api.StoreInstalment
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * `payroll.api.StoreCreditDeductions` (slice 20f, BR-PRL-034): an associate's credit sale recovered by the payroll run. Plain SQL in
 * the caller's transaction (the run's approval or void). Lock order: the run (payroll's), then the sales `FOR NO KEY UPDATE` in id
 * order, then their customers (`Customers.lock`, in id order), as a receipt and a sale's void take them, all before the entry posts
 * or is voided; then what is due is read again (READ COMMITTED: only a later statement sees what committed
 * while the locks were awaited), then the deductions are written in sale-id order, each moving its customer's balance through the
 * database's trigger.
 */
@Component
internal class JdbcStoreCreditDeductions(
    private val jdbc: JdbcClient,
    private val clock: Clock,
    private val collections: SaleCollections,
    private val customers: Customers,
) : StoreCreditDeductions {
    private class Candidate(
        val saleId: UUID,
        val code: String,
        val total: Long,
        val instalments: Int,
        val taken: Int,
    )

    @Transactional(propagation = Propagation.MANDATORY)
    override fun due(
        employeeCodes: Collection<String>,
        periodEnd: LocalDate,
    ): List<StoreInstalment> {
        if (employeeCodes.isEmpty()) return emptyList()
        val candidates =
            jdbc
                .sql(
                    "SELECT s.id, c.employee_code, s.total, p.instalments, " +
                        "(SELECT count(*) FROM sale_payroll_deduction d WHERE d.tenant_id = s.tenant_id AND d.sale_id = s.id " +
                        "AND d.released_at IS NULL) AS taken " +
                        "FROM sale s JOIN customer c ON c.tenant_id = s.tenant_id AND c.id = s.customer_id " +
                        "JOIN sale_payroll_plan p ON p.tenant_id = s.tenant_id AND p.sale_id = s.id " +
                        "WHERE s.tenant_id = :tenant AND c.employee_code = ANY(:codes) AND c.segment = 'SOCIO' " +
                        "AND s.condition = 'CREDITO' AND s.status = 'EMITIDA' AND s.fel_status = 'CERTIFICADO' " +
                        "AND p.first_period_end <= :end AND s.sale_date < :end " +
                        // Slice A2 (BR-SAL-048): an invoice the monthly batch to RR.HH. has lines for is collected by the batch.
                        "AND NOT EXISTS (SELECT 1 FROM store_credit_batch_line bl WHERE bl.tenant_id = s.tenant_id " +
                        "AND bl.sale_id = s.id) " +
                        "AND NOT EXISTS (SELECT 1 FROM sale_payroll_deduction d WHERE d.tenant_id = s.tenant_id AND d.sale_id = s.id " +
                        "AND d.released_at IS NULL AND d.period_end >= :end) " +
                        "ORDER BY c.employee_code, s.sale_date, s.number, s.id",
                ).param("tenant", TenantContext.require())
                .param("codes", SqlArrayValue("text", *employeeCodes.distinct().toTypedArray()))
                .param("end", periodEnd)
                .query { rs, _ ->
                    Candidate(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("employee_code"),
                        rs.getLong("total"),
                        rs.getInt("instalments"),
                        rs.getInt("taken"),
                    )
                }.list()
        if (candidates.isEmpty()) return emptyList()
        val collected = collections.collected(candidates.map { it.saleId })
        return candidates.mapNotNull {
            val balance = it.total - (collected[it.saleId] ?: 0)
            val amount = PayrollInstalmentMath.nextAmount(balance, it.instalments, it.taken)
            if (amount > 0) StoreInstalment(it.saleId, it.code, amount) else null
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun apply(
        runId: UUID,
        periodEnd: LocalDate,
        allocations: List<StoreInstalment>,
        actor: UUID,
    ): List<AppliedDeduction> {
        if (allocations.isEmpty()) return emptyList()
        val ordered = allocations.sortedBy { it.saleId }
        lockSales(ordered.map { it.saleId })
        // Read again under the locks: an allocation above what is due now is a changed deduction, for the run's preparer to recompute.
        val now = due(ordered.map { it.employeeCode }, periodEnd).associateBy { it.saleId }
        val changed = ordered.filter { (now[it.saleId]?.amount ?: 0) < it.amount }.map { it.employeeCode }.toSet()
        if (changed.isNotEmpty()) throw StoreCreditChangedException(changed)
        val at = clock.instant().toSqlTimestamp()
        val tenant = TenantContext.require()
        for (allocation in ordered) {
            jdbc
                .sql(
                    "INSERT INTO sale_payroll_deduction (id, tenant_id, sale_id, payroll_run_id, period_end, amount, applied_at, " +
                        "applied_by, created_at, created_by) VALUES (:id, :tenant, :sale, :run, :end, :amount, :at, :user, :at, :user)",
                ).param("id", UuidV7.generate(clock.instant()))
                .param("tenant", tenant)
                .param("sale", allocation.saleId)
                .param("run", runId)
                .param("end", periodEnd)
                .param("amount", allocation.amount)
                .param("at", at)
                .param("user", actor)
                .update()
        }
        return appliedBy(runId)
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun appliedBy(runId: UUID): List<AppliedDeduction> =
        jdbc
            .sql(
                "SELECT d.sale_id, c.employee_code, d.amount, sl.account_id, sl.branch_id, sl.cost_center_id, sl.business_line_id, " +
                    "sl.project_id FROM sale_payroll_deduction d " +
                    "JOIN sale s ON s.tenant_id = d.tenant_id AND s.id = d.sale_id " +
                    "JOIN customer c ON c.tenant_id = s.tenant_id AND c.id = s.customer_id " +
                    "JOIN journal_entry_line sl ON sl.tenant_id = s.tenant_id AND sl.entry_id = s.entry_id AND sl.line_no = 1 " +
                    "WHERE d.tenant_id = :tenant AND d.payroll_run_id = :run ORDER BY d.sale_id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ ->
                AppliedDeduction(
                    saleId = rs.getObject("sale_id", UUID::class.java),
                    employeeCode = rs.getString("employee_code"),
                    amount = rs.getLong("amount"),
                    accountId = rs.getObject("account_id", UUID::class.java),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    costCentreId = rs.getObject("cost_center_id", UUID::class.java),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                    projectId = rs.getObject("project_id", UUID::class.java),
                )
            }.list()

    @Transactional(propagation = Propagation.MANDATORY)
    override fun release(
        runId: UUID,
        actor: UUID,
    ) {
        val sales =
            jdbc
                .sql(
                    "SELECT DISTINCT sale_id FROM sale_payroll_deduction WHERE tenant_id = :tenant AND payroll_run_id = :run " +
                        "AND released_at IS NULL ORDER BY sale_id",
                ).param("tenant", TenantContext.require())
                .param("run", runId)
                .query(UUID::class.java)
                .list()
        if (sales.isEmpty()) return
        lockSales(sales.filterNotNull())
        jdbc
            .sql(
                "UPDATE sale_payroll_deduction SET released_at = :at, released_by = :user WHERE tenant_id = :tenant " +
                    "AND payroll_run_id = :run AND released_at IS NULL",
            ).param("at", clock.instant().toSqlTimestamp())
            .param("user", actor)
            .param("tenant", TenantContext.require())
            .param("run", runId)
            .update()
    }

    /**
     * The sales of [ids] `FOR NO KEY UPDATE` in id order, then their customers in id order (`Customers.lock`): the order of the receipts,
     * the cheque returns and a sale's void, which lock the sale and then the customer (a deadlock otherwise). The balance trigger of a
     * deduction then runs under both.
     */
    private fun lockSales(ids: List<UUID>) {
        jdbc
            .sql("SELECT id, customer_id FROM sale WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR NO KEY UPDATE")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ -> rs.getObject("customer_id", UUID::class.java) }
            .list()
            .filterNotNull()
            .distinct()
            .sorted()
            .forEach { customers.lock(it) }
    }
}
