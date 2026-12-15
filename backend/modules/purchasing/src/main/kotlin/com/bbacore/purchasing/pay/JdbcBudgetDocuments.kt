package com.bbacore.purchasing.pay

import com.bbacore.ledger.api.Postings
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.api.BudgetDocument
import com.bbacore.purchasing.api.BudgetDocumentRef
import com.bbacore.purchasing.api.BudgetDocumentState
import com.bbacore.purchasing.api.BudgetDocumentType
import com.bbacore.purchasing.api.BudgetDocuments
import com.bbacore.purchasing.api.InvoicedBase
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.util.UUID

/** `purchasing.api.BudgetDocuments` (T-BUD B3, BR-REP-033): plain reads of the documents' own state, no lock. */
@Component
internal class JdbcBudgetDocuments(
    private val jdbc: JdbcClient,
    private val postings: Postings,
) : BudgetDocuments {
    override fun states(refs: Collection<BudgetDocumentRef>): Map<BudgetDocumentRef, BudgetDocument> {
        val byType = refs.groupBy({ it.type }, { it.id })
        val found = mutableMapOf<BudgetDocumentRef, BudgetDocument>()

        fun read(
            type: BudgetDocumentType,
            sql: String,
            fullyInvoiced: (String) -> Boolean = { false },
            state: (String) -> BudgetDocumentState,
        ) {
            val ids = byType[type]?.distinct() ?: return
            jdbc
                .sql(sql)
                .param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.sorted().toTypedArray()))
                .query { rs, _ ->
                    val ref = BudgetDocumentRef(type, rs.getObject("id", UUID::class.java))
                    BudgetDocument(
                        ref,
                        rs.getString("number"),
                        state(rs.getString("status")),
                        fullyInvoiced(rs.getString("status")),
                    )
                }.list()
                .forEach { found[it.ref] = it }
        }
        read(
            BudgetDocumentType.SUPPLIER_INVOICE,
            "SELECT id, number, status FROM supplier_invoice WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id",
        ) {
            when (it) {
                "CONTABILIZADA" -> BudgetDocumentState.POSTED
                "ANULADA" -> BudgetDocumentState.VOIDED
                else -> BudgetDocumentState.NOT_POSTED
            }
        }
        read(
            BudgetDocumentType.EXPENSE_REPORT,
            "SELECT id, number, status FROM expense_report WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id",
        ) {
            when (it) {
                "CONTABILIZADO" -> BudgetDocumentState.POSTED
                "ANULADO" -> BudgetDocumentState.VOIDED
                else -> BudgetDocumentState.NOT_POSTED
            }
        }
        // A voucher is posted through the report that copies it: REPUESTO exactly while that report is posted (V20261213700100).
        read(
            BudgetDocumentType.PETTY_CASH_VOUCHER,
            "SELECT v.id, v.voucher_no::text AS number, " +
                "CASE WHEN v.status = 'REPUESTO' AND r.status = 'CONTABILIZADO' THEN 'POSTED' ELSE 'NOT_POSTED' END AS status " +
                "FROM petty_cash_voucher v " +
                "LEFT JOIN expense_report r ON r.tenant_id = v.tenant_id AND r.id = v.report_id " +
                "WHERE v.tenant_id = :tenant AND v.id = ANY(:ids) ORDER BY v.id",
        ) { BudgetDocumentState.valueOf(it) }
        // An order never posts; it is found, and its status FACTURADA is told (BR-REP-033: the order's reservation is settled then).
        read(
            BudgetDocumentType.PURCHASE_ORDER,
            "SELECT id, number, status FROM purchase_order WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id",
            fullyInvoiced = { it == "FACTURADA" },
        ) { BudgetDocumentState.NOT_POSTED }
        return found
    }

    override fun invoicedBase(orderIds: Collection<UUID>): Map<UUID, List<InvoicedBase>> {
        if (orderIds.isEmpty()) return emptyMap()

        class Row(
            val orderId: UUID,
            val entryId: UUID,
            val lineNo: Int,
            val base: Long,
        )
        val rows =
            jdbc
                .sql(
                    "SELECT l.purchase_order_id, i.entry_id, l.line_no, l.base FROM supplier_invoice_line l " +
                        "JOIN supplier_invoice i ON i.tenant_id = l.tenant_id AND i.id = l.invoice_id AND i.status = 'CONTABILIZADA' " +
                        "WHERE l.tenant_id = :tenant AND l.purchase_order_id = ANY(:ids) AND i.entry_id IS NOT NULL " +
                        "ORDER BY l.purchase_order_id, i.id, l.line_no",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *orderIds.distinct().sorted().toTypedArray()))
                .query { rs, _ ->
                    Row(
                        rs.getObject("purchase_order_id", UUID::class.java),
                        rs.getObject("entry_id", UUID::class.java),
                        rs.getInt("line_no"),
                        rs.getLong("base"),
                    )
                }.list()
        // Line n of the invoice is line n of its entry (BR-PAY-012): the cell is the entry line's, as posted.
        val entries = rows.map { it.entryId }.distinct().associateWith { entry -> postings.lines(entry).associateBy { it.lineNo } }
        return orderIds.distinct().associateWith { order ->
            rows
                .filter { it.orderId == order }
                .mapNotNull { row -> entries.getValue(row.entryId)[row.lineNo]?.let { line -> line to row.base } }
                .groupBy({ (line, _) -> Triple(line.accountId, line.costCenterId, line.businessLineId) }, { (_, base) -> base })
                .map { (cell, bases) -> InvoicedBase(cell.first, cell.second, cell.third, bases.sum()) }
                .sortedWith(
                    compareBy<InvoicedBase> { it.accountId }.thenBy { it.costCenterId }.thenBy { it.businessLineId },
                )
        }
    }
}
