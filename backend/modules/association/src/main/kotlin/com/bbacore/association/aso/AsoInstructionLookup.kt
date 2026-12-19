package com.bbacore.association.aso

import com.bbacore.platform.api.tenant.TenantContext
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.util.UUID

/** A member's payroll instruction as it stands for a month, with V338's projection (BR-ASO-005, BR-ASO-006). */
internal class InstructionInForce(
    val memberId: UUID,
    val effectiveMonth: String,
    val state: String,
    val baseSalary: Long,
    val ordinaryBps: Int,
    val extraMode: String,
    val extraBps: Int?,
    val extraAmount: Long?,
    val otherAmount: Long,
    val otherLabel: String?,
) {
    val enabled: Boolean get() = state == "HABILITADA"

    /** The ordinary deduction: [ordinaryBps] of the base, half-up. */
    val ordinary: Long get() = halfUpBps(baseSalary, ordinaryBps)

    val extraordinary: Long get() = extraAmountOf(extraMode, baseSalary, extraBps, extraAmount)
}

/**
 * The one reading of "the instruction in force for a month" (BR-ASO-007, UC-ASO-020, UC-ASO-024): of the member's instructions the one
 * with the greatest effective month not after the month, the highest `seq` among equals (an instruction is never changed, a new one
 * is written). A member with none before the month has none in force.
 */
@Component
internal class InstructionsInForce(
    private val jdbc: JdbcClient,
) {
    /** Every member's instruction in force for [month] (`YYYY-MM`), by member id. */
    fun forMonth(month: String): Map<UUID, InstructionInForce> = read(month, null)

    /** The one member's instruction in force for [month], or null. */
    fun of(
        memberId: UUID,
        month: String,
    ): InstructionInForce? = read(month, memberId)[memberId]

    private fun read(
        month: String,
        memberId: UUID?,
    ): Map<UUID, InstructionInForce> {
        val spec =
            jdbc
                .sql(
                    "SELECT DISTINCT ON (i.member_id) i.member_id, i.effective_month, i.state, i.base_salary, i.ordinary_bps, " +
                        "i.extra_mode, i.extra_bps, i.extra_amount, i.other_amount, i.other_label " +
                        "FROM association_payroll_instruction i WHERE i.tenant_id = :tenant AND i.effective_month <= :month" +
                        (if (memberId != null) " AND i.member_id = :member" else "") +
                        " ORDER BY i.member_id, i.effective_month DESC, i.seq DESC",
                ).param("tenant", TenantContext.require())
                .param("month", month)
        return (if (memberId != null) spec.param("member", memberId) else spec)
            .query { rs, _ ->
                InstructionInForce(
                    memberId = rs.getObject("member_id", UUID::class.java),
                    effectiveMonth = rs.getString("effective_month"),
                    state = rs.getString("state"),
                    baseSalary = rs.getLong("base_salary"),
                    ordinaryBps = rs.getInt("ordinary_bps"),
                    extraMode = rs.getString("extra_mode"),
                    extraBps = rs.getObject("extra_bps") as Int?,
                    extraAmount = rs.getObject("extra_amount") as Long?,
                    otherAmount = rs.getLong("other_amount"),
                    otherLabel = rs.getString("other_label"),
                )
            }.list()
            .associateBy { it.memberId }
    }
}
