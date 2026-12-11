package com.bbacore.treasury.rec

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.AccountLines
import com.bbacore.ledger.api.BookLine
import com.bbacore.ledger.api.BookLineRef
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.org.api.DimensionKind
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.treasury.tre.BankMovementCommand
import com.bbacore.treasury.tre.BankMovementKind
import com.bbacore.treasury.tre.BankMovementResponse
import com.bbacore.treasury.tre.BankMovementService
import com.bbacore.treasury.tre.MovementMatchRef
import com.bbacore.treasury.tre.TreErrorCode
import com.bbacore.treasury.tre.TrePermissions
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** UC-TRE-012's body, valid: UC-TRE-007's without the bank account and the amount, which come from the line. */
internal class LineMovementCommand(
    val kind: BankMovementKind,
    val date: LocalDate?,
    val concept: String,
    val counterpartAccountId: UUID?,
    val destinationBankAccountId: UUID?,
    val bankReference: String?,
    val dimensions: Map<DimensionKind, UUID>,
)

/**
 * UC-TRE-011 (a match), UC-TRE-023 (its removal) and UC-TRE-012 (a bank movement recorded from a line and matched with it), BR-TRE-011,
 * BR-TRE-015. Lock order ("Entities", "Lock order of 10a"): the bank account, the statement `FOR NO KEY UPDATE` and its previous
 * `FOR SHARE`, the lines `FOR UPDATE` in id order (a match removed: the match `FOR UPDATE` first), the items' entries `FOR SHARE` in
 * id order (`AccountLines.lock`); a movement from a line then posts (`Postings.post`). A match posts nothing.
 */
@Service
internal class MatchService(
    private val jdbc: JdbcClient,
    private val reads: StatementReads,
    private val accountLines: AccountLines,
    private val movements: BankMovementService,
    private val claims: LineClaims,
    private val audit: AuditWriter,
    private val clock: Clock,
) {
    /** UC-TRE-011. The body's shape (E6) was checked by the controller. */
    @Transactional
    fun match(
        statementId: UUID,
        lineIds: List<UUID>,
        items: List<BookLineRef>,
        session: CurrentSession,
    ): BankMatchResponse {
        val (row, bank) = lockStatement(statementId)
        openForMatching(row) // E3
        val lines = reads.lines(lineIds, Lock.UPDATE)
        val books = accountLines.lock(items)
        // E2: a line or an item that is not of the company.
        val unknown =
            lineIds.mapIndexedNotNull { index, id ->
                FieldError("lineIds[$index]", FieldErrorCode.REFERENCE_NOT_FOUND).takeIf { id !in lines }
            } +
                items.mapIndexedNotNull { index, ref ->
                    FieldError("items[$index]", FieldErrorCode.REFERENCE_NOT_FOUND).takeIf { ref !in books }
                }
        if (unknown.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = unknown)
        lineIds.forEach { checkLine(row, lines.getValue(it)) } // E4
        val matched = liveItems(items)
        val entries = books.values.map { it.entryId }.toSet()
        items.forEach { checkItem(row, bank, books.getValue(it), it in matched, entries) } // E5
        // E7: the same cents on both sides.
        val linesTotal = lineIds.sumOf { lines.getValue(it).amount }
        val itemsTotal = items.sumOf { books.getValue(it).let { line -> line.debit - line.credit } }
        if (linesTotal != itemsTotal) {
            throw ApiException(TreErrorCode.TRE_MATCH_UNBALANCED, mapOf("linesTotal" to linesTotal, "itemsTotal" to itemsTotal))
        }
        // A5 (BR-TRE-011 as revised, the user's decision of 2026-11-27): book items alone are free within one document chain; any
        // other set needs bank.approve, checked here in the application only, after the items are held and balanced.
        val alone =
            if (lineIds.isEmpty()) {
                val chained = oneChain(items.map { books.getValue(it) })
                if (!chained && TrePermissions.BANK_APPROVE !in session.permissions) {
                    throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to TrePermissions.BANK_APPROVE))
                }
                if (chained) ALONE_CHAIN else ALONE_APPROVER
            } else {
                null
            }
        val matchId =
            insertMatch(row, lineIds.map { lines.getValue(it) }, items.map { books.getValue(it) }, linesTotal, session.userId, alone)
        return checkNotNull(reads.matchResponse(matchId))
    }

    /**
     * UC-TRE-011 A5: whether every one of [items] belongs to one document chain: all of one entry, or all of documents whose module
     * names one head (`treasury.api.BookItemChains`: a deposit and its corrections, a receipt and its returns, a supplier
     * payment and its advance's refunds). A document no module
     * answers (treasury's own, a manual entry) has no chain beyond its entry: no durable link ties a manual entry to the entry it
     * corrects (its reference is free text). An entry and its own reversal, and nothing else, are one chain too, whatever posted the
     * entry (BR-TRE-011 as revised, user decision 2026-12-07, conflict #13): the ledger vouches for the pair (`reversal_of` and
     * `reversed_by`, read with the items under their lock), since a reversal carries no document.
     */
    internal fun oneChain(items: List<BookLine>): Boolean {
        val entries = items.associateBy { it.entryId }
        if (entries.size == 1) return true
        if (entries.size == 2) {
            val (first, second) = entries.values.toList()
            if (first.counterpartEntryId == second.entryId && second.counterpartEntryId == first.entryId) return true
        }
        val documents = items.map { StatementReads.documentOf(it.documentType, it.documentId) }
        if (documents.any { it == null }) return false
        val heads = reads.chainsOf(documents.filterNotNull())
        val keys = documents.map { heads[it] }
        return keys.none { it == null } && keys.distinct().size == 1
    }

    /** UC-TRE-023. */
    @Transactional
    fun remove(
        statementId: UUID,
        matchId: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): BankMatchResponse {
        val (row, bank) = lockStatement(statementId, withPrevious = false)
        if (row.status != StatementStatus.ABIERTO) throw statusInvalid(row.status) // E3
        val match = lockMatch(row, matchId) ?: throw notFound() // E2
        if (match.first != MatchStatus.ACTIVA) {
            throw ApiException(TreErrorCode.TRE_MATCH_STATUS_INVALID, mapOf("status" to match.first.name)) // E4
        }
        if (match.second != expectedVersion) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to match.second)) // E5
        return release(row, bank, matchId, match.second, reason, session)
    }

    /**
     * UC-TRE-018 (the caller's decision of 2026-11-26): a card settlement's void removes the live match of its entry's bank line in
     * the void's transaction, as UC-TRE-023 would, with the void's reason. Locks in the order of 10a: the bank account `FOR SHARE`,
     * the match's statement (its previous `FOR SHARE`, then itself `FOR NO KEY UPDATE`), the match and its lines `FOR UPDATE`;
     * the caller holds its settlement before and posts the reversal after. A match in a `CERRADO` statement is left as it is: the
     * ledger's hold then refuses the void (`TRE_ENTRY_RECONCILED`, BR-TRE-013). A match removed meanwhile is looked up again.
     */
    @Transactional
    internal fun releaseForVoid(
        item: BookLineRef,
        reason: String,
        session: CurrentSession,
    ) {
        repeat(RELEASE_ATTEMPTS) {
            val live = liveMatchOf(item) ?: return
            val (row, bank) = lockStatement(live.second)
            if (row.status != StatementStatus.ABIERTO) return
            val match = lockMatch(row, live.first)
            if (match != null && match.first == MatchStatus.ACTIVA) {
                release(row, bank, live.first, match.second, reason, session)
                return
            }
        }
        error("the match of ${item.entryId} kept changing while its void waited")
    }

    /** The live match holding [item] and the statement it was made in, read without a lock (`bank_match_item_line_uq`). */
    internal fun liveMatchOf(item: BookLineRef): Pair<UUID, UUID>? =
        jdbc
            .sql(
                "SELECT m.id, m.statement_id FROM bank_match_item i JOIN bank_match m ON m.tenant_id = i.tenant_id AND m.id = i.match_id " +
                    "WHERE i.tenant_id = :tenant AND i.entry_id = :entry AND i.line_no = :line AND i.active",
            ).param("tenant", TenantContext.require())
            .param("entry", item.entryId)
            .param("line", item.lineNo)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getObject("statement_id", UUID::class.java) }
            .optional()
            .orElse(null)

    /**
     * The live match holding [item] in a statement that is not `CERRADO`, read without a lock. A match of a closed statement stays
     * when its entry is voided by a reversal dated after that statement's month (BR-TRE-013 as revised by conflicts #13 and #14).
     */
    internal fun liveOpenMatchOf(item: BookLineRef): UUID? =
        jdbc
            .sql(
                "SELECT m.id FROM bank_match_item i JOIN bank_match m ON m.tenant_id = i.tenant_id AND m.id = i.match_id " +
                    "JOIN bank_statement s ON s.tenant_id = m.tenant_id AND s.id = m.statement_id " +
                    "WHERE i.tenant_id = :tenant AND i.entry_id = :entry AND i.line_no = :line AND i.active AND s.status <> 'CERRADO'",
            ).param("tenant", TenantContext.require())
            .param("entry", item.entryId)
            .param("line", item.lineNo)
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .optional()
            .orElse(null)

    /** The match of [row] `FOR UPDATE`: its state and version, or null when it is not the statement's. */
    private fun lockMatch(
        row: StatementRow,
        matchId: UUID,
    ): Pair<MatchStatus, Long>? =
        jdbc
            .sql("SELECT status, version FROM bank_match WHERE tenant_id = :tenant AND id = :id AND statement_id = :statement FOR UPDATE")
            .param("tenant", TenantContext.require())
            .param("id", matchId)
            .param("statement", row.id)
            .query { rs, _ -> MatchStatus.valueOf(rs.getString("status")) to rs.getLong("version") }
            .optional()
            .orElse(null)

    /** Step 5 of UC-TRE-023 on a locked live match: removed, its lines released, the statement's version, the audit event. */
    @Suppress("LongParameterList")
    private fun release(
        row: StatementRow,
        bank: StatementBank,
        matchId: UUID,
        version: Long,
        reason: String,
        session: CurrentSession,
    ): BankMatchResponse {
        val tenant = TenantContext.require()
        val lineIds =
            jdbc
                .sql("SELECT id FROM bank_statement_line WHERE tenant_id = :tenant AND match_id = :id ORDER BY id")
                .param("tenant", tenant)
                .param("id", matchId)
                .query { rs, _ -> rs.getObject("id", UUID::class.java) }
                .list()
        val lines = reads.lines(lineIds, Lock.UPDATE)
        val before = checkNotNull(reads.matchResponse(matchId))
        val now = clock.instant()
        val updated =
            jdbc
                .sql(
                    "UPDATE bank_match SET status = 'DESHECHA', removed_at = :now, removed_by = :user, remove_reason = :reason, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND status = 'ACTIVA' AND version = :version",
                ).param("now", now.toSqlTimestamp())
                .param("user", session.userId)
                .param("reason", reason)
                .param("tenant", tenant)
                .param("id", matchId)
                .param("version", version)
                .update()
        check(updated == 1) { "the match was locked, so the conditional update must find it" }
        jdbc
            .sql(
                "UPDATE bank_statement_line SET status = 'PENDIENTE', match_id = NULL WHERE tenant_id = :tenant AND id = ANY(:ids) " +
                    "AND match_id = :match",
            ).param("tenant", tenant)
            .param("ids", SqlArrayValue("uuid", *lines.keys.toTypedArray()))
            .param("match", matchId)
            .update()
        bumpStatement(row, session.userId, now)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "bank_match.remove",
                entityType = ENTITY,
                entityId = matchId,
                before = mapOf("status" to MatchStatus.ACTIVA.name),
                after =
                    linkedMapOf(
                        "status" to MatchStatus.DESHECHA.name,
                        "bankAccount" to bank.name,
                        "year" to row.year,
                        "month" to row.month,
                        "lines" to
                            before.lines.map { mapOf("date" to it.date.toString(), "reference" to it.reference, "amount" to it.amount) },
                        "items" to
                            before.items.map {
                                mapOf("entryNumber" to it.entryNumber, "lineNo" to it.lineNo, "amount" to it.amount)
                            },
                        "total" to before.total,
                        "reason" to reason,
                    ),
            ),
        )
        // The removed match lists the lines it held (they no longer name it).
        return checkNotNull(reads.matchResponse(matchId)).copy(lines = before.lines)
    }

    /** UC-TRE-012. Runs in the transaction of the idempotent request. */
    @Transactional
    fun recordFromLine(
        statementId: UUID,
        lineId: UUID,
        command: LineMovementCommand,
        session: CurrentSession,
    ): BankMovementResponse {
        // E1: the endpoint asks bank_movement.create, the reconciliation asks bank.reconcile besides.
        if (TrePermissions.BANK_RECONCILE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to TrePermissions.BANK_RECONCILE))
        }
        val seen = reads.statement(statementId, Lock.NONE) ?: throw notFound()
        // The bank accounts the movement will lock, taken first in id order (the statement's, and a transfer's receiving one), so a
        // transfer recorded from each of two accounts' statements cannot deadlock (departure recorded in UC-TRE-012).
        val transfer = command.kind == BankMovementKind.TRANSFERENCIA
        val banks =
            reads.banks(listOfNotNull(seen.bankAccountId, command.destinationBankAccountId.takeIf { transfer }), Lock.NO_KEY_UPDATE)
        val bank = banks.getValue(seen.bankAccountId)
        if (!seen.isFirst) reads.previous(seen, Lock.SHARE)
        val row = checkNotNull(reads.statement(statementId, Lock.NO_KEY_UPDATE))
        openForMatching(row) // E4
        val line = reads.lines(listOf(lineId), Lock.UPDATE)[lineId] ?: throw notFound() // E2
        checkLine(row, line) // E4
        // E9 (BR-TRE-016): a line that gave a live movement or settlement, matched or not since, takes no second posting.
        postedFrom(line)?.let { throw posted(line, it, POSTED) }
        // E3: the kind against the line's sign.
        val amount = kotlin.math.abs(line.amount)
        if (command.kind.moneyIn != (line.amount > 0)) {
            throw ApiException(
                TreErrorCode.TRE_LINE_AMOUNT_MISMATCH,
                mapOf("lineAmount" to line.amount, "amount" to amount, "kind" to command.kind.name),
            )
        }
        // E5 (the date's window, BR-TRE-015: a carried line dated in this statement's month, never after today) and E2 (the bank's
        // reference, the line's by default), in one answer. The default date is the window's first day.
        val window = row.lineDateWindow(line.date, BusinessDate.today(clock))
        val date = command.date ?: window.start
        val errors = mutableListOf<FieldError>()
        if (date !in window) {
            errors +=
                FieldError(
                    DATE,
                    FieldErrorCode.OUT_OF_RANGE,
                    mapOf("min" to window.start.toString(), "max" to window.endInclusive.toString()),
                )
        }
        val reference = command.bankReference ?: line.reference
        when {
            reference == null -> errors += FieldError(BANK_REFERENCE, FieldErrorCode.REQUIRED)
            // A line's reference holds up to 40, a movement's up to 30: a longer one is typed shorter (departure in UC-TRE-012).
            reference.length > MOVEMENT_REFERENCE_LENGTH ->
                errors += FieldError(BANK_REFERENCE, FieldErrorCode.TOO_LONG, mapOf("max" to MOVEMENT_REFERENCE_LENGTH))
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)

        // Step 5: UC-TRE-007's record, its checks and its posting.
        val movement =
            movements.record(
                BankMovementCommand(
                    kind = command.kind,
                    bankAccountId = bank.id,
                    date = date,
                    amount = amount,
                    bankReference = checkNotNull(reference),
                    concept = command.concept,
                    counterpartAccountId = command.counterpartAccountId,
                    destinationBankAccountId = command.destinationBankAccountId,
                    dimensions = command.dimensions,
                    statementLineId = line.id,
                ),
                session,
            )
        // Step 6: the match of the line and the entry's line 1, the bank account's (BR-TRE-006).
        val first = checkNotNull(accountLines.find(listOf(BookLineRef(movement.entry.id, 1)))[BookLineRef(movement.entry.id, 1)])
        val matchId = insertMatch(row, listOf(line), listOf(first), line.amount, session.userId)
        // BR-TRE-016: the line's claim for the movement (its void releases it, UC-TRE-008).
        claims.claim(line.id, DocumentRef(DocumentType.BANK_MOVEMENT, movement.id), movement.entry.id, session.userId)
        return movement.copy(match = MovementMatchRef(matchId))
    }

    // ---- shared -------------------------------------------------------------------------------------------------------------

    /** The bank account `FOR SHARE`, the previous statement `FOR SHARE`, then the statement `FOR NO KEY UPDATE` ("Lock order of 10a"). */
    internal fun lockStatement(
        id: UUID,
        withPrevious: Boolean = true,
    ): Pair<StatementRow, StatementBank> {
        val seen = reads.statement(id, Lock.NONE) ?: throw notFound()
        val bank = checkNotNull(reads.bank(seen.bankAccountId, Lock.SHARE))
        // The statements of one account in ascending month order (db-reviewer 2026-11-26, B3): the previous one first.
        if (withPrevious && !seen.isFirst) reads.previous(seen, Lock.SHARE)
        return checkNotNull(reads.statement(id, Lock.NO_KEY_UPDATE)) to bank
    }

    /** BR-TRE-011: a statement takes a match while `ABIERTO` and its previous `CERRADO`, or as the account's first. */
    internal fun openForMatching(row: StatementRow) {
        if (row.status != StatementStatus.ABIERTO) throw statusInvalid(row.status)
        if (row.isFirst) return
        val previous = checkNotNull(reads.previous(row, Lock.SHARE)) { "a later statement has its previous (bank_statement_guard)" }
        if (previous.status != StatementStatus.CERRADO) {
            throw ApiException(
                TreErrorCode.TRE_STATEMENT_PREVIOUS_OPEN,
                mapOf("statementId" to previous.id.toString(), "year" to previous.year, "month" to previous.month),
            )
        }
    }

    /** UC-TRE-011 E4: a line of the statement's bank account, of this or an earlier statement, pending. */
    internal fun checkLine(
        row: StatementRow,
        line: LineRow,
    ) {
        val reason =
            when {
                line.bankAccountId != row.bankAccountId -> "OTHER_ACCOUNT"
                line.statementId != row.id && checkNotNull(reads.statement(line.statementId, Lock.NONE)).ordinal > row.ordinal ->
                    "LATER_STATEMENT"
                line.status == StatementLineStatus.DESCARTADA -> "DISCARDED"
                line.status == StatementLineStatus.CONCILIADA -> "MATCHED"
                else -> return
            }
        throw ApiException(TreErrorCode.TRE_LINE_STATUS_INVALID, mapOf("lineId" to line.id.toString(), "reason" to reason))
    }

    /**
     * BR-TRE-016: the live document recorded from [line], whatever its kind (a bank movement, UC-TRE-012; a card settlement,
     * UC-TRE-015; a deposit correction, UC-POS-010) and whatever became of its match (UC-TRE-023 leaves it): the line's live claim
     * (`bank_statement_line_claim`); null when none. Read under the line's lock, which every posting from it takes first. Asked only
     * by the postings: a match (UC-TRE-011) may still tie the line to its own document again.
     */
    internal fun postedFrom(line: LineRow): Pair<String, UUID>? = claims.live(line.id)

    /**
     * The statement [line] is matched in: its own while it is not `CERRADO`; a line of a closed statement (carried), the bank
     * account's first live statement after it that is not `CERRADO` (the one where matching is allowed, BR-TRE-011), else its own
     * (which then answers `TRE_STATEMENT_STATUS_INVALID`).
     */
    internal fun statementFor(line: LineRow): StatementRow {
        val own = checkNotNull(reads.statement(line.statementId, Lock.NONE))
        if (own.status != StatementStatus.CERRADO) return own
        return reads.statementsAfter(own, Lock.NONE).firstOrNull { it.status != StatementStatus.CERRADO } ?: own
    }

    /** `TRE_LINE_STATUS_INVALID` for a line already posted ([reason] `POSTED`, or `SETTLED` for a settlement's second settlement). */
    internal fun posted(
        line: LineRow,
        document: Pair<String, UUID>,
        reason: String,
    ) = ApiException(
        TreErrorCode.TRE_LINE_STATUS_INVALID,
        mapOf(
            "lineId" to line.id.toString(),
            "reason" to reason,
            "documentType" to document.first,
            "documentId" to document.second.toString(),
        ),
    )

    /**
     * UC-TRE-011 E5: a book item of the bank's ledger account ([BookLine.bookItem]), in the month, unmatched. BR-TRE-011 and
     * BR-TRE-013 as revised (user decision 2026-12-07, conflict #13): a voided entry whose reversal is dated after it is an item; in
     * a month its reversal also falls in, only together with that reversal ([entries], the entries of the match's items).
     */
    internal fun checkItem(
        row: StatementRow,
        bank: StatementBank,
        item: BookLine,
        matched: Boolean,
        entries: Set<UUID> = emptySet(),
    ) {
        val reversalInMonth = item.counterpartDate?.let { !it.isAfter(row.monthEnd) } == true
        val reason =
            when {
                item.accountId != bank.ledgerAccountId -> "NOT_BANK_ACCOUNT"
                item.origin == ORIGIN_REVERSAL && !item.bookItem -> "REVERSAL"
                item.entryStatus != BookRow.POSTED && !item.bookItem -> "VOIDED"
                item.entryStatus != BookRow.POSTED && reversalInMonth && item.counterpartEntryId !in entries -> "VOIDED"
                item.date.isAfter(row.monthEnd) -> "AFTER_MONTH"
                matched -> "MATCHED"
                else -> return
            }
        throw ApiException(
            TreErrorCode.TRE_MATCH_ITEM_INVALID,
            mapOf("entryId" to item.entryId.toString(), "lineNo" to item.lineNo, "reason" to reason),
        )
    }

    /** The items among [refs] in a live match, through `bank_match_item_line_uq`. */
    internal fun liveItems(refs: Collection<BookLineRef>): Set<BookLineRef> =
        jdbc
            .sql(
                "SELECT i.entry_id, i.line_no FROM unnest(:entries, :lines) AS w(entry_id, line_no) JOIN bank_match_item i " +
                    "ON i.tenant_id = :tenant AND i.entry_id = w.entry_id AND i.line_no = w.line_no AND i.active ORDER BY i.entry_id, i.line_no",
            ).param("tenant", TenantContext.require())
            .param("entries", SqlArrayValue("uuid", *refs.map { it.entryId }.toTypedArray()))
            .param("lines", SqlArrayValue("int4", *refs.map { it.lineNo }.toTypedArray()))
            .query { rs, _ -> BookLineRef(rs.getObject("entry_id", UUID::class.java), rs.getInt("line_no")) }
            .list()
            .toSet()

    /** Step 5 of UC-TRE-011 (and step 6 of UC-TRE-012): the match, its items, its lines `CONCILIADA`, the statement's version. */
    @Suppress("LongParameterList")
    internal fun insertMatch(
        row: StatementRow,
        lines: List<LineRow>,
        items: List<BookLine>,
        total: Long,
        actor: UUID,
        alone: String? = null,
    ): UUID {
        val tenant = TenantContext.require()
        val now = clock.instant()
        val matchId = UuidV7.generate(now)
        jdbc
            .sql(
                "INSERT INTO bank_match (id, tenant_id, statement_id, total, line_count, item_count, created_at, created_by, updated_at, " +
                    "updated_by) VALUES (:id, :tenant, :statement, :total, :lines, :items, :now, :user, :now, :user)",
            ).param("id", matchId)
            .param("tenant", tenant)
            .param("statement", row.id)
            .param("total", total)
            .param("lines", lines.size)
            .param("items", items.size)
            .param("now", now.toSqlTimestamp())
            .param("user", actor)
            .update()
        jdbc
            .sql(
                "INSERT INTO bank_match_item (id, tenant_id, match_id, entry_id, line_no, amount, entry_date) " +
                    "SELECT w.id, :tenant, :match, w.entry_id, w.line_no, w.amount, w.entry_date " +
                    "FROM unnest(:ids, :entries, :lineNos, :amounts, :dates) AS w(id, entry_id, line_no, amount, entry_date)",
            ).param("tenant", tenant)
            .param("match", matchId)
            .param("ids", SqlArrayValue("uuid", *items.map { UuidV7.generate(now) }.toTypedArray()))
            .param("entries", SqlArrayValue("uuid", *items.map { it.entryId }.toTypedArray()))
            .param("lineNos", SqlArrayValue("int4", *items.map { it.lineNo }.toTypedArray()))
            .param("amounts", SqlArrayValue("int8", *items.map { it.debit - it.credit }.toTypedArray()))
            .param("dates", SqlArrayValue("date", *items.map { java.sql.Date.valueOf(it.date) }.toTypedArray()))
            .update()
        val marked =
            jdbc
                .sql(
                    "UPDATE bank_statement_line SET status = 'CONCILIADA', match_id = :match WHERE tenant_id = :tenant AND " +
                        "id = ANY(:ids) " +
                        "AND status = 'PENDIENTE'",
                ).param("match", matchId)
                .param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *lines.map { it.id }.toTypedArray()))
                .update()
        check(marked == lines.size) { "the lines were locked pending, so the conditional update must find them" }
        bumpStatement(row, actor, now)
        val bank = checkNotNull(reads.bank(row.bankAccountId, Lock.NONE))
        audit.write(
            AuditEvent(
                actor = AuditActor.User(actor),
                action = "bank_match.create",
                entityType = ENTITY,
                entityId = matchId,
                after =
                    linkedMapOf(
                        "bankAccount" to bank.name,
                        "year" to row.year,
                        "month" to row.month,
                        "lines" to lines.map { mapOf("date" to it.date.toString(), "reference" to it.reference, "amount" to it.amount) },
                        "items" to
                            items.map {
                                mapOf("entryNumber" to it.entryNumber, "lineNo" to it.lineNo, "amount" to it.debit - it.credit)
                            },
                        "total" to total,
                    ).apply {
                        // A5: a match of book items alone says whether it was one chain's or an approver's (bank.approve).
                        if (alone != null) put("bookItemsAlone", alone)
                    },
            ),
        )
        return matchId
    }

    private fun bumpStatement(
        row: StatementRow,
        actor: UUID,
        now: Instant,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE bank_statement SET updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version AND status = 'ABIERTO'",
                ).param("now", now.toSqlTimestamp())
                .param("user", actor)
                .param("tenant", TenantContext.require())
                .param("id", row.id)
                .param("version", row.version)
                .update()
        check(updated == 1) { "the statement was locked, so the conditional update must find it" }
    }

    private fun statusInvalid(status: StatementStatus) =
        ApiException(
            TreErrorCode.TRE_STATEMENT_STATUS_INVALID,
            mapOf(
                "status" to status.name,
            ),
        )

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        const val ENTITY = "bank_match"
        const val DATE = "date"
        const val BANK_REFERENCE = "bankReference"
        const val MOVEMENT_REFERENCE_LENGTH = 30
        const val ORIGIN_REVERSAL = "REVERSAL"
        const val POSTED = "POSTED"
        const val RELEASE_ATTEMPTS = 3

        /** The audit's `bookItemsAlone` of an A5 match: within one document chain, or by a holder of `bank.approve`. */
        const val ALONE_CHAIN = "CHAIN"
        const val ALONE_APPROVER = "APPROVER"
    }
}
