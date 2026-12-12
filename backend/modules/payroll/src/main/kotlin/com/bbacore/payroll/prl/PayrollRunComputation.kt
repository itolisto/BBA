package com.bbacore.payroll.prl

import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.tenant.TenantContext
import com.bbacore.tax.api.LegalParameter
import com.bbacore.tax.api.LegalParameters
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component
import java.math.BigInteger
import java.time.LocalDate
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
)

/** A run's lines with the figures the run row stores (the database proves them again at commit, BR-PRL-030). */
internal class Computation(
    val lines: List<RunLineRow>,
    val pendingKeys: List<String>,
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
                PayrollCalculator.AGUINALDO_PAGO,
                PayrollCalculator.BONO14_PAGO,
                "AJUSTE",
            )
        val DEDUCTIONS = setOf(PayrollCalculator.IGSS_LABORAL, PayrollCalculator.ISR, "DESCUENTO_TIENDA")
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
                PayrollCalculator.AGUINALDO_PAGO,
                PayrollCalculator.BONO14_PAGO,
                "AJUSTE",
                PayrollCalculator.IGSS_LABORAL,
                PayrollCalculator.ISR,
                "DESCUENTO_TIENDA",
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
) {
    private class FileRow(
        val id: UUID,
        val code: String,
        val guard: Boolean,
        val hireDate: LocalDate,
        val terminationDate: LocalDate?,
        val branchId: UUID,
        val costCentreId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
        val salary: Long?,
        val changed: Boolean,
    )

    /** What an `ORDINARIA` run holds for [period] and [frequency]: BR-PRL-024..029 over every active labour file of the frequency. */
    fun ordinary(
        period: PayrollPeriodService.Stored,
        frequency: PayFrequency,
        selfRun: UUID?,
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
        val files = files(period, frequency, selfRun)
        val attendance = attendance(period.id)
        val novelties = novelties(period.id)
        val ytd = if (facts.closesMonth) yearToDate(period, selfRun) else emptyMap()
        val rows = mutableListOf<RunLineRow>()
        for (file in files) {
            val salary = file.salary ?: continue
            val days = attendance[file.id].orEmpty()
            val novelty = novelties[file.id].orEmpty()
            val result =
                PayrollCalculator.ordinary(
                    facts,
                    EmployeeFacts(
                        fileId = file.id,
                        code = file.code,
                        guard = file.guard,
                        monthlySalary = salary,
                        hireDate = file.hireDate,
                        terminationDate = file.terminationDate,
                        attendance = days.map { it.fact },
                        absenceDays = novelty[NoveltyKind.AUSENCIA_DIAS.name] ?: 0,
                        vacationDays = novelty[NoveltyKind.VACACION_DIAS.name] ?: 0,
                        extraHours = novelty[NoveltyKind.HORAS_EXTRA.name] ?: 0,
                        doubleHours = novelty[NoveltyKind.HORAS_DOBLES.name] ?: 0,
                        yearToDate = ytd[file.id] ?: YearToDate(),
                    ),
                    parameters,
                )
            val shares = if (file.guard) shares(days, file.projectId) else listOf(file.projectId to 1L)
            var first = true
            result.lines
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
        }
        return Computation(
            rows,
            used
                .filter { it.pending }
                .map { it.key }
                .distinct()
                .sorted(),
        )
    }

    /** UC-PRL-017 `COMPLEMENTARIA`: one `AJUSTE` line per adjustment, on the labour file's own dimensions, no contribution (BR-PRL-030). */
    fun complementary(adjustments: List<RunAdjustmentRequest>): Computation {
        val files =
            jdbc
                .sql(
                    "SELECT f.id, f.branch_id, f.cost_centre_id, f.business_line_id, f.project_id FROM payroll_employee f " +
                        "WHERE f.tenant_id = :tenant AND f.id = ANY(:ids) ORDER BY f.id",
                ).param("tenant", TenantContext.require())
                .param("ids", SqlArrayValue("uuid", *adjustments.map { it.employeeId }.toTypedArray()))
                .query { rs, _ ->
                    rs.getObject("id", UUID::class.java) to
                        listOf(
                            rs.getObject("branch_id", UUID::class.java),
                            rs.getObject("cost_centre_id", UUID::class.java),
                            rs.getObject("business_line_id", UUID::class.java),
                            rs.getObject("project_id", UUID::class.java),
                        )
                }.list()
                .toMap()
        val rows =
            adjustments.map { adjustment ->
                val dims = files.getValue(adjustment.employeeId)
                RunLineRow(
                    fileId = adjustment.employeeId,
                    concept = "AJUSTE",
                    quantity = null,
                    amount = adjustment.amount,
                    branchId = checkNotNull(dims[0]),
                    costCentreId = dims[1],
                    businessLineId = dims[2],
                    projectId = dims[3],
                    adjustReason = adjustment.reason,
                )
            }
        return Computation(rows, emptyList())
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
            aguinaldoBp = policy.aguinaldoBp.toLong(),
            bono14Bp = policy.bono14Bp.toLong(),
            severanceBp = policy.severanceBp.toLong(),
            vacationBp = policy.vacationBp.toLong(),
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
     * The active labour files of [frequency] employed in the period, by code, each with the salary in force at the period's end and
     * whether the salary or the file changed since the last approved run (BR-PRL-020), in one statement.
     */
    private fun files(
        period: PayrollPeriodService.Stored,
        frequency: PayFrequency,
        selfRun: UUID?,
    ): List<FileRow> =
        jdbc
            .sql(
                "SELECT f.id, f.employee_code, f.scheme, f.hire_date, f.termination_date, f.branch_id, f.cost_centre_id, " +
                    "f.business_line_id, f.project_id, " +
                    "(SELECT s.monthly_salary FROM payroll_salary s WHERE s.tenant_id = f.tenant_id AND s.payroll_employee_id = f.id " +
                    "AND s.valid_from <= :end ORDER BY s.valid_from DESC LIMIT 1) AS salary, " +
                    "(l.at IS NOT NULL AND (f.updated_at > l.at OR EXISTS (SELECT 1 FROM payroll_salary s WHERE " +
                    "s.tenant_id = f.tenant_id " +
                    "AND s.payroll_employee_id = f.id AND s.created_at > l.at))) AS changed " +
                    "FROM payroll_employee f " +
                    "CROSS JOIN (SELECT max(r.approved_at) AS at FROM payroll_run r WHERE r.tenant_id = :tenant " +
                    "AND r.status IN ('APROBADA', 'PAGADA') AND r.kind = 'ORDINARIA' AND r.id IS DISTINCT FROM CAST(:self AS uuid)) l " +
                    "WHERE f.tenant_id = :tenant AND f.frequency = :frequency AND f.hire_date <= :end " +
                    "AND (f.termination_date IS NULL OR f.termination_date >= :start) ORDER BY f.employee_code, f.id",
            ).param("tenant", TenantContext.require())
            .param("frequency", frequency.name)
            .param("start", period.startDate)
            .param("end", period.endDate)
            .param("self", selfRun)
            .query { rs, _ ->
                FileRow(
                    id = rs.getObject("id", UUID::class.java),
                    code = rs.getString("employee_code"),
                    guard = rs.getString("scheme") == "TURNOS",
                    hireDate = rs.getObject("hire_date", LocalDate::class.java),
                    terminationDate = rs.getObject("termination_date", LocalDate::class.java),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    costCentreId = rs.getObject("cost_centre_id", UUID::class.java),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                    projectId = rs.getObject("project_id", UUID::class.java),
                    salary = rs.getLong("salary").takeUnless { rs.wasNull() },
                    changed = rs.getBoolean("changed"),
                )
            }.list()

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
        val taxable = "('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', 'HORAS_DOBLES', 'VACACION')"
        return jdbc
            .sql(
                "SELECT l.payroll_employee_id, " +
                    "coalesce(sum(l.amount) FILTER (WHERE l.concept IN $taxable AND r.period_end < :month), 0) AS taxable, " +
                    "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'IGSS_LABORAL' AND r.period_end < :month), 0) AS igss, " +
                    "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'ISR'), 0) AS isr, " +
                    "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'AGUINALDO_PAGO'), 0) AS aguinaldo, " +
                    "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'BONO14_PAGO'), 0) AS bono14 " +
                    "FROM payroll_run_line l JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                    "WHERE l.tenant_id = :tenant AND r.status IN ('APROBADA', 'PAGADA') AND r.period_end >= :year " +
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

    companion object {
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
