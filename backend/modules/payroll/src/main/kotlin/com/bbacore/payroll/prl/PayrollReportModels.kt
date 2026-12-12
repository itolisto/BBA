package com.bbacore.payroll.prl

import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.util.UUID

/** Every concept of the salary book, in cents; the absence is negative (BR-PRL-015). */
internal data class PayrollFigures(
    val salary: Long,
    val absence: Long,
    val relief: Long,
    @field:Schema(description = "Overtime, shown apart as BR-PRL-015 asks")
    val overtime: Long,
    val doubleTime: Long,
    val vacation: Long,
    val bonus: Long,
    val aguinaldo: Long,
    val bono14: Long,
    val adjustment: Long,
    @field:Schema(description = "Every earning above")
    val gross: Long,
    @field:Schema(description = "The worker's IGSS")
    val igss: Long,
    val isr: Long,
    val storeDeduction: Long,
    @field:Schema(description = "The IGSS, the ISR and the store deductions")
    val deductions: Long,
    val net: Long,
)

/** One employee in one approved or paid run of the year. */
internal data class SalaryBookRow(
    val runId: UUID,
    val runNumber: String,
    val runKind: RunKind,
    val periodStart: LocalDate,
    val periodEnd: LocalDate,
    val figures: PayrollFigures,
)

internal data class SalaryBookEmployee(
    @field:Schema(description = "The labour file's id")
    val fileId: UUID,
    val employeeCode: String,
    val name: String?,
    val position: String,
    val igssNumber: String?,
    val rows: List<SalaryBookRow>,
    val totals: PayrollFigures,
)

/** UC-PRL-033: the salary book of a year (BR-PRL-015), per employee and run, from the approved and paid runs. */
internal data class SalaryBookResponse(
    val year: Int,
    val employees: List<SalaryBookEmployee>,
    val totals: PayrollFigures,
)

/** One employee of the month's IGSS payroll. */
internal data class IgssRow(
    val fileId: UUID,
    val employeeCode: String,
    val name: String?,
    val igssNumber: String?,
    @field:Schema(description = "Cents: the base of BR-PRL-027, the salary, relief, vacation, overtime and double pay less the absences")
    val base: Long,
    @field:Schema(description = "The worker's share")
    val worker: Long,
    @field:Schema(description = "The employer's share")
    val employer: Long,
    val intecap: Long,
    val irtra: Long,
)

/** The month's totals of the IGSS payroll. */
internal data class IgssTotals(
    val base: Long,
    val worker: Long,
    val employer: Long,
    val intecap: Long,
    val irtra: Long,
)

/** UC-PRL-034: the month's IGSS payroll, per employee, for the IGSS filing (BR-TAX-017). */
internal data class IgssReportResponse(
    @field:Schema(description = "`YYYY-MM`")
    val month: String,
    val rows: List<IgssRow>,
    val totals: IgssTotals?,
)

internal data class IsrRow(
    val fileId: UUID,
    val employeeCode: String,
    val name: String?,
    val nit: String?,
    @field:Schema(description = "Cents withheld in the month's approved runs")
    val isr: Long,
)

/** UC-PRL-035: the ISR withheld from salaries in a month: the total is what 14h's payment of type `ISR_ASALARIADOS` pays. */
internal data class IsrReportResponse(
    @field:Schema(description = "`YYYY-MM`")
    val month: String,
    @field:Schema(description = "The tax type of 14h's payment to SAT that pays it")
    val taxType: String,
    val rows: List<IsrRow>,
    @field:Schema(description = "Cents")
    val total: Long,
)

internal data class IsrCertificateMonth(
    @field:Schema(description = "`YYYY-MM`")
    val month: String,
    @field:Schema(description = "Cents: salary, relief, overtime, double pay, vacation and adjustments, less the absences")
    val earnings: Long,
    val bonus: Long,
    @field:Schema(description = "The aguinaldo and the Bono 14 paid")
    val aguinaldoBono14: Long,
    val igss: Long,
    val isr: Long,
)

/** UC-PRL-044: an employee's year of ISR withheld on salaries (BR-PRL-016), from the approved and paid runs. */
internal data class IsrCertificateResponse(
    val fileId: UUID,
    val employeeCode: String,
    val name: String?,
    val cui: String?,
    val nit: String?,
    val year: Int,
    val months: List<IsrCertificateMonth>,
    val totals: IsrCertificateMonth,
)
