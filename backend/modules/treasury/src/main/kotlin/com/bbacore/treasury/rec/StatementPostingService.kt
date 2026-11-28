package com.bbacore.treasury.rec

import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.AccountLines
import com.bbacore.ledger.api.BookLineRef
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.treasury.api.HeldStatementLine
import com.bbacore.treasury.api.StatementLineInfo
import com.bbacore.treasury.api.StatementPostings
import com.bbacore.treasury.tre.TreErrorCode
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/**
 * BR-TRE-016: the claims of the statement lines (`bank_statement_line_claim`, V20261127120100), the one place their SQL lives.
 * A document recorded from a line holds that line's claim while it is live; its void releases it. One live claim per line is the
 * partial unique index's; the application reads the live claim under the line's lock (every posting from a line takes the line
 * `FOR UPDATE` first), so two postings of one line queue on the line and the second answers `POSTED`.
 */
@Component
internal class LineClaims(
    private val jdbc: JdbcClient,
    private val clock: Clock,
) {
    /** The live claim of [lineId]: its document's type and id, or null when the line is free. */
    fun live(lineId: UUID): Pair<String, UUID>? =
        jdbc
            .sql(
                "SELECT document_type, document_id FROM bank_statement_line_claim " +
                    "WHERE tenant_id = :tenant AND statement_line_id = :line " +
                    "AND status = 'ACTIVA'",
            ).param("tenant", TenantContext.require())
            .param("line", lineId)
            .query { rs, _ -> rs.getString("document_type") to rs.getObject("document_id", UUID::class.java) }
            .optional()
            .orElse(null)

    /** The line [lineId] claimed for [document], whose entry is [entryId], by [actor]. */
    fun claim(
        lineId: UUID,
        document: DocumentRef,
        entryId: UUID,
        actor: UUID,
    ) {
        val now = clock.instant()
        jdbc
            .sql(
                "INSERT INTO bank_statement_line_claim (id, tenant_id, statement_line_id, document_type, document_id, entry_id, " +
                    "created_at, " +
                    "created_by) VALUES (:id, :tenant, :line, :type, :document, :entry, :now, :user)",
            ).param("id", UuidV7.generate(now))
            .param("tenant", TenantContext.require())
            .param("line", lineId)
            .param("type", document.type.name)
            .param("document", document.id)
            .param("entry", entryId)
            .param("now", now.toSqlTimestamp())
            .param("user", actor)
            .update()
    }

    /** [document]'s live claim released by [actor] (the row's lock, never the line's); false when it holds none. */
    fun release(
        document: DocumentRef,
        actor: UUID,
    ): Boolean =
        jdbc
            .sql(
                "UPDATE bank_statement_line_claim SET status = 'LIBERADA', released_at = :now, released_by = :user " +
                    "WHERE tenant_id = :tenant AND document_type = :type AND document_id = :document AND status = 'ACTIVA'",
            ).param("now", clock.instant().toSqlTimestamp())
            .param("user", actor)
            .param("tenant", TenantContext.require())
            .param("type", document.type.name)
            .param("document", document.id)
            .update() > 0
}

/**
 * [StatementPostings] (increment 10a-2): a document of an upper module recorded from a statement line and matched with it, in the
 * caller's transaction and in treasury's lock order (see the interface). The checks are UC-TRE-011's and UC-TRE-012's, shared with
 * [MatchService].
 */
@Service
internal class StatementPostingService(
    private val jdbc: JdbcClient,
    private val reads: StatementReads,
    private val matches: MatchService,
    private val claims: LineClaims,
    private val accountLines: AccountLines,
    private val clock: Clock,
) : StatementPostings {
    @Transactional(propagation = Propagation.MANDATORY)
    override fun lines(ids: Collection<UUID>): Map<UUID, StatementLineInfo> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT l.id, l.statement_id, s.year, s.month, l.bank_account_id, l.line_date, l.amount, l.reference " +
                    "FROM bank_statement_line l JOIN bank_statement s ON s.tenant_id = l.tenant_id AND s.id = l.statement_id " +
                    "WHERE l.tenant_id = :tenant AND l.id = ANY(:ids) ORDER BY l.id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ ->
                StatementLineInfo(
                    id = rs.getObject("id", UUID::class.java),
                    statementId = rs.getObject("statement_id", UUID::class.java),
                    year = rs.getInt("year"),
                    month = rs.getInt("month"),
                    bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
                    date = rs.getObject("line_date", java.time.LocalDate::class.java),
                    amount = rs.getLong("amount"),
                    reference = rs.getString("reference"),
                )
            }.list()
            .associateBy { it.id }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun lockLine(
        lineId: UUID,
        holdItems: Collection<BookLineRef>,
    ): HeldStatementLine {
        val (row, line) = holdLine(lineId)
        if (holdItems.isNotEmpty()) {
            val bank = checkNotNull(reads.bank(row.bankAccountId, Lock.NONE))
            val books = accountLines.lock(holdItems)
            val matched = matches.liveItems(holdItems)
            holdItems.forEach { ref ->
                val book = books[ref] ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
                matches.checkItem(row, bank, book, ref in matched) // UC-TRE-011 E5
            }
        }
        val window = row.lineDateWindow(line.date, BusinessDate.today(clock))
        return HeldStatementLine(
            id = line.id,
            statementId = row.id,
            year = row.year,
            month = row.month,
            bankAccountId = line.bankAccountId,
            date = line.date,
            amount = line.amount,
            reference = line.reference,
            windowStart = window.start,
            windowEnd = window.endInclusive,
        )
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun claimAndMatch(
        lineId: UUID,
        document: DocumentRef,
        entryId: UUID,
        items: List<BookLineRef>,
        actor: UUID,
    ): UUID {
        // The caller holds the line and its statement since lockLine: taking them again waits for nobody.
        val (row, line) = holdLine(lineId)
        val books = accountLines.find(items)
        val missing = items.filter { it !in books }
        check(missing.isEmpty()) { "the items of a posting's match are journal lines: $missing" }
        val itemsTotal = items.sumOf { books.getValue(it).let { b -> b.debit - b.credit } }
        if (itemsTotal != line.amount) {
            throw ApiException(TreErrorCode.TRE_MATCH_UNBALANCED, mapOf("linesTotal" to line.amount, "itemsTotal" to itemsTotal))
        }
        val matchId = matches.insertMatch(row, listOf(line), items.map { books.getValue(it) }, line.amount, actor)
        claims.claim(line.id, document, entryId, actor)
        return matchId
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun release(
        document: DocumentRef,
        actor: UUID,
    ): Boolean = claims.release(document, actor)

    /**
     * In treasury's order: the line's statement (its own, or for a line carried from a closed month the account's next one not
     * closed), its bank account `FOR SHARE`, its previous `FOR SHARE`, itself `FOR NO KEY UPDATE`, then the line `FOR UPDATE`, each
     * checked as UC-TRE-011 E3 and E4 and BR-TRE-016 say.
     */
    private fun holdLine(lineId: UUID): Pair<StatementRow, LineRow> {
        val seen = reads.lines(listOf(lineId), Lock.NONE)[lineId] ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val (row, _) = matches.lockStatement(matches.statementFor(seen).id)
        matches.openForMatching(row) // E3
        val line = checkNotNull(reads.lines(listOf(lineId), Lock.UPDATE)[lineId])
        matches.checkLine(row, line) // E4: matched, discarded
        if (line.kind == StatementLineKind.SALDO_INICIAL) {
            throw ApiException(TreErrorCode.TRE_LINE_STATUS_INVALID, mapOf("lineId" to line.id.toString(), "reason" to OPENING))
        }
        matches.postedFrom(line)?.let { throw matches.posted(line, it, MatchService.POSTED) } // BR-TRE-016
        return row to line
    }

    companion object {
        const val OPENING = "OPENING"
    }
}
