package com.bbacore.ledger.jrn

import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.EntryState
import com.bbacore.ledger.api.PostedEntry
import com.bbacore.ledger.api.PostedLine
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.VoidedEntry
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

/**
 * ADR-0016: a module's posting runs the code of a manual entry (UC-JRN-001) and a module's void the code of UC-JRN-004, in the
 * caller's transaction. The entry carries its document; the origin follows from the document's type.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
internal class JdbcPostings(
    private val journal: JournalService,
    private val jdbc: JdbcClient,
) : Postings {
    override fun post(command: PostingCommand): PostedEntry =
        journal.postEntry(
            EntrySpec(
                type = command.type,
                origin = command.document.type.origin.name,
                date = command.date,
                concept = command.concept,
                reference = command.reference,
                lines =
                    command.lines.map {
                        LineCommand(
                            accountId = it.accountId,
                            description = it.description,
                            debit = it.debit,
                            credit = it.credit,
                            branchId = it.branchId,
                            costCenterId = it.costCenterId,
                            businessLineId = it.businessLineId,
                            projectId = it.projectId,
                            copied = it.copied,
                        )
                    },
                document = command.document,
                actor = command.actor,
                purpose = command.purpose,
            ),
        )

    override fun voidFor(
        document: DocumentRef,
        reason: String,
        actor: UUID,
    ): List<VoidedEntry> =
        journal.liveEntriesOf(document).map { journal.reverse(it, expectedVersion = null, reason = reason, actor = actor) }

    override fun voidPurposes(
        document: DocumentRef,
        purposes: Set<PostingPurpose>,
        reason: String,
        actor: UUID,
    ): List<VoidedEntry> =
        journal
            .liveEntriesOf(document)
            .filter { entry -> purposes.any { it.name == entry.document?.purpose } }
            .map { journal.reverse(it, expectedVersion = null, reason = reason, actor = actor) }

    override fun checkVoid(
        document: DocumentRef,
        keepDate: Boolean,
    ) = journal.checkVoid(document, keepDate)

    override fun checkPeriod(date: LocalDate) {
        journal.checkPeriod(date)
    }

    override fun postingDate(date: LocalDate): LocalDate = journal.postingDate(date)

    override fun states(ids: Collection<UUID>): Map<UUID, EntryState> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT e.id, e.number, e.status, e.entry_date, r.id AS reversal_id, r.number AS reversal_number FROM journal_entry e " +
                    "LEFT JOIN journal_entry r ON r.tenant_id = e.tenant_id AND r.id = e.reversed_by " +
                    "WHERE e.tenant_id = :tenant AND e.id = ANY(:ids) ORDER BY e.id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.distinct().toTypedArray()))
            .query { rs, _ ->
                EntryState(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    rs.getString("status"),
                    rs.getObject("reversal_id", UUID::class.java),
                    rs.getString("reversal_number"),
                    rs.getObject("entry_date", LocalDate::class.java),
                )
            }.list()
            .associateBy { it.id }
    }

    override fun lockEntry(id: UUID): EntryState? =
        jdbc
            .sql(
                "SELECT e.id, e.number, e.status, e.entry_date, e.reversed_by FROM journal_entry e " +
                    "WHERE e.tenant_id = :tenant AND e.id = :id FOR NO KEY UPDATE",
            ).param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ ->
                EntryState(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    rs.getString("status"),
                    rs.getObject("reversed_by", UUID::class.java),
                    null,
                    rs.getObject("entry_date", LocalDate::class.java),
                )
            }.optional()
            .orElse(null)

    override fun lines(entryId: UUID): List<PostedLine> =
        jdbc
            .sql(
                "SELECT line_no, account_id, debit, credit, branch_id, cost_center_id, business_line_id, project_id " +
                    "FROM journal_entry_line WHERE tenant_id = :tenant AND entry_id = :entry ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("entry", entryId)
            .query { rs, _ ->
                PostedLine(
                    lineNo = rs.getInt("line_no"),
                    accountId = rs.getObject("account_id", UUID::class.java),
                    debit = rs.getLong("debit"),
                    credit = rs.getLong("credit"),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    costCenterId = rs.getObject("cost_center_id", UUID::class.java),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                    projectId = rs.getObject("project_id", UUID::class.java),
                )
            }.list()
}
