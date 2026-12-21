package com.bbacore.payroll.prl

import com.bbacore.payroll.api.SalaryAdvanceDecision
import com.bbacore.payroll.api.SalaryAdvances
import com.bbacore.payroll.prl.hr.DateSpan
import com.bbacore.payroll.prl.hr.PersonnelControl
import com.bbacore.payroll.prl.hr.PersonnelRoster
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.FieldError
import com.bbacore.platform.api.error.FieldErrorCode
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.tax.api.LegalParameter
import com.bbacore.tax.api.LegalParameters
import org.springframework.beans.factory.ObjectProvider
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.math.BigInteger
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** One line of a run as it is inserted: the calculator's concept placed on a labour file's dimensions (BR-PRL-031). */
internal class RunLineRow(
    val fileId: UUID,
    val concept: String,
    val quantity: Long?,
    val amount: Long,
    val branchId: UUID,
    val costCentreId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    val adjustReason: String? = null,
    val salaryChanged: Boolean = false,
    /** BR-PRL-059: only an `ANTICIPO_EXTRAORDINARIO` line names its salary advance: its id, number and the account its payment debited. */
    val salaryAdvanceId: UUID? = null,
    val salaryAdvanceNumber: String? = null,
    val salaryAdvanceAccountId: UUID? = null,
)

/** A run's lines with the figures the run row stores (the database proves them again at commit, BR-PRL-030). */
internal class Computation(
    val lines: List<RunLineRow>,
    val pendingKeys: List<String>,
    /** The fingerprint of the roster the lines were computed on (BR-PRL-076): set by an `ORDINARIA` run and an `ANTICIPO`, null for the rest. */
    val rosterFingerprint: String? = null,
    /** BR-PRL-061: the rule's ISR for each file that has an operator's entry in the run, kept beside the typed amount as its `estimated`. */
    val isrEstimates: Map<UUID, Long> = emptyMap(),
) {
    val gross: Long = lines.filter { it.concept in GROSS }.sumOf { it.amount }
    val deductions: Long = lines.filter { it.concept in DEDUCTIONS }.sumOf { it.amount }
    val net: Long = gross - deductions
    val employerCost: Long = lines.filter { it.concept in EMPLOYER }.sumOf { it.amount }
    val provisions: Long = lines.filter { it.concept in PROVISIONS }.sumOf { it.amount }
    val employeeCount: Int = lines.map { it.fileId }.distinct().size

    companion object {
        val GROSS =
            setOf(
                PayrollCalculator.SALARIO,
                PayrollCalculator.AUSENCIA,
                PayrollCalculator.RELEVO_ORDINARIO,
                PayrollCalculator.HORAS_EXTRA,
                PayrollCalculator.HORAS_DOBLES,
                PayrollCalculator.VACACION,
                PayrollCalculator.BONIFICACION,
                PayrollCalculator.COMISION,
                PayrollCalculator.BONO_EXTRA,
                PayrollCalculator.INCENTIVO_PRODUCTIVIDAD,
                PayrollCalculator.AGUINALDO_PAGO,
                PayrollCalculator.BONO14_PAGO,
                PayrollCalculator.APLICACION_NETEADA,
                "AJUSTE",
                PayrollCalculator.ANTICIPO,
            )
        val DEDUCTIONS =
            setOf(
                PayrollCalculator.IGSS_LABORAL,
                PayrollCalculator.ISR,
                PayrollCalculator.ANTICIPO_APLICADO,
                PayrollCalculator.PRESTAMO_ABONO,
                PayrollCalculator.CUOTA_ASOCIACION,
                PayrollCalculator.RETENCION_JUDICIAL,
                PayrollCalculator.ANTICIPO_EXTRAORDINARIO,
            )
        val EMPLOYER = setOf(PayrollCalculator.IGSS_PATRONAL, PayrollCalculator.INTECAP, PayrollCalculator.IRTRA)
        val PROVISIONS =
            setOf(
                PayrollCalculator.PROVISION_AGUINALDO,
                PayrollCalculator.PROVISION_BONO14,
                PayrollCalculator.PROVISION_SEVERANCE,
                PayrollCalculator.PROVISION_VACATION,
            )

        /** The order a concept's lines follow within an employee. */
        val ORDER =
            listOf(
                PayrollCalculator.SALARIO,
                PayrollCalculator.AUSENCIA,
                PayrollCalculator.RELEVO_ORDINARIO,
                PayrollCalculator.HORAS_EXTRA,
                PayrollCalculator.HORAS_DOBLES,
                PayrollCalculator.VACACION,
                PayrollCalculator.BONIFICACION,
                PayrollCalculator.COMISION,
                PayrollCalculator.BONO_EXTRA,
                PayrollCalculator.INCENTIVO_PRODUCTIVIDAD,
                PayrollCalculator.AGUINALDO_PAGO,
                PayrollCalculator.BONO14_PAGO,
                PayrollCalculator.APLICACION_NETEADA,
                "AJUSTE",
                PayrollCalculator.ANTICIPO,
                PayrollCalculator.IGSS_LABORAL,
                PayrollCalculator.ISR,
                PayrollCalculator.ANTICIPO_APLICADO,
                PayrollCalculator.PRESTAMO_ABONO,
                PayrollCalculator.CUOTA_ASOCIACION,
                PayrollCalculator.RETENCION_JUDICIAL,
                PayrollCalculator.ANTICIPO_EXTRAORDINARIO,
                PayrollCalculator.IGSS_PATRONAL,
                PayrollCalculator.INTECAP,
                PayrollCalculator.IRTRA,
                PayrollCalculator.PROVISION_AGUINALDO,
                PayrollCalculator.PROVISION_BONO14,
                PayrollCalculator.PROVISION_SEVERANCE,
                PayrollCalculator.PROVISION_VACATION,
            )
    }
}

/**
 * UC-PRL-017 step 3 (BR-PRL-024..029): the reads of a computation, each one set-based (the labour files of the frequency with their
 * salary in force, the period's attendance and novedades, the year to date of the employees, the legal parameters at the period's
 * end), and the pure [PayrollCalculator] run per employee. Joins the caller's transaction; the caller holds the period.
 */
@Component
internal class PayrollRunComputation(
    private val jdbc: JdbcClient,
    private val legal: LegalParameters,
    private val settings: PayrollSettingsService,
    private val documents: StaffDocumentService,
    private val benefitReads: BenefitRunReads,
    private val control: PersonnelControl,
    private val salaryAdvances: ObjectProvider<SalaryAdvances>,
) {
    private class FileRow(
        val id: UUID,
        /** The `partners` employee's id: what the salary advances seam knows the person by (T-TRE). */
        val partnerId: UUID,
        val code: String,
        val guard: Boolean,
        val hireDate: LocalDate,
        val terminationDate: LocalDate?,
        /** The last day the run pays (BR-PRL-075): the termination, or the day before a suspension in force on the cut-off begins. */
        val payEnd: LocalDate?,
        val branchId: UUID,
        val costCentreId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
        var salary: Long?,
        val changed: Boolean,
        /** BR-PRL-073: the backed absence adjustment of the period (`SALARIO_FIJO`), in cents. */
        val absenceAdjustment: Long = 0,
        /** BR-PRL-073: the spans of a guard's live IGSS suspensions; no attendance counts inside them. */
        val suspensionSpans: List<DateSpan> = emptyList(),
    )

    /**
     * BR-PRL-073, V338:Q7-SUSP: the days (thousandths) of a guard's live suspensions inside the days he is paid (from the period's start or his
     * hire to his pay end): not paid, so each is an absence day at salary / 30. His attendance in them is already dropped, so no day counts twice.
     */
    private fun suspendedDays(
        file: FileRow,
        start: LocalDate,
        end: LocalDate,
    ): Long {
        val from = maxOf(start, file.hireDate)
        val to = file.payEnd?.let { minOf(end, it) } ?: end
        return file.suspensionSpans.sumOf { span ->
            maxOf(0L, minOf(span.to, to).toEpochDay() - maxOf(span.from, from).toEpochDay() + 1)
        } * 1_000
    }

    /**
     * What an `ORDINARIA` run holds for [period] and [frequency]: BR-PRL-024..029 over every active labour file of the frequency. For a
     * `MENSUAL_ANTICIPO` settlement [advanceRunId] is the month's `PAGADA` advance, which each file it paid nets as an
     * `ANTICIPO_APLICADO` deduction (BR-PRL-021, BR-PRL-026); null settles the month whole. A file the advance paid is in the run
     * even if its frequency changed since (the advance is netted in full, whatever happened to the file).
     */
    fun ordinary(
        period: PayrollPeriodService.Stored,
        frequency: PayFrequency,
        selfRun: UUID?,
        advanceRunId: UUID? = null,
        onlyFile: UUID? = null,
        salaryOverride: Long? = null,
    ): Computation {
        val facts =
            PeriodFacts(
                start = period.startDate,
                end = period.endDate,
                monthly = period.kind == PayrollPeriodKind.MES,
                closesMonth = period.kind != PayrollPeriodKind.Q1,
            )
        val used = mutableListOf<LegalParameter>()
        val parameters = parameters(period, facts.closesMonth, used)
        val advances = advanceRunId?.let { advancePaid(it) }.orEmpty()
        // T-PRL-RUN RUN-1 (UC-PRL-077): a held case's lines are one employee's, at the previous salary when the outcome says so.
        // BR-PRL-075: the staff are the roster's, read once; its fingerprint is the one the run stores (BR-PRL-076).
        val roster = control.roster(period.id, frequency)
        val files =
            files(period, frequency, selfRun, period.startDate, advances.keys, roster)
                .filter { onlyFile == null || it.id == onlyFile }
                .onEach { if (salaryOverride != null) it.salary = salaryOverride }
        requireDimensions(files.filter { it.salary != null })
        val attendance = attendance(period.id)
        val novelties = novelties(period.id)
        val ytd = if (facts.closesMonth) yearToDate(period, selfRun) else emptyMap()
        // T-PRL P3: the standing concepts, the loans' instalments and the fees (only the run that closes the month pays them), and the
        // approved staff documents' absence days of the period (every ordinary run).
        val fileIds = files.map { it.id }
        val closing = if (facts.closesMonth) concepts(fileIds, period) else emptyMap()
        // T-PRL-RUN RUN-3 (BR-PRL-057): a fixed-salary file's monthly entry of the closing period replaces its standing extra bonus and
        // productivity and is its only source of overtime hours; a file with none keeps the standing values and has no overtime.
        val entries = if (facts.closesMonth) monthlyEntries(period.id, fileIds) else emptyMap()
        val loans = if (facts.closesMonth) loanInstalments(fileIds) else emptyMap()
        // T-PRL-RUN RUN-4 (BR-PRL-058, BR-PRL-060, BR-PRL-061): the settlement's own deductions and the operator's ISR, saved against this run.
        val deductions = if (facts.closesMonth && selfRun != null) deductionRows(selfRun, fileIds) else emptyMap()
        val isrEntries = if (facts.closesMonth && selfRun != null) isrRows(selfRun, fileIds) else emptyMap()
        val estimates = mutableMapOf<UUID, Long>()
        val badLoans = sortedSetOf<String>()
        // BR-PRL-059: the salary advances this run discounts, by the employee's `partners` id: T-TRE's decisions of the run, read with no lock
        // (the caller holds the run). Nothing before the run exists (a creation has no decisions) or with no implementation of the seam wired.
        val discounted =
            if (facts.closesMonth && selfRun != null) {
                salaryAdvances
                    .getIfAvailable()
                    ?.open(files.map { it.partnerId }, selfRun)
                    ?.filter { it.decision == SalaryAdvanceDecision.DESCONTAR }
                    ?.groupBy { it.employeeId }
                    .orEmpty()
            } else {
                emptyMap()
            }
        val documentDays =
            documents
                .approvedDays(
                    period.startDate,
                    period.endDate,
                    leaveAdjusted = true,
                ).groupBy({ it.fileId }, { it.days })
                .mapValues { it.value.sum() }
        // BR-PRL-056: the balance each file carries from the earlier months is netted first, with the month's own advance, under the same cap.
        val carried = if (frequency == PayFrequency.MENSUAL_ANTICIPO) carriedIn(period, fileIds, selfRun) else emptyMap()
        val monthStart = period.month.atDay(1)
        val monthEnd = period.month.atEndOfMonth()
        val rows = mutableListOf<RunLineRow>()
        val negative = sortedSetOf<String>()
        for (file in files) {
            val salary = file.salary ?: continue
            val due = (advances[file.id] ?: 0) + (carried[file.id] ?: 0)
            // A day past the person's end (a registered Baja's date, V338:Q10) is no day worked: the hours and absences stop there.
            // A guard's days inside an IGSS suspension are no day worked either: he is paid his attendance up to its start (V338:Q11).
            val days =
                attendance[file.id].orEmpty().filter { d ->
                    (file.payEnd?.let { !d.fact.date.isAfter(it) } ?: true) &&
                        file.suspensionSpans.none { !d.fact.date.isBefore(it.from) && !d.fact.date.isAfter(it.to) }
                }
            val novelty = novelties[file.id].orEmpty()
            val deduction = deductions[file.id]
            val isrAmount = isrEntries[file.id]?.takeIf { it.operator }?.amount
            // BR-PRL-046, BR-PRL-060: the month's instalment is the standing one, or the override (0 up to the loan's balance now).
            val loan = loans[file.id]
            val instalment =
                if (deduction?.loanAmount == null) {
                    loan?.due ?: 0
                } else {
                    if (deduction.loanAmount > (loan?.balance ?: 0)) badLoans += file.code
                    deduction.loanAmount
                }
            val result =
                PayrollCalculator.ordinary(
                    facts,
                    EmployeeFacts(
                        fileId = file.id,
                        code = file.code,
                        guard = file.guard,
                        monthlySalary = salary,
                        hireDate = file.hireDate,
                        terminationDate = file.payEnd,
                        attendance = days.map { it.fact },
                        absenceDays =
                            (novelty[NoveltyKind.AUSENCIA_DIAS.name] ?: 0) + (documentDays[file.id] ?: 0) +
                                suspendedDays(file, period.startDate, period.endDate),
                        vacationDays = novelty[NoveltyKind.VACACION_DIAS.name] ?: 0,
                        extraHours = if (file.guard) novelty[NoveltyKind.HORAS_EXTRA.name] ?: 0 else entries[file.id]?.overtimeHours ?: 0,
                        doubleHours = novelty[NoveltyKind.HORAS_DOBLES.name] ?: 0,
                        yearToDate = ytd[file.id] ?: YearToDate(),
                        commission = closing[file.id]?.commission ?: 0,
                        extraBonus = entries[file.id]?.extraBonus ?: closing[file.id]?.extraBonus ?: 0,
                        productivity = entries[file.id]?.productivity ?: closing[file.id]?.productivity ?: 0,
                        optIn = closing[file.id]?.optIn ?: false,
                        loanInstalment = instalment,
                        // BR-PRL-060: an override of the fee is added below, once the month's salary after absences is known.
                        fee = if (deduction?.feeMode == null) closing[file.id]?.fee ?: 0 else 0,
                        absenceAdjustmentCents = file.absenceAdjustment,
                        isrOverride = isrAmount,
                    ),
                    parameters,
                )
            val shares = if (file.guard) shares(days, file.projectId) else listOf(file.projectId to 1L)
            var first = true
            // BR-PRL-026: the earnings less the IGSS, the ISR, the loan's instalment and the fee are what the advance may be netted from; the advance
            // netted is the least of what is owed (the month's advance and the carried balance), what the file has earned in the month and that
            // available pay, and the rest stays carried (BR-PRL-056). Only what the file owes besides the advance can leave it below 0.
            if (isrAmount != null) estimates[file.id] = result.ruleIsr
            val earned =
                PayrollCalculator.earnedTo(salary, file.hireDate, file.payEnd, monthStart, monthEnd, documentDays[file.id] ?: 0)
            // BR-PRL-060 (V338 L35213): `TASA` is 3 % of the month's salary after absences: the salary of the days in service in the month, less
            // the absences this run pays (a monthly run's own, a `Q2`'s fortnight; the earlier fortnight's are not taken out, provisional).
            val feeBase =
                PayrollCalculator.earnedTo(salary, file.hireDate, file.payEnd, monthStart, monthEnd, 0) +
                    result.amount(PayrollCalculator.AUSENCIA)
            val fee =
                when (deduction?.feeMode) {
                    "TASA" -> PayrollCalculator.rateFee(feeBase)
                    "MONTO" -> deduction.feeAmount ?: 0
                    else -> 0
                }
            val lines = result.lines + if (fee > 0) listOf(ComputedLine(PayrollCalculator.CUOTA_ASOCIACION, null, fee)) else emptyList()
            val available =
                lines.filter { it.concept in Computation.GROSS }.sumOf { it.amount } -
                    lines
                        .filter { it.concept in BEFORE_NET }
                        .sumOf { it.amount }
            if (available < 0) negative += file.code
            val advance = minOf(due, maxOf(available, 0), earned)
            val netted = if (advance > 0) listOf(ComputedLine(PayrollCalculator.ANTICIPO_APLICADO, null, advance)) else emptyList()
            // BR-PRL-058: the judicial deduction comes after the advance; what it leaves below 0 refuses the run (BR-PRL-026).
            val judicialAmount = deduction?.judicial ?: 0
            val recovered = discounted[file.partnerId].orEmpty().sortedBy { it.number }
            if (judicialAmount + recovered.sumOf { it.amount } > maxOf(available, 0) - advance) negative += file.code
            val judicial =
                if (judicialAmount >
                    0
                ) {
                    listOf(ComputedLine(PayrollCalculator.RETENCION_JUDICIAL, null, judicialAmount))
                } else {
                    emptyList()
                }
            (lines + netted + judicial)
                .sortedBy { Computation.ORDER.indexOf(it.concept) }
                .forEach { line ->
                    val pieces = if (line.splittable) split(line.amount, shares) else listOf(file.projectId to line.amount)
                    pieces.forEachIndexed { index, (project, amount) ->
                        rows +=
                            RunLineRow(
                                fileId = file.id,
                                concept = line.concept,
                                quantity = if (index == 0) line.quantity else null,
                                amount = amount,
                                branchId = file.branchId,
                                costCentreId = file.costCentreId,
                                businessLineId = file.businessLineId,
                                projectId = project,
                                salaryChanged = first && file.changed,
                            )
                        first = false
                    }
                }
            // BR-PRL-059: the discounted salary advances come last (the judicial deduction before them), each whole, one line per advance, on the
            // file's dimensions and its own project; it copies the advance's number and the account its payment debited.
            recovered.forEach { advance ->
                rows +=
                    RunLineRow(
                        fileId = file.id,
                        concept = PayrollCalculator.ANTICIPO_EXTRAORDINARIO,
                        quantity = null,
                        amount = advance.amount,
                        branchId = file.branchId,
                        costCentreId = file.costCentreId,
                        businessLineId = file.businessLineId,
                        projectId = file.projectId,
                        salaryAdvanceId = advance.advanceId,
                        salaryAdvanceNumber = advance.number,
                        salaryAdvanceAccountId = advance.accountId,
                    )
            }
        }
        // BR-PRL-060 (E5): a loan override above the loan's balance now (it fell since the save) is refused before anything else.
        if (badLoans.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_LOAN_OVERRIDE_INVALID, mapOf("employees" to badLoans.toList()))
        if (negative.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_NET_NEGATIVE, mapOf("employees" to negative.toList()))
        return Computation(
            rows,
            used
                .filter { it.pending }
                .map { it.key }
                .distinct()
                .sorted(),
            roster.fingerprint,
            estimates,
        )
    }

    /** UC-PRL-017 `COMPLEMENTARIA`: one `AJUSTE` line per adjustment, on the labour file's own dimensions, no contribution (BR-PRL-030). */
    fun complementary(adjustments: List<RunAdjustmentRequest>): Computation {
        val files =
            jdbc
                .sql(
                    "SELECT f.id, f.branch_id, f.cost_centre_id, f.business_line_id, f.project_id, f.employee_code " +
                        "FROM payroll_employee f " +
                        "WHERE f.tenant_id = :tenant AND f.id = ANY(:ids) ORDER BY f.id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *adjustments.map { it.employeeId }.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("id", UUID::class.java) to
                        listOf<Any?>(
                            rs.getObject("branch_id", UUID::class.java),
                            rs.getObject("cost_centre_id", UUID::class.java),
                            rs.getObject("business_line_id", UUID::class.java),
                            rs.getObject("project_id", UUID::class.java),
                            rs.getString("employee_code"),
                        )
                }.list()
                .toMap()
        // BR-PRL-041: the adjustment's lines sit on the file's pair of cost centre and business line.
        refuseMissingDimensions(files.values.filter { it[1] == null || it[2] == null }.map { it[4] as String })
        val rows =
            adjustments.map { adjustment ->
                val dims = files.getValue(adjustment.employeeId)
                RunLineRow(
                    fileId = adjustment.employeeId,
                    concept = "AJUSTE",
                    quantity = null,
                    amount = adjustment.amount,
                    branchId = checkNotNull(dims[0] as UUID?),
                    costCentreId = dims[1] as UUID?,
                    businessLineId = dims[2] as UUID?,
                    projectId = dims[3] as UUID?,
                    adjustReason = adjustment.reason,
                )
            }
        return Computation(rows, emptyList())
    }

    /**
     * UC-PRL-017 `AGUINALDO` and `BONO14` (BR-PRL-036, BR-TAX-020, BR-TAX-021): for each active labour file of [frequency] (or the
     * [chosen] ones), what the benefit owes for the year ending at the period's end, less what live runs of the year already paid
     * (an employee paid already is left out of a `FULL` run and of a `BONO14`, and refused in a half when [strict]); one payment
     * line, and one provision line for the part of it the employee's provision does not cover. No IGSS, and no ISR line: the part
     * above the exemption feeds the month-closing runs' projection (BR-PRL-028). The exemption row is read so that the run shows
     * its flag when it is still pending (BR-PRL-038).
     */
    fun benefit(
        period: PayrollPeriodService.Stored,
        kind: RunKind,
        part: AguinaldoPart?,
        frequency: PayFrequency,
        chosen: List<UUID>?,
        strict: Boolean,
        selfRun: UUID?,
    ): Computation {
        require(kind == RunKind.AGUINALDO || kind == RunKind.BONO14)
        val aguinaldo = kind == RunKind.AGUINALDO
        val effective = if (aguinaldo) checkNotNull(part) else AguinaldoPart.FULL
        val end = period.endDate
        val used = mutableListOf<LegalParameter>()
        val exempt =
            legal.find("AGUINALDO_BONO14_EXENTO_PCT", end)
                ?: throw ApiException(
                    PrlErrorCode.PRL_LEGAL_PARAMETER_MISSING,
                    mapOf(
                        "key" to "AGUINALDO_BONO14_EXENTO_PCT",
                        "date" to "$end",
                    ),
                )
        used += exempt
        val all = files(period, frequency, selfRun)
        val staff =
            if (chosen == null) {
                all
            } else {
                val byId = all.associateBy { it.id }
                if (strict) {
                    val missing = chosen.withIndex().filter { it.value !in byId }
                    if (missing.isNotEmpty()) {
                        throw ApiException(
                            GenericErrorCode.VALIDATION_FAILED,
                            fieldErrors =
                                missing.map {
                                    FieldError(
                                        "employees[${it.index}].employeeId",
                                        FieldErrorCode.REFERENCE_NOT_FOUND,
                                    )
                                },
                        )
                    }
                }
                chosen.mapNotNull { byId[it] }.distinct()
            }
        val ids = staff.map { it.id }
        val history = salaryHistory(ids)
        val missing = mutableSetOf<String>()
        val year = LocalDate.of(end.year, 1, 1) to LocalDate.of(end.year, 12, 31)
        val standing = standing(ids, kind, year, end, selfRun)
        // T-PRL P4 (BR-PRL-048, BR-PRL-050): the approved openings count in the provision held; a FULL or SECOND_HALF run nets the cycle's
        // PAGADA applications that no run has netted, read FOR SHARE in id order after the files (the close reads them again).
        val cycle = PayrollBenefits.windowStart(end)
        val openings = benefitReads.openings(ids, kind, cycle)
        val applications = benefitReads.paidApplications(ids, kind, cycle)
        val belowZero = sortedSetOf<String>()
        val payConcept = if (aguinaldo) PayrollCalculator.AGUINALDO_PAGO else PayrollCalculator.BONO14_PAGO
        val provisionConcept = if (aguinaldo) PayrollCalculator.PROVISION_AGUINALDO else PayrollCalculator.PROVISION_BONO14
        val rows = mutableListOf<RunLineRow>()
        for (file in staff) {
            val salaries = history[file.id].orEmpty()
            val owed =
                if (aguinaldo) {
                    PayrollBenefits.aguinaldo(salaries, end, file.hireDate, file.terminationDate)
                } else {
                    PayrollBenefits.bono14(salaries, end, file.hireDate, file.terminationDate)
                }
            val state = standing[file.id] ?: Standing()
            val refusal =
                when {
                    effective == AguinaldoPart.SECOND_HALF && state.firstHalfSettled == 0L -> "NO_FIRST_HALF"
                    owed == 0L -> "NOTHING_DUE"
                    effective != AguinaldoPart.SECOND_HALF && state.paid > 0 -> "ALREADY_PAID"
                    else -> null
                }
            val payment = if (refusal == null) PayrollBenefits.payment(effective, owed, state.paid) else null
            if (payment == null) {
                // A chosen employee that cannot be paid is refused; the others of an all-employees run are left out.
                if (chosen != null && strict) {
                    throw ApiException(
                        PrlErrorCode.PRL_BENEFIT_EMPLOYEE_INVALID,
                        mapOf("employee" to file.id.toString(), "code" to file.code, "reason" to (refusal ?: "NOTHING_DUE")),
                    )
                }
                continue
            }
            val held = (openings[file.id] ?: 0) + state.provisionAccrued - state.provisionDrawn
            val short = PayrollBenefits.shortfall(payment, held)
            val applied = applications[file.id] ?: 0
            // A first half nets nothing, but the applications must still fit what the second half can net (owed less this payment);
            // otherwise the employee is overpaid and the second half is refused for ever (BR-PRL-036, provisional 2026-12-18).
            val ceiling = if (effective == AguinaldoPart.FIRST_HALF) owed - payment else payment
            if (applied > ceiling) belowZero += file.code

            fun row(
                concept: String,
                amount: Long,
            ) = RunLineRow(
                fileId = file.id,
                concept = concept,
                quantity = null,
                amount = amount,
                branchId = file.branchId,
                costCentreId = file.costCentreId,
                businessLineId = file.businessLineId,
                projectId = file.projectId,
            )
            if (file.costCentreId == null || file.businessLineId == null) missing += file.code
            rows += row(payConcept, payment)
            if (applied > 0 && effective != AguinaldoPart.FIRST_HALF) rows += row(PayrollCalculator.APLICACION_NETEADA, -applied)
            if (short > 0) rows += row(provisionConcept, short)
        }
        refuseMissingDimensions(missing) // BR-PRL-041
        // UC-PRL-017 E10 (BR-PRL-036): the applications above what the run pays the employee refuse the run, naming the files.
        if (belowZero.isNotEmpty()) throw ApiException(PrlErrorCode.PRL_NET_NEGATIVE, mapOf("employees" to belowZero.toList()))
        return Computation(
            rows,
            used
                .filter { it.pending }
                .map { it.key }
                .distinct()
                .sorted(),
        )
    }

    /**
     * UC-PRL-017, the fortnight advance (T-PRL P2, R-44; BR-PRL-021, BR-PRL-054): one `ANTICIPO` line for each labour file of the
     * `MENSUAL_ANTICIPO` frequency active on the 15th (the `Q1` period's end) whose [cut] sets an advance above 0. A file hired after the
     * 15th, or ended before it, gets none (a Baja held at the cut is paid its days by the month's run, V338:Q10); there is no IGSS, ISR,
     * bonus, provision or deduction. An advance above what the file earns to the month's end is refused naming the employees
     * (`PRL_ADVANCE_OVER_CEILING`) when the preparer sets the cut; the preparation and a recomputation keep such a draft ([enforceCeiling] false) so that a rule can mend it, and its seal, submission and approval refuse it. The run may come to no line at all (a cut that pays nothing), but not when no file is eligible.
     */
    fun advance(
        period: PayrollPeriodService.Stored,
        selfRun: UUID?,
        cut: AdvanceCut,
        enforceCeiling: Boolean = true,
    ): Computation {
        // BR-PRL-075: the staff are the roster's, read once; its fingerprint is the one the run stores (BR-PRL-076).
        val roster = control.roster(period.id, PayFrequency.MENSUAL_ANTICIPO)
        val lines = advanceLines(period, selfRun, cut, roster)
        val over = lines.filter { it.overCeiling }.map { it.code }
        if (enforceCeiling &&
            over.isNotEmpty()
        ) {
            throw ApiException(PrlErrorCode.PRL_ADVANCE_OVER_CEILING, mapOf("employees" to over.take(MAX_LISTED)))
        }
        val paid = lines.filter { it.amount > 0 }
        requireDimensions(
            files(period, PayFrequency.MENSUAL_ANTICIPO, selfRun, activeFrom = period.endDate, roster = roster).filter { f ->
                paid.any { it.fileId == f.id }
            },
        )
        val rows =
            paid.map { line ->
                RunLineRow(
                    fileId = line.fileId,
                    concept = PayrollCalculator.ANTICIPO,
                    quantity = null,
                    amount = line.amount,
                    branchId = line.branchId,
                    costCentreId = line.costCentreId,
                    businessLineId = line.businessLineId,
                    projectId = line.projectId,
                    salaryChanged = line.salaryChanged,
                )
            }
        return Computation(rows, emptyList(), roster.fingerprint)
    }

    /**
     * BR-PRL-054: each eligible file of the cut with its rule, the advance it comes to, what it has earned to the 15th and to the month's end
     * (the approved documents' absences taken off), in the order of the employee codes. No ceiling is checked here.
     */
    fun advanceLines(
        period: PayrollPeriodService.Stored,
        selfRun: UUID?,
        cut: AdvanceCut,
    ): List<AdvanceLine> = advanceLines(period, selfRun, cut, control.roster(period.id, PayFrequency.MENSUAL_ANTICIPO))

    /** [advanceLines] on a roster already read: one source for the lines and the run's fingerprint (BR-PRL-075, BR-PRL-076). */
    private fun advanceLines(
        period: PayrollPeriodService.Stored,
        selfRun: UUID?,
        cut: AdvanceCut,
        roster: PersonnelRoster,
    ): List<AdvanceLine> {
        val files =
            files(period, PayFrequency.MENSUAL_ANTICIPO, selfRun, activeFrom = period.endDate, roster = roster)
                .filter { (it.salary ?: 0) > 0 }
        val monthStart = period.month.atDay(1)
        val monthEnd = period.month.atEndOfMonth()
        val to15 = absences(monthStart, period.endDate)
        val toEnd = absences(monthStart, monthEnd)
        return files.map { file ->
            val salary = checkNotNull(file.salary)
            val rule = cut.rules[file.id] ?: AdvanceRule(AdvanceMode.GENERAL)
            AdvanceLine(
                fileId = file.id,
                code = file.code,
                salary = salary,
                rule = rule,
                amount = PayrollCalculator.advance(salary, rule, cut.generalRateBp),
                earnedTo15 =
                    PayrollCalculator.earnedTo(
                        salary,
                        file.hireDate,
                        file.payEnd,
                        monthStart,
                        period.endDate,
                        to15[file.id] ?: 0,
                    ),
                ceiling =
                    PayrollCalculator.earnedTo(
                        salary,
                        file.hireDate,
                        file.payEnd,
                        monthStart,
                        monthEnd,
                        toEnd[file.id] ?: 0,
                    ),
                branchId = file.branchId,
                costCentreId = file.costCentreId,
                businessLineId = file.businessLineId,
                projectId = file.projectId,
                salaryChanged = file.changed,
            )
        }
    }

    /** The approved documents' absence days (thousandths) of each file between [start] and [end]. */
    private fun absences(
        start: LocalDate,
        end: LocalDate,
    ): Map<UUID, Long> =
        documents
            .approvedDays(start, end)
            .groupBy({ it.fileId }, { it.days })
            .mapValues { it.value.sum() }

    /** What each labour file was advanced by the run [advanceRunId]: its `ANTICIPO` line (one per file, `payroll_run_line_advance_uq`). */
    private fun advancePaid(advanceRunId: UUID): Map<UUID, Long> =
        jdbc
            .sql(
                "SELECT payroll_employee_id, amount FROM payroll_run_line WHERE tenant_id = :tenant AND run_id = :run " +
                    "AND concept = 'ANTICIPO' ORDER BY payroll_employee_id",
            ).param("tenant", TenantContext.require())
            .param("run", advanceRunId)
            .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to rs.getLong("amount") }
            .list()
            .toMap()

    /** BR-PRL-056: the balance each labour file carries into [period]'s month, per `payroll_advance_carried` (the one home of the figure). */
    internal fun carriedIn(
        period: PayrollPeriodService.Stored,
        fileIds: List<UUID>,
        selfRun: UUID?,
    ): Map<UUID, Long> =
        if (fileIds.isEmpty()) {
            emptyMap()
        } else {
            // The paid advances behind a carried balance are held FOR SHARE, in id order, before the balance is read: the void of one of them
            // waits for this transaction, or this one reads it unpaid (the settlement's lock order, as for the month's own advance).
            jdbc
                .sql(
                    "SELECT r.id FROM payroll_run r JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "WHERE r.tenant_id = :tenant AND r.kind = 'ANTICIPO' AND r.status = 'PAGADA' AND p.period_month < :month " +
                        "AND EXISTS (SELECT 1 FROM payroll_run_line b WHERE b.tenant_id = r.tenant_id AND b.run_id = r.id " +
                        "AND b.concept = 'ANTICIPO' AND b.payroll_employee_id = ANY(CAST(:ids AS uuid[])) " +
                        "AND payroll_advance_carried(:tenant, b.payroll_employee_id, :month, :self) > 0) " +
                        "ORDER BY r.id FOR SHARE OF r",
                ).param("tenant", TenantContext.require())
                .param("month", period.month.atDay(1))
                .param("self", selfRun ?: UUID(0, 0))
                .param("ids", SqlArrayValue("uuid", *fileIds.toTypedArray()))
                .query(UUID::class.java)
                .list()
            jdbc
                .sql(
                    "SELECT f AS file, payroll_advance_carried(:tenant, f, :month, :self) AS carried FROM unnest(CAST(:ids AS " +
                        "uuid[])) AS f " +
                        "ORDER BY f",
                ).param("tenant", TenantContext.require())
                .param("month", period.month.atDay(1))
                .param("self", selfRun ?: UUID(0, 0))
                .param("ids", SqlArrayValue("uuid", *fileIds.toTypedArray()))
                .query { rs, _ -> rs.getObject("file", UUID::class.java) to rs.getLong("carried") }
                .list()
                .filter { it.second > 0 }
                .toMap()
        }

    /** BR-PRL-041: every file that yields a line has a cost centre and a business line, or the run is refused naming their codes. */
    private fun requireDimensions(files: List<FileRow>) =
        refuseMissingDimensions(files.filter { it.costCentreId == null || it.businessLineId == null }.map { it.code })

    private fun refuseMissingDimensions(codes: Collection<String>) {
        if (codes.isNotEmpty()) {
            throw ApiException(PrlErrorCode.PRL_EMPLOYEE_DIMENSION_MISSING, mapOf("employees" to codes.toSortedSet().toList()))
        }
    }

    /** What the live and approved runs hold for one employee: paid this year, first half settled, provision accrued and drawn. */
    private class Standing(
        val paid: Long = 0,
        val firstHalfSettled: Long = 0,
        val provisionAccrued: Long = 0,
        val provisionDrawn: Long = 0,
    )

    /**
     * One aggregate over the employees' payment and provision lines (BR-PRL-036): `paid` the year's payments of the kind in live
     * runs, `firstHalfSettled` an aguinaldo's first half approved or paid, `provisionAccrued` the approved runs' provision lines up
     * to the period's end (the monthly accruals and the true-ups), `provisionDrawn` every live run's payments of the kind: the
     * provision's balance of the employee, read from the lines so the preview and the posting agree.
     */
    private fun standing(
        ids: List<UUID>,
        kind: RunKind,
        year: Pair<LocalDate, LocalDate>,
        end: LocalDate,
        selfRun: UUID?,
    ): Map<UUID, Standing> {
        if (ids.isEmpty()) return emptyMap()
        val aguinaldo = kind == RunKind.AGUINALDO
        val live = "('BORRADOR', 'EN_REVISION', 'VALIDADA', 'APROBADA', 'CERRADA', 'PAGADA')"
        return jdbc
            .sql(
                "SELECT l.payroll_employee_id, " +
                    "coalesce(sum(l.amount) FILTER (WHERE l.concept = :pay AND r.kind = :kind AND r.status IN $live " +
                    "AND r.period_end BETWEEN :yearStart AND :yearEnd), 0) AS paid, " +
                    "coalesce(sum(l.amount) FILTER (WHERE l.concept = :pay AND r.kind = :kind AND r.aguinaldo_part = 'FIRST_HALF' " +
                    "AND EXISTS (SELECT 1 FROM payroll_posted_line q WHERE q.tenant_id = l.tenant_id AND q.run_id = l.run_id " +
                    "AND q.payroll_employee_id = l.payroll_employee_id AND q.line_no = l.line_no) AND r.period_end " +
                    "BETWEEN :yearStart AND :yearEnd), 0) AS first_half, " +
                    "coalesce(sum(l.amount) FILTER (WHERE l.concept = :provision AND EXISTS (SELECT 1 FROM " +
                    "payroll_posted_line q WHERE q.tenant_id = l.tenant_id AND q.run_id = l.run_id " +
                    "AND q.payroll_employee_id = l.payroll_employee_id AND q.line_no = l.line_no) AND r.period_end <= :end), 0) " +
                    "AS accrued, " +
                    "coalesce(sum(l.amount) FILTER (WHERE l.concept = :pay AND r.status IN $live), 0) AS drawn " +
                    "FROM payroll_run_line l JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                    "WHERE l.tenant_id = :tenant AND l.payroll_employee_id = ANY(:ids) AND l.concept IN (:pay, :provision) " +
                    "AND r.id IS DISTINCT FROM CAST(:self AS uuid) GROUP BY l.payroll_employee_id ORDER BY l.payroll_employee_id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .param("kind", kind.name)
            .param("pay", if (aguinaldo) PayrollCalculator.AGUINALDO_PAGO else PayrollCalculator.BONO14_PAGO)
            .param("provision", if (aguinaldo) PayrollCalculator.PROVISION_AGUINALDO else PayrollCalculator.PROVISION_BONO14)
            .param("yearStart", year.first)
            .param("yearEnd", year.second)
            .param("end", end)
            .param("self", selfRun)
            .query { rs, _ ->
                rs.getObject("payroll_employee_id", UUID::class.java) to
                    Standing(rs.getLong("paid"), rs.getLong("first_half"), rs.getLong("accrued"), rs.getLong("drawn"))
            }.list()
            .toMap()
    }

    /** The salary history of the labour files, oldest first, in one statement. */
    private fun salaryHistory(ids: List<UUID>): Map<UUID, List<SalaryRow>> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql(
                    "SELECT payroll_employee_id, valid_from, monthly_salary FROM payroll_salary " +
                        "WHERE tenant_id = :tenant AND payroll_employee_id = ANY(:ids) AND kind <> 'CASO' ORDER BY payroll_employee_id, valid_from",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("payroll_employee_id", UUID::class.java) to
                        SalaryRow(rs.getObject("valid_from", LocalDate::class.java), rs.getLong("monthly_salary"))
                }.list()
                .groupBy({ it.first }, { it.second })
        }

    // ---- reads --------------------------------------------------------------------------------------------------------------

    private fun parameters(
        period: PayrollPeriodService.Stored,
        isr: Boolean,
        used: MutableList<LegalParameter>,
    ): PayrollParameters {
        val on = period.endDate

        fun value(key: String): Long {
            val row =
                legal.find(key, on) ?: throw ApiException(PrlErrorCode.PRL_LEGAL_PARAMETER_MISSING, mapOf("key" to key, "date" to "$on"))
            used += row
            return row.value
        }
        val policy = settings.get()
        return PayrollParameters(
            igssLaboralBp = value("IGSS_LABORAL_BP"),
            igssPatronalBp = value("IGSS_PATRONAL_BP"),
            irtraBp = value("IRTRA_BP"),
            intecapBp = value("INTECAP_BP"),
            bonusMonthly = value("BONIFICACION_INCENTIVO_MES"),
            extraBp = value("RECARGO_EXTRA_BP"),
            doubleBp = value("RECARGO_DOBLE_BP"),
            maxDay = value("JORNADA_MAX_DIA_MILESIMAS"),
            hourDivisor = policy.hourDivisor.toLong(),
            isr =
                if (isr) {
                    IsrParameters(
                        singleDeduction = value("ISR_ASALARIADO_DEDUCCION_UNICA"),
                        band1Limit = value("ISR_ASALARIADO_TRAMO1_LIMITE"),
                        band1Bp = value("ISR_ASALARIADO_TASA1_BP"),
                        band2Fixed = value("ISR_ASALARIADO_CUOTA_FIJA2"),
                        band2Bp = value("ISR_ASALARIADO_TASA2_BP"),
                    )
                } else {
                    null
                },
            exemptBp = if (isr) value("AGUINALDO_BONO14_EXENTO_PCT") else 0,
        )
    }

    /**
     * The labour files a run reads, by code, each with the salary in force at the period's end and whether the salary or the file
     * changed since the last approved run (BR-PRL-020), in one statement. With a [roster] (an `ORDINARIA` run or an `ANTICIPO`, BR-PRL-075)
     * the staff are the roster's included files, each with the roster's projected termination date (a registered Baja's date: V338:Q10,
     * BR-PRL-074), its absence adjustment and, for a guard, his suspensions' spans; a file the roster leaves out has no lines, unless it
     * is in [also] (the advance the settlement nets is netted whatever happened to the file: then its own dates apply and it has no
     * adjustment). Without a roster (a benefit run) the files are those of [frequency] and [also], with their own dates. Either way a file
     * is employed from [activeFrom] to the period's end.
     */
    private fun files(
        period: PayrollPeriodService.Stored,
        frequency: PayFrequency,
        selfRun: UUID?,
        activeFrom: LocalDate = period.startDate,
        also: Collection<UUID> = emptyList(),
        roster: PersonnelRoster? = null,
    ): List<FileRow> {
        val entries = roster?.included?.associateBy { it.payrollEmployeeId }.orEmpty()
        val ids = if (roster == null) emptyList() else (entries.keys + also).toList()
        val selection =
            if (roster == null) "(f.frequency = :frequency OR f.id = ANY(:also))" else "f.id = ANY(:ids)"
        return jdbc
            .sql(
                "SELECT f.id, f.employee_id, f.employee_code, f.scheme, f.hire_date, f.termination_date, f.branch_id, f.cost_centre_id, " +
                    "f.business_line_id, f.project_id, " +
                    "(SELECT s.monthly_salary FROM payroll_salary s WHERE s.tenant_id = f.tenant_id AND s.payroll_employee_id = f.id " +
                    "AND s.kind <> 'CASO' AND s.valid_from <= :end ORDER BY s.valid_from DESC LIMIT 1) AS salary, " +
                    "(l.at IS NOT NULL AND (f.updated_at > l.at OR EXISTS (SELECT 1 FROM payroll_salary s WHERE " +
                    "s.tenant_id = f.tenant_id AND s.kind <> 'CASO' " +
                    "AND s.payroll_employee_id = f.id AND s.created_at > l.at))) AS changed " +
                    "FROM payroll_employee f " +
                    "CROSS JOIN (SELECT max(r.approved_at) AS at FROM payroll_run r WHERE r.tenant_id = :tenant " +
                    "AND r.status IN ('APROBADA', 'CERRADA', 'PAGADA') AND r.kind = 'ORDINARIA' " +
                    "AND r.id IS DISTINCT FROM CAST(:self AS uuid)) l " +
                    "WHERE f.tenant_id = :tenant AND f.status <> 'ALTA_RETIRADA' AND $selection AND f.hire_date <= :end " +
                    "ORDER BY f.employee_code, f.id",
            ).param("tenant", TenantContext.require())
            .param("frequency", frequency.name)
            .param("also", SqlArrayValue("uuid", *also.toTypedArray()))
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .param("end", period.endDate)
            .param("self", selfRun)
            .query { rs, _ ->
                val id = rs.getObject("id", UUID::class.java)
                val entry = entries[id]
                FileRow(
                    id = id,
                    partnerId = rs.getObject("employee_id", UUID::class.java),
                    code = rs.getString("employee_code"),
                    guard = rs.getString("scheme") == "TURNOS",
                    hireDate = rs.getObject("hire_date", LocalDate::class.java),
                    terminationDate =
                        if (entry != null) entry.projectedTerminationDate else rs.getObject("termination_date", LocalDate::class.java),
                    payEnd = if (entry != null) entry.payEndDate else rs.getObject("termination_date", LocalDate::class.java),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    costCentreId = rs.getObject("cost_centre_id", UUID::class.java),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                    projectId = rs.getObject("project_id", UUID::class.java),
                    salary = rs.getLong("salary").takeUnless { rs.wasNull() },
                    changed = rs.getBoolean("changed"),
                    absenceAdjustment = entry?.absenceAdjustmentCents ?: 0,
                    suspensionSpans = entry?.suspensionSpans.orEmpty(),
                )
            }.list()
            .filter { file -> file.terminationDate?.let { !it.isBefore(activeFrom) } ?: true }
    }

    private class Day(
        val fact: AttendanceFact,
        val project: UUID?,
    )

    /** The period's attendance rows by labour file, with the project of each row's contract (BR-PRL-031's split). */
    private fun attendance(periodId: UUID): Map<UUID, List<Day>> =
        jdbc
            .sql(
                "SELECT r.payroll_employee_id, r.work_date, r.kind, r.status, r.hours, r.rest_day, r.holiday, r.contract_line_id, " +
                    "c.project_id FROM attendance_row r " +
                    "JOIN customer_contract_line cl ON cl.tenant_id = r.tenant_id AND cl.id = r.contract_line_id " +
                    "JOIN customer_contract c ON c.tenant_id = cl.tenant_id AND c.id = cl.contract_id " +
                    "WHERE r.tenant_id = :tenant AND r.period_id = :period ORDER BY r.payroll_employee_id, r.work_date, r.kind, r.id",
            ).param("tenant", TenantContext.require())
            .param("period", periodId)
            .query { rs, _ ->
                rs.getObject("payroll_employee_id", UUID::class.java) to
                    Day(
                        AttendanceFact(
                            date = rs.getObject("work_date", LocalDate::class.java),
                            relief = rs.getString("kind") == "RELEVO",
                            present = rs.getString("status") == "PRESENTE",
                            hours = rs.getLong("hours"),
                            restDay = rs.getBoolean("rest_day"),
                            holiday = rs.getBoolean("holiday"),
                            contractLineId = rs.getObject("contract_line_id", UUID::class.java),
                        ),
                        rs.getObject("project_id", UUID::class.java),
                    )
            }.list()
            .groupBy({ it.first }, { it.second })

    private fun novelties(periodId: UUID): Map<UUID, Map<String, Long>> =
        jdbc
            .sql(
                "SELECT payroll_employee_id, kind, quantity FROM payroll_novelty WHERE tenant_id = :tenant AND period_id = :period ORDER BY id",
            ).param("tenant", TenantContext.require())
            .param("period", periodId)
            .query { rs, _ -> Triple(rs.getObject("payroll_employee_id", UUID::class.java), rs.getString("kind"), rs.getLong("quantity")) }
            .list()
            .groupBy({ it.first }, { it.second to it.third })
            .mapValues { it.value.toMap() }

    /**
     * BR-PRL-028: what the approved runs of the year already hold for each employee: the taxable pay and the IGSS of the months
     * before this one, the ISR withheld and the aguinaldo and Bono 14 paid. One aggregate over the year's approved lines through
     * `payroll_run_line_employee_idx`.
     */
    private fun yearToDate(
        period: PayrollPeriodService.Stored,
        selfRun: UUID?,
    ): Map<UUID, YearToDate> {
        val month = period.month.atDay(1)
        val taxable = "('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION', 'COMISION', 'BONO_EXTRA')"
        return jdbc
            .sql(
                "SELECT l.payroll_employee_id, " +
                    "coalesce(sum(l.amount) FILTER (WHERE l.concept IN $taxable AND r.period_end < :month), 0) AS taxable, " +
                    "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'IGSS_LABORAL' AND r.period_end < :month), 0) AS igss, " +
                    "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'ISR'), 0) AS isr, " +
                    "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'AGUINALDO_PAGO'), 0) AS aguinaldo, " +
                    "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'BONO14_PAGO'), 0) AS bono14 " +
                    "FROM payroll_posted_line l JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                    "WHERE l.tenant_id = :tenant AND r.period_end >= :year " +
                    "AND r.period_end <= :end AND r.id IS DISTINCT FROM CAST(:self AS uuid) " +
                    "GROUP BY l.payroll_employee_id ORDER BY l.payroll_employee_id",
            ).param("tenant", TenantContext.require())
            .param("month", month)
            .param("year", LocalDate.of(period.month.year, 1, 1))
            .param("end", period.endDate)
            .param("self", selfRun)
            .query { rs, _ ->
                rs.getObject("payroll_employee_id", UUID::class.java) to
                    YearToDate(
                        taxablePriorMonths = rs.getLong("taxable"),
                        igssPriorMonths = rs.getLong("igss"),
                        isrWithheld = rs.getLong("isr"),
                        aguinaldoPaid = rs.getLong("aguinaldo"),
                        bono14Paid = rs.getLong("bono14"),
                    )
            }.list()
            .toMap()
    }

    /** The hours a guard worked per project of their contracts; none worked, or none attended: the file's own project. */
    private fun shares(
        days: List<Day>,
        fileProject: UUID?,
    ): List<Pair<UUID?, Long>> {
        val hours =
            days
                .filter { it.fact.present && it.fact.hours > 0 }
                .groupBy { it.project ?: fileProject }
                .map { (project, rows) -> project to rows.sumOf { it.fact.hours } }
                .sortedBy { it.first?.toString().orEmpty() }
        return hours.ifEmpty { listOf(fileProject to 1L) }
    }

    /** The standing concepts of one employee that the closing run pays (BR-PRL-043), the fee and the opt-in (BR-PRL-045). */
    internal class ClosingConcepts(
        val commission: Long = 0,
        val extraBonus: Long = 0,
        val productivity: Long = 0,
        val fee: Long = 0,
        val optIn: Boolean = false,
    )

    /**
     * BR-PRL-043, BR-PRL-045: the concept of each kind in force on the period's end (the latest row on or before it; 0 ends it). For a
     * monthly period whose row took effect on the 16th of the month, the month is split in two halves on the ÷ 30 basis (15 days at the
     * previous value, 15 at the new), rounded half up to the cent. One statement for every employee.
     */
    internal fun concepts(
        ids: List<UUID>,
        period: PayrollPeriodService.Stored,
    ): Map<UUID, ClosingConcepts> {
        if (ids.isEmpty()) return emptyMap()

        class Row(
            val file: UUID,
            val kind: String,
            val from: LocalDate,
            val amount: Long,
            val optIn: Boolean?,
            val previous: Long,
        )
        val rows =
            jdbc
                .sql(
                    "SELECT payroll_employee_id, kind, valid_from, amount, opt_in, " +
                        "coalesce(lag(amount) OVER (PARTITION BY payroll_employee_id, kind ORDER BY valid_from), 0) AS previous " +
                        "FROM payroll_pay_concept WHERE tenant_id = :tenant AND payroll_employee_id = ANY(:ids) AND valid_from <= :end " +
                        "ORDER BY payroll_employee_id, kind, valid_from",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .param("end", period.endDate)
                .query { rs, _ ->
                    Row(
                        rs.getObject("payroll_employee_id", UUID::class.java),
                        rs.getString("kind"),
                        rs.getObject("valid_from", LocalDate::class.java),
                        rs.getLong("amount"),
                        rs.getBoolean("opt_in").takeUnless { rs.wasNull() },
                        rs.getLong("previous"),
                    )
                }.list()
        val monthly = period.kind == PayrollPeriodKind.MES
        return rows
            .groupBy { it.file }
            .mapValues { (_, byFile) ->
                val latest = byFile.groupBy { it.kind }.mapValues { it.value.last() }

                fun value(kind: String): Long {
                    val row = latest[kind] ?: return 0
                    val splits = monthly && row.from.dayOfMonth == SIXTEENTH && YearMonth.from(row.from) == period.month
                    return if (splits) PayrollMath.mulDiv(row.previous + row.amount, HALF_MONTH, MONTH) else row.amount
                }
                ClosingConcepts(
                    commission = value("COMISION"),
                    extraBonus = value("BONO_EXTRA"),
                    productivity = value("INCENTIVO_PRODUCTIVIDAD"),
                    fee = value("CUOTA_ASOCIACION"),
                    optIn = latest["COTIZACION_INCENTIVO"]?.optIn ?: false,
                )
            }
    }

    /** One file's monthly entry as the run reads it (BR-PRL-057): the values it replaces the standing ones with. */
    internal class EntryValues(
        val overtimeHours: Long,
        val extraBonus: Long,
        val productivity: Long,
    )

    /** BR-PRL-057: the live entries (a draft, a frozen or an integrated one) of the closing [periodId] for [ids], by file. */
    private fun monthlyEntries(
        periodId: UUID,
        ids: List<UUID>,
    ): Map<UUID, EntryValues> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql(
                    "SELECT payroll_employee_id, overtime_hours, extra_bonus, productivity FROM payroll_monthly_entry " +
                        "WHERE tenant_id = :tenant " +
                        "AND period_id = :period AND status <> 'DESCARTADA' AND payroll_employee_id = ANY(:ids) ORDER BY payroll_employee_id",
                ).param("tenant", TenantContext.require())
                .param("period", periodId)
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("payroll_employee_id", UUID::class.java) to
                        EntryValues(rs.getLong("overtime_hours"), rs.getLong("extra_bonus"), rs.getLong("productivity"))
                }.list()
                .toMap()
        }

    /** BR-PRL-046: the instalment due of an employee's `ACTIVO` loan (capped at the balance) and its balance. */
    private class LoanDue(
        val due: Long,
        val balance: Long,
    )

    /** BR-PRL-060: the judicial amount and the overrides the preparer saved for a file of the settlement; a tombstone holds the defaults. */
    private class DeductionValues(
        val judicial: Long,
        val loanAmount: Long?,
        val feeMode: String?,
        val feeAmount: Long?,
    )

    /** BR-PRL-061: the operator's ISR entry of a file (a tombstone, `AUTOMATICO`, has no amount). */
    private class IsrValues(
        val operator: Boolean,
        val amount: Long?,
    )

    private fun deductionRows(
        runId: UUID,
        ids: List<UUID>,
    ): Map<UUID, DeductionValues> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql(
                    "SELECT payroll_employee_id, judicial_amount, loan_amount, fee_mode, fee_amount FROM payroll_run_deduction " +
                        "WHERE tenant_id = :tenant AND run_id = :run AND payroll_employee_id = ANY(:ids) ORDER BY payroll_employee_id",
                ).param("tenant", TenantContext.require())
                .param("run", runId)
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("payroll_employee_id", UUID::class.java) to
                        DeductionValues(
                            rs.getLong("judicial_amount"),
                            rs.getLong("loan_amount").takeUnless { rs.wasNull() },
                            rs.getString("fee_mode"),
                            rs.getLong("fee_amount").takeUnless { rs.wasNull() },
                        )
                }.list()
                .toMap()
        }

    private fun isrRows(
        runId: UUID,
        ids: List<UUID>,
    ): Map<UUID, IsrValues> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql(
                    "SELECT payroll_employee_id, mode, amount FROM payroll_run_isr_entry WHERE tenant_id = :tenant AND run_id = :run " +
                        "AND payroll_employee_id = ANY(:ids) ORDER BY payroll_employee_id",
                ).param("tenant", TenantContext.require())
                .param("run", runId)
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("payroll_employee_id", UUID::class.java) to
                        IsrValues(rs.getString("mode") == "OPERADOR", rs.getLong("amount").takeUnless { rs.wasNull() })
                }.list()
                .toMap()
        }

    /** BR-PRL-046: what each employee's `ACTIVO` loan deducts now: the instalment capped at the balance. */
    private fun loanInstalments(ids: List<UUID>): Map<UUID, LoanDue> =
        if (ids.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql(
                    "SELECT payroll_employee_id, least(instalment, balance) AS due, balance FROM payroll_loan WHERE tenant_id = :tenant " +
                        "AND payroll_employee_id = ANY(:ids) AND status = 'ACTIVO' ORDER BY payroll_employee_id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
                .query {
                    rs,
                    _,
                    ->
                    rs.getObject("payroll_employee_id", UUID::class.java) to LoanDue(rs.getLong("due"), rs.getLong("balance"))
                }.list()
                .toMap()
        }

    companion object {
        private val BEFORE_NET =
            setOf(
                PayrollCalculator.IGSS_LABORAL,
                PayrollCalculator.ISR,
                PayrollCalculator.PRESTAMO_ABONO,
                PayrollCalculator.CUOTA_ASOCIACION,
            )
        private const val SIXTEENTH = 16
        private const val HALF_MONTH = 15L
        private const val MONTH = 30L
        private const val MAX_LISTED = 100

        /**
         * [amount] split over [shares] by the largest remainder, so the pieces add up to it (BR-PRL-031); the sign is kept, a piece of
         * zero left out, a tie going to the first share.
         */
        fun split(
            amount: Long,
            shares: List<Pair<UUID?, Long>>,
        ): List<Pair<UUID?, Long>> {
            if (shares.size == 1) return listOf(shares[0].first to amount)
            val total = BigInteger.valueOf(shares.sumOf { it.second })
            val abs = BigInteger.valueOf(Math.abs(amount))
            val products = shares.map { abs.multiply(BigInteger.valueOf(it.second)) }
            val floors = products.map { it.divide(total).toLong() }
            val remainders = products.mapIndexed { index, product -> index to product.mod(total).toLong() }
            var left = Math.abs(amount) - floors.sum()
            val extra = IntArray(shares.size)
            remainders.sortedWith(compareByDescending<Pair<Int, Long>> { it.second }.thenBy { it.first }).forEach { (index, _) ->
                if (left > 0) {
                    extra[index] = 1
                    left--
                }
            }
            val sign = if (amount < 0) -1 else 1
            return shares.mapIndexedNotNull { index, share ->
                val piece = (floors[index] + extra[index]) * sign
                if (piece == 0L) null else share.first to piece
            }
        }
    }
}
