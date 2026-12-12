package com.bbacore.partners.api

import java.util.UUID

/**
 * One employee of the company as other modules see it (UC-SUP-010..015, BR-SUP-023; slice 14b stage 4): what payroll asks of the
 * employee record (`20-21-v231.md`, "Prerequisite") and a payment to an employee needs (14c-2). [code] is `EMP-YYYY-NNNNNN`,
 * [status] `ACTIVO` or `INACTIVO`, [cui] the DPI's 13 digits, [nit] null when not given. The bank is [bankCode] (null until stage
 * 14b-5 brings the list of banks) and [bankName]; [bankAccountType] is `MONETARIA` or `AHORRO`; the three bank fields are null
 * together when the employee has no bank details. [bankVerified]: another person than who last set the details verified them.
 */
data class EmployeeRef(
    val id: UUID,
    val code: String,
    val name: String,
    val cui: String,
    val nit: String?,
    val status: String,
    val bankCode: String?,
    val bankName: String?,
    val bankAccountType: String?,
    val bankAccountNumber: String?,
    val bankVerified: Boolean,
    /** The company user who is this employee (optional), a petty-cash fund's custodian (slice 14c-3, BR-PAY-048). */
    val userId: UUID? = null,
)

/**
 * The employees of the request's tenant, for the modules that store references to them (payroll's labour file, 20a; a payment to an
 * employee, 14c-2). It joins the caller's transaction. An id that is not an employee of the tenant answers null or is missing.
 */
interface Employees {
    /** The employee [id], read without a lock (a read-only answer). */
    fun find(id: UUID): EmployeeRef?

    /** The employees among [ids], read without a lock in one statement. */
    fun byIds(ids: Collection<UUID>): Map<UUID, EmployeeRef>

    /**
     * The employee [id], its row locked `FOR SHARE` until the end of the caller's transaction: a writer that only references the
     * employee (a labour file, a run's line) takes it, so a change of its status or bank details waits for it.
     */
    fun share(id: UUID): EmployeeRef?

    /**
     * The employee [id] with its bank details, its row locked `FOR NO KEY UPDATE` until the end of the caller's transaction: a payment
     * to the employee takes it before it reads the details it pays to, so they cannot change or lose their verification under it.
     */
    fun lock(id: UUID): EmployeeRef?

    /**
     * The employees among [ids] with their bank details, their rows locked `FOR NO KEY UPDATE` in id order in one statement until the
     * end of the caller's transaction (slice 20e: a run's payment takes its hundreds of employees at once, as [lock] takes one).
     */
    fun lockAll(ids: Collection<UUID>): Map<UUID, EmployeeRef>

    /**
     * The ids of the employees whose code or name contains [text] (accents and case folded, as UC-SUP-010's `q`), read without a
     * lock: a module that lists its own rows by employee (payroll's labour files, UC-PRL-004) filters on them. A company has
     * hundreds of employees, so the answer is bounded by the company.
     */
    fun idsMatching(text: String): Set<UUID>
}
