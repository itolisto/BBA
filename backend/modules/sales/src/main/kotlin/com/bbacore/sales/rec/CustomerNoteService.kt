package com.bbacore.sales.rec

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
import com.bbacore.ledger.api.AccountRef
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
import com.bbacore.ledger.api.voidByAuthor
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.Customers
import com.bbacore.platform.api.error.AccessErrorCode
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
import com.bbacore.sales.sal.CustomerRefundHolds
import com.bbacore.sales.sal.FelStatus
import com.bbacore.sales.sal.SalErrorCode
import com.bbacore.sales.sal.SalPermissions
import com.bbacore.sales.sal.SaleCollections
import com.bbacore.sales.sal.SaleCondition
import com.bbacore.sales.sal.SaleRefundPayables
import com.bbacore.sales.sal.SaleStatus
import com.bbacore.treasury.api.BankMovements
import org.springframework.dao.DuplicateKeyException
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
 * UC-SAL-027..033 (slice 15c, BR-SAL-036, BR-SAL-037): the customer regularisation note, a non-fiscal cargo or abono that moves a
 * customer's balance. Requested by one person (`customer_note.create`), approved by another (`customer_note.approve`) who posts it
 * through `ledger.api.Postings` (type `AJ`, origin `SALES`, document `CUSTOMER_NOTE`, ADR-0016), rejected, withdrawn by its requester,
 * or voided by a third person (BR-APR-007). Plain SQL with a lock and a conditional update, as the receipts; the database keeps the same
 * rules (migrations `sal_customer_note`, `sal_receivable_documents`).
 *
 * Lock order (UseCase-SAL.md, "The customer notes"). Request: the sales an abono applies to in id order, then the cargos in id order
 * (the receipts' order: sales before notes), the customer `FOR SHARE`, the dimensions and the counter account shared, from a fee the
 * returned cheque's return `FOR SHARE` then the movement `FOR SHARE`, the `NRC` counter, the round, the insert. Approve: the note, its
 * sales, its cargos, the customer `FOR NO KEY UPDATE`, the round's decision, the accounts, `Postings.post`. The customer comes after
 * the targets because a receipt (and a sale's void) locks the sales before the customer: this deviates from the list's order (note,
 * customer, targets), which would cross a receipt's. Void: the note, its sales, its cargos, the customer, `Postings.voidFor`.
 */
@Service
internal class CustomerNoteService(
    private val jdbc: JdbcClient,
    private val customers: Customers,
    private val accounts: Accounts,
    private val accountHolds: List<AccountHolds>,
    private val controlled: List<ControlledAccounts>,
    private val systemAccounts: SystemAccounts,
    private val dimensions: Dimensions,
    private val approvals: Approvals,
    private val numbers: NumberSequences,
    private val postings: Postings,
    private val collections: SaleCollections,
    private val noteRows: CustomerNoteRows,
    private val bankMovements: BankMovements,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val refunds: SaleRefundPayables,
    private val refundHolds: CustomerRefundHolds,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val kind: CustomerNoteKind,
        val status: CustomerNoteStatus,
        val customerId: UUID,
        val noteDate: LocalDate,
        val dueDate: LocalDate?,
        val amount: Long,
        val branchId: UUID,
        val counterAccountId: UUID,
        val costCenterId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
        val reason: String,
        val receiptReturnId: UUID?,
        val bankMovementId: UUID?,
        val applicationCount: Int,
        val roundId: UUID,
        val receivableAccountId: UUID?,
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

    private class StoredApplication(
        val lineNo: Int,
        val saleId: UUID?,
        val noteId: UUID?,
        val amount: Long,
    )

    /** A credit sale an abono applies to. */
    private class SaleRow(
        val id: UUID,
        val number: String,
        val customerId: UUID,
        val condition: SaleCondition,
        val status: SaleStatus,
        val felStatus: FelStatus,
        val saleDate: LocalDate,
        val dueDate: LocalDate,
        val total: Long,
        val entryId: UUID,
        val debitAccountId: UUID,
    ) {
        val collectable: Boolean get() =
            status == SaleStatus.EMITIDA &&
                felStatus == FelStatus.CERTIFICADO &&
                condition == SaleCondition.CREDITO
    }

    private class Fee(
        val customerId: UUID,
        val amount: Long,
        val counterAccountId: UUID,
    )

    // ---- UC-SAL-027, UC-SAL-028 ---------------------------------------------------------------------------------------------------

    /** UC-SAL-027. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: CustomerNoteFilter,
        session: CurrentSession,
    ): ListResponse<CustomerNoteResponse> {
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        val statuses = filter.statuses.distinct()
        when (statuses.size) {
            0 -> Unit
            // A literal, so the pending tray reads customer_note_status_idx (a partial index needs its condition in the text).
            1 ->
                conditions +=
                    if (statuses.single() == CustomerNoteStatus.PENDIENTE) {
                        "status = 'PENDIENTE'"
                    } else {
                        params["status"] = statuses.single().name
                        "status = :status"
                    }
            else -> {
                conditions += "status = ANY(:statuses)"
                params["statuses"] = SqlArrayValue("text", *statuses.map { it.name }.toTypedArray())
            }
        }
        filter.kind?.let {
            conditions += "kind = :kind"
            params["kind"] = it.name
        }
        filter.customerId?.let {
            conditions += "customer_id = :customer"
            params["customer"] = it
        }
        filter.from?.let {
            conditions += "note_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "note_date <= :to"
            params["to"] = it
        }
        filter.q?.let {
            conditions += "number ILIKE :q ESCAPE '\\'"
            params["q"] = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        val descending = request.sort.first().descending
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "noteDate" -> "note_date$direction, number$direction"
                    "number" -> "number$direction"
                    "amount" -> "amount$direction"
                    else -> error("not a sortable field: ${key.field}")
                }
            } + ", id" + if (descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM customer_note WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size), session), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-SAL-028. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): CustomerNoteResponse = detail(find(id, lock = false) ?: throw notFound(), session)

    // ---- UC-SAL-029 ---------------------------------------------------------------------------------------------------------------

    /** UC-SAL-029. Runs in the transaction of the idempotent request. The step and flow numbers are the use case's. */
    @Transactional
    fun request(
        command: CustomerNoteCommand,
        session: CurrentSession,
    ): CustomerNoteResponse {
        val errors = mutableListOf<FieldError>()
        // A1 (BR-SAL-037): the returned cheque, then the movement, shared in that order; the note takes their figures.
        val fee = if (command.bankMovementId != null) lockFee(command, errors) else null
        val customerId = fee?.customerId ?: checkNotNull(command.customerId)
        val amount = fee?.amount ?: checkNotNull(command.amount)
        val counterId = fee?.counterAccountId ?: checkNotNull(command.counterAccountId)
        // Step 4: an abono's targets in the receipts' order, sales then cargos, each in id order (E6).
        val sales = lockSales(command.applications.mapNotNull { it.saleId })
        val notes = noteRows.lock(command.applications.mapNotNull { it.customerNoteId })
        // Step 5: the customer, shared (E3); never the consumer final (BR-CLI-007).
        val customer = customers.share(customerId)
        when {
            customer == null -> errors += FieldError(CUSTOMER_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            customer.finalConsumer -> throw ApiException(SalErrorCode.SAL_CUSTOMER_NOTE_FINAL_CONSUMER)
        }
        val dimensionRefs = lockDimensions(command, errors)
        // Step 6 (E4): the counter account, shared, with the dimensions it requires.
        counterAccountError(counterId, command.costCenterId, command.businessLineId, command.projectId)?.let { error ->
            when (error) {
                is CounterError.Missing -> errors += FieldError(COUNTER_ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
                is CounterError.Refused -> throw error.exception()
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        checkNotNull(customer)
        if (command.kind == CustomerNoteKind.ABONO) {
            checkTargets(
                customerId,
                command.noteDate,
                command.applications.map { Target(it.saleId, it.customerNoteId, it.amount) },
                sales,
                notes,
            )
        }
        val now = clock.instant()
        val id = UuidV7.generate(now)
        // Step 7: the number, the round, the note, its lines, the audit event.
        val number = numbers.next(SERIES, command.noteDate.year)
        val round = approvals.submit(Subject(SubjectType.CUSTOMER_NOTE, id), session.userId)
        val cargo = command.kind == CustomerNoteKind.CARGO
        try {
            jdbc
                .sql(
                    "INSERT INTO customer_note (id, tenant_id, number, customer_id, kind, note_date, branch_id, amount, " +
                        "counter_account_id, cost_center_id, business_line_id, project_id, reason, receipt_return_id, bank_movement_id, " +
                        "due_date, application_count, current_round_id, created_at, created_by, updated_at, updated_by) " +
                        "VALUES (:id, :tenant, :number, :customer, :kind, :date, :branch, :amount, :counter, :costCenter, :businessLine, " +
                        ":project, :reason, :return, :movement, :due, :count, :round, :now, :user, :now, :user)",
                ).params(
                    mapOf(
                        "id" to id,
                        "tenant" to TenantContext.require(),
                        "number" to number,
                        "customer" to customerId,
                        "kind" to command.kind.name,
                        "date" to command.noteDate,
                        "branch" to command.branchId,
                        "amount" to amount,
                        "counter" to counterId,
                        "costCenter" to command.costCenterId,
                        "businessLine" to command.businessLineId,
                        "project" to command.projectId,
                        "reason" to command.reason,
                        "return" to command.receiptReturnId,
                        "movement" to command.bankMovementId,
                        "due" to if (cargo) command.noteDate else null,
                        "count" to command.applications.size,
                        "round" to round.id,
                        "now" to now.toSqlTimestamp(),
                        "user" to session.userId,
                    ),
                ).update()
        } catch (_: DuplicateKeyException) {
            // The partial unique indexes of BR-SAL-037: another note took the return or the movement first.
            throw ApiException(SalErrorCode.SAL_FEE_MOVEMENT_INVALID, mapOf("reason" to "TAKEN"))
        }
        command.applications.forEachIndexed { index, application ->
            jdbc
                .sql(
                    "INSERT INTO customer_note_application (tenant_id, note_id, line_no, document_type, sale_id, " +
                        "customer_note_id, amount) " +
                        "VALUES (:tenant, :note, :lineNo, :type, :sale, :target, :amount)",
                ).param("tenant", TenantContext.require())
                .param("note", id)
                .param("lineNo", index + 1)
                .param("type", if (application.saleId != null) "SALE" else "CUSTOMER_NOTE")
                .param("sale", application.saleId)
                .param("target", application.customerNoteId)
                .param("amount", application.amount)
                .update()
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer_note.request",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "status" to CustomerNoteStatus.PENDIENTE.name,
                        "kind" to command.kind.name,
                        "customer" to customer.code,
                        "noteDate" to command.noteDate.toString(),
                        "amount" to amount,
                        "branch" to dimensionRefs.getValue(DimensionKind.BRANCH).code,
                        "reason" to command.reason,
                        "receiptReturn" to command.receiptReturnId?.toString(),
                        "bankMovement" to command.bankMovementId?.toString(),
                        "applications" to
                            command.applications.map { application ->
                                mapOf(
                                    "document" to
                                        if (application.saleId != null) {
                                            sales.getValue(application.saleId).number
                                        } else {
                                            notes.getValue(checkNotNull(application.customerNoteId)).number
                                        },
                                    "amount" to application.amount,
                                )
                            },
                    ),
            ),
        )
        return get(id, session)
    }

    // ---- UC-SAL-030 ---------------------------------------------------------------------------------------------------------------

    /** UC-SAL-030. The step and flow numbers are the use case's. */
    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): CustomerNoteResponse {
        // Step 3: the note, locked first (E2, E3, E6).
        val row = pending(id, expectedVersion)
        val stored = applicationsOf(id)
        // Step 4: the targets in the receipts' order, then the customer (E5).
        val sales = lockSales(stored.mapNotNull { it.saleId })
        val notes = noteRows.lock(stored.mapNotNull { it.noteId })
        // A fee's return and movement, locked FOR SHARE (before the customer, as the request locks them) and read again (E9, BR-SAL-037).
        if (row.bankMovementId != null) recheckFee(row)
        val customer = checkNotNull(customers.lock(row.customerId)) { "a note's customer exists (a foreign key)" }
        // Step 5: the engine applies BR-APR-002, the requester not approving (E4).
        approvals.approve(row.roundId, session.userId)
        if (row.kind == CustomerNoteKind.ABONO) {
            checkTargets(row.customerId, row.noteDate, stored.map { Target(it.saleId, it.noteId, it.amount) }, sales, notes)
        }
        // Step 6: the accounts, read again (E7): the counter account still usable with its dimensions, the receivables account.
        counterAccountError(row.counterAccountId, row.costCenterId, row.businessLineId, row.projectId)?.let { error ->
            when (error) {
                is CounterError.Missing -> error("a note's counter account exists (a foreign key)")
                is CounterError.Refused -> throw error.exception()
            }
        }
        lockDimensionsOf(row)
        val receivable =
            if (row.kind == CustomerNoteKind.CARGO) {
                customer.receivablesAccountId ?: systemAccounts.accountFor(ROLE_RECEIVABLES)
                    ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_RECEIVABLES))
            } else {
                null
            }
        // Step 7: the entry (BR-SAL-036, BR-JRN-016). A cargo debits the customer's receivables and credits the counter account; an
        // abono debits the counter account and credits each target's receivables account as it was issued (a copied line).
        val lines =
            if (receivable != null) {
                listOf(
                    line(receivable, row.amount, 0, "Nota de cargo ${row.number}", row),
                    line(row.counterAccountId, 0, row.amount, row.reason.take(MAX_LINE_TEXT), row),
                )
            } else {
                listOf(line(row.counterAccountId, row.amount, 0, row.reason.take(MAX_LINE_TEXT), row)) +
                    stored.map { application ->
                        val (label, entryId, accountId) =
                            if (application.saleId != null) {
                                val sale = sales.getValue(application.saleId)
                                Triple("factura ${sale.number}", sale.entryId, sale.debitAccountId)
                            } else {
                                val note = notes.getValue(checkNotNull(application.noteId))
                                Triple(
                                    "nota ${note.number}",
                                    checkNotNull(note.entryId) { "a posted cargo has its entry" },
                                    checkNotNull(note.receivableAccountId) { "a posted cargo names its receivables account" },
                                )
                            }
                        val debit =
                            postings.lines(entryId).firstOrNull { it.lineNo == 1 && it.debit > 0 && it.accountId == accountId }
                                ?: error("a receivable document's entry debits its receivables account on line 1 (BR-SAL-014, BR-SAL-036)")
                        PostingLine(
                            accountId = debit.accountId,
                            debit = 0,
                            credit = application.amount,
                            description = "Abono a $label",
                            branchId = debit.branchId,
                            costCenterId = debit.costCenterId,
                            businessLineId = debit.businessLineId,
                            projectId = debit.projectId,
                        )
                    }
            }
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.CUSTOMER_NOTE, id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = row.noteDate,
                    concept =
                        "${if (row.kind == CustomerNoteKind.CARGO) "Nota de cargo" else "Nota de abono"} ${row.number} · ${customer.legalName}"
                            .take(MAX_CONCEPT),
                    reference = row.number,
                    lines = lines,
                    actor = session.userId,
                ),
            )
        setStatus(
            row,
            "status = 'CONTABILIZADA', entry_id = :entry, receivable_account_id = :receivable",
            mapOf("entry" to entry.id, "receivable" to receivable),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer_note.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to CustomerNoteStatus.CONTABILIZADA.name,
                        "kind" to row.kind.name,
                        "customer" to customer.code,
                        "amount" to row.amount,
                        "entry" to entry.number,
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return get(id, session)
    }

    // ---- UC-SAL-031 ---------------------------------------------------------------------------------------------------------------

    /** UC-SAL-031. */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): CustomerNoteResponse {
        val row = pending(id, expectedVersion)
        approvals.reject(row.roundId, session.userId, reason) // E4: the engine applies BR-APR-002
        setStatus(row, "status = 'RECHAZADA', rejection_reason = :reason", mapOf("reason" to reason), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer_note.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to CustomerNoteStatus.RECHAZADA.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return get(id, session)
    }

    // ---- UC-SAL-032 ---------------------------------------------------------------------------------------------------------------

    /** UC-SAL-032: the requester withdraws a note still pending (ADR-0017, amendment 5 as extended). */
    @Transactional
    fun withdraw(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): CustomerNoteResponse {
        val row = pending(id, expectedVersion)
        if (row.createdBy != session.userId) { // E4: only its requester
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("reason" to "NOT_REQUESTER"))
        }
        approvals.withdraw(row.roundId, session.userId)
        setStatus(row, "status = 'RETIRADA'", emptyMap(), session)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer_note.withdraw",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to CustomerNoteStatus.RETIRADA.name),
            ),
        )
        return get(id, session)
    }

    // ---- UC-SAL-033 ---------------------------------------------------------------------------------------------------------------

    /** UC-SAL-033. The step and flow numbers are the use case's. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): CustomerNoteResponse {
        val row = find(id, lock = true) ?: throw notFound() // E2
        refuseVoidByAuthor(DocumentType.CUSTOMER_NOTE, row.createdBy, session.userId) // E6, BR-APR-007: the requester
        if (row.status != CustomerNoteStatus.CONTABILIZADA) {
            throw ApiException(SalErrorCode.SAL_CUSTOMER_NOTE_STATUS_INVALID, mapOf("status" to row.status.name)) // E3
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        // E6, BR-APR-007: nor its approver.
        val round = checkNotNull(approvals.summaries(listOf(row.roundId))[row.roundId])
        if (round.closedBy == session.userId) throw voidByAuthor(DocumentType.CUSTOMER_NOTE)
        // Step 4: the targets, then the customer; a cargo with a live receipt or abono is not voided (E5).
        val stored = applicationsOf(id)
        lockSales(stored.mapNotNull { it.saleId })
        refundHolds.requireNone(stored.mapNotNull { it.saleId }) // BR-SAL-052, under the sales' locks
        noteRows.lock(stored.mapNotNull { it.noteId })
        checkNotNull(customers.lock(row.customerId)) { "a note's customer exists (a foreign key)" }
        if (row.kind == CustomerNoteKind.CARGO) {
            val collected = noteRows.collected(listOf(id))[id] ?: 0
            if (collected > 0) {
                throw ApiException(SalErrorCode.SAL_CUSTOMER_NOTE_APPLIED, mapOf("collected" to collected, "amount" to row.amount))
            }
        }
        val voided = postings.voidFor(DocumentRef(DocumentType.CUSTOMER_NOTE, id), reason, session.userId) // E4, BR-JRN-019
        check(voided.size == 1) { "a posted note has exactly one live entry (the database checks it at commit)" }
        setStatus(
            row,
            "status = 'ANULADA', void_reason = :reason, voided_at = :now, voided_by = :user",
            mapOf("reason" to reason),
            session,
        )
        // BR-SAL-050, after the update that raises the customer's balance: what an abono's void takes back from what is owed to the
        // customer returns to the sales' balances, dated like the reversal. A cargo applies to no sale.
        refunds.settle(
            stored.mapNotNull { it.saleId },
            DocumentRef(DocumentType.CUSTOMER_NOTE, id),
            clock.instant().atZone(BusinessDate.ZONE).toLocalDate(),
            voided.single().reversalDate,
            session.userId,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "customer_note.void",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name, "entry" to voided.single().number),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to CustomerNoteStatus.ANULADA.name,
                        "reason" to reason,
                        "reversal" to voided.single().reversalNumber,
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return get(id, session)
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    private class Target(
        val saleId: UUID?,
        val noteId: UUID?,
        val amount: Long,
    )

    /**
     * BR-SAL-036, UC-SAL-029 E6 and UC-SAL-030 E5: each target of an abono is its customer's, live and collectable, dated on or before
     * the note, and its open balance, read under the locks, covers its application. One answer per fault, the first by line.
     */
    private fun checkTargets(
        customerId: UUID,
        noteDate: LocalDate,
        targets: List<Target>,
        sales: Map<UUID, SaleRow>,
        notes: Map<UUID, NoteRow>,
    ) {
        val errors = mutableListOf<FieldError>()
        targets.forEachIndexed { index, target ->
            if (target.saleId != null) {
                val sale = sales[target.saleId]
                val at = "$APPLICATIONS[$index].$SALE_ID"
                when {
                    sale == null -> errors += FieldError(at, FieldErrorCode.REFERENCE_NOT_FOUND)
                    sale.customerId != customerId || sale.condition != SaleCondition.CREDITO ->
                        errors += FieldError(at, FieldErrorCode.REFERENCE_NOT_ALLOWED)
                    sale.saleDate.isAfter(noteDate) ->
                        errors += FieldError(at, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to noteDate.toString()))
                }
            } else {
                val note = notes[target.noteId]
                val at = "$APPLICATIONS[$index].$CUSTOMER_NOTE_ID"
                when {
                    note == null -> errors += FieldError(at, FieldErrorCode.REFERENCE_NOT_FOUND)
                    note.customerId != customerId || note.kind != CustomerNoteKind.CARGO ->
                        errors += FieldError(at, FieldErrorCode.REFERENCE_NOT_ALLOWED)
                    note.noteDate.isAfter(noteDate) ->
                        errors += FieldError(at, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to noteDate.toString()))
                }
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        targets.forEachIndexed { index, target ->
            if (target.saleId != null) {
                val sale = sales.getValue(target.saleId)
                if (!sale.collectable) {
                    throw ApiException(
                        SalErrorCode.SAL_SALE_NOT_COLLECTABLE,
                        mapOf("line" to index + 1, "sale" to sale.number, "status" to sale.status.name, "felStatus" to sale.felStatus.name),
                    )
                }
            } else {
                val note = notes.getValue(checkNotNull(target.noteId))
                if (!note.collectable) {
                    throw ApiException(
                        SalErrorCode.SAL_CUSTOMER_NOTE_STATUS_INVALID,
                        mapOf("line" to index + 1, "note" to note.number, "status" to note.status.name),
                    )
                }
            }
        }
        val settled = collections.settled(sales.keys)
        // BR-SAL-050: what an abono applies to a sale, with its credit notes and the IVA withheld, never passes its total. Its balance
        // alone can, once a refund was posted and the cheque it came from returned: that part is paid with money.
        val noteTaken = collections.noteTaken(sales.keys, pending = false)
        val noteCollected = noteRows.collected(notes.keys)
        targets.forEachIndexed { index, target ->
            val (number, balance) =
                if (target.saleId != null) {
                    val sale = sales.getValue(target.saleId)
                    sale.number to minOf(sale.total - (settled[sale.id] ?: 0), sale.total - (noteTaken[sale.id] ?: 0))
                } else {
                    val note = notes.getValue(checkNotNull(target.noteId))
                    note.number to note.amount - (noteCollected[note.id] ?: 0)
                }
            if (target.amount > balance) {
                throw ApiException(
                    SalErrorCode.SAL_CUSTOMER_NOTE_ABOVE_BALANCE,
                    mapOf("line" to index + 1, "document" to number, "balance" to balance, "amount" to target.amount),
                )
            }
        }
    }

    /**
     * UC-SAL-029 A1 (BR-SAL-037): the returned cheque `FOR SHARE`, then the movement `FOR SHARE`; the fee is for exactly that movement's
     * amount and credits its counter account. An unknown reference is a field error; an unusable movement is `SAL_FEE_MOVEMENT_INVALID`.
     */
    private fun lockFee(
        command: CustomerNoteCommand,
        errors: MutableList<FieldError>,
    ): Fee? {
        val returned =
            jdbc
                .sql(
                    "SELECT x.status, r.customer_id, r.bank_account_id FROM receipt_return x " +
                        "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                        "WHERE x.tenant_id = :tenant AND x.id = :id FOR SHARE OF x",
                ).param("tenant", TenantContext.require())
                .param("id", command.receiptReturnId)
                .query { rs, _ ->
                    Triple(
                        rs.getString("status"),
                        rs.getObject("customer_id", UUID::class.java),
                        rs.getObject("bank_account_id", UUID::class.java),
                    )
                }.optional()
                .orElse(null)
        val movement = bankMovements.find(checkNotNull(command.bankMovementId), forShare = true)
        if (returned == null) errors += FieldError(RECEIPT_RETURN_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
        if (movement == null) errors += FieldError(BANK_MOVEMENT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
        if (returned == null || movement == null) return null
        if (returned.first != "REGISTRADA") errors += FieldError(RECEIPT_RETURN_ID, FieldErrorCode.REFERENCE_NOT_ALLOWED)
        val reason =
            when {
                movement.bankAccountId != returned.third -> "OTHER_BANK"
                movement.kind != "NOTA_DEBITO_BANCARIA" -> "NOT_DEBIT"
                movement.status != "REGISTRADO" -> "VOIDED"
                else -> null
            }
        if (reason != null) throw ApiException(SalErrorCode.SAL_FEE_MOVEMENT_INVALID, mapOf("reason" to reason))
        val taken =
            jdbc
                .sql(
                    "SELECT count(*) FROM customer_note WHERE tenant_id = :tenant AND status IN ('PENDIENTE', 'CONTABILIZADA') " +
                        "AND (receipt_return_id = :return OR bank_movement_id = :movement)",
                ).param("tenant", TenantContext.require())
                .param("return", command.receiptReturnId)
                .param("movement", movement.id)
                .query(Long::class.java)
                .single()
        if (taken > 0) throw ApiException(SalErrorCode.SAL_FEE_MOVEMENT_INVALID, mapOf("reason" to "TAKEN"))
        return Fee(returned.second, movement.amount, checkNotNull(movement.counterpartAccountId) { "a debit note has its counter account" })
    }

    /**
     * UC-SAL-030 E9 (BR-SAL-037): a fee note is approved only while the returned cheque is still registered and the movement still
     * registered, with the amount and counter account the note took. Both void paths refuse while the note is live, so this is the second
     * line, for a movement or return changed any other way.
     */
    private fun recheckFee(row: Row) {
        val status =
            jdbc
                .sql("SELECT status FROM receipt_return WHERE tenant_id = :tenant AND id = :id FOR SHARE")
                .param("tenant", TenantContext.require())
                .param("id", checkNotNull(row.receiptReturnId))
                .query(String::class.java)
                .optional()
                .orElse(null)
        val movement = bankMovements.find(checkNotNull(row.bankMovementId), forShare = true)
        val reason =
            when {
                status != "REGISTRADA" -> "RETURN_VOIDED"
                movement == null || movement.status != "REGISTRADO" -> "VOIDED"
                movement.amount != row.amount || movement.counterpartAccountId != row.counterAccountId -> "CHANGED"
                else -> null
            }
        if (reason != null) throw ApiException(SalErrorCode.SAL_FEE_MOVEMENT_INVALID, mapOf("reason" to reason))
    }

    /** The sales [ids] `FOR NO KEY UPDATE` in id order (every receipt writer's order); an id that is not a sale of the tenant is missing. */
    private fun lockSales(ids: Collection<UUID>): Map<UUID, SaleRow> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, number, customer_id, condition, status, fel_status, sale_date, due_date, total, entry_id, debit_account_id " +
                    "FROM sale WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ ->
                SaleRow(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    customerId = rs.getObject("customer_id", UUID::class.java),
                    condition = SaleCondition.valueOf(rs.getString("condition")),
                    status = SaleStatus.valueOf(rs.getString("status")),
                    felStatus = FelStatus.valueOf(rs.getString("fel_status")),
                    saleDate = rs.getObject("sale_date", LocalDate::class.java),
                    dueDate = rs.getObject("due_date", LocalDate::class.java),
                    total = rs.getLong("total"),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    debitAccountId = rs.getObject("debit_account_id", UUID::class.java),
                )
            }.list()
            .associateBy { it.id }
    }

    private sealed interface CounterError {
        data object Missing : CounterError

        class Refused(
            private val reason: String,
            private val dimension: String? = null,
        ) : CounterError {
            fun exception() =
                ApiException(
                    SalErrorCode.SAL_CUSTOMER_NOTE_ACCOUNT_NOT_ALLOWED,
                    mapOf("reason" to reason) + (dimension?.let { mapOf("dimension" to it) } ?: emptyMap()),
                )
        }
    }

    /**
     * BR-SAL-036, UC-SAL-029 E4: the counter account is an active posting account that no system role names, no bank account holds,
     * that sits in no subledger group (the receivables' is 15d's) and that no catalogue node or product names (BR-INV-015), carrying
     * the dimensions it requires. The ledger's copied-credit exemption leaves a cargo's credit to this check (and to the database's
     * `customer_note_agrees`). Read shared.
     */
    private fun counterAccountError(
        id: UUID,
        costCenterId: UUID?,
        businessLineId: UUID?,
        projectId: UUID?,
    ): CounterError? {
        val account: AccountRef = accounts.find(listOf(id), forShare = true)[id] ?: return CounterError.Missing
        val bankLedger = accountHolds.any { id in it.heldAmong("CASH", listOf(id)) }
        val itemAccount = controlled.any { id in it.controlledAmong(listOf(id)) }
        return when {
            account.role != "POSTING" -> CounterError.Refused("NOT_POSTING")
            account.status != "ACTIVE" -> CounterError.Refused("INACTIVE")
            account.systemRoles.isNotEmpty() -> CounterError.Refused("SYSTEM_ROLE")
            bankLedger -> CounterError.Refused("BANK")
            account.subledgerGroup -> CounterError.Refused("SUBLEDGER")
            itemAccount -> CounterError.Refused("ITEM")
            "COST_CENTER" in account.requiredDimensions && costCenterId == null -> CounterError.Refused("REQUIRED_DIMENSION", "COST_CENTER")
            "BUSINESS_LINE" in account.requiredDimensions && businessLineId == null ->
                CounterError.Refused("REQUIRED_DIMENSION", "BUSINESS_LINE")
            "PROJECT" in account.requiredDimensions && projectId == null -> CounterError.Refused("REQUIRED_DIMENSION", "PROJECT")
            else -> null
        }
    }

    /** The dimension values the note names, shared, each of the company and active (E3); the branch's is read for the audit event. */
    private fun lockDimensions(
        command: CustomerNoteCommand,
        errors: MutableList<FieldError>,
    ): Map<DimensionKind, DimensionRef> {
        val named =
            listOfNotNull(
                DimensionKind.BRANCH to (command.branchId to BRANCH_ID),
                command.costCenterId?.let { DimensionKind.COST_CENTER to (it to COST_CENTER_ID) },
                command.businessLineId?.let { DimensionKind.BUSINESS_LINE to (it to BUSINESS_LINE_ID) },
                command.projectId?.let { DimensionKind.PROJECT to (it to PROJECT_ID) },
            )
        val found = mutableMapOf<DimensionKind, DimensionRef>()
        named.forEach { (kind, idAndField) ->
            val (id, field) = idAndField
            val ref = dimensions.find(kind, listOf(id), forShare = true)[id]
            when {
                ref == null -> errors += FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND)
                !ref.active -> errors += FieldError(field, FieldErrorCode.REFERENCE_INACTIVE)
                else -> found[kind] = ref
            }
        }
        return found
    }

    /** At the approval: the note's dimension values, shared, still active (E7). */
    private fun lockDimensionsOf(row: Row) {
        val errors = mutableListOf<FieldError>()
        lockDimensions(
            CustomerNoteCommand(
                customerId = row.customerId,
                kind = row.kind,
                noteDate = row.noteDate,
                branchId = row.branchId,
                amount = row.amount,
                counterAccountId = row.counterAccountId,
                costCenterId = row.costCenterId,
                businessLineId = row.businessLineId,
                projectId = row.projectId,
                reason = row.reason,
                receiptReturnId = null,
                bankMovementId = null,
                applications = emptyList(),
            ),
            errors,
        )
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    private fun line(
        account: UUID,
        debit: Long,
        credit: Long,
        description: String,
        row: Row,
    ) = PostingLine(
        accountId = account,
        debit = debit,
        credit = credit,
        description = description,
        branchId = row.branchId,
        costCenterId = row.costCenterId,
        businessLineId = row.businessLineId,
        projectId = row.projectId,
    )

    /** The note `FOR NO KEY UPDATE`, pending and at the version the client read (E2, E3, E6). */
    private fun pending(
        id: UUID,
        expectedVersion: Long,
    ): Row {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.status != CustomerNoteStatus.PENDIENTE) {
            throw ApiException(SalErrorCode.SAL_CUSTOMER_NOTE_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        return row
    }

    private fun setStatus(
        row: Row,
        assignments: String,
        extra: Map<String, Any?>,
        session: CurrentSession,
    ) {
        val now = clock.instant()
        val updated =
            jdbc
                .sql(
                    "UPDATE customer_note SET $assignments, updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).params(
                    mapOf(
                        "now" to now.toSqlTimestamp(),
                        "user" to session.userId,
                        "tenant" to TenantContext.require(),
                        "id" to row.id,
                        "version" to row.version,
                    ) + extra,
                ).update()
        check(updated == 1) { "the note was locked, so the conditional update must find it" }
    }

    private fun applicationsOf(id: UUID): List<StoredApplication> =
        jdbc
            .sql(
                "SELECT line_no, sale_id, customer_note_id, amount FROM customer_note_application " +
                    "WHERE tenant_id = :tenant AND note_id = :note ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("note", id)
            .query { rs, _ ->
                StoredApplication(
                    rs.getInt("line_no"),
                    rs.getObject("sale_id", UUID::class.java),
                    rs.getObject("customer_note_id", UUID::class.java),
                    rs.getLong("amount"),
                )
            }.list()

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM customer_note WHERE tenant_id = :tenant AND id = :id" + if (lock) " FOR NO KEY UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            kind = CustomerNoteKind.valueOf(rs.getString("kind")),
            status = CustomerNoteStatus.valueOf(rs.getString("status")),
            customerId = rs.getObject("customer_id", UUID::class.java),
            noteDate = rs.getObject("note_date", LocalDate::class.java),
            dueDate = rs.getObject("due_date", LocalDate::class.java),
            amount = rs.getLong("amount"),
            branchId = rs.getObject("branch_id", UUID::class.java),
            counterAccountId = rs.getObject("counter_account_id", UUID::class.java),
            costCenterId = rs.getObject("cost_center_id", UUID::class.java),
            businessLineId = rs.getObject("business_line_id", UUID::class.java),
            projectId = rs.getObject("project_id", UUID::class.java),
            reason = rs.getString("reason"),
            receiptReturnId = rs.getObject("receipt_return_id", UUID::class.java),
            bankMovementId = rs.getObject("bank_movement_id", UUID::class.java),
            applicationCount = rs.getInt("application_count"),
            roundId = rs.getObject("current_round_id", UUID::class.java),
            receivableAccountId = rs.getObject("receivable_account_id", UUID::class.java),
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

    /** One note with its lines, each target with its balance now (UC-SAL-028). */
    private fun detail(
        row: Row,
        session: CurrentSession,
    ): CustomerNoteResponse {
        val stored = applicationsOf(row.id)
        val sales = if (stored.any { it.saleId != null }) readSales(stored.mapNotNull { it.saleId }) else emptyMap()
        val settled = collections.settled(sales.keys)
        val notes = noteRows.find(stored.mapNotNull { it.noteId })
        val noteCollected = noteRows.collected(notes.keys + row.id)
        return responses(listOf(row), session).single().copy(
            applications =
                stored.map { application ->
                    if (application.saleId != null) {
                        val sale = sales.getValue(application.saleId)
                        NoteApplicationView(
                            lineNo = application.lineNo,
                            documentType = "SALE",
                            documentId = sale.id,
                            number = sale.number,
                            documentDate = sale.saleDate,
                            dueDate = sale.dueDate,
                            total = sale.total,
                            balance = sale.total - (settled[sale.id] ?: 0),
                            amount = application.amount,
                        )
                    } else {
                        val note = notes.getValue(checkNotNull(application.noteId))
                        NoteApplicationView(
                            lineNo = application.lineNo,
                            documentType = "CUSTOMER_NOTE",
                            documentId = note.id,
                            number = note.number,
                            documentDate = note.noteDate,
                            dueDate = note.dueDate,
                            total = note.amount,
                            balance = note.amount - (noteCollected[note.id] ?: 0),
                            amount = application.amount,
                        )
                    }
                },
            balance =
                if (row.kind == CustomerNoteKind.CARGO && row.status == CustomerNoteStatus.CONTABILIZADA) {
                    row.amount - (noteCollected[row.id] ?: 0)
                } else {
                    null
                },
        )
    }

    private fun readSales(ids: Collection<UUID>): Map<UUID, SaleRow> =
        jdbc
            .sql(
                "SELECT id, number, customer_id, condition, status, fel_status, sale_date, due_date, total, entry_id, debit_account_id " +
                    "FROM sale WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ ->
                SaleRow(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    customerId = rs.getObject("customer_id", UUID::class.java),
                    condition = SaleCondition.valueOf(rs.getString("condition")),
                    status = SaleStatus.valueOf(rs.getString("status")),
                    felStatus = FelStatus.valueOf(rs.getString("fel_status")),
                    saleDate = rs.getObject("sale_date", LocalDate::class.java),
                    dueDate = rs.getObject("due_date", LocalDate::class.java),
                    total = rs.getLong("total"),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    debitAccountId = rs.getObject("debit_account_id", UUID::class.java),
                )
            }.list()
            .associateBy { it.id }

    /** The answers of [rows], with what they name read in one call per kind of reference. */
    private fun responses(
        rows: List<Row>,
        session: CurrentSession,
    ): List<CustomerNoteResponse> {
        if (rows.isEmpty()) return emptyList()
        val customerMap = customers.find(rows.map { it.customerId }.distinct())
        val accountMap =
            accounts.find((rows.map { it.counterAccountId } + rows.mapNotNull { it.receivableAccountId }).distinct())
        val branches = dimensions.find(DimensionKind.BRANCH, rows.map { it.branchId }.distinct())
        val costCenters = dimensions.find(DimensionKind.COST_CENTER, rows.mapNotNull { it.costCenterId }.distinct())
        val businessLines = dimensions.find(DimensionKind.BUSINESS_LINE, rows.mapNotNull { it.businessLineId }.distinct())
        val projects = dimensions.find(DimensionKind.PROJECT, rows.mapNotNull { it.projectId }.distinct())
        val entries = postings.states(rows.mapNotNull { it.entryId })
        val rounds: Map<UUID, RoundSummary> = approvals.summaries(rows.map { it.roundId })

        // BR-APR-008 (UX-19): a note waiting for an approval the session may give, from which segregation bars it (BR-APR-002).
        val open = approvals.openAmong(rounds.values.filter { it.status == RoundStatus.OPEN }.map { it.id }, session.userId)
        val mayApprove = SalPermissions.CUSTOMER_NOTE_APPROVE in session.permissions
        val people =
            actors.namesOf(
                (
                    rows.map { it.createdBy } + rows.mapNotNull { it.voidedBy } +
                        rounds.values.flatMap { listOfNotNull(it.submittedBy, it.closedBy) }
                ).toSet(),
            )
        val receipts = receiptNumbers(rows.mapNotNull { it.receiptReturnId })
        return rows.map { row ->
            val customer = customerMap.getValue(row.customerId)
            val round = checkNotNull(rounds[row.roundId]) { "a note's round exists (a foreign key)" }
            val entry = row.entryId?.let { checkNotNull(entries[it]) { "a note's entry exists (a foreign key)" } }

            fun account(id: UUID) = accountMap.getValue(id).let { NoteAccountRef(it.id, it.code, it.name) }

            fun dimension(
                map: Map<UUID, DimensionRef>,
                id: UUID?,
            ) = id?.let { map.getValue(it) }?.let { NoteDimensionRef(it.id, it.code, it.name) }
            CustomerNoteResponse(
                id = row.id,
                number = row.number,
                status = row.status,
                kind = row.kind,
                customer = NoteCustomerRef(customer.id, customer.code, customer.legalName, customer.nit, customer.status),
                noteDate = row.noteDate,
                dueDate = row.dueDate,
                amount = row.amount,
                branch = checkNotNull(dimension(branches, row.branchId)),
                costCenter = dimension(costCenters, row.costCenterId),
                businessLine = dimension(businessLines, row.businessLineId),
                project = dimension(projects, row.projectId),
                counterAccount = account(row.counterAccountId),
                receivableAccount = row.receivableAccountId?.let { account(it) },
                reason = row.reason,
                fee =
                    row.receiptReturnId?.let { returnId ->
                        NoteFeeRef(returnId, receipts.getValue(returnId), checkNotNull(row.bankMovementId))
                    },
                round =
                    NoteRoundRef(
                        id = round.id,
                        requestedBy = NotePerson(row.createdBy, people[row.createdBy]),
                        decidedBy = round.closedBy?.let { NotePerson(it, people[it]) },
                        decidedAt = round.closedAt,
                        reason = round.reason,
                    ),
                barred = open.barredFor(row.roundId) { mayApprove },
                entry = entry?.let { NoteEntryRef(it.id, it.number, it.status) },
                reversal = entry?.reversalId?.let { NoteEntryRef(it, checkNotNull(entry.reversalNumber), "POSTED") },
                voidReason = row.voidReason,
                voidedAt = row.voidedAt,
                voidedBy = row.voidedBy?.let { NotePerson(it, people[it]) },
                applicationCount = row.applicationCount,
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    /** The number of the receipt each return of [returnIds] belongs to. */
    private fun receiptNumbers(returnIds: Collection<UUID>): Map<UUID, String> {
        if (returnIds.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT x.id, r.number FROM receipt_return x JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                    "WHERE x.tenant_id = :tenant AND x.id = ANY(:ids) ORDER BY x.id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *returnIds.distinct().toTypedArray()))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("number") }
            .list()
            .toMap()
    }

    companion object {
        const val SERIES = "NRC"
        const val ENTRY_TYPE = "AJ"
        const val ENTITY = "customer_note"
        const val ROLE_RECEIVABLES = "RECEIVABLES"
        const val APPLICATIONS = "applications"
        const val SALE_ID = "saleId"
        const val CUSTOMER_NOTE_ID = "customerNoteId"
        const val CUSTOMER_ID = "customerId"
        const val COUNTER_ACCOUNT_ID = "counterAccountId"
        const val BRANCH_ID = "branchId"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val PROJECT_ID = "projectId"
        const val RECEIPT_RETURN_ID = "receiptReturnId"
        const val BANK_MOVEMENT_ID = "bankMovementId"
        private const val MAX_CONCEPT = 200
        private const val MAX_LINE_TEXT = 200
        private const val COLUMNS =
            "id, number, kind, status, customer_id, note_date, due_date, amount, branch_id, counter_account_id, cost_center_id, " +
                "business_line_id, project_id, reason, receipt_return_id, bank_movement_id, application_count, current_round_id, " +
                "receivable_account_id, entry_id, void_reason, voided_at, voided_by, version, created_at, created_by, updated_at, updated_by"
    }
}
