package com.bbacore.payroll.api

import java.time.LocalDate
import java.util.UUID

/** One instalment of an associate's store credit due in a pay period: the sale, the employee code of its customer and the cents. */
data class StoreInstalment(
    val saleId: UUID,
    val employeeCode: String,
    val amount: Long,
)

/**
 * What a run's approval wrote for one deducted sale: the cents and the account and dimensions of the debit line (line 1) of the sale's
 * entry, which the run's entry credits as that line debited them (BR-JRN-016 as widened, BR-PRL-034).
 */
data class AppliedDeduction(
    val saleId: UUID,
    val employeeCode: String,
    val amount: Long,
    val accountId: UUID,
    val branchId: UUID?,
    val costCentreId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
)

/**
 * An associate's store credit recovered by payroll deduction (slice 20f, BR-PRL-034, G-49). Declared by `payroll`, implemented by
 * `sales`, which holds the sales: payroll never reads them. Every call joins the caller's transaction.
 *
 * Lock order of [apply] and [release]: the run (the caller's), then the sales `FOR NO KEY UPDATE` in id order, then the customers'
 * balance rows through the database's trigger. [due] takes no lock: the approval reads it again under the sales' locks.
 */
interface StoreCreditDeductions {
    /**
     * What the ordinary run of the pay period ending [periodEnd] deducts, for the customers whose employee code is one of
     * [employeeCodes] (the codes of the run's `ACTIVO` labour files): one instalment per live certified credit sale of a `SOCIO`
     * customer with a plan, the balance over the instalments left, the last taking the remainder. Ordered by employee code, sale date,
     * sale number and id; an empty list when nothing is due.
     */
    fun due(
        employeeCodes: Collection<String>,
        periodEnd: LocalDate,
    ): List<StoreInstalment>

    /**
     * Writes the deductions of [allocations] for the run [runId] of the period ending [periodEnd], locking the sales first and
     * reading what is due again under the locks: an allocation above the instalment due or above the open balance is a
     * `PRL_DEDUCTION_CHANGED` by the caller's comparison, not here (the database refuses a sale held over its total). Answers the
     * receivable lines the run's entry credits, in the allocations' order.
     */
    fun apply(
        runId: UUID,
        periodEnd: LocalDate,
        allocations: List<StoreInstalment>,
        actor: UUID,
    ): List<AppliedDeduction>

    /** The deductions a run wrote, live or released, with the receivable lines they credit; empty for a run with none. */
    fun appliedBy(runId: UUID): List<AppliedDeduction>

    /** The run's void: every live deduction of [runId] is released, so each sale's balance rises again. */
    fun release(
        runId: UUID,
        actor: UUID,
    )
}

/** What [StoreCreditDeductions.apply] raises when, under the sales' locks, an allocation is above what is due now (a receipt landed). */
class StoreCreditChangedException(
    val employeeCodes: Set<String>,
) : RuntimeException("a store deduction is above what is due now")

/** An `ACTIVO` labour file as `sales` needs it to list the associates' instalments (UC-SAL-047). */
data class ActiveEmployeeFile(
    val employeeCode: String,
    val fileId: UUID,
    /** `QUINCENAL` or `MENSUAL`. */
    val frequency: String,
)

/** Declared and implemented by `payroll`; read by `sales` (UC-SAL-003 A17, UC-SAL-047). */
interface EmployeeFiles {
    /** The `ACTIVO` labour files of [codes], by code; a code with none is absent. */
    fun activeByCodes(codes: Collection<String>): Map<String, ActiveEmployeeFile>
}
