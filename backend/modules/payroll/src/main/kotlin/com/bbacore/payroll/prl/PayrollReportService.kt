package com.bbacore.payroll.prl

import com.bbacore.audit.api.AuditActor
import com.bbacore.audit.api.AuditEvent
import com.bbacore.audit.api.AuditWriter
import com.bbacore.partners.api.Employees
import com.bbacore.platform.api.error.ApiException
import com.bbacore.platform.api.error.GenericErrorCode
import com.bbacore.platform.api.export.Csv
import com.bbacore.platform.api.security.CurrentSession
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * UC-PRL-033, UC-PRL-034, UC-PRL-035, UC-PRL-044: the salary book of a year, the month's IGSS payroll, the ISR withheld in a month and an
 * employee's year of it. Read-only aggregates in SQL over the lines of the runs that are `APROBADA` or `PAGADA` (a voided or draft run is
 * left out), one statement each, the employees' names asked of `partners` after. Each file's download is audited as the other reports'.
 */
@Service
internal class PayrollReportService(
    private val jdbc: JdbcClient,
    private val audit: AuditWriter,
    private val employees: Employees,
) {
    // ---- UC-PRL-033 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun salaryBook(year: Int): SalaryBookResponse {
        val rows =
            jdbc
                .sql(
                    "SELECT f.id AS file_id, f.employee_id, f.employee_code, f.position, f.igss_number, r.id " +
                        "AS run_id, r.number, r.kind, " +
                        "p.start_date, p.end_date, $FIGURES FROM payroll_run_line l " +
                        "JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                        "WHERE l.tenant_id = :tenant AND r.status IN ('APROBADA', 'PAGADA') " +
                        "AND p.end_date >= :from AND p.end_date <= :to " +
                        "GROUP BY f.id, f.employee_id, f.employee_code, f.position, f.igss_number, r.id, " +
                        "r.number, r.kind, p.start_date, p.end_date " +
                        "ORDER BY f.employee_code, f.id, p.start_date, r.number, r.id",
                ).param("tenant", TenantContext.require())
                .param("from", LocalDate.of(year, 1, 1))
                .param("to", LocalDate.of(year, 12, 31))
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
        val names = employees.byIds(rows.map { it.first.employeeId }.distinct())
        val people =
            rows.groupBy { it.first.fileId }.values.map { group ->
                val head = group.first().first
                val lines = group.map { it.second }
                SalaryBookEmployee(
                    fileId = head.fileId,
                    employeeCode = head.code,
                    name = names[head.employeeId]?.name,
                    position = head.position,
                    igssNumber = head.igssNumber,
                    rows = lines,
                    totals = sum(lines.map { it.figures }),
                )
            }
        return SalaryBookResponse(year, people, sum(people.map { it.totals }))
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    fun salaryBookCsv(
        year: Int,
        session: CurrentSession,
    ): Csv {
        val book = salaryBook(year)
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
                    "Devengado",
                    "IGSS laboral",
                    "ISR",
                    "Descuentos de tienda",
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
        exported("payroll-salary-book", session, "year" to year)
        return csv
    }

    // ---- UC-PRL-034 ---------------------------------------------------------------------------------------------------------

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun igss(month: YearMonth): IgssReportResponse {
        val read =
            jdbc
                .sql(
                    "SELECT f.id AS file_id, f.employee_id, f.employee_code, f.igss_number, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept IN ('SALARIO', 'AUSENCIA', 'RELEVO_ORDINARIO', 'HORAS_EXTRA', " +
                        "'HORAS_DOBLES', 'VACACION')), 0) AS base, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'IGSS_LABORAL'), 0) AS worker, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'IGSS_PATRONAL'), 0) AS employer, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'INTECAP'), 0) AS intecap, " +
                        "coalesce(sum(l.amount) FILTER (WHERE l.concept = 'IRTRA'), 0) AS irtra " +
                        "FROM payroll_run_line l JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                        "WHERE l.tenant_id = :tenant AND r.status IN ('APROBADA', 'PAGADA') AND p.period_month = :month " +
                        "GROUP BY f.id, f.employee_id, f.employee_code, f.igss_number " +
                        "HAVING sum(l.amount) FILTER (WHERE l.concept IN ('IGSS_LABORAL', 'IGSS_PATRONAL', 'INTECAP', 'IRTRA')) <> 0 " +
                        "ORDER BY f.employee_code, f.id",
                ).param("tenant", TenantContext.require())
                .param("month", month.atDay(1))
                .query { rs, _ ->
                    rs.getObject("employee_id", UUID::class.java) to
                        IgssRow(
                            fileId = rs.getObject("file_id", UUID::class.java),
                            employeeCode = rs.getString("employee_code"),
                            name = null,
                            igssNumber = rs.getString("igss_number"),
                            base = rs.getLong("base"),
                            worker = rs.getLong("worker"),
                            employer = rs.getLong("employer"),
                            intecap = rs.getLong("intecap"),
                            irtra = rs.getLong("irtra"),
                        )
                }.list()
        val names = employees.byIds(read.map { it.first }.distinct())
        val rows = read.map { (employee, row) -> row.copy(name = names[employee]?.name) }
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
        return IgssReportResponse(month.toString(), rows, totals)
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
                    "SELECT f.id AS file_id, f.employee_id, f.employee_code, sum(l.amount) AS isr FROM payroll_run_line l " +
                        "JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "JOIN payroll_employee f ON f.tenant_id = l.tenant_id AND f.id = l.payroll_employee_id " +
                        "WHERE l.tenant_id = :tenant AND l.concept = 'ISR' AND r.status IN ('APROBADA', " +
                        "'PAGADA') AND p.period_month = :month " +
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
                        "FROM payroll_run_line l JOIN payroll_run r ON r.tenant_id = l.tenant_id AND r.id = l.run_id " +
                        "JOIN payroll_period p ON p.tenant_id = r.tenant_id AND p.id = r.period_id " +
                        "WHERE l.tenant_id = :tenant AND l.payroll_employee_id = :file AND r.status IN ('APROBADA', 'PAGADA') " +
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
        val igss = rs.getLong("f_igss")
        val isr = rs.getLong("f_isr")
        val store = rs.getLong("f_store")
        val gross = salary + absence + relief + overtime + double + vacation + bonus + aguinaldo + bono14 + adjustment
        val deductions = igss + isr + store
        return PayrollFigures(
            salary,
            absence,
            relief,
            overtime,
            double,
            vacation,
            bonus,
            aguinaldo,
            bono14,
            adjustment,
            gross,
            igss,
            isr,
            store,
            deductions,
            gross - deductions,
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
            gross = figures.sumOf { it.gross },
            igss = figures.sumOf { it.igss },
            isr = figures.sumOf { it.isr },
            storeDeduction = figures.sumOf { it.storeDeduction },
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
            f.gross,
            f.igss,
            f.isr,
            f.storeDeduction,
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
                "igss" to "IGSS_LABORAL",
                "isr" to "ISR",
                "store" to "DESCUENTO_TIENDA",
            ).joinToString(", ") { (name, concept) -> "coalesce(sum(l.amount) FILTER (WHERE l.concept = '$concept'), 0) AS f_$name" }
    }
}
