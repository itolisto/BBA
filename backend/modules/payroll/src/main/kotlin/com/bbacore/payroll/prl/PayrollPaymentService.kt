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
import com.bbacore.treasury.api.BankReferences
import com.bbacore.treasury.api.VoucherKind
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PRL-026..029 (BR-PRL-033, BR-PRL-040): the payment of a closed run (one transfer for the employees paid by transfer, one cheque
 * for each employee paid by cheque), its bank file, its payslips and its void. Locks, in the order of the run's own service (the period
 * `FOR NO KEY UPDATE`, then the run), then the labour files of the run's employees `FOR SHARE` in id order (their payment method
 * cannot change under the payment), the transfer employees' bank details in id order (they cannot change or lose their verification),
 * the bank account (`BankAccounts.markUsed`, `FOR NO KEY UPDATE`), the bank references (the transfer's, then the cheques' by employee
 * id), then the posting; the void locks the period and the run, voids the entry (`Postings.voidFor` holds the reconciliation,
 * BR-TRE-013), frees the transfer's reference (the cheque numbers stay claimed, BR-TRE-018), then moves the payment and the run. The
 * database proves the payment again for every writer (`V20261214510100__prl_run_flow_v270`).
 *
 * The entry EG never reads the run's entry PL: it debits `SALARIES_PAYABLE` per the branch, cost centre and business line of the run's
 * own lines, for each one's net, and credits the bank with one line for the transfer total and one line for each cheque (BR-TRE-011).
 * A run's entry holds at most 500 lines (BR-PRL-031), and the payment's proof leans only on the run's figures and lines.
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
    private val bankReferences: BankReferences,
    private val lots: PayrollLotService,
    private val lotPayments: PayrollLotPaymentService,
) {
    private class Payment(
        val id: UUID,
        val recordedBy: UUID,
        val transferReference: String?,
    )

    /** One employee's net of the run: the labour file, the employee partner it is paid to and the net. */
    private class Net(
        val fileId: UUID,
        val employeeId: UUID,
        val code: String,
        val net: Long,
    )

    // ---- UC-PRL-026 ---------------------------------------------------------------------------------------------------------

    /** A run built with lots is paid, read and voided by lot: the call without a `lotId` names the field (BR-PRL-051). */
    private fun refuseLotRun(runId: UUID) {
        if (lots.lotsOf(runId).isNotEmpty()) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError("lotId", FieldErrorCode.REQUIRED)))
        }
    }

    @Transactional
    fun pay(
        id: UUID,
        request: PayrollPaymentRequest,
        session: CurrentSession,
    ): PayrollRunResponse {
        // BR-PRL-051 (V338:Q5): an approved run is paid by its lots; the payment of the run whole stays for the runs built before them.
        request.lotId?.let { return lotPayments.pay(id, it, request, session) }
        val (run, _) = runs.lockRun(id)
        refuseLotRun(run.id)
        // E2: a run is paid once closed; an advance (`ANTICIPO`, T-PRL P2) is paid from its approval and never closes (BR-PRL-021).
        val advance = run.kind == RunKind.ANTICIPO
        if (run.status != (if (advance) RunStatus.APROBADA else RunStatus.CERRADA)) throw runs.statusInvalid(run)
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

        // E3, E6: each employee's method, read now with the labour files held FOR SHARE so no change of it commits under the payment.
        val payable = netsOf(run.id).filter { it.net > 0 }
        check(payable.sumOf { it.net } == run.net) { "the run's net is the sum of its employees' nets, none below zero" }
        // An advance is paid whole by transfer, never by cheque (the guard of `payroll_payment` proves it): every employee is a transfer one.
        val methods = if (advance) emptyMap() else lockMethods(payable.map { it.fileId })
        if (advance && request.cheques.isNotEmpty()) {
            val codes = payable.associate { it.employeeId to it.code }
            throw ApiException(
                PrlErrorCode.PRL_CHEQUES_MISMATCH,
                mapOf(
                    "employees" to
                        request.cheques
                            .map { codes[it.employeeId] ?: it.employeeId.toString() }
                            .sorted()
                            .take(MAX_LISTED),
                ),
            )
        }
        val chequeEmployees = payable.filter { methods[it.fileId] == PaymentMethod.CHEQUE }
        val transferEmployees = payable.filter { methods[it.fileId] != PaymentMethod.CHEQUE }
        val transferTotal = transferEmployees.sumOf { it.net }
        val reference = request.transferReference
        if (transferTotal > 0 && reference == null) throw refuse(TRANSFER_REFERENCE, FieldErrorCode.REQUIRED)
        if (transferTotal == 0L && reference != null) throw refuse(TRANSFER_REFERENCE, FieldErrorCode.NOT_ALLOWED_VALUE)
        val chequeFor = chequesMatch(request.cheques, chequeEmployees, payable)

        // E4: the bank details of the employees paid by transfer, locked in id order so they cannot change under the payment.
        val locked = employees.lockAll(transferEmployees.map { it.employeeId })
        val unverified = transferEmployees.filter { locked[it.employeeId]?.bankVerified != true }.map { it.code }
        if (unverified.isNotEmpty()) {
            throw ApiException(PrlErrorCode.PRL_BANK_NOT_VERIFIED, mapOf("employees" to unverified.take(MAX_LISTED)))
        }

        // The EG debits what the run's entry PL credited: `SALARIES_PAYABLE` for a run, `PAYROLL_ADVANCES` for an advance (BR-PRL-031).
        val debitRole = if (advance) PAYROLL_ADVANCES else SALARIES_PAYABLE
        val salariesPayable =
            systemAccounts.accountFor(debitRole)
                ?: throw ApiException(PrlErrorCode.PRL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to debitRole))
        val groups = dimensionNets(run.id)
        val lineCount = groups.size + (if (transferTotal > 0) 1 else 0) + chequeFor.size // E9
        if (lineCount > PayrollRunEntry.MAX_LINES) {
            throw ApiException(PrlErrorCode.PRL_ENTRY_TOO_LARGE, mapOf("lines" to lineCount, "maximum" to PayrollRunEntry.MAX_LINES))
        }
        check(groups.sumOf { it.amount } == run.net) { "the run's net per dimension adds up to its net" }

        val marked = checkNotNull(bankAccounts.markUsed(bank.id, bank.ledgerAccountId, session.userId)) { "a foreign key" }
        if (!marked.active) throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_INACTIVE)
        if (marked.ledgerAccountId != bank.ledgerAccountId) throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_NOT_FOUND)

        // E8: the bank references (BR-TRE-018): the transfer's first, then the cheques' by employee id; one in use answers treasury's code.
        val paymentId = UuidV7.generate(clock.instant())
        val document = DocumentRef(DocumentType.PAYROLL_PAYMENT, paymentId)
        if (reference != null) bankReferences.claim(bank.id, VoucherKind.TRANSFERENCIA, reference, document, session.userId)
        chequeFor.forEach { cheque -> bankReferences.claim(bank.id, VoucherKind.CHEQUE, cheque.number, document, session.userId) }

        val bankLines =
            listOfNotNull(
                reference?.let {
                    PostingLine(
                        accountId = bank.ledgerAccountId,
                        debit = 0,
                        credit = transferTotal,
                        description = "${bank.name} · $it".take(MAX_CONCEPT),
                    )
                },
            ) +
                chequeFor.map { cheque ->
                    PostingLine(
                        accountId = bank.ledgerAccountId,
                        debit = 0,
                        credit = cheque.net,
                        description = "${bank.name} · cheque ${cheque.number} · ${cheque.code}".take(MAX_CONCEPT),
                    )
                }
        val entry =
            postings.post(
                PostingCommand(
                    document = document,
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = request.date,
                    concept =
                        (if (advance) "Pago de anticipo" else "Pago de planilla") +
                            " ${run.number} · ${run.periodMonth}"
                                .take(MAX_CONCEPT),
                    reference = run.number,
                    lines =
                        groups.map { group ->
                            PostingLine(
                                accountId = salariesPayable,
                                debit = group.amount,
                                credit = 0,
                                description = "${run.number} · $debitRole".take(MAX_CONCEPT),
                                branchId = group.branchId,
                                costCenterId = group.costCentreId,
                                businessLineId = group.businessLineId,
                            )
                        } + bankLines,
                    actor = session.userId,
                ),
            )
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO payroll_payment (id, tenant_id, run_id, bank_account_id, payment_date, amount, transfer_amount, " +
                    "transfer_reference, status, entry_id, created_at, created_by, updated_at, updated_by) VALUES (:id, :tenant, :run, " +
                    ":bank, :date, :amount, :transfer, :reference, 'PAGADO', :entry, :now, :user, :now, :user)",
            ).param("id", paymentId)
            .param("tenant", TenantContext.require())
            .param("run", run.id)
            .param("bank", bank.id)
            .param("date", request.date)
            .param("amount", run.net)
            .param("transfer", transferTotal)
            .param("reference", reference)
            .param("entry", entry.id)
            .param("now", now)
            .param("user", session.userId)
            .update()
        chequeFor.forEach { cheque ->
            jdbc
                .sql(
                    "INSERT INTO payroll_payment_cheque (id, tenant_id, payment_id, payroll_employee_id, cheque_number, amount, " +
                        "created_at, created_by) VALUES (:id, :tenant, :payment, :file, :number, :amount, :now, :user)",
                ).param("id", UuidV7.generate(clock.instant()))
                .param("tenant", TenantContext.require())
                .param("payment", paymentId)
                .param("file", cheque.fileId)
                .param("number", cheque.number)
                .param("amount", cheque.net)
                .param("now", now)
                .param("user", session.userId)
                .update()
        }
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
                        "transferTotal" to transferTotal,
                        "transferCount" to transferEmployees.size,
                        "transferReference" to reference,
                        "chequesTotal" to chequeFor.sumOf { it.net },
                        "chequesCount" to chequeFor.size,
                    ),
            ),
        )
        return runs.get(id, session)
    }

    // ---- UC-PRL-027 ---------------------------------------------------------------------------------------------------------

    /**
     * The file the bank pays from: one row per employee paid by transfer (as the payment recorded it) with a net above 0, with the
     * details the employee's record holds now; the employees paid by cheque are not in it, so its total is the payment's
     * `transfer_amount`. Not stored; it writes an audit event, so the transaction is not read-only. An employee whose details lost
     * their verification after the payment is not paid from a file: the answer is `PRL_BANK_NOT_VERIFIED`, as at the payment.
     */
    @Transactional
    fun bankFile(
        id: UUID,
        lotId: UUID?,
        session: CurrentSession,
    ): Csv {
        lotId?.let { return lotPayments.bankFile(id, it, session) }
        val run = runs.read(id, lock = false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        refuseLotRun(run.id)
        if (run.status != RunStatus.PAGADA) throw runs.statusInvalid(run) // E2
        val payment = checkNotNull(livePayment(run.id)) { "a paid run has its live payment" }
        val byCheque = chequeFiles(payment.id)
        val nets = netsOf(run.id).filter { it.net > 0 && it.fileId !in byCheque }
        val details = employees.byIds(nets.map { it.employeeId })
        val unverified = nets.filter { details[it.employeeId]?.bankVerified != true }.map { it.code }
        if (unverified.isNotEmpty()) {
            throw ApiException(PrlErrorCode.PRL_BANK_NOT_VERIFIED, mapOf("employees" to unverified.take(MAX_LISTED)))
        }
        val reference = payment.transferReference.orEmpty()
        val csv = Csv().row("Cuenta", "Tipo de cuenta", "Nombre", "Monto", "Referencia")
        nets.forEach { net ->
            val employee = checkNotNull(details[net.employeeId])
            csv.row(employee.bankAccountNumber, employee.bankAccountType, employee.name, Csv.money(net.net), reference)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_payment.export",
                entityType = ENTITY,
                entityId = payment.id,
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
        lotId: UUID?,
    ): PayslipsResponse {
        val run = runs.read(id, lock = false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        // BR-PRL-051: the payslips of a lot are the lot's employees', once it is paid; those of a whole run, once it is closed or paid.
        val lot =
            lotId?.let {
                lots.lot(it, lock = false)?.takeIf { l -> l.runId == run.id }
                    ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
            }
        if (lot != null) {
            if (lot.status != LotStatus.PAGADO) {
                throw ApiException(PrlErrorCode.PRL_LOT_STATUS_INVALID, mapOf("status" to lot.status.name)) // E2
            }
        }
        // An approved run with a paid lot reads the paid lots' employees (TC-PRL-028-05); with none paid it reads none (E2).
        val paidFiles =
            if (lot == null && run.status == RunStatus.APROBADA) {
                lots
                    .lotsOf(run.id)
                    .filter { it.status == LotStatus.PAGADO }
                    .flatMap { l -> lots.linesOf(l.id).map { it.fileId } }
                    .toSet()
            } else {
                null
            }
        if (lot == null && run.status != RunStatus.CERRADA && run.status != RunStatus.PAGADA && paidFiles.isNullOrEmpty()) {
            throw runs.statusInvalid(run) // E2
        }
        val inLot = lot?.let { l -> lots.linesOf(l.id).map { it.fileId }.toSet() } ?: paidFiles
        val staff = runs.staff(run.id).filter { (employeeId == null || it.fileId == employeeId) && (inLot == null || it.fileId in inLot) }
        val paidOn =
            jdbc
                .sql(
                    "SELECT payment_date FROM payroll_payment WHERE tenant_id = :tenant AND run_id = :run AND status = 'PAGADO' " +
                        "AND (CAST(:lot AS uuid) IS NULL OR lot_id = CAST(:lot AS uuid)) ORDER BY payment_date DESC, id LIMIT 1",
                ).param("tenant", TenantContext.require())
                .param("run", run.id)
                .param("lot", lotId)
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
        lotId: UUID?,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): PayrollRunResponse {
        lotId?.let { return lotPayments.void(id, it, expectedVersion, reason, session) }
        val (run, _) = runs.lockRun(id)
        refuseLotRun(run.id)
        val payment = livePayment(run.id)
        if (run.status != RunStatus.PAGADA || payment == null) throw runs.statusInvalid(run)
        refuseVoidByAuthor(DocumentType.PAYROLL_PAYMENT, payment.recordedBy, session.userId) // E2, BR-APR-007: the recorder
        runs.versionCheck(run, expectedVersion)
        val advance = run.kind == RunKind.ANTICIPO
        // E2: the reconciliation's holds answer inside the void (BR-TRE-013, TRE_ENTRY_RECONCILED).
        postings.voidFor(DocumentRef(DocumentType.PAYROLL_PAYMENT, payment.id), reason, session.userId)
        // BR-TRE-018, c-82 c: the transfer's reference is free again; the cheques keep their numbers (an own cheque voided keeps its number).
        bankReferences.release(DocumentRef(DocumentType.PAYROLL_PAYMENT, payment.id), VoucherKind.TRANSFERENCIA, session.userId)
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
        // BR-PRL-021, UC-PRL-029 E4: the advance's payment is not voided while a live settlement of the month nets it. Read last, with the
        // settlement `FOR SHARE`, after the lock order of P1 (period, run, entry, payment): a settlement takes the period, then this advance, then
        // its own rows, never the reverse. The database's guard on the run refuses it too, but its text would reach the client as an internal error.
        val back = if (advance) RunStatus.APROBADA else RunStatus.CERRADA
        if (advance) {
            runs
                .liveSettlementOf(
                    run.id,
                )?.let { throw ApiException(PrlErrorCode.PRL_ADVANCE_SETTLED, mapOf("run" to it.toString())) }
        }
        runs.update(run, "status = '${back.name}'", emptyMap(), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_payment.void",
                entityType = ENTITY,
                entityId = payment.id,
                before = mapOf("run" to run.number, "status" to run.status.name),
                after = mapOf("run" to run.number, "status" to back.name, "reason" to reason, "amount" to run.net),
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
            .sql(
                "SELECT id, created_by, transfer_reference FROM payroll_payment " +
                    "WHERE tenant_id = :tenant AND run_id = :run AND status = 'PAGADO'",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ ->
                Payment(
                    rs.getObject("id", UUID::class.java),
                    rs.getObject("created_by", UUID::class.java),
                    rs.getString("transfer_reference"),
                )
            }.optional()
            .orElse(null)

    /** The labour files of a payment's cheques. */
    private fun chequeFiles(paymentId: UUID): Set<UUID> =
        jdbc
            .sql("SELECT payroll_employee_id FROM payroll_payment_cheque WHERE tenant_id = :tenant AND payment_id = :payment")
            .param("tenant", TenantContext.require())
            .param("payment", paymentId)
            .query { rs, _ -> rs.getObject(1, UUID::class.java) }
            .list()
            .toSet()

    /** The labour files [ids] locked `FOR SHARE` in id order, with the payment method each holds now (BR-PRL-033). */
    private fun lockMethods(ids: Collection<UUID>): Map<UUID, PaymentMethod> =
        jdbc
            .sql(
                "SELECT id, payment_method FROM payroll_employee WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR SHARE",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to PaymentMethod.valueOf(rs.getString("payment_method")) }
            .list()
            .toMap()

    /** One cheque to record: the employee's labour file, his code, his net and the number typed. */
    private class Cheque(
        val fileId: UUID,
        val code: String,
        val net: Long,
        val number: String,
    )

    /**
     * E6: the cheques of the body against the employees paid by cheque with a net above 0: one each, none for anyone else. Answers the
     * cheques to record, by employee id (the order their references are claimed in), or `PRL_CHEQUES_MISMATCH` naming the codes.
     */
    private fun chequesMatch(
        given: List<PayrollChequeRequest>,
        expected: List<Net>,
        payable: List<Net>,
    ): List<Cheque> {
        val wanted = expected.associateBy { it.fileId }
        val codes = payable.associate { it.fileId to it.code }
        val repeated = given.groupBy { it.employeeId }.filterValues { it.size > 1 }.keys
        val unexpected = given.map { it.employeeId }.filter { it !in wanted }
        val missing = wanted.keys - given.map { it.employeeId }.toSet()
        val wrong = (missing + unexpected + repeated).distinct()
        if (wrong.isNotEmpty()) {
            val named = wrong.map { codes[it] ?: it.toString() }.sorted().take(MAX_LISTED)
            throw ApiException(PrlErrorCode.PRL_CHEQUES_MISMATCH, mapOf("employees" to named))
        }
        return given
            .map { cheque -> wanted.getValue(cheque.employeeId).let { Cheque(it.fileId, it.code, it.net, cheque.number) } }
            .sortedBy { it.fileId.toString() }
    }

    /** Each employee's net of the run: the gross concepts less the worker's IGSS, the ISR and the advance netted. */
    private fun netsOf(runId: UUID): List<Net> =
        jdbc
            .sql(
                "SELECT f.id AS file_id, f.employee_id, f.employee_code, sum(CASE WHEN l.concept = ANY(:gross) THEN l.amount " +
                    "WHEN l.concept = ANY(:deductions) THEN -l.amount ELSE 0 END) AS net " +
                    "FROM payroll_run_line l JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                    "WHERE l.tenant_id = :tenant AND l.run_id = :run GROUP BY f.id, f.employee_id, f.employee_code " +
                    "ORDER BY f.employee_code, f.id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .param("gross", SqlArrayValue("text", *Computation.GROSS.toTypedArray()))
            .param("deductions", SqlArrayValue("text", *Computation.DEDUCTIONS.toTypedArray()))
            .query { rs, _ ->
                Net(
                    rs.getObject("file_id", UUID::class.java),
                    rs.getObject("employee_id", UUID::class.java),
                    rs.getString("employee_code"),
                    rs.getLong("net"),
                )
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
        private const val TRANSFER_REFERENCE = "transferReference"
        private const val CURRENCY = "GTQ"
        private const val SALARIES_PAYABLE = "SALARIES_PAYABLE"
        private const val PAYROLL_ADVANCES = "PAYROLL_ADVANCES"
        private const val ENTRY_TYPE = "EG"
        private const val MAX_CONCEPT = 200
        private const val MAX_LISTED = 100
    }
}
