package com.bbacore.treasury.flow

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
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
import com.bbacore.treasury.api.CashFlowActivity
import com.bbacore.treasury.api.CashFlowDirection
import com.bbacore.treasury.api.CashFlowDocumentType
import com.bbacore.treasury.api.CashFlowOpenItems
import com.bbacore.treasury.api.CashFlowPlans
import com.bbacore.treasury.api.MovedDate
import com.bbacore.treasury.api.PlannedCommitment
import com.bbacore.treasury.tre.TreErrorCode
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** A commitment's status (BR-TRE-021). */
internal enum class CommitmentStatus { PLANIFICADO, CUMPLIDO, CANCELADO }

internal data class CommitmentRubro(
    val id: UUID,
    val code: String,
    val name: String,
    val activity: CashFlowActivity,
    val active: Boolean,
)

internal data class CommitmentDocument(
    val type: CashFlowDocumentType,
    val id: UUID,
    val number: String,
)

internal data class CommitmentChange(
    val version: Long,
    val oldAmount: Long,
    val newAmount: Long,
    val oldDate: LocalDate,
    val newDate: LocalDate,
    val reason: String,
    val changedAt: Instant,
    val changedBy: UUID,
)

/** UC-TRE-036..039: a commitment with its changes. */
internal data class CashFlowCommitmentResponse(
    val id: UUID,
    val version: Long,
    val direction: CashFlowDirection,
    val rubro: CommitmentRubro,
    val description: String,
    val counterparty: String?,
    val amount: Long,
    val expectedDate: LocalDate,
    val status: CommitmentStatus,
    val document: CommitmentDocument?,
    val cancelReason: String?,
    val closedAt: Instant?,
    val closedBy: UUID?,
    val changes: List<CommitmentChange>,
    val createdAt: Instant?,
    val createdBy: UUID?,
    val updatedAt: Instant?,
    val updatedBy: UUID?,
)

/** UC-TRE-040: an open item's moved date. */
internal data class CashFlowExpectedDateResponse(
    val documentType: CashFlowDocumentType,
    val documentId: UUID,
    val number: String,
    val dueDate: LocalDate,
    val expectedDate: LocalDate,
    val reason: String,
    val version: Long,
    val createdAt: Instant?,
    val createdBy: UUID?,
    val updatedAt: Instant?,
    val updatedBy: UUID?,
)

/** UC-TRE-042, UC-TRE-043. */
internal data class CashFlowSettingsResponse(
    val minimumReserve: Long?,
    val version: Long,
    val updatedAt: Instant?,
    val updatedBy: UUID?,
)

internal class CommitmentFilter(
    val statuses: List<CommitmentStatus>,
    val directions: List<CashFlowDirection>,
    val rubroId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
)

/** What a create sends (UC-TRE-037); a change (UC-TRE-038) sends any of them but the direction, and `counterparty` patched. */
internal class CommitmentValues(
    val direction: CashFlowDirection?,
    val rubroId: UUID?,
    val description: String?,
    val counterpartySent: Boolean,
    val counterparty: String?,
    val amount: Long?,
    val expectedDate: LocalDate?,
    val reason: String?,
)

/** UC-TRE-039: `CUMPLIDO` with its document, or `CANCELADO` with its reason. */
internal class CommitmentClose(
    val status: CommitmentStatus,
    val documentType: CashFlowDocumentType?,
    val documentId: UUID?,
    val reason: String?,
)

/**
 * UC-TRE-036..043: treasury's cash-flow planning (slice 14g, BR-TRE-021..023). Plain SQL under a lock and a conditional update;
 * the database's guards (`V20261211240000__tre_cash_flow_planning`) keep the same invariants for every writer.
 */
@Service
internal class CashFlowPlanService(
    private val jdbc: JdbcClient,
    private val openItems: List<CashFlowOpenItems>,
    private val audit: AuditWriter,
    private val clock: Clock,
) : CashFlowPlans {
    // ---- commitments ---------------------------------------------------------------------------------------------------------

    /** UC-TRE-036. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: CommitmentFilter,
    ): ListResponse<CashFlowCommitmentResponse> {
        val conditions = mutableListOf("c.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.statuses.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "c.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *it.map { s -> s.name }.toTypedArray())
        }
        filter.directions.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "c.direction = ANY(:directions)"
            params["directions"] = SqlArrayValue("text", *it.map { d -> d.name }.toTypedArray())
        }
        filter.rubroId?.let {
            conditions += "c.rubro_id = :rubro"
            params["rubro"] = it
        }
        filter.from?.let {
            conditions += "c.expected_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "c.expected_date <= :to"
            params["to"] = it
        }
        val direction = if (request.sort.first().descending) "DESC" else "ASC"
        val rows =
            jdbc
                .sql(
                    "$SELECT WHERE ${conditions.joinToString(" AND ")} ORDER BY c.expected_date $direction, c.id $direction " +
                        "LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(withChanges(rows.take(request.size)), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-TRE-037. */
    @Transactional
    fun create(
        values: CommitmentValues,
        session: CurrentSession,
    ): CashFlowCommitmentResponse {
        val rubro = activeRubro(checkNotNull(values.rubroId))
        val now = clock.instant()
        val id = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO cash_flow_commitment (id, tenant_id, direction, rubro_id, description, counterparty, amount, expected_date, " +
                    "created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :direction, :rubro, :description, " +
                    ":counterparty, :amount, :date, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("direction", checkNotNull(values.direction).name)
            .param("rubro", rubro.id)
            .param("description", checkNotNull(values.description))
            .param("counterparty", values.counterparty)
            .param("amount", checkNotNull(values.amount))
            .param("date", checkNotNull(values.expectedDate))
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_flow_commitment.create",
                entityType = COMMITMENT,
                entityId = id,
                after =
                    mapOf(
                        "direction" to values.direction.name,
                        "rubro" to rubro.code,
                        "description" to values.description,
                        "counterparty" to values.counterparty,
                        "amount" to values.amount,
                        "expectedDate" to values.expectedDate.toString(),
                    ),
            ),
        )
        return get(id)
    }

    /** UC-TRE-038. [values] holds the fields the body sent. */
    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        values: CommitmentValues,
        session: CurrentSession,
    ): CashFlowCommitmentResponse {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.version != expectedVersion) throw versionConflict(row.version)
        if (row.status != CommitmentStatus.PLANIFICADO) throw statusInvalid(row.status)
        val changes = linkedMapOf<String, Pair<Any?, Any?>>()
        values.rubroId?.takeIf { it != row.rubro.id }?.let { changes[RUBRO_ID] = row.rubro.id to it }
        values.description?.takeIf { it != row.description }?.let { changes[DESCRIPTION] = row.description to it }
        if (values.counterpartySent && values.counterparty != row.counterparty) {
            changes[COUNTERPARTY] = row.counterparty to values.counterparty
        }
        values.amount?.takeIf { it != row.amount }?.let { changes[AMOUNT] = row.amount to it }
        values.expectedDate?.takeIf { it != row.expectedDate }?.let { changes[EXPECTED_DATE] = row.expectedDate to it }
        if (changes.isEmpty()) return withChanges(listOf(row)).single() // A1
        val moves = AMOUNT in changes || EXPECTED_DATE in changes
        // E3: an amount or a date moves with its reason (BR-TRE-021).
        if (moves && values.reason == null) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(REASON, FieldErrorCode.REQUIRED)))
        }
        // E4: a new rubro, shared-locked and active.
        val rubro = values.rubroId?.takeIf { RUBRO_ID in changes }?.let { activeRubro(it) }
        val now = clock.instant().toSqlTimestamp()
        val newVersion = row.version + 1
        val amount = values.amount ?: row.amount
        val date = values.expectedDate ?: row.expectedDate
        if (moves) {
            jdbc
                .sql(
                    "INSERT INTO cash_flow_commitment_change (id, tenant_id, commitment_id, version, old_amount, new_amount, old_date, " +
                        "new_date, reason, changed_at, changed_by) VALUES (:id, :tenant, :commitment, :version, :oldAmount, :newAmount, " +
                        ":oldDate, :newDate, :reason, :now, :user)",
                ).param("id", UuidV7.generate(clock.instant()))
                .param("tenant", TenantContext.require())
                .param("commitment", id)
                .param("version", newVersion)
                .param("oldAmount", row.amount)
                .param("newAmount", amount)
                .param("oldDate", row.expectedDate)
                .param("newDate", date)
                .param("reason", values.reason)
                .param("now", now)
                .param("user", session.userId)
                .update()
        }
        val updated =
            jdbc
                .sql(
                    "UPDATE cash_flow_commitment SET rubro_id = :rubro, description = :description, counterparty = :counterparty, " +
                        "amount = :amount, expected_date = :date, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("rubro", rubro?.id ?: row.rubro.id)
                .param("description", values.description ?: row.description)
                .param("counterparty", if (values.counterpartySent) values.counterparty else row.counterparty)
                .param("amount", amount)
                .param("date", date)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the commitment was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_flow_commitment.update",
                entityType = COMMITMENT,
                entityId = id,
                // The description on both sides names the commitment in the log's list (UC-AUD-001); equal, it is no change row.
                before = mapOf(DESCRIPTION to row.description) + changes.mapValues { auditValue(it.value.first) },
                after =
                    mapOf(DESCRIPTION to (values.description ?: row.description)) +
                        changes.mapValues { auditValue(it.value.second) } +
                        (if (moves) mapOf(REASON to values.reason) else emptyMap()),
            ),
        )
        return get(id)
    }

    /** UC-TRE-039. */
    @Transactional
    fun close(
        id: UUID,
        expectedVersion: Long,
        close: CommitmentClose,
        session: CurrentSession,
    ): CashFlowCommitmentResponse {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.version != expectedVersion) throw versionConflict(row.version)
        if (row.status != CommitmentStatus.PLANIFICADO) throw statusInvalid(row.status) // E3
        val number =
            if (close.status == CommitmentStatus.CUMPLIDO) {
                liveNumber(checkNotNull(close.documentType), checkNotNull(close.documentId))
                    ?: throw ApiException(
                        GenericErrorCode.VALIDATION_FAILED,
                        fieldErrors = listOf(FieldError(DOCUMENT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                    ) // E4
            } else {
                null
            }
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE cash_flow_commitment SET status = :status, document_type = :type, document_id = :document, " +
                        "document_number = :number, cancel_reason = :reason, closed_at = :now, closed_by = :user, updated_at = :now, " +
                        "updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("status", close.status.name)
                .param("type", close.documentType?.name)
                .param("document", close.documentId)
                .param("number", number)
                .param("reason", close.reason)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the commitment was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_flow_commitment.close",
                entityType = COMMITMENT,
                entityId = id,
                before = mapOf(DESCRIPTION to row.description, "status" to row.status.name),
                after =
                    mapOf(
                        DESCRIPTION to row.description,
                        "status" to close.status.name,
                        "documentType" to close.documentType?.name,
                        "documentNumber" to number,
                        "reason" to close.reason,
                    ),
            ),
        )
        return get(id)
    }

    // ---- expected dates ------------------------------------------------------------------------------------------------------

    /** UC-TRE-040. */
    @Transactional
    fun moveDate(
        type: CashFlowDocumentType,
        documentId: UUID,
        expectedVersion: Long,
        expectedDate: LocalDate,
        reason: String,
        session: CurrentSession,
    ): CashFlowExpectedDateResponse {
        // Step 3 (E2, E3): the owner shares the document's lock and answers its balance at today.
        val item = ownerOf(type)?.open(type, documentId) ?: throw notFound()
        if (item.open <= 0) {
            throw ApiException(TreErrorCode.TRE_OPEN_ITEM_NOT_OPEN, mapOf("documentType" to type.name, "documentId" to documentId))
        }
        // Step 4 (E4): the document's row, locked; version 0 when none.
        val current = movedRow(type, documentId, lock = true)
        val version = current?.version ?: 0
        if (version != expectedVersion) throw versionConflict(version)
        val now = clock.instant().toSqlTimestamp()
        if (current == null) {
            // Two first moves at once: the second waits for the first, inserts nothing and answers the real version.
            val inserted =
                jdbc
                    .sql(
                        "INSERT INTO cash_flow_expected_date (id, tenant_id, document_type, document_id, expected_date, reason, " +
                            "created_at, " +
                            "created_by, updated_at, updated_by) VALUES (:id, :tenant, :type, :document, :date, :reason, :now, :user, " +
                            ":now, :user) ON CONFLICT (tenant_id, document_type, document_id) DO NOTHING",
                    ).param("id", UuidV7.generate(clock.instant()))
                    .param("tenant", TenantContext.require())
                    .param("type", type.name)
                    .param("document", documentId)
                    .param("date", expectedDate)
                    .param("reason", reason)
                    .param("now", now)
                    .param("user", session.userId)
                    .update()
            if (inserted == 0) throw versionConflict(movedRow(type, documentId, lock = false)?.version ?: 0)
        } else {
            val updated =
                jdbc
                    .sql(
                        "UPDATE cash_flow_expected_date SET expected_date = :date, reason = :reason, " +
                            "updated_at = :now, updated_by = :user, " +
                            "version = version + 1 WHERE tenant_id = :tenant AND document_type = :type AND document_id = :document " +
                            "AND version = :version",
                    ).param("date", expectedDate)
                    .param("reason", reason)
                    .param("now", now)
                    .param("user", session.userId)
                    .param("tenant", TenantContext.require())
                    .param("type", type.name)
                    .param("document", documentId)
                    .param("version", version)
                    .update()
            check(updated == 1) { "the row was locked, so the conditional update must find it" }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_flow_expected_date.set",
                entityType = EXPECTED_DATE_ENTITY,
                entityId = documentId,
                before = mapOf("documentType" to type.name, "number" to item.number, "expectedDate" to current?.expectedDate?.toString()),
                after =
                    mapOf(
                        "documentType" to type.name,
                        "number" to item.number,
                        "dueDate" to item.dueDate.toString(),
                        "expectedDate" to expectedDate.toString(),
                        "reason" to reason,
                    ),
            ),
        )
        val saved = checkNotNull(movedRow(type, documentId, lock = false))
        return CashFlowExpectedDateResponse(
            type,
            documentId,
            item.number,
            item.dueDate,
            saved.expectedDate,
            saved.reason,
            saved.version,
            saved.createdAt,
            saved.createdBy,
            saved.updatedAt,
            saved.updatedBy,
        )
    }

    /** UC-TRE-041. */
    @Transactional
    fun clearDate(
        type: CashFlowDocumentType,
        documentId: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ) {
        val current = movedRow(type, documentId, lock = true) ?: throw notFound() // E1
        if (current.version != expectedVersion) throw versionConflict(current.version)
        val deleted =
            jdbc
                .sql(
                    "DELETE FROM cash_flow_expected_date WHERE tenant_id = :tenant AND document_type = :type AND document_id = :document " +
                        "AND version = :version",
                ).param("tenant", TenantContext.require())
                .param("type", type.name)
                .param("document", documentId)
                .param("version", current.version)
                .update()
        check(deleted == 1) { "the row was locked, so the conditional delete must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_flow_expected_date.clear",
                entityType = EXPECTED_DATE_ENTITY,
                entityId = documentId,
                before = mapOf("documentType" to type.name, "expectedDate" to current.expectedDate.toString(), "reason" to current.reason),
            ),
        )
    }

    // ---- settings ------------------------------------------------------------------------------------------------------------

    /** UC-TRE-042. */
    @Transactional(readOnly = true)
    fun settings(): CashFlowSettingsResponse = settingRow(lock = false) ?: CashFlowSettingsResponse(null, 0, null, null)

    /** UC-TRE-043. */
    @Transactional
    fun updateSettings(
        expectedVersion: Long,
        minimumReserve: Long?,
        session: CurrentSession,
    ): CashFlowSettingsResponse {
        val current = settingRow(lock = true)
        val version = current?.version ?: 0
        if (version != expectedVersion) throw versionConflict(version)
        if (current != null && current.minimumReserve == minimumReserve) return current // A1
        val now = clock.instant().toSqlTimestamp()
        if (current == null) {
            val inserted =
                jdbc
                    .sql(
                        "INSERT INTO cash_flow_setting (id, tenant_id, minimum_reserve, created_at, created_by, updated_at, updated_by) " +
                            "VALUES (:id, :tenant, :reserve, :now, :user, :now, :user) ON CONFLICT (tenant_id) DO NOTHING",
                    ).param("id", UuidV7.generate(clock.instant()))
                    .param("tenant", TenantContext.require())
                    .param("reserve", minimumReserve)
                    .param("now", now)
                    .param("user", session.userId)
                    .update()
            if (inserted == 0) throw versionConflict(settingRow(lock = false)?.version ?: 0)
        } else {
            val updated =
                jdbc
                    .sql(
                        "UPDATE cash_flow_setting SET minimum_reserve = :reserve, updated_at = :now, updated_by = :user, " +
                            "version = version + 1 WHERE tenant_id = :tenant AND version = :version",
                    ).param("reserve", minimumReserve)
                    .param("now", now)
                    .param("user", session.userId)
                    .param("tenant", TenantContext.require())
                    .param("version", version)
                    .update()
            check(updated == 1) { "the row was locked, so the conditional update must find it" }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_flow_setting.update",
                entityType = SETTING,
                entityId = checkNotNull(settingId()),
                severity = AuditSeverity.WARNING,
                before = mapOf("minimumReserve" to current?.minimumReserve),
                after = mapOf("minimumReserve" to minimumReserve),
            ),
        )
        return checkNotNull(settingRow(lock = false))
    }

    // ---- CashFlowPlans (reporting's projection) ------------------------------------------------------------------------------

    override fun planned(to: LocalDate): List<PlannedCommitment> =
        jdbc
            .sql(
                "SELECT id, direction, rubro_id, description, counterparty, amount, expected_date FROM cash_flow_commitment " +
                    "WHERE tenant_id = :tenant AND status = 'PLANIFICADO' AND expected_date <= :to ORDER BY expected_date, id",
            ).param("tenant", TenantContext.require())
            .param("to", to)
            .query { rs, _ ->
                PlannedCommitment(
                    rs.getObject("id", UUID::class.java),
                    CashFlowDirection.valueOf(rs.getString("direction")),
                    rs.getObject("rubro_id", UUID::class.java),
                    rs.getString("description"),
                    rs.getString("counterparty"),
                    rs.getLong("amount"),
                    rs.getObject("expected_date", LocalDate::class.java),
                )
            }.list()

    override fun movedDates(): List<MovedDate> =
        jdbc
            .sql(
                "SELECT document_type, document_id, expected_date, reason, version FROM cash_flow_expected_date " +
                    "WHERE tenant_id = :tenant ORDER BY document_type, document_id",
            ).param("tenant", TenantContext.require())
            .query { rs, _ ->
                MovedDate(
                    CashFlowDocumentType.valueOf(rs.getString("document_type")),
                    rs.getObject("document_id", UUID::class.java),
                    rs.getObject("expected_date", LocalDate::class.java),
                    rs.getString("reason"),
                    rs.getLong("version"),
                )
            }.list()

    override fun minimumReserve(): Long? = settingRow(lock = false)?.minimumReserve

    // ---- helpers -------------------------------------------------------------------------------------------------------------

    private class MovedRow(
        val expectedDate: LocalDate,
        val reason: String,
        val version: Long,
        val createdAt: Instant?,
        val createdBy: UUID?,
        val updatedAt: Instant?,
        val updatedBy: UUID?,
    )

    private fun ownerOf(type: CashFlowDocumentType): CashFlowOpenItems? = openItems.firstOrNull { type in it.types }

    /** A live document's number: a bank movement is treasury's own, the others their owner's. */
    private fun liveNumber(
        type: CashFlowDocumentType,
        id: UUID,
    ): String? =
        if (type == CashFlowDocumentType.BANK_MOVEMENT) {
            jdbc
                .sql("SELECT bank_reference FROM bank_movement WHERE tenant_id = :tenant AND id = :id AND status = 'REGISTRADO' FOR SHARE")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query(String::class.java)
                .optional()
                .orElse(null)
        } else {
            ownerOf(type)?.live(type, id)
        }

    /** UC-TRE-037 E2, E3: the rubro shared-locked, so its deactivation waits; another company's is unknown. */
    private fun activeRubro(id: UUID): CommitmentRubro {
        val rubro =
            jdbc
                .sql("SELECT id, code, name, activity, active FROM cash_flow_rubro WHERE tenant_id = :tenant AND id = :id FOR SHARE")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ -> rubro(rs) }
                .optional()
                .orElse(null)
                ?: throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(RUBRO_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
        if (!rubro.active) throw ApiException(TreErrorCode.TRE_RUBRO_INACTIVE, mapOf("rubroId" to id))
        return rubro
    }

    private fun get(id: UUID): CashFlowCommitmentResponse = withChanges(listOf(checkNotNull(find(id, lock = false)))).single()

    private fun find(
        id: UUID,
        lock: Boolean,
    ): CashFlowCommitmentResponse? =
        jdbc
            .sql("$SELECT WHERE c.tenant_id = :tenant AND c.id = :id" + if (lock) " FOR NO KEY UPDATE OF c" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun withChanges(rows: List<CashFlowCommitmentResponse>): List<CashFlowCommitmentResponse> {
        if (rows.isEmpty()) return rows
        val changes =
            jdbc
                .sql(
                    "SELECT commitment_id, version, old_amount, new_amount, old_date, new_date, reason, changed_at, changed_by " +
                        "FROM cash_flow_commitment_change WHERE tenant_id = :tenant AND commitment_id = ANY(:ids) " +
                        "ORDER BY commitment_id, version",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *rows.map { it.id }.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("commitment_id", UUID::class.java) to
                        CommitmentChange(
                            rs.getLong("version"),
                            rs.getLong("old_amount"),
                            rs.getLong("new_amount"),
                            rs.getObject("old_date", LocalDate::class.java),
                            rs.getObject("new_date", LocalDate::class.java),
                            rs.getString("reason"),
                            checkNotNull(rs.instantOrNull("changed_at")),
                            rs.getObject("changed_by", UUID::class.java),
                        )
                }.list()
                .groupBy({ it.first }, { it.second })
        return rows.map { it.copy(changes = changes[it.id].orEmpty()) }
    }

    private fun movedRow(
        type: CashFlowDocumentType,
        documentId: UUID,
        lock: Boolean,
    ): MovedRow? =
        jdbc
            .sql(
                "SELECT expected_date, reason, version, created_at, created_by, updated_at, updated_by FROM cash_flow_expected_date " +
                    "WHERE tenant_id = :tenant AND document_type = :type AND document_id = :document" + if (lock) " FOR UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("type", type.name)
            .param("document", documentId)
            .query { rs, _ ->
                MovedRow(
                    rs.getObject("expected_date", LocalDate::class.java),
                    rs.getString("reason"),
                    rs.getLong("version"),
                    rs.instantOrNull("created_at"),
                    rs.getObject("created_by", UUID::class.java),
                    rs.instantOrNull("updated_at"),
                    rs.getObject("updated_by", UUID::class.java),
                )
            }.optional()
            .orElse(null)

    private fun settingRow(lock: Boolean): CashFlowSettingsResponse? =
        jdbc
            .sql(
                "SELECT minimum_reserve, version, updated_at, updated_by FROM cash_flow_setting WHERE tenant_id = :tenant" +
                    if (lock) " FOR UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .query { rs, _ ->
                CashFlowSettingsResponse(
                    rs.getObject("minimum_reserve", java.lang.Long::class.java)?.toLong(),
                    rs.getLong("version"),
                    rs.instantOrNull("updated_at"),
                    rs.getObject("updated_by", UUID::class.java),
                )
            }.optional()
            .orElse(null)

    private fun settingId(): UUID? =
        jdbc
            .sql("SELECT id FROM cash_flow_setting WHERE tenant_id = :tenant")
            .param("tenant", TenantContext.require())
            .query(UUID::class.java)
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): CashFlowCommitmentResponse =
        CashFlowCommitmentResponse(
            id = rs.getObject("id", UUID::class.java),
            version = rs.getLong("version"),
            direction = CashFlowDirection.valueOf(rs.getString("direction")),
            rubro =
                CommitmentRubro(
                    rs.getObject("rubro_id", UUID::class.java),
                    rs.getString("rubro_code"),
                    rs.getString("rubro_name"),
                    CashFlowActivity.valueOf(rs.getString("rubro_activity")),
                    rs.getBoolean("rubro_active"),
                ),
            description = rs.getString("description"),
            counterparty = rs.getString("counterparty"),
            amount = rs.getLong("amount"),
            expectedDate = rs.getObject("expected_date", LocalDate::class.java),
            status = CommitmentStatus.valueOf(rs.getString("status")),
            document =
                rs.getString("document_type")?.let {
                    CommitmentDocument(
                        CashFlowDocumentType.valueOf(it),
                        rs.getObject("document_id", UUID::class.java),
                        rs.getString("document_number"),
                    )
                },
            cancelReason = rs.getString("cancel_reason"),
            closedAt = rs.instantOrNull("closed_at"),
            closedBy = rs.getObject("closed_by", UUID::class.java),
            changes = emptyList(),
            createdAt = rs.instantOrNull("created_at"),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = rs.instantOrNull("updated_at"),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    private fun rubro(rs: ResultSet) =
        CommitmentRubro(
            rs.getObject("id", UUID::class.java),
            rs.getString("code"),
            rs.getString("name"),
            CashFlowActivity.valueOf(rs.getString("activity")),
            rs.getBoolean("active"),
        )

    private fun auditValue(value: Any?): Any? =
        when (value) {
            is LocalDate -> value.toString()
            is UUID -> value.toString()
            else -> value
        }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun versionConflict(current: Long) = ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to current))

    private fun statusInvalid(status: CommitmentStatus) =
        ApiException(TreErrorCode.TRE_COMMITMENT_STATUS_INVALID, mapOf("status" to status.name))

    companion object {
        const val DIRECTION = "direction"
        const val RUBRO_ID = "rubroId"
        const val DESCRIPTION = "description"
        const val COUNTERPARTY = "counterparty"
        const val AMOUNT = "amount"
        const val EXPECTED_DATE = "expectedDate"
        const val REASON = "reason"
        const val STATUS = "status"
        const val DOCUMENT_TYPE = "documentType"
        const val DOCUMENT_ID = "documentId"
        const val MINIMUM_RESERVE = "minimumReserve"
        const val COMMITMENT = "cash_flow_commitment"
        const val EXPECTED_DATE_ENTITY = "cash_flow_expected_date"
        const val SETTING = "cash_flow_setting"

        private const val SELECT =
            "SELECT c.id, c.version, c.direction, c.rubro_id, r.code AS rubro_code, r.name AS rubro_name, " +
                "r.activity AS rubro_activity, r.active AS rubro_active, c.description, c.counterparty, c.amount, c.expected_date, " +
                "c.status, c.document_type, c.document_id, c.document_number, c.cancel_reason, c.closed_at, c.closed_by, c.created_at, " +
                "c.created_by, c.updated_at, c.updated_by FROM cash_flow_commitment c " +
                "JOIN cash_flow_rubro r ON r.tenant_id = c.tenant_id AND r.id = c.rubro_id"
    }
}
