package com.bbacore.sales.sal

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.RoundRole
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.segregationOfDuties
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
import com.bbacore.ledger.api.voidByAuthor
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.partners.api.Customers
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.treasury.api.BankAccountRef
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.api.BankReferences
import com.bbacore.treasury.api.VoucherKind
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/**
 * UC-SAL-060..067 (T-REF stage 5, BR-SAL-051): the refund that pays a customer what is owed on one credit sale, by cheque or transfer.
 * Prepared by one person (`customer_refund.prepare`), approved by another (`customer_refund.approve`) who posts it (`EG`: the payable to
 * the bank), rejected, withdrawn by its preparer, or voided by a third person (BR-APR-007). Whoever confirmed a cheque counted in it
 * never approves it (BR-SAL-053). The database keeps the same rules (migration `sal_customer_refund`).
 *
 * Lock order. Prepare: the sale, the customer `FOR SHARE`, the bank account shared, the reference's claim, the `RCL` counter, the round,
 * the insert. Approve: the refund, the sale, the customer `FOR SHARE`, the round's decision, the bank account, the posting, the movement.
 * Void: the refund, the sale, the customer, `Postings.voidFor`, the movement, the transfers back. A refund never locks a receipt: every
 * receipt writer takes the receipt first and the sale next, and reads the refunds under the sale's lock.
 */
@Service
internal class CustomerRefundService(
    private val jdbc: JdbcClient,
    private val reads: CustomerRefundReads,
    private val customers: Customers,
    private val bankAccounts: BankAccounts,
    private val bankReferences: BankReferences,
    private val approvals: Approvals,
    private val numbers: NumberSequences,
    private val postings: Postings,
    private val payables: SaleRefundPayables,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: CustomerRefundFilter,
        session: CurrentSession,
    ): ListResponse<CustomerRefundResponse> = reads.list(request, filter, session)

    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): CustomerRefundResponse = reads.get(id, session)

    @Transactional(readOnly = true)
    fun payables(
        request: ListRequest,
        filter: RefundPayableFilter,
    ): ListResponse<RefundPayableResponse> = reads.payables(request, filter)

    // ---- UC-SAL-063 ---------------------------------------------------------------------------------------------------------------

    /** UC-SAL-063. */
    @Transactional
    fun prepare(
        command: CustomerRefundCommand,
        session: CurrentSession,
    ): CustomerRefundResponse {
        if (SalPermissions.BANK_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to SalPermissions.BANK_READ))
        }
        val sale = reads.sale(command.saleId, lock = true) ?: throw invalid(SALE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
        if (sale.condition != SaleCondition.CREDITO) throw invalid(SALE_ID, FieldErrorCode.REFERENCE_NOT_ALLOWED)
        val customer = checkNotNull(customers.share(sale.customerId)) { "a sale's customer exists (a foreign key)" }
        val id = UuidV7.generate(clock.instant())
        val room = checkAmount(sale, command.amount, excluding = null)
        checkDate(sale, command.amount, command.refundDate, room)
        val bank =
            bankAccounts.find(listOf(command.bankAccountId), forShare = true)[command.bankAccountId]
                ?: throw invalid(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
        checkBank(bank)
        val payable = payables.accountFor(sale.id, sale.debitAccountId)
        bankReferences.claim(
            bank.id,
            VoucherKind.valueOf(command.method.name),
            command.reference,
            DocumentRef(DocumentType.CUSTOMER_REFUND, id),
            session.userId,
        )
        val number = numbers.next(SERIES, command.refundDate.year)
        val round = approvals.submit(Subject(SubjectType.CUSTOMER_REFUND, id), session.userId)
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO customer_refund (id, tenant_id, number, customer_id, sale_id, amount, refund_date, method, bank_account_id, " +
                    "bank_ledger_account_id, reference, payable_account_id, payee_name, current_round_id, created_at, created_by, " +
                    "updated_at, updated_by) VALUES (:id, :tenant, :number, :customer, :sale, :amount, :date, :method, :bank, :ledger, " +
                    ":reference, :payable, :payee, :round, :now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to TenantContext.require(),
                    "number" to number,
                    "customer" to sale.customerId,
                    "sale" to sale.id,
                    "amount" to command.amount,
                    "date" to command.refundDate,
                    "method" to command.method.name,
                    "bank" to bank.id,
                    "ledger" to bank.ledgerAccountId,
                    "reference" to command.reference,
                    "payable" to payable,
                    "payee" to customer.legalName,
                    "round" to round.id,
                    "now" to now,
                    "user" to session.userId,
                ),
            ).update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer_refund.prepare",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "status" to CustomerRefundStatus.PENDIENTE.name,
                        "customer" to customer.code,
                        "sale" to sale.number,
                        "amount" to command.amount,
                        "refundDate" to command.refundDate.toString(),
                        "paymentMethod" to command.method.name,
                        "reference" to command.reference,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return reads.get(id, session)
    }

    // ---- UC-SAL-064 ---------------------------------------------------------------------------------------------------------------

    /** UC-SAL-064. */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): CustomerRefundResponse {
        val row = pending(id, expectedVersion)
        val sale = checkNotNull(reads.sale(row.saleId, lock = true)) { "a refund's sale exists (a foreign key)" }
        checkNotNull(customers.share(row.customerId)) { "a refund's customer exists (a foreign key)" }
        approvals.approve(row.roundId, session.userId) // BR-APR-002: not the preparer
        val room = checkAmount(sale, row.amount, excluding = id)
        // BR-SAL-053 (V344:Q3h): who confirmed a cheque counted in it, at its preparation or now, does not approve it.
        if (session.userId in row.chequeConfirmers || session.userId in room.confirmedBy) {
            throw segregationOfDuties(StepKind.APPROVE, RoundRole.CONFIRMER)
        }
        checkDate(sale, row.amount, row.refundDate, room)
        val bank =
            bankAccounts.markUsed(row.bankAccountId, row.bankLedgerAccountId, session.userId)
                ?: throw invalid(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
        checkBank(bank)
        if (bank.ledgerAccountId != row.bankLedgerAccountId) throw invalid(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_ALLOWED)
        // The receivable line of the sale's entry gives the payable's dimensions, as the transfers copy them (BR-JRN-016).
        val receivable = postings.lines(sale.entryId).first { it.lineNo == 1 }
        val voucher = if (row.method == CustomerRefundMethod.CHEQUE) "Cheque" else "Transferencia"
        val concept = "Reembolso a cliente ${row.number} · factura ${sale.number} · ${row.payeeName}".take(MAX_CONCEPT)
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.CUSTOMER_REFUND, id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = row.refundDate,
                    concept = concept,
                    reference = row.number,
                    lines =
                        listOf(
                            PostingLine(
                                accountId = row.payableAccountId,
                                debit = row.amount,
                                credit = 0,
                                description = "Reembolso ${row.number} · factura ${sale.number}",
                                branchId = receivable.branchId,
                                costCenterId = receivable.costCenterId,
                                businessLineId = receivable.businessLineId,
                                projectId = receivable.projectId,
                            ),
                            PostingLine(
                                accountId = row.bankLedgerAccountId,
                                debit = 0,
                                credit = row.amount,
                                description = "$voucher ${row.reference}",
                            ),
                        ),
                    actor = session.userId,
                ),
            )
        payables.refundPaid(
            sale.id,
            row.customerId,
            id,
            row.amount,
            row.payableAccountId,
            entry.id,
            row.refundDate,
            session.userId,
        )
        val now = clock.instant().toSqlTimestamp()
        setStatus(
            row,
            "status = 'CONTABILIZADO', entry_id = :entry, approved_by = :user, approved_at = :now",
            mapOf("entry" to entry.id),
            session,
            now,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer_refund.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to CustomerRefundStatus.CONTABILIZADO.name,
                        "sale" to sale.number,
                        "amount" to row.amount,
                        "entry" to entry.number,
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return reads.get(id, session)
    }

    // ---- UC-SAL-065, UC-SAL-066 ---------------------------------------------------------------------------------------------------

    /** UC-SAL-065. */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): CustomerRefundResponse {
        val row = pending(id, expectedVersion)
        approvals.reject(row.roundId, session.userId, reason) // BR-APR-002: not the preparer
        bankReferences.release(DocumentRef(DocumentType.CUSTOMER_REFUND, id), session.userId)
        setStatus(row, "status = 'RECHAZADO', rejection_reason = :reason", mapOf("reason" to reason), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer_refund.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to CustomerRefundStatus.RECHAZADO.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return reads.get(id, session)
    }

    /** UC-SAL-066: the preparer withdraws a refund still pending. */
    @Transactional
    fun withdraw(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): CustomerRefundResponse {
        val row = pending(id, expectedVersion)
        if (row.createdBy != session.userId) throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("reason" to "NOT_REQUESTER"))
        approvals.withdraw(row.roundId, session.userId)
        bankReferences.release(DocumentRef(DocumentType.CUSTOMER_REFUND, id), session.userId)
        setStatus(row, "status = 'RETIRADO'", emptyMap(), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer_refund.withdraw",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to CustomerRefundStatus.RETIRADO.name),
            ),
        )
        return reads.get(id, session)
    }

    // ---- UC-SAL-067 ---------------------------------------------------------------------------------------------------------------

    /** UC-SAL-067: the payable is owed again; what a returned cheque or a voided receipt left no longer owed moves back to the invoice. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): CustomerRefundResponse {
        val row = reads.find(id, lock = true) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        refuseVoidByAuthor(DocumentType.CUSTOMER_REFUND, row.createdBy, session.userId) // BR-APR-007: the preparer
        if (row.status != CustomerRefundStatus.CONTABILIZADO) {
            throw ApiException(SalErrorCode.SAL_REFUND_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        if (row.approvedBy == session.userId) throw voidByAuthor(DocumentType.CUSTOMER_REFUND) // nor its approver
        val sale = checkNotNull(reads.sale(row.saleId, lock = true)) { "a refund's sale exists (a foreign key)" }
        checkNotNull(customers.lock(row.customerId)) { "a refund's customer exists (a foreign key)" }
        val document = DocumentRef(DocumentType.CUSTOMER_REFUND, id)
        val voided = postings.voidFor(document, reason, session.userId)
        check(voided.size == 1) { "a posted refund has exactly one live entry (the database checks it at commit)" }
        payables.refundGivenBack(
            sale.id,
            row.customerId,
            id,
            row.amount,
            row.payableAccountId,
            voided.single().reversalId,
            voided.single().reversalDate,
            session.userId,
        )
        // A voided cheque keeps its number (BR-TRE-018); a voided transfer frees its reference.
        if (row.method == CustomerRefundMethod.TRANSFERENCIA) bankReferences.release(document, session.userId)
        setStatus(
            row,
            "status = 'ANULADO', void_reason = :reason, voided_at = :now, voided_by = :user",
            mapOf("reason" to reason),
            session,
        )
        payables.settle(
            listOf(sale.id),
            document,
            clock.instant().atZone(BusinessDate.ZONE).toLocalDate(),
            voided.single().reversalDate,
            session.userId,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer_refund.void",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name, "entry" to voided.single().number),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to CustomerRefundStatus.ANULADO.name,
                        "reason" to reason,
                        "reversal" to voided.single().reversalNumber,
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return reads.get(id, session)
    }

    // ---- checks -------------------------------------------------------------------------------------------------------------------

    /**
     * BR-SAL-051, BR-SAL-053: no refund while a note of the sale waits for the certifier, and no more than its confirmed money calls for
     * less the other live refunds. Read under the sale's lock.
     */
    private fun checkAmount(
        sale: RefundSale,
        amount: Long,
        excluding: UUID?,
    ): RefundRoom {
        reads.pendingNotes(listOf(sale.id))[sale.id]?.let {
            throw ApiException(SalErrorCode.SAL_REFUND_NOTE_PENDING, mapOf("notes" to it))
        }
        val room = reads.rooms(listOf(sale), excluding).getValue(sale.id)
        if (amount > room.available) {
            if (amount <= room.onceConfirmed) {
                throw ApiException(
                    SalErrorCode.SAL_REFUND_CHEQUE_UNCONFIRMED,
                    mapOf("receipts" to room.waitingReceipts.map { it.number }, "available" to room.available),
                )
            }
            throw ApiException(SalErrorCode.SAL_REFUND_ABOVE_PAYABLE, mapOf("available" to room.available))
        }
        return room
    }

    /**
     * BR-SAL-051: today or earlier, on or after the day the funds of its cheques were released, and never before the payable it pays,
     * by the date of the movement and by the date its entry takes (a closed month posts today, BR-JRN-018).
     */
    private fun checkDate(
        sale: RefundSale,
        amount: Long,
        date: LocalDate,
        room: RefundRoom,
    ) {
        val today = BusinessDate.today(clock)
        if (date.isAfter(today)) throw outOfRange("max", today)
        val posting = postings.postingDate(date)
        val held = payables.heldFrom(mapOf(sale.id to amount))[sale.id]
        val floor = listOfNotNull(held?.byEvent, held?.byEntry, room.latestFundsReleasedOn).maxOrNull() ?: today
        val released = room.latestFundsReleasedOn
        if (held == null ||
            date.isBefore(held.byEvent) ||
            posting.isBefore(held.byEntry) ||
            (released != null && date.isBefore(released))
        ) {
            throw outOfRange("min", floor)
        }
    }

    private fun checkBank(bank: BankAccountRef) {
        if (!bank.active) throw invalid(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_INACTIVE)
        if (bank.currency != SaleService.CURRENCY) throw invalid(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_ALLOWED)
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    private fun pending(
        id: UUID,
        expectedVersion: Long,
    ): RefundRow {
        val row = reads.find(id, lock = true) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (row.status != CustomerRefundStatus.PENDIENTE) {
            throw ApiException(SalErrorCode.SAL_REFUND_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        return row
    }

    private fun setStatus(
        row: RefundRow,
        assignments: String,
        extra: Map<String, Any?>,
        session: CurrentSession,
        now: OffsetDateTime = clock.instant().toSqlTimestamp(),
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE customer_refund SET $assignments, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).params(
                    mapOf(
                        "now" to now,
                        "user" to session.userId,
                        "tenant" to TenantContext.require(),
                        "id" to row.id,
                        "version" to row.version,
                    ) + extra,
                ).update()
        check(updated == 1) { "the refund was locked, so the conditional update must find it" }
    }

    private fun invalid(
        field: String,
        code: FieldErrorCode,
    ) = ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field, code)))

    private fun outOfRange(
        bound: String,
        date: LocalDate,
    ) = ApiException(
        GenericErrorCode.VALIDATION_FAILED,
        fieldErrors = listOf(FieldError(REFUND_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf(bound to date.toString()))),
    )

    companion object {
        const val SERIES = "RCL"
        const val ENTRY_TYPE = "EG"
        const val ENTITY = "customer_refund"
        const val MAX_CONCEPT = 200
        const val SALE_ID = "saleId"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val REFUND_DATE = "refundDate"
    }
}
