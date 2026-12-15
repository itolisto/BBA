package com.bbacore.reporting.rep

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.request.Patched
import tools.jackson.databind.JsonNode

/**
 * A save of lines (UC-REP-013, UC-REP-035): the [lines], and what the body sent besides. [goal] and [simulation] are `null` when the
 * body did not send them (the stored one stays), a [Patched] with no value when it sent `null` (cleared) and a [Patched] with the value
 * otherwise (BR-REP-037, BR-REP-035).
 */
internal data class BudgetLinesBody(
    val lines: List<BudgetLineCommand>,
    val goal: Patched<Long>?,
    val simulation: Patched<JsonNode>?,
)

/** The lines of a budget version (UC-REP-013) or of a segment (UC-REP-035): the same body, read by the same rules. */
internal object BudgetLineParser {
    private const val LINES = "lines"
    private const val GOAL = "goal"
    private const val SIMULATION = "simulation"

    /** BR-REP-037: the goal's bound, ±Q30,000,000,000.00 in cents (V270 L30434; the database's `budget_version_goal_ck`). */
    const val MAX_GOAL = 3_000_000_000_000L

    /** BR-REP-035: the simulation's size, 64 KB of its compact text (UC-REP-013 E11). */
    const val MAX_SIMULATION_BYTES = 65_536
    private const val ACCOUNT_ID = "accountId"
    private const val COST_CENTER_ID = "costCenterId"
    private const val BUSINESS_LINE_ID = "businessLineId"
    private const val ANNUAL = "annual"
    private const val MONTHS = "months"
    const val MAX_LINES = 2000
    private const val MAX_ANNUAL = BudgetAmounts.MAX_MONTH * BudgetAmounts.MONTHS

    /** An annual amount refused (its error already collected). */
    private const val INVALID_AMOUNT = Long.MIN_VALUE

    /** A months array refused (its errors already collected). */
    private val INVALID: List<Long> = emptyList()

    /**
     * UC-REP-013 E10, E6, E8: at most 2 000 lines (`REP_BUDGET_TOO_MANY_LINES`); each with an account, a cost centre and a business
     * line (the last two optional), and `annual` (an integer within ±12 × 30 000 000 000) or `months` (twelve integers within
     * ±30 000 000 000) or both (`OUT_OF_RANGE`, `INVALID_FORMAT`, `REQUIRED`); a cell twice is `REP_BUDGET_CELL_DUPLICATE`.
     */
    fun parseBody(
        body: JsonNode?,
        withGoal: Boolean,
    ): BudgetLinesBody {
        val raw = body?.get(LINES)
        if (raw != null && raw.isArray && raw.size() > MAX_LINES) {
            throw ApiException(RepErrorCode.REP_BUDGET_TOO_MANY_LINES, mapOf("max" to MAX_LINES))
        }
        // A segment has no goal: the field is unknown to it (UC-REP-035 E10).
        val fields = if (withGoal) JsonBody.of(body, LINES, GOAL, SIMULATION) else JsonBody.of(body, LINES, SIMULATION)
        val extra = mutableListOf<FieldError>()
        val goal = if (withGoal) goal(body?.get(GOAL), extra) else null
        val simulation = simulation(body?.get(SIMULATION), extra)
        val items = fields.objects(LINES, MAX_LINES, ACCOUNT_ID, COST_CENTER_ID, BUSINESS_LINE_ID, ANNUAL, MONTHS)
        val parsed =
            items?.mapIndexed { index, line ->
                val path = "$LINES[$index]"
                val account = line.uuid(ACCOUNT_ID)
                val costCenter = line.optionalUuid(COST_CENTER_ID)
                val businessLine = line.optionalUuid(BUSINESS_LINE_ID)
                val node = raw?.get(index)
                val annual = annual(node?.get(ANNUAL), "$path.$ANNUAL", extra)
                val months = months(node?.get(MONTHS), "$path.$MONTHS", extra)
                if (annual == null && months == null && node?.get(ANNUAL).let { it == null || it.isNull }) {
                    extra += FieldError("$path.$MONTHS", FieldErrorCode.REQUIRED)
                }
                if (months == null && annual != null && annual != INVALID_AMOUNT) {
                    // The annual-only split: December takes the rest, so it must stay within the month's bound too.
                    val split = BudgetAmounts.equalParts(annual).months
                    if (split.any { it !in -BudgetAmounts.MAX_MONTH..BudgetAmounts.MAX_MONTH }) {
                        extra += FieldError("$path.$ANNUAL", FieldErrorCode.OUT_OF_RANGE, mapOf("min" to -MAX_ANNUAL, "max" to MAX_ANNUAL))
                    }
                }
                if (account != null && annual != INVALID_AMOUNT && months != INVALID) {
                    BudgetLineCommand(BudgetCell(account, costCenter, businessLine), annual, months)
                } else {
                    null
                }
            }
        try {
            fields.validate()
        } catch (refused: ApiException) {
            throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = refused.fieldErrors + extra)
        }
        if (extra.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = extra)
        val commands = checkNotNull(parsed).map { checkNotNull(it) }
        val seen = mutableSetOf<BudgetCell>()
        commands.forEach { line ->
            if (!seen.add(line.cell)) {
                throw ApiException(
                    RepErrorCode.REP_BUDGET_CELL_DUPLICATE,
                    mapOf(
                        "accountId" to line.cell.accountId.toString(),
                        "costCenterId" to line.cell.costCenterId?.toString(),
                        "businessLineId" to line.cell.businessLineId?.toString(),
                    ),
                )
            }
        }
        return BudgetLinesBody(commands, goal, simulation)
    }

    /** UC-REP-013 E11: absent keeps (null); `null` clears; an integer within ±[MAX_GOAL] sets; anything else is a field error. */
    private fun goal(
        value: JsonNode?,
        extra: MutableList<FieldError>,
    ): Patched<Long>? {
        if (value == null) return null
        if (value.isNull) return Patched(null)
        if (!value.isIntegralNumber || !value.canConvertToLong()) {
            extra += FieldError(GOAL, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "integer"))
            return null
        }
        if (value.longValue() !in -MAX_GOAL..MAX_GOAL) {
            extra += FieldError(GOAL, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to -MAX_GOAL, "max" to MAX_GOAL))
            return null
        }
        return Patched(value.longValue())
    }

    /** UC-REP-013 E11, UC-REP-035 E10: absent keeps (null); `null` clears; a JSON object of at most 64 KB sets; anything else errs. */
    private fun simulation(
        value: JsonNode?,
        extra: MutableList<FieldError>,
    ): Patched<JsonNode>? {
        if (value == null) return null
        if (value.isNull) return Patched(null)
        if (!value.isObject) {
            extra += FieldError(SIMULATION, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "object"))
            return null
        }
        if (value.toString().toByteArray(Charsets.UTF_8).size > MAX_SIMULATION_BYTES) {
            extra += FieldError(SIMULATION, FieldErrorCode.TOO_LONG, mapOf("max" to MAX_SIMULATION_BYTES))
            return null
        }
        return Patched(value)
    }

    /** Absent or `null`: null. Not an integer within ±[MAX_ANNUAL]: [INVALID_AMOUNT] with its field error. */
    private fun annual(
        value: JsonNode?,
        path: String,
        extra: MutableList<FieldError>,
    ): Long? {
        if (value == null || value.isNull) return null
        if (!value.isIntegralNumber || !value.canConvertToLong()) {
            extra += FieldError(path, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "integer"))
            return INVALID_AMOUNT
        }
        if (value.longValue() !in -MAX_ANNUAL..MAX_ANNUAL) {
            extra += FieldError(path, FieldErrorCode.OUT_OF_RANGE, mapOf("min" to -MAX_ANNUAL, "max" to MAX_ANNUAL))
            return INVALID_AMOUNT
        }
        return value.longValue()
    }

    /** Absent or `null`: null. Not an array of twelve: [INVALID] with `INVALID_FORMAT`; a month not an integer within ±30 000 000 000. */
    private fun months(
        value: JsonNode?,
        path: String,
        extra: MutableList<FieldError>,
    ): List<Long>? {
        if (value == null || value.isNull) return null
        if (!value.isArray || value.size() != BudgetAmounts.MONTHS) {
            extra += FieldError(path, FieldErrorCode.INVALID_FORMAT, mapOf("format" to "array", "size" to BudgetAmounts.MONTHS))
            return INVALID
        }
        var valid = true
        val months =
            value.mapIndexed { m, month ->
                when {
                    !month.isIntegralNumber || !month.canConvertToLong() -> {
                        extra += FieldError("$path[$m]", FieldErrorCode.INVALID_FORMAT, mapOf("format" to "integer"))
                        valid = false
                        0L
                    }
                    month.longValue() !in -BudgetAmounts.MAX_MONTH..BudgetAmounts.MAX_MONTH -> {
                        extra +=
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
        return if (valid) months else INVALID
    }
}
