package com.bbacore.payroll.prl

import com.bbacore.approval.api.Approvals
import com.bbacore.approval.api.RoundRole
import com.bbacore.approval.api.RoundSummary
import com.bbacore.approval.api.StepKind
import com.bbacore.approval.api.Subject
import com.bbacore.approval.api.SubjectType
import com.bbacore.approval.api.segregationOfDuties
import com.bbacore.audit.api.ActorDirectory
import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditSeverity
import com.bbacore.audit.api.AuditWriter
import com.bbacore.kernel.SortKey
import com.bbacore.kernel.UuidV7
import com.bbacore.ledger.api.DocumentRef
import com.bbacore.ledger.api.DocumentType
import com.bbacore.ledger.api.PostingCommand
import com.bbacore.ledger.api.PostingLine
import com.bbacore.ledger.api.PostingPurpose
import com.bbacore.ledger.api.Postings
import com.bbacore.ledger.api.SystemAccounts
import com.bbacore.ledger.api.refuseVoidByAuthor
import com.bbacore.numbering.api.NumberSequences
import com.bbacore.partners.api.Employees
import com.bbacore.payroll.api.SalaryAdvances
import com.bbacore.payroll.prl.control.EntryDimensionBalance
import com.bbacore.payroll.prl.control.EntryDimensionRow
import com.bbacore.payroll.prl.hr.ControlRefusal
import com.bbacore.payroll.prl.hr.MovementViews
import com.bbacore.payroll.prl.hr.PersonnelAnnexes
import com.bbacore.payroll.prl.hr.PersonnelControl
import com.bbacore.payroll.prl.hr.PersonnelControlGate
import com.bbacore.payroll.prl.hr.PersonnelMovements
import com.bbacore.payroll.prl.hr.Refusal
import com.bbacore.payroll.prl.operator.OperatorCheck
import com.bbacore.payroll.prl.operator.OperatorGate
import com.bbacore.payroll.prl.operator.OperatorRunReads
import com.bbacore.platform.api.error.AccessErrorCode
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.list.ListRequest
import com.bbacore.platform.api.list.PageInfo
import com.bbacore.platform.api.persistence.instantOrNull
import com.bbacore.platform.api.persistence.toSqlTimestamp
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.treasury.api.BankAccounts
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.MonthDay
import java.time.YearMonth
import java.util.UUID

/**
 * UC-PRL-017..025, 048, 049 (BR-PRL-030..032, 040): a validated period's run, from its preparation through its review, approval and close (which posts its entry PL) to its void.
 * Plain SQL under locks, taken in one order everywhere: the period `FOR NO KEY UPDATE`, then the run; the database's guards keep each
 * invariant again for every writer (`V20261212040000__prl_payroll_run`). Four people act on a run (BR-PRL-030, BR-PRL-040): the one who
 * prepares it, the one who reviews it, the one who approves it and the one who closes it; a fifth validated the period's novedades.
 */
@Service
internal class PayrollRunService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val clock: Clock,
    private val actors: ActorDirectory,
    private val periods: PayrollPeriodService,
    private val computation: PayrollRunComputation,
    private val numbers: NumberSequences,
    private val approvals: Approvals,
    private val postings: Postings,
    private val systemAccounts: SystemAccounts,
    private val employees: Employees,
    private val bankAccounts: BankAccounts,
    private val contributionHolds: PayrollContributionHolds,
    private val loans: PayLoanService,
    private val documents: StaffDocumentService,
    private val benefitReads: BenefitRunReads,
    private val lots: PayrollLotService,
    private val heldCases: PayrollHeldCaseStore,
    private val movements: PersonnelMovements,
    private val control: PersonnelControl,
    private val annexes: PersonnelAnnexes,
    private val advances: ObjectProvider<SalaryAdvances>,
    private val advanceCut: PayrollAdvanceCut,
    private val advanceLedger: PayrollAdvanceLedger,
    private val monthlyEntries: MonthlyEntryService,
    private val deductions: RunDeductionChecks,
    private val operatorReads: OperatorRunReads,
    private val operatorGate: OperatorGate,
) {
    internal class Run(
        val id: UUID,
        val number: String,
        val periodId: UUID,
        val periodEnd: LocalDate,
        val kind: RunKind,
        val aguinaldoPart: AguinaldoPart?,
        val frequency: PayFrequency,
        val status: RunStatus,
        val preparedBy: UUID,
        /** The period's validator and time the run rests on; null for an `ANTICIPO`, which reads no novelty (BR-PRL-021). */
        val validatedBy: UUID?,
        val validatedAt: Instant?,
        /** The advance a settlement nets (BR-PRL-021); null for every other run. */
        val advanceRunId: UUID?,
        val submittedBy: UUID?,
        val roundId: UUID?,
        val reviewedBy: UUID?,
        val reviewedAt: Instant?,
        val approvedBy: UUID?,
        val approvedAt: Instant?,
        val closedBy: UUID?,
        val closedAt: Instant?,
        val entryId: UUID?,
        val voidReason: String?,
        val voidedAt: Instant?,
        val voidedBy: UUID?,
        val gross: Long,
        val deductions: Long,
        val net: Long,
        val employerCost: Long,
        val provisions: Long,
        val employeeCount: Int,
        val lineCount: Int,
        val pendingKeys: List<String>,
        val version: Long,
        val periodKind: PayrollPeriodKind,
        val periodMonth: YearMonth,
        val periodStart: LocalDate,
        val periodStatus: NoveltyStatus,
        val periodValidatedBy: UUID?,
        val periodValidatedAt: Instant?,
        val entryNumber: String?,
        val bankAccountId: UUID?,
        /** When the lines were last computed (the preparation or the last recomputation; a run older than the column: its creation). */
        val computedAt: Instant,
        /** The fingerprint of the roster the lines were computed on (BR-PRL-076); null for a benefit or complementary run and for a run older than the gate. */
        val rosterFingerprint: String?,
        /** BR-PRL-054, BR-PRL-055 (RUN-2): an `ANTICIPO` run's cut; the defaults and no account on every other run. */
        val generalRateBp: Int,
        val advanceAccountId: UUID?,
        val excessConfirmed: Boolean,
        val zeroConfirmed: Boolean,
        val monthConfirmed: Boolean,
        val loadConfirmedBy: UUID?,
        val loadConfirmedAt: Instant?,
        val loadStamp: String?,
    ) {
        /** A draft whose period was reopened or validated again since it was computed (BR-PRL-030). */
        val stale: Boolean
            get() =
                status == RunStatus.BORRADOR &&
                    kind != RunKind.ANTICIPO &&
                    !(periodStatus == NoveltyStatus.VALIDADO && periodValidatedBy == validatedBy && periodValidatedAt == validatedAt)
    }

    // ---- UC-PRL-017 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun create(
        request: PayrollRunRequest,
        session: CurrentSession,
    ): PayrollRunResponse {
        val period = periods.stored(request.periodId, lock = true) ?: throw refer(PERIOD_ID)
        val advance = request.kind == RunKind.ANTICIPO
        checkShape(request, period) // E2
        if (!advance) {
            requireValidated(period) // E4
            if (session.userId == period.validatedBy) throw ApiException(PrlErrorCode.PRL_PREPARER_IS_VALIDATOR) // E5
        }
        if (request.kind == RunKind.ORDINARIA ||
            advance
        ) {
            liveRun(period, request)?.let { throw ApiException(PrlErrorCode.PRL_RUN_EXISTS, mapOf("run" to it.toString())) } // E3
        }
        val part = if (request.kind == RunKind.AGUINALDO) request.aguinaldoPart ?: AguinaldoPart.FULL else null
        if (request.kind == RunKind.AGUINALDO || request.kind == RunKind.BONO14) checkBenefitPeriod(request.kind, period) // E6
        // UC-PRL-017's lock order of a settlement: the period (held), then the month's advance FOR SHARE, then its own rows.
        val settles = request.kind == RunKind.ORDINARIA && request.frequency == PayFrequency.MENSUAL_ANTICIPO
        val netted = if (settles) advanceToNet(period) else null // E12, A3
        // BR-PRL-076 (E13): an ordinary run or an advance is prepared on a confirmed control. The period is held `FOR NO KEY UPDATE`; every
        // movement and declaration write holds it `FOR SHARE`, so the roster the computation reads is the one it fingerprints (TC-PRL-020-04).
        if (gated(request.kind)) control.requireConfirmed(period.id, request.frequency)
        // `computed_at` is read with the period held, before the lines are computed (RUN-3's `PRL_RUN_ENTRIES_CHANGED` compares with it; no HR-2
        // check reads it, the roster's fingerprint does).
        val computedAt = clock.instant().toSqlTimestamp()
        val computed =
            when (request.kind) {
                RunKind.ORDINARIA -> computation.ordinary(period, request.frequency, null, netted)
                RunKind.ANTICIPO -> computation.advance(period, null, AdvanceCut(DEFAULT_RATE_BP, emptyMap()), enforceCeiling = false)
                RunKind.COMPLEMENTARIA -> adjustmentsOf(request, request.frequency)
                RunKind.AGUINALDO, RunKind.BONO14 ->
                    computation.benefit(
                        period,
                        request.kind,
                        part,
                        request.frequency,
                        request.employees?.map { it.employeeId },
                        strict = true,
                        selfRun = null,
                    )
            }
        // An advance may come to no line (a cut that pays nothing, BR-PRL-054) but needs a file to cut: none eligible is an empty run.
        val noFiles = advance && computation.advanceLines(period, null, AdvanceCut(DEFAULT_RATE_BP, emptyMap())).isEmpty()
        if (noFiles || (!advance && computed.lines.isEmpty())) throw ApiException(PrlErrorCode.PRL_RUN_EMPTY)
        val id = UuidV7.generate(clock.instant())
        val number = numbers.next(NUMBER_SERIES, period.endDate.year)
        val now = clock.instant().toSqlTimestamp()
        jdbc
            .sql(
                "INSERT INTO payroll_run (id, tenant_id, number, period_id, period_end, kind, aguinaldo_part, frequency, status, " +
                    "prepared_by, validated_by, validated_at, advance_run_id, gross, deductions, net, employer_cost, provisions, " +
                    "employee_count, line_count, pending_keys, advance_account_id, created_at, created_by, updated_at, updated_by, " +
                    "roster_fingerprint, computed_at) " +
                    "VALUES (:id, :tenant, " +
                    ":number, :period, :end, :kind, :part, :frequency, 'BORRADOR', :user, :validatedBy, :validatedAt, :advance, " +
                    ":gross, :deductions, :net, :employer, :provisions, :employees, :lines, :pending, :account, :now, :user, :now, " +
                    ":user, :roster, :computedAt)",
            ).param("id", id)
            .param("tenant", TenantContext.require())
            .param("number", number)
            .param("period", period.id)
            .param("end", period.endDate)
            .param("kind", request.kind.name)
            .param("part", part?.name)
            .param("frequency", request.frequency.name)
            .param("user", session.userId)
            .param("validatedBy", if (advance) null else period.validatedBy)
            .param("validatedAt", if (advance) null else checkNotNull(period.validatedAt).toSqlTimestamp())
            .param("advance", netted)
            .params(figures(computed))
            .param("pending", SqlArrayValue("text", *computed.pendingKeys.toTypedArray()))
            .param("account", if (advance) advanceCut.defaultAccount() else null) // BR-PRL-055: the default of a cut
            .param("now", now)
            .param("roster", computed.rosterFingerprint)
            .param("computedAt", computedAt)
            .update()
        if (computed.lines.isNotEmpty()) insertLines(id, computed.lines)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_run.create",
                entityType = ENTITY,
                entityId = id,
                after = auditFigures(number, request.kind, period, computed, part),
            ),
        )
        return get(id, session)
    }

    /**
     * UC-PRL-017 E2: the frequency a period takes. An `ANTICIPO` sits on a `Q1` with the frequency `MENSUAL_ANTICIPO` (T-PRL P2); any
     * other run takes `QUINCENAL` on a `Q1` or `Q2`, and `MENSUAL` or `MENSUAL_ANTICIPO` (the settlement) on a `MES`. The guard of
     * `payroll_run` restates the tie.
     */
    private fun checkShape(
        request: PayrollRunRequest,
        period: PayrollPeriodService.Stored,
    ) {
        val errors = mutableListOf<FieldError>()
        if (request.kind == RunKind.ANTICIPO) {
            if (request.frequency != PayFrequency.MENSUAL_ANTICIPO) {
                errors +=
                    FieldError(FREQUENCY, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(PayFrequency.MENSUAL_ANTICIPO.name)))
            }
            if (period.kind != PayrollPeriodKind.Q1) {
                errors += FieldError(PERIOD_ID, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to listOf(PayrollPeriodKind.Q1.name)))
            }
        } else {
            val expected =
                if (period.kind == PayrollPeriodKind.MES) {
                    listOf(PayFrequency.MENSUAL, PayFrequency.MENSUAL_ANTICIPO)
                } else {
                    listOf(PayFrequency.QUINCENAL)
                }
            if (request.frequency !in expected) {
                errors += FieldError(FREQUENCY, FieldErrorCode.NOT_ALLOWED_VALUE, mapOf("allowed" to expected.map { it.name }))
            }
        }
        if (errors.isNotEmpty()) throw ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = errors)
    }

    /**
     * The live `ORDINARIA` (or `ANTICIPO`) run of the period and frequency, if any (BR-PRL-030, `payroll_run_live_uq`); for an advance,
     * also a live settlement of its month, which makes the month settled whole already (the guard of `payroll_run` refuses the advance).
     */
    private fun liveRun(
        period: PayrollPeriodService.Stored,
        request: PayrollRunRequest,
    ): UUID? {
        val own =
            jdbc
                .sql(
                    "SELECT id FROM payroll_run WHERE tenant_id = :tenant AND period_id = :period AND frequency = :frequency " +
                        "AND kind = :kind AND status IN $LIVE ORDER BY id LIMIT 1",
                ).param("tenant", TenantContext.require())
                .param("period", period.id)
                .param("frequency", request.frequency.name)
                .param("kind", request.kind.name)
                .query(UUID::class.java)
                .optional()
                .orElse(null)
        if (own != null || request.kind != RunKind.ANTICIPO) return own
        return jdbc
            .sql(
                "SELECT r.id FROM payroll_run r JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                    "WHERE r.tenant_id = :tenant AND r.kind = 'ORDINARIA' AND r.frequency = 'MENSUAL_ANTICIPO' " +
                    "AND p.period_month = :month AND r.status IN $LIVE ORDER BY r.id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("month", period.month.atDay(1))
            .query(UUID::class.java)
            .optional()
            .orElse(null)
    }

    /** The month's live advance and its status, held `FOR SHARE` (UC-PRL-017's lock order of a settlement); null when none is live. */
    private fun lockMonthAdvance(month: YearMonth): Pair<UUID, RunStatus>? =
        jdbc
            .sql(
                "SELECT r.id, r.status FROM payroll_run r JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                    "WHERE r.tenant_id = :tenant AND r.kind = 'ANTICIPO' AND p.period_month = :month AND r.status IN $LIVE " +
                    "ORDER BY r.id FOR SHARE OF r",
            ).param("tenant", TenantContext.require())
            .param("month", month.atDay(1))
            .query { rs, _ -> rs.getObject("id", UUID::class.java) to RunStatus.valueOf(rs.getString("status")) }
            .optional()
            .orElse(null)

    /**
     * The advance a `MENSUAL_ANTICIPO` settlement nets (BR-PRL-021): the month's live `PAGADA` one, or null when the month has none
     * live (A3: it settles whole). A live advance not yet paid refuses the settlement (E12, `PRL_ADVANCE_UNPAID`).
     */
    private fun advanceToNet(period: PayrollPeriodService.Stored): UUID? {
        val (id, status) = lockMonthAdvance(period.month) ?: return null
        if (status != RunStatus.PAGADA) {
            throw ApiException(PrlErrorCode.PRL_ADVANCE_UNPAID, mapOf("run" to id.toString(), "status" to status.name))
        }
        return id
    }

    /** BR-PRL-036: a benefit run hangs on the period that closes the benefit's year (30 November, 30 June). */
    private fun checkBenefitPeriod(
        kind: RunKind,
        period: PayrollPeriodService.Stored,
    ) {
        val expected = if (kind == RunKind.AGUINALDO) MonthDay.of(11, 30) else MonthDay.of(6, 30)
        if (MonthDay.from(period.endDate) != expected) {
            throw ApiException(PrlErrorCode.PRL_BENEFIT_PERIOD_INVALID, mapOf("expected" to "$expected".removePrefix("--")))
        }
    }

    private fun adjustmentsOf(
        request: PayrollRunRequest,
        frequency: PayFrequency,
    ): Computation {
        val adjustments = request.adjustments.orEmpty()
        val found =
            jdbc
                .sql("SELECT id FROM payroll_employee WHERE tenant_id = :tenant AND frequency = :frequency AND id = ANY(:ids) ORDER BY id")
                .param("tenant", TenantContext.require())
                .param("frequency", frequency.name)
                .param("ids", SqlArrayValue("uuid", *adjustments.map { it.employeeId }.toTypedArray()))
                .query(UUID::class.java)
                .list()
                .toSet()
        val missing = adjustments.withIndex().filter { it.value.employeeId !in found }
        if (missing.isNotEmpty()) {
            throw ApiException(
                GenericErrorCode.VALIDATION_FAILED,
                fieldErrors = missing.map { FieldError("$ADJUSTMENTS[${it.index}].employeeId", FieldErrorCode.REFERENCE_NOT_FOUND) },
            )
        }
        return computation.complementary(adjustments)
    }

    // ---- UC-PRL-018 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun list(
        request: ListRequest,
        session: CurrentSession,
    ): PayrollRunListResponse {
        mayRead(session)
        val conditions = mutableListOf("r.tenant_id = :tenant")
        val params = mutableMapOf<String, Any?>("tenant" to TenantContext.require())
        request.filter(STATUS).takeIf { it.isNotEmpty() }?.let {
            conditions += "r.status = ANY(:status)"
            params["status"] = SqlArrayValue("text", *it.toTypedArray())
        }
        request.filter(KIND).takeIf { it.isNotEmpty() }?.let {
            conditions += "r.kind = ANY(:kind)"
            params["kind"] = SqlArrayValue("text", *it.toTypedArray())
        }
        request.filter(PERIOD_ID).singleOrNull()?.let {
            conditions += "r.period_id = :period"
            params["period"] = UUID.fromString(it)
        }
        request.filter(YEAR).singleOrNull()?.let {
            conditions += "r.period_end >= :yearStart AND r.period_end <= :yearEnd"
            params["yearStart"] = LocalDate.of(it.toInt(), 1, 1)
            params["yearEnd"] = LocalDate.of(it.toInt(), 12, 31)
        }
        val where = conditions.joinToString(" AND ")
        val order = (request.sort.map { orderOf(it) } + listOf("r.id")).joinToString()
        val total =
            jdbc
                .sql("SELECT count(*) FROM payroll_run r WHERE $where")
                .params(params)
                .query(Long::class.java)
                .single()
        val rows =
            jdbc
                .sql("$SELECT WHERE $where ORDER BY $order LIMIT :limit OFFSET :offset")
                .params(params + mapOf("limit" to request.size + 1, "offset" to request.offset))
                .query { rs, _ -> runOf(rs) }
                .list()
        val page = rows.take(request.size)
        val names = actors.namesOf(page.map { it.preparedBy }.toSet())
        return PayrollRunListResponse(
            items = page.map { itemOf(it, names) },
            page = PageInfo(size = request.size, hasNext = rows.size > request.size, total = total),
        )
    }

    private fun orderOf(key: SortKey): String {
        val column =
            when (key.field) {
                "number" -> "r.number"
                "periodStart" -> "p.start_date"
                else -> error("whitelisted by the list's spec")
            }
        return if (key.descending) "$column DESC" else column
    }

    // ---- UC-PRL-019 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true)
    fun get(
        id: UUID,
        session: CurrentSession,
    ): PayrollRunResponse {
        mayRead(session)
        val run = read(id, lock = false) ?: throw notFound()
        return responseOf(run)
    }

    private class LineRow(
        val fileId: UUID,
        val code: String,
        val position: String,
        val partnerId: UUID,
        val method: PaymentMethod,
        val line: RunLineResponse,
        val salaryChanged: Boolean,
    )

    /** A run's employees with their concepts and totals, by employee code (UC-PRL-019; the payslips, UC-PRL-028, print the same). */
    internal fun staff(runId: UUID): List<RunEmployeeResponse> {
        val lines =
            jdbc
                .sql(
                    "SELECT l.payroll_employee_id, f.employee_code, f.position, f.employee_id, f.payment_method, l.concept, l.quantity, " +
                        "l.amount, " +
                        "l.project_id, l.adjust_reason, l.salary_changed FROM payroll_run_line l " +
                        "JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                        "WHERE l.tenant_id = :tenant AND l.run_id = :run ORDER BY f.employee_code, l.line_no",
                ).param("tenant", TenantContext.require())
                .param("run", runId)
                .query { rs, _ ->
                    LineRow(
                        fileId = rs.getObject("payroll_employee_id", UUID::class.java),
                        code = rs.getString("employee_code"),
                        position = rs.getString("position"),
                        partnerId = rs.getObject("employee_id", UUID::class.java),
                        method = PaymentMethod.valueOf(rs.getString("payment_method")),
                        line =
                            RunLineResponse(
                                concept = rs.getString("concept"),
                                quantity = rs.getLong("quantity").takeUnless { rs.wasNull() },
                                amount = rs.getLong("amount"),
                                projectId = rs.getObject("project_id", UUID::class.java),
                                adjustReason = rs.getString("adjust_reason"),
                            ),
                        salaryChanged = rs.getBoolean("salary_changed"),
                    )
                }.list()
        val partners = employees.byIds(lines.map { it.partnerId }.toSet())
        // Once the run is paid, the method is the one its live payment used (a later change of the file does not rewrite it).
        val live = liveCheques(runId)
        val paidFiles = if (live == null) null else filesOfPaidLots(runId)
        return lines.groupBy { it.fileId }.values.map { rows ->
            val first = rows.first()
            val gross = rows.filter { it.line.concept in Computation.GROSS }.sumOf { it.line.amount }
            val deductions = rows.filter { it.line.concept in Computation.DEDUCTIONS }.sumOf { it.line.amount }
            RunEmployeeResponse(
                fileId = first.fileId,
                employeeCode = first.code,
                name = partners[first.partnerId]?.name,
                position = first.position,
                gross = gross,
                deductions = deductions,
                net = gross - deductions,
                salaryChanged = rows.any { it.salaryChanged },
                paymentMethod =
                    when {
                        live == null -> first.method
                        first.fileId in live -> PaymentMethod.CHEQUE
                        paidFiles == null || first.fileId in paidFiles -> PaymentMethod.TRANSFERENCIA
                        else -> first.method
                    },
                chequeNumber = live?.get(first.fileId),
                loanBalance = null,
                lines = rows.map { it.line },
            )
        }
    }

    /**
     * UC-PRL-019 (T-PRL P3): each employee's loan balance before the run's instalment: the newest loan's balance now, plus the
     * instalment this run took once it is closed (the close lowered it).
     */
    private fun withLoanBalances(
        employees: List<RunEmployeeResponse>,
        run: Run,
    ): List<RunEmployeeResponse> {
        if (employees.isEmpty()) return employees
        val balances =
            jdbc
                .sql(
                    "SELECT DISTINCT ON (payroll_employee_id) payroll_employee_id, balance FROM payroll_loan WHERE tenant_id = :tenant " +
                        "AND payroll_employee_id = ANY(:ids) ORDER BY payroll_employee_id, created_at DESC, id DESC",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *employees.map { it.fileId }.toTypedArray()))
                .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to rs.getLong("balance") }
                .list()
                .toMap()
        val closed = run.status == RunStatus.CERRADA || run.status == RunStatus.PAGADA
        return employees.map { e ->
            val now = balances[e.fileId] ?: return@map e
            val taken = if (closed) e.lines.filter { it.concept == PayrollCalculator.PRESTAMO_ABONO }.sumOf { it.amount } else 0L
            e.copy(loanBalance = now + taken)
        }
    }

    /** The labour files of the run's paid lots, or null when the run has no lot (a legacy payment paid everyone). */
    private fun filesOfPaidLots(runId: UUID): Set<UUID>? {
        val lotCount =
            jdbc
                .sql("SELECT count(*) FROM payroll_lot WHERE tenant_id = :tenant AND run_id = :run")
                .param("tenant", TenantContext.require())
                .param("run", runId)
                .query(Long::class.java)
                .single()
        if (lotCount == 0L) return null
        return jdbc
            .sql(
                "SELECT x.payroll_employee_id FROM payroll_lot_line x " +
                    "JOIN payroll_lot t ON t.tenant_id = x.tenant_id AND t.id = x.lot_id " +
                    "WHERE x.tenant_id = :tenant AND t.run_id = :run AND t.status = 'PAGADO' ORDER BY x.payroll_employee_id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) }
            .list()
            .toSet()
    }

    /** The live payments' cheques by labour file (the cheque's number), or null when the run has no live payment (one per paid lot). */
    private fun liveCheques(runId: UUID): Map<UUID, String>? {
        val live =
            jdbc
                .sql("SELECT id FROM payroll_payment WHERE tenant_id = :tenant AND run_id = :run AND status = 'PAGADO' ORDER BY id")
                .param("tenant", TenantContext.require())
                .param("run", runId)
                .query(UUID::class.java)
                .list()
        if (live.isEmpty()) return null
        return jdbc
            .sql(
                "SELECT c.payroll_employee_id, c.cheque_number FROM payroll_payment_cheque c JOIN payroll_payment y " +
                    "ON y.tenant_id = c.tenant_id AND y.id = c.payment_id WHERE c.tenant_id = :tenant AND y.run_id = :run " +
                    "AND y.status = 'PAGADO' ORDER BY c.payroll_employee_id, y.id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to rs.getString("cheque_number") }
            .list()
            .toMap()
    }

    /**
     * The reason of the run's latest return: the one written with the return's audit event (a return from `APROBADA` leaves the round
     * approved, so the engine holds no rejection for it), else the round's rejection (UC-PRL-023).
     */
    private fun lastReturnReason(runId: UUID): String? =
        jdbc
            .sql(
                "SELECT after ->> 'reason' FROM audit_event WHERE tenant_id = :tenant AND entity_type = :type AND entity_id = :id " +
                    "AND action = 'payroll_run.return' ORDER BY occurred_at DESC, id DESC LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("type", ENTITY)
            .param("id", runId)
            .query(String::class.java)
            .optional()
            .orElse(null)
            ?: approvals
                .history(Subject(SubjectType.PAYROLL, runId))
                .firstNotNullOfOrNull { round -> round.steps.lastOrNull { it.kind == StepKind.REJECT } }
                ?.reason

    /**
     * UC-PRL-019, UC-PRL-093 (V3-C11): the four-dimension readout of the entry [run] would post, a function of the preview's own lines; the runs
     * that post a NOM and a PROV only (every other kind answers none).
     */
    private fun dimensionsOf(
        run: Run,
        preview: List<EntryPreviewLine>,
    ): List<EntryDimensionRow> =
        if (run.kind == RunKind.ORDINARIA || run.kind == RunKind.COMPLEMENTARIA) EntryDimensionBalance.of(preview) else emptyList()

    /** The readout of [run] as the operator report shows it (UC-PRL-093): the same rows as the run's own response. */
    internal fun dimensionReadout(run: Run): List<EntryDimensionRow> =
        dimensionsOf(
            run,
            (if (run.kind == RunKind.ANTICIPO) emptyList() else PayrollRunEntry.build(entrySums(run.id), run.kind)).map { group ->
                EntryPreviewLine(
                    role = group.role,
                    accountId = null,
                    debit = group.debit,
                    credit = group.credit,
                    branchId = group.branchId,
                    costCenterId = group.costCentreId,
                    businessLineId = group.businessLineId,
                    projectId = group.projectId,
                )
            },
        )

    private fun responseOf(run: Run): PayrollRunResponse {
        val staff = withLoanBalances(staff(run.id), run)
        val round = run.roundId?.let { approvals.summaries(listOf(it))[it] }
        val names =
            actors.namesOf(
                setOfNotNull(
                    run.preparedBy,
                    run.validatedBy,
                    run.reviewedBy,
                    run.approvedBy,
                    run.closedBy,
                    run.voidedBy,
                    round?.submittedBy,
                    round?.validatedBy,
                    round?.closedBy,
                ),
            )
        // An advance has no run entry: its EG is its payment's (BR-PRL-031).
        val preview =
            (if (run.kind == RunKind.ANTICIPO) emptyList() else PayrollRunEntry.build(entrySums(run.id), run.kind)).map { group ->
                EntryPreviewLine(
                    role = group.role,
                    accountId = group.accountId ?: systemAccounts.accountFor(group.role),
                    debit = group.debit,
                    credit = group.credit,
                    branchId = group.branchId,
                    costCenterId = group.costCentreId,
                    businessLineId = group.businessLineId,
                    projectId = group.projectId,
                )
            }
        val dimensions = dimensionsOf(run, preview)
        // UC-PRL-091..093: the cards and the latest operator report, read from their stores with the stamps computed now (no write).
        val cards = operatorReads.cards(run)
        val staffOut = if (cards == null) staff else staff.map { it.copy(card = cards[it.fileId]) }
        return PayrollRunResponse(
            id = run.id,
            number = run.number,
            periodId = run.periodId,
            periodMonth = run.periodMonth.toString(),
            periodKind = run.periodKind,
            periodStart = run.periodStart,
            periodEnd = run.periodEnd,
            kind = run.kind,
            aguinaldoPart = run.aguinaldoPart,
            frequency = run.frequency,
            status = run.status,
            preparedBy = run.preparedBy,
            preparedByName = names[run.preparedBy],
            validatedBy = run.validatedBy,
            validatedByName = run.validatedBy?.let(names::get),
            validatedAt = run.validatedAt,
            advanceRunId = run.advanceRunId,
            approvedBy = run.approvedBy,
            approvedByName = run.approvedBy?.let(names::get),
            approvedAt = run.approvedAt,
            reviewedBy = run.reviewedBy,
            reviewedByName = run.reviewedBy?.let(names::get),
            reviewedAt = run.reviewedAt,
            closedBy = run.closedBy,
            closedByName = run.closedBy?.let(names::get),
            closedAt = run.closedAt,
            entryId = run.entryId,
            entryNumber = run.entryNumber,
            voidReason = run.voidReason,
            voidedBy = run.voidedBy,
            voidedAt = run.voidedAt,
            gross = run.gross,
            deductions = run.deductions,
            net = run.net,
            employerCost = run.employerCost,
            provisions = run.provisions,
            employeeCount = run.employeeCount,
            lineCount = run.lineCount,
            pendingKeys = run.pendingKeys,
            stale = run.stale,
            approval = round?.let { approvalOf(it, names) },
            returnReason = lastReturnReason(run.id),
            employees = staffOut,
            operatorReport = operatorReads.latestReport(run),
            pendingEmployees =
                if (run.status == RunStatus.BORRADOR && (run.kind == RunKind.ORDINARIA || run.kind == RunKind.ANTICIPO)) {
                    documents.pendingFiles(staff.map { it.fileId }, run.periodStart, run.periodEnd)
                } else {
                    emptyList()
                },
            payments = paymentsOf(run.id),
            bankAccountId = run.bankAccountId,
            advance =
                if (run.kind ==
                    RunKind.ANTICIPO
                ) {
                    advanceCut.response(run, checkNotNull(periods.stored(run.periodId, lock = false)))
                } else {
                    null
                },
            lots = lotsOf(run.id),
            heldCases = casesOf(run.id),
            entryPreview = preview,
            dimensionBalance = dimensions,
            dimensionBalanced = EntryDimensionBalance.balanced(dimensions),
            version = run.version,
        )
    }

    private fun lotsOf(runId: UUID): List<RunLotResponse> =
        jdbc
            .sql(
                "SELECT t.id, t.number, t.sequence, t.status, t.amount, t.bank_account_id, " +
                    "(SELECT count(*) FROM payroll_lot_line x WHERE x.tenant_id = t.tenant_id AND x.lot_id = t.id) AS lines " +
                    "FROM payroll_lot t WHERE t.tenant_id = :tenant AND t.run_id = :run ORDER BY t.sequence, t.id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ ->
                RunLotResponse(
                    id = rs.getObject("id", UUID::class.java),
                    number = rs.getString("number"),
                    sequence = rs.getInt("sequence"),
                    status = LotStatus.valueOf(rs.getString("status")),
                    amount = rs.getLong("amount"),
                    employeeCount = rs.getInt("lines"),
                    bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
                )
            }.list()

    private fun casesOf(runId: UUID): List<RunCaseResponse> =
        heldCases.liveOf(runId).map { RunCaseResponse(it.id, it.fileId, it.code, it.stage, it.note) }

    /** A run's payments, oldest first: the live one and the voided ones (UC-PRL-019, UC-PRL-026, UC-PRL-029). */
    private fun paymentsOf(runId: UUID): List<RunPaymentResponse> {
        class Row(
            val response: RunPaymentResponse,
            val bankAccountId: UUID,
        )
        val rows =
            jdbc
                .sql(
                    "SELECT y.id, y.status, y.bank_account_id, y.payment_date, y.amount, y.transfer_amount, y.transfer_reference, " +
                        "y.entry_id, e.number AS entry_number, " +
                        "y.created_by, y.created_at, y.void_reason, y.voided_by, y.voided_at, y.lot_id, t.number AS lot_number " +
                        "FROM payroll_payment y " +
                        "JOIN journal_entry e ON e.tenant_id = y.tenant_id AND e.id = y.entry_id " +
                        "LEFT JOIN payroll_lot t ON t.tenant_id = y.tenant_id AND t.id = y.lot_id " +
                        "WHERE y.tenant_id = :tenant AND y.run_id = :run ORDER BY y.created_at, y.id",
                ).param("tenant", TenantContext.require())
                .param("run", runId)
                .query { rs, _ ->
                    Row(
                        RunPaymentResponse(
                            id = rs.getObject("id", UUID::class.java),
                            status = PaymentStatus.valueOf(rs.getString("status")),
                            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
                            bankAccountName = null,
                            paymentDate = rs.getObject("payment_date", LocalDate::class.java),
                            amount = rs.getLong("amount"),
                            transferAmount = rs.getLong("transfer_amount"),
                            transferReference = rs.getString("transfer_reference"),
                            cheques = emptyList(),
                            entryId = rs.getObject("entry_id", UUID::class.java),
                            entryNumber = rs.getString("entry_number"),
                            recordedBy = rs.getObject("created_by", UUID::class.java),
                            recordedByName = null,
                            recordedAt = checkNotNull(rs.instantOrNull("created_at")),
                            voidReason = rs.getString("void_reason"),
                            voidedBy = rs.getObject("voided_by", UUID::class.java),
                            voidedByName = null,
                            voidedAt = rs.instantOrNull("voided_at"),
                            lotId = rs.getObject("lot_id", UUID::class.java),
                            lotNumber = rs.getString("lot_number"),
                        ),
                        rs.getObject("bank_account_id", UUID::class.java),
                    )
                }.list()
        if (rows.isEmpty()) return emptyList()
        val banks = bankAccounts.find(rows.map { it.bankAccountId }.toSet())
        val names = actors.namesOf(rows.flatMap { listOfNotNull(it.response.recordedBy, it.response.voidedBy) }.toSet())
        val cheques =
            jdbc
                .sql(
                    "SELECT c.payment_id, c.payroll_employee_id, f.employee_code, c.cheque_number, c.amount " +
                        "FROM payroll_payment_cheque c " +
                        "JOIN payroll_employee f ON f.tenant_id = c.tenant_id AND f.id = c.payroll_employee_id " +
                        "WHERE c.tenant_id = :tenant AND c.payment_id = ANY(:payments) ORDER BY f.employee_code, c.payroll_employee_id",
                ).param("tenant", TenantContext.require())
                .param("payments", SqlArrayValue("uuid", *rows.map { it.response.id }.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("payment_id", UUID::class.java) to
                        PaymentChequeResponse(
                            employeeId = rs.getObject("payroll_employee_id", UUID::class.java),
                            employeeCode = rs.getString("employee_code"),
                            number = rs.getString("cheque_number"),
                            amount = rs.getLong("amount"),
                        )
                }.list()
                .groupBy({ it.first }, { it.second })
        return rows.map {
            it.response.copy(
                cheques = cheques[it.response.id].orEmpty(),
                bankAccountName = banks[it.bankAccountId]?.name,
                recordedByName = names[it.response.recordedBy],
                voidedByName = it.response.voidedBy?.let(names::get),
            )
        }
    }

    private fun approvalOf(
        round: RoundSummary,
        names: Map<UUID, String>,
    ) = RunApprovalResponse(
        roundId = round.id,
        number = round.number,
        status = round.status,
        stepCount = round.stepCount,
        submittedBy = round.submittedBy,
        submittedByName = round.submittedBy?.let(names::get),
        validatedBy = round.validatedBy,
        validatedByName = round.validatedBy?.let(names::get),
        closedBy = round.closedBy,
        closedByName = round.closedBy?.let(names::get),
        closedAt = round.closedAt,
        reason = round.reason,
    )

    // ---- UC-PRL-020 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun recompute(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): PayrollRunResponse {
        val (run, period) = lockRun(id)
        if (run.status != RunStatus.BORRADOR) throw statusInvalid(run) // E2
        versionCheck(run, expectedVersion)
        val advance = run.kind == RunKind.ANTICIPO // reads no novelty: no validated period, no validator to bar
        if (!advance) {
            requireValidated(period)
            if (session.userId == period.validatedBy || period.validatedBy == run.preparedBy) {
                throw ApiException(PrlErrorCode.PRL_PREPARER_IS_VALIDATOR)
            }
        }
        // Only the preparer changes the draft: a second holder of the code could rewrite it and then approve what he rewrote, the
        // submission barring the preparer and the validator alone (BR-PRL-030).
        if (session.userId !=
            run.preparedBy
        ) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PrlPermissions.PREPARE))
        }
        // As in `create` (BR-PRL-076): the control is confirmed, and the roster read is the one stored (the period is held, `lockRun`).
        if (gated(run.kind)) control.requireConfirmed(run.periodId, run.frequency)
        val computedAt = clock.instant().toSqlTimestamp() // as in `create`: read with the period held
        val computed =
            when (run.kind) {
                // A settlement keeps the advance it named at its preparation (the guard never lets it change, BR-PRL-021).
                RunKind.ORDINARIA -> computation.ordinary(period, run.frequency, run.id, run.advanceRunId)
                RunKind.ANTICIPO -> computation.advance(period, run.id, advanceCut.cutOf(run.id, run.generalRateBp), enforceCeiling = false)
                RunKind.COMPLEMENTARIA -> computation.complementary(storedAdjustments(run.id))
                RunKind.AGUINALDO, RunKind.BONO14 ->
                    computation.benefit(
                        period,
                        run.kind,
                        run.aguinaldoPart,
                        run.frequency,
                        // The employees chosen for a half are the ones the draft holds; an employee whose standing changed since drops out.
                        if (run.aguinaldoPart == AguinaldoPart.FIRST_HALF || run.aguinaldoPart == AguinaldoPart.SECOND_HALF) {
                            storedEmployees(run.id)
                        } else {
                            null
                        },
                        strict = false,
                        selfRun = run.id,
                    )
            }
        if (computed.lines.isEmpty() && !advance) throw ApiException(PrlErrorCode.PRL_RUN_EMPTY)
        val paidBefore = if (run.kind == RunKind.ORDINARIA) deductions.peopleOf(run).keys else emptySet()
        jdbc
            .sql("DELETE FROM payroll_run_line WHERE tenant_id = :tenant AND run_id = :run")
            .param("tenant", TenantContext.require())
            .param("run", id)
            .update()
        if (computed.lines.isNotEmpty()) insertLines(id, computed.lines)
        // BR-PRL-059: no decision for who is no longer paid.
        if (run.kind == RunKind.ORDINARIA) deductions.pruneDecisions(run, paidBefore, session)
        deductions.writeEstimates(id, computed.isrEstimates, session) // BR-PRL-061: the rule's ISR beside the operator's
        update(
            run,
            "validated_by = :validatedBy, validated_at = :validatedAt, gross = :gross, deductions = :deductions, net = :net, " +
                "employer_cost = :employer, provisions = :provisions, employee_count = :employees, line_count = :lines, " +
                "pending_keys = :pending, roster_fingerprint = :roster, computed_at = :computedAt$CLEAR_LOAD",
            figures(computed) +
                mapOf(
                    "roster" to computed.rosterFingerprint,
                    "computedAt" to computedAt,
                    "validatedBy" to if (advance) null else period.validatedBy,
                    "validatedAt" to if (advance) null else checkNotNull(period.validatedAt).toSqlTimestamp(),
                    "pending" to SqlArrayValue("text", *computed.pendingKeys.toTypedArray()),
                ),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_run.recompute",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to run.number, "gross" to run.gross, "net" to run.net, "lineCount" to run.lineCount),
                after = auditFigures(run.number, run.kind, period, computed, run.aguinaldoPart),
            ),
        )
        return get(id, session)
    }

    /** The labour files a run holds lines of. */
    private fun storedFiles(runId: UUID): List<UUID> = storedEmployees(runId)

    /**
     * BR-PRL-036 rev. (provisional 2026-12-18), UC-PRL-049: a first half's close re-applies the ceiling its preparation used, so an
     * application paid since (which the second half would net) can no longer exceed what the second half still pays. The check is the
     * preparation's own computation on the run's employees, run after [BenefitRunReads.lockForClose] has locked the applications: a file
     * whose applications now exceed `owed - payment` is refused as `PRL_DEDUCTION_CHANGED` (the preparation answers it `PRL_NET_NEGATIVE`).
     */
    internal fun refuseOverCeiling(
        run: Run,
        period: PayrollPeriodService.Stored,
    ) {
        if (run.kind != RunKind.AGUINALDO || run.aguinaldoPart != AguinaldoPart.FIRST_HALF) return
        try {
            computation.benefit(
                period,
                run.kind,
                run.aguinaldoPart,
                run.frequency,
                storedEmployees(run.id),
                strict = false,
                selfRun = run.id,
            )
        } catch (failure: ApiException) {
            if (failure.errorCode != PrlErrorCode.PRL_NET_NEGATIVE) throw failure
            throw ApiException(PrlErrorCode.PRL_DEDUCTION_CHANGED, failure.params)
        }
    }

    private fun storedEmployees(runId: UUID): List<UUID> =
        jdbc
            .sql("SELECT DISTINCT payroll_employee_id FROM payroll_run_line WHERE tenant_id = :tenant AND run_id = :run ORDER BY 1")
            .param("tenant", TenantContext.require())
            .param("run", runId)
            .query(UUID::class.java)
            .list()
            .filterNotNull()

    private fun storedAdjustments(runId: UUID): List<RunAdjustmentRequest> =
        jdbc
            .sql(
                "SELECT payroll_employee_id, amount, adjust_reason FROM payroll_run_line WHERE tenant_id = :tenant AND run_id = :run " +
                    "AND concept = 'AJUSTE' ORDER BY line_no",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ ->
                RunAdjustmentRequest(
                    rs.getObject("payroll_employee_id", UUID::class.java),
                    rs.getLong("amount"),
                    rs.getString("adjust_reason"),
                )
            }.list()

    // ---- UC-PRL-021 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun submit(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
        check: OperatorCheck? = null,
    ): PayrollRunResponse {
        val (run, period) = lockRun(id)
        if (run.status != RunStatus.BORRADOR) throw statusInvalid(run) // E2
        versionCheck(run, expectedVersion)
        requireStamp(run, period)
        requireRoster(run) // E9: the control confirmed and the roster the run was computed on (BR-PRL-076)
        // E9, E10 (RUN-3, BR-PRL-057): a monthly entry saved after the computation, or a line the file's permissions no longer allow.
        monthlyEntries.requireCurrent(run)
        monthlyEntries.requireAllowed(run)
        deductions.requireCurrent(run) // E12, E13 (RUN-4, BR-PRL-058..061): the settlement's deductions, salary advances and ISR entries
        deductions.requireDecided(run) // E14 (BR-PRL-059): every salary advance due has its decision
        // E4: an advance has no entry to size; E8 (RUN-2): its load confirmed by the submitter, its month, account, bank and confirmations.
        if (run.kind ==
            RunKind.ANTICIPO
        ) {
            advanceCut.requireReady(run, period, session.userId)
        } else {
            checkEntrySize(PayrollRunEntry.build(entrySums(id), run.kind))
        }
        // E5, BR-PRL-042, BR-PRL-047 (T-PRL P3): an ordinary run or an advance is not sent while a change or a document of its employees is pending.
        if (run.kind == RunKind.ORDINARIA || run.kind == RunKind.ANTICIPO) {
            val pending = documents.pendingFiles(storedFiles(id), run.periodStart, run.periodEnd)
            if (pending.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_CHANGES_PENDING, mapOf("employees" to pending))
        }
        // E15 to E17 (RUN-5, BR-PRL-062): the operator's cards and report, after every other check and before anything is written.
        val checkedReport = operatorGate.require(run, check, session.userId)
        val round = approvals.submit(Subject(SubjectType.PAYROLL, id), session.userId)
        // BR-PRL-051 (UC-PRL-021 E7): the recipients' snapshot, taken while the run is still BORRADOR; BR-PRL-053: the run's makers.
        lots.takeSnapshot(run, session.userId)
        monthlyEntries.freeze(run) // RUN-3: the month's entries are frozen into the run; their savers are makers of it
        val makers = lots.recordMakers(run)
        // The preparer, the period's validator and the makers are barred from the two steps of the round (BR-PRL-030, BR-PRL-053): the
        // sender is barred by the engine already, the others are noted as editors of the round, so "Por atender" counts only who may take
        // the step.
        (makers + setOfNotNull(run.validatedBy) - session.userId).forEach { approvals.recordEdit(round.id, it) }
        update(
            run,
            "status = 'EN_REVISION', submitted_by = :user, round_id = :round",
            mapOf("user" to session.userId, "round" to round.id),
            session,
        )
        // BR-PRL-062: the report is checked once, after the status update (the database refuses the check on a draft run).
        checkedReport?.let { operatorGate.markChecked(it, session.userId) }
        annexes.freeze(id) // BR-PRL-081: the annex of the submission, after the status update so `submitted_by` is set
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_run.submit",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to run.number, "status" to run.status.name),
                after =
                    mapOf("number" to run.number, "status" to RunStatus.EN_REVISION.name, "round" to round.number) +
                        (checkedReport?.let { mapOf("operatorReport" to it.number) } ?: emptyMap()),
            ),
        )
        return get(id, session)
    }

    // ---- UC-PRL-048 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun review(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): PayrollRunResponse {
        val (run, period) = lockRun(id)
        if (run.status != RunStatus.EN_REVISION) throw statusInvalid(run) // E2
        versionCheck(run, expectedVersion)
        if (session.userId == run.validatedBy) throw ApiException(PrlErrorCode.PRL_APPROVER_IS_VALIDATOR) // E4
        requireStamp(run, period)
        requireRoster(run) // E6
        annexes.requireUnchanged(id) // E7: BR-PRL-081
        // E3: the engine bars the one who sent it and the editors (the preparer).
        approvals.validate(checkNotNull(run.roundId), session.userId)
        update(
            run,
            "status = 'VALIDADA', reviewed_by = :user, reviewed_at = :at",
            mapOf("user" to session.userId, "at" to clock.instant().toSqlTimestamp()),
            session,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_run.review",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to run.number, "status" to run.status.name),
                after = mapOf("number" to run.number, "status" to RunStatus.VALIDADA.name),
            ),
        )
        return get(id, session)
    }

    // ---- UC-PRL-022 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun approve(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): PayrollRunResponse {
        val (run, period) = lockRun(id)
        if (run.status != RunStatus.VALIDADA) throw statusInvalid(run) // E2
        versionCheck(run, expectedVersion)
        if (session.userId == run.validatedBy) throw ApiException(PrlErrorCode.PRL_APPROVER_IS_VALIDATOR) // E4
        requireStamp(run, period)
        requireRoster(run) // E13: before the authorisation below, so this approval's own movements never change the roster it checks
        annexes.requireUnchanged(id) // E14: BR-PRL-081, before anything below authorises a movement
        monthlyEntries.requireCurrent(run) // E13 (RUN-3)
        monthlyEntries.requireAllowed(run)
        deductions.requireCurrent(run) // E15, E16 (RUN-4)
        // E12: the ceilings and the accounts again (BR-PRL-054)
        if (run.kind == RunKind.ANTICIPO) advanceCut.requireReady(run, period, null)
        contributionHolds.refuse(run.id) // BR-PRL-035 (TC-PRL-032-03): a month whose contributions are paid takes no run with them
        // E3: the engine bars the one who sent it, the editors (the preparer and the makers) and the reviewer.
        approvals.approve(checkNotNull(run.roundId), session.userId)
        // BR-PRL-051 (E8): a recipient whose method or bank details moved since the submission is refused, the employees locked in id order.
        val changed = lots.changedRecipients(run)
        if (changed.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_RECIPIENT_CHANGED, mapOf("employees" to changed.take(MAX_LISTED)))
        update(
            run,
            "status = 'APROBADA', approved_by = :user, approved_at = :at",
            mapOf("user" to session.userId, "at" to clock.instant().toSqlTimestamp()),
            session,
        )
        monthlyEntries.integrate(run) // RUN-3: the frozen entries are integrated with the run
        val approved = fresh(run.id)
        // BR-PRL-052: every case marked while the run was VALIDADA goes to the accountant with the approval.
        val held = heldCases.sendMarked(run.id, session.userId).toSet()
        val recipients = lots.recipients(run.id)
        val specs = recipients.filter { it.fileId !in held }.map { PayrollLotService.Spec(it, "RUN", null) }
        var lotNumber: String? = null
        if (run.net == 0L && held.isEmpty()) {
            if (run.kind == RunKind.ANTICIPO) {
                // A zero advance has nothing to pay: it is paid at its approval, with no payment and no lot.
                update(approved, "status = 'PAGADA'", emptyMap(), session)
            } else {
                closeZeroNet(approved, period, session)
            }
        } else if (specs.isNotEmpty()) {
            // BR-PRL-051: the first lot pays every employee but the held ones; a lot of total 0 is paid at once (BR-PRL-031).
            val lot = lots.createLot(approved, lots.lotsOf(run.id).size, specs, session.userId) // after a return the dropped lots count
            lotNumber = lot.number
            if (lot.amount == 0L && run.kind != RunKind.ANTICIPO) lots.postZeroLot(approved, lot, session.userId)
            settleIfDone(run.id, session)
        }
        movements.authoriseWithRun(
            run.id,
            run.periodId,
            run.frequency,
            session.userId,
            held,
            MovementViews.EMPLOYEE_VERIFY in session.permissions,
        )
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_run.approve",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to run.number, "status" to run.status.name),
                after =
                    mapOf(
                        "number" to run.number,
                        "status" to checkNotNull(read(id, false)).status.name,
                        "lot" to lotNumber,
                        "heldCases" to held.size,
                    ),
            ),
        )
        return get(id, session)
    }

    /** The run after the updates of this transaction (each bumps the version by one). */
    private fun fresh(id: UUID): Run = checkNotNull(read(id, false)) { "the run is locked, so it exists" }

    /**
     * UC-PRL-022 (BR-PRL-031, V338:Q5): the one run that still ends `CERRADA` is a run whose total net is 0 and that holds no case: it
     * posts its one `PL` (the NOM and the PROV together, on `PAYROLL_RUN`) at its approval, its approver the closer. The deductions,
     * the loans' balances and the netted applications follow the entry as they did at the old month-end close.
     */
    private fun closeZeroNet(
        run: Run,
        period: PayrollPeriodService.Stored,
        session: CurrentSession,
    ) {
        refuseMissingDimensions(run.id) // BR-PRL-041
        contributionHolds.refuse(run.id) // BR-PRL-035: a month whose contributions are paid takes no run with them
        val changed = loans.lowerForClose(run.id, session.userId) // BR-PRL-046
        if (changed.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_DEDUCTION_CHANGED, mapOf("employees" to changed))
        val netted = benefitReads.lockForClose(run) // BR-PRL-036, BR-PRL-050
        refuseOverCeiling(run, period)
        advanceLedger.requireReconciled(run) // BR-PRL-056: a settlement credits the advances' account only if the books agree
        val entry =
            postings.post(
                PostingCommand(
                    document = DocumentRef(DocumentType.PAYROLL_RUN, run.id),
                    purpose = PostingPurpose.MAIN,
                    type = ENTRY_TYPE,
                    date = run.periodEnd,
                    concept = "Planilla ${run.number} · ${run.periodMonth}".take(MAX_CONCEPT),
                    reference = run.number,
                    lines = entryLines(run),
                    actor = session.userId,
                ),
            )
        update(
            run,
            "status = 'CERRADA', closed_by = :user, closed_at = :at, entry_id = :entry",
            mapOf("user" to session.userId, "at" to clock.instant().toSqlTimestamp(), "entry" to entry.id),
            session,
        )
        benefitReads.markNetted(run, netted, session.userId)
        // BR-PRL-059: the zero-net run has no lot to pay, so its entry settles the salary advances it discounted (T-TRE's seam).
        advances.getIfAvailable()?.settle(run.id, partnersOf(run.id), entry.id, session.userId)
    }

    /** The `partners` ids of the run's employees (a labour file with a line in it). */
    private fun partnersOf(runId: UUID): List<UUID> =
        jdbc
            .sql(
                "SELECT DISTINCT f.employee_id FROM payroll_run_line l JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND " +
                    "f.id = l.payroll_employee_id WHERE l.tenant_id = :tenant AND l.run_id = :run ORDER BY f.employee_id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query(UUID::class.java)
            .list()
            .filterNotNull()

    /**
     * BR-PRL-033, BR-PRL-051: an approved run is `PAGADA` once a lot is paid, none is left to pay and no held case is open. Called by the
     * approval, a payment and a case's release, in the transaction that holds the run.
     */
    internal fun settleIfDone(
        runId: UUID,
        session: CurrentSession,
    ) {
        val run = fresh(runId)
        if (run.status != RunStatus.APROBADA) return
        val all = lots.lotsOf(runId)
        if (all.none { it.status == LotStatus.PAGADO } ||
            all.any { it.status == LotStatus.POR_PAGAR } ||
            heldCases.openCount(runId) > 0
        ) {
            return
        }
        update(run, "status = 'PAGADA'", emptyMap(), session)
    }

    /** A journal entry holds at most 500 lines: a run over many projects answers a code, at its submission and again at its approval. */
    private fun checkEntrySize(groups: List<EntryGroup>) {
        if (groups.size > PayrollRunEntry.MAX_LINES) {
            throw ApiException(PrlErrorCode.PRL_ENTRY_TOO_LARGE, mapOf("lines" to groups.size, "maximum" to PayrollRunEntry.MAX_LINES))
        }
    }

    /**
     * UC-PRL-049 E9 (BR-PRL-041, T-PRL P2): the lines of the run carry a cost centre and a business line, or the close is refused naming
     * the employees. Preparation refuses such a file already; a run computed before P2, or written by the owner role, is caught here.
     */
    private fun refuseMissingDimensions(runId: UUID) {
        val codes =
            jdbc
                .sql(
                    "SELECT DISTINCT f.employee_code FROM payroll_run_line l " +
                        "JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                        "WHERE l.tenant_id = :tenant AND l.run_id = :run AND (l.cost_centre_id IS NULL OR l.business_line_id IS NULL) " +
                        "ORDER BY f.employee_code",
                ).param("tenant", TenantContext.require())
                .param("run", runId)
                .query(String::class.java)
                .list()
        if (codes.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_EMPLOYEE_DIMENSION_MISSING, mapOf("employees" to codes))
    }

    private fun entryLines(run: Run): List<PostingLine> {
        val groups = PayrollRunEntry.build(entrySums(run.id), run.kind)
        checkEntrySize(groups)
        // BR-PRL-041: payroll's own check before the entry is posted; a pair that does not net is a defect, an internal error.
        PayrollRunEntry.checkPairs(groups)
        return groups.map { group ->
            PostingLine(
                accountId =
                    group.accountId
                        ?: systemAccounts.accountFor(group.role)
                        ?: throw ApiException(PrlErrorCode.PRL_SYSTEM_ACCOUNT_MISSING, mapOf("role" to group.role)),
                debit = group.debit,
                credit = group.credit,
                description = "${run.number} · ${group.role}".take(MAX_CONCEPT),
                branchId = group.branchId,
                costCenterId = group.costCentreId,
                businessLineId = group.businessLineId,
                projectId = group.projectId,
            )
        }
    }

    /** A run's lines summed per concept and dimensions: one aggregate over its primary key's range (BR-PRL-031). */
    private fun entrySums(runId: UUID): List<ConceptSum> =
        jdbc
            .sql(
                "SELECT concept, branch_id, cost_centre_id, business_line_id, project_id, salary_advance_account_id, " +
                    "sum(amount) AS amount FROM payroll_run_line " +
                    "WHERE tenant_id = :tenant AND run_id = :run GROUP BY concept, branch_id, cost_centre_id, " +
                    "business_line_id, project_id, salary_advance_account_id " +
                    "ORDER BY concept, branch_id, cost_centre_id, business_line_id, project_id, salary_advance_account_id",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .query { rs, _ ->
                ConceptSum(
                    concept = rs.getString("concept"),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    costCentreId = rs.getObject("cost_centre_id", UUID::class.java),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                    projectId = rs.getObject("project_id", UUID::class.java),
                    amount = rs.getLong("amount"),
                    accountId = rs.getObject("salary_advance_account_id", UUID::class.java),
                )
            }.list()

    // ---- UC-PRL-023 ---------------------------------------------------------------------------------------------------------

    /**
     * A return to draft with a reason (the endpoint's path stays `reject`). The permission depends on the run's status, as a supplier's
     * rejection does: `payroll.review` from `EN_REVISION`, `payroll.approve` from `VALIDADA`, each with the bars of the step it
     * replaces (the reviewer is barred from returning at the approval's step).
     */
    @Transactional
    fun reject(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): PayrollRunResponse {
        // E1 first: a session with neither permission learns nothing about the run and locks nothing.
        if (PrlPermissions.REVIEW !in session.permissions && PrlPermissions.APPROVE !in session.permissions) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PrlPermissions.REVIEW))
        }
        val (run, _) = lockRun(id)
        if (run.status != RunStatus.EN_REVISION && run.status != RunStatus.VALIDADA && run.status != RunStatus.APROBADA) {
            throw statusInvalid(run) // E2
        }
        val needed = if (run.status == RunStatus.EN_REVISION) PrlPermissions.REVIEW else PrlPermissions.APPROVE
        if (needed !in session.permissions) throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to needed))
        versionCheck(run, expectedVersion)
        if (session.userId == run.validatedBy) throw ApiException(PrlErrorCode.PRL_APPROVER_IS_VALIDATOR)
        if (run.status == RunStatus.VALIDADA && session.userId == run.reviewedBy) {
            throw segregationOfDuties(StepKind.APPROVE, RoundRole.VALIDATOR)
        }
        if (run.status == RunStatus.APROBADA) {
            returnApproved(run, session)
        } else {
            approvals.reject(checkNotNull(run.roundId), session.userId, reason)
            // BR-PRL-052: the marks not yet sent are taken back with the return.
            heldCases.removeMarked(run.id, session.userId)
            update(run, "status = 'BORRADOR', reviewed_by = NULL, reviewed_at = NULL$CLEAR_LOAD", emptyMap(), session)
            monthlyEntries.thaw(run.id) // RUN-3 (BR-PRL-057): the month's entries are drafts again
        }
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_run.return",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to run.number, "status" to run.status.name),
                after = mapOf("number" to run.number, "status" to RunStatus.BORRADOR.name, "reason" to reason, "from" to run.status.name),
            ),
        )
        return get(id, session)
    }

    /**
     * UC-PRL-023 (BR-PRL-030, BR-PRL-051): a return from `APROBADA` takes the approval back. Its round stays approved (the engine's
     * rejection is not used), its lots to pay are dropped, nothing was paid and no held case is live; the approver and the reviewer
     * stamps are cleared. The approver, the reviewer, the preparer, the run's own validator and the makers cannot return it.
     */
    private fun returnApproved(
        run: Run,
        session: CurrentSession,
    ) {
        val user = session.userId
        // A maker other than the preparer (who proposed a pay change, recorded a movement) is named as one: his own code and its source.
        lots.makersOf(run.id)[user]?.takeIf { it != "PREPARER" }?.let {
            throw ApiException(PrlErrorCode.PRL_MAKER_NOT_INDEPENDENT, mapOf("role" to "RETURNER", "source" to it))
        }
        // Everyone who acted in the run's round is barred, read from the round's own steps (submitter, editors, reviewer, approver); the
        // run's columns repeat it for the preparer and the stamps; `validatedBy` is the period's validator (who validated the novelties the
        // run rests on, not a step of the round) and is barred at the top of this method.
        approvals
            .history(Subject(SubjectType.PAYROLL, run.id))
            .firstOrNull { it.id == run.roundId }
            ?.steps
            ?.firstOrNull { it.actorId == user && it.kind in BARRED_STEPS }
            ?.let { step ->
                val role =
                    when (step.kind) {
                        StepKind.SUBMIT -> RoundRole.SUBMITTER
                        StepKind.EDIT -> RoundRole.EDITOR
                        StepKind.VALIDATE -> RoundRole.VALIDATOR
                        else -> RoundRole.SUBMITTER // the approver
                    }
                throw segregationOfDuties(StepKind.APPROVE, role)
            }
        if (user == run.approvedBy) throw segregationOfDuties(StepKind.APPROVE, RoundRole.SUBMITTER)
        if (user == run.reviewedBy) throw segregationOfDuties(StepKind.APPROVE, RoundRole.VALIDATOR)
        if (user == run.preparedBy || user == run.submittedBy) throw segregationOfDuties(StepKind.APPROVE, RoundRole.EDITOR)
        lots.makersOf(run.id)[user]?.let {
            throw ApiException(
                PrlErrorCode.PRL_MAKER_NOT_INDEPENDENT,
                mapOf(
                    "role" to "RETURNER",
                    "source" to it,
                ),
            )
        }
        val all = lots.lotsOf(run.id)
        if (all.any { it.status == LotStatus.PAGADO }) {
            throw ApiException(
                PrlErrorCode.PRL_LOT_STATUS_INVALID,
                mapOf(
                    "status" to LotStatus.PAGADO.name,
                ),
            )
        }
        if (heldCases.liveOf(run.id).isNotEmpty()) throw ApiException(PrlErrorCode.PRL_CASES_OPEN)
        dropLots(run, user)
        update(
            run,
            "status = 'BORRADOR', reviewed_by = NULL, reviewed_at = NULL, approved_by = NULL, approved_at = NULL$CLEAR_LOAD",
            emptyMap(),
            session,
        )
        monthlyEntries.thaw(run.id) // RUN-3 (BR-PRL-057)
    }

    /** The run's lots still to pay become `ANULADO`, so that a return or a void follows (BR-PRL-051); each drop is audited. */
    private fun dropLots(
        run: Run,
        actor: UUID,
    ) {
        lots.lockLotsOf(run.id) // the lock order of PayrollLotService.lockLotsOf
        val dropped =
            jdbc
                .sql(
                    "UPDATE payroll_lot SET status = 'ANULADO', updated_at = :now, updated_by = :user, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND run_id = :run AND status = 'POR_PAGAR' RETURNING id, number, amount",
                ).param("now", clock.instant().toSqlTimestamp())
                .param("user", actor)
                .param("tenant", TenantContext.require())
                .param("run", run.id)
                .query { rs, _ -> Triple(rs.getObject("id", UUID::class.java), rs.getString("number"), rs.getLong("amount")) }
                .list()
                .filterNotNull()
                .sortedBy { it.second }
        dropped.forEach { (lotId, number, amount) ->
            audit.write(
                AuditEvent(
                    actor = AuditActor.User(actor),
                    action = "payroll_lot.drop",
                    entityType = "payroll_lot",
                    entityId = lotId,
                    before = mapOf("number" to number, "status" to LotStatus.POR_PAGAR.name, "amount" to amount),
                    after = mapOf("number" to number, "status" to LotStatus.ANULADO.name, "run" to run.number),
                ),
            )
        }
    }

    // ---- UC-PRL-024 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun discard(
        id: UUID,
        expectedVersion: Long,
        session: CurrentSession,
    ): PayrollRunResponse {
        val (run, _) = lockRun(id)
        if (run.status != RunStatus.BORRADOR) throw statusInvalid(run) // E2
        versionCheck(run, expectedVersion)
        update(run, "status = 'DESCARTADA'", emptyMap(), session)
        monthlyEntries.thaw(run.id) // RUN-3 (BR-PRL-057): no entry stays frozen into a discarded run (none should: a draft holds none)
        advances.getIfAvailable()?.release(run.id, session.userId) // BR-PAY-054: the salary advances it decided are offered again
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_run.discard",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to run.number, "status" to run.status.name),
                after = mapOf("number" to run.number, "status" to RunStatus.DESCARTADA.name),
            ),
        )
        return get(id, session)
    }

    // ---- UC-PRL-025 ---------------------------------------------------------------------------------------------------------

    @Transactional
    fun void(
        id: UUID,
        expectedVersion: Long,
        reason: String,
        session: CurrentSession,
    ): PayrollRunResponse {
        val (run, _) = lockRun(id)
        refuseVoidByAuthor(DocumentType.PAYROLL_RUN, run.preparedBy, session.userId) // E2, BR-APR-007: the preparer
        // BR-APR-007, BR-PRL-032: the closer, who recorded the entry, too (the database proves both).
        if (run.status == RunStatus.CERRADA) refuseVoidByAuthor(DocumentType.PAYROLL_RUN, checkNotNull(run.closedBy), session.userId)
        if (run.status == RunStatus.PAGADA) throw ApiException(PrlErrorCode.PRL_RUN_PAID) // E3
        if (run.status != RunStatus.APROBADA && run.status != RunStatus.CERRADA) throw statusInvalid(run)
        versionCheck(run, expectedVersion)
        if (run.status == RunStatus.APROBADA) {
            // BR-PRL-032, BR-PRL-051: a paid lot's payment is voided first; the lots still to pay are dropped; no held case stays open.
            if (lots.lotsOf(run.id).any { it.status == LotStatus.PAGADO }) throw ApiException(PrlErrorCode.PRL_RUN_PAID)
            if (heldCases.liveOf(run.id).isNotEmpty()) throw ApiException(PrlErrorCode.PRL_CASES_OPEN)
            dropLots(run, session.userId)
        }
        if (run.aguinaldoPart == AguinaldoPart.FIRST_HALF) refuseWhileSecondHalfLive(run) // E4, BR-PRL-036
        var netted = emptyList<BenefitRunReads.Application>()
        if (run.status == RunStatus.CERRADA) {
            // BR-PRL-035: only a closed run carries the month's contributions; the void of one approved and not yet closed carried nothing.
            contributionHolds.refuse(run.id)
            // BR-PRL-032 (T-PRL P3): each loan the close lowered gets its instalment back.
            loans.restoreForVoid(id, checkNotNull(run.closedAt), session.userId)
            // BR-PRL-036 (T-PRL P4): the applications the run netted are locked (id order, after the loans) to be freed below.
            netted = benefitReads.lockNetted(id)
            postings.voidFor(DocumentRef(DocumentType.PAYROLL_RUN, id), reason, session.userId)
            // BR-PRL-059: the entry that settled the run's salary advances is void, so they are open again before the release below.
            run.entryId?.let { advances.getIfAvailable()?.unsettle(it, session.userId) }
        }
        update(
            run,
            "status = 'ANULADA', void_reason = :reason, voided_at = :at, voided_by = :user",
            mapOf("reason" to reason, "at" to clock.instant().toSqlTimestamp(), "user" to session.userId),
            session,
        )
        monthlyEntries.thaw(run.id) // RUN-3 (BR-PRL-057): the month's entries are drafts again for the next run
        advances.getIfAvailable()?.release(run.id, session.userId) // BR-PAY-054
        // The run is ANULADA first, then its applications are freed (BR-PRL-036): the database allows a netted run only while live.
        benefitReads.release(run, netted, session.userId)
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "payroll_run.void",
                entityType = ENTITY,
                entityId = id,
                before = mapOf("number" to run.number, "status" to run.status.name),
                after =
                    mapOf(
                        "number" to run.number,
                        "status" to RunStatus.ANULADA.name,
                        "reason" to reason,
                        "gross" to run.gross,
                        "from" to run.status.name,
                    ),
                severity = AuditSeverity.WARNING,
            ),
        )
        return get(id, session)
    }

    /** A first half stays while a live second half of its year follows it (the period's lock, taken by [lockRun], serialises them). */
    private fun refuseWhileSecondHalfLive(run: Run) {
        jdbc
            .sql(
                "SELECT DISTINCT r2.id FROM payroll_run_line l JOIN payroll_run_line l2 ON l2.tenant_id = l.tenant_id " +
                    "AND l2.payroll_employee_id = l.payroll_employee_id AND l2.concept = 'AGUINALDO_PAGO' " +
                    "JOIN payroll_run r2 ON r2.tenant_id = l2.tenant_id AND r2.id = l2.run_id AND r2.id <> l.run_id " +
                    "AND r2.kind = 'AGUINALDO' AND r2.aguinaldo_part = 'SECOND_HALF' " +
                    "AND r2.status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA') " +
                    "AND extract(year FROM r2.period_end) = extract(year FROM CAST(:periodEnd AS date)) " +
                    "WHERE l.tenant_id = :tenant AND l.run_id = :run AND l.concept = 'AGUINALDO_PAGO' ORDER BY r2.id LIMIT 1",
            ).param("tenant", TenantContext.require())
            .param("run", run.id)
            .param("periodEnd", run.periodEnd)
            .query(UUID::class.java)
            .optional()
            .ifPresent { throw ApiException(PrlErrorCode.PRL_BENEFIT_HALF_IN_USE, mapOf("run" to it.toString())) }
    }

    // ---- shared -------------------------------------------------------------------------------------------------------------

    /**
     * The live settlement that nets the advance [advanceId] (BR-PRL-021), held `FOR SHARE`; null when none. A settlement of a later month that
     * nets part of the advance as a carried balance (BR-PRL-056) counts too.
     */
    internal fun liveSettlementOf(advanceId: UUID): UUID? =
        jdbc
            .sql(
                "SELECT id FROM payroll_run WHERE tenant_id = :tenant AND advance_run_id = :advance " +
                    "AND status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA') ORDER BY id LIMIT 1 FOR SHARE",
            ).param("tenant", TenantContext.require())
            .param("advance", advanceId)
            .query(UUID::class.java)
            .optional()
            .orElse(null)
            ?: jdbc
                .sql(
                    "SELECT s.id FROM payroll_run s JOIN payroll_period sp ON sp.tenant_id = s.tenant_id AND sp.id = s.period_id " +
                        "JOIN payroll_run a ON a.tenant_id = s.tenant_id AND a.id = :advance " +
                        "JOIN payroll_period ap ON ap.tenant_id = a.tenant_id AND ap.id = a.period_id " +
                        "WHERE s.tenant_id = :tenant AND s.kind = 'ORDINARIA' " +
                        "AND s.status IN ('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA') " +
                        "AND sp.period_month > ap.period_month AND EXISTS (SELECT 1 FROM payroll_run_line l " +
                        "JOIN payroll_run_line b ON b.tenant_id = l.tenant_id AND b.run_id = a.id AND b.concept = 'ANTICIPO' " +
                        "AND b.payroll_employee_id = l.payroll_employee_id " +
                        "WHERE l.tenant_id = s.tenant_id AND l.run_id = s.id AND l.concept = 'ANTICIPO_APLICADO') " +
                        "ORDER BY s.id LIMIT 1 FOR SHARE OF s",
                ).param("tenant", TenantContext.require())
                .param("advance", advanceId)
                .query(UUID::class.java)
                .optional()
                .orElse(null)

    /** The period `FOR NO KEY UPDATE`, then the run (the lock order, the migration's header); 404 when the run is not the company's. */
    internal fun lockRun(id: UUID): Pair<Run, PayrollPeriodService.Stored> {
        val (periodId, settlement) =
            jdbc
                .sql("SELECT period_id, kind, frequency FROM payroll_run WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", id)
                .query { rs, _ ->
                    rs.getObject("period_id", UUID::class.java) to
                        (rs.getString("kind") == RunKind.ORDINARIA.name && rs.getString("frequency") == PayFrequency.MENSUAL_ANTICIPO.name)
                }.optional()
                .orElse(null) ?: throw notFound()
        val period = checkNotNull(periods.stored(periodId, lock = true)) { "a run's period exists" }
        // The lock order of a settlement (BR-PRL-021): its period, then the month's advance FOR SHARE, then its own rows, never its own
        // rows before the advance: the void of the advance's payment holds the advance and then reads the settlement.
        if (settlement) lockMonthAdvance(period.month)
        val run = read(id, lock = true) ?: throw notFound()
        return run to period
    }

    internal fun read(
        id: UUID,
        lock: Boolean,
    ): Run? =
        jdbc
            .sql("$SELECT WHERE r.tenant_id = :tenant AND r.id = :id" + if (lock) " FOR NO KEY UPDATE OF r" else "")
            .param("tenant", TenantContext.require())
            .param("id", id)
            .query { rs, _ -> runOf(rs) }
            .optional()
            .orElse(null)

    private fun requireValidated(period: PayrollPeriodService.Stored) {
        if (period.status != NoveltyStatus.VALIDADO) {
            throw ApiException(PrlErrorCode.PRL_NOVELTIES_NOT_VALIDATED, mapOf("status" to period.status.name))
        }
    }

    /** A run computed on a validation that no longer stands is recomputed first (BR-PRL-030). */
    private fun requireStamp(
        run: Run,
        period: PayrollPeriodService.Stored,
    ) {
        if (run.kind == RunKind.ANTICIPO) return // reads no novelty: nothing it rests on can go stale
        requireValidated(period)
        if (period.validatedBy != run.validatedBy || period.validatedAt != run.validatedAt) {
            throw ApiException(PrlErrorCode.PRL_NOVELTIES_NOT_VALIDATED, mapOf("status" to "REVALIDADO"))
        }
    }

    /** The runs the "Control de personal" gate covers (BR-PRL-076): the ordinary run and the advance. The others keep their own selection. */
    private fun gated(kind: RunKind): Boolean = kind == RunKind.ORDINARIA || kind == RunKind.ANTICIPO

    /**
     * BR-PRL-076, the gate of the submission, the review and the approval: the fortnight's control is confirmed with its three
     * declarations current and nothing pending, and the roster the run was computed on is still the fortnight's roster. The second is the
     * run's own comparison: a run nobody recomputed after the roster moved is refused even when HR declared and confirmed again in between
     * (`ROSTER_CHANGED`). The control's refusals come first (`DECLARATION_MISSING`, `DECLARATION_STALE`, `HR_PENDING`, `NOT_CONFIRMED`,
     * `ROSTER_CHANGED` of the confirmation itself). A benefit or complementary run is outside the gate.
     */
    private fun requireRoster(run: Run) {
        if (!gated(run.kind)) return
        control.requireConfirmed(run.periodId, run.frequency)
        if (run.rosterFingerprint != control.roster(run.periodId, run.frequency).fingerprint) {
            throw PersonnelControlGate.notConfirmed(Refusal(ControlRefusal.ROSTER_CHANGED, emptyList()))
        }
    }

    internal fun versionCheck(
        run: Run,
        expected: Long,
    ) {
        if (run.version != expected) throw ApiException(GenericErrorCode.VERSION_CONFLICT, mapOf("current" to run.version))
    }

    internal fun update(
        run: Run,
        set: String,
        params: Map<String, Any?>,
        session: CurrentSession,
    ) {
        val updated =
            jdbc
                .sql(
                    "UPDATE payroll_run SET $set, updated_at = :updatedAt, updated_by = :updatedBy, version = version + 1 " +
                        "WHERE tenant_id = :tenant AND id = :id AND version = :version",
                ).params(params)
                .param("updatedAt", clock.instant().toSqlTimestamp())
                .param("updatedBy", session.userId)
                .param("tenant", TenantContext.require())
                .param("id", run.id)
                .param("version", run.version)
                .update()
        check(updated == 1) { "the run is locked, so its version is the one read" }
    }

    internal fun figures(computed: Computation): Map<String, Any?> =
        mapOf(
            "gross" to computed.gross,
            "deductions" to computed.deductions,
            "net" to computed.net,
            "employer" to computed.employerCost,
            "provisions" to computed.provisions,
            "employees" to computed.employeeCount,
            "lines" to computed.lines.size,
        )

    private fun auditFigures(
        number: String,
        kind: RunKind,
        period: PayrollPeriodService.Stored,
        computed: Computation,
        part: AguinaldoPart? = null,
    ): Map<String, Any?> =
        mapOf(
            "number" to number,
            "kind" to kind.name,
            "aguinaldoPart" to part?.name,
            "period" to "${period.month} ${period.kind}",
            "gross" to computed.gross,
            "deductions" to computed.deductions,
            "net" to computed.net,
            "employerCost" to computed.employerCost,
            "provisions" to computed.provisions,
            "employees" to computed.employeeCount,
            "lines" to computed.lines.size,
            "pendingKeys" to computed.pendingKeys,
        )

    /** One statement for every line of a run: the lines' arrays unnested, the database's guard and its commit check run after. */
    internal fun insertLines(
        runId: UUID,
        rows: List<RunLineRow>,
    ) {
        jdbc
            .sql(
                "INSERT INTO payroll_run_line (tenant_id, run_id, line_no, payroll_employee_id, concept, quantity, amount, branch_id, " +
                    "cost_centre_id, business_line_id, project_id, adjust_reason, salary_changed, salary_advance_id, " +
                    "salary_advance_number, salary_advance_account_id) " +
                    "SELECT :tenant, :run, u.line_no, u.file, u.concept, u.quantity, u.amount, u.branch, u.cc, u.bl, " +
                    "u.project, u.reason, " +
                    "u.changed, u.advance, u.advanceNumber, u.advanceAccount FROM unnest(:lineNo, :file, :concept, :quantity, :amount, " +
                    ":branch, :cc, :bl, :project, :reason, :changed, :advance, :advanceNumber, :advanceAccount) " +
                    "AS u(line_no, file, concept, quantity, amount, branch, cc, bl, project, reason, changed, advance, advanceNumber, " +
                    "advanceAccount)",
            ).param("tenant", TenantContext.require())
            .param("run", runId)
            .param("lineNo", sqlArray("int4", rows.indices.map { it + 1 }))
            .param("file", sqlArray("uuid", rows.map { it.fileId }))
            .param("concept", sqlArray("text", rows.map { it.concept }))
            .param("quantity", sqlArray("int8", rows.map { it.quantity }))
            .param("amount", sqlArray("int8", rows.map { it.amount }))
            .param("branch", sqlArray("uuid", rows.map { it.branchId }))
            .param("cc", sqlArray("uuid", rows.map { it.costCentreId }))
            .param("bl", sqlArray("uuid", rows.map { it.businessLineId }))
            .param("project", sqlArray("uuid", rows.map { it.projectId }))
            .param("reason", sqlArray("text", rows.map { it.adjustReason }))
            .param("changed", sqlArray("bool", rows.map { it.salaryChanged }))
            .param("advance", sqlArray("uuid", rows.map { it.salaryAdvanceId }))
            .param("advanceNumber", sqlArray("text", rows.map { it.salaryAdvanceNumber }))
            .param("advanceAccount", sqlArray("uuid", rows.map { it.salaryAdvanceAccountId }))
            .update()
    }

    /** An array parameter whose elements may be null (the dimensions): the driver takes the `Object[]` as it is. */
    @Suppress("UNCHECKED_CAST")
    private fun sqlArray(
        type: String,
        values: List<Any?>,
    ) = SqlArrayValue(type, *(values.toTypedArray() as Array<Any>))

    private fun itemOf(
        run: Run,
        names: Map<UUID, String>,
    ) = PayrollRunItem(
        id = run.id,
        number = run.number,
        periodId = run.periodId,
        periodMonth = run.periodMonth.toString(),
        periodKind = run.periodKind,
        periodStart = run.periodStart,
        periodEnd = run.periodEnd,
        kind = run.kind,
        aguinaldoPart = run.aguinaldoPart,
        frequency = run.frequency,
        status = run.status,
        preparedBy = run.preparedBy,
        preparedByName = names[run.preparedBy],
        reviewedBy = run.reviewedBy,
        approvedBy = run.approvedBy,
        closedBy = run.closedBy,
        gross = run.gross,
        deductions = run.deductions,
        net = run.net,
        employerCost = run.employerCost,
        provisions = run.provisions,
        employeeCount = run.employeeCount,
        lineCount = run.lineCount,
        stale = run.stale,
        entryNumber = run.entryNumber,
        version = run.version,
    )

    private fun mayRead(session: CurrentSession) {
        val codes =
            listOf(
                PrlPermissions.READ,
                PrlPermissions.PREPARE,
                PrlPermissions.REVIEW,
                PrlPermissions.APPROVE,
                PrlPermissions.PAY,
                PrlPermissions.VOID,
            )
        if (codes.none { it in session.permissions }) {
            throw ApiException(AccessErrorCode.AUTH_FORBIDDEN, mapOf("permission" to PrlPermissions.READ))
        }
    }

    private fun refer(field: String) =
        ApiException(GenericErrorCode.VALIDATION_FAILED, fieldErrors = listOf(FieldError(field, FieldErrorCode.REFERENCE_NOT_FOUND)))

    internal fun statusInvalid(run: Run) = ApiException(PrlErrorCode.PRL_RUN_STATUS_INVALID, mapOf("status" to run.status.name))

    internal fun notFound() = ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)

    private fun runOf(rs: ResultSet): Run =
        Run(
            id = rs.getObject("id", UUID::class.java),
            number = rs.getString("number"),
            periodId = rs.getObject("period_id", UUID::class.java),
            periodEnd = rs.getObject("period_end", LocalDate::class.java),
            kind = RunKind.valueOf(rs.getString("kind")),
            aguinaldoPart = rs.getString("aguinaldo_part")?.let(AguinaldoPart::valueOf),
            frequency = PayFrequency.valueOf(rs.getString("frequency")),
            status = RunStatus.valueOf(rs.getString("status")),
            preparedBy = rs.getObject("prepared_by", UUID::class.java),
            validatedBy = rs.getObject("validated_by", UUID::class.java),
            validatedAt = rs.instantOrNull("validated_at"),
            advanceRunId = rs.getObject("advance_run_id", UUID::class.java),
            submittedBy = rs.getObject("submitted_by", UUID::class.java),
            roundId = rs.getObject("round_id", UUID::class.java),
            reviewedBy = rs.getObject("reviewed_by", UUID::class.java),
            reviewedAt = rs.instantOrNull("reviewed_at"),
            approvedBy = rs.getObject("approved_by", UUID::class.java),
            approvedAt = rs.instantOrNull("approved_at"),
            closedBy = rs.getObject("closed_by", UUID::class.java),
            closedAt = rs.instantOrNull("closed_at"),
            entryId = rs.getObject("entry_id", UUID::class.java),
            voidReason = rs.getString("void_reason"),
            voidedAt = rs.instantOrNull("voided_at"),
            voidedBy = rs.getObject("voided_by", UUID::class.java),
            gross = rs.getLong("gross"),
            deductions = rs.getLong("deductions"),
            net = rs.getLong("net"),
            employerCost = rs.getLong("employer_cost"),
            provisions = rs.getLong("provisions"),
            employeeCount = rs.getInt("employee_count"),
            lineCount = rs.getInt("line_count"),
            pendingKeys = (rs.getArray("pending_keys").array as Array<*>).map { it as String },
            version = rs.getLong("version"),
            periodKind = PayrollPeriodKind.valueOf(rs.getString("period_kind")),
            periodMonth = YearMonth.from(rs.getObject("period_month", LocalDate::class.java)),
            periodStart = rs.getObject("period_start", LocalDate::class.java),
            periodStatus = NoveltyStatus.valueOf(rs.getString("period_status")),
            periodValidatedBy = rs.getObject("period_validated_by", UUID::class.java),
            periodValidatedAt = rs.instantOrNull("period_validated_at"),
            entryNumber = rs.getString("entry_number"),
            bankAccountId = rs.getObject("bank_account_id", UUID::class.java),
            generalRateBp = rs.getInt("general_rate_bp"),
            advanceAccountId = rs.getObject("advance_account_id", UUID::class.java),
            excessConfirmed = rs.getBoolean("excess_confirmed"),
            zeroConfirmed = rs.getBoolean("zero_confirmed"),
            monthConfirmed = rs.getBoolean("month_confirmed"),
            loadConfirmedBy = rs.getObject("load_confirmed_by", UUID::class.java),
            loadConfirmedAt = rs.instantOrNull("load_confirmed_at"),
            loadStamp = rs.getString("load_stamp"),
            computedAt = checkNotNull(rs.instantOrNull("computed_at")),
            rosterFingerprint = rs.getString("roster_fingerprint"),
        )

    companion object {
        private val BARRED_STEPS = setOf(StepKind.SUBMIT, StepKind.EDIT, StepKind.VALIDATE, StepKind.APPROVE)

        const val ENTITY = "payroll_run"
        const val DEFAULT_RATE_BP = 5_000
        const val STATUS = "status"
        const val KIND = "kind"
        const val PERIOD_ID = "periodId"
        const val YEAR = "year"
        private const val FREQUENCY = "frequency"
        private const val LIVE = "('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA')"
        private const val ADJUSTMENTS = "adjustments"
        private const val NUMBER_SERIES = "NOM"
        private const val ENTRY_TYPE = "PL"
        private const val MAX_CONCEPT = 200
        private const val MAX_LISTED = 100
        private const val CLEAR_LOAD = ", load_confirmed_by = NULL, load_confirmed_at = NULL, load_stamp = NULL"
        private const val SELECT =
            "SELECT r.id, r.number, r.period_id, r.period_end, r.kind, r.aguinaldo_part, r.frequency, r.status, r.prepared_by, " +
                "r.validated_by, r.validated_at, r.advance_run_id, r.submitted_by, r.round_id, r.reviewed_by, " +
                "r.reviewed_at, r.approved_by, r.approved_at, " +
                "r.closed_by, r.closed_at, r.entry_id, r.void_reason, " +
                "r.voided_at, " +
                "r.voided_by, r.gross, r.deductions, r.net, r.employer_cost, r.provisions, r.employee_count, r.line_count, " +
                "r.pending_keys, r.version, p.kind AS period_kind, p.period_month, p.start_date AS period_start, " +
                "p.novelty_status AS period_status, p.validated_by AS period_validated_by, p.validated_at AS period_validated_at, " +
                "e.number AS entry_number, r.bank_account_id, COALESCE(r.computed_at, r.created_at) AS computed_at, " +
                "r.roster_fingerprint, " +
                "r.general_rate_bp, r.advance_account_id, r.excess_confirmed, " +
                "r.zero_confirmed, r.month_confirmed, r.load_confirmed_by, r.load_confirmed_at, r.load_stamp FROM payroll_run r " +
                "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                "LEFT JOIN journal_entry e ON e.tenant_id = r.tenant_id AND e.id = r.entry_id"
    }
}
