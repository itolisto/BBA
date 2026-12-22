package com.bbacore.purchasing.pay

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.RoundStatus
import com.bbacore.approval.api.RoundSummary
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.barredFor
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.AccountHolds
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.ControlledAccounts
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.partners.api.SupplierTerms
import com.bbacore.partners.api.Suppliers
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
import com.bbacore.tax.api.WithholdingParameters
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.api.BankReconciliations
import com.bbacore.treasury.api.BankReferences
import com.bbacore.treasury.api.VoucherKind
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

/**
 * UC-PAY-006..011: supplier payments. Plain SQL with a lock and a conditional update for every write, as the invoices; the database
 * keeps the same rules (migration `pay_supplier_payment`). A payment is prepared, which holds its invoices' amounts (BR-PAY-013),
 * and approved through the approval engine, which posts its entry through `ledger.api.Postings` in the same transaction
 * (ADR-0016), or rejected; a posted one is voided, which reverses its entry.
 *
 * Lock order (UseCase-PAY.md, "The payments' lock order"). Prepare: the invoices `FOR NO KEY UPDATE` in id order, the supplier
 * (`Suppliers.lock`), the bank account `FOR SHARE`, the `PAG` counter. Approve: the payment, its round, its invoices in id order,
 * the supplier, the bank account `FOR NO KEY UPDATE` (`BankAccounts.markUsed`), the posting. Reject: the payment, its round. Void:
 * the payment, its invoices in id order, the supplier, the void of the entry. An invoice's void (UC-PAY-004) locks the invoice
 * first too, so it and every payment writer of the invoice serialise. Since slice 14b the preparation claims its bank reference
 * (`treasury.api.BankReferences`, BR-TRE-018) after the bank account and before the counter; a rejection and a void release it, but
 * a voided cheque keeps its number; the late reference (UC-PAY-025) locks the payment, then its entry (`Postings.lockEntry`), asks
 * the reconciliation, then replaces the claim.
 */
@Service
internal class SupplierPaymentService(
    private val jdbc: JdbcClient,
    private val suppliers: Suppliers,
    private val bankAccounts: BankAccounts,
    private val accounts: Accounts,
    private val approvals: Approvals,
    private val numbers: NumberSequences,
    private val postings: Postings,
    /** Since slice 14a: the account of the role `ISR_WITHHELD` (BR-PAY-026) and the ISR's scale and due date (BR-TAX-009, BR-TAX-025). */
    private val systemAccounts: SystemAccounts,
    private val withholding: WithholdingParameters,
    /** Since slice 14b: BR-TRE-018, the registry of bank references, and the reconciliation's matches (BR-PAY-029). */
    private val bankReferences: BankReferences,
    private val bankReconciliations: BankReconciliations,
    /** Since slice 14c-1: the advances an `ANTICIPO` line pays (BR-PAY-045). */
    private val advances: AdvanceService,
    /** Since slice 14b-5: an adjustment line's account (BR-PAY-043) and the company's excluded groups. */
    private val holds: List<AccountHolds>,
    private val controlled: List<ControlledAccounts>,
    private val paymentSettings: PaymentSettingsService,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val status: PaymentStatus,
        val supplierId: UUID,
        val bankAccountId: UUID,
        val bankLedgerAccountId: UUID,
        val method: PaymentMethod,
        /** Null only for an ACH or ELECTRONICO payment whose reference is not given yet (BR-PAY-029). */
        val reference: String?,
        val bankLot: String?,
        val referenceSetAt: Instant?,
        val referenceSetBy: UUID?,
        val paymentDate: LocalDate,
        val currency: String,
        val total: Long,
        val isrTotal: Long,
        val bankAmount: Long,
        val lineCount: Int,
        val notes: String?,
        val roundId: UUID,
        val entryId: UUID?,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        /** BR-PAY-020: the payee's fingerprint at preparation; null for a payment prepared before it was kept (2026-11-24). */
        val payeeFingerprint: String?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    private class StoredLine(
        val lineNo: Int,
        /** Null on an `ANTICIPO` line (since slice 14c-1). */
        val invoiceId: UUID?,
        val amount: Long,
        val isrSuggested: Long = 0,
        val isrAmount: Long = 0,
        val isrReason: String? = null,
        val kind: PaymentLineKind = PaymentLineKind.APLICACION,
        val advanceId: UUID? = null,
        /** Set exactly on an `AJUSTE` line (since slice 14b-5). */
        val adjustment: StoredAdjustment? = null,
        /** Set on a `REGULARIZACION` line and on a `COMPENSACION` line that offsets a `CARGO` note (since slice 14d-2). */
        val regularisationId: UUID? = null,
        /** Set on a `COMPENSACION` line that offsets a credit note's debit balance (since slice 14d-2). */
        val creditNoteId: UUID? = null,
    ) {
        /** The invoice of an `APLICACION` line. */
        val invoice: UUID get() = checkNotNull(invoiceId) { "an APLICACION line names its invoice" }

        /** The note a `REGULARIZACION` or `COMPENSACION` line names. */
        val noteId: UUID? get() = regularisationId ?: creditNoteId
    }

    /**
     * BR-PAY-051, BR-PAY-052: a note a `REGULARIZACION` or `COMPENSACION` line names, read under its lock: a regularisation note or a
     * credit note, with what the line copies from it (the account its entry debited, its branch, its entry).
     */
    private class NoteSource(
        val id: UUID,
        val credit: Boolean,
        val number: String,
        val supplierId: UUID,
        val noteDate: LocalDate,
        val status: String,
        /** `CARGO` or `ABONO` for a regularisation note; null for a credit note. */
        val noteKind: String?,
        /** Cents: a regularisation note's amount, a credit note's debit balance. */
        val capacity: Long,
        /** A `CARGO` note's supplier-side account, a credit note's debit-balance account. */
        val offsetAccountId: UUID?,
        val branchId: UUID,
        val entryId: UUID?,
    )

    private class NoteSources(
        val regularisations: Map<UUID, NoteSource>,
        val creditNotes: Map<UUID, NoteSource>,
    ) {
        fun of(line: StoredLine): NoteSource? =
            line.regularisationId?.let { regularisations[it] } ?: line.creditNoteId?.let { creditNotes[it] }
    }

    /** BR-PAY-043: what an `AJUSTE` line names besides its amount. */
    private class StoredAdjustment(
        val accountId: UUID,
        val side: AdjustmentSide,
        val description: String,
        val branchId: UUID?,
        val costCenterId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
    )

    /** BR-PAY-026: what a line of a payment being prepared withholds. */
    private class LineIsr(
        val suggested: Long,
        val amount: Long,
        val reason: String?,
    )

    private class InvoiceRow(
        val id: UUID,
        val number: String,
        val supplierId: UUID,
        val status: InvoiceStatus,
        val dteSeries: String,
        val dteNumber: String,
        val invoiceDate: LocalDate,
        val dueDate: LocalDate,
        val total: Long,
        val entryId: UUID,
        /** BR-PAY-025: null when the invoice carries no ISR. */
        val isrMode: String? = null,
        val isrBase: Long? = null,
        /** BR-PAY-032 (slice 14c-1 part b): the part of the total an advance paid; the payable part is [payable]. */
        val advanceApplied: Long = 0,
        /** BR-PAY-049 (slice 14d-1): the part of the total live credit notes took off. */
        val creditApplied: Long = 0,
    ) {
        /** BR-PAY-032, BR-PAY-049: what the supplier is owed for the invoice, the payments' bound. */
        val payable: Long get() = total - advanceApplied - creditApplied
    }

    // ---- UC-PAY-006, UC-PAY-007 ---------------------------------------------------------------------------------------------------

    /** UC-PAY-006. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: PaymentFilter,
        session: CurrentSession,
    ): ListResponse<SupplierPaymentResponse> {
        val conditions = mutableListOf("tenant_id = :tenant", "payee_kind = 'SUPPLIER'") // an employee's payment is served apart
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.supplierId?.let {
            conditions += "supplier_id = :supplier"
            params["supplier"] = it
        }
        filter.bankAccountId?.let {
            conditions += "bank_account_id = :bank"
            params["bank"] = it
        }
        val statuses = filter.statuses.distinct()
        when (statuses.size) {
            0 -> Unit
            // A literal, so the pending tray reads supplier_payment_pending_idx (a partial index needs its condition in the text).
            1 ->
                conditions +=
                    if (statuses.single() == PaymentStatus.PENDIENTE_APROBACION) {
                        "status = 'PENDIENTE_APROBACION'"
                    } else {
                        params["status"] = statuses.single().name
                        "status = :status"
                    }
            else -> {
                conditions += "status = ANY(:statuses)"
                params["statuses"] = SqlArrayValue("text", *statuses.map { it.name }.toTypedArray())
            }
        }
        filter.from?.let {
            conditions += "payment_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "payment_date <= :to"
            params["to"] = it
        }
        filter.q?.let {
            conditions += "(number ILIKE :q ESCAPE '\\' OR reference ILIKE :q ESCAPE '\\')"
            params["q"] = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "paymentDate" -> "payment_date$direction, number$direction"
                    "number" -> "number$direction"
                    "total" -> "total$direction"
                    else -> error("not a sortable field: ${key.field}")
                }
            } + ", id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM supplier_payment WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size), session), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-PAY-007. The payee only for [permissions] holding `payment.prepare` or `payment.approve`, and only while pending. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): SupplierPaymentResponse = detail(find(id, lock = false) ?: throw notFound(), session)

    // ---- UC-PAY-008 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-008. Runs in the transaction of the idempotent request. The step and flow numbers are the use case's. */
    @Transactional
    fun prepare(
        command: PaymentCommand,
        session: CurrentSession,
    ): SupplierPaymentResponse {
        // Step 4 (since slice 14d-2): the notes the lines and the offsets name, locked in id order before the invoices (E20, E21);
        // then the invoices, locked in id order; each the company's and of the supplier.
        val applied = command.lines.filter { it.kind == PaymentLineKind.APLICACION }
        val sources =
            lockSources(
                command.lines.mapNotNull { it.regularisationId } + command.offsets.mapNotNull { it.regularisationId },
                command.offsets.mapNotNull { it.creditNoteId },
            )
        val invoices = lockInvoices(applied.map { checkNotNull(it.invoiceId) })
        val errors = mutableListOf<FieldError>()
        command.lines.forEachIndexed { index, line ->
            line.regularisationId?.let {
                errors += sourceFault("lines[$index].regularisationId", sources.regularisations[it], command.supplierId, ABONO)
            }
        }
        command.offsets.forEachIndexed { index, offset ->
            offset.regularisationId?.let {
                errors += sourceFault("offsets[$index].regularisationId", sources.regularisations[it], command.supplierId, CARGO)
            }
            offset.creditNoteId?.let {
                errors += sourceFault("offsets[$index].creditNoteId", sources.creditNotes[it], command.supplierId, null)
            }
        }
        command.lines.forEachIndexed { index, line ->
            val invoice = line.invoiceId?.let { invoices[it] }
            when {
                line.invoiceId == null -> Unit
                invoice == null -> errors += FieldError("lines[$index].invoiceId", FieldErrorCode.REFERENCE_NOT_FOUND)
                invoice.supplierId != command.supplierId ->
                    errors += FieldError("lines[$index].invoiceId", FieldErrorCode.REFERENCE_NOT_ALLOWED)
            }
        }
        // Step 5: the supplier, locked; then (since slice 14c-1) the advances its ANTICIPO lines pay, locked in id order (E3).
        val supplier = suppliers.lock(command.supplierId)
        if (supplier == null) errors.add(0, FieldError(SUPPLIER_ID, FieldErrorCode.REFERENCE_NOT_FOUND))
        val advanceRows = advances.lockAll(command.lines.mapNotNull { it.advanceId })
        command.lines.forEachIndexed { index, line ->
            if (line.advanceId != null && line.advanceId !in advanceRows) {
                errors += FieldError("lines[$index].advanceId", FieldErrorCode.REFERENCE_NOT_FOUND)
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E3
        checkNotNull(supplier)
        checkAdvances(command.lines, advanceRows, supplier.id, own = null) // E15, E16
        applied
            .map { invoices.getValue(checkNotNull(it.invoiceId)) }
            .firstOrNull { it.status != InvoiceStatus.CONTABILIZADA }
            ?.let {
                throw ApiException(PayErrorCode.PAY_INVOICE_STATUS_INVALID, mapOf("invoice" to it.number, "status" to it.status.name)) // E4
            }
        checkSupplier(supplier, command.method) // E6, E7

        // Step 6: the bank account, shared; and the date against the invoices (E3).
        val bank = bankAccounts.find(listOf(command.bankAccountId), forShare = true)[command.bankAccountId]
        when {
            bank == null -> errors += FieldError(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            !bank.active -> errors += FieldError(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_INACTIVE)
            bank.currency != CURRENCY_GTQ ->
                errors += FieldError(BANK_ACCOUNT_ID, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(CURRENCY_GTQ)))
        }
        // An ANTICIPO line's advance, as an invoice, dated on or before the payment (BR-PAY-045); its amount the advance's whole.
        val latest =
            (
                applied.map { invoices.getValue(checkNotNull(it.invoiceId)).invoiceDate } + advanceRows.values.map { it.advanceDate } +
                    (sources.regularisations.values + sources.creditNotes.values).map { it.noteDate }
            ).maxOrNull()
        if (latest != null && command.paymentDate.isBefore(latest)) {
            errors += FieldError(PAYMENT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to latest.toString()))
        }
        command.lines.forEachIndexed { index, line ->
            val advance = line.advanceId?.let { advanceRows.getValue(it) } ?: return@forEachIndexed
            if (line.amount != advance.amount) {
                errors +=
                    FieldError("lines[$index].amount", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to advance.amount, "max" to advance.amount))
            }
        }
        // BR-PAY-026: the ISR of each line, 0 up to the suggestion at the payment date, with its reason (E11).
        val isr = isrOf(command, invoices, errors)
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E3, E11
        checkNotNull(bank)
        val stored =
            command.lines.mapIndexed { index, line ->
                StoredLine(
                    index + 1,
                    line.invoiceId,
                    line.amount,
                    isr[index].suggested,
                    isr[index].amount,
                    isr[index].reason,
                    line.kind,
                    line.advanceId,
                    regularisationId = line.regularisationId,
                )
            } + adjustmentLines(command.adjustments, command.lines.size) +
                offsetLines(command.offsets, command.lines.size + command.adjustments.size)
        // BR-PAY-042 (E18): the method against the two banks' codes; BR-PAY-043 (E17): the adjustment accounts, read shared.
        checkDestination(command.method, bank.bankCode, supplier.bankCode)
        checkAdjustments(stored.mapNotNull { it.adjustment })
        checkNotes(stored, sources, own = null) // E20, E21, E22 (since slice 14d-2)
        checkIsr(stored, supplier, invoices, own = null) // E12, E13

        // Step 7: what each invoice still has available, under its lock (E5).
        checkAvailable(stored, invoices, own = null)

        // Step 8: the cheque number, compared without leading zeros (E8).
        if (command.method == PaymentMethod.CHEQUE) {
            chequeHolder(command.bankAccountId, keyOf(command.method, checkNotNull(command.reference)))?.let {
                throw ApiException(PayErrorCode.PAY_CHEQUE_DUPLICATE, mapOf("payment" to it))
            }
        }

        // Step 8 (since slice 14b): the reference, once per bank account and kind of voucher (E14, BR-TRE-018); a legacy transfer's
        // claims nothing, an ACH or electronic payment without one claims when it is completed (UC-PAY-025).
        val now = clock.instant()
        val id = UuidV7.generate(now)
        voucherKindOf(command.method)?.let { kind ->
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

        // Step 9: the number, the round, the payment and its lines, the audit event.
        val number = numbers.next(SERIES, command.paymentDate.year)
        val round = approvals.submit(Subject(SubjectType.PAYMENT, id), session.userId)
        val tenant = TenantContext.require()
        // BR-PAY-006, BR-PAY-045: the total is what the payment applies to payables; the bank pays it less the ISR, plus the advances.
        val total = stored.filter { it.kind == PaymentLineKind.APLICACION || it.kind == PaymentLineKind.REGULARIZACION }.sumOf { it.amount }
        val isrTotal = isr.sumOf { it.amount }
        val bankAmount = total - isrTotal + bankDelta(stored)
        if (bankAmount <= 0) throw ApiException(PayErrorCode.PAY_BANK_AMOUNT_NOT_POSITIVE) // E19
        try {
            jdbc
                .sql(
                    "INSERT INTO supplier_payment (id, tenant_id, number, supplier_id, bank_account_id, bank_ledger_account_id, method, " +
                        "reference, payment_date, total, isr_total, bank_amount, line_count, notes, current_round_id, payee_fingerprint, " +
                        "created_at, created_by, updated_at, updated_by) " +
                        "VALUES (:id, :tenant, :number, :supplier, :bank, :ledger, :method, " +
                        ":reference, :date, :total, :isrTotal, :bankAmount, :lineCount, :notes, :round, :payee, :now, :user, :now, :user)",
                ).params(
                    mapOf(
                        "id" to id,
                        "tenant" to tenant,
                        "number" to number,
                        "supplier" to supplier.id,
                        "bank" to bank.id,
                        "ledger" to bank.ledgerAccountId,
                        "method" to command.method.name,
                        "reference" to command.reference,
                        "date" to command.paymentDate,
                        "total" to total,
                        "isrTotal" to isrTotal,
                        "bankAmount" to bankAmount,
                        "lineCount" to stored.size,
                        "notes" to command.notes,
                        "round" to round.id,
                        // BR-PAY-020: the payee the preparer saw, which the approval must still find.
                        "payee" to fingerprintOf(payeeOf(supplier)),
                        "now" to now.toSqlTimestamp(),
                        "user" to session.userId,
                    ),
                ).update()
        } catch (duplicate: DuplicateKeyException) {
            // Two preparations of one cheque number at once: the index refused the second after the first committed. The
            // transaction is aborted, so the other payment's number cannot be read here.
            if (duplicate.message.orEmpty().contains(CHEQUE_INDEX)) throw ApiException(PayErrorCode.PAY_CHEQUE_DUPLICATE)
            throw duplicate
        }
        stored.forEach { line ->
            val adjustment = line.adjustment
            jdbc
                .sql(
                    "INSERT INTO supplier_payment_line (tenant_id, payment_id, line_no, kind, invoice_id, advance_id, " +
                        "regularisation_id, credit_note_id, amount, isr_suggested, isr_amount, isr_reason, account_id, side, " +
                        "description, branch_id, cost_center_id, business_line_id, project_id) VALUES (:tenant, :payment, :lineNo, " +
                        ":kind, :invoice, :advance, :regularisation, :creditNote, :amount, :suggested, :isr, :reason, :account, " +
                        ":side, :description, :branch, :costCenter, :businessLine, :project)",
                ).param("tenant", tenant)
                .param("payment", id)
                .param("lineNo", line.lineNo)
                .param("kind", line.kind.name)
                .param("invoice", line.invoiceId)
                .param("advance", line.advanceId)
                .param("regularisation", line.regularisationId)
                .param("creditNote", line.creditNoteId)
                .param("amount", line.amount)
                .param("suggested", line.isrSuggested)
                .param("isr", line.isrAmount)
                .param("reason", line.isrReason)
                .param("account", adjustment?.accountId)
                .param("side", adjustment?.side?.name)
                .param("description", adjustment?.description)
                .param("branch", adjustment?.branchId)
                .param("costCenter", adjustment?.costCenterId)
                .param("businessLine", adjustment?.businessLineId)
                .param("project", adjustment?.projectId)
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
                        "supplier" to supplier.code,
                        "bankAccount" to bank.name,
                        "method" to command.method.name,
                        "reference" to command.reference,
                        "paymentDate" to command.paymentDate.toString(),
                        "total" to total,
                        "isrTotal" to isrTotal,
                        "bankAmount" to bankAmount,
                        "advances" to
                            command.lines.mapNotNull { line ->
                                line.advanceId?.let { mapOf("advance" to advanceRows.getValue(it).number, "amount" to line.amount) }
                            },
                        "adjustments" to
                            stored.mapNotNull { line ->
                                line.adjustment?.let {
                                    mapOf("side" to it.side.name, "amount" to line.amount, "description" to it.description)
                                }
                            },
                        "notes" to
                            stored.mapNotNull { line ->
                                sources.of(line)?.let { mapOf("kind" to line.kind.name, "note" to it.number, "amount" to line.amount) }
                            },
                        "invoices" to
                            command.lines.mapIndexedNotNull { index, it ->
                                val invoiceId = it.invoiceId ?: return@mapIndexedNotNull null
                                mapOf(
                                    "invoice" to invoices.getValue(invoiceId).number,
                                    "amount" to it.amount,
                                    "isrSuggested" to isr[index].suggested,
                                    "isrAmount" to isr[index].amount,
                                    "isrReason" to isr[index].reason,
                                )
                            },
                    ),
            ),
        )
        return get(id, session)
    }

    // ---- UC-PAY-009 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-009. The step and flow numbers are the use case's. */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): SupplierPaymentResponse {
        // Step 3.
        val row = pending(id, expectedVersion)
        // Step 4: the engine applies BR-APR-002 and closes the one-step round (E3).
        approvals.approve(row.roundId, session.userId)
        // Step 5: the invoices in id order, then the supplier (E4, E5), then (since slice 14c-1) the advances in id order (E14).
        val lines = lines(id)
        // Since slice 14d-2: the notes its lines name, locked before the invoices (the order of the preparation).
        val sources = lockSources(lines.mapNotNull { it.regularisationId }, lines.mapNotNull { it.creditNoteId })
        val invoices = lockInvoices(lines.mapNotNull { it.invoiceId })
        val supplier = checkNotNull(suppliers.lock(row.supplierId)) { "a foreign key" }
        val advanceRows = advances.lockAll(lines.mapNotNull { it.advanceId })
        checkSupplier(supplier, row.method)
        checkNotes(lines, sources, own = id) // E19, E20 (since slice 14d-2)
        checkAdvances(
            lines.map { PaymentLineCommand(it.invoiceId, it.amount, kind = it.kind, advanceId = it.advanceId) },
            advanceRows,
            supplier.id,
            own = id,
        )
        // BR-PAY-045: the account an advance lives on, the role ADVANCES's at its first payment (E15). The role's row is held
        // shared (slice 14c-1 part b) so a change of the role waits for the payment, whose advance_guard checks the account is still
        // the role's when the advance is marked paid.
        val advancesAccount =
            if (advanceRows.values.any { it.accountId == null }) {
                systemAccounts.accountForShare(ROLE_ADVANCES)
                    ?: throw ApiException(PayErrorCode.PAY_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_ADVANCES))
            } else {
                null
            }
        checkAdvanceAccounts(advanceRows.values, advancesAccount)
        // BR-PAY-043 (E17): the adjustments' accounts again, read shared until the posting.
        checkAdjustments(lines.mapNotNull { it.adjustment })
        // BR-PAY-020: the payee is still the one the payment was prepared for (E11). A payment prepared before the fingerprint was
        // kept has none: it is refused too (fails closed), so it is rejected and prepared again.
        val payee = payeeOf(supplier)
        if (row.payeeFingerprint == null || row.payeeFingerprint != fingerprintOf(payee)) {
            throw ApiException(PayErrorCode.PAY_PAYEE_CHANGED)
        }
        // Step 6: the bank account, marked only when still usable (E6, E7); the amounts still within the invoices (BR-PAY-013).
        val bank = checkNotNull(bankAccounts.markUsed(row.bankAccountId, row.bankLedgerAccountId, session.userId)) { "a foreign key" }
        if (!bank.active) throw ApiException(PayErrorCode.PAY_BANK_ACCOUNT_INACTIVE)
        if (bank.ledgerAccountId != row.bankLedgerAccountId) throw ApiException(PayErrorCode.PAY_BANK_ACCOUNT_CHANGED)
        checkDestination(row.method, bank.bankCode, supplier.bankCode) // E18, BR-PAY-042
        checkAvailable(lines, invoices, own = id)
        // BR-PAY-026: the fiscal profile, the whole-payment condition and the ISR account, again under the locks (E12, E13).
        checkIsr(lines, supplier, invoices, own = id)
        val withheldLines = lines.filter { it.isrAmount > 0 }
        val isrAccountId = if (withheldLines.isEmpty()) null else isrAccount()
        // Step 7: the entry. Each debit copies the credit line of its invoice's entry: its payables account and its dimensions
        // (BR-PAY-018, BR-JRN-015); then one credit per line with ISR on the account of the role ISR_WITHHELD, with no dimension;
        // the bank last, for the total less the ISR.
        val creditAdjustments = lines.filter { it.adjustment?.side == AdjustmentSide.CREDITO }
        val offsets = lines.filter { it.kind == PaymentLineKind.COMPENSACION }
        val postingLines =
            (lines - creditAdjustments.toSet() - offsets.toSet()).map { line ->
                // BR-PAY-043: an adjustment copies nothing; the entry line is the line's own, with its dimensions.
                line.adjustment?.let { adjustment ->
                    return@map PostingLine(
                        accountId = adjustment.accountId,
                        debit = line.amount,
                        credit = 0,
                        description = adjustment.description,
                        branchId = adjustment.branchId,
                        costCenterId = adjustment.costCenterId,
                        businessLineId = adjustment.businessLineId,
                        projectId = adjustment.projectId,
                    )
                }
                // BR-PAY-051: a REGULARIZACION line copies the credit line of its ABONO note's entry, the supplier-side line.
                if (line.kind == PaymentLineKind.REGULARIZACION) {
                    val note = checkNotNull(sources.of(line))
                    val credit =
                        postings.lines(checkNotNull(note.entryId)).firstOrNull { it.credit > 0 }
                            ?: error("an ABONO note's entry credits its supplier-side account (BR-PAY-051)")
                    return@map PostingLine(
                        accountId = credit.accountId,
                        debit = line.amount,
                        credit = 0,
                        description = "Regularización ${note.number}",
                        branchId = credit.branchId,
                        costCenterId = credit.costCenterId,
                        businessLineId = credit.businessLineId,
                        projectId = credit.projectId,
                    )
                }
                // BR-PAY-045: an ANTICIPO line debits the advance's account with its branch (the payment's check proves it).
                line.advanceId?.let { advanceId ->
                    val advance = advanceRows.getValue(advanceId)
                    return@map PostingLine(
                        accountId = advance.accountId ?: checkNotNull(advancesAccount),
                        debit = line.amount,
                        credit = 0,
                        description = "Anticipo ${advance.number}",
                        branchId = advance.branchId,
                    )
                }
                val invoice = invoices.getValue(line.invoice)
                val credit =
                    postings.lines(invoice.entryId).firstOrNull { it.credit > 0 }
                        ?: error("an invoice's entry credits its payables account (BR-PAY-012)")
                PostingLine(
                    accountId = credit.accountId,
                    debit = line.amount,
                    credit = 0,
                    description = "Aplicación factura ${invoice.number}",
                    branchId = credit.branchId,
                    costCenterId = credit.costCenterId,
                    businessLineId = credit.businessLineId,
                    projectId = credit.projectId,
                )
            } +
                withheldLines.map { line ->
                    PostingLine(
                        accountId = checkNotNull(isrAccountId),
                        debit = 0,
                        credit = line.isrAmount,
                        description = "Retención ISR factura ${invoices.getValue(line.invoice).number}",
                    )
                } +
                creditAdjustments.map { line ->
                    val adjustment = checkNotNull(line.adjustment)
                    PostingLine(
                        accountId = adjustment.accountId,
                        debit = 0,
                        credit = line.amount,
                        description = adjustment.description,
                        branchId = adjustment.branchId,
                        costCenterId = adjustment.costCenterId,
                        businessLineId = adjustment.businessLineId,
                        projectId = adjustment.projectId,
                    )
                } +
                // BR-PAY-052: an offset credits the account its source debited, with the source's branch alone.
                offsets.map { line ->
                    val note = checkNotNull(sources.of(line))
                    PostingLine(
                        accountId = checkNotNull(note.offsetAccountId) { "a posted note has the account its entry debited" },
                        debit = 0,
                        credit = line.amount,
                        description = "Compensación ${note.number}",
                        branchId = note.branchId,
                    )
                } +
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
                    type = ENTRY_TYPE,
                    date = row.paymentDate,
                    concept =
                        listOfNotNull("Pago ${row.number} · ${supplier.legalName} · ${row.method.name}", row.reference)
                            .joinToString(" ")
                            .take(MAX_CONCEPT),
                    reference = row.number,
                    lines = postingLines,
                    actor = session.userId,
                ),
            )
        // Step 8: the status (the balance trigger lowers supplier_balance), the withholdings, the audit event.
        setStatus(
            row,
            "status = 'CONTABILIZADO', entry_id = :entry",
            mapOf("entry" to entry.id),
            session,
        )
        // BR-PAY-005: one withholding per line with ISR, PENDIENTE_SAT, with the due date of BR-TAX-025.
        withheldLines.forEach { line ->
            insertWithholding(row, line, invoices.getValue(line.invoice), checkNotNull(isrAccountId), session)
        }
        // BR-PAY-045: each advance paid, on the account its line debited.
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
                        "total" to row.total,
                        "isrTotal" to row.isrTotal,
                        "bankAmount" to row.bankAmount,
                        "isr" to
                            lines.filter { it.isrSuggested > 0 }.map {
                                mapOf(
                                    "invoice" to invoices.getValue(it.invoice).number,
                                    "suggested" to it.isrSuggested,
                                    "withheld" to it.isrAmount,
                                    "reason" to it.isrReason,
                                )
                            },
                        "advances" to advanceRows.values.sortedBy { it.number }.map { it.number },
                        "entry" to entry.number,
                        // BR-PAY-020: who was paid, the account number masked (ADR-0010: no whole sensitive data in the log).
                        "payee" to
                            mapOf(
                                "beneficiary" to payee.beneficiary,
                                "bankName" to payee.bankName,
                                "bankAccountNumber" to masked(payee.bankAccountNumber),
                            ),
                    ),
            ),
        )
        return get(id, session)
    }

    // ---- UC-PAY-011 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-011. The invoices are not locked: a rejection only frees what the payment held. */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): SupplierPaymentResponse {
        val row = pending(id, expectedVersion)
        approvals.reject(row.roundId, session.userId, reason) // E3
        // Since slice 14d-2: the notes its lines name, locked before anything else is written (its deferred checks lock them).
        val stored = lines(id)
        lockSources(stored.mapNotNull { it.regularisationId }, stored.mapNotNull { it.creditNoteId })
        setStatus(row, "status = 'RECHAZADO'", emptyMap(), session)
        // BR-TRE-018: a rejection frees its reference, a cheque's number too (BR-PAY-016).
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

    // ---- UC-PAY-010 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-010. The step and flow numbers are the use case's. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): SupplierPaymentResponse {
        val row = find(id, lock = true) ?: throw notFound() // E2
        refuseVoidByAuthor(DocumentType.SUPPLIER_PAYMENT, row.createdBy, session.userId) // E9, BR-APR-007: the preparer
        if (row.status != PaymentStatus.CONTABILIZADO) {
            throw ApiException(PayErrorCode.PAY_PAYMENT_STATUS_INVALID, mapOf("status" to row.status.name)) // E3
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E6
        val stored = lines(id)
        // Since slice 14d-2: the notes its lines name, locked first (the order of every payment writer), since the void's deferred
        // checks lock them and a note's void locks the note, then the supplier.
        lockSources(stored.mapNotNull { it.regularisationId }, stored.mapNotNull { it.creditNoteId })
        lockInvoices(stored.mapNotNull { it.invoiceId })
        checkNotNull(suppliers.lock(row.supplierId)) { "a foreign key" }
        // BR-PAY-045 (since slice 14c-1): the advances it paid, locked in id order after the supplier, each still paid by it.
        val advanceRows = advances.lockAll(stored.mapNotNull { it.advanceId })
        advanceRows.values.sortedBy { it.id }.forEach { advance ->
            if (advance.status != AdvanceStatus.PAGADO) {
                throw ApiException(
                    PayErrorCode.PAY_ADVANCE_STATUS_INVALID,
                    mapOf("status" to advance.status.name, "advance" to advance.number),
                )
            }
            // E13 (slice 14c-1 part b, BR-PAY-045, BR-PAY-032): no void while a posted invoice applies the advance, read under its
            // lock, which every application takes; the invoice is voided first (UC-PAY-004 gives the application back).
            // Slice 14c-1 part c (BR-PAY-031): nor while a live refund returns part of it; the refund is voided first (UC-PAY-034).
            (advances.applyingInvoice(advance.id) ?: advances.liveRefund(advance.id))?.let {
                throw ApiException(PayErrorCode.PAY_ADVANCE_IN_USE, mapOf("advance" to advance.number, "document" to it))
            }
        }
        // BR-PAY-028: the payment's withholdings, locked in id order after the supplier; none may have reached SAT (E11).
        val withholdings = lockWithholdings(id)
        withholdings
            .firstOrNull { it.status == WITHHOLDING_IN_SAT || it.status == WITHHOLDING_PAID_SAT }
            ?.let { throw ApiException(PayErrorCode.PAY_ISR_WITHHELD_PAID, withheldPaidParams(it)) }
        val voided = postings.voidFor(DocumentRef(DocumentType.SUPPLIER_PAYMENT, id), reason, session.userId) // E4
        voidWithholdings(withholdings, session)
        check(voided.size == 1) { "a posted payment has exactly one live entry (the database checks it at commit)" }
        advanceRows.values.forEach { advances.markUnpaid(it, session) } // BR-PAY-045: back to PENDIENTE_PAGO
        // BR-TRE-018 (c-82 c): a void frees an ACH or electronic reference; a voided cheque keeps its number (BR-PAY-016).
        if (row.method != PaymentMethod.CHEQUE) bankReferences.release(DocumentRef(DocumentType.SUPPLIER_PAYMENT, id), session.userId)
        setStatus(
            row,
            "status = 'ANULADO', void_reason = :reason, voided_at = :now, voided_by = :user",
            mapOf("reason" to reason),
            session,
        )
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

    // ---- UC-PAY-025 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-025. The step and flow numbers are the use case's. */
    @Transactional
    fun setReference(
        id: UUID,
        expectedVersion: Long,
        reference: String,
        lot: String?,
        session: CurrentSession,
    ): SupplierPaymentResponse {
        // Step 3: the payment, locked; posted (E3), by ACH or ELECTRONICO (E7), at the version read (E4).
        val row = find(id, lock = true) ?: throw notFound()
        if (row.status != PaymentStatus.CONTABILIZADO) {
            throw ApiException(PayErrorCode.PAY_PAYMENT_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        val kind = voucherKindOf(row.method)
        if (kind == null ||
            kind == VoucherKind.CHEQUE
        ) {
            throw ApiException(PayErrorCode.PAY_REFERENCE_METHOD, mapOf("method" to row.method.name))
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        // Step 4: the entry, locked FOR NO KEY UPDATE, so a match of it (which takes it FOR SHARE) waits or is seen; frozen from the
        // first match, open or closed (E5, BR-PAY-029).
        val entryId = checkNotNull(row.entryId) { "a posted payment has its entry (supplier_payment_entry_ck)" }
        checkNotNull(postings.lockEntry(entryId)) { "a foreign key" }
        if (bankReconciliations.matches(listOf(entryId)).isNotEmpty()) throw ApiException(PayErrorCode.PAY_REFERENCE_FROZEN)
        // Step 5: the reference, once per bank account and kind (E6, BR-TRE-018); the old one released.
        bankReferences.replace(row.bankAccountId, kind, reference, DocumentRef(DocumentType.SUPPLIER_PAYMENT, id), session.userId)
        val now = clock.instant()
        setStatus(
            row,
            "reference = :reference, bank_lot = :lot, reference_set_at = :setAt, reference_set_by = :user",
            mapOf("reference" to reference, "lot" to lot, "setAt" to now.toSqlTimestamp()),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "supplier_payment.reference",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "reference" to row.reference, "lot" to row.bankLot),
                after = mapOf("number" to row.number, "reference" to reference, "lot" to lot, "setAt" to now.toString()),
            ),
        )
        return get(id, session)
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /** The payment [id] locked, pending and at [expectedVersion] (UC-PAY-009 E2, E9; UC-PAY-011 E4, E5). */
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

    /**
     * BR-PAY-045 (slice 14c-1), under the supplier's and the advances' locks: each `ANTICIPO` line pays an advance of the payment's
     * supplier (an import's included, an employee's not: `PAY_ADVANCE_NOT_ALLOWED`), still `PENDIENTE_PAGO`
     * (`PAY_ADVANCE_STATUS_INVALID`) and named by no other payment pending approval ([own], the payment being approved, aside;
     * `PAY_ADVANCE_IN_USE`). UC-PAY-008 E15, E16; UC-PAY-009 E14.
     */
    private fun checkAdvances(
        lines: List<PaymentLineCommand>,
        advanceRows: Map<UUID, AdvanceService.Locked>,
        supplierId: UUID,
        own: UUID?,
    ) {
        lines.mapNotNull { it.advanceId }.forEach { advanceId ->
            val advance = advanceRows.getValue(advanceId)
            val employees = advance.kind == AdvanceKind.EMPLEADO || advance.kind == AdvanceKind.SUELDO
            if (employees || advance.supplierId != supplierId) {
                throw ApiException(
                    PayErrorCode.PAY_ADVANCE_NOT_ALLOWED,
                    mapOf("reason" to if (employees) "KIND" else "SUPPLIER", "advance" to advance.number),
                )
            }
            if (advance.status != AdvanceStatus.PENDIENTE_PAGO) {
                throw ApiException(
                    PayErrorCode.PAY_ADVANCE_STATUS_INVALID,
                    mapOf("status" to advance.status.name, "advance" to advance.number),
                )
            }
            advances.pendingPayment(advanceId, except = own)?.let {
                throw ApiException(PayErrorCode.PAY_ADVANCE_IN_USE, mapOf("advance" to advance.number, "document" to it))
            }
        }
    }

    /**
     * BR-PAY-018 as revised by slice 14c-1, UC-PAY-009 E16: the ledger exempts every debit of a supplier payment from the active and
     * the required-dimension checks because each copies its invoice's credit line (BR-JRN-015); an advance's debit copies nothing, so
     * its account is checked here instead, read `FOR SHARE` until the posting: an active posting account that requires no dimension
     * (the debit carries the advance's branch alone). `PAY_ADVANCE_NOT_ALLOWED` with `reason` `ACCOUNT`.
     */
    internal fun checkAdvanceAccounts(
        advanceRows: Collection<AdvanceService.Locked>,
        advancesAccount: UUID?,
    ) {
        if (advanceRows.isEmpty()) return
        val accountOf = advanceRows.associate { it.id to (it.accountId ?: checkNotNull(advancesAccount)) }
        val found = accounts.find(accountOf.values.distinct(), forShare = true)
        advanceRows.sortedBy { it.number }.forEach { advance ->
            val account = found[accountOf.getValue(advance.id)]
            if (account == null || !account.usable || account.requiredDimensions.isNotEmpty()) {
                throw ApiException(
                    PayErrorCode.PAY_ADVANCE_NOT_ALLOWED,
                    mapOf("reason" to "ACCOUNT", "advance" to advance.number, "account" to (account?.code ?: "")),
                )
            }
        }
    }

    /** UC-PAY-007: the advances the payment's `ANTICIPO` lines pay, as the page shows them. */
    private fun advanceRefs(ids: Collection<UUID>): Map<UUID, PaymentAdvanceRef> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, number, kind, advance_date, amount, status, purpose FROM advance WHERE tenant_id = :tenant " +
                    "AND id = ANY(:ids) ORDER BY id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ ->
                PaymentAdvanceRef(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    kind = AdvanceKind.valueOf(rs.getString("kind")),
                    advanceDate = rs.getObject("advance_date", LocalDate::class.java),
                    amount = rs.getLong("amount"),
                    status = AdvanceStatus.valueOf(rs.getString("status")),
                    purpose = rs.getString("purpose"),
                )
            }.list()
            .associateBy { it.id }
    }

    /** BR-PAY-052: the offsets, the credit lines that follow the adjustments' (the entry's order), after the [before] lines. */
    private fun offsetLines(
        offsets: List<PaymentOffsetCommand>,
        before: Int,
    ): List<StoredLine> =
        offsets.mapIndexed { index, it ->
            StoredLine(
                before + index + 1,
                null,
                it.amount,
                kind = PaymentLineKind.COMPENSACION,
                regularisationId = it.regularisationId,
                creditNoteId = it.creditNoteId,
            )
        }

    /**
     * BR-PAY-051, BR-PAY-052: the notes [regularisations] and [creditNotes] name, locked `FOR NO KEY UPDATE` in id order, the
     * regularisation notes first. Taken before the invoices and the supplier, as the credit note's void takes its own (note, then
     * invoice, then supplier), so the two cannot deadlock.
     */
    private fun lockSources(
        regularisations: Collection<UUID>,
        creditNotes: Collection<UUID>,
    ): NoteSources {
        val tenant = TenantContext.require()
        val regs =
            if (regularisations.isEmpty()) {
                emptyMap()
            } else {
                jdbc
                    .sql(
                        "SELECT id, number, supplier_id, kind, note_date, status, amount, side_account_id, branch_id, entry_id " +
                            "FROM supplier_regularisation WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR NO KEY UPDATE",
                    ).param("tenant", tenant)
                    .param("ids", SqlArrayValue("uuid", *regularisations.distinct().toTypedArray()))
                    .query { rs, _ ->
                        NoteSource(
                            id = rs.getObject("id", UUID::class.java),
                            credit = false,
                            number = rs.getString("number"),
                            supplierId = rs.getObject("supplier_id", UUID::class.java),
                            noteDate = rs.getObject("note_date", LocalDate::class.java),
                            status = rs.getString("status"),
                            noteKind = rs.getString("kind"),
                            capacity = rs.getLong("amount"),
                            offsetAccountId = rs.getObject("side_account_id", UUID::class.java),
                            branchId = rs.getObject("branch_id", UUID::class.java),
                            entryId = rs.getObject("entry_id", UUID::class.java),
                        )
                    }.list()
                    .associateBy { it.id }
            }
        val credits =
            if (creditNotes.isEmpty()) {
                emptyMap()
            } else {
                jdbc
                    .sql(
                        "SELECT id, number, supplier_id, note_date, status, debit_amount, debit_account_id, branch_id, entry_id " +
                            "FROM supplier_credit_note WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR NO KEY UPDATE",
                    ).param("tenant", tenant)
                    .param("ids", SqlArrayValue("uuid", *creditNotes.distinct().toTypedArray()))
                    .query { rs, _ ->
                        NoteSource(
                            id = rs.getObject("id", UUID::class.java),
                            credit = true,
                            number = rs.getString("number"),
                            supplierId = rs.getObject("supplier_id", UUID::class.java),
                            noteDate = rs.getObject("note_date", LocalDate::class.java),
                            status = rs.getString("status"),
                            noteKind = null,
                            capacity = rs.getLong("debit_amount"),
                            offsetAccountId = rs.getObject("debit_account_id", UUID::class.java),
                            branchId = rs.getObject("branch_id", UUID::class.java),
                            entryId = rs.getObject("entry_id", UUID::class.java),
                        )
                    }.list()
                    .associateBy { it.id }
            }
        return NoteSources(regs, credits)
    }

    /**
     * UC-PAY-008 E3: a line's or an offset's note is missing (`REFERENCE_NOT_FOUND`), another supplier's or not of the kind the line
     * spends, `ABONO` for a `REGULARIZACION` line and `CARGO` for an offset (`REFERENCE_NOT_ALLOWED`). Nothing for a source found.
     */
    private fun sourceFault(
        field: String,
        source: NoteSource?,
        supplierId: UUID,
        kind: String?,
    ): List<FieldError> =
        when {
            source == null -> listOf(FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND))
            source.supplierId != supplierId || (kind != null && source.noteKind != kind) ->
                listOf(FieldError(field, FieldErrorCode.REFERENCE_NOT_ALLOWED))
            else -> emptyList()
        }

    /** What each of [ids] is held for by pending and posted payments other than [own], the sum of their note lines. */
    private fun heldByOthers(
        ids: Collection<UUID>,
        own: UUID?,
    ): Map<UUID, Long> =
        jdbc
            .sql(
                "SELECT coalesce(l.regularisation_id, l.credit_note_id) AS id, sum(l.amount) AS held FROM supplier_payment_line l " +
                    "JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id WHERE l.tenant_id = :tenant AND " +
                    "(l.regularisation_id = ANY(:ids) OR l.credit_note_id = ANY(:ids)) AND p.id <> :own AND " +
                    "p.status IN ('PENDIENTE_APROBACION', 'CONTABILIZADO') GROUP BY 1 ORDER BY 1",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .param("own", own ?: NO_PAYMENT)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getLong("held") }
            .list()
            .toMap()

    /**
     * BR-PAY-051, BR-PAY-052, under the notes' locks: an offset or an `ABONO` application rides on a payment that applies an invoice
     * (`PAY_OFFSET_REQUIRES_INVOICE`), each note is `CONTABILIZADA` (`PAY_REGULARISATION_STATUS_INVALID`, or
     * `PAY_CREDIT_NOTE_STATUS_INVALID`) and each line is at most what the note still holds open, less what the other pending and
     * posted payments hold ([own], the payment being approved, aside; `PAY_OFFSET_ABOVE_OPEN`).
     */
    private fun checkNotes(
        lines: List<StoredLine>,
        sources: NoteSources,
        own: UUID?,
    ) {
        val noted = lines.filter { it.noteId != null }
        if (noted.isEmpty()) return
        if (lines.none { it.kind == PaymentLineKind.APLICACION }) throw ApiException(PayErrorCode.PAY_OFFSET_REQUIRES_INVOICE)
        val held = heldByOthers(noted.map { checkNotNull(it.noteId) }, own)
        noted.forEach { line ->
            val note = checkNotNull(sources.of(line)) { "a note a line names exists (a foreign key)" }
            if (note.status != NOTE_POSTED) {
                throw ApiException(
                    if (note.credit) PayErrorCode.PAY_CREDIT_NOTE_STATUS_INVALID else PayErrorCode.PAY_REGULARISATION_STATUS_INVALID,
                    mapOf("status" to note.status),
                )
            }
            val open = note.capacity - (held[note.id] ?: 0L)
            if (line.amount > open) {
                throw ApiException(
                    PayErrorCode.PAY_OFFSET_ABOVE_OPEN,
                    mapOf("line" to line.lineNo, "source" to note.number, "open" to open, "amount" to line.amount),
                )
            }
        }
    }

    /** UC-PAY-007: the notes the payment's `REGULARIZACION` and `COMPENSACION` lines name, as the page shows them. */
    private fun noteRefs(stored: List<StoredLine>): Map<UUID, PaymentNoteRef> {
        val regs = stored.mapNotNull { it.regularisationId }.distinct()
        val credits = stored.mapNotNull { it.creditNoteId }.distinct()
        if (regs.isEmpty() && credits.isEmpty()) return emptyMap()
        val tenant = TenantContext.require()
        val result = mutableMapOf<UUID, PaymentNoteRef>()
        if (regs.isNotEmpty()) {
            jdbc
                .sql(
                    "SELECT id, number, note_date, amount FROM supplier_regularisation WHERE tenant_id = :tenant AND id = ANY(:ids) " +
                        "ORDER BY id",
                ).param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *regs.toTypedArray()))
                .query { rs, _ ->
                    PaymentNoteRef(
                        rs.getObject("id", UUID::class.java),
                        "REGULARISATION",
                        rs.getString("number"),
                        rs.getObject("note_date", LocalDate::class.java),
                        rs.getLong("amount"),
                    )
                }.list()
                .forEach { result[it.id] = it }
        }
        if (credits.isNotEmpty()) {
            jdbc
                .sql(
                    "SELECT id, number, note_date, debit_amount FROM supplier_credit_note WHERE tenant_id = :tenant AND id = ANY(:ids) " +
                        "ORDER BY id",
                ).param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *credits.toTypedArray()))
                .query { rs, _ ->
                    PaymentNoteRef(
                        rs.getObject("id", UUID::class.java),
                        "CREDIT_NOTE",
                        rs.getString("number"),
                        rs.getObject("note_date", LocalDate::class.java),
                        rs.getLong("debit_amount"),
                    )
                }.list()
                .forEach { result[it.id] = it }
        }
        return result
    }

    /** BR-PAY-043: the adjustment lines in the order the entry needs, after the [before] lines of the body: debits, then credits. */
    private fun adjustmentLines(
        adjustments: List<PaymentAdjustmentCommand>,
        before: Int,
    ): List<StoredLine> =
        (adjustments.filter { it.side == AdjustmentSide.DEBITO } + adjustments.filter { it.side == AdjustmentSide.CREDITO })
            .mapIndexed { index, it ->
                StoredLine(
                    before + index + 1,
                    null,
                    it.amount,
                    kind = PaymentLineKind.AJUSTE,
                    adjustment =
                        StoredAdjustment(
                            it.accountId,
                            it.side,
                            it.description,
                            it.branchId,
                            it.costCenterId,
                            it.businessLineId,
                            it.projectId,
                        ),
                )
            }

    /**
     * BR-PAY-018, BR-PAY-043, BR-PAY-045: what the bank is paid beyond the total less the ISR: the advances and the adjustment debits
     * less the adjustment credits.
     */
    private fun bankDelta(lines: List<StoredLine>): Long =
        lines.sumOf {
            when {
                it.kind == PaymentLineKind.ANTICIPO || it.adjustment?.side == AdjustmentSide.DEBITO -> it.amount
                it.adjustment?.side == AdjustmentSide.CREDITO || it.kind == PaymentLineKind.COMPENSACION -> -it.amount
                else -> 0L
            }
        }

    /**
     * BR-PAY-042 (UC-PAY-008 E18, UC-PAY-009 E18): an ACH needs the payee's bank code to differ from the paying account's, an
     * ELECTRONICO payment needs the same code, and a bank with no code fits neither; a cheque has no destination bank.
     */
    internal fun checkDestination(
        method: PaymentMethod,
        bankCode: String?,
        payeeCode: String?,
    ) {
        if (method != PaymentMethod.ACH && method != PaymentMethod.ELECTRONICO) return
        val reason =
            when {
                bankCode == null || payeeCode == null -> "UNKNOWN"
                method == PaymentMethod.ACH && bankCode == payeeCode -> "SAME"
                method == PaymentMethod.ELECTRONICO && bankCode != payeeCode -> "DIFFERENT"
                else -> null
            }
        if (reason != null) throw ApiException(PayErrorCode.PAY_DESTINATION_BANK, mapOf("method" to method.name, "reason" to reason))
    }

    /**
     * BR-PAY-043 (UC-PAY-008 E17, UC-PAY-009 E17): each adjustment's account, read `FOR SHARE` until the posting, is an active
     * posting account that no system role, subledger group, bank account or item names, outside the company's excluded groups
     * (read shared too), and the dimensions it requires are given. The ledger exempts a payment's debits from the active and
     * required-dimension checks (BR-JRN-015), so the database proves them again at the approval for an adjustment debit.
     */
    private fun checkAdjustments(adjustments: List<StoredAdjustment>) {
        if (adjustments.isEmpty()) return
        val ids = adjustments.map { it.accountId }.distinct()
        val found = accounts.find(ids, forShare = true)
        val excluded = paymentSettings.excludedPrefixesShared()
        val held =
            ids.filter { id -> holds.any { it.holder(EXPENSE_HOLD_ROLE, id) != null } }.toSet() +
                controlled.flatMap { it.controlledAmong(ids) }
        val errors = mutableListOf<FieldError>()
        adjustments.forEachIndexed { index, adjustment ->
            val account = found[adjustment.accountId]
            if (account == null) {
                errors += FieldError("$ADJUSTMENTS[$index].accountId", FieldErrorCode.REFERENCE_NOT_FOUND)
                return@forEachIndexed
            }
            val reason =
                when {
                    account.role != "POSTING" -> "NOT_POSTING"
                    account.status != "ACTIVE" -> "INACTIVE"
                    account.systemRoles.isNotEmpty() || account.subledgerGroup -> "SYSTEM_ROLE"
                    account.id in held -> "HELD"
                    excluded.any { account.code.startsWith(it) } -> "GROUP"
                    else -> null
                }
            if (reason != null) {
                throw ApiException(PayErrorCode.PAY_ADJUSTMENT_ACCOUNT_NOT_ALLOWED, mapOf("line" to index + 1, "reason" to reason))
            }
            if ("COST_CENTER" in account.requiredDimensions && adjustment.costCenterId == null) {
                errors += FieldError("$ADJUSTMENTS[$index].costCenterId", FieldErrorCode.REQUIRED)
            }
            if ("BUSINESS_LINE" in account.requiredDimensions && adjustment.businessLineId == null) {
                errors += FieldError("$ADJUSTMENTS[$index].businessLineId", FieldErrorCode.REQUIRED)
            }
            if ("PROJECT" in account.requiredDimensions && adjustment.projectId == null) {
                errors += FieldError("$ADJUSTMENTS[$index].projectId", FieldErrorCode.REQUIRED)
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    /** BR-PAY-014, BR-PAY-015: the supplier, read under its lock, is ACTIVO, with verified bank details for an electronic method. */
    private fun checkSupplier(
        supplier: SupplierTerms,
        method: PaymentMethod,
    ) {
        if (supplier.status != SUPPLIER_ACTIVE) {
            throw ApiException(PayErrorCode.PAY_SUPPLIER_NOT_ACTIVE, mapOf("supplier" to supplier.code, "status" to supplier.status))
        }
        if (method.electronic &&
            !supplier.bankVerified
        ) {
            throw ApiException(PayErrorCode.PAY_BANK_NOT_VERIFIED, mapOf("method" to method.name))
        }
    }

    /**
     * BR-PAY-013: each line's amount is at most its invoice's balance less what the invoice's other pending payments hold ([own], the
     * payment being approved, aside), read under the invoices' locks.
     */
    private fun checkAvailable(
        lines: List<StoredLine>,
        invoices: Map<UUID, InvoiceRow>,
        own: UUID?,
    ) {
        val paid = invoicePaid(jdbc, invoices.keys)
        val mine = own?.let { lines.filter { it.invoiceId != null }.associate { it.invoice to it.amount } } ?: emptyMap()
        lines.forEach { line ->
            if (line.invoiceId == null) return@forEach
            val invoice = invoices.getValue(line.invoice)
            val balance = invoiceBalance(invoice.status, invoice.payable, paid[invoice.id])
            val pending = (paid[invoice.id]?.pending ?: 0) - (mine[invoice.id] ?: 0)
            if (line.amount > balance - pending) {
                throw ApiException(
                    PayErrorCode.PAY_AMOUNT_ABOVE_BALANCE,
                    mapOf(
                        "line" to line.lineNo,
                        "invoice" to invoice.number,
                        "balance" to balance,
                        "pending" to pending,
                        "amount" to line.amount,
                    ),
                )
            }
        }
    }

    /** A withholding of a payment, as the void reads it under its lock. */
    private class WithholdingRow(
        val id: UUID,
        val lineNo: Int,
        val status: String,
        val satPaymentId: UUID?,
        val version: Long,
    )

    /** The payment's withholdings `FOR NO KEY UPDATE` in id order (the lock order of UseCase-PAY.md, slice 14a). */
    private fun lockWithholdings(paymentId: UUID): List<WithholdingRow> =
        jdbc
            .sql(
                "SELECT id, line_no, status, sat_payment_id, version FROM isr_withholding WHERE tenant_id = :tenant " +
                    "AND source_type = 'SUPPLIER_PAYMENT' AND source_id = :payment ORDER BY id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("payment", paymentId)
            .query { rs, _ ->
                WithholdingRow(
                    rs.getObject("id", UUID::class.java),
                    rs.getInt("line_no"),
                    rs.getString("status"),
                    rs.getObject("sat_payment_id", UUID::class.java),
                    rs.getLong("version"),
                )
            }.list()

    /** UC-PAY-010 E11's params: the payment to SAT that holds the withholding, when it can be named, and its status. */
    private fun withheldPaidParams(row: WithholdingRow): Map<String, Any?> =
        mapOf(
            "satPayment" to
                row.satPaymentId?.let {
                    jdbc
                        .sql("SELECT number FROM sat_payment WHERE tenant_id = :tenant AND id = :id")
                        .param("tenant", TenantContext.require())
                        .param("id", it)
                        .query(String::class.java)
                        .optional()
                        .orElse(null)
                },
            "status" to row.status,
        )

    /** BR-PAY-005: a voided payment's withholdings become `ANULADA`, each in its own conditional update. */
    private fun voidWithholdings(
        rows: List<WithholdingRow>,
        session: CurrentSession,
    ) {
        rows.forEach { row ->
            val updated =
                jdbc
                    .sql(
                        "UPDATE isr_withholding SET status = 'ANULADA', updated_at = :now, updated_by = :user, version = version + 1 " +
                            "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'PENDIENTE_SAT'",
                    ).param("now", clock.instant().toSqlTimestamp())
                    .param("user", session.userId)
                    .param("tenant", TenantContext.require())
                    .param("id", row.id)
                    .param("version", row.version)
                    .update()
            check(updated == 1) { "the withholding was locked and PENDIENTE_SAT, so the conditional update must find it" }
        }
    }

    /** BR-PAY-005: the withholding of [line], created in the approval's transaction, due on the date of BR-TAX-025. */
    private fun insertWithholding(
        payment: Row,
        line: StoredLine,
        invoice: InvoiceRow,
        account: UUID,
        session: CurrentSession,
    ) {
        val now = clock.instant()
        jdbc
            .sql(
                "INSERT INTO isr_withholding (id, tenant_id, source_type, source_id, line_no, supplier_id, invoice_id, base, suggested, " +
                    "amount, account_id, withholding_date, period_month, due_date, created_at, created_by, updated_at, updated_by) " +
                    "VALUES " +
                    "(:id, :tenant, 'SUPPLIER_PAYMENT', :payment, :lineNo, :supplier, :invoice, :base, :suggested, :amount, :account, " +
                    ":date, :month, :due, :now, :user, :now, :user)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", TenantContext.require())
            .param("payment", payment.id)
            .param("lineNo", line.lineNo)
            .param("supplier", payment.supplierId)
            .param("invoice", invoice.id)
            .param("base", checkNotNull(invoice.isrBase) { "a line with ISR is on an invoice with a base" })
            .param("suggested", line.isrSuggested)
            .param("amount", line.isrAmount)
            .param("account", account)
            .param("date", payment.paymentDate)
            .param("month", payment.paymentDate.withDayOfMonth(1))
            .param("due", withholding.isrDueDate(payment.paymentDate))
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
    }

    /** UC-PAY-007: the withholdings of the payment's lines by line number, for the page. */
    private fun withholdingsOf(paymentId: UUID): Map<Int, PaymentLineWithholding> =
        jdbc
            .sql(
                "SELECT line_no, id, status, due_date FROM isr_withholding WHERE tenant_id = :tenant " +
                    "AND source_type = 'SUPPLIER_PAYMENT' " +
                    "AND source_id = :payment ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("payment", paymentId)
            .query { rs, _ ->
                rs.getInt("line_no") to
                    PaymentLineWithholding(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("status"),
                        rs.getObject("due_date", LocalDate::class.java),
                    )
            }.list()
            .toMap()

    /**
     * BR-PAY-026: each line's ISR, from 0 up to BR-TAX-009 on its invoice's frozen base at the payment date (an absent amount is the
     * suggestion), and its reason, required when the amount differs from the suggestion or the invoice's mode is MANUAL. The faults
     * join [errors] (UC-PAY-008 E11).
     */
    private fun isrOf(
        command: PaymentCommand,
        invoices: Map<UUID, InvoiceRow>,
        errors: MutableList<FieldError>,
    ): List<LineIsr> =
        command.lines.mapIndexed { index, line ->
            val invoiceId = line.invoiceId ?: return@mapIndexed LineIsr(0, 0, null) // an ANTICIPO line withholds nothing
            val invoice = invoices.getValue(invoiceId)
            val base = invoice.isrBase
            // BR-PAY-046 (slice 14c-1 part b, a-61 a provisional): an invoice an advance paid part of withheld its ISR whole at the
            // application; its payment suggests none.
            val suggested =
                if (invoice.isrMode != null && base != null && invoice.advanceApplied == 0L) {
                    withholding.isrSuggested(base, command.paymentDate)
                } else {
                    0L
                }
            val amount = line.isrAmount ?: suggested
            if (amount > suggested) {
                errors += FieldError("lines[$index].isrAmount", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 0, "max" to suggested))
            }
            val reason = line.isrReason?.takeIf { suggested > 0 }
            if (suggested > 0 && (amount != suggested || invoice.isrMode == ISR_MANUAL) && reason == null) {
                errors += FieldError("lines[$index].isrReason", FieldErrorCode.REQUIRED)
            }
            LineIsr(suggested, amount, reason)
        }

    /**
     * BR-PAY-026, under the invoices' and the supplier's locks: a payment with a line whose suggestion is above 0 needs the supplier's
     * "perfil fiscal verificado" (E12); that line pays its invoice whole and nothing else names the invoice ([own], the payment being
     * approved, aside) (E13); and a line that withholds needs the account of the role `ISR_WITHHELD`.
     */
    private fun checkIsr(
        lines: List<StoredLine>,
        supplier: SupplierTerms,
        invoices: Map<UUID, InvoiceRow>,
        own: UUID?,
    ) {
        if (lines.none { it.isrSuggested > 0 }) return
        if (!supplier.fiscalVerified) {
            throw ApiException(PayErrorCode.PAY_SUPPLIER_FISCAL_NOT_VERIFIED, mapOf("supplier" to supplier.code)) // E12
        }
        val held = invoicePaid(jdbc, lines.filter { it.isrSuggested > 0 }.map { it.invoice })
        lines.forEach { line ->
            if (line.isrSuggested == 0L) return@forEach
            val invoice = invoices.getValue(line.invoice)
            val others = (held[invoice.id]?.let { it.posted + it.pending } ?: 0L) - (if (own != null) line.amount else 0L)
            if (line.amount != invoice.payable || others > 0) {
                throw ApiException(
                    PayErrorCode.PAY_ISR_FULL_PAYMENT_REQUIRED,
                    mapOf("line" to line.lineNo, "invoice" to invoice.number, "total" to invoice.payable, "isr" to line.isrSuggested),
                ) // E13
            }
        }
        if (lines.any { it.isrAmount > 0 }) isrAccount()
    }

    /** BR-COA-007: the account of the role `ISR_WITHHELD`, or `PAY_SYSTEM_ACCOUNT_MISSING`. */
    private fun isrAccount(): UUID =
        systemAccounts.accountFor(ROLE_ISR_WITHHELD)
            ?: throw ApiException(PayErrorCode.PAY_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_ISR_WITHHELD))

    /** BR-PAY-016: the number of a payment of [bankAccountId] that is not rejected with the cheque [key]. */
    internal fun chequeHolder(
        bankAccountId: UUID,
        key: String,
    ): String? =
        jdbc
            .sql(
                "SELECT number FROM supplier_payment WHERE tenant_id = :tenant AND bank_account_id = :bank AND reference_key = :key " +
                    "AND method = 'CHEQUE' AND status <> 'RECHAZADO'",
            ).param("tenant", TenantContext.require())
            .param("bank", bankAccountId)
            .param("key", key)
            .query(String::class.java)
            .optional()
            .orElse(null)

    /** The status change of [row], which was locked; the version one higher. */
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

    /** The invoices among [ids], locked `FOR NO KEY UPDATE` in id order; an id that is not the tenant's is missing. */
    private fun lockInvoices(ids: Collection<UUID>): Map<UUID, InvoiceRow> = invoiceRows(ids, lock = true)

    private fun invoiceRows(
        ids: Collection<UUID>,
        lock: Boolean,
    ): Map<UUID, InvoiceRow> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, number, supplier_id, status, dte_series, dte_number, invoice_date, due_date, total, entry_id, " +
                    "isr_mode, isr_base, advance_applied, credit_applied " +
                    "FROM supplier_invoice WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id" +
                    if (lock) " FOR NO KEY UPDATE" else "",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ ->
                InvoiceRow(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    supplierId = rs.getObject("supplier_id", UUID::class.java),
                    status = InvoiceStatus.valueOf(rs.getString("status")),
                    dteSeries = rs.getString("dte_series"),
                    dteNumber = rs.getString("dte_number"),
                    invoiceDate = rs.getObject("invoice_date", LocalDate::class.java),
                    dueDate = rs.getObject("due_date", LocalDate::class.java),
                    total = rs.getLong("total"),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    isrMode = rs.getString("isr_mode"),
                    isrBase = rs.getObject("isr_base", java.lang.Long::class.java)?.toLong(),
                    advanceApplied = rs.getLong("advance_applied"),
                    creditApplied = rs.getLong("credit_applied"),
                )
            }.list()
            .associateBy { it.id }
    }

    private fun lines(paymentId: UUID): List<StoredLine> =
        jdbc
            .sql(
                "SELECT line_no, invoice_id, amount, isr_suggested, isr_amount, isr_reason, kind, advance_id, regularisation_id, " +
                    "credit_note_id, account_id, side, description, branch_id, cost_center_id, business_line_id, project_id " +
                    "FROM supplier_payment_line " +
                    "WHERE tenant_id = :tenant AND payment_id = :payment ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("payment", paymentId)
            .query { rs, _ ->
                StoredLine(
                    rs.getInt("line_no"),
                    rs.getObject("invoice_id", UUID::class.java),
                    rs.getLong("amount"),
                    rs.getLong("isr_suggested"),
                    rs.getLong("isr_amount"),
                    rs.getString("isr_reason"),
                    PaymentLineKind.valueOf(rs.getString("kind")),
                    rs.getObject("advance_id", UUID::class.java),
                    rs.getObject("account_id", UUID::class.java)?.let {
                        StoredAdjustment(
                            it,
                            AdjustmentSide.valueOf(rs.getString("side")),
                            rs.getString("description"),
                            rs.getObject("branch_id", UUID::class.java),
                            rs.getObject("cost_center_id", UUID::class.java),
                            rs.getObject("business_line_id", UUID::class.java),
                            rs.getObject("project_id", UUID::class.java),
                        )
                    },
                    regularisationId = rs.getObject("regularisation_id", UUID::class.java),
                    creditNoteId = rs.getObject("credit_note_id", UUID::class.java),
                )
            }.list()

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM supplier_payment WHERE tenant_id = :tenant AND id = :id AND payee_kind = 'SUPPLIER'" +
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
            status = PaymentStatus.valueOf(rs.getString("status")),
            supplierId = rs.getObject("supplier_id", UUID::class.java),
            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
            bankLedgerAccountId = rs.getObject("bank_ledger_account_id", UUID::class.java),
            method = PaymentMethod.valueOf(rs.getString("method")),
            reference = rs.getString("reference"),
            bankLot = rs.getString("bank_lot"),
            referenceSetAt = rs.instantOrNull("reference_set_at"),
            referenceSetBy = rs.getObject("reference_set_by", UUID::class.java),
            paymentDate = rs.getObject("payment_date", LocalDate::class.java),
            currency = rs.getString("currency"),
            total = rs.getLong("total"),
            isrTotal = rs.getLong("isr_total"),
            bankAmount = rs.getLong("bank_amount"),
            lineCount = rs.getInt("line_count"),
            notes = rs.getString("notes"),
            roundId = rs.getObject("current_round_id", UUID::class.java),
            entryId = rs.getObject("entry_id", UUID::class.java),
            voidReason = rs.getString("void_reason"),
            voidedAt = rs.instantOrNull("voided_at"),
            voidedBy = rs.getObject("voided_by", UUID::class.java),
            payeeFingerprint = rs.getString("payee_fingerprint"),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    /** One payment with its lines and, while pending and for who prepares or approves payments, its payee (UC-PAY-007). */
    private fun detail(
        row: Row,
        session: CurrentSession,
    ): SupplierPaymentResponse {
        val permissions = session.permissions
        val stored = lines(row.id)
        val invoices = invoiceRows(stored.mapNotNull { it.invoiceId }, lock = false)
        val advanceRefs = advanceRefs(stored.mapNotNull { it.advanceId })
        val adjustmentAccounts = accounts.find(stored.mapNotNull { it.adjustment?.accountId }.distinct())
        val noteRefs = noteRefs(stored)
        val paid = invoicePaid(jdbc, invoices.keys)
        val withheld = withholdingsOf(row.id)
        val payee =
            if (row.status == PaymentStatus.PENDIENTE_APROBACION && PAYEE_READERS.any { it in permissions }) {
                payeeOf(checkNotNull(suppliers.terms(row.supplierId)) { "a foreign key" })
            } else {
                null
            }
        return responses(listOf(row), session).single().copy(
            lines =
                stored.map { line ->
                    val invoice = line.invoiceId?.let { invoices.getValue(it) }
                    PaymentLineView(
                        lineNo = line.lineNo,
                        kind = line.kind,
                        advance = line.advanceId?.let { advanceRefs.getValue(it) },
                        note = line.noteId?.let { noteRefs.getValue(it) },
                        adjustment =
                            line.adjustment?.let { adjustment ->
                                val account = adjustmentAccounts.getValue(adjustment.accountId)
                                PaymentAdjustmentView(
                                    account = InvoiceAccountRef(account.id, account.code, account.name),
                                    side = adjustment.side,
                                    description = adjustment.description,
                                    branchId = adjustment.branchId,
                                    costCenterId = adjustment.costCenterId,
                                    businessLineId = adjustment.businessLineId,
                                    projectId = adjustment.projectId,
                                )
                            },
                        invoice =
                            invoice?.let {
                                PaymentInvoiceRef(
                                    id = invoice.id,
                                    number = invoice.number,
                                    dteSeries = invoice.dteSeries,
                                    dteNumber = invoice.dteNumber,
                                    invoiceDate = invoice.invoiceDate,
                                    dueDate = invoice.dueDate,
                                    total = invoice.total,
                                    balance = invoiceBalance(invoice.status, invoice.payable, paid[invoice.id]),
                                    status = invoice.status,
                                )
                            },
                        amount = line.amount,
                        isrSuggested = line.isrSuggested,
                        isrAmount = line.isrAmount,
                        isrReason = line.isrReason,
                        isrAdjusted = line.isrAmount != line.isrSuggested,
                        withholding = withheld[line.lineNo],
                    )
                },
            payee = payee,
        )
    }

    /** The answers of [rows], with what they name read in one call per kind of reference. */
    private fun responses(
        rows: List<Row>,
        session: CurrentSession,
    ): List<SupplierPaymentResponse> {
        if (rows.isEmpty()) return emptyList()
        val supplierMap = suppliers.find(rows.map { it.supplierId }.distinct())
        val banks = bankAccounts.find(rows.map { it.bankAccountId }.distinct())
        val ledger = accounts.find(rows.map { it.bankLedgerAccountId }.distinct())
        val rounds: Map<UUID, RoundSummary> = approvals.summaries(rows.map { it.roundId })

        // BR-APR-008 (UX-19): a payment waiting for an approval the session may give, from which segregation bars it (BR-APR-002).
        val open = approvals.openAmong(rounds.values.filter { it.status == RoundStatus.OPEN }.map { it.id }, session.userId)
        val mayApprove = PayPermissions.PAYMENT_APPROVE in session.permissions
        val entries = postings.states(rows.mapNotNull { it.entryId })
        val people =
            actors.namesOf(
                (
                    rows.map { it.createdBy } + rows.mapNotNull { it.voidedBy } + rows.mapNotNull { it.referenceSetBy } +
                        rounds.values.mapNotNull { it.closedBy }
                ).toSet(),
            )
        return rows.map { row ->
            val supplier = supplierMap.getValue(row.supplierId)
            val bank = banks.getValue(row.bankAccountId)
            val account = ledger.getValue(row.bankLedgerAccountId)
            val round = checkNotNull(rounds[row.roundId]) { "a payment's round exists (a foreign key)" }
            val decided = round.status == RoundStatus.APPROVED || round.status == RoundStatus.REJECTED
            val entry = row.entryId?.let { checkNotNull(entries[it]) { "a payment's entry exists (a foreign key)" } }
            SupplierPaymentResponse(
                id = row.id,
                number = row.number,
                status = row.status,
                supplier = InvoiceSupplierRef(supplier.id, supplier.code, supplier.legalName, supplier.nit, supplier.status),
                bankAccount = PaymentBankAccountRef(bank.id, bank.name, bank.bankName, bank.accountNumber, bank.active, bank.bankCode),
                bankLedgerAccount = InvoiceAccountRef(account.id, account.code, account.name),
                method = row.method,
                reference = row.reference,
                bankLot = row.bankLot,
                referenceSetAt = row.referenceSetAt,
                referenceSetBy = row.referenceSetBy?.let { InvoicePerson(it, people[it]) },
                paymentDate = row.paymentDate,
                currency = row.currency,
                total = row.total,
                isrTotal = row.isrTotal,
                bankAmount = row.bankAmount,
                lineCount = row.lineCount,
                notes = row.notes,
                round =
                    PaymentRoundRef(
                        number = round.number,
                        status = round.status.name,
                        stepCount = round.stepCount,
                        submittedBy = round.submittedBy,
                        closedBy = round.closedBy,
                        rejectionReason = round.reason,
                    ),
                preparedBy = InvoicePerson(row.createdBy, people[row.createdBy]),
                decidedBy = if (decided) round.closedBy?.let { InvoicePerson(it, people[it]) } else null,
                decidedAt = if (decided) round.closedAt else null,
                barred = open.barredFor(row.roundId) { mayApprove },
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
        const val ENTITY = "supplier_payment"
        const val SERIES = "PAG"
        const val ENTRY_TYPE = "EG"
        const val SUPPLIER_ID = "supplierId"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val PAYMENT_DATE = "paymentDate"
        const val CURRENCY_GTQ = "GTQ"
        private const val SUPPLIER_ACTIVE = "ACTIVO"
        private const val ISR_MANUAL = "MANUAL"
        private const val WITHHOLDING_IN_SAT = "EN_PAGO_SAT"
        private const val WITHHOLDING_PAID_SAT = "PAGADA_SAT"
        private const val ROLE_ISR_WITHHELD = "ISR_WITHHELD"
        private const val ROLE_ADVANCES = "ADVANCES"
        private const val ABONO = "ABONO"
        private const val CARGO = "CARGO"
        private const val NOTE_POSTED = "CONTABILIZADA"
        private val NO_PAYMENT = UUID(0, 0)
        private const val ADJUSTMENTS = "adjustments"
        private const val MAX_CONCEPT = 200
        private const val CHEQUE_INDEX = "supplier_payment_cheque_uq"

        /** Who may see where the money goes (UC-PAY-007, user decision 2026-11-23). */
        private val PAYEE_READERS = setOf(PayPermissions.PAYMENT_PREPARE, PayPermissions.PAYMENT_APPROVE)

        /**
         * BR-PAY-016: the reference as the cheque index compares it (`reference_key`, migration `pay_cheque_number_payee`): a cheque
         * number of digits without its leading zeros ("0" when all are zeros); any other reference upper-cased without spaces.
         */
        fun keyOf(
            method: PaymentMethod,
            reference: String,
        ): String =
            if (method == PaymentMethod.CHEQUE && CHEQUE_NUMBER.matches(reference)) {
                reference.trimStart('0').ifEmpty { "0" }
            } else {
                reference.replace(" ", "").uppercase(Locale.ROOT)
            }

        /**
         * BR-TRE-018: the kind of voucher a payment's reference is unique within on its bank account; null for the legacy
         * TRANSFERENCIA, which claims nothing.
         */
        fun voucherKindOf(method: PaymentMethod): VoucherKind? =
            when (method) {
                PaymentMethod.CHEQUE -> VoucherKind.CHEQUE
                PaymentMethod.ACH -> VoucherKind.ACH
                PaymentMethod.ELECTRONICO -> VoucherKind.ELECTRONICO
                PaymentMethod.TRANSFERENCIA -> null
            }

        /** BR-PAY-016: a cheque number is 1 to 20 digits. */
        val CHEQUE_NUMBER = Regex("^[0-9]{1,20}$")

        /** UC-PAY-007: where the money goes, as the supplier's bank details stand in [terms]. */
        fun payeeOf(terms: SupplierTerms): PaymentPayee =
            PaymentPayee(
                beneficiary = terms.beneficiary?.takeIf { it.isNotBlank() } ?: terms.legalName,
                bankName = terms.bankName,
                bankCode = terms.bankCode,
                bankAccountType = terms.bankAccountType,
                bankAccountNumber = terms.bankAccountNumber,
                bankVerified = terms.bankVerified,
                paymentMethod = PaymentMethod.valueOf(terms.paymentMethod),
            )

        /**
         * BR-PAY-020: the SHA-256, lower-case hex, of the payee as UC-PAY-007 shows it (beneficiary or legal name, bank, bank code,
         * account type, account number), each field length-prefixed so no two payees encode alike. The bank code joined the hash on
         * 2026-12-11 (security review of 14b-5): a payment prepared under the earlier four-field hash no longer matches, so it is
         * refused at its approval (`PAY_PAYEE_CHANGED`) and prepared again. The verification mark and the method are not part of it:
         * the method is the payment's own, and the mark is checked on its own (BR-PAY-015).
         */
        fun fingerprintOf(payee: PaymentPayee): String {
            val text =
                listOf(payee.beneficiary, payee.bankName, payee.bankCode, payee.bankAccountType, payee.bankAccountNumber)
                    .joinToString("") { field -> field?.let { "${it.length}:$it;" } ?: "-;" }
            return MessageDigest
                .getInstance("SHA-256")
                .digest(text.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }

        /** An account number for the audit log: its last four characters only. */
        fun masked(number: String?): String? = number?.let { "****" + it.takeLast(MASK_VISIBLE) }

        private const val MASK_VISIBLE = 4

        private const val COLUMNS =
            "id, number, status, supplier_id, bank_account_id, bank_ledger_account_id, method, reference, bank_lot, reference_set_at, " +
                "reference_set_by, payment_date, currency, " +
                "total, isr_total, bank_amount, line_count, notes, current_round_id, entry_id, void_reason, voided_at, voided_by, " +
                "payee_fingerprint, version, " +
                "created_at, created_by, updated_at, updated_by"
    }
}
