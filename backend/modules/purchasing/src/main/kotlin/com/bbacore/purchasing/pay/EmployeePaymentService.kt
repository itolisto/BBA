package com.bbacore.purchasing.pay

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.Barred
import com.bbacore.approval.api.RoundStatus
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.barredFor
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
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
import com.bbacore.partners.api.EmployeeRef
import com.bbacore.partners.api.Employees
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.api.BankReconciliations
import com.bbacore.treasury.api.BankReferences
import com.bbacore.treasury.api.PettyCashFundRef
import com.bbacore.treasury.api.PettyCashFunds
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
 * UC-PAY-006..011 as revised by slice 14c-2 (BR-PAY-044): a payment to an employee. It lives in the supplier payments' table
 * (`payee_kind` `EMPLOYEE`) but is served apart, so a supplier payment's answers never meet a payment with no supplier. It holds only
 * `ANTICIPO` lines, each paying one `EMPLEADO` advance whole (BR-PAY-045); the employee must be active and, for an ACH or electronic
 * payment, have bank details another person verified (BR-SUP-023); the payee's fingerprint is the employee's bank details
 * (BR-PAY-020). The approval, by another person through the engine's one-step round (BR-APR-002), posts Dr each advance's account,
 * Cr the bank. Lock order (UseCase-PAY.md): the employee, then the advances in id order. `FONDO` and `AJUSTE` lines are not built
 * (14c-3 and backlog).
 */
@Service
internal class EmployeePaymentService(
    private val jdbc: JdbcClient,
    private val employees: Employees,
    private val bankAccounts: BankAccounts,
    private val approvals: Approvals,
    private val actors: ActorDirectory,
    private val numbers: NumberSequences,
    private val postings: Postings,
    private val bankReconciliations: BankReconciliations,
    private val systemAccounts: SystemAccounts,
    private val bankReferences: BankReferences,
    private val advances: AdvanceService,
    private val funds: PettyCashFunds,
    private val payments: SupplierPaymentService,
    private val salary: SalaryAdvanceService,
    private val salaryStates: SalaryAdvanceStates,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val status: PaymentStatus,
        val employeeId: UUID,
        val bankAccountId: UUID,
        val bankLedgerAccountId: UUID,
        val method: PaymentMethod,
        val reference: String?,
        val paymentDate: LocalDate,
        val bankAmount: Long,
        val roundId: UUID,
        val entryId: UUID?,
        val fingerprint: String?,
        val version: Long,
        val createdBy: UUID,
    )

    /** UC-PAY-006 as revised: one employee payment, with the advances it pays. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): EmployeePaymentResponse = response(find(id, lock = false) ?: throw notFound(), session)

    /** UC-PAY-008 as revised, in the transaction of the idempotent request. */
    @Transactional
    fun prepare(
        command: EmployeePaymentCommand,
        session: CurrentSession,
    ): EmployeePaymentResponse {
        val errors = mutableListOf<FieldError>()
        // The employee, locked; then the advances in id order (the order of every payment writer).
        val employee = employees.lock(command.employeeId)
        if (employee == null) errors += FieldError(EMPLOYEE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
        val advanceRows = advances.lockAll(command.advanceIds)
        command.advanceIds.forEachIndexed { index, advanceId ->
            if (advanceId !in advanceRows) errors += FieldError("advanceIds[$index]", FieldErrorCode.REFERENCE_NOT_FOUND)
        }
        // Slice 14c-3: then the funds it restores, in id order (BR-PAY-048).
        val fundRows = funds.lockAll(command.funds.map { it.fundId })
        command.funds.forEachIndexed { index, line ->
            if (line.fundId !in fundRows) errors += FieldError("funds[$index].fundId", FieldErrorCode.REFERENCE_NOT_FOUND)
        }
        val bank = bankAccounts.find(listOf(command.bankAccountId), forShare = true)[command.bankAccountId]
        when {
            bank == null -> errors += FieldError(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            !bank.active -> errors += FieldError(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_INACTIVE)
            bank.currency != SupplierPaymentService.CURRENCY_GTQ ->
                errors +=
                    FieldError(
                        BANK_ACCOUNT_ID,
                        FieldErrorCode.NOT_ALLOWED_VALUE,
                        mapOf(
                            "allowed" to listOf(SupplierPaymentService.CURRENCY_GTQ),
                        ),
                    )
        }
        if (command.method == PaymentMethod.TRANSFERENCIA) {
            errors += FieldError(METHOD, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to ALLOWED_METHODS.map { it.name }))
        }
        if (command.method == PaymentMethod.CHEQUE && command.reference == null) errors += FieldError(REFERENCE, FieldErrorCode.REQUIRED)
        val latest = advanceRows.values.maxOfOrNull { it.advanceDate }
        if (latest != null && command.paymentDate.isBefore(latest)) {
            errors += FieldError(PAYMENT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to latest.toString()))
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        checkNotNull(employee)
        checkNotNull(bank)
        checkEmployee(employee, command.method)
        checkAdvances(advanceRows.values, employee.id, own = null, salary = false)
        checkFunds(fundRows.values, command.funds.associate { it.fundId to it.amount }, employee, restoring = true)
        val advancesAccount = advancesAccountFor(advanceRows.values)
        payments.checkAdvanceAccounts(advanceRows.values, advancesAccount)
        payments.checkDestination(command.method, bank.bankCode, employee.bankCode)
        if (command.method == PaymentMethod.CHEQUE) {
            payments
                .chequeHolder(
                    command.bankAccountId,
                    SupplierPaymentService.keyOf(command.method, checkNotNull(command.reference)),
                )?.let {
                    throw ApiException(PayErrorCode.PAY_CHEQUE_DUPLICATE, mapOf("payment" to it))
                }
        }
        val now = clock.instant()
        val id = UuidV7.generate(now)
        SupplierPaymentService.voucherKindOf(command.method)?.let { kind ->
            command.reference?.let {
                bankReferences.claim(
                    bank.id,
                    kind,
                    it,
                    DocumentRef(DocumentType.SUPPLIER_PAYMENT, id),
                    session.userId,
                )
            }
        }
        val number = numbers.next(SupplierPaymentService.SERIES, command.paymentDate.year)
        val round = approvals.submit(Subject(SubjectType.PAYMENT, id), session.userId)
        val tenant = TenantContext.require()
        val ordered = advanceRows.values.sortedBy { it.number }
        val orderedFunds = command.funds.sortedBy { it.fundId }
        val bankAmount = ordered.sumOf { it.amount } + orderedFunds.sumOf { it.amount }
        jdbc
            .sql(
                "INSERT INTO supplier_payment (id, tenant_id, number, payee_kind, employee_id, bank_account_id, bank_ledger_account_id, " +
                    "method, reference, payment_date, total, isr_total, bank_amount, line_count, notes, current_round_id, " +
                    "payee_fingerprint, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, 'EMPLOYEE', " +
                    ":employee, :bank, :ledger, :method, :reference, :date, 0, 0, :bankAmount, :lineCount, :notes, :round, :payee, " +
                    ":now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to tenant,
                    "number" to number,
                    "employee" to employee.id,
                    "bank" to bank.id,
                    "ledger" to bank.ledgerAccountId,
                    "method" to command.method.name,
                    "reference" to command.reference,
                    "date" to command.paymentDate,
                    "bankAmount" to bankAmount,
                    "lineCount" to ordered.size + orderedFunds.size,
                    "notes" to command.notes,
                    "round" to round.id,
                    "payee" to fingerprintOf(employee),
                    "now" to now.toSqlTimestamp(),
                    "user" to session.userId,
                ),
            ).update()
        ordered.forEachIndexed { index, advance ->
            jdbc
                .sql(
                    "INSERT INTO supplier_payment_line (tenant_id, payment_id, line_no, kind, advance_id, amount, isr_suggested, " +
                        "isr_amount) VALUES (:tenant, :payment, :lineNo, 'ANTICIPO', :advance, :amount, 0, 0)",
                ).param("tenant", tenant)
                .param("payment", id)
                .param("lineNo", index + 1)
                .param("advance", advance.id)
                .param("amount", advance.amount)
                .update()
        }
        orderedFunds.forEachIndexed { index, line ->
            jdbc
                .sql(
                    "INSERT INTO supplier_payment_line (tenant_id, payment_id, line_no, kind, fund_id, amount, isr_suggested, " +
                        "isr_amount) VALUES (:tenant, :payment, :lineNo, 'FONDO', :fund, :amount, 0, 0)",
                ).param("tenant", tenant)
                .param("payment", id)
                .param("lineNo", ordered.size + index + 1)
                .param("fund", line.fundId)
                .param("amount", line.amount)
                .update()
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_payment.prepare",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "status" to PaymentStatus.PENDIENTE_APROBACION.name,
                        "employee" to employee.code,
                        "bankAccount" to bank.name,
                        "method" to command.method.name,
                        "reference" to command.reference,
                        "paymentDate" to command.paymentDate.toString(),
                        "bankAmount" to bankAmount,
                        "advances" to ordered.map { mapOf("advance" to it.number, "amount" to it.amount) },
                        "funds" to orderedFunds.map { mapOf("fund" to fundRows.getValue(it.fundId).name, "amount" to it.amount) },
                    ),
            ),
        )
        return get(id, session)
    }

    /** UC-PAY-009 as revised. */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): EmployeePaymentResponse {
        val row = pending(id, expectedVersion)
        approvals.approve(row.roundId, session.userId)
        val advanceIds = linesOf(id)
        val fundLines = fundLinesOf(id)
        val employee = checkNotNull(employees.lock(row.employeeId)) { "a foreign key" }
        val advanceRows = advances.lockAll(advanceIds)
        val fundRows = funds.lockAll(fundLines.map { it.first })
        checkEmployee(employee, row.method)
        checkAdvances(advanceRows.values, employee.id, own = id, salary = true)
        // BR-PAY-053: a salary advance's approval asks payroll's window and the payee again (T-TRE stage 2).
        advanceRows.values.filter { it.kind == AdvanceKind.SUELDO }.forEach { salary.checkAtApproval(it, employee, session) }
        checkFunds(fundRows.values, fundLines.toMap(), employee, restoring = true)
        // BR-APR-007, BR-PAY-048: the custodian, the payee of a restoration, never approves it.
        fundRows.values.firstOrNull { it.custodianUserId == session.userId }?.let {
            throw ApiException(PayErrorCode.PAY_FUND_CUSTODIAN_APPROVAL, mapOf("fund" to it.name))
        }
        val advancesAccount = advancesAccountFor(advanceRows.values)
        payments.checkAdvanceAccounts(advanceRows.values, advancesAccount)
        // BR-PAY-020: the employee's bank details are still those the payment was prepared for.
        if (row.fingerprint == null || row.fingerprint != fingerprintOf(employee)) throw ApiException(PayErrorCode.PAY_PAYEE_CHANGED)
        val bank = checkNotNull(bankAccounts.markUsed(row.bankAccountId, row.bankLedgerAccountId, session.userId)) { "a foreign key" }
        if (!bank.active) throw ApiException(PayErrorCode.PAY_BANK_ACCOUNT_INACTIVE)
        if (bank.ledgerAccountId != row.bankLedgerAccountId) throw ApiException(PayErrorCode.PAY_BANK_ACCOUNT_CHANGED)
        payments.checkDestination(row.method, bank.bankCode, employee.bankCode)
        val ordered = advanceRows.values.sortedBy { it.number }
        val debits =
            ordered.map {
                PostingLine(
                    accountId = it.accountId ?: checkNotNull(advancesAccount),
                    debit = it.amount,
                    credit = 0,
                    description = "Anticipo ${it.number}",
                    branchId = it.branchId,
                )
            }
        val fundDebits =
            fundLines.map { (fundId, amount) ->
                val fund = fundRows.getValue(fundId)
                PostingLine(
                    accountId = fund.accountId,
                    debit = amount,
                    credit = 0,
                    description = "Reposición ${fund.name}".take(MAX_LINE_TEXT),
                    branchId = fund.branchId,
                )
            }
        val credit =
            PostingLine(
                accountId = row.bankLedgerAccountId,
                debit = 0,
                credit = row.bankAmount,
                description = listOfNotNull(row.method.name, row.reference).joinToString(" · "),
            )
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.SUPPLIER_PAYMENT, id),
                    purpose = PostingPurpose.MAIN,
                    type = SupplierPaymentService.ENTRY_TYPE,
                    date = row.paymentDate,
                    concept = "Pago ${row.number} · ${employee.name} · ${row.method.name}".take(MAX_CONCEPT),
                    reference = row.number,
                    lines = debits + fundDebits + credit,
                    actor = session.userId,
                ),
            )
        setStatus(row, "status = 'CONTABILIZADO', entry_id = :entry", mapOf("entry" to entry.id), session)
        advanceRows.values.forEach { advances.markPaid(it, it.accountId ?: checkNotNull(advancesAccount), session) }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_payment.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to PaymentStatus.CONTABILIZADO.name,
                        "bankAmount" to row.bankAmount,
                        "advances" to ordered.map { it.number },
                        "funds" to fundLines.map { fundRows.getValue(it.first).name },
                        "entry" to entry.number,
                        "payee" to
                            mapOf(
                                "beneficiary" to employee.name,
                                "bankName" to employee.bankName,
                                "bankAccountNumber" to SupplierPaymentService.masked(employee.bankAccountNumber),
                            ),
                    ),
            ),
        )
        return get(id, session)
    }

    /** UC-PAY-011 as revised. */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): EmployeePaymentResponse {
        val row = pending(id, expectedVersion)
        approvals.reject(row.roundId, session.userId, reason)
        setStatus(row, "status = 'RECHAZADO'", emptyMap(), session)
        // BR-PAY-053: a rejected payment cancels its salary advance (a rejected payment of another advance leaves it waiting).
        advances
            .lockAll(linesOf(id))
            .values
            .filter { it.kind == AdvanceKind.SUELDO }
            .sortedBy { it.id }
            .forEach { salary.cancelOnReject(it, reason, session) }
        bankReferences.release(DocumentRef(DocumentType.SUPPLIER_PAYMENT, id), session.userId)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_payment.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to PaymentStatus.RECHAZADO.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return get(id, session)
    }

    /** UC-PAY-010 as revised: by another person than its preparer; the advances go back to waiting for payment. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): EmployeePaymentResponse {
        val row = find(id, lock = true) ?: throw notFound()
        refuseVoidByAuthor(DocumentType.SUPPLIER_PAYMENT, row.createdBy, session.userId)
        if (row.status != PaymentStatus.CONTABILIZADO) {
            throw ApiException(PayErrorCode.PAY_PAYMENT_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        checkNotNull(employees.lock(row.employeeId)) { "a foreign key" }
        val advanceRows = advances.lockAll(linesOf(id))
        // Slice 14c-3: the funds it restored; the void must not take more out of a fund than it holds (BR-PAY-048).
        val fundLines = fundLinesOf(id)
        funds.lockAll(fundLines.map { it.first }).values.forEach { fund ->
            val restored = fundLines.first { it.first == fund.id }.second
            if (fund.balance < restored) {
                throw ApiException(PayErrorCode.PAY_FUND_BALANCE_BELOW, mapOf("available" to fund.balance, "total" to restored))
            }
        }
        advanceRows.values.sortedBy { it.id }.forEach { advance ->
            // BR-PAY-054: a run of payroll that counts a salary advance keeps its payment from being voided.
            if (advance.kind == AdvanceKind.SUELDO) salary.refuseWhileClaimed(advance)
            if (advance.status != AdvanceStatus.PAGADO) {
                throw ApiException(
                    PayErrorCode.PAY_ADVANCE_STATUS_INVALID,
                    mapOf("status" to advance.status.name, "advance" to advance.number),
                )
            }
            // No void while an invoice applies the advance, a refund returns part of it or an expense report holds it.
            (advances.applyingInvoice(advance.id) ?: advances.liveRefund(advance.id) ?: liveReport(advance.id))?.let {
                throw ApiException(PayErrorCode.PAY_ADVANCE_IN_USE, mapOf("advance" to advance.number, "document" to it))
            }
        }
        val voided = postings.voidFor(DocumentRef(DocumentType.SUPPLIER_PAYMENT, id), reason, session.userId)
        check(voided.size == 1) { "a posted payment has exactly one live entry (the database checks it at commit)" }
        advanceRows.values.forEach {
            if (it.kind == AdvanceKind.SUELDO) salary.cancelOnVoid(it, reason, session) else advances.markUnpaid(it, session)
        }
        if (row.method != PaymentMethod.CHEQUE) bankReferences.release(DocumentRef(DocumentType.SUPPLIER_PAYMENT, id), session.userId)
        setStatus(row, "status = 'ANULADO', void_reason = :reason, voided_at = :now, voided_by = :user", mapOf("reason" to reason), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_payment.void",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name, "entry" to voided.single().number),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to PaymentStatus.ANULADO.name,
                        "reason" to reason,
                        "reversal" to voided.single().reversalNumber,
                    ),
            ),
        )
        return get(id, session)
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /** The number of a live expense report of [advanceId]: a payment cannot be voided under it (BR-PAY-047). */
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

    /**
     * BR-PAY-048: each fund is active, kept by the employee's own user (the payee is its custodian) and restored by no more than it
     * lacks (its amount less its ledger balance, with this payment's own entry not yet posted).
     */
    private fun checkFunds(
        rows: Collection<PettyCashFundRef>,
        amounts: Map<UUID, Long>,
        employee: EmployeeRef,
        restoring: Boolean,
    ) {
        rows.sortedBy { it.id }.forEach { fund ->
            if (!fund.active) throw ApiException(PayErrorCode.PAY_FUND_NOT_ACTIVE, mapOf("status" to fund.status))
            if (employee.userId == null || employee.userId != fund.custodianUserId) {
                throw ApiException(PayErrorCode.PAY_FUND_PAYEE, mapOf("fund" to fund.name))
            }
            val amount = amounts.getValue(fund.id)
            if (restoring && fund.balance + amount > fund.amount) {
                throw ApiException(PayErrorCode.PAY_FUND_RESTORE_ABOVE, mapOf("available" to (fund.amount - fund.balance).coerceAtLeast(0)))
            }
        }
    }

    /** The fund lines of the payment [id], in order: the fund and the amount it restores. */
    private fun fundLinesOf(id: UUID): List<Pair<UUID, Long>> =
        jdbc
            .sql(
                "SELECT fund_id, amount FROM supplier_payment_line WHERE tenant_id = :tenant AND payment_id = :id AND kind = 'FONDO' " +
                    "ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> rs.getObject("fund_id", UUID::class.java) to rs.getLong("amount") }
            .list()

    /** BR-PAY-045: each advance is the employee's own, still waiting for payment and named by no other payment pending approval. */
    private fun checkAdvances(
        rows: Collection<AdvanceService.Locked>,
        employeeId: UUID,
        own: UUID?,
        salary: Boolean,
    ) {
        rows.sortedBy { it.number }.forEach { advance ->
            // A salary advance is paid by its own payment only (UC-PAY-071), never named by a payment of UC-PAY-060.
            val kindOk = advance.kind == AdvanceKind.EMPLEADO || (salary && advance.kind == AdvanceKind.SUELDO)
            if (!kindOk || advance.employeeId != employeeId) {
                throw ApiException(
                    PayErrorCode.PAY_ADVANCE_NOT_ALLOWED,
                    mapOf("reason" to if (!kindOk) "KIND" else "EMPLOYEE", "advance" to advance.number),
                )
            }
            if (advance.status != AdvanceStatus.PENDIENTE_PAGO) {
                throw ApiException(
                    PayErrorCode.PAY_ADVANCE_STATUS_INVALID,
                    mapOf(
                        "status" to advance.status.name,
                        "advance" to advance.number,
                    ),
                )
            }
            advances.pendingPayment(advance.id, except = own)?.let {
                throw ApiException(PayErrorCode.PAY_ADVANCE_IN_USE, mapOf("advance" to advance.number, "document" to it))
            }
        }
    }

    /** The account of the role ADVANCES, read shared, when some advance has none yet (fixed at its first payment). */
    private fun advancesAccountFor(rows: Collection<AdvanceService.Locked>): UUID? =
        if (rows.any { it.accountId == null }) {
            systemAccounts.accountForShare(ROLE_ADVANCES)
                ?: throw ApiException(PayErrorCode.PAY_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_ADVANCES))
        } else {
            null
        }

    /**
     * UC-PAY-072, the counterpart of UC-PAY-025: the reference of a posted ACH or electronic payment of a salary advance, set or
     * changed until the payment's entry is matched or payroll counts the advance. The step and flow numbers are the use case's.
     */
    @Transactional
    fun setReference(
        id: UUID,
        expectedVersion: Long,
        reference: String,
        session: CurrentSession,
    ): EmployeePaymentResponse {
        // Step 3: the payment locked; posted (E3), a transfer (E7), at the version read (E4); then its advance.
        val row = find(id, lock = true) ?: throw notFound()
        if (row.status != PaymentStatus.CONTABILIZADO) {
            throw ApiException(PayErrorCode.PAY_PAYMENT_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        val kind = SupplierPaymentService.voucherKindOf(row.method)
        if (kind == null || kind == VoucherKind.CHEQUE) {
            throw ApiException(PayErrorCode.PAY_REFERENCE_METHOD, mapOf("method" to row.method.name))
        }
        val locked = advances.lockAll(linesOf(id))
        val advance = locked.values.singleOrNull()
        if (advance == null || advance.kind != AdvanceKind.SUELDO) {
            throw ApiException(PayErrorCode.PAY_REFERENCE_METHOD, mapOf("method" to row.method.name))
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        // Step 4: frozen while payroll counts the advance (E5, BR-PAY-054), then, the entry locked, from its first match (BR-PAY-029).
        salary.claimedBy(advance.id)?.let {
            throw ApiException(PayErrorCode.PAY_REFERENCE_FROZEN, mapOf("reason" to "PAYROLL", "document" to it))
        }
        val entryId = checkNotNull(row.entryId) { "a posted payment has its entry (supplier_payment_entry_ck)" }
        checkNotNull(postings.lockEntry(entryId)) { "a foreign key" }
        if (bankReconciliations.matches(listOf(entryId)).isNotEmpty()) {
            throw ApiException(PayErrorCode.PAY_REFERENCE_FROZEN, mapOf("reason" to "RECONCILED"))
        }
        // Step 5: the reference, once per bank account and kind (E6, BR-TRE-018); the old one released.
        bankReferences.replace(row.bankAccountId, kind, reference, DocumentRef(DocumentType.SUPPLIER_PAYMENT, id), session.userId)
        val now = clock.instant()
        setStatus(
            row,
            "reference = :reference, reference_set_at = :setAt, reference_set_by = :user",
            mapOf("reference" to reference, "setAt" to now.toSqlTimestamp()),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_payment.reference",
                entityType = "supplier_payment",
                entityId = id,
                before = mapOf("number" to row.number, "reference" to row.reference),
                after = mapOf("number" to row.number, "reference" to reference, "setAt" to now.toString()),
            ),
        )
        return get(id, session)
    }

    private fun pending(
        id: UUID,
        expectedVersion: Long,
    ): Row {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.status != PaymentStatus.PENDIENTE_APROBACION) {
            throw ApiException(PayErrorCode.PAY_PAYMENT_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        return row
    }

    private fun setStatus(
        row: Row,
        assignments: String,
        params: Map<String, Any?>,
        session: CurrentSession,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE supplier_payment SET $assignments, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = :status",
                ).params(
                    params +
                        mapOf(
                            "now" to clock.instant().toSqlTimestamp(),
                            "user" to session.userId,
                            "tenant" to TenantContext.require(),
                            "id" to row.id,
                            "version" to row.version,
                            "status" to row.status.name,
                        ),
                ).update()
        check(updated == 1) { "the payment was locked, so the conditional update must find it" }
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun linesOf(id: UUID): List<UUID> =
        jdbc
            .sql(
                "SELECT advance_id FROM supplier_payment_line WHERE tenant_id = :tenant AND payment_id = :id AND kind = 'ANTICIPO' " +
                    "ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> rs.getObject("advance_id", UUID::class.java) }
            .list()

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql(
                "SELECT id, number, status, employee_id, bank_account_id, bank_ledger_account_id, method, reference, payment_date, " +
                    "bank_amount, current_round_id, entry_id, payee_fingerprint, version, created_by FROM supplier_payment " +
                    "WHERE tenant_id = :tenant AND id = :id AND payee_kind = 'EMPLOYEE'" + if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> rowOf(rs) }
            .optional()
            .orElse(null)

    private fun response(
        row: Row,
        session: CurrentSession,
    ): EmployeePaymentResponse = responses(listOf(row), session).single()

    /** The rows' answers, the employees, rounds and people read together for the page. */
    private fun responses(
        rows: List<Row>,
        session: CurrentSession,
    ): List<EmployeePaymentResponse> {
        val people = employees.byIds(rows.map { it.employeeId }.distinct())
        val rounds = approvals.summaries(rows.map { it.roundId })

        // BR-APR-008 (UX-19): a payment waiting for an approval the session may give, from which segregation bars it (BR-APR-002).
        val open = approvals.openAmong(rounds.values.filter { it.status == RoundStatus.OPEN }.map { it.id }, session.userId)
        val mayApprove = PayPermissions.PAYMENT_APPROVE in session.permissions
        val names =
            actors.namesOf(
                (rows.map { it.createdBy } + rounds.values.mapNotNull { it.closedBy }).toSet(),
            )
        return rows.map { row ->
            val round = checkNotNull(rounds[row.roundId]) { "a payment's round exists (a foreign key)" }
            val decided = round.status == RoundStatus.APPROVED || round.status == RoundStatus.REJECTED
            responseOf(
                row,
                checkNotNull(people[row.employeeId]) { "a foreign key" },
                PaymentRoundRef(
                    number = round.number,
                    status = round.status.name,
                    stepCount = round.stepCount,
                    submittedBy = round.submittedBy,
                    closedBy = round.closedBy,
                    rejectionReason = round.reason,
                ),
                InvoicePerson(row.createdBy, names[row.createdBy]),
                if (decided) round.closedBy?.let { InvoicePerson(it, names[it]) } else null,
                if (decided) round.closedAt else null,
                open.barredFor(row.roundId) { mayApprove },
            )
        }
    }

    /** UC-PAY-069. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: EmployeePaymentFilter,
        session: CurrentSession,
    ): ListResponse<EmployeePaymentResponse> {
        val conditions = mutableListOf("p.tenant_id = :tenant", "p.payee_kind = 'EMPLOYEE'")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.employeeId?.let {
            conditions += "p.employee_id = :employee"
            params["employee"] = it
        }
        if (filter.statuses.isNotEmpty()) {
            conditions += "p.status = ANY(:statuses)"
            params["statuses"] =
                SqlArrayValue(
                    "text",
                    *filter.statuses
                        .distinct()
                        .map { it.name }
                        .toTypedArray(),
                )
        }
        filter.from?.let {
            conditions += "p.payment_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "p.payment_date <= :to"
            params["to"] = it
        }
        filter.q?.let { text ->
            conditions += "(p.number ILIKE :q ESCAPE '\\' OR p.reference ILIKE :q ESCAPE '\\' OR p.employee_id = ANY(:matching))"
            params["q"] = "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            params["matching"] = SqlArrayValue("uuid", *employees.idsMatching(text).toTypedArray())
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "paymentDate" -> "p.payment_date$direction, p.number$direction"
                    "number" -> "p.number$direction"
                    "bankAmount" -> "p.bank_amount$direction"
                    else -> error("not a sortable field: ${key.field}")
                }
            } + ", p.id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT p.id, p.number, p.status, p.employee_id, p.bank_account_id, p.bank_ledger_account_id, p.method, p.reference, " +
                        "p.payment_date, p.bank_amount, p.current_round_id, p.entry_id, p.payee_fingerprint, p.version, p.created_by " +
                        "FROM supplier_payment p WHERE ${conditions.joinToString(" AND ")} ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> rowOf(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size), session), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    private fun rowOf(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            status = PaymentStatus.valueOf(rs.getString("status")),
            employeeId = rs.getObject("employee_id", UUID::class.java),
            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
            bankLedgerAccountId = rs.getObject("bank_ledger_account_id", UUID::class.java),
            method = PaymentMethod.valueOf(rs.getString("method")),
            reference = rs.getString("reference"),
            paymentDate = rs.getObject("payment_date", LocalDate::class.java),
            bankAmount = rs.getLong("bank_amount"),
            roundId = rs.getObject("current_round_id", UUID::class.java),
            entryId = rs.getObject("entry_id", UUID::class.java),
            fingerprint = rs.getString("payee_fingerprint"),
            version = rs.getLong("version"),
            createdBy = rs.getObject("created_by", UUID::class.java),
        )

    private fun responseOf(
        row: Row,
        employee: EmployeeRef,
        round: PaymentRoundRef,
        preparedBy: InvoicePerson,
        decidedBy: InvoicePerson?,
        decidedAt: Instant?,
        barred: Barred?,
    ): EmployeePaymentResponse {
        val ids = linesOf(row.id)
        val views = salaryStates.of(ids)
        val numbers =
            jdbc
                .sql("SELECT id, number, amount, kind FROM advance WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY number, id")
                .param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ ->
                    val id = rs.getObject("id", UUID::class.java)
                    val view = views[id]
                    EmployeePaymentAdvance(
                        id,
                        rs.getString("number"),
                        rs.getLong("amount"),
                        AdvanceKind.valueOf(rs.getString("kind")),
                        view?.discountDate,
                        view?.confirmed,
                        view?.payroll,
                    )
                }.list()
        val fundLines = fundLinesOf(row.id)
        val fundNames = fundLines.associate { it.first to funds.find(it.first)?.name.orEmpty() }
        val entry = row.entryId?.let { postings.states(listOf(it))[it] }
        return EmployeePaymentResponse(
            id = row.id,
            number = row.number,
            status = row.status,
            employee = EmployeePaymentEmployee(employee.id, employee.code, employee.name),
            bankAccountId = row.bankAccountId,
            method = row.method,
            reference = row.reference,
            paymentDate = row.paymentDate,
            bankAmount = row.bankAmount,
            advances = numbers,
            funds = fundLines.map { EmployeePaymentFund(it.first, fundNames.getValue(it.first), it.second) },
            entry = entry?.let { InvoiceEntryRef(it.id, it.number, it.status) },
            round = round,
            preparedBy = preparedBy,
            decidedBy = decidedBy,
            decidedAt = decidedAt,
            barred = barred,
            version = row.version,
        )
    }

    companion object {
        const val ENTITY = "supplier_payment"
        const val EMPLOYEE_ID = "employeeId"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val METHOD = "method"
        const val REFERENCE = "reference"
        const val PAYMENT_DATE = "paymentDate"
        private const val EMPLOYEE_ACTIVE = "ACTIVO"
        private const val ROLE_ADVANCES = "ADVANCES"
        private const val MAX_CONCEPT = 200
        private const val MAX_LINE_TEXT = 200
        val ALLOWED_METHODS = listOf(PaymentMethod.CHEQUE, PaymentMethod.ACH, PaymentMethod.ELECTRONICO)

        /** BR-PAY-044: the employee is active and, for an electronic method, has bank details another person verified. */
        internal fun checkEmployee(
            employee: EmployeeRef,
            method: PaymentMethod,
        ) {
            if (employee.status != EMPLOYEE_ACTIVE) {
                throw ApiException(PayErrorCode.PAY_EMPLOYEE_NOT_ACTIVE, mapOf("employee" to employee.code, "status" to employee.status))
            }
            if (method.electronic && !(employee.bankVerified && employee.bankCode != null)) {
                throw ApiException(PayErrorCode.PAY_BANK_NOT_VERIFIED, mapOf("method" to method.name))
            }
        }

        /** BR-PAY-020: the payee as UC-PAY-007 shows it, the employee's name and bank details. */
        internal fun fingerprintOf(employee: EmployeeRef): String =
            SupplierPaymentService.fingerprintOf(
                PaymentPayee(
                    beneficiary = employee.name,
                    bankName = employee.bankName,
                    bankCode = employee.bankCode,
                    bankAccountType = employee.bankAccountType.orEmpty(),
                    bankAccountNumber = employee.bankAccountNumber,
                    bankVerified = employee.bankVerified,
                    paymentMethod = PaymentMethod.CHEQUE,
                ),
            )
    }
}
