package com.bbacore.sales.sal

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.barredFor
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.auth.api.CoSignUse
import com.bbacore.auth.api.CoSignatureRefused
import com.bbacore.auth.api.CoSignatures
import com.bbacore.inventory.api.StockDocument
import com.bbacore.inventory.api.StockDocumentType
import com.bbacore.inventory.api.StockEntries
import com.bbacore.inventory.api.StockReturnLine
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostedLine
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.ledger.api.voidByAuthor
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.partners.api.CustomerTerms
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
import com.bbacore.tax.api.SalesParameters
import com.bbacore.treasury.api.BankAccountRef
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.api.BankReferences
import com.bbacore.treasury.api.VoucherKind
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigInteger
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * UC-SAL-034..041 (slice 15d stage 2, BR-SAL-002, BR-SAL-038, BR-SAL-040, BR-SAL-043, BR-SAL-044): a sale's fiscal credit note, a
 * credit (NCV, DTE NCRE) refunded to the sale's balance (`SALDO`, a credit sale: what was already paid over is owed to the customer,
 * BR-SAL-050). Requested by one person (`sale_note.create`),
 * authorised by another (`sale_note.authorize`), who posts it through `ledger.api.Postings` (type `VE`, origin `SALES`, document
 * `SALE_NOTE`, ADR-0016), and then certified by the certifier ([SaleNoteFel], ADR-0018); rejected, withdrawn by its requester, or
 * cancelled until the end of its month by a holder of `sale.void` who is neither its requester nor its authoriser (BR-APR-007).
 * Plain SQL with a lock and a conditional update, as 15c's customer notes; the database keeps the same rules (migration `sal_sale_note`).
 *
 * Lock order (UseCase-SAL.md, "The sale notes"). Request: the sale `FOR NO KEY UPDATE`, the `NCV` counter, the round, the insert.
 * Authorise: the note, the sale, the customer, the round's decision, the accounts, `Postings.post`. Void's request: the note, the
 * sale, `Postings.checkVoid`. The certifier's answer ([SaleNoteFelRecorder]): the note, the sale, the customer, `Postings.voidFor`.
 * A receipt locks the sale then the customer, so the note takes them in the same order.
 *
 * Stage 2 builds the refund to the sale's balance and credits on services (and amounts on goods lines that return no stock); returned
 * goods (`DEVOLUCION` of a `PRODUCTO` line, and a total annulment of a sale with goods) come with stage 3.
 */
@Service
internal class SaleNoteService(
    private val jdbc: JdbcClient,
    private val reads: SaleReads,
    private val collections: SaleCollections,
    private val approvals: Approvals,
    private val numbers: NumberSequences,
    private val postings: Postings,
    private val systemAccounts: SystemAccounts,
    private val stock: StockEntries,
    private val customers: Customers,
    private val cashSessions: CashSessions,
    private val bankAccounts: BankAccounts,
    private val bankReferences: BankReferences,
    private val coSignatures: CoSignatures,
    private val parameters: SalesParameters,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val refunds: SaleRefundPayables,
) {
    internal class Row(
        val id: UUID,
        val number: String,
        val type: SaleNoteType,
        val status: SaleNoteStatus,
        val saleId: UUID,
        val customerId: UUID,
        val receiverNit: String,
        val receiverIdKind: String,
        val receiverName: String,
        val reasonKind: SaleNoteReason,
        val reason: String,
        val noteDate: LocalDate,
        val branchId: UUID,
        val costCenterId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
        val base: Long,
        val vat: Long,
        val total: Long,
        val refundForm: SaleNoteRefund,
        /** BR-SAL-050: what the authorised note credited to the payable, and the account; 0 and null before, and for a debit note. */
        val refundPayableAmount: Long,
        val refundPayableAccountId: UUID?,
        /** Slice 15d stage 5 (BR-SAL-041): a debit note's due date; null on a credit note. */
        val dueDate: LocalDate?,
        val cashSessionId: UUID?,
        val bankAccountId: UUID?,
        val reference: String?,
        val coSignatureId: UUID?,
        val roundId: UUID,
        val authorisedBy: UUID?,
        val authorisedAt: Instant?,
        val entryId: UUID?,
        val felStatus: FelStatus?,
        val felUuid: UUID?,
        val felSeries: String?,
        val felNumber: String?,
        val felCertifiedAt: Instant?,
        val bookDate: LocalDate?,
        val felRejectCode: String?,
        val stockKept: Boolean,
        val felCancelRefusalCode: String?,
        val felCancelledAt: Instant?,
        val rejectionReason: String?,
        val voidReason: String?,
        val voidRequestedBy: UUID?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    /** What a sale line carries now: its net (base plus IVA), and the credit the live notes (pending or authorised) took from it. */
    private class LineRoom(
        val lineNo: Int,
        val productKind: String,
        val net: Long,
        val taken: Long,
        /** Thousandths the line sold, and the goods the live notes (pending or authorised) already take back (BR-SAL-039). */
        val quantity: Long,
        val returned: Long,
    ) {
        val available: Long get() = net - taken
        val remaining: Long get() = quantity - returned
    }

    // ---- UC-SAL-034, UC-SAL-035 ---------------------------------------------------------------------------------------------------

    /** UC-SAL-034. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: SaleNoteFilter,
        session: CurrentSession,
    ): ListResponse<SaleNoteResponse> {
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        if (filter.types.isNotEmpty()) {
            conditions += "type = ANY(:types)"
            params["types"] =
                SqlArrayValue(
                    "text",
                    *filter.types
                        .distinct()
                        .map { it.name }
                        .toTypedArray(),
                )
        }
        val statuses = filter.statuses.distinct()
        when (statuses.size) {
            0 -> Unit
            // A literal, so the pending tray reads sale_note_pending_idx (a partial index needs its condition in the text).
            1 ->
                conditions +=
                    if (statuses.single() == SaleNoteStatus.PENDIENTE) {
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
        filter.saleId?.let {
            conditions += "sale_id = :sale"
            params["sale"] = it
        }
        filter.customerId?.let {
            conditions += "customer_id = :customer"
            params["customer"] = it
        }
        filter.branchId?.let {
            conditions += "branch_id = :branch"
            params["branch"] = it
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
                    "total" -> "total$direction"
                    else -> error("not a sortable field: ${key.field}")
                }
            } + ", id" + if (descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM sale_note WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        val page = rows.take(request.size)
        return ListResponse(responses(page, session), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-SAL-035. */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): SaleNoteResponse = responses(listOf(find(id, lock = false) ?: throw notFound()), session).single()

    // ---- UC-SAL-036 ---------------------------------------------------------------------------------------------------------------

    /** UC-SAL-036. Runs in the transaction of the idempotent request. The step and flow numbers are the use case's. */
    @Transactional
    fun requestCredit(
        command: SaleNoteCommand,
        session: CurrentSession,
    ): SaleNoteResponse {
        // Step 3: the sale, locked (E2, E4): the sums that follow are exact under it.
        val sale =
            reads.find(command.saleId, lock = true)
                ?: throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(SALE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
        notAllowed(sale)?.let { throw ApiException(SalErrorCode.SAL_SALE_NOTE_NOT_ALLOWED, mapOf("reason" to it)) } // E4
        // E3 (V344:R-74, BR-SAL-002): no note to the consumer final. Read unlocked: the flag never changes (the customer's guard), and
        // the till's refund takes the customer's lock below, which a shared lock here would have to be upgraded to.
        if (customers.find(listOf(sale.customerId)).getValue(sale.customerId).finalConsumer) throw finalConsumerRefused()
        // UC-SAL-036 A3 (BR-SAL-033): a customer's advance takes a credit for an error or a discount, in cash or to a bank account; it has
        // no goods to return and an unapplied advance is voided whole, so no devolution and no annulment.
        val advance = sale.kind == SaleKind.ANTICIPO
        if (advance && command.reasonKind !in ADVANCE_REASONS) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError("reasonKind", FieldErrorCode.NOT_ALLOWED_VALUE)),
            )
        }
        // E5: not before the sale, and BR-TAX-003's 60 days from it.
        if (command.noteDate.isBefore(sale.saleDate)) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(NOTE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to sale.saleDate.toString()))),
            )
        }
        val deadline = sale.saleDate.plusDays(WINDOW_DAYS)
        if (command.noteDate.isAfter(deadline)) {
            throw ApiException(SalErrorCode.SAL_SALE_NOTE_WINDOW_CLOSED, mapOf("deadline" to deadline.toString()))
        }
        // E8 (BR-SAL-040): a credit sale refunds to its balance (SALDO); a cash sale refunds in cash at the till (EFECTIVO, authorised
        // at once by a supervisor's co-signature) or to a bank account (BANCO); never the other way round.
        val form = command.refundForm
        if (form == SaleNoteRefund.SALDO) {
            if (sale.condition != SaleCondition.CREDITO) {
                throw ApiException(SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED, mapOf("reason" to "NOT_CREDIT"))
            }
            if (command.bankAccountId != null || command.reference != null || command.coSignatureId != null) {
                throw ApiException(SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED, mapOf("reason" to "FORM_FIELDS"))
            }
        } else if (sale.condition != SaleCondition.CONTADO) {
            throw ApiException(SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED, mapOf("reason" to "NOT_PAID"))
        }
        // Lock order (UseCase-POS.md): the customer before the cash session, as a sale issued in Caja takes them.
        if (form == SaleNoteRefund.EFECTIVO) customers.lock(sale.customerId)
        val refund = refundSource(command, sale, session)
        val rooms = rooms(sale.id).associateBy { it.lineNo }
        val annulment = command.reasonKind == SaleNoteReason.ANULACION
        val chosen: List<SaleNoteLineCommand> =
            if (annulment) {
                // A2 (E7): the whole open total takes no lines; each line's rest is credited, and each goods line's rest comes back.
                if (command.lines.isNotEmpty()) {
                    throw ApiException(
                        SalErrorCode.SAL_SALE_NOTE_ANNULMENT_TOTAL,
                        mapOf("open" to rooms.values.sumOf { it.available }),
                    )
                }
                // A goods line whose money and units are not both left cannot be annulled whole (BR-SAL-039, BR-SAL-044).
                if (rooms.values.any { it.productKind == SaleService.PRODUCT && (it.available > 0) != (it.remaining > 0) }) {
                    throw ApiException(SalErrorCode.SAL_SALE_NOTE_ANNULMENT_TOTAL, mapOf("open" to rooms.values.sumOf { it.available }))
                }
                rooms.values
                    .filter { it.available > 0 }
                    .map { SaleNoteLineCommand(it.lineNo, it.available, if (it.productKind == SaleService.PRODUCT) it.remaining else 0) }
            } else {
                command.lines
            }
        if (chosen.isEmpty()) {
            throw ApiException(SalErrorCode.SAL_SALE_NOTE_ABOVE_SALE, mapOf("available" to 0))
        }
        val errors = mutableListOf<FieldError>()
        chosen.forEachIndexed { index, line ->
            val room = rooms[line.saleLineNo]
            if (room == null) {
                errors += FieldError("$LINES[$index].$SALE_LINE_NO", FieldErrorCode.REFERENCE_NOT_FOUND)
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        // Stage 3 (BR-SAL-039): a goods line under a return takes back its quantity and credits that share of its net, half up (the
        // line's rest when it takes back every unit left); under an annulment the rest of both; every other line takes back no goods
        // and credits the amount asked.
        val priced =
            chosen.mapIndexed { index, line ->
                val room = rooms.getValue(line.saleLineNo)
                val goods = room.productKind == SaleService.PRODUCT && command.reasonKind in GOODS_REASONS
                val at = "$LINES[$index]"
                if (goods && !annulment && line.quantityReturned <= 0) {
                    throw ApiException(
                        GenericErrorCode.VALIDATION_FAILED,
                        fieldErrors = listOf(FieldError("$at.$QUANTITY_RETURNED", FieldErrorCode.REQUIRED)),
                    )
                }
                if (!goods && line.quantityReturned > 0) {
                    throw ApiException(
                        GenericErrorCode.VALIDATION_FAILED,
                        fieldErrors = listOf(FieldError("$at.$QUANTITY_RETURNED", FieldErrorCode.NOT_ALLOWED_VALUE)),
                    )
                }
                if (goods && line.quantityReturned > room.remaining) { // E9, BR-SAL-039
                    throw ApiException(
                        SalErrorCode.SAL_SALE_NOTE_RETURN_ABOVE_SOLD,
                        mapOf("line" to line.saleLineNo, "available" to room.remaining, "index" to index),
                    )
                }
                val amount =
                    if (goods && !annulment) {
                        if (line.quantityReturned ==
                            room.remaining
                        ) {
                            room.available
                        } else {
                            shareOf(room.net, line.quantityReturned, room.quantity)
                        }
                    } else {
                        line.amount
                            ?: throw ApiException(
                                GenericErrorCode.VALIDATION_FAILED,
                                fieldErrors = listOf(FieldError("$at.$AMOUNT", FieldErrorCode.REQUIRED)),
                            )
                    }
                if (amount < 1 || amount > room.available) { // E6, BR-SAL-044
                    throw ApiException(
                        SalErrorCode.SAL_SALE_NOTE_ABOVE_SALE,
                        mapOf("line" to line.saleLineNo, "available" to room.available, "index" to index),
                    )
                }
                val base = splitBase(amount, sale.vatExempt, sale.vatRateBp)
                Priced(line.saleLineNo, amount, base, amount - base, line.quantityReturned)
            }
        val total = priced.sumOf { it.amount }
        // E8: a cash refund is at most the cash the sale brought in, less the cash earlier notes gave back (BR-SAL-040), read under the
        // sale's lock and proved again by the database (`sale_note_caps`).
        if (form == SaleNoteRefund.EFECTIVO) {
            val rest = refund.cashIn - cashRefunded(sale.id)
            if (total > rest) {
                throw ApiException(
                    SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED,
                    mapOf(
                        "reason" to "ABOVE_CASH",
                        "available" to maxOf(rest, 0),
                    ),
                )
            }
        }
        // UC-SAL-036 A3: the credit is at most what the advance still holds after its live applications (the lines' rooms already take the
        // pending and authorised notes), read under the advance's lock and proved again by the database (`sale_advance_holds`).
        if (advance) {
            val open = rooms.values.sumOf { it.available } - advanceApplied(sale.id)
            if (total > open) {
                throw ApiException(
                    SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED,
                    mapOf("reason" to "ABOVE_BALANCE", "available" to maxOf(open, 0)),
                )
            }
        }
        val base = priced.sumOf { it.base }
        val vat = priced.sumOf { it.vat }
        // E8 (BR-SAL-050): a paid sale takes a note too, the rest becoming owed to the customer; the cap leaves out what was never money
        // received: the live and pending notes, the IVA withheld and the abonos stay within the total.
        if (form == SaleNoteRefund.SALDO) {
            val available = sale.total - (collections.noteTaken(listOf(sale.id), pending = true)[sale.id] ?: 0)
            if (total > available) throw aboveBalance(available)
        }
        val now = clock.instant()
        val id = UuidV7.generate(now)
        // Step 6 (V344 T-REF, BR-TRE-018): a bank refund's reference is claimed once per bank account, after the sale's and the bank
        // account's locks and before the number; `TRE_REFERENCE_DUPLICATE` when another live document holds it.
        if (form == SaleNoteRefund.BANCO) {
            bankReferences.claim(
                checkNotNull(refund.bankAccountId),
                VoucherKind.TRANSFERENCIA,
                checkNotNull(refund.reference),
                DocumentRef(DocumentType.SALE_NOTE, id),
                session.userId,
            )
        }
        // Then the number, the round, the note, its lines, the audit event.
        val number = numbers.next(SERIES, command.noteDate.year)
        val round = approvals.submit(Subject(SubjectType.SALE_NOTE, id), session.userId)
        // BR-SAL-042: the till's proof, consumed for this note, bound to its sale, form and total.
        val cosigner: UUID? =
            if (form == SaleNoteRefund.EFECTIVO) {
                consumeCoSignature(checkNotNull(command.coSignatureId), id, sale.id, form, total, session)
            } else {
                null
            }
        val dims = sale.dimensions
        jdbc
            .sql(
                "INSERT INTO sale_note (id, tenant_id, number, type, sale_id, customer_id, receiver_nit, " +
                    "receiver_id_kind, receiver_name, reason_kind, reason, note_date, branch_id, cost_center_id, business_line_id, " +
                    "project_id, base, vat, total, " +
                    "refund_form, cash_session_id, bank_account_id, reference, co_signature_id, line_count, current_round_id, " +
                    "created_at, created_by, " +
                    "updated_at, updated_by) " +
                    "VALUES (:id, :tenant, :number, 'NCV', :sale, :customer, :nit, :idKind, :name, :reasonKind, :reason, :date, :branch, " +
                    ":costCenter, :businessLine, :project, :base, :vat, :total, :form, :cashSession, :bank, :reference, :coSignature, " +
                    ":count, :round, " +
                    ":now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to TenantContext.require(),
                    "number" to number,
                    "sale" to sale.id,
                    "customer" to sale.customerId,
                    "nit" to sale.receiverNit,
                    "idKind" to sale.receiverIdKind,
                    "name" to sale.receiverName,
                    "reasonKind" to command.reasonKind.name,
                    "reason" to command.reason,
                    "date" to command.noteDate,
                    "branch" to dims[DimensionKind.BRANCH],
                    "costCenter" to dims[DimensionKind.COST_CENTER],
                    "businessLine" to dims[DimensionKind.BUSINESS_LINE],
                    "project" to dims[DimensionKind.PROJECT],
                    "base" to base,
                    "vat" to vat,
                    "total" to total,
                    "form" to form.name,
                    "cashSession" to refund.cashSessionId,
                    "bank" to refund.bankAccountId,
                    "reference" to refund.reference,
                    "coSignature" to command.coSignatureId,
                    "count" to priced.size,
                    "round" to round.id,
                    "now" to now.toSqlTimestamp(),
                    "user" to session.userId,
                ),
            ).update()
        priced.forEachIndexed { index, line ->
            jdbc
                .sql(
                    "INSERT INTO sale_note_line (tenant_id, note_id, line_no, sale_id, sale_line_no, " +
                        "quantity_returned, amount, base, vat) " +
                        "VALUES (:tenant, :note, :lineNo, :sale, :saleLine, :quantity, :amount, :base, :vat)",
                ).param("tenant", TenantContext.require())
                .param("note", id)
                .param("lineNo", index + 1)
                .param("sale", sale.id)
                .param("saleLine", line.saleLineNo)
                .param("quantity", line.quantityReturned)
                .param("amount", line.amount)
                .param("base", line.base)
                .param("vat", line.vat)
                .update()
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sale_note.request",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "status" to SaleNoteStatus.PENDIENTE.name,
                        "type" to SaleNoteType.NCV.name,
                        "sale" to sale.number,
                        "reasonKind" to command.reasonKind.name,
                        "noteDate" to command.noteDate.toString(),
                        "total" to total,
                        "refundForm" to form.name,
                        "reference" to refund.reference,
                        "lines" to
                            priced.map {
                                mapOf("saleLine" to it.saleLineNo, "amount" to it.amount, "quantityReturned" to it.quantityReturned)
                            },
                        "reason" to command.reason,
                    ),
            ),
        )
        // BR-SAL-042 (UC-SAL-036 A1): at the till the co-signer's approval authorises the note at once, in this transaction.
        if (cosigner != null) {
            val row = checkNotNull(find(id, lock = true)) { "the note was just written" }
            decide(row, session.copy(userId = cosigner), command.coSignatureId)
        }
        return get(id, session)
    }

    /**
     * UC-SAL-037 (slice 15d stage 5, BR-SAL-041): a debit note raises what a customer owes on a certified sale. Requested by one person
     * and authorised by another like a credit note; a receivable document due on its date plus its customer's credit days. Locks: the
     * sale, then the customer shared (the request changes none of its figures), the `NDV` counter, the round, the insert.
     */
    @Transactional
    fun requestDebit(
        command: SaleDebitCommand,
        session: CurrentSession,
    ): SaleNoteResponse {
        val sale =
            reads.find(command.saleId, lock = true)
                ?: throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(SALE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
        notAllowed(sale, debit = true)?.let { throw ApiException(SalErrorCode.SAL_SALE_NOTE_NOT_ALLOWED, mapOf("reason" to it)) } // E3
        val customer = checkNotNull(customers.share(sale.customerId)) { "a sale's customer exists (a foreign key)" }
        if (customer.finalConsumer) throw finalConsumerRefused() // E3 (BR-CLI-007): never the consumer final's
        if (command.noteDate.isBefore(sale.saleDate)) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = listOf(FieldError(NOTE_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to sale.saleDate.toString()))),
            )
        }
        val deadline = sale.saleDate.plusDays(WINDOW_DAYS)
        if (command.noteDate.isAfter(deadline)) {
            throw ApiException(SalErrorCode.SAL_SALE_NOTE_WINDOW_CLOSED, mapOf("deadline" to deadline.toString()))
        }
        // Each line is a line of the sale that carries a credit (its entry credited a sales account for it, BR-SAL-041).
        val rooms = reads.lines(sale.id).associateBy { it.lineNo }
        val errors = mutableListOf<FieldError>()
        command.lines.forEachIndexed { index, line ->
            val room = rooms[line.saleLineNo]
            when {
                room == null -> errors += FieldError("$LINES[$index].$SALE_LINE_NO", FieldErrorCode.REFERENCE_NOT_FOUND)
                room.base + room.advanceBase <= 0 ->
                    errors +=
                        FieldError("$LINES[$index].$SALE_LINE_NO", FieldErrorCode.REFERENCE_NOT_ALLOWED)
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        val priced =
            command.lines.map { line ->
                val amount = checkNotNull(line.amount)
                val base = splitBase(amount, sale.vatExempt, sale.vatRateBp)
                Priced(line.saleLineNo, amount, base, amount - base, 0)
            }
        val total = priced.sumOf { it.amount }
        val base = priced.sumOf { it.base }
        val vat = priced.sumOf { it.vat }
        val due = command.noteDate.plusDays(customer.creditDays.toLong())
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val number = numbers.next(DEBIT_SERIES, command.noteDate.year)
        val round = approvals.submit(Subject(SubjectType.SALE_NOTE, id), session.userId)
        val dims = sale.dimensions
        jdbc
            .sql(
                "INSERT INTO sale_note (id, tenant_id, number, type, sale_id, customer_id, receiver_nit, " +
                    "receiver_id_kind, receiver_name, reason_kind, reason, note_date, branch_id, cost_center_id, business_line_id, " +
                    "project_id, base, vat, total, refund_form, due_date, line_count, current_round_id, " +
                    "created_at, created_by, updated_at, updated_by) " +
                    "VALUES (:id, :tenant, :number, 'NDV', :sale, :customer, :nit, :idKind, :name, :reasonKind, :reason, :date, :branch, " +
                    ":costCenter, :businessLine, :project, :base, :vat, :total, 'NINGUNO', :due, :count, :round, " +
                    ":now, :user, :now, :user)",
            ).params(
                mapOf(
                    "id" to id,
                    "tenant" to TenantContext.require(),
                    "number" to number,
                    "sale" to sale.id,
                    "customer" to sale.customerId,
                    "nit" to sale.receiverNit,
                    "idKind" to sale.receiverIdKind,
                    "name" to sale.receiverName,
                    "reasonKind" to command.reasonKind.name,
                    "reason" to command.reason,
                    "date" to command.noteDate,
                    "branch" to dims[DimensionKind.BRANCH],
                    "costCenter" to dims[DimensionKind.COST_CENTER],
                    "businessLine" to dims[DimensionKind.BUSINESS_LINE],
                    "project" to dims[DimensionKind.PROJECT],
                    "base" to base,
                    "vat" to vat,
                    "total" to total,
                    "due" to due,
                    "count" to priced.size,
                    "round" to round.id,
                    "now" to now.toSqlTimestamp(),
                    "user" to session.userId,
                ),
            ).update()
        priced.forEachIndexed { index, line ->
            jdbc
                .sql(
                    "INSERT INTO sale_note_line (tenant_id, note_id, line_no, sale_id, sale_line_no, " +
                        "quantity_returned, amount, base, vat) " +
                        "VALUES (:tenant, :note, :lineNo, :sale, :saleLine, 0, :amount, :base, :vat)",
                ).param("tenant", TenantContext.require())
                .param("note", id)
                .param("lineNo", index + 1)
                .param("sale", sale.id)
                .param("saleLine", line.saleLineNo)
                .param("amount", line.amount)
                .param("base", line.base)
                .param("vat", line.vat)
                .update()
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sale_note.request",
                entityType = ENTITY,
                entityId = id,
                after =
                    mapOf(
                        "number" to number,
                        "status" to SaleNoteStatus.PENDIENTE.name,
                        "type" to SaleNoteType.NDV.name,
                        "sale" to sale.number,
                        "reasonKind" to command.reasonKind.name,
                        "noteDate" to command.noteDate.toString(),
                        "dueDate" to due.toString(),
                        "total" to total,
                        "lines" to priced.map { mapOf("saleLine" to it.saleLineNo, "amount" to it.amount) },
                        "reason" to command.reason,
                    ),
            ),
        )
        return get(id, session)
    }

    /**
     * The authorisation of a debit note (UC-SAL-038 A1): the sale, the customer and the round are locked and decided by [decide]. The
     * entry debits the total to the customer's receivables account (its own, else the RECEIVABLES role's), credits each line's base
     * to the account and dimensions of the sale's own credit line for that sale line, and the IVA to the IVA debit account. No stock,
     * no cost entry, no returns account (BR-SAL-041). The database proves each line (`sale_note_debit_agrees`).
     */
    private fun decideDebit(
        row: Row,
        sale: SaleRow,
        customer: CustomerTerms,
        session: CurrentSession,
    ): SaleNoteResponse {
        val receivable =
            customer.receivablesAccountId
                ?: systemAccounts.accountFor(ROLE_RECEIVABLES)
                ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_RECEIVABLES))
        val vatAccount =
            if (row.vat > 0) {
                systemAccounts.accountFor(ROLE_VAT_DEBIT)
                    ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_VAT_DEBIT))
            } else {
                null
            }
        val now = clock.instant()
        // The sale's entry: its debit lines first, then one credit per sale line with a base (BR-SAL-014), in line order.
        val saleLines = postings.lines(sale.entryId)
        val debitCount = saleLines.count { it.debit > 0 }
        val credits = saleLines.filter { it.credit > 0 }.sortedBy { it.lineNo }
        val ranked = reads.lines(sale.id).filter { it.base + it.advanceBase > 0 }.map { it.lineNo }
        val noteLines =
            jdbc
                .sql("SELECT sale_line_no, base FROM sale_note_line WHERE tenant_id = :tenant AND note_id = :note ORDER BY line_no")
                .param("tenant", TenantContext.require())
                .param("note", row.id)
                .query { rs, _ -> rs.getInt("sale_line_no") to rs.getLong("base") }
                .list()

        fun line(
            account: UUID,
            debit: Long,
            credit: Long,
            text: String,
            copied: PostedLine? = null,
        ) = PostingLine(
            accountId = account,
            debit = debit,
            credit = credit,
            description = text.take(MAX_LINE_TEXT),
            branchId = if (copied != null) copied.branchId else row.branchId,
            costCenterId = if (copied != null) copied.costCenterId else row.costCenterId,
            businessLineId = if (copied != null) copied.businessLineId else row.businessLineId,
            projectId = if (copied != null) copied.projectId else row.projectId,
        )
        val lines =
            listOfNotNull(
                line(receivable, row.total, 0, "Nota de débito ${row.number} a factura ${sale.number}"),
            ) +
                noteLines.map { (saleLineNo, base) ->
                    val source = credits[ranked.indexOf(saleLineNo)]
                    line(source.accountId, 0, base, "Nota de débito ${row.number} · línea $saleLineNo", source)
                } +
                listOfNotNull(vatAccount?.let { line(it, 0, row.vat, "IVA de la nota ${row.number}") })
        check(debitCount >= 1) { "a sale's entry debits at least one line" }
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.SALE_NOTE, row.id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = row.noteDate,
                    concept = "Nota de débito ${row.number} · ${customer.legalName}".take(MAX_CONCEPT),
                    reference = row.number,
                    lines = lines,
                    actor = session.userId,
                ),
            )
        setStatus(
            row,
            "status = 'AUTORIZADA', fel_status = 'PENDIENTE', entry_id = :entry, vat_account_id = :vat, " +
                "receivable_account_id = :receivable, " +
                "authorised_by = :user, authorised_at = :now",
            mapOf("entry" to entry.id, "vat" to vatAccount, "receivable" to receivable, "now" to now.toSqlTimestamp()),
            session,
            now,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sale_note.authorize",
                entityType = ENTITY,
                entityId = row.id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to SaleNoteStatus.AUTORIZADA.name,
                        "sale" to sale.number,
                        "total" to row.total,
                        "entry" to entry.number,
                        "dueDate" to row.dueDate?.toString(),
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return get(row.id, session)
    }

    // ---- UC-SAL-038 ---------------------------------------------------------------------------------------------------------------

    /** UC-SAL-038. The step and flow numbers are the use case's. */
    @Transactional
    fun authorize(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): SaleNoteResponse {
        // Step 3: the note (E2, E3), then the sale and the customer, as a receipt locks them (E6).
        val row = pending(id, expectedVersion)
        if (row.refundForm == SaleNoteRefund.EFECTIVO) {
            // A cash refund is authorised at the till with the supervisor's co-signature, never from a queue (BR-SAL-042).
            throw ApiException(SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED, mapOf("reason" to "CASH_AT_THE_TILL"))
        }
        return decide(row, session, null)
    }

    /** The authorisation itself: [session] is the authoriser (the co-signer at the till, [cosignature] its proof). */
    private fun decide(
        row: Row,
        session: CurrentSession,
        cosignature: UUID?,
    ): SaleNoteResponse {
        val id = row.id
        val sale = checkNotNull(reads.find(row.saleId, lock = true)) { "a note's sale exists (a foreign key)" }
        val customer = checkNotNull(customers.lock(row.customerId)) { "a note's customer exists (a foreign key)" }
        // Step 4: the engine applies BR-APR-002, the requester not authorising (E4).
        approvals.approve(row.roundId, session.userId)
        val debit = row.type == SaleNoteType.NDV
        notAllowed(sale, debit)?.let { throw ApiException(SalErrorCode.SAL_SALE_NOTE_NOT_ALLOWED, mapOf("reason" to it)) } // E5
        // E5 (V344:R-74): a note to the consumer final left pending from before can only be rejected or withdrawn.
        if (customer.finalConsumer) throw finalConsumerRefused()
        if (row.type == SaleNoteType.NDV) return decideDebit(row, sale, customer, session)
        // E6: what the authorised notes and the receipts left, read again under the sale's lock (BR-SAL-040, BR-SAL-044).
        val authorised = authorisedTotal(sale.id)
        // A customer's advance also holds what its live applications took (UC-SAL-036 A3).
        val applied = if (sale.kind == SaleKind.ANTICIPO) advanceApplied(sale.id) else 0
        if (authorised + applied + row.total > sale.total) {
            throw ApiException(SalErrorCode.SAL_SALE_NOTE_ABOVE_SALE, mapOf("available" to sale.total - authorised - applied))
        }
        val owed =
            if (row.refundForm == SaleNoteRefund.SALDO) {
                val available = sale.total - (collections.noteTaken(listOf(sale.id), pending = false)[sale.id] ?: 0)
                if (row.total > available) throw aboveBalance(available)
                movedByNote(sale, row.total)
            } else {
                0
            }
        // Step 5: the accounts, the roles' now (E7), and the receivable account the sale was issued on.
        // A credit on a customer's advance debits the CUSTOMER_ADVANCES role's account, which its invoice credited, in place of the returns'.
        val returnsRole = if (sale.kind == SaleKind.ANTICIPO) ROLE_CUSTOMER_ADVANCES else ROLE_RETURNS
        val returns =
            systemAccounts.accountFor(returnsRole)
                ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to returnsRole))
        val vatAccount =
            if (row.vat > 0) {
                systemAccounts.accountFor(ROLE_VAT_DEBIT)
                    ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_VAT_DEBIT))
            } else {
                null
            }
        // The account the note credits: the sale's receivable (SALDO, a copied line), the CASH role's (EFECTIVO) or the bank account's
        // ledger account (BANCO); the database proves each (sale_note_guard, sale_note_entry_agrees).
        val receivable =
            when (row.refundForm) {
                SaleNoteRefund.SALDO -> sale.debitAccountId
                SaleNoteRefund.NINGUNO -> error("a debit note is decided by decideDebit")
                SaleNoteRefund.EFECTIVO ->
                    systemAccounts.accountFor(ROLE_CASH)
                        ?: throw ApiException(SalErrorCode.SAL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to ROLE_CASH))
                SaleNoteRefund.BANCO -> {
                    // The account is read again under a shared lock: deactivated since the request, the authorisation answers 400 on
                    // the field instead of the database's refusal at commit (a 500).
                    val bankId = checkNotNull(row.bankAccountId)
                    val bank = bankAccounts.find(listOf(bankId), forShare = true)[bankId]
                    if (bank == null || !bank.active) {
                        throw ApiException(
                            GenericErrorCode.VALIDATION_FAILED,
                            fieldErrors = listOf(FieldError(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_INACTIVE)),
                        )
                    }
                    bank.ledgerAccountId
                }
            }

        // BR-SAL-050: what the note moves to the payable, on the account the sale's first movement fixed, else the role's.
        val payable = if (owed > 0) refunds.accountFor(sale.id, sale.debitAccountId) else null

        // Step 5b (BR-SAL-039): the goods come back into stock at the cost their exit took, the products locked in id order before
        // anything posts (the lock order of the sale's own exit).
        val now = clock.instant()
        val returned = returnStock(row, sale, now.atZone(BusinessDate.ZONE).toLocalDate(), session.userId)

        // Step 6: the entry (BR-SAL-038, BR-JRN-016): the base to returns, the IVA to the IVA debit account, the total credited to the
        // receivable account the sale's entry debited (a copied line), each with the note's branch and dimensions.
        fun line(
            account: UUID,
            debit: Long,
            credit: Long,
            text: String,
        ) = PostingLine(
            accountId = account,
            debit = debit,
            credit = credit,
            description = text.take(MAX_LINE_TEXT),
            branchId = row.branchId,
            costCenterId = row.costCenterId,
            businessLineId = row.businessLineId,
            projectId = row.projectId,
        )
        val lines =
            listOfNotNull(
                line(
                    returns,
                    row.base,
                    0,
                    "Nota de crédito ${row.number} · ${if (sale.kind == SaleKind.ANTICIPO) "anticipo" else "devolución"}",
                ),
                vatAccount?.let { line(it, row.vat, 0, "IVA de la nota ${row.number}") },
                line(receivable, 0, row.total - owed, "Nota de crédito ${row.number} a factura ${sale.number}${refundText(row)}")
                    .takeIf { row.total > owed },
                payable?.let { line(it, 0, owed, "Por devolver al cliente, factura ${sale.number}") },
            )
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.SALE_NOTE, id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = row.noteDate,
                    concept = "Nota de crédito ${row.number} · ${customer.legalName}".take(MAX_CONCEPT),
                    reference = row.number,
                    lines = lines,
                    actor = session.userId,
                ),
            )
        // The cost entry of the returned goods: each line's inventory account debited and its cost account credited, as the sale's own
        // cost entry named them, at the value the stock took (BR-SAL-039, BR-JRN-016).
        val costLines = costLines(row, sale, returned)
        val costEntry =
            if (costLines.isEmpty()) {
                null
            } else {
                postings.post(
                    PostingCommand(
                        document = DocumentRef(DocumentType.SALE_NOTE, id),
                        purpose = PostingPurpose.COST,
                        type = ENTRY_TYPE,
                        date = row.noteDate,
                        concept = "Costo de la nota de crédito ${row.number} · ${customer.legalName}".take(MAX_CONCEPT),
                        reference = row.number,
                        lines = costLines,
                        actor = session.userId,
                    ),
                )
            }
        // Before the note's update: the movement raises the customer's balance, which the update then lowers by the whole total.
        if (payable != null) {
            refunds.noteMoved(sale.id, row.customerId, id, owed, payable, entry.id, row.noteDate, session.userId)
        }
        setStatus(
            row,
            "status = 'AUTORIZADA', fel_status = 'PENDIENTE', entry_id = :entry, cost_entry_id = :cost, returns_account_id = :returns, " +
                "vat_account_id = :vat, receivable_account_id = :receivable, authorised_by = :user, authorised_at = :now, " +
                "refund_payable_amount = :owed, refund_payable_account_id = :payable",
            mapOf(
                "entry" to entry.id,
                "cost" to costEntry?.id,
                "returns" to returns,
                "vat" to vatAccount,
                "receivable" to receivable,
                "owed" to owed,
                "payable" to payable,
                "now" to now.toSqlTimestamp(),
            ),
            session,
            now,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sale_note.authorize",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after =
                    mapOf(
                        "number" to row.number,
                        "status" to SaleNoteStatus.AUTORIZADA.name,
                        "sale" to sale.number,
                        "total" to row.total,
                        "entry" to entry.number,
                        "refundForm" to row.refundForm.name,
                        "refundPayable" to owed,
                        "coSignature" to cosignature,
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return get(id, session)
    }

    // ---- UC-SAL-039 ---------------------------------------------------------------------------------------------------------------

    /** UC-SAL-039. */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): SaleNoteResponse {
        val row = pending(id, expectedVersion)
        approvals.reject(row.roundId, session.userId, reason) // E4: the engine applies BR-APR-002
        setStatus(row, "status = 'RECHAZADA', rejection_reason = :reason", mapOf("reason" to reason), session, clock.instant())
        bankReferences.release(DocumentRef(DocumentType.SALE_NOTE, id), session.userId) // BR-TRE-018: a rejection frees it
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sale_note.reject",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to SaleNoteStatus.RECHAZADA.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return get(id, session)
    }

    // ---- UC-SAL-040 ---------------------------------------------------------------------------------------------------------------

    /** UC-SAL-040: the requester withdraws a note still pending (ADR-0017, amendment 5 as extended). */
    @Transactional
    fun withdraw(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): SaleNoteResponse {
        val row = pending(id, expectedVersion)
        if (row.createdBy != session.userId) { // E4: only its requester
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("reason" to "NOT_REQUESTER"))
        }
        approvals.withdraw(row.roundId, session.userId)
        setStatus(row, "status = 'RETIRADA'", emptyMap(), session, clock.instant())
        bankReferences.release(DocumentRef(DocumentType.SALE_NOTE, id), session.userId) // BR-TRE-018: a withdrawal frees it
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sale_note.withdraw",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "status" to row.status.name),
                after = mapOf("number" to row.number, "status" to SaleNoteStatus.RETIRADA.name),
            ),
        )
        return get(id, session)
    }

    // ---- UC-SAL-041 ---------------------------------------------------------------------------------------------------------------

    /**
     * UC-SAL-041, the local part: the checks and the mark `ANULACION_PENDIENTE`, in this request's transaction; the certifier is asked
     * after it commits ([SaleNoteFel]), as a sale's cancellation is (ADR-0018). The step and flow numbers are the use case's.
     */
    @Transactional
    fun requestVoid(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): SaleNoteResponse {
        val row = find(id, lock = true) ?: throw notFound() // E2
        refuseVoidByAuthor(DocumentType.SALE_NOTE, row.createdBy, session.userId) // E5, BR-APR-007: the requester
        if (row.status != SaleNoteStatus.AUTORIZADA || row.felStatus != FelStatus.CERTIFICADO) {
            throw ApiException(SalErrorCode.SAL_SALE_NOTE_STATUS_INVALID, mapOf("status" to row.status.name)) // E3
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        // E5, BR-APR-007: nor its authoriser.
        if (row.authorisedBy == session.userId) throw voidByAuthor(DocumentType.SALE_NOTE)
        val now = clock.instant()
        val until = row.noteDate.withDayOfMonth(row.noteDate.lengthOfMonth())
        if (now.atZone(BusinessDate.ZONE).toLocalDate().isAfter(until)) {
            throw ApiException(SalErrorCode.SAL_VOID_WINDOW_CLOSED, mapOf("until" to until.toString())) // E4: a-12, BR-SAL-043
        }
        // The sale, then the period held shared to the end of this transaction (a close waits; a closed month refuses, BR-JRN-019).
        reads.find(row.saleId, lock = true)
        // Step 6 (BR-SAL-043): goods that came back and were sold since cannot go out again: refused now, the products locked (before
        // the ledger's locks, as every stock writer takes them).
        if (row.type == SaleNoteType.NDV) {
            // Stage 5 (BR-SAL-041): a debit note is collected by receipts; while one applies it cannot be cancelled (UC-SAL-041 E7).
            val collected = collections.collectedOnNote(id)
            if (collected > 0) {
                throw ApiException(SalErrorCode.SAL_HAS_COLLECTIONS, mapOf("balance" to row.total - collected, "total" to row.total))
            }
        } else {
            stock.saleNoteReturnVoidable(
                StockDocument(StockDocumentType.SALE_NOTE, id, row.number),
                now.atZone(BusinessDate.ZONE).toLocalDate(),
            )
        }
        postings.checkVoid(DocumentRef(DocumentType.SALE_NOTE, id), keepDate = true)
        setStatus(
            row,
            "fel_status = 'ANULACION_PENDIENTE', void_reason = :reason, void_requested_at = :now, void_requested_by = :user",
            mapOf("reason" to reason, "now" to now.toSqlTimestamp()),
            session,
            now,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "sale_note.void_request",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to row.number, "felStatus" to FelStatus.CERTIFICADO.name),
                after = mapOf("number" to row.number, "felStatus" to FelStatus.ANULACION_PENDIENTE.name, "reason" to reason),
                severity = AuditSeverity.WARNING,
            ),
        )
        return get(id, session)
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    private class Priced(
        val saleLineNo: Int,
        val amount: Long,
        val base: Long,
        val vat: Long,
        val quantityReturned: Long,
    )

    /** BR-SAL-005's split of a credit, half up, as the database proves it (`sale_note_lines_agree`); a sale exempt of IVA has none. */
    private fun splitBase(
        amount: Long,
        vatExempt: Boolean,
        rateBp: Int,
    ): Long = if (vatExempt) amount else (2 * amount * 10_000 + (10_000 + rateBp)) / (2 * (10_000 + rateBp))

    /** What a goods line's return was worth (cents), as the stock took it. */
    private class Returned(
        val saleLineNo: Int,
        val value: Long,
    )

    /**
     * BR-SAL-039: puts the goods of the note's lines back into the branch's stock through [StockEntries.saleNoteReturn], each against
     * the exit of its own sale line (the line's place among the sale's goods lines of its product), in the note's line order.
     */
    private fun returnStock(
        row: Row,
        sale: SaleRow,
        date: LocalDate,
        actor: UUID,
    ): List<Returned> {
        val taken =
            jdbc
                .sql(
                    "SELECT sale_line_no, quantity_returned FROM sale_note_line " +
                        "WHERE tenant_id = :tenant AND note_id = :note AND quantity_returned > 0 ORDER BY line_no",
                ).param("tenant", TenantContext.require())
                .param("note", row.id)
                .query { rs, _ -> rs.getInt("sale_line_no") to rs.getLong("quantity_returned") }
                .list()
        if (taken.isEmpty()) return emptyList()
        val lines = reads.lines(sale.id)
        val goods = lines.filter { it.productKind == SaleService.PRODUCT && it.productId != null }.groupBy { it.productId }
        val returns =
            taken.map { (lineNo, quantity) ->
                val product = checkNotNull(lines.first { it.lineNo == lineNo }.productId) { "a goods line names its product" }
                StockReturnLine(product, goods.getValue(product).indexOfFirst { it.lineNo == lineNo }, quantity)
            }
        val values =
            stock.saleNoteReturn(
                StockDocument(StockDocumentType.SALE_NOTE, row.id, row.number),
                StockDocument(StockDocumentType.SALE, sale.id, sale.number),
                row.branchId,
                date,
                returns,
                actor,
            )
        return taken.mapIndexed { index, (lineNo, _) -> Returned(lineNo, values[index]) }
    }

    /**
     * The lines of the note's COST entry, two per returned line worth something, in the note's line order: the inventory account
     * debited and the cost account credited, those of the sale's own cost entry for that sale line (its pair `2r - 1`, `2r`, r being
     * the line's place among the sale's lines with a cost), with its dimensions. None when the returns are worth nothing.
     */
    private fun costLines(
        row: Row,
        sale: SaleRow,
        returned: List<Returned>,
    ): List<PostingLine> {
        val worth = returned.filter { it.value > 0 }
        if (worth.isEmpty()) return emptyList()
        val saleEntry =
            postings
                .lines(
                    checkNotNull(sale.costEntryId) { "a sale with returned value has its cost entry" },
                ).associateBy { it.lineNo }
        val ranked = reads.lines(sale.id).filter { (it.cost ?: 0) > 0 }.map { it.lineNo }
        return worth.flatMap { part ->
            val rank = ranked.indexOf(part.saleLineNo) + 1
            check(rank > 0) { "a returned line with value has a cost" }
            val inventory = saleEntry.getValue(2 * rank)
            val cost = saleEntry.getValue(2 * rank - 1)
            listOf(
                PostingLine(
                    inventory.accountId,
                    part.value,
                    0,
                    "Nota ${row.number} · devolución de línea ${part.saleLineNo}".take(MAX_LINE_TEXT),
                    inventory.branchId,
                    inventory.costCenterId,
                    inventory.businessLineId,
                    inventory.projectId,
                ),
                PostingLine(
                    cost.accountId,
                    0,
                    part.value,
                    "Nota ${row.number} · costo de línea ${part.saleLineNo}".take(MAX_LINE_TEXT),
                    cost.branchId,
                    cost.costCenterId,
                    cost.businessLineId,
                    cost.projectId,
                ),
            )
        }
    }

    /** [quantity] of a line's [total] thousandths of its [net], half up in exact integers: what a part of the goods credits (BR-SAL-039). */
    private fun shareOf(
        net: Long,
        quantity: Long,
        total: Long,
    ): Long =
        BigInteger
            .valueOf(net)
            .multiply(BigInteger.valueOf(quantity))
            .multiply(BigInteger.TWO)
            .add(BigInteger.valueOf(total))
            .divide(BigInteger.valueOf(total).multiply(BigInteger.TWO))
            .toLong()

    /** The live applications' total of the advance [advanceId] (those of a sale still EMITIDA), read under the advance's lock. */
    private fun advanceApplied(advanceId: UUID): Long =
        jdbc
            .sql(
                "SELECT coalesce(sum(a.amount), 0) AS amount FROM sale_advance_application a " +
                    "JOIN sale f ON f.tenant_id = a.tenant_id AND f.id = a.sale_id " +
                    "WHERE a.tenant_id = :tenant AND a.advance_sale_id = :advance AND f.status = 'EMITIDA'",
            ).param("tenant", TenantContext.require())
            .param("advance", advanceId)
            .query { rs, _ -> rs.getLong("amount") }
            .single()

    /** No note, credit or debit, on a sale to the consumer final (BR-SAL-002, BR-CLI-007). */
    private fun finalConsumerRefused() = ApiException(SalErrorCode.SAL_SALE_NOTE_NOT_ALLOWED, mapOf("reason" to "FINAL_CONSUMER"))

    /** Why no note may be made on [sale] (BR-SAL-002, BR-SAL-044), or null. */
    private fun notAllowed(
        sale: SaleRow,
        debit: Boolean = false,
    ): String? =
        when {
            sale.assetSale -> "ASSET_SALE"
            // A customer's advance takes a credit note (UC-SAL-036 A3, BR-SAL-033) but never a debit note; a sale that applied advances
            // takes neither.
            (debit && sale.kind == SaleKind.ANTICIPO) || sale.advanceApplied > 0 -> "ADVANCE"
            sale.felStatus == FelStatus.RECHAZADO -> "REJECTED"
            sale.status == SaleStatus.ANULADA -> "ANNULLED"
            sale.status != SaleStatus.EMITIDA || sale.felStatus != FelStatus.CERTIFICADO -> "NOT_CERTIFIED"
            else -> null
        }

    /** Each line of [saleId] with the credit its pending and authorised notes took, read under the sale's lock. */
    private fun rooms(saleId: UUID): List<LineRoom> {
        val taken =
            jdbc
                .sql(
                    "SELECT x.sale_line_no, coalesce(sum(x.amount) FILTER (WHERE t.status <> 'ANULADA'), 0) AS amount, " +
                        "sum(x.quantity_returned) AS quantity FROM sale_note_line x " +
                        "JOIN sale_note t ON t.tenant_id = x.tenant_id AND t.id = x.note_id " +
                        // BR-SAL-043: a cancelled note whose goods stayed in stock still counts its returned quantities.
                        "WHERE x.tenant_id = :tenant AND x.sale_id = :sale AND t.type = 'NCV' AND " +
                        "(t.status IN ('PENDIENTE', 'AUTORIZADA') OR (t.status = 'ANULADA' AND t.stock_kept)) " +
                        "GROUP BY x.sale_line_no ORDER BY x.sale_line_no",
                ).param("tenant", TenantContext.require())
                .param("sale", saleId)
                .query { rs, _ -> rs.getInt("sale_line_no") to (rs.getLong("amount") to rs.getLong("quantity")) }
                .list()
                .toMap()
        return reads.lines(saleId).map {
            val took = taken[it.lineNo]
            LineRoom(it.lineNo, it.productKind, it.base + it.vat, took?.first ?: 0, it.quantity, took?.second ?: 0)
        }
    }

    /** BR-SAL-050: what a credit of [total] moves to the payable of [sale], under its lock: what it takes past the open balance. */
    private fun movedByNote(
        sale: SaleRow,
        total: Long,
    ): Long {
        val paid = collections.collected(listOf(sale.id))[sale.id] ?: 0
        val figures = collections.refundFigures(listOf(sale.id))[sale.id]
        return maxOf(paid + total - sale.total, figures?.refunded ?: 0, 0) - (figures?.moved ?: 0)
    }

    private fun aboveBalance(available: Long) =
        ApiException(SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED, mapOf("reason" to "ABOVE_BALANCE", "available" to maxOf(available, 0)))

    private fun cashRefunded(saleId: UUID): Long =
        jdbc
            .sql(
                "SELECT coalesce(sum(total), 0) FROM sale_note WHERE tenant_id = :tenant AND sale_id = :sale " +
                    "AND status = 'AUTORIZADA' AND type = 'NCV' AND refund_form = 'EFECTIVO'",
            ).param("tenant", TenantContext.require())
            .param("sale", saleId)
            .query(Long::class.java)
            .single()

    private fun authorisedTotal(saleId: UUID): Long =
        jdbc
            .sql(
                "SELECT coalesce(sum(total), 0) FROM sale_note WHERE tenant_id = :tenant AND sale_id = :sale " +
                    "AND status = 'AUTORIZADA' AND type = 'NCV'",
            ).param("tenant", TenantContext.require())
            .param("sale", saleId)
            .query(Long::class.java)
            .single()

    private fun pending(
        id: UUID,
        expectedVersion: Long,
    ): Row {
        val row = find(id, lock = true) ?: throw notFound()
        if (row.status != SaleNoteStatus.PENDIENTE) {
            throw ApiException(SalErrorCode.SAL_SALE_NOTE_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        return row
    }

    private fun setStatus(
        row: Row,
        assignments: String,
        extra: Map<String, Any?>,
        session: CurrentSession,
        now: Instant,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE sale_note SET $assignments, updated_at = :now, updated_by = :user, version = version + 1 " +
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

    /** What a refund leaves from, proved at the request (the database proves it again at the authorisation). */
    private class RefundSource(
        val cashSessionId: UUID? = null,
        val bankAccountId: UUID? = null,
        val reference: String? = null,
        /** EFECTIVO: the cash the sale brought in (BR-SAL-040). */
        val cashIn: Long = 0,
    )

    private fun refundText(row: Row): String =
        when (row.refundForm) {
            SaleNoteRefund.SALDO, SaleNoteRefund.NINGUNO -> ""
            SaleNoteRefund.EFECTIVO -> " · reintegro en efectivo"
            SaleNoteRefund.BANCO -> " · reintegro por banco ${row.reference.orEmpty()}"
        }

    /**
     * UC-SAL-036 E8, A1, A2: the refund's source. EFECTIVO: `cash.operate`, a co-signature, a sale that took cash in, the requester's
     * open session at the sale's branch (shared, so a close waits) and no more cash than the sale brought in less the earlier cash
     * refunds. BANCO: `bank.read`, an active GTQ bank account (locked as the sale's receipt locks it) and the bank's reference.
     */
    private fun refundSource(
        command: SaleNoteCommand,
        sale: SaleRow,
        session: CurrentSession,
    ): RefundSource {
        val errors = mutableListOf<FieldError>()
        when (command.refundForm) {
            SaleNoteRefund.SALDO, SaleNoteRefund.NINGUNO -> return RefundSource()
            SaleNoteRefund.EFECTIVO -> {
                if (PosPermissions.CASH_OPERATE !in session.permissions) {
                    throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PosPermissions.CASH_OPERATE))
                }
                if (command.bankAccountId != null || command.reference != null) {
                    throw ApiException(SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED, mapOf("reason" to "FORM_FIELDS"))
                }
                if (command.coSignatureId == null) {
                    throw ApiException(SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED, mapOf("reason" to "CASH_NEEDS_COSIGN"))
                }
                val cashIn =
                    when (sale.receivedIn) {
                        SaleReads.RECEIVED_CASH -> sale.total
                        SaleReads.RECEIVED_MIXED -> sale.cashAmount ?: 0
                        else -> throw ApiException(SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED, mapOf("reason" to "NOT_CASH_SALE"))
                    }
                val branch = checkNotNull(sale.dimensions[DimensionKind.BRANCH]) { "a sale has its branch" }
                val open =
                    cashSessions.shareOpen(session.userId, branch)
                        ?: throw ApiException(PosErrorCode.POS_SESSION_REQUIRED)
                return RefundSource(cashSessionId = open.id, cashIn = cashIn)
            }
            SaleNoteRefund.BANCO -> {
                if (SalPermissions.BANK_READ !in session.permissions) {
                    throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to SalPermissions.BANK_READ))
                }
                if (command.coSignatureId != null) {
                    throw ApiException(SalErrorCode.SAL_SALE_NOTE_REFUND_NOT_ALLOWED, mapOf("reason" to "FORM_FIELDS"))
                }
                val bankId = command.bankAccountId
                if (bankId == null) errors += FieldError(BANK_ACCOUNT_ID, FieldErrorCode.REQUIRED)
                val reference = command.reference
                if (reference == null) {
                    errors += FieldError(REFERENCE, FieldErrorCode.REQUIRED)
                } else if (!REFERENCE_PATTERN.matches(reference)) {
                    errors += FieldError(REFERENCE, FieldErrorCode.INVALID_FORMAT)
                }
                if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
                val found: BankAccountRef? = bankAccounts.find(listOf(checkNotNull(bankId)))[bankId]
                val code =
                    when {
                        found == null -> FieldErrorCode.REFERENCE_NOT_FOUND
                        !found.active -> FieldErrorCode.REFERENCE_INACTIVE
                        found.currency != SaleService.CURRENCY -> FieldErrorCode.REFERENCE_NOT_ALLOWED
                        else -> null
                    }
                if (code != null) {
                    throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(BANK_ACCOUNT_ID, code)))
                }
                val bank = checkNotNull(found)
                // BR-TRE-008: the bank account marked used under its lock, or shared when it already has movements.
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
                return RefundSource(bankAccountId = bank.id, reference = reference)
            }
        }
    }

    /** Consumes the till's proof for the note, answering the co-signer; each refusal is a code (BR-AUTH-011). */
    private fun consumeCoSignature(
        proof: UUID,
        noteId: UUID,
        saleId: UUID,
        form: SaleNoteRefund,
        total: Long,
        session: CurrentSession,
    ): UUID {
        try {
            return coSignatures
                .consume(
                    proof,
                    SaleNoteCoSignBounds.CREDIT_NOTE,
                    SaleNoteCoSignBounds.bound(saleId, form, total),
                    session.userId,
                    CoSignUse(ENTITY_TYPE, noteId, 0),
                ).cosignerId
        } catch (refused: CoSignatureRefused) {
            if (refused.reason == CoSignatureRefused.Reason.NOT_FOUND) {
                throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError(CO_SIGNATURE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
            }
            throw ApiException(SalErrorCode.SAL_COSIGNATURE_INVALID, mapOf("reason" to refused.reason.name))
        }
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    internal fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM sale_note WHERE tenant_id = :tenant AND id = :id" + if (lock) " FOR NO KEY UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            type = SaleNoteType.valueOf(rs.getString("type")),
            status = SaleNoteStatus.valueOf(rs.getString("status")),
            saleId = rs.getObject("sale_id", UUID::class.java),
            customerId = rs.getObject("customer_id", UUID::class.java),
            receiverNit = rs.getString("receiver_nit"),
            receiverIdKind = rs.getString("receiver_id_kind"),
            receiverName = rs.getString("receiver_name"),
            reasonKind = SaleNoteReason.valueOf(rs.getString("reason_kind")),
            reason = rs.getString("reason"),
            noteDate = rs.getObject("note_date", LocalDate::class.java),
            branchId = rs.getObject("branch_id", UUID::class.java),
            costCenterId = rs.getObject("cost_center_id", UUID::class.java),
            businessLineId = rs.getObject("business_line_id", UUID::class.java),
            projectId = rs.getObject("project_id", UUID::class.java),
            base = rs.getLong("base"),
            vat = rs.getLong("vat"),
            total = rs.getLong("total"),
            refundForm = SaleNoteRefund.valueOf(rs.getString("refund_form")),
            refundPayableAmount = rs.getLong("refund_payable_amount"),
            refundPayableAccountId = rs.getObject("refund_payable_account_id", UUID::class.java),
            dueDate = rs.getObject("due_date", LocalDate::class.java),
            cashSessionId = rs.getObject("cash_session_id", UUID::class.java),
            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
            reference = rs.getString("reference"),
            coSignatureId = rs.getObject("co_signature_id", UUID::class.java),
            roundId = rs.getObject("current_round_id", UUID::class.java),
            authorisedBy = rs.getObject("authorised_by", UUID::class.java),
            authorisedAt = rs.instantOrNull("authorised_at"),
            entryId = rs.getObject("entry_id", UUID::class.java),
            felStatus = rs.getString("fel_status")?.let { FelStatus.valueOf(it) },
            felUuid = rs.getObject("fel_uuid", UUID::class.java),
            felSeries = rs.getString("fel_series"),
            felNumber = rs.getString("fel_number"),
            felCertifiedAt = rs.instantOrNull("fel_certified_at"),
            bookDate = rs.getObject("book_date", LocalDate::class.java),
            felRejectCode = rs.getString("fel_reject_code"),
            stockKept = rs.getBoolean("stock_kept"),
            felCancelRefusalCode = rs.getString("fel_cancel_refusal_code"),
            felCancelledAt = rs.instantOrNull("fel_cancelled_at"),
            rejectionReason = rs.getString("rejection_reason"),
            voidReason = rs.getString("void_reason"),
            voidRequestedBy = rs.getObject("void_requested_by", UUID::class.java),
            voidedAt = rs.instantOrNull("voided_at"),
            voidedBy = rs.getObject("voided_by", UUID::class.java),
            version = rs.getLong("version"),
            createdAt = checkNotNull(rs.instantOrNull("created_at")),
            createdBy = rs.getObject("created_by", UUID::class.java),
            updatedAt = checkNotNull(rs.instantOrNull("updated_at")),
            updatedBy = rs.getObject("updated_by", UUID::class.java),
        )

    /** The notes with their lines, their sale's number and their entry's number, in a fixed number of statements. */
    private fun responses(
        rows: List<Row>,
        session: CurrentSession,
    ): List<SaleNoteResponse> {
        if (rows.isEmpty()) return emptyList()

        // BR-APR-008 (UX-19): a pending note the session may authorise, from which segregation bars it (BR-APR-002).
        val open = approvals.openAmong(rows.filter { it.status == SaleNoteStatus.PENDIENTE }.map { it.roundId }, session.userId)
        val mayAuthorise = SalPermissions.SALE_NOTE_AUTHORIZE in session.permissions
        val tenant = TenantContext.require()
        val lines =
            jdbc
                .sql(
                    "SELECT note_id, line_no, sale_line_no, quantity_returned, amount, base, vat FROM sale_note_line " +
                        "WHERE tenant_id = :tenant AND note_id = ANY(:ids) ORDER BY note_id, line_no",
                ).param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *rows.map { it.id }.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("note_id", UUID::class.java) to
                        SaleNoteLineResponse(
                            lineNo = rs.getInt("line_no"),
                            saleLineNo = rs.getInt("sale_line_no"),
                            quantityReturned = rs.getLong("quantity_returned"),
                            amount = rs.getLong("amount"),
                            base = rs.getLong("base"),
                            vat = rs.getLong("vat"),
                        )
                }.list()
                .groupBy({ it.first }, { it.second })
        val sales =
            jdbc
                .sql("SELECT id, number FROM sale WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
                .param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *rows.map { it.saleId }.distinct().toTypedArray()))
                .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("number") }
                .list()
                .toMap()
        val entries = postings.states(rows.mapNotNull { it.entryId })
        return rows.map { row ->
            SaleNoteResponse(
                id = row.id,
                number = row.number,
                type = row.type,
                status = row.status,
                saleId = row.saleId,
                saleNumber = sales.getValue(row.saleId),
                customerId = row.customerId,
                receiverNit = row.receiverNit,
                receiverIdKind = row.receiverIdKind,
                receiverName = row.receiverName,
                reasonKind = row.reasonKind,
                reason = row.reason,
                noteDate = row.noteDate,
                branchId = row.branchId,
                base = row.base,
                vat = row.vat,
                total = row.total,
                refundForm = row.refundForm,
                refundPayableAmount = row.refundPayableAmount,
                dueDate = row.dueDate,
                cashSessionId = row.cashSessionId,
                bankAccountId = row.bankAccountId,
                reference = row.reference,
                lines = lines[row.id].orEmpty(),
                fel =
                    SaleNoteFelResponse(
                        status = row.felStatus,
                        uuid = row.felUuid,
                        series = row.felSeries,
                        number = row.felNumber,
                        certifiedAt = row.felCertifiedAt,
                        bookDate = row.bookDate,
                        rejectCode = row.felRejectCode,
                        cancelRefusalCode = row.felCancelRefusalCode,
                        cancelledAt = row.felCancelledAt,
                    ),
                authorisedBy = row.authorisedBy,
                authorisedAt = row.authorisedAt,
                rejectionReason = row.rejectionReason,
                voidReason = row.voidReason,
                voidRequestedBy = row.voidRequestedBy,
                voidedAt = row.voidedAt,
                voidedBy = row.voidedBy,
                entryId = row.entryId,
                entryNumber = row.entryId?.let { entries[it]?.number },
                voidableUntil =
                    if (row.felStatus == FelStatus.CERTIFICADO) row.noteDate.withDayOfMonth(row.noteDate.lengthOfMonth()) else null,
                stockKept = row.stockKept,
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
                barred = if (row.status == SaleNoteStatus.PENDIENTE) open.barredFor(row.roundId) { mayAuthorise } else null,
            )
        }
    }

    companion object {
        const val SERIES = "NCV"
        const val DEBIT_SERIES = "NDV"
        const val ROLE_RECEIVABLES = "RECEIVABLES"
        const val ENTRY_TYPE = "VE"
        const val ENTITY = "sale_note"
        const val ROLE_RETURNS = "SALES_RETURNS"
        const val ROLE_CUSTOMER_ADVANCES = "CUSTOMER_ADVANCES"
        private val ADVANCE_REASONS = setOf(SaleNoteReason.ERROR, SaleNoteReason.DESCUENTO)
        const val ROLE_VAT_DEBIT = "VAT_DEBIT"
        const val ROLE_CASH = "CASH"
        const val ENTITY_TYPE = "SALE_NOTE"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val REFERENCE = "reference"
        const val CO_SIGNATURE_ID = "coSignatureId"
        private val REFERENCE_PATTERN = Regex("^[A-Za-z0-9/ -]{1,30}$")

        /** BR-TAX-003 (Confirmed): the note is dated at most 60 days after its sale. */
        const val WINDOW_DAYS = 60L
        const val SALE_ID = "saleId"
        const val NOTE_DATE = "noteDate"
        const val LINES = "lines"
        const val SALE_LINE_NO = "saleLineNo"
        const val QUANTITY_RETURNED = "quantityReturned"
        const val AMOUNT = "amount"

        /** The reasons under which a goods line takes its goods back (BR-SAL-039); a discount or an error credits money only. */
        private val GOODS_REASONS = setOf(SaleNoteReason.DEVOLUCION, SaleNoteReason.ANULACION)
        private const val MAX_CONCEPT = 200
        private const val MAX_LINE_TEXT = 200
        private const val COLUMNS =
            "id, number, type, status, sale_id, customer_id, receiver_nit, receiver_id_kind, receiver_name, reason_kind, reason, " +
                "note_date, branch_id, cost_center_id, business_line_id, project_id, base, vat, total, refund_form, due_date, " +
                "refund_payable_amount, refund_payable_account_id, " +
                "cash_session_id, " +
                "bank_account_id, reference, co_signature_id, current_round_id, " +
                "authorised_by, authorised_at, entry_id, fel_status, fel_uuid, fel_series, fel_number, fel_certified_at, book_date, " +
                "fel_reject_code, fel_cancel_refusal_code, fel_cancelled_at, rejection_reason, void_reason, void_requested_by, " +
                "voided_at, voided_by, stock_kept, version, created_at, created_by, updated_at, updated_by"
    }
}
