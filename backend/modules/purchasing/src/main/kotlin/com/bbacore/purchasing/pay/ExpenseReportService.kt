package com.bbacore.purchasing.pay

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.RoundStatus
import com.bbacore.approval.api.RoundSummary
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.Employees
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
import com.bbacore.treasury.api.PettyCashFunds
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PAY-041..046 (slice 14c-2; BR-PAY-047; R-5 B, c-78 b): the expense report that settles an employee advance. What settles such an
 * advance is the supplier invoices that apply it (picked from the DTE base, posting when recorded), the report's receipts for what has
 * no FEL document, and a refund of the rest (RAN); the report closes it, so another person always signs the settlement: it is
 * submitted by one person and approved or rejected by another through the approval engine's one-step round (BR-APR-002), which posts
 * its `CO` entry through `ledger.api.Postings` in the same transaction (ADR-0016) and sets the advance `LIQUIDADO`; a posted one is
 * voided by another person than its submitter (BR-APR-007), which reopens the advance. A report with no receipts posts no entry.
 * Plain SQL with a lock and a conditional update; the database keeps the same rules (migration `pay_employee_advance_expense_report`:
 * `expense_report_guard` and the deferred `expense_report_agrees`).
 *
 * Lock order (UseCase-PAY.md, "The payments' lock order"). Submit: the advance, the dimension values and accounts `FOR SHARE`, the `GAS`
 * counter. Approve and reject: the report, its round, the advance, the posting. Void: the report, the advance, the void of the entry.
 */
@Service
internal class ExpenseReportService(
    private val jdbc: JdbcClient,
    private val advances: AdvanceService,
    private val funds: PettyCashFunds,
    private val employees: Employees,
    private val accounts: Accounts,
    private val dimensions: Dimensions,
    private val approvals: Approvals,
    private val numbers: NumberSequences,
    private val postings: Postings,
    private val noteAccounts: NoteAccountChecks,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val kind: ExpenseReportKind,
        val advanceId: UUID?,
        val fundId: UUID?,
        val reportDate: LocalDate,
        val total: Long,
        val lineCount: Int,
        val status: ExpenseReportStatus,
        val roundId: UUID,
        val entryId: UUID?,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    private class LineRow(
        val reportId: UUID,
        val lineNo: Int,
        val description: String,
        val documentRef: String,
        val documentDate: LocalDate,
        val issuerName: String?,
        val accountId: UUID,
        val branchId: UUID,
        val costCenterId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
        val amount: Long,
        val voucherId: UUID?,
    )

    /** A voucher of a petty-cash report, locked (BR-PAY-048). */
    private class VoucherRow(
        val id: UUID,
        val fundId: UUID,
        val voucherNo: Int,
        val voucherDate: LocalDate,
        val description: String,
        val documentRef: String,
        val issuerName: String?,
        val accountId: UUID,
        val branchId: UUID,
        val costCenterId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
        val amount: Long,
        val status: PettyCashVoucherStatus,
        val version: Long,
    )

    // ---- UC-PAY-041, UC-PAY-042 ---------------------------------------------------------------------------------------------------

    /** UC-PAY-041. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: ExpenseReportFilter,
    ): ListResponse<ExpenseReportResponse> {
        val conditions = mutableListOf("r.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.advanceId?.let {
            conditions += "r.advance_id = :advance"
            params["advance"] = it
        }
        filter.fundId?.let {
            conditions += "r.fund_id = :fund"
            params["fund"] = it
        }
        filter.statuses.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "r.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *it.map { s -> s.name }.toTypedArray())
        }
        filter.from?.let {
            conditions += "r.report_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "r.report_date <= :to"
            params["to"] = it
        }
        filter.q?.let {
            conditions += "r.number ILIKE :q ESCAPE '\\'"
            params["q"] = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        val direction = if (request.sort.first().descending) " DESC" else " ASC"
        val order =
            request.sort.joinToString(", ") { key: SortKey ->
                val d = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "reportDate" -> "r.report_date$d, r.number$d"
                    "number" -> "r.number$d"
                    "total" -> "r.total$d"
                    else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                }
            } + ", r.id$direction"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM expense_report r WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size)), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-PAY-042. */
    @Transactional(readOnly = true)
    fun get(id: UUID): ExpenseReportResponse = responses(listOf(find(id, lock = false) ?: throw notFound())).single()

    // ---- UC-PAY-043 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-043, in the transaction of the idempotent request. The step and flow numbers are the use case's. */
    @Transactional
    fun submit(
        command: ExpenseReportCommand,
        session: CurrentSession,
    ): ExpenseReportResponse {
        if (command.fundId != null) return submitPettyCash(command, command.fundId, session)
        val tenant = TenantContext.require()
        val advanceId = checkNotNull(command.advanceId) { "the controller sends exactly one of the advance and the fund" }
        // Step 3: the advance, locked (E3); an employee's (E4), paid (E5), with no live report (E6).
        val advance =
            advances.lockAll(listOf(advanceId))[advanceId]
                ?: throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(ADVANCE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
        if (advance.kind != AdvanceKind.EMPLEADO) {
            throw ApiException(PayErrorCode.PAY_ADVANCE_NOT_ALLOWED, mapOf("reason" to "KIND", "advance" to advance.number))
        }
        if (advance.status != AdvanceStatus.PAGADO) {
            throw ApiException(PayErrorCode.PAY_ADVANCE_STATUS_INVALID, mapOf("status" to advance.status.name, "advance" to advance.number))
        }
        liveReport(advance.id)?.let { throw ApiException(PayErrorCode.PAY_REPORT_ADVANCE_HAS_REPORT, mapOf("report" to it)) }
        // Step 4: the date (E7) and each receipt's dimension values and account, shared (E8, E9).
        val errors = mutableListOf<FieldError>()
        val today = BusinessDate.today(clock)
        if (command.reportDate.isAfter(today)) {
            errors += FieldError(REPORT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
        }
        if (command.reportDate.isBefore(advance.advanceDate)) {
            errors += FieldError(REPORT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to advance.advanceDate.toString()))
        }
        command.lines.forEachIndexed { index, line ->
            val lineErrors = mutableListOf<FieldError>()
            val dims = noteAccounts.dimensionsOf(line.branchId, line.costCenterId, line.businessLineId, line.projectId, lineErrors)
            if (dims != null) noteAccounts.account(line.accountId, dims, lineErrors)
            errors += lineErrors.map { FieldError("lines[$index].${it.field}", it.code, it.params) }
            if (line.documentDate.isAfter(command.reportDate)) {
                errors +=
                    FieldError("lines[$index].documentDate", FieldErrorCode.OUT_OF_RANGE, mapOf("max" to command.reportDate.toString()))
            }
        }
        noteAccounts.throwIfAny(errors)
        // Step 5: the receipts do not exceed what the advance still holds (E10; an overspend is refused, R-5 B).
        val total = command.lines.sumOf { it.amount }
        val balance = advances.balance(advance.id)
        if (total > balance) throw ApiException(PayErrorCode.PAY_REPORT_ABOVE_BALANCE, mapOf("available" to balance, "total" to total))
        // Step 6: the number, the round, the report and its receipts.
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val number = numbers.next(SERIES, command.reportDate.year)
        val round = approvals.submit(Subject(SubjectType.EXPENSE_REPORT, id), session.userId)
        jdbc
            .sql(
                "INSERT INTO expense_report (id, tenant_id, number, kind, advance_id, report_date, total, line_count, current_round_id, " +
                    "created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, :kind, :advance, :date, :total, " +
                    ":lineCount, :round, :now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to tenant,
                    "number" to number,
                    "kind" to ExpenseReportKind.ANTICIPO_EMPLEADO.name,
                    "advance" to advance.id,
                    "date" to command.reportDate,
                    "total" to total,
                    "lineCount" to command.lines.size,
                    "round" to round.id,
                    "now" to now.toSqlTimestamp(),
                    "user" to session.userId,
                ),
            ).update()
        command.lines.forEachIndexed { index, line ->
            jdbc
                .sql(
                    "INSERT INTO expense_report_line (tenant_id, report_id, line_no, description, document_ref, document_date, " +
                        "issuer_name, account_id, branch_id, cost_center_id, business_line_id, project_id, " +
                        "amount, created_at, created_by) " +
                        "VALUES (:tenant, :report, :lineNo, :description, :documentRef, :documentDate, :issuer, :account, :branch, " +
                        ":costCenter, :businessLine, :project, :amount, :now, :user)",
                ).param("tenant", tenant)
                .param("report", id)
                .param("lineNo", index + 1)
                .param("description", line.description)
                .param("documentRef", line.documentRef)
                .param("documentDate", line.documentDate)
                .param("issuer", line.issuerName)
                .param("account", line.accountId)
                .param("branch", line.branchId)
                .param("costCenter", line.costCenterId)
                .param("businessLine", line.businessLineId)
                .param("project", line.projectId)
                .param("amount", line.amount)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .update()
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "expense_report.submit",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "status" to ExpenseReportStatus.PENDIENTE_APROBACION.name,
                        "advance" to advance.number,
                        "reportDate" to command.reportDate.toString(),
                        "total" to total,
                        "lines" to command.lines.size,
                    ),
            ),
        )
        return get(id)
    }

    // ---- UC-PAY-044 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-044. The step and flow numbers are the use case's. */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): ExpenseReportResponse {
        // Step 3: the report, pending and at the version (E2, E3).
        val row = pending(id, expectedVersion)
        // Step 4: the engine applies BR-APR-002 and closes the one-step round (E4).
        approvals.approve(row.roundId, session.userId)
        if (row.kind == ExpenseReportKind.CAJA_CHICA) return approvePettyCash(row, session)
        val advanceId = checkNotNull(row.advanceId)
        // Step 5: the advance, locked (it is still paid), settled exactly: the receipts are what it still holds (E5, E6).
        val advance =
            checkNotNull(advances.lockAll(listOf(advanceId))[advanceId]) { "a foreign key" }
        if (advance.status != AdvanceStatus.PAGADO) {
            throw ApiException(PayErrorCode.PAY_ADVANCE_STATUS_INVALID, mapOf("status" to advance.status.name, "advance" to advance.number))
        }
        val balance = advances.balance(advance.id)
        if (balance <
            row.total
        ) {
            throw ApiException(PayErrorCode.PAY_REPORT_ABOVE_BALANCE, mapOf("available" to balance, "total" to row.total))
        }
        if (balance > row.total) throw ApiException(PayErrorCode.PAY_REPORT_BALANCE_OPEN, mapOf("balance" to balance - row.total))
        // Step 6: the entry, each receipt's debit and the advance account's credit of the total; none for a report with no receipts.
        var entryNumber: String? = null
        var entryId: UUID? = null
        if (row.total > 0) {
            val advanceAccount = checkNotNull(advance.accountId) { "a paid advance has its account (advance_account_ck)" }
            val lines = linesOf(row.id)
            val debits =
                lines.map {
                    PostingLine(
                        accountId = it.accountId,
                        debit = it.amount,
                        credit = 0,
                        description = "${it.documentRef} · ${it.description}".take(MAX_LINE_TEXT),
                        branchId = it.branchId,
                        costCenterId = it.costCenterId,
                        businessLineId = it.businessLineId,
                        projectId = it.projectId,
                    )
                }
            val credit =
                PostingLine(
                    accountId = advanceAccount,
                    debit = 0,
                    credit = row.total,
                    description = "Liquidación ${advance.number}".take(MAX_LINE_TEXT),
                    branchId = advance.branchId,
                )
            val entry =
                postings.post(
                    PostingCommand(
                        document = DocumentRef(DocumentType.EXPENSE_REPORT, id),
                        purpose = PostingPurpose.MAIN,
                        type = ENTRY_TYPE,
                        date = row.reportDate,
                        concept = "Liquidación ${row.number} · ${advance.number}".take(MAX_CONCEPT),
                        reference = row.number,
                        lines = debits + credit,
                        actor = session.userId,
                    ),
                )
            entryId = entry.id
            entryNumber = entry.number
        }
        setStatus(row, "status = 'CONTABILIZADO', entry_id = :entry", mapOf("entry" to entryId), session)
        advances.markSettled(advance, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "expense_report.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to ExpenseReportStatus.CONTABILIZADO.name,
                        "advance" to advance.number,
                        "total" to row.total,
                        "entry" to entryNumber,
                    ),
            ),
        )
        return get(id)
    }

    // ---- UC-PAY-045 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-045. */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): ExpenseReportResponse {
        val row = pending(id, expectedVersion)
        approvals.reject(row.roundId, session.userId, reason) // E3
        if (row.kind == ExpenseReportKind.CAJA_CHICA) {
            // Slice 14c-3: the fund, then the vouchers it held; the report is rejected first, then they are open again.
            checkNotNull(funds.lock(checkNotNull(row.fundId))) { "a foreign key" }
            val held = lockVouchers("report_id = :holder", mapOf("holder" to row.id))
            setStatus(row, "status = 'RECHAZADO'", emptyMap(), session)
            setVouchers(held, PettyCashVoucherStatus.ABIERTO, null, session)
        } else {
            setStatus(row, "status = 'RECHAZADO'", emptyMap(), session)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "expense_report.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to ExpenseReportStatus.RECHAZADO.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return get(id)
    }

    // ---- UC-PAY-046 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-046. The step and flow numbers are the use case's. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): ExpenseReportResponse {
        val row = find(id, lock = true) ?: throw notFound()
        refuseVoidByAuthor(DocumentType.EXPENSE_REPORT, row.createdBy, session.userId) // E2, BR-APR-007: the submitter
        if (row.status != ExpenseReportStatus.CONTABILIZADO) {
            throw ApiException(PayErrorCode.PAY_REPORT_STATUS_INVALID, mapOf("status" to row.status.name)) // E3
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        val advance = row.advanceId?.let { checkNotNull(advances.lockAll(listOf(it))[it]) { "a foreign key" } }
        // Slice 14c-3: a petty-cash report's void, after the fund (the lock order) and its vouchers: the fund takes the total back,
        // never above its amount, and the vouchers are open again, never above it either.
        var held = emptyList<VoucherRow>()
        if (row.kind == ExpenseReportKind.CAJA_CHICA) {
            val fund = checkNotNull(funds.lock(checkNotNull(row.fundId))) { "a foreign key" }
            if (!fund.active) throw ApiException(PayErrorCode.PAY_FUND_NOT_ACTIVE, mapOf("status" to fund.status))
            held = lockVouchers("report_id = :holder", mapOf("holder" to row.id))
            if (fund.balance + row.total > fund.amount) {
                throw ApiException(PayErrorCode.PAY_FUND_RESTORE_ABOVE, mapOf("available" to (fund.amount - fund.balance).coerceAtLeast(0)))
            }
            val open = openVouchers(fund.id)
            if (open + row.total > fund.amount) {
                throw ApiException(
                    PayErrorCode.PAY_FUND_OVER_AMOUNT,
                    mapOf(
                        "available" to (fund.amount - open).coerceAtLeast(0),
                        "amount" to fund.amount,
                    ),
                )
            }
        }
        var reversal: String? = null
        var entry: String? = null
        if (row.entryId != null) {
            val voided = postings.voidFor(DocumentRef(DocumentType.EXPENSE_REPORT, id), reason, session.userId) // E4, E5
            check(voided.size == 1) { "a posted report has exactly one live entry (the database checks it at commit)" }
            entry = voided.single().number
            reversal = voided.single().reversalNumber
        }
        setStatus(
            row,
            "status = 'ANULADO', void_reason = :reason, voided_at = :now, voided_by = :user",
            mapOf("reason" to reason),
            session,
        )
        if (held.isNotEmpty()) setVouchers(held, PettyCashVoucherStatus.ABIERTO, null, session)
        if (advance != null) advances.markReopened(advance, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "expense_report.void",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name, "entry" to entry),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to ExpenseReportStatus.ANULADO.name,
                        "reason" to reason,
                        "reversal" to reversal,
                    ),
            ),
        )
        return get(id)
    }

    // ---- UC-PAY-043, UC-PAY-044 for a petty-cash fund (slice 14c-3, BR-PAY-048) ----------------------------------------------------

    /**
     * UC-PAY-043 for a fund. Lock order: the fund, then the vouchers in id order, the dimension values and accounts `FOR SHARE` of the
     * vouchers having been checked when they were recorded (the database proves them again at the approval), the `GAS` counter.
     */
    private fun submitPettyCash(
        command: ExpenseReportCommand,
        fundId: UUID,
        session: CurrentSession,
    ): ExpenseReportResponse {
        val tenant = TenantContext.require()
        val fund =
            funds.lock(fundId)
                ?: throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(FUND_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
        if (!fund.active) throw ApiException(PayErrorCode.PAY_FUND_NOT_ACTIVE, mapOf("status" to fund.status))
        val vouchers = lockVouchers("id = ANY(:ids)", mapOf("ids" to SqlArrayValue("uuid", *command.voucherIds.toTypedArray())))
        val errors = mutableListOf<FieldError>()
        command.voucherIds.forEachIndexed { index, id ->
            val voucher = vouchers.firstOrNull { it.id == id }
            when {
                voucher == null || voucher.fundId != fund.id ->
                    errors +=
                        FieldError("$VOUCHER_IDS[$index]", FieldErrorCode.REFERENCE_NOT_FOUND)
                voucher.status != PettyCashVoucherStatus.ABIERTO ->
                    throw ApiException(
                        PayErrorCode.PAY_VOUCHER_NOT_OPEN,
                        mapOf(
                            "voucher" to voucher.voucherNo,
                            "status" to voucher.status.name,
                        ),
                    )
            }
        }
        val today = BusinessDate.today(clock)
        if (command.reportDate.isAfter(today)) {
            errors +=
                FieldError(REPORT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to today.toString()))
        }
        vouchers.maxOfOrNull { it.voucherDate }?.let {
            if (command.reportDate.isBefore(it)) {
                errors +=
                    FieldError(REPORT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to it.toString()))
            }
        }
        noteAccounts.throwIfAny(errors)
        val ordered = vouchers.sortedWith(compareBy({ it.voucherDate }, { it.voucherNo }))
        val total = ordered.sumOf { it.amount }
        // What the box holds, by the ledger, covers what the report takes out of it (an overspend is refused).
        if (total >
            fund.balance
        ) {
            throw ApiException(PayErrorCode.PAY_FUND_BALANCE_BELOW, mapOf("available" to fund.balance, "total" to total))
        }
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val number = numbers.next(SERIES, command.reportDate.year)
        val round = approvals.submit(Subject(SubjectType.EXPENSE_REPORT, id), session.userId)
        jdbc
            .sql(
                "INSERT INTO expense_report (id, tenant_id, number, kind, fund_id, report_date, total, line_count, current_round_id, " +
                    "created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, 'CAJA_CHICA', :fund, :date, :total, " +
                    ":lineCount, :round, :now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to tenant,
                    "number" to number,
                    "fund" to fund.id,
                    "date" to command.reportDate,
                    "total" to total,
                    "lineCount" to ordered.size,
                    "round" to round.id,
                    "now" to now.toSqlTimestamp(),
                    "user" to session.userId,
                ),
            ).update()
        ordered.forEachIndexed { index, voucher ->
            jdbc
                .sql(
                    "INSERT INTO expense_report_line (tenant_id, report_id, line_no, description, document_ref, document_date, " +
                        "issuer_name, account_id, branch_id, cost_center_id, business_line_id, project_id, amount, voucher_id, " +
                        "created_at, created_by) VALUES (:tenant, :report, :lineNo, :description, :documentRef, :documentDate, :issuer, " +
                        ":account, :branch, :costCenter, :businessLine, :project, :amount, :voucher, :now, :user)",
                ).param("tenant", tenant)
                .param("report", id)
                .param("lineNo", index + 1)
                .param("description", voucher.description)
                .param("documentRef", voucher.documentRef)
                .param("documentDate", voucher.voucherDate)
                .param("issuer", voucher.issuerName)
                .param("account", voucher.accountId)
                .param("branch", voucher.branchId)
                .param("costCenter", voucher.costCenterId)
                .param("businessLine", voucher.businessLineId)
                .param("project", voucher.projectId)
                .param("amount", voucher.amount)
                .param("voucher", voucher.id)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .update()
        }
        setVouchers(vouchers, PettyCashVoucherStatus.EN_REPOSICION, id, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "expense_report.submit",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "status" to ExpenseReportStatus.PENDIENTE_APROBACION.name,
                        "kind" to ExpenseReportKind.CAJA_CHICA.name,
                        "fund" to fund.name,
                        "reportDate" to command.reportDate.toString(),
                        "total" to total,
                        "lines" to ordered.size,
                    ),
            ),
        )
        return get(id)
    }

    /** UC-PAY-044 for a fund, after the engine closed the round: the fund, the vouchers, the entry, then the vouchers `REPUESTO`. */
    private fun approvePettyCash(
        row: Row,
        session: CurrentSession,
    ): ExpenseReportResponse {
        val fund = checkNotNull(funds.lock(checkNotNull(row.fundId))) { "a foreign key" }
        if (!fund.active) throw ApiException(PayErrorCode.PAY_FUND_NOT_ACTIVE, mapOf("status" to fund.status))
        // BR-APR-007, BR-PAY-048: the custodian never approves the report that replenishes the fund.
        if (fund.custodianUserId == session.userId) throw ApiException(PayErrorCode.PAY_FUND_CUSTODIAN_APPROVAL, mapOf("fund" to fund.name))
        val held = lockVouchers("report_id = :holder", mapOf("holder" to row.id))
        if (row.total > fund.balance) {
            throw ApiException(PayErrorCode.PAY_FUND_BALANCE_BELOW, mapOf("available" to fund.balance, "total" to row.total))
        }
        val debits =
            linesOf(row.id).map {
                PostingLine(
                    accountId = it.accountId,
                    debit = it.amount,
                    credit = 0,
                    description = "${it.documentRef} · ${it.description}".take(MAX_LINE_TEXT),
                    branchId = it.branchId,
                    costCenterId = it.costCenterId,
                    businessLineId = it.businessLineId,
                    projectId = it.projectId,
                )
            }
        val credit =
            PostingLine(
                accountId = fund.accountId,
                debit = 0,
                credit = row.total,
                description = "Reposición ${fund.name}".take(MAX_LINE_TEXT),
                branchId = fund.branchId,
            )
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.EXPENSE_REPORT, row.id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = row.reportDate,
                    concept = "Reposición ${row.number} · ${fund.name}".take(MAX_CONCEPT),
                    reference = row.number,
                    lines = debits + credit,
                    actor = session.userId,
                ),
            )
        setStatus(row, "status = 'CONTABILIZADO', entry_id = :entry", mapOf("entry" to entry.id), session)
        setVouchers(held, PettyCashVoucherStatus.REPUESTO, row.id, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "expense_report.approve",
                entityType = ENTITY,
                entityId = row.id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to ExpenseReportStatus.CONTABILIZADO.name,
                        "fund" to fund.name,
                        "total" to row.total,
                        "entry" to entry.number,
                    ),
            ),
        )
        return get(row.id)
    }

    /** The vouchers that [condition] picks, locked `FOR NO KEY UPDATE` in id order (the fund is already locked). */
    private fun lockVouchers(
        condition: String,
        params: Map<String, Any?>,
    ): List<VoucherRow> =
        jdbc
            .sql(
                "SELECT id, fund_id, voucher_no, voucher_date, description, document_ref, issuer_name, account_id, branch_id, " +
                    "cost_center_id, business_line_id, project_id, amount, status, version FROM petty_cash_voucher " +
                    "WHERE tenant_id = :tenant AND $condition ORDER BY id FOR NO KEY UPDATE",
            ).params(params + mapOf("tenant" to TenantContext.require()))
            .query { rs, _ ->
                VoucherRow(
                    id = rs.getObject("id", UUID::class.java),
                    fundId = rs.getObject("fund_id", UUID::class.java),
                    voucherNo = rs.getInt("voucher_no"),
                    voucherDate = rs.getObject("voucher_date", LocalDate::class.java),
                    description = rs.getString("description"),
                    documentRef = rs.getString("document_ref"),
                    issuerName = rs.getString("issuer_name"),
                    accountId = rs.getObject("account_id", UUID::class.java),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    costCenterId = rs.getObject("cost_center_id", UUID::class.java),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                    projectId = rs.getObject("project_id", UUID::class.java),
                    amount = rs.getLong("amount"),
                    status = PettyCashVoucherStatus.valueOf(rs.getString("status")),
                    version = rs.getLong("version"),
                )
            }.list()

    /** Moves each of [rows] to [status], held by [reportId] (null when it is open again). */
    private fun setVouchers(
        rows: Collection<VoucherRow>,
        status: PettyCashVoucherStatus,
        reportId: UUID?,
        session: CurrentSession,
    ) {
        val now = clock.instant().toSqlTimestamp()
        rows.sortedBy { it.id }.forEach { voucher ->
            val updated =
                jdbc
                    .sql(
                        "UPDATE petty_cash_voucher SET status = :status, report_id = :report, updated_at = :now, updated_by = :user, " +
                            "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version",
                    ).param("status", status.name)
                    .param("report", reportId)
                    .param("now", now)
                    .param("user", session.userId)
                    .param("tenant", TenantContext.require())
                    .param("id", voucher.id)
                    .param("version", voucher.version)
                    .update()
            check(updated == 1) { "the voucher was locked, so the conditional update must find it" }
        }
    }

    /** Cents: the fund's open vouchers, `ABIERTO` and `EN_REPOSICION` (the fund is locked). */
    private fun openVouchers(fundId: UUID): Long =
        jdbc
            .sql(
                "SELECT coalesce(sum(amount), 0) FROM petty_cash_voucher WHERE tenant_id = :tenant AND fund_id = :fund " +
                    "AND status IN ('ABIERTO', 'EN_REPOSICION')",
            ).param("tenant", TenantContext.require())
            .param("fund", fundId)
            .query(Long::class.java)
            .single()

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /** The number of the pending or posted report of an advance, if any (BR-PAY-047: one live report per advance). */
    private fun liveReport(advanceId: UUID): String? =
        jdbc
            .sql(
                "SELECT number FROM expense_report WHERE tenant_id = :tenant AND advance_id = :advance " +
                    "AND status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO') ORDER BY number LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("advance", advanceId)
            .query(String::class.java)
            .optional()
            .orElse(null)

    /** The report [id] locked, pending and at [expectedVersion] (UC-PAY-044 E2, E3; UC-PAY-045 E2, E4). */
    private fun pending(
        id: UUID,
        expectedVersion: Long,
    ): Row {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.status != ExpenseReportStatus.PENDIENTE_APROBACION) {
            throw ApiException(PayErrorCode.PAY_REPORT_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        return row
    }

    /** The status change of [row], which was locked; the version one higher. */
    private fun setStatus(
        row: Row,
        assignments: String,
        params: Map<String, Any?>,
        session: CurrentSession,
    ) {
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE expense_report SET $assignments, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = :status",
                ).params(
                    params +
                        mapOf(
                            "now" to now,
                            "user" to session.userId,
                            "tenant" to TenantContext.require(),
                            "id" to row.id,
                            "version" to row.version,
                            "status" to row.status.name,
                        ),
                ).update()
        check(updated == 1) { "the report was locked, so the conditional update must find it" }
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM expense_report r WHERE r.tenant_id = :tenant AND r.id = :id" +
                    if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            kind = ExpenseReportKind.valueOf(rs.getString("kind")),
            advanceId = rs.getObject("advance_id", UUID::class.java),
            fundId = rs.getObject("fund_id", UUID::class.java),
            reportDate = rs.getObject("report_date", LocalDate::class.java),
            total = rs.getLong("total"),
            lineCount = rs.getInt("line_count"),
            status = ExpenseReportStatus.valueOf(rs.getString("status")),
            roundId = rs.getObject("current_round_id", UUID::class.java),
            entryId = rs.getObject("entry_id", UUID::class.java),
            voidReason = rs.getString("void_reason"),
            voidedAt = rs.instantOrNull("voided_at"),
            voidedBy = rs.getObject("voided_by", UUID::class.java),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    /** The receipts of the report [id], in order. */
    private fun linesOf(id: UUID): List<LineRow> = linesOf(listOf(id))

    private fun linesOf(ids: Collection<UUID>): List<LineRow> =
        jdbc
            .sql(
                "SELECT report_id, line_no, description, document_ref, document_date, issuer_name, account_id, branch_id, " +
                    "cost_center_id, " +
                    "business_line_id, project_id, amount, voucher_id FROM expense_report_line " +
                    "WHERE tenant_id = :tenant AND report_id = ANY(:ids) " +
                    "ORDER BY report_id, line_no",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ ->
                LineRow(
                    reportId = rs.getObject("report_id", UUID::class.java),
                    lineNo = rs.getInt("line_no"),
                    description = rs.getString("description"),
                    documentRef = rs.getString("document_ref"),
                    documentDate = rs.getObject("document_date", LocalDate::class.java),
                    issuerName = rs.getString("issuer_name"),
                    accountId = rs.getObject("account_id", UUID::class.java),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    costCenterId = rs.getObject("cost_center_id", UUID::class.java),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                    projectId = rs.getObject("project_id", UUID::class.java),
                    amount = rs.getLong("amount"),
                    voucherId = rs.getObject("voucher_id", UUID::class.java),
                )
            }.list()

    private class AdvanceFacts(
        val id: UUID,
        val number: String,
        val status: AdvanceStatus,
        val amount: Long,
        val advanceDate: LocalDate,
        val employeeId: UUID,
        val balance: Long,
        val refunded: Long,
    )

    private fun advanceFacts(ids: Collection<UUID>): Map<UUID, AdvanceFacts> =
        jdbc
            .sql(
                "SELECT a.id, a.number, a.status, a.amount, a.advance_date, a.employee_id, " +
                    "advance_balance(a.tenant_id, a.id) AS balance, " +
                    "coalesce((SELECT sum(f.amount) FROM advance_refund f WHERE f.tenant_id = a.tenant_id AND f.advance_id = a.id " +
                    "AND f.status = 'CONTABILIZADO'), 0) AS refunded FROM advance a WHERE a.tenant_id = :tenant AND a.id = ANY(:ids) " +
                    "ORDER BY a.id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ ->
                AdvanceFacts(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    status = AdvanceStatus.valueOf(rs.getString("status")),
                    amount = rs.getLong("amount"),
                    advanceDate = rs.getObject("advance_date", LocalDate::class.java),
                    employeeId = rs.getObject("employee_id", UUID::class.java),
                    balance = rs.getLong("balance"),
                    refunded = rs.getLong("refunded"),
                )
            }.list()
            .associateBy { it.id }

    /** The vouchers a petty-cash report's lines copy, with their present state. */
    private fun vouchersOf(ids: Collection<UUID>): Map<UUID, ExpenseReportVoucherRef> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql("SELECT id, voucher_no, status FROM petty_cash_voucher WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
                .param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ ->
                    ExpenseReportVoucherRef(
                        rs.getObject("id", UUID::class.java),
                        rs.getInt("voucher_no"),
                        PettyCashVoucherStatus.valueOf(rs.getString("status")),
                    )
                }.list()
                .associateBy { it.id }
        }

    /** The posted invoices that apply each advance of [ids]: any supplier's, whole (BR-PAY-032). */
    private fun invoicesOf(ids: Collection<UUID>): Map<UUID, List<AdvanceInvoiceRef>> =
        jdbc
            .sql(
                "SELECT i.advance_id, i.id, i.number, i.status, i.invoice_date, i.total, i.advance_applied, i.advance_isr " +
                    "FROM supplier_invoice i WHERE i.tenant_id = :tenant AND i.advance_id = ANY(:ids) AND i.status = 'CONTABILIZADA' " +
                    "ORDER BY i.advance_id, i.invoice_date, i.number, i.id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ ->
                rs.getObject("advance_id", UUID::class.java) to
                    AdvanceInvoiceRef(
                        id = rs.getObject("id", UUID::class.java),
                        number = rs.getString("number"),
                        status = InvoiceStatus.valueOf(rs.getString("status")),
                        invoiceDate = rs.getObject("invoice_date", LocalDate::class.java),
                        total = rs.getLong("total"),
                        applied = rs.getLong("advance_applied"),
                        isr = rs.getLong("advance_isr"),
                    )
            }.list()
            .groupBy({ it.first }, { it.second })

    /** The answers of [rows], with what they name read in one call per kind of reference. */
    private fun responses(rows: List<Row>): List<ExpenseReportResponse> {
        if (rows.isEmpty()) return emptyList()
        val advanceMap = advanceFacts(rows.mapNotNull { it.advanceId }.distinct())
        val employeeMap = employees.byIds(advanceMap.values.map { it.employeeId }.distinct())
        val invoices = invoicesOf(advanceMap.keys)
        val fundMap =
            rows
                .mapNotNull { it.fundId }
                .distinct()
                .mapNotNull { funds.find(it) }
                .associateBy { it.id }
        val voucherMap = vouchersOf(linesOf(rows.map { it.id }).mapNotNull { it.voucherId }.distinct())
        val lines = linesOf(rows.map { it.id }).groupBy { it.reportId }
        val allLines = lines.values.flatten()
        val accountMap = accounts.find(allLines.map { it.accountId }.distinct())

        fun dimensionsOf(
            kind: DimensionKind,
            pick: (LineRow) -> UUID?,
        ) = dimensions.find(kind, allLines.mapNotNull(pick).distinct())
        val branches = dimensionsOf(DimensionKind.BRANCH) { it.branchId }
        val costCenters = dimensionsOf(DimensionKind.COST_CENTER) { it.costCenterId }
        val businessLines = dimensionsOf(DimensionKind.BUSINESS_LINE) { it.businessLineId }
        val projects = dimensionsOf(DimensionKind.PROJECT) { it.projectId }
        val rounds: Map<UUID, RoundSummary> = approvals.summaries(rows.map { it.roundId })
        val entries = postings.states(rows.mapNotNull { it.entryId })
        val people =
            actors.namesOf(
                (rows.map { it.createdBy } + rows.mapNotNull { it.voidedBy } + rounds.values.mapNotNull { it.closedBy }).toSet(),
            )

        fun ref(value: DimensionRef?) = value?.let { InvoiceDimensionRef(it.id, it.code, it.name, it.active) }
        return rows.map { row ->
            val advance = row.advanceId?.let { advanceMap.getValue(it) }
            val employee = advance?.let { employeeMap.getValue(it.employeeId) }
            val fund = row.fundId?.let { fundMap[it] }
            val round = checkNotNull(rounds[row.roundId]) { "a report's round exists (a foreign key)" }
            val decided = round.status == RoundStatus.APPROVED || round.status == RoundStatus.REJECTED
            val entry = row.entryId?.let { checkNotNull(entries[it]) { "a report's entry exists (a foreign key)" } }
            ExpenseReportResponse(
                id = row.id,
                number = row.number,
                kind = row.kind,
                status = row.status,
                advance =
                    advance?.let {
                        ExpenseReportAdvanceRef(
                            id = it.id,
                            number = it.number,
                            status = it.status,
                            amount = it.amount,
                            balance = it.balance,
                            advanceDate = it.advanceDate,
                            employee = ExpenseReportEmployeeRef(checkNotNull(employee).id, employee.code, employee.name),
                        )
                    },
                fund = fund?.let { ExpenseReportFundRef(it.id, it.name, it.amount, it.balance) },
                reportDate = row.reportDate,
                total = row.total,
                lines =
                    (lines[row.id] ?: emptyList()).map {
                        val account = accountMap.getValue(it.accountId)
                        ExpenseReportLineResponse(
                            lineNo = it.lineNo,
                            description = it.description,
                            documentRef = it.documentRef,
                            documentDate = it.documentDate,
                            issuerName = it.issuerName,
                            account = InvoiceAccountRef(account.id, account.code, account.name),
                            branch = checkNotNull(ref(branches[it.branchId])) { "a foreign key" },
                            costCenter = ref(it.costCenterId?.let { id -> costCenters[id] }),
                            businessLine = ref(it.businessLineId?.let { id -> businessLines[id] }),
                            project = ref(it.projectId?.let { id -> projects[id] }),
                            amount = it.amount,
                            voucher = it.voucherId?.let { v -> voucherMap[v] },
                        )
                    },
                invoices = row.advanceId?.let { invoices[it] } ?: emptyList(),
                refunded = advance?.refunded ?: 0,
                round =
                    PaymentRoundRef(
                        number = round.number,
                        status = round.status.name,
                        stepCount = round.stepCount,
                        submittedBy = round.submittedBy,
                        closedBy = round.closedBy,
                        rejectionReason = round.reason,
                    ),
                submittedBy = InvoicePerson(row.createdBy, people[row.createdBy]),
                decidedBy = if (decided) round.closedBy?.let { InvoicePerson(it, people[it]) } else null,
                decidedAt = if (decided) round.closedAt else null,
                entry = entry?.let { InvoiceEntryRef(it.id, it.number, it.status) },
                reversal = entry?.reversalId?.let { InvoiceReversalRef(it, checkNotNull(entry.reversalNumber)) },
                voidReason = row.voidReason,
                voidedAt = row.voidedAt,
                voidedBy = row.voidedBy?.let { InvoicePerson(it, people[it]) },
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    companion object {
        const val ENTITY = "expense_report"
        const val SERIES = "GAS"
        const val ENTRY_TYPE = "CO"
        const val ADVANCE_ID = "advanceId"
        const val FUND_ID = "fundId"
        const val VOUCHER_IDS = "voucherIds"
        const val REPORT_DATE = "reportDate"
        private const val MAX_CONCEPT = 200
        private const val MAX_LINE_TEXT = 200

        private const val COLUMNS =
            "r.id, r.number, r.kind, r.advance_id, r.fund_id, r.report_date, r.total, r.line_count, r.status, " +
                "r.current_round_id, r.entry_id, " +
                "r.void_reason, r.voided_at, r.voided_by, r.version, r.created_at, r.created_by, r.updated_at, r.updated_by"
    }
}
