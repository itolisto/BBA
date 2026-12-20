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
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.partners.api.Employees
import com.bbacore.payroll.api.SalaryAdvances
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.api.BankReferences
import com.bbacore.treasury.api.VoucherKind
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-PRL-026, UC-PRL-029 (BR-PRL-033, BR-PRL-040, BR-PRL-051, V338:Q5): the payment and the void of a payment lot. Locks, in the order of
 * the run's own service (the period, the run), then the run's lots (`PayrollLotService.lockLotsOf`, the one order a case's release and a
 * return share), the employees of its lines (`Employees.lockAll`), the loans and the
 * applications the lot nets, the bank account (`BankAccounts.markUsed`), the bank references, then the posting; the void locks the period,
 * the run and the lot, voids the entries (`Postings.voidFor`), frees the transfer's reference, then moves the payment, the lot and the run.
 *
 * A lot's payment posts two `PL` entries dated at the period's end: its NOM (document `PAYROLL_PAYMENT`: the earnings, the employer's
 * contributions, the withholdings, the loans, the fees and the advance netted of the lot's lines, the net credited to the bank, one line for
 * the transfer's total and one for each cheque, none with a dimension) and its PROV (document `PAYROLL_LOT`: the four provisions). An
 * advance's lot posts the advance's own `EG` as before, dated the payment's date. The recipients are the submission's snapshot, never read
 * again; an employee whose bank details moved since is refused (`PRL_RECIPIENT_CHANGED`). The database proves every fact again.
 */
@Service
internal class PayrollLotPaymentService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val runs: PayrollRunService,
    private val lots: PayrollLotService,
    private val postings: Postings,
    private val employees: Employees,
    private val bankAccounts: BankAccounts,
    private val bankReferences: BankReferences,
    private val contributionHolds: PayrollContributionHolds,
    private val loans: PayLoanService,
    private val benefitReads: BenefitRunReads,
    private val advances: ObjectProvider<SalaryAdvances>,
    private val advanceLedger: PayrollAdvanceLedger,
) {
    private class Cheque(
        val fileId: UUID,
        val code: String,
        val net: Long,
        val number: String,
    )

    private class Payment(
        val id: UUID,
        val recordedBy: UUID,
        val recordedAt: Instant,
        val entryId: UUID,
        val date: LocalDate,
        val transferReference: String?,
    )

    // ---- UC-PRL-026 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun pay(
        id: UUID,
        lotId: UUID,
        request: PayrollPaymentRequest,
        session: CurrentSession,
    ): PayrollRunResponse {
        val (run, period) = runs.lockRun(id)
        if (run.status != RunStatus.APROBADA) throw runs.statusInvalid(run) // E2
        lots.lockLotsOf(run.id) // the lock order of PayrollLotService.lockLotsOf
        val lot = lots.lot(lotId, lock = true)?.takeIf { it.runId == run.id } ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (lot.status != LotStatus.POR_PAGAR) throw ApiException(PrlErrorCode.PRL_LOT_STATUS_INVALID, mapOf("status" to lot.status.name))
        val advance = run.kind == RunKind.ANTICIPO
        // E7, BR-PRL-040: the payer is none of the run's preparer, reviewer, approver, makers, nor anyone who decided a held case of it.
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
        // BR-PRL-051: every lot of a run is paid from the bank account of its first paid lot.
        if (run.bankAccountId != null && run.bankAccountId != bank.id) {
            throw ApiException(PrlErrorCode.PRL_LOT_BANK_MISMATCH, mapOf("bankAccountId" to run.bankAccountId.toString()))
        }

        val lines = lots.linesOf(lot.id)
        val payable = lines.filter { it.net > 0 }
        check(payable.sumOf { it.net } == lot.amount) { "the lot's amount is the sum of its lines' nets, none below zero" }
        if (advance && request.cheques.isNotEmpty()) throw chequesMismatch(request.cheques.map { it.employeeId }, payable)
        val chequeLines = payable.filter { it.method == PaymentMethod.CHEQUE }
        val transferLines = payable.filter { it.method == PaymentMethod.TRANSFERENCIA }
        val transferTotal = transferLines.sumOf { it.net }
        val reference = request.transferReference
        if (transferTotal > 0 && reference == null) throw refuse(TRANSFER_REFERENCE, FieldErrorCode.REQUIRED)
        if (transferTotal == 0L && reference != null) throw refuse(TRANSFER_REFERENCE, FieldErrorCode.NOT_ALLOWED_VALUE)
        val chequeFor = chequesMatch(request.cheques, chequeLines, payable)

        // E4, BR-PRL-051: the details of the employees paid by transfer, locked in id order, are those of the snapshot and verified.
        val locked = employees.lockAll(transferLines.map { it.partnerId })
        val moved =
            transferLines
                .filter { line ->
                    val employee = locked[line.partnerId]
                    employee?.bankVerified != true ||
                        employee.bankName != line.bankName ||
                        employee.bankAccountType != line.accountType ||
                        employee.bankAccountNumber != line.accountNumber
                }.map { it.code }
        if (moved.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_RECIPIENT_CHANGED, mapOf("employees" to moved.take(MAX_LISTED)))

        // BR-PRL-041 (E9): the cost centre and business line of each line; BR-PRL-035: a month whose contributions are paid takes no lot.
        lots.refuseMissingDimensions(lot.id)
        contributionHolds.refuseLot(lot.id)
        // BR-PRL-046: the loans' balances go down with the lot, locked in id order; BR-PRL-036, BR-PRL-050: the applications it nets.
        val loanLines = loans.lotLines(lot.id)
        val changed = loans.lowerForLines(loanLines, run.id, session.userId)
        if (changed.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_DEDUCTION_CHANGED, mapOf("employees" to changed))
        val netted = benefitReads.lockForLot(run, lot.id)
        runs.refuseOverCeiling(run, period)
        // BR-PRL-056 (E12): a settlement posts only when the account of its advance agrees with the entries already posted on it.
        if (!advance) advanceLedger.requireReconciled(run)

        val entryGroups = if (advance) emptyList() else nomGroups(run, lot)
        val advanceNets = if (advance) dimensionNets(lot.id) else emptyList()
        val lineCount = (if (advance) advanceNets.size else entryGroups.size) + (if (transferTotal > 0) 1 else 0) + chequeFor.size
        if (lineCount > PayrollRunEntry.MAX_LINES) {
            throw ApiException(PrlErrorCode.PRL_ENTRY_TOO_LARGE, mapOf("lines" to lineCount, "maximum" to PayrollRunEntry.MAX_LINES))
        }

        val marked = checkNotNull(bankAccounts.markUsed(bank.id, bank.ledgerAccountId, session.userId)) { "a foreign key" }
        if (!marked.active) throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_INACTIVE)
        if (marked.ledgerAccountId != bank.ledgerAccountId) throw refuse(BANK_ACCOUNT, FieldErrorCode.REFERENCE_NOT_FOUND)

        // E8: the bank references (BR-TRE-018): the transfer's first, then the cheques' by employee id.
        val paymentId = UuidV7.generate(clock.instant())
        val document = DocumentRef(DocumentType.PAYROLL_PAYMENT, paymentId)
        if (reference != null) bankReferences.claim(bank.id, VoucherKind.TRANSFERENCIA, reference, document, session.userId)
        chequeFor.forEach { bankReferences.claim(bank.id, VoucherKind.CHEQUE, it.number, document, session.userId) }

        // One credit line on the bank for the transfer's total and one for each cheque, none with a dimension (BR-TRE-011).
        val bankLines =
            listOfNotNull(
                reference?.let {
                    PostingLine(
                        accountId = bank.ledgerAccountId,
                        debit = 0,
                        credit = transferTotal,
                        description = "${bank.name} · $it · ${request.date}".take(MAX_CONCEPT),
                    )
                },
            ) +
                chequeFor.map {
                    PostingLine(
                        accountId = bank.ledgerAccountId,
                        debit = 0,
                        credit = it.net,
                        description = "${bank.name} · cheque ${it.number} · ${it.code} · ${request.date}".take(MAX_CONCEPT),
                    )
                }
        val entry =
            if (advance) {
                // BR-PRL-055: the cut's asset account; a cut approved before RUN-2 has none and takes the role's.
                val role = run.advanceAccountId ?: lots.accountOf(PAYROLL_ADVANCES)
                postings.post(
                    PostingCommand(
                        document = document,
                        purpose = PostingPurpose.MAIN,
                        type = "EG",
                        date = request.date,
                        concept = "Pago de anticipo ${run.number} · ${run.periodMonth}".take(MAX_CONCEPT),
                        reference = run.number,
                        lines =
                            advanceNets.map {
                                PostingLine(
                                    accountId = role,
                                    debit = it.amount,
                                    credit = 0,
                                    description = "${run.number} · $PAYROLL_ADVANCES".take(MAX_CONCEPT),
                                    branchId = it.branchId,
                                    costCenterId = it.costCentreId,
                                    businessLineId = it.businessLineId,
                                )
                            } + bankLines,
                        actor = session.userId,
                    ),
                )
            } else {
                postings.post(
                    PostingCommand(
                        document = document,
                        purpose = PostingPurpose.MAIN,
                        type = "PL",
                        date = run.periodEnd,
                        concept = "Planilla ${run.number} · lote ${lot.number}".take(MAX_CONCEPT),
                        reference = lot.number,
                        lines = lots.linesOf(entryGroups, lot.number) + bankLines,
                        actor = session.userId,
                    ),
                )
            }
        // BR-PRL-031: the lot's PROV, the four provisions, on its own document; an advance has none.
        val provision = if (advance) null else lots.postProvision(run, lot, session.userId)

        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO payroll_payment (id, tenant_id, run_id, lot_id, bank_account_id, payment_date, amount, transfer_amount, " +
                    "transfer_reference, status, entry_id, created_at, created_by, updated_at, updated_by) VALUES (:id, " +
                    ":tenant, :run, :lot, " +
                    ":bank, :date, :amount, :transfer, :reference, 'PAGADO', :entry, :now, :user, :now, :user)",
            ).param("id", paymentId)
            .param("tenant", TenantContext.require())
            .param("run", run.id)
            .param("lot", lot.id)
            .param("bank", bank.id)
            .param("date", request.date)
            .param("amount", lot.amount)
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
        // The first payment fixes the run's bank; the lot is paid from it.
        if (run.bankAccountId == null) runs.update(run, "bank_account_id = :bank", mapOf("bank" to bank.id), session)
        jdbc
            .sql(
                "UPDATE payroll_lot SET status = 'PAGADO', bank_account_id = :bank, updated_at = :now, updated_by = " +
                    ":user, version = version + 1 " +
                    "WHERE tenant_id = :tenant AND id = :id AND status = 'POR_PAGAR'",
            ).param("bank", bank.id)
            .param("now", now)
            .param("user", session.userId)
            .param("tenant", TenantContext.require())
            .param("id", lot.id)
            .update()
        benefitReads.markNetted(run, netted, session.userId)
        // BR-PAY-054: the salary advances the lot's employees decided to discount are settled by this payment.
        advances.getIfAvailable()?.settle(run.id, lines.map { it.partnerId }, entry.id, session.userId)
        runs.settleIfDone(run.id, session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_payment.create",
                entityType = ENTITY,
                entityId = paymentId,
                before = mapOf("run" to run.number, "lot" to lot.number, "status" to LotStatus.POR_PAGAR.name),
                after =
                    mapOf(
                        "run" to run.number,
                        "lot" to lot.number,
                        "status" to LotStatus.PAGADO.name,
                        "amount" to lot.amount,
                        "date" to request.date.toString(),
                        "bankAccount" to bank.name,
                        "entry" to entry.number,
                        "provisionEntry" to provision?.number,
                        "transferTotal" to transferTotal,
                        "transferCount" to transferLines.size,
                        "transferReference" to reference,
                        "chequesTotal" to chequeFor.sumOf { it.net },
                        "chequesCount" to chequeFor.size,
                    ),
            ),
        )
        return runs.get(id, session)
    }

    /**
     * The lot's NOM groups (BR-PRL-041): the lines without the four provisions, built whole and checked per cost centre and business line
     * with the net on `SALARIES_PAYABLE`, then the net's credit is dropped for the bank's lines.
     */
    private fun nomGroups(
        run: PayrollRunService.Run,
        lot: PayrollLotService.LotRow,
    ): List<EntryGroup> {
        val full = lots.entryGroups(lot.id, provisions = false)
        lots.checkSize(full.size)
        PayrollRunEntry.checkPairs(full)
        check(
            full
                .filter {
                    it.role == SALARIES_PAYABLE
                }.sumOf { it.credit - it.debit } == lot.amount,
        ) { "the lot's net on SALARIES_PAYABLE is its amount" }
        return full.filterNot { it.role == SALARIES_PAYABLE }
    }

    private class DimensionNet(
        val branchId: UUID?,
        val costCentreId: UUID?,
        val businessLineId: UUID?,
        val amount: Long,
    )

    /** An advance lot's net per branch, cost centre and business line: what its payment debits `PAYROLL_ADVANCES` with. */
    private fun dimensionNets(lotId: UUID): List<DimensionNet> =
        lots
            .sumsOf(lotId, provisions = null)
            .groupBy { Triple(it.branchId, it.costCentreId, it.businessLineId) }
            .map { (key, sums) ->
                DimensionNet(
                    key.first,
                    key.second,
                    key.third,
                    sums.sumOf {
                        when (it.concept) {
                            in Computation.GROSS -> it.amount
                            in Computation.DEDUCTIONS -> -it.amount
                            else -> 0L
                        }
                    },
                )
            }.filter { it.amount != 0L }
            .onEach { check(it.amount > 0) { "a dimension of the lot nets below zero, which the approval refused" } }
            .sortedWith(
                compareBy<DimensionNet> { it.branchId?.toString().orEmpty() }
                    .thenBy { it.costCentreId?.toString().orEmpty() }
                    .thenBy { it.businessLineId?.toString().orEmpty() },
            )

    /** E6: one cheque for each employee paid by cheque with a net above 0, none for anyone else; by employee id (the claims' order). */
    private fun chequesMatch(
        given: List<PayrollChequeRequest>,
        expected: List<PayrollLotService.LotLine>,
        payable: List<PayrollLotService.LotLine>,
    ): List<Cheque> {
        val wanted = expected.associateBy { it.fileId }
        val repeated = given.groupBy { it.employeeId }.filterValues { it.size > 1 }.keys
        val unexpected = given.map { it.employeeId }.filter { it !in wanted }
        val missing = wanted.keys - given.map { it.employeeId }.toSet()
        val wrong = (missing + unexpected + repeated).distinct()
        if (wrong.isNotEmpty()) throw chequesMismatch(wrong, payable)
        return given
            .map { cheque -> wanted.getValue(cheque.employeeId).let { Cheque(it.fileId, it.code, it.net, cheque.number) } }
            .sortedBy { it.fileId.toString() }
    }

    private fun chequesMismatch(
        ids: Collection<UUID>,
        payable: List<PayrollLotService.LotLine>,
    ): ApiException {
        val codes = payable.associate { it.fileId to it.code }
        return ApiException(
            PrlErrorCode.PRL_CHEQUES_MISMATCH,
            mapOf(
                "employees" to ids.map { codes[it] ?: it.toString() }.sorted().take(MAX_LISTED),
            ),
        )
    }

    /** The role the payer held on the run, if any (BR-PRL-040): preparer, reviewer, approver, maker or a case's answerer or releaser. */
    private fun payerRole(
        run: PayrollRunService.Run,
        payer: UUID,
    ): String? =
        when {
            payer == run.preparedBy -> "PREPARER"
            payer == run.reviewedBy -> "REVIEWER"
            payer == run.approvedBy -> "APPROVER"
            payer == run.closedBy -> "CLOSER"
            payer in lots.makersOf(run.id) -> "MAKER"
            payer in lots.caseDeciders(run.id) -> "CASE_DECIDER"
            else -> null
        }

    // ---- UC-PRL-027 ---------------------------------------------------------------------------------------------------------

    /**
     * The file the bank pays from: one row per employee of the lot paid by transfer with a net above 0, with the details the lot's lines
     * hold (the snapshot, never the employee's record now). Not stored; it writes an audit event.
     */
    @Transactional
    fun bankFile(
        id: UUID,
        lotId: UUID,
        session: CurrentSession,
    ): Csv {
        val run = runs.read(id, lock = false) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val lot = lots.lot(lotId, lock = false)?.takeIf { it.runId == run.id } ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (lot.status != LotStatus.PAGADO) {
            throw ApiException(PrlErrorCode.PRL_LOT_STATUS_INVALID, mapOf("status" to lot.status.name)) // E2
        }
        val payment = livePayment(lot.id) ?: throw ApiException(PrlErrorCode.PRL_LOT_STATUS_INVALID, mapOf("status" to lot.status.name))
        val lines = lots.linesOf(lot.id).filter { it.net > 0 && it.method == PaymentMethod.TRANSFERENCIA }
        val names = employees.byIds(lines.map { it.partnerId })
        val reference = payment.transferReference.orEmpty()
        val csv = Csv().row("Cuenta", "Tipo de cuenta", "Nombre", "Monto", "Referencia")
        lines.forEach { line -> csv.row(line.accountNumber, line.accountType, names[line.partnerId]?.name, Csv.money(line.net), reference) }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_payment.export",
                entityType = ENTITY,
                entityId = payment.id,
                before = null,
                after = mapOf("run" to run.number, "lot" to lot.number, "rows" to lines.size, "total" to lines.sumOf { it.net }),
            ),
        )
        return csv
    }

    // ---- UC-PRL-029 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun void(
        id: UUID,
        lotId: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): PayrollRunResponse {
        val (run, _) = runs.lockRun(id)
        lots.lockLotsOf(run.id) // the lock order of PayrollLotService.lockLotsOf
        val lot = lots.lot(lotId, lock = true)?.takeIf { it.runId == run.id } ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val payment = livePayment(lot.id)
        if (lot.status != LotStatus.PAGADO ||
            payment == null
        ) {
            throw ApiException(PrlErrorCode.PRL_LOT_STATUS_INVALID, mapOf("status" to lot.status.name))
        }
        if (run.status != RunStatus.APROBADA && run.status != RunStatus.PAGADA) throw runs.statusInvalid(run)
        refuseVoidByAuthor(DocumentType.PAYROLL_PAYMENT, payment.recordedBy, session.userId) // E2, BR-APR-007: the recorder
        runs.versionCheck(run, expectedVersion)
        // The lots are paid in order: a payment is not voided while a later lot stays paid (provisional reading of UC-PRL-029).
        if (lots.lotsOf(run.id).any { it.sequence > lot.sequence && it.status == LotStatus.PAGADO && it.amount > 0 }) {
            throw ApiException(PrlErrorCode.PRL_LOT_LATER_EXISTS)
        }
        val advance = run.kind == RunKind.ANTICIPO
        contributionHolds.refuseLot(lot.id) // BR-PRL-035: the month's contribution payment rests on this lot's lines
        val lines = lots.linesOf(lot.id)
        // The loans the payment lowered get their instalment back; the applications it netted are locked, to be freed below.
        loans.restoreForLines(loans.lotLines(lot.id), run.id, payment.recordedAt, session.userId)
        val netted = benefitReads.lockNettedFor(run.id, lines.map { it.fileId })
        // E2: the reconciliation's holds answer inside the void (BR-TRE-013, TRE_ENTRY_RECONCILED).
        postings.voidFor(DocumentRef(DocumentType.PAYROLL_PAYMENT, payment.id), reason, session.userId)
        if (!advance) postings.voidFor(DocumentRef(DocumentType.PAYROLL_LOT, lot.id), reason, session.userId)
        bankReferences.release(DocumentRef(DocumentType.PAYROLL_PAYMENT, payment.id), VoucherKind.TRANSFERENCIA, session.userId)
        advances.getIfAvailable()?.unsettle(payment.entryId, session.userId)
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
        check(moved == 1) { "the lot is locked, so its live payment is the one read" }
        jdbc
            .sql(
                "UPDATE payroll_lot SET status = 'POR_PAGAR', bank_account_id = NULL, updated_at = :now, updated_by = :user, " +
                    "version = version + 1 WHERE tenant_id = :tenant AND id = :id AND status = 'PAGADO'",
            ).param("now", now)
            .param("user", session.userId)
            .param("tenant", TenantContext.require())
            .param("id", lot.id)
            .update()
        benefitReads.release(run, netted, session.userId)
        // BR-PRL-021, UC-PRL-029 E4: an advance's payment is not voided while a live settlement of the month nets it.
        if (advance) {
            runs
                .liveSettlementOf(
                    run.id,
                )?.let { throw ApiException(PrlErrorCode.PRL_ADVANCE_SETTLED, mapOf("run" to it.toString())) }
        }
        var current = run
        if (run.status == RunStatus.PAGADA) {
            runs.update(run, "status = 'APROBADA'", emptyMap(), session)
            current = checkNotNull(runs.read(run.id, lock = false))
        }
        // The run's bank is cleared once no lot payment of it stands (BR-PRL-051).
        // An advance keeps the bank its cut chose (BR-PRL-055).
        if (current.bankAccountId != null && !hasLivePayment(run.id) && !(advance && current.advanceAccountId != null)) {
            runs.update(current, "bank_account_id = NULL", emptyMap(), session)
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_payment.void",
                entityType = ENTITY,
                entityId = payment.id,
                before = mapOf("run" to run.number, "lot" to lot.number, "status" to run.status.name),
                after =
                    mapOf(
                        "run" to run.number,
                        "lot" to lot.number,
                        "status" to LotStatus.POR_PAGAR.name,
                        "reason" to reason,
                        "amount" to lot.amount,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return runs.get(id, session)
    }

    private fun hasLivePayment(runId: UUID): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM payroll_payment WHERE tenant_id = :tenant AND run_id = :run AND status = 'PAGADO')")
            .param("tenant", TenantContext.require())
            .param("run", runId)
            .query(Boolean::class.java)
            .single()

    private fun livePayment(lotId: UUID): Payment? =
        jdbc
            .sql(
                "SELECT id, created_by, created_at, entry_id, payment_date, transfer_reference FROM payroll_payment " +
                    "WHERE tenant_id = :tenant AND lot_id = :lot AND status = 'PAGADO'",
            ).param("tenant", TenantContext.require())
            .param("lot", lotId)
            .query { rs, _ ->
                Payment(
                    rs.getObject("id", UUID::class.java),
                    rs.getObject("created_by", UUID::class.java),
                    checkNotNull(rs.instantOrNull("created_at")),
                    rs.getObject("entry_id", UUID::class.java),
                    rs.getObject("payment_date", LocalDate::class.java),
                    rs.getString("transfer_reference"),
                )
            }.optional()
            .orElse(null)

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
        private const val MAX_CONCEPT = 200
        private const val MAX_LISTED = 100
    }
}
