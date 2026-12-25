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
    fun collected(saleIds: Collection<UUID>): Map<UUID, Long> = sums(saleIds, COLLECTED)

    /**
     * What counts against each sale's total, so that its balance is the total less this (BR-SAL-017, BR-SAL-050): what was collected
     * less what was moved to what is owed to its customer. Equal to [collected] on a sale with nothing moved.
     */
    fun settled(saleIds: Collection<UUID>): Map<UUID, Long> =
        sums(
            saleIds,
            "$COLLECTED UNION ALL SELECT m.sale_id, -m.amount FROM customer_refund_movement m " +
                "WHERE m.tenant_id = :tenant AND m.sale_id = ANY(:ids) AND m.kind IN $MOVED_KINDS",
        )

    /** BR-SAL-050: what was moved to the payable of each of [saleIds] and the refunds posted against it; a sale with none is missing. */
    fun refundFigures(saleIds: Collection<UUID>): Map<UUID, RefundFigures> {
        if (saleIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT m.sale_id, coalesce(sum(m.amount) FILTER (WHERE m.kind IN $MOVED_KINDS), 0) AS moved, " +
                    "coalesce(sum(m.amount), 0) AS owed FROM customer_refund_movement m " +
                    "WHERE m.tenant_id = :tenant AND m.sale_id = ANY(:ids) GROUP BY m.sale_id ORDER BY m.sale_id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *saleIds.distinct().toTypedArray()))
            .query { rs, _ ->
                rs.getObject("sale_id", UUID::class.java) to RefundFigures(rs.getLong("moved"), rs.getLong("owed"))
            }.list()
            .toMap()
    }

    /** The cents each of [saleIds] has credited to it by its authorised credit notes refunded to the balance. */
    fun credited(saleIds: Collection<UUID>): Map<UUID, Long> =
        sums(
            saleIds,
            "SELECT t.sale_id, t.total AS amount FROM sale_note t WHERE t.tenant_id = :tenant AND t.sale_id = ANY(:ids) " +
                "AND t.status = 'AUTORIZADA' AND t.type = 'NCV' AND t.refund_form = 'SALDO'",
        )

    /**
     * BR-SAL-050's cap on a credit note: what of each sale's total a further note can no longer take, its authorised credit notes
     * (and, with [pending], those waiting), the IVA its posted receipts withheld and what its posted abonos apply.
     */
    fun noteTaken(
        saleIds: Collection<UUID>,
        pending: Boolean,
    ): Map<UUID, Long> {
        val states = if (pending) "('AUTORIZADA', 'PENDIENTE')" else "('AUTORIZADA')"
        return sums(
            saleIds,
            "SELECT t.sale_id, t.total AS amount FROM sale_note t WHERE t.tenant_id = :tenant AND t.sale_id = ANY(:ids) " +
                "AND t.status IN $states AND t.type = 'NCV' AND t.refund_form = 'SALDO' " +
                "UNION ALL " +
                "SELECT x.sale_id, x.vat_withheld FROM receipt_application x " +
                "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                "WHERE x.tenant_id = :tenant AND x.sale_id = ANY(:ids) AND r.status = 'CONTABILIZADO' " +
                "UNION ALL " +
                "SELECT a.sale_id, a.amount FROM customer_note_application a " +
                "JOIN customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id " +
                "WHERE a.tenant_id = :tenant AND a.sale_id = ANY(:ids) AND n.status = 'CONTABILIZADA'",
        )
    }

    /** [rows] is one of this class's own texts selecting `sale_id` and `amount`, never a client's. */
    private fun sums(
        saleIds: Collection<UUID>,
        rows: String,
    ): Map<UUID, Long> {
        if (saleIds.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT y.sale_id, sum(y.amount) AS amount FROM ($rows) y GROUP BY y.sale_id ORDER BY y.sale_id")
            .param("tenant", TenantContext.require())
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
         * UC-SAL-001 A2 (`open`): a credit sale with a balance above 0: a live one whose posted receipts have not collected its total,
         * or a voided one that owes again (its total counts 0, BR-SAL-050). The literal `condition =
         * 'CREDITO'` lets the planner prove `sale_credit_customer_idx` (a partial index needs its predicate in the text), which serves
         * `customerId` with `sort=dueDate`. It names `sale.tenant_id` and `sale.id`: the list's query never aliases `sale`.
         */
        const val OPEN =
            "(condition = 'CREDITO' AND (status = 'EMITIDA' OR fel_status = 'ANULADO') " +
                "AND CASE WHEN status = 'EMITIDA' THEN total ELSE 0 END > coalesce((SELECT sum(x.amount) FROM receipt_application x " +
                "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id WHERE x.tenant_id = sale.tenant_id " +
                "AND x.sale_id = sale.id AND r.status = 'CONTABILIZADO'), 0) " +
                "+ coalesce((SELECT sum(a.amount) FROM customer_note_application a " +
                "JOIN customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id WHERE a.tenant_id = sale.tenant_id " +
                "AND a.sale_id = sale.id AND n.status = 'CONTABILIZADA'), 0) " +
                // Slice 15d (BR-SAL-040): the authorised credit notes refunded to the balance.
                "+ coalesce((SELECT sum(t.total) FROM sale_note t WHERE t.tenant_id = sale.tenant_id AND t.sale_id = sale.id " +
                "AND t.status = 'AUTORIZADA' AND t.type = 'NCV' AND t.refund_form = 'SALDO'), 0) " +
                // BR-SAL-050: less what was moved to what is owed to the customer.
                "- coalesce((SELECT sum(m.amount) FROM customer_refund_movement m WHERE m.tenant_id = sale.tenant_id " +
                "AND m.sale_id = sale.id AND m.kind IN ('NOTA', 'NOTA_ANULADA', 'TRASLADO')), 0))"

        /**
         * UC-SAL-001 A2 (`creditable`): a live, certified credit sale a further credit note can still take something from (BR-SAL-050's
         * cap, pending notes counted). Names `sale.tenant_id` and `sale.id`, as [OPEN].
         */
        const val CREDITABLE =
            "(condition = 'CREDITO' AND status = 'EMITIDA' AND fel_status = 'CERTIFICADO' " +
                "AND total > coalesce((SELECT sum(t.total) FROM sale_note t WHERE t.tenant_id = sale.tenant_id AND t.sale_id = sale.id " +
                "AND t.status IN ('AUTORIZADA', 'PENDIENTE') AND t.type = 'NCV' AND t.refund_form = 'SALDO'), 0) " +
                "+ coalesce((SELECT sum(x.vat_withheld) FROM receipt_application x " +
                "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id WHERE x.tenant_id = sale.tenant_id " +
                "AND x.sale_id = sale.id AND r.status = 'CONTABILIZADO'), 0) " +
                "+ coalesce((SELECT sum(a.amount) FROM customer_note_application a " +
                "JOIN customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id WHERE a.tenant_id = sale.tenant_id " +
                "AND a.sale_id = sale.id AND n.status = 'CONTABILIZADA'), 0))"

        /** BR-SAL-050's movements that make the sale's balance; the other two kinds are a refund's (T-REF stage 5). */
        const val MOVED_KINDS = "('NOTA', 'NOTA_ANULADA', 'TRASLADO')"

        private const val COLLECTED =
            "SELECT x.sale_id, x.amount FROM receipt_application x " +
                "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                "WHERE x.tenant_id = :tenant AND x.sale_id = ANY(:ids) AND r.status = 'CONTABILIZADO' " +
                "UNION ALL " +
                // Slice 15c (BR-SAL-036): what the posted abonos apply to a sale counts with what the posted receipts collected.
                "SELECT a.sale_id, a.amount FROM customer_note_application a " +
                "JOIN customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id " +
                "WHERE a.tenant_id = :tenant AND a.sale_id = ANY(:ids) AND n.status = 'CONTABILIZADA' " +
                "UNION ALL " +
                // Slice 15d (BR-SAL-040): an authorised credit note refunded to the balance lowers it like a receipt.
                "SELECT t.sale_id, t.total FROM sale_note t WHERE t.tenant_id = :tenant AND t.sale_id = ANY(:ids) " +
                "AND t.status = 'AUTORIZADA' AND t.type = 'NCV' AND t.refund_form = 'SALDO'"
    }
}

/** BR-SAL-050: what a sale moved to the payable ([moved]) and what is still owed to its customer ([owed], less the refunds posted). */
internal class RefundFigures(
    val moved: Long,
    val owed: Long,
) {
    val refunded: Long get() = moved - owed
}
