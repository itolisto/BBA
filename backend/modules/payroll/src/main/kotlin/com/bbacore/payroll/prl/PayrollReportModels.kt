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
    @field:Schema(description = "The standing commission (COMISION), an earning of the run that closes the month")
    val commission: Long,
    @field:Schema(description = "The extra salary bonus (BONO_EXTRA), an earning")
    val extraBonus: Long,
    @field:Schema(
        description =
            "The productivity incentive (INCENTIVO_PRODUCTIVIDAD), an earning; the bonus is the `bonus` column " +
                "(not the monthly page's `incentive`, which adds the two)",
    )
    val productivityIncentive: Long,
    @field:Schema(
        description =
            "What a benefit run nets of the employee's paid applications (APLICACION_NETEADA), negative or zero. In an employee's " +
                "or the book's `totals` the cash applications paid in the year are added (counted where paid, as the monthly page " +
                "does), so an application netted within the year nets to zero there; it is also in `gross` and `net` of the totals, " +
                "never in a run's row",
    )
    val nettedApplication: Long,
    @field:Schema(
        description =
            "The fortnight advance of an ANTICIPO run (ANTICIPO), the one line of that run; it is in neither `gross` nor " +
                "`deductions`, so that a year's totals count it once (it is added to `net`)",
    )
    val advance: Long,
    @field:Schema(description = "Every earning above but the advance: a settlement's gross is the month's, an advance run's is 0")
    val gross: Long,
    @field:Schema(description = "The worker's IGSS")
    val igss: Long,
    val isr: Long,
    @field:Schema(description = "The instalment of the employee's loan (PRESTAMO_ABONO)")
    val loan: Long,
    @field:Schema(description = "The association fee (CUOTA_ASOCIACION)")
    val associationFee: Long,
    @field:Schema(description = "A court-ordered withholding of the settlement (RETENCION_JUDICIAL, BR-PRL-058)")
    val judicial: Long,
    @field:Schema(description = "A salary advance recovered whole in the settlement (ANTICIPO_EXTRAORDINARIO, BR-PRL-059)")
    val salaryAdvance: Long,
    @field:Schema(
        description =
            "The advance a month's settlement nets (ANTICIPO_APLICADO); it is in neither `gross` nor `deductions`, " +
                "so that the year's totals count the advance once (it is subtracted from `net`)",
    )
    val advanceApplied: Long,
    @field:Schema(
        description =
            "The IGSS, the ISR, the loan, the fee, the judicial withholding and the salary advance recovered; the advance " +
                "netted is `advanceApplied`",
    )
    val deductions: Long,
    @field:Schema(description = "`gross - deductions + advance - advanceApplied`: the run line's own net, and across a year what is paid")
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

/** A dimension value named by its code (the folio's header). */
internal data class DimensionCode(
    val id: UUID,
    val code: String,
)

/** T-PRL P4, UC-PRL-033: the company at the head of the yearly page. */
internal data class SalaryBookEmployer(
    val name: String?,
    val nit: String?,
    @field:Schema(description = "The employer's number at IGSS from the payroll settings; null while unset")
    val igssNumber: String?,
)

/** T-PRL P4, UC-PRL-033: the identity header of an employee's yearly page. */
internal data class SalaryBookIdentity(
    val code: String,
    val name: String?,
    val position: String,
    val hireDate: LocalDate,
    val terminationDate: LocalDate?,
    val igssNumber: String?,
    val birthDate: LocalDate?,
    val gender: String?,
    val nationality: String?,
    val department: String?,
    val section: String?,
    val branch: DimensionCode?,
    val costCentre: DimensionCode?,
    val businessLine: DimensionCode?,
    @field:Schema(description = "The employee partner's DPI: only when the request names one file (`employeeId`)")
    val dpi: String?,
)

/** T-PRL P4, UC-PRL-033: one month of an employee's yearly page, the sixteen columns of V270's, in cents. */
internal data class SalaryBookMonth(
    @field:Schema(description = "1 to 12; 0 in the year's totals")
    val month: Int,
    @field:Schema(description = "The salary, the absence (negative) and the relief")
    val ordinary: Long,
    @field:Schema(description = "Overtime and double pay")
    val overtime: Long,
    @field:Schema(description = "The commission, the extra bonus and the complementary runs' adjustments")
    val otherSalaries: Long,
    val vacation: Long,
    @field:Schema(description = "The incentive bonus and the productivity incentive")
    val incentive: Long,
    @field:Schema(
        description = "The cash paid in the month: the run's payment less the applications it netted, plus those paid in the month",
    )
    val aguinaldo: Long,
    val bono14: Long,
    @field:Schema(description = "The severance applications paid in the month")
    val severance: Long,
    val totalIncome: Long,
    val igss: Long,
    val isr: Long,
    @field:Schema(description = "The loan's instalment, the association fee and the judicial withholding")
    val otherDeductions: Long,
    val totalDeductions: Long,
    val net: Long,
    @field:Schema(description = "The fortnight advance paid")
    val advance: Long,
    @field:Schema(description = "The month-end payment: the net less the advance")
    val balance: Long,
)

internal data class SalaryBookEmployee(
    @field:Schema(description = "The labour file's id")
    val fileId: UUID,
    val employeeCode: String,
    val name: String?,
    val position: String,
    val igssNumber: String?,
    @field:Schema(description = "T-PRL P4: the yearly page's header")
    val identity: SalaryBookIdentity,
    @field:Schema(description = "T-PRL P4: always twelve entries, January to December")
    val months: List<SalaryBookMonth>,
    @field:Schema(description = "T-PRL P4: the twelve months added, `month` 0")
    val yearTotals: SalaryBookMonth,
    @field:Schema(description = "Null until the Ministry's authorisation and numbering are settled (BR-PRL-015)")
    val folio: String?,
    val rows: List<SalaryBookRow>,
    @field:Schema(
        description =
            "The runs' rows added, plus the cash applications paid in the year (user, 2026-12-18): the year agrees with the " +
                "monthly page (`yearTotals`)",
    )
    val totals: PayrollFigures,
)

/** UC-PRL-033: the salary book of a year (BR-PRL-015), per employee and run, from the approved and paid runs. */
internal data class SalaryBookResponse(
    val year: Int,
    @field:Schema(description = "T-PRL P4: the company at the head of the page")
    val employer: SalaryBookEmployer,
    val employees: List<SalaryBookEmployee>,
    @field:Schema(description = "The employees' `totals` added")
    val totals: PayrollFigures,
)

/** One employee of the month's IGSS payroll. */
internal data class IgssRow(
    val fileId: UUID,
    val employeeCode: String,
    val name: String?,
    val igssNumber: String?,
    @field:Schema(
        description =
            "Cents: the contribution base of BR-PRL-027, as the run took it: salary, relief, vacation, overtime and double pay " +
                "less the absences, the commission, the extra bonus, the productivity incentive and, with the file's opt-in, " +
                "the incentive bonus",
    )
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
    @field:Schema(description = "T-PRL P4: the company's employer number at IGSS (UC-PRL-041); null while unset")
    val employerIgssNumber: String?,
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
