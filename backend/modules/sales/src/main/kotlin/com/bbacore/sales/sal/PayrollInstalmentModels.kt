package com.bbacore.sales.sal

import com.bbacore.platform.api.list.PageInfo
import io.swagger.v3.oas.annotations.media.Schema
import java.time.LocalDate
import java.util.UUID

/** UC-SAL-047: where an associate's credit sale stands in the payroll deductions (BR-PRL-034). */
internal enum class InstalmentState {
    /** Its balance is open and its customer's employee code matches an `ACTIVO` labour file. */
    DEDUCIENDO,

    /** Its balance is open and no `ACTIVO` file matches the customer's employee code: listed, never deducted. */
    SIN_EXPEDIENTE,

    /** Its balance is 0. */
    SALDADA,
}

internal data class PayrollInstalmentSale(
    val id: UUID,
    val number: String,
    val saleDate: LocalDate,
    @field:Schema(description = "Cents") val total: Long,
)

internal data class PayrollInstalmentCustomer(
    val id: UUID,
    val code: String,
    val legalName: String,
    @field:Schema(description = "The associate's employee code, the key of the labour file") val employeeCode: String?,
)

internal data class PayrollInstalmentPlan(
    val instalments: Int,
    val firstPeriodEnd: LocalDate,
)

internal data class PayrollInstalmentNext(
    val periodEnd: LocalDate,
    @field:Schema(description = "Cents: the balance over the instalments left, the last taking the remainder") val amount: Long,
)

internal data class PayrollInstalmentItem(
    val sale: PayrollInstalmentSale,
    val customer: PayrollInstalmentCustomer,
    val plan: PayrollInstalmentPlan,
    @field:Schema(description = "Cents: the live payroll deductions so far") val deducted: Long,
    @field:Schema(description = "Cents: the sale's total less what its receipts, abonos, credit notes and deductions took") val balance:
        Long,
    val instalmentsLeft: Int,
    val next: PayrollInstalmentNext?,
    val state: InstalmentState,
    @field:Schema(description = "The plan's version, the `If-Match` of UC-SAL-048 (the sale's own row does not change with its plan)")
    val version: Long,
)

internal data class PayrollInstalmentPeriod(
    val periodEnd: LocalDate,
    val sales: Int,
    @field:Schema(description = "Cents: what the payroll run of the period will deduct (`StoreCreditDeductions.due`)") val amount: Long,
)

internal data class PayrollInstalmentUnmatched(
    val sales: Int,
    @field:Schema(description = "Cents") val balance: Long,
)

internal data class PayrollInstalmentSummary(
    val periods: List<PayrollInstalmentPeriod>,
    val unmatched: PayrollInstalmentUnmatched,
)

internal data class PayrollInstalmentsResponse(
    @field:Schema(description = "`YYYY-MM`") val month: String,
    val items: List<PayrollInstalmentItem>,
    val summary: PayrollInstalmentSummary,
    val page: PageInfo,
)

/** UC-SAL-048's body, as parsed. */
internal data class PayrollPlanCommand(
    val instalments: Int,
    val firstPeriodEnd: LocalDate?,
)
