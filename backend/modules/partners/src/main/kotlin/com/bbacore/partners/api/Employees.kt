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
 * The bank details of an employee (UC-SUP-012, UC-SUP-013): [bankName] up to 80 characters, [accountType] `MONETARIA` or `AHORRO`,
 * [accountNumber] up to 40 characters; the three come together.
 */
data class EmployeeBankDetails(
    val bankName: String,
    val accountType: String,
    val accountNumber: String,
) {
    init {
        require(bankName.isNotBlank() && bankName.length <= MAX_NAME) { "bank name 1 to $MAX_NAME characters" }
        require(accountType == "MONETARIA" || accountType == "AHORRO") { "account type MONETARIA or AHORRO" }
        require(accountNumber.isNotBlank() && accountNumber.length <= MAX_NUMBER) { "account number 1 to $MAX_NUMBER characters" }
    }

    private companion object {
        const val MAX_NAME = 80
        const val MAX_NUMBER = 40
    }
}

/**
 * A new employee as payroll's Alta registers it (V338 HR-1, UC-PRL-100): the [name] (1 to 200 characters), the [cui] (13 digits) and
 * the optional [bank] details, set by [actor], who is also the employee's creator. The caller has checked `employee.create`.
 */
data class RegisterEmployee(
    val name: String,
    val cui: String,
    val bank: EmployeeBankDetails?,
    val actor: UUID,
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

    /**
     * Changes the employee's name and CUI as UC-SUP-013 does, written by [actor] (V338 HR-3, UC-PRL-117: an authorised `IDENTIDAD` file
     * change). [cui] is the 13 digits. A CUI another employee has is `VALIDATION_FAILED` with `NOT_UNIQUE` on `cui`. Needs the caller's
     * transaction and the employee row, which it locks `FOR UPDATE`; an unknown id is `RESOURCE_NOT_FOUND`.
     */
    fun updateIdentity(
        id: UUID,
        name: String,
        cui: String,
        actor: UUID,
    )

    /**
     * Sets the employee's bank details, or clears all three when [details] is null, as UC-SUP-013 does and with the same stamp: [actor]
     * is the one who set them, and a change clears their verification (BR-SUP-023; V338 HR-3, UC-PRL-117: the proposer of an authorised
     * `PAGO` file change).
     */
    fun setBank(
        id: UUID,
        details: EmployeeBankDetails?,
        actor: UUID,
    )

    /**
     * Verifies the employee's bank details as [actor] when UC-SUP-014's bars allow it, and answers whether they are verified now: no
     * details, an `INACTIVO` employee, the employee's own linked user and whoever set the details leave them unverified (false)
     * instead of an error, so the authorisation that asked still goes through (BR-SUP-023; UC-PRL-117). [mayVerify] is whether the
     * actor holds `employee.verify`: the caller passes it in, and without it the details stay unverified.
     */
    fun verifyBank(
        id: UUID,
        actor: UUID,
        mayVerify: Boolean,
    ): Boolean

    /**
     * Registers a new `ACTIVO` employee as UC-SUP-012 does (V338 HR-1, UC-PRL-100): its `EMP-` number from the numbering module, the bank
     * details (unverified, set by the actor, BR-SUP-023) and the partner's own `employee.create` audit event. A CUI another employee has
     * is `VALIDATION_FAILED` with `NOT_UNIQUE` on `cui`. Needs the caller's transaction; the permission is the caller's to check.
     */
    fun register(command: RegisterEmployee): EmployeeRef

    /**
     * The employee with the CUI [cui] (13 digits), its row locked `FOR NO KEY UPDATE` until the end of the caller's transaction, or null
     * when the company has none (V338 HR-1: an Alta for a known person reuses the employee).
     */
    fun findByCui(cui: String): EmployeeRef?
}
