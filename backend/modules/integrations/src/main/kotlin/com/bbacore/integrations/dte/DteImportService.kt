package com.bbacore.integrations.dte

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.purchasing.api.DteCandidate
import com.bbacore.purchasing.api.ReceivedDteChecks
import com.bbacore.purchasing.api.SupplierInvoices
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

/** A row of UC-INT-002's body, valid and normalised (the NIT as BR-SUP-007, the codes upper-cased). */
internal class DteImportRow(
    val issuerNit: String,
    val issuerName: String,
    val dteType: String,
    val series: String,
    val number: String,
    val authorization: UUID?,
    val issueDate: LocalDate,
    val satStatus: String,
    val currency: String,
    val total: Long,
    val vat: Long?,
    val idp: Long?,
) {
    /** BR-INT-007: the DTE's key, the NIT and the series and number ignoring case (as `dte_import_row_dte_uq`). */
    val key: String get() = "$issuerNit|${series.uppercase(Locale.ROOT)}|${number.uppercase(Locale.ROOT)}"
}

/** UC-INT-002's body, valid. */
internal class DteImportCommand(
    val fileName: String,
    val fileSha256: String?,
    val omittedRows: Int,
    val rows: List<DteImportRow>,
)

/**
 * UC-INT-002: a batch of the DTEs of a SAT file, each DTE once per company (BR-INT-007). Lock order (UseCase-INT.md, "Lock order"): a
 * transaction-level advisory lock per company, so two imports serialise and the skipped rows are exact; the batches of the earlier
 * rows the file finds annulled `FOR NO KEY UPDATE` in id order; those rows in id order; then the new batch and its rows, inserted.
 */
@Service
internal class DteImportService(
    private val jdbc: JdbcClient,
    private val store: DteStore,
    private val checks: ReceivedDteChecks,
    private val invoices: SupplierInvoices,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Earlier(
        val id: UUID,
        val batchId: UUID,
        val nit: String,
        val key: String,
        val authorization: UUID?,
        val satStatus: String,
    )

    @Transactional
    @Suppress("LongMethod", "CyclomaticComplexMethod")
    fun import(
        command: DteImportCommand,
        session: CurrentSession,
    ): DteBatchResponse {
        val tenant = TenantContext.require()
        val now = clock.instant()
        jdbc
            .sql("SELECT pg_advisory_xact_lock(hashtextextended('integrations.dte-import:' || CAST(:tenant AS text), 0))")
            .param("tenant", tenant)
            .query { _, _ -> 1 }
            .single()

        // Step 4: the request's DTEs already stored, by their key and by their authorisation, among the rows that are not discarded
        // (BR-INT-007 as revised 2026-11-28: a discarded row frees its DTE, which this import brings in again).
        val earlier = earlier(command.rows)
        val byKey = earlier.associateBy { it.key }
        val byAuthorization = earlier.filter { it.authorization != null }.associateBy { checkNotNull(it.authorization) }
        val seenKeys = mutableSetOf<String>()
        val seenAuthorizations = mutableSetOf<UUID>()
        val imported = mutableListOf<Pair<Int, DteImportRow>>()
        val skipped = mutableListOf<Int>()
        val annul = linkedMapOf<UUID, Pair<Int, Earlier>>() // the stored row, with the request position that found it annulled
        command.rows.forEachIndexed { index, row ->
            val position = index + 1
            val stored = byKey[row.key] ?: row.authorization?.let { byAuthorization[it] }
            when {
                stored != null -> {
                    skipped += position
                    // SAT's annulment reaches the stored row only when the NIT agrees too (Claude's choice, 2026-11-28, L1b): a file row
                    // that has a stored row's authorisation under another NIT is skipped (the authorisation index would refuse it) but
                    // annuls nothing, so a hand-made file cannot flag another issuer's DTE.
                    if (row.satStatus == ANULADO &&
                        stored.satStatus == VIGENTE &&
                        stored.nit == row.issuerNit &&
                        stored.id !in annul
                    ) {
                        annul[stored.id] = position to stored
                    }
                }
                row.key in seenKeys || (row.authorization != null && row.authorization in seenAuthorizations) -> skipped += position
                else -> imported += position to row
            }
            seenKeys += row.key
            row.authorization?.let { seenAuthorizations += it }
        }

        // The earlier rows SAT now shows annulled: their batches, then the rows, each in id order (BR-INT-007).
        val annulled = mutableListOf<DteAnnulled>()
        if (annul.isNotEmpty()) {
            val batches =
                jdbc
                    .sql(
                        "SELECT ${DteStore.BATCH_COLUMNS} FROM dte_import_batch WHERE tenant_id = :tenant AND id = ANY(:ids) " +
                            "ORDER BY id FOR NO KEY UPDATE",
                    ).param("tenant", tenant)
                    .param(
                        "ids",
                        SqlArrayValue(
                            "uuid",
                            *annul.values
                                .map { it.second.batchId }
                                .distinct()
                                .toTypedArray(),
                        ),
                    ).query { rs, _ -> store.batchOf(rs) }
                    .list()
            val locked =
                jdbc
                    .sql(
                        "SELECT ${DteStore.ROW_COLUMNS} FROM dte_import_row WHERE tenant_id = :tenant AND id = ANY(:ids) " +
                            "ORDER BY id FOR NO KEY UPDATE",
                    ).param("tenant", tenant)
                    .param("ids", SqlArrayValue("uuid", *annul.keys.toTypedArray()))
                    .query { rs, _ -> store.rowOf(rs) }
                    .list()
                    .filter { it.satStatus == VIGENTE }
            if (locked.isNotEmpty()) {
                val updated =
                    jdbc
                        .sql(
                            "UPDATE dte_import_row SET sat_status = 'ANULADO', sat_status_changed_at = :now, version = version + 1, " +
                                "updated_at = :now, updated_by = :user WHERE tenant_id = :tenant AND id = ANY(:ids) AND sat_status = " +
                                "'VIGENTE'",
                        ).param("now", now.toSqlTimestamp())
                        .param("user", session.userId)
                        .param("tenant", tenant)
                        .param("ids", SqlArrayValue("uuid", *locked.map { it.id }.toTypedArray()))
                        .update()
                check(updated == locked.size) { "the rows were locked, so the conditional update finds each" }
                val touched = locked.map { it.batchId }.toSet()
                batches.filter { it.id in touched }.forEach { store.touch(it, now, session.userId) }
                // The live invoice of each: the one it was recorded as, else one recorded by hand (UC-INT-003's duplicate).
                val linked = invoices.states(locked.mapNotNull { it.invoiceId })
                val found =
                    checks.check(
                        locked.map {
                            DteCandidate(
                                it.id,
                                it.issuerNit,
                                it.series,
                                it.number,
                                it.authorization,
                                it.issueDate,
                                it.dteType,
                                it.total,
                                it.vat,
                            )
                        },
                    )
                locked.forEach { row ->
                    val live =
                        row.invoiceId
                            ?.let { linked[it] }
                            ?.takeIf { it.status in DteStore.LIVE_STATUSES }
                            ?.number
                            ?: found[row.id]?.duplicate?.number
                    audit.write(
                        AuditEvent(
                            actor = AuditActor.User(session.userId),
                            action = "dte_import_row.sat_annulled",
                            entityType = ROW_ENTITY,
                            entityId = row.id,
                            before = mapOf("satStatus" to VIGENTE),
                            after =
                                linkedMapOf(
                                    "batch" to row.batchId,
                                    "nit" to row.issuerNit,
                                    "series" to row.series,
                                    "number" to row.number,
                                    "satStatus" to ANULADO,
                                    "invoice" to live,
                                ),
                            severity = AuditSeverity.WARNING,
                        ),
                    )
                    annulled += DteAnnulled(checkNotNull(annul[row.id]).first, row.id, row.batchId)
                }
            }
        }

        // Step 5: the batch, then its rows (the row's guard admits them only into a batch inserted by this transaction).
        val batchId = UuidV7.generate(now)
        val dates = imported.map { it.second.issueDate }
        val total = imported.sumOf { it.second.total }
        jdbc
            .sql(
                "INSERT INTO dte_import_batch (id, tenant_id, source, file_name, file_sha256, row_count, skipped_count, omitted_count, " +
                    "annulled_count, date_from, date_to, total, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, " +
                    "'CSV', :fileName, :sha, :rows, :skipped, :omitted, :annulled, :from, :to, :total, :now, :user, :now, :user)",
            ).param("id", batchId)
            .param("tenant", tenant)
            .param("fileName", command.fileName)
            .param("sha", command.fileSha256)
            .param("rows", imported.size)
            .param("skipped", skipped.size)
            .param("omitted", command.omittedRows)
            .param("annulled", annulled.size)
            .param("from", dates.minOrNull())
            .param("to", dates.maxOrNull())
            .param("total", total)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        if (imported.isNotEmpty()) insertRows(batchId, imported, now, session.userId)

        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "dte_import_batch.import",
                entityType = BATCH_ENTITY,
                entityId = batchId,
                after =
                    linkedMapOf(
                        "source" to "CSV",
                        "fileName" to command.fileName,
                        "fileSha256" to command.fileSha256,
                        "imported" to imported.size,
                        "skipped" to skipped.size,
                        "omitted" to command.omittedRows,
                        "annulled" to annulled.map { it.rowId },
                        "dateFrom" to dates.minOrNull()?.toString(),
                        "dateTo" to dates.maxOrNull()?.toString(),
                        "total" to total,
                    ),
            ),
        )
        val batch = checkNotNull(store.batch(batchId, DteLock.NONE))
        return store.responses(listOf(batch)).single().copy(
            importResult = DteImportResult(imported.size, skipped, annulled.sortedBy { it.position }),
        )
    }

    /**
     * The stored rows that are not `DESCARTADA` and have one of the request's keys or authorisations (`dte_import_row_dte_uq`,
     * `_authorization_uq`, both partial on `status <> 'DESCARTADA'`: the predicate is written literally in both halves so the planner
     * can use them).
     */
    private fun earlier(rows: List<DteImportRow>): List<Earlier> {
        val keys = rows.map { Triple(it.issuerNit, it.series.uppercase(Locale.ROOT), it.number.uppercase(Locale.ROOT)) }.distinct()
        val authorizations = rows.mapNotNull { it.authorization }.distinct()
        return jdbc
            .sql(
                "SELECT r.id, r.batch_id, r.issuer_nit, r.series_key, r.number_key, r.dte_authorization, r.sat_status " +
                    "FROM dte_import_row r " +
                    "JOIN unnest(CAST(:nits AS text[]), CAST(:series AS text[]), CAST(:numbers AS text[])) " +
                    "AS k (nit, series_key, number_key) " +
                    "ON r.issuer_nit = k.nit AND r.series_key = k.series_key AND r.number_key = k.number_key WHERE r.tenant_id = :tenant " +
                    "AND r.status <> 'DESCARTADA' " +
                    "UNION SELECT r.id, r.batch_id, r.issuer_nit, r.series_key, r.number_key, r.dte_authorization, r.sat_status " +
                    "FROM dte_import_row r WHERE r.tenant_id = :tenant AND r.dte_authorization = ANY(:authorizations) " +
                    "AND r.status <> 'DESCARTADA' ORDER BY 1",
            ).param("tenant", TenantContext.require())
            .param("nits", SqlArrayValue("text", *keys.map { it.first }.toTypedArray()))
            .param("series", SqlArrayValue("text", *keys.map { it.second }.toTypedArray()))
            .param("numbers", SqlArrayValue("text", *keys.map { it.third }.toTypedArray()))
            .param("authorizations", SqlArrayValue("uuid", *authorizations.toTypedArray()))
            .query { rs, _ ->
                Earlier(
                    id = rs.getObject("id", UUID::class.java),
                    batchId = rs.getObject("batch_id", UUID::class.java),
                    nit = rs.getString("issuer_nit"),
                    key = "${rs.getString("issuer_nit")}|${rs.getString("series_key")}|${rs.getString("number_key")}",
                    authorization = rs.getObject("dte_authorization", UUID::class.java),
                    satStatus = rs.getString("sat_status"),
                )
            }.list()
    }

    /** The batch's new rows in one statement, each at its position in the request. */
    private fun insertRows(
        batchId: UUID,
        rows: List<Pair<Int, DteImportRow>>,
        now: Instant,
        user: UUID,
    ) {
        fun texts(pick: (Pair<Int, DteImportRow>) -> Any?) = SqlArrayValue("text", *rows.map { pick(it)?.toString() ?: "" }.toTypedArray())
        jdbc
            .sql(
                "INSERT INTO dte_import_row (id, tenant_id, batch_id, position, issuer_nit, issuer_name, dte_type, series, number, " +
                    "dte_authorization, issue_date, sat_status, currency, total, vat, idp, created_at, created_by, updated_at, " +
                    "updated_by) " +
                    "SELECT CAST(u.id AS uuid), :tenant, :batch, CAST(u.position AS integer), u.nit, u.name, u.type, u.series, u.number, " +
                    "CAST(NULLIF(u.auth, '') AS uuid), CAST(u.issue_date AS date), u.sat, u.currency, CAST(u.total AS bigint), " +
                    "CAST(NULLIF(u.vat, '') AS bigint), CAST(NULLIF(u.idp, '') AS bigint), :now, :user, :now, :user " +
                    "FROM unnest(CAST(:ids AS text[]), CAST(:positions AS text[]), CAST(:nits AS text[]), CAST(:names AS text[]), " +
                    "CAST(:types AS text[]), CAST(:series AS text[]), CAST(:numbers AS text[]), CAST(:authorizations AS text[]), " +
                    "CAST(:dates AS text[]), CAST(:sats AS text[]), CAST(:currencies AS text[]), CAST(:totals AS text[]), " +
                    "CAST(:vats AS text[]), CAST(:idps AS text[])) AS u (id, position, nit, name, type, series, number, auth, " +
                    "issue_date, sat, currency, total, vat, idp) ORDER BY CAST(u.position AS integer)",
            ).param("tenant", TenantContext.require())
            .param("batch", batchId)
            .param("ids", texts { UuidV7.generate(now) })
            .param("positions", texts { it.first })
            .param("nits", texts { it.second.issuerNit })
            .param("names", texts { it.second.issuerName })
            .param("types", texts { it.second.dteType })
            .param("series", texts { it.second.series })
            .param("numbers", texts { it.second.number })
            .param("authorizations", texts { it.second.authorization })
            .param("dates", texts { it.second.issueDate })
            .param("sats", texts { it.second.satStatus })
            .param("currencies", texts { it.second.currency })
            .param("totals", texts { it.second.total })
            .param("vats", texts { it.second.vat })
            .param("idps", texts { it.second.idp })
            .param("now", now.toSqlTimestamp())
            .param("user", user)
            .update()
    }

    companion object {
        const val BATCH_ENTITY = "dte_import_batch"
        const val ROW_ENTITY = "dte_import_row"
        const val VIGENTE = "VIGENTE"
        const val ANULADO = "ANULADO"
    }
}
