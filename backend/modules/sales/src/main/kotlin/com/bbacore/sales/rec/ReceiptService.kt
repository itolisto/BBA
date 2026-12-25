package com.bbacore.sales.rec

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.Accounts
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
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.pos.CashSessions
import com.bbacore.sales.pos.PosErrorCode
import com.bbacore.sales.pos.PosPermissions
import com.bbacore.sales.sal.CustomerRefundHolds
import com.bbacore.sales.sal.FelStatus
import com.bbacore.sales.sal.SalErrorCode
import com.bbacore.sales.sal.SalPermissions
import com.bbacore.sales.sal.SaleCollections
import com.bbacore.sales.sal.SaleCondition
import com.bbacore.sales.sal.SaleNoteStatus
import com.bbacore.sales.sal.SaleRefundPayables
import com.bbacore.sales.sal.SaleStatus
import com.bbacore.tax.api.WithholdingParameters
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.api.BankReferences
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-SAL-007..010: customer receipts. Plain SQL with a lock and a conditional update for every write, as the other guarded documents
 * (backend/CLAUDE.md, "Persistence"); the database keeps the same rules (migration `sal_receipt`). Recording one posts its entry
 * through `ledger.api.Postings` and lowers the customer's balance (the definer trigger) in one transaction (ADR-0016); voiding it
 * reverses the entry and raises the balance back.
 *
 * Lock order (UseCase-SAL.md, "The receipts", "Lock order"). Record: the sales named `FOR NO KEY UPDATE` in id order, the customer
 * (`Customers.lock`) before anything that references it, the bank account (`markUsed` on its first movement, else `FOR SHARE`), the
 * `REC` counter, the posting; (7d) an EFECTIVO receipt takes its recorder's open cash session `FOR SHARE` after the customer. Void:
 * the receipt, its sales in id order, the customer, (7d) the session of an EFECTIVO receipt, the void of the entry. The sales come before
 * the customer because a sale's reversal (its void or rejection) locks the sale and then the customer. A cheque's return and its void
 * (UC-SAL-011, UC-SAL-012, 10a-2) are [ReceiptReturnService]'s; the answers here carry the live return and, on one receipt, every one.
 */
@Service
internal class ReceiptService(
    private val jdbc: JdbcClient,
    private val customers: Customers,
    private val bankAccounts: BankAccounts,
    private val accounts: Accounts,
    private val systemAccounts: SystemAccounts,
    private val numbers: NumberSequences,
    private val postings: Postings,
    private val collections: SaleCollections,
    /** Since slice 15c: the cargos a receipt may collect (BR-SAL-017 as revised). */
    private val noteRows: CustomerNoteRows,
    /** Since slice 15d stage 5: the debit notes a receipt may collect (BR-SAL-041), locked before the sales. */
    private val debitRows: DebitNoteRows,
    private val cashSessions: CashSessions,
    private val dimensions: Dimensions,
    private val returnReads: ReceiptReturnReads,
    private val confirmationReads: ChequeConfirmationReads,
    /** Since slice 14b: BR-TRE-018, a transfer's or a deposit's reference on its bank account. */
    private val bankReferences: BankReferences,
    /** Since slice 14f: BR-SAL-035, the IVA agents' rate in force, the ceiling of a withholding. */
    private val withholdingParameters: WithholdingParameters,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
    /** T-REF stage 4 (BR-SAL-050): what a void takes back from what is owed to a customer. */
    private val refunds: SaleRefundPayables,
    private val refundHolds: CustomerRefundHolds,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val status: ReceiptStatus,
        val customerId: UUID,
        val receiptDate: LocalDate,
        val form: ReceiptForm,
        val bankAccountId: UUID?,
        val debitAccountId: UUID,
        val reference: String?,
        val currency: String,
        val amount: Long,
        val vatWithheld: Long,
        val applicationCount: Int,
        val notes: String?,
        val entryId: UUID,
        val cashSessionId: UUID?,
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
        val debitId: UUID?,
        val amount: Long,
        val vatWithheld: VatWithholdingView?,
    )

    /** A sale as a receipt sees it. */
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
        val vatTotal: Long,
        val felSeries: String?,
        val felNumber: String?,
        val entryId: UUID,
        val debitAccountId: UUID,
        val voidedAt: Instant?,
    ) {
        /** Voided by the cancellation of its DTE (not a rejected one): what a receipt applied to it is owed back (BR-SAL-050). */
        val voided: Boolean get() = status == SaleStatus.ANULADA && felStatus == FelStatus.ANULADO

        /** BR-SAL-050: a voided sale's total counts 0. */
        val effectiveTotal: Long get() = if (voided) 0 else total

        fun balance(settled: Long): Long =
            if (condition == SaleCondition.CREDITO && (status == SaleStatus.EMITIDA || voided)) effectiveTotal - settled else 0
    }

    // ---- UC-SAL-007, UC-SAL-008 ---------------------------------------------------------------------------------------------------

    /** UC-SAL-007. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: ReceiptFilter,
        permissions: Set<String>,
    ): ListResponse<ReceiptResponse> {
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.customerId?.let {
            conditions += "customer_id = :customer"
            params["customer"] = it
        }
        filter.bankAccountId?.let {
            conditions += "bank_account_id = :bank"
            params["bank"] = it
        }
        filter.statuses.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *it.map { s -> s.name }.toTypedArray())
        }
        filter.forms.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "form = ANY(:forms)"
            params["forms"] = SqlArrayValue("text", *it.map { f -> f.name }.toTypedArray())
        }
        filter.from?.let {
            conditions += "receipt_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "receipt_date <= :to"
            params["to"] = it
        }
        filter.q?.let {
            // The REC number or the reference anywhere, ignoring case.
            conditions += "(number ILIKE :q ESCAPE '\\' OR reference ILIKE :q ESCAPE '\\')"
            params["q"] = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        filter.awaitingConfirmation?.let {
            // The literal predicates let the planner prove receipt_cheque_waiting_idx.
            val waiting = "form = 'CHEQUE' AND status = 'CONTABILIZADO' AND funds_confirmed_at IS NULL"
            conditions += if (it) waiting else "NOT ($waiting)"
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "receiptDate" -> "receipt_date$direction, number$direction"
                    "number" -> "number$direction"
                    "amount" -> "amount$direction"
                    else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                }
            } + ", id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM receipt WHERE ${conditions.joinToString(" AND ")} ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(
            responses(rows.take(request.size), permissions),
            PageInfo(
                size = request.size,
                hasNext =
                    rows.size > request.size,
            ),
        )
    }

    /** UC-SAL-008. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        permissions: Set<String>,
    ): ReceiptResponse = detail(find(id, lock = false) ?: throw notFound(), permissions)

    /** The receipt [id] as UC-SAL-008 answers it, in the caller's transaction (10a-2: the answer of a return and of its void). */
    @Transactional(propagation = Propagation.MANDATORY)
    fun detailOf(
        id: UUID,
        permissions: Set<String>,
    ): ReceiptResponse = detail(checkNotNull(find(id, lock = false)) { "the caller holds the receipt" }, permissions)

    // ---- UC-SAL-009 ---------------------------------------------------------------------------------------------------------------

    /** UC-SAL-009 steps 3 to 11, in the transaction of the idempotent request. The step and flow numbers are the use case's. */
    @Transactional
    fun record(
        command: ReceiptCommand,
        session: CurrentSession,
    ): ReceiptResponse = recordIn(command, session, null)

    /**
     * Slice A2 (UC-SAL-056, BR-SAL-048, BR-TRE-018): one receipt of a store-credit batch's application, in the transaction of the
     * application. The batch holds the reference's one claim, so the receipt claims none.
     * Everything else is UC-SAL-009's: the sales' balances, the entry, the number.
     */
    @Transactional
    fun recordForBatch(
        command: ReceiptCommand,
        batchId: UUID,
        session: CurrentSession,
    ): ReceiptResponse = recordIn(command, session, batchId)

    private fun recordIn(
        command: ReceiptCommand,
        session: CurrentSession,
        batchId: UUID?,
    ): ReceiptResponse {
        // Step 3, E4 (BR-SAL-018): a bank form needs the treasury's bank.read as well, decided here before any lock (a batch's application
        // too: UC-SAL-056 E1).
        if (command.form.bank && SalPermissions.BANK_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to SalPermissions.BANK_READ))
        }
        // E12 (fix round of 7d, L1, BR-POS-004): a cash receipt is counted in a session, so its recorder holds cash.operate now.
        if (!command.form.bank && PosPermissions.CASH_OPERATE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PosPermissions.CASH_OPERATE))
        }
        // Step 3, E5 (BR-SAL-017 as revised by 14f): the amount received plus the IVA withheld is applied in full, no more, no less.
        val applied = command.applications.sumOf { it.amount }
        val withheld = command.applications.sumOf { it.vatWithheld?.amount ?: 0L }
        if (applied != command.amount + withheld) {
            throw ApiException(
                SalErrorCode.SAL_RECEIPT_UNAPPLIED,
                mapOf("amount" to command.amount, "applied" to applied, "vatWithheld" to withheld),
            )
        }

        // Slice 15d stage 5 (UseCase-SAL.md, "Lock order"): the debit notes first, in id order, as their authorisation takes the
        // note before its sale; then the sales, locked in id order; each the company's, of the customer and on credit (E3).
        val debits = debitRows.lock(command.applications.mapNotNull { it.saleNoteId })
        val sales = lockSales(command.applications.mapNotNull { it.saleId })
        // Slice 15c: then the cargos, in id order (the sales come first, as everywhere); each the customer's and a cargo.
        val notes = noteRows.lock(command.applications.mapNotNull { it.customerNoteId })
        val errors = mutableListOf<FieldError>()
        command.applications.forEachIndexed { index, application ->
            if (application.saleId != null) {
                val sale = sales[application.saleId]
                when {
                    sale == null -> errors += FieldError("$APPLICATIONS[$index].$SALE_ID", FieldErrorCode.REFERENCE_NOT_FOUND)
                    sale.customerId != command.customerId || sale.condition != SaleCondition.CREDITO ->
                        errors += FieldError("$APPLICATIONS[$index].$SALE_ID", FieldErrorCode.REFERENCE_NOT_ALLOWED)
                }
            } else if (application.customerNoteId != null) {
                val note = notes[application.customerNoteId]
                when {
                    note == null -> errors += FieldError("$APPLICATIONS[$index].$CUSTOMER_NOTE_ID", FieldErrorCode.REFERENCE_NOT_FOUND)
                    note.customerId != command.customerId || note.kind != CustomerNoteKind.CARGO ->
                        errors += FieldError("$APPLICATIONS[$index].$CUSTOMER_NOTE_ID", FieldErrorCode.REFERENCE_NOT_ALLOWED)
                }
            } else {
                val debit = debits[application.saleNoteId]
                when {
                    debit == null -> errors += FieldError("$APPLICATIONS[$index].$SALE_NOTE_ID", FieldErrorCode.REFERENCE_NOT_FOUND)
                    debit.customerId != command.customerId || debit.type != "NDV" ->
                        errors += FieldError("$APPLICATIONS[$index].$SALE_NOTE_ID", FieldErrorCode.REFERENCE_NOT_ALLOWED)
                }
            }
        }
        // Step 5: the customer, locked before anything that references it; its status is not checked (A4, BR-SAL-017).
        val customer = customers.lock(command.customerId)
        if (customer == null) errors.add(0, FieldError(CUSTOMER_ID, FieldErrorCode.REFERENCE_NOT_FOUND))
        // Step 5, 7d (E3): an EFECTIVO receipt's branch, an active one of the company, shared until the commit.
        val branch = command.branchId?.let { id -> dimensions.find(DimensionKind.BRANCH, listOf(id), forShare = true)[id] }
        if (command.branchId != null) {
            when {
                branch == null -> errors += FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
                !branch.active -> errors += FieldError(BRANCH_ID, FieldErrorCode.REFERENCE_INACTIVE)
            }
        }
        // Step 7, E3: the bank account read plainly, so every unusable reference comes back in one answer; locked below.
        val bank = command.bankAccountId?.let { id -> bankAccounts.find(listOf(id))[id] }
        if (command.bankAccountId != null) {
            when {
                bank == null -> errors += FieldError(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
                bank.currency != CURRENCY -> errors += FieldError(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_ALLOWED)
                !bank.active -> errors += FieldError(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_INACTIVE)
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        checkNotNull(customer)
        // Step 5, 7d (BR-POS-004, E12): the recorder's open cash session at the branch, shared until the commit, before any number.
        val cashSession =
            branch?.let {
                cashSessions.shareOpen(session.userId, it.id)
                    ?: throw ApiException(PosErrorCode.POS_SESSION_REQUIRED, mapOf("branch" to it.code))
            }
        // Step 4, E6 (BR-SAL-011): each sale a live certified one, or (A9) a voided one that owes again, read under its lock.
        val settled = collections.settled(sales.keys)
        command.applications.forEachIndexed { index, application ->
            if (application.saleId == null) return@forEachIndexed
            val sale = sales.getValue(application.saleId)
            val live = sale.status == SaleStatus.EMITIDA && sale.felStatus == FelStatus.CERTIFICADO
            if (!live && !(sale.voided && sale.balance(settled[sale.id] ?: 0) > 0)) {
                throw ApiException(
                    SalErrorCode.SAL_SALE_NOT_COLLECTABLE,
                    mapOf("line" to index + 1, "sale" to sale.number, "status" to sale.status.name, "felStatus" to sale.felStatus.name),
                )
            }
        }
        // Slice 15c (BR-SAL-036): a cargo is collected only while posted.
        command.applications.forEachIndexed { index, application ->
            val note = application.customerNoteId?.let { notes.getValue(it) } ?: return@forEachIndexed
            if (!note.collectable) {
                throw ApiException(
                    SalErrorCode.SAL_CUSTOMER_NOTE_STATUS_INVALID,
                    mapOf("line" to index + 1, "note" to note.number, "status" to note.status.name),
                )
            }
        }
        // Slice 15d stage 5 (BR-SAL-041): a debit note is collected only while authorised and certified, as a sale is.
        command.applications.forEachIndexed { index, application ->
            val debit = application.saleNoteId?.let { debits.getValue(it) } ?: return@forEachIndexed
            if (!debit.collectable) {
                throw ApiException(
                    SalErrorCode.SAL_SALE_NOT_COLLECTABLE,
                    mapOf("line" to index + 1, "sale" to debit.number, "status" to debit.status, "felStatus" to debit.felStatus?.name),
                )
            }
        }
        // Step 4, E3: not dated before the latest of its sales, cargos and debit notes; nor, for a voided sale that owes again (A9),
        // before its void and its returned cheques: before those days it did not owe.
        val owingSince = owingSince(sales.values.filter { it.voided })
        val latest =
            (sales.values.map { it.saleDate } + notes.values.map { it.noteDate } + debits.values.map { it.noteDate } + owingSince).max()
        if (command.receiptDate.isBefore(latest)) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(RECEIPT_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to latest.toString()))),
            )
        }
        // Slice 14f (BR-SAL-035): the IVA a customer withholds, under the sales' and the customer's locks.
        if (withheld > 0) checkWithholdings(command, sales, customer.vatWithholdingAgent, customer.status)

        // Step 6, E7 (BR-SAL-017): each application within its sale's balance, read under the sales' locks.
        val noteCollected = noteRows.collected(notes.keys)
        val debitCollected = debitRows.collected(debits.keys)
        // BR-SAL-050: the credit notes, the IVA withheld and the abonos never pass a sale's total. A receipt with no withholding cannot
        // pass it; one that withholds can, once a refund was posted and the cheque it came from returned (the customer owes it again),
        // so what it withholds has a limit of its own, apart from the sale's balance.
        val noteTaken = if (withheld > 0) collections.noteTaken(sales.keys, pending = false) else emptyMap()
        command.applications.forEachIndexed { index, application ->
            if (application.saleNoteId != null) {
                val debit = debits.getValue(application.saleNoteId)
                val balance = debit.total - (debitCollected[debit.id] ?: 0)
                if (application.amount > balance) {
                    throw ApiException(
                        SalErrorCode.SAL_RECEIPT_ABOVE_BALANCE,
                        mapOf("line" to index + 1, "note" to debit.number, "balance" to balance, "amount" to application.amount),
                    )
                }
            } else if (application.saleId != null) {
                val sale = sales.getValue(application.saleId)
                val balance = sale.balance(settled[sale.id] ?: 0)
                if (application.amount > balance) {
                    throw ApiException(
                        SalErrorCode.SAL_RECEIPT_ABOVE_BALANCE,
                        mapOf("line" to index + 1, "sale" to sale.number, "balance" to balance, "amount" to application.amount),
                    )
                }
                val room = maxOf(0L, sale.effectiveTotal - (noteTaken[sale.id] ?: 0))
                if ((application.vatWithheld?.amount ?: 0L) > room) {
                    val field = "$APPLICATIONS[$index].$VAT_WITHHELD.amount"
                    throw ApiException(
                        GenericErrorCode.VALIDATION_FAILED,
                        fieldErrors = listOf(FieldError(field, FieldErrorCode.OUT_OF_RANGE, mapOf("max" to room))),
                    )
                }
            } else {
                val note = notes.getValue(checkNotNull(application.customerNoteId))
                val balance = note.amount - (noteCollected[note.id] ?: 0)
                if (application.amount > balance) {
                    throw ApiException(
                        SalErrorCode.SAL_RECEIPT_ABOVE_BALANCE,
                        mapOf("line" to index + 1, "note" to note.number, "balance" to balance, "amount" to application.amount),
                    )
                }
            }
        }

        // Step 7 (BR-SAL-018, BR-TRE-008): the debit account; a bank account locked as the lock order says, checked again under it.
        val debitAccount =
            if (bank == null) {
                systemAccounts.accountFor(ROLE_CASH)
                    ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_CASH)) // E8
            } else {
                val locked =
                    if (!bank.hasMovements) {
                        bankAccounts.markUsed(bank.id, bank.ledgerAccountId, session.userId)
                    } else {
                        bankAccounts.find(listOf(bank.id), forShare = true)[bank.id]
                    }
                if (locked == null || !locked.active || locked.ledgerAccountId != bank.ledgerAccountId) {
                    throw ApiException(
                        GenericErrorCode.VALIDATION_FAILED,
                        fieldErrors = listOf(FieldError(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_INACTIVE)),
                    )
                }
                bank.ledgerAccountId
            }

        // Slice 14f (BR-SAL-035, E8): the account the IVA withheld is debited to, read with the other accounts.
        val withholdingAccount =
            if (withheld == 0L) {
                null
            } else {
                systemAccounts.accountFor(ROLE_VAT_WITHHELD)
                    ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_VAT_WITHHELD))
            }

        val now = clock.instant()
        val id = UuidV7.generate(now)
        // Since slice 14b (E16, BR-TRE-018): a transfer's or a deposit's reference once per bank account and kind of voucher; a
        // customer's cheque number is its drawer bank's and claims nothing.
        if (bank != null && batchId == null) {
            voucherKindOf(command.form)?.let { kind ->
                bankReferences.claim(bank.id, kind, checkNotNull(command.reference), DocumentRef(DocumentType.RECEIPT, id), session.userId)
            }
        }

        // Step 8: the number.
        val number = numbers.next(SERIES, command.receiptDate.year)

        // Step 9 (BR-SAL-019, BR-JRN-016): the debit of the amount with no dimension, (14f) the debit of the IVA withheld with none,
        // then a credit per application copying line 1 of its sale's entry (the receivables account the sale debited and the sale's
        // dimensions).
        val formText = if (command.form.bank) "${command.form.name} · ${command.reference}" else CASH_DESCRIPTION
        val credits =
            command.applications.map { application ->
                // Slice 15c: a cargo's entry debits its receivables account on line 1 (BR-SAL-036), as a sale's does.
                val (label, entryId, accountId) =
                    if (application.saleNoteId != null) {
                        // Slice 15d stage 5: a debit note's entry debits its receivables account on line 1 (BR-SAL-041), as a sale's does.
                        val debit = debits.getValue(application.saleNoteId)
                        Triple(
                            "nota ${debit.number}",
                            checkNotNull(debit.entryId) { "an authorised debit note has its entry" },
                            checkNotNull(debit.receivableAccountId) { "an authorised debit note names its receivables account" },
                        )
                    } else if (application.saleId != null) {
                        val sale = sales.getValue(application.saleId)
                        Triple("factura ${sale.number}", sale.entryId, sale.debitAccountId)
                    } else {
                        val note = notes.getValue(checkNotNull(application.customerNoteId))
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
        val concept =
            ("Cobro $number · ${customer.legalName}" + if (command.form.bank) " · ${command.form.name} ${command.reference}" else "")
                .take(MAX_CONCEPT)
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.RECEIPT, id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = command.receiptDate,
                    concept = concept,
                    reference = number,
                    lines =
                        listOf(PostingLine(accountId = debitAccount, debit = command.amount, credit = 0, description = formText)) +
                            listOfNotNull(
                                withholdingAccount?.let {
                                    PostingLine(accountId = it, debit = withheld, credit = 0, description = WITHHOLDING_DESCRIPTION)
                                },
                            ) + credits,
                    actor = session.userId,
                ),
            )

        // Step 10: the receipt (the balance trigger lowers customer_balance), its applications, the audit event.
        val tenant = TenantContext.require()
        jdbc
            .sql(
                "INSERT INTO receipt (id, tenant_id, number, customer_id, receipt_date, form, bank_account_id, debit_account_id, " +
                    "reference, amount, vat_withheld, vat_withheld_account_id, application_count, notes, entry_id, cash_session_id, " +
                    "store_credit_batch_id, created_at, created_by, updated_at, updated_by) " +
                    "VALUES (:id, :tenant, :number, :customer, :date, :form, :bank, :debit, :reference, :amount, :withheld, " +
                    ":withholdingAccount, :count, :notes, :entry, :cashSession, :batch, :now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to tenant,
                    "number" to number,
                    "customer" to customer.id,
                    "date" to command.receiptDate,
                    "form" to command.form.name,
                    "bank" to bank?.id,
                    "debit" to debitAccount,
                    "reference" to command.reference,
                    "amount" to command.amount,
                    "withheld" to withheld,
                    "withholdingAccount" to withholdingAccount,
                    "count" to command.applications.size,
                    "notes" to command.notes,
                    "entry" to entry.id,
                    "cashSession" to cashSession?.id,
                    "batch" to batchId,
                    "now" to now.toSqlTimestamp(),
                    "user" to session.userId,
                ),
            ).update()
        command.applications.forEachIndexed { index, application ->
            jdbc
                .sql(
                    "INSERT INTO receipt_application (tenant_id, receipt_id, line_no, document_type, sale_id, customer_note_id, " +
                        "sale_note_id, amount, vat_withheld, vat_certificate_number, vat_certificate_date) " +
                        "VALUES (:tenant, :receipt, :lineNo, :documentType, :sale, :note, :debit, :amount, :withheld, :certificate, " +
                        ":certificateDate)",
                ).param("tenant", tenant)
                .param("receipt", id)
                .param("lineNo", index + 1)
                .param(
                    "documentType",
                    if (application.saleId != null) {
                        "SALE"
                    } else if (application.saleNoteId != null) {
                        "SALE_NOTE"
                    } else {
                        "CUSTOMER_NOTE"
                    },
                ).param("sale", application.saleId)
                .param("note", application.customerNoteId)
                .param("debit", application.saleNoteId)
                .param("amount", application.amount)
                .param("withheld", application.vatWithheld?.amount ?: 0L)
                .param("certificate", application.vatWithheld?.certificateNumber)
                .param("certificateDate", application.vatWithheld?.certificateDate)
                .update()
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "receipt.record",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "status" to ReceiptStatus.CONTABILIZADO.name,
                        "customer" to customer.code,
                        "receiptDate" to command.receiptDate.toString(),
                        "form" to command.form.name,
                        "bankAccount" to bank?.name,
                        "reference" to command.reference,
                        "amount" to command.amount,
                        "vatWithheld" to withheld,
                        "entry" to entry.number,
                        "cashSession" to cashSession?.number,
                        "sales" to
                            command.applications.map { application ->
                                mapOf(
                                    if (application.saleId != null) {
                                        "sale" to sales.getValue(application.saleId).number
                                    } else if (application.saleNoteId != null) {
                                        "debitNote" to debits.getValue(application.saleNoteId).number
                                    } else {
                                        "note" to notes.getValue(checkNotNull(application.customerNoteId)).number
                                    },
                                    "amount" to application.amount,
                                ) +
                                    (
                                        application.vatWithheld?.let {
                                            mapOf(
                                                "vatWithheld" to it.amount,
                                                "certificateNumber" to it.certificateNumber,
                                                "certificateDate" to it.certificateDate.toString(),
                                            )
                                        } ?: emptyMap()
                                    )
                            },
                    ),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)), session.permissions)
    }

    // ---- UC-SAL-010 ---------------------------------------------------------------------------------------------------------------

    /** UC-SAL-010 step 4. The step and flow numbers are the use case's. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): ReceiptResponse {
        val row = find(id, lock = true) ?: throw notFound() // E2
        refuseVoidByAuthor(DocumentType.RECEIPT, row.createdBy, session.userId) // E9, BR-APR-007: the recorder
        if (row.status != ReceiptStatus.CONTABILIZADO) {
            throw ApiException(SalErrorCode.SAL_RECEIPT_STATUS_INVALID, mapOf("status" to row.status.name)) // E3
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E6
        val voidApplications = applications(id)
        debitRows.lock(voidApplications.mapNotNull { it.debitId })
        lockSales(voidApplications.mapNotNull { it.saleId })
        refundHolds.requireNone(voidApplications.mapNotNull { it.saleId }) // BR-SAL-052, under the sales' locks
        noteRows.lock(voidApplications.mapNotNull { it.noteId })
        checkNotNull(customers.lock(row.customerId)) { "a foreign key" }
        row.cashSessionId?.let { cashSessions.share(it) } // 7d, BR-POS-005
        val voided = postings.voidFor(DocumentRef(DocumentType.RECEIPT, id), reason, session.userId) // E4
        check(voided.size == 1) { "a posted receipt has exactly one live entry (the database checks it at commit)" }
        bankReferences.release(DocumentRef(DocumentType.RECEIPT, id), session.userId) // BR-TRE-018: the void frees its reference
        val now = clock.instant()
        val updated =
            jdbc
                .sql(
                    "UPDATE receipt SET status = 'ANULADO', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'CONTABILIZADO'",
                ).param("reason", reason)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the receipt was locked, so the conditional update must find it" }
        // BR-SAL-050, after the update that raises the customer's balance: what was owed back and no longer is returns to the sales'
        // balances, dated like the reversal.
        refunds.settle(
            voidApplications.mapNotNull { it.saleId },
            DocumentRef(DocumentType.RECEIPT, id),
            now.atZone(BusinessDate.ZONE).toLocalDate(),
            voided.single().reversalDate,
            session.userId,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "receipt.void",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name, "entry" to voided.single().number),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to ReceiptStatus.ANULADO.name,
                        "reason" to reason,
                        "reversal" to voided.single().reversalNumber,
                    ),
            ),
        )
        return detail(checkNotNull(find(id, lock = false)), session.permissions)
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /**
     * Slice 14f (BR-SAL-035), UC-SAL-009 E14..E16 and E3: only an approved (`ACTIVO`) withholding agent's receipt withholds (the mark
     * is a sensitive change, BR-CLI-004, so it waits for its round; the security review of 2026-12-11); each withholding at most the
     * IVA agents' rate in force on the receipt's date times its sale's IVA, half up, and never above that IVA (the security review of
     * 2026-12-11); its certificate dated on or after the sale; no other live receipt withholding the same sale (read under the sales'
     * locks, which every receipt writer and a return's void take first; `sale_receipts_hold` is the backstop at commit, the law's
     * rate written in it).
     */
    private fun checkWithholdings(
        command: ReceiptCommand,
        sales: Map<UUID, SaleRow>,
        agent: Boolean,
        status: String,
    ) {
        if (!agent) throw ApiException(SalErrorCode.SAL_VAT_WITHHOLDING_NOT_AGENT)
        if (status != CUSTOMER_ACTIVE) throw ApiException(SalErrorCode.SAL_VAT_WITHHOLDING_NOT_AGENT, mapOf("status" to status))
        val rateBp = withholdingParameters.vatWithholdingRateBp(command.receiptDate)
        val errors = mutableListOf<FieldError>()
        command.applications.forEachIndexed { index, application ->
            val withholding = application.vatWithheld ?: return@forEachIndexed
            val sale = sales.getValue(checkNotNull(application.saleId) { "a withholding is a sale's alone (BR-SAL-035)" })
            val max = minOf(sale.vatTotal, (sale.vatTotal * rateBp + HALF_BASIS) / BASIS)
            if (withholding.amount > max) {
                throw ApiException(
                    SalErrorCode.SAL_VAT_WITHHOLDING_ABOVE_RATE,
                    mapOf("line" to index + 1, "sale" to sale.number, "vat" to sale.vatTotal, "rateBp" to rateBp, "max" to max),
                )
            }
            if (withholding.certificateDate.isBefore(sale.saleDate)) {
                errors +=
                    FieldError(
                        "$APPLICATIONS[$index].$VAT_WITHHELD.$CERTIFICATE_DATE",
                        FieldErrorCode.OUT_OF_RANGE,
                        mapOf("min" to sale.saleDate.toString()),
                    )
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        val taken = takenWithholdings(command.applications.filter { it.vatWithheld != null }.mapNotNull { it.saleId })
        command.applications.forEachIndexed { index, application ->
            val saleId = application.saleId ?: return@forEachIndexed
            val receipt = taken[saleId] ?: return@forEachIndexed
            throw ApiException(
                SalErrorCode.SAL_VAT_WITHHOLDING_TAKEN,
                mapOf(
                    "line" to index + 1,
                    "sale" to sales.getValue(saleId).number,
                    "receiptId" to receipt.first,
                    "receipt" to receipt.second,
                ),
            )
        }
    }

    /** The live (`CONTABILIZADO`) receipt that withholds each of [saleIds], if any: its id and number, by sale. */
    private fun takenWithholdings(saleIds: Collection<UUID>): Map<UUID, Pair<UUID, String>> =
        if (saleIds.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql(
                    "SELECT x.sale_id, r.id, r.number FROM receipt_application x " +
                        "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                        "WHERE x.tenant_id = :tenant AND x.sale_id = ANY(:sales) AND x.vat_withheld > 0 " +
                        "AND r.status = 'CONTABILIZADO' ORDER BY x.sale_id, r.id",
                ).param("tenant", TenantContext.require())
                .param("sales", SqlArrayValue("uuid", *saleIds.distinct().toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("sale_id", UUID::class.java) to (rs.getObject("id", UUID::class.java) to rs.getString("number"))
                }.list()
                .toMap()
        }

    /** The sales among [ids], locked `FOR NO KEY UPDATE` in id order; an id that is not a sale of the tenant is missing. */
    private fun lockSales(ids: Collection<UUID>): Map<UUID, SaleRow> = saleRows(ids, lock = true)

    /** The days from which each of the voided [sales] may owe: its void's and its returned cheques' (UC-SAL-009 A9). */
    private fun owingSince(sales: List<SaleRow>): List<LocalDate> {
        if (sales.isEmpty()) return emptyList()
        val returned =
            jdbc
                .sql(
                    "SELECT max(t.return_date) FROM receipt_return t JOIN receipt_application x " +
                        "ON x.tenant_id = t.tenant_id AND x.receipt_id = t.receipt_id " +
                        "WHERE t.tenant_id = :tenant AND x.sale_id = ANY(:ids) AND t.status = 'REGISTRADA' " +
                        "GROUP BY x.sale_id ORDER BY x.sale_id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *sales.map { it.id }.toTypedArray()))
                .query { rs, _ -> rs.getObject(1, LocalDate::class.java) }
                .list()
        return sales.mapNotNull { it.voidedAt?.atZone(BusinessDate.ZONE)?.toLocalDate() } + returned
    }

    private fun saleRows(
        ids: Collection<UUID>,
        lock: Boolean,
    ): Map<UUID, SaleRow> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, number, customer_id, condition, status, fel_status, sale_date, due_date, total, vat_total, fel_series, " +
                    "fel_number, entry_id, debit_account_id, voided_at FROM sale WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id" +
                    if (lock) " FOR NO KEY UPDATE" else "",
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
                    vatTotal = rs.getLong("vat_total"),
                    felSeries = rs.getString("fel_series"),
                    felNumber = rs.getString("fel_number"),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    debitAccountId = rs.getObject("debit_account_id", UUID::class.java),
                    voidedAt = rs.getTimestamp("voided_at")?.toInstant(),
                )
            }.list()
            .associateBy { it.id }
    }

    private fun applications(receiptId: UUID): List<StoredApplication> =
        jdbc
            .sql(
                "SELECT line_no, sale_id, customer_note_id, sale_note_id, amount, vat_withheld, vat_certificate_number, " +
                    "vat_certificate_date FROM receipt_application " +
                    "WHERE tenant_id = :tenant AND receipt_id = :receipt ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("receipt", receiptId)
            .query { rs, _ ->
                StoredApplication(
                    lineNo = rs.getInt("line_no"),
                    saleId = rs.getObject("sale_id", UUID::class.java),
                    noteId = rs.getObject("customer_note_id", UUID::class.java),
                    debitId = rs.getObject("sale_note_id", UUID::class.java),
                    amount = rs.getLong("amount"),
                    vatWithheld =
                        rs.getLong("vat_withheld").takeIf { it > 0 }?.let {
                            VatWithholdingView(
                                amount = it,
                                certificateNumber = rs.getString("vat_certificate_number"),
                                certificateDate = rs.getObject("vat_certificate_date", LocalDate::class.java),
                            )
                        },
                )
            }.list()

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM receipt WHERE tenant_id = :tenant AND id = :id" + if (lock) " FOR NO KEY UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            status = ReceiptStatus.valueOf(rs.getString("status")),
            customerId = rs.getObject("customer_id", UUID::class.java),
            receiptDate = rs.getObject("receipt_date", LocalDate::class.java),
            form = ReceiptForm.valueOf(rs.getString("form")),
            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
            debitAccountId = rs.getObject("debit_account_id", UUID::class.java),
            reference = rs.getString("reference"),
            currency = rs.getString("currency"),
            amount = rs.getLong("amount"),
            vatWithheld = rs.getLong("vat_withheld"),
            applicationCount = rs.getInt("application_count"),
            notes = rs.getString("notes"),
            entryId = rs.getObject("entry_id", UUID::class.java),
            cashSessionId = rs.getObject("cash_session_id", UUID::class.java),
            voidReason = rs.getString("void_reason"),
            voidedAt = rs.instantOrNull("voided_at"),
            voidedBy = rs.getObject("voided_by", UUID::class.java),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    /** One receipt with its applications, each sale with its balance now (UC-SAL-008). */
    private fun detail(
        row: Row,
        permissions: Set<String>,
    ): ReceiptResponse {
        val stored = applications(row.id)
        val sales = saleRows(stored.mapNotNull { it.saleId }, lock = false)
        val settled = collections.settled(sales.keys)
        val notes = noteRows.find(stored.mapNotNull { it.noteId })
        val noteCollected = noteRows.collected(notes.keys)
        val debits = debitRows.find(stored.mapNotNull { it.debitId })
        val debitCollected = debitRows.collected(debits.keys)
        return responses(listOf(row), permissions).single().copy(
            debitApplications =
                stored.filter { it.debitId != null }.map { application ->
                    val debit = debits.getValue(checkNotNull(application.debitId))
                    ReceiptDebitApplicationView(
                        lineNo = application.lineNo,
                        note =
                            ReceiptDebitNoteRef(
                                id = debit.id,
                                number = debit.number,
                                noteDate = debit.noteDate,
                                dueDate = debit.dueDate ?: debit.noteDate,
                                total = debit.total,
                                balance = if (debit.collectable) debit.total - (debitCollected[debit.id] ?: 0) else 0,
                                status = SaleNoteStatus.valueOf(debit.status),
                            ),
                        amount = application.amount,
                    )
                },
            // 10a-2 (UC-SAL-008): every return of the receipt, newest first.
            returns = returnReads.views(returnReads.of(listOf(row.id), liveOnly = false), permissions).map { it.second },
            noteApplications =
                stored.filter { it.noteId != null }.map { application ->
                    val note = notes.getValue(checkNotNull(application.noteId))
                    ReceiptNoteApplicationView(
                        lineNo = application.lineNo,
                        note =
                            ReceiptNoteRef(
                                id = note.id,
                                number = note.number,
                                noteDate = note.noteDate,
                                dueDate = note.dueDate ?: note.noteDate,
                                amount = note.amount,
                                balance = if (note.collectable) note.amount - (noteCollected[note.id] ?: 0) else 0,
                                status = note.status,
                            ),
                        amount = application.amount,
                    )
                },
            applications =
                stored.filter { it.saleId != null }.map { application ->
                    val sale = sales.getValue(checkNotNull(application.saleId))
                    ReceiptApplicationView(
                        lineNo = application.lineNo,
                        sale =
                            ReceiptSaleRef(
                                id = sale.id,
                                number = sale.number,
                                dteSeries = sale.felSeries,
                                dteNumber = sale.felNumber,
                                saleDate = sale.saleDate,
                                dueDate = sale.dueDate,
                                total = sale.total,
                                balance = sale.balance(settled[sale.id] ?: 0),
                                status = sale.status,
                                felStatus = sale.felStatus,
                            ),
                        amount = application.amount,
                        vatWithheld = application.vatWithheld,
                    )
                },
        )
    }

    /**
     * The answers of [rows], with what they name read in one call per kind of reference. A bank form's account is named only for a
     * holder of `bank.read` (the user's decision 2026-11-25, as a sale's, TC-SAL-008-05); without it the form stays and the key is left
     * out, and so is its debit account, the bank's ledger account (security review M1, TC-SAL-008-05): never read, never written.
     */
    private fun responses(
        rows: List<Row>,
        permissions: Set<String>,
    ): List<ReceiptResponse> {
        if (rows.isEmpty()) return emptyList()
        val namesBanks = SalPermissions.BANK_READ in permissions
        val customerMap = customers.find(rows.map { it.customerId }.distinct())
        val banks = if (namesBanks) bankAccounts.find(rows.mapNotNull { it.bankAccountId }.distinct()) else emptyMap()
        val ledger = accounts.find(rows.filter { it.bankAccountId == null || namesBanks }.map { it.debitAccountId }.distinct())
        val entries = postings.states(rows.map { it.entryId })
        val people = actors.namesOf((rows.map { it.createdBy } + rows.mapNotNull { it.voidedBy }).toSet())
        val sessions = cashSessions.refs(rows.mapNotNull { it.cashSessionId }.distinct())
        val branches = dimensions.find(DimensionKind.BRANCH, sessions.values.map { it.branchId }.distinct())
        // 10a-2 (BR-SAL-022): the live return of each DEVUELTO receipt.
        val live =
            returnReads
                .views(returnReads.of(rows.filter { it.status == ReceiptStatus.DEVUELTO }.map { it.id }, liveOnly = true), permissions)
                .associate { (stored, view) -> stored.receiptId to view }
        val confirmations = confirmationReads.of(rows.filter { it.form == ReceiptForm.CHEQUE }.map { it.id })
        return rows.map { row ->
            val customer = customerMap.getValue(row.customerId)
            val account = if (row.bankAccountId != null && !namesBanks) null else ledger.getValue(row.debitAccountId)
            val entry = checkNotNull(entries[row.entryId]) { "a receipt's entry exists (a foreign key)" }
            ReceiptResponse(
                id = row.id,
                number = row.number,
                status = row.status,
                customer = ReceiptCustomerRef(customer.id, customer.code, customer.legalName, customer.nit, customer.status),
                receiptDate = row.receiptDate,
                currency = row.currency,
                form = row.form,
                bankAccount =
                    when {
                        row.bankAccountId == null -> null
                        !namesBanks -> ReceiptBankAccountRef.WITHHELD
                        else ->
                            banks.getValue(row.bankAccountId).let {
                                ReceiptBankAccountRef(it.id, it.name, it.bankName, it.accountNumber, it.active)
                            }
                    },
                // M1: a bank form's ledger account names the bank, so it is withheld with bankAccount; cash keeps the CASH account.
                debitAccount = account?.let { ReceiptAccountRef(it.id, it.code, it.name) },
                reference = row.reference,
                amount = row.amount,
                vatWithheld = row.vatWithheld,
                applicationCount = row.applicationCount,
                notes = row.notes,
                entry = ReceiptEntryRef(entry.id, entry.number, entry.status),
                reversal = entry.reversalId?.let { ReceiptReversalRef(it, checkNotNull(entry.reversalNumber)) },
                cashSession =
                    row.cashSessionId?.let { sessions.getValue(it) }?.let { s ->
                        val b = branches.getValue(s.branchId)
                        ReceiptCashSessionRef(s.id, s.number, ReceiptBranchRef(b.id, b.code, b.name))
                    },
                recordedBy = ReceiptPerson(row.createdBy, people[row.createdBy]),
                voidReason = row.voidReason,
                voidedAt = row.voidedAt,
                voidedBy = row.voidedBy?.let { ReceiptPerson(it, people[it]) },
                liveReturn = live[row.id],
                chequeConfirmation = confirmations[row.id],
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    companion object {
        const val ENTITY = "receipt"
        const val SERIES = "REC"
        const val ENTRY_TYPE = "IN"
        const val CUSTOMER_ID = "customerId"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val BRANCH_ID = "branchId"
        const val RECEIPT_DATE = "receiptDate"
        const val APPLICATIONS = "applications"
        const val SALE_ID = "saleId"
        const val CUSTOMER_NOTE_ID = "customerNoteId"
        const val SALE_NOTE_ID = "saleNoteId"
        const val VAT_WITHHELD = "vatWithheld"
        const val CERTIFICATE_DATE = "certificateDate"
        const val CURRENCY = "GTQ"
        private const val ROLE_CASH = "CASH"
        private const val ROLE_VAT_WITHHELD = "VAT_WITHHELD_RECEIVED"
        private const val WITHHOLDING_DESCRIPTION = "IVA retenido por el cliente"
        private const val CASH_DESCRIPTION = "Efectivo"
        private const val MAX_CONCEPT = 200
        private const val CUSTOMER_ACTIVE = "ACTIVO"
        private const val BASIS = 10_000L
        private const val HALF_BASIS = 5_000L

        private const val COLUMNS =
            "id, number, status, customer_id, receipt_date, form, bank_account_id, debit_account_id, reference, currency, amount, " +
                "vat_withheld, application_count, notes, entry_id, cash_session_id, void_reason, voided_at, voided_by, version, " +
                "created_at, created_by, updated_at, updated_by"
    }
}
