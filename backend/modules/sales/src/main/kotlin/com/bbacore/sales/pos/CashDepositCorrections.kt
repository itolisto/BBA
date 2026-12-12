package com.bbacore.sales.pos

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.BookLineRef
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.sal.SalErrorCode
import com.bbacore.sales.sal.SalPermissions
import com.bbacore.treasury.api.BankAccountRef
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.api.StatementPostings
import com.bbacore.treasury.api.lineAmountMismatch
import com.bbacore.treasury.api.lineOtherAccount
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/**
 * UC-POS-010 and UC-POS-011 (increment 10a-2, BR-POS-009): the corrections of a closed session's deposits. A correction posts its
 * entry through `ledger.api.Postings` in its own transaction (ADR-0016); recorded from a bank statement line it is matched with it
 * and claims it through `treasury.api.StatementPostings` (BR-TRE-015, BR-TRE-016). Plain SQL with a lock and a conditional update,
 * as the other guarded documents of `sales.pos`; the database keeps the same rules (migration `pos_deposit_correction`).
 *
 * Lock order (UseCase-POS.md, "Deposit corrections", "Lock order", as built): a correction takes the session `FOR SHARE`, the
 * deposit `FOR NO KEY UPDATE` (its corrections read under it), the bank accounts in id order (the deposit's `FOR SHARE`, an
 * `OTRA_CUENTA`'s other through `markUsed` on its first movement, else `FOR SHARE`), from a line `StatementPostings.lockLine`
 * (the line's bank account `FOR SHARE`, the statement's previous `FOR SHARE`, the statement `FOR NO KEY UPDATE`, the line `FOR
 * UPDATE`, the deposit's entry `FOR SHARE` for an amount), then `Postings.post`, `claimAndMatch`, the insert. Its void takes the
 * session `FOR SHARE`, the deposit and the correction `FOR NO KEY UPDATE`, `Postings.voidFor`, then `StatementPostings.release`
 * (the claim's row, never the line).
 */
@Service
internal class CashDepositCorrectionService(
    private val jdbc: JdbcClient,
    private val sessions: CashSessionService,
    private val bankAccounts: BankAccounts,
    private val statementPostings: StatementPostings,
    private val systemAccounts: SystemAccounts,
    private val dimensions: Dimensions,
    private val postings: Postings,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class SessionRow(
        val id: UUID,
        val number: String,
        val status: CashSessionStatus,
        val cashierId: UUID,
        val branchId: UUID,
    )

    private class DepositRow(
        val id: UUID,
        val bankAccountId: UUID,
        val debitAccountId: UUID,
        val amount: Long,
        val slipReference: String,
        val status: CashDepositStatus,
        val entryId: UUID,
        val depositDate: LocalDate,
        val createdBy: UUID,
        val inTransit: Boolean,
    )

    private class Locked(
        val session: SessionRow,
        val deposit: DepositRow,
    )

    /** UC-POS-010 steps 3 to 8, in the transaction of the idempotent request. */
    @Transactional
    @Suppress("CyclomaticComplexMethod", "LongMethod")
    fun record(
        sessionId: UUID,
        depositId: UUID,
        command: CorrectionCommand,
        session: CurrentSession,
    ): CashSessionResponse {
        // E4: bank detail only with bank.read, a statement line with bank.reconcile too; before any lock.
        val fromLine = command.statementLineId != null
        if ((command.kind == CorrectionKind.OTRA_CUENTA || fromLine) && SalPermissions.BANK_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to SalPermissions.BANK_READ))
        }
        if (fromLine && BANK_RECONCILE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to BANK_RECONCILE))
        }
        // Step 4: the session FOR SHARE (E2, E5, E6), the deposit FOR NO KEY UPDATE (E2, E7), its corrections under that lock.
        val locked = lock(sessionId, depositId, session)
        val deposit = locked.deposit
        val live = sessions.corrections(listOf(deposit.id)).filter { it.status == CorrectionStatus.REGISTRADA }
        val credited = CashSessionService.credited(deposit.amount, live)
        val overages = live.filter { it.kind == CorrectionKind.SOBRANTE }.sumOf { it.amount }

        // A1: the line read before any lock of it, to learn its bank account (locked in id order with the deposit's below).
        val seenLine =
            command.statementLineId?.let { lineId ->
                statementPostings.lines(listOf(lineId))[lineId]
                    ?: throw field(STATEMENT_LINE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            }
        if (seenLine != null) {
            // E11: the line of the bank account the kind needs: another account's for OTRA_CUENTA, the deposit's for an amount.
            val wanted =
                if (command.kind == CorrectionKind.OTRA_CUENTA) {
                    seenLine.bankAccountId != deposit.bankAccountId
                } else {
                    seenLine.bankAccountId == deposit.bankAccountId
                }
            if (!wanted) throw lineOtherAccount(seenLine.id)
        }
        val targetId =
            when {
                command.kind != CorrectionKind.OTRA_CUENTA -> null
                seenLine != null -> seenLine.bankAccountId
                else -> checkNotNull(command.targetBankAccountId)
            }
        val targetField = if (seenLine != null) STATEMENT_LINE_ID else TARGET_BANK_ACCOUNT_ID
        // E9: the other bank account, the company's, active, in GTQ, not the deposit's.
        val target =
            targetId?.let { id ->
                val found = bankAccounts.find(listOf(id))[id] ?: throw field(targetField, FieldErrorCode.REFERENCE_NOT_FOUND)
                when {
                    found.id == deposit.bankAccountId || found.currency != CURRENCY -> throw field(
                        targetField,
                        FieldErrorCode.REFERENCE_NOT_ALLOWED,
                    )
                    !found.active -> throw field(targetField, FieldErrorCode.REFERENCE_INACTIVE)
                }
                found
            }
        // E8 without a line (the amount is the body's); from a line it is checked once the line is held.
        command.amount?.let { checkBound(command.kind, it, credited, overages, deposit.amount) }

        // Step 5: the bank accounts in id order; the other one marked on its first movement (BR-TRE-008).
        val lockedTarget = lockBankAccounts(deposit, target, session.userId)

        // A1 step 3: the line, held in treasury's order, with the deposit's entry line 1 for an amount.
        val depositItem = BookLineRef(deposit.entryId, 1)
        val held =
            seenLine?.let { line ->
                val amountKind = command.kind != CorrectionKind.OTRA_CUENTA
                // E11: an amount from a line is only the deposit's first live correction.
                if (amountKind && live.isNotEmpty()) {
                    throw ApiException(PosErrorCode.POS_DEPOSIT_HAS_CORRECTIONS, mapOf("count" to live.size))
                }
                statementPostings.lockLine(line.id, if (amountKind) listOf(depositItem) else emptyList())
            }
        val amount =
            if (held == null) {
                checkNotNull(command.amount)
            } else {
                // E11: the line above zero and fitting the kind; the amount it gives.
                val fits =
                    when (command.kind) {
                        CorrectionKind.OTRA_CUENTA -> held.amount > 0
                        CorrectionKind.FALTANTE -> held.amount > 0 && held.amount < deposit.amount
                        CorrectionKind.SOBRANTE -> held.amount > deposit.amount
                    }
                if (!fits) {
                    throw lineAmountMismatch(
                        held.amount,
                        if (command.kind == CorrectionKind.OTRA_CUENTA) held.amount else deposit.amount,
                        command.kind.name,
                    )
                }
                val given =
                    when (command.kind) {
                        CorrectionKind.OTRA_CUENTA -> held.amount
                        CorrectionKind.FALTANTE -> deposit.amount - held.amount
                        CorrectionKind.SOBRANTE -> held.amount - deposit.amount
                    }
                checkBound(command.kind, given, credited, overages, deposit.amount) // E8
                given
            }
        // E12: from a line, a day of its window (never after today, BR-TRE-015), not before the deposit; else today in Guatemala.
        val date =
            if (held == null) {
                BusinessDate.today(clock)
            } else {
                val start = maxOf(held.windowStart, deposit.depositDate)
                val chosen = command.date ?: start
                if (chosen.isBefore(start) || chosen.isAfter(held.windowEnd)) {
                    throw ApiException(
                        GenericErrorCode.VALIDATION_FAILED,
                        fieldErrors =
                            listOf(
                                FieldError(
                                    DATE,
                                    FieldErrorCode.OUT_OF_RANGE,
                                    mapOf("min" to start.toString(), "max" to held.windowEnd.toString()),
                                ),
                            ),
                    )
                }
                chosen
            }

        // Step 6 (E10): the CASH_DIFFERENCE role's account for a shortage or an overage.
        val difference =
            if (command.kind == CorrectionKind.OTRA_CUENTA) {
                null
            } else {
                systemAccounts.accountFor(ROLE_CASH_DIFFERENCE)
                    ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_CASH_DIFFERENCE))
            }
        val (debit, credit) =
            when (command.kind) {
                CorrectionKind.OTRA_CUENTA -> checkNotNull(lockedTarget).ledgerAccountId to deposit.debitAccountId
                CorrectionKind.FALTANTE -> checkNotNull(difference) to deposit.debitAccountId
                CorrectionKind.SOBRANTE -> deposit.debitAccountId to checkNotNull(difference)
            }
        checkDimensions(command) // E3: values of the company (their state is the ledger's answer, E13)

        // Step 7: the entry; line 1 is always the bank account whose statement shows the correction.
        val now = clock.instant()
        val id = UuidV7.generate(now)

        fun line(
            account: UUID,
            isDebit: Boolean,
        ) = PostingLine(
            accountId = account,
            debit = if (isDebit) amount else 0,
            credit = if (isDebit) 0 else amount,
            description = "Corrección boleta ${deposit.slipReference}",
            branchId = locked.session.branchId,
            costCenterId = command.costCenterId,
            businessLineId = command.businessLineId,
            projectId = command.projectId,
        )
        val lines =
            if (command.kind == CorrectionKind.FALTANTE) {
                listOf(line(credit, isDebit = false), line(debit, isDebit = true))
            } else {
                listOf(line(debit, isDebit = true), line(credit, isDebit = false))
            }
        // Slice 13b: a correction recorded from a statement line is matched with it in the line's month (BR-TRE-015), so it posts on
        // its own date or not at all; one recorded by hand posts late when its month is closed (BR-JRN-018, Postings.post).
        if (command.statementLineId != null) postings.checkPeriod(date)
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.CASH_DEPOSIT_CORRECTION, id),
                    purpose = PostingPurpose.MAIN,
                    type = command.kind.entryType,
                    date = date,
                    concept =
                        "Corrección del depósito ${deposit.slipReference} de la caja ${locked.session.number} · ${WORDS.getValue(
                            command.kind,
                        )}"
                            .take(MAX_CONCEPT),
                    reference = deposit.slipReference,
                    lines = lines,
                    actor = session.userId,
                ),
            )
        // A1 step 4: the match of the line with the correction's line 1 (and the deposit's for an amount), and the line's claim.
        if (held != null) {
            val items =
                if (command.kind ==
                    CorrectionKind.OTRA_CUENTA
                ) {
                    listOf(BookLineRef(entry.id, 1))
                } else {
                    listOf(depositItem, BookLineRef(entry.id, 1))
                }
            statementPostings.claimAndMatch(
                held.id,
                DocumentRef(DocumentType.CASH_DEPOSIT_CORRECTION, id),
                entry.id,
                items,
                session.userId,
            )
        }

        // Step 8: the correction (its guard checks the bound and the accounts once more), the audit event.
        jdbc
            .sql(
                "INSERT INTO cash_deposit_correction (id, tenant_id, cash_deposit_id, cash_session_id, kind, amount, " +
                    "target_bank_account_id, debit_account_id, credit_account_id, correction_date, reason, cost_center_id, " +
                    "business_line_id, project_id, statement_line_id, entry_id, created_at, created_by, updated_at, updated_by) " +
                    "VALUES (:id, :tenant, :deposit, :session, :kind, :amount, :target, :debit, :credit, :date, :reason, :costCenter, " +
                    ":businessLine, :project, :line, :entry, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("deposit", deposit.id)
            .param("session", locked.session.id)
            .param("kind", command.kind.name)
            .param("amount", amount)
            .param("target", lockedTarget?.id)
            .param("debit", debit)
            .param("credit", credit)
            .param("date", date)
            .param("reason", command.reason)
            .param("costCenter", command.costCenterId)
            .param("businessLine", command.businessLineId)
            .param("project", command.projectId)
            .param("line", held?.id)
            .param("entry", entry.id)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_deposit_correction.record",
                entityType = ENTITY,
                entityId = id,
                after =
                    linkedMapOf(
                        "session" to locked.session.number,
                        "slipReference" to deposit.slipReference,
                        "depositAmount" to deposit.amount,
                        "kind" to command.kind.name,
                        "amount" to amount,
                        "targetBankAccount" to lockedTarget?.name,
                        "reason" to command.reason,
                        "entry" to entry.number,
                    ),
                // BR-AUD-002: a cash difference is critical; a deposit moved to another account is not.
                severity = severityOf(command.kind),
            ),
        )
        return sessions.detailOf(sessionId, session)
    }

    /** UC-POS-011 step 4. */
    @Transactional
    fun void(
        sessionId: UUID,
        depositId: UUID,
        correctionId: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): CashSessionResponse {
        val locked = lock(sessionId, depositId, session, voiding = true) // E2, E5
        val row = lockCorrection(depositId, correctionId) ?: throw notFound() // E2
        refuseVoidByAuthor(DocumentType.CASH_DEPOSIT_CORRECTION, row.createdBy, session.userId) // E4, BR-APR-007
        if (row.status != CorrectionStatus.REGISTRADA) {
            throw ApiException(PosErrorCode.POS_CORRECTION_STATUS_INVALID, mapOf("status" to row.status.name)) // E6
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E10
        // E7: an overage's void leaves the deposit crediting zero or more.
        if (row.kind == CorrectionKind.SOBRANTE) {
            val live = sessions.corrections(listOf(depositId)).filter { it.status == CorrectionStatus.REGISTRADA }
            val credited = CashSessionService.credited(locked.deposit.amount, live)
            if (credited - row.amount < 0) {
                throw ApiException(
                    PosErrorCode.POS_CORRECTION_ABOVE_DEPOSIT,
                    mapOf("available" to credited, "amount" to row.amount, "kind" to row.kind.name),
                )
            }
        }
        val document = DocumentRef(DocumentType.CASH_DEPOSIT_CORRECTION, correctionId)
        val voided = postings.voidFor(document, reason, session.userId) // E8, E9
        check(voided.size == 1) { "a registered correction has exactly one live entry (the database checks it at commit)" }
        // BR-TRE-016: a correction recorded from a line frees it (the claim's row, never the line); its match stays (A1).
        if (row.statementLineId !=
            null
        ) {
            check(statementPostings.release(document, session.userId)) { "a correction from a line holds its claim" }
        }
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE cash_deposit_correction SET status = 'ANULADA', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'REGISTRADA'",
                ).param("reason", reason)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", correctionId)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the correction was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "cash_deposit_correction.void",
                entityType = ENTITY,
                entityId = correctionId,
                before = mapOf("status" to CorrectionStatus.REGISTRADA.name, "entry" to voided.single().number),
                after =
                    linkedMapOf(
                        "session" to locked.session.number,
                        "slipReference" to locked.deposit.slipReference,
                        "status" to CorrectionStatus.ANULADA.name,
                        "kind" to row.kind.name,
                        "amount" to row.amount,
                        "reason" to reason,
                        "reversal" to voided.single().reversalNumber,
                    ),
                severity = severityOf(row.kind),
            ),
        )
        return sessions.detailOf(sessionId, session)
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /**
     * The session `FOR SHARE` and its deposit `FOR NO KEY UPDATE`, checked as UC-POS-010 steps 4 (E2, E5, E6, E7) and UC-POS-011
     * step 4 (E2, E5) say. Another person's session is seen only with `cash.read`; its cashier is never the corrector, nor (a
     * correction, not its void) the deposit's author.
     */
    private fun lock(
        sessionId: UUID,
        depositId: UUID,
        session: CurrentSession,
        voiding: Boolean = false,
    ): Locked {
        val row =
            jdbc
                .sql("SELECT id, number, status, cashier_id, branch_id FROM cash_session WHERE tenant_id = :tenant AND id = :id FOR SHARE")
                .param("tenant", TenantContext.require())
                .param("id", sessionId)
                .query { rs, _ ->
                    SessionRow(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("number"),
                        CashSessionStatus.valueOf(rs.getString("status")),
                        rs.getObject("cashier_id", UUID::class.java),
                        rs.getObject("branch_id", UUID::class.java),
                    )
                }.optional()
                .orElse(null) ?: throw notFound()
        val own = row.cashierId == session.userId
        if (!own && PosPermissions.CASH_READ !in session.permissions) throw notFound() // E2
        if (own) throw ApiException(PosErrorCode.POS_CORRECTION_SAME_PERSON, mapOf("role" to ROLE_CASHIER)) // E5
        if (!voiding && row.status != CashSessionStatus.CERRADA) {
            throw ApiException(PosErrorCode.POS_SESSION_NOT_CLOSED, mapOf("status" to row.status.name)) // E6
        }
        val deposit =
            jdbc
                .sql(
                    "SELECT id, bank_account_id, debit_account_id, amount, slip_reference, status, " +
                        "entry_id, deposit_date, created_by, in_transit FROM cash_deposit " +
                        "WHERE tenant_id = :tenant AND id = :id AND cash_session_id = :session FOR NO KEY UPDATE",
                ).param("tenant", TenantContext.require())
                .param("id", depositId)
                .param("session", sessionId)
                .query { rs, _ ->
                    DepositRow(
                        id = rs.getObject("id", UUID::class.java),
                        bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
                        debitAccountId = rs.getObject("debit_account_id", UUID::class.java),
                        amount = rs.getLong("amount"),
                        slipReference = rs.getString("slip_reference"),
                        status = CashDepositStatus.valueOf(rs.getString("status")),
                        entryId = rs.getObject("entry_id", UUID::class.java),
                        depositDate = rs.getObject("deposit_date", LocalDate::class.java),
                        createdBy = rs.getObject("created_by", UUID::class.java),
                        inTransit = rs.getBoolean("in_transit"),
                    )
                }.optional()
                .orElse(null) ?: throw notFound()
        // E5 (BR-POS-009 as revised, the user's decision of 2026-11-27): whoever recorded the deposit does not correct it either.
        if (!voiding && deposit.createdBy == session.userId) {
            throw ApiException(PosErrorCode.POS_CORRECTION_SAME_PERSON, mapOf("role" to ROLE_DEPOSIT_AUTHOR))
        }
        // E7 (slice 14e, BR-POS-009 as revised): a deposit in transit is confirmed (UC-POS-021), never corrected.
        if (!voiding && deposit.inTransit) throw ApiException(PosErrorCode.POS_DEPOSIT_IN_TRANSIT)
        if (!voiding && deposit.status != CashDepositStatus.PENDIENTE_CONCILIACION) {
            throw ApiException(PosErrorCode.POS_DEPOSIT_STATUS_INVALID, mapOf("status" to deposit.status.name)) // E7
        }
        return Locked(row, deposit)
    }

    /** The correction [correctionId] of [depositId], locked `FOR NO KEY UPDATE`. */
    private fun lockCorrection(
        depositId: UUID,
        correctionId: UUID,
    ): CashSessionService.CorrectionRow? {
        val found =
            jdbc
                .sql(
                    "SELECT id FROM cash_deposit_correction WHERE tenant_id = :tenant AND id = :id AND cash_deposit_id = :deposit " +
                        "FOR NO KEY UPDATE",
                ).param("tenant", TenantContext.require())
                .param("id", correctionId)
                .param("deposit", depositId)
                .query { rs, _ -> rs.getObject("id", UUID::class.java) }
                .optional()
                .orElse(null) ?: return null
        return sessions.corrections(listOf(depositId)).single { it.id == found }
    }

    /**
     * The deposit's bank account `FOR SHARE` and the other one (OTRA_CUENTA) through `markUsed` on its first movement, else `FOR
     * SHARE`, in id order; the other one checked again under its lock (E9: active, on the same ledger account, BR-TRE-008).
     */
    private fun lockBankAccounts(
        deposit: DepositRow,
        target: BankAccountRef?,
        actor: UUID,
    ): BankAccountRef? {
        var lockedTarget: BankAccountRef? = null
        listOfNotNull(deposit.bankAccountId, target?.id).sorted().forEach { id ->
            if (target != null && id == target.id) {
                val held =
                    if (!target.hasMovements) {
                        bankAccounts.markUsed(id, target.ledgerAccountId, actor)
                    } else {
                        bankAccounts.find(listOf(id), forShare = true)[id]
                    }
                if (held == null || !held.active || held.ledgerAccountId != target.ledgerAccountId) {
                    throw field(TARGET_BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_INACTIVE)
                }
                lockedTarget = held
            } else {
                bankAccounts.find(listOf(id), forShare = true)
            }
        }
        return lockedTarget
    }

    /** E8 (BR-POS-009): an OTRA_CUENTA or FALTANTE within what the deposit still credits; an overage within its amount. */
    private fun checkBound(
        kind: CorrectionKind,
        amount: Long,
        credited: Long,
        overages: Long,
        depositAmount: Long,
    ) {
        val available = if (kind == CorrectionKind.SOBRANTE) depositAmount - overages else credited
        if (amount > available) {
            throw ApiException(
                PosErrorCode.POS_CORRECTION_ABOVE_DEPOSIT,
                mapOf("available" to available, "amount" to amount, "kind" to kind.name),
            )
        }
    }

    /** The dimension values the body names are of the company (E3, `REFERENCE_NOT_FOUND`); their state is the posting's (E13). */
    private fun checkDimensions(command: CorrectionCommand) {
        val wanted =
            listOfNotNull(
                command.costCenterId?.let { DimensionKind.COST_CENTER to it },
                command.businessLineId?.let { DimensionKind.BUSINESS_LINE to it },
                command.projectId?.let { DimensionKind.PROJECT to it },
            )
        if (wanted.isEmpty()) return
        val found = dimensions.findAll(wanted.associate { (kind, value) -> kind to listOf(value) })
        val errors =
            wanted.mapNotNull { (kind, value) ->
                if (found[kind]?.get(value) ==
                    null
                ) {
                    FieldError(DIMENSION_FIELD.getValue(kind), FieldErrorCode.REFERENCE_NOT_FOUND)
                } else {
                    null
                }
            }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    private fun severityOf(kind: CorrectionKind) = if (kind == CorrectionKind.OTRA_CUENTA) AuditSeverity.INFO else AuditSeverity.CRITICAL

    private fun field(
        name: String,
        code: FieldErrorCode,
    ) = ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(name, code)))

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val ENTITY = "cash_deposit_correction"
        const val CURRENCY = "GTQ"
        const val BANK_RECONCILE = "bank.reconcile"
        const val ROLE_CASH_DIFFERENCE = "CASH_DIFFERENCE"
        const val ROLE_CASHIER = "CASHIER"
        const val ROLE_DEPOSIT_AUTHOR = "DEPOSIT_AUTHOR"
        const val STATEMENT_LINE_ID = "statementLineId"
        const val TARGET_BANK_ACCOUNT_ID = "targetBankAccountId"
        const val DATE = "date"
        private const val MAX_CONCEPT = 200
        private val WORDS =
            mapOf(
                CorrectionKind.OTRA_CUENTA to "acreditado en otra cuenta",
                CorrectionKind.FALTANTE to "faltante",
                CorrectionKind.SOBRANTE to "sobrante",
            )
        val DIMENSION_FIELD = CashSessionService.DIMENSION_FIELD
    }
}

@RestController
@Tag(name = "POS")
internal class CashDepositCorrectionController(
    private val service: CashDepositCorrectionService,
    private val idempotency: Idempotency,
) {
    @RequiresPermission(PosPermissions.CASH_OPERATE)
    @PostMapping("$PATH/{id}/deposits/{depositId}/corrections")
    @Operation(
        operationId = "correctCashDeposit",
        summary =
            "UC-POS-010: Correct a deposit of a closed session (another bank account, a shortage or an overage), which posts its entry " +
                "(cash.read too, never the session's cashier)",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The session with the deposit's new correction",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = CashSessionResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = CashDepositCorrectionRequest::class))])
    fun correct(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable depositId: String,
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val sessionId = uuid(id)
        val deposit = uuid(depositId)
        val command = parse(body)
        return idempotency
            .run(key, "POST", "$PATH/$sessionId/deposits/$deposit/corrections", body, session.userId) {
                val updated = service.record(sessionId, deposit, command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/$sessionId", HttpHeaders.ETAG to IfMatch.etag(updated.version)),
                    updated,
                )
            }.toResponseEntity()
    }

    @RequiresPermission(PosPermissions.CASH_OPERATE)
    @PostMapping("$PATH/{id}/deposits/{depositId}/corrections/{correctionId}/void")
    @Operation(
        operationId = "voidCashDepositCorrection",
        summary = "UC-POS-011: Void a deposit correction, which reverses its entry (cash.read too; neither its author nor the cashier)",
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = VoidCashDepositCorrectionRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable depositId: String,
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable correctionId: String,
        @Parameter(description = "The correction's version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<CashSessionResponse> {
        val sessionId = uuid(id)
        val deposit = uuid(depositId)
        val correction = uuid(correctionId)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true)
        fields.validate() // E3
        val version = IfMatch.parse(ifMatch) // E10
        val answer = service.void(sessionId, deposit, correction, version, checkNotNull(reason), session)
        return ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(answer.version)).body(answer)
    }

    /** UC-POS-010 E3: every fault of the body in one answer. */
    private fun parse(body: JsonNode?): CorrectionCommand {
        val fields =
            JsonBody.of(body, KIND, AMOUNT, TARGET, REASON, LINE, DATE, COST_CENTER_ID, BUSINESS_LINE_ID, PROJECT_ID)
        val extra = mutableListOf<FieldError>()
        val kindText = fields.string(KIND, required = true, maxLength = MAX_KIND)
        val kind = kindText?.let { text -> CorrectionKind.entries.firstOrNull { it.name == text } }
        if (kindText != null && kind == null) {
            extra += FieldError(KIND, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to CorrectionKind.entries.map { it.name }))
        }
        val reason = fields.string(REASON, required = true, maxLength = MAX_REASON, trim = true, singleLine = true)
        val line = fields.optionalUuid(LINE)
        val fromLine = body?.get(LINE)?.isNull == false
        // The amount: without a line only (the line gives it).
        val amount =
            if (fromLine) {
                if (fields.has(AMOUNT)) extra += FieldError(AMOUNT, FieldErrorCode.NOT_ALLOWED_VALUE)
                null
            } else {
                fields.integer(AMOUNT, 1, MAX_AMOUNT)
            }
        // The other bank account: OTRA_CUENTA without a line only (with a line the line's account is the other one).
        val targetSent = body?.get(TARGET)?.isNull == false
        val target =
            when {
                targetSent && (fromLine || (kind != null && kind != CorrectionKind.OTRA_CUENTA)) ->
                    null.also { extra += FieldError(TARGET, FieldErrorCode.NOT_ALLOWED_VALUE) }
                kind == CorrectionKind.OTRA_CUENTA && !fromLine -> fields.uuid(TARGET)
                else -> fields.optionalUuid(TARGET)
            }
        // The date: with a line only (a correction is dated today otherwise).
        val dateSent = body?.get(DATE)?.isNull == false
        val date =
            when {
                dateSent && !fromLine -> null.also { extra += FieldError(DATE, FieldErrorCode.NOT_ALLOWED_VALUE) }
                dateSent -> fields.date(DATE)
                else -> null
            }
        val costCenter = fields.optionalUuid(COST_CENTER_ID)
        val businessLine = fields.optionalUuid(BUSINESS_LINE_ID)
        val project = fields.optionalUuid(PROJECT_ID)
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        return CorrectionCommand(
            kind = checkNotNull(kind),
            amount = amount,
            targetBankAccountId = target,
            reason = checkNotNull(reason),
            statementLineId = line,
            date = date,
            costCenterId = costCenter,
            businessLineId = businessLine,
            projectId = project,
        )
    }

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private companion object {
        const val PATH = "/api/v1/cash-sessions"
        const val KIND = "kind"
        const val AMOUNT = "amount"
        const val TARGET = "targetBankAccountId"
        const val REASON = "reason"
        const val LINE = "statementLineId"
        const val DATE = "date"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val PROJECT_ID = "projectId"
        const val MAX_KIND = 20
        const val MAX_REASON = 500
        const val MAX_AMOUNT = 1_000_000_000_000L
    }
}
