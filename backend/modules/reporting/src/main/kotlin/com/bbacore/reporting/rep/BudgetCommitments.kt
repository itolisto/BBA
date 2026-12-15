package com.bbacore.reporting.rep

import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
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
import java.sql.ResultSet
import java.util.UUID

/**
 * What counts as Comprometido (BR-REP-033, BR-REP-028): the one place that decides it, read by the reservations' list, the available
 * budget (UC-REP-040), the execution report (UC-REP-016) and the floor of an approval (BR-REP-032). A reservation is never stored as
 * settled: each read asks `purchasing.api.BudgetDocuments` for the state of the documents the reservations name, in one pass per
 * request, and in the caller's transaction (a read that locks nothing).
 *
 * A `PENDIENTE` reservation counts its whole amount, except: its document is posted and not voided (settled, counts 0; a voided one
 * counts again until a person releases it); its order is `FACTURADA` (settled); or it names an order, which counts its amount less the
 * base of the posted, not voided invoices that bill the order in the same cell, never below 0 (so what the invoices moved to the Real is
 * not counted twice). Two reservations that name one order and cell share that base: it comes off the oldest first, once.
 */
@Component
internal class BudgetCommitments(
    private val jdbc: JdbcClient,
    private val documents: BudgetDocuments,
) {
    /** What each of [rows] counts now, by its id. A released reservation counts 0; its `settled` is still told. */
    fun count(rows: List<ReservationRow>): Map<UUID, ReservationCount> {
        val refs = rows.mapNotNull { r -> r.documentType?.let { BudgetDocumentRef(it, checkNotNull(r.documentId)) } }.distinct()
        val states = if (refs.isEmpty()) emptyMap() else documents.states(refs)
        val orders = refs.filter { it.type == BudgetDocumentType.PURCHASE_ORDER }.map { it.id }
        val invoiced = if (orders.isEmpty()) emptyMap() else documents.invoicedBase(orders)
        // An order's invoiced base is shared by all its pending reservations, so a page or one row still gets its share: the
        // siblings the caller did not ask for are read too and only the ids asked are answered.
        val asked = rows.map { it.id }.toSet()
        val siblings = if (orders.isEmpty()) emptyList() else pendingOn(orders).filter { it.id !in asked }
        return decide(rows + siblings, states, invoiced).filterKeys { it in asked }
    }

    private fun pendingOn(orders: List<UUID>): List<ReservationRow> =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM budget_reservation r WHERE r.tenant_id = :tenant AND r.document_type = 'PURCHASE_ORDER' " +
                    "AND r.document_id = ANY(:orders) AND r.status = 'PENDIENTE'",
            ).param("tenant", TenantContext.require())
            .param("orders", SqlArrayValue("uuid", *orders.distinct().sorted().toTypedArray()))
            .query { rs, _ -> row(rs) }
            .list()

    /**
     * What counts in each cell and month of [year] from [fromMonth] to [toMonth] (a cell and month with nothing that counts is not
     * listed), one cell of one account when [accountId] is given. [leaving] is a document whose own reservations are left out (UC-REP-040:
     * the document's amount is asked beside, so it does not count twice).
     */
    fun committed(
        year: Int,
        fromMonth: Int,
        toMonth: Int,
        accountId: UUID?,
        leaving: BudgetDocumentRef?,
    ): List<CommittedAmount> {
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM budget_reservation r WHERE r.tenant_id = :tenant AND r.fiscal_year = :year " +
                        "AND r.status = 'PENDIENTE' AND r.month BETWEEN :from AND :to" +
                        (if (accountId != null) " AND r.account_id = :account" else "") +
                        " ORDER BY r.month, r.created_at, r.id",
                ).param("tenant", TenantContext.require())
                .param("year", year)
                .param("from", fromMonth)
                .param("to", toMonth)
                .let { if (accountId != null) it.param("account", accountId) else it }
                .query { rs, _ -> row(rs) }
                .list()
                .filter { leaving == null || it.documentType != leaving.type || it.documentId != leaving.id }
        if (rows.isEmpty()) return emptyList()
        val counts = count(rows)
        return rows
            .map { CommittedAmount(it.cell, it.month, counts.getValue(it.id).counted) }
            .filter { it.amount > 0 }
            .groupBy { it.cell to it.month }
            .map { (key, amounts) -> CommittedAmount(key.first, key.second, amounts.sumOf { it.amount }) }
    }

    internal companion object {
        /** The rule of the class, on what the documents answered: pure, so a test can state every case. */
        fun decide(
            rows: List<ReservationRow>,
            states: Map<BudgetDocumentRef, BudgetDocument>,
            invoiced: Map<UUID, List<InvoicedBase>>,
        ): Map<UUID, ReservationCount> {
            // The base an order's invoices billed in a cell is taken off its reservations once, the oldest first.
            val unallocated = mutableMapOf<Pair<UUID, BudgetCell>, Long>()
            return rows.sortedWith(compareBy({ it.createdAt }, { it.id })).associate { r ->
                val ref = r.documentType?.let { BudgetDocumentRef(it, checkNotNull(r.documentId)) }
                val document = ref?.let(states::get)
                val settled =
                    when {
                        document == null -> false
                        r.documentType == BudgetDocumentType.PURCHASE_ORDER -> document.fullyInvoiced
                        else -> document.state == BudgetDocumentState.POSTED
                    }
                val counts = r.status == ReservationStatus.PENDIENTE && !settled
                val counted =
                    when {
                        !counts -> 0L
                        r.documentType == BudgetDocumentType.PURCHASE_ORDER -> {
                            val key = checkNotNull(r.documentId) to r.cell
                            val left =
                                unallocated.getOrPut(key) {
                                    invoiced[r.documentId]
                                        .orEmpty()
                                        .filter { it.accountId == r.cell.accountId }
                                        .filter { it.costCenterId == r.cell.costCenterId && it.businessLineId == r.cell.businessLineId }
                                        .sumOf { it.base }
                                        .coerceAtLeast(0L)
                                }
                            val taken = minOf(left, r.amount)
                            unallocated[key] = left - taken
                            r.amount - taken
                        }
                        else -> r.amount
                    }
                r.id to ReservationCount(settled, counted, document?.number)
            }
        }

        const val COLUMNS =
            "r.id, r.fiscal_year, r.month, r.account_id, r.cost_center_id, r.business_line_id, r.amount, r.reference, " +
                "r.document_type, r.document_id, r.status, r.created_by, r.created_at, r.released_by, r.released_at, r.version"

        fun row(rs: ResultSet) =
            ReservationRow(
                id = rs.getObject("id", UUID::class.java),
                year = rs.getInt("fiscal_year"),
                month = rs.getInt("month"),
                cell =
                    BudgetCell(
                        rs.getObject("account_id", UUID::class.java),
                        rs.getObject("cost_center_id", UUID::class.java),
                        rs.getObject("business_line_id", UUID::class.java),
                    ),
                amount = rs.getLong("amount"),
                reference = rs.getString("reference"),
                documentType = rs.getString("document_type")?.let(BudgetDocumentType::valueOf),
                documentId = rs.getObject("document_id", UUID::class.java),
                status = ReservationStatus.valueOf(rs.getString("status")),
                createdBy = rs.getObject("created_by", UUID::class.java),
                createdAt = rs.instant("created_at"),
                releasedBy = rs.getObject("released_by", UUID::class.java),
                releasedAt = rs.instantOrNull("released_at"),
                version = rs.getLong("version"),
            )
    }
}
