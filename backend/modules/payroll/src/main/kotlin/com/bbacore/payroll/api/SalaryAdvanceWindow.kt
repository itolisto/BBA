package com.bbacore.payroll.api

import java.time.LocalDate
import java.util.UUID

/** Why [SalaryAdvanceWindow] refuses an employee on a date (BR-PAY-053). The first reason that applies is the one answered. */
enum class SalaryAdvanceIneligibility {
    /** The employee has no labour file. */
    NO_FILE,

    /** The labour file is not `ACTIVO` (a `BAJA`). */
    FILE_NOT_ACTIVE,

    /** The date is before the file's hire date. */
    HIRED_AFTER,

    /** The run that closes the date's month is already past `BORRADOR`: payroll no longer takes advances for that month. */
    MONTH_IN_PROCESS,

    /**
     * A personnel movement of the employee is pending (T-PRL-HR HR-1). Declared here so the wire contract of `purchasing` is whole;
     * no implementation answers it until HR-1 fills the slot marked in `JdbcSalaryAdvanceWindow`.
     */
    PENDING_MOVEMENT,
}

/**
 * The answer of [SalaryAdvanceWindow.check]: whether [employeeId] may receive an extraordinary salary advance dated [date], and if
 * not, why ([reason], null exactly when [eligible]). [hireDate] is null with no labour file. [monthStart] and [monthEnd] are the
 * calendar month of the date, whose closing run the advance is discounted in.
 */
data class SalaryAdvanceCheck(
    val eligible: Boolean,
    val reason: SalaryAdvanceIneligibility?,
    val hireDate: LocalDate?,
    val monthStart: LocalDate,
    val monthEnd: LocalDate,
)

/**
 * Whether an employee may receive an extraordinary salary advance (V338:Q16, BR-PAY-053): payroll's own facts about the labour file
 * and the month. Declared and implemented by `payroll`; readers `purchasing` (UC-PAY-071 and its approval re-check, UC-PAY-073), the
 * edge `purchasing -> payroll`. Read-only and lock-free, in the caller's transaction: a run submitted meanwhile leaves the advance to
 * the next month, and the approval asks again (BR-PAY-053). `employeeId` is always the company's `partners` employee (`employee.id`,
 * the payee of the payment), never the labour file's own id.
 */
interface SalaryAdvanceWindow {
    /** [check] of one employee on [date]. */
    fun check(
        employeeId: UUID,
        date: LocalDate,
    ): SalaryAdvanceCheck

    /** The employees for whom [check] answers `eligible` on [date], in the order of their company codes. */
    fun eligible(date: LocalDate): List<UUID>
}
