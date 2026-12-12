package com.bbacore.sales.sal

import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.sales.rec.ReceiptForm
import com.bbacore.sales.rec.ReceiptStatus
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.UUID

/**
 * BR-SAL-017: what the posted (CONTABILIZADO) receipts of a sale have collected from it, and the receipts applied to it. Never stored:
 * summed on each read through `receipt_application_sale_idx` joined to the receipts by primary key (increment 7b-2). Joins the
 * caller's transaction; under a sale's lock (every receipt writer takes it first) the figure is exact.
 */
@Component
internal class SaleCollections(
    private val jdbc: JdbcClient,
) {
    /** The cents collected from each of [saleIds] by its posted receipts; a sale with none is missing. */
    fun collected(saleIds: Collection<UUID>): Map<UUID, Long> {
        if (saleIds.isEmpty()) return emptyMap()
        // Slice 15c (BR-SAL-036): what the posted abonos apply to a sale counts with what the posted receipts collected.
        return jdbc
            .sql(
                "SELECT y.sale_id, sum(y.amount) AS amount FROM (" +
                    "SELECT x.sale_id, x.amount FROM receipt_application x " +
                    "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                    "WHERE x.tenant_id = :tenant AND x.sale_id = ANY(:ids) AND r.status = 'CONTABILIZADO' " +
                    "UNION ALL " +
                    "SELECT a.sale_id, a.amount FROM customer_note_application a " +
                    "JOIN customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id " +
                    "WHERE a.tenant_id = :tenant AND a.sale_id = ANY(:ids) AND n.status = 'CONTABILIZADA' " +
                    "UNION ALL " +
                    // Slice 15d (BR-SAL-040): an authorised credit note refunded to the balance lowers it like a receipt.
                    "SELECT t.sale_id, t.total FROM sale_note t WHERE t.tenant_id = :tenant AND t.sale_id = ANY(:ids) " +
                    "AND t.status = 'AUTORIZADA' AND t.type = 'NCV' AND t.refund_form = 'SALDO' " +
                    "UNION ALL " +
                    // Slice 20f (BR-PRL-034): a payroll deduction not released lowers it like a receipt.
                    "SELECT p.sale_id, p.amount FROM sale_payroll_deduction p WHERE p.tenant_id = :tenant " +
                    "AND p.sale_id = ANY(:ids) AND p.released_at IS NULL) y " +
                    "GROUP BY y.sale_id ORDER BY y.sale_id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *saleIds.distinct().toTypedArray()))
            .query { rs, _ -> rs.getObject("sale_id", UUID::class.java) to rs.getLong("amount") }
            .list()
            .toMap()
    }

    /** Slice 15d stage 5 (BR-SAL-041): the cents the posted receipts applied to the debit note [noteId], read under its lock. */
    fun collectedOnNote(noteId: UUID): Long =
        jdbc
            .sql(
                "SELECT coalesce(sum(x.amount), 0) FROM receipt_application x " +
                    "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                    "WHERE x.tenant_id = :tenant AND x.sale_note_id = :note AND r.status = 'CONTABILIZADO'",
            ).param("tenant", TenantContext.require())
            .param("note", noteId)
            .query(Long::class.java)
            .single()

    /** BR-PRL-034 (UC-SAL-004 E18): whether a payroll run holds a live deduction of [saleId], read under the sale's lock. */
    fun hasPayrollDeduction(saleId: UUID): Boolean =
        jdbc
            .sql(
                "SELECT EXISTS (SELECT 1 FROM sale_payroll_deduction WHERE tenant_id = :tenant AND sale_id = :sale " +
                    "AND released_at IS NULL)",
            ).param("tenant", TenantContext.require())
            .param("sale", saleId)
            .query(Boolean::class.java)
            .single()

    /** UC-SAL-002 (7b-2): the receipts applied to [saleId] in any status, newest receipt date first, then number and id. */
    fun receiptsOf(saleId: UUID): List<SaleReceiptRef> =
        jdbc
            .sql(
                "SELECT r.id, r.number, r.status, r.receipt_date, r.form, r.reference, x.amount FROM receipt_application x " +
                    "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                    "WHERE x.tenant_id = :tenant AND x.sale_id = :sale ORDER BY r.receipt_date DESC, r.number DESC, r.id DESC",
            ).param("tenant", TenantContext.require())
            .param("sale", saleId)
            .query { rs, _ ->
                SaleReceiptRef(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    status = ReceiptStatus.valueOf(rs.getString("status")),
                    receiptDate = rs.getObject("receipt_date", LocalDate::class.java),
                    form = ReceiptForm.valueOf(rs.getString("form")),
                    reference = rs.getString("reference"),
                    amount = rs.getLong("amount"),
                )
            }.list()

    companion object {
        /**
         * UC-SAL-001 A2 (`open`): a live credit sale whose posted receipts have not collected its total. The literal `condition =
         * 'CREDITO'` lets the planner prove `sale_credit_customer_idx` (a partial index needs its predicate in the text), which serves
         * `customerId` with `sort=dueDate`. It names `sale.tenant_id` and `sale.id`: the list's query never aliases `sale`.
         */
        const val OPEN =
            "(condition = 'CREDITO' AND status = 'EMITIDA' AND total > coalesce((SELECT sum(x.amount) FROM receipt_application x " +
                "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id WHERE x.tenant_id = sale.tenant_id " +
                "AND x.sale_id = sale.id AND r.status = 'CONTABILIZADO'), 0) " +
                "+ coalesce((SELECT sum(a.amount) FROM customer_note_application a " +
                "JOIN customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id WHERE a.tenant_id = sale.tenant_id " +
                "AND a.sale_id = sale.id AND n.status = 'CONTABILIZADA'), 0) " +
                // Slice 15d (BR-SAL-040): the authorised credit notes refunded to the balance.
                "+ coalesce((SELECT sum(t.total) FROM sale_note t WHERE t.tenant_id = sale.tenant_id AND t.sale_id = sale.id " +
                "AND t.status = 'AUTORIZADA' AND t.type = 'NCV' AND t.refund_form = 'SALDO'), 0) " +
                // Slice 20f (BR-PRL-034): the payroll deductions not released.
                "+ coalesce((SELECT sum(p.amount) FROM sale_payroll_deduction p WHERE p.tenant_id = sale.tenant_id " +
                "AND p.sale_id = sale.id AND p.released_at IS NULL), 0))"
    }
}
