package com.bbacore.treasury.rec

import com.bbacore.kernel.SortKey
import com.bbacore.ledger.api.AccountLines
import com.bbacore.ledger.api.BookLineRef
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.tre.BankAccountService
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.abs

/** UC-TRE-010's filters, checked by the controller. */
internal class StatementFilter(
    val bankAccountId: UUID?,
    val year: Int?,
    val statuses: List<StatementStatus>,
)

/** UC-TRE-020's filters, checked by the controller. */
internal class LineFilter(
    val statuses: List<StatementLineStatus>,
    val text: String?,
    val carried: Boolean,
)

/** UC-TRE-021's filters, checked by the controller. */
internal class BookItemFilter(
    val matched: Boolean,
    val from: LocalDate?,
    val to: LocalDate?,
    val text: String?,
    val amount: Long?,
)

/**
 * The reads of the reconciliation's screen: UC-TRE-010 (the statements), UC-TRE-019 (one statement), UC-TRE-020 (its lines),
 * UC-TRE-021 (its book items) and UC-TRE-022 (the suggestions). Each is one read-only transaction bound to the session's tenant.
 */
@Service
internal class StatementQueryService(
    private val jdbc: JdbcClient,
    private val reads: StatementReads,
    private val accountLines: AccountLines,
) {
    /** UC-TRE-010. */
    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        filter: StatementFilter,
    ): ListResponse<BankStatementResponse> {
        val conditions = mutableListOf("s.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        filter.bankAccountId?.let {
            conditions += "s.bank_account_id = :bank"
            params["bank"] = it
        }
        filter.year?.let {
            conditions += "s.year = :year"
            params["year"] = it
        }
        val statuses = filter.statuses.ifEmpty { listOf(StatementStatus.ABIERTO, StatementStatus.CERRADO) }.distinct()
        conditions += "s.status = ANY(:statuses)"
        params["statuses"] = SqlArrayValue("text", *statuses.map { it.name }.toTypedArray())
        val where = conditions.joinToString(" AND ")
        val keys = mutableListOf<String>()
        request.sort.forEach { key ->
            val direction = if (key.descending) " DESC" else " ASC"
            when (key.field) {
                "period" -> keys += listOf("s.year$direction", "s.month$direction")
                "bankAccount" -> keys += "b.name$direction"
                else -> error("not a sortable field: ${key.field}")
            }
        }
        if (request.sort.none { it.field == "period" }) keys += listOf("s.year DESC", "s.month DESC")
        if (request.sort.none { it.field == "bankAccount" }) keys += "b.name ASC"
        keys += "s.id ASC"
        val from = "FROM bank_statement s JOIN bank_account b ON b.tenant_id = s.tenant_id AND b.id = s.bank_account_id"
        val ids =
            jdbc
                .sql("SELECT s.id $from WHERE $where ORDER BY ${keys.joinToString(", ")} LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> rs.getObject("id", UUID::class.java) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) $from WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val rows = ids.take(request.size).map { checkNotNull(reads.statement(it, Lock.NONE)) }
        return ListResponse(reads.responses(rows), PageInfo(size = request.size, hasNext = ids.size > request.size, total = total))
    }

    /** UC-TRE-019. */
    @Transactional(readOnly = true)
    fun get(id: UUID): BankStatementResponse = reads.responses(listOf(reads.statement(id, Lock.NONE) ?: throw notFound())).single()

    /** UC-TRE-020. */
    @Transactional(readOnly = true)
    fun lines(
        id: UUID,
        request: ListRequest,
        filter: LineFilter,
    ): ListResponse<StatementLineResponse> {
        val row = reads.statement(id, Lock.NONE) ?: throw notFound()
        val params =
            mutableMapOf<String, Any?>(
                "tenant" to TenantContext.require(),
                "id" to row.id,
                "bank" to row.bankAccountId,
                "ordinal" to row.ordinal,
            )
        val scope =
            if (filter.carried) {
                "(l.statement_id = :id OR (l.bank_account_id = :bank AND l.status = 'PENDIENTE' AND EXISTS (SELECT 1 FROM " +
                    "bank_statement s " +
                    "WHERE s.tenant_id = l.tenant_id AND s.id = l.statement_id AND s.year * 12 + s.month - 1 < :ordinal)))"
            } else {
                "l.statement_id = :id"
            }
        val conditions = mutableListOf("l.tenant_id = :tenant", scope)
        val statuses = filter.statuses.ifEmpty { listOf(StatementLineStatus.PENDIENTE, StatementLineStatus.CONCILIADA) }.distinct()
        conditions += "l.status = ANY(:statuses)"
        params["statuses"] = SqlArrayValue("text", *statuses.map { it.name }.toTypedArray())
        filter.text?.let {
            conditions +=
                "(${BankAccountService.folded("l.description")} LIKE :q ESCAPE '\\' OR " +
                "${BankAccountService.folded("l.reference")} LIKE :q ESCAPE '\\')"
            params["q"] = BankAccountService.like(BankAccountService.fold(it))
        }
        val where = conditions.joinToString(" AND ")
        // The earlier statements' lines first (A1 of UC-TRE-020), then the order asked, the bank's order as the tie-break.
        val order =
            listOf("(l.statement_id = :id)") +
                request.sort.flatMap { key ->
                    val direction = if (key.descending) " DESC" else " ASC"
                    when (key.field) {
                        "date" -> listOf("l.line_date$direction", "l.batch_no$direction", "l.position$direction", "l.id$direction")
                        "amount" -> listOf("l.amount$direction")
                        else -> error("not a sortable field: ${key.field}")
                    }
                } + listOf("l.line_date", "l.batch_no", "l.position", "l.id")
        val rows =
            jdbc
                .sql(
                    "SELECT ${columns("l")} FROM bank_statement_line l WHERE $where ORDER BY ${order.joinToString(", ")} " +
                        "LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> reads.lineRow(rs) }
                .list()
        val total =
            jdbc
                .sql("SELECT count(*) FROM bank_statement_line l WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        return ListResponse(
            reads.lineResponses(rows.take(request.size)),
            PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    /** UC-TRE-021. */
    @Transactional(readOnly = true)
    fun bookItems(
        id: UUID,
        request: ListRequest,
        filter: BookItemFilter,
    ): ListResponse<BookItemResponse> {
        val row = reads.statement(id, Lock.NONE) ?: throw notFound()
        val bank = checkNotNull(reads.bank(row.bankAccountId, Lock.NONE))
        if (filter.matched) return matchedItems(row, request, filter)
        val params =
            mutableMapOf<String, Any?>(
                "tenant" to TenantContext.require(),
                "ledger" to bank.ledgerAccountId,
                "through" to row.monthEnd,
            )
        val conditions = mutableListOf(StatementReads.UNMATCHED)
        filter.from?.let {
            conditions += "b.entry_date >= :from"
            params["from"] = it
        }
        filter.to?.let {
            conditions += "b.entry_date <= :to"
            params["to"] = it
        }
        filter.amount?.let {
            conditions += "b.debit - b.credit = :amount"
            params["amount"] = it
        }
        filter.text?.let {
            conditions +=
                "(" +
                listOf("b.entry_number", "b.reference", "b.concept").joinToString(" OR ") { c ->
                    "${BankAccountService.folded(c)} LIKE :q ESCAPE '\\'"
                } + ")"
            params["q"] = BankAccountService.like(BankAccountService.fold(it))
        }
        val rows =
            jdbc
                .sql(
                    "SELECT b.entry_id, b.line_no, b.entry_date, b.posting_seq, b.debit, b.credit, b.description, b.entry_number, " +
                        "b.entry_type, b.origin, b.document_type, b.document_id, b.reference, b.concept " +
                        "FROM account_book_lines(:ledger, :through) b WHERE ${conditions.joinToString(" AND ")} " +
                        "ORDER BY ${bookOrder(request.sort)} LIMIT :limit OFFSET :offset",
                ).params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> reads.bookRow(rs) }
                .list()
        return ListResponse(reads.itemResponses(rows.take(request.size)), PageInfo(size = request.size, hasNext = rows.size > request.size))
    }

    /**
     * UC-TRE-021 with `matched=true`: the items of the statement's live matches, read through `AccountLines.find` (a voided one
     * included, UC-TRE-011 A2), then filtered, sorted and paged here. They are bounded by the statement: at most its lines' matches.
     */
    private fun matchedItems(
        row: StatementRow,
        request: ListRequest,
        filter: BookItemFilter,
    ): ListResponse<BookItemResponse> {
        val refs =
            jdbc
                .sql(
                    "SELECT i.entry_id, i.line_no, i.match_id FROM bank_match_item i JOIN bank_match m ON m.tenant_id = i.tenant_id " +
                        "AND m.id = i.match_id WHERE m.tenant_id = :tenant AND m.statement_id = :id AND m.status = 'ACTIVA' " +
                        "ORDER BY i.entry_id, i.line_no",
                ).param("tenant", TenantContext.require())
                .param("id", row.id)
                .query { rs, _ ->
                    BookLineRef(rs.getObject("entry_id", UUID::class.java), rs.getInt("line_no")) to
                        rs.getObject("match_id", UUID::class.java)
                }.list()
                .toMap()
        val text = filter.text?.let { BankAccountService.fold(it) }
        val found =
            accountLines
                .find(refs.keys)
                .values
                .map { line ->
                    BookRow(
                        entryId = line.entryId,
                        lineNo = line.lineNo,
                        date = line.date,
                        postingSeq = line.postingSeq,
                        debit = line.debit,
                        credit = line.credit,
                        description = line.description,
                        entryNumber = line.entryNumber,
                        type = line.type,
                        origin = line.origin,
                        documentType = line.documentType,
                        documentId = line.documentId,
                        reference = line.reference,
                        concept = line.concept,
                        entryStatus = line.entryStatus,
                        matchId = refs[BookLineRef(line.entryId, line.lineNo)],
                    )
                }.filter { item ->
                    (filter.from == null || !item.date.isBefore(filter.from)) &&
                        (filter.to == null || !item.date.isAfter(filter.to)) &&
                        (filter.amount == null || item.amount == filter.amount) &&
                        (
                            text == null ||
                                listOfNotNull(
                                    item.entryNumber,
                                    item.reference,
                                    item.concept,
                                ).any { BankAccountService.fold(it).contains(text) }
                        )
                }
        var comparator: Comparator<BookRow>? = null
        request.sort.forEach { key ->
            val next: Comparator<BookRow> =
                when (key.field) {
                    "date" -> compareBy<BookRow>({ it.date }, { it.postingSeq }, { it.lineNo })
                    "amount" -> compareBy { it.amount }
                    else -> error("not a sortable field: ${key.field}")
                }.let { if (key.descending) it.reversed() else it }
            comparator = comparator?.then(next) ?: next
        }
        val ordered = found.sortedWith(checkNotNull(comparator).then(compareBy({ it.date }, { it.postingSeq }, { it.lineNo })))
        val page = ordered.drop(request.offset).take(request.size + 1)
        return ListResponse(reads.itemResponses(page.take(request.size)), PageInfo(size = request.size, hasNext = page.size > request.size))
    }

    /** UC-TRE-022: the mutual best pairs of one pending line and one unmatched item of the same amount (BR-TRE-011). */
    @Transactional(readOnly = true)
    fun suggestions(id: UUID): SuggestionsResponse {
        val row = reads.statement(id, Lock.NONE) ?: throw notFound()
        if (row.status != StatementStatus.ABIERTO) return SuggestionsResponse(emptyList()) // A1
        val bank = checkNotNull(reads.bank(row.bankAccountId, Lock.NONE))
        // The candidates: each pending line of the account up to this statement with each unmatched item of its amount dated from 45
        // days before to 5 days after it, in one query (a hash join on the amount).
        val pairs =
            jdbc
                .sql(
                    "SELECT ${columns("l")}, b.entry_id, b.line_no, b.entry_date, b.posting_seq, b.debit, b.credit, " +
                        "b.description AS item_description, b.entry_number, b.entry_type, b.origin, b.document_type, b.document_id, " +
                        "b.reference AS item_reference, b.concept FROM bank_statement_line l " +
                        "JOIN bank_statement s ON s.tenant_id = l.tenant_id AND s.id = l.statement_id " +
                        "JOIN account_book_lines(:ledger, :through) b ON b.debit - b.credit = l.amount " +
                        "AND b.entry_date BETWEEN l.line_date - $WINDOW_BEFORE AND l.line_date + $WINDOW_AFTER " +
                        "WHERE l.tenant_id = :tenant AND l.bank_account_id = :bank AND l.status = 'PENDIENTE' " +
                        "AND s.year * 12 + s.month - 1 <= :ordinal AND ${StatementReads.UNMATCHED} " +
                        "ORDER BY l.id, b.entry_id, b.line_no",
                ).param("tenant", TenantContext.require())
                .param("ledger", bank.ledgerAccountId)
                .param("through", row.monthEnd)
                .param("bank", row.bankAccountId)
                .param("ordinal", row.ordinal)
                .query { rs, _ ->
                    reads.lineRow(rs) to
                        BookRow(
                            entryId = rs.getObject("entry_id", UUID::class.java),
                            lineNo = rs.getInt("line_no"),
                            date = rs.getObject("entry_date", LocalDate::class.java),
                            postingSeq = rs.getLong("posting_seq"),
                            debit = rs.getLong("debit"),
                            credit = rs.getLong("credit"),
                            description = rs.getString("item_description"),
                            entryNumber = rs.getString("entry_number"),
                            type = rs.getString("entry_type"),
                            origin = rs.getString("origin"),
                            documentType = rs.getString("document_type"),
                            documentId = rs.getObject("document_id", UUID::class.java),
                            reference = rs.getString("item_reference"),
                            concept = rs.getString("concept"),
                        )
                }.list()
        if (pairs.isEmpty()) return SuggestionsResponse(emptyList())
        val details = reads.detailsOf(pairs.map { it.second })

        class Candidate(
            val line: LineRow,
            val item: BookRow,
            val referenceScore: Int,
            val days: Long,
        ) {
            val itemKey = BookLineRef(item.entryId, item.lineNo)

            /** Higher is better: the reference first, then the nearer date. */
            fun beats(other: Candidate): Int = compareValuesBy(this, other, { it.referenceScore }, { -abs(it.days) })
        }
        val candidates =
            pairs.map { (line, item) ->
                val type =
                    item.documentType?.let { name ->
                        com.bbacore.ledger.api.DocumentType.entries
                            .firstOrNull { it.name == name }
                    }
                val bankReference =
                    if (type != null &&
                        item.documentId != null
                    ) {
                        details[
                            com.bbacore.ledger.api
                                .DocumentRef(type, item.documentId),
                        ]?.bankReference
                    } else {
                        null
                    }
                Candidate(
                    line,
                    item,
                    referenceScore(line.reference, bankReference ?: item.reference),
                    ChronoUnit.DAYS.between(line.date, item.date),
                )
            }

        /** The one best candidate of a group, or null when another ties with it. */
        fun best(group: List<Candidate>): Candidate? {
            val top = group.maxWithOrNull { a, b -> a.beats(b) } ?: return null
            return top.takeIf { group.count { it.beats(top) == 0 } == 1 }
        }
        val bestOfLine = candidates.groupBy { it.line.id }.mapValues { best(it.value) }
        val bestOfItem = candidates.groupBy { it.itemKey }.mapValues { best(it.value) }
        val chosen =
            candidates
                .filter { bestOfLine[it.line.id] === it && bestOfItem[it.itemKey] === it }
                .sortedWith(compareBy({ it.line.date }, { it.line.batch }, { it.line.position }, { it.line.id }))
        val lines = reads.lineResponses(chosen.map { it.line }).associateBy { it.id }
        val items = reads.itemResponses(chosen.map { it.item }, details).associateBy { BookLineRef(it.entryId, it.lineNo) }
        return SuggestionsResponse(
            chosen.map {
                SuggestionResponse(
                    line = lines.getValue(it.line.id),
                    item = items.getValue(it.itemKey),
                    reason = if (it.referenceScore > 0) SuggestionReason.REFERENCE else SuggestionReason.DATE,
                    days = it.days,
                )
            },
        )
    }

    private fun bookOrder(sort: List<SortKey>): String =
        (
            sort.flatMap { key ->
                val direction = if (key.descending) " DESC" else " ASC"
                when (key.field) {
                    "date" -> listOf("b.entry_date$direction", "b.posting_seq$direction", "b.line_no$direction")
                    "amount" -> listOf("b.debit - b.credit$direction")
                    else -> error("not a sortable field: ${key.field}")
                }
            } + listOf("b.entry_date", "b.posting_seq", "b.line_no")
        ).joinToString(", ")

    private fun columns(alias: String) = StatementReads.LINE_COLUMNS.split(", ").joinToString(", ") { "$alias.$it" }

    private fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    companion object {
        /** UC-TRE-022's window: the item from 45 days before the line to 5 days after it. */
        const val WINDOW_BEFORE = 45
        const val WINDOW_AFTER = 5

        /**
         * How well two references agree once normalised as BR-TRE-010 normalises them: 2 equal, 1 one ending with the other's digits,
         * 0 otherwise (or either empty).
         */
        fun referenceScore(
            line: String?,
            item: String?,
        ): Int {
            val a = StatementImportService.normalise(line)
            val b = StatementImportService.normalise(item)
            if (a.isEmpty() || b.isEmpty()) return 0
            if (a == b) return 2
            val digitsA = a.filter { it.isDigit() }.trimStart('0')
            val digitsB = b.filter { it.isDigit() }.trimStart('0')
            return if ((digitsB.isNotEmpty() && a.endsWith(digitsB)) || (digitsA.isNotEmpty() && b.endsWith(digitsA))) 1 else 0
        }
    }
}
