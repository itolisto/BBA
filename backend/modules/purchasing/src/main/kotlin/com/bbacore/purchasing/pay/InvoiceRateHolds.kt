package com.bbacore.purchasing.pay

import com.bbacore.ledger.api.ExchangeRateHolds
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * `ledger.api.ExchangeRateHolds` (BR-INT-014, slice 16b): a rate is not voided while a posted supplier invoice converted at it. The
 * ledger asks with the rate's row locked `FOR UPDATE`; an invoice cites its rate under `FOR SHARE`, so the answer is exact. The
 * database's `exchange_rate_foreign_invoice_tg` proves the same again.
 */
@Component
internal class InvoiceRateHolds(
    private val jdbc: JdbcClient,
) : ExchangeRateHolds {
    override fun usedBy(rateId: UUID): String? =
        jdbc
            .sql(
                "SELECT 1 FROM supplier_invoice WHERE tenant_id = :tenant AND rate_id = :rate AND status = 'CONTABILIZADA' " +
                    "ORDER BY id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("rate", rateId)
            .query(Int::class.java)
            .optional()
            .map { "SUPPLIER_INVOICE" }
            .orElse(null)
}
