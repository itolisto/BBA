package com.bbacore.purchasing.pay

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.partners.api.Suppliers
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PAY-016, UC-PAY-017: the ISR withheld from suppliers (BR-PAY-005). Plain SQL, as the payments. The records are written by the
 * supplier payment's approval and void (`SupplierPaymentService`) and, from stage 3, by the payments to SAT; this class reads them
 * and keeps the SAT certificate, the only field a person writes.
 */
@Service
internal class IsrWithholdingService(
    private val jdbc: JdbcClient,
    private val suppliers: Suppliers,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val sourceType: String,
        val paymentId: UUID?,
        val paymentNumber: String?,
        val lineNo: Int,
        val supplierId: UUID,
        val invoiceId: UUID,
        val invoiceNumber: String,
        val dteSeries: String,
        val dteNumber: String,
        val base: Long,
        val suggested: Long,
        val amount: Long,
        val withholdingDate: LocalDate,
        val periodMonth: LocalDate,
        val dueDate: LocalDate,
        val certificateNumber: String?,
        val certificateDate: LocalDate?,
        val status: WithholdingStatus,
        val satPaymentId: UUID?,
        val satPaymentNumber: String?,
        val satPaymentStatus: String?,
        val version: Long,
    )

    // ---- UC-PAY-016 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-016. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: IsrWithholdingFilter,
    ): IsrWithholdingList {
        val today = BusinessDate.today(clock)
        val conditions = mutableListOf("w.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require(), "today" to today)
        filter.month?.let {
            conditions += "w.period_month = :month"
            params["month"] = it
        }
        filter.supplierId?.let {
            conditions += "w.supplier_id = :supplier"
            params["supplier"] = it
        }
        val statuses = filter.statuses.distinct()
        if (statuses.isNotEmpty()) {
            conditions += "w.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *statuses.map { it.name }.toTypedArray())
        }
        if (filter.overdue == true) conditions += "w.status = 'PENDIENTE_SAT' AND w.due_date < :today"
        if (filter.overdue == false) conditions += "NOT (w.status = 'PENDIENTE_SAT' AND w.due_date < :today)"
        filter.q?.let {
            conditions +=
                "(p.number ILIKE :q ESCAPE '\\' OR i.number ILIKE :q ESCAPE '\\' OR w.certificate_number ILIKE :q ESCAPE '\\')"
            params["q"] = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "withholdingDate" -> "w.withholding_date$direction"
                    "dueDate" -> "w.due_date$direction"
                    "amount" -> "w.amount$direction"
                    else -> error("not a sortable field: ${key.field}")
                }
            } + ", w.id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM isr_withholding w " +
                        "LEFT JOIN supplier_payment p ON p.tenant_id = w.tenant_id AND p.id = w.payment_id " +
                        "JOIN supplier_invoice i ON i.tenant_id = w.tenant_id AND i.id = w.invoice_id " +
                        "LEFT JOIN sat_payment s ON s.tenant_id = w.tenant_id AND s.id = w.sat_payment_id " +
                        "WHERE ${conditions.joinToString(" AND ")} ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return IsrWithholdingList(
            items = responses(rows.take(request.size), today),
            page = PageInfo(size = request.size, hasNext = rows.size > request.size),
            summary = summary(today),
        )
    }

    /** The summary over every `PENDIENTE_SAT` withholding of the company, in one grouped statement on `isr_withholding_pending_idx`. */
    private fun summary(today: LocalDate): IsrWithholdingSummary {
        val months =
            jdbc
                .sql(
                    "SELECT period_month, count(*) AS n, sum(amount) AS total, min(due_date) AS due FROM isr_withholding " +
                        "WHERE tenant_id = :tenant AND status = 'PENDIENTE_SAT' GROUP BY period_month ORDER BY period_month",
                ).param("tenant", TenantContext.require())
                .query { rs, _ ->
                    IsrPendingMonth(
                        month = rs.getObject("period_month", LocalDate::class.java),
                        count = rs.getLong("n"),
                        total = rs.getLong("total"),
                        dueDate = rs.getObject("due", LocalDate::class.java),
                        overdue = rs.getObject("due", LocalDate::class.java).isBefore(today),
                    )
                }.list()
        // A month's withholdings share their due date, which is the tenth business day of the next month (BR-TAX-025).
        val overdue = months.filter { it.overdue }
        return IsrWithholdingSummary(
            pendingCount = months.sumOf { it.count },
            pendingTotal = months.sumOf { it.total },
            overdueCount = overdue.sumOf { it.count },
            overdueTotal = overdue.sumOf { it.total },
            months = months,
        )
    }

    // ---- UC-PAY-017 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-017: sets, changes or clears (both null) the SAT certificate. The step and flow numbers are the use case's. */
    @Transactional
    fun certificate(
        id: UUID,
        expectedVersion: Long,
        number: String?,
        date: LocalDate?,
        session: CurrentSession,
    ): IsrWithholdingResponse {
        if (PayPermissions.ISR_WITHHOLDING_UPDATE !in session.permissions) {
            throw ApiException(
                AccessErrorCode.AUTH_FORBIDDEN,
                mapOf("permission" to PayPermissions.ISR_WITHHOLDING_UPDATE),
            ) // E1
        }
        val row = find(id, lock = true) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (row.status == WithholdingStatus.ANULADA) {
            throw ApiException(PayErrorCode.PAY_WITHHOLDING_STATUS_INVALID, mapOf("status" to row.status.name)) // E3
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        val today = BusinessDate.today(clock)
        if (date != null && (date.isAfter(today) || date.isBefore(row.withholdingDate))) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(
                        FieldError(
                            "certificateDate",
                            FieldErrorCode.OUT_OF_RANGE,
                            mapOf("min" to row.withholdingDate.toString(), "max" to today.toString()),
                        ),
                    ),
            ) // E2
        }
        val updated =
            jdbc
                .sql(
                    "UPDATE isr_withholding SET certificate_number = :number, certificate_date = :date, updated_at = :now, " +
                        "updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("number", number)
                .param("date", date)
                .param("now", clock.instant().toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the withholding was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "isr_withholding.update",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("certificateNumber" to row.certificateNumber, "certificateDate" to row.certificateDate?.toString()),
                after =
                    mapOf(
                        "certificateNumber" to number,
                        "certificateDate" to date?.toString(),
                        "payment" to row.paymentNumber,
                        "invoice" to row.invoiceNumber,
                        "source" to row.sourceType,
                    ),
            ),
        )
        return responses(listOf(checkNotNull(find(id, lock = false))), today).single()
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM isr_withholding w " +
                    "LEFT JOIN supplier_payment p ON p.tenant_id = w.tenant_id AND p.id = w.payment_id " +
                    "JOIN supplier_invoice i ON i.tenant_id = w.tenant_id AND i.id = w.invoice_id " +
                    "LEFT JOIN sat_payment s ON s.tenant_id = w.tenant_id AND s.id = w.sat_payment_id " +
                    "WHERE w.tenant_id = :tenant AND w.id = :id" + if (lock) " FOR NO KEY UPDATE OF w" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            sourceType = rs.getString("source_type"),
            paymentId = rs.getObject("payment_id", UUID::class.java),
            paymentNumber = rs.getString("payment_number"),
            lineNo = rs.getInt("line_no"),
            supplierId = rs.getObject("supplier_id", UUID::class.java),
            invoiceId = rs.getObject("invoice_id", UUID::class.java),
            invoiceNumber = rs.getString("invoice_number"),
            dteSeries = rs.getString("dte_series"),
            dteNumber = rs.getString("dte_number"),
            base = rs.getLong("base"),
            suggested = rs.getLong("suggested"),
            amount = rs.getLong("amount"),
            withholdingDate = rs.getObject("withholding_date", LocalDate::class.java),
            periodMonth = rs.getObject("period_month", LocalDate::class.java),
            dueDate = rs.getObject("due_date", LocalDate::class.java),
            certificateNumber = rs.getString("certificate_number"),
            certificateDate = rs.getObject("certificate_date", LocalDate::class.java),
            status = WithholdingStatus.valueOf(rs.getString("status")),
            satPaymentId = rs.getObject("sat_payment_id", UUID::class.java),
            satPaymentNumber = rs.getString("sat_number"),
            satPaymentStatus = rs.getString("sat_status"),
            version = rs.getLong("version"),
        )

    /** The answers of [rows], with the suppliers read in one call. */
    private fun responses(
        rows: List<Row>,
        today: LocalDate,
    ): List<IsrWithholdingResponse> {
        if (rows.isEmpty()) return emptyList()
        val supplierMap = suppliers.find(rows.map { it.supplierId }.distinct())
        return rows.map { row ->
            val supplier = supplierMap.getValue(row.supplierId)
            IsrWithholdingResponse(
                id = row.id,
                sourceType = row.sourceType,
                paymentId = row.paymentId,
                paymentNumber = row.paymentNumber,
                lineNo = row.lineNo,
                supplier = WithholdingSupplierRef(supplier.id, supplier.code, supplier.legalName, supplier.nit),
                invoice = WithholdingInvoiceRef(row.invoiceId, row.invoiceNumber, row.dteSeries, row.dteNumber),
                base = row.base,
                suggested = row.suggested,
                amount = row.amount,
                adjusted = row.amount != row.suggested,
                withholdingDate = row.withholdingDate,
                periodMonth = row.periodMonth,
                dueDate = row.dueDate,
                overdue = row.status == WithholdingStatus.PENDIENTE_SAT && row.dueDate.isBefore(today),
                certificateNumber = row.certificateNumber,
                certificateDate = row.certificateDate,
                status = row.status,
                satPayment =
                    row.satPaymentId?.let {
                        WithholdingSatRef(
                            it,
                            checkNotNull(row.satPaymentNumber),
                            checkNotNull(row.satPaymentStatus),
                        )
                    },
                version = row.version,
            )
        }
    }

    companion object {
        const val ENTITY = "isr_withholding"

        private const val COLUMNS =
            "w.id, w.source_type, w.payment_id, p.number AS payment_number, w.line_no, w.supplier_id, w.invoice_id, " +
                "i.number AS invoice_number, " +
                "i.dte_series, i.dte_number, w.base, w.suggested, w.amount, w.withholding_date, w.period_month, w.due_date, " +
                "w.certificate_number, w.certificate_date, w.status, w.sat_payment_id, s.number AS sat_number, s.status AS sat_status, " +
                "w.version"
    }
}
