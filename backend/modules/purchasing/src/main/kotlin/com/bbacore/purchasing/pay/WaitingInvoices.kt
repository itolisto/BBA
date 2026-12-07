package com.bbacore.purchasing.pay

import com.bbacore.approval.api.PendingCount
import com.bbacore.ledger.api.PeriodHolds
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.api.WaitingInvoicesOfMonth
import com.bbacore.purchasing.api.WaitingSupplierInvoices
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/**
 * `purchasing.api.WaitingSupplierInvoices` and, until slice 13 takes it as its check 5, the bridge to today's
 * `ledger.api.PeriodHolds` (BR-PER-005 widened by the user's D4: a document waiting for another person; the 13 list's "Bridge for
 * 12c"): a month does not close while a supplier invoice dated in it waits, since its authorisation posts on that date. Read through
 * `supplier_invoice_waiting_idx` while the close holds the period's row, so an invoice recorded meanwhile, which holds the period
 * shared (`Postings.checkPeriod`), is counted or waits for the close.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class WaitingInvoices(
    private val jdbc: JdbcClient,
) : WaitingSupplierInvoices,
    PeriodHolds {
    override val holder: String = "SUPPLIER_INVOICE"

    override fun pending(
        year: Int,
        month: Int,
    ): Long = inMonth(year, month, 0).count

    override fun inMonth(
        year: Int,
        month: Int,
        limit: Int,
    ): WaitingInvoicesOfMonth {
        val first = LocalDate.of(year, month, 1)
        val numbers =
            jdbc
                .sql(
                    "SELECT number FROM supplier_invoice WHERE tenant_id = :tenant " +
                        "AND status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') AND invoice_date BETWEEN :first AND :last " +
                        "ORDER BY number",
                ).param("tenant", TenantContext.require())
                .param("first", first)
                .param("last", first.plusMonths(1).minusDays(1))
                .query { rs, _ -> rs.getString("number") }
                .list()
        return WaitingInvoicesOfMonth(numbers.size.toLong(), numbers.take(limit))
    }

    /** Through `supplier_invoice_waiting_idx`: the waiting invoices are few, each to be decided soon. */
    override fun toAuthorize(actor: UUID): PendingCount =
        jdbc
            .sql(
                "SELECT count(*) FILTER (WHERE created_by <> :actor) AS count, count(*) AS waiting FROM supplier_invoice " +
                    "WHERE tenant_id = :tenant AND status IN ('PENDIENTE_AUTORIZACION', 'DIFERENCIA_RECHAZADA') " +
                    "AND status = 'PENDIENTE_AUTORIZACION'",
            ).param("tenant", TenantContext.require())
            .param("actor", actor)
            .query { rs, _ -> PendingCount(rs.getInt("count"), rs.getInt("waiting")) }
            .single()
}
