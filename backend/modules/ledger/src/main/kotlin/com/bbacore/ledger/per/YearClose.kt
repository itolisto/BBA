package com.bbacore.ledger.per

import com.bbacore.approval.api.ApprovalPlan
import com.bbacore.approval.api.ApprovalPlans
import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.PlanStep
import com.bbacore.approval.api.PlanStepKind
import com.bbacore.approval.api.PlanTier
import com.bbacore.approval.api.SegregationBar
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.CheckSeverity
import com.bbacore.ledger.api.CloseCheck
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PeriodCloseChecks
import com.bbacore.ledger.api.PeriodRef
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** One part of a posted closing: an entry `CI` of at most 500 lines (BR-JRN-020). */
internal data class YearClosePartView(
    val id: UUID,
    val partNo: Int,
    val entryId: UUID,
    val entryNumber: String,
    val lineCount: Int,
)

/** A year's closing as UC-PER-010..012, UC-JRN-005..007 answer it. */
internal data class YearCloseResponse(
    val id: UUID,
    val fiscalYear: Int,
    @field:Schema(allowableValues = ["PENDIENTE", "RECHAZADO", "CONTABILIZADO", "ANULADO"])
    val status: String,
    val requestedBy: UUID,
    val requestedAt: Instant,
    val decidedBy: UUID?,
    val decidedAt: Instant?,
    val rejectReason: String?,
    val voidReason: String?,
    val voidedBy: UUID?,
    val voidedAt: Instant?,
    @field:Schema(description = "The SHA-256 of the preview's lines at the request, checked again at the approval")
    val fingerprint: String,
    @field:Schema(description = "The entries of a posted or voided closing, by part")
    val parts: List<YearClosePartView>,
    val version: Long,
)

/** One result account's balance for the year in one combination of dimensions, with the closing line that takes it to zero. */
internal data class YearClosePreviewLine(
    val accountId: UUID,
    val accountCode: String,
    val accountName: String,
    val branchId: UUID?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    @field:Schema(description = "The year's debits less credits of the combination, never zero")
    val balance: Long,
    val closingDebit: Long,
    val closingCredit: Long,
)

/** The closing a request would make now (UC-JRN-005). */
internal data class YearClosePreview(
    val year: Int,
    @field:Schema(description = "The first lines in account order, at most 500; `lineCount` is the whole")
    val lines: List<YearClosePreviewLine>,
    val lineCount: Int,
    @field:Schema(description = "Credit less debit of the year's result accounts: the amount that reaches the year result account")
    val net: Long,
    @field:Schema(description = "The entries it would post, at most 499 result lines each")
    val parts: Int,
    val fingerprint: String,
    @field:Schema(description = "The account the role YEAR_RESULT names; null when it names none (a request is then refused)")
    val resultAccountId: UUID?,
)

/** UC-JRN-005's answer: a year's closings and, when none is pending or posted, the preview of a new one. */
internal data class YearCloseListResponse(
    val year: Int,
    val items: List<YearCloseResponse>,
    val preview: YearClosePreview?,
)

/**
 * UC-JRN-005..007 and UC-PER-010..012, UC-JRN-006 (BR-JRN-020, BR-JRN-021, BR-JRN-022, BR-PER-012, BR-PER-013; slice 22). A fiscal year's
 * closing entry is requested by one holder of `year_close.post`, approved or rejected by another through a one-step `YEAR_CLOSE` round
 * (the engine bars the requester, BR-APR-002), and voided by a third (BR-APR-007 widened). The approval posts the entries `CI` dated
 * 31 December, which take each result account's balance for the year, by dimension, to zero, and the net to the role `YEAR_RESULT`'s
 * account.
 *
 * Lock order of the approval: the closing `FOR NO KEY UPDATE`, the year's periods `FOR NO KEY UPDATE` in month order (a posting holds
 * its period shared, so none lands between the check and the post), the blocking close checks of December with `lock`, the round, the
 * preview again and its fingerprint, the role's account, then each part's number, entry and row.
 */
@Service
internal class YearCloseService(
    private val jdbc: JdbcClient,
    private val approvals: Approvals,
    private val postings: Postings,
    private val accounts: SystemAccounts,
    private val checks: PeriodChecks,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** UC-JRN-005. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun list(
        year: Int,
        session: CurrentSession,
    ): YearCloseListResponse {
        val items = closesOf(year)
        val live = items.any { it.status == PENDIENTE || it.status == CONTABILIZADO }
        // The preview is the year's result by account: only for a reader of the reports (report.read is reporting's code).
        val preview = if (live || REPORT_READ !in session.permissions) null else previewOf(year)
        return YearCloseListResponse(year, items, preview)
    }

    /** UC-JRN-007. */
    @Transactional(readOnly = true)
    fun get(id: UUID): YearCloseResponse = find(id)

    /** UC-PER-010: the closing of [year], PENDIENTE, with its round open and the fingerprint of what it would post. */
    @Transactional
    fun request(
        year: Int,
        session: CurrentSession,
    ): YearCloseResponse {
        val today = BusinessDate.today(clock)
        if (today.isBefore(LocalDate.of(year, 12, 31))) throw ApiException(PerErrorCode.PER_YEAR_NOT_ENDED, mapOf("year" to year)) // E2
        val december = decemberShared(year)
        if (december == null) throw ApiException(PerErrorCode.PER_YEAR_CLOSE_NOTHING, mapOf("year" to year))
        if (december.status == PeriodService.CLOSED) throw ApiException(PerErrorCode.PER_DECEMBER_CLOSED, mapOf("year" to year)) // E4
        if (december.status != PeriodService.OPEN) throw ApiException(PerErrorCode.PER_YEAR_CLOSE_NOTHING, mapOf("year" to year))
        liveOf(year)?.let {
            throw ApiException(PerErrorCode.PER_YEAR_CLOSE_EXISTS, mapOf("closeId" to it.first, "status" to it.second)) // E3
        }
        refuseFailingChecks(december, lock = false)
        val preview = preview(year)
        if (preview.rows.isEmpty()) throw ApiException(PerErrorCode.PER_YEAR_CLOSE_NOTHING, mapOf("year" to year)) // E5
        resultAccount() // E6
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val round = approvals.submit(Subject(SubjectType.YEAR_CLOSE, id), session.userId)
        try {
            jdbc
                .sql(
                    "INSERT INTO year_close (id, tenant_id, fiscal_year, requested_by, requested_at, round_id, fingerprint, " +
                        "created_at, created_by, updated_at, updated_by) " +
                        "VALUES (:id, :tenant, :year, :user, :now, :round, :fingerprint, :now, :user, :now, :user)",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .param("year", year)
                .param("user", session.userId)
                .param("now", now.toSqlTimestamp())
                .param("round", round.id)
                .param("fingerprint", preview.fingerprint)
                .update()
        } catch (_: DuplicateKeyException) {
            // The December period's shared lock does not order two requests: year_close_live_uq does.
            val live = checkNotNull(liveOf(year))
            throw ApiException(PerErrorCode.PER_YEAR_CLOSE_EXISTS, mapOf("closeId" to live.first, "status" to live.second))
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "year_close.request",
                entityType = "year_close",
                entityId = id,
                after =
                    mapOf(
                        "year" to year,
                        "lines" to preview.rows.size,
                        "parts" to preview.parts.size,
                        "fingerprint" to preview.fingerprint,
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return find(id)
    }

    /** UC-PER-011: the preview again, the fingerprint checked, the parts posted dated 31 December, the closing CONTABILIZADO. */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): YearCloseResponse {
        val closing = lock(id, expectedVersion)
        if (closing.status != PENDIENTE) {
            throw ApiException(PerErrorCode.PER_YEAR_CLOSE_STATUS_INVALID, mapOf("status" to closing.status)) // E4
        }
        val december = lockYear(closing.year) ?: throw ApiException(PerErrorCode.PER_DECEMBER_CLOSED, mapOf("year" to closing.year))
        refuseFailingChecks(december, lock = true) // E7
        approvals.approve(closing.roundId, session.userId) // E3
        val preview = preview(closing.year)
        if (preview.fingerprint != closing.fingerprint) {
            throw ApiException(PerErrorCode.PER_YEAR_CLOSE_CHANGED, mapOf("year" to closing.year)) // E6
        }
        val result = resultAccount()
        val date = LocalDate.of(closing.year, 12, 31)
        postings.checkPeriod(date) // BR-JRN-022: strict, December open
        val now = clock.instant()
        preview.parts.forEachIndexed { index, part ->
            val partId = UuidV7.generate(now)
            val lines =
                part.map {
                    PostingLine(
                        accountId = it.accountId,
                        debit = it.closingDebit,
                        credit = it.closingCredit,
                        branchId = it.branchId,
                        costCenterId = it.costCenterId,
                        businessLineId = it.businessLineId,
                        projectId = it.projectId,
                    )
                } + resultLine(result, part)
            val entry =
                postings.post(
                    PostingCommand(
                        document = DocumentRef(DocumentType.YEAR_CLOSE, partId),
                        purpose = PostingPurpose.MAIN,
                        type = ENTRY_TYPE,
                        date = date,
                        concept = "Cierre del ejercicio ${closing.year}, parte ${index + 1} de ${preview.parts.size}",
                        reference = "CI-${closing.year}",
                        lines = lines,
                        actor = session.userId,
                    ),
                )
            jdbc
                .sql(
                    "INSERT INTO year_close_part (id, tenant_id, year_close_id, part_no, entry_id, line_count, created_at, created_by) " +
                        "VALUES (:id, :tenant, :close, :no, :entry, :lines, :now, :user)",
                ).param("id", partId)
                .param("tenant", TenantContext.require())
                .param("close", id)
                .param("no", index + 1)
                .param("entry", entry.id)
                .param("lines", lines.size)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .update()
        }
        jdbc
            .sql(
                "UPDATE year_close SET status = 'CONTABILIZADO', decided_by = :user, decided_at = :now, updated_at = :now, " +
                    "updated_by = :user, version = version + 1 WHERE id = :id AND tenant_id = :tenant",
            ).param("user", session.userId)
            .param("now", now.toSqlTimestamp())
            .param("id", id)
            .param("tenant", TenantContext.require())
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "year_close.approve",
                entityType = "year_close",
                entityId = id,
                before = mapOf("status" to PENDIENTE),
                after =
                    mapOf(
                        "status" to CONTABILIZADO,
                        "year" to closing.year,
                        "parts" to preview.parts.size,
                        "requestedBy" to closing.requestedBy,
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return find(id)
    }

    /** UC-PER-012: the round rejected with [reason], the closing RECHAZADO; nothing posted. */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): YearCloseResponse {
        val closing = lock(id, expectedVersion)
        if (closing.status != PENDIENTE) {
            throw ApiException(PerErrorCode.PER_YEAR_CLOSE_STATUS_INVALID, mapOf("status" to closing.status))
        }
        approvals.reject(closing.roundId, session.userId, reason) // E3
        val now = clock.instant()
        jdbc
            .sql(
                "UPDATE year_close SET status = 'RECHAZADO', decided_by = :user, decided_at = :now, reject_reason = :reason, " +
                    "updated_at = :now, updated_by = :user, version = version + 1 WHERE id = :id AND tenant_id = :tenant",
            ).param("user", session.userId)
            .param("now", now.toSqlTimestamp())
            .param("reason", reason)
            .param("id", id)
            .param("tenant", TenantContext.require())
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "year_close.reject",
                entityType = "year_close",
                entityId = id,
                after = mapOf("year" to closing.year, "requestedBy" to closing.requestedBy, "reason" to reason),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return find(id)
    }

    /**
     * UC-JRN-006: every part's entry reversed on 31 December, December open (BR-JRN-022), by a holder who is neither the requester nor
     * the approver (BR-APR-007 widened); the closing ANULADO.
     */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): YearCloseResponse {
        val closing = lock(id, expectedVersion)
        if (closing.status != CONTABILIZADO) {
            throw ApiException(PerErrorCode.PER_YEAR_CLOSE_STATUS_INVALID, mapOf("status" to closing.status)) // E3
        }
        refuseVoidByAuthor(DocumentType.YEAR_CLOSE, closing.requestedBy, session.userId) // E4
        refuseVoidByAuthor(DocumentType.YEAR_CLOSE, closing.decidedBy, session.userId)
        lockYear(closing.year) ?: throw ApiException(PerErrorCode.PER_DECEMBER_CLOSED, mapOf("year" to closing.year)) // E5
        partsOf(id).forEach { postings.voidFor(DocumentRef(DocumentType.YEAR_CLOSE, it.id), reason, session.userId) }
        val now = clock.instant()
        jdbc
            .sql(
                "UPDATE year_close SET status = 'ANULADO', void_reason = :reason, voided_by = :user, voided_at = :now, " +
                    "updated_at = :now, updated_by = :user, version = version + 1 WHERE id = :id AND tenant_id = :tenant",
            ).param("reason", reason)
            .param("user", session.userId)
            .param("now", now.toSqlTimestamp())
            .param("id", id)
            .param("tenant", TenantContext.require())
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "year_close.void",
                entityType = "year_close",
                entityId = id,
                before = mapOf("status" to CONTABILIZADO),
                after = mapOf("status" to "ANULADO", "year" to closing.year, "reason" to reason),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return find(id)
    }

    // ---- the preview -----------------------------------------------------------------------------------------------------------

    /** One closing line before its entry exists: the combination, its balance and the side that takes it to zero. */
    internal class Row(
        val accountId: UUID,
        val code: String,
        val name: String,
        val branchId: UUID?,
        val costCenterId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
        val balance: Long,
    ) {
        val closingDebit: Long get() = if (balance < 0) -balance else 0
        val closingCredit: Long get() = if (balance > 0) balance else 0
    }

    internal class Preview(
        val rows: List<Row>,
        val parts: List<List<Row>>,
        val fingerprint: String,
    ) {
        /** Credit less debit of the result accounts: what reaches the year result account (a profit is positive). */
        val net: Long get() = -rows.sumOf { it.balance }
    }

    /**
     * Each result account's (families 4 to 6) balance for the year by branch, cost centre, business line and project, the closing
     * lines left out (BR-FIN-015), a combination at zero left out. Posted and voided entries both count: they net (BR-FIN-001). The
     * rows come in account order, then the dimensions with the empty value first, so the parts and the fingerprint are the same read
     * to read.
     */
    internal fun preview(year: Int): Preview {
        val rows =
            jdbc
                .sql(
                    "SELECT l.account_id, a.code, a.name, l.branch_id, l.cost_center_id, l.business_line_id, l.project_id, " +
                        "sum(l.debit) - sum(l.credit) AS balance " +
                        "FROM journal_entry_line l JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id " +
                        "WHERE l.tenant_id = :tenant AND l.entry_date BETWEEN :first AND :last AND NOT l.closing " +
                        "AND a.family IN ('INCOME', 'COST', 'EXPENSE') " +
                        "GROUP BY l.account_id, a.code, a.name, l.branch_id, l.cost_center_id, l.business_line_id, l.project_id " +
                        "HAVING sum(l.debit) <> sum(l.credit) " +
                        "ORDER BY a.code, l.branch_id NULLS FIRST, l.cost_center_id NULLS FIRST, l.business_line_id NULLS FIRST, " +
                        "l.project_id NULLS FIRST",
                ).param("tenant", TenantContext.require())
                .param("first", LocalDate.of(year, 1, 1))
                .param("last", LocalDate.of(year, 12, 31))
                .query { row, _ ->
                    Row(
                        row.getObject("account_id", UUID::class.java),
                        row.getString("code"),
                        row.getString("name"),
                        row.getObject("branch_id", UUID::class.java),
                        row.getObject("cost_center_id", UUID::class.java),
                        row.getObject("business_line_id", UUID::class.java),
                        row.getObject("project_id", UUID::class.java),
                        row.getLong("balance"),
                    )
                }.list()
        val digest = MessageDigest.getInstance("SHA-256")
        rows.forEach {
            digest.update(
                "${it.accountId}|${it.branchId ?: "-"}|${it.costCenterId ?: "-"}|${it.businessLineId ?: "-"}|${it.projectId ?: "-"}|${it.balance}\n"
                    .toByteArray(),
            )
        }
        return Preview(rows, rows.chunked(MAX_RESULT_LINES), digest.digest().joinToString("") { "%02x".format(it) })
    }

    private fun previewOf(year: Int): YearClosePreview {
        val preview = preview(year)
        return YearClosePreview(
            year = year,
            lines =
                preview.rows.take(PREVIEW_LINES).map {
                    YearClosePreviewLine(
                        it.accountId,
                        it.code,
                        it.name,
                        it.branchId,
                        it.costCenterId,
                        it.businessLineId,
                        it.projectId,
                        it.balance,
                        it.closingDebit,
                        it.closingCredit,
                    )
                },
            lineCount = preview.rows.size,
            net = preview.net,
            parts = preview.parts.size,
            fingerprint = preview.fingerprint,
            resultAccountId = accounts.accountFor(ROLE_YEAR_RESULT),
        )
    }

    /** The part's balancing line on the year result account: its closing lines' difference, credit when they debit more. */
    private fun resultLine(
        account: UUID,
        part: List<Row>,
    ): List<PostingLine> {
        val difference = part.sumOf { it.closingDebit } - part.sumOf { it.closingCredit }
        return when {
            difference > 0 -> listOf(PostingLine(account, debit = 0, credit = difference))
            difference < 0 -> listOf(PostingLine(account, debit = -difference, credit = 0))
            else -> emptyList()
        }
    }

    private fun resultAccount(): UUID =
        accounts.accountFor(ROLE_YEAR_RESULT)
            ?: throw ApiException(PerErrorCode.PER_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_YEAR_RESULT))

    // ---- locks and reads -------------------------------------------------------------------------------------------------------

    private class Locked(
        val year: Int,
        val status: String,
        val requestedBy: UUID,
        val decidedBy: UUID?,
        val roundId: UUID,
        val fingerprint: String,
    )

    /** The closing `FOR NO KEY UPDATE`; 404 when it is not the tenant's, 412 on a stale version. */
    private fun lock(
        id: UUID,
        expectedVersion: Long,
    ): Locked {
        val (locked, version) =
            jdbc
                .sql(
                    "SELECT fiscal_year, status, requested_by, decided_by, round_id, fingerprint, version FROM year_close " +
                        "WHERE id = :id AND tenant_id = :tenant FOR NO KEY UPDATE",
                ).param("id", id)
                .param("tenant", TenantContext.require())
                .query { rs, _ ->
                    Locked(
                        rs.getInt("fiscal_year"),
                        rs.getString("status"),
                        rs.getObject("requested_by", UUID::class.java),
                        rs.getObject("decided_by", UUID::class.java),
                        rs.getObject("round_id", UUID::class.java),
                        rs.getString("fingerprint"),
                    ) to rs.getLong("version")
                }.optional()
                .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
        if (version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to version))
        return locked
    }

    private class Period(
        val id: UUID,
        val year: Int,
        val status: String,
    ) {
        val ref: PeriodRef get() = PeriodRef(id, year, 12)
    }

    private fun decemberShared(year: Int): Period? =
        jdbc
            .sql("SELECT id, status FROM accounting_period WHERE tenant_id = :tenant AND year = :year AND month = 12 FOR SHARE")
            .param("tenant", TenantContext.require())
            .param("year", year)
            .query { rs, _ -> Period(rs.getObject("id", UUID::class.java), year, rs.getString("status")) }
            .optional()
            .orElse(null)

    /**
     * The year's periods `FOR NO KEY UPDATE`, in month order: a posting or a close of any of them waits (they hold it shared), so the
     * lines the preview reads are the lines that stand. December, or null when it is not `OPEN` (a closed or reopened-then-closed one
     * is refused by the caller, BR-JRN-022).
     */
    private fun lockYear(year: Int): Period? {
        val all =
            jdbc
                .sql(
                    "SELECT id, month, status FROM accounting_period WHERE tenant_id = :tenant AND year = :year " +
                        "ORDER BY month FOR NO KEY UPDATE",
                ).param("tenant", TenantContext.require())
                .param("year", year)
                .query { rs, _ -> Triple(rs.getObject("id", UUID::class.java), rs.getInt("month"), rs.getString("status")) }
                .list()
        return all.firstOrNull { it.second == 12 && it.third == PeriodService.OPEN }?.let { Period(it.first, year, it.third) }
    }

    /** December's blocking checks but this one's own (BR-JRN-020: nothing the system posts later may meet the closed year). */
    private fun refuseFailingChecks(
        december: Period,
        lock: Boolean,
    ) {
        val failed =
            checks
                .of(december.ref, lock)
                .filter { it.severity == CheckSeverity.BLOCKING && !it.passed && it.code != YearCloseCheck.CODE }
                .map { it.code }
        if (failed.isNotEmpty()) throw ApiException(PerErrorCode.PER_YEAR_CLOSE_CHECKS_FAILED, mapOf("failed" to failed))
    }

    private fun liveOf(year: Int): Pair<UUID, String>? =
        jdbc
            .sql(
                "SELECT id, status FROM year_close WHERE tenant_id = :tenant AND fiscal_year = :year " +
                    "AND status IN ('PENDIENTE', 'CONTABILIZADO')",
            ).param("tenant", TenantContext.require())
            .param("year", year)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("status") }
            .optional()
            .orElse(null)

    private fun partsOf(id: UUID): List<YearClosePartView> =
        jdbc
            .sql(
                "SELECT p.id, p.part_no, p.entry_id, e.number, p.line_count FROM year_close_part p " +
                    "JOIN journal_entry e ON e.tenant_id = p.tenant_id AND e.id = p.entry_id " +
                    "WHERE p.tenant_id = :tenant AND p.year_close_id = :id ORDER BY p.part_no",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                YearClosePartView(
                    rs.getObject("id", UUID::class.java),
                    rs.getInt("part_no"),
                    rs.getObject("entry_id", UUID::class.java),
                    rs.getString("number"),
                    rs.getInt("line_count"),
                )
            }.list()

    private fun closesOf(year: Int): List<YearCloseResponse> =
        jdbc
            .sql("$SELECT WHERE c.tenant_id = :tenant AND c.fiscal_year = :year ORDER BY c.requested_at DESC, c.id")
            .param("tenant", TenantContext.require())
            .param("year", year)
            .query { rs, _ -> rs.toClose() }
            .list()
            .map { it.copy(parts = partsOf(it.id)) }

    private fun find(id: UUID): YearCloseResponse =
        jdbc
            .sql("$SELECT WHERE c.id = :id AND c.tenant_id = :tenant")
            .param("id", id)
            .param("tenant", TenantContext.require())
            .query { rs, _ -> rs.toClose() }
            .optional()
            .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
            .let { it.copy(parts = partsOf(it.id)) }

    private fun ResultSet.toClose() =
        YearCloseResponse(
            id = getObject("id", UUID::class.java),
            fiscalYear = getInt("fiscal_year"),
            status = getString("status"),
            requestedBy = getObject("requested_by", UUID::class.java),
            requestedAt = instant("requested_at"),
            decidedBy = getObject("decided_by", UUID::class.java),
            decidedAt = instantOrNull("decided_at"),
            rejectReason = getString("reject_reason"),
            voidReason = getString("void_reason"),
            voidedBy = getObject("voided_by", UUID::class.java),
            voidedAt = instantOrNull("voided_at"),
            fingerprint = getString("fingerprint"),
            parts = emptyList(),
            version = getLong("version"),
        )

    internal companion object {
        const val PENDIENTE = "PENDIENTE"
        const val CONTABILIZADO = "CONTABILIZADO"
        const val ENTRY_TYPE = "CI"
        const val ROLE_YEAR_RESULT = "YEAR_RESULT"
        const val REPORT_READ = "report.read"

        /** `journal_entry_line.line_no` is 1 to 500: each part is at most 499 result lines and one on the year result account. */
        const val MAX_RESULT_LINES = 499
        const val PREVIEW_LINES = 500

        private const val SELECT =
            "SELECT c.id, c.fiscal_year, c.status, c.requested_by, c.requested_at, c.decided_by, c.decided_at, c.reject_reason, " +
                "c.void_reason, c.voided_by, c.voided_at, c.fingerprint, c.version FROM year_close c"
    }
}

/**
 * BR-PER-012 (slice 22): December's close needs the year's closing entry. A blocking check that fails for December of a year with a
 * result account at a balance (the stored balances, a cheap read) and no `CONTABILIZADO` closing, from the day the closing may be
 * requested (31 December, UC-PER-010 E2: before it the closing cannot exist, so the check holds nothing); every other month passes. A
 * person's close is refused (`PER_DOCUMENTS_PENDING`); the forced close of a month two back records it (BR-PER-007), after which the
 * closing needs December reopened (BR-PER-009).
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class YearCloseCheck(
    private val jdbc: JdbcClient,
    private val clock: Clock,
) : PeriodCloseChecks {
    override fun checks(
        period: PeriodRef,
        lock: Boolean,
    ): List<CloseCheck> {
        val requestable = !BusinessDate.today(clock).isBefore(LocalDate.of(period.year, 12, 31))
        val missing = if (period.month == 12 && requestable && !closed(period.year) && hasResult(period.year)) 1L else 0L
        return listOf(CloseCheck(CODE, CheckSeverity.BLOCKING, missing, "YEAR_CLOSE", "period.read"))
    }

    private fun closed(year: Int): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM year_close WHERE tenant_id = :tenant AND fiscal_year = :year AND status = 'CONTABILIZADO')")
            .param("tenant", TenantContext.require())
            .param("year", year)
            .query(Boolean::class.java)
            .single()

    /** Some result account of the year whose stored debits and credits differ: the preview has a row for it. */
    private fun hasResult(year: Int): Boolean =
        jdbc
            .sql(
                "SELECT EXISTS (SELECT 1 FROM account_period_balance b " +
                    "JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id " +
                    "JOIN account a ON a.tenant_id = b.tenant_id AND a.id = b.account_id " +
                    "WHERE b.tenant_id = :tenant AND p.year = :year AND a.family IN ('INCOME', 'COST', 'EXPENSE') " +
                    "GROUP BY b.account_id HAVING sum(b.debit) <> sum(b.credit))",
            ).param("tenant", TenantContext.require())
            .param("year", year)
            .query(Boolean::class.java)
            .optional()
            .orElse(false)

    companion object {
        const val CODE = "PER_YEAR_CLOSE_MISSING"
    }
}

/**
 * UC-APR-001: a fiscal year's closing (BR-JRN-020, ADR-0017 amendment 18, slice 22): a holder of `year_close.post` requests it,
 * another holder approves or rejects it in one step; the requester is barred from both.
 */
@Component
internal class YearCloseApprovalPlans : ApprovalPlans {
    override fun plans(): List<ApprovalPlan> =
        listOf(
            ApprovalPlan(
                subjectType = SubjectType.YEAR_CLOSE,
                module = "ledger",
                submitPermissions = listOf(PerPermissions.YEAR_CLOSE_POST),
                tiers =
                    listOf(
                        PlanTier(upTo = null, steps = listOf(PlanStep(PlanStepKind.APPROVE, listOf(PerPermissions.YEAR_CLOSE_POST)))),
                    ),
                segregation = listOf(SegregationBar.SUBMITTER_NOT_APPROVE, SegregationBar.SUBMITTER_NOT_REJECT),
                rules = listOf("BR-APR-001", "BR-APR-002", "BR-JRN-020"),
            ),
        )
}
