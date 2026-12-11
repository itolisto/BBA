package com.bbacore.integrations.dte

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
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
import kotlin.math.abs

/** A line of a DTE's XML (BR-INT-009), valid: the description and the unit trimmed, the kind `B` or `S`, the taxes 0 when absent. */
internal class DteImportLine(
    val description: String,
    val unit: String,
    val kind: String,
    val quantity: Long,
    val total: Long,
    val vat: Long,
    val idp: Long,
    val otherTax: Long,
)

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
    /** An XML row only (slice 17-rest): the receiver's NIT, normalised, or null. */
    val receiverNit: String? = null,
    /** An XML row only (slice 17-rest): its 1 to 200 lines; empty for a CSV or XLSX row. */
    val lines: List<DteImportLine> = emptyList(),
) {
    /** BR-INT-007: the DTE's key, the NIT and the series and number ignoring case (as `dte_import_row_dte_uq`). */
    val key: String get() = "$issuerNit|${series.uppercase(Locale.ROOT)}|${number.uppercase(Locale.ROOT)}"
}

/** A file of an XML load, named in the import's audit event (BR-INT-009). */
internal class DteImportFile(
    val name: String,
    val sha256: String,
)

/** UC-INT-002's body, valid. */
internal class DteImportCommand(
    val fileName: String,
    val fileSha256: String?,
    val omittedRows: Int,
    val rows: List<DteImportRow>,
    val source: String = CSV,
    val files: List<DteImportFile> = emptyList(),
) {
    companion object {
        const val CSV = "CSV"
        const val XLSX = "XLSX"
        const val XML = "XML"
    }
}

/**
 * UC-INT-002: a batch of the DTEs of a SAT file, each DTE once per company (BR-INT-007); since slice 17-rest also an XLSX, or a load
 * of FEL XML files whose rows carry their lines (BR-INT-009). Lock order (UseCase-INT.md, "Lock order", "Import with lines"): a
 * transaction-level advisory lock per company, so two imports serialise and the skipped rows are exact; the batches of the earlier
 * rows the file finds annulled or gives lines to, `FOR NO KEY UPDATE` in id order; those rows in id order; then the new batch and its
 * rows, inserted; then the lines.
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
        val status: String,
        val lineCount: Int,
        val issueDate: LocalDate,
        val total: Long,
    )

    @Transactional
    @Suppress("LongMethod", "CyclomaticComplexMethod")
    fun import(
        command: DteImportCommand,
        session: CurrentSession,
    ): DteBatchResponse {
        // E6 (BR-INT-009): a row whose lines differ from its total by more than one cent; nothing is imported.
        command.rows.forEachIndexed { index, row ->
            if (row.lines.isNotEmpty()) {
                val sum = row.lines.sumOf { it.total }
                if (abs(sum - row.total) > LINES_TOLERANCE) {
                    throw ApiException(
                        IntErrorCode.INT_DTE_LINES_MISMATCH,
                        mapOf("row" to index + 1, "expected" to row.total, "actual" to sum),
                    )
                }
            }
        }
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
        val attach = linkedMapOf<UUID, Pair<Int, DteImportRow>>() // the stored row, with the request row whose lines it gets (A4)
        val conflicts = mutableListOf<DteConflict>()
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
                    // A4 and A5 (BR-INT-009): an XML's DTE stored pending with no lines gets the lines when it agrees, else conflicts.
                    if (row.lines.isNotEmpty() && stored.status == PENDIENTE && stored.lineCount == 0 && stored.id !in attach) {
                        val fields =
                            buildList {
                                if (stored.issueDate != row.issueDate) add(FIELD_ISSUE_DATE)
                                if (stored.total != row.total) add(FIELD_TOTAL)
                                if (stored.nit != row.issuerNit) add(FIELD_ISSUER_NIT)
                            }
                        if (fields.isEmpty()) attach[stored.id] = position to row else conflicts += DteConflict(position, stored.id, fields)
                    }
                }
                row.key in seenKeys || (row.authorization != null && row.authorization in seenAuthorizations) -> skipped += position
                else -> imported += position to row
            }
            seenKeys += row.key
            row.authorization?.let { seenAuthorizations += it }
        }

        // The earlier rows SAT now shows annulled or the file gives lines to: their batches, then the rows, each in id order.
        val annulled = mutableListOf<DteAnnulled>()
        val attached = mutableListOf<DteAttached>()
        val attachedLines = mutableListOf<Pair<UUID, DteImportRow>>()
        val changing = annul.keys + attach.keys
        if (changing.isNotEmpty()) {
            val earlierBatches = (annul.values.map { it.second.batchId } + earlier.filter { it.id in attach }.map { it.batchId }).distinct()
            val batches =
                jdbc
                    .sql(
                        "SELECT ${DteStore.BATCH_COLUMNS} FROM dte_import_batch WHERE tenant_id = :tenant AND id = ANY(:ids) " +
                            "ORDER BY id FOR NO KEY UPDATE",
                    ).param("tenant", tenant)
                    .param("ids", SqlArrayValue("uuid", *earlierBatches.toTypedArray()))
                    .query { rs, _ -> store.batchOf(rs) }
                    .list()
            val lockedAll =
                jdbc
                    .sql(
                        "SELECT ${DteStore.ROW_COLUMNS} FROM dte_import_row WHERE tenant_id = :tenant AND id = ANY(:ids) " +
                            "ORDER BY id FOR NO KEY UPDATE",
                    ).param("tenant", tenant)
                    .param("ids", SqlArrayValue("uuid", *changing.toTypedArray()))
                    .query { rs, _ -> store.rowOf(rs) }
                    .list()
            val locked = lockedAll.filter { it.id in annul && it.satStatus == VIGENTE }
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
                                it.idp ?: 0,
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
            // A4: under the lock the stored row is still pending with no lines (a record or a discard since leaves it skipped).
            lockedAll.filter { it.id in attach && it.status == DteStoredStatus.PENDIENTE && it.lineCount == 0 }.forEach { row ->
                val (position, file) = checkNotNull(attach[row.id])
                val updated =
                    jdbc
                        .sql(
                            "UPDATE dte_import_row SET line_count = :lines, receiver_nit = coalesce(receiver_nit, :receiver), " +
                                "version = version + 1, updated_at = :now, updated_by = :user WHERE tenant_id = :tenant AND id = :id " +
                                "AND status = 'PENDIENTE' AND line_count = 0",
                        ).param("lines", file.lines.size)
                        .param("receiver", file.receiverNit)
                        .param("now", now.toSqlTimestamp())
                        .param("user", session.userId)
                        .param("tenant", tenant)
                        .param("id", row.id)
                        .update()
                check(updated == 1) { "the row was locked pending with no lines, so the conditional update finds it" }
                attached += DteAttached(position, row.id, row.batchId)
                attachedLines += row.id to file
            }
            val touched = (annulled.map { it.batchId } + attached.map { it.batchId }).toSet()
            batches.filter { it.id in touched }.forEach { store.touch(it, now, session.userId) }
        }

        // Step 5: the batch, then its rows (the row's guard admits them only into a batch inserted by this transaction), then the lines.
        val batchId = UuidV7.generate(now)
        val dates = imported.map { it.second.issueDate }
        val total = imported.sumOf { it.second.total }
        val lineCount = imported.sumOf { it.second.lines.size } + attachedLines.sumOf { it.second.lines.size }
        jdbc
            .sql(
                "INSERT INTO dte_import_batch (id, tenant_id, source, file_name, file_sha256, line_count, attached_count, row_count, " +
                    "skipped_count, omitted_count, annulled_count, date_from, date_to, total, created_at, created_by, updated_at, " +
                    "updated_by) VALUES (:id, :tenant, :source, :fileName, :sha, :lines, :attached, :rows, :skipped, :omitted, " +
                    ":annulled, :from, :to, :total, :now, :user, :now, :user)",
            ).param("id", batchId)
            .param("tenant", tenant)
            .param("source", command.source)
            .param("fileName", command.fileName)
            .param("sha", command.fileSha256)
            .param("lines", lineCount)
            .param("attached", attached.size)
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
        val newRows = if (imported.isNotEmpty()) insertRows(batchId, imported, now, session.userId) else emptyList()
        val withLines = newRows.filter { it.second.lines.isNotEmpty() } + attachedLines
        if (withLines.isNotEmpty()) insertLines(withLines, now, session.userId)

        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "dte_import_batch.import",
                entityType = BATCH_ENTITY,
                entityId = batchId,
                after =
                    linkedMapOf(
                        "source" to command.source,
                        "fileName" to command.fileName,
                        "fileSha256" to command.fileSha256,
                        "files" to command.files.map { linkedMapOf("name" to it.name, "sha256" to it.sha256) }.takeIf { it.isNotEmpty() },
                        "imported" to imported.size,
                        "skipped" to skipped.size,
                        "omitted" to command.omittedRows,
                        "annulled" to annulled.map { it.rowId },
                        "lineCount" to lineCount,
                        "attached" to attached.map { it.rowId },
                        "conflicts" to conflicts.map { it.rowId },
                        "dateFrom" to dates.minOrNull()?.toString(),
                        "dateTo" to dates.maxOrNull()?.toString(),
                        "total" to total,
                    ),
            ),
        )
        val batch = checkNotNull(store.batch(batchId, DteLock.NONE))
        return store.responses(listOf(batch)).single().copy(
            importResult =
                DteImportResult(
                    imported.size,
                    skipped,
                    annulled.sortedBy { it.position },
                    attached.sortedBy { it.position },
                    conflicts.sortedBy { it.position },
                ),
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
        val columns =
            "r.id, r.batch_id, r.issuer_nit, r.series_key, r.number_key, r.dte_authorization, r.sat_status, r.status, r.line_count, " +
                "r.issue_date, r.total"
        return jdbc
            .sql(
                "SELECT $columns FROM dte_import_row r " +
                    "JOIN unnest(CAST(:nits AS text[]), CAST(:series AS text[]), CAST(:numbers AS text[])) " +
                    "AS k (nit, series_key, number_key) " +
                    "ON r.issuer_nit = k.nit AND r.series_key = k.series_key AND r.number_key = k.number_key WHERE r.tenant_id = :tenant " +
                    "AND r.status <> 'DESCARTADA' " +
                    "UNION SELECT $columns FROM dte_import_row r WHERE r.tenant_id = :tenant " +
                    "AND r.dte_authorization = ANY(:authorizations) " +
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
                    status = rs.getString("status"),
                    lineCount = rs.getInt("line_count"),
                    issueDate = rs.getObject("issue_date", LocalDate::class.java),
                    total = rs.getLong("total"),
                )
            }.list()
    }

    /** The batch's new rows in one statement, each at its position in the request; answers each row's id with its request row. */
    private fun insertRows(
        batchId: UUID,
        rows: List<Pair<Int, DteImportRow>>,
        now: Instant,
        user: UUID,
    ): List<Pair<UUID, DteImportRow>> {
        val ids = rows.map { UuidV7.generate(now) }
        val indexed = rows.indices.map { ids[it] to rows[it] }

        fun texts(pick: (Pair<UUID, Pair<Int, DteImportRow>>) -> Any?) =
            SqlArrayValue("text", *indexed.map { pick(it)?.toString() ?: "" }.toTypedArray())
        jdbc
            .sql(
                "INSERT INTO dte_import_row (id, tenant_id, batch_id, position, issuer_nit, issuer_name, dte_type, series, number, " +
                    "dte_authorization, issue_date, sat_status, currency, total, vat, idp, line_count, receiver_nit, created_at, " +
                    "created_by, updated_at, updated_by) " +
                    "SELECT CAST(u.id AS uuid), :tenant, :batch, CAST(u.position AS integer), u.nit, u.name, u.type, u.series, u.number, " +
                    "CAST(NULLIF(u.auth, '') AS uuid), CAST(u.issue_date AS date), u.sat, u.currency, CAST(u.total AS bigint), " +
                    "CAST(NULLIF(u.vat, '') AS bigint), CAST(NULLIF(u.idp, '') AS bigint), CAST(u.lines AS integer), " +
                    "NULLIF(u.receiver, ''), :now, :user, :now, :user " +
                    "FROM unnest(CAST(:ids AS text[]), CAST(:positions AS text[]), CAST(:nits AS text[]), CAST(:names AS text[]), " +
                    "CAST(:types AS text[]), CAST(:series AS text[]), CAST(:numbers AS text[]), CAST(:authorizations AS text[]), " +
                    "CAST(:dates AS text[]), CAST(:sats AS text[]), CAST(:currencies AS text[]), CAST(:totals AS text[]), " +
                    "CAST(:vats AS text[]), CAST(:idps AS text[]), CAST(:lines AS text[]), CAST(:receivers AS text[])) " +
                    "AS u (id, position, nit, name, type, series, number, auth, issue_date, sat, currency, total, vat, idp, lines, " +
                    "receiver) ORDER BY CAST(u.position AS integer)",
            ).param("tenant", TenantContext.require())
            .param("batch", batchId)
            .param("ids", texts { it.first })
            .param("positions", texts { it.second.first })
            .param("nits", texts { it.second.second.issuerNit })
            .param("names", texts { it.second.second.issuerName })
            .param("types", texts { it.second.second.dteType })
            .param("series", texts { it.second.second.series })
            .param("numbers", texts { it.second.second.number })
            .param("authorizations", texts { it.second.second.authorization })
            .param("dates", texts { it.second.second.issueDate })
            .param("sats", texts { it.second.second.satStatus })
            .param("currencies", texts { it.second.second.currency })
            .param("totals", texts { it.second.second.total })
            .param("vats", texts { it.second.second.vat })
            .param("idps", texts { it.second.second.idp })
            .param("lines", texts { it.second.second.lines.size })
            .param("receivers", texts { it.second.second.receiverNit })
            .param("now", now.toSqlTimestamp())
            .param("user", user)
            .update()
        return indexed.map { it.first to it.second.second }
    }

    /** The lines of [rows] (each row's id with the request row that carries them) in one statement, numbered from 1 (BR-INT-009). */
    private fun insertLines(
        rows: List<Pair<UUID, DteImportRow>>,
        now: Instant,
        user: UUID,
    ) {
        val lines = rows.flatMap { (id, row) -> row.lines.mapIndexed { index, line -> Triple(id, index + 1, line) } }

        fun texts(pick: (Triple<UUID, Int, DteImportLine>) -> Any) =
            SqlArrayValue("text", *lines.map { pick(it).toString() }.toTypedArray())
        jdbc
            .sql(
                "INSERT INTO dte_import_row_line (tenant_id, row_id, line_no, description, unit, kind, quantity, total, vat, idp, " +
                    "other_tax, created_at, created_by) " +
                    "SELECT :tenant, CAST(u.row_id AS uuid), CAST(u.line_no AS integer), u.description, u.unit, u.kind, " +
                    "CAST(u.quantity AS bigint), CAST(u.total AS bigint), CAST(u.vat AS bigint), CAST(u.idp AS bigint), " +
                    "CAST(u.other_tax AS bigint), :now, :user " +
                    "FROM unnest(CAST(:rows AS text[]), CAST(:numbers AS text[]), CAST(:descriptions AS text[]), CAST(:units AS text[]), " +
                    "CAST(:kinds AS text[]), CAST(:quantities AS text[]), CAST(:totals AS text[]), CAST(:vats AS text[]), " +
                    "CAST(:idps AS text[]), CAST(:others AS text[])) " +
                    "AS u (row_id, line_no, description, unit, kind, quantity, total, vat, idp, other_tax) " +
                    "ORDER BY u.row_id, CAST(u.line_no AS integer)",
            ).param("tenant", TenantContext.require())
            .param("rows", texts { it.first })
            .param("numbers", texts { it.second })
            .param("descriptions", texts { it.third.description })
            .param("units", texts { it.third.unit })
            .param("kinds", texts { it.third.kind })
            .param("quantities", texts { it.third.quantity })
            .param("totals", texts { it.third.total })
            .param("vats", texts { it.third.vat })
            .param("idps", texts { it.third.idp })
            .param("others", texts { it.third.otherTax })
            .param("now", now.toSqlTimestamp())
            .param("user", user)
            .update()
    }

    companion object {
        const val BATCH_ENTITY = "dte_import_batch"
        const val ROW_ENTITY = "dte_import_row"
        const val VIGENTE = "VIGENTE"
        const val ANULADO = "ANULADO"
        const val PENDIENTE = "PENDIENTE"
        const val FIELD_ISSUE_DATE = "issueDate"
        const val FIELD_TOTAL = "total"
        const val FIELD_ISSUER_NIT = "issuerNit"

        /** BR-INT-009: a DTE's lines add to its total within one cent. */
        const val LINES_TOLERANCE = 1L
    }
}
