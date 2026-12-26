package com.bbacore.reporting.rep

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.SubjectType
import com.bbacore.integrations.api.ReceivedDteAlerts
import com.bbacore.ledger.api.CheckSeverity
import com.bbacore.ledger.api.PeriodCloseChecks
import com.bbacore.ledger.api.PeriodRef
import com.bbacore.platform.api.persistence.instant
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.security.RequiresPermission
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.reporting.fin.RepPermissions
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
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
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

internal enum class PeriodState { FUTURE, OPEN, CLOSED }

@Schema(description = "A period of the year and what holds its close now (BR-PER-005, BR-PER-008)")
internal data class ControlPeriod(
    val month: Int,
    val status: PeriodState,
    val closedAt: Instant?,
    @field:Schema(description = "Closed by the system with blocking checks failing (slice 13b's forced close)")
    val closedWithPending: Boolean,
    @field:Schema(description = "Closed by the system (slice 13b)") val forced: Boolean,
    @field:Schema(description = "Until when an approved reopening keeps the month open (BR-PER-009)") val reopenUntil: Instant?,
    @field:Schema(
        description =
            "The sum of the failing blocking checks' counts (UC-PER-003's PER_DOCUMENTS_PENDING); null for a FUTURE month and a " +
                "CLOSED one not closedWithPending",
    )
    val holds: Long?,
)

internal enum class CheckStatus { OK, DIFFERENCES, FAILED }

@Schema(description = "A run of the weekly check that completed: OK or DIFFERENCES, with its figures")
internal data class CompletedCheck(
    val ranAt: Instant,
    val status: CheckStatus,
    val rowsChecked: Long,
    val differences: Int,
)

@Schema(description = "The last run of the ledger's weekly check of the stored balances")
internal data class BalanceCheckSection(
    val ranAt: Instant,
    val status: CheckStatus,
    @field:Schema(description = "Null when FAILED") val rowsChecked: Long?,
    @field:Schema(description = "Null when FAILED") val differences: Int?,
    @field:Schema(description = "True when `ranAt` is more than eight days before now") val stale: Boolean,
    @field:Schema(
        description =
            "When `status` is FAILED, the last run that completed (OK or DIFFERENCES), so known differences stay shown; null when " +
                "none ever completed, and null when `status` is not FAILED",
    )
    val lastCompleted: CompletedCheck?,
)

@Schema(description = "The sales waiting on the certifier")
internal data class SalesSection(
    val felPending: Long,
    val felPendingOldest: LocalDate?,
    @field:Schema(description = "Rejected and dated on or after `since`") val felRejected: Long,
    val since: LocalDate,
    val voidPending: Long,
)

@Schema(description = "The cash sessions in review")
internal data class CashReviewsSection(
    val count: Long,
    val oldest: LocalDate?,
)

@Schema(description = "The bank statements still open")
internal data class BankStatementsSection(
    val open: Long,
    @field:Schema(description = "Those of a month before the current one") val openBefore: Long,
)

@Schema(description = "The received DTE batches with alerts imported on or after `since`")
internal data class DteBatchesSection(
    val batches: Int,
    val alerts: Long,
    val since: LocalDate,
)

@Schema(description = "A subject's open approval rounds, company-wide")
internal data class ApprovalRoundsRow(
    val subject: SubjectType,
    val open: Int,
    val oldestOpenedAt: Instant?,
)

@Schema(
    description =
        "UC-REP-006: the control centre at today. A section the session may not read is null (BR-REP-008); `balanceCheck` null is a " +
            "company whose check never ran; `approvalRounds` lists only the subjects the session may read",
)
internal data class ControlsResponse(
    val year: Int,
    val today: LocalDate,
    val periods: List<ControlPeriod>?,
    val balanceCheck: BalanceCheckSection?,
    val sales: SalesSection?,
    val cashReviews: CashReviewsSection?,
    val bankStatements: BankStatementsSection?,
    val dteBatches: DteBatchesSection?,
    val approvalRounds: List<ApprovalRoundsRow>,
)

/** UC-REP-006 (BR-REP-010, BR-REP-008): each section the session may read, in one snapshot; the counts are the company's. */
@Service
internal class ControlsService(
    private val periodChecks: List<PeriodCloseChecks>,
    private val approvals: Approvals,
    private val dteAlerts: ReceivedDteAlerts,
    private val pending: PendingService,
    private val jdbc: JdbcClient,
    private val clock: Clock,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun controls(session: CurrentSession): ControlsResponse {
        val today = BusinessDate.today(clock)
        val tenant = TenantContext.require()
        return ControlsResponse(
            year = today.year,
            today = today,
            periods = if (session.may(Part.PERIODS)) periods(today.year) else null,
            balanceCheck = if (session.may(Part.BALANCE_CHECK)) balanceCheck() else null,
            sales =
                if (session.may(Part.SALES)) {
                    pending
                        .saleCounts(
                            today,
                        ).let { SalesSection(it.felPending, it.felPendingOldest, it.felRejected, it.since, it.voidPending) }
                } else {
                    null
                },
            cashReviews =
                if (session.may(Part.CASH_REVIEWS)) {
                    jdbc
                        .sql(CASH_REVIEWS_SQL)
                        .param("tenant", tenant)
                        .query { rs, _ -> CashReviewsSection(rs.getLong(1), rs.getObject(2, LocalDate::class.java)) }
                        .single()
                } else {
                    null
                },
            bankStatements =
                if (session.may(Part.BANK_STATEMENTS)) {
                    jdbc
                        .sql(BANK_STATEMENTS_SQL)
                        .param("tenant", tenant)
                        .param("year", today.year)
                        .param("month", today.monthValue)
                        .query { rs, _ -> BankStatementsSection(rs.getLong(1), rs.getLong(2)) }
                        .single()
                } else {
                    null
                },
            dteBatches =
                if (session.may(Part.DTE_BATCHES)) {
                    dteAlerts.byBatch().let { w -> DteBatchesSection(w.batches.size, w.batches.sumOf { it.alerts.toLong() }, w.since) }
                } else {
                    null
                },
            approvalRounds = approvalRounds(session),
        )
    }

    /**
     * The year's periods in month order, each with what holds its close: the period close's own blocking checks (BR-PER-005,
     * BR-PER-008), asked with `lock = false`, for an open month and for one the system closed with pending items (c-71 a).
     */
    private fun periods(year: Int): List<ControlPeriod> =
        jdbc
            .sql(PERIODS_SQL)
            .param("tenant", TenantContext.require())
            .param("year", year)
            .query { rs, _ ->
                ControlPeriod(
                    month = rs.getInt("month"),
                    status = PeriodState.valueOf(rs.getString("status")),
                    closedAt = rs.instantOrNull("closed_at"),
                    closedWithPending = rs.getBoolean("closed_with_pending"),
                    forced = rs.getBoolean("forced"),
                    reopenUntil = rs.instantOrNull("reopen_until"),
                    holds = null,
                ) to rs.getObject("id", UUID::class.java)
            }.list()
            .map { (period, id) ->
                val held = period.status == PeriodState.OPEN || (period.status == PeriodState.CLOSED && period.closedWithPending)
                if (!held) return@map period
                val ref = PeriodRef(id, year, period.month)
                period.copy(
                    holds =
                        periodChecks
                            .flatMap { it.checks(ref, lock = false) }
                            .filter { it.severity == CheckSeverity.BLOCKING }
                            .sumOf { it.count },
                )
            }

    /**
     * The newest run; when it [CheckStatus.FAILED], also the newest run that completed (BR-REP-010: a failure does not hide the last
     * known differences, which no job repairs, until a completed run replaces them).
     */
    private fun balanceCheck(): BalanceCheckSection? {
        val tenant = TenantContext.require()
        val latest =
            jdbc
                .sql(BALANCE_CHECK_SQL)
                .param("tenant", tenant)
                .query { rs, _ ->
                    val ranAt = rs.instant("ran_at")
                    BalanceCheckSection(
                        ranAt = ranAt,
                        status = CheckStatus.valueOf(rs.getString("status")),
                        rowsChecked = rs.getLong("rows_checked").takeUnless { rs.wasNull() },
                        differences = rs.getInt("differences").takeUnless { rs.wasNull() },
                        stale = ranAt.isBefore(clock.instant().minus(STALE_AFTER)),
                        lastCompleted = null,
                    )
                }.optional()
                .orElse(null) ?: return null
        if (latest.status != CheckStatus.FAILED) return latest
        val completed =
            jdbc
                .sql(LAST_COMPLETED_CHECK_SQL)
                .param("tenant", tenant)
                .query { rs, _ ->
                    CompletedCheck(
                        ranAt = rs.instant("ran_at"),
                        status = CheckStatus.valueOf(rs.getString("status")),
                        rowsChecked = rs.getLong("rows_checked"),
                        differences = rs.getInt("differences"),
                    )
                }.optional()
                .orElse(null)
        return latest.copy(lastCompleted = completed)
    }

    /** The open rounds of each subject the session may read, company-wide (not cut by segregation), in [SUBJECTS]' order. */
    private fun approvalRounds(session: CurrentSession): List<ApprovalRoundsRow> {
        val subjects = SUBJECTS.filter { (_, part) -> session.may(part) }.map { it.first }
        if (subjects.isEmpty()) return emptyList()
        val open = approvals.open(subjects.toSet(), session.userId).groupBy { it.subject.type }
        return subjects.map { type ->
            val rounds = open[type].orEmpty()
            ApprovalRoundsRow(type, rounds.size, rounds.minOfOrNull { it.openedAt })
        }
    }

    internal companion object {
        /** BR-REP-010: a run older than this is stale (a week plus one day). */
        val STALE_AFTER: Duration = Duration.ofDays(8)

        /** UC-REP-006's order of the subjects, each with the code that reads its list. */
        val SUBJECTS: List<Pair<SubjectType, Part>> =
            listOf(
                SubjectType.SUPPLIER to Part.ROUNDS_SUPPLIER,
                SubjectType.CUSTOMER to Part.ROUNDS_CUSTOMER,
                SubjectType.PURCHASE_ORDER to Part.ROUNDS_PURCHASE_ORDER,
                SubjectType.PAYMENT to Part.ROUNDS_PAYMENT,
                SubjectType.SAT_PAYMENT to Part.ROUNDS_SAT_PAYMENT,
                SubjectType.CUSTOMER_REFUND to Part.ROUNDS_CUSTOMER_REFUND,
                SubjectType.SUPPLIER_REGULARISATION to Part.ROUNDS_SUPPLIER_REGULARISATION,
                SubjectType.EXPENSE_REPORT to Part.ROUNDS_EXPENSE_REPORT,
                SubjectType.STOCK_TRANSFER to Part.ROUNDS_STOCK_TRANSFER,
                SubjectType.BUDGET to Part.ROUNDS_BUDGET,
                SubjectType.BUDGET_SEGMENT to Part.ROUNDS_BUDGET_SEGMENT,
                SubjectType.STOCK_ADJUSTMENT to Part.ROUNDS_STOCK_ADJUSTMENT,
                SubjectType.PAYROLL to Part.ROUNDS_PAYROLL,
            )

        /** `accounting_period`'s unique `(tenant_id, year, month)`. */
        const val PERIODS_SQL =
            "SELECT id, month, status, closed_at, closed_with_pending, forced, reopen_until FROM accounting_period " +
                "WHERE tenant_id = :tenant AND year = :year ORDER BY month"

        /** `balance_check_run_latest_idx (tenant_id, ran_at DESC, id DESC)`. */
        const val BALANCE_CHECK_SQL =
            "SELECT ran_at, status, rows_checked, differences FROM balance_check_run WHERE tenant_id = :tenant " +
                "ORDER BY ran_at DESC, id DESC LIMIT 1"

        /**
         * The newest run that completed, read only when the newest one failed: the same index, walked back past the failed runs
         * (`balance_check_run_figures_ck`: a completed run carries both figures).
         */
        const val LAST_COMPLETED_CHECK_SQL =
            "SELECT ran_at, status, rows_checked, differences FROM balance_check_run WHERE tenant_id = :tenant AND status <> 'FAILED' " +
                "ORDER BY ran_at DESC, id DESC LIMIT 1"

        /** `cash_session_review_idx (tenant_id, close_date) WHERE status = 'EN_REVISION'`. */
        const val CASH_REVIEWS_SQL =
            "SELECT count(*), min(close_date) FROM cash_session WHERE tenant_id = :tenant AND status = 'EN_REVISION'"

        /** A tenant-led index of `bank_statement` (the planner took `bank_statement_month_uq`), the state checked on the row. */
        const val BANK_STATEMENTS_SQL =
            "SELECT count(*), count(*) FILTER (WHERE (year, month) < (:year, :month)) FROM bank_statement " +
                "WHERE tenant_id = :tenant AND status = 'ABIERTO'"
    }
}

/** UC-REP-006. */
@RestController
@Tag(name = "REP")
internal class ControlsController(
    private val controls: ControlsService,
) {
    @RequiresPermission(RepPermissions.REPORT_READ)
    @GetMapping("/api/v1/reports/controls", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getControls", summary = "UC-REP-006: Control centre (\"Centro de control\")")
    fun controls(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): ControlsResponse {
        RepQuery(request)
        return controls.controls(session)
    }
}
