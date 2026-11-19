package com.bbacore.numbering

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock

/** One series of a year as the list shows it (UC-NUM-001). */
internal data class NumberSeriesResponse(
    val type: String,
    val year: Int,
    /** The last value given that year; 0 when none was. */
    val lastValue: Long,
    /** The last number given, `TIPO-YYYY-NNNNNN`; null when none was. */
    val lastNumber: String?,
)

/** UC-NUM-001. Reads only: a counter changes only when a document takes a number (`NumberSequences`). */
@Service
internal class NumberSeriesService(
    private val jdbc: JdbcClient,
) {
    @Transactional(readOnly = true)
    fun list(year: Int): ListResponse<NumberSeriesResponse> {
        val values =
            jdbc
                .sql("SELECT type, last_value FROM number_sequence WHERE tenant_id = :tenant AND year = :year ORDER BY type")
                .param("tenant", TenantContext.require())
                .param("year", year)
                .query { row, _ -> row.getString("type") to row.getLong("last_value") }
                .list()
                .toMap()
        return ListResponse.ofAll(
            SERIES_TYPES.map { type ->
                val last = values[type] ?: 0L
                NumberSeriesResponse(type, year, last, if (last == 0L) null else formatNumber(type, year, last))
            },
        )
    }
}

@RestController
@RequestMapping("/api/v1")
@Tag(name = "NUM")
internal class NumberSeriesController(
    private val series: NumberSeriesService,
    private val clock: Clock,
) {
    @RequiresPermission(NumPermissions.NUMBERING_READ)
    @GetMapping("/number-series")
    @Operation(operationId = "listNumberSeries", summary = "UC-NUM-001: List the number series of a year")
    @Parameter(
        name = YEAR,
        `in` = ParameterIn.QUERY,
        description = "2000 to 2999; defaults to the current year in America/Guatemala",
        schema = Schema(type = "integer"),
    )
    fun list(request: HttpServletRequest): ListResponse<NumberSeriesResponse> {
        // The list is the fixed catalogue: paging and sorting do not exist, so any other parameter is an error (E2).
        request.parameterMap.keys
            .sorted()
            .firstOrNull { it != YEAR }
            ?.let { throw invalid(it) }
        val values = request.parameterMap[YEAR]
        val year =
            when {
                values == null -> BusinessDate.today(clock).year
                values.size != 1 -> throw invalid(YEAR)
                else -> values[0].toIntOrNull()?.takeIf { it in MIN_YEAR..MAX_YEAR } ?: throw invalid(YEAR)
            }
        return series.list(year)
    }

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val YEAR = "year"
        const val MIN_YEAR = 2000
        const val MAX_YEAR = 2999
    }
}
