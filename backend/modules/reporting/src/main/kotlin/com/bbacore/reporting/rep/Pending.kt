package com.bbacore.reporting.rep

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.PendingCount
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.pending
import com.bbacore.association.api.AssociationPendingCount
import com.bbacore.association.api.AssociationPendingWork
import com.bbacore.integrations.api.ReceivedDteAlerts
import com.bbacore.payroll.api.HeldCasesToDecide
import com.bbacore.payroll.api.PayrollLotsToPay
import com.bbacore.payroll.api.StaffDocumentsToDecide
import com.bbacore.platform.api.security.AuthenticatedOnly
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.platform.api.time.BusinessDate
import com.bbacore.purchasing.api.PurchaseOrderApprovals
import com.bbacore.purchasing.api.WaitingSupplierInvoices
import com.bbacore.sales.api.BillsToReview
import com.bbacore.sales.api.CustomerRefundsToApprove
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
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** UC-REP-004's lines, in the order the answer gives them ("The lines"). Each is shown by the [Part] of the same name. */
internal enum class PendingKind {
    SUPPLIER_VALIDATION,
    SUPPLIER_APPROVAL,
    CUSTOMER_VALIDATION,
    CUSTOMER_APPROVAL,
    PURCHASE_ORDER_REVIEW,
    PURCHASE_ORDER_AUTHORIZATION,
    PURCHASE_ORDER_REVISION,
    SUPPLIER_INVOICE_AUTHORIZATION,
    PAYMENT_APPROVAL,
    SAT_PAYMENT_APPROVAL,
    CUSTOMER_REFUND_APPROVAL,
    IMPORT_CLOSE_APPROVAL,
    SUPPLIER_REGULARISATION_APPROVAL,
    EXPENSE_REPORT_APPROVAL,
    BUDGET_APPROVAL,
    BUDGET_SEGMENT_APPROVAL,
    STOCK_TRANSFER_APPROVAL,
    FIXED_ASSET_MOVEMENT_APPROVAL,
    STOCK_ADJUSTMENT_APPROVAL,
    PAYROLL_NOVELTIES_TO_VALIDATE,
    PAYROLL_RUN_REVIEW,
    PAYROLL_RUN_APPROVAL,
    PAYROLL_CHANGE_APPROVAL,
    PAYROLL_LOT_TO_PAY,
    PAYROLL_HELD_CASE,
    ASOC_CREDIT_APPROVAL,
    ASOC_RELEASE_SIGNATURE,
    ASOC_DISBURSEMENT_TO_RECORD,
    ASOC_LOT_TO_APPLY,
    ASOC_LOT_CANCEL_APPROVAL,
    ASOC_EXCEPTION_APPROVAL,
    CASH_CLOSE_REVIEW,
    BILLING_TO_REVIEW,
    PERIOD_CLOSE_DUE,
    PERIOD_REOPEN_APPROVAL,
    SALE_FEL_PENDING,
    SALE_FEL_REJECTED,
    SALE_VOID_PENDING,
    DTE_ALERTS,
    LOW_STOCK,
    ;

    val part: Part get() = Part.valueOf(name)
}

@Schema(description = "A batch of received DTEs with alerts (UC-INT-003's `counts.alert`)")
internal data class PendingBatch(
    val id: UUID,
    val importedAt: Instant,
    val dateFrom: LocalDate?,
    val dateTo: LocalDate?,
    val alerts: Int,
)

@Schema(description = "A line of \"Por atender\"; the web builds its link from `kind` and these fields")
internal data class PendingLine(
    val kind: PendingKind,
    @field:Schema(description = "What the person may act on now") val count: Long,
    @field:Schema(
        description =
            "Every item at the step, the approval lines, CASH_CLOSE_REVIEW, BILLING_TO_REVIEW and the association's lines except " +
                "ASOC_LOT_TO_APPLY; else null",
    )
    val waiting: Long?,
    @field:Schema(
        description =
            "SALE_FEL_REJECTED: the first of its 30 days; DTE_ALERTS: the first of its 90 days; PERIOD_CLOSE_DUE: the first day of " +
                "the month to close, when its count is 1; else null",
    )
    val since: LocalDate?,
    @field:Schema(
        description =
            "The date the oldest counted item has waited since (an approval line: its round's submission; else the document's own " +
                "date), in the company's zone; null when nothing is counted and on PERIOD_CLOSE_DUE, DTE_ALERTS and " +
                "LOW_STOCK (UX-4, SHELL-10)",
    )
    val oldest: LocalDate?,
    @field:Schema(description = "DTE_ALERTS: the batches with alerts, newest import first, at most 5; else null")
    val batches: List<PendingBatch>?,
)

@Schema(description = "UC-REP-004: the lines the session may act on, in a fixed order, zero counts included")
internal data class PendingResponse(
    @field:Schema(
        description =
            "The sum of `count` over the lines that are work to decide or do: every line but DTE_ALERTS, LOW_STOCK and " +
                "SALE_FEL_REJECTED, which are windows of warnings (UX-4); the badge of the rail",
    )
    val total: Long,
    val lines: List<PendingLine>,
)

/** UC-REP-004 (BR-REP-009, BR-REP-008): each line the session may act on, counted in one snapshot; the others are left out. */
@Service
internal class PendingService(
    private val approvals: Approvals,
    private val orders: PurchaseOrderApprovals,
    private val invoices: WaitingSupplierInvoices,
    private val dteAlerts: ReceivedDteAlerts,
    private val billsToReview: BillsToReview,
    private val refunds: CustomerRefundsToApprove,
    private val staffDocuments: StaffDocumentsToDecide,
    private val lotsToPay: PayrollLotsToPay,
    private val heldCases: HeldCasesToDecide,
    private val association: AssociationPendingWork,
    private val jdbc: JdbcClient,
    private val clock: Clock,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun pending(session: CurrentSession): PendingResponse {
        val shown = PendingKind.entries.filter { session.may(it.part) }.toSet()
        if (shown.isEmpty()) return PendingResponse(0, emptyList())
        val today = BusinessDate.today(clock)
        val engine = ROUND_LINES.filterKeys { it in shown }
        // UC-REP-004 (V338 HR-3): the payroll-change line also counts the file-change requests' rounds (BR-PRL-078).
        val types =
            engine.values.map { it.first }.toSet() +
                listOfNotNull(SubjectType.PAYROLL_FILE_CHANGE.takeIf { PendingKind.PAYROLL_CHANGE_APPROVAL in engine })
        val rounds = if (types.isEmpty()) emptyList() else approvals.open(types, session.userId)
        val purchaseOrders =
            if (PendingKind.PURCHASE_ORDER_REVIEW in shown || PendingKind.PURCHASE_ORDER_AUTHORIZATION in shown) {
                orders.pending(session.userId, RepCodes.PURCHASE_ORDER_APPROVE_UNLIMITED in session.permissions)
            } else {
                null
            }
        val sales = if (shown.any { it in SALE_LINES }) saleCounts(today) else null
        val dte = if (PendingKind.DTE_ALERTS in shown) dteAlerts.byBatch() else null

        fun line(
            kind: PendingKind,
            count: Long,
            waiting: Long?,
            oldest: LocalDate?,
            since: LocalDate? = null,
            batches: List<PendingBatch>? = null,
        ) = PendingLine(kind, count, waiting, since, oldest, batches)

        fun round(
            kind: PendingKind,
            count: PendingCount,
        ) = line(kind, count.count.toLong(), count.waiting.toLong(), count.oldest)

        val lines =
            shown.sortedBy { it.ordinal }.map { kind ->
                when (kind) {
                    in ROUND_LINES -> {
                        val (type, step) = ROUND_LINES.getValue(kind)
                        val counted = rounds.pending(type, step)
                        if (kind == PendingKind.PAYROLL_CHANGE_APPROVAL) {
                            val documents = staffDocuments.count(session.userId)
                            val changes = rounds.pending(SubjectType.PAYROLL_FILE_CHANGE, step)
                            line(
                                kind,
                                counted.count + documents.count + changes.count,
                                counted.waiting + documents.waiting + changes.waiting,
                                listOfNotNull(counted.oldest, documents.oldest, changes.oldest).minOrNull(),
                            )
                        } else {
                            round(kind, counted)
                        }
                    }
                    PendingKind.PURCHASE_ORDER_REVIEW -> round(kind, checkNotNull(purchaseOrders).review)
                    PendingKind.PURCHASE_ORDER_AUTHORIZATION -> round(kind, checkNotNull(purchaseOrders).authorization)
                    PendingKind.PURCHASE_ORDER_REVISION -> {
                        val p = session.permissions
                        round(
                            kind,
                            orders.revisions(
                                session.userId,
                                mayReview = RepCodes.PURCHASE_ORDER_REVIEW in p,
                                mayApprove = RepCodes.PURCHASE_ORDER_APPROVE in p,
                                mayApproveUnlimited = RepCodes.PURCHASE_ORDER_APPROVE_UNLIMITED in p,
                            ),
                        )
                    }
                    PendingKind.SUPPLIER_INVOICE_AUTHORIZATION -> round(kind, invoices.toAuthorize(session.userId))
                    PendingKind.CASH_CLOSE_REVIEW -> cashReviews(kind, session.userId)
                    // BR-SAL-053: sales counts them, since the engine does not know the cheque's confirmer (V344:Q3h).
                    PendingKind.CUSTOMER_REFUND_APPROVAL -> round(kind, refunds.toApprove(session.userId))
                    PendingKind.PAYROLL_NOVELTIES_TO_VALIDATE -> noveltiesToValidate(kind, session.userId)
                    PendingKind.PAYROLL_LOT_TO_PAY -> {
                        // UC-REP-004 (RUN-1): the lots to pay; counted for the person who is none of the run's people (BR-PRL-040).
                        val counted = lotsToPay.count(session.userId)
                        line(kind, counted.count, counted.waiting, counted.oldest)
                    }
                    PendingKind.PAYROLL_HELD_CASE -> {
                        // UC-REP-004 (RUN-1): the cases to answer (`payroll.review`) and to release (`payroll.approve`), BR-PRL-052.
                        val counted =
                            heldCases.count(
                                session.userId,
                                mayAnswer = RepCodes.PAYROLL_REVIEW in session.permissions,
                                mayRelease = RepCodes.PAYROLL_APPROVE in session.permissions,
                            )
                        line(kind, counted.count, counted.waiting, counted.oldest)
                    }
                    PendingKind.ASOC_CREDIT_APPROVAL -> association.creditsToDecide(session.userId, session.permissions).line(kind)
                    PendingKind.ASOC_RELEASE_SIGNATURE -> association.releasesToSign(session.userId, session.permissions).line(kind)
                    PendingKind.ASOC_DISBURSEMENT_TO_RECORD -> association.disbursementsToRecord(session.userId).line(kind)
                    PendingKind.ASOC_LOT_TO_APPLY -> association.lotsToApply().line(kind)
                    PendingKind.ASOC_EXCEPTION_APPROVAL -> association.exceptionsToDecide(session.userId, session.permissions).line(kind)
                    PendingKind.BILLING_TO_REVIEW -> {
                        // BR-BIL-009: the drafts the person neither generated nor changed, from `sales.api` (no lock).
                        val counted = billsToReview.count(session.userId)
                        line(kind, counted.count, counted.waiting, counted.oldest)
                    }
                    PendingKind.SALE_FEL_PENDING -> line(kind, checkNotNull(sales).felPending, null, sales.felPendingOldest)
                    PendingKind.SALE_FEL_REJECTED ->
                        line(
                            kind,
                            checkNotNull(sales).felRejected,
                            null,
                            sales.felRejectedOldest,
                            since = sales.since,
                        )
                    PendingKind.SALE_VOID_PENDING -> line(kind, checkNotNull(sales).voidPending, null, sales.voidPendingOldest)
                    PendingKind.DTE_ALERTS -> {
                        val window = checkNotNull(dte)
                        line(
                            kind,
                            window.batches.sumOf { it.alerts.toLong() },
                            null,
                            null,
                            since = window.since,
                            batches =
                                window.batches.take(DTE_BATCHES_SHOWN).map {
                                    PendingBatch(it.batchId, it.importedAt, it.dateFrom, it.dateTo, it.alerts)
                                },
                        )
                    }
                    PendingKind.LOW_STOCK -> line(kind, lowStock(), null, null)
                    PendingKind.PERIOD_CLOSE_DUE -> {
                        val previous = closeDue(today)
                        line(kind, if (previous == null) 0 else 1, null, null, since = previous)
                    }
                    else -> error("line $kind has no count")
                }
            }
        return PendingResponse(lines.filter { it.kind !in WINDOWS }.sumOf { it.count }, lines)
    }

    private fun AssociationPendingCount.line(kind: PendingKind) = PendingLine(kind, count, waiting, null, oldest, null)

    /** The sales waiting on the certifier, and those it rejected on or after [today] less 30 days (BR-SAL-013). */
    internal class SaleCounts(
        val felPending: Long,
        val felPendingOldest: LocalDate?,
        val voidPending: Long,
        val voidPendingOldest: LocalDate?,
        val felRejected: Long,
        val felRejectedOldest: LocalDate?,
        val since: LocalDate,
    )

    private class SaleOpen(
        val felPending: Long,
        val felPendingOldest: LocalDate?,
        val voidPending: Long,
        val voidPendingOldest: LocalDate?,
    )

    /** Shared with the control centre (UC-REP-006), which shows the same counts company-wide. */
    fun saleCounts(today: LocalDate): SaleCounts {
        val since = today.minusDays(REJECTED_DAYS)
        val tenant = TenantContext.require()
        val open =
            jdbc
                .sql(SALES_OPEN_SQL)
                .param("tenant", tenant)
                .query { rs, _ ->
                    SaleOpen(
                        rs.getLong(1),
                        rs.getObject(2, LocalDate::class.java),
                        rs.getLong(3),
                        rs.getObject(4, LocalDate::class.java),
                    )
                }.single()
        val rejected =
            jdbc
                .sql(SALES_REJECTED_SQL)
                .param("tenant", tenant)
                .param("since", since)
                .query { rs, _ -> rs.getLong(1) to rs.getObject(2, LocalDate::class.java) }
                .single()
        return SaleCounts(
            open.felPending,
            open.felPendingOldest,
            open.voidPending,
            open.voidPendingOldest,
            rejected.first,
            rejected.second,
            since,
        )
    }

    /** The sessions in review the person neither opened nor counted (BR-POS-007), and every session in review. */
    private fun cashReviews(
        kind: PendingKind,
        me: UUID,
    ): PendingLine = counted(kind, CASH_REVIEW_SQL, me)

    private fun noveltiesToValidate(
        kind: PendingKind,
        me: UUID,
    ): PendingLine = counted(kind, NOVELTIES_TO_VALIDATE_SQL, me)

    /** A line of a statement that answers the count, the total and the oldest date of the person's, over the company's rows. */
    private fun counted(
        kind: PendingKind,
        sql: String,
        me: UUID,
    ): PendingLine =
        jdbc
            .sql(sql)
            .param("tenant", TenantContext.require())
            .param("me", me)
            .query { rs, _ -> PendingLine(kind, rs.getLong(1), rs.getLong(2), null, rs.getObject(3, LocalDate::class.java), null) }
            .single()

    /**
     * BR-PER-010 (slice 13a): from the 20th of the month (America/Guatemala), the first day of the previous month while it is still
     * `OPEN`; else null. Through `accounting_period_tenant_month_uq`.
     */
    private fun closeDue(today: LocalDate): LocalDate? {
        if (today.dayOfMonth < CLOSE_DUE_DAY) return null
        val previous = today.withDayOfMonth(1).minusMonths(1)
        val open =
            jdbc
                .sql(PREVIOUS_OPEN_SQL)
                .param("tenant", TenantContext.require())
                .param("year", previous.year)
                .param("month", previous.monthValue)
                .query(Long::class.java)
                .single()
        return previous.takeIf { open > 0 }
    }

    /** UC-INV-006's `total` with `low=true` and no other filter (BR-INV-004): its stock list's predicate, read here. */
    private fun lowStock(): Long =
        jdbc
            .sql(LOW_STOCK_SQL)
            .param("tenant", TenantContext.require())
            .query(Long::class.java)
            .single()

    internal companion object {
        /** BR-REP-009: the rejected sales of the last 30 days. */
        const val REJECTED_DAYS = 30L
        private const val DTE_BATCHES_SHOWN = 5

        /** BR-PER-010: the day from which an open previous month is a line (c-73 b). */
        private const val CLOSE_DUE_DAY = 20

        /** The lines the approval engine counts (`Approvals.open`), with their subject and step. */
        val ROUND_LINES: Map<PendingKind, Pair<SubjectType, StepKind>> =
            mapOf(
                PendingKind.SUPPLIER_VALIDATION to (SubjectType.SUPPLIER to StepKind.VALIDATE),
                PendingKind.SUPPLIER_APPROVAL to (SubjectType.SUPPLIER to StepKind.APPROVE),
                PendingKind.CUSTOMER_VALIDATION to (SubjectType.CUSTOMER to StepKind.VALIDATE),
                PendingKind.CUSTOMER_APPROVAL to (SubjectType.CUSTOMER to StepKind.APPROVE),
                PendingKind.PAYMENT_APPROVAL to (SubjectType.PAYMENT to StepKind.APPROVE),
                PendingKind.SAT_PAYMENT_APPROVAL to (SubjectType.SAT_PAYMENT to StepKind.APPROVE),
                PendingKind.IMPORT_CLOSE_APPROVAL to (SubjectType.IMPORT_CLOSE to StepKind.APPROVE),
                PendingKind.SUPPLIER_REGULARISATION_APPROVAL to (SubjectType.SUPPLIER_REGULARISATION to StepKind.APPROVE),
                PendingKind.EXPENSE_REPORT_APPROVAL to (SubjectType.EXPENSE_REPORT to StepKind.APPROVE),
                PendingKind.STOCK_TRANSFER_APPROVAL to (SubjectType.STOCK_TRANSFER to StepKind.APPROVE),
                PendingKind.FIXED_ASSET_MOVEMENT_APPROVAL to (SubjectType.FIXED_ASSET_MOVEMENT to StepKind.APPROVE),
                PendingKind.STOCK_ADJUSTMENT_APPROVAL to (SubjectType.STOCK_ADJUSTMENT to StepKind.APPROVE),
                // The review step of the run's round (UC-PRL-048): the engine bars the preparer and the editors of the round.
                PendingKind.PAYROLL_RUN_REVIEW to (SubjectType.PAYROLL to StepKind.VALIDATE),
                // The run's submission records its preparer and its period's validator as editors of the round, so the engine bars them.
                PendingKind.PAYROLL_RUN_APPROVAL to (SubjectType.PAYROLL to StepKind.APPROVE),
                // T-PRL P3 (BR-PRL-042): the pay changes' rounds; the staff documents pending are added to it below (BR-PRL-047).
                PendingKind.PAYROLL_CHANGE_APPROVAL to (SubjectType.PAYROLL_CHANGE to StepKind.APPROVE),
                // T-ASOC S5 (BR-ASO-027): a lot's cancellation, one step; the engine bars its requester (the submitter).
                PendingKind.ASOC_LOT_CANCEL_APPROVAL to (SubjectType.ASOC_LOT_CANCEL to StepKind.APPROVE),
                PendingKind.PERIOD_REOPEN_APPROVAL to (SubjectType.PERIOD_REOPEN to StepKind.APPROVE),
                PendingKind.BUDGET_APPROVAL to (SubjectType.BUDGET to StepKind.APPROVE),
                PendingKind.BUDGET_SEGMENT_APPROVAL to (SubjectType.BUDGET_SEGMENT to StepKind.APPROVE),
            )

        /** The lines that are windows of warnings, not work to decide or do: left out of `total` (UX-4). */
        private val WINDOWS = setOf(PendingKind.DTE_ALERTS, PendingKind.LOW_STOCK, PendingKind.SALE_FEL_REJECTED)
        private val SALE_LINES = setOf(PendingKind.SALE_FEL_PENDING, PendingKind.SALE_FEL_REJECTED, PendingKind.SALE_VOID_PENDING)

        /** `sale_fel_open_idx (tenant_id, sale_date) WHERE fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE')`. */
        const val SALES_OPEN_SQL =
            "SELECT count(*) FILTER (WHERE fel_status = 'PENDIENTE'), min(sale_date) FILTER (WHERE fel_status = 'PENDIENTE'), " +
                "count(*) FILTER (WHERE fel_status = 'ANULACION_PENDIENTE'), " +
                "(min(void_requested_at) FILTER (WHERE fel_status = 'ANULACION_PENDIENTE') AT TIME ZONE 'America/Guatemala')::date " +
                "FROM sale " +
                "WHERE tenant_id = :tenant AND fel_status IN ('PENDIENTE', 'ANULACION_PENDIENTE')"

        /** `sale_date_idx (tenant_id, sale_date, number, id)` over the 30 days, the state checked on the row. */
        const val SALES_REJECTED_SQL =
            "SELECT count(*), min(sale_date) FROM sale WHERE tenant_id = :tenant AND sale_date >= :since AND fel_status = 'RECHAZADO'"

        /** `accounting_period_tenant_month_uq (tenant_id, year, month)`. */
        const val PREVIOUS_OPEN_SQL =
            "SELECT count(*) FROM accounting_period WHERE tenant_id = :tenant AND year = :year AND month = :month AND status = 'OPEN'"

        /**
         * `payroll_period_tenant_id_uq` and the imports' and novedades' period indexes: a few periods a month, each probed once
         * (BR-PRL-023: the validator is none of the period's contributors).
         */
        const val NOVELTIES_TO_VALIDATE_SQL =
            "SELECT count(*) FILTER (WHERE NOT (:me = ANY(p.contributors))), count(*), " +
                "(min(p.created_at) FILTER (WHERE NOT (:me = ANY(p.contributors))) AT TIME ZONE 'America/Guatemala')::date " +
                "FROM payroll_period p " +
                "WHERE p.tenant_id = :tenant AND p.novelty_status <> 'VALIDADO' AND " +
                "(EXISTS (SELECT 1 FROM attendance_import i WHERE i.tenant_id = p.tenant_id AND i.period_id = p.id) " +
                "OR EXISTS (SELECT 1 FROM payroll_novelty n WHERE n.tenant_id = p.tenant_id AND n.period_id = p.id))"

        /** `cash_session_review_idx (tenant_id, close_date) WHERE status = 'EN_REVISION'`. */
        const val CASH_REVIEW_SQL =
            "SELECT count(*) FILTER (WHERE cashier_id <> :me AND closed_by <> :me), count(*), " +
                "min(close_date) FILTER (WHERE cashier_id <> :me AND closed_by <> :me) FROM cash_session " +
                "WHERE tenant_id = :tenant AND status = 'EN_REVISION'"

        /**
         * The stock list's `low` predicate (UC-INV-006, `ProductService.where`) over the active products only (BR-INV-004, user
         * 2026-12-08: an inactive product is no alert; the list itself still shows it): a few thousand pairs at most.
         */
        const val LOW_STOCK_SQL =
            "SELECT count(*) FROM product p WHERE p.tenant_id = :tenant AND p.kind = 'PRODUCTO' AND p.active AND p.minimum > 0 " +
                "AND EXISTS " +
                "(SELECT 1 FROM stock_balance lb WHERE lb.tenant_id = p.tenant_id AND lb.product_id = p.id AND lb.quantity <= p.minimum)"
    }
}

/** UC-REP-004. */
@RestController
@Tag(name = "REP")
internal class PendingController(
    private val pending: PendingService,
) {
    @AuthenticatedOnly
    @GetMapping("/api/v1/reports/pending", produces = [MediaType.APPLICATION_JSON_VALUE])
    @Operation(operationId = "getPendingWork", summary = "UC-REP-004: The work waiting for me (\"Por atender\")")
    fun pending(
        request: HttpServletRequest,
        @Parameter(hidden = true) session: CurrentSession,
    ): PendingResponse {
        RepQuery(request)
        return pending.pending(session)
    }
}
