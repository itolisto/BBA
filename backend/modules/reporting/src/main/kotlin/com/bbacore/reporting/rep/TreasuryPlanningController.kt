package com.bbacore.reporting.rep

import com.bbacore.kernel.SortKey
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.ListResponse
import com.bbacore.platform.api.list.ListSpec
import com.bbacore.platform.api.request.JsonBody
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.treasury.api.CashFlowDirection
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.ArraySchema
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** UC-REP-025 and UC-REP-027: the treasury tray and the projected cash flow (slice 14g). */
@RestController
@RequestMapping("/api/v1/reports")
@Tag(name = "REP")
internal class TreasuryPlanningController(
    private val tray: TreasuryTrayService,
    private val projection: CashFlowProjectionService,
    private val clock: Clock,
) {
    // UC-REP-025: offset paging, newest first (`-date`, then kind, number and id), or `date`.
    private val traySpec =
        ListSpec(
            sortable = setOf(DATE),
            defaultSort = listOf(SortKey(DATE, descending = true)),
            filters = setOf(FROM, TO, KIND, BANK, STATUS),
        )

    /** Any one of the kinds' codes opens the tray; the service filters the kinds and answers 403 to none (E2). */
    @AuthenticatedOnly
    @GetMapping("/treasury-tray")
    @Operation(operationId = "getTreasuryTray", summary = "UC-REP-025: The treasury tray, every payment and collection of a range")
    @Parameter(name = FROM, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = TO, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "date"))
    @Parameter(name = KIND, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = TrayKind::class)))
    @Parameter(name = BANK, `in` = ParameterIn.QUERY, schema = Schema(type = "string", format = "uuid"))
    @Parameter(name = STATUS, `in` = ParameterIn.QUERY, array = ArraySchema(schema = Schema(implementation = TrayStatus::class)))
    @Parameter(name = "page", `in` = ParameterIn.QUERY, schema = Schema(type = "integer", minimum = "1", defaultValue = "1"))
    @Parameter(
        name = "size",
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "1", maximum = "200", defaultValue = "50"),
    )
    @Parameter(name = "sort", `in` = ParameterIn.QUERY, description = "`-date` (default) or `date`", schema = Schema(type = "string"))
    fun tray(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ListResponse<TrayRow> {
        val list = traySpec.parse(request.parameterMap)
        val month = YearMonth.from(today())
        val from = date(list, FROM) ?: month.atDay(1)
        val to = date(list, TO) ?: month.atEndOfMonth()
        trayRange(from, to)?.let { throw it }
        val kinds = list.filter(KIND).map { v -> TrayKind.entries.firstOrNull { it.name == v } ?: throw invalid(KIND) }.toSet()
        val statuses = list.filter(STATUS).map { v -> TrayStatus.entries.firstOrNull { it.name == v } ?: throw invalid(STATUS) }.toSet()
        val bank = single(list, BANK)?.let { JsonBody.parseUuid(it) ?: throw invalid(BANK) }
        return tray.list(list, TrayFilter(from, to, kinds, bank, statuses), session)
    }

    @RequiresPermission(RepCodes.CASH_FLOW_PLAN_READ)
    @GetMapping("/cash-flow-projection")
    @Operation(operationId = "getCashFlowProjection", summary = "UC-REP-027: The cash flow, historical and projected")
    @Parameter(name = GRAIN, `in` = ParameterIn.QUERY, schema = Schema(implementation = ProjectionGrain::class, defaultValue = "WEEK"))
    @Parameter(
        name = HISTORY,
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "0", maximum = "12", defaultValue = "6"),
    )
    @Parameter(
        name = COLLECTION_PCT,
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "0", maximum = "200", defaultValue = "100"),
    )
    @Parameter(
        name = PAYMENT_PCT,
        `in` = ParameterIn.QUERY,
        schema = Schema(type = "integer", minimum = "0", maximum = "200", defaultValue = "100"),
    )
    fun projection(request: HttpServletRequest): CashFlowProjectionResponse {
        val params = params(request, setOf(GRAIN, HISTORY, COLLECTION_PCT, PAYMENT_PCT))
        return projection.projection(
            grain(params),
            int(params, HISTORY, 0, MAX_HISTORY) ?: DEFAULT_HISTORY,
            int(params, COLLECTION_PCT, 0, MAX_PCT) ?: HUNDRED,
            int(params, PAYMENT_PCT, 0, MAX_PCT) ?: HUNDRED,
        )
    }

    @RequiresPermission(RepCodes.CASH_FLOW_PLAN_READ)
    @GetMapping("/cash-flow-projection/items")
    @Operation(operationId = "getCashFlowProjectionItems", summary = "UC-REP-028: The flows behind a figure of the projection")
    @Parameter(name = GRAIN, `in` = ParameterIn.QUERY, schema = Schema(implementation = ProjectionGrain::class, defaultValue = "WEEK"))
    @Parameter(name = PERIOD, `in` = ParameterIn.QUERY, required = true, schema = Schema(type = "integer", minimum = "0", maximum = "12"))
    @Parameter(
        name = RUBRO,
        `in` = ParameterIn.QUERY,
        description = "A rubro's id, or `NONE` for \"Sin clasificar\"; absent for every rubro",
        schema = Schema(type = "string"),
    )
    @Parameter(name = DIRECTION, `in` = ParameterIn.QUERY, schema = Schema(implementation = CashFlowDirection::class))
    fun items(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ProjectionItemsResponse {
        val params = params(request, setOf(GRAIN, PERIOD, RUBRO, DIRECTION))
        val grain = grain(params)
        val period = int(params, PERIOD, 0, grain.periods - 1) ?: throw invalid(PERIOD)
        val rubroText = params[RUBRO]
        val unclassified = rubroText == NONE
        val rubro = if (rubroText == null || unclassified) null else JsonBody.parseUuid(rubroText) ?: throw invalid(RUBRO)
        val direction = params[DIRECTION]?.let { v -> CashFlowDirection.entries.firstOrNull { it.name == v } ?: throw invalid(DIRECTION) }
        return projection.items(grain, period, rubro, unclassified, direction, session)
    }

    private fun params(
        request: HttpServletRequest,
        accepted: Set<String>,
    ): Map<String, String> {
        request.parameterMap.keys
            .filter { it !in accepted }
            .minOrNull()
            ?.let { throw invalid(it) }
        return request.parameterMap.mapValues { (name, values) -> values.singleOrNull() ?: throw invalid(name) }
    }

    private fun grain(params: Map<String, String>): ProjectionGrain =
        params[GRAIN]?.let { v -> ProjectionGrain.entries.firstOrNull { it.name == v } ?: throw invalid(GRAIN) } ?: ProjectionGrain.WEEK

    private fun int(
        params: Map<String, String>,
        name: String,
        min: Int,
        max: Int,
    ): Int? = params[name]?.let { v -> v.toIntOrNull()?.takeIf { it in min..max && v == it.toString() } ?: throw invalid(name) }

    private fun single(
        list: ListRequest,
        name: String,
    ): String? =
        list.filter(name).let {
            if (it.size > 1) throw invalid(name)
            it.firstOrNull()
        }

    private fun date(
        list: ListRequest,
        name: String,
    ): LocalDate? =
        single(list, name)?.let {
            if (!DATE_FORMAT.matches(it)) throw invalid(name)
            val parsed = runCatching { LocalDate.parse(it) }.getOrNull() ?: throw invalid(name)
            if (parsed.isBefore(FIRST_DATE)) throw invalid(name)
            parsed
        }

    private fun today(): LocalDate = LocalDate.now(clock.withZone(ZoneId.of("America/Guatemala")))

    private fun invalid(param: String) = ApiException(GenericErrorCode.QUERY_PARAM_INVALID, mapOf("param" to param))

    private companion object {
        const val DATE = "date"
        const val FROM = "from"
        const val TO = "to"
        const val KIND = "kind"
        const val BANK = "bankAccountId"
        const val STATUS = "status"
        const val GRAIN = "grain"
        const val HISTORY = "history"
        const val COLLECTION_PCT = "collectionPct"
        const val PAYMENT_PCT = "paymentPct"
        const val PERIOD = "period"
        const val RUBRO = "rubroId"
        const val DIRECTION = "direction"
        const val NONE = "NONE"
        const val MAX_HISTORY = 12
        const val DEFAULT_HISTORY = 6
        const val MAX_PCT = 200
        const val HUNDRED = 100
        val FIRST_DATE: LocalDate = LocalDate.of(2026, 1, 1)
        val DATE_FORMAT = Regex("\\d{4}-\\d{2}-\\d{2}")
    }
}
