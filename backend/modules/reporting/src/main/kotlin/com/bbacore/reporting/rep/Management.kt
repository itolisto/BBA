package com.bbacore.reporting.rep

import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.api.PayablesTotal
import com.bbacore.reporting.fin.RepPermissions
import com.bbacore.sales.api.ReceivablesTotal
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate

@Schema(description = "UC-REP-009: \"Gerencia\" over a board's range; a part the session may not read is null (BR-REP-008)")
internal data class ManagementResponse(
    val year: Int,
    val month: Int?,
    val from: LocalDate,
    @field:Schema(description = "The range's end, cut at today") val to: LocalDate,
    @field:Schema(description = "True while BR-FIN-004 and BR-REP-006 are Draft") val preliminary: Boolean,
    @field:Schema(
        description = "True when the range ends before today and the payables, which the session reads at today, are null at its end",
    )
    val todayOnly: Boolean,
    @field:Schema(description = "UC-FIN-005's groups 11, 113 and 21 at the range's end, with the two ratios and their levels")
    val liquidity: LiquidityTile?,
    val cashAndBanks: CashAndBanksTile?,
    val results: BoardResults?,
    val byLine: ByLineTable?,
    val position: PositionTile?,
    val receivables: BalanceTile?,
    val payables: BalanceTile?,
)

/** UC-REP-009 (BR-REP-013, BR-REP-024, BR-REP-006..008): one snapshot; a part the session may not read is not computed. */
@Service
internal class ManagementService(
    private val figures: BoardFigures,
    private val matrix: BusinessLineMatrixService,
    private val receivables: ReceivablesTotal,
    private val payables: PayablesTotal,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun management(
        range: BoardRange,
        today: LocalDate,
        session: CurrentSession,
    ): ManagementResponse {
        val atToday = range.to == today
        val around = figures.around(range)
        return ManagementResponse(
            year = range.year,
            month = range.month,
            from = range.from,
            to = range.to,
            preliminary = DashboardService.PRELIMINARY,
            todayOnly = !atToday && session.may(Part.PAYABLES) && !session.may(Part.PAYABLES_AGING),
            liquidity = if (session.may(Part.LIQUIDITY)) figures.liquidity(around) else null,
            cashAndBanks = if (session.may(Part.CASH_AND_BANKS)) figures.cashAndBanks(around) else null,
            results = if (session.may(Part.RESULTS)) figures.results(around) else null,
            byLine = if (session.may(Part.BY_LINE)) matrix.byLine(range) else null,
            position = if (session.may(Part.POSITION)) figures.position(around) else null,
            receivables =
                if (session.may(Part.RECEIVABLES)) {
                    receivables.at(range.to, today).let { BalanceTile(it.amount, FigureSource.valueOf(it.source.name)) }
                } else {
                    null
                },
            payables =
                if (session.may(if (atToday) Part.PAYABLES else Part.PAYABLES_AGING)) {
                    payables.at(range.to, today).let { BalanceTile(it.amount, FigureSource.valueOf(it.source.name)) }
                } else {
                    null
                },
        )
    }
}

/** UC-REP-009. */
@RestController
@Tag(name = "REP")
internal class ManagementController(
    private val managements: ManagementService,
    private val clock: Clock,
) {
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/api/v1/reports/management", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getManagement", summary = "UC-REP-009: Gerencia")
    @Parameter(name = RepQuery.YEAR, `in` = ParameterIn.QUERY, description = BOARD_YEAR_DOC, schema = Schema(type = "integer"))
    @Parameter(name = RepQuery.MONTH, `in` = ParameterIn.QUERY, description = BOARD_MONTH_DOC, schema = Schema(type = "integer"))
    fun management(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ManagementResponse {
        val today = BusinessDate.today(clock)
        return managements.management(RepQuery(request, RepQuery.YEAR, RepQuery.MONTH).boardRange(today), today, session)
    }
}
