package com.bbacore.payroll.prl

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankAccounts
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PRL-050 (BR-PRL-033): "Lotes de nómina", the runs waiting for payment (`CERRADA`, and an advance's `APROBADA`) and the paid ones (`PAGADA`) with their method
 * split. A payroll read: `treasury` sits below `payroll` and needs nothing of it.
 */
@Service
internal class PayrollBatchService(
    private val jdbc: JdbcClient,
    private val bankAccounts: BankAccounts,
) {
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        session: CurrentSession,
    ): PayrollBatchListResponse {
        if (PrlPermissions.PAY !in session.permissions && PrlPermissions.READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PrlPermissions.PAY))
        }
        val conditions = mutableListOf("b.status = ANY(:status)")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        val statuses = request.filter(STATUS).ifEmpty { FILTER_STATUSES }
        params["status"] = SqlArrayValue("text", *statuses.toTypedArray())
        request.filter(KIND).takeIf { it.isNotEmpty() }?.let {
            conditions += "b.kind = ANY(:kind)"
            params["kind"] = SqlArrayValue("text", *it.toTypedArray())
        }
        request.filter(YEAR).singleOrNull()?.let {
            conditions += "b.period_end >= :yearStart AND b.period_end <= :yearEnd"
            params["yearStart"] = LocalDate.of(it.toInt(), 1, 1)
            params["yearEnd"] = LocalDate.of(it.toInt(), 12, 31)
        }
        request.filter(RUN_ID).singleOrNull()?.let {
            conditions += "b.run_id = :runId"
            params["runId"] = UUID.fromString(it)
        }
        val where = conditions.joinToString(" AND ")
        val order = (request.sort.map { orderOf(it) } + listOf("b.sort_id")).joinToString()
        val total =
            jdbc
                .sql("$BATCHES SELECT count(*) FROM b WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val rows =
            jdbc
                .sql("$BATCHES $SELECT WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ ->
                    Row(
                        id = rs.getObject("run_id", UUID::class.java),
                        sortId = rs.getObject("sort_id", UUID::class.java),
                        lotId = rs.getObject("lot_id", UUID::class.java),
                        lotNumber = rs.getString("lot_number"),
                        number = rs.getString("run_number"),
                        kind = RunKind.valueOf(rs.getString("kind")),
                        status = BatchStatus.valueOf(rs.getString("status")),
                        start = rs.getObject("start_date", LocalDate::class.java),
                        end = rs.getObject("period_end", LocalDate::class.java),
                        net = rs.getLong("net"),
                        plEntryNumber = rs.getString("pl_number"),
                        paymentId = rs.getObject("payment_id", UUID::class.java),
                        bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
                        paymentDate = rs.getObject("payment_date", LocalDate::class.java),
                        paymentAmount = rs.getLong("payment_amount"),
                        transferAmount = rs.getObject("transfer_amount", java.lang.Long::class.java)?.toLong(),
                        transferReference = rs.getString("transfer_reference"),
                        entryNumber = rs.getString("payment_entry_number"),
                        provisionEntryNumber = rs.getString("provision_number"),
                        caseCodes = rs.getString("case_codes"),
                    )
                }.list()
        val page = rows.take(request.size)
        val employees =
            employeesOfLots(page.mapNotNull { it.lotId }) + employeesOf(page.filter { it.lotId == null }.map { it.id })
        val cheques = chequesOf(page.mapNotNull { it.paymentId })
        val banks = bankAccounts.find(page.mapNotNull { it.bankAccountId }.toSet())
        return PayrollBatchListResponse(
            items = page.map { itemOf(it, employees[it.lotId ?: it.id].orEmpty(), cheques[it.paymentId], banks) },
            page = PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    /** Per lot and method: the lot's lines with a positive net and what they net, by the method the snapshot holds. */
    private fun employeesOfLots(lotIds: Collection<UUID>): Map<UUID, List<MethodTotal>> {
        if (lotIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT lot_id, method, count(*) AS n, sum(net) AS total FROM payroll_lot_line " +
                    "WHERE tenant_id = :tenant AND lot_id = ANY(:lots) AND net > 0 GROUP BY lot_id, method",
            ).param("tenant", TenantContext.require())
            .param("lots", SqlArrayValue("uuid", *lotIds.toTypedArray()))
            .query { rs, _ ->
                rs.getObject("lot_id", UUID::class.java) to MethodTotal(rs.getString("method"), rs.getInt("n"), rs.getLong("total"))
            }.list()
            .groupBy({ it.first }, { it.second })
    }

    private fun itemOf(
        row: Row,
        employees: List<MethodTotal>,
        cheques: MethodTotal?,
        banks: Map<UUID, com.bbacore.treasury.api.BankAccountRef>,
    ): PayrollBatchItem {
        val payable = employees.sumOf { it.count }
        val chequeCount: Int
        val chequeTotal: Long
        val transferTotal: Long
        val transferCount: Int
        if (row.status == BatchStatus.PAGADO && row.paymentId != null) {
            // Paid: what the live payment kept, never today's method (a later change of a file does not rewrite it).
            chequeCount = cheques?.count ?: 0
            chequeTotal = cheques?.total ?: 0
            transferTotal = row.transferAmount ?: (row.paymentAmount - chequeTotal)
            transferCount = payable - chequeCount
        } else {
            // Waiting: a forecast from each employee's method now (BR-PRL-033); an advance is always paid whole by transfer (BR-PRL-021).
            val cheque = employees.firstOrNull { it.method == CHEQUE }.takeIf { row.kind != RunKind.ANTICIPO }
            chequeCount = cheque?.count ?: 0
            chequeTotal = cheque?.total ?: 0
            transferCount = payable - chequeCount
            transferTotal = row.net - chequeTotal
        }
        return PayrollBatchItem(
            runId = row.id,
            number = row.number,
            lotId = row.lotId,
            lotNumber = row.lotNumber,
            kind = row.kind,
            period = BatchPeriod(row.start, row.end),
            status = row.status,
            netTotal = row.net,
            transferTotal = transferTotal,
            transferCount = transferCount,
            chequeTotal = chequeTotal,
            chequeCount = chequeCount,
            bankAccount = row.bankAccountId?.let { id -> banks[id]?.let { BatchBankAccount(id, it.name) } },
            transferReference = row.transferReference,
            paymentDate = row.paymentDate,
            entryNumber = row.entryNumber,
            plEntryNumber = row.plEntryNumber,
            provisionEntryNumber = row.provisionEntryNumber,
            heldCases =
                row.caseCodes
                    ?.split(',')
                    ?.filter { it.isNotEmpty() }
                    .orEmpty(),
        )
    }

    /** Per run and method: the employees with a positive net and what they net (the payment pays no one a zero or less). */
    private fun employeesOf(runIds: Collection<UUID>): Map<UUID, List<MethodTotal>> {
        if (runIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT run_id, payment_method, count(*) AS n, sum(net) AS total FROM (" +
                    "SELECT l.run_id, f.id, f.payment_method, sum(CASE WHEN l.concept = ANY(:gross) THEN l.amount " +
                    "WHEN l.concept = ANY(:deductions) THEN -l.amount ELSE 0 END) AS net " +
                    "FROM payroll_run_line l JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                    "WHERE l.tenant_id = :tenant AND l.run_id = ANY(:runs) GROUP BY l.run_id, f.id, f.payment_method) x " +
                    "WHERE net > 0 GROUP BY run_id, payment_method",
            ).param("tenant", TenantContext.require())
            .param("runs", SqlArrayValue("uuid", *runIds.toTypedArray()))
            .param("gross", SqlArrayValue("text", *Computation.GROSS.toTypedArray()))
            .param("deductions", SqlArrayValue("text", *Computation.DEDUCTIONS.toTypedArray()))
            .query { rs, _ ->
                rs.getObject("run_id", UUID::class.java) to
                    MethodTotal(rs.getString("payment_method"), rs.getInt("n"), rs.getLong("total"))
            }.list()
            .groupBy({ it.first }, { it.second })
    }

    private fun chequesOf(paymentIds: Collection<UUID>): Map<UUID, MethodTotal> {
        if (paymentIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT payment_id, count(*) AS n, sum(amount) AS total FROM payroll_payment_cheque " +
                    "WHERE tenant_id = :tenant AND payment_id = ANY(:payments) GROUP BY payment_id",
            ).param("tenant", TenantContext.require())
            .param("payments", SqlArrayValue("uuid", *paymentIds.toTypedArray()))
            .query { rs, _ -> rs.getObject("payment_id", UUID::class.java) to MethodTotal(CHEQUE, rs.getInt("n"), rs.getLong("total")) }
            .list()
            .toMap()
    }

    private fun orderOf(key: SortKey): String {
        val column =
            when (key.field) {
                "number" -> "coalesce(b.lot_number, b.run_number)"
                "periodStart" -> "b.start_date"
                else -> error("whitelisted by the list's spec")
            }
        return if (key.descending) "$column DESC" else column
    }

    private class Row(
        val id: UUID,
        val sortId: UUID,
        val lotId: UUID?,
        val lotNumber: String?,
        val number: String,
        val kind: RunKind,
        val status: BatchStatus,
        val start: LocalDate,
        val end: LocalDate,
        val net: Long,
        val plEntryNumber: String?,
        val paymentId: UUID?,
        val bankAccountId: UUID?,
        val paymentDate: LocalDate?,
        val paymentAmount: Long,
        val transferAmount: Long?,
        val transferReference: String?,
        val entryNumber: String?,
        val provisionEntryNumber: String?,
        val caseCodes: String?,
    )

    private class MethodTotal(
        val method: String,
        val count: Int,
        val total: Long,
    )

    companion object {
        const val STATUS = "status"
        const val KIND = "kind"
        const val YEAR = "year"
        const val RUN_ID = "runId"

        /** What the filter `status` accepts: a lot (or a run built before lots) waiting for its payment, or paid. */
        val FILTER_STATUSES = BatchStatus.entries.map { it.name }
        private const val CHEQUE = "CHEQUE"

        /**
         * The rows: every lot to pay or paid with an amount above 0 (a dropped lot and a zero lot are not listed), and a run built before
         * lots (no lot at all) that is closed with a net, paid, or an approved advance (BR-PRL-051, UC-PRL-050).
         */
        private const val BATCHES =
            "WITH b AS (SELECT r.id AS run_id, t.id AS lot_id, t.number AS lot_number, t.status AS status, r.number AS run_number, " +
                "r.kind, r.period_end, p.start_date, t.amount AS net, CAST(NULL AS text) AS pl_number, t.id AS sort_id, " +
                "(SELECT string_agg(f.employee_code, ',' ORDER BY f.employee_code) FROM payroll_lot_line x " +
                "JOIN payroll_employee f ON f.tenant_id = x.tenant_id AND f.id = x.payroll_employee_id " +
                "WHERE x.tenant_id = t.tenant_id AND x.lot_id = t.id AND x.source = 'CASE') AS case_codes " +
                "FROM payroll_lot t JOIN payroll_run r ON r.tenant_id = t.tenant_id AND r.id = t.run_id " +
                "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                "WHERE t.tenant_id = :tenant AND t.status IN ('POR_PAGAR', 'PAGADO') AND t.amount > 0 " +
                "UNION ALL " +
                "SELECT r.id, CAST(NULL AS uuid), CAST(NULL AS text), CASE WHEN r.status = 'PAGADA' THEN 'PAGADO' ELSE 'POR_PAGAR' END, " +
                "r.number, r.kind, r.period_end, p.start_date, r.net, e.number, r.id, CAST(NULL AS text) FROM payroll_run r " +
                "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                "LEFT JOIN journal_entry e ON e.tenant_id = r.tenant_id AND e.id = r.entry_id " +
                "WHERE r.tenant_id = :tenant AND r.net > 0 AND NOT EXISTS (SELECT 1 FROM payroll_lot t WHERE t.tenant_id = r.tenant_id " +
                "AND t.run_id = r.id) AND (r.status IN ('CERRADA', 'PAGADA') OR (r.status = 'APROBADA' AND r.kind = 'ANTICIPO'))) "
        private const val SELECT =
            "SELECT b.run_id, b.lot_id, b.lot_number, b.status, b.run_number, b.kind, b.period_end, b.start_date, b.net, b.pl_number, " +
                "b.sort_id, b.case_codes, y.id AS payment_id, y.bank_account_id, y.payment_date, coalesce(y.amount, " +
                "0) AS payment_amount, " +
                "y.transfer_amount, y.transfer_reference, ye.number AS payment_entry_number, " +
                "(SELECT pe.number FROM journal_entry pe WHERE pe.tenant_id = :tenant AND pe.document_type = 'PAYROLL_LOT' " +
                "AND pe.document_id = b.lot_id AND pe.status = 'POSTED' ORDER BY pe.id LIMIT 1) AS provision_number FROM b " +
                "LEFT JOIN payroll_payment y ON y.tenant_id = :tenant AND y.status = 'PAGADO' AND ((b.lot_id IS NOT " +
                "NULL AND y.lot_id = b.lot_id) " +
                "OR (b.lot_id IS NULL AND y.run_id = b.run_id AND y.lot_id IS NULL)) " +
                "LEFT JOIN journal_entry ye ON ye.tenant_id = :tenant AND ye.id = y.entry_id"
    }
}
