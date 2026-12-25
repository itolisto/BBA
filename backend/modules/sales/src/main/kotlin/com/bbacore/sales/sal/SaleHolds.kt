package com.bbacore.sales.sal

import com.bbacore.ledger.api.CheckSeverity
import com.bbacore.ledger.api.CloseCheck
import com.bbacore.ledger.api.PeriodCloseChecks
import com.bbacore.ledger.api.PeriodRef
import com.bbacore.partners.api.CustomerHolds
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * BR-CLI-009, BR-CLI-005: what a customer owes on its live credit sales, from the stored counter C-005 (`customer_balance`, written
 * by its definer trigger). The stop's and the clean-up's checks read it while `partners` holds the customers `FOR UPDATE`, which every
 * credit writer's `FOR NO KEY UPDATE` waits for. The list's and the page's balances are shown only to a session holding `sale.read`.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class SaleCustomerHolds(
    private val jdbc: JdbcClient,
) : CustomerHolds {
    override fun balance(customerId: UUID): Long =
        jdbc
            .sql("SELECT balance FROM customer_balance WHERE tenant_id = :tenant AND customer_id = :customer")
            .param("tenant", TenantContext.require())
            .param("customer", customerId)
            .query(Long::class.java)
            .optional()
            .orElse(0L)

    override fun balances(
        customerIds: Collection<UUID>,
        permissions: Set<String>,
    ): Map<UUID, Long>? {
        if (SalPermissions.SALE_READ !in permissions) return null
        return owed(customerIds)
    }

    override fun owed(customerIds: Collection<UUID>): Map<UUID, Long> {
        if (customerIds.isEmpty()) return emptyMap()
        val stored =
            jdbc
                .sql(
                    "SELECT customer_id, balance FROM customer_balance WHERE tenant_id = :tenant AND customer_id = ANY(:ids) " +
                        "ORDER BY customer_id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *customerIds.distinct().toTypedArray()))
                .query { rs, _ -> rs.getObject("customer_id", UUID::class.java) to rs.getLong("balance") }
                .list()
                .toMap()
        return customerIds.associateWith { stored[it] ?: 0L }
    }

    /** Every movement of the customer's sales, the refunds posted against them included (`customer_refund_movement_customer_idx`). */
    override fun refundsOwed(
        customerId: UUID,
        permissions: Set<String>,
    ): Long? {
        if (SalPermissions.SALE_READ !in permissions) return null
        return jdbc
            .sql("SELECT coalesce(sum(amount), 0) FROM customer_refund_movement WHERE tenant_id = :tenant AND customer_id = :customer")
            .param("tenant", TenantContext.require())
            .param("customer", customerId)
            .query(Long::class.java)
            .single()
    }

    override fun total(permissions: Set<String>): Long? {
        if (SalPermissions.SALE_READ !in permissions) return null
        return jdbc
            .sql("SELECT coalesce(sum(balance), 0) FROM customer_balance WHERE tenant_id = :tenant")
            .param("tenant", TenantContext.require())
            .query(Long::class.java)
            .single()
    }
}

/**
 * BR-PER-005, BR-PER-008 check 1 (UC-PER-003 E7): the sales dated in a month still waiting for the certifier, pending
 * certification or with their cancellation pending, counted through `sale_fel_open_idx`. With `lock` the close holds the period's
 * row, and a sale issued or a void asked in the month holds it shared, so it is counted or waits; without, a read.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class SalePeriodChecks(
    private val jdbc: JdbcClient,
) : PeriodCloseChecks {
    override fun checks(
        period: PeriodRef,
        lock: Boolean,
    ): List<CloseCheck> {
        val count =
            jdbc
                .sql(
                    "SELECT count(*) FROM sale WHERE tenant_id = :tenant AND fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE') " +
                        "AND sale_date BETWEEN :first AND :last",
                ).param("tenant", TenantContext.require())
                .param("first", period.startsOn)
                .param("last", period.endsOn)
                .query(Long::class.java)
                .single()
        // Slice 15d (BR-SAL-043, BR-PER-005): a note waiting for its DTE or its cancellation holds its month as a sale does.
        val notes =
            jdbc
                .sql(
                    "SELECT count(*) FROM sale_note WHERE tenant_id = :tenant AND fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE') " +
                        "AND note_date BETWEEN :first AND :last",
                ).param("tenant", TenantContext.require())
                .param("first", period.startsOn)
                .param("last", period.endsOn)
                .query(Long::class.java)
                .single()
        return listOf(CloseCheck("SAL_SALES_FEL_WAITING", CheckSeverity.BLOCKING, count + notes, "SALE", SalPermissions.SALE_READ))
    }
}
