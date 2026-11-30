package com.bbacore.purchasing.pay

import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.api.PayablesAt
import com.bbacore.purchasing.api.PayablesSource
import com.bbacore.purchasing.api.PayablesTotal
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate

/** `purchasing.api.PayablesTotal`: C-004 at today (the tenant's `supplier_balance` rows), else [PayablesService.totals]. */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class PayablesTotals(
    private val jdbc: JdbcClient,
    private val payables: PayablesService,
    private val clock: Clock,
) : PayablesTotal {
    override fun at(asOf: LocalDate): PayablesAt {
        val today = BusinessDate.today(clock)
        require(!asOf.isAfter(today)) { "the payables are not known after today ($asOf > $today)" }
        if (asOf.isBefore(today)) return PayablesAt(payables.totals(asOf, null).second.total, PayablesSource.AGING)
        val stored =
            jdbc
                .sql("SELECT coalesce(sum(balance), 0) FROM supplier_balance WHERE tenant_id = :tenant")
                .param("tenant", TenantContext.require())
                .query(Long::class.java)
                .single()
        return PayablesAt(stored, PayablesSource.STORED)
    }
}
