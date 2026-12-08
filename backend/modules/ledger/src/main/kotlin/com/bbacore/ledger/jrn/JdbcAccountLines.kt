package com.bbacore.ledger.jrn

import com.bbacore.ledger.api.AccountLines
import com.bbacore.ledger.api.BookLine
import com.bbacore.ledger.api.BookLineRef
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/**
 * `ledger.api.AccountLines` over the journal (UseCase-TRE.md, "What 10a asks of the ledger"), in the caller's transaction. The
 * account's lines are read through `journal_entry_line_account_book_idx (tenant_id, account_id, entry_date, posting_seq, line_no)`;
 * named lines through `journal_entry_line_entry_uq (tenant_id, entry_id, line_no)`.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcAccountLines(
    private val jdbc: JdbcClient,
) : AccountLines {
    private class EntryRow(
        val number: String,
        val status: String,
        val origin: String,
        val type: String,
        val documentType: String?,
        val documentId: UUID?,
        val reference: String?,
        val concept: String?,
        val counterpartId: UUID?,
        val counterpartDate: LocalDate?,
    )

    override fun balance(
        accountId: UUID,
        through: LocalDate?,
    ): Long {
        val dated = if (through == null) "" else " AND entry_date <= :through"
        var statement =
            jdbc
                .sql(
                    "SELECT coalesce(sum(debit), 0) - coalesce(sum(credit), 0) FROM journal_entry_line " +
                        "WHERE tenant_id = :tenant AND account_id = :account$dated",
                ).param("tenant", TenantContext.require())
                .param("account", accountId)
        if (through != null) statement = statement.param("through", through)
        return statement.query(Long::class.java).single()
    }

    override fun lock(lines: Collection<BookLineRef>): Map<BookLineRef, BookLine> = read(lines, lock = true)

    override fun find(lines: Collection<BookLineRef>): Map<BookLineRef, BookLine> = read(lines, lock = false)

    /**
     * The entries first (locked `FOR SHARE` in id order when [lock]: the state comes from the locking read itself, so a void that
     * committed while this waited is seen), then their named lines, which never change.
     */
    private fun read(
        refs: Collection<BookLineRef>,
        lock: Boolean,
    ): Map<BookLineRef, BookLine> {
        if (refs.isEmpty()) return emptyMap()
        val tenant = TenantContext.require()
        val entries =
            jdbc
                .sql(
                    "SELECT e.id, e.number, e.status, e.origin, e.type, e.document_type, e.document_id, e.reference, e.concept, " +
                        "c.id AS counterpart_id, c.entry_date AS counterpart_date FROM journal_entry e " +
                        "LEFT JOIN journal_entry c ON c.tenant_id = e.tenant_id AND c.id = coalesce(e.reversal_of, e.reversed_by) " +
                        "WHERE e.tenant_id = :tenant AND e.id = ANY(:ids) ORDER BY e.id" + if (lock) " FOR SHARE OF e" else "",
                ).param("tenant", tenant)
                .param("ids", SqlArrayValue("uuid", *refs.map { it.entryId }.distinct().toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("id", UUID::class.java) to
                        EntryRow(
                            number = rs.getString("number"),
                            status = rs.getString("status"),
                            origin = rs.getString("origin"),
                            type = rs.getString("type"),
                            documentType = rs.getString("document_type"),
                            documentId = rs.getObject("document_id", UUID::class.java),
                            reference = rs.getString("reference"),
                            concept = rs.getString("concept"),
                            counterpartId = rs.getObject("counterpart_id", UUID::class.java),
                            counterpartDate = rs.getObject("counterpart_date", LocalDate::class.java),
                        )
                }.list()
                .toMap()
        if (entries.isEmpty()) return emptyMap()
        val wanted = refs.distinct().filter { it.entryId in entries }
        return jdbc
            .sql(
                "SELECT l.entry_id, l.line_no, l.account_id, l.entry_date, l.posting_seq, l.debit, l.credit, l.description " +
                    "FROM unnest(:entries, :lines) AS w(entry_id, line_no) " +
                    "JOIN journal_entry_line l ON l.tenant_id = :tenant AND l.entry_id = w.entry_id AND l.line_no = w.line_no " +
                    "ORDER BY l.entry_id, l.line_no",
            ).param("tenant", tenant)
            .param("entries", SqlArrayValue("uuid", *wanted.map { it.entryId }.toTypedArray()))
            .param("lines", SqlArrayValue("int4", *wanted.map { it.lineNo }.toTypedArray()))
            .query { rs, _ ->
                val entryId = rs.getObject("entry_id", UUID::class.java)
                val entry = entries.getValue(entryId)
                BookLine(
                    entryId = entryId,
                    lineNo = rs.getInt("line_no"),
                    accountId = rs.getObject("account_id", UUID::class.java),
                    date = rs.getObject("entry_date", LocalDate::class.java),
                    postingSeq = rs.getLong("posting_seq"),
                    debit = rs.getLong("debit"),
                    credit = rs.getLong("credit"),
                    description = rs.getString("description"),
                    entryNumber = entry.number,
                    entryStatus = entry.status,
                    origin = entry.origin,
                    type = entry.type,
                    documentType = entry.documentType,
                    documentId = entry.documentId,
                    reference = entry.reference,
                    concept = entry.concept,
                    counterpartEntryId = entry.counterpartId,
                    counterpartDate = entry.counterpartDate,
                )
            }.list()
            .associateBy { BookLineRef(it.entryId, it.lineNo) }
    }
}
