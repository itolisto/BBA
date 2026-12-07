package com.bbacore.assets.ast

import com.bbacore.ledger.api.Accounts
import com.bbacore.ledger.api.Postings
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.time.BusinessDate
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** An asset's amounts and months as BR-AST-008 checks them (an opening load's row, or an asset after a change). */
internal class AssetAmounts(
    val acquisitionDate: LocalDate,
    val cost: Long,
    val openingAccumulated: Long,
    val depreciatedThrough: YearMonth?,
    val startMonth: YearMonth,
) {
    /** The first month the system depreciates: the month after [depreciatedThrough], else [startMonth]. */
    val firstMonth: YearMonth get() = depreciatedThrough?.plusMonths(1) ?: startMonth

    /** Nothing left to depreciate (BR-AST-002). */
    val fullyDepreciated: Boolean get() = openingAccumulated >= cost
}

/** One problem of [AssetAmounts]: the field it concerns, the field error code and its params. */
internal class AmountProblem(
    val field: String,
    val code: FieldErrorCode,
    val params: Map<String, Any?> = emptyMap(),
)

/**
 * The checks an opening load (UC-AST-006) and a change (UC-AST-005) share: the consistency of the amounts and months (BR-AST-008),
 * the dimensions a class's expense account requires (BR-AST-006, BR-JRN-013), and the hold on an asset's first month (BR-AST-008).
 */
@Component
internal class AssetChecks(
    private val accounts: Accounts,
    private val postings: Postings,
    private val clock: Clock,
) {
    fun today(): LocalDate = BusinessDate.today(clock)

    /** What BR-AST-008 refuses in [amounts], each on its field; the database's checks say the same (`fixed_asset_opening_ck`). */
    fun problems(amounts: AssetAmounts): List<AmountProblem> {
        val problems = mutableListOf<AmountProblem>()
        val today = today()
        if (amounts.acquisitionDate.isAfter(today)) {
            problems += AmountProblem(ACQUISITION_DATE, OUT_OF_RANGE, mapOf("max" to today.toString()))
        }
        val acquired = YearMonth.from(amounts.acquisitionDate)
        if (amounts.startMonth.isBefore(acquired)) problems += AmountProblem(START_MONTH, OUT_OF_RANGE, mapOf("min" to acquired.toString()))
        if (amounts.openingAccumulated > amounts.cost) {
            problems += AmountProblem(OPENING_ACCUMULATED, OUT_OF_RANGE, mapOf("min" to 0, "max" to amounts.cost))
        }
        val through = amounts.depreciatedThrough
        when {
            amounts.openingAccumulated > 0 && through == null -> problems += AmountProblem(DEPRECIATED_THROUGH, REQUIRED)
            amounts.openingAccumulated == 0L && through != null -> problems += AmountProblem(DEPRECIATED_THROUGH, NOT_ALLOWED_VALUE)
            through != null && through.isBefore(amounts.startMonth) ->
                problems += AmountProblem(DEPRECIATED_THROUGH, OUT_OF_RANGE, mapOf("min" to amounts.startMonth.toString()))
        }
        return problems
    }

    /**
     * The first dimension the expense account requires that the asset does not carry (BR-AST-006): a business line when it has none,
     * a project always (an asset carries none). A cost centre it always carries; a branch no account requires.
     */
    fun missingDimension(
        expenseAccountId: UUID,
        businessLineId: UUID?,
    ): String? = missingDimension(required(listOf(expenseAccountId))[expenseAccountId].orEmpty(), businessLineId)

    /** The same, given the [required] dimensions of the expense account (read once for a load by [required]). */
    fun missingDimension(
        required: Set<String>,
        businessLineId: UUID?,
    ): String? =
        when {
            BUSINESS_LINE in required && businessLineId == null -> BUSINESS_LINE
            PROJECT in required -> PROJECT
            else -> null
        }

    /** The dimensions each of [expenseAccountIds] requires (BR-JRN-013), in one read. */
    fun required(expenseAccountIds: Collection<UUID>): Map<UUID, Set<String>> =
        accounts.find(expenseAccountIds.distinct()).mapValues { it.value.requiredDimensions }

    /**
     * BR-AST-008: holds the period of the asset's first month (shared, until the end of the transaction, so a close waits) and
     * checks it open, when there is value left to depreciate and the month is not after the current one: `JRN_PERIOD_CLOSED` or
     * `JRN_PERIOD_MISSING` otherwise. A later month needs no hold: its close cannot come before it exists.
     */
    fun holdFirstMonth(amounts: AssetAmounts) {
        if (amounts.fullyDepreciated) return
        val first = amounts.firstMonth
        if (first.isAfter(YearMonth.from(today()))) return
        postings.checkPeriod(first.atEndOfMonth())
    }

    fun dimensionRequired(
        dimension: String,
        index: Int? = null,
    ) = ApiException(
        AstErrorCode.AST_DIMENSION_REQUIRED,
        buildMap {
            put("dimension", dimension)
            if (index != null) put("index", index)
        },
    )

    companion object {
        const val ACQUISITION_DATE = "acquisitionDate"
        const val START_MONTH = "startMonth"
        const val OPENING_ACCUMULATED = "openingAccumulated"
        const val DEPRECIATED_THROUGH = "depreciatedThrough"
        const val BUSINESS_LINE = "BUSINESS_LINE"
        const val PROJECT = "PROJECT"
        private val OUT_OF_RANGE = FieldErrorCode.OUT_OF_RANGE
        private val REQUIRED = FieldErrorCode.REQUIRED
        private val NOT_ALLOWED_VALUE = FieldErrorCode.NOT_ALLOWED_VALUE

        /** `YYYY-MM`, months 01 to 12. */
        val MONTH_FORMAT = Regex("^\\d{4}-(0[1-9]|1[0-2])$")

        fun month(text: String): YearMonth? = if (MONTH_FORMAT.matches(text)) YearMonth.parse(text) else null
    }
}
