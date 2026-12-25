package com.bbacore.sales.rec

import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.CashFlowDocumentType
import com.bbacore.treasury.api.CashFlowOpenItem
import com.bbacore.treasury.api.CashFlowOpenItems
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/**
 * `treasury.api.CashFlowOpenItems` for the sales and receipts (slice 14g): a credit sale is an open item of the projection, its
 * balance at today BR-SAL-021's (the total less the applications of posted receipts not returned, BR-SAL-022), the aging's
 * formula at today; a live sale or receipt may fulfil a commitment (UC-TRE-039). A voided sale is one again, open and live, only
 * while it owes (BR-SAL-050).
 */
@Component
internal class SaleCashFlowItems(
    private val jdbc: JdbcClient,
) : CashFlowOpenItems {
    override val types: Set<CashFlowDocumentType> = setOf(CashFlowDocumentType.SALE, CashFlowDocumentType.RECEIPT)

    private class Locked(
        val number: String,
        val dueDate: LocalDate,
        val live: Boolean,
        val total: Long,
    )

    override fun open(
        type: CashFlowDocumentType,
        id: UUID,
    ): CashFlowOpenItem? {
        if (type != CashFlowDocumentType.SALE) return null
        val tenant = TenantContext.require()
        // The sale shared-locked: a receipt applying it, or its void, waits for the caller's transaction.
        val sale =
            jdbc
                .sql(
                    "SELECT number, due_date, status = 'EMITIDA' OR fel_status = 'ANULADO' AS live, " +
                        "CASE WHEN status = 'EMITIDA' THEN total ELSE 0 END AS total FROM sale " +
                        "WHERE tenant_id = :tenant AND id = :id AND condition = 'CREDITO' FOR SHARE",
                ).param("tenant", tenant)
                .param("id", id)
                .query { rs, _ ->
                    Locked(
                        rs.getString("number"),
                        rs.getObject("due_date", LocalDate::class.java),
                        rs.getBoolean("live"),
                        rs.getLong("total"),
                    )
                }.optional()
                .orElse(null) ?: return null
        if (!sale.live) return CashFlowOpenItem(sale.number, sale.dueDate, 0)
        val paid =
            jdbc
                .sql(
                    "SELECT coalesce(sum(x.amount), 0) FROM receipt_application x " +
                        "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                        "WHERE x.tenant_id = :tenant AND x.sale_id = :id AND r.status IN ('CONTABILIZADO', 'DEVUELTO') " +
                        "AND NOT EXISTS (SELECT 1 FROM receipt_return t WHERE t.tenant_id = r.tenant_id AND t.receipt_id = r.id " +
                        "AND t.status = 'REGISTRADA')",
                ).param("tenant", tenant)
                .param("id", id)
                .query(Long::class.java)
                .single()
        // Slice 15c: what the posted abonos applied to the sale counts as collected too (BR-SAL-036).
        val abonos =
            jdbc
                .sql(
                    "SELECT coalesce(sum(a.amount), 0) FROM customer_note_application a " +
                        "JOIN customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id " +
                        "WHERE a.tenant_id = :tenant AND a.sale_id = :id AND n.status = 'CONTABILIZADA'",
                ).param("tenant", tenant)
                .param("id", id)
                .query(Long::class.java)
                .single()
        // Slice 15d (BR-SAL-040): and what the authorised credit notes refunded to the balance.
        val credits =
            jdbc
                .sql(
                    "SELECT coalesce(sum(total), 0) FROM sale_note WHERE tenant_id = :tenant AND sale_id = :id " +
                        "AND status = 'AUTORIZADA' AND type = 'NCV' AND refund_form = 'SALDO'",
                ).param("tenant", tenant)
                .param("id", id)
                .query(Long::class.java)
                .single()
        // BR-SAL-050: less what was moved to what is owed to the customer.
        val moved =
            jdbc
                .sql(
                    "SELECT coalesce(sum(amount), 0) FROM customer_refund_movement WHERE tenant_id = :tenant AND sale_id = :id " +
                        "AND kind IN ('NOTA', 'NOTA_ANULADA', 'TRASLADO')",
                ).param("tenant", tenant)
                .param("id", id)
                .query(Long::class.java)
                .single()
        return CashFlowOpenItem(sale.number, sale.dueDate, (sale.total - paid - abonos - credits + moved).coerceAtLeast(0))
    }

    override fun live(
        type: CashFlowDocumentType,
        id: UUID,
    ): String? {
        val sql =
            when (type) {
                CashFlowDocumentType.SALE ->
                    "SELECT number FROM sale WHERE tenant_id = :tenant AND id = :id AND status = 'EMITIDA' FOR SHARE"
                CashFlowDocumentType.RECEIPT ->
                    "SELECT number FROM receipt WHERE tenant_id = :tenant AND id = :id AND status = 'CONTABILIZADO' FOR SHARE"
                else -> return null
            }
        return jdbc
            .sql(sql)
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(String::class.java)
            .optional()
            .orElseGet { if (type == CashFlowDocumentType.SALE) owingVoided(id) else null }
    }

    /** A voided sale that owes again (BR-SAL-050): [open] locks it shared and reads what it owes. */
    private fun owingVoided(id: UUID): String? = open(CashFlowDocumentType.SALE, id)?.takeIf { it.open > 0 }?.number
}
