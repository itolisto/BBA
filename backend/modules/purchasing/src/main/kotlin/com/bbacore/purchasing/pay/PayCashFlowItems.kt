package com.bbacore.purchasing.pay

import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.CashFlowDocumentType
import com.bbacore.treasury.api.CashFlowOpenItem
import com.bbacore.treasury.api.CashFlowOpenItems
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/**
 * `treasury.api.CashFlowOpenItems` for the supplier invoices, supplier payments, payments to SAT and advance refunds (slice 14g):
 * a posted supplier invoice is an open item of the projection, its balance at today the payables aging's (`total -
 * advance_applied - credit_applied - payments`, BR-PAY-007, BR-PAY-032); a live document of the four may fulfil a commitment (UC-TRE-039).
 */
@Component
internal class PayCashFlowItems(
    private val jdbc: JdbcClient,
) : CashFlowOpenItems {
    override val types: Set<CashFlowDocumentType> =
        setOf(
            CashFlowDocumentType.SUPPLIER_INVOICE,
            CashFlowDocumentType.SUPPLIER_PAYMENT,
            CashFlowDocumentType.SAT_PAYMENT,
            CashFlowDocumentType.ADVANCE_REFUND,
        )

    private class Locked(
        val number: String,
        val dueDate: LocalDate,
        val live: Boolean,
        val net: Long,
    )

    override fun open(
        type: CashFlowDocumentType,
        id: UUID,
    ): CashFlowOpenItem? {
        if (type != CashFlowDocumentType.SUPPLIER_INVOICE) return null
        val tenant = TenantContext.require()
        // The invoice shared-locked: a payment applying it, or its void, waits for the caller's transaction. One not posted (waiting
        // for the authorisation of its differences) is no item of the projection.
        val invoice =
            jdbc
                .sql(
                    "SELECT number, due_date, status = 'CONTABILIZADA' AS live, total - advance_applied - credit_applied AS net " +
                        "FROM supplier_invoice " +
                        "WHERE tenant_id = :tenant AND id = :id AND posted_at IS NOT NULL FOR SHARE",
                ).param("tenant", tenant)
                .param("id", id)
                .query { rs, _ ->
                    Locked(
                        rs.getString("number"),
                        rs.getObject("due_date", LocalDate::class.java),
                        rs.getBoolean("live"),
                        rs.getLong("net"),
                    )
                }.optional()
                .orElse(null) ?: return null
        if (!invoice.live) return CashFlowOpenItem(invoice.number, invoice.dueDate, 0)
        val paid =
            jdbc
                .sql(
                    "SELECT coalesce(sum(l.amount), 0) FROM supplier_payment_line l " +
                        "JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id " +
                        "WHERE l.tenant_id = :tenant AND l.invoice_id = :id AND p.status = 'CONTABILIZADO'",
                ).param("tenant", tenant)
                .param("id", id)
                .query(Long::class.java)
                .single()
        return CashFlowOpenItem(invoice.number, invoice.dueDate, (invoice.net - paid).coerceAtLeast(0))
    }

    override fun live(
        type: CashFlowDocumentType,
        id: UUID,
    ): String? {
        val sql =
            when (type) {
                CashFlowDocumentType.SUPPLIER_INVOICE ->
                    "SELECT number FROM supplier_invoice WHERE tenant_id = :tenant AND id = :id AND status = 'CONTABILIZADA' " +
                        "AND posted_at IS NOT NULL FOR SHARE"
                CashFlowDocumentType.SUPPLIER_PAYMENT ->
                    "SELECT number FROM supplier_payment WHERE tenant_id = :tenant AND id = :id AND status = 'CONTABILIZADO' FOR SHARE"
                CashFlowDocumentType.SAT_PAYMENT ->
                    "SELECT number FROM sat_payment WHERE tenant_id = :tenant AND id = :id AND status = 'CONTABILIZADO' FOR SHARE"
                CashFlowDocumentType.ADVANCE_REFUND ->
                    "SELECT number FROM advance_refund WHERE tenant_id = :tenant AND id = :id AND status = 'CONTABILIZADO' FOR SHARE"
                else -> return null
            }
        return jdbc
            .sql(sql)
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(String::class.java)
            .optional()
            .orElse(null)
    }
}
