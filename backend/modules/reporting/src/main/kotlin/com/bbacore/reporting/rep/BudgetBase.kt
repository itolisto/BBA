package com.bbacore.reporting.rep

import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.reporting.fin.CellScope
import com.bbacore.reporting.fin.DimensionActuals
import com.bbacore.reporting.fin.DimensionFilter
import com.bbacore.reporting.fin.RepPermissions
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.util.UUID

// V270 (T-BUD B4): last year's actual as a base, by cell (UC-REP-044, BR-REP-036).

/**
 * UC-REP-044, UC-REP-045 E3: a holder of `budget.prepare` or of `budget_segment.prepare` (a line manager, who is answered only for
 * their business lines); the permission named in the refusal is `budget.prepare`.
 */
internal fun requireBudgetPrepare(session: CurrentSession) {
    if (RepPermissions.BUDGET_PREPARE !in session.permissions && RepPermissions.BUDGET_SEGMENT_PREPARE !in session.permissions) {
        throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to RepPermissions.BUDGET_PREPARE))
    }
}

@Schema(description = "UC-REP-044: one cell of last year's actual, twelve months in the account's own direction")
internal data class BudgetBaseItem(
    val accountId: UUID,
    @field:Schema(description = "Null is \"Sin asignar\"") val costCenterId: UUID?,
    @field:Schema(description = "Null is \"Sin asignar\"") val businessLineId: UUID?,
    @field:Schema(description = "True for a credit-side account (BR-REP-014)") val creditSide: Boolean,
    @field:ArraySchema(schema = Schema(description = "Cents, January to December"), minItems = 12, maxItems = 12)
    val months: List<Long>,
    @field:Schema(description = "Cents, the sum of the months") val annual: Long,
)

@Schema(description = "UC-REP-044: the base of a budget year, last year's actual by cell")
internal data class BudgetBaseResponse(
    val year: Int,
    @field:Schema(description = "The year read: the budget year less one") val baseYear: Int,
    @field:Schema(description = "AVERAGE while December of the base year is not closed, ACTUAL once it is (BR-REP-036)")
    val decemberBasis: String,
    @field:ArraySchema(schema = Schema(description = "1 to 6"))
    val families: List<Int>,
    @field:Schema(description = "At most 2 000 cells, by account code, cost centre code, business line code (empty last), then ids")
    val items: List<BudgetBaseItem>,
)

/** UC-REP-044's filters on the cost centre and the business line: a value, or "Sin asignar" (`none`). */
internal data class BaseDimension(
    val id: UUID?,
    val none: Boolean,
) {
    companion object {
        val ANY = BaseDimension(null, false)
    }
}

/**
 * UC-REP-044 (BR-REP-036): the actual of year Y − 1 by cell, read only through [DimensionActuals], the one aggregate of the actual
 * (BR-FIN-018; the year-end closing lines are apart in its cells). December is the average of January to November while December's
 * period of Y − 1 is not `CLOSED`, and the real month once it is. Only the cells of a budgetable, active posting account with an
 * amount in some month are offered, and more than 2 000 (a version's cap) are refused.
 */
@Service
internal class BudgetBaseService(
    private val actuals: DimensionActuals,
    private val reads: BudgetReads,
    private val budgets: BudgetService,
    private val segments: BudgetSegmentService,
    private val jdbc: JdbcClient,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun base(
        year: Int,
        families: List<Int>,
        costCenter: BaseDimension,
        businessLine: BaseDimension,
        session: CurrentSession,
    ): BudgetBaseResponse {
        costCenter.id?.let { if (!reads.dimensionExists("cost_center", it)) throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
        businessLine.id?.let { if (!reads.dimensionExists("business_line", it)) throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
        val baseYear = year - 1
        // BR-REP-030: a line manager (without budget.prepare) is answered only for their own business lines.
        val managed: Set<UUID>? =
            if (RepPermissions.BUDGET_PREPARE in session.permissions) null else segments.managedLines(session.userId)
        if (managed != null) {
            if (businessLine.none) throw ApiException(RepErrorCode.REP_BUDGET_LINE_NOT_MANAGED)
            businessLine.id?.let {
                if (it !in managed) throw ApiException(RepErrorCode.REP_BUDGET_LINE_NOT_MANAGED, mapOf("businessLineId" to it.toString()))
            }
        }
        val closed = DECEMBER in budgets.closedMonths(baseYear)
        val response = { items: List<BudgetBaseItem> ->
            BudgetBaseResponse(year, baseYear, if (closed) ACTUAL else AVERAGE, families, items)
        }
        if (managed != null && managed.isEmpty()) return response(emptyList())

        val cells =
            actuals.cells(
                baseYear,
                1,
                MONTHS,
                families.map { FAMILY_NAMES.getValue(it) }.toSet(),
                DimensionFilter(costCenterId = costCenter.id, businessLineId = businessLine.id),
                CellScope(costCenterNone = costCenter.none, businessLineNone = businessLine.none),
            )
        val accounts = accountsOf(cells.map { it.accountId }.toSet())
        val months = LinkedHashMap<BudgetCell, LongArray>()
        cells.forEach { c ->
            val account = accounts[c.accountId]?.takeIf { it.eligible } ?: return@forEach
            if (managed != null && c.businessLineId !in managed) return@forEach
            // The account's own direction (BR-REP-014): credit less debit on the credit side, debit less credit otherwise.
            val amount = if (budgetCreditSide(account.code)) c.credit - c.debit else c.debit - c.credit
            months.getOrPut(BudgetCell(c.accountId, c.costCenterId, c.businessLineId)) { LongArray(MONTHS) }[c.month - 1] += amount
        }
        if (!closed) {
            months.values.forEach { m ->
                m[DECEMBER - 1] = BudgetSimulator.divideHalfAway((0 until DECEMBER - 1).sumOf { m[it] }, DECEMBER - 1L)
            }
        }
        val kept = months.filterValues { m -> m.any { it != 0L } }
        if (kept.size > BudgetLineParser.MAX_LINES) {
            throw ApiException(
                RepErrorCode.REP_BUDGET_BASE_TOO_LARGE,
                mapOf("count" to kept.size, "max" to BudgetLineParser.MAX_LINES),
            )
        }
        val costCenters = codes("cost_center", kept.keys.mapNotNull { it.costCenterId }.toSet())
        val businessLines = codes("business_line", kept.keys.mapNotNull { it.businessLineId }.toSet())
        val order =
            compareBy<BudgetCell>(
                { checkNotNull(accounts[it.accountId]).code },
                { it.costCenterId == null },
                { it.costCenterId?.let { id -> costCenters[id] } },
                { it.businessLineId == null },
                { it.businessLineId?.let { id -> businessLines[id] } },
                { it.accountId.toString() },
                { it.costCenterId?.toString() },
                { it.businessLineId?.toString() },
            )
        return response(
            kept.keys.sortedWith(order).map { cell ->
                val m = checkNotNull(kept[cell])
                BudgetBaseItem(
                    accountId = cell.accountId,
                    costCenterId = cell.costCenterId,
                    businessLineId = cell.businessLineId,
                    creditSide = budgetCreditSide(checkNotNull(accounts[cell.accountId]).code),
                    months = m.toList(),
                    annual = m.sum(),
                )
            },
        )
    }

    private data class AccountFacts(
        val code: String,
        val eligible: Boolean,
    )

    /** The accounts [ids] with whether a budget may carry them (BR-REP-014: a posting, budgetable, active account). */
    private fun accountsOf(ids: Set<UUID>): Map<UUID, AccountFacts> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, code, (role = 'POSTING' AND budgetable AND status = 'ACTIVE') AS eligible FROM account " +
                    "WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.sorted().toTypedArray()))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to AccountFacts(rs.getString("code"), rs.getBoolean("eligible")) }
            .list()
            .toMap()
    }

    /** The codes of the cost centres or business lines [ids] (`table` is one of the two fixed names, never a client value). */
    private fun codes(
        table: String,
        ids: Set<UUID>,
    ): Map<UUID, String> {
        require(table == "cost_center" || table == "business_line")
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT id, code FROM $table WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.sorted().toTypedArray()))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("code") }
            .list()
            .toMap()
    }

    private companion object {
        const val MONTHS = 12
        const val DECEMBER = 12
        const val AVERAGE = "AVERAGE"
        const val ACTUAL = "ACTUAL"

        /** The families of BR-COA-005 by their first digit, as `DimensionActuals` names them. */
        val FAMILY_NAMES = mapOf(1 to "ASSET", 2 to "LIABILITY", 3 to "EQUITY", 4 to "INCOME", 5 to "COST", 6 to "EXPENSE")
    }
}

/** UC-REP-044: the base of a budget year. A holder of `budget.prepare` or of `budget_segment.prepare` (own business lines). */
@RestController
@Tag(name = "REP")
internal class BudgetBaseController(
    private val bases: BudgetBaseService,
    private val clock: Clock,
) {
    @AuthenticatedOnly
    @GetMapping("$PATH/{year}/base")
    @Operation(operationId = "getBudgetBase", summary = "UC-REP-044: Last year's actual as the base of a budget year, by cell")
    @Parameter(
        name = FAMILIES,
        `in` = ParameterIn.QUERY,
        description = "Comma-separated distinct digits 1 to 6; default 4,5,6",
        schema = Schema(type = "string"),
    )
    @Parameter(
        name = COST_CENTER_ID,
        `in` = ParameterIn.QUERY,
        description = "A cost centre, or `none` for the cells \"Sin asignar\"",
        schema = Schema(type = "string"),
    )
    @Parameter(
        name = BUSINESS_LINE_ID,
        `in` = ParameterIn.QUERY,
        description = "A business line, or `none` for the cells \"Sin asignar\"",
        schema = Schema(type = "string"),
    )
    fun base(
        @Parameter(schema = Schema(type = "integer")) @PathVariable year: String,
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): BudgetBaseResponse {
        requireBudgetPrepare(session) // E1
        val query = RepQuery(request, FAMILIES, COST_CENTER_ID, BUSINESS_LINE_ID) // E2
        val today = BusinessDate.today(clock).year
        val allowed = today - BudgetService.YEARS_BEFORE..today + BudgetService.YEARS_AFTER
        val fiscalYear = year.takeIf { YEAR_FORMAT.matches(it) }?.toInt()?.takeIf { it in allowed } ?: throw RepQuery.invalid(RepQuery.YEAR)
        val families = query.one(FAMILIES)?.let { families(it) } ?: DEFAULT_FAMILIES
        return bases.base(
            fiscalYear,
            families,
            dimension(query.one(COST_CENTER_ID), COST_CENTER_ID),
            dimension(query.one(BUSINESS_LINE_ID), BUSINESS_LINE_ID),
            session,
        )
    }

    /** `4,5,6`: distinct digits 1 to 6. */
    private fun families(text: String): List<Int> {
        val parts = text.split(",")
        if (parts.any { !FAMILY_FORMAT.matches(it) } || parts.toSet().size != parts.size) throw RepQuery.invalid(FAMILIES)
        return parts.map { it.toInt() }.sorted()
    }

    private fun dimension(
        text: String?,
        name: String,
    ): BaseDimension =
        when {
            text == null -> BaseDimension.ANY
            text == NONE -> BaseDimension(null, true)
            else -> BaseDimension(JsonBody.parseUuid(text) ?: throw RepQuery.invalid(name), false)
        }

    private companion object {
        const val PATH = "/api/v1/budget-years"
        const val FAMILIES = "families"
        const val COST_CENTER_ID = "costCenterId"
        const val BUSINESS_LINE_ID = "businessLineId"
        const val NONE = "none"
        val DEFAULT_FAMILIES = listOf(4, 5, 6)
        val YEAR_FORMAT = Regex("^[0-9]{1,4}$")
        val FAMILY_FORMAT = Regex("^[1-6]$")
    }
}
