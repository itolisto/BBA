package com.bbacore.sales.rec

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.LocalDate
import java.util.UUID

/**
 * UC-SAL-006: the receivables aged by customer at a date (BR-SAL-021). Aggregated from `sale` at each request: a credit sale counts at
 * `asOf` when it is dated on or before it, was never rejected by the certifier, and is not annulled on or before it (the business
 * date of the annulment, Guatemala); its balance is its total less the receipts that count at `asOf` (dated on or before it, posted
 * or voided after it); it is aged by `asOf - dueDate` days; a sale collected in full at `asOf` is left out. The stored
 * `customer_balance` is today's figure and cannot follow `asOf`, so it is not read here. The figures of one answer come from one
 * snapshot (repeatable read): the page, its count and its totals agree.
 */
@Service
internal class ReceivablesService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun aging(
        request: ListRequest,
        asOf: LocalDate,
        customerId: UUID?,
    ): ReceivablesResponse {
        val rows = items(asOf, customerId, request.sort, request.size + 1, request.offset)
        val totals = totals(asOf, customerId)
        return ReceivablesResponse(
            asOf = asOf,
            items = rows.take(request.size),
            totals = totals.second,
            page = PageInfo(size = request.size, hasNext = rows.size > request.size, total = totals.first),
        )
    }

    /** A4: every row and the totals as a CSV, audited as `report.export` in the transaction that read them. */
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun csv(
        sort: List<SortKey>,
        asOf: LocalDate,
        customerId: UUID?,
        session: CurrentSession,
    ): Csv {
        val csv =
            Csv().row(
                "Código",
                "Cliente",
                "NIT",
                "Estado",
                "Facturas",
                "Saldo",
                "Corriente",
                "1–30",
                "31–60",
                "61–90",
                "91–120",
                "Más de 120",
            )
        items(asOf, customerId, sort, limit = null, offset = 0).forEach {
            csv.row(
                it.customer.code,
                it.customer.legalName,
                it.customer.nit,
                it.customer.status,
                it.saleCount,
                Csv.money(it.total),
                Csv.money(it.current),
                Csv.money(it.due1To30),
                Csv.money(it.due31To60),
                Csv.money(it.due61To90),
                Csv.money(it.due91To120),
                Csv.money(it.dueOver120),
            )
        }
        totals(asOf, customerId).second.let {
            csv.row(
                "",
                "Totales",
                "",
                "",
                it.saleCount,
                Csv.money(it.total),
                Csv.money(it.current),
                Csv.money(it.due1To30),
                Csv.money(it.due31To60),
                Csv.money(it.due61To90),
                Csv.money(it.due91To120),
                Csv.money(it.dueOver120),
            )
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after =
                    mapOf(
                        "report" to REPORT,
                        "format" to "csv",
                        "asOf" to asOf.toString(),
                        "customerId" to customerId?.toString(),
                    ),
            ),
        )
        return csv
    }

    private fun items(
        asOf: LocalDate,
        customerId: UUID?,
        sort: List<SortKey>,
        limit: Int?,
        offset: Int,
    ): List<ReceivablesItem> {
        val order =
            sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "total" -> "a.total$direction"
                    "name" -> "c.legal_name$direction"
                    else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                }
            } + ", c.code, c.id"
        return jdbc
            .sql(
                "${aggregate(customerId)} SELECT c.id, c.code, c.legal_name, c.nit, c.status, a.sale_count, a.total, a.current_, " +
                    "a.d30, a.d60, a.d90, a.d120, a.over120 FROM agg a JOIN customer c ON c.tenant_id = :tenant AND c.id = a.customer_id " +
                    "ORDER BY $order" + if (limit != null) " LIMIT :limit OFFSET :offset" else "",
            ).params(params(asOf, customerId) + mapOf("limit" to limit, "offset" to offset))
            .query { rs, _ -> item(rs) }
            .list()
    }

    /**
     * The totals row of the aging at [asOf] (of [customerId], or of every customer when null) and the number of customers in it: the
     * statement of [aging], in the caller's transaction. `sales.api.ReceivablesTotal` reads the company's total before today here.
     */
    fun totals(
        asOf: LocalDate,
        customerId: UUID?,
    ): Pair<Long, ReceivablesAmounts> =
        jdbc
            .sql(
                "${aggregate(customerId)} SELECT count(*) AS customers, coalesce(sum(a.sale_count), 0) AS sale_count, " +
                    "coalesce(sum(a.total), 0) AS total, coalesce(sum(a.current_), 0) AS current_, coalesce(sum(a.d30), 0) AS d30, " +
                    "coalesce(sum(a.d60), 0) AS d60, coalesce(sum(a.d90), 0) AS d90, " +
                    "coalesce(sum(a.d120), 0) AS d120, coalesce(sum(a.over120), 0) AS over120 FROM agg a",
            ).params(params(asOf, customerId))
            .query { rs, _ ->
                rs.getLong("customers") to
                    ReceivablesAmounts(
                        saleCount = rs.getLong("sale_count"),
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
     * UC-SAL-025 (BR-SAL-032): the credit sales of [customerId] with a balance at [asOf], by the aging's own `open` rows (so the open
     * documents of a statement add up to its closing balance), by due date, then number and id; in the caller's transaction.
     */
    fun openSales(
        asOf: LocalDate,
        customerId: UUID,
    ): List<StatementOpenDocument> {
        val template = aggregate(customerId)
        val widened = template.replace(OPEN_SELECT, "SELECT s.id, s.number, s.sale_date, s.due_date, s.total, $OPEN_SELECT_TAIL")
        check(widened != template) { "the aging's open rows no longer start with their expected select" }
        return jdbc
            .sql("$widened SELECT id, number, sale_date, due_date, total, balance, days FROM open ORDER BY due_date, number, id")
            .params(params(asOf, customerId))
            .query { rs, _ ->
                StatementOpenDocument(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    date = rs.getObject("sale_date", LocalDate::class.java),
                    dueDate = rs.getObject("due_date", LocalDate::class.java),
                    total = rs.getLong("total"),
                    balance = rs.getLong("balance"),
                    daysPastDue = maxOf(0, rs.getInt("days")),
                )
            }.list()
    }

    private fun params(
        asOf: LocalDate,
        customerId: UUID?,
    ): Map<String, Any?> = mapOf("tenant" to TenantContext.require(), "asOf" to asOf, "customer" to customerId)

    private fun aggregate(customerId: UUID?): String =
        AGGREGATE_TEMPLATE
            .replace("SALE_FILTER", if (customerId != null) "AND s.customer_id = :customer " else "")
            .replace("RECEIPT_FILTER", if (customerId != null) "AND r.customer_id = :customer " else "")

    private fun item(rs: ResultSet) =
        ReceivablesItem(
            customer =
                ReceivablesCustomerRef(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("code"),
                    rs.getString("legal_name"),
                    rs.getString("nit"),
                    rs.getString("status"),
                ),
            saleCount = rs.getLong("sale_count"),
            total = rs.getLong("total"),
            current = rs.getLong("current_"),
            due1To30 = rs.getLong("d30"),
            due31To60 = rs.getLong("d60"),
            due61To90 = rs.getLong("d90"),
            due91To120 = rs.getLong("d120"),
            dueOver120 = rs.getLong("over120"),
        )

    companion object {
        /** The report's name in the `report.export` event (UC-SAL-006 A4). */
        const val REPORT = "RECEIVABLES_AGING"

        /** The head of the `open` rows' select, widened by [openSales] with the sale's own columns. */
        private const val OPEN_SELECT_TAIL = "s.customer_id, s.total - coalesce(pd.amount, 0) AS balance,"
        private const val OPEN_SELECT = "SELECT $OPEN_SELECT_TAIL"

        /**
         * The customers with a balance at `:asOf`, one row each: their credit sales with a balance at `:asOf` (the total less the
         * applications of the receipts dated on or before `:asOf` and posted, or voided after it; BR-SAL-021; 10a-2: and not returned
         * at `:asOf`, by a return dated on or before it and not voided by then, BR-SAL-022), summed by bucket of
         * days past due (0 or less: current). As measured, a scan of the tenant's sales (one customer's through `sale_customer_idx`),
         * the applications through `receipt_application_sale_idx` (plans in the migration `sal_receipt`), a receipt's returns by a hash anti
         * join over `receipt_return` (ReceiptReturnIndexPlanTest). `:customer` null means every customer.
         */
        const val AGGREGATE_TEMPLATE =
            "WITH paid AS (" +
                "SELECT x.sale_id, sum(x.amount) AS amount FROM receipt_application x " +
                "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                "WHERE x.tenant_id = :tenant AND r.receipt_date <= :asOf RECEIPT_FILTER" +
                "AND (r.status IN ('CONTABILIZADO', 'DEVUELTO') " +
                "OR (r.status = 'ANULADO' AND (r.voided_at AT TIME ZONE 'America/Guatemala')::date > :asOf)) " +
                "AND NOT EXISTS (SELECT 1 FROM receipt_return t WHERE t.tenant_id = r.tenant_id AND t.receipt_id = r.id " +
                "AND t.return_date <= :asOf " +
                "AND (t.status = 'REGISTRADA' OR (t.voided_at AT TIME ZONE 'America/Guatemala')::date > :asOf)) " +
                "GROUP BY x.sale_id" +
                "), open AS (" +
                "SELECT s.customer_id, s.total - coalesce(pd.amount, 0) AS balance, :asOf - s.due_date AS days FROM sale s " +
                "LEFT JOIN paid pd ON pd.sale_id = s.id " +
                "WHERE s.tenant_id = :tenant AND s.condition = 'CREDITO' AND s.sale_date <= :asOf AND s.fel_status <> 'RECHAZADO' " +
                "AND (s.status = 'EMITIDA' OR (s.voided_at AT TIME ZONE 'America/Guatemala')::date > :asOf) " +
                "AND s.total - coalesce(pd.amount, 0) > 0 " +
                "SALE_FILTER" +
                "), agg AS (" +
                "SELECT customer_id, count(*) AS sale_count, sum(balance) AS total, " +
                "coalesce(sum(balance) FILTER (WHERE days <= 0), 0) AS current_, " +
                "coalesce(sum(balance) FILTER (WHERE days BETWEEN 1 AND 30), 0) AS d30, " +
                "coalesce(sum(balance) FILTER (WHERE days BETWEEN 31 AND 60), 0) AS d60, " +
                "coalesce(sum(balance) FILTER (WHERE days BETWEEN 61 AND 90), 0) AS d90, " +
                "coalesce(sum(balance) FILTER (WHERE days BETWEEN 91 AND 120), 0) AS d120, " +
                "coalesce(sum(balance) FILTER (WHERE days > 120), 0) AS over120 " +
                "FROM open GROUP BY customer_id HAVING sum(balance) > 0" +
                ") "
    }
}
