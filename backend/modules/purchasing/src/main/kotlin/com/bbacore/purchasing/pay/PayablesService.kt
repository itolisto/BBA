package com.bbacore.purchasing.pay

import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PAY-005: the payables aged by supplier at a date (BR-PAY-007). Aggregated from `supplier_invoice` at each request: an invoice
 * counts at `asOf` when it is dated on or before it and not voided on or before it (the void's business date, Guatemala); its
 * balance is its total less the payments that count at `asOf` (BR-PAY-007); it is aged by `asOf - dueDate` days; an invoice paid in
 * full at `asOf` is left out. The stored `supplier_balance`
 * is today's figure and cannot follow `asOf`, so it is not read here.
 */
@Service
internal class PayablesService(
    private val jdbc: JdbcClient,
) {
    @Transactional(readOnly = true)
    fun aging(
        request: ListRequest,
        asOf: LocalDate,
        supplierId: UUID?,
    ): PayablesResponse {
        val aggregate = aggregate(supplierId)
        val params =
            mapOf(
                "tenant" to TenantContext.require(),
                "asOf" to asOf,
                "supplier" to supplierId,
                "limit" to request.size + 1,
                "offset" to request.offset,
            )
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "total" -> "a.total$direction"
                    "name" -> "s.legal_name$direction"
                    else -> error("not a sortable field: ${key.field}")
                }
            } + ", s.code, s.id"
        val rows =
            jdbc
                .sql(
                    "$aggregate SELECT s.id, s.code, s.legal_name, s.nit, s.status, a.invoice_count, a.total, a.current_, a.d30, a.d60, " +
                        "a.d90, a.d120, a.over120 FROM agg a JOIN supplier s ON s.tenant_id = :tenant AND s.id = a.supplier_id " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params)
                .query { rs, _ -> item(rs) }
                .list()
        val totals = totals(asOf, supplierId)
        return PayablesResponse(
            asOf = asOf,
            items = rows.take(request.size),
            totals = totals.second,
            page = PageInfo(size = request.size, hasNext = rows.size > request.size, total = totals.first),
        )
    }

    /**
     * The totals row of the aging at [asOf] (of [supplierId], or of every supplier when null) and the number of suppliers in it: the
     * statement of [aging], in the caller's transaction. `purchasing.api.PayablesTotal` reads the company's total before today here.
     */
    fun totals(
        asOf: LocalDate,
        supplierId: UUID?,
    ): Pair<Long, PayablesAmounts> =
        jdbc
            .sql(
                "${aggregate(supplierId)} SELECT count(*) AS suppliers, coalesce(sum(a.invoice_count), 0) AS invoice_count, " +
                    "coalesce(sum(a.total), 0) AS total, coalesce(sum(a.current_), 0) AS current_, coalesce(sum(a.d30), 0) AS d30, " +
                    "coalesce(sum(a.d60), 0) AS d60, coalesce(sum(a.d90), 0) AS d90, " +
                    "coalesce(sum(a.d120), 0) AS d120, coalesce(sum(a.over120), 0) AS over120 FROM agg a",
            ).params(mapOf("tenant" to TenantContext.require(), "asOf" to asOf, "supplier" to supplierId))
            .query { rs, _ ->
                rs.getLong("suppliers") to
                    PayablesAmounts(
                        invoiceCount = rs.getLong("invoice_count"),
                        total = rs.getLong("total"),
                        current = rs.getLong("current_"),
                        due1To30 = rs.getLong("d30"),
                        due31To60 = rs.getLong("d60"),
                        due61To90 = rs.getLong("d90"),
                        due91To120 = rs.getLong("d120"),
                        dueOver120 = rs.getLong("over120"),
                    )
            }.single()

    /**
     * UC-PAY-030 (BR-PAY-040): the invoices of [supplierId] with a balance at [asOf], by the aging's own `open` rows (so the open
     * documents of a statement add up to its closing balance), by due date, then number and id; in the caller's transaction.
     */
    fun openInvoices(
        asOf: LocalDate,
        supplierId: UUID,
    ): List<SupplierStatementOpenDocument> {
        val template = aggregate(supplierId)
        val widened =
            template.replace(
                OPEN_SELECT,
                "SELECT i.id, i.number, i.dte_series, i.dte_number, i.invoice_date, i.due_date, i.total, $OPEN_SELECT_TAIL",
            )
        check(widened != template) { "the aging's open rows no longer start with their expected select" }
        return jdbc
            .sql(
                "$widened SELECT id, number, dte_series, dte_number, invoice_date, due_date, total, balance, days FROM open " +
                    "ORDER BY due_date, number, id",
            ).params(mapOf("tenant" to TenantContext.require(), "asOf" to asOf, "supplier" to supplierId))
            .query { rs, _ ->
                SupplierStatementOpenDocument(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    dte = rs.getString("dte_series") + "-" + rs.getString("dte_number"),
                    date = rs.getObject("invoice_date", LocalDate::class.java),
                    dueDate = rs.getObject("due_date", LocalDate::class.java),
                    total = rs.getLong("total"),
                    balance = rs.getLong("balance"),
                    daysPastDue = maxOf(0, rs.getInt("days")),
                )
            }.list()
    }

    /**
     * UC-PAY-030 (BR-PAY-051, slice 14d-2): the `ABONO` regularisation notes of [supplierId] with an amount still owed at [asOf], by
     * the aging's own `open_notes` rows, as open documents (dated and due on the note's date), by date, then number and id.
     */
    fun openNotes(
        asOf: LocalDate,
        supplierId: UUID,
    ): List<SupplierStatementOpenDocument> =
        jdbc
            .sql(
                "${aggregate(
                    supplierId,
                )} SELECT id, number, note_date, amount, balance, days FROM open_notes ORDER BY note_date, number, id",
            ).params(mapOf("tenant" to TenantContext.require(), "asOf" to asOf, "supplier" to supplierId))
            .query { rs, _ ->
                SupplierStatementOpenDocument(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    dte = "",
                    date = rs.getObject("note_date", LocalDate::class.java),
                    dueDate = rs.getObject("note_date", LocalDate::class.java),
                    total = rs.getLong("amount"),
                    balance = rs.getLong("balance"),
                    daysPastDue = maxOf(0, rs.getInt("days")),
                )
            }.list()

    private fun aggregate(supplierId: UUID?): String =
        AGGREGATE_TEMPLATE
            .replace("SUPPLIER_FILTER", if (supplierId != null) "AND i.supplier_id = :supplier " else "")
            .replace("PAYMENT_FILTER", if (supplierId != null) "AND p.supplier_id = :supplier " else "")
            .replace("NOTE_FILTER", if (supplierId != null) "AND n.supplier_id = :supplier " else "")

    private fun item(rs: ResultSet) =
        PayablesItem(
            supplier =
                InvoiceSupplierRef(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("code"),
                    rs.getString("legal_name"),
                    rs.getString("nit"),
                    rs.getString("status"),
                ),
            invoiceCount = rs.getLong("invoice_count"),
            total = rs.getLong("total"),
            current = rs.getLong("current_"),
            due1To30 = rs.getLong("d30"),
            due31To60 = rs.getLong("d60"),
            due61To90 = rs.getLong("d90"),
            due91To120 = rs.getLong("d120"),
            dueOver120 = rs.getLong("over120"),
        )

    private companion object {
        /** The head of the `open` rows' select, widened by [openInvoices] with the invoice's own columns. */
        const val OPEN_SELECT_TAIL =
            "i.supplier_id, i.total - i.advance_applied - coalesce(nt.amount, 0) - coalesce(pd.amount, 0) AS balance,"
        const val OPEN_SELECT = "SELECT $OPEN_SELECT_TAIL"

        /**
         * The suppliers with a balance at `:asOf`, one row each: their invoices dated on or before `:asOf` and posted now (`posted_at`
         * set, read in their current state as a payment is: a waiting or discarded invoice never counts, one authorised later counts from
         * its invoice date, the date of its entry; user, 2026-12-07) with a balance at `:asOf` (the total less the
         * payments applied to it that are dated on or before `:asOf` and posted, or voided after it; BR-PAY-007; since slice 14c-1 part b
         * less the advance it applies, BR-PAY-032: an advance's part is owed nothing), summed by bucket of
         * days past due (0 or less: current). `:supplier` null means every supplier.
         */
        const val AGGREGATE_TEMPLATE =
            "WITH paid AS (" +
                "SELECT l.invoice_id, sum(l.amount) AS amount FROM supplier_payment_line l " +
                "JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id " +
                "WHERE l.tenant_id = :tenant AND p.payment_date <= :asOf PAYMENT_FILTER" +
                "AND (p.status = 'CONTABILIZADO' " +
                "OR (p.status = 'ANULADO' AND (p.voided_at AT TIME ZONE 'America/Guatemala')::date > :asOf)) " +
                "GROUP BY l.invoice_id" +
                // Slice 14d-1 (BR-PAY-049): what the credit notes dated on or before `:asOf` took off an invoice's payable part, live
                // then (a note voided after `:asOf` still counts), so a past date reads the notes as of that date.
                "), noted AS (" +
                "SELECT n.cited_invoice_id AS invoice_id, sum(n.applied_to_invoice) AS amount FROM supplier_credit_note n " +
                "WHERE n.tenant_id = :tenant AND n.note_date <= :asOf NOTE_FILTER" +
                "AND (n.status = 'CONTABILIZADA' " +
                "OR (n.status = 'ANULADA' AND (n.voided_at AT TIME ZONE 'America/Guatemala')::date > :asOf)) " +
                "GROUP BY n.cited_invoice_id" +
                "), open AS (" +
                "SELECT i.supplier_id, i.total - i.advance_applied - coalesce(nt.amount, 0) - coalesce(pd.amount, 0) AS balance, " +
                ":asOf - i.due_date AS days " +
                "FROM supplier_invoice i " +
                "LEFT JOIN paid pd ON pd.invoice_id = i.id " +
                "LEFT JOIN noted nt ON nt.invoice_id = i.id " +
                "WHERE i.tenant_id = :tenant AND i.invoice_date <= :asOf " +
                "AND i.posted_at IS NOT NULL " +
                "AND (i.status = 'CONTABILIZADA' OR (i.voided_at AT TIME ZONE 'America/Guatemala')::date > :asOf) " +
                "AND i.total - i.advance_applied - coalesce(nt.amount, 0) - coalesce(pd.amount, 0) > 0 " +
                "SUPPLIER_FILTER" +
                // Slice 14d-2 (BR-PAY-051): an ABONO regularisation note is owed to the supplier from its date, live then, less what the
                // payments' REGULARIZACION lines dated on or before `:asOf` paid, posted then; aged from its own date.
                "), reg_paid AS (" +
                "SELECT l.regularisation_id AS note_id, sum(l.amount) AS amount FROM supplier_payment_line l " +
                "JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id " +
                "WHERE l.tenant_id = :tenant AND l.kind = 'REGULARIZACION' AND p.payment_date <= :asOf PAYMENT_FILTER" +
                "AND (p.status = 'CONTABILIZADO' " +
                "OR (p.status = 'ANULADO' AND (p.voided_at AT TIME ZONE 'America/Guatemala')::date > :asOf)) " +
                "GROUP BY l.regularisation_id" +
                "), open_notes AS (" +
                "SELECT n.id, n.supplier_id, n.number, n.note_date, n.amount, n.amount - coalesce(rp.amount, 0) AS balance, " +
                ":asOf - n.note_date AS days FROM supplier_regularisation n LEFT JOIN reg_paid rp ON rp.note_id = n.id " +
                "WHERE n.tenant_id = :tenant AND n.kind = 'ABONO' AND n.note_date <= :asOf " +
                "AND (n.status = 'CONTABILIZADA' " +
                "OR (n.status = 'ANULADA' AND (n.voided_at AT TIME ZONE 'America/Guatemala')::date > :asOf)) " +
                "AND n.amount - coalesce(rp.amount, 0) > 0 NOTE_FILTER" +
                "), agg AS (" +
                "SELECT supplier_id, count(*) AS invoice_count, sum(balance) AS total, " +
                "coalesce(sum(balance) FILTER (WHERE days <= 0), 0) AS current_, " +
                "coalesce(sum(balance) FILTER (WHERE days BETWEEN 1 AND 30), 0) AS d30, " +
                "coalesce(sum(balance) FILTER (WHERE days BETWEEN 31 AND 60), 0) AS d60, " +
                "coalesce(sum(balance) FILTER (WHERE days BETWEEN 61 AND 90), 0) AS d90, " +
                "coalesce(sum(balance) FILTER (WHERE days BETWEEN 91 AND 120), 0) AS d120, " +
                "coalesce(sum(balance) FILTER (WHERE days > 120), 0) AS over120 " +
                "FROM (SELECT supplier_id, balance, days FROM open UNION ALL SELECT supplier_id, balance, days FROM open_notes) u " +
                "GROUP BY supplier_id HAVING sum(balance) > 0" +
                ") "
    }
}
