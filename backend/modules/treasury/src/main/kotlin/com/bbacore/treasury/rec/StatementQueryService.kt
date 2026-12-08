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
                        "b.entry_type, b.origin, b.document_type, b.document_id, b.reference, b.concept, b.entry_status, " +
                        "b.counterpart_entry_id " +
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
                        counterpartEntryId = line.counterpartEntryId,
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

    /**
     * UC-TRE-022: the mutual best pairs of one pending line and one unmatched item of the same amount (BR-TRE-011), weighed among a
     * bounded set (security review MEDIUM-1): the database ranks each line's candidates and each item's by the entry's own reference
     * (equal once normalised) and then the nearer date, keeps the pairs within the first [PER_SIDE] of both, and at most [MAX_PAIRS]
     * of them in the bank's order; an amount held by more than [PER_AMOUNT] lines or items is not proposed at all
     * ([candidatesSql]), so a month of equal amounts never builds or loads every pair. The document's bank reference
     * (`BookItemDetails`) then ranks within what was kept. The answer says `truncated` when anything was left out.
     */
    @Transactional(readOnly = true)
    fun suggestions(id: UUID): SuggestionsResponse {
        val row = reads.statement(id, Lock.NONE) ?: throw notFound()
        if (row.status != StatementStatus.ABIERTO) return SuggestionsResponse(emptyList()) // A1
        val bank = checkNotNull(reads.bank(row.bankAccountId, Lock.NONE))
        // The candidates: each pending line of the account up to this statement with each unmatched item of its amount dated from 45
        // days before to 5 days after it, in one query, bounded and ranked on both sides there.
        var truncated = false
        val pairs =
            jdbc
                .sql(candidatesSql(columns("l")))
                .param("tenant", TenantContext.require())
                .param("ledger", bank.ledgerAccountId)
                .param("through", row.monthEnd)
                .param("bank", row.bankAccountId)
                .param("ordinal", row.ordinal)
                .param("perSide", PER_SIDE)
                .param("perAmount", PER_AMOUNT)
                .param("limit", MAX_PAIRS + 1)
                .query { rs, _ ->
                    if (rs.getBoolean("left_out")) truncated = true
                    // The flag's row comes alone, with no pair, when nothing is kept.
                    if (rs.getObject("id") == null) return@query null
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
                            entryStatus = rs.getString("entry_status"),
                            counterpartEntryId = rs.getObject("counterpart_entry_id", UUID::class.java),
                        )
                }.list()
                .filterNotNull()
                .let { found ->
                    if (found.size > MAX_PAIRS) truncated = true
                    found.take(MAX_PAIRS)
                }
        if (pairs.isEmpty()) return SuggestionsResponse(emptyList(), truncated)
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
                    reason =
                        when (it.referenceScore) {
                            2 -> SuggestionReason.REFERENCE
                            1 -> SuggestionReason.REFERENCE_PARTIAL
                            else -> SuggestionReason.DATE
                        },
                    days = it.days,
                )
            },
            truncated,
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

        /** UC-TRE-022's bound: the candidates weighed per line and per item, and the pairs read in all. */
        const val PER_SIDE = 5
        const val PER_AMOUNT = 20
        const val MAX_PAIRS = 2_000

        /** A reference normalised in SQL as [StatementImportService.normalise] does (for the ranking only). */
        fun normalised(column: String) = "ltrim(regexp_replace(upper(coalesce($column, '')), '[^A-Z0-9]', '', 'g'), '0')"

        /**
         * UC-TRE-022's candidates (security review MEDIUM-1; db-reviewer 2026-11-27, W2 and N6), the one text the service runs and
         * the volume test measures, over narrow columns until the end:
         * - `pending`: the account's pending lines up to the statement (`:ordinal`); `books`: its unmatched items of those amounts
         *   dated no earlier than the oldest pending line's window (an older one never pairs);
         * - `amounts`: how many of each amount each side holds, `allowed` those within the bound. An amount held by more than
         *   `:perAmount` lines or items (a payroll
         *   paid by transfer, a fixed fee) is too common to propose by amount and is left out whole, so no amount can make more than
         *   `:perAmount` squared pairs;
         * - `ranked`: each line with the items of its amount in the window, each line's candidates and each item's ranked by the
         *   entry's own reference (equal once normalised) and then the nearer date, with fixed tie-breaks;
         * - `flag`: whether anything was left out (a common amount, or a line or item with more than `:perSide` candidates), one
         *   row even when no pair is kept;
         * - the answer: the pairs within the first `:perSide` of both sides, in the bank's order, at most `:limit`, with their wide
         *   columns joined back. [lineColumns] is the line's columns on `l`.
         */
        fun candidatesSql(lineColumns: String): String {
            val same =
                "CASE WHEN ${normalised("l.reference")} <> '' AND ${normalised("l.reference")} = ${normalised("b.reference")} " +
                    "THEN 0 ELSE 1 END"
            val nearer = "abs(b.entry_date - l.line_date)"
            return "WITH pending AS MATERIALIZED (SELECT l.id, l.amount, l.line_date, l.batch_no, l.position, l.reference " +
                "FROM bank_statement_line l JOIN bank_statement s ON s.tenant_id = l.tenant_id AND s.id = l.statement_id " +
                "WHERE l.tenant_id = :tenant AND l.bank_account_id = :bank AND l.status = 'PENDIENTE' " +
                "AND s.year * 12 + s.month - 1 <= :ordinal), " +
                "books AS MATERIALIZED (SELECT b.entry_id, b.line_no, b.entry_date, b.posting_seq, b.reference, " +
                "b.debit - b.credit AS amount FROM account_book_lines(:ledger, :through) b " +
                "WHERE b.debit - b.credit IN (SELECT DISTINCT amount FROM pending) " +
                "AND b.entry_date >= (SELECT min(line_date) FROM pending) - $WINDOW_BEFORE AND ${StatementReads.UNMATCHED}), " +
                "amounts AS (SELECT p.amount, p.n AS lines, k.n AS items " +
                "FROM (SELECT amount, count(*) AS n FROM pending GROUP BY amount) p " +
                "JOIN (SELECT amount, count(*) AS n FROM books GROUP BY amount) k ON k.amount = p.amount), " +
                "allowed AS MATERIALIZED (SELECT amount FROM amounts WHERE lines <= :perAmount AND items <= :perAmount), " +
                "ranked AS (SELECT l.id AS line_id, b.entry_id AS item_entry, b.line_no AS item_line, l.line_date AS at_date, " +
                "l.batch_no AS at_batch, l.position AS at_position, " +
                "row_number() OVER (PARTITION BY l.id ORDER BY $same, $nearer, b.entry_date, b.posting_seq, b.entry_id, b.line_no) " +
                "AS line_rank, " +
                "row_number() OVER (PARTITION BY b.entry_id, b.line_no ORDER BY $same, $nearer, l.line_date, l.batch_no, l.position, " +
                "l.id) AS item_rank, " +
                "count(*) OVER (PARTITION BY l.id) AS line_candidates, " +
                "count(*) OVER (PARTITION BY b.entry_id, b.line_no) AS item_candidates " +
                "FROM (SELECT * FROM pending WHERE amount IN (SELECT amount FROM allowed)) l " +
                "JOIN (SELECT * FROM books WHERE amount IN (SELECT amount FROM allowed)) b ON b.amount = l.amount " +
                "AND b.entry_date BETWEEN l.line_date - $WINDOW_BEFORE AND l.line_date + $WINDOW_AFTER), " +
                "flag AS (SELECT EXISTS (SELECT 1 FROM amounts WHERE lines > :perAmount OR items > :perAmount) " +
                "OR EXISTS (SELECT 1 FROM ranked WHERE line_candidates > :perSide OR item_candidates > :perSide) AS left_out), " +
                "kept AS (SELECT k.line_id, k.item_entry, k.item_line, k.at_date, k.at_batch, k.at_position, k.line_rank FROM ranked k " +
                "WHERE k.line_rank <= :perSide AND k.item_rank <= :perSide " +
                "ORDER BY k.at_date, k.at_batch, k.at_position, k.line_id, k.line_rank LIMIT :limit) " +
                "SELECT f.left_out, $lineColumns, b.entry_id, b.line_no, b.entry_date, b.posting_seq, b.debit, b.credit, " +
                "b.description AS item_description, b.entry_number, b.entry_type, b.origin, b.document_type, b.document_id, " +
                "b.reference AS item_reference, b.concept, b.entry_status, b.counterpart_entry_id FROM flag f LEFT JOIN (kept k " +
                "JOIN bank_statement_line l ON l.tenant_id = :tenant AND l.id = k.line_id " +
                "JOIN account_book_lines(:ledger, :through) b ON b.entry_id = k.item_entry AND b.line_no = k.item_line) ON true " +
                "ORDER BY k.at_date, k.at_batch, k.at_position, k.line_id, k.line_rank"
        }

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
