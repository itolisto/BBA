package com.bbacore.purchasing.pay

import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * BR-PAY-046 (slice 14c-1 part b, a-61 a provisional): the ISR withheld when an invoice applies an advance, one `isr_withholding` of
 * source `SUPPLIER_INVOICE` (its line 1), written in the posting's transaction and annulled in the void's. The database proves it
 * against the invoice's entry (`supplier_invoice_entry_agrees`).
 */
internal object InvoiceWithholdings {
    const val SOURCE = "SUPPLIER_INVOICE"
    private const val IN_SAT = "EN_PAGO_SAT"
    private const val PAID_SAT = "PAGADA_SAT"

    /** The facts a withholding is written from. */
    class Facts(
        val invoiceId: UUID,
        val supplierId: UUID,
        val base: Long,
        val amount: Long,
        val accountId: UUID,
        val date: LocalDate,
        val dueDate: LocalDate,
    )

    /** BR-PAY-005, BR-PAY-046: the withholding, `PENDIENTE_SAT`, its suggestion its amount (the application takes BR-TAX-009's). */
    fun insert(
        jdbc: JdbcClient,
        facts: Facts,
        user: UUID,
        now: Instant,
    ) {
        jdbc
            .sql(
                "INSERT INTO isr_withholding (id, tenant_id, source_type, source_id, line_no, supplier_id, invoice_id, base, suggested, " +
                    "amount, account_id, withholding_date, period_month, due_date, created_at, created_by, updated_at, updated_by) " +
                    "VALUES (:id, :tenant, '$SOURCE', :invoice, 1, :supplier, :invoice, :base, :amount, :amount, :account, :date, " +
                    ":month, :due, :now, :user, :now, :user)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", TenantContext.require())
            .param("invoice", facts.invoiceId)
            .param("supplier", facts.supplierId)
            .param("base", facts.base)
            .param("amount", facts.amount)
            .param("account", facts.accountId)
            .param("date", facts.date)
            .param("month", facts.date.withDayOfMonth(1))
            .param("due", facts.dueDate)
            .param("now", now.toSqlTimestamp())
            .param("user", user)
            .update()
    }

    /** One withholding as the void reads it under its lock. */
    private class Locked(
        val id: UUID,
        val status: String,
        val version: Long,
        val satPayment: String?,
    )

    /**
     * UC-PAY-004 E15 (slice 14c-1 part b): the invoice's withholding `FOR NO KEY UPDATE`, after the supplier and the advance, refused
     * with `PAY_ISR_WITHHELD_PAID` once a payment to SAT holds it (BR-PAY-028), else annulled. Nothing when it has none.
     */
    fun void(
        jdbc: JdbcClient,
        invoiceId: UUID,
        user: UUID,
        now: Instant,
    ) {
        val tenant = TenantContext.require()
        val row =
            jdbc
                .sql(
                    "SELECT w.id, w.status, w.version, s.number AS sat_payment FROM isr_withholding w " +
                        "LEFT JOIN sat_payment s ON s.tenant_id = w.tenant_id AND s.id = w.sat_payment_id " +
                        "WHERE w.tenant_id = :tenant AND w.source_type = '$SOURCE' AND w.source_id = :invoice FOR NO KEY UPDATE OF w",
                ).param("tenant", tenant)
                .param("invoice", invoiceId)
                .query { rs, _ ->
                    Locked(rs.getObject("id", UUID::class.java), rs.getString("status"), rs.getLong("version"), rs.getString("sat_payment"))
                }.optional()
                .orElse(null) ?: return
        if (row.status == IN_SAT || row.status == PAID_SAT) {
            throw ApiException(PayErrorCode.PAY_ISR_WITHHELD_PAID, mapOf("satPayment" to row.satPayment, "status" to row.status))
        }
        val updated =
            jdbc
                .sql(
                    "UPDATE isr_withholding SET status = 'ANULADA', updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'PENDIENTE_SAT'",
                ).param("now", now.toSqlTimestamp())
                .param("user", user)
                .param("tenant", tenant)
                .param("id", row.id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the withholding was locked and PENDIENTE_SAT, so the conditional update must find it" }
    }
}
