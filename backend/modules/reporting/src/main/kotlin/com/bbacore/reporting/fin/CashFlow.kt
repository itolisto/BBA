package com.bbacore.reporting.fin

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.list.Cursor
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.treasury.api.CashAccounts
import com.bbacore.treasury.api.CashFlowActivity
import com.bbacore.treasury.api.CashFlowMap
import com.bbacore.treasury.api.CashFlowRubroRef
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

// ---- UC-FIN-011 ---------------------------------------------------------------------------------------------------------

/** An amount in and out of the cash, in cents; both never negative, `net` their difference. */
internal data class CashFlowFigure(
    val inflow: Long,
    val outflow: Long,
    val net: Long,
)

/** One rubro's figure in a month or in the range (BR-FIN-013). */
internal data class CashFlowRubroFigure(
    val rubroId: UUID,
    val code: String,
    val name: String,
    val inflow: Long,
    val outflow: Long,
    val net: Long,
)

/** One activity's figure with the rubros that moved (BR-TRE-017). */
internal data class CashFlowActivityFigure(
    val activity: CashFlowActivity,
    val inflow: Long,
    val outflow: Long,
    val net: Long,
    val rubros: List<CashFlowRubroFigure>,
)

internal data class CashFlowMonth(
    val month: Int,
    val opening: Long,
    val activities: List<CashFlowActivityFigure>,
    val unclassified: CashFlowFigure,
    val openingEntries: CashFlowFigure,
    val netChange: Long,
    val closing: Long,
    val balanced: Boolean,
)

internal data class CashFlowTotals(
    val opening: Long,
    val activities: List<CashFlowActivityFigure>,
    val unclassified: CashFlowFigure,
    val openingEntries: CashFlowFigure,
    val netChange: Long,
    val closing: Long,
)

internal data class CashFlowAccount(
    val id: UUID,
    val code: String,
    val name: String,
)

internal data class CashFlowResponse(
    val year: Int,
    val fromMonth: Int,
    val toMonth: Int,
    val preliminary: Boolean,
    val method: String,
    val cashAccounts: List<CashFlowAccount>,
    val months: List<CashFlowMonth>,
    val totals: CashFlowTotals,
)

// ---- UC-FIN-012 ---------------------------------------------------------------------------------------------------------

internal data class CashFlowRubroRefResponse(
    val id: UUID,
    val code: String,
    val name: String,
)

internal data class CashFlowCounterpart(
    val lineNo: Int,
    val accountId: UUID,
    val code: String,
    val name: String,
    val rubro: CashFlowRubroRefResponse?,
    val inflow: Long,
    val outflow: Long,
    val inBucket: Boolean,
)

internal data class CashFlowEntry(
    val entryId: UUID,
    val number: String,
    val type: String,
    val date: LocalDate,
    val concept: String?,
    val status: String,
    val cashAmount: Long,
    val amount: Long,
    val counterparts: List<CashFlowCounterpart>,
)

internal data class CashFlowLinesTotals(
    val entries: Long,
    val inflow: Long,
    val outflow: Long,
    val net: Long,
)

internal data class CashFlowLinesResponse(
    val year: Int,
    val month: Int,
    val bucket: String,
    val rubroId: UUID?,
    val direction: String?,
    val totals: CashFlowLinesTotals,
    val items: List<CashFlowEntry>,
    val page: PageInfo,
)

/** What a request of UC-FIN-012 asks, already checked (`QUERY_PARAM_INVALID` is the controller's). */
internal class CashFlowBucket(
    val name: String,
    val rubroId: UUID?,
    val direction: String?,
)

/**
 * UC-FIN-011 and UC-FIN-012, the cash-flow statement and the movements behind a figure (slice 18e, BR-FIN-012..014, BR-TRE-001,
 * BR-TRE-017). The direct method by counterpart: every entry with a cash line, its cash being the posting accounts under group 111
 * (`treasury.api.CashAccounts`), is read at its lines. When the entry's cash lines net to something, each of its other lines gives
 * its credit as an inflow and its debit as an outflow, gross, to the rubro its account has through the map
 * (`treasury.api.CashFlowMap`); an entry whose cash nets to zero (a transfer between the company's cash accounts) and an entry with
 * no cash line leave out. Entries of class AP and the reversals of one are shown apart. Nothing is stored: the opening and the closing
 * are the cash accounts' stored balances (C-001) and the month is the entry's date. One snapshot of the database, so the figures agree
 * with the trial balance and "Caja y bancos" at the same moment.
 */
@Service
internal class CashFlowService(
    private val jdbc: JdbcClient,
    private val cashAccounts: CashAccounts,
    private val flowMap: CashFlowMap,
    private val clock: Clock,
    @Value("\${bba.reports.csv-max-lines:50000}") private val csvMaxLines: Int,
) {
    private class Counterpart(
        val month: Int,
        val opening: Boolean,
        val accountId: UUID,
        val inflow: Long,
        val outflow: Long,
    )

    private class Figures(
        var inflow: Long = 0,
        var outflow: Long = 0,
    ) {
        fun add(
            inflow: Long,
            outflow: Long,
        ) {
            this.inflow += inflow
            this.outflow += outflow
        }

        fun toFigure() = CashFlowFigure(inflow, outflow, inflow - outflow)
    }

    /** UC-FIN-011. The defaults of A2 are the controller's to decide: [year], [fromMonth] and [toMonth] arrive resolved. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun statement(
        year: Int,
        fromMonth: Int,
        toMonth: Int,
    ): CashFlowResponse {
        val cash = cashAccounts.all()
        val effective = flowMap.effectiveRubros()
        val rubros = flowMap.rubros().associateBy { it.id }
        val counterparts = if (cash.isEmpty()) emptyList() else counterparts(cash.map { it.id }, year, fromMonth, toMonth)
        val stored = if (cash.isEmpty()) emptyMap() else storedNets(cash.map { it.id }, year, toMonth)

        var opening = stored.filterKeys { it < YearMonth.of(year, fromMonth) }.values.sum()
        val months =
            (fromMonth..toMonth).map { month ->
                val inMonth = counterparts.filter { it.month == month }
                val byRubro = HashMap<UUID, Figures>()
                val unclassified = Figures()
                val openingEntries = Figures()
                inMonth.forEach { row ->
                    val target =
                        when {
                            row.opening -> openingEntries
                            else -> effective[row.accountId]?.let { byRubro.getOrPut(it) { Figures() } } ?: unclassified
                        }
                    target.add(row.inflow, row.outflow)
                }
                val activities = activities(byRubro, rubros)
                val netChange = inMonth.sumOf { it.inflow - it.outflow }
                val closing = opening + (stored[YearMonth.of(year, month)] ?: 0L)
                CashFlowMonth(
                    month = month,
                    opening = opening,
                    activities = activities,
                    unclassified = unclassified.toFigure(),
                    openingEntries = openingEntries.toFigure(),
                    netChange = netChange,
                    closing = closing,
                    balanced = opening + netChange == closing,
                ).also { opening = closing }
            }
        return CashFlowResponse(
            year = year,
            fromMonth = fromMonth,
            toMonth = toMonth,
            preliminary = true,
            method = "DIRECT",
            cashAccounts = cash.map { CashFlowAccount(it.id, it.code, it.name) },
            months = months,
            totals =
                CashFlowTotals(
                    opening = months.first().opening,
                    activities = merged(months.map { it.activities }),
                    unclassified = months.map { it.unclassified }.let { sum(it) },
                    openingEntries = months.map { it.openingEntries }.let { sum(it) },
                    netChange = months.sumOf { it.netChange },
                    closing = months.last().closing,
                ),
        )
    }

    /** The three activities in their fixed order, each with the rubros that moved, by code. */
    private fun activities(
        byRubro: Map<UUID, Figures>,
        rubros: Map<UUID, CashFlowRubroRef>,
    ): List<CashFlowActivityFigure> =
        CashFlowActivity.entries.map { activity ->
            val figures =
                byRubro
                    .mapNotNull { (id, f) -> rubros[id]?.takeIf { it.activity == activity }?.let { it to f } }
                    .filter { (_, f) -> f.inflow != 0L || f.outflow != 0L }
                    .sortedBy { (rubro, _) -> rubro.code }
                    .map { (rubro, f) -> CashFlowRubroFigure(rubro.id, rubro.code, rubro.name, f.inflow, f.outflow, f.inflow - f.outflow) }
            CashFlowActivityFigure(
                activity,
                figures.sumOf { it.inflow },
                figures.sumOf { it.outflow },
                figures.sumOf { it.net },
                figures,
            )
        }

    private fun merged(months: List<List<CashFlowActivityFigure>>): List<CashFlowActivityFigure> =
        CashFlowActivity.entries.map { activity ->
            val rubros =
                months
                    .flatMap { m -> m.first { it.activity == activity }.rubros }
                    .groupBy { it.rubroId }
                    .map { (id, rows) ->
                        val first = rows.first()
                        CashFlowRubroFigure(
                            id,
                            first.code,
                            first.name,
                            rows.sumOf { it.inflow },
                            rows.sumOf { it.outflow },
                            rows.sumOf { it.net },
                        )
                    }.sortedBy { it.code }
            CashFlowActivityFigure(activity, rubros.sumOf { it.inflow }, rubros.sumOf { it.outflow }, rubros.sumOf { it.net }, rubros)
        }

    private fun sum(figures: List<CashFlowFigure>) =
        CashFlowFigure(figures.sumOf { it.inflow }, figures.sumOf { it.outflow }, figures.sumOf { it.net })

    /** The classification's one statement: the counterpart lines of the range's entries with cash, by month, opening flag, account. */
    private fun counterparts(
        cash: List<UUID>,
        year: Int,
        fromMonth: Int,
        toMonth: Int,
    ): List<Counterpart> =
        jdbc
            .sql(COUNTERPARTS_SQL)
            .param("tenant", TenantContext.require())
            .param("cash", SqlArrayValue("uuid", *cash.toTypedArray()))
            .param("first", YearMonth.of(year, fromMonth).atDay(1))
            .param("last", YearMonth.of(year, toMonth).atEndOfMonth())
            .query { rs, _ ->
                Counterpart(
                    rs.getInt("month"),
                    rs.getBoolean("opening"),
                    rs.getObject("account_id", UUID::class.java),
                    rs.getLong("inflow"),
                    rs.getLong("outflow"),
                )
            }.list()

    /** The cash accounts' stored net (debit less credit) of every period up to the range's last month, by period. */
    private fun storedNets(
        cash: List<UUID>,
        year: Int,
        toMonth: Int,
    ): Map<YearMonth, Long> =
        jdbc
            .sql(STORED_NETS_SQL)
            .param("tenant", TenantContext.require())
            .param("cash", SqlArrayValue("uuid", *cash.toTypedArray()))
            .param("year", year)
            .param("to", toMonth)
            .query { rs, _ -> YearMonth.of(rs.getInt("year"), rs.getInt("month")) to rs.getLong("net") }
            .list()
            .toMap()

    /** The year, the first and the last month of A2's defaults, by the Guatemala date. */
    fun defaults(
        year: Int?,
        fromMonth: Int?,
        toMonth: Int?,
    ): Triple<Int, Int, Int> {
        val today = BusinessDate.today(clock)
        val resolvedYear = year ?: today.year
        val from = fromMonth ?: 1
        val to = toMonth ?: maxOf(from, if (resolvedYear == today.year) today.monthValue else 12)
        return Triple(resolvedYear, from, to)
    }

    // ---- UC-FIN-012 ---------------------------------------------------------------------------------------------------------

    private class Accounts(
        val cash: List<UUID>,
        /** The accounts the bucket takes (activity buckets), or the classified ones (`SIN_CLASIFICAR`), or none. */
        val ids: List<UUID>,
        val byAccount: Map<UUID, UUID>,
    )

    private class Page(
        val entry: CashFlowEntry,
        val postingSeq: Long,
    )

    private fun accounts(bucket: CashFlowBucket): Accounts {
        val cash = cashAccounts.all().map { it.id }
        val effective = flowMap.effectiveRubros()
        val rubros = flowMap.rubros().associateBy { it.id }
        val ids =
            when (bucket.name) {
                SIN_CLASIFICAR -> effective.keys.toList()
                SALDOS_APERTURA -> emptyList()
                else ->
                    effective
                        .filter { (_, rubroId) ->
                            rubros[rubroId]?.activity?.name == bucket.name && (bucket.rubroId == null || rubroId == bucket.rubroId)
                        }.keys
                        .toList()
            }
        return Accounts(cash, ids, effective)
    }

    private fun inBucket(
        bucket: CashFlowBucket,
        accounts: Accounts,
        accountId: UUID,
        inflow: Long,
        outflow: Long,
    ): Boolean {
        if (accountId in accounts.cash) return false
        val account =
            when (bucket.name) {
                SALDOS_APERTURA -> true
                SIN_CLASIFICAR -> accountId !in accounts.ids
                else -> accountId in accounts.ids
            }
        return account && (bucket.direction != "IN" || inflow > 0) && (bucket.direction != "OUT" || outflow > 0)
    }

    private fun scope(
        year: Int,
        month: Int,
        bucket: CashFlowBucket,
    ) = "cash-flow-lines:$year:$month:${bucket.name}:${bucket.rubroId ?: "-"}:${bucket.direction ?: "-"}"

    /** UC-FIN-012: a page of the entries behind a figure, with the figure's totals. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun lines(
        year: Int,
        month: Int,
        bucket: CashFlowBucket,
        cursor: String?,
        size: Int,
    ): CashFlowLinesResponse {
        val accounts = accounts(bucket)
        val scope = scope(year, month, bucket)
        val after = cursor?.let { Cursor.decode(it, scope, 3) }?.let { (date, seq, id) -> Triple(parseDate(date), seq.toLongOrNull(), id) }
        if (after != null && (after.second == null || JsonUuid.parse(after.third) == null)) throw Cursor.invalid()
        val (pageEntries, hasNext) = entries(year, month, bucket, accounts, after, size)
        val items = withCounterparts(pageEntries, bucket, accounts)
        val totals = totals(year, month, bucket, accounts)
        val last = pageEntries.lastOrNull()
        return CashFlowLinesResponse(
            year = year,
            month = month,
            bucket = bucket.name,
            rubroId = bucket.rubroId,
            direction = bucket.direction,
            totals = totals,
            items = items,
            page =
                PageInfo(
                    size,
                    hasNext,
                    if (hasNext &&
                        last != null
                    ) {
                        Cursor.encode(scope, last.date.toString(), last.postingSeq.toString(), last.id.toString())
                    } else {
                        null
                    },
                ),
        )
    }

    /** Every entry of the figure, with its counterpart lines, for the CSV (A1), or `FIN_EXPORT_TOO_LARGE` (E2). */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun allLines(
        year: Int,
        month: Int,
        bucket: CashFlowBucket,
    ): List<CashFlowEntry> {
        val accounts = accounts(bucket)
        val (pageEntries, hasNext) = entries(year, month, bucket, accounts, null, csvMaxLines)
        if (hasNext) throw tooLarge()
        return withCounterparts(pageEntries, bucket, accounts, csvMaxLines)
    }

    private fun tooLarge() = ApiException(FinErrorCode.FIN_EXPORT_TOO_LARGE, mapOf("max" to csvMaxLines))

    private class EntryRow(
        val id: UUID,
        val number: String,
        val type: String,
        val date: LocalDate,
        val concept: String?,
        val status: String,
        val postingSeq: Long,
        val cashNet: Long,
    )

    private fun entries(
        year: Int,
        month: Int,
        bucket: CashFlowBucket,
        accounts: Accounts,
        after: Triple<LocalDate, Long?, String>?,
        size: Int,
    ): Pair<List<EntryRow>, Boolean> {
        if (accounts.cash.isEmpty()) return emptyList<EntryRow>() to false
        val sql = entriesSql(bucket, after != null)
        var statement =
            jdbc
                .sql(sql)
                .param("tenant", TenantContext.require())
                .param("cash", SqlArrayValue("uuid", *accounts.cash.toTypedArray()))
                .param("first", YearMonth.of(year, month).atDay(1))
                .param("last", YearMonth.of(year, month).atEndOfMonth())
                .param("opening", bucket.name == SALDOS_APERTURA)
                .param("limit", size + 1)
        if (bucket.name != SALDOS_APERTURA) statement = statement.param("ids", SqlArrayValue("uuid", *accounts.ids.toTypedArray()))
        if (after != null) {
            statement =
                statement
                    .param("afterDate", after.first)
                    .param("afterSeq", checkNotNull(after.second))
                    .param("afterId", UUID.fromString(after.third))
        }
        val rows =
            statement
                .query { rs, _ ->
                    EntryRow(
                        rs.getObject("id", UUID::class.java),
                        rs.getString("number"),
                        rs.getString("type"),
                        rs.getDate("entry_date").toLocalDate(),
                        rs.getString("concept"),
                        rs.getString("status"),
                        rs.getLong("posting_seq"),
                        rs.getLong("cash_net"),
                    )
                }.list()
        return rows.take(size) to (rows.size > size)
    }

    private fun withCounterparts(
        rows: List<EntryRow>,
        bucket: CashFlowBucket,
        accounts: Accounts,
        cap: Int? = null,
    ): List<CashFlowEntry> {
        if (rows.isEmpty()) return emptyList()
        val rubros = flowMap.rubros().associateBy { it.id }
        val lines =
            jdbc
                .sql(COUNTERPART_LINES_SQL)
                .param("tenant", TenantContext.require())
                .param("cash", SqlArrayValue("uuid", *accounts.cash.toTypedArray()))
                .param("entries", SqlArrayValue("uuid", *rows.map { it.id }.toTypedArray()))
                .param("limit", cap?.plus(1) ?: (rows.size * MAX_ENTRY_LINES))
                .query { rs, _ ->
                    Triple(
                        rs.getObject("entry_id", UUID::class.java),
                        rs.getInt("line_no"),
                        arrayOf(
                            rs.getObject("account_id", UUID::class.java),
                            rs.getString("code"),
                            rs.getString("name"),
                            rs.getLong("debit"),
                            rs.getLong("credit"),
                        ),
                    )
                }.list()
                .also { if (cap != null && it.size > cap) throw tooLarge() }
                .groupBy { it.first }
        return rows.map { row ->
            val counterparts =
                lines[row.id].orEmpty().map { (_, lineNo, cells) ->
                    val accountId = cells[0] as UUID
                    val inflow = cells[4] as Long
                    val outflow = cells[3] as Long
                    val rubro = accounts.byAccount[accountId]?.let { rubros[it] }
                    CashFlowCounterpart(
                        lineNo = lineNo,
                        accountId = accountId,
                        code = cells[1] as String,
                        name = cells[2] as String,
                        rubro = rubro?.let { CashFlowRubroRefResponse(it.id, it.code, it.name) },
                        inflow = inflow,
                        outflow = outflow,
                        inBucket = inBucket(bucket, accounts, accountId, inflow, outflow),
                    )
                }
            CashFlowEntry(
                entryId = row.id,
                number = row.number,
                type = row.type,
                date = row.date,
                concept = row.concept,
                status = row.status,
                cashAmount = row.cashNet,
                amount = counterparts.filter { it.inBucket }.sumOf { it.inflow - it.outflow },
                counterparts = counterparts,
            )
        }
    }

    private fun totals(
        year: Int,
        month: Int,
        bucket: CashFlowBucket,
        accounts: Accounts,
    ): CashFlowLinesTotals {
        if (accounts.cash.isEmpty()) return CashFlowLinesTotals(0, 0, 0, 0)
        val sql = totalsSql(bucket)
        var statement =
            jdbc
                .sql(sql)
                .param("tenant", TenantContext.require())
                .param("cash", SqlArrayValue("uuid", *accounts.cash.toTypedArray()))
                .param("first", YearMonth.of(year, month).atDay(1))
                .param("last", YearMonth.of(year, month).atEndOfMonth())
                .param("opening", bucket.name == SALDOS_APERTURA)
        if (bucket.name != SALDOS_APERTURA) statement = statement.param("ids", SqlArrayValue("uuid", *accounts.ids.toTypedArray()))
        return statement
            .query { rs, _ ->
                val inflow = rs.getLong("inflow")
                val outflow = rs.getLong("outflow")
                CashFlowLinesTotals(rs.getLong("entries"), inflow, outflow, inflow - outflow)
            }.single()
    }

    private fun parseDate(text: String): LocalDate = runCatching { LocalDate.parse(text) }.getOrElse { throw Cursor.invalid() }

    private object JsonUuid {
        fun parse(text: String): UUID? = runCatching { UUID.fromString(text) }.getOrNull()
    }

    companion object {
        const val SIN_CLASIFICAR = "SIN_CLASIFICAR"

        /** The most lines an entry holds (BR-JRN-001), the bound of a page's counterpart lines. */
        const val MAX_ENTRY_LINES = 500
        const val SALDOS_APERTURA = "SALDOS_APERTURA"
        val BUCKETS = setOf("OPERACION", "INVERSION", "FINANCIAMIENTO", SIN_CLASIFICAR, SALDOS_APERTURA)

        /** The SQL condition on a counterpart line `x` that puts it in the bucket, and the opening flag the entry must have. */
        fun condition(bucket: CashFlowBucket): String {
            val account =
                when (bucket.name) {
                    SALDOS_APERTURA -> "TRUE"
                    SIN_CLASIFICAR -> "NOT (x.account_id = ANY(:ids))"
                    else -> "x.account_id = ANY(:ids)"
                }
            val direction =
                when (bucket.direction) {
                    "IN" -> " AND x.credit > 0"
                    "OUT" -> " AND x.debit > 0"
                    else -> ""
                }
            return "NOT (x.account_id = ANY(:cash)) AND $account$direction"
        }

        /** [ENTRIES_HEAD_SQL] with the bucket's counterpart test and the page's order; [withCursor] adds the keyset condition. */
        fun entriesSql(
            bucket: CashFlowBucket,
            withCursor: Boolean,
        ): String =
            ENTRIES_HEAD_SQL + " AND EXISTS (SELECT 1 FROM journal_entry_line x WHERE x.tenant_id = :tenant AND x.entry_id = c.entry_id " +
                "AND ${condition(bucket)})" +
                (if (withCursor) " AND (e.entry_date, e.posting_seq, e.id) > (:afterDate, :afterSeq, :afterId)" else "") +
                " ORDER BY e.entry_date, e.posting_seq, e.id LIMIT :limit"

        /** [TOTALS_HEAD_SQL] with the bucket's counterpart test. */
        fun totalsSql(bucket: CashFlowBucket): String = TOTALS_HEAD_SQL.replace("/*CONDITION*/", condition(bucket))

        /**
         * The cash lines' entries of the range with a cash that nets to something (`journal_entry_line_account_book_idx`, a range of
         * dates for each cash account), then each such entry's other lines through `journal_entry_line_entry_uq`; an entry of class AP
         * or the reversal of one (`journal_entry.reversal_of`, by the entry's unique key) is the opening's. Grouped by month, opening
         * flag and account: a few hundred rows, however many entries.
         */
        const val COUNTERPARTS_SQL =
            """
            WITH cash_entries AS (
              SELECT l.entry_id
              FROM journal_entry_line l
              WHERE l.tenant_id = :tenant AND l.account_id = ANY(:cash) AND l.entry_date BETWEEN :first AND :last
              GROUP BY l.entry_id
              HAVING sum(l.debit) <> sum(l.credit)
            )
            SELECT extract(month FROM e.entry_date)::int AS month,
                   coalesce(e.type = 'AP' OR o.type = 'AP', false) AS opening,
                   x.account_id, sum(x.credit) AS inflow, sum(x.debit) AS outflow
            FROM cash_entries c
            JOIN journal_entry e ON e.tenant_id = :tenant AND e.id = c.entry_id AND e.entry_date BETWEEN :first AND :last
            LEFT JOIN journal_entry o ON o.tenant_id = e.tenant_id AND o.id = e.reversal_of
            JOIN journal_entry_line x ON x.tenant_id = :tenant AND x.entry_id = c.entry_id AND NOT (x.account_id = ANY(:cash))
            GROUP BY 1, 2, 3
            ORDER BY 1, 2, 3
            """

        /** The cash accounts' stored net of every period through `:year`'s month `:to`: the primary key and `account_period_balance_account_idx`. */
        const val STORED_NETS_SQL =
            """
            SELECT p.year, p.month, sum(b.debit) - sum(b.credit) AS net
            FROM account_period_balance b
            JOIN accounting_period p ON p.tenant_id = b.tenant_id AND p.id = b.period_id
            WHERE b.tenant_id = :tenant AND b.account_id = ANY(:cash) AND (p.year < :year OR (p.year = :year AND p.month <= :to))
            GROUP BY p.year, p.month
            ORDER BY p.year, p.month
            """

        /** The month's entries with cash that nets to something and the opening flag asked; a bucket's condition is added to it. */
        const val ENTRIES_HEAD_SQL =
            """
            WITH cash_entries AS (
              SELECT l.entry_id, sum(l.debit) - sum(l.credit) AS cash_net
              FROM journal_entry_line l
              WHERE l.tenant_id = :tenant AND l.account_id = ANY(:cash) AND l.entry_date BETWEEN :first AND :last
              GROUP BY l.entry_id
              HAVING sum(l.debit) <> sum(l.credit)
            )
            SELECT e.id, e.number, e.type, e.entry_date, e.concept, e.status, e.posting_seq, c.cash_net
            FROM cash_entries c
            JOIN journal_entry e ON e.tenant_id = :tenant AND e.id = c.entry_id AND e.entry_date BETWEEN :first AND :last
            LEFT JOIN journal_entry o ON o.tenant_id = e.tenant_id AND o.id = e.reversal_of
            WHERE coalesce(e.type = 'AP' OR o.type = 'AP', false) = :opening
            """

        /** The figure's own aggregate: the counterpart lines in the bucket, and how many entries they belong to. */
        const val TOTALS_HEAD_SQL =
            """
            WITH cash_entries AS (
              SELECT l.entry_id
              FROM journal_entry_line l
              WHERE l.tenant_id = :tenant AND l.account_id = ANY(:cash) AND l.entry_date BETWEEN :first AND :last
              GROUP BY l.entry_id
              HAVING sum(l.debit) <> sum(l.credit)
            )
            SELECT count(DISTINCT x.entry_id) AS entries, coalesce(sum(x.credit), 0) AS inflow, coalesce(sum(x.debit), 0) AS outflow
            FROM cash_entries c
            JOIN journal_entry e ON e.tenant_id = :tenant AND e.id = c.entry_id AND e.entry_date BETWEEN :first AND :last
            LEFT JOIN journal_entry o ON o.tenant_id = e.tenant_id AND o.id = e.reversal_of
            JOIN journal_entry_line x ON x.tenant_id = :tenant AND x.entry_id = c.entry_id
            WHERE coalesce(e.type = 'AP' OR o.type = 'AP', false) = :opening AND /*CONDITION*/
            """

        /** The other lines of a page's entries, by entry and line number (`journal_entry_line_entry_uq`). */
        const val COUNTERPART_LINES_SQL =
            """
            SELECT x.entry_id, x.line_no, x.account_id, a.code, a.name, x.debit, x.credit
            FROM journal_entry_line x
            JOIN account a ON a.tenant_id = x.tenant_id AND a.id = x.account_id
            WHERE x.tenant_id = :tenant AND x.entry_id = ANY(:entries) AND NOT (x.account_id = ANY(:cash))
            ORDER BY x.entry_id, x.line_no
            LIMIT :limit
            """
    }
}
