package com.bbacore.sales.sal

import com.bbacore.ledger.api.PeriodHolds
import com.bbacore.partners.api.CustomerHolds
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/**
 * BR-CLI-009, BR-CLI-005: what a customer owes on its live credit sales, from the stored counter C-005 (`customer_balance`, written
 * by its definer trigger). The stop's check reads it while `partners` holds the customer `FOR UPDATE`, which every credit writer's
 * `FOR NO KEY UPDATE` waits for. The list's and the page's balances are shown only to a session holding `sale.read`.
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
 * BR-PER-005 (UC-PER-003 E7): the sales dated in a month still waiting for the certifier, pending certification or with their
 * cancellation pending, counted through `sale_fel_open_idx` while the close holds the period's row.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class SalePeriodHolds(
    private val jdbc: JdbcClient,
) : PeriodHolds {
    override val holder: String = "SALE"

    override fun pending(
        year: Int,
        month: Int,
    ): Long {
        val first = LocalDate.of(year, month, 1)
        return jdbc
            .sql(
                "SELECT count(*) FROM sale WHERE tenant_id = :tenant AND fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE') " +
                    "AND sale_date BETWEEN :first AND :last",
            ).param("tenant", TenantContext.require())
            .param("first", first)
            .param("last", first.plusMonths(1).minusDays(1))
            .query(Long::class.java)
            .single()
    }
}
