package com.bbacore.payroll.prl

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.org.api.CompanyProfile
import com.bbacore.org.api.DimensionKind
import com.bbacore.org.api.Dimensions
import com.bbacore.partners.api.Employees
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * UC-PRL-033, UC-PRL-034, UC-PRL-035, UC-PRL-044: the salary book of a year, the month's IGSS payroll, the ISR withheld in a month and an
 * employee's year of it. Read-only aggregates in SQL over the lines of the runs that are `CERRADA` or `PAGADA` (a voided or draft run is
 * left out), one statement each, the employees' names asked of `partners` after. Each file's download is audited as the other reports'.
 */
@Service
internal class PayrollReportService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val employees: Employees,
    private val dimensions: Dimensions,
    private val company: CompanyProfile,
    private val settings: PayrollSettingsService,
) {
    // ---- UC-PRL-033 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun salaryBook(
        year: Int,
        employeeId: UUID? = null,
    ): SalaryBookResponse {
        // T-PRL P4: one file's page; a file that is not the company's answers 404 (UC-PRL-033 E1).
        if (employeeId != null) {
            val found =
                jdbc
                    .sql("SELECT EXISTS (SELECT 1 FROM payroll_employee WHERE tenant_id = :tenant AND id = :id)")
                    .param("tenant", TenantContext.require())
                    .param("id", employeeId)
                    .query(Boolean::class.java)
                    .single()
            if (!found) throw ApiException(GenericErrorCode.RESOURCE_NOT_FOUND)
        }
        val rows =
            jdbc
                .sql(
                    "SELECT f.id AS file_id, f.employee_id, f.employee_code, f.position, f.igss_number, r.id " +
                        "AS run_id, r.number, r.kind, " +
                        "p.start_date, p.end_date, $FIGURES FROM payroll_posted_line l " +
                        "JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                        "WHERE l.tenant_id = :tenant " +
                        "AND p.end_date >= :from AND p.end_date <= :to " +
                        "AND (CAST(:file AS uuid) IS NULL OR f.id = CAST(:file AS uuid)) " +
                        "GROUP BY f.id, f.employee_id, f.employee_code, f.position, f.igss_number, r.id, " +
                        "r.number, r.kind, p.start_date, p.end_date " +
                        "ORDER BY f.employee_code, f.id, p.start_date, r.number, r.id",
                ).param("tenant", TenantContext.require())
                .param("from", LocalDate.of(year, 1, 1))
                .param("to", LocalDate.of(year, 12, 31))
                .param("file", employeeId)
                .query { rs, _ ->
                    Pair(
                        FileHead(
                            rs.getObject("file_id", UUID::class.java),
                            rs.getObject("employee_id", UUID::class.java),
                            rs.getString("employee_code"),
                            rs.getString("position"),
                            rs.getString("igss_number"),
                        ),
                        SalaryBookRow(
                            runId = rs.getObject("run_id", UUID::class.java),
                            runNumber = rs.getString("number"),
                            runKind = RunKind.valueOf(rs.getString("kind")),
                            periodStart = rs.getObject("start_date", LocalDate::class.java),
                            periodEnd = rs.getObject("end_date", LocalDate::class.java),
                            figures = figuresOf(rs),
                        ),
                    )
                }.list()
        val months = monthsOf(year, employeeId)
        val paidByFile = paidApplications(year, employeeId).groupBy({ it.fileId }, { it.amount }).mapValues { it.value.sum() }
        val ids = (rows.map { it.first.fileId } + months.keys).distinct()
        val heads = heads(ids)
        val names = employees.byIds(heads.values.map { it.employeeId }.distinct())
        val dims =
            dimensions.findAll(
                mapOf(
                    DimensionKind.BRANCH to heads.values.map { it.branchId },
                    DimensionKind.COST_CENTER to heads.values.mapNotNull { it.costCentreId },
                    DimensionKind.BUSINESS_LINE to heads.values.mapNotNull { it.businessLineId },
                ),
            )

        fun code(
            kind: DimensionKind,
            id: UUID?,
        ): DimensionCode? = id?.let { key -> dims[kind]?.get(key)?.let { DimensionCode(it.id, it.code) } }
        val byFile = rows.groupBy({ it.first.fileId }, { it.second })
        val people =
            ids.mapNotNull { heads[it] }.sortedWith(compareBy({ it.code }, { it.fileId })).map { head ->
                val lines = byFile[head.fileId].orEmpty()
                val person = names[head.employeeId]
                val monthly = (1..12).map { month -> months[head.fileId]?.get(month) ?: emptyMonth(month) }
                SalaryBookEmployee(
                    fileId = head.fileId,
                    employeeCode = head.code,
                    name = person?.name,
                    position = head.position,
                    igssNumber = head.igssNumber,
                    identity =
                        SalaryBookIdentity(
                            code = head.code,
                            name = person?.name,
                            position = head.position,
                            hireDate = head.hireDate,
                            terminationDate = head.terminationDate,
                            igssNumber = head.igssNumber,
                            birthDate = head.birthDate,
                            gender = head.gender,
                            nationality = head.nationality,
                            department = head.department,
                            section = head.section,
                            branch = code(DimensionKind.BRANCH, head.branchId),
                            costCentre = code(DimensionKind.COST_CENTER, head.costCentreId),
                            businessLine = code(DimensionKind.BUSINESS_LINE, head.businessLineId),
                            // A legal folio prints the DPI: only for one file asked by id, never in the listing (UC-PRL-033).
                            dpi = if (employeeId != null) person?.cui else null,
                        ),
                    months = monthly,
                    yearTotals = totalOf(monthly),
                    folio = null,
                    rows = lines,
                    totals = withPaidApplications(sum(lines.map { it.figures }), paidByFile[head.fileId] ?: 0L),
                )
            }
        val issuer = company.issuer()
        val employer = SalaryBookEmployer(issuer?.legalName, issuer?.nit ?: company.nit(), settings.get().employerIgssNumber)
        return SalaryBookResponse(year, employer, people, sum(people.map { it.totals }))
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun salaryBookCsv(
        year: Int,
        employeeId: UUID?,
        session: CurrentSession,
    ): Csv {
        val book = salaryBook(year, employeeId)
        val csv =
            Csv()
                .row("Libro de salarios $year")
                .row(
                    "Código",
                    "Nombre",
                    "Puesto",
                    "Número de IGSS",
                    "Planilla",
                    "Tipo",
                    "Desde",
                    "Hasta",
                    "Salario",
                    "Ausencias",
                    "Relevos",
                    "Horas extra",
                    "Horas dobles",
                    "Vacaciones",
                    "Bonificación",
                    "Aguinaldo",
                    "Bono 14",
                    "Ajustes",
                    "Comisión",
                    "Bono extra",
                    "Incentivo",
                    "Aplicaciones netas",
                    "Anticipo",
                    "Devengado",
                    "IGSS laboral",
                    "ISR",
                    "Préstamo",
                    "Cuota asociación",
                    "Retención judicial",
                    "Anticipo extraordinario",
                    "Anticipo aplicado",
                    "Deducciones",
                    "Líquido",
                )
        book.employees.forEach { person ->
            person.rows.forEach { row ->
                csv.row(
                    person.employeeCode,
                    person.name,
                    person.position,
                    person.igssNumber,
                    row.runNumber,
                    row.runKind.name,
                    row.periodStart.toString(),
                    row.periodEnd.toString(),
                    *money(row.figures),
                )
            }
        }
        csv.row("Total", "", "", "", "", "", "", "", *money(book.totals))
        exported("payroll-salary-book", session, "year" to year, "employeeId" to employeeId?.toString())
        return csv
    }

    // ---- UC-PRL-034 ---------------------------------------------------------------------------------------------------------

    private val contributionConcepts = PayrollCalculator.CONTRIBUTION_CONCEPTS.joinToString(", ") { "'$it'" }

    /** The files whose `COTIZACION_INCENTIVO` in force on [end] is on (BR-PRL-045): the last row by `valid_from`, as a run reads it. */
    private fun incentiveOptIns(
        files: List<UUID>,
        end: LocalDate,
    ): Map<UUID, Boolean> =
        if (files.isEmpty()) {
            emptyMap()
        } else {
            jdbc
                .sql(
                    "SELECT DISTINCT ON (payroll_employee_id) payroll_employee_id, opt_in FROM payroll_pay_concept " +
                        "WHERE tenant_id = :tenant AND kind = 'COTIZACION_INCENTIVO' AND valid_from <= :end " +
                        "AND payroll_employee_id = ANY(:ids) ORDER BY payroll_employee_id, valid_from DESC",
                ).param("tenant", TenantContext.require())
                .param("end", end)
                .param("ids", SqlArrayValue("uuid", *files.toTypedArray()))
                .query { rs, _ -> rs.getObject("payroll_employee_id", UUID::class.java) to rs.getBoolean("opt_in") }
                .list()
                .toMap()
        }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun igss(month: YearMonth): IgssReportResponse {
        val read =
            jdbc
                .sql(
                    "SELECT f.id AS file_id, f.employee_id, f.employee_code, f.igss_number, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept IN ($contributionConcepts)), 0) AS core, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'BONIFICACION' AND p.kind <> 'Q1'), 0) AS incentive_bonus, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'IGSS_LABORAL'), 0) AS worker, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'IGSS_PATRONAL'), 0) AS employer, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'INTECAP'), 0) AS intecap, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'IRTRA'), 0) AS irtra " +
                        "FROM payroll_posted_line l JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                        "WHERE l.tenant_id = :tenant AND p.period_month = :month " +
                        "GROUP BY f.id, f.employee_id, f.employee_code, f.igss_number " +
                        "HAVING sum(l.amount) FILTER (WHERE l.concept IN ('IGSS_LABORAL', 'IGSS_PATRONAL', 'INTECAP', 'IRTRA')) <> 0 " +
                        "ORDER BY f.employee_code, f.id",
                ).param("tenant", TenantContext.require())
                .param("month", month.atDay(1))
                .query { rs, _ ->
                    Triple(
                        rs.getObject("employee_id", UUID::class.java),
                        rs.getLong("incentive_bonus"),
                        IgssRow(
                            fileId = rs.getObject("file_id", UUID::class.java),
                            employeeCode = rs.getString("employee_code"),
                            name = null,
                            igssNumber = rs.getString("igss_number"),
                            base = rs.getLong("core"),
                            worker = rs.getLong("worker"),
                            employer = rs.getLong("employer"),
                            intecap = rs.getLong("intecap"),
                            irtra = rs.getLong("irtra"),
                        ),
                    )
                }.list()
        // The base is the calculator's: the always-in earnings plus the incentive bonus of the closing run for a file that opts in, the
        // opt-in in force on the month's end (BR-PRL-045), the one the closing run read.
        val optIns = incentiveOptIns(read.map { it.third.fileId }, month.atEndOfMonth())
        val names = employees.byIds(read.map { it.first }.distinct())
        val rows =
            read.map { (employee, incentiveBonus, row) ->
                row.copy(
                    name = names[employee]?.name,
                    base = PayrollCalculator.contributionBase(row.base, incentiveBonus, optIns[row.fileId] ?: false),
                )
            }
        val totals =
            if (rows.isEmpty()) {
                null
            } else {
                IgssTotals(
                    base = rows.sumOf { it.base },
                    worker = rows.sumOf { it.worker },
                    employer = rows.sumOf { it.employer },
                    intecap = rows.sumOf { it.intecap },
                    irtra = rows.sumOf { it.irtra },
                )
            }
        return IgssReportResponse(month.toString(), settings.get().employerIgssNumber, rows, totals)
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun igssCsv(
        month: YearMonth,
        session: CurrentSession,
    ): Csv {
        val report = igss(month)
        val csv =
            Csv()
                .row("Planilla de IGSS ${report.month}")
                .row("Número patronal de IGSS", report.employerIgssNumber)
                .row("Código", "Nombre", "Número de IGSS", "Base", "Cuota laboral", "Cuota patronal", "INTECAP", "IRTRA")
        report.rows.forEach {
            csv.row(
                it.employeeCode,
                it.name,
                it.igssNumber,
                Csv.money(it.base),
                Csv.money(it.worker),
                Csv.money(it.employer),
                Csv.money(it.intecap),
                Csv.money(it.irtra),
            )
        }
        report.totals?.let {
            csv.row(
                "Total",
                "",
                "",
                Csv.money(it.base),
                Csv.money(it.worker),
                Csv.money(it.employer),
                Csv.money(it.intecap),
                Csv.money(it.irtra),
            )
        }
        exported("payroll-igss", session, "month" to month.toString())
        return csv
    }

    // ---- UC-PRL-035 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun isr(month: YearMonth): IsrReportResponse {
        val read =
            jdbc
                .sql(
                    "SELECT f.id AS file_id, f.employee_id, f.employee_code, sum(l.amount) AS isr FROM payroll_posted_line l " +
                        "JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                        "WHERE l.tenant_id = :tenant AND l.concept = 'ISR' AND p.period_month = :month " +
                        "GROUP BY f.id, f.employee_id, f.employee_code HAVING sum(l.amount) <> 0 ORDER BY f.employee_code, f.id",
                ).param("tenant", TenantContext.require())
                .param("month", month.atDay(1))
                .query { rs, _ ->
                    Triple(
                        rs.getObject("employee_id", UUID::class.java),
                        rs.getObject("file_id", UUID::class.java),
                        rs.getString("employee_code") to rs.getLong("isr"),
                    )
                }.list()
        val names = employees.byIds(read.map { it.first }.distinct())
        val rows =
            read.map { (employee, file, figures) ->
                IsrRow(file, figures.first, names[employee]?.name, names[employee]?.nit, figures.second)
            }
        return IsrReportResponse(month.toString(), TAX_TYPE, rows, rows.sumOf { it.isr })
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun isrCsv(
        month: YearMonth,
        session: CurrentSession,
    ): Csv {
        val report = isr(month)
        val csv = Csv().row("ISR de asalariados ${report.month}").row("Código", "Nombre", "NIT", "ISR retenido")
        report.rows.forEach { csv.row(it.employeeCode, it.name, it.nit, Csv.money(it.isr)) }
        csv.row("Total", "", "", Csv.money(report.total))
        exported("payroll-isr", session, "month" to month.toString())
        return csv
    }

    // ---- UC-PRL-044 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun certificate(
        fileId: UUID,
        year: Int,
    ): IsrCertificateResponse {
        val file =
            jdbc
                .sql("SELECT employee_id, employee_code FROM payroll_employee WHERE tenant_id = :tenant AND id = :id")
                .param("tenant", TenantContext.require())
                .param("id", fileId)
                .query { rs, _ -> rs.getObject("employee_id", UUID::class.java) to rs.getString("employee_code") }
                .optional()
                .orElseThrow { ApiException(GenericErrorCode.RESOURCE_NOT_FOUND) }
        val months =
            jdbc
                .sql(
                    "SELECT p.period_month, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', " +
                        "'HORAS_DOBLES', 'VACACION', 'AJUSTE')), 0) AS earnings, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'BONIFICACION'), 0) AS bonus, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept IN ('AGUINALDO_PAGO', 'BONO14_PAGO')), 0) AS aguinaldo, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'IGSS_LABORAL'), 0) AS igss, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'ISR'), 0) AS isr " +
                        "FROM payroll_posted_line l JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "WHERE l.tenant_id = :tenant AND l.payroll_employee_id = :file " +
                        "AND p.period_month >= :from AND p.period_month <= :to GROUP BY p.period_month ORDER BY p.period_month",
                ).param("tenant", TenantContext.require())
                .param("file", fileId)
                .param("from", LocalDate.of(year, 1, 1))
                .param("to", LocalDate.of(year, 12, 1))
                .query { rs, _ ->
                    IsrCertificateMonth(
                        month = YearMonth.from(rs.getObject("period_month", LocalDate::class.java)).toString(),
                        earnings = rs.getLong("earnings"),
                        bonus = rs.getLong("bonus"),
                        aguinaldoBono14 = rs.getLong("aguinaldo"),
                        igss = rs.getLong("igss"),
                        isr = rs.getLong("isr"),
                    )
                }.list()
        val person = employees.byIds(listOf(file.first))[file.first]
        return IsrCertificateResponse(
            fileId = fileId,
            employeeCode = file.second,
            name = person?.name,
            cui = person?.cui,
            nit = person?.nit,
            year = year,
            months = months,
            totals =
                IsrCertificateMonth(
                    month = year.toString(),
                    earnings = months.sumOf { it.earnings },
                    bonus = months.sumOf { it.bonus },
                    aguinaldoBono14 = months.sumOf { it.aguinaldoBono14 },
                    igss = months.sumOf { it.igss },
                    isr = months.sumOf { it.isr },
                ),
        )
    }

    // ---- shared -------------------------------------------------------------------------------------------------------------

    private class FileHead(
        val fileId: UUID,
        val employeeId: UUID,
        val code: String,
        val position: String,
        val igssNumber: String?,
    )

    private class FileIdentity(
        val fileId: UUID,
        val employeeId: UUID,
        val code: String,
        val position: String,
        val igssNumber: String?,
        val hireDate: LocalDate,
        val terminationDate: LocalDate?,
        val branchId: UUID,
        val costCentreId: UUID?,
        val businessLineId: UUID?,
        val birthDate: LocalDate?,
        val gender: String?,
        val nationality: String?,
        val department: String?,
        val section: String?,
    )

    /** The identity columns of the labour files [ids], by file id, in one statement. */
    private fun heads(ids: List<UUID>): Map<UUID, FileIdentity> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT f.id, f.employee_id, f.employee_code, f.position, f.igss_number, f.hire_date, f.termination_date, f.branch_id, " +
                    "f.cost_centre_id, f.business_line_id, f.birth_date, f.gender, f.nationality, f.department, f.section " +
                    "FROM payroll_employee f WHERE f.tenant_id = :tenant AND f.id = ANY(:ids) ORDER BY f.employee_code, f.id",
            ).param("tenant", TenantContext.require())
            .param("ids", SqlArrayValue("uuid", *ids.toTypedArray()))
            .query { rs, _ ->
                FileIdentity(
                    fileId = rs.getObject("id", UUID::class.java),
                    employeeId = rs.getObject("employee_id", UUID::class.java),
                    code = rs.getString("employee_code"),
                    position = rs.getString("position"),
                    igssNumber = rs.getString("igss_number"),
                    hireDate = rs.getObject("hire_date", LocalDate::class.java),
                    terminationDate = rs.getObject("termination_date", LocalDate::class.java),
                    branchId = rs.getObject("branch_id", UUID::class.java),
                    costCentreId = rs.getObject("cost_centre_id", UUID::class.java),
                    businessLineId = rs.getObject("business_line_id", UUID::class.java),
                    birthDate = rs.getObject("birth_date", LocalDate::class.java),
                    gender = rs.getString("gender"),
                    nationality = rs.getString("nationality"),
                    department = rs.getString("department"),
                    section = rs.getString("section"),
                )
            }.list()
            .associateBy { it.fileId }
    }

    /**
     * T-PRL P4, UC-PRL-033: each file's twelve columns of V270's page for every month of [year] that holds something: the lines of the
     * `CERRADA` and `PAGADA` runs by the month their period ends in, and the benefit applications paid in the month (by payment date;
     * a voided one is `ANULADA` and left out). The advance's `ANTICIPO` line is the `advance` column only and its settlement's
     * `ANTICIPO_APLICADO` is no deduction of the page, so that the `balance` (net less advance) is what the settlement pays.
     */
    private fun monthsOf(
        year: Int,
        employeeId: UUID?,
    ): Map<UUID, Map<Int, SalaryBookMonth>> {
        fun lines(
            alias: String,
            vararg concepts: String,
        ) = "coalesce(sum(l.amount) FILTER (WHERE l.concept IN (${concepts.joinToString { "'$it'" }})), 0) AS $alias"

        val raw = mutableMapOf<Pair<UUID, Int>, LongArray>()
        val from = LocalDate.of(year, 1, 1)
        val to = LocalDate.of(year, 12, 31)
        // [ordinary, overtime, other, vacation, incentive, aguinaldo, bono14, severance, igss, isr, otherDeductions, advance]
        jdbc
            .sql(
                "SELECT l.payroll_employee_id AS file_id, CAST(extract(month FROM p.end_date) AS int) AS m, " +
                    lines("ordinary", "SALARIO", "AUSENCIA", "RELEVO_ORDINARIO") + ", " +
                    lines("overtime", "HORAS_EXTRA", "HORAS_DOBLES") + ", " +
                    lines("other", "COMISION", "BONO_EXTRA", "AJUSTE") + ", " +
                    lines("vacation", "VACACION") + ", " +
                    lines("incentive", "BONIFICACION", "INCENTIVO_PRODUCTIVIDAD") + ", " +
                    "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'AGUINALDO_PAGO' " +
                    "OR (l.concept = 'APLICACION_NETEADA' AND r.kind = 'AGUINALDO')), 0) AS aguinaldo, " +
                    "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'BONO14_PAGO' " +
                    "OR (l.concept = 'APLICACION_NETEADA' AND r.kind = 'BONO14')), 0) AS bono14, " +
                    lines("igss", "IGSS_LABORAL") + ", " +
                    lines("isr", "ISR") + ", " +
                    lines("deductions", "PRESTAMO_ABONO", "CUOTA_ASOCIACION", "RETENCION_JUDICIAL", "ANTICIPO_EXTRAORDINARIO") + ", " +
                    lines("advance", "ANTICIPO") + " " +
                    "FROM payroll_posted_line l JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                    "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                    "WHERE l.tenant_id = :tenant AND p.end_date >= :from AND p.end_date <= :to " +
                    "AND (CAST(:file AS uuid) IS NULL OR l.payroll_employee_id = CAST(:file AS uuid)) " +
                    "GROUP BY l.payroll_employee_id, extract(month FROM p.end_date) ORDER BY 1, 2",
            ).param("tenant", TenantContext.require())
            .param("from", from)
            .param("to", to)
            .param("file", employeeId)
            .query { rs, _ ->
                val key = rs.getObject("file_id", UUID::class.java) to rs.getInt("m")
                raw.getOrPut(key) { LongArray(FIGURE_COUNT) }.also {
                    it[ORDINARY] += rs.getLong("ordinary")
                    it[OVERTIME] += rs.getLong("overtime")
                    it[OTHER] += rs.getLong("other")
                    it[VACATION] += rs.getLong("vacation")
                    it[INCENTIVE] += rs.getLong("incentive")
                    it[AGUINALDO] += rs.getLong("aguinaldo")
                    it[BONO14] += rs.getLong("bono14")
                    it[IGSS] += rs.getLong("igss")
                    it[ISR] += rs.getLong("isr")
                    it[DEDUCTIONS] += rs.getLong("deductions")
                    it[ADVANCE] += rs.getLong("advance")
                }
            }.list()
        paidApplications(year, employeeId).forEach { paid ->
            val slot =
                when (paid.benefit) {
                    "AGUINALDO" -> AGUINALDO
                    "BONO14" -> BONO14
                    else -> SEVERANCE
                }
            raw.getOrPut(paid.fileId to paid.month) { LongArray(FIGURE_COUNT) }[slot] += paid.amount
        }
        return raw.entries
            .groupBy({ it.key.first }, { it.key.second to monthOf(it.key.second, it.value) })
            .mapValues { it.value.toMap() }
    }

    /** The cash applications of aguinaldo, Bono 14 and severance paid in [year], by file, benefit and the month of payment. */
    private fun paidApplications(
        year: Int,
        employeeId: UUID?,
    ): List<PaidApplication> =
        jdbc
            .sql(
                "SELECT a.payroll_employee_id AS file_id, a.benefit, CAST(extract(month FROM a.payment_date) AS int) AS m, " +
                    "sum(a.amount)::bigint AS amount FROM payroll_benefit_application a " +
                    "WHERE a.tenant_id = :tenant AND a.status = 'PAGADA' AND a.payment_date >= :from AND a.payment_date <= :to " +
                    "AND (CAST(:file AS uuid) IS NULL OR a.payroll_employee_id = CAST(:file AS uuid)) " +
                    "GROUP BY a.payroll_employee_id, a.benefit, extract(month FROM a.payment_date) ORDER BY 1, 2, 3",
            ).param("tenant", TenantContext.require())
            .param("from", LocalDate.of(year, 1, 1))
            .param("to", LocalDate.of(year, 12, 31))
            .param("file", employeeId)
            .query { rs, _ ->
                PaidApplication(
                    rs.getObject("file_id", UUID::class.java),
                    rs.getString("benefit"),
                    rs.getInt("m"),
                    rs.getLong("amount"),
                )
            }.list()

    private class PaidApplication(
        val fileId: UUID,
        val benefit: String,
        val month: Int,
        val amount: Long,
    )

    /**
     * UC-PRL-033 (user, 2026-12-18): a year's totals follow the monthly page, which counts a cash application in the month it was paid.
     * The run that nets the application carries it as a negative line, so the sum of the runs alone is short by what the applications
     * paid in the year hold: [paid] is added to the netting figure (a year in which every application is netted nets to zero there), to
     * `gross` and to `net`.
     */
    private fun withPaidApplications(
        figures: PayrollFigures,
        paid: Long,
    ) = figures.copy(nettedApplication = figures.nettedApplication + paid, gross = figures.gross + paid, net = figures.net + paid)

    private fun monthOf(
        month: Int,
        v: LongArray,
    ): SalaryBookMonth {
        val income = v[ORDINARY] + v[OVERTIME] + v[OTHER] + v[VACATION] + v[INCENTIVE] + v[AGUINALDO] + v[BONO14] + v[SEVERANCE]
        val deductions = v[IGSS] + v[ISR] + v[DEDUCTIONS]
        val net = income - deductions
        return SalaryBookMonth(
            month = month,
            ordinary = v[ORDINARY],
            overtime = v[OVERTIME],
            otherSalaries = v[OTHER],
            vacation = v[VACATION],
            incentive = v[INCENTIVE],
            aguinaldo = v[AGUINALDO],
            bono14 = v[BONO14],
            severance = v[SEVERANCE],
            totalIncome = income,
            igss = v[IGSS],
            isr = v[ISR],
            otherDeductions = v[DEDUCTIONS],
            totalDeductions = deductions,
            net = net,
            advance = v[ADVANCE],
            balance = net - v[ADVANCE],
        )
    }

    private fun emptyMonth(month: Int) = monthOf(month, LongArray(FIGURE_COUNT))

    private fun totalOf(months: List<SalaryBookMonth>) =
        SalaryBookMonth(
            month = 0,
            ordinary = months.sumOf { it.ordinary },
            overtime = months.sumOf { it.overtime },
            otherSalaries = months.sumOf { it.otherSalaries },
            vacation = months.sumOf { it.vacation },
            incentive = months.sumOf { it.incentive },
            aguinaldo = months.sumOf { it.aguinaldo },
            bono14 = months.sumOf { it.bono14 },
            severance = months.sumOf { it.severance },
            totalIncome = months.sumOf { it.totalIncome },
            igss = months.sumOf { it.igss },
            isr = months.sumOf { it.isr },
            otherDeductions = months.sumOf { it.otherDeductions },
            totalDeductions = months.sumOf { it.totalDeductions },
            net = months.sumOf { it.net },
            advance = months.sumOf { it.advance },
            balance = months.sumOf { it.balance },
        )

    private fun figuresOf(rs: ResultSet): PayrollFigures {
        val salary = rs.getLong("f_salary")
        val absence = rs.getLong("f_absence")
        val relief = rs.getLong("f_relief")
        val overtime = rs.getLong("f_overtime")
        val double = rs.getLong("f_double")
        val vacation = rs.getLong("f_vacation")
        val bonus = rs.getLong("f_bonus")
        val aguinaldo = rs.getLong("f_aguinaldo")
        val bono14 = rs.getLong("f_bono14")
        val adjustment = rs.getLong("f_adjustment")
        val commission = rs.getLong("f_commission")
        val extraBonus = rs.getLong("f_extra_bonus")
        val productivityIncentive = rs.getLong("f_incentive")
        val nettedApplication = rs.getLong("f_netted")
        val advance = rs.getLong("f_advance")
        val igss = rs.getLong("f_igss")
        val isr = rs.getLong("f_isr")
        val loan = rs.getLong("f_loan")
        val associationFee = rs.getLong("f_fee")
        val judicial = rs.getLong("f_judicial")
        val salaryAdvance = rs.getLong("f_salary_advance")
        val advanceApplied = rs.getLong("f_advance_applied")
        // The advance and its settlement's netting stay in their own fields, outside gross and deductions, so that the sum over an
        // advance run and its settlement counts the month's earnings once; the net still equals the run line's own net.
        val gross =
            salary + absence + relief + overtime + double + vacation + bonus + aguinaldo + bono14 + adjustment +
                commission + extraBonus + productivityIncentive + nettedApplication
        val deductions = igss + isr + loan + associationFee + judicial + salaryAdvance
        return PayrollFigures(
            salary = salary,
            absence = absence,
            relief = relief,
            overtime = overtime,
            doubleTime = double,
            vacation = vacation,
            bonus = bonus,
            aguinaldo = aguinaldo,
            bono14 = bono14,
            adjustment = adjustment,
            commission = commission,
            extraBonus = extraBonus,
            productivityIncentive = productivityIncentive,
            nettedApplication = nettedApplication,
            advance = advance,
            gross = gross,
            igss = igss,
            isr = isr,
            loan = loan,
            associationFee = associationFee,
            judicial = judicial,
            salaryAdvance = salaryAdvance,
            advanceApplied = advanceApplied,
            deductions = deductions,
            net = gross - deductions + advance - advanceApplied,
        )
    }

    private fun sum(figures: List<PayrollFigures>) =
        PayrollFigures(
            salary = figures.sumOf { it.salary },
            absence = figures.sumOf { it.absence },
            relief = figures.sumOf { it.relief },
            overtime = figures.sumOf { it.overtime },
            doubleTime = figures.sumOf { it.doubleTime },
            vacation = figures.sumOf { it.vacation },
            bonus = figures.sumOf { it.bonus },
            aguinaldo = figures.sumOf { it.aguinaldo },
            bono14 = figures.sumOf { it.bono14 },
            adjustment = figures.sumOf { it.adjustment },
            commission = figures.sumOf { it.commission },
            extraBonus = figures.sumOf { it.extraBonus },
            productivityIncentive = figures.sumOf { it.productivityIncentive },
            nettedApplication = figures.sumOf { it.nettedApplication },
            advance = figures.sumOf { it.advance },
            gross = figures.sumOf { it.gross },
            igss = figures.sumOf { it.igss },
            isr = figures.sumOf { it.isr },
            loan = figures.sumOf { it.loan },
            associationFee = figures.sumOf { it.associationFee },
            judicial = figures.sumOf { it.judicial },
            salaryAdvance = figures.sumOf { it.salaryAdvance },
            advanceApplied = figures.sumOf { it.advanceApplied },
            deductions = figures.sumOf { it.deductions },
            net = figures.sumOf { it.net },
        )

    private fun money(f: PayrollFigures): Array<Any?> =
        listOf(
            f.salary,
            f.absence,
            f.relief,
            f.overtime,
            f.doubleTime,
            f.vacation,
            f.bonus,
            f.aguinaldo,
            f.bono14,
            f.adjustment,
            f.commission,
            f.extraBonus,
            f.productivityIncentive,
            f.nettedApplication,
            f.advance,
            f.gross,
            f.igss,
            f.isr,
            f.loan,
            f.associationFee,
            f.judicial,
            f.salaryAdvance,
            f.advanceApplied,
            f.deductions,
            f.net,
        ).map { Csv.money(it) }.toTypedArray()

    private fun exported(
        report: String,
        session: CurrentSession,
        vararg parameters: Pair<String, Any?>,
    ) {
        audit.write(
            AuditEvent(
                actor = AuditActor.User(session.userId),
                action = "report.export",
                entityType = "report",
                entityId = null,
                after = mapOf("report" to report, "format" to "csv") + parameters,
            ),
        )
    }

    private companion object {
        const val TAX_TYPE = "ISR_ASALARIADOS"

        // The slots of a month's raw figures (T-PRL P4).
        const val ORDINARY = 0
        const val OVERTIME = 1
        const val OTHER = 2
        const val VACATION = 3
        const val INCENTIVE = 4
        const val AGUINALDO = 5
        const val BONO14 = 6
        const val SEVERANCE = 7
        const val IGSS = 8
        const val ISR = 9
        const val DEDUCTIONS = 10
        const val ADVANCE = 11
        const val FIGURE_COUNT = 12

        /** One column per concept of the salary book, named `f_<concept>`. */
        val FIGURES =
            listOf(
                "salary" to "SALARIO",
                "absence" to "AUSENCIA",
                "relief" to "RELEVO_ORDINARIO",
                "overtime" to "HORAS_EXTRA",
                "double" to "HORAS_DOBLES",
                "vacation" to "VACACION",
                "bonus" to "BONIFICACION",
                "aguinaldo" to "AGUINALDO_PAGO",
                "bono14" to "BONO14_PAGO",
                "adjustment" to "AJUSTE",
                "commission" to "COMISION",
                "extra_bonus" to "BONO_EXTRA",
                "incentive" to "INCENTIVO_PRODUCTIVIDAD",
                "netted" to "APLICACION_NETEADA",
                "advance" to "ANTICIPO",
                "igss" to "IGSS_LABORAL",
                "isr" to "ISR",
                "loan" to "PRESTAMO_ABONO",
                "fee" to "CUOTA_ASOCIACION",
                "judicial" to "RETENCION_JUDICIAL",
                "salary_advance" to "ANTICIPO_EXTRAORDINARIO",
                "advance_applied" to "ANTICIPO_APLICADO",
            ).joinToString(", ") { (name, concept) -> "coalesce(sum(l.amount) FILTER (WHERE l.concept = '$concept'), 0) AS f_$name" }
    }
}
