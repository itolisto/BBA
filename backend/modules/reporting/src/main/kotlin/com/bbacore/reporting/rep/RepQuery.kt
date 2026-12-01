package com.bbacore.reporting.rep

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.time.BusinessDate
import jakarta.servlet.http.HttpServletRequest
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth

/**
 * The query string of a UC-REP report: only the [accepted] names, each once and free of control characters, each in its format
 * (UseCase-FIN.md, "Common to every report": an unknown parameter, `sort` included, answers `QUERY_PARAM_INVALID` naming it).
 */
internal class RepQuery(
    request: HttpServletRequest,
    vararg accepted: String,
) {
    private val map: Map<String, Array<String>> = request.parameterMap

    init {
        map.keys
            .sorted()
            .firstOrNull { it !in accepted }
            ?.let { throw invalid(it) }
        map.entries.firstOrNull { it.value.size != 1 || JsonBody.hasControlCharacter(it.value[0]) }?.let { throw invalid(it.key) }
    }

    fun one(name: String): String? = map[name]?.single()

    private fun required(name: String): String = one(name)?.takeIf { it.isNotEmpty() } ?: throw invalid(name)

    /** UC-REP-001 E1: `year` and `month`, a month from January 2026 (BR-PAY-009) to the current one in Guatemala. */
    fun bookMonth(clock: Clock): YearMonth {
        val year = one(YEAR)?.takeIf { INTEGER.matches(it) }?.toIntOrNull() ?: throw invalid(YEAR)
        val month = one(MONTH)?.takeIf { INTEGER.matches(it) }?.toIntOrNull()?.takeIf { it in 1..MONTHS } ?: throw invalid(MONTH)
        val current = YearMonth.from(BusinessDate.today(clock))
        if (year < FIRST_BOOK_MONTH.year || year > current.year) throw invalid(YEAR)
        val value = YearMonth.of(year, month)
        if (value.isBefore(FIRST_BOOK_MONTH) || value.isAfter(current)) throw invalid(MONTH)
        return value
    }

    fun page(): Int = one(PAGE)?.let { it.toIntOrNull()?.takeIf { n -> n in 1..ListSpec.MAX_PAGE } ?: throw invalid(PAGE) } ?: 1

    fun size(): Int {
        val text = one(SIZE) ?: return ListSpec.DEFAULT_SIZE
        val n = text.toIntOrNull() ?: throw invalid(SIZE)
        if (n !in 1..ListSpec.MAX_SIZE) throw ApiException(GenericErrorCode.PAGE_SIZE_INVALID, mapOf("max" to ListSpec.MAX_SIZE))
        return n
    }

    /** UC-REP-002 E1: the kind, one of the path tokens of UC-DIM-001. */
    fun kind(): DimensionKind = DimensionKind.byToken(required(KIND)) ?: throw invalid(KIND)

    /** UC-REP-002 E1: `from` and `to` as months of one fiscal year, in order (BR-FIN-007), named as UC-FIN-004 names them. */
    fun months(): Pair<YearMonth, YearMonth> {
        val from = month(FROM)
        val to = month(TO)
        if (from.isAfter(to)) throw invalid(FROM)
        if (from.year != to.year) throw invalid(TO)
        return from to to
    }

    /**
     * UC-REP-003 E1: `asOf`, a date `YYYY-MM-DD` from 2026-01-01 (the first date the agings take) to [today] in Guatemala; [today] when
     * absent. The caller reads [today] once and passes the same day to the figures (their gates and sources agree at midnight).
     */
    fun asOf(today: LocalDate): LocalDate {
        val text = one(AS_OF) ?: return today
        if (!DATE_FORMAT.matches(text)) throw invalid(AS_OF)
        val date = runCatching { LocalDate.parse(text) }.getOrElse { throw invalid(AS_OF) }
        if (date.isBefore(FIRST_DASHBOARD_DATE) || date.isAfter(today)) throw invalid(AS_OF)
        return date
    }

    /** UC-REP-005 E1: `year`, an integer from 2026 to the current year in Guatemala; the current year when absent. */
    fun boardYear(clock: Clock): Int {
        val current = BusinessDate.today(clock).year
        val text = one(YEAR) ?: return current
        val year = text.takeIf { INTEGER.matches(it) }?.toIntOrNull() ?: throw invalid(YEAR)
        if (year < FIRST_DASHBOARD_DATE.year || year > current) throw invalid(YEAR)
        return year
    }

    private fun month(name: String): YearMonth {
        val text = required(name)
        if (!MONTH_FORMAT.matches(text)) throw invalid(name)
        return runCatching { YearMonth.parse(text) }.getOrElse { throw invalid(name) }
    }

    companion object {
        const val YEAR = "year"
        const val MONTH = "month"
        const val PAGE = "page"
        const val SIZE = "size"
        const val KIND = "kind"
        const val FROM = "from"
        const val TO = "to"
        const val AS_OF = "asOf"
        private const val MONTHS = 12

        /** The first month a supplier invoice can be dated (BR-PAY-009). */
        val FIRST_BOOK_MONTH: YearMonth = YearMonth.of(2026, 1)
        private val INTEGER = Regex("^[0-9]{1,4}$")
        private val MONTH_FORMAT = Regex("^\\d{4}-\\d{2}$")
        private val DATE_FORMAT = Regex("^\\d{4}-\\d{2}-\\d{2}$")

        /** The first date of the dashboards (UC-REP-003) and the first year of the board (UC-REP-005): no data before. */
        val FIRST_DASHBOARD_DATE: LocalDate = LocalDate.of(2026, 1, 1)

        fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))
    }
}
