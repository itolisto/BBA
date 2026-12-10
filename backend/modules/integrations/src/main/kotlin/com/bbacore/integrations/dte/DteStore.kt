package com.bbacore.integrations.dte

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.api.SupplierInvoices
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

internal class StoredBatch(
    val id: UUID,
    val source: String,
    val fileName: String,
    val fileSha256: String?,
    val lineCount: Int,
    val attachedCount: Int,
    val rowCount: Int,
    val skippedCount: Int,
    val omittedCount: Int,
    val annulledCount: Int,
    val dateFrom: LocalDate?,
    val dateTo: LocalDate?,
    val total: Long,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

internal class StoredRow(
    val id: UUID,
    val batchId: UUID,
    val position: Int,
    val issuerNit: String,
    val issuerName: String,
    val dteType: String,
    val series: String,
    val number: String,
    val authorization: UUID?,
    val issueDate: LocalDate,
    val satStatus: String,
    val satStatusChangedAt: Instant?,
    val currency: String,
    val total: Long,
    val vat: Long?,
    val idp: Long?,
    val lineCount: Int,
    val receiverNit: String?,
    val status: DteStoredStatus,
    val invoiceId: UUID?,
    val recordedAt: Instant?,
    val recordedBy: UUID?,
    val discardReason: String?,
    val discardedAt: Instant?,
    val discardedBy: UUID?,
    val version: Long,
)

/** Lock strength of a read (db/CLAUDE.md, "Queries"). */
internal enum class DteLock(
    val sql: String,
) {
    NONE(""),
    NO_KEY_UPDATE(" FOR NO KEY UPDATE"),
}

/**
 * The reads of the received DTEs' two tables (`integrations.dte`, owner of `dte_import_batch` and `dte_import_row`), and the batch's
 * shape built from them. Plain SQL: the batch and its rows are guarded records written with a lock and a conditional update
 * (backend/CLAUDE.md, "Persistence"). Every query names the tenant.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class DteStore(
    private val jdbc: JdbcClient,
    private val invoices: SupplierInvoices,
    private val actors: ActorDirectory,
) {
    fun batch(
        id: UUID,
        lock: DteLock,
    ): StoredBatch? =
        jdbc
            .sql("SELECT $BATCH_COLUMNS FROM dte_import_batch WHERE tenant_id = :tenant AND id = :id${lock.sql}")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> batchOf(rs) }
            .optional()
            .orElse(null)

    /** A batch's rows, whole, in position order: unique within the batch (`dte_import_row_batch_key`), so no tiebreaker is needed. */
    fun rows(batchId: UUID): List<StoredRow> =
        jdbc
            .sql("SELECT $ROW_COLUMNS FROM dte_import_row WHERE tenant_id = :tenant AND batch_id = :batch ORDER BY position")
            .param("tenant", TenantContext.require())
            .param("batch", batchId)
            .query { rs, _ -> rowOf(rs) }
            .list()

    /**
     * UC-INT-008: the rows of the issuer [nit] issued from [from] to [to], from every batch, the discarded ones included, newest first
     * (`dte_import_row_issuer_idx`; the caller sorts again in memory).
     */
    fun rowsOfIssuer(
        nit: String,
        from: LocalDate,
        to: LocalDate,
    ): List<StoredRow> =
        jdbc
            .sql(
                "SELECT $ROW_COLUMNS FROM dte_import_row WHERE tenant_id = :tenant AND issuer_nit = :nit " +
                    "AND issue_date BETWEEN :from AND :to ORDER BY issue_date DESC, id DESC",
            ).param("tenant", TenantContext.require())
            .param("nit", nit)
            .param("from", from)
            .param("to", to)
            .query { rs, _ -> rowOf(rs) }
            .list()

    /** The batches of [ids], by id, unlocked (UC-INT-008's rows name them). */
    fun batches(ids: Collection<UUID>): Map<UUID, StoredBatch> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql("SELECT $BATCH_COLUMNS FROM dte_import_batch WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id")
                .param("tenant", TenantContext.require())
                .param("ids", ids.toSet())
                .query { rs, _ -> batchOf(rs) }
                .list()
                .associateBy { it.id }
        }

    /** The row [id] of the batch [batchId] (null when it is of another batch or none). */
    fun row(
        batchId: UUID,
        id: UUID,
        lock: DteLock,
    ): StoredRow? =
        jdbc
            .sql("SELECT $ROW_COLUMNS FROM dte_import_row WHERE tenant_id = :tenant AND id = :id AND batch_id = :batch${lock.sql}")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .param("batch", batchId)
            .query { rs, _ -> rowOf(rs) }
            .optional()
            .orElse(null)

    /**
     * The rows among [ids] of the batch [batchId], in id order: with [lock] they are locked in that order (UseCase-INT.md, "Lock
     * order": the batch, then its rows in id order). An id that is not a row of the batch is missing.
     */
    fun rowsByIds(
        batchId: UUID,
        ids: Collection<UUID>,
        lock: DteLock,
    ): List<StoredRow> =
        jdbc
            .sql(
                "SELECT $ROW_COLUMNS FROM dte_import_row WHERE tenant_id = :tenant AND batch_id = :batch AND id = ANY(:ids) " +
                    "ORDER BY id${lock.sql}",
            ).param("tenant", TenantContext.require())
            .param("batch", batchId)
            .param("ids", SqlArrayValue("uuid", *ids.toSet().toTypedArray()))
            .query { rs, _ -> rowOf(rs) }
            .list()

    /** Raises the batch's version, which it holds locked: a change of one of its rows (UseCase-INT.md, "Entities"). */
    fun touch(
        batch: StoredBatch,
        now: Instant,
        user: UUID,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE dte_import_batch SET version = version + 1, updated_at = :now, updated_by = :user " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("now", now.toSqlTimestamp())
                .param("user", user)
                .param("tenant", TenantContext.require())
                .param("id", batch.id)
                .param("version", batch.version)
                .update()
        check(updated == 1) { "the batch was locked, so the conditional update must find it" }
    }

    /**
     * The batches' shape (UseCase-INT.md, "The batch's shape"): `recordedCount` (rows `REGISTRADA` whose invoice is live) and
     * `discardedCount` from one aggregate over the batches' rows (`dte_import_row_batch_key`) and one read of the linked invoices'
     * states through `purchasing.api.SupplierInvoices` (purchasing voids an invoice without knowing its row, so it is never stored);
     * the importers' names in one call.
     */
    fun responses(batches: List<StoredBatch>): List<DteBatchResponse> {
        if (batches.isEmpty()) return emptyList()

        class Tally(
            val discarded: Int,
            val invoices: List<UUID>,
        )
        val tallies =
            jdbc
                .sql(
                    "SELECT batch_id, count(*) FILTER (WHERE status = 'DESCARTADA') AS discarded, " +
                        "coalesce(array_agg(invoice_id) FILTER (WHERE status = 'REGISTRADA'), '{}') AS invoices " +
                        "FROM dte_import_row WHERE tenant_id = :tenant AND batch_id = ANY(:batches) GROUP BY batch_id ORDER BY batch_id",
                ).param("tenant", TenantContext.require())
                .param("batches", SqlArrayValue("uuid", *batches.map { it.id }.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("batch_id", UUID::class.java) to
                        Tally(rs.getInt("discarded"), (rs.getArray("invoices").array as Array<*>).map { it as UUID })
                }.list()
                .toMap()
        val states = invoices.states(tallies.values.flatMap { it.invoices })
        val names = actors.namesOf(batches.mapNotNull { it.createdBy }.toSet())
        return batches.map { b ->
            val tally = tallies[b.id]
            DteBatchResponse(
                id = b.id,
                version = b.version,
                source = b.source,
                fileName = b.fileName,
                fileSha256 = b.fileSha256,
                lineCount = b.lineCount,
                attachedCount = b.attachedCount,
                rowCount = b.rowCount,
                skippedCount = b.skippedCount,
                omittedCount = b.omittedCount,
                annulledCount = b.annulledCount,
                dateFrom = b.dateFrom,
                dateTo = b.dateTo,
                total = b.total,
                recordedCount = tally?.invoices?.count { states[it]?.status in LIVE_STATUSES } ?: 0,
                discardedCount = tally?.discarded ?: 0,
                importedBy = DtePerson(checkNotNull(b.createdBy), names[b.createdBy]),
                createdAt = b.createdAt,
                createdBy = b.createdBy,
                updatedAt = b.updatedAt,
                updatedBy = b.updatedBy,
            )
        }
    }

    fun batchOf(rs: ResultSet): StoredBatch =
        StoredBatch(
            id = rs.getObject("id", UUID::class.java),
            source = rs.getString("source"),
            fileName = rs.getString("file_name"),
            fileSha256 = rs.getString("file_sha256"),
            lineCount = rs.getInt("line_count"),
            attachedCount = rs.getInt("attached_count"),
            rowCount = rs.getInt("row_count"),
            skippedCount = rs.getInt("skipped_count"),
            omittedCount = rs.getInt("omitted_count"),
            annulledCount = rs.getInt("annulled_count"),
            dateFrom = rs.getObject("date_from", LocalDate::class.java),
            dateTo = rs.getObject("date_to", LocalDate::class.java),
            total = rs.getLong("total"),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    fun rowOf(rs: ResultSet): StoredRow =
        StoredRow(
            id = rs.getObject("id", UUID::class.java),
            batchId = rs.getObject("batch_id", UUID::class.java),
            position = rs.getInt("position"),
            issuerNit = rs.getString("issuer_nit"),
            issuerName = rs.getString("issuer_name"),
            dteType = rs.getString("dte_type"),
            series = rs.getString("series"),
            number = rs.getString("number"),
            authorization = rs.getObject("dte_authorization", UUID::class.java),
            issueDate = rs.getObject("issue_date", LocalDate::class.java),
            satStatus = rs.getString("sat_status"),
            satStatusChangedAt = rs.instantOrNull("sat_status_changed_at"),
            currency = rs.getString("currency"),
            total = rs.getLong("total"),
            vat = rs.getObject("vat", java.lang.Long::class.java)?.toLong(),
            idp = rs.getObject("idp", java.lang.Long::class.java)?.toLong(),
            lineCount = rs.getInt("line_count"),
            receiverNit = rs.getString("receiver_nit"),
            status = DteStoredStatus.valueOf(rs.getString("status")),
            invoiceId = rs.getObject("invoice_id", UUID::class.java),
            recordedAt = rs.instantOrNull("recorded_at"),
            recordedBy = rs.getObject("recorded_by", UUID::class.java),
            discardReason = rs.getString("discard_reason"),
            discardedAt = rs.instantOrNull("discarded_at"),
            discardedBy = rs.getObject("discarded_by", UUID::class.java),
            version = rs.getLong("version"),
        )

    companion object {
        const val LIVE = "CONTABILIZADA"

        /** A live invoice (BR-PAY-002 as revised, slice 12c): posted, or waiting for its authorisation; not voided nor discarded. */
        val LIVE_STATUSES = setOf(LIVE, "PENDIENTE_AUTORIZACION", "DIFERENCIA_RECHAZADA")
        const val BATCH_COLUMNS =
            "id, source, file_name, file_sha256, line_count, attached_count, row_count, skipped_count, omitted_count, annulled_count, " +
                "date_from, date_to, total, " +
                "version, created_at, created_by, updated_at, updated_by"
        const val ROW_COLUMNS =
            "id, batch_id, position, issuer_nit, issuer_name, dte_type, series, number, dte_authorization, issue_date, sat_status, " +
                "sat_status_changed_at, currency, total, vat, idp, status, invoice_id, recorded_at, recorded_by, discard_reason, " +
                "discarded_at, discarded_by, version, line_count, receiver_nit"
    }
}
