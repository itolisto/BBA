package com.bbacore.reporting.rep

import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.api.BudgetDocumentRef
import com.bbacore.purchasing.api.BudgetDocumentState
import com.bbacore.purchasing.api.BudgetDocumentType
import com.bbacore.purchasing.api.BudgetDocuments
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
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.util.UUID

/** One cell UC-REP-040 is asked about, with the amount of the document's line when there is one (cents). */
internal data class AvailabilityAsk(
    val cell: BudgetCell,
    val amount: Long?,
)

/**
 * UC-REP-040 (BR-REP-034, BR-REP-028): the available budget of 1 to 50 cells in a month, and what an amount would do to it. A read:
 * the version in force, the actual of the accounts asked (`DimensionActuals`, one account at a time: the statement is cheap for one)
 * and the reservations of the month ([BudgetCommitments]), in one snapshot. Nothing is stored and nothing refuses.
 */
@Service
internal class BudgetAvailabilityService(
    private val jdbc: JdbcClient,
    private val reads: BudgetReads,
    private val years: BudgetYearService,
    private val actuals: DimensionActuals,
    private val commitments: BudgetCommitments,
    private val documents: BudgetDocuments,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun availability(
        year: Int,
        month: Int,
        asks: List<AvailabilityAsk>,
        document: BudgetDocumentRef?,
        narrow: Boolean,
    ): BudgetAvailabilityResponse {
        val codes = existing(asks) // E3
        val doc = document?.let { documents.states(listOf(it))[it] ?: throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
        val percent = years.percentIn(year)
        val inForce = reads.approved(year).inForce ?: return noVersion(year, month, percent, asks)
        val lines = reads.cells(inForce)
        val budgetedAccounts = lines.map { it.account.id }.toSet()
        val byCell = lines.associateBy { it.cell }

        // A reader with `budget_availability.read` alone (the documents' writers) is answered only for the cells they can reserve:
        // a debit-side account the version in force carries. For any other account (credit side, balance sheet or not budgeted)
        // the item has no figure, so the read never shows an actual they could not read otherwise (UC-REP-040 A4).
        fun outOfScope(ask: AvailabilityAsk) =
            narrow && (isCredit(codes.getValue(ask.cell.accountId)) || ask.cell.accountId !in budgetedAccounts)
        // A not-posted document's own reservations leave Comprometido (its amount is asked beside); a posted one's are settled, a
        // voided one's count again (BR-REP-033, UC-REP-040 A1).
        val leaving = if (document != null && doc?.state == BudgetDocumentState.NOT_POSTED) document else null
        val held =
            commitments
                .committed(year, month, month, null, leaving)
                .associate { it.cell to it.amount }
        val settled = doc != null && (doc.state == BudgetDocumentState.POSTED || doc.fullyInvoiced)
        val real = HashMap<BudgetCell, Long>()
        // One statement for every account asked (UC-REP-040 Counts), whatever the cells' number.
        val accountsAsked = asks.filterNot(::outOfScope).map { it.cell.accountId }.toSet()
        if (accountsAsked.isNotEmpty()) {
            actuals.cells(year, month, month, null, DimensionFilter.NONE, CellScope(accountIds = accountsAsked)).forEach { c ->
                val cell = BudgetCell(c.accountId, c.costCenterId, c.businessLineId)
                val creditSide = isCredit(codes.getValue(c.accountId))
                real[cell] = (real[cell] ?: 0L) + if (creditSide) c.credit - c.debit else c.debit - c.credit
            }
        }
        // An order's posted invoices already sit in the Real: what they billed in a cell comes off the amounts asked for that cell, once,
        // in the order asked (BR-REP-033's own netting, UC-REP-040 A6).
        val netted =
            netOfInvoiced(
                asks.map { if (outOfScope(it)) null else it.cell to it.amount },
                if (document?.type == BudgetDocumentType.PURCHASE_ORDER && !settled) invoicedBy(document.id) else emptyMap(),
            )
        val items =
            asks.mapIndexed { position, ask ->
                if (outOfScope(ask)) return@mapIndexed blank(ask)
                val creditSide = isCredit(codes.getValue(ask.cell.accountId))
                val authorized = byCell[ask.cell]?.amounts?.months?.get(month - 1) ?: 0L
                val actual = real[ask.cell] ?: 0L
                val committed = if (creditSide) 0L else held[ask.cell] ?: 0L
                val consumed = actual + committed
                val counted = ask.amount?.let { if (settled) 0L else netted[position] }
                val after = counted?.let { consumed + it }
                val availableAfter = after?.let { authorized - it }
                val usedAfter = after?.let { Threshold.basisPoints(it, authorized) }
                AvailabilityItem(
                    cell = AvailabilityCell(ask.cell.accountId, ask.cell.costCenterId, ask.cell.businessLineId),
                    accountBudgeted = ask.cell.accountId in budgetedAccounts,
                    authorized = authorized,
                    actual = actual,
                    committed = committed,
                    available = authorized - consumed,
                    usedBp = Threshold.basisPoints(consumed, authorized),
                    state = if (creditSide) null else BudgetState.of(authorized, consumed, percent),
                    amount = ask.amount,
                    counted = counted,
                    availableAfter = availableAfter,
                    usedAfterBp = usedAfter,
                    stateAfter = if (creditSide || after == null) null else BudgetState.of(authorized, after, percent),
                    warning =
                        when {
                            creditSide || availableAfter == null -> null
                            availableAfter < 0 -> AvailabilityWarning.OVERDRAWN
                            (usedAfter ?: 0L) >= percent * BASIS_PER_PERCENT -> AvailabilityWarning.THRESHOLD
                            else -> null
                        },
                )
            }
        return BudgetAvailabilityResponse(year, month, inForce.number, percent, items)
    }

    /** What the order's posted, not voided invoices billed in each cell, never below 0 (BR-REP-033). */
    private fun invoicedBy(order: UUID): Map<BudgetCell, Long> =
        documents
            .invoicedBase(listOf(order))[order]
            .orEmpty()
            .groupBy({ BudgetCell(it.accountId, it.costCenterId, it.businessLineId) }, { it.base })
            .mapValues { (_, bases) -> bases.sum().coerceAtLeast(0L) }

    /** An item with no figure: a year with no version (A2) or a cell outside a narrow reader's scope (A4). */
    private fun blank(it: AvailabilityAsk) =
        AvailabilityItem(
            cell = AvailabilityCell(it.cell.accountId, it.cell.costCenterId, it.cell.businessLineId),
            accountBudgeted = false,
            authorized = null,
            actual = null,
            committed = null,
            available = null,
            usedBp = null,
            state = null,
            amount = it.amount,
            counted = null,
            availableAfter = null,
            usedAfterBp = null,
            stateAfter = null,
            warning = null,
        )

    /** A year with no version in force: every cell is answered as not budgeted, with no figure (A2). */
    private fun noVersion(
        year: Int,
        month: Int,
        percent: Int,
        asks: List<AvailabilityAsk>,
    ) = BudgetAvailabilityResponse(year, month, null, percent, asks.map(::blank))

    /** E3: the accounts (posting ones: a header has no cell), cost centres and business lines asked are the company's; the codes by id. */
    private fun existing(asks: List<AvailabilityAsk>): Map<UUID, String> {
        val tenant = TenantContext.require()
        val codes =
            jdbc
                .sql("SELECT id, code FROM account WHERE tenant_id = :tenant AND role = 'POSTING' AND id = ANY(:ids) ORDER BY id")
                .param("tenant", tenant)
                .param(
                    "ids",
                    SqlArrayValue(
                        "uuid",
                        *asks
                            .map { it.cell.accountId }
                            .distinct()
                            .sorted()
                            .toTypedArray(),
                    ),
                ).query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("code") }
                .list()
                .toMap()
        if (asks.any { it.cell.accountId !in codes }) throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        listOf(
            "cost_center" to { a: AvailabilityAsk -> a.cell.costCenterId },
            "business_line" to { a: AvailabilityAsk -> a.cell.businessLineId },
        ).forEach { (table, pick) ->
            val ids = asks.mapNotNull(pick).distinct().sorted()
            if (ids.isEmpty()) return@forEach
            val found =
                jdbc
                    .sql("SELECT id FROM $table WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
                    .param("tenant", tenant)
                    .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                    .query { rs, _ -> rs.getObject("id", UUID::class.java) }
                    .list()
            if (found.size != ids.size) throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        }
        return codes
    }

    private fun isCredit(code: String): Boolean = code.first() in '1'..'6' && budgetCreditSide(code)

    internal companion object {
        const val BASIS_PER_PERCENT = 100L

        /**
         * The amounts asked, less the base [invoiced] in their cell: each cell's base comes off the amounts asked for it, in the order
         * asked, once and never below 0 (the same sharing as [BudgetCommitments.decide]). A null entry (a cell outside the reader's
         * scope) or a null amount takes nothing and answers null.
         */
        fun netOfInvoiced(
            asked: List<Pair<BudgetCell, Long?>?>,
            invoiced: Map<BudgetCell, Long>,
        ): List<Long?> {
            val left = invoiced.toMutableMap()
            return asked.map { ask ->
                val (cell, amount) = ask ?: return@map null
                if (amount == null) return@map null
                val taken = minOf(left[cell] ?: 0L, amount)
                left[cell] = (left[cell] ?: 0L) - taken
                amount - taken
            }
        }
    }
}

/**
 * UC-REP-040: `GET /api/v1/budget-availability`. Read by a holder of `budget_availability.read` (the people who write documents) or of
 * `budget.read`; no document is changed by it (BR-REP-034).
 */
@RestController
@Tag(name = "REP")
internal class BudgetAvailabilityController(
    private val service: BudgetAvailabilityService,
    private val clock: Clock,
) {
    @AuthenticatedOnly
    @GetMapping(PATH)
    @Operation(
        operationId = "getBudgetAvailability",
        summary = "UC-REP-040: The available budget of 1 to 50 cells in a month, and the warning an amount would raise",
    )
    @Parameter(name = YEAR, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "integer"))
    @Parameter(name = MONTH, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "integer"))
    @Parameter(
        name = CELL,
        `in` = ParameterIn.QUERY,
        required = true,
        description = "`accountId:costCenterId:businessLineId:amount`, 1 to 50 times; an empty part is \"Sin asignar\" or no amount",
        array = ArraySchema(schema = Schema(type = "string")),
    )
    @Parameter(
        name = DOCUMENT_TYPE,
        `in` = ParameterIn.QUERY,
        description = "With documentId: SUPPLIER_INVOICE, EXPENSE_REPORT, PETTY_CASH_VOUCHER or PURCHASE_ORDER",
    )
    @Parameter(name = DOCUMENT_ID, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    fun availability(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): BudgetAvailabilityResponse {
        if (RepPermissions.BUDGET_AVAILABILITY_READ !in session.permissions && RepPermissions.BUDGET_READ !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to RepPermissions.BUDGET_AVAILABILITY_READ))
        }
        val parameters = request.parameterMap
        parameters.keys
            .sorted()
            .firstOrNull { it !in setOf(YEAR, MONTH, CELL, DOCUMENT_TYPE, DOCUMENT_ID) }
            ?.let { throw invalid(it) }
        parameters.entries
            .firstOrNull { (name, values) -> values.any { JsonBody.hasControlCharacter(it) } || (name != CELL && values.size != 1) }
            ?.let { throw invalid(it.key) }
        val current = BusinessDate.today(clock).year
        val year =
            parameters[YEAR]?.single()?.takeIf { INTEGER.matches(it) }?.toInt()?.takeIf {
                it in
                    current - YEARS_BEFORE..current + YEARS_AFTER
            }
                ?: throw invalid(YEAR)
        val month =
            parameters[MONTH]
                ?.single()
                ?.takeIf { INTEGER.matches(it) }
                ?.toInt()
                ?.takeIf { it in 1..MONTHS } ?: throw invalid(MONTH)
        val cells = parameters[CELL]?.takeIf { it.size in 1..MAX_CELLS } ?: throw invalid(CELL)
        val asks = cells.map { parse(it) }
        val type = parameters[DOCUMENT_TYPE]?.single()
        val id = parameters[DOCUMENT_ID]?.single()
        if ((type == null) != (id == null)) throw invalid(if (type == null) DOCUMENT_TYPE else DOCUMENT_ID)
        val document =
            if (type == null) {
                null
            } else {
                BudgetDocumentRef(
                    BudgetDocumentType.entries.firstOrNull { it.name == type } ?: throw invalid(DOCUMENT_TYPE),
                    JsonBody.parseUuid(checkNotNull(id)) ?: throw invalid(DOCUMENT_ID),
                )
            }
        val narrow = RepPermissions.BUDGET_READ !in session.permissions && RepPermissions.REPORT_READ !in session.permissions
        return service.availability(year, month, asks, document, narrow)
    }

    /** `accountId:costCenterId:businessLineId:amount`: the account an id, the other parts an id or empty, the amount digits or empty. */
    private fun parse(text: String): AvailabilityAsk {
        val parts = text.split(":", limit = PARTS + 1)
        if (parts.size != PARTS) throw invalid(CELL)
        val account = JsonBody.parseUuid(parts[0]) ?: throw invalid(CELL)
        val costCenter = parts[1].takeIf { it.isNotEmpty() }?.let { JsonBody.parseUuid(it) ?: throw invalid(CELL) }
        val businessLine = parts[2].takeIf { it.isNotEmpty() }?.let { JsonBody.parseUuid(it) ?: throw invalid(CELL) }
        val amount =
            parts[3].takeIf { it.isNotEmpty() }?.let { amountText ->
                amountText.takeIf { AMOUNT.matches(it) }?.toLong()?.takeIf { it <= MAX_AMOUNT } ?: throw invalid(CELL)
            }
        return AvailabilityAsk(BudgetCell(account, costCenter, businessLine), amount)
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val PATH = "/api/v1/budget-availability"
        const val YEAR = "year"
        const val MONTH = "month"
        const val CELL = "cell"
        const val DOCUMENT_TYPE = "documentType"
        const val DOCUMENT_ID = "documentId"
        const val MONTHS = 12
        const val MAX_CELLS = 50
        const val PARTS = 4
        const val YEARS_BEFORE = 3
        const val YEARS_AFTER = 5
        const val MAX_AMOUNT = 3_000_000_000_000L
        val INTEGER = Regex("^[0-9]{1,4}$")
        val AMOUNT = Regex("^[0-9]{1,13}$")
    }
}
