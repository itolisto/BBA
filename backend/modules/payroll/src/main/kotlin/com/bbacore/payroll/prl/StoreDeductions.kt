package com.bbacore.payroll.prl

import com.bbacore.payroll.api.ActiveEmployeeFile
import com.bbacore.payroll.api.EmployeeFiles
import com.bbacore.payroll.api.StoreInstalment
import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.support.SqlArrayValue
import org.springframework.stereotype.Component

/**
 * BR-PRL-034 (slice 20f): what an ordinary run deducts of an associate's store credit, within what the employee earns. The instalments
 * due come from `sales` through [com.bbacore.payroll.api.StoreCreditDeductions.due]; this object only caps them: an employee's
 * deductions never take more than the pay left after the IGSS and the ISR (net never below 0, a labour flag), the instalments taken in
 * the order they come, the one that does not fit left for the next period. It is a pure function so the computation, the approval and
 * the tests allocate the same.
 */
internal object StoreDeductions {
    /** The instalments of one employee that fit in [available] cents, in order; the last one that fits in part is shortened. */
    fun allocate(
        available: Long,
        due: List<StoreInstalment>,
    ): List<StoreInstalment> {
        var left = available.coerceAtLeast(0)
        val out = mutableListOf<StoreInstalment>()
        for (instalment in due) {
            if (left <= 0) break
            val take = minOf(instalment.amount, left)
            out += instalment.copy(amount = take)
            left -= take
        }
        return out
    }

    /**
     * What an employee's lines leave to pay before the store: the gross less the worker's IGSS, the ISR, the loan's instalment and the
     * fee (T-PRL P3) and, in a `MENSUAL_ANTICIPO` settlement, the advance netted, all applied before the store's cut (BR-PRL-026).
     */
    fun availableOf(lines: List<RunLineRow>): Long =
        lines.filter { it.concept in Computation.GROSS }.sumOf { it.amount } -
            lines.filter { it.concept in BEFORE_STORE }.sumOf { it.amount }

    private val BEFORE_STORE = setOf("IGSS_LABORAL", "ISR", "ANTICIPO_APLICADO", "PRESTAMO_ABONO", "CUOTA_ASOCIACION")
}

/** The `ACTIVO` labour files by employee code, for `sales` (UC-SAL-003 A17, UC-SAL-047). */
@Component
internal class JdbcEmployeeFiles(
    private val jdbc: JdbcClient,
) : EmployeeFiles {
    override fun activeByCodes(codes: Collection<String>): Map<String, ActiveEmployeeFile> {
        if (codes.isEmpty()) return emptyMap()
        return jdbc
            .sql(
                "SELECT id, employee_code, frequency FROM payroll_employee WHERE tenant_id = :tenant AND status = 'ACTIVO' " +
                    "AND employee_code = ANY(:codes) ORDER BY employee_code, id",
            ).param("tenant", TenantContext.require())
            .param("codes", SqlArrayValue("text", *codes.distinct().toTypedArray()))
            .query { rs, _ ->
                ActiveEmployeeFile(
                    employeeCode = rs.getString("employee_code"),
                    fileId = rs.getObject("id", java.util.UUID::class.java),
                    // A file settled by the month (with its advance, T-PRL P2) pays the store's instalments by the month as a `MENSUAL` one.
                    frequency = rs.getString("frequency").let { if (it == "MENSUAL_ANTICIPO") "MENSUAL" else it },
                )
            }.list()
            .associateBy { it.employeeCode }
    }
}
