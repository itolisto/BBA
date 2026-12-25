package com.bbacore.reporting.rep

import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.reporting.fin.CashFlowService
import com.bbacore.reporting.fin.FinData
import com.bbacore.treasury.api.CashAccounts
import com.bbacore.treasury.api.CashFlowActivity
import com.bbacore.treasury.api.CashFlowDirection
import com.bbacore.treasury.api.CashFlowDocumentType
import com.bbacore.treasury.api.CashFlowMap
import com.bbacore.treasury.api.CashFlowPlans
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.UUID

/** UC-REP-027: the projection's grain (BR-TRE-024). */
internal enum class ProjectionGrain(
    val periods: Int,
) {
    WEEK(13),
    MONTH(12),
}

/** BR-TRE-023's light. */
internal enum class ReserveLight { VERDE, AMARILLO, ROJO }

/** The source of a projected flow (BR-TRE-024), each shown with its own read code. */
internal enum class ProjectionSource(
    val readCode: String,
) {
    SALE(RepCodes.SALE_READ),
    SUPPLIER_INVOICE(RepCodes.SUPPLIER_INVOICE_READ),
    ISR_WITHHOLDING(RepCodes.PAYMENT_READ),
    SAT_PAYMENT(RepCodes.PAYMENT_READ),
    ADVANCE(RepCodes.ADVANCE_READ),
    COMMITMENT(RepCodes.CASH_FLOW_PLAN_READ),
}

@Schema(description = "UC-REP-027: a month before the current one, from the cash-flow statement (UC-FIN-011)")
internal data class ProjectionHistoryMonth(
    val year: Int,
    val month: Int,
    val inflow: Long,
    val outflow: Long,
    val net: Long,
    val closing: Long,
)

@Schema(description = "UC-REP-027: a projected period, its flows after the scenario's percentages")
internal data class ProjectionPeriod(
    val index: Int,
    val from: LocalDate,
    val to: LocalDate,
    val inflow: Long,
    val outflow: Long,
    val net: Long,
    val closing: Long,
)

@Schema(description = "UC-REP-027: a rubro's projected inflows and outflows by period; `rubro` null is \"Sin clasificar\"")
internal data class ProjectionRubroRow(
    val rubro: ProjectionRubro?,
    val inflows: List<Long>,
    val outflows: List<Long>,
)

internal data class ProjectionRubro(
    val id: UUID,
    val code: String,
    val name: String,
    val activity: CashFlowActivity,
)

internal data class CashFlowProjectionResponse(
    val asOf: LocalDate,
    val grain: ProjectionGrain,
    val collectionPct: Int,
    val paymentPct: Int,
    val history: List<ProjectionHistoryMonth>,
    @field:Schema(description = "The cash at today: every posting account under 111, F-1 b") val openingCash: Long,
    val periods: List<ProjectionPeriod>,
    val rubros: List<ProjectionRubroRow>,
    @field:Schema(description = "What fell due before today, included in the first period: inflows and outflows before the scenario")
    val overdueInflow: Long,
    val overdueOutflow: Long,
    val minimumReserve: Long?,
    val lowestClosing: Long,
    val light: ReserveLight,
)

@Schema(description = "UC-REP-027: a flow behind a figure")
internal data class ProjectionItem(
    val source: ProjectionSource,
    val id: UUID,
    val number: String,
    val party: String?,
    val direction: CashFlowDirection,
    val amount: Long,
    val dueDate: LocalDate,
    val expectedDate: LocalDate,
    @field:Schema(description = "The moved date's version (UC-TRE-040), 0 when not moved; null for a source whose date does not move")
    val movedVersion: Long?,
    val overdue: Boolean,
    val period: Int,
    val rubroId: UUID?,
)

internal data class ProjectionItemsResponse(
    val items: List<ProjectionItem>,
    @field:Schema(description = "Rows of the cell the session may not read (their amounts are in the figures)") val hidden: Int,
    val truncated: Boolean,
)

/**
 * UC-REP-027: the cash flow, historical and projected (slice 14g, BR-TRE-024). Read only, nothing stored: the open items of the
 * modules below (read from their tables, as the boards do), treasury's planning through `treasury.api.CashFlowPlans`, the
 * classification through `treasury.api.CashFlowMap`, the cash through `treasury.api.CashAccounts`, and the months before through
 * the cash-flow statement itself, all in one snapshot.
 */
@Service
internal class CashFlowProjectionService(
    private val jdbc: JdbcClient,
    private val statement: CashFlowService,
    private val finData: FinData,
    private val cashAccounts: CashAccounts,
    private val flowMap: CashFlowMap,
    private val plans: CashFlowPlans,
    private val systemAccounts: SystemAccounts,
    private val clock: Clock,
) {
    /** A flow before its placement. */
    private class Flow(
        val source: ProjectionSource,
        val id: UUID,
        val number: String,
        val party: String?,
        val direction: CashFlowDirection,
        val amount: Long,
        val dueDate: LocalDate,
        val expectedDate: LocalDate,
        val movedVersion: Long?,
        val rubroId: UUID?,
    )

    private class Horizon(
        val today: LocalDate,
        val grain: ProjectionGrain,
    ) {
        val start: LocalDate =
            if (grain == ProjectionGrain.WEEK) today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) else today.withDayOfMonth(1)

        fun from(index: Int): LocalDate =
            if (grain == ProjectionGrain.WEEK) start.plusWeeks(index.toLong()) else start.plusMonths(index.toLong())

        fun to(index: Int): LocalDate = from(index + 1).minusDays(1)

        val end: LocalDate get() = to(grain.periods - 1)

        /** The period of [date]; before today falls in the first (overdue), after the horizon is null. */
        fun periodOf(date: LocalDate): Int? {
            if (date.isAfter(end)) return null
            if (date.isBefore(start)) return 0
            return (0 until grain.periods).first { !date.isAfter(to(it)) }
        }
    }

    /** UC-REP-027. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun projection(
        grain: ProjectionGrain,
        history: Int,
        collectionPct: Int,
        paymentPct: Int,
    ): CashFlowProjectionResponse {
        val today = today()
        val horizon = Horizon(today, grain)
        val flows = flows(horizon)
        val rubros = flowMap.rubros().associateBy { it.id }
        val opening = openingCash(today)

        // Cells by rubro and period, then the scenario applied to each cell (half up, BR-TRE-024).
        val rubroIds = (flows.map { it.rubroId }.distinct()).sortedWith(compareBy(nullsLast()) { id -> id?.let { rubros[it]?.code } })
        val rows =
            rubroIds.map { rubroId ->
                val inflows = LongArray(grain.periods)
                val outflows = LongArray(grain.periods)
                flows.filter { it.rubroId == rubroId }.forEach { flow ->
                    val period = checkNotNull(horizon.periodOf(flow.expectedDate))
                    if (flow.direction == CashFlowDirection.ENTRADA) inflows[period] += flow.amount else outflows[period] += flow.amount
                }
                ProjectionRubroRow(
                    rubroId?.let { id -> rubros[id]?.let { ProjectionRubro(it.id, it.code, it.name, it.activity) } },
                    inflows.map { scaled(it, collectionPct) },
                    outflows.map { scaled(it, paymentPct) },
                )
            }
        var closing = opening
        val periods =
            (0 until grain.periods).map { index ->
                val inflow = rows.sumOf { it.inflows[index] }
                val outflow = rows.sumOf { it.outflows[index] }
                closing += inflow - outflow
                ProjectionPeriod(index, horizon.from(index), horizon.to(index), inflow, outflow, inflow - outflow, closing)
            }
        val lowest = minOf(opening, periods.minOf { it.closing })
        val reserve = plans.minimumReserve()
        val light =
            when {
                lowest < 0 -> ReserveLight.ROJO
                reserve != null && lowest < reserve -> ReserveLight.AMARILLO
                else -> ReserveLight.VERDE
            }
        val overdue = flows.filter { it.expectedDate.isBefore(today) }
        return CashFlowProjectionResponse(
            asOf = today,
            grain = grain,
            collectionPct = collectionPct,
            paymentPct = paymentPct,
            history = history(today, history),
            openingCash = opening,
            periods = periods,
            rubros = rows,
            overdueInflow = overdue.filter { it.direction == CashFlowDirection.ENTRADA }.sumOf { it.amount },
            overdueOutflow = overdue.filter { it.direction == CashFlowDirection.SALIDA }.sumOf { it.amount },
            minimumReserve = reserve,
            lowestClosing = lowest,
            light = light,
        )
    }

    /** UC-REP-028: the flows of one cell (a period, and a rubro or "Sin clasificar", and optionally a direction), each gated. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun items(
        grain: ProjectionGrain,
        period: Int,
        rubroId: UUID?,
        unclassified: Boolean,
        direction: CashFlowDirection?,
        session: CurrentSession,
    ): ProjectionItemsResponse {
        val horizon = Horizon(today(), grain)
        val cell =
            flows(horizon).filter { flow ->
                horizon.periodOf(flow.expectedDate) == period &&
                    (if (unclassified) flow.rubroId == null else rubroId == null || flow.rubroId == rubroId) &&
                    (direction == null || flow.direction == direction)
            }
        val visible = cell.filter { it.source.readCode in session.permissions }
        val sorted = visible.sortedWith(compareBy<Flow>({ it.expectedDate }, { it.source }, { it.number }, { it.id }))
        return ProjectionItemsResponse(
            items =
                sorted.take(MAX_ITEMS).map {
                    ProjectionItem(
                        it.source,
                        it.id,
                        it.number,
                        it.party,
                        it.direction,
                        it.amount,
                        it.dueDate,
                        it.expectedDate,
                        it.movedVersion,
                        it.expectedDate.isBefore(horizon.today),
                        period,
                        it.rubroId,
                    )
                },
            hidden = cell.size - visible.size,
            truncated = sorted.size > MAX_ITEMS,
        )
    }

    /** Every flow of the horizon, the overdue included; none after it. Classified by its counterpart account (BR-TRE-017). */
    private fun flows(horizon: Horizon): List<Flow> {
        val tenant = TenantContext.require()
        val effective = flowMap.effectiveRubros()
        val moved = plans.movedDates().associateBy { it.documentType to it.documentId }
        val flows = mutableListOf<Flow>()

        fun place(
            source: ProjectionSource,
            type: CashFlowDocumentType?,
            id: UUID,
            number: String,
            party: String?,
            direction: CashFlowDirection,
            amount: Long,
            due: LocalDate,
            rubroId: UUID?,
        ) {
            val move = type?.let { moved[it to id] }
            val expected = move?.expectedDate ?: due
            if (horizon.periodOf(expected) == null) return
            flows +=
                Flow(source, id, number, party, direction, amount, due, expected, if (type != null) move?.version ?: 0 else null, rubroId)
        }

        // Credit sales' open balance at today (BR-SAL-021, the aging's formula): an inflow on the receivable account's rubro.
        jdbc
            .sql(OPEN_SALES_SQL)
            .param("tenant", tenant)
            .param("today", horizon.today)
            .query { rs, _ ->
                if (rs.getLong("open") <= 0) return@query
                place(
                    ProjectionSource.SALE,
                    CashFlowDocumentType.SALE,
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    rs.getString("party"),
                    CashFlowDirection.ENTRADA,
                    rs.getLong("open"),
                    rs.getObject("due_date", LocalDate::class.java),
                    effective[rs.getObject("account_id", UUID::class.java)],
                )
            }.list()
        // Supplier invoices' open payable at today (BR-PAY-007, BR-PAY-032): an outflow on its supplier's payables account.
        jdbc
            .sql(OPEN_INVOICES_SQL)
            .param("tenant", tenant)
            .param("today", horizon.today)
            .param("local", systemAccounts.accountFor(SUPPLIERS_ROLE))
            .param("foreign", systemAccounts.accountFor(SUPPLIERS_FOREIGN_ROLE))
            .query { rs, _ ->
                if (rs.getLong("open") <= 0) return@query
                place(
                    ProjectionSource.SUPPLIER_INVOICE,
                    CashFlowDocumentType.SUPPLIER_INVOICE,
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    rs.getString("party"),
                    CashFlowDirection.SALIDA,
                    rs.getLong("open"),
                    rs.getObject("due_date", LocalDate::class.java),
                    rs.getObject("account_id", UUID::class.java)?.let { effective[it] },
                )
            }.list()
        // The ISR withheld and still owed to SAT (BR-TAX-025): its payment to SAT counted only through it.
        jdbc
            .sql(WITHHOLDINGS_SQL)
            .param("tenant", tenant)
            .param("end", horizon.end)
            .query { rs, _ ->
                place(
                    ProjectionSource.ISR_WITHHOLDING,
                    null,
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    "SAT",
                    CashFlowDirection.SALIDA,
                    rs.getLong("amount"),
                    rs.getObject("due_date", LocalDate::class.java),
                    effective[rs.getObject("account_id", UUID::class.java)],
                )
            }.list()
        // A payment to SAT of another tax awaiting approval, on its payment date and its line's account.
        jdbc
            .sql(TAX_PAYMENTS_SQL)
            .param("tenant", tenant)
            .param("end", horizon.end)
            .query { rs, _ ->
                place(
                    ProjectionSource.SAT_PAYMENT,
                    null,
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    "SAT",
                    CashFlowDirection.SALIDA,
                    rs.getLong("total"),
                    rs.getObject("payment_date", LocalDate::class.java),
                    effective[rs.getObject("account_id", UUID::class.java)],
                )
            }.list()
        // An advance awaiting its payment, on its date and the role ADVANCES' account.
        val advances = systemAccounts.accountFor(ADVANCES_ROLE)?.let { effective[it] }
        jdbc
            .sql(ADVANCES_SQL)
            .param("tenant", tenant)
            .param("end", horizon.end)
            .query { rs, _ ->
                place(
                    ProjectionSource.ADVANCE,
                    null,
                    rs.getObject("id", UUID::class.java),
                    rs.getString("number"),
                    rs.getString("party"),
                    CashFlowDirection.SALIDA,
                    rs.getLong("amount"),
                    rs.getObject("advance_date", LocalDate::class.java),
                    advances,
                )
            }.list()
        // The planned commitments (BR-TRE-021).
        plans.planned(horizon.end).forEach {
            place(
                ProjectionSource.COMMITMENT,
                null,
                it.id,
                it.description,
                it.counterparty,
                it.direction,
                it.amount,
                it.expectedDate,
                it.rubroId,
            )
        }
        return flows
    }

    private fun openingCash(today: LocalDate): Long {
        val ids = cashAccounts.all().map { it.id }.toSet()
        if (ids.isEmpty()) return 0
        return finData
            .balancesAt(today)
            .filter { it.account.id in ids }
            .sumOf { (it.priorYears + it.yearBefore + it.range).net }
    }

    /** The [count] months before today's, from the cash-flow statement (UC-FIN-011), one call per year they span. */
    private fun history(
        today: LocalDate,
        count: Int,
    ): List<ProjectionHistoryMonth> {
        if (count == 0) return emptyList()
        val first = YearMonth.from(today).minusMonths(count.toLong())
        val last = YearMonth.from(today).minusMonths(1)
        return (first.year..last.year)
            .filter { it >= FIRST_YEAR }
            .flatMap { year ->
                val from = if (year == first.year) first.monthValue else 1
                val to = if (year == last.year) last.monthValue else 12
                statement.statement(year, from, to).months.map { month ->
                    val inflow =
                        month.activities.sumOf { it.inflow } + month.unclassified.inflow + month.openingEntries.inflow
                    val outflow =
                        month.activities.sumOf { it.outflow } + month.unclassified.outflow + month.openingEntries.outflow
                    ProjectionHistoryMonth(year, month.month, inflow, outflow, month.netChange, month.closing)
                }
            }
    }

    private fun today(): LocalDate = LocalDate.now(clock.withZone(GUATEMALA))

    private fun scaled(
        amount: Long,
        pct: Int,
    ): Long =
        if (pct == HUNDRED) {
            amount
        } else {
            val product = BigDecimal.valueOf(amount).multiply(BigDecimal.valueOf(pct.toLong()))
            product.divide(BigDecimal.valueOf(HUNDRED.toLong()), 0, RoundingMode.HALF_UP).toLong()
        }

    internal companion object {
        private val GUATEMALA: ZoneId = ZoneId.of("America/Guatemala")
        private const val HUNDRED = 100
        private const val FIRST_YEAR = 2026
        private const val ADVANCES_ROLE = "ADVANCES"

        // An invoice's payables account for its rubro: the supplier's own, else its origin's role (BR-SUP-010), as UC-PAY-003
        // posts it; read from the supplier now, not from each entry's lines (one probe per open invoice cost 26 ms at 13 000).
        private const val SUPPLIERS_ROLE = "SUPPLIERS"
        private const val SUPPLIERS_FOREIGN_ROLE = "SUPPLIERS_FOREIGN"
        const val MAX_ITEMS = 500

        /**
         * The receivables aging's open sales at today (BR-SAL-021 at `asOf` today, by sale, so no later void or return applies): the
         * live credit sales (`sale_credit_customer_idx`), and the voided ones that owe again (their total counts 0, BR-SAL-050),
         * less what the company's live receipts apply to them, summed once per sale in one pass, not a sublink per sale: costed per row, the sublinks crossed `jit_above_cost` at 6 000 credit sales and JIT took
         * half the read (`CashFlowProjectionPlanTest`, as `fin.SalesBook`'s summary). Only the open ones are answered.
         */
        const val OPEN_SALES_SQL =
            "WITH collected AS (SELECT y.sale_id, sum(y.amount) AS amount FROM (" +
                "SELECT x.sale_id, x.amount FROM receipt_application x " +
                "JOIN receipt r ON r.tenant_id = x.tenant_id AND r.id = x.receipt_id " +
                "WHERE x.tenant_id = :tenant AND x.sale_id IS NOT NULL AND r.status IN ('CONTABILIZADO', 'DEVUELTO') " +
                "AND NOT EXISTS (SELECT 1 FROM receipt_return t WHERE t.tenant_id = r.tenant_id AND t.receipt_id = r.id " +
                "AND t.status = 'REGISTRADA') " +
                // Slice 15c (BR-SAL-036): the posted abonos applied to a sale count as collected.
                "UNION ALL SELECT a.sale_id, a.amount FROM customer_note_application a " +
                "JOIN customer_note n ON n.tenant_id = a.tenant_id AND n.id = a.note_id " +
                "WHERE a.tenant_id = :tenant AND a.sale_id IS NOT NULL AND n.status = 'CONTABILIZADA' " +
                // Slice 15d (BR-SAL-040): the authorised credit notes refunded to the balance count as collected too.
                "UNION ALL SELECT t.sale_id, t.total FROM sale_note t WHERE t.tenant_id = :tenant AND t.status = 'AUTORIZADA' " +
                "AND t.type = 'NCV' AND t.refund_form = 'SALDO' " +
                // BR-SAL-050: what was moved to the payable is owed again on the sale.
                "UNION ALL SELECT m.sale_id, -m.amount FROM customer_refund_movement m WHERE m.tenant_id = :tenant " +
                "AND m.kind IN ('NOTA', 'NOTA_ANULADA', 'TRASLADO')) y GROUP BY y.sale_id) " +
                "SELECT s.id, s.number, s.receiver_name AS party, s.due_date, s.debit_account_id AS account_id, " +
                "CASE WHEN s.status = 'EMITIDA' THEN s.total ELSE 0 END - coalesce(c.amount, 0) AS open " +
                "FROM sale s LEFT JOIN collected c ON c.sale_id = s.id " +
                "WHERE s.tenant_id = :tenant AND s.condition = 'CREDITO' AND (s.status = 'EMITIDA' OR s.fel_status = 'ANULADO') " +
                "AND s.sale_date <= :today AND CASE WHEN s.status = 'EMITIDA' THEN s.total ELSE 0 END > coalesce(c.amount, 0) " +
                "ORDER BY s.id"

        /**
         * The payables aging's open invoices at today (BR-PAY-007, BR-PAY-032 at `asOf` today, by invoice): the posted invoices
         * (a scan of the company's invoices at volume) less their live payments, summed once per invoice in one pass (as [OPEN_SALES_SQL]); the
         * payables account the supplier's own, else its origin's role (BR-SUP-010). Only the open ones are answered.
         */
        const val OPEN_INVOICES_SQL =
            "WITH paid AS (SELECT l.invoice_id, sum(l.amount) AS amount FROM supplier_payment_line l " +
                "JOIN supplier_payment p ON p.tenant_id = l.tenant_id AND p.id = l.payment_id " +
                "WHERE l.tenant_id = :tenant AND l.invoice_id IS NOT NULL AND p.status = 'CONTABILIZADO' GROUP BY l.invoice_id) " +
                "SELECT i.id, i.number, sp.legal_name AS party, i.due_date, " +
                "coalesce(sp.payables_account_id, CASE sp.origin WHEN 'EXTERIOR' THEN CAST(:foreign AS uuid) " +
                "ELSE CAST(:local AS uuid) END) AS account_id, " +
                "i.total - i.advance_applied - i.credit_applied - coalesce(p.amount, 0) AS open " +
                "FROM supplier_invoice i JOIN supplier sp ON sp.tenant_id = i.tenant_id AND sp.id = i.supplier_id " +
                "LEFT JOIN paid p ON p.invoice_id = i.id " +
                "WHERE i.tenant_id = :tenant AND i.status = 'CONTABILIZADA' AND i.posted_at IS NOT NULL AND i.invoice_date <= :today " +
                "AND i.total - i.advance_applied - i.credit_applied > coalesce(p.amount, 0) ORDER BY i.id"

        /** The withholdings still owed to SAT, by `isr_withholding_due_idx`; numbered by their source's. */
        const val WITHHOLDINGS_SQL =
            "SELECT w.id, coalesce(sp.number, si.number) AS number, w.due_date, w.account_id, w.amount FROM isr_withholding w " +
                "LEFT JOIN supplier_payment sp ON w.source_type = 'SUPPLIER_PAYMENT' AND sp.tenant_id = w.tenant_id " +
                "AND sp.id = w.source_id " +
                "LEFT JOIN supplier_invoice si ON w.source_type = 'SUPPLIER_INVOICE' AND si.tenant_id = w.tenant_id " +
                "AND si.id = w.source_id " +
                "WHERE w.tenant_id = :tenant AND w.status IN ('PENDIENTE_SAT', 'EN_PAGO_SAT') AND w.due_date <= :end ORDER BY w.id"

        const val TAX_PAYMENTS_SQL =
            "SELECT p.id, p.number, p.payment_date, p.total, l.account_id FROM sat_payment p " +
                "JOIN sat_payment_line l ON l.tenant_id = p.tenant_id AND l.payment_id = p.id AND l.line_kind = 'IMPUESTO' " +
                "WHERE p.tenant_id = :tenant AND p.kind = 'IMPUESTO' AND p.status = 'PENDIENTE_APROBACION' AND p.payment_date <= :end " +
                "ORDER BY p.id"

        const val ADVANCES_SQL =
            "SELECT a.id, a.number, sp.legal_name AS party, a.advance_date, a.amount FROM advance a " +
                "LEFT JOIN supplier sp ON sp.tenant_id = a.tenant_id AND sp.id = a.supplier_id " +
                "WHERE a.tenant_id = :tenant AND a.status = 'PENDIENTE_PAGO' AND a.advance_date <= :end ORDER BY a.id"
    }
}
