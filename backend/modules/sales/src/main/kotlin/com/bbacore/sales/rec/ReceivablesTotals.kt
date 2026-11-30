package com.bbacore.sales.rec

import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.api.ReceivablesAt
import com.bbacore.sales.api.ReceivablesSource
import com.bbacore.sales.api.ReceivablesTotal
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate

/** `sales.api.ReceivablesTotal`: C-005 at today (the tenant's `customer_balance` rows), else [ReceivablesService.totals]. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class ReceivablesTotals(
    private val jdbc: JdbcClient,
    private val receivables: ReceivablesService,
    private val clock: Clock,
) : ReceivablesTotal {
    override fun at(asOf: LocalDate): ReceivablesAt {
        val today = BusinessDate.today(clock)
        require(!asOf.isAfter(today)) { "the receivables are not known after today ($asOf > $today)" }
        if (asOf.isBefore(today)) return ReceivablesAt(receivables.totals(asOf, null).second.total, ReceivablesSource.AGING)
        val stored =
            jdbc
                .sql("SELECT coalesce(sum(balance), 0) FROM customer_balance WHERE tenant_id = :tenant")
                .param("tenant", TenantContext.require())
                .query(Long::class.java)
                .single()
        return ReceivablesAt(stored, ReceivablesSource.STORED)
    }
}
