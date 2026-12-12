package com.bbacore.purchasing.imp

import com.bbacore.ledger.api.ExchangeRateHolds
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * `ledger.api.ExchangeRateHolds` (BR-INT-014, slice 16c): a rate is not voided while a live DUCA converts at it. The ledger asks with
 * the rate's row locked `FOR UPDATE`; a DUCA cites its rate under `FOR SHARE`, so the answer is exact. The database's
 * `exchange_rate_import_duca_tg` proves the same again.
 */
@Component
internal class DucaRateHolds(
    private val jdbc: JdbcClient,
) : ExchangeRateHolds {
    override fun usedBy(rateId: UUID): String? =
        jdbc
            .sql("SELECT 1 FROM import_duca WHERE tenant_id = :tenant AND rate_id = :rate AND status = 'CONTABILIZADA' LIMIT 1")
            .param("tenant", TenantContext.require())
            .param("rate", rateId)
            .query(Int::class.java)
            .optional()
            .map { "IMPORT_DUCA" }
            .orElse(null)
}
