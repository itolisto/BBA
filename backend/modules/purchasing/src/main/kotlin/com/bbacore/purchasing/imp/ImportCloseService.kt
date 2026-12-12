package com.bbacore.purchasing.imp

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.inventory.api.ItemAccounts
import com.bbacore.inventory.api.StockDocument
import com.bbacore.inventory.api.StockDocumentType
import com.bbacore.inventory.api.StockEntries
import com.bbacore.inventory.api.StockEntryLine
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.pay.PayErrorCode
import com.bbacore.purchasing.pur.PurErrorCode
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * UC-PUR-027..029: the close of an import file, its approval and its rejection (BR-PUR-018..020, slice 16d; N-12 a, R-10, c-104 b).
 * Plain SQL with the file's lock and a conditional update; the database keeps the same rules (migration `pur_import_close`:
 * `import_file_guard`, `import_file_line_update_guard`, the deferred `import_file_close_agrees`).
 *
 * Lock order of the approval (the list's design): the file `FOR NO KEY UPDATE`, the round (the engine), the file's invoices and
 * DUCA and advances `FOR SHARE` in id order, the products `FOR NO KEY UPDATE` in id order (`ItemAccounts.fixInventory`), the
 * posting, the stock. The request takes the file, then the round the engine opens.
 */
@Service
internal class ImportCloseService(
    private val jdbc: JdbcClient,
    private val controlPanel: ImportControlPanel,
    private val approvals: Approvals,
    private val postings: Postings,
    private val systemAccounts: SystemAccounts,
    private val itemAccounts: ItemAccounts,
    private val stock: StockEntries,
    private val files: ImportFileService,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Locked(
        val id: UUID,
        val number: String,
        val branchId: UUID,
        val status: ImportFileStatus,
        val roundId: UUID?,
        val fingerprint: String?,
        val version: Long,
    )

    /** UC-PUR-027: the checks run and the close is requested for another person's approval. */
    @Transactional
    fun request(
        fileId: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): ImportFileResponse {
        val file = lock(fileId) ?: throw notFound() // E2
        if (file.status != ImportFileStatus.ABIERTO) {
            throw ApiException(PurErrorCode.PUR_IMPORT_STATUS_INVALID, mapOf("status" to file.status.name, "file" to file.number)) // E3
        }
        if (file.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to file.version)) // E5
        lockDocuments(fileId)
        val control = controlPanel.compute(fileId, BusinessDate.today(clock))
        if (!control.passed) throw checksFailed(file, control) // E4
        val round = approvals.submit(Subject(SubjectType.IMPORT_CLOSE, fileId), session.userId)
        val now = clock.instant()
        update(
            file,
            "status = 'CIERRE_SOLICITADO', current_round_id = :round, close_requested_by = :user, close_requested_at = :now, " +
                "close_fingerprint = :fingerprint",
            mapOf("round" to round.id, "now" to now.toSqlTimestamp(), "fingerprint" to control.fingerprint),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "import_file.close_request",
                entityType = ENTITY,
                entityId = fileId,
                before = mapOf("number" to file.number, "status" to ImportFileStatus.ABIERTO.name),
                after =
                    mapOf(
                        "number" to file.number,
                        "status" to ImportFileStatus.CIERRE_SOLICITADO.name,
                        "merchandiseGtq" to control.merchandiseGtq,
                        "costsGtq" to control.costsGtq,
                        "round" to round.number,
                    ),
            ),
        )
        return files.get(fileId)
    }

    /** UC-PUR-028: another person approves; the checks run again, the costs are spread, the entry posts and the stock enters. */
    @Transactional
    fun approve(
        fileId: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): ImportFileResponse {
        val file = lock(fileId) ?: throw notFound() // E2
        if (file.status != ImportFileStatus.CIERRE_SOLICITADO) {
            throw ApiException(PurErrorCode.PUR_IMPORT_STATUS_INVALID, mapOf("status" to file.status.name, "file" to file.number)) // E3
        }
        if (file.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to file.version)) // E5
        // BR-APR-002: the requester does not approve (the engine's refusal, the database's behind it).
        approvals.approve(checkNotNull(file.roundId), session.userId)
        lockDocuments(fileId)
        val today = BusinessDate.today(clock)
        val control = controlPanel.compute(fileId, today)
        if (!control.passed) throw checksFailed(file, control) // E4
        if (control.fingerprint != file.fingerprint) {
            throw ApiException(PurErrorCode.PUR_IMPORT_CLOSE_CHANGED, mapOf("file" to file.number)) // E6
        }

        // The products are locked and their inventory accounts fixed before the entry posts (BR-INV-015).
        val items = itemAccounts.fixInventory(control.allocation.map { it.productId })
        val missing = control.allocation.firstOrNull { items[it.productId]?.inventoryAccountId == null }
        if (missing != null) {
            throw ApiException(
                PurErrorCode.PUR_IMPORT_CHECKS_FAILED,
                mapOf(
                    "failed" to listOf(INVENTORY_ACCOUNT),
                    "product" to missing.productId.toString(),
                ),
            )
        }
        val costAccount =
            systemAccounts.accountForShare(ROLE_ADVANCES)
                ?: throw ApiException(PayErrorCode.PAY_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_ADVANCES))
        val total = control.merchandiseGtq + control.costsGtq
        val lines =
            control.allocation.map {
                val item = items.getValue(it.productId)
                PostingLine(
                    accountId = checkNotNull(item.inventoryAccountId),
                    debit = it.landedTotal,
                    credit = 0,
                    description = "Importación ${file.number} · ${item.code}".take(MAX_CONCEPT),
                    branchId = file.branchId,
                    businessLineId = item.businessLineId,
                )
            } +
                PostingLine(costAccount, 0, total, "Cierre de importación ${file.number}".take(MAX_CONCEPT), branchId = file.branchId)
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.IMPORT_FILE, fileId),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = today,
                    concept = "Cierre de importación ${file.number}".take(MAX_CONCEPT),
                    reference = file.number,
                    lines = lines,
                    actor = session.userId,
                ),
            )
        // The allocation is written while the close is in request (import_file_line_update_guard).
        control.allocation.forEach { line ->
            val updated =
                jdbc
                    .sql(
                        "UPDATE import_file_line SET base_gtq = :base, allocated = :allocated, landed_total = :landed " +
                            "WHERE tenant_id = :tenant AND file_id = :file AND line_no = :no",
                    ).param("base", line.baseGtq)
                    .param("allocated", line.allocated)
                    .param("landed", line.landedTotal)
                    .param("tenant", TenantContext.require())
                    .param("file", fileId)
                    .param("no", line.lineNo)
                    .update()
            check(updated == 1) { "the file's line was there under the file's lock" }
        }
        val quantities = quantities(fileId)
        stock.importClose(
            StockDocument(StockDocumentType.IMPORT_FILE, fileId, file.number),
            file.branchId,
            today,
            control.allocation.map { StockEntryLine(it.productId, quantities.getValue(it.productId), it.landedTotal) },
            session.userId,
        )
        update(
            file,
            "status = 'CERRADO', close_entry_id = :entry, closed_on = :today, close_account_id = :account, close_total = :total",
            mapOf("entry" to entry.id, "today" to today, "account" to costAccount, "total" to total),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "import_file.close",
                entityType = ENTITY,
                entityId = fileId,
                before = mapOf("number" to file.number, "status" to ImportFileStatus.CIERRE_SOLICITADO.name),
                after =
                    mapOf(
                        "number" to file.number,
                        "status" to ImportFileStatus.CERRADO.name,
                        "closedOn" to today.toString(),
                        "merchandiseGtq" to control.merchandiseGtq,
                        "costsGtq" to control.costsGtq,
                        "entry" to entry.number,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return files.get(fileId)
    }

    /** UC-PUR-029: the close is rejected with a reason and the file goes back to open. */
    @Transactional
    fun reject(
        fileId: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): ImportFileResponse {
        val file = lock(fileId) ?: throw notFound() // E2
        if (file.status != ImportFileStatus.CIERRE_SOLICITADO) {
            throw ApiException(PurErrorCode.PUR_IMPORT_STATUS_INVALID, mapOf("status" to file.status.name, "file" to file.number)) // E3
        }
        if (file.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to file.version)) // E5
        approvals.reject(checkNotNull(file.roundId), session.userId, reason)
        update(
            file,
            "status = 'ABIERTO', current_round_id = NULL, close_requested_by = NULL, close_requested_at = NULL, close_fingerprint = NULL",
            emptyMap(),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "import_file.close_reject",
                entityType = ENTITY,
                entityId = fileId,
                before = mapOf("number" to file.number, "status" to ImportFileStatus.CIERRE_SOLICITADO.name),
                after = mapOf("number" to file.number, "status" to ImportFileStatus.ABIERTO.name, "reason" to reason),
            ),
        )
        return files.get(fileId)
    }

    private fun checksFailed(
        file: Locked,
        control: ImportControl,
    ) = ApiException(
        PurErrorCode.PUR_IMPORT_CHECKS_FAILED,
        mapOf("file" to file.number, "failed" to control.failed.map { it.name }),
    )

    private fun lock(fileId: UUID): Locked? =
        jdbc
            .sql(
                "SELECT id, number, branch_id, status, current_round_id, close_fingerprint, version FROM import_file " +
                    "WHERE tenant_id = :tenant AND id = :id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", fileId)
            .query { rs, _ ->
                Locked(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    rs.getObject("branch_id", UUID::class.java),
                    ImportFileStatus.valueOf(rs.getString("status")),
                    rs.getObject("current_round_id", UUID::class.java),
                    rs.getString("close_fingerprint"),
                    rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    /** The file's documents, its DUCA and its attached advances held shared, each in id order, while the control reads them. */
    private fun lockDocuments(fileId: UUID) {
        val tenant = TenantContext.require()
        jdbc
            .sql("SELECT id FROM supplier_invoice WHERE tenant_id = :tenant AND import_file_id = :file ORDER BY id FOR SHARE")
            .param("tenant", tenant)
            .param("file", fileId)
            .query(UUID::class.java)
            .list()
        jdbc
            .sql("SELECT id FROM import_duca WHERE tenant_id = :tenant AND file_id = :file ORDER BY id FOR SHARE")
            .param("tenant", tenant)
            .param("file", fileId)
            .query(UUID::class.java)
            .list()
        jdbc
            .sql(
                "SELECT a.id FROM advance a WHERE a.tenant_id = :tenant AND a.id IN " +
                    "(SELECT advance_id FROM import_file_advance WHERE tenant_id = :tenant AND file_id = :file AND detached_at IS NULL) " +
                    "ORDER BY a.id FOR SHARE",
            ).param("tenant", tenant)
            .param("file", fileId)
            .query(UUID::class.java)
            .list()
    }

    private fun quantities(fileId: UUID): Map<UUID, Long> =
        jdbc
            .sql("SELECT product_id, quantity FROM import_file_line WHERE tenant_id = :tenant AND file_id = :file ORDER BY line_no")
            .param("tenant", TenantContext.require())
            .param("file", fileId)
            .query { rs, _ -> rs.getObject("product_id", UUID::class.java) to rs.getLong("quantity") }
            .list()
            .toMap()

    private fun update(
        file: Locked,
        sets: String,
        params: Map<String, Any?>,
        session: CurrentSession,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE import_file SET $sets, updated_at = :uNow, updated_by = :uUser, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).params(
                    params +
                        mapOf(
                            "user" to session.userId,
                            "uNow" to Instant.now(clock).toSqlTimestamp(),
                            "uUser" to session.userId,
                            "tenant" to TenantContext.require(),
                            "id" to file.id,
                            "version" to file.version,
                        ),
                ).update()
        check(updated == 1) { "the file was locked, so the conditional update must find it" }
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val ENTITY = "import_file"
        const val ENTRY_TYPE = "CO"
        const val ROLE_ADVANCES = "ADVANCES"
        const val MAX_CONCEPT = 200
        const val INVENTORY_ACCOUNT = "INVENTORY_ACCOUNT"
    }
}
