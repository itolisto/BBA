package com.bbacore.purchasing.pay

import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import java.time.LocalDate
import java.util.UUID

/**
 * BR-PAY-013: what an invoice's payments have taken from it (posted, CONTABILIZADO) and what they hold (pending approval), in
 * cents; rejected and voided payments count for nothing. Never stored: summed on each read.
 */
internal class InvoicePaid(
    val posted: Long,
    val pending: Long,
)

/** The paid and held amounts of [invoiceIds] in one grouped read (`supplier_payment_line_invoice_idx`); a missing id has none. */
internal fun invoicePaid(
    jdbc: JdbcClient,
    invoiceIds: Collection<UUID>,
): Map<UUID, InvoicePaid> {
    if (invoiceIds.isEmpty()) return emptyMap()
    return jdbc
        .sql(
            "SELECT l.invoice_id, coalesce(sum(l.amount) FILTER (WHERE p.status = 'CONTABILIZADO'), 0) AS posted, " +
                "coalesce(sum(l.amount) FILTER (WHERE p.status = 'PENDIENTE_APROBACION'), 0) AS pending " +
                "FROM supplier_payment_line l JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id " +
                "WHERE l.tenant_id = :tenant AND l.invoice_id = ANY(:ids) GROUP BY l.invoice_id ORDER BY l.invoice_id",
        ).param("tenant", TenantContext.require())
        .param("ids", SqlArrayValue("uuid", *invoiceIds.distinct().toTypedArray()))
        .query { rs, _ -> rs.getObject("invoice_id", UUID::class.java) to InvoicePaid(rs.getLong("posted"), rs.getLong("pending")) }
        .list()
        .toMap()
}

/**
 * The balance of an invoice (BR-PAY-013): its [payable] part (its total less the advance it applies, BR-PAY-032, slice 14c-1 part b)
 * less its posted payments; 0 once voided.
 */
internal fun invoiceBalance(
    status: InvoiceStatus,
    payable: Long,
    paid: InvoicePaid?,
): Long = if (status == InvoiceStatus.CONTABILIZADA) payable - (paid?.posted ?: 0) else 0

/** One payment applied to an invoice, as UC-PAY-002 lists it. */
internal fun invoicePayments(
    jdbc: JdbcClient,
    invoiceId: UUID,
): List<InvoicePaymentView> =
    jdbc
        .sql(
            "SELECT p.id, p.number, p.status, p.payment_date, p.method, p.reference, l.amount FROM supplier_payment_line l " +
                "JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id " +
                "WHERE l.tenant_id = :tenant AND l.invoice_id = :invoice ORDER BY p.payment_date DESC, p.number DESC, p.id DESC",
        ).param("tenant", TenantContext.require())
        .param("invoice", invoiceId)
        .query { rs, _ ->
            InvoicePaymentView(
                id = rs.getObject("id", UUID::class.java),
                number = rs.getString("number"),
                status = PaymentStatus.valueOf(rs.getString("status")),
                paymentDate = rs.getObject("payment_date", LocalDate::class.java),
                method = PaymentMethod.valueOf(rs.getString("method")),
                reference = rs.getString("reference"),
                amount = rs.getLong("amount"),
            )
        }.list()
