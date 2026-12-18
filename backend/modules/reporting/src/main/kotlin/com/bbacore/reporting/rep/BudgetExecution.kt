package com.bbacore.reporting.rep

import com.bbacore.approval.api.Approvals
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.reporting.fin.CellScope
import com.bbacore.reporting.fin.DimensionActuals
import com.bbacore.reporting.fin.DimensionCell
import com.bbacore.reporting.fin.DimensionFilter
import com.bbacore.reporting.fin.IncomeSection
import com.bbacore.reporting.fin.RepPermissions
import io.swagger.v3.oas.annotations.Hidden
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.Instant
import java.util.UUID

// Slice 18d: the budget against the actual (UC-REP-016, BR-REP-020), and the budget beside the board's and the monthly results'
// actual (UC-REP-005 `budget`, UC-REP-007 `budget`, BR-REP-021).

/** One of a year's approved versions (BR-REP-017). */
internal data class ApprovedVersion(
    val id: UUID,
    val number: Int,
    val roundId: UUID?,
)

/** A year's version in force and its original, the latter only when it is another version (BR-REP-017). */
internal data class ApprovedVersions(
    val inForce: ApprovedVersion?,
    val original: ApprovedVersion?,
)

/** A posting account (families 1 to 6) that UC-REP-016's `accountId` may name. */
internal data class ResultAccount(
    val id: UUID,
    val code: String,
    val name: String,
    val status: String,
)

/**
 * The budget's reads that slice 18d shares between UC-REP-016, the board and the monthly results, each in its caller's read-only
 * snapshot: the year's approved versions ([APPROVED_VERSIONS_SQL]), a version's lines (`BudgetService.lines`, 18c's read) and a
 * result account ([RESULT_ACCOUNT_SQL]).
 */
@Component
internal class BudgetReads(
    private val jdbc: JdbcClient,
    private val budgets: BudgetService,
    private val approvals: Approvals,
) {
    fun approved(year: Int): ApprovedVersions {
        val rows =
            jdbc
                .sql(APPROVED_VERSIONS_SQL)
                .param("tenant", TenantContext.require())
                .param("year", year)
                .query { rs, _ ->
                    ApprovedVersion(
                        rs.getObject("id", UUID::class.java),
                        rs.getInt("number"),
                        rs.getObject("current_round_id", UUID::class.java),
                    ) to rs.getString("status")
                }.list()
        val inForce = rows.firstOrNull { it.second == BudgetStatus.APROBADA.name }?.first
        // The rows come by number, so the first is the lowest ever approved (BR-REP-017).
        return ApprovedVersions(inForce, rows.firstOrNull()?.first?.takeIf { it.id != inForce?.id })
    }

    /**
     * The version's cells of the result families 4 to 6, the ones the board's tile, the monthly results and the execution report
     * read (V270: a version also holds families 1 to 3, which none of them reads yet).
     */
    fun lines(version: ApprovedVersion): List<BudgetLineRow> = budgets.lines(version.id).filter { it.account.section != null }

    /** The year's original per cell (BR-REP-017, V270): each cell in the first approved version that carried it. */
    fun originalCells(year: Int): List<BudgetLineRow> = budgets.originalLines(year)

    /** The same for the result families 4 to 6 only, as [lines]. */
    fun originalLines(year: Int): List<BudgetLineRow> = budgets.originalLines(year).filter { it.account.section != null }

    /** Every cell of the version, the balance-sheet families included: what UC-REP-016 reads (BR-REP-028). */
    fun cells(version: ApprovedVersion): List<BudgetLineRow> = budgets.lines(version.id)

    /** Whether [id] is a cost centre (or a business line) of the company: UC-REP-016's filters name only those. */
    fun dimensionExists(
        table: String,
        id: UUID,
    ): Boolean {
        require(table == "cost_center" || table == "business_line")
        return jdbc
            .sql("SELECT 1 FROM $table WHERE tenant_id = :tenant AND id = :id")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query(Int::class.java)
            .optional()
            .isPresent
    }

    /** When [version]'s round closed: its approval. */
    fun approvedAt(version: ApprovedVersion): Instant? = version.roundId?.let { approvals.summaries(listOf(it))[it]?.closedAt }

    fun resultAccount(id: UUID): ResultAccount? =
        jdbc
            .sql(RESULT_ACCOUNT_SQL)
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query {
                rs,
                _,
                ->
                ResultAccount(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name"), rs.getString("status"))
            }.optional()
            .orElse(null)

    internal companion object {
        /** `budget_version_year_number_uq (tenant_id, fiscal_year, number)`: a year's few versions, the approved ones by number. */
        const val APPROVED_VERSIONS_SQL =
            "SELECT id, number, status, current_round_id FROM budget_version WHERE tenant_id = :tenant AND fiscal_year = :year " +
                "AND status IN ('APROBADA', 'REEMPLAZADA') ORDER BY number"

        /** `account`'s primary key: a posting account of any family (BR-REP-014's accounts), else none. */
        const val RESULT_ACCOUNT_SQL =
            "SELECT id, code, name, status FROM account WHERE tenant_id = :tenant AND id = :id AND role = 'POSTING'"
    }
}

/** A budget line's section of the income statement (BR-FIN-004), by the statement's own classifier. */
internal val BudgetLineRow.income: IncomeSection get() = checkNotNull(IncomeSection.of(account.code)) { "line on ${account.code}" }

/** [month]'s amount (1..12) of the line in the credit direction: a debit-side line (a cost, an expense, a contra account) negative. */
internal fun BudgetLineRow.credit(month: Int): Long = amounts.months[month - 1].let { if (income.creditSide) it else -it }

/** BR-REP-021: the budgeted net sales of [months], the lines of family 41 less those of its contra accounts. */
internal fun List<BudgetLineRow>.netSales(months: IntRange): Long =
    filter { BudgetSection.of(it.income) == BudgetSection.NET_SALES }.sumOf { line -> months.sumOf { line.credit(it) } }

/** BR-REP-021: the budgeted result of [month], `RESULT_BEFORE_TAX` of the lines (income less costs and expenses). */
internal fun List<BudgetLineRow>.result(month: Int): Long = sumOf { it.credit(month) }

// ---- UC-REP-016 (V270: "Ejecución y alertas", BR-REP-020, BR-REP-028, BR-REP-029) -------------------------------------------------

/** UC-REP-016's views: the groups, the cells, the monthly alerts, and the cells beside last year's. */
internal enum class BudgetView { GROUPS, CELLS, ALERTS, HISTORY }

/**
 * BR-REP-028's groups: BR-FIN-004's sections for the families 4 to 6 (the names of [BudgetSection]) and Activo, Pasivo and Capital
 * for 1 to 3. [creditSide] is the direction of the group's figures; a cell of the other direction inside it (a contra account, a
 * financial expense) is subtracted.
 */
internal enum class BudgetGroup(
    val creditSide: Boolean,
) {
    NET_SALES(true),
    COST_OF_SALES(false),
    OPERATING_EXPENSES(false),
    OTHER_INCOME(true),
    FINANCIAL_ITEMS(true),
    ASSET(false),
    LIABILITY(true),
    EQUITY(true),
    ;

    companion object {
        fun of(code: String): BudgetGroup =
            when (code.first()) {
                '1' -> ASSET
                '2' -> LIABILITY
                '3' -> EQUITY
                else -> valueOf(BudgetSection.of(code).name)
            }
    }
}

/** BR-REP-028's six states of a cell on the debit side, in the order the rule tests them. */
internal enum class BudgetState {
    SIN_PRESUPUESTO,
    SOBREGIRADO,
    SIN_ASIGNACION,
    AGOTADO,
    ALERTA,
    DISPONIBLE,
    ;

    companion object {
        /** The states a month's alert lists (BR-REP-028): the cells that need a look. */
        val ALERTING = setOf(SIN_PRESUPUESTO, SOBREGIRADO, AGOTADO, ALERTA)

        /** BR-REP-028: the state of [authorized] against what is [consumed] (Real + Comprometido), [percent] the year's threshold. */
        fun of(
            authorized: Long,
            consumed: Long,
            percent: Int,
        ): BudgetState {
            val available = authorized - consumed
            return when {
                authorized <= 0 && consumed > 0 -> SIN_PRESUPUESTO
                available < 0 -> SOBREGIRADO
                authorized <= 0 -> SIN_ASIGNACION
                available == 0L -> AGOTADO
                (Threshold.basisPoints(consumed, authorized) ?: 0L) >= percent * BASIS_PER_PERCENT -> ALERTA
                else -> DISPONIBLE
            }
        }

        private const val BASIS_PER_PERCENT = 100L
    }
}

@Schema(description = "UC-REP-016: Autorizado, Real, Comprometido and Disponible of a cell, a group or the whole, in cents (BR-REP-028)")
internal data class BudgetFigures(
    @field:Schema(description = "The amount in force") val authorized: Long,
    @field:Schema(description = "The books' movement in the account's own direction, closing lines apart (BR-REP-020)") val actual: Long,
    @field:Schema(description = "The reservations that count (BR-REP-033); 0 on the credit side and where none exists") val committed: Long,
    @field:Schema(description = "authorized - actual - committed") val available: Long,
    @field:Schema(
        description = "(actual + committed) in basis points of authorized, half away from zero; null when authorized is 0 or below",
    )
    val usedBp: Long?,
    @field:Schema(description = "BR-REP-028; null on the credit side") val state: BudgetState?,
)

@Schema(description = "UC-REP-016 `HISTORY`: the same figures of the year before, the same months")
internal data class BudgetPrevious(
    val authorized: Long,
    val actual: Long,
)

@Schema(description = "UC-REP-016: a row's account")
internal data class BudgetExecutionAccount(
    val id: UUID,
    val code: String,
    val name: String,
    @field:Schema(description = "ACTIVE or INACTIVE") val status: String,
)

@Schema(description = "UC-REP-016: a group of BR-REP-028 with its figures in the group's direction")
internal data class BudgetExecutionGroup(
    @field:Schema(
        allowableValues =
            ["NET_SALES", "COST_OF_SALES", "OPERATING_EXPENSES", "OTHER_INCOME", "FINANCIAL_ITEMS", "ASSET", "LIABILITY", "EQUITY"],
    )
    val key: String,
    val creditSide: Boolean,
    @field:Schema(description = "How many cells of the group are in the answer") val cellCount: Int,
    @field:Schema(description = "The original version's amount of the range; null when there is no separate original") val original: Long?,
    val figures: BudgetFigures,
    @field:Schema(description = "Only in the view HISTORY") val previous: BudgetPrevious?,
)

@Schema(description = "UC-REP-016: one cell (account x cost centre x business line), or one cell and month in the view ALERTS")
internal data class BudgetExecutionRow(
    @field:Schema(description = "1..12, only in the view ALERTS") val month: Int?,
    val account: BudgetExecutionAccount,
    @field:Schema(description = "Null is \"Sin asignar\"") val costCenter: BudgetDimensionRef?,
    @field:Schema(description = "Null is \"Sin asignar\"") val businessLine: BudgetDimensionRef?,
    val group: String,
    @field:Schema(description = "The account's own direction (BR-REP-014)") val creditSide: Boolean,
    @field:Schema(description = "The original version's amount of the range; null when there is no separate original") val original: Long?,
    val figures: BudgetFigures,
    @field:Schema(description = "Only in the view HISTORY") val previous: BudgetPrevious?,
)

@Schema(description = "UC-REP-016: the cells on the debit side added up, and how many are in each state")
internal data class BudgetMetrics(
    val authorized: Long,
    val actual: Long,
    val committed: Long,
    val available: Long,
    val usedBp: Long?,
    @field:Schema(description = "BR-REP-028's six states, each with its count of cells; every key is present")
    val states: Map<String, Int>,
)

@Schema(description = "UC-REP-016: RESULT_BEFORE_TAX of the budget and of the books over the range (the five income statement groups)")
internal data class BudgetExecutionResult(
    val authorized: Long,
    val actual: Long,
)

@Schema(description = "UC-REP-016: the year's version in force")
internal data class BudgetExecutionVersion(
    val id: UUID,
    val number: Int,
    @field:Schema(description = "Its round's closing time") val approvedAt: Instant?,
)

@Schema(description = "UC-REP-016: the budget against the actual of a range of months of one fiscal year")
internal data class BudgetExecutionResponse(
    val year: Int,
    val fromMonth: Int,
    val toMonth: Int,
    @field:Schema(allowableValues = ["GROUPS", "CELLS", "ALERTS", "HISTORY"]) val view: String,
    @field:Schema(description = "True while BR-FIN-004 is Draft") val preliminary: Boolean,
    @field:Schema(description = "Null without an approved version (A1)") val version: BudgetExecutionVersion?,
    @field:Schema(description = "Null when it is the version in force or there is none") val original: BudgetVersionRef?,
    @field:Schema(description = "The year's warning threshold (BR-REP-029)") val thresholdPercent: Int,
    val metrics: BudgetMetrics,
    @field:Schema(description = "Every view answers its groups") val groups: List<BudgetExecutionGroup>,
    @field:Schema(description = "Empty in the view GROUPS") val rows: List<BudgetExecutionRow>,
    @field:Schema(description = "Null under a filter, which only the whole report adds up to the income statement")
    val result: BudgetExecutionResult?,
)

/** UC-REP-016's filters (A2): each optional; [costCenter] and [businessLine] are an id or [NONE] ("Sin asignar"). */
internal data class BudgetExecutionFilter(
    val group: BudgetGroup?,
    val accountId: UUID?,
    val costCenter: UUID?,
    val costCenterNone: Boolean,
    val businessLine: UUID?,
    val businessLineNone: Boolean,
) {
    val any: Boolean get() =
        group != null ||
            accountId != null ||
            costCenter != null ||
            costCenterNone ||
            businessLine != null ||
            businessLineNone

    fun accepts(
        cell: BudgetCell,
        code: String,
    ): Boolean =
        (accountId == null || accountId == cell.accountId) &&
            (group == null || group == BudgetGroup.of(code)) &&
            (!costCenterNone || cell.costCenterId == null) &&
            (costCenter == null || costCenter == cell.costCenterId) &&
            (!businessLineNone || cell.businessLineId == null) &&
            (businessLine == null || businessLine == cell.businessLineId)

    companion object {
        const val NONE = "none"
        val NO_FILTER = BudgetExecutionFilter(null, null, null, false, null, false)
    }
}

/** One cell's twelve months of each figure, summed over a range of months on demand. */
private class Slot(
    val account: BudgetExecutionAccount,
    val costCenter: BudgetDimensionRef?,
    val businessLine: BudgetDimensionRef?,
) {
    val group = BudgetGroup.of(account.code)
    val creditSide = budgetCreditSide(account.code)
    val authorized = LongArray(MONTHS)
    val original = LongArray(MONTHS)
    val actual = LongArray(MONTHS)
    val committed = LongArray(MONTHS)
    val previousAuthorized = LongArray(MONTHS)
    val previousActual = LongArray(MONTHS)

    /** Present in a version of the year (in force or original) or of the year before: the cell exists even at zero. */
    var budgeted = false
    var touched = false

    fun sum(
        values: LongArray,
        months: IntRange,
    ): Long = months.sumOf { values[it - 1] }

    /** [value] of this cell in [group]'s direction. */
    fun inGroup(value: Long): Long = if (creditSide == group.creditSide) value else -value

    companion object {
        const val MONTHS = 12
    }
}

/**
 * UC-REP-016 (BR-REP-020, BR-REP-028). The year's version in force by cell, against the actual by cell and month that
 * [DimensionActuals] reads (BR-FIN-018, closing lines apart), one snapshot. The cells are matched by account, cost centre and business
 * line, "Sin asignar" equal to itself and to nothing else: a line of the books on a cell the budget does not carry is a cell of its own
 * in "Sin presupuesto" (families 4 to 6; the balance-sheet families show only the cells the budget carries).
 */
@Service
internal class BudgetExecutionService(
    private val actuals: DimensionActuals,
    private val reads: BudgetReads,
    private val years: BudgetYearService,
    private val commitments: BudgetCommitments,
    private val jdbc: JdbcClient,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun execution(
        year: Int,
        fromMonth: Int,
        toMonth: Int,
        view: BudgetView,
        filter: BudgetExecutionFilter,
    ): BudgetExecutionResponse {
        filter.accountId?.let { reads.resultAccount(it) ?: throw RepQuery.invalid(BudgetExecutionQuery.ACCOUNT_ID) }
        filter.costCenter?.let {
            if (!reads.dimensionExists("cost_center", it)) throw RepQuery.invalid(BudgetExecutionQuery.COST_CENTER_ID)
        }
        filter.businessLine?.let {
            if (!reads.dimensionExists("business_line", it)) throw RepQuery.invalid(BudgetExecutionQuery.BUSINESS_LINE_ID)
        }
        val months = fromMonth..toMonth
        val percent = years.percentIn(year)
        val versions = reads.approved(year)
        val inForce = versions.inForce?.let(reads::cells).orEmpty()
        val original = versions.original?.let { reads.originalCells(year) }
        val history = view == BudgetView.HISTORY
        val previousInForce =
            if (history) {
                reads
                    .approved(year - 1)
                    .inForce
                    ?.let(reads::cells)
                    .orEmpty()
            } else {
                emptyList()
            }

        val slots = LinkedHashMap<BudgetCell, Slot>()
        val lineAccounts = HashMap<UUID, BudgetExecutionAccount>()
        val lineDimensions = HashMap<UUID, BudgetDimensionRef>()

        fun learn(line: BudgetLineRow) {
            line.account.let { lineAccounts.putIfAbsent(it.id, BudgetExecutionAccount(it.id, it.code, it.name, it.status)) }
            line.costCenter?.let { lineDimensions.putIfAbsent(it.id, it) }
            line.businessLine?.let { lineDimensions.putIfAbsent(it.id, it) }
        }
        (inForce + original.orEmpty() + previousInForce).forEach(::learn)

        val families = mutableSetOf("INCOME", "COST", "EXPENSE")
        (inForce + original.orEmpty() + previousInForce).forEach { families += budgetFamily(it.account.code) }
        filter.accountId?.let { id -> reads.resultAccount(id)?.let { families += budgetFamily(it.code) } }

        // The filters of the report go to the statement (UC-REP-016): one account reads that account's lines, not the year's. A
        // balance-sheet cell is shown only when a version carries it, whatever the filter.
        val dimensionFilter = DimensionFilter(costCenterId = filter.costCenter, businessLineId = filter.businessLine)
        val scope = CellScope(filter.accountId, filter.costCenterNone, filter.businessLineNone)
        val books = actuals.cells(year, fromMonth, toMonth, families, dimensionFilter, scope)
        val previousBooks = if (history) actuals.cells(year - 1, fromMonth, toMonth, families, dimensionFilter, scope) else emptyList()
        // What the reservations count (BR-REP-033), on the debit side only; one account's when the report filters by it.
        val held = commitments.committed(year, fromMonth, toMonth, filter.accountId, null)
        // Names of the accounts and dimension values the books and the reservations name and the lines did not.
        val unknownAccounts =
            (books + previousBooks)
                .map {
                    it.accountId
                }.plus(held.map { it.cell.accountId })
                .filter { it !in lineAccounts }
                .toSet()
        if (unknownAccounts.isNotEmpty()) accounts(unknownAccounts).forEach { lineAccounts[it.id] = it }
        val unknownDimensions =
            (
                (books + previousBooks).flatMap { listOf(it.costCenterId, it.businessLineId) } +
                    held.flatMap { listOf(it.cell.costCenterId, it.cell.businessLineId) }
            ).filterNotNull()
                .filter { it !in lineDimensions }
                .toSet()
        if (unknownDimensions.isNotEmpty()) dimensions(unknownDimensions).forEach { lineDimensions[it.id] = it }

        fun slot(cell: BudgetCell): Slot? {
            val account = lineAccounts[cell.accountId] ?: return null
            if (!filter.accepts(cell, account.code)) return null
            return slots.getOrPut(cell) {
                Slot(account, cell.costCenterId?.let(lineDimensions::get), cell.businessLineId?.let(lineDimensions::get))
            }
        }

        fun pour(
            lines: List<BudgetLineRow>,
            into: (Slot) -> LongArray,
        ) {
            lines.forEach { line ->
                val s = slot(line.cell) ?: return@forEach
                s.budgeted = true
                val target = into(s)
                for (m in 0 until Slot.MONTHS) target[m] += line.amounts.months[m]
            }
        }
        pour(inForce) { it.authorized }
        original?.let { pour(it) { s -> s.original } }
        pour(previousInForce) { it.previousAuthorized }

        fun pourBooks(
            cells: List<DimensionCell>,
            into: (Slot) -> LongArray,
        ) {
            cells.forEach { c ->
                val cell = BudgetCell(c.accountId, c.costCenterId, c.businessLineId)
                val account = lineAccounts[c.accountId] ?: return@forEach
                // The balance-sheet families show only the cells a version carries.
                if (account.code.first() < '4' && cell !in slots) return@forEach
                val s = slot(cell) ?: return@forEach
                val credit = s.creditSide
                into(s)[c.month - 1] += if (credit) c.credit - c.debit else c.debit - c.credit
                s.touched = true
            }
        }
        pourBooks(books) { it.actual }
        pourBooks(previousBooks) { it.previousActual }
        held.forEach { h ->
            val account = lineAccounts[h.cell.accountId] ?: return@forEach
            if (account.code.first() < '4' && h.cell !in slots) return@forEach
            val s = slot(h.cell) ?: return@forEach
            if (!s.creditSide) s.committed[h.month - 1] += h.amount
        }

        // A cell that only the books name and that nets to nothing is no cell of the report.
        val shown =
            slots.values
                .filter {
                    it.budgeted ||
                        it.sum(it.actual, 1..12) != 0L ||
                        it.sum(it.previousActual, 1..12) != 0L ||
                        it.sum(it.committed, 1..12) != 0L
                }.sortedWith(
                    compareBy<Slot>({ it.group.ordinal }, { it.account.code }, { it.costCenter?.code ?: HIGH }, {
                        it.businessLine?.code
                            ?: HIGH
                    }),
                )

        fun figuresOf(
            slot: Slot,
            range: IntRange,
        ): BudgetFigures =
            figures(
                slot.sum(slot.authorized, range),
                slot.sum(slot.actual, range),
                slot.sum(slot.committed, range),
                slot.creditSide,
                percent,
            )

        val groups =
            BudgetGroup.entries.mapNotNull { group ->
                val ofGroup = shown.filter { it.group == group }
                if (ofGroup.isEmpty()) return@mapNotNull null
                val authorized = ofGroup.sumOf { it.inGroup(it.sum(it.authorized, months)) }
                val actual = ofGroup.sumOf { it.inGroup(it.sum(it.actual, months)) }
                val committed = ofGroup.sumOf { it.inGroup(it.sum(it.committed, months)) }
                BudgetExecutionGroup(
                    key = group.name,
                    creditSide = group.creditSide,
                    cellCount = ofGroup.size,
                    original = original?.let { ofGroup.sumOf { it.inGroup(it.sum(it.original, months)) } },
                    figures = figures(authorized, actual, committed, group.creditSide, percent),
                    previous =
                        if (history) {
                            BudgetPrevious(
                                ofGroup.sumOf { it.inGroup(it.sum(it.previousAuthorized, months)) },
                                ofGroup.sumOf { it.inGroup(it.sum(it.previousActual, months)) },
                            )
                        } else {
                            null
                        },
                )
            }

        val debit = shown.filter { !it.creditSide }.map { it to figuresOf(it, months) }
        val metrics =
            BudgetMetrics(
                authorized = debit.sumOf { it.second.authorized },
                actual = debit.sumOf { it.second.actual },
                committed = debit.sumOf { it.second.committed },
                available = debit.sumOf { it.second.available },
                usedBp =
                    Threshold.basisPoints(
                        debit.sumOf { it.second.actual + it.second.committed },
                        debit.sumOf { it.second.authorized },
                    ),
                states = BudgetState.entries.associate { s -> s.name to debit.count { it.second.state == s } },
            )

        fun row(
            slot: Slot,
            month: Int?,
            range: IntRange,
        ) = BudgetExecutionRow(
            month = month,
            account = slot.account,
            costCenter = slot.costCenter,
            businessLine = slot.businessLine,
            group = slot.group.name,
            creditSide = slot.creditSide,
            original = original?.let { slot.sum(slot.original, range) },
            figures = figuresOf(slot, range),
            previous =
                if (history) {
                    BudgetPrevious(
                        slot.sum(slot.previousAuthorized, range),
                        slot.sum(slot.previousActual, range),
                    )
                } else {
                    null
                },
        )

        val rows =
            when (view) {
                BudgetView.GROUPS -> emptyList()
                BudgetView.CELLS, BudgetView.HISTORY -> shown.map { row(it, null, months) }
                BudgetView.ALERTS ->
                    months
                        .flatMap { m -> shown.filter { !it.creditSide }.map { row(it, m, m..m) } }
                        .filter { it.figures.state in BudgetState.ALERTING }
                        .sortedWith(
                            compareBy<BudgetExecutionRow>(
                                { it.month },
                                { it.figures.state },
                                { it.account.code },
                                { it.costCenter?.code ?: HIGH },
                                { it.businessLine?.code ?: HIGH },
                            ),
                        )
            }
        // RESULT_BEFORE_TAX: the credit income statement groups less the debit ones; only the whole report adds up to the statement.
        val result =
            if (filter.any) {
                null
            } else {
                val statement = groups.filter { it.key in STATEMENT_GROUPS }
                BudgetExecutionResult(
                    authorized = statement.sumOf { if (it.creditSide) it.figures.authorized else -it.figures.authorized },
                    actual = statement.sumOf { if (it.creditSide) it.figures.actual else -it.figures.actual },
                )
            }
        return BudgetExecutionResponse(
            year = year,
            fromMonth = fromMonth,
            toMonth = toMonth,
            view = view.name,
            preliminary = DashboardService.PRELIMINARY,
            version = versions.inForce?.let { BudgetExecutionVersion(it.id, it.number, reads.approvedAt(it)) },
            original = versions.original?.let { BudgetVersionRef(it.id, it.number) },
            thresholdPercent = percent,
            metrics = metrics,
            groups = groups,
            rows = rows,
            result = result,
        )
    }

    private fun accounts(ids: Set<UUID>): List<BudgetExecutionAccount> =
        jdbc
            .sql("SELECT id, code, name, status FROM account WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.sorted().toTypedArray()))
            .query { rs, _ ->
                BudgetExecutionAccount(
                    rs.getObject("id", UUID::class.java),
                    rs.getString("code"),
                    rs.getString("name"),
                    rs.getString("status"),
                )
            }.list()

    /** Cost centres and business lines by id: the two kinds hold distinct ids (uuidv7), so one list serves both. */
    private fun dimensions(ids: Set<UUID>): List<BudgetDimensionRef> =
        listOf("cost_center", "business_line").flatMap { table ->
            jdbc
                .sql("SELECT id, code, name FROM $table WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
                .param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.sorted().toTypedArray()))
                .query { rs, _ -> BudgetDimensionRef(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name")) }
                .list()
        }

    private companion object {
        /** Sorts "Sin asignar" after every code. */
        const val HIGH = "￿"
        val STATEMENT_GROUPS = BudgetSection.entries.map { it.name }.toSet()

        /** BR-REP-028: the figures of [authorized] against [actual] and the reservations that count, [committed] (BR-REP-033). */
        fun figures(
            authorized: Long,
            actual: Long,
            committed: Long,
            creditSide: Boolean,
            percent: Int,
        ): BudgetFigures {
            val consumed = actual + committed
            return BudgetFigures(
                authorized = authorized,
                actual = actual,
                committed = committed,
                available = authorized - consumed,
                usedBp = Threshold.basisPoints(consumed, authorized),
                state = if (creditSide) null else BudgetState.of(authorized, consumed, percent),
            )
        }
    }
}

/** UC-REP-016's parameters (E2). */
internal class BudgetExecutionQuery(
    request: HttpServletRequest,
    clock: Clock,
) {
    val year: Int
    val fromMonth: Int
    val toMonth: Int
    val view: BudgetView
    val filter: BudgetExecutionFilter

    init {
        val query = RepQuery(request, RepQuery.YEAR, FROM_MONTH, TO_MONTH, VIEW, GROUP, ACCOUNT_ID, COST_CENTER_ID, BUSINESS_LINE_ID)
        val today = BusinessDate.today(clock)
        year = query.one(RepQuery.YEAR)?.let { integer(it, RepQuery.YEAR) } ?: today.year
        if (year < today.year - BudgetService.YEARS_BEFORE || year > today.year + BudgetService.YEARS_AFTER) {
            throw RepQuery.invalid(RepQuery.YEAR)
        }
        fromMonth = query.one(FROM_MONTH)?.let { month(it, FROM_MONTH) } ?: 1
        toMonth = query.one(TO_MONTH)?.let { month(it, TO_MONTH) } ?: if (year == today.year) today.monthValue else MONTHS
        if (fromMonth > toMonth) throw RepQuery.invalid(FROM_MONTH)
        view =
            query.one(VIEW)?.let { v -> BudgetView.entries.firstOrNull { it.name == v } ?: throw RepQuery.invalid(VIEW) }
                ?: BudgetView.GROUPS
        val none = BudgetExecutionFilter.NONE
        val cc = query.one(COST_CENTER_ID)
        val bl = query.one(BUSINESS_LINE_ID)
        filter =
            BudgetExecutionFilter(
                group = query.one(GROUP)?.let { g -> BudgetGroup.entries.firstOrNull { it.name == g } ?: throw RepQuery.invalid(GROUP) },
                accountId = query.one(ACCOUNT_ID)?.let { uuid(it, ACCOUNT_ID) },
                costCenter = cc?.takeIf { it != none }?.let { uuid(it, COST_CENTER_ID) },
                costCenterNone = cc == none,
                businessLine = bl?.takeIf { it != none }?.let { uuid(it, BUSINESS_LINE_ID) },
                businessLineNone = bl == none,
            )
    }

    private fun uuid(
        text: String,
        name: String,
    ): UUID =
        runCatching { UUID.fromString(text) }.getOrNull()?.takeIf { it.toString() == text.lowercase() } ?: throw RepQuery.invalid(name)

    private fun integer(
        text: String,
        name: String,
    ): Int = text.takeIf { INTEGER.matches(it) }?.toIntOrNull() ?: throw RepQuery.invalid(name)

    private fun month(
        text: String,
        name: String,
    ): Int = integer(text, name).takeIf { it in 1..MONTHS } ?: throw RepQuery.invalid(name)

    companion object {
        const val FROM_MONTH = "fromMonth"
        const val TO_MONTH = "toMonth"
        const val VIEW = "view"
        const val GROUP = "group"
        const val ACCOUNT_ID = "accountId"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        private const val MONTHS = 12
        private val INTEGER = Regex("^[0-9]{1,4}$")
    }
}

/**
 * UC-REP-016 A3 as a file: the rows of the view the query names, audited as `report.export`. No cap: the cells of one year.
 */
@Service
internal class BudgetExecutionExport(
    private val execution: BudgetExecutionService,
    private val audit: AuditWriter,
) {
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun csv(
        query: BudgetExecutionQuery,
        session: CurrentSession,
    ): Csv {
        val report = execution.execution(query.year, query.fromMonth, query.toMonth, query.view, query.filter)
        val csv = Csv()
        val history = query.view == BudgetView.HISTORY

        fun tail(
            f: BudgetFigures,
            previous: BudgetPrevious?,
        ): Array<Any?> =
            listOf<Any?>(
                Csv.money(f.authorized),
                Csv.money(f.actual),
                Csv.money(f.committed),
                Csv.money(f.available),
                f.usedBp?.let(Csv::money),
                f.state?.let { STATE_LABELS.getValue(it) },
            ).plus(
                if (history) listOf(previous?.authorized?.let(Csv::money), previous?.actual?.let(Csv::money)) else emptyList(),
            ).toTypedArray()

        val tailHeader =
            arrayOf("Autorizado", "Real", "Comprometido", "Disponible", "% usado", "Estado") +
                if (history) arrayOf("Autorizado año anterior", "Real año anterior") else emptyArray()
        if (query.view == BudgetView.GROUPS) {
            csv.row("Grupo", *tailHeader)
            report.groups.forEach { csv.row(GROUP_LABELS.getValue(it.key), *tail(it.figures, it.previous)) }
        } else {
            val month = if (query.view == BudgetView.ALERTS) arrayOf("Mes") else emptyArray()
            csv.row("Grupo", "Código", "Cuenta", "Centro de costo", "Línea de negocio", *month, "Original", *tailHeader)
            report.rows.forEach { r ->
                csv.row(
                    GROUP_LABELS.getValue(r.group),
                    r.account.code,
                    r.account.name,
                    r.costCenter?.let { "${it.code} ${it.name}" } ?: UNASSIGNED,
                    r.businessLine?.let { "${it.code} ${it.name}" } ?: UNASSIGNED,
                    *(if (r.month != null) arrayOf<Any?>("%d-%02d".format(report.year, r.month)) else emptyArray()),
                    r.original?.let(Csv::money),
                    *tail(r.figures, r.previous),
                )
            }
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after =
                    mapOf(
                        "report" to "budget-execution",
                        "format" to "csv",
                        "view" to report.view,
                        "year" to report.year,
                        "fromMonth" to report.fromMonth,
                        "toMonth" to report.toMonth,
                    ),
            ),
        )
        return csv
    }

    private companion object {
        const val UNASSIGNED = "Sin asignar"
        val GROUP_LABELS =
            mapOf(
                "NET_SALES" to "Ventas netas",
                "COST_OF_SALES" to "Costo de ventas",
                "OPERATING_EXPENSES" to "Gastos de operación",
                "OTHER_INCOME" to "Otros ingresos",
                "FINANCIAL_ITEMS" to "Partidas financieras",
                "ASSET" to "Activo",
                "LIABILITY" to "Pasivo",
                "EQUITY" to "Capital",
            )
        val STATE_LABELS =
            mapOf(
                BudgetState.SIN_PRESUPUESTO to "Sin presupuesto",
                BudgetState.SOBREGIRADO to "Sobregirado",
                BudgetState.SIN_ASIGNACION to "Sin asignación",
                BudgetState.AGOTADO to "Agotado",
                BudgetState.ALERTA to "Alerta",
                BudgetState.DISPONIBLE to "Disponible",
            )
    }
}

/** UC-REP-016: `budget.read` (the annotation) and `report.read`, checked before the parameters (E1, then E2). */
@RestController
@Tag(name = "REP")
internal class BudgetExecutionController(
    private val execution: BudgetExecutionService,
    private val exports: BudgetExecutionExport,
    private val clock: Clock,
) {
    @RequiresPermission(RepPermissions.BUDGET_READ)
    @GetMapping(PATH, produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(
        operationId = "getBudgetExecution",
        summary = "UC-REP-016: Budget execution and alerts (\"Ejecución y alertas\")",
        description = "Needs report.read besides budget.read (403 AUTH_FORBIDDEN otherwise)",
    )
    @Parameter(
        name = RepQuery.YEAR,
        `in` = ParameterIn.QUERY,
        description = "From three years before the current one to five after; default the current one",
        schema = Schema(type = "integer"),
    )
    @Parameter(
        name = BudgetExecutionQuery.FROM_MONTH,
        `in` = ParameterIn.QUERY,
        description = "1..12; default 1",
        schema = Schema(type = "integer"),
    )
    @Parameter(
        name = BudgetExecutionQuery.TO_MONTH,
        `in` = ParameterIn.QUERY,
        description = "1..12, not before fromMonth; default the current month for the current year, else 12",
        schema = Schema(type = "integer"),
    )
    @Parameter(
        name = BudgetExecutionQuery.VIEW,
        `in` = ParameterIn.QUERY,
        description = "GROUPS (default), CELLS, ALERTS or HISTORY",
        schema = Schema(type = "string", allowableValues = ["GROUPS", "CELLS", "ALERTS", "HISTORY"]),
    )
    @Parameter(
        name = BudgetExecutionQuery.GROUP,
        `in` = ParameterIn.QUERY,
        description = "Only the cells of one group (BR-REP-028)",
        schema = Schema(type = "string"),
    )
    @Parameter(
        name = BudgetExecutionQuery.ACCOUNT_ID,
        `in` = ParameterIn.QUERY,
        description = "A posting account: its cells alone",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = BudgetExecutionQuery.COST_CENTER_ID,
        `in` = ParameterIn.QUERY,
        description = "A cost centre, or `none` for the cells \"Sin asignar\"",
        schema = Schema(type = "string"),
    )
    @Parameter(
        name = BudgetExecutionQuery.BUSINESS_LINE_ID,
        `in` = ParameterIn.QUERY,
        description = "A business line, or `none` for the cells \"Sin asignar\"",
        schema = Schema(type = "string"),
    )
    fun execution(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): BudgetExecutionResponse {
        val query = query(request, session)
        return execution.execution(query.year, query.fromMonth, query.toMonth, query.view, query.filter)
    }

    @Hidden
    @RequiresPermission(RepPermissions.BUDGET_READ)
    @GetMapping(PATH, produces = [Csv.MEDIA_TYPE_VALUE])
    fun executionCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val query = query(request, session)
        return exports
            .csv(query, session)
            .toResponse(
                "ejecucion-y-alertas-${query.year}-${query.view.name.lowercase()}-%02d-%02d.csv".format(query.fromMonth, query.toMonth),
            )
    }

    private fun query(
        request: HttpServletRequest,
        session: CurrentSession,
    ): BudgetExecutionQuery {
        if (RepPermissions.REPORT_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to RepPermissions.REPORT_READ))
        }
        return BudgetExecutionQuery(request, clock)
    }

    private companion object {
        const val PATH = "/api/v1/reports/budget-execution"
    }
}
