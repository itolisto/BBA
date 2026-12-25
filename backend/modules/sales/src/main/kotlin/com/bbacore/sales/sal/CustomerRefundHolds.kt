package com.bbacore.sales.sal

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * BR-SAL-052: a live refund (pending or posted) holds the figures of its sale. Asked by a receipt's and an abono's void, the removal of a
 * cheque's confirmation and a credit note's cancellation, each under the sales' locks, which every refund takes first; never by a cheque's
 * return or a return's void, which are facts of the bank (V344:Q3g). The database keeps the same holds.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class CustomerRefundHolds(
    private val jdbc: JdbcClient,
) {
    /** Refuses `SAL_HAS_REFUNDS` with the refunds' numbers when a live refund stands on any of [saleIds]. */
    fun requireNone(saleIds: Collection<UUID>) {
        if (saleIds.isEmpty()) return
        val numbers =
            jdbc
                .sql(
                    "SELECT number FROM customer_refund WHERE tenant_id = :tenant AND sale_id = ANY(:ids) " +
                        "AND status IN ('PENDIENTE', 'CONTABILIZADO') ORDER BY number, id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *saleIds.distinct().toTypedArray()))
                .query(String::class.java)
                .list()
        if (numbers.isNotEmpty()) throw ApiException(SalErrorCode.SAL_HAS_REFUNDS, mapOf("refunds" to numbers))
    }
}
