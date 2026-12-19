package com.bbacore.reporting.rep

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.reporting.fin.DimensionActuals
import com.bbacore.reporting.fin.DimensionFilter
import com.bbacore.reporting.fin.IncomeSection
import com.bbacore.reporting.fin.RepPermissions
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import java.time.Clock
import java.util.UUID
import io.swagger.v3.oas.annotations.parameters.RequestBody as OpenApiBody

// V270 (T-BUD B4): the simulation, a calculator that stores nothing (UC-REP-045, BR-REP-035).

@Schema(description = "UC-REP-045: a cell of the simulation")
internal data class BudgetSimulationCellRequest(
    val accountId: UUID,
    @field:Schema(nullable = true) val costCenterId: UUID?,
    @field:Schema(nullable = true) val businessLineId: UUID?,
)

@Schema(description = "UC-REP-045: the rows of an exception's account, by cost centre and business line (the exception's account)")
internal data class BudgetSimulationExceptionCellRequest(
    @field:Schema(nullable = true) val costCenterId: UUID?,
    @field:Schema(nullable = true) val businessLineId: UUID?,
)

@Schema(description = "UC-REP-045: one row of the base, a cell with its twelve months in cents")
internal data class BudgetSimulationRowRequest(
    val accountId: UUID,
    @field:Schema(nullable = true) val costCenterId: UUID?,
    @field:Schema(nullable = true) val businessLineId: UUID?,
    @field:ArraySchema(schema = Schema(description = "Cents, any sign, within ±30 000 000 000"), minItems = 12, maxItems = 12)
    val months: List<Long>,
)

@Schema(description = "UC-REP-045: the general adjustment")
internal data class BudgetSimulationAdjustmentRequest(
    @field:Schema(allowableValues = ["PERCENT", "FIXED"]) val kind: String,
    @field:Schema(description = "PERCENT: basis points, -10 000 to 100 000; FIXED: cents a month, within ±30 000 000 000") val value: Long,
    @field:ArraySchema(arraySchema = Schema(description = "Distinct months 1 to 12; absent: all twelve", nullable = true))
    val months: List<Int>?,
)

@Schema(description = "UC-REP-045: a group rate")
internal data class BudgetSimulationGroupRequest(
    @field:ArraySchema(arraySchema = Schema(description = "The cells, each of the rows and in one group at most"))
    val cells: List<BudgetSimulationCellRequest>,
    @field:Schema(description = "Basis points, -10 000 to 100 000") val rate: Long,
)

@Schema(description = "UC-REP-045: an account's exception")
internal data class BudgetSimulationExceptionRequest(
    val accountId: UUID,
    @field:ArraySchema(
        arraySchema = Schema(description = "Cost centre and business line of the rows it covers; absent: every row", nullable = true),
    )
    val cells: List<BudgetSimulationExceptionCellRequest>?,
    @field:Schema(allowableValues = ["PERCENT", "FIXED", "PRICE"]) val kind: String,
    @field:Schema(description = "PERCENT: basis points; FIXED: cents", nullable = true) val value: Long?,
    @field:Schema(description = "PRICE: cents per unit", nullable = true) val price: Long?,
    @field:Schema(description = "PRICE: units in thousandths", nullable = true) val units: Long?,
    @field:ArraySchema(arraySchema = Schema(description = "Distinct months 1 to 12; absent: all twelve", nullable = true))
    val months: List<Int>?,
)

@Schema(description = "UC-REP-045: a final amount for one cell and month")
internal data class BudgetSimulationOverrideRequest(
    val cell: BudgetSimulationCellRequest,
    @field:Schema(description = "1 to 12") val month: Int,
    @field:Schema(description = "Cents, any sign, within ±30 000 000 000") val amount: Long,
)

@Schema(description = "UC-REP-045: the scope of the result before tax; absent is the whole company")
internal data class BudgetSimulationScopeRequest(
    @field:Schema(description = "Only the lines of this cost centre", nullable = true) val costCenterId: UUID?,
    @field:Schema(description = "Only the lines of this business line", nullable = true) val businessLineId: UUID?,
)

@Schema(description = "UC-REP-045: the rows and the parameters of a simulation")
internal data class BudgetSimulationRequest(
    @field:Schema(description = "From the current fiscal year -3 to +5", example = "2027") val year: Int,
    @field:ArraySchema(arraySchema = Schema(description = "At most 2 000 rows, each cell once"))
    val rows: List<BudgetSimulationRowRequest>,
    @field:Schema(description = "Absent: 0 basis points over every month", nullable = true)
    val adjustment: BudgetSimulationAdjustmentRequest?,
    @field:Schema(allowableValues = ["MONTHLY", "EVEN"], description = "Absent: MONTHLY", nullable = true) val spread: String?,
    @field:ArraySchema(arraySchema = Schema(description = "At most 20", nullable = true))
    val groups: List<BudgetSimulationGroupRequest>?,
    @field:ArraySchema(arraySchema = Schema(description = "At most 2 000", nullable = true))
    val exceptions: List<BudgetSimulationExceptionRequest>?,
    @field:ArraySchema(arraySchema = Schema(description = "At most rows x 12", nullable = true))
    val overrides: List<BudgetSimulationOverrideRequest>?,
    @field:Schema(description = "BR-REP-038: the scope of the result before tax; absent is the whole company", nullable = true)
    val scope: BudgetSimulationScopeRequest?,
)

@Schema(description = "UC-REP-045: one row's twelve months after the simulation")
internal data class BudgetSimulationItem(
    val accountId: UUID,
    @field:Schema(description = "Null is \"Sin asignar\"") val costCenterId: UUID?,
    @field:Schema(description = "Null is \"Sin asignar\"") val businessLineId: UUID?,
    @field:ArraySchema(schema = Schema(description = "Cents, January to December"), minItems = 12, maxItems = 12)
    val months: List<Long>,
    @field:Schema(description = "Cents, the sum of the months") val annual: Long,
    @field:Schema(description = "Cents, the sum of the months sent") val base: Long,
    @field:Schema(description = "Cents, annual less base") val change: Long,
)

@Schema(description = "UC-REP-045: the totals of the rows")
internal data class BudgetSimulationTotals(
    val base: Long,
    val annual: Long,
    val change: Long,
)

@Schema(description = "BR-REP-038: the result before tax of the request's scope, by month, base year's actual and projected")
internal data class BudgetSimulationResult(
    @field:ArraySchema(schema = Schema(description = "Cents, January to December"), minItems = 12, maxItems = 12)
    val base: List<Long>,
    @field:ArraySchema(schema = Schema(description = "Cents, January to December"), minItems = 12, maxItems = 12)
    val projected: List<Long>,
)

@Schema(description = "UC-REP-045: the result of a simulation; nothing is stored")
internal data class BudgetSimulationResponse(
    val year: Int,
    @field:Schema(description = "The rows in the order sent") val items: List<BudgetSimulationItem>,
    val totals: BudgetSimulationTotals,
    @field:Schema(description = "BR-REP-038: the result before tax of the scope, the base year's actual and the projection")
    val resultBeforeTax: BudgetSimulationResult,
)

/** UC-REP-045: the cost centre and the business line the result before tax is read for; null is every one. */
internal data class SimScope(
    val costCenterId: UUID?,
    val businessLineId: UUID?,
)

/** A body read: the fiscal [year] and the simulation's [input]. */
internal data class ParsedSimulation(
    val year: Int,
    val input: SimInput,
    val scope: SimScope? = null,
)

private const val YEAR = "year"
private const val ROWS = "rows"
private const val ADJUSTMENT = "adjustment"
private const val SPREAD = "spread"
private const val GROUPS = "groups"
private const val EXCEPTIONS = "exceptions"
private const val OVERRIDES = "overrides"
private const val SCOPE = "scope"
private const val ACCOUNT_ID = "accountId"
private const val COST_CENTER_ID = "costCenterId"
private const val BUSINESS_LINE_ID = "businessLineId"
private const val MONTHS = "months"
private const val KIND = "kind"
private const val VALUE = "value"
private const val PRICE = "price"
private const val UNITS = "units"
private const val CELLS = "cells"
private const val CELL = "cell"
private const val RATE = "rate"
private const val MONTH = "month"
private const val AMOUNT = "amount"
private const val MAX_UNKNOWN_REPORTED = 20
private val ALL_MONTHS = (1..BudgetAmounts.MONTHS).toSet()

/** What a field read collects: every problem goes to [errors] under its path, and a read that fails answers null. */
private class SimulationReader(
    val errors: MutableList<FieldError>,
) {
    fun error(
        path: String,
        code: FieldErrorCode,
        params: Map<String, Any?> = emptyMap(),
    ) {
        errors += FieldError(path, code, params)
    }

    private fun join(
        path: String,
        name: String,
    ) = if (path.isEmpty()) name else "$path.$name"

    /** Fields the endpoint does not accept at [path]: at most 20 are named. */
    fun unknown(
        node: JsonNode,
        path: String,
        vararg accepted: String,
    ) {
        node
            .propertyNames()
            .filterNot { it in accepted }
            .sorted()
            .take(MAX_UNKNOWN_REPORTED)
            .forEach { error(join(path, it), FieldErrorCode.UNKNOWN_FIELD) }
    }

    fun obj(
        node: JsonNode?,
        path: String,
    ): JsonNode? {
        if (node == null || node.isNull) return null.also { error(path, FieldErrorCode.REQUIRED) }
        if (!node.isObject) return null.also { error(path, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "object")) }
        return node
    }

    /** A required array of at most [max] items (`REQUIRED`, `INVALID_FORMAT`, `TOO_LONG`), its items unread. */
    fun array(
        node: JsonNode?,
        path: String,
        max: Int,
    ): List<JsonNode>? {
        if (node == null || node.isNull) return null.also { error(path, FieldErrorCode.REQUIRED) }
        if (!node.isArray) return null.also { error(path, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "array")) }
        if (node.size() > max) return null.also { error(path, FieldErrorCode.TOO_LONG, mapOf("max" to max)) }
        return node.toList()
    }

    /** A required integer, any size that fits a `Long`. */
    fun long(
        node: JsonNode?,
        path: String,
    ): Long? {
        if (node == null || node.isNull) return null.also { error(path, FieldErrorCode.REQUIRED) }
        if (!node.isIntegralNumber || !node.canConvertToLong()) {
            return null.also { error(path, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "integer")) }
        }
        return node.longValue()
    }

    /** A required integer within [min]..[max] (`OUT_OF_RANGE` with `min` and `max`). */
    fun integer(
        node: JsonNode?,
        path: String,
        min: Long,
        max: Long,
    ): Long? {
        val value = long(node, path) ?: return null
        if (value !in min..max) return null.also { error(path, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to min, "max" to max)) }
        return value
    }

    fun uuid(
        node: JsonNode?,
        path: String,
        required: Boolean,
    ): UUID? {
        if (node == null || node.isNull) return null.also { if (required) error(path, FieldErrorCode.REQUIRED) }
        val parsed = if (node.isString) JsonBody.parseUuid(node.stringValue()) else null
        if (parsed == null) error(path, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "uuid"))
        return parsed
    }

    /** One of [values] (`NOT_ALLOWED_VALUE`); absent is `REQUIRED` when [required], else null. */
    fun choice(
        node: JsonNode?,
        path: String,
        values: List<String>,
        required: Boolean = false,
    ): String? {
        if (node == null || node.isNull) return null.also { if (required) error(path, FieldErrorCode.REQUIRED) }
        val text = if (node.isString) node.stringValue() else null
        if (text == null || text !in values) return null.also { error(path, FieldErrorCode.NOT_ALLOWED_VALUE) }
        return text
    }

    /** Distinct months 1 to 12 (`OUT_OF_RANGE`, `NOT_UNIQUE`, `INVALID_FORMAT`); absent is all twelve; an empty array is refused. */
    fun monthSet(
        node: JsonNode?,
        path: String,
    ): Set<Int>? {
        if (node == null || node.isNull) return ALL_MONTHS
        if (!node.isArray || node.size() == 0 || node.size() > BudgetAmounts.MONTHS) {
            return null.also { error(path, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "array")) }
        }
        val seen = mutableSetOf<Int>()
        var valid = true
        node.forEachIndexed { index, month ->
            val at = "$path[$index]"
            if (!month.isIntegralNumber || !month.canConvertToLong()) {
                error(at, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "integer"))
                valid = false
            } else if (month.longValue() !in 1..BudgetAmounts.MONTHS.toLong()) {
                error(at, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to 1, "max" to BudgetAmounts.MONTHS))
                valid = false
            } else if (!seen.add(month.intValue())) {
                error(at, FieldErrorCode.NOT_UNIQUE)
                valid = false
            }
        }
        return if (valid) seen else null
    }

    /**
     * A cell: [withAccount] reads its `accountId` (required), else [account] is its account; the cost centre and the business line
     * are optional ids. [extra] are further fields the object may carry. Null when anything in it failed.
     */
    fun cell(
        node: JsonNode?,
        path: String,
        withAccount: Boolean,
        account: UUID?,
        vararg extra: String,
    ): BudgetCell? {
        val object0 = obj(node, path) ?: return null
        val before = errors.size
        val own = if (withAccount) arrayOf(ACCOUNT_ID, COST_CENTER_ID, BUSINESS_LINE_ID) else arrayOf(COST_CENTER_ID, BUSINESS_LINE_ID)
        unknown(object0, path, *own, *extra)
        val accountId = if (withAccount) uuid(object0.get(ACCOUNT_ID), join(path, ACCOUNT_ID), required = true) else account
        val costCenter = uuid(object0.get(COST_CENTER_ID), join(path, COST_CENTER_ID), required = false)
        val businessLine = uuid(object0.get(BUSINESS_LINE_ID), join(path, BUSINESS_LINE_ID), required = false)
        return if (errors.size == before && accountId != null) BudgetCell(accountId, costCenter, businessLine) else null
    }

    /**
     * An array of cells (a group's, or an exception's of [account]), each one of the [named] rows (`REFERENCE_NOT_FOUND` on
     * `path[n]`) and none twice (`NOT_UNIQUE`). Null when anything failed.
     */
    fun cellList(
        node: JsonNode?,
        path: String,
        withAccount: Boolean,
        account: UUID?,
        named: Set<BudgetCell>,
        required: Boolean,
    ): List<BudgetCell>? {
        if (!required && (node == null || node.isNull)) return null
        val items = array(node, path, BudgetLineParser.MAX_LINES) ?: return null
        val before = errors.size
        val cells = mutableListOf<BudgetCell>()
        items.forEachIndexed { index, item ->
            val at = "$path[$index]"
            val cell = cell(item, at, withAccount, account) ?: return@forEachIndexed
            if (cell !in named) {
                error(at, FieldErrorCode.REFERENCE_NOT_FOUND)
            } else if (cell in cells) {
                error(at, FieldErrorCode.NOT_UNIQUE)
            } else {
                cells += cell
            }
        }
        return if (errors.size == before) cells else null
    }
}

/**
 * UC-REP-045 E5, E8: the body of a simulation read by hand (a nested body does not fit `JsonBody`'s one level of fields), every
 * problem collected and answered in one `400 VALIDATION_FAILED`, an unknown field refused (`UNKNOWN_FIELD`) at every level.
 */
internal object BudgetSimulationParser {
    fun parse(
        body: JsonNode?,
        years: IntRange,
    ): ParsedSimulation {
        if (body == null || !body.isObject) throw ApiException(GenericErrorCode.MALFORMED_REQUEST)
        val rawRows = body.get(ROWS)
        if (rawRows != null && rawRows.isArray && rawRows.size() > BudgetLineParser.MAX_LINES) {
            throw ApiException(RepErrorCode.REP_BUDGET_TOO_MANY_LINES, mapOf("max" to BudgetLineParser.MAX_LINES))
        }
        val errors = mutableListOf<FieldError>()
        val read = SimulationReader(errors)
        read.unknown(body, "", YEAR, ROWS, ADJUSTMENT, SPREAD, GROUPS, EXCEPTIONS, OVERRIDES, SCOPE)
        val year = read.integer(body.get(YEAR), YEAR, years.first.toLong(), years.last.toLong())

        // The rows: each cell once, twelve months within the limit.
        val rowNodes = read.array(body.get(ROWS), ROWS, BudgetLineParser.MAX_LINES).orEmpty()
        val rows = mutableListOf<SimRow>()
        val named = mutableSetOf<BudgetCell>()
        rowNodes.forEachIndexed { index, node ->
            val path = "$ROWS[$index]"
            val cell = read.cell(node, path, true, null, MONTHS)
            val months = if (node.isObject) readMonths(node.get(MONTHS), "$path.$MONTHS", errors) else null
            if (cell != null) {
                named += cell
                if (rows.any { it.cell == cell }) {
                    read.error(path, FieldErrorCode.NOT_UNIQUE)
                } else if (months != null) {
                    rows += SimRow(cell, months)
                }
            }
        }

        val adjustmentNode = body.get(ADJUSTMENT)
        val adjustment =
            if (adjustmentNode == null || adjustmentNode.isNull) {
                SimAdjustment(SimAdjustmentKind.PERCENT, 0, ALL_MONTHS)
            } else {
                readAdjustment(read, adjustmentNode)
            }
        val spreadNode = body.get(SPREAD)
        val spread =
            if (spreadNode == null || spreadNode.isNull) {
                SimSpread.MONTHLY
            } else {
                read.choice(spreadNode, SPREAD, SimSpread.entries.map { it.name })?.let { SimSpread.valueOf(it) }
            }

        val groups = optionalList(body, GROUPS, BudgetSimulator.MAX_GROUPS, read) { node, path -> readGroup(read, node, path, named) }
        val exceptions =
            optionalList(body, EXCEPTIONS, BudgetSimulator.MAX_EXCEPTIONS, read) { node, path -> readException(read, node, path, named) }
        val overrides =
            optionalList(body, OVERRIDES, rowNodes.size * BudgetAmounts.MONTHS, read) { node, path ->
                readOverride(read, node, path, named)
            }

        val scopeNode = body.get(SCOPE)
        val scope =
            if (scopeNode == null || scopeNode.isNull) {
                null
            } else {
                read.obj(scopeNode, SCOPE)?.let { node ->
                    read.unknown(node, SCOPE, COST_CENTER_ID, BUSINESS_LINE_ID)
                    SimScope(
                        read.uuid(node.get(COST_CENTER_ID), "$SCOPE.$COST_CENTER_ID", required = false),
                        read.uuid(node.get(BUSINESS_LINE_ID), "$SCOPE.$BUSINESS_LINE_ID", required = false),
                    )
                }
            }

        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
        return ParsedSimulation(
            checkNotNull(year).toInt(),
            SimInput(
                rows,
                checkNotNull(adjustment),
                checkNotNull(spread),
                groups.filterNotNull(),
                exceptions.filterNotNull(),
                overrides.filterNotNull(),
            ),
            scope,
        )
    }

    /** An optional array of objects: absent or `null` is empty; more than [max] is `TOO_LONG`; each item read by [item]. */
    private fun <T> optionalList(
        body: JsonNode,
        field: String,
        max: Int,
        read: SimulationReader,
        item: (JsonNode, String) -> T?,
    ): List<T?> {
        val node = body.get(field)
        if (node == null || node.isNull) return emptyList()
        val items = read.array(node, field, max) ?: return emptyList()
        return items.mapIndexed { index, element -> item(element, "$field[$index]") }
    }

    private fun readAdjustment(
        read: SimulationReader,
        node: JsonNode,
    ): SimAdjustment? {
        val object0 = read.obj(node, ADJUSTMENT) ?: return null
        read.unknown(object0, ADJUSTMENT, KIND, VALUE, MONTHS)
        val kind = read.choice(object0.get(KIND), "$ADJUSTMENT.$KIND", SimAdjustmentKind.entries.map { it.name }, required = true)
        val value = read.long(object0.get(VALUE), "$ADJUSTMENT.$VALUE")
        val months = read.monthSet(object0.get(MONTHS), "$ADJUSTMENT.$MONTHS")
        return if (kind != null && value != null && months != null) SimAdjustment(SimAdjustmentKind.valueOf(kind), value, months) else null
    }

    private fun readGroup(
        read: SimulationReader,
        node: JsonNode,
        path: String,
        named: Set<BudgetCell>,
    ): SimGroup? {
        val object0 = read.obj(node, path) ?: return null
        read.unknown(object0, path, CELLS, RATE)
        val cells = read.cellList(object0.get(CELLS), "$path.$CELLS", true, null, named, required = true)
        val rate = read.long(object0.get(RATE), "$path.$RATE")
        return if (cells != null && rate != null) SimGroup(cells, rate) else null
    }

    private fun readException(
        read: SimulationReader,
        node: JsonNode,
        path: String,
        named: Set<BudgetCell>,
    ): SimException? {
        val object0 = read.obj(node, path) ?: return null
        read.unknown(object0, path, ACCOUNT_ID, CELLS, KIND, VALUE, PRICE, UNITS, MONTHS)
        val account = read.uuid(object0.get(ACCOUNT_ID), "$path.$ACCOUNT_ID", required = true)
        val kindText = read.choice(object0.get(KIND), "$path.$KIND", SimExceptionKind.entries.map { it.name }, required = true)
        val kind = kindText?.let { SimExceptionKind.valueOf(it) }
        val cellsNode = object0.get(CELLS)
        val cells =
            if (cellsNode == null || cellsNode.isNull || account == null) {
                null
            } else {
                read.cellList(cellsNode, "$path.$CELLS", false, account, named, required = false)
            }
        val needsValue = kind == SimExceptionKind.PERCENT || kind == SimExceptionKind.FIXED
        val value = if (needsValue) read.long(object0.get(VALUE), "$path.$VALUE") else null
        val price = if (kind == SimExceptionKind.PRICE) read.long(object0.get(PRICE), "$path.$PRICE") else null
        val units = if (kind == SimExceptionKind.PRICE) read.long(object0.get(UNITS), "$path.$UNITS") else null
        val months = read.monthSet(object0.get(MONTHS), "$path.$MONTHS")
        val cellsGiven = !(cellsNode == null || cellsNode.isNull)
        val ok =
            account != null &&
                kind != null &&
                months != null &&
                (!cellsGiven || cells != null) &&
                when (kind) {
                    SimExceptionKind.PERCENT, SimExceptionKind.FIXED -> value != null
                    SimExceptionKind.PRICE -> price != null && units != null
                }
        return if (ok) SimException(checkNotNull(account), cells, checkNotNull(kind), value, price, units, checkNotNull(months)) else null
    }

    private fun readOverride(
        read: SimulationReader,
        node: JsonNode,
        path: String,
        named: Set<BudgetCell>,
    ): SimOverride? {
        val object0 = read.obj(node, path) ?: return null
        read.unknown(object0, path, CELL, MONTH, AMOUNT)
        val cell = read.cell(object0.get(CELL), "$path.$CELL", true, null)
        if (cell != null && cell !in named) read.error("$path.$CELL", FieldErrorCode.REFERENCE_NOT_FOUND)
        val month = read.integer(object0.get(MONTH), "$path.$MONTH", 1, BudgetAmounts.MONTHS.toLong())
        val amount = read.long(object0.get(AMOUNT), "$path.$AMOUNT")
        return if (cell != null && cell in named && month != null && amount != null) SimOverride(cell, month.toInt(), amount) else null
    }

    /** Twelve integers within ±30 000 000 000, as the lines of UC-REP-013 (`INVALID_FORMAT`, `OUT_OF_RANGE`); `REQUIRED` when absent. */
    private fun readMonths(
        value: JsonNode?,
        path: String,
        errors: MutableList<FieldError>,
    ): List<Long>? {
        if (value == null || value.isNull) return null.also { errors += FieldError(path, FieldErrorCode.REQUIRED) }
        if (!value.isArray || value.size() != BudgetAmounts.MONTHS) {
            errors += FieldError(path, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "array", "size" to BudgetAmounts.MONTHS))
            return null
        }
        var valid = true
        val months =
            value.mapIndexed { m, month ->
                when {
                    !month.isIntegralNumber || !month.canConvertToLong() -> {
                        errors += FieldError("$path[$m]", FieldErrorCode.INVALID_FORMAT, mapOf("format" to "integer"))
                        valid = false
                        0L
                    }
                    month.longValue() !in -BudgetAmounts.MAX_MONTH..BudgetAmounts.MAX_MONTH -> {
                        errors +=
                            FieldError(
                                "$path[$m]",
                                FieldErrorCode.OUT_OF_RANGE,
                                mapOf("min" to -BudgetAmounts.MAX_MONTH, "max" to BudgetAmounts.MAX_MONTH),
                            )
                        valid = false
                        0L
                    }
                    else -> month.longValue()
                }
            }
        return if (valid) months else null
    }
}

/**
 * UC-REP-045: validates what a body cannot (the rows' accounts and dimensions exist in the company, E6; a line manager names only
 * their business lines, E7), then computes with [BudgetSimulator]. Nothing is written: a read-only transaction, no audit.
 */
@Service
internal class BudgetSimulationService(
    private val jdbc: JdbcClient,
    private val segments: BudgetSegmentService,
    private val actuals: DimensionActuals,
    private val budgets: BudgetService,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun simulate(
        parsed: ParsedSimulation,
        session: CurrentSession,
    ): BudgetSimulationResponse {
        val rows = parsed.input.rows
        // E6: every account, cost centre and business line of a row is the company's; the same answer for a missing id and another's.
        val accounts = existing("account", rows.map { it.cell.accountId }.toSet())
        val costCenters = existing("cost_center", rows.mapNotNull { it.cell.costCenterId }.toSet())
        val businessLines = existing("business_line", rows.mapNotNull { it.cell.businessLineId }.toSet())
        val scope = parsed.scope
        val scopeMissing =
            listOfNotNull(
                scope?.costCenterId?.takeIf { it !in existing("cost_center", setOf(it)) }?.let {
                    FieldError("scope.costCenterId", FieldErrorCode.REFERENCE_NOT_FOUND)
                },
                scope?.businessLineId?.takeIf { it !in existing("business_line", setOf(it)) }?.let {
                    FieldError("scope.businessLineId", FieldErrorCode.REFERENCE_NOT_FOUND)
                },
            )
        val missing =
            scopeMissing +
                rows.flatMapIndexed { index, row ->
                    listOfNotNull(
                        row.cell.accountId.takeIf { it !in accounts }?.let {
                            FieldError("rows[$index].accountId", FieldErrorCode.REFERENCE_NOT_FOUND)
                        },
                        row.cell.costCenterId?.takeIf { it !in costCenters }?.let {
                            FieldError("rows[$index].costCenterId", FieldErrorCode.REFERENCE_NOT_FOUND)
                        },
                        row.cell.businessLineId?.takeIf { it !in businessLines }?.let {
                            FieldError("rows[$index].businessLineId", FieldErrorCode.REFERENCE_NOT_FOUND)
                        },
                    )
                }
        if (missing.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = missing)

        // E7 (BR-REP-030): a holder of budget.prepare is never refused; a line manager names only the lines they manage.
        val managed: Set<UUID>? =
            if (RepPermissions.BUDGET_PREPARE in session.permissions) null else segments.managedLines(session.userId)
        if (managed != null) {
            scope?.businessLineId?.takeIf { it !in managed }?.let {
                throw ApiException(RepErrorCode.REP_BUDGET_LINE_NOT_MANAGED, mapOf("businessLineId" to it.toString()))
            }
            rows.firstOrNull { it.cell.businessLineId == null || it.cell.businessLineId !in managed }?.let { row ->
                throw ApiException(
                    RepErrorCode.REP_BUDGET_LINE_NOT_MANAGED,
                    listOfNotNull(row.cell.businessLineId?.let { "businessLineId" to it.toString() }).toMap(),
                )
            }
        }

        val result =
            try {
                BudgetSimulator.simulate(parsed.input)
            } catch (refused: SimulationRefused) {
                throw ApiException(RepErrorCode.REP_BUDGET_SIMULATION_INVALID, params(refused))
            }
        val items =
            rows.mapIndexed { index, row ->
                val base = row.months.sum()
                BudgetSimulationItem(
                    accountId = row.cell.accountId,
                    costCenterId = row.cell.costCenterId,
                    businessLineId = row.cell.businessLineId,
                    months = result[index].months,
                    annual = result[index].annual,
                    base = base,
                    change = result[index].annual - base,
                )
            }
        return BudgetSimulationResponse(
            parsed.year,
            items,
            BudgetSimulationTotals(items.sumOf { it.base }, items.sumOf { it.annual }, items.sumOf { it.change }),
            resultBeforeTax(parsed, rows, items, managed),
        )
    }

    /**
     * BR-REP-038: the result before tax of the base year's actual in the scope, by month (BR-REP-036's December: the average of the
     * eleven months while the period is not closed), and the projection: the base plus, for each row, its change in the month signed
     * by its account's section (BR-FIN-004: the credit sections add, the debit ones subtract). The accounts the rows carry that are
     * outside families 4 to 6 weigh nothing. A line manager's base holds only the cells of the lines they manage.
     */
    private fun resultBeforeTax(
        parsed: ParsedSimulation,
        rows: List<SimRow>,
        items: List<BudgetSimulationItem>,
        managed: Set<UUID>?,
    ): BudgetSimulationResult {
        val baseYear = parsed.year - 1
        val closed = DECEMBER in budgets.closedMonths(baseYear)
        val filter = DimensionFilter(costCenterId = parsed.scope?.costCenterId, businessLineId = parsed.scope?.businessLineId)
        val perCell = LinkedHashMap<Triple<UUID, UUID?, UUID?>, LongArray>()
        if (managed == null || managed.isNotEmpty()) {
            actuals.cells(baseYear, 1, BudgetAmounts.MONTHS, RESULT_FAMILIES, filter).forEach { cell ->
                if (managed != null && cell.businessLineId !in managed) return@forEach
                // The result gains what an account is credited and loses what it is debited, whichever section it is in.
                perCell.getOrPut(Triple(cell.accountId, cell.costCenterId, cell.businessLineId)) { LongArray(BudgetAmounts.MONTHS) }[
                    cell.month - 1,
                ] += cell.credit - cell.debit
            }
        }
        if (!closed) {
            perCell.values.forEach { m ->
                m[DECEMBER - 1] = BudgetSimulator.divideHalfAway((0 until DECEMBER - 1).sumOf { m[it] }, DECEMBER - 1L)
            }
        }
        val base = LongArray(BudgetAmounts.MONTHS)
        perCell.values.forEach { m -> m.forEachIndexed { month, amount -> base[month] += amount } }

        val codes = codesOf(rows.map { it.cell.accountId }.toSet())
        val projected = base.copyOf()
        rows.forEachIndexed { index, row ->
            val section = codes[row.cell.accountId]?.let { IncomeSection.of(it) } ?: return@forEachIndexed
            val sign = if (section.creditSide) 1L else -1L
            for (month in 0 until BudgetAmounts.MONTHS) projected[month] += sign * (items[index].months[month] - row.months[month])
        }
        return BudgetSimulationResult(base.toList(), projected.toList())
    }

    private fun codesOf(ids: Set<UUID>): Map<UUID, String> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql("SELECT id, code FROM account WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.sorted().toTypedArray()))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("code") }
            .list()
            .toMap()
    }

    /** UC-REP-045 E1, E2, E4: the reason and where it applies, machine values only. */
    private fun params(refused: SimulationRefused): Map<String, Any?> =
        listOfNotNull(
            "reason" to refused.reason,
            refused.index?.let { "index" to it },
            refused.cell?.let { "accountId" to it.accountId.toString() },
            refused.cell?.costCenterId?.let { "costCenterId" to it.toString() },
            refused.cell?.businessLineId?.let { "businessLineId" to it.toString() },
            refused.month?.let { "month" to it },
        ).toMap()

    /** The ids of [ids] that are rows of [table] of the company (`table` is one of three fixed names, never a client value). */
    private fun existing(
        table: String,
        ids: Set<UUID>,
    ): Set<UUID> {
        require(table == "account" || table == "cost_center" || table == "business_line")
        if (ids.isEmpty()) return emptySet()
        return jdbc
            .sql("SELECT id FROM $table WHERE tenant_id = :tenant AND id = ANY(:ids) ORDER BY id")
            .param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.sorted().toTypedArray()))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) }
            .list()
            .toSet()
    }
}

private const val DECEMBER = 12

/** UC-REP-045: `POST /api/v1/budget-simulations`, a calculation (`budget.prepare` or `budget_segment.prepare`); stores nothing. */
@RestController
@Tag(name = "REP")
internal class BudgetSimulationController(
    private val simulations: BudgetSimulationService,
    private val clock: Clock,
) {
    @AuthenticatedOnly
    @PostMapping(PATH)
    @Operation(operationId = "simulateBudget", summary = "UC-REP-045: Simulate the twelve months of every cell; nothing is stored")
    @OpenApiBody(required = true, content = [Content(schema = Schema(implementation = BudgetSimulationRequest::class))])
    fun simulate(
        @RequestBody(required = false) body: JsonNode?,
        @Parameter(hidden = true) session: CurrentSession,
    ): BudgetSimulationResponse {
        requireBudgetPrepare(session) // E3
        val today = BusinessDate.today(clock).year
        val parsed =
            BudgetSimulationParser.parse(body, today - BudgetService.YEARS_BEFORE..today + BudgetService.YEARS_AFTER) // E5, E8
        return simulations.simulate(parsed, session)
    }

    private companion object {
        const val PATH = "/api/v1/budget-simulations"
    }
}
