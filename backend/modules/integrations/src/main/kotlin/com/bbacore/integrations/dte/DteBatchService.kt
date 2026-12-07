package com.bbacore.integrations.dte

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.api.SupplierInvoices
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** UC-INT-001's filters, valid. */
internal class BatchFilter(
    val importedFrom: LocalDate?,
    val importedTo: LocalDate?,
    val q: String?,
)

/** UC-INT-003's filters, valid; the counts are always of the whole batch. */
internal class RowFilter(
    val states: Set<DteRowState>,
    val bulkReady: Boolean?,
    val alert: Boolean?,
    val q: String?,
)

/** UC-INT-001 (list the batches), UC-INT-003 (a batch with its analysed rows) and UC-INT-006 (discard a row). */
@Service
internal class DteBatchService(
    private val jdbc: JdbcClient,
    private val store: DteStore,
    private val analysis: DteAnalysis,
    private val invoices: SupplierInvoices,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /**
     * UC-INT-001: a page of the batches with the filters, ordered by [request]'s sort then the id (`dte_import_batch_created_idx`,
     * `_date_idx`), and the plain count under the filters (its `**Counts:**` line). The import dates are the business dates of
     * Guatemala, turned into the instants that bound `created_at`, so the index serves the range.
     */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: BatchFilter,
    ): ListResponse<DteBatchResponse> {
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.importedFrom?.let {
            conditions += "created_at >= :from"
            params["from"] = it.atStartOfDay(BusinessDate.ZONE).toInstant().toSqlTimestamp()
        }
        filter.importedTo?.let {
            conditions += "created_at < :to"
            params["to"] =
                it
                    .plusDays(1)
                    .atStartOfDay(BusinessDate.ZONE)
                    .toInstant()
                    .toSqlTimestamp()
        }
        filter.q?.let {
            conditions += "file_name ILIKE :q ESCAPE '\\'"
            params["q"] = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        val where = conditions.joinToString(" AND ")
        val key = request.sort.first()
        val direction = if (key.descending) " DESC" else " ASC"
        val order =
            when (key.field) {
                IMPORTED_AT -> "created_at$direction, id$direction"
                DATE_FROM -> "date_from$direction, id$direction"
                else -> error("not a sortable field: ${key.field}")
            }
        val rows =
            jdbc
                .sql("SELECT ${DteStore.BATCH_COLUMNS} FROM dte_import_batch WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> store.batchOf(rs) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM dte_import_batch WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        return ListResponse(
            store.responses(rows.take(request.size)),
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    /**
     * UC-INT-003: the batch, its counts per state and its rows analysed now, filtered, sorted and paged in memory (a batch holds at
     * most 2 000 rows, read whole through `dte_import_row_batch_key`). A read: nothing is written.
     */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        request: ListRequest,
        filter: RowFilter,
        session: CurrentSession,
    ): DteBatchResponse {
        val batch = store.batch(id, DteLock.NONE) ?: throw notFound()
        // The counts and the filters read the whole analysis, so they are the same for every reader; the page's rows are then cut to
        // what the session may see (DteAnalysis, "Visibility").
        val analysed = analysis.analysed(store.rows(id)).map { it.row }
        val counts = linkedMapOf<String, Int>()
        DteRowState.entries.forEach { state -> counts[state.name] = analysed.count { it.status == state } }
        counts[BULK_READY] = analysed.count { it.bulkReady }
        counts[ALERT] = analysed.count { it.alert != null }
        val folded = filter.q?.let(::fold)
        val matching =
            analysed.filter { row ->
                (filter.states.isEmpty() || row.status in filter.states) &&
                    (filter.bulkReady == null || row.bulkReady == filter.bulkReady) &&
                    (filter.alert == null || (row.alert != null) == filter.alert) &&
                    (
                        folded == null ||
                            listOf(row.issuer.nit, row.issuer.name, row.series, row.number).any { fold(it).contains(folded) }
                    )
            }
        val sorted = matching.sortedWith(comparator(request))
        val page = sorted.drop(request.offset).take(request.size).map { analysis.visible(it, session.permissions) }
        return store.responses(listOf(batch)).single().copy(
            counts = counts,
            rows =
                ListResponse(
                    page,
                    PageInfo(size = request.size, hasNext = sorted.size > request.offset + request.size, total = sorted.size.toLong()),
                ),
        )
    }

    /**
     * UC-INT-006. Lock order: the batch, then the row of that batch, both `FOR NO KEY UPDATE`. The row is analysed under its lock for
     * the state it had (the audit event); a discarded row and one recorded with a live invoice are refused (E4).
     */
    @Transactional
    fun discard(
        batchId: UUID,
        rowId: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): DteRowResponse {
        val batch = store.batch(batchId, DteLock.NO_KEY_UPDATE) ?: throw notFound() // E3
        val row = store.row(batchId, rowId, DteLock.NO_KEY_UPDATE) ?: throw notFound()
        if (row.version != expectedVersion) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E5
        }
        val had = analysis.analyse(listOf(row), session.permissions).single()
        if (row.status == DteStoredStatus.DESCARTADA) throw statusInvalid(DteRowState.DESCARTADA) // E4
        if (row.status == DteStoredStatus.REGISTRADA) {
            val live = row.invoiceId?.let { invoices.states(listOf(it))[it] }?.status in DteStore.LIVE_STATUSES
            if (live) throw statusInvalid(DteRowState.REGISTRADA) // E4; A1 when its invoice is voided or discarded
        }
        val now = clock.instant()
        val updated =
            jdbc
                .sql(
                    "UPDATE dte_import_row SET status = 'DESCARTADA', discard_reason = :reason, discarded_at = :now, " +
                        "discarded_by = :user, " +
                        "version = version + 1, updated_at = :now, updated_by = :user " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status <> 'DESCARTADA'",
                ).param("reason", reason)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", row.id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the row was locked, so the conditional update must find it" }
        store.touch(batch, now, session.userId)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "dte_import_row.discard",
                entityType = DteImportService.ROW_ENTITY,
                entityId = row.id,
                before = mapOf("status" to had.status.name),
                after =
                    linkedMapOf(
                        "batch" to batch.id,
                        "position" to row.position,
                        "nit" to row.issuerNit,
                        "series" to row.series,
                        "number" to row.number,
                        "state" to had.status.name,
                        "reason" to reason,
                    ),
            ),
        )
        val fresh = checkNotNull(store.row(batchId, rowId, DteLock.NONE))
        return analysis.analyse(listOf(fresh), session.permissions).single()
    }

    private fun comparator(request: ListRequest): Comparator<DteRowResponse> {
        val key = request.sort.first()
        val main: Comparator<DteRowResponse> =
            when (key.field) {
                ISSUE_DATE -> compareBy { it.issueDate }
                POSITION -> compareBy { it.position }
                ISSUER -> compareBy { fold(it.issuer.name) }
                TOTAL -> compareBy { it.total }
                else -> error("not a sortable field: ${key.field}")
            }
        // The ties by position, then the id: a stable order across pages.
        return (if (key.descending) main.reversed() else main).thenBy { it.position }.thenBy { it.id }
    }

    private fun statusInvalid(state: DteRowState) =
        ApiException(IntErrorCode.INT_ROW_STATUS_INVALID, mapOf("status" to state.name, "issues" to emptyList<String>()))

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val IMPORTED_AT = "importedAt"
        const val DATE_FROM = "dateFrom"
        const val ISSUE_DATE = "issueDate"
        const val POSITION = "position"
        const val ISSUER = "issuer"
        const val TOTAL = "total"
        const val BULK_READY = "bulkReady"
        const val ALERT = "alert"

        /** Lower case without the accents of Spanish (UC-INT-003's `q`: ignoring case and accents). */
        fun fold(text: String): String = text.lowercase().map { ACCENTS[it] ?: it }.joinToString("")

        private val ACCENTS = mapOf('á' to 'a', 'é' to 'e', 'í' to 'i', 'ó' to 'o', 'ú' to 'u', 'ü' to 'u', 'ñ' to 'n')
    }
}
