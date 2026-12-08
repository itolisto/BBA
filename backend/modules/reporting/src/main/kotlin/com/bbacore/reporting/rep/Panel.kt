package com.bbacore.reporting.rep

import com.bbacore.audit.api.AuditCounts
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.reporting.fin.InventoryBookService
import com.bbacore.reporting.fin.RepPermissions
import com.bbacore.sales.api.ReceivablesTotal
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.enums.ParameterIn
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate

@Schema(description = "One month of \"Evolución de la operación\": UC-REP-007's month, in cents")
internal data class PanelMonth(
    @field:Schema(description = "YYYY-MM") val month: String,
    val from: LocalDate,
    @field:Schema(description = "The month's last day, or the range's end") val to: LocalDate,
    val netSales: Long,
    val grossProfit: Long,
    val operatingResult: Long,
)

@Schema(description = "UC-REP-008 \"Control operativo\" (BR-REP-012): each count null, never 0, without its own code")
internal data class PanelControl(
    @field:Schema(description = "Journal entries dated in the range, any type and status (journal.read)") val entries: Long?,
    @field:Schema(description = "Sales EMITIDA dated in the range (sale.read)") val invoices: Long?,
    @field:Schema(description = "At today: products low on their total across branches, with a stock record (stock.read)")
    val stockAlerts: Long?,
    @field:Schema(description = "Audit events CRITICAL on a Guatemala day of the range (audit.read)") val criticalEvents: Long?,
)

@Schema(description = "UC-REP-008: \"Panel de control\" over a board's range; a part the session may not read is null (BR-REP-008)")
internal data class PanelResponse(
    val year: Int,
    val month: Int?,
    val from: LocalDate,
    @field:Schema(description = "The range's end, cut at today") val to: LocalDate,
    @field:Schema(description = "True while BR-FIN-004 and BR-REP-006 are Draft") val preliminary: Boolean,
    @field:Schema(description = "Cents, NET_SALES over the range") val netSales: Long,
    val receivables: BalanceTile?,
    val inventory: InventoryTile?,
    val cashAndBanks: CashAndBanksTile?,
    val byLine: ByLineTable?,
    @field:Schema(description = "January to the range's end, or the month chosen") val months: List<PanelMonth>,
    val control: PanelControl,
)

/** UC-REP-008 (BR-REP-012, BR-REP-024, BR-REP-008): one snapshot; a part the session may not read is not computed. */
@Service
internal class PanelService(
    private val figures: BoardFigures,
    private val matrix: BusinessLineMatrixService,
    private val monthly: MonthlyResultsService,
    private val receivables: ReceivablesTotal,
    private val inventoryBook: InventoryBookService,
    private val auditCounts: AuditCounts,
    private val jdbc: JdbcClient,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun panel(
        range: BoardRange,
        today: LocalDate,
        session: CurrentSession,
    ): PanelResponse {
        val atToday = range.to == today
        val around = figures.around(range)
        val results = figures.results(around)
        // A month chosen is the range itself: its results are UC-REP-007's month (both UC-FIN-004's cut of the same range), so the
        // year's months are read only for the whole year (about 50 ms saved at volume, slice 18b's plan).
        val months =
            if (range.month == null) {
                // The Panel shows no budget: its months are read without one (BR-REP-021 is the board's and UC-REP-007's).
                monthly.monthlyResults(range.to, today, withBudget = false).months.map {
                    PanelMonth(it.month, it.from, it.to, it.netSales, it.grossProfit, it.operatingResult)
                }
            } else {
                listOf(PanelMonth(monthOf(range), range.from, range.to, results.netSales, results.grossProfit, results.operatingResult))
            }
        return PanelResponse(
            year = range.year,
            month = range.month,
            from = range.from,
            to = range.to,
            preliminary = DashboardService.PRELIMINARY,
            netSales = results.netSales,
            receivables =
                if (session.may(Part.RECEIVABLES)) {
                    receivables.at(range.to, today).let { BalanceTile(it.amount, FigureSource.valueOf(it.source.name)) }
                } else {
                    null
                },
            inventory =
                if (session.may(if (atToday) Part.INVENTORY else Part.INVENTORY_AT_DATE)) {
                    InventoryTile(if (atToday) count(DashboardService.STOCK_VALUE_SQL) else inventoryBook.totalValue(range.to))
                } else {
                    null
                },
            cashAndBanks = if (session.may(Part.CASH_AND_BANKS)) figures.cashAndBanks(around) else null,
            byLine = if (session.may(Part.BY_LINE)) matrix.byLine(range) else null,
            months = months,
            control =
                PanelControl(
                    entries = if (session.may(Part.PANEL_ENTRIES)) count(ENTRIES_SQL, range) else null,
                    invoices = if (session.may(Part.PANEL_INVOICES)) count(INVOICES_SQL, range) else null,
                    stockAlerts = if (session.may(Part.PANEL_STOCK_ALERTS)) count(STOCK_ALERTS_SQL) else null,
                    criticalEvents = if (session.may(Part.PANEL_CRITICAL_EVENTS)) auditCounts.critical(range.from, range.to) else null,
                ),
        )
    }

    private fun monthOf(range: BoardRange): String = range.from.toString().substring(0, MONTH_LENGTH)

    private fun count(
        sql: String,
        range: BoardRange? = null,
    ): Long =
        jdbc
            .sql(sql)
            .param("tenant", TenantContext.require())
            .let { if (range == null) it else it.param("from", range.from).param("to", range.to) }
            .query(Long::class.java)
            .single()

    internal companion object {
        private const val MONTH_LENGTH = 7

        /** `journal_entry_register_idx (tenant_id, entry_date DESC, number DESC)`: every entry of the range, any type and status. */
        const val ENTRIES_SQL = "SELECT count(*) FROM journal_entry WHERE tenant_id = :tenant AND entry_date BETWEEN :from AND :to"

        /** `sale_date_idx (tenant_id, sale_date, number, id)`: the sales issued and not voided, whatever their FEL state. */
        const val INVOICES_SQL =
            "SELECT count(*) FROM sale WHERE tenant_id = :tenant AND sale_date BETWEEN :from AND :to AND status = 'EMITIDA'"

        /**
         * BR-REP-012 and BR-INV-004 as revised: the active products of kind PRODUCTO with a minimum above 0 and a stock record
         * whose quantity summed over every branch is at or below it, at today (an inactive product is no alert, user 2026-12-08).
         * The join reads the stock records of those products, as UC-REP-004's per-branch count reads them.
         */
        const val STOCK_ALERTS_SQL =
            "SELECT count(*) FROM (SELECT p.id FROM product p " +
                "JOIN stock_balance b ON b.tenant_id = p.tenant_id AND b.product_id = p.id " +
                "WHERE p.tenant_id = :tenant AND p.kind = 'PRODUCTO' AND p.active AND p.minimum > 0 " +
                "GROUP BY p.id, p.minimum HAVING sum(b.quantity) <= p.minimum) low"
    }
}

/** UC-REP-008. */
@RestController
@Tag(name = "REP")
internal class PanelController(
    private val panels: PanelService,
    private val clock: Clock,
) {
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/api/v1/reports/panel", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getPanel", summary = "UC-REP-008: Panel de control")
    @Parameter(name = RepQuery.YEAR, `in` = ParameterIn.QUERY, description = BOARD_YEAR_DOC, schema = Schema(type = "integer"))
    @Parameter(name = RepQuery.MONTH, `in` = ParameterIn.QUERY, description = BOARD_MONTH_DOC, schema = Schema(type = "integer"))
    fun panel(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): PanelResponse {
        val today = BusinessDate.today(clock)
        return panels.panel(RepQuery(request, RepQuery.YEAR, RepQuery.MONTH).boardRange(today), today, session)
    }
}
