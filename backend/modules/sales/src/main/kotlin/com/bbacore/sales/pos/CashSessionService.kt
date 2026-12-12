package com.bbacore.sales.pos

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.auth.api.UserGrants
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.Customers
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.rec.ReceiptStatus
import com.bbacore.sales.sal.FelStatus
import com.bbacore.sales.sal.SalErrorCode
import com.bbacore.sales.sal.SalPermissions
import com.bbacore.sales.sal.SaleStatus
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.api.BankReconciliations
import com.bbacore.treasury.api.BankReferences
import com.bbacore.treasury.api.StatementPostings
import com.bbacore.treasury.api.VoucherKind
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
 * UC-POS-001..006: cash sessions and their deposits. Plain SQL with a lock and a conditional update for every write, as the other
 * guarded documents (backend/CLAUDE.md, "Persistence"); the database keeps the same rules (migration `pos_cash_session`). A
 * deposit posts its entry and a close with a difference posts its own through `ledger.api.Postings`, in one transaction
 * (ADR-0016).
 *
 * The expected cash (BR-POS-001) is computed, never stored: read through [CashSessions.totals] in a statement of its own after the
 * session is locked, which every writer of a counted document holds `FOR SHARE` (UseCase-POS.md, "Entities"). Lock order
 * ("Lock order"): open, the branch `FOR SHARE`, the terminal `FOR NO KEY UPDATE` and the cashier's advisory lock at the branch
 * (slice 15b), then the `CAJ` counter; a deposit, the session `FOR NO KEY UPDATE`, its expected cash, the bank account it names
 * `FOR SHARE` (since slice 14e no longer marked: the deposit posts to transit, its confirmation marks the bank, BR-POS-015), the
 * posting; a deposit's void, the session, the deposit, the void of the entry; a close, the session, its
 * documents, with a difference the posting; a review's rejection, the session, its terminal, the cashier's advisory lock.
 */
@Service
internal class CashSessionService(
    private val jdbc: JdbcClient,
    private val sessions: CashSessions,
    private val dimensions: Dimensions,
    private val bankAccounts: BankAccounts,
    private val reconciliations: BankReconciliations,
    private val statementPostings: StatementPostings,
    private val customers: Customers,
    private val systemAccounts: SystemAccounts,
    private val numbers: NumberSequences,
    private val postings: Postings,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val settings: CashSettingsService,
    private val grants: UserGrants,
    private val terminals: CashTerminalService,
    /** Since slice 14b: BR-TRE-018, a deposit's slip on its bank account. */
    private val bankReferences: BankReferences,
    /** Since slice 14e: a deposit's confirmations (UC-POS-021), for the session's page. */
    private val confirmations: DepositConfirmations,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val status: CashSessionStatus,
        val branchId: UUID,
        val terminalId: UUID?,
        val cashierId: UUID,
        val openingDate: LocalDate,
        val openedAt: Instant,
        val openingFloat: Long,
        val cashSales: Long?,
        val cashReceipts: Long?,
        val shortageRepayments: Long,
        val noteRefunds: Long,
        val cardSales: Long?,
        val deposits: Long?,
        val expectedCash: Long?,
        val countedCash: Long?,
        val difference: Long?,
        val closeNotes: String?,
        val closedAt: Instant?,
        val closedBy: UUID?,
        val closeDate: LocalDate?,
        val closeCostCenterId: UUID?,
        val closeBusinessLineId: UUID?,
        val closeProjectId: UUID?,
        val closeEntryId: UUID?,
        val reviewedBy: UUID?,
        val reviewedAt: Instant?,
        val reviewReason: String?,
        val shortageBearer: ShortageBearer?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    private class DepositRow(
        val id: UUID,
        val bankAccountId: UUID,
        val depositDate: LocalDate,
        val amount: Long,
        val slipReference: String,
        val status: CashDepositStatus,
        val entryId: UUID,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        val afterClose: Boolean,
        val inTransit: Boolean,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
    )

    // ---- UC-POS-001, UC-POS-002 ---------------------------------------------------------------------------------------------------

    /** UC-POS-001. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: CashSessionFilter,
        session: CurrentSession,
    ): CashSessionListResponse {
        val everyone = readsEvery(session)
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        // A2: without cash.read only the caller's own, whatever the filters say; `mine` asks the same of anyone.
        if (!everyone || filter.mine) {
            conditions += "cashier_id = :me"
            params["me"] = session.userId
        }
        filter.cashierId?.let {
            conditions += "cashier_id = :cashier"
            params["cashier"] = it
        }
        filter.branchId?.let {
            conditions += "branch_id = :branch"
            params["branch"] = it
        }
        filter.statuses.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *it.map { s -> s.name }.toTypedArray())
        }
        filter.from?.let {
            conditions += "opening_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "opening_date <= :to"
            params["to"] = it
        }
        // P14 (fix round): the session that holds the deposit, through the deposit's primary key; none of another tenant.
        filter.depositId?.let {
            conditions += "id = (SELECT d.cash_session_id FROM cash_deposit d WHERE d.tenant_id = :tenant AND d.id = :deposit)"
            params["deposit"] = it
        }
        // 10a-2 fix round: the session that holds the deposit correction, through the correction's primary key; none of another tenant.
        filter.correctionId?.let {
            conditions +=
                "id = (SELECT c.cash_session_id FROM cash_deposit_correction c WHERE c.tenant_id = :tenant AND c.id = :correction)"
            params["correction"] = it
        }
        // Slice 15b: the sessions of a terminal, through cash_session_terminal_idx.
        filter.terminalId?.let {
            conditions += "terminal_id = :terminal"
            params["terminal"] = it
        }
        // Slice 15b stage 4 (BR-POS-013): the closed sessions whose shortage this party bears.
        filter.shortageBearer?.let {
            conditions += "shortage_bearer = :bearer"
            params["bearer"] = it.name
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "openedAt" -> "opened_at$direction, number$direction"
                    "number" -> "number$direction"
                    else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                }
            } + ", id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM cash_session WHERE ${conditions.joinToString(
                        " AND ",
                    )} ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return CashSessionListResponse(
            responses(rows.take(request.size)),
            PageInfo(size = request.size, hasNext = rows.size > request.size),
            if (everyone) cashiers() else null,
        )
    }

    /**
     * P15 (fix round): every person who opened a session of the company, by name then id, whatever the filters say: the options of
     * the list's cashier filter for a reader of every session, who need not hold `user.read`. A pass over the company's sessions
     * (6 ms at 40 000 sessions, db-reviewer 2026-11-26), ordered by id here and by name below.
     */
    private fun cashiers(): List<CashPerson> {
        val ids =
            jdbc
                .sql("SELECT DISTINCT cashier_id FROM cash_session WHERE tenant_id = :tenant ORDER BY cashier_id")
                .param("tenant", TenantContext.require())
                .query { rs, _ -> rs.getObject("cashier_id", UUID::class.java) }
                .list()
        val names = actors.namesOf(ids.toSet())
        return ids
            .map { CashPerson(it, names[it]) }
            .sortedWith(compareBy<CashPerson, String?>(nullsLast()) { it.name }.thenBy { it.id })
    }

    /** UC-POS-002. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): CashSessionResponse {
        val everyone = readsEvery(session)
        val row = find(id, lock = false)?.takeIf { everyone || it.cashierId == session.userId } ?: throw notFound() // E2
        return detail(row, session)
    }

    // ---- UC-POS-003 ---------------------------------------------------------------------------------------------------------------

    /** UC-POS-003 step 4, in the transaction of the idempotent request. */
    @Transactional
    fun open(
        command: OpenCommand,
        session: CurrentSession,
    ): CashSessionResponse {
        // E4: the branch, an active one of the company, shared until the commit.
        val branch = dimensions.find(DimensionKind.BRANCH, listOf(command.branchId), forShare = true)[command.branchId]
        val branchError =
            when {
                branch == null -> FieldErrorCode.REFERENCE_NOT_FOUND
                !branch.active -> FieldErrorCode.REFERENCE_INACTIVE
                else -> null
            }
        if (branchError != null) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(BRANCH_ID, branchError)))
        }
        checkNotNull(branch)
        // E7 (BR-POS-010, slice 15b): the terminal locked FOR NO KEY UPDATE after the branch, so a deactivation or another opening
        // on it waits; one of the company, active and of the branch.
        val terminal =
            terminals.lock(command.terminalId) ?: throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(TERMINAL_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
            )
        when {
            terminal.status != CashTerminalStatus.ACTIVA -> throw terminalUnavailable("INACTIVE")
            terminal.branchId != command.branchId -> throw terminalUnavailable("OTHER_BRANCH")
        }
        lockCashierBranch(session.userId, command.branchId)
        openOf(session.userId, command.branchId)?.let { throw alreadyOpen(it) } // E3
        terminal.sessionId?.let { throw terminalBusy(terminal.code, checkNotNull(terminal.sessionNumber)) } // E8
        val now = clock.instant()
        val today = BusinessDate.today(clock)
        val number = numbers.next(SERIES, today.year)
        val id = UuidV7.generate(now)
        // E3 when two openings of the cashier at the branch run at once (on two terminals): the unique open index makes the second
        // wait for the first and insert nothing; the first's session is then read, committed, and the refusal rolls the number back.
        // Two openings on one terminal wait on its lock instead (E8 above).
        val inserted =
            jdbc
                .sql(
                    "INSERT INTO cash_session (id, tenant_id, number, branch_id, terminal_id, cashier_id, opening_date, opened_at, " +
                        "opening_float, created_at, created_by, updated_at, updated_by) " +
                        "VALUES (:id, :tenant, :number, :branch, :terminal, :user, :date, :now, :float, :now, :user, :now, :user) " +
                        "ON CONFLICT (tenant_id, cashier_id, branch_id) WHERE status = 'ABIERTA' DO NOTHING",
                ).param("id", id)
                .param("terminal", command.terminalId)
                .param("tenant", TenantContext.require())
                .param("number", number)
                .param("branch", command.branchId)
                .param("user", session.userId)
                .param("date", today)
                .param("now", now.toSqlTimestamp())
                .param("float", command.openingFloat)
                .update()
        if (inserted == 0) throw alreadyOpen(checkNotNull(openOf(session.userId, command.branchId)) { "the conflict is an open session" })
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_session.open",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf("number" to number, "branch" to branch.code, "terminal" to terminal.code, "openingFloat" to command.openingFloat),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)), session)
    }

    // ---- UC-POS-004 ---------------------------------------------------------------------------------------------------------------

    /** UC-POS-004 steps 4 to 7, in the transaction of the idempotent request. */
    @Transactional
    fun deposit(
        id: UUID,
        command: DepositCommand,
        session: CurrentSession,
    ): CashSessionResponse {
        val row = depositable(id, session) // E4, E5, A3: the session locked FOR NO KEY UPDATE
        // E3 (BR-POS-002), read after the lock: an open session's document cash (the expected cash without the float, M1 (a) of the
        // fix round); a closed one's remainder to deposit (A3, 2026-11-26).
        val available =
            if (row.status == CashSessionStatus.ABIERTA) {
                sessions.totals(id).available()
            } else {
                sessions.toDepositOf(listOf(id))[id] ?: 0
            }
        if (command.amount > available) {
            throw ApiException(PosErrorCode.POS_DEPOSIT_ABOVE_EXPECTED, mapOf("available" to available, "amount" to command.amount))
        }
        // Step 5, E6 (BR-POS-002, BR-POS-015): the bank account it names, then locked FOR SHARE and checked again under it; since slice
        // 14e it is not marked (the deposit posts to transit; its confirmation marks the bank it credits, BR-TRE-008).
        val bank = bankAccounts.find(listOf(command.bankAccountId))[command.bankAccountId]
        val bankError =
            when {
                bank == null -> FieldErrorCode.REFERENCE_NOT_FOUND
                bank.currency != CURRENCY -> FieldErrorCode.REFERENCE_NOT_ALLOWED
                !bank.active -> FieldErrorCode.REFERENCE_INACTIVE
                else -> null
            }
        if (bankError != null) throw bankRefused(bankError)
        checkNotNull(bank)
        val locked = bankAccounts.find(listOf(bank.id), forShare = true)[bank.id]
        if (locked == null || !locked.active) throw bankRefused(FieldErrorCode.REFERENCE_INACTIVE)
        val cash = roleAccount(ROLE_CASH) // E7
        val transit = roleAccount(ROLE_CASH_IN_TRANSIT) // E7 (BR-POS-015)

        // Step 6: the entry, dated today in Guatemala, both lines with the session's branch and no other dimension (BR-DIM-002).
        val now = clock.instant()
        val today = BusinessDate.today(clock)
        val depositId = UuidV7.generate(now)
        // Since slice 14b (BR-TRE-018): the slip once per bank account among the live deposits of every kind.
        bankReferences.claim(
            bank.id,
            VoucherKind.DEPOSITO,
            command.slipReference,
            DocumentRef(DocumentType.CASH_DEPOSIT, depositId),
            session.userId,
        )
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.CASH_DEPOSIT, depositId),
                    purpose = PostingPurpose.MAIN,
                    type = TYPE_IN,
                    date = today,
                    concept = "Depósito de caja ${row.number} · ${bank.name}".take(MAX_CONCEPT),
                    reference = command.slipReference,
                    lines =
                        listOf(
                            PostingLine(
                                accountId = transit,
                                debit = command.amount,
                                credit = 0,
                                description = "Boleta ${command.slipReference} en tránsito a ${bank.name}".take(MAX_CONCEPT),
                                branchId = row.branchId,
                            ),
                            PostingLine(
                                accountId = cash,
                                debit = 0,
                                credit = command.amount,
                                description = "Efectivo de caja ${row.number}",
                                branchId = row.branchId,
                            ),
                        ),
                    actor = session.userId,
                ),
            )

        // Step 7: the deposit (its insert check locks the session again and checks the amount once more), the audit event.
        jdbc
            .sql(
                "INSERT INTO cash_deposit (id, tenant_id, cash_session_id, bank_account_id, debit_account_id, credit_account_id, " +
                    "deposit_date, amount, slip_reference, entry_id, created_at, created_by, updated_at, updated_by) VALUES (:id, " +
                    ":tenant, :session, :bank, :debit, :credit, :date, :amount, :slip, :entry, :now, :user, :now, :user)",
            ).param("id", depositId)
            .param("tenant", TenantContext.require())
            .param("session", id)
            .param("bank", bank.id)
            .param("debit", transit)
            .param("credit", cash)
            .param("date", today)
            .param("amount", command.amount)
            .param("slip", command.slipReference)
            .param("entry", entry.id)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_deposit.record",
                entityType = DEPOSIT_ENTITY,
                entityId = depositId,
                after =
                    mapOf(
                        "session" to row.number,
                        "status" to CashDepositStatus.EN_TRANSITO.name,
                        "bankAccount" to bank.name,
                        "amount" to command.amount,
                        "slipReference" to command.slipReference,
                        "entry" to entry.number,
                    ),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)), session)
    }

    // ---- UC-POS-005 ---------------------------------------------------------------------------------------------------------------

    /** UC-POS-005 steps 4 to 6, in the transaction of the idempotent request. */
    @Transactional
    fun close(
        id: UUID,
        expectedVersion: Long,
        command: CloseCommand,
        session: CurrentSession,
    ): CashSessionResponse {
        val row = closable(id, session) // E4, E7, A5: the session locked FOR NO KEY UPDATE
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E8
        // Step 4: its documents, read after the lock (every writer of a counted document holds it FOR SHARE).
        val totals = sessions.totals(id)
        if (totals.pending > 0) throw ApiException(PosErrorCode.POS_SALES_PENDING_CERTIFICATION, mapOf("count" to totals.pending)) // E5
        val expected = totals.expected(row.openingFloat)
        if (expected != command.expectedCash) throw ApiException(PosErrorCode.POS_EXPECTED_CHANGED, mapOf("expected" to expected)) // E3
        val difference = command.countedCash - expected
        if (difference != 0L && command.notes == null) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(NOTES, FieldErrorCode.REQUIRED))) // E2
        }
        val now = clock.instant()
        val today = BusinessDate.today(clock)
        // BR-POS-007: the company's limit, its row shared until the commit; above it the close waits for review (A6).
        val limit = settings.limitShared()
        val review = Math.abs(difference) > limit
        val dims = CloseDimensions(command.costCenterId, command.businessLineId, command.projectId)

        // Step 5 (BR-POS-006): with a difference within the limit, the two roles (E6), the close's dimensions (E9) and the entry. A6:
        // above it, the dimensions checked and the period of today held shared, so it cannot close while the session waits.
        val entry =
            when {
                difference == 0L -> null
                review -> {
                    checkDimensions(dims)
                    postings.checkPeriod(today)
                    null
                }
                else -> postDifference(row, difference, today, dims, session.userId, ShortageBearer.COMPANY)
            }
        val withDimensions = difference != 0L
        val status = if (review) CashSessionStatus.EN_REVISION else CashSessionStatus.CERRADA
        // BR-POS-013 (D4): a shortage that posts at the close, within the limit, is the company's; one in review waits for the reviewer.
        val bearer = if (difference < 0 && !review) ShortageBearer.COMPANY else null

        // Step 6: the frozen figures, the count, who and when (the guard checks the totals against the documents once more).
        val updated =
            jdbc
                .sql(
                    "UPDATE cash_session SET status = :status, cash_sales = :cashSales, cash_receipts = :cashReceipts, " +
                        "card_sales = :cardSales, deposits = :deposits, expected_cash = :expected, counted_cash = :counted, " +
                        "difference = :difference, close_notes = :notes, closed_at = :now, closed_by = :user, close_date = :today, " +
                        "close_cost_center_id = :costCenter, close_business_line_id = :businessLine, close_project_id = :project, " +
                        "close_entry_id = :entry, shortage_bearer = :bearer, shortage_repayments = :repayments, " +
                        "note_refunds = :refunds, updated_at = :now, " +
                        "updated_by = :user, " +
                        "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'ABIERTA'",
                ).param("status", status.name)
                .param("bearer", bearer?.name)
                .param("cashSales", totals.cashSales)
                .param("cashReceipts", totals.cashReceipts)
                .param("repayments", totals.shortageRepayments)
                .param("refunds", totals.noteRefunds)
                .param("cardSales", totals.cardSales)
                .param("deposits", totals.deposits)
                .param("expected", expected)
                .param("counted", command.countedCash)
                .param("difference", difference)
                .param("notes", command.notes)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("today", today)
                .param("costCenter", if (withDimensions) command.costCenterId else null)
                .param("businessLine", if (withDimensions) command.businessLineId else null)
                .param("project", if (withDimensions) command.projectId else null)
                .param("entry", entry?.id)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the session was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_session.close",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to status.name,
                        "openingFloat" to row.openingFloat,
                        "cashSales" to totals.cashSales,
                        "cashReceipts" to totals.cashReceipts,
                        "shortageRepayments" to totals.shortageRepayments,
                        "noteRefunds" to totals.noteRefunds,
                        "cardSales" to totals.cardSales,
                        "deposits" to totals.deposits,
                        "expectedCash" to expected,
                        "countedCash" to command.countedCash,
                        "difference" to difference,
                        "limit" to limit,
                        "notes" to command.notes,
                        "shortageBearer" to bearer?.name,
                        "entry" to entry?.number,
                    ),
                // BR-AUD-002: a cash-session difference is critical.
                severity = if (difference != 0L) AuditSeverity.CRITICAL else AuditSeverity.INFO,
            ),
        )
        return detail(checkNotNull(find(id, lock = false)), session)
    }

    // ---- UC-POS-007 ---------------------------------------------------------------------------------------------------------------

    /** UC-POS-007 steps 4 and 5, in the transaction of the idempotent request. */
    @Transactional
    fun review(
        id: UUID,
        expectedVersion: Long,
        command: ReviewCommand,
        session: CurrentSession,
    ): CashSessionResponse {
        val everyone = PosPermissions.CASH_READ in session.permissions
        // E2: the session locked first, seen only by who reads every session or by its own cashier.
        val row = find(id, lock = true)?.takeIf { everyone || it.cashierId == session.userId } ?: throw notFound()
        if (row.status != CashSessionStatus.EN_REVISION) { // E3
            throw ApiException(PosErrorCode.POS_SESSION_NOT_IN_REVIEW, mapOf("status" to row.status.name))
        }
        // E4 (BR-POS-007, BR-POS-008): neither who opened it nor who counted it, the administrator included.
        if (row.cashierId == session.userId) throw ApiException(PosErrorCode.POS_REVIEW_SAME_PERSON, mapOf("role" to "CASHIER"))
        if (row.closedBy == session.userId) throw ApiException(PosErrorCode.POS_REVIEW_SAME_PERSON, mapOf("role" to "COUNTER"))
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E5
        // UC-POS-007 E10 (BR-POS-001, BR-POS-010; D1, slice 15b): a rejection reopens the session on its terminal at its branch, which another
        // session may have taken while it waited: its terminal locked after it (the order of an opening's), then the cashier's.
        if (command.decision == ReviewDecision.REJECT) refuseReopen(row)
        val now = clock.instant()
        val difference = checkNotNull(row.difference) { "a session in review was counted" }
        // E8 (BR-POS-013, slice 15b stage 4): a confirmed shortage names who bears it; an overage names none (a rejection's is the
        // controller's). The sign is the count's, known only now.
        val bearer = if (command.decision == ReviewDecision.CONFIRM && difference < 0) command.bearer else null
        if (command.decision == ReviewDecision.CONFIRM) {
            val error =
                when {
                    difference < 0 && command.bearer == null -> FieldError(BEARER, FieldErrorCode.REQUIRED)
                    difference > 0 && command.bearer != null ->
                        FieldError(BEARER, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to emptyList<String>()))
                    else -> null
                }
            if (error != null) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(error))
        }
        val entry =
            if (command.decision == ReviewDecision.CONFIRM) {
                // Step 5: posted as the close posts, dated the count's date (its period held open by the count, BR-PER-005).
                val dims = CloseDimensions(row.closeCostCenterId, row.closeBusinessLineId, row.closeProjectId)
                postDifference(row, difference, checkNotNull(row.closeDate), dims, session.userId, bearer, checkValues = false)
            } else {
                null
            }
        val statement =
            if (entry != null) {
                jdbc
                    .sql(
                        "UPDATE cash_session SET status = 'CERRADA', close_entry_id = :entry, reviewed_by = :user, reviewed_at = :now, " +
                            "review_reason = :reason, shortage_bearer = :bearer, updated_at = :now, updated_by = :user, " +
                            "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'EN_REVISION'",
                    ).param("entry", entry.id)
                    .param("bearer", bearer?.name)
            } else {
                // A rejection discards the count: the session is open again, to be counted anew (BR-POS-007).
                jdbc
                    .sql(
                        "UPDATE cash_session SET status = 'ABIERTA', cash_sales = NULL, cash_receipts = NULL, shortage_repayments = 0, " +
                            "note_refunds = 0, " +
                            "card_sales = NULL, " +
                            "deposits = NULL, expected_cash = NULL, counted_cash = NULL, difference = NULL, close_notes = NULL, " +
                            "closed_at = NULL, closed_by = NULL, close_date = NULL, close_cost_center_id = NULL, " +
                            "close_business_line_id = NULL, close_project_id = NULL, updated_at = :now, updated_by = :user, " +
                            "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'EN_REVISION'",
                    )
            }.param("user", session.userId)
                .param("now", now.toSqlTimestamp())
                .param("reason", command.reason)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", row.version)
        val updated = statement.update()
        check(updated == 1) { "the session was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_session.review",
                entityType = ENTITY,
                entityId = id,
                before =
                    mapOf(
                        "number" to row.number,
                        "status" to row.status.name,
                        "expectedCash" to row.expectedCash,
                        "countedCash" to row.countedCash,
                        "difference" to difference,
                        "closedBy" to row.closedBy?.toString(),
                    ),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to (if (entry != null) CashSessionStatus.CERRADA else CashSessionStatus.ABIERTA).name,
                        "decision" to command.decision.name,
                        "reason" to command.reason,
                        "shortageBearer" to bearer?.name,
                        "entry" to entry?.number,
                    ),
                // BR-AUD-002: a cash-session difference is critical, confirmed or discarded.
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return detail(checkNotNull(find(id, lock = false)), session)
    }

    // ---- UC-POS-006 ---------------------------------------------------------------------------------------------------------------

    /** UC-POS-006 step 4. */
    @Transactional
    fun voidDeposit(
        id: UUID,
        depositId: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): CashSessionResponse {
        val everyone = PosPermissions.CASH_READ in session.permissions
        // E2: the session locked first, seen only by who reads every session or by its own cashier.
        val row = find(id, lock = true)?.takeIf { everyone || it.cashierId == session.userId } ?: throw notFound()
        if (row.status == CashSessionStatus.EN_REVISION) throw notOpen(row) // E5
        val deposit = deposits(id, depositId = depositId, lock = true).singleOrNull() ?: throw notFound() // E2
        // E5, A3 (2026-11-26): on a closed session only a deposit made after its close; one before it is in the frozen figures.
        if (row.status == CashSessionStatus.CERRADA && !deposit.afterClose) throw notOpen(row)
        refuseVoidByAuthor(DocumentType.CASH_DEPOSIT, deposit.createdBy, session.userId) // E4, BR-APR-007
        // E6; since slice 14e (BR-POS-015) a confirmed deposit is not voided: its confirmation is voided first (UC-POS-022).
        if (deposit.status == CashDepositStatus.CONFIRMADO) throw ApiException(PosErrorCode.POS_DEPOSIT_CONFIRMED)
        if (deposit.status != CashDepositStatus.PENDIENTE_CONCILIACION && deposit.status != CashDepositStatus.EN_TRANSITO) {
            throw ApiException(PosErrorCode.POS_DEPOSIT_STATUS_INVALID, mapOf("status" to deposit.status.name)) // E6
        }
        if (deposit.version != expectedVersion) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to deposit.version)) // E7
        }
        // E11 (10a-2, BR-POS-009): a deposit with live corrections is not voided, read under the deposit's lock, which every writer of
        // its corrections takes too; its corrections are voided first (UC-POS-011).
        liveCorrections(depositId).takeIf { it > 0 }?.let {
            throw ApiException(PosErrorCode.POS_DEPOSIT_HAS_CORRECTIONS, mapOf("count" to it))
        }
        val voided = postings.voidFor(DocumentRef(DocumentType.CASH_DEPOSIT, depositId), reason, session.userId) // E8
        check(voided.size == 1) { "a pending deposit has exactly one live entry (the database checks it at commit)" }
        bankReferences.release(DocumentRef(DocumentType.CASH_DEPOSIT, depositId), session.userId) // BR-TRE-018
        val now = clock.instant()
        val updated =
            jdbc
                .sql(
                    "UPDATE cash_deposit SET status = 'ANULADO', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version " +
                        "AND status IN ('PENDIENTE_CONCILIACION', 'EN_TRANSITO')",
                ).param("reason", reason)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", depositId)
                .param("version", deposit.version)
                .update()
        check(updated == 1) { "the deposit was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_deposit.void",
                entityType = DEPOSIT_ENTITY,
                entityId = depositId,
                before =
                    mapOf(
                        "session" to row.number,
                        "status" to deposit.status.name,
                        "amount" to deposit.amount,
                        "slipReference" to deposit.slipReference,
                        "entry" to voided.single().number,
                    ),
                after =
                    mapOf(
                        "session" to row.number,
                        "status" to CashDepositStatus.ANULADO.name,
                        "amount" to deposit.amount,
                        "slipReference" to deposit.slipReference,
                        "reason" to reason,
                        "reversal" to voided.single().reversalNumber,
                    ),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)), session)
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /** The session's answer (UC-POS-002's shape) for a write of another class of this package (UC-POS-010, UC-POS-011). */
    internal fun detailOf(
        id: UUID,
        session: CurrentSession,
    ): CashSessionResponse = detail(checkNotNull(find(id, lock = false)), session)

    /** BR-POS-009: the number of the deposit's live (REGISTRADA) corrections, through cash_deposit_correction_deposit_idx. */
    internal fun liveCorrections(depositId: UUID): Int =
        jdbc
            .sql(
                "SELECT count(*) FROM cash_deposit_correction WHERE tenant_id = :tenant AND cash_deposit_id = :deposit " +
                    "AND status = 'REGISTRADA'",
            ).param("tenant", TenantContext.require())
            .param("deposit", depositId)
            .query(Int::class.java)
            .single()

    /** "Who sees a session": true for `cash.read` (every session), false for `cash.operate` alone (one's own); 403 for neither. */
    private fun readsEvery(session: CurrentSession): Boolean =
        when {
            PosPermissions.CASH_READ in session.permissions -> true
            PosPermissions.CASH_OPERATE in session.permissions -> false
            else -> throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PosPermissions.CASH_READ)) // E1
        }

    /**
     * UC-POS-004 step 4: an open session of the caller, or, A3 (2026-11-26), a closed session of anyone the caller may see with
     * `cash.read` or of their own; locked `FOR NO KEY UPDATE`. Another person's open session is E4 (`403` for `cash.read`, else `404`);
     * one in review E5.
     */
    private fun depositable(
        id: UUID,
        session: CurrentSession,
    ): Row {
        val row = find(id, lock = true) ?: throw notFound()
        val own = row.cashierId == session.userId
        if (!own && PosPermissions.CASH_READ !in session.permissions) throw notFound()
        if (row.status == CashSessionStatus.EN_REVISION) throw notOpen(row)
        if (row.status == CashSessionStatus.ABIERTA && !own) {
            throw ApiException(PosErrorCode.POS_SESSION_NOT_OWN, mapOf("cashier" to actors.namesOf(setOf(row.cashierId))[row.cashierId]))
        }
        return row
    }

    /**
     * UC-POS-005 step 4: the session locked `FOR NO KEY UPDATE`, the caller's own and `ABIERTA` (E4, E7); but a holder of `cash.read` closes another person's session whose cashier can no longer close
     * it, an inactive user or one without `cash.operate` now (A5, BR-POS-008); while the cashier can, E4 as for a deposit.
     */
    private fun closable(
        id: UUID,
        session: CurrentSession,
    ): Row {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.cashierId != session.userId) {
            if (PosPermissions.CASH_READ !in session.permissions) throw notFound()
            if (grants.holds(row.cashierId, PosPermissions.CASH_OPERATE)) {
                throw ApiException(
                    PosErrorCode.POS_SESSION_NOT_OWN,
                    mapOf("cashier" to actors.namesOf(setOf(row.cashierId))[row.cashierId]),
                )
            }
        }
        if (row.status != CashSessionStatus.ABIERTA) throw notOpen(row)
        return row
    }

    /** The close's cost centre, business line and project (UC-POS-005 E9), or the count's at a review's confirmation. */
    private class CloseDimensions(
        val costCenterId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
    )

    /** UC-POS-005 E9: each named dimension an active value of the company, shared until the commit. */
    private fun checkDimensions(dims: CloseDimensions) {
        val wanted =
            listOfNotNull(
                dims.costCenterId?.let { DimensionKind.COST_CENTER to it },
                dims.businessLineId?.let { DimensionKind.BUSINESS_LINE to it },
                dims.projectId?.let { DimensionKind.PROJECT to it },
            )
        val values = dimensions.findAll(wanted.associate { (kind, value) -> kind to listOf(value) }, forShare = true)
        val errors =
            wanted.mapNotNull { (kind, value) ->
                val found = values[kind]?.get(value)
                when {
                    found == null -> FieldError(DIMENSION_FIELD.getValue(kind), FieldErrorCode.REFERENCE_NOT_FOUND)
                    !found.active -> FieldError(DIMENSION_FIELD.getValue(kind), FieldErrorCode.REFERENCE_INACTIVE)
                    else -> null
                }
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    /**
     * BR-POS-006: the difference's entry, by a close within the limit (dated today) or a review's confirmation (dated the count's
     * date, UC-POS-007): the two roles (E6), the dimensions (E9) and the posting, line 1 the cash account, line 2 the difference
     * account, both with the session's branch and the dimensions, nothing filled in (BR-DIM-002).
     */
    private fun postDifference(
        row: Row,
        difference: Long,
        date: LocalDate,
        dims: CloseDimensions,
        actor: UUID,
        bearer: ShortageBearer?,
        checkValues: Boolean = true,
    ): com.bbacore.ledger.api.PostedEntry {
        val cash = roleAccount(ROLE_CASH)
        // BR-POS-013 (slice 15b stage 4): line 2's role by the sign and, for a shortage, its bearer; only that role is read (E6).
        val differenceAccount =
            roleAccount(
                when {
                    difference > 0 -> ROLE_CASH_OVERAGE
                    bearer == ShortageBearer.CASHIER -> ROLE_CASH_SHORTAGE_RECEIVABLE
                    else -> ROLE_CASH_DIFFERENCE
                },
            )
        // A close checks the values it names (E9's field codes); a review names none, so the ledger's posting answers for the count's
        // (UC-POS-007 E7: JRN_LINE_DIMENSION_INACTIVE for one deactivated since the count).
        if (checkValues) checkDimensions(dims)
        val amount = Math.abs(difference)
        val shortage = difference < 0
        val cashierName = actors.namesOf(setOf(row.cashierId))[row.cashierId]

        fun line(
            account: UUID,
            debit: Long,
            credit: Long,
            description: String,
        ) = PostingLine(
            accountId = account,
            debit = debit,
            credit = credit,
            description = description,
            branchId = row.branchId,
            costCenterId = dims.costCenterId,
            businessLineId = dims.businessLineId,
            projectId = dims.projectId,
        )
        val word = if (shortage) "Faltante" else "Sobrante"
        return postings.post(
            PostingCommand(
                document = DocumentRef(DocumentType.CASH_SESSION, row.id),
                purpose = PostingPurpose.MAIN,
                type = if (shortage) TYPE_EG else TYPE_IN,
                date = date,
                concept = "$word de caja ${row.number} · ${cashierName ?: ""}".trimEnd(' ', '·').take(MAX_CONCEPT),
                reference = row.number,
                lines =
                    if (shortage) {
                        listOf(line(cash, 0, amount, "$word de caja"), line(differenceAccount, amount, 0, "$word de caja"))
                    } else {
                        listOf(line(cash, amount, 0, "$word de caja"), line(differenceAccount, 0, amount, "$word de caja"))
                    },
                actor = actor,
            ),
        )
    }

    private fun notOpen(row: Row) = ApiException(PosErrorCode.POS_SESSION_NOT_OPEN, mapOf("status" to row.status.name))

    private fun terminalUnavailable(reason: String) = ApiException(PosErrorCode.POS_TERMINAL_UNAVAILABLE, mapOf("reason" to reason))

    private fun terminalBusy(
        code: String,
        session: String,
    ) = ApiException(PosErrorCode.POS_TERMINAL_BUSY, mapOf("terminal" to code, "session" to session))

    /**
     * UC-POS-007 E8: a rejection would reopen [row] while another ABIERTA session holds its terminal (`POS_TERMINAL_BUSY`) or its
     * cashier holds another ABIERTA session at its branch (`POS_SESSION_ALREADY_OPEN`, BR-POS-001 as revised by D1). The terminal is
     * locked `FOR NO KEY UPDATE`; a session opened before slice 15b has none and meets only the second check.
     */
    private fun refuseReopen(row: Row) {
        row.terminalId?.let { terminals.lock(it) }?.let { t ->
            if (t.sessionId != null && t.sessionId != row.id) throw terminalBusy(t.code, checkNotNull(t.sessionNumber))
        }
        lockCashierBranch(row.cashierId, row.branchId)
        openOf(row.cashierId, row.branchId)?.takeIf { it.id != row.id }?.let { throw alreadyOpen(it) }
    }

    /**
     * BR-POS-001 (D1, slice 15b): a transaction-level advisory lock per company, cashier and branch, taken after the terminal by an
     * opening and by a review's rejection, the two writes that make a session ABIERTA. Since a session in review no longer holds
     * `cash_session_open_key`, a rejection and an opening of the same cashier at the branch on another terminal would otherwise both
     * pass their checks and one fail on the index at its write; serialised here, the second reads the first's session and answers
     * `POS_SESSION_ALREADY_OPEN`.
     */
    private fun lockCashierBranch(
        cashier: UUID,
        branch: UUID,
    ) {
        jdbc
            .sql(
                "SELECT pg_advisory_xact_lock(hashtextextended('sales.cash-open:' || CAST(:tenant AS text) || ':' || " +
                    "CAST(:cashier AS text) || ':' || CAST(:branch AS text), 0))",
            ).param("tenant", TenantContext.require())
            .param("cashier", cashier)
            .param("branch", branch)
            .query { _, _ -> 1 }
            .single()
    }

    private fun alreadyOpen(open: OpenRef) =
        ApiException(
            PosErrorCode.POS_SESSION_ALREADY_OPEN,
            mapOf("session" to open.number, "sessionId" to open.id.toString(), "status" to open.status),
        )

    /** The caller's session at a branch that is open or in review, as UC-POS-003 E3 names it. */
    private class OpenRef(
        val id: UUID,
        val number: String,
        val status: String,
    )

    private fun bankRefused(code: FieldErrorCode) =
        ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(BANK_ACCOUNT_ID, code)))

    private fun roleAccount(role: String): UUID =
        systemAccounts.accountFor(role) ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to role))

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    /**
     * The caller's ABIERTA session at [branch] (BR-POS-001 as revised by D1, slice 15b: a session waiting for review no longer
     * counts), read without a lock (the pre-check of an opening and of a review's rejection; the unique index decides).
     */
    private fun openOf(
        cashier: UUID,
        branch: UUID,
    ): OpenRef? =
        jdbc
            .sql(
                "SELECT id, number, status FROM cash_session WHERE tenant_id = :tenant AND cashier_id = :cashier " +
                    "AND branch_id = :branch AND status = 'ABIERTA'",
            ).param("tenant", TenantContext.require())
            .param("cashier", cashier)
            .param("branch", branch)
            .query { rs, _ -> OpenRef(rs.getObject("id", UUID::class.java), rs.getString("number"), rs.getString("status")) }
            .optional()
            .orElse(null)

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM cash_session WHERE tenant_id = :tenant AND id = :id" + if (lock) " FOR NO KEY UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    /** The deposits of the session [sessionId] in order, or only [depositId] of it (locked when [lock]). */
    private fun deposits(
        sessionId: UUID,
        depositId: UUID? = null,
        lock: Boolean = false,
    ): List<DepositRow> =
        jdbc
            .sql(
                "SELECT id, bank_account_id, deposit_date, amount, slip_reference, status, entry_id, void_reason, voided_at, voided_by, " +
                    "after_close, in_transit, version, created_at, created_by FROM cash_deposit " +
                    "WHERE tenant_id = :tenant AND cash_session_id = :session" +
                    (if (depositId != null) " AND id = :deposit" else "") + " ORDER BY created_at, id" +
                    if (lock) " FOR NO KEY UPDATE" else "",
            ).params(
                mapOf("tenant" to TenantContext.require(), "session" to sessionId) +
                    (depositId?.let { mapOf("deposit" to it) } ?: emptyMap()),
            ).query { rs, _ ->
                DepositRow(
                    id = rs.getObject("id", UUID::class.java),
                    bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
                    depositDate = rs.getObject("deposit_date", LocalDate::class.java),
                    amount = rs.getLong("amount"),
                    slipReference = rs.getString("slip_reference"),
                    status = CashDepositStatus.valueOf(rs.getString("status")),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    voidReason = rs.getString("void_reason"),
                    voidedAt = rs.instantOrNull("voided_at"),
                    voidedBy = rs.getObject("voided_by", UUID::class.java),
                    afterClose = rs.getBoolean("after_close"),
                    inTransit = rs.getBoolean("in_transit"),
                    version = rs.getLong("version"),
                    createdAt = checkNotNull(rs.instantOrNull("created_at")),
                    createdBy = rs.getObject("created_by", UUID::class.java),
                )
            }.list()

    /** UC-POS-002 (and the answer of every write): the session with what it counted, its deposits and the accounts to deposit to. */
    private fun detail(
        row: Row,
        session: CurrentSession,
    ): CashSessionResponse {
        val tenant = TenantContext.require()
        val own = row.cashierId == session.userId
        val closedAt = row.closedAt

        fun after(voidedAt: Instant?) = closedAt != null && voidedAt != null && voidedAt.isAfter(closedAt)
        // L5 (fix round): the sales for who reads sales, as the receipts for receipt.read; the figures are in every answer.
        val sales =
            if (SalPermissions.SALE_READ !in session.permissions) {
                null
            } else {
                jdbc
                    .sql(
                        "SELECT id, number, created_at, receiver_name, received_in, total, cash_tendered, cash_amount, card_amount, " +
                            "status, fel_status, voided_at " +
                            "FROM sale WHERE tenant_id = :tenant AND cash_session_id = :session ORDER BY created_at, id",
                    ).param("tenant", tenant)
                    .param("session", row.id)
                    .query { rs, _ ->
                        val voidedAt = rs.instantOrNull("voided_at")
                        CashSessionSale(
                            id = rs.getObject("id", UUID::class.java),
                            number = rs.getString("number"),
                            createdAt = checkNotNull(rs.instantOrNull("created_at")),
                            receiverName = rs.getString("receiver_name"),
                            receivedIn = rs.getString("received_in") ?: RECEIVED_CREDIT,
                            total = rs.getLong("total"),
                            cashTendered = rs.getObject("cash_tendered", java.lang.Long::class.java)?.toLong(),
                            cashAmount = rs.getObject("cash_amount", java.lang.Long::class.java)?.toLong(),
                            cardAmount = rs.getObject("card_amount", java.lang.Long::class.java)?.toLong(),
                            status = SaleStatus.valueOf(rs.getString("status")),
                            felStatus = FelStatus.valueOf(rs.getString("fel_status")),
                            voidedAt = voidedAt,
                            voidedAfterClose = after(voidedAt),
                        )
                    }.list()
            }
        // The receipts for who handles the money (receipt.read), as a sale's receipts (UC-SAL-002); the figure is in every answer.
        val receipts =
            if (SalPermissions.RECEIPT_READ !in session.permissions) {
                null
            } else {
                val stored =
                    jdbc
                        .sql(
                            "SELECT id, number, created_at, customer_id, amount, status, voided_at FROM receipt " +
                                "WHERE tenant_id = :tenant AND cash_session_id = :session ORDER BY created_at, id",
                        ).param("tenant", tenant)
                        .param("session", row.id)
                        .query { rs, _ -> rs.getObject("customer_id", UUID::class.java) to rs.toReceipt() }
                        .list()
                val found = customers.find(stored.map { it.first }.distinct())
                stored.map { (customer, r) ->
                    val ref = found.getValue(customer)
                    CashSessionReceipt(
                        id = r.id,
                        number = r.number,
                        createdAt = r.createdAt,
                        customer = CashCustomerRef(ref.id, ref.code, ref.legalName),
                        amount = r.amount,
                        status = r.status,
                        voidedAt = r.voidedAt,
                        voidedAfterClose = after(r.voidedAt),
                    )
                }
            }
        val deposits = deposits(row.id)
        // 10a-2 (UC-POS-010): each deposit's corrections, newest first; bank detail only for bank.read (UC-POS-002 A4).
        val corrections = corrections(deposits.map { it.id })
        val bankRead = SalPermissions.BANK_READ in session.permissions
        // Slice 14e (UC-POS-002 as revised, BR-POS-015): each deposit's confirmations, newest first, shown as UC-POS-023 shows them.
        val confirmed = confirmations.of(deposits.map { it.id }, session)
        val today = BusinessDate.today(clock)
        val namesBanks = bankRead || own
        val banks = bankAccounts.find(if (namesBanks) deposits.map { it.bankAccountId } else emptyList())
        // A correction's other bank account only for bank.read (security review L1): never looked up in the deposits' map, which
        // also serves the session's cashier.
        val targetBanks = if (bankRead) bankAccounts.find(corrections.mapNotNull { it.targetBankAccountId }) else emptyMap()
        val lines = if (bankRead) statementPostings.lines(corrections.mapNotNull { it.statementLineId }) else emptyMap()
        val entries = postings.states(deposits.map { it.entryId } + corrections.map { it.entryId })
        // BR-POS-002 as revised (10a): whether the bank reconciliation matched each deposit, and in which month; 10a-2 each correction.
        val reconciled = reconciliations.matches(deposits.map { it.entryId } + corrections.map { it.entryId })
        val people =
            actors.namesOf(
                (deposits.mapNotNull { it.voidedBy } + corrections.map { it.createdBy } + corrections.mapNotNull { it.voidedBy }).toSet(),
            )
        val byDeposit = corrections.groupBy { it.depositId }

        fun reconciliationOf(entryId: UUID) =
            reconciled[entryId]?.let { CashDepositReconciliation(it.year, it.month, CashReconciliationStatus.valueOf(it.statementStatus)) }
        val base = responses(listOf(row)).single()
        return base.copy(
            // BR-POS-008: whether a supervisor may close it, for who reads every session.
            cashierOrphaned =
                if (PosPermissions.CASH_READ in session.permissions) !grants.holds(row.cashierId, PosPermissions.CASH_OPERATE) else null,
            sales = sales,
            receipts = receipts,
            cashDeposits =
                deposits.map { d ->
                    val entry = checkNotNull(entries[d.entryId]) { "a deposit's entry exists (a foreign key)" }
                    CashSessionDeposit(
                        id = d.id,
                        version = d.version,
                        depositDate = d.depositDate,
                        bankAccount = banks[d.bankAccountId]?.let { CashBankAccountRef(it.id, it.name, it.bankName) },
                        amount = d.amount,
                        slipReference = d.slipReference,
                        status = d.status,
                        afterClose = d.afterClose,
                        entry = CashEntryRef(entry.id, entry.number, entry.status),
                        reversal = entry.reversalId?.let { CashReversalRef(it, checkNotNull(entry.reversalNumber)) },
                        voidReason = d.voidReason,
                        voidedAt = d.voidedAt,
                        voidedBy = d.voidedBy?.let { CashPerson(it, people[it]) },
                        createdAt = d.createdAt,
                        createdBy = d.createdBy,
                        reconciliation = reconciliationOf(d.entryId),
                        inTransit = d.inTransit,
                        ageDays = DepositConfirmations.ageDays(d.status, d.depositDate, today),
                        confirmations = confirmed[d.id].orEmpty(),
                        credited = credited(d.amount, byDeposit[d.id].orEmpty()),
                        corrections =
                            byDeposit[d.id].orEmpty().map { c ->
                                val ce = checkNotNull(entries[c.entryId]) { "a correction's entry exists (a foreign key)" }
                                CashDepositCorrectionResponse(
                                    id = c.id,
                                    version = c.version,
                                    kind = c.kind,
                                    amount = c.amount,
                                    correctionDate = c.date,
                                    reason = c.reason,
                                    status = c.status,
                                    targetBankAccount =
                                        c.targetBankAccountId
                                            ?.let { targetBanks[it] }
                                            ?.let { CashBankAccountRef(it.id, it.name, it.bankName) },
                                    entry = CashEntryRef(ce.id, ce.number, ce.status),
                                    reversal = ce.reversalId?.let { CashReversalRef(it, checkNotNull(ce.reversalNumber)) },
                                    statementLine =
                                        c.statementLineId?.let { lines[it] }?.let {
                                            CorrectionLineRef(
                                                it.statementId,
                                                it.year,
                                                it.month,
                                            )
                                        },
                                    reconciliation = reconciliationOf(c.entryId),
                                    createdAt = c.createdAt,
                                    createdBy = CashPerson(c.createdBy, people[c.createdBy]),
                                    voidReason = c.voidReason,
                                    voidedAt = c.voidedAt,
                                    voidedBy = c.voidedBy?.let { CashPerson(it, people[it]) },
                                )
                            },
                    )
                },
            depositAccounts =
                if ((own && row.status == CashSessionStatus.ABIERTA) ||
                    (
                        row.status == CashSessionStatus.CERRADA &&
                            (base.toDeposit ?: 0) > 0 &&
                            (own || PosPermissions.CASH_READ in session.permissions)
                    )
                ) {
                    bankAccounts.active(CURRENCY).map { CashBankAccountRef(it.id, it.name, it.bankName) }
                } else {
                    null
                },
        )
    }

    /** A deposit's correction as stored (UC-POS-010), for the session's page. */
    internal class CorrectionRow(
        val id: UUID,
        val depositId: UUID,
        val kind: CorrectionKind,
        val amount: Long,
        val date: LocalDate,
        val reason: String,
        val status: CorrectionStatus,
        val targetBankAccountId: UUID?,
        val statementLineId: UUID?,
        val entryId: UUID,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
    )

    /** The corrections of [depositIds], each deposit's newest first (cash_deposit_correction_deposit_idx). */
    internal fun corrections(depositIds: Collection<UUID>): List<CorrectionRow> {
        if (depositIds.isEmpty()) return emptyList()
        return jdbc
            .sql(
                "SELECT id, cash_deposit_id, kind, amount, correction_date, reason, status, target_bank_account_id, statement_line_id, " +
                    "entry_id, void_reason, voided_at, voided_by, version, created_at, created_by FROM cash_deposit_correction " +
                    "WHERE tenant_id = :tenant AND cash_deposit_id = ANY(:ids) ORDER BY cash_deposit_id, created_at DESC, id DESC",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *depositIds.distinct().toTypedArray()))
            .query { rs, _ ->
                CorrectionRow(
                    id = rs.getObject("id", UUID::class.java),
                    depositId = rs.getObject("cash_deposit_id", UUID::class.java),
                    kind = CorrectionKind.valueOf(rs.getString("kind")),
                    amount = rs.getLong("amount"),
                    date = rs.getObject("correction_date", LocalDate::class.java),
                    reason = rs.getString("reason"),
                    status = CorrectionStatus.valueOf(rs.getString("status")),
                    targetBankAccountId = rs.getObject("target_bank_account_id", UUID::class.java),
                    statementLineId = rs.getObject("statement_line_id", UUID::class.java),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    voidReason = rs.getString("void_reason"),
                    voidedAt = rs.instantOrNull("voided_at"),
                    voidedBy = rs.getObject("voided_by", UUID::class.java),
                    version = rs.getLong("version"),
                    createdAt = checkNotNull(rs.instantOrNull("created_at")),
                    createdBy = rs.getObject("created_by", UUID::class.java),
                )
            }.list()
    }

    /** A receipt of a session, its customer named later. */
    private class StoredReceipt(
        val id: UUID,
        val number: String,
        val createdAt: Instant,
        val amount: Long,
        val status: ReceiptStatus,
        val voidedAt: Instant?,
    )

    private fun ResultSet.toReceipt() =
        StoredReceipt(
            id = getObject("id", UUID::class.java),
            number = getString("number"),
            createdAt = checkNotNull(instantOrNull("created_at")),
            amount = getLong("amount"),
            status = ReceiptStatus.valueOf(getString("status")),
            voidedAt = instantOrNull("voided_at"),
        )

    /** The answers of [rows] in their order: what they name read in one call per kind; an open row's figures computed now. */
    private fun responses(rows: List<Row>): List<CashSessionResponse> {
        if (rows.isEmpty()) return emptyList()
        val branches = dimensions.find(DimensionKind.BRANCH, rows.map { it.branchId }.distinct())
        val values =
            dimensions.findAll(
                mapOf(
                    DimensionKind.COST_CENTER to rows.mapNotNull { it.closeCostCenterId }.distinct(),
                    DimensionKind.BUSINESS_LINE to rows.mapNotNull { it.closeBusinessLineId }.distinct(),
                    DimensionKind.PROJECT to rows.mapNotNull { it.closeProjectId }.distinct(),
                ),
            )
        val entries = postings.states(rows.mapNotNull { it.closeEntryId })
        val people =
            actors.namesOf(
                (rows.map { it.cashierId } + rows.mapNotNull { it.closedBy } + rows.mapNotNull { it.reviewedBy }).toSet(),
            )
        val live = sessions.totalsOf(rows.filter { it.status == CashSessionStatus.ABIERTA }.map { it.id })
        val terminalRefs = terminals.refs(rows.mapNotNull { it.terminalId })
        val remaining = sessions.toDepositOf(rows.filter { it.status == CashSessionStatus.CERRADA }.map { it.id })

        fun value(
            kind: DimensionKind,
            id: UUID?,
        ): CashDimensionRef? = id?.let { values.getValue(kind).getValue(it) }?.let { CashDimensionRef(it.id, it.code, it.name, it.active) }
        return rows.map { row ->
            val open = row.status == CashSessionStatus.ABIERTA
            val now = if (open) live.getValue(row.id) else null
            val branch = branches.getValue(row.branchId)
            CashSessionResponse(
                id = row.id,
                number = row.number,
                status = row.status,
                branch = CashDimensionRef(branch.id, branch.code, branch.name, branch.active),
                terminal = row.terminalId?.let { terminalRefs.getValue(it) },
                cashier = CashPerson(row.cashierId, people[row.cashierId]),
                openedAt = row.openedAt,
                openingDate = row.openingDate,
                openingFloat = row.openingFloat,
                cashSales = now?.cashSales ?: checkNotNull(row.cashSales),
                cashReceipts = now?.cashReceipts ?: checkNotNull(row.cashReceipts),
                shortageRepayments = now?.shortageRepayments ?: row.shortageRepayments,
                noteRefunds = now?.noteRefunds ?: row.noteRefunds,
                cardSales = now?.cardSales ?: checkNotNull(row.cardSales),
                deposits = now?.deposits ?: checkNotNull(row.deposits),
                expectedCash = now?.expected(row.openingFloat) ?: checkNotNull(row.expectedCash),
                pendingCertification = now?.pending ?: 0,
                countedCash = row.countedCash,
                difference = row.difference,
                closeNotes = row.closeNotes,
                closedAt = row.closedAt,
                closeDate = row.closeDate,
                closedBy = row.closedBy?.let { CashPerson(it, people[it]) },
                closeCostCenter = value(DimensionKind.COST_CENTER, row.closeCostCenterId),
                closeBusinessLine = value(DimensionKind.BUSINESS_LINE, row.closeBusinessLineId),
                closeProject = value(DimensionKind.PROJECT, row.closeProjectId),
                closeEntry =
                    row.closeEntryId?.let {
                        val entry = checkNotNull(entries[it]) { "a close entry exists (a foreign key)" }
                        CashEntryRef(entry.id, entry.number, entry.status)
                    },
                toDeposit = remaining[row.id],
                reviewedBy = row.reviewedBy?.let { CashPerson(it, people[it]) },
                reviewedAt = row.reviewedAt,
                reviewReason = row.reviewReason,
                shortageBearer = row.shortageBearer,
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    private fun row(rs: ResultSet): Row {
        fun long(column: String): Long? = rs.getObject(column, java.lang.Long::class.java)?.toLong()
        return Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            status = CashSessionStatus.valueOf(rs.getString("status")),
            branchId = rs.getObject("branch_id", UUID::class.java),
            terminalId = rs.getObject("terminal_id", UUID::class.java),
            cashierId = rs.getObject("cashier_id", UUID::class.java),
            openingDate = rs.getObject("opening_date", LocalDate::class.java),
            openedAt = checkNotNull(rs.instantOrNull("opened_at")),
            openingFloat = rs.getLong("opening_float"),
            cashSales = long("cash_sales"),
            cashReceipts = long("cash_receipts"),
            shortageRepayments = rs.getLong("shortage_repayments"),
            noteRefunds = rs.getLong("note_refunds"),
            cardSales = long("card_sales"),
            deposits = long("deposits"),
            expectedCash = long("expected_cash"),
            countedCash = long("counted_cash"),
            difference = long("difference"),
            closeNotes = rs.getString("close_notes"),
            closedAt = rs.instantOrNull("closed_at"),
            closedBy = rs.getObject("closed_by", UUID::class.java),
            closeDate = rs.getObject("close_date", LocalDate::class.java),
            closeCostCenterId = rs.getObject("close_cost_center_id", UUID::class.java),
            closeBusinessLineId = rs.getObject("close_business_line_id", UUID::class.java),
            closeProjectId = rs.getObject("close_project_id", UUID::class.java),
            closeEntryId = rs.getObject("close_entry_id", UUID::class.java),
            reviewedBy = rs.getObject("reviewed_by", UUID::class.java),
            reviewedAt = rs.instantOrNull("reviewed_at"),
            reviewReason = rs.getString("review_reason"),
            shortageBearer = rs.getString("shortage_bearer")?.let { ShortageBearer.valueOf(it) },
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )
    }

    companion object {
        /** A credit sale counted in the session (a SOCIO's, BR-POS-004): its `received_in` is null, shown as this. */
        const val RECEIVED_CREDIT = "CREDIT"

        /** BR-POS-009: what a deposit of [amount] still credits its own bank account, given its [corrections]. */
        fun credited(
            amount: Long,
            corrections: List<CorrectionRow>,
        ): Long =
            amount +
                corrections.filter { it.status == CorrectionStatus.REGISTRADA }.sumOf {
                    if (it.kind == CorrectionKind.SOBRANTE) it.amount else -it.amount
                }

        const val ENTITY = "cash_session"
        const val DEPOSIT_ENTITY = "cash_deposit"
        const val SERIES = "CAJ"
        const val CURRENCY = "GTQ"
        const val BRANCH_ID = "branchId"
        const val TERMINAL_ID = "terminalId"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val NOTES = "notes"
        private const val TYPE_IN = "IN"
        private const val TYPE_EG = "EG"
        private const val ROLE_CASH = "CASH"
        private const val ROLE_CASH_DIFFERENCE = "CASH_DIFFERENCE"
        private const val ROLE_CASH_SHORTAGE_RECEIVABLE = "CASH_SHORTAGE_RECEIVABLE"
        private const val ROLE_CASH_OVERAGE = "CASH_OVERAGE"
        private const val ROLE_CASH_IN_TRANSIT = "CASH_IN_TRANSIT"
        private const val BEARER = "bearer"
        private const val MAX_CONCEPT = 200

        val DIMENSION_FIELD =
            mapOf(
                DimensionKind.COST_CENTER to "costCenterId",
                DimensionKind.BUSINESS_LINE to "businessLineId",
                DimensionKind.PROJECT to "projectId",
            )

        private const val COLUMNS =
            "id, number, status, branch_id, terminal_id, cashier_id, opening_date, opened_at, opening_float, cash_sales, cash_receipts, " +
                "card_sales, deposits, expected_cash, counted_cash, difference, close_notes, closed_at, closed_by, close_date, " +
                "close_cost_center_id, close_business_line_id, close_project_id, close_entry_id, reviewed_by, reviewed_at, " +
                "review_reason, shortage_bearer, shortage_repayments, note_refunds, version, created_at, created_by, updated_at, updated_by"
    }
}
