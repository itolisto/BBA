package com.bbacore.purchasing.pay

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.PendingCount
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.openedOn
import com.bbacore.ledger.api.CheckSeverity
import com.bbacore.ledger.api.CloseCheck
import com.bbacore.ledger.api.PeriodCloseChecks
import com.bbacore.ledger.api.PeriodRef
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.api.WaitingInvoicesOfMonth
import com.bbacore.purchasing.api.WaitingSupplierInvoices
import com.bbacore.purchasing.pur.PurPermissions
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/**
 * `purchasing.api.WaitingSupplierInvoices` and the period close's check 5, `PUR_INVOICES_WAITING` (BR-PER-008, slice 13a; before it
 * the bridge to `PeriodHolds`, BR-PER-005 widened by the user's D4): a month does not close while a supplier invoice dated in it
 * waits, since its authorisation posts on that date. Read through `supplier_invoice_waiting_idx`; with `lock` the close holds the
 * period's row, so an invoice recorded meanwhile, which holds the period shared (`Postings.checkPeriod`), is counted or waits.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class WaitingInvoices(
    private val jdbc: JdbcClient,
    private val approvals: Approvals,
) : WaitingSupplierInvoices,
    PeriodCloseChecks {
    override fun checks(
        period: PeriodRef,
        lock: Boolean,
    ): List<CloseCheck> =
        listOf(
            CloseCheck(
                "PUR_INVOICES_WAITING",
                CheckSeverity.BLOCKING,
                inMonth(period.year, period.month, 0).count,
                "SUPPLIER_INVOICE",
                PurPermissions.SUPPLIER_INVOICE_READ,
            ),
        )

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

    /**
     * The open `SUPPLIER_INVOICE` rounds from the engine with [actor]'s bar, kept where the invoice still names the round and waits
     * for its authorisation; through the primary key, the order's pending revision through `purchase_order_revision_pending_uq`.
     * A company holds a handful of waiting invoices.
     */
    override fun toAuthorize(actor: UUID): PendingCount {
        val rounds = approvals.open(setOf(SubjectType.SUPPLIER_INVOICE), actor)
        if (rounds.isEmpty()) return PendingCount(0, 0)

        class Waiting(
            val roundId: UUID,
            val recorder: UUID,
            val orderUnderRevision: Boolean,
        )
        val invoices =
            jdbc
                .sql(
                    "SELECT i.id, i.current_round_id, i.created_by, EXISTS (SELECT 1 FROM purchase_order_revision r " +
                        "WHERE r.tenant_id = i.tenant_id AND r.order_id = i.purchase_order_id " +
                        "AND r.status IN ('PENDIENTE_REVISION', 'PENDIENTE_AUTORIZACION')) AS under_revision " +
                        "FROM supplier_invoice i WHERE i.tenant_id = :tenant AND i.id = ANY(:ids) " +
                        "AND i.status = 'PENDIENTE_AUTORIZACION' ORDER BY i.id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *rounds.map { it.subject.id }.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("id", UUID::class.java) to
                        Waiting(
                            rs.getObject("current_round_id", UUID::class.java),
                            rs.getObject("created_by", UUID::class.java),
                            rs.getBoolean("under_revision"),
                        )
                }.list()
                .toMap()
        val current = rounds.mapNotNull { round -> invoices[round.subject.id]?.takeIf { it.roundId == round.roundId }?.let { round to it } }
        val mine = current.filter { (round, invoice) -> round.barredAs == null && invoice.recorder != actor && !invoice.orderUnderRevision }
        return PendingCount(count = mine.size, waiting = current.size).since(
            mine
                .minOfOrNull { (round, _) ->
                    round.openedAt
                }?.let(::openedOn),
        )
    }
}
