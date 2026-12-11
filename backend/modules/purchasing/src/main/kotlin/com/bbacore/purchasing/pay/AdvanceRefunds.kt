package com.bbacore.purchasing.pay

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.BookLineRef
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.Suppliers
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.http.IfMatch
import com.bbacore.platform.api.idempotency.Created
import com.bbacore.platform.api.idempotency.Idempotency
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.treasury.api.BankAccountRef
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.api.BankReferences
import com.bbacore.treasury.api.BookItemChains
import com.bbacore.treasury.api.HeldStatementLine
import com.bbacore.treasury.api.StatementPostings
import com.bbacore.treasury.api.VoucherKind
import com.bbacore.treasury.api.lineAmountMismatch
import com.bbacore.treasury.api.lineOtherAccount
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.headers.Header
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

/** BR-PAY-031: a refund is posted when recorded (`CONTABILIZADO`) and `ANULADO` once voided by another person. */
internal enum class AdvanceRefundStatus { CONTABILIZADO, ANULADO }

@Schema(description = "The advance a refund returns money of (UC-PAY-032)")
internal data class RefundAdvanceRef(
    val id: UUID,
    @field:Schema(description = "`ANT-YYYY-NNNNNN`") val number: String,
    val kind: AdvanceKind,
    @field:Schema(description = "Cents: what the advance holds now (BR-PAY-045)") val balance: Long,
)

@Schema(description = "The supplier payment that paid the advance when the refund was recorded (the reconciliation's chain head)")
internal data class RefundPaymentRef(
    val id: UUID,
    @field:Schema(description = "`PAG-YYYY-NNNNNN`") val number: String,
)

@Schema(description = "An advance's refund (UC-PAY-031, UC-PAY-032; BR-PAY-031, slice 14c-1)")
internal data class AdvanceRefundResponse(
    val id: UUID,
    @field:Schema(description = "`RAN-YYYY-NNNNNN` (BR-NUM-002)") val number: String,
    val status: AdvanceRefundStatus,
    val advance: RefundAdvanceRef,
    val supplier: InvoiceSupplierRef,
    val payment: RefundPaymentRef,
    val bankAccount: PaymentBankAccountRef,
    val refundDate: LocalDate,
    @field:Schema(allowableValues = ["GTQ"]) val currency: String,
    @field:Schema(description = "Cents") val amount: Long,
    @field:Schema(description = "The bank's deposit reference (BR-TRE-018)") val reference: String,
    @field:Schema(description = "The bank statement line it was recorded from (BR-TRE-016), when any") val statementLineId: UUID?,
    val entry: InvoiceEntryRef,
    val reversal: InvoiceReversalRef?,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: InvoicePerson?,
    @field:Schema(description = "The If-Match of UC-PAY-034") val version: Long,
    val createdAt: Instant,
    val createdBy: UUID,
    val recordedBy: InvoicePerson,
    val updatedAt: Instant,
    val updatedBy: UUID?,
)

@Schema(description = "The body of UC-PAY-033")
internal data class AdvanceRefundRequest(
    @field:Schema(description = "A PAGADO advance with an open balance") val advanceId: UUID,
    @field:Schema(description = "An active bank account in GTQ") val bankAccountId: UUID,
    @field:Schema(description = "Absent: today, or the statement line's first day in its window") val refundDate: LocalDate?,
    @field:Schema(description = "Cents, 1 to the advance's open balance") val amount: Long,
    @field:Schema(minLength = 1, maxLength = 40, description = "The bank's deposit reference") val reference: String,
    @field:Schema(description = "A movement line of the bank account crediting the amount (needs bank.read and bank.reconcile)")
    val statementLineId: UUID?,
)

@Schema(description = "The body of UC-PAY-034")
internal data class AdvanceRefundVoidRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

/** A valid body of UC-PAY-033. */
internal class AdvanceRefundCommand(
    val advanceId: UUID,
    val bankAccountId: UUID,
    val refundDate: LocalDate?,
    val amount: Long,
    val reference: String,
    val statementLineId: UUID?,
)

/** The filters of UC-PAY-031, already checked by the controller. */
internal class AdvanceRefundFilter(
    val advanceId: UUID?,
    val supplierId: UUID?,
    val bankAccountId: UUID?,
    val statuses: List<AdvanceRefundStatus>,
    val from: LocalDate?,
    val to: LocalDate?,
    val q: String?,
)

/**
 * UC-PAY-031..034 (slice 14c-1 part c; BR-PAY-031): money a supplier gives back of an advance, recorded into a bank account of the
 * company and posted at once through `ledger.api.Postings` (ADR-0016), optionally from a bank statement line it is matched with
 * (`treasury.api.StatementPostings`, BR-TRE-015, BR-TRE-016), its deposit reference claimed in treasury's registry
 * (`treasury.api.BankReferences`, BR-TRE-018); voided by another person (BR-APR-007). Plain SQL with a lock and a conditional update;
 * the database keeps the same rules (migration `pay_advance_refund`: `advance_refund_guard` and the deferred `advance_refund_agrees`).
 *
 * Lock order (UseCase-PAY.md, "The payments' lock order", slice 14c-1 part c). A refund: the advance `FOR NO KEY UPDATE`, the bank
 * account (`markUsed` on its first movement, else `FOR SHARE`), from a line `StatementPostings.lockLine`, the advance's account `FOR
 * SHARE` and its branch `FOR SHARE`, the reference's claim, the `RAN` counter, `Postings.post`, `claimAndMatch`, the insert. Its void: the refund `FOR NO KEY
 * UPDATE`, the advance `FOR NO KEY UPDATE`, `Postings.voidFor` (`EntryVoidHolds`), the claim's release, the reference's release, the
 * update. Neither takes the supplier (the payments and the applications take the supplier before the advance).
 */
@Service
internal class AdvanceRefundService(
    private val jdbc: JdbcClient,
    private val advances: AdvanceService,
    private val suppliers: Suppliers,
    private val accounts: Accounts,
    private val dimensions: Dimensions,
    private val bankAccounts: BankAccounts,
    private val bankReferences: BankReferences,
    private val statementPostings: StatementPostings,
    private val postings: Postings,
    private val numbers: NumberSequences,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val number: String,
        val status: AdvanceRefundStatus,
        val advanceId: UUID,
        val paymentId: UUID,
        val bankAccountId: UUID,
        val refundDate: LocalDate,
        val amount: Long,
        val reference: String,
        val statementLineId: UUID?,
        val entryId: UUID,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    private class Paying(
        val id: UUID,
        val number: String,
        val paymentDate: LocalDate,
    )

    /** UC-PAY-033 steps 3 to 9, in the transaction of the idempotent request. The step and flow numbers are the use case's. */
    @Transactional
    @Suppress("LongMethod", "CyclomaticComplexMethod")
    fun record(
        command: AdvanceRefundCommand,
        session: CurrentSession,
    ): AdvanceRefundResponse {
        // E7: a statement line needs bank.read, then bank.reconcile, before any lock.
        if (command.statementLineId != null) {
            for (code in listOf(BANK_READ, BANK_RECONCILE)) {
                if (code !in session.permissions) throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to code))
            }
        }
        // Step 4: the advance FOR NO KEY UPDATE (E3), a supplier's or an import's (E4), PAGADO (E5).
        val advance = advances.lockAll(listOf(command.advanceId))[command.advanceId] ?: throw field(ADVANCE_ID)
        if (advance.kind == AdvanceKind.EMPLEADO) {
            throw ApiException(PayErrorCode.PAY_ADVANCE_NOT_ALLOWED, mapOf("reason" to "KIND", "advance" to advance.number))
        }
        if (advance.status != AdvanceStatus.PAGADO) {
            throw ApiException(PayErrorCode.PAY_ADVANCE_STATUS_INVALID, mapOf("status" to advance.status.name, "advance" to advance.number))
        }
        val paying = paying(advance.id)
        val accountId = checkNotNull(advance.accountId) { "a paid advance lives on its account (advance_account_ck)" }

        // Step 5 (E3, E11): the bank account, active and in GTQ, then held: marked on its first movement (BR-TRE-008), else shared.
        val seen = bankAccounts.find(listOf(command.bankAccountId))[command.bankAccountId]
        when {
            seen == null -> throw field(BANK_ACCOUNT_ID)
            !seen.active -> throw field(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_INACTIVE)
            seen.currency != CURRENCY_GTQ ->
                throw field(BANK_ACCOUNT_ID, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(CURRENCY_GTQ)))
        }
        val bank = holdBank(checkNotNull(seen), session.userId)

        // Step 6 (A1, E8, E9): the line, read first to tell another account's, then held in treasury's order; the bank's credit of the
        // amount; the date a day of its window, never before the payment that paid the advance. Without a line, up to today.
        val held = command.statementLineId?.let { holdLine(it, bank.id) }
        if (held != null && held.amount != command.amount) throw lineAmountMismatch(held.amount, command.amount, KIND)
        val today = BusinessDate.today(clock)
        val earliest = maxOf(paying.paymentDate, advance.advanceDate)
        val (start, end) = if (held == null) earliest to today else maxOf(held.windowStart, earliest) to held.windowEnd
        val date = command.refundDate ?: if (held == null) today else start
        if (date.isBefore(start) || date.isAfter(end)) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(FieldError(REFUND_DATE, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to start.toString(), "max" to end.toString()))),
            )
        }

        // Step 7 (E6, E4): within what the advance holds, read under its lock; the account it lives on still usable (the ledger
        // exempts none of this entry's lines), held FOR SHARE until the posting.
        val balance = advances.balance(advance.id)
        if (command.amount > balance) throw ApiException(PayErrorCode.PAY_REFUND_ABOVE_BALANCE, mapOf("available" to balance))
        val account = accounts.find(listOf(accountId), forShare = true)[accountId]
        if (account == null || !account.usable || account.requiredDimensions.isNotEmpty()) {
            throw ApiException(
                PayErrorCode.PAY_ADVANCE_NOT_ALLOWED,
                mapOf("reason" to "ACCOUNT", "advance" to advance.number, "account" to (account?.code ?: "")),
            )
        }
        // ... and its branch, which the credit carries (the ledger refuses an inactive value, BR-JRN-013), held FOR SHARE likewise.
        val branch = dimensions.find(DimensionKind.BRANCH, listOf(advance.branchId), forShare = true)[advance.branchId]
        if (branch == null || !branch.active) {
            throw ApiException(
                PayErrorCode.PAY_ADVANCE_NOT_ALLOWED,
                mapOf("reason" to "BRANCH_INACTIVE", "advance" to advance.number, "branch" to (branch?.code ?: "")),
            )
        }

        // Step 8 (E10, E12): the reference claimed (BR-TRE-018), the number, the entry, the match, the row, the audit event.
        val now = clock.instant()
        val id = UuidV7.generate(now)
        val document = DocumentRef(DocumentType.ADVANCE_REFUND, id)
        bankReferences.claim(bank.id, VoucherKind.DEPOSITO, command.reference, document, session.userId)
        val number = numbers.next(SERIES, date.year)
        val supplier = suppliers.find(listOfNotNull(advance.supplierId))[advance.supplierId]
        // A refund recorded from a statement line is matched with it in the line's month (BR-TRE-015), so it posts on its own date
        // or not at all; one recorded by hand posts late when its month is closed (BR-JRN-018, Postings.post).
        if (held != null) postings.checkPeriod(date)
        val entry =
            postings.post(
                PostingCommand(
                    document = document,
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = date,
                    concept =
                        "Reintegro de anticipo $number · ${advance.number} · ${supplier?.legalName.orEmpty()}"
                            .trimEnd(' ', '·')
                            .take(MAX_CONCEPT),
                    reference = number,
                    lines =
                        listOf(
                            PostingLine(
                                accountId = bank.ledgerAccountId,
                                debit = command.amount,
                                credit = 0,
                                description = "Reintegro de anticipo ${advance.number} · ${command.reference}".take(MAX_CONCEPT),
                            ),
                            PostingLine(
                                accountId = accountId,
                                debit = 0,
                                credit = command.amount,
                                description = "Reintegro de anticipo ${advance.number}",
                                branchId = advance.branchId,
                            ),
                        ),
                    actor = session.userId,
                ),
            )
        held?.let { statementPostings.claimAndMatch(it.id, document, entry.id, listOf(BookLineRef(entry.id, 1)), session.userId) }
        jdbc
            .sql(
                "INSERT INTO advance_refund (id, tenant_id, number, advance_id, payment_id, bank_account_id, bank_ledger_account_id, " +
                    "credit_account_id, refund_date, amount, reference, statement_line_id, entry_id, created_at, created_by, updated_at, " +
                    "updated_by) VALUES (:id, :tenant, :number, :advance, :payment, :bank, :bankLedger, :credit, :date, :amount, " +
                    ":reference, :line, :entry, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("number", number)
            .param("advance", advance.id)
            .param("payment", paying.id)
            .param("bank", bank.id)
            .param("bankLedger", bank.ledgerAccountId)
            .param("credit", accountId)
            .param("date", date)
            .param("amount", command.amount)
            .param("reference", command.reference)
            .param("line", held?.id)
            .param("entry", entry.id)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "advance_refund.record",
                entityType = ENTITY,
                entityId = id,
                after =
                    linkedMapOf(
                        "number" to number,
                        "advance" to advance.number,
                        "supplier" to supplier?.code,
                        "bankAccount" to bank.name,
                        "refundDate" to date.toString(),
                        "amount" to command.amount,
                        "balanceBefore" to balance,
                        "reference" to command.reference,
                        "statementLine" to held?.id?.toString(),
                        "entry" to entry.number,
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return get(id)
    }

    /** UC-PAY-034 steps 3 to 5. The step and flow numbers are the use case's. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): AdvanceRefundResponse {
        // Step 3: the refund FOR NO KEY UPDATE (E2), not voided by its recorder (E4), posted (E3), at the version read (E5).
        val row = find(id, lock = true) ?: throw notFound()
        refuseVoidByAuthor(DocumentType.ADVANCE_REFUND, row.createdBy, session.userId)
        if (row.status != AdvanceRefundStatus.CONTABILIZADO) {
            throw ApiException(PayErrorCode.PAY_REFUND_STATUS_INVALID, mapOf("status" to row.status.name))
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version))
        // Step 4: the advance, then the reversal (E6: the ledger's and the reconciliation's refusals), the claims released.
        val advance = advances.lockAll(listOf(row.advanceId)).getValue(row.advanceId)
        val document = DocumentRef(DocumentType.ADVANCE_REFUND, id)
        val voided = postings.voidFor(document, reason, session.userId)
        check(voided.size == 1 && voided.single().id == row.entryId) { "a posted refund has exactly its one live entry" }
        if (row.statementLineId != null) {
            check(statementPostings.release(document, session.userId)) { "a refund from a line holds its claim" }
        }
        bankReferences.release(document, session.userId) // BR-TRE-018: a void frees the reference (c-82 c)
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE advance_refund SET status = 'ANULADO', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'CONTABILIZADO'",
                ).param("reason", reason)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the refund was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "advance_refund.void",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to AdvanceRefundStatus.CONTABILIZADO.name, "entry" to voided.single().number),
                after =
                    linkedMapOf(
                        "number" to row.number,
                        "status" to AdvanceRefundStatus.ANULADO.name,
                        "advance" to advance.number,
                        "amount" to row.amount,
                        "reason" to reason,
                        "reversal" to voided.single().reversalNumber,
                    ),
                severity = AuditSeverity.CRITICAL,
            ),
        )
        return get(id)
    }

    /** UC-PAY-032. */
    @Transactional(readOnly = true)
    fun get(id: UUID): AdvanceRefundResponse = responses(listOf(find(id, lock = false) ?: throw notFound())).single()

    /** UC-PAY-031. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: AdvanceRefundFilter,
    ): ListResponse<AdvanceRefundResponse> {
        val conditions = mutableListOf("r.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.advanceId?.let {
            conditions += "r.advance_id = :advance"
            params["advance"] = it
        }
        filter.supplierId?.let {
            conditions += "a.supplier_id = :supplier"
            params["supplier"] = it
        }
        filter.bankAccountId?.let {
            conditions += "r.bank_account_id = :bank"
            params["bank"] = it
        }
        filter.statuses.distinct().takeIf { it.isNotEmpty() }?.let {
            conditions += "r.status = ANY(:statuses)"
            params["statuses"] = SqlArrayValue("text", *it.map { s -> s.name }.toTypedArray())
        }
        filter.from?.let {
            conditions += "r.refund_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "r.refund_date <= :to"
            params["to"] = it
        }
        filter.q?.let {
            conditions += "(r.number ILIKE :q ESCAPE '\\' OR a.number ILIKE :q ESCAPE '\\' OR r.reference ILIKE :q ESCAPE '\\')"
            params["q"] = "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        }
        val direction = if (request.sort.first().descending) " DESC" else " ASC"
        val order =
            request.sort.joinToString(", ") { key: SortKey ->
                val d = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "refundDate" -> "r.refund_date$d, r.number$d"
                    "number" -> "r.number$d"
                    "amount" -> "r.amount$d"
                    else -> error("not a sortable field: ${key.field}") // ListSpec's whitelist comes first
                }
            } + ", r.id$direction"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM advance_refund r JOIN advance a ON a.tenant_id = r.tenant_id AND a.id = r.advance_id " +
                        "WHERE ${conditions.joinToString(" AND ")} ORDER BY $order LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size)), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    // ---- helpers ------------------------------------------------------------------------------------------------------------------

    /** The posted payment whose `ANTICIPO` line pays the locked advance [advanceId] (`PAGADO` exactly while one does). */
    private fun paying(advanceId: UUID): Paying =
        jdbc
            .sql(
                "SELECT p.id, p.number, p.payment_date FROM supplier_payment_line l " +
                    "JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id " +
                    "WHERE l.tenant_id = :tenant AND l.advance_id = :advance AND p.status = 'CONTABILIZADO'",
            ).param("tenant", TenantContext.require())
            .param("advance", advanceId)
            .query { rs, _ ->
                Paying(rs.getObject("id", UUID::class.java), rs.getString("number"), rs.getObject("payment_date", LocalDate::class.java))
            }.single()

    /** BR-TRE-008: [seen] marked on its first movement (`FOR NO KEY UPDATE`), else held `FOR SHARE`; still active on its account. */
    private fun holdBank(
        seen: BankAccountRef,
        actor: UUID,
    ): BankAccountRef {
        val held =
            if (!seen.hasMovements) {
                bankAccounts.markUsed(seen.id, seen.ledgerAccountId, actor)
            } else {
                bankAccounts.find(listOf(seen.id), forShare = true)[seen.id]
            }
        if (held == null || !held.active || held.ledgerAccountId != seen.ledgerAccountId) {
            throw ApiException(PayErrorCode.PAY_BANK_ACCOUNT_INACTIVE)
        }
        return held
    }

    /** A1 step 3 (E3, E8): the line of [bankId] held in treasury's order (`StatementPostings.lockLine`). */
    private fun holdLine(
        lineId: UUID,
        bankId: UUID,
    ): HeldStatementLine {
        val seen = statementPostings.lines(listOf(lineId))[lineId] ?: throw field(STATEMENT_LINE_ID)
        if (seen.bankAccountId != bankId) throw lineOtherAccount(seen.id)
        return statementPostings.lockLine(lineId)
    }

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql(
                "SELECT $COLUMNS FROM advance_refund r WHERE r.tenant_id = :tenant AND r.id = :id" +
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
            status = AdvanceRefundStatus.valueOf(rs.getString("status")),
            advanceId = rs.getObject("advance_id", UUID::class.java),
            paymentId = rs.getObject("payment_id", UUID::class.java),
            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
            refundDate = rs.getObject("refund_date", LocalDate::class.java),
            amount = rs.getLong("amount"),
            reference = rs.getString("reference"),
            statementLineId = rs.getObject("statement_line_id", UUID::class.java),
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

    /** The answers of [rows], with what they name read in one call per kind of reference. */
    private fun responses(rows: List<Row>): List<AdvanceRefundResponse> {
        if (rows.isEmpty()) return emptyList()
        val tenant = TenantContext.require()
        val advanceRows =
            jdbc
                .sql(
                    "SELECT a.id, a.number, a.kind, a.supplier_id, advance_balance(a.tenant_id, a.id) AS balance FROM advance a " +
                        "WHERE a.tenant_id = :tenant AND a.id = ANY(:ids) ORDER BY a.id",
                ).param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *rows.map { it.advanceId }.distinct().toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("supplier_id", UUID::class.java) to
                        RefundAdvanceRef(
                            rs.getObject("id", UUID::class.java),
                            rs.getString("number"),
                            AdvanceKind.valueOf(rs.getString("kind")),
                            rs.getLong("balance"),
                        )
                }.list()
                .associateBy { it.second.id }
        val paymentNumbers =
            jdbc
                .sql("SELECT id, number FROM supplier_payment WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
                .param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *rows.map { it.paymentId }.distinct().toTypedArray()))
                .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("number") }
                .list()
                .toMap()
        val supplierMap = suppliers.find(advanceRows.values.map { it.first }.distinct())
        val banks = bankAccounts.find(rows.map { it.bankAccountId }.distinct())
        val entries = postings.states(rows.map { it.entryId })
        val people = actors.namesOf((rows.map { it.createdBy } + rows.mapNotNull { it.voidedBy }).toSet())
        return rows.map { row ->
            val (supplierId, advance) = advanceRows.getValue(row.advanceId)
            val supplier = supplierMap.getValue(supplierId)
            val bank = banks.getValue(row.bankAccountId)
            val entry = entries.getValue(row.entryId)
            AdvanceRefundResponse(
                id = row.id,
                number = row.number,
                status = row.status,
                advance = advance,
                supplier = InvoiceSupplierRef(supplier.id, supplier.code, supplier.legalName, supplier.nit, supplier.status),
                payment = RefundPaymentRef(row.paymentId, paymentNumbers.getValue(row.paymentId)),
                bankAccount = PaymentBankAccountRef(bank.id, bank.name, bank.bankName, bank.accountNumber, bank.active),
                refundDate = row.refundDate,
                currency = CURRENCY_GTQ,
                amount = row.amount,
                reference = row.reference,
                statementLineId = row.statementLineId,
                entry = InvoiceEntryRef(entry.id, entry.number, entry.status),
                reversal = entry.reversalId?.let { InvoiceReversalRef(it, checkNotNull(entry.reversalNumber)) },
                voidReason = row.voidReason,
                voidedAt = row.voidedAt,
                voidedBy = row.voidedBy?.let { InvoicePerson(it, people[it]) },
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                recordedBy = InvoicePerson(row.createdBy, people[row.createdBy]),
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
            )
        }
    }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun field(
        name: String,
        code: FieldErrorCode = FieldErrorCode.REFERENCE_NOT_FOUND,
        params: Map<String, Any?> = emptyMap(),
    ) = ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(name, code, params)))

    companion object {
        const val ENTITY = "advance_refund"
        const val SERIES = "RAN"
        const val ADVANCE_ID = "advanceId"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val REFUND_DATE = "refundDate"
        const val STATEMENT_LINE_ID = "statementLineId"
        const val CURRENCY_GTQ = "GTQ"
        private const val ENTRY_TYPE = "IN"
        private const val KIND = "ADVANCE_REFUND"
        private const val MAX_CONCEPT = 200
        private const val BANK_READ = "bank.read"
        private const val BANK_RECONCILE = "bank.reconcile"

        private const val COLUMNS =
            "r.id, r.number, r.status, r.advance_id, r.payment_id, r.bank_account_id, r.refund_date, r.amount, r.reference, " +
                "r.statement_line_id, r.entry_id, r.void_reason, r.voided_at, r.voided_by, r.version, r.created_at, r.created_by, " +
                "r.updated_at, r.updated_by"
    }
}

/**
 * `treasury.api.BookItemChains` for the advances' refunds (UC-TRE-011 A5, UC-TRE-021; slice 14c-1 part c): a refund belongs to the
 * chain of the supplier payment that paid its advance when it was recorded (`advance_refund.payment_id`, frozen by its guard), and
 * such a payment heads its own. Read by primary key or the payment's index, without a lock.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class AdvanceRefundBookItemChains(
    private val jdbc: JdbcClient,
) : BookItemChains {
    override fun chains(documents: Collection<DocumentRef>): Map<DocumentRef, DocumentRef> {
        val found = mutableMapOf<DocumentRef, DocumentRef>()
        val refunds = documents.filter { it.type == DocumentType.ADVANCE_REFUND }.map { it.id }.distinct()
        if (refunds.isNotEmpty()) {
            read(
                "SELECT id AS document, payment_id AS head FROM advance_refund WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id",
                refunds,
            ).forEach { (id, head) ->
                found[DocumentRef(DocumentType.ADVANCE_REFUND, id)] = DocumentRef(DocumentType.SUPPLIER_PAYMENT, head)
            }
        }
        val payments = documents.filter { it.type == DocumentType.SUPPLIER_PAYMENT }.map { it.id }.distinct()
        if (payments.isNotEmpty()) {
            read(
                "SELECT DISTINCT payment_id AS document, payment_id AS head FROM advance_refund WHERE tenant_id = :tenant " +
                    "AND payment_id = ANY(:ids) ORDER BY payment_id",
                payments,
            ).forEach { (id, _) -> found[DocumentRef(DocumentType.SUPPLIER_PAYMENT, id)] = DocumentRef(DocumentType.SUPPLIER_PAYMENT, id) }
        }
        return found
    }

    /** [select] is one of this class's own texts, never a client's. */
    private fun read(
        select: String,
        ids: List<UUID>,
    ): List<Pair<UUID, UUID>> =
        jdbc
            .sql(select)
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ -> rs.getObject("document", UUID::class.java) to rs.getObject("head", UUID::class.java) }
            .list()
}

/** UC-PAY-031..034: an advance's refunds (BR-PAY-031, slice 14c-1). */
@RestController
@Tag(name = "PAY")
internal class AdvanceRefundController(
    private val refunds: AdvanceRefundService,
    private val idempotency: Idempotency,
) {
    // UC-PAY-031: offset paging, default `-refundDate` (then number and id, descending).
    private val listSpec =
        ListSpec(
            sortable = setOf("refundDate", "number", "amount"),
            defaultSort = listOf(SortKey("refundDate", descending = true)),
            filters = setOf(ADVANCE_ID, SUPPLIER_ID, BANK_ACCOUNT_ID, STATUS, FROM, TO, Q),
        )

    @RequiresPermission(PayPermissions.ADVANCE_READ)
    @GetMapping(PATH)
    @Operation(operationId = "listAdvanceRefunds", summary = "UC-PAY-031: List the advances' refunds")
    @Parameter(name = ADVANCE_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = SUPPLIER_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = BANK_ACCOUNT_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = AdvanceRefundStatus::class)))
    @Parameter(
        name = FROM,
        `in` = ParameterIn.QUERY,
        description = "Refund date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = TO,
        `in` = ParameterIn.QUERY,
        description = "Refund date, inclusive",
        schema = Schema(type = "string", format = "date"),
    )
    @Parameter(
        name = Q,
        `in` = ParameterIn.QUERY,
        description = "Part of the RAN number, the advance's ANT number or the bank reference, any case",
        schema = Schema(type = "string", maxLength = MAX_Q),
    )
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(
        name = "sort",
        `in` = ParameterIn.QUERY,
        description = "`refundDate`, `number`, `amount`, with `-` for descending",
        schema = Schema(type = "string"),
    )
    fun list(request: HttpServletRequest): ListResponse<AdvanceRefundResponse> {
        val list = listSpec.parse(request.parameterMap)
        val advance = single(list, ADVANCE_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(ADVANCE_ID) }
        val supplier = single(list, SUPPLIER_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(SUPPLIER_ID) }
        val bank = single(list, BANK_ACCOUNT_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(BANK_ACCOUNT_ID) }
        val statuses =
            list.filter(STATUS).map { value -> AdvanceRefundStatus.entries.firstOrNull { it.name == value } ?: throw invalid(STATUS) }
        val from = date(list, FROM)
        val to = date(list, TO)
        if (from != null && to != null && from.isAfter(to)) throw invalid(FROM)
        val q =
            single(list, Q)?.let {
                if (it.length > MAX_Q || JsonBody.hasControlCharacter(it)) throw invalid(Q)
                it.trim().ifEmpty { null }
            }
        return refunds.list(list, AdvanceRefundFilter(advance, supplier, bank, statuses, from, to, q))
    }

    @RequiresPermission(PayPermissions.ADVANCE_READ)
    @GetMapping("$PATH/{id}")
    @Operation(operationId = "getAdvanceRefund", summary = "UC-PAY-032: See an advance's refund with its entry")
    fun get(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
    ): ResponseEntity<AdvanceRefundResponse> = answer(refunds.get(uuid(id)))

    @RequiresPermission(PayPermissions.ADVANCE_REFUND_CREATE)
    @PostMapping(PATH)
    @Operation(
        operationId = "createAdvanceRefund",
        summary = "UC-PAY-033: Record an advance's refund into a bank account, optionally from a bank statement line",
        responses = [
            ApiResponse(
                responseCode = "201",
                description = "The posted refund",
                headers = [
                    Header(name = HttpHeaders.LOCATION, schema = Schema(type = "string")),
                    Header(name = HttpHeaders.ETAG, schema = Schema(type = "string")),
                ],
                content = [Content(schema = Schema(implementation = AdvanceRefundResponse::class))],
            ),
        ],
    )
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AdvanceRefundRequest::class))])
    fun create(
        @Parameter(description = "A UUID chosen by the client for this attempt", required = true)
        @RequestHeader(name = Idempotency.HEADER, required = false) key: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<JsonNode> {
        val command = parse(body)
        val answer =
            idempotency.run(key, "POST", PATH, body, session.userId) {
                val created = refunds.record(command, session)
                Created(
                    201,
                    mapOf(HttpHeaders.LOCATION to "$PATH/${created.id}", HttpHeaders.ETAG to IfMatch.etag(created.version)),
                    created,
                )
            }
        return answer.toResponseEntity()
    }

    @RequiresPermission(PayPermissions.ADVANCE_REFUND_VOID)
    @PostMapping("$PATH/{id}/void")
    @Operation(operationId = "voidAdvanceRefund", summary = "UC-PAY-034: Void an advance's refund, not one the caller recorded")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = AdvanceRefundVoidRequest::class))])
    fun void(
        @Parameter(schema = Schema(type = "string", format = "uuid")) @PathVariable id: String,
        @Parameter(description = "The version the client read, quoted: `\"1\"`", required = true)
        @RequestHeader(name = HttpHeaders.IF_MATCH, required = false) ifMatch: String?,
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): ResponseEntity<AdvanceRefundResponse> {
        val refundId = uuid(id)
        val fields = JsonBody.of(body, REASON)
        val reason = fields.string(REASON, required = true, maxLength = MAX_TEXT, trim = true, singleLine = true)
        fields.validate()
        val version = IfMatch.parse(ifMatch)
        return answer(refunds.void(refundId, version, checkNotNull(reason), session))
    }

    /** UC-PAY-033 E2: every fault of the body in one answer. */
    private fun parse(body: JsonNode?): AdvanceRefundCommand {
        val fields = JsonBody.of(body, ADVANCE_ID, BANK_ACCOUNT_ID, REFUND_DATE, AMOUNT, REFERENCE, STATEMENT_LINE_ID)
        val advance = fields.uuid(ADVANCE_ID)
        val bank = fields.uuid(BANK_ACCOUNT_ID)
        val date = body?.get(REFUND_DATE)?.takeUnless { it.isNull }?.let { fields.date(REFUND_DATE) }
        val amount = fields.integer(AMOUNT, 1, MAX_AMOUNT)
        val reference = fields.string(REFERENCE, required = true, maxLength = MAX_REFERENCE, trim = true, singleLine = true)
        val line = fields.optionalUuid(STATEMENT_LINE_ID)
        fields.validate()
        return AdvanceRefundCommand(
            advanceId = checkNotNull(advance),
            bankAccountId = checkNotNull(bank),
            refundDate = date,
            amount = checkNotNull(amount),
            reference = checkNotNull(reference),
            statementLineId = line,
        )
    }

    private fun single(
        list: ListRequest,
        name: String,
    ): String? =
        list.filter(name).let {
            if (it.size > 1) throw invalid(name)
            it.firstOrNull()
        }

    private fun date(
        list: ListRequest,
        name: String,
    ): LocalDate? =
        single(list, name)?.let {
            if (!DATE_FORMAT.matches(it)) throw invalid(name)
            runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(name)
        }

    private fun answer(refund: AdvanceRefundResponse): ResponseEntity<AdvanceRefundResponse> =
        ResponseEntity.ok().header(HttpHeaders.ETAG, IfMatch.etag(refund.version)).body(refund)

    private fun uuid(text: String): UUID = JsonBody.parseUuid(text) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/advance-refunds"
        const val ADVANCE_ID = "advanceId"
        const val SUPPLIER_ID = "supplierId"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val STATUS = "status"
        const val FROM = "from"
        const val TO = "to"
        const val Q = "q"
        const val REFUND_DATE = "refundDate"
        const val AMOUNT = "amount"
        const val REFERENCE = "reference"
        const val STATEMENT_LINE_ID = "statementLineId"
        const val REASON = "reason"
        const val MAX_Q = 50
        const val MAX_TEXT = 500
        const val MAX_REFERENCE = 40
        const val MAX_AMOUNT = 1_000_000_000_000L
        val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
