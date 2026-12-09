package com.bbacore.reporting.fin

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import io.swagger.v3.oas.annotations.Hidden
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * UC-FIN-011 and UC-FIN-012 (slice 18e). Like the other reports, each answers JSON by default and, asked with `Accept: text/csv`, the
 * same data as a file (the CSV handlers are left out of the OpenAPI document).
 */
@RestController
@RequestMapping("/api/v1/reports/cash-flow")
@Tag(name = "FIN")
internal class CashFlowController(
    private val cashFlow: CashFlowService,
    private val exports: CashFlowExports,
) {
    // ---- UC-FIN-011 -------------------------------------------------------------------------------------------------

    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping(produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getCashFlow", summary = "UC-FIN-011: Cash-flow statement of a range of months of one year")
    @Parameter(
        name = YEAR,
        `in` = ParameterIn.QUERY,
        description = "2000 to 2100; the current year when absent",
        schema = Schema(type = "integer", minimum = "2000", maximum = "2100"),
    )
    @Parameter(
        name = FROM_MONTH,
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "12", defaultValue = "1"),
    )
    @Parameter(
        name = TO_MONTH,
        `in` = ParameterIn.QUERY,
        description = "The current month of the current year, else December",
        schema = Schema(type = "integer", minimum = "1", maximum = "12"),
    )
    fun statement(request: HttpServletRequest): CashFlowResponse {
        val (year, from, to) = range(request)
        return cashFlow.statement(year, from, to)
    }

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping(produces = [Csv.MEDIA_TYPE_VALUE])
    fun statementCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val (year, from, to) = range(request)
        return exports.statement(year, from, to, session).toResponse("flujo-de-efectivo-$year-%02d-%02d.csv".format(from, to))
    }

    private fun range(request: HttpServletRequest): Triple<Int, Int, Int> {
        val query = Query(request, YEAR, FROM_MONTH, TO_MONTH)
        val year = query.int(YEAR, 2000..2100)
        val from = query.int(FROM_MONTH, 1..12)
        val to = query.int(TO_MONTH, 1..12)
        val resolved = cashFlow.defaults(year, from, to)
        if (resolved.second > resolved.third) throw invalid(if (from != null) FROM_MONTH else TO_MONTH)
        return resolved
    }

    // ---- UC-FIN-012 -------------------------------------------------------------------------------------------------

    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/lines", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getCashFlowLines", summary = "UC-FIN-012: The cash movements behind a figure of the cash-flow statement")
    @Parameter(
        name = YEAR,
        `in` = ParameterIn.QUERY,
        required = true,
        schema = Schema(type = "integer", minimum = "2000", maximum = "2100"),
    )
    @Parameter(name = MONTH, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "integer", minimum = "1", maximum = "12"))
    @Parameter(
        name = BUCKET,
        `in` = ParameterIn.QUERY,
        required = true,
        schema =
            Schema(
                type = "string",
                allowableValues = ["OPERACION", "INVERSION", "FINANCIAMIENTO", "SIN_CLASIFICAR", "SALDOS_APERTURA"],
            ),
    )
    @Parameter(
        name = RUBRO_ID,
        `in` = ParameterIn.QUERY,
        description = "Only with an activity as the bucket",
        schema = Schema(type = "string", format = "uuid"),
    )
    @Parameter(
        name = DIRECTION,
        `in` = ParameterIn.QUERY,
        description = "`IN` an inflow, `OUT` an outflow",
        schema = Schema(type = "string", allowableValues = ["IN", "OUT"]),
    )
    @Parameter(name = CURSOR, `in` = ParameterIn.QUERY, schema = Schema(type = "string"))
    @Parameter(
        name = SIZE,
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    fun lines(request: HttpServletRequest): CashFlowLinesResponse {
        val query = Query(request, YEAR, MONTH, BUCKET, RUBRO_ID, DIRECTION, CURSOR, SIZE)
        val (year, month, bucket) = lineScope(query)
        return cashFlow.lines(year, month, bucket, query.one(CURSOR), query.size())
    }

    @Hidden
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/lines", produces = [Csv.MEDIA_TYPE_VALUE])
    fun linesCsv(
        request: HttpServletRequest,
        session: CurrentSession,
    ): ResponseEntity<ByteArray> {
        val query = Query(request, YEAR, MONTH, BUCKET, RUBRO_ID, DIRECTION)
        val (year, month, bucket) = lineScope(query)
        return exports
            .lines(
                year,
                month,
                bucket,
                session,
            ).toResponse("flujo-de-efectivo-movimientos-$year-%02d-${bucket.name}.csv".format(month))
    }

    private fun lineScope(query: Query): Triple<Int, Int, CashFlowBucket> {
        val year = query.int(YEAR, 2000..2100) ?: throw invalid(YEAR)
        val month = query.int(MONTH, 1..12) ?: throw invalid(MONTH)
        val name = query.one(BUCKET)?.takeIf { it in CashFlowService.BUCKETS } ?: throw invalid(BUCKET)
        val rubro = query.one(RUBRO_ID)?.let { JsonBody.parseUuid(it) ?: throw invalid(RUBRO_ID) }
        if (rubro != null && (name == CashFlowService.SIN_CLASIFICAR || name == CashFlowService.SALDOS_APERTURA)) throw invalid(RUBRO_ID)
        val direction = query.one(DIRECTION)?.also { if (it != "IN" && it != "OUT") throw invalid(DIRECTION) }
        return Triple(year, month, CashFlowBucket(name, rubro, direction))
    }

    /** The query string: only the parameters the endpoint takes, each once (the use cases' E1). */
    private class Query(
        private val request: HttpServletRequest,
        vararg accepted: String,
    ) {
        init {
            request.parameterMap.keys
                .sorted()
                .firstOrNull { it !in accepted }
                ?.let { throw invalid(it) }
        }

        fun one(name: String): String? {
            val values = request.parameterMap[name] ?: return null
            if (values.size != 1 || values[0].isEmpty() || JsonBody.hasControlCharacter(values[0])) throw invalid(name)
            return values[0]
        }

        fun int(
            name: String,
            range: IntRange,
        ): Int? =
            one(name)?.let { text ->
                if (!WHOLE.matches(text)) throw invalid(name)
                text.toIntOrNull()?.takeIf { it in range } ?: throw invalid(name)
            }

        fun size(): Int =
            one(SIZE)?.let {
                val n = it.toIntOrNull() ?: throw invalid(SIZE)
                if (n !in 1..MAX_SIZE) throw ApiException(GenericErrorCode.PAGE_SIZE_INVALID, mapOf("max" to MAX_SIZE))
                n
            } ?: DEFAULT_SIZE
    }

    private companion object {
        const val YEAR = "year"
        const val FROM_MONTH = "fromMonth"
        const val TO_MONTH = "toMonth"
        const val MONTH = "month"
        const val BUCKET = "bucket"
        const val RUBRO_ID = "rubroId"
        const val DIRECTION = "direction"
        const val CURSOR = "cursor"
        const val SIZE = "size"
        const val DEFAULT_SIZE = 50
        const val MAX_SIZE = 200
        val WHOLE = Regex("^[0-9]{1,4}$")

        fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))
    }
}
