package com.bbacore.ledger.jrn

import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.TextFold
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.EntryVoidHolds
import com.bbacore.ledger.api.PartnerDirectory
import com.bbacore.ledger.api.PartnerKind
import com.bbacore.ledger.api.PartnerName
import com.bbacore.ledger.api.PartnerRef
import com.bbacore.ledger.api.PostedEntry
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.VoidedEntry
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.ledger.per.PeriodOpener
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.DimensionRef
import com.bbacore.org.api.Dimensions
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** The filters of the register (UC-JRN-002), already checked by the controller. */
internal data class RegisterFilter(
    val from: LocalDate,
    val to: LocalDate,
    val statuses: List<String>,
    val types: List<String>,
    val accountId: UUID?,
    val text: String?,
    /** BR-JRN-017: entries naming a partner of this kind, and with [partnerId] that partner. */
    val partnerKind: PartnerKind? = null,
    val partnerId: UUID? = null,
)

/** What [JournalService.postEntry] posts: a manual entry (no document) or a module's (ADR-0016). */
internal data class EntrySpec(
    val type: String,
    val origin: String,
    val date: LocalDate,
    val concept: String?,
    val reference: String?,
    val lines: List<LineCommand>,
    val document: DocumentRef?,
    val actor: UUID,
    /** Why the document posts this entry (one live entry per document and purpose); ignored without a document. */
    val purpose: PostingPurpose = PostingPurpose.MAIN,
    /** BR-JRN-017: a manual entry's partner, already checked and locked by [JournalService.post]; a module's posting carries none (D2). */
    val partner: PartnerRef? = null,
)

/**
 * UC-JRN-001..004. Each method is one transaction bound to the session's tenant. The books are written with plain SQL: the
 * database enforces what must always hold (balance, period, append-only lines, one reversal; migration `jrn_journal_entry`),
 * and this class checks the same things first so the answer is a code and not a database error.
 */
@Service
internal class JournalService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val numbers: NumberSequences,
    private val dimensions: Dimensions,
    private val clock: Clock,
    /** ADR-0016, amendment 2: the upper modules that may refuse a void (`treasury`'s closed reconciliations, BR-TRE-013). */
    private val voidHolds: List<EntryVoidHolds>,
    /**
     * BR-JRN-017: the company's customers and suppliers, implemented by `partners` (above `ledger`). Empty where `partners` is not
     * deployed (the ledger's own tests): then no partner can be named, and a manual entry naming one answers that it is not found.
     */
    private val partners: List<PartnerDirectory>,
    /** The recorder's name (UC-JRN-003, BR-JRN-023) and the register's search by recorder (BR-JRN-024). */
    private val actors: ActorDirectory,
    /** BR-PER-006 (slice 13a): a month that has started opens at its first posting, before the shared lock. */
    private val opener: PeriodOpener,
) {
    private class AccountRow(
        val id: UUID,
        val code: String,
        val role: String,
        val status: String,
        /** The kinds a line on the account must carry (BR-JRN-013), in the order E12 names them. */
        val required: List<DimensionKind>,
        /** BR-COA-008: the kind of partner a manual entry's line on the account names; null when none is required. */
        val partnerKind: PartnerKind?,
    )

    private class PeriodRow(
        val id: UUID,
        val status: String,
    )

    /**
     * UC-JRN-001. Joins the transaction of the idempotent request that calls it. The step numbers are the use case's.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun post(
        command: PostEntryCommand,
        session: CurrentSession,
    ): EntryResponse {
        // E19, BR-JRN-017: the partner is a customer, supplier or employee of the company, whatever its status, held shared until the commit;
        // taken before the accounts, as every writer that names a partner locks it first. Unknown or another tenant's: not found.
        command.partner?.let { partner ->
            if (partners.none { it.share(partner) }) {
                throw ApiException(
                    GenericErrorCode.VALIDATION_FAILED,
                    fieldErrors = listOf(FieldError("partner.id", FieldErrorCode.REFERENCE_NOT_FOUND)),
                )
            }
        }
        val posted =
            postEntry(
                EntrySpec(
                    type = command.type,
                    origin = ORIGIN_MANUAL,
                    date = command.date,
                    concept = command.concept ?: command.lines.firstNotNullOfOrNull { it.description },
                    reference = command.reference,
                    lines = command.lines,
                    document = null,
                    actor = session.userId,
                    partner = command.partner,
                ),
            )
        return read(posted.id, session.permissions)
    }

    /**
     * Steps 4 to 8 of UC-JRN-001, shared by a manual entry and a module's posting (ADR-0016, [JdbcPostings]): the checks, the
     * period under a shared lock, the number, the entry and its lines, the audit event. Runs in the caller's transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun postEntry(spec: EntrySpec): PostedEntry {
        // Steps 4 and 5: the amounts of each line, then the number of lines.
        spec.lines.forEachIndexed { index, line ->
            if (line.debit > 0 && line.credit > 0) throw ApiException(JrnErrorCode.JRN_LINE_BOTH_SIDES, mapOf("line" to index + 1))
            if (line.debit == 0L && line.credit == 0L) throw ApiException(JrnErrorCode.JRN_LINE_NO_AMOUNT, mapOf("line" to index + 1))
        }
        if (spec.lines.size < MIN_LINES) throw ApiException(JrnErrorCode.JRN_TOO_FEW_LINES, mapOf("minimum" to MIN_LINES))

        // Step 6: the accounts, in one query; then the dimension values, one query per kind. BR-JRN-015: the debit lines of a
        // document that copies them (a supplier payment's, from its invoices' entries) are not refused for an account or a value
        // inactive now, nor for a dimension their account requires now (since 2026-11-24); BR-JRN-016: nor are the credit lines of a
        // document that copies those (a receipt's, from its sales' entries, 2026-11-25). The document's deferred check proves the
        // copy, and the database's line guard keeps the same exemption.
        val type = spec.document?.type
        val copied =
            spec.lines.indices
                .filter {
                    type?.copiesAllLines == true ||
                        (type?.copiesDebits == true && spec.lines[it].debit > 0) ||
                        (type?.copiesCredits == true && spec.lines[it].credit > 0)
                }.toSet()
        val accounts = checkAccounts(spec.lines, copied)
        if (spec.origin == ORIGIN_MANUAL) checkPartner(spec.lines, accounts, spec.partner)
        checkDimensions(spec.lines, accounts, copied)

        // Step 7.
        val debit = spec.lines.sumOf { it.debit }
        val credit = spec.lines.sumOf { it.credit }
        if (debit != credit) throw ApiException(JrnErrorCode.JRN_ENTRY_UNBALANCED, mapOf("debit" to debit, "credit" to credit))

        // Step 8: the period under a shared lock, the number, the entry and its lines, the audit event. A document's entry posts in
        // its own month while that month is open, else in the current month dated today (BR-JRN-018, slice 13b; A-late); a manual
        // entry only on its own date.
        val (date, period) = if (spec.document != null) postingPeriod(spec.date) else spec.date to lockPeriod(spec.date)
        // BR-JRN-021: with the period locked shared (a closing's approval holds the year's open periods exclusively), a result account
        // takes no line in a year whose closing entry stands; the closing's own entries are not asked.
        if (spec.origin != ORIGIN_LEDGER) refuseResultLinesInClosedYear(date.year, spec.lines.map { accounts.getValue(it.accountId).code })
        val number = numbers.next(spec.type, date.year)
        val id =
            insertEntry(
                number = number,
                type = spec.type,
                origin = spec.origin,
                date = date,
                documentDate = spec.document?.let { spec.date },
                periodId = period.id,
                concept = spec.concept,
                total = debit,
                lineCount = spec.lines.size,
                reference = spec.reference,
                reversalOf = null,
                document = spec.document,
                actor = spec.actor,
                purpose = spec.purpose,
                partner = spec.partner,
            )
        insertLines(id, spec.lines)
        val after =
            linkedMapOf<String, Any?>(
                "number" to number,
                "date" to date.toString(),
                "total" to debit,
                "lineCount" to spec.lines.size,
                "reference" to spec.reference,
            )
        spec.partner?.let {
            after["partnerKind"] = it.kind.name
            after["partnerId"] = it.id.toString()
        }
        spec.document?.let {
            after["origin"] = spec.origin
            after["documentType"] = it.type.name
            after["documentId"] = it.id.toString()
            after["documentPurpose"] = spec.purpose.name
            after["documentDate"] = spec.date.toString()
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(spec.actor),
                action = "journal_entry.post",
                entityType = "journal_entry",
                entityId = id,
                after = after,
            ),
        )
        return PostedEntry(id, number, STATUS_POSTED, date)
    }

    /**
     * BR-JRN-021: [codes] are the accounts of the lines about to be written on a date of [year]; one of families 4 to 6 while the year's
     * closing entry stands is refused (`JRN_YEAR_CLOSED`).
     */
    private fun refuseResultLinesInClosedYear(
        year: Int,
        codes: List<String>,
    ) {
        if (codes.none { it.first() in RESULT_FAMILIES } || !yearClosed(year)) return
        throw ApiException(JrnErrorCode.JRN_YEAR_CLOSED, mapOf("year" to year))
    }

    /** [refuseResultLinesInClosedYear] for the lines already written of the entry [entryId] (a reversal's mirror). */
    private fun refuseResultLinesOfEntryInClosedYear(
        year: Int,
        entryId: UUID,
    ) {
        if (!yearClosed(year)) return
        val result =
            jdbc
                .sql(
                    "SELECT EXISTS (SELECT 1 FROM journal_entry_line l " +
                        "JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id " +
                        "WHERE l.tenant_id = :tenant AND l.entry_id = :entry AND a.family IN ('INCOME', 'COST', 'EXPENSE'))",
                ).param("tenant", TenantContext.require())
                .param("entry", entryId)
                .query(Boolean::class.java)
                .single()
        if (result) throw ApiException(JrnErrorCode.JRN_YEAR_CLOSED, mapOf("year" to year))
    }

    /** Whether the fiscal [year] has a posted closing (`year_close_live_uq` serves the lookup). */
    private fun yearClosed(year: Int): Boolean =
        jdbc
            .sql("SELECT EXISTS (SELECT 1 FROM year_close WHERE tenant_id = :tenant AND fiscal_year = :year AND status = 'CONTABILIZADO')")
            .param("tenant", TenantContext.require())
            .param("year", year)
            .query(Boolean::class.java)
            .single()

    /** UC-JRN-002. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: RegisterFilter,
        session: CurrentSession,
    ): ListResponse<EntrySummaryResponse> {
        val where = StringBuilder("e.tenant_id = :tenant AND e.entry_date BETWEEN :from AND :to")
        val parameters = linkedMapOf<String, Any?>("tenant" to TenantContext.require(), "from" to filter.from, "to" to filter.to)
        // A single value goes to SQL as `=`, so the planner can use the partial index of that value; both values are no filter.
        filter.statuses
            .distinct()
            .singleOrNull()
            ?.let { where.append(" AND e.status = :status").also { _ -> parameters["status"] = it } }
        filter.types
            .distinct()
            .singleOrNull()
            ?.let { where.append(" AND e.type = :type").also { _ -> parameters["type"] = it } }
        filter.accountId?.let {
            where.append(
                " AND EXISTS (SELECT 1 FROM journal_entry_line l WHERE l.tenant_id = e.tenant_id AND l.entry_id = e.id " +
                    "AND l.account_id = :account AND l.entry_date BETWEEN :from AND :to)",
            )
            parameters["account"] = it
        }
        // BR-JRN-017: served by journal_entry_partner_idx when the partner is named.
        filter.partnerKind?.let {
            where.append(" AND e.partner_kind = :partnerKind")
            parameters["partnerKind"] = it.name
        }
        filter.partnerId?.let {
            where.append(" AND e.partner_id = :partnerId")
            parameters["partnerId"] = it
        }
        // BR-JRN-024: no index serves a contains-search under RLS (a trigram index was tried and dropped: ILIKE is not leakproof), so
        // the search is bounded to a year by the controller and the statement is measured by `JournalIndexPlanTest`.
        filter.text?.let { where.append(" AND ").append(searchCondition(it, session.permissions, parameters)) }
        // A register read gives up after 5 s instead of the role's 30 s: one heavy search must not hold a pooled connection long.
        jdbc.sql("SET LOCAL statement_timeout = '5s'").update()
        parameters["limit"] = request.size + 1
        parameters["offset"] = request.offset
        var statement = jdbc.sql("$SELECT WHERE $where ORDER BY ${orderBy(request.sort)} LIMIT :limit OFFSET :offset")
        parameters.forEach { (name, value) -> statement = statement.param(name, value) }
        val rows = statement.query { row, _ -> row.toSummary() }.list()
        return ListResponse.ofFetched(withPartnerNames(rows, session.permissions), request.size)
    }

    /**
     * BR-JRN-024: one condition per token of [text], ANDed. Each token is first resolved to the ids it names (accounts, dimension
     * values, partners the caller may read, users) so that the statement holds only bound parameters; a set that is empty drops
     * its term. Accents and case are folded on both sides (`TextFold`).
     */
    internal fun searchCondition(
        text: String,
        permissions: Set<String>,
        parameters: MutableMap<String, Any?>,
    ): String {
        val chart by lazy {
            jdbc
                .sql("SELECT id, code, name FROM account WHERE tenant_id = :tenant")
                .param("tenant", TenantContext.require())
                .query {
                    row,
                    _,
                    ->
                    Named(row.getObject("id", UUID::class.java), TextFold.fold(row.getString("code")), TextFold.fold(row.getString("name")))
                }.list()
        }
        val values by lazy {
            LINE_DIMENSIONS.associate { (kind, column) ->
                column to dimensions.all(kind).map { Named(it.id, TextFold.fold(it.code), TextFold.fold(it.name)) }
            }
        }
        return JournalSearch.tokens(text).withIndex().joinToString(" AND ") { (i, token) ->
            val folded = TextFold.fold(token)
            val like = "LIKE :t$i ESCAPE '\\'"
            parameters["t$i"] = TextFold.contains(token)
            val entry =
                mutableListOf(
                    "${TextFold.sql("e.number")} $like",
                    "${TextFold.sql("e.reference")} $like",
                    "${TextFold.sql("e.concept")} $like",
                )
            val line = mutableListOf<String>()

            fun ids(
                name: String,
                found: List<UUID>,
            ): String? =
                found.takeIf { it.isNotEmpty() }?.let { parameters[name] = SqlArrayValue("uuid", *it.toTypedArray()) }?.let { ":$name" }

            ids("acc$i", chart.filter { folded in it.code || folded in it.name }.map { it.id })?.let { line += "l.account_id = ANY($it)" }
            values.forEach { (column, named) ->
                ids("${column}$i", named.filter { folded in it.code || folded in it.name }.map { it.id })?.let {
                    line +=
                        "l.$column = ANY($it)"
                }
            }
            JournalSearch.amount(token)?.let {
                parameters["amt$i"] = it
                entry += "e.total = :amt$i"
                line += "l.debit = :amt$i"
                line += "l.credit = :amt$i"
            }
            JournalSearch.date(token)?.let {
                parameters["date$i"] = it
                entry += "e.entry_date = :date$i"
            }
            partners
                .flatMap { it.matching(token, permissions, JournalSearch.SET_LIMIT) }
                .groupBy({ it.kind }, { it.id })
                .forEach { (kind, found) ->
                    ids("p${kind.name}$i", found)?.let { entry += "(e.partner_kind = '${kind.name}' AND e.partner_id = ANY($it))" }
                }
            ids("usr$i", actors.idsNamed(token, JournalSearch.SET_LIMIT).toList())?.let { entry += "e.created_by = ANY($it)" }
            "(" + entry.joinToString(" OR ") +
                (
                    if (line.isEmpty()) {
                        ""
                    } else {
                        " OR EXISTS (SELECT 1 FROM journal_entry_line l WHERE l.tenant_id = e.tenant_id " +
                            "AND l.entry_id = e.id AND (" + line.joinToString(" OR ") + "))"
                    }
                ) + ")"
        }
    }

    private class Named(
        val id: UUID,
        val code: String,
        val name: String,
    )

    /** UC-JRN-003. Another tenant's id is not found, the same as an id that does not exist (ADR-0004). */
    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): EntryResponse = read(id, session.permissions)

    /**
     * UC-JRN-004: the checks of steps 3 and 4, then [reverse]. [reversalDate] (ADR-0021) dates the reversal on or after the entry,
     * in an open period; null is the entry's own date.
     */
    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
        reversalDate: LocalDate? = null,
    ): EntryResponse {
        val first = findSummary(id) ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        if (first.origin == ORIGIN_REVERSAL) throw ApiException(JrnErrorCode.JRN_ENTRY_IS_REVERSAL) // E5
        if (first.status != STATUS_POSTED) throw ApiException(JrnErrorCode.JRN_ENTRY_NOT_POSTED) // E4
        first.document?.let {
            // E10, BR-JRN-014: voided from its document
            throw ApiException(
                JrnErrorCode.JRN_ENTRY_BELONGS_TO_DOCUMENT,
                mapOf("documentType" to it.type, "documentId" to it.id.toString()),
            )
        }
        // E11, BR-APR-007: whoever posted the manual entry cannot void it (created_by never changes, so it is read before the lock).
        // Here and not in reverse(), which a document's void shares: a document's entry is voided under its document's own rule.
        refuseVoidByAuthor(null, first.createdBy, session.userId)
        // E13, BR-JRN-008 (ADR-0021): never before the entry; the date never changes, so it is read before the lock.
        if (reversalDate != null && reversalDate.isBefore(first.date)) {
            throw ApiException(JrnErrorCode.JRN_REVERSAL_DATE_BEFORE_ENTRY, mapOf("date" to first.date.toString()))
        }
        reverse(first, expectedVersion, reason, session.userId, reversalDate)
        return read(id, session.permissions)
    }

    /**
     * The live entries of a document (ADR-0016), in number order: the lookup of `Postings.voidFor`, served by
     * `journal_entry_document_uq`. Not locked: [reverse] locks each one after its period.
     */
    fun liveEntriesOf(document: DocumentRef): List<EntrySummaryResponse> =
        jdbc
            .sql(
                "$SELECT WHERE e.tenant_id = :tenant AND e.document_type = :type AND e.document_id = :id AND e.status = 'POSTED' " +
                    "ORDER BY e.number",
            ).param("tenant", TenantContext.require())
            .param("type", document.type.name)
            .param("id", document.id)
            .query { row, _ -> row.toSummary() }
            .list()

    /**
     * Step 5 of UC-JRN-004, shared with `Postings.voidFor`. Locks, in this order, the period (shared), then the original
     * (exclusive): a close of the period waits for this void, and a second void of the same entry waits here and then finds it
     * voided. The reversal is inserted before the original is marked, because the mark points at it (the database checks that the
     * pair mirrors each other). [expectedVersion] is the client's `If-Match`, or null for a document's void, which its document's
     * lock guards instead. [reversalDate] is a manual entry's chosen date (ADR-0021, checked by [void]: not before the entry); a
     * manual void without one keeps the entry's date. A document's void passes none: its reversal is dated the entry's date while
     * the entry's month is open, else today in the current month (BR-JRN-019, slice 13b; [voidPeriod]). The period written is the
     * reversal's: the entry's own may be closed by then, and nothing is written in it (the entry's status is not a figure of its
     * period).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun reverse(
        first: EntrySummaryResponse,
        expectedVersion: Long?,
        reason: String,
        actor: UUID,
        reversalDate: LocalDate? = null,
    ): VoidedEntry {
        val id = first.id
        check(reversalDate == null || first.origin == ORIGIN_MANUAL) { "only a manual entry's reversal is given a date" }
        val (date, period) =
            when {
                reversalDate != null -> reversalDate to lockPeriod(reversalDate) // E3
                first.origin == ORIGIN_MANUAL -> first.date to lockPeriod(first.date) // E3
                else -> voidPeriod(first) // E3, BR-JRN-019
            }
        val original = lockEntry(id)
        if (original.status != STATUS_POSTED) throw ApiException(JrnErrorCode.JRN_ENTRY_NOT_POSTED) // E4, a second void got here first
        // BR-JRN-021: the reversal of an entry with a result line is dated in a year whose closing entry stands: refused (a closing's
        // own reversal is the way back).
        if (original.type != TYPE_CLOSING) refuseResultLinesOfEntryInClosedYear(date.year, id)
        if (expectedVersion != null && original.version != expectedVersion) {
            throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to original.version))
        }
        // ADR-0016, amendment 2 (UC-JRN-004 E12 and every document's void, BR-TRE-013): with the entry locked, each holder may refuse
        // it with its own code; nothing is written yet and no number is taken. The reversal's date is passed when it is not the
        // entry's own: a manual void's chosen date (ADR-0021), or a document's void across a closed month (BR-JRN-019). A closed
        // reconciliation of a month that ends before it then keeps the entry as it matched it (BR-TRE-013 as revised by conflicts #13
        // and #14, the user 2026-12-08).
        voidHolds.forEach { it.check(listOf(id), reversalDate ?: date.takeIf { it != first.date }) }

        val number = numbers.next(TYPE_REVERSAL, date.year)
        val reversalId =
            insertEntry(
                number = number,
                type = TYPE_REVERSAL,
                origin = ORIGIN_REVERSAL,
                date = date,
                periodId = period.id,
                concept = null,
                total = original.total,
                lineCount = original.lineCount,
                reference = original.number,
                reversalOf = id,
                document = null,
                actor = actor,
                // BR-JRN-017: the original's partner, which the database requires and copies to the lines.
                partner = original.partner?.let { PartnerRef(PartnerKind.valueOf(it.kind), it.id) },
            )
        // The same accounts in the same order, debit and credit swapped, descriptions and dimension values copied whatever the
        // values' state now (BR-JRN-013): the database exempts a reversal's lines from the line guard and checks the mirror.
        jdbc
            .sql(
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, description, debit, credit, branch_id, " +
                    "cost_center_id, business_line_id, project_id) " +
                    "SELECT tenant_id, :reversal, line_no, account_id, description, credit, debit, branch_id, cost_center_id, " +
                    "business_line_id, project_id FROM journal_entry_line " +
                    "WHERE tenant_id = :tenant AND entry_id = :original ORDER BY line_no",
            ).param("reversal", reversalId)
            .param("tenant", TenantContext.require())
            .param("original", id)
            .update()
        val marked =
            jdbc
                .sql(
                    "UPDATE journal_entry SET status = 'VOIDED', void_reason = :reason, reversed_by = :reversal, " +
                        "updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE id = :id AND tenant_id = :tenant AND version = :version AND status = 'POSTED'",
                ).param("reason", reason)
                .param("reversal", reversalId)
                .param("now", clock.instant().toSqlTimestamp())
                .param("user", actor)
                .param("id", id)
                .param("tenant", TenantContext.require())
                .param("version", original.version)
                .update()
        check(marked == 1) { "the original was locked, so the conditional update must find it" }

        audit.write(
            AuditEvent(
                actor = AuditActor.User(actor),
                action = "journal_entry.void",
                entityType = "journal_entry",
                entityId = id,
                before = mapOf("status" to STATUS_POSTED),
                after = mapOf("status" to "VOIDED", "reason" to reason, "reversal" to number),
            ),
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(actor),
                action = "journal_entry.post",
                entityType = "journal_entry",
                entityId = reversalId,
                after =
                    mapOf(
                        "number" to number,
                        "origin" to ORIGIN_REVERSAL,
                        "date" to date.toString(),
                        "total" to original.total,
                        "lineCount" to original.lineCount,
                    ),
            ),
        )
        return VoidedEntry(id, original.number, reversalId, number, date)
    }

    // ---- reads ---------------------------------------------------------------------------------------------------

    /**
     * The partners' code and name, in one lookup per kind, for the kinds [permissions] may read (BR-JRN-017; the directory decides).
     * A partner not shown keeps its kind and id.
     */
    private fun withPartnerNames(
        rows: List<EntrySummaryResponse>,
        permissions: Set<String>,
    ): List<EntrySummaryResponse> {
        val refs = rows.mapNotNull { row -> row.partner?.let { PartnerRef(PartnerKind.valueOf(it.kind), it.id) } }.distinct()
        if (refs.isEmpty()) return rows
        val names = mutableMapOf<PartnerRef, PartnerName>()
        partners.forEach { names.putAll(it.names(refs, permissions)) }
        return rows.map { row ->
            val partner = row.partner ?: return@map row
            val name = names[PartnerRef(PartnerKind.valueOf(partner.kind), partner.id)] ?: return@map row
            row.copy(partner = partner.copy(code = name.code, name = name.name))
        }
    }

    private fun read(
        id: UUID,
        permissions: Set<String>,
    ): EntryResponse {
        val summary =
            findSummary(id)?.let { withPartnerNames(listOf(it), permissions).single() }
                ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        val lines =
            jdbc
                .sql(
                    "SELECT l.line_no, l.account_id, a.code, a.name, l.description, l.debit, l.credit, l.branch_id, l.cost_center_id, " +
                        "l.business_line_id, l.project_id FROM journal_entry_line l " +
                        "JOIN account a ON a.tenant_id = l.tenant_id AND a.id = l.account_id " +
                        "WHERE l.tenant_id = :tenant AND l.entry_id = :id ORDER BY l.line_no",
                ).param("tenant", TenantContext.require())
                .param("id", id)
                .query { row, _ ->
                    val line =
                        EntryLineResponse(
                            lineNo = row.getInt("line_no"),
                            account =
                                EntryAccountResponse(
                                    row.getObject("account_id", UUID::class.java),
                                    row.getString("code"),
                                    row.getString("name"),
                                ),
                            description = row.getString("description"),
                            debit = row.getLong("debit"),
                            credit = row.getLong("credit"),
                            branch = null,
                            costCenter = null,
                            businessLine = null,
                            project = null,
                        )
                    line to LINE_DIMENSIONS.associate { (kind, column) -> kind to row.getObject(column, UUID::class.java) }
                }.list()
        // The values the lines carry, as they are now, in one lookup.
        val values = dimensions.findAll(LINE_DIMENSIONS.associate { (kind, _) -> kind to lines.mapNotNull { (_, ids) -> ids[kind] } })

        fun value(
            ids: Map<DimensionKind, UUID?>,
            kind: DimensionKind,
        ): DimensionRef? = ids[kind]?.let { values.getValue(kind)[it] }
        return summary.withLines(
            summary.createdBy?.let { actors.namesOf(setOf(it))[it] },
            lines.map { (line, ids) ->
                line.copy(
                    branch = value(ids, DimensionKind.BRANCH),
                    costCenter = value(ids, DimensionKind.COST_CENTER),
                    businessLine = value(ids, DimensionKind.BUSINESS_LINE),
                    project = value(ids, DimensionKind.PROJECT),
                )
            },
        )
    }

    private fun findSummary(id: UUID): EntrySummaryResponse? =
        jdbc
            .sql("$SELECT WHERE e.id = :id AND e.tenant_id = :tenant")
            .param("id", id)
            .param("tenant", TenantContext.require())
            .query { row, _ -> row.toSummary() }
            .optional()
            .orElse(null)

    private fun lockEntry(id: UUID): EntrySummaryResponse =
        jdbc
            .sql("$SELECT WHERE e.id = :id AND e.tenant_id = :tenant FOR NO KEY UPDATE OF e")
            .param("id", id)
            .param("tenant", TenantContext.require())
            .query { row, _ -> row.toSummary() }
            .single()

    /**
     * The register's `ORDER BY`. Each key is a column the endpoint knows. The number is unique in a tenant, so it is always the
     * last key: keys after it would change nothing, and they would keep the indexes from serving the order. `date` alone is
     * followed by the number in its own direction, which is the order of `journal_entry_register_idx`.
     */
    private fun orderBy(sort: List<SortKey>): String {
        val keys = sort.takeWhile { it.field != "number" } + sort.filter { it.field == "number" }.take(1)
        val columns =
            keys.map { key ->
                val direction = if (key.descending) "DESC" else "ASC"
                when (key.field) {
                    "date" -> "e.entry_date $direction"
                    "number" -> "e.number $direction"
                    else -> error("not in the whitelist: ${key.field}")
                }
            }
        val last = if (keys.last().descending) "DESC" else "ASC"
        return (if (keys.any { it.field == "number" }) columns else columns + "e.number $last").joinToString(", ")
    }

    // ---- writes --------------------------------------------------------------------------------------------------

    private fun checkAccounts(
        lines: List<LineCommand>,
        copied: Set<Int>,
    ): Map<UUID, AccountRow> {
        val rows =
            jdbc
                .sql(
                    "SELECT id, code, role, status, require_cost_center, require_business_line, require_project, partner_kind " +
                        "FROM account WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR SHARE",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *lines.map { it.accountId }.distinct().toTypedArray()))
                .query { row: ResultSet, _ ->
                    AccountRow(
                        row.getObject("id", UUID::class.java),
                        row.getString("code"),
                        row.getString("role"),
                        row.getString("status"),
                        listOfNotNull(
                            DimensionKind.COST_CENTER.takeIf { row.getBoolean("require_cost_center") },
                            DimensionKind.BUSINESS_LINE.takeIf { row.getBoolean("require_business_line") },
                            DimensionKind.PROJECT.takeIf { row.getBoolean("require_project") },
                        ),
                        row.getString("partner_kind")?.let { PartnerKind.valueOf(it) },
                    )
                }.list()
                .associateBy { it.id }
        // E9: unknown, or another tenant's: the same answer.
        val unknown =
            lines.mapIndexedNotNull { index, line ->
                if (line.accountId in rows) null else FieldError("lines[$index].accountId", FieldErrorCode.REFERENCE_NOT_FOUND, emptyMap())
            }
        if (unknown.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = unknown)
        val used = lines.map { rows.getValue(it.accountId) }
        used.firstOrNull { it.role != "POSTING" }?.let {
            throw ApiException(
                JrnErrorCode.JRN_ACCOUNT_NOT_POSTING,
                mapOf("account" to it.code),
            )
        }
        used.filterIndexed { index, _ -> index !in copied }.firstOrNull { it.status != "ACTIVE" }?.let {
            throw ApiException(
                JrnErrorCode.JRN_ACCOUNT_INACTIVE,
                mapOf("account" to it.code),
            )
        }
        return rows
    }

    /**
     * Step 6, the partner of a manual entry (BR-JRN-017, BR-COA-008): a line on an account with a partner kind needs the entry's
     * partner (E20) of that kind (E21), in line order. The accounts were read `FOR SHARE`, so a change of an account's partner kind
     * waits for this posting; the database's line guard holds the same for manual entries.
     */
    private fun checkPartner(
        lines: List<LineCommand>,
        accounts: Map<UUID, AccountRow>,
        partner: PartnerRef?,
    ) {
        lines.forEachIndexed { index, line ->
            val account = accounts.getValue(line.accountId)
            val required = account.partnerKind ?: return@forEachIndexed
            val params = mapOf("line" to index + 1, "account" to account.code, "partnerKind" to required.name)
            if (partner == null) throw ApiException(JrnErrorCode.JRN_PARTNER_REQUIRED, params)
            if (partner.kind != required) throw ApiException(JrnErrorCode.JRN_PARTNER_KIND_MISMATCH, params)
        }
    }

    /**
     * Step 6, the dimension values (BR-JRN-013): each named value is one of its kind in the tenant (E17), a line carries what its
     * account requires (E12), and every value carried is active (E18). The values are read locked shared, in id order, so an
     * inactivation waits for this posting and one in progress is waited for and read as it committed.
     */
    private fun checkDimensions(
        lines: List<LineCommand>,
        accounts: Map<UUID, AccountRow>,
        copied: Set<Int>,
    ) {
        val found =
            dimensions.findAll(LINE_DIMENSIONS.associate { (kind, _) -> kind to lines.mapNotNull { it.dimension(kind) } }, forShare = true)
        val unknown =
            lines.flatMapIndexed { index, line ->
                LINE_DIMENSIONS.mapNotNull { (kind, _) ->
                    val id = line.dimension(kind) ?: return@mapNotNull null
                    if (id in
                        found.getValue(kind)
                    ) {
                        null
                    } else {
                        FieldError("lines[$index].${FIELD.getValue(kind)}", FieldErrorCode.REFERENCE_NOT_FOUND)
                    }
                }
            }
        if (unknown.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = unknown)
        lines.forEachIndexed { index, line ->
            // BR-JRN-015 (widened 2026-11-24): a copied line carries what the line it copies carried, even when its account requires
            // a dimension now that it did not then; the document's deferred check proves the copy, and the database's line guard
            // keeps the same exemption.
            if (index in copied) return@forEachIndexed
            val account = accounts.getValue(line.accountId)
            account.required.firstOrNull { line.dimension(it) == null }?.let {
                throw ApiException(
                    JrnErrorCode.JRN_LINE_DIMENSION_REQUIRED,
                    mapOf("line" to index + 1, "account" to account.code, "dimension" to it.name),
                )
            }
        }
        lines.forEachIndexed { index, line ->
            if (index in copied) return@forEachIndexed
            LINE_DIMENSIONS.forEach { (kind, _) ->
                val value = line.dimension(kind)?.let { found.getValue(kind).getValue(it) }
                if (value != null && !value.active) {
                    throw ApiException(
                        JrnErrorCode.JRN_LINE_DIMENSION_INACTIVE,
                        mapOf("line" to index + 1, "dimension" to kind.name, "code" to value.code),
                    )
                }
            }
        }
    }

    /**
     * `Postings.checkVoid`: the period each live entry of [document] would be reversed in, locked shared and open, by [voidPeriod]'s
     * rule (UC-JRN-004 E3's refusal, without writing; BR-JRN-019 since slice 13b): the entry's own while it is open, else the
     * current month's. Entries in date order, so two checks of one document lock in one order. Then (ADR-0016, amendment 2) the
     * live entries `FOR NO KEY UPDATE` in id order, as [reverse] locks them, and the [voidHolds] asked with them, each with its
     * reversal's date when it is not the entry's own (conflict #14, the user 2026-12-08): a reconciliation's close, which locks its
     * matched entries `FOR SHARE`, and this check are serialised on the entry's row (UC-SAL-004 E16). With [keepDate] the entry's
     * own month only, `JRN_PERIOD_CLOSED` once it is closed (a sale, BR-JRN-019, a-12).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun checkVoid(
        document: DocumentRef,
        keepDate: Boolean = false,
    ) {
        val live = liveEntriesOf(document)
        if (live.isEmpty()) return
        val dates =
            live.sortedWith(compareBy({ it.date }, { it.id })).associate {
                it.id to if (keepDate) it.date.also { date -> lockPeriod(date) } else voidPeriod(it).first
            }
        val locked =
            jdbc
                .sql("SELECT id FROM journal_entry WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id FOR NO KEY UPDATE")
                .param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *live.map { it.id }.toTypedArray()))
                .query { rs, _ -> rs.getObject("id", UUID::class.java) }
                .list()
        val own = live.associate { it.id to it.date }
        locked
            .groupBy { id -> dates.getValue(id).takeIf { it != own.getValue(id) } }
            .forEach { (reversalDate, ids) -> voidHolds.forEach { it.check(ids, reversalDate) } }
    }

    /**
     * `Postings.checkPeriod`: the period of [date], locked shared and open, without writing (UC-POS-005 A6). Strict: a closed
     * month refuses (a document whose own rule keeps it in its month, BR-AST-009, BR-INV-021, checks it before it posts).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun checkPeriod(date: LocalDate) {
        lockPeriod(date)
    }

    /** `Postings.postingDate`: the date a document dated [date] posts on now, its periods locked shared ([postingPeriod]). */
    @Transactional(propagation = Propagation.MANDATORY)
    fun postingDate(date: LocalDate): LocalDate = postingPeriod(date).first

    /**
     * BR-JRN-018 (slice 13b): the date and period a document dated [documentDate] posts its entry on, each period locked shared
     * until the end of the transaction, in date order. The document's own month while it is open; else, when that month is
     * closed and today (America/Guatemala) is after the document's date, the current month, dated today (A-late); a document's
     * month that is missing or `FUTURE` refuses as before (E4, E22: no posting into a future month, Decision 2). The closed month
     * stays locked shared, so a reopening waits for this posting and the database's insert guard reads it closed.
     */
    private fun postingPeriod(documentDate: LocalDate): Pair<LocalDate, PeriodRow> {
        val own = readPeriod(documentDate)
        if (own.status == STATUS_OPEN) return documentDate to own
        return laterPeriod(documentDate)
    }

    /**
     * BR-JRN-019 (slice 13b): the date and period a document's entry [entry] is reversed on, each period locked shared until the end
     * of the transaction, in date order: the entry's own date while its month is open, else today in the current month. Only for a
     * document's entry (a manual entry's void keeps its own rule, ADR-0021).
     */
    private fun voidPeriod(entry: EntrySummaryResponse): Pair<LocalDate, PeriodRow> {
        val own = readPeriod(entry.date)
        if (own.status == STATUS_OPEN) return entry.date to own
        return laterPeriod(entry.date)
    }

    /**
     * Today and its period, locked shared and open, for a date whose own month is closed; `JRN_PERIOD_CLOSED` with that month when
     * today is not after it in a later month (a month closed by hand before it ended), and the refusals of today's own month.
     */
    private fun laterPeriod(date: LocalDate): Pair<LocalDate, PeriodRow> {
        val today = BusinessDate.today(clock)
        if (YearMonth.from(today) <= YearMonth.from(date)) {
            throw ApiException(JrnErrorCode.JRN_PERIOD_CLOSED, mapOf("year" to date.year, "month" to date.monthValue))
        }
        return today to lockPeriod(today)
    }

    /** The period of [date], locked shared and open ([readPeriod]), else `JRN_PERIOD_CLOSED`. */
    private fun lockPeriod(date: LocalDate): PeriodRow {
        val period = readPeriod(date)
        if (period.status != STATUS_OPEN) {
            throw ApiException(JrnErrorCode.JRN_PERIOD_CLOSED, mapOf("year" to date.year, "month" to date.monthValue))
        }
        return period
    }

    /**
     * The period of the date, locked shared until the end of the transaction: a close takes it exclusively and waits for us,
     * so nothing slips into a period that is being closed. Since slice 13a a `FUTURE` month that has started opens first, by
     * [PeriodOpener]'s conditional update, never by upgrading the shared lock (UC-JRN-001 A-open); one that has not answers
     * `JRN_PERIOD_FUTURE` (E22, BR-PER-006). An existing `OPEN` or `CLOSED` row is answered as it is.
     */
    private fun readPeriod(date: LocalDate): PeriodRow {
        val year = date.year
        val month = date.monthValue
        opener.openIfStarted(year, month)
        val period =
            jdbc
                .sql(
                    "SELECT id, status FROM accounting_period WHERE tenant_id = :tenant AND year = :year AND month = :month FOR SHARE",
                ).param("tenant", TenantContext.require())
                .param("year", year)
                .param("month", month)
                .query { row, _ -> PeriodRow(row.getObject("id", UUID::class.java), row.getString("status")) }
                .optional()
                .orElse(null)
        val params = mapOf<String, Any?>("year" to year, "month" to month)
        if (period == null) throw ApiException(JrnErrorCode.JRN_PERIOD_MISSING, params)
        if (period.status == "FUTURE") throw ApiException(JrnErrorCode.JRN_PERIOD_FUTURE, params)
        return period
    }

    @Suppress("LongParameterList")
    private fun insertEntry(
        number: String,
        type: String,
        origin: String,
        date: LocalDate,
        periodId: UUID,
        concept: String?,
        total: Long,
        lineCount: Int,
        reference: String?,
        reversalOf: UUID?,
        document: DocumentRef?,
        actor: UUID,
        purpose: PostingPurpose = PostingPurpose.MAIN,
        partner: PartnerRef? = null,
        documentDate: LocalDate? = null,
    ): UUID {
        val id = UuidV7.generate(clock.instant())
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO journal_entry (id, tenant_id, number, type, origin, entry_date, period_id, concept, status, currency, " +
                    "total, line_count, reference, reversal_of, document_type, document_id, document_purpose, document_date, " +
                    "partner_kind, partner_id, created_at, created_by, updated_at, updated_by) " +
                    "VALUES (:id, :tenant, :number, :type, :origin, :date, :period, :concept, 'POSTED', 'GTQ', :total, :lines, " +
                    ":reference, :reversalOf, :documentType, :documentId, :purpose, :documentDate, :partnerKind, :partnerId, " +
                    ":now, :user, :now, :user)",
            ).param("id", id)
            .param("partnerKind", partner?.kind?.name)
            .param("partnerId", partner?.id)
            .param("tenant", TenantContext.require())
            .param("number", number)
            .param("type", type)
            .param("origin", origin)
            .param("date", date)
            .param("period", periodId)
            .param("concept", concept)
            .param("total", total)
            .param("lines", lineCount)
            .param("reference", reference)
            .param("reversalOf", reversalOf)
            .param("documentType", document?.type?.name)
            .param("documentId", document?.id)
            .param("purpose", document?.let { purpose.name })
            .param("documentDate", documentDate)
            .param("now", now)
            .param("user", actor)
            .update()
        return id
    }

    private fun insertLines(
        entryId: UUID,
        lines: List<LineCommand>,
    ) {
        // One statement with eight arrays, whatever the number of lines: the same SQL text every time, so it is prepared once.
        // The line number is the position in the arrays; the date and period are copied from the entry by a trigger.
        jdbc
            .sql(
                "INSERT INTO journal_entry_line (tenant_id, entry_id, line_no, account_id, description, debit, credit, branch_id, " +
                    "cost_center_id, business_line_id, project_id) " +
                    "SELECT :tenant, :entry, l.n, l.account, l.description, l.debit, l.credit, l.branch, l.cost_center, " +
                    "l.business_line, l.project " +
                    "FROM unnest(:accounts, :descriptions, :debits, :credits, :branches, :costCenters, :businessLines, :projects) " +
                    "WITH ORDINALITY AS l(account, description, debit, credit, branch, cost_center, business_line, project, n)",
            ).param("tenant", TenantContext.require())
            .param("entry", entryId)
            .param("accounts", SqlArrayValue("uuid", *lines.map { it.accountId }.toTypedArray()))
            .param("descriptions", SqlArrayValue("text", *nullable(lines.map { it.description })))
            .param("debits", SqlArrayValue("int8", *lines.map { it.debit }.toTypedArray()))
            .param("credits", SqlArrayValue("int8", *lines.map { it.credit }.toTypedArray()))
            .param("branches", SqlArrayValue("uuid", *nullable(lines.map { it.branchId })))
            .param("costCenters", SqlArrayValue("uuid", *nullable(lines.map { it.costCenterId })))
            .param("businessLines", SqlArrayValue("uuid", *nullable(lines.map { it.businessLineId })))
            .param("projects", SqlArrayValue("uuid", *nullable(lines.map { it.projectId })))
            .update()
    }

    /** `SqlArrayValue` is declared for non-null elements, but a SQL array holds nulls: the driver takes the Java array as is. */
    @Suppress("UNCHECKED_CAST")
    private fun nullable(values: List<Any?>): Array<Any> = values.toTypedArray() as Array<Any>

    private fun ResultSet.toSummary() =
        EntrySummaryResponse(
            id = getObject("id", UUID::class.java),
            number = getString("number"),
            type = getString("type"),
            origin = getString("origin"),
            date = getObject("entry_date", LocalDate::class.java),
            periodId = getObject("period_id", UUID::class.java),
            concept = getString("concept"),
            status = getString("status"),
            currency = getString("currency"),
            total = getLong("total"),
            lineCount = getInt("line_count"),
            reference = getString("reference"),
            reversalOf = getObject("reversal_of", UUID::class.java),
            reversedBy = getObject("reversed_by", UUID::class.java),
            voidReason = getString("void_reason"),
            document =
                getString("document_type")?.let {
                    EntryDocumentResponse(
                        it,
                        getObject("document_id", UUID::class.java),
                        getString("document_purpose"),
                        getObject("document_date", LocalDate::class.java),
                    )
                },
            partner = getString("partner_kind")?.let { EntryPartnerResponse(it, getObject("partner_id", UUID::class.java), null, null) },
            version = getLong("version"),
            createdAt = instant("created_at"),
            createdBy = getObject("created_by", UUID::class.java),
            updatedAt = instant("updated_at"),
            updatedBy = getObject("updated_by", UUID::class.java),
        )

    companion object {
        private const val MIN_LINES = 2

        /** The default class of a manual entry (UC-JRN-001); AJ and AP are the others (D1). */
        const val TYPE_MANUAL = "DI"

        /** Every reversal's class since slice 12e (D1; until then AJ, renamed by V20261207150100__jrn_reversal_class). */
        private const val TYPE_REVERSAL = "RV"
        const val ORIGIN_MANUAL = "MANUAL"
        const val ORIGIN_REVERSAL = "REVERSAL"
        const val ORIGIN_LEDGER = "LEDGER"
        const val TYPE_CLOSING = "CI"
        val RESULT_FAMILIES = setOf('4', '5', '6')
        const val STATUS_POSTED = "POSTED"
        private const val STATUS_OPEN = "OPEN"

        /** The kinds a line carries, in the order the checks and the answers name them, with their column. */
        val LINE_DIMENSIONS =
            listOf(
                DimensionKind.BRANCH to "branch_id",
                DimensionKind.COST_CENTER to "cost_center_id",
                DimensionKind.BUSINESS_LINE to "business_line_id",
                DimensionKind.PROJECT to "project_id",
            )

        /** The body field of each kind (UC-JRN-001, step 3). */
        val FIELD =
            mapOf(
                DimensionKind.BRANCH to "branchId",
                DimensionKind.COST_CENTER to "costCenterId",
                DimensionKind.BUSINESS_LINE to "businessLineId",
                DimensionKind.PROJECT to "projectId",
            )
        const val SELECT =
            "SELECT e.id, e.number, e.type, e.origin, e.entry_date, e.period_id, e.concept, e.status, e.currency, e.total, " +
                "e.line_count, e.reference, e.reversal_of, e.reversed_by, e.void_reason, e.document_type, e.document_id, " +
                "e.document_purpose, e.document_date, e.partner_kind, e.partner_id, e.version, e.created_at, e.created_by, " +
                "e.updated_at, e.updated_by FROM journal_entry e"
    }
}
