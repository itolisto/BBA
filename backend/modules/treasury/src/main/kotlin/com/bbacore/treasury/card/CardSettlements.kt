package com.bbacore.treasury.card

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.AccountLines
import com.bbacore.ledger.api.BookLineRef
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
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
import com.bbacore.treasury.api.BankAccounts
import com.bbacore.treasury.rec.LineClaims
import com.bbacore.treasury.rec.LineMatchRef
import com.bbacore.treasury.rec.Lock
import com.bbacore.treasury.rec.MatchService
import com.bbacore.treasury.rec.StatementLineKind
import com.bbacore.treasury.rec.StatementReads
import com.bbacore.treasury.tre.BankAccountService
import com.bbacore.treasury.tre.TreErrorCode
import com.bbacore.treasury.tre.TrePermissions
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

// ---- models -----------------------------------------------------------------------------------------------------------------

internal enum class CardSettlementStatus { REGISTRADA, ANULADA }

@Schema(description = "A bank account as a card settlement shows it")
internal data class SettlementBankAccountRef(
    val id: UUID,
    val name: String,
    val bankName: String,
    val active: Boolean,
)

@Schema(description = "The settlement's journal entry")
internal data class SettlementEntryRef(
    val id: UUID,
    val number: String,
    @field:Schema(allowableValues = ["POSTED", "VOIDED"]) val status: String,
)

@Schema(description = "The reversal of the settlement's entry, once voided")
internal data class SettlementReversalRef(
    val id: UUID,
    val number: String,
)

@Schema(description = "The payout line of a bank statement the settlement was recorded from")
internal data class SettlementLineRef(
    val id: UUID,
    val statementId: UUID,
)

@Schema(description = "A card processor's payout (UC-TRE-015..018)")
internal data class CardSettlementResponse(
    val id: UUID,
    val version: Long,
    val createdAt: Instant,
    val createdBy: UUID?,
    val updatedAt: Instant,
    val updatedBy: UUID?,
    val bankAccount: SettlementBankAccountRef,
    val date: LocalDate,
    val processor: String,
    val processorReference: String,
    @field:Schema(description = "Cents: the card sales settled") val gross: Long,
    @field:Schema(description = "Cents: the processor's commission, its IVA inside (a-31)") val fee: Long,
    @field:Schema(description = "Cents: what the bank received, gross less fee less the IVA withheld") val net: Long,
    @field:Schema(description = "Slice 14f (BR-TRE-014), cents: the IVA the processor withheld (Dr VAT_WITHHELD_RECEIVED); 0 when none")
    val vatWithheld: Long,
    val concept: String,
    val branch: DimensionRef?,
    val costCenter: DimensionRef?,
    val businessLine: DimensionRef?,
    val project: DimensionRef?,
    val status: CardSettlementStatus,
    val entry: SettlementEntryRef,
    val reversal: SettlementReversalRef?,
    val statementLine: SettlementLineRef,
    @field:Schema(description = "The live match of its entry's bank line, else null") val match: LineMatchRef?,
    val voidReason: String?,
    val voidedAt: Instant?,
    val voidedBy: UUID?,
    @field:Schema(description = "The name of the person who voided it, when known") val voidedByName: String?,
)

@Schema(description = "The body of UC-TRE-015")
internal data class CardSettlementRequest(
    @field:Schema(description = "The payout line (above zero) of an imported statement") val statementLineId: UUID,
    @field:Schema(description = "The line's statement's bank account") val bankAccountId: UUID,
    @field:Schema(description = "From the line's date to its statement's month end, not after today") val date: LocalDate,
    @field:Schema(maxLength = 80) val processor: String,
    @field:Schema(maxLength = 30) val processorReference: String,
    @field:Schema(description = "Cents, 1 to 1 000 000 000 000") val gross: Long,
    @field:Schema(description = "Cents, 0 or more, below gross") val fee: Long,
    @field:Schema(
        description = "Slice 14f: cents, 0 or more (absent or null is 0), the IVA the processor withheld; the fee plus it below gross",
    ) val vatWithheld: Long?,
    @field:Schema(maxLength = 200) val concept: String,
    val branchId: UUID?,
    val costCenterId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
)

@Schema(description = "The body of UC-TRE-018")
internal data class VoidCardSettlementRequest(
    @field:Schema(maxLength = 500) val reason: String,
)

/** A valid body of UC-TRE-015. */
internal class CardSettlementCommand(
    val statementLineId: UUID,
    val bankAccountId: UUID,
    val date: LocalDate,
    val processor: String,
    val processorReference: String,
    val gross: Long,
    val fee: Long,
    val vatWithheld: Long,
    val concept: String,
    val dimensions: Map<DimensionKind, UUID>,
) {
    val net: Long get() = gross - fee - vatWithheld
}

/** The filters of UC-TRE-016, already checked by the controller. */
internal class SettlementFilter(
    val bankAccountId: UUID?,
    val from: LocalDate?,
    val to: LocalDate?,
    val processor: String?,
    val statuses: List<CardSettlementStatus>,
)

// ---- service ----------------------------------------------------------------------------------------------------------------

/**
 * UC-TRE-015..018: the card processors' payouts (BR-TRE-014). A settlement is recorded only from its payout line and matched with
 * it at once (BR-TRE-015); its entry is posted through `ledger.api.Postings` in the same transaction. Lock order of a record
 * ("Entities", "Lock order of 10a"): the bank account (`markUsed` on its first movement, else `FOR SHARE`), the statement the
 * line is matched in (its previous `FOR SHARE`, then itself `FOR NO KEY UPDATE`), the line `FOR UPDATE`, the company's settlement
 * lock, the balances read, then what the posting locks. Of a void: the settlement `FOR NO KEY UPDATE`, the removal of its match
 * (UC-TRE-018, the caller's decision: the bank account, the statement, the match and its line), the company's settlement lock,
 * then `Postings.voidFor` (the period shared, the `RV` counter, the entry, `EntryVoidHolds`).
 */
@Service
internal class CardSettlementService(
    private val jdbc: JdbcClient,
    private val reads: StatementReads,
    private val matches: MatchService,
    private val claims: LineClaims,
    private val bankAccounts: BankAccounts,
    private val accountLines: AccountLines,
    private val systemAccounts: SystemAccounts,
    private val dimensions: Dimensions,
    private val postings: Postings,
    private val actors: ActorDirectory,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    private class Row(
        val id: UUID,
        val bankAccountId: UUID,
        val date: LocalDate,
        val processor: String,
        val processorReference: String,
        val gross: Long,
        val fee: Long,
        val net: Long,
        val vatWithheld: Long,
        val concept: String,
        val dimensions: Map<DimensionKind, UUID?>,
        val statementLineId: UUID,
        val status: CardSettlementStatus,
        val entryId: UUID,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        val version: Long,
        val createdAt: Instant,
        val createdBy: UUID?,
        val updatedAt: Instant,
        val updatedBy: UUID?,
    )

    /** UC-TRE-016. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: SettlementFilter,
    ): ListResponse<CardSettlementResponse> {
        val conditions = mutableListOf("tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.bankAccountId?.let {
            conditions += "bank_account_id = :account"
            params["account"] = it
        }
        filter.from?.let {
            conditions += "settlement_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "settlement_date <= :to"
            params["to"] = it
        }
        filter.processor?.let {
            conditions += "${BankAccountService.folded("processor")} LIKE :processor ESCAPE '\\'"
            params["processor"] = BankAccountService.like(BankAccountService.fold(it))
        }
        filter.statuses.distinct().singleOrNull()?.let {
            conditions += "status = :status"
            params["status"] = it.name
        }
        val order =
            request.sort.joinToString(", ") { key ->
                val column =
                    when (key.field) {
                        "date" -> "settlement_date"
                        "gross" -> "gross"
                        else -> error("not a sortable field: ${key.field}")
                    }
                column + if (key.descending) " DESC" else " ASC"
            } + ", id" + if (request.sort.first().descending) " DESC" else " ASC"
        val rows =
            jdbc
                .sql(
                    "SELECT $COLUMNS FROM card_settlement WHERE ${conditions.joinToString(" AND ")} ORDER BY $order " +
                        "LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> row(rs) }
                .list()
        return ListResponse(responses(rows.take(request.size)), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /** UC-TRE-017. */
    @Transactional(readOnly = true)
    fun get(id: UUID): CardSettlementResponse = responses(listOf(find(id, lock = false) ?: throw notFound())).single()

    /** UC-TRE-015. Runs in the transaction of the idempotent request. */
    @Transactional
    @Suppress("CyclomaticComplexMethod", "LongMethod")
    fun record(
        command: CardSettlementCommand,
        session: CurrentSession,
    ): CardSettlementResponse {
        // E1: the endpoint asks bank_movement.create, the reconciliation asks bank.reconcile besides.
        if (TrePermissions.BANK_RECONCILE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to TrePermissions.BANK_RECONCILE))
        }
        // E3, E8: the bank account and the line of the company, in one answer with the dimension values.
        val seen = reads.bank(command.bankAccountId, Lock.NONE)
        val seenLine = reads.lines(listOf(command.statementLineId), Lock.NONE)[command.statementLineId]
        val found = dimensions.findAll(command.dimensions.mapValues { listOf(it.value) })
        val errors = mutableListOf<FieldError>()
        when {
            seen == null -> errors += FieldError(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
            !seen.active -> errors += FieldError(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_INACTIVE)
        }
        if (seenLine == null) errors += FieldError(STATEMENT_LINE_ID, FieldErrorCode.REFERENCE_NOT_FOUND)
        command.dimensions.forEach { (kind, id) ->
            if (found.getValue(kind)[id] == null) errors += FieldError(DIMENSION_FIELD.getValue(kind), FieldErrorCode.REFERENCE_NOT_FOUND)
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        val line0 = checkNotNull(seenLine)
        if (line0.bankAccountId != command.bankAccountId) {
            throw ApiException(TreErrorCode.TRE_LINE_STATUS_INVALID, mapOf("lineId" to line0.id.toString(), "reason" to OTHER_ACCOUNT))
        }

        // Step 4, in the lock order: the bank account; its first movement marks it (BR-TRE-008).
        val bank = checkNotNull(seen)
        if (!bank.hasMovements) {
            var marked = checkNotNull(bankAccounts.markUsed(bank.id, bank.ledgerAccountId, session.userId))
            // Its ledger account changed since it was read: mark it on the new one, the row now held.
            if (!marked.hasMovements && marked.active) {
                marked = checkNotNull(bankAccounts.markUsed(bank.id, marked.ledgerAccountId, session.userId))
            }
            if (!marked.hasMovements) throw field(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_INACTIVE)
        } else {
            reads.bank(bank.id, Lock.SHARE)
        }
        val held = checkNotNull(reads.bank(bank.id, Lock.NONE))
        if (!held.active) throw field(BANK_ACCOUNT_ID, FieldErrorCode.REFERENCE_INACTIVE)
        // The statement the line is matched in (departure recorded in UC-TRE-015): its own while not closed; a line carried from a
        // closed month, in the account's next statement that is not closed (BR-TRE-015, a line of a closed period).
        val target = matches.statementFor(line0)
        val (row, _) = matches.lockStatement(target.id)
        matches.openForMatching(row) // E8
        val line = checkNotNull(reads.lines(listOf(line0.id), Lock.UPDATE)[line0.id])
        matches.checkLine(row, line) // E8: matched, discarded
        // E8: the opening line is no payout; a line whose settlement's match was removed (UC-TRE-023) keeps that settlement
        // (one live settlement per line, card_settlement_line_uq; db-reviewer 2026-11-26, B1 and W3), and one that gave a live bank
        // movement (UC-TRE-012) keeps that movement (BR-TRE-016).
        if (line.kind == StatementLineKind.SALDO_INICIAL) {
            throw ApiException(TreErrorCode.TRE_LINE_STATUS_INVALID, mapOf("lineId" to line.id.toString(), "reason" to OPENING))
        }
        matches.postedFrom(line)?.let { document ->
            throw matches.posted(line, document, if (document.first == KIND) SETTLED else MatchService.POSTED)
        }
        // E10 (slice 14f): the commission and the IVA withheld leave the bank something (BR-TRE-014).
        if (command.fee + command.vatWithheld >= command.gross) {
            throw ApiException(
                TreErrorCode.TRE_SETTLEMENT_VAT_WITHHELD_TOO_HIGH,
                mapOf(
                    "gross" to command.gross,
                    "fee" to command.fee,
                    "vatWithheld" to command.vatWithheld,
                    "max" to command.gross - command.fee - 1,
                ),
            )
        }
        if (line.amount <= 0 || line.amount != command.net) {
            throw ApiException(
                TreErrorCode.TRE_LINE_AMOUNT_MISMATCH,
                mapOf("lineAmount" to line.amount, "amount" to command.net, "kind" to KIND),
            )
        }
        // BR-TRE-015: within the month of the statement it is matched in, not before the line (a carried line is dated in the later
        // month) and not after today; the window UC-TRE-012 shares.
        val window = row.lineDateWindow(line.date, BusinessDate.today(clock))
        if (command.date !in window) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors =
                    listOf(
                        FieldError(
                            DATE,
                            FieldErrorCode.OUT_OF_RANGE,
                            mapOf("min" to window.start.toString(), "max" to window.endInclusive.toString()),
                        ),
                    ),
            )
        }
        // E6: the roles' accounts (BR-COA-007); the commission's only when there is one (A1).
        val receivable = systemAccounts.accountFor(ROLE_RECEIVABLES) ?: throw missing(ROLE_RECEIVABLES)
        val feeAccount = if (command.fee > 0) systemAccounts.accountFor(ROLE_FEES) ?: throw missing(ROLE_FEES) else null
        val vatAccount =
            if (command.vatWithheld > 0) systemAccounts.accountFor(ROLE_VAT_WITHHELD) ?: throw missing(ROLE_VAT_WITHHELD) else null
        // E5: the company's settlements one at a time, then the card receivables still unsettled (BR-TRE-014).
        lockSettlements()
        val available = minOf(accountLines.balance(receivable, command.date), accountLines.balance(receivable, null))
        if (command.gross > available) {
            // The account's balance only for who reads balances (report.read, the fix round of 10a, security review INFO-4).
            throw ApiException(
                TreErrorCode.TRE_CARD_SETTLEMENT_ABOVE_RECEIVABLE,
                if (REPORT_READ in session.permissions) {
                    mapOf("gross" to command.gross, "available" to available)
                } else {
                    mapOf("gross" to command.gross)
                },
            )
        }

        // Step 5: the entry (UC-JRN-001's checks, E7), the settlement, its match.
        fun posting(
            account: UUID,
            debit: Long,
            credit: Long,
        ) = PostingLine(
            accountId = account,
            debit = debit,
            credit = credit,
            branchId = command.dimensions[DimensionKind.BRANCH],
            costCenterId = command.dimensions[DimensionKind.COST_CENTER],
            businessLineId = command.dimensions[DimensionKind.BUSINESS_LINE],
            projectId = command.dimensions[DimensionKind.PROJECT],
        )
        val now = clock.instant()
        val id = UuidV7.generate(now)
        // Slice 13b: a settlement is matched with its payout line in the line's month (BR-TRE-015), so it posts on its own date or
        // not at all (the strict check, not Postings.post's late posting, BR-JRN-018).
        postings.checkPeriod(command.date)
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.CARD_SETTLEMENT, id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = command.date,
                    concept = command.concept,
                    reference = command.processorReference,
                    lines =
                        listOfNotNull(
                            posting(held.ledgerAccountId, command.net, 0),
                            feeAccount?.let { posting(it, command.fee, 0) },
                            vatAccount?.let { posting(it, command.vatWithheld, 0) },
                            posting(receivable, 0, command.gross),
                        ),
                    actor = session.userId,
                ),
            )
        jdbc
            .sql(
                "INSERT INTO card_settlement (id, tenant_id, bank_account_id, settlement_date, processor, processor_reference, gross, " +
                    "fee, " +
                    "net, concept, branch_id, cost_center_id, business_line_id, project_id, statement_line_id, receivable_account_id, " +
                    "fee_account_id, vat_withheld, vat_withheld_account_id, entry_id, created_at, created_by, updated_at, updated_by) " +
                    "VALUES (:id, :tenant, :bank, :date, " +
                    ":processor, :reference, :gross, :fee, :net, :concept, :branch, :costCenter, :businessLine, :project, :line, " +
                    ":receivable, :feeAccount, :vatWithheld, :vatAccount, :entry, :now, :user, :now, :user)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("bank", held.id)
            .param("date", command.date)
            .param("processor", command.processor)
            .param("reference", command.processorReference)
            .param("gross", command.gross)
            .param("fee", command.fee)
            .param("net", command.net)
            .param("concept", command.concept)
            .param("branch", command.dimensions[DimensionKind.BRANCH])
            .param("costCenter", command.dimensions[DimensionKind.COST_CENTER])
            .param("businessLine", command.dimensions[DimensionKind.BUSINESS_LINE])
            .param("project", command.dimensions[DimensionKind.PROJECT])
            .param("line", line.id)
            .param("receivable", receivable)
            .param("feeAccount", feeAccount)
            .param("vatWithheld", command.vatWithheld)
            .param("vatAccount", vatAccount)
            .param("entry", entry.id)
            .param("now", now.toSqlTimestamp())
            .param("user", session.userId)
            .update()
        val first = checkNotNull(accountLines.find(listOf(BookLineRef(entry.id, 1)))[BookLineRef(entry.id, 1)])
        matches.insertMatch(row, listOf(line), listOf(first), line.amount, session.userId)
        // BR-TRE-016: the payout line's claim for the settlement (its void releases it, UC-TRE-018).
        claims.claim(line.id, DocumentRef(DocumentType.CARD_SETTLEMENT, id), entry.id, session.userId)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "card_settlement.create",
                entityType = ENTITY,
                entityId = id,
                after =
                    linkedMapOf(
                        "bankAccount" to held.name,
                        "processor" to command.processor,
                        "processorReference" to command.processorReference,
                        "gross" to command.gross,
                        "fee" to command.fee,
                        "vatWithheld" to command.vatWithheld,
                        "net" to command.net,
                        "entry" to entry.number,
                    ),
            ),
        )
        return get(id)
    }

    /** UC-TRE-018. */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): CardSettlementResponse {
        val row = find(id, lock = true) ?: throw notFound() // E2
        refuseVoidByAuthor(DocumentType.CARD_SETTLEMENT, row.createdBy, session.userId) // E5, BR-APR-007
        if (row.status != CardSettlementStatus.REGISTRADA) {
            throw ApiException(TreErrorCode.TRE_CARD_SETTLEMENT_STATUS_INVALID, mapOf("status" to row.status.name)) // E3
        }
        if (row.version != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to row.version)) // E7
        // The caller's decision of 2026-11-26 (departure recorded in UC-TRE-018): the void removes its line's live match in an open
        // statement; one in a closed statement stays, and the ledger's hold refuses the void below (E8, BR-TRE-013) unless the
        // reversal is dated after that statement's month (a void across a closed month, BR-JRN-019; conflict #14): the closed month
        // keeps the settlement as it matched it, and the reversal is a new book item of its own month.
        matches.releaseForVoid(BookLineRef(row.entryId, 1), reason, session)
        lockSettlements()
        val voided = postings.voidFor(DocumentRef(DocumentType.CARD_SETTLEMENT, id), reason, session.userId) // E4, E8
        check(voided.size == 1) { "a registered settlement has exactly one live entry (the database checks it at commit)" }
        // A match of its line made while the void waited for the entry (db-reviewer 2026-11-26, W1): the entry is now held, so no
        // other can start; the void is refused with a code (try again) rather than at commit. A match of a closed statement that the
        // hold let stay (conflict #14) is not one.
        matches.liveOpenMatchOf(BookLineRef(row.entryId, 1))?.let {
            throw ApiException(TreErrorCode.TRE_MATCH_STATUS_INVALID, mapOf("status" to "ACTIVA", "matchId" to it.toString()))
        }
        // BR-TRE-016: the payout line is free again (the claim's row locked, never the line).
        check(
            claims.release(DocumentRef(DocumentType.CARD_SETTLEMENT, id), session.userId),
        ) { "a registered settlement holds its line's claim" }
        val now = clock.instant().toSqlTimestamp()
        val updated =
            jdbc
                .sql(
                    "UPDATE card_settlement SET status = 'ANULADA', void_reason = :reason, voided_at = :now, voided_by = :user, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'REGISTRADA'",
                ).param("reason", reason)
                .param("now", now)
                .param("user", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the settlement was locked, so the conditional update must find it" }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "card_settlement.void",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("status" to CardSettlementStatus.REGISTRADA.name, "entry" to voided.single().number),
                after =
                    mapOf(
                        "status" to CardSettlementStatus.ANULADA.name,
                        "reason" to reason,
                        "reversal" to voided.single().reversalNumber,
                    ),
            ),
        )
        return get(id)
    }

    // ---- shared -------------------------------------------------------------------------------------------------------------

    /** The company's card settlements one at a time ("Lock order of 10a", 5), until the end of the transaction. */
    private fun lockSettlements() {
        jdbc
            .sql("SELECT pg_advisory_xact_lock(hashtextextended('treasury.card-settlement:' || CAST(:tenant AS text), 0))")
            .param("tenant", TenantContext.require())
            .query { _, _ -> 1 }
            .single()
    }

    private fun find(
        id: UUID,
        lock: Boolean,
    ): Row? =
        jdbc
            .sql("SELECT $COLUMNS FROM card_settlement WHERE tenant_id = :tenant AND id = :id" + if (lock) " FOR NO KEY UPDATE" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> row(rs) }
            .optional()
            .orElse(null)

    private fun row(rs: ResultSet): Row =
        Row(
            id = rs.getObject("id", UUID::class.java),
            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
            date = rs.getObject("settlement_date", LocalDate::class.java),
            processor = rs.getString("processor"),
            processorReference = rs.getString("processor_reference"),
            gross = rs.getLong("gross"),
            fee = rs.getLong("fee"),
            net = rs.getLong("net"),
            vatWithheld = rs.getLong("vat_withheld"),
            concept = rs.getString("concept"),
            dimensions = DIMENSION_COLUMN.mapValues { (_, column) -> rs.getObject(column, UUID::class.java) },
            statementLineId = rs.getObject("statement_line_id", UUID::class.java),
            status = CardSettlementStatus.valueOf(rs.getString("status")),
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

    /** The page's rows with what they name, in one read per kind of reference. */
    private fun responses(rows: List<Row>): List<CardSettlementResponse> {
        if (rows.isEmpty()) return emptyList()
        val tenant = TenantContext.require()
        val banks =
            jdbc
                .sql("SELECT id, name, bank_name, active FROM bank_account WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
                .param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *rows.map { it.bankAccountId }.distinct().toTypedArray()))
                .query { rs, _ ->
                    SettlementBankAccountRef(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("name"),
                        rs.getString("bank_name"),
                        rs.getBoolean("active"),
                    )
                }.list()
                .associateBy { it.id }
        val lines =
            jdbc
                .sql("SELECT id, statement_id FROM bank_statement_line WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
                .param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *rows.map { it.statementLineId }.distinct().toTypedArray()))
                .query { rs, _ -> SettlementLineRef(rs.getObject("id", UUID::class.java), rs.getObject("statement_id", UUID::class.java)) }
                .list()
                .associateBy { it.id }
        // The live match of each entry's line 1, the bank's (bank_match_item_line_uq).
        val matched =
            jdbc
                .sql(
                    "SELECT i.entry_id, m.id, m.statement_id, s.year, s.month FROM bank_match_item i " +
                        "JOIN bank_match m ON m.tenant_id = i.tenant_id AND m.id = i.match_id " +
                        "JOIN bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id " +
                        "WHERE i.tenant_id = :tenant AND i.entry_id = ANY(:entries) AND i.line_no = 1 AND i.active ORDER BY i.entry_id",
                ).param("tenant", tenant)
                .param("entries", SqlArrayValue("uuid", *rows.map { it.entryId }.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("entry_id", UUID::class.java) to
                        LineMatchRef(
                            rs.getObject("id", UUID::class.java),
                            rs.getObject("statement_id", UUID::class.java),
                            rs.getInt("year"),
                            rs.getInt("month"),
                        )
                }.list()
                .toMap()
        val values = dimensions.findAll(DIMENSION_COLUMN.keys.associateWith { kind -> rows.mapNotNull { it.dimensions[kind] }.distinct() })
        val entries = postings.states(rows.map { it.entryId })
        val people = actors.namesOf(rows.mapNotNull { it.voidedBy }.toSet())
        return rows.map { row ->
            val entry = checkNotNull(entries[row.entryId]) { "a settlement's entry exists (a foreign key)" }

            fun value(kind: DimensionKind) = row.dimensions[kind]?.let { values.getValue(kind)[it] }
            CardSettlementResponse(
                id = row.id,
                version = row.version,
                createdAt = row.createdAt,
                createdBy = row.createdBy,
                updatedAt = row.updatedAt,
                updatedBy = row.updatedBy,
                bankAccount = banks.getValue(row.bankAccountId),
                date = row.date,
                processor = row.processor,
                processorReference = row.processorReference,
                gross = row.gross,
                fee = row.fee,
                net = row.net,
                vatWithheld = row.vatWithheld,
                concept = row.concept,
                branch = value(DimensionKind.BRANCH),
                costCenter = value(DimensionKind.COST_CENTER),
                businessLine = value(DimensionKind.BUSINESS_LINE),
                project = value(DimensionKind.PROJECT),
                status = row.status,
                entry = SettlementEntryRef(entry.id, entry.number, entry.status),
                reversal = entry.reversalId?.let { SettlementReversalRef(it, checkNotNull(entry.reversalNumber)) },
                statementLine = lines.getValue(row.statementLineId),
                match = matched[row.entryId],
                voidReason = row.voidReason,
                voidedAt = row.voidedAt,
                voidedBy = row.voidedBy,
                voidedByName = row.voidedBy?.let { people[it] },
            )
        }
    }

    private fun field(
        name: String,
        code: FieldErrorCode,
    ) = ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(name, code)))

    private fun missing(role: String) = ApiException(TreErrorCode.TRE_SYSTEM_ACCOUNT_MISSING, mapOf("role" to role))

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val ENTITY = "card_settlement"
        const val ENTRY_TYPE = "IN"
        const val KIND = "CARD_SETTLEMENT"
        const val OTHER_ACCOUNT = "OTHER_ACCOUNT"
        const val OPENING = "OPENING"
        const val SETTLED = "SETTLED"
        const val REPORT_READ = "report.read"
        const val ROLE_RECEIVABLES = "CARD_RECEIVABLES"
        const val ROLE_FEES = "CARD_FEES"
        const val ROLE_VAT_WITHHELD = "VAT_WITHHELD_RECEIVED"
        const val BANK_ACCOUNT_ID = "bankAccountId"
        const val STATEMENT_LINE_ID = "statementLineId"
        const val DATE = "date"

        /** The body field of each dimension kind, in the order of the journal's lines. */
        val DIMENSION_FIELD =
            linkedMapOf(
                DimensionKind.BRANCH to "branchId",
                DimensionKind.COST_CENTER to "costCenterId",
                DimensionKind.BUSINESS_LINE to "businessLineId",
                DimensionKind.PROJECT to "projectId",
            )
        private val DIMENSION_COLUMN =
            linkedMapOf(
                DimensionKind.BRANCH to "branch_id",
                DimensionKind.COST_CENTER to "cost_center_id",
                DimensionKind.BUSINESS_LINE to "business_line_id",
                DimensionKind.PROJECT to "project_id",
            )
        private const val COLUMNS =
            "id, bank_account_id, settlement_date, processor, processor_reference, gross, fee, net, vat_withheld, concept, branch_id, " +
                "cost_center_id, " +
                "business_line_id, project_id, statement_line_id, status, entry_id, void_reason, voided_at, voided_by, version, " +
                "created_at, " +
                "created_by, updated_at, updated_by"
    }
}
