package com.bbacore.sales.rec

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.BookLineRef
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.partners.api.Customers
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.sales.sal.FelStatus
import com.bbacore.sales.sal.SalErrorCode
import com.bbacore.sales.sal.SalPermissions
import com.bbacore.sales.sal.SaleCollections
import com.bbacore.sales.sal.SaleCondition
import com.bbacore.sales.sal.SaleRefundPayables
import com.bbacore.sales.sal.SaleStatus
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.api.BankReconciliations
import com.bbacore.treasury.api.StatementPostings
import com.bbacore.treasury.api.lineAmountMismatch
import com.bbacore.treasury.api.lineOtherAccount
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-SAL-011 and UC-SAL-012 (increment 10a-2, BR-SAL-022): a cheque receipt the bank returned, and the void of that return. A return
 * posts its entry `EG` through `ledger.api.Postings` in its own transaction (ADR-0016), the receipt's entry mirrored; recorded from the
 * bank's debit line it is matched with that line and claims it through `treasury.api.StatementPostings` (BR-TRE-015, BR-TRE-016).
 * Plain SQL with a lock and a conditional update, as the receipts; the database keeps the same rules (migration `sal_receipt_return`).
 *
 * Lock order (UseCase-SAL.md, "The returned cheques", "Lock order", as built). A return: the receipt `FOR NO KEY UPDATE`, its sales in
 * id order `FOR NO KEY UPDATE`, the customer (`Customers.lock`), the receipt's bank account `FOR SHARE`, from a line the line read
 * without a lock then `StatementPostings.lockLine` (the bank account again `FOR SHARE`, the statement's previous `FOR SHARE`, the
 * statement `FOR NO KEY UPDATE`, the line `FOR UPDATE`), `Postings.post` (the accounts and values shared, the period shared, the `EG`
 * counter), `claimAndMatch`, the insert of the return and the receipt's update (the balance trigger under the customer's lock). Its
 * void: the receipt, its live return `FOR NO KEY UPDATE`, its sales in id order, the customer, `Postings.voidFor` (the period shared,
 * the `RV` counter, the entry `FOR NO KEY UPDATE`, `EntryVoidHolds`), `StatementPostings.release` (the claim's row, never the line),
 * the updates. Both take the receipt first, as its void does (UC-SAL-010), and the sales before the customer, as every receipt writer.
 */
@Service
internal class ReceiptReturnService(
    private val jdbc: JdbcClient,
    private val receipts: ReceiptService,
    private val customers: Customers,
    private val bankAccounts: BankAccounts,
    private val statementPostings: StatementPostings,
    private val postings: Postings,
    private val collections: SaleCollections,
    /** Since slice 15c: the cargos a receipt collected (BR-SAL-036). */
    private val noteRows: CustomerNoteRows,
    /** Since slice 15d stage 5: the debit notes a receipt collected, locked before the sales. */
    private val debitRows: DebitNoteRows,
    private val feeHolds: FeeNoteHolds,
    private val confirmationReads: ChequeConfirmationReads,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val refunds: SaleRefundPayables,
) {
    private class ReceiptRow(
        val id: UUID,
        val number: String,
        val status: ReceiptStatus,
        val customerId: UUID,
        val receiptDate: LocalDate,
        val form: ReceiptForm,
        val bankAccountId: UUID?,
        val debitAccountId: UUID,
        val reference: String?,
        val amount: Long,
        /** Slice 14f (BR-SAL-035): the IVA its applications withhold, on [vatWithheldAccountId]; 0 and null when none. */
        val vatWithheld: Long,
        val vatWithheldAccountId: UUID?,
        val entryId: UUID,
        val version: Long,
    )

    private class Application(
        val lineNo: Int,
        val saleId: UUID?,
        val noteId: UUID?,
        val debitId: UUID?,
        val amount: Long,
        val vatWithheld: Long,
    )

    private class SaleRow(
        val id: UUID,
        val number: String,
        val condition: SaleCondition,
        val status: SaleStatus,
        val felStatus: FelStatus,
        val total: Long,
    )

    private class LiveReturn(
        val id: UUID,
        val statementLineId: UUID?,
        val entryId: UUID,
        val createdBy: UUID,
        val version: Long,
    )

    /** UC-SAL-011 steps 3 to 7, in the transaction of the idempotent request. The step and flow numbers are the use case's. */
    @Transactional
    @Suppress("LongMethod")
    fun record(
        receiptId: UUID,
        expectedVersion: Long,
        command: ReturnCommand,
        session: CurrentSession,
    ): ReceiptResponse {
        // Step 3, E7: a statement line needs bank.read, then bank.reconcile, before any lock.
        if (command.statementLineId != null) {
            for (code in listOf(SalPermissions.BANK_READ, BANK_RECONCILE)) {
                if (code !in session.permissions) throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to code))
            }
        }
        // Step 4: the receipt FOR NO KEY UPDATE (E2), a cheque (E4), posted (E5), at the version the client read (E6).
        val receipt = lockReceipt(receiptId) ?: throw notFound()
        if (receipt.form != ReceiptForm.CHEQUE) {
            throw ApiException(SalErrorCode.SAL_RETURN_NOT_CHEQUE, mapOf("form" to receipt.form.name))
        }
        if (receipt.status != ReceiptStatus.CONTABILIZADO) {
            throw ApiException(SalErrorCode.SAL_RECEIPT_STATUS_INVALID, mapOf("status" to receipt.status.name))
        }
        if (receipt.version != expectedVersion) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to receipt.version))
        }
        // Step 4: its sales in id order, the customer, the receipt's bank account FOR SHARE (it has movements since the receipt).
        val applications = applications(receiptId)
        val debitNotes = debitRows.lock(applications.mapNotNull { it.debitId })
        val sales = lockSales(applications.mapNotNull { it.saleId })
        val notes = noteRows.lock(applications.mapNotNull { it.noteId })
        val customer = checkNotNull(customers.lock(receipt.customerId)) { "a receipt's customer exists (a foreign key)" }
        val bankAccountId = checkNotNull(receipt.bankAccountId) { "a cheque receipt names its bank account (receipt_form_bank_ck)" }
        bankAccounts.find(listOf(bankAccountId), forShare = true)

        // A1 step 3 (E8): the line, read first to tell another account's (OTHER_ACCOUNT), then held in treasury's order; the bank's
        // debit of the receipt's amount; the date a day of its window, not before the receipt.
        val held =
            command.statementLineId?.let { lineId ->
                val seen =
                    statementPostings.lines(listOf(lineId))[lineId]
                        ?: throw ApiException(
                            GenericErrorCode.VALIDATION_FAILED,
                            fieldErrors = listOf(FieldError(STATEMENT_LINE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                        )
                if (seen.bankAccountId != bankAccountId) throw lineOtherAccount(seen.id)
                statementPostings.lockLine(lineId)
            }
        if (held != null && held.amount != -receipt.amount) throw lineAmountMismatch(held.amount, receipt.amount, KIND)
        val date =
            if (held == null) {
                BusinessDate.today(clock)
            } else {
                // The window's end is today at the latest (BR-TRE-015, treasury's window; db-reviewer 2026-11-27, W1): a return dated
                // later would leave the aging at today short of the stored balance (C-005) until that day.
                val start = maxOf(held.windowStart, receipt.receiptDate)
                val end = held.windowEnd
                val chosen = command.date ?: start
                if (chosen.isBefore(start) || chosen.isAfter(end)) {
                    throw ApiException(
                        GenericErrorCode.VALIDATION_FAILED,
                        fieldErrors =
                            listOf(
                                FieldError(
                                    DATE,
                                    FieldErrorCode.OUT_OF_RANGE,
                                    mapOf("min" to start.toString(), "max" to end.toString()),
                                ),
                            ),
                    )
                }
                chosen
            }

        // Steps 5 and 6 (BR-SAL-022, BR-JRN-016): line 1 the credit of the amount on the account the receipt debited, with no
        // dimension; (14f) the credit of the IVA withheld on the receipt's withholding account, which frees it; then the debit of each
        // application, copying the receipt's credit line for it (its account and dimensions).
        val receiptLines = postings.lines(receipt.entryId).associateBy { it.lineNo }
        val cheque = receipt.reference.orEmpty()
        val shift = if (receipt.vatWithheld > 0) 2 else 1
        val debits =
            applications.map { application ->
                val credit =
                    receiptLines[application.lineNo + shift]?.takeIf { it.credit == application.amount && it.debit == 0L }
                        ?: error("a receipt's credit of application n follows its debits (receipt_entry_agrees)")
                PostingLine(
                    accountId = credit.accountId,
                    debit = credit.credit,
                    credit = 0,
                    description =
                        "Cheque devuelto, " +
                            when {
                                application.saleId != null -> "factura ${sales.getValue(application.saleId).number}"
                                application.debitId != null -> "nota de débito ${debitNotes.getValue(application.debitId).number}"
                                else -> "nota ${notes.getValue(checkNotNull(application.noteId)).number}"
                            },
                    branchId = credit.branchId,
                    costCenterId = credit.costCenterId,
                    businessLineId = credit.businessLineId,
                    projectId = credit.projectId,
                )
            }
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val document = DocumentRef(DocumentType.RECEIPT_RETURN, id)
        // Slice 13b: a return recorded from a statement line is matched with it in the line's month (BR-TRE-015), so it posts on its
        // own date or not at all; one recorded by hand posts late when its month is closed (BR-JRN-018, Postings.post).
        if (command.statementLineId != null) postings.checkPeriod(date)
        val entry =
            postings.post(
                PostingCommand(
                    document = document,
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = date,
                    concept = "Cheque devuelto ${receipt.number} · ${customer.legalName} · cheque $cheque".take(MAX_CONCEPT),
                    reference = receipt.number,
                    lines =
                        listOfNotNull(
                            PostingLine(
                                accountId = receipt.debitAccountId,
                                debit = 0,
                                credit = receipt.amount,
                                description = "Cheque $cheque devuelto",
                            ),
                            receipt.vatWithheldAccountId?.let {
                                PostingLine(
                                    accountId = it,
                                    debit = 0,
                                    credit = receipt.vatWithheld,
                                    description = "IVA retenido por el cliente, cheque devuelto",
                                )
                            },
                        ) + debits,
                    actor = session.userId,
                ),
            )
        // A1 step 3: the match of the line with the return's line 1, and the line's claim (BR-TRE-016).
        held?.let { statementPostings.claimAndMatch(it.id, document, entry.id, listOf(BookLineRef(entry.id, 1)), session.userId) }

        // Step 7: the return (its guard checks the receipt again), the receipt DEVUELTO (the balance trigger raises customer_balance).
        val tenant = TenantContext.require()
        jdbc
            .sql(
                "INSERT INTO receipt_return (id, tenant_id, receipt_id, return_date, amount, credit_account_id, reason, " +
                    "statement_line_id, entry_id, created_at, created_by, updated_at, updated_by) " +
                    "VALUES (:id, :tenant, :receipt, :date, :amount, :credit, :reason, :line, :entry, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", tenant)
            .param("receipt", receipt.id)
            .param("date", date)
            .param("amount", receipt.amount)
            .param("credit", receipt.debitAccountId)
            .param("reason", command.reason)
            .param("line", held?.id)
            .param("entry", entry.id)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        setStatus(receipt, ReceiptStatus.CONTABILIZADO, ReceiptStatus.DEVUELTO, now, session.userId)
        // BR-SAL-050, after the update that raises the customer's balance: what was owed back and no longer is returns to the sales'
        // balances, dated like the return's entry (the posting applies the same closed-month fallback).
        refunds.settle(applications.mapNotNull { it.saleId }, document, date, date, session.userId)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "receipt.return",
                entityType = ReceiptService.ENTITY,
                entityId = receipt.id,
                before = mapOf("number" to receipt.number, "status" to receipt.status.name),
                after =
                    linkedMapOf(
                        "number" to receipt.number,
                        "status" to ReceiptStatus.DEVUELTO.name,
                        "return" to id.toString(),
                        "customer" to customer.code,
                        "cheque" to receipt.reference,
                        "amount" to receipt.amount,
                        "vatWithheld" to receipt.vatWithheld,
                        "returnDate" to date.toString(),
                        "reason" to command.reason,
                        "entry" to entry.number,
                        "sales" to
                            applications.mapNotNull { a ->
                                a.saleId?.let { mapOf("sale" to sales.getValue(it).number, "amount" to a.amount) }
                            },
                        "customerNotes" to
                            applications.mapNotNull { a ->
                                a.noteId?.let { mapOf("note" to notes.getValue(it).number, "amount" to a.amount) }
                            },
                        "debitNotes" to
                            applications.mapNotNull { a ->
                                a.debitId?.let { mapOf("note" to debitNotes.getValue(it).number, "amount" to a.amount) }
                            },
                    ),
            ),
        )
        return receipts.detailOf(receipt.id, session.permissions)
    }

    /** UC-SAL-012 steps 4 and 5. The step and flow numbers are the use case's. */
    @Transactional
    fun void(
        receiptId: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): ReceiptResponse {
        // Step 4: the receipt (E2), returned (E4), at the version the client read (E5); its live return, not voided by its author (E6).
        val receipt = lockReceipt(receiptId) ?: throw notFound()
        if (receipt.status != ReceiptStatus.DEVUELTO) {
            throw ApiException(SalErrorCode.SAL_RECEIPT_STATUS_INVALID, mapOf("status" to receipt.status.name))
        }
        if (receipt.version != expectedVersion) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to receipt.version))
        }
        val live = lockLiveReturn(receiptId) ?: error("a DEVUELTO receipt has its live return (receipt_return_state_agrees)")
        refuseVoidByAuthor(DocumentType.RECEIPT_RETURN, live.createdBy, session.userId)
        feeHolds.refuseReturnVoid(live.id) // E13, BR-SAL-037: a live fee note names the return
        // Step 4: its sales in id order, each a live certified sale (E8) whose balance, read under its lock, takes its application
        // again (E7); then the customer.
        val applications = applications(receiptId)
        val debitNotes = debitRows.lock(applications.mapNotNull { it.debitId })
        val sales = lockSales(applications.mapNotNull { it.saleId })
        val notes = noteRows.lock(applications.mapNotNull { it.noteId })
        // Slice 15d stage 5 (BR-SAL-041): a debit note is collected again only while authorised and certified, and within its balance
        // (the database's receipt_check and sale_note_holds are the backstop).
        val debitCollected = debitRows.collected(debitNotes.keys)
        applications.forEach { application ->
            val debit = application.debitId?.let { debitNotes.getValue(it) } ?: return@forEach
            if (!debit.collectable) {
                throw ApiException(
                    SalErrorCode.SAL_SALE_NOT_COLLECTABLE,
                    mapOf(
                        "line" to application.lineNo,
                        "sale" to debit.number,
                        "status" to debit.status,
                        "felStatus" to debit.felStatus?.name,
                    ),
                )
            }
            val balance = debit.total - (debitCollected[debit.id] ?: 0)
            if (application.amount > balance) {
                throw ApiException(
                    SalErrorCode.SAL_RECEIPT_ABOVE_BALANCE,
                    mapOf("line" to application.lineNo, "note" to debit.number, "balance" to balance, "amount" to application.amount),
                )
            }
        }
        // Slice 15c: a cargo is collected again only while posted (the database's receipt_check is the backstop).
        applications.forEach { application ->
            val note = application.noteId?.let { notes.getValue(it) } ?: return@forEach
            if (!note.collectable) {
                throw ApiException(
                    SalErrorCode.SAL_CUSTOMER_NOTE_STATUS_INVALID,
                    mapOf("line" to application.lineNo, "note" to note.number, "status" to note.status.name),
                )
            }
        }
        applications.forEach { application ->
            val sale = application.saleId?.let { sales[it] } ?: return@forEach
            if (sale.status != SaleStatus.EMITIDA || sale.felStatus != FelStatus.CERTIFICADO) {
                throw ApiException(
                    SalErrorCode.SAL_SALE_NOT_COLLECTABLE,
                    mapOf(
                        "line" to application.lineNo,
                        "sale" to sale.number,
                        "status" to sale.status.name,
                        "felStatus" to sale.felStatus.name,
                    ),
                )
            }
        }
        val noteCollected = noteRows.collected(notes.keys)
        applications.forEach { application ->
            val note = application.noteId?.let { notes.getValue(it) } ?: return@forEach
            val balance = note.amount - (noteCollected[note.id] ?: 0)
            if (application.amount > balance) {
                throw ApiException(
                    SalErrorCode.SAL_RECEIPT_ABOVE_BALANCE,
                    mapOf("line" to application.lineNo, "note" to note.number, "balance" to balance, "amount" to application.amount),
                )
            }
        }
        // E7 (BR-SAL-050): a receipt counts again while the money received, the IVA withheld and the abonos stay within the sale's total,
        // and, when it withheld, while the credit notes, the IVA withheld and the abonos do: a credit note made meanwhile does not refuse
        // it, since what is above the open balance is owed to the customer again.
        val collected = collections.collected(sales.keys)
        val credited = collections.credited(sales.keys)
        val taken = collections.noteTaken(sales.keys, pending = false)
        applications.forEach { application ->
            val sale = application.saleId?.let { sales[it] } ?: return@forEach
            val money = sale.total - ((collected[sale.id] ?: 0) - (credited[sale.id] ?: 0))
            val withheldRoom =
                if (application.vatWithheld > 0) {
                    sale.total - (taken[sale.id] ?: 0) + application.amount - application.vatWithheld
                } else {
                    money
                }
            val balance = if (sale.condition == SaleCondition.CREDITO) maxOf(0, minOf(money, withheldRoom)) else 0
            if (application.amount > balance) {
                throw ApiException(
                    SalErrorCode.SAL_RECEIPT_ABOVE_BALANCE,
                    mapOf("line" to application.lineNo, "sale" to sale.number, "balance" to balance, "amount" to application.amount),
                )
            }
        }
        // Slice 14f (E12, BR-SAL-035): a withholding the return freed comes back only while no other live receipt withholds its sale,
        // read under the sales' locks (sale_receipts_hold is the backstop at commit).
        applications.filter { it.vatWithheld > 0 }.forEach { application ->
            val saleId = checkNotNull(application.saleId) { "a withholding is a sale's alone (BR-SAL-035)" }
            takenWithholding(saleId)?.let { (otherId, otherNumber) ->
                throw ApiException(
                    SalErrorCode.SAL_VAT_WITHHOLDING_TAKEN,
                    mapOf(
                        "line" to application.lineNo,
                        "sale" to sales.getValue(saleId).number,
                        "receiptId" to otherId,
                        "receipt" to otherNumber,
                    ),
                )
            }
        }
        checkNotNull(customers.lock(receipt.customerId)) { "a receipt's customer exists (a foreign key)" }

        // Step 5: the reversal (E9, E10), the line's claim released (BR-TRE-016; its match stays, A1), the updates.
        val document = DocumentRef(DocumentType.RECEIPT_RETURN, live.id)
        val voided = postings.voidFor(document, reason, session.userId)
        check(voided.size == 1 && voided.single().id == live.entryId) { "a registered return has exactly its one live entry" }
        if (live.statementLineId !=
            null
        ) {
            check(statementPostings.release(document, session.userId)) { "a return from a line holds its claim" }
        }
        // BR-SAL-053: the receipt's confirmation is cleared with the return's void (setStatus), so what it said goes to the audit.
        val confirmation = confirmationReads.of(listOf(receipt.id))[receipt.id]
        val now = clock.instant()
        val updated =
            jdbc
                .sql(
                    "UPDATE receipt_return SET status = 'ANULADA', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'REGISTRADA'",
                ).param("reason", reason)
                .param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", live.id)
                .param("version", live.version)
                .update()
        check(updated == 1) { "the return was locked, so the conditional update must find it" }
        // BR-SAL-050, before the receipt counts again: what becomes owed back once more is moved first, since the movement raises the
        // customer's balance and the receipt then lowers it.
        refunds.settle(
            sales.keys,
            document,
            now.atZone(BusinessDate.ZONE).toLocalDate(),
            voided.single().reversalDate,
            session.userId,
            arriving = applications.mapNotNull { a -> a.saleId?.let { it to a.amount } }.toMap(),
        )
        setStatus(receipt, ReceiptStatus.DEVUELTO, ReceiptStatus.CONTABILIZADO, now, session.userId)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "receipt.return_void",
                entityType = ReceiptService.ENTITY,
                entityId = receipt.id,
                before =
                    mapOf("number" to receipt.number, "status" to receipt.status.name, "entry" to voided.single().number) +
                        confirmation
                            ?.let {
                                mapOf(
                                    "fundsReleasedOn" to it.fundsReleasedOn.toString(),
                                    "confirmedBy" to it.confirmedBy.id.toString(),
                                    "confirmedAt" to it.confirmedAt.toString(),
                                )
                            }.orEmpty(),
                after =
                    linkedMapOf(
                        "number" to receipt.number,
                        "status" to ReceiptStatus.CONTABILIZADO.name,
                        "return" to live.id.toString(),
                        "reason" to reason,
                        "reversal" to voided.single().reversalNumber,
                    ),
            ),
        )
        return receipts.detailOf(receipt.id, session.permissions)
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /** Slice 14f: the live (`CONTABILIZADO`) receipt that withholds the IVA of [saleId], if any: its id and number. */
    private fun takenWithholding(saleId: UUID): Pair<UUID, String>? =
        jdbc
            .sql(
                "SELECT r.id, r.number FROM receipt_application x JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                    "WHERE x.tenant_id = :tenant AND x.sale_id = :sale AND x.vat_withheld > 0 AND r.status = 'CONTABILIZADO' " +
                    "ORDER BY r.id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("sale", saleId)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("number") }
            .optional()
            .orElse(null)

    /** The receipt's status [from] to [to], its version one higher, under the lock this transaction holds. */
    private fun setStatus(
        receipt: ReceiptRow,
        from: ReceiptStatus,
        to: ReceiptStatus,
        now: Instant,
        user: UUID,
    ) {
        // BR-SAL-053: a receipt that applies again after its return is voided is confirmed again (receipt_guard demands it).
        val unconfirm =
            if (to == ReceiptStatus.CONTABILIZADO) {
                "funds_released_on = NULL, funds_confirmed_at = NULL, funds_confirmed_by = NULL, "
            } else {
                ""
            }
        val updated =
            jdbc
                .sql(
                    "UPDATE receipt SET status = :to, ${unconfirm}updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = :from",
                ).param("to", to.name)
                .param("now", now.toSqlTimestamp())
                .param("user", user)
                .param("tenant", TenantContext.require())
                .param("id", receipt.id)
                .param("version", receipt.version)
                .param("from", from.name)
                .update()
        check(updated == 1) { "the receipt was locked, so the conditional update must find it" }
    }

    private fun lockReceipt(id: UUID): ReceiptRow? =
        jdbc
            .sql(
                "SELECT id, number, status, customer_id, receipt_date, form, bank_account_id, debit_account_id, reference, amount, " +
                    "vat_withheld, vat_withheld_account_id, entry_id, version FROM receipt WHERE tenant_id = :tenant AND id = :id " +
                    "FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                ReceiptRow(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    status = ReceiptStatus.valueOf(rs.getString("status")),
                    customerId = rs.getObject("customer_id", UUID::class.java),
                    receiptDate = rs.getObject("receipt_date", LocalDate::class.java),
                    form = ReceiptForm.valueOf(rs.getString("form")),
                    bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
                    debitAccountId = rs.getObject("debit_account_id", UUID::class.java),
                    reference = rs.getString("reference"),
                    amount = rs.getLong("amount"),
                    vatWithheld = rs.getLong("vat_withheld"),
                    vatWithheldAccountId = rs.getObject("vat_withheld_account_id", UUID::class.java),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    version = rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    /** The receipt's live return `FOR NO KEY UPDATE` (`receipt_return_live_key`). */
    private fun lockLiveReturn(receiptId: UUID): LiveReturn? =
        jdbc
            .sql(
                "SELECT id, statement_line_id, entry_id, created_by, version FROM receipt_return " +
                    "WHERE tenant_id = :tenant AND receipt_id = :receipt AND status = 'REGISTRADA' FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("receipt", receiptId)
            .query { rs, _ ->
                LiveReturn(
                    id = rs.getObject("id", UUID::class.java),
                    statementLineId = rs.getObject("statement_line_id", UUID::class.java),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    createdBy = rs.getObject("created_by", UUID::class.java),
                    version = rs.getLong("version"),
                )
            }.optional()
            .orElse(null)

    private fun applications(receiptId: UUID): List<Application> =
        jdbc
            .sql(
                "SELECT line_no, sale_id, customer_note_id, sale_note_id, amount, vat_withheld FROM receipt_application " +
                    "WHERE tenant_id = :tenant AND receipt_id = :receipt ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("receipt", receiptId)
            .query { rs, _ ->
                Application(
                    rs.getInt("line_no"),
                    rs.getObject("sale_id", UUID::class.java),
                    rs.getObject("customer_note_id", UUID::class.java),
                    rs.getObject("sale_note_id", UUID::class.java),
                    rs.getLong("amount"),
                    rs.getLong("vat_withheld"),
                )
            }.list()

    /** The sales [ids], locked `FOR NO KEY UPDATE` in id order (every receipt writer's order). */
    private fun lockSales(ids: Collection<UUID>): Map<UUID, SaleRow> =
        jdbc
            .sql(
                "SELECT id, number, condition, status, fel_status, total FROM sale WHERE tenant_id = :tenant AND id = ANY(:ids) " +
                    "ORDER BY id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ ->
                SaleRow(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    condition = SaleCondition.valueOf(rs.getString("condition")),
                    status = SaleStatus.valueOf(rs.getString("status")),
                    felStatus = FelStatus.valueOf(rs.getString("fel_status")),
                    total = rs.getLong("total"),
                )
            }.list()
            .associateBy { it.id }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val ENTRY_TYPE = "EG"
        const val BANK_RECONCILE = "bank.reconcile"
        const val STATEMENT_LINE_ID = "statementLineId"
        const val DATE = "date"
        const val KIND = "RECEIPT_RETURN"
        private const val MAX_CONCEPT = 200
    }
}

/**
 * The returns of receipts as their answers show them (UC-SAL-007, UC-SAL-008, the writes): the live one of a page's `DEVUELTO`
 * receipts, every one of a single receipt. The statement line is named only for `bank.read` (TC-SAL-011-16); the reconciliation
 * of each return's entry is read through `treasury.api.BankReconciliations`. Joins the caller's transaction; reads without a lock.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class ReceiptReturnReads(
    private val jdbc: JdbcClient,
    private val postings: Postings,
    private val statementPostings: StatementPostings,
    private val reconciliations: BankReconciliations,
    private val actors: ActorDirectory,
) {
    internal class Row(
        val id: UUID,
        val receiptId: UUID,
        val returnDate: LocalDate,
        val reason: String,
        val statementLineId: UUID?,
        val status: ReceiptReturnStatus,
        val entryId: UUID,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        val createdAt: Instant,
        val createdBy: UUID,
    )

    /** The returns of [receiptIds], newest first within each receipt; with [liveOnly] the `REGISTRADA` one of each only. */
    fun of(
        receiptIds: Collection<UUID>,
        liveOnly: Boolean,
    ): List<Row> {
        if (receiptIds.isEmpty()) return emptyList()
        return jdbc
            .sql(
                "SELECT id, receipt_id, return_date, reason, statement_line_id, status, entry_id, void_reason, voided_at, voided_by, " +
                    "created_at, created_by FROM receipt_return WHERE tenant_id = :tenant AND receipt_id = ANY(:ids)" +
                    (if (liveOnly) " AND status = 'REGISTRADA'" else "") + " ORDER BY receipt_id, created_at DESC, id DESC",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *receiptIds.distinct().toTypedArray()))
            .query { rs, _ ->
                Row(
                    id = rs.getObject("id", UUID::class.java),
                    receiptId = rs.getObject("receipt_id", UUID::class.java),
                    returnDate = rs.getObject("return_date", LocalDate::class.java),
                    reason = rs.getString("reason"),
                    statementLineId = rs.getObject("statement_line_id", UUID::class.java),
                    status = ReceiptReturnStatus.valueOf(rs.getString("status")),
                    entryId = rs.getObject("entry_id", UUID::class.java),
                    voidReason = rs.getString("void_reason"),
                    voidedAt = rs.instantOrNull("voided_at"),
                    voidedBy = rs.getObject("voided_by", UUID::class.java),
                    createdAt = checkNotNull(rs.instantOrNull("created_at")),
                    createdBy = rs.getObject("created_by", UUID::class.java),
                )
            }.list()
    }

    /** The answers of [rows], in their order, with what they name read in one call per kind. */
    fun views(
        rows: List<Row>,
        permissions: Set<String>,
    ): List<Pair<Row, ReceiptReturnView>> {
        if (rows.isEmpty()) return emptyList()
        val namesLines = SalPermissions.BANK_READ in permissions
        val entries = postings.states(rows.map { it.entryId })
        val matches = reconciliations.matches(rows.map { it.entryId })
        val lines = if (namesLines) statementPostings.lines(rows.mapNotNull { it.statementLineId }) else emptyMap()
        val people = actors.namesOf((rows.map { it.createdBy } + rows.mapNotNull { it.voidedBy }).toSet())
        return rows.map { row ->
            val entry = checkNotNull(entries[row.entryId]) { "a return's entry exists (a foreign key)" }
            row to
                ReceiptReturnView(
                    id = row.id,
                    returnDate = row.returnDate,
                    reason = row.reason,
                    status = row.status,
                    entry = ReceiptEntryRef(entry.id, entry.number, entry.status),
                    reversal = entry.reversalId?.let { ReceiptReversalRef(it, checkNotNull(entry.reversalNumber)) },
                    statementLine =
                        when {
                            row.statementLineId == null -> null
                            !namesLines -> ReceiptReturnLineRef.WITHHELD
                            else -> lines.getValue(row.statementLineId).let { ReceiptReturnLineRef(it.statementId, it.year, it.month) }
                        },
                    reconciliation = matches[row.entryId]?.let { ReceiptReturnReconciliationRef(it.year, it.month, it.statementStatus) },
                    recordedBy = ReceiptPerson(row.createdBy, people[row.createdBy]),
                    createdAt = row.createdAt,
                    voidReason = row.voidReason,
                    voidedAt = row.voidedAt,
                    voidedBy = row.voidedBy?.let { ReceiptPerson(it, people[it]) },
                )
        }
    }
}
