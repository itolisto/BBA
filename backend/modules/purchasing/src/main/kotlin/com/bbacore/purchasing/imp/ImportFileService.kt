package com.bbacore.purchasing.imp

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.ExchangeRates
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.Suppliers
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.api.PurchasableProducts
import com.bbacore.purchasing.pay.PayErrorCode
import com.bbacore.purchasing.pur.PurErrorCode
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PUR-020..026: the import files, their DUCAs and their advances (BR-PUR-015..017, BR-PUR-021, slice 16c). Plain SQL with a lock
 * and a conditional update for every write; the database keeps the same rules (migration `pur_import_file`: `import_file_guard`,
 * `import_file_line_guard`, `import_duca_guard`, `import_file_advance_guard`, the deferred `import_duca_agrees`). The close, its
 * approval, the allocation and the stock are slice 16d's.
 *
 * Lock order: a file's writers lock the file `FOR NO KEY UPDATE` first; a DUCA's record then takes the rate `FOR SHARE`, the roles'
 * accounts `FOR SHARE`, the posting and the insert; its void locks the file, then the DUCA, then reverses the entry; an attach locks
 * the file, then the advance `FOR SHARE`. A supplier invoice of the file takes its supplier, the rate `FOR SHARE`, then the file
 * `FOR SHARE` (so the file's cancel, a DUCA's void or a line change wait for it), then its counters.
 */
@Service
internal class ImportFileService(
    private val jdbc: JdbcClient,
    private val suppliers: Suppliers,
    private val dimensions: Dimensions,
    private val products: PurchasableProducts,
    private val rates: ExchangeRates,
    private val systemAccounts: SystemAccounts,
    private val postings: Postings,
    private val controlPanel: ImportControlPanel,
    private val numbers: NumberSequences,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val supplierId: UUID,
        val supplierCode: String,
        val supplierName: String,
        val branchId: UUID,
        val branchCode: String,
        val fileDate: LocalDate,
        val eta: LocalDate?,
        val shipmentRef: String?,
        val rate: BigDecimal?,
        val status: ImportFileStatus,
        val rubrosReviewed: List<ImportRubro>,
        val closedOn: LocalDate?,
        val cancelReason: String?,
        val cancelledAt: Instant?,
        val cancelledBy: UUID?,
        val closeRequestedBy: UUID?,
        val closeRequestedAt: Instant?,
        val closeEntryId: UUID?,
        val totalUsd: Long,
        val lineCount: Int,
        val documentCount: Int,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    // ---- UC-PUR-020, UC-PUR-021 ---------------------------------------------------------------------------------------------------

    /** UC-PUR-020. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: ImportFileFilter,
    ): ListResponse<ImportFileSummary> {
        val conditions = mutableListOf("f.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.supplierId?.let {
            conditions += "f.supplier_id = :supplier"
            params["supplier"] = it
        }
        if (filter.statuses.isNotEmpty()) {
            conditions += "f.status = ANY(:statuses)"
            params["statuses"] =
                SqlArrayValue(
                    "text",
                    *filter.statuses
                        .distinct()
                        .map { it.name }
                        .toTypedArray(),
                )
        }
        filter.branchId?.let {
            conditions += "f.branch_id = :branch"
            params["branch"] = it
        }
        filter.from?.let {
            conditions += "f.file_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "f.file_date <= :to"
            params["to"] = it
        }
        filter.q?.let {
            conditions += "(f.number ILIKE :q ESCAPE '\\' OR f.shipment_ref ILIKE :q ESCAPE '\\' OR s.legal_name ILIKE :q ESCAPE '\\')"
            params["q"] = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "fileDate" -> "f.file_date$direction, f.number$direction"
                    "number" -> "f.number$direction"
                    "status" -> "f.status$direction, f.number$direction"
                    else -> error("not a sortable field: ${key.field}")
                }
            } + ", f.id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM import_file f JOIN supplier s ON s.tenant_id = f.tenant_id AND s.id = f.supplier_id " +
                        "JOIN branch b ON b.tenant_id = f.tenant_id AND b.id = f.branch_id " +
                        "WHERE ${conditions.joinToString(" AND ")} ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(
            rows.take(request.size).map { summary(it) },
            PageInfo(size = request.size, hasNext = rows.size > request.size),
        )
    }

    /** UC-PUR-021. */
    @Transactional(readOnly = true)
    fun get(id: UUID): ImportFileResponse = detail(find(id, lock = false) ?: throw notFound())

    // ---- UC-PUR-022 ---------------------------------------------------------------------------------------------------------------

    /** UC-PUR-022. Runs in the transaction of the idempotent request. */
    @Transactional
    fun create(
        command: ImportFileCommand,
        session: CurrentSession,
    ): ImportFileResponse {
        val tenant = TenantContext.require()
        val errors = mutableListOf<FieldError>()
        // Step 4: the supplier, from abroad and active, and the branch, shared (E3, E4).
        val supplier = suppliers.find(listOf(command.supplierId), forShare = true)[command.supplierId]
        val terms = supplier?.let { suppliers.terms(it.id) }
        when {
            supplier == null || terms == null -> errors += FieldError(SUPPLIER_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            terms.origin != EXTERIOR -> errors += FieldError(SUPPLIER_ID, FieldErrorCode.REFERENCE_NOT_ALLOWED)
            supplier.status != SUPPLIER_ACTIVE -> errors += FieldError(SUPPLIER_ID, FieldErrorCode.REFERENCE_INACTIVE)
        }
        val branch = dimensions.find(DimensionKind.BRANCH, listOf(command.branchId), forShare = true)[command.branchId]
        when {
            branch == null -> errors += FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            !branch.active -> errors += FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_INACTIVE)
        }
        errors += checkLines(command.lines)
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        checkNotNull(supplier)
        checkNotNull(branch)

        // Step 5: the number, the file, its lines, the audit event.
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val number = numbers.next(SERIES, command.fileDate.year)
        jdbc
            .sql(
                "INSERT INTO import_file (id, tenant_id, number, supplier_id, branch_id, file_date, eta, shipment_ref, created_at, " +
                    "created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, :supplier, :branch, :date, :eta, :ref, :now, " +
                    ":user, :now, :user)",
            ).param("id", id)
            .param("tenant", tenant)
            .param("number", number)
            .param("supplier", supplier.id)
            .param("branch", branch.id)
            .param("date", command.fileDate)
            .param("eta", command.eta)
            .param("ref", command.shipmentRef)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        insertLines(id, command.lines)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "import_file.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "status" to ImportFileStatus.ABIERTO.name,
                        "supplier" to supplier.code,
                        "branch" to branch.code,
                        "fileDate" to command.fileDate.toString(),
                        "eta" to command.eta?.toString(),
                        "shipmentRef" to command.shipmentRef,
                        "lines" to command.lines.size,
                        "totalUsd" to command.lines.sumOf { it.amountUsd },
                    ),
            ),
        )
        return get(id)
    }

    // ---- UC-PUR-023 ---------------------------------------------------------------------------------------------------------------

    /** UC-PUR-023: a change of an open file, its reviewed rubros, its lines. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        patch: ImportFilePatch,
        session: CurrentSession,
    ): ImportFileResponse {
        val row = find(id, lock = true) ?: throw notFound() // E2
        requireOpen(row) // E3
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E5
        patch.lines?.let { lines ->
            val errors = checkLines(lines)
            if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
            // E4: a live DUCA or invoice keeps the lines (BR-PUR-017, BR-PUR-022).
            if (hasDocuments(id)) throw ApiException(PurErrorCode.PUR_IMPORT_NOT_EMPTY, mapOf("file" to row.number))
            jdbc
                .sql("DELETE FROM import_file_line WHERE tenant_id = :tenant AND file_id = :file")
                .param("tenant", TenantContext.require())
                .param("file", id)
                .update()
            insertLines(id, lines)
        }
        val sets = mutableListOf<String>()
        val params = mutableMapOf<String, Any?>()
        if (patch.etaGiven) {
            sets += "eta = :eta"
            params["eta"] = patch.eta
        }
        if (patch.shipmentGiven) {
            sets += "shipment_ref = :ref"
            params["ref"] = patch.shipmentRef
        }
        patch.rubrosReviewed?.let {
            sets += "rubros_reviewed = :reviewed"
            params["reviewed"] =
                SqlArrayValue(
                    "text",
                    *it
                        .distinct()
                        .map { r -> r.name }
                        .sorted()
                        .toTypedArray(),
                )
        }
        write(row, sets, params, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "import_file.update",
                entityType = ENTITY,
                entityId = id,
                before =
                    mapOf(
                        "number" to row.number,
                        "eta" to row.eta?.toString(),
                        "shipmentRef" to row.shipmentRef,
                        "lines" to row.lineCount,
                    ),
                after =
                    mapOf(
                        "number" to row.number,
                        "eta" to (if (patch.etaGiven) patch.eta?.toString() else row.eta?.toString()),
                        "shipmentRef" to (if (patch.shipmentGiven) patch.shipmentRef else row.shipmentRef),
                        "rubrosReviewed" to (patch.rubrosReviewed ?: row.rubrosReviewed).map { it.name },
                        "lines" to (patch.lines?.size ?: row.lineCount),
                    ),
            ),
        )
        return get(id)
    }

    /** UC-PUR-023: the cancellation of a file with nothing attached, with its reason. */
    @Transactional
    fun cancel(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): ImportFileResponse {
        val row = find(id, lock = true) ?: throw notFound() // E2
        requireOpen(row) // E3
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E5
        // E4: a DUCA, an invoice or an advance of the file keeps it (BR-PUR-015).
        if (hasDocuments(id) || attachedAdvances(id) > 0) throw ApiException(PurErrorCode.PUR_IMPORT_NOT_EMPTY, mapOf("file" to row.number))
        val now = clock.instant()
        write(
            row,
            listOf("status = 'CANCELADO'", "cancel_reason = :reason", "cancelled_at = :now", "cancelled_by = :user"),
            mapOf("reason" to reason, "now" to now.toSqlTimestamp(), "user" to session.userId),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "import_file.cancel",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to ImportFileStatus.CANCELADO.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return get(id)
    }

    // ---- UC-PUR-024, UC-PUR-025 ---------------------------------------------------------------------------------------------------

    /** UC-PUR-024. Runs in the transaction of the idempotent request. */
    @Transactional
    fun recordDuca(
        fileId: UUID,
        command: DucaCommand,
        session: CurrentSession,
    ): DucaResponse {
        val tenant = TenantContext.require()
        val file = find(fileId, lock = true) ?: throw notFound() // E2
        requireOpen(file) // E3
        val today = BusinessDate.today(clock)
        // E4, E5: one live DUCA per file, its number free among the live ones.
        if (liveDuca(fileId) != null) throw ApiException(PurErrorCode.PUR_DUCA_EXISTS, mapOf("reason" to "FILE", "file" to file.number))
        if (numberTaken(command.ducaNumber)) throw ApiException(PurErrorCode.PUR_DUCA_EXISTS, mapOf("reason" to "NUMBER"))
        if (command.ducaDate.isAfter(today)) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(DUCA_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))),
            )
        }
        // E6 (BR-INT-003, BR-PUR-017): the stored rate of the DUCA's date, or of the 7 days before, held shared (BR-INT-014).
        val rate =
            rates.share(command.ducaDate, ExchangeRates.USD)
                ?: throw ApiException(PurErrorCode.PUR_IMPORT_RATE_MISSING, mapOf("date" to command.ducaDate.toString()))
        // E7: the three accounts, held shared (a change of a role waits for the DUCA).
        val daiAccount = role(ROLE_ADVANCES)
        val ivaAccount = role(ROLE_VAT_CREDIT)
        val payableAccount = role(ROLE_DUCA_PAYABLE)

        val now = clock.instant()
        val id = UuidV7.generate(now)
        val document = DocumentRef(DocumentType.IMPORT_DUCA, id)
        val total = command.dai + command.iva
        val concept = "DUCA ${command.ducaNumber} · ${file.number} · ${file.supplierName}".take(MAX_CONCEPT)
        val lines = mutableListOf<PostingLine>()
        if (command.dai > 0) {
            lines +=
                PostingLine(daiAccount, command.dai, 0, "DAI de la DUCA ${command.ducaNumber}".take(MAX_CONCEPT), branchId = file.branchId)
        }
        if (command.iva > 0) {
            lines +=
                PostingLine(ivaAccount, command.iva, 0, "IVA de la DUCA ${command.ducaNumber}".take(MAX_CONCEPT), branchId = file.branchId)
        }
        lines += PostingLine(payableAccount, 0, total, "DUCA ${command.ducaNumber} por pagar".take(MAX_CONCEPT), branchId = file.branchId)
        val entry =
            postings.post(
                PostingCommand(
                    document = document,
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = command.ducaDate,
                    concept = concept,
                    reference = command.ducaNumber,
                    lines = lines,
                    actor = session.userId,
                ),
            )
        jdbc
            .sql(
                "INSERT INTO import_duca (id, tenant_id, file_id, duca_number, duca_date, rate, rate_id, rate_date, dai, iva, " +
                    "dai_account_id, iva_account_id, payable_account_id, entry_id, created_at, created_by, updated_at, updated_by) " +
                    "VALUES (:id, :tenant, :file, :number, :date, :rate, :rateId, :rateDate, :dai, :iva, :daiAccount, :ivaAccount, " +
                    ":payableAccount, :entry, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", tenant)
            .param("file", fileId)
            .param("number", command.ducaNumber)
            .param("date", command.ducaDate)
            .param("rate", rate.rate)
            .param("rateId", rate.id)
            .param("rateDate", rate.rateDate)
            .param("dai", command.dai)
            .param("iva", command.iva)
            .param("daiAccount", daiAccount)
            .param("ivaAccount", ivaAccount)
            .param("payableAccount", payableAccount)
            .param("entry", entry.id)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        // BR-PUR-017: the DUCA fixes the file's rate (a-48 c).
        write(file, listOf("rate = :rate", "rate_id = :rateId"), mapOf("rate" to rate.rate, "rateId" to rate.id), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "import_duca.record",
                entityType = DUCA_ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "file" to file.number,
                        "ducaNumber" to command.ducaNumber,
                        "ducaDate" to command.ducaDate.toString(),
                        "rate" to rate.rate.toPlainString(),
                        "rateDate" to rate.rateDate.toString(),
                        "dai" to command.dai,
                        "iva" to command.iva,
                        "entry" to entry.number,
                    ),
            ),
        )
        return ducas(fileId).single { it.id == id }
    }

    /** UC-PUR-025: the void of a DUCA, by another person than its recorder, with its reason. */
    @Transactional
    fun voidDuca(
        ducaId: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): DucaResponse {
        // The file first (every writer's order), then the DUCA.
        val fileId =
            jdbc
                .sql("SELECT file_id FROM import_duca WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", ducaId)
                .query(UUID::class.java)
                .optional()
                .orElse(null) ?: throw notFound() // E2
        val file = find(fileId, lock = true) ?: throw notFound()
        val duca =
            jdbc
                .sql(
                    "SELECT id, duca_number, status, version, created_by FROM import_duca WHERE tenant_id = :tenant AND id = :id " +
                        "FOR NO KEY UPDATE",
                ).param("tenant", TenantContext.require())
                .param("id", ducaId)
                .query { rs, _ ->
                    arrayOf<Any?>(
                        rs.getString("duca_number"),
                        DucaStatus.valueOf(rs.getString("status")),
                        rs.getLong("version"),
                        rs.getObject("created_by", UUID::class.java),
                    )
                }.single()
        val number = duca[0] as String
        refuseVoidByAuthor(DocumentType.IMPORT_DUCA, duca[3] as UUID, session.userId) // E4
        if (duca[1] !=
            DucaStatus.CONTABILIZADA
        ) {
            throw ApiException(
                PurErrorCode.PUR_DUCA_STATUS_INVALID,
                mapOf(
                    "status" to (duca[1] as DucaStatus).name,
                ),
            ) // E3
        }
        if (file.status !=
            ImportFileStatus.ABIERTO
        ) {
            throw ApiException(
                PurErrorCode.PUR_IMPORT_STATUS_INVALID,
                mapOf(
                    "status" to file.status.name,
                    "file" to file.number,
                ),
            ) // E6
        }
        if (duca[2] != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to duca[2])) // E5
        // E7: a live invoice of the file bills merchandise at the rate this DUCA fixed.
        jdbc
            .sql(
                "SELECT i.number FROM supplier_invoice i " +
                    "JOIN supplier_invoice_line l ON l.tenant_id = i.tenant_id AND l.invoice_id = i.id " +
                    "WHERE i.tenant_id = :tenant AND i.import_file_id = :file AND i.status <> 'ANULADA' AND l.kind = 'IMPORTACION' " +
                    "AND l.rubro = 'MERCADERIA' ORDER BY i.number LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .query(String::class.java)
            .optional()
            .ifPresent { throw ApiException(PurErrorCode.PUR_DUCA_IN_USE, mapOf("invoice" to it, "duca" to number)) }
        // E9 (slice 16f): a payment to SAT of this DUCA is pending or posted.
        ducaPayment(ducaId)?.let {
            throw ApiException(PurErrorCode.PUR_DUCA_PAID, mapOf("duca" to number, "payment" to it.number))
        }
        // E8: the ledger's refusals (a closed period, a reconciliation) come with the reversal.
        val voided = postings.voidFor(DocumentRef(DocumentType.IMPORT_DUCA, ducaId), reason, session.userId)
        check(voided.size == 1) { "a posted DUCA has exactly its one live entry" }
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE import_duca SET status = 'ANULADA', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'CONTABILIZADA'",
                ).param("reason", reason)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", ducaId)
                .param("version", expectedVersion)
                .update()
        check(updated == 1) { "the DUCA was locked, so the conditional update must find it" }
        // The file has no rate again.
        write(file, listOf("rate = NULL", "rate_id = NULL"), emptyMap(), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "import_duca.void",
                entityType = DUCA_ENTITY,
                entityId = ducaId,
                before = mapOf("file" to file.number, "ducaNumber" to number, "status" to DucaStatus.CONTABILIZADA.name),
                after = mapOf("file" to file.number, "ducaNumber" to number, "status" to DucaStatus.ANULADA.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return ducas(fileId).single { it.id == ducaId }
    }

    // ---- UC-PUR-026 ---------------------------------------------------------------------------------------------------------------

    /** UC-PUR-026: an import advance of the file's supplier attached to the file. */
    @Transactional
    fun attachAdvance(
        fileId: UUID,
        advanceId: UUID,
        session: CurrentSession,
    ): ImportFileResponse {
        val file = find(fileId, lock = true) ?: throw notFound() // E2
        requireOpen(file) // E3
        val advance =
            jdbc
                .sql("SELECT number, kind, supplier_id, status FROM advance WHERE tenant_id = :tenant AND id = :id FOR SHARE")
                .param("tenant", TenantContext.require())
                .param("id", advanceId)
                .query { rs, _ ->
                    arrayOf<Any?>(
                        rs.getString("number"),
                        rs.getString("kind"),
                        rs.getObject("supplier_id", UUID::class.java),
                        rs.getString("status"),
                    )
                }.optional()
                .orElse(null)
        if (advance == null) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(ADVANCE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
            )
        }
        if (advance[1] != "IMPORTACION" || advance[2] != file.supplierId || advance[3] !in ATTACHABLE) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(ADVANCE_ID, FieldErrorCode.REFERENCE_NOT_ALLOWED)),
            )
        }
        // E4: one live attachment per advance (BR-PUR-021).
        val attached =
            jdbc
                .sql("SELECT 1 FROM import_file_advance WHERE tenant_id = :tenant AND advance_id = :advance AND detached_at IS NULL")
                .param("tenant", TenantContext.require())
                .param("advance", advanceId)
                .query(Int::class.java)
                .optional()
                .isPresent
        if (attached) throw ApiException(PurErrorCode.PUR_IMPORT_ADVANCE_ATTACHED, mapOf("advance" to advance[0]))
        val now = clock.instant()
        jdbc
            .sql(
                "INSERT INTO import_file_advance (id, tenant_id, file_id, advance_id, attached_at, attached_by) " +
                    "VALUES (:id, :tenant, :file, :advance, :now, :user)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("advance", advanceId)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        write(file, emptyList(), emptyMap(), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "import_file.advance_attach",
                entityType = ENTITY,
                entityId = fileId,
                after = mapOf("file" to file.number, "advance" to advance[0]),
            ),
        )
        return get(fileId)
    }

    /** UC-PUR-026: an advance's leftover detached from the file, with a reason (BR-PUR-021). */
    @Transactional
    fun detachAdvance(
        fileId: UUID,
        advanceId: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): ImportFileResponse {
        val file = find(fileId, lock = true) ?: throw notFound() // E2
        requireOpen(file) // E3
        if (file.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to file.version)) // E5
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE import_file_advance SET detached_at = :now, detached_by = :user, detached_reason = :reason " +
                        "WHERE tenant_id = :tenant AND file_id = :file AND advance_id = :advance AND detached_at IS NULL",
                ).param("now", now)
                .param("user", session.userId)
                .param("reason", reason)
                .param("tenant", TenantContext.require())
                .param("file", fileId)
                .param("advance", advanceId)
                .update()
        if (updated != 1) throw notFound() // E6: not attached to this file, or already detached
        write(file, emptyList(), emptyMap(), session)
        val number =
            jdbc
                .sql("SELECT number FROM advance WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", advanceId)
                .query(String::class.java)
                .single()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "import_file.advance_detach",
                entityType = ENTITY,
                entityId = fileId,
                after = mapOf("file" to file.number, "advance" to number, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return get(fileId)
    }

    // ---- reads and writes ---------------------------------------------------------------------------------------------------------

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM import_file f JOIN supplier s ON s.tenant_id = f.tenant_id AND s.id = f.supplier_id " +
                    "JOIN branch b ON b.tenant_id = f.tenant_id AND b.id = f.branch_id " +
                    "WHERE f.tenant_id = :tenant AND f.id = :id" + if (lock) " FOR NO KEY UPDATE OF f" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    /** One conditional update with the version at the lock, the trace and the version one up. */
    private fun write(
        row: Row,
        sets: List<String>,
        params: Map<String, Any?>,
        session: CurrentSession,
    ) {
        val now = clock.instant().toSqlTimestamp()
        val statement =
            "UPDATE import_file SET " +
                (sets + listOf("updated_at = :uNow", "updated_by = :uUser", "version = version + 1")).joinToString(", ") +
                " WHERE tenant_id = :tenant AND id = :id AND version = :version"
        val updated =
            jdbc
                .sql(statement)
                .params(
                    params +
                        mapOf(
                            "uNow" to now,
                            "uUser" to session.userId,
                            "tenant" to TenantContext.require(),
                            "id" to row.id,
                            "version" to row.version,
                        ),
                ).update()
        check(updated == 1) { "the file was locked, so the conditional update must find it" }
    }

    private fun insertLines(
        fileId: UUID,
        lines: List<ImportLineCommand>,
    ) {
        lines.forEachIndexed { index, line ->
            jdbc
                .sql(
                    "INSERT INTO import_file_line (id, tenant_id, file_id, line_no, product_id, quantity, amount_usd) " +
                        "VALUES (:id, :tenant, :file, :no, :product, :quantity, :amount)",
                ).param("id", UuidV7.generate(clock.instant()))
                .param("tenant", TenantContext.require())
                .param("file", fileId)
                .param("no", index + 1)
                .param("product", line.productId)
                .param("quantity", line.quantity)
                .param("amount", line.amountUsd)
                .update()
        }
    }

    /** The faults of the lines: a product that is not a purchasable good, or named twice. */
    private fun checkLines(lines: List<ImportLineCommand>): List<FieldError> {
        val errors = mutableListOf<FieldError>()
        val found = products.find(lines.map { it.productId }.distinct(), forShare = true)
        lines.forEachIndexed { index, line ->
            val product = found[line.productId]
            val path = "$LINES[$index].$PRODUCT_ID"
            when {
                product == null -> errors += FieldError(path, FieldErrorCode.REFERENCE_NOT_FOUND)
                product.unavailable != null ->
                    errors +=
                        FieldError(path, FieldErrorCode.REFERENCE_NOT_ALLOWED, mapOf("reason" to product.unavailable))
                lines.indexOfFirst { it.productId == line.productId } != index -> errors += FieldError(path, FieldErrorCode.NOT_UNIQUE)
            }
        }
        return errors
    }

    private fun requireOpen(row: Row) {
        if (row.status != ImportFileStatus.ABIERTO) {
            throw ApiException(PurErrorCode.PUR_IMPORT_STATUS_INVALID, mapOf("status" to row.status.name, "file" to row.number))
        }
    }

    private fun hasDocuments(fileId: UUID): Boolean =
        jdbc
            .sql("SELECT import_file_has_documents(:tenant, :file)")
            .param("tenant", TenantContext.require())
            .param("file", fileId)
            .query(Boolean::class.java)
            .single()

    private fun attachedAdvances(fileId: UUID): Int =
        jdbc
            .sql("SELECT count(*) FROM import_file_advance WHERE tenant_id = :tenant AND file_id = :file AND detached_at IS NULL")
            .param("tenant", TenantContext.require())
            .param("file", fileId)
            .query(Int::class.java)
            .single()

    private fun liveDuca(fileId: UUID): UUID? =
        jdbc
            .sql("SELECT id FROM import_duca WHERE tenant_id = :tenant AND file_id = :file AND status = 'CONTABILIZADA'")
            .param("tenant", TenantContext.require())
            .param("file", fileId)
            .query(UUID::class.java)
            .optional()
            .orElse(null)

    private fun numberTaken(ducaNumber: String): Boolean =
        jdbc
            .sql("SELECT 1 FROM import_duca WHERE tenant_id = :tenant AND duca_number = :number AND status = 'CONTABILIZADA'")
            .param("tenant", TenantContext.require())
            .param("number", ducaNumber)
            .query(Int::class.java)
            .optional()
            .isPresent

    private fun role(role: String): UUID =
        systemAccounts.accountForShare(role) ?: throw ApiException(PayErrorCode.PAY_SYSTEM_ACCOUNT_MISSING, mapOf("role" to role))

    /** The payment to SAT, pending or posted, that holds the DUCA [ducaId] (UC-PAY-020 A2); null when none does. */
    private fun ducaPayment(ducaId: UUID): DucaPaymentRef? =
        jdbc
            .sql(
                "SELECT p.id, p.number, p.status FROM sat_payment_line l " +
                    "JOIN sat_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id " +
                    "WHERE l.tenant_id = :tenant AND l.duca_id = :duca AND p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO') " +
                    "ORDER BY p.number LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("duca", ducaId)
            .query { rs, _ -> DucaPaymentRef(rs.getObject("id", UUID::class.java), rs.getString("number"), rs.getString("status")) }
            .optional()
            .orElse(null)

    private fun ducas(fileId: UUID): List<DucaResponse> =
        jdbc
            .sql(
                "SELECT id, duca_number, duca_date, rate, rate_date, dai, iva, status, entry_id, void_reason, voided_at, voided_by, " +
                    "version, created_at, created_by FROM import_duca WHERE tenant_id = :tenant AND file_id = :file " +
                    "ORDER BY created_at DESC, id DESC",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .query { rs, _ ->
                DucaResponse(
                    id = rs.getObject("id", UUID::class.java),
                    ducaNumber = rs.getString("duca_number"),
                    ducaDate = rs.getObject("duca_date", LocalDate::class.java),
                    rate = rs.getBigDecimal("rate").setScale(RATE_SCALE).toPlainString(),
                    rateDate = rs.getObject("rate_date", LocalDate::class.java),
                    dai = rs.getLong("dai"),
                    iva = rs.getLong("iva"),
                    status = DucaStatus.valueOf(rs.getString("status")),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    voidReason = rs.getString("void_reason"),
                    voidedAt = rs.instantOrNull("voided_at"),
                    voidedBy = rs.getObject("voided_by", UUID::class.java),
                    version = rs.getLong("version"),
                    createdAt = rs.getTimestamp("created_at").toInstant(),
                    createdBy = rs.getObject("created_by", UUID::class.java),
                )
            }.list()
            .map { it.copy(payment = ducaPayment(it.id)) }

    private fun summary(row: Row) =
        ImportFileSummary(
            id = row.id,
            number = row.number,
            supplierId = row.supplierId,
            supplierCode = row.supplierCode,
            supplierName = row.supplierName,
            branchId = row.branchId,
            branchCode = row.branchCode,
            fileDate = row.fileDate,
            eta = row.eta,
            shipmentRef = row.shipmentRef,
            rate = row.rate?.setScale(RATE_SCALE)?.toPlainString(),
            status = row.status,
            totalUsd = row.totalUsd,
            lineCount = row.lineCount,
            documentCount = row.documentCount,
            version = row.version,
        )

    private fun detail(row: Row): ImportFileResponse {
        val tenant = TenantContext.require()
        val lines =
            jdbc
                .sql(
                    "SELECT l.line_no, l.product_id, p.code, p.name, l.quantity, l.amount_usd, l.base_gtq, l.allocated, l.landed_total " +
                        "FROM import_file_line l JOIN product p ON p.tenant_id = l.tenant_id AND p.id = l.product_id " +
                        "WHERE l.tenant_id = :tenant AND l.file_id = :file ORDER BY l.line_no",
                ).param("tenant", tenant)
                .param("file", row.id)
                .query { rs, _ ->
                    ImportFileLineResponse(
                        lineNo = rs.getInt("line_no"),
                        productId = rs.getObject("product_id", UUID::class.java),
                        productCode = rs.getString("code"),
                        productName = rs.getString("name"),
                        quantity = rs.getLong("quantity"),
                        amountUsd = rs.getLong("amount_usd"),
                        baseGtq = rs.getObject("base_gtq") as Long?,
                        allocated = rs.getObject("allocated") as Long?,
                        landedTotal = rs.getObject("landed_total") as Long?,
                    )
                }.list()
        val billed =
            jdbc
                .sql(
                    "SELECT l.rubro, count(DISTINCT i.id) AS documents, coalesce(sum(l.amount_foreign), 0) AS usd, " +
                        "coalesce(sum(l.amount), 0) AS gtq FROM supplier_invoice i " +
                        "JOIN supplier_invoice_line l ON l.tenant_id = i.tenant_id AND l.invoice_id = i.id " +
                        "WHERE i.tenant_id = :tenant AND i.import_file_id = :file AND i.status <> 'ANULADA' AND NOT i.late_cost " +
                        "AND l.rubro IS NOT NULL GROUP BY l.rubro",
                ).param("tenant", tenant)
                .param("file", row.id)
                .query { rs, _ -> rs.getString("rubro") to longArrayOf(rs.getLong("documents"), rs.getLong("usd"), rs.getLong("gtq")) }
                .list()
                .toMap()
        val rubros =
            ImportRubro.entries.map { rubro ->
                val figures = billed[rubro.name]
                ImportRubroResponse(
                    rubro = rubro,
                    reviewed = rubro in row.rubrosReviewed,
                    documents = figures?.get(0)?.toInt() ?: 0,
                    amountUsd = figures?.get(1) ?: 0,
                    amountGtq = figures?.get(2) ?: 0,
                )
            }
        val advances =
            jdbc
                .sql(
                    "SELECT a.id, a.number, a.amount, advance_balance(a.tenant_id, a.id) AS balance, x.attached_at, x.detached_at, " +
                        "x.detached_reason, coalesce((SELECT sum(i.advance_applied) FROM supplier_invoice i " +
                        "WHERE i.tenant_id = x.tenant_id AND i.advance_id = a.id AND i.import_file_id = x.file_id " +
                        "AND i.status = 'CONTABILIZADA'), 0) AS applied FROM import_file_advance x " +
                        "JOIN advance a ON a.tenant_id = x.tenant_id AND a.id = x.advance_id " +
                        "WHERE x.tenant_id = :tenant AND x.file_id = :file ORDER BY x.attached_at, x.id",
                ).param("tenant", tenant)
                .param("file", row.id)
                .query { rs, _ ->
                    ImportAdvanceResponse(
                        advanceId = rs.getObject("id", UUID::class.java),
                        number = rs.getString("number"),
                        amount = rs.getLong("amount"),
                        balance = rs.getLong("balance"),
                        applied = rs.getLong("applied"),
                        attachedAt = rs.getTimestamp("attached_at").toInstant(),
                        detachedAt = rs.instantOrNull("detached_at"),
                        detachedReason = rs.getString("detached_reason"),
                    )
                }.list()
        val documents =
            jdbc
                .sql(
                    "SELECT id, number, status, invoice_date, total, advance_applied FROM supplier_invoice " +
                        "WHERE tenant_id = :tenant AND import_file_id = :file " +
                        "ORDER BY invoice_date DESC, number DESC, id DESC",
                ).param("tenant", tenant)
                .param("file", row.id)
                .query { rs, _ ->
                    ImportDocumentResponse(
                        invoiceId = rs.getObject("id", UUID::class.java),
                        number = rs.getString("number"),
                        status = rs.getString("status"),
                        invoiceDate = rs.getObject("invoice_date", LocalDate::class.java),
                        total = rs.getLong("total"),
                        advanceApplied = rs.getLong("advance_applied"),
                    )
                }.list()
        val all = ducas(row.id)
        return ImportFileResponse(
            id = row.id,
            number = row.number,
            supplierId = row.supplierId,
            supplierCode = row.supplierCode,
            supplierName = row.supplierName,
            branchId = row.branchId,
            branchCode = row.branchCode,
            fileDate = row.fileDate,
            eta = row.eta,
            shipmentRef = row.shipmentRef,
            currency = "USD",
            rate = row.rate?.setScale(RATE_SCALE)?.toPlainString(),
            status = row.status,
            closedOn = row.closedOn,
            totalUsd = row.totalUsd,
            lineCount = row.lineCount,
            documentCount = row.documentCount,
            cancelReason = row.cancelReason,
            cancelledAt = row.cancelledAt,
            cancelledBy = row.cancelledBy,
            closeRequestedBy = row.closeRequestedBy,
            closeRequestedAt = row.closeRequestedAt,
            closeEntryId = row.closeEntryId,
            control =
                if (row.status == ImportFileStatus.ABIERTO || row.status == ImportFileStatus.CIERRE_SOLICITADO) {
                    controlPanel.compute(row.id, BusinessDate.today(clock)).toResponse()
                } else {
                    null
                },
            lines = lines,
            rubros = rubros,
            duca = all.firstOrNull { it.status == DucaStatus.CONTABILIZADA },
            ducas = all,
            advances = advances,
            documents = documents,
            version = row.version,
            createdAt = row.createdAt,
            createdBy = row.createdBy,
            updatedAt = row.updatedAt,
            updatedBy = row.updatedBy,
        )
    }

    private fun row(rs: ResultSet) =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            supplierId = rs.getObject("supplier_id", UUID::class.java),
            supplierCode = rs.getString("supplier_code"),
            supplierName = rs.getString("supplier_name"),
            branchId = rs.getObject("branch_id", UUID::class.java),
            branchCode = rs.getString("branch_code"),
            fileDate = rs.getObject("file_date", LocalDate::class.java),
            eta = rs.getObject("eta", LocalDate::class.java),
            shipmentRef = rs.getString("shipment_ref"),
            rate = rs.getBigDecimal("rate"),
            status = ImportFileStatus.valueOf(rs.getString("status")),
            rubrosReviewed =
                (rs.getArray("rubros_reviewed").array as Array<*>).map { ImportRubro.valueOf(it as String) },
            closedOn = rs.getObject("closed_on", LocalDate::class.java),
            cancelReason = rs.getString("cancel_reason"),
            cancelledAt = rs.instantOrNull("cancelled_at"),
            cancelledBy = rs.getObject("cancelled_by", UUID::class.java),
            closeRequestedBy = rs.getObject("close_requested_by", UUID::class.java),
            closeRequestedAt = rs.instantOrNull("close_requested_at"),
            closeEntryId = rs.getObject("close_entry_id", UUID::class.java),
            totalUsd = rs.getLong("total_usd"),
            lineCount = rs.getInt("line_count"),
            documentCount = rs.getInt("document_count"),
            version = rs.getLong("version"),
            createdAt = rs.getTimestamp("created_at").toInstant(),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = rs.getTimestamp("updated_at").toInstant(),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val ENTITY = "import_file"
        const val DUCA_ENTITY = "import_duca"
        const val SERIES = "IMP"
        const val ENTRY_TYPE = "CO"
        const val EXTERIOR = "EXTERIOR"
        const val SUPPLIER_ACTIVE = "ACTIVO"
        const val SUPPLIER_ID = "supplierId"
        const val BRANCH_ID = "branchId"
        const val ADVANCE_ID = "advanceId"
        const val DUCA_DATE = "ducaDate"
        const val LINES = "lines"
        const val PRODUCT_ID = "productId"
        const val ROLE_ADVANCES = "ADVANCES"
        const val ROLE_VAT_CREDIT = "VAT_CREDIT"
        const val ROLE_DUCA_PAYABLE = "DUCA_PAYABLE"
        const val MAX_CONCEPT = 200
        const val RATE_SCALE = 6
        val ATTACHABLE = setOf("PENDIENTE_PAGO", "PAGADO")

        /** The file's columns and its figures: the lines' sum and count, the live invoices' count. */
        const val COLUMNS =
            "f.id, f.number, f.supplier_id, s.code AS supplier_code, s.legal_name AS supplier_name, f.branch_id, b.code AS branch_code, " +
                "f.file_date, f.eta, f.shipment_ref, f.rate, f.status, f.rubros_reviewed, f.closed_on, f.cancel_reason, f.cancelled_at, " +
                "f.cancelled_by, f.close_requested_by, f.close_requested_at, f.close_entry_id, " +
                "(SELECT coalesce(sum(l.amount_usd), 0) FROM import_file_line l " +
                "WHERE l.tenant_id = f.tenant_id AND l.file_id = f.id) AS total_usd, " +
                "(SELECT count(*) FROM import_file_line l WHERE l.tenant_id = f.tenant_id AND l.file_id = f.id) AS line_count, " +
                "(SELECT count(*) FROM supplier_invoice i WHERE i.tenant_id = f.tenant_id AND i.import_file_id = f.id " +
                "AND i.status <> 'ANULADA') AS document_count, " +
                "f.version, f.created_at, f.created_by, f.updated_at, f.updated_by"
    }
}
