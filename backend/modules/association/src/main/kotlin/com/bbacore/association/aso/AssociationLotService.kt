package com.bbacore.association.aso

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.RoundRole
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.segregationOfDuties
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.kernel.UuidV7
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.files.FileStorage
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.tenant.TenantTransaction
import com.bbacore.platform.api.xlsx.XlsxWriter
import org.slf4j.LoggerFactory
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.nio.file.Files
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/** The filters of UC-ASO-062, read and checked by the controller. */
internal class LotFilter(
    val month: String?,
    val statuses: List<String>,
)

/**
 * UC-ASO-060 (the preview), UC-ASO-061 (the issue), UC-ASO-062 (the list), UC-ASO-063 (the file's link), UC-ASO-064 (the sending),
 * UC-ASO-067, 068 and 076 (the cancellation), UC-ASO-075 (a lot) (BR-ASO-024, BR-ASO-027, BR-ASO-028). A lot is a month's
 * request to HR for the instalments due, frozen at its issue; it moves nothing in any loan until its return is applied.
 *
 * Lock order (`V20261219061000__aso_collections`; `backend/MODULE_API.md`): the issue holds the loans of the preview `FOR SHARE` in id
 * order, then the company's advisory lock `association.loan:<tenant>` (the `RH-` number), then inserts the lot; every other move
 * takes the lot `FOR NO KEY UPDATE`, then the engine's round and step, then the lot's conditional update; the apply (UC-ASO-066) is
 * `AssociationLotApplyService`'s, which takes the lot, then the loans in id order.
 */
@Service
internal class AssociationLotService(
    private val jdbc: JdbcClient,
    private val gate: AssociationGate,
    private val journal: AssociationJournal,
    private val store: AssociationLotStore,
    private val numbers: LoanNumbers,
    private val approvals: Approvals,
    private val files: FileStorage,
    private val tenants: TenantTransaction,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(AssociationLotService::class.java)

    // ---- UC-ASO-060 --------------------------------------------------------------------------------------------------------

    /** The month's lot as it would be frozen now: nothing is written and nothing is locked. */
    @Transactional(readOnly = true)
    fun preview(month: String): AssociationLotPreviewResponse {
        gate.require()
        return compute(month)
    }

    private class Candidate(
        val id: UUID,
        val number: String,
        val version: Long,
        val product: String,
        val balance: Long,
        val arrears: Long,
        val memberCode: String,
        val memberName: String,
        val memberActive: Boolean,
        val dueOn: LocalDate,
        val instalment: Int,
        val interest: Long,
        val planned: Long,
        val exceptionId: UUID?,
        val exceptionAmount: Long?,
    )

    private fun compute(month: String): AssociationLotPreviewResponse {
        val tenant = TenantContext.require()
        val candidates =
            jdbc
                .sql(
                    "SELECT l.id, l.loan_number, l.version, l.product, l.balance, l.arrears, l.instalments_taken + 1 AS instalment, " +
                        "m.employer_code, m.name AS member_name, (m.status = 'ACTIVO') AS active, m.affiliated_on, " +
                        "p.due, p.int_amt, p.pay_amt, x.id AS exception_id, x.amount AS exception_amount " +
                        "FROM association_loan l JOIN association_member m ON m.tenant_id = l.tenant_id AND m.id = l.member_id " +
                        "CROSS JOIN LATERAL association_plan_row(l.tenant_id, l.id, l.instalments_taken + 1) p " +
                        "LEFT JOIN association_instalment_exception x ON x.tenant_id = l.tenant_id AND x.loan_id = l.id " +
                        "AND x.instalment = l.instalments_taken + 1 AND x.status = 'AUTORIZADA' " +
                        "WHERE l.tenant_id = :tenant AND l.status = 'VIGENTE' ORDER BY m.name, l.loan_number, l.id",
                ).param("tenant", tenant)
                .query { rs, _ ->
                    val due = rs.getObject("due", LocalDate::class.java)
                    val affiliated = rs.getObject("affiliated_on", LocalDate::class.java)
                    Candidate(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("loan_number"),
                        rs.getLong("version"),
                        rs.getString("product"),
                        rs.getLong("balance"),
                        rs.getLong("arrears"),
                        rs.getString("employer_code"),
                        rs.getString("member_name"),
                        rs.getBoolean("active") && affiliated != null && !affiliated.isAfter(due),
                        due,
                        rs.getInt("instalment"),
                        rs.getLong("int_amt"),
                        rs.getLong("pay_amt"),
                        rs.getObject("exception_id", UUID::class.java),
                        rs.getObject("exception_amount", java.lang.Long::class.java)?.toLong(),
                    )
                }.list()
        val held = heldLoans()
        val rows = mutableListOf<AssociationLotRowResponse>()
        val skipped = mutableListOf<AssociationLotSkippedResponse>()
        for (c in candidates) {
            val dueMonth = c.dueOn.toString().take(MONTH_LENGTH)
            val reason =
                when {
                    c.id in held && dueMonth <= month -> "IN_OPEN_LOT"
                    dueMonth < month -> "EARLIER_MONTH"
                    dueMonth > month -> null
                    !c.memberActive -> "MEMBER_NOT_ACTIVE"
                    else -> ""
                } ?: continue
            if (reason.isNotEmpty()) {
                skipped += AssociationLotSkippedResponse(c.id, c.number, c.memberName, reason, c.dueOn)
                continue
            }
            val expected = c.exceptionAmount ?: c.planned
            rows +=
                AssociationLotRowResponse(
                    c.id,
                    c.number,
                    c.version,
                    c.memberCode,
                    c.memberName,
                    c.product,
                    c.instalment,
                    c.dueOn,
                    c.planned,
                    expected,
                    c.exceptionId,
                    c.balance,
                    c.interest,
                    c.arrears,
                    listOfNotNull("ARREARS".takeIf { c.arrears > 0 }, "EXCEPTION_AUTHORISED".takeIf { c.exceptionId != null }),
                )
        }
        val open =
            jdbc
                .sql(
                    "SELECT id, number, status FROM association_lot WHERE tenant_id = :tenant AND month = :month " +
                        "AND status IN ('EMITIDO', 'ENVIADO') ORDER BY number, id LIMIT 1",
                ).param("tenant", tenant)
                .param("month", month)
                .query {
                    rs,
                    _,
                    ->
                    AssociationLotOpenResponse(rs.getObject("id", UUID::class.java), rs.getString("number"), rs.getString("status"))
                }.optional()
                .orElse(null)
        val pending = pendingExceptions(month)
        return AssociationLotPreviewResponse(
            month,
            rows,
            skipped,
            pending,
            open,
            rows.size,
            rows.sumOf { it.expected },
            canIssue = open == null && pending.isEmpty() && rows.isNotEmpty(),
        )
    }

    /** The loans of every open lot (EMITIDO, ENVIADO), by the lots' frozen rows. */
    private fun heldLoans(): Set<UUID> =
        jdbc
            .sql(
                "SELECT DISTINCT (e ->> 'loanId')::uuid FROM association_lot l, jsonb_array_elements(l.rows) e " +
                    "WHERE l.tenant_id = :tenant AND l.status IN ('EMITIDO', 'ENVIADO')",
            ).param("tenant", TenantContext.require())
            .query(UUID::class.java)
            .set()
            .filterNotNull()
            .toSet()

    private fun pendingExceptions(month: String): List<AssociationLotPendingExceptionResponse> =
        jdbc
            .sql(
                "SELECT x.id, x.number, x.loan_id, l.loan_number, x.amount FROM association_instalment_exception x " +
                    "JOIN association_loan l ON l.tenant_id = x.tenant_id AND l.id = x.loan_id WHERE x.tenant_id = :tenant " +
                    "AND x.status = 'PENDIENTE' AND to_char(x.due_on, 'YYYY-MM') = :month ORDER BY x.number, x.id",
            ).param("tenant", TenantContext.require())
            .param("month", month)
            .query { rs, _ ->
                AssociationLotPendingExceptionResponse(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    rs.getObject("loan_id", UUID::class.java),
                    rs.getString("loan_number"),
                    rs.getLong("amount"),
                )
            }.list()

    // ---- UC-ASO-061 --------------------------------------------------------------------------------------------------------

    /** What the first step settled: the rows to freeze, their month's number and the file's bytes. */
    private class Prepared(
        val id: UUID,
        val number: String,
        val rows: List<AssociationLotRowResponse>,
    )

    /**
     * Issues the month's lot, in three steps and never one transaction, because the XLSX is stored by `FileStorage.put`, which refuses to
     * run inside one (ADR-0019, amendment 3): the idempotency's transaction is suspended around the whole of it (`NOT_SUPPORTED`).
     * 1. A short transaction: the checks and the rows as the preview shows them now, and the number.
     * 2. No transaction: the XLSX is built and stored (committed at once); a failure after it releases the file.
     * 3. A short transaction: the loans `FOR SHARE` in id order, the company's advisory lock, the checks again, the rows compared with
     *    step 1's, the insert (the database's guard takes its own look) and the audit.
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun issue(
        request: AssociationLotIssueRequest,
        session: CurrentSession,
    ): AssociationLotResponse {
        val tenant = TenantContext.require()
        val prepared = tenants.execute(tenant) { prepare(request, session) }
        val temporary = Files.createTempFile("lote-", ".xlsx")
        var fileId: UUID? = null
        try {
            Files.write(temporary, AsoLotSheet.build(prepared.number, request.month, prepared.rows.sumOf { it.expected }, prepared.rows))
            val file = files.put(tenant, FILE_PURPOSE, prepared.id, session.userId, FILE_PART, XlsxWriter.MEDIA_TYPE, temporary)
            fileId = file.id
            return tenants.execute(tenant) { insert(request, prepared, file.id, session) }
        } catch (failure: Exception) {
            fileId?.let { release(tenant, it) }
            throw failure
        } finally {
            Files.deleteIfExists(temporary)
        }
    }

    private fun prepare(
        request: AssociationLotIssueRequest,
        session: CurrentSession,
    ): Prepared {
        gate.require()
        val number = numbers.peekLot(request.month)
        return Prepared(UuidV7.generate(clock.instant()), number, checked(request))
    }

    /** E4, E5, E6 of UC-ASO-061 against the month as it is now: the rows the lot would freeze. */
    private fun checked(request: AssociationLotIssueRequest): List<AssociationLotRowResponse> {
        val preview = compute(request.month)
        preview.openLot?.let {
            throw ApiException(AsoErrorCode.ASO_LOT_OPEN_FOR_MONTH, mapOf("lotId" to it.id, "number" to it.number, "status" to it.status))
        }
        if (preview.pendingExceptions.isNotEmpty()) {
            throw ApiException(
                AsoErrorCode.ASO_LOT_PENDING_EXCEPTIONS,
                mapOf(
                    "count" to preview.pendingExceptions.size,
                    "exceptionIds" to preview.pendingExceptions.take(MAX_PARAM_IDS).map { it.id },
                ),
            )
        }
        val sent = request.loans.associateBy { it.loanId }
        val now = preview.rows.associateBy { it.loanId }
        val changed =
            (sent.keys + now.keys)
                .filter { id ->
                    val a = sent[id]
                    val b = now[id]
                    a == null || b == null || a.version != b.loanVersion || a.instalment != b.instalment || a.expected != b.expected
                }.sorted()
        if (changed.isNotEmpty()) {
            throw ApiException(
                AsoErrorCode.ASO_LOT_LOANS_CHANGED,
                mapOf("count" to changed.size, "loanIds" to changed.take(MAX_PARAM_IDS)),
            )
        }
        return preview.rows
    }

    private fun insert(
        request: AssociationLotIssueRequest,
        prepared: Prepared,
        fileId: UUID,
        session: CurrentSession,
    ): AssociationLotResponse {
        gate.require()
        val tenant = TenantContext.require()
        // The loans of the preview in id order FOR SHARE, then the company's advisory lock (the number), then the checks again.
        jdbc
            .sql("SELECT id FROM association_loan WHERE tenant_id = :tenant AND id IN (:ids) ORDER BY id FOR SHARE")
            .param("tenant", tenant)
            .param("ids", prepared.rows.map { it.loanId }.sorted())
            .query(UUID::class.java)
            .list()
        val number = numbers.nextLot(request.month)
        val rows = checked(request)
        if (number != prepared.number || rows != prepared.rows) {
            // Another change came between the steps: the XLSX no longer says what the lot would freeze. Nothing is written.
            throw ApiException(AsoErrorCode.ASO_LOT_LOANS_CHANGED, mapOf("count" to 0, "loanIds" to emptyList<UUID>()))
        }
        val total = rows.sumOf { it.expected }
        try {
            jdbc
                .sql(
                    "INSERT INTO association_lot (id, tenant_id, number, month, status, rows, row_count, expected_total, file_id, " +
                        "created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, :month, 'EMITIDO', " +
                        "CAST(:rows AS jsonb), :count, :total, :file, :at, :by, :at, :by)",
                ).param("id", prepared.id)
                .param("tenant", tenant)
                .param("number", number)
                .param("month", request.month)
                .param("rows", Json.write(rows.map { frozen(it) }))
                .param("count", rows.size)
                .param("total", total)
                .param("file", fileId)
                .param("at", clock.instant().toSqlTimestamp())
                .param("by", session.userId)
                .update()
        } catch (duplicate: DuplicateKeyException) {
            // The unique index on the month's open lot is the wall behind the check above (a concurrent issue).
            throw ApiException(AsoErrorCode.ASO_LOT_OPEN_FOR_MONTH, mapOf("number" to number))
        }
        journal.record(
            session.userId,
            "association_lot.issue",
            SUBJECT,
            prepared.id,
            mapOf("number" to number, "month" to request.month, "rows" to rows.size, "total" to total),
        )
        return store.response(prepared.id)
    }

    private fun release(
        tenant: UUID,
        fileId: UUID,
    ) {
        try {
            tenants.execute(tenant) { files.release(listOf(fileId)) }
        } catch (failure: Exception) {
            log.warn("A lot's file was not released: {}", failure.javaClass.simpleName)
        }
    }

    private fun frozen(row: AssociationLotRowResponse): Map<String, Any?> =
        linkedMapOf(
            "loanId" to row.loanId.toString(),
            "loanNumber" to row.loanNumber,
            "memberCode" to row.memberCode,
            "memberName" to row.memberName,
            "product" to row.product,
            "instalment" to row.instalment,
            "dueOn" to row.dueOn,
            "planned" to row.planned,
            "expected" to row.expected,
            "exceptionId" to row.exceptionId?.toString(),
            "opening" to row.opening,
            "interest" to row.interest,
            "loanVersion" to row.loanVersion,
            "arrears" to row.arrears,
            "warnings" to row.warnings,
        )

    // ---- UC-ASO-062, 075, 063 ----------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: LotFilter,
    ): AssociationLotListResponse {
        gate.require()
        val conditions = mutableListOf("l.tenant_id = :tenant")
        val params = mutableMapOf<String, Any>("tenant" to TenantContext.require())
        filter.month?.let {
            conditions += "l.month = :month"
            params["month"] = it
        }
        if (filter.statuses.isNotEmpty()) {
            conditions += filter.statuses.indices.joinToString(", ", "l.status IN (", ")") { ":status$it" }
            filter.statuses.forEachIndexed { index, value -> params["status$index"] = value }
        }
        val where = conditions.joinToString(" AND ")
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "month" -> "l.month"
                        "number" -> "l.number"
                        "status" -> "l.status"
                        "rowCount" -> "l.row_count"
                        "expectedTotal" -> "l.expected_total"
                        "createdAt" -> "l.created_at"
                        else -> error("not a sortable field: ${key.field}")
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", l.id"
        val ids =
            jdbc
                .sql("SELECT l.id FROM association_lot l WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query(UUID::class.java)
                .list()
                .filterNotNull()
        val total =
            jdbc
                .sql("SELECT count(*) FROM association_lot l WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val items = ids.take(request.size).map { store.summary(store.require(it)) }
        return AssociationLotListResponse(items, PageInfo(size = request.size, hasNext = ids.size > request.size, total = total))
    }

    @Transactional(readOnly = true)
    fun get(id: UUID): AssociationLotResponse {
        gate.require()
        store.require(id)
        return store.response(id)
    }

    /** UC-ASO-063: a fresh link to the lot's own XLSX, any status. */
    @Transactional(readOnly = true)
    fun file(id: UUID): AssociationLotFileResponse {
        gate.require()
        val lot = store.require(id)
        val link =
            files.downloadLinks(listOf(lot.fileId))[lot.fileId]
                ?: throw ApiException(GenericErrorCode.SERVICE_UNAVAILABLE, headers = mapOf("Retry-After" to "5"))
        return AssociationLotFileResponse(link.url, link.expiresAt, lot.number + ".xlsx")
    }

    // ---- UC-ASO-064 --------------------------------------------------------------------------------------------------------

    @Transactional
    fun send(
        id: UUID,
        expectedVersion: Long,
        reference: String,
        session: CurrentSession,
    ): AssociationLotResponse {
        gate.require()
        val lot = store.require(id, lock = true)
        checkVersion(lot, expectedVersion)
        if (lot.status != "EMITIDO" || lot.cancelPending) {
            throw statusInvalid(lot, "SEND", if (lot.cancelPending && lot.status == "EMITIDO") CANCEL_PENDING else null)
        }
        val at = clock.instant().toSqlTimestamp()
        move(
            "UPDATE association_lot SET status = 'ENVIADO', sent_reference = :reference, sent_by = :by, sent_at = :at, " +
                "updated_at = :at, updated_by = :by, version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version " +
                "AND status = 'EMITIDO'",
            lot,
            session,
            at,
        ) { it.param("reference", reference) }
        journal.record(
            session.userId,
            "association_lot.send",
            SUBJECT,
            id,
            mapOf("number" to lot.number, "month" to lot.month, "reference" to reference),
        )
        return store.response(id)
    }

    // ---- UC-ASO-067, 068, 076 ----------------------------------------------------------------------------------------------

    /** A cancellation is requested: a round of the lot's own, the lot's status unchanged. */
    @Transactional
    fun requestCancel(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): AssociationLotResponse {
        gate.require()
        val lot = store.require(id, lock = true)
        checkVersion(lot, expectedVersion)
        if (lot.status !in OPEN || lot.cancelPending) {
            throw statusInvalid(lot, "CANCEL_REQUEST", if (lot.cancelPending) CANCEL_PENDING else null)
        }
        val round = approvals.submit(Subject(SubjectType.ASOC_LOT_CANCEL, id), session.userId)
        val at = clock.instant().toSqlTimestamp()
        move(
            "UPDATE association_lot SET cancel_round_id = :round, cancel_reason = :reason, cancel_requested_by = :by, " +
                "cancel_requested_at = :at, updated_at = :at, updated_by = :by, version = version + 1 WHERE tenant_id = :tenant " +
                "AND id = :id AND version = :version AND status IN ('EMITIDO', 'ENVIADO') AND cancel_round_id IS NULL",
            lot,
            session,
            at,
        ) {
            it.param("round", round.id).param("reason", reason)
        }
        journal.record(
            session.userId,
            "association_lot.cancel_request",
            SUBJECT,
            id,
            mapOf("number" to lot.number, "status" to lot.status),
            flag = true,
            severity = AuditSeverity.WARNING,
        )
        return store.response(id)
    }

    /** A cancellation is approved by another person than the requester: the lot is `ANULADO`, its month and loans free. */
    @Transactional
    fun approveCancel(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): AssociationLotResponse {
        gate.require()
        val lot = store.require(id, lock = true)
        checkVersion(lot, expectedVersion)
        val roundId = decidable(lot, StepKind.APPROVE, session)
        approvals.approve(roundId, session.userId)
        val at = clock.instant().toSqlTimestamp()
        move(
            "UPDATE association_lot SET status = 'ANULADO', cancelled_by = :by, cancelled_at = :at, updated_at = :at, updated_by = :by, " +
                "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND " +
                "version = :version AND status IN ('EMITIDO', 'ENVIADO') " +
                "AND cancel_round_id IS NOT NULL",
            lot,
            session,
            at,
        ) { it }
        journal.record(
            session.userId,
            "association_lot.cancel_approve",
            SUBJECT,
            id,
            mapOf("number" to lot.number, "status" to lot.status, "requestedBy" to lot.cancelRequestedBy),
            flag = true,
            severity = AuditSeverity.WARNING,
        )
        return store.response(id)
    }

    /** A cancellation is rejected by another person than the requester: the lot is as it was, the request's columns cleared. */
    @Transactional
    fun rejectCancel(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): AssociationLotResponse {
        gate.require()
        val lot = store.require(id, lock = true)
        checkVersion(lot, expectedVersion)
        val roundId = decidable(lot, StepKind.REJECT, session)
        approvals.reject(roundId, session.userId, reason)
        val at = clock.instant().toSqlTimestamp()
        move(
            "UPDATE association_lot SET cancel_round_id = NULL, cancel_reason = NULL, cancel_requested_by = NULL, " +
                "cancel_requested_at = NULL, updated_at = :at, updated_by = :by, version = version + 1 WHERE tenant_id = :tenant " +
                "AND id = :id AND version = :version AND status IN ('EMITIDO', 'ENVIADO') AND cancel_round_id IS NOT NULL",
            lot,
            session,
            at,
        ) { it }
        journal.record(
            session.userId,
            "association_lot.cancel_reject",
            SUBJECT,
            id,
            mapOf("number" to lot.number, "status" to lot.status, "requestedBy" to lot.cancelRequestedBy),
            flag = true,
            severity = AuditSeverity.WARNING,
        )
        return store.response(id)
    }

    /**
     * UC-ASO-068 E4, E5 and UC-ASO-076 E4, E5: a request waits, and the person is not its requester (BR-ASO-027, BR-APR-002, BR-APR-007).
     * The engine bars the round's submitter too, and the lot's guard and `association_lot_cancel_author_ck` again; this is the service's own.
     */
    private fun decidable(
        lot: LotRecord,
        step: StepKind,
        session: CurrentSession,
    ): UUID {
        if (lot.status !in OPEN || !lot.cancelPending) throw statusInvalid(lot, "CANCEL_DECIDE", "NO_REQUEST")
        if (lot.cancelRequestedBy == session.userId) throw segregationOfDuties(step, RoundRole.SUBMITTER)
        return checkNotNull(lot.cancelRoundId)
    }

    // ---- shared ------------------------------------------------------------------------------------------------------------

    private fun move(
        sql: String,
        lot: LotRecord,
        session: CurrentSession,
        at: java.time.OffsetDateTime,
        extra: (
            org.springframework.jdbc.core.simple.JdbcClient.StatementSpec,
        ) -> org.springframework.jdbc.core.simple.JdbcClient.StatementSpec,
    ) {
        val statement =
            jdbc
                .sql(sql)
                .param("by", session.userId)
                .param("at", at)
                .param("tenant", TenantContext.require())
                .param("id", lot.id)
                .param("version", lot.version)
        val updated = extra(statement).update()
        check(updated == 1) { "the lot was locked, so the conditional update must find it" }
    }

    private fun checkVersion(
        lot: LotRecord,
        expected: Long,
    ) {
        if (lot.version != expected) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to lot.version))
    }

    private fun statusInvalid(
        lot: LotRecord,
        action: String,
        reason: String?,
    ): ApiException =
        ApiException(
            AsoErrorCode.ASO_LOT_STATUS_INVALID,
            // A lot with a request waiting says so, whatever the action (UC-ASO-067-03).
            listOfNotNull(
                "status" to lot.status,
                "action" to action,
                (reason ?: CANCEL_PENDING.takeIf { lot.cancelPending })?.let { "reason" to it },
            ).toMap(),
        )

    private companion object {
        const val SUBJECT = "ASSOCIATION_LOT"
        const val CANCEL_PENDING = "CANCEL_PENDING"
        const val MONTH_LENGTH = 7
        const val MAX_PARAM_IDS = 20
    }
}

/** The lot's file: the server-built XLSX owned by the lot (UC-ASO-061). */
internal const val FILE_PURPOSE = "association-lot-file"
internal const val FILE_PART = "lote"
