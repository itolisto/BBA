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
import com.bbacore.treasury.api.BankAccounts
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
 * first too, so it and every payment writer of the invoice serialise.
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
        val reference: String,
        val paymentDate: LocalDate,
        val currency: String,
        val total: Long,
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
        val invoiceId: UUID,
        val amount: Long,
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
    )

    // ---- UC-PAY-006, UC-PAY-007 ---------------------------------------------------------------------------------------------------

    /** UC-PAY-006. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: PaymentFilter,
    ): ListResponse<SupplierPaymentResponse> {
        val conditions = mutableListOf("tenant_id = :tenant")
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
        return ListResponse(responses(rows.take(request.size)), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-PAY-007. The payee only for [permissions] holding `payment.prepare` or `payment.approve`, and only while pending. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        permissions: Set<String>,
    ): SupplierPaymentResponse = detail(find(id, lock = false) ?: throw notFound(), permissions)

    // ---- UC-PAY-008 ---------------------------------------------------------------------------------------------------------------

    /** UC-PAY-008. Runs in the transaction of the idempotent request. The step and flow numbers are the use case's. */
    @Transactional
    fun prepare(
        command: PaymentCommand,
        session: CurrentSession,
    ): SupplierPaymentResponse {
        // Step 4: the invoices, locked in id order; each the company's and of the supplier.
        val invoices = lockInvoices(command.lines.map { it.invoiceId })
        val errors = mutableListOf<FieldError>()
        command.lines.forEachIndexed { index, line ->
            val invoice = invoices[line.invoiceId]
            when {
                invoice == null -> errors += FieldError("lines[$index].invoiceId", FieldErrorCode.REFERENCE_NOT_FOUND)
                invoice.supplierId != command.supplierId ->
                    errors += FieldError("lines[$index].invoiceId", FieldErrorCode.REFERENCE_NOT_ALLOWED)
            }
        }
        // Step 5: the supplier, locked.
        val supplier = suppliers.lock(command.supplierId)
        if (supplier == null) errors.add(0, FieldError(SUPPLIER_ID, FieldErrorCode.REFERENCE_NOT_FOUND))
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E3
        checkNotNull(supplier)
        command.lines
            .map { invoices.getValue(it.invoiceId) }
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
        val latest = command.lines.maxOf { invoices.getValue(it.invoiceId).invoiceDate }
        if (command.paymentDate.isBefore(latest)) {
            errors += FieldError(PAYMENT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to latest.toString()))
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors) // E3
        checkNotNull(bank)

        // Step 7: what each invoice still has available, under its lock (E5).
        checkAvailable(command.lines.map { StoredLine(0, it.invoiceId, it.amount) }, invoices, own = null)

        // Step 8: the cheque number, compared without leading zeros (E8).
        if (command.method == PaymentMethod.CHEQUE) {
            chequeHolder(command.bankAccountId, keyOf(command.method, command.reference))?.let {
                throw ApiException(PayErrorCode.PAY_CHEQUE_DUPLICATE, mapOf("payment" to it))
            }
        }

        // Step 9: the number, the round, the payment and its lines, the audit event.
        val number = numbers.next(SERIES, command.paymentDate.year)
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val round = approvals.submit(Subject(SubjectType.PAYMENT, id), session.userId)
        val tenant = TenantContext.require()
        try {
            jdbc
                .sql(
                    "INSERT INTO supplier_payment (id, tenant_id, number, supplier_id, bank_account_id, bank_ledger_account_id, method, " +
                        "reference, payment_date, total, line_count, notes, current_round_id, payee_fingerprint, created_at, " +
                        "created_by, updated_at, updated_by) VALUES (:id, :tenant, :number, :supplier, :bank, :ledger, :method, " +
                        ":reference, :date, :total, :lineCount, :notes, :round, :payee, :now, :user, :now, :user)",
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
                        "total" to command.lines.sumOf { it.amount },
                        "lineCount" to command.lines.size,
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
        command.lines.forEachIndexed { index, line ->
            jdbc
                .sql(
                    "INSERT INTO supplier_payment_line (tenant_id, payment_id, line_no, invoice_id, amount) " +
                        "VALUES (:tenant, :payment, :lineNo, :invoice, :amount)",
                ).param("tenant", tenant)
                .param("payment", id)
                .param("lineNo", index + 1)
                .param("invoice", line.invoiceId)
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
                        "supplier" to supplier.code,
                        "bankAccount" to bank.name,
                        "method" to command.method.name,
                        "reference" to command.reference,
                        "paymentDate" to command.paymentDate.toString(),
                        "total" to command.lines.sumOf { it.amount },
                        "invoices" to
                            command.lines.map { mapOf("invoice" to invoices.getValue(it.invoiceId).number, "amount" to it.amount) },
                    ),
            ),
        )
        return get(id, session.permissions)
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
        // Step 5: the invoices in id order, then the supplier (E4, E5).
        val lines = lines(id)
        val invoices = lockInvoices(lines.map { it.invoiceId })
        val supplier = checkNotNull(suppliers.lock(row.supplierId)) { "a foreign key" }
        checkSupplier(supplier, row.method)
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
        checkAvailable(lines, invoices, own = id)
        // Step 7: the entry. Each debit copies the credit line of its invoice's entry: its payables account and its dimensions
        // (BR-PAY-018, BR-JRN-015).
        val postingLines =
            lines.map { line ->
                val invoice = invoices.getValue(line.invoiceId)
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
                PostingLine(
                    accountId = row.bankLedgerAccountId,
                    debit = 0,
                    credit = row.total,
                    description = "${row.method.name} · ${row.reference}",
                )
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.SUPPLIER_PAYMENT, id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = row.paymentDate,
                    concept = "Pago ${row.number} · ${supplier.legalName} · ${row.method.name} ${row.reference}".take(MAX_CONCEPT),
                    reference = row.number,
                    lines = postingLines,
                    actor = session.userId,
                ),
            )
        // Step 8: the status (the balance trigger lowers supplier_balance), the audit event.
        setStatus(
            row,
            "status = 'CONTABILIZADO', entry_id = :entry",
            mapOf("entry" to entry.id),
            session,
        )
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
        return get(id, session.permissions)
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
        setStatus(row, "status = 'RECHAZADO'", emptyMap(), session)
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
        return get(id, session.permissions)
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
        lockInvoices(lines(id).map { it.invoiceId })
        checkNotNull(suppliers.lock(row.supplierId)) { "a foreign key" }
        val voided = postings.voidFor(DocumentRef(DocumentType.SUPPLIER_PAYMENT, id), reason, session.userId) // E4
        check(voided.size == 1) { "a posted payment has exactly one live entry (the database checks it at commit)" }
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
        return get(id, session.permissions)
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
        val mine = own?.let { lines.associate { it.invoiceId to it.amount } } ?: emptyMap()
        lines.forEachIndexed { index, line ->
            val invoice = invoices.getValue(line.invoiceId)
            val balance = invoiceBalance(invoice.status, invoice.total, paid[invoice.id])
            val pending = (paid[invoice.id]?.pending ?: 0) - (mine[invoice.id] ?: 0)
            if (line.amount > balance - pending) {
                throw ApiException(
                    PayErrorCode.PAY_AMOUNT_ABOVE_BALANCE,
                    mapOf(
                        "line" to index + 1,
                        "invoice" to invoice.number,
                        "balance" to balance,
                        "pending" to pending,
                        "amount" to line.amount,
                    ),
                )
            }
        }
    }

    /** BR-PAY-016: the number of a payment of [bankAccountId] that is not rejected with the cheque [key]. */
    private fun chequeHolder(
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
                "SELECT id, number, supplier_id, status, dte_series, dte_number, invoice_date, due_date, total, entry_id " +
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
                )
            }.list()
            .associateBy { it.id }
    }

    private fun lines(paymentId: UUID): List<StoredLine> =
        jdbc
            .sql(
                "SELECT line_no, invoice_id, amount FROM supplier_payment_line WHERE tenant_id = :tenant AND payment_id = :payment " +
                    "ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("payment", paymentId)
            .query { rs, _ -> StoredLine(rs.getInt("line_no"), rs.getObject("invoice_id", UUID::class.java), rs.getLong("amount")) }
            .list()

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM supplier_payment WHERE tenant_id = :tenant AND id = :id" + if (lock) " FOR NO KEY UPDATE" else "")
            .param("tenant", TenantContext.require())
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
            paymentDate = rs.getObject("payment_date", LocalDate::class.java),
            currency = rs.getString("currency"),
            total = rs.getLong("total"),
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
        permissions: Set<String>,
    ): SupplierPaymentResponse {
        val stored = lines(row.id)
        val invoices = invoiceRows(stored.map { it.invoiceId }, lock = false)
        val paid = invoicePaid(jdbc, invoices.keys)
        val payee =
            if (row.status == PaymentStatus.PENDIENTE_APROBACION && PAYEE_READERS.any { it in permissions }) {
                payeeOf(checkNotNull(suppliers.terms(row.supplierId)) { "a foreign key" })
            } else {
                null
            }
        return responses(listOf(row)).single().copy(
            lines =
                stored.map { line ->
                    val invoice = invoices.getValue(line.invoiceId)
                    PaymentLineView(
                        lineNo = line.lineNo,
                        invoice =
                            PaymentInvoiceRef(
                                id = invoice.id,
                                number = invoice.number,
                                dteSeries = invoice.dteSeries,
                                dteNumber = invoice.dteNumber,
                                invoiceDate = invoice.invoiceDate,
                                dueDate = invoice.dueDate,
                                total = invoice.total,
                                balance = invoiceBalance(invoice.status, invoice.total, paid[invoice.id]),
                                status = invoice.status,
                            ),
                        amount = line.amount,
                    )
                },
            payee = payee,
        )
    }

    /** The answers of [rows], with what they name read in one call per kind of reference. */
    private fun responses(rows: List<Row>): List<SupplierPaymentResponse> {
        if (rows.isEmpty()) return emptyList()
        val supplierMap = suppliers.find(rows.map { it.supplierId }.distinct())
        val banks = bankAccounts.find(rows.map { it.bankAccountId }.distinct())
        val ledger = accounts.find(rows.map { it.bankLedgerAccountId }.distinct())
        val rounds: Map<UUID, RoundSummary> = approvals.summaries(rows.map { it.roundId })
        val entries = postings.states(rows.mapNotNull { it.entryId })
        val people =
            actors.namesOf(
                (rows.map { it.createdBy } + rows.mapNotNull { it.voidedBy } + rounds.values.mapNotNull { it.closedBy }).toSet(),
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
                bankAccount = PaymentBankAccountRef(bank.id, bank.name, bank.bankName, bank.accountNumber, bank.active),
                bankLedgerAccount = InvoiceAccountRef(account.id, account.code, account.name),
                method = row.method,
                reference = row.reference,
                paymentDate = row.paymentDate,
                currency = row.currency,
                total = row.total,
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

        /** BR-PAY-016: a cheque number is 1 to 20 digits. */
        val CHEQUE_NUMBER = Regex("^[0-9]{1,20}$")

        /** UC-PAY-007: where the money goes, as the supplier's bank details stand in [terms]. */
        fun payeeOf(terms: SupplierTerms): PaymentPayee =
            PaymentPayee(
                beneficiary = terms.beneficiary?.takeIf { it.isNotBlank() } ?: terms.legalName,
                bankName = terms.bankName,
                bankAccountType = terms.bankAccountType,
                bankAccountNumber = terms.bankAccountNumber,
                bankVerified = terms.bankVerified,
                paymentMethod = PaymentMethod.valueOf(terms.paymentMethod),
            )

        /**
         * BR-PAY-020: the SHA-256, lower-case hex, of the payee as UC-PAY-007 shows it (beneficiary or legal name, bank, account
         * type, account number), each field length-prefixed so no two payees encode alike. The verification mark and the method are
         * not part of it: the method is the payment's own, and the mark is checked on its own (BR-PAY-015).
         */
        fun fingerprintOf(payee: PaymentPayee): String {
            val text =
                listOf(payee.beneficiary, payee.bankName, payee.bankAccountType, payee.bankAccountNumber)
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
            "id, number, status, supplier_id, bank_account_id, bank_ledger_account_id, method, reference, payment_date, currency, " +
                "total, line_count, notes, current_round_id, entry_id, void_reason, voided_at, voided_by, payee_fingerprint, version, " +
                "created_at, created_by, updated_at, updated_by"
    }
}
