package com.bbacore.payroll.prl

import com.bbacore.payroll.api.AppliedDeduction
import java.util.UUID

/** A run's lines of one concept and one set of dimensions, summed (the run's entry is built from these, BR-PRL-031). */
internal class ConceptSum(
    val concept: String,
    val branchId: UUID?,
    val costCentreId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    val amount: Long,
)

/** One line of the entry PL: the system role its account comes from, one side, and the dimensions it carries. */
internal class EntryGroup(
    val role: String,
    val debit: Long,
    val credit: Long,
    val branchId: UUID?,
    val costCentreId: UUID?,
    val businessLineId: UUID?,
    val projectId: UUID?,
    /**
     * The account a receivable credit line copies from a deducted sale's entry (BR-PRL-034, BR-JRN-016): set, the line is that copy;
     * null, the account is the role's. A draft's preview names the role alone: the sales' accounts are read at the approval.
     */
    val accountId: UUID? = null,
)

/**
 * BR-PRL-031: the entry a run posts, from its lines. Debits: the salary-type earnings on `PAYROLL_SALARIES` and the incentive bonus,
 * the employer's contributions and the four provisions' expense on their roles, the vacation taken on the vacation provision's
 * liability, an aguinaldo or Bono 14 paid on its provision's liability; each carries its project (the guards' split). Credits: the
 * net on `SALARIES_PAYABLE`, the worker's IGSS and ISR, the employer's IGSS and INTECAP, the IRTRA and the four provisions, each
 * with the employee's branch, cost centre and business line and no project. Lines are summed per role and dimensions, never netted
 * across sides, so the entry balances by the run's own figures: debits are gross, employer cost and provisions. From slice 20f the
 * store deductions are credited to the receivable accounts of the sales they were taken from, one line per account and dimensions
 * (BR-PRL-034): [build] takes what the run's approval applied, or, for a draft's preview, none, and then credits their total as one
 * line on the role `STORE_RECEIVABLE` that names no account.
 */
internal object PayrollRunEntry {
    private val DEBIT_ROLE =
        mapOf(
            PayrollCalculator.SALARIO to "PAYROLL_SALARIES",
            PayrollCalculator.AUSENCIA to "PAYROLL_SALARIES",
            PayrollCalculator.RELEVO_ORDINARIO to "PAYROLL_SALARIES",
            PayrollCalculator.HORAS_EXTRA to "PAYROLL_SALARIES",
            PayrollCalculator.HORAS_DOBLES to "PAYROLL_SALARIES",
            "AJUSTE" to "PAYROLL_SALARIES",
            PayrollCalculator.VACACION to "PROVISION_VACATION",
            PayrollCalculator.BONIFICACION to "PAYROLL_INCENTIVE_BONUS",
            // T-PRL P3 (BR-PRL-031, BR-PRL-043): the commission has its own role; the extra bonus and the productivity incentive share the bonus's.
            PayrollCalculator.COMISION to "PAYROLL_COMMISSIONS",
            PayrollCalculator.BONO_EXTRA to "PAYROLL_INCENTIVE_BONUS",
            PayrollCalculator.INCENTIVO_PRODUCTIVIDAD to "PAYROLL_INCENTIVE_BONUS",
            PayrollCalculator.AGUINALDO_PAGO to "PROVISION_AGUINALDO",
            PayrollCalculator.BONO14_PAGO to "PROVISION_BONO14",
            PayrollCalculator.IGSS_PATRONAL to "PAYROLL_EMPLOYER_CONTRIBUTIONS",
            PayrollCalculator.INTECAP to "PAYROLL_EMPLOYER_CONTRIBUTIONS",
            PayrollCalculator.IRTRA to "PAYROLL_EMPLOYER_CONTRIBUTIONS",
            PayrollCalculator.PROVISION_AGUINALDO to "PAYROLL_AGUINALDO",
            PayrollCalculator.PROVISION_BONO14 to "PAYROLL_BONO14",
            PayrollCalculator.PROVISION_SEVERANCE to "PAYROLL_SEVERANCE",
            PayrollCalculator.PROVISION_VACATION to "PAYROLL_VACATION",
        )

    private val CREDIT_ROLE =
        mapOf(
            PayrollCalculator.IGSS_LABORAL to "IGSS_EMPLOYEE_PAYABLE",
            PayrollCalculator.ISR to "ISR_SALARIES_WITHHELD",
            PayrollCalculator.IGSS_PATRONAL to "IGSS_EMPLOYER_PAYABLE",
            PayrollCalculator.INTECAP to "IGSS_EMPLOYER_PAYABLE",
            PayrollCalculator.IRTRA to "IRTRA_PAYABLE",
            PayrollCalculator.PROVISION_AGUINALDO to "PROVISION_AGUINALDO",
            PayrollCalculator.PROVISION_BONO14 to "PROVISION_BONO14",
            PayrollCalculator.PROVISION_SEVERANCE to "PROVISION_SEVERANCE",
            PayrollCalculator.PROVISION_VACATION to "PROVISION_VACATION",
            // T-PRL P2 (BR-PRL-031): the advance netted clears what the advance's payment debited.
            PayrollCalculator.ANTICIPO_APLICADO to "PAYROLL_ADVANCES",
            // T-PRL P3 (BR-PRL-031, BR-PRL-046): the loan's instalment and the association fee, each on the file's own dimensions.
            PayrollCalculator.PRESTAMO_ABONO to "EMPLOYEE_LOANS",
            PayrollCalculator.CUOTA_ASOCIACION to "ASSOCIATION_FEES_PAYABLE",
        )

    /** The roles in the order their lines are written: debits first, then credits. */
    private val ROLE_ORDER =
        listOf(
            "PAYROLL_SALARIES",
            "PAYROLL_COMMISSIONS",
            "PAYROLL_INCENTIVE_BONUS",
            "PAYROLL_EMPLOYER_CONTRIBUTIONS",
            "PAYROLL_AGUINALDO",
            "PAYROLL_BONO14",
            "PAYROLL_SEVERANCE",
            "PAYROLL_VACATION",
            "PROVISION_AGUINALDO",
            "PROVISION_BONO14",
            "PROVISION_VACATION",
            "SALARIES_PAYABLE",
            "IGSS_EMPLOYEE_PAYABLE",
            "ISR_SALARIES_WITHHELD",
            "IGSS_EMPLOYER_PAYABLE",
            "IRTRA_PAYABLE",
            "PROVISION_SEVERANCE",
            "PAYROLL_ADVANCES",
            "EMPLOYEE_LOANS",
            "ASSOCIATION_FEES_PAYABLE",
            STORE_RECEIVABLE,
        )

    /** The role of a store deduction's credit line: the account and dimensions are those of the sale's own debit line. */
    const val STORE_RECEIVABLE = "STORE_RECEIVABLE"

    private const val STORE_CONCEPT = "DESCUENTO_TIENDA"

    /** The most lines a journal entry holds (BR-JRN-001). */
    const val MAX_LINES = 500

    private data class Key(
        val role: String,
        val credit: Boolean,
        val branchId: UUID?,
        val costCentreId: UUID?,
        val businessLineId: UUID?,
        val projectId: UUID?,
        val accountId: UUID? = null,
    )

    /**
     * BR-PRL-041 (T-PRL P2, N-45; conflict #42, built on option (a)): the entry nets to 0 for each pair of business line and cost centre.
     * Each line of [groups] counts on its own pair; a store deduction's receivable credit, which copies the dimensions of its sale's
     * debit line, counts for this check only on the pair of the file whose deduction it is, which its `DESCUENTO_TIENDA` line in
     * [sums] carries (BR-JRN-016 and the lines posted are untouched). Answers the pairs that do not net, with what each is off by
     * (debits less credits): preparation guarantees none, so a pair here is a defect of the computation.
     */
    fun unbalancedPairs(
        sums: List<ConceptSum>,
        groups: List<EntryGroup>,
    ): Map<Pair<UUID?, UUID?>, Long> {
        val nets = LinkedHashMap<Pair<UUID?, UUID?>, Long>()
        for (group in groups.filter { it.role != STORE_RECEIVABLE }) {
            val pair = group.costCentreId to group.businessLineId
            nets[pair] = (nets[pair] ?: 0L) + group.debit - group.credit
        }
        for (sum in sums.filter { it.concept == STORE_CONCEPT }) {
            val pair = sum.costCentreId to sum.businessLineId
            nets[pair] = (nets[pair] ?: 0L) - sum.amount
        }
        return nets.filterValues { it != 0L }
    }

    /** [unbalancedPairs] as the close's own check: a pair that does not net stops it as an internal error (a defect, never a user's). */
    fun checkPairs(
        sums: List<ConceptSum>,
        groups: List<EntryGroup>,
    ) {
        val off = unbalancedPairs(sums, groups)
        check(off.isEmpty()) { "the run's entry does not net per business line and cost centre (BR-PRL-041): ${off.values}" }
    }

    fun build(
        sums: List<ConceptSum>,
        receivables: List<AppliedDeduction>? = null,
        kind: RunKind? = null,
    ): List<EntryGroup> {
        val totals = LinkedHashMap<Key, Long>()

        fun add(
            key: Key,
            amount: Long,
        ) {
            totals[key] = (totals[key] ?: 0L) + amount
        }
        for (sum in sums) {
            if (sum.concept == PayrollCalculator.APLICACION_NETEADA) {
                // T-PRL P4 (BR-PRL-036): the application netted (-A) takes from the debit of the payment line on the same role and
                // dimensions, so the benefit's provision is debited S - A and the net on SALARIES_PAYABLE is S - A.
                val role = if (kind == RunKind.BONO14) "PROVISION_BONO14" else "PROVISION_AGUINALDO"
                add(Key(role, false, sum.branchId, sum.costCentreId, sum.businessLineId, sum.projectId), sum.amount)
            }
            DEBIT_ROLE[sum.concept]?.let { role ->
                add(Key(role, false, sum.branchId, sum.costCentreId, sum.businessLineId, sum.projectId), sum.amount)
            }
            CREDIT_ROLE[sum.concept]?.let { role ->
                add(Key(role, true, sum.branchId, sum.costCentreId, sum.businessLineId, null), sum.amount)
            }
            val net =
                when (sum.concept) {
                    in Computation.GROSS -> sum.amount
                    in Computation.DEDUCTIONS -> -sum.amount
                    else -> 0L
                }
            if (net != 0L) add(Key("SALARIES_PAYABLE", true, sum.branchId, sum.costCentreId, sum.businessLineId, null), net)
        }
        val stored = sums.filter { it.concept == STORE_CONCEPT }.sumOf { it.amount }
        if (receivables == null) {
            if (stored > 0) add(Key(STORE_RECEIVABLE, true, null, null, null, null), stored)
        } else {
            check(receivables.sumOf { it.amount } == stored) { "the applied deductions are the run's DESCUENTO_TIENDA lines" }
            for (deduction in receivables) {
                add(
                    Key(
                        STORE_RECEIVABLE,
                        true,
                        deduction.branchId,
                        deduction.costCentreId,
                        deduction.businessLineId,
                        deduction.projectId,
                        deduction.accountId,
                    ),
                    deduction.amount,
                )
            }
        }
        // The VACACION and the aguinaldo and Bono 14 payments debit a liability and need no credit of their own: the net covers them.
        val groups =
            totals.entries
                .filter { it.value != 0L }
                .onEach { check(it.value > 0) { "a line of the run's entry would be negative: ${it.key.role}" } }
                .sortedWith(
                    compareBy<Map.Entry<Key, Long>> { it.key.credit }
                        .thenBy { ROLE_ORDER.indexOf(it.key.role) }
                        .thenBy {
                            it.key.branchId
                                ?.toString()
                                .orEmpty()
                        }.thenBy {
                            it.key.costCentreId
                                ?.toString()
                                .orEmpty()
                        }.thenBy {
                            it.key.businessLineId
                                ?.toString()
                                .orEmpty()
                        }.thenBy {
                            it.key.projectId
                                ?.toString()
                                .orEmpty()
                        }.thenBy {
                            it.key.accountId
                                ?.toString()
                                .orEmpty()
                        },
                ).map { (key, amount) ->
                    EntryGroup(
                        role = key.role,
                        debit = if (key.credit) 0 else amount,
                        credit = if (key.credit) amount else 0,
                        branchId = key.branchId,
                        costCentreId = key.costCentreId,
                        businessLineId = key.businessLineId,
                        projectId = key.projectId,
                        accountId = key.accountId,
                    )
                }
        check(groups.sumOf { it.debit } == groups.sumOf { it.credit }) { "a run's entry balances by its own figures" }
        return groups
    }
}
