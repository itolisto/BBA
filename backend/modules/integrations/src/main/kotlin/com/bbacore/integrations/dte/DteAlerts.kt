package com.bbacore.integrations.dte

import com.bbacore.integrations.api.DteAlertWindow
import com.bbacore.integrations.api.DteBatchAlerts
import com.bbacore.integrations.api.ReceivedDteAlerts
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.api.SupplierInvoices
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * `integrations.api.ReceivedDteAlerts` (UseCase-INT.md, "The alerts of every batch"). A row's alert is computed by the analysis
 * ([DteAnalysis.analysed], the one UC-INT-003's batch page counts with), never stored, so only the rows that can carry one are read
 * and analysed together, and only in the batches of the window (user, 2026-11-30: imported on or after today less 90 days):
 * 1. the window's batches, through `dte_import_batch_created_idx (tenant_id, created_at, id)`;
 * 2. their rows `PENDIENTE`, and their rows `REGISTRADA` whose DTE SAT shows annulled (`ANULADA_SAT_REGISTRADA` while their invoice
 *    is live), through `dte_import_row_batch_key (tenant_id, batch_id, position)`;
 * 3. their rows `REGISTRADA` whose invoice was voided since (analysed again as pending, UC-INT-003 A2), found from the invoices the
 *    company voided since the window opened (`SupplierInvoices.voided(since)`, few) through `dte_import_row_invoice_key`. A row's
 *    invoice is created by that row's own record (UC-INT-004 and UC-INT-005 record the invoice and link it in one transaction) after
 *    its batch was imported, and the link needs it live at commit, so an invoice voided before the window cannot be a window row's.
 * A row `DESCARTADA` analyses as `DESCARTADA` and one `REGISTRADA` whose invoice is live and whose DTE is valid as `REGISTRADA`, both
 * with no alert, so leaving them out changes no count.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class DteAlerts(
    private val jdbc: JdbcClient,
    private val store: DteStore,
    private val analysis: DteAnalysis,
    private val invoices: SupplierInvoices,
    private val clock: Clock,
) : ReceivedDteAlerts {
    private class WindowBatch(
        val id: UUID,
        val importedAt: Instant,
        val dateFrom: LocalDate?,
        val dateTo: LocalDate?,
    )

    override fun byBatch(): DteAlertWindow {
        val since = BusinessDate.today(clock).minusDays(ReceivedDteAlerts.WINDOW_DAYS)
        val from = since.atStartOfDay(BusinessDate.ZONE).toInstant()
        val tenant = TenantContext.require()
        val batches =
            jdbc
                .sql(
                    "SELECT id, created_at, date_from, date_to FROM dte_import_batch WHERE tenant_id = :tenant AND created_at >= :from " +
                        "ORDER BY created_at DESC, id DESC",
                ).param("tenant", tenant)
                .param("from", from.toSqlTimestamp())
                .query { rs, _ ->
                    WindowBatch(
                        id = rs.getObject("id", UUID::class.java),
                        importedAt = checkNotNull(rs.instantOrNull("created_at")),
                        dateFrom = rs.getObject("date_from", LocalDate::class.java),
                        dateTo = rs.getObject("date_to", LocalDate::class.java),
                    )
                }.list()
        if (batches.isEmpty()) return DteAlertWindow(since, emptyList())
        val candidates = candidates(batches.map { it.id }, from)
        val alerts =
            analysis
                .analysed(candidates)
                .zip(candidates)
                .filter { (analysed, _) -> analysed.row.alert != null }
                .groupingBy { (_, row) -> row.batchId }
                .eachCount()
        return DteAlertWindow(
            since,
            batches.mapNotNull { b -> alerts[b.id]?.let { DteBatchAlerts(b.id, b.importedAt, b.dateFrom, b.dateTo, it) } },
        )
    }

    /** The rows of [batchIds] (imported at or after [from]) that can carry an alert, each once, in batch and position order. */
    private fun candidates(
        batchIds: List<UUID>,
        from: Instant,
    ): List<StoredRow> {
        val tenant = TenantContext.require()
        val batches = SqlArrayValue("uuid", *batchIds.toTypedArray())
        val open =
            jdbc
                .sql(
                    "SELECT ${DteStore.ROW_COLUMNS} FROM dte_import_row WHERE tenant_id = :tenant AND batch_id = ANY(:batches) " +
                        "AND (status = 'PENDIENTE' OR (status = 'REGISTRADA' AND sat_status = 'ANULADO')) ORDER BY batch_id, position",
                ).param("tenant", tenant)
                .param("batches", batches)
                .query { rs, _ -> store.rowOf(rs) }
                .list()
        val voided = invoices.voided(from)
        val reopened =
            if (voided.isEmpty()) {
                emptyList()
            } else {
                jdbc
                    .sql(
                        "SELECT ${DteStore.ROW_COLUMNS} FROM dte_import_row WHERE tenant_id = :tenant AND invoice_id = ANY(:invoices) " +
                            "AND batch_id = ANY(:batches) AND status = 'REGISTRADA' AND sat_status <> 'ANULADO' ORDER BY batch_id, position",
                    ).param("tenant", tenant)
                    .param("invoices", SqlArrayValue("uuid", *voided.toTypedArray()))
                    .param("batches", batches)
                    .query { rs, _ -> store.rowOf(rs) }
                    .list()
            }
        return (open + reopened).sortedWith(compareBy<StoredRow> { it.batchId }.thenBy { it.position })
    }
}
