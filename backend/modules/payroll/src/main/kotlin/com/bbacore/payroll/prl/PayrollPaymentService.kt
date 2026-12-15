package com.bbacore.payroll.prl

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
import com.bbacore.partners.api.Employees
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankAccounts
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PRL-026..029 (BR-PRL-033): the payment of an approved run, its bank file, its payslips and its void. Locks, in the order of the
 * run's own service (the period `FOR NO KEY UPDATE`, then the run), then the employees in id order (their bank details cannot change
 * or lose their verification under the payment), then the bank account (`BankAccounts.markUsed`, `FOR NO KEY UPDATE`), then the
 * posting; the void locks the period and the run, voids the entry (`Postings.voidFor` holds the reconciliation, BR-TRE-013), then moves
 * the payment and the run. The database proves the payment again for every writer (`V20261212076000__prl_payroll_payment`).
 *
 * The entry EG never reads the run's entry PL: it debits `SALARIES_PAYABLE` per the branch, cost centre and business line of the run's
 * own lines, for each one's net, and credits the bank for the net. A run's entry holds at most 500 lines (BR-PRL-031), and the payment's
 * proof leans only on the run's figures and lines.
 */
@Service
internal class PayrollPaymentService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val runs: PayrollRunService,
    private val postings: Postings,
    private val systemAccounts: SystemAccounts,
    private val employees: Employees,
    private val bankAccounts: BankAccounts,
) {
    private class Payment(
        val id: UUID,
        val recordedBy: UUID,
    )

    /** One employee's net of the run, with the employee partner it is paid to. */
    private class Net(
        val employeeId: UUID,
        val code: String,
        val net: Long,
    )

    // ---- UC-PRL-026 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun pay(
        id: UUID,
        request: PayrollPaymentRequest,
        session: CurrentSession,
    ): PayrollRunResponse {
        val (run, _) = runs.lockRun(id)
        if (run.status != RunStatus.CERRADA) throw runs.statusInvalid(run) // E2
        // E7, BR-PRL-040: the payer is none of the four who prepared, reviewed, approved and closed the run (the database proves it too).
        payerRole(run, session.userId)?.let { throw ApiException(PrlErrorCode.PRL_PAYER_NOT_INDEPENDENT, mapOf("role" to it)) }
        if (request.date < run.periodEnd) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to run.periodEnd.toString()))),
            )
        }
        val bank =
            bankAccounts.find(listOf(request.bankAccountId))[request.bankAccountId]
                ?: throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_NOT_FOUND)
        if (!bank.active) throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_INACTIVE) // E3
        if (bank.currency != CURRENCY) throw refuse(BANK_ACCOUNT, FieldErrorCode.NOT_ALLOWED_VALUE) // E3
        if (run.net <= 0) throw ApiException(PrlErrorCode.PRL_RUN_EMPTY)

        // E4: the bank details of every employee of the run, locked in id order so they cannot change under the payment.
        val nets = netsOf(run.id)
        val locked = employees.lockAll(nets.map { it.employeeId })
        val unverified = nets.filter { locked[it.employeeId]?.bankVerified != true }.map { it.code }
        if (unverified.isNotEmpty()) {
            throw ApiException(PrlErrorCode.PRL_BANK_NOT_VERIFIED, mapOf("employees" to unverified.take(MAX_LISTED)))
        }

        val salariesPayable =
            systemAccounts.accountFor(SALARIES_PAYABLE)
                ?: throw ApiException(PrlErrorCode.PRL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to SALARIES_PAYABLE))
        val groups = dimensionNets(run.id)
        if (groups.size + 1 > PayrollRunEntry.MAX_LINES) {
            throw ApiException(PrlErrorCode.PRL_ENTRY_TOO_LARGE, mapOf("lines" to groups.size + 1, "maximum" to PayrollRunEntry.MAX_LINES))
        }
        check(groups.sumOf { it.amount } == run.net) { "the run's net per dimension adds up to its net" }

        val marked = checkNotNull(bankAccounts.markUsed(bank.id, bank.ledgerAccountId, session.userId)) { "a foreign key" }
        if (!marked.active) throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_INACTIVE)
        if (marked.ledgerAccountId != bank.ledgerAccountId) throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_NOT_FOUND)

        val paymentId = UuidV7.generate(clock.instant())
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.PAYROLL_PAYMENT, paymentId),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = request.date,
                    concept = "Pago de planilla ${run.number} · ${run.periodMonth}".take(MAX_CONCEPT),
                    reference = run.number,
                    lines =
                        groups.map { group ->
                            PostingLine(
                                accountId = salariesPayable,
                                debit = group.amount,
                                credit = 0,
                                description = "${run.number} · $SALARIES_PAYABLE".take(MAX_CONCEPT),
                                branchId = group.branchId,
                                costCenterId = group.costCentreId,
                                businessLineId = group.businessLineId,
                            )
                        } +
                            PostingLine(
                                accountId = bank.ledgerAccountId,
                                debit = 0,
                                credit = run.net,
                                description = "${bank.name} · ${run.number}".take(MAX_CONCEPT),
                            ),
                    actor = session.userId,
                ),
            )
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO payroll_payment (id, tenant_id, run_id, bank_account_id, payment_date, amount, transfer_amount, " +
                    "transfer_reference, status, entry_id, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :run, " +
                    ":bank, :date, :amount, :amount, :reference, 'PAGADO', :entry, :now, :user, :now, :user)",
            ).param("id", paymentId)
            .param("tenant", TenantContext.require())
            .param("run", run.id)
            .param("bank", bank.id)
            .param("date", request.date)
            .param("amount", run.net)
            // The whole net goes by transfer until the cheques of UC-PRL-026 are built; the reference is the run's number, as the
            // migration's backfill gave the earlier payments.
            .param("reference", run.number)
            .param("entry", entry.id)
            .param("now", now)
            .param("user", session.userId)
            .update()
        runs.update(run, "status = 'PAGADA'", emptyMap(), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_payment.create",
                entityType = ENTITY,
                entityId = paymentId,
                before = mapOf("run" to run.number, "status" to run.status.name),
                after =
                    mapOf(
                        "run" to run.number,
                        "status" to RunStatus.PAGADA.name,
                        "amount" to run.net,
                        "date" to request.date.toString(),
                        "bankAccount" to bank.name,
                        "entry" to entry.number,
                    ),
            ),
        )
        return runs.get(id, session)
    }

    // ---- UC-PRL-027 ---------------------------------------------------------------------------------------------------------

    /**
     * The file the bank pays from: one row per employee with a net above 0, with the details the employee's record holds now. Not
     * stored; it writes an audit event, so the transaction is not read-only. An employee whose details lost their verification after
     * the payment is not paid from a file: the answer is `PRL_BANK_NOT_VERIFIED`, as at the payment.
     */
    @Transactional
    fun bankFile(
        id: UUID,
        session: CurrentSession,
    ): Csv {
        val run = runs.read(id, lock = false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (run.status != RunStatus.PAGADA) throw runs.statusInvalid(run) // E2
        val nets = netsOf(run.id).filter { it.net > 0 }
        val details = employees.byIds(nets.map { it.employeeId })
        val unverified = nets.filter { details[it.employeeId]?.bankVerified != true }.map { it.code }
        if (unverified.isNotEmpty()) {
            throw ApiException(PrlErrorCode.PRL_BANK_NOT_VERIFIED, mapOf("employees" to unverified.take(MAX_LISTED)))
        }
        val csv = Csv().row("Cuenta", "Tipo de cuenta", "Nombre", "Monto", "Referencia")
        nets.forEach { net ->
            val employee = checkNotNull(details[net.employeeId])
            csv.row(employee.bankAccountNumber, employee.bankAccountType, employee.name, Csv.money(net.net), run.number)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_payment.export",
                entityType = ENTITY,
                entityId = liveOrLastPayment(run.id),
                before = null,
                after = mapOf("run" to run.number, "rows" to nets.size, "total" to nets.sumOf { it.net }),
            ),
        )
        return csv
    }

    // ---- UC-PRL-028 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun payslips(
        id: UUID,
        employeeId: UUID?,
    ): PayslipsResponse {
        val run = runs.read(id, lock = false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (run.status != RunStatus.CERRADA && run.status != RunStatus.PAGADA) throw runs.statusInvalid(run) // E2
        val staff = runs.staff(run.id).filter { employeeId == null || it.fileId == employeeId }
        val paidOn =
            jdbc
                .sql("SELECT payment_date FROM payroll_payment WHERE tenant_id = :tenant AND run_id = :run AND status = 'PAGADO'")
                .param("tenant", TenantContext.require())
                .param("run", run.id)
                .query(LocalDate::class.java)
                .optional()
                .orElse(null)
        return PayslipsResponse(
            runId = run.id,
            number = run.number,
            periodMonth = run.periodMonth.toString(),
            periodStart = run.periodStart,
            periodEnd = run.periodEnd,
            kind = run.kind,
            frequency = run.frequency,
            status = run.status,
            paymentDate = paidOn,
            payslips = staff,
        )
    }

    // ---- UC-PRL-029 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): PayrollRunResponse {
        val (run, _) = runs.lockRun(id)
        val payment = livePayment(run.id)
        if (run.status != RunStatus.PAGADA || payment == null) throw runs.statusInvalid(run)
        refuseVoidByAuthor(DocumentType.PAYROLL_PAYMENT, payment.recordedBy, session.userId) // E2, BR-APR-007: the recorder
        runs.versionCheck(run, expectedVersion)
        // E2: the reconciliation's holds answer inside the void (BR-TRE-013, TRE_ENTRY_RECONCILED).
        postings.voidFor(DocumentRef(DocumentType.PAYROLL_PAYMENT, payment.id), reason, session.userId)
        val now = clock.instant().toSqlTimestamp()
        val moved =
            jdbc
                .sql(
                    "UPDATE payroll_payment SET status = 'ANULADO', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 WHERE tenant_id = :tenant AND id = :id " +
                        "AND status = 'PAGADO'",
                ).param("reason", reason)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", payment.id)
                .update()
        check(moved == 1) { "the run is locked, so its live payment is the one read" }
        runs.update(run, "status = 'CERRADA'", emptyMap(), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_payment.void",
                entityType = ENTITY,
                entityId = payment.id,
                before = mapOf("run" to run.number, "status" to run.status.name),
                after = mapOf("run" to run.number, "status" to RunStatus.CERRADA.name, "reason" to reason, "amount" to run.net),
                severity = AuditSeverity.WARNING,
            ),
        )
        return runs.get(id, session)
    }

    // ---- reading ------------------------------------------------------------------------------------------------------------

    /** The role the payer held on the run, if any (BR-PRL-040): the first of preparer, reviewer, approver and closer. */
    private fun payerRole(
        run: PayrollRunService.Run,
        payer: UUID,
    ): String? =
        when (payer) {
            run.preparedBy -> "PREPARER"
            run.reviewedBy -> "REVIEWER"
            run.approvedBy -> "APPROVER"
            run.closedBy -> "CLOSER"
            else -> null
        }

    private fun livePayment(runId: UUID): Payment? =
        jdbc
            .sql("SELECT id, created_by FROM payroll_payment WHERE tenant_id = :tenant AND run_id = :run AND status = 'PAGADO'")
            .param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ -> Payment(rs.getObject("id", UUID::class.java), rs.getObject("created_by", UUID::class.java)) }
            .optional()
            .orElse(null)

    /** The entity an export is audited under: the run's live payment (a paid run has one). */
    private fun liveOrLastPayment(runId: UUID): UUID = checkNotNull(livePayment(runId)) { "a paid run has its live payment" }.id

    /** Each employee's net of the run: the gross concepts less the worker's IGSS, the ISR and the store deductions. */
    private fun netsOf(runId: UUID): List<Net> =
        jdbc
            .sql(
                "SELECT f.employee_id, f.employee_code, sum(CASE WHEN l.concept = ANY(:gross) THEN l.amount " +
                    "WHEN l.concept = ANY(:deductions) THEN -l.amount ELSE 0 END) AS net " +
                    "FROM payroll_run_line l JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                    "WHERE l.tenant_id = :tenant AND l.run_id = :run GROUP BY f.employee_id, f.employee_code " +
                    "ORDER BY f.employee_code, f.employee_id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .param("gross", SqlArrayValue("text", *Computation.GROSS.toTypedArray()))
            .param("deductions", SqlArrayValue("text", *Computation.DEDUCTIONS.toTypedArray()))
            .query { rs, _ ->
                Net(rs.getObject("employee_id", UUID::class.java), rs.getString("employee_code"), rs.getLong("net"))
            }.list()

    private class DimensionNet(
        val branchId: UUID?,
        val costCentreId: UUID?,
        val businessLineId: UUID?,
        val amount: Long,
    )

    /**
     * The run's net per branch, cost centre and business line: what the run's entry PL credited `SALARIES_PAYABLE` with, which the
     * payment cancels where it was raised. Read from the run's lines, one aggregate, never from the entry.
     */
    private fun dimensionNets(runId: UUID): List<DimensionNet> =
        jdbc
            .sql(
                "SELECT branch_id, cost_centre_id, business_line_id, sum(CASE WHEN concept = ANY(:gross) THEN amount " +
                    "WHEN concept = ANY(:deductions) THEN -amount ELSE 0 END) AS net FROM payroll_run_line " +
                    "WHERE tenant_id = :tenant AND run_id = :run GROUP BY branch_id, cost_centre_id, business_line_id " +
                    "ORDER BY branch_id, cost_centre_id NULLS FIRST, business_line_id NULLS FIRST",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .param("gross", SqlArrayValue("text", *Computation.GROSS.toTypedArray()))
            .param("deductions", SqlArrayValue("text", *Computation.DEDUCTIONS.toTypedArray()))
            .query { rs, _ ->
                DimensionNet(
                    rs.getObject("branch_id", UUID::class.java),
                    rs.getObject("cost_centre_id", UUID::class.java),
                    rs.getObject("business_line_id", UUID::class.java),
                    rs.getLong("net"),
                )
            }.list()
            .filter { it.amount != 0L }
            .onEach { check(it.amount > 0) { "a dimension of the run nets below zero, which its approval refused" } }

    private fun refuse(
        field: String,
        code: FieldErrorCode,
    ) = ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field, code)))

    companion object {
        const val ENTITY = "payroll_payment"
        private const val DATE = "date"
        private const val BANK_ACCOUNT = "bankAccountId"
        private const val CURRENCY = "GTQ"
        private const val SALARIES_PAYABLE = "SALARIES_PAYABLE"
        private const val ENTRY_TYPE = "EG"
        private const val MAX_CONCEPT = 200
        private const val MAX_LISTED = 100
    }
}
