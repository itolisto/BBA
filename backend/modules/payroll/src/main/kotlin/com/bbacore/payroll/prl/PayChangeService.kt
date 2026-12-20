package com.bbacore.payroll.prl

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.tax.api.LegalParameters
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** What a proposal carries once its body is read (UC-PRL-051): the controller has checked the shape of the kind. */
internal class PayChangeInput(
    val kind: PayChangeKind,
    val amount: Long,
    val principal: Long?,
    val optIn: Boolean?,
    val effectiveFrom: LocalDate,
    val support: String,
    val agreement: String?,
    val indicator: String?,
    /** V338 HR-3: saved as a draft (no round) instead of sent. */
    val draft: Boolean = false,
)

/**
 * UC-PRL-051..054, UC-PRL-120..122 (BR-PRL-042, BR-PRL-043, BR-PRL-046): the pay changes. A change is proposed by one person and approved or rejected by
 * another in a `PAYROLL_CHANGE` round of one step; approving writes the salary row, the standing concept or the loan. Plain SQL under
 * locks taken in one order: the change, its round (the engine's step), the file, then the insert; the database's guards keep each
 * invariant again (`V20261214580000__prl_pay_changes`).
 */
@Service
internal class PayChangeService(
    private val jdbc: JdbcClient,
    private val approvals: Approvals,
    private val audit: AuditWriter,
    private val parameters: LegalParameters,
    private val clock: Clock,
    private val mapper: JsonMapper,
) {
    private class FileRow(
        val id: UUID,
        val code: String,
        val status: String,
        val hireDate: LocalDate,
        val frequency: String,
        val workCentre: String,
        val activity: String,
        val productivityAllowed: Boolean,
        val version: Long,
    )

    // ---- UC-PRL-051 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun propose(
        fileId: UUID,
        input: PayChangeInput,
        session: CurrentSession,
    ): PayChangeResponse {
        val file = lockFile(fileId) ?: throw notFound() // E9
        if (file.status != "ACTIVO") throw ApiException(PrlErrorCode.PRL_EMPLOYEE_NOT_ACTIVE, mapOf("status" to file.status)) // E3
        openOf(fileId)?.let { throw ApiException(PrlErrorCode.PRL_CHANGE_PENDING, mapOf("change" to it.toString())) } // E4
        checkDay(input.effectiveFrom, file) // E5
        // A draft waits for the date's resolution and the amounts' checks until it is sent (UC-PRL-121).
        val applied = if (input.draft) input.effectiveFrom else prepare(file, input)
        val id = UuidV7.generate(clock.instant())
        val round = if (input.draft) null else approvals.submit(Subject(SubjectType.PAYROLL_CHANGE, id), session.userId).id
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO payroll_pay_change (id, tenant_id, payroll_employee_id, kind, amount, principal, opt_in, effective_from, " +
                    "support, agreement, indicator, status, round_id, previous_amount, proposed_by, created_at, created_by, " +
                    "updated_at, updated_by) VALUES " +
                    "(:id, :tenant, :file, :kind, :amount, :principal, :optIn, :from, :support, :agreement, :indicator, :status, " +
                    ":round, :previous, :user, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("kind", input.kind.name)
            .param("amount", input.amount)
            .param("principal", input.principal)
            .param("optIn", input.optIn)
            .param("from", applied)
            .param("support", input.support)
            .param("agreement", input.agreement)
            .param("indicator", input.indicator)
            .param("status", if (input.draft) "BORRADOR" else "PENDIENTE")
            .param("round", round)
            .param("previous", previousOf(fileId, input.kind, applied))
            .param("user", session.userId)
            .param("now", now)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = if (input.draft) "payroll_pay_change.draft" else "payroll_pay_change.propose",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "employeeCode" to file.code,
                        "kind" to input.kind.name,
                        "amount" to input.amount,
                        "effectiveFrom" to applied.toString(),
                    ),
            ),
        )
        return checkNotNull(read(id))
    }

    /** The checks a proposal and a send share: the date's resolution and the amounts (E2, E5 to E8); returns the date applied. */
    private fun prepare(
        file: FileRow,
        input: PayChangeInput,
    ): LocalDate {
        val applied = resolveDate(file.frequency, input.effectiveFrom) // A2
        takenReason(file, input.kind, applied)?.let { throw dateInvalid(it) } // E5
        checkAmounts(file, input, applied) // E2, E6, E7, E8
        return applied
    }

    // ---- UC-PRL-121 ---------------------------------------------------------------------------------------------------------

    /** The kind of the change [id], for the controller to read the body by it; a change that is not the company's is not found. */
    @Transactional(readOnly = true)
    fun kindOf(id: UUID): PayChangeKind =
        jdbc
            .sql("SELECT kind FROM payroll_pay_change WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(String::class.java)
            .optional()
            .map { PayChangeKind.valueOf(it) }
            .orElseThrow { notFound() }

    @Transactional
    fun update(
        id: UUID,
        expectedVersion: Long,
        input: PayChangeInput,
        session: CurrentSession,
    ): PayChangeResponse {
        val change = lockChange(id) ?: throw notFound() // E4
        requireProposer(change, session) // E1
        if (change.status != PayChangeStatus.BORRADOR && change.status != PayChangeStatus.DEVUELTA) throw statusInvalid(change.status) // E3
        versionCheck(change, expectedVersion) // E4
        if (input.draft && change.status != PayChangeStatus.BORRADOR) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(DRAFT, FieldErrorCode.NOT_ALLOWED_VALUE)),
            ) // E2
        }
        val file = checkNotNull(lockFile(change.employeeId)) { "a change's file is never deleted" }
        if (file.status != "ACTIVO") throw ApiException(PrlErrorCode.PRL_EMPLOYEE_NOT_ACTIVE, mapOf("status" to file.status)) // E5
        checkDay(input.effectiveFrom, file) // E6
        val now = clock.instant().toSqlTimestamp()
        if (input.draft) {
            // A1: the draft saved in place, at the same revision.
            updateRow(
                "UPDATE payroll_pay_change SET amount = :amount, principal = :principal, opt_in = :optIn, effective_from = :from, " +
                    "support = :support, agreement = :agreement, indicator = :indicator, previous_amount = :previous, " +
                    "updated_at = :now, updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                change,
                session,
                now,
                contentParams(input, input.effectiveFrom, previousOf(change.employeeId, change.kind, input.effectiveFrom)),
            )
            auditUpdate("payroll_pay_change.update", change, file, input, input.effectiveFrom, session)
            return checkNotNull(read(id))
        }
        val applied = prepare(file, input) // E6
        keepRevision(change, session, now)
        val round = approvals.submit(Subject(SubjectType.PAYROLL_CHANGE, id), session.userId)
        updateRow(
            "UPDATE payroll_pay_change SET amount = :amount, principal = :principal, opt_in = :optIn, effective_from = :from, " +
                "support = :support, agreement = :agreement, indicator = :indicator, previous_amount = :previous, " +
                "status = 'PENDIENTE', round_id = :round, revision = revision + 1, reject_reason = NULL, resolved_by = NULL, " +
                "resolved_at = NULL, decision_note = NULL, updated_at = :now, updated_by = :user, version = version + 1 " +
                "WHERE tenant_id = :tenant AND id = :id AND version = :version",
            change,
            session,
            now,
            contentParams(input, applied, previousOf(change.employeeId, change.kind, applied)) + mapOf("round" to round.id),
        )
        auditUpdate("payroll_pay_change.send", change, file, input, applied, session)
        return checkNotNull(read(id))
    }

    private fun contentParams(
        input: PayChangeInput,
        date: LocalDate,
        previous: Long?,
    ): Map<String, Any?> =
        mapOf(
            "amount" to input.amount,
            "principal" to input.principal,
            "optIn" to input.optIn,
            "from" to date,
            "support" to input.support,
            "agreement" to input.agreement,
            "indicator" to input.indicator,
            "previous" to previous,
        )

    private fun auditUpdate(
        action: String,
        change: Locked,
        file: FileRow,
        input: PayChangeInput,
        date: LocalDate,
        session: CurrentSession,
    ) = audit.write(
        AuditEvent(
            actor = AuditActor.User(session.userId),
            action = action,
            entityType = ENTITY,
            entityId = change.id,
            before = mapOf("status" to change.status.name, "revision" to change.revision),
            after =
                mapOf(
                    "employeeCode" to file.code,
                    "kind" to change.kind.name,
                    "amount" to input.amount,
                    "effectiveFrom" to date.toString(),
                ),
        ),
    )

    /** BR-PRL-078: the revision a send leaves, with the note that returned it, kept before the change moves on. */
    private fun keepRevision(
        change: Locked,
        session: CurrentSession,
        now: java.time.OffsetDateTime,
    ) {
        val snapshot =
            mapOf(
                "kind" to change.kind.name,
                "amount" to change.amount,
                "principal" to change.principal,
                "optIn" to change.optIn,
                "effectiveFrom" to change.effectiveFrom.toString(),
                "support" to change.support,
                "agreement" to change.agreement,
                "indicator" to change.indicator,
                "previousAmount" to change.previousAmount,
                "status" to change.status.name,
                "rejectReason" to change.rejectReason,
                "resolvedBy" to change.resolvedBy?.toString(),
                "resolvedAt" to change.resolvedAt?.toString(),
                "roundId" to change.roundId?.toString(),
            )
        jdbc
            .sql(
                "INSERT INTO payroll_request_revision (id, tenant_id, subject_kind, subject_id, revision, snapshot, note, recorded_by, " +
                    "recorded_at) VALUES (:id, :tenant, 'PAY_CHANGE', :subject, :revision, CAST(:snapshot AS jsonb), :note, :user, :now)",
            ).param("id", UuidV7.generate(clock.instant()))
            .param("tenant", TenantContext.require())
            .param("subject", change.id)
            .param("revision", change.revision)
            .param("snapshot", mapper.writeValueAsString(snapshot))
            .param("note", change.rejectReason)
            .param("user", session.userId)
            .param("now", now)
            .update()
    }

    // ---- UC-PRL-122 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun discard(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): PayChangeResponse {
        val change = lockChange(id) ?: throw notFound() // E3
        requireProposer(change, session) // E1
        if (change.status != PayChangeStatus.BORRADOR) throw statusInvalid(change.status) // E2
        versionCheck(change, expectedVersion) // E3
        updateRow(
            "UPDATE payroll_pay_change SET status = 'DESCARTADA', updated_at = :now, updated_by = :user, version = version + 1 " +
                "WHERE tenant_id = :tenant AND id = :id AND version = :version",
            change,
            session,
            clock.instant().toSqlTimestamp(),
            emptyMap(),
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_pay_change.discard",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to PayChangeStatus.BORRADOR.name),
                after = mapOf("status" to PayChangeStatus.DESCARTADA.name, "kind" to change.kind.name),
            ),
        )
        return checkNotNull(read(id))
    }

    private fun updateRow(
        sql: String,
        change: Locked,
        session: CurrentSession,
        now: java.time.OffsetDateTime,
        extra: Map<String, Any?>,
    ) {
        val updated =
            jdbc
                .sql(sql)
                .params(
                    extra +
                        mapOf(
                            "user" to session.userId,
                            "now" to now,
                            "tenant" to TenantContext.require(),
                            "id" to change.id,
                            "version" to change.version,
                        ),
                ).update()
        check(updated == 1) { "the change was locked, so the conditional update must find it" }
    }

    private fun requireProposer(
        change: Locked,
        session: CurrentSession,
    ) {
        if (change.proposedBy != session.userId) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("reason" to "NOT_PROPOSER"))
        }
    }

    // ---- UC-PRL-053 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        body: JsonNode?,
        session: CurrentSession,
    ): PayChangeResponse {
        val change = lockChange(id) ?: throw notFound()
        if (change.status != PayChangeStatus.PENDIENTE) throw statusInvalid(change.status) // E3
        versionCheck(change, expectedVersion) // E2
        val file = checkNotNull(lockFile(change.employeeId)) { "a change's file is never deleted" }
        if (file.status != "ACTIVO") throw ApiException(PrlErrorCode.PRL_EMPLOYEE_NOT_ACTIVE, mapOf("status" to file.status)) // E6
        // E4: the proposer is barred by the engine, an administrator included
        approvals.approve(checkNotNull(change.roundId), session.userId)
        val typed = approvalBody(change.kind, body) // E5, E9
        if (typed.salary != null && typed.salary != change.amount) throw ApiException(PrlErrorCode.PRL_CHANGE_CONFIRMATION_MISMATCH) // E5
        checkUnmoved(change) // E10
        val applied = resolveDate(file.frequency, change.effectiveFrom) // A1
        takenReason(file, change.kind, applied)?.let { throw dateInvalid(it) } // E8
        if (change.kind == PayChangeKind.SUELDO) checkMinimum(file, applied, change.amount) // E7
        if (change.kind == PayChangeKind.PRESTAMO && activeLoanOf(file.id)) throw notUnique(KIND) // BR-PRL-046
        val before = if (change.kind == PayChangeKind.SUELDO) salaryOn(file.id, applied) else conceptOn(file.id, change.kind, applied)
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_pay_change SET status = 'APROBADO', resolved_by = :user, resolved_at = :now, effective_from = :from, " +
                        "decision_note = :note, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("user", session.userId)
                .param("note", typed.note)
                .param("now", now)
                .param("from", applied)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", change.version)
                .update()
        check(updated == 1) { "the change was locked, so the conditional update must find it" }
        when {
            change.kind == PayChangeKind.SUELDO -> {
                insertSalary(file.id, applied, change.amount, change.support, session, now)
                bumpFile(file, session, now)
            }
            change.kind == PayChangeKind.PRESTAMO -> insertLoan(change, session, now)
            else -> insertConcept(change, applied, session, now)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_pay_change.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to PayChangeStatus.PENDIENTE.name, "previousAmount" to before),
                after =
                    mapOf(
                        "employeeCode" to file.code,
                        "kind" to change.kind.name,
                        "amount" to change.amount,
                        "effectiveFrom" to applied.toString(),
                        "status" to PayChangeStatus.APROBADO.name,
                    ),
            ),
        )
        return checkNotNull(read(id))
    }

    // ---- UC-PRL-054, UC-PRL-120 ---------------------------------------------------------------------------------------------

    /** UC-PRL-120 (to [PayChangeStatus.DEVUELTA]) and UC-PRL-054 (to [PayChangeStatus.RECHAZADO], "No autorizada"); [note] is checked. */
    @Transactional
    fun decide(
        id: UUID,
        expectedVersion: Long,
        status: PayChangeStatus,
        note: String,
        session: CurrentSession,
    ): PayChangeResponse {
        require(status == PayChangeStatus.DEVUELTA || status == PayChangeStatus.RECHAZADO)
        val change = lockChange(id) ?: throw notFound()
        if (change.status != PayChangeStatus.PENDIENTE) throw statusInvalid(change.status) // E3
        versionCheck(change, expectedVersion)
        approvals.reject(checkNotNull(change.roundId), session.userId, note) // E4
        lockFile(change.employeeId)
        updateRow(
            "UPDATE payroll_pay_change SET status = '${status.name}', resolved_by = :user, resolved_at = :now, reject_reason = :note, " +
                "updated_at = :now, updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
            change,
            session,
            clock.instant().toSqlTimestamp(),
            mapOf("note" to note),
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = if (status == PayChangeStatus.DEVUELTA) "payroll_pay_change.return" else "payroll_pay_change.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to PayChangeStatus.PENDIENTE.name),
                after = mapOf("status" to status.name, "reason" to note, "kind" to change.kind.name),
            ),
        )
        return checkNotNull(read(id))
    }

    // ---- UC-PRL-052 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: PayChangeFilter,
    ): PayChangeListResponse {
        val conditions = mutableListOf("c.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.statuses.isNotEmpty()) {
            conditions += "c.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *filter.statuses.toTypedArray())
        }
        if (filter.kinds.isNotEmpty()) {
            conditions += "c.kind = ANY(:kinds)"
            params["kinds"] = SqlArrayValue("text", *filter.kinds.toTypedArray())
        }
        filter.employeeId?.let {
            conditions += "c.payroll_employee_id = :employee"
            params["employee"] = it
        }
        filter.from?.let {
            conditions += "c.effective_from >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "c.effective_from <= :to"
            params["to"] = it
        }
        val where = conditions.joinToString(" AND ")
        val order = (request.sort.map { orderOf(it) } + "c.id").joinToString()
        val total =
            jdbc
                .sql("SELECT count(*) FROM payroll_pay_change c WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val rows =
            jdbc
                .sql("$SELECT WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> changeOf(rs) }
                .list()
        return PayChangeListResponse(
            rows.take(request.size),
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    private fun orderOf(key: SortKey): String {
        val column =
            when (key.field) {
                "createdAt" -> "c.created_at"
                "effectiveFrom" -> "c.effective_from"
                "resolvedAt" -> "c.resolved_at"
                "employeeCode" -> "f.employee_code"
                else -> error("whitelisted by the list's spec")
            }
        return if (key.descending) "$column DESC NULLS LAST" else "$column NULLS LAST"
    }

    // ---- reads --------------------------------------------------------------------------------------------------------------

    /** UC-PRL-005: the file's one `PENDIENTE` change, or null. */
    fun pendingChange(fileId: UUID): PayChangeResponse? =
        jdbc
            .sql("$SELECT WHERE c.tenant_id = :tenant AND c.payroll_employee_id = :file AND c.status = 'PENDIENTE'")
            .param("tenant", TenantContext.require())
            .param("file", fileId)
            .query { rs, _ -> changeOf(rs) }
            .optional()
            .orElse(null)

    /** UC-PRL-005: the concepts and the opt-in in force on [date]: the latest row of each kind on or before it, an amount of 0 ending it. */
    fun conceptsInForce(
        fileId: UUID,
        date: LocalDate,
    ): List<ConceptInForce> =
        jdbc
            .sql(
                "SELECT DISTINCT ON (kind) kind, amount, opt_in, valid_from, change_id, movement_id FROM payroll_pay_concept " +
                    "WHERE tenant_id = :tenant AND payroll_employee_id = :file AND valid_from <= :date ORDER BY kind, valid_from DESC",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("date", date)
            .query { rs, _ ->
                ConceptInForce(
                    kind = PayChangeKind.valueOf(rs.getString("kind")),
                    amount = rs.getLong("amount"),
                    optIn = rs.getBoolean("opt_in").takeUnless { rs.wasNull() },
                    validFrom = rs.getObject("valid_from", LocalDate::class.java),
                    changeId = rs.getObject("change_id", UUID::class.java),
                    movementId = rs.getObject("movement_id", UUID::class.java),
                )
            }.list()
            .filter { it.kind == PayChangeKind.COTIZACION_INCENTIVO || it.amount > 0 }

    // ---- V338 HR-1: an Alta's extra bonus (BR-PRL-072) -----------------------------------------------------------------------

    /**
     * UC-PRL-100: the `BONO_EXTRA` concept of the Alta [movementId] for the file [fileId], from the hire date [validFrom], with no
     * approved change behind it; the database's guard ties it to its own registered Alta and the file `ALTA_REGISTRADA`.
     */
    internal fun insertMovementBonus(
        fileId: UUID,
        movementId: UUID,
        amount: Long,
        validFrom: LocalDate,
        session: CurrentSession,
    ) {
        val now = clock.instant()
        jdbc
            .sql(
                "INSERT INTO payroll_pay_concept (id, tenant_id, payroll_employee_id, kind, valid_from, amount, movement_id, created_at, " +
                    "created_by) VALUES (:id, :tenant, :file, 'BONO_EXTRA', :from, :amount, :movement, :now, :user)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("from", validFrom)
            .param("amount", amount)
            .param("movement", movementId)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
    }

    /** UC-PRL-104: the Alta's bonus moved to [validFrom] with [amount] (0 ends it); false when the Alta has none. */
    internal fun updateMovementBonus(
        movementId: UUID,
        amount: Long,
        validFrom: LocalDate,
    ): Boolean =
        jdbc
            .sql(
                "UPDATE payroll_pay_concept SET amount = :amount, valid_from = :from WHERE tenant_id = :tenant AND movement_id = :movement",
            ).param("amount", amount)
            .param("from", validFrom)
            .param("tenant", TenantContext.require())
            .param("movement", movementId)
            .update() == 1

    /** UC-PRL-107: the amount of the Alta [movementId]'s extra bonus, or null when it has none (or it was dropped). */
    internal fun movementBonus(movementId: UUID): Long? =
        jdbc
            .sql("SELECT amount FROM payroll_pay_concept WHERE tenant_id = :tenant AND movement_id = :movement")
            .param("tenant", TenantContext.require())
            .param("movement", movementId)
            .query(Long::class.java)
            .optional()
            .orElse(null)
            ?.takeIf { it > 0 }

    private fun read(id: UUID): PayChangeResponse? =
        jdbc
            .sql("$SELECT WHERE c.tenant_id = :tenant AND c.id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> changeOf(rs) }
            .optional()
            .orElse(null)

    private class Locked(
        val id: UUID,
        val employeeId: UUID,
        val kind: PayChangeKind,
        val amount: Long,
        val principal: Long?,
        val optIn: Boolean?,
        val effectiveFrom: LocalDate,
        val support: String,
        val status: PayChangeStatus,
        val roundId: UUID?,
        val agreement: String?,
        val indicator: String?,
        val previousAmount: Long?,
        val rejectReason: String?,
        val resolvedBy: UUID?,
        val resolvedAt: java.time.Instant?,
        val proposedBy: UUID,
        val revision: Int,
        val version: Long,
    )

    private fun lockChange(id: UUID): Locked? =
        jdbc
            .sql(
                "SELECT id, payroll_employee_id, kind, amount, principal, opt_in, effective_from, support, status, round_id, agreement, " +
                    "indicator, previous_amount, reject_reason, resolved_by, resolved_at, proposed_by, revision, version " +
                    "FROM payroll_pay_change WHERE tenant_id = :tenant AND id = :id FOR UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                Locked(
                    id = rs.getObject("id", UUID::class.java),
                    employeeId = rs.getObject("payroll_employee_id", UUID::class.java),
                    kind = PayChangeKind.valueOf(rs.getString("kind")),
                    amount = rs.getLong("amount"),
                    principal = rs.getLong("principal").takeUnless { rs.wasNull() },
                    optIn = rs.getBoolean("opt_in").takeUnless { rs.wasNull() },
                    effectiveFrom = rs.getObject("effective_from", LocalDate::class.java),
                    support = rs.getString("support"),
                    status = PayChangeStatus.valueOf(rs.getString("status")),
                    roundId = rs.getObject("round_id", UUID::class.java),
                    agreement = rs.getString("agreement"),
                    indicator = rs.getString("indicator"),
                    previousAmount = rs.getLong("previous_amount").takeUnless { rs.wasNull() },
                    rejectReason = rs.getString("reject_reason"),
                    resolvedBy = rs.getObject("resolved_by", UUID::class.java),
                    resolvedAt = rs.getTimestamp("resolved_at")?.toInstant(),
                    proposedBy = rs.getObject("proposed_by", UUID::class.java),
                    revision = rs.getInt("revision"),
                    version = rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    private fun lockFile(id: UUID): FileRow? =
        jdbc
            .sql(
                "SELECT id, employee_code, status, hire_date, frequency, work_centre, activity, productivity_allowed, version " +
                    "FROM payroll_employee " +
                    "WHERE tenant_id = :tenant AND id = :id FOR UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                FileRow(
                    id = rs.getObject("id", UUID::class.java),
                    code = rs.getString("employee_code"),
                    status = rs.getString("status"),
                    hireDate = rs.getObject("hire_date", LocalDate::class.java),
                    frequency = rs.getString("frequency"),
                    workCentre = rs.getString("work_centre"),
                    activity = rs.getString("activity"),
                    productivityAllowed = rs.getBoolean("productivity_allowed"),
                    version = rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    /** The employee's one open change (`BORRADOR`, `PENDIENTE` or `DEVUELTA`, BR-PRL-078), or null. */
    private fun openOf(fileId: UUID): UUID? =
        jdbc
            .sql(
                "SELECT id FROM payroll_pay_change WHERE tenant_id = :tenant AND payroll_employee_id = :file " +
                    "AND status IN ('BORRADOR', 'PENDIENTE', 'DEVUELTA') ORDER BY id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .query(UUID::class.java)
            .optional()
            .orElse(null)

    private fun activeLoanOf(fileId: UUID): Boolean =
        jdbc
            .sql(
                "SELECT EXISTS (SELECT 1 FROM payroll_loan WHERE tenant_id = :tenant AND payroll_employee_id = :file AND status = 'ACTIVO')",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .query(Boolean::class.java)
            .single()

    private fun salaryOn(
        fileId: UUID,
        date: LocalDate,
    ): Long? =
        jdbc
            .sql(
                "SELECT monthly_salary FROM payroll_salary WHERE tenant_id = :tenant AND payroll_employee_id " +
                    "= :file AND valid_from < :date AND kind <> 'CASO' " +
                    "ORDER BY valid_from DESC LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("date", date)
            .query(Long::class.java)
            .optional()
            .orElse(null)

    private fun conceptOn(
        fileId: UUID,
        kind: PayChangeKind,
        date: LocalDate,
    ): Long? =
        jdbc
            .sql(
                "SELECT amount FROM payroll_pay_concept WHERE tenant_id = :tenant AND payroll_employee_id = :file AND kind = :kind " +
                    "AND valid_from < :date ORDER BY valid_from DESC LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("kind", kind.name)
            .param("date", date)
            .query(Long::class.java)
            .optional()
            .orElse(null)

    // ---- the rules of a proposal --------------------------------------------------------------------------------------------

    /** BR-PRL-042: the 1st or the 16th, and not before the hire. */
    private fun checkDay(
        date: LocalDate,
        file: FileRow,
    ) {
        if (date.dayOfMonth != 1 && date.dayOfMonth != SIXTEENTH) throw dateInvalid("NOT_FIRST_OR_SIXTEENTH")
        if (date < file.hireDate) throw dateInvalid("BEFORE_HIRE")
    }

    /**
     * BR-PRL-042: the date asked for when every live run of the file's frequency whose period lies in its month is still `BORRADOR` (or
     * there is none), else the 1st of the first later month for which that holds (A2; provisional).
     */
    private fun resolveDate(
        frequency: String,
        requested: LocalDate,
    ): LocalDate {
        var month = YearMonth.from(requested)
        var moved = false
        repeat(MAX_MONTHS) {
            if (!pastDraft(frequency, month)) return if (moved) month.atDay(1) else requested
            month = month.plusMonths(1)
            moved = true
        }
        return month.atDay(1)
    }

    private fun pastDraft(
        frequency: String,
        month: YearMonth,
    ): Boolean =
        jdbc
            .sql(
                "SELECT EXISTS (SELECT 1 FROM payroll_run r JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                    "WHERE r.tenant_id = :tenant AND r.frequency = :frequency AND r.kind IN ('ORDINARIA', 'ANTICIPO') " +
                    "AND r.status IN ('EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA') AND p.period_month = :month)",
            ).param("tenant", TenantContext.require())
            .param("frequency", frequency)
            .param("month", month.atDay(1))
            .query(Boolean::class.java)
            .single()

    /** The reason a row of the kind already stands on [date] (a salary, or a concept of the kind), null when it does not. */
    private fun takenReason(
        file: FileRow,
        kind: PayChangeKind,
        date: LocalDate,
    ): String? =
        when {
            kind == PayChangeKind.SUELDO -> {
                val first =
                    jdbc
                        .sql(
                            "SELECT min(valid_from) AS first, bool_or(valid_from = :date) AS taken FROM payroll_salary " +
                                "WHERE tenant_id = :tenant AND payroll_employee_id = :file AND kind <> 'CASO'",
                        ).param("tenant", TenantContext.require())
                        .param("file", file.id)
                        .param("date", date)
                        .query { rs, _ -> rs.getObject("first", LocalDate::class.java) to rs.getBoolean("taken") }
                        .single()
                when {
                    first.second || (first.first != null && date == first.first) -> "SALARY_DATE_TAKEN"
                    first.first != null && date < first.first -> "BEFORE_HIRE"
                    else -> null
                }
            }
            kind.isConcept ->
                if (jdbc
                        .sql(
                            "SELECT EXISTS (SELECT 1 FROM payroll_pay_concept WHERE tenant_id = :tenant AND payroll_employee_id = :file " +
                                "AND kind = :kind AND valid_from = :date)",
                        ).param("tenant", TenantContext.require())
                        .param("file", file.id)
                        .param("kind", kind.name)
                        .param("date", date)
                        .query(Boolean::class.java)
                        .single()
                ) {
                    "CONCEPT_DATE_TAKEN"
                } else {
                    null
                }
            else -> null
        }

    /** The amounts of the kind that need a read: the minimum wage, an ended concept's being in force, a loan's instalment and uniqueness. */
    private fun checkAmounts(
        file: FileRow,
        input: PayChangeInput,
        date: LocalDate,
    ) {
        // E10 (RUN-3, BR-PRL-043, BR-PRL-070): a productivity incentive above 0 needs the file's permission (ending one, at 0, never does).
        if (input.kind == PayChangeKind.INCENTIVO_PRODUCTIVIDAD && input.amount > 0 && !file.productivityAllowed) {
            throw ApiException(
                PrlErrorCode.PRL_CONCEPT_NOT_ALLOWED,
                mapOf("concept" to PayrollCalculator.INCENTIVO_PRODUCTIVIDAD, "employees" to listOf(file.code)),
            )
        }
        val errors = mutableListOf<FieldError>()
        when {
            input.kind == PayChangeKind.SUELDO -> checkMinimum(file, date, input.amount)
            input.kind == PayChangeKind.PRESTAMO -> {
                val principal = checkNotNull(input.principal)
                val minimum = (principal + LOAN_MAX_MONTHS - 1) / LOAN_MAX_MONTHS
                val maximum = (principal + LOAN_MIN_MONTHS - 1) / LOAN_MIN_MONTHS
                if (input.amount < minimum || input.amount > maximum) {
                    throw ApiException(PrlErrorCode.PRL_LOAN_INSTALMENT_INVALID, mapOf("minimum" to minimum, "maximum" to maximum))
                }
                if (activeLoanOf(file.id)) errors += FieldError(KIND, FieldErrorCode.NOT_UNIQUE)
            }
            input.kind.isConcept && input.kind != PayChangeKind.COTIZACION_INCENTIVO && input.amount == 0L -> {
                val inForce =
                    jdbc
                        .sql(
                            "SELECT amount FROM payroll_pay_concept WHERE tenant_id = :tenant AND " +
                                "payroll_employee_id = :file AND kind = :kind " +
                                "AND valid_from <= :date ORDER BY valid_from DESC LIMIT 1",
                        ).param("tenant", TenantContext.require())
                        .param("file", file.id)
                        .param("kind", input.kind.name)
                        .param("date", date)
                        .query(Long::class.java)
                        .optional()
                        .orElse(0L)
                if (inForce <= 0L) errors += FieldError(AMOUNT, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1))
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    /** BR-PRL-020, BR-PRL-017, BR-PRL-038: [amount] not below the minimum wage of the file's centre and activity on [date]. */
    private fun checkMinimum(
        file: FileRow,
        date: LocalDate,
        amount: Long,
    ) {
        val key = LegalParameters.minimumWageKey(file.workCentre, file.activity)
        val minimum =
            parameters.find(key, date)
                ?: throw ApiException(PrlErrorCode.PRL_LEGAL_PARAMETER_MISSING, mapOf("key" to key, "date" to date.toString()))
        if (amount < minimum.value) {
            throw ApiException(PrlErrorCode.PRL_SALARY_BELOW_MINIMUM, mapOf("minimum" to minimum.value, "key" to key))
        }
    }

    /** The value in force before [date] that a change of [kind] replaces (the salary or the concept), null for a kind with none. */
    private fun previousOf(
        fileId: UUID,
        kind: PayChangeKind,
        date: LocalDate,
    ): Long? =
        when (kind) {
            PayChangeKind.SUELDO -> salaryOn(fileId, date)
            PayChangeKind.COMISION,
            PayChangeKind.BONO_EXTRA,
            PayChangeKind.INCENTIVO_PRODUCTIVIDAD,
            PayChangeKind.CUOTA_ASOCIACION,
            -> conceptOn(fileId, kind, date)
            PayChangeKind.COTIZACION_INCENTIVO, PayChangeKind.PRESTAMO -> null
        }

    /** UC-PRL-053 E10 (BR-PRL-042): the value the proposer saw is still the one in force before the change's own date. */
    private fun checkUnmoved(change: Locked) {
        if (change.kind == PayChangeKind.COTIZACION_INCENTIVO || change.kind == PayChangeKind.PRESTAMO) return
        if (previousOf(change.employeeId, change.kind, change.effectiveFrom) != change.previousAmount) {
            throw ApiException(PrlErrorCode.PRL_REQUEST_STALE, mapOf("fields" to listOf(AMOUNT)))
        }
    }

    private class ApprovalBody(
        val salary: Long?,
        val note: String?,
    )

    /** The body of an approval: the salary typed back (required for a `SUELDO`, refused for the others) and the optional comment. */
    private fun approvalBody(
        kind: PayChangeKind,
        body: JsonNode?,
    ): ApprovalBody {
        val node = body ?: EMPTY_BODY
        val fields = if (kind == PayChangeKind.SUELDO) JsonBody.of(node, SALARY, NOTE) else JsonBody.of(node, NOTE)
        val salary = if (kind == PayChangeKind.SUELDO) fields.integer(SALARY, 1, MAX_AMOUNT) else null
        val note = fields.string(NOTE, required = false, maxLength = DecisionNotes.MAX, trim = true, singleLine = true)
        fields.validate()
        return ApprovalBody(salary, note)
    }

    // ---- writes of an approval ----------------------------------------------------------------------------------------------

    private fun insertSalary(
        fileId: UUID,
        validFrom: LocalDate,
        amount: Long,
        reason: String,
        session: CurrentSession,
        now: java.time.OffsetDateTime,
    ) {
        jdbc
            .sql(
                "INSERT INTO payroll_salary (id, tenant_id, payroll_employee_id, valid_from, monthly_salary, kind, reason, created_at, " +
                    "created_by) VALUES (:id, :tenant, :file, :from, :amount, 'CAMBIO', :reason, :now, :user)",
            ).param("id", UuidV7.generate(clock.instant()))
            .param("tenant", TenantContext.require())
            .param("file", fileId)
            .param("from", validFrom)
            .param("amount", amount)
            .param("reason", reason)
            .param("now", now)
            .param("user", session.userId)
            .update()
    }

    /** The salary is part of what a reader of the file saw: the file goes one version up. */
    private fun bumpFile(
        file: FileRow,
        session: CurrentSession,
        now: java.time.OffsetDateTime,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_employee SET updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", file.id)
                .param("version", file.version)
                .update()
        check(updated == 1) { "the file was locked, so the conditional update must find it" }
    }

    private fun insertConcept(
        change: Locked,
        validFrom: LocalDate,
        session: CurrentSession,
        now: java.time.OffsetDateTime,
    ) {
        jdbc
            .sql(
                "INSERT INTO payroll_pay_concept (id, tenant_id, payroll_employee_id, kind, valid_from, amount, opt_in, change_id, " +
                    "created_at, created_by) VALUES (:id, :tenant, :file, :kind, :from, :amount, :optIn, :change, :now, :user)",
            ).param("id", UuidV7.generate(clock.instant()))
            .param("tenant", TenantContext.require())
            .param("file", change.employeeId)
            .param("kind", change.kind.name)
            .param("from", validFrom)
            .param("amount", change.amount)
            .param("optIn", change.optIn)
            .param("change", change.id)
            .param("now", now)
            .param("user", session.userId)
            .update()
    }

    private fun insertLoan(
        change: Locked,
        session: CurrentSession,
        now: java.time.OffsetDateTime,
    ) {
        val principal = checkNotNull(change.principal)
        jdbc
            .sql(
                "INSERT INTO payroll_loan (id, tenant_id, payroll_employee_id, principal, instalment, balance, authorisation, change_id, " +
                    "status, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :file, :principal, :instalment, " +
                    ":principal, :authorisation, :change, 'ACTIVO', :now, :user, :now, :user)",
            ).param("id", UuidV7.generate(clock.instant()))
            .param("tenant", TenantContext.require())
            .param("file", change.employeeId)
            .param("principal", principal)
            .param("instalment", change.amount)
            .param("authorisation", change.support)
            .param("change", change.id)
            .param("now", now)
            .param("user", session.userId)
            .update()
    }

    // ---- shared -------------------------------------------------------------------------------------------------------------

    private fun versionCheck(
        change: Locked,
        expected: Long,
    ) {
        if (change.version != expected) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to change.version))
    }

    private fun changeOf(rs: java.sql.ResultSet): PayChangeResponse {
        val fileId = rs.getObject("payroll_employee_id", UUID::class.java)
        return PayChangeResponse(
            id = rs.getObject("id", UUID::class.java),
            employeeId = fileId,
            employee = FileRef(fileId, rs.getString("employee_code")),
            kind = PayChangeKind.valueOf(rs.getString("kind")),
            amount = rs.getLong("amount"),
            principal = rs.getLong("principal").takeUnless { rs.wasNull() },
            optIn = rs.getBoolean("opt_in").takeUnless { rs.wasNull() },
            effectiveFrom = rs.getObject("effective_from", LocalDate::class.java),
            support = rs.getString("support"),
            agreement = rs.getString("agreement"),
            indicator = rs.getString("indicator"),
            status = PayChangeStatus.valueOf(rs.getString("status")),
            roundId = rs.getObject("round_id", UUID::class.java),
            proposedBy = rs.getObject("proposed_by", UUID::class.java),
            proposedAt = rs.instant("created_at"),
            resolvedBy = rs.getObject("resolved_by", UUID::class.java),
            resolvedAt = rs.getTimestamp("resolved_at")?.toInstant(),
            rejectReason = rs.getString("reject_reason"),
            previousAmount = rs.getLong("previous_amount").takeUnless { rs.wasNull() },
            revision = rs.getInt("revision"),
            decisionNote = rs.getString("decision_note"),
            version = rs.getLong("version"),
        )
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun statusInvalid(status: PayChangeStatus) =
        ApiException(PrlErrorCode.PRL_CHANGE_STATUS_INVALID, mapOf("status" to status.name))

    private fun dateInvalid(reason: String) = ApiException(PrlErrorCode.PRL_CHANGE_DATE_INVALID, mapOf("reason" to reason))

    private fun notUnique(field: String) =
        ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field, FieldErrorCode.NOT_UNIQUE)))

    /** The filters of UC-PRL-052, already checked. */
    internal class PayChangeFilter(
        val statuses: List<String>,
        val kinds: List<String>,
        val employeeId: UUID?,
        val from: LocalDate?,
        val to: LocalDate?,
    )

    companion object {
        const val ENTITY = "payroll_pay_change"
        private const val KIND = "kind"
        private const val AMOUNT = "amount"
        private const val SALARY = "salary"
        private const val NOTE = "note"
        private const val DRAFT = "draft"
        private const val SIXTEENTH = 16
        private const val MAX_MONTHS = 24
        private const val MAX_AMOUNT = 100_000_000L
        private const val LOAN_MAX_MONTHS = 24L
        private const val LOAN_MIN_MONTHS = 5L
        private val EMPTY_BODY: JsonNode =
            tools.jackson.databind.node.JsonNodeFactory.instance
                .objectNode()

        /** What UC-PRL-052 shows of a change, with the value each replaces (the row in force before the date; null when there is none). */
        const val SELECT =
            "SELECT c.id, c.payroll_employee_id, f.employee_code, c.kind, c.amount, c.principal, c.opt_in, c.effective_from, c.support, " +
                "c.agreement, c.indicator, c.status, c.round_id, c.proposed_by, c.created_at, c.resolved_by, c.resolved_at, " +
                "c.reject_reason, c.revision, c.decision_note, c.version, " +
                "CASE WHEN c.kind = 'SUELDO' THEN (SELECT s.monthly_salary FROM payroll_salary s WHERE s.tenant_id = c.tenant_id " +
                "AND s.payroll_employee_id = c.payroll_employee_id AND s.kind <> 'CASO' AND s.valid_from < c.effective_from ORDER " +
                "BY s.valid_from DESC LIMIT 1) " +
                "WHEN c.kind IN ('COMISION', 'BONO_EXTRA', 'INCENTIVO_PRODUCTIVIDAD', 'CUOTA_ASOCIACION') THEN " +
                "(SELECT k.amount FROM payroll_pay_concept k WHERE k.tenant_id = c.tenant_id AND " +
                "k.payroll_employee_id = c.payroll_employee_id " +
                "AND k.kind = c.kind AND k.valid_from < c.effective_from ORDER BY k.valid_from DESC LIMIT 1) END AS previous_amount " +
                "FROM payroll_pay_change c JOIN payroll_employee f ON f.tenant_id = c.tenant_id AND f.id = c.payroll_employee_id"
    }
}
